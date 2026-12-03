package com.prettygoodcomputing.m4.core.remote

import kotlin.math.hypot
import kotlin.math.max

fun interface Cancelable {
    fun cancel()
}

fun interface Timers {
    fun post(delayMillis: Long, action: () -> Unit): Cancelable
}

enum class TouchAction { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

data class TouchPointer(val id: Int, val x: Float, val y: Float, val touchMajor: Float)

/**
 * One touch event in pixels, as Android reports it. velocityX and velocityY, in px/s, matter only on UP: what a
 * VelocityTracker fed this gesture's DOWN, MOVE and UP events gives.
 */
data class TouchEvent(
    val action: TouchAction,
    val actionIndex: Int,
    val pointers: List<TouchPointer>,
    val canceled: Boolean = false,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
)

/**
 * @param touchSlop Android's scaled touch slop in px; a finger resting in bed wobbles more, so twice it counts as a move.
 * @param honorsCanceledFlag whether Android marks touches it cancelled (Android 13 and later).
 */
data class PadConfig(
    val density: Float,
    val xdpi: Float,
    val touchSlop: Int,
    val honorsCanceledFlag: Boolean,
) {
    val moveSlop = touchSlop * 2f
    val palmSize = GesturePad.PALM_SIZE_MM * xdpi * (1f / 25.4f)
}

/**
 * K4 Remote's touch pad, ported from its GesturePadView. The top part (as much taller than the bottom as K4's
 * Forward button is than its Back button) is Forward, the bottom part is Back, and the top left corner is the
 * player's top corner. A finger down is a tap right away, after a moment's wait for a second finger, and a finger
 * kept still is a hold. A finger that slides is a swipe; two fingers tap, hold, or slide to pinch or twist; three
 * fingers held still leave the Remote. A finger resting long after its hold is someone who has fallen asleep.
 *
 * A gesture is dropped when a fourth finger or a palm-sized contact touches, three fingers do anything but hold,
 * or the system cancels it, so a blanket or a resting hand does not send more than the first tap.
 */
class GesturePad(private val config: PadConfig, private val timers: Timers) {

    enum class Gesture {
        TAP,
        BACK_TAP,
        CORNER_TAP,
        TAP_RELEASE,
        HOLD,
        BACK_HOLD,
        HOLD_RELEASE,
        REST,
        SWIPE_UP,
        SWIPE_DOWN,
        SWIPE_UP_LEFT,
        SWIPE_DOWN_LEFT,
        TWO_FINGER_TAP,
        TWO_FINGER_HOLD,
        THREE_FINGER_HOLD,
    }

    interface Listener {
        fun onFingerDown()
        fun onGesture(gesture: Gesture)
        fun onSwipe(gesture: Gesture, distance: Float, velocity: Float)
        // a swipe left or right, in dp and dp/s, negative to the left
        fun onJump(distance: Float, velocity: Float)
        // two fingers that slid: their spread as a factor of where they landed, and their turn in degrees, -180 to 180
        fun onPinch(scale: Float, angle: Float)
    }

    var listener: Listener? = null

    /** The pad's height in px, which places the divider between Forward and Back. */
    var height = 0f

    /** False while the screen is covered: touches are ignored and any gesture in progress is dropped. */
    var touchEnabled = true
        set(value) {
            field = value
            if (!value) {
                reset()
                cancelRest()
                held = false
            }
        }

    /** True waits longer before a tap goes out, so a swipe that starts slowly cannot send a tap first. */
    var slowTap = false

    private class Point(val x: Float, val y: Float)

    private val downPoints = HashMap<Int, Point>()
    private var holdTimer: Cancelable? = null
    private var tapTimer: Cancelable? = null
    private var restTimer: Cancelable? = null
    private var maxPointers = 0
    // the current gesture has already been handled (hold) or dropped
    private var gestureDone = true
    private var swiping = false
    private var pinching = false
    // the tap is waiting to see whether a second finger follows
    private var tapPending = false
    private var back = false
    private var corner = false
    // a one-finger hold went out and its finger is still down, alone
    private var held = false

