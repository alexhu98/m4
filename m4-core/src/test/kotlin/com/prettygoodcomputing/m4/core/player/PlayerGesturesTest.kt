package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gesture rules' edges at 320 dpi (2 px per dp): 48 dp and 64 dp scale, 1000 px/s doesn't. The zones are checked
 * on an 800 by 400 dp screen whose panel ends 50 dp above the bottom, as PlayerScreenTest's.
 */
class PlayerGesturesTest {
    private val gestures = PlayerGestures(densityDpi = 320)

    private fun fling(
        dx: Float,
        dy: Float,
        vx: Float,
        vy: Float,
        duration: Long = 600_000L,
        zone: PanelZone = PanelZone.CENTER,
        volume: Int = 7,
        quietMode: Boolean = false,
    ) = gestures.fling(zone, 500f, 300f, 500f + dx, 300f + dy, vx, vy, duration, volume, quietMode)

    private fun zone(x: Float, y: Float = 300f, rotated: Boolean = false, cutoutWidth: Int = 0, quietMode: Boolean = false) =
        gestures.zone(x, y, WIDTH, ScreenSize(WIDTH, SCREEN_HEIGHT, cutoutWidth), rotated, quietMode)

    @Test
    @Covers(140)
    fun zonesAreTheSideStripsTheSeekColumnsTheTopStripTheMiddleHalfAndTheRest() {
        assertEquals(PanelZone.LEFT_EDGE, zone(59.5f))
        assertEquals("a 120 dp column beside the 30 dp strip", PanelZone.SEEK_TOP, zone(60f))
        assertEquals(PanelZone.SEEK_TOP, zone(299.5f))
        assertEquals(PanelZone.ANY, zone(300f))
        assertEquals(PanelZone.ANY, zone(400f))
        assertEquals(PanelZone.CENTER, zone(400.5f))
        assertEquals(PanelZone.CENTER, zone(1199.5f))
        assertEquals(PanelZone.ANY, zone(1200f))
        assertEquals(PanelZone.ANY, zone(1300f))
        assertEquals(PanelZone.SEEK_TOP, zone(1300.5f))
        assertEquals(PanelZone.SEEK_TOP, zone(1540f))
        assertEquals(PanelZone.RIGHT_EDGE, zone(1540.5f))
    }

    @Test
    @Covers(140)
    fun theColumnsSplitAtHalfTheScreensHeightNotThePanels() {
        assertEquals(PanelZone.SEEK_TOP, zone(100f, y = 370f))
        assertEquals("under half the screen, though below half the panel", PanelZone.SEEK_TOP, zone(100f, y = 399.5f))
        assertEquals(PanelZone.SEEK_BOTTOM, zone(100f, y = 400f))
        assertEquals(PanelZone.SEEK_BOTTOM, zone(1400f, y = 690f))
        assertEquals("the strips run the full height", PanelZone.LEFT_EDGE, zone(10f, y = 10f))
        assertEquals(PanelZone.RIGHT_EDGE, zone(1590f, y = 690f))
    }

    @Test
    @Covers(140)
    fun theTopStripIsAsTallAsTheSideStripsAndOnlyBetweenTheColumns() {
        assertEquals(PanelZone.TOP_EDGE, zone(800f, y = 59.5f))
        assertEquals(PanelZone.CENTER, zone(800f, y = 60f))
        assertEquals(PanelZone.TOP_EDGE, zone(350f, y = 0f))
        assertEquals("the columns come first", PanelZone.SEEK_TOP, zone(200f, y = 0f))
    }

