package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.library.FileItem
import kotlin.math.abs

/** K4's AspectRatioFrameLayout resize modes (ExoPlayer 2.18.7), the values FileItem.resizeMode keeps. */
object ResizeMode {
    const val FIT = 0
    const val ZOOM = 4
}

/** The screen in px as K4's App.getDisplayMetrics gives it, and the cutout's width (MainActivity.getDisplayCutoutWidth). */
data class ScreenSize(val width: Int, val height: Int, val cutoutWidth: Int = 0) {
    /** App.isWideScreen */
    val isWideScreen: Boolean
        get() = (width > 1550 && height == 810) || (width > 2100 && height in 1030..1080)

    /** App.isFullWideScreen */
    val isFullWideScreen: Boolean
        get() = (width > 1550 && height == 810) || (width > 2200 && height in 1030..1080)

    /** App.isSplitScreen */
    val isSplitScreen: Boolean
        get() = width == 1080 || (width < 1600 && height == 1080)
}

/**
 * The video view's zoom as K4's PlayerFragment keeps it: the view's resizeMode, scale, translationX and rotation, and
 * mFitExactly. Each is the value the view holds once its 200 ms animation ends.
 */
data class VideoZoom(
    val resizeMode: Int = ResizeMode.ZOOM,
    val scale: Float = ZoomRules.VIDEO_EXACT_FIT,
    val translationX: Float = 0.0f,
    val rotation: Float = 0.0f,
    val fitExactly: Boolean = false,
)

/**
 * What a zoom rule reads: the file's record, the player's video size and the screen. The video size is 0 at an open,
 * as K4's playItem, adoptItem and onPlaylistChange reset it, and until the first frame; a pinch or twist reads it.
 */
data class ZoomInput(
    val file: FileItem,
    val screen: ScreenSize,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val inPictureInPicture: Boolean = false,
)

/** A new zoom; [save] when K4's applyZoom writes its resizeMode and scale to the file's record. */
data class ZoomChange(val zoom: VideoZoom, val save: Boolean) {
    /**
     * Whether the view takes the new resizeMode as the animation starts: applyZoom, the only call that saves, sets it
     * before animating, where lockRotatedVideo and setPlayerZoomLevel set it in their end action.
     */
    val resizesFirst: Boolean
        get() = save
}

/** K4's fit and zoom rules: PlayerFragment's lockRotatedVideo, autoFitVideo, scalePlayer and the calls under them. */
object ZoomRules {
    const val ASPECT_RATIO_FIT = 14.0
    const val ON_SCALE_FACTOR_LOW = 0.5
    const val ON_SCALE_FACTOR_HIGH = 1.8
    const val ON_ROTATE_ANGLE = 45.0
    const val PORTRAIT_VIDEO_MEDIUM_ZOOM = 1.8f
    const val LANDSCAPE_VIDEO_EXTRA_ZOOM = 1.1f
    const val VIDEO_EXACT_FIT = 1.0f
    const val ROTATED_VIDEO_FULL_WIDE_ZOOM = 2.2f
    const val ROTATED_VIDEO_WIDE_ZOOM = 2.0f

    /** DataStore.shouldExactFitVideo: a digit before "C.m4". */
    fun shouldExactFit(url: String): Boolean = hasDigitBeforeSuffix(url, "C.m4")

    /** DataStore.shouldExtraZoomFitVideo: a digit before "C.mkv.m4" or "C.mkv". */
    fun shouldExtraZoomFit(url: String): Boolean =
        hasDigitBeforeSuffix(url, "C.mkv.m4") || hasDigitBeforeSuffix(url, "C.mkv")

    /** DataStore.shouldFitVideo: a file under a "t" folder, as its encoded document id says. */
    fun shouldFit(url: String): Boolean = url.contains("%3At%2F")

    private fun hasDigitBeforeSuffix(url: String, suffix: String): Boolean =
        url.endsWith(suffix) && url.length > suffix.length && url[url.length - suffix.length - 1].isDigit()

    /** isSquareVideo: a landscape record narrower than 14:9, by the record's size only. */
    fun isSquare(file: FileItem): Boolean {
        val width = file.width
        val height = file.height
        return width > height && width > 0 && height > 0 && width.toDouble() / height.toDouble() * 9.0 < ASPECT_RATIO_FIT
    }

    /** isPortraitVideo: by the player's video size, else the record's. */
    fun isPortrait(input: ZoomInput): Boolean = when {
        input.videoWidth == 0 || input.videoHeight == 0 -> input.file.width < input.file.height
        else -> input.videoWidth < input.videoHeight
    }

    /** rotatedVideoZoom */
    fun rotatedZoom(screen: ScreenSize): Float = when {
        screen.isFullWideScreen -> ROTATED_VIDEO_FULL_WIDE_ZOOM
        screen.isWideScreen -> ROTATED_VIDEO_WIDE_ZOOM
        else -> PORTRAIT_VIDEO_MEDIUM_ZOOM
    }

