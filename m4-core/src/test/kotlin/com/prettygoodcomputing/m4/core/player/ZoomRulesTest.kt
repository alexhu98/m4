package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * K4's fit and zoom rules (PlayerFragment.kt:645-711, 1079-1199; DataStore.kt:1197-1216), with cases read from its
 * code (answer 1B, P3-D01). The screen is the S26's 2340 x 1080 px unless a case says otherwise.
 */
class ZoomRulesTest {
    private val fill = VideoZoom()
    private val extraFit = VideoZoom(resizeMode = ResizeMode.FIT, scale = 1.1f)
    private val exactFit = VideoZoom(resizeMode = ResizeMode.FIT, scale = 1.0f, fitExactly = true)

    private fun input(
        name: String = "a.mp4",
        width: Int = 1920,
        height: Int = 1080,
        rotated: Boolean = false,
        resizeMode: Int = -1,
        scaleFactor: Float = 0.0f,
        folder: String = "u",
        videoWidth: Int = 0,
        videoHeight: Int = 0,
        screen: ScreenSize = S26,
        inPictureInPicture: Boolean = false,
    ) = ZoomInput(
        file = FileItem(
            url = "content://com.android.externalstorage.documents/tree/primary%3A$folder/document/" +
                "primary%3A$folder%2F${name.replace(" ", "%20")}",
            width = width,
            height = height,
            rotated = rotated,
            resizeMode = resizeMode,
            scaleFactor = scaleFactor,
        ),
        screen = screen,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        inPictureInPicture = inPictureInPicture,
    )

    private fun fit(scale: Float, exact: Boolean = false, save: Boolean = true, translationX: Float = 0.0f) =
        ZoomChange(VideoZoom(ResizeMode.FIT, scale, translationX, fitExactly = exact), save)

    @Test
    @Covers(207)
    fun autoFitTakesTheRememberedZoomFirstThenShapeNameFolderAndPortrait() {
        val remembered = input(name = "Clip 7C.m4", width = 1440, resizeMode = ResizeMode.FIT, scaleFactor = 1.1f)
        assertEquals(fit(1.1f, save = false), ZoomRules.autoFit(fill, remembered))
        assertEquals(
            ZoomChange(fill, save = false),
            ZoomRules.autoFit(extraFit, input(resizeMode = ResizeMode.ZOOM, scaleFactor = 1.0f)),
        )
        assertEquals(fit(1.0f, exact = true), ZoomRules.autoFit(fill, input(name = "Clip 7C.mkv", width = 1440)))
        assertEquals(fit(1.0f, exact = true), ZoomRules.autoFit(fill, input(name = "Clip 7C.m4", folder = "t")))
        assertEquals(fit(1.1f), ZoomRules.autoFit(fill, input(name = "Clip 7C.mkv", folder = "t")))
        assertEquals(fit(1.8f), ZoomRules.autoFit(fill, input(width = 1080, height = 1920, folder = "t")))
        assertEquals(fit(1.8f), ZoomRules.autoFit(fill, input(width = 1080, height = 1920)))
        assertNull(ZoomRules.autoFit(fill, input()))
        assertEquals(ZoomChange(fill, save = true), ZoomRules.autoFit(extraFit, input()))
        assertEquals(ZoomChange(fill, save = true), ZoomRules.autoFit(exactFit, input()))
    }

    @Test
    @Covers(207)
    fun autoFitLeavesATurnedVideoAndAZoomWithoutAScale() {
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        assertNull(ZoomRules.autoFit(turned, input(rotated = true, resizeMode = ResizeMode.FIT, scaleFactor = 1.0f)))
        assertNull(ZoomRules.autoFit(fill, input(resizeMode = ResizeMode.FIT, scaleFactor = 0.0f)))
        assertEquals(fit(1.0f, exact = true), ZoomRules.autoFit(fill, input(name = "Clip 7C.m4", resizeMode = 0)))
    }

