package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.core.remote.RemoteControl
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import java.net.InetAddress

/**
 * Finds K4's or M4's remote control server on the local network via DNS-SD, one search per service type, as NsdManager
 * takes one type per search; the first resolved of either is reported.
 * NsdManager calls back on its own thread, so every callback hops to the main thread, where onServerFound is called.
 */
class NsdDiscovery(
    private val nsd: Nsd,
    private val handler: Handler = Handler(Looper.getMainLooper()),
    private val onServerFound: (String) -> Unit,
) : RemoteControl.Discovery {

    /** The NsdManager calls discovery makes. */
    interface Nsd {
        fun discover(serviceType: String, listener: NsdManager.DiscoveryListener)
        fun stop(listener: NsdManager.DiscoveryListener)
        fun resolve(serviceInfo: NsdServiceInfo, listener: NsdManager.ResolveListener)
    }

    class SystemNsd(context: Context) : Nsd {
        private val nsdManager = context.applicationContext.getSystemService(NsdManager::class.java)

        override fun discover(serviceType: String, listener: NsdManager.DiscoveryListener) {
            nsdManager?.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }

        override fun stop(listener: NsdManager.DiscoveryListener) {
            nsdManager?.stopServiceDiscovery(listener)
        }

        @Suppress("DEPRECATION")
        override fun resolve(serviceInfo: NsdServiceInfo, listener: NsdManager.ResolveListener) {
            nsdManager?.resolveService(serviceInfo, listener)
        }
    }

    private val discoveryListeners = mutableMapOf<String, NsdManager.DiscoveryListener>()
    private var resolving = false
    private val found = ArrayDeque<NsdServiceInfo>()

    override fun isRunning() = discoveryListeners.size == SERVICE_TYPES.size

    fun isSearching() = discoveryListeners.isNotEmpty()

    override fun start() {
        for (type in SERVICE_TYPES) {
            if (type !in discoveryListeners) {
                start(type)
            }
        }
    }

    private fun start(type: String) {
        Log.v(TAG, "start() $type")
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.v(TAG, "onStartDiscoveryFailed() $type errorCode = $errorCode")
                handler.post {
                    if (discoveryListeners[type] === this) {
                        discoveryListeners.remove(type)
                    }
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.v(TAG, "onServiceFound() ${serviceInfo.serviceName}")
                handler.post {
                    if (discoveryListeners[type] === this) {
                        found.addLast(serviceInfo)
                        resolveNext()
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }
        discoveryListeners[type] = listener
        nsd.discover(type, listener)
    }

    override fun stop() {
        if (isSearching()) {
            Log.v(TAG, "stop()")
        }
        for (listener in discoveryListeners.values) {
            try {
                nsd.stop(listener)
            }
            catch (ex: IllegalArgumentException) {
                // discovery had failed to start, nothing to stop
            }
        }
        discoveryListeners.clear()
        found.clear()
    }

    private fun resolveNext() {
        // NsdManager on older Android versions can only resolve one service at a time
        if (resolving || !isSearching()) {
            return
        }
        val serviceInfo = found.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolve(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.v(TAG, "onResolveFailed() errorCode = $errorCode")
                handler.post {
                    resolving = false
                    resolveNext()
                }
            }

            @Suppress("DEPRECATION")
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val address = formatAddress(serviceInfo.host, serviceInfo.port)
                Log.v(TAG, "onServiceResolved() ${serviceInfo.serviceName} $address")
                handler.post {
                    resolving = false
                    when {
                        address == null -> resolveNext()
                        isSearching() -> onServerFound(address)
                    }
                }
            }
        })
    }

    companion object {
        const val TAG = "NsdDiscovery"
        val SERVICE_TYPES = listOf(RemoteProtocol.SERVICE_TYPE, M4RemoteService.SERVICE_TYPE)

        fun formatAddress(host: InetAddress?, port: Int): String? {
            val hostAddress = host?.hostAddress ?: return null
            return when {
                hostAddress.contains("%") -> null
                hostAddress.contains(":") -> "[$hostAddress]:$port"
                else -> "$hostAddress:$port"
            }
        }
    }
}