    @Test
    @Covers(174)
    fun inQuietModeTheTopStrips120DpBesideEachColumnIsABackButton() {
        assertEquals("outside quiet mode it is the top strip", PanelZone.TOP_EDGE, zone(400f, y = 10f))
        assertEquals(PanelZone.TOP_BACK, zone(300.5f, y = 10f, quietMode = true))
        assertEquals(PanelZone.TOP_BACK, zone(539.5f, y = 59.5f, quietMode = true))
        assertEquals(PanelZone.TOP_EDGE, zone(540f, y = 10f, quietMode = true))
        assertEquals(PanelZone.TOP_EDGE, zone(1060f, y = 10f, quietMode = true))
        assertEquals(PanelZone.TOP_BACK, zone(1060.5f, y = 10f, quietMode = true))
        assertEquals(PanelZone.TOP_BACK, zone(1300f, y = 10f, quietMode = true))
        assertEquals("only the top strip's height", PanelZone.ANY, zone(400f, y = 60f, quietMode = true))
        assertEquals("the columns and strips come first", PanelZone.SEEK_TOP, zone(200f, y = 10f, quietMode = true))
        assertEquals(PanelZone.RIGHT_EDGE, zone(1590f, y = 10f, quietMode = true))
        assertEquals("and before the big button", PanelZone.TOP_BACK, zone(1200f, y = 10f, rotated = true, quietMode = true))
        assertTrue(gestures.isAtTopEdge(59.5f, cutoutWidth = 0))
        assertFalse(gestures.isAtTopEdge(60f, cutoutWidth = 0))
        assertTrue("as tall as the strips are wide", gestures.isAtTopEdge(99.5f, cutoutWidth = 50))
    }

    @Test
    @Covers(170)
    fun aTurnedVideosBigButtonIsThe80DpThatTheRightColumnLeavesOf200Dp() {
        assertEquals("the big button reaches into the middle half", PanelZone.CENTER, zone(1140f, rotated = true))
        assertEquals(PanelZone.BIG_BUTTON, zone(1140.5f, rotated = true))
        assertEquals(PanelZone.BIG_BUTTON, zone(1300f, rotated = true))
        assertEquals(PanelZone.SEEK_TOP, zone(1300.5f, rotated = true))
        assertEquals("the top strip comes first", PanelZone.TOP_EDGE, zone(1200f, y = 10f, rotated = true))
        assertEquals("only a turned video has it", PanelZone.ANY, zone(1250f))
        assertEquals(PanelZone.SEEK_BOTTOM, zone(1400f, y = 500f, rotated = true))
    }

    @Test
    fun theEdgesWidenToTwiceTheCutoutWhenThatIsWider() {
        assertEquals(60, gestures.edgeWidth(cutoutWidth = 30))
        assertEquals(100, gestures.edgeWidth(cutoutWidth = 50))
        assertEquals(PanelZone.LEFT_EDGE, zone(99.5f, cutoutWidth = 50))
        assertEquals(PanelZone.SEEK_TOP, zone(100f, cutoutWidth = 50))
        assertEquals(PanelZone.TOP_EDGE, zone(800f, y = 99.5f, cutoutWidth = 50))
    }

    @Test
    fun theMiddleHalfIsTheScreensWhenThePanelIsNarrower() {
        val screen = ScreenSize(WIDTH, SCREEN_HEIGHT)
        val panel = WIDTH - 120
        assertEquals("a quarter of the panel, not of the screen", PanelZone.ANY, gestures.zone(380f, 300f, panel, screen, rotated = false))
        assertEquals(PanelZone.CENTER, gestures.zone(400.5f, 300f, panel, screen, rotated = false))
        assertEquals("past three quarters of the panel", PanelZone.CENTER, gestures.zone(1150f, 300f, panel, screen, rotated = false))
        assertEquals("the right column by the panel's width", PanelZone.SEEK_TOP, gestures.zone(1240f, 300f, panel, screen, rotated = false))
    }

    @Test
    fun swipeNeedsMoreThan96PxAndMoreThan1000PxPerSecond() {
        assertEquals(GestureAction.None, fling(96f, 0f, 5000f, 0f))
        assertEquals(GestureAction.Jump(97f, 5000f), fling(97f, 0f, 5000f, 0f))
        assertEquals(GestureAction.None, fling(300f, 0f, 1000f, 0f))
        assertEquals(GestureAction.Jump(-300f, -1001f), fling(-300f, 0f, -1001f, 0f))
    }

