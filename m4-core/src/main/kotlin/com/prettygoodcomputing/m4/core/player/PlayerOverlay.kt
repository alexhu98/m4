package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.UnfinishedCounts
import com.prettygoodcomputing.m4.core.playback.PlaybackRules

/**
 * When the overlay shows (PlayerFragment.showControls, hideControls, toggleControls and updateControls): the 30 s from
 * the last show, hiding sets the show time far enough back, and hidden until first shown; a toggle goes by those 30 s
 * alone. The overlay is visible during them, or while held up (OverlayHold). A show or a hide sets its seek bar, a show
 * as it says and a hide as the overlay is still visible; K4's 1 s tick takes it away once the overlay isn't visible.
 * During a repeat the seek bar is never drawn: K4 leaves it out when the show or hide comes during one, and M4's
 * screen hears of a repeat's start or end only after the show that follows it (P3-D49).
 */
class OverlayTimer(private val now: () -> Long) {
    private var shownAt: Long? = null
    private var seekBar = false

    val isShown: Boolean get() = shownAt?.let { now() - it <= SHOW_TIME } ?: false

    fun isVisible(held: Boolean): Boolean = held || isShown

    fun isSeekBarShown(held: Boolean, repeat: Boolean): Boolean = seekBar && isVisible(held) && !repeat

    fun show(withSeekBar: Boolean = true) {
        shownAt = now()
        seekBar = withSeekBar
    }

    fun hide(held: Boolean) {
        shownAt = now() - SHOW_TIME * 2
        seekBar = held
    }

    fun toggle(held: Boolean) = if (isShown) hide(held) else show()

    // PlayerFragment.updateControls() on its own, as after a twist: the seek bar as a show would set it, the 30 s kept
    fun update(held: Boolean) {
        seekBar = isVisible(held)
    }

    // PlayerFragment.updateProgress's updateControls(false, false): the seek bar is only ever taken away there
    fun tick(held: Boolean) {
        if (!isVisible(held)) seekBar = false
    }

    companion object {
        // PlayerFragment.UPDATE_CONTROLS_SHOW_TIME
        const val SHOW_TIME = 30_000L

        // PlayerFragment.UPDATE_PROGRESS_INTERVAL
        const val TICK_INTERVAL = 1_000L

        // PlayerFragment.UPDATE_CLOCK_INTERVAL
        const val CLOCK_INTERVAL = 60_000L
    }
}

/**
 * What holds the overlay up whatever its 30 s say (PlayerFragment.updateControls, progressNearBeginning and
 * progressNearEnding): the first 60 s and the last 2 min of a file, 10 s and 15 s of a short one (15 min or less), by
 * the saved position and duration, and a running repeat or a speed above 1x.
 */
object OverlayHold {
    const val NEAR_BEGINNING = 60 * 1000L
    const val NEAR_BEGINNING_SHORT = 10 * 1000L
    const val NEAR_ENDING = 2 * 60 * 1000L
    const val NEAR_ENDING_SHORT = 15 * 1000L

    fun holds(position: Long, duration: Long, repeat: Boolean, speed: Float): Boolean =
        nearBeginning(position, duration) || nearEnding(position, duration) || repeat || speed > PlaybackRules.PLAYBACK_SPEED_NORMAL

    fun nearBeginning(position: Long, duration: Long): Boolean =
        position < if (PlaybackRules.isShort(duration)) NEAR_BEGINNING_SHORT else NEAR_BEGINNING

    fun nearEnding(position: Long, duration: Long): Boolean {
        val nearEnding = if (PlaybackRules.isShort(duration)) NEAR_ENDING_SHORT else NEAR_ENDING
        return position > 0 && duration > 0 && position + nearEnding > duration
    }
}

/** What the overlay says (PlayerFragment.formatInfo, formatTimeInfo, updateInfoImpl and updateProgress). */
object OverlayText {
    // position over duration, the position shown even at 0; a speed above 1x goes before it as "3x ", and a fast forward
    // repeat puts " >>" after both lines; the folder's Audio Effects on a line under them unless they are off (idea 7,
    // where K4 puts them after the file size); an empty line is left out, as XorPlayerView draws none
    fun timeLines(
        position: Long,
        duration: Long,
        speed: Float = PlaybackRules.PLAYBACK_SPEED_NORMAL,
        fastForwardRepeat: Boolean = false,
        effectsLabel: String = "",
    ): List<String> {
        val speedUp = if (speed > PlaybackRules.PLAYBACK_SPEED_NORMAL) "%dx ".format(speed.toInt()) else ""
        val fast = if (fastForwardRepeat) FAST_INDICATOR else ""
        return lines(
            speedUp + LibraryText.formatTime(position, showZero = true) + fast,
            LibraryText.formatTime(duration) + fast,
            effectsLabel,
        )
    }

    // the info bar: "↱ " leading a turned video's first line, paused while not playing, the video's size (the player's,
    // else the record's), the file size and, under it, the folder's unfinished JAV and other files (idea 8)
    fun infoLines(
        rotated: Boolean,
        paused: String?,
        width: Int,
        height: Int,
        fileSize: Long,
        unfinished: UnfinishedCounts? = null,
    ): List<String> {
        val text = buildString {
            if (rotated) append(ROTATED_MARK)
            paused?.let { append(it).append('\n') }
            if (width != 0 && height != 0) append("$width  x $height\n")
            append(LibraryText.formatFileSize(fileSize))
            unfinished?.let { append('\n').append(it) }
        }
        return lines(*text.split('\n').toTypedArray())
    }

    fun fileName(url: String): String = if (url.isEmpty()) "" else LibraryText.formatFileName(url)

    // the seek bar counts whole seconds
    fun seconds(time: Long): Int = (time / 1000L).toInt()

    private fun lines(vararg lines: String): List<String> = lines.filter { it.isNotEmpty() }

    const val ROTATED_MARK = "\u21B1 "
    private const val FAST_INDICATOR = " >>"
}

/**
 * The seek bar's track on a player view of width x height px (XorPlayerView.onTouchEvent, emitSeek and drawPanels):
 * 100 dp and the view's cutout padding in px (displayCutoutPadding, PlayerInsets) in from each side, its centre 35 dp
 * above the bottom, and a touch counts within 25 dp of that line.
 */
class SeekBarTrack(
    private val width: Float,
    private val height: Float,
    private val density: Float,
    private val cutoutPadding: Float = 0f,
) {
    val left: Float get() = SIDE_MARGIN_DP * density + cutoutPadding
    val right: Float get() = width - left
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
