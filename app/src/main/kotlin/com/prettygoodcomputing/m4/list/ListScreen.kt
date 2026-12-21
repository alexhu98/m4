package com.prettygoodcomputing.m4.list

import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FolderPager
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.library.ProgressIcon
import com.prettygoodcomputing.m4.core.library.ThumbnailRules
import com.prettygoodcomputing.m4.core.player.AutoPlay
import com.prettygoodcomputing.m4.core.player.ListVolumeDown
import com.prettygoodcomputing.m4.core.player.MediaButton
import com.prettygoodcomputing.m4.core.player.OverlayText
import com.prettygoodcomputing.m4.core.player.VolumeKey
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.floatingButtonBorder
import com.prettygoodcomputing.m4.player.AudioEffects
import com.prettygoodcomputing.m4.player.PlayerVolume
import com.prettygoodcomputing.m4.player.ScreenBrightness
import com.prettygoodcomputing.m4.player.StreamVolume
import com.prettygoodcomputing.m4.player.SystemBrightness
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val FOLDER_PAGE_TAG = "folder-page"
const val REFRESH_INDICATOR_TAG = "refresh-indicator"
const val PLAY_BUTTON_TAG = "play-button"
const val AUTO_PLAY_BAR_TAG = "auto-play-bar"

val Refreshing = SemanticsPropertyKey<Boolean>("Refreshing")
private var SemanticsPropertyReceiver.refreshing by Refreshing

// K4's colours (res/values/colors.xml)
internal val APP_BACKGROUND = Color(0xFF000000)
internal val TOOLBAR_BACKGROUND = Color(0xFF222222)
internal val TEXT_COLOR = Color(0xFFFFFFFF)
internal val TEXT_SELECTION_COLOR = Color(0xFFFCE205)
internal val TEXT_ERROR_COLOR = Color(0xFFFF0000)
internal val SELECTION_BACKGROUND = Color(0xFF181818)
private val MULTI_SELECTION_BACKGROUND = Color(0xFF343434)
private val LIST_DIVIDER = Color(0xFF181818)
private val SMOOTH_SCROLL_EASING = Easing { 1f - (1f - it).pow(4) }
private val SMOOTH_SCROLL_UNSCALED = object : MotionDurationScale {
    override val scaleFactor = 1f
}

// a TextView's font padding above and below its lines, which sets K4's row height
@Suppress("DEPRECATION")
internal val TEXT_VIEW_PADDING = PlatformTextStyle(includeFontPadding = true)

// K4's thumbnail_width and thumbnail_height
private val THUMBNAIL_WIDTH = 48.dp
private val THUMBNAIL_HEIGHT = 36.dp

// SwipeRefreshLayout's own spinner: a black arc on a light disc
private val SPINNER_BACKGROUND = Color(0xFFFAFAFA)
private val SPINNER_COLOR = Color(0xFF000000)

private val PULL_REFRESH_THRESHOLD = 32.dp
private val PULL_REFRESH_INDICATOR_DISTANCE = 64.dp

// K4's floating_action_button_background_color
private val PLAY_BUTTON_BACKGROUND = Color(0xFF222222)

private val PLAY_BUTTON_ELEVATION = 6.dp
private val PLAY_BUTTON_PRESSED_ELEVATION = 12.dp
private const val PLAY_BUTTON_ELEVATION_MILLIS = 100

// Material 1.9's design snackbar (design_layout_snackbar_include), which Snackbar.make inflates under K4's AppCompat
// theme: #323232 at 6 dp, 14 sp white text in up to 2 lines, the action an AppCompat borderless button in capitals and
// K4's colorAccent
private val AUTO_PLAY_BAR_BACKGROUND = Color(0xFF323232)
private val AUTO_PLAY_BAR_ACTION = Color(0xFFAAAAAA)
private val AUTO_PLAY_BAR_ELEVATION = 6.dp
private const val AUTO_PLAY_BAR_SLIDE_MILLIS = AutoPlay.BAR_SLIDE_MILLIS.toInt()

// MainActivity.ANIMATION_DURATION
private const val PLAY_BUTTON_RETURN_MILLIS = 200L

