package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.testing.Covers
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The overlay's text over a playing video on a device, read from screenshots: from Android 13 the text shader gives each
 * panel white text with a black outline over a dark picture and black text with a white outline over a light one;
 * before Android 13, or with a shader the GPU rejects, every panel is white with a black outline. The clip's left half
 * is dark grey (0x40) and its right half light grey (0xC0), so the info bar (top left) sits over the dark half and the
 * time panel (top right) over the light half. A panel's colour is read from its glyphs' edges: where the video gives way
 * to a glyph, the outline comes first, darker than the video for white text and lighter for black. A grey 4:3 clip,
 * fitted, leaves black bars under both panels.
 */
@RunWith(AndroidJUnit4::class)
class OverlayTextTest {
    private val device = DeviceSupport()

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun putBack() {
        TextShader.playerSource = TextShader.SOURCE
        device.stopServiceAndDeleteClips()
    }

    @Test
    @Covers(196)
    fun eachPanelIsWhiteOverADarkVideoAndBlackOverALightOne() {
        assumeShaderRuns()
        playAndRead(infoBarWhite = true, timePanelWhite = false)
    }

    @Test
    @Covers(201)
    fun beforeAndroid13EveryPanelIsWhiteWithABlackOutline() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        playAndRead(infoBarWhite = true, timePanelWhite = true)
    }

    @Test
    @Covers(201)
    fun aRejectedShaderFallsBackToWhiteWithABlackOutline() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        TextShader.playerSource = "not a shader"
        playAndRead(infoBarWhite = true, timePanelWhite = true)
    }

    // the shader's layer is black where no video is behind it, as K4's player_view_layout, so the text over the bars of
    // a 4:3 video fitted to the wider screen still shows, white over black
    @Test
    fun theTextOverAFittedVideosBarsShows() {
        assumeShaderRuns()
        val fitted: (String) -> FileItem = { FileItem(it, resizeMode = ResizeMode.FIT, scaleFactor = 1.0f) }
        play("grey-4x3-90s.mp4", fitted, Panels(infoBarWhite = true, timePanelWhite = true)) { shot ->
            regions(shot) { left, right, bottom -> whitePixels(shot, left, right, bottom) >= MIN_EDGES }
        }
    }

    // K4's text outline is a 2 px stroke at any density, half of it inside the glyph, so about 1 px shows round each
    // glyph, where 2 dp would show 2.6 px at 420 dpi: the median run of outline from the video's grey to a glyph, across
    // the info bar over the dark half, as the overlay draws it (White outline)
    @Test
    @Covers(409)
    fun theTextOutlineIsK4s2PxAtAnyDensity() {
        TextShader.playerSource = "not a shader"
        var runs = emptyList<Int>()
        try {
            play("dark-light-90s.mp4", ::FileItem, true) { shot ->
                runs = outlineRuns(shot, 0, (shot.width * 0.35f).toInt(), topRows().coerceAtMost(shot.height))
                runs.size >= MIN_EDGES && runs.sorted()[runs.size / 2] <= MAX_OUTLINE_RUN
            }
        } catch (failure: AssertionError) {
            throw AssertionError("outline runs ${runs.sorted()}", failure)
        }
    }

    // the look check against docs/reference/k4-s26-player.jpg: the screen saved as /data/local/tmp/look-check.png, only
    // with -e lookCheck true, on a display set to the S26's 1080 x 2340 at 480 dpi
    @Test
    fun lookCheck() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("lookCheck") == "true")
        assumeFalse(SWIFT_SHADER, Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && device.drawsWithGlesTranslatorOnSwiftShader())
        playAndRead(infoBarWhite = true, timePanelWhite = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            device.shell("screencap -p /data/local/tmp/look-check.png")
        }
    }

    // P3-D53: below Android 9 the info text is sans-serif-medium, as XorPlayerView.INFO_TYPEFACE, which Compose resolves
    @Test
    @Covers(194)
    fun beforeAndroid9TheInfoTextIsSansSerifMedium() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
        val resolved = createFontFamilyResolver(device.context).resolve(infoFontFamily(), infoFontWeight() ?: FontWeight.Normal).value as Typeface
        val sample = "38:15 1920  x 960 984M"
        assertEquals(width(Typeface.create("sans-serif-medium", Typeface.NORMAL), sample), width(resolved, sample), 0.01f)
        assertNotEquals(width(Typeface.DEFAULT, sample), width(resolved, sample), 0.01f)
    }

    private fun assumeShaderRuns() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        assumeFalse(SWIFT_SHADER, device.drawsWithGlesTranslatorOnSwiftShader())
    }

    private fun width(typeface: Typeface, text: String): Float =
        Paint().apply { this.typeface = typeface; textSize = 14f * device.context.resources.displayMetrics.density }.measureText(text)

    private fun playAndRead(infoBarWhite: Boolean, timePanelWhite: Boolean, read: (Bitmap) -> Unit = {}) =
        play("dark-light-90s.mp4", ::FileItem, Panels(infoBarWhite, timePanelWhite), ::panels).let(read)

    // the clip played until a landscape screenshot reads as expected, or the wait's end; the last screenshot
    private fun <T> play(asset: String, record: (String) -> FileItem, expected: T, read: (Bitmap) -> T): Bitmap {
        val clip = device.clip(asset, "clip.mp4", record)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(clip, listOf(clip)) }
            device.waitFor("the video playing", { "${activity.playback.controller?.playerError}" }) {
                val controller = activity.playback.controller
                controller?.isPlaying == true && controller.videoSize.width > 0
            }
            device.waitFor("the system bars to hide") { !device.statusBarShown(activity) && !device.navigationBarShown(activity) }
            var found: T? = null
            var shot: Bitmap? = null
            val end = SystemClock.elapsedRealtime() + DeviceSupport.TIMEOUT_MS
            while (SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(500)
                shot = screenshot()
                found = if (shot.width > shot.height) read(shot) else null
                if (found == expected) break
            }
            if (found != expected) {
                val shown = "the last screenshot ${shot?.width} x ${shot?.height}, ${shownState(scenario, activity)}"
                assertEquals("the info bar and the time panel, $shown", expected, found)
            }
            return checkNotNull(shot)
        }
    }

    private fun shownState(scenario: ActivityScenario<MainActivity>, activity: MainActivity): String {
        val window = device.onMain {
            val controller = activity.playback.controller
            "requested orientation ${activity.requestedOrientation}, configuration orientation " +
                "${activity.resources.configuration.orientation}, finishing ${activity.isFinishing}, controller " +
                "${controller?.let { "playback state ${it.playbackState}, playing ${it.isPlaying}" }}"
        }
        return "activity ${scenario.state}, $window, ${device.inputDispatcherState()}"
    }

    private data class Panels(val infoBarWhite: Boolean?, val timePanelWhite: Boolean?)

    private fun screenshot(): Bitmap {
        val shot = checkNotNull(device.instrumentation.uiAutomation.takeScreenshot()) { "no screenshot" }
        return shot.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun panels(shot: Bitmap): Panels = regions(shot) { left, right, bottom -> whiteText(shot, left, right, bottom) }

    // the top 60 dp, the info bar in the left 35% and the time panel in the right 35%
    private fun regions(shot: Bitmap, read: (left: Int, right: Int, bottom: Int) -> Boolean?): Panels {
        val bottom = topRows().coerceAtMost(shot.height)
        val side = (shot.width * 0.35f).toInt()
        return Panels(read(0, side, bottom), read(shot.width - side, shot.width, bottom))
    }

    private fun topRows(): Int = (60 * device.context.resources.displayMetrics.density).toInt()

    // scanning each row both ways, the pixels between the video's grey and a glyph more than 16 lighter than it
    private fun outlineRuns(shot: Bitmap, left: Int, right: Int, bottom: Int): List<Int> {
        val greys = IntArray(256)
        for (y in 0 until bottom) for (x in left until right) greys[grey(shot.getPixel(x, y))]++
        val background = greys.indices.maxBy { greys[it] }
        val runs = mutableListOf<Int>()
        for (y in 0 until bottom) {
            for (direction in listOf(left until right, (left until right).reversed())) {
                var run = -1
                for (x in direction) {
                    val difference = grey(shot.getPixel(x, y)) - background
                    when {
                        difference > 16 -> {
                            if (run > 0) runs += run
                            run = -1
                        }
                        abs(difference) <= 6 -> run = 0
                        run >= 0 -> run++
                    }
                }
            }
        }
        return runs
    }

    private fun whitePixels(shot: Bitmap, left: Int, right: Int, bottom: Int): Int {
        var count = 0
        for (y in 0 until bottom) for (x in left until right) if (grey(shot.getPixel(x, y)) >= 230) count++
        return count
    }

    // each step from the video's grey into something more than 16 away from it, scanning each row both ways: darker
    // first is a black outline round white text, lighter first a white one round black text; null with too few
    private fun whiteText(shot: Bitmap, left: Int, right: Int, bottom: Int): Boolean? {
        val greys = IntArray(256)
        for (y in 0 until bottom) for (x in left until right) greys[grey(shot.getPixel(x, y))]++
        val background = greys.indices.maxBy { greys[it] }
        var darker = 0
        var lighter = 0
        for (y in 0 until bottom) {
            for (direction in listOf(left until right, (left until right).reversed())) {
                var onBackground = false
                for (x in direction) {
                    val difference = grey(shot.getPixel(x, y)) - background
                    when {
                        abs(difference) <= 6 -> onBackground = true
                        abs(difference) > 16 && onBackground -> {
                            if (difference < 0) darker++ else lighter++
                            onBackground = false
                        }
                        abs(difference) > 16 -> onBackground = false
                    }
                }
            }
        }
        if (darker + lighter < MIN_EDGES) return null
        return darker > lighter
    }

    private fun grey(color: Int): Int = (Color.red(color) + Color.green(color) + Color.blue(color)) / 3

    private companion object {
        const val MIN_EDGES = 20
        const val MAX_OUTLINE_RUN = 2
        const val SWIFT_SHADER = "the text shader takes an emulator whose GLES translator draws on SwiftShader offline (P3-D93)"
    }
}
