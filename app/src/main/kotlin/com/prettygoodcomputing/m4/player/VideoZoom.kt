package com.prettygoodcomputing.m4.player

import android.content.Context
import android.view.TextureView
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.core.player.VideoZoom
import com.prettygoodcomputing.m4.core.player.ZoomChange
import com.prettygoodcomputing.m4.core.player.ZoomRules
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The video view's zoom, which K4's PlayerFragment keeps on its view for as long as the activity lives
 * (activity_main.xml), so it carries over from one player show to the next. [zoom] is what ZoomRules build on: each
 * value as the view holds it once its animation ends; an open tests the rotation and [shownResizeMode] the view shows
 * now, as K4 reads its view. Each change animates the scale, rotation and shift over K4's 200 ms on
 * ViewPropertyAnimator's accelerate-decelerate curve, from wherever the last one left them, with the overlay hidden
 * (overlaysHidden); the resize mode switches as the animation starts or as it ends, as the K4 call that made it. A
 * file's open [cut]s to its zoom instead, where K4 animates it too.
 */
@Stable
class VideoZoomState {
    var zoom: VideoZoom = VideoZoom()
        private set

    internal val scale = Animatable(zoom.scale)
    internal val rotation = Animatable(zoom.rotation)
    internal val translationX = Animatable(zoom.translationX)

    // the resize mode the view shows now, which during an animation may still be the last one
    var shownResizeMode by mutableIntStateOf(zoom.resizeMode)
        private set

    // overlaysHidden: true from a change until its animation ends
    var animating by mutableStateOf(false)
        private set

    // the change still to animate, a new object each time so that a repeated zoom animates again, as in K4
    internal var pending by mutableStateOf<Pending?>(null)
        private set

    internal class Pending(val zoom: VideoZoom, val resizesAtEnd: Boolean, val snapsRotation: Boolean)

    // adjustForWideScreen in split screen: the view set to Fit at once and not saved, the rest of the zoom as it is
    fun fit() {
        if (pending?.resizesAtEnd != true) zoom = zoom.copy(resizeMode = ResizeMode.FIT)
        shownResizeMode = ResizeMode.FIT
    }

    // snapRotation: lockRotatedVideo in picture-in-picture sets a turned video's rotation at once, animating the rest
    fun change(change: ZoomChange, snapRotation: Boolean = false) {
        zoom = change.zoom
        if (change.resizesFirst) shownResizeMode = change.zoom.resizeMode
        animating = true
        pending = Pending(change.zoom, resizesAtEnd = !change.resizesFirst, snapsRotation = snapRotation)
    }

    suspend fun cut(change: ZoomChange) {
        pending = null
        zoom = change.zoom
        shownResizeMode = change.zoom.resizeMode
        withContext(NonCancellable) {
            scale.snapTo(change.zoom.scale)
            rotation.snapTo(change.zoom.rotation)
            translationX.snapTo(change.zoom.translationX)
            if (pending == null) animating = false
        }
    }

    // a change the screen's leaving cut short ends where it would have, as K4's animation runs on behind the list
    internal suspend fun animate(next: Pending) {
        try {
            if (next.snapsRotation) rotation.snapTo(next.zoom.rotation)
            coroutineScope {
                launch { scale.animateTo(next.zoom.scale, ANIMATION) }
                launch { rotation.animateTo(next.zoom.rotation, ANIMATION) }
                launch { translationX.animateTo(next.zoom.translationX, ANIMATION) }
            }
        } finally {
            if (pending === next) {
                withContext(NonCancellable) {
                    scale.snapTo(next.zoom.scale)
                    rotation.snapTo(next.zoom.rotation)
                    translationX.snapTo(next.zoom.translationX)
                }
                if (next.resizesAtEnd) shownResizeMode = next.zoom.resizeMode
                animating = false
                pending = null
            }
        }
    }

    companion object {
        // MainActivity.ANIMATION_DURATION
        const val ANIMATION_MILLIS = 200

        // ValueAnimator's default AccelerateDecelerateInterpolator, which ViewPropertyAnimator uses when given none
        val AccelerateDecelerate = Easing { fraction -> (cos((fraction + 1) * PI) / 2.0 + 0.5).toFloat() }

        private val ANIMATION = tween<Float>(ANIMATION_MILLIS, easing = AccelerateDecelerate)
    }
}

/** What the video layer shows: its scale, rotation, shift in px and resize mode, for tests. */
data class VideoLayer(val scale: Float, val rotation: Float, val translationX: Float, val resizeMode: Int)

val VideoLayerKey = SemanticsPropertyKey<VideoLayer>("VideoLayer")

/** The subtitles' ratio to their default text size and padding, 1 at the default, for tests. */
val SubtitleRatioKey = SemanticsPropertyKey<Float>("SubtitleRatio")

/** Runs each zoom change's animation, whether or not a player shows the video. */
@Composable
internal fun VideoZoomAnimation(zoom: VideoZoomState) {
    val next = zoom.pending
    LaunchedEffect(zoom, next) {
        if (next != null) zoom.animate(next)
    }
}

