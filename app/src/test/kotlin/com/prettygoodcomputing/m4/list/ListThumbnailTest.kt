package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rows' thumbnails on Robolectric at xhdpi (2 px per dp), as K4's FileItemRecyclerViewAdapter binds them through
 * ThumbnailLoader: a 48x36 dp frame after the size and times of a .m4 or .mp4 row, only while thumbnails are on (quiet
 * mode) and from Android 11 on, read again when the list redraws. The loader runs on the main looper with a fake source that paints each frame
 * one colour. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListThumbnailTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val local = FakeLocalFolders()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, FreeSpace { 0L })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var model: FolderListModel

    private val folder = FakeLocalFolders.folder("Movies/t")
    private val video = url("clip a.mp4")
    private val m4 = url("clip b.m4")
    private val audio = url("clip c.mp3")

    // what the loader asked the source for: url, frame time, width in pixels
    private val made = mutableListOf<Triple<String, Long, Int>>()
    private val source = ThumbnailSource { url, timeMs, _, width ->
        made += Triple(url, timeMs, width)
        Bitmap.createBitmap(width, width * 3 / 4, Bitmap.Config.ARGB_8888).apply { eraseColor(FRAME) }
    }
    private val loader = ThumbnailLoader(
        source,
        now = { NOW },
        localDispatcher = Dispatchers.Main,
        streamingDispatcher = Dispatchers.Main,
        mainDispatcher = Dispatchers.Main,
        cacheBytes = 4 * MIB.toInt(),
    )
    private var quiet = false
    private var loaderAsks = 0

    @After
    fun cancelScope() = scope.cancel()

    private fun url(name: String) = FakeLocalFolders.fileUrl(folder, name)

    private fun show(vararg items: FileItem) {
        items.forEach { files.update(it) }
        local.listings[folder] = items.map { LocalFile(it.url, MIB, NOW) }
        settings.setSelectedFolders(listOf(folder))
        model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        compose.setContent {
            ListScreen(
                model,
                { it },
                FolderTotals(files, lists, FreeSpace { 0L }),
                onExit = {},
                thumbnails = ListThumbnails({ quiet }, { loader.also { loaderAsks++ } }),
            )
        }
        compose.runOnIdle { model.resume(BOOT_TIME) }
        idle()
    }

    // Settings closing, or a scan, redraws the list as K4's notifyDataSetChanged
    private fun redraw() {
        compose.runOnIdle { model.notifyDataSetChanged() }
        idle()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FRAME_MILLIS))
        compose.waitForIdle()
    }

    // the row merges its children's semantics, so the box is looked for in the unmerged tree
    private fun thumbnails() = compose.onAllNodesWithContentDescription(THUMBNAIL, useUnmergedTree = true)

    private fun thumbnail(url: String) =
        compose.onNode(hasContentDescription(THUMBNAIL) and hasAnyAncestor(hasTestTag(url)), useUnmergedTree = true)

    // the share of the thumbnail's pixels in the fake frame's colour
    private fun framed(url: String): Float {
        val image = thumbnail(url).captureToImage().asAndroidBitmap()
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        return pixels.count { it == FRAME }.toFloat() / pixels.size
    }

    @Test
    @Covers(13)
    fun aVideoRowShowsA48By36DpFrameOnlyWhileThumbnailsAreOn() {
        show(
            FileItem(video, duration = 600_000L),
            FileItem(m4, position = 200_000L, duration = 400_000L),
            FileItem(audio, duration = 600_000L),
        )
        assertEquals("no thumbnails outside quiet mode", 0, thumbnails().fetchSemanticsNodes().size)
        assertEquals("nothing made outside quiet mode", emptyList<Triple<String, Long, Int>>(), made)

        quiet = true
        redraw()
        assertEquals("the .mp4 and .m4 rows only", 2, thumbnails().fetchSemanticsNodes().size)
        assertEquals("48x36 dp", IntSize(96, 72), thumbnail(video).fetchSemanticsNode().size)
        assertEquals("48x36 dp", IntSize(96, 72), thumbnail(m4).fetchSemanticsNode().size)
        // K4's frame times: 3:00 into an unwatched long file, the resume point past 3 min watched; 48 dp wide
        assertEquals(listOf(Triple(video, 180_000L, 96), Triple(m4, 200_000L, 96)), made.sortedBy { it.first })
        assertEquals("the .mp4 row's frame fills its box", 1f, framed(video))
        assertEquals("the .m4 row's frame fills its box", 1f, framed(m4))

        quiet = false
        redraw()
        assertEquals("gone again once quiet mode ends", 0, thumbnails().fetchSemanticsNodes().size)

        quiet = true
        redraw()
        assertEquals("from the cache, nothing made again", 2, made.size)
        assertEquals(1f, framed(video))
    }

    @Test
    @Covers(13)
    fun aShortVideoGetsItsFrameOnceItsDurationIsRead() {
        quiet = true
        show(FileItem(video))
        assertEquals("the box shows before the duration is read", IntSize(96, 72), thumbnail(video).fetchSemanticsNode().size)
        assertEquals("empty until then", 0f, framed(video))
        assertTrue("nothing made without a duration, or the wrong frame would be kept", made.isEmpty())

        // a file under 30 s is framed at its start, the time a file with no duration gives too
        files.update(video) { it.copy(duration = 20_000L) }
        redraw()
        assertEquals(listOf(Triple(video, 0L, 96)), made)
        assertEquals(1f, framed(video))
    }

    @Test
    @Covers(406)
    @Config(sdk = [29])
    fun belowAndroid11QuietModeShowsNoThumbnailsAndNeverMakesTheLoader() {
        quiet = true
        show(
            FileItem(video, duration = 600_000L),
            FileItem(m4, position = 200_000L, duration = 400_000L),
        )
        redraw()
        assertEquals("rows as with thumbnails off", 0, thumbnails().fetchSemanticsNodes().size)
        assertEquals("the loader is never asked for", 0, loaderAsks)
        assertEquals("nothing made", emptyList<Triple<String, Long, Int>>(), made)
    }

    @Test
    @Covers(406)
    @Config(sdk = [30])
    fun fromAndroid11QuietModeShowsTheThumbnails() {
        quiet = true
        show(FileItem(video, duration = 600_000L))
        assertEquals(1, thumbnails().fetchSemanticsNodes().size)
        assertEquals(listOf(Triple(video, 180_000L, 96)), made)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000_000L
        const val FRAME_MILLIS = 16L
        const val MIB = 1024L * 1024L
        const val THUMBNAIL = "Thumbnail"
        val FRAME = Color.rgb(0x20, 0x80, 0xE0)
    }
}
