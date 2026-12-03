package com.prettygoodcomputing.m4.testing

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteStatus

/** Keeps every request until the test answers it; answers to a canceled request are dropped, as OkHttp drops them. */
class FakeRemoteClient(private val timers: FakeTimers) : RemoteClient {

    inner class Request(val time: Long, val waitVersion: Long?, val command: RemoteCommand?, private val onResult: (RemoteClient.Result) -> Unit) {
        var canceled = false
        var answered = false
            private set

        val isPoll get() = command == null

        fun answer(result: RemoteClient.Result) {
            check(!answered) { "answered twice: $this" }
            answered = true
            if (!canceled) {
                onResult(result)
            }
        }

        fun answer(status: RemoteStatus) = answer(RemoteClient.Result(200, status))

        fun fail(sent: Boolean = true) = answer(RemoteClient.Result(0, null, sent))

        override fun toString() = when (command) {
            null -> "$time status" + (waitVersion?.let { "?wait=$it" } ?: "")
            else -> "$time ${command.name}" + command.params.entries.joinToString("&", "?").takeIf { command.params.isNotEmpty() }.orEmpty()
        }
    }

    var hasAddress = true
    val requests = mutableListOf<Request>()

    val polls get() = requests.filter { it.isPoll }
    val commands get() = requests.filter { !it.isPoll }
    val open get() = requests.filter { !it.answered && !it.canceled }

    override fun getStatus(waitVersion: Long?, onResult: (RemoteClient.Result) -> Unit): Cancelable? =
        add(Request(timers.now, waitVersion, null, onResult))

    override fun send(command: RemoteCommand, onResult: (RemoteClient.Result) -> Unit): Cancelable? =
        add(Request(timers.now, null, command, onResult))

    private fun add(request: Request): Cancelable? {
        if (!hasAddress) {
            return null
        }
        requests += request
        return Cancelable { request.canceled = true }
    }
}
