package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.M4RemoteService.Interface
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Test

/** The address Settings shows, K4's RemoteControlServer.getAddress with M4's port, on documentation-style private addresses. */
class ServerAddressTest {
    private fun ip(address: String): InetAddress = InetAddress.getByAddress(address.split('.').map { it.toInt().toByte() }.toByteArray())

    private fun ipv6(): InetAddress = InetAddress.getByAddress(ByteArray(16).also { it[0] = 0xfd.toByte(); it[15] = 1 })

    private fun up(name: String, vararg addresses: InetAddress) = Interface(name, up = true, loopback = false, addresses.toList())

    @Test
    fun wiFiComesBeforeMobileDataWithM4sPort() {
        val address = M4RemoteService.address(listOf(up("rmnet_data0", ip("10.1.2.3")), up("wlan0", ip("192.168.0.20"))))

        assertEquals("192.168.0.20:8766", address)
    }

    @Test
    fun withNoWiFiAnotherSiteLocalAddressIsShown() {
        assertEquals("10.1.2.3:8766", M4RemoteService.address(listOf(up("eth0", ip("10.1.2.3")))))
    }

    @Test
    fun loopbackDownPublicAndIpv6AddressesAreSkipped() {
        val address = M4RemoteService.address(
            listOf(
                Interface("lo", up = true, loopback = true, listOf(ip("127.0.0.1"))),
                Interface("wlan0", up = false, loopback = false, listOf(ip("192.168.0.20"))),
                up("wlan1", ipv6(), ip("203.0.113.5"), ip("172.16.0.9")),
            ),
        )

        assertEquals("172.16.0.9:8766", address)
    }

    @Test
    fun noSiteLocalAddressGivesNothing() {
        assertEquals("", M4RemoteService.address(listOf(up("rmnet_data0", ip("203.0.113.5")))))
        assertEquals("", M4RemoteService.address(emptyList()))
    }
}
