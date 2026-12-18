package com.prettygoodcomputing.m4

import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Rational
import android.view.Display
import android.view.OrientationEventListener
import android.view.Surface
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.prettygoodcomputing.m4.core.StartupPermissions
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.SelectionSwipe
import com.prettygoodcomputing.m4.core.player.AutoPlay
import com.prettygoodcomputing.m4.core.player.FlipListener
import com.prettygoodcomputing.m4.core.player.LandscapeSide
import com.prettygoodcomputing.m4.core.player.LandscapeSideListener
import com.prettygoodcomputing.m4.core.player.ListVolumeDown
import com.prettygoodcomputing.m4.core.player.ListMediaButtons
import com.prettygoodcomputing.m4.core.player.PictureInPictureAspect
import com.prettygoodcomputing.m4.core.player.VolumeKey
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.folders.FoldersActivity
import com.prettygoodcomputing.m4.list.FolderListModel
import com.prettygoodcomputing.m4.list.ListScreen
import com.prettygoodcomputing.m4.list.ListSlide
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.player.InfoClock
import com.prettygoodcomputing.m4.player.PictureInPictureWindow
import com.prettygoodcomputing.m4.player.PlaybackConnection
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.player.PlayerScreen
import com.prettygoodcomputing.m4.player.PlayerScreenState
import com.prettygoodcomputing.m4.player.SystemBrightness
import com.prettygoodcomputing.m4.player.VideoZoomState
import com.prettygoodcomputing.m4.player.WideScreenAdjustment
import com.prettygoodcomputing.m4.player.muteMusic
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.settings.SettingsActivity
import kotlinx.coroutines.Dispatchers

class MainActivity : ComponentActivity() {
    internal val playback by lazy {
        PlaybackConnection(this, M4Application.fileItems, M4Application.log).also { it.onClose = ::onPlaybackClosed }
    }

    internal val list by lazy {
        FolderListModel(
            M4Application.folderSettings,
            M4Application.fileItems,
            M4Application.fileLists,
            M4Application.mediaScan::scan,
            lifecycleScope,
            Dispatchers.IO,
            ClockTimers(),
            M4Application.listActions,
            System::currentTimeMillis,
        ).also { list ->
            list.onPlay = ::playFromList
            list.onPrepare = ::prepareLastPlayed
            list.onAction = ::cancelAutoPlay
        }
    }

    // the toolbar's and the player's brightness swipes
    internal val brightness by lazy { SystemBrightness(applicationContext, M4Application.log) }

    private val mediaButtons by lazy {
        val doubleTap = ViewConfiguration.getDoubleTapTimeout().toLong()
        ListMediaButtons(ClockTimers(), doubleTap, onPlay = ::playFromMediaButton, onStop = ::stopFromMediaButton)
    }

    // the video's zoom and the wide screen's padding, kept from one player show to the next as K4's player fragment
    // keeps its view
    internal val videoZoom = VideoZoomState()
    internal val wideScreen = WideScreenAdjustment()

    // the player screen's state while it shows (K4's mPlayerFragmentActive), null with the list
    private var player by mutableStateOf<PlayerScreenState?>(null)

    internal val playerShown: Boolean
        get() = player != null

    private val remoteCommands by lazy {
        ScreenRemoteCommands(
            playback,
            { player },
            { quietMode() },
            closePlayer = { blankScreen -> closePlayer(exitApp = blankScreen, blankScreenIfQuietMode = blankScreen, silence = false) },
            selectItem = ::selectRewound,
            list = remoteList,
        )
    }

