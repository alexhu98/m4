package com.prettygoodcomputing.m4.list

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode

const val SORT_POPUP_TAG = "sort-popup"
const val EFFECTS_POPUP_TAG = "effects-popup"

// K4's android:itemBackground (menu_background_color), which fills each item and so the whole popup, and colorAccent, the
// checked box, the same #AAAAAA as textColorSecondary, the unchecked box's frame
private val ITEM_BACKGROUND = Color(0xFF222222)
private val CHECK_COLOR = Color(0xFFAAAAAA)

// the popup's own background behind the submenu's header, measured on K4 on the API 36 emulator
private val HEADER_BACKGROUND = Color(0xFF303030)

private const val DISABLED_ALPHA = 0.5f

private val SORT_ITEMS = listOf(
    SortBy.NAME to R.string.action_sort_by_name,
    SortBy.DATE to R.string.action_sort_by_date,
    SortBy.SIZE to R.string.action_sort_by_size,
    SortBy.DURATION to R.string.action_sort_by_duration,
)

private val EFFECTS_ITEMS = listOf(
    EffectsMode.OFF to R.string.action_audio_effects_off,
    EffectsMode.NORMALIZE to R.string.action_audio_effects_normalize,
    EffectsMode.LOUD to R.string.action_audio_effects_loud,
)

/**
 * K4's sort popup (MainActivity.openSortMenu, menu_sort.xml) under the toolbar's Sort: Show Portrait Videos First,
 * always checkable and so always showing its box, ticked while the folder shows portrait files first, then Sort by
 * Name, Date, Size and Duration, where only the folder's current order is checkable and so shows its ticked box
 * (checkSortOptionsMenu), then Audio Effects with its submenu arrow, enabled only where the effect runs
 * (AudioEffects.isSupported) and its text and arrow at half alpha elsewhere. A pick dismisses it, as a PopupMenu does,
 * and so do a tap outside and Back. Audio Effects puts the submenu in its place under the same anchor, as AppCompat's
 * StandardMenuPopup on a phone: its "Audio Effects" header, then Off, Normalize and Loud, each with its radio button,
 * the folder's mode selected; a pick dismisses it, and a tap outside and Back dismiss it without going back.
 * AppCompat's dark popup menu: items 48 dp high and at least 196 dp wide, 16 sp white text 16 dp in, the box or radio
 * button 16 dp from the end, each on K4's #222222 item background, with nothing above or below them; the header shows
 * the popup's own background.
 */
@Composable
internal fun SortPopup(
    current: SortBy,
    portraitFirst: Boolean,
    effectsMode: EffectsMode,
    effectsSupported: Boolean,
    onSort: (SortBy) -> Unit,
    onPortraitFirst: () -> Unit,
    onEffectsMode: (EffectsMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var effects by remember { mutableStateOf(false) }
    Popup(popupPositionProvider = DropDownPosition, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        if (effects) {
            PopupColumn(EFFECTS_POPUP_TAG) {
                EffectsHeader(stringResource(R.string.action_audio_effects))
                Column(Modifier.selectableGroup()) {
                    EFFECTS_ITEMS.forEach { (mode, text) ->
                        EffectsItem(stringResource(text), selected = mode == effectsMode) {
                            onDismiss()
                            onEffectsMode(mode)
                        }
                    }
                }
            }
        } else {
            PopupColumn(SORT_POPUP_TAG) {
                PortraitFirstItem(stringResource(R.string.action_show_portrait_videos_first), portraitFirst) {
                    onDismiss()
                    onPortraitFirst()
                }
                SORT_ITEMS.forEach { (sort, text) ->
                    SortItem(stringResource(text), checked = sort == current) {
                        onDismiss()
                        onSort(sort)
                    }
                }
                PopupItem(
                    stringResource(R.string.action_audio_effects),
                    Modifier.clickable(enabled = effectsSupported, interactionSource = null, indication = null) {
                        effects = true
                    },
                    enabled = effectsSupported,
                ) {
                    SubmenuArrow(enabled = effectsSupported)
                }
            }
        }
    }
}

private val POPUP_SHAPE = RoundedCornerShape(2.dp)

@Composable
private fun PopupColumn(tag: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .shadow(8.dp, POPUP_SHAPE, clip = false)
            .background(ITEM_BACKGROUND)
            .width(IntrinsicSize.Max)
            .widthIn(min = 196.dp)
            .testTag(tag),
    ) {
        content()
    }
}

