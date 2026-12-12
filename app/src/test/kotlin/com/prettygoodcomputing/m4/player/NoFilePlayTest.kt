package com.prettygoodcomputing.m4.player

import android.content.Context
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
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.ListenableFuture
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Play while the session shows no file (no playlist opened yet, one only preloaded, or one a Stop closed), on a real
 * session over the engine with Media3's fake renderers and clock, as in GestureCommandsTest: a Play from outside M4 (the
 * notification's controller, which Media3 also sends the headset's buttons, or another app) and a voice "play" go to
 * M4's screen, as K4's onPlay reaches MainActivity's list, and never to the player; a Pause from outside M4 and M4's own
 * Play, Next and seek repeat play nothing. With a file showing, Play resumes it as before.
 */
@RunWith(RobolectricTestRunner::class)
class NoFilePlayTest {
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
    private var screenPlays = 0
    private val callback = PlaybackSessionCallback(
        engine,
        guard,
        log,
        PlayingNotification.platformButtons(context),
        onPlayWithNoFile = { screenPlays++ },
    )
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("NoFilePlayTest")
        .setCallback(callback)
        .build()
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()

    @After
    fun release() {
        controllers.forEach(MediaController::releaseFuture)
        session.release()
        session.player.release()
    }

    private fun clip(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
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

    private fun send(controller: MediaController, command: SessionCommand, args: Bundle = Bundle.EMPTY): Int {
        val result = controller.sendCustomCommand(command, args)
        settle()
        assertTrue("$command answered", result.isDone)
        return result.get().resultCode
    }

    private fun voicePlay(controller: MediaController) {
        controller.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("").build()).build())
        settle()
    }

    @Suppress("DEPRECATION")
    private fun requestFrom(controller: ControllerInfo): Int =
        callback.onPlayerCommandRequest(session, controller, Player.COMMAND_PLAY_PAUSE)

    // what reaches the screen and the player from each controller while the session shows no file
    private fun assertPlaysGoToTheScreenOnly(state: String) {
        val notification = connectAsTheNotification()
        val m4 = connect()
        val before = screenPlays

        notification.play()
        settle()
        assertEquals("$state: the notification's or a headset's Play", before + 1, screenPlays)
        notification.pause()
        settle()
        assertEquals("$state: a Pause from outside isn't a Play", before + 1, screenPlays)
        assertEquals("$state: another app's Play goes on to Media3", SessionResult.RESULT_SUCCESS, requestFrom(anotherApp()))
        callback.onPlaybackResumption(session, anotherApp(), true)
        assertEquals(before + 2, screenPlays)
        voicePlay(notification)
        assertEquals("$state: a voice play", before + 3, screenPlays)
        m4.play()
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, send(m4, PlaybackCommands.NEXT_FILE))
        assertEquals("$state: M4's own Play isn't sent back to M4", before + 3, screenPlays)
        assertFalse("$state: the player stays paused", engine.player.playWhenReady)

        assertFalse("$state: a headset's Next", notification.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertFalse("$state: a headset's fast forward", notification.isCommandAvailable(Player.COMMAND_SEEK_FORWARD))
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, send(notification, PlaybackCommands.NEXT_FILE))
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, send(notification, PlaybackCommands.SEEK_REPEAT))
        assertFalse("$state: no seek repeat started", engine.isSeekRepeat)
        assertFalse("$state: still paused", engine.player.playWhenReady)
    }

    @Test
    @Covers(265)
    fun beforeAnyPlaylistOpensPlayFromOutsideGoesToTheScreen() {
        assertPlaysGoToTheScreenOnly("nothing opened")
        assertEquals("", engine.url)
    }

    @Test
    @Covers(265)
    fun aPreloadedPlaylistIsNeverPlayedFromOutside() {
        val a = clip("a.mp4")
        engine.prepare(a, listOf(a))
        run(engine.player).untilState(Player.STATE_READY)
        settle()

        assertPlaysGoToTheScreenOnly("preloaded")
        assertTrue(engine.isPreloaded)
        assertEquals(a, engine.url)
    }

    @Test
    @Covers(265)
    fun aPlaylistAStopClosedIsNeverPlayedFromOutside() {
        val a = clip("a.mp4")
        val b = clip("b.mp4")
        val m4 = connect()
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.OPEN, PlaybackCommands.openArgs(a, listOf(a, b))))
        run(engine.player).untilState(Player.STATE_READY)
        m4.stop()
        settle()

        assertPlaysGoToTheScreenOnly("stopped")
        assertEquals(a, engine.url)
    }

    @Test
    @Covers(253)
    fun theBluetoothGuardHoldsBackAPlayFromOutsideButNotAVoicePlay() {
        val notification = connectAsTheNotification()
        guard.onConnected()

        notification.play()
        settle()
        assertEquals(SessionError.ERROR_PERMISSION_DENIED, requestFrom(anotherApp()))
        assertEquals("within 120 s of the connect", 0, screenPlays)

        voicePlay(notification)
        assertEquals("PlayerService.onPlayFromSearch has no guard", 1, screenPlays)

        now += BluetoothPlayGuard.CONNECTION_AND_PLAY_MIN_TIME
        notification.play()
        settle()
        assertEquals(2, screenPlays)
    }

    @Test
    @Covers(252)
    fun withAFileShowingPlayResumesItAndNeverGoesToTheScreen() {
        val a = clip("a.mp4")
        engine.open(a, listOf(a))
        run(engine.player).untilState(Player.STATE_READY)
        engine.pause()
        settle()
        val notification = connectAsTheNotification()

        notification.play()
        settle()
        assertTrue(engine.player.playWhenReady)

        notification.pause()
        settle()
        voicePlay(notification)
        assertTrue("a voice play resumes", engine.player.playWhenReady)
        assertEquals(0, screenPlays)
    }
}
