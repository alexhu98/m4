package com.prettygoodcomputing.m4.core.player

import kotlin.math.abs
import kotlin.math.max

/**
 * Where a touch lands on the player's gesture panel (PlayerFragment.determineEventType): the side strips, the seek
 * columns beside them, top half forward and bottom half back, quiet mode's back buttons on the top strip beside the
 * columns, the top strip, a turned video's big button, the middle half and the rest. K4's left and right columns and
 * back buttons differ only in the drawer's side (row 144, Later), so each pair shares a zone.
 */
enum class PanelZone { LEFT_EDGE, RIGHT_EDGE, SEEK_TOP, SEEK_BOTTOM, TOP_BACK, TOP_EDGE, BIG_BUTTON, CENTER, ANY }

enum class SwipeDirection { NONE, UP, DOWN, LEFT, RIGHT }

/** The touch events GesturePanelGestureListener.onTouch acts on: the first finger down, a move and the last lift. */
enum class TouchPhase { DOWN, MOVE, UP }

/** What a gesture on the video asks the player to do. */
sealed interface GestureAction {
    data object None : GestureAction
    data object ToggleOverlay : GestureAction
    data object PauseOrResume : GestureAction

    // PlayerFragment.seekForward and seekBackward: one seek at once, resuming a paused player
    data object SeekForward : GestureAction
    data object SeekBackward : GestureAction

    // PlayerFragment.seekForwardRepeat (starts a repeat or toggles fast), seekBackwardRepeat and cancelSeekRepeat
    data object SeekForwardRepeat : GestureAction
    data object SeekBackwardRepeat : GestureAction
    data object CancelSeekRepeat : GestureAction

    // PlayerFragment.enterPictureInPicture, which quiet mode turns off
    data object PictureInPicture : GestureAction

    // PlayerFragment.pressTopCorner: the speed steps 1x, 3x, 6x, back to 1x
    data object StepSpeed : GestureAction

    // PlayerFragment.cycleEffectsMode: the playing file's folder's Audio Effects go on to the next mode
    data object CycleEffectsMode : GestureAction

    // the top strip's back button: PlayerController.cancelFastForward while the speed is up, else
    // PlayerFragment.seekBackward
    data object CancelSpeedOrSeekBackward : GestureAction

    // stops the player and closes it to the file list
    data object CloseToList : GestureAction

    // stops the player and closes M4
    data object Exit : GestureAction

    // PlayerFragment.exitPlayer(true, true): stops the player and closes M4, or in quiet mode closes it to the list under
    // the blank screen
    data object ExitOrBlankScreen : GestureAction

    // MainActivity's push: the file plays on in the service and M4 closes
    data object PushToBackground : GestureAction

    // a horizontal swipe in px and px/s, negative to the left
    data class Jump(val distance: Float, val velocity: Float) : GestureAction
    data class PlayPrevious(val markFinished: Boolean) : GestureAction
    data class PlayNext(val markFinished: Boolean) : GestureAction

    // MainActivity.adjustBrightness: one brightness step up or down (Brightness)
    data class StepBrightness(val brighter: Boolean) : GestureAction

    // the music stream's volume raised or lowered by steps, the volume bar shown after each
    data class StepVolume(val raise: Boolean, val steps: Int) : GestureAction
}

/**
 * K4's PlayerFragment.GesturePanelGestureListener: touches by zone, swipes on the panel, which ends 50 dp above the
 * bottom. Positions and speeds are in px, as Android's GestureDetector reports them; densityDpi turns K4's dp into px as
 * App.convertDpToPixel does. The top strip's long press asks for picture-in-picture, which the screen turns off in quiet
 * mode (row 153). Quiet mode adds the top strip's back buttons and the side strips' top corners, and turns a plain
 * swipe up or down from a column into the previous or next file, which outside it does nothing (the drawer rows 158,
 * 159 are Later); the holds are PanelHolds'.
 */
class PlayerGestures(densityDpi: Int) {
    private val swipeMinDistance = dpToPx(SWIPE_MIN_DISTANCE_DP, densityDpi)
    private val swipeThresholdVelocity = dpToPx(SWIPE_THRESHOLD_VELOCITY_DP, densityDpi)
    private val swipePlayNextDistance = dpToPx(SWIPE_PLAY_NEXT_DISTANCE_DP, densityDpi)
    private val edgeActionWidth = dpToPx(EDGE_ACTION_WIDTH_DP, densityDpi)
    private val seekButtonWidth = dpToPx(SEEK_BUTTON_WIDTH_DP, densityDpi)
    private val bigButtonWidth = dpToPx(BIG_BUTTON_WIDTH_DP, densityDpi)

