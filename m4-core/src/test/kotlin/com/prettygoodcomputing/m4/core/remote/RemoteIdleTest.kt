package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.RemoteControl.Companion.FACE_DOWN_IDLE_TIMEOUT
import com.prettygoodcomputing.m4.core.remote.RemoteControl.Companion.IDLE_TIMEOUT
import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.PLAYING
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** RemoteControl's face-down blank, idle times and Wi-Fi locks, on virtual time. */
class RemoteIdleTest {

    private val rig = RemoteRig()

    private fun answer(name: String) = rig.client.commands.single { it.command?.name == name && !it.answered }.answer(PLAYING)

    private fun goesIdleAt(time: Long) = rig.run {
        advanceTo(time - 1)
        val wasIdle = control.idle
        advanceTo(time)
        !wasIdle && idleChanges.lastOrNull() == "$time idle"
    }

    @Test
    @Covers(395)
    fun faceDownBlanksAfterHalfASecondThenSendsIdle() {
        rig.connect(PLAYING)
        rig.advanceTo(2000)
        rig.faceDown()
        rig.advanceTo(2499)
        assertEquals(emptyList<String>(), rig.sent())
        rig.advanceTo(2500)
        assertEquals(listOf("2500 blank"), rig.sent())
        rig.advanceTo(2600)
        answer(RemoteProtocol.COMMAND_BLANK)
        assertEquals(listOf("2500 blank", "2600 idle"), rig.sent())
        assertEquals(1, rig.commandsByHand)
    }

    @Test
    @Covers(395)
    fun faceUpBeforeTheBlankIsAnsweredSendsNoIdle() {
        rig.connect(PLAYING)
        rig.advanceTo(2000)
        rig.faceDown()
        rig.advanceTo(2600)
        rig.faceUp()
        answer(RemoteProtocol.COMMAND_BLANK)
        rig.advanceTo(10000)
        assertEquals(listOf("2500 blank"), rig.sent())
    }

    @Test
    @Covers(395)
    fun phonePickedUpWithinHalfASecondSendsNothing() {
        rig.connect(PLAYING)
        rig.advanceTo(2000)
        rig.faceDown()
        rig.advanceTo(2400)
        rig.faceUp()
        rig.advanceTo(10000)
        assertEquals(emptyList<String>(), rig.sent())
    }

    @Test
    fun faceDownIgnoresTouchesAndFaceUpPollsAtOnce() {
        rig.connect(PLAYING)
        rig.advanceTo(2000)
        rig.faceDown()
        assertFalse(rig.pad.touchEnabled)
        assertFalse(rig.control.isWatched())
        rig.play("tap top")
        rig.advanceTo(3000)
        rig.faceUp()
        assertTrue(rig.pad.touchEnabled)
        assertTrue(rig.control.isWatched())
        assertEquals(listOf("2000 covered", "3000 uncovered"), rig.coveredChanges)
        assertEquals(listOf("2500 blank"), rig.sent())
        assertEquals(listOf("0 status", "1000 status?wait=7", "3000 status?wait=7"), rig.pollLog())
    }

    @Test
    @Covers(397)
    fun sixtyMinutesWithoutACommandGoesIdle() {
        rig.connect(PLAYING)
        assertTrue(goesIdleAt(IDLE_TIMEOUT))
        assertEquals(listOf("$IDLE_TIMEOUT idle"), rig.idleChanges)
        assertFalse(rig.wifiLocksHeld)
        assertFalse(rig.control.isWatched())
        assertEquals(listOf("$IDLE_TIMEOUT idle"), rig.sent())
        assertEquals(0, rig.commandsByHand)
    }

