package com.prettygoodcomputing.m4.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.library.SortBy

const val SORT_POPUP_TAG = "sort-popup"

// K4's android:itemBackground (menu_background_color), which fills each item and so the whole popup, and colorAccent, the
// checked box
private val ITEM_BACKGROUND = Color(0xFF222222)
private val CHECK_COLOR = Color(0xFFAAAAAA)

private val SORT_ITEMS = listOf(
    SortBy.NAME to R.string.action_sort_by_name,
    SortBy.DATE to R.string.action_sort_by_date,
    SortBy.SIZE to R.string.action_sort_by_size,
    SortBy.DURATION to R.string.action_sort_by_duration,
)

/**
 * K4's sort popup (MainActivity.openSortMenu, menu_sort.xml) under the toolbar's Sort: Sort by Name, Date, Size and
 * Duration, where only the folder's current order is checkable and so shows its ticked box (checkSortOptionsMenu). A
 * pick dismisses it, as a PopupMenu does, and so do a tap outside and Back. AppCompat's dark popup menu: items 48 dp
 * high and at least 196 dp wide, 16 sp white text 16 dp in, the box 16 dp from the end, each on K4's #222222 item
 * background, with nothing above or below them. Portrait first (row 55) and the audio effects submenu (row 58) are
 * later rows.
 */
@Composable
internal fun SortPopup(current: SortBy, onSort: (SortBy) -> Unit, onDismiss: () -> Unit) {
    Popup(popupPositionProvider = DropDownPosition, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier
                .shadow(8.dp, POPUP_SHAPE, clip = false)
                .background(ITEM_BACKGROUND)
                .width(IntrinsicSize.Max)
                .widthIn(min = 196.dp)
                .testTag(SORT_POPUP_TAG),
        ) {
            SORT_ITEMS.forEach { (sort, text) ->
                SortItem(stringResource(text), checked = sort == current) {
                    onDismiss()
                    onSort(sort)
                }
            }
        }
    }
}

private val POPUP_SHAPE = RoundedCornerShape(2.dp)

// abc_popup_menu_item_layout.xml: the title 16 dp in, then the check box for a checkable item, 16 dp from the end; no
// press feedback, as K4's opaque item background covers the list's selector
@Composable
private fun SortItem(text: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .selectable(selected = checked, interactionSource = null, indication = null, onClick = onClick)
            .padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = TextStyle(color = TEXT_COLOR, fontSize = 16.sp, platformStyle = TEXT_VIEW_PADDING),
            maxLines = 1,
            softWrap = false,
        )
        if (checked) {
            Box(Modifier.padding(start = 16.dp).size(32.dp), contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    Checkbox(
                        checked = true,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(checkedColor = CHECK_COLOR, checkmarkColor = ITEM_BACKGROUND),
                    )
                }
            }
        }
    }
}

// a PopupWindow's drop-down: under the anchor from its start edge, moved to stay on screen, or above the anchor when
// there's more room there than below
private object DropDownPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val start = when (layoutDirection) {
            LayoutDirection.Ltr -> anchorBounds.left
            LayoutDirection.Rtl -> anchorBounds.right - popupContentSize.width
        }
        val x = start.coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val below = windowSize.height - anchorBounds.bottom
        val y = when {
            popupContentSize.height <= below || below >= anchorBounds.top -> anchorBounds.bottom
            else -> (anchorBounds.top - popupContentSize.height).coerceAtLeast(0)
        }
        return IntOffset(x, y)
    }
}
