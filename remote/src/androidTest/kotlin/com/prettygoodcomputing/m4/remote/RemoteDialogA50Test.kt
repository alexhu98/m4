package com.prettygoodcomputing.m4.remote

import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The connection dialog on the A50's screen, where its address field was squashed to a thin bar at font scale 1.1.
 * The emulator's fonts are shorter than the A50's, so 1.3 is checked too: there the emulator squashed it as well.
 */
@RunWith(AndroidJUnit4::class)
class RemoteDialogA50Test {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val k4 = StubK4()

    @get:Rule
    val connection = PutBackConnection()

    @get:Rule
    val a50 = A50Screen()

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
    fun bothFieldsKeepTheirHeight() {
        for (fontScale in listOf(A50Screen.FONT_SCALE, LARGER_FONT_SCALE)) {
            scenario?.close()
            a50.fontScale(fontScale)
            bothFieldsKeepTheirHeightAt(fontScale)
        }

        compose.onNodeWithText(k4.address).performScrollTo().performTextClearance()
        compose.onNodeWithText(context.getString(R.string.address)).performTextInput(k4.address)
        compose.onNodeWithText(k4.address).assertIsDisplayed()
    }

    private fun bothFieldsKeepTheirHeightAt(fontScale: Float) {
        RemoteSettings(context).apply {
            address = k4.address
            pairingCode = ""
        }
        val scenario = ActivityScenario.launch(RemoteActivity::class.java).also { scenario = it }
        var configuration = Configuration()
        scenario.onActivity { configuration = Configuration(it.resources.configuration) }
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, configuration.orientation)
        assertEquals(A50Screen.DENSITY, configuration.densityDpi)
        assertEquals(fontScale, configuration.fontScale, 0f)

        compose.onNodeWithText(context.getString(R.string.connection_message)).assertIsDisplayed()
        compose.waitUntil(FIELDS_TIMEOUT) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 2
        }
        val heights = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { it.size.height }
        val minHeight = MIN_FIELD_HEIGHT_DP * configuration.densityDpi / 160
        assertEquals(2, heights.size)
        assertTrue("at font scale $fontScale, field heights $heights px, under $minHeight px", heights.all { it >= minHeight })
    }

    companion object {
        const val MIN_FIELD_HEIGHT_DP = 56
        const val LARGER_FONT_SCALE = 1.3f
        const val FIELDS_TIMEOUT = 5000L
    }
}
