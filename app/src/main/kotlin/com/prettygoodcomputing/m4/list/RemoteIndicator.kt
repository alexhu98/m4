package com.prettygoodcomputing.m4.list

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/**
 * K4's RemoteIndicator: the K4 Remote launcher glyph (Wi-Fi waves over a solid circle, the foreground of its adaptive
 * icon) shown while a remote is connected, drawn as a path so it takes the colour of the text it follows. In text it
 * follows a space and sits on the baseline, as tall as the capitals, K4's RemoteIndicator.Span.
 */
internal object RemoteIndicator {
    private const val PATH_DATA =
        "M7.05,6.05l1.41,1.41C9.37,6.56 10.62,6 12,6s2.63,0.56 3.54,1.46l1.41,-1.41C15.68,4.78 13.93,4 12,4s-3.68,0.78 -4.95,2.05z" +
            "M12,0C8.96,0 6.21,1.23 4.22,3.22l1.41,1.41C7.26,3.01 9.51,2 12,2s4.74,1.01 6.36,2.64l1.41,-1.41C17.79,1.23 15.04,0 12,0z" +
            "M7.5,14.5a4.5,4.5 0,1 1,9,0a4.5,4.5 0,1 1,-9,0z"

    private val path = PathParser().parsePathString(PATH_DATA).toPath()
    private val bounds = path.getBounds()

    fun width(height: Float) = bounds.width * height / bounds.height

    fun capHeight(paint: Paint) = -paint.ascent() * 0.75f

    // the glyph is height tall, with its bottom left corner at left, bottom
    fun DrawScope.drawGlyph(left: Float, bottom: Float, height: Float, color: Color) {
        translate(left, bottom) {
            scale(height / bounds.height, pivot = Offset.Zero) {
                translate(-bounds.left, -bounds.bottom) {
                    drawPath(path, color)
                }
            }
        }
    }
}
