package com.prettygoodcomputing.m4.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore

/**
 * M4's MediaController on PlaybackService. It connects when a playlist opens or is preloaded, which starts the service,
 * and lets the service go when the service shuts down (Stop) or the screen releases it. While it connects, and after an
 * open until the session shows a file, the player counts as playing, as K4's plays at once, and the screen's controls
 * wait for the connection; Stop drops a connection still under way, so its playlist never opens, and any action still
 * waiting for it. A stopped connection is set aside until its session lets it go, and a playlist opened meanwhile
 * connects only then, so it never lands on the stopping session.
 * onClose tells the screen to close the player: to the list when the playlist ended or couldn't open, out of M4 when
 * the session stopped on its own (the notification's Stop, a headset). Call it on the main thread.
 */
class PlaybackConnection(
    context: Context,
    private val fileItems: FileItemStore,
    private val log: M4Log,
    private val token: (Context) -> SessionToken = { SessionToken(it, ComponentName(it, PlaybackService::class.java)) },
) : PlayerControls {
    private val context = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(this.context)
    private var pending: ListenableFuture<MediaController>? = null
    private var connected by mutableStateOf<MediaController?>(null)

    // the connection a Stop went to, until its session disconnects it, and what then connects
    private var stopping: ListenableFuture<MediaController>? = null
    private var afterStopped: (() -> Unit)? = null

    // read by url, isPlaying and videoSize, so the screen redraws when the file, play state or video size changes
    private var playerChanges by mutableIntStateOf(0)

    // read by seekRepeat, so the screen redraws when the session's extras change
    private var extrasChanges by mutableIntStateOf(0)

    private var openingUrl = ""

    var onClose: (exitApp: Boolean) -> Unit = {}

    /** The controller once its connection completes, or null before then or with no connection. */
    val controller: MediaController?
        get() = pending?.let(::connectedOrNull)

    private val isConnecting: Boolean
        get() = pending != null && connected == null

    fun open(url: String, files: List<String>) {
        openingUrl = url
        withController {
            checkResult("open", it.sendCustomCommand(PlaybackCommands.OPEN, PlaybackCommands.openArgs(url, files)))
        }
    }

    // PlayerFragment.adoptItem: the playlist the service took back from the background plays on, so nothing opens
    fun attach(url: String) {
        openingUrl = url
        withController {}
    }

    // PlayerFragment.prepareItem: the session keeps it out of sight until a playlist opens
    fun prepare(url: String, files: List<String>) = withController {
        it.sendCustomCommand(PlaybackCommands.PREPARE, PlaybackCommands.openArgs(url, files))
    }

    // PlayerController.playItem: url in the open playlist
    fun playItem(url: String) = act {
        checkResult("playItem", it.sendCustomCommand(PlaybackCommands.PLAY_ITEM, PlaybackCommands.playItemArgs(url)))
    }

    override val player: Player?
        get() = connected

    override val isPlaying: Boolean
        get() {
            playerChanges
            val controller = connected ?: return isConnecting
            return controller.playWhenReady || (openingUrl.isNotEmpty() && controller.currentMediaItem == null)
        }

    override val url: String
        get() {
            playerChanges
            return controller?.currentMediaItem?.mediaId.orEmpty()
        }

    override val savedPosition: Long
        get() = savedItem?.position ?: 0L

    override val savedDuration: Long
        get() = savedItem?.duration ?: 0L

    override val savedWidth: Int
        get() = savedItem?.width ?: 0

    override val savedHeight: Int
        get() = savedItem?.height ?: 0

    override val savedFileSize: Long
        get() = savedItem?.fileSize ?: 0L

    private val savedItem: FileItem?
        get() = url.takeIf { it.isNotEmpty() }?.let { fileItems[it] }

    override val videoSize: VideoSize
        get() {
            playerChanges
            return connected?.videoSize ?: VideoSize.UNKNOWN
        }

    override val isRotated: Boolean
        get() = url.ifEmpty { openingUrl }.takeIf { it.isNotEmpty() }?.let { fileItems[it].rotated } ?: false

    override val fileItem: FileItem
        get() = savedItem ?: FileItem("")

    override fun saveZoom(resizeMode: Int, scaleFactor: Float) {
        url.takeIf { it.isNotEmpty() }?.let { fileItems.update(it) { item -> item.copy(resizeMode = resizeMode, scaleFactor = scaleFactor) } }
    }

    override fun toggleRotated() {
        url.takeIf { it.isNotEmpty() }?.let { fileItems.update(it) { item -> item.copy(rotated = !item.rotated) } }
    }

    override val seekRepeat: SeekRepeatState
        get() {
            extrasChanges
            return SeekRepeatState.of(connected?.sessionExtras ?: Bundle.EMPTY)
        }

    // decided now, so a press while connecting pauses the player it opens
    override fun pauseOrResume() {
        val play = !isPlaying
        act { if (play) it.play() else it.pause() }
    }

    // an action queued before the Stop never runs, as it waits on the connection set aside here
    override fun stop() {
        when (val controller = controller) {
            null -> release()
            else -> {
                if (controller.isCommandAvailable(Player.COMMAND_STOP)) {
                    controller.stop()
                } else {
                    controller.sendCustomCommand(PlaybackCommands.STOP, Bundle.EMPTY)
                }
                releaseStopping()
                stopping = pending
                pending = null
                connected = null
                openingUrl = ""
            }
        }
    }

    override fun seekTo(position: Long) = act { it.seekTo(position) }

    override fun seekForward() = send(PlaybackCommands.SEEK_FORWARD, Bundle.EMPTY)

    override fun seekBackward() = send(PlaybackCommands.SEEK_BACKWARD, Bundle.EMPTY)

    override fun jump(distance: Float, velocity: Float) = send(PlaybackCommands.JUMP, PlaybackCommands.jumpArgs(distance, velocity))

    override fun playPrevious(markFinished: Boolean) = send(PlaybackCommands.PREVIOUS_FILE, PlaybackCommands.moveArgs(markFinished))

    override fun playNext(markFinished: Boolean) = send(PlaybackCommands.NEXT_FILE, PlaybackCommands.moveArgs(markFinished))

    override fun seekForwardRepeat() = send(PlaybackCommands.SEEK_FORWARD_REPEAT, Bundle.EMPTY)

    override fun seekBackwardRepeat() = send(PlaybackCommands.SEEK_BACKWARD_REPEAT, Bundle.EMPTY)

    override fun cancelSeekRepeat() = send(PlaybackCommands.CANCEL_SEEK_REPEAT, Bundle.EMPTY)

    override fun stepSpeed() = send(PlaybackCommands.STEP_SPEED, Bundle.EMPTY)

    override fun cancelSpeedOrSeekBackward() = send(PlaybackCommands.CANCEL_SPEED_OR_SEEK_BACKWARD, Bundle.EMPTY)

    override fun touched() = send(PlaybackCommands.TOUCHED, Bundle.EMPTY)

    override fun markJumpStart() = send(PlaybackCommands.MARK_JUMP_START, Bundle.EMPTY)

    override fun markRestStart() = send(PlaybackCommands.MARK_REST_START, Bundle.EMPTY)

    // a rewind the session never answers, as its controller was let go first, puts back no url
    override fun rewindToRestStart(before: Long, onRewound: (url: String) -> Unit) = act { controller ->
        val result = controller.sendCustomCommand(PlaybackCommands.REWIND_TO_REST_START, PlaybackCommands.rewindArgs(before))
        result.addListener({
            val url = runCatching { result.get().extras.getString(PlaybackCommands.KEY_URL) }.getOrNull()
            onRewound(url.orEmpty())
        }, mainExecutor)
    }

    override fun startSeekForwardRepeat() = send(PlaybackCommands.START_SEEK_FORWARD_REPEAT, Bundle.EMPTY)

    override fun setSeekRepeatFast(fast: Boolean) = send(PlaybackCommands.SET_SEEK_REPEAT_FAST, PlaybackCommands.fastArgs(fast))

    private fun send(command: SessionCommand, args: Bundle) = act { it.sendCustomCommand(command, args) }

    fun release() {
        val future = pending
        pending = null
        connected = null
        openingUrl = ""
        future?.let { MediaController.releaseFuture(it) }
        releaseStopping()
    }

    private fun releaseStopping() {
        val future = stopping
        stopping = null
        afterStopped = null
        future?.let { MediaController.releaseFuture(it) }
    }

    // the stopped session let its controller go: a playlist opened since connects now
    private fun stopped() {
        val next = afterStopped
        afterStopped = null
        stopping?.let { MediaController.releaseFuture(it) }
        stopping = null
        next?.invoke()
    }

    private fun act(action: (MediaController) -> Unit) {
        val controller = connected
        when {
            controller != null -> action(controller)
            pending != null -> withController(action)
        }
    }

    private fun withController(action: (MediaController) -> Unit) {
        val future = pending ?: newConnection().also { pending = it }
        future.addListener({
            if (pending !== future) return@addListener
            when (val controller = connectedOrNull(future)) {
                null -> {
                    log.w(TAG, "the player service refused the connection")
                    release()
                    onClose(false)
                }
                else -> {
                    if (connected !== controller) {
                        connected = controller
                        controller.addListener(PlayerChanges())
                    }
                    action(controller)
                }
            }
        }, mainExecutor)
    }

    private fun checkResult(what: String, result: ListenableFuture<SessionResult>) {
        val future = pending
        result.addListener({
            val code = runCatching { Futures.getDone(result).resultCode }.getOrDefault(SessionResult.RESULT_INFO_SKIPPED)
            if (code != SessionResult.RESULT_SUCCESS && pending === future && future != null) {
                log.w(TAG, "the player service refused $what: $code")
                onClose(false)
            }
        }, mainExecutor)
    }

    private fun newConnection(): ListenableFuture<MediaController> {
        if (stopping == null) {
            return connect()
        }
        val next = SettableFuture.create<MediaController>()
        afterStopped = { next.setFuture(connect()) }
        return next
    }

    private fun connect(): ListenableFuture<MediaController> {
        return MediaController.Builder(context, token(context))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (stopping?.let(::connectedOrNull) === controller) {
                        stopped()
                        return
                    }
                    if (this@PlaybackConnection.controller !== controller) return
                    release()
                    onClose(true)
                }

                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    extrasChanges++
                }

                override fun onCustomCommand(
                    controller: MediaController,
                    command: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    if (command.customAction != PlaybackCommands.ACTION_PLAYLIST_ENDED) {
                        return super.onCustomCommand(controller, command, args)
                    }
                    if (this@PlaybackConnection.controller === controller) onClose(false)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .buildAsync()
    }

    private fun connectedOrNull(future: ListenableFuture<MediaController>): MediaController? =
        if (future.isDone && !future.isCancelled) runCatching { future.get() }.getOrNull() else null

    private inner class PlayerChanges : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_VIDEO_SIZE_CHANGED)) {
                playerChanges++
            }
        }
    }

    private companion object {
        const val TAG = "PlaybackConnection"
    }
}
