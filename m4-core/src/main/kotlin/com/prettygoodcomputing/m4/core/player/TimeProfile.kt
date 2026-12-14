package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.store.KeyValueStore
import java.time.ZonedDateTime

/**
 * K4's TimeProfile and App.isDimScreen: the rules that change with the hour and the screen's brightness, reading K4's
 * settings (root_preferences.xml's keys and defaults) from the default preferences file. [brightness] is the system's
 * screen brightness, 0-255, or -1 when it can't be read, which counts as dim, as K4's getScreenBrightness and
 * isDimScreen (P5-D14). [now] is read once per rule, so the hour, the minute and the time agree.
 */
class TimeProfile(
    private val settings: KeyValueStore,
    private val brightness: () -> Int,
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
) {
    fun isDimScreen(): Boolean = isDim(now())

    fun quietMode(): Boolean = quietMode(isDim(now()))

    fun thumbnailsEnabled(): Boolean = quietMode()

    fun mediaVolume(): Float =
        if (quietMode()) settings.getInt(QUIET_MODE_VOLUME, QUIET_MODE_VOLUME_DEFAULT).coerceIn(QUIET_MODE_VOLUME_MIN, QUIET_MODE_VOLUME_MAX) / 100f else 1f

    fun dayTimeAutoPlay(): Boolean = settings.getBoolean(AUTO_PLAY_ENABLED, AUTO_PLAY_ENABLED_DEFAULT) && now().hour in 10..18

    /** True at most once per 12 h, and only then writes the time, as K4's nightTimeSilenceMode. */
    fun nightTimeSilence(): Boolean {
        val time = now()
        val millis = time.toInstant().toEpochMilli()
        val last = settings.getLong(NIGHT_TIME_SILENCE_LAST, 0L)
        val silence = isDim(time) && millis - last > SILENCE_GAP_MILLIS &&
            (time.hour in 0..6 || (time.hour == 23 && time.minute > 30))
        if (silence) settings.edit { putLong(NIGHT_TIME_SILENCE_LAST, millis) }
        return silence
    }

    fun nightTimeInteractiveRequired(): Boolean {
        val time = now()
        return time.hour in 0..5 && isDim(time)
    }

    private fun quietMode(dim: Boolean): Boolean =
        if (dim) settings.getBoolean(NIGHT_TIME_QUIET_MODE_ENABLED, NIGHT_TIME_QUIET_MODE_DEFAULT) else settings.getBoolean(DAY_TIME_QUIET_MODE_ENABLED, DAY_TIME_QUIET_MODE_DEFAULT)

    private fun isDim(time: ZonedDateTime): Boolean =
        brightness() < if (time.hour in 5..8) DIM_BRIGHTNESS_EARLY_MORNING else DIM_BRIGHTNESS

    companion object {
        const val AUTO_PLAY_ENABLED = "auto_play_enabled"
        const val AUTO_PLAY_ENABLED_DEFAULT = true
        const val NIGHT_TIME_QUIET_MODE_ENABLED = "night_time_quiet_mode_enabled"
        const val NIGHT_TIME_QUIET_MODE_DEFAULT = true
        const val DAY_TIME_QUIET_MODE_ENABLED = "day_time_quiet_mode_enabled"
        const val DAY_TIME_QUIET_MODE_DEFAULT = false
        const val QUIET_MODE_VOLUME = "quiet_mode_volume"
        const val QUIET_MODE_VOLUME_DEFAULT = 5
        const val QUIET_MODE_VOLUME_MIN = 1
        const val QUIET_MODE_VOLUME_MAX = 100
        const val NIGHT_TIME_SILENCE_LAST = "night_time_silence_mode_last"

        private const val DIM_BRIGHTNESS = 10
        private const val DIM_BRIGHTNESS_EARLY_MORNING = 25
        private const val SILENCE_GAP_MILLIS = 12L * 60L * 60L * 1000L
    }
}
