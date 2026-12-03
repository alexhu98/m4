package com.prettygoodcomputing.m4.remote

import android.os.Handler
import android.os.Looper
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** K4 Remote's K4Client on OkHttp 5: plain HTTP to the player, with the pairing code in a header. */
class HttpRemoteClient(
    private val getAddress: () -> String,
    private val getPairingCode: () -> String,
    private val postToMain: (() -> Unit) -> Unit = { action -> mainHandler.post(action) },
) : RemoteClient {

    private class SendTracker {
        @Volatile
        var sent = false
    }

    internal val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT, TimeUnit.MILLISECONDS)
        // never resend a command that may already have reached the player
        .retryOnConnectionFailure(false)
        // K4 closes idle keep-alive sockets after 5s, and with retries off a request on such a socket fails,
        // so an idle connection is dropped well before that; quick taps reuse it and skip the connect
        .connectionPool(ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_TIME, TimeUnit.MILLISECONDS))
        .eventListenerFactory { call ->
            when (val tracker = call.request().tag(SendTracker::class.java)) {
                null -> EventListener.NONE
                else -> object : EventListener() {
                    override fun requestHeadersStart(call: Call) {
                        tracker.sent = true
                    }
                }
            }
        }
        .build()

    // the player holds a poll that waits for a change for up to STATUS_WAIT_MAX before it answers
    internal val waitClient = client.newBuilder()
        .readTimeout(RemoteProtocol.STATUS_WAIT_MAX + READ_TIMEOUT, TimeUnit.MILLISECONDS)
        .build()

    override fun getStatus(waitVersion: Long?, onResult: (RemoteClient.Result) -> Unit): Cancelable? {
        val url = buildStatusUrl(getAddress(), waitVersion) ?: return null
        val client = if (waitVersion != null) waitClient else client
        return enqueue(client, newRequestBuilder(url).build(), onResult)
    }

    override fun send(command: RemoteCommand, onResult: (RemoteClient.Result) -> Unit): Cancelable? {
        val url = buildCommandUrl(getAddress(), command) ?: return null
        val request = newRequestBuilder(url)
            .post(ByteArray(0).toRequestBody())
            .build()
        return enqueue(client, request, onResult)
    }

    private fun newRequestBuilder(url: HttpUrl): Request.Builder {
        return Request.Builder()
            .url(url)
            .header(RemoteProtocol.HEADER_CODE, getPairingCode())
            .tag(SendTracker::class.java, SendTracker())
    }

    private fun enqueue(client: OkHttpClient, request: Request, onResult: (RemoteClient.Result) -> Unit): Cancelable {
        val call = client.newCall(request)
        call.enqueue(ResultCallback(onResult))
        return Cancelable { call.cancel() }
    }

    private inner class ResultCallback(private val onResult: (RemoteClient.Result) -> Unit) : Callback {

        override fun onResponse(call: Call, response: Response) {
            val code = response.code
            val status = try {
                response.use {
                    when (it.isSuccessful) {
                        true -> parseStatus(it.body.string())
                        false -> null
                    }
                }
            }
            catch (ex: IOException) {
                return onFailure(call, ex)
            }
            deliver(call, RemoteClient.Result(code, status))
        }

        override fun onFailure(call: Call, e: IOException) {
            val sent = call.request().tag(SendTracker::class.java)?.sent ?: true
            deliver(call, RemoteClient.Result(0, null, sent))
        }

        private fun deliver(call: Call, result: RemoteClient.Result) {
            postToMain {
                // a cancelled poll has already been replaced by a newer one
                if (!call.isCanceled()) {
                    onResult(result)
                }
            }
        }

        // an empty body or an error page is no status, as it was with K4's Gson
        private fun parseStatus(json: String): RemoteStatus? {
            return try {
                RemoteStatus.fromJson(json)
            }
            catch (ex: IllegalArgumentException) {
                null
            }
        }
    }

    companion object {
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        const val CONNECT_TIMEOUT = 2000L
        const val READ_TIMEOUT = 3000L
        const val MAX_IDLE_CONNECTIONS = 2
        const val KEEP_ALIVE_TIME = 3000L

        fun buildStatusUrl(address: String, waitVersion: Long?): HttpUrl? {
            val builder = parseAddress(address)?.newBuilder() ?: return null
            builder.addPathSegments(RemoteProtocol.PATH_STATUS.removePrefix("/"))
            waitVersion?.let { builder.addQueryParameter(RemoteProtocol.PARAM_WAIT, it.toString()) }
            return builder.build()
        }

        fun buildCommandUrl(address: String, command: RemoteCommand): HttpUrl? {
            val builder = parseAddress(address)?.newBuilder() ?: return null
            builder.addPathSegments(RemoteProtocol.PATH_COMMAND.removePrefix("/") + command.name)
            command.params.forEach { (name, value) -> builder.addQueryParameter(name, value) }
            return builder.build()
        }

        private fun parseAddress(address: String): HttpUrl? {
            return when (address.isEmpty()) {
                true -> null
                false -> "http://$address".toHttpUrlOrNull()
            }
        }
    }
}
