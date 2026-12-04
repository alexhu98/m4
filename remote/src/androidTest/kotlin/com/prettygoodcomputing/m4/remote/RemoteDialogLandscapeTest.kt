package com.prettygoodcomputing.m4.remote

import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The connection dialog in the Remote's own landscape, which Robolectric could only show in portrait. */
@RunWith(AndroidJUnit4::class)
class RemoteDialogLandscapeTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val k4 = StubK4()

    @get:Rule
    val connection = PutBackConnection()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<RemoteActivity>? = null

    @Before
    fun markFullScreenHintSeen() = DeviceShell.markFullScreenHintSeen()

    @After
    fun tearDown() {
        scenario?.close()
    }

    @Test
    @Covers(354)
    fun connectionDialogOpensByItselfAndSavesInLandscape() {
        // with an address saved, the Remote doesn't search this network for a real K4 while the dialog is up
        val settings = RemoteSettings(context).apply {
            address = k4.address
            pairingCode = ""
        }
        val scenario = ActivityScenario.launch(RemoteActivity::class.java).also { scenario = it }
        var orientation = 0
        scenario.onActivity { orientation = it.resources.configuration.orientation }
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, orientation)

        compose.onNodeWithText(context.getString(R.string.connection_message)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.pairing_code)).performTextInput("12a3456789")
        compose.onNodeWithText("123456").assertIsDisplayed()
        compose.onNodeWithText(k4.address).performTextClearance()
        compose.onNodeWithText(context.getString(R.string.address)).performTextInput(k4.address)
        compose.onNodeWithText(context.getString(R.string.save)).assertIsDisplayed().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.connection_message)).assertDoesNotExist()
        assertEquals("123456", settings.pairingCode)
        assertEquals(k4.address, settings.address)
    }
}
