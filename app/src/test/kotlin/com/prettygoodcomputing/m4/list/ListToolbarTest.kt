package com.prettygoodcomputing.m4.list

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.player.PlayerVolume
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
 * The list's toolbar, play button and volume keys on Robolectric at xhdpi (2 px per dp) over the real saved data,
 * FileLists and FolderTotals, with SAF folders faked: the title and subtitle, Refresh, the play button and its long
 * press, the toolbar tap, volume up and down. The keys go through the activity's window. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListToolbarTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val local = FakeLocalFolders()
    private val streaming = FakeStreamingFolders()
    private var reports = 0
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> reports++ }, { 0L })
    private val freeSpace = FreeSpace { FREE }
    private val lists = FileLists(files, settings, FileSorter(), local, streaming, log, freeSpace)
    private val totals = FolderTotals(files, lists, freeSpace)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val played = mutableListOf<Pair<String, List<String>>>()
    private val volumeCalls = mutableListOf<String>()
    private var exits = 0
    private lateinit var model: FolderListModel

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")

    private val volume = object : PlayerVolume {
        override val volume = 5
        override val maxVolume = 15

        override fun raise() {
            volumeCalls += "raise"
        }

        override fun lower() {
            volumeCalls += "lower"
        }
    }

    @After
    fun cancelScope() = scope.cancel()

    private fun url(folder: String, name: String) = FakeLocalFolders.fileUrl(folder, name)

    private fun list(folder: String, vararg names: String, size: Long = GIB) {
        local.listings[folder] = names.map { LocalFile(url(folder, it), size, NOW) }
    }

    private fun show(vararg folders: String) {
        settings.setSelectedFolders(folders.toList())
        model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        model.onPlay = { url, files -> played += url to files }
        compose.setContent {
            ListScreen(model, { LibraryText.formatFolderName(it) { _, _ -> "" } }, totals, onExit = { exits++ }, volume = volume)
        }
        compose.runOnIdle { model.resume(BOOT_TIME) }
        idle(0)
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun subtitle() = compose.onNodeWithTag(LIST_SUBTITLE_TAG)

    private fun playButton() = compose.onNodeWithTag(PLAY_BUTTON_TAG)

    private fun refreshing(expected: Boolean) =
        compose.onNodeWithTag(REFRESH_INDICATOR_TAG).assert(SemanticsMatcher.expectValue(Refreshing, expected))

    private fun dispatch(event: KeyEvent): Boolean {
        var handled = false
        compose.runOnUiThread { handled = compose.activity.dispatchKeyEvent(event) }
        compose.waitForIdle()
        return handled
    }

    // a press and its release, each taken by the list
    private fun press(keyCode: Int) {
        assertTrue("down", dispatch(KeyEvent(KeyEvent.ACTION_DOWN, keyCode)))
        assertTrue("up", dispatch(KeyEvent(KeyEvent.ACTION_UP, keyCode)))
    }

    @Test
    @Covers(5)
    fun theSubtitleShowsFinishedOverTotalTheFolderSizeAndALocalFoldersFreeSpace() {
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")
        streaming.listings["s"] = listOf(StreamingFile("media/s/d.mp4", GIB / 2, NOW, 0L, 0, 0))
        files.update(FileItem(url(folderT, "clip b.mp4"), finished = true))
        show(folderT, streaming.folder("s"))
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("t")
        subtitle().assertTextEquals("1 / 3, 3.0G, 10.7G Free")

        compose.onNodeWithTag(FOLDER_PAGE_TAG).performTouchInput { swipeLeft() }
        idle(0)
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("s")
        subtitle().assertTextEquals("1, 0.5G")
    }

    @Test
    @Covers(5)
    fun anEmptyFolderShowsOnlyItsFreeSpace() {
        list(folderU)
        show(folderU)
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("u")
        subtitle().assertTextEquals("10.7G Free")
    }

    @Test
    @Covers(5)
    fun withNoFolderTheTitleIsTheAppsNameOverABlankSubtitle() {
        show()
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("M4")
        subtitle().assertTextEquals("\u00A0")
    }

    @Test
    @Covers(20)
    fun refreshWithNoFolderListsNothing() {
        local.error = IllegalArgumentException("no folder to list")
        show()
        compose.onNodeWithContentDescription("Refresh").performClick()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals(0, reports)
        assertEquals(0, exits)
    }

    @Test
    @Covers(20)
    fun refreshRescansTheFolderWithTheSpinnerAndKeepsTheSelection() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        refreshing(false)
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")

        compose.onNodeWithContentDescription("Refresh").performClick()
        compose.waitForIdle()
        refreshing(true)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        refreshing(false)
        compose.onNodeWithTag(url(folderT, "clip c.mp4")).assertIsDisplayed()
        subtitle().assertTextEquals("3, 3.0G, 10.7G Free")
        assertEquals(selected, settings.lastSelectedItems()[folderT])
        assertEquals(0, exits)
    }

    @Test
    @Covers(24)
    fun thePlayButtonPlaysTheSavedSelectionOrTheFirstFileAndHidesWithNoFiles() {
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4", "clip d.mp4")
        list(folderU)
        val all = listOf("clip a.mp4", "clip b.mp4", "clip c.mp4", "clip d.mp4").map { url(folderT, it) }
        settings.setLastSelectedItems(mapOf(folderT to all[1]))
        show(folderT, folderU)
        playButton().performClick()
        assertEquals(listOf(all[1] to all), played)

        // a saved selection no longer listed: the page highlights the closest file once the list redraws on the next
        // refresh, the button plays the first
        played.clear()
        list(folderT, "clip a.mp4", "clip c.mp4", "clip d.mp4")
        repeat(2) {
            compose.onNodeWithContentDescription("Refresh").performClick()
            idle(FolderListModel.DISMISS_REFRESH_DELAY)
        }
        assertEquals(all[2], model.highlight(folderT))
        playButton().assertIsDisplayed().performClick()
        assertEquals(listOf(all[0] to listOf(all[0], all[2], all[3])), played)

        compose.onNodeWithTag(FOLDER_PAGE_TAG).performTouchInput { swipeLeft() }
        idle(0)
        playButton().assertDoesNotExist()
    }

    @Test
    @Covers(25)
    fun aLongPressOnThePlayButtonExitsWithoutPlaying() {
        list(folderT, "clip a.mp4")
        show(folderT)
        playButton().performTouchInput { longClick() }
        idle(0)
        assertEquals(1, exits)
        assertEquals(emptyList<Pair<String, List<String>>>(), played)
    }

    @Test
    @Covers(26)
    fun aTapOnTheToolbarExitsOnceNoDoubleTapCanFollowButADoubleTapOrRefreshDoesnt() {
        list(folderT, "clip a.mp4")
        show(folderT)
        compose.onNodeWithTag(TOOLBAR_TAP_TAG).performTouchInput { doubleClick() }
        idle(TAP_CONFIRM_MILLIS)
        compose.onNodeWithContentDescription("Refresh").performClick()
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(0, exits)

        compose.onNodeWithTag(LIST_TITLE_TAG).performClick()
        assertEquals(0, exits)
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(1, exits)
        assertEquals(emptyList<Pair<String, List<String>>>(), played)
    }

    @Test
    @Covers(286)
    fun volumeUpPlaysTheSelectedFileOrRaisesTheVolumeWithNoFilesAndVolumeDownLowersIt() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        list(folderU)
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT, folderU)
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(listOf(selected to listOf(url(folderT, "clip a.mp4"), selected)), played)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(listOf("lower"), volumeCalls)

        compose.onNodeWithTag(FOLDER_PAGE_TAG).performTouchInput { swipeLeft() }
        idle(0)
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(listOf("lower", "raise"), volumeCalls)
        assertEquals(1, played.size)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000_000L
        const val GIB = 1024L * 1024L * 1024L
        const val FREE = 11_489_037_517L // 10.7G

        // well past GestureDetector's double-tap timeout, which confirms a single tap
        const val TAP_CONFIRM_MILLIS = 1_000L
    }
}