/**
 * K4's XorPlayerView on a TextureView: the content frame, sized to the video by the resize mode, Fill (RESIZE_MODE_ZOOM)
 * cutting off its edges and Fit showing it whole, holds the video, PlayerView's black shutter and the subtitles
 * (exo_content_frame), and the whole view is clipped to the screen, then scaled, turned and shifted about its centre.
 * The overlay sits outside it, so it stays upright and full size.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlayerVideo(player: Player, zoom: VideoZoomState, textShader: TextShaderState) {
    val presentation = rememberPresentationState(player)
    val shutForNoVideo = rememberShutForNoVideo(player)
    val layer = VideoLayer(zoom.scale.value, zoom.rotation.value, zoom.translationX.value, zoom.shownResizeMode)
    var viewHeight by remember { mutableIntStateOf(0) }
    var frameHeight by remember { mutableIntStateOf(0) }
    val contentScale = if (layer.resizeMode == ResizeMode.FIT) ContentScale.Fit else ContentScale.Crop
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = layer.scale
                scaleY = layer.scale
                rotationZ = layer.rotation
                translationX = layer.translationX
                clip = true
            }
            .semantics { this[VideoLayerKey] = layer }
            .testTag(VIDEO_LAYER_TAG)
            .onSizeChanged { viewHeight = it.height },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.resizeWithContentScale(contentScale, presentation.videoSizeDp).onSizeChanged { frameHeight = it.height }) {
            VideoTexture(player, textShader, Modifier.fillMaxSize().testTag(VIDEO_TAG))
            if (presentation.coverSurface || shutForNoVideo) Box(Modifier.fillMaxSize().background(Color.Black).testTag(VIDEO_SHUTTER_TAG))
            Subtitles(player, ZoomRules.subtitleRatio(layer.resizeMode, frameHeight, viewHeight), Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun rememberShutForNoVideo(player: Player): Boolean {
    var shut by remember(player) { mutableStateOf(noVideoSelected(player)) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                if (noVideoSelected(player)) shut = true
            }

            override fun onRenderedFirstFrame() {
                shut = false
            }
        }
        if (noVideoSelected(player)) shut = true
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return shut
}

private fun noVideoSelected(player: Player): Boolean {
    if (!player.isCommandAvailable(Player.COMMAND_GET_TRACKS)) return false
    val tracks = player.currentTracks
    return !tracks.isEmpty && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
}

/**
 * PlayerSurface's TextureView, hosted here so the text shader can copy its frames (P3-D09): the player shows its video
 * on the view while both last, and the view tells the shader when its window shows or hides and when it leaves it, as
 * XorPlayerView's onWindowVisibilityChanged and onDetachedFromWindow.
 */
@Composable
private fun VideoTexture(player: Player, textShader: TextShaderState, modifier: Modifier) {
    var view by remember { mutableStateOf<VideoTextureView?>(null) }
    AndroidView(
        factory = { context -> VideoTextureView(context, textShader).also { view = it } },
        modifier = modifier.onGloballyPositioned { textShader.surface = it },
    )
    val textureView = view ?: return
    DisposableEffect(player, textureView) {
        if (player.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) player.setVideoTextureView(textureView)
        onDispose {
            if (player.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) player.clearVideoTextureView(textureView)
        }
    }
}

private class VideoTextureView(context: Context, private val textShader: TextShaderState) : TextureView(context) {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        textShader.textureView = this
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        textShader.onWindowVisibility(visibility == View.VISIBLE)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (textShader.textureView === this) textShader.textureView = null
        textShader.onDetached()
    }
}

/**
 * PlayerView's SubtitleView with the user's caption style, fed the player's cues, its text size and bottom padding
 * scaled as matchSubtitlesToExtraZoom sets them on every layout.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun Subtitles(player: Player, ratio: Float?, modifier: Modifier) {
    var view by remember { mutableStateOf<SubtitleView?>(null) }
    AndroidView(
        factory = { context -> SubtitleView(context).apply { setUserDefaultStyle() }.also { view = it } },
        modifier = modifier.semantics { this[SubtitleRatioKey] = ratio ?: 1.0f },
        update = { subtitles ->
            if (ratio == null) {
                subtitles.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION)
                subtitles.setBottomPaddingFraction(SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
            } else {
                subtitles.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * ratio)
                subtitles.setBottomPaddingFraction(0.5f - (0.5f - SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION) * ratio)
            }
        },
    )
    val subtitles = view ?: return
    DisposableEffect(player, subtitles) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) = subtitles.setCues(cueGroup.cues)
        }
        subtitles.setCues(if (player.isCommandAvailable(Player.COMMAND_GET_TEXT)) player.currentCues.cues else emptyList())
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            subtitles.setCues(emptyList())
        }
    }
}

const val VIDEO_LAYER_TAG = "videoLayer"

const val VIDEO_SHUTTER_TAG = "videoShutter"
