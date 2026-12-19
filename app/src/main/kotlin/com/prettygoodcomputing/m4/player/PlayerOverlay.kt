package com.prettygoodcomputing.m4.player

import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prettygoodcomputing.m4.core.player.SeekBarTrack

/**
 * What the overlay draws (XorPlayerView's info bar, time panel, file name, clock and seek bar), read from the saved
 * record, and the volume bar, which shows and hides on its own. With no picture (audioOnly) all of it is drawn grey.
 */
@Immutable
data class OverlayContent(
    val shown: Boolean,
    val timeLines: List<String>,
    val fileName: String,
    val seekBarShown: Boolean,
    val seekBarMax: Int,
    val seekBarProgress: Int,
    val volumeBarShown: Boolean = false,
    val volumeBarMax: Int = 0,
    val volumeBarProgress: Int = 0,
    val infoLines: List<String> = emptyList(),
    val clock: String = "",
    val audioOnly: Boolean = false,
) {
    val seekBarDrawn: Boolean get() = seekBarShown && seekBarMax > 0

    val volumeBarDrawn: Boolean get() = volumeBarShown && volumeBarMax > 0

    // XorPlayerView.hasBlendedPanels: some text or bar shows
    val blends: Boolean
        get() = shown && (infoLines.isNotEmpty() || fileName.isNotEmpty() || clock.isNotEmpty() || timeLines.isNotEmpty() || seekBarDrawn) ||
            volumeBarDrawn

    val colors: OverlayColors get() = if (audioOnly) OverlayColors.AUDIO else OverlayColors.VIDEO

    companion object {
        val NONE = OverlayContent(false, emptyList(), "", false, 0, 0)
    }
}

/**
 * The overlay's fill and outline when the overlay draws itself: over a video K4's White outline, white with a black
 * outline, which is Per-run pick's fallback before Android 13 and after a rejected shader (TextShaderState); with no
 * picture (XorPlayerView.hasVideo false) its audio paints, grey #BFBFBF with an outline of black at alpha 200.
 */
@Immutable
data class OverlayColors(val fill: Color, val outline: Color) {
    companion object {
        val VIDEO = OverlayColors(Color.White, Color.Black)
        val AUDIO = OverlayColors(Color(191, 191, 191), Color(0, 0, 0, 200))
    }
}

/**
 * XorPlayerView.drawPanels: 14 dp text of weight 600, filled with a 2 px stroke of the outline colour half outside it
 * at any screen density (K4's `2f * density` reads TextPaint's own density, 1), 4 dp and the cutout padding in px in
 * from the sides and 2 dp from the top and bottom; the info bar top left, the time panel top right, the clock bottom
 * right and the file name bottom left, cut with "…" 8 dp short of the clock; the seek bar filled with a 1 dp outline.
 * It takes no touches. In a text shader frame it is laid out but not drawn, as XorPlayerView draws nothing there and
 * the shader draws the overlay from its mask.
 */
@Composable
internal fun PlayerOverlay(content: OverlayContent, cutoutPadding: Int = 0, modifier: Modifier = Modifier, drawn: Boolean = true) {
    if (!content.shown) return
    val colors = content.colors
    val fill = rememberInfoTextStyle(Fill, colors.fill)
    val outline = rememberInfoTextStyle(Stroke(width = TEXT_OUTLINE_PX, join = StrokeJoin.Round), colors.outline)
    val sideMargin = H_MARGIN + with(LocalDensity.current) { cutoutPadding.toDp() }
    Box(modifier.fillMaxSize().drawWithContent { if (drawn) drawContent() }) {
        if (content.infoLines.isNotEmpty()) {
            OutlinedText(
                content.infoLines.joinToString("\n"),
                fill,
                outline,
                Modifier.align(Alignment.TopStart).padding(top = V_MARGIN, start = sideMargin).testTag(INFO_BAR_TAG),
                TextAlign.Start,
            )
        }
        if (content.timeLines.isNotEmpty()) {
            OutlinedText(
                content.timeLines.joinToString("\n"),
                fill,
                outline,
                Modifier.align(Alignment.TopEnd).padding(top = V_MARGIN, end = sideMargin).testTag(TIME_PANEL_TAG),
                TextAlign.End,
            )
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = sideMargin, end = sideMargin, bottom = V_MARGIN),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f)) {
                if (content.fileName.isNotEmpty()) {
                    OutlinedText(content.fileName, fill, outline, Modifier.testTag(FILE_NAME_TAG), TextAlign.Start, singleLine = true)
                }
            }
            Spacer(Modifier.width(FILE_NAME_GAP))
            if (content.clock.isNotEmpty()) {
                OutlinedText(content.clock, fill, outline, Modifier.testTag(CLOCK_TAG), TextAlign.End, singleLine = true)
            }
        }
        if (content.seekBarDrawn) {
            Canvas(Modifier.fillMaxSize().testTag(SEEK_BAR_TAG)) {
                drawSeekBar(content.seekBarProgress, content.seekBarMax, colors, cutoutPadding)
            }
        }
    }
}

