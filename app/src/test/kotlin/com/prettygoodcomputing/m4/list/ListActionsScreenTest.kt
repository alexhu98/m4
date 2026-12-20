package com.prettygoodcomputing.m4.list

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.player.OverlayText
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.ListActions
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
import com.prettygoodcomputing.m4.core.store.StreamingAction
import com.prettygoodcomputing.m4.core.store.StreamingFileActions
import com.prettygoodcomputing.m4.core.store.StreamingResult
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import java.net.URLDecoder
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
 * The list's actions on Robolectric at xhdpi over the real saved data, FileLists and ListActions, with SAF folders and
 * the streaming server faked, everything on the main looper: the selection bar's Move, Flag, Rotate and Delete, the
 * toolbar's Flag All Finished and Delete All Finished, and the rescan of an emptied page. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListActionsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val local = FakeLocalFolders()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val freeSpace = FreeSpace { 0L }
    private val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, freeSpace)
    private val posts = mutableListOf<StreamingAction>()
    private val server = object : StreamingFileActions {
        override suspend fun execute(action: StreamingAction, list: List<String>): StreamingResult? {
            posts += action
            return StreamingResult(true, "")
        }
    }
    private val actions = ListActions(files, lists, local, server, freeSpace, log, EmptyCoroutineContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var model: FolderListModel

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderZ = FakeLocalFolders.folder("zed")
    private fun url(folder: String, name: String) = FakeLocalFolders.fileUrl(folder, name)
    private val a = url(folderT, "clip a.mp4")
    private val b = url(folderT, "clip b.mp3")
    private val c = url(folderT, "clip c.mp4")

    @After
    fun cancelScope() = scope.cancel()

    private fun list(folder: String, vararg names: String) {
        local.listings[folder] = names.map { LocalFile(url(folder, it), GIB, NOW) }
    }

    private fun names(folder: String): List<String> =
        local.listings[folder].orEmpty().map { URLDecoder.decode(it.url, "UTF-8").substringAfterLast("/") }

    private fun show(vararg folders: String = arrayOf(folderT)) {
        settings.setSelectedFolders(folders.toList())
        model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers(), actions) { NOW }
        compose.setContent {
            ListScreen(model, { LibraryText.formatFolderName(it) { _, _ -> "" } }, FolderTotals(files, lists, freeSpace), onExit = {})
        }
        compose.runOnIdle { model.resume(BOOT_TIME) }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun select(vararg urls: String) {
        compose.onNodeWithTag(urls.first()).performTouchInput { longClick() }
        idle(0)
        urls.drop(1).forEach(::tap)
    }

    private fun shown(url: String) = compose.onAllNodesWithTag(url).fetchSemanticsNodes().isNotEmpty()

    private fun finished(vararg urls: String) = urls.forEach { files.update(FileItem(it, finished = true, position = 5_000L)) }

    private fun refreshing(expected: Boolean) =
        compose.onNodeWithTag(REFRESH_INDICATOR_TAG).assert(SemanticsMatcher.expectValue(Refreshing, expected))

    @Test
    @Covers(67)
    fun rotateEndsTheModeAndTurnsEachSelectedFilesRotatedFlagOverAfter100Ms() {
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4")
        files.update(FileItem(c, rotated = true))
        show()
        val order = model.fileList(folderT)
        select(a, c)
        tap(ROTATE_TAG)
        assertFalse("the mode ended", model.selecting)
        assertEquals("not yet", listOf(false, false, true), listOf(a, b, c).map { files[it].rotated })
        idle(FolderListModel.COROUTINE_INTERACTIVE_DELAY)
        assertEquals(listOf(true, false, false), listOf(a, b, c).map { files[it].rotated })
        compose.onNodeWithTag(a).assert(hasText(OverlayText.ROTATED_MARK, substring = true))
        compose.onNodeWithTag(c).assert(hasText(OverlayText.ROTATED_MARK, substring = true).not())
        assertEquals("the rows keep their places", order, model.fileList(folderT))
    }

    @Test
    fun moveFlagAndDeleteTakeTheSelectedRowsOffAtOnceEndTheModeAndActAfter100Ms() {
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4")
        show()
        select(a)
        tap(MOVE_TAG)
        assertFalse("the mode ended", model.selecting)
        assertFalse(shown(a))
        compose.onNodeWithTag(LIST_SUBTITLE_TAG).assertTextEquals("2, 2.0G")
        assertEquals("nothing yet", 3, local.listings[folderT]!!.size)
        idle(ListActions.INTERACTIVE_DELAY)
        assertTrue("clip a.mp4_moved.txt" in names(folderT))

        select(b)
        tap(FLAG_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        assertTrue("clip b.mp3_flagged.txt" in names(folderT))

        select(c)
        tap(DELETE_SELECTED_TAG)
        assertFalse(shown(c))
        idle(ListActions.INTERACTIVE_DELAY)
        assertFalse("clip c.mp4" in names(folderT))
        assertTrue(files[c].deleted)
        assertEquals(emptyList<StreamingAction>(), posts)
    }

    @Test
    @Covers(69)
    fun anActionThatEmptiesThePageRescansIt1sLaterWithoutTheSpinnerAndClearsItsSelection() {
        list(folderT, "clip a.mp4", "clip b.mp3")
        settings.setLastSelectedItems(mapOf(folderT to b))
        show()
        select(a, b)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        assertEquals("", settings.lastSelectedItems()[folderT])
        list(folderT, "clip n.mp4")

        idle(FolderListModel.REFRESH_DELAY - CLICK_SLACK)
        assertEquals(emptyList<String>(), model.fileList(folderT))
        refreshing(false)
        idle(CLICK_SLACK * 2)
        assertEquals(listOf(url(folderT, "clip n.mp4")), model.fileList(folderT))
        refreshing(false)
        assertTrue(shown(url(folderT, "clip n.mp4")))
    }

    @Test
    @Covers(69)
    fun anActionThatLeavesRowsDoesntRescanAndAPullCancelsAPendingRescan() {
        list(folderT, "clip a.mp4", "clip b.mp3")
        show()
        select(a)
        tap(FLAG_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        list(folderT, "clip a.mp4", "clip b.mp3", "clip n.mp4")
        idle(FolderListModel.REFRESH_DELAY * 2)
        assertEquals(listOf(b), model.fileList(folderT))

        select(b)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.pullRefresh() }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        val pulled = model.fileList(folderT)
        assertEquals(listOf(url(folderT, "clip n.mp4")), pulled)
        local.listings[folderT] = emptyList()
        idle(FolderListModel.REFRESH_DELAY)
        assertEquals("no second scan from the action", pulled, model.fileList(folderT))
    }

    @Test
    @Covers(71)
    fun flagAllFinishedFlagsTheFoldersFinishedFilesAndHidesForAFolderStartingWithZ() {
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4")
        list(folderZ, "clip z.mp4")
        finished(a, c)
        show(folderT, folderZ)
        compose.onNodeWithTag(FLAG_ALL_FINISHED_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(b), model.fileList(folderT))
        compose.onNodeWithTag(LIST_SUBTITLE_TAG).assertTextEquals("1, 1.0G")
        idle(ListActions.INTERACTIVE_DELAY)
        assertTrue(names(folderT).containsAll(listOf("clip a.mp4_flagged.txt", "clip c.mp4_flagged.txt")))
        assertFalse("clip b.mp3_flagged.txt" in names(folderT))
        assertEquals("flagged files start over", listOf(false, false), listOf(a, c).map { files[it].finished })

        compose.runOnIdle { model.selectFolder(1) }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("zed")
        assertEquals(0, compose.onAllNodesWithTag(FLAG_ALL_FINISHED_TAG).fetchSemanticsNodes().size)
        compose.onNodeWithTag(DELETE_ALL_FINISHED_TAG).assertExists()
    }

    @Test
    @Covers(72)
    fun deleteAllFinishedDeletesTheFoldersFinishedFilesWithNoConfirm() {
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4")
        finished(a, b)
        show()
        compose.onNodeWithTag(DELETE_ALL_FINISHED_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(c), model.fileList(folderT))
        idle(ListActions.INTERACTIVE_DELAY)
        assertEquals(listOf("clip c.mp4", "clip b.mp3_deleted.txt"), names(folderT))
        assertTrue(files[a].deleted && files[b].deleted)
        assertFalse(files[c].deleted)
        assertTrue(shown(c))
    }

    // MainActivity.deleteFiles (MainActivity.kt:1427-1440) with deleteAllFinished's folder (1472): both types while the
    // finished files count, and one type without them, so the page is rescanned 1 s on though rows are left
    @Test
    @Covers(70)
    fun deleteAllFinishedThatLeavesOneTypeInAMixedFolderRescansItAfter1s() {
        val jav = url(folderT, "AB CDE-1.mp4")
        list(folderT, "AB CDE-1.mp4", "clip a.mp4", "clip b.mp3")
        finished(jav)
        settings.setLastSelectedItems(mapOf(folderT to b))
        show()
        compose.onNodeWithTag(DELETE_ALL_FINISHED_TAG).performClick()
        compose.waitForIdle()
        idle(ListActions.INTERACTIVE_DELAY)
        assertTrue(files[jav].deleted)
        assertEquals("", settings.lastSelectedItems()[folderT])
        list(folderT, "clip a.mp4", "clip b.mp3", "clip n.mp4")

        idle(FolderListModel.REFRESH_DELAY - CLICK_SLACK)
        assertEquals(listOf(a, b), model.fileList(folderT))
        idle(CLICK_SLACK * 2)
        assertEquals(listOf(a, b, url(folderT, "clip n.mp4")), model.fileList(folderT))
        refreshing(false)
    }

    // the rescan's other cases fall to refreshIfEmpty: both types left unfinished, and the selection bar's Delete, which
    // passes no folder (MainActivity.kt:1302), so K4 counts no types
    @Test
    @Covers(70)
    fun aDeleteThatLeavesBothTypesOrComesFromTheSelectionBarDoesntRescan() {
        val jav = url(folderT, "AB CDE-1.mp4")
        list(folderT, "AB CDE-1.mp4", "clip a.mp4", "clip b.mp3", "clip c.mp4")
        finished(c)
        settings.setLastSelectedItems(mapOf(folderT to b))
        show()
        compose.onNodeWithTag(DELETE_ALL_FINISHED_TAG).performClick()
        compose.waitForIdle()
        idle(ListActions.INTERACTIVE_DELAY)
        assertTrue(files[c].deleted)
        list(folderT, "AB CDE-1.mp4", "clip a.mp4", "clip b.mp3", "clip n.mp4")
        idle(FolderListModel.REFRESH_DELAY * 2)
        assertEquals(listOf(jav, a, b), model.fileList(folderT))
        assertEquals(b, settings.lastSelectedItems()[folderT])

        select(jav)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        assertTrue(files[jav].deleted)
        idle(FolderListModel.REFRESH_DELAY * 2)
        assertEquals(listOf(a, b), model.fileList(folderT))
    }

    // the selected file that leaves falls to the row now shown in its place in the page's own order, which a record
    // changed after the list drew (here a rotated file, portrait first) leaves as it was (P5-D63, P5-D101)
    @Test
    @Covers(17)
    fun aDeletedSelectionFallsToTheRowShownInItsPlaceThoughARecordChangedSinceTheListDrew() {
        val (d, e) = listOf("clip d.mp4", "clip e.mp4").map { url(folderT, it) }
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4", "clip d.mp4", "clip e.mp4")
        show()
        files.update(FileItem(d, rotated = true))
        select(c)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.notifyDataSetChanged() }
        assertEquals(listOf(a, b, d, e), model.fileList(folderT))
        assertEquals(d, model.highlight(folderT))
    }

    @Test
    @Covers(17)
    fun aDeletedSelectionShownJustBeforeTheLastRowSelectsNone() {
        val (d, e) = listOf("clip d.mp4", "clip e.mp4").map { url(folderT, it) }
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4", "clip d.mp4", "clip e.mp4")
        show()
        files.update(FileItem(e, rotated = true))
        select(d)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.notifyDataSetChanged() }
        assertEquals(listOf(a, b, c, e), model.fileList(folderT))
        assertEquals("", model.highlight(folderT))
    }

    @Test
    @Covers(17)
    fun bySizeADeletedSelectionAfterAFileAboveItFinishedFallsToTheRowShownInItsPlace() {
        val d = url(folderT, "clip d.mp4")
        local.listings[folderT] = listOf(a to 1L, b to 2L, c to 3L, d to 4L).map { (url, gib) -> LocalFile(url, gib * GIB, NOW) }
        lists.setOptions(folderT, SelectedFolderOptions(sortBy = SortBy.SIZE.prefValue))
        show()
        assertEquals("smallest first", listOf(a, b, c, d), model.fileList(folderT))
        finished(a)
        select(b)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.notifyDataSetChanged() }
        assertEquals(listOf(a, c, d), model.fileList(folderT))
        assertEquals(c, model.highlight(folderT))
    }

    @Test
    @Covers(17)
    fun withRowsAboveItDeletedTooTheSelectionFallsToTheNextRowLeft() {
        val (d, e) = listOf("clip d.mp4", "clip e.mp4").map { url(folderT, it) }
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4", "clip d.mp4", "clip e.mp4")
        show()
        select(b, c)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.notifyDataSetChanged() }
        assertEquals(listOf(a, d, e), model.fileList(folderT))
        assertEquals(d, model.highlight(folderT))
    }

    @Test
    @Covers(17)
    fun aRescanThatAddsARowAboveKeepsADeletedSelectionOnTheRowShownInItsPlace() {
        val (b2, d, e) = listOf("clip b2.mp4", "clip d.mp4", "clip e.mp4").map { url(folderT, it) }
        list(folderT, "clip a.mp4", "clip b.mp3", "clip c.mp4", "clip d.mp4", "clip e.mp4")
        show()
        select(c)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.notifyDataSetChanged() }
        assertEquals(d, model.highlight(folderT))

        local.listings[folderT] = local.listings[folderT].orEmpty() + LocalFile(b2, GIB, NOW)
        compose.runOnIdle {
            model.pause(BOOT_TIME)
            model.resume(BOOT_TIME + ListRules.AUTO_REFRESH_TIME + 1)
        }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals(listOf(a, b, b2, d, e), model.fileList(folderT))
        assertEquals(d, model.highlight(folderT))
    }

    @Test
    @Covers(17)
    fun aNewSortKeepsADeletedSelectionOnTheRowShownInItsPlace() {
        val (d, e) = listOf("clip d.mp4", "clip e.mp4").map { url(folderT, it) }
        local.listings[folderT] = listOf(a to 5L, b to 4L, c to 3L, d to 1L, e to 2L).map { (url, gib) -> LocalFile(url, gib * GIB, NOW) }
        show()
        assertEquals(listOf(a, b, c, d, e), model.fileList(folderT))
        select(c)
        tap(DELETE_SELECTED_TAG)
        idle(ListActions.INTERACTIVE_DELAY)
        compose.runOnIdle { model.notifyDataSetChanged() }
        assertEquals(d, model.highlight(folderT))

        compose.runOnIdle { model.sortBy(SortBy.SIZE) }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals("smallest first", listOf(d, e, b, a), model.fileList(folderT))
        assertEquals(d, model.highlight(folderT))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000_000L
        const val GIB = 1024L * 1024L * 1024L

        // more than a click and the waits for idle move the clock on (about 60 ms and 16 ms a frame)
        const val CLICK_SLACK = 200L
    }
}
