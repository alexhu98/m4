package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.TextureView
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.player.PanelBox
import com.prettygoodcomputing.m4.core.player.PanelFrame
import com.prettygoodcomputing.m4.core.player.PanelGrid
import com.prettygoodcomputing.m4.core.player.PanelSampler
import com.prettygoodcomputing.m4.core.player.SeekBarTrack

/**
 * XorPlayerView.TEXT_SHADER: mask.r is a glyph's or a shape's coverage and mask.g its outline's; runs are the boxes of
 * each text panel and shape, outline included, and shades their Per-run pick, 1 for white text, 0 for black, or -1
 * until the first sample, when PanelGrid's rule picks from the video under the box.
 */
object TextShader {
    // XorPlayerView.MAX_SHADER_RUNS
    const val MAX_RUNS = 12

    val SOURCE = """
        uniform shader content;
        uniform shader mask;
        uniform int runCount;
        uniform float4 runs[$MAX_RUNS];
        uniform float shades[$MAX_RUNS];

        half luma(half3 c) { return dot(c, half3(0.299, 0.587, 0.114)); }

        half runDark(float2 xy) {
            for (int i = 0; i < $MAX_RUNS; i++) {
                float4 r = runs[i];
                if (i < runCount && xy.x >= r.x && xy.x <= r.z && xy.y >= r.y && xy.y <= r.w) {
                    if (shades[i] >= 0.0) return half(shades[i]);
                    half sum = 0.0;
                    for (int sx = 0; sx < ${PanelGrid.COLUMNS}; sx++) {
                        for (int sy = 0; sy < ${PanelGrid.ROWS}; sy++) {
                            float2 p = float2(mix(r.x, r.z, (float(sx) + 0.5) / float(${PanelGrid.COLUMNS})), mix(r.y, r.w, (float(sy) + 0.5) / float(${PanelGrid.ROWS})));
                            sum += luma(content.eval(p).rgb);
                        }
                    }
                    return step(sum / float(${PanelGrid.COLUMNS * PanelGrid.ROWS}), ${PanelGrid.MIDDLE});
                }
            }
            return 1.0;
        }

        half4 main(float2 xy) {
            half4 c = content.eval(xy);
            half4 m = mask.eval(xy);
            if (m.r + m.g <= 0.0) return c;
            half dark = runDark(xy);
            half3 fill = half3(dark);
            half3 outline = half3(1.0 - dark);
            half3 rgb = mix(c.rgb, outline, m.g);
            rgb = mix(rgb, fill, m.r);
            return half4(rgb, c.a);
        }
    """

    // the source the player builds its shader from, which a test swaps for one the GPU rejects
    @VisibleForTesting
    internal var playerSource = SOURCE

    // XorPlayerView.INFO_TYPEFACE
    internal val TYPEFACE: Typeface by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, INFO_TEXT_WEIGHT, false)
        } else {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }

    private const val INFO_TEXT_WEIGHT = 600
}

/**
 * XorPlayerView.applyTextShader's mask, drawn as drawPanels lays the overlay out: each text run's outline (green) kept
 * off its glyphs, then its glyphs (red), then the seek bar and the volume bar, outline first; and the boxes the shader
 * picks a colour for, each text panel's runs joined under "panel <right> <top>", then "seek" and "volume", outlines
 * included, at most TextShader.MAX_RUNS. The text's outline is 2 px at any density, as K4's `2f * density` reads
 * TextPaint's own density, 1; the bars' is 1 dp.
 */
