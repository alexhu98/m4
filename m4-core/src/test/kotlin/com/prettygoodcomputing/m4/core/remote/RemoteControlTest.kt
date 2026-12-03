package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.FILE_LIST
import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.PLAYING
import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.REPEATING
import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.REPEATING_FAST
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recorded touches through GesturePad and RemoteControl: the commands and ticks that come out. */
class RemoteControlTest {

    private val rig = RemoteRig()

    private fun played(name: String, status: RemoteStatus = PLAYING) = rig.run {
        connect(status)
        play(name)
        sent()
    }

    private fun playedOnNewRig(name: String, status: RemoteStatus = PLAYING) = RemoteRig().run {
        connect(status)
        play(name)
        sent()
    }

    private fun answer(name: String, status: RemoteStatus) =
        rig.client.commands.single { it.command?.name == name && !it.answered }.answer(status)

    private fun recorded(name: String, event: String) = RecordedTouches.case(name).outputs.single { it.event == event }

    @Test
    @Covers(360)
    fun topTapSendsTapAfter80ms() {
        assertEquals(listOf("80 tap"), played("tap top"))
        assertEquals(emptyList<Long>(), rig.ticks)
    }

    @Test
    @Covers(360)
    fun topTapWaits200msWithNoPlayerOpen() {
        assertEquals(listOf("200 tap"), played("slow tap waits 200 ms", FILE_LIST))
    }

    @Test
    @Covers(360)
    fun playerOpeningShortensTheTapAgain() {
        rig.connect(FILE_LIST)
        rig.advanceTo(1000)
        rig.client.polls.last().answer(PLAYING)
        rig.play("slow tap waits 200 ms")
        assertEquals(listOf("1080 tap"), rig.sent())
    }

    @Test
    @Covers(361)
    fun bottomTapSendsBackTap() {
        assertEquals(listOf("80 back_tap"), played("tap bottom"))
        assertEquals(listOf("80 back_tap"), playedOnNewRig("tap just below the divider"))
    }

    @Test
    @Covers(362)
    fun cornerTapSendsCornerTapWithATick() {
        assertEquals(listOf("80 corner_tap"), played("corner tap"))
        assertEquals(listOf(80L), rig.ticks)
    }

    @Test
    @Covers(362)
    fun cornerHoldSendsNothingMore() {
        assertEquals(listOf("80 corner_tap"), played("corner hold does nothing more"))
        assertEquals(listOf(80L), rig.ticks)
    }

    @Test
    @Covers(363)
    fun tapLiftSendsTapReleaseOnlyWhileRepeating() {
        assertEquals(listOf("80 tap", "150 tap_release"), played("tap top", REPEATING))
        assertEquals(listOf("80 tap"), playedOnNewRig("tap top"))
    }

    @Test
    @Covers(363)
    fun tapReleaseFollowsTheTapsOwnReply() {
        rig.connect(PLAYING)
        rig.play("tap top", at = mapOf(100L to { answer(RemoteProtocol.COMMAND_TAP, REPEATING) }))
        assertEquals(listOf("80 tap", "150 tap_release"), rig.sent())
    }

    @Test
    @Covers(364)
    fun holdSendsHoldPauseAfterItsTap() {
        assertEquals(listOf("80 tap", "1000 hold_pause"), played("hold top").take(2))
        assertEquals(listOf("80 back_tap", "1000 hold_pause"), playedOnNewRig("hold bottom").take(2))
    }

    @Test
    @Covers(364, 365)
    fun holdWhoseTapPlayedFromTheFileListSendsNothingMore() {
        assertEquals(listOf("200 tap"), played("hold top", FILE_LIST))
    }

    @Test
    @Covers(365)
    fun holdLiftSendsPlayOnceThePlayerHasAnswered() {
        rig.connect(PLAYING)
        rig.play("hold top")
        assertEquals(listOf("80 tap", "1000 hold_pause"), rig.sent())
        rig.advanceTo(1600)
        answer(RemoteProtocol.COMMAND_HOLD_PAUSE, PLAYING.copy(playing = false))
        assertEquals(listOf("80 tap", "1000 hold_pause", "1600 play"), rig.sent())
    }

