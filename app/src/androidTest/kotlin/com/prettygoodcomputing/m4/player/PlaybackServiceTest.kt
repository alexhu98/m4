package com.prettygoodcomputing.m4.player

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.UiDevice
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.CarBrowseTree
import com.prettygoodcomputing.m4.testing.Covers
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The media service on a device: MainActivity starts it in the foreground with K4's idle notification, its controller
 * opens a playlist of two local synthetic clips, then play, pause, a voice "play" search through the platform session,
 * and Stop, which brings the idle notification back; an exit stops the service 2 s later. The file that plays is a
 * minute of silence with no video track, since the emulator's hardware video decoder gives no frame without a screen
 * to draw on and the player would never leave buffering; the other is the unit tests' 5 s clip. While no file shows,
 * a Play from outside M4 reaches M4's started list, and with M4 in the background play, seek and skip from outside play
 * nothing. A media browser from outside M4, as Android Auto's, browses the service with M4 closed. A start another app
 * sends stops the service at once with M4 closed, leaves it to a bound browser, and with M4 open changes nothing.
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

    private class Browsed(val root: String, val extras: Map<String, Any?>, val children: List<MediaBrowser.MediaItem>?)

    // a platform media browser, as Android Auto's: the service's root and its children, read before it disconnects
    private fun browse(whileConnected: () -> Unit): Browsed {
        val connected = CountDownLatch(1)
        var refused = false
        val loaded = CountDownLatch(1)
        var children: List<MediaBrowser.MediaItem>? = null
        lateinit var browser: MediaBrowser
        onMain {
            browser = MediaBrowser(
                context,
                ComponentName(context, PlaybackService::class.java),
                object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() = connected.countDown()

                    override fun onConnectionFailed() {
                        refused = true
                        connected.countDown()
                    }
                },
                null,
            )
            browser.connect()
        }
        try {
            assertTrue("the browser gets an answer", connected.await(10, TimeUnit.SECONDS))
            assertFalse("the browser is let in", refused)
            val root = onMain { browser.root }
            val extras = onMain { browser.extras!!.let { e -> e.keySet().associateWith { @Suppress("DEPRECATION") e.get(it) } } }
            onMain {
                browser.subscribe(
                    root,
                    object : MediaBrowser.SubscriptionCallback() {
                        override fun onChildrenLoaded(parentId: String, items: MutableList<MediaBrowser.MediaItem>) {
                            children = items.toList()
                            loaded.countDown()
                        }

                        override fun onError(parentId: String) = loaded.countDown()
                    },
                )
            }
            assertTrue("the root's children load or fail", loaded.await(10, TimeUnit.SECONDS))
            whileConnected()
            return Browsed(root, extras, children)
        } finally {
            onMain { browser.disconnect() }
        }
    }

    private fun assumeNoServiceLeftBound() {
        assertFalse("M4 is closed", serviceRunning())
        val leftUntil = SystemClock.elapsedRealtime() + 15_000
        while (device.serviceAlive() && SystemClock.elapsedRealtime() < leftUntil) SystemClock.sleep(100)
        val left = device.shell("dumpsys activity services ${context.packageName}/${PlaybackService::class.java.name}")
        Log.i("PlaybackServiceTest", "the service before browsing: $left")
        assumeTrue(
            "a service left from an earlier test, still bound, gives an outside browser a released session or none (P4-D108)",
            !device.serviceAlive(),
        )
    }

    @Test
    fun withM4ClosedABrowserFromOutsideGetsK4sRootAndFoldersAndTheServicePostsNothing() {
        val settings = M4Application.folderSettings
        val saved = settings.selectedFolders()
        val folders = listOf("A", "B", "C").map { "content://com.android.externalstorage.documents/tree/primary%3AM4Car$it" }
        settings.setSelectedFolders(folders)
        try {
            assumeNoServiceLeftBound()
            val browsed = browse {
                SystemClock.sleep(1_000)
                assertTrue("the service runs for the browser, not started", device.serviceBound())
                assertEquals("no notification", 0, device.mediaNotifications().size)
                assertFalse("not in the foreground", device.serviceInForeground())
            }

            assertEquals(CarBrowseTree.ROOT_ID, browsed.root)
            assertEquals(true, browsed.extras["android.media.browse.AUTO_TABS_OPT_IN_HINT"])
            assertEquals(true, browsed.extras["android.media.browse.CONTENT_STYLE_SUPPORTED"])
            assertEquals(1, browsed.extras["android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"])
            assertEquals(1, browsed.extras["android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"])
            assertEquals("no search, as K4", false, browsed.extras["android.media.browse.SEARCH_SUPPORTED"])
            // below Android 9 Media3's legacy service can't tell a platform browser's later calls apart, so it answers
            // only a MediaBrowserCompat's, as Android Auto's
            if (Build.VERSION.SDK_INT >= 28) {
                val children = browsed.children!!
                assertEquals(folders.drop(1), children.map { it.mediaId })
                assertEquals(listOf("M4CarB", "M4CarC"), children.map { it.description.title.toString() })
                assertTrue("folders open", children.all { it.isBrowsable && !it.isPlayable })
            }
        } finally {
            settings.setSelectedFolders(saved)
        }
    }

    private fun foregroundState() =
        "running ${serviceRunning()}, foreground ${device.serviceInForeground()}, " +
            "notifications ${device.mediaNotifications().map { n -> n.actions.orEmpty().map { it.title } }}"

    @Test
    @Covers(240, 247)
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
                val exitStart = SystemClock.elapsedRealtime()
                activity.exitFromDrawer()
                exitStart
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

    // the idle notification's platform session, as a car or Android's own media controls reach it
    private fun platformControls() = onMain {
        @Suppress("DEPRECATION")
        val token = device.idleNotification()!!.extras.getParcelable<android.media.session.MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)!!
        MediaController(context, token).transportControls
    }

    // each Play from outside M4: the idle notification's, a media key through the service as a headset's once Android
    // routes it to M4's session (which it does only after M4 played), a car's and a voice "play"
    private fun outsidePlays(): List<Pair<String, () -> Unit>> = listOf(
        "the idle notification's Play" to { onMain { device.idleNotification()!!.actions[0].actionIntent }.send() },
        "a car's Play" to { platformControls().play() },
        "a voice play" to { platformControls().playFromSearch("", null) },
    )

    @Test
    @Covers(265)
    fun withNoFileShowingAPlayFromOutsideGoesToTheListAndWithM4InTheBackgroundNothingPlays() {
        val long = clip("silence-1min.mp4", "long.mp4")
        SystemClock.sleep((BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        assertFalse("past the Bluetooth guard's first 120 s after boot", M4Application.bluetoothPlayGuard.blocksPlay())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            onMain { activity.playback.prepare(long, listOf(long)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = onMain { activity.playback.controller!! }
            waitFor("the idle notification in the foreground", ::foregroundState) {
                device.serviceInForeground() && device.idleNotification() != null
            }

            val plays = AtomicInteger()
            val screen = onMain { PlaybackService.screen!! }
            onMain {
                PlaybackService.screen = object : PlaybackService.Screen {
                    override fun sessionStopped() = screen.sessionStopped()

                    override fun play() {
                        plays.incrementAndGet()
                        screen.play()
                    }
                }
            }
            try {
                outsidePlays().forEachIndexed { index, (what, play) ->
                    play()
                    waitFor("$what to reach the list", { "${plays.get()} reached it" }) { plays.get() == index + 1 }
                }
            } finally {
                onMain { PlaybackService.screen = screen }
            }
            assertFalse("the list has no folder, so nothing to play", onMain { activity.playerShown })

            UiDevice.getInstance(device.instrumentation).pressHome()
            waitFor("M4's screen to stop") { PlaybackService.screen == null }
            outsidePlays().forEach { (_, play) -> play() }
            platformControls().apply {
                skipToNext()
                skipToPrevious()
                fastForward()
                rewind()
                seekTo(30_000L)
            }
            SystemClock.sleep(3_000)

            assertNull("nothing plays", playingNotification())
            assertFalse(onMain { controller.playWhenReady })
            assertNull("the session still shows no file", onMain { controller.currentMediaItem })
            assertFalse("M4 didn't come back", onMain { activity.playerShown })
            assertTrue("the service stays with the idle notification: ${foregroundState()}", serviceRunning() && device.idleNotification() != null)
            assertEquals(3, plays.get())
        }
    }

    // another app's start, as the shell sends it, which Android ends M4 for unless the service then goes to the
    // foreground (P4-D115)
    private fun startFromOutside(action: String) =
        device.shell("am start-foreground-service -n ${context.packageName}/${PlaybackService::class.java.name} -a $action")

    private fun refusedStarts(): Int = device.shell("logcat -d -e start.M4.didn.t.send").lines().count { it.contains("a start M4 didn't send") }

    private fun shutdownNotificationShown() =
        context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == SHUTDOWN_NOTIFICATION_ID }

    // Android ends an app at once when a service it started for the foreground stops before going there
    private fun startFromOutsideAndWaitForItsStop(action: String) {
        val before = refusedStarts()
        startFromOutside(action)
        waitFor("$action: the service to take the start") { refusedStarts() > before }
        waitFor("$action: the service to stop", ::foregroundState) { !serviceRunning() }
        SystemClock.sleep(2_000)
        assertFalse("$action: still stopped", serviceRunning())
        assertEquals("$action: no notification", 0, device.mediaNotifications().size)
        assertFalse("$action: the shutdown notification went", shutdownNotificationShown())
    }

    @Test
    fun withM4ClosedAStartFromAnotherAppStopsTheServiceAtOnceAndM4Lives() {
        assertFalse("M4 is closed", serviceRunning())
        startFromOutsideAndWaitForItsStop(UNKNOWN_ACTION)
        startFromOutsideAndWaitForItsStop(M4_START_ACTION)
        startFromOutsideAndWaitForItsStop(Intent.ACTION_MEDIA_BUTTON)
    }

    @Test
    fun withOnlyABrowserBoundAStartFromAnotherAppLeavesTheServiceToTheBrowser() {
        assertFalse("M4 is closed", serviceRunning())
        if (device.serviceBound()) {
            Log.i("PlaybackServiceTest", "a service left bound from an earlier test, with no session (P4-D108, P4-D113)")
            startFromOutsideAndWaitForItsStop(UNKNOWN_ACTION)
            return
        }
        browse {
            startFromOutsideAndWaitForItsStop(UNKNOWN_ACTION)
            assertTrue("the service lives on for the browser", device.serviceBound())
        }
    }

    @Test
    fun withM4OpenAStartFromAnotherAppKeepsTheIdleNotificationInTheForeground() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            waitFor("the idle notification in the foreground", ::foregroundState) {
                device.serviceInForeground() && device.idleNotification() != null
            }
            val since = device.serviceActiveSince()
            for (action in listOf(UNKNOWN_ACTION, M4_START_ACTION)) {
                val before = refusedStarts()
                startFromOutside(action)
                waitFor("$action: the service to take the start") { refusedStarts() > before }
            }
            SystemClock.sleep(2_000)
            assertTrue("still running in the foreground: ${foregroundState()}", serviceRunning() && device.serviceInForeground())
            assertEquals("the same service", since, device.serviceActiveSince())
            assertNotNull(device.idleNotification())
            assertFalse("M4 stays open", onMain { activity.isFinishing })
        }
    }

    private companion object {
        const val UNKNOWN_ACTION = "com.example.UNKNOWN"
        const val M4_START_ACTION = "com.prettygoodcomputing.m4.player.START"
        const val SHUTDOWN_NOTIFICATION_ID = 200
    }
}
