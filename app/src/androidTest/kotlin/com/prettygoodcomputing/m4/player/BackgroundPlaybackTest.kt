package com.prettygoodcomputing.m4.player

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.service.media.MediaBrowserService
import android.view.animation.AlphaAnimation
import android.view.animation.AnimationSet
import android.view.animation.AnimationUtils
import android.view.animation.TranslateAnimation
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.testing.Covers
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The push to the background on a device, through MainActivity's push, which the player's swipe up calls: the playing
 * file plays on in the service with no pause and M4 closes with K4's push up, and removing M4's task leaves it playing;
 * a push before the service shows the playlist stops it, and the list stays. Reopened from the notification, M4 takes a
 * pushed file of the first folder back with no pause; opened any other way at the runner's pinned 20:00, or on another
 * folder's file, it stops it.
 * The position is the engine's, which it stores on the file's record every second. The clip is a minute of silence with
 * no video track, as in PlaybackServiceTest; a first-folder file is a pointer under a folder of RecentsTest's kind, which
 * lists nothing, that plays the clip.
 */
@RunWith(AndroidJUnit4::class)
class BackgroundPlaybackTest {
    private val device = DeviceSupport()
    private val context = device.context
    private val settings = M4Application.folderSettings
    private val savedFolders = settings.selectedFolders()
    private val savedLastFolder = settings.lastSelectedFolder()
    private val savedLastItems = settings.lastSelectedItems()

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    // a pushed file must not play on into the next case
    @After
    fun stopService() {
        try {
            device.stopServiceAndDeleteClips()
        } finally {
            settings.setSelectedFolders(savedFolders)
            settings.setLastSelectedFolder(savedLastFolder)
            settings.setLastSelectedItems(savedLastItems)
        }
        device.waitFor("the service to stop") { !device.serviceRunning() && device.mediaNotifications().isEmpty() }
    }

    private fun closedM4(activity: MainActivity): Boolean = activity.isFinishing || activity.isDestroyed

    private fun position(url: String): Long = M4Application.fileItems[url].position

    private fun waitForPlayingOn(url: String, what: String) {
        val from = device.onMain { position(url) }
        device.waitFor(what, { "at ${position(url)} from $from" }) { position(url) >= from + 2_000L }
    }

