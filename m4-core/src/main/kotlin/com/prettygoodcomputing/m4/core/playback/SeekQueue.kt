package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

/**
 * K4's seek queue and seek repeat (PlayerController). A seek loads from the moment it is asked for until the player
 * reports a position discontinuity, changed tracks or its second position update while playing. Taps while it loads
 * are counted, up to 5 forward or 2 back, and run one at a time each time the player is ready again. A repeat keeps
 * its count at 1, so every ready runs it again, 300 ms after the last seek started; fast doubles its forward step.
 * seekForward and seekBackward are the player's own, which start with forward() and backward(). onChange runs on every
 * change to the forward count, the repeat or fast.
 */
class SeekQueue(
    private val timers: Timers,
    private val elapsedRealtime: () -> Long,
    private val seekForward: () -> Unit,
    private val seekBackward: () -> Unit,
    private val onChange: () -> Unit = {},
) {
    var ready = true
        private set
    var forwardCount = 0
        private set(value) {
            if (field == value) return
            field = value
            onChange()
        }
    var backwardCount = 0
        private set
    var repeat = false
        private set(value) {
            if (field == value) return
            field = value
            onChange()
        }
    var fast = false
        private set(value) {
            if (field == value) return
            field = value
            onChange()
        }

    // PlayerController.isSeekForwardRepeat: forward seeks are counted, by a repeat or by taps while a seek loads
    val isForward: Boolean get() = forwardCount > 0

    // PlayerController.mSeekRepeating: a seek the queue runs itself, which a tap's cancel leaves alone and which isn't
    // a touch (RecentlyTouched)
    var runsOwnSeek = false
        private set
    private var lastSeekTime = 0L
    private var positionChangedCount = 0
    private var pending: Cancelable? = null

    // the start of PlayerController.seekForward: a tap stops a repeat; true when the seek goes now, else it is queued
    fun forward(): Boolean {
        if (!runsOwnSeek) cancelRepeat()
        backwardCount = 0
        if (ready) return true
        forwardCount = minOf(MAX_SEEK_FORWARD_COUNT, forwardCount + 1)
        return false
    }

    fun backward(): Boolean {
        if (!runsOwnSeek) cancelRepeat()
        forwardCount = 0
        if (ready) return true
        backwardCount = minOf(MAX_SEEK_BACKWARD_COUNT, backwardCount + 1)
        return false
    }

    // PlayerController.seekForwardRepeat
    fun startForwardRepeat() {
        cancelPending()
        forwardCount = 1
        repeat = true
        runRepeating(seekForward)
    }

    // PlayerController.seekBackwardRepeat, which leaves a loading seek's queue as it is
    fun startBackwardRepeat() {
        backwardCount = 1
        repeat = true
        runRepeating(seekBackward)
    }

    fun cancelRepeat() {
        repeat = false
        fast = false
    }

    fun toggleFast() {
        fast = !fast
    }

    fun cancelFast() {
        fast = false
    }

    // PlayerController.cancelPendingSeek
    fun cancelPending() {
        ready = true
        forwardCount = 0
        backwardCount = 0
        repeat = false
    }

    // PlayerController.pauseInternal
    fun cancel() {
        cancelPending()
        cancelRepeat()
    }

    // PlayerController.seekTo(position), called before the player seeks
    fun seekStarted() {
        ready = false
        positionChangedCount = 0
        lastSeekTime = elapsedRealtime()
    }

    // PlayerController.seekTo(windowIndex, position): a seek to another file keeps the last seek time
    fun fileSeekStarted() {
        ready = false
        positionChangedCount = 0
    }

    fun onPositionDiscontinuity() {
        ready = true
    }

    fun onTracksChanged() {
        ready = true
    }

    // PlayerController.updatePosition while playing: the second update after a seek marks it loaded
    fun onPositionUpdate() {
        if (positionChangedCount < MAX_POSITION_CHANGED_COUNT) {
            if (positionChangedCount == 1) {
                ready = true
            }
            positionChangedCount++
        }
    }

    // PlayerController.schedulePendingSeek, on every STATE_READY, unless auto bounce moved on (AutoBounce)
    fun onReady() {
        dropScheduled()
        pending = timers.post(delay(elapsedRealtime())) { process() }
    }

    // schedulePendingSeek's removeCallbacks: the run posted on the last ready doesn't come
    fun dropScheduled() {
        pending?.cancel()
        pending = null
    }

    fun delay(now: Long): Long = when (repeat) {
        true -> maxOf(SEEK_REPEAT_DELAY_SHORT, SEEK_REPEAT_DELAY_LONG - (now - lastSeekTime))
        false -> SEEK_REPEAT_DELAY_SHORT
    }

    // PlayerController.processPendingSeek
    private fun process() {
        pending = null
        ready = true
        runsOwnSeek = true
        if (forwardCount > 0) {
            if (!repeat) forwardCount--
            seekForward()
        } else if (backwardCount > 0) {
            if (!repeat) backwardCount--
            seekBackward()
        }
        runsOwnSeek = false
    }

    private fun runRepeating(seek: () -> Unit) {
        runsOwnSeek = true
        seek()
        runsOwnSeek = false
    }

    fun release() = dropScheduled()

    companion object {
        const val MAX_SEEK_FORWARD_COUNT = 5
        const val MAX_SEEK_BACKWARD_COUNT = 2
        const val MAX_POSITION_CHANGED_COUNT = 3
        const val SEEK_REPEAT_DELAY_SHORT = 1L
        const val SEEK_REPEAT_DELAY_LONG = 300L
    }
}
