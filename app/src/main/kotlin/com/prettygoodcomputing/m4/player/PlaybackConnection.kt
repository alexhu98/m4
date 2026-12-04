package com.prettygoodcomputing.m4.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.core.store.FileItemStore

/**
 * M4's MediaController on PlaybackService. It connects when a playlist opens, which starts the service, and lets the
 * service go when the service shuts down (Stop) or the screen releases it. The player screen's controls act only on
 * a connected controller, except Stop, which drops a connection still under way so its playlist never opens. Call it
 * on the main thread.
 */
class PlaybackConnection(context: Context, private val fileItems: FileItemStore) : PlayerControls {
    private val context = context.applicationContext
    private var pending: ListenableFuture<MediaController>? = null
    private var connected by mutableStateOf<MediaController?>(null)

    /** The connected controller, or null while connecting or with no connection. */
    val controller: MediaController?
        get() = pending?.let(::connectedOrNull)

    fun open(url: String, files: List<String>) = withController {
        it.sendCustomCommand(PlaybackCommands.OPEN, PlaybackCommands.openArgs(url, files))
    }

    override val player: Player?
        get() = connected

    override val isPlaying: Boolean
        get() = controller?.playWhenReady == true

    override val url: String
        get() = controller?.currentMediaItem?.mediaId.orEmpty()

    override val savedPosition: Long
        get() = url.takeIf { it.isNotEmpty() }?.let { fileItems[it].position } ?: 0L

    override val savedDuration: Long
        get() = url.takeIf { it.isNotEmpty() }?.let { fileItems[it].duration } ?: 0L

    override fun pauseOrResume() {
        controller?.run { if (playWhenReady) pause() else play() }
    }

    override fun stop() {
        when (val controller = controller) {
            null -> release()
            else -> controller.stop()
        }
    }

    override fun seekTo(position: Long) {
        controller?.seekTo(position)
    }

    override fun jump(distance: Float, velocity: Float) = send(PlaybackCommands.JUMP, PlaybackCommands.jumpArgs(distance, velocity))

    override fun playPrevious(markFinished: Boolean) = send(PlaybackCommands.PREVIOUS_FILE, PlaybackCommands.moveArgs(markFinished))

    override fun playNext(markFinished: Boolean) = send(PlaybackCommands.NEXT_FILE, PlaybackCommands.moveArgs(markFinished))

    private fun send(command: SessionCommand, args: Bundle) {
        controller?.sendCustomCommand(command, args)
    }

    fun release() {
        pending?.let { MediaController.releaseFuture(it) }
        pending = null
        connected = null
    }

    private fun withController(action: (MediaController) -> Unit) {
        val future = pending ?: connect().also { pending = it }
        future.addListener({
            when (val controller = connectedOrNull(future)) {
                null -> if (pending === future) release()
                else -> if (pending === future) {
                    connected = controller
                    action(controller)
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun connect(): ListenableFuture<MediaController> {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        return MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@PlaybackConnection.controller === controller) release()
                }
            })
            .buildAsync()
    }

    private fun connectedOrNull(future: ListenableFuture<MediaController>): MediaController? =
        if (future.isDone && !future.isCancelled) runCatching { future.get() }.getOrNull() else null
}
