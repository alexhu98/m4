package com.prettygoodcomputing.m4.remote

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Looper
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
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
    private val types = mutableMapOf<NsdManager.DiscoveryListener, String>()
    private val stopped = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolves = mutableListOf<NsdManager.ResolveListener>()
    private val resolvedNames = mutableListOf<String>()
    private var stopThrows: (NsdManager.DiscoveryListener) -> Boolean = { false }
    private val found = mutableListOf<String>()

    private val discovery = NsdDiscovery(object : NsdDiscovery.Nsd {
        override fun discover(serviceType: String, listener: NsdManager.DiscoveryListener) {
            discoveries += listener
            types[listener] = serviceType
        }

        override fun stop(listener: NsdManager.DiscoveryListener) {
            if (stopThrows(listener)) throw IllegalArgumentException("listener not registered")
            stopped += listener
        }

        override fun resolve(serviceInfo: NsdServiceInfo, listener: NsdManager.ResolveListener) {
            resolves += listener
            resolvedNames += serviceInfo.serviceName
        }
    }) { found += it }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun service(
        name: String = "K4",
        host: String? = null,
        port: Int = RemoteProtocol.DEFAULT_PORT,
        type: String = RemoteProtocol.SERVICE_TYPE,
    ) = NsdServiceInfo().apply {
        serviceName = name
        serviceType = type
        host?.let { setHost(InetAddress.getByName(it)) }
        setPort(port)
    }

    private fun m4(name: String = "M4", host: String? = null) =
        service(name, host, M4RemoteService.PORT, M4RemoteService.SERVICE_TYPE)

    // the latest search started for that type
    private fun k4Search() = discoveries.last { types[it] == RemoteProtocol.SERVICE_TYPE }
    private fun m4Search() = discoveries.last { types[it] == M4RemoteService.SERVICE_TYPE }

    private fun foundAndResolved(host: String) {
        k4Search().onServiceFound(service())
        idle()
        resolves.last().onServiceResolved(service(host = host))
    }

    @Test
    fun startsOnceUntilStopped() {
        assertFalse(discovery.isRunning())
        discovery.start()
        discovery.start()
        assertTrue(discovery.isRunning())
        assertEquals(2, discoveries.size)
        discovery.stop()
        assertFalse(discovery.isSearching())
        assertEquals(discoveries, stopped)
        discovery.start()
        assertEquals(4, discoveries.size)
    }

    @Test
    fun searchesForK4AndM4Together() {
        discovery.start()
        assertEquals(listOf(RemoteProtocol.SERVICE_TYPE, M4RemoteService.SERVICE_TYPE), discoveries.map { types[it] })
        discovery.stop()
        assertEquals(discoveries.toSet(), stopped.toSet())
    }

    @Test
    fun anM4ServiceKeepsItsOwnPort() {
        discovery.start()
        m4Search().onServiceFound(m4())
        idle()
        resolves.last().onServiceResolved(m4(host = "192.0.2.15"))
        idle()
        assertEquals(listOf("192.0.2.15:8766"), found)
    }

    @Test
    fun theFirstResolvedOfEitherAppIsReported() {
        discovery.start()
        m4Search().onServiceFound(m4())
        k4Search().onServiceFound(service("K4"))
        idle()
        assertEquals(listOf("M4"), resolvedNames)
        resolves.last().onServiceResolved(m4(host = "192.0.2.15"))
        idle()
        assertEquals(listOf("192.0.2.15:8766"), found)
    }

    @Test
    fun eitherAppIsResolvedOnceTheOtherFails() {
        discovery.start()
        k4Search().onServiceFound(service("K4"))
        m4Search().onServiceFound(m4())
        idle()
        resolves.last().onResolveFailed(service("K4"), NsdManager.FAILURE_INTERNAL_ERROR)
        idle()
        assertEquals(listOf("K4", "M4"), resolvedNames)
        resolves.last().onServiceResolved(m4(host = "192.0.2.15"))
        idle()
        assertEquals(listOf("192.0.2.15:8766"), found)
    }

    @Test
    fun oneAppsFailedStartLeavesTheOtherSearching() {
        discovery.start()
        k4Search().onStartDiscoveryFailed(RemoteProtocol.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        idle()
        assertFalse(discovery.isRunning())
        assertTrue(discovery.isSearching())
        m4Search().onServiceFound(m4())
        idle()
        resolves.last().onServiceResolved(m4(host = "192.0.2.15"))
        idle()
        assertEquals(listOf("192.0.2.15:8766"), found)
    }

    @Test
    fun startAgainRestartsOnlyTheFailedSearch() {
        discovery.start()
        m4Search().onStartDiscoveryFailed(M4RemoteService.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        idle()
        assertFalse(discovery.isRunning())
        discovery.start()
        assertTrue(discovery.isRunning())
        assertEquals(listOf(RemoteProtocol.SERVICE_TYPE, M4RemoteService.SERVICE_TYPE, M4RemoteService.SERVICE_TYPE), discoveries.map { types[it] })
    }

    @Test
    fun stopStopsTheOtherSearchWhenOneThrows() {
        discovery.start()
        val m4 = m4Search()
        stopThrows = { it === k4Search() }
        discovery.stop()
        assertEquals(listOf(m4), stopped)
        assertFalse(discovery.isSearching())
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
        k4Search().onServiceFound(service("K4"))
        k4Search().onServiceFound(service("K4 (2)"))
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
        k4Search().onServiceFound(service("K4"))
        k4Search().onServiceFound(service("K4 (2)"))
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
        k4Search().onServiceFound(service())
        discovery.stop()
        idle()
        assertEquals(0, resolves.size)
    }

    @Test
    fun aFailedStartOfBothLetsDiscoveryStartAgain() {
        discovery.start()
        k4Search().onStartDiscoveryFailed(RemoteProtocol.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        m4Search().onStartDiscoveryFailed(M4RemoteService.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        assertTrue(discovery.isRunning())
        idle()
        assertFalse(discovery.isSearching())
        discovery.start()
        assertEquals(4, discoveries.size)
    }

    @Test
    fun aLateStartFailureDoesNotStopTheNextSearch() {
        discovery.start()
        val firstK4 = k4Search()
        val firstM4 = m4Search()
        discovery.stop()
        discovery.start()
        firstK4.onStartDiscoveryFailed(RemoteProtocol.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        firstM4.onStartDiscoveryFailed(M4RemoteService.SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        idle()
        assertTrue(discovery.isRunning())
        k4Search().onServiceFound(service())
        idle()
        assertEquals(listOf("K4"), resolvedNames)
    }

    @Test
    fun stoppingADiscoveryThatNeverStartedIsHarmless() {
        discovery.start()
        stopThrows = { true }
        discovery.stop()
        assertFalse(discovery.isSearching())
    }
}
