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

/** A picture-in-picture window's shape, width to height. */
data class PictureInPictureAspect(val width: Int, val height: Int)

/**
 * PlayerFragment.enterPictureInPicture: only outside quiet mode (TimeProfile.supportPictureInPicture), the window
 * taking the video's shape within 9:16 to 16:9, 9:16 for a turned video and 16:9 while the video's size is unknown.
 */
object PictureInPicture {
    val MIN_ASPECT = PictureInPictureAspect(9, 16)
    val MAX_ASPECT = PictureInPictureAspect(16, 9)

    fun isSupported(quietMode: Boolean): Boolean = !quietMode

    fun aspect(rotated: Boolean, videoWidth: Int, videoHeight: Int): PictureInPictureAspect = when {
        rotated -> MIN_ASPECT
        videoWidth == 0 || videoHeight == 0 -> MAX_ASPECT
        videoWidth.toLong() * MIN_ASPECT.height < videoHeight.toLong() * MIN_ASPECT.width -> MIN_ASPECT
        videoWidth.toLong() * MAX_ASPECT.height > videoHeight.toLong() * MAX_ASPECT.width -> MAX_ASPECT
        else -> PictureInPictureAspect(videoWidth, videoHeight)
    }
}

/**
 * PlayerFragment.adjustForWideScreen: the player view's cutout padding (XorPlayerView.displayCutoutPadding, which moves
 * the overlay's text and seek bar in from both sides) and the player's padding in px on the left and right
 * (mFragmentView.setPadding, which moves the video, the overlay and the gesture panel), and whether the video is set
 * to Fit. Split screen fits the video with no padding and keeps the cutout padding it had; another multi-window mode
 * has none; a full wide screen pads the text and seek bar by the cutout's width; a wide screen pads the player 120 px
 * on the side away from the navigation bar, the right at ROTATION_270, else the left.
 */
data class PlayerInsets(
    val cutoutPadding: Int = 0,
    val paddingLeft: Int = 0,
    val paddingRight: Int = 0,
    val fitsVideo: Boolean = false,
) {
    companion object {
        // PlayerFragment.WIDE_SCREEN_ADJUSTMENT
        const val WIDE_SCREEN_ADJUSTMENT = 120

        // Surface.ROTATION_270, as App.getScreenOrientation gives the display's rotation
        const val ROTATION_270 = 3

        fun of(
            screen: ScreenSize,
            inMultiWindowMode: Boolean,
            rotation: Int,
            lastCutoutPadding: Int = 0,
        ): PlayerInsets = when {
            screen.isSplitScreen -> PlayerInsets(cutoutPadding = lastCutoutPadding, fitsVideo = true)
            inMultiWindowMode -> PlayerInsets()
            screen.isFullWideScreen -> PlayerInsets(cutoutPadding = screen.cutoutWidth)
            screen.isWideScreen && rotation == ROTATION_270 -> PlayerInsets(paddingRight = WIDE_SCREEN_ADJUSTMENT)
            screen.isWideScreen -> PlayerInsets(paddingLeft = WIDE_SCREEN_ADJUSTMENT)
            else -> PlayerInsets()
        }
    }
}