    /** isRotateGesture: a twist past 45° either way that isn't nearly a full turn. */
    fun isTwist(rotation: Float): Boolean = abs(rotation) > ON_ROTATE_ANGLE && abs(rotation) < 360.0 - ON_ROTATE_ANGLE

    /**
     * lockRotatedVideo: when the record's turned flag no longer matches the view's rotation, or [force], the view
     * turns −90° at [rotatedZoom] in Fit, or back to 0° in Fill at 1.0 (Fit at 1.8 for a portrait video); in
     * picture-in-picture a turned video shows upright. Null when K4 leaves the view alone, else the zoom K4 animates
     * to, which may be the one it has. Never saved.
     */
    fun lockRotated(zoom: VideoZoom, input: ZoomInput, force: Boolean = false): VideoZoom? {
        val rotated = input.file.rotated
        if (rotated == (zoom.rotation != 0.0f) && !force) return null
        var rotation = 0.0f
        var scale = VIDEO_EXACT_FIT
        var resizeMode = ResizeMode.ZOOM
        when {
            input.inPictureInPicture && rotated -> Unit
            rotated -> {
                rotation = -90.0f
                resizeMode = ResizeMode.FIT
                scale = rotatedZoom(input.screen)
            }
            isPortrait(input) -> {
                resizeMode = ResizeMode.FIT
                scale = PORTRAIT_VIDEO_MEDIUM_ZOOM
            }
        }
        return VideoZoom(
            resizeMode = resizeMode,
            scale = scale,
            translationX = 0.0f,
            rotation = rotation,
            fitExactly = resizeMode == ResizeMode.FIT && scale == VIDEO_EXACT_FIT,
        )
    }

    /**
     * An open (playItem, adoptItem, onPlaylistChange): lockRotated, then autoFit on the locked zoom. K4 queues both on
     * the view's one ViewPropertyAnimator before its next frame, so they make one 200 ms animation, to auto-fit's zoom
     * or, when auto-fit leaves the view alone, to the lock's; auto-fit's end action replaces the lock's. Both test the
     * view as it shows at the open: the lock its [shownRotation], and auto-fit's Fill its [shownResizeMode], the mode
     * before the lock, which during the last change's animation may still be the one before that change. Null when
     * neither touches the view.
     */
    fun open(
        zoom: VideoZoom,
        input: ZoomInput,
        forceLock: Boolean = false,
        shownRotation: Float = zoom.rotation,
        shownResizeMode: Int = zoom.resizeMode,
    ): ZoomChange? {
        val locked = lockRotated(zoom.copy(rotation = shownRotation), input, forceLock)
        return autoFit(locked ?: zoom, input, resizeModeBeforeLock = shownResizeMode)
            ?: locked?.let { ZoomChange(it, save = false) }
    }

    /**
     * XorPlayerView.matchSubtitlesToExtraZoom: in Fill the subtitles sit in a content frame taller than the view, so
     * their text size and their bottom padding's distance from the frame's middle are scaled by this ratio to keep
     * them on screen. Null, for the default size and padding, in Fit or when the frame is no taller than the view.
     */
    fun subtitleRatio(resizeMode: Int, frameHeight: Int, viewHeight: Int): Float? =
        if (resizeMode != ResizeMode.ZOOM || frameHeight <= viewHeight) null
        else LANDSCAPE_VIDEO_EXTRA_ZOOM * viewHeight / frameHeight

    /**
     * autoFitVideo, for a video that isn't turned: the record's remembered zoom first, then exact fit for a video
     * narrower than 14:9 or a name ending in a digit and "C.m4", the zoomed fit for a digit and "C.mkv(.m4)", a "t"
     * folder or a portrait video, else Fill, which K4 tests against the mode the view shows, lockRotated setting its
     * own at its end. Null when K4 leaves the view alone, else the zoom K4 animates to, which may be the one it has.
     */
    fun autoFit(zoom: VideoZoom, input: ZoomInput, resizeModeBeforeLock: Int = zoom.resizeMode): ZoomChange? {
        if (input.file.rotated) return null
        val file = input.file
        return when {
            file.resizeMode >= 0 && file.scaleFactor > 0.0f -> ZoomChange(
                zoom.copy(
                    resizeMode = file.resizeMode,
                    scale = file.scaleFactor,
                    translationX = 0.0f,
                    fitExactly = file.resizeMode == ResizeMode.FIT && file.scaleFactor == VIDEO_EXACT_FIT,
                ),
                save = false,
            )
            isSquare(file) -> setFitLevel(zoom, input, exactFit = true)
            shouldExactFit(file.url) -> setFitLevel(zoom, input, exactFit = true)
            shouldExtraZoomFit(file.url) -> setFitLevel(zoom, input, exactFit = false)
            shouldFit(file.url) -> setFitLevel(zoom, input, exactFit = false)
            isPortrait(input) -> setFitLevel(zoom, input, exactFit = false)
            else -> zoomPlayer(zoom.copy(resizeMode = resizeModeBeforeLock), input)
        }
    }

