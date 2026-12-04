package com.prettygoodcomputing.m4

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

// K4's colorAccent, which Material's Widget.Design.FloatingActionButton takes as the border's tint
private val BORDER_TINT = Color(0xFFAAAAAA)

// Material 1.9.0's design_fab_stroke colours, each over the tint
private val TOP_OUTER = Color(0x2EFFFFFF).compositeOver(BORDER_TINT)
private val TOP_INNER = Color(0x1AFFFFFF).compositeOver(BORDER_TINT)
private val BOTTOM_INNER = Color(0x0A000000).compositeOver(BORDER_TINT)
private val BOTTOM_OUTER = Color(0x0F000000).compositeOver(BORDER_TINT)

private val BORDER_WIDTH = 0.5.dp

/**
 * The ring K4's FloatingActionButtons (fab_play, fab_add) show at their edge: Material's BorderDrawable for
 * Widget.Design.FloatingActionButton's 0.5 dp borderWidth, which the button reads in whole pixels (at least 1),
 * strokes a circle 4/3 that wide just inside the bounds under the fill, which it insets by the border, so a ring as
 * wide as the border shows; its colour a vertical gradient that is lighter at the top, the tint at the middle and
 * darker at the bottom. Drawn over the button's fill, under its icon and ripple.
 */
fun Modifier.floatingButtonBorder(): Modifier = drawWithCache {
    val border = BORDER_WIDTH.roundToPx().coerceAtLeast(1).toFloat()
    val edge = border / size.height
    val brush = Brush.verticalGradient(
        0f to TOP_OUTER,
        edge to TOP_INNER,
        0.5f to BORDER_TINT,
        1f - edge to BOTTOM_INNER,
        1f to BOTTOM_OUTER,
    )
    onDrawBehind {
        drawCircle(brush, radius = (size.minDimension - border) / 2, style = Stroke(border))
    }
}
