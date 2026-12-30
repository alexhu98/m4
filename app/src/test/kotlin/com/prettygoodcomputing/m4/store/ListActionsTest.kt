package com.prettygoodcomputing.m4.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.JustRemoved
import com.prettygoodcomputing.m4.core.store.ListActions
import com.prettygoodcomputing.m4.core.streaming.StreamingMedia
import com.prettygoodcomputing.m4.core.streaming.StreamingServer
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

// Move, Flag and Delete on the fake documents provider and a streaming server on localhost only
@RunWith(RobolectricTestRunner::class)
class ListActionsTest {
    @get:Rule
    val disk = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val saf = SafFolders(context, log)
    private var setting = ""
    private val streaming = StreamingMedia(StreamingServer({ setting }, log), log)
    private val freeSpace = FreeSpace { 5_000L }
    private val files = FileItemStore(stores, { 1_000L })
    private var now = 10_000_000L
    private val lists = FileLists(files, FolderSettings(stores), FileSorter(), saf, streaming, log, freeSpace, { now })
    private val actions = ListActions(files, lists, saf, streaming, freeSpace, log)

    private val folderT = FakeLocalFolders.folder("t")
    private fun urlT(name: String) = FakeLocalFolders.fileUrl(folderT, name)

    private val server = MockWebServer()
    private val posts = CopyOnWriteArrayList<String>()

    @Volatile
    private var listing = "[]"

    @Volatile
    private var answer: MockResponse = MockResponse.Builder().body("""{"success": true, "message": "done"}""").build()

