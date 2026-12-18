package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.RemoteServer.Companion.CONNECTED_TIMEOUT
import com.prettygoodcomputing.m4.core.remote.RemoteServer.Companion.SAMPLE_INTERVAL
import com.prettygoodcomputing.m4.core.remote.RemoteServer.Companion.WIFI_LOCK_IDLE_TIMEOUT
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * K4's held status, connected state and Wi-Fi locks, against a real server on localhost. The sampling, the 30 s and
 * the 5 min run on the test main thread's virtual clock; only the 8 s cap is real time.
 */
class RemoteServerWaitTest {

    private val rig = ServerRig().start()

    @After
    fun tearDown() {
        rig.close()
    }

    private fun holdFrom(version: Long): CompletableFuture<ServerRig.Reply> {
        val due = rig.main.now + SAMPLE_INTERVAL
        val held = rig.async { rig.get("${RemoteProtocol.PATH_STATUS}?${RemoteProtocol.PARAM_WAIT}=$version") }
        rig.main.awaitTrue { due in rig.main.pending() }
        return held
    }

    private fun assertStillHeld(held: CompletableFuture<ServerRig.Reply>) {
        Thread.sleep(200)
        assertFalse(held.isDone)
    }

    private fun CompletableFuture<ServerRig.Reply>.reply() = get(TestMainThread.WAIT, TimeUnit.MILLISECONDS)

    private fun setInFront(inFront: Boolean) = rig.main.run { rig.server.inFront = inFront }

    @Test
    @Covers(312)
    fun aHeldStatusAnswersWhenSomethingShownChanges() {
        rig.listener.status = RemoteStatus(active = true, title = "One", duration = 600000)
        val version = rig.status().status.version
        val held = holdFrom(version)
        rig.main.advanceTo(1000)
        assertStillHeld(held)
        rig.listener.status = rig.listener.status.copy(title = "Two")
        rig.main.advanceTo(2000)
        val status = held.reply().status
        assertEquals(version + 1, status.version)
        assertEquals("Two", status.title)
        // with nothing held the sampling stops
        rig.main.advanceTo(3000)
        assertEquals(emptyList<Long>(), rig.main.pending().filter { it <= 3000 + SAMPLE_INTERVAL })
    }

    @Test
    @Covers(312)
    fun aHeldStatusAnswersWhenThePositionJumpsFromWherePlayingTookIt() {
        rig.listener.status = RemoteStatus(active = true, position = 10000, duration = 600000, playing = true, speed = 2f)
        val version = rig.status().status.version
        val held = holdFrom(version)
        rig.listener.status = rig.listener.status.copy(position = 12000)
        rig.main.advanceTo(1000)
        assertStillHeld(held)
        rig.listener.status = rig.listener.status.copy(position = 15400)
        rig.main.advanceTo(2000)
        assertStillHeld(held)
        rig.listener.status = rig.listener.status.copy(position = 60000)
        rig.main.advanceTo(3000)
        assertEquals(version + 1, held.reply().status.version)
    }

    @Test
    @Covers(312)
    fun aPausedPositionThatMovesLittleIsNoChange() {
        rig.listener.status = RemoteStatus(active = true, position = 10000, duration = 600000)
        val version = rig.status().status.version
        val held = holdFrom(version)
        rig.listener.status = rig.listener.status.copy(position = 11500)
        rig.main.advanceTo(1000)
        assertStillHeld(held)
        rig.listener.status = rig.listener.status.copy(position = 13100)
        rig.main.advanceTo(2000)
        assertEquals(version + 1, held.reply().status.version)
    }

    @Test
    @Covers(312)
    fun aHeldStatusAnswersAfterEightSecondsWithNoChange() {
        val version = rig.status().status.version
        val start = System.nanoTime()
        val reply = holdFrom(version).get(20, TimeUnit.SECONDS)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        assertTrue("answered after $elapsed ms", elapsed in 7800L..14000L)
        assertEquals(version, reply.status.version)
    }

    @Test
    @Covers(312)
    fun aStaleOrUnreadableVersionAnswersAtOnce() {
        val version = rig.status().status.version
        for (wait in listOf("${version - 1}", "soon")) {
            val reply = rig.async { rig.get("${RemoteProtocol.PATH_STATUS}?${RemoteProtocol.PARAM_WAIT}=$wait") }.reply()
            assertEquals(version, reply.status.version)
        }
    }

