package com.prettygoodcomputing.m4

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.os.Binder
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.player.muteMusic
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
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
 * MainActivity closing its player on Robolectric, as K4's onPlayerFragmentFinish: the close a swipe down asks for
 * (PlayerScreenTest) shows the list under the blank screen in quiet mode, faded in and muted without the volume panel,
 * and otherwise closes M4 dropping deleted records; every other exit, the swipe up's among them, closes M4 in quiet mode
 * too. The night's asleep stop, which the service tells the started screen of, closes the player the same way as
 * K4's onPlayerNonInteractive, and so does the remote's Blank in quiet mode, unmuted. The player shows connecting to a service that never answers, so no file plays in it. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PlayerBlankTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val volumeBefore = volume()
    private val saved = context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)
    private val mutes = mutableListOf<Boolean>()
    private var quiet = false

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
        }
        M4Application.fileItems.update(FileItem(GONE, deleted = true))
        M4Application.fileItems.save()
    }

    @After
    fun tearDown() = setVolume(volumeBefore)

    private fun volume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun setVolume(volume: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MILLIS))
        compose.waitForIdle()
    }

    private fun showPlayer() {
        compose.runOnUiThread { activity.play(PLAYED, listOf(PLAYED)) }
        idle()
        assertTrue(activity.playerShown)
    }

    private fun close(exitApp: Boolean, blankScreenIfQuietMode: Boolean) {
        compose.runOnUiThread { activity.closePlayer(exitApp, blankScreenIfQuietMode) }
        idle()
    }

    @Test
    @Covers(299)
    fun inQuietModeTheSwipeDownsCloseShowsTheListUnderTheBlankScreen() {
        quiet = true
        showPlayer()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { activity.closePlayer(exitApp = true, blankScreenIfQuietMode = true) }
        assertTrue("fading in", compose.runOnUiThread<Float> { activity.blankScreen.alpha } < 1f)
        compose.mainClock.autoAdvance = true
        idle()

        assertFalse("the list shows", activity.playerShown)
        compose.onNodeWithContentDescription("Double tap to exit").assertIsDisplayed()
        assertEquals(1f, compose.runOnUiThread<Float> { activity.blankScreen.alpha })
        assertEquals(0, volume())
        assertEquals("muted without the volume panel", listOf(false), mutes)
        assertFalse("M4 stays open", activity.isFinishing)
        assertTrue("records are left as they are", saved.contains(GONE))
    }

    @Test
    @Covers(299)
    fun outsideQuietModeTheSwipeDownsCloseClosesM4DroppingDeletedRecords() {
        showPlayer()
        close(exitApp = true, blankScreenIfQuietMode = true)

        assertFalse(activity.blankScreen.isShown)
        assertTrue("M4 closes", activity.isFinishing)
        assertFalse("as K4's exitApp(true)", saved.contains(GONE))
        assertEquals(VOLUME, volume())
    }

    @Test
    @Covers(299)
    fun inQuietModeAnExitThatAsksForNoBlankScreenClosesM4() {
        quiet = true
        showPlayer()
        close(exitApp = true, blankScreenIfQuietMode = false)

        assertFalse(activity.blankScreen.isShown)
        assertTrue("M4 closes", activity.isFinishing)
        assertEquals(VOLUME, volume())
    }

    private fun asleepStop() {
        compose.runOnUiThread { checkNotNull(PlaybackService.screen) { "no started screen" }.asleep() }
        idle()
    }

    @Test
    @Covers(280)
    fun inQuietModeTheNightsAsleepStopClosesThePlayerToTheListUnderTheBlankScreen() {
        quiet = true
        showPlayer()
        asleepStop()

        assertFalse("the list shows", activity.playerShown)
        assertTrue(activity.blankScreen.isShown)
        assertEquals("muted without the volume panel", listOf(false), mutes)
        assertFalse("M4 stays open", activity.isFinishing)
    }

    @Test
    @Covers(280)
    fun outsideQuietModeTheNightsAsleepStopClosesM4DroppingDeletedRecords() {
        showPlayer()
        asleepStop()

        assertFalse(activity.blankScreen.isShown)
        assertTrue("M4 closes", activity.isFinishing)
        assertFalse("as K4's exitApp(true)", saved.contains(GONE))
    }

    @Test
    @Covers(280)
    fun withTheListShowingTheNightsAsleepStopDoesNothing() {
        quiet = true
        asleepStop()

        assertFalse(activity.blankScreen.isShown)
        assertFalse(activity.isFinishing)
        assertTrue(mutes.isEmpty())
    }

    private fun remoteBlank() {
        compose.runOnUiThread {
            checkNotNull(PlaybackService.screen) { "no started screen" }.remoteCommand(RemoteCommand.Plain(RemoteProtocol.COMMAND_BLANK))
        }
        idle()
    }

    @Test
    @Covers(335)
    fun inQuietModeTheRemotesBlankClosesThePlayerToTheListUnderTheBlankScreenUnmuted() {
        quiet = true
        showPlayer()
        remoteBlank()

        assertFalse("the list shows", activity.playerShown)
        assertTrue(activity.blankScreen.isShown)
        assertEquals("not muted", emptyList<Boolean>(), mutes)
        assertEquals(VOLUME, volume())
        assertFalse("M4 stays open", activity.isFinishing)
        assertTrue("records are left as they are", saved.contains(GONE))
    }

    @Test
    @Covers(335)
    fun outsideQuietModeTheRemotesBlankDoesNothing() {
        showPlayer()
        remoteBlank()

        assertTrue(activity.playerShown)
        assertFalse(activity.blankScreen.isShown)
        assertFalse(activity.isFinishing)
    }

    private companion object {
        const val VOLUME = 7
        const val SETTLE_MILLIS = 1_000L
        const val PLAYED = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fplayed.mp4"
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fgone.mp4"
    }
}
