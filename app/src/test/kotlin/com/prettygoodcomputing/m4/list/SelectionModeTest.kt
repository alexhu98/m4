package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.END_SELECTION_TAG
import com.prettygoodcomputing.m4.SELECTION_TITLE_TAG
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.VolumeNames
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import java.time.Duration
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The list's selection mode on Robolectric at xhdpi over the real saved data and FileLists, with SAF folders faked:
 * a long press starts it, taps toggle rows, its bar's title, Select All, Mark as Finished and what ends it. File names
 * are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionModeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val local = FakeLocalFolders()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, FreeSpace { 0L })
    private val volumeNames = VolumeNames(stores) { null }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val played = mutableListOf<String>()
    private val backs = mutableListOf<Unit>()
    private var active by mutableStateOf(true)
    private lateinit var model: FolderListModel

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")
    private val a = FakeLocalFolders.fileUrl(folderT, "clip a.mp4")
    private val b = FakeLocalFolders.fileUrl(folderT, "clip b.mp4")
    private val c = FakeLocalFolders.fileUrl(folderT, "clip c.mp4")
    private val d = FakeLocalFolders.fileUrl(folderU, "clip d.mp4")

    @After
    fun cancelScope() = scope.cancel()

    private fun show(vararg folders: String = arrayOf(folderT)) {
        local.listings[folderT] = listOf("clip a.mp4", "clip b.mp4", "clip c.mp4").map {
            LocalFile(FakeLocalFolders.fileUrl(folderT, it), HALF_GIB, NOW)
        }
        local.listings[folderU] = listOf(LocalFile(FakeLocalFolders.fileUrl(folderU, "clip d.mp4"), HALF_GIB, NOW))
        settings.setSelectedFolders(folders.toList())
        model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        model.onPlay = { url, _ -> played += url }
        compose.setContent {
            ListScreen(
                model,
                { LibraryText.formatFolderName(it, volumeNames::name) },
                FolderTotals(files, lists, FreeSpace { 0L }),
                onExit = {},
                onBack = { backs += Unit },
                active = active,
            )
        }
        compose.runOnIdle { model.resume(BOOT_TIME) }
        idle(0)
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun longPress(url: String) {
        compose.onNodeWithTag(url).performTouchInput { longClick() }
        idle(0)
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        idle(0)
    }

    private fun selecting(): Boolean = compose.onAllNodesWithTag(END_SELECTION_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun title() = compose.onNodeWithTag(SELECTION_TITLE_TAG)

    private fun capture(url: String): Bitmap = compose.onNodeWithTag(url).captureToImage().asAndroidBitmap()

    private fun count(image: Bitmap, color: Long): Int {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        return pixels.count { it == color.toInt() }
    }

    private fun backgroundOf(url: String): Long {
        val row = capture(url)
        return listOf(MULTI_SELECTION, SELECTION, BLACK).first { count(row, it) > row.width * row.height / 2 }
    }

    private fun yellow(url: String) = count(capture(url), TEXT_SELECTION) > 0

    private fun visibleBackgroundOf(url: String): Long {
        val root = compose.onRoot().captureToImage().asAndroidBitmap()
        val bounds = compose.onNodeWithTag(url).fetchSemanticsNode().boundsInRoot
        val left = bounds.left.toInt().coerceIn(0, root.width)
        val top = bounds.top.toInt().coerceIn(0, root.height)
        val right = bounds.right.toInt().coerceIn(left, root.width)
        val bottom = bounds.bottom.toInt().coerceIn(top, root.height)
        val row = Bitmap.createBitmap(root, left, top, right - left, bottom - top)
        return listOf(MULTI_SELECTION, SELECTION, BLACK).first { count(row, it) > row.width * row.height / 2 }
    }

    @Test
    @Covers(60, 11)
    fun aLongPressStartsSelectionModeOnTheRowInTheMultiSelectionColours() {
        show()
        longPress(b)
        assertTrue("the selection bar", selecting())
        assertEquals("the toolbar is gone", 0, compose.onAllNodesWithTag(LIST_TITLE_TAG).fetchSemanticsNodes().size)
        assertEquals(MULTI_SELECTION, backgroundOf(b))
        assertTrue("the pressed row is highlighted", yellow(b))
        assertEquals(BLACK, backgroundOf(a))
        assertFalse(yellow(a))
        assertEquals(emptyList<String>(), played)
        assertEquals(b, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(60, 23, 11)
    fun aTapInSelectionModeTogglesTheRowAndMovesTheHighlightWithoutPlaying() {
        show()
        longPress(a)
        tap(c)
        assertEquals(MULTI_SELECTION, backgroundOf(a))
        assertEquals(MULTI_SELECTION, backgroundOf(c))
        assertTrue("the tapped row is highlighted", yellow(c))
        assertFalse(yellow(a))
        assertEquals(c, settings.lastSelectedItems()[folderT])

        tap(a)
        assertEquals("unselected", BLACK, backgroundOf(a))
        assertTrue("highlighted even as it leaves the selection", yellow(a))
        assertEquals(MULTI_SELECTION, backgroundOf(c))
        assertEquals(a, settings.lastSelectedItems()[folderT])
        assertEquals(emptyList<String>(), played)
    }

    @Test
    @Covers(61)
    fun theBarsTitleCountsTheSelectedRowsOfTheListAndTotalsTheirSize() {
        show()
        longPress(a)
        title().assertTextEquals("1 / 3, 0.5G")
        tap(b)
        title().assertTextEquals("2 / 3, 1.0G")
        tap(a)
        title().assertTextEquals("1 / 3, 0.5G")
    }

    @Test
    @Covers(62)
    fun unselectingTheLastRowEndsTheModeLeavingTheSelectionWhereItWas() {
        show()
        longPress(a)
        tap(b)
        tap(a)
        tap(b)
        assertFalse("the mode ended", selecting())
        compose.onNodeWithTag(LIST_TITLE_TAG).assertIsDisplayed()
        assertEquals("the highlighted row alone keeps a lighter background", listOf(BLACK, SELECTION, BLACK), listOf(a, b, c).map(::backgroundOf))
        assertTrue("the last tapped row stays highlighted", yellow(b))
        assertEquals("the selection stays on the row selected before the last tap", a, settings.lastSelectedItems()[folderT])
        assertEquals(emptyList<String>(), played)
    }

    @Test
    @Covers(63)
    fun selectAllSelectsEveryRowAndAgainEndsTheMode() {
        show()
        longPress(b)
        tap(SELECT_ALL_TAG)
        title().assertTextEquals("3 / 3, 1.5G")
        assertEquals(listOf(MULTI_SELECTION, MULTI_SELECTION, MULTI_SELECTION), listOf(a, b, c).map(::backgroundOf))
        tap(SELECT_ALL_TAG)
        assertFalse("the mode ended", selecting())
        assertEquals(SELECTION, backgroundOf(b))
        assertEquals(BLACK, backgroundOf(a))
    }

    @Test
    @Covers(63)
    fun selectAllEndsTheModeWhenTheRowsWereAllSelectedByHand() {
        show()
        longPress(a)
        tap(b)
        tap(c)
        tap(SELECT_ALL_TAG)
        assertFalse("the mode ended", selecting())
    }

    @Test
    @Covers(66)
    fun markAsFinishedEndsTheModeAndMarksTheSelectedRowsAfter100Ms() {
        show()
        longPress(a)
        tap(c)
        tap(MARK_AS_FINISHED_TAG)
        assertFalse("the mode ended", selecting())
        assertEquals("not yet", listOf(false, false, false), listOf(a, b, c).map { files[it].finished })
        idle(MARK_DELAY)
        assertEquals(listOf(true, false, true), listOf(a, b, c).map { files[it].finished })

        longPress(a)
        tap(c)
        tap(MARK_AS_FINISHED_TAG)
        idle(MARK_DELAY)
        assertEquals("all were finished, so both are unmarked", listOf(false, false, false), listOf(a, b, c).map { files[it].finished })
    }

    @Test
    fun theOtherActionsEndTheMode() {
        show()
        for (action in listOf(MOVE_TAG, FLAG_TAG, ROTATE_TAG, DELETE_SELECTED_TAG)) {
            longPress(a)
            tap(action)
            assertFalse("$action ended the mode", selecting())
        }
        assertEquals(listOf(a, b, c), model.fileList(folderT))
    }

    @Test
    @Covers(60)
    fun doneAndBackEndTheMode() {
        show()
        longPress(a)
        tap(END_SELECTION_TAG)
        assertFalse("Done ended the mode", selecting())
        assertEquals(SELECTION, backgroundOf(a))

        longPress(b)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        idle(0)
        assertFalse("Back ended the mode", selecting())
        assertEquals("Back only ended the mode", emptyList<Unit>(), backs)
    }

    @Test
    @Covers(60)
    fun aPageChangeEndsTheMode() {
        show(folderT, folderU)
        longPress(a)
        compose.onRoot().performTouchInput { swipeLeft() }
        idle(0)
        assertEquals(folderU, model.currentFolder)
        assertFalse("the mode ended", selecting())
    }

    @Test
    @Covers(11)
    fun theNextPageKeepsItsHighlightedRowsColourWhileSwipedToInTheMode() {
        settings.setLastSelectedItems(mapOf(folderU to d))
        show(folderT, folderU)
        compose.onRoot().performTouchInput { swipeLeft() }
        idle(0)
        compose.onRoot().performTouchInput { swipeRight(startX = centerX - 100f, endX = right) }
        idle(0)
        longPress(a)
        compose.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(-width / 2f, 0f))
        }
        compose.waitForIdle()
        assertEquals(folderT, model.currentFolder)
        assertEquals(SELECTION, visibleBackgroundOf(d))
        compose.onRoot().performTouchInput { up() }
    }

    @Test
    @Covers(60)
    fun theModeIsNotStartedDuringPlaybackAndEndsAsThePlayerOpens() {
        show()
        longPress(a)
        active = false
        idle(0)
        assertFalse("the player opening ended the mode", model.selecting)

        longPress(b)
        assertFalse("no mode during playback", model.selecting)
        active = true
        idle(0)
        assertFalse(selecting())
    }

    @Test
    @Covers(60)
    fun aLongPressOnAnotherRowInTheModeStartsTheSelectionAgainFromIt() {
        show()
        longPress(a)
        tap(b)
        longPress(c)
        assertEquals(listOf(BLACK, BLACK, MULTI_SELECTION), listOf(a, b, c).map(::backgroundOf))
        title().assertTextEquals("1 / 3, 0.5G")
        longPress(c)
        title().assertTextEquals("1 / 3, 0.5G")
        assertTrue(selecting())
    }

    @Test
    fun aPullToRefreshEndsTheMode() {
        show()
        longPress(a)
        compose.runOnIdle { model.pullRefresh() }
        idle(0)
        assertFalse(selecting())
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000_000L
        const val HALF_GIB = 512L * 1024L * 1024L
        const val MARK_DELAY = 100L
        const val TEXT_SELECTION = 0xFFFCE205
        const val MULTI_SELECTION = 0xFF343434
        const val SELECTION = 0xFF181818
        const val BLACK = 0xFF000000
    }
}
