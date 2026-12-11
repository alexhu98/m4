package com.prettygoodcomputing.m4.list

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prettygoodcomputing.m4.R
import kotlin.math.abs
import kotlinx.coroutines.launch

const val DRAWER_TAG = "list-drawer"

// DrawerLayout's DEFAULT_SCRIM_COLOR
private val DRAWER_SCRIM = Color(0x99000000)

// Theme.Material's list_divider_material: colorForeground at list_divider_opacity_material, 1 dp
private val DRAWER_DIVIDER = Color(0x1FFFFFFF)

// NavigationView's design_navigation_max_width, which its wrap_content width comes to
private val DRAWER_WIDTH = 280.dp

// ViewDragHelper's EDGE_SIZE, where DrawerLayout catches a swipe that opens the drawer
private val DRAWER_EDGE = 20.dp

/**
 * K4's navigation drawer (activity_main.xml's NavigationView, MainActivity.initializeNavigationDrawer): a black sheet
 * 280 dp wide from the left under DrawerLayout's scrim, Folders and Settings at the top and Exit at the bottom, each
 * closing the drawer once it acts. K4's list lays out beside a display cutout or bar at the start, so its sheet starts
 * after it; M4's reaches under it, so it is that much wider, its items in the same place. The toolbar's icon or a
 * swipe from the left edge opens it; a tap on the scrim, a swipe back or Back closes it. While it is closed, swipes
 * elsewhere go to the pages.
 */
@Composable
internal fun ListDrawer(
    state: DrawerState,
    onFolders: () -> Unit,
    onSettings: () -> Unit,
    onExitApp: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val direction = LocalLayoutDirection.current
    val density = LocalDensity.current
    val navigationBars = WindowInsets.navigationBars
    val edgeInset = when (direction) {
        LayoutDirection.Ltr -> navigationBars.getLeft(density, direction)
        LayoutDirection.Rtl -> navigationBars.getRight(density, direction)
    }
    val sheetInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)
    val sheetInset = with(density) {
        when (direction) {
            LayoutDirection.Ltr -> sheetInsets.getLeft(density, direction)
            LayoutDirection.Rtl -> sheetInsets.getRight(density, direction)
        }.toDp()
    }
    val sheetWidth = DRAWER_WIDTH + sheetInset
    val sheetWidthPx = with(density) { sheetWidth.roundToPx() }
    val pick = { action: () -> Unit ->
        action()
        scope.launch { state.close() }
        Unit
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widerThanHalfTheSheet = constraints.maxWidth > sheetWidthPx / 2
        if (widerThanHalfTheSheet) {
            ModalNavigationDrawer(
                drawerContent = {
                    ModalDrawerSheet(
                        state,
                        Modifier
                            .width(sheetWidth)
                            .testTag(DRAWER_TAG),
                        drawerShape = RectangleShape,
                        drawerContainerColor = APP_BACKGROUND,
                        drawerContentColor = TEXT_COLOR,
                        drawerTonalElevation = 0.dp,
                        windowInsets = sheetInsets,
                    ) {
                        DrawerItem(R.drawable.ic_menu_folders, R.string.drawer_folders) { pick(onFolders) }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(DRAWER_DIVIDER),
                        )
                        DrawerItem(R.drawable.ic_menu_settings, R.string.drawer_settings) { pick(onSettings) }
                        Spacer(Modifier.weight(1f))
                        DrawerItem(R.drawable.ic_menu_exit, R.string.drawer_exit) { pick(onExitApp) }
                    }
                },
                modifier = Modifier.edgeSwipeOpens(!state.isOpen, edgeInset, direction == LayoutDirection.Rtl) {
                    scope.launch { state.open() }
                },
                drawerState = state,
                gesturesEnabled = state.isOpen,
                scrimColor = DRAWER_SCRIM,
                content = content,
            )
        }
    }
}

// K4's drawer_item.xml: a 24 dp icon and the text 8 dp after it (textAppearanceListItem, 16 sp, white), 4 dp in, at
// least listPreferredItemHeightSmall (48 dp) high
@Composable
private fun DrawerItem(@DrawableRes icon: Int, @StringRes text: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(APP_BACKGROUND)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        Text(
            stringResource(text),
            modifier = Modifier.padding(start = 8.dp),
            style = TextStyle(color = TEXT_COLOR, fontSize = 16.sp, platformStyle = TEXT_VIEW_PADDING),
            maxLines = 1,
        )
    }
}

// DrawerLayout's edge drag: a press within 20 dp of the drawer's edge, past a navigation bar there, that moves inward
// past the touch slop, more across than down, opens the drawer and keeps the rest of its gesture from the views under
// it; a tap there still reaches them
private fun Modifier.edgeSwipeOpens(enabled: Boolean, edgeInset: Int, rtl: Boolean, onOpen: () -> Unit): Modifier =
    pointerInput(enabled, edgeInset, rtl) {
        if (!enabled) return@pointerInput
        val inward = if (rtl) -1f else 1f
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val fromEdge = if (rtl) size.width - down.position.x else down.position.x
            if (fromEdge > edgeInset + DRAWER_EDGE.toPx()) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            var moved = Offset.Zero
            var opened = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (opened) {
                    change.consume()
                    continue
                }
                moved += change.positionChange()
                val across = moved.x * inward
                when {
                    across > slop && across > abs(moved.y) -> {
                        change.consume()
                        opened = true
                        onOpen()
                    }
                    abs(moved.y) > slop || across < -slop -> break
                }
            }
        }
    }