    @Test
    @Covers(314)
    fun anyAcceptedRequestKeepsTheRemoteConnectedForThirtySeconds() {
        rig.status()
        assertTrue(rig.server.connected)
        rig.main.advanceTo(20000)
        rig.command(RemoteProtocol.COMMAND_PLAY)
        rig.main.advanceTo(20000 + CONNECTED_TIMEOUT - 1)
        assertTrue(rig.server.connected)
        rig.main.advanceTo(20000 + CONNECTED_TIMEOUT)
        assertFalse(rig.server.connected)
        assertEquals(listOf(true, false), rig.listener.connectionChanges.toList())
    }

    @Test
    @Covers(315)
    fun disconnectEndsTheConnectionAndWifiAtOnce() {
        setInFront(true)
        rig.command(RemoteProtocol.COMMAND_TAP)
        assertTrue(rig.server.connected)
        assertTrue(rig.wifi.held)
        rig.post(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_DISCONNECT)
        assertFalse(rig.server.connected)
        assertFalse(rig.wifi.held)
        rig.main.advanceTo(WIFI_LOCK_IDLE_TIMEOUT * 2)
        assertEquals(listOf(true, false), rig.listener.connectionChanges.toList())
        assertEquals(emptyList<Long>(), rig.main.pending())
    }

    @Test
    fun eachCommandKeepsWifiAwakeFiveMinutesOnlyInFront() {
        rig.command(RemoteProtocol.COMMAND_TAP)
        assertFalse(rig.wifi.held)
        setInFront(true)
        rig.status()
        assertFalse(rig.wifi.held)
        rig.command(RemoteProtocol.COMMAND_TAP)
        assertTrue(rig.wifi.held)
        rig.main.advanceTo(200000)
        rig.status()
        rig.command(RemoteProtocol.COMMAND_TAP_RELEASE)
        rig.main.advanceTo(200000 + WIFI_LOCK_IDLE_TIMEOUT - 1)
        assertTrue(rig.wifi.held)
        rig.main.advanceTo(200000 + WIFI_LOCK_IDLE_TIMEOUT)
        assertFalse(rig.wifi.held)
        assertEquals(listOf(0L), rig.wifi.acquired.toList())
    }

    @Test
    fun leavingTheFrontReleasesWifiAtOnce() {
        setInFront(true)
        rig.command(RemoteProtocol.COMMAND_TAP)
        assertTrue(rig.wifi.held)
        setInFront(false)
        assertFalse(rig.wifi.held)
        setInFront(true)
        assertFalse(rig.wifi.held)
        assertEquals(listOf(CONNECTED_TIMEOUT), rig.main.pending())
    }

    @Test
    @Covers(315)
    fun wakeKeepsWifiAwakeAndIdleLetsItRelax() {
        setInFront(true)
        assertEquals(200, rig.post(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_WAKE).code)
        assertTrue(rig.wifi.held)
        rig.main.advanceTo(60000)
        assertEquals(200, rig.post(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_IDLE).code)
        assertFalse(rig.wifi.held)
        assertTrue(rig.server.connected)
        rig.main.advanceTo(120000)
        rig.post(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_WAKE)
        rig.main.advanceTo(120000 + WIFI_LOCK_IDLE_TIMEOUT)
        assertFalse(rig.wifi.held)
        assertEquals(listOf(0L, 120000L), rig.wifi.acquired.toList())
        assertEquals(emptyList<String>(), rig.listener.commands.map { it.name })
    }

    @Test
    fun stoppingEndsHeldRequestsAndLetsEverythingGo() {
        setInFront(true)
        val version = rig.command(RemoteProtocol.COMMAND_TAP).status.version
        val held = holdFrom(version)
        rig.main.run { rig.server.stopServer() }
        runCatching { held.reply() }
        assertTrue(held.isDone)
        assertFalse(rig.server.connected)
        assertFalse(rig.wifi.held)
        assertEquals(listOf(true, false), rig.listener.connectionChanges.toList())
        assertEquals(emptyList<Long>(), rig.main.pending())
    }
}
