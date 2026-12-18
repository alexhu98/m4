package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.LogLevel
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The server's main thread in tests: one thread runs every post in the order posted, as Android's main looper does,
 * while posts with a delay wait on a virtual clock that only [advanceTo] moves. Workers post from their own threads.
 */
class TestMainThread : Timers, AutoCloseable {
    private class Entry(val due: Long, val order: Long, val action: () -> Unit)

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "test main").apply { isDaemon = true } }
    private val lock = Any()
    private val delayed = mutableListOf<Entry>()
    private var posted = 0L

    @Volatile
    var now = 0L
        private set

    override fun post(delayMillis: Long, action: () -> Unit): Cancelable {
        if (delayMillis <= 0L) {
            val canceled = AtomicBoolean(false)
            executor.execute { if (!canceled.get()) action() }
            return Cancelable { canceled.set(true) }
        }
        val entry = synchronized(lock) { Entry(now + delayMillis, posted++, action).also { delayed += it } }
        return Cancelable { synchronized(lock) { delayed -= entry } }
    }

    /** When each waiting delayed post is due. */
    fun pending(): List<Long> = synchronized(lock) { delayed.map { it.due }.sorted() }

    /** Runs [block] on the main thread after everything posted before it, and waits for it. */
    fun <T> run(block: () -> T): T = executor.submit(block).get(WAIT, TimeUnit.MILLISECONDS)

    /** Runs, on the main thread, every delayed post due by [time], in time order, ties in the order posted. */
    fun advanceTo(time: Long) = run {
        require(time >= now) { "time only goes forward" }
        while (true) {
            val next = synchronized(lock) {
                delayed.minWithOrNull(compareBy({ it.due }, { it.order }))?.takeIf { it.due <= time }
                    ?.also { delayed -= it; now = it.due }
            } ?: break
            next.action()
        }
        now = time
    }

    fun advanceBy(millis: Long) = advanceTo(now + millis)

    /** Waits until [condition] holds, polling, for at most [WAIT] ms of real time. */
    fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "condition not met in $WAIT ms" }
            Thread.sleep(5)
        }
    }

    override fun close() {
        executor.shutdownNow()
    }

    companion object {
        const val WAIT = 5000L
    }
}

/** A real [RemoteServer] on localhost and an ephemeral port, on [TestMainThread], with a client that sends requests. */
class ServerRig(port: Int = 0, mainThread: Timers? = null) : AutoCloseable {
    val main = TestMainThread()
    val listener = FakeListener()
    val wifi = FakeWifiLocks()
    val advertiser = FakeAdvertiser()
    val warnings = CopyOnWriteArrayList<String>()
    val server = RemoteServer(
        CODE,
        listener,
        mainThread ?: main,
        clock = { main.now },
        wifi,
        advertiser,
        M4Log({ level, _, message, _ -> if (level == LogLevel.WARN) warnings += message }, false, ErrorReporter { _, _ -> }) { 0L },
        port,
        HOST,
    )

    private val client = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    data class Reply(val code: Int, val body: String, val contentType: String?) {
        val status get() = RemoteStatus.fromJson(body)
    }

    fun start() = apply { main.run { server.startServer() } }

    fun url(path: String) = "http://$HOST:${server.listeningPort}$path"

    fun get(path: String, code: String? = CODE): Reply = send(Request.Builder().url(url(path)).get(), code)

    fun post(path: String, code: String? = CODE): Reply =
        send(Request.Builder().url(url(path)).post(ByteArray(0).toRequestBody()), code)

    fun command(name: String, query: String = ""): Reply = post(RemoteProtocol.PATH_COMMAND + name + query)

    fun status(): Reply = get(RemoteProtocol.PATH_STATUS)

    fun async(request: () -> Reply): CompletableFuture<Reply> = CompletableFuture.supplyAsync(request)

    private fun send(builder: Request.Builder, code: String?): Reply {
        code?.let { builder.header(RemoteProtocol.HEADER_CODE, it) }
        client.newCall(builder.build()).execute().use {
            return Reply(it.code, it.body.string(), it.header("Content-Type"))
        }
    }

    override fun close() {
        try {
            main.run { server.stopServer() }
        } finally {
            main.close()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    class FakeListener : RemoteServer.Listener {
        @Volatile
        var status = RemoteStatus()
        // what the next command makes the status, so a reply shows the command applied
        @Volatile
        var onCommand: (RemoteCommand) -> Unit = {}
        val commands = CopyOnWriteArrayList<RemoteCommand>()
        val connectionChanges = CopyOnWriteArrayList<Boolean>()
        var server: RemoteServer? = null

        override fun onRemoteCommand(command: RemoteCommand) {
            commands += command
            onCommand(command)
        }

        override fun remoteStatus(): RemoteStatus = status

        override fun onRemoteConnectionChanged() {
            connectionChanges += server?.connected ?: false
        }
    }

    class FakeWifiLocks : RemoteServer.WifiLocks {
        @Volatile
        var held = false
        val acquired = CopyOnWriteArrayList<Long>()

        var clock: () -> Long = { 0L }

        override fun hold(held: Boolean) {
            if (held && !this.held) acquired += clock()
            this.held = held
        }
    }

    class FakeAdvertiser : RemoteServer.Advertiser {
        val registered = CopyOnWriteArrayList<Int>()
        @Volatile
        var unregistered = 0

        override fun register(port: Int) {
            registered += port
        }

        override fun unregister() {
            unregistered++
        }
    }

    init {
        listener.server = server
        wifi.clock = { main.now }
    }

    companion object {
        const val HOST = "127.0.0.1"
        const val CODE = "123456"
    }
}
