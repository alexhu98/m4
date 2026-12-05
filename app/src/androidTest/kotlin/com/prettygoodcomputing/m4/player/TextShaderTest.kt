package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * K4's TextShaderTest, on M4's TextShader.SOURCE (P3-D10), with the shades set to -1, not yet sampled, as the player
 * sets them before a panel's first sample; K4's leaves them at 0, black text, which fails its own white case (P3-D85).
 */
@RunWith(AndroidJUnit4::class)
class TextShaderTest {

    private val width = 64
    private val height = 32

    @Test
    fun shaderCompiles() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        RuntimeShader(TextShader.SOURCE).apply {
            setIntUniform("runCount", 1)
            setFloatUniform("runs", FloatArray(TextShader.MAX_RUNS * 4))
        }
    }

    @Test
    fun perRunPicksFromTheAverageAndOutlinesInTheOpposite() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        assertEquals(0xFF, Color.red(render(Color.rgb(0x30, 0x30, 0x30), glyph = true)))
        assertEquals(0x00, Color.red(render(Color.rgb(0x30, 0x30, 0x30), glyph = false)))
        assertEquals(0x00, Color.red(render(Color.rgb(0xCC, 0xCC, 0xCC), glyph = true)))
        assertEquals(0xFF, Color.red(render(Color.rgb(0xCC, 0xCC, 0xCC), glyph = false)))
    }

    @Test
    fun videoOutsideTheMaskIsUntouched() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        val bitmap = renderBitmap(Color.rgb(0x60, 0x60, 0x60), glyph = true)
        assertEquals(0x60, Color.red(bitmap.getPixel(width - 1, height - 1)), 1)
    }

    private fun assertEquals(message: String, expected: Int, actual: Int, tolerance: Int) =
        assertTrue("$message: expected $expected, was $actual", abs(expected - actual) <= tolerance)

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) = assertEquals("", expected, actual, tolerance)

    // the centre pixel, with the mask covering the left half as a glyph (red) or an outline (green)
    private fun render(background: Int, glyph: Boolean): Int =
        renderBitmap(background, glyph).getPixel(width / 4, height / 2)

    // the shader as a paint, with the video as its content input, rendered by the GPU
    private fun renderBitmap(background: Int, glyph: Boolean): Bitmap {
        val video = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(background) }
        val mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = if (glyph) Color.RED else Color.GREEN })
        val shader = RuntimeShader(TextShader.SOURCE).apply {
            setInputShader("content", BitmapShader(video, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            setInputShader("mask", BitmapShader(mask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            setIntUniform("runCount", 1)
            setFloatUniform("runs", FloatArray(TextShader.MAX_RUNS * 4).also {
                it[2] = width.toFloat(); it[3] = height.toFloat()
            })
            setFloatUniform("shades", FloatArray(TextShader.MAX_RUNS) { -1f })
        }
        val picture = Picture()
        picture.beginRecording(width, height).drawPaint(Paint().apply { this.shader = shader })
        picture.endRecording()
        return Bitmap.createBitmap(picture, width, height, Bitmap.Config.HARDWARE).copy(Bitmap.Config.ARGB_8888, false)
    }
}
