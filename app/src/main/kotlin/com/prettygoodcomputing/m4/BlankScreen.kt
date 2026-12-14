package com.prettygoodcomputing.m4

import android.content.Context
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.prettygoodcomputing.m4.core.player.PlayerGestures
import com.prettygoodcomputing.m4.player.VideoZoomState

/**
 * K4's blankScreenPanel and MainActivity.showBlankScreen: shown, it fades in over 200 ms unless immediate; removed, it
 * jumps to full and fades out over 200 ms. It counts as shown (isBlankScreen, its visibility) from its show until its
 * fade out ends, so a show while it fades out does nothing and it takes every touch until then.
 */
internal class BlankScreenState {
    private var panel by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
    private var fadingOut by mutableStateOf(false)

    val isShown: Boolean
        get() = panel != null

    val alpha: Float
        get() = panel?.value ?: 0f

    // mLastBlankScreenTime: the elapsed realtime of the latest show, 0 once removed
    var shownAt = 0L
        private set

    // false when it already shows
    fun show(immediate: Boolean, now: Long): Boolean {
        if (panel != null) return false
        shownAt = now
        fadingOut = false
        panel = Animatable(if (immediate) 1f else 0f)
        return true
    }

    fun remove() {
        if (panel == null) return
        shownAt = 0L
        fadingOut = true
    }

    @Composable
    fun Layer(content: @Composable (alpha: () -> Float) -> Unit) {
        val shown = panel ?: return
        LaunchedEffect(shown, fadingOut) {
            if (!fadingOut) {
                shown.animateTo(1f, FADE)
                return@LaunchedEffect
            }
            shown.snapTo(1f)
            shown.animateTo(0f, FADE)
            if (panel === shown) panel = null
        }
        content { shown.value }
    }

    private companion object {
        val FADE = tween<Float>(VideoZoomState.ANIMATION_MILLIS, easing = VideoZoomState.AccelerateDecelerate)
    }
}

/**
 * The blank screen over the whole window, black, "Double tap to exit" to TalkBack, as K4's ImageView; its touches go
 * through Android's GestureDetector, as K4's BlankScreenGestureListener: a double tap or a swipe of more than 48 dp at
 * more than 36 dp/s closes M4, and a long press removes it.
 */
@Composable
internal fun BlankScreen(state: BlankScreenState, onExit: () -> Unit) {
    state.Layer { alpha ->
        val description = stringResource(R.string.blank_screen_description)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha() }
                .background(Color.Black)
                .semantics { contentDescription = description }
                .blankScreenTouches(onExit, state::remove),
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.blankScreenTouches(onExit: () -> Unit, onRemove: () -> Unit): Modifier {
    val context = LocalContext.current
    val exit = rememberUpdatedState(onExit)
    val remove = rememberUpdatedState(onRemove)
    val touches = remember(context) { BlankScreenTouches(context, { exit.value() }, { remove.value() }) }
    DisposableEffect(touches) { onDispose(touches::cancel) }
    return pointerInteropFilter { touches.onTouch(it) }
}

private class BlankScreenTouches(
    context: Context,
    private val onExit: () -> Unit,
    private val onRemove: () -> Unit,
) : GestureDetector.SimpleOnGestureListener() {
    private val detector = GestureDetector(context, this)
    private val gestures = PlayerGestures(context.resources.displayMetrics.densityDpi)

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

    override fun onDoubleTap(e: MotionEvent): Boolean {
        onExit()
        return true
    }

    override fun onLongPress(e: MotionEvent) = onRemove()

    override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
        if (e1 == null) return false
        if (gestures.isBlankScreenSwipe(e2.x - e1.x, e2.y - e1.y, velocityX, velocityY)) onExit()
        return true
    }
}
