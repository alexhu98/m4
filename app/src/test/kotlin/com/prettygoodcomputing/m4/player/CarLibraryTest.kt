package com.prettygoodcomputing.m4.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.CarBrowseTree
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
import com.prettygoodcomputing.m4.store.FakeDocumentsProvider
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The browse tree as the service builds it, over M4's own folder settings and cached lists of a fake documents
 * provider's folders: the first folder's files by name whatever its sort, with K4's names and MKV hint; a Media3
 * browser's subscription is answered as Media3's default answers it.
 */
@RunWith(RobolectricTestRunner::class)
class CarLibraryTest {
    @get:Rule
    val disk = TemporaryFolder()

    private val first = tree("t")
    private val second = tree("u")
    private var carMode = false

    @Before
    fun setUp() {
        FakeDocumentsProvider.register(disk.root)
    }

    private fun tree(name: String) = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, "primary:$name").toString()

    private fun write(folder: String, name: String, bytes: Int): String {
        File(disk.root, "primary/t/$name").also {
            it.parentFile!!.mkdirs()
            it.writeBytes(ByteArray(bytes))
        }
        return DocumentsContract.buildDocumentUriUsingTree(Uri.parse(folder), "primary:t/$name").toString()
    }

    private fun library() = CarLibrary(
        CarBrowseTree(M4Application.folderSettings::selectedFolders, M4Application.fileLists::cachedByName, M4Application::folderName),
        { carMode },
    )

    private fun describe(item: MediaItem): String = with(item.mediaMetadata) {
        listOf(
            item.mediaId,
            "$title|$displayTitle|$subtitle|$description",
            "browsable=$isBrowsable playable=$isPlayable",
            "mime=${extras?.getString(CarBrowseTree.MIME_TYPE_KEY)}",
        ).joinToString(" ")
    }

    @Test
    @Covers(260, 262)
    fun theRootListsTheOtherFoldersThenTheFirstFoldersCachedFilesByNameWithK4sNamesAndMkvHint() {
        val c = write(first, "c.mp4", 1)
        val a = write(first, "a.mp4", 3)
        val b = write(first, "b.mkv.m4", 2)
        M4Application.folderSettings.setSelectedFolders(listOf(first, second))
        M4Application.fileLists.setOptions(first, SelectedFolderOptions(sortBy = SortBy.SIZE.prefValue))
        assertEquals(listOf(second), library().children(CarBrowseTree.ROOT_ID).map { it.mediaId })

        val listed = runBlocking { M4Application.fileLists.refresh(first) }
        assertNotEquals("the folder's own sort isn't by name", listOf(a, b, c), listed)
        assertEquals(
            listOf(
                "$second u|u|u|u browsable=true playable=false mime=null",
                "$a a|a|a|a browsable=false playable=true mime=null",
                "$b b.mkv|b.mkv|b.mkv|b.mkv browsable=false playable=true mime=video/x-matroska",
                "$c c|c|c|c browsable=false playable=true mime=null",
            ),
            library().children(CarBrowseTree.ROOT_ID).map(::describe),
        )
        assertEquals(listOf(a, b, c), library().children(first).map { it.mediaId })
        assertEquals(emptyList<MediaItem>(), library().children(second))

        carMode = true
        assertEquals(listOf(first, second), library().children(CarBrowseTree.ROOT_ID).map { it.mediaId })
        assertEquals(listOf(true, true), library().children(CarBrowseTree.ROOT_ID).map { it.mediaMetadata.isBrowsable })
    }

    @Test
    @Covers(260)
    fun theRootCarriesK4sTabsAndListStyleHints() {
        val library = library()
        val extras = library.rootParams.extras
        assertEquals(CarBrowseTree.ROOT_ID, library.root.mediaId)
        assertEquals(true to false, library.root.mediaMetadata.isBrowsable to library.root.mediaMetadata.isPlayable)
        assertEquals(
            mapOf(
                "android.media.browse.AUTO_TABS_OPT_IN_HINT" to true,
                "android.media.browse.CONTENT_STYLE_SUPPORTED" to true,
                "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT" to 1,
                "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT" to 1,
            ),
            extras.keySet().associateWith { @Suppress("DEPRECATION") extras.get(it) },
        )
    }

    @Test
    @Covers(260)
    fun aMedia3BrowserThatSubscribesIsToldTheChildrenChangedAsMedia3sDefault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
        val engine = PlayerEngine(context, M4Application.fileItems, M4Application.folderSettings, { it }, log, PlaylistEndCloser(FakeTimers()) {})
        val callback = PlaybackSessionCallback(
            engine,
            BluetoothPlayGuard { 10_000_000L },
            log,
            PlayingNotification.platformButtons(context),
            library = library(),
        )
        val session = MediaLibrarySession.Builder(context, SessionPlayer(engine, M4Application.fileItems, { false }, {}), callback)
            .setId("CarLibraryTest")
            .build()
        val changed = mutableListOf<String>()
        val future = MediaBrowser.Builder(context, session.token)
            .setListener(
                object : MediaBrowser.Listener {
                    override fun onChildrenChanged(browser: MediaBrowser, parentId: String, itemCount: Int, params: LibraryParams?) {
                        changed += parentId
                    }
                },
            )
            .buildAsync()
        try {
            repeat(100) { if (!future.isDone) shadowOf(Looper.getMainLooper()).idle() }
            val subscribed = future.get().subscribe(CarBrowseTree.ROOT_ID, null)
            repeat(100) { if (!subscribed.isDone) shadowOf(Looper.getMainLooper()).idle() }
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(LibraryResult.RESULT_SUCCESS, subscribed.get().resultCode)
            assertEquals(listOf(CarBrowseTree.ROOT_ID), changed)
        } finally {
            MediaController.releaseFuture(future)
            session.release()
            session.player.release()
        }
    }
}
