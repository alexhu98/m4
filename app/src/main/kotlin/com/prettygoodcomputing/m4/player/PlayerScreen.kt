package com.prettygoodcomputing.m4.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.Jav
import com.prettygoodcomputing.m4.core.library.UnfinishedCounts
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.player.GestureAction
import com.prettygoodcomputing.m4.core.player.OverlayHold
import com.prettygoodcomputing.m4.core.player.OverlayText
import com.prettygoodcomputing.m4.core.player.OverlayTimer
import com.prettygoodcomputing.m4.core.player.PanelHolds
import com.prettygoodcomputing.m4.core.player.PlayerGestures
import com.prettygoodcomputing.m4.core.player.PictureInPicture
import com.prettygoodcomputing.m4.core.player.PlayerOrientation
import com.prettygoodcomputing.m4.core.player.ScreenOnTimer
import com.prettygoodcomputing.m4.core.player.ScreenSize
import com.prettygoodcomputing.m4.core.player.TouchPhase
import com.prettygoodcomputing.m4.core.player.VolumeBarTimer
import com.prettygoodcomputing.m4.core.player.VolumeKey
import com.prettygoodcomputing.m4.core.player.VolumeKeyAction
import com.prettygoodcomputing.m4.core.player.VolumeKeys
import com.prettygoodcomputing.m4.core.player.ZoomChange
import com.prettygoodcomputing.m4.core.player.ZoomInput
import com.prettygoodcomputing.m4.core.player.ZoomRules
import kotlinx.coroutines.flow.drop

/** What the player screen's gestures do to the playing file. */
interface PlayerControls {
    // the player the video surface shows, null with no connection
    val player: Player?

    // PlayerController.isPlaying: playWhenReady, so a buffering player counts as playing
    val isPlaying: Boolean

    // the playing file's URL, empty with none
    val url: String

    // the playing file's saved position and duration, the duration 0 while unknown
    val savedPosition: Long
    val savedDuration: Long

    // the playing file's saved video size and file size, 0 while unknown
    val savedWidth: Int
    val savedHeight: Int
    val savedFileSize: Long

    // the video's size as the player reports it, VideoSize.UNKNOWN before its first frame and with no picture; after the
    // playlist moves on by itself, the last file's until the new file's first frame
    val videoSize: VideoSize

    // the playing file is marked rotated (a turned video)
    val isRotated: Boolean

    // the playing file's record, FileItem("") with none
    val fileItem: FileItem

    // the engine's seek repeat, fast and speed, as its session last sent them
    val seekRepeat: SeekRepeatState

    fun pauseOrResume()
    fun stop()
    fun seekTo(position: Long)

    // PlayerController.seekForward and seekBackward: one seek, resuming a paused player, the speed back to 1x
    fun seekForward()
    fun seekBackward()
    fun jump(distance: Float, velocity: Float)
    fun playPrevious(markFinished: Boolean)
    fun playNext(markFinished: Boolean)

    // PlayerFragment.seekForwardRepeat: starts a forward repeat, or toggles fast while forward seeks are counted
    fun seekForwardRepeat()
    fun seekBackwardRepeat()
    fun cancelSeekRepeat()

    // PlayerFragment.pressTopCorner: the speed steps 1x, 3x, 6x, back to 1x
    fun stepSpeed()

    // the top strip's back button: PlayerController.cancelFastForward while the speed is up, else
    // PlayerFragment.seekBackward
    fun cancelSpeedOrSeekBackward()

    // PlayerFragment.onFling's and MainActivity.onFaceEdgeUnconfirmed's `interactive = true`: the swipe, or the phone
    // standing on its edge, counts as a touch for the night's asleep check (rows 281, 285)
    fun touched()

    // PlayerFragment's markJumpStart, markRestStart and rewindToRestStart, on a remote tap, hold and Blank (RemoteStarts);
    // onRewound gets the url of the file put back, "" with none
    fun markJumpStart()
    fun markRestStart()
    fun rewindToRestStart(before: Long, onRewound: (url: String) -> Unit = {})

    // PlayerFragment.startSeekForwardRepeat and setSeekRepeatFast, the remote hold's repeat: the speed back to 1x, then a
    // forward repeat unless one runs, and fast on (starting the repeat) or off
    fun startSeekForwardRepeat()
    fun setSeekRepeatFast(fast: Boolean)

