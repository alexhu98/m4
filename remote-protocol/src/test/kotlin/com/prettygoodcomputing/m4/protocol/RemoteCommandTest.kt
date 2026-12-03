package com.prettygoodcomputing.m4.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteCommandTest {

    @Test
    fun pinchEncodesWholePercentAndDegreesAsBeforeTheRefactor() {
        val command = RemoteCommand.Pinch(1.5f, -12.3f)
        assertEquals("pinch", command.name)
        assertEquals(listOf("scale" to "150", "angle" to "-12"), command.params.toList())
    }

    @Test
    fun jumpEncodesWholeDpAsBeforeTheRefactor() {
        val command = RemoteCommand.Jump(-87.6f, 1234.4f)
        assertEquals("jump", command.name)
        assertEquals(listOf("distance" to "-88", "velocity" to "1234"), command.params.toList())
    }

    @Test
    fun straightNextAndPreviousSendNoParamsAsBefore() {
        assertEquals(emptyMap<String, String>(), RemoteCommand.Next().params)
        assertEquals(emptyMap<String, String>(), RemoteCommand.Previous().params)
    }

    @Test
    fun nextAndPreviousMarkingFinishedSendTheFlag() {
        assertEquals(mapOf("finished" to "1"), RemoteCommand.Next(markFinished = true).params)
        assertEquals("previous", RemoteCommand.Previous(markFinished = true).name)
        assertEquals(mapOf("finished" to "1"), RemoteCommand.Previous(markFinished = true).params)
    }

    @Test
    fun nextAndPreviousSendTheSwipeDistanceInWholeDp() {
        assertEquals(mapOf("distance" to "213"), RemoteCommand.Next(distance = 212.6f).params)
        assertEquals(listOf("finished" to "1", "distance" to "90"),
            RemoteCommand.Previous(markFinished = true, distance = 90.2f).params.toList())
    }

    @Test
    fun nextAndPreviousSendTheSwipeSpeedInWholeDpPerSecond() {
        assertEquals(listOf("distance" to "150", "velocity" to "2401"),
            RemoteCommand.Next(distance = 150f, velocity = 2400.6f).params.toList())
        assertEquals(listOf("finished" to "1", "distance" to "90", "velocity" to "800"),
            RemoteCommand.Previous(true, 90f, 800f).params.toList())
    }

    @Test
    fun nextAndPreviousRoundTripThroughTheWire() {
        listOf(
            RemoteCommand.Next(), RemoteCommand.Next(true), RemoteCommand.Previous(), RemoteCommand.Previous(true),
            RemoteCommand.Next(distance = 150f), RemoteCommand.Previous(true, 300f),
            RemoteCommand.Next(false, 150f, 2400f), RemoteCommand.Previous(true, 300f, 900f)
        ).forEach { assertEquals(it, RemoteCommand.parse(it.name, it.params)) }
    }

    @Test
    fun nextAndPreviousFromAnOlderRemoteHaveNoDistance() {
        assertEquals(RemoteCommand.Next(), RemoteCommand.parse("next", emptyMap()))
        assertEquals(RemoteCommand.Previous(true), RemoteCommand.parse("previous", mapOf("finished" to "1")))
    }

    @Test
    fun plainCommandHasNoParams() {
        val command = RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP)
        assertEquals("tap", command.name)
        assertEquals(emptyMap<String, String>(), command.params)
    }

    @Test
    fun pinchRoundTripsThroughTheWire() {
        val sent = RemoteCommand.Pinch(0.62f, 45f)
        assertEquals(RemoteCommand.Pinch(0.62f, 45f), RemoteCommand.parse(sent.name, sent.params))
    }

    @Test
    fun jumpRoundTripsThroughTheWire() {
        val sent = RemoteCommand.Jump(-120f, 900f)
        assertEquals(RemoteCommand.Jump(-120f, 900f), RemoteCommand.parse(sent.name, sent.params))
    }

    @Test
    fun missingParamsFallBackToNeutralValues() {
        assertEquals(RemoteCommand.Pinch(1f, 0f), RemoteCommand.parse("pinch", emptyMap()))
        assertEquals(RemoteCommand.Jump(0f, 0f), RemoteCommand.parse("jump", mapOf("distance" to "x")))
    }

    @Test
    fun everyCommandParses() {
        RemoteProtocol.COMMANDS.forEach { name ->
            assertEquals(name, RemoteCommand.parse(name, emptyMap())?.name)
        }
    }

    @Test
    fun unknownCommandDoesNotParse() {
        assertNull(RemoteCommand.parse("self_destruct", emptyMap()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun plainRejectsACommandThatTakesParams() {
        RemoteCommand.Plain(RemoteProtocol.COMMAND_PINCH)
    }

    @Test(expected = IllegalArgumentException::class)
    fun plainRejectsNext() {
        RemoteCommand.Plain(RemoteProtocol.COMMAND_NEXT)
    }
}
