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
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.store.FileItemStore

/**
 * M4's MediaController on PlaybackService. It connects when a playlist opens, which starts the service, and lets the
 * service go when the service shuts down (Stop) or the screen releases it. While it connects, the player counts as
 * playing, as K4's plays at once, and the screen's controls wait for the connection; Stop drops a connection still
 * under way, so its playlist never opens, and any action still waiting for it. onClose tells the screen to close the
 * player: to the list when the playlist ended or couldn't open, out of M4 when the session stopped on its own (the
 * notification's Stop, a headset). Call it on the main thread.
 */
class PlaybackConnection(
    context: Context,
    private val fileItems: FileItemStore,
    private val log: M4Log,
) : PlayerControls {
    private val context = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(this.context)
    private var pending: ListenableFuture<MediaController>? = null
    private var connected by mutableStateOf<MediaController?>(null)

    // read by url and isPlaying, so the screen redraws when the file or play state changes
    private var playerChanges by mutableIntStateOf(0)

    // a Stop bumps it, so an action queued before the Stop never runs
    private var stops = 0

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

    // PlayerController.playItem: url in the open playlist
    fun playItem(url: String) = act {
        checkResult("playItem", it.sendCustomCommand(PlaybackCommands.PLAY_ITEM, PlaybackCommands.playItemArgs(url)))
    }

    override val player: Player?
        get() = connected

    override val isPlaying: Boolean
        get() {
            playerChanges
            return connected?.playWhenReady ?: isConnecting
        }

    override val url: String
        get() {
            playerChanges
            return controller?.currentMediaItem?.mediaId.orEmpty()
        }

    override val savedPosition: Long
        get() = url.takeIf { it.isNotEmpty() }?.let { fileItems[it].position } ?: 0L

    override val savedDuration: Long
        get() = url.takeIf { it.isNotEmpty() }?.let { fileItems[it].duration } ?: 0L

    override val isRotated: Boolean
        get() = url.ifEmpty { openingUrl }.takeIf { it.isNotEmpty() }?.let { fileItems[it].rotated } ?: false

    // decided now, so a press while connecting pauses the player it opens
    override fun pauseOrResume() {
        val play = !isPlaying
        act { if (play) it.play() else it.pause() }
    }

    override fun stop() {
        when (val controller = controller) {
            null -> release()
            else -> {
                stops++
                controller.stop()
            }
        }
    }

    override fun seekTo(position: Long) = act { it.seekTo(position) }

    override fun jump(distance: Float, velocity: Float) = send(PlaybackCommands.JUMP, PlaybackCommands.jumpArgs(distance, velocity))

    override fun playPrevious(markFinished: Boolean) = send(PlaybackCommands.PREVIOUS_FILE, PlaybackCommands.moveArgs(markFinished))

    override fun playNext(markFinished: Boolean) = send(PlaybackCommands.NEXT_FILE, PlaybackCommands.moveArgs(markFinished))

    private fun send(command: SessionCommand, args: Bundle) = act { it.sendCustomCommand(command, args) }

    fun release() {
        val future = pending
        pending = null
        connected = null
        openingUrl = ""
        future?.let { MediaController.releaseFuture(it) }
    }

    private fun act(action: (MediaController) -> Unit) {
        val controller = connected
        when {
            controller != null -> action(controller)
            pending != null -> withController(action)
        }
    }

    private fun withController(action: (MediaController) -> Unit) {
        val future = pending ?: connect().also { pending = it }
        val stopsBefore = stops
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
                    if (stops == stopsBefore) action(controller)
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

    private fun connect(): ListenableFuture<MediaController> {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        return MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@PlaybackConnection.controller !== controller) return
                    release()
                    onClose(true)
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
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED)) playerChanges++
        }
    }

    private companion object {
        const val TAG = "PlaybackConnection"
    }
}
