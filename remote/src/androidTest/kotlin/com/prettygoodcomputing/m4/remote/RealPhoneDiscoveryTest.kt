package com.prettygoodcomputing.m4.remote

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rows 378 and 379, on the Remote's phone with K4 or M4 open on the player's phone on the same Wi-Fi, its pairing code
 * saved in M4 Remote: the Remote searches for both apps and keeps the first found, so only that app's code connects.
 * The M4 case needs M4 open with Allow remote control on and K4's off, so that M4 is the only app found.
 */
@RunWith(AndroidJUnit4::class)
class RealPhoneDiscoveryTest {

    @get:Rule
    val phone = RealPhone()

    private var scenario: ActivityScenario<RemoteActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
    }

    private fun launch() = ActivityScenario.launch(RemoteActivity::class.java).also {
        scenario = it
        it.waitForLandscape()
    }

    private fun <T> read(block: (RemoteActivity) -> T): T {
        var value: T? = null
        scenario!!.onActivity { value = block(it) }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun connectedToFoundAddress() {
        DeviceShell.waitFor("the player found", FIND_TIMEOUT) { phone.settings.address.let { it.isNotEmpty() && it != DeviceShell.UNREACHABLE_ADDRESS } }
        DeviceShell.waitFor("connected to the player", FIND_TIMEOUT) { read { it.model.control.poller.connected } }
        assertFalse("still searching", read { it.discovery.isSearching() })
    }

    @Test
    @Covers(378)
    fun foundK4ReplacesATypedAddress() {
        phone.settings.address = DeviceShell.UNREACHABLE_ADDRESS
        launch()
        assertFalse("searching with an address saved", read { it.discovery.isSearching() })
        connectedToFoundAddress()
    }

    @Test
    @Covers(379)
    fun searchesOnOpenWithNoAddress() {
        phone.settings.address = ""
        launch()
        assertTrue("not searching on open", read { it.discovery.isSearching() } || phone.settings.address.isNotEmpty())
        connectedToFoundAddress()
    }

    @Test
    fun findsM4OnItsOwnPort() {
        phone.settings.address = ""
        launch()
        connectedToFoundAddress()
        assertTrue("found ${phone.settings.address}, not M4; turn off K4's Allow remote control",
            phone.settings.address.endsWith(":${M4RemoteService.PORT}"))
    }

    @Test
    @Covers(379)
    fun stopsSearchingWhenTheRemoteLeaves() {
        phone.settings.address = ""
        val scenario = launch()
        assertTrue("not searching on open", read { it.discovery.isSearching() } || phone.settings.address.isNotEmpty())
        scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse("still searching after leaving", read { it.discovery.isSearching() })
        val address = phone.settings.address
        Thread.sleep(LATE_FIND_WAIT)
        assertEquals("found after leaving", address, phone.settings.address)
        if (address.isEmpty()) {
            scenario.moveToState(Lifecycle.State.RESUMED)
            connectedToFoundAddress()
            assertNotEquals("", phone.settings.address)
        }
    }

    companion object {
        // 10 s of failures before a typed address gives way to a search, then the search itself
        const val FIND_TIMEOUT = 60000L
        const val LATE_FIND_WAIT = 10000L
    }
}
