package com.prettygoodcomputing.m4.player

import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser

/**
 * K4's PlayerService on Media3: hosts step 8's engine in a media session for as long as the service lives. M4 binds it
 * only while the player is open, so there is no background playback (P2-D07). Only M4 itself may open a playlist.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var engine: PlayerEngine
    private lateinit var player: SessionPlayer
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        val log = M4Application.log
        engine = PlayerEngine(
            this,
            M4Application.fileItems,
            M4Application.folderSettings,
            M4Application.streamingServer::resolve,
            log,
            PlaylistEndCloser(ClockTimers()) { log.v(TAG, "playlist ended") },
        )
        player = SessionPlayer(engine, M4Application.fileItems, ::isCarUiMode, ::shutDown)
        session = MediaSession.Builder(this, player)
            .setCallback(PlaybackSessionCallback(engine, M4Application.bluetoothPlayGuard, log))
            .build()
    }

    override fun onGetSession(controllerInfo: ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        player.stop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        session?.release()
        session = null
        super.onDestroy()
    }

    // PlayerService.stopForegroundService: releasing the session disconnects every controller, so M4's own lets the
    // service go, and the notification goes with the session
    private fun shutDown() {
        handler.post {
            session?.release()
            session = null
            stopSelf()
        }
    }

    private fun isCarUiMode(): Boolean =
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_CAR

    private companion object {
        const val TAG = "PlaybackService"
    }
}

/**
 * PlayerService.MediaSessionCallback's checks: only M4 itself may open a playlist, a voice "play" just resumes, and Play
 * from outside M4 (headset, car, the notification) is ignored while the Bluetooth guard holds. M4's own screens call
 * the player directly in K4, not onPlay, so M4's own controller always plays.
 */
@OptIn(UnstableApi::class)
class PlaybackSessionCallback(
    private val engine: PlayerHolder,
    private val bluetoothGuard: BluetoothPlayGuard,
    private val log: M4Log,
) : MediaSession.Callback {
    override fun onConnect(session: MediaSession, controller: ControllerInfo): ConnectionResult {
        if (controller.uid != Process.myUid()) return super.onConnect(session, controller)
        return ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(
                ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(PlaybackCommands.OPEN).build(),
            )
            .build()
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        if (customCommand.customAction != PlaybackCommands.ACTION_OPEN) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        val url = args.getString(PlaybackCommands.KEY_URL)
            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        engine.open(url, args.getStringArrayList(PlaybackCommands.KEY_FILES).orEmpty())
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    // PlayerService.onPlayFromSearch: a voice "play" just resumes. Every request to play other items is refused,
    // since only M4's own list picks what plays
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaItemsWithStartPosition> {
        if (mediaItems.singleOrNull()?.let(::isSearch) == true) {
            engine.resume()
        }
        return Futures.immediateFailedFuture(UnsupportedOperationException("M4 plays only what its list opens"))
    }

    // a search request (MediaSessionLegacyStub.createMediaItemForMediaRequest) has no media id and no URI; a
    // voice "play" can come with an empty query
    private fun isSearch(item: MediaItem): Boolean =
        item.mediaId == MediaItem.DEFAULT_MEDIA_ID && item.localConfiguration == null && item.requestMetadata.mediaUri == null

    // PlayerService.onPlay: Media3 sends Play and Pause as one command, so a request is a Play when the player shows
    // its play button; Pause is never blocked. Deprecated, but Media3 1.11 leaves getControllerForCurrentRequest()
    // unset when a Media3 controller's Play reaches the player, so only this callback sees who sent it
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onPlayerCommandRequest(session: MediaSession, controller: ControllerInfo, playerCommand: Int): Int {
        if (playerCommand == Player.COMMAND_PLAY_PAUSE && Util.shouldShowPlayButton(session.player) &&
            !isM4(session, controller) && bluetoothGuard.blocksPlay()
        ) {
            log.v(TAG, "Play from ${controller.packageName} ignored: within 2 min of a Bluetooth connect or of boot")
            return SessionError.ERROR_PERMISSION_DENIED
        }
        return SessionResult.RESULT_SUCCESS
    }

    // M4's own Media3 controller, not the notification's (Media3 sends it the headset's buttons) or a platform one in
    // M4's process (Media3 passes media buttons on through one while the notification's isn't connected)
    private fun isM4(session: MediaSession, controller: ControllerInfo): Boolean =
        controller.uid == Process.myUid() &&
            controller.controllerVersion != ControllerInfo.LEGACY_CONTROLLER_VERSION &&
            !session.isMediaNotificationController(controller)

    private companion object {
        const val TAG = "PlaybackSessionCallback"
    }
}

/** The session commands only M4 sends: open a playlist at a file. */
object PlaybackCommands {
    const val ACTION_OPEN = "com.prettygoodcomputing.m4.player.OPEN"
    const val KEY_URL = "url"
    const val KEY_FILES = "files"

    val OPEN = SessionCommand(ACTION_OPEN, Bundle.EMPTY)

    fun openArgs(url: String, files: List<String>): Bundle = Bundle().apply {
        putString(KEY_URL, url)
        putStringArrayList(KEY_FILES, ArrayList(files))
    }
}
