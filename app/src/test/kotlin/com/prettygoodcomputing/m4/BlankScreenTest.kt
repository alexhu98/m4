package com.prettygoodcomputing.m4

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.player.muteMusic
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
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

/**
 * K4's blank screen on Robolectric, shown over MainActivity's list as its toolbar and volume keys show it
 * (ListBlankTest): it fades in over 200 ms and mutes the music stream without the volume panel; a double tap or a swipe
 * of more than 48 dp closes M4 keeping deleted records, as K4's exitApp(), and so does the screen turning off while it
 * shows (BlankScreenOffTest on a device); a long press, or coming back to M4, removes it. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class BlankScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val volumeBefore = volume()
    private val saved = context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)
    private val mutes = mutableListOf<Boolean>()

    private val activity: MainActivity
        get() = compose.activity

    @Before
    fun setUp() {
        setVolume(VOLUME)
        compose.runOnUiThread {
            activity.mute = { showUi ->
                mutes += showUi
                muteMusic(activity, showUi)
            }
        }
    }

    @After
    fun tearDown() = setVolume(volumeBefore)

    private fun volume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun setVolume(volume: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)

    private fun idle(millis: Long = TAP_CONFIRM_MILLIS) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun blankScreen() = compose.onNodeWithContentDescription("Double tap to exit")

    private fun blankScreenGone() = blankScreen().assertDoesNotExist()

    private fun show(immediate: Boolean = false) {
        compose.runOnUiThread { activity.showBlankScreen(immediate) }
        idle()
        blankScreen().assertIsDisplayed()
    }

    private fun keepDeletedRecord() {
        M4Application.fileItems.update(FileItem(GONE, deleted = true))
        M4Application.fileItems.save()
    }

    private fun assertClosedKeepingDeletedRecords() {
        assertTrue("M4 closes", activity.isFinishing)
        assertTrue("as K4's exitApp()", saved.contains(GONE))
    }

    @Test
    @Covers(291)
    fun theBlankScreenFadesInOver200MsAndMutesWithoutTheVolumePanel() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { activity.showBlankScreen() }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(FADE_MILLIS / 2)
        val halfway = compose.runOnUiThread<Float> { activity.blankScreen.alpha }
        assertTrue("halfway: $halfway", halfway > 0.2f && halfway < 0.8f)
        compose.mainClock.advanceTimeBy(FADE_MILLIS)
        assertEquals(1f, compose.runOnUiThread<Float> { activity.blankScreen.alpha })
        blankScreen().assertIsDisplayed()
        assertEquals(0, volume())
        assertEquals("muted once, without the volume panel", listOf(false), mutes)

        setVolume(VOLUME)
        compose.runOnUiThread { activity.showBlankScreen() }
        assertEquals("a show while it shows does nothing", VOLUME, volume())
        assertEquals(listOf(false), mutes)

        compose.runOnUiThread { activity.blankScreen.remove() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        blankScreenGone()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { activity.showBlankScreen(immediate = true) }
        assertEquals("immediate", 1f, compose.runOnUiThread<Float> { activity.blankScreen.alpha })
        assertEquals(0, volume())
        assertEquals(listOf(false, false), mutes)
    }

    @Test
    @Covers(292)
    fun aDoubleTapOnTheBlankScreenClosesM4KeepingDeletedRecords() {
        keepDeletedRecord()
        show()
        blankScreen().performTouchInput { doubleClick() }
        idle()
        assertClosedKeepingDeletedRecords()
    }

    @Test
    @Covers(293)
    fun aLongPressRemovesTheBlankScreenAndLeavesM4Open() {
        show()
        compose.mainClock.autoAdvance = false
        blankScreen().performTouchInput { down(center) }
        idle()
        assertEquals("its time is cleared", 0L, activity.blankScreen.shownAt)
        assertTrue("it shows while it fades out", activity.blankScreen.isShown)
        blankScreen().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(FADE_MILLIS * 2)
        blankScreenGone()
        assertFalse(activity.blankScreen.isShown)
        assertFalse(activity.isFinishing)
    }

    @Test
    @Covers(294)
    fun aSwipeOfMoreThan48DpEitherWayClosesM4KeepingDeletedRecords() {
        keepDeletedRecord()
        show()
        // 94 px is 47 dp at xhdpi, 120 px 60 dp
        blankScreen().performTouchInput { swipe(center, center + Offset(94f, 0f), 100) }
        idle()
        blankScreen().performTouchInput { swipe(center, center + Offset(0f, -94f), 100) }
        idle()
        assertFalse(activity.isFinishing)
        blankScreen().assertIsDisplayed()

        blankScreen().performTouchInput { swipe(center, center + Offset(20f, -120f), 200) }
        idle()
        assertClosedKeepingDeletedRecords()
    }

    @Test
    @Covers(297)
    fun comingBackToM4RemovesTheBlankScreen() {
        show(immediate = true)
        assertTrue(activity.blankScreen.shownAt > 0L)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        idle()
        blankScreenGone()
        assertFalse(activity.isFinishing)
    }

    @Test
    @Covers(296)
    fun theScreenTurningOffClosesM4KeepingDeletedRecordsOnlyWhileTheBlankScreenShows() {
        keepDeletedRecord()
        screenOff()
        assertFalse("no blank screen, no close", activity.isFinishing)

        show()
        screenOff()
        assertClosedKeepingDeletedRecords()
    }

    private fun screenOff() {
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
    }

    private companion object {
        const val VOLUME = 7
        const val FADE_MILLIS = 200L
        const val TAP_CONFIRM_MILLIS = 1_000L
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fgone.mp4"
    }
}
