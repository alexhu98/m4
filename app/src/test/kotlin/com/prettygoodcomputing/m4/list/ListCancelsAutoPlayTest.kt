package com.prettygoodcomputing.m4.list

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import com.prettygoodcomputing.m4.testing.FakeTimers
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The list's actions that cancel auto play, as K4's MainActivity calls cancelAutoPlay from each (row 277): a page
 * selected or its swipe ended, Refresh, the pull down, the sort and portrait options, a tap, a long press, Select All,
 * Flag and Delete All Finished, and the rescan of a page they emptied; opening the list, loading and scanning its
 * folder, and the player closing to it cancel nothing. Over the real saved data and file lists with fake local folders;
 * file names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class ListCancelsAutoPlayTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val local = FakeLocalFolders()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, FreeSpace { 0L })
    private val timers = FakeTimers()
    private var cancels = 0

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")
    private val t1 = FakeLocalFolders.fileUrl(folderT, "t1.mp4")
    private val t2 = FakeLocalFolders.fileUrl(folderT, "t2.mp4")

    @After
    fun cancelScope() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun launch(): FolderListModel {
        local.listings[folderT] = listOf(t1, t2).map { LocalFile(it, MIB, NOW) }
        local.listings[folderU] = listOf(LocalFile(FakeLocalFolders.fileUrl(folderU, "u1.mp4"), MIB, NOW))
        settings.setSelectedFolders(listOf(folderT, folderU))
        settings.setLastSelectedFolder(folderT)
        settings.setLastPlayItem(t2)
        val model = FolderListModel(settings, files, lists, { true }, scope, EmptyCoroutineContext, timers) { NOW }
        model.onAction = { cancels++ }
        model.resume(BOOT_TIME)
        idle()
        return model
    }

    private fun assertCancels(what: String, action: (FolderListModel) -> Unit) {
        val model = launch()
        cancels = 0
        action(model)
        idle()
        assertTrue(what, cancels > 0)
    }

    @Test
    @Covers(277)
    fun openingTheListLoadingAndScanningItAndThePlayerClosingCancelNothing() {
        val model = launch()
        assertEquals(listOf(t1, t2), model.fileList(folderT))

        model.playerClosed(t2)
        model.notifyDataSetChanged()
        model.resume(BOOT_TIME + 1_000)
        idle()

        assertEquals(0, cancels)
    }

    @Test
    @Covers(277)
    fun eachOfTheListsActionsCancelsAutoPlay() {
        assertCancels("a page selected") { it.selectFolder(1) }
        assertCancels("a swipe of the pages ended") { it.pageScrollEnded() }
        assertCancels("Refresh") { it.refresh() }
        assertCancels("the pull down") { it.pullRefresh() }
        assertCancels("a sort") { it.sortBy(SortBy.DATE) }
        assertCancels("portrait first") { it.togglePortraitFirst() }
        assertCancels("an Audio Effects pick") { it.setEffectsMode(EffectsMode.LOUD) }
        assertCancels("a long press") { it.longPress(folderT, t1) }
        assertCancels("Select All") { it.selectAll() }
        assertCancels("Flag All Finished") { it.flagAllFinished() }
        assertCancels("Delete All Finished") { it.deleteAllFinished() }
    }

    @Test
    @Covers(277)
    fun aTapCancelsAutoPlayBeforeItPlays() {
        val model = launch()
        cancels = 0
        var cancelsAtPlay = -1
        model.onPlay = { _, _ -> cancelsAtPlay = cancels }

        model.tap(folderT, t1)
        idle()

        assertEquals(1, cancelsAtPlay)
    }

    @Test
    @Covers(277)
    fun aPageThatFlagAllFinishedEmptiedIsRescannedASecondLaterWhichCancelsAgain() {
        val model = launch()
        files.updateAll(listOf(t1, t2)) { items -> items.map { it.copy(finished = true) } }
        cancels = 0

        model.flagAllFinished()
        idle()
        assertEquals(1, cancels)

        timers.advanceTo(timers.now + FolderListModel.REFRESH_DELAY - 1)
        assertEquals(1, cancels)
        timers.advanceTo(timers.now + 1)
        idle()
        assertEquals(2, cancels)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000L
        const val MIB = 1_048_576L
    }
}
