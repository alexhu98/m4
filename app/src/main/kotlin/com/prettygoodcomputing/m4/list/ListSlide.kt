package com.prettygoodcomputing.m4.list

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.zIndex
import com.prettygoodcomputing.m4.player.VideoZoomState

const val LIST_SLIDE_TAG = "list-slide"

/**
 * MainActivity.hideMainLayout and showMainLayout: the list over what lies under it (the player), slid down by its own
 * height and faded out over 200 ms when listShown turns false, and slid back up and faded in when it turns true, on
 * ViewPropertyAnimator's default curve; shown at once on the first composition. The list stays composed, and takes
 * touches as K4's main layout does, until it is out of sight, then leaves the composition until it comes back; it is
 * composed before what lies under it, so the player's Back handler, added later, wins while both are there.
 */
@Composable
fun ListSlide(listShown: Boolean, list: @Composable () -> Unit, under: @Composable () -> Unit) {
    val away = remember { Animatable(if (listShown) 0f else 1f) }
    val shown by rememberUpdatedState(listShown)
    val listComposed by remember { derivedStateOf { shown || away.value < 1f } }
    LaunchedEffect(listShown) {
        away.animateTo(if (listShown) 0f else 1f, SLIDE)
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (listComposed) {
            Box(
                Modifier
                    .zIndex(1f)
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = away.value * size.height
                        alpha = 1f - away.value
                    }
                    .testTag(LIST_SLIDE_TAG),
            ) {
                list()
            }
        }
        under()
    }
}

private val SLIDE = tween<Float>(VideoZoomState.ANIMATION_MILLIS, easing = VideoZoomState.AccelerateDecelerate)
