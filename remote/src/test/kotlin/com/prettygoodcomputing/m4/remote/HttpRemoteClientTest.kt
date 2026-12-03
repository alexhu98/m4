package com.prettygoodcomputing.m4.remote

import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HttpRemoteClientTest {

    @Test
    fun statusUrlWithoutWait() {
        assertEquals("http://192.0.2.13:8765/api/status",
            HttpRemoteClient.buildStatusUrl("192.0.2.13:8765", null).toString())
    }

    @Test
    fun statusUrlWithWait() {
        assertEquals("http://192.0.2.13:8765/api/status?wait=42",
            HttpRemoteClient.buildStatusUrl("192.0.2.13:8765", 42L).toString())
    }

    @Test
    fun plainCommandUrlMatchesTheOldRequests() {
        assertEquals("http://192.0.2.13:8765/api/cmd/tap_release",
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP_RELEASE)).toString())
    }

    @Test
    fun disconnectUrlIsTheServersDisconnectPath() {
        assertEquals("http://192.0.2.13:8765" + RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_DISCONNECT,
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Plain(RemoteProtocol.COMMAND_DISCONNECT)).toString())
    }

    @Test
    fun pinchUrlMatchesTheOldRequests() {
        assertEquals("http://192.0.2.13:8765/api/cmd/pinch?scale=150&angle=-12",
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Pinch(1.5f, -12.3f)).toString())
    }

    @Test
    fun jumpUrlMatchesTheOldRequests() {
        assertEquals("http://192.0.2.13:8765/api/cmd/jump?distance=-88&velocity=1234",
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Jump(-87.6f, 1234.4f)).toString())
    }

    @Test
    fun nextUrlMatchesTheOldRequestsUnlessMarkingFinished() {
        assertEquals("http://192.0.2.13:8765/api/cmd/next",
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Next()).toString())
        assertEquals("http://192.0.2.13:8765/api/cmd/next?finished=1",
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Next(markFinished = true)).toString())
        assertEquals("http://192.0.2.13:8765/api/cmd/next?finished=1&distance=180&velocity=1200",
            HttpRemoteClient.buildCommandUrl("192.0.2.13:8765", RemoteCommand.Next(true, 180f, 1200f)).toString())
    }

    @Test
    fun ipv6AddressFromDiscovery() {
        assertEquals("http://[fe80::1]:8765/api/status",
            HttpRemoteClient.buildStatusUrl("[fe80::1]:8765", null).toString())
    }

    @Test
    fun noAddressNoUrl() {
        assertNull(HttpRemoteClient.buildStatusUrl("", null))
        assertNull(HttpRemoteClient.buildCommandUrl("", RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP)))
    }
}
