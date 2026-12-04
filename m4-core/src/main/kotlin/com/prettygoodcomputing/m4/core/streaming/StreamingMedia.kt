package com.prettygoodcomputing.m4.core.streaming

import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.core.store.StreamingFolderSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

@Serializable
internal data class StreamingMediaFolder(val url: String = "", val name: String = "")

@Serializable
internal data class StreamingMediaFile(
    val url: String = "",
    val fileSize: Long = 0L,
    val lastModified: Long = 0L,
    val duration: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
)

/**
 * K4's StreamingMediaService and DataStore's two listings: `GET api/media` for the folders and `GET api/media/{name}`
 * for a folder's files, built on the main server and sent to the active one. A request that gets no response is
 * retried once when a new probe finds another server. Any failure gives an empty list.
 */
class StreamingMedia(
    private val server: StreamingServer,
    private val log: M4Log,
    private val io: CoroutineContext = Dispatchers.IO,
) : StreamingFolderSource {
    internal val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    override fun serverPath(): String = server.primary()

    override suspend fun folders(): List<String> {
        val primary = server.primary()
        return fetch(primary, { it.addPathSegments(MEDIA) }) { body ->
            json.decodeFromString<List<StreamingMediaFolder>>(body)
                .map { FolderUrls.encodeStreamingFolderName(primary + it.url, it.name) }
        }.orEmpty()
    }

    override suspend fun list(folderName: String): List<StreamingFile> {
        return fetch(server.primary(), { it.addPathSegments(MEDIA).addPathSegment(folderName) }) { body ->
            json.decodeFromString<List<StreamingMediaFile>>(body)
                .map { StreamingFile(it.url, it.fileSize, it.lastModified, it.duration, it.width, it.height) }
        }.orEmpty()
    }

    // the decoded response, or null when the server is unset, down or fails
    private suspend fun <T> fetch(primary: String, path: (HttpUrl.Builder) -> HttpUrl.Builder, decode: (String) -> T): T? {
        if (primary.isEmpty()) return null
        return withContext(io) {
            try {
                val url = path(primary.toHttpUrl().newBuilder()).build().toString()
                val response = try {
                    send(url)
                } catch (e: IOException) {
                    // the server could be reachable at a backup address now, e.g. after leaving home Wi-Fi
                    val before = server.getActive()
                    if (server.refresh() == before) throw e
                    send(url)
                }
                decode(read(response))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                null
            } catch (e: Exception) {
                log.logException(TAG, e)
                null
            }
        }
    }

    private fun send(url: String): Response = client.newCall(Request.Builder().url(server.resolve(url)).build()).execute()

    private fun read(response: Response): String = response.use {
        if (!it.isSuccessful) throw HttpStatusException(it.code)
        it.body.string()
    }

    class HttpStatusException(val code: Int) : Exception("HTTP $code")

    companion object {
        private const val TAG = "StreamingMedia"
        private const val MEDIA = "api/media"
        const val CONNECT_TIMEOUT_SECONDS = 3L

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
