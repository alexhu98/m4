package com.prettygoodcomputing.m4.testing

import com.prettygoodcomputing.m4.core.player.TimeProfile
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * The tests' time profile (P5-D13): a bright screen at [time] today, so quiet mode, daytime auto play, night silence
 * and the asleep check are off with K4's default settings, whatever the device's hour and brightness. A case turns a
 * rule on through the settings or with its own hour or brightness.
 */
object TimePin {
    val EVENING: LocalTime = LocalTime.of(20, 0)
    const val BRIGHT = 255

    fun profile(settings: KeyValueStore, time: LocalTime = EVENING, brightness: Int = BRIGHT): TimeProfile =
        TimeProfile(settings, brightness = { brightness }, now = { ZonedDateTime.now().with(time) })
}
