package com.prettygoodcomputing.m4.settings

import android.content.Context
import android.content.DialogInterface
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.SeekBar
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.player.TimeProfile
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.player.RemoteHost
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.streaming.StreamingSetting
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.TimePin
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Duration
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * The Settings screen as its own activity on Robolectric: Up and Back close it, its switches and Quiet mode volume set
 * what the time profile reads, Allow remote control starts and stops the media service's server, and its Streaming
 * Server Path edits the setting MainActivity's server reads. Addresses are documentation ones (192.0.2.x), never
 * reached; the remote control server listens on a free port of 127.0.0.1.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class SettingsScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val setting = StreamingSetting(context)

    private fun launch(): ActivityScenario<SettingsActivity> = ActivityScenario.launch(SettingsActivity::class.java).also { idle() }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        compose.waitForIdle()
    }

    // K4's dialog: its message, the text typed over the setting, then OK or Cancel
    private fun edit(text: String, button: Int) {
        compose.onNodeWithTag(STREAMING_SERVER_TAG).performScrollTo().performClick()
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        assertEquals("Primary server first, backup servers after commas", shadowOf(dialog).message.toString())
        editText(dialog.window!!.decorView)!!.setText(text)
        dialog.getButton(button).performClick()
        idle()
        assertFalse(dialog.isShowing)
    }

    // K4's rules on the settings as the screen left them, at the given hour and brightness
    private fun profile(time: LocalTime = TimePin.EVENING, brightness: Int = TimePin.BRIGHT) =
        TimePin.profile(M4Application.preferences, time, brightness)

    private fun seekBar(scenario: ActivityScenario<SettingsActivity>): SeekBar {
        var bar: SeekBar? = null
        scenario.onActivity { bar = find(it.window.decorView) }
        return bar!!
    }

    // A finger put down mid-bar, moved past an end and lifted there
    private fun drag(bar: SeekBar, toX: Float, lift: Boolean = true) {
        val y = bar.height / 2f
        bar.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, bar.width / 2f, y, 0))
        bar.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_MOVE, toX, y, 0))
        if (lift) bar.dispatchTouchEvent(MotionEvent.obtain(0, 100, MotionEvent.ACTION_UP, toX, y, 0))
        idle()
    }

    private inline fun <reified T : View> find(view: View): T? = views(view).filterIsInstance<T>().firstOrNull()

    private fun views(view: View): Sequence<View> = sequenceOf(view) + when (view) {
        is ViewGroup -> (0 until view.childCount).asSequence().flatMap { views(view.getChildAt(it)) }
        else -> emptySequence()
    }

    private fun editText(view: View): EditText? = find(view)

    @Test
    @Covers(75)
    fun upClosesTheScreen() {
        launch().use { scenario ->
            compose.onNodeWithText("Settings").assertIsDisplayed()

            compose.onNodeWithContentDescription("Navigate up").performClick()
            idle()

            scenario.onActivity { assertTrue(it.isFinishing) }
        }
    }

    @Test
    @Covers(75)
    fun backClosesTheScreen() {
        launch().use { scenario ->
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            idle()

            scenario.onActivity { assertTrue(it.isFinishing) }
        }
    }

    @Test
    @Covers(81)
    fun okSavesTheServersAsTypedAndCancelLeavesThem() {
        launch().use {
            compose.onNodeWithText("Streaming").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag(STREAMING_SERVER_SUMMARY_TAG, useUnmergedTree = true).assertDoesNotExist()

            edit("http://192.0.2.1:8003/", DialogInterface.BUTTON_POSITIVE)
            assertEquals("http://192.0.2.1:8003/", setting.value())
            assertEquals("http://192.0.2.1:8003/", M4Application.streamingServer.primary())
            compose.onNodeWithTag(STREAMING_SERVER_SUMMARY_TAG, useUnmergedTree = true).assertTextEquals("http://192.0.2.1:8003/")

            edit("http://192.0.2.9:8003/", DialogInterface.BUTTON_NEGATIVE)
            assertEquals("http://192.0.2.1:8003/", setting.value())
            compose.onNodeWithTag(STREAMING_SERVER_SUMMARY_TAG, useUnmergedTree = true).assertTextEquals("http://192.0.2.1:8003/")
        }
    }

    @Test
    @Covers(81)
    fun theDialogOpensOnTheFieldWithTheKeyboardUp() {
        setting.setValue("http://192.0.2.1:8003/")
        launch().use {
            compose.onNodeWithTag(STREAMING_SERVER_TAG).performScrollTo().performClick()
            idle()

            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val field = editText(dialog.window!!.decorView)!!
            assertTrue(field.isFocused)
            assertEquals("http://192.0.2.1:8003/".length, field.selectionStart)
            assertEquals(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
                dialog.window!!.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE,
            )
        }
    }

    @Test
    @Covers(81)
    fun aTurnOfThePhoneKeepsTheTextTypedInTheDialog() {
        setting.setValue("http://192.0.2.1:8003/")
        launch().use { scenario ->
            compose.onNodeWithTag(STREAMING_SERVER_TAG).performScrollTo().performClick()
            idle()
            editText(ShadowAlertDialog.getLatestAlertDialog().window!!.decorView)!!.setText("http://192.0.2.9:8003/")

            scenario.recreate()
            idle()

            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            assertEquals("http://192.0.2.9:8003/", editText(dialog.window!!.decorView)!!.text.toString())
            assertEquals("http://192.0.2.1:8003/", setting.value())
        }
    }

    @Test
    @Covers(81)
    fun withBackupsTheSummaryAlsoShowsTheServerInUse() {
        setting.setValue("http://192.0.2.1:8003/, http://192.0.2.2:8003/")
        launch().use {
            compose.onNodeWithTag(STREAMING_SERVER_SUMMARY_TAG, useUnmergedTree = true)
                .assertTextEquals("http://192.0.2.1:8003/, http://192.0.2.2:8003/\nIn use: http://192.0.2.1:8003/")
        }
    }

    @Test
    @Covers(76)
    fun enableAutoPlayIsOnAndTurningItOffStopsDaytimeAutoPlay() {
        launch().use {
            compose.onNodeWithText("General").assertIsDisplayed()
            compose.onNodeWithText("Automatically play the last video").assertIsDisplayed()
            compose.onNodeWithTag(AUTO_PLAY_TAG).assertIsOn()
            assertTrue(profile(time = NOON).dayTimeAutoPlay())

            compose.onNodeWithTag(AUTO_PLAY_TAG).performClick()
            idle()

            compose.onNodeWithTag(AUTO_PLAY_TAG).assertIsOff()
            assertFalse(M4Application.preferences.getBoolean(TimeProfile.AUTO_PLAY_ENABLED, true))
            assertFalse(profile(time = NOON).dayTimeAutoPlay())
        }
        launch().use {
            compose.onNodeWithTag(AUTO_PLAY_TAG).assertIsOff().performClick()
            idle()
            assertTrue(profile(time = NOON).dayTimeAutoPlay())
        }
    }

    @Test
    @Covers(77)
    fun nightTimeQuietModeIsOnAndTurningItOffEndsQuietModeOnADimScreen() {
        launch().use {
            compose.onNodeWithText("Audio").assertIsDisplayed()
            compose.onNodeWithText("Reduce volume when brightness level is low").assertIsDisplayed()
            compose.onNodeWithTag(NIGHT_TIME_QUIET_MODE_TAG).assertIsOn()
            assertTrue(profile(brightness = DIM).quietMode())

            compose.onNodeWithTag(NIGHT_TIME_QUIET_MODE_TAG).performClick()
            idle()

            compose.onNodeWithTag(NIGHT_TIME_QUIET_MODE_TAG).assertIsOff()
            assertFalse(profile(brightness = DIM).quietMode())
            assertFalse(profile().quietMode())
        }
    }

    @Test
    @Covers(78)
    fun dayTimeQuietModeIsOffAndTurningItOnStartsQuietModeOnABrightScreen() {
        launch().use {
            compose.onNodeWithText("Reduce volume when brightness level is normal or high").assertIsDisplayed()
            compose.onNodeWithTag(DAY_TIME_QUIET_MODE_TAG).assertIsOff()
            assertFalse(profile().quietMode())

            compose.onNodeWithTag(DAY_TIME_QUIET_MODE_TAG).performClick()
            idle()

            compose.onNodeWithTag(DAY_TIME_QUIET_MODE_TAG).assertIsOn()
            assertTrue(profile().quietMode())
            assertTrue(profile(brightness = DIM).quietMode())
        }
    }

    @Test
    @Covers(79)
    fun quietModeVolumeShowsFiveAndADragSetsItWithinOneToAHundredWhenTheFingerLifts() {
        launch().use { scenario ->
            compose.onNodeWithText("Percent of the full volume in quiet mode, for this phone").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag(QUIET_MODE_VOLUME_VALUE_TAG).assertTextEquals("5")
            assertEquals(0.05f, profile(brightness = DIM).mediaVolume())
            val bar = seekBar(scenario)
            assertEquals(1, bar.min)
            assertEquals(100, bar.max)

            drag(bar, toX = bar.width + 100f, lift = false)
            compose.onNodeWithTag(QUIET_MODE_VOLUME_VALUE_TAG).assertTextEquals("100")
            assertEquals(0.05f, profile(brightness = DIM).mediaVolume())

            bar.dispatchTouchEvent(MotionEvent.obtain(0, 100, MotionEvent.ACTION_UP, bar.width + 100f, bar.height / 2f, 0))
            idle()
            assertEquals(100, M4Application.preferences.getInt(TimeProfile.QUIET_MODE_VOLUME, 0))
            assertEquals(1f, profile(brightness = DIM).mediaVolume())
            assertEquals(1f, profile().mediaVolume())

            drag(bar, toX = -100f)
            compose.onNodeWithTag(QUIET_MODE_VOLUME_VALUE_TAG).assertTextEquals("1")
            assertEquals(1, M4Application.preferences.getInt(TimeProfile.QUIET_MODE_VOLUME, 0))
            assertEquals(0.01f, profile(brightness = DIM).mediaVolume())
        }
        launch().use {
            compose.onNodeWithTag(QUIET_MODE_VOLUME_VALUE_TAG).performScrollTo().assertTextEquals("1")
        }
    }

    // PlaybackService's host, on a free port of 127.0.0.1 with no advertising and no Wi-Fi locks
    private fun remoteHost() = RemoteHost(
        context,
        context.getSharedPreferences(StreamingSetting.fileName(context), Context.MODE_PRIVATE),
        M4Application.preferences,
        object : RemoteServer.Listener {
            override fun onRemoteCommand(command: RemoteCommand) {}

            override fun remoteStatus() = RemoteStatus()

            override fun onRemoteConnectionChanged() {}
        },
        M4Application.log,
        port = 0,
        hostname = "127.0.0.1",
        advertiser = object : RemoteServer.Advertiser {
            override fun register(port: Int) {}

            override fun unregister() {}
        },
        wifiLocks = {},
    )

    private fun answers(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1000) }
        true
    } catch (e: IOException) {
        false
    }

    @Test
    @Covers(305)
    fun allowRemoteControlIsOffAndTurningItOnAndOffStartsAndStopsTheServer() {
        val host = remoteHost()
        try {
            host.start()
            launch().use {
                compose.onNodeWithText("Remote Control").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Let the M4 Remote app on another phone on the same Wi-Fi control playback").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag(REMOTE_CONTROL_TAG).assertIsOff()
                compose.onNodeWithTag(REMOTE_CONTROL_INFO_TAG).assertIsNotEnabled()
                assertNull(host.server)

                compose.onNodeWithTag(REMOTE_CONTROL_TAG).performClick()
                idle()

                compose.onNodeWithTag(REMOTE_CONTROL_TAG).assertIsOn()
                compose.onNodeWithTag(REMOTE_CONTROL_INFO_TAG).assertIsEnabled()
                assertTrue(M4Application.preferences.getBoolean(RemoteServer.PREF_ENABLED, false))
                val server = checkNotNull(host.server)
                val port = server.listeningPort
                assertTrue("listening on $port", server.isAlive && answers(port))

                compose.onNodeWithTag(REMOTE_CONTROL_TAG).performClick()
                idle()

                compose.onNodeWithTag(REMOTE_CONTROL_TAG).assertIsOff()
                compose.onNodeWithTag(REMOTE_CONTROL_INFO_TAG).assertIsNotEnabled()
                assertNull(host.server)
                assertFalse("still listening on $port", answers(port))
            }
            launch().use {
                compose.onNodeWithTag(REMOTE_CONTROL_TAG).performScrollTo().assertIsOff()
            }
        } finally {
            host.stop()
        }
    }

    @Test
    fun openingTheScreenMakesThePairingCodeAndShowsItUnderTheAddressAndKeepsIt() {
        assertNull(M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))
        val address = M4RemoteService.address().ifEmpty { "Not connected to Wi-Fi" }
        lateinit var code: String
        launch().use {
            code = checkNotNull(M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))
            assertTrue(code, code.matches(Regex("[0-9]{6}")))
            compose.onNodeWithText("Address and pairing code").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag(REMOTE_CONTROL_INFO_SUMMARY_TAG, useUnmergedTree = true).assertTextEquals("$address\nPairing code $code")
        }
        launch().use {
            assertEquals(code, M4Application.preferences.getString(RemoteServer.PREF_PAIRING_CODE))
            compose.onNodeWithTag(REMOTE_CONTROL_INFO_SUMMARY_TAG, useUnmergedTree = true).assertTextEquals("$address\nPairing code $code")
        }
    }

    private companion object {
        val NOON: LocalTime = LocalTime.of(12, 0)
        const val DIM = 1
    }
}
