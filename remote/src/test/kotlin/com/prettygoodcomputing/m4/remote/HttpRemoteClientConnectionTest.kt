package com.prettygoodcomputing.m4.remote

import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@Covers(387)
class HttpRemoteClientConnectionTest {

    private lateinit var mServer: ServerSocket
    private val mConnections = AtomicInteger()
    private lateinit var mClient: HttpRemoteClient

    @Before
    fun setUp() {
        mServer = ServerSocket(0)
        thread(isDaemon = true) {
            while (!mServer.isClosed) {
                val socket = try {
                    mServer.accept()
                }
                catch (ex: IOException) {
                    break
                }
                mConnections.incrementAndGet()
                thread(isDaemon = true) { serveKeepAlive(socket) }
            }
        }
        mClient = HttpRemoteClient({ "127.0.0.1:${mServer.localPort}" }, { "000000" }, { action -> action() })
    }

    @After
    fun tearDown() {
        mServer.close()
    }

    // like K4's NanoHTTPD: keeps the connection for the next request and closes it after SERVER_IDLE_TIMEOUT
    private fun serveKeepAlive(socket: Socket) {
        socket.use {
            it.soTimeout = SERVER_IDLE_TIMEOUT
            val reader = it.getInputStream().bufferedReader()
            val output = it.getOutputStream()
            try {
                while (true) {
                    val requestLine = reader.readLine() ?: return
                    if (requestLine.isEmpty()) continue
                    while (reader.readLine()?.isNotEmpty() == true) {
                    }
                    output.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: keep-alive\r\n\r\n".toByteArray())
                    output.flush()
                }
            }
            catch (ex: IOException) {
            }
        }
    }

    private fun sendNext(): RemoteClient.Result {
        val latch = CountDownLatch(1)
        var result: RemoteClient.Result? = null
        mClient.send(RemoteCommand.Next()) {
            result = it
            latch.countDown()
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        return result!!
    }

    @Test
    fun quickCommandsShareOneConnection() {
        assertEquals(200, sendNext().code)
        Thread.sleep(500)
        assertEquals(200, sendNext().code)
        assertEquals(1, mConnections.get())
    }

    @Test
    fun idleConnectionIsDroppedBeforeK4ClosesIt() {
        assertEquals(200, sendNext().code)
        Thread.sleep(HttpRemoteClient.KEEP_ALIVE_TIME + 500)
        assertEquals(200, sendNext().code)
        assertEquals(2, mConnections.get())
    }

    companion object {
        const val SERVER_IDLE_TIMEOUT = 5000
    }
}
