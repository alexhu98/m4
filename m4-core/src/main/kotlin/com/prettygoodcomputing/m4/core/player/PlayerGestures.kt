package com.prettygoodcomputing.m4.core.player

import kotlin.math.abs
import kotlin.math.max

/** Where a touch lands on the player's gesture panel. Phase 3 adds K4's side strips, seek columns and top strip. */
enum class PanelZone { CENTER, ANY }

enum class SwipeDirection { NONE, UP, DOWN, LEFT, RIGHT }

/** What a gesture on the video asks the player to do. */
sealed interface GestureAction {
    data object None : GestureAction
    data object ToggleOverlay : GestureAction
    data object PauseOrResume : GestureAction

    // stops the player and closes it to the file list
    data object CloseToList : GestureAction

    // stops the player and closes M4
    data object Exit : GestureAction

    // a horizontal swipe in px and px/s, negative to the left
    data class Jump(val distance: Float, val velocity: Float) : GestureAction
    data class PlayPrevious(val markFinished: Boolean) : GestureAction
    data class PlayNext(val markFinished: Boolean) : GestureAction
}

/**
 * K4's PlayerFragment.GesturePanelGestureListener for the parts Phase 2 has (P2-D03): taps, double taps and long
 * presses in the middle half of the screen, and swipes anywhere on the panel, which ends 50 dp above the bottom.
 * Positions and speeds are in px, as Android's GestureDetector reports them; densityDpi turns K4's dp into px as
 * App.convertDpToPixel does.
 */
class PlayerGestures(densityDpi: Int) {
    private val swipeMinDistance = dpToPx(SWIPE_MIN_DISTANCE_DP, densityDpi)
    private val swipePlayNextDistance = dpToPx(SWIPE_PLAY_NEXT_DISTANCE_DP, densityDpi)

    // determineEventType: K4 splits on the display's width, which the full-screen panel fills
    fun zone(x: Float, width: Int): PanelZone =
        if (x > width / 4 && x < width * 3 / 4) PanelZone.CENTER else PanelZone.ANY

    // onSingleTapConfirmed: K4 counts a buffering player as playing (playWhenReady)
    fun tap(zone: PanelZone, playing: Boolean): GestureAction = when {
        zone != PanelZone.CENTER -> GestureAction.None
        playing -> GestureAction.ToggleOverlay
        else -> GestureAction.CloseToList
    }

    fun doubleTap(zone: PanelZone): GestureAction =
        if (zone == PanelZone.CENTER) GestureAction.PauseOrResume else GestureAction.None

    fun longPress(zone: PanelZone): GestureAction =
        if (zone == PanelZone.CENTER) GestureAction.CloseToList else GestureAction.None

    // getSwipeDirection: the faster axis decides, a tie counts as sideways
    fun direction(startX: Float, startY: Float, endX: Float, endY: Float, velocityX: Float, velocityY: Float): SwipeDirection =
        if (abs(velocityX) < abs(velocityY)) {
            when {
                !isSwipe(startY, endY) || abs(velocityY) <= SWIPE_THRESHOLD_VELOCITY -> SwipeDirection.NONE
                startY < endY -> SwipeDirection.DOWN
                else -> SwipeDirection.UP
            }
        } else {
            when {
                !isSwipe(startX, endX) || abs(velocityX) <= SWIPE_THRESHOLD_VELOCITY -> SwipeDirection.NONE
                startX < endX -> SwipeDirection.RIGHT
                else -> SwipeDirection.LEFT
            }
        }

    /**
     * onFling on the panel: nothing while the file's saved duration is unknown; sideways jumps; up or down after more
     * than 64 dp sideways plays the previous or next file, marking this one finished when the swipe drifted left; a
     * plain swipe up or down stops and closes M4 (P2-D04; row 160's hand-off to the background is Phase 4).
     */
    fun fling(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        velocityX: Float,
        velocityY: Float,
        savedDuration: Long,
    ): GestureAction {
        if (savedDuration <= 0) return GestureAction.None
        val direction = direction(startX, startY, endX, endY, velocityX, velocityY)
        val diagonal = isSwipe(startX, endX, swipePlayNextDistance)
        val drifted = startX > endX
        return when {
            direction == SwipeDirection.RIGHT || direction == SwipeDirection.LEFT -> GestureAction.Jump(endX - startX, velocityX)
            direction == SwipeDirection.UP && diagonal -> GestureAction.PlayPrevious(markFinished = drifted)
            direction == SwipeDirection.DOWN && diagonal -> GestureAction.PlayNext(markFinished = drifted)
            direction == SwipeDirection.UP || direction == SwipeDirection.DOWN -> GestureAction.Exit
            else -> GestureAction.None
        }
    }

    private fun isSwipe(a: Float, b: Float, swipeDistance: Int = 0): Boolean = abs(a - b) > max(swipeDistance, swipeMinDistance)

    companion object {
        // App.SWIPE_MIN_DISTANCE_DP, PlayerFragment.SWIPE_PLAY_NEXT_DISTANCE and VOLUME_SWIPE_THRESHOLD_VELOCITY (px/s)
        const val SWIPE_MIN_DISTANCE_DP = 48
        const val SWIPE_PLAY_NEXT_DISTANCE_DP = 64
        const val SWIPE_THRESHOLD_VELOCITY = 1000

        // fragment_player.xml: the gesture panel ends this far above the bottom, which drives only the seek bar
        const val SEEK_BAR_STRIP_DP = 50

        fun dpToPx(dp: Int, densityDpi: Int): Int = dp * densityDpi / DENSITY_DEFAULT

        private const val DENSITY_DEFAULT = 160
    }
}

/**
 * When the overlay shows (PlayerFragment.showControls, hideControls, toggleControls): shown for 30 s from the last
 * show; hiding sets the show time far enough back. Hidden until first shown. Step 13 adds the times near the start and
 * end of a file when it stays up.
 */
class OverlayTimer(private val now: () -> Long) {
    private var shownAt: Long? = null

    val isShown: Boolean get() = shownAt?.let { now() - it <= SHOW_TIME } ?: false

    fun show() {
        shownAt = now()
    }

    fun hide() {
        shownAt = now() - SHOW_TIME * 2
    }

    fun toggle() = if (isShown) hide() else show()

    companion object {
        // PlayerFragment.UPDATE_CONTROLS_SHOW_TIME
        const val SHOW_TIME = 30_000L
    }
}
