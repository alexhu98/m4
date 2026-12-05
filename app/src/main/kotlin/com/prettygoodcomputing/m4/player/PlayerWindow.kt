package com.prettygoodcomputing.m4.player

import android.content.pm.ActivityInfo
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.prettygoodcomputing.m4.core.player.PictureInPictureAspect
import com.prettygoodcomputing.m4.core.player.PlayerOrientation

/**
 * The activity's window while the player shows: the system bars hidden, hidden again whenever the window regains the
 * focus (App.enterImmersiveMode from MainActivity.showPlayer and onWindowFocusChanged); the screen kept on as the
 * 1 s tick says (PlayerFragment.updateKeepScreenOn); and landscape, one side only for a turned video
 * (PlayerFragment.lockRotatedVideo), locked again for each file and on entering or leaving picture-in-picture, as
 * lockRotatedVideo runs then, which takes back a side MainActivity picked when lying back. When the player goes, the
 * screen may time out and the window keeps sensor landscape, as K4's PlayerFragment.finish and showMainLayout leave
 * it; the bars stay hidden, transient by swipe, as App.exitImmersiveMode shows only the cutout under K4's
 * windowFullscreen theme.
 */
@Composable
internal fun PlayerWindow(keepScreenOn: Boolean, orientation: PlayerOrientation, url: String, inPictureInPicture: Boolean) {
    val activity = LocalActivity.current ?: return
    val window = activity.window
    val view = LocalView.current
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (focused) {
            WindowCompat.getInsetsController(window, view).run {
                hide(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }
    LaunchedEffect(keepScreenOn) { window.keepScreenOn(keepScreenOn) }
    LaunchedEffect(orientation, url, inPictureInPicture) { activity.requestedOrientation = orientation.activityInfo() }
    DisposableEffect(activity) {
        onDispose {
            WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.displayCutout())
            window.keepScreenOn(false)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
}

private fun Window.keepScreenOn(on: Boolean) {
    if (on) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
}

private fun PlayerOrientation.activityInfo(): Int = when (this) {
    PlayerOrientation.SENSOR_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    PlayerOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
}

/**
 * The activity's picture-in-picture window, as PlayerFragment.enterPictureInPicture uses it: [enter] goes into
 * picture-in-picture with the window's shape, or, already in it, changes the shape.
 */
interface PictureInPictureWindow {
    // as the activity's last onPictureInPictureModeChanged said
    val isInPictureInPicture: Boolean

    fun enter(aspect: PictureInPictureAspect)

    companion object {
        val NONE = object : PictureInPictureWindow {
            override val isInPictureInPicture = false

            override fun enter(aspect: PictureInPictureAspect) = Unit
        }
    }
}
