package com.prettygoodcomputing.m4.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import com.prettygoodcomputing.m4.core.player.PlayerInsets
import com.prettygoodcomputing.m4.core.player.ScreenSize
import kotlin.math.max

/**
 * The screen as K4's PlayerFragment reads it: App.getDisplayMetrics with the cutout's width
 * (MainActivity.getDisplayCutoutWidth, the larger of its left and right safe insets), whether the activity is in a
 * multi-window mode and the display's rotation (App.getScreenOrientation).
 */
@Immutable
data class PlayerDisplay(
    val screen: ScreenSize,
    val inMultiWindowMode: Boolean = false,
    val rotation: Int = Surface.ROTATION_0,
)

/**
 * The display as it is now, read again whenever the configuration, the insets or the rotation change. K4 targets
 * API 33, where the display metrics leave out the navigation bars and the display cutout; from API 35 they don't for
 * M4, so they are taken off here, whether or not the bars show, as K4's are.
 */
@Composable
internal fun currentPlayerDisplay(): PlayerDisplay {
    val context = LocalContext.current
    val density = LocalDensity.current
    LocalConfiguration.current
    val cutout = WindowInsets.displayCutout
    val cutoutWidth = max(cutout.getLeft(density, LayoutDirection.Ltr), cutout.getRight(density, LayoutDirection.Ltr))
    val decor = WindowInsets.navigationBarsIgnoringVisibility.union(cutout)
    val metrics = context.applicationContext.resources.displayMetrics
    var width = metrics.widthPixels
    var height = metrics.heightPixels
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        width -= decor.getLeft(density, LayoutDirection.Ltr) + decor.getRight(density, LayoutDirection.Ltr)
        height -= decor.getTop(density) + decor.getBottom(density)
    }
    return PlayerDisplay(
        ScreenSize(width, height, cutoutWidth),
        LocalActivity.current?.isInMultiWindowMode == true,
        displayRotation(context),
    )
}

@Composable
private fun displayRotation(context: Context): Int {
    val displays = remember(context) { context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager }
    var rotation by remember(displays) { mutableIntStateOf(displays.rotation()) }
    DisposableEffect(displays) {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit

            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) rotation = displays.rotation()
            }
        }
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        rotation = displays.rotation()
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    return rotation
}

private fun DisplayManager.rotation(): Int = getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

/**
 * adjustForWideScreen, run again whenever the display changes; split screen keeps the cutout padding it had, from one
 * player show to the next as K4's player view keeps it.
 */
class WideScreenAdjustment {
    var display: PlayerDisplay? = null
        private set

    var insets = PlayerInsets()
        private set

    fun adjust(display: PlayerDisplay): PlayerInsets {
        if (display != this.display) {
            this.display = display
            insets = PlayerInsets.of(display.screen, display.inMultiWindowMode, display.rotation, insets.cutoutPadding)
        }
        return insets
    }
}