    // PlayerFragment's edge width: the larger of 30 dp and twice the display cutout's width
    fun edgeWidth(cutoutWidth: Int): Int = max(cutoutWidth * 2, edgeActionWidth)

    /**
     * determineEventType: width is the panel's, the screen's height splits the columns at its half and its width sets
     * the middle half, and a turned video's big button is the 200 dp beside the right edge that the right column
     * leaves, 80 dp. In quiet mode the top strip's 120 dp beside each column is a back button (row 174).
     */
    fun zone(x: Float, y: Float, width: Int, screen: ScreenSize, rotated: Boolean, quietMode: Boolean = false): PanelZone {
        val edge = edgeWidth(screen.cutoutWidth)
        val topHalf = y < screen.height / 2
        return when {
            x < edge -> PanelZone.LEFT_EDGE
            x < edge + seekButtonWidth -> if (topHalf) PanelZone.SEEK_TOP else PanelZone.SEEK_BOTTOM
            x > width - edge -> PanelZone.RIGHT_EDGE
            x > width - edge - seekButtonWidth -> if (topHalf) PanelZone.SEEK_TOP else PanelZone.SEEK_BOTTOM
            y < edge && x < edge + seekButtonWidth * 2 && quietMode -> PanelZone.TOP_BACK
            y < edge && x > width - seekButtonWidth * 2 - edge && quietMode -> PanelZone.TOP_BACK
            y < edge -> PanelZone.TOP_EDGE
            x > width - edge - bigButtonWidth && rotated -> PanelZone.BIG_BUTTON
            x > screen.width / 4 && x < screen.width * 3 / 4 -> PanelZone.CENTER
            else -> PanelZone.ANY
        }
    }

    // the panel's top band, as tall as the side strips are wide: the top strip's height, across the whole width
    fun isAtTopEdge(y: Float, cutoutWidth: Int): Boolean = y < edgeWidth(cutoutWidth)

    /**
     * onDown: a column or the big button seeks at once, unless forward seeks are counted (a forward repeat runs); a
     * back button, whatever is counted, cancels a speed-up or else seeks back (row 174); in quiet mode a side strip's
     * top corner steps the speed (row 173).
     */
    fun down(zone: PanelZone, forwardCounted: Boolean, atTopEdge: Boolean = false, quietMode: Boolean = false): GestureAction =
        when (zone) {
            PanelZone.SEEK_TOP, PanelZone.BIG_BUTTON -> if (forwardCounted) GestureAction.None else GestureAction.SeekForward
            PanelZone.SEEK_BOTTOM -> if (forwardCounted) GestureAction.None else GestureAction.SeekBackward
            PanelZone.TOP_BACK -> GestureAction.CancelSpeedOrSeekBackward
            PanelZone.LEFT_EDGE, PanelZone.RIGHT_EDGE ->
                if (quietMode && atTopEdge) GestureAction.StepSpeed else GestureAction.None
            else -> GestureAction.None
        }

    // onSingleTapConfirmed: a tap on a column or in the centre stops a repeat first; K4 counts a buffering player as
    // playing (playWhenReady)
    fun tap(zone: PanelZone, playing: Boolean, repeat: Boolean): GestureAction = when (zone) {
        PanelZone.SEEK_TOP, PanelZone.SEEK_BOTTOM, PanelZone.BIG_BUTTON ->
            if (repeat) GestureAction.CancelSeekRepeat else GestureAction.None
        PanelZone.CENTER -> when {
            repeat -> GestureAction.CancelSeekRepeat
            playing -> GestureAction.ToggleOverlay
            else -> GestureAction.CloseToList
        }
        else -> GestureAction.None
    }

    fun doubleTap(zone: PanelZone): GestureAction = when (zone) {
        PanelZone.CENTER -> GestureAction.PauseOrResume
        PanelZone.TOP_EDGE -> GestureAction.CycleEffectsMode
        else -> GestureAction.None
    }