internal class OverlayMask(private val screenDensity: Float) {
    private val glyphPaint = infoPaint(Color.RED)
    private val outlinePaint = infoPaint(Color.GREEN).apply {
        style = Paint.Style.STROKE
        strokeWidth = TEXT_OUTLINE_PX
        strokeJoin = Paint.Join.ROUND
    }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
    private val shapeOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 1f * screenDensity
        strokeJoin = Paint.Join.ROUND
    }
    private val fontMetrics = Paint.FontMetrics()
    private val glyphPath = Path()

    fun draw(bitmap: Bitmap, content: OverlayContent, cutoutPadding: Int): List<Pair<String, RectF>> {
        bitmap.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bitmap)
        val width = bitmap.width
        val height = bitmap.height
        val panels = LinkedHashMap<String, RectF>()
        val shapes = ArrayList<Pair<String, RectF>>()
        val fm = fontMetrics.also { glyphPaint.getFontMetrics(it) }
        val hMargin = 4f * screenDensity + cutoutPadding
        val vMargin = 2f * screenDensity
        val leftX = hMargin
        val rightX = width - hMargin
        val topFirstY = vMargin - fm.ascent
        val bottomY = height - vMargin - fm.descent
        val lineStep = fm.descent - fm.ascent

        fun text(text: String, x: Float, y: Float, isRight: Boolean) {
            val textWidth = glyphPaint.measureText(text)
            val left = if (isRight) x - textWidth else x
            canvas.save()
            canvas.translate(left, y)
            glyphPath.reset()
            outlinePaint.getTextPath(text, 0, text.length, 0f, 0f, glyphPath)
            canvas.clipOutPath(glyphPath)
            canvas.drawText(text, 0f, 0f, outlinePaint)
            canvas.restore()
            canvas.drawText(text, left, y, glyphPaint)
            val outline = outlinePaint.strokeWidth / 2f
            val box = RectF(left - outline, y + fm.ascent - outline, left + textWidth + outline, y + fm.descent + outline)
            panels.getOrPut("panel $isRight ${y < height / 2f}") { RectF(box) }.union(box)
        }

        fun shape(key: String, bounds: RectF, draw: (Paint) -> Unit) {
            val outline = shapeOutlinePaint.strokeWidth / 2f
            shapes.add(key to RectF(bounds).apply { inset(-outline, -outline) })
            draw(shapeOutlinePaint)
            draw(shapePaint)
        }

        if (content.shown) {
            content.infoLines.forEachIndexed { index, line -> text(line, leftX, topFirstY + index * lineStep, isRight = false) }
            if (content.fileName.isNotEmpty()) {
                val clockWidth = if (content.clock.isNotEmpty()) glyphPaint.measureText(content.clock) else 0f
                val available = rightX - clockWidth - leftX - 8f * screenDensity
                val shown = TextUtils.ellipsize(content.fileName, glyphPaint, available, TextUtils.TruncateAt.END).toString()
                if (shown.isNotEmpty()) text(shown, leftX, bottomY, isRight = false)
            }
            if (content.clock.isNotEmpty()) text(content.clock, rightX, bottomY, isRight = true)
            content.timeLines.forEachIndexed { index, line -> text(line, rightX, topFirstY + index * lineStep, isRight = true) }
            if (content.seekBarDrawn) seekBar(canvas, content, width, height, cutoutPadding, ::shape)
        }
        if (content.volumeBarDrawn) volumeBar(canvas, content, width, lineStep, ::shape)
        return (panels.toList() + shapes).take(TextShader.MAX_RUNS)
    }

    private fun seekBar(
        canvas: Canvas,
        content: OverlayContent,
        width: Int,
        height: Int,
        cutoutPadding: Int,
        shape: (String, RectF, (Paint) -> Unit) -> Unit,
    ) {
        val track = SeekBarTrack(width.toFloat(), height.toFloat(), screenDensity, cutoutPadding.toFloat())
        val thickness = SeekBarTrack.TRACK_THICKNESS_DP * screenDensity
        val thumbRadius = SeekBarTrack.THUMB_RADIUS_DP * screenDensity
        val thumbGap = SeekBarTrack.THUMB_GAP_DP * screenDensity
        val thumbX = track.thumbX(content.seekBarProgress, content.seekBarMax)
        val leftEnd = (thumbX - thumbGap).coerceAtLeast(track.left)
        val rightStart = (thumbX + thumbGap).coerceAtMost(track.right)
        val centerY = track.centerY
        shape("seek", RectF(track.left, centerY - thumbRadius, track.right, centerY + thumbRadius)) { paint ->
            if (leftEnd > track.left) canvas.drawRect(track.left, centerY - thickness / 2f, leftEnd, centerY + thickness / 2f, paint)
            if (rightStart < track.right) canvas.drawRect(rightStart, centerY - thickness / 2f, track.right, centerY + thickness / 2f, paint)
            canvas.drawCircle(thumbX, centerY, thumbRadius, paint)
        }
    }

    private fun volumeBar(canvas: Canvas, content: OverlayContent, width: Int, lineStep: Float, shape: (String, RectF, (Paint) -> Unit) -> Unit) {
        val barWidth = VolumeBarShape.BAR_WIDTH_DP * screenDensity
        val centerY = lineStep / 2f
        val trackThickness = VolumeBarShape.TRACK_THICKNESS_DP * screenDensity
        val filledThickness = VolumeBarShape.FILLED_THICKNESS_DP * screenDensity
        val trackLeft = (width - barWidth) / 2f
        val trackRight = trackLeft + barWidth
        val fillRight = trackLeft + barWidth * (content.volumeBarProgress.toFloat() / content.volumeBarMax)
        shape("volume", RectF(trackLeft, centerY - filledThickness / 2f, trackRight, centerY + filledThickness / 2f)) { paint ->
            if (fillRight < trackRight) {
                val r = trackThickness / 2f
                canvas.drawRoundRect(fillRight, centerY - r, trackRight, centerY + r, r, r, paint)
            }
            if (fillRight > trackLeft) {
                val r = filledThickness / 2f
                canvas.drawRoundRect(trackLeft, centerY - r, fillRight, centerY + r, r, r, paint)
            }
        }
    }

    private fun infoPaint(paintColor: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paintColor
        textAlign = Paint.Align.LEFT
        textSize = 14f * screenDensity
        typeface = TextShader.TYPEFACE
    }
}

