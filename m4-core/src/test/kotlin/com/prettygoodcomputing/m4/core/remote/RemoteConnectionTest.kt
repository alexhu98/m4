package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.RemoteRig.Companion.PLAYING
import com.prettygoodcomputing.m4.core.remote.StatusPoller.Companion.HTTP_UNAUTHORIZED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the menu's Find K4 again and the connection dialog's Save do to the poller and discovery. */
class RemoteConnectionTest {

    private val rig = RemoteRig()

    @Test
    fun findAgainDropsTheConnectionAndSearchesUntilFound() {
        rig.connect(PLAYING)
        assertTrue(rig.poller.connected)
        rig.advanceTo(1000)
        val held = rig.client.polls.last()
        rig.client.hasAddress = false
        rig.control.findAgain()
        assertFalse(rig.poller.connected)
        held.answer(PLAYING)
        assertFalse(rig.poller.connected)
        assertEquals(listOf(1000L), rig.discovery.starts)
        rig.advanceTo(400000)
        assertTrue(rig.discovery.running)
        rig.client.hasAddress = true
        rig.control.onServerFound()
        assertEquals(listOf(400000L), rig.discovery.stops)
    }

    @Test
    fun savingClearsTheWrongCodeAndPollsAtOnce() {
        rig.control.start()
        rig.runUntil(20000) { it.answer(RemoteClient.Result(HTTP_UNAUTHORIZED, null)) }
        assertTrue(rig.poller.unauthorized)
        val polls = rig.client.polls.size
        rig.control.onConnectionSaved()
        assertFalse(rig.poller.unauthorized)
        assertEquals(listOf(20000L), rig.client.polls.drop(polls).map { it.time })
        assertEquals(emptyList<Long>(), rig.discovery.starts)
    }

    @Test
    fun savingDropsTheOldConnectionUntilTheNewAddressAnswers() {
        rig.connect(PLAYING)
        rig.advanceTo(1000)
        val held = rig.client.polls.last()
        rig.control.onConnectionSaved()
        assertFalse(rig.poller.connected)
        held.answer(PLAYING)
        assertFalse(rig.poller.connected)
        val poll = rig.client.polls.last()
        assertEquals(null, poll.waitVersion)
        poll.answer(PLAYING)
        assertTrue(rig.poller.connected)
    }

    @Test
    fun savingABlankAddressWhileConnectedDropsTheConnection() {
        rig.connect(PLAYING)
        rig.advanceTo(1000)
        val held = rig.client.polls.last()
        rig.client.hasAddress = false
        rig.control.onConnectionSaved()
        held.answer(PLAYING)
        assertFalse(rig.poller.connected)
        assertEquals(listOf(1000L), rig.discovery.starts)
    }

    @Test
    fun findAgainSearchesOnlyInFront() {
        rig.control.start()
        rig.control.leave()
        rig.client.hasAddress = false
        rig.control.findAgain()
        assertEquals(emptyList<Long>(), rig.discovery.starts)
        assertFalse(rig.discovery.running)
    }

    @Test
    fun savingWithNoAddressSearchesOnlyInFront() {
        rig.control.start()
        rig.client.hasAddress = false
        rig.control.onConnectionSaved()
        assertEquals(listOf(0L), rig.discovery.starts)
        rig.control.leave()
        rig.control.onConnectionSaved()
        assertEquals(listOf(0L), rig.discovery.starts)
        assertFalse(rig.discovery.running)
    }
}
