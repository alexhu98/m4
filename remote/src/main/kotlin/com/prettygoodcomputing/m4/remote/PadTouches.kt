package com.prettygoodcomputing.m4.remote

import android.view.MotionEvent
import android.view.VelocityTracker
import com.prettygoodcomputing.m4.core.remote.GesturePad
import com.prettygoodcomputing.m4.core.remote.TouchAction
import com.prettygoodcomputing.m4.core.remote.TouchEvent
import com.prettygoodcomputing.m4.core.remote.TouchPointer

/**
 * Hands Android's raw touches to the pad, as K4 Remote's GesturePadView read them: every pointer with its contact
 * size, including the one lifting, the system's cancel flag, and on UP the speed a VelocityTracker measured.
 */
class PadTouches(private val pad: GesturePad) {

    private var velocityTracker: VelocityTracker? = null

    fun onTouch(event: MotionEvent): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> TouchAction.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> TouchAction.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> TouchAction.MOVE
            MotionEvent.ACTION_POINTER_UP -> TouchAction.POINTER_UP
            MotionEvent.ACTION_UP -> TouchAction.UP
            MotionEvent.ACTION_CANCEL -> TouchAction.CANCEL
            else -> return true
        }
        val tracker = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
        if (action == TouchAction.DOWN) {
            tracker.clear()
        }
        tracker.addMovement(event)
        var velocityX = 0f
        var velocityY = 0f
        if (action == TouchAction.UP) {
            tracker.computeCurrentVelocity(1000)
            velocityX = tracker.xVelocity
            velocityY = tracker.yVelocity
        }
        val pointers = (0 until event.pointerCount).map {
            TouchPointer(event.getPointerId(it), event.getX(it), event.getY(it), event.getTouchMajor(it))
        }
        val canceled = event.flags and MotionEvent.FLAG_CANCELED != 0
        pad.onTouch(TouchEvent(action, event.actionIndex, pointers, canceled, velocityX, velocityY))
        return true
    }

    /** The pad left the screen. */
    fun release() {
        velocityTracker?.recycle()
        velocityTracker = null
        pad.detach()
    }
}