    @Test
    fun theFasterAxisDecidesAndATieIsSideways() {
        assertEquals(GestureAction.Jump(200f, 2000f), fling(200f, 200f, 2000f, 2000f))
        assertEquals(GestureAction.ExitOrBlankScreen, fling(0f, 200f, 1999f, 2000f))
        assertEquals("a sideways swipe too short in x is nothing", GestureAction.None, fling(50f, 200f, 2000f, 1000f))
    }

    @Test
    fun diagonalNeedsMoreThan128PxSideways() {
        assertEquals(GestureAction.PushToBackground, fling(128f, -200f, 1000f, -3000f))
        assertEquals(GestureAction.PlayPrevious(markFinished = false), fling(129f, -200f, 1000f, -3000f))
        assertEquals(GestureAction.PlayPrevious(markFinished = true), fling(-129f, -200f, -1000f, -3000f))
        assertEquals(GestureAction.PlayNext(markFinished = false), fling(129f, 200f, 1000f, 3000f))
        assertEquals(GestureAction.PlayNext(markFinished = true), fling(-129f, 200f, -1000f, 3000f))
    }

    @Test
    fun noSwipeWithoutASavedDuration() {
        assertEquals(GestureAction.None, fling(300f, 0f, 3000f, 0f, duration = 0L))
        assertEquals(GestureAction.None, fling(0f, 300f, 0f, 3000f, duration = 0L))
    }

    @Test
    fun swipesFromTheLeftStripDoNothingAndFromAColumnOnlyAPlainUpOrDownDoesNothing() {
        for (dx in listOf(300f, -300f)) assertEquals(GestureAction.None, fling(dx, 0f, dx * 10, 0f, zone = PanelZone.LEFT_EDGE))
        for (dy in listOf(300f, -300f)) assertEquals(GestureAction.None, fling(0f, dy, 0f, dy * 10, zone = PanelZone.LEFT_EDGE))
        for (zone in listOf(PanelZone.SEEK_TOP, PanelZone.SEEK_BOTTOM)) {
            assertEquals(GestureAction.Jump(300f, 3000f), fling(300f, 0f, 3000f, 0f, zone = zone))
            assertEquals(GestureAction.PlayNext(markFinished = false), fling(129f, 200f, 1000f, 3000f, zone = zone))
            assertEquals(GestureAction.None, fling(0f, 300f, 0f, 3000f, zone = zone))
            assertEquals(GestureAction.None, fling(0f, -300f, 0f, -3000f, zone = zone))
        }
        for (zone in listOf(PanelZone.BIG_BUTTON, PanelZone.ANY)) {
            assertEquals(GestureAction.ExitOrBlankScreen, fling(0f, 300f, 0f, 3000f, zone = zone))
            assertEquals(GestureAction.PushToBackground, fling(0f, -300f, 0f, -3000f, zone = zone))
        }
    }

    @Test
    @Covers(160)
    fun aPlainSwipeUpPushesToTheBackgroundOutsideQuietModeWithTheVolumeAbove0AndOtherwiseExits() {
        assertEquals(GestureAction.PushToBackground, fling(0f, -300f, 0f, -3000f))
        assertEquals(GestureAction.PushToBackground, fling(0f, -300f, 0f, -3000f, volume = 1))
        assertEquals("volume 0", GestureAction.Exit, fling(0f, -300f, 0f, -3000f, volume = 0))
        assertEquals("quiet mode", GestureAction.Exit, fling(0f, -300f, 0f, -3000f, quietMode = true))
        assertEquals("a swipe down exits or blanks", GestureAction.ExitOrBlankScreen, fling(0f, 300f, 0f, 3000f))
        assertEquals("in quiet mode too", GestureAction.ExitOrBlankScreen, fling(0f, 300f, 0f, 3000f, quietMode = true, volume = 0))
        assertEquals("diagonal", GestureAction.PlayPrevious(markFinished = false), fling(129f, -300f, 1000f, -3000f))
        assertEquals("from a column", GestureAction.None, fling(0f, -300f, 0f, -3000f, zone = PanelZone.SEEK_BOTTOM))
        assertEquals("no saved duration", GestureAction.None, fling(0f, -300f, 0f, -3000f, duration = 0L))
    }

