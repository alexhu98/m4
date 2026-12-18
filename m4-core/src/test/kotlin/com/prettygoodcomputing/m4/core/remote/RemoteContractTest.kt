package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Plan 5.3's contract check: the requests M4 Remote sends, sent to K4's server and to M4's, and the replies compared:
 * status codes, content types, the error replies' bodies, the status JSON's fields, their types and values, and the
 * version's rule (P6-D12).
 *
 * It runs only by hand, with both apps on one local emulator, each with Allow remote control on, in the background
 * with nothing played (so both drop every command, and nothing on the emulator changes), reached through
 * `adb forward`:
 *
 *     ./gradlew :m4-core:test --tests '*RemoteContractTest' -Pk4Contract=<k4 host:port>/<k4 code>,<m4 host:port>/<m4 code>
 *
 * Without the property it is skipped, so CI never runs it.
 *
 * Differences M4 has on purpose, not checked here:
 * - the port and the NSD type and name (8766, `_m4remote._tcp`, "M4 <model>"; P6-D05), which no reply carries;
 * - the status JSON's field order: K4's Gson on Android writes the fields in name order, M4's kotlinx in the order
 *   RemoteStatus declares them (P6-D54); the fields are compared parsed;
 * - a jump, next, previous or pinch parameter that isn't finite (NaN, Infinity) counts as missing in M4, where K4 uses
 *   it; M4 Remote sends only whole numbers.
 */
class RemoteContractTest {

    private class Server(val name: String, val base: HttpUrl, val code: String)

