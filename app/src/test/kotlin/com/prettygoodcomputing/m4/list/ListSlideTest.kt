package com.prettygoodcomputing.m4.list

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The list's slide over the player on Robolectric: a white list over a blue player, so the bottom row's red shows how
 * far the list has faded, and the list's top how far it has slid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListSlideTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var listShown by mutableStateOf(true)
    private val backs = mutableListOf<String>()

    private fun show() {
        compose.setContent {
            ListSlide(
                listShown,
                list = {
                    BackHandler { backs += "list" }
                    Box(Modifier.fillMaxSize().background(Color.White))
                },
            ) {
                if (!listShown) {
                    BackHandler { backs += "player" }
                    Box(Modifier.fillMaxSize().background(Color.Blue).testTag(PLAYER))
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun height(): Float = compose.onRoot().fetchSemanticsNode().size.height.toFloat()

    // how far the list has gone, by its top
    private fun slid(): Float = compose.onNodeWithTag(LIST_SLIDE_TAG).fetchSemanticsNode().positionInRoot.y / height()

    // how far it has faded, by the bottom row's red: the list's white over the player's blue, or over black
    private fun faded(): Float {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        return 1f - android.graphics.Color.red(image.getPixel(image.width / 2, image.height - 1)) / 255f
    }

    private fun showList(shown: Boolean) {
        listShown = shown
        Snapshot.sendApplyNotifications()
    }

    private fun frames(millis: Long) {
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    @Test
    @Covers(31)
    fun theListSlidesDownAndFadesOver200MsAsThePlayerOpensAndBackAsItCloses() {
        show()
        assertEquals("in place at once", 0f, slid())
        assertEquals(0f, faded(), 0.01f)

        showList(false)
        frames(100)
        val halfway = slid()
        assertTrue("part way down at about 100 ms: $halfway", halfway in 0.3f..0.7f)
        assertEquals("faded as far as it slid", halfway, faded(), 0.06f)
        compose.onNodeWithTag(PLAYER).assertIsDisplayed()

        frames(150)
        compose.onNodeWithTag(LIST_SLIDE_TAG).assertDoesNotExist()
        assertEquals("the player alone", 0xFF0000FF.toInt(), compose.onRoot().captureToImage().asAndroidBitmap().let { it.getPixel(it.width / 2, it.height / 2) })

        showList(true)
        frames(16)
        assertTrue("comes back from below", slid() > 0.9f)
        frames(100)
        val back = slid()
        assertTrue("part way up at about 100 ms: $back", back in 0.3f..0.7f)
        assertEquals("faded in as far as it came up", back, faded(), 0.06f)
        frames(150)
        assertEquals(0f, slid())
        assertEquals(0f, faded(), 0.01f)
    }

    @Test
    @Covers(31)
    fun backWhileTheListSlidesAwayGoesToThePlayer() {
        show()
        showList(false)
        frames(50)
        compose.onNodeWithTag(LIST_SLIDE_TAG).assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(listOf("player"), backs)
    }

    private companion object {
        const val PLAYER = "player"
    }
}