    // K4's onRemoteCommand with no player open: the play button, the selection's moves, exitApp, the blank screen
    // unmuted and onKeyDown's list branch
    private val remoteList = object : ScreenRemoteCommands.RemoteList {
        override fun playLastItem() {
            blankScreen.remove()
            list.playSelected()
        }

        override fun selectAdjacent(direction: Int, distance: Float, velocity: Float) {
            val density = resources.displayMetrics.density
            list.remoteAdjacent(direction, SelectionSwipe.getRows(distance / density, velocity / density))?.let(::selectFromRemote)
        }

        override fun selectOpposite() {
            list.remoteOpposite()?.let(::selectFromRemote)
        }

        override fun exit() = exitFromList()

        override fun blank() = showBlankScreen(silence = false)

        override fun pressVolumeKey(key: VolumeKey) = list.pressVolumeKey(key)
    }

    // TimeProfile.quietMode, which turns picture-in-picture, the right strip's swipes and the swipe up's push off
    internal var quietMode: () -> Boolean = { M4Application.timeProfile.quietMode() }

    private var inPictureInPicture by mutableStateOf(false)

    // K4's blankScreenPanel, over the list, the player and the drawer
    internal val blankScreen = BlankScreenState()

    // App.mute: the music stream to 0, with Android's volume panel when showUi
    internal var mute: (showUi: Boolean) -> Unit = { showUi -> muteMusic(this, showUi) }

    // mScreenOffBroadcastReceiver: the screen turned off while the blank screen shows closes M4, keeping deleted records
    private var screenOffReceiver: BroadcastReceiver? = null

    // PlayerController.interactive = true, the player's file counted as touched
    internal var touched: () -> Unit = { playback.touched() }

    // a flip closes the player only once the phone has been seen away from that side since the player showed, so a phone
    // already lying face down (or up) isn't taken for a flip by the first readings or a nudge
    private var faceDownArmed = false
    private var faceUpArmed = false

    // Sensey's flip detection, from onCreate to onDestroy
    internal val flipSensor by lazy { FlipSensor(this, flipListener) }

    // mLastVolumeDown, for the screen's lifetime
    private val listVolumeDown = ListVolumeDown(SystemClock::elapsedRealtime)

    // MainActivity.mAutoPlayCancelled, for the screen's lifetime
    private var autoPlayCancelled = false

    // MainActivity.mAutoPlaySnackbar: the file name the auto-play bar shows, kept through its slide out, the file it
    // plays with its folder, how long it shows and its time
    private var autoPlayBarName by mutableStateOf("")
    private var autoPlayBarShown by mutableStateOf(false)

    // RemoteControlServer.connected, read by updateActionBarImpl
    private var remoteConnected by mutableStateOf(false)
    private var autoPlayBarItem: Pair<String, String>? = null
    private var autoPlayBarMillis = 0L
    private var autoPlayBarTime: Cancelable? = null
    private val autoPlayTimers by lazy { ClockTimers() }

    // the animation M4 closed with after a push, K4's push up
    internal var pushCloseAnimation = 0
        private set

    // MainActivity.mOrientationEventListener: the angle the device is held at, for the side the player picks itself
    // when lying back
    private val landscapeSide by lazy { LandscapeSideListener(ClockTimers(), ::applyLandscapeSide) }
    internal lateinit var orientationListener: OrientationEventListener
        private set