/** What a shader frame's mask is drawn from: the overlay, the size of the layer it blends with, and the cutout. */
internal data class MaskFrame(val content: OverlayContent, val width: Int, val height: Int, val cutoutPadding: Int)

/**
 * XorPlayerView's Per-run pick from Android 13 on: while the overlay shows something over a video, the overlay is drawn
 * into a mask rather than on screen, and a RuntimeShader on the layer that holds the video ([textShader]) fills each
 * glyph white or black and outlines it in the other, by the video under the glyph's panel. Each panel's colour comes
 * from PanelSampler, which measures a sixth-size copy of the video's TextureView; until a panel's first sample the
 * shader picks by PanelGrid. A shader the GPU rejects falls back to White outline, drawn by the overlay itself, until
 * the video's window shows again, when Per-run pick is tried again and every panel's colour forgotten.
 */
@Stable
class TextShaderState internal constructor(private val source: () -> String) {
    constructor() : this({ TextShader.playerSource })

    // XorPlayerView.infoTextStyle: Per-run pick, or White outline after the shader was rejected
    var perRun by mutableStateOf(true)
        private set

    internal var effect by mutableStateOf<androidx.compose.ui.graphics.RenderEffect?>(null)
        private set

    private val sampler = PanelSampler(ClockTimers(), SystemClock::elapsedRealtime, ::takeFrame, ::push)
    private var mask: OverlayMask? = null
    private var maskFrame: MaskFrame? = null
    private var maskBitmap: Bitmap? = null
    private var shader: RuntimeShader? = null
    private var boxes = emptyList<Pair<String, RectF>>()
    private var windowVisible = true
    private var copy: Bitmap? = null
    private var copyPixels = IntArray(0)
    private val layerToSurface = Matrix()
    internal var layer: LayoutCoordinates? = null
    internal var surface: LayoutCoordinates? = null
    internal var textureView: TextureView? = null

    /** usesTextShader: Android 13 or later, a video, and Per-run pick. */
    fun usesShader(hasVideo: Boolean): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && hasVideo && perRun

