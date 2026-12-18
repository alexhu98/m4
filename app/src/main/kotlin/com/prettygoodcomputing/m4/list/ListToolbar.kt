package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.player.AudioEffects
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.player.PlayerGestures
import com.prettygoodcomputing.m4.core.store.FolderTotals

const val LIST_TITLE_TAG = "list-title"
const val LIST_SUBTITLE_TAG = "list-subtitle"
const val TOOLBAR_TAP_TAG = "toolbar-tap"
const val REFRESH_BUTTON_TAG = "refresh-button"
const val SORT_BUTTON_TAG = "sort-button"
const val FLAG_ALL_FINISHED_TAG = "flag-all-finished"
const val DELETE_ALL_FINISHED_TAG = "delete-all-finished"
const val MENU_BUTTON_TAG = "menu-button"
const val REMOTE_INDICATOR_TAG = "remote-indicator"

// ThemeOverlay.AppCompat.Dark's textColorSecondary, K4's toolbar subtitle
private val SUBTITLE_COLOR = Color(0xB3FFFFFF)

/**
 * MainActivity.updateActionBarImpl's subtitle: "finished / total" (or the total when none is finished), the folder's
 * size and the volume's free space, each only when above 0; a no-break space when there is none, so the title keeps
 * its place.
 */
fun listSubtitle(totals: FolderTotals, folder: String, freeFormat: String): String {
    val parts = mutableListOf<String>()
    if (folder.isNotEmpty()) {
        val numberOfFiles = totals.numberOfFiles(folder)
        val numberOfFinishedFiles = totals.numberOfFinishedFiles(folder)
        val folderSize = totals.folderSize(folder)
        val freeSize = totals.freeSpace(folder)
        if (numberOfFiles > 0) {
            parts += if (numberOfFinishedFiles > 0) "$numberOfFinishedFiles / $numberOfFiles" else numberOfFiles.toString()
        }
        if (folderSize > 0) {
            parts += LibraryText.formatFolderSize(folderSize)
        }
        if (freeSize > 0) {
            parts += freeFormat.format(LibraryText.formatFolderSize(freeSize))
        }
    }
    return parts.joinToString(", ").ifEmpty { NO_SUBTITLE }
}

private const val NO_SUBTITLE = "\u00A0"

/**
 * K4's AppCompat toolbar in landscape (app_bar_main.xml, menu_main.xml): 48 dp high, the drawer's icon in a 56 dp
 * navigation button at the start, the title (14 dp, medium) over the subtitle (12 dp) at 72 dp
 * (contentInsetStartWithNavigation), the subtitle followed by K4 Remote's glyph while a remote is connected and the
 * subtitle has its text (row 314), then Sort, Flag All Finished, Refresh and Delete All Finished as 48 dp actions at
 * the end, in K4's menu order, Sort calling onSortMenu as it opens its popup; Flag All Finished hides for a folder
 * whose name starts with "z" (MainActivity.updateActionBarImpl). A single tap anywhere but the icon and the actions
 * closes M4, a swipe right or left steps the brightness up or down and a long press calls onLongPress
 * (MainActivity.ActionBarGestureListener).
 */