    @Test
    fun aSwipeUpOrDownFromTheRightStripStepsTheBrightnessOutsideQuietModeOnly() {
        val right = PanelZone.RIGHT_EDGE
        assertEquals(GestureAction.StepBrightness(brighter = true), fling(0f, -300f, 0f, -3000f, zone = right))
        assertEquals(GestureAction.StepBrightness(brighter = false), fling(0f, 300f, 0f, 3000f, zone = right))
        assertEquals("no known duration needed", GestureAction.StepBrightness(brighter = false), fling(0f, 300f, 0f, 3000f, duration = 0L, zone = right))
        assertEquals("sideways", GestureAction.None, fling(300f, 0f, 3000f, 0f, zone = right))
        assertEquals("too slow", GestureAction.None, fling(0f, 300f, 0f, 1000f, zone = right))
        assertEquals("quiet mode", GestureAction.None, fling(0f, -300f, 0f, -3000f, zone = right, quietMode = true))
        assertEquals("quiet mode", GestureAction.None, fling(0f, 300f, 0f, 3000f, zone = right, quietMode = true))
    }

    @Test
    fun aSwipeLeftOrRightOnTheTopStripStepsTheVolumeOncePer1000PxPerSecond() {
        val top = PanelZone.TOP_EDGE
        assertEquals(GestureAction.StepVolume(raise = true, steps = 3), fling(300f, 0f, 3999f, 0f, zone = top))
        assertEquals(GestureAction.StepVolume(raise = false, steps = 1), fling(-300f, 0f, -1001f, 0f, zone = top))
        assertEquals("one step from volume 0", GestureAction.StepVolume(raise = true, steps = 1), fling(300f, 0f, 5000f, 0f, zone = top, volume = 0))
        assertEquals("no known duration needed", GestureAction.StepVolume(raise = false, steps = 2), fling(-300f, 0f, -2500f, 0f, duration = 0L, zone = top))
        assertEquals("quiet mode doesn't gate it", GestureAction.StepVolume(raise = true, steps = 2), fling(300f, 0f, 2000f, 0f, zone = top, quietMode = true))
        assertEquals("up or down", GestureAction.None, fling(0f, 300f, 0f, 3000f, zone = top))
        assertEquals("too slow", GestureAction.None, fling(300f, 0f, 1000f, 0f, zone = top))
        assertEquals("too short", GestureAction.None, fling(96f, 0f, 3000f, 0f, zone = top))
    }

    @Test
    fun aToolbarSwipeNeedsMoreThan48DpSidewaysOnly() {
        assertTrue(gestures.isToolbarSwipe(100f, 197f))
        assertTrue(gestures.isToolbarSwipe(197f, 100f))
        assertFalse(gestures.isToolbarSwipe(100f, 196f))
    }

    @Test
    fun aBlankScreenSwipeNeedsMoreThan48DpAndMoreThan36DpPerSecondEitherWay() {
        assertTrue(gestures.isBlankScreenSwipe(97f, 0f, 73f, 0f))
        assertTrue(gestures.isBlankScreenSwipe(0f, -97f, 0f, -73f))
        assertTrue("the distance and the speed may lie on different axes", gestures.isBlankScreenSwipe(97f, 10f, 5f, 73f))
        assertFalse(gestures.isBlankScreenSwipe(96f, 96f, 1000f, 1000f))
        assertFalse(gestures.isBlankScreenSwipe(500f, 500f, 72f, -72f))
    }