    // PlayerFragment.applyZoom: the zoom kept on the playing file's record, which auto-fit restores on its next open
    fun saveZoom(resizeMode: Int, scaleFactor: Float)

    // PlayerFragment.toggleForceRotate: turns the playing file's record to turned or back
    fun toggleRotated()
}

/**
 * The player screen's own state: whether the overlay, its seek bar and the volume bar show, what the clock says and
 * whether the screen stays on, redrawn by K4's 1 s tick (PlayerFragment.updateProgress), which also reads the saved
 * record and the folder's unfinished counts (idea 8) again. Every show checks the volume bar's 5 s and starts the tick over, as K4's showControls runs
 * updateProgress; a hide doesn't. The clock is read when it comes into view and every 60 s while it stays (updateClock),
 * and at once on a Bluetooth headset's level change while it shows (P7-D57).
 */
@Stable
class PlayerScreenState(
    private val clock: () -> String = { "" },
    internal val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val overlay = OverlayTimer(now)
    private val volumeBar = VolumeBarTimer(now)
    private val screenOn = ScreenOnTimer(now)
    private var screenKeptOn = true
    private var changes by mutableIntStateOf(0)

    // a seek bar seek's position, shown until the next tick reads the record the seek updated
    private var seekPosition: Long? = null

    private var clockText = ""

    // when the clock was last read, null while it is out of view
    private var clockReadAt: Long? = null

    // the playing file's folder's unfinished counts and the file they were read for, read again on each tick
    private var unfinishedUrl: String? = null
    private var unfinished: UnfinishedCounts? = null

    internal var tickRestarter: () -> Unit = {}

    // the screen's own volume keys and two-finger zoom and turn, while it is drawn
    internal var volumeKeyPresser: (VolumeKey) -> Unit = {}
    internal var pincher: (scaleFactor: Float, rotation: Float) -> Unit = { _, _ -> }

    // the activity's window is in picture-in-picture
    private var pictureInPicture = false

    // the overlay's 30 s from its last show, which a tap's toggle goes by
    val overlayShown: Boolean
        get() {
            changes
            return overlay.isShown
        }

    // PlayerFragment.onKeyDown, which the remote's volume keys call as the phone's do (P6-D20)
    fun pressVolumeKey(key: VolumeKey) = volumeKeyPresser(key)

    // PlayerFragment.pinch: the remote's pinch or twist, the twist checked first
    fun pinch(scaleFactor: Float, rotation: Float) = pincher(scaleFactor, rotation)

    // PlayerFragment.showControls: seeks and repeats show it without its seek bar
    fun showOverlay(withSeekBar: Boolean = true) {
        overlay.show(withSeekBar)
        restartTick()
        updateClock(visible = !pictureInPicture)
        changes++
    }

    fun toggleOverlay(controls: PlayerControls) {
        val held = isHeld(controls)
        overlay.toggle(held)
        if (overlay.isShown) restartTick()
        updateClock(isVisible(held))
        changes++
    }

    // PlayerFragment.updateControls() after a twist: the seek bar set as a show would, the overlay's 30 s kept
    fun updateControls(controls: PlayerControls) {
        val held = isHeld(controls)
        overlay.update(held)
        updateClock(isVisible(held))
        changes++
    }

    // PlayerFragment.onPictureInPictureModeChanged's updateControls: picture-in-picture hides the overlay whatever
    // holds it, and leaving it shows the overlay again if its 30 s haven't run out
    fun setPictureInPicture(controls: PlayerControls, on: Boolean) {
        pictureInPicture = on
        updateControls(controls)
    }

    // updateControls: picture-in-picture comes first
    private fun isVisible(held: Boolean): Boolean = !pictureInPicture && overlay.isVisible(held)

    private fun restartTick() {
        volumeBar.tick()
        tickRestarter()
    }

    private fun position(controls: PlayerControls): Long = seekPosition ?: controls.savedPosition

    private fun isHeld(controls: PlayerControls): Boolean {
        val seekRepeat = controls.seekRepeat
        return OverlayHold.holds(position(controls), controls.savedDuration, seekRepeat.repeat, seekRepeat.speed)
    }

    private fun updateClock(visible: Boolean) {
        val readAt = clockReadAt
        when {
            !visible -> {
                clockReadAt = null
                clockText = ""
            }
            readAt == null || now() - readAt >= OverlayTimer.CLOCK_INTERVAL -> {
                clockText = clock()
                clockReadAt = now()
            }
        }
    }

    fun headsetChanged(controls: PlayerControls) {
        if (controls.url.isEmpty() || !isVisible(isHeld(controls))) return
        clockText = clock()
        changes++
    }

    val volumeBarShown: Boolean
        get() {
            changes
            return volumeBar.isShown
        }

    // PlayerFragment.showVolumeBar: the volume as it is now, and the overlay without its seek bar
    fun showVolumeBar(volume: PlayerVolume) {
        volumeBar.show(volume.volume, volume.maxVolume)
        overlay.show(withSeekBar = false)
        restartTick()
        updateClock(visible = !pictureInPicture)
        changes++
    }

    // MainActivity.hideMainLayout keeps the screen on from the show; the tick then follows updateKeepScreenOn
    val keepScreenOn: Boolean
        get() {
            changes
            return screenKeptOn
        }

    fun tick(controls: PlayerControls) {
        seekPosition = null
        val held = isHeld(controls)
        overlay.tick(held)
        volumeBar.tick()
        unfinishedUrl = null
        screenKeptOn = screenOn.keepOn(controls.isPlaying)
        updateClock(controls.url.isNotEmpty() && isVisible(held))
        changes++
    }

    // onSeekBarSeek: K4 saves the position at once only while playing (PlayerController.updatePosition)
    fun seek(controls: PlayerControls, progress: Int) {
        overlay.show()
        restartTick()
        updateClock(visible = !pictureInPicture)
        val position = progress * 1000L
        controls.seekTo(position)
        seekPosition = position.takeIf { controls.isPlaying }
        changes++
    }

    fun content(
        controls: PlayerControls,
        paused: String,
        effectsLabel: String = "",
        folderItems: (url: String) -> List<FileItem> = { emptyList() },
    ): OverlayContent {
        changes
        val url = controls.url
        val content = if (url.isEmpty()) {
            OverlayContent.NONE
        } else {
            val position = position(controls)
            val duration = controls.savedDuration
            val seekRepeat = controls.seekRepeat
            val held = isHeld(controls)
            val videoSize = controls.videoSize
            val hasVideo = videoSize.width > 0 && videoSize.height > 0
            OverlayContent(
                shown = isVisible(held),
                timeLines = OverlayText.timeLines(position, duration, seekRepeat.speed, seekRepeat.forward && seekRepeat.fast, effectsLabel),
                fileName = OverlayText.fileName(url),
                seekBarShown = !pictureInPicture && overlay.isSeekBarShown(held, seekRepeat.repeat),
                seekBarMax = OverlayText.seconds(duration),
                seekBarProgress = OverlayText.seconds(position),
                infoLines = OverlayText.infoLines(
                    controls.isRotated,
                    paused.takeUnless { controls.isPlaying },
                    if (videoSize.width == 0) controls.savedWidth else videoSize.width,
                    if (videoSize.height == 0) controls.savedHeight else videoSize.height,
                    controls.savedFileSize,
                    unfinishedCounts(url, folderItems),
                ),
                clock = clockText,
                audioOnly = !hasVideo,
            )
        }
        return content.copy(volumeBarShown = volumeBar.isShown, volumeBarMax = volumeBar.max, volumeBarProgress = volumeBar.progress)
    }

    private fun unfinishedCounts(url: String, folderItems: (url: String) -> List<FileItem>): UnfinishedCounts? {
        if (url != unfinishedUrl) {
            unfinished = Jav.unfinishedCounts(folderItems(url))
            unfinishedUrl = url
        }
        return unfinished
    }
}

