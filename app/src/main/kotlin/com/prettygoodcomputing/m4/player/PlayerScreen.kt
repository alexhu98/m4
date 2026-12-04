package com.prettygoodcomputing.m4.player

import android.content.Context
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.prettygoodcomputing.m4.core.player.GestureAction
import com.prettygoodcomputing.m4.core.player.OverlayTimer
import com.prettygoodcomputing.m4.core.player.PlayerGestures

/** What the player screen's gestures do to the playing file. */
interface PlayerControls {
    // PlayerController.isPlaying: playWhenReady, so a buffering player counts as playing
    val isPlaying: Boolean

    // the playing file's saved duration, 0 while unknown
    val savedDuration: Long

    fun pauseOrResume()
    fun stop()
    fun jump(distance: Float, velocity: Float)
    fun playPrevious(markFinished: Boolean)
    fun playNext(markFinished: Boolean)
}

/** The player screen's own state: for now only whether the overlay shows, which step 13 draws. */
@Stable
class PlayerScreenState(now: () -> Long = SystemClock::elapsedRealtime) {
    private val overlay = OverlayTimer(now)
    private var changes by mutableIntStateOf(0)

    val overlayShown: Boolean
        get() {
            changes
            return overlay.isShown
        }

    fun showOverlay() {
        overlay.show()
        changes++
    }

    fun toggleOverlay() {
        overlay.toggle()
        changes++
    }
}

/**
 * K4's player screen (fragment_player.xml): black, with the gesture panel over the video down to 50 dp above the
 * bottom, the strip left for the seek bar. onFinish closes the player after the gesture stopped it: to the file list,
 * or, with exitApp, out of M4.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    controls: PlayerControls,
    onFinish: (exitApp: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    state: PlayerScreenState = remember { PlayerScreenState() },
) {
    val context = LocalContext.current
    val finish = rememberUpdatedState(onFinish)
    val touches = remember(context, controls, state) { PlayerTouches(context, controls, state, finish) }
    DisposableEffect(touches) { onDispose(touches::cancel) }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = PlayerGestures.SEEK_BAR_STRIP_DP.dp)
                .testTag(GESTURE_PANEL_TAG)
                .onSizeChanged { touches.width = it.width }
                .pointerInteropFilter { touches.onTouch(it) },
        )
    }
}

const val GESTURE_PANEL_TAG = "gesturePanel"

/** PlayerFragment.GesturePanelGestureListener: Android's GestureDetector finds the gesture, PlayerGestures the action. */
private class PlayerTouches(
    context: Context,
    private val controls: PlayerControls,
    private val state: PlayerScreenState,
    private val onFinish: State<(Boolean) -> Unit>,
) : GestureDetector.SimpleOnGestureListener() {
    private val gestures = PlayerGestures(context.resources.displayMetrics.densityDpi)
    private val detector = GestureDetector(context, this)
    var width = 0

    fun onTouch(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        return true
    }

    fun cancel() {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        detector.onTouchEvent(event)
        event.recycle()
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        act(gestures.tap(gestures.zone(e.x, width), controls.isPlaying))
        return super.onSingleTapConfirmed(e)
    }

    override fun onDoubleTap(e: MotionEvent): Boolean {
        act(gestures.doubleTap(gestures.zone(e.x, width)))
        return super.onDoubleTap(e)
    }

    override fun onLongPress(e: MotionEvent) {
        act(gestures.longPress(gestures.zone(e.x, width)))
    }

    // every fling shows the overlay, whatever it did
    override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
        if (e1 == null) return false
        act(gestures.fling(e1.x, e1.y, e2.x, e2.y, velocityX, velocityY, controls.savedDuration))
        state.showOverlay()
        return true
    }

    private fun act(action: GestureAction) {
        when (action) {
            GestureAction.None -> {}
            GestureAction.ToggleOverlay -> state.toggleOverlay()
            GestureAction.PauseOrResume -> controls.pauseOrResume()
            GestureAction.CloseToList -> finish(exitApp = false)
            GestureAction.Exit -> finish(exitApp = true)
            is GestureAction.Jump -> controls.jump(action.distance, action.velocity)
            is GestureAction.PlayPrevious -> controls.playPrevious(action.markFinished)
            is GestureAction.PlayNext -> controls.playNext(action.markFinished)
        }
    }

    // PlayerFragment.exitPlayer and finish: stop the player, then leave
    private fun finish(exitApp: Boolean) {
        controls.stop()
        onFinish.value(exitApp)
    }
}
