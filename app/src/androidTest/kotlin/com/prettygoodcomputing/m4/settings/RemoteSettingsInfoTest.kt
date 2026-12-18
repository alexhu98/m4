package com.prettygoodcomputing.m4.settings

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.testing.Covers
import java.net.Inet4Address
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Row 306 on a device: Settings shows where M4 Remote reaches M4, the device's own Wi-Fi address (or, with no Wi-Fi,
 * another site-local one) with M4's port 8766, and the stored pairing code; with no such address, "Not connected to
 * Wi-Fi". The expected address is read from Android's networks, not the interfaces the screen reads.
 */
@RunWith(AndroidJUnit4::class)
class RemoteSettingsInfoTest {
    private val device = DeviceSupport()
    private val ui = UiDevice.getInstance(device.instrumentation)

    // each network's site-local IPv4 addresses, Wi-Fi's first
    @Suppress("DEPRECATION")
    private fun siteLocalAddresses(): Pair<List<String>, List<String>> {
        val connectivity = device.context.getSystemService(ConnectivityManager::class.java)
        val (wifi, other) = connectivity.allNetworks.partition {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        fun addresses(networks: List<android.net.Network>) = networks
            .flatMap { connectivity.getLinkProperties(it)?.linkAddresses.orEmpty() }
            .map { it.address }
            .filter { it is Inet4Address && it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
        return addresses(wifi) to addresses(other)
    }

    @Test
    @Covers(306)
    fun settingsShowsTheAddressWithM4sPortAndThePairingCode() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            val code = checkNotNull(M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))
            assertTrue(code, code.matches(Regex("[0-9]{6}")))

            val info = By.textContains("Pairing code")
            // below the screen's end on a small phone
            assertTrue("the settings shown", ui.wait(Until.hasObject(By.text("Allow remote control")), WAIT_MS) == true)
            val shown = ui.findObject(info) ?: ui.findObject(By.scrollable(true))?.scrollUntil(Direction.DOWN, Until.findObject(info))
            val text = checkNotNull(shown?.text) { "the address and pairing code shown" }
            val summary = Regex("""(?:^|, )([^\n,]+)\nPairing code ([0-9]+)$""").find(text)
            assertNotNull("the summary in \"$text\"", summary)
            val (address, shownCode) = summary!!.destructured
            assertEquals(code, shownCode)

            val (wifi, other) = siteLocalAddresses()
            when {
                wifi.isNotEmpty() -> assertTrue("$address is one of Wi-Fi's $wifi with :8766", address in wifi.map { "$it:8766" })
                other.isNotEmpty() -> assertTrue("$address is one of $other with :8766", address in other.map { "$it:8766" })
                else -> assertEquals("no site-local address", "Not connected to Wi-Fi", address)
            }
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