    // PlayerFragment.enterPictureInPicture's window: entered with the shape, or, already in it, given the new shape
    private val pictureInPicture = object : PictureInPictureWindow {
        override val isInPictureInPicture: Boolean
            get() = inPictureInPicture

        override fun enter(aspect: PictureInPictureAspect) {
            val params = PictureInPictureParams.Builder().setAspectRatio(Rational(aspect.width, aspect.height)).build()
            if (!isInPictureInPictureMode) enterPictureInPictureMode(params) else setPictureInPictureParams(params)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            M4Theme {
                val state = player
                Box(Modifier.fillMaxSize()) {
                    ListSlide(
                        listShown = state == null,
                        list = {
                            ListScreen(
                                list,
                                M4Application::folderName,
                                M4Application.folderTotals,
                                onExit = ::exitFromList,
                                onExitApp = ::exitFromDrawer,
                                onBack = ::finish,
                                onFolders = ::openFolders,
                                onSettings = ::openSettings,
                                onMediaButton = mediaButtons::press,
                                onMediaButtonRelease = mediaButtons::release,
                                brightness = brightness,
                                active = state == null,
                                autoPlayBar = autoPlayBarName,
                                autoPlayBarShown = autoPlayBarShown,
                                onCancelAutoPlay = ::cancelAutoPlay,
                                onAutoPlayBarSlid = ::autoPlayBarSlid,
                                onToolbarLongPress = ::toolbarLongPress,
                                volumeDown = listVolumeDown,
                                onSecondVolumeDownAtZero = ::secondVolumeDownAtZero,
                                blankScreenShown = { blankScreen.isShown },
                                onRevealBlankScreen = blankScreen::remove,
                                remoteConnected = { remoteConnected },
                            )
                        },
                    ) {
                        if (state != null) {
                            BackHandler(onBack = ::leavePlayer)
                            PlayerScreen(
                                playback,
                                onFinish = ::closePlayer,
                                onExitOrBlankScreen = { closePlayer(exitApp = true, blankScreenIfQuietMode = true) },
                                onPushToBackground = ::pushToBackground,
                                state = state,
                                brightness = brightness,
                                zoom = videoZoom,
                                wideScreen = wideScreen,
                                pictureInPicture = pictureInPicture,
                                quietMode = { quietMode() },
                            )
                        }
                    }
                    BlankScreen(blankScreen, onExit = { exitApp(removeDeleted = false) })
                }
            }
        }
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) = onOrientation(orientation)
        }
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
        flipSensor.start()
        if (savedInstanceState == null) requestStartupPermissions()
        PlaybackService.start(this)
    }

    internal fun onOrientation(degrees: Int) = landscapeSide.onOrientation(degrees)

    // applyLandscapeSide: asked for only where Android didn't turn the screen; it stays until the player locks
    // landscape again (PlayerWindow) or closes
    private fun applyLandscapeSide(side: LandscapeSide) {
        val rotated = player != null && playback.isRotated
        val rotation = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val request = LandscapeSideListener.toRequest(side, player != null, isInPictureInPictureMode, rotated, rotation) ?: return
        M4Application.log.v(TAG, "applyLandscapeSide() side = $request")
        requestedOrientation = when (request) {
            LandscapeSide.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            LandscapeSide.REVERSE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        }
    }

    // MainActivity.playItem and PlayerFragment.playItem: with the player showing, url plays in the open playlist;
    // otherwise the player shows with its overlay and opens the playlist at url
    fun play(url: String, files: List<String>) {
        if (player != null) {
            playback.playItem(url)
            return
        }
        cancelAutoPlay()
        setExcludeFromRecents(list.folderIndex != 0)
        showPlayer()
        playback.open(url, files)
    }

    // onListFragmentFileListUpdated: only with the player closed and auto play not cancelled
    private fun prepareLastPlayed(url: String, files: List<String>) {
        if (AutoPlay.preparesLastItem(player != null, autoPlayCancelled)) playback.prepare(url, files)
    }

    // a play from the list acts only while it shows, so a volume key's repeat before the player covers it does nothing
    private fun playFromList(url: String, files: List<String>) {
        if (player == null) play(url, files)
    }

    // PlayerService.onPlay, sent to MainActivity's list branch: ignored while the Bluetooth guard holds, as from a
    // headset or car
    private fun playFromMediaButton() {
        if (player == null && !M4Application.bluetoothPlayGuard.blocksPlay()) list.playListedSelection()
    }

    // the list's play button long press and toolbar tap: MainActivity.exitApp(), so deleted records are kept
    private fun exitFromList() {
        if (player == null) exitApp(removeDeleted = false)
    }

    // the drawer's Exit: MainActivity.exitApp(true), so deleted records go; nothing plays with the list, so there is
    // nothing to stop here
    internal fun exitFromDrawer() {
        if (player == null) exitApp(removeDeleted = true)
    }

    // Stop from a media button: PlayerFragment.exitPlayer(true), then MainActivity.exitApp(true), so deleted records go
    private fun stopFromMediaButton() {
        if (player != null) playback.stop()
        exitApp(removeDeleted = true)
    }

    // Back in the player: K4's finish(), whose onStop stops the player and closes M4 with its task, done here before the
    // activity is finishing so that exitApp still removes the task
    private fun leavePlayer() {
        playback.stop()
        exitApp(removeDeleted = true)
    }

    // MainActivity.onPlayerFragmentFinish with pushToBackground, after the player's swipe up: the file plays on in the
    // service and M4 closes with K4's push up, keeping its task; a push the service doesn't take, as no playlist shows
    // there yet, stops the player, as releaseHandOff, and the list shows
    internal fun pushToBackground() {
        if (player == null) return
        player = null
        cancelAutoPlay()
        list.playerClosed(M4Application.folderSettings.lastPlayItem())
        M4Application.fileItems.save()
        if (!PlaybackService.push()) {
            M4Application.log.v(TAG, "pushToBackground() not taken")
            playback.stop()
            return
        }
        pushCloseAnimation = R.anim.push_up_out
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, pushCloseAnimation)
        }
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, pushCloseAnimation)
        }
    }

    // the list branch of K4's onStop and onPlay callbacks: a Stop from outside M4 closes it, with the player open
    // through the session's release and onPlaybackClosed; a Play from outside M4 plays the list's saved selection, as
    // the session shows no file only with the list. In split screen or picture-in-picture, the volume turned down to 0
    // paused the player's file: PlayerController.updatePosition's exitApp(), whose onStop then stops and closes the player.
    // Untouched at night, the player's file stopped at its end: PlayerFragment.onPlayerNonInteractive's finish(true, true),
    // the player stopped and closed to the blank screen in quiet mode, else M4 closed.
    // The repeat button's onBrightnessControl toggles the brightness, list or player. A car's onPlayFromMediaId plays
    // the item. onRemoteConnectionChanged updates the toolbar's glyph, and onRemoteCommand takes the remote's commands,
    // the list's none once the screen is finishing, as a push or an exit leaves it until onStop (P5-D55)
    private val sessionScreen = object : PlaybackService.Screen {
        override fun sessionStopped() {
            if (player == null) exitApp(removeDeleted = true)
        }

        override fun play() = list.playListedSelection()

        override val isWindowed: Boolean
            get() = isInMultiWindowMode || isInPictureInPictureMode

        override fun zeroVolume() = exitApp(removeDeleted = false)

        override fun asleep() {
            if (player != null) exitPlayerOrBlankScreen()
        }

        override fun toggleBrightness() = brightness.toggle()

        override fun playFromCar(url: String) = playPicked(url)

        override fun remoteConnectionChanged(connected: Boolean) {
            remoteConnected = connected
        }

        override fun remoteCommand(command: RemoteCommand) {
            if (player != null || !isFinishing) remoteCommands.onRemoteCommand(command)
        }
    }

    // the onPlayFromMediaId branches: with the player showing, an item of the folder it plays from plays in its playlist,
    // and one of another folder closes it and plays that folder's list; with the list, the item plays with the page's
    // list, listed there or not
    private fun playPicked(url: String) {
        M4Application.log.v(TAG, "playPicked() url = $url, player shown = ${player != null}")
        if (player == null) {
            list.onPlay(url, list.fileList(list.currentFolder))
            return
        }
        val folder = FolderUrls.parseSelectedFolder(url)
        if (folder == M4Application.folderSettings.lastSelectedFolder()) {
            playback.playItem(url)
            return
        }
        playback.stop()
        closePlayer(exitApp = false)
        play(url, list.fileList(folder))
    }

    // MainActivity.onStart: the toolbar's glyph as the remote is connected now, its changes missed while stopped; with
    // auto play, a playlist pushed to the background goes back to the player if the service gives it, else it stops
    // (P4-D03) and the auto-play bar plays the last file
    override fun onStart() {
        super.onStart()
        PlaybackService.screen = sessionScreen
        remoteConnected = PlaybackService.remoteConnected
        registerScreenOffReceiver()
        val fromNotification = intent?.action == Intent.ACTION_VIEW && !intent?.dataString.isNullOrEmpty()
        val autoPlay = AutoPlay.isOn(M4Application.timeProfile.dayTimeAutoPlay(), fromNotification, isInMultiWindowMode, autoPlayCancelled)
        val handedBack = PlaybackService.takeBackground(autoPlay, M4Application.folderSettings.selectedFolderAt(0))
        when {
            handedBack != null -> resumeFromBackground(handedBack)
            autoPlay -> autoPlay(fromNotification)
        }
    }

    // MainActivity.autoPlay: the last played file of the first folder, named in a bar with Cancel; the bar leaving
    // without a Cancel plays it if its folder's list has it
    private fun autoPlay(fromNotification: Boolean) {
        val settings = M4Application.folderSettings
        val folder = settings.lastSelectedFolder()
        val item = AutoPlay.lastItem(folder, settings.selectedFolderAt(0), settings.lastPlayItem()) ?: return
        autoPlayBarTime?.cancel()
        autoPlayBarTime = null
        autoPlayBarItem = folder to item
        autoPlayBarMillis = AutoPlay.barMillis(fromNotification)
        autoPlayBarName = LibraryText.formatFileName(item)
        autoPlayBarShown = true
    }

    // the auto-play snackbar's onViewShown, at its slide in's end, which starts its time, and its onDismissed, at its
    // slide out's end
    private fun autoPlayBarSlid(slidIn: Boolean) {
        if (slidIn) {
            if (autoPlayBarShown) {
                autoPlayBarTime?.cancel()
                autoPlayBarTime = autoPlayTimers.post(autoPlayBarMillis) {
                    autoPlayBarTime = null
                    autoPlayBarShown = false
                }
            }
            return
        }
        val (folder, item) = autoPlayBarItem ?: return
        autoPlayBarItem = null
        val files = list.fileList(folder)
        val plays = AutoPlay.playsAfterBar(autoPlayCancelled, files, item)
        autoPlayCancelled = true
        if (plays) list.onPlay(item, files)
    }

    // MainActivity.resumeFromBackground: the first folder's page, and the player with its overlay on the playing file
    private fun resumeFromBackground(url: String) {
        list.selectFolder(0)
        cancelAutoPlay()
        setExcludeFromRecents(false)
        showPlayer()
        playback.attach(url)
    }

    // MainActivity.showPlayer: the player with its overlay, neither side armed for a flip
    private fun showPlayer() {
        faceDownArmed = false
        faceUpArmed = false
        player = PlayerScreenState(clock = InfoClock(this)).apply { showOverlay() }
    }

    // MainActivity.showBlankScreen(VISIBLE): unless it already shows, its time is kept and the music stream muted
    // without the volume panel, unless silence is false, as the remote's Blank asks (mMuteOnBlankScreen)
    internal fun showBlankScreen(immediate: Boolean = false, silence: Boolean = true) {
        if (blankScreen.show(immediate, SystemClock.elapsedRealtime()) && silence) mute(false)
    }

    // PlayerFragment.exitPlayer(true, true): the player stopped and closed to the blank screen in quiet mode, else M4
    // closed
    private fun exitPlayerOrBlankScreen() {
        playback.stop()
        closePlayer(exitApp = true, blankScreenIfQuietMode = true)
    }

    // MainActivity's FlipListener, in quiet mode: face down or up closes the player to the blank screen once that side
    // is armed, and blanks the list; standing on an edge within 10 s of the blank screen showing removes it, and keeps
    // the player's file touched while it stays there
    private val flipListener = object : FlipListener {
        override fun onFaceDown() = flipped(faceDownArmed)

        override fun onFaceUp() = flipped(faceUpArmed)

        override fun onNotFaceDown() {
            faceDownArmed = true
        }

        override fun onNotFaceUp() {
            faceUpArmed = true
        }

        override fun onFaceEdge() {
            when {
                !actsOnFlip() -> return
                !blankScreen.isShown -> return
                !quietMode() -> return
                SystemClock.elapsedRealtime() - blankScreen.shownAt > SHORT_FACE_DOWN_TIME -> return
                else -> blankScreen.remove()
            }
        }

        override fun onFaceEdgeUnconfirmed() {
            if (player != null) touched()
        }
    }

    private fun flipped(armed: Boolean) {
        when {
            !actsOnFlip() -> return
            !quietMode() -> return
            player != null -> if (armed) exitPlayerOrBlankScreen()
            !blankScreen.isShown -> showBlankScreen()
        }
    }

    // not behind Settings or Folders, nor while a push finishes the screen (P5-D55)
    private fun actsOnFlip() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isFinishing

    // ActionBarGestureListener.onLongPress, only while the list shows: the blank screen in quiet mode, else the music
    // stream muted with the volume panel
    private fun toolbarLongPress() {
        if (player != null) return
        if (quietMode()) showBlankScreen() else mute(true)
    }

    // onKeyDown's second volume down at 0 in the list, only while it shows: the blank screen at once in quiet mode, else
    // exitApp(), keeping deleted records
    private fun secondVolumeDownAtZero() {
        if (player != null) return
        if (quietMode()) showBlankScreen(immediate = true) else exitFromList()
    }

    // MainActivity.onResume: the blank screen removed, the list refreshed, and opening M4 at night with a dim screen
    // mutes, at most once in 12 h
    override fun onResume() {
        super.onResume()
        blankScreen.remove()
        list.resume(SystemClock.elapsedRealtime())
        if (M4Application.timeProfile.nightTimeSilence()) mute(true)
    }

    // MainActivity.onPause and onUserLeaveHint: the changed records saved, deleted ones kept
    override fun onPause() {
        super.onPause()
        list.pause(SystemClock.elapsedRealtime())
        M4Application.fileItems.save()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        M4Application.fileItems.save()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPictureInPicture = isInPictureInPictureMode
    }

    // PlayerFragment.onStop: leaving the player stops it and closes M4
    override fun onStop() {
        super.onStop()
        if (PlaybackService.screen === sessionScreen) PlaybackService.screen = null
        cancelAutoPlay()
        mediaButtons.cancel()
        if (player != null) {
            playback.stop()
            closePlayer(exitApp = true)
        }
    }

    override fun onDestroy() {
        flipSensor.stop()
        unregisterScreenOffReceiver()
        orientationListener.disable()
        landscapeSide.cancel()
        playback.release()
        super.onDestroy()
    }

    // the session closed the player: the playlist ended or couldn't open (to the list), or it stopped on its own, from
    // the notification or a headset (out of M4, as K4's onStop callback runs exitPlayer(true))
    private fun onPlaybackClosed(exitApp: Boolean) {
        if (player == null) return
        playback.stop()
        closePlayer(exitApp)
    }

    // MainActivity.onPlayerFragmentFinish, once the player was stopped: exitApp, or the list with the records saved and
    // the file that played selected; asked for, quiet mode turns the exit into the list with the file that played
    // selected under the blank screen, leaving the records and Recents as they are, muted unless silence is false
    internal fun closePlayer(exitApp: Boolean, blankScreenIfQuietMode: Boolean = false, silence: Boolean = true) {
        if (player == null) return
        player = null
        cancelAutoPlay()
        when {
            exitApp && blankScreenIfQuietMode && quietMode() -> {
                list.playerClosed(M4Application.folderSettings.lastPlayItem())
                showBlankScreen(silence = silence)
            }
            exitApp -> exitApp(removeDeleted = true)
            else -> {
                M4Application.fileItems.save()
                PlaybackService.backgroundStopped()
                list.playerClosed(M4Application.folderSettings.lastPlayItem())
                setExcludeFromRecents(false)
            }
        }
    }

    // MainActivity.selectItemFromRemote: auto play cancelled and the blank screen removed before the file is selected
    private fun selectFromRemote(url: String) {
        cancelAutoPlay()
        blankScreen.remove()
        list.selectFromRemote(url)
    }

    // the remote's Blank: setSelectedItem and saveDatabase for the file its rewind put back, once the list shows
    private fun selectRewound(url: String) {
        if (player != null) return
        list.playerClosed(url)
        M4Application.fileItems.save()
    }

    // registered from onStart until it fires or the screen is destroyed
    private fun registerScreenOffReceiver() {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!blankScreen.isShown) return
                blankScreen.remove()
                unregisterScreenOffReceiver()
                exitApp(removeDeleted = false)
            }
        }
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_EXPORTED)
        screenOffReceiver = receiver
    }

    private fun unregisterScreenOffReceiver() {
        screenOffReceiver?.let(::unregisterReceiver)
        screenOffReceiver = null
    }

    // MainActivity.cancelAutoPlay, which dismisses the auto-play bar; the list's actions, drawer and sort popup call it
    private fun cancelAutoPlay() {
        autoPlayCancelled = true
        autoPlayBarTime?.cancel()
        autoPlayBarTime = null
        autoPlayBarShown = false
    }

    // MainActivity.setExcludeFromRecents: playing from any folder but the first keeps M4 out of Recents until the player
    // closes to the list
    private fun setExcludeFromRecents(exclude: Boolean) {
        getSystemService(ActivityManager::class.java).appTasks
            .filter { task -> runCatching { task.taskInfo?.baseActivity?.packageName }.getOrNull() == packageName }
            .forEach { task -> runCatching { task.setExcludeFromRecents(exclude) } }
    }

    // MainActivity.exitApp, which also stops the service shortly after, unless a newer screen took it; an activity
    // already finishing (a notification tap clears the task) leaves the task
    private fun exitApp(removeDeleted: Boolean) {
        M4Application.fileItems.save(removeDeleted)
        if (PlaybackService.screen.let { it == null || it === sessionScreen }) PlaybackService.stopLater()
        if (!isFinishing) finishAndRemoveTask()
    }

    // the Folders screen's result: the pages rebuilt on the same folder if it's still selected, else the first
    private val foldersRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            list.setSelectedFolders(data.getStringArrayExtra(FoldersActivity.EXTRA_SELECTED_FOLDERS)?.toList().orEmpty())
        }
    }

    // back from Settings, however it closed: the server may have changed, so it's probed again, and the list is redrawn,
    // since quiet mode, and with it the rows' thumbnails, could have been turned on or off
    private val settingsRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        M4Application.streamingServer.refreshAsync()
        list.notifyDataSetChanged()
    }

    // the drawer's Folders and Settings, each of which cancels auto play first
    private fun openFolders() {
        cancelAutoPlay()
        foldersRequest.launch(FoldersActivity.newIntent(this))
    }

    private fun openSettings() {
        cancelAutoPlay()
        settingsRequest.launch(SettingsActivity.newIntent(this))
    }

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        M4Application.log.v(TAG, "startup permissions $results")
    }

    private fun requestStartupPermissions() {
        val missing = StartupPermissions.toRequest(Build.VERSION.SDK_INT) {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionRequest.launch(missing.toTypedArray())
    }

    private companion object {
        const val TAG = "M4MainActivity"

        // MainActivity.SHORT_FACE_DOWN_TIME
        const val SHORT_FACE_DOWN_TIME = 10_000L
    }
}