    fun onTouch(event: TouchEvent) {
        if (!touchEnabled) {
            return
        }
        when (event.action) {
            TouchAction.DOWN -> {
                reset()
                cancelRest()
                held = false
                if (!hasPalm(event)) {
                    listener?.onFingerDown()
                    downPoints.clear()
                    addDownPoint(event)
                    val first = event.pointers[0]
                    back = first.y >= height * FORWARD_PART
                    corner = GestureMath.isInTopLeftCorner(first.x / config.density, first.y / config.density)
                    gestureDone = false
                    tapPending = true
                    tapTimer = timers.post(if (slowTap) SLOW_TAP_TIMEOUT else SECOND_FINGER_TIMEOUT) { sendPendingTap() }
                    holdTimer = timers.post(ONE_FINGER_HOLD_TIMEOUT) { onHold() }
                    restTimer = timers.post(REST_TIMEOUT) { dispatch(Gesture.REST) }
                }
            }
            TouchAction.POINTER_DOWN -> {
                cancelRest()
                held = false
                if (!gestureDone) {
                    addDownPoint(event)
                    when (maxPointers > 3 || swiping || pinching || hasPalm(event)) {
                        true -> drop()
                        false -> {
                            // a two- or three-finger gesture, not a tap, and its hold counts from the last finger
                            cancelPendingTap()
                            cancelHold()
                            holdTimer = timers.post(HOLD_TIMEOUT) { onHold() }
                        }
                    }
                }
            }
            TouchAction.MOVE -> {
                // the hold is over by then, but the finger is still watched
                if (hasPalm(event) || hasMoved(event)) {
                    cancelRest()
                }
                if (hasPalm(event)) {
                    held = false
                }
                if (!gestureDone) {
                    when {
                        hasPalm(event) -> drop()
                        !swiping && !pinching && hasMoved(event) -> when (maxPointers) {
                            1 -> {
                                // a swipe caught before its tap went out is just a swipe
                                cancelPendingTap()
                                swiping = true
                                cancelHold()
                            }
                            2 -> {
                                pinching = true
                                cancelHold()
                            }
                            else -> drop()
                        }
                    }
                }
            }
            TouchAction.POINTER_UP -> {
                cancelRest()
                // the first of two fingers lifting ends a two-finger tap or a pinch; three fingers only hold
                if (!gestureDone) {
                    when {
                        isCanceled(event) || maxPointers > 2 -> drop()
                        pinching -> onPinch(event)
                        else -> finish(Gesture.TWO_FINGER_TAP)
                    }
                }
            }
            TouchAction.UP -> {
                cancelRest()
                if (held) {
                    held = false
                    if (!isCanceled(event) && !hasPalm(event)) {
                        dispatch(Gesture.HOLD_RELEASE)
                    }
                }
                if (!gestureDone) {
                    when {
                        isCanceled(event) || hasPalm(event) -> drop()
                        swiping -> onSwipe(event)
                        else -> {
                            sendPendingTap()
                            finish(Gesture.TAP_RELEASE)
                        }
                    }
                }
            }
            TouchAction.CANCEL -> {
                cancelRest()
                held = false
                if (!gestureDone) {
                    drop()
                }
            }
        }
    }

    /** The pad left the screen: whatever was in progress is forgotten. */
    fun detach() {
        reset()
        cancelRest()
        held = false
    }

    private fun addDownPoint(event: TouchEvent) {
        val pointer = event.pointers[event.actionIndex]
        downPoints[pointer.id] = Point(pointer.x, pointer.y)
        maxPointers = max(maxPointers, event.pointers.size)
    }

    private fun sendPendingTap() {
        if (tapPending) {
            cancelPendingTap()
            dispatch(when {
                corner -> Gesture.CORNER_TAP
                back -> Gesture.BACK_TAP
                else -> Gesture.TAP
            })
        }
    }

    private fun cancelPendingTap() {
        tapTimer?.cancel()
        tapTimer = null
        tapPending = false
    }

    private fun cancelHold() {
        holdTimer?.cancel()
        holdTimer = null
    }

