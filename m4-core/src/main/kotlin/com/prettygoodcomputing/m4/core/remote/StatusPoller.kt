package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus

/** K4 Remote's StatusPoller: keeps the player's status fresh and sends commands, on the main thread. */
class StatusPoller(
    private val client: RemoteClient,
    private val listener: Listener,
    private val timers: Timers,
    private val clock: () -> Long,
) {

    interface Listener {
        fun isWatched(): Boolean
        fun onStatusResult()
        fun onServerUnreachable()
    }

    var status = RemoteStatus()
        private set
    var connected = false
        private set
    var unauthorized = false
        private set

    private var pollTimer: Cancelable? = null
    private var pollCall: Cancelable? = null
    private var pollStartTime = 0L
    private var failureCount = 0
    private var failingSince: Long? = null
    private var running = false
    private var pending: (() -> Unit)? = null
    private var pendingTime = 0L
    private var wifiAwakeTime: Long? = null

    fun start() {
        running = true
        failingSince = null
        poll()
    }

    fun stop() {
        running = false
        pending = null
        cancelPollTimer()
        pollCall?.cancel()
    }

    fun sendDisconnect() {
        wifiAwakeTime = null
        client.send(RemoteCommand.Plain(RemoteProtocol.COMMAND_DISCONNECT)) {}
    }

    fun sendIdle() {
        wifiAwakeTime = null
        client.send(RemoteCommand.Plain(RemoteProtocol.COMMAND_IDLE)) {}
    }

    fun wakeWifi() {
        val now = clock()
        if (shouldWakeWifi(connected, wifiAwakeTime?.let { now - it } ?: Long.MAX_VALUE)) {
            wifiAwakeTime = now
            client.send(RemoteCommand.Plain(RemoteProtocol.COMMAND_WAKE)) {}
        }
    }

    fun poll() {
        cancelPollTimer()
        pollCall?.cancel()
        pollCall = null
        // while someone may be looking, the player holds the poll until something changes; with nobody looking
        // the slow poll keeps the connection warm and no more
        val waitVersion = if (shouldWait(connected, listener.isWatched())) status.version else null
        pollStartTime = clock()
        // without an address, discovery finds one and polls again
        pollCall = client.getStatus(waitVersion) { onResult(it, true, null) }
    }

    // onDone runs once the player has answered the command or it has failed, not while it waits to be sent again
    fun send(command: RemoteCommand, onDone: (() -> Unit)? = null) {
        retryQuicklyIfDisconnected()
        val call = client.send(command) { result ->
            if (result.status != null) {
                wifiAwakeTime = clock()
            }
            val resend = result.code == 0 && !result.sent
            if (resend) {
                setPending { send(command, onDone) }
            }
            onResult(result, false, null)
            if (!resend) {
                onDone?.invoke()
            }
        }
        if (call == null) {
            setPending { send(command, onDone) }
        }
    }

    // fetches the status first and lets getCommand() pick the explicit command from it,
    // since the last poll may be stale and a wrong guess cannot be seen in the dark
    fun sendToggle(getCommand: (RemoteStatus) -> RemoteCommand?) {
        retryQuicklyIfDisconnected()
        val call = client.getStatus(null) { result ->
            if (result.code == 0) {
                setPending { sendToggle(getCommand) }
            }
            onResult(result, false, getCommand)
        }
        if (call == null) {
            setPending { sendToggle(getCommand) }
        }
    }

    fun disconnect() {
        connected = false
    }

    fun resetFailureCount() {
        failureCount = 0
        failingSince = null
    }

    fun reset() {
        unauthorized = false
        resetFailureCount()
    }

    private fun retryQuicklyIfDisconnected() {
        if (!connected) {
            resetFailureCount()
        }
    }

    private fun cancelPollTimer() {
        pollTimer?.cancel()
        pollTimer = null
    }

    private fun setPending(action: () -> Unit) {
        pending = action
        pendingTime = clock()
    }

    private fun sendPending() {
        val action = pending ?: return
        pending = null
        if (isPendingFresh(clock() - pendingTime)) {
            action()
        }
    }

    private fun onResult(result: RemoteClient.Result, poll: Boolean, toggle: ((RemoteStatus) -> RemoteCommand?)?) {
        val newStatus = result.status
        val now = clock()
        unauthorized = result.code == HTTP_UNAUTHORIZED
        when {
            newStatus != null -> {
                status = newStatus
                connected = true
                resetFailureCount()
            }
            unauthorized -> connected = false
            else -> {
                connected = false
                failureCount++
                val since = failingSince ?: now.also { failingSince = it }
                // the main phone may have a new IP address, look for it again
                if (shouldRunDiscovery(failureCount, now - since) && running) {
                    listener.onServerUnreachable()
                }
            }
        }
        listener.onStatusResult()
        if (toggle != null && newStatus != null) {
            toggle(newStatus)?.let { send(it) }
        }
        if (newStatus != null) {
            sendPending()
        }
        if (poll && running) {
            val failingFor = failingSince?.let { now - it } ?: Long.MAX_VALUE
            val pollDelay = getPollDelay(connected, listener.isWatched(), now - pollStartTime, failingFor)
            cancelPollTimer()
            pollTimer = timers.post(pollDelay) { poll() }
        }
        else if (!poll && newStatus == null && !unauthorized && running) {
            // a held poll would only notice a vanished player after its long timeout, a fresh one fails in seconds
            poll()
        }
    }

    companion object {
        const val POLL_INTERVAL = 1000L
        const val RETRY_INTERVAL = 2000L
        const val FAST_RETRY_INTERVAL = 500L
        const val FAST_RETRY_TIME = 10000L
        const val SLOW_POLL_INTERVAL = 20000L
        const val SLOW_RETRY_TIME = 60000L
        const val SLOW_RETRY_INTERVAL = 15000L
        const val DISCOVERY_TIME = 3 * 60000L
        const val FAILURES_BEFORE_DISCOVERY = 3
        const val PENDING_COMMAND_TIMEOUT = 3000L
        const val WIFI_WAKE_SKIP_TIME = 60000L
        const val HTTP_UNAUTHORIZED = 401

        fun shouldWait(connected: Boolean, watched: Boolean) = connected && watched

        // while nobody can see the screen the poll only needs to keep the connection warm,
        // under the player's 30 s connected timeout; otherwise the next waiting poll goes out right away,
        // but no sooner than a second after the last one, in case the player answers without waiting
        // (an older K4, or a seek repeat changing the position all the time);
        // a lost connection is retried quickly at first, as Wi-Fi waking from power save usually takes a moment,
        // and only now and then once the player has been out of reach for a minute
        fun getPollDelay(connected: Boolean, watched: Boolean, sincePollStart: Long, failingFor: Long): Long {
            val pollDelay = when {
                !connected && failingFor < FAST_RETRY_TIME -> FAST_RETRY_INTERVAL
                !connected && failingFor < SLOW_RETRY_TIME -> RETRY_INTERVAL
                !connected -> SLOW_RETRY_INTERVAL
                !watched -> SLOW_POLL_INTERVAL
                else -> POLL_INTERVAL - sincePollStart
            }
            return pollDelay.coerceAtLeast(0L)
        }

        fun shouldRunDiscovery(failureCount: Int, failingFor: Long) =
            failureCount >= FAILURES_BEFORE_DISCOVERY && failingFor >= FAST_RETRY_TIME && failingFor < DISCOVERY_TIME

        fun isPendingFresh(age: Long) = age <= PENDING_COMMAND_TIMEOUT

        fun shouldWakeWifi(connected: Boolean, sinceAwake: Long) = connected && sinceAwake >= WIFI_WAKE_SKIP_TIME
    }
}
