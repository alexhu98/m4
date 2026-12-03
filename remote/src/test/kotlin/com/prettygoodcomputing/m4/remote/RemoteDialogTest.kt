package com.prettygoodcomputing.m4.remote

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The connection dialog, in portrait at native graphics: under Robolectric a text field in a dialog never lets
 * Compose go idle in landscape or with legacy graphics.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private var rig = RemoteRig()

    private fun string(id: Int) = rig.context.getString(id)

    private fun show() {
        compose.setContent {
            RemoteTheme {
                RemoteScreen(rig.model)
            }
        }
        compose.waitForIdle()
    }

    @Test
    @Covers(354)
    fun connectionDialogTakesUpToSixDigitsAndAddsThePort() {
        rig = RemoteRig(address = "", pairingCode = "")
        show()
        rig.model.start()
        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Connection").performClick()
        compose.onNodeWithText(string(R.string.connection_message)).assertIsDisplayed()
        compose.onNodeWithText("Pairing code").performTextInput("12a٣4 5678")
        compose.onNodeWithText("124567").assertExists()
        compose.onNodeWithText(string(R.string.address)).performTextInput(" 10.0.0.1 ")
        val polls = rig.client.polls.size
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals("124567", rig.settings.pairingCode)
        assertEquals("10.0.0.1:8765", rig.settings.address)
        compose.onNodeWithText(string(R.string.connection_message)).assertDoesNotExist()
        assertEquals(polls + 1, rig.client.polls.size)

        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Connection").performClick()
        compose.onNodeWithText("10.0.0.1:8765").performTextClearance()
        compose.onNodeWithText(string(R.string.address)).performTextInput("10.0.0.2:9000")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals("10.0.0.2:9000", rig.settings.address)

        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Connection").performClick()
        compose.onNodeWithText("10.0.0.2:9000").performTextClearance()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals("10.0.0.2:9000", rig.settings.address)
        assertEquals("124567", rig.settings.pairingCode)
    }

    @Test
    @Covers(354)
    fun blankAddressLooksForK4() {
        show()
        rig.model.start()
        rig.model.showConnectionDialog()
        compose.onNodeWithText(RemoteRig.ADDRESS).performTextClearance()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals("", rig.settings.address)
        assertTrue(rig.discovery.running)
        compose.onNodeWithText(string(R.string.searching)).assertIsDisplayed()
    }
}
