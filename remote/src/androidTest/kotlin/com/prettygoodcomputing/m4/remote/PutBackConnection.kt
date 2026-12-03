package com.prettygoodcomputing.m4.remote

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

/** Puts back the address and pairing code saved on the device after each test. */
open class PutBackConnection : ExternalResource() {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = context.getSharedPreferences(RemoteSettings.NAME, Context.MODE_PRIVATE)
    val settings = RemoteSettings(context)
    private var address: String? = null
    private var pairingCode: String? = null

    override fun before() {
        address = prefs.getString(RemoteSettings.PREF_ADDRESS, null)
        pairingCode = prefs.getString(RemoteSettings.PREF_PAIRING_CODE, null)
    }

    override fun after() {
        val written = prefs.edit()
            .putString(RemoteSettings.PREF_ADDRESS, address)
            .putString(RemoteSettings.PREF_PAIRING_CODE, pairingCode)
            .commit()
        check(written) { "the saved address and pairing code were not written back to disk" }
    }
}
