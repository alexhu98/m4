package com.prettygoodcomputing.m4.core.player

/**
 * PlayerFragment.updateKeepScreenOn, run on the 1 s tick: the screen stays on while playing and for 15 min after a
 * pause, counted from the first tick that saw it paused; then it may time out. Playing again starts the count over.
 */
class ScreenOnTimer(private val now: () -> Long) {
    private var pausedSince = 0L

    fun keepOn(isPlaying: Boolean): Boolean {
        val time = now()
        pausedSince = when {
            isPlaying -> 0L
            pausedSince == 0L -> time
            else -> pausedSince
        }
        return pausedSince == 0L || time - pausedSince < PAUSED_KEEP_SCREEN_ON_TIME
    }

    companion object {
        // PlayerFragment.PAUSED_KEEP_SCREEN_ON_TIME
        const val PAUSED_KEEP_SCREEN_ON_TIME = 15 * 60 * 1000L
    }
}

/** App.lockLandscapeOrientation as PlayerFragment.lockRotatedVideo calls it: a turned video locks one landscape side. */
enum class PlayerOrientation {
    SENSOR_LANDSCAPE,
    LANDSCAPE;

    companion object {
        fun of(rotated: Boolean): PlayerOrientation = if (rotated) LANDSCAPE else SENSOR_LANDSCAPE
    }
}
