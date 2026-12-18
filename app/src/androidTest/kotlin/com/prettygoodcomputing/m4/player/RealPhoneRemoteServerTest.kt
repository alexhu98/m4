package com.prettygoodcomputing.m4.player

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.testing.Covers
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rows 310 and 316 on a phone, for the phase end: run with `-e realPhone true`, the phone on Wi-Fi and unlocked. With
 * Allow remote control on, M4 is found on the network as "M4 <model>" of type _m4remote._tcp on its port, by the
 * phone's own NsdManager; and a command keeps M4's Wi-Fi locks held while M4 is on screen, let go once it isn't. The
 * command sent is repeat_stop, which M4 answers and ignores (P6-D15), so nothing plays or seeks. The switch is put back
 * afterwards.
 */
@RunWith(AndroidJUnit4::class)
class RealPhoneRemoteServerTest {
    private val device = DeviceSupport()
    private val nsdManager = device.context.getSystemService(NsdManager::class.java)
    private var wasEnabled: Boolean? = null

    @Before
    fun setUp() {
        assumeTrue("a real-phone test, run with -e realPhone true", InstrumentationRegistry.getArguments().getString("realPhone") == "true")
        device.grantPermissions()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).wakeUp()
        wasEnabled = M4Application.preferences.getBoolean(RemoteServer.PREF_ENABLED, false)
        device.onMain { M4Application.preferences.edit { putBoolean(RemoteServer.PREF_ENABLED, true) } }
    }

    @After
    fun tearDown() {
        try {
            device.stopServiceAndDeleteClips()
        } finally {
            wasEnabled?.let { enabled -> device.onMain { M4Application.preferences.edit { putBoolean(RemoteServer.PREF_ENABLED, enabled) } } }
        }
    }

    @Test
    @Covers(310)
    fun m4IsFoundAsM4AndTheModelOfType_m4remoteOnItsPort() {
        ActivityScenario.launch(MainActivity::class.java).use {
            device.waitFor("the service") { device.serviceRunning() }
            val name = M4RemoteService.serviceName(Build.MODEL)
            val found = discover(name)
            assertEquals(name, found.serviceName)
            assertEquals(M4RemoteService.PORT, resolvedPort(found))
        }
    }

    @Test
    @Covers(316)
    fun aCommandHoldsTheWifiLocksOnlyWhileM4IsOnScreen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            device.waitFor("the service") { device.serviceRunning() }
            assertFalse("M4's locks held before any command", locksHeld())
            poll("the command answered") { command(RemoteProtocol.COMMAND_REPEAT_STOP) == HttpURLConnection.HTTP_OK }
            poll("the locks held with M4 in front") { locksHeld() }

            scenario.moveToState(Lifecycle.State.CREATED)
            poll("the locks let go behind another screen") { !locksHeld() }
            command(RemoteProtocol.COMMAND_REPEAT_STOP)
            SystemClock.sleep(SETTLE_MS)
            assertFalse("a command behind another screen held the locks", locksHeld())
        }
    }

    // off the main thread, which the server runs commands on and Android keeps sockets off
    private fun poll(what: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= end) throw AssertionError("timed out waiting for $what")
            SystemClock.sleep(200)
        }
    }

    private fun command(name: String): Int {
        val code = checkNotNull(M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))
        val url = URL("http://127.0.0.1:${M4RemoteService.PORT}${RemoteProtocol.PATH_COMMAND}$name")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty(RemoteProtocol.HEADER_CODE, code)
            connection.responseCode
        } catch (e: IOException) {
            -1
        } finally {
            connection.disconnect()
        }
    }

    private fun locksHeld(): Boolean = section(device.shell("dumpsys wifi"), "Locks held:").any { it.contains(WIFI_LOCK_TAG) }

    // the indented lines under every heading of that name in a dump: dumpsys wifi has two "Locks held:", the first
    // empty (P1-D44)
    private fun section(dump: String, heading: String): List<String> {
        val lines = dump.lines()
        return lines.indices.filter { lines[it].trimStart().startsWith(heading) }.flatMap { start ->
            lines.drop(start + 1).takeWhile { it.isNotBlank() && it.first().isWhitespace() }
        }
    }

    private fun discover(name: String): NsdServiceInfo {
        val found = CountDownLatch(1)
        var service: NsdServiceInfo? = null
        val names = CopyOnWriteArrayList<String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                names += serviceInfo.serviceName
                if (serviceInfo.serviceName == name) {
                    service = serviceInfo
                    found.countDown()
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = throw AssertionError("discovery failed: $errorCode")

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        nsdManager.discoverServices(M4RemoteService.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            assertTrue("$name not found as ${M4RemoteService.SERVICE_TYPE}, found $names", found.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
        } finally {
            nsdManager.stopServiceDiscovery(listener)
        }
        return checkNotNull(service)
    }

    @Suppress("DEPRECATION")
    private fun resolvedPort(service: NsdServiceInfo): Int {
        val resolved = CountDownLatch(1)
        var port = -1
        nsdManager.resolveService(
            service,
            object : NsdManager.ResolveListener {
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    port = serviceInfo.port
                    resolved.countDown()
                }

                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolved.countDown()
                }
            },
        )
        assertTrue("not resolved", resolved.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
        return port
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val SETTLE_MS = 2_000L
    }
}
