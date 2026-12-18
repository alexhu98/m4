package com.prettygoodcomputing.m4.player

import android.content.Context
import android.content.SharedPreferences
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.core.store.KeyValueStore

/**
 * PlayerService's remote control server: running while Allow remote control is on, started and stopped as the switch
 * changes, until [stop]. Wi-Fi is only kept awake for a command while M4 is [inFront], K4's
 * RemoteControlServer.foreground, which carries over to a server the switch starts later.
 *
 * @param preferences the default preferences file [store] reads, watched for the switch.
 * @param hostname null listens on every interface, as K4 does.
 */
class RemoteHost(
    context: Context,
    private val preferences: SharedPreferences,
    private val store: KeyValueStore,
    private val listener: RemoteServer.Listener,
    private val log: M4Log,
    private val port: Int = M4RemoteService.PORT,
    private val hostname: String? = null,
    private val advertiser: RemoteServer.Advertiser = NsdAdvertiser(context.applicationContext, log),
    private val wifiLocks: RemoteServer.WifiLocks = ServerWifiLocks(context.applicationContext),
) {
    // held as a field because SharedPreferences only keeps a weak reference to the listener
    private val switchListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == RemoteServer.PREF_ENABLED) update()
    }
    private val timers = ClockTimers()
    private var started = false

    var server: RemoteServer? = null
        private set

    var inFront = false
        set(value) {
            field = value
            server?.inFront = value
        }

    fun start() {
        if (started) return
        started = true
        update()
        preferences.registerOnSharedPreferenceChangeListener(switchListener)
    }

    fun stop() {
        started = false
        preferences.unregisterOnSharedPreferenceChangeListener(switchListener)
        server?.stopServer()
        server = null
    }

    // PlayerService.updateRemoteControlServer
    private fun update() {
        if (!started) return
        val enabled = store.getBoolean(RemoteServer.PREF_ENABLED, false)
        log.v(TAG, "update() enabled = $enabled")
        when (enabled) {
            true -> if (server == null) {
                val code = RemoteServer.pairingCode(store)
                server = RemoteServer(code, listener, timers, SystemClock::elapsedRealtime, wifiLocks, advertiser, log, port, hostname)
                    .also {
                        it.inFront = inFront
                        it.startServer()
                    }
            }
            false -> {
                server?.stopServer()
                server = null
            }
        }
    }

    private companion object {
        const val TAG = "RemoteHost"
    }
}

/** RemoteControlServer.registerService and unregisterService: M4 on the network as "M4 <model>". */
private class NsdAdvertiser(private val context: Context, private val log: M4Log) : RemoteServer.Advertiser {
    private val nsdManager by lazy { context.getSystemService(NsdManager::class.java) }
    private var registration: NsdManager.RegistrationListener? = null

    override fun register(port: Int) {
        if (registration != null) return
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = M4RemoteService.serviceName(Build.MODEL)
            serviceType = M4RemoteService.SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = log.v(TAG, "onServiceRegistered() ${serviceInfo.serviceName}")

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) =
                log.v(TAG, "onRegistrationFailed() errorCode = $errorCode")

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = log.v(TAG, "onServiceUnregistered() ${serviceInfo.serviceName}")

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) =
                log.v(TAG, "onUnregistrationFailed() errorCode = $errorCode")
        }
        nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        registration = listener
    }

    override fun unregister() {
        registration?.let {
            try {
                nsdManager.unregisterService(it)
            } catch (ex: IllegalArgumentException) {
                // registration had failed, nothing to unregister
                log.v(TAG, "unregister() $ex")
            }
        }
        registration = null
    }

    private companion object {
        const val TAG = "NsdAdvertiser"
    }
}

/** RemoteControlServer's Wi-Fi locks: low latency, which works only while M4 is on screen, and high perf for phones without it. */
private class ServerWifiLocks(private val context: Context) : RemoteServer.WifiLocks {
    private val locks by lazy {
        val wifiManager = context.getSystemService(WifiManager::class.java)
        lockModes(Build.VERSION.SDK_INT).mapNotNull { wifiManager?.createWifiLock(it, WIFI_LOCK_TAG)?.apply { setReferenceCounted(false) } }
    }

    override fun hold(held: Boolean) {
        when (held) {
            true -> locks.filter { !it.isHeld }.forEach { it.acquire() }
            false -> locks.filter { it.isHeld }.forEach { it.release() }
        }
    }

    @Suppress("DEPRECATION")
    private fun lockModes(sdkInt: Int) = when (sdkInt >= Build.VERSION_CODES.Q) {
        true -> listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WifiManager.WIFI_MODE_FULL_HIGH_PERF)
        false -> listOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
    }
}

// not M4 Remote's "M4Remote", so that each app's lock check on a phone running both finds only its own
internal const val WIFI_LOCK_TAG = "RemoteServer"
