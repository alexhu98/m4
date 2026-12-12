package com.prettygoodcomputing.m4.core.player

/**
 * K4's brightness steps (MainActivity.getBrightnessEvening and adjustBrightness, TimeProfile.allowAdjustBrightness):
 * each swipe steps from the screen's brightness as it is now (0-255, -1 when it can't be read) to the next of 13, 26,
 * 102, 204 and 255, and the step is written only from 08:00 to 21:59. A dimmer step from below 26 goes back to 26, so
 * the screen never goes darker than 13 by a swipe. The repeat button with M4 open toggles instead
 * (getBrightnessEvening(0)): one step dimmer, and from below 26 (or unread) straight to 255.
 */
object Brightness {
    private val BRIGHTER = listOf(204, 102, 26, 13)
    private val DIMMER = listOf(26, 102, 204, 255)

    fun next(current: Int, brighter: Boolean): Int =
        if (brighter) {
            var next = 255
            if (current < BRIGHTER.first()) {
                for (level in BRIGHTER) {
                    if (current >= level) break
                    next = level
                }
            }
            next
        } else if (current < DIMMER.first()) {
            DIMMER.first()
        } else {
            var next = 13
            for (level in DIMMER) {
                if (current <= level) break
                next = level
            }
            next
        }

    fun toggled(current: Int): Int = if (current < DIMMER.first()) DIMMER.last() else next(current, brighter = false)

    fun allowed(hourOfDay: Int): Boolean = hourOfDay in 8..21
}