/**
 * K4's player screen (fragment_player.xml): the video under the overlay, and the gesture panel over both down to 50 dp
 * above the bottom, the strip left for the seek bar's drag, all of it padded and the video fitted as adjustForWideScreen
 * sets them for the display (PlayerInsets). Each file that opens turns and fits the video by ZoomRules.open, the
 * overlay hidden while it animates. From Android 13 the overlay over a video is drawn by the text shader on the video's
 * layer (TextShaderState), white or black by the video behind each panel. The screen holds the focus, so the volume
 * keys reach it, and runs the window full screen in landscape while it shows (PlayerWindow). onFinish closes the
 * player after a gesture or a volume key stopped it: to the file list, or, with exitApp, out of M4; onExitOrBlankScreen
 * does so after a swipe down stopped it, which in quiet mode closes to the list under the blank screen instead (row
 * 299). onPushToBackground leaves the file playing for the service to take, after a swipe up (row 160).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    controls: PlayerControls,
    onFinish: (exitApp: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onExitOrBlankScreen: () -> Unit = { onFinish(true) },
    onPushToBackground: () -> Unit = {},
    state: PlayerScreenState = LocalContext.current.let { context -> remember(context) { PlayerScreenState(clock = InfoClock(context)) } },
    volume: PlayerVolume = LocalContext.current.let { context -> remember(context) { StreamVolume(context.applicationContext) } },
    brightness: ScreenBrightness = LocalContext.current.let { context ->
        remember(context) { SystemBrightness(context.applicationContext, M4Application.log) }
    },
    zoom: VideoZoomState = remember { VideoZoomState() },
    wideScreen: WideScreenAdjustment = remember { WideScreenAdjustment() },
    display: PlayerDisplay = currentPlayerDisplay(),
    textShader: TextShaderState = remember { TextShaderState() },
    pictureInPicture: PictureInPictureWindow = PictureInPictureWindow.NONE,
    quietMode: () -> Boolean = { M4Application.timeProfile.quietMode() },
    effects: PlayerEffects = remember { PlayerEffects(M4Application.folderSettings) },
    folderItems: (url: String) -> List<FileItem> = { url -> M4Application.fileLists.cachedFolderOf(url).map { M4Application.fileItems[it] } },
    headsetChanges: () -> Int = { M4Application.bluetoothBattery.changes },
) {
    val context = LocalContext.current
    val finish = rememberUpdatedState(onFinish)
    val exitOrBlankScreen = rememberUpdatedState(onExitOrBlankScreen)
    val push = rememberUpdatedState(onPushToBackground)
    val currentDisplay = rememberUpdatedState(display)
    val currentWindow = rememberUpdatedState(pictureInPicture)
    val currentQuietMode = rememberUpdatedState(quietMode)
    val currentEffects = rememberUpdatedState(effects)
    // the full screen as the long press found it, which the rules read again on leaving picture-in-picture: the display
    // read as the window comes back is part way between the two windows for a frame
    val fullScreen = remember(state) { mutableStateOf<ScreenSize?>(null) }
    // the long press: the video's shape as the player reports it
    val pictureInPictureByLongPress = rememberUpdatedState {
        val size = controls.videoSize
        fullScreen.value = currentDisplay.value.screen
        enterPictureInPicture(currentWindow.value, currentQuietMode.value(), controls.isRotated, size.width, size.height)
    }
    val touches = remember(context, controls, state, volume, brightness, zoom) {
        PlayerTouches(
            context, controls, state, volume, brightness, zoom, currentDisplay, finish, exitOrBlankScreen, push, pictureInPictureByLongPress,
            currentWindow, currentQuietMode, currentEffects,
        )
    }
    DisposableEffect(touches) {
        state.volumeKeyPresser = touches::volumeKey
        state.pincher = touches::remotePinch
        onDispose {
            touches.cancel()
            state.volumeKeyPresser = {}
            state.pincher = { _, _ -> }
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val currentControls = rememberUpdatedState(controls)
    DisposableEffect(state) {
        val handler = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                state.tick(currentControls.value)
                handler.postDelayed(this, OverlayTimer.TICK_INTERVAL)
            }
        }
        val restart: () -> Unit = {
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, OverlayTimer.TICK_INTERVAL)
        }
        restart()
        state.tickRestarter = restart
        onDispose {
            handler.removeCallbacks(tick)
            state.tickRestarter = {}
        }
    }
    PlayerWindow(state.keepScreenOn, PlayerOrientation.of(controls.isRotated), controls.url, pictureInPicture.isInPictureInPicture)
    val insets = wideScreen.adjust(display)
    val currentInsets = rememberUpdatedState(insets)
    LaunchedEffect(state) {
        snapshotFlow { headsetChanges() }.drop(1).collect { state.headsetChanged(currentControls.value) }
    }
    LaunchedEffect(display) {
        M4Application.log.v(TAG, "adjustForWideScreen() display = $display, insets = $insets")
        if (insets.fitsVideo) zoom.fit()
    }
    // playItem, adoptItem and onPlaylistChange: the show's first file, as playItem and adoptItem, runs
    // adjustForWideScreen first; K4 resets the video size, so the rules read the record's. onPlaylistChange in
    // picture-in-picture runs enterPictureInPicture, which sets the window's shape for the next file, 16:9 or 9:16 for
    // a turned one as the video's size was just reset, and forces the lock, or in quiet mode does nothing, so no lock
    // runs. Each file's zoom shows at once, where K4 animates it
    val url = controls.url
    val opened = remember(state) { mutableStateOf(false) }
    LaunchedEffect(state, url) {
        if (url.isEmpty() || controls.url != url) return@LaunchedEffect
        val firstFile = !opened.value
        if (firstFile && currentInsets.value.fitsVideo) zoom.fit()
        opened.value = true
        val inPictureInPicture = currentWindow.value.isInPictureInPicture
        val movedInPictureInPicture = inPictureInPicture && !firstFile
        val forceLock = movedInPictureInPicture &&
            enterPictureInPicture(currentWindow.value, currentQuietMode.value(), controls.isRotated, 0, 0)
        val input = ZoomInput(controls.fileItem, currentDisplay.value.screen, inPictureInPicture = inPictureInPicture)
        val change = when {
            movedInPictureInPicture && !forceLock -> ZoomRules.autoFit(zoom.zoom, input, resizeModeBeforeLock = zoom.shownResizeMode)
            else -> ZoomRules.open(
                zoom.zoom,
                input,
                forceLock = forceLock,
                shownRotation = zoom.rotation.value,
                shownResizeMode = zoom.shownResizeMode,
            )
        } ?: return@LaunchedEffect
        if (change.save) controls.saveZoom(change.zoom.resizeMode, change.zoom.scale)
        zoom.cut(change)
    }
    // onPictureInPictureModeChanged: entering, the lock enterPictureInPicture forces, a turned video shown upright;
    // both ways updateControls; leaving, the lock and auto-fit by the player's video size, adjustForWideScreen following
    // the display
    val inPictureInPicture = pictureInPicture.isInPictureInPicture
    val lastPictureInPicture = remember(state) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state, inPictureInPicture) {
        val last = lastPictureInPicture.value
        lastPictureInPicture.value = inPictureInPicture
        if (last == inPictureInPicture || (last == null && !inPictureInPicture)) return@LaunchedEffect
        val playing = currentControls.value
        state.setPictureInPicture(playing, inPictureInPicture)
        if (last == null || playing.url.isEmpty()) return@LaunchedEffect
        val size = playing.videoSize
        val screen = if (inPictureInPicture) currentDisplay.value.screen else fullScreen.value ?: currentDisplay.value.screen
        val input = ZoomInput(playing.fileItem, screen, size.width, size.height, inPictureInPicture)
        if (inPictureInPicture) {
            ZoomRules.lockRotated(zoom.zoom.copy(rotation = zoom.rotation.value), input, force = true)?.let {
                zoom.change(ZoomChange(it, save = false), snapRotation = playing.isRotated)
            }
        } else {
            val change = ZoomRules.open(zoom.zoom, input, shownRotation = zoom.rotation.value, shownResizeMode = zoom.shownResizeMode)
                ?: return@LaunchedEffect
            if (change.save) playing.saveZoom(change.zoom.resizeMode, change.zoom.scale)
            zoom.change(change)
        }
    }
    VideoZoomAnimation(zoom)
    val effectsLabel = when (effects.mode(controls.url)) {
        EffectsMode.NORMALIZE -> stringResource(R.string.info_audio_effects_normalize)
        EffectsMode.LOUD -> stringResource(R.string.info_audio_effects_loud)
        EffectsMode.OFF, null -> ""
    }
    val content = state.content(controls, stringResource(R.string.media_paused), effectsLabel, folderItems)
    val drawn = rememberUpdatedState(content)
    val player = controls.player
    var layerSize by remember { mutableStateOf(IntSize.Zero) }
    val shaderFrame = player != null && !zoom.animating && content.blends && textShader.usesShader(hasVideo = !content.audioOnly)
    val maskFrame = if (shaderFrame) MaskFrame(content, layerSize.width, layerSize.height, insets.cutoutPadding) else null
    val density = LocalDensity.current.density
    SideEffect { textShader.update(maskFrame, density) }
    val seek = rememberUpdatedState<(Int) -> Unit> { state.seek(controls, it) }
    val padding = with(LocalDensity.current) { insets.paddingLeft.toDp() to insets.paddingRight.toDp() }
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onPreviewKeyEvent(touches::onKey)
            .focusable()
            .absolutePadding(left = padding.first, right = padding.second),
    ) {
        Box(Modifier.fillMaxSize().onSizeChanged { layerSize = it }.textShader(textShader).background(Color.Black)) {
            player?.let { PlayerVideo(it, zoom, textShader) }
        }
        Box(
            Modifier
                .fillMaxSize()
                .seekBarDrag(
                    enabled = { drawn.value.seekBarDrawn },
                    max = { drawn.value.seekBarMax },
                    cutoutPadding = { currentInsets.value.cutoutPadding },
                    onSeek = { seek.value(it) },
                ),
        )
        if (!zoom.animating) {
            if (content.volumeBarDrawn) VolumeBar(content.volumeBarProgress, content.volumeBarMax, content.colors, drawn = !shaderFrame)
            PlayerOverlay(content, insets.cutoutPadding, drawn = !shaderFrame)
        }
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = PlayerGestures.SEEK_BAR_STRIP_DP.dp)
                .testTag(GESTURE_PANEL_TAG)
                .onSizeChanged {
                    touches.fingers.width = it.width
                    touches.fingers.height = it.height
                }
                .pointerInteropFilter { touches.onTouch(it) },
        )
    }
}

// PlayerFragment.enterPictureInPicture without its lock, which runs once the window is in picture-in-picture or with
// the open's rules: outside quiet mode, the window's shape by the video's; false in quiet mode, where it does nothing
private fun enterPictureInPicture(window: PictureInPictureWindow, quietMode: Boolean, rotated: Boolean, width: Int, height: Int): Boolean {
    if (!PictureInPicture.isSupported(quietMode)) return false
    window.enter(PictureInPicture.aspect(rotated, width, height))
    return true
}

const val GESTURE_PANEL_TAG = "gesturePanel"
const val VIDEO_TAG = "video"

private const val TAG = "PlayerScreen"

/**
 * PlayerFragment.GesturePanelGestureListener: Android's GestureDetector finds the gesture, PlayerGestures the zone and
 * the action, and PanelHolds quiet mode's holds after the detector on every event; and PlayerFragment.onKeyDown for the
 * volume keys. A finger down in a seek column seeks before the detector knows the gesture, so a long press, a swipe or a
 * double tap there seeks first, as in K4. Two fingers pinch
 * (Android's ScaleGestureDetector) and twist (RotateGestureDetector), each read as the second finger lifts, the pinch
 * first, so one lift can do both, as in K4. Only the fingers that landed on the panel count (PanelFingers).
 */
