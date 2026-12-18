package com.prettygoodcomputing.m4.core.library

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// K4's SelectionSwipe: how many rows a remote swipe moves the list's selection
object SelectionSwipe {
    const val DISTANCE_PER_ROW_DP = 150f
    const val VELOCITY_FAST_DP = 1500f
    const val LONG_FAST_BOOST_MAX = 2f

    fun getRows(distanceDp: Float, velocityDp: Float): Int {
        val distanceRows = distanceDp / DISTANCE_PER_ROW_DP
        val speed = max(1f, velocityDp / VELOCITY_FAST_DP)
        val velocityFactor = speed * speed
        // a swipe longer than a row counts for more the faster it goes, so a fast full swipe travels far
        val longFastBoost = max(1f, distanceRows).pow(min(LONG_FAST_BOOST_MAX, speed - 1f))
        val rows = distanceRows * velocityFactor * longFastBoost
        return if (rows.isNaN()) 1 else max(1, rows.roundToInt())
    }
}
