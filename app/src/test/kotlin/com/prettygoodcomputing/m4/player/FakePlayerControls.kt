package com.prettygoodcomputing.m4.player

import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.prettygoodcomputing.m4.core.library.FileItem

/** The player screen's controls with no player behind them: each call is recorded, and the record is the test's. */
class FakePlayerControls : PlayerControls {
    val calls = mutableListOf<String>()

    // touched() is counted apart from calls, with how many calls came before each touch
    val touches = mutableListOf<Int>()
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

    // the record's zoom, as saveZoom left it
    var savedResizeMode = -1
    var savedScaleFactor = 0.0f

    override val fileItem: FileItem
        get() = FileItem(
            url,
            width = savedWidth,
            height = savedHeight,
            rotated = isRotated,
            resizeMode = savedResizeMode,
            scaleFactor = savedScaleFactor,
            fileSize = savedFileSize,
            position = savedPosition,
            duration = savedDuration,
        )

    override fun saveZoom(resizeMode: Int, scaleFactor: Float) {
        savedResizeMode = resizeMode
        savedScaleFactor = scaleFactor
    }

    override fun toggleRotated() {
        isRotated = !isRotated
    }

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

    override fun cancelSpeedOrSeekBackward() {
        calls += "cancelSpeedOrSeekBackward"
    }

    override fun touched() {
        touches += calls.size
    }

    override fun markJumpStart() {
        calls += "markJumpStart"
    }

    override fun markRestStart() {
        calls += "markRestStart"
    }

    override fun rewindToRestStart(before: Long, onRewound: (url: String) -> Unit) {
        calls += "rewindToRestStart $before"
        onRewound("")
    }

    override fun startSeekForwardRepeat() {
        calls += "startSeekForwardRepeat"
    }

    override fun setSeekRepeatFast(fast: Boolean) {
        calls += "setSeekRepeatFast $fast"
    }
}
