package com.prettygoodcomputing.m4.player

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.testing.Covers
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The brightness swipes on a device, writing the system's screen brightness: on the list's toolbar sideways, and on the
 * player's right strip up or down, only from 08:00 to 21:59 (the hour set by the test). "Modify system settings" is
 * granted here through app ops, so no swipe opens the page asking for it, except in the one test that takes it away
 * (P3-D06, P3-D141); the brightness, its mode, the access and the long press's time, 10 s here from Android 10 on, are
 * put back after.
 */
@RunWith(AndroidJUnit4::class)
class ScreenBrightnessTest {
    private val device = DeviceSupport()
    private val packageName = device.context.packageName
    private var brightness = ""
    private var mode = ""
    private var access = ""
    private var longPressTimeout: String? = null

    @Before
    fun grantWriteSettings() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
        brightness = device.shell("settings get system screen_brightness").trim()
        mode = device.shell("settings get system screen_brightness_mode").trim()
        access = writeSettingsAccess()
        device.shell("settings put system screen_brightness_mode 0")
        device.shell("appops set $packageName WRITE_SETTINGS allow")
        lengthenLongPress()
    }

    @After
    fun putBack() {
        try {
            device.stopServiceAndDeleteClips()
        } finally {
            if (access.isNotEmpty()) device.shell("appops set $packageName WRITE_SETTINGS $access")
            if (brightness.toIntOrNull() != null) device.shell("settings put system screen_brightness $brightness")
            if (mode.toIntOrNull() != null) device.shell("settings put system screen_brightness_mode $mode")
            putBackLongPress()
        }
    }

    private fun lengthenLongPress() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        longPressTimeout = device.shell("settings get secure $LONG_PRESS_TIMEOUT").trim()
        device.shell("settings put secure $LONG_PRESS_TIMEOUT $LONG_PRESS_MILLIS")
        device.waitFor("the long press timeout", { "${ViewConfiguration.getLongPressTimeout()}" }) {
            ViewConfiguration.getLongPressTimeout() == LONG_PRESS_MILLIS
        }
    }

    private fun putBackLongPress() {
        val found = (longPressTimeout ?: return).toIntOrNull()?.takeUnless { it == LONG_PRESS_MILLIS }
        device.shell(if (found == null) "settings delete secure $LONG_PRESS_TIMEOUT" else "settings put secure $LONG_PRESS_TIMEOUT $found")
        device.waitFor("the long press timeout put back", { "${ViewConfiguration.getLongPressTimeout()}" }) {
            ViewConfiguration.getLongPressTimeout() != LONG_PRESS_MILLIS
        }
    }

    private fun writeSettingsAccess(): String {
        val found = device.shell("appops get $packageName WRITE_SETTINGS").lines()
            .firstOrNull { it.trim().startsWith("WRITE_SETTINGS:") }
            ?.substringAfter(":")?.substringBefore(";")?.trim()
        return found.takeIf { it in APP_OP_MODES } ?: "default"
    }

    private fun setBrightness(level: Int) {
        device.shell("settings put system screen_brightness $level")
        waitForBrightness(level)
    }

    private fun waitForLandscape(activity: Activity) = device.waitFor("landscape") {
        activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    private fun readBrightness(): Int? = device.shell("settings get system screen_brightness").trim().toIntOrNull()

    private fun waitForBrightness(level: Int) =
        device.waitFor("brightness $level", { "brightness ${readBrightness()}" }) { readBrightness() == level }

    // a point in the window's content area, dp from its top left inside the system bars and cutout, in screen px
    private fun contentPointOnMain(activity: Activity, xDp: Float, yDp: Float): Pair<Int, Int>? {
        val decor = activity.window.decorView
        val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val insets = ViewCompat.getRootWindowInsets(decor)?.getInsets(types) ?: return null
        val location = IntArray(2).also(decor::getLocationOnScreen)
        val density = activity.resources.displayMetrics.density
        return (location[0] + insets.left + xDp * density).toInt() to (location[1] + insets.top + yDp * density).toInt()
    }

    private fun steadyMenuIcon(ui: UiDevice): Rect {
        val icon = By.pkg(packageName).desc(device.context.getString(R.string.navigation_drawer_open))
        var last: Rect? = null
        var since = 0L
        val end = SystemClock.elapsedRealtime() + DeviceSupport.TIMEOUT_MS
        while (true) {
            val now = try {
                ui.findObject(icon)?.visibleBounds
            } catch (_: StaleObjectException) {
                null
            }
            val time = SystemClock.elapsedRealtime()
            if (now == null || now != last) {
                last = now
                since = time
            }
            if (now != null && time - since >= STEADY_MILLIS) return now
            if (time >= end) throw AssertionError("timed out waiting for the drawer icon to stay put for $STEADY_MILLIS ms, at $last")
            SystemClock.sleep(100)
        }
    }

    private fun screenState(activity: MainActivity, points: List<Pair<Int, Int>>): String {
        val m4 = device.onMain {
            val decor = activity.window.decorView
            val root = generateSequence(listOf(decor)) { level ->
                level.flatMap { (it as? ViewGroup)?.children?.toList().orEmpty() }.ifEmpty { null }
            }.flatten().filterIsInstance<ViewRootForTest>().firstOrNull()
            val view = root?.view
            val nodes = root?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false).orEmpty().mapNotNull { node ->
                val label = listOfNotNull(
                    node.config.getOrNull(SemanticsProperties.TestTag),
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
                    node.config.getOrNull(SemanticsProperties.Text)?.joinToString(),
                ).joinToString(" ").ifEmpty { null } ?: return@mapNotNull null
                "$label ${node.boundsInWindow} alpha ${node.computeEffectiveAlpha()}"
            }
            "player shown ${activity.playerShown}, selecting ${activity.list.selecting}, ${activity.lifecycle.currentState}, " +
                "orientation ${activity.resources.configuration.orientation}, decor ${decor.width} x ${decor.height} at " +
                "${IntArray(2).also(decor::getLocationOnScreen).toList()}, compose view ${view?.viewState()}, " +
                "${nodes.size} labelled nodes ${nodes.take(MAX_NODES)}"
        }
        val automation = device.instrumentation.uiAutomation
        val windows = automation.windows.joinToString("; ") { window ->
            "${window.type} ${window.title} ${window.root?.packageName} active ${window.isActive} focused " +
                "${window.isFocused} layer ${window.layer} ${Rect().also(window::getBoundsInScreen)}"
        }
        val shot = automation.takeScreenshot()
        val colours = points.joinToString { (x, y) ->
            "$x, $y " + (shot?.takeIf { x in 0 until it.width && y in 0 until it.height }
                ?.let { "#%08x".format(it.getPixel(x, y)) } ?: "outside")
        }
        return "M4: $m4; accessibility windows: $windows; active root ${automation.rootInActiveWindow?.packageName}; " +
            "screenshot ${shot?.width} x ${shot?.height}, colours at $colours"
    }

    private fun View.viewState() =
        "${width} x $height laid out $isLaidOut layout requested $isLayoutRequested shown $isShown alpha $alpha " +
            "translation $translationX, $translationY attached $isAttachedToWindow"

    // a straight swipe whose touches are timed 10 ms apart over 100 ms, so its speed doesn't depend on how fast the
    // emulator takes them, as UiDevice.swipe's does; whether each touch was injected, and when its injection ended in ms
    // from the swipe's start
    private fun swipe(from: Pair<Int, Int>, to: Pair<Int, Int>): List<String> {
        val down = SystemClock.uptimeMillis()
        val injected = mutableListOf<String>()
        fun touch(action: Int, step: Int) {
            val x = from.first + (to.first - from.first) * step / SWIPE_STEPS.toFloat()
            val y = from.second + (to.second - from.second) * step / SWIPE_STEPS.toFloat()
            val event = MotionEvent.obtain(down, down + step * STEP_MILLIS, action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            val taken = device.instrumentation.uiAutomation.injectInputEvent(event, true)
            injected += "$taken +${SystemClock.uptimeMillis() - down}"
            event.recycle()
            SystemClock.sleep(STEP_MILLIS)
        }
        touch(MotionEvent.ACTION_DOWN, 0)
        for (step in 1..SWIPE_STEPS) touch(MotionEvent.ACTION_MOVE, step)
        touch(MotionEvent.ACTION_UP, SWIPE_STEPS)
        Log.i(TAG, "swipe injected $injected")
        return injected
    }

    private class HandedTouches(window: Window) {
        private val handed = CopyOnWriteArrayList<String>()

        init {
            val activity = window.callback
            window.callback = Proxy.newProxyInstance(
                Window.Callback::class.java.classLoader,
                arrayOf(Window.Callback::class.java),
            ) { _, method, args ->
                val touch = (args?.singleOrNull() as? MotionEvent)?.takeIf { method.name == "dispatchTouchEvent" }?.let {
                    "${MotionEvent.actionToString(it.actionMasked)} (${it.rawX.toInt()}, ${it.rawY.toInt()}) handed " +
                        "+${SystemClock.uptimeMillis() - it.downTime} stamped +${it.eventTime - it.downTime}" +
                        " batched ${it.historySize}"
                }
                val result = try {
                    method.invoke(activity, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
                if (touch != null) handed += "$touch taken $result"
                result
            } as Window.Callback
        }

        override fun toString() = handed.ifEmpty { listOf("none") }.joinToString("; ")
    }

    @Test
    @Covers(28)
    fun aSwipeOnTheListsToolbarStepsTheBrightnessFrom8To21() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.brightness.hourOfDay = { 12 } }
            waitForLandscape(activity)
            device.waitFor("the list to take the swipe", { "${activity.lifecycle.currentState}" }) { activity.hasWindowFocus() }
            device.instrumentation.waitForIdleSync()
            setBrightness(102)
            // 100 dp into the toolbar where Compose put it, past the drawer's 56 dp button, whose icon is in its middle,
            // and halfway down the 48 dp toolbar, as the icon is
            val density = device.context.resources.displayMetrics.density
            val icon = try {
                steadyMenuIcon(UiDevice.getInstance(device.instrumentation))
            } catch (e: AssertionError) {
                val insetsStart = device.onMain { contentPointOnMain(activity, 100f, 24f) }
                val iconCentre = device.onMain { contentPointOnMain(activity, 28f, 24f) }
                throw AssertionError("${e.message}; ${screenState(activity, listOfNotNull(iconCentre, insetsStart))}", e)
            }
            val start = (icon.centerX() + 72 * density).toInt() to icon.centerY()
            val right = (icon.centerX() + 222 * density).toInt() to icon.centerY()
            val handed = device.onMain { HandedTouches(activity.window) }
            val injected = swipe(start, right)
            val inputAfterSwipe = device.inputDispatcherState()
            device.waitFor("brightness 204", {
                "brightness ${readBrightness()}, swiped from $start, the drawer icon then at $icon, window focus " +
                    "${activity.hasWindowFocus()}, finishing ${activity.isFinishing}, " +
                    "can write ${Settings.System.canWrite(activity)}, injected $injected, handed $handed, " +
                    "after the swipe $inputAfterSwipe"
            }) { readBrightness() == 204 }
            swipe(right, start)
            waitForBrightness(102)
            swipe(right, start)
            waitForBrightness(26)

            device.onMain { activity.brightness.hourOfDay = { 22 } }
            swipe(start, right)
            Thread.sleep(SETTLE_MILLIS)
            assertEquals("not written at 22:00", 26, readBrightness())
            device.onMain { activity.brightness.hourOfDay = { 7 } }
            swipe(start, right)
            Thread.sleep(SETTLE_MILLIS)
            assertEquals("not written at 07:00", 26, readBrightness())
            assertFalse("a swipe is no tap", device.onMain { activity.isFinishing })
        }
    }

    @Test
    @Covers(162)
    fun aSwipeUpOrDownOnThePlayersRightStripStepsTheBrightnessAndAt13GoesBackTo26() {
        val clip = device.clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.brightness.hourOfDay = { 21 } }
            device.onMain { activity.play(clip, listOf(clip)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            waitForLandscape(activity)
            device.waitFor("the system bars to hide") {
                !device.statusBarShown(activity) && !device.navigationBarShown(activity)
            }
            setBrightness(13)
            // 15 dp inside the 30 dp right strip, from 70% of the height to 10%, clear of the seek bar's strip
            val (width, height) = device.onMain { activity.window.decorView.let { it.width to it.height } }
            val location = device.onMain { IntArray(2).also(activity.window.decorView::getLocationOnScreen) }
            val density = device.onMain { activity.resources.displayMetrics.density }
            val x = location[0] + width - (15 * density).toInt()
            val low = x to location[1] + height * 7 / 10
            val high = x to location[1] + height / 10
            swipe(high, low)
            waitForBrightness(26)
            swipe(low, high)
            waitForBrightness(102)
            swipe(low, high)
            waitForBrightness(204)
            swipe(high, low)
            waitForBrightness(102)

            device.onMain { activity.brightness.hourOfDay = { 23 } }
            swipe(low, high)
            Thread.sleep(SETTLE_MILLIS)
            assertEquals("not written at 23:00", 102, readBrightness())
            assertTrue("the player stays open", device.onMain { activity.playerShown })
        }
    }

    @Test
    @Covers(162)
    fun withoutAccessThePlayersSwipeOpensTheAccessPageAndClosesM4() {
        device.shell("appops set $packageName WRITE_SETTINGS deny")
        SystemBrightness.askedForAccess.set(false)
        val clip = device.clip("silence-1min.mp4", "long.mp4")
        val ui = UiDevice.getInstance(device.instrumentation)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                scenario.onActivity { activity = it }
                device.onMain { activity.brightness.hourOfDay = { 12 } }
                device.onMain { activity.play(clip, listOf(clip)) }
                device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                    activity.playback.controller?.isPlaying == true
                }
                waitForLandscape(activity)
                device.waitFor("the system bars to hide") {
                    !device.statusBarShown(activity) && !device.navigationBarShown(activity)
                }
                setBrightness(102)
                val (width, height) = device.onMain { activity.window.decorView.let { it.width to it.height } }
                val location = device.onMain { IntArray(2).also(activity.window.decorView::getLocationOnScreen) }
                val density = device.onMain { activity.resources.displayMetrics.density }
                val x = location[0] + width - (15 * density).toInt()
                val handed = device.onMain { HandedTouches(activity.window) }
                val injected = swipe(x to location[1] + height * 7 / 10, x to location[1] + height / 10)
                val opened = ui.wait(Until.hasObject(By.pkg(SETTINGS_PACKAGE)), PAGE_TIMEOUT_MS)
                assertTrue("the access page opens: injected $injected, handed $handed", opened)
                device.waitFor("M4 to close") { activity.isFinishing || activity.isDestroyed }
                assertFalse("the player closed", device.onMain { activity.playerShown })
                device.waitFor("the service to shut") { !device.serviceRunning() }
                assertEquals("nothing written", 102, readBrightness())
                assertTrue("the page stays after M4 closes", ui.hasObject(By.pkg(SETTINGS_PACKAGE)))
            }
        } finally {
            ui.pressHome()
            ui.wait(Until.gone(By.pkg(SETTINGS_PACKAGE)), PAGE_TIMEOUT_MS)
            SystemBrightness.askedForAccess.set(false)
        }
    }

    private companion object {
        const val TAG = "ScreenBrightnessTest"
        const val LONG_PRESS_TIMEOUT = "long_press_timeout"
        const val LONG_PRESS_MILLIS = 10_000
        const val SWIPE_STEPS = 10
        const val STEP_MILLIS = 10L
        const val SETTLE_MILLIS = 1_000L
        const val STEADY_MILLIS = 500L
        const val MAX_NODES = 40
        const val SETTINGS_PACKAGE = "com.android.settings"
        const val PAGE_TIMEOUT_MS = 10_000L
        val APP_OP_MODES = setOf("allow", "ignore", "deny", "default", "foreground")
    }
}
