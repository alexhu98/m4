package com.prettygoodcomputing.m4.core.streaming

import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * A streaming server on localhost: a body, status, dropped connection or cut-off body per path, a delay for `api/media`,
 * or a closed port for "down"; a POST's body and headers are kept in [posts].
 */
class MediaServer : Closeable {
    private val server = MockWebServer()
    val targets = CopyOnWriteArrayList<String>()
    val bodies = ConcurrentHashMap<String, String>()
    val codes = ConcurrentHashMap<String, Int>()
    val dropped = ConcurrentHashMap.newKeySet<String>()
    val cut = ConcurrentHashMap.newKeySet<String>()
    val posts = CopyOnWriteArrayList<Post>()

    data class Post(val target: String, val body: String, val contentType: String?, val accept: String?)

    @Volatile
    var mediaDelayMillis = 0L

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.target
                targets += target
                if (request.method == "POST") {
                    posts += Post(target, request.body?.utf8().orEmpty(), request.headers["Content-Type"], request.headers["Accept"])
                }
                val response = MockResponse.Builder()
                    .code(codes[target] ?: 200)
                    .body(bodies[target] ?: "[]")
                if (target == "/api/media" && mediaDelayMillis > 0) {
                    response.headersDelay(mediaDelayMillis, TimeUnit.MILLISECONDS)
                }
                if (target in dropped) {
                    response.onResponseStart(SocketEffect.CloseSocket())
                }
                if (target in cut) {
                    response.onResponseBody(SocketEffect.CloseSocket())
                }
                return response.build()
            }
        }
        server.start()
    }

    val path: String = server.url("/").toString()

    fun count(target: String): Int = targets.count { it == target }

    override fun close() {
        server.close()
    }

    companion object {
        // a server that refuses connections: started for a free port, then closed
        fun down(): String = MediaServer().use { it.path }

        fun testLog(errors: MutableList<Throwable> = mutableListOf()) =
            M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, error -> errors += error }, { 0L })
    }
}
