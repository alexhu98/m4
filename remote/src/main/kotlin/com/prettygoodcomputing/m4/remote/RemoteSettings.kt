package com.prettygoodcomputing.m4.remote

import android.content.Context
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** M4 Remote's own settings, apart from K4 Remote's: the player's address, its pairing code and pause_when_idle. */
class RemoteSettings(context: Context) {

    private val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var address by string(PREF_ADDRESS)
    var pairingCode by string(PREF_PAIRING_CODE)
    var pauseWhenIdle by boolean(PREF_PAUSE_WHEN_IDLE, false)

    private fun string(key: String) = object : ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = prefs.getString(key, "") ?: ""
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) = prefs.edit().putString(key, value).apply()
    }

    private fun boolean(key: String, default: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = prefs.getBoolean(key, default)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    }

    companion object {
        const val NAME = "remote"
        const val PREF_ADDRESS = "address"
        const val PREF_PAIRING_CODE = "pairing_code"
        const val PREF_PAUSE_WHEN_IDLE = "pause_when_idle"
        const val PAIRING_CODE_LENGTH = 6

        // K4's pairing code goes into a header, which takes ASCII only, so other scripts' digits are left out too
        fun filterPairingCode(text: String) = text.filter { it in '0'..'9' }.take(PAIRING_CODE_LENGTH)

        fun normalizeAddress(address: String) = when (address.isEmpty() || address.contains(":")) {
            true -> address
            false -> "$address:${RemoteProtocol.DEFAULT_PORT}"
        }
    }
}
