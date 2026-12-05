package com.prettygoodcomputing.m4.player

import android.os.Bundle
import androidx.core.os.bundleOf
import com.prettygoodcomputing.m4.core.playback.PlaybackRules

/**
 * What K4's PlayerController tells its screen about seek repeat and speed: whether a repeat runs, whether forward seeks
 * are counted (isSeekForwardRepeat), whether the repeat is fast, and the playback speed. The session sends it to its
 * controllers as its extras; a key missing from them reads as the default.
 */
data class SeekRepeatState(
    val repeat: Boolean = false,
    val forward: Boolean = false,
    val fast: Boolean = false,
    val speed: Float = PlaybackRules.PLAYBACK_SPEED_NORMAL,
) {
    fun toBundle(): Bundle = bundleOf(KEY_REPEAT to repeat, KEY_FORWARD to forward, KEY_FAST to fast, KEY_SPEED to speed)

    companion object {
        const val KEY_REPEAT = "seekRepeat"
        const val KEY_FORWARD = "seekRepeatForward"
        const val KEY_FAST = "seekRepeatFast"
        const val KEY_SPEED = "playbackSpeed"

        fun of(extras: Bundle): SeekRepeatState = SeekRepeatState(
            repeat = extras.getBoolean(KEY_REPEAT),
            forward = extras.getBoolean(KEY_FORWARD),
            fast = extras.getBoolean(KEY_FAST),
            speed = extras.getFloat(KEY_SPEED, PlaybackRules.PLAYBACK_SPEED_NORMAL),
        )
    }
}
