package com.prettygoodcomputing.m4.player

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The last played file prepared from the list and then opened, through M4's controller on a real session over the
 * engine, as PlaybackService builds them, with Media3's fake renderers and a fake clock that also drives the engine's
 * timers. long.mp4 is a grey 16x16 frame at 1 fps for 960 s, every frame a key frame; short.mp4 is a 5 s clip.
 * A prepared, paused player always has the engine's position tick pending, so every wait runs the main looper until a
 * condition holds, with Media3's 10 s bound (P3-D114).
 */
@RunWith(RobolectricTestRunner::class)
class PreparedStartTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val clock = FakeClock(true)
    private val settings = FolderSettings(stores)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val renderers = RenderersFactory { handler, video, audio, _, _ ->
        val clockHandler = clock.createHandler(handler.looper, null)
        arrayOf(FakeVideoRenderer(clockHandler, video), FakeAudioRenderer(clockHandler, audio))
    }
    private val engine = PlayerEngine(
        context,
        files,
        settings,
        resolve = { it },
        log = log,
        endCloser = PlaylistEndCloser(FakeTimers()) {},
        timers = ClockTimers(clock, Looper.getMainLooper()),
        elapsedRealtime = clock::elapsedRealtime,
        builder = ExoPlayer.Builder(context, renderers).setClock(clock),
    )
    private val player get() = engine.player
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("PreparedStartTest")
        .setCallback(PlaybackSessionCallback(engine, BluetoothPlayGuard { 10_000_000L }, log, PlayingNotification.platformButtons(context)))
        .build()
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()
    private val transitions = mutableListOf<Int>()

    @After
    fun release() {
        controllers.forEach(MediaController::releaseFuture)
        session.release()
        session.player.release()
    }

    private fun clip(resource: String, name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/$resource")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun junk(name: String): String {
        val file = File(folder.root, name)
        file.writeBytes(ByteArray(4096) { (it * 31).toByte() })
        return Uri.fromFile(file).toString()
    }

    private fun until(condition: () -> Boolean) = RobolectricUtil.runMainLooperUntil { condition() }

    // M4's own controller, as PlaybackConnection connects it
    private fun connect(): MediaController {
        val future = MediaController.Builder(context, session.token).buildAsync()
        controllers += future
        until { future.isDone }
        return future.get()
    }

    private fun send(controller: MediaController, command: SessionCommand, args: Bundle): Int {
        val result = controller.sendCustomCommand(command, args)
        until { result.isDone }
        return result.get().resultCode
    }

    private fun prepare(controller: MediaController, url: String, files: List<String>) {
        assertEquals(SessionResult.RESULT_SUCCESS, send(controller, PlaybackCommands.PREPARE, PlaybackCommands.openArgs(url, files)))
    }

    private fun open(controller: MediaController, url: String, files: List<String>) {
        assertEquals(SessionResult.RESULT_SUCCESS, send(controller, PlaybackCommands.OPEN, PlaybackCommands.openArgs(url, files)))
    }

    private fun recordTransitions() {
        transitions.clear()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += reason
            }
        })
    }

    // every file the controller is shown, in order
    private fun shownFiles(controller: MediaController): List<String> {
        val shown = mutableListOf<String>()
        controller.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.let { shown += it.mediaId }
            }
        })
        return shown
    }

    private fun mediaIds() = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }

    @Test
    @Covers(136)
    fun aPreparedFileStartsAtOnceAndStaysOutOfTheSessionsSightUntilItOpens() {
        val a = clip("long-16min.mp4", "a.mp4")
        val b = clip("short-5s.mp4", "b.mp4")
        files.update(a) { it.copy(position = 120_000L, duration = 960_000L) }
        val m4 = connect()

        prepare(m4, a, listOf(a, b))
        until { player.playbackState == Player.STATE_READY }

        assertTrue(engine.isPreloaded)
        assertFalse("prepared paused", player.playWhenReady)
        assertEquals("at the file's start point", 120_000L, player.currentPosition)
        assertEquals(listOf(a, b), mediaIds())
        assertNull("the session shows no file, so no notification", m4.currentMediaItem)
        assertEquals(Player.STATE_IDLE, m4.playbackState)
        assertFalse(m4.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
        assertTrue("the screen can still give it its surface", m4.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE))
        assertEquals(SessionError.ERROR_NOT_SUPPORTED, send(m4, PlaybackCommands.NEXT_FILE, Bundle.EMPTY))
        assertFalse("nothing but an open plays it", player.playWhenReady)
        assertEquals(a, engine.url)

        recordTransitions()
        val shown = shownFiles(m4)
        open(m4, a, listOf(b, a))

        assertTrue(player.playWhenReady)
        assertEquals("no new load: it plays at once", Player.STATE_READY, player.playbackState)
        assertEquals(120_000L, player.currentPosition)
        assertEquals("the prepared playlist, in its order", listOf(a, b), mediaIds())
        assertFalse(engine.isPreloaded)
        until { m4.isPlaying }
        assertEquals(listOf(a), shown)
        assertEquals(emptyList<Int>(), transitions)
    }

    @Test
    @Covers(136)
    fun anotherFileOfThePreparedFilesPlaysByASeekShownOnlyOnceItOpens() {
        val a = clip("long-16min.mp4", "a.mp4")
        val b = clip("long-16min.mp4", "b.mp4")
        val m4 = connect()
        prepare(m4, a, listOf(a, b))
        until { player.playbackState == Player.STATE_READY }

        recordTransitions()
        val shown = shownFiles(m4)
        open(m4, b, listOf(a, b))
        until { m4.isPlaying && m4.currentMediaItem?.mediaId == b }

        assertEquals("the screen is never shown the prepared file", listOf(b), shown)
        assertEquals(listOf(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK), transitions)
        assertEquals(listOf(a, b), mediaIds())

        prepare(m4, a, listOf(a, b))
        assertEquals("prepared only with the player closed", b, engine.url)
        assertTrue(player.playWhenReady)
    }

    @Test
    @Covers(136)
    fun aStopThatClosedThePlayerLetsTheListPrepareAgain() {
        val a = clip("long-16min.mp4", "a.mp4")
        val b = clip("long-16min.mp4", "b.mp4")
        val m4 = connect()
        open(m4, b, listOf(a, b))
        until { m4.isPlaying }
        m4.stop()
        until { !player.playWhenReady }

        prepare(m4, a, listOf(a, b))
        until { player.playbackState == Player.STATE_READY }

        assertTrue(engine.isPreloaded)
        assertEquals(a, engine.url)
        assertFalse(player.playWhenReady)
        assertNull(m4.currentMediaItem)
    }

    @Test
    @Covers(136)
    fun otherFilesThanThePreparedOnesLoadAfresh() {
        val a = clip("long-16min.mp4", "a.mp4")
        val b = clip("short-5s.mp4", "b.mp4")
        val c = clip("short-5s.mp4", "c.mp4")
        val m4 = connect()
        prepare(m4, a, listOf(a, b))
        until { player.playbackState == Player.STATE_READY }

        recordTransitions()
        open(m4, a, listOf(a, b, c))
        until { m4.isPlaying && m4.currentMediaItem?.mediaId == a }

        assertEquals("loaded afresh", listOf(Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED), transitions)
        assertEquals(listOf(a, b, c), mediaIds())
    }

    @Test
    fun preparingTheSameFileAndFilesAgainKeepsThePreparedPlayerAndAnythingElsePreparesAgain() {
        val a = clip("long-16min.mp4", "a.mp4")
        val b = clip("short-5s.mp4", "b.mp4")
        val m4 = connect()
        prepare(m4, a, listOf(a, b))
        until { player.playbackState == Player.STATE_READY }

        recordTransitions()
        prepare(m4, a, listOf(b, a))
        assertEquals(emptyList<Int>(), transitions)

        prepare(m4, b, listOf(a, b))
        until { player.playbackState == Player.STATE_READY }
        assertEquals(listOf(Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED), transitions)
        assertEquals(listOf(b, a), mediaIds())
        assertFalse(player.playWhenReady)
        assertNull(m4.currentMediaItem)
    }

    @Test
    fun anErrorInThePreparedFileLeavesTheNextOnePreparedAndPaused() {
        val bad = junk("bad.mp4")
        val good = clip("long-16min.mp4", "good.mp4")
        files.update(bad) { it.copy(position = 60_000L, duration = 3_600_000L) }
        val m4 = connect()

        prepare(m4, bad, listOf(bad, good))
        until { engine.url == good && player.playbackState == Player.STATE_READY }

        assertTrue("marked as K4's recoverPlayerError marks it", files[bad].error)
        assertEquals(360_000L, files[bad].position)
        assertFalse("the next file waits, paused, for the player to open", player.playWhenReady)
        assertTrue(engine.isPreloaded)
        assertNull(m4.currentMediaItem)
        assertEquals("the next launch or refresh preloads the next file", good, settings.lastPlayItem())

        prepare(m4, good, listOf(bad, good))
        assertEquals(good, engine.url)
        assertEquals("not tried again", 360_000L, files[bad].position)

        open(m4, good, listOf(bad, good))
        until { m4.isPlaying && m4.currentMediaItem?.mediaId == good }
    }

    @Test
    @Covers(247)
    fun anErrorAfterAStopPlaysNothing() {
        val bad = junk("bad.mp4")
        val good = clip("long-16min.mp4", "good.mp4")

        var errored = false
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                errored = true
            }
        })

        engine.open(bad, listOf(bad, good))
        engine.stop()
        until { errored }

        assertFalse("no recovery plays the next file with the player closed", player.playWhenReady)
        assertEquals(bad, engine.url)
    }

    @Test
    fun aPreloadThatEndedInAnErrorLoadsAfreshWhenItOpens() {
        val bad = junk("bad.mp4")
        val good = clip("long-16min.mp4", "good.mp4")
        files.update(good) { it.copy(finished = true) }
        val m4 = connect()

        prepare(m4, bad, listOf(bad, good))
        until { player.playerError != null }
        assertTrue(engine.isPreloaded)

        open(m4, good, listOf(bad, good))
        until { m4.isPlaying && m4.currentMediaItem?.mediaId == good }
        assertEquals(listOf(good, bad), mediaIds())
    }
}
