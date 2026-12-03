package com.prettygoodcomputing.m4.remote

import com.prettygoodcomputing.m4.protocol.RemoteStatus
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.rules.ExternalResource

/**
 * A player on this device that answers every request with its status, so the Remote stays connected and never
 * searches the network for a real K4.
 */
class StubK4 : ExternalResource() {

    private val server = MockWebServer()

    val address get() = "127.0.0.1:${server.port}"

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(RemoteStatus().toJson()).build()
        }
        server.start()
    }

    override fun after() {
        server.close()
    }
}
