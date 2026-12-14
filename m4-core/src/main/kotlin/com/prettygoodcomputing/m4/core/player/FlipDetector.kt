package com.prettygoodcomputing.m4.core.player

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/** FlipDetector.FlipListener: what a run of accelerometer readings says about how the phone lies. */
interface FlipListener {
    fun onFaceDown()

    fun onFaceUp()

    fun onFaceEdge()

    fun onFaceEdgeUnconfirmed()

    // repeated while the phone stays well away from face down (or up)
    fun onNotFaceDown()

    fun onNotFaceUp()
}

/**
 * K4's FlipDetector (rows 282, 284, 285): face down or face up within 23° of flat for 5 readings in a row, each less
 * than 1 s after the last, is a flip, told once until the phone has been seen at least 60° away from that side for 5
 * readings, which onNotFaceDown and onNotFaceUp repeat at every reading after; within 12° of standing on an edge, the
 * first reading is onFaceEdge and every later one onFaceEdgeUnconfirmed. A reading more than 1.5 m/s² off gravity is a
 * knock or a shake: it breaks every run and says nothing else. Readings come with their time in nanoseconds, as K4's
 * System.nanoTime() when each arrives.
 */
class FlipDetector(private val listener: FlipListener, startedAt: Long) {
    private var eventOccurred = NONE
    private var eventCount = 0
    private var notFaceDownCount = 0
    private var notFaceUpCount = 0
    private var lastEventTime = startedAt

    fun onReading(x: Float, y: Float, z: Float, now: Long) {
        if (now - lastEventTime >= MAX_EVENT_TIME_GAP) resetCounts()
        lastEventTime = now
        val g = sqrt(x * x + y * y + z * z)
        if (abs(g - GRAVITY_EARTH) > MAX_GRAVITY_DEVIATION) {
            resetCounts()
            return
        }
        // 0 is flat face down, 90 standing on an edge, 180 flat face up
        val angle = Math.toDegrees(acos((-z / g).coerceIn(-1f, 1f).toDouble())).toFloat()
        if (angle > NOT_FACE_DOWN_ANGLE) {
            if (++notFaceDownCount >= MIN_EVENT_COUNT) {
                notFaceDownCount = MIN_EVENT_COUNT
                if (eventOccurred == FACE_DOWN) eventOccurred = NONE
                listener.onNotFaceDown()
            }
        } else {
            notFaceDownCount = 0
        }
        if (angle < NOT_FACE_UP_ANGLE) {
            if (++notFaceUpCount >= MIN_EVENT_COUNT) {
                notFaceUpCount = MIN_EVENT_COUNT
                if (eventOccurred == FACE_UP) eventOccurred = NONE
                listener.onNotFaceUp()
            }
        } else {
            notFaceUpCount = 0
        }
        when {
            angle > FACE_UP_ANGLE && eventOccurred != FACE_UP -> {
                if (++eventCount >= MIN_EVENT_COUNT) {
                    eventOccurred = FACE_UP
                    eventCount = 0
                    listener.onFaceUp()
                }
            }
            angle < FACE_DOWN_ANGLE && eventOccurred != FACE_DOWN -> {
                if (++eventCount >= MIN_EVENT_COUNT) {
                    eventOccurred = FACE_DOWN
                    eventCount = 0
                    listener.onFaceDown()
                }
            }
            else -> {
                eventCount = 0
                if (abs(angle - 90) < FACE_EDGE_ANGLE) {
                    if (eventOccurred != FACE_EDGE) {
                        eventOccurred = FACE_EDGE
                        listener.onFaceEdge()
                    } else {
                        listener.onFaceEdgeUnconfirmed()
                    }
                }
            }
        }
    }

    private fun resetCounts() {
        eventCount = 0
        notFaceDownCount = 0
        notFaceUpCount = 0
    }

    companion object {
        const val MIN_EVENT_COUNT = 5
        const val MAX_EVENT_TIME_GAP = 1_000_000_000L
        const val FACE_DOWN_ANGLE = 23f
        const val FACE_UP_ANGLE = 180 - FACE_DOWN_ANGLE
        const val NOT_FACE_DOWN_ANGLE = 60f
        const val NOT_FACE_UP_ANGLE = 180 - NOT_FACE_DOWN_ANGLE
        const val FACE_EDGE_ANGLE = 12f
        const val MAX_GRAVITY_DEVIATION = 1.5f

        // SensorManager.GRAVITY_EARTH
        const val GRAVITY_EARTH = 9.80665f

        private const val NONE = 0
        private const val FACE_UP = 1
        private const val FACE_DOWN = 2
        private const val FACE_EDGE = 3
    }
}
