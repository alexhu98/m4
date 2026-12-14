package com.prettygoodcomputing.m4.player

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag

/**
 * The volume the player's volume keys and top strip swipes change: the music stream's, without Android's volume panel.
 */
interface PlayerVolume {
    val volume: Int
    val maxVolume: Int

    fun raise()
    fun lower()
}

// PlayerFragment.onKeyDown and updateVolumeBar: STREAM_MUSIC, adjusted with no flags, so no system UI shows; the list's
// keys (MainActivity.onKeyDown) pass FLAG_SHOW_UI
class StreamVolume(context: Context, private val flags: Int = 0) : PlayerVolume {
    private val audio = context.getSystemService(AudioManager::class.java)

    override val volume: Int get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    override val maxVolume: Int get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override fun raise() = audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, flags)

    override fun lower() = audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, flags)
}

// App.mute: the music stream to 0, with Android's volume panel unless showUi is false
fun muteMusic(context: Context, showUi: Boolean = true) {
    context.getSystemService(AudioManager::class.java)
        .setStreamVolume(AudioManager.STREAM_MUSIC, 0, if (showUi) AudioManager.FLAG_SHOW_UI else 0)
}

/**
 * XorPlayerView.drawPanels' volume bar in the overlay's colours: 240 dp wide, centred, its centre half a text
 * line (the 14 dp info text's descent minus ascent) below the top; the volume as a 6 dp bar from the left, the rest a
 * 2 dp track, both rounded, every outline drawn before the fills. In a text shader frame it is laid out but not drawn,
 * as the shader draws it from the mask.
 */
@Composable
internal fun VolumeBar(progress: Int, max: Int, colors: OverlayColors, modifier: Modifier = Modifier, drawn: Boolean = true) {
    val density = LocalDensity.current.density
    val lineStep = remember(density) { infoLineStep(density) }
    Canvas(modifier.fillMaxSize().testTag(VOLUME_BAR_TAG)) {
        if (!drawn) return@Canvas
        val barWidth = VolumeBarShape.BAR_WIDTH_DP * density
        val centerY = lineStep / 2f
        val trackThickness = VolumeBarShape.TRACK_THICKNESS_DP * density
        val filledThickness = VolumeBarShape.FILLED_THICKNESS_DP * density
        val trackLeft = (size.width - barWidth) / 2f
        val trackRight = trackLeft + barWidth
        val fillRight = trackLeft + barWidth * (progress.toFloat() / max)
        val outline = Stroke(width = 1f * density, join = StrokeJoin.Round)
        for ((color, style) in listOf(colors.outline to outline, colors.fill to Fill)) {
            if (fillRight < trackRight) {
                val r = trackThickness / 2f
                drawRoundRect(color, Offset(fillRight, centerY - r), Size(trackRight - fillRight, trackThickness), CornerRadius(r), style)
            }
            if (fillRight > trackLeft) {
                val r = filledThickness / 2f
                drawRoundRect(color, Offset(trackLeft, centerY - r), Size(fillRight - trackLeft, filledThickness), CornerRadius(r), style)
            }
        }
    }
}

// XorPlayerView.INFO_TYPEFACE at 14 dp, as drawPanels measures its lineStep
private fun infoLineStep(density: Float): Float {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TEXT_SIZE_DP * density
        typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, INFO_TEXT_WEIGHT, false)
        } else {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }
    val metrics = paint.fontMetrics
    return metrics.descent - metrics.ascent
}

const val VOLUME_BAR_TAG = "volumeBar"

internal object VolumeBarShape {
    const val BAR_WIDTH_DP = 240f
    const val TRACK_THICKNESS_DP = 2f
    const val FILLED_THICKNESS_DP = 6f
}

private const val TEXT_SIZE_DP = 14f
private const val INFO_TEXT_WEIGHT = 600
