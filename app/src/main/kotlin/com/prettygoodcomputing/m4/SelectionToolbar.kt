package com.prettygoodcomputing.m4

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

const val END_SELECTION_TAG = "end-selection"
const val SELECTION_TITLE_TAG = "selection-title"

// the dark theme's colorBackground, which AppCompat's action mode bar takes
private val SELECTION_BAR_BACKGROUND = Color(0xFF303030)

/**
 * AppCompat's action mode bar over the toolbar (K4's windowActionModeOverlay): Done (its back arrow, 12 dp into a 56 dp
 * button) at the start, the title at 72 dp in the toolbar's style, and the actions as 48 dp buttons at the end.
 */
@Composable
fun SelectionToolbar(title: String, onDone: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(actionBarHeight())
            .background(SELECTION_BAR_BACKGROUND),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(56.dp)
                .fillMaxHeight()
                .clickable(interactionSource = null, indication = ripple(bounded = false), role = Role.Button, onClick = onDone)
                .padding(start = 12.dp)
                .testTag(END_SELECTION_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_navigate_up),
                contentDescription = stringResource(R.string.action_mode_done),
                modifier = Modifier.size(24.dp),
            )
        }
        ToolbarTitle(title, Modifier.testTag(SELECTION_TITLE_TAG))
        actions()
    }
}