    @Test
    fun aFingerDownInAColumnOrOnTheBigButtonSeeksUnlessForwardSeeksAreCounted() {
        assertEquals(GestureAction.SeekForward, gestures.down(PanelZone.SEEK_TOP, forwardCounted = false))
        assertEquals(GestureAction.SeekForward, gestures.down(PanelZone.BIG_BUTTON, forwardCounted = false))
        assertEquals(GestureAction.SeekBackward, gestures.down(PanelZone.SEEK_BOTTOM, forwardCounted = false))
        for (zone in PanelZone.entries - PanelZone.TOP_BACK) {
            assertEquals(GestureAction.None, gestures.down(zone, forwardCounted = true))
        }
        for (zone in listOf(PanelZone.CENTER, PanelZone.ANY, PanelZone.TOP_EDGE, PanelZone.LEFT_EDGE, PanelZone.RIGHT_EDGE)) {
            assertEquals(GestureAction.None, gestures.down(zone, forwardCounted = false))
        }
    }

    @Test
    @Covers(173, 174)
    fun inQuietModeAFingerDownOnASideStripsTopCornerStepsTheSpeedAndOnABackButtonCancelsItOrSeeksBack() {
        for (zone in listOf(PanelZone.LEFT_EDGE, PanelZone.RIGHT_EDGE)) {
            assertEquals(GestureAction.StepSpeed, gestures.down(zone, forwardCounted = true, atTopEdge = true, quietMode = true))
            assertEquals("below the corner", GestureAction.None, gestures.down(zone, forwardCounted = false, atTopEdge = false, quietMode = true))
            assertEquals("outside quiet mode", GestureAction.None, gestures.down(zone, forwardCounted = false, atTopEdge = true))
        }
        assertEquals(GestureAction.CancelSpeedOrSeekBackward, gestures.down(PanelZone.TOP_BACK, forwardCounted = false))
        assertEquals("whatever is counted", GestureAction.CancelSpeedOrSeekBackward, gestures.down(PanelZone.TOP_BACK, forwardCounted = true))
        assertEquals(GestureAction.None, gestures.down(PanelZone.TOP_EDGE, forwardCounted = false, atTopEdge = true, quietMode = true))
        assertEquals("a back button takes no tap", GestureAction.None, gestures.tap(PanelZone.TOP_BACK, playing = false, repeat = true))
        assertEquals("nor a double tap", GestureAction.None, gestures.doubleTap(PanelZone.TOP_BACK))
        assertEquals("its long press is the top strip's", GestureAction.PictureInPicture, gestures.longPress(PanelZone.TOP_BACK))
        assertEquals(
            "a swipe on it steps the volume",
            GestureAction.StepVolume(raise = true, steps = 2),
            fling(300f, 0f, 2000f, 0f, zone = PanelZone.TOP_BACK, quietMode = true),
        )
        assertEquals(GestureAction.None, fling(0f, 300f, 0f, 3000f, zone = PanelZone.TOP_BACK, quietMode = true))
    }

    @Test
    @Covers(178)
    fun inQuietModeAPlainSwipeUpOrDownFromAColumnPlaysThePreviousOrNextFile() {
        for (zone in listOf(PanelZone.SEEK_TOP, PanelZone.SEEK_BOTTOM)) {
            assertEquals(GestureAction.PlayPrevious(markFinished = false), fling(0f, -300f, 0f, -3000f, zone = zone, quietMode = true))
            assertEquals(GestureAction.PlayNext(markFinished = false), fling(0f, 300f, 0f, 3000f, zone = zone, quietMode = true))
            assertEquals("a diagonal still marks", GestureAction.PlayNext(markFinished = true), fling(-129f, 200f, -1000f, 3000f, zone = zone, quietMode = true))
            assertEquals(GestureAction.Jump(300f, 3000f), fling(300f, 0f, 3000f, 0f, zone = zone, quietMode = true))
            assertEquals("no saved duration", GestureAction.None, fling(0f, 300f, 0f, 3000f, duration = 0L, zone = zone, quietMode = true))
        }
        assertEquals("not the big button", GestureAction.ExitOrBlankScreen, fling(0f, 300f, 0f, 3000f, zone = PanelZone.BIG_BUTTON, quietMode = true))
        assertEquals("nor the side strips", GestureAction.None, fling(0f, 300f, 0f, 3000f, zone = PanelZone.LEFT_EDGE, quietMode = true))
    }