    @Test
    @Covers(208)
    fun aVideoNarrowerThan14By9OpensAtExactFitByTheRecordsSize() {
        assertEquals(fit(1.0f, exact = true), ZoomRules.autoFit(fill, input(width = 1440, height = 1080)))
        assertEquals(fit(1.0f, exact = true), ZoomRules.autoFit(fill, input(width = 1399, height = 900)))
        assertNull(ZoomRules.autoFit(fill, input(width = 1400, height = 900)))
        assertNull(ZoomRules.autoFit(fill, input(width = 0, height = 0, videoWidth = 1440, videoHeight = 1080)))
        assertTrue(ZoomRules.isSquare(FileItem("a", width = 640, height = 480)))
        assertFalse(ZoomRules.isSquare(FileItem("a", width = 1280, height = 720)))
        assertFalse(ZoomRules.isSquare(FileItem("a", width = 480, height = 480)))
        assertFalse(ZoomRules.isSquare(FileItem("a", width = 480, height = 640)))
    }

    @Test
    @Covers(209)
    fun namesEndingInADigitAndCFitAndTFoldersGetTheZoomedFit() {
        assertEquals(fit(1.0f, exact = true), ZoomRules.autoFit(fill, input(name = "Clip 7C.m4")))
        assertEquals(fit(1.1f), ZoomRules.autoFit(fill, input(name = "Clip 7C.mkv.m4")))
        assertEquals(fit(1.1f), ZoomRules.autoFit(fill, input(name = "Clip 7C.mkv")))
        assertEquals(fit(1.1f), ZoomRules.autoFit(fill, input(folder = "t")))
        assertEquals(fit(1.8f), ZoomRules.autoFit(fill, input(folder = "t", width = 1080, height = 1920)))
        assertNull(ZoomRules.autoFit(fill, input(name = "ClipC.m4")))
        assertNull(ZoomRules.autoFit(fill, input(name = "Clip 7c.m4")))
        assertNull(ZoomRules.autoFit(fill, input(name = "Clip 7C.mp4")))
        assertNull(ZoomRules.autoFit(fill, input(folder = "tv")))
        assertFalse(ZoomRules.shouldExactFit("C.m4"))
        assertTrue(ZoomRules.shouldExactFit("7C.m4"))
        assertTrue(ZoomRules.shouldFit("content://x/tree/primary%3At/document/primary%3At%2Fsub%2Fa.mp4"))
    }

    @Test
    @Covers(210)
    fun aFitARuleOrPinchChoosesIsSavedAndARememberedOneIsRestoredUnsaved() {
        val ruled = ZoomRules.autoFit(fill, input(name = "Clip 7C.mkv"))!!
        assertTrue(ruled.save)
        val saved = input(name = "Clip 7C.mkv", resizeMode = ruled.zoom.resizeMode, scaleFactor = ruled.zoom.scale)
        assertEquals(ZoomChange(ruled.zoom, save = false), ZoomRules.autoFit(fill, saved))

        val pinched = ZoomRules.pinch(fill, input(), 0.4f)!!
        assertEquals(fit(1.1f), pinched)
        val reopened = input(resizeMode = ResizeMode.FIT, scaleFactor = 1.1f)
        assertEquals(fit(1.1f, save = false), ZoomRules.autoFit(fill, reopened))
        assertEquals(
            fit(1.0f, exact = true, save = false),
            ZoomRules.autoFit(fill, input(resizeMode = ResizeMode.FIT, scaleFactor = 1.0f)),
        )
    }

    @Test
    @Covers(210)
    fun aPlainFileOpenedOverAFitSavesFillByTheModeBeforeTheLock() {
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        val afterTurned = ZoomRules.lockRotated(turned, input())!!
        assertEquals(fill, afterTurned)
        assertEquals(
            ZoomChange(fill, save = true),
            ZoomRules.autoFit(afterTurned, input(), resizeModeBeforeLock = turned.resizeMode),
        )
        val inPip = input(inPictureInPicture = true)
        val afterFitInPip = ZoomRules.lockRotated(extraFit, inPip, force = true)!!
        assertEquals(
            ZoomChange(fill, save = true),
            ZoomRules.autoFit(afterFitInPip, inPip, resizeModeBeforeLock = extraFit.resizeMode),
        )
        assertNull(ZoomRules.autoFit(fill, input(), resizeModeBeforeLock = ResizeMode.ZOOM))
        assertEquals(
            fit(1.0f, exact = true),
            ZoomRules.autoFit(fill, input(name = "Clip 7C.m4"), resizeModeBeforeLock = ResizeMode.FIT),
        )
    }

