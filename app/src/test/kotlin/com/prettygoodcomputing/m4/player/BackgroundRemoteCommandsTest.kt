package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.playback.RecentlyTouched
import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.core.playback.SeekAction
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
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
import org.robolectric.annotation.Config

/**
 * PlayerService.onRemoteCommand on Robolectric, over the Media3 engine with fake renderers and a fake clock, as
 * PlayerEngineTest: M4's started screen gets every command, its swipes in px of an xhdpi screen, and the background
 * player none; with no screen, a pushed playlist takes K4's background commands, and with nothing pushed nothing
 * happens. long-16min.mp4 is a grey 16x16 frame at 1 fps for 960 s, every frame a key frame, so seeks land where asked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "xhdpi")
class BackgroundRemoteCommandsTest {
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
    private val audio = context.getSystemService(AudioManager::class.java)

    private var screen: PlaybackService.Screen? = null
    private var quiet = false
    private var serviceStops = 0
    private val commands = BackgroundRemoteCommands(
        engine,
        screen = { screen },
        density = { context.resources.displayMetrics.density },
        quietMode = { quiet },
        stopService = { serviceStops++ },
        adjustVolume = BackgroundRemoteCommands.musicVolume(context),
    )

    @After
    fun releaseEngine() {
        engine.release()
    }

    private class FakeScreen : PlaybackService.Screen {
        val commands = mutableListOf<RemoteCommand>()

        override fun sessionStopped() {}

        override fun play() {}

        override fun remoteCommand(command: RemoteCommand) {
            commands += command
        }
    }

    private fun long(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun ready() = run(player).untilState(Player.STATE_READY)

    private fun runMainLooperUntil(condition: () -> Boolean) = RobolectricUtil.runMainLooperUntil { condition() }

    private fun runFor(millis: Long) {
        val start = clock.elapsedRealtime()
        runMainLooperUntil { clock.elapsedRealtime() >= start + millis }
    }

    private fun command(name: String) = commands.onRemoteCommand(RemoteCommand.Plain(name))

    // a pushed playlist of a and b playing at about 2 min into a, its record's position where the seek put it
    private fun pushedAt2Min(): Pair<String, String> {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        engine.push()
        engine.seek(SeekAction.SeekTo(120_000L))
        run(player).untilPositionAtLeast(120_500L)
        return a to b
    }

    @Test
    @Covers(318)
    fun withM4sScreenStartedTheScreenGetsEveryCommandWithItsSwipesInPxAndTheBackgroundPlayerNone() {
        val (a, _) = pushedAt2Min()
        val shown = FakeScreen()
        screen = shown
        val at = player.currentPosition

        commands.onRemoteCommand(RemoteCommand.Jump(100f, 800f))
        commands.onRemoteCommand(RemoteCommand.Next(true, -60f, -900f))
        command(RemoteProtocol.COMMAND_PAUSE)
        command(RemoteProtocol.COMMAND_STOP)

        assertEquals(
            listOf(
                RemoteCommand.Jump(200f, 1_600f),
                RemoteCommand.Next(true, -120f, -1_800f),
                RemoteCommand.Plain(RemoteProtocol.COMMAND_PAUSE),
                RemoteCommand.Plain(RemoteProtocol.COMMAND_STOP),
            ),
            shown.commands,
        )
        assertEquals(a, engine.url)
        assertTrue(player.playWhenReady)
        assertTrue(engine.isPushed)
        assertTrue(player.currentPosition in at..at + 1_000L)
        assertFalse(files[a].finished)
        assertEquals(0, serviceStops)
    }

    @Test
    @Covers(318)
    fun withNoScreenAndNothingPushedNothingHappens() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()

        command(RemoteProtocol.COMMAND_PAUSE)
        command(RemoteProtocol.COMMAND_STOP)
        command(RemoteProtocol.COMMAND_REPEAT_START)

        assertTrue(player.playWhenReady)
        assertFalse(engine.isSeekRepeat)
        assertEquals(0, serviceStops)
    }

    @Test
    @Covers(318, 325, 326)
    fun withNoScreenAPushedPlaylistPausesAndPlays() {
        pushedAt2Min()

        command(RemoteProtocol.COMMAND_PAUSE)
        assertFalse(player.playWhenReady)
        command(RemoteProtocol.COMMAND_PAUSE)
        assertFalse(player.playWhenReady)

        command(RemoteProtocol.COMMAND_PLAY)
        assertTrue(player.playWhenReady)
        assertTrue(engine.isPushed)
    }

    @Test
    @Covers(320)
    fun aTapPlaysWhenPausedSeeksForwardWhenPlayingAndLeavesARepeatAlone() {
        val (a, _) = pushedAt2Min()
        command(RemoteProtocol.COMMAND_PAUSE)
        val paused = player.currentPosition

        command(RemoteProtocol.COMMAND_TAP)
        assertTrue(player.playWhenReady)
        assertTrue("no seek on the play", player.currentPosition in paused..paused + 1_000L)

        val start = files[a].position
        command(RemoteProtocol.COMMAND_TAP)
        val offset = PlaybackRules.seekForwardOffset(960_000L)
        assertTrue("at ${player.currentPosition}", player.currentPosition in start + offset..start + offset + 1_000L)

        command(RemoteProtocol.COMMAND_REPEAT_START)
        val repeating = player.currentPosition
        command(RemoteProtocol.COMMAND_TAP)
        assertTrue(engine.isSeekRepeat)
        assertTrue("no seek of its own", player.currentPosition in repeating..repeating + 1_000L)
    }

    @Test
    @Covers(321)
    fun aBackTapSeeksBackwardUnlessARepeatRuns() {
        pushedAt2Min()
        val at = player.currentPosition

        command(RemoteProtocol.COMMAND_BACK_TAP)

        val offset = PlaybackRules.seekBackwardOffset(960_000L)
        assertTrue("at ${player.currentPosition}", player.currentPosition in at - offset..at - offset + 1_000L)
        command(RemoteProtocol.COMMAND_REPEAT_START)
        val repeating = player.currentPosition
        command(RemoteProtocol.COMMAND_BACK_TAP)
        assertTrue(engine.isSeekRepeat)
        assertTrue(player.currentPosition >= repeating)
    }

    @Test
    @Covers(322)
    fun theCornerTapStepsTheSpeedAndStopsARepeatInQuietModeAndOtherwiseIsATap() {
        val (a, _) = pushedAt2Min()
        command(RemoteProtocol.COMMAND_CORNER_TAP)
        assertEquals(PlaybackRules.PLAYBACK_SPEED_NORMAL, engine.playbackSpeed)
        assertTrue("a tap's seek", files[a].position > 120_000L + PlaybackRules.seekForwardOffset(960_000L) - 1_000L)

        quiet = true
        command(RemoteProtocol.COMMAND_REPEAT_START)
        val at = player.currentPosition
        command(RemoteProtocol.COMMAND_CORNER_TAP)

        assertEquals(PlaybackRules.stepSpeed(PlaybackRules.PLAYBACK_SPEED_NORMAL), engine.playbackSpeed)
        assertFalse(engine.isSeekRepeat)
        assertTrue("no seek", player.currentPosition in at..at + 1_000L)
    }

    @Test
    fun aSwipeGoesFromWhereItsTapStartedWithItsDpInPx() {
        val (a, _) = pushedAt2Min()
        val start = files[a].position
        command(RemoteProtocol.COMMAND_TAP)
        runFor(1_000L)

        // 60 dp is 120 px on xhdpi, which jumps 10 s
        commands.onRemoteCommand(RemoteCommand.Jump(60f, 0f))

        assertTrue("from $start, at ${player.currentPosition}", player.currentPosition in start + 10_000L..start + 11_000L)
    }

    @Test
    fun aHoldGoesBackTo10sBeforeWhereItsTapStartedAndPauses() {
        val (a, _) = pushedAt2Min()
        val start = files[a].position
        command(RemoteProtocol.COMMAND_TAP)
        runFor(1_000L)

        command(RemoteProtocol.COMMAND_HOLD_PAUSE)

        assertFalse(player.playWhenReady)
        assertTrue("at ${player.currentPosition}", player.currentPosition in start - RemoteStarts.HOLD_REWIND..start - RemoteStarts.HOLD_REWIND + 1_000L)
        assertEquals(start - RemoteStarts.HOLD_REWIND, files[a].position)
    }

    @Test
    fun theHoldsRepeatStartsFastGoesOnAndOffAndTheLiftStopsIt() {
        pushedAt2Min()

        command(RemoteProtocol.COMMAND_REPEAT_START)
        assertTrue(engine.isSeekRepeat)
        assertFalse(engine.isSeekRepeatFast)
        command(RemoteProtocol.COMMAND_REPEAT_FAST_ON)
        assertTrue(engine.isSeekRepeatFast)
        command(RemoteProtocol.COMMAND_REPEAT_FAST_OFF)
        assertFalse(engine.isSeekRepeatFast)
        assertTrue(engine.isSeekRepeat)

        command(RemoteProtocol.COMMAND_TAP_RELEASE)
        assertFalse(engine.isSeekRepeat)
    }

    @Test
    fun seekForwardSeekBackwardAndRepeatStopDoNothing() {
        pushedAt2Min()
        command(RemoteProtocol.COMMAND_REPEAT_START)
        val at = player.currentPosition

        command(RemoteProtocol.COMMAND_SEEK_FORWARD)
        command(RemoteProtocol.COMMAND_SEEK_BACKWARD)
        command(RemoteProtocol.COMMAND_REPEAT_STOP)

        assertTrue(engine.isSeekRepeat)
        assertTrue(player.currentPosition >= at)
    }

    @Test
    fun nextAndPreviousMarkThePlayingFileFinishedFirstWhenAsked() {
        val (a, b) = pushedAt2Min()

        commands.onRemoteCommand(RemoteCommand.Next(markFinished = false))
        run(player).untilPendingCommandsAreFullyHandled()
        assertEquals(b, engine.url)
        assertFalse(files[a].finished)

        commands.onRemoteCommand(RemoteCommand.Previous(markFinished = true))
        run(player).untilPendingCommandsAreFullyHandled()
        assertEquals(a, engine.url)
        assertTrue(files[b].finished)
    }

    @Test
    @Covers(334)
    fun stopStopsThePlayerAndEndsTheService() {
        pushedAt2Min()

        command(RemoteProtocol.COMMAND_STOP)

        assertFalse(player.playWhenReady)
        assertTrue(engine.isStopped)
        assertFalse(engine.isPushed)
        assertEquals(1, serviceStops)
        command(RemoteProtocol.COMMAND_PLAY)
        assertFalse("nothing pushed takes it", player.playWhenReady)
    }

    @Test
    @Covers(336, 337)
    fun theVolumeKeysChangeTheMusicVolume() {
        pushedAt2Min()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)

        command(RemoteProtocol.COMMAND_VOLUME_UP)
        assertEquals(6, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        command(RemoteProtocol.COMMAND_VOLUME_DOWN)
        command(RemoteProtocol.COMMAND_VOLUME_DOWN)
        assertEquals(4, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertTrue(player.playWhenReady)
    }

    @Test
    fun aStopSentToTheServerGetsTheEmptyStatusAsItsReplyAsTheServiceEndsTheServerOnlyLater() {
        pushedAt2Min()
        val listener = object : RemoteServer.Listener {
            override fun onRemoteCommand(command: RemoteCommand) = commands.onRemoteCommand(command)

            override fun remoteStatus() = RemoteStatus(active = !engine.isStopped, playing = player.playWhenReady)

            override fun onRemoteConnectionChanged() {}
        }
        val advertiser = object : RemoteServer.Advertiser {
            override fun register(port: Int) {}

            override fun unregister() {}
        }
        val server = RemoteServer("123456", listener, ClockTimers(), SystemClock::elapsedRealtime, {}, advertiser, log, 0, "127.0.0.1")
        server.startServer()
        try {
            val reply = CompletableFuture.supplyAsync { post(server.listeningPort, RemoteProtocol.COMMAND_STOP) }
            // the main thread runs what the server posts, with no time passing, until the reply is in; the playing
            // engine's fake clock moves on as it waits, so the service's later stop is left out
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!reply.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }

            val (code, body) = reply.get(1, TimeUnit.SECONDS)
            assertEquals(200, code)
            assertFalse(RemoteStatus.fromJson(body).active)
            assertEquals(1, serviceStops)
            assertTrue(server.isAlive)
        } finally {
            server.stopServer()
        }
    }

    private fun post(port: Int, command: String): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:$port${RemoteProtocol.PATH_COMMAND}$command").openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty(RemoteProtocol.HEADER_CODE, "123456")
            connection.readTimeout = 5_000
            connection.outputStream.close()
            connection.responseCode to connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }
}
