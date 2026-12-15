package com.prettygoodcomputing.m4.player

import android.app.Notification
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A car's pick from the browse tree on a device, sent as Android Auto does, by media id through the platform session
 * (PlayerService.onPlayFromMediaId): with M4's list open the item plays with the page's list; with the player open, an item of its folder plays in its playlist and one of another folder
 * closes it and plays that folder's list; with M4 closed, a file playing in the background pauses, the item is saved as
 * the last played file of its folder and M4 opens on it, which then stops the paused file and, as K4, saves that one as
 * the last played file again. Items are pointers that play a
 * minute of silence, as in BackgroundPlaybackTest, under two folders of RecentsTest's kind that the list never shows: a
 * folder it shows lists nothing there, and so would take its records off. The list shows a third such folder, while the
 * last selected folder, which K4 compares a pick's folder with, is the first folder's.
 */
@RunWith(AndroidJUnit4::class)
class CarPlayItemTest {
    private val device = DeviceSupport()
    private val context = device.context
    private val settings = M4Application.folderSettings
    private val savedFolders = settings.selectedFolders()
    private val savedLastFolder = settings.lastSelectedFolder()
    private val savedLastItems = settings.lastSelectedItems()
    private val savedLastPlayItem = settings.lastPlayItem()

    // the screen the service opened, which no ActivityScenario closes
    private var opened: MainActivity? = null

