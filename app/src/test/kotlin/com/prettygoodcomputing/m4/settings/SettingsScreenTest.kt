package com.prettygoodcomputing.m4.settings

import android.content.Context
import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.streaming.StreamingSetting
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * The Settings screen as its own activity on Robolectric: Up and Back close it, and its Streaming Server Path edits
 * the setting MainActivity's server reads. Addresses are documentation ones (192.0.2.x), never reached.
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
        compose.onNodeWithTag(STREAMING_SERVER_TAG).performClick()
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        assertEquals("Primary server first, backup servers after commas", shadowOf(dialog).message.toString())
        editText(dialog.window!!.decorView)!!.setText(text)
        dialog.getButton(button).performClick()
        idle()
        assertFalse(dialog.isShowing)
    }

    private fun editText(view: View): EditText? = when (view) {
        is EditText -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { editText(view.getChildAt(it)) }
        else -> null
    }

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
            compose.onNodeWithText("Streaming").assertIsDisplayed()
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
            compose.onNodeWithTag(STREAMING_SERVER_TAG).performClick()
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
            compose.onNodeWithTag(STREAMING_SERVER_TAG).performClick()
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
}
