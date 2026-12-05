package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers
import kotlin.math.ceil

/** One panel's box in a frame copy's pixels, under the key its shade is kept by. */
data class PanelBox(val key: String, val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * A copy of the video frame, width x height ARGB pixels row by row, as Bitmap.getPixels gives them, with the panels'
 * boxes mapped into it.
 */
class PanelFrame(val width: Int, val height: Int, val pixels: IntArray, val boxes: List<PanelBox>)

/**
 * XorPlayerView's measuring: while started, a frame copy is taken at once and then every INTERVAL, and each panel's
 * shade is picked by PanelShade.first the first time and by PanelShade.update with SETTINGS after that. Starting
 * again more than RESUME_TIME after the last stop forgets every shade, so they are worked out again. takeFrame gives
 * null when there is nothing to measure this time; onSwitch runs after a sample that picked or switched a shade.
 */
class PanelSampler(
    private val timers: Timers,
    private val now: () -> Long,
    private val takeFrame: () -> PanelFrame?,
    private val onSwitch: () -> Unit,
) {
    private val shades = HashMap<String, PanelShade>()
    private var pending: Cancelable? = null
    private var stopTime = 0L
    private var generation = 0

    var isSampling = false
        private set

    /** The panel's text colour, or null until its first sample. */
    fun whiteText(key: String): Boolean? = shades[key]?.whiteText

    fun start() {
        if (isSampling) return
        if (now() - stopTime > RESUME_TIME) shades.clear()
        isSampling = true
        val started = generation
        pending = timers.post(0) { sampleAndRepeat(started) }
    }

    fun stop() {
        if (!isSampling) return
        isSampling = false
        generation++
        stopTime = now()
        pending?.cancel()
        pending = null
    }

    /**
     * Forgets every shade, as K4 does when the view leaves the window, each time the window becomes visible again (its
     * text style set to Per-run pick, even when it already was) and when its text style changes.
     */
    fun clear() = shades.clear()

    private fun sampleAndRepeat(started: Int) {
        sample()
        if (generation == started) pending = timers.post(INTERVAL) { sampleAndRepeat(started) }
    }

    private fun sample() {
        val frame = takeFrame() ?: return
        val time = now()
        var switched = false
        frame.boxes.forEach { box ->
            val luma = averageLuma(frame, box)
            when (val shade = shades[box.key]) {
                null -> {
                    shades[box.key] = PanelShade.first(luma, time)
                    switched = true
                }
                else -> if (shade.update(luma, time, SETTINGS)) switched = true
            }
        }
        if (switched) onSwitch()
    }

    companion object {
        const val INTERVAL = 500L
        const val SCALE = 6
        const val RESUME_TIME = 1_000L
        val SETTINGS = PanelShade.Settings(whiteBelow = 0.4f, blackAbove = 0.6f, hold = INTERVAL + 100L)

        /** A side of the frame copy: a sixth of the video view's, at least 1 px. */
        fun copySide(viewSide: Int) = maxOf(1, viewSide / SCALE)

        /**
         * The box's average brightness, by the pixels it touches over the larger of its area and their count, so a
         * box reaching past the copy's edge reads darker, as in K4.
         */
        fun averageLuma(frame: PanelFrame, box: PanelBox): Float {
            val area = (box.right - box.left) * (box.bottom - box.top)
            if (area <= 0f) return 0f
            val w = frame.width
            val h = frame.height
            val left = box.left.toInt().coerceIn(0, w)
            val right = ceil(box.right).toInt().coerceIn(0, w)
            val top = box.top.toInt().coerceIn(0, h)
            val bottom = ceil(box.bottom).toInt().coerceIn(0, h)
            var sum = 0f
            for (y in top until bottom) {
                for (x in left until right) {
                    val c = frame.pixels[y * w + x]
                    val red = (c shr 16) and 0xFF
                    val green = (c shr 8) and 0xFF
                    val blue = c and 0xFF
                    sum += (0.299f * red + 0.587f * green + 0.114f * blue) / 255f
                }
            }
            return (sum / maxOf(area, ((right - left) * (bottom - top)).toFloat())).coerceIn(0f, 1f)
        }
    }
}
