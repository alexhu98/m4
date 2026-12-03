package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.prettygoodcomputing.m4.core.remote.RemoteControl
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import java.net.InetAddress

/**
 * Finds K4's remote control server on the local network via DNS-SD.
 * NsdManager calls back on its own thread, so every callback hops to the main thread, where onServerFound is called.
 */
class NsdDiscovery(
    private val nsd: Nsd,
    private val handler: Handler = Handler(Looper.getMainLooper()),
    private val onServerFound: (String) -> Unit,
) : RemoteControl.Discovery {

    /** The NsdManager calls discovery makes. */
    interface Nsd {
        fun discover(listener: NsdManager.DiscoveryListener)
        fun stop(listener: NsdManager.DiscoveryListener)
        fun resolve(serviceInfo: NsdServiceInfo, listener: NsdManager.ResolveListener)
    }

    class SystemNsd(context: Context) : Nsd {
        private val nsdManager = context.applicationContext.getSystemService(NsdManager::class.java)

        override fun discover(listener: NsdManager.DiscoveryListener) {
            nsdManager?.discoverServices(RemoteProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }

        override fun stop(listener: NsdManager.DiscoveryListener) {
            nsdManager?.stopServiceDiscovery(listener)
        }

        @Suppress("DEPRECATION")
        override fun resolve(serviceInfo: NsdServiceInfo, listener: NsdManager.ResolveListener) {
            nsdManager?.resolveService(serviceInfo, listener)
        }
    }

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var resolving = false
    private val found = ArrayDeque<NsdServiceInfo>()

    override fun isRunning() = discoveryListener != null

    override fun start() {
        if (discoveryListener == null) {
            Log.v(TAG, "start()")
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}

                override fun onDiscoveryStopped(serviceType: String) {}

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.v(TAG, "onStartDiscoveryFailed() errorCode = $errorCode")
                    handler.post {
                        if (discoveryListener === this) {
                            discoveryListener = null
                        }
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    Log.v(TAG, "onServiceFound() ${serviceInfo.serviceName}")
                    handler.post {
                        if (discoveryListener === this) {
                            found.addLast(serviceInfo)
                            resolveNext()
                        }
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            }
            discoveryListener = listener
            nsd.discover(listener)
        }
    }

    override fun stop() {
        discoveryListener?.let {
            Log.v(TAG, "stop()")
            try {
                nsd.stop(it)
            }
            catch (ex: IllegalArgumentException) {
                // discovery had failed to start, nothing to stop
            }
        }
        discoveryListener = null
        found.clear()
    }

    private fun resolveNext() {
        // NsdManager on older Android versions can only resolve one service at a time
        if (resolving || discoveryListener == null) {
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
                        discoveryListener != null -> onServerFound(address)
                    }
                }
            }
        })
    }

    companion object {
        const val TAG = "NsdDiscovery"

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
