package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.RecordedTouches.toTouchEvent
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.FakeRemoteClient
import com.prettygoodcomputing.m4.testing.FakeTimers

/** A RemoteControl with its pad, on virtual time, talking to a FakeRemoteClient. */
class RemoteRig {
    val timers = FakeTimers()
    val client = FakeRemoteClient(timers)
    val discovery = FakeDiscovery()
    val pad = GesturePad(RecordedTouches.config, timers).apply {
        height = RecordedTouches.recording.environment.height.toFloat()
    }
    val sensors = FakeSensors()
    var pauseWhenIdle = false
    val ticks = mutableListOf<Long>()
    val exits = mutableListOf<Long>()
    var statusResults = 0
    var commandsByHand = 0
    val idleChanges = mutableListOf<String>()
    val coveredChanges = mutableListOf<String>()
    var wifiLocksHeld = false
        private set
    val wifiLockChanges = mutableListOf<String>()

    val control = RemoteControl(client, pad, discovery, sensors, { held ->
        if (held != wifiLocksHeld) {
            wifiLocksHeld = held
            wifiLockChanges += "${timers.now} ${if (held) "held" else "released"}"
        }
    }, object : RemoteControl.Host {
        override fun hasAddress() = client.hasAddress

        override fun pauseWhenIdle() = pauseWhenIdle

        override fun onStatusResult() {
            statusResults++
        }

        override fun onCommand() {
            commandsByHand++
        }

        override fun onIdleChanged(idle: Boolean) {
            idleChanges += "${timers.now} ${if (idle) "idle" else "awake"}"
        }

        override fun onCoveredChanged(covered: Boolean) {
            coveredChanges += "${timers.now} ${if (covered) "covered" else "uncovered"}"
        }

        override fun tick() {
            ticks += timers.now
        }

        override fun exit() {
            exits += timers.now
        }
    }, timers, timers::now)

    val poller get() = control.poller
    val now get() = timers.now

    class FakeDiscovery : RemoteControl.Discovery {
        var running = false
        val starts = mutableListOf<Long>()
        val stops = mutableListOf<Long>()
        lateinit var timers: FakeTimers

        override fun isRunning() = running

        override fun start() {
            running = true
            starts += timers.now
        }

        override fun stop() {
            if (running) {
                stops += timers.now
            }
            running = false
        }
    }

    class FakeSensors : RemoteControl.Sensors {
        var running = false

        override fun start() {
            running = true
        }

        override fun stop() {
            running = false
        }
    }

    init {
        discovery.timers = timers
    }

    fun faceDown() = control.onGravityChanged(-9.8f)

    fun faceUp() = control.onGravityChanged(9.8f)

    fun advanceTo(time: Long) = timers.advanceTo(time)

    /** Starts polling and answers the first poll with status. */
    fun connect(status: RemoteStatus) {
        control.start()
        client.polls.last().answer(status)
    }

    /**
     * Replays a recorded touch case from now on, running each of [at]'s actions at its time from the start, before
     * a touch at the same time. The case's own slowTap steps are left out: the status sets it.
     */
    fun play(name: String, at: Map<Long, () -> Unit> = emptyMap()) {
        val start = timers.now
        val case = RecordedTouches.case(name)
        val actions = at.entries.sortedBy { it.key }.toMutableList()
        fun runActionsUntil(t: Long) {
            while (actions.isNotEmpty() && actions[0].key <= t) {
                val action = actions.removeAt(0)
                timers.advanceTo(start + action.key)
                action.value()
            }
        }
        case.steps.forEach { step ->
            runActionsUntil(step.t)
            timers.advanceTo(start + step.t)
            val touchEnabled = step.touchEnabled
            when {
                step.slowTap != null -> {}
                touchEnabled != null -> pad.touchEnabled = touchEnabled
                else -> pad.onTouch(step.toTouchEvent())
            }
        }
        runActionsUntil(case.end)
        timers.advanceTo(start + case.end)
    }

    /** The commands sent, leaving out wake, which a finger down may add. */
    fun sent() = commandLog().filter { !it.endsWith(" wake") }

    /** Runs to end, answering every poll the moment it goes out. */
    fun runUntil(end: Long, answerPoll: (FakeRemoteClient.Request) -> Unit) {
        while (true) {
            while (true) {
                val open = client.open.filter { it.isPoll }
                if (open.isEmpty()) break
                open.forEach(answerPoll)
                timers.advanceTo(timers.now)
            }
            val next = timers.nextDue
            if (next == null || next > end) break
            timers.advanceTo(next)
        }
        timers.advanceTo(maxOf(end, timers.now))
    }

    fun commandLog() = client.commands.map { it.toString() }

    fun pollLog() = client.polls.map { it.toString() }

    companion object {
        val PLAYING = RemoteStatus(active = true, title = "a", playing = true, version = 7)
        val REPEATING = PLAYING.copy(repeat = true, version = 8)
        val REPEATING_FAST = REPEATING.copy(repeatFast = true, version = 9)
        val FILE_LIST = RemoteStatus(active = false, version = 3)
    }
}
