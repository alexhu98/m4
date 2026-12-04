package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.library.LibraryText

/**
 * When the overlay shows (PlayerFragment.showControls, hideControls, toggleControls and updateControls): shown for
 * 30 s from the last show; hiding sets the show time far enough back. Hidden until first shown. A show says whether the
 * seek bar comes with it, and the bar goes once the overlay hides, as K4's 1 s tick finds it hidden.
 */
class OverlayTimer(private val now: () -> Long) {
    private var shownAt: Long? = null
    private var seekBar = false

    val isShown: Boolean get() = shownAt?.let { now() - it <= SHOW_TIME } ?: false

    val isSeekBarShown: Boolean get() = seekBar && isShown

    fun show(withSeekBar: Boolean = true) {
        shownAt = now()
        seekBar = withSeekBar
    }

    fun hide() {
        shownAt = now() - SHOW_TIME * 2
        seekBar = false
    }

    fun toggle() = if (isShown) hide() else show()

    // PlayerFragment.updateProgress's updateControls(false, false): the seek bar is only ever taken away there
    fun tick() {
        if (!isShown) seekBar = false
    }

    companion object {
        // PlayerFragment.UPDATE_CONTROLS_SHOW_TIME
        const val SHOW_TIME = 30_000L

        // PlayerFragment.UPDATE_PROGRESS_INTERVAL
        const val TICK_INTERVAL = 1_000L
    }
}

/** What the overlay says (PlayerFragment.formatTimeInfo, updateInfoImpl and updateProgress), from the saved record. */
object OverlayText {
    // position over duration, the position shown even at 0; an unknown duration leaves its line out
    fun timeLines(position: Long, duration: Long): List<String> =
        listOf(LibraryText.formatTime(position, showZero = true), LibraryText.formatTime(duration)).filter { it.isNotEmpty() }

    fun fileName(url: String): String = if (url.isEmpty()) "" else LibraryText.formatFileName(url)

    // the seek bar counts whole seconds
    fun seconds(time: Long): Int = (time / 1000L).toInt()
}

/**
 * The seek bar's track on a player view of width x height px (XorPlayerView.onTouchEvent, emitSeek and drawPanels):
 * 100 dp in from each side, its centre 35 dp above the bottom, and a touch counts within 25 dp of that line. Row 195's
 * cutout inset (Phase 3) is not added.
 */
class SeekBarTrack(private val width: Float, private val height: Float, private val density: Float) {
    val left: Float get() = SIDE_MARGIN_DP * density
    val right: Float get() = width - SIDE_MARGIN_DP * density
    val centerY: Float get() = height - CENTER_ABOVE_BOTTOM_DP * density

    fun hits(x: Float, y: Float): Boolean =
        y in (centerY - TOUCH_SLOP_DP * density)..(centerY + TOUCH_SLOP_DP * density) && x in left..right

    // emitSeek: the touch clamped to the track, as whole seconds of max
    fun progressAt(x: Float, max: Int): Int = ((x.coerceIn(left, right) - left) / (right - left) * max).toInt()

    fun thumbX(progress: Int, max: Int): Float = left + (right - left) * (progress.toFloat() / max)

    companion object {
        const val SIDE_MARGIN_DP = 100f
        const val CENTER_ABOVE_BOTTOM_DP = 35f
        const val TOUCH_SLOP_DP = 25f
        const val TRACK_THICKNESS_DP = 2f
        const val THUMB_RADIUS_DP = 5f
        const val THUMB_GAP_DP = THUMB_RADIUS_DP + 2f
    }
}
