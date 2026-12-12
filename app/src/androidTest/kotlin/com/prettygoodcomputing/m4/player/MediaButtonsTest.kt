package com.prettygoodcomputing.m4.player

import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.UiDevice
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.testing.Covers
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Media keys pressed on a device while M4 is in front, as a wired headset or keyboard sends them: in the player they
 * reach the session, where Next seeks forward, Previous seeks back and fast forward plays the next file; in the list
 * the screen takes them, nothing plays, and Stop closes M4. A Play that Android sends M4's media button receiver, as
 * it does once M4's session is gone, goes through the service to the started list, and with no screen started it
 * starts nothing. The clips are a minute of silence.
 */
@RunWith(AndroidJUnit4::class)
class MediaButtonsTest {
    private val device = DeviceSupport()
    private val keys = UiDevice.getInstance(device.instrumentation)

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun stopServiceAndDeleteClips() = device.stopServiceAndDeleteClips()

    // on the main thread
    private fun position(activity: MainActivity): Long = activity.playback.controller?.currentPosition ?: 0L

    @Test
    @Covers(251)
    fun inThePlayerNextSeeksForwardPreviousSeeksBackAndFastForwardPlaysTheNextFile() {
        val first = device.clip("silence-1min.mp4", "first.mp4")
        val second = device.clip("silence-1min.mp4", "second.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(first, listOf(first, second)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }

            val readAt = SystemClock.elapsedRealtime()
            val start = device.onMain { position(activity) }
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_NEXT)
            device.waitFor("a seek forward", { "at ${position(activity)} from $start" }) {
                position(activity) >= start + SEEK_FORWARD_AT_LEAST
            }
            assertTrue("a seek, not playback", SystemClock.elapsedRealtime() - readAt < SEEK_FORWARD_AT_LEAST / 2)
            assertEquals(first, device.onMain { activity.playback.url })

            val forward = device.onMain { position(activity) }
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            device.waitFor("a seek back", { "at ${position(activity)} from $forward" }) {
                position(activity) <= forward - SEEK_BACK_AT_LEAST
            }
            assertEquals(first, device.onMain { activity.playback.url })

            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            device.waitFor("the next file", { activity.playback.url }) { activity.playback.url == second }
            assertFalse("the player still shows", device.onMain { !activity.playerShown || activity.isFinishing })
        }
    }

    @Test
    @Covers(251)
    fun inTheListNextDoesNothingAndStopClosesM4() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            lateinit var changes: FocusChanges
            scenario.onActivity {
                activity = it
                changes = FocusChanges(it)
            }
            device.waitFor("the list to take the keys", { "${listState(activity)}, since launch: $changes" }) {
                activity.hasWindowFocus()
            }
            val handed = device.onMain { HandedKeys(activity) }
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_NEXT)
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_PAUSE)
            device.instrumentation.waitForIdleSync()
            assertFalse("M4 stays open", device.onMain { activity.isFinishing || activity.playerShown })
            assertNull("nothing plays", device.playingNotification())

            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_STOP)
            device.waitFor("M4 to close", { "${listState(activity)}, keys handed: $handed, since launch: $changes" }) {
                activity.isFinishing || activity.isDestroyed
            }
        }
    }

    // what Android sends M4's media button receiver for a headset key while M4's session isn't active
    private fun pressThroughTheReceiver(keyCode: Int) {
        device.context.sendBroadcast(
            Intent(Intent.ACTION_MEDIA_BUTTON)
                .setComponent(ComponentName(device.context, MediaButtonsReceiver::class.java))
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode)),
        )
    }

    @Test
    @Covers(264)
    fun aPlayThroughTheMediaButtonReceiverReachesTheListAndWithM4ClosedStartsNothing() {
        SystemClock.sleep((BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        assertFalse("past the Bluetooth guard's first 120 s after boot", M4Application.bluetoothPlayGuard.blocksPlay())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.waitFor("the idle notification in the foreground", { "running ${device.serviceRunning()}" }) {
                device.serviceInForeground() && device.idleNotification() != null
            }
            val plays = AtomicInteger()
            val screen = device.onMain { PlaybackService.screen!! }
            device.onMain {
                PlaybackService.screen = object : PlaybackService.Screen {
                    override fun sessionStopped() = screen.sessionStopped()

                    override fun play() {
                        plays.incrementAndGet()
                        screen.play()
                    }
                }
            }
            try {
                pressThroughTheReceiver(KeyEvent.KEYCODE_MEDIA_PLAY)
                device.waitFor("the Play to reach the list", { "${plays.get()} reached it" }) { plays.get() == 1 }
            } finally {
                device.onMain { PlaybackService.screen = screen }
            }

            device.onMain { activity.exitFromDrawer() }
            device.waitFor("the service to stop") { !device.serviceRunning() && PlaybackService.screen == null }
        }

        pressThroughTheReceiver(KeyEvent.KEYCODE_MEDIA_PLAY)
        pressThroughTheReceiver(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        pressThroughTheReceiver(KeyEvent.KEYCODE_HEADSETHOOK)
        val end = SystemClock.elapsedRealtime() + NOTHING_STARTS_WITHIN_MS
        while (SystemClock.elapsedRealtime() < end) {
            assertFalse("the service started", device.serviceRunning())
            SystemClock.sleep(100)
        }
        assertTrue("no notification: ${device.mediaNotifications()}", device.mediaNotifications().isEmpty())
    }

    // on the main thread
    private fun listState(activity: MainActivity) =
        "${activity.lifecycle.currentState}, finishing ${activity.isFinishing}, destroyed ${activity.isDestroyed}, " +
            "player shown ${activity.playerShown}, window focus ${activity.hasWindowFocus()}, ${focusState(activity)}, " +
            "service running ${device.serviceRunning()}"

    // from the activity's resume: each focus change in its window, and each layout whose focused view or window size differs
    private class FocusChanges(activity: MainActivity) {
        private val changes = Collections.synchronizedList(mutableListOf<String>())
        private val start = SystemClock.uptimeMillis()
        private var lastLayout = ""

        init {
            val observer = activity.window.decorView.viewTreeObserver
            changes += "resumed with ${focusState(activity)}"
            observer.addOnGlobalFocusChangeListener { old, new ->
                changes += "+${SystemClock.uptimeMillis() - start} ms focus ${old?.javaClass?.simpleName} to " +
                    "${new?.javaClass?.simpleName}"
            }
            observer.addOnGlobalLayoutListener {
                val decor = activity.window.decorView
                val layout = "${decor.findFocus()?.javaClass?.simpleName} ${decor.width} x ${decor.height}"
                if (layout != lastLayout && changes.size < MAX_CHANGES) {
                    lastLayout = layout
                    changes += "+${SystemClock.uptimeMillis() - start} ms layout with ${focusState(activity)}"
                }
            }
            observer.addOnWindowFocusChangeListener { focus ->
                changes += "+${SystemClock.uptimeMillis() - start} ms window focus $focus with ${focusState(activity)}"
            }
        }

        override fun toString() = changes.joinToString("; ")
    }

    private class HandedKeys(activity: MainActivity) {
        private val handed = Collections.synchronizedList(mutableListOf<String>())

        init {
            val window = activity.window
            val callback = window.callback
            window.callback = Proxy.newProxyInstance(
                Window.Callback::class.java.classLoader,
                arrayOf(Window.Callback::class.java),
            ) { _, method, args ->
                val key = (args?.singleOrNull() as? KeyEvent)?.takeIf { method.name == "dispatchKeyEvent" }?.let {
                    "${KeyEvent.keyCodeToString(it.keyCode)} ${if (it.action == KeyEvent.ACTION_DOWN) "down" else "up"} " +
                        "handed +${SystemClock.uptimeMillis() - it.eventTime} ms with ${focusState(activity)}"
                }
                val result = try {
                    method.invoke(callback, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
                if (key != null) handed += "$key taken $result"
                result
            } as Window.Callback
        }

        override fun toString() = handed.ifEmpty { listOf("none") }.joinToString("; ")
    }

    private companion object {
        const val MAX_CHANGES = 30
        const val NOTHING_STARTS_WITHIN_MS = 3_000L

        // on the main thread: which view holds the focus, and which Compose node
        fun focusState(activity: MainActivity): String {
            val decor = activity.window.decorView
            val root = generateSequence(listOf(decor)) { level ->
                level.flatMap { (it as? ViewGroup)?.children?.toList().orEmpty() }.ifEmpty { null }
            }.flatten().filterIsInstance<ViewRootForTest>().firstOrNull()
            val view: View? = root?.view
            val focused = root?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false).orEmpty()
                .filter { it.config.getOrNull(SemanticsProperties.Focused) == true }
                .map { "${it.id} ${it.boundsInWindow}" }
            return "touch mode ${decor.isInTouchMode}, focused view ${decor.findFocus()?.javaClass?.simpleName}, " +
                "compose view ${view?.width} x ${view?.height} laid out ${view?.isLaidOut} shown ${view?.isShown} " +
                "focused ${view?.isFocused} has focus ${view?.hasFocus()}, focused nodes $focused"
        }

        // a minute-long file seeks 9 s forward and 8 s back (PlaybackRules); the clip plays on meanwhile
        const val SEEK_FORWARD_AT_LEAST = 8_000L
        const val SEEK_BACK_AT_LEAST = 5_000L
    }
}
