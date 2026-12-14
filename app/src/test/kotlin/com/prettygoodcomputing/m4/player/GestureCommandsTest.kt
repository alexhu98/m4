package com.prettygoodcomputing.m4.player

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.playback.RecentlyTouched
import com.prettygoodcomputing.m4.core.playback.SeekAction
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The session commands the player screen's swipes and seek columns send, on a real session over the engine with
 * Media3's fake renderers: the previous and next file with the playing one marked finished on the way, the jump, and
 * the columns' seeks, and every swipe's touch.
 */
@RunWith(RobolectricTestRunner::class)
class GestureCommandsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val clock = FakeClock(true)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private var touchNow = 3_600_000L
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
        screenTouches = RecentlyTouched { touchNow },
        backgroundTouches = RecentlyTouched { touchNow },
    )
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("GestureCommandsTest")
        .setCallback(PlaybackSessionCallback(engine, BluetoothPlayGuard { 10_000_000L }, log, PlayingNotification.platformButtons(context)))
        .build()
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()
    private lateinit var urls: List<String>

    @Before
    fun openAPausedPlaylist() {
        urls = listOf("a.mp4", "b.mp4", "c.mp4").map { name ->
            val file = File(folder.root, name)
            javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(file).toString()
        }
        engine.open(urls[1], urls)
        run(engine.player).untilState(Player.STATE_READY)
        engine.pause()
        settle()
    }

    @After
    fun release() {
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

    private fun send(controller: MediaController, command: SessionCommand, args: Bundle): Int {
        val result = controller.sendCustomCommand(command, args)
        settle()
        RobolectricUtil.runMainLooperUntil { result.isDone }
        return result.get().resultCode
    }

    @Test
    @Covers(156)
    fun previousFilePlaysThePreviousOneAndMarksThePlayingOneFinishedWhenAsked() {
        val m4 = connect()
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.PREVIOUS_FILE, PlaybackCommands.moveArgs(false)))
        assertEquals(urls[0], engine.url)
        assertFalse(files[urls[1]].finished)

        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.PREVIOUS_FILE, PlaybackCommands.moveArgs(true)))
        assertEquals(urls[2], engine.url)
        assertTrue(files[urls[0]].finished)
    }

    @Test
    @Covers(157)
    fun nextFileMarksThePlayingOneFinishedOnlyWhenM4Asks() {
        val m4 = connect()
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.NEXT_FILE, PlaybackCommands.moveArgs(true)))
        assertEquals(urls[2], engine.url)
        assertTrue(files[urls[1]].finished)

        val notification = connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
        send(notification, PlaybackCommands.NEXT_FILE, PlaybackCommands.moveArgs(true))
        assertEquals(urls[0], engine.url)
        assertFalse("the notification's Next file marks nothing", files[urls[2]].finished)
    }

    @Test
    @Covers(155)
    fun jumpSeeksFromTheSavedPositionBySwipeDistanceAndSpeed() {
        val m4 = connect()
        assertEquals(0L, files[urls[1]].position)
        assertEquals(SessionError.ERROR_BAD_VALUE, send(m4, PlaybackCommands.JUMP, Bundle.EMPTY))
        assertEquals(0L, engine.player.currentPosition)
        // 120 px at 1500 px/s: 5 s per 60 px, times 1.5
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.JUMP, PlaybackCommands.jumpArgs(120f, 1500f)))
        assertEquals(15_000L, engine.player.currentPosition)
    }

    @Test
    fun theColumnsSeeksResumeAPausedPlayerAndSetTheSpeedBackToOne() {
        val m4 = connect()
        val transitions = mutableListOf<String?>()
        m4.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += mediaItem?.mediaId
            }
        })
        assertFalse(engine.player.playWhenReady)
        send(m4, PlaybackCommands.STEP_SPEED, Bundle.EMPTY)
        assertEquals(3f, engine.playbackSpeed)
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.SEEK_FORWARD, Bundle.EMPTY))
        assertTrue("a forward seek resumes", engine.player.playWhenReady)
        assertEquals(1f, engine.playbackSpeed)
        val forward = engine.player.currentPosition
        assertTrue("seeked forward to $forward", forward >= PlaybackRules.SEEK_FORWARD_OFFSET_SHORT)

        m4.pause()
        settle()
        send(m4, PlaybackCommands.STEP_SPEED, Bundle.EMPTY)
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.SEEK_BACKWARD, Bundle.EMPTY))
        assertTrue("a backward seek resumes", engine.player.playWhenReady)
        assertEquals(1f, engine.playbackSpeed)
        assertTrue("seeked back from $forward", engine.player.currentPosition < forward)
        assertEquals(urls[1], engine.url)
        assertEquals("M4's controller never shows another file, even for a moment", emptyList<String?>(), transitions)
    }

    // quiet mode's top strip back buttons (PlayerScreenTest has the touch)
    @Test
    fun theBackButtonsCommandCancelsASpeedUpWithoutSeekingOrElseSeeksBack() {
        val m4 = connect()
        engine.seek(SeekAction.SeekTo(120_000L, exact = true))
        settle()
        engine.resume()
        settle()
        send(m4, PlaybackCommands.STEP_SPEED, Bundle.EMPTY)
        send(m4, PlaybackCommands.STEP_SPEED, Bundle.EMPTY)
        assertEquals(6f, engine.playbackSpeed)
        val before = engine.player.currentPosition
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.CANCEL_SPEED_OR_SEEK_BACKWARD, Bundle.EMPTY))
        assertEquals(1f, engine.playbackSpeed)
        assertEquals(1f, engine.player.playbackParameters.speed)
        assertTrue("no seek back from $before", engine.player.currentPosition >= before)

        val playing = engine.player.currentPosition
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.CANCEL_SPEED_OR_SEEK_BACKWARD, Bundle.EMPTY))
        assertTrue("seeked back from $playing", engine.player.currentPosition < playing)
        assertEquals(1f, engine.playbackSpeed)

        val notification = connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
        assertFalse(notification.isSessionCommandAvailable(PlaybackCommands.CANCEL_SPEED_OR_SEEK_BACKWARD))
    }

    @Test
    @Covers(261)
    fun aPlaylistOpenedAfterAStopShowsItsInfoAgain() {
        val m4 = connect()
        m4.stop()
        settle()
        assertEquals(MediaMetadata.EMPTY, session.player.mediaMetadata)

        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.OPEN, PlaybackCommands.openArgs(urls[2], urls)))
        assertEquals("c", session.player.mediaMetadata.title)
    }

    @Test
    @Covers(247)
    fun afterAStopNothingFromOutsideM4PlaysUntilAPlaylistOpens() {
        val m4 = connect()
        m4.stop()
        settle()
        val notification = connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))

        notification.play()
        settle()
        assertFalse("the idle notification's Play", engine.player.playWhenReady)
        notification.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("").build()).build())
        settle()
        assertFalse("a voice play", engine.player.playWhenReady)
        assertFalse("a headset's Next", notification.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, send(notification, PlaybackCommands.SEEK_REPEAT, Bundle.EMPTY))
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, send(notification, PlaybackCommands.NEXT_FILE, Bundle.EMPTY))
        assertTrue(notification.isCommandAvailable(Player.COMMAND_STOP))
        assertFalse(engine.player.playWhenReady)
        assertEquals(urls[1], engine.url)

        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.OPEN, PlaybackCommands.openArgs(urls[2], urls)))
        assertTrue(engine.player.playWhenReady)
        assertTrue(notification.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
    }

    @Test
    fun onlyM4CanSendThePreviousFileJumpAndTheColumnsSeeks() {
        val commands = listOf(
            PlaybackCommands.PREVIOUS_FILE,
            PlaybackCommands.JUMP,
            PlaybackCommands.SEEK_FORWARD,
            PlaybackCommands.SEEK_BACKWARD,
        )
        val notification = connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
        commands.forEach { assertFalse(it.customAction, notification.isSessionCommandAvailable(it)) }
        val m4 = connect()
        commands.forEach { assertTrue(it.customAction, m4.isSessionCommandAvailable(it)) }
    }

    @Test
    @Covers(281)
    fun aSwipesTouchFromM4CountsAndNoOtherControllerMaySendIt() {
        val m4 = connect()
        m4.play()
        settle()
        touchNow += RecentlyTouched.TOUCHED_TIME
        assertFalse(engine.isRecentlyTouched)

        val notification = connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
        assertFalse(notification.isSessionCommandAvailable(PlaybackCommands.TOUCHED))
        assertFalse(engine.isRecentlyTouched)

        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.TOUCHED, Bundle.EMPTY))
        assertTrue(engine.isRecentlyTouched)
    }
}
