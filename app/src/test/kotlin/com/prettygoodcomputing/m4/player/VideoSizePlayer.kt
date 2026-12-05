package com.prettygoodcomputing.m4.player

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** A player that only has a video size, for the video surface to lay out by. */
@androidx.annotation.OptIn(UnstableApi::class)
class VideoSizePlayer(width: Int, height: Int) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val state = State.Builder()
        .setAvailableCommands(Player.Commands.Builder().add(Player.COMMAND_SET_VIDEO_SURFACE).build())
        .setVideoSize(VideoSize(width, height))
        .build()

    override fun getState() = state

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
}
