package com.prettygoodcomputing.m4.player

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.VideoSize
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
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
 * The player overlay on Robolectric at xhdpi (2 px per dp) on a 1600 x 800 px screen: the info bar, the time panel, the
 * file name, the clock and the seek bar, where XorPlayerView draws them and in its colours, the seek bar's drag, when
 * the overlay shows on K4's 1 s tick, and the video in Fill. The fake's file is 5 min into 10, clear of the start and
 * the end, which hold the overlay up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PlayerOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    private val controls = FakePlayerControls()
    private var now = 1_000_000L
    private var clockTime = "9:41"
    private var clockReads = 0
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val battery = BluetoothBattery()
    private val infoClock = InfoClock(context, battery::level)
    private val state = PlayerScreenState({ clockReads++; infoClock.text(85, clockTime) }) { now }
    private var screen = IntSize.Zero

    private fun show() {
        compose.setContent { PlayerScreen(controls, onFinish = {}, state = state, headsetChanges = { battery.changes }) }
        compose.waitForIdle()
        screen = compose.onNode(isRoot()).fetchSemanticsNode().size
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    // a tap in the middle while playing toggles the overlay
    private fun tap() {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { click(center) }
        idle(TAP_CONFIRM_MILLIS)
    }

    private fun drag(points: List<Offset>) {
        compose.onNode(isRoot()).performTouchInput {
            down(points.first())
            points.drop(1).forEach { moveTo(it) }
            up()
        }
        compose.waitForIdle()
    }

    private val seekBarY get() = screen.height - 35f * PX_PER_DP

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag)

    private fun bounds(tag: String) = node(tag).fetchSemanticsNode().boundsInRoot

    @Test
    @Covers(183)
    fun timePanelShowsThePositionOverTheDurationTopRight() {
        show()
        tap()
        node(TIME_PANEL_TAG).assertTextEquals("5:00\n10:00")
        assertEquals(screen.width - 4f * PX_PER_DP, bounds(TIME_PANEL_TAG).right)
        assertEquals(2f * PX_PER_DP, bounds(TIME_PANEL_TAG).top)
        controls.savedPosition = 3_723_000
        controls.savedDuration = 0
        node(TIME_PANEL_TAG).assertTextEquals("5:00\n10:00")
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("1:02:03")
        controls.savedPosition = 300_000
        controls.savedDuration = 600_000
        controls.seekRepeat = SeekRepeatState(speed = 3f)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("3x 5:00\n10:00")
        controls.seekRepeat = SeekRepeatState(speed = 6f)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("6x 5:00\n10:00")
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true, fast = true)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("5:00 >>\n10:00 >>")
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = false, fast = true)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("5:00\n10:00")
    }

    @Test
    @Covers(410)
    fun theFoldersAudioEffectsShowTopRightOnTheirOwnLineUnderTheDuration() {
        val settings = FolderSettings(SharedPreferencesStores(context))
        settings.setAudioEffectsMode(PLAYING_FOLDER, EffectsMode.LOUD)
        controls.savedFileSize = 984L * 1024 * 1024
        compose.setContent { PlayerScreen(controls, onFinish = {}, state = state, effects = PlayerEffects(settings, supported = true)) }
        compose.waitForIdle()
        screen = compose.onNode(isRoot()).fetchSemanticsNode().size
        tap()
        node(TIME_PANEL_TAG).assertTextEquals("5:00\n10:00\nLoud")
        node(INFO_BAR_TAG).assertTextEquals("1920  x 1080\n984M")
        assertEquals(screen.width - 4f * PX_PER_DP, bounds(TIME_PANEL_TAG).right)
        assertEquals(2f * PX_PER_DP, bounds(TIME_PANEL_TAG).top)
        val panel = layout(TIME_PANEL_TAG)
        assertEquals(3, panel.lineCount)
        assertEquals("right-aligned as the duration", panel.getLineRight(1), panel.getLineRight(2), 0.5f)
        assertTrue("though narrower", panel.getLineLeft(2) > panel.getLineLeft(1))
        assertTrue("under it", panel.getLineTop(2) >= panel.getLineBottom(1))
        settings.setAudioEffectsMode(PLAYING_FOLDER, EffectsMode.NORMALIZE)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("5:00\n10:00\nNormalize")
        settings.setAudioEffectsMode(PLAYING_FOLDER, EffectsMode.OFF)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("5:00\n10:00")
    }

    @Test
    @Covers(411)
    fun theFoldersUnfinishedJavAndOtherCountsShowUnderTheFileSizeReadAgainOnEachTick() {
        fun item(name: String) = FileItem("$PLAYING_FOLDER/document/primary%3AVideos%2F${name.replace(" ", "%20")}")
        var folder = listOf(item("AB CDE-1.mp4"), item("AB CDE-2.mp4"), item("Sample Clip 01.mp4"), item("Sample Clip 02.mp4"))
        val asked = mutableListOf<String>()
        controls.savedFileSize = 984L * 1024 * 1024
        compose.setContent {
            PlayerScreen(controls, onFinish = {}, state = state, folderItems = { url -> asked += url; folder })
        }
        compose.waitForIdle()
        tap()
        node(INFO_BAR_TAG).assertTextEquals("1920  x 1080\n984M\n2:2")
        assertEquals(controls.url, asked.last())
        assertEquals(2f * PX_PER_DP, bounds(INFO_BAR_TAG).top)

        folder = folder.map { if (it.name == "Sample Clip 02.mp4") it.copy(finished = true) else it }
        idle(1_000)
        node(INFO_BAR_TAG).assertTextEquals("1920  x 1080\n984M\n2:1")
        folder = folder.map { it.copy(finished = it.name.startsWith("Sample")) }
        idle(1_000)
        node(INFO_BAR_TAG).assertTextEquals("1920  x 1080\n984M\n2:0")
        folder = folder.filter { it.name.startsWith("AB") }
        idle(1_000)
        node(INFO_BAR_TAG).assertTextEquals("1920  x 1080\n984M")
    }

    @Test
    @Covers(184)
    fun fileNameSitsBottomLeftCutWithAnEllipsisBeforeTheRightMargin() {
        show()
        tap()
        node(FILE_NAME_TAG).assertTextEquals("Sample Clip 01")
        assertEquals(4f * PX_PER_DP, bounds(FILE_NAME_TAG).left)
        assertEquals(screen.height - 2f * PX_PER_DP, bounds(FILE_NAME_TAG).bottom)
        assertTrue(!layout(FILE_NAME_TAG).isLineEllipsized(0))
        controls.url = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2F" + "Long%20Name%20".repeat(30) + "End.mkv.streaming"
        idle(1_000)
        node(FILE_NAME_TAG).assertTextEquals("Long Name ".repeat(30) + "End.mkv")
        assertTrue(layout(FILE_NAME_TAG).isLineEllipsized(0))
        assertEquals("8 dp short of the clock", bounds(CLOCK_TAG).left - 8f * PX_PER_DP, bounds(FILE_NAME_TAG).right)
    }

    private fun layout(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    @Test
    @Covers(186)
    fun seekBarRunsAlongTheBottomWith100DpSideMargins() {
        controls.savedPosition = 300_000
        show()
        tap()
        val image = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        val y = seekBarY.toInt()
        val left = 100 * PX_PER_DP
        val right = screen.width - 100 * PX_PER_DP
        val thumb = screen.width / 2
        assertWhite(image, left + 2, y)
        assertWhite(image, right - 3, y)
        assertWhite(image, thumb - 20, y)
        assertWhite(image, thumb + 20, y)
        assertWhite(image, thumb, y - 8)
        assertBlack(image, left - 4, y)
        assertBlack(image, right + 4, y)
        assertBlack(image, thumb, y + 12)
        assertBlack(image, left + 100, y - 6)
        tap()
        node(SEEK_BAR_TAG).assertDoesNotExist()
    }

    private fun assertWhite(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFFFFFFFF.toInt(), image.getPixel(x, y))

    private fun assertBlack(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFF000000.toInt(), image.getPixel(x, y))

    @Test
    @Covers(171)
    fun draggingAlongTheSeekBarSeeksByTheSecond() {
        controls.savedPosition = 120_000
        show()
        tap()
        val track = 1200f
        drag(listOf(Offset(200f + track / 4, seekBarY), Offset(200f + track / 3, seekBarY - 40f), Offset(screen.width - 10f, seekBarY)))
        assertEquals(listOf("seekTo 150000", "seekTo 200000", "seekTo 600000", "seekTo 600000"), controls.calls)
        node(TIME_PANEL_TAG).assertTextEquals("10:00\n10:00")
        controls.calls.clear()
        drag(listOf(Offset(150f, seekBarY), Offset(600f, seekBarY)))
        drag(listOf(Offset(600f, screen.height - 4f), Offset(700f, screen.height - 4f)))
        assertEquals("off the track and below its 25 dp", emptyList<String>(), controls.calls)
        controls.isPlaying = false
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals(listOf("seekTo 300000", "seekTo 300000"), controls.calls)
        node(TIME_PANEL_TAG).assertTextEquals("2:00\n10:00")
        controls.isPlaying = true
        tap()
        controls.calls.clear()
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals("not while the seek bar is hidden", emptyList<String>(), controls.calls)
        controls.savedDuration = 0
        tap()
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals("not while the duration is unknown", emptyList<String>(), controls.calls)
    }

    @Test
    fun seekBarTakesADragForAsLongAsItIsDrawn() {
        show()
        tap()
        now += 30_001
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals("drawn until the next tick", listOf("seekTo 300000", "seekTo 300000"), controls.calls)
    }

    @Test
    @Covers(189)
    fun overlayHidesOnItsOwn30SecondsAfterTheLastInteraction() {
        show()
        tap()
        now += 30_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
        node(FILE_NAME_TAG).assertExists()
        node(SEEK_BAR_TAG).assertExists()
        now += 1
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
        node(FILE_NAME_TAG).assertDoesNotExist()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        tap()
        now += 20_000
        drag(listOf(Offset(800f, seekBarY)))
        now += 25_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
    }

    @Test
    @Covers(206)
    fun videoFillsTheScreenCuttingOffItsEdges() {
        controls.player = VideoSizePlayer(1920, 1080)
        show()
        assertEquals(IntSize(1600, 900), node(VIDEO_TAG).fetchSemanticsNode().size)
    }

    @Test
    fun aNarrowerVideoAlsoFillsTheWidth() {
        controls.player = VideoSizePlayer(640, 480)
        show()
        assertEquals(IntSize(1600, 1200), node(VIDEO_TAG).fetchSemanticsNode().size)
    }

    @Test
    fun nothingShowsWithoutAPlayingFile() {
        controls.url = ""
        show()
        tap()
        node(TIME_PANEL_TAG).assertDoesNotExist()
        node(FILE_NAME_TAG).assertDoesNotExist()
        node(SEEK_BAR_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(182)
    fun infoBarSaysTurnedPausedTheVideoSizeAndTheFileSizeTopLeft() {
        controls.savedFileSize = 984L * 1024 * 1024
        show()
        tap()
        node(INFO_BAR_TAG).assertTextEquals("1920  x 1080\n984M")
        assertEquals(4f * PX_PER_DP, bounds(INFO_BAR_TAG).left)
        assertEquals(2f * PX_PER_DP, bounds(INFO_BAR_TAG).top)
        assertEquals("the same lines as the time panel", bounds(TIME_PANEL_TAG).top, bounds(INFO_BAR_TAG).top)
        controls.isPlaying = false
        controls.isRotated = true
        idle(1_000)
        node(INFO_BAR_TAG).assertTextEquals("\u21B1 Paused\n1920  x 1080\n984M")
        controls.isPlaying = true
        controls.videoSize = VideoSize.UNKNOWN
        controls.savedWidth = 1280
        controls.savedHeight = 720
        idle(1_000)
        node(INFO_BAR_TAG).assertTextEquals("\u21B1 1280  x 720\n984M")
        tap()
        node(INFO_BAR_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(185)
    fun clockShowsTheBatteryAndTimeBottomRightReadEvery60Seconds() {
        controls.savedPosition = 0
        show()
        idle(1_000)
        node(CLOCK_TAG).assertTextEquals("85% 9:41")
        assertEquals(screen.width - 4f * PX_PER_DP, bounds(CLOCK_TAG).right)
        assertEquals(screen.height - 2f * PX_PER_DP, bounds(CLOCK_TAG).bottom)
        assertEquals("on the file name's line", bounds(FILE_NAME_TAG).bottom, bounds(CLOCK_TAG).bottom)
        clockTime = "9:42"
        now += 59_000
        idle(1_000)
        node(CLOCK_TAG).assertTextEquals("85% 9:41")
        now += 1_000
        idle(1_000)
        node(CLOCK_TAG).assertTextEquals("85% 9:42")
        assertEquals(2, clockReads)
        controls.savedPosition = 300_000
        clockTime = "9:43"
        tap()
        tap()
        node(CLOCK_TAG).assertDoesNotExist()
        tap()
        node(CLOCK_TAG).assertTextEquals("85% 9:43")
        assertEquals(3, clockReads)
    }

    private val headset = context.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice("00:11:22:33:AA:BB")
    private val bluetoothWatch = BluetoothWatch(BluetoothPlayGuard { 0L }, battery) { -1 }

    @After
    fun releaseBluetooth() {
        runCatching { bluetoothWatch.unregister(context) }
    }

    private fun headsetBroadcast(action: String, level: Int? = null) {
        val intent = Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, headset)
        level?.let { intent.putExtra(BluetoothWatch.EXTRA_BATTERY_LEVEL, it) }
        context.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun headsetLevel(level: Int) = headsetBroadcast(BluetoothWatch.ACTION_BATTERY_LEVEL_CHANGED, level)

    @Test
    @Covers(412)
    fun aHeadsetsLevelReportRedrawsTheShownClockAtOnce() {
        bluetoothWatch.register(context)
        show()
        tap()
        node(CLOCK_TAG).assertTextEquals("85% 9:41")

        headsetLevel(60)
        node(CLOCK_TAG).assertTextEquals("(60%)  85% 9:41")

        headsetLevel(55)
        node(CLOCK_TAG).assertTextEquals("(55%)  85% 9:41")
    }

    @Test
    @Covers(412)
    fun aHeadsetsDisconnectRedrawsTheShownClockAtOnce() {
        bluetoothWatch.register(context)
        headsetLevel(60)
        show()
        tap()
        node(CLOCK_TAG).assertTextEquals("(60%)  85% 9:41")

        headsetBroadcast(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        node(CLOCK_TAG).assertTextEquals("85% 9:41")
    }

    @Test
    @Covers(412)
    fun aHeadsetsReconnectRedrawsTheShownClockAtOnce() {
        bluetoothWatch.register(context)
        headsetLevel(60)
        headsetBroadcast(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        show()
        tap()
        node(CLOCK_TAG).assertTextEquals("85% 9:41")

        headsetBroadcast(BluetoothDevice.ACTION_ACL_CONNECTED)
        headsetLevel(70)
        node(CLOCK_TAG).assertTextEquals("(70%)  85% 9:41")
    }

    @Test
    @Covers(412)
    fun aHeadsetChangeReadsNoClockWhileTheOverlayIsHidden() {
        bluetoothWatch.register(context)
        show()
        tap()
        tap()
        node(CLOCK_TAG).assertDoesNotExist()
        val reads = clockReads

        headsetLevel(60)
        headsetBroadcast(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        headsetLevel(40)
        assertEquals(reads, clockReads)
        node(CLOCK_TAG).assertDoesNotExist()

        tap()
        node(CLOCK_TAG).assertTextEquals("(40%)  85% 9:41")
    }

    @Test
    @Covers(412)
    fun aHeadsetLevelReportedBetweenTheShowAndTheScreensFirstFrameRedrawsTheClock() {
        bluetoothWatch.register(context)
        state.showOverlay()
        headsetLevel(60)
        show()
        node(CLOCK_TAG).assertTextEquals("(60%)  85% 9:41")
    }

    @Test
    @Covers(187)
    fun seekBarIsHiddenDuringARepeatAndAfterSeekTapsOrVolumeChanges() {
        show()
        tap()
        node(SEEK_BAR_TAG).assertExists()
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        controls.seekRepeat = SeekRepeatState()
        idle(1_000)
        node(SEEK_BAR_TAG).assertExists()
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { click(Offset(40f * PX_PER_DP + 60f * PX_PER_DP, 40f * PX_PER_DP)) }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(listOf("seekForward"), controls.calls)
        node(TIME_PANEL_TAG).assertExists()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        tap()
        tap()
        node(SEEK_BAR_TAG).assertExists()
        state.showVolumeBar(FakePlayerVolume(mutableListOf()))
        compose.waitForIdle()
        node(TIME_PANEL_TAG).assertExists()
        node(SEEK_BAR_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(190)
    fun overlayStaysUpNearTheStartAndTheEnd() {
        val long = 30 * 60_000L
        controls.savedDuration = long
        controls.savedPosition = 59_000
        show()
        node(TIME_PANEL_TAG).assertExists()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        tap()
        tap()
        now += 31_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
        node(SEEK_BAR_TAG).assertExists()
        controls.savedPosition = 60_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
        controls.savedPosition = long - 119_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
        controls.savedPosition = long - 120_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
        controls.savedDuration = 600_000
        controls.savedPosition = 9_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("0:09\n10:00")
        controls.savedPosition = 10_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
        controls.savedPosition = 586_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("9:46\n10:00")
        controls.savedPosition = 585_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(191)
    fun overlayStaysUpDuringARepeatOrASpeedUp() {
        show()
        node(TIME_PANEL_TAG).assertDoesNotExist()
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = false)
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
        node(INFO_BAR_TAG).assertExists()
        node(CLOCK_TAG).assertExists()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        controls.seekRepeat = SeekRepeatState(speed = 3f)
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("3x 5:00\n10:00")
        controls.seekRepeat = SeekRepeatState()
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(194)
    @Config(qualifiers = "w800dp-h400dp-land-xhdpi", fontScale = 2f)
    fun infoTextIs14DpOfWeight600WhateverTheFontSize() {
        show()
        tap()
        for (tag in listOf(INFO_BAR_TAG, TIME_PANEL_TAG, FILE_NAME_TAG, CLOCK_TAG)) {
            val input = layout(tag).layoutInput
            assertEquals(tag, 14f * PX_PER_DP, with(input.density) { input.style.fontSize.toPx() }, 0.01f)
            assertEquals(tag, FontWeight(600), input.style.fontWeight)
        }
    }

    @Test
    @Covers(202)
    fun withNoPictureTheTextAndBarsAreGrey() {
        controls.videoSize = VideoSize.UNKNOWN
        show()
        tap()
        val y = seekBarY.toInt()
        val thumb = screen.width / 2
        val image = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        assertEquals(0xFFBFBFBF.toInt(), image.getPixel(thumb, y))
        assertEquals(0xFFBFBFBF.toInt(), image.getPixel(100 * PX_PER_DP + 2, y))
        controls.videoSize = VideoSize(1920, 1080)
        state.showOverlay()
        compose.waitForIdle()
        val video = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        assertEquals("the first frame turns it white", 0xFFFFFFFF.toInt(), video.getPixel(thumb, y))
    }

    @Test
    @Covers(202)
    fun withNoPictureTheOutlineIsBlackAtAlpha200() {
        var content by mutableStateOf(OverlayContent(true, listOf("5:00", "10:00"), "", true, 600, 300, audioOnly = true))
        compose.setContent { Box(Modifier.fillMaxSize().background(Color.White)) { PlayerOverlay(content) } }
        compose.waitForIdle()
        screen = compose.onNode(isRoot()).fetchSemanticsNode().size
        val y = seekBarY.toInt()
        val thumb = screen.width / 2
        assertEquals("over white, black at alpha 200", 55, darkest(compose.onNode(isRoot()).captureToImage().asAndroidBitmap(), thumb, y))
        content = content.copy(audioOnly = false)
        compose.waitForIdle()
        assertEquals("with a picture, black", 0, darkest(compose.onNode(isRoot()).captureToImage().asAndroidBitmap(), thumb, y))
    }

    // the lowest red value round the seek bar's thumb
    private fun darkest(image: Bitmap, x: Int, y: Int): Int =
        (x - 15..x + 15).minOf { px -> (y - 15..y + 15).minOf { py -> android.graphics.Color.red(image.getPixel(px, py)) } }

    private companion object {
        const val PX_PER_DP = 2
        const val TAP_CONFIRM_MILLIS = 1_000L

        // FakePlayerControls' file's folder
        const val PLAYING_FOLDER = "content://test/tree/primary%3AVideos"
    }
}