    @Test
    @Covers(365)
    fun holdAnsweredBeforeTheLiftPlaysOnTheLift() {
        rig.connect(PLAYING)
        rig.play("hold top", at = mapOf(1100L to { answer(RemoteProtocol.COMMAND_HOLD_PAUSE, PLAYING.copy(playing = false)) }))
        assertEquals(listOf("80 tap", "1000 hold_pause", "1200 play"), rig.sent())
    }

    @Test
    @Covers(365)
    fun holdLiftSendsNothingIfThePlayerClosedMeanwhile() {
        rig.connect(PLAYING)
        rig.play("hold top")
        answer(RemoteProtocol.COMMAND_HOLD_PAUSE, FILE_LIST)
        assertEquals(listOf("80 tap", "1000 hold_pause"), rig.sent())
    }

    @Test
    @Covers(366)
    fun restingFingerBlanksWithoutATickAndPlaysOnTheLift() {
        rig.connect(PLAYING)
        rig.play("resting finger")
        assertEquals(listOf("80 tap", "1000 hold_pause", "5000 blank"), rig.sent())
        assertEquals(emptyList<Long>(), rig.ticks)
        rig.client.commands.filter { !it.answered }.forEach { it.answer(FILE_LIST) }
        assertEquals("6500 play", rig.commandLog().last())
    }

    @Test
    @Covers(366)
    fun restWithoutAHoldPauseJustBlanks() {
        assertEquals(listOf("200 tap", "5000 blank"), played("resting finger", FILE_LIST))
        assertEquals(emptyList<Long>(), rig.ticks)
    }

    @Test
    @Covers(367)
    fun swipeDownSendsNextAndUpSendsPrevious() {
        val down = recorded("swipe down", "swipe")
        assertEquals(listOf("100 " + RemoteCommand.Next(false, down.distance!!, down.velocity!!).asLog()), played("swipe down"))
        val up = recorded("swipe up", "swipe")
        assertEquals(listOf("100 " + RemoteCommand.Previous(false, up.distance!!, up.velocity!!).asLog()), playedOnNewRig("swipe up"))
    }

    @Test
    @Covers(367)
    fun shortSwipeSendsNothing() {
        assertEquals(emptyList<String>(), played("swipe of 47 dp is too short"))
    }

    @Test
    @Covers(368)
    fun swipeDriftingLeftMarksFinished() {
        val down = recorded("swipe down drifting 80 dp left", "swipe")
        assertEquals(listOf("100 " + RemoteCommand.Next(true, down.distance!!, down.velocity!!).asLog()), played("swipe down drifting 80 dp left"))
        assertTrue(rig.commandLog().last().contains("finished=1"))
        val up = recorded("swipe up drifting 80 dp left", "swipe")
        assertEquals(listOf("100 " + RemoteCommand.Previous(true, up.distance!!, up.velocity!!).asLog()), playedOnNewRig("swipe up drifting 80 dp left"))
    }

    @Test
    @Covers(369)
    fun sidewaysSwipeSendsJump() {
        val right = recorded("swipe right", "jump")
        assertEquals(listOf("100 " + RemoteCommand.Jump(right.distance!!, right.velocity!!).asLog()), played("swipe right"))
        val left = recorded("swipe left", "jump")
        assertTrue(left.distance!! < 0f)
        assertEquals(listOf("100 " + RemoteCommand.Jump(left.distance!!, left.velocity!!).asLog()), playedOnNewRig("swipe left"))
    }

