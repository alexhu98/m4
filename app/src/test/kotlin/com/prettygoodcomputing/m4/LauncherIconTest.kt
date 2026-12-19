package com.prettygoodcomputing.m4

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.VectorDrawable
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** M4 wears K4's launcher icon, a dark radial circle with no background layer, and K4's car small icon. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconTest {

    private val app get() = RuntimeEnvironment.getApplication()

    private fun pixels(drawable: Drawable): Bitmap =
        Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, 128, 128)
            drawable.draw(Canvas(it))
        }

    private fun assertNear(expected: Int, actual: Int) {
        val close = listOf(Color::alpha, Color::red, Color::green, Color::blue).all { abs(it(expected) - it(actual)) <= 4 }
        assertTrue("expected about #%08X, was #%08X".format(expected, actual), close)
    }

    @Test
    @Covers(405)
    fun theIconIsK4sDarkCircle() {
        assertEquals(R.drawable.ic_launcher, app.applicationInfo.icon)
        val icon = app.getDrawable(R.drawable.ic_launcher) as AdaptiveIconDrawable
        assertNull(icon.background)
        val circle = pixels(icon.foreground as VectorDrawable)
        assertNear(0xFF5D565C.toInt(), circle.getPixel(40, 40))
        assertNear(0xFF040508.toInt(), circle.getPixel(64, 124))
        assertEquals(Color.TRANSPARENT, circle.getPixel(1, 1))
    }

    @Test
    @Covers(405)
    fun theCarSmallIconIsK4sCircle() {
        val metaData = app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA).metaData
        assertEquals(R.drawable.ic_launcher_foreground, metaData.getInt("com.google.android.gms.car.notification.SmallIcon"))
    }
}
