package com.prettygoodcomputing.m4.player

import android.app.Notification
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.CarBrowseTree
import com.prettygoodcomputing.m4.core.playback.NextPlayIgnore
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.player.AutoPlay
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.streaming.StreamingSetting
import java.util.UUID

/**
 * K4's PlayerService on Media3: hosts step 8's engine in a media session for as long as the service lives. M4 starts
 * it when its screen is created and stops it 2 s after an exit (10 s if it never reached the foreground), or later once
 * a Move, Flag or Delete still running has ended, and it runs in the foreground meanwhile: with K4's idle notification
 * while the session shows no file, else with Media3's playing one (rows 240, 245, 247). M4 binds it while the player is
 * open, and from the list to preload the last played file, which nothing plays until the player opens (P2-D07, P3-D04).
 * Only M4 itself may open or preload a playlist.
 * M4's player screen pushes its playlist here as it closes, and it plays on in the background with no gap, as its one
 * engine never stops (rows 241, 243, P4-D03); removing M4's task then leaves it playing (P4-D04). M4's screen, as it
 * starts, takes a pushed playlist back or stops it (rows 242, 278). A Stop releases the session and a new one takes its place; a Stop from
 * outside M4 also closes M4's open screen, or with none stops the service. While the session shows no file, a Play or a
 * voice "play" from outside M4 goes to M4's started screen, whose list plays its saved selection, and with none started
 * nothing plays, as K4's background player is disabled until something is pushed (row 265). Pushed, or with M4's
 * screen in split screen or picture-in-picture, the volume turned down to 0 pauses the file, and the screen then exits
 * (row 133). Media browsers, Android Auto's among them, browse K4's tree of the selected folders and their cached lists
 * (rows 260, 262, 263), and an item picked there pauses the background player and goes to M4's started screen, or with
 * none is saved as the last played file and M4 opens on it (row 259). An exit before the service took M4's start stops
 * it 10 s after it starts (P4-D58); a start M4 didn't send stops it at once unless something needs it (P4-D115). While
 * Allow remote control is on, it runs M4's remote control server, which ends with it or as it stops (row 317), and
 * whose commands go to M4's started screen, else to a pushed playlist (row 318).
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private lateinit var engine: PlayerEngine
    private lateinit var player: SessionPlayer
    private var session: MediaLibrarySession? = null
    private lateinit var library: CarLibrary
    private var sessionsBuilt = 0
    private val handler = Handler(Looper.getMainLooper())
    private var tapUrl = ""
    private var foregroundStarted = false
    private var stoppedFromOutside = false
    private var startedByM4 = false
    private val pendingStop = Runnable { if (M4Application.listActions.isRunning) stopLater() else stopForegroundService() }
    private val bluetoothWatch = BluetoothWatch(M4Application.bluetoothPlayGuard, M4Application.bluetoothBattery)
    private val nextPlayIgnore = NextPlayIgnore(SystemClock::elapsedRealtime)
    private lateinit var remoteHost: RemoteHost
    private lateinit var remoteCommands: BackgroundRemoteCommands

    override fun onCreate() {
        super.onCreate()
        val log = M4Application.log
        engine = PlayerEngine(
            this,
            M4Application.fileItems,
            M4Application.folderSettings,
            M4Application.streamingServer::resolve,
            log,
            PlaylistEndCloser(ClockTimers(), ::playlistEnded),
            servers = M4Application.streamingServer,
            asleepCheck = { M4Application.timeProfile.nightTimeInteractiveRequired() },
            quietMode = { M4Application.timeProfile.quietMode() },
            mediaVolume = { M4Application.timeProfile.mediaVolume() },
        )
        library = CarLibrary(
            CarBrowseTree(M4Application.folderSettings::selectedFolders, M4Application.fileLists::cachedByName, M4Application::folderName),
            ::isCarUiMode,
        )
        player = SessionPlayer(engine, M4Application.fileItems, ::isCarUiMode, ::shutDown, ::toast, ::brightnessOnScreen)
        setMediaNotificationProvider(PlayingNotification(this) { engine.playingDuration })
        session = newSession()
        engine.player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = updateTapIntent()
        })
        engine.player.addListener(SettledSeekListener(engine.player, handler, ::triggerNotificationUpdate))
        engine.seekRepeatListener = { session?.setSessionExtras(it.toBundle()) }
        engine.focusStopListener = {
            player.refresh()
            showIdleIfNothingShows()
        }
        engine.windowedScreen = { screen?.isWindowed == true }
        engine.zeroVolumeListener = { handler.post { screen?.zeroVolume() } }
        engine.asleepListener = { handler.post { screen?.asleep() } }
        bluetoothWatch.register(this)
        remoteCommands = BackgroundRemoteCommands(
            engine,
            screen = { screen },
            density = { resources.displayMetrics.density },
            quietMode = { M4Application.timeProfile.quietMode() },
            stopService = ::stopForRemote,
            adjustVolume = BackgroundRemoteCommands.musicVolume(this),
        )
        remoteHost = RemoteHost(
            this,
            getSharedPreferences(StreamingSetting.fileName(this), MODE_PRIVATE),
            M4Application.preferences,
            RemoteListener(),
            log,
        )
        remoteHost.inFront = screen != null
        remoteHost.start()
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        when {
            intent == null -> {}
            isMedia3Action(intent) -> if (!isNeeded()) refuseStart(intent, startId)
            intent.action == ACTION_START && intent.getStringExtra(EXTRA_START_TOKEN) == startToken -> start()
            else -> refuseStart(intent, startId)
        }
        return result
    }

    // PlayerService's START_SERVICE_ACTION; the screen's onStart decides whether a background player stays (P4-D03). An
    // exit since this start was sent stops the service 10 s later (P4-D58)
    private fun start() {
        handler.removeCallbacks(pendingStop)
        startedByM4 = true
        remoteHost.start()
        engine.backgroundStopped()
        engine.screenStarted()
        if (session == null) session = newSession()
        showIdleIfNothingShows()
        if (exitedSinceStart) {
            exitedSinceStart = false
            handler.postDelayed(pendingStop, PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG)
        }
    }

    // a media button, a notification's custom action, or the start Media3 sends as its notification goes to the
    // foreground
    private fun isMedia3Action(intent: Intent): Boolean =
        intent.action == Intent.ACTION_MEDIA_BUTTON || intent.action == MEDIA3_CUSTOM_ACTION ||
            (intent.action == null && intent.hasExtra(MEDIA3_START_SELF))

    // a start M4 didn't send, which Android would end M4 for if it came through startForegroundService and nothing then
    // went to the foreground: a service M4 started, or one a screen, a shown file or a pushed playlist needs, stays in
    // the foreground, else it stops at once as Media3 stops for a start it can't take, leaving its session to whoever is
    // bound (P4-D115)
    private fun refuseStart(intent: Intent, startId: Int) {
        val needed = isNeeded()
        M4Application.log.w(TAG, "a start M4 didn't send: action ${intent.action}, needed $needed")
        if (needed) {
            holdForeground()
            return
        }
        startForegroundOrLog(SHUTDOWN_NOTIFICATION_ID, PlayingNotification.shutdown(this))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        session?.let(::cancelNotification)
        remoteHost.stop()
        stopSelf(startId)
    }

    private fun isNeeded(): Boolean {
        val session = session
        return startedByM4 || screen != null || engine.isPushed || (session != null && !showsNothing(session))
    }

    // the notification shown goes to the foreground again, as Media3 takes a paused file's out of it
    private fun holdForeground() {
        val session = session ?: newSession().also { session = it }
        if (showsNothing(session)) {
            showIdle(session)
            return
        }
        val id = PlayingNotification.notificationId(session)
        val shown = getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.id == id }
        when (shown) {
            null -> showIdle(session)
            else -> startForegroundOrLog(id, shown.notification)
        }
    }

    private fun startForegroundOrLog(id: Int, notification: Notification) {
        try {
            ServiceCompat.startForeground(this, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: IllegalStateException) {
            M4Application.log.w(TAG, "the service couldn't go to the foreground: $e")
        }
    }

    // PlayerService's onStopBackgroundService
    private fun stopLater() {
        handler.removeCallbacks(pendingStop)
        handler.postDelayed(pendingStop, PlaybackRules.serviceStopDelay(foregroundStarted))
    }

    // PlayerService.stopForegroundService; the server stops here rather than in onDestroy, which a binding Android keeps,
    // as its media resumption's, would put off (P6-D34)
    private fun stopForegroundService() {
        handler.removeCallbacks(pendingStop)
        remoteHost.stop()
        player.close()
        val released = session
        session = null
        foregroundStarted = false
        startedByM4 = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        released?.let(::release)
        stopSelf()
    }

    // a remote's stop in the background: the session shows nothing at once, as K4's released controller gives the
    // empty status, and the service ends once the stop's reply has gone (P6-D40); M4 opening meanwhile keeps it
    private fun stopForRemote() {
        player.close()
        handler.removeCallbacks(pendingStop)
        handler.postDelayed(pendingStop, BackgroundRemoteCommands.STOP_DELAY)
    }

    // its notification is cancelled once it no longer holds the foreground, as Android keeps the foreground's
    private fun release(session: MediaSession) {
        session.release()
        cancelNotification(session)
    }

    private fun cancelNotification(session: MediaSession) {
        PlayingNotification.notificationIdOrNull(session)?.let { getSystemService(NotificationManager::class.java).cancel(it) }
    }

    private fun showsNothing(session: MediaSession): Boolean = session.player.currentTimeline.isEmpty || engine.isStopped

    private fun showIdleIfNothingShows() {
        val session = session ?: return
        if (showsNothing(session)) showIdle(session)
    }

    // PlayerService.startNotification(STATE_NONE or STATE_STOPPED), in the foreground as K4's
    private fun showIdle(session: MediaSession) {
        val id = PlayingNotification.notificationId(session)
        val notification = PlayingNotification.idle(this, session, tapUrl)
        try {
            ServiceCompat.startForeground(this, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            foregroundStarted = true
        } catch (e: IllegalStateException) {
            M4Application.log.w(TAG, "the idle notification couldn't go to the foreground: $e")
            getSystemService(NotificationManager::class.java).notify(id, notification)
        }
    }

    // Media3 would take the service out of the foreground and the notification away while the session shows no file,
    // so the idle notification is posted instead; a released session's notification goes. A pushed file stays in the
    // foreground while paused, as K4's pushToBackground, where Media3 leaves it 10 min after a pause
    override fun onUpdateNotificationAsync(session: MediaSession, startInForegroundRequired: Boolean): ListenableFuture<Void?> {
        when {
            session !== this.session -> cancelNotification(session)
            showsNothing(session) -> showIdle(session)
            else -> return super.onUpdateNotificationAsync(session, startInForegroundRequired || engine.isPushed)
        }
        return Futures.immediateVoidFuture()
    }

    private fun newSession(): MediaLibrarySession = MediaLibrarySession.Builder(
        this,
        player,
        PlaybackSessionCallback(
            engine,
            M4Application.bluetoothPlayGuard,
            M4Application.log,
            PlayingNotification.platformButtons(this),
            onStopFromOutside = { stoppedFromOutside = true },
            onPlayWithNoFile = { handler.post(::playFromScreen) },
            library = library,
            onPlayFromMediaId = { mediaId ->
                if (screen != null) nextPlayIgnore.picked()
                handler.post { playFromMediaId(mediaId) }
            },
            ignoresPlay = nextPlayIgnore::ignoresPlay,
        ),
    )
        .setId("${sessionsBuilt++}")
        .setSessionActivity(PlayingNotification.tapIntent(this, tapUrl))
        .setSessionExtras(engine.seekRepeatState.toBundle())
        .build()

    // PlayerService.buildNotification sets the content intent to the playing file each time
    private fun updateTapIntent() {
        if (engine.url == tapUrl) return
        tapUrl = engine.url
        session?.setSessionActivity(PlayingNotification.tapIntent(this, tapUrl))
    }

    // M4's own controller binding after a Stop released the session, before the service went, gets a new one: M4's
    // screen opening a playlist right after it closed the player to the list
    override fun onGetSession(controllerInfo: ControllerInfo): MediaLibrarySession? {
        session?.let { return it }
        if (controllerInfo.uid != Process.myUid() || controllerInfo.controllerVersion == ControllerInfo.LEGACY_CONTROLLER_VERSION) {
            return null
        }
        return newSession().also { session = it }
    }

    // K4's service has no onTaskRemoved: it stays, so an exit's stop still comes 2 s later, and a pushed playlist plays
    // on (P4-D04)
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!engine.isPushed) player.stop()
    }

    // PlayerService.pushToBackground: taken only while the session shows the playlist M4's screen opened
    private fun push(): Boolean {
        if (session == null || player.showsNoPlaylist) return false
        handler.removeCallbacks(pendingStop)
        engine.push()
        foregroundStarted = true
        triggerNotificationUpdate()
        return true
    }

    // PlayerService.onHandOffBackgroundPlayer and onStopBackgroundPlayer: a stop goes through the session's Stop, so the
    // session shows no playlist and takes no push until M4 opens one
    private fun takeBackground(autoPlay: Boolean, firstFolder: String): String? {
        engine.backgroundStopped()
        return when (AutoPlay.background(engine.isPushed, autoPlay, engine.player.playWhenReady, engine.url, firstFolder)) {
            AutoPlay.Background.NONE -> null
            AutoPlay.Background.HAND_BACK -> {
                engine.takeBack()
                engine.url
            }
            AutoPlay.Background.STOP -> {
                player.stop()
                null
            }
        }
    }

    internal val isPushed: Boolean
        get() = engine.isPushed

    override fun onDestroy() {
        if (running === this) running = null
        handler.removeCallbacksAndMessages(null)
        bluetoothWatch.unregister(this)
        remoteHost.stop()
        player.release()
        session?.let(::release)
        session = null
        super.onDestroy()
    }

    // PlayerFragment.onPlayerStopped's 10 ms close: M4's screen closes to the list, as K4's finish() with exitNext false,
    // and its Stop then shuts the service
    private fun playlistEnded() {
        val session = session ?: return
        session.connectedControllers.filter { isM4(session, it) }.forEach {
            session.sendCustomCommand(it, PlaybackCommands.PLAYLIST_ENDED, Bundle.EMPTY)
        }
    }

    // PlayerService.onStop: releasing the session disconnects every controller, so M4's own lets it go and M4's screen
    // closes the player. From outside M4, an open screen closes too, and with none the service stops; otherwise the
    // idle notification shows on the next session
    private fun shutDown() {
        handler.post {
            val fromOutside = stoppedFromOutside
            stoppedFromOutside = false
            val screen = screen
            if (fromOutside && screen == null) {
                stopForegroundService()
                return@post
            }
            val released = session
            session = newSession().also(::showIdle)
            released?.let(::release)
            if (fromOutside) screen?.sessionStopped()
        }
    }

    // PlayerService.onPlay's local broadcast to MainActivity, else the disabled background controller
    private fun playFromScreen() {
        when (val screen = screen) {
            null -> M4Application.log.v(TAG, "Play with no file and no screen ignored: nothing was pushed")
            else -> screen.play()
        }
    }

    // PlayerService.onPlayFromMediaId: the background player pauses, then the local broadcast to MainActivity, else M4
    // opens afresh on the item from its folder (P4-D02)
    private fun playFromMediaId(mediaId: String) {
        M4Application.log.v(TAG, "onPlayFromMediaId() mediaId = $mediaId, screen = ${screen != null}, pushed = ${engine.isPushed}")
        if (engine.isPushed) engine.pause()
        screen?.let {
            it.playFromCar(mediaId)
            return
        }
        val settings = M4Application.folderSettings
        settings.setLastSelectedFolder(FolderUrls.parseSelectedFolder(mediaId))
        settings.setLastPlayItem(mediaId)
        try {
            startActivity(PlayingNotification.launchIntent(this, mediaId))
        } catch (e: RuntimeException) {
            M4Application.log.w(TAG, "M4 couldn't open on a car's pick: $e")
        }
    }

    // PlayerService's RemoteControlServer.Listener
    private inner class RemoteListener : RemoteServer.Listener {
        override fun onRemoteCommand(command: RemoteCommand) = remoteCommands.onRemoteCommand(command)

        override fun remoteStatus(): RemoteStatus = this@PlaybackService.remoteStatus()

        override fun onRemoteConnectionChanged() {
            screen?.remoteConnectionChanged(remoteHost.server?.connected == true)
        }
    }

    // PlayerController.getRemoteStatus of K4's active controller, the one that last played and isn't released, else
    // K4's empty status: M4's one engine, while the session shows a playlist
    private fun remoteStatus(): RemoteStatus {
        if (player.showsNoPlaylist) return RemoteStatus()
        val position = engine.player.currentPosition
        val url = engine.url
        return RemoteStatus(
            active = true,
            title = if (url.isEmpty()) "" else LibraryText.formatFileName(url),
            position = if (position == C.TIME_UNSET) 0L else position,
            duration = engine.playingDuration,
            playing = engine.player.playWhenReady,
            repeat = engine.isSeekRepeat,
            repeatFast = engine.isSeekRepeatFast,
            speed = engine.playbackSpeed,
        )
    }

    // K4's debug toasts for the repeat and shuffle buttons (P4-D10)
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    // PlayerService.onSetRepeatMode's local broadcast of onBrightnessControl, taken while MainActivity is started
    private fun brightnessOnScreen(): Boolean {
        val screen = screen ?: return false
        screen.toggleBrightness()
        return true
    }

    private fun isCarUiMode(): Boolean =
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_CAR

    /**
     * MainActivity from its onStart to its onStop, as K4's local broadcast receiver: told of a Stop from outside M4, and
     * of a Play from outside M4 while the session shows no file. Asked whether it is in split screen or
     * picture-in-picture, and told when the volume turned down to 0 paused the file its player plays there, as K4's
     * controller in the activity reads the window and exits M4 itself, and when the night's asleep check stopped that
     * file at its end, as K4's controller tells its PlayerFragment (row 280). Told to toggle the screen's brightness for the
     * repeat button, and to play an item a car picked. While one is set, M4 is in front for the remote control server's
     * Wi-Fi locks, as K4's RemoteControlServer.foreground from MainActivity's onStart to its onStop, and the server runs
     * with Allow remote control on, even in a service a stop left alive (P6-D34). Given every remote command, its swipes
     * in px, while the background player gets none (row 318), and told when a remote connects or leaves, for the list's
     * glyph (row 314).
     */
    interface Screen {
        fun sessionStopped()

        fun play()

        fun toggleBrightness() {}

        fun playFromCar(url: String) {}

        val isWindowed: Boolean
            get() = false

        fun zeroVolume() {}

        fun asleep() {}

        fun remoteCommand(command: RemoteCommand) {}

        fun remoteConnectionChanged(connected: Boolean) {}
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val ACTION_START = "com.prettygoodcomputing.m4.player.START"
        private const val EXTRA_START_TOKEN = "com.prettygoodcomputing.m4.player.START_TOKEN"
        private const val MEDIA3_CUSTOM_ACTION = "androidx.media3.session.CUSTOM_NOTIFICATION_ACTION"
        private const val MEDIA3_START_SELF = "androidx.media3.session.intent.uid"
        private const val SHUTDOWN_NOTIFICATION_ID = 200

        // only M4's own process knows it, as Media3 marks its own start intent: Android names no sender of a start
        // intent (P4-D124)
        private val startToken = UUID.randomUUID().toString()
        private var exitedSinceStart = false

        // K4's local broadcasts within M4's one process, on the main thread
        internal var running: PlaybackService? = null
            private set

        var screen: Screen? = null
            set(value) {
                field = value
                val remoteHost = running?.remoteHost ?: return
                remoteHost.inFront = value != null
                if (value != null) remoteHost.start()
            }

        // RemoteControlServer.connected: a remote polled the running server within the last 30 s
        val remoteConnected: Boolean
            get() = running?.remoteHost?.server?.connected == true

        // PlayerService.startService, from the screen's onCreate
        fun start(context: Context) {
            exitedSinceStart = false
            try {
                context.startService(
                    Intent(context, PlaybackService::class.java).setAction(ACTION_START).putExtra(EXTRA_START_TOKEN, startToken),
                )
            } catch (e: IllegalStateException) {
                M4Application.log.w(TAG, "the service couldn't start: $e")
            }
        }

        // MainActivity.stopBackgroundService, from its exitApp; remembered for a start not yet taken (P4-D58)
        fun stopLater() {
            exitedSinceStart = true
            running?.stopLater()
        }

        // MainActivity.startPushToBackground's local broadcast: true if the service took the playlist
        fun push(): Boolean = running?.push() ?: false

        // MainActivity.handOffBackgroundPlayer or stopBackgroundPlayer, from its onStart: the url of the file a pushed
        // playlist plays, if it goes back to the screen
        fun takeBackground(autoPlay: Boolean, firstFolder: String): String? = running?.takeBackground(autoPlay, firstFolder)

        fun backgroundStopped() {
            running?.engine?.backgroundStopped()
        }
    }
}

