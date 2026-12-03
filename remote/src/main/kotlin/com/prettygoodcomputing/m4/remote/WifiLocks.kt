package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.prettygoodcomputing.m4.core.remote.RemoteControl

/** The Remote's Wi-Fi locks, held while RemoteControl asks for them. */
class WifiLocks(context: Context) : RemoteControl.WifiLocks {

    internal val locks by lazy {
        val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
        getLockModes(Build.VERSION.SDK_INT).mapNotNull { wifiManager?.createWifiLock(it, TAG)?.apply { setReferenceCounted(false) } }
    }

    override fun hold(held: Boolean) {
        when (held) {
            true -> locks.filter { !it.isHeld }.forEach { it.acquire() }
            false -> locks.filter { it.isHeld }.forEach { it.release() }
        }
    }

    companion object {
        const val TAG = "M4Remote"

        @Suppress("DEPRECATION")
        fun getLockModes(sdkInt: Int) = when (sdkInt >= Build.VERSION_CODES.Q) {
            true -> listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WifiManager.WIFI_MODE_FULL_HIGH_PERF)
            false -> listOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
        }
    }
}
