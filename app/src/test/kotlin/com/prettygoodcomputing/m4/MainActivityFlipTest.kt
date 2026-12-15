package com.prettygoodcomputing.m4

import android.app.Application
import android.content.ComponentName
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Binder
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.player.FlipDetector
import com.prettygoodcomputing.m4.core.player.FlipListener
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.player.muteMusic
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import kotlin.math.cos
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor

/**
 * MainActivity's flip on Robolectric, as K4's FlipListener: readings go to the activity's FlipSensor as the
 * accelerometer's would, each made from its angle off flat face down (0 face down, 90 on an edge, 180 face up). In quiet
 * mode a flip blanks the list, and closes the player to the blank screen once that side is armed (row 283, checked by
 * hand); on its edge, the blank screen goes within 10 s of showing, and the player's file counts as touched. The player
 * shows connecting to a service that never answers, so no file plays in it. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityFlipTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val volumeBefore = volume()
    private val mutes = mutableListOf<Boolean>()
    private var touches = 0
    private var quiet = true

    private val activity: MainActivity
        get() = compose.activity

    @Before
    fun setUp() {
        shadowOf(context).setComponentNameAndServiceForBindService(ComponentName(context, PlaybackService::class.java), Binder())
        setVolume(VOLUME)
        compose.runOnUiThread {
            activity.quietMode = { quiet }
            activity.mute = { showUi ->
                mutes += showUi
                muteMusic(activity, showUi)
            }
            activity.touched = { touches++ }
        }
    }

    @After
    fun tearDown() = setVolume(volumeBefore)

    private fun volume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun setVolume(volume: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)

    private fun idle(millis: Long = SETTLE_MILLIS) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    // a reading's batch, then a reading's time, so the next batch's first is less than 1 s after this one's last
    private fun read(angle: Double, times: Int = 1) {
        val (x, y, z) = reading(angle)
        compose.runOnUiThread { repeat(times) { activity.flipSensor.onReading(x, y, z) } }
        idle(READING_NANOS / 1_000_000)
    }

    private fun showPlayer() {
        compose.runOnUiThread { activity.play(PLAYED, listOf(PLAYED)) }
        idle()
        assertTrue(activity.playerShown)
    }

    @Test
    @Covers(282)
    fun inQuietModeFaceDownForFiveReadingsBlanksTheList() {
        read(FACE_DOWN, times = 4)
        assertFalse(activity.blankScreen.isShown)

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { activity.flipSensor.onReading(0f, 0f, -FlipDetector.GRAVITY_EARTH) }
        assertTrue(activity.blankScreen.isShown)
        assertTrue("fading in", compose.runOnUiThread<Float> { activity.blankScreen.alpha } < 1f)
        compose.mainClock.autoAdvance = true
        idle()

        assertEquals(1f, compose.runOnUiThread<Float> { activity.blankScreen.alpha })
        assertEquals(0, volume())
        assertEquals("muted without the volume panel", listOf(false), mutes)
        assertFalse("M4 stays open", activity.isFinishing)
    }

    @Test
    @Covers(282)
    fun inQuietModeFaceUpForFiveReadingsBlanksTheList() {
        read(FACE_UP, times = 5)

        assertTrue(activity.blankScreen.isShown)
        assertEquals(listOf(false), mutes)
    }

    @Test
    @Covers(282)
    fun outsideQuietModeAFlipDoesNothing() {
        quiet = false
        read(FACE_DOWN, times = 5)
        read(EDGE, times = 5)
        read(FACE_UP, times = 5)

        assertFalse(activity.blankScreen.isShown)
        assertTrue(mutes.isEmpty())
        assertEquals(VOLUME, volume())
    }

    @Test
    fun withThePlayerShowingAFlipClosesItToTheBlankScreenOnlyOnceThatSideIsArmed() {
        read(AWAY, times = 5)
        showPlayer()
        read(FACE_DOWN, times = 5)
        assertTrue("armed before the player showed doesn't count", activity.playerShown)
        assertFalse("nor does it blank the list under the player", activity.blankScreen.isShown)

        read(AWAY, times = 4)
        read(FACE_DOWN, times = 5)
        assertTrue("4 readings away don't arm it", activity.playerShown)

        read(AWAY, times = 5)
        read(FACE_DOWN, times = 5)
        assertFalse("the list shows", activity.playerShown)
        assertTrue(activity.blankScreen.isShown)
        assertEquals("muted without the volume panel", listOf(false), mutes)
        assertFalse("M4 stays open", activity.isFinishing)
    }

    @Test
    fun withThePlayerShowingFaceUpClosesItOnceFaceUpIsArmed() {
        showPlayer()
        read(FACE_UP, times = 5)
        assertTrue(activity.playerShown)

        read(AWAY, times = 5)
        read(FACE_UP, times = 5)
        assertFalse(activity.playerShown)
        assertTrue(activity.blankScreen.isShown)
    }

    @Test
    fun outsideQuietModeAnArmedFlipLeavesThePlayer() {
        quiet = false
        showPlayer()
        read(AWAY, times = 5)
        read(FACE_DOWN, times = 5)

        assertTrue(activity.playerShown)
        assertFalse(activity.blankScreen.isShown)
    }

    @Test
    @Covers(298)
    fun raisedOntoItsEdgeWithin10sOfBlankingTheBlankScreenGoes() {
        read(FACE_DOWN, times = 5)
        assertTrue(activity.blankScreen.isShown)
        idle(SHORT_FACE_DOWN_MILLIS - 2 * SETTLE_MILLIS)

        read(EDGE)
        idle()
        assertFalse(activity.blankScreen.isShown)
        assertEquals("the music stream stays muted", 0, volume())
        assertFalse("M4 stays open", activity.isFinishing)
    }

    @Test
    @Covers(298)
    fun raisedOntoItsEdgeMoreThan10sAfterBlankingTheBlankScreenStays() {
        read(FACE_DOWN, times = 5)
        idle(SHORT_FACE_DOWN_MILLIS)

        read(EDGE)
        assertTrue(activity.blankScreen.isShown)
    }

    @Test
    @Covers(298)
    fun anyBlankScreenGoesOnTheEdgeInQuietModeOnly() {
        compose.runOnUiThread { activity.showBlankScreen() }
        idle()
        read(EDGE)
        idle()
        assertFalse("the toolbar's blank screen too", activity.blankScreen.isShown)

        quiet = false
        read(FACE_DOWN, times = 5)
        compose.runOnUiThread { activity.showBlankScreen() }
        idle()
        read(EDGE)
        assertTrue("outside quiet mode it stays", activity.blankScreen.isShown)
    }

    @Test
    @Covers(285)
    fun onItsEdgeWithThePlayerShowingEveryReadingAfterTheFirstCountsAsTouched() {
        showPlayer()
        read(EDGE)
        assertEquals("the first is the edge itself", 0, touches)
        read(EDGE, times = 3)
        assertEquals(3, touches)
        read(AWAY)
        assertEquals("off the edge isn't", 3, touches)

        quiet = false
        read(EDGE)
        assertEquals("outside quiet mode too", 4, touches)
    }

    @Test
    @Covers(285)
    fun onItsEdgeWithTheListShowingNothingCountsAsTouched() {
        read(EDGE, times = 5)
        assertEquals(0, touches)
    }

    @Test
    @Covers(282)
    fun behindAnotherScreenAFlipDoesNothingUntilTheListShowsAgain() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        read(FACE_DOWN, times = 5)
        read(EDGE, times = 5)
        read(FACE_UP, times = 5)
        assertFalse(activity.blankScreen.isShown)
        assertTrue(mutes.isEmpty())
        assertEquals(VOLUME, volume())

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        idle()
        mutes.clear()
        read(AWAY, times = 5)
        read(FACE_DOWN, times = 5)
        assertTrue(activity.blankScreen.isShown)
        assertEquals(listOf(false), mutes)
    }

    @Test
    @Covers(282)
    fun aFlipWhileTheScreenFinishesDoesNothing() {
        val (x, y, z) = reading(FACE_DOWN)
        val shown = compose.runOnUiThread<Boolean> {
            activity.finish()
            repeat(5) { activity.flipSensor.onReading(x, y, z) }
            activity.blankScreen.isShown
        }
        assertFalse(shown)
        assertTrue(mutes.isEmpty())
        assertEquals(VOLUME, volume())
    }

    @Test
    fun theSensorGivesTheAccelerometersReadingsUntilStopped() {
        val sensors = context.getSystemService(SensorManager::class.java)
        val flips = mutableListOf<String>()
        val listener = object : FlipListener {
            override fun onFaceDown() {
                flips += "down"
            }

            override fun onFaceUp() = Unit

            override fun onFaceEdge() = Unit

            override fun onFaceEdgeUnconfirmed() = Unit

            override fun onNotFaceDown() = Unit

            override fun onNotFaceUp() = Unit
        }
        var now = 0L
        val sensor = FlipSensor(context, listener) { now }
        sensor.start()
        assertTrue("no accelerometer, nothing to read", shadowOf(sensors).listeners.isEmpty())

        val accelerometer = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        shadowOf(sensors).addSensor(accelerometer)
        sensor.start()
        assertTrue(shadowOf(sensors).hasListener(sensor, accelerometer))
        val (x, y, z) = reading(FACE_DOWN)
        repeat(5) {
            now += READING_NANOS
            shadowOf(sensors).sendSensorEventToListeners(SensorEventBuilder.newBuilder(accelerometer, floatArrayOf(x, y, z)).build())
        }
        assertEquals(listOf("down"), flips)

        sensor.stop()
        assertFalse(shadowOf(sensors).hasListener(sensor))
    }

    private fun reading(angle: Double): Triple<Float, Float, Float> {
        val radians = Math.toRadians(angle)
        val g = FlipDetector.GRAVITY_EARTH
        return Triple(0f, (g * sin(radians)).toFloat(), (-g * cos(radians)).toFloat())
    }

    private companion object {
        const val VOLUME = 7
        const val SETTLE_MILLIS = 1_000L
        const val SHORT_FACE_DOWN_MILLIS = 10_000L
        const val READING_NANOS = 200_000_000L
        const val FACE_DOWN = 5.0
        const val FACE_UP = 175.0
        const val EDGE = 90.0
        const val AWAY = 70.0
        const val PLAYED = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fplayed.mp4"
    }
}