    @Test
    @Covers(371)
    fun twoFingerTapTicksFetchesAFreshStatusAndSendsWhatItCalls() {
        val expected = listOf(
            FILE_LIST to RemoteProtocol.COMMAND_SELECT_OPPOSITE,
            PLAYING to RemoteProtocol.COMMAND_REPEAT_START,
            REPEATING to RemoteProtocol.COMMAND_REPEAT_FAST_ON,
            REPEATING_FAST to RemoteProtocol.COMMAND_REPEAT_FAST_OFF,
        )
        expected.forEach { (status, command) ->
            val rig = RemoteRig()
            rig.connect(PLAYING)
            rig.play("two-finger tap")
            assertEquals(listOf(150L), rig.ticks)
            val fetch = rig.client.polls.single { it.time == 150L }
            assertEquals(null, fetch.waitVersion)
            assertEquals(emptyList<String>(), rig.sent())
            rig.advanceTo(500)
            fetch.answer(status)
            assertEquals(listOf("500 $command"), rig.sent())
        }
    }

    @Test
    @Covers(371)
    fun twoFingerTapThatCouldNotReachThePlayerIsTriedAgain() {
        rig.connect(PLAYING)
        rig.play("two-finger tap")
        rig.client.polls.single { it.time == 150L }.fail()
        rig.advanceTo(1000)
        rig.client.open.filter { it.isPoll }.forEach { it.answer(REPEATING) }
        val refetch = rig.client.open.single { it.isPoll && it.waitVersion == null }
        refetch.answer(REPEATING)
        assertEquals(listOf("1000 repeat_fast_on"), rig.sent())
    }

    @Test
    @Covers(371)
    fun twoFingerTapCommandFollowsTheStatus() {
        assertEquals(RemoteProtocol.COMMAND_SELECT_OPPOSITE, RemoteControl.getTwoFingerTapCommand(FILE_LIST).name)
        assertEquals(RemoteProtocol.COMMAND_SELECT_OPPOSITE, RemoteControl.getTwoFingerTapCommand(FILE_LIST.copy(repeat = true)).name)
        assertEquals(RemoteProtocol.COMMAND_REPEAT_START, RemoteControl.getTwoFingerTapCommand(PLAYING).name)
        assertEquals(RemoteProtocol.COMMAND_REPEAT_START, RemoteControl.getTwoFingerTapCommand(PLAYING.copy(repeatFast = true)).name)
        assertEquals(RemoteProtocol.COMMAND_REPEAT_FAST_ON, RemoteControl.getTwoFingerTapCommand(REPEATING).name)
        assertEquals(RemoteProtocol.COMMAND_REPEAT_FAST_OFF, RemoteControl.getTwoFingerTapCommand(REPEATING_FAST).name)
    }

    @Test
    @Covers(372)
    fun twoFingerHoldTicksThenStops() {
        assertEquals(listOf("650 stop"), played("two-finger hold"))
        assertEquals(listOf(650L), rig.ticks)
    }

    @Test
    @Covers(373)
    fun threeFingerHoldTicksThenLeaves() {
        assertEquals(emptyList<String>(), played("three-finger hold"))
        assertEquals(listOf(640L), rig.ticks)
        assertEquals(listOf(640L), rig.exits)
    }

    @Test
    @Covers(374)
    fun pinchSendsSpreadAndTurn() {
        listOf("pinch spreading to three times", "twist a quarter turn").forEach { name ->
            val pinch = recorded(name, "pinch")
            val rig = RemoteRig()
            rig.connect(PLAYING)
            rig.play(name)
            assertEquals(listOf("150 " + RemoteCommand.Pinch(pinch.scale!!, pinch.angle!!).asLog()), rig.sent())
        }
        assertEquals(emptyList<String>(), played("pinch from one point sends nothing"))
    }