    fun longPress(zone: PanelZone): GestureAction = when (zone) {
        PanelZone.SEEK_TOP -> GestureAction.SeekForwardRepeat
        PanelZone.SEEK_BOTTOM -> GestureAction.SeekBackwardRepeat
        PanelZone.TOP_EDGE, PanelZone.TOP_BACK -> GestureAction.PictureInPicture
        PanelZone.BIG_BUTTON, PanelZone.CENTER -> GestureAction.CloseToList
        else -> GestureAction.None
    }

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
     * onFling on the panel, by the zone the swipe started in. From the right strip, up or down steps the brightness
     * outside quiet mode (row 162; in quiet mode the side strips' swipe up is the Later drawer row 177), and from the
     * left strip nothing; from the top strip and its back buttons, left or right lowers or raises the volume (row 154).
     * Those need no known duration. Elsewhere nothing while the file's saved duration is unknown; sideways jumps; up or
     * down after more than 64 dp sideways plays the previous or next file, marking this one finished when the swipe
     * drifted left; a plain swipe up or down from a column plays the previous or next file in quiet mode (row 178) and
     * otherwise does nothing; elsewhere a plain swipe up pushes the file to the background outside quiet mode with the
     * volume above 0 (row 160), and otherwise stops and closes M4 (P2-D04, row 179); a plain swipe down stops and
     * closes M4, or in quiet mode closes the player under the blank screen (row 299). volume is the music stream's
     * before the swipe.
     */
    fun fling(
        zone: PanelZone,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        velocityX: Float,
        velocityY: Float,
        savedDuration: Long,
        volume: Int,
        quietMode: Boolean,
    ): GestureAction {
        val direction = direction(startX, startY, endX, endY, velocityX, velocityY)
        when (zone) {
            PanelZone.LEFT_EDGE -> return GestureAction.None
            PanelZone.RIGHT_EDGE -> return when {
                quietMode -> GestureAction.None
                direction == SwipeDirection.UP -> GestureAction.StepBrightness(brighter = true)
                direction == SwipeDirection.DOWN -> GestureAction.StepBrightness(brighter = false)
                else -> GestureAction.None
            }
            PanelZone.TOP_EDGE, PanelZone.TOP_BACK -> return when (direction) {
                SwipeDirection.LEFT -> GestureAction.StepVolume(raise = false, volumeSteps(volume, velocityX))
                SwipeDirection.RIGHT -> GestureAction.StepVolume(raise = true, volumeSteps(volume, velocityX))
                else -> GestureAction.None
            }
            else -> {}
        }
        if (savedDuration <= 0) return GestureAction.None
        val column = zone == PanelZone.SEEK_TOP || zone == PanelZone.SEEK_BOTTOM
        val diagonal = isSwipe(startX, endX, swipePlayNextDistance)
        val drifted = startX > endX
        return when {
            direction == SwipeDirection.RIGHT || direction == SwipeDirection.LEFT -> GestureAction.Jump(endX - startX, velocityX)
            direction == SwipeDirection.UP && diagonal -> GestureAction.PlayPrevious(markFinished = drifted)
            direction == SwipeDirection.DOWN && diagonal -> GestureAction.PlayNext(markFinished = drifted)
            column && quietMode && direction == SwipeDirection.UP -> GestureAction.PlayPrevious(markFinished = false)
            column && quietMode && direction == SwipeDirection.DOWN -> GestureAction.PlayNext(markFinished = false)
            column -> GestureAction.None
            direction == SwipeDirection.UP && volume > 0 && !quietMode -> GestureAction.PushToBackground
            direction == SwipeDirection.UP -> GestureAction.Exit
            direction == SwipeDirection.DOWN -> GestureAction.ExitOrBlankScreen
            else -> GestureAction.None
        }
    }

    // one step per 1000 px/s of the swipe, and only one from volume 0
    fun volumeSteps(volume: Int, velocityX: Float): Int =
        if (volume == 0) 1 else (abs(velocityX) / SWIPE_THRESHOLD_VELOCITY).toInt()

    // MainActivity.ActionBarGestureListener.onFling: more than 48 dp sideways, at any speed GestureDetector calls a fling
    fun isToolbarSwipe(startX: Float, endX: Float): Boolean = isSwipe(startX, endX)

    // MainActivity.BlankScreenGestureListener.onFling: more than 48 dp either way, faster than 36 dp/s either way
    fun isBlankScreenSwipe(distanceX: Float, distanceY: Float, velocityX: Float, velocityY: Float): Boolean =
        (abs(distanceX) > swipeMinDistance || abs(distanceY) > swipeMinDistance) &&
            (abs(velocityX) > swipeThresholdVelocity || abs(velocityY) > swipeThresholdVelocity)

    // onFling: a swipe within 1.5 s of a pinch's end is skipped, as the pinch's last lift often reads as one
    fun isAfterPinch(now: Long, pinchEndedAt: Long?): Boolean =
        pinchEndedAt != null && now - pinchEndedAt < ON_SCALE_ON_FLING_DETECT_TIME

    private fun isSwipe(a: Float, b: Float, swipeDistance: Int = 0): Boolean = abs(a - b) > max(swipeDistance, swipeMinDistance)

    companion object {
        // App.SWIPE_MIN_DISTANCE_DP and SWIPE_THRESHOLD_VELOCITY_DP (dp/s), PlayerFragment.SWIPE_PLAY_NEXT_DISTANCE and
        // VOLUME_SWIPE_THRESHOLD_VELOCITY (px/s)
        const val SWIPE_MIN_DISTANCE_DP = 48
        const val SWIPE_THRESHOLD_VELOCITY_DP = 36
        const val SWIPE_PLAY_NEXT_DISTANCE_DP = 64
        const val SWIPE_THRESHOLD_VELOCITY = 1000

        // PlayerFragment.ON_SCALE_ON_FLING_DETECT_TIME
        const val ON_SCALE_ON_FLING_DETECT_TIME = 1500L

        // PlayerFragment.ON_LONG_PRESS_DETECT_TIME and ON_LONG_PRESS_IGNORE_TIME: a hold's window, both ends in
        const val HOLD_MIN = 500L
        const val HOLD_MAX = 5000L

        // PlayerFragment.EDGE_ACTION_WIDTH_DP, SEEK_BUTTON_WIDTH_DP and BIG_BUTTON_WIDTH_DP
        const val EDGE_ACTION_WIDTH_DP = 30
        const val SEEK_BUTTON_WIDTH_DP = 120
        const val BIG_BUTTON_WIDTH_DP = 200

        // fragment_player.xml: the gesture panel ends this far above the bottom, which drives only the seek bar
        const val SEEK_BAR_STRIP_DP = 50

        fun dpToPx(dp: Int, densityDpi: Int): Int = dp * densityDpi / DENSITY_DEFAULT

        private const val DENSITY_DEFAULT = 160
    }
}

/**
 * PlayerFragment's mLastSeekForwardTime and mLastSeekBackwardTime and GesturePanelGestureListener.onTouch, which runs
 * after the gesture detector on every touch event: in quiet mode, a finger down on a forward column or the big button
 * and one on a back button keep their times (the down), and a down or move 0.5 to 5 s later, wherever the finger is
 * then, starts a forward repeat in the top strip's height of a forward column (row 176) or plays the next file on a back
 * button (row 175), once per finger down. A lift on either clears the back button's time, and stops a running repeat
 * when the forward time is still kept, that is when no hold fired: a repeat a hold started goes on after the lift, as
 * in K4. Times are on now's clock.
 */
class PanelHolds(private val now: () -> Long) {
    private var forwardDownAt: Long? = null
    private var backDownAt: Long? = null