    /** XorPlayerView.updateTextShader after each draw: frame is null when nothing is blended this time. */
    internal fun update(frame: MaskFrame?, density: Float) {
        if (frame == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            clearShader()
            return
        }
        if (frame.width <= 0 || frame.height <= 0) return
        sampler.start()
        if (frame == maskFrame && effect != null) return
        maskFrame = frame
        apply(frame, density)
    }

    // onWindowVisibilityChanged: a visible window sets the style to Per-run pick again, which forgets the shades
    internal fun onWindowVisibility(visible: Boolean) {
        windowVisible = visible
        if (visible) {
            perRun = true
            maskFrame = null
            sampler.clear()
        } else {
            sampler.stop()
        }
    }

    // onDetachedFromWindow
    internal fun onDetached() {
        clearShader()
        sampler.clear()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun apply(frame: MaskFrame, density: Float) {
        val bitmap = maskBitmap?.takeIf { it.width == frame.width && it.height == frame.height }
            ?: Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).also { maskBitmap = it }
        val drawer = mask ?: OverlayMask(density).also { mask = it }
        boxes = drawer.draw(bitmap, frame.content, frame.cutoutPadding)
        val runs = FloatArray(TextShader.MAX_RUNS * 4)
        boxes.forEachIndexed { index, (_, box) ->
            runs[index * 4] = box.left
            runs[index * 4 + 1] = box.top
            runs[index * 4 + 2] = box.right
            runs[index * 4 + 3] = box.bottom
        }
        val runtimeShader = shader ?: try {
            RuntimeShader(source()).also { shader = it }
        } catch (ex: IllegalArgumentException) {
            M4Application.log.w(TAG, "applyTextShader() shader rejected, back to White outline", ex)
            clearShader()
            perRun = false
            sampler.clear()
            return
        }
        runtimeShader.setInputShader("mask", BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        runtimeShader.setIntUniform("runCount", boxes.size)
        runtimeShader.setFloatUniform("runs", runs)
        push()
    }

    // pushTextShader: each box's shade, then the effect made again with them
    private fun push() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val runtimeShader = shader ?: return
        if (maskFrame == null) return
        val shades = FloatArray(TextShader.MAX_RUNS) { -1f }
        boxes.forEachIndexed { index, (key, _) ->
            sampler.whiteText(key)?.let { shades[index] = if (it) 1f else 0f }
        }
        runtimeShader.setFloatUniform("shades", shades)
        effect = RenderEffect.createRuntimeShaderEffect(runtimeShader, "content").asComposeRenderEffect()
    }

    // clearTextShader
    private fun clearShader() {
        sampler.stop()
        effect = null
        maskFrame = null
    }

    // measurePanels: the TextureView copied at a sixth of its size, each box mapped from the layer into the copy
    private fun takeFrame(): PanelFrame? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || effect == null || !windowVisible) return null
        val view = textureView ?: return null
        if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
        val from = layer?.takeIf { it.isAttached } ?: return null
        val to = surface?.takeIf { it.isAttached } ?: return null
        val w = PanelSampler.copySide(view.width)
        val h = PanelSampler.copySide(view.height)
        val bitmap = copy?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { copy = it }
        view.getBitmap(bitmap)
        if (copyPixels.size != w * h) copyPixels = IntArray(w * h)
        bitmap.getPixels(copyPixels, 0, w, 0, 0, w, h)
        layerToSurface.reset()
        to.transformFrom(from, layerToSurface)
        val scaleX = w.toFloat() / view.width
        val scaleY = h.toFloat() / view.height
        val panels = boxes.map { (key, box) ->
            val mapped = layerToSurface.map(Rect(box.left, box.top, box.right, box.bottom))
            PanelBox(key, mapped.left * scaleX, mapped.top * scaleY, mapped.right * scaleX, mapped.bottom * scaleY)
        }
        return PanelFrame(w, h, copyPixels, panels)
    }

    private companion object {
        const val TAG = "XorPlayerView"
    }
}

/** The layer the text shader blends the overlay into, the video's, in the overlay's own space. */
internal fun Modifier.textShader(state: TextShaderState): Modifier =
    onGloballyPositioned { state.layer = it }.graphicsLayer { renderEffect = state.effect }