    @Test
    @Covers(375)
    fun ticksOnlyOnCornerTapTwoFingerTapAndHoldAndThreeFingerHold() {
        val ticking = setOf("CORNER_TAP", "TWO_FINGER_TAP", "TWO_FINGER_HOLD", "THREE_FINGER_HOLD")
        RecordedTouches.recording.cases.forEach { case ->
            val rig = RemoteRig()
            rig.connect(PLAYING)
            rig.play(case.name)
            val expected = case.outputs.filter { it.event == "gesture" && it.gesture in ticking }.map { it.t }
            assertEquals(case.name, expected, rig.ticks)
        }
        GesturePad.Gesture.entries.forEach { assertEquals(it.name in ticking, RemoteControl.ticksOn(it)) }
    }

    @Test
    @Covers(375)
    fun androidNineAndOlderTicksLonger() {
        assertEquals(RemoteControl.OLD_PHONE_TICK_DURATION, RemoteControl.getTickDuration(27))
        assertEquals(RemoteControl.OLD_PHONE_TICK_DURATION, RemoteControl.getTickDuration(28))
        assertEquals(50L, RemoteControl.OLD_PHONE_TICK_DURATION)
    }

    @Test
    @Covers(375)
    fun androidTenAndNewerTicksShort() {
        assertEquals(RemoteControl.TICK_DURATION, RemoteControl.getTickDuration(29))
        assertEquals(RemoteControl.TICK_DURATION, RemoteControl.getTickDuration(30))
        assertEquals(30L, RemoteControl.TICK_DURATION)
    }

    @Test
    fun everyCommandByHandCounts() {
        rig.connect(PLAYING)
        rig.play("hold top")
        rig.play("two-finger tap")
        rig.control.sendCommand(RemoteProtocol.COMMAND_VOLUME_UP)
        assertEquals(4, rig.commandsByHand)
        rig.poller.sendIdle()
        rig.poller.wakeWifi()
        assertEquals(4, rig.commandsByHand)
    }

    @Test
    @Covers(380)
    fun failuresOutlastingTheFastRetriesStartDiscoveryForThreeMinutes() {
        rig.control.start()
        rig.runUntil(9999) { it.fail() }
        assertEquals(emptyList<Long>(), rig.discovery.starts)
        rig.runUntil(400000) { it.fail() }
        assertEquals(listOf(10000L), rig.discovery.starts)
        assertEquals(listOf(190000L), rig.discovery.stops)
    }

    @Test
    @Covers(380)
    fun discoveryAlreadyRunningIsLeftAlone() {
        rig.discovery.start()
        rig.control.start()
        rig.runUntil(400000) { it.fail() }
        assertEquals(listOf(0L), rig.discovery.starts)
        assertEquals(emptyList<Long>(), rig.discovery.stops)
    }

    @Test
    fun noAddressLooksForThePlayerUntilItIsFound() {
        rig.client.hasAddress = false
        rig.control.start()
        assertEquals(listOf(0L), rig.discovery.starts)
        rig.advanceTo(400000)
        assertTrue(rig.discovery.running)
        rig.client.hasAddress = true
        rig.control.onServerFound()
        assertEquals(listOf(400000L), rig.discovery.stops)
        assertEquals(listOf("400000 status"), rig.pollLog())
    }

    @Test
    fun startWithAnAddressLeavesDiscoveryAlone() {
        rig.connect(PLAYING)
        assertEquals(emptyList<Long>(), rig.discovery.starts)
    }

    @Test
    @Covers(380)
    fun playerFoundStopsDiscoveryAndPollsAtOnce() {
        rig.control.start()
        rig.runUntil(30000) { it.fail() }
        assertTrue(rig.discovery.running)
        val polls = rig.client.polls.size
        rig.control.onServerFound()
        assertFalse(rig.discovery.running)
        assertEquals(listOf(30000L), rig.client.polls.drop(polls).map { it.time })
        rig.runUntil(31000) { it.answer(PLAYING) }
        rig.discovery.start()
        rig.runUntil(400000) { it.answer(PLAYING) }
        assertTrue(rig.discovery.running)
    }

    private fun RemoteCommand.asLog() = name + params.entries.joinToString("&", "?").takeIf { params.isNotEmpty() }.orEmpty()
}