@Composable
internal fun ListToolbar(
    title: String,
    subtitle: String,
    sortBy: () -> SortBy,
    onSort: (SortBy) -> Unit,
    portraitFirst: () -> Boolean,
    onPortraitFirst: () -> Unit,
    effectsMode: () -> EffectsMode = { EffectsMode.OFF },
    onEffectsMode: (EffectsMode) -> Unit = {},
    effectsSupported: Boolean = AudioEffects.isSupported(),
    onSortMenu: () -> Unit = {},
    onMenu: () -> Unit,
    onRefresh: () -> Unit,
    onFlagAllFinished: () -> Unit,
    onDeleteAllFinished: () -> Unit,
    onExit: () -> Unit,
    onBrightness: (brighter: Boolean) -> Unit,
    onLongPress: () -> Unit = {},
    remoteConnected: Boolean = false,
) {
    val density = LocalDensity.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(TOOLBAR_BACKGROUND),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(56.dp)
                .fillMaxHeight()
                .clickable(
                    interactionSource = null,
                    indication = ripple(bounded = false),
                    role = Role.Button,
                    onClick = onMenu,
                )
                .testTag(MENU_BUTTON_TAG),
            contentAlignment = Alignment.Center,
        ) {
            DrawerIcon(stringResource(R.string.navigation_drawer_open))
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .toolbarTaps(onExit, onBrightness, onLongPress)
                .testTag(TOOLBAR_TAP_TAG)
                .padding(start = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Column {
                Text(
                    title,
                    modifier = Modifier.testTag(LIST_TITLE_TAG),
                    style = TextStyle(
                        color = TEXT_COLOR,
                        fontSize = with(density) { 14.dp.toSp() },
                        fontWeight = FontWeight.Medium,
                        platformStyle = TEXT_VIEW_PADDING,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Subtitle(subtitle, remoteConnected && subtitle != NO_SUBTITLE)
            }
        }
        var sorting by remember { mutableStateOf(false) }
        Box {
            ToolbarAction(painterResource(R.drawable.ic_menu_sort), stringResource(R.string.action_sort), SORT_BUTTON_TAG) {
                onSortMenu()
                sorting = true
            }
            if (sorting) {
                SortPopup(
                    sortBy(),
                    portraitFirst(),
                    effectsMode(),
                    effectsSupported,
                    onSort,
                    onPortraitFirst,
                    onEffectsMode,
                    onDismiss = { sorting = false },
                )
            }
        }
        if (!title.startsWith("z")) {
            ToolbarAction(
                painterResource(R.drawable.ic_menu_flag),
                stringResource(R.string.action_flag_all_finished),
                FLAG_ALL_FINISHED_TAG,
                onFlagAllFinished,
            )
        }
        ToolbarAction(painterResource(android.R.drawable.stat_notify_sync), stringResource(R.string.action_refresh), REFRESH_BUTTON_TAG, onRefresh)
        ToolbarAction(
            painterResource(R.drawable.ic_menu_delete),
            stringResource(R.string.action_delete_all_finished),
            DELETE_ALL_FINISHED_TAG,
            onDeleteAllFinished,
        )
    }
}

// 12 dp in K4's 70% white; with the remote's glyph, K4's RemoteIndicator.Span appended: a space then the glyph, as tall
// as the capitals of the default typeface's paint, its bottom on the baseline
@Composable
private fun Subtitle(subtitle: String, remoteGlyph: Boolean) {
    val density = LocalDensity.current
    val fontSize = with(density) { 12.dp.toSp() }
    val style = TextStyle(color = SUBTITLE_COLOR, fontSize = fontSize, platformStyle = TEXT_VIEW_PADDING)
    if (!remoteGlyph) {
        Text(subtitle, Modifier.testTag(LIST_SUBTITLE_TAG), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val textSize = with(density) { fontSize.toPx() }
    val paint = remember(textSize) {
        Paint().apply {
            this.textSize = textSize
            typeface = Typeface.DEFAULT
        }
    }
    val space = paint.measureText(" ")
    val glyphHeight = RemoteIndicator.capHeight(paint)
    val placeholder = with(density) {
        Placeholder((space + RemoteIndicator.width(glyphHeight)).toSp(), glyphHeight.toSp(), PlaceholderVerticalAlign.AboveBaseline)
    }
    val glyph = InlineTextContent(placeholder) {
        Canvas(Modifier.fillMaxSize().testTag(REMOTE_INDICATOR_TAG)) {
            with(RemoteIndicator) { drawGlyph(space, size.height, size.height, SUBTITLE_COLOR) }
        }
    }
    Text(
        buildAnnotatedString {
            append(subtitle)
            appendInlineContent(REMOTE_INDICATOR_TAG, " ")
        },
        Modifier.testTag(LIST_SUBTITLE_TAG),
        style = style,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        inlineContent = mapOf(REMOTE_INDICATOR_TAG to glyph),
    )
}

// a 48 dp action button with its 24 dp icon and a borderless ripple
@Composable
private fun ToolbarAction(icon: Painter, description: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clickable(
                interactionSource = null,
                indication = ripple(bounded = false),
                role = Role.Button,
                onClick = onClick,
            )
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Image(icon, contentDescription = description, modifier = Modifier.size(24.dp))
    }
}

// ActionBarDrawerToggle's DrawerArrowDrawable with the drawer closed, in the dark action bar's colorControlNormal:
// three 18 dp bars 2 dp thick and 3 dp apart in a 24 dp square, the middle one on the square's centre line as its
// draw() rounds it
@Composable
private fun DrawerIcon(description: String) {
    Canvas(
        Modifier
            .size(24.dp)
            .semantics { contentDescription = description },
    ) {
        val thickness = 2.dp.toPx()
        val gap = 3.dp.toPx()
        val length = 18.dp.toPx()
        val remainingSpace = (size.height - thickness * 3 - gap * 2).toInt()
        val middle = (remainingSpace / 4) * 2 + thickness * 1.5f + gap
        val left = size.width / 2 - length / 2
        for (bar in -1..1) {
            val y = middle + bar * (gap + thickness)
            drawLine(TEXT_COLOR, Offset(left, y), Offset(left + length, y), thickness, StrokeCap.Butt)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.toolbarTaps(onTap: () -> Unit, onSwipe: (brighter: Boolean) -> Unit, onLongPress: () -> Unit): Modifier {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onTap)
    val swipe = rememberUpdatedState(onSwipe)
    val longPress = rememberUpdatedState(onLongPress)
    val taps = remember(context) { ToolbarTaps(context, { tap.value() }, { swipe.value(it) }, { longPress.value() }) }
    DisposableEffect(taps) { onDispose(taps::cancel) }
    return pointerInteropFilter { taps.onTouch(it) }
}

// Android's GestureDetector, as K4's toolbar touch listener: a tap counts once no double tap can follow it, and a long
// press or a swipe is no tap; a fling more than 48 dp sideways is a swipe, brighter to the right
private class ToolbarTaps(
    context: Context,
    private val onTap: () -> Unit,
    private val onSwipe: (brighter: Boolean) -> Unit,
    private val onHold: () -> Unit,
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

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        onTap()
        return true
    }

    override fun onLongPress(e: MotionEvent) = onHold()

    override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
        if (e1 == null) return false
        if (gestures.isToolbarSwipe(e1.x, e2.x)) onSwipe(e1.x < e2.x)
        return true
    }
}
