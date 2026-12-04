package com.prettygoodcomputing.m4.list

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Each folder's selected file across launches, over the real saved data: one launch's FolderListModel selects, the
 * next launch's, built afresh over the same SharedPreferences, reads it back, as K4's mSelectedItemMap from
 * DataStore.getLastSelectedItems with the last played file in the last folder on top. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class SelectionAcrossLaunchesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val local = FakeLocalFolders()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")

    private class Launch(val settings: FolderSettings, val model: FolderListModel)

    @After
    fun cancelScope() = scope.cancel()

    private fun url(folder: String, name: String) = FakeLocalFolders.fileUrl(folder, name)

    private fun list(folder: String, vararg names: String) {
        local.listings[folder] = names.map { LocalFile(url(folder, it), MIB, NOW) }
    }

    // a new process: every store and the model built again over the same saved data, then resumed
    private fun launch(): Launch {
        val stores = SharedPreferencesStores(context)
        val files = FileItemStore(stores) { NOW }
        val settings = FolderSettings(stores)
        val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
        val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, FreeSpace { 0L })
        val model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        model.resume(BOOT_TIME)
        idle()
        return Launch(settings, model)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun select(model: FolderListModel, folder: String, url: String) {
        model.tap(folder, url)
        idle()
    }

    private fun folders() {
        list(folderT, "t1.mp4", "t2.mp4", "t3.mp4")
        list(folderU, "u1.mp4", "u2.mp4", "u3.mp4")
        FolderSettings(SharedPreferencesStores(context)).setSelectedFolders(listOf(folderT, folderU))
    }

    @Test
    @Covers(4)
    fun eachFolderKeepsItsSelectedFileAcrossLaunches() {
        folders()
        val first = launch().model
        select(first, folderT, url(folderT, "t2.mp4"))
        select(first, folderU, url(folderU, "u3.mp4"))

        val next = launch().model
        assertEquals(url(folderT, "t2.mp4"), next.highlight(folderT))
        assertEquals(url(folderU, "u3.mp4"), next.highlight(folderU))
        next.selectFolder(0)
        idle()
        assertEquals(url(folderT, "t2.mp4"), next.selectedItem())
        next.selectFolder(1)
        idle()
        assertEquals(url(folderU, "u3.mp4"), next.selectedItem())
    }

    @Test
    @Covers(4)
    fun theLastPlayedFileIsPreselectedInTheLastSelectedFolderOnly() {
        folders()
        val first = launch()
        select(first.model, folderU, url(folderU, "u3.mp4"))
        select(first.model, folderT, url(folderT, "t2.mp4"))
        first.settings.setLastPlayItem(url(folderT, "t3.mp4"))

        val next = launch().model
        assertEquals("the last played file, in the last selected folder", url(folderT, "t3.mp4"), next.highlight(folderT))
        assertEquals(url(folderU, "u3.mp4"), next.highlight(folderU))

        val third = launch()
        third.settings.setLastPlayItem(url(folderU, "u1.mp4"))
        val fourth = launch().model
        assertEquals("a last played file in another folder changes nothing", url(folderU, "u3.mp4"), fourth.highlight(folderU))
        assertEquals("nor the last selected folder's selection", url(folderT, "t2.mp4"), fourth.highlight(folderT))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000L
        const val MIB = 1_048_576L
    }
}
