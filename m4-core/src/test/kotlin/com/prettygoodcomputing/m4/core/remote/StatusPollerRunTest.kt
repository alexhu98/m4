package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.PLAYING
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** StatusPoller on virtual time against a fake player. */
class StatusPollerRunTest {

    private val rig = RemoteRig()
    private val tap = RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP)
    private val next = RemoteCommand.Next()

    @Test
    @Covers(381)
    fun watchedPollWaitsForAChangeNoSoonerThanASecondAfterTheLast() {
        rig.control.start()
        rig.advanceTo(100)
        rig.client.polls[0].answer(PLAYING)
        rig.advanceTo(9000)
        rig.client.polls[1].answer(PLAYING.copy(version = 8))
        rig.advanceTo(9100)
        assertEquals(listOf("0 status", "1000 status?wait=7", "9000 status?wait=8"), rig.pollLog())
    }

    @Test
    @Covers(382)
    fun unwatchedPollsPlainlyEveryTwentySeconds() {
        rig.watched = false
        rig.control.start()
        rig.runUntil(45000) { it.answer(PLAYING) }
        assertEquals(listOf("0 status", "20000 status", "40000 status"), rig.pollLog())
    }

    @Test
    @Covers(381, 382)
    fun backToWaitingPollsOnceWatchedAgain() {
        rig.watched = false
        rig.control.start()
        rig.runUntil(25000) { it.answer(PLAYING) }
        rig.watched = true
        rig.poller.poll()
        rig.runUntil(26500) { it.answer(PLAYING) }
        assertEquals(listOf("0 status", "20000 status", "25000 status?wait=7", "26000 status?wait=7"), rig.pollLog())
    }

    @Test
    @Covers(383)
    fun lostConnectionRetriesFastThenEveryTwoSecondsThenEveryFifteen() {
        rig.control.start()
        rig.runUntil(100000) { it.fail() }
        val expected = (0L..10000L step 500L) + (12000L..60000L step 2000L) + listOf(75000L, 90000L)
        assertEquals(expected, rig.client.polls.map { it.time })
        assertFalse(rig.poller.connected)
    }

    @Test
    @Covers(383)
    fun goodStatusEndsTheRetries() {
        rig.control.start()
        rig.runUntil(20000) { it.fail() }
        rig.runUntil(23000) { it.answer(PLAYING) }
        rig.runUntil(26000) { it.fail() }
        assertEquals(
            listOf(20000L, 22000L, 23000L, 24000L, 24500L, 25000L, 25500L, 26000L),
            rig.client.polls.map { it.time }.filter { it >= 20000L },
        )
    }

    @Test
    @Covers(384)
    fun commandWhileDisconnectedRetriesQuicklyAgain() {
        rig.control.start()
        rig.runUntil(70000) { it.fail() }
        rig.poller.send(tap)
        rig.client.commands.single().fail()
        rig.runUntil(71200) { it.fail() }
        assertEquals(listOf(60000L, 70000L, 70500L, 71000L), rig.client.polls.map { it.time }.filter { it >= 60000L })
    }

    @Test
    @Covers(384)
    fun failedCommandPollsAtOnce() {
        rig.connect(PLAYING)
        rig.advanceTo(400)
        rig.poller.send(tap)
        rig.advanceTo(500)
        rig.client.commands.single().fail()
        assertEquals(listOf("0 status", "500 status"), rig.pollLog())
        assertTrue(rig.client.polls[1].waitVersion == null)
    }

    @Test
    @Covers(385)
    fun unsentCommandIsResentAfterTheNextGoodStatus() {
        rig.connect(PLAYING)
        var done = 0
        rig.advanceTo(400)
        rig.poller.send(tap) { done++ }
        rig.client.commands.single().fail(sent = false)
        assertEquals(0, done)
        rig.advanceTo(1400)
        rig.client.polls.last().answer(PLAYING)
        assertEquals(listOf("400 tap", "1400 tap"), rig.commandLog())
        rig.client.commands.last().answer(PLAYING)
        assertEquals(1, done)
    }

    @Test
    @Covers(385)
    fun unsentCommandOlderThanThreeSecondsIsDropped() {
        rig.connect(PLAYING)
        var done = 0
        rig.poller.send(tap) { done++ }
        rig.client.commands.single().fail(sent = false)
        rig.advanceTo(3001)
        rig.client.polls.last().answer(PLAYING)
        rig.advanceTo(10000)
        rig.client.polls.filter { !it.answered }.forEach { it.answer(PLAYING) }
        assertEquals(listOf("0 tap"), rig.commandLog())
        assertEquals(0, done)
    }

    @Test
    @Covers(385)
    fun onlyTheLatestUnsentCommandIsResent() {
        rig.connect(PLAYING)
        rig.poller.send(tap)
        rig.poller.send(next)
        rig.client.commands[0].fail(sent = false)
        rig.client.commands[1].fail(sent = false)
        rig.advanceTo(1000)
        rig.client.polls.last().answer(PLAYING)
        assertEquals(listOf("0 tap", "0 next", "1000 next"), rig.commandLog())
    }

    @Test
    @Covers(385)
    fun commandWithNoAddressYetGoesOutOnceThePlayerIsFound() {
        rig.client.hasAddress = false
        rig.control.start()
        rig.poller.send(tap)
        assertEquals(emptyList<String>(), rig.commandLog())
        rig.advanceTo(2000)
        rig.client.hasAddress = true
        rig.control.onServerFound()
        rig.client.polls.single().answer(PLAYING)
        assertEquals(listOf("2000 tap"), rig.commandLog())
    }

    @Test
    @Covers(386)
    fun commandThatMayHaveReachedThePlayerIsNeverResent() {
        rig.connect(PLAYING)
        var done = 0
        rig.poller.send(tap) { done++ }
        rig.client.commands.single().fail(sent = true)
        assertEquals(1, done)
        rig.runUntil(5000) { it.answer(PLAYING) }
        assertEquals(listOf("0 tap"), rig.commandLog())
    }

    @Test
    fun wrongPairingCodeRetriesEveryFifteenSecondsWithoutDiscovery() {
        rig.control.start()
        rig.runUntil(40000) { it.answer(RemoteClient.Result(401, null)) }
        assertEquals(listOf(0L, 15000L, 30000L), rig.client.polls.map { it.time })
        assertTrue(rig.poller.unauthorized)
        assertFalse(rig.poller.connected)
        assertEquals(emptyList<Long>(), rig.discovery.starts)
        rig.poller.reset()
        assertFalse(rig.poller.unauthorized)
    }

    @Test
    @Covers(390)
    fun fingerDownWakesThePlayerOnlyAMinuteAfterItLastAnswered() {
        rig.connect(PLAYING)
        rig.control.onFingerDown()
        rig.advanceTo(59999)
        rig.control.onFingerDown()
        rig.advanceTo(60000)
        rig.control.onFingerDown()
        rig.advanceTo(70000)
        rig.poller.send(tap)
        rig.client.commands.last().answer(PLAYING)
        rig.advanceTo(129999)
        rig.control.onFingerDown()
        rig.advanceTo(130000)
        rig.control.onFingerDown()
        assertEquals(listOf("0 wake", "60000 wake", "70000 tap", "130000 wake"), rig.commandLog())
    }

    @Test
    @Covers(390)
    fun fingerDownOnThePadWakesThePlayer() {
        rig.connect(PLAYING)
        rig.play("tap top")
        assertEquals(listOf("0 wake", "80 tap"), rig.commandLog())
    }

    @Test
    @Covers(390)
    fun wakeNeedsAConnectionAndFollowsIdleRightAway() {
        rig.control.onFingerDown()
        rig.connect(PLAYING)
        rig.control.onFingerDown()
        rig.advanceTo(1000)
        rig.poller.sendIdle()
        rig.control.onFingerDown()
        assertEquals(listOf("0 wake", "1000 idle", "1000 wake"), rig.commandLog())
    }

    @Test
    fun leavingStopsPollingAndSendsDisconnect() {
        rig.connect(PLAYING)
        rig.advanceTo(1000)
        rig.poller.send(tap)
        rig.client.commands.last().fail(sent = false)
        rig.advanceTo(1500)
        val openPoll = rig.client.polls.last()
        rig.control.leave()
        assertTrue(openPoll.canceled)
        rig.advanceTo(120000)
        rig.client.open.filter { it.isPoll }.forEach { it.answer(PLAYING) }
        assertEquals(listOf("0 status", "1000 status?wait=7", "1000 status"), rig.pollLog())
        assertEquals(listOf("1000 tap", "1500 disconnect"), rig.commandLog())
    }
}
