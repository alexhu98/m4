package com.prettygoodcomputing.m4.remote

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Row 399 as Android sees it: the Remote's Wi-Fi locks in dumpsys wifi, held in front and face up only. */
@RunWith(AndroidJUnit4::class)
class RealPhoneWifiLocksTest {

    @get:Rule
    val k4 = StubK4()

    @get:Rule
    val phone = RealPhone()

    private var scenario: ActivityScenario<RemoteActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
    }

    private fun locksHeld() = DeviceShell.section(DeviceShell.run("dumpsys wifi"), "Locks held:").any { it.contains(WifiLocks.TAG) }

    @Test
    @Covers(399)
    fun locksAreHeldOnlyInFrontAndFaceUp() {
        // a stub player on the phone, so turning face down blanks no real player and the Remote never searches for K4
        phone.settings.address = k4.address
        val scenario = ActivityScenario.launch(RemoteActivity::class.java).also { scenario = it }
        scenario.waitForLandscape()
        fun covered(): Boolean {
            var covered = false
            scenario.onActivity { covered = it.model.control.covered }
            return covered
        }
        var faceDown = false
        DeviceShell.waitFor("locks held in front, or the phone face down") { locksHeld() || covered().also { faceDown = it } }
        assertFalse("the phone is face down; lay it face up and rerun", faceDown)

        // the phone lies face up on the desk, so its own gravity readings are stopped before faking face down
        scenario.onActivity {
            it.sensors.stop()
            it.model.onGravityChanged(-9.8f)
        }
        DeviceShell.waitFor("locks let go face down") { !locksHeld() }
        scenario.onActivity { it.model.onGravityChanged(9.8f) }
        DeviceShell.waitFor("locks held face up") { locksHeld() }

        scenario.moveToState(Lifecycle.State.CREATED)
        DeviceShell.waitFor("locks let go behind another screen") { !locksHeld() }
    }
}
