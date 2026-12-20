package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.player.ListMediaButtons
import com.prettygoodcomputing.m4.core.player.ListVolumeDown
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.player.PlayerVolume
import com.prettygoodcomputing.m4.player.ScreenBrightness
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
 * FileLists and FolderTotals, with SAF folders faked: the title and subtitle, Refresh, the play button, its ring and
 * its long press, the toolbar tap, volume up and down, with the blank screen's and the second press at 0's callbacks, the
 * media keys, and the connected remote's glyph after the subtitle. The keys go through the activity's window. File names
 * are synthetic.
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
    private var free = FREE
    private val freeSpace = FreeSpace { free }
    private val lists = FileLists(files, settings, FileSorter(), local, streaming, log, freeSpace)
    private val totals = FolderTotals(files, lists, freeSpace)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val played = mutableListOf<Pair<String, List<String>>>()
    private val volumeCalls = mutableListOf<String>()
    private var stops = 0
    private var exits = 0
    private val brightnessSteps = mutableListOf<Boolean>()
    private lateinit var model: FolderListModel

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")

    private var level = 5
    private var now = BOOT_TIME
    private var blank = false
    private var reveals = 0
    private var secondPresses = 0
    private var remoteConnected by mutableStateOf(false)

    private val volume = object : PlayerVolume {
        override val volume get() = level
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
        val buttons = ListMediaButtons(ClockTimers(), DOUBLE_TAP_MILLIS, model::playListedSelection) { stops++ }
        compose.setContent {
            ListScreen(
                model,
                { LibraryText.formatFolderName(it) { _, _ -> "" } },
                totals,
                onExit = { exits++ },
                onMediaButton = buttons::press,
                onMediaButtonRelease = buttons::release,
                volume = volume,
                brightness = ScreenBrightness { brightnessSteps += it },
                volumeDown = ListVolumeDown { now },
                onSecondVolumeDownAtZero = { secondPresses++ },
                blankScreenShown = { blank },
                onRevealBlankScreen = {
                    blank = false
                    reveals++
                },
                remoteConnected = { remoteConnected },
            )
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
    @Covers(314)
    fun aConnectedRemotesGlyphFollowsTheSubtitleAfterASpaceAsTallAsItsCapitalsOnItsBaselineInItsColour() {
        list(folderU)
        remoteConnected = true
        show(folderU)
        compose.onNodeWithTag(REMOTE_INDICATOR_TAG).assertIsDisplayed()

        val image = subtitle().captureToImage().asAndroidBitmap()
        val lit = (0 until image.width).filter { x -> (0 until image.height).any { y -> Color.red(image.getPixel(x, y)) > LIT } }
        val glyphStart = lit.last { it - 1 !in lit && lit.any { x -> x < it } }
        val textEnd = lit.last { it < glyphStart }
        val paint = Paint().apply {
            textSize = 12f * DENSITY
            typeface = Typeface.DEFAULT
        }
        val space = paint.measureText(" ")
        val capHeight = -paint.ascent() * 0.75f
        assertTrue("gap ${glyphStart - textEnd} after a space of $space", glyphStart - textEnd - 1 in (space - 2).toInt()..(space + 3).toInt())
        // "10.7G Free": every letter stands on the baseline
        val textRows = rows(image, 0 until glyphStart)
        val glyphRows = rows(image, glyphStart until image.width)
        assertTrue("bottom ${glyphRows.last} on the text's ${textRows.last}", glyphRows.last - textRows.last in -1..1)
        assertTrue("height ${glyphRows.count()} as the capitals' $capHeight", glyphRows.count() - capHeight in -1.5f..1.5f)
        assertTrue("width ${lit.last() - glyphStart + 1}", lit.last() - glyphStart + 1 - capHeight * GLYPH_RATIO in -1.5f..1.5f)
        // the dot's middle, solid, in the subtitle's 70% white over the toolbar
        val dot = Color.red(image.getPixel((glyphStart + lit.last()) / 2, glyphRows.last - (capHeight * 4.5f / 19f).toInt()))
        assertTrue("dot $dot", dot in 184..194)
    }

    @Test
    @Covers(314)
    fun withNoSubtitleTextAConnectedRemoteShowsNoGlyph() {
        remoteConnected = true
        show()
        subtitle().assertTextEquals("\u00A0")
        compose.onNodeWithTag(REMOTE_INDICATOR_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(314)
    fun theGlyphComesAndGoesWithTheRemotesConnection() {
        list(folderU)
        remoteConnected = false
        show(folderU)
        subtitle().assertTextEquals("10.7G Free")
        compose.onNodeWithTag(REMOTE_INDICATOR_TAG).assertDoesNotExist()

        remoteConnected = true
        compose.waitForIdle()
        compose.onNodeWithTag(REMOTE_INDICATOR_TAG).assertIsDisplayed()
        remoteConnected = false
        compose.waitForIdle()
        compose.onNodeWithTag(REMOTE_INDICATOR_TAG).assertDoesNotExist()
    }

    // the rows in which any pixel of the columns is lit
    private fun rows(image: Bitmap, columns: IntRange) =
        (0 until image.height).filter { y -> columns.any { x -> Color.red(image.getPixel(x, y)) > LIT } }.let { it.first()..it.last() }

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
        free = 2 * FREE

        compose.onNodeWithContentDescription("Refresh").performClick()
        compose.waitForIdle()
        refreshing(true)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        refreshing(false)
        subtitle().assertTextEquals("2, 2.0G, 21.4G Free")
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
        // rescan, the button plays the first; the rescans are the hour-away ones, as the toolbar's Refresh would select
        // the first file of the changed list (row 415)
        played.clear()
        list(folderT, "clip a.mp4", "clip c.mp4", "clip d.mp4")
        repeat(2) {
            compose.runOnIdle {
                model.pause(BOOT_TIME)
                model.resume(BOOT_TIME + ListRules.AUTO_REFRESH_TIME + 1)
            }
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
    fun thePlayButtonHasMaterialsOnePixelRingLighterAtTheTopOverItsFill() {
        list(folderT, "clip a.mp4")
        show(folderT)
        val button = playButton().captureToImage().asAndroidBitmap()
        val middle = button.width / 2
        val top = Color.red(button.getPixel(middle, 0))
        val bottom = Color.red(button.getPixel(middle, button.height - 1))
        assertTrue("ring at the top: $top", top in 175..190)
        assertTrue("ring at the bottom: $bottom", bottom in 150..170)
        assertTrue("darker at the bottom", bottom < top)
        listOf(1, button.height - 2).forEach { y ->
            val fill = Color.red(button.getPixel(middle, y))
            assertTrue("fill at $y: $fill", fill in 0x22..0x2D)
        }
    }

    @Test
    fun aSwipeOnTheToolbarOfMoreThan48DpStepsTheBrightnessBrighterToTheRight() {
        list(folderT, "clip a.mp4")
        show(folderT)
        val toolbar = compose.onNodeWithTag(TOOLBAR_TAP_TAG)
        toolbar.performTouchInput { swipe(Offset(100f, centerY), Offset(300f, centerY), 200) }
        idle(TAP_CONFIRM_MILLIS)
        toolbar.performTouchInput { swipe(Offset(400f, centerY), Offset(200f, centerY), 200) }
        idle(TAP_CONFIRM_MILLIS)
        toolbar.performTouchInput { swipe(Offset(100f, centerY), Offset(190f, centerY), 100) }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals("the 90 px swipe is too short", listOf(true, false), brightnessSteps)
        assertEquals("a swipe is no tap", 0, exits)
        compose.onNodeWithTag(DRAWER_TAG).assertIsNotDisplayed()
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

    @Test
    @Covers(295)
    fun volumeUpUnderTheBlankScreenOnlyRemovesItAndTheNextOnePlays() {
        list(folderT, "clip a.mp4")
        show(folderT)
        blank = true
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(1, reveals)
        assertEquals("nothing plays", 0, played.size)
        assertEquals("nor the volume", emptyList<String>(), volumeCalls)

        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(1, reveals)
        assertEquals(listOf(url(folderT, "clip a.mp4")), played.map { it.first })
    }

    @Test
    @Covers(287)
    fun atZeroASecondVolumeDownWithinFiveSecondsIsTheSecondPressAndDoesntLower() {
        show()
        level = 1
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        level = 0
        now += ListVolumeDown.DOUBLE_TAP - 1
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(1, secondPresses)
        assertEquals("only the first lowers", listOf("lower"), volumeCalls)

        now += ListVolumeDown.DOUBLE_TAP
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(1, secondPresses)
        assertEquals(listOf("lower", "lower"), volumeCalls)
    }

    // K4's session in the list: Play and Play/Pause play the saved selection only while it's listed, Stop exits, the rest
    // do nothing
    @Test
    @Covers(251)
    fun mediaPlayPlaysTheListedSelectionStopExitsAndTheOtherMediaKeysDoNothing() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        val all = listOf(url(folderT, "clip a.mp4"), url(folderT, "clip b.mp4"))
        settings.setLastSelectedItems(mapOf(folderT to all[1]))
        show(folderT)
        listOf(
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_RECORD,
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK,
        ).forEach(::press)
        idle(DOUBLE_TAP_MILLIS * 2)
        assertEquals(emptyList<Pair<String, List<String>>>(), played)

        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        assertEquals(listOf(all[1] to all), played)
        press(KeyEvent.KEYCODE_HEADSETHOOK)
        assertEquals(1, played.size)
        idle(DOUBLE_TAP_MILLIS)
        assertEquals(listOf(all[1] to all, all[1] to all), played)
        press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        idle(DOUBLE_TAP_MILLIS * 2)
        assertEquals(2, played.size)
        assertTrue(dispatch(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK, 0)))
        idle(DOUBLE_TAP_MILLIS * 2)
        assertTrue(dispatch(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK, 1)))
        assertTrue(dispatch(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK, 0)))
        idle(DOUBLE_TAP_MILLIS * 2)
        assertEquals(2, played.size)
        assertTrue(dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK)))
        val canceledUp = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK)
        assertTrue(dispatch(KeyEvent.changeFlags(canceledUp, KeyEvent.FLAG_CANCELED)))
        idle(DOUBLE_TAP_MILLIS * 2)
        assertEquals(2, played.size)
        assertEquals(0, stops)

        press(KeyEvent.KEYCODE_MEDIA_STOP)
        assertEquals(1, stops)
        assertEquals(0, exits)
    }

    // unlike the play button, no first file stands in for a selection that isn't listed
    @Test
    @Covers(251)
    fun mediaPlayDoesNothingWhenTheSelectionIsntListed() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to url(folderT, "gone.mp4")))
        show(folderT)
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        assertEquals(emptyList<Pair<String, List<String>>>(), played)
        playButton().performClick()
        assertEquals(listOf(url(folderT, "clip a.mp4")), played.map { it.first })
    }

    private companion object {
        const val DOUBLE_TAP_MILLIS = 300L
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000_000L
        const val GIB = 1024L * 1024L * 1024L
        const val FREE = 11_489_037_517L // 10.7G

        // well past GestureDetector's double-tap timeout, which confirms a single tap
        const val TAP_CONFIRM_MILLIS = 1_000L

        // xhdpi
        const val DENSITY = 2f

        // a pixel of the subtitle's text or the glyph over the toolbar's #222222
        const val LIT = 80

        // the glyph's path is 15.55 wide and 19 tall
        const val GLYPH_RATIO = 15.55f / 19f
    }
}
