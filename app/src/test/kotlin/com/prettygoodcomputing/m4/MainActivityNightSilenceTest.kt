package com.prettygoodcomputing.m4

import android.content.Context
import android.media.AudioManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.player.TimeProfile
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.TimePin
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * K4's MainActivity.onResume on Robolectric: opening M4 from 23:31 to 06:59 with a dim screen mutes the music stream,
 * at most once in 12 h (TimeProfile.nightTimeSilence); before 23:31, after 06:59 or with a bright screen it doesn't.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityNightSilenceTest {
    private val audio = ApplicationProvider.getApplicationContext<Context>().getSystemService(AudioManager::class.java)
    private val volumeBefore = volume()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
        setVolume(volumeBefore)
    }

    private fun volume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun setVolume(volume: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)

    private fun open(time: LocalTime, brightness: Int) {
        scenario?.close()
        val at = ZonedDateTime.now().with(time)
        M4Application.timeProfile = TimeProfile(M4Application.preferences, brightness = { brightness }, now = { at })
        setVolume(VOLUME)
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @Test
    @Covers(279)
    fun openingM4At2345WithADimScreenMutesOnceIn12Hours() {
        open(LocalTime.of(23, 45), brightness = DIM)
        assertEquals(0, volume())

        setVolume(VOLUME)
        scenario!!.moveToState(Lifecycle.State.CREATED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        assertEquals(VOLUME, volume())
    }

    @Test
    @Covers(279)
    fun openingM4Before2331After659OrWithABrightScreenDoesntMute() {
        for ((time, brightness) in listOf(LocalTime.of(23, 30) to DIM, LocalTime.of(7, 0) to DIM, LocalTime.of(1, 0) to TimePin.BRIGHT)) {
            open(time, brightness)
            assertEquals("$time at $brightness", VOLUME, volume())
        }
    }

    private companion object {
        const val VOLUME = 7
        const val DIM = 1
    }
}