    @Test
    @Covers(211)
    fun aTurnedVideoTurnsMinus90AtItsZoomByScreenWidthAndIsNotSaved() {
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        assertEquals(turned, ZoomRules.lockRotated(fill, input(rotated = true)))
        assertEquals(
            turned.copy(scale = 2.0f),
            ZoomRules.lockRotated(extraFit, input(rotated = true, screen = ScreenSize(2160, 1080))),
        )
        assertEquals(
            turned.copy(scale = 1.8f),
            ZoomRules.lockRotated(fill, input(rotated = true, screen = ScreenSize(1920, 1080))),
        )
        assertEquals(turned, ZoomRules.lockRotated(fill, input(rotated = true, screen = ScreenSize(1600, 810))))
        assertNull(ZoomRules.lockRotated(turned.copy(scale = 1.0f), input(rotated = true)))
        assertEquals(turned, ZoomRules.lockRotated(turned.copy(scale = 1.0f), input(rotated = true), force = true))
        assertEquals(fill, ZoomRules.lockRotated(turned, input()))
        assertNull(ZoomRules.lockRotated(extraFit, input()))
        val inPip = input(rotated = true, inPictureInPicture = true)
        assertNull(ZoomRules.lockRotated(turned, inPip))
        assertEquals(fill, ZoomRules.lockRotated(turned, inPip, force = true))
        assertEquals(fill, ZoomRules.lockRotated(fill, inPip))
    }

    @Test
    @Covers(211)
    fun wideAndFullWideScreensAreK4sSizes() {
        assertTrue(S26.isFullWideScreen)
        assertTrue(S26.isWideScreen)
        assertFalse(ScreenSize(2160, 1080).isFullWideScreen)
        assertTrue(ScreenSize(2160, 1080).isWideScreen)
        assertFalse(ScreenSize(2340, 1029).isWideScreen)
        assertFalse(ScreenSize(1920, 1080).isWideScreen)
        assertTrue(ScreenSize(1551, 810).isFullWideScreen)
        assertFalse(ScreenSize(1550, 810).isWideScreen)
    }

    @Test
    fun splitScreensAreK4sSizes() {
        assertTrue(ScreenSize(1080, 1000).isSplitScreen)
        assertTrue(ScreenSize(1599, 1080).isSplitScreen)
        assertFalse(ScreenSize(1600, 1080).isSplitScreen)
        assertFalse(ScreenSize(1599, 1079).isSplitScreen)
        assertFalse(S26.isSplitScreen)
    }

    @Test
    @Covers(212)
    fun aPortraitVideoOpensFittedAt1Point8ByThePlayersSizeElseTheRecords() {
        assertEquals(fit(1.8f), ZoomRules.autoFit(fill, input(width = 1080, height = 1920)))
        assertEquals(
            fit(1.8f),
            ZoomRules.autoFit(fill, input(width = 0, height = 0, videoWidth = 1080, videoHeight = 1920)),
        )
        assertNull(ZoomRules.autoFit(fill, input(width = 1080, height = 1920, videoWidth = 1920, videoHeight = 1080)))
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        assertEquals(
            VideoZoom(ResizeMode.FIT, 1.8f),
            ZoomRules.lockRotated(turned, input(width = 1080, height = 1920)),
        )
    }

    @Test
    @Covers(221)
    fun aPinchInOnATurnedVideoGives1Point0AndAPinchOutTurnsItsZoomBack() {
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        val pinchedIn = ZoomRules.pinch(turned, input(rotated = true), 0.4f)!!
        assertEquals(
            ZoomChange(VideoZoom(ResizeMode.FIT, 1.0f, (1080f - 2340f) / 2f, -90.0f), save = true),
            pinchedIn,
        )
        val unknownSize = ZoomRules.pinch(turned, input(rotated = true, width = 0, height = 0), 0.4f)!!
        assertEquals(9.0f / 16.0f, unknownSize.zoom.scale)
        assertEquals((1080f * 9f / 16f - 2340f) / 2f, unknownSize.zoom.translationX)
        assertEquals(
            ZoomChange(turned, save = true),
            ZoomRules.pinch(pinchedIn.zoom, input(rotated = true), 2.0f),
        )
        assertEquals(ZoomChange(turned, save = true), ZoomRules.pinch(turned, input(rotated = true), 2.0f))
    }

