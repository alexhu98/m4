package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The list's drawer, Back and sort popup on Robolectric at xhdpi over the real saved data and FileLists, with SAF
 * folders faked: the toolbar's icon and an edge swipe open the drawer, its items act and close it, Back closes it or
 * the screen, the popup ticks the folder's order, a pick re-sorts the folder, its Audio Effects submenu saves the
 * folder's mode, and its #222222 items fill it to its square corners. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class ListDrawerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val local = FakeLocalFolders()
    private var reports = 0
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> reports++ }, { 0L })
    private val freeSpace = FreeSpace { 0L }
    private val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, freeSpace)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val calls = mutableListOf<String>()
    private lateinit var model: FolderListModel
    private var active by mutableStateOf(true)
    private var width by mutableStateOf<Dp?>(null)

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")

    @After
    fun cancelScope() = scope.cancel()

    private fun url(folder: String, name: String) = FakeLocalFolders.fileUrl(folder, name)

    private fun list(folder: String, vararg files: Pair<String, Long>) {
        local.listings[folder] = files.map { (name, size) -> LocalFile(url(folder, name), size, NOW) }
    }

    private fun show(vararg folders: String, direction: LayoutDirection = LayoutDirection.Ltr, effectsSupported: Boolean = true) {
        settings.setSelectedFolders(folders.toList())
        model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        model.onPlay = { _, _ -> calls += "play" }
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(width?.let { Modifier.width(it).fillMaxHeight() } ?: Modifier.fillMaxSize()) {
                    ListScreen(
                        model,
                        { LibraryText.formatFolderName(it) { _, _ -> "" } },
                        FolderTotals(files, lists, freeSpace),
                        onExit = { calls += "exit" },
                        onExitApp = { calls += "exit app" },
                        onBack = { calls += "back" },
                        onFolders = { calls += "folders" },
                        onSettings = { calls += "settings" },
                        active = active,
                        effectsSupported = effectsSupported,
                    )
                }
                if (!active) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(focus) { focus.requestFocus() }
                    Box(Modifier.fillMaxSize().focusRequester(focus).focusable().testTag(PLAYER))
                }
            }
        }
        compose.runOnIdle { model.resume(BOOT_TIME) }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun openDrawer() {
        compose.onNodeWithContentDescription("Open navigation drawer").performClick()
        idle(SETTLE_MILLIS)
        compose.onNodeWithTag(DRAWER_TAG).assertIsDisplayed()
    }

    private fun drawerClosed() = compose.onNodeWithTag(DRAWER_TAG).assertIsNotDisplayed()

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        idle(SETTLE_MILLIS)
    }

    private fun sortItem(text: String) = compose.onNodeWithText(text)

    @Test
    @Covers(34)
    fun theIconOpensTheDrawerWithFoldersAndSettingsAtTheTopAndExitAtTheBottomAndEachClosesIt() {
        list(folderT, "clip a.mp4" to GIB)
        show(folderT)
        drawerClosed()
        openDrawer()
        val sheet = compose.onNodeWithTag(DRAWER_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals("280 dp wide", 560f, sheet.width, 0.5f)
        val folders = compose.onNodeWithText("Folders").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val settingsItem = compose.onNodeWithText("Settings").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val exit = compose.onNodeWithText("Exit").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Folders above Settings", folders.bottom <= settingsItem.top)
        assertEquals("Exit at the bottom", sheet.bottom, exit.bottom, 1f)

        compose.onNodeWithText("Folders").performClick()
        idle(SETTLE_MILLIS)
        drawerClosed()
        openDrawer()
        compose.onNodeWithText("Settings").performClick()
        idle(SETTLE_MILLIS)
        drawerClosed()
        // the icon is no part of the toolbar's tap, which closes M4
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(listOf("folders", "settings"), calls)
    }

    @Test
    @Covers(34)
    fun aFirstLayoutWithNoWidthLeavesTheDrawerClosedOnceTheWindowHasItsWidth() = firstLayoutThenFullWidth(0.dp)

    @Test
    @Covers(34)
    fun aFirstLayoutHalfTheDrawersWidthLeavesItClosedOnceTheWindowHasItsWidth() = firstLayoutThenFullWidth(140.dp)

    private fun firstLayoutThenFullWidth(first: Dp) {
        list(folderT, "clip a.mp4" to GIB)
        width = first
        show(folderT)
        width = 800.dp
        idle(SETTLE_MILLIS)
        drawerClosed()
        compose.onNodeWithContentDescription("Open navigation drawer").assertIsDisplayed()
        openDrawer()
    }

    @Test
    @Covers(34)
    fun aSwipeFromTheLeftEdgeOpensTheDrawerAndASwipeElsewhereMovesThePages() {
        list(folderT, "clip a.mp4" to GIB)
        list(folderU, "clip b.mp4" to GIB)
        show(folderT, folderU)
        compose.onNodeWithTag(FOLDER_PAGE_TAG).performTouchInput { swipeRight(startX = centerX - 100f, endX = right) }
        idle(SETTLE_MILLIS)
        drawerClosed()
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("u")

        compose.onNode(isRoot()).performTouchInput {
            down(Offset(10f, centerY))
            repeat(10) { moveBy(Offset(30f, 0f)) }
            up()
        }
        idle(SETTLE_MILLIS)
        compose.onNodeWithTag(DRAWER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(LIST_TITLE_TAG).assertTextEquals("u")

        // a tap on the scrim closes it
        compose.onNode(isRoot()).performTouchInput { click(Offset(right - 50f, centerY)) }
        idle(SETTLE_MILLIS)
        drawerClosed()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(34)
    fun rightToLeftASwipeFromTheRightEdgeOpensTheDrawer() {
        list(folderT, "clip a.mp4" to GIB)
        show(folderT, direction = LayoutDirection.Rtl)
        compose.onNode(isRoot()).performTouchInput {
            down(Offset(10f, centerY))
            repeat(10) { moveBy(Offset(30f, 0f)) }
            up()
        }
        idle(SETTLE_MILLIS)
        drawerClosed()

        compose.onNode(isRoot()).performTouchInput {
            down(Offset(right - 10f, centerY))
            repeat(10) { moveBy(Offset(-30f, 0f)) }
            up()
        }
        idle(SETTLE_MILLIS)
        val sheet = compose.onNodeWithTag(DRAWER_TAG).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val root = compose.onNode(isRoot()).fetchSemanticsNode().boundsInRoot
        assertEquals("from the right", root.right, sheet.right, 1f)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(35)
    fun exitCallsTheAppsExitAndClosesTheDrawer() {
        show()
        openDrawer()
        compose.onNodeWithText("Exit").performClick()
        idle(SETTLE_MILLIS)
        drawerClosed()
        assertEquals(listOf("exit app"), calls)
    }

    @Test
    @Covers(36)
    fun backClosesAnOpenDrawerAndOtherwiseTheScreen() {
        list(folderT, "clip a.mp4" to GIB)
        show(folderT)
        openDrawer()
        back()
        drawerClosed()
        assertEquals(emptyList<String>(), calls)
        back()
        assertEquals(listOf("back"), calls)
    }

    @Test
    @Covers(50)
    fun theSortPopupTicksTheFoldersOrderAndAPickResortsThatFolderKeepingItsOtherOptions() {
        list(folderT, "clip a.mp4" to 3 * GIB, "clip b.mp4" to GIB, "clip c.mp4" to 2 * GIB)
        list(folderU, "clip d.mp4" to GIB)
        lists.setOptions(folderT, SelectedFolderOptions(showPortraitVideosFirst = false), resort = false)
        show(folderT, folderU)
        val byName = listOf("clip a.mp4", "clip b.mp4", "clip c.mp4").map { url(folderT, it) }
        assertEquals(byName, model.fileList(folderT))

        compose.onNodeWithContentDescription("Sort").performClick()
        compose.onNodeWithTag(SORT_POPUP_TAG).assertIsDisplayed()
        sortItem("Sort by Name").assertIsSelected()
        listOf("Sort by Date", "Sort by Size", "Sort by Duration").forEach { sortItem(it).assertIsNotSelected() }
        sortItem("Sort by Size").performClick()
        compose.onNodeWithTag(SORT_POPUP_TAG).assertDoesNotExist()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        assertEquals(listOf("clip b.mp4", "clip c.mp4", "clip a.mp4").map { url(folderT, it) }, model.fileList(folderT))
        assertEquals(SelectedFolderOptions(sortBy = SortBy.SIZE.prefValue, showPortraitVideosFirst = false), settings.options(folderT))
        assertEquals(SortBy.NAME, settings.options(folderU).sort)
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Sort by Size").assertIsSelected()
        sortItem("Sort by Name").assertIsNotSelected()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(55)
    fun thePopupsFirstItemTurnsPortraitFirstOverForThatFolderKeepingItsOtherOptions() {
        list(folderT, "clip a.mp4" to GIB, "clip b.mp4" to GIB, "clip c.mp4" to GIB)
        files.update(FileItem(url(folderT, "clip c.mp4"), rotated = true))
        list(folderU, "clip d.mp4" to GIB)
        lists.setOptions(folderT, SelectedFolderOptions(sortBy = SortBy.DATE.prefValue), resort = false)
        show(folderT, folderU)
        val portraitFirst = listOf("clip c.mp4", "clip a.mp4", "clip b.mp4").map { url(folderT, it) }
        assertEquals(portraitFirst, model.fileList(folderT))

        compose.onNodeWithContentDescription("Sort").performClick()
        val item = sortItem("Show Portrait Videos First")
        item.assertIsOn()
        assertTrue(
            "first in the popup",
            item.fetchSemanticsNode().boundsInRoot.top < sortItem("Sort by Name").fetchSemanticsNode().boundsInRoot.top,
        )
        sortItem("Sort by Date").assertIsSelected()
        item.performClick()
        compose.onNodeWithTag(SORT_POPUP_TAG).assertDoesNotExist()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        assertEquals(listOf("clip a.mp4", "clip b.mp4", "clip c.mp4").map { url(folderT, it) }, model.fileList(folderT))
        assertEquals(SelectedFolderOptions(sortBy = SortBy.DATE.prefValue, showPortraitVideosFirst = false), settings.options(folderT))
        assertTrue(settings.options(folderU).showPortraitVideosFirst)
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Show Portrait Videos First").assertIsOff()
        sortItem("Show Portrait Videos First").performClick()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals(portraitFirst, model.fileList(folderT))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(31)
    fun thePlayerOpeningOverTheListShutsTheDrawerAtOnceAndKeepsTheFocus() {
        list(folderT, "clip a.mp4" to GIB)
        show(folderT)
        openDrawer()
        compose.mainClock.autoAdvance = false
        active = false
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        drawerClosed()
        compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
        compose.onNodeWithTag(PLAYER).assertIsFocused()

        active = true
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
        compose.onNodeWithTag(PLAYER).assertDoesNotExist()
        assertEquals("the list takes the focus back", 1, compose.onAllNodes(isFocused()).fetchSemanticsNodes().size)
        compose.mainClock.autoAdvance = true
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(50)
    fun withNoFolderAPickChangesNothing() {
        show()
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Sort by Name").assertIsSelected()
        sortItem("Sort by Duration").performClick()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        compose.onNodeWithTag(SORT_POPUP_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Show Portrait Videos First").assertIsOn().performClick()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals(SortBy.NAME, settings.options("").sort)
        assertTrue(settings.options("").showPortraitVideosFirst)
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Audio Effects").performClick()
        sortItem("Off").assertIsSelected()
        sortItem("Loud").performClick()
        compose.onNodeWithTag(EFFECTS_POPUP_TAG).assertDoesNotExist()
        assertEquals(EffectsMode.OFF, settings.options("").effectsMode)
        assertFalse(model.refreshing)
        assertEquals(0, reports)
    }

    @Test
    @Covers(58)
    fun theAudioEffectsSubmenuSelectsTheFoldersModeAndAPickSavesItForThatFolderKeepingItsListAndOtherOptions() {
        list(folderT, "clip a.mp4" to 3 * GIB, "clip b.mp4" to GIB, "clip c.mp4" to 2 * GIB)
        list(folderU, "clip d.mp4" to GIB)
        val options = SelectedFolderOptions(sortBy = SortBy.SIZE.prefValue, showPortraitVideosFirst = false)
        lists.setOptions(folderT, options, resort = false)
        show(folderT, folderU)
        val bySize = listOf("clip b.mp4", "clip c.mp4", "clip a.mp4").map { url(folderT, it) }
        assertEquals(bySize, model.fileList(folderT))
        var optionChanges = 0
        settings.addOptionsListener { optionChanges++ }

        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Audio Effects").assertIsEnabled().assertHasClickAction()
        assertTrue(
            "last in the popup",
            sortItem("Sort by Duration").fetchSemanticsNode().boundsInRoot.bottom <=
                sortItem("Audio Effects").fetchSemanticsNode().boundsInRoot.top,
        )
        sortItem("Audio Effects").performClick()
        compose.onNodeWithTag(SORT_POPUP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(EFFECTS_POPUP_TAG).assertIsDisplayed()
        sortItem("Audio Effects").assertIsDisplayed().assertHasNoClickAction()
        sortItem("Off").assertIsSelected()
        listOf("Normalize", "Loud").forEach { sortItem(it).assertIsNotSelected() }
        sortItem("Loud").performClick()
        compose.onNodeWithTag(EFFECTS_POPUP_TAG).assertDoesNotExist()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        assertEquals(options.copy(audioEffectsMode = EffectsMode.LOUD.prefValue), settings.options(folderT))
        assertEquals(EffectsMode.OFF, settings.options(folderU).effectsMode)
        assertEquals("the options listeners told once", 1, optionChanges)
        assertFalse("nothing rescanned", model.refreshing)
        assertEquals(bySize, model.fileList(folderT))

        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Audio Effects").performClick()
        sortItem("Loud").assertIsSelected()
        sortItem("Off").assertIsNotSelected()
        sortItem("Normalize").performClick()
        assertEquals(EffectsMode.NORMALIZE, settings.options(folderT).effectsMode)
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Sort by Name").performClick()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals("a sort keeps the mode", EffectsMode.NORMALIZE, settings.options(folderT).effectsMode)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(58)
    fun withoutTheEffectAudioEffectsIsDisabledAndOpensNoSubmenu() {
        list(folderT, "clip a.mp4" to GIB)
        show(folderT, effectsSupported = false)
        compose.onNodeWithContentDescription("Sort").performClick()
        sortItem("Audio Effects").assertIsNotEnabled().performClick()
        compose.onNodeWithTag(SORT_POPUP_TAG).assertIsDisplayed()
        compose.onNodeWithTag(EFFECTS_POPUP_TAG).assertDoesNotExist()
        assertEquals(EffectsMode.OFF, settings.options(folderT).effectsMode)
    }

    @Test
    @Covers(58)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun withoutTheEffectAudioEffectsTextAndArrowAreGreyedToHalfAlpha() {
        show(effectsSupported = false)
        compose.onNodeWithContentDescription("Sort").performClick()
        val popup = compose.onNodeWithTag(SORT_POPUP_TAG)
        val origin = popup.fetchSemanticsNode().boundsInRoot.topLeft
        val image = popup.captureToImage().asAndroidBitmap()
        val markWidth = (48.dp.value * compose.density.density).toInt()
        val endPadding = (16.dp.value * compose.density.density).toInt()
        fun brightest(item: String, mark: Boolean): Int {
            val row = sortItem(item).fetchSemanticsNode().boundsInRoot.translate(-origin)
            val markStart = row.right.toInt() - markWidth
            val xs = if (mark) markStart until row.right.toInt() - endPadding else row.left.toInt() until markStart
            return xs.maxOf { x -> (row.top.toInt() until row.bottom.toInt()).maxOf { y -> AndroidColor.red(image.getPixel(x, y)) } }
        }

        assertTrue("an enabled item's text is white", brightest("Sort by Name", mark = false) >= 0xF0)
        assertEquals("text at half alpha on #222222", 0x90.toDouble(), brightest("Audio Effects", mark = false).toDouble(), 8.0)
        assertTrue("an enabled item's box is #AAAAAA", brightest("Sort by Name", mark = true) >= 0xA0)
        assertEquals("arrow at half alpha on #222222", 0x66.toDouble(), brightest("Audio Effects", mark = true).toDouble(), 8.0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSortPopupsItemsFillItToItsSquareCornersWithK4sItemBackground() {
        show()
        compose.onNodeWithContentDescription("Sort").performClick()
        val popup = compose.onNodeWithTag(SORT_POPUP_TAG).captureToImage().asAndroidBitmap()
        val right = popup.width - 1
        val bottom = popup.height - 1
        listOf(0 to 0, right to 0, 0 to bottom, right to bottom).forEach { (x, y) ->
            assertEquals("corner ($x, $y)", ITEM_BACKGROUND, popup.getPixel(x, y))
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aPressedSortItemKeepsK4sItemBackgroundWithNoRipple() {
        show()
        compose.onNodeWithContentDescription("Sort").performClick()
        val item = sortItem("Sort by Date")
        val text = item.fetchSemanticsNode().boundsInRoot
        val popup = compose.onNodeWithTag(SORT_POPUP_TAG).fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        item.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(PRESS_MILLIS)
        val image = compose.onNodeWithTag(SORT_POPUP_TAG).captureToImage().asAndroidBitmap()
        val x = (popup.width - 4).toInt()
        val y = (text.center.y - popup.top).toInt()
        assertEquals("pressed item at ($x, $y)", ITEM_BACKGROUND, image.getPixel(x, y))
        item.performTouchInput { cancel() }
        compose.mainClock.autoAdvance = true
    }

    private companion object {
        const val PLAYER = "player"
        const val NOW = 1_700_000_000_000L
        const val BOOT_TIME = 10_000_000L

        // well past a ripple's press fade-in
        const val PRESS_MILLIS = 500L
        const val GIB = 1024L * 1024L * 1024L
        const val ITEM_BACKGROUND = 0xFF222222.toInt()

        // past the drawer's open and close animations
        const val SETTLE_MILLIS = 1_000L

        // well past GestureDetector's double-tap timeout, which confirms a single tap
        const val TAP_CONFIRM_MILLIS = 1_000L
    }
}
