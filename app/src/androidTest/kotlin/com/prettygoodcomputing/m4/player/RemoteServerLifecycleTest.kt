package com.prettygoodcomputing.m4.player

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.Covers
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Row 317 on a device: with Allow remote control on, M4's server answers on its port with the pairing code while M4
 * is open, and closing M4 stops the service and the server with it, even while something still binds the service, as
 * Android's media resumption does once M4 has played anything (P6-D34). The switch is put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class RemoteServerLifecycleTest {
    private val device = DeviceSupport()
    private var wasEnabled = false

    @Before
    fun setUp() {
        device.grantPermissions()
        wasEnabled = M4Application.preferences.getBoolean(RemoteServer.PREF_ENABLED, false)
        device.onMain { M4Application.preferences.edit { putBoolean(RemoteServer.PREF_ENABLED, true) } }
    }

    @After
    fun tearDown() {
        try {
            device.stopServiceAndDeleteClips()
        } finally {
            device.onMain { M4Application.preferences.edit { putBoolean(RemoteServer.PREF_ENABLED, wasEnabled) } }
        }
    }

    private fun status(code: String): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:${M4RemoteService.PORT}${RemoteProtocol.PATH_STATUS}").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty(RemoteProtocol.HEADER_CODE, code)
            val responseCode = connection.responseCode
            val body = (if (responseCode < 400) connection.inputStream else connection.errorStream).bufferedReader().use { it.readText() }
            responseCode to body
        } finally {
            connection.disconnect()
        }
    }

    // off the main thread, which the server reads the status on and Android keeps sockets off
    private fun poll(what: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + POLL_TIMEOUT_MS
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= end) throw AssertionError("timed out waiting for $what")
            SystemClock.sleep(100)
        }
    }

    private fun listening(): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", M4RemoteService.PORT), TIMEOUT_MS) }
        true
    } catch (e: IOException) {
        false
    }

    @Test
    @Covers(317)
    fun closingM4StopsTheServiceAndTheServer() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.waitFor("the service") { device.serviceRunning() }
            poll("the server listening") { listening() }
            val code = checkNotNull(M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))

            val (responseCode, body) = status(code)
            assertEquals(body, HttpURLConnection.HTTP_OK, responseCode)
            assertEquals("nothing open", false, RemoteStatus.fromJson(body).active)
            assertEquals(HttpURLConnection.HTTP_UNAUTHORIZED, status(wrongCode(code)).first)

            device.onMain { activity.exitFromDrawer() }
            device.waitFor("the service to stop") { !device.serviceRunning() }
            poll("the server to stop listening after the service stopped") { !listening() }
        }
    }

    private fun wrongCode(code: String) = if (code == "000000") "000001" else "000000"

    private companion object {
        const val TIMEOUT_MS = 5_000
        const val POLL_TIMEOUT_MS = 20_000L
    }
}
