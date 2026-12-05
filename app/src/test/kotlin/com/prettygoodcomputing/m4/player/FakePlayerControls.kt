package com.prettygoodcomputing.m4.player

import androidx.media3.common.Player
import androidx.media3.common.VideoSize

/** The player screen's controls with no player behind them: each call is recorded, and the record is the test's. */
class FakePlayerControls : PlayerControls {
    val calls = mutableListOf<String>()
    override var player: Player? = null
    override var isPlaying = true
    override var url = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2FSample%20Clip%2001.mp4"
    override var savedPosition = 300_000L
    override var savedDuration = 600_000L
    override var savedWidth = 0
    override var savedHeight = 0
    override var savedFileSize = 0L
    override var videoSize = VideoSize(1920, 1080)
    override var isRotated = false
    override var seekRepeat = SeekRepeatState()

    override fun pauseOrResume() {
        calls += "pauseOrResume"
    }

    override fun stop() {
        calls += "stop"
    }

    override fun seekTo(position: Long) {
        calls += "seekTo $position"
    }

    override fun seekForward() {
        calls += "seekForward"
    }

    override fun seekBackward() {
        calls += "seekBackward"
    }

    override fun jump(distance: Float, velocity: Float) {
        calls += "jump ${distance.toInt()} ${if (velocity > 0) "right" else "left"}"
    }

    override fun playPrevious(markFinished: Boolean) {
        calls += "playPrevious markFinished=$markFinished"
    }

    override fun playNext(markFinished: Boolean) {
        calls += "playNext markFinished=$markFinished"
    }

    override fun seekForwardRepeat() {
        calls += "seekForwardRepeat"
    }

    override fun seekBackwardRepeat() {
        calls += "seekBackwardRepeat"
    }

    override fun cancelSeekRepeat() {
        calls += "cancelSeekRepeat"
    }

    override fun stepSpeed() {
        calls += "stepSpeed"
    }
}