    @Before
    fun setUp() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
        settings.setSelectedFolders(listOf(PAGE_FOLDER))
        settings.setLastSelectedFolder(FIRST_FOLDER)
        settings.setLastSelectedItems(emptyMap())
        settings.setLastPlayItem("")
    }

    @After
    fun tearDown() {
        try {
            try {
                (opened ?: device.onMain(::resumedMainActivity))?.let { activity ->
                    device.onMain { activity.exitFromDrawer() }
                    device.waitFor("the screen the service opened to close") { activity.isDestroyed }
                }
            } finally {
                device.stopServiceAndDeleteClips()
            }
        } finally {
            settings.setSelectedFolders(savedFolders)
            settings.setLastSelectedFolder(savedLastFolder)
            settings.setLastSelectedItems(savedLastItems)
            settings.setLastPlayItem(savedLastPlayItem)
        }
        device.waitFor("the service to stop") { !device.serviceRunning() && device.mediaNotifications().isEmpty() }
    }

    // a pointer in folder that plays a copy of the clip
    private fun item(folder: String, name: String): String {
        val clip = device.clip("silence-1min.mp4", name)
        val dir = folder.substringAfterLast("%3A")
        val pointer = "$folder/document/primary%3A$dir%2F$name${MediaFiles.STREAMING_POINTER_EXTENSION}"
        M4Application.fileItems.update(FileItem(pointer, streamingUrl = clip))
        return pointer
    }

    private fun controls(token: MediaSession.Token) = device.onMain { MediaController(context, token) }

    private fun idleSession(): MediaController = controls(
        device.onMain {
            @Suppress("DEPRECATION")
            device.idleNotification()!!.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)!!
        },
    )

    private fun waitForPlaying(activity: MainActivity, url: String, what: String) {
        device.waitFor(what, { "playing ${activity.playback.url}, shown ${activity.playerShown}, ${activity.playback.controller?.playerError}" }) {
            activity.playerShown && activity.playback.controller?.isPlaying == true && activity.playback.url == url
        }
    }

    // the playlist the session shows, the engine's
    private fun playlist(activity: MainActivity): List<String> = device.onMain {
        val controller = activity.playback.controller!!
        (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaId }
    }

    @Test
    @Covers(259)
    fun withTheListOpenAPickPlaysWithThePagesList() {
        val b = item(SECOND_FOLDER, "b.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.waitFor("the idle notification") { device.idleNotification() != null }
            assertFalse(device.onMain { activity.playerShown })

            idleSession().transportControls.playFromMediaId(b, null)

            waitForPlaying(activity, b, "the picked file to play")
            assertEquals("the page on screen stays", PAGE_FOLDER, device.onMain { activity.list.currentFolder })
            assertEquals("with the page's list, which lists nothing here", listOf(b), playlist(activity))
        }
    }

    @Test
    @Covers(259)
    fun withThePlayerOpenAPickOfItsFolderPlaysInItsPlaylist() {
        val a1 = item(FIRST_FOLDER, "a1.mp4")
        val a2 = item(FIRST_FOLDER, "a2.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(a1, listOf(a1, a2)) }
            waitForPlaying(activity, a1, "the first file to play")
            device.waitFor("the media notification") { device.platformToken() != null }
            val token = device.platformToken()!!
            val connection = device.onMain { activity.playback.controller }

            controls(token).transportControls.playFromMediaId(a2, null)

            waitForPlaying(activity, a2, "the picked file to play")
            assertSame("the same session, never stopped", connection, device.onMain { activity.playback.controller })
            assertEquals(token, device.platformToken())
            assertEquals(listOf(a1, a2), playlist(activity))
        }
    }

    @Test
    @Covers(259)
    fun withThePlayerOpenAPickOfAnotherFolderClosesItAndPlaysThatFoldersList() {
        val a = item(FIRST_FOLDER, "a.mp4")
        val b = item(SECOND_FOLDER, "b.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(a, listOf(a)) }
            waitForPlaying(activity, a, "the first file to play")
            device.waitFor("the media notification") { device.platformToken() != null }
            val car = controls(device.platformToken()!!)

            car.transportControls.playFromMediaId(b, null)

            waitForPlaying(activity, b, "the picked file to play in the player again")
            assertEquals("that folder's list, which lists nothing here", listOf(b), playlist(activity))
            assertEquals("the file that played is saved, as the player closed to the list", a, device.onMain { activity.list.selectedItem() })
            SystemClock.sleep(1_000)
            // P4-D108: the Stop that closed the player released the session the car picked through
            Log.i(TAG, "the car's session after the pick: state ${device.onMain { car.playbackState?.state }}, token ${device.platformToken() == car.sessionToken}")
        }
    }

    @Test
    @Covers(259)
    fun withM4ClosedAPickPausesTheBackgroundFileSavesItAndOpensM4OnIt() {
        val a = item(FIRST_FOLDER, "a.mp4")
        val b = item(SECOND_FOLDER, "b.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(a, listOf(a)) }
            waitForPlaying(activity, a, "the first file to play")
            device.waitFor("the media notification") { device.platformToken() != null }
            device.onMain { activity.pushToBackground() }
            device.waitFor("M4 to close") { activity.isDestroyed }
        }
        assertTrue("pushed", device.onMain { PlaybackService.running?.isPushed == true })
        val car = controls(device.platformToken()!!)
        val states = mutableListOf<String>()
        device.onMain {
            val player = PlaybackService.running!!.sessions.single().player
            player.addListener(
                object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        val paused = !player.playWhenReady && player.playbackState in listOf(Player.STATE_BUFFERING, Player.STATE_READY)
                        states += "${if (paused) "paused" else "state ${player.playbackState}, playWhenReady ${player.playWhenReady}"}, screen ${screenExists()}"
                    }
                },
            )
        }

        car.transportControls.playFromMediaId(b, null)

        device.waitFor("M4 to open") { resumedMainActivity() != null }
        val screen = device.onMain(::resumedMainActivity)!!.also { opened = it }
        val intent = device.onMain { screen.intent }
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(b, intent.dataString)
        assertEquals(SECOND_FOLDER, settings.lastSelectedFolder())
        assertEquals("K4's stop of the paused file as M4 opens saves it as the last played again (P4-D119)", a, settings.lastPlayItem())
        assertTrue(
            "the background file paused first: $states",
            device.onMain { "paused, screen false" in states },
        )
        device.waitFor("the paused file to stop as M4 opens") { device.playingNotification() == null && device.idleNotification() != null }
        assertFalse("no longer pushed", device.onMain { PlaybackService.running!!.isPushed })
        assertNull("nothing plays, as the folder isn't the list's first", device.onMain { screen.playback.controller?.takeIf { it.isPlaying } })
        assertNotNull(device.onMain { PlaybackService.screen })
    }

    // on the main thread
    private fun screenExists(): Boolean =
        Stage.entries.filter { it != Stage.DESTROYED }
            .any { stage -> ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).any { it is MainActivity } }

    // on the main thread
    private fun resumedMainActivity(): MainActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()

    private companion object {
        const val TAG = "CarPlayItemTest"
        const val PAGE_FOLDER = "content://com.android.externalstorage.documents/tree/primary%3AM4CarPickPage"
        const val FIRST_FOLDER = "content://com.android.externalstorage.documents/tree/primary%3AM4CarPickFirst"
        const val SECOND_FOLDER = "content://com.android.externalstorage.documents/tree/primary%3AM4CarPickSecond"
    }
}
