package com.prettygoodcomputing.m4.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.KeyValueEditor
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.core.store.KeyValueStores
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SavedDataTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val writes = CountingStores(SharedPreferencesStores(context))
    private var now = 1_000L
    private val errors = mutableListOf<Throwable>()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, error -> errors += error }, { now })
    private val local = FakeLocalFolders()
    private val streaming = FakeStreamingFolders()
    private var sorter = FileSorter()
    private var files = FileItemStore(writes, { now })
    private var settings = FolderSettings(writes)
    private var lists = FileLists(files, settings, sorter, local, streaming, log, FreeSpace { 0L })

    private val folderT = FakeLocalFolders.folder("t")
    private val folderU = FakeLocalFolders.folder("u")
    private fun urlT(name: String) = FakeLocalFolders.fileUrl(folderT, name)
    private fun urlU(name: String) = FakeLocalFolders.fileUrl(folderU, name)

    private fun listT(vararg names: String) {
        local.listings[folderT] = names.mapIndexed { i, name -> LocalFile(urlT(name), 1_000L * (i + 1), 100L + i) }
    }

    // a new start of the app: the records come back from SharedPreferences only
    private fun restart() {
        files = FileItemStore(writes, { now })
        settings = FolderSettings(writes)
        sorter = FileSorter()
        lists = FileLists(files, settings, sorter, local, streaming, log, FreeSpace { 0L })
    }

    private fun savedJson(url: String): String? =
        context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE).getString(url, null)

    @Test
    @Covers(84)
    fun everyFilePropertyIsSavedUnderK4sKeysAndReadBack() {
        val url = urlT("clip.mp4")
        val item = FileItem(
            url = url,
            position = 61_000L,
            duration = 1_800_000L,
            width = 720,
            height = 1280,
            rotated = true,
            resizeMode = 3,
            scaleFactor = 1.25f,
            finished = true,
            fileSize = 734_003_200L,
            error = true,
            lastModified = 1_700_000_000_000L,
            streamingUrl = "media/t/clip.mp4",
        )
        now = 5_000L
        files.update(item)
        files.save()

        val json = JSONObject(savedJson(url)!!)
        val keys = json.keys().asSequence().toList()
        assertEquals(
            listOf("url", "alt", "position", "duration", "width", "height", "rotated", "resizeMode", "scaleFactor",
                "finished", "fileSize", "deleted", "error", "lastModified", "streamingUrl", "lastUpdated"),
            keys,
        )
        assertEquals(5_000L, json.getLong("lastUpdated"))

        restart()
        assertEquals(item, files[url])
    }

    @Test
    @Covers(84)
    fun aRecordThatCantBeReadStartsFromTheDefaults() {
        val url = urlT("clip.mp4")
        context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE).edit().putString(url, "{not json").commit()
        assertEquals(FileItem(url), files[url])
    }

    @Test
    @Covers(87)
    fun aSaveWritesOnlyTheFilesThatChanged() = runTest {
        listT("a.mp4", "b.mp4", "c.mp4")
        lists.refresh(folderT)
        files.save()
        assertEquals(setOf(urlT("a.mp4"), urlT("b.mp4"), urlT("c.mp4")), writes.written.toSet())
        val lastUpdate = files.databaseLastUpdateTime()

        writes.written.clear()
        now = 9_000L
        files.update(urlT("b.mp4")) { it.copy(position = 42_000L) }
        files.update(urlT("c.mp4")) { it.copy(fileSize = it.fileSize) }
        files.save()
        assertEquals(listOf(urlT("b.mp4")), writes.written)
        assertEquals(9_000L, files.databaseLastUpdateTime())
        assertTrue(lastUpdate < 9_000L)

        writes.written.clear()
        now = 10_000L
        files.save()
        assertEquals(emptyList<String>(), writes.written)
        assertEquals(9_000L, files.databaseLastUpdateTime())
    }

    @Test
    @Covers(87)
    fun filesToggledFinishedFromTheListAreSaved() = runTest {
        listT("a.mp4", "b.mp4")
        lists.refresh(folderT)
        files.save()
        writes.written.clear()

        now = 20_000L
        files.updateAll(ListRules.toggleFinished(listOf(files[urlT("a.mp4")])))
        files.save()
        assertEquals(listOf(urlT("a.mp4")), writes.written)
        assertEquals(20_000L, files[urlT("a.mp4")].lastUpdated)

        restart()
        assertTrue(files[urlT("a.mp4")].finished)
        assertFalse(files[urlT("b.mp4")].finished)
    }

    @Test
    @Covers(87)
    fun aFileListedButNeverChangedIsNotWritten() {
        files[urlT("new.mp4")]
        files.save()
        assertEquals(emptyList<String>(), writes.written)
        assertNull(savedJson(urlT("new.mp4")))
    }

    @Test
    @Covers(88)
    fun filesGoneFromTheListingAreMarkedRemoved() = runTest {
        listT("a.mp4", "b.mp4", "c.mp4")
        local.listings[folderU] = listOf(LocalFile(urlU("x.mp4"), 5L, 5L))
        lists.refresh(folderT)
        lists.refresh(folderU)
        files.save()

        listT("a.mp4", "b.mp4")
        val shown = lists.refresh(folderT)

        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp4")), shown)
        assertTrue(files[urlT("c.mp4")].deleted)
        assertNull(savedJson(urlT("c.mp4")))
        assertFalse(files[urlU("x.mp4")].deleted)
        assertTrue(savedJson(urlU("x.mp4")) != null)
    }

    @Test
    @Covers(88)
    fun anEmptyListingFromTheServerRemovesNothing() = runTest {
        val folder = streaming.folder("s")
        streaming.listings["s"] = listOf(
            StreamingFile("media/s/a.mp4", 10L, 1L, 60L, 1920, 1080),
            StreamingFile("media/s/b.mp4", 20L, 2L, 120L, 1080, 1920),
        )
        assertEquals(listOf(streaming.fileUrl("s", "b.mp4"), streaming.fileUrl("s", "a.mp4")), lists.refresh(folder))
        files.save()
        val b = files[streaming.fileUrl("s", "b.mp4")]
        assertEquals(120_000L, b.duration)
        assertTrue(b.rotated)
        assertEquals("media/s/b.mp4", b.streamingUrl)

        streaming.listings.remove("s")
        assertEquals(emptyList<String>(), lists.refresh(folder))

        assertFalse(files[streaming.fileUrl("s", "a.mp4")].deleted)
        assertFalse(files[streaming.fileUrl("s", "b.mp4")].deleted)
        assertTrue(savedJson(streaming.fileUrl("s", "a.mp4")) != null)
    }

    @Test
    @Covers(89)
    fun aLocalFolderWithNothingPlayableRemovesAllItsRecords() = runTest {
        for (empty in listOf<List<LocalFile>?>(null, emptyList(), listOf(LocalFile(urlT("notes.txt"), 1L, 1L)))) {
            listT("a.mp4", "b.streaming")
            local.texts[urlT("b.streaming")] = "media/s/b.mp4\n2000\n90"
            local.listings[folderU] = listOf(LocalFile(urlU("x.mp4"), 5L, 5L))
            lists.refresh(folderT)
            lists.refresh(folderU)
            files.save()

            local.listings[folderT] = empty
            assertEquals(emptyList<String>(), lists.refresh(folderT))

            assertTrue(files[urlT("a.mp4")].deleted)
            assertTrue(files[urlT("b.streaming")].deleted)
            assertNull(savedJson(urlT("a.mp4")))
            assertNull(savedJson(urlT("b.streaming")))
            assertFalse(files[urlU("x.mp4")].deleted)
        }
    }

    @Test
    @Covers(89)
    fun anEmptyLocalFolderLeavesStreamingRecordsAlone() = runTest {
        val serverFile = streaming.fileUrl("s", "a.mp4")
        files.update(FileItem(serverFile, fileSize = 10L))
        files.save()
        files.cleanUpFolder(streaming.folder("s").substringBeforeLast("/-/"))
        assertFalse(files[serverFile].deleted)
    }

    @Test
    @Covers(89)
    fun aFolderThatCantBeListedKeepsItsRecords() = runTest {
        listT("a.mp4")
        lists.refresh(folderT)
        files.save()

        local.error = SecurityException("permission gone")
        assertEquals(emptyList<String>(), lists.refresh(folderT))

        assertFalse(files[urlT("a.mp4")].deleted)
        assertEquals(1, errors.size)
    }

    @Test
    @Covers(90)
    fun removedRecordsAreDroppedOnRefreshOnExitAndForAnEmptyFolder() = runTest {
        listT("a.mp4", "b.mp4", "c.mp4")
        lists.refresh(folderT)
        files.save()

        files.update(urlT("a.mp4")) { it.copy(deleted = true) }
        files.save()
        assertTrue("a plain save keeps removed records", savedJson(urlT("a.mp4")) != null)
        lists.refresh(folderT)
        assertNull("refresh drops them first", savedJson(urlT("a.mp4")))

        files.update(urlT("b.mp4")) { it.copy(deleted = true) }
        files.save(removeDeleted = true)
        assertNull("exit drops them", savedJson(urlT("b.mp4")))

        local.listings[folderT] = null
        lists.refresh(folderT)
        assertNull("an empty folder drops them", savedJson(urlT("c.mp4")))
        assertTrue(context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    @Covers(91)
    fun aRemovedFileThatComesBackStartsFresh() = runTest {
        listT("a.mp4", "b.mp4")
        lists.refresh(folderT)
        files.update(urlT("b.mp4")) { it.copy(position = 300_000L, finished = true, duration = 900_000L) }
        files.save()

        listT("a.mp4")
        lists.refresh(folderT)
        assertTrue(files[urlT("b.mp4")].deleted)

        listT("a.mp4", "b.mp4")
        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp4")), lists.refresh(folderT))
        val back = files[urlT("b.mp4")]
        assertFalse(back.deleted)
        assertFalse(back.finished)
        assertEquals(0L, back.position)
        assertEquals("the record kept in memory keeps its duration, as in K4", 900_000L, back.duration)
        files.save()
        restart()
        assertEquals(back, files[urlT("b.mp4")].copy(lastUpdated = back.lastUpdated))
    }

    @Test
    @Covers(91)
    fun aRemovedRecordReadBackFromSavedDataStartsFresh() = runTest {
        listT("a.mp4")
        lists.refresh(folderT)
        files.update(urlT("a.mp4")) { it.copy(position = 300_000L, finished = true, deleted = true) }
        files.save()
        restart()

        assertEquals(listOf(urlT("a.mp4")), lists.refresh(folderT))
        val back = files[urlT("a.mp4")]
        assertFalse(back.deleted)
        assertFalse(back.finished)
        assertEquals(0L, back.position)
    }

    @Test
    @Covers(94)
    fun eachFolderKeepsItsOwnSortPortraitAndEffectsOptions() {
        assertEquals(SelectedFolderOptions(SortBy.NAME.prefValue, true, "0"), settings.options(folderT))

        lists.setOptions(folderT, SelectedFolderOptions(SortBy.SIZE.prefValue, false, "5"))
        val server = streaming.folder("s")
        lists.setOptions(server, SelectedFolderOptions(SortBy.DURATION.prefValue))
        restart()

        assertEquals(SelectedFolderOptions(SortBy.SIZE.prefValue, false, "5"), settings.options(folderT))
        assertEquals(SortBy.SIZE, settings.options(folderT).sort)
        assertEquals(SelectedFolderOptions(), settings.options(folderU))
        assertEquals(SortBy.DURATION, settings.options(server).sort)
        val saved = context.getSharedPreferences(FolderSettings.SELECTED_FOLDER_OPTIONS, Context.MODE_PRIVATE).all.keys
        assertEquals("a streaming folder is saved under its link without its name", setOf(folderT, server.substringBeforeLast("/-/")), saved)
    }

    @Test
    @Covers(94)
    fun aFolderListIsSortedByItsOptionsAndResortedWhenTheyChange() = runTest {
        local.listings[folderT] = listOf(
            LocalFile(urlT("b.mp4"), 300L, 1L),
            LocalFile(urlT("a.mp4"), 100L, 3L),
            LocalFile(urlT("c.mp4"), 200L, 2L),
        )
        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp4"), urlT("c.mp4")), lists.refresh(folderT))

        lists.setOptions(folderT, SelectedFolderOptions(SortBy.DATE.prefValue))
        assertEquals("an options change drops the folder's list", emptyList<String>(), lists.cached(folderT))
        assertEquals(listOf(urlT("b.mp4"), urlT("c.mp4"), urlT("a.mp4")), lists.refresh(folderT))
        assertEquals(listOf(urlT("b.mp4"), urlT("c.mp4"), urlT("a.mp4")), lists.cached(folderT))

        lists.setOptions(folderT, settings.options(folderT).copy(audioEffectsMode = "4"), resort = false)
        assertEquals("an effects change keeps it", listOf(urlT("b.mp4"), urlT("c.mp4"), urlT("a.mp4")), lists.cached(folderT))
    }

    @Test
    @Covers(84)
    fun aPointerFileTakesItsLinkSizeAndDurationOnceWhenFirstListed() = runTest {
        listT("b.streaming")
        local.texts[urlT("b.streaming")] = "media/s/b.mp4\n2000\n90\n"
        lists.refresh(folderT)
        val pointer = files[urlT("b.streaming")]
        assertEquals("media/s/b.mp4", pointer.streamingUrl)
        assertEquals(2_000L, pointer.fileSize)
        assertEquals(90_000L, pointer.duration)

        local.texts[urlT("b.streaming")] = "media/s/other.mp4\n4000\n30\n"
        lists.refresh(folderT)
        assertEquals(pointer, files[urlT("b.streaming")])
    }

    @Test
    fun aChangeMadeWhileAPointerIsReadIsKept() = runTest {
        listT("b.streaming")
        local.texts[urlT("b.streaming")] = "media/s/b.mp4\n2000\n90\n"
        local.onRead = { url -> files.update(url) { it.copy(position = 42_000L, finished = true) } }
        lists.refresh(folderT)
        val pointer = files[urlT("b.streaming")]
        assertEquals(42_000L, pointer.position)
        assertTrue(pointer.finished)
        assertEquals("media/s/b.mp4", pointer.streamingUrl)
        assertEquals(2_000L, pointer.fileSize)
    }

    @Test
    fun aRecordWithAnUndefinedOrInfiniteScaleStillSaves() {
        files.update(FileItem(urlT("a.mp4"), scaleFactor = Float.NaN))
        files.update(FileItem(urlT("b.mp4"), scaleFactor = Float.POSITIVE_INFINITY))
        files.update(FileItem(urlT("c.mp4"), position = 5_000L))
        files.save()
        restart()
        assertTrue(files[urlT("a.mp4")].scaleFactor.isNaN())
        assertEquals(Float.POSITIVE_INFINITY, files[urlT("b.mp4")].scaleFactor)
        assertEquals(5_000L, files[urlT("c.mp4")].position)
    }

    private class CountingStores(private val inner: KeyValueStores) : KeyValueStores {
        val written = mutableListOf<String>()

        override fun open(name: String): KeyValueStore {
            val store = inner.open(name)
            if (name != FileItemStore.FILE_ITEMS) {
                return store
            }
            return object : KeyValueStore by store {
                override fun edit(changes: KeyValueEditor.() -> Unit) = store.edit {
                    val editor = this
                    object : KeyValueEditor by editor {
                        override fun putString(key: String, value: String) {
                            written += key
                            editor.putString(key, value)
                        }
                    }.changes()
                }
            }
        }
    }
}