    @Test
    @Covers(176)
    fun inQuietModeHoldingTheTopOfAForwardColumn500To5000MsStartsAForwardRepeatOnce() {
        var now = 1_000L
        val holds = PanelHolds { now }
        fun move() = holds.touch(TouchPhase.MOVE, PanelZone.SEEK_TOP, atTopEdge = true, quietMode = true, repeat = false)
        holds.down(PanelZone.SEEK_TOP)
        assertEquals("the down itself", GestureAction.None, holds.touch(TouchPhase.DOWN, PanelZone.SEEK_TOP, true, true, false))
        now += 499
        assertEquals(GestureAction.None, move())
        now += 1
        assertEquals(GestureAction.SeekForwardRepeat, move())
        assertEquals("once per finger down", GestureAction.None, move())

        holds.down(PanelZone.SEEK_TOP)
        now += 5000
        assertEquals("below the top strip's height", GestureAction.None, holds.touch(TouchPhase.MOVE, PanelZone.SEEK_TOP, false, true, false))
        assertEquals("outside quiet mode", GestureAction.None, holds.touch(TouchPhase.MOVE, PanelZone.SEEK_TOP, true, false, false))
        assertEquals(GestureAction.SeekForwardRepeat, move())

        holds.down(PanelZone.SEEK_TOP)
        now += 5001
        assertEquals("past 5 s", GestureAction.None, move())

        holds.down(PanelZone.BIG_BUTTON)
        now += 600
        assertEquals("a big button's down counts, wherever the finger is now", GestureAction.SeekForwardRepeat, move())

        holds.down(PanelZone.SEEK_BOTTOM)
        now += 600
        assertEquals(GestureAction.None, move())
    }

    @Test
    @Covers(176)
    fun inQuietModeALiftAtTheTopOfAColumnStopsARepeatUnlessAHoldStartedIt() {
        var now = 1_000L
        val holds = PanelHolds { now }
        fun up(repeat: Boolean = true, zone: PanelZone = PanelZone.SEEK_TOP, atTopEdge: Boolean = true) =
            holds.touch(TouchPhase.UP, zone, atTopEdge, quietMode = true, repeat = repeat)
        holds.down(PanelZone.SEEK_TOP)
        now += 600
        assertEquals("the long press's repeat", GestureAction.CancelSeekRepeat, up())

        holds.down(PanelZone.SEEK_TOP)
        now += 600
        assertEquals(GestureAction.SeekForwardRepeat, holds.touch(TouchPhase.MOVE, PanelZone.SEEK_TOP, true, true, false))
        assertEquals("the hold's repeat goes on, as in K4", GestureAction.None, up())

        holds.down(PanelZone.SEEK_TOP)
        assertEquals("no repeat runs", GestureAction.None, up(repeat = false))
        holds.down(PanelZone.SEEK_TOP)
        assertEquals("lifted below the top strip's height", GestureAction.None, up(atTopEdge = false))
        assertEquals("lifted on a back button", GestureAction.CancelSeekRepeat, up(zone = PanelZone.TOP_BACK, atTopEdge = true))
        holds.down(PanelZone.CENTER)
        assertEquals(GestureAction.None, up())
    }

