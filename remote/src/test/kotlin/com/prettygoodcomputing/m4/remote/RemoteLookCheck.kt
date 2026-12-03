package com.prettygoodcomputing.m4.remote

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Calendar

/**
 * Renders the playing screen as the A50 shows K4 Remote: 2340 x 1080 px at 3.0 density and font scale 1.1, with the
 * camera cutout keeping the window 83 px off the left edge. Only with -PlookCheck=<png path>.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
class RemoteLookCheck {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun playingScreen() {
        val out = System.getProperty("m4.lookCheck").orEmpty()
        assumeTrue(out.isNotEmpty())
        val tenTwelve = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 3, 10, 12, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val rig = RemoteRig(wallClock = tenTwelve, battery = 94)
        rig.connect(RemoteRig.KEEP_RUNNING)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, FONT_SCALE)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .padding(start = with(density) { CUTOUT_PX.toDp() })
                ) {
                    RemoteTheme {
                        RemoteScreen(rig.model)
                    }
                }
            }
        }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(out).apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("look check: ${bitmap.width} x ${bitmap.height} -> $out")
    }

    companion object {
        const val FONT_SCALE = 1.1f
        const val CUTOUT_PX = 83
    }
}
