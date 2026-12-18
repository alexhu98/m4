package com.prettygoodcomputing.m4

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
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.playback.RecentlyTouched
import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.core.playback.SeekAction
import com.prettygoodcomputing.m4.core.player.VolumeKey
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.player.PlaybackCommands
import com.prettygoodcomputing.m4.player.PlaybackConnection
import com.prettygoodcomputing.m4.player.PlaybackSessionCallback
import com.prettygoodcomputing.m4.player.PlayerEngine
import com.prettygoodcomputing.m4.player.PlayerScreenState
import com.prettygoodcomputing.m4.player.PlayingNotification
import com.prettygoodcomputing.m4.player.SeekLog
import com.prettygoodcomputing.m4.player.SessionPlayer
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * MainActivity.onRemoteCommand with the player showing, on Robolectric: the commands go through M4's own controller
 * (PlaybackConnection) to a real session over the engine, with Media3's fake renderers and a fake clock, as
 * GestureCommandsTest, and the overlay shows on the player screen's state as K4's showControls; the pinch and the
 * volume keys reach the screen's state, whose own two fingers and keys PinchAndTwistTest and PlayerVolumeTest drive.
 * With the list showing nothing reaches the player, and only K4's list filter's commands reach the list's side, which
 * ListRemoteCommandsTest drives on MainActivity. long-16min.mp4 is a grey 16x16 frame at 1 fps for 960 s. The engine's clock runs on while the
 * player plays, so the seeks are read from SeekLog, where they were asked to go, not from where the player is after a
 * settle. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRemoteCommandsTest {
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
    private var touchNow = 3_600_000L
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
    private val player get() = engine.player
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("ScreenRemoteCommandsTest")
        .setCallback(PlaybackSessionCallback(engine, BluetoothPlayGuard { 10_000_000L }, log, PlayingNotification.platformButtons(context)))
        .setSessionExtras(engine.seekRepeatState.toBundle())
        .build()
        .also { session -> engine.seekRepeatListener = { session.setSessionExtras(it.toBundle()) } }
    private val connection = PlaybackConnection(context, files, log) { session.token }
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()

    private var shown: PlayerScreenState? = newState()
    private var quiet = false

    // each close to the list, true when to the blank screen, and each file Blank's rewind selected
    private val closes = mutableListOf<Boolean>()
    private val selected = mutableListOf<String>()

    // what reached the list's side, with the list showing
    private val listCalls = mutableListOf<String>()
    private val listCommands = object : ScreenRemoteCommands.RemoteList {
        override fun playLastItem() {
            listCalls += "play"
        }

        override fun selectAdjacent(direction: Int, distance: Float, velocity: Float) {
            listCalls += "adjacent $direction"
        }

        override fun selectOpposite() {
            listCalls += "opposite"
        }

        override fun exit() {
            listCalls += "exit"
        }

        override fun blank() {
            listCalls += "blank"
        }

        override fun pressVolumeKey(key: VolumeKey) {
            listCalls += "volume $key"
        }
    }
    private val commands = ScreenRemoteCommands(connection, { shown }, { quiet }, { closes += it }, { selected += it }, listCommands)

    @After
    fun release() {
        controllers.forEach(MediaController::releaseFuture)
        connection.release()
        session.release()
        engine.release()
        // the release's Compose state writes reach recomposition before Robolectric resets the looper (P4-D94)
        shadowOf(Looper.getMainLooper()).idle()
    }

    // the overlay's 30 s on a time of its own, which stands still: the playing engine's clock runs on whenever its
    // playback thread waits, so on a slow runner it passed 30 s before a pause or a resume took hold
    private fun newState() = PlayerScreenState(now = { 0L })

    private fun long(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun settle() {
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idle()
            run(player).untilPendingCommandsAreFullyHandled()
        }
    }

    private fun runFor(millis: Long) {
        val start = clock.elapsedRealtime()
        RobolectricUtil.runMainLooperUntil { clock.elapsedRealtime() >= start + millis }
    }

    private fun remote(command: RemoteCommand) {
        commands.onRemoteCommand(command)
        settle()
    }

    private fun remote(name: String) = remote(RemoteCommand.Plain(name))

    private val overlayShown: Boolean
        get() = shown!!.overlayShown

    private val seekBarShown: Boolean
        get() = shown!!.content(connection, "").seekBarShown

    // the player screen opened on a and b through M4's controller, playing at about 2 min into a, its record's
    // position where the seek put it, the overlay hidden
    private fun playingAt2Min(): Pair<String, String> {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        connection.open(a, listOf(a, b))
        RobolectricUtil.runMainLooperUntil { engine.url == a }
        run(player).untilState(Player.STATE_READY)
        engine.seek(SeekAction.SeekTo(120_000L))
        run(player).untilPositionAtLeast(120_500L)
        settle()
        assertEquals(a, connection.url)
        assertTrue(connection.isPlaying)
        assertFalse(overlayShown)
        return a to b
    }

    @Test
    @Covers(325, 326)
    fun pausePausesAPlayingPlayerWithTheOverlayAndItsSeekBarAndPlayResumesIt() {
        playingAt2Min()

        remote(RemoteProtocol.COMMAND_PAUSE)
        assertFalse(player.playWhenReady)
        assertTrue(overlayShown)
        assertTrue(seekBarShown)

        shown = newState()
        remote(RemoteProtocol.COMMAND_PAUSE)
        assertFalse(player.playWhenReady)
        assertFalse("a paused player is left as it is", overlayShown)

        remote(RemoteProtocol.COMMAND_PLAY)
        assertTrue(player.playWhenReady)
        assertTrue(overlayShown)
        assertTrue(seekBarShown)
    }

    @Test
    @Covers(320)
    fun aTapPlaysWhenPausedSeeksForwardWhenPlayingWithTheOverlayButNoSeekBarAndLeavesARepeatAlone() {
        playingAt2Min()
        remote(RemoteProtocol.COMMAND_PAUSE)
        val seeks = SeekLog(player, clock)

        shown = newState()
        remote(RemoteProtocol.COMMAND_TAP)
        assertTrue(player.playWhenReady)
        assertEquals("no seek on the play", 0, seeks.size)
        assertTrue(overlayShown)
        assertTrue(seekBarShown)

        shown = newState()
        remote(RemoteProtocol.COMMAND_TAP)
        assertOneSeekBy(PlaybackRules.seekForwardOffset(960_000L).toLong(), seeks)
        assertTrue(overlayShown)
        assertFalse(seekBarShown)

        remote(RemoteProtocol.COMMAND_REPEAT_START)
        shown = newState()
        remote(RemoteProtocol.COMMAND_TAP)
        assertTrue(engine.isSeekRepeat)
        assertFalse("no seek of its own", overlayShown)
    }

    @Test
    @Covers(321)
    fun aBackTapSeeksBackwardWithTheOverlayButNoSeekBarUnlessARepeatRuns() {
        playingAt2Min()
        val seeks = SeekLog(player, clock)

        remote(RemoteProtocol.COMMAND_BACK_TAP)

        assertOneSeekBy(-PlaybackRules.seekBackwardOffset(960_000L).toLong(), seeks)
        assertTrue(overlayShown)
        assertFalse(seekBarShown)
        remote(RemoteProtocol.COMMAND_REPEAT_START)
        val repeating = player.currentPosition
        shown = newState()
        remote(RemoteProtocol.COMMAND_BACK_TAP)
        assertTrue(engine.isSeekRepeat)
        assertTrue(player.currentPosition >= repeating)
        assertFalse(overlayShown)
    }

    @Test
    @Covers(324)
    fun aHoldGoesBackTo10sBeforeWhereItsTapStartedAndPauses() {
        val (a, _) = playingAt2Min()
        val start = files[a].position
        val seeks = SeekLog(player, clock)
        remote(RemoteProtocol.COMMAND_TAP)
        assertTrue("the tap sought on", files[a].position > start)
        runFor(1_000L)
        shown = newState()

        remote(RemoteProtocol.COMMAND_HOLD_PAUSE)

        assertFalse(player.playWhenReady)
        assertEquals(2, seeks.size)
        val (tap, hold) = seeks.seeks
        val marked = hold.to + RemoteStarts.HOLD_REWIND
        assertTrue("marked $marked", marked in start..tap.to - tap.step)
        assertTrue("saved ${files[a].position}", files[a].position in hold.to..hold.to + PLAY_ON)
        assertTrue(overlayShown)
    }

    @Test
    @Covers(324)
    fun aHoldAfterTheRepeatMovedOnPutsTheTappedFileBackWithItsFinishedMarkAndPauses() {
        val (a, b) = playingAt2Min()
        val start = files[a].position
        remote(RemoteProtocol.COMMAND_TAP)
        remote(RemoteProtocol.COMMAND_REPEAT_START)
        engine.seek(SeekAction.PlayNext(finishedAt = 957_000L))
        settle()
        assertEquals(b, engine.url)
        assertTrue(files[a].finished)

        remote(RemoteProtocol.COMMAND_HOLD_PAUSE)

        assertFalse(player.playWhenReady)
        assertFalse(engine.isSeekRepeat)
        assertEquals(b, engine.url)
        assertEquals(start - RemoteStarts.HOLD_REWIND, files[a].position)
        assertFalse("the finished mark as the tap found it", files[a].finished)
    }

    @Test
    @Covers(332)
    fun aSwipeGoesFromWhereItsTapStartedWithTheOverlayAndItsSeekBar() {
        val (a, _) = playingAt2Min()
        val start = files[a].position
        val seeks = SeekLog(player, clock)
        remote(RemoteProtocol.COMMAND_TAP)
        val offset = PlaybackRules.seekForwardOffset(960_000L)
        assertTrue("the tap sought on", player.currentPosition >= start + offset)
        shown = newState()

        // 120 px with no speed jumps 10 s, here from before the tap's seek, within 1.5 s of it
        remote(RemoteCommand.Jump(120f, 0f))

        assertEquals(2, seeks.size)
        val (tap, jump) = seeks.seeks
        val from = jump.to - 10_000L
        assertTrue("from $from", from in start..tap.to - tap.step)
        assertTrue(overlayShown)
        assertTrue(seekBarShown)
    }

    @Test
    @Covers(338)
    fun theHoldsRepeatStartsAt1xFastGoesOnAndOffWithTheOverlayButNoSeekBar() {
        playingAt2Min()
        connection.stepSpeed()
        settle()
        assertEquals(PlaybackRules.stepSpeed(PlaybackRules.PLAYBACK_SPEED_NORMAL), engine.playbackSpeed)

        remote(RemoteProtocol.COMMAND_REPEAT_START)
        assertTrue(engine.isSeekRepeat)
        assertFalse(engine.isSeekRepeatFast)
        assertEquals(PlaybackRules.PLAYBACK_SPEED_NORMAL, engine.playbackSpeed)
        assertTrue(overlayShown)
        assertFalse(seekBarShown)

        remote(RemoteProtocol.COMMAND_REPEAT_FAST_ON)
        assertTrue(engine.isSeekRepeatFast)
        remote(RemoteProtocol.COMMAND_REPEAT_FAST_OFF)
        assertFalse(engine.isSeekRepeatFast)
        assertTrue(engine.isSeekRepeat)

        remote(RemoteProtocol.COMMAND_TAP_RELEASE)
        assertFalse(engine.isSeekRepeat)
        remote(RemoteProtocol.COMMAND_REPEAT_FAST_ON)
        assertTrue("fast on starts the repeat", engine.isSeekRepeat)
        assertTrue(engine.isSeekRepeatFast)
    }

    @Test
    @Covers(323)
    fun theLiftStopsARepeatWithTheOverlayAndInTheListDoesNothing() {
        playingAt2Min()
        remote(RemoteProtocol.COMMAND_REPEAT_START)
        assertTrue(engine.isSeekRepeat)
        shown = newState()

        remote(RemoteProtocol.COMMAND_TAP_RELEASE)
        assertFalse(engine.isSeekRepeat)
        assertTrue(overlayShown)
        assertTrue(seekBarShown)

        shown = newState()
        remote(RemoteProtocol.COMMAND_TAP_RELEASE)
        assertFalse("with no repeat the lift shows nothing", overlayShown)

        remote(RemoteProtocol.COMMAND_REPEAT_START)
        shown = null
        remote(RemoteProtocol.COMMAND_TAP_RELEASE)
        assertTrue(engine.isSeekRepeat)
    }

    @Test
    @Covers(327)
    fun nextAndPreviousMarkThePlayingFileFinishedFirstWhenAsked() {
        val (a, b) = playingAt2Min()

        remote(RemoteCommand.Next(markFinished = false))
        assertEquals(b, engine.url)
        assertFalse(files[a].finished)

        remote(RemoteCommand.Previous(markFinished = true))
        assertEquals(a, engine.url)
        assertTrue(files[b].finished)

    }

    @Test
    @Covers(334)
    fun stopStopsThePlayerAndClosesItToTheList() {
        playingAt2Min()

        remote(RemoteProtocol.COMMAND_STOP)

        assertFalse(player.playWhenReady)
        assertTrue(engine.isStopped)
        assertEquals(listOf(false), closes)
    }

    @Test
    fun seekForwardSeekBackwardAndRepeatStopDoNothing() {
        playingAt2Min()
        remote(RemoteProtocol.COMMAND_REPEAT_START)
        val at = player.currentPosition
        shown = newState()

        remote(RemoteProtocol.COMMAND_SEEK_FORWARD)
        remote(RemoteProtocol.COMMAND_SEEK_BACKWARD)
        remote(RemoteProtocol.COMMAND_REPEAT_STOP)

        assertTrue(engine.isSeekRepeat)
        assertTrue(player.currentPosition >= at)
        assertFalse(overlayShown)
    }

    @Test
    @Covers(339)
    fun withTheListShowingNoCommandReachesThePlayerAndOnlyTheListsReachTheList() {
        val (a, _) = playingAt2Min()
        shown = null
        val seeks = SeekLog(player, clock)

        listOf(
            RemoteProtocol.COMMAND_TAP,
            RemoteProtocol.COMMAND_BACK_TAP,
            RemoteProtocol.COMMAND_HOLD_PAUSE,
            RemoteProtocol.COMMAND_PAUSE,
            RemoteProtocol.COMMAND_REPEAT_START,
            RemoteProtocol.COMMAND_REPEAT_FAST_ON,
            RemoteProtocol.COMMAND_STOP,
            RemoteProtocol.COMMAND_CORNER_TAP,
            RemoteProtocol.COMMAND_BLANK,
        ).forEach(::remote)
        remote(RemoteCommand.Next(markFinished = true))
        remote(RemoteCommand.Jump(120f, 0f))
        quiet = true
        remote(RemoteProtocol.COMMAND_CORNER_TAP)
        remote(RemoteProtocol.COMMAND_BLANK)

        assertTrue(player.playWhenReady)
        assertEquals(a, engine.url)
        assertFalse(files[a].finished)
        assertFalse(engine.isSeekRepeat)
        assertEquals(PlaybackRules.PLAYBACK_SPEED_NORMAL, engine.playbackSpeed)
        assertEquals("no seek", 0, seeks.size)
        assertEquals(emptyList<Boolean>(), closes)
        assertEquals(emptyList<String>(), selected)
        assertEquals(listOf("play", "play", "exit", "play", "adjacent 1", "play", "blank"), listCalls)
    }

    @Test
    @Covers(322)
    fun inQuietModeACornerTapStepsTheSpeedAndStopsTheRepeatWithTheOverlayAndItsSeekBar() {
        playingAt2Min()
        quiet = true
        val seeks = SeekLog(player, clock)
        shown = newState()

        remote(RemoteProtocol.COMMAND_CORNER_TAP)
        assertEquals("no seek", 0, seeks.size)
        assertEquals(PlaybackRules.stepSpeed(PlaybackRules.PLAYBACK_SPEED_NORMAL), engine.playbackSpeed)
        assertTrue(overlayShown)
        assertTrue(seekBarShown)

        remote(RemoteProtocol.COMMAND_REPEAT_START)
        assertTrue(engine.isSeekRepeat)
        remote(RemoteProtocol.COMMAND_CORNER_TAP)
        assertFalse(engine.isSeekRepeat)
        assertEquals("the repeat's start set 1x, the tap stepped it", PlaybackRules.stepSpeed(PlaybackRules.PLAYBACK_SPEED_NORMAL), engine.playbackSpeed)
    }

    @Test
    @Covers(322)
    fun outsideQuietModeACornerTapIsATap() {
        playingAt2Min()
        val seeks = SeekLog(player, clock)

        remote(RemoteProtocol.COMMAND_CORNER_TAP)

        assertOneSeekBy(PlaybackRules.seekForwardOffset(960_000L).toLong(), seeks)
        assertEquals(PlaybackRules.PLAYBACK_SPEED_NORMAL, engine.playbackSpeed)
        assertTrue(overlayShown)
        assertFalse(seekBarShown)
    }

    @Test
    @Covers(322, 335)
    fun inQuietModeACornerTapMarksWhereTheFingerLandedForBlank() {
        val (a, _) = playingAt2Min()
        quiet = true
        val start = files[a].position
        val seeks = SeekLog(player, clock)
        remote(RemoteProtocol.COMMAND_CORNER_TAP)
        runFor(1_000L)

        remote(RemoteProtocol.COMMAND_BLANK)

        val blank = seeks.seeks.single()
        assertTrue("to ${blank.to}", blank.to in start..start + PLAY_ON)
        assertEquals(listOf(a), selected)
    }

    @Test
    @Covers(335)
    fun inQuietModeBlankGoesBackToWhereTheTapStartedStopsAndClosesToTheBlankScreenSelectingIt() {
        val (a, _) = playingAt2Min()
        quiet = true
        val start = files[a].position
        val seeks = SeekLog(player, clock)
        remote(RemoteProtocol.COMMAND_TAP)
        assertTrue("the tap sought on", files[a].position > start)
        runFor(1_000L)

        remote(RemoteProtocol.COMMAND_BLANK)

        assertTrue(engine.isStopped)
        assertEquals(listOf(true), closes)
        assertEquals(listOf(a), selected)
        assertEquals(2, seeks.size)
        val (tap, blank) = seeks.seeks
        assertTrue("to ${blank.to}", blank.to in start..tap.to - tap.step)
        assertTrue("saved ${files[a].position}", files[a].position in blank.to..blank.to + PLAY_ON)
    }

    @Test
    @Covers(335)
    fun inQuietModeBlankAfterTheRepeatMovedOnPutsTheTappedFileBackAndSelectsIt() {
        val (a, b) = playingAt2Min()
        quiet = true
        val start = files[a].position
        remote(RemoteProtocol.COMMAND_TAP)
        remote(RemoteProtocol.COMMAND_REPEAT_START)
        engine.seek(SeekAction.PlayNext(finishedAt = 957_000L))
        settle()
        assertEquals(b, engine.url)
        assertTrue(files[a].finished)

        remote(RemoteProtocol.COMMAND_BLANK)

        assertTrue(engine.isStopped)
        assertEquals(listOf(true), closes)
        assertEquals(listOf(a), selected)
        assertTrue("put back at ${files[a].position}", files[a].position in start..start + PLAY_ON)
        assertFalse("the finished mark as the tap found it", files[a].finished)
    }

    @Test
    @Covers(335)
    fun inQuietModeBlankWithNoTapMarkedStillClosesToTheBlankScreenSelectingNothing() {
        playingAt2Min()
        quiet = true
        val seeks = SeekLog(player, clock)

        remote(RemoteProtocol.COMMAND_BLANK)

        assertTrue(engine.isStopped)
        assertEquals(listOf(true), closes)
        assertEquals(emptyList<String>(), selected)
        assertEquals("no seek", 0, seeks.size)
    }

    @Test
    @Covers(335)
    fun outsideQuietModeBlankDoesNothing() {
        val (a, _) = playingAt2Min()
        remote(RemoteProtocol.COMMAND_TAP)
        val seeks = SeekLog(player, clock)

        remote(RemoteProtocol.COMMAND_BLANK)

        assertTrue(player.playWhenReady)
        assertEquals(a, engine.url)
        assertEquals("no seek", 0, seeks.size)
        assertEquals(emptyList<Boolean>(), closes)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    @Covers(336, 337)
    fun pinchAndTheVolumeKeysGoToTheScreensOwnTwoFingersAndKeys() {
        playingAt2Min()
        val pinches = mutableListOf<Pair<Float, Float>>()
        val keys = mutableListOf<VolumeKey>()
        shown!!.pincher = { scale, rotation -> pinches += scale to rotation }
        shown!!.volumeKeyPresser = { keys += it }

        remote(RemoteCommand.Pinch(0.4f, 90f))
        remote(RemoteProtocol.COMMAND_VOLUME_UP)
        remote(RemoteProtocol.COMMAND_VOLUME_DOWN)

        assertEquals(listOf(0.4f to 90f), pinches)
        assertEquals(listOf(VolumeKey.UP, VolumeKey.DOWN), keys)
    }

    @Test
    fun onlyM4sOwnControllerMayMarkRewindOrStartTheRemotesRepeat() {
        playingAt2Min()
        val future = MediaController.Builder(context, session.token)
            .setConnectionHints(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
            .buildAsync()
        controllers += future
        RobolectricUtil.runMainLooperUntil { future.isDone }
        val notification = future.get()

        listOf(
            PlaybackCommands.MARK_JUMP_START to Bundle.EMPTY,
            PlaybackCommands.MARK_REST_START to Bundle.EMPTY,
            PlaybackCommands.REWIND_TO_REST_START to PlaybackCommands.rewindArgs(0L),
            PlaybackCommands.START_SEEK_FORWARD_REPEAT to Bundle.EMPTY,
            PlaybackCommands.SET_SEEK_REPEAT_FAST to PlaybackCommands.fastArgs(true),
        ).forEach { (command, args) -> assertNotEquals(command.customAction, SessionResult.RESULT_SUCCESS, send(notification, command, args)) }
        assertFalse(engine.isSeekRepeat)
    }

    @Test
    fun theRewindAnswersWithTheUrlItPutBackOrNone() {
        val (a, _) = playingAt2Min()
        val future = MediaController.Builder(context, session.token).buildAsync()
        controllers += future
        RobolectricUtil.runMainLooperUntil { future.isDone }
        val m4 = future.get()

        assertEquals("", rewind(m4))
        send(m4, PlaybackCommands.MARK_REST_START, Bundle.EMPTY)
        assertEquals(a, rewind(m4))
    }

    private fun rewind(controller: MediaController): String {
        val result = controller.sendCustomCommand(PlaybackCommands.REWIND_TO_REST_START, PlaybackCommands.rewindArgs(0L))
        settle()
        RobolectricUtil.runMainLooperUntil { result.isDone }
        return result.get().extras.getString(PlaybackCommands.KEY_URL).orEmpty()
    }

    private fun send(controller: MediaController, command: SessionCommand, args: Bundle): Int {
        val result = controller.sendCustomCommand(command, args)
        settle()
        RobolectricUtil.runMainLooperUntil { result.isDone }
        return result.get().resultCode
    }

    private fun assertOneSeekBy(step: Long, seeks: SeekLog) {
        assertEquals(1, seeks.size)
        val stepped = seeks.seeks.single().step
        assertTrue("stepped $stepped", stepped in step - SEEK_START_PLAY_ON..step)
    }

    private companion object {
        // how far the playing engine's auto-advancing clock may play on through a settle on a slow runner
        const val PLAY_ON = 5_000L

        const val SEEK_START_PLAY_ON = PlaybackRules.UPDATE_POSITION_INTERVAL
    }
}
