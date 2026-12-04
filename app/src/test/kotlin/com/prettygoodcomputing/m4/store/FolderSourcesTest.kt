package com.prettygoodcomputing.m4.store

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.UserHandle
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.MediaInfo
import com.prettygoodcomputing.m4.core.store.MediaInfoReader
import com.prettygoodcomputing.m4.core.store.MediaScan
import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.core.store.VolumeNames
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.shadows.StorageVolumeBuilder
import org.robolectric.shadows.util.DataSource
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class FolderSourcesTest {
    @get:Rule
    val disk = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val errors = mutableListOf<Throwable>()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, error -> errors += error }, { 0L })
    private lateinit var provider: FakeDocumentsProvider
    private val streaming = FakeStreamingFolders()
    private val saf = SafFolders(context, log)
    private val freeSpace = FreeSpace(DeviceStorage::bytesFree)
    private var files = FileItemStore(stores, { 1_000L })
    private val settings = FolderSettings(stores)
    private val lists = FileLists(files, settings, FileSorter(), saf, streaming, log, freeSpace)
    private val totals = FolderTotals(files, lists, freeSpace)
    private val scan = MediaScan(files, lists) { RetrieverMediaInfo(context, log) }

    private val folderT = FakeLocalFolders.folder("t")
    private fun urlT(name: String) = FakeLocalFolders.fileUrl(folderT, name)

    @Before
    fun setUp() {
        provider = FakeDocumentsProvider.register(disk.root)
    }

    @After
    fun tearDown() {
        ShadowMediaMetadataRetriever.reset()
        ShadowStatFs.reset()
    }

    private fun write(volume: String, path: String, bytes: Int = 1, text: String? = null): File {
        val file = File(disk.root, "$volume/$path")
        file.parentFile!!.mkdirs()
        when (text) {
            null -> file.writeBytes(ByteArray(bytes))
            else -> file.writeText(text)
        }
        return file
    }

    private fun video(url: String, duration: Long, width: Int, height: Int) {
        val source = DataSource.toDataSource(context, Uri.parse(url))
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_DURATION, duration.toString())
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, width.toString())
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, height.toString())
    }

    private fun treeOf(documentId: String): String =
        DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, documentId).toString()

    @Test
    fun aPickedFolderIsListedWithK4sUrlsSizesAndTimes() = runTest {
        val clip = write("primary", "t/clip.mp4", bytes = 300)
        clip.setLastModified(1_700_000_000_000L)
        write("primary", "t/notes.txt")

        val listing = saf.list(folderT)

        assertEquals(
            listOf(LocalFile(urlT("clip.mp4"), 300L, 1_700_000_000_000L), LocalFile(urlT("notes.txt"), 1L, File(disk.root, "primary/t/notes.txt").lastModified())),
            listing,
        )
        assertEquals(listOf(urlT("clip.mp4")), lists.refresh(folderT))
        assertEquals(300L, files[urlT("clip.mp4")].fileSize)
    }

    @Test
    fun aSafListingFeedsTheSavedDataRules() = runTest {
        write("primary", "t/a.mp4")
        val b = write("primary", "t/b.mp4")
        write("primary", "t/link.streaming", text = "media/t/far.mp4\n734003200\n1800\n")
        lists.refresh(folderT)
        assertEquals("media/t/far.mp4", files[urlT("link.streaming")].streamingUrl)
        assertEquals(1_800_000L, files[urlT("link.streaming")].duration)

        b.delete()
        assertEquals(listOf(urlT("a.mp4"), urlT("link.streaming")), lists.refresh(folderT))
        assertTrue(files[urlT("b.mp4")].deleted)

        File(disk.root, "primary/t").listFiles()!!.forEach { it.delete() }
        assertEquals(emptyList<String>(), lists.refresh(folderT))
        assertTrue(files[urlT("a.mp4")].deleted)
        assertTrue(files[urlT("link.streaming")].deleted)
    }

    @Test
    fun aFolderThatCanNoLongerBeReadCountsAsEmptyAsInK4() = runTest {
        write("primary", "t/a.mp4")
        lists.refresh(folderT)
        assertFalse(files[urlT("a.mp4")].deleted)

        provider.failing = true
        assertEquals(emptyList<LocalFile>(), saf.list(folderT))
        lists.refresh(folderT)
        assertTrue(files[urlT("a.mp4")].deleted)
    }

    @Test
    fun aSizeThatCantBeReadIsZeroAndTheFolderIsStillListed() = runTest {
        write("primary", "t/a.mp4", bytes = 300)
        provider.unreadableSizes = true

        assertEquals(listOf(LocalFile(urlT("a.mp4"), 0L, File(disk.root, "primary/t/a.mp4").lastModified())), saf.list(folderT))
    }

    @Test
    fun aFolderUrlThatIsNotATreeIsAnErrorThatARefreshLogs() = runTest {
        val notATree = "content://${FakeDocumentsProvider.AUTHORITY}/document/primary%3At"
        try {
            saf.list(notATree)
            fail("expected an error")
        } catch (_: IllegalArgumentException) {
        }

        assertEquals(emptyList<String>(), lists.refresh(notATree))
        assertTrue(errors.single() is IllegalArgumentException)
    }

    @Test
    fun aStreamingFolderNameThatCantBeDecodedRefreshesToAnEmptyList() = runTest {
        assertEquals(emptyList<String>(), lists.refresh(streaming.folder("100% Pure")))
    }

    @Test
    fun aPointerThatIsMissingOrAFolderIsNotRead() = runTest {
        write("primary", "t/dir.streaming/inner.mp4")
        assertNull(saf.readText(urlT("dir.streaming")))
        assertNull(saf.readText(urlT("gone.streaming")))
        write("primary", "t/a.streaming", text = "media/t/a.mp4\n")
        assertEquals("media/t/a.mp4\n", saf.readText(urlT("a.streaming")))
    }

    @Test
    @Covers(12)
    fun aScanReadsUnscannedLocalFilesAndMarksPortraitOnes() = runTest {
        write("primary", "t/wide.mp4", bytes = 10)
        write("primary", "t/tall.mp4", bytes = 20)
        write("primary", "t/broken.mp4", bytes = 30)
        video(urlT("wide.mp4"), 61_000L, 1920, 1080)
        video(urlT("tall.mp4"), 30_000L, 720, 1280)
        lists.refresh(folderT)

        assertTrue(scan.scan(folderT))

        with(files[urlT("wide.mp4")]) {
            assertEquals(listOf(61_000L, 1920L, 1080L, 10L), listOf(duration, width.toLong(), height.toLong(), fileSize))
            assertFalse(rotated)
            assertFalse(error)
        }
        with(files[urlT("tall.mp4")]) {
            assertEquals(listOf(30_000L, 720L, 1280L, 20L), listOf(duration, width.toLong(), height.toLong(), fileSize))
            assertTrue(rotated)
            assertFalse(error)
        }
        with(files[urlT("broken.mp4")]) {
            assertEquals(0L, duration)
            assertTrue(error)
            assertFalse(rotated)
        }

        files.save()
        files = FileItemStore(stores, { 1_000L })
        assertEquals(61_000L, files[urlT("wide.mp4")].duration)
        assertTrue(files[urlT("tall.mp4")].rotated)
    }

    @Test
    @Covers(12)
    fun aScanSkipsFilesWithADurationRemovedFilesAndStreamingFiles() = runTest {
        write("primary", "t/wide.mp4")
        write("primary", "t/gone.mp4")
        write("primary", "t/timed.streaming", text = "media/t/timed.mp4\n100\n90\n")
        write("primary", "t/untimed.streaming", text = "media/t/untimed.mp4\n")
        video(urlT("wide.mp4"), 61_000L, 1920, 1080)
        streaming.listings["s"] = listOf(StreamingFile("media/s/a.mp4", 1L, 1L, 0L, 0, 0))
        val streamingFolder = streaming.folder("s")
        lists.refresh(folderT)
        lists.refresh(streamingFolder)
        files.update(urlT("gone.mp4")) { it.copy(deleted = true) }
        val read = mutableListOf<String>()
        val counting = MediaScan(files, lists) { MediaInfoReader { url -> read += url; MediaInfo() } }

        assertFalse(counting.scan(streamingFolder))
        assertEquals(emptyList<String>(), read)

        assertTrue(counting.scan(folderT))
        assertEquals(setOf(urlT("wide.mp4"), urlT("untimed.streaming")), read.toSet())
        assertEquals(90_000L, files[urlT("timed.streaming")].duration)
        assertTrue(files[urlT("untimed.streaming")].error)

        read.clear()
        assertTrue(scan.scan(folderT))
        assertEquals(61_000L, files[urlT("wide.mp4")].duration)
        assertFalse(files[urlT("wide.mp4")].error)
    }

    @Test
    @Covers(12)
    fun aScanAskedForWhileOneRunsIsSkippedAndAPositionSavedMeanwhileIsKept() {
        write("primary", "t/a.mp4")
        write("primary", "t/b.mp4")
        runBlocking { lists.refresh(folderT) }
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking = MediaScan(files, lists) {
            MediaInfoReader { url ->
                if (url == urlT("a.mp4")) {
                    reading.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
                MediaInfo(60_000L, 1920, 1080)
            }
        }
        var first = false
        val running = thread { first = blocking.scan(folderT) }
        assertTrue(reading.await(5, TimeUnit.SECONDS))

        assertFalse(blocking.scan(folderT))
        files.update(urlT("a.mp4")) { it.copy(position = 12_000L) }
        release.countDown()
        running.join(5_000L)

        assertTrue(first)
        assertEquals(12_000L, files[urlT("a.mp4")].position)
        assertEquals(60_000L, files[urlT("a.mp4")].duration)
        assertEquals(60_000L, files[urlT("b.mp4")].duration)
    }

    @Test
    @Covers(95)
    fun totalsCountFilesFinishedFilesAndSizeWithRemovedFilesLeftOut() = runTest {
        write("primary", "t/a.mp4", bytes = 1_000)
        write("primary", "t/b.mp4", bytes = 2_000)
        write("primary", "t/c.mp4", bytes = 4_000)
        lists.refresh(folderT)
        files.update(urlT("a.mp4")) { it.copy(finished = true) }
        files.update(urlT("c.mp4")) { it.copy(finished = true) }

        assertEquals(3, totals.numberOfFiles(folderT))
        assertEquals(2, totals.numberOfFinishedFiles(folderT))
        assertEquals(7_000L, totals.folderSize(folderT))

        files.update(urlT("c.mp4")) { it.copy(deleted = true) }
        assertEquals(2, totals.numberOfFiles(folderT))
        assertEquals(1, totals.numberOfFinishedFiles(folderT))
        assertEquals(3_000L, totals.folderSize(folderT))

        val other = FakeLocalFolders.folder("never-listed")
        assertEquals(listOf(0, 0), listOf(totals.numberOfFiles(other), totals.numberOfFinishedFiles(other)))
        assertEquals(0L, totals.folderSize(other))
    }

    @Test
    @Covers(95)
    fun freeSpaceIsReadPerVolumeKeptUntilARefreshAndAdjustedAfterDeletes() = runTest {
        val block = ShadowStatFs.BLOCK_SIZE.toLong()
        ShadowStatFs.registerStats("/storage/emulated/0/Android/media", 1_000, 500, 400)
        ShadowStatFs.registerStats("/storage/ABCD-1234/Android/media", 1_000, 300, 200)
        write("primary", "t/a.mp4", bytes = 5_000)
        val card = treeOf("ABCD-1234:Movies")

        assertEquals(400 * block, totals.freeSpace(folderT))
        assertEquals(200 * block, totals.freeSpace(card))

        ShadowStatFs.registerStats("/storage/emulated/0/Android/media", 1_000, 500, 100)
        assertEquals(400 * block, totals.freeSpace(folderT))
        totals.adjustFreeSpace(folderT, 5_000L)
        assertEquals(400 * block + 5_000L, totals.freeSpace(folderT))

        lists.refresh(folderT)
        assertEquals(100 * block, totals.freeSpace(folderT))
        assertEquals(200 * block, totals.freeSpace(card))

        ShadowStatFs.registerStats("/storage/emulated/0/Android/media", 1_000, 500, 50)
        lists.setOptions(folderT, SelectedFolderOptions(sortBy = SortBy.DATE.prefValue))
        assertEquals(50 * block, totals.freeSpace(folderT))

        assertEquals(0L, totals.freeSpace(streaming.folder("s")))
        totals.adjustFreeSpace(treeOf("EEEE-0000:Films"), 5_000L)
        ShadowStatFs.registerStats("/storage/EEEE-0000/Android/media", 1_000, 10, 10)
        assertEquals(10 * block, totals.freeSpace(treeOf("EEEE-0000:Films")))
        assertEquals(0L, FreeSpace { error("unreadable") }.of(folderT))
    }

    @Test
    @Covers(96)
    fun aRemovableVolumesNameIsSavedAndStillShownOnceItIsUnplugged() {
        val storage = shadowOf(context.getSystemService(StorageManager::class.java))
        val volume = StorageVolumeBuilder("card", File("/storage/ABCD-1234"), "SanDisk", UserHandle.getUserHandleForUid(0), "mounted")
            .setFsUuid("ABCD-1234")
            .setIsRemovable(true)
            .build()
        storage.addStorageVolume(volume)
        val card = treeOf("ABCD-1234:Movies")
        val names = VolumeNames(stores) { DeviceStorage.volumeName(context, it) }

        assertEquals("Movies", LibraryText.formatFolderName(card, names::name))
        assertEquals(
            "SanDisk",
            context.getSharedPreferences(VolumeNames.STORAGE_VOLUME, Context.MODE_PRIVATE).getString("ABCD-1234", null),
        )

        storage.resetStorageVolumeList()
        val afterRestart = VolumeNames(stores) { DeviceStorage.volumeName(context, it) }
        assertEquals("SanDisk", afterRestart.saved(card))
        assertEquals("Movies", LibraryText.formatFolderName(card, afterRestart::name))
    }

    @Test
    @Covers(96)
    fun aVolumeWithNoKnownNameShowsItsIdInstead() {
        val names = VolumeNames(stores) { DeviceStorage.volumeName(context, it) }

        assertEquals("EEEE-0000:Films", LibraryText.formatFolderName(treeOf("EEEE-0000:Films"), names::name))
        assertEquals(
            "0123abcd://Films",
            LibraryText.formatFolderName(treeOf("0123abcd-0000-1111-2222-333344445555:Films"), names::name),
        )
        assertEquals("t", LibraryText.formatFolderName(folderT, names::name))
        assertEquals("", names.saved(treeOf("EEEE-0000:Films")))
    }
}
