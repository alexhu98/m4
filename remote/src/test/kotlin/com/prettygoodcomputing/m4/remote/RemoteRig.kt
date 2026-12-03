package com.prettygoodcomputing.m4.remote

import android.content.Context
import org.robolectric.RuntimeEnvironment
import com.prettygoodcomputing.m4.core.remote.PadConfig
import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.core.remote.RemoteControl
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.FakeRemoteClient
import com.prettygoodcomputing.m4.testing.FakeTimers

/**
 * A RemoteModel on virtual time, talking to a FakeRemoteClient only while an address is saved, as HttpRemoteClient
 * does, with fake sensors, locks and window.
 */
class RemoteRig(
    address: String = ADDRESS,
    pairingCode: String = "123456",
    val wallClock: Long = 0L,
    var battery: Int = 94,
) {
    val context: Context = RuntimeEnvironment.getApplication()
    val settings = RemoteSettings(context).apply {
        this.address = address
        this.pairingCode = pairingCode
    }
    val timers = FakeTimers()
    val client = FakeRemoteClient(timers)
    val discovery = FakeDiscovery()
    var sensorsRunning = false
        private set
    var wifiLocksHeld = false
        private set
    val ticks = mutableListOf<Long>()
    var exits = 0
        private set
    val idleChanges = mutableListOf<Boolean>()

    val model = RemoteModel(
        context = context,
        settings = settings,
        client = object : RemoteClient {
            override fun getStatus(waitVersion: Long?, onResult: (RemoteClient.Result) -> Unit) =
                if (settings.address.isEmpty()) null else client.getStatus(waitVersion, onResult)

            override fun send(command: RemoteCommand, onResult: (RemoteClient.Result) -> Unit) =
                if (settings.address.isEmpty()) null else client.send(command, onResult)
        },
        padConfig = PadConfig(density = context.resources.displayMetrics.density, xdpi = context.resources.displayMetrics.xdpi, touchSlop = 8, honorsCanceledFlag = true),
        discovery = discovery,
        sensors = object : RemoteControl.Sensors {
            override fun start() {
                sensorsRunning = true
            }

            override fun stop() {
                sensorsRunning = false
            }
        },
        wifiLocks = { wifiLocksHeld = it },
        window = object : RemoteModel.Window {
            override fun tick() {
                ticks += timers.now
            }

            override fun exit() {
                exits++
            }

            override fun onIdleChanged(idle: Boolean) {
                idleChanges += idle
            }
        },
        timers = timers,
        clock = timers::now,
        wallClock = { wallClock + timers.now },
        battery = { battery },
    )

    val poller get() = model.control.poller

    inner class FakeDiscovery : RemoteControl.Discovery {
        var running = false
        var starts = 0

        override fun isRunning() = running

        override fun start() {
            running = true
            starts++
        }

        override fun stop() {
            running = false
        }
    }

    /** Comes to the front and answers the first poll with status. */
    fun connect(status: RemoteStatus) {
        model.start()
        client.polls.last().answer(status)
    }

    fun advanceTo(time: Long) = timers.advanceTo(time)

    fun faceDown() = model.onGravityChanged(-9.8f)

    fun faceUp() = model.onGravityChanged(9.8f)

    companion object {
        const val ADDRESS = "10.0.0.1:8765"
        val KEEP_RUNNING = RemoteStatus(active = true, title = "Keep Running", position = 1234000L, duration = (3 * 3600 + 3 * 60 + 56) * 1000L, playing = true, version = 7)
    }
}