private class PlayerTouches(
    private val context: Context,
    private val controls: PlayerControls,
    private val state: PlayerScreenState,
    private val volume: PlayerVolume,
    private val brightness: ScreenBrightness,
    private val zoom: VideoZoomState,
    private val display: State<PlayerDisplay>,
    private val onFinish: State<(Boolean) -> Unit>,
    private val onExitOrBlankScreen: State<() -> Unit>,
    private val onPushToBackground: State<() -> Unit>,
    private val enterPictureInPicture: State<() -> Boolean>,
    private val window: State<PictureInPictureWindow>,
    private val quietMode: State<() -> Boolean>,
    private val effects: State<PlayerEffects>,
) : GestureDetector.SimpleOnGestureListener() {
    private val gestures = PlayerGestures(context.resources.displayMetrics.densityDpi)
    private val holds = PanelHolds(state.now)
    private val detector = GestureDetector(context, this)
    private val scaleDetector = ScaleGestureDetector(context, PinchListener())
    private val rotateDetector = RotateGestureDetector(context, TwistListener())
    private var finished = false
    private var pinchEndedAt: Long? = null
    val fingers = PanelFingers()

    fun onTouch(event: MotionEvent): Boolean {
        val own = fingers.split(event) ?: return true
        detector.onTouchEvent(own)
        hold(own)
        scaleDetector.onTouchEvent(own)
        rotateDetector.onTouchEvent(own)
        if (own !== event) own.recycle()
        return true
    }

    // only the tap detector: a cancel would end a pinch or twist in progress, which would then zoom or turn the video
    fun cancel() {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        detector.onTouchEvent(event)
        event.recycle()
    }

    private fun zone(e: MotionEvent, quietMode: Boolean = this.quietMode.value()) =
        gestures.zone(e.x, e.y, fingers.width, display.value.screen, controls.isRotated, quietMode)

    private fun isAtTopEdge(e: MotionEvent) = gestures.isAtTopEdge(e.y, display.value.screen.cutoutWidth)

    override fun onDown(e: MotionEvent): Boolean {
        val quiet = quietMode.value()
        val zone = zone(e, quiet)
        holds.down(zone)
        act(gestures.down(zone, controls.seekRepeat.forward, isAtTopEdge(e), quiet))
        return super.onDown(e)
    }

    // GesturePanelGestureListener.onTouch, which reads the action whole, so a second finger's down or lift takes no part
    private fun hold(e: MotionEvent) {
        val phase = when (e.action) {
            MotionEvent.ACTION_DOWN -> TouchPhase.DOWN
            MotionEvent.ACTION_MOVE -> TouchPhase.MOVE
            MotionEvent.ACTION_UP -> TouchPhase.UP
            else -> return
        }
        val quiet = quietMode.value()
        act(holds.touch(phase, zone(e, quiet), isAtTopEdge(e), quiet, controls.seekRepeat.repeat))
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        act(gestures.tap(zone(e), controls.isPlaying, controls.seekRepeat.repeat))
        return super.onSingleTapConfirmed(e)
    }

    override fun onDoubleTap(e: MotionEvent): Boolean {
        act(gestures.doubleTap(zone(e)))
        return super.onDoubleTap(e)
    }

    override fun onLongPress(e: MotionEvent) {
        act(gestures.longPress(zone(e)))
    }

    // every fling counts as a touch, before what it asks for, and shows the overlay, whatever it did, so after a volume
    // swipe with its seek bar; none within 1.5 s of a pinch
    override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
        if (e1 == null) return false
        if (gestures.isAfterPinch(state.now(), pinchEndedAt)) return true
        controls.touched()
        act(gestures.fling(zone(e1), e1.x, e1.y, e2.x, e2.y, velocityX, velocityY, controls.savedDuration, volume.volume, quietMode.value()))
        state.showOverlay()
        return true
    }

    private fun act(action: GestureAction) {
        when (action) {
            GestureAction.None -> {}
            GestureAction.ToggleOverlay -> state.toggleOverlay(controls)
            GestureAction.PauseOrResume -> {
                controls.pauseOrResume()
                state.showOverlay()
            }
            GestureAction.SeekForward -> seek(controls::seekForward)
            GestureAction.SeekBackward -> seek(controls::seekBackward)
            GestureAction.SeekForwardRepeat -> seek(controls::seekForwardRepeat)
            GestureAction.SeekBackwardRepeat -> seek(controls::seekBackwardRepeat)
            // PlayerFragment.pressTopCorner's showControls()
            GestureAction.StepSpeed -> {
                controls.stepSpeed()
                state.showOverlay()
            }
            // the cancel only redraws the speed (updateProgress), the seek is PlayerFragment.seekBackward's
            GestureAction.CancelSpeedOrSeekBackward -> when (controls.seekRepeat.speed > PlaybackRules.PLAYBACK_SPEED_NORMAL) {
                true -> controls.cancelSpeedOrSeekBackward()
                false -> seek(controls::cancelSpeedOrSeekBackward)
            }
            GestureAction.CancelSeekRepeat -> {
                controls.cancelSeekRepeat()
                state.showOverlay()
            }
            GestureAction.CycleEffectsMode -> if (effects.value.cycle(controls.url)) state.showOverlay()
            GestureAction.PictureInPicture -> enterPictureInPicture.value()
            GestureAction.CloseToList -> finish(exitApp = false)
            GestureAction.Exit -> finish(exitApp = true)
            GestureAction.ExitOrBlankScreen -> finish { onExitOrBlankScreen.value() }
            GestureAction.PushToBackground -> pushToBackground()
            is GestureAction.Jump -> controls.jump(action.distance, action.velocity)
            is GestureAction.PlayPrevious -> controls.playPrevious(action.markFinished)
            is GestureAction.PlayNext -> controls.playNext(action.markFinished)
            is GestureAction.StepBrightness -> brightness.step(action.brighter)
            is GestureAction.StepVolume -> repeat(action.steps) {
                if (action.raise) volume.raise() else volume.lower()
                state.showVolumeBar(volume)
            }
        }
    }

    private fun seek(action: () -> Unit) {
        action()
        state.showOverlay(withSeekBar = false)
    }

    private fun videoInput() =
        ZoomInput(controls.fileItem, display.value.screen, controls.videoSize.width, controls.videoSize.height)

    // GesturePanelScaleGestureListener.onScaleEnd: scalePlayer, and the 1.5 s without swipes
    private inner class PinchListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleEnd(detector: ScaleGestureDetector) {
            val now = state.now()
            scale(detector.scaleFactor)
            pinchEndedAt = now
        }
    }

    // GesturePanelRotateGestureListener.onRotateEnd
    private inner class TwistListener : RotateGestureDetector.SimpleOnRotateGestureListener() {
        override fun onRotateEnd(detector: RotateGestureDetector) {
            if (ZoomRules.isTwist(detector.rotation)) turn()
        }
    }

    // PlayerFragment.pinch, from the remote: a twist far enough to turn wins, as its fingers rarely keep their spread; it
    // starts no 1.5 s without swipes, as K4's scalePlayer from the remote doesn't
    fun remotePinch(scaleFactor: Float, rotation: Float) {
        if (ZoomRules.isTwist(rotation)) turn() else scale(scaleFactor)
    }

    // scalePlayer
    private fun scale(scaleFactor: Float) {
        if (controls.url.isEmpty()) return
        ZoomRules.pinch(zoom.zoom, videoInput(), scaleFactor, zoom.shownResizeMode)?.let { change ->
            if (change.save) controls.saveZoom(change.zoom.resizeMode, change.zoom.scale)
            zoom.change(change)
        }
    }

    // rotatePlayer: the record turned or back, then lockRotatedVideo, which tests the rotation the view shows
    private fun turn() {
        if (controls.url.isEmpty()) return
        controls.toggleRotated()
        val input = videoInput().copy(inPictureInPicture = window.value.isInPictureInPicture)
        ZoomRules.lockRotated(zoom.zoom.copy(rotation = zoom.rotation.value), input)?.let { zoom.change(ZoomChange(it, save = false)) }
        state.updateControls(controls)
    }

    // a volume key acts on each press and repeat; its release is taken too, so it never reaches the system's volume keys
    fun onKey(event: KeyEvent): Boolean {
        val key = when (event.key) {
            Key.VolumeUp -> VolumeKey.UP
            Key.VolumeDown -> VolumeKey.DOWN
            else -> return false
        }
        if (event.type == KeyEventType.KeyDown) volumeKey(key)
        return true
    }

    // K4's resumePlayer and pausePlayer show the overlay, and the volume bar's show then drops its seek bar
    fun volumeKey(key: VolumeKey) {
        when (VolumeKeys.action(key, controls.isPlaying, volume.volume)) {
            VolumeKeyAction.RESUME, VolumeKeyAction.PAUSE -> {
                controls.pauseOrResume()
                state.showOverlay()
            }
            VolumeKeyAction.RAISE -> volume.raise()
            VolumeKeyAction.LOWER -> volume.lower()
            VolumeKeyAction.CLOSE_TO_LIST -> finish(exitApp = false)
        }
        state.showVolumeBar(volume)
    }

    // PlayerFragment.exitPlayer and finish: stop the player, then leave, once
    private fun finish(exitApp: Boolean) = finish { onFinish.value(exitApp) }

    private fun finish(leave: () -> Unit) {
        if (finished) return
        finished = true
        controls.stop()
        leave()
    }

    // PlayerFragment.finish with mPushToBackground: the player is handed on unstopped, once
    private fun pushToBackground() {
        if (finished) return
        finished = true
        onPushToBackground.value()
    }
}
