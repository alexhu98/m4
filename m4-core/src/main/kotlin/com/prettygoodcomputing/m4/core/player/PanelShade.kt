package com.prettygoodcomputing.m4.core.player

/**
 * K4's PanelShade: Per-run pick's choice of white or black text for one panel of the player's overlay, from how bright
 * the video is behind it (0 to 1). A panel keeps its colour while the video stays between whiteBelow and blackAbove,
 * and for hold after it last switched, so a scene hovering around the middle does not make it flicker.
 */
class PanelShade(var whiteText: Boolean, var switchTime: Long) {

    /** True when the colour switched. */
    fun update(luma: Float, now: Long, settings: Settings): Boolean {
        if (now - switchTime < settings.hold) return false
        val switch = when (whiteText) {
            true -> luma > settings.blackAbove
            false -> luma < settings.whiteBelow
        }
        if (switch) {
            whiteText = !whiteText
            switchTime = now
        }
        return switch
    }

    data class Settings(val whiteBelow: Float, val blackAbove: Float, val hold: Long)

    companion object {
        const val MIDDLE = 0.5f

        fun first(luma: Float, now: Long) = PanelShade(luma < MIDDLE, now)
    }
}

/**
 * The text shader's runDark before a panel's first sample (XorPlayerView.TEXT_SHADER): the video's brightness at the
 * centres of a grid COLUMNS across and ROWS down the panel's box, white text when their average is at most MIDDLE.
 * Unlike PanelShade.first, an average of exactly MIDDLE gives white, as the shader's step(average, 0.5) does. The
 * shader is built from these constants, so this is the rule it runs on the GPU.
 */
object PanelGrid {
    const val COLUMNS = 8
    const val ROWS = 3
    const val MIDDLE = PanelShade.MIDDLE

    fun whiteText(left: Float, top: Float, right: Float, bottom: Float, lumaAt: (x: Float, y: Float) -> Float): Boolean {
        var sum = 0f
        for (column in 0 until COLUMNS) {
            for (row in 0 until ROWS) {
                val x = left + (right - left) * (column + 0.5f) / COLUMNS
                val y = top + (bottom - top) * (row + 0.5f) / ROWS
                sum += lumaAt(x, y)
            }
        }
        return sum / (COLUMNS * ROWS) <= MIDDLE
    }
}
