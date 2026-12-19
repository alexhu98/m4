package com.prettygoodcomputing.m4.remote

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.VectorDrawable
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** M4 Remote wears K4 Remote's launcher icon: K4's dark radial circle behind the grey Wi-Fi glyph. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteLauncherIconTest {

    private val app get() = RuntimeEnvironment.getApplication()

    private fun assertNear(expected: Int, actual: Int) {
        val close = listOf(Color::alpha, Color::red, Color::green, Color::blue).all { abs(it(expected) - it(actual)) <= 4 }
        assertTrue("expected about #%08X, was #%08X".format(expected, actual), close)
    }

    @Test
    @Covers(405)
    fun theIconIsK4RemotesWavesOverTheDarkCircle() {
        assertEquals(R.mipmap.ic_launcher, app.applicationInfo.icon)
        val icon = app.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val circle = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        (icon.background as VectorDrawable).apply { setBounds(0, 0, 128, 128) }.draw(Canvas(circle))
        assertNear(0xFF5D565C.toInt(), circle.getPixel(40, 40))
        assertNear(0xFF040508.toInt(), circle.getPixel(64, 124))
        val waves = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        (icon.foreground as VectorDrawable).apply { setBounds(0, 0, 108, 108) }.draw(Canvas(waves))
        assertNear(0xFFCCCCCC.toInt(), waves.getPixel(54, 59))
    }
}
