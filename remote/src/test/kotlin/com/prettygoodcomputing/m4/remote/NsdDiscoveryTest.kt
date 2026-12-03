package com.prettygoodcomputing.m4.remote

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Looper
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
class NsdDiscoveryTest {

    private val discoveries = mutableListOf<NsdManager.DiscoveryListener>()
    private val stopped = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolves = mutableListOf<NsdManager.ResolveListener>()
    private val resolvedNames = mutableListOf<String>()
    private var stopThrows = false
    private val found = mutableListOf<String>()

    private val discovery = NsdDiscovery(object : NsdDiscovery.Nsd {
        override fun discover(listener: NsdManager.DiscoveryListener) {
            discoveries += listener
        }

        override fun stop(listener: NsdManager.DiscoveryListener) {
            if (stopThrows) throw IllegalArgumentException("listener not registered")
            stopped += listener
        }

        override fun resolve(serviceInfo: NsdServiceInfo, listener: NsdManager.ResolveListener) {
            resolves += listener
            resolvedNames += serviceInfo.serviceName
        }
    }) { found += it }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun service(name: String = "K4", host: String? = null, port: Int = RemoteProtocol.DEFAULT_PORT) = NsdServiceInfo().apply {
        serviceName = name
        serviceType = RemoteProtocol.SERVICE_TYPE
        host?.let { setHost(InetAddress.getByName(it)) }
        setPort(port)
    }

    private fun foundAndResolved(host: String) {
        discoveries.last().onServiceFound(service())
        idle()
        resolves.last().onServiceResolved(service(host = host))
    }

    @Test
    fun startsOnceUntilStopped() {
        assertFalse(discovery.isRunning())
        discovery.start()
        discovery.start()
        assertTrue(discovery.isRunning())
        assertEquals(1, discoveries.size)
        discovery.stop()
        assertFalse(discovery.isRunning())
        assertEquals(discoveries, stopped)
        discovery.start()
        assertEquals(2, discoveries.size)
    }

    @Test
    fun aResolvedServiceIsReportedOnTheMainThread() {
        discovery.start()
        foundAndResolved("192.0.2.13")
        assertEquals(emptyList<String>(), found)
        idle()
        assertEquals(listOf("192.0.2.13:8765"), found)
    }

    @Test
    fun anIpv6AddressGoesInBrackets() {
        discovery.start()
        foundAndResolved("2001:db8::13")
        idle()
        assertEquals(listOf("[${InetAddress.getByName("2001:db8::13").hostAddress}]:8765"), found)
    }

    @Test
    fun onlyOneServiceIsResolvedAtATime() {
        discovery.start()
        discoveries.last().onServiceFound(service("K4"))
        discoveries.last().onServiceFound(service("K4 (2)"))
        idle()
        assertEquals(1, resolves.size)
        resolves.last().onResolveFailed(service("K4"), NsdManager.FAILURE_ALREADY_ACTIVE)
        idle()
        assertEquals(listOf("K4", "K4 (2)"), resolvedNames)
        resolves.last().onServiceResolved(service(host = "192.0.2.14"))
        idle()
        assertEquals(listOf("192.0.2.14:8765"), found)
    }

    @Test
    fun aServiceResolvedWithoutAUsableAddressIsSkipped() {
        discovery.start()
        discoveries.last().onServiceFound(service("K4"))
        discoveries.last().onServiceFound(service("K4 (2)"))
        idle()
        resolves.last().onServiceResolved(service("K4"))
        idle()
        assertEquals(emptyList<String>(), found)
        assertEquals(listOf("K4", "K4 (2)"), resolvedNames)
        assertTrue(discovery.isRunning())
    }

    @Test
    fun noHostOrAZonedAddressIsNoAddress() {
        assertNull(NsdDiscovery.formatAddress(null, RemoteProtocol.DEFAULT_PORT))
        assertNull(NsdDiscovery.formatAddress(InetAddress.getByName("fe80::13%1"), RemoteProtocol.DEFAULT_PORT))
    }

    @Test
    fun nothingIsReportedAfterStop() {
        discovery.start()
        foundAndResolved("192.0.2.13")
        discovery.stop()
        idle()
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun aServiceFoundAfterStopIsNotResolved() {
        discovery.start()
        discoveries.last().onServiceFound(service())
        discovery.stop()
        idle()
        assertEquals(0, resolves.size)
    }

    @Test
    fun aFailedStartLetsDiscoveryStartAgain() {
        discovery.start()
        discoveries.last().onStartDiscoveryFailed(RemoteProtocol.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        assertTrue(discovery.isRunning())
        idle()
        assertFalse(discovery.isRunning())
        discovery.start()
        assertEquals(2, discoveries.size)
    }

    @Test
    fun aLateStartFailureDoesNotStopTheNextSearch() {
        discovery.start()
        val first = discoveries.last()
        discovery.stop()
        discovery.start()
        first.onStartDiscoveryFailed(RemoteProtocol.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        idle()
        assertTrue(discovery.isRunning())
    }

    @Test
    fun stoppingADiscoveryThatNeverStartedIsHarmless() {
        discovery.start()
        stopThrows = true
        discovery.stop()
        assertFalse(discovery.isRunning())
    }
}