    @Test
    @Covers(397)
    fun pauseWhenIdlePausesFirstThenSendsIdle() {
        rig.pauseWhenIdle = true
        rig.connect(PLAYING)
        assertTrue(goesIdleAt(IDLE_TIMEOUT))
        assertEquals(listOf("$IDLE_TIMEOUT pause"), rig.sent())
        rig.advanceTo(IDLE_TIMEOUT + 100)
        answer(RemoteProtocol.COMMAND_PAUSE)
        assertEquals(listOf("$IDLE_TIMEOUT pause", "${IDLE_TIMEOUT + 100} idle"), rig.sent())
        assertEquals(0, rig.commandsByHand)
    }

    @Test
    @Covers(397)
    fun idleIsSentOnlyOnceWhileNothingHappens() {
        rig.connect(PLAYING)
        rig.advanceTo(3 * IDLE_TIMEOUT)
        assertEquals(listOf("$IDLE_TIMEOUT idle"), rig.sent())
        assertEquals(listOf("$IDLE_TIMEOUT idle"), rig.idleChanges)
    }

    @Test
    @Covers(397)
    fun everyCommandRestartsTheIdleTime() {
        val halfHour = IDLE_TIMEOUT / 2
        val commands = mapOf<String, (RemoteRig) -> Unit>(
            "tap" to { it.play("tap top") },
            "swipe" to { it.control.onSwipe(GesturePad.Gesture.SWIPE_DOWN, 300f, 2000f) },
            "jump" to { it.control.onJump(300f, 2000f) },
            "pinch" to { it.control.onPinch(1.5f, 0f) },
            "hold" to { it.control.onGesture(GesturePad.Gesture.HOLD) },
            "two-finger tap" to { it.control.onGesture(GesturePad.Gesture.TWO_FINGER_TAP) },
            "two-finger hold" to { it.control.onGesture(GesturePad.Gesture.TWO_FINGER_HOLD) },
            "volume key" to { it.control.sendCommand(RemoteProtocol.COMMAND_VOLUME_UP) },
        )
        commands.forEach { (name, send) ->
            RemoteRig().run {
                connect(PLAYING)
                advanceTo(halfHour)
                send(this)
                val sentAt = client.requests.last().time
                advanceTo(IDLE_TIMEOUT)
                assertEquals(name, emptyList<String>(), idleChanges)
                advanceTo(sentAt + IDLE_TIMEOUT - 1)
                assertEquals(name, emptyList<String>(), idleChanges)
                advanceTo(sentAt + IDLE_TIMEOUT)
                assertEquals(name, listOf("${sentAt + IDLE_TIMEOUT} idle"), idleChanges)
            }
        }
    }

    @Test
    @Covers(397)
    fun aFingerDownALiftWithNoRepeatAndPollsDoNotRestartTheIdleTime() {
        rig.connect(PLAYING)
        rig.advanceTo(IDLE_TIMEOUT / 2)
        rig.control.onFingerDown()
        rig.control.onGesture(GesturePad.Gesture.TAP_RELEASE)
        rig.client.polls.last().answer(PLAYING.copy(version = 8))
        rig.advanceTo(IDLE_TIMEOUT / 2 + 1000)
        rig.client.polls.last().answer(PLAYING.copy(version = 9))
        assertEquals(listOf("${IDLE_TIMEOUT / 2} wake"), rig.commandLog())
        assertTrue(goesIdleAt(IDLE_TIMEOUT))
    }

    @Test
    @Covers(398)
    fun tenMinutesFaceDownGoesIdleSendingNothing() {
        rig.connect(PLAYING)
        rig.faceDown()
        rig.advanceTo(500)
        answer(RemoteProtocol.COMMAND_BLANK)
        assertEquals(listOf("500 blank", "500 idle"), rig.sent())
        // the blank went out as a command, so the ten minutes count from it
        assertTrue(goesIdleAt(500 + FACE_DOWN_IDLE_TIMEOUT))
        assertEquals(listOf("500 blank", "500 idle"), rig.sent())
        // the hour's idle still comes, and sends idle once more
        rig.advanceTo(500 + IDLE_TIMEOUT)
        assertEquals(listOf("500 blank", "500 idle", "${500 + IDLE_TIMEOUT} idle"), rig.sent())
        assertEquals(listOf("${500 + FACE_DOWN_IDLE_TIMEOUT} idle"), rig.idleChanges)
    }

