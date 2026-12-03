package com.prettygoodcomputing.m4.remote

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.GesturePad
import com.prettygoodcomputing.m4.core.remote.PadConfig
import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.core.remote.RemoteControl
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** RemoteControl and the real HttpRemoteClient against a player that has gone, on virtual time. */
class RemoteRediscoveryTest {

    private val timers = FakeTimers()
    private val mainThread = LinkedBlockingQueue<() -> Unit>()
    private val open = mutableSetOf<Any>()
    private var polls = 0

    private val discoveryStarts = mutableListOf<Long>()
    private val discoveryStops = mutableListOf<Long>()

    private fun countingClient(http: HttpRemoteClient) = object : RemoteClient {
        override fun getStatus(waitVersion: Long?, onResult: (RemoteClient.Result) -> Unit): Cancelable? {
            polls++
            return track { done -> http.getStatus(waitVersion) { done(); onResult(it) } }
        }

        override fun send(command: RemoteCommand, onResult: (RemoteClient.Result) -> Unit): Cancelable? =
            track { done -> http.send(command) { done(); onResult(it) } }

        private fun track(call: (done: () -> Unit) -> Cancelable?): Cancelable? {
            val key = Any()
            val cancelable = call { open -= key } ?: return null
            open += key
            return Cancelable {
                open -= key
                cancelable.cancel()
            }
        }
    }

    @Test
    @Covers(380)
    fun unreachablePlayerIsLookedForAgainForThreeMinutes() {
        val port = ServerSocket(0).use { it.localPort }
        val http = HttpRemoteClient({ "127.0.0.1:$port" }, { "000000" }, { action -> mainThread.put(action) })
        val pad = GesturePad(PadConfig(density = 1f, xdpi = 160f, touchSlop = 8, honorsCanceledFlag = true), timers)
        val discovery = object : RemoteControl.Discovery {
            var running = false

            override fun isRunning() = running

            override fun start() {
                running = true
                discoveryStarts += timers.now
            }

            override fun stop() {
                if (running) {
                    discoveryStops += timers.now
                }
                running = false
            }
        }
        val sensors = object : RemoteControl.Sensors {
            override fun start() {}
            override fun stop() {}
        }
        val host = object : RemoteControl.Host {
            override fun hasAddress() = true
            override fun pauseWhenIdle() = false
            override fun onStatusResult() {}
            override fun onCommand() {}
            override fun onIdleChanged(idle: Boolean) {}
            override fun onCoveredChanged(covered: Boolean) {}
            override fun tick() {}
            override fun exit() {}
        }
        val control = RemoteControl(countingClient(http), pad, discovery, sensors, {}, host, timers, timers::now)

        control.start()
        while (timers.now < END) {
            if (open.isNotEmpty()) {
                val action = mainThread.poll(10, TimeUnit.SECONDS) ?: error("no answer from the client")
                action()
                continue
            }
            timers.advanceTo(timers.nextDue ?: break)
        }

        assertEquals(listOf(10000L), discoveryStarts)
        assertEquals(listOf(190000L), discoveryStops)
        assertEquals(21 + 25 + 22, polls)
    }

    companion object {
        const val END = 390000L
    }
}
