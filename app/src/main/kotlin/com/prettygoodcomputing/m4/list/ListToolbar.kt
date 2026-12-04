package com.prettygoodcomputing.m4.list

import android.content.Context
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.foundation.Image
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
import com.prettygoodcomputing.m4.core.store.FolderTotals

const val LIST_TITLE_TAG = "list-title"
const val LIST_SUBTITLE_TAG = "list-subtitle"
const val TOOLBAR_TAP_TAG = "toolbar-tap"
const val REFRESH_BUTTON_TAG = "refresh-button"

// ThemeOverlay.AppCompat.Dark's textColorSecondary, K4's toolbar subtitle
private val SUBTITLE_COLOR = Color(0xB3FFFFFF)

/**
 * MainActivity.updateActionBarImpl's subtitle: "finished / total" (or the total when none is finished), the folder's
 * size and the volume's free space, each only when above 0; a no-break space when there is none, so the title keeps
 * its place. Row 314's Remote glyph after it is Phase 6.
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
    return parts.joinToString(", ").ifEmpty { "\u00A0" }
}

/**
 * K4's AppCompat toolbar in landscape (app_bar_main.xml, menu_main.xml): 48 dp high, the title (14 dp, medium) over the
 * subtitle (12 dp), 16 dp in, and Refresh as a 48 dp action at the end. A single tap anywhere but the action closes M4
 * (MainActivity.ActionBarGestureListener); its long press (row 27) and swipe (row 28) are later rows. Sort is step 18's,
 * Flag All Finished and Delete All Finished are Phase 3's.
 */
@Composable
internal fun ListToolbar(title: String, subtitle: String, onRefresh: () -> Unit, onExit: () -> Unit) {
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
                .weight(1f)
                .fillMaxHeight()
                .toolbarTaps(onExit)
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
                Text(
                    subtitle,
                    modifier = Modifier.testTag(LIST_SUBTITLE_TAG),
                    style = TextStyle(
                        color = SUBTITLE_COLOR,
                        fontSize = with(density) { 12.dp.toSp() },
                        platformStyle = TEXT_VIEW_PADDING,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            Modifier
                .size(48.dp)
                .clickable(
                    interactionSource = null,
                    indication = ripple(bounded = false),
                    role = Role.Button,
                    onClick = onRefresh,
                )
                .testTag(REFRESH_BUTTON_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(android.R.drawable.stat_notify_sync),
                contentDescription = stringResource(R.string.action_refresh),
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.toolbarTaps(onTap: () -> Unit): Modifier {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onTap)
    val taps = remember(context) { ToolbarTaps(context) { tap.value() } }
    DisposableEffect(taps) { onDispose(taps::cancel) }
    return pointerInteropFilter { taps.onTouch(it) }
}

// Android's GestureDetector, as K4's toolbar touch listener: a tap counts once no double tap can follow it, and a long
// press or a swipe is no tap
private class ToolbarTaps(context: Context, private val onTap: () -> Unit) : GestureDetector.SimpleOnGestureListener() {
    private val detector = GestureDetector(context, this)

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
}