    @Test
    fun pinchingInStepsFillToTheZoomedFitToExactFitAndOutBack() {
        assertEquals(fit(1.1f), ZoomRules.pinch(fill, input(), 0.4f))
        assertEquals(fit(1.8f), ZoomRules.pinch(fill, input(width = 1080, height = 1920), 0.4f))
        assertEquals(fit(1.0f, exact = true), ZoomRules.pinch(extraFit, input(), 0.4f))
        assertEquals(fit(1.0f, exact = true), ZoomRules.pinch(exactFit, input(), 0.4f))
        assertEquals(fit(1.1f), ZoomRules.pinch(exactFit, input(), 2.0f))
        assertEquals(ZoomChange(fill, save = true), ZoomRules.pinch(extraFit, input(), 2.0f))
        assertNull(ZoomRules.pinch(fill, input(), 2.0f))
        for (factor in listOf(0.5f, 1.0f, 1.8f)) {
            assertNull(ZoomRules.pinch(fill, input(), factor))
            assertNull(ZoomRules.pinch(extraFit, input(), factor))
            assertNull(ZoomRules.pinch(exactFit, input(), factor))
        }
    }

    @Test
    fun aPinchDuringTheLastChangesAnimationTestsTheModeTheViewShows() {
        assertEquals(
            "a remembered fit still in Fill: the zoomed fit, not exact fit",
            fit(1.1f),
            ZoomRules.pinch(extraFit, input(), 0.4f, shownResizeMode = ResizeMode.ZOOM),
        )
        assertEquals(
            "turning back to Fill, still in Fit: Fill, saved",
            ZoomChange(fill, save = true),
            ZoomRules.pinch(fill, input(), 2.0f, shownResizeMode = ResizeMode.FIT),
        )
    }

    @Test
    fun aTwistTurnsPast45DegreesShortOfAFullTurn() {
        assertTrue(ZoomRules.isTwist(46f))
        assertTrue(ZoomRules.isTwist(-46f))
        assertTrue(ZoomRules.isTwist(314f))
        assertFalse(ZoomRules.isTwist(45f))
        assertFalse(ZoomRules.isTwist(315f))
        assertFalse(ZoomRules.isTwist(-10f))
    }

    @Test
    fun anOpenMakesOneChangeFromTheLockAndAutoFitTogether() {
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        assertNull(ZoomRules.open(fill, input()))
        assertEquals(fit(1.0f, exact = true), ZoomRules.open(fill, input(width = 1440)))
        assertEquals(fit(1.0f, exact = true), ZoomRules.open(turned, input(width = 1440)))
        assertEquals(ZoomChange(fill, save = true), ZoomRules.open(turned, input()))
        assertEquals(fit(1.1f, save = false), ZoomRules.open(turned, input(resizeMode = ResizeMode.FIT, scaleFactor = 1.1f)))
        val locked = ZoomRules.open(fill, input(rotated = true))!!
        assertEquals(ZoomChange(turned, save = false), locked)
        assertFalse(locked.resizesFirst)
        assertNull(ZoomRules.open(turned, input(rotated = true)))
        assertEquals(locked, ZoomRules.open(turned, input(rotated = true), forceLock = true))
    }

    @Test
    fun anOpenDuringTheLastChangesAnimationTestsTheRotationAndModeTheViewShows() {
        val turned = VideoZoom(ResizeMode.FIT, 2.2f, rotation = -90.0f)
        assertEquals(
            "turning, still in Fill: the lock back alone, nothing saved",
            ZoomChange(fill, save = false),
            ZoomRules.open(turned, input(), shownRotation = -45.0f, shownResizeMode = ResizeMode.ZOOM),
        )
        assertNull(
            "a remembered fit still in Fill: the plain file leaves it be",
            ZoomRules.open(extraFit, input(), shownResizeMode = ResizeMode.ZOOM),
        )
        assertNull(
            "turning back, not yet upright: a turned file isn't locked",
            ZoomRules.open(fill, input(rotated = true), shownRotation = -45.0f),
        )
    }

    @Test
    fun subtitlesScaleOnlyInFillWhenTheFrameIsTallerThanTheView() {
        assertEquals(1.1f * 1080f / 1316f, ZoomRules.subtitleRatio(ResizeMode.ZOOM, 1316, 1080)!!, 0.0001f)
        assertNull(ZoomRules.subtitleRatio(ResizeMode.ZOOM, 1080, 1080))
        assertNull(ZoomRules.subtitleRatio(ResizeMode.FIT, 1316, 1080))
    }

    private companion object {
        val S26 = ScreenSize(2340, 1080)
    }
}
