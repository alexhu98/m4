package com.prettygoodcomputing.m4.folders

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeWithVelocity
import com.prettygoodcomputing.m4.NAVIGATE_UP_TAG
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Folders screen on Robolectric at xhdpi, over its model with the server's folders faked: each row's text, the
 * handle's drag, the swipe left, the tap's selection with Done and Delete, and Discover. Folder names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class FoldersScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val streaming = FakeStreamingFolders()
    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")
    private val folderW = FakeLocalFolders.folder("w")
    private val folderX = streaming.folder("xs")
    private var closes = 0
    private lateinit var model: FoldersModel

    private fun show(vararg folders: String, serverFolders: List<String> = emptyList()) {
        model = FoldersModel(folders.toList()) { serverFolders }
        compose.setContent {
            FoldersScreen(model, { LibraryText.formatFolderName(it) { _, _ -> "" } }, onAdd = {}, onClose = { closes++ })
        }
        compose.waitForIdle()
    }

    private fun row(folder: String): SemanticsNodeInteraction = compose.onNodeWithTag("$FOLDER_ROW_TAG:$folder")

    private fun handle(folder: String): SemanticsNodeInteraction = compose.onNodeWithTag("$FOLDER_HANDLE_TAG:$folder", useUnmergedTree = true)

    // a drag by the handle in small steps, as a finger moves
    private fun dragHandle(folder: String, rows: Float) {
        val height = row(folder).fetchSemanticsNode().size.height
        handle(folder).performTouchInput {
            down(center)
            val steps = 20
            repeat(steps) { moveBy(Offset(0f, height * rows / steps)) }
            up()
        }
        compose.waitForIdle()
    }

    @Test
    @Covers(42)
    fun eachRowShowsTheFolderNameOverItsFolderOrServerLink() {
        show(folderT, folderX)

        row(folderT).assertTextEquals("t", folderT)
        row(folderX).assertTextEquals("xs", "http://192.0.2.1:8003/media/xs")
        compose.onAllNodesWithContentDescription("Drag handle").assertCountEquals(2)
    }

    @Test
    @Covers(43)
    fun draggingTheHandlePastTheNextRowMovesTheFolderDown() {
        show(folderT, folderU, folderW)

        dragHandle(folderT, 1.5f)

        assertEquals(listOf(folderU, folderT, folderW), model.folders.toList())
        assertTrue(model.changed)
    }

    @Test
    @Covers(43)
    fun aDragAcrossTwoRowsMovesTheFolderTwoPlaces() {
        show(folderT, folderU, folderW)

        dragHandle(folderT, 2.5f)
        assertEquals(listOf(folderU, folderW, folderT), model.folders.toList())

        dragHandle(folderT, -2.5f)
        assertEquals(listOf(folderT, folderU, folderW), model.folders.toList())
    }

    @Test
    @Covers(43)
    fun aSecondHandleTouchedDuringADragMovesNothingAndLeavesTheFirstDragOn() {
        show(folderT, folderU, folderW)
        val height = row(folderT).fetchSemanticsNode().size.height
        val first = handle(folderT).fetchSemanticsNode().boundsInRoot.center
        val second = handle(folderW).fetchSemanticsNode().boundsInRoot.center

        compose.onRoot().performTouchInput {
            down(0, first)
            down(1, second)
            repeat(20) { moveBy(1, Offset(0f, -height * 2.5f / 20)) }
            up(1)
            repeat(20) { moveBy(0, Offset(0f, height * 1.5f / 20)) }
            up(0)
        }
        compose.waitForIdle()

        assertEquals(listOf(folderU, folderT, folderW), model.folders.toList())
    }

    @Test
    @Covers(43)
    fun aDragShorterThanTheNextRowLeavesTheOrderAndATouchOfTheHandleSelectsNothing() {
        show(folderT, folderU, folderW)

        dragHandle(folderT, 0.6f)
        handle(folderU).performClick()
        compose.waitForIdle()

        assertEquals(listOf(folderT, folderU, folderW), model.folders.toList())
        assertFalse(model.changed)
        assertFalse(model.selecting)
        row(folderT).assertIsNotSelected()
    }

    @Test
    @Covers(44)
    fun swipingAFolderLeftRemovesIt() {
        show(folderT, folderU, folderW)

        row(folderU).performTouchInput { swipeLeft() }
        compose.waitForIdle()

        assertEquals(listOf(folderT, folderW), model.folders.toList())
        assertTrue(model.changed)
        row(folderU).assertDoesNotExist()
        assertEquals(0, closes)
    }

    @Test
    @Covers(44)
    fun aSlowSwipeShortOfHalfwayOrASwipeRightKeepsTheFolder() {
        show(folderT, folderU)

        row(folderU).performTouchInput {
            swipeWithVelocity(centerRight - Offset(10f, 0f), center + Offset(width * 0.1f, 0f), endVelocity = 0f, durationMillis = 2_000)
        }
        row(folderU).performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertEquals(listOf(folderT, folderU), model.folders.toList())
        assertFalse(model.changed)
        row(folderU).assertIsDisplayed()
    }

    @Test
    @Covers(45)
    fun tappingAFolderHighlightsItAndShowsDelete() {
        show(folderT, folderU, serverFolders = listOf(folderX))
        compose.onNodeWithTag(DELETE_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithTag(DISCOVER_BUTTON_TAG).assertIsDisplayed()

        row(folderU).performClick()

        row(folderU).assertIsSelected()
        row(folderT).assertIsNotSelected()
        compose.onNodeWithContentDescription("Delete").assertIsDisplayed()
        compose.onNodeWithTag(DISCOVER_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithTag(NAVIGATE_UP_TAG).assertDoesNotExist()

        row(folderT).performClick()
        row(folderT).assertIsSelected()
        row(folderU).assertIsNotSelected()
        assertEquals(0, closes)
        assertFalse(model.changed)
    }

    @Test
    @Covers(45, 46)
    fun deleteRemovesTheSelectedFolderAndClosesTheScreen() {
        show(folderT, folderU, folderW)
        row(folderU).performClick()

        compose.onNodeWithTag(DELETE_BUTTON_TAG).performClick()

        assertEquals(listOf(folderT, folderW), model.folders.toList())
        assertTrue(model.changed)
        assertEquals(1, closes)
    }

    @Test
    @Covers(46)
    fun tappingTheSelectedFolderAgainClosesTheScreen() {
        show(folderT, folderU)
        row(folderU).performClick()
        assertEquals(0, closes)

        row(folderU).performClick()

        assertEquals(1, closes)
        assertEquals(listOf(folderT, folderU), model.folders.toList())
        assertFalse(model.changed)
    }

    @Test
    @Covers(46)
    fun doneClosesTheScreen() {
        show(folderT, folderU)
        row(folderT).performClick()

        compose.onNodeWithContentDescription("Done").performClick()

        assertEquals(1, closes)
        assertFalse(model.changed)
    }

    @Test
    @Covers(47)
    fun discoverAddsTheServersFoldersNotYetListed() {
        val folderY = streaming.folder("ys")
        show(folderX, folderT, serverFolders = listOf(folderY, folderX))

        compose.onNodeWithContentDescription("Discover Streaming Folders").performClick()
        compose.waitForIdle()

        assertEquals(listOf(folderX, folderT, folderY), model.folders.toList())
        assertTrue(model.changed)
        row(folderY).assertIsDisplayed()
    }

    @Test
    @Covers(47)
    fun discoverIsHiddenWhenTheServerHasNoFolders() {
        show(folderT)

        compose.onNodeWithTag(DISCOVER_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithText("Folders").assertTextEquals("Folders")
    }

    @Test
    fun upClosesTheScreen() {
        show(folderT)

        compose.onNodeWithContentDescription("Navigate up").performClick()

        assertEquals(1, closes)
    }
}
