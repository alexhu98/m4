package com.prettygoodcomputing.m4.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The session's player over the real engine on Robolectric, with Media3's fake renderers and a fake clock as in
 * PlayerEngineTest: K4's now-playing info, and the session's commands going through the holder.
 */
@RunWith(RobolectricTestRunner::class)
class SessionPlayerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val settings = FolderSettings(stores)
    private val clock = FakeClock(true)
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
    private val calls = mutableListOf<String>()
    private val holder = object : PlayerHolder by engine {
        override fun resume() = record("resume") { engine.resume() }
        override fun pause() = record("pause") { engine.pause() }
        override fun stop() = record("stop") { engine.stop() }
        override fun playNext() = record("playNext") { engine.playNext() }
        override fun seekForward() = record("seekForward") { engine.seekForward() }
        override fun seekBackward() = record("seekBackward") { engine.seekBackward() }
        override fun seek(action: SeekAction) = record("seek $action") { engine.seek(action) }
        override fun touch() = record("touch") { engine.touch() }
    }
    private var carMode = false
    private var stops = 0
    private val toasts = mutableListOf<String>()
    private var screenStarted = false
    private var brightnessToggles = 0
    private val sessionPlayer = SessionPlayer(holder, files, { carMode }, { stops++ }, { toasts += it }) {
        if (screenStarted) brightnessToggles++
        screenStarted
    }
    private val announced = mutableListOf<MediaMetadata>()

    init {
        sessionPlayer.addListener(object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                announced += mediaMetadata
            }
        })
    }

    @After
    fun releasePlayer() {
        sessionPlayer.release()
    }

    private fun <T> record(call: String, action: () -> T): T {
        calls += call
        return action()
    }

    private fun long(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun openAndPlay(url: String, list: List<String>) {
        engine.open(url, list)
        run(engine.player).untilState(Player.STATE_READY)
        run(engine.player).untilPendingCommandsAreFullyHandled()
    }

    @Test
    @Covers(261)
    fun theSessionShowsTheFileNameItsDurationAndTrackNOfM() {
        val a = long("first clip.mp4")
        val b = long("second.mp4")
        val c = long("third.mp4")
        assertEquals("blank before a playlist opens", MediaMetadata.EMPTY, sessionPlayer.mediaMetadata)

        openAndPlay(b, listOf(a, b, c))

        val metadata = sessionPlayer.mediaMetadata
        assertEquals("second", metadata.title)
        assertEquals("second", metadata.displayTitle)
        assertEquals("second", metadata.description)
        assertEquals("16:00", metadata.artist)
        assertEquals("16:00", metadata.subtitle)
        assertEquals("", metadata.albumTitle)
        assertEquals(960_000L, metadata.durationMs)
        assertEquals("the list starts at the chosen file", 1, metadata.trackNumber)
        assertEquals(3, metadata.totalTrackCount)
        assertEquals(1L, metadata.extras!!.getLong(NowPlaying.KEY_ADVERTISEMENT))
        assertEquals(1L, metadata.extras!!.getLong(NowPlaying.KEY_TRACK_NUMBER))
        assertEquals(3L, metadata.extras!!.getLong(NowPlaying.KEY_NUM_TRACKS))
        assertEquals("the session was told", metadata, announced.last())

        engine.playNext()
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals("third", sessionPlayer.mediaMetadata.title)
        assertEquals(2, sessionPlayer.mediaMetadata.trackNumber)
        assertEquals(2L, sessionPlayer.mediaMetadata.extras!!.getLong(NowPlaying.KEY_TRACK_NUMBER))
        assertEquals("third", announced.last().title)

        engine.playNext()
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals("first clip", sessionPlayer.mediaMetadata.title)
        assertEquals(3, sessionPlayer.mediaMetadata.trackNumber)
    }

    @Test
    @Covers(261)
    fun inACarTheDurationIsTheAlbumAndAnUnknownDurationIsBlank() {
        val a = long("a.mp4")
        carMode = true
        engine.open(a, listOf(a))

        val beforeReady = sessionPlayer.mediaMetadata
        assertEquals("a", beforeReady.title)
        assertEquals("the saved duration is still 0", "", beforeReady.albumTitle)
        assertEquals(0L, beforeReady.durationMs)

        run(engine.player).untilState(Player.STATE_READY)
        assertEquals("16:00", sessionPlayer.mediaMetadata.albumTitle)
        assertEquals("", sessionPlayer.mediaMetadata.artist)
        assertEquals("16:00", sessionPlayer.mediaMetadata.subtitle)
    }

    @Test
    @Covers(261)
    fun stopBlanksTheInfoAndShutsTheService() {
        val a = long("a.mp4")
        openAndPlay(a, listOf(a))

        sessionPlayer.stop()
        run(engine.player).untilPendingCommandsAreFullyHandled()

        assertEquals(MediaMetadata.EMPTY, sessionPlayer.mediaMetadata)
        assertEquals(MediaMetadata.EMPTY, announced.last())
        assertEquals(listOf("stop"), calls)
        assertEquals(1, stops)
        assertFalse(engine.player.playWhenReady)
        assertEquals("the stop saved the last played file", a, settings.lastPlayItem())
    }

    @Test
    @Covers(243)
    fun theServicesOwnStopShowsNoPlaylistAndShutsNothing() {
        val a = long("a.mp4")
        openAndPlay(a, listOf(a))

        sessionPlayer.close()
        run(engine.player).untilPendingCommandsAreFullyHandled()

        assertTrue(sessionPlayer.showsNoPlaylist)
        assertEquals(MediaMetadata.EMPTY, sessionPlayer.mediaMetadata)
        assertEquals(listOf("stop"), calls)
        assertEquals(0, stops)
        assertFalse(engine.player.playWhenReady)
    }

    @Test
    fun playAndPauseGoThroughTheHolderSoItsSavesRun() {
        val a = long("a.mp4")
        openAndPlay(a, listOf(a))
        run(engine.player).untilPositionAtLeast(3_000L)

        sessionPlayer.pause()
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertFalse(engine.player.playWhenReady)
        val saved = context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE).getString(a, null)
        assertTrue("the pause saved the record", saved!!.contains("\"position\":${files[a].position}"))
        assertTrue(files[a].position >= 2_000L)

        sessionPlayer.play()
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertTrue(engine.player.playWhenReady)
        assertEquals(listOf("pause", "resume"), calls)
    }

    @Test
    @Covers(251)
    fun nextAndPreviousSeekFastForwardPlaysTheNextFileAndRewindSeeksBack() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        openAndPlay(a, listOf(a, b))

        sessionPlayer.seekToNext()
        sessionPlayer.seekToNextMediaItem()
        sessionPlayer.seekToPrevious()
        sessionPlayer.seekToPreviousMediaItem()
        sessionPlayer.seekBack()
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals(a, engine.url)

        sessionPlayer.seekForward()
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals(b, engine.url)
        assertEquals(
            listOf("seekForward", "seekForward", "seekBackward", "seekBackward", "seekBackward", "playNext"),
            calls,
        )
    }

    @Test
    @Covers(281)
    fun aSeekWithinTheFileCountsAsATouchThenGoesThroughTheHolderWhichSavesTheNewPosition() {
        val a = long("a.mp4")
        openAndPlay(a, listOf(a))

        sessionPlayer.seekTo(600_000L)
        run(engine.player).untilPendingCommandsAreFullyHandled()

        assertEquals("touched before the seek's position check (P5-D46)", listOf("touch", "seek ${SeekAction.SeekTo(600_000L)}"), calls)
        assertTrue(engine.player.currentPosition >= 600_000L)
        assertEquals("the record has the new position at once, as PlayerController.seekTo saves it", 600_000L, files[a].position)
    }

    @Test
    @Covers(251)
    fun fastForwardPlaysTheNextFileBeforeTheFileCanSeek() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        engine.open(a, listOf(a, b))
        assertFalse("still loading", engine.player.isCurrentMediaItemSeekable)

        sessionPlayer.seekForward()
        run(engine.player).untilPendingCommandsAreFullyHandled()

        assertEquals(b, engine.url)
        assertEquals(listOf("playNext"), calls)
    }

    @Test
    fun controllersCantChangeTheListTheEngineKeeps() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        openAndPlay(a, listOf(a, b))

        assertFalse(sessionPlayer.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        assertTrue("a voice search still reaches the session", sessionPlayer.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM))

        sessionPlayer.removeMediaItem(1)
        run(engine.player).untilPendingCommandsAreFullyHandled()

        assertEquals(2, engine.player.mediaItemCount)
    }

    @Test
    @Covers(254, 255)
    fun inTheBackgroundRepeatAndShufflePlayTheNextFileAndLeaveTheEnginesModes() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        val c = long("c.mp4")
        openAndPlay(a, listOf(a, b, c))
        assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE))
        assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE))

        sessionPlayer.repeatMode = Player.REPEAT_MODE_ONE
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals(b, engine.url)

        sessionPlayer.shuffleModeEnabled = true
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals(c, engine.url)

        assertEquals(listOf("playNext", "playNext"), calls)
        assertEquals(listOf("onSetRepeatMode 1", "onSetShuffleMode 1"), toasts)
        assertEquals(0, brightnessToggles)
        assertEquals("the engine's modes stay", Player.REPEAT_MODE_ALL, engine.player.repeatMode)
        assertFalse(engine.player.shuffleModeEnabled)
        assertEquals("the session shows the engine's modes again", Player.REPEAT_MODE_ALL, sessionPlayer.repeatMode)
        assertFalse(sessionPlayer.shuffleModeEnabled)
    }

    @Test
    @Covers(254, 255)
    fun withM4OpenRepeatTogglesTheBrightnessAndShufflePlaysTheNextFile() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        openAndPlay(a, listOf(a, b))
        screenStarted = true

        sessionPlayer.repeatMode = Player.REPEAT_MODE_OFF
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals(1, brightnessToggles)
        assertEquals(a, engine.url)

        sessionPlayer.shuffleModeEnabled = false
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertEquals(b, engine.url)
        assertEquals(listOf("onSetRepeatMode 0", "onSetShuffleMode 0"), toasts)
        assertEquals(listOf("playNext"), calls)
    }

    @Test
    @Covers(254, 255)
    fun withNoFileRepeatTogglesTheBrightnessOfTheStartedListAndOtherwiseNothingPlays() {
        val a = long("a.mp4")
        sessionPlayer.prepare(a, listOf(a))
        run(engine.player).untilPendingCommandsAreFullyHandled()
        assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE))
        assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE))

        sessionPlayer.repeatMode = Player.REPEAT_MODE_ALL
        sessionPlayer.shuffleModeEnabled = true
        screenStarted = true
        sessionPlayer.repeatMode = Player.REPEAT_MODE_ALL
        sessionPlayer.shuffleModeEnabled = true
        run(engine.player).untilPendingCommandsAreFullyHandled()

        assertEquals("only the started list's repeat toggles", 1, brightnessToggles)
        assertEquals(emptyList<String>(), calls)
        assertEquals(4, toasts.size)
        assertFalse(engine.player.playWhenReady)
    }

    @Test
    fun aNegativeSavedDurationIsLeftOutRatherThanThrowing() {
        val metadata = NowPlaying.metadata("file:///clips/a.mp4", listOf("file:///clips/a.mp4"), -1_000L, false)

        assertEquals("a", metadata.title)
        assertEquals(null, metadata.durationMs)
    }
}
