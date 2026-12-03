package com.prettygoodcomputing.m4.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusPollerTest {

    @Test
    fun waitsOnlyWhenConnectedAndWatched() {
        assertTrue(StatusPoller.shouldWait(connected = true, watched = true))
        assertFalse(StatusPoller.shouldWait(connected = true, watched = false))
        assertFalse(StatusPoller.shouldWait(connected = false, watched = true))
    }

    @Test
    fun disconnectedForAWhileRetriesEveryTwoSeconds() {
        assertEquals(StatusPoller.RETRY_INTERVAL, StatusPoller.getPollDelay(false, true, 50L, 15000L))
        assertEquals(StatusPoller.RETRY_INTERVAL, StatusPoller.getPollDelay(false, false, 50L, 15000L))
    }

    @Test
    fun outOfReachForAMinuteRetriesSlowly() {
        assertEquals(StatusPoller.RETRY_INTERVAL, StatusPoller.getPollDelay(false, true, 50L, 59999L))
        assertEquals(StatusPoller.SLOW_RETRY_INTERVAL, StatusPoller.getPollDelay(false, true, 50L, 60000L))
        assertEquals(StatusPoller.SLOW_RETRY_INTERVAL, StatusPoller.getPollDelay(false, false, 50L, 600000L))
    }

    @Test
    fun unwatchedPollsSlowly() {
        assertEquals(StatusPoller.SLOW_POLL_INTERVAL, StatusPoller.getPollDelay(true, false, 50L, Long.MAX_VALUE))
    }

    @Test
    fun watchedPollsNoSoonerThanASecondAfterTheLast() {
        assertEquals(700L, StatusPoller.getPollDelay(true, true, 300L, Long.MAX_VALUE))
    }

    @Test
    fun watchedPollGoesOutRightAwayAfterAHeldPoll() {
        assertEquals(0L, StatusPoller.getPollDelay(true, true, 7000L, Long.MAX_VALUE))
    }

    @Test
    fun freshlyLostConnectionRetriesQuickly() {
        assertEquals(StatusPoller.FAST_RETRY_INTERVAL, StatusPoller.getPollDelay(false, true, 50L, 0L))
        assertEquals(StatusPoller.FAST_RETRY_INTERVAL, StatusPoller.getPollDelay(false, false, 50L, 9999L))
        assertEquals(StatusPoller.RETRY_INTERVAL, StatusPoller.getPollDelay(false, true, 50L, 10000L))
    }

    @Test
    fun discoveryWaitsForThreeFailuresOutlastingTheFastRetries() {
        assertFalse(StatusPoller.shouldRunDiscovery(5, 9000L))
        assertFalse(StatusPoller.shouldRunDiscovery(2, 30000L))
        assertTrue(StatusPoller.shouldRunDiscovery(3, 10000L))
    }

    @Test
    fun discoveryGivesUpAfterThreeMinutes() {
        assertTrue(StatusPoller.shouldRunDiscovery(30, 179999L))
        assertFalse(StatusPoller.shouldRunDiscovery(30, 180000L))
    }

    @Test
    fun fingerDownWakesWifiOnlyAMinuteAfterK4LastHeardFromUs() {
        assertFalse(StatusPoller.shouldWakeWifi(true, 59999L))
        assertTrue(StatusPoller.shouldWakeWifi(true, 60000L))
        assertFalse(StatusPoller.shouldWakeWifi(false, 600000L))
    }

    @Test
    fun pendingCommandIsResentOnlyWithinThreeSeconds() {
        assertTrue(StatusPoller.isPendingFresh(3000L))
        assertFalse(StatusPoller.isPendingFresh(3001L))
    }
}