    @Test
    @Covers(398)
    fun faceUpWithinTenMinutesStaysAwake() {
        rig.connect(PLAYING)
        rig.faceDown()
        rig.advanceTo(500)
        answer(RemoteProtocol.COMMAND_BLANK)
        rig.advanceTo(FACE_DOWN_IDLE_TIMEOUT - 1000)
        rig.faceUp()
        rig.advanceTo(2 * FACE_DOWN_IDLE_TIMEOUT)
        assertEquals(emptyList<String>(), rig.idleChanges)
        assertTrue(goesIdleAt(FACE_DOWN_IDLE_TIMEOUT - 1000 + IDLE_TIMEOUT))
    }

    @Test
    fun turningFaceDownWhileIdleWakesTheRemoteAndPolls() {
        rig.connect(PLAYING)
        rig.advanceTo(IDLE_TIMEOUT + 1000)
        val polls = rig.client.polls.size
        rig.faceDown()
        assertEquals(listOf("$IDLE_TIMEOUT idle", "${IDLE_TIMEOUT + 1000} awake"), rig.idleChanges)
        assertEquals(polls + 1, rig.client.polls.size)
    }

    @Test
    fun wifiLocksAreHeldOnlyInFrontAwakeAndFaceUp() {
        assertEquals(emptyList<String>(), rig.wifiLockChanges)
        rig.connect(PLAYING)
        rig.advanceTo(1000)
        rig.faceDown()
        rig.advanceTo(1200)
        rig.faceUp()
        rig.advanceTo(1200 + IDLE_TIMEOUT)
        rig.control.leave()
        rig.advanceTo(2000 + IDLE_TIMEOUT)
        rig.control.start()
        rig.advanceTo(3000 + IDLE_TIMEOUT)
        rig.control.leave()
        assertEquals(
            listOf(
                "0 held", "1000 released", "1200 held", "${1200 + IDLE_TIMEOUT} released",
                "${2000 + IDLE_TIMEOUT} held", "${3000 + IDLE_TIMEOUT} released",
            ),
            rig.wifiLockChanges,
        )
    }

    @Test
    @Covers(400)
    fun sensorsAndIdleTimersRunOnlyInFront() {
        assertFalse(rig.sensors.running)
        rig.connect(PLAYING)
        assertTrue(rig.sensors.running)
        rig.advanceTo(1000)
        rig.control.leave()
        assertFalse(rig.sensors.running)
        rig.advanceTo(3 * IDLE_TIMEOUT)
        assertEquals(emptyList<String>(), rig.idleChanges)
    }

    @Test
    fun leavingFaceDownUncoversWithoutPollingAgain() {
        rig.connect(PLAYING)
        rig.advanceTo(1000)
        rig.faceDown()
        rig.advanceTo(1200)
        val polls = rig.client.polls.size
        rig.control.leave()
        rig.advanceTo(3 * IDLE_TIMEOUT)
        assertEquals(polls, rig.client.polls.size)
        assertEquals(listOf("1000 covered", "1200 uncovered"), rig.coveredChanges)
        assertTrue(rig.pad.touchEnabled)
        assertEquals(listOf("1200 disconnect"), rig.sent())
        assertEquals(emptyList<String>(), rig.idleChanges)
    }

    @Test
    fun comingBackAfterIdleWakesTheRemote() {
        rig.connect(PLAYING)
        rig.advanceTo(IDLE_TIMEOUT + 1000)
        rig.control.leave()
        rig.advanceTo(IDLE_TIMEOUT + 2000)
        rig.control.start()
        assertEquals(listOf("$IDLE_TIMEOUT idle", "${IDLE_TIMEOUT + 2000} awake"), rig.idleChanges)
        assertTrue(rig.wifiLocksHeld)
        assertTrue(goesIdleAt(2 * IDLE_TIMEOUT + 2000))
    }
}
