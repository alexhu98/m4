package com.prettygoodcomputing.m4.remote

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assume.assumeTrue

/**
 * Runs a real-phone test only when the run asks for it with `-e realPhone true`, so nightly's emulators skip it,
 * wakes the phone's screen so the Remote can come to the front, and puts back the address and pairing code saved on
 * the phone afterwards.
 */
class RealPhone : PutBackConnection() {

    override fun before() {
        assumeTrue("a real-phone test, run with -e realPhone true", InstrumentationRegistry.getArguments().getString("realPhone") == "true")
        super.before()
        check(settings.pairingCode.isNotEmpty()) { "save the player's pairing code in M4 Remote first" }
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).wakeUp()
    }
}
