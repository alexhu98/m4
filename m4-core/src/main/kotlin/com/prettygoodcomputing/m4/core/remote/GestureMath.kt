package com.prettygoodcomputing.m4.core.remote

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot


object GestureMath {
    // K4's minimum swipe distance, about its 1000 px/s minimum speed on a phone screen,
    // and the sideways drift that makes its vertical swipe diagonal
    const val SWIPE_MIN_DISTANCE_DP = 48f
    const val SWIPE_MIN_VELOCITY_DP = 400f
    const val SWIPE_DIAGONAL_DRIFT_DP = 64f
    // K4's top edge, where its corners fast forward in quiet mode
    const val TOP_LEFT_CORNER_DP = 60f

    sealed class Swipe {
        data class Up(val driftsLeft: Boolean, val distance: Float, val velocity: Float) : Swipe()
        data class Down(val driftsLeft: Boolean, val distance: Float, val velocity: Float) : Swipe()
        data class Sideways(val distance: Float, val velocity: Float) : Swipe()
    }

    // like a swipe on K4's player: the faster direction wins, and it has to go far and fast enough
    fun classifySwipe(distanceX: Float, distanceY: Float, velocityX: Float, velocityY: Float): Swipe? {
        return when (abs(velocityX) < abs(velocityY)) {
            true -> when (abs(distanceY) > SWIPE_MIN_DISTANCE_DP && abs(velocityY) > SWIPE_MIN_VELOCITY_DP) {
                true -> {
                    val driftsLeft = distanceX < -SWIPE_DIAGONAL_DRIFT_DP
                    val distance = abs(distanceY)
                    val velocity = abs(velocityY)
                    if (distanceY < 0) Swipe.Up(driftsLeft, distance, velocity) else Swipe.Down(driftsLeft, distance, velocity)
                }
                false -> null
            }
            false -> when (abs(distanceX) > SWIPE_MIN_DISTANCE_DP && abs(velocityX) > SWIPE_MIN_VELOCITY_DP) {
                true -> Swipe.Sideways(distanceX, velocityX)
                false -> null
            }
        }
    }

    fun isInTopLeftCorner(x: Float, y: Float): Boolean {
        return x < TOP_LEFT_CORNER_DP && y < TOP_LEFT_CORNER_DP
    }

    fun getSpread(downDx: Float, downDy: Float, dx: Float, dy: Float): Float? {
        val downSpan = hypot(downDx, downDy)
        return if (downSpan > 0f) hypot(dx, dy) / downSpan else null
    }

    fun getTurn(downDx: Float, downDy: Float, dx: Float, dy: Float): Float {
        val downAngle = atan2(downDy, downDx)
        val angle = atan2(dy, dx)
        // the shorter way round
        var turn = Math.toDegrees((angle - downAngle).toDouble()).toFloat()
        when {
            turn > 180f -> turn -= 360f
            turn < -180f -> turn += 360f
        }
        return turn
    }
}
