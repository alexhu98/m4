package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import fi.iki.elonen.NanoHTTPD
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Locale
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * M4's own service beside K4's: the shared protocol keeps K4's port and type, which M4 Remote still uses for K4 until
 * the cutover, so M4 serves on its own port and type, and M4 Remote tells the two apps apart by them (P6-D05).
 */
object M4RemoteService {
    const val PORT = 8766
    const val SERVICE_TYPE = "_m4remote._tcp"
    private const val NAME_PREFIX = "M4"

    fun serviceName(model: String) = "$NAME_PREFIX $model"

    /** A network interface as [address] reads it. */
    data class Interface(val name: String, val up: Boolean, val loopback: Boolean, val addresses: List<InetAddress>)

    /**
     * RemoteControlServer.getAddress: where M4 Remote reaches M4, the first site-local IPv4 address of an interface
     * that is up, Wi-Fi first, as mobile data often has a private 10.x address too, with M4's [PORT]; "" when none.
     */
    fun address(interfaces: List<Interface> = interfaces()): String {
        val address = interfaces
            .filter { it.up && !it.loopback }
            .sortedByDescending { it.name.startsWith("wlan") }
            .flatMap { it.addresses }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress ?: return ""
        return "$address:$PORT"
    }

    private fun interfaces(): List<Interface> =
        runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
            .mapNotNull { runCatching { Interface(it.name, it.isUp, it.isLoopback, it.inetAddresses.toList()) }.getOrNull() }
}

/**
 * K4's RemoteControlServer: the LAN server for M4 Remote (see RemoteProtocol), with the phone's parts behind
 * interfaces so its rules run on the JVM.
 *
 * NanoHTTPD serves each request on its own worker thread, so nothing here touches the player directly: commands are
 * posted to the main thread, and status is read on the main thread after any command posted before it has run.
 *
 * A status request that waits for a change is held on its worker thread while the main thread samples the status
 * every second, bumping the shared version when something a remote shows changes.
 *
 * @param mainThread runs every action in the order posted, as Android's main looper does.
 * @param clock the main thread's elapsed time in ms, for how far a playing position should have moved.
 * @param hostname null listens on every interface, as K4 does.
 */
