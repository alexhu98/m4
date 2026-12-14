package com.prettygoodcomputing.m4.list

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.player.ListVolumeDown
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
 * The list's ways to the blank screen and back on Robolectric, as MainActivity's: the toolbar's long press blanks the
 * screen in quiet mode and otherwise mutes with the volume panel; at volume 0 a second volume down within 5 s blanks it
 * at once in quiet mode and otherwise closes M4 keeping deleted records; volume up removes it before anything else.
 * Robolectric's audio doesn't follow a raise or a lower, so each case sets the volume it needs. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class ListBlankTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val volumeBefore = volume()
    private val saved = context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)
    private val mutes = mutableListOf<Boolean>()
    private var quiet = false

    private val activity: MainActivity
        get() = compose.activity

    @Before
    fun setUp() {
        setVolume(VOLUME)
        compose.runOnUiThread {
            activity.quietMode = { quiet }
            activity.mute = { showUi ->
                mutes += showUi
                muteMusic(activity, showUi)
            }
        }
        idle()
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

    private fun shown(): Boolean = compose.runOnUiThread<Boolean> { activity.blankScreen.isShown }

    private fun alpha(): Float = compose.runOnUiThread<Float> { activity.blankScreen.alpha }

    // a press and its release, each taken by the list
    private fun press(keyCode: Int) {
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            var handled = false
            compose.runOnUiThread { handled = activity.dispatchKeyEvent(KeyEvent(action, keyCode)) }
            assertTrue("taken", handled)
        }
        compose.waitForIdle()
    }

    private fun longPressToolbar() {
        compose.onNodeWithTag(TOOLBAR_TAP_TAG).performTouchInput { down(center) }
        idle()
        compose.onNodeWithTag(TOOLBAR_TAP_TAG).performTouchInput { up() }
        idle()
    }

    @Test
    @Covers(27)
    fun theToolbarsLongPressBlanksTheScreenInQuietModeAndOtherwiseMutesWithTheVolumePanel() {
        longPressToolbar()
        assertFalse("no blank screen outside quiet mode", shown())
        assertEquals(0, volume())
        assertEquals("muted with the volume panel", listOf(true), mutes)
        assertFalse("a long press is no tap", activity.isFinishing)

        setVolume(VOLUME)
        quiet = true
        compose.mainClock.autoAdvance = false
        longPressToolbar()
        assertTrue("fading in", alpha() < 1f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        blankScreen().assertIsDisplayed()
        assertEquals("faded in", 1f, alpha())
        assertEquals(0, volume())
        assertEquals("the blank screen mutes without it", listOf(true, false), mutes)
        assertFalse(activity.isFinishing)
    }

    @Test
    @Covers(295)
    fun volumeUpInTheListRemovesTheBlankScreenBeforeAnythingElse() {
        quiet = true
        longPressToolbar()
        assertTrue(shown())
        assertEquals(0, volume())

        press(KeyEvent.KEYCODE_VOLUME_UP)
        idle()
        blankScreen().assertDoesNotExist()
        assertFalse(activity.isFinishing)
    }

    @Test
    @Covers(287)
    fun aSecondVolumeDownAtZeroWithinFiveSecondsBlanksAtOnceInQuietMode() {
        quiet = true
        setVolume(0)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertFalse(shown())
        idle(ListVolumeDown.DOUBLE_TAP)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertFalse("5 s after the last press", shown())

        idle(ListVolumeDown.DOUBLE_TAP - 1_000)
        compose.mainClock.autoAdvance = false
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertTrue(shown())
        assertEquals("at once", 1f, alpha())
        assertEquals("muted without the volume panel", listOf(false), mutes)
        assertFalse(activity.isFinishing)
    }

    @Test
    @Covers(287)
    fun outsideQuietModeASecondVolumeDownAtZeroClosesM4KeepingDeletedRecords() {
        M4Application.fileItems.update(FileItem(GONE, deleted = true))
        M4Application.fileItems.save()
        setVolume(0)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertFalse(activity.isFinishing)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertFalse("no blank screen", shown())
        assertTrue("M4 closes", activity.isFinishing)
        assertTrue("as K4's exitApp()", saved.contains(GONE))
    }

    private companion object {
        const val VOLUME = 7
        const val TAP_CONFIRM_MILLIS = 1_000L
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fgone.mp4"
    }
}
