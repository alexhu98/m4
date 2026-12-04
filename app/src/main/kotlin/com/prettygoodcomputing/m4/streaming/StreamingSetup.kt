package com.prettygoodcomputing.m4.streaming

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.prettygoodcomputing.m4.core.streaming.ServerPaths

/** K4's streaming server setting, in the default preferences file under K4's key; empty until it is set. */
class StreamingSetting(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(fileName(context), Context.MODE_PRIVATE)

    fun value(): String = prefs.getString(ServerPaths.KEY, "") ?: ""

    // EditTextPreference's persistString: the text as typed
    fun setValue(value: String) {
        prefs.edit().putString(ServerPaths.KEY, value).apply()
    }

    companion object {
        fun fileName(context: Context): String = "${context.packageName}_preferences"
    }
}

/** K4's App.registerNetworkCallback: the server could be reachable at a different address on the new network. */
object NetworkWatch {
    fun register(context: Context, onChange: () -> Unit) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onChange()
            }

            override fun onLost(network: Network) {
                onChange()
            }
        })
    }
}
