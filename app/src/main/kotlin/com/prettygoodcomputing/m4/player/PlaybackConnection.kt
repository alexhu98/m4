package com.prettygoodcomputing.m4.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * M4's MediaController on PlaybackService. It connects when a playlist opens, which starts the service, and lets the
 * service go when the service shuts down (Stop) or the screen releases it. Call it on the main thread.
 */
class PlaybackConnection(context: Context) {
    private val context = context.applicationContext
    private var pending: ListenableFuture<MediaController>? = null

    /** The connected controller, or null while connecting or with no connection. */
    val controller: MediaController?
        get() = pending?.let(::connectedOrNull)

    fun open(url: String, files: List<String>) = withController {
        it.sendCustomCommand(PlaybackCommands.OPEN, PlaybackCommands.openArgs(url, files))
    }

    fun release() {
        pending?.let { MediaController.releaseFuture(it) }
        pending = null
    }

    private fun withController(action: (MediaController) -> Unit) {
        val future = pending ?: connect().also { pending = it }
        future.addListener({
            when (val controller = connectedOrNull(future)) {
                null -> if (pending === future) release()
                else -> action(controller)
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