/**
 * K4's list screen (MainActivity's activity_main, app_bar_main and content_main): the toolbar with the folder's name
 * and totals, a page per folder that swipes round in laps (FolderPager), each page a list of rows (FileItemsFragment),
 * under a pull-to-refresh that is off while the pages move, the play button while the folder has files, and the
 * navigation drawer over them all. While autoPlayBarShown, MainActivity.autoPlay's bar naming autoPlayBar slides up
 * over them in the play button's place, which comes back 200 ms after it slid out; its Cancel calls onCancelAutoPlay,
 * the end of each slide calls onAutoPlayBarSlid with whether it slid in, and it takes every touch on it, as the
 * snackbar's. The drawer once open and the sort popup as it opens call onCancelAutoPlay too, as K4's onDrawerOpened and
 * openSortMenu, and a swipe of the pages ending calls the model's pageScrollEnded. The volume keys reach it through its
 * focus, as MainActivity.onKeyDown's list branch, even under the blank screen, which volume up removes through
 * onRevealBlankScreen while blankScreenShown, and so do the media keys, which go to onMediaButton and
 * onMediaButtonRelease, as K4's session sends them to MainActivity's list branch. The remote's volume keys run the same
 * as the phone's through the model's pressVolumeKey while the list is drawn. The toolbar's long press calls
 * onToolbarLongPress, and its subtitle shows K4 Remote's glyph while remoteConnected.
 * A long press starts selection mode, whose bar takes the toolbar's place (ListSelectionToolbar).
 * Back closes the drawer, or else ends selection mode, or else calls onBack (MainActivity's onBackPressedCallback).
 * onExit is the list's own exits, which keep deleted records; onExitApp is the drawer's Exit. While active is false, as
 * the player opens over it (MainActivity.hideMainLayout), the drawer shuts at once, selection mode ends as
 * MainActivity.showPlayer finishes it, long presses are ignored and the list leaves the focus to the player.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(
    model: FolderListModel,
    folderName: (String) -> String,
    totals: FolderTotals,
    onExit: () -> Unit,
    onExitApp: () -> Unit = {},
    onBack: () -> Unit = {},
    onFolders: () -> Unit = {},
    onSettings: () -> Unit = {},
    onMediaButton: (MediaButton, repeatCount: Int) -> Unit = { _, _ -> },
    onMediaButtonRelease: (MediaButton) -> Unit = {},
    volume: PlayerVolume = LocalContext.current.let { context ->
        remember(context) { StreamVolume(context.applicationContext, AudioManager.FLAG_SHOW_UI) }
    },
    brightness: ScreenBrightness = LocalContext.current.let { context ->
        remember(context) { SystemBrightness(context.applicationContext, M4Application.log) }
    },
    active: Boolean = true,
    autoPlayBar: String = "",
    autoPlayBarShown: Boolean = false,
    onCancelAutoPlay: () -> Unit = {},
    onAutoPlayBarSlid: (slidIn: Boolean) -> Unit = {},
    onToolbarLongPress: () -> Unit = {},
    volumeDown: ListVolumeDown = remember { ListVolumeDown(SystemClock::elapsedRealtime) },
    onSecondVolumeDownAtZero: () -> Unit = {},
    blankScreenShown: () -> Boolean = { false },
    onRevealBlankScreen: () -> Unit = {},
    remoteConnected: () -> Boolean = { false },
    effectsSupported: Boolean = AudioEffects.isSupported(),
    thumbnails: ListThumbnails = remember {
        ListThumbnails({ M4Application.timeProfile.thumbnailsEnabled() }, { M4Application.thumbnailLoader })
    },
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val autoPlayBarState = remember { MutableTransitionState(false) }
    autoPlayBarState.targetState = autoPlayBarShown
    val playButtonHidden = autoPlayBarHoldsPlayButton(autoPlayBarState)
    val autoPlayBarSlid by rememberUpdatedState(onAutoPlayBarSlid)
    LaunchedEffect(autoPlayBarState) {
        var slidIn = false
        snapshotFlow { autoPlayBarState.isIdle to autoPlayBarState.currentState }.collect { (idle, shown) ->
            if (idle && shown != slidIn) {
                slidIn = shown
                autoPlayBarSlid(shown)
            }
        }
    }
    val scope = rememberCoroutineScope()
    BackHandler {
        when {
            drawer.targetValue == DrawerValue.Open -> scope.launch { drawer.close() }
            model.selecting -> model.endSelection()
            else -> onBack()
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(active) {
        if (!active) {
            model.endSelection()
            drawer.snapTo(DrawerValue.Closed)
        }
    }
    // the drawer takes the focus as it opens; the list takes it back once it closes, unless the player is over it, and
    // again each time the window gains the focus and once the list first has a size
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var sized by remember { mutableStateOf(false) }
    LaunchedEffect(drawer.isOpen, active, windowFocused, sized) {
        if (!drawer.isOpen && active) focus.requestFocus()
    }
    val volumeKey: (VolumeKey) -> Unit = { key ->
        when {
            key == VolumeKey.UP && blankScreenShown() -> onRevealBlankScreen()
            key == VolumeKey.UP -> if (!model.playSelected()) volume.raise()
            volumeDown.press(volume.volume) -> onSecondVolumeDownAtZero()
            else -> volume.lower()
        }
    }
    val currentVolumeKey by rememberUpdatedState(volumeKey)
    DisposableEffect(model) {
        model.volumeKeyPresser = { currentVolumeKey(it) }
        onDispose { model.volumeKeyPresser = {} }
    }
    val cancelAutoPlay by rememberUpdatedState(onCancelAutoPlay)
    LaunchedEffect(drawer) {
        snapshotFlow { drawer.isOpen }.drop(1).collect { open ->
            if (open) cancelAutoPlay()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(APP_BACKGROUND)
            .onSizeChanged { sized = it.width > 0 && it.height > 0 }
            .focusRequester(focus)
            .onPreviewKeyEvent {
                listKey(it, onMediaButton, onMediaButtonRelease) { up -> volumeKey(if (up) VolumeKey.UP else VolumeKey.DOWN) }
            }
            .focusable(),
    ) {
        ListDrawer(drawer, onFolders, onSettings, onExitApp) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                val folder = model.currentFolder
                Column(Modifier.fillMaxSize()) {
                    if (model.selecting) {
                        ListSelectionToolbar(model)
                    } else {
                        ListToolbar(
                            title = if (folder.isEmpty()) stringResource(R.string.app_name) else folderName(folder),
                            subtitle = subtitle(model, totals, folder),
                            sortBy = model::sortBy,
                            onSort = model::sortBy,
                            portraitFirst = model::portraitFirst,
                            onPortraitFirst = model::togglePortraitFirst,
                            effectsMode = model::effectsMode,
                            onEffectsMode = model::setEffectsMode,
                            effectsSupported = effectsSupported,
                            onSortMenu = onCancelAutoPlay,
                            onMenu = { scope.launch { drawer.open() } },
                            onRefresh = model::refresh,
                            onFlagAllFinished = model::flagAllFinished,
                            onDeleteAllFinished = model::deleteAllFinished,
                            onExit = onExit,
                            onBrightness = brightness::step,
                            onLongPress = onToolbarLongPress,
                            remoteConnected = remoteConnected(),
                        )
                    }
                    FolderPages(model, active, thumbnails)
                }
                if (!playButtonHidden && model.fileList(folder).isNotEmpty()) {
                    PlayButton(
                        onClick = { model.playSelected() },
                        onLongClick = onExit,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
        AnimatedVisibility(
            autoPlayBarState,
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            enter = slideInVertically(tween(AUTO_PLAY_BAR_SLIDE_MILLIS, easing = FastOutSlowInEasing)) { it },
            exit = slideOutVertically(tween(AUTO_PLAY_BAR_SLIDE_MILLIS, easing = FastOutSlowInEasing)) { it },
        ) {
            AutoPlayBar(autoPlayBar, onCancelAutoPlay)
        }
    }
}

// getFloatingActionButtonVisibility and updateFloatingActionButton: the play button goes as the bar comes, and comes
// back ANIMATION_DURATION after the bar's slide out ended
@Composable
private fun autoPlayBarHoldsPlayButton(bar: MutableTransitionState<Boolean>): Boolean {
    val barUp = bar.currentState || bar.targetState
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(barUp) {
        if (barUp) {
            held = true
        } else {
            delay(PLAY_BUTTON_RETURN_MILLIS)
            held = false
        }
    }
    return barUp || held
}

// MainActivity.autoPlay's snackbar: "Auto Play: <file name>" with Cancel, at the window's bottom over the list and the
// drawer, none of which a touch on it reaches, as SnackbarBaseLayout's consumeAllTouchListener
@Composable
private fun AutoPlayBar(name: String, onCancel: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(AUTO_PLAY_BAR_ELEVATION)
            .background(AUTO_PLAY_BAR_BACKGROUND)
            .pointerInput(Unit) {}
            .testTag(AUTO_PLAY_BAR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${stringResource(R.string.auto_play)} $name",
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 14.dp),
            color = TEXT_COLOR,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clickable(onClick = onCancel)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.auto_play_cancel).uppercase(),
                color = AUTO_PLAY_BAR_ACTION,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

// read with the records' changes and the folder's list, so each load, scan and page change redraws it, as K4 calls
// updateActionBar on each
@Composable
private fun subtitle(model: FolderListModel, totals: FolderTotals, folder: String): String {
    model.recordChanges
    model.fileList(folder)
    return listSubtitle(totals, folder, stringResource(R.string.list_subtitle))
}

// MainActivity.onKeyDown in the list: volume up removes the blank screen, or else plays the selected file, or raises
// the volume with Android's panel when there is none; volume down lowers it with the panel, but for a second press at 0
// (ListVolumeDown), which blanks the screen or closes M4 instead. Each press and repeat goes to onVolumeKey; the release
// is taken too. A media key's press goes to onMediaButton and its release to onMediaButtonRelease.
private fun listKey(
    event: KeyEvent,
    onMediaButton: (MediaButton, Int) -> Unit,
    onMediaButtonRelease: (MediaButton) -> Unit,
    onVolumeKey: (up: Boolean) -> Unit,
): Boolean {
    MEDIA_KEYS[event.key]?.let { button ->
        when (event.type) {
            KeyEventType.KeyDown -> onMediaButton(button, event.nativeKeyEvent.repeatCount)
            KeyEventType.KeyUp -> if (!event.nativeKeyEvent.isCanceled) onMediaButtonRelease(button)
        }
        return true
    }
    val up = when (event.key) {
        Key.VolumeUp -> true
        Key.VolumeDown -> false
        else -> return false
    }
    if (event.type == KeyEventType.KeyDown) onVolumeKey(up)
    return true
}

// the keys Android's PhoneFallbackEventHandler sends on to the media session
private val MEDIA_KEYS = mapOf(
    Key.MediaPlay to MediaButton.PLAY,
    Key.MediaPlayPause to MediaButton.PLAY_PAUSE,
    Key.HeadsetHook to MediaButton.PLAY_PAUSE,
    Key.MediaPause to MediaButton.PAUSE,
    Key.MediaStop to MediaButton.STOP,
    Key.MediaNext to MediaButton.NEXT,
    Key.MediaPrevious to MediaButton.PREVIOUS,
    Key.MediaFastForward to MediaButton.FAST_FORWARD,
    Key.MediaRewind to MediaButton.REWIND,
    Key.MediaRecord to MediaButton.RECORD,
    Key.MediaAudioTrack to MediaButton.AUDIO_TRACK,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderPages(model: FolderListModel, active: Boolean, thumbnails: ListThumbnails) {
    val folders = model.folders
    if (folders.isEmpty()) {
        return
    }
    key(folders) {
        val count = folders.size
        val pagerState = rememberPagerState(
            initialPage = FolderPager.getPageInSameLap(FolderPager.getStartPage(count), model.folderIndex, count),
        ) { FolderPager.getPageCount(count) }
        val snap = PagerDefaults.flingBehavior(pagerState)
        val swipe = remember(pagerState, snap) {
            FolderSwipe(pagerState, snap) { page ->
                val index = FolderPager.toFolderIndex(page, count)
                if (index != model.folderIndex) model.selectFolder(index)
            }
        }
        LaunchedEffect(swipe) {
            swipe.followDrags()
        }
        LaunchedEffect(swipe) {
            snapshotFlow { pagerState.settledPage }.drop(1).collect { page ->
                if (!swipe.dragging) swipe.select(page)
            }
        }
        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.isScrollInProgress }.drop(1).collect { scrolling ->
                if (!scrolling) model.pageScrollEnded()
            }
        }
        val pullState = rememberPullToRefreshState()
        val isRefreshing = model.refreshing
        Box(
            Modifier
                .fillMaxSize()
                .pullToRefresh(
                    isRefreshing = isRefreshing,
                    state = pullState,
                    enabled = !pagerState.isScrollInProgress,
                    threshold = PULL_REFRESH_THRESHOLD,
                    onRefresh = model::pullRefresh,
                ),
        ) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize(), flingBehavior = swipe) { page ->
                FolderPage(model, folders[FolderPager.toFolderIndex(page, count)], active, thumbnails)
            }
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .testTag(REFRESH_INDICATOR_TAG)
                    .semantics { refreshing = isRefreshing },
                containerColor = SPINNER_BACKGROUND,
                color = SPINNER_COLOR,
                maxDistance = PULL_REFRESH_INDICATOR_DISTANCE,
            )
        }
    }
}

// K4's ViewPager.onPageSelected: a drag of the pages selects the page its fling settles to on touch-up, read as
// targetPage once the pages first move, as the snap sets it on its first frame, before they move; a fling that never
// moves them selects its page at its end. From a drag's start to its fling's end, settled pages are the fling's; a fling
// cut short by a scroll other than the next drag ends there.
private class FolderSwipe(
    private val pager: PagerState,
    private val snap: TargetedFlingBehavior,
    val select: (page: Int) -> Unit,
) : TargetedFlingBehavior {
    var dragging = false
        private set
    private var drags = 0

    suspend fun followDrags() {
        pager.interactionSource.interactions.collectLatest { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    drags++
                    dragging = true
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    val released = pager.currentPage to pager.currentPageOffsetFraction
                    snapshotFlow { pager.currentPage to pager.currentPageOffsetFraction }.first { it != released }
                    if (dragging) select(pager.targetPage)
                }
            }
        }
    }

    override suspend fun ScrollScope.performFling(initialVelocity: Float, onRemainingDistanceUpdated: (Float) -> Unit): Float {
        val drag = drags
        val velocityLeft = try {
            with(snap) { performFling(initialVelocity, onRemainingDistanceUpdated) }
        } catch (e: CancellationException) {
            if (drags == drag) dragging = false
            throw e
        }
        dragging = false
        select(pager.currentPage)
        return velocityLeft
    }
}

// K4's fab_play (app_bar_main.xml): a 96 dp round button with a 48 dp play icon at the bottom right, 172 dp from the
// right and 32 dp from the bottom, with Material's light ring at its edge, at Material's 6 dp elevation that rises to
// 12 dp while pressed; a long press exits
@Composable
private fun PlayButton(onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val elevation by animateDpAsState(
        if (pressed) PLAY_BUTTON_PRESSED_ELEVATION else PLAY_BUTTON_ELEVATION,
        tween(PLAY_BUTTON_ELEVATION_MILLIS, easing = FastOutLinearInEasing),
        label = "play button elevation",
    )
    Box(
        modifier
            .padding(end = 172.dp, bottom = 32.dp)
            .size(96.dp)
            .shadow(elevation, CircleShape)
            .background(PLAY_BUTTON_BACKGROUND, CircleShape)
            .floatingButtonBorder()
            .combinedClickable(
                interactionSource = interactions,
                indication = LocalIndication.current,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .testTag(PLAY_BUTTON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.fab_play),
            contentDescription = stringResource(R.string.media_play),
            modifier = Modifier.size(48.dp),
        )
    }
}

@Composable
private fun FolderPage(model: FolderListModel, folder: String, active: Boolean, thumbnails: ListThumbnails) {
    val files = model.fileList(folder)
    val highlight = model.highlight(folder)
    val selecting = model.selecting && folder == model.currentFolder
    val listState = rememberLazyListState()
    val scrollRequest = model.scrollRequest(folder)
    val requestOnEntry = remember { scrollRequest.count }
    var scrolledFor by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current.density
    val glides = rememberCoroutineScope()
    LaunchedEffect(scrollRequest) {
        val count = scrollRequest.count
        if (count > scrolledFor) {
            val index = files.indexOf(highlight)
            val layout = if (index >= 0) laidOut(listState, files.size) else null
            val smooth = scrollRequest.smooth && count > requestOnEntry
            val glide = layout?.let { scrollToSelection(listState, it, index, files.size, smooth, density) }
            if (glide == null) {
                scrolledFor = count
                return@LaunchedEffect
            }
            glides.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    glide()
                } catch (interrupted: CancellationException) {
                    ensureActive()
                }
                scrolledFor = maxOf(scrolledFor, count)
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(FOLDER_PAGE_TAG),
    ) {
        items(files, key = { it }) { url ->
            Column {
                val background = when {
                    selecting -> if (url in model.selection) MULTI_SELECTION_BACKGROUND else APP_BACKGROUND
                    url == highlight -> SELECTION_BACKGROUND
                    else -> APP_BACKGROUND
                }
                val item = model.record(url)
                FileRow(
                    item,
                    thumbnail = if (thumbnails.enabled() && ThumbnailRules.isSupported(item)) thumbnails.loader else null,
                    highlighted = url == highlight,
                    background = background,
                    onClick = { model.tap(folder, url) },
                    onLongClick = { if (active) model.longPress(folder, url) },
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(LIST_DIVIDER),
                )
            }
        }
    }
}

private suspend fun laidOut(listState: LazyListState, size: Int): LazyListLayoutInfo =
    snapshotFlow { listState.layoutInfo }.first { it.totalItemsCount == size && it.visibleItemsInfo.isNotEmpty() }

// FileItemsFragment.setSelectedItem's scroll, from the rows wholly on screen; smooth, it gives the glide that brings
// the row to the middle as smoothScrollToCenter, on DecelerateInterpolator(2)'s curve
private suspend fun scrollToSelection(
    listState: LazyListState,
    layout: LazyListLayoutInfo,
    index: Int,
    size: Int,
    smooth: Boolean,
    density: Float,
): (suspend () -> Unit)? {
    val whole = layout.visibleItemsInfo.filter {
        it.offset >= layout.viewportStartOffset && it.offset + it.size <= layout.viewportEndOffset
    }
    val scroll = ListRules.scrollToSelection(index, whole.firstOrNull()?.index ?: -1, whole.lastOrNull()?.index ?: -1, size)
        ?: return null
    if (smooth) {
        val first = whole.first()
        val dy = ListRules.scrollToCenter(first.offset, first.index, index, first.size, layout.viewportSize.height)
        val millis = ListRules.smoothScrollMillis(abs(dy) / density)
        return {
            withContext(SMOOTH_SCROLL_UNSCALED) {
                listState.animateScrollBy(dy.toFloat(), tween(millis, easing = SMOOTH_SCROLL_EASING))
            }
        }
    }
    listState.scrollToItem(scroll.index)
    if (scroll.atBottom) {
        val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == scroll.index } ?: return null
        listState.scrollBy((row.offset + row.size - listState.layoutInfo.viewportEndOffset).toFloat())
    }
    return null
}

// FileItemRecyclerViewAdapter's row (fragment_fileitem.xml): the name, then size over position and duration, then the
// thumbnail from the loader thumbnail gives, when it gives one, then the progress icon; error rows in red, the highlighted row in yellow; the background is the highlighted row's lighter one
// outside selection mode, and the selected rows' lighter still in it
@Composable
private fun FileRow(
    item: FileItem,
    thumbnail: (() -> ThumbnailLoader)?,
    highlighted: Boolean,
    background: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val textColor = when {
        item.error -> TEXT_ERROR_COLOR
        highlighted -> TEXT_SELECTION_COLOR
        else -> TEXT_COLOR
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(background)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .testTag(item.url),
        horizontalArrangement = Arrangement.Start,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                LibraryText.formatFileName(item.url),
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                style = TextStyle(color = textColor, fontSize = 18.sp, platformStyle = TEXT_VIEW_PADDING),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.MiddleEllipsis,
            )
            // K4's date line under the name, left empty since K4 stopped filling it, still sets the row's height
            Text(
                "",
                modifier = Modifier.padding(start = 4.dp),
                style = TextStyle(fontSize = 14.sp, platformStyle = TEXT_VIEW_PADDING),
                maxLines = 1,
            )
        }
        Text(
            formatInfo(item),
            modifier = Modifier.padding(start = 6.dp, end = 4.dp, top = 4.dp),
            style = TextStyle(color = textColor, fontSize = 14.sp, textAlign = TextAlign.End, platformStyle = TEXT_VIEW_PADDING),
        )
        if (thumbnail != null) {
            Thumbnail(item, thumbnail, Modifier.align(Alignment.CenterVertically))
        }
        Image(
            painterResource(progressDrawable(LibraryText.progressIcon(item))),
            contentDescription = stringResource(R.string.progress),
            modifier = Modifier
                .align(Alignment.CenterVertically)
                .size(20.dp)
                .padding(4.dp),
        )
    }
}

/**
 * K4's ThumbnailLoader switch and loader for the rows: a .m4, .mp4 or .mkv row shows its thumbnail while enabled, which
 * is read each time the row is drawn, as K4's bind read TimeProfile.thumbnailsEnabled; loader is asked only then.
 * Below Android 11 it is never enabled, so the rows look as with thumbnails off and the loader is never made.
 */
