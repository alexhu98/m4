package com.prettygoodcomputing.m4.player

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.streaming.StreamingSetting
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * PlayerService's server on Robolectric: off until Allow remote control is on, started and stopped as the switch
 * changes while the service runs, stopped with the service, and in front for the Wi-Fi locks as the screen was when the
 * switch started it. The server listens on a free port of 127.0.0.1, with a fake advertiser and fake Wi-Fi locks.
 */
@RunWith(RobolectricTestRunner::class)
class RemoteHostTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val preferences = context.getSharedPreferences(StreamingSetting.fileName(context), Context.MODE_PRIVATE)
    private val advertiser = FakeAdvertiser()
    private val locks = mutableListOf<Boolean>()
    private val host = RemoteHost(
        context,
        preferences,
        M4Application.preferences,
        NoPlayer(),
        M4Application.log,
        port = 0,
        hostname = "127.0.0.1",
        advertiser = advertiser,
        wifiLocks = { locks += it },
    )

    @After
    fun stopHost() = host.stop()

    private fun switch(on: Boolean) {
        M4Application.preferences.edit { putBoolean(RemoteServer.PREF_ENABLED, on) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun answers(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1000) }
        true
    } catch (e: IOException) {
        false
    }

    @Test
    fun offByDefaultNothingListens() {
        host.start()
        assertNull(host.server)
        assertEquals(emptyList<String>(), advertiser.calls)
    }

    @Test
    fun theSwitchStartsAndStopsTheServerWhileTheServiceRuns() {
        host.start()
        switch(true)
        val server = checkNotNull(host.server)
        val port = server.listeningPort
        assertTrue("listening on $port", server.isAlive && answers(port))
        assertEquals(listOf("register $port"), advertiser.calls)
        assertEquals(6, M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE)?.length)

        switch(false)
        assertNull(host.server)
        assertFalse("still listening on $port", server.isAlive || answers(port))
        assertEquals(listOf("register $port", "unregister"), advertiser.calls)
        assertEquals(false, locks.lastOrNull())

        switch(true)
        assertNotNull("started again", host.server?.takeIf { it.isAlive })
    }

    @Test
    fun onAtTheStartAndStoppedWithTheServiceWhichThenIgnoresTheSwitch() {
        switch(true)
        host.start()
        val server = checkNotNull(host.server)
        val port = server.listeningPort
        assertTrue(answers(port))

        host.stop()
        assertNull(host.server)
        assertFalse("still listening on $port", answers(port))
        assertEquals(listOf("register $port", "unregister"), advertiser.calls)

        switch(false)
        switch(true)
        assertNull("started by the switch after the service stopped", host.server)

        host.start()
        assertTrue("started again with the service", checkNotNull(host.server).isAlive)
    }

    @Test
    fun theScreenInFrontCarriesOverToAServerTheSwitchStarts() {
        host.inFront = true
        host.start()
        switch(true)
        assertTrue(checkNotNull(host.server).inFront)

        host.inFront = false
        assertFalse(checkNotNull(host.server).inFront)
        switch(false)
        switch(true)
        assertFalse(checkNotNull(host.server).inFront)
    }

    @Test
    fun theCodeIsKeptAcrossStarts() {
        switch(true)
        host.start()
        val code = M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE)
        switch(false)
        switch(true)
        assertEquals(code, M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))
    }

    private class FakeAdvertiser : RemoteServer.Advertiser {
        val calls = mutableListOf<String>()

        override fun register(port: Int) {
            calls += "register $port"
        }

        override fun unregister() {
            calls += "unregister"
        }
    }

    private class NoPlayer : RemoteServer.Listener {
        override fun onRemoteCommand(command: RemoteCommand) {}

        override fun remoteStatus() = RemoteStatus()

        override fun onRemoteConnectionChanged() {}
    }
}
