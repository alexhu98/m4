/*
 * Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Modified for M4: K4's sofia.view.RotateGestureDetector converted from Java to Kotlin and moved to M4's player
 * package; its behaviour is unchanged, but that a move with one finger on the screen while a gesture that began at
 * the screen's edge is still pending does nothing, where K4's read a second finger that wasn't there and threw.
 */

package com.prettygoodcomputing.m4.player

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.atan2

/**
 * Detects a two-finger rotation from the [MotionEvent]s given to [onTouchEvent], as Android's ScaleGestureDetector
 * detects a pinch. A gesture whose fingers start within the edge slop begins only once both have moved out of it.
 */
class RotateGestureDetector(private val context: Context, private val listener: OnRotateGestureListener) {
    /**
     * The gesture's callbacks: one [onRotateBegin], zero or more [onRotate], one [onRotateEnd]. [onRotate] returns
     * whether the detector takes the event as its new starting point; while it returns false, [rotation] stays the
     * whole turn since the gesture began.
     */
    interface OnRotateGestureListener {
        fun onRotate(detector: RotateGestureDetector): Boolean
        fun onRotateBegin(detector: RotateGestureDetector): Boolean
        fun onRotateEnd(detector: RotateGestureDetector)
    }

    /** Does nothing: [onRotate] returns false, so [onRotateEnd] reads the whole turn, and [onRotateBegin] true. */
    open class SimpleOnRotateGestureListener : OnRotateGestureListener {
        override fun onRotate(detector: RotateGestureDetector): Boolean = false
        override fun onRotateBegin(detector: RotateGestureDetector): Boolean = true
        override fun onRotateEnd(detector: RotateGestureDetector) = Unit
    }

    private var gestureInProgress = false
    private var prevEvent: MotionEvent? = null
    private var currEvent: MotionEvent? = null

    /** The point between the two fingers, or the one left on the screen as the gesture ends. */
    var focusX = 0.0f
        private set
    var focusY = 0.0f
        private set

    private var prevFingerDiffX = 0.0f
    private var prevFingerDiffY = 0.0f
    private var currFingerDiffX = 0.0f
    private var currFingerDiffY = 0.0f
    private var currSlope = 0.0f
    private var prevSlope = 0.0f
    private var rotationDegrees = 0.0f
    private var currPressure = 0.0f
    private var prevPressure = 0.0f

    /** The time in ms between the starting event and the current one. */
    var timeDelta = 0L
        private set

    private val edgeSlop = ViewConfiguration.get(context).scaledEdgeSlop.toFloat()
    private var rightSlopEdge = 0.0f
    private var bottomSlopEdge = 0.0f
    private var sloppyGesture = false

    val isInProgress: Boolean get() = gestureInProgress

    fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.action
        if (!gestureInProgress) {
            when (action and MotionEvent.ACTION_MASK) {
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // as orientation can change, query the metrics in touch down
                    val metrics = context.resources.displayMetrics
                    rightSlopEdge = metrics.widthPixels - edgeSlop
                    bottomSlopEdge = metrics.heightPixels - edgeSlop

                    // Be paranoid in case we missed an event
                    reset()

                    prevEvent = MotionEvent.obtain(event)
                    timeDelta = 0

                    setContext(event)

                    // a finger at the edge may be the side of the hand, so the gesture waits until both leave it
                    val p0sloppy = isSloppy(event.rawX, event.rawY)
                    val p1sloppy = isSloppy(getRawX(event, 1), getRawY(event, 1))
                    when {
                        p0sloppy && p1sloppy -> {
                            focusX = -1.0f
                            focusY = -1.0f
                            sloppyGesture = true
                        }
                        p0sloppy -> {
                            focusX = event.getX(1)
                            focusY = event.getY(1)
                            sloppyGesture = true
                        }
                        p1sloppy -> {
                            focusX = event.getX(0)
                            focusY = event.getY(0)
                            sloppyGesture = true
                        }
                        else -> gestureInProgress = listener.onRotateBegin(this)
                    }
                }
                MotionEvent.ACTION_MOVE -> if (sloppyGesture && event.pointerCount > 1) {
                    // Initiate sloppy gestures if we've moved outside of the slop area.
                    val p0sloppy = isSloppy(event.rawX, event.rawY)
                    val p1sloppy = isSloppy(getRawX(event, 1), getRawY(event, 1))
                    when {
                        p0sloppy && p1sloppy -> {
                            focusX = -1.0f
                            focusY = -1.0f
                        }
                        p0sloppy -> {
                            focusX = event.getX(1)
                            focusY = event.getY(1)
                        }
                        p1sloppy -> {
                            focusX = event.getX(0)
                            focusY = event.getY(0)
                        }
                        else -> {
                            sloppyGesture = false
                            gestureInProgress = listener.onRotateBegin(this)
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> if (sloppyGesture) {
                    // Set focus point to the remaining finger
                    val id = remainingIndex(action)
                    focusX = event.getX(id)
                    focusY = event.getY(id)
                }
            }
        } else {
            // Transform gesture in progress - attempt to handle it
            when (action and MotionEvent.ACTION_MASK) {
                MotionEvent.ACTION_POINTER_UP -> {
                    // Gesture ended
                    setContext(event)

                    // Set focus point to the remaining finger
                    val id = remainingIndex(action)
                    focusX = event.getX(id)
                    focusY = event.getY(id)

                    if (!sloppyGesture) listener.onRotateEnd(this)
                    reset()
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (!sloppyGesture) listener.onRotateEnd(this)
                    reset()
                }
                MotionEvent.ACTION_MOVE -> {
                    setContext(event)

                    // Only accept the event if our relative pressure is within a certain limit - this can help filter
                    // shaky data as a finger is lifted.
                    if (currPressure / prevPressure > PRESSURE_THRESHOLD) {
                        val updatePrevious = listener.onRotate(this)
                        if (updatePrevious) {
                            prevEvent?.recycle()
                            prevEvent = MotionEvent.obtain(event)
                        }
                    }
                }
            }
        }
        return true
    }

    private fun isSloppy(x: Float, y: Float): Boolean = x < edgeSlop || y < edgeSlop || x > rightSlopEdge || y > bottomSlopEdge

    private fun remainingIndex(action: Int): Int =
        if ((action and MotionEvent.ACTION_POINTER_INDEX_MASK) shr MotionEvent.ACTION_POINTER_INDEX_SHIFT == 0) 1 else 0

    private fun setContext(curr: MotionEvent) {
        currEvent?.recycle()
        currEvent = MotionEvent.obtain(curr)

        currSlope = -1.0f
        prevSlope = -1.0f
        rotationDegrees = -1.0f

        val prev = prevEvent ?: return
        val px0 = prev.getX(0)
        val py0 = prev.getY(0)
        val px1 = prev.getX(1)
        val py1 = prev.getY(1)
        val cx0 = curr.getX(0)
        val cy0 = curr.getY(0)
        val cx1 = curr.getX(1)
        val cy1 = curr.getY(1)

        val pvx = px1 - px0
        val pvy = py1 - py0
        val cvx = cx1 - cx0
        val cvy = cy1 - cy0
        prevFingerDiffX = pvx
        prevFingerDiffY = pvy
        currFingerDiffX = cvx
        currFingerDiffY = cvy

        focusX = cx0 + cvx * 0.5f
        focusY = cy0 + cvy * 0.5f

        timeDelta = curr.eventTime - prev.eventTime
        currPressure = curr.getPressure(0) + curr.getPressure(1)
        prevPressure = prev.getPressure(0) + prev.getPressure(1)
    }

    private fun reset() {
        prevEvent?.recycle()
        prevEvent = null
        currEvent?.recycle()
        currEvent = null
        sloppyGesture = false
        gestureInProgress = false
    }

    /** The slope of the line between the two fingers now. */
    val currentSlope: Float
        get() {
            if (currSlope == -1.0f) currSlope = currFingerDiffY / currFingerDiffX
            return currSlope
        }

    /** The slope of the line between the two fingers at the starting event. */
    val previousSlope: Float
        get() {
            if (prevSlope == -1.0f) prevSlope = prevFingerDiffY / prevFingerDiffX
            return prevSlope
        }

    /** The turn in degrees of the line between the two fingers from the starting event to the current one. */
    val rotation: Float
        get() {
            if (rotationDegrees == -1.0f) {
                val prevAngle = atan2(prevFingerDiffY, prevFingerDiffX)
                val currAngle = atan2(currFingerDiffY, currFingerDiffX)
                rotationDegrees = ((currAngle - prevAngle) * 180 / Math.PI).toFloat()
            }
            return rotationDegrees
        }

    /** The time of the event being handled. */
    val eventTime: Long
        get() = currEvent?.eventTime ?: 0L

    private companion object {
        // the ratio of the fingers' combined pressure to the starting event's below which a move is taken for a
        // finger lifting and ignored; tuned by AOSP by experiment
        const val PRESSURE_THRESHOLD = 0.67f

        // MotionEvent has no getRawX(int) or getRawY(int) before API 29
        fun getRawX(event: MotionEvent, pointerIndex: Int): Float = event.getX(pointerIndex) + event.rawX - event.x

        fun getRawY(event: MotionEvent, pointerIndex: Int): Float = event.getY(pointerIndex) + event.rawY - event.y
    }
}