class ListThumbnails(
    private val quietMode: () -> Boolean,
    val loader: () -> ThumbnailLoader,
    private val sdk: Int = Build.VERSION.SDK_INT,
) {
    fun enabled(): Boolean = ThumbnailRules.isSupportedOn(sdk) && quietMode()
}

// ThumbnailLoader.bind's visible view: the box stays empty until the file's duration is read and while it has an
// error, else it asks the loader once per frame (ThumbnailRules.cacheKey, K4's tag), clearing the image for a new one,
// and cancels when the frame changes or the row goes
@Composable
private fun Thumbnail(item: FileItem, loader: () -> ThumbnailLoader, modifier: Modifier) {
    val key = if (ThumbnailRules.canLoad(item)) ThumbnailRules.cacheKey(item) else null
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    val width = with(LocalDensity.current) { THUMBNAIL_WIDTH.roundToPx() }
    val description = stringResource(R.string.thumbnail)
    DisposableEffect(key, width) {
        bitmap = null
        val request = key?.let { loader().request(item, width) { frame -> bitmap = frame.asImageBitmap() } }
        onDispose { request?.cancel() }
    }
    Box(
        modifier
            .padding(start = 4.dp)
            .size(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
            .semantics { contentDescription = description },
    ) {
        bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

// FileItemRecyclerViewAdapter.formatInfo: "↱ " first for a rotated or portrait file (DataStore.isRotatedVideo), then
// the size over the position and duration
internal fun formatInfo(item: FileItem): String =
    (if (item.rotated) OverlayText.ROTATED_MARK else "") + LibraryText.formatFileSize(item.fileSize) + "\n" +
        LibraryText.formatTime(item.position, false, " ") + LibraryText.formatTime(item.duration)

private fun progressDrawable(icon: ProgressIcon): Int = when (icon) {
    ProgressIcon.NOT_STARTED -> R.drawable.ic_progress_0
    ProgressIcon.STARTED -> R.drawable.ic_progress_1
    ProgressIcon.QUARTER -> R.drawable.ic_progress_25
    ProgressIcon.HALF -> R.drawable.ic_progress_50
    ProgressIcon.THREE_QUARTERS -> R.drawable.ic_progress_75
    ProgressIcon.FINISHED -> R.drawable.ic_progress_100
}
