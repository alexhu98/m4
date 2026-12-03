package com.prettygoodcomputing.m4.remote

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.rules.ExternalResource

/**
 * Runs a real-phone test only when the run asks for it with `-e realPhone true`, so nightly's emulators skip it,
 * and puts back the address and pairing code saved on the phone afterwards.
 */
class RealPhone : ExternalResource() {

    val settings = RemoteSettings(InstrumentationRegistry.getInstrumentation().targetContext)
    private var address = ""
    private var pairingCode = ""

    override fun before() {
        assumeTrue("a real-phone test, run with -e realPhone true", InstrumentationRegistry.getArguments().getString("realPhone") == "true")
        address = settings.address
        pairingCode = settings.pairingCode
        check(pairingCode.isNotEmpty()) { "save K4's pairing code in M4 Remote first" }
    }

    override fun after() {
        settings.address = address
        settings.pairingCode = pairingCode
    }
}
