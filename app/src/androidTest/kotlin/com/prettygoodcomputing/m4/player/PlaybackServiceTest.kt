package com.prettygoodcomputing.m4.player

import android.app.Notification
import android.app.NotificationManager
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.testing.Covers
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The media service on a device: MainActivity starts it in the foreground with K4's idle notification, its controller
 * opens a playlist of two local synthetic clips, then play, pause, a voice "play" search through the platform session,
 * and Stop, which brings the idle notification back; an exit stops the service 2 s later. The file that plays is a
 * minute of silence with no video track, since the emulator's hardware video decoder gives no frame without a screen
 * to draw on and the player would never leave buffering; the other is the unit tests' 5 s clip.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceTest {
    private val device = DeviceSupport()
    private val context = device.context

    @Before
    fun setUp() {
        device.grantPermissions()
        device.liftNotificationRateLimit()
    }

    @After
    fun tearDown() {
        try {
            device.stopServiceAndDeleteClips()
        } finally {
            device.putBackNotificationRateLimit()
        }
    }

    private fun clip(asset: String, name: String) = device.clip(asset, name)

    private fun <T> onMain(read: () -> T): T = device.onMain(read)

    private fun waitFor(what: String, state: () -> String = { "" }, condition: () -> Boolean) = device.waitFor(what, state, condition)

    private fun serviceRunning() = device.serviceRunning()

    private fun platformToken() = device.platformToken()

    @Test
    @Covers(252)
    fun playPauseAVoicePlaySearchResumesAndStopBringsBackTheIdleNotification() {
        val long = clip("silence-1min.mp4", "long.mp4")
        val short = clip("short-5s.mp4", "short.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            waitFor("the idle notification: no folder, so no preload") { device.idleNotification() != null }

            onMain { activity.playback.open(long, listOf(short, long)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = onMain { activity.playback.controller!! }
            waitFor("playing", { "state ${controller.playbackState}, error ${controller.playerError}" }) { controller.isPlaying }
            assertTrue(serviceRunning())
            assertEquals(long, onMain { controller.currentMediaItem!!.mediaId })
            assertEquals(Player.STATE_READY, onMain { controller.playbackState })

            waitFor("the media notification") { platformToken() != null }
            val token = onMain { platformToken()!! }

            onMain { controller.pause() }
            waitFor("paused") { !controller.playWhenReady }
            assertFalse(onMain { controller.isPlaying })

            onMain { controller.play() }
            waitFor("playing again") { controller.isPlaying }

            onMain { controller.pause() }
            waitFor("paused again") { !controller.playWhenReady }
            onMain { MediaController(context, token).transportControls.playFromSearch("", null) }
            waitFor("a voice play search to resume") { controller.isPlaying }
            assertEquals("the search didn't replace the playlist", long, onMain { controller.currentMediaItem!!.mediaId })

            onMain { controller.stop() }
            waitFor("the connection to drop") { activity.playback.controller == null }
            waitFor("the idle notification again") { device.idleNotification() != null && playingNotification() == null }
            assertTrue("the service stays with M4 open", serviceRunning())
        }
    }

    @Test
    fun aStopBeforeTheControllerConnectsLeavesNothingPlaying() {
        val long = clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }

            onMain {
                activity.playback.open(long, listOf(long))
                activity.playback.stop()
            }
            SystemClock.sleep(3_000)

            assertNull(onMain { activity.playback.controller })
            assertNull("the playlist never opened", playingNotification())
            assertNotNull("only the idle notification", device.idleNotification())
        }
    }

    @Test
    fun aPreloadedPlaylistPostsNoNotificationAndPlaysWhenItOpens() {
        val long = clip("silence-1min.mp4", "long.mp4")
        val short = clip("short-5s.mp4", "short.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }

            onMain { activity.playback.prepare(long, listOf(long, short)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = onMain { activity.playback.controller!! }
            SystemClock.sleep(3_000)
            assertTrue(serviceRunning())
            assertNull("no playing notification", playingNotification())
            assertNotNull("only the idle notification", device.idleNotification())
            assertNull("the session shows no file", onMain { controller.currentMediaItem })

            onMain { activity.playback.open(long, listOf(short, long)) }
            waitFor("playing", { "state ${controller.playbackState}, error ${controller.playerError}" }) { controller.isPlaying }
            assertEquals(long, onMain { controller.currentMediaItem!!.mediaId })
            waitFor("the notification") { playingNotification() != null }

            onMain { controller.stop() }
            waitFor("the connection to drop") { activity.playback.controller == null }
            waitFor("the idle notification again") { device.idleNotification() != null && playingNotification() == null }
        }
    }

    private fun playingNotification() = device.playingNotification()

    // the clock Media3 shows while playing counts from the time the position was 0
    private fun clockMatches(controller: androidx.media3.session.MediaController): Boolean {
        val notification = playingNotification() ?: return false
        val startedAt = System.currentTimeMillis() - controller.currentPosition
        return notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && abs(notification.`when` - startedAt) < 3_000L
    }

    @Test
    @Covers(246, 248, 249)
    fun theNotificationShowsK4sButtonsAndTheClockAndASwipeStops() {
        val long = clip("silence-1min.mp4", "long.mp4")
        val short = clip("short-5s.mp4", "short.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            onMain { activity.playback.open(long, listOf(long, short)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = onMain { activity.playback.controller!! }
            waitFor("playing", { "state ${controller.playbackState}, error ${controller.playerError}" }) { controller.isPlaying }
            waitFor("the notification's elapsed clock") { clockMatches(controller) }

            val notification = onMain { playingNotification()!! }
            assertEquals(
                listOf("Next", "Seek backward", "Seek forward", "Stop"),
                notification.actions.map { it.title.toString() },
            )
            assertEquals(
                "a minute is a short file, so the 10 icons",
                listOf(R.drawable.ic_media_next, R.drawable.ic_media_seek_backward_10, R.drawable.ic_media_seek_forward_10, R.drawable.ic_media_stop),
                notification.actions.map { it.getIcon().resId },
            )
            assertArrayEquals(intArrayOf(1, 3), notification.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS))
            assertEquals("long", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertNull(notification.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertEquals(R.drawable.ic_notification_icon, notification.smallIcon.resId)
            assertEquals(0xFF111111.toInt(), notification.color)
            assertTrue("local only", notification.flags and Notification.FLAG_LOCAL_ONLY != 0)
            assertNotNull("a tap opens M4", notification.contentIntent)
            val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(notification.channelId)
            assertEquals(PlayingNotification.CHANNEL_ID, channel.id)
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)

            val before = onMain { controller.currentPosition }
            notification.actions[2].actionIntent.send()
            waitFor("Seek forward", { "at ${controller.currentPosition}, from $before" }) { controller.currentPosition >= before + 5_000L }
            waitFor("the clock to follow the seek") { clockMatches(controller) }

            if (Build.VERSION.SDK_INT >= 33) {
                waitFor("the media notification") { platformToken() != null }
                val platform = onMain { MediaController(context, platformToken()!!) }
                val state = onMain { platform.playbackState!! }
                assertEquals("no seek-to, so the seek bar can't be dragged", 0L, state.actions and PlaybackState.ACTION_SEEK_TO)
                assertTrue(state.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
                assertTrue(state.actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
                assertEquals(
                    listOf(PlaybackCommands.ACTION_NEXT_FILE to "Next", PlaybackCommands.ACTION_STOP to "Stop"),
                    state.customActions.map { it.action to it.name.toString() },
                )
                assertEquals(listOf(R.drawable.ic_media_next, R.drawable.ic_media_stop), state.customActions.map { it.icon })
                onMain { platform.transportControls.sendCustomAction(PlaybackCommands.ACTION_NEXT_FILE, null) }
            } else {
                notification.actions[0].actionIntent.send()
            }
            waitFor("Next to play the next file") { controller.currentMediaItem?.mediaId == short }

            onMain { playingNotification()!!.deleteIntent }.send()
            waitFor("the connection to drop") { activity.playback.controller == null }
            waitFor("a Stop from outside to close M4") { activity.isFinishing || activity.isDestroyed }
            waitFor("the service to shut") { !serviceRunning() }
            waitFor("the notification to go") { device.mediaNotifications().isEmpty() }
        }
    }

    private fun foregroundState() =
        "running ${serviceRunning()}, foreground ${device.serviceInForeground()}, " +
            "notifications ${device.mediaNotifications().map { n -> n.actions.orEmpty().map { it.title } }}"

    @Test
    @Covers(247)
    fun theServiceRunsInTheForegroundWithTheIdleNotificationWhenNoFileShows() {
        val long = clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            waitFor("the idle notification in the foreground", ::foregroundState) {
                device.serviceInForeground() && device.idleNotification() != null
            }
            val idle = onMain { device.idleNotification()!! }
            assertEquals(listOf("Play", "Stop"), idle.actions.map { it.title.toString() })
            assertEquals(listOf(R.drawable.ic_media_play, R.drawable.ic_media_stop), idle.actions.map { it.getIcon().resId })
            assertArrayEquals(intArrayOf(0, 1), idle.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS))
            assertTrue("no title", idle.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrEmpty())
            assertEquals(R.drawable.ic_notification_icon, idle.smallIcon.resId)
            assertEquals(0xFF111111.toInt(), idle.color)
            assertTrue("local only", idle.flags and Notification.FLAG_LOCAL_ONLY != 0)
            assertEquals(1, device.mediaNotifications().size)

            onMain { activity.playback.open(long, listOf(long)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = onMain { activity.playback.controller!! }
            waitFor("playing", { "state ${controller.playbackState}, error ${controller.playerError}" }) { controller.isPlaying }
            waitFor("the playing notification in its place", ::foregroundState) {
                device.mediaNotifications().size == 1 && playingNotification() != null
            }
            assertTrue(device.serviceInForeground())

            onMain { activity.playback.stop() }
            waitFor("the idle notification in the foreground again", ::foregroundState) {
                device.serviceInForeground() && device.mediaNotifications().size == 1 && device.idleNotification() != null
            }
            assertFalse("M4 stays open", onMain { activity.isFinishing })
        }
    }

    @Test
    @Covers(245)
    fun anExitStopsTheService2sLaterAndAStartWithinThemCancelsTheStop() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            waitFor("the idle notification in the foreground", ::foregroundState) {
                device.serviceInForeground() && device.idleNotification() != null
            }
            val exitedAt = onMain {
                activity.exitFromDrawer()
                SystemClock.elapsedRealtime()
            }
            assertTrue("running right after the exit", serviceRunning())
            waitFor("the service to stop") { !serviceRunning() }
            val stoppedAfter = SystemClock.elapsedRealtime() - exitedAt
            assertTrue("stopped $stoppedAfter ms after the exit", stoppedAfter in 2_000L until 8_000L)
            waitFor("the idle notification to go") { device.mediaNotifications().isEmpty() }
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            waitFor("the idle notification in the foreground", ::foregroundState) {
                device.serviceInForeground() && device.idleNotification() != null
            }
            val since = device.serviceActiveSince()
            // what a screen reopened within the 2 s does first (MainActivity.onCreate)
            onMain {
                activity.exitFromDrawer()
                PlaybackService.start(activity)
            }
            SystemClock.sleep(4_000)
            assertTrue("still running: ${foregroundState()}", serviceRunning() && device.serviceInForeground())
            assertEquals("the same service, never stopped", since, device.serviceActiveSince())
            assertNotNull(device.idleNotification())
        }
    }
}