    // onDown, every finger down, before the down's own action
    fun down(zone: PanelZone) {
        val at = now()
        forwardDownAt = if (zone == PanelZone.SEEK_TOP || zone == PanelZone.BIG_BUTTON) at else null
        backDownAt = if (zone == PanelZone.TOP_BACK) at else null
    }

    // onTouch: zone and atTopEdge are where the finger is now; repeat is whether a seek repeat runs
    fun touch(phase: TouchPhase, zone: PanelZone, atTopEdge: Boolean, quietMode: Boolean, repeat: Boolean): GestureAction {
        val forwardHold = zone == PanelZone.SEEK_TOP && atTopEdge
        val backHold = zone == PanelZone.TOP_BACK
        if (!quietMode || !(forwardHold || backHold)) return GestureAction.None
        return when (phase) {
            TouchPhase.DOWN, TouchPhase.MOVE -> when {
                forwardHold && isHeld(forwardDownAt) -> {
                    forwardDownAt = null
                    GestureAction.SeekForwardRepeat
                }
                backHold && isHeld(backDownAt) -> {
                    backDownAt = null
                    GestureAction.PlayNext(markFinished = false)
                }
                else -> GestureAction.None
            }
            TouchPhase.UP -> {
                backDownAt = null
                if (repeat && forwardDownAt != null) {
                    forwardDownAt = null
                    GestureAction.CancelSeekRepeat
                } else {
                    GestureAction.None
                }
            }
        }
    }

    private fun isHeld(at: Long?): Boolean = at != null && now() - at in PlayerGestures.HOLD_MIN..PlayerGestures.HOLD_MAX
}
