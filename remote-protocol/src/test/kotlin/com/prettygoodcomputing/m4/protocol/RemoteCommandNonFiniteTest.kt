package com.prettygoodcomputing.m4.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteCommandNonFiniteTest {

    private val nonFinite = listOf("NaN", "Infinity", "-Infinity")

    @Test
    fun nonFiniteJumpFallsBackToNoMove() {
        nonFinite.forEach {
            val parsed = RemoteCommand.parse("jump", mapOf("distance" to it, "velocity" to it))
            assertEquals(RemoteCommand.Jump(0f, 0f), parsed)
            assertEquals(mapOf("distance" to "0", "velocity" to "0"), parsed?.params)
        }
    }

    @Test
    fun nonFinitePinchFallsBackToNoChange() {
        nonFinite.forEach {
            assertEquals(RemoteCommand.Pinch(1f, 0f), RemoteCommand.parse("pinch", mapOf("scale" to it, "angle" to it)))
        }
    }

    @Test
    fun nonFiniteSwipeFallsBackToOneRow() {
        nonFinite.forEach {
            val swipe = mapOf("finished" to "1", "distance" to it, "velocity" to it)
            assertEquals(RemoteCommand.Next(true), RemoteCommand.parse("next", swipe))
            assertEquals(RemoteCommand.Previous(true), RemoteCommand.parse("previous", swipe))
        }
    }
}
