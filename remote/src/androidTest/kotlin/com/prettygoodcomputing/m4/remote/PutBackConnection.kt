package com.prettygoodcomputing.m4.remote

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

/** Puts back the address and pairing code saved on the device, written to disk before the test process ends. */
open class PutBackConnection : ExternalResource() {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    val settings = RemoteSettings(context)
    private var address = ""
    private var pairingCode = ""

    override fun before() {
        address = settings.address
        pairingCode = settings.pairingCode
    }

    override fun after() {
        context.getSharedPreferences(RemoteSettings.NAME, Context.MODE_PRIVATE).edit()
            .putString(RemoteSettings.PREF_ADDRESS, address)
            .putString(RemoteSettings.PREF_PAIRING_CODE, pairingCode)
            .commit()
    }
}