    @Before
    fun setUp() {
        FakeDocumentsProvider.register(disk.root)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.method) {
                "POST" -> answer.also { posts += request.body?.utf8().orEmpty() }
                else -> MockResponse.Builder().body(if (request.target == "/api/media/s") listing else "[]").build()
            }
        }
        server.start()
        setting = server.url("/").toString()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private val serverPath get() = server.url("/").toString()
    private val folderS get() = "${serverPath}media/s/-/s"
    private fun urlS(name: String) = "${serverPath}media/s/$name"

    private fun write(name: String, bytes: Int = 1): File =
        File(disk.root, "primary/t/$name").also {
            it.parentFile!!.mkdirs()
            it.writeBytes(ByteArray(bytes))
        }

    private fun names(): List<String> = File(disk.root, "primary/t").list().orEmpty().sorted()

    private fun played(vararg urls: String) = urls.forEach { url -> files.update(url) { it.copy(finished = true, position = 5_000L) } }

    private fun assertStartedOver(vararg urls: String) = urls.forEach { url ->
        assertFalse(url, files[url].finished)
        assertEquals(url, 0L, files[url].position)
    }

    private fun assertUntouched(vararg urls: String) = urls.forEach { url ->
        assertTrue(url, files[url].finished)
        assertEquals(url, 5_000L, files[url].position)
        assertFalse(url, files[url].deleted)
    }

    private fun streamingFiles(vararg names: String) {
        listing = names.joinToString(",", "[", "]") { """{"url": "media/s/$it", "fileSize": 100, "duration": 60}""" }
    }

    private fun json(action: String, vararg urls: String) = """{"action":"$action","list":[${urls.joinToString(",") { "\"$it\"" }}]}"""

    // the action's files leave the list before its 100 ms wait, and nothing else happens until it ends
    private suspend fun TestScope.leaveTheListAtOnce(folder: String, rest: List<String>, action: suspend () -> Unit) {
        val before = names()
        val job = launch { action() }
        runCurrent()
        assertEquals(rest, lists.cached(folder))
        assertEquals(before, names())
        assertEquals(emptyList<String>(), posts)
        testScheduler.advanceTimeBy(ListActions.INTERACTIVE_DELAY - 1)
        assertEquals(emptyList<String>(), posts)
        job.join()
    }

    @Test
    fun anActionWhoseScreenClosesRunsToItsEndAndSavesItsRecords() = runTest {
        write("a.mp4")
        lists.refresh(folderT)
        files.save()
        val job = launch { actions.delete(listOf(urlT("a.mp4"))) }
        runCurrent()
        assertTrue(actions.isRunning)

        job.cancel()
        job.join()

        assertFalse(actions.isRunning)
        assertEquals(emptyList<String>(), names())
        assertTrue("saved", FileItemStore(stores) { 1_000L }[urlT("a.mp4")].deleted)
    }

    // the player's counts line reads the playing file's folder's cached list: a streaming folder's is kept under its link
    // and name, which the file's URL doesn't give
    @Test
    @Covers(411)
    fun theCachedListOfAFilesFolderIsFoundForLocalAndStreamingFiles() = runTest {
        assertEquals(emptyList<String>(), lists.cachedFolderOf(urlT("a.mp4")))
        assertEquals(emptyList<String>(), lists.cachedFolderOf(urlS("a.mp4")))
        write("a.mp4")
        write("b.mp4")
        lists.refresh(folderT)
        streamingFiles("c.mp4", "d.mp4")
        lists.refresh(folderS)
        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp4")), lists.cachedFolderOf(urlT("b.mp4")))
        assertEquals(listOf(urlS("c.mp4"), urlS("d.mp4")), lists.cachedFolderOf(urlS("d.mp4")))
        assertEquals(emptyList<String>(), lists.cachedFolderOf("${serverPath}media/x/c.mp4"))
    }

    @Test
    @Covers(411)
    fun readingAFilesFolderEndsNoWindowAndKeepsNoRemovedFileOffTheCachedList() = runTest {
        write("a.mp4")
        write("b.mp4")
        lists.refresh(folderT)
        lists.hide(listOf(urlT("a.mp4")))
        assertEquals(listOf(urlT("b.mp4")), lists.cachedFolderOf(urlT("b.mp4")))

        now += JustRemoved.JUST_REMOVED_TIME + 1
        assertEquals(listOf(urlT("b.mp4")), lists.cachedFolderOf(urlT("b.mp4")))
        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp4")), lists.cached(folderT))
    }

    @Test
    @Covers(64)
    fun moveTakesTheFilesOffTheListAndLeavesAMovedMarkerOnceForEachLocalFile() = runTest {
        write("a.mp4")
        write("b.mp3")
        write("c.mp4")
        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp3"), urlT("c.mp4")), lists.refresh(folderT))
        played(urlT("a.mp4"), urlT("b.mp3"), urlT("c.mp4"))

        leaveTheListAtOnce(folderT, listOf(urlT("c.mp4"))) { actions.move(listOf(urlT("a.mp4"), urlT("b.mp3"))) }

        assertEquals(listOf("a.mp4", "a.mp4_moved.txt", "b.mp3", "b.mp3_moved.txt", "c.mp4"), names())
        assertStartedOver(urlT("a.mp4"), urlT("b.mp3"))
        assertUntouched(urlT("c.mp4"))
        assertEquals(listOf(urlT("c.mp4")), lists.refresh(folderT))

        played(urlT("a.mp4"))
        actions.move(listOf(urlT("a.mp4")))
        assertEquals(listOf("a.mp4", "a.mp4_moved.txt", "b.mp3", "b.mp3_moved.txt", "c.mp4"), names())
        assertStartedOver(urlT("a.mp4"))
    }

    @Test
    @Covers(64)
    fun aLocalFileThatIsGoneIsNotMovedOrStartedOver() = runTest {
        write("a.mp4").also { lists.refresh(folderT) }.delete()
        played(urlT("a.mp4"))

        actions.move(listOf(urlT("a.mp4")))

        assertEquals(emptyList<String>(), names())
        assertUntouched(urlT("a.mp4"))
    }

    @Test
    @Covers(64, 106)
    fun aStreamingMoveIsPostedForAllTheFilesAndStartsThemOverEvenWhenTheServerFails() = runTest {
        streamingFiles("a.mp4", "b.mp4", "c.mp4")
        assertEquals(listOf(urlS("a.mp4"), urlS("b.mp4"), urlS("c.mp4")), lists.refresh(folderS))
        played(urlS("a.mp4"), urlS("b.mp4"), urlS("c.mp4"))

        leaveTheListAtOnce(folderS, listOf(urlS("c.mp4"))) { actions.move(listOf(urlS("a.mp4"), urlS("b.mp4"))) }

        assertEquals(listOf(json("MOVE", urlS("a.mp4"), urlS("b.mp4"))), posts)
        assertStartedOver(urlS("a.mp4"), urlS("b.mp4"))
        assertUntouched(urlS("c.mp4"))

        played(urlS("c.mp4"))
        answer = MockResponse.Builder().code(500).build()
        actions.move(listOf(urlS("c.mp4")))
        assertStartedOver(urlS("c.mp4"))

        played(urlS("a.mp4"))
        server.close()
        actions.move(listOf(urlS("a.mp4")))
        assertStartedOver(urlS("a.mp4"))
    }

    @Test
    @Covers(65)
    fun flagTakesTheFilesOffTheListAndLeavesAFlaggedMarkerOnceForEachLocalFile() = runTest {
        write("a.mp4")
        write("b.m3")
        write("c.mp4")
        assertEquals(listOf(urlT("a.mp4"), urlT("b.m3"), urlT("c.mp4")), lists.refresh(folderT))
        played(urlT("a.mp4"), urlT("b.m3"), urlT("c.mp4"))

        leaveTheListAtOnce(folderT, listOf(urlT("a.mp4"))) { actions.flag(listOf(urlT("b.m3"), urlT("c.mp4"))) }

        assertEquals(listOf("a.mp4", "b.m3", "b.m3_flagged.txt", "c.mp4", "c.mp4_flagged.txt"), names())
        assertStartedOver(urlT("b.m3"), urlT("c.mp4"))
        assertUntouched(urlT("a.mp4"))

        actions.flag(listOf(urlT("c.mp4")))
        assertEquals(listOf("a.mp4", "b.m3", "b.m3_flagged.txt", "c.mp4", "c.mp4_flagged.txt"), names())
    }

    @Test
    @Covers(65, 106)
    fun aStreamingFlagIsPostedForAllTheFilesAndStartsThemOverEvenWhenTheServerFails() = runTest {
        streamingFiles("a.mp4", "b.mp4")
        lists.refresh(folderS)
        played(urlS("a.mp4"), urlS("b.mp4"))

        leaveTheListAtOnce(folderS, listOf(urlS("b.mp4"))) { actions.flag(listOf(urlS("a.mp4"))) }

        assertEquals(listOf(json("FLAG", urlS("a.mp4"))), posts)
        assertStartedOver(urlS("a.mp4"))
        assertUntouched(urlS("b.mp4"))

        answer = MockResponse.Builder().body("not json").build()
        actions.flag(listOf(urlS("b.mp4")))
        assertStartedOver(urlS("b.mp4"))
    }

    @Test
    @Covers(68)
    fun deleteRemovesLocalFilesAtOnceAndLeavesAMarkerForAllButM4AndMp4() = runTest {
        write("a.mp4", bytes = 100)
        write("b.M4", bytes = 200)
        write("c.mp3", bytes = 300)
        write("d.m3u8", bytes = 400)
        write("e.mpd", bytes = 500)
        write("f.mp4")
        lists.refresh(folderT)
        val deleted = listOf(urlT("a.mp4"), urlT("b.M4"), urlT("c.mp3"), urlT("d.m3u8"), urlT("e.mpd"))
        played(*deleted.toTypedArray(), urlT("f.mp4"))
        assertEquals(5_000L, freeSpace.of(folderT))

        leaveTheListAtOnce(folderT, listOf(urlT("f.mp4"))) { actions.delete(deleted) }

        assertEquals(
            listOf("c.mp3_deleted.txt", "d.m3u8_deleted.txt", "d.ts_deleted.txt", "e.mpd_deleted.txt", "e.ts_deleted.txt", "f.mp4"),
            names(),
        )
        deleted.forEach { url ->
            assertTrue(url, files[url].deleted)
            assertStartedOver(url)
        }
        assertUntouched(urlT("f.mp4"))
        assertEquals(6_500L, freeSpace.of(folderT))
        assertEquals(listOf(urlT("f.mp4")), lists.cached(folderT))
    }

    @Test
    @Covers(68)
    fun aLocalFileThatIsAlreadyGoneIsLeftAsItIs() = runTest {
        write("a.mp3").also { lists.refresh(folderT) }.delete()
        played(urlT("a.mp3"))

        actions.delete(listOf(urlT("a.mp3")))

        assertEquals(emptyList<String>(), names())
        assertUntouched(urlT("a.mp3"))
        assertEquals(5_000L, freeSpace.of(folderT))
    }

    @Test
    @Covers(68, 106)
    fun aStreamingDeleteIsPostedAndMarksTheFilesRemovedOnAnyAnswerButNoneOnAFailure() = runTest {
        streamingFiles("a.mp4", "b.mp4", "c.mp4")
        lists.refresh(folderS)
        played(urlS("a.mp4"), urlS("b.mp4"), urlS("c.mp4"))

        leaveTheListAtOnce(folderS, listOf(urlS("b.mp4"), urlS("c.mp4"))) { actions.delete(listOf(urlS("a.mp4"))) }

        assertEquals(listOf(json("DELETE", urlS("a.mp4"))), posts)
        assertTrue(files[urlS("a.mp4")].deleted)
        assertStartedOver(urlS("a.mp4"))

        answer = MockResponse.Builder().body("""{"success": false, "message": "busy"}""").build()
        actions.delete(listOf(urlS("b.mp4")))
        assertTrue(files[urlS("b.mp4")].deleted)

        answer = MockResponse.Builder().code(404).build()
        actions.delete(listOf(urlS("c.mp4")))
        assertUntouched(urlS("c.mp4"))
    }

    @Test
    @Covers(92)
    fun removedFilesStayOffRefreshesForThreeMinutesAfterTheLastAction() = runTest {
        write("a.mp4")
        write("b.mp4")
        write("c.mp4")
        lists.refresh(folderT)

        actions.move(listOf(urlT("a.mp4")))
        now += 2 * 60_000L
        actions.flag(listOf(urlT("b.mp4")))
        now += 2 * 60_000L
        assertEquals(listOf(urlT("c.mp4")), lists.refresh(folderT))

        now += JustRemoved.JUST_REMOVED_TIME - 2 * 60_000L
        assertEquals(listOf(urlT("c.mp4")), lists.refresh(folderT))
        now += 1
        assertEquals(listOf(urlT("a.mp4"), urlT("b.mp4"), urlT("c.mp4")), lists.refresh(folderT))
    }

    @Test
    @Covers(92)
    fun onceTheWindowIsOverAGoneFileLeavesTheListAndAFileStillThereComesBack() = runTest {
        write("a.mp4")
        val b = write("b.mp4")
        write("c.mp4")
        lists.refresh(folderT)

        actions.move(listOf(urlT("a.mp4"), urlT("b.mp4")))
        b.delete()

        now += JustRemoved.JUST_REMOVED_TIME + 1
        assertEquals(listOf(urlT("a.mp4"), urlT("c.mp4")), lists.cached(folderT))
    }

    @Test
    @Covers(92)
    fun aCachedListReadInTheWindowKeepsItsRemovedFilesOffUntilTheNextRefresh() = runTest {
        write("a.mp4")
        write("b.mp4")
        write("c.mp4")
        lists.refresh(folderT)

        actions.delete(listOf(urlT("a.mp4")))
        actions.move(listOf(urlT("b.mp4")))
        assertEquals(listOf(urlT("c.mp4")), lists.cached(folderT))

        now += JustRemoved.JUST_REMOVED_TIME + 1
        assertEquals(listOf(urlT("c.mp4")), lists.cached(folderT))
        assertEquals(listOf(urlT("b.mp4"), urlT("c.mp4")), lists.refresh(folderT))
    }

    @Test
    @Covers(68)
    fun anActionRunsToItsEndWhenItsCallerIsCancelled() = runTest {
        write("a.mp3")
        write("b.mp3")
        lists.refresh(folderT)

        val job = launch { actions.delete(listOf(urlT("a.mp3"), urlT("b.mp3"))) }
        runCurrent()
        job.cancel()
        job.join()

        assertEquals(listOf("a.mp3_deleted.txt", "b.mp3_deleted.txt"), names())
        assertTrue(files[urlT("b.mp3")].deleted)
    }

    @Test
    @Covers(92)
    fun aRemovedStreamingFileTheServerListsAgainComesBackAtOnceAndTheOthersAfterTheWindow() = runTest {
        streamingFiles("a.mp4", "b.mp4")
        lists.refresh(folderS)

        actions.delete(listOf(urlS("a.mp4")))
        actions.move(listOf(urlS("b.mp4")))
        assertEquals(emptyList<String>(), lists.cached(folderS))

        assertEquals(listOf(urlS("a.mp4")), lists.refresh(folderS))
        assertFalse(files[urlS("a.mp4")].deleted)

        now += JustRemoved.JUST_REMOVED_TIME + 1
        assertEquals(listOf(urlS("a.mp4"), urlS("b.mp4")), lists.cached(folderS))
    }
}
