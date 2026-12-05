package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.VideoSize
import com.prettygoodcomputing.m4.core.player.ScreenSize
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the player with its overlay as the S26 shows K4's (docs/reference/k4-s26-player.jpg): 2340 x 1080 px at 3.0
 * density, at 38:15 of 42:46 of a 1920 x 960 video of 984M, at 85% and 3:42, over black, with the S26's 111 px cutout,
 * which K4's display metrics leave out. Only with -PlookCheck=<png path>.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
class PlayerLookCheck {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun playerWithTheOverlay() {
        val out = System.getProperty("m4.lookCheck").orEmpty()
        assumeTrue(out.isNotEmpty())
        val controls = FakePlayerControls().apply {
            url = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2FSample%20Show%20102.mkv.streaming"
            savedPosition = 2_295_000
            savedDuration = 2_566_000
            savedFileSize = 984L * 1024 * 1024
            videoSize = VideoSize(1920, 960)
        }
        val state = PlayerScreenState({ "85% 3:42" }).apply { showOverlay() }
        val display = PlayerDisplay(ScreenSize(2229, 1080, 111))
        compose.setContent { PlayerScreen(controls, onFinish = {}, state = state, display = display) }
        val bitmap = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        File(out).apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("look check: ${bitmap.width} x ${bitmap.height} -> $out")
    }
}
