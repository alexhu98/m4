package com.prettygoodcomputing.m4.core.streaming

import com.prettygoodcomputing.m4.core.M4Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** K4's streaming server setting (TimeProfile.getStreamingServerPaths): main server first, backups after commas. */
object ServerPaths {
    const val KEY = "streaming_server_path"

    fun parse(value: String): List<String> = value.split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { if (it.endsWith("/")) it else "$it/" }
}

/**
 * K4's StreamingServer: links are always saved with the main server, and [resolve] points them at whichever server
 * answered the last [refresh]. The setting is read on every call, so a change takes effect without a rebuild.
 */
class StreamingServer(
    private val setting: () -> String,
    private val log: M4Log,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val probeClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(PROBE_TIMEOUT, TimeUnit.MILLISECONDS)
            .readTimeout(PROBE_TIMEOUT, TimeUnit.MILLISECONDS)
            .build()
    }
    private val mutex = Mutex()

    @Volatile
    private var active = ""

    fun paths(): List<String> = ServerPaths.parse(setting())

    fun primary(): String = paths().firstOrNull() ?: ""

    fun getActive(): String = active.ifEmpty { primary() }

    fun resolve(url: String): String {
        val primary = primary()
        val active = getActive()
        return when (primary.isNotEmpty() && active != primary && url.startsWith(primary)) {
            true -> active + url.substring(primary.length)
            false -> url
        }
    }

    // probes all the servers at once and picks the first that answers, in the listed order
    suspend fun refresh(): String {
        val servers = paths()
        if (servers.size < 2) {
            active = ""
            return getActive()
        }
        mutex.withLock {
            log.v(TAG, "refresh() servers = ${servers.size}")
            // not children of the caller, so a fast main server doesn't wait for slow backups to time out
            val probes = servers.map { scope.async { isReachable(it) } }
            active = servers.indices.firstOrNull { probes[it].await() }?.let { servers[it] } ?: ""
            log.v(TAG, "refresh() active index = ${servers.indexOf(active)}")
        }
        return getActive()
    }

    fun refreshAsync() {
        scope.launch {
            try {
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.logException(TAG, e)
            }
        }
    }

    private fun isReachable(server: String): Boolean = try {
        probeClient.newCall(Request.Builder().url(server + "api/media").build()).execute().use { it.isSuccessful }
    } catch (e: Exception) {
        false
    }

    companion object {
        private const val TAG = "StreamingServer"
        const val PROBE_TIMEOUT = 1500L
    }
}
