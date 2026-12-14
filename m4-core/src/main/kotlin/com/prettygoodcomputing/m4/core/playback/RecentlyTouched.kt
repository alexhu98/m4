package com.prettygoodcomputing.m4.core.playback

/**
 * K4's PlayerController.interactive (row 281): a pause, a seek or a swipe counts as touched until the player next
 * resumes or moves to another file, and after that for 10 min from the last touch, 5 while a seek repeat runs. clear
 * ends only the first part, as K4's `interactive = false` keeps the last touch's time. The last touch starts at 0 on
 * the elapsedRealtime clock, as K4's, so within 10 min of the phone starting a playback counts as touched.
 */
class RecentlyTouched(private val elapsedRealtime: () -> Long) {
    private var sinceResume = false
    private var lastTouch = 0L

    fun touch() {
        sinceResume = true
        lastTouch = elapsedRealtime()
    }

    fun clear() {
        sinceResume = false
    }

    // a new controller's state, as K4's screen and background each have their own
    fun reset() {
        sinceResume = false
        lastTouch = 0L
    }

    fun isTouched(seekRepeat: Boolean): Boolean {
        val window = if (seekRepeat) TOUCHED_TIME_SHORT else TOUCHED_TIME
        return sinceResume || elapsedRealtime() - lastTouch < window
    }

    companion object {
        // PlayerController.INTERACTIVE_MIN_TIME and INTERACTIVE_MIN_TIME_SHORT
        const val TOUCHED_TIME = 10 * 60 * 1000L
        const val TOUCHED_TIME_SHORT = 5 * 60 * 1000L
    }
}