    private class Reply(val code: Int, val contentType: String?, val body: String, val millis: Long) {
        val status: JsonObject? by lazy {
            if (code == 200) runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() else null
        }
        val version: Long? get() = (status?.get("version") as? JsonPrimitive)?.longOrNull
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(RemoteProtocol.STATUS_WAIT_MAX + 4000, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        // as HttpRemoteClient: both servers close a keep-alive socket idle for 5 s, so one is dropped after 3 s
        .connectionPool(ConnectionPool(2, 3000, TimeUnit.MILLISECONDS))
        .build()

    private val differences = mutableListOf<String>()

    @Test
    fun m4AnswersTheRemotesRequestsAsK4Does() {
        val servers = System.getProperty("m4.k4Contract").orEmpty().takeIf { it.isNotEmpty() }?.split(",")
        assumeTrue("set -Pk4Contract=<k4 host:port>/<code>,<m4 host:port>/<code> to run", servers != null)
        val (k4, m4) = servers!!.mapIndexed { index, server ->
            val (address, code) = server.split("/")
            Server(if (index == 0) "K4" else "M4", "http://$address/".toHttpUrl(), code)
        }

        val wrong = if (k4.code == "000000" || m4.code == "000000") "999999" else "000000"
        compare("status with no code", k4, m4) { status(it, code = null) }
        compare("status with a wrong code", k4, m4) { status(it, code = wrong) }
        compare("a command with a wrong code", k4, m4) { command(it, RemoteCommand.Plain(RemoteProtocol.COMMAND_PLAY), code = wrong) }
        compare("status with ?code=", k4, m4) { status(it, code = null, query = mapOf(RemoteProtocol.PARAM_CODE to it.code)) }
        compare("a command with ?code=", k4, m4) {
            command(it, RemoteCommand.Plain(RemoteProtocol.COMMAND_PAUSE), code = null, query = mapOf(RemoteProtocol.PARAM_CODE to it.code))
        }
        compare("the header's code with a wrong ?code=", k4, m4) { status(it, query = mapOf(RemoteProtocol.PARAM_CODE to wrong)) }
        compare("an unknown path", k4, m4) { request(it, "api/nothing", post = false) }
        compare("a command by GET", k4, m4) { request(it, "api/cmd/${RemoteProtocol.COMMAND_PLAY}", post = false) }
        compare("an unknown command", k4, m4) { request(it, "api/cmd/no_such_command", post = true) }
        compare("status by POST", k4, m4) { request(it, RemoteProtocol.PATH_STATUS.removePrefix("/"), post = true) }

        val first = compare("status", k4, m4) { status(it) }
        compare("status again", k4, m4) { status(it) }.forEachIndexed { index, reply ->
            checkVersion(index, "status again", first[index], reply, held = false)
        }
        compare("status waiting on an older version", k4, m4) { status(it, wait = first.versionOf(it) - 1) }
            .forEachIndexed { index, reply -> checkVersion(index, "an older version", first[index], reply, held = false) }
        compare("status waiting on its version, held until it times out", k4, m4) { status(it, wait = first.versionOf(it)) }
            .forEachIndexed { index, reply -> checkVersion(index, "a held status", first[index], reply, held = true) }

        REMOTE_COMMANDS.forEach { command ->
            compare("${command.name}${command.params.takeIf { it.isNotEmpty() } ?: ""}", k4, m4) { command(it, command) }
                .forEachIndexed { index, reply -> checkVersion(index, command.name, first[index], reply, held = false) }
        }
        compare("disconnect", k4, m4) { command(it, RemoteCommand.Plain(RemoteProtocol.COMMAND_DISCONNECT)) }
        // a server the system stopped mid-run would answer nothing here, not pass
        compare("status at the end", k4, m4) { status(it) }.forEachIndexed { index, reply ->
            if (reply.code != 200) differences += "${listOf("K4", "M4")[index]} no longer answers status: ${reply.code}"
        }

        println("Differences: ${differences.size}")
        differences.forEach { println("  $it") }
        assertNoDifferences()
    }

    private fun List<Reply>.versionOf(server: Server) = this[if (server.name == "K4") 0 else 1].version ?: 1L

    private fun compare(case: String, k4: Server, m4: Server, send: (Server) -> Reply): List<Reply> {
        val replies = listOf(send(k4), send(m4))
        val (fromK4, fromM4) = replies
        replies.forEachIndexed { index, reply ->
            println("$case: ${listOf("K4", "M4")[index]} ${reply.code} ${reply.contentType} ${reply.millis} ms ${reply.body}")
        }
        if (fromK4.code != fromM4.code) differences += "$case: status K4 ${fromK4.code}, M4 ${fromM4.code}"
        if (fromK4.contentType != fromM4.contentType) {
            differences += "$case: content type K4 ${fromK4.contentType}, M4 ${fromM4.contentType}"
        }
        when (fromK4.code) {
            200 -> compareStatus(case, fromK4, fromM4)
            else -> if (fromK4.body != fromM4.body) differences += "$case: body K4 \"${fromK4.body}\", M4 \"${fromM4.body}\""
        }
        return replies
    }

    private fun compareStatus(case: String, fromK4: Reply, fromM4: Reply) {
        val k4 = fromK4.status ?: return run { differences += "$case: K4's 200 is no status: ${fromK4.body}" }
        val m4 = fromM4.status ?: return run { differences += "$case: M4's 200 is no status: ${fromM4.body}" }
        if (k4.keys != m4.keys) differences += "$case: fields K4 ${k4.keys.sorted()}, M4 ${m4.keys.sorted()}"
        k4.keys.intersect(m4.keys).forEach { field ->
            val k4Value = k4.getValue(field)
            val m4Value = m4.getValue(field)
            if (typeOf(k4Value) != typeOf(m4Value)) {
                differences += "$case: $field's type K4 ${typeOf(k4Value)} ($k4Value), M4 ${typeOf(m4Value)} ($m4Value)"
            } else if (field != "version" && k4Value != m4Value) {
                differences += "$case: $field K4 $k4Value, M4 $m4Value"
            }
        }
    }

    // a status's version is K4's rule: above 0, as a server that holds a status answers; the same while nothing a remote
    // shows changes; a status waiting on another version answers at once, one waiting on its own is held 8 s
    private fun checkVersion(index: Int, case: String, first: Reply, reply: Reply, held: Boolean) {
        val app = listOf("K4", "M4")[index]
        val version = reply.version ?: return
        if (version <= 0 || version != first.version) differences += "$app $case: version $version after ${first.version}"
        val wait = RemoteProtocol.STATUS_WAIT_MAX
        when (held) {
            true -> if (reply.millis !in wait - 500..wait + 2000) differences += "$app $case: held ${reply.millis} ms, not about $wait"
            false -> if (reply.millis > 2000) differences += "$app $case: answered after ${reply.millis} ms, not at once"
        }
    }

    private fun typeOf(value: JsonElement): String = when {
        value !is JsonPrimitive -> value::class.simpleName.orEmpty()
        value.isString -> "string"
        value.booleanOrNull != null -> "boolean"
        value.longOrNull != null -> "whole number"
        else -> "number"
    }

    private fun status(server: Server, code: String? = server.code, wait: Long? = null, query: Map<String, String> = emptyMap()) =
        request(server, RemoteProtocol.PATH_STATUS.removePrefix("/"), post = false, code = code,
            query = query + listOfNotNull(wait?.let { RemoteProtocol.PARAM_WAIT to it.toString() }))

    // as HttpRemoteClient.send: the command's own parameters in the query, an empty POST body, the code in the header
    private fun command(server: Server, command: RemoteCommand, code: String? = server.code, query: Map<String, String> = emptyMap()) =
        request(server, RemoteProtocol.PATH_COMMAND.removePrefix("/") + command.name, post = true, code = code,
            query = command.params + query)

    private fun request(
        server: Server,
        path: String,
        post: Boolean,
        code: String? = server.code,
        query: Map<String, String> = emptyMap(),
    ): Reply {
        val url = server.base.newBuilder().addPathSegments(path).apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url).apply {
            code?.let { header(RemoteProtocol.HEADER_CODE, it) }
            if (post) post(ByteArray(0).toRequestBody())
        }.build()
        val start = System.nanoTime()
        return client.newCall(request).execute().use {
            val body = it.body.string()
            Reply(it.code, it.header("Content-Type"), body, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
        }
    }

    private fun assertNoDifferences() {
        if (differences.isNotEmpty()) throw AssertionError("K4 and M4 differ:\n" + differences.joinToString("\n"))
    }

    private companion object {
        // every command M4 Remote sends, with the parameters it sends them with, and the three it no longer sends
        // (seek_forward, seek_backward, repeat_stop) that the protocol still has; disconnect is sent last
        val REMOTE_COMMANDS: List<RemoteCommand> = RemoteProtocol.COMMANDS
            .filter { it != RemoteProtocol.COMMAND_DISCONNECT }
            .flatMap { name ->
                when (name) {
                    RemoteProtocol.COMMAND_NEXT -> listOf(RemoteCommand.Next(), RemoteCommand.Next(true, 120f, 900f))
                    RemoteProtocol.COMMAND_PREVIOUS -> listOf(RemoteCommand.Previous(), RemoteCommand.Previous(true, 80f, 400f))
                    RemoteProtocol.COMMAND_JUMP -> listOf(RemoteCommand.Jump(-150f, -1200f))
                    RemoteProtocol.COMMAND_PINCH -> listOf(RemoteCommand.Pinch(1.4f, 30f))
                    else -> listOf(RemoteCommand.Plain(name))
                }
            }
    }
}
