package com.prettygoodcomputing.m4.remote

import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@Covers(386)
class HttpRemoteClientSentTest {

    private fun sendNext(address: String): RemoteClient.Result {
        val latch = CountDownLatch(1)
        var result: RemoteClient.Result? = null
        val client = HttpRemoteClient({ address }, { "000000" }, { action -> action() })
        client.send(RemoteCommand.Next()) {
            result = it
            latch.countDown()
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        return result!!
    }

    @Test
    fun refusedConnectionNeverSentTheCommand() {
        val port = ServerSocket(0).use { it.localPort }
        val result = sendNext("127.0.0.1:$port")
        assertEquals(0, result.code)
        assertNull(result.status)
        assertFalse(result.sent)
    }

    @Test
    fun connectionDroppedAfterTheRequestMayHaveSentTheCommand() {
        ServerSocket(0).use { server ->
            thread {
                server.accept().use { socket ->
                    socket.getInputStream().read(ByteArray(1024))
                }
            }
            val result = sendNext("127.0.0.1:${server.localPort}")
            assertEquals(0, result.code)
            assertTrue(result.sent)
        }
    }
}