    private fun onHold() {
        if (!gestureDone) {
            when (maxPointers) {
                1 -> {
                    sendPendingTap()
                    // holding K4's corner does nothing more
                    when (corner) {
                        true -> reset()
                        false -> {
                            finish(if (back) Gesture.BACK_HOLD else Gesture.HOLD)
                            held = true
                        }
                    }
                }
                2 -> finish(Gesture.TWO_FINGER_HOLD)
                else -> finish(Gesture.THREE_FINGER_HOLD)
            }
        }
    }

    private fun onSwipe(event: TouchEvent) {
        val pointer = event.pointers[0]
        val down = downPoints[pointer.id] ?: return drop()
        val density = config.density
        val distanceX = (pointer.x - down.x) / density
        val distanceY = (pointer.y - down.y) / density
        val velocityX = event.velocityX / density
        val velocityY = event.velocityY / density
        reset()
        when (val swipe = GestureMath.classifySwipe(distanceX, distanceY, velocityX, velocityY)) {
            is GestureMath.Swipe.Up -> listener?.onSwipe(
                if (swipe.driftsLeft) Gesture.SWIPE_UP_LEFT else Gesture.SWIPE_UP, swipe.distance, swipe.velocity
            )
            is GestureMath.Swipe.Down -> listener?.onSwipe(
                if (swipe.driftsLeft) Gesture.SWIPE_DOWN_LEFT else Gesture.SWIPE_DOWN, swipe.distance, swipe.velocity
            )
            is GestureMath.Swipe.Sideways -> listener?.onJump(swipe.distance, swipe.velocity)
            null -> {}
        }
    }

    // like a pinch or a twist on K4's player, from where the fingers landed to where the first one lifts;
    // K4 decides whether it went far enough
    private fun onPinch(event: TouchEvent) {
        val p0 = event.pointers[0]
        val p1 = event.pointers[1]
        val first = downPoints[p0.id]
        val second = downPoints[p1.id]
        reset()
        if (first == null || second == null) {
            return
        }
        val downDx = second.x - first.x
        val downDy = second.y - first.y
        val dx = p1.x - p0.x
        val dy = p1.y - p0.y
        GestureMath.getSpread(downDx, downDy, dx, dy)?.let { spread ->
            listener?.onPinch(spread, GestureMath.getTurn(downDx, downDy, dx, dy))
        }
    }

    private fun finish(gesture: Gesture) {
        reset()
        dispatch(gesture)
    }

    private fun drop() {
        reset()
        cancelRest()
    }

    // apart from reset(), so that it outlives the hold
    private fun cancelRest() {
        restTimer?.cancel()
        restTimer = null
    }

    private fun reset() {
        cancelHold()
        cancelPendingTap()
        maxPointers = 0
        gestureDone = true
        swiping = false
        pinching = false
    }

    private fun dispatch(gesture: Gesture) {
        listener?.onGesture(gesture)
    }

    private fun hasMoved(event: TouchEvent) = event.pointers.any { pointer ->
        val down = downPoints[pointer.id]
        down != null && hypot(pointer.x - down.x, pointer.y - down.y) > config.moveSlop
    }

    private fun hasPalm(event: TouchEvent) = event.pointers.any { it.touchMajor > config.palmSize }

    private fun isCanceled(event: TouchEvent) = config.honorsCanceledFlag && event.canceled

    companion object {
        // how long a tap waits for a second finger; well under what a tap takes, so it still goes out on the down
        const val SECOND_FINGER_TIMEOUT = 80L
        // long enough for a slowly starting swipe to move, and well before a hold so a tap-hold still plays then repeats
        const val SLOW_TAP_TIMEOUT = 200L
        // K4's Forward button is 1.3 times as tall as its Back button
        const val FORWARD_PART = 1.3f / 2.3f
        const val HOLD_TIMEOUT = 600L
        const val ONE_FINGER_HOLD_TIMEOUT = 1000L
        // from the finger down
        const val REST_TIMEOUT = 5000L
        const val PALM_SIZE_MM = 20f
    }
}
