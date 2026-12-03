package com.prettygoodcomputing.m4.remote

import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.Covers
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** HttpRemoteClient against a MockWebServer standing in for K4. */
class HttpRemoteClientServerTest {

    private val server = MockWebServer()
    private val results = LinkedBlockingQueue<RemoteClient.Result>()
    private lateinit var client: HttpRemoteClient

    private val status = RemoteStatus(active = true, title = "a", duration = 60000L, playing = true, version = 4)

    @Before
    fun setUp() {
        server.start()
        client = HttpRemoteClient({ "127.0.0.1:${server.port}" }, { "123456" }, { action -> action() })
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun answer(code: Int = 200, body: String = status.toJson()) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun nextResult() = results.poll(20, TimeUnit.SECONDS) ?: error("no result")

    private fun getStatus(waitVersion: Long? = null): RemoteClient.Result {
        client.getStatus(waitVersion) { results.put(it) }
        return nextResult()
    }

    private fun send(command: RemoteCommand): RemoteClient.Result {
        client.send(command) { results.put(it) }
        return nextResult()
    }

    @Test
    fun everyRequestCarriesThePairingCode() {
        answer()
        answer()
        getStatus()
        send(RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP))
        repeat(2) {
            assertEquals("123456", server.takeRequest().headers[RemoteProtocol.HEADER_CODE])
        }
    }

    @Test
    fun wrongPairingCodeIsA401WithNoStatus() {
        answer(401, "Wrong pairing code")
        val result = getStatus()
        assertEquals(401, result.code)
        assertNull(result.status)
    }

    @Test
    fun statusIsRead() {
        answer()
        val result = getStatus(3L)
        assertEquals(200, result.code)
        assertEquals(status, result.status)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/status?wait=3", request.target)
    }

    @Test
    fun commandIsAnEmptyPost() {
        answer()
        val result = send(RemoteCommand.Jump(-20f, 300f))
        assertEquals(status, result.status)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/cmd/jump?distance=-20&velocity=300", request.target)
        assertEquals(0L, request.bodySize)
    }

    @Test
    fun emptyBodyOrAnErrorPageIsNoStatus() {
        answer(body = "")
        answer(body = "<html><body>Not Found</body></html>")
        answer(404, "Not Found")
        listOf(200, 200, 404).forEach { code ->
            val result = getStatus()
            assertEquals(code, result.code)
            assertNull(result.status)
        }
    }

    @Test
    @Covers(386)
    fun commandWhoseConnectionDropsIsNotRetried() {
        answer()
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        answer()
        assertEquals(200, send(RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP)).code)
        val result = send(RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP))
        assertEquals(0, result.code)
        assertTrue(result.sent)
        assertEquals(2, server.requestCount)
    }

    @Test
    @Covers(388)
    fun timeoutsAreTwoSecondsToConnectThreeToReadAndElevenForHeldPolls() {
        assertEquals(2000, client.client.connectTimeoutMillis)
        assertEquals(3000, client.client.readTimeoutMillis)
        assertEquals(2000, client.waitClient.connectTimeoutMillis)
        assertEquals(11000, client.waitClient.readTimeoutMillis)
        assertFalse(client.client.retryOnConnectionFailure)
        assertFalse(client.waitClient.retryOnConnectionFailure)
    }

    @Test
    @Covers(388)
    fun plainPollGivesUpAfterThreeSeconds() {
        server.enqueue(MockResponse.Builder().body(status.toJson()).headersDelay(4, TimeUnit.SECONDS).build())
        val start = System.nanoTime()
        val result = getStatus()
        val took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertEquals(0, result.code)
        assertTrue("took $took ms", took in 2900L..3900L)
    }

    @Test
    @Covers(388)
    fun heldPollWaitsLongerThanThreeSeconds() {
        server.enqueue(MockResponse.Builder().body(status.toJson()).headersDelay(4, TimeUnit.SECONDS).build())
        val result = getStatus(4L)
        assertEquals(200, result.code)
        assertEquals(status, result.status)
    }

    @Test
    fun canceledRequestNeverAnswers() {
        server.enqueue(MockResponse.Builder().body(status.toJson()).headersDelay(2, TimeUnit.SECONDS).build())
        val call = client.getStatus(4L) { results.put(it) }!!
        server.takeRequest()
        call.cancel()
        assertNull(results.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun requestCanceledAfterItsAnswerCameNeverAnswers() {
        val posted = LinkedBlockingQueue<() -> Unit>()
        val queued = HttpRemoteClient({ "127.0.0.1:${server.port}" }, { "123456" }, { action -> posted.put(action) })
        answer()
        val call = queued.getStatus(4L) { results.put(it) }!!
        val action = posted.poll(20, TimeUnit.SECONDS) ?: error("no answer")
        call.cancel()
        action()
        assertNull(results.poll())
    }

    @Test
    fun requestCanceledAfterItFailedNeverAnswers() {
        val port = ServerSocket(0).use { it.localPort }
        val posted = LinkedBlockingQueue<() -> Unit>()
        val refused = HttpRemoteClient({ "127.0.0.1:$port" }, { "123456" }, { action -> posted.put(action) })
        val call = refused.send(RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP)) { results.put(it) }!!
        val action = posted.poll(20, TimeUnit.SECONDS) ?: error("no answer")
        call.cancel()
        action()
        assertNull(results.poll())
    }

    @Test
    fun noAddressNoRequest() {
        val noAddress = HttpRemoteClient({ "" }, { "123456" }, { action -> action() })
        assertNull(noAddress.getStatus(null) { results.put(it) })
        assertNull(noAddress.send(RemoteCommand.Plain(RemoteProtocol.COMMAND_TAP)) { results.put(it) })
        assertEquals(0, server.requestCount)
    }
}
