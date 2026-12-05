package com.prettygoodcomputing.m4

import android.content.res.Configuration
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
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

const val NAVIGATE_UP_TAG = "navigate-up"

/** AppCompat's ?attr/actionBarSize on a phone: 48 dp in landscape, 56 dp upright. */
@Composable
fun actionBarHeight(): Dp =
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 48.dp else 56.dp

/**
 * The toolbar of K4's Folders and Settings screens (activity_selected_folders.xml, activity_settings.xml): the action
 * bar's height in K4's colorPrimary, Up in a 56 dp navigation button, the title at 72 dp (14 dp in landscape, 20 dp
 * upright, medium) and the actions as 48 dp buttons at the end.
 */
@Composable
fun ScreenToolbar(title: String, onUp: () -> Unit, background: Color = SCREEN_TOOLBAR_BACKGROUND, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(actionBarHeight())
            .background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(56.dp)
                .fillMaxHeight()
                .clickable(interactionSource = null, indication = ripple(bounded = false), role = Role.Button, onClick = onUp)
                .testTag(NAVIGATE_UP_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_navigate_up),
                contentDescription = stringResource(R.string.navigate_up),
                modifier = Modifier.size(24.dp),
            )
        }
        ToolbarTitle(title)
        actions()
    }
}

/** The toolbar's title after its 56 dp navigation button, at 72 dp: 14 dp in landscape, 20 dp upright, medium. */
@Composable
fun RowScope.ToolbarTitle(title: String, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Text(
        title,
        modifier = modifier
            .weight(1f)
            .padding(start = 16.dp),
        style = TextStyle(
            color = Color.White,
            fontSize = with(density) { (if (landscape) 14.dp else 20.dp).toSp() },
            fontWeight = FontWeight.Medium,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A 48 dp action button with its 24 dp icon and a borderless ripple. */
@Composable
fun ToolbarIconButton(icon: Painter, description: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clickable(interactionSource = null, indication = ripple(bounded = false), role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Image(icon, contentDescription = description, modifier = Modifier.size(24.dp))
    }
}

// K4's color_primary
val SCREEN_TOOLBAR_BACKGROUND = Color(0xFF222222)
