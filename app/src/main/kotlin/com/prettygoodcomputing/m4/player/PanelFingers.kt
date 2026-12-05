package com.prettygoodcomputing.m4.player

import android.view.MotionEvent

/**
 * The gesture panel's own fingers, as Android's split touches give K4's panel view: a finger that lands below the panel,
 * on the seek bar's strip, takes no part in a tap, pinch or twist there. Compose hands the panel every finger on the
 * screen, so [split] keeps the ones that landed inside its [width] and [height], as ViewGroup does with
 * MotionEvent.split: a down or lift of another finger reaches the panel as a move, and the panel's first finger down
 * and last lift as a down and an up.
 */
internal class PanelFingers {
    private val own = mutableSetOf<Int>()
    var width = 0
    var height = 0

    /** The panel's share of [event]: the event itself when every finger is the panel's, null when none is. */
    fun split(event: MotionEvent): MotionEvent? {
        val actionId = event.getPointerId(event.actionIndex)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                own.clear()
                if (isInside(event, event.actionIndex)) own += actionId
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (isInside(event, event.actionIndex)) own += actionId
        }
        val ids = (0 until event.pointerCount).map(event::getPointerId).filter { it in own }
        val split = when {
            ids.isEmpty() -> null
            ids.size == event.pointerCount -> event
            else -> obtain(event, ids, action(event.actionMasked, actionId, ids))
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> own.clear()
            MotionEvent.ACTION_POINTER_UP -> own -= actionId
        }
        return split
    }

    private fun isInside(event: MotionEvent, index: Int): Boolean {
        val x = event.getX(index)
        val y = event.getY(index)
        return x >= 0 && y >= 0 && x < width && y < height
    }

    private fun action(masked: Int, actionId: Int, ids: List<Int>): Int {
        if (actionId !in ids) return if (masked == MotionEvent.ACTION_CANCEL) masked else MotionEvent.ACTION_MOVE
        val index = ids.indexOf(actionId) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        return when (masked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                if (ids.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN or index
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                if (ids.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP or index
            else -> masked
        }
    }

    // the raw positions kept as the screen's, as RotateGestureDetector reads them against the display's edges
    private fun obtain(event: MotionEvent, ids: List<Int>, action: Int): MotionEvent {
        val offsetX = event.rawX - event.x
        val offsetY = event.rawY - event.y
        val properties = Array(ids.size) { MotionEvent.PointerProperties() }
        val coords = Array(ids.size) { MotionEvent.PointerCoords() }
        ids.forEachIndexed { i, id ->
            val index = event.findPointerIndex(id)
            event.getPointerProperties(index, properties[i])
            event.getPointerCoords(index, coords[i])
            coords[i].x += offsetX
            coords[i].y += offsetY
        }
        val split = MotionEvent.obtain(
            event.downTime, event.eventTime, action, ids.size, properties, coords, event.metaState, event.buttonState,
            event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source, event.flags,
        )
        split.offsetLocation(-offsetX, -offsetY)
        return split
    }
}
