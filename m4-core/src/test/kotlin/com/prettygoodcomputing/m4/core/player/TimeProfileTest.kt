package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.store.KeyValueEditor
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** K4's TimeProfile and App.isDimScreen on a set time and brightness. */
class TimeProfileTest {
    private val settings = MemoryStore()
    private var brightness = 0
    private var now = at(12, 0)
    private val profile = TimeProfile(settings, { brightness }, { now })

    private fun at(hour: Int, minute: Int, day: Int = 13): ZonedDateTime =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, ZONE)

    private fun dimAt(hour: Int, minute: Int, brightness: Int): Boolean {
        now = at(hour, minute)
        this.brightness = brightness
        return profile.isDimScreen()
    }

    @Test
    @Covers(80)
    fun dimIsBelow10OrBelow25From5To859() {
        assertTrue(dimAt(4, 59, 9))
        assertFalse(dimAt(4, 59, 10))
        assertTrue(dimAt(5, 0, 24))
        assertFalse(dimAt(5, 0, 25))
        assertTrue(dimAt(8, 59, 24))
        assertFalse(dimAt(8, 59, 25))
        assertFalse(dimAt(9, 0, 24))
        assertTrue(dimAt(9, 0, 9))
        assertFalse(dimAt(23, 59, 10))
        assertTrue(dimAt(0, 0, 0))
    }

    @Test
    fun anUnreadableBrightnessIsDimAtEveryHour() {
        for (hour in 0..23) assertTrue("hour $hour", dimAt(hour, 0, -1))
    }

    @Test
    fun quietModeByDefaultIsOnOnlyWhileDim() {
        brightness = 9
        assertTrue(profile.quietMode())
        assertTrue(profile.thumbnailsEnabled())
        brightness = 10
        assertFalse(profile.quietMode())
        assertFalse(profile.thumbnailsEnabled())
    }

    @Test
    fun theTwoSwitchesTurnQuietModeOnWhileDimAndWhileNotDim() {
        settings.edit {
            putBoolean(TimeProfile.NIGHT_TIME_QUIET_MODE_ENABLED, false)
            putBoolean(TimeProfile.DAY_TIME_QUIET_MODE_ENABLED, true)
        }
        brightness = 9
        assertFalse(profile.quietMode())
        brightness = 255
        assertTrue(profile.quietMode())

        settings.edit { putBoolean(TimeProfile.DAY_TIME_QUIET_MODE_ENABLED, false) }
        assertFalse(profile.quietMode())
        brightness = 9
        assertFalse(profile.quietMode())

        settings.edit {
            putBoolean(TimeProfile.NIGHT_TIME_QUIET_MODE_ENABLED, true)
            putBoolean(TimeProfile.DAY_TIME_QUIET_MODE_ENABLED, true)
        }
        assertTrue(profile.quietMode())
        brightness = 255
        assertTrue(profile.quietMode())
    }

    @Test
    fun theVolumeIsTheQuietVolumeKeptIn1To100InQuietModeAndFullOtherwise() {
        brightness = 255
        assertEquals(1f, profile.mediaVolume(), DELTA)
        brightness = 0
        assertEquals(0.05f, profile.mediaVolume(), DELTA)
        settings.edit { putInt(TimeProfile.QUIET_MODE_VOLUME, 30) }
        assertEquals(0.30f, profile.mediaVolume(), DELTA)
        settings.edit { putInt(TimeProfile.QUIET_MODE_VOLUME, 0) }
        assertEquals(0.01f, profile.mediaVolume(), DELTA)
        settings.edit { putInt(TimeProfile.QUIET_MODE_VOLUME, 150) }
        assertEquals(1f, profile.mediaVolume(), DELTA)
    }

    @Test
    @Covers(275)
    fun dayTimeAutoPlayRunsFrom10To1859WithTheSwitchOnAtAnyBrightness() {
        brightness = 0
        val hours = listOf(at(9, 59), at(10, 0), at(18, 59), at(19, 0)).map {
            now = it
            profile.dayTimeAutoPlay()
        }
        assertEquals(listOf(false, true, true, false), hours)
        brightness = 255
        now = at(12, 0)
        assertTrue(profile.dayTimeAutoPlay())
        settings.edit { putBoolean(TimeProfile.AUTO_PLAY_ENABLED, false) }
        assertFalse(profile.dayTimeAutoPlay())
    }

    @Test
    @Covers(279)
    fun nightSilenceRunsFrom2331To659WithADimScreen() {
        brightness = 0
        val times = listOf(at(23, 30) to false, at(23, 31) to true, at(0, 0) to true, at(6, 59) to true, at(7, 0) to false)
        for ((time, expected) in times) {
            settings.edit { remove(TimeProfile.NIGHT_TIME_SILENCE_LAST) }
            now = time
            assertEquals("$time", expected, profile.nightTimeSilence())
        }
        settings.edit { remove(TimeProfile.NIGHT_TIME_SILENCE_LAST) }
        brightness = 10
        now = at(1, 0)
        assertFalse(profile.nightTimeSilence())
        assertNull(settings.values[TimeProfile.NIGHT_TIME_SILENCE_LAST])
    }

    @Test
    @Covers(279)
    fun nightSilenceWritesItsTimeAndWaitsMoreThan12Hours() {
        brightness = 0
        now = at(23, 45, day = 12)
        assertTrue(profile.nightTimeSilence())
        val first = now.toInstant().toEpochMilli()
        assertEquals(first, settings.values[TimeProfile.NIGHT_TIME_SILENCE_LAST])

        now = at(1, 0)
        assertFalse(profile.nightTimeSilence())
        assertEquals(first, settings.values[TimeProfile.NIGHT_TIME_SILENCE_LAST])

        now = at(23, 45)
        assertTrue(profile.nightTimeSilence())
        assertEquals(now.toInstant().toEpochMilli(), settings.values[TimeProfile.NIGHT_TIME_SILENCE_LAST])

        now = at(2, 0)
        val twelveHoursBefore = now.minusHours(12).toInstant().toEpochMilli()
        settings.edit { putLong(TimeProfile.NIGHT_TIME_SILENCE_LAST, twelveHoursBefore) }
        assertFalse(profile.nightTimeSilence())
        settings.edit { putLong(TimeProfile.NIGHT_TIME_SILENCE_LAST, twelveHoursBefore - 1) }
        assertTrue(profile.nightTimeSilence())
    }

    @Test
    @Covers(280)
    fun theAsleepCheckRunsFrom0To559WithADimScreen() {
        brightness = 0
        val times = listOf(at(23, 59), at(0, 0), at(5, 59), at(6, 0)).map {
            now = it
            profile.nightTimeInteractiveRequired()
        }
        assertEquals(listOf(false, true, true, false), times)
        now = at(3, 0)
        brightness = 10
        assertFalse(profile.nightTimeInteractiveRequired())
    }

    private class MemoryStore : KeyValueStore {
        val values = mutableMapOf<String, Any?>()

        override fun all(): Map<String, Any?> = values.toMap()

        override fun getString(key: String): String? = values[key] as String?

        override fun getLong(key: String, default: Long): Long = values[key] as Long? ?: default

        override fun getInt(key: String, default: Int): Int = values[key] as Int? ?: default

        override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as Boolean? ?: default

        override fun edit(changes: KeyValueEditor.() -> Unit) {
            object : KeyValueEditor {
                override fun putString(key: String, value: String) {
                    values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values.remove(key)
                }
            }.changes()
        }
    }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("America/Los_Angeles")
        const val DELTA = 0.0001f
    }
}