@Composable
private fun OutlinedText(text: String, fill: TextStyle, outline: TextStyle, modifier: Modifier, align: TextAlign, singleLine: Boolean = false) {
    val overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip
    val maxLines = if (singleLine) 1 else Int.MAX_VALUE
    Box(modifier.semantics(mergeDescendants = true) {}) {
        BasicText(text, Modifier.clearAndSetSemantics {}, outline.copy(textAlign = align), overflow = overflow, softWrap = !singleLine, maxLines = maxLines)
        BasicText(text, style = fill.copy(textAlign = align), overflow = overflow, softWrap = !singleLine, maxLines = maxLines)
    }
}

// XorPlayerView.INFO_TYPEFACE: weight 600, or sans-serif-medium before Android 9; sized in dp, so font scale doesn't apply
@Composable
private fun rememberInfoTextStyle(drawStyle: DrawStyle, color: Color): TextStyle {
    val density = LocalDensity.current
    return remember(density, drawStyle, color) {
        TextStyle(
            color = color,
            fontSize = with(density) { TEXT_SIZE.toSp() },
            fontFamily = infoFontFamily(),
            fontWeight = infoFontWeight(),
            drawStyle = drawStyle,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }
}

internal fun infoFontFamily(): FontFamily =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) FontFamily.Default else FontFamily(Typeface.create("sans-serif-medium", Typeface.NORMAL))

internal fun infoFontWeight(): FontWeight? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) FontWeight(INFO_TEXT_WEIGHT) else null

// the track's two halves leave a gap round the thumb; every shape's outline goes first, so it never darkens a fill
private fun DrawScope.drawSeekBar(progress: Int, max: Int, colors: OverlayColors, cutoutPadding: Int) {
    val track = SeekBarTrack(size.width, size.height, density, cutoutPadding.toFloat())
    val thickness = SeekBarTrack.TRACK_THICKNESS_DP * density
    val thumbRadius = SeekBarTrack.THUMB_RADIUS_DP * density
    val thumbGap = SeekBarTrack.THUMB_GAP_DP * density
    val thumbX = track.thumbX(progress, max)
    val leftEnd = (thumbX - thumbGap).coerceAtLeast(track.left)
    val rightStart = (thumbX + thumbGap).coerceAtMost(track.right)
    val top = track.centerY - thickness / 2f
    val outline = Stroke(width = 1f * density, join = StrokeJoin.Round)
    for ((color, style) in listOf(colors.outline to outline, colors.fill to Fill)) {
        if (leftEnd > track.left) {
            drawRect(color, Offset(track.left, top), Size(leftEnd - track.left, thickness), style = style)
        }
        if (rightStart < track.right) {
            drawRect(color, Offset(rightStart, top), Size(track.right - rightStart, thickness), style = style)
        }
        drawCircle(color, thumbRadius, Offset(thumbX, track.centerY), style = style)
    }
}

/**
 * XorPlayerView.onTouchEvent: a touch within 25 dp of the seek bar's line and on its track drags it, seeking to the
 * touch at every move and on lifting, while the bar shows. Above the bottom 50 dp the gesture panel takes the touch.
 */
internal fun Modifier.seekBarDrag(
    enabled: () -> Boolean,
    max: () -> Int,
    cutoutPadding: () -> Int,
    onSeek: (progress: Int) -> Unit,
): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val track = SeekBarTrack(size.width.toFloat(), size.height.toFloat(), density, cutoutPadding().toFloat())
            if (!enabled() || !track.hits(down.position.x, down.position.y)) return@awaitEachGesture
            down.consume()
            onSeek(track.progressAt(down.position.x, max()))
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                if (enabled()) onSeek(track.progressAt(change.position.x, max()))
                if (!change.pressed) break
            }
        }
    }

const val TIME_PANEL_TAG = "timePanel"
const val FILE_NAME_TAG = "fileName"
const val SEEK_BAR_TAG = "seekBar"
const val INFO_BAR_TAG = "infoBar"
const val CLOCK_TAG = "clock"

private val TEXT_SIZE = 14.dp
private val H_MARGIN = 4.dp
private val V_MARGIN = 2.dp
private val FILE_NAME_GAP = 8.dp
private const val INFO_TEXT_WEIGHT = 600
internal const val TEXT_OUTLINE_PX = 2f
