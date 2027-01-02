package com.prettygoodcomputing.m4.remote

import android.app.KeyguardManager
import android.graphics.Rect
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Remote's window on an emulator, connected to a stub player. */
@RunWith(AndroidJUnit4::class)
class RemoteWindowTest {

    @get:Rule
    val k4 = StubK4()

    @get:Rule
    val connection = PutBackConnection()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var scenario: ActivityScenario<RemoteActivity>? = null

    @Before
    fun setUp() {
        RemoteSettings(context).apply {
            address = k4.address
            pairingCode = "123456"
        }
        DeviceShell.markFullScreenHintSeen()
        device.wakeUp()
        DeviceShell.run("wm dismiss-keyguard")
    }

    @After
    fun tearDown() {
        scenario?.close()
        device.wakeUp()
        DeviceShell.run("wm dismiss-keyguard")
    }

    private fun launch() = ActivityScenario.launch(RemoteActivity::class.java).also {
        scenario = it
        it.waitForLandscape()
    }

    private fun <T> ActivityScenario<RemoteActivity>.read(block: (RemoteActivity) -> T): T {
        var value: T? = null
        onActivity { value = block(it) }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun keepsScreenOn(activity: RemoteActivity) =
        activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    // the window manager holds the screen awake for every visible window that asks to keep it on
    private fun screenHeldOn() = DeviceShell.section(DeviceShell.run("dumpsys power"), "Wake Locks:").any {
        it.contains("SCREEN_BRIGHT_WAKE_LOCK") && it.contains("'WindowManager")
    }

    private fun gravitySensorListening() = DeviceShell.activeSensorConnections().contains(context.packageName)

    @Test
    @Covers(342)
    fun showsOverTheLockScreen() {
        val lockScreenWasOff = DeviceShell.run("locksettings get-disabled").trim() == "true"
        DeviceShell.run("locksettings set-disabled false")
        val failure = runCatching { showsOverTheLockScreenOnceLocked() }.exceptionOrNull()
        try {
            unlockThroughTheRemote()
        }
        catch (e: Throwable) {
            if (failure == null) throw e
            failure.addSuppressed(e)
        }
        finally {
            DeviceShell.run("locksettings set-disabled $lockScreenWasOff")
        }
        failure?.let { throw it }
    }

    private fun unlockThroughTheRemote() {
        val scenario = scenario ?: return
        if (!keyguard.isKeyguardLocked || keyguard.isKeyguardSecure) return
        scenario.onActivity { keyguard.requestDismissKeyguard(it, null) }
        DeviceShell.waitFor("lock screen gone") { !keyguard.isKeyguardLocked }
    }

    private fun showsOverTheLockScreenOnceLocked() {
        launch()
        device.sleep()
        DeviceShell.waitFor("screen off") { !device.isScreenOn }
        device.wakeUp()
        DeviceShell.waitFor("lock screen up") { keyguard.isKeyguardLocked }
        assertRemoteShows()
        DeviceShell.waitFor("Remote resumed") { scenario!!.state == Lifecycle.State.RESUMED }
        assertTrue("still locked", keyguard.isKeyguardLocked)
    }

    private fun assertRemoteShows() {
        if (device.wait(Until.hasObject(By.pkg(context.packageName)), TIMEOUT)) return
        val seen = accessibilityWindows()
        val cleared = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && instrumentation.uiAutomation.clearCache()
        val seenAgain = accessibilityWindows()
        val window = DeviceShell.run("dumpsys window").lines()
        val input = DeviceShell.run("dumpsys input").lines()
        val details = window.filter { WINDOW_STATE.containsMatchIn(it) } + input.filter { INPUT_WINDOW.containsMatchIn(it) }
        fail(
            "UiAutomator found nothing visible of the Remote: $seen; ${if (cleared) "uncached" else "again"}: $seenAgain\n" +
                details.joinToString("\n") { it.trim().take(DUMP_LINE_LENGTH) },
        )
    }

    private fun accessibilityWindows(): String {
        val active = packageAndVisibility(instrumentation.uiAutomation.rootInActiveWindow)
        val windows = instrumentation.uiAutomation.windows.map { window ->
            val bounds = Rect().also(window::getBoundsInScreen)
            "${window.title} ${packageAndVisibility(window.root)} ${bounds.toShortString()}"
        }
        return "active $active, windows $windows"
    }

    private fun packageAndVisibility(root: AccessibilityNodeInfo?) = "${root?.packageName} visible=${root?.isVisibleToUser}"

    @Test
    @Covers(343)
    fun brightnessIsForcedToOnePercent() {
        assertEquals(0.01f, launch().read { it.window.attributes.screenBrightness }, 0f)
    }

    @Test
    @Covers(396)
    fun screenStaysOnUntilIdle() {
        val scenario = launch()
        assertFalse(scenario.read { it.model.control.idle })
        assertTrue(scenario.read(::keepsScreenOn))
        DeviceShell.waitFor("screen held on") { screenHeldOn() }

        DeviceShell.waitFor("screen let go") {
            val keptOnWhenIdle = scenario.read {
                it.model.onIdleChanged(true)
                keepsScreenOn(it)
            }
            assertFalse(keptOnWhenIdle)
            !screenHeldOn()
        }

        scenario.onActivity { it.model.onIdleChanged(false) }
        assertTrue(scenario.read(::keepsScreenOn))
        DeviceShell.waitFor("screen held on again") { screenHeldOn() }
    }

    @Test
    @Covers(400)
    fun gravitySensorListensOnlyInFront() {
        val scenario = launch()
        DeviceShell.waitFor("sensor on in front") { gravitySensorListening() }
        scenario.moveToState(Lifecycle.State.STARTED)
        DeviceShell.waitFor("sensor off behind another screen") { !gravitySensorListening() }
        scenario.moveToState(Lifecycle.State.RESUMED)
        DeviceShell.waitFor("sensor on in front again") { gravitySensorListening() }
    }

    companion object {
        const val TIMEOUT = 10000L
        private const val DUMP_LINE_LENGTH = 600
        private val WINDOW_STATE = Regex("^\\s*Window #\\d+ Window\\{|mCurrentFocus=|mFocusedApp=|isOnScreen=|isKeyguardShowing=|mKeyguardOccluded=|screenState=")
        private val INPUT_WINDOW = Regex("^\\s*\\d+: name='?(?:Window\\{)?[0-9a-f]+ ")
    }
}