    // played and pushed from M4's list, which then closes
    private fun pushed(url: String) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(url, listOf(url)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.waitFor("the media notification") { device.platformToken() != null }
            device.onMain { activity.pushToBackground() }
            device.waitFor("M4 to close") { activity.isDestroyed }
        }
        assertTrue("pushed", device.onMain { PlaybackService.running?.isPushed == true })
    }

    // PlayingNotification.tapIntent's
    private fun fromTheNotification(url: String): Intent =
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(url))

    private fun stoppedInTheBackground() {
        device.waitFor("the idle notification") { device.playingNotification() == null && device.idleNotification() != null }
        assertFalse("no longer pushed", device.onMain { PlaybackService.running!!.isPushed })
        assertFalse("the service takes no push", device.onMain { PlaybackService.push() })
    }

    @Test
    @Covers(241, 244)
    fun aPushPlaysOnInTheServiceWithNoPauseAndM4ClosesWithThePushUp() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(long, listOf(long)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.waitFor("the media notification") { device.platformToken() != null }
            val states = Collections.synchronizedList(mutableListOf<Int>())
            val session = device.onMain {
                MediaController(context, device.platformToken()!!).apply {
                    registerCallback(
                        object : MediaController.Callback() {
                            override fun onPlaybackStateChanged(state: PlaybackState?) {
                                states += state?.state ?: PlaybackState.STATE_NONE
                            }
                        },
                        Handler(Looper.getMainLooper()),
                    )
                }
            }
            assertEquals(PlaybackState.STATE_PLAYING, device.onMain { session.playbackState?.state })

            device.onMain { activity.pushToBackground() }
            device.waitFor("M4 to close") { activity.isDestroyed }
            assertEquals("K4's push up", R.anim.push_up_out, device.onMain { activity.pushCloseAnimation })

            waitForPlayingOn(long, "the file to play on in the background")
            assertTrue("the service stays in the foreground", device.serviceInForeground())
            assertNotNull("the playing notification stays", device.playingNotification())
            assertNull("no idle notification", device.idleNotification())
            assertEquals(PlaybackState.STATE_PLAYING, device.onMain { session.playbackState?.state })
            assertTrue("never paused on the way: $states", device.onMain { states.all { it == PlaybackState.STATE_PLAYING } })

            // P4-D04: as K4's service, which has no onTaskRemoved
            device.onMain {
                context.getSystemService(ActivityManager::class.java).appTasks.forEach { runCatching { it.finishAndRemoveTask() } }
            }
            SystemClock.sleep(1_000)
            waitForPlayingOn(long, "the file to play on with M4's task removed")
            assertTrue("never paused with the task removed: $states", device.onMain { states.all { it == PlaybackState.STATE_PLAYING } })
        }
    }

    // K4's pushToBackground runs in the foreground until a Stop, where Media3 leaves it 10 min after a pause, here at once
    @Test
    @Covers(241)
    fun aPushedFilePausedFromOutsideStaysInTheForeground() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(long, listOf(long)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.waitFor("the media notification") { device.platformToken() != null }
            device.onMain { activity.pushToBackground() }
            device.waitFor("M4 to close") { activity.isDestroyed }

            val session = device.onMain {
                PlaybackService.running!!.setForegroundServiceTimeoutMs(0)
                MediaController(context, device.platformToken()!!).also { it.transportControls.pause() }
            }
            device.waitFor("paused") { session.playbackState?.state == PlaybackState.STATE_PAUSED }
            SystemClock.sleep(2_000)
            assertTrue("the service stays in the foreground", device.serviceInForeground())
            assertNotNull("the paused file's notification stays", device.playingNotification())
        }
    }

    @Test
    @Covers(241)
    fun aPushWithTheFocusRefusedPutsAServiceOutOfTheForegroundBackInIt() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        val packageName = context.packageName
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(long, listOf(long)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.onMain {
                PlaybackService.running!!.setForegroundServiceTimeoutMs(0)
                activity.playback.controller!!.pause()
            }
            device.waitFor("out of the foreground once paused") { !device.serviceInForeground() }

            device.shell("appops set $packageName TAKE_AUDIO_FOCUS ignore")
            try {
                device.onMain { activity.pushToBackground() }
                device.waitFor("M4 to close") { activity.isDestroyed }
                device.waitFor("the service back in the foreground") { device.serviceInForeground() }
                assertNotNull("the paused file's notification stays", device.playingNotification())
                val session = device.onMain { MediaController(context, device.platformToken()!!) }
                assertEquals("the refused focus leaves it paused", PlaybackState.STATE_PAUSED, device.onMain { session.playbackState?.state })
            } finally {
                device.shell("appops set $packageName TAKE_AUDIO_FOCUS allow")
            }
        }
    }

    @Test
    @Covers(244)
    fun thePushUpIsK4s() {
        val push = AnimationUtils.loadAnimation(context, R.anim.push_up_out) as AnimationSet
        assertEquals(listOf(TranslateAnimation::class.java, AlphaAnimation::class.java), push.animations.map { it.javaClass })
        assertTrue(push.animations.all { it.duration == 200L })
    }

    // K4's releaseHandOff: a push the service didn't take, here before the playlist reached it, is stopped
    @Test
    @Covers(243)
    fun aPushTheServiceDoesntTakeStopsThePlayerAndTheListStays() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.waitFor("the idle notification") { device.idleNotification() != null }

            device.onMain {
                activity.play(long, listOf(long))
                activity.pushToBackground()
            }
            SystemClock.sleep(3_000)

            assertFalse("M4 stays open", device.onMain { closedM4(activity) })
            assertFalse("the list shows", device.onMain { activity.playerShown })
            assertNull(device.onMain { activity.playback.controller })
            assertNull("nothing plays", device.playingNotification())
            assertNotNull("only the idle notification", device.idleNotification())
            assertEquals("the file never played", 0L, device.onMain { position(long) })
        }
    }

    // K4's stopForegroundService releases its controller: a service SystemUI's media resumption keeps bound after M4's
    // exit (P4-D108, P4-D123) lives on with nothing to push, so a push before the next playlist reaches it is stopped.
    // The earlier playlist opens with no player screen, as AudioFocusTest's, so only the service's own stop ends it, as
    // the emulator cases' teardown does
    @Test
    @Covers(243)
    fun aServiceKeptBoundAfterAnExitKeepsNoPlaylistForTheNextPush() {
        val earlier = device.clip("silence-1min.mp4", "earlier.mp4")
        val long = device.clip("silence-1min.mp4", "long.mp4")
        val binding = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}

            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        val browserAction = Intent(context, PlaybackService::class.java).setAction(MediaBrowserService.SERVICE_INTERFACE)
        var bindingRegistered = false
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                scenario.onActivity { activity = it }
                device.onMain { activity.playback.open(earlier, listOf(earlier)) }
                device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                    activity.playback.controller?.isPlaying == true
                }
                val bound = context.bindService(browserAction, binding, Context.BIND_AUTO_CREATE)
                bindingRegistered = true
                assertTrue("bound as SystemUI binds it", bound)
            }
            device.onMain { PlaybackService.stopLater() }
            device.waitFor("the service's own stop, the service kept bound") { device.serviceBound() }
            val earlierPosition = device.onMain { position(earlier) }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                scenario.onActivity { activity = it }
                device.waitFor("the idle notification") { device.idleNotification() != null }

                device.onMain {
                    activity.play(long, listOf(long))
                    activity.pushToBackground()
                }
                SystemClock.sleep(3_000)

                assertFalse("M4 stays open", device.onMain { closedM4(activity) })
                assertFalse("the list shows", device.onMain { activity.playerShown })
                assertNull("nothing plays", device.playingNotification())
                assertEquals("the earlier file never played again", earlierPosition, device.onMain { position(earlier) })
                assertEquals("the file never played", 0L, device.onMain { position(long) })
            }
        } finally {
            if (bindingRegistered) context.unbindService(binding)
        }
    }

    @Test
    @Covers(242)
    fun reopenedFromTheNotificationM4TakesAPushedFileOfTheFirstFolderBackWithNoPause() {
        val clip = device.clip("silence-1min.mp4", "handback.mp4")
        val pointer = "$FIRST_FOLDER/document/primary%3AM4HandBackTest%2Fhandback.mp4${MediaFiles.STREAMING_POINTER_EXTENSION}"
        M4Application.fileItems.update(FileItem(pointer, streamingUrl = clip))
        pushed(pointer)
        settings.setSelectedFolders(listOf(FIRST_FOLDER))
        val states = Collections.synchronizedList(mutableListOf<Int>())
        device.onMain {
            MediaController(context, device.platformToken()!!).registerCallback(
                object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        states += state?.state ?: PlaybackState.STATE_NONE
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        }

        ActivityScenario.launch<MainActivity>(fromTheNotification(pointer)).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            assertTrue("the player shows", device.onMain { activity.playerShown })
            assertEquals("on the first folder", 0, device.onMain { activity.list.folderIndex })
            assertFalse("no longer pushed", device.onMain { PlaybackService.running!!.isPushed })
            device.waitFor("the player to take the playing file", { activity.playback.url }) {
                activity.playback.controller?.isPlaying == true && activity.playback.url == pointer
            }
            waitForPlayingOn(pointer, "the file to play on")
            assertTrue("never paused on the way: $states", device.onMain { states.all { it == PlaybackState.STATE_PLAYING } })
            assertNotNull("the playing notification stays", device.playingNotification())
        }
    }

    // rows 240 and 278; and P4-D80: the session shows no playlist, so a file opened at once is never pushed in its place
    @Test
    @Covers(240, 278)
    fun openingM4StopsAPushedFileAndAFileOpenedThenIsNeverPushedInItsPlace() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        val other = device.clip("silence-1min.mp4", "other.mp4")
        pushed(long)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            assertFalse("the list shows", device.onMain { activity.playerShown })
            stoppedInTheBackground()
            val stoppedAt = device.onMain { position(long) }

            device.onMain {
                activity.play(other, listOf(other))
                activity.pushToBackground()
            }
            SystemClock.sleep(3_000)
            assertFalse("M4 stays open", device.onMain { closedM4(activity) })
            assertNull("nothing plays", device.playingNotification())
            assertEquals("the pushed file stays stopped", stoppedAt, device.onMain { position(long) })
            assertEquals("the file opened then never played", 0L, device.onMain { position(other) })
        }
    }

    @Test
    @Covers(242)
    fun reopenedFromTheNotificationM4StopsAPushedFileOfAnotherFolder() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        pushed(long)

        ActivityScenario.launch<MainActivity>(fromTheNotification(long)).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            assertFalse("the list shows", device.onMain { activity.playerShown })
            stoppedInTheBackground()
        }
    }

    private companion object {
        const val FIRST_FOLDER = "content://com.android.externalstorage.documents/tree/primary%3AM4HandBackTest"
    }
}