@Composable
private fun SortItem(text: String, checked: Boolean, onClick: () -> Unit) {
    PopupItem(text, Modifier.selectable(selected = checked, interactionSource = null, indication = null, onClick = onClick)) {
        if (checked) CheckBox(true)
    }
}

@Composable
private fun PortraitFirstItem(text: String, checked: Boolean, onClick: () -> Unit) {
    PopupItem(text, Modifier.toggleable(value = checked, interactionSource = null, indication = null, onValueChange = { onClick() })) {
        CheckBox(checked)
    }
}

@Composable
private fun EffectsItem(text: String, selected: Boolean, onClick: () -> Unit) {
    PopupItem(
        text,
        Modifier.selectable(selected = selected, interactionSource = null, indication = null, role = Role.RadioButton, onClick = onClick),
    ) {
        RadioMark(selected)
    }
}

// abc_popup_menu_header_item_layout.xml: the submenu's title 16 dp in on a 48 dp row, TextAppearance.AppCompat.Widget.
// PopupMenu.Header's 14 sp medium in K4's android:textColor, on the popup's background, as no itemBackground fills it
@Composable
private fun EffectsHeader(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(HEADER_BACKGROUND)
            .padding(start = 16.dp, end = 16.dp)
            .semantics { heading() },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text,
            style = TextStyle(color = TEXT_COLOR, fontSize = 14.sp, fontWeight = FontWeight.Medium, platformStyle = TEXT_VIEW_PADDING),
            maxLines = 1,
            softWrap = false,
        )
    }
}

// abc_popup_menu_item_layout.xml: the title 16 dp in, then the item's mark, 16 dp from the end: the check box or radio
// button of a checkable item, its frame in colorControlNormal (K4's textColorSecondary) when unticked, or the submenu
// arrow; no press feedback, as K4's opaque item background covers the list's selector
@Composable
private fun PopupItem(text: String, action: Modifier, enabled: Boolean = true, mark: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .then(action)
            .padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = TextStyle(color = enabledColor(TEXT_COLOR, enabled), fontSize = 16.sp, platformStyle = TEXT_VIEW_PADDING),
            maxLines = 1,
            softWrap = false,
        )
        mark()
    }
}

@Composable
private fun CheckBox(checked: Boolean) {
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = CHECK_COLOR,
                    uncheckedColor = CHECK_COLOR,
                    checkmarkColor = ITEM_BACKGROUND,
                ),
            )
        }
    }
}

// the platform's Material radio button where the check box sits: a 20 dp ring with a 2 dp stroke, and a 10 dp dot when
// selected, both in colorAccent and colorControlNormal, K4's #AAAAAA
@Composable
private fun RadioMark(selected: Boolean) {
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            drawCircle(CHECK_COLOR, radius = 9.dp.toPx(), style = Stroke(2.dp.toPx()))
            if (selected) {
                drawCircle(CHECK_COLOR, radius = 5.dp.toPx())
            }
        }
    }
}

// abc_ic_arrow_drop_right_black_24dp at 8 dp after the title, tinted colorControlNormal, mirrored right to left
@Composable
private fun SubmenuArrow(enabled: Boolean) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.padding(start = 8.dp).size(24.dp)) {
        val unit = size.width / 24f
        scale(if (rtl) -1f else 1f, 1f) {
            drawPath(
                Path().apply {
                    moveTo(10 * unit, 7 * unit)
                    lineTo(15 * unit, 12 * unit)
                    lineTo(10 * unit, 17 * unit)
                    close()
                },
                enabledColor(CHECK_COLOR, enabled),
            )
        }
    }
}

private fun enabledColor(color: Color, enabled: Boolean) = if (enabled) color else color.copy(alpha = DISABLED_ALPHA)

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
