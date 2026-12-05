package com.prettygoodcomputing.m4.player

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.core.os.bundleOf
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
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
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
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
 * Seek repeat and speed through the session, on a real session over the engine with Media3's fake renderers and a fake
 * clock that also drives the engine's timers: the commands M4's player screen sends, the one other controllers may
 * send, and the repeat, fast and speed the controller reads back from the session's extras, which the session is given
 * as PlaybackService gives them. The playlist is a grey 16x16 frame at 1 fps for 960 s, every frame a key frame, then
 * a 5 s clip.
 */
@RunWith(RobolectricTestRunner::class)
class SeekRepeatCommandsTest {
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
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("SeekRepeatCommandsTest")
        .setCallback(PlaybackSessionCallback(engine, BluetoothPlayGuard { 10_000_000L }, log, PlayingNotification.platformButtons(context)))
        .setSessionExtras(engine.seekRepeatState.toBundle())
        .build()
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()
    private val seekTargets = mutableListOf<Long>()
    private lateinit var urls: List<String>

    @Before
    fun openAPausedPlaylist() {
        engine.seekRepeatListener = { session.setSessionExtras(it.toBundle()) }
        urls = listOf("a.mp4" to "long-16min.mp4", "b.mp4" to "short-5s.mp4").map { (name, clip) ->
            val file = File(folder.root, name)
            javaClass.getResourceAsStream("/clips/$clip")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(file).toString()
        }
        engine.open(urls[0], urls)
        run(engine.player).untilState(Player.STATE_READY)
        engine.pause()
        settle()
        engine.player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) seekTargets += newPosition.positionMs
            }
        })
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
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun connect(hints: Bundle = Bundle.EMPTY): MediaController {
        val future = MediaController.Builder(context, session.token).setConnectionHints(hints).buildAsync()
        controllers += future
        repeat(100) { if (!future.isDone) shadowOf(Looper.getMainLooper()).idle() }
        assertTrue("the controller connects", future.isDone)
        return future.get()
    }

    private fun connectNotification() = connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))

    private fun send(controller: MediaController, command: SessionCommand): Int {
        val result = controller.sendCustomCommand(command, Bundle.EMPTY)
        settle()
        return result.get().resultCode
    }

    private fun readBack(controller: MediaController) = SeekRepeatState.of(controller.sessionExtras)

    private fun seeksUntil(count: Int) = RobolectricUtil.runMainLooperUntil { seekTargets.size >= count }

    // a stopped repeat leaves its count of 1, so the next ready runs one more seek, as K4 (P3-D42); none follow it
    private fun assertTheRepeatStopped() {
        val seeks = seekTargets.size
        clock.advanceTime(2_000L)
        settle()
        val later = seekTargets.size
        clock.advanceTime(2_000L)
        settle()
        assertTrue("${later - seeks} seeks after the repeat stopped", later - seeks <= 1)
        assertEquals("no seek 2 s after the repeat stopped", later, seekTargets.size)
    }

    private val speed get() = engine.player.playbackParameters.speed

    @Test
    @Covers(129)
    fun forwardAndBackwardRepeatsSeekAboutEveryThreeHundredMillisecondsUntilCancelled() {
        val m4 = connect()
        val start = clock.elapsedRealtime()
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT))
        seeksUntil(4)

        val steps = seekTargets.take(4).zipWithNext { from, to -> to - from }
        assertTrue("$seekTargets", seekTargets.first() in 30_000L..31_000L && steps.all { it in 30_000L..31_000L })
        assertTrue("took ${clock.elapsedRealtime() - start} ms", clock.elapsedRealtime() - start in 900L..1_500L)
        assertTrue("the repeat resumed the player", engine.player.playWhenReady)
        assertEquals(SeekRepeatState(repeat = true, forward = true), readBack(m4))

        // a second long press while forward seeks are counted makes the repeat fast, which seeks twice as far
        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        assertEquals(SeekRepeatState(repeat = true, forward = true, fast = true), readBack(m4))
        val fastFrom = seekTargets.size
        seeksUntil(fastFrom + 3)
        val fastSteps = seekTargets.drop(fastFrom).zipWithNext { from, to -> to - from }
        assertTrue("$fastSteps", fastSteps.all { it in 60_000L..61_000L })

        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.CANCEL_SEEK_REPEAT))
        assertFalse(readBack(m4).repeat)
        assertFalse(readBack(m4).fast)
        assertTheRepeatStopped()

        engine.seek(SeekAction.SeekTo(600_000L))
        settle()
        val backFrom = seekTargets.size
        assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.SEEK_BACKWARD_REPEAT))
        seeksUntil(backFrom + 4)
        val backSteps = seekTargets.drop(backFrom).zipWithNext { from, to -> to - from }
        assertTrue("$backSteps", backSteps.all { it in -15_000L..-14_000L })
        assertEquals(SeekRepeatState(repeat = true, forward = false), readBack(m4))

        send(m4, PlaybackCommands.CANCEL_SEEK_REPEAT)
        assertEquals(SeekRepeatState(), readBack(m4))
        assertTheRepeatStopped()
    }

    @Test
    @Covers(131)
    fun speedStepsOneThreeSixOneCancelsARepeatAndIsSetAgainOnEveryResume() {
        val m4 = connect()
        m4.play()
        settle()
        assertEquals(1f, speed)

        val steps = (1..3).map {
            assertEquals(SessionResult.RESULT_SUCCESS, send(m4, PlaybackCommands.STEP_SPEED))
            assertEquals("the player plays at the speed read back", readBack(m4).speed, speed)
            speed
        }
        assertEquals(listOf(3f, 6f, 1f), steps)

        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        assertTrue(readBack(m4).repeat)
        send(m4, PlaybackCommands.STEP_SPEED)
        assertFalse("a speed step stops the repeat", readBack(m4).repeat)
        assertEquals(3f, readBack(m4).speed)
        assertTheRepeatStopped()

        // paused, a step is kept and the player takes it when it resumes
        m4.pause()
        settle()
        send(m4, PlaybackCommands.STEP_SPEED)
        assertEquals(6f, readBack(m4).speed)
        assertEquals(3f, speed)
        m4.play()
        settle()
        assertEquals(6f, speed)

        // and on every resume after that, as K4's resumeInternal sets it each time
        engine.player.setPlaybackSpeed(1f)
        m4.pause()
        settle()
        m4.play()
        settle()
        assertEquals(6f, speed)
    }

    @Test
    fun aSeekFromAMediaButtonALongPressOrAStopSetsTheSpeedBackToOne() {
        val m4 = connect()
        m4.play()
        settle()
        send(m4, PlaybackCommands.STEP_SPEED)
        assertEquals(3f, speed)

        m4.seekToNext()
        settle()
        assertEquals(1f, speed)
        assertEquals(1f, readBack(m4).speed)

        send(m4, PlaybackCommands.STEP_SPEED)
        m4.seekToPrevious()
        settle()
        assertEquals(1f, speed)

        send(m4, PlaybackCommands.STEP_SPEED)
        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        assertEquals("a forward long press sets the speed back to 1x too", 1f, speed)
        send(m4, PlaybackCommands.CANCEL_SEEK_REPEAT)

        send(m4, PlaybackCommands.STEP_SPEED)
        send(m4, PlaybackCommands.SEEK_BACKWARD_REPEAT)
        assertEquals("a backward long press sets the speed back to 1x too", 1f, speed)
        send(m4, PlaybackCommands.CANCEL_SEEK_REPEAT)

        send(m4, PlaybackCommands.STEP_SPEED)
        m4.stop()
        settle()
        assertEquals(1f, engine.playbackSpeed)
    }

    @Test
    fun theReadBackFollowsARepeatThatAPauseATapOrAnotherFileEnds() {
        val m4 = connect()
        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        assertTrue(readBack(m4).repeat)
        m4.pause()
        settle()
        assertFalse("a pause stops the repeat", readBack(m4).repeat)

        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        assertTrue(readBack(m4).fast)
        m4.seekToPrevious()
        settle()
        assertFalse("a tap stops the repeat", readBack(m4).repeat)
        assertFalse(readBack(m4).fast)

        files.update(urls[1]) { it.copy(duration = 5_000L) }
        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        send(m4, PlaybackCommands.SEEK_FORWARD_REPEAT)
        assertTrue(readBack(m4).fast)
        engine.playNext()
        settle()
        assertTrue(readBack(m4).repeat)
        assertFalse("Next to a file under 3 min turns fast off", readBack(m4).fast)
    }

    @Test
    fun seekRepeatStopsOrStartsARepeatFromTheNotificationAndOnlyM4SendsTheRest() {
        val notification = connectNotification()
        assertTrue(notification.isSessionCommandAvailable(PlaybackCommands.SEEK_REPEAT))
        listOf(
            PlaybackCommands.SEEK_FORWARD_REPEAT,
            PlaybackCommands.SEEK_BACKWARD_REPEAT,
            PlaybackCommands.CANCEL_SEEK_REPEAT,
            PlaybackCommands.STEP_SPEED,
        ).forEach {
            assertFalse(it.customAction, notification.isSessionCommandAvailable(it))
        }
        assertFalse(notification.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))

        assertEquals(SessionResult.RESULT_SUCCESS, send(notification, PlaybackCommands.SEEK_REPEAT))
        assertTrue(engine.isSeekRepeat)
        assertTrue(engine.isSeekForwardRepeat)
        assertEquals(SessionResult.RESULT_SUCCESS, send(notification, PlaybackCommands.SEEK_REPEAT))
        assertFalse(engine.isSeekRepeat)

        val m4 = connect()
        assertTrue(m4.isSessionCommandAvailable(PlaybackCommands.SEEK_REPEAT))
        assertTrue(m4.isSessionCommandAvailable(PlaybackCommands.STEP_SPEED))
        assertFalse(m4.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))
    }
}