class RemoteServer(
    private val pairingCode: String,
    private val listener: Listener,
    private val mainThread: Timers,
    private val clock: () -> Long,
    private val wifiLocks: WifiLocks,
    private val advertiser: Advertiser,
    private val log: M4Log,
    port: Int = M4RemoteService.PORT,
    hostname: String? = null,
) {

    interface Listener {
        // all are called on the main thread
        fun onRemoteCommand(command: RemoteCommand)
        fun remoteStatus(): RemoteStatus
        fun onRemoteConnectionChanged()
    }

    /** K4's low latency and high perf Wi-Fi locks, taken together; only called on the main thread. */
    fun interface WifiLocks {
        fun hold(held: Boolean)
    }

    /** K4's NSD registration of the server; only called on the main thread. */
    interface Advertiser {
        fun register(port: Int)
        fun unregister()
    }

    private val http = object : NanoHTTPD(hostname, port) {
        override fun serve(session: IHTTPSession): Response = this@RemoteServer.serve(session)
    }

    // set on the main thread, read on workers' posts, so that nothing a request posted runs after stopServer
    @Volatile
    private var running = false
    private var advertised = false

    // the version is only changed on the main thread, under versionLock so that held requests can wait on it
    private val versionLock = Object()
    private var version = 1L
    private var lastStatus: RemoteStatus? = null
    private var lastSampleTime = 0L
    private val heldCount = AtomicInteger(0)
    private var sampleTimer: Cancelable? = null
    private var releaseWifiTimer: Cancelable? = null
    private var disconnectTimer: Cancelable? = null

    /** Whether an M4 Remote is polling; only changed on the main thread. */
    @Volatile
    var connected = false
        private set

    /** Whether M4 is on screen, K4's foreground; only set on the main thread. Wi-Fi is only kept awake while it is. */
    var inFront = false
        set(value) {
            field = value
            if (!value) {
                relaxWifi()
            }
        }

    val listeningPort: Int get() = http.listeningPort

    val isAlive: Boolean get() = http.isAlive

    fun startServer() = log.trace(TAG, "startServer()") {
        if (running) return@trace
        running = true
        try {
            http.start(SOCKET_READ_TIMEOUT, true)
            advertiser.register(http.listeningPort)
            advertised = true
        } catch (ex: IOException) {
            running = false
            log.w(TAG, "startServer() failed", ex)
        }
    }

    fun stopServer() = log.trace(TAG, "stopServer()") {
        running = false
        if (advertised) {
            advertised = false
            advertiser.unregister()
        }
        http.stop()
        sampleTimer?.cancel()
        sampleTimer = null
        synchronized(versionLock) { versionLock.notifyAll() }
        relaxWifi()
        disconnectTimer?.cancel()
        disconnectTimer = null
        setConnected(false)
    }

    private fun serve(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val code = session.headers[RemoteProtocol.HEADER_CODE.lowercase()]
            ?: session.parameters[RemoteProtocol.PARAM_CODE]?.firstOrNull()
        if (code != pairingCode) {
            return text(NanoHTTPD.Response.Status.UNAUTHORIZED, "Wrong pairing code")
        }
        val uri = session.uri
        val post = session.method == NanoHTTPD.Method.POST
        if (post && uri == RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_DISCONNECT) {
            onMain { disconnectNow() }
            return statusResponse()
        }
        onMain { keepConnected() }
        if (post && uri == RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_WAKE) {
            onMain { keepWifiAwake() }
            return statusResponse()
        }
        if (post && uri == RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_IDLE) {
            onMain { relaxWifi() }
            return statusResponse()
        }
        return when {
            uri == RemoteProtocol.PATH_STATUS -> {
                session.parameters[RemoteProtocol.PARAM_WAIT]?.firstOrNull()?.toLongOrNull()?.let { waitForChange(it) }
                statusResponse()
            }
            post && uri.startsWith(RemoteProtocol.PATH_COMMAND) -> {
                val name = uri.removePrefix(RemoteProtocol.PATH_COMMAND)
                val params = session.parameters
                    .filterKeys { it != RemoteProtocol.PARAM_CODE }
                    .mapValues { it.value.firstOrNull() ?: "" }
                when (val command = RemoteCommand.parse(name, params)) {
                    null -> text(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown command $name")
                    else -> {
                        log.v(TAG, "serve() command = $command")
                        onMain { keepWifiAwake() }
                        onMain { listener.onRemoteCommand(command) }
                        statusResponse()
                    }
                }
            }
            else -> text(NanoHTTPD.Response.Status.NOT_FOUND, "Not found")
        }
    }

    private fun onMain(action: () -> Unit) {
        mainThread.post(0L) {
            if (running) action()
        }
    }

    private fun text(status: NanoHTTPD.Response.Status, message: String) =
        NanoHTTPD.newFixedLengthResponse(status, NanoHTTPD.MIME_PLAINTEXT, message)

    private fun statusResponse(): NanoHTTPD.Response {
        val status = getStatusOnMainThread()
            ?: return text(NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE, "Player busy")
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, MIME_JSON, status.toJson())
    }

    private fun getStatusOnMainThread(): RemoteStatus? {
        val latch = CountDownLatch(1)
        var status: RemoteStatus? = null
        mainThread.post(0L) {
            if (running) status = sampleStatus()
            latch.countDown()
        }
        return when (latch.await(MAIN_THREAD_TIMEOUT, TimeUnit.MILLISECONDS)) {
            true -> status
            false -> null
        }
    }

    // holds the request until the version is no longer the remote's, or STATUS_WAIT_MAX has passed; the hold is
    // timed on the worker's own clock, as the 2 s wait for the main thread is
    private fun waitForChange(remoteVersion: Long) {
        heldCount.incrementAndGet()
        onMain {
            if (sampleTimer == null) {
                sampleTimer = mainThread.post(SAMPLE_INTERVAL) { sampleTick() }
            }
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RemoteProtocol.STATUS_WAIT_MAX)
        synchronized(versionLock) {
            var remaining = deadline - System.nanoTime()
            while (version == remoteVersion && remaining > 0 && running && http.isAlive) {
                TimeUnit.NANOSECONDS.timedWait(versionLock, remaining)
                remaining = deadline - System.nanoTime()
            }
        }
        heldCount.decrementAndGet()
    }

    private fun sampleTick() {
        sampleTimer = null
        if (!running) return
        sampleStatus()
        if (heldCount.get() > 0) {
            sampleTimer = mainThread.post(SAMPLE_INTERVAL) { sampleTick() }
        }
    }

    // on the main thread: a change the remote shows, or a jump of the position from where playing would have taken
    // it (a seek, a stall), is a new version
    private fun sampleStatus(): RemoteStatus {
        val status = listener.remoteStatus()
        val now = clock()
        val previous = lastStatus
        val changed = when (previous) {
            null -> true
            else -> {
                val elapsed = if (previous.playing) ((now - lastSampleTime) * previous.speed).toLong() else 0L
                status.copy(position = 0L) != previous.copy(position = 0L) ||
                    abs(status.position - (previous.position + elapsed)) > POSITION_DRIFT
            }
        }
        lastStatus = status
        lastSampleTime = now
        return synchronized(versionLock) {
            if (changed) {
                version++
                versionLock.notifyAll()
            }
            status.copy(version = version)
        }
    }

    // on the main thread: Wi-Fi power save can add hundreds of milliseconds to incoming packets, so keep Wi-Fi at full
    // power for a while after each command while M4 is on screen, and let it relax otherwise; polls do not count, as
    // a remote keeps polling long after its last command
    private fun keepWifiAwake() {
        releaseWifiTimer?.cancel()
        releaseWifiTimer = null
        if (!inFront) {
            wifiLocks.hold(false)
            return
        }
        wifiLocks.hold(true)
        releaseWifiTimer = mainThread.post(WIFI_LOCK_IDLE_TIMEOUT) {
            releaseWifiTimer = null
            wifiLocks.hold(false)
        }
    }

    private fun relaxWifi() {
        releaseWifiTimer?.cancel()
        releaseWifiTimer = null
        wifiLocks.hold(false)
    }

    // on the main thread: a remote on screen polls at least every SLOW_POLL_INTERVAL, so it counts as connected until
    // it has been quiet for longer than that
    private fun keepConnected() {
        disconnectTimer?.cancel()
        disconnectTimer = mainThread.post(CONNECTED_TIMEOUT) {
            disconnectTimer = null
            setConnected(false)
        }
        setConnected(true)
    }

    private fun disconnectNow() {
        disconnectTimer?.cancel()
        disconnectTimer = null
        setConnected(false)
        relaxWifi()
    }

    private fun setConnected(connected: Boolean) {
        if (connected != this.connected) {
            log.v(TAG, "setConnected() connected = $connected")
            this.connected = connected
            listener.onRemoteConnectionChanged()
        }
    }

    companion object {
        private const val TAG = "RemoteServer"
        const val PREF_ENABLED = "remote_control_enabled"
        const val PREF_PAIRING_CODE = "remote_control_pairing_code"
        const val MAIN_THREAD_TIMEOUT = 2000L
        const val WIFI_LOCK_IDLE_TIMEOUT = 5 * 60 * 1000L
        const val SAMPLE_INTERVAL = 1000L
        const val POSITION_DRIFT = 1500L
        const val CONNECTED_TIMEOUT = 30 * 1000L
        const val SOCKET_READ_TIMEOUT = NanoHTTPD.SOCKET_READ_TIMEOUT
        private const val MIME_JSON = "application/json"

        /** The code M4 Remote must send, made once and kept in [store]. */
        fun pairingCode(store: KeyValueStore, random: Random = SecureRandom()): String {
            store.getString(PREF_PAIRING_CODE)?.takeIf { it.isNotEmpty() }?.let { return it }
            // ASCII digits regardless of locale, so the code matches what is typed on the remote
            val code = String.format(Locale.US, "%06d", random.nextInt(1000000))
            store.edit { putString(PREF_PAIRING_CODE, code) }
            return code
        }
    }
}
