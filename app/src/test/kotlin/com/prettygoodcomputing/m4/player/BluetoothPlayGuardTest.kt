package com.prettygoodcomputing.m4.player

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.Process
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/**
 * K4's Bluetooth play guard on a real media session over the engine (Media3's fake renderers and clock, as in
 * SessionPlayerTest), with real ACL broadcasts and a clock the test sets: Play from the notification's controller (which
 * Media3 also sends the headset's buttons) or another app is ignored for 120 s after a device connects; M4's own
 * controller, Pause and a voice "play" are not.
 */
@RunWith(RobolectricTestRunner::class)
class BluetoothPlayGuardTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val clock = FakeClock(true)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val renderers = RenderersFactory { handler, video, audio, _, _ ->
        val clockHandler = clock.createHandler(handler.looper, null)
        arrayOf(FakeVideoRenderer(clockHandler, video), FakeAudioRenderer(clockHandler, audio))
    }
    private val engine = PlayerEngine(
        context,
        files,
        FolderSettings(stores),
        resolve = { it },
        log = log,
        endCloser = PlaylistEndCloser(FakeTimers()) {},
        timers = ClockTimers(clock, Looper.getMainLooper()),
        elapsedRealtime = clock::elapsedRealtime,
        builder = ExoPlayer.Builder(context, renderers).setClock(clock),
    )
    private var now = 10_000_000L
    private val guard = BluetoothPlayGuard { now }
    private val watch = BluetoothWatch(guard, BluetoothBattery())
    private val callback = PlaybackSessionCallback(engine, guard, log, PlayingNotification.platformButtons(context))
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("BluetoothPlayGuardTest")
        .setCallback(callback)
        .build()
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()

    @Before
    fun openAPausedPlaylist() {
        watch.register(context)
        val file = File(folder.root, "a.mp4")
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        val url = Uri.fromFile(file).toString()
        engine.open(url, listOf(url))
        run(engine.player).untilState(Player.STATE_READY)
        engine.pause()
        settle()
    }

    @After
    fun release() {
        watch.unregister(context)
        controllers.forEach(MediaController::releaseFuture)
        session.release()
        session.player.release()
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        run(engine.player).untilPendingCommandsAreFullyHandled()
    }

    private fun connect(hints: Bundle = Bundle.EMPTY): MediaController {
        val future = MediaController.Builder(context, session.token).setConnectionHints(hints).buildAsync()
        controllers += future
        repeat(100) { if (!future.isDone) shadowOf(Looper.getMainLooper()).idle() }
        assertTrue("the controller connects", future.isDone)
        return future.get()
    }

    // the controller Media3's notification connects with, and the one it sends the headset's buttons through
    private fun connectAsTheNotification(): MediaController =
        connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))

    private fun anotherApp(): ControllerInfo = ControllerInfo.createTestOnlyControllerInfo(
        "com.example.car",
        1,
        Process.myUid() + 1,
        MediaLibraryInfo.VERSION_INT,
        0,
        false,
        Bundle.EMPTY,
        false,
    )

    private fun m4PlatformController(): ControllerInfo = ControllerInfo.createTestOnlyControllerInfo(
        context.packageName,
        Process.myPid(),
        Process.myUid(),
        ControllerInfo.LEGACY_CONTROLLER_VERSION,
        0,
        false,
        Bundle.EMPTY,
        false,
    )

    private fun bluetooth(action: String) {
        context.sendBroadcast(Intent(action))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun press(controller: MediaController, play: Boolean) {
        if (play) controller.play() else controller.pause()
        settle()
    }

    @Suppress("DEPRECATION")
    private fun requestFrom(controller: ControllerInfo): Int =
        callback.onPlayerCommandRequest(session, controller, Player.COMMAND_PLAY_PAUSE)

    @Test
    @Covers(253)
    fun playFromOutsideM4IsIgnoredFor120SecondsAfterABluetoothDeviceConnects() {
        val notification = connectAsTheNotification()
        val m4 = connect()
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        val connectedAt = now

        press(notification, play = true)
        assertFalse("the notification's (and headset's) Play is ignored", engine.player.playWhenReady)
        assertEquals(SessionError.ERROR_PERMISSION_DENIED, requestFrom(anotherApp()))
        assertEquals("a media button passed on in M4's process", SessionError.ERROR_PERMISSION_DENIED, requestFrom(m4PlatformController()))

        press(m4, play = true)
        assertTrue("M4's own Play goes through", engine.player.playWhenReady)
        press(notification, play = false)
        assertFalse("Pause is never blocked", engine.player.playWhenReady)

        now = connectedAt + BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME - 1
        press(notification, play = true)
        assertFalse("still within 120 s", engine.player.playWhenReady)

        now = connectedAt + BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME
        assertEquals(SessionResult.RESULT_SUCCESS, requestFrom(anotherApp()))
        press(notification, play = true)
        assertTrue("120 s after the connect, Play goes through", engine.player.playWhenReady)
    }

    @Test
    @Covers(253)
    fun aDisconnectLiftsTheGuard() {
        val notification = connectAsTheNotification()
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        assertEquals(SessionError.ERROR_PERMISSION_DENIED, requestFrom(anotherApp()))
        now += 1_000L
        bluetooth(BluetoothDevice.ACTION_ACL_DISCONNECTED)

        press(notification, play = true)

        assertTrue(engine.player.playWhenReady)
    }

    @Test
    @Covers(253)
    fun aVoicePlayStillResumesRightAfterAConnect() {
        val notification = connectAsTheNotification()
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        assertEquals(SessionError.ERROR_PERMISSION_DENIED, requestFrom(anotherApp()))

        notification.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("").build()).build())
        settle()

        assertTrue("PlayerService.onPlayFromSearch has no guard", engine.player.playWhenReady)
    }

    @Test
    @Covers(253)
    fun theServiceWatchesBluetoothFromItsCreateToItsDestroy() {
        val appGuard = M4Application.bluetoothPlayGuard
        ShadowSystemClock.advanceBy(Duration.ofMillis(BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME))
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        assertFalse("no service, no watch", appGuard.blocksPlay())

        val service = Robolectric.buildService(PlaybackService::class.java).create()
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        assertTrue("seen while the service runs", appGuard.blocksPlay())
        bluetooth(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        assertFalse(appGuard.blocksPlay())

        service.destroy()
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        assertFalse("not seen once the service is gone", appGuard.blocksPlay())
    }

    @Test
    @Covers(253)
    fun aNewServiceStartsTheGuardOverAsK4sField() {
        val appGuard = M4Application.bluetoothPlayGuard
        ShadowSystemClock.advanceBy(Duration.ofMillis(BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME))
        val first = Robolectric.buildService(PlaybackService::class.java).create()
        bluetooth(BluetoothDevice.ACTION_ACL_CONNECTED)
        first.destroy()
        bluetooth(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        assertTrue("the disconnect went unseen", appGuard.blocksPlay())

        val second = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            assertFalse("the connect the first service saw is gone", appGuard.blocksPlay())
        } finally {
            second.destroy()
        }
    }
}