    /**
     * scalePlayer, at a pinch's end: below 0.5× Fill goes to the zoomed fit and either fit to exact fit (a turned
     * video to its own fit); past 1.8× exact fit goes to the zoomed fit and the zoomed fit to Fill (a turned video
     * back to its turned zoom). Its tests read the resize mode the view shows, [shownResizeMode], which during the
     * last change's animation may still be the one before it, as scalePlayer, fitPlayer and fitOrZoomPlayer read the
     * view's. Null when K4 leaves the view alone, else the zoom K4 animates to, which may be the one it has.
     */
    fun pinch(zoom: VideoZoom, input: ZoomInput, scaleFactor: Float, shownResizeMode: Int = zoom.resizeMode): ZoomChange? {
        val shown = zoom.copy(resizeMode = shownResizeMode)
        return when {
            scaleFactor < ON_SCALE_FACTOR_LOW && input.file.rotated -> setFitLevel(shown, input, exactFit = false)
            scaleFactor < ON_SCALE_FACTOR_LOW -> fitPlayer(shown, input, forceExactFit = shownResizeMode != ResizeMode.ZOOM)
            scaleFactor > ON_SCALE_FACTOR_HIGH && zoom.fitExactly -> fitPlayer(shown, input, forceExactFit = false)
            scaleFactor > ON_SCALE_FACTOR_HIGH && shownResizeMode != ResizeMode.ZOOM -> fitOrZoom(shown, input)
            else -> null
        }
    }

    private fun fitPlayer(zoom: VideoZoom, input: ZoomInput, forceExactFit: Boolean): ZoomChange =
        if (zoom.resizeMode != ResizeMode.FIT) {
            fitOrZoom(zoom.copy(fitExactly = forceExactFit), input)
        } else {
            setFitLevel(zoom, input, forceExactFit || !zoom.fitExactly)
        }

    private fun setFitLevel(zoom: VideoZoom, input: ZoomInput, exactFit: Boolean): ZoomChange {
        val rotated = input.file.rotated
        val scale = when {
            rotated -> rotatedFitScale(input, exactFit)
            exactFit -> VIDEO_EXACT_FIT
            isPortrait(input) -> PORTRAIT_VIDEO_MEDIUM_ZOOM
            else -> LANDSCAPE_VIDEO_EXTRA_ZOOM
        }
        val translationX = if (rotated) rotatedTranslationX(input.screen, exactFit, scale) else 0.0f
        return applyZoom(zoom.copy(fitExactly = exactFit), ResizeMode.FIT, scale, translationX)
    }

    private fun zoomPlayer(zoom: VideoZoom, input: ZoomInput): ZoomChange? =
        if (zoom.resizeMode != ResizeMode.ZOOM) fitOrZoom(zoom.copy(fitExactly = false), input) else null

    private fun fitOrZoom(zoom: VideoZoom, input: ZoomInput): ZoomChange {
        val rotated = input.file.rotated
        val resizeMode = when {
            rotated -> ResizeMode.FIT
            zoom.resizeMode == ResizeMode.ZOOM -> ResizeMode.FIT
            else -> ResizeMode.ZOOM
        }
        val scale = when {
            rotated -> rotatedZoom(input.screen)
            resizeMode == ResizeMode.FIT && zoom.fitExactly -> VIDEO_EXACT_FIT
            resizeMode == ResizeMode.FIT && isPortrait(input) -> PORTRAIT_VIDEO_MEDIUM_ZOOM
            resizeMode == ResizeMode.FIT -> LANDSCAPE_VIDEO_EXTRA_ZOOM
            else -> VIDEO_EXACT_FIT
        }
        return applyZoom(zoom, resizeMode, scale, 0.0f)
    }

    private fun applyZoom(zoom: VideoZoom, resizeMode: Int, scale: Float, translationX: Float): ZoomChange =
        ZoomChange(zoom.copy(resizeMode = resizeMode, scale = scale, translationX = translationX), save = true)

    /**
     * calculateScale. K4's `when (exactFit)` compares each branch with exactFit, so a size that is known gives 1.0
     * for the zoomed fit and 9/16 for exact fit, an unknown size the other way round, and its 3/4 is never reached.
     */
    private fun rotatedFitScale(input: ZoomInput, exactFit: Boolean): Float {
        val width = if (input.videoWidth == 0) input.file.width else input.videoWidth
        val height = if (input.videoHeight == 0) input.file.height else input.videoHeight
        val sizeUnknown = width == 0 || height == 0
        return if (exactFit == sizeUnknown) 1.0f else 9.0f / 16.0f
    }

    /** calculateTranslationX: a turned video's shift, from the screen's height scaled against its width. */
    private fun rotatedTranslationX(screen: ScreenSize, exactFit: Boolean, scale: Float): Float {
        val rotatedHeight = screen.width.toFloat() - (if (exactFit) screen.cutoutWidth.toFloat() else 0.0f)
        val scaledVideoHeight = screen.height.toFloat() * scale
        return (scaledVideoHeight - rotatedHeight) / 2.0f
    }
}
