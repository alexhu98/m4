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
 * The last played file prepared when the first folder's list loads, as K4's onListFragmentFileListUpdated asks the
 * player to prepareItem, over the real saved data and file lists with fake local folders. MainActivity sends each
 * request on only while the player is closed. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class LastVideoPreloadTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val local = FakeLocalFolders()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, FreeSpace { 0L })
    private val prepared = mutableListOf<Pair<String, List<String>>>()

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")

    @After
    fun cancelScope() = scope.cancel()

    private fun url(folder: String, name: String) = FakeLocalFolders.fileUrl(folder, name)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun launch(lastPlayItem: String): FolderListModel {
        local.listings[folderT] = listOf("t1.mp4", "t2.mp4", "t3.mp4").map { LocalFile(url(folderT, it), MIB, NOW) }
        local.listings[folderU] = listOf("u1.mp4", "u2.mp4").map { LocalFile(url(folderU, it), MIB, NOW) }
        settings.setSelectedFolders(listOf(folderT, folderU))
        settings.setLastSelectedFolder(folderT)
        settings.setLastPlayItem(lastPlayItem)
        val model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        model.onPrepare = { url, list -> prepared += url to list }
        model.resume(BOOT_TIME)
        idle()
        return model
    }

    @Test
    @Covers(30)
    fun theFirstFoldersListPreparesTheLastPlayedFileWithIt() {
        val tFiles = listOf("t1.mp4", "t2.mp4", "t3.mp4").map { url(folderT, it) }
        val model = launch(url(folderT, "t2.mp4"))

        assertEquals(listOf(url(folderT, "t2.mp4") to tFiles), prepared)

        model.refresh()
        idle()
        assertEquals("each time the list loads again", 2, prepared.size)
        assertEquals(url(folderT, "t2.mp4") to tFiles, prepared.last())
    }

    @Test
    @Covers(30)
    fun noOtherFolderPreparesAndNeitherDoesAFirstFolderWithoutTheFile() {
        val model = launch(url(folderU, "u1.mp4"))
        assertEquals("the first folder doesn't hold the last played file", emptyList<Pair<String, List<String>>>(), prepared)

        model.selectFolder(1)
        idle()
        assertEquals(listOf(url(folderU, "u1.mp4"), url(folderU, "u2.mp4")), model.fileList(folderU))
        assertEquals("only the first folder prepares", emptyList<Pair<String, List<String>>>(), prepared)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000L
        const val MIB = 1_048_576L
    }
}
