package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.testing.RemoteGestures

object RecordedTouches {
    val recording = RemoteGestures.load()

    val config = recording.environment.let {
        PadConfig(it.density, it.xdpi, it.touchSlop, honorsCanceledFlag = it.sdk >= 33)
    }

    fun case(name: String) = recording.cases.single { it.name == name }

    fun RemoteGestures.Step.toTouchEvent() = TouchEvent(
        action = when (action) {
            "down" -> TouchAction.DOWN
            "pointer_down" -> TouchAction.POINTER_DOWN
            "move" -> TouchAction.MOVE
            "pointer_up" -> TouchAction.POINTER_UP
            "up" -> TouchAction.UP
            "cancel" -> TouchAction.CANCEL
            else -> error("unknown action $action")
        },
        actionIndex = index ?: 0,
        pointers = pointers.orEmpty().map { TouchPointer(it.id, it.x, it.y, it.major) },
        canceled = canceled == true,
        velocityX = vx ?: 0f,
        velocityY = vy ?: 0f,
    )
}