    @Test
    @Covers(175)
    fun inQuietModeHoldingABackButton500To5000MsPlaysTheNextFileOnce() {
        var now = 1_000L
        val holds = PanelHolds { now }
        fun move(zone: PanelZone = PanelZone.TOP_BACK, quietMode: Boolean = true) =
            holds.touch(TouchPhase.MOVE, zone, atTopEdge = true, quietMode = quietMode, repeat = true)
        holds.down(PanelZone.TOP_BACK)
        now += 499
        assertEquals(GestureAction.None, move())
        now += 1
        assertEquals(GestureAction.PlayNext(markFinished = false), move())
        assertEquals("once per finger down", GestureAction.None, move())

        holds.down(PanelZone.TOP_BACK)
        now += 5000
        assertEquals("moved off it", GestureAction.None, move(zone = PanelZone.TOP_EDGE))
        assertEquals("outside quiet mode", GestureAction.None, move(quietMode = false))
        assertEquals(GestureAction.PlayNext(markFinished = false), holds.touch(TouchPhase.DOWN, PanelZone.TOP_BACK, true, true, false))

        holds.down(PanelZone.TOP_BACK)
        now += 5001
        assertEquals("past 5 s", GestureAction.None, move())

        holds.down(PanelZone.TOP_BACK)
        now += 100
        assertEquals("a lift ends the hold, and stops no repeat", GestureAction.None, holds.touch(TouchPhase.UP, PanelZone.TOP_BACK, true, true, true))
        now += 500
        assertEquals(GestureAction.None, move())
    }

    @Test
    fun tapsAndPressesByZone() {
        assertEquals(GestureAction.ToggleOverlay, gestures.tap(PanelZone.CENTER, playing = true, repeat = false))
        assertEquals(GestureAction.CloseToList, gestures.tap(PanelZone.CENTER, playing = false, repeat = false))
        assertEquals(GestureAction.CancelSeekRepeat, gestures.tap(PanelZone.CENTER, playing = true, repeat = true))
        for (zone in listOf(PanelZone.SEEK_TOP, PanelZone.SEEK_BOTTOM, PanelZone.BIG_BUTTON)) {
            assertEquals(GestureAction.CancelSeekRepeat, gestures.tap(zone, playing = true, repeat = true))
            assertEquals(GestureAction.None, gestures.tap(zone, playing = false, repeat = false))
        }
        for (zone in listOf(PanelZone.ANY, PanelZone.TOP_EDGE, PanelZone.LEFT_EDGE, PanelZone.RIGHT_EDGE)) {
            assertEquals(GestureAction.None, gestures.tap(zone, playing = false, repeat = true))
        }
        for (zone in listOf(PanelZone.ANY, PanelZone.LEFT_EDGE, PanelZone.RIGHT_EDGE, PanelZone.BIG_BUTTON)) {
            assertEquals(GestureAction.None, gestures.doubleTap(zone))
        }
        assertEquals(GestureAction.PauseOrResume, gestures.doubleTap(PanelZone.CENTER))
        assertEquals(GestureAction.CycleEffectsMode, gestures.doubleTap(PanelZone.TOP_EDGE))
        assertEquals(GestureAction.None, gestures.doubleTap(PanelZone.SEEK_TOP))
        assertEquals(GestureAction.CloseToList, gestures.longPress(PanelZone.CENTER))
        assertEquals(GestureAction.CloseToList, gestures.longPress(PanelZone.BIG_BUTTON))
        assertEquals(GestureAction.SeekForwardRepeat, gestures.longPress(PanelZone.SEEK_TOP))
        assertEquals(GestureAction.SeekBackwardRepeat, gestures.longPress(PanelZone.SEEK_BOTTOM))
        assertEquals(GestureAction.None, gestures.longPress(PanelZone.ANY))
        assertEquals(GestureAction.PictureInPicture, gestures.longPress(PanelZone.TOP_EDGE))
    }

    @Test
    fun overlayShowsFor30SecondsAndTogglesOnThatRule() {
        var now = 0L
        val overlay = OverlayTimer { now }
        assertFalse(overlay.isShown)
        overlay.toggle(held = false)
        assertTrue(overlay.isShown)
        now = OverlayTimer.SHOW_TIME
        assertTrue(overlay.isShown)
        now++
        assertFalse(overlay.isShown)
        overlay.show()
        overlay.toggle(held = false)
        assertFalse(overlay.isShown)
    }

    private companion object {
        const val WIDTH = 1600
        const val SCREEN_HEIGHT = 800
    }
}
