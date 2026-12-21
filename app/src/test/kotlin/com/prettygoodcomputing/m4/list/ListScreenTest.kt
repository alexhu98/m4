package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.LocalFolderSource
import com.prettygoodcomputing.m4.core.store.VolumeNames
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import java.time.Duration
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The list screen on Robolectric at xhdpi (2 px per dp) over the real saved data and FileLists, with SAF folders
 * faked: folder pages, the title, rows, colours, the scroll to the selection, pull to refresh, the first-visit
 * spinner and the tap that plays. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListScreenTest {
    private val animationScale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val compose = createComposeRule(animationScale)

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val local = FakeLocalFolders()

    // each listing waits for the first hold still queued, so a test can keep a rescan running
    private val holds = ArrayDeque<CompletableDeferred<Unit>>()
    private val heldLocal = object : LocalFolderSource by local {
        override suspend fun list(folder: String): List<LocalFile>? {
            holds.removeFirstOrNull()?.await()
            return local.list(folder)
        }
    }
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val lists = FileLists(files, settings, FileSorter(), heldLocal, FakeStreamingFolders(), log, FreeSpace { 0L })
    private val volumeNames = VolumeNames(stores) { uuid -> if (uuid == SD_UUID) "SD card" else null }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val played = mutableListOf<Pair<String, List<String>>>()
    private var scan: (String) -> Boolean = { false }
    private lateinit var model: FolderListModel

    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")

    @After
    fun cancelScope() = scope.cancel()

    private fun url(folder: String, name: String) = FakeLocalFolders.fileUrl(folder, name)

    private fun list(folder: String, vararg names: String, size: Long = MIB) {
        local.listings[folder] = names.map { LocalFile(url(folder, it), size, NOW) }
    }

    private fun show(vararg folders: String, shown: MutableState<Boolean> = mutableStateOf(true)) {
        settings.setSelectedFolders(folders.toList())
        model = FolderListModel(settings, files, lists, { scan(it) }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        model.onPlay = { url, files -> played += url to files }
        compose.setContent {
            val saved = rememberSaveableStateHolder()
            if (shown.value) {
                saved.SaveableStateProvider(LIST_SCREEN_KEY) {
                    ListScreen(model, { LibraryText.formatFolderName(it, volumeNames::name) }, FolderTotals(files, lists, FreeSpace { 0L }), onExit = {})
                }
            }
        }
        compose.runOnIdle { model.resume(BOOT_TIME) }
        idle(0)
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun title() = compose.onNodeWithTag(LIST_TITLE_TAG)

    // a swipe right starts clear of the left edge, where it would open the drawer
    private fun swipePages(left: Boolean) {
        compose.onRoot().performTouchInput { if (left) swipeLeft() else swipeRight(startX = centerX - width / 3f) }
        idle(0)
    }

    private fun refreshing(expected: Boolean) =
        compose.onNodeWithTag(REFRESH_INDICATOR_TAG).assert(SemanticsMatcher.expectValue(Refreshing, expected))

    private fun capture(url: String): Bitmap = compose.onNodeWithTag(url).captureToImage().asAndroidBitmap()

    private fun count(image: Bitmap, color: Long): Int {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        return pixels.count { it == color.toInt() }
    }

    // the row's top within the page, as a share of the page's height
    private fun placeInPage(url: String): Float {
        val page = compose.onNodeWithTag(FOLDER_PAGE_TAG).fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag(url).fetchSemanticsNode().boundsInRoot
        return (row.top - page.top) / page.size.height
    }

    @Test
    @Covers(1)
    fun aSwipeSwitchesFolderPages() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        list(folderU, "clip c.mp4")
        show(folderT, folderU)
        title().assertTextEquals("t")
        compose.onNodeWithTag(url(folderT, "clip a.mp4")).assertIsDisplayed()

        swipePages(left = true)
        title().assertTextEquals("u")
        compose.onNodeWithTag(url(folderU, "clip c.mp4")).assertIsDisplayed()
        assertEquals(folderU, settings.lastSelectedFolder())

        swipePages(left = false)
        title().assertTextEquals("t")
        compose.onNodeWithTag(url(folderT, "clip b.mp4")).assertIsDisplayed()
        assertEquals(folderT, settings.lastSelectedFolder())
    }

    // folders t and u shown and the frames stepped by hand, for a drag of the pages by hand; the count of the model's
    // selectFolder calls, read from the action each one starts with
    private fun showTwoFoldersForADrag(): () -> Int {
        list(folderT, "clip a.mp4")
        list(folderU, "clip c.mp4")
        show(folderT, folderU)
        var selects = 0
        model.onAction = { if (Throwable().stackTrace.any { it.methodName == "selectFolder" }) selects++ }
        compose.mainClock.autoAdvance = false
        return { selects }
    }

    // a finger down mid-page, moved by each step's px 16 ms apart, then held still for holdMillis
    private fun dragPages(steps: List<Float>, holdMillis: Long = 0) {
        compose.onRoot().performTouchInput {
            down(center)
            steps.forEach { moveBy(Offset(it, 0f), FRAME_MILLIS) }
            if (holdMillis > 0) moveBy(Offset.Zero, holdMillis)
        }
    }

    private fun lift() {
        compose.onRoot().performTouchInput { up() }
    }

    // folder u's row's left edge, 0 once its page is in place
    private fun uPageLeft(): Float = bounds(url(folderU, "clip c.mp4")).left

    private fun settle() {
        compose.mainClock.autoAdvance = true
        idle(1_000)
    }

    @Test
    @Covers(408)
    fun aShortFlingTakesTheNewFolderOnTouchUpWhileThePagesStillSlide() {
        val selects = showTwoFoldersForADrag()
        dragPages(List(3) { -60f })
        title().assertTextEquals("t")
        lift()
        repeat(4) { frame() }
        title().assertTextEquals("u")
        assertEquals(folderU, settings.lastSelectedFolder())
        assertTrue("the pages still slide: ${uPageLeft()}", uPageLeft() > 100f)

        settle()
        assertEquals(0f, uPageLeft())
        title().assertTextEquals("u")
        assertEquals(1, selects())
    }

    @Test
    @Covers(408)
    fun aSlowDragPastHalfwayTakesTheNewFolderOnTouchUpNotBefore() {
        val selects = showTwoFoldersForADrag()
        dragPages(List(20) { -50f }, holdMillis = 200)
        frame()
        title().assertTextEquals("t")
        assertNotEquals(folderU, settings.lastSelectedFolder())
        assertEquals(0, selects())

        lift()
        repeat(4) { frame() }
        title().assertTextEquals("u")
        assertEquals(folderU, settings.lastSelectedFolder())
        assertTrue("the pages still slide: ${uPageLeft()}", uPageLeft() > 100f)

        settle()
        assertEquals(0f, uPageLeft())
        assertEquals(1, selects())
    }

    @Test
    @Covers(408)
    fun aDragTakenBackUnderHalfwayKeepsTheFolder() {
        val selects = showTwoFoldersForADrag()
        dragPages(List(20) { -50f } + List(14) { 50f }, holdMillis = 200)
        lift()
        repeat(4) { frame() }
        title().assertTextEquals("t")

        settle()
        title().assertTextEquals("t")
        assertNotEquals(folderU, settings.lastSelectedFolder())
        assertEquals(0, selects())
    }

    @Test
    @Covers(408)
    fun aDragPastHalfwayFlungBackNeverTakesTheNewFolder() {
        val selects = showTwoFoldersForADrag()
        dragPages(List(22) { -50f } + List(6) { 25f })
        lift()
        repeat(30) {
            frame()
            title().assertTextEquals("t")
        }
        settle()
        title().assertTextEquals("t")
        assertNotEquals(folderU, settings.lastSelectedFolder())
        assertEquals(0, selects())
    }

    @Test
    @Covers(408)
    fun aTouchThatCatchesTheSlidingPagesKeepsTheNewFolderWhileItHolds() {
        showTwoFoldersForADrag()
        dragPages(List(3) { -60f })
        lift()
        repeat(4) { frame() }
        title().assertTextEquals("u")

        compose.onRoot().performTouchInput { down(center) }
        repeat(10) {
            frame()
            title().assertTextEquals("u")
        }
        lift()
        settle()
        val shown = if (compose.onNodeWithTag(url(folderU, "clip c.mp4")).isDisplayed()) folderU else folderT
        assertEquals(shown, model.currentFolder)
        assertEquals(shown, settings.lastSelectedFolder())
    }

    @Test
    @Covers(408)
    fun aPageScrollThatCutsAFlingShortTakesTheFolderThePagesSettleOn() {
        val folderV = FakeLocalFolders.folder("v")
        list(folderT, "clip a.mp4")
        list(folderU, "clip c.mp4")
        list(folderV, "clip e.mp4")
        show(folderT, folderU, folderV)
        compose.mainClock.autoAdvance = false
        dragPages(List(3) { -60f })
        lift()
        repeat(4) { frame() }
        title().assertTextEquals("u")

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.PageLeft)).performSemanticsAction(SemanticsActions.PageLeft)
        settle()
        assertNotEquals(folderU, model.currentFolder)
        val listed = listOf(folderT to "clip a.mp4", folderU to "clip c.mp4", folderV to "clip e.mp4")
            .filter { (folder, name) -> compose.onNodeWithTag(url(folder, name)).isDisplayed() }
            .map { it.first }
        assertEquals(listOf(model.currentFolder), listed)
        assertEquals(model.currentFolder, settings.lastSelectedFolder())
    }

    @Test
    @Covers(6)
    fun theTitleIsThePathsLastPartOrTheFolderOnANamedVolume() {
        val named = "content://com.android.externalstorage.documents/tree/$SD_UUID%3AVideos"
        val unnamed = "content://com.android.externalstorage.documents/tree/5E6F-7A8B%3AFilms"
        show(folderT, named, unnamed)
        title().assertTextEquals("t")
        swipePages(left = true)
        title().assertTextEquals("Videos")
        assertEquals("the name is kept once known", "SD card", volumeNames.saved(named))
        swipePages(left = true)
        title().assertTextEquals("5E6F-7A8B:Films")
    }

    @Test
    @Covers(7)
    fun aRowShowsTheNameThenTheSizeOverThePositionAndDuration() {
        val watched = url(folderT, "clip one.m4.mp4")
        val unsized = url(folderT, "clip two.mp4")
        files.update(FileItem(watched, position = 90_000L, duration = 1_101_000L))
        files.update(FileItem(unsized, duration = 3_725_000L))
        local.listings[folderT] = listOf(LocalFile(watched, 700 * MIB, NOW), LocalFile(unsized, 0L, NOW))
        show(folderT)
        compose.onNodeWithText("clip one").assertIsDisplayed()
        compose.onNodeWithText("700M\n1:30 18:21").assertIsDisplayed()
        compose.onNodeWithText("clip two").assertIsDisplayed()
        compose.onNodeWithText("\n1:02:05").assertIsDisplayed()
    }

    @Test
    @Covers(9)
    fun aRotatedOrPortraitFileShowsTheMarkerBeforeItsSize() {
        val portrait = url(folderT, "clip one.mp4")
        val unsized = url(folderT, "clip two.mp4")
        val landscape = url(folderT, "clip three.mp4")
        files.update(FileItem(portrait, position = 90_000L, duration = 1_101_000L, rotated = true))
        files.update(FileItem(unsized, duration = 3_725_000L, rotated = true))
        files.update(FileItem(landscape, duration = 60_000L))
        local.listings[folderT] = listOf(LocalFile(portrait, 700 * MIB, NOW), LocalFile(unsized, 0L, NOW), LocalFile(landscape, 5 * MIB, NOW))
        show(folderT)
        compose.onNodeWithText("↱ 700M\n1:30 18:21").assertIsDisplayed()
        compose.onNodeWithText("↱ \n1:02:05").assertIsDisplayed()
        compose.onNodeWithText("5M\n1:00").assertIsDisplayed()
    }

    @Test
    @Covers(10)
    fun aFileWhoseDurationCantBeReadTurnsRedOnceScanned() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        val broken = url(folderT, "clip b.mp4")
        scan = { files.update(broken) { it.copy(error = true) }; true }
        show(folderT)
        assertTrue("the broken row is red", count(capture(broken), TEXT_ERROR) > 0)
        assertEquals("no red in the other row", 0, count(capture(url(folderT, "clip a.mp4")), TEXT_ERROR))
        assertTrue("the other row is white", count(capture(url(folderT, "clip a.mp4")), WHITE) > 0)
    }

    @Test
    @Covers(11)
    fun theSelectedRowIsYellowOnALighterBackground() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT)
        val row = capture(selected)
        assertTrue("yellow text", count(row, TEXT_SELECTION) > 0)
        assertTrue("on #181818", count(row, SELECTION_BACKGROUND_COLOR) > row.width * row.height / 2)
        val other = capture(url(folderT, "clip a.mp4"))
        assertEquals("no yellow", 0, count(other, TEXT_SELECTION))
        assertTrue("on black", count(other, BLACK) > other.width * other.height / 2)
    }

    @Test
    @Covers(18)
    fun aSelectionOffScreenScrollsIntoViewNearTheMiddle() {
        val names = (10..49).map { "clip $it.mp4" }
        list(folderT, *names.toTypedArray())
        show(folderT)
        compose.onNodeWithTag(url(folderT, "clip 10.mp4")).assertIsDisplayed()

        val below = url(folderT, "clip 40.mp4")
        compose.runOnIdle { model.playerClosed(below) }
        idle(0)
        compose.onNodeWithTag(below).assertIsDisplayed()
        assertTrue("near the middle: ${placeInPage(below)}", placeInPage(below) in 0.2f..0.6f)

        val above = url(folderT, "clip 25.mp4")
        compose.runOnIdle { model.playerClosed(above) }
        idle(0)
        compose.onNodeWithTag(above).assertIsDisplayed()
        assertTrue("near the middle: ${placeInPage(above)}", placeInPage(above) in 0.2f..0.6f)

        val onScreen = url(folderT, "clip 26.mp4")
        val before = placeInPage(onScreen)
        compose.runOnIdle { model.playerClosed(onScreen) }
        idle(0)
        assertEquals("a row on screen doesn't scroll", before, placeInPage(onScreen))

        val nearTheEnd = url(folderT, "clip 48.mp4")
        compose.runOnIdle { model.playerClosed(nearTheEnd) }
        idle(0)
        compose.onNodeWithTag(nearTheEnd).assertIsDisplayed()
    }

    @Test
    @Covers(18)
    fun aFolderScrolledAwayFromItsSelectionStaysWhereItWasWhenSwipedBackTo() {
        val names = (10..49).map { "clip $it.mp4" }
        list(folderT, *names.toTypedArray())
        list(folderU, "clip c.mp4")
        show(folderT, folderU)
        val selected = url(folderT, "clip 40.mp4")
        compose.runOnIdle { model.playerClosed(selected) }
        idle(0)
        compose.onNodeWithTag(selected).assertIsDisplayed()

        compose.onNodeWithTag(FOLDER_PAGE_TAG).performScrollToIndex(0)
        idle(0)
        swipePages(left = true)
        title().assertTextEquals("u")
        swipePages(left = false)
        title().assertTextEquals("t")
        compose.onNodeWithTag(url(folderT, "clip 10.mp4")).assertIsDisplayed()
        compose.onNodeWithTag(selected).assertDoesNotExist()
    }

    // rows 100 to 199 shown from the top, the spinner gone, and the frames stepped by hand
    private fun showHundredRows(shown: MutableState<Boolean> = mutableStateOf(true)): List<String> {
        val urls = (100..199).map { url(folderT, "clip $it.mp4") }
        list(folderT, *(100..199).map { "clip $it.mp4" }.toTypedArray())
        show(folderT, shown = shown)
        idle(FolderListModel.DISMISS_REFRESH_DELAY + 2 * FRAME_MILLIS)
        compose.mainClock.autoAdvance = false
        frame()
        compose.onNodeWithTag(urls[0]).assertIsDisplayed()
        return urls
    }

    // the rows' stride in px, a row and its divider
    private fun stride(urls: List<String>): Float =
        bounds(urls[1]).top - bounds(urls[0]).top

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    // the page's scroll in px, from a row placed in the page: its index times the stride, less its top in the page
    private fun scrolled(urls: List<String>, stride: Float): Float {
        val page = compose.onNodeWithTag(FOLDER_PAGE_TAG).fetchSemanticsNode()
        val row = page.children.first {
            it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsProperties.TestTag) in urls && !it.boundsInRoot.isEmpty
        }
        return urls.indexOf(row.config[SemanticsProperties.TestTag]) * stride - (row.positionInRoot.y - page.positionInRoot.y)
    }

    // the indices of the rows wholly in the page
    private fun wholeRows(urls: List<String>): List<Int> {
        val page = compose.onNodeWithTag(FOLDER_PAGE_TAG).fetchSemanticsNode()
        val top = page.positionInRoot.y
        return page.children.filter {
            it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsProperties.TestTag) in urls &&
                it.positionInRoot.y >= top && it.positionInRoot.y + it.size.height <= top + page.size.height
        }.map { urls.indexOf(it.config[SemanticsProperties.TestTag]) }.sorted()
    }

    // the remote selects url and the glide is followed frame by frame until well past its longest length: the scroll
    // before it, then at each frame
    private fun glide(urls: List<String>, stride: Float, url: String): List<Float> {
        val scrolls = mutableListOf(scrolled(urls, stride))
        compose.runOnIdle { model.selectFromRemote(url) }
        repeat((ListRules.SMOOTH_SCROLL_MAX_MILLIS / FRAME_MILLIS + 6).toInt()) {
            frame()
            scrolls += scrolled(urls, stride)
        }
        return scrolls
    }

    // the glide lasts millis on DecelerateInterpolator(2)'s curve: from the frame it starts moving, each frame's share
    // of the way lies on the curve within a frame either side (and a px), and the row ends in the middle of the page
    private fun assertGlide(scrolls: List<Float>, millis: Int, url: String) {
        val total = scrolls.last() - scrolls.first()
        val moved = scrolls.indexOfFirst { abs(it - scrolls.first()) >= 1f }
        assertTrue("it moves", moved > 0)
        fun curve(frames: Int) = 1f - (1f - (frames * FRAME_MILLIS.toFloat() / millis).coerceIn(0f, 1f)).pow(4)
        for (k in moved until scrolls.size) {
            val frames = k - moved + 1
            val low = curve(frames - 1) * total
            val high = curve(frames + 1) * total
            val done = scrolls[k] - scrolls.first()
            assertTrue(
                "frame $frames of a $millis ms glide: $done px of $total, not within ${minOf(low, high)}..${maxOf(low, high)}",
                done in minOf(low, high) - 1f..maxOf(low, high) + 1f,
            )
        }
        val ended = moved - 1 + (millis + FRAME_MILLIS.toInt() - 1) / FRAME_MILLIS.toInt() + 1
        assertTrue("it ends within a frame of its length", ended < scrolls.size)
        for (k in ended until scrolls.size) {
            assertEquals("ended by frame ${k - moved + 1}", scrolls.last(), scrolls[k], 1f)
        }
        assertInTheMiddle(url)
    }

    @Test
    @Covers(329)
    fun aRemoteMoveFarOffScreenGlidesTheSelectionToTheMiddleIn600ms() {
        val urls = showHundredRows()
        val stride = stride(urls)

        val scrolls = glide(urls, stride, urls[60])

        val distanceDp = (scrolls.last() - scrolls.first()) / DENSITY
        assertTrue("past 1400 dp: $distanceDp", distanceDp > 1_400f)
        assertEquals(ListRules.SMOOTH_SCROLL_MAX_MILLIS, ListRules.smoothScrollMillis(distanceDp))
        assertGlide(scrolls, ListRules.SMOOTH_SCROLL_MAX_MILLIS, urls[60])
        assertEquals(urls[60], model.highlight(folderT))
    }

    @Test
    @Covers(329)
    fun aRemoteMoveJustOffScreenGlidesFor250msAnd1msPer4DpEitherWayAndOneOnScreenDoesntScroll() {
        val urls = showHundredRows()
        val stride = stride(urls)
        compose.runOnIdle { model.playerClosed(urls[50]) }
        repeat(2) { frame() }
        val below = urls[wholeRows(urls).last() + 2]

        val down = glide(urls, stride, below)
        val downDp = (down.last() - down.first()) / DENSITY
        val downMillis = ListRules.smoothScrollMillis(downDp)
        assertTrue("$downMillis ms", downMillis in ListRules.SMOOTH_SCROLL_MIN_MILLIS + 1 until ListRules.SMOOTH_SCROLL_MAX_MILLIS)
        assertGlide(down, downMillis, below)

        val onScreen = urls[urls.indexOf(below) + 1]
        val still = glide(urls, stride, onScreen)
        assertEquals("a row on screen doesn't scroll", still.first(), still.last(), 0f)

        val above = urls[wholeRows(urls).first() - 2]
        val up = glide(urls, stride, above)
        val upDp = (up.first() - up.last()) / DENSITY
        assertTrue("up: $upDp dp", upDp > 0f)
        assertGlide(up, ListRules.smoothScrollMillis(upDp), above)
    }

    private fun offMiddle(url: String): Float {
        val page = compose.onNodeWithTag(FOLDER_PAGE_TAG).fetchSemanticsNode().boundsInRoot
        val row = bounds(url)
        return abs(row.top - page.top - (page.height - row.height) / 2)
    }

    private fun assertInTheMiddle(url: String) = assertEquals("$url in the middle", 0f, offMiddle(url), 2f)

    @Test
    @Covers(329)
    fun aRemoteMoveOntoARowOnScreenMidGlideLetsTheGlideFinish() {
        val urls = showHundredRows()
        compose.runOnIdle { model.selectFromRemote(urls[60]) }
        var frames = 0
        while (61 !in wholeRows(urls)) {
            frame()
            assertTrue("61 comes on screen", ++frames < ListRules.SMOOTH_SCROLL_MAX_MILLIS / FRAME_MILLIS)
        }
        assertTrue("60 still ${offMiddle(urls[60])} px off the middle", offMiddle(urls[60]) > 10f)

        compose.runOnIdle { model.selectFromRemote(urls[61]) }
        repeat((ListRules.SMOOTH_SCROLL_MAX_MILLIS / FRAME_MILLIS + 6).toInt()) { frame() }

        assertEquals(urls[61], model.highlight(folderT))
        assertInTheMiddle(urls[60])
    }

    @Test
    @Covers(329)
    fun aRemoteMoveOffScreenMidGlideGlidesOnToItsRow() {
        val urls = showHundredRows()
        compose.runOnIdle { model.selectFromRemote(urls[60]) }
        repeat(4) { frame() }
        assertFalse("90 off screen", 90 in wholeRows(urls))

        compose.runOnIdle { model.selectFromRemote(urls[90]) }
        repeat((ListRules.SMOOTH_SCROLL_MAX_MILLIS / FRAME_MILLIS + 6).toInt()) { frame() }

        assertInTheMiddle(urls[90])
    }

    @Test
    @Covers(329)
    fun aGlideCutShortAsThePageLeavesBringsTheSelectionIntoViewWhenItComesBack() {
        val shown = mutableStateOf(true)
        val urls = showHundredRows(shown)
        compose.runOnIdle { model.selectFromRemote(urls[60]) }
        repeat(4) { frame() }
        assertFalse("60 not yet on screen", 60 in wholeRows(urls))

        compose.runOnIdle { shown.value = false }
        repeat(2) { frame() }
        compose.onNodeWithTag(FOLDER_PAGE_TAG).assertDoesNotExist()
        compose.runOnIdle { shown.value = true }
        repeat(3) { frame() }

        assertTrue("60 on screen: ${wholeRows(urls)}", 60 in wholeRows(urls))
    }

    @Test
    @Covers(329)
    fun aGlideAnotherScrollCutsShortStaysCutWhenThePageComesBack() {
        val shown = mutableStateOf(true)
        val urls = showHundredRows(shown)
        compose.runOnIdle { model.selectFromRemote(urls[60]) }
        repeat(4) { frame() }
        compose.onNodeWithTag(FOLDER_PAGE_TAG).performScrollToIndex(0)
        repeat(2) { frame() }
        compose.onNodeWithTag(urls[0]).assertIsDisplayed()

        compose.runOnIdle { shown.value = false }
        repeat(2) { frame() }
        compose.onNodeWithTag(FOLDER_PAGE_TAG).assertDoesNotExist()
        compose.runOnIdle { shown.value = true }
        repeat((ListRules.SMOOTH_SCROLL_MAX_MILLIS / FRAME_MILLIS + 6).toInt()) { frame() }

        compose.onNodeWithTag(urls[0]).assertIsDisplayed()
    }

    @Test
    @Covers(329)
    fun aGlideKeepsItsLengthWithTheSystemAnimationsSpedUp() {
        animationScale.scaleFactor = 0.5f
        val urls = showHundredRows()
        val stride = stride(urls)

        assertGlide(glide(urls, stride, urls[60]), ListRules.SMOOTH_SCROLL_MAX_MILLIS, urls[60])
    }

    @Test
    @Covers(329)
    fun aPageBuiltAgainAfterARemoteMoveJumpsToTheSelection() {
        list(folderU, "clip u.mp4")
        val urls = showHundredRows()
        glide(urls, stride(urls), urls[60])
        compose.runOnIdle { model.setSelectedFolders(listOf(folderT, folderU)) }
        repeat(3) { frame() }

        assertTrue("60 on screen: ${wholeRows(urls)}", 60 in wholeRows(urls))
        val placed = bounds(urls[60]).top
        repeat(10) { frame() }
        assertEquals("no glide", placed, bounds(urls[60]).top, 0f)
    }

    @Test
    @Covers(18)
    fun aSelectionThatIsntTheRemotesStillJumpsInOneFrame() {
        val urls = showHundredRows()
        compose.runOnIdle { model.playerClosed(urls[60]) }
        frame()
        frame()
        compose.onNodeWithTag(urls[60]).assertIsDisplayed()
        val placed = bounds(urls[60]).top
        repeat(10) { frame() }
        assertEquals("no glide", placed, bounds(urls[60]).top, 0f)
    }

    @Test
    @Covers(19)
    fun pullingDownRescansTheFolderButASwipeBetweenFoldersDoesnt() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        list(folderU, "clip c.mp4")
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT, folderU)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertTrue(count(capture(selected), TEXT_SELECTION) > 0)

        list(folderT, "clip a.mp4", "clip b.mp4", "clip d.mp4")
        compose.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(-width / 4f, 0f))
            moveBy(Offset(0f, height / 2f))
            up()
        }
        idle(0)
        if (model.currentFolder != folderT) {
            swipePages(left = false)
        }
        title().assertTextEquals("t")
        compose.onNodeWithTag(url(folderT, "clip d.mp4")).assertDoesNotExist()

        pullDown()
        idle(0)
        compose.onNodeWithTag(url(folderT, "clip d.mp4")).assertIsDisplayed()
    }

    private fun pullDown() = compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.9f) }

    @Test
    @Covers(19)
    fun aPullStartsARefreshPastK4s64DpButNotShortOfIt() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")

        pullPastSlop(K4_PULL_DISTANCE - PULL_MARGIN)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        compose.onNodeWithTag(url(folderT, "clip c.mp4")).assertDoesNotExist()

        pullPastSlop(K4_PULL_DISTANCE + PULL_MARGIN)
        idle(0)
        compose.onNodeWithTag(url(folderT, "clip c.mp4")).assertIsDisplayed()
    }

    private fun pullPastSlop(distance: Dp) = compose.onRoot().performTouchInput {
        val step = (viewConfiguration.touchSlop + distance.toPx()) / PULL_STEPS
        down(center)
        repeat(PULL_STEPS) { moveBy(Offset(0f, step)) }
        up()
    }

    private fun holdNextListing(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { holds += it }

    private fun release(hold: CompletableDeferred<Unit>) {
        compose.runOnIdle { hold.complete(Unit) }
        idle(0)
    }

    private fun pressRefresh() {
        compose.onNodeWithTag(REFRESH_BUTTON_TAG).performClick()
        idle(0)
    }

    private fun assertSelectedOnScreen(url: String) {
        compose.onNodeWithTag(url).assertIsDisplayed()
        assertTrue("$url selected", count(capture(url), TEXT_SELECTION) > 0)
    }

    private fun assertNotSelected(url: String) = assertEquals("$url not selected", 0, count(capture(url), TEXT_SELECTION))

    @Test
    @Covers(415)
    fun aPullClearsTheSelectionAtOnceAndSelectsTheFirstFileOnceItsRescanEnds() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertSelectedOnScreen(selected)

        list(folderT, "clip 0.mp4", "clip a.mp4", "clip b.mp4")
        val hold = holdNextListing()
        pullDown()
        idle(0)
        assertEquals("", settings.lastSelectedItems()[folderT])
        compose.onNodeWithTag(url(folderT, "clip 0.mp4")).assertDoesNotExist()

        release(hold)
        val first = url(folderT, "clip 0.mp4")
        assertSelectedOnScreen(first)
        assertNotSelected(selected)
        assertEquals(first, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aPullWhoseListIsScrolledDownWhileItRescansEndsWithTheFirstRowOnScreenAndSelected() {
        val names = (10..49).map { "clip $it.mp4" }
        list(folderT, *names.toTypedArray())
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        val first = url(folderT, "clip 10.mp4")

        val hold = holdNextListing()
        pullDown()
        idle(0)
        compose.onNodeWithTag(FOLDER_PAGE_TAG).performScrollToIndex(39)
        idle(0)
        compose.onNodeWithTag(first).assertDoesNotExist()

        release(hold)
        assertSelectedOnScreen(first)
        assertEquals(first, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aRefreshThatLeavesTheListUnchangedKeepsTheSelection() {
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        pressRefresh()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertSelectedOnScreen(selected)
        assertNotSelected(url(folderT, "clip a.mp4"))
        assertEquals(selected, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aRefreshPressedScrolledDownThatAddsAFileKeepsTheSelectionWhileItRescansThenSelectsTheFirstFile() {
        val names = (10..49).map { "clip $it.mp4" }
        list(folderT, *names.toTypedArray())
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        val selected = url(folderT, "clip 45.mp4")
        compose.runOnIdle { model.playerClosed(selected) }
        idle(0)
        assertSelectedOnScreen(selected)

        list(folderT, "clip 0.mp4", *names.toTypedArray())
        val first = url(folderT, "clip 0.mp4")
        val hold = holdNextListing()
        pressRefresh()
        assertSelectedOnScreen(selected)
        assertEquals(selected, settings.lastSelectedItems()[folderT])
        compose.onNodeWithTag(url(folderT, "clip 10.mp4")).assertDoesNotExist()

        release(hold)
        assertSelectedOnScreen(first)
        assertEquals(first, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aRefreshThatRemovesAFileSelectsTheFirstFile() {
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")
        val selected = url(folderT, "clip c.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        list(folderT, "clip a.mp4", "clip c.mp4")
        pressRefresh()
        val first = url(folderT, "clip a.mp4")
        assertSelectedOnScreen(first)
        assertNotSelected(selected)
        assertEquals(first, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aSortThatReordersTheListKeepsTheSelection() {
        local.listings[folderT] = listOf(LocalFile(url(folderT, "clip a.mp4"), 2 * MIB, NOW), LocalFile(url(folderT, "clip b.mp4"), MIB, NOW))
        val selected = url(folderT, "clip a.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        compose.runOnIdle { model.sortBy(SortBy.SIZE) }
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals(listOf("clip b.mp4", "clip a.mp4").map { url(folderT, it) }, model.fileList(folderT))
        assertSelectedOnScreen(selected)
        assertEquals(selected, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aPullThenASwipeToTheOtherFolderBeforeTheRescanEndsSelectsThePulledFoldersFirstFile() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        list(folderU, "clip c.mp4", "clip d.mp4")
        val selectedU = url(folderU, "clip d.mp4")
        settings.setLastSelectedItems(mapOf(folderT to url(folderT, "clip b.mp4"), folderU to selectedU))
        show(folderT, folderU)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        val hold = holdNextListing()
        pullDown()
        idle(0)
        swipePages(left = true)
        title().assertTextEquals("u")
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        release(hold)
        val first = url(folderT, "clip a.mp4")
        assertEquals(first, settings.lastSelectedItems()[folderT])
        assertEquals(selectedU, settings.lastSelectedItems()[folderU])
        assertEquals(folderU, settings.lastSelectedFolder())
        assertSelectedOnScreen(selectedU)

        swipePages(left = false)
        title().assertTextEquals("t")
        assertSelectedOnScreen(first)
    }

    @Test
    @Covers(415)
    fun aPullWhoseRescanFindsNoFilesSelectsNothing() {
        list(folderT, "clip a.mp4")
        settings.setLastSelectedItems(mapOf(folderT to url(folderT, "clip a.mp4")))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        list(folderT)
        pullDown()
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertEquals(emptyList<String>(), model.fileList(folderT))
        assertEquals("", settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aPullAndARefreshOverlappingSelectOnceAfterTheLastRescan() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to url(folderT, "clip b.mp4")))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)

        val pulled = holdNextListing()
        val refreshed = holdNextListing()
        pullDown()
        idle(0)
        pressRefresh()
        list(folderT, "clip 1.mp4", "clip a.mp4", "clip b.mp4")
        release(pulled)
        assertEquals(url(folderT, "clip 1.mp4"), model.fileList(folderT).first())
        assertEquals("not before the last rescan", "", settings.lastSelectedItems()[folderT])
        assertNotSelected(url(folderT, "clip 1.mp4"))

        list(folderT, "clip 0.mp4", "clip 1.mp4", "clip a.mp4", "clip b.mp4")
        release(refreshed)
        val first = url(folderT, "clip 0.mp4")
        assertSelectedOnScreen(first)
        assertNotSelected(url(folderT, "clip 1.mp4"))
        assertEquals(first, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aRefreshPressedWhileTheFoldersFirstListingRunsKeepsTheSavedSelection() {
        list(folderT, "clip a.mp4", "clip b.mp4")
        val selected = url(folderT, "clip b.mp4")
        settings.setLastSelectedItems(mapOf(folderT to selected))
        val firstListing = holdNextListing()
        show(folderT)
        compose.onNodeWithTag(selected).assertDoesNotExist()

        pressRefresh()
        release(firstListing)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertSelectedOnScreen(selected)
        assertNotSelected(url(folderT, "clip a.mp4"))
        assertEquals(selected, settings.lastSelectedItems()[folderT])
    }

    @Test
    @Covers(415)
    fun aRefreshWhoseRescanFindsOnlyTheFilesFlaggedMeanwhileKeepsTheSelection() {
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")
        val (a, b, c) = listOf("clip a.mp4", "clip b.mp4", "clip c.mp4").map { url(folderT, it) }
        settings.setLastSelectedItems(mapOf(folderT to c))
        show(folderT)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        files.update(b) { it.copy(finished = true) }

        val hold = holdNextListing()
        pressRefresh()
        compose.runOnIdle { model.flagAllFinished() }
        idle(0)
        assertEquals(listOf(a, c), model.fileList(folderT))

        list(folderT, "clip a.mp4", "clip c.mp4")
        release(hold)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        assertSelectedOnScreen(c)
        assertNotSelected(a)
        assertEquals(c, settings.lastSelectedItems()[folderT])
    }

    // the spinner turns while it shows, and a turning spinner moves the test's clocks on by itself, so frames are
    // stepped by hand here
    @Test
    @Covers(22)
    fun theFirstVisitToAFolderShowsTheSpinnerUntil750msAfterItsListLoads() {
        list(folderT, "clip a.mp4")
        list(folderU, "clip c.mp4")
        compose.mainClock.autoAdvance = false
        show(folderT, folderU)
        frame()
        compose.onNodeWithTag(url(folderT, "clip a.mp4")).assertIsDisplayed()
        refreshing(true)
        idle(FolderListModel.DISMISS_REFRESH_DELAY - 2 * FRAME_MILLIS)
        refreshing(true)
        idle(2 * FRAME_MILLIS)
        frame()
        refreshing(false)

        compose.onRoot().performTouchInput { swipeLeft() }
        var frames = 0
        while (model.currentFolder != folderU && frames++ < 120) {
            frame()
        }
        frame()
        title().assertTextEquals("u")
        frames = 0
        while (!compose.onNodeWithTag(url(folderU, "clip c.mp4")).isDisplayed() && frames++ < 60) {
            frame()
        }
        compose.onNodeWithTag(url(folderU, "clip c.mp4")).assertIsDisplayed()
        refreshing(true)
        idle(FolderListModel.DISMISS_REFRESH_DELAY)
        frame()
        refreshing(false)

        compose.runOnIdle { model.pause(BOOT_TIME + 1_000L) }
        compose.runOnIdle { model.resume(BOOT_TIME + 2_000L) }
        frame()
        refreshing(false)
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    @Covers(23)
    fun tappingARowPlaysItWithTheFolderAsThePlaylist() {
        list(folderT, "clip a.mp4", "clip b.mp4", "clip c.mp4")
        show(folderT)
        val tapped = url(folderT, "clip b.mp4")
        compose.onNodeWithTag(tapped).performClick()
        idle(0)
        val all = listOf("clip a.mp4", "clip b.mp4", "clip c.mp4").map { url(folderT, it) }
        assertEquals(listOf(tapped to all), played)
        assertEquals(tapped, settings.lastSelectedItems()[folderT])
        assertTrue("highlighted", count(capture(tapped), TEXT_SELECTION) > 0)
    }

    @Test
    @Covers(23)
    fun aTapOnTheNextFoldersPageBeforeThePagesSettleSelectsInThatFolder() {
        list(folderT, "clip a.mp4")
        list(folderU, "clip c.mp4")
        show(folderT, folderU)
        val tapped = url(folderU, "clip c.mp4")
        compose.runOnIdle {
            model.tap(folderU, tapped)
            model.playerClosed(tapped)
        }
        idle(0)
        assertEquals(tapped, played.single().first)
        assertEquals(folderU, model.currentFolder)
        assertEquals(folderU, settings.lastSelectedFolder())
        assertEquals(tapped, settings.lastSelectedItems()[folderU])
        assertEquals(null, settings.lastSelectedItems()[folderT])
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val FRAME_MILLIS = 16L
        const val DENSITY = 2f
        const val LIST_SCREEN_KEY = "list"
        const val BOOT_TIME = 10_000_000L
        const val MIB = 1024L * 1024L
        const val SD_UUID = "1A2B-3C4D"
        const val TEXT_ERROR = 0xFFFF0000
        const val TEXT_SELECTION = 0xFFFCE205
        const val SELECTION_BACKGROUND_COLOR = 0xFF181818
        const val WHITE = 0xFFFFFFFF
        const val BLACK = 0xFF000000
        const val PULL_STEPS = 10
        val K4_PULL_DISTANCE = 64.dp
        val PULL_MARGIN = 4.dp
    }
}