/**
 * PlayerService.MediaSessionCallback's checks: only M4 itself may open a playlist, a voice "play" just resumes, and Play
 * from outside M4 (headset, car, the notification) is ignored while the Bluetooth guard holds. M4's own screens call
 * the player directly in K4, not onPlay, so M4's own controller always plays. While the session shows no file, a Play
 * never reaches the player: one from outside M4, and a voice "play", go to onPlayWithNoFile instead. An item picked from
 * outside M4 by its media id, as a car picks from the browse tree, goes to onPlayFromMediaId, and the next Play or
 * Pause from outside M4 is dropped when ignoresPlay says so.
 */
@OptIn(UnstableApi::class)
class PlaybackSessionCallback(
    private val engine: PlayerHolder,
    private val bluetoothGuard: BluetoothPlayGuard,
    private val log: M4Log,
    private val notificationButtons: List<CommandButton>,
    private val onStopFromOutside: () -> Unit = {},
    private val onPlayWithNoFile: () -> Unit = {},
    private val library: CarLibrary? = null,
    private val onPlayFromMediaId: (String) -> Unit = {},
    private val ignoresPlay: () -> Boolean = { false },
) : MediaLibrarySession.Callback {
    // The media notification controller's commands and buttons are the platform session's, which Android 13 and later
    // draw the controls from. Without seeking within the file, its seek bar can't be dragged, as K4's session has no
    // seek-to action
    override fun onConnect(session: MediaSession, controller: ControllerInfo): ConnectionResult {
        if (controller.uid != Process.myUid() && !controller.isTrusted) {
            return ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(defaultCommands(session, trusted = false))
                .build()
        }
        val sessionCommands = defaultCommands(session, trusted = true).buildUpon()
            .add(PlaybackCommands.NEXT_FILE)
            .add(PlaybackCommands.STOP)
            .add(PlaybackCommands.SEEK_REPEAT)
        val result = ConnectionResult.AcceptedResultBuilder(session)
        if (session.isMediaNotificationController(controller)) {
            result
                .setAvailablePlayerCommands(
                    ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                        .build(),
                )
                .setMediaButtonPreferences(notificationButtons)
        } else if (isM4(session, controller)) {
            sessionCommands.add(PlaybackCommands.OPEN)
                .add(PlaybackCommands.PREPARE)
                .add(PlaybackCommands.PLAY_ITEM)
                .add(PlaybackCommands.PREVIOUS_FILE)
                .add(PlaybackCommands.JUMP)
                .add(PlaybackCommands.SEEK_FORWARD)
                .add(PlaybackCommands.SEEK_BACKWARD)
                .add(PlaybackCommands.SEEK_FORWARD_REPEAT)
                .add(PlaybackCommands.SEEK_BACKWARD_REPEAT)
                .add(PlaybackCommands.CANCEL_SEEK_REPEAT)
                .add(PlaybackCommands.STEP_SPEED)
                .add(PlaybackCommands.CANCEL_SPEED_OR_SEEK_BACKWARD)
                .add(PlaybackCommands.TOUCHED)
                .add(PlaybackCommands.MARK_JUMP_START)
                .add(PlaybackCommands.MARK_REST_START)
                .add(PlaybackCommands.REWIND_TO_REST_START)
                .add(PlaybackCommands.START_SEEK_FORWARD_REPEAT)
                .add(PlaybackCommands.SET_SEEK_REPEAT_FAST)
        }
        return result.setAvailableSessionCommands(sessionCommands.build()).build()
    }

    // Media3's defaults for the controller, with the library's but for search, as K4's browser root offers none
    private fun defaultCommands(session: MediaSession, trusted: Boolean): SessionCommands = when {
        session !is MediaLibrarySession -> when (trusted) {
            true -> ConnectionResult.DEFAULT_SESSION_COMMANDS
            false -> ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS
        }
        else -> when (trusted) {
            true -> ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            false -> ConnectionResult.DEFAULT_UNTRUSTED_SESSION_AND_LIBRARY_COMMANDS
        }.buildUpon()
            .remove(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH)
            .remove(SessionCommand.COMMAND_CODE_LIBRARY_GET_SEARCH_RESULT)
            .build()
    }

    // PlayerService.onGetRoot: one root for every browser, with no caller check (P4-D09)
    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val library = library ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))
        return Futures.immediateFuture(LibraryResult.ofItem(library.root, library.rootParams))
    }

    // PlayerService.onLoadChildren, a page at a time for a browser that asks for pages
    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val library = library ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))
        val children = library.children(parentId)
        val from = page.toLong() * pageSize
        val pageItems = when {
            page < 0 || pageSize <= 0 || from >= children.size -> emptyList()
            else -> children.subList(from.toInt(), minOf(children.size.toLong(), from + pageSize).toInt())
        }
        return Futures.immediateFuture(LibraryResult.ofItemList(pageItems, params))
    }

    // K4's MediaBrowserServiceCompat took every subscription, which Media3's default refuses for an item it can't get
    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        parentId: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        if (library == null) {
            return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))
        }
        if (browser.controllerVersion != ControllerInfo.LEGACY_CONTROLLER_VERSION) {
            session.notifyChildrenChanged(browser, parentId, Int.MAX_VALUE, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val action = customCommand.customAction
        if (showsNoPlaylist(session) && action !in NO_PLAYLIST_ACTIONS) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        when (action) {
            // PlayerService.onFastForward and onStop
            PlaybackCommands.ACTION_NEXT_FILE -> {
                markFinishedIfAsked(session, controller, args)
                engine.playNext()
            }
            PlaybackCommands.ACTION_STOP -> {
                if (!isM4(session, controller)) onStopFromOutside()
                session.player.stop()
            }
            PlaybackCommands.ACTION_OPEN -> return open(session, args)
            PlaybackCommands.ACTION_PREPARE -> return prepare(session, args)
            PlaybackCommands.ACTION_PLAY_ITEM -> return playItem(args)
            // PlayerFragment's swipes on the video
            PlaybackCommands.ACTION_PREVIOUS_FILE -> {
                markFinishedIfAsked(session, controller, args)
                engine.playPrevious()
            }
            PlaybackCommands.ACTION_JUMP -> return jump(args)
            // PlayerFragment's seekForward, seekBackward, seekForwardRepeat, seekBackwardRepeat, cancelSeekRepeat and
            // pressTopCorner
            PlaybackCommands.ACTION_SEEK_FORWARD -> {
                engine.cancelSpeed()
                engine.seekForward()
            }
            PlaybackCommands.ACTION_SEEK_BACKWARD -> {
                engine.cancelSpeed()
                engine.seekBackward()
            }
            PlaybackCommands.ACTION_SEEK_FORWARD_REPEAT -> seekForwardRepeat()
            PlaybackCommands.ACTION_SEEK_BACKWARD_REPEAT -> {
                engine.cancelSpeed()
                engine.seekBackwardRepeat()
            }
            PlaybackCommands.ACTION_CANCEL_SEEK_REPEAT -> engine.cancelSeekRepeat()
            PlaybackCommands.ACTION_STEP_SPEED -> engine.stepSpeed()
            // PlayerFragment's top strip back button: cancelFastForward while the speed is up, else seekBackward
            PlaybackCommands.ACTION_CANCEL_SPEED_OR_SEEK_BACKWARD -> {
                val speededUp = engine.playbackSpeed > PlaybackRules.PLAYBACK_SPEED_NORMAL
                engine.cancelSpeed()
                if (!speededUp) engine.seekBackward()
            }
            // PlayerFragment.onFling's and MainActivity.onFaceEdgeUnconfirmed's `interactive = true`
            PlaybackCommands.ACTION_TOUCHED -> engine.touch()
            // PlayerService.onCustomAction's onSeekForwardRepeat, which MainActivity turns into a stop or a start
            PlaybackCommands.ACTION_SEEK_REPEAT -> when (engine.isSeekRepeat) {
                true -> engine.cancelSeekRepeat()
                false -> seekForwardRepeat()
            }
            // the remote's, through MainActivity.onRemoteCommand to PlayerFragment's markJumpStart, markRestStart,
            // rewindToRestStart, startSeekForwardRepeat and setSeekRepeatFast, the last two with its cancelFastForward
            PlaybackCommands.ACTION_MARK_JUMP_START -> engine.markJumpStart()
            PlaybackCommands.ACTION_MARK_REST_START -> engine.markRestStart()
            PlaybackCommands.ACTION_REWIND_TO_REST_START -> return rewindToRestStart(args)
            PlaybackCommands.ACTION_START_SEEK_FORWARD_REPEAT -> {
                engine.cancelSpeed()
                engine.startSeekForwardRepeat()
            }
            PlaybackCommands.ACTION_SET_SEEK_REPEAT_FAST -> return setSeekRepeatFast(args)
            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private fun showsNoPlaylist(session: MediaSession): Boolean =
        (session.player as? SessionPlayer)?.showsNoPlaylist ?: engine.isPreloaded

    // PlayerFragment.seekForwardRepeat: a forward repeat, or fast toggled while forward seeks are counted
    private fun seekForwardRepeat() {
        engine.cancelSpeed()
        when (engine.isSeekForwardRepeat) {
            true -> engine.toggleSeekRepeatFast()
            false -> engine.seekForwardRepeat()
        }
    }

    // the mark and the move happen together here, so no position tick between them can clear the mark
    private fun markFinishedIfAsked(session: MediaSession, controller: ControllerInfo, args: Bundle) {
        if (isM4(session, controller) && args.getBoolean(PlaybackCommands.KEY_MARK_FINISHED)) {
            engine.markFinished()
        }
    }

    private fun open(session: MediaSession, args: Bundle): ListenableFuture<SessionResult> {
        val url = args.getString(PlaybackCommands.KEY_URL)
            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        val files = args.getStringArrayList(PlaybackCommands.KEY_FILES).orEmpty()
        when (val player = session.player) {
            is SessionPlayer -> player.open(url, files)
            else -> engine.open(url, files)
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    // MainActivity.onListFragmentFileListUpdated's prepareItem
    private fun prepare(session: MediaSession, args: Bundle): ListenableFuture<SessionResult> {
        val url = args.getString(PlaybackCommands.KEY_URL)
            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        val files = args.getStringArrayList(PlaybackCommands.KEY_FILES).orEmpty()
        when (val player = session.player) {
            is SessionPlayer -> player.prepare(url, files)
            else -> engine.prepare(url, files)
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private fun playItem(args: Bundle): ListenableFuture<SessionResult> {
        val url = args.getString(PlaybackCommands.KEY_URL)
            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        engine.playItem(url)
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private fun jump(args: Bundle): ListenableFuture<SessionResult> {
        if (!args.containsKey(PlaybackCommands.KEY_DISTANCE) || !args.containsKey(PlaybackCommands.KEY_VELOCITY)) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        }
        engine.jump(args.getFloat(PlaybackCommands.KEY_DISTANCE), args.getFloat(PlaybackCommands.KEY_VELOCITY))
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    // the url of the file put back, "" with no tap marked within 10 s
    private fun rewindToRestStart(args: Bundle): ListenableFuture<SessionResult> {
        if (!args.containsKey(PlaybackCommands.KEY_BEFORE)) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        }
        val url = engine.rewindToRestStart(args.getLong(PlaybackCommands.KEY_BEFORE))
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, PlaybackCommands.playItemArgs(url)))
    }

    private fun setSeekRepeatFast(args: Bundle): ListenableFuture<SessionResult> {
        if (!args.containsKey(PlaybackCommands.KEY_FAST)) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        }
        engine.cancelSpeed()
        engine.setSeekRepeatFast(args.getBoolean(PlaybackCommands.KEY_FAST))
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    // PlayerService.onPlayFromSearch: a voice "play" just resumes; and onPlayFromMediaId, which hands the item to M4.
    // The session's player itself never takes the items, since only M4's own list and player open a playlist
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaItemsWithStartPosition> {
        val item = mediaItems.singleOrNull()
        when {
            item == null -> {}
            isSearch(item) -> if (showsNoPlaylist(mediaSession)) onPlayWithNoFile() else engine.resume()
            item.mediaId != MediaItem.DEFAULT_MEDIA_ID && !isM4(mediaSession, controller) -> onPlayFromMediaId(item.mediaId)
        }
        return Futures.immediateFailedFuture(UnsupportedOperationException("M4 plays only what its list opens"))
    }

    // a search request (MediaSessionLegacyStub.createMediaItemForMediaRequest) has no media id and no URI; a
    // voice "play" can come with an empty query
    private fun isSearch(item: MediaItem): Boolean =
        item.mediaId == MediaItem.DEFAULT_MEDIA_ID && item.localConfiguration == null && item.requestMetadata.mediaUri == null

    // PlayerService.onPlay: Media3 sends Play and Pause as one command, so a request is a Play when the player shows
    // its play button; Pause is never blocked. With no file the play button always shows, so a Pause looks like a Play
    // here: M4's own is refused, and one from outside M4 goes on, a Pause to the player, which ignores it, and a Play
    // to Media3's playback resumption, which hands it to onPlayWithNoFile. Deprecated, but Media3 1.11 leaves
    // getControllerForCurrentRequest() unset when a Media3 controller's Play reaches the player, so only this callback
    // sees who sent it
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onPlayerCommandRequest(session: MediaSession, controller: ControllerInfo, playerCommand: Int): Int {
        val fromOutside = !isM4(session, controller)
        if (playerCommand == Player.COMMAND_STOP && fromOutside) onStopFromOutside()
        if (playerCommand == Player.COMMAND_PLAY_PAUSE && fromOutside && ignoresPlay()) {
            log.v(TAG, "Play or Pause from ${controller.packageName} ignored: within 2 s of a car's pick")
            return SessionError.ERROR_INVALID_STATE
        }
        if (playerCommand != Player.COMMAND_PLAY_PAUSE || !Util.shouldShowPlayButton(session.player)) {
            return SessionResult.RESULT_SUCCESS
        }
        if (fromOutside && bluetoothGuard.blocksPlay()) {
            log.v(TAG, "Play from ${controller.packageName} ignored: within 2 min of a Bluetooth connect or of boot")
            return SessionError.ERROR_PERMISSION_DENIED
        }
        if (showsNoPlaylist(session) && !fromOutside) return SessionError.ERROR_NOT_SUPPORTED
        return SessionResult.RESULT_SUCCESS
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaItemsWithStartPosition> {
        if (isForPlayback && !isM4(mediaSession, controller)) onPlayWithNoFile()
        return Futures.immediateFailedFuture(UnsupportedOperationException("M4 plays only what its list opens"))
    }

    private companion object {
        const val TAG = "PlaybackSessionCallback"
        val NO_PLAYLIST_ACTIONS = setOf(PlaybackCommands.ACTION_OPEN, PlaybackCommands.ACTION_PREPARE, PlaybackCommands.ACTION_STOP)
    }
}

// M4's own Media3 controller, not the notification's (Media3 sends it the headset's buttons) or a platform one in M4's
// process (Media3 passes media buttons on through one while the notification's isn't connected)
@OptIn(UnstableApi::class)
internal fun isM4(session: MediaSession, controller: ControllerInfo): Boolean =
    controller.uid == Process.myUid() &&
        controller.controllerVersion != ControllerInfo.LEGACY_CONTROLLER_VERSION &&
        !session.isMediaNotificationController(controller)

/**
 * The session's own commands: M4 alone opens or preloads a playlist at a file, plays another file in it, plays the
 * previous file, jumps, starts and stops a seek repeat, steps the speed, cancels it or else seeks back (quiet mode's
 * back button), marks a swipe as a touch, and takes the remote's marks, rewind, repeat start and fast set; Next file and
 * Stop are also the notification's buttons on Android 13 and later, and seek repeat, which stops a running repeat or
 * starts one, is K4's onSeekForwardRepeat for any controller Next file reaches. Only M4 may mark the file finished on
 * the way. While a playlist is only preloaded, or a Stop closed it, or none was opened, every command but open, preload
 * and Stop is refused until a playlist opens. Playlist ended goes the other way, from the session to M4's controller.
 */
object PlaybackCommands {
    const val ACTION_OPEN = "com.prettygoodcomputing.m4.player.OPEN"
    const val ACTION_PREPARE = "com.prettygoodcomputing.m4.player.PREPARE"
    const val ACTION_PLAY_ITEM = "com.prettygoodcomputing.m4.player.PLAY_ITEM"
    const val ACTION_PLAYLIST_ENDED = "com.prettygoodcomputing.m4.player.PLAYLIST_ENDED"
    const val ACTION_NEXT_FILE = "com.prettygoodcomputing.m4.player.NEXT_FILE"
    const val ACTION_PREVIOUS_FILE = "com.prettygoodcomputing.m4.player.PREVIOUS_FILE"
    const val ACTION_JUMP = "com.prettygoodcomputing.m4.player.JUMP"
    const val ACTION_STOP = "com.prettygoodcomputing.m4.player.STOP"
    const val ACTION_SEEK_REPEAT = "com.prettygoodcomputing.m4.player.SEEK_REPEAT"
    const val ACTION_SEEK_FORWARD = "com.prettygoodcomputing.m4.player.SEEK_FORWARD"
    const val ACTION_SEEK_BACKWARD = "com.prettygoodcomputing.m4.player.SEEK_BACKWARD"
    const val ACTION_SEEK_FORWARD_REPEAT = "com.prettygoodcomputing.m4.player.SEEK_FORWARD_REPEAT"
    const val ACTION_SEEK_BACKWARD_REPEAT = "com.prettygoodcomputing.m4.player.SEEK_BACKWARD_REPEAT"
    const val ACTION_CANCEL_SEEK_REPEAT = "com.prettygoodcomputing.m4.player.CANCEL_SEEK_REPEAT"
    const val ACTION_STEP_SPEED = "com.prettygoodcomputing.m4.player.STEP_SPEED"
    const val ACTION_CANCEL_SPEED_OR_SEEK_BACKWARD = "com.prettygoodcomputing.m4.player.CANCEL_SPEED_OR_SEEK_BACKWARD"
    const val ACTION_TOUCHED = "com.prettygoodcomputing.m4.player.TOUCHED"
    const val ACTION_MARK_JUMP_START = "com.prettygoodcomputing.m4.player.MARK_JUMP_START"
    const val ACTION_MARK_REST_START = "com.prettygoodcomputing.m4.player.MARK_REST_START"
    const val ACTION_REWIND_TO_REST_START = "com.prettygoodcomputing.m4.player.REWIND_TO_REST_START"
    const val ACTION_START_SEEK_FORWARD_REPEAT = "com.prettygoodcomputing.m4.player.START_SEEK_FORWARD_REPEAT"
    const val ACTION_SET_SEEK_REPEAT_FAST = "com.prettygoodcomputing.m4.player.SET_SEEK_REPEAT_FAST"
    const val KEY_URL = "url"
    const val KEY_FILES = "files"
    const val KEY_MARK_FINISHED = "markFinished"
    const val KEY_DISTANCE = "distance"
    const val KEY_VELOCITY = "velocity"
    const val KEY_BEFORE = "before"
    const val KEY_FAST = "fast"

    val OPEN = SessionCommand(ACTION_OPEN, Bundle.EMPTY)
    val PREPARE = SessionCommand(ACTION_PREPARE, Bundle.EMPTY)
    val PLAY_ITEM = SessionCommand(ACTION_PLAY_ITEM, Bundle.EMPTY)
    val PLAYLIST_ENDED = SessionCommand(ACTION_PLAYLIST_ENDED, Bundle.EMPTY)
    val NEXT_FILE = SessionCommand(ACTION_NEXT_FILE, Bundle.EMPTY)
    val PREVIOUS_FILE = SessionCommand(ACTION_PREVIOUS_FILE, Bundle.EMPTY)
    val JUMP = SessionCommand(ACTION_JUMP, Bundle.EMPTY)
    val STOP = SessionCommand(ACTION_STOP, Bundle.EMPTY)
    val SEEK_REPEAT = SessionCommand(ACTION_SEEK_REPEAT, Bundle.EMPTY)
    val SEEK_FORWARD = SessionCommand(ACTION_SEEK_FORWARD, Bundle.EMPTY)
    val SEEK_BACKWARD = SessionCommand(ACTION_SEEK_BACKWARD, Bundle.EMPTY)
    val SEEK_FORWARD_REPEAT = SessionCommand(ACTION_SEEK_FORWARD_REPEAT, Bundle.EMPTY)
    val SEEK_BACKWARD_REPEAT = SessionCommand(ACTION_SEEK_BACKWARD_REPEAT, Bundle.EMPTY)
    val CANCEL_SEEK_REPEAT = SessionCommand(ACTION_CANCEL_SEEK_REPEAT, Bundle.EMPTY)
    val STEP_SPEED = SessionCommand(ACTION_STEP_SPEED, Bundle.EMPTY)
    val CANCEL_SPEED_OR_SEEK_BACKWARD = SessionCommand(ACTION_CANCEL_SPEED_OR_SEEK_BACKWARD, Bundle.EMPTY)
    val TOUCHED = SessionCommand(ACTION_TOUCHED, Bundle.EMPTY)
    val MARK_JUMP_START = SessionCommand(ACTION_MARK_JUMP_START, Bundle.EMPTY)
    val MARK_REST_START = SessionCommand(ACTION_MARK_REST_START, Bundle.EMPTY)
    val REWIND_TO_REST_START = SessionCommand(ACTION_REWIND_TO_REST_START, Bundle.EMPTY)
    val START_SEEK_FORWARD_REPEAT = SessionCommand(ACTION_START_SEEK_FORWARD_REPEAT, Bundle.EMPTY)
    val SET_SEEK_REPEAT_FAST = SessionCommand(ACTION_SET_SEEK_REPEAT_FAST, Bundle.EMPTY)

    fun moveArgs(markFinished: Boolean): Bundle = Bundle().apply { putBoolean(KEY_MARK_FINISHED, markFinished) }

    fun jumpArgs(distance: Float, velocity: Float): Bundle = Bundle().apply {
        putFloat(KEY_DISTANCE, distance)
        putFloat(KEY_VELOCITY, velocity)
    }

    fun rewindArgs(before: Long): Bundle = Bundle().apply { putLong(KEY_BEFORE, before) }

    fun fastArgs(fast: Boolean): Bundle = Bundle().apply { putBoolean(KEY_FAST, fast) }

    fun playItemArgs(url: String): Bundle = Bundle().apply { putString(KEY_URL, url) }

    fun openArgs(url: String, files: List<String>): Bundle = Bundle().apply {
        putString(KEY_URL, url)
        putStringArrayList(KEY_FILES, ArrayList(files))
    }
}
