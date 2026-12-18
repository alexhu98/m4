package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.MediaSourceType
import com.prettygoodcomputing.m4.core.playback.PlayItem
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.playback.RecentlyTouched
import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.core.playback.SeekAction
import com.prettygoodcomputing.m4.core.playback.SeekQueue
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Media3 engine on Robolectric, with Media3's fake renderers and a fake clock that also drives the position tick.
 * The clips are synthetic: short-5s.mp4 is ffmpeg's testsrc at 32x32, 2 fps, with a sine tone; long-16min.mp4 is a grey
 * 16x16 frame at 1 fps for 960 s, and long-60min.mp4 the same for 3600 s; every frame is a key frame, so seeks land
 * where they are asked to.
 */
@RunWith(RobolectricTestRunner::class)
class PlayerEngineTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val settings = FolderSettings(stores)
    private val clock = FakeClock(true)
    private val errors = mutableListOf<Throwable>()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, error -> errors += error }, { 0L })
    private val endTimers = FakeTimers()
    private var closed = false

    // the touches' own clock, an hour after the phone started, so their minutes need no playing
    private var touchNow = 3_600_000L

    // TimeProfile.nightTimeInteractiveRequired
    private var asleep = false

    // TimeProfile.quietMode
    private var quiet = false
    private val videoDisableFailures = AtomicInteger()
    private val videoEnableFailures = AtomicInteger()
    private val renderers = RenderersFactory { handler, video, audio, _, _ ->
        val clockHandler = clock.createHandler(handler.looper, null)
        val failingVideo = object : FakeVideoRenderer(clockHandler, video) {
            override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
                super.onEnabled(joining, mayRenderStartOfStream)
                if (videoEnableFailures.getAndUpdate { maxOf(0, it - 1) } > 0) throw IllegalStateException("start failed")
            }

            override fun onDisabled() {
                super.onDisabled()
                if (videoDisableFailures.getAndUpdate { maxOf(0, it - 1) } > 0) throw IllegalStateException("flush failed")
            }
        }
        arrayOf(failingVideo, FakeAudioRenderer(clockHandler, audio))
    }
    private val engine = PlayerEngine(
        context,
        files,
        settings,
        resolve = { it },
        log = log,
        endCloser = PlaylistEndCloser(endTimers) { closed = true },
        timers = ClockTimers(clock, Looper.getMainLooper()),
        elapsedRealtime = clock::elapsedRealtime,
        builder = ExoPlayer.Builder(context, renderers).setClock(clock),
        screenTouches = RecentlyTouched { touchNow },
        backgroundTouches = RecentlyTouched { touchNow },
        asleepCheck = { asleep },
        quietMode = { quiet },
    )
    private val player get() = engine.player
    private val transitions = mutableListOf<Int>()

    @Before
    fun recordTransitions() {
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += reason
            }
        })
    }

    @After
    fun releaseEngine() {
        engine.release()
    }

    private fun clip(resource: String, name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/$resource")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun long(name: String) = clip("long-16min.mp4", name)

    private fun short(name: String) = clip("short-5s.mp4", name)

    private fun junk(name: String): String {
        val file = File(folder.root, name)
        file.writeBytes(ByteArray(4096) { (it * 31).toByte() })
        return Uri.fromFile(file).toString()
    }

    private fun savedJson(url: String): JSONObject = JSONObject(checkNotNull(savedText(url)) { "no saved record for $url" })

    private fun savedText(url: String): String? =
        context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE).getString(url, null)

    // Media3's run helper fails on any error the player reports, even one the engine recovers from
    private fun runMainLooperUntil(condition: () -> Boolean) = RobolectricUtil.runMainLooperUntil { condition() }

    private fun ready() = run(player).untilState(Player.STATE_READY)

    @Test
    @Covers(121)
    fun theEngineIsMedia3PlayingThePlaylistOnRepeatWithMedia3sOwnFocusHandlingOff() {
        val a = short("a.mp4")
        val b = short("b.mp4")
        engine.open(a, listOf(a, b))
        ready()
        run(player).untilPositionAtLeast(0, 2_000L)

        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
        assertEquals(SeekParameters.NEXT_SYNC, player.seekParameters)
        assertEquals(C.AUDIO_CONTENT_TYPE_MOVIE, player.audioAttributes.contentType)
        assertEquals(C.USAGE_MEDIA, player.audioAttributes.usage)
        assertEquals(listOf(a, b), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
        assertTrue(player.playWhenReady)
        assertTrue(player.isPlaying)
        assertEquals(5_000L, player.duration)
    }

    @Test
    @Covers(121)
    fun theSourceFollowsTheFilesEndingAsK4Picks() {
        val sources = MediaSources(context)
        fun sourceFor(url: String) = sources.createMediaSource(MediaSources.mediaItem(PlayItem.of(FileItem(url), { it })))

        assertTrue(sourceFor("http://192.0.2.1:8003/live/index.m3u8") is HlsMediaSource)
        assertTrue(sourceFor("http://192.0.2.1:8003/live/manifest.MPD") is DashMediaSource)
        assertTrue(sourceFor("http://192.0.2.1:8003/t/clip.mp4") is ProgressiveMediaSource)
        assertTrue(sourceFor("content://com.android.externalstorage.documents/tree/primary%3At/document/primary%3At%2Fa.mkv") is ProgressiveMediaSource)
        val item = MediaSources.mediaItem(PlayItem("http://192.0.2.2:8003/t/a.mp4", "http://192.0.2.1:8003/t/a.mp4", "a", MediaSourceType.PROGRESSIVE))
        assertEquals("http://192.0.2.1:8003/t/a.mp4", item.mediaId)
        assertEquals(Uri.parse("http://192.0.2.2:8003/t/a.mp4"), item.localConfiguration!!.uri)
        assertEquals("a", item.mediaMetadata.title)
        assertEquals("a", item.mediaMetadata.subtitle)
    }

    @Test
    @Covers(121)
    fun aStreamingFilePlaysFromTheServerThatAnswered() {
        val url = "http://192.0.2.1:8003/t/a.mp4"
        val resolving = PlayerEngine(
            context, files, settings, resolve = { it.replace("192.0.2.1", "192.0.2.2") }, log = log,
            endCloser = PlaylistEndCloser(endTimers) {}, timers = ClockTimers(clock, Looper.getMainLooper()),
            elapsedRealtime = clock::elapsedRealtime, builder = ExoPlayer.Builder(context, renderers).setClock(clock),
        )
        try {
            resolving.open(url, listOf(url))
            val item: MediaItem = resolving.player.getMediaItemAt(0)
            assertEquals(url, item.mediaId)
            assertEquals(Uri.parse("http://192.0.2.2:8003/t/a.mp4"), item.localConfiguration!!.uri)
        } finally {
            resolving.release()
        }
    }

    @Test
    @Covers(85, 86)
    fun thePositionAndDurationAreStoredOnTheFileEverySecondWhilePlaying() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()
        for (second in 1..5) {
            run(player).untilPositionAtLeast(second * 1_000L + 500L)
            val stored = files[a]
            assertTrue("stored ${stored.position}, playing ${player.currentPosition}", player.currentPosition - stored.position in 0L..1_000L)
            assertTrue(stored.position >= (second - 1) * 1_000L)
            assertEquals(960_000L, stored.duration)
        }
        engine.pause()
        val paused = files[a].position
        clock.advanceTime(5_000L)
        run(player).untilPendingCommandsAreFullyHandled()
        assertEquals("no tick stores while paused", paused, files[a].position)
        assertEquals(paused, savedJson(a).getLong("position"))
    }

    @Test
    @Covers(85)
    fun theFinishedMarkFollowsThePositionOnEveryTick() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()
        engine.seek(SeekAction.SeekTo(945_000L))
        run(player).untilPositionAtLeast(946_500L)
        assertTrue("within twice the near-ending offset of the end", files[a].finished)

        engine.seek(SeekAction.SeekTo(600_000L))
        run(player).untilPositionAtLeast(601_500L)
        assertFalse("seeking back clears it again", files[a].finished)
    }

    @Test
    @Covers(85, 86)
    fun savesFollowK4sCadenceWhilePlaying() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()
        engine.pause()
        engine.seek(SeekAction.SeekTo(10_000L))
        ready()
        val savedAt = mutableListOf<Long>()
        var last = savedText(a)?.let { JSONObject(it).getLong("position") }
        engine.resume()
        for (second in 0..140) {
            run(player).untilPositionAtLeast(10_000L + second * 1_000L + 500L)
            val saved = savedText(a)?.let { JSONObject(it).getLong("position") }
            if (saved != last) savedAt += second.toLong()
            last = saved
        }
        val gaps = savedAt.zipWithNext { earlier, later -> later - earlier }
        assertEquals("first save on resuming: $savedAt", 0L, savedAt.firstOrNull())
        assertEquals("each gap one tick longer, up to 15: $savedAt", (2L..15L).toList() + 15L, gaps)
    }

    @Test
    @Covers(93)
    fun everyTrackChangeSavesTheCurrentFileAsTheLastPlayed() {
        val a = short("a.mp4")
        val b = short("b.mp4")
        val c = short("c.mp4")
        engine.open(b, listOf(a, b, c))
        assertEquals(b, settings.lastPlayItem())
        assertEquals(listOf(b, c, a), engine.fileList)

        engine.playNext()
        assertEquals(c, engine.url)
        assertEquals(c, settings.lastPlayItem())

        engine.playPrevious()
        assertEquals(b, settings.lastPlayItem())

        assertFalse(engine.playItem(a))
        assertEquals(a, settings.lastPlayItem())
        assertEquals(2, player.currentMediaItemIndex)
    }

    @Test
    @Covers(93, 124)
    fun nearTheEndOfALongFileItIsMarkedFinishedSavedAndTheNextFilePlays() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        engine.seek(SeekAction.SeekTo(950_000L))

        run(player).untilMediaItemIndex(1)

        assertTrue(files[a].finished)
        assertTrue(savedJson(a).getBoolean("finished"))
        assertEquals(b, engine.url)
        assertEquals(b, settings.lastPlayItem())
        assertTrue("b resumes where it was", player.currentPosition in 120_000L..121_000L)
        assertEquals(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, transitions.last())
        assertTrue(player.playWhenReady)
    }

    @Test
    @Covers(120, 124)
    fun afterAReallyShortFileThePlayersOwnRepeatCarriesOnIntoANextFileThatStartsAtZero() {
        val a = short("a.mp4")
        val b = short("b.mp4")
        engine.open(a, listOf(a, b))
        ready()

        run(player).untilMediaItemIndex(1)

        assertTrue(files[a].finished)
        assertEquals(b, engine.url)
        assertEquals(b, settings.lastPlayItem())
        assertTrue(player.currentPosition < 1_000L)
        assertEquals("the player moved on by itself", Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, transitions.last())
    }

    @Test
    @Covers(124)
    fun afterAReallyShortFileANextFileWithASavedPositionIsPlayedFromIt() {
        val a = short("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(position = 60_000L, duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()

        run(player).untilMediaItemIndex(1)

        assertEquals(b, engine.url)
        assertTrue(player.currentPosition in 60_000L..61_000L)
        assertEquals(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, transitions.last())
    }

    @Test
    @Covers(124)
    fun asInK4AReallyShortFileClearsTheNextFilesFinishedMarkSoItPlaysAgain() {
        val a = short("a.mp4")
        val b = short("b.mp4")
        val c = short("c.mp4")
        files.update(b) { it.copy(finished = true, position = 4_000L, duration = 5_000L) }
        engine.open(a, listOf(a, b, c))
        ready()

        run(player).untilMediaItemIndex(1)

        assertEquals(b, engine.url)
        assertTrue("b plays again from its start", player.currentPosition < 1_000L)
    }

    @Test
    @Covers(86, 132)
    fun anErrorMovesTheFileFiveMinutesOnMarksItErroredAndPlaysTheNext() {
        val bad = junk("bad.mp4")
        val good = long("good.mp4")
        files.update(bad) { it.copy(position = 60_000L, duration = 3_600_000L) }
        engine.open(bad, listOf(bad, good))

        runMainLooperUntil { engine.url == good && player.playbackState == Player.STATE_READY }

        assertEquals(360_000L, files[bad].position)
        assertTrue(files[bad].error)
        assertFalse(files[bad].finished)
        assertTrue(savedJson(bad).getBoolean("error"))
        assertEquals(good, engine.url)
        assertEquals(listOf(good, bad), engine.fileList)
        assertEquals(good, player.currentMediaItem!!.mediaId)
        assertTrue(player.playWhenReady)
        assertEquals(1, errors.size)
    }

    @Test
    @Covers(132)
    fun aDecoderFailingToLetGoOfTheFileBeforeLoadsTheOpenedFileAgainUnmarked() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(position = 60_000L, duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        var playerErrors = 0
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playerErrors++
            }
        })

        videoDisableFailures.set(1)
        engine.open(b, listOf(a, b))
        runMainLooperUntil { playerErrors == 1 && player.playerError == null && player.playbackState == Player.STATE_READY }
        val readyAt = clock.elapsedRealtime()
        runMainLooperUntil { clock.elapsedRealtime() >= readyAt + 2_000L }

        assertFalse(files[b].error)
        assertFalse(files[a].error)
        assertEquals(b, engine.url)
        assertEquals(b, player.currentMediaItem!!.mediaId)
        assertTrue(player.isPlaying)
        assertTrue("b plays on from its saved 1:00, not 6:00", player.currentPosition in 60_000L..70_000L)
        assertEquals(1, errors.size)
    }

    @Test
    @Covers(132)
    fun aFilePausedWhileItLoadsStaysPausedWhenItLoadsAgainAfterAnUnexpectedError() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        engine.open(a, listOf(a, b))
        ready()

        videoDisableFailures.set(1)
        engine.open(b, listOf(a, b))
        engine.pause()
        runMainLooperUntil { errors.size == 1 && player.playerError == null && player.playbackState == Player.STATE_READY }

        assertFalse(files[b].error)
        assertEquals(b, engine.url)
        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(132)
    fun aFileOpenedAgainAfterAStopDuringItsSecondLoadStillLoadsAgainOnAnUnexpectedError() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(position = 60_000L, duration = 960_000L) }
        var playerErrors = 0
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playerErrors++
            }
        })
        videoEnableFailures.set(2)
        engine.open(b, listOf(a, b))
        runMainLooperUntil { playerErrors == 1 }
        engine.stop()
        runMainLooperUntil { playerErrors == 2 }

        videoEnableFailures.set(1)
        engine.open(b, listOf(a, b))
        runMainLooperUntil { playerErrors == 3 && player.playerError == null && player.playbackState == Player.STATE_READY }

        assertFalse(files[b].error)
        assertEquals(b, engine.url)
        assertEquals(b, player.currentMediaItem!!.mediaId)
        assertTrue(player.playWhenReady)
    }

    @Test
    @Covers(132)
    fun anUnexpectedErrorLoadingTheFileAgainMarksItAndPlaysTheNext() {
        val bad = long("bad.mp4")
        val good = long("good.mp4")
        files.update(bad) { it.copy(position = 60_000L, duration = 960_000L) }
        videoEnableFailures.set(2)
        engine.open(bad, listOf(bad, good))

        runMainLooperUntil { engine.url == good && player.playbackState == Player.STATE_READY }

        assertEquals(360_000L, files[bad].position)
        assertTrue(files[bad].error)
        assertEquals(good, player.currentMediaItem!!.mediaId)
        assertEquals(2, errors.size)
    }

    @Test
    @Covers(132)
    fun anErrorNearTheEndMarksTheFileFinished() {
        val bad = junk("bad.mp4")
        val good = long("good.mp4")
        files.update(bad) { it.copy(position = 590_000L, duration = 600_000L) }
        engine.open(bad, listOf(bad, good))

        runMainLooperUntil { engine.url == good && player.playbackState == Player.STATE_READY }

        assertEquals(590_000L, files[bad].position)
        assertTrue(files[bad].finished)
        assertTrue(files[bad].error)
        assertEquals(good, engine.url)
    }

    @Test
    @Covers(132)
    fun anErrorWithNothingLeftToPlayEndsThePlaylist() {
        val bad = junk("bad.mp4")
        engine.open(bad, listOf(bad))

        run(player).untilPlayerError()
        assertFalse(player.playWhenReady)
        endTimers.advanceTo(PlaylistEndCloser.FINISH_DELAY)

        assertTrue(files[bad].error)
        assertTrue(closed)
    }

    @Test
    @Covers(132)
    fun aMissingFileIsMarkedErroredWithoutReportingIt() {
        val missing = Uri.fromFile(File(folder.root, "missing.mp4")).toString()
        val good = long("good.mp4")
        engine.open(missing, listOf(missing, good))

        runMainLooperUntil { engine.url == good && player.playbackState == Player.STATE_READY }

        assertTrue(files[missing].error)
        assertEquals(0, errors.size)
    }

    @Test
    @Covers(132)
    fun playingAgainAfterAnErrorEndedThePlaylistKeepsTheFileMovedOn() {
        val bad = junk("bad.mp4")
        files.update(bad) { it.copy(position = 60_000L, duration = 3_600_000L) }
        engine.open(bad, listOf(bad))
        run(player).untilPlayerError()

        engine.resume()
        val resumedAt = clock.elapsedRealtime()
        runMainLooperUntil { clock.elapsedRealtime() >= resumedAt + 3_000L }

        assertEquals(360_000L, files[bad].position)
        assertTrue(files[bad].error)
    }

    @Test
    fun releasingTheEngineCancelsAPendingPlaylistEndClose() {
        val bad = junk("bad.mp4")
        engine.open(bad, listOf(bad))
        run(player).untilPlayerError()

        engine.release()
        endTimers.advanceTo(PlaylistEndCloser.FINISH_DELAY)

        assertFalse(closed)
    }

    @Test
    fun aSeekBackIsFrameExactThenSeeksGoBackToTheNextSyncFrame() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()
        engine.seek(SeekAction.SeekTo(120_000L))
        run(player).untilPositionAtLeast(120_500L)

        engine.seekBackward()

        assertEquals(SeekParameters.NEXT_SYNC, player.seekParameters)
        assertTrue(player.currentPosition in 105_000L..106_000L)
    }

    @Test
    fun aTapDuringASeekThatIsStillBufferingSeeksAtOnceAsInK4() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()

        engine.seekForward()
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        engine.seekForward()

        assertEquals("the second tap seeks at once, not queued", 60_000L, player.currentPosition)
    }

    @Test
    @Covers(129)
    fun aRepeatSeeksOnAboutEveryThreeHundredMillisecondsFastDoublesItAndPausingStopsIt() {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()
        clock.advanceTime(SeekQueue.SEEK_REPEAT_DELAY_LONG + 1)
        run(player).untilPendingCommandsAreFullyHandled()
        val seeks = SeekLog(player, clock)

        engine.seekForwardRepeat()
        runMainLooperUntil { seeks.size >= 4 }

        assertEquals(List(4) { 30_000L }, seeks.steps().take(4))
        seeks.assertRepeatPace(0)
        assertTrue(engine.isSeekRepeat)

        engine.toggleSeekRepeatFast()
        val fastFrom = seeks.size
        runMainLooperUntil { seeks.size >= fastFrom + 3 }
        assertEquals(List(3) { 60_000L }, seeks.steps(fastFrom).take(3))
        seeks.assertRepeatPace(fastFrom)

        engine.pause()
        val stoppedAt = seeks.size
        engine.resume()
        val resumedAt = clock.elapsedRealtime()
        runMainLooperUntil { clock.elapsedRealtime() >= resumedAt + 2_000L }

        assertFalse(engine.isSeekRepeat)
        assertFalse(engine.isSeekRepeatFast)
        assertEquals(stoppedAt, seeks.size)
    }

    @Test
    fun aRepeatGoingOnToAFileUnderThreeMinutesIsNoLongerFast() {
        val a = long("a.mp4")
        val b = short("b.mp4")
        files.update(b) { it.copy(duration = 5_000L) }
        engine.open(a, listOf(a, b))
        ready()
        engine.seek(SeekAction.SeekTo(900_000L))
        ready()

        engine.seekForwardRepeat()
        engine.toggleSeekRepeatFast()
        runMainLooperUntil { engine.url == b }

        assertTrue(engine.isSeekRepeat)
        assertFalse(engine.isSeekRepeatFast)
    }

    private val audio = context.getSystemService(AudioManager::class.java)

    private fun setVolume(volume: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)

    private fun runFor(millis: Long) {
        val start = clock.elapsedRealtime()
        runMainLooperUntil { clock.elapsedRealtime() >= start + millis }
    }

    private fun playLong(): String {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        ready()
        return a
    }

    @Test
    @Covers(133)
    fun pushedToTheBackgroundTheVolumeTurnedDownTo0PausesWithNoExit() {
        var exits = 0
        engine.zeroVolumeListener = { exits++ }
        setVolume(5)
        playLong()
        engine.push()
        runFor(2_000L)
        assertTrue(player.playWhenReady)

        setVolume(0)
        runFor(2_000L)

        assertFalse(player.playWhenReady)
        assertTrue(engine.isPushed)
        assertEquals(0, exits)
    }

    @Test
    @Covers(133)
    fun inSplitScreenOrPictureInPictureTheVolumeTurnedDownTo0PausesAndTheScreenExits() {
        var exits = 0
        var windowed = false
        engine.windowedScreen = { windowed }
        engine.zeroVolumeListener = { exits++ }
        setVolume(5)
        playLong()
        windowed = true
        runFor(2_000L)
        assertTrue(player.playWhenReady)

        setVolume(0)
        runFor(3_000L)

        assertFalse(player.playWhenReady)
        assertEquals(1, exits)
    }

    @Test
    @Covers(133)
    fun withTheScreenFullAndNothingPushedVolume0KeepsPlaying() {
        var exits = 0
        engine.zeroVolumeListener = { exits++ }
        setVolume(5)
        playLong()

        setVolume(0)
        runFor(3_000L)

        assertTrue(player.playWhenReady)
        assertEquals(0, exits)
    }

    @Test
    @Covers(133)
    fun volume0AlreadyWhenSplitScreenBeginsPausesAsK4sFirstCheckCountsItTurnedDown() {
        var windowed = false
        engine.windowedScreen = { windowed }
        setVolume(0)
        playLong()
        runFor(2_000L)
        assertTrue(player.playWhenReady)

        windowed = true
        runFor(2_000L)

        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(133)
    fun inSplitScreenAtVolume0TheOpenOfThePreloadedFilePlaysOnAsK4sOneScreenController() {
        var exits = 0
        engine.windowedScreen = { true }
        engine.zeroVolumeListener = { exits++ }
        setVolume(0)
        val a = long("a.mp4")
        engine.prepare(a, listOf(a))
        runFor(2_000L)

        engine.open(a, listOf(a))
        runFor(3_000L)

        assertTrue(player.playWhenReady)
        assertEquals(0, exits)
    }

    @Test
    @Covers(133)
    fun afterAStopAVolumeStill0WhenSplitScreenBeginsPausesAsK4sNextScreenController() {
        var windowed = false
        engine.windowedScreen = { windowed }
        setVolume(5)
        val a = playLong()
        engine.push()
        setVolume(0)
        runFor(2_000L)
        assertFalse(player.playWhenReady)

        engine.stop()
        engine.open(a, listOf(a))
        runFor(2_000L)
        assertTrue(player.playWhenReady)
        windowed = true
        runFor(2_000L)

        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(133)
    fun playedAgainAtVolume0AfterThePauseItPlaysOn() {
        setVolume(5)
        playLong()
        engine.push()
        setVolume(0)
        runFor(2_000L)
        assertFalse(player.playWhenReady)

        engine.resume()
        runFor(3_000L)

        assertTrue(player.playWhenReady)
    }

    @Test
    @Covers(281)
    fun aPauseCountsAsATouchUntilTheResumeAndAPlayForTenMinutes() {
        playLong()
        assertFalse("opening isn't a touch", engine.isRecentlyTouched)

        engine.pause()
        touchNow += 2 * RecentlyTouched.TOUCHED_TIME
        assertTrue("paused, it stays touched", engine.isRecentlyTouched)

        engine.resume()
        touchNow += RecentlyTouched.TOUCHED_TIME - 1
        assertTrue("the Play counts, where K4's resume only ends the pause's (P5-D45)", engine.isRecentlyTouched)
        touchNow += 1
        assertFalse(engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun aTappedSeekOrAJumpCountsUntilTheFileChanges() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        engine.seekBackward()
        touchNow += 2 * RecentlyTouched.TOUCHED_TIME
        assertTrue("touched until the file changes", engine.isRecentlyTouched)

        engine.playNext()
        run(player).untilPendingCommandsAreFullyHandled()
        assertEquals(b, engine.url)
        assertFalse(engine.isRecentlyTouched)

        engine.jump(120f, 1500f)
        touchNow += 2 * RecentlyTouched.TOUCHED_TIME
        assertTrue(engine.isRecentlyTouched)
        engine.playPrevious()
        run(player).untilPendingCommandsAreFullyHandled()
        assertFalse(engine.isRecentlyTouched)

        files.update(a) { it.copy(duration = 0L) }
        engine.jump(120f, 1500f)
        assertFalse("not while the saved duration is unknown", engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun asInK4MovingOnToAFileUnderThreeMinutesOrNeverPlayedCountsAsATouch() {
        val a = long("a.mp4")
        val b = short("b.mp4")
        files.update(b) { it.copy(duration = 5_000L) }
        engine.open(a, listOf(a, b))
        ready()

        engine.playNext()
        run(player).untilPendingCommandsAreFullyHandled()

        assertEquals(b, engine.url)
        assertTrue(engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun aRepeatsOwnSeeksArentTouchesAndItsFastToggleCountsFiveMinutes() {
        playLong()
        clock.advanceTime(SeekQueue.SEEK_REPEAT_DELAY_LONG + 1)
        run(player).untilPendingCommandsAreFullyHandled()
        val seeks = SeekLog(player, clock)

        engine.seekForwardRepeat()
        runMainLooperUntil { seeks.size >= 3 }
        assertFalse(engine.isRecentlyTouched)

        engine.toggleSeekRepeatFast()
        val touchedAt = touchNow
        val fastFrom = seeks.size
        runMainLooperUntil { seeks.size >= fastFrom + 2 }
        assertTrue(engine.isSeekRepeat)
        touchNow = touchedAt + RecentlyTouched.TOUCHED_TIME_SHORT - 1
        assertTrue(engine.isRecentlyTouched)
        touchNow = touchedAt + RecentlyTouched.TOUCHED_TIME_SHORT
        assertFalse("the repeat's next seek resumed, and 5 min have gone", engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun aPushHandsTheTouchesToTheBackgroundsOwnAndTheScreensStartAfreshAsK4sTwoControllers() {
        setVolume(5)
        playLong()
        engine.pause()
        engine.push()
        assertFalse("the background's own, never touched", engine.isRecentlyTouched)

        engine.pause()
        touchNow += 2 * RecentlyTouched.TOUCHED_TIME
        assertTrue(engine.isRecentlyTouched)
        engine.takeBack()
        assertFalse("the screen's start afresh", engine.isRecentlyTouched)

        touchNow += RecentlyTouched.TOUCHED_TIME - 1
        engine.push()
        assertTrue("the take back counts for the background", engine.isRecentlyTouched)
        touchNow += 1
        assertFalse(engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun theScreensEveryStartAndAStopEndingAPushCountForTheNextPush() {
        setVolume(5)
        val a = playLong()
        engine.backgroundStopped()
        touchNow += RecentlyTouched.TOUCHED_TIME - 1
        engine.push()
        assertTrue(engine.isRecentlyTouched)
        touchNow += 1
        assertFalse(engine.isRecentlyTouched)

        engine.stop()
        assertFalse("the screen's start afresh", engine.isRecentlyTouched)
        engine.open(a, listOf(a))
        engine.push()
        assertTrue(engine.isRecentlyTouched)

        touchNow += RecentlyTouched.TOUCHED_TIME
        engine.open(a, listOf(a))
        engine.push()
        assertTrue("an open ending a push counts too", engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun theScreensOwnStopKeepsItsTouch() {
        val a = playLong()
        engine.stop()
        engine.open(a, listOf(a))
        assertTrue(engine.isRecentlyTouched)
    }

    @Test
    @Covers(281)
    fun aNewScreenStartsAfreshAsK4sNextScreenControllerAndLeavesTheBackgroundsTouches() {
        setVolume(5)
        val a = playLong()
        engine.backgroundStopped()
        engine.stop()
        engine.screenStarted()
        engine.open(a, listOf(a))
        assertFalse(engine.isRecentlyTouched)

        engine.push()
        assertTrue(engine.isRecentlyTouched)
    }

    private fun asleepTold(): () -> Int {
        var told = 0
        engine.asleepListener = { told++ }
        return { told }
    }

    private fun openTwoLong(): Pair<String, String> {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        return a to b
    }

    @Test
    @Covers(280)
    fun untouchedAtNightTheFileStopsAtItsEndMarkedFinishedAndTheScreenIsTold() {
        val told = asleepTold()
        asleep = true
        val (a, b) = openTwoLong()
        engine.seek(SeekAction.SeekTo(950_000L))

        runMainLooperUntil { !player.playWhenReady || engine.url == b }
        runFor(2_000L)

        assertEquals(a, engine.url)
        assertFalse(player.playWhenReady)
        assertTrue(files[a].finished)
        assertTrue(savedJson(a).getBoolean("finished"))
        assertTrue("in the last 3 s", files[a].position > 960_000L - PlaybackRules.IS_ENDING)
        assertEquals(1, told())
    }

    @Test
    @Covers(280)
    fun atNightAFileTouchedTenMinutesAgoOrLessPlaysOnIntoTheNext() {
        val told = asleepTold()
        asleep = true
        val (_, b) = openTwoLong()
        engine.pause()
        engine.resume()
        touchNow += RecentlyTouched.TOUCHED_TIME - 1
        engine.seek(SeekAction.SeekTo(950_000L))

        runMainLooperUntil { !player.playWhenReady || engine.url == b }

        assertEquals(b, engine.url)
        assertTrue(player.playWhenReady)
        assertEquals(0, told())
    }

    @Test
    @Covers(280)
    fun pushedToTheBackgroundTheNightStopOnlyPausesAsK4sBackgroundControllerHasNoListener() {
        val told = asleepTold()
        asleep = true
        setVolume(5)
        val (a, b) = openTwoLong()
        engine.push()
        engine.seek(SeekAction.SeekTo(950_000L))

        runMainLooperUntil { !player.playWhenReady || engine.url == b }
        runFor(2_000L)

        assertEquals(a, engine.url)
        assertFalse(player.playWhenReady)
        assertTrue(engine.isPushed)
        assertTrue(files[a].finished)
        assertEquals(0, told())
    }

    @Test
    @Covers(280)
    fun atNightAForwardRepeatTouchedOverFiveMinutesAgoStopsAtTheEndBeforeTheNextFile() {
        val told = asleepTold()
        asleep = true
        val (a, b) = openTwoLong()
        engine.seek(SeekAction.SeekTo(900_000L))
        ready()
        engine.pause()
        engine.resume()
        touchNow += RecentlyTouched.TOUCHED_TIME_SHORT

        engine.seekForwardRepeat()
        runMainLooperUntil { told() > 0 || engine.url == b }

        assertEquals(a, engine.url)
        assertFalse(player.playWhenReady)
        assertFalse(engine.isSeekRepeat)
        assertTrue(files[a].finished)
        assertTrue("stopped by the repeat's seek, before the last 3 s", files[a].position < 960_000L - PlaybackRules.IS_ENDING)
        assertEquals(1, told())
    }

    @Test
    @Covers(280)
    fun atNightAForwardRepeatOnAShortFileStopsInItsLastSecondsBeforeTheNextFile() {
        val told = asleepTold()
        asleep = true
        val a = short("a.mp4")
        val b = short("b.mp4")
        engine.open(a, listOf(a, b))
        ready()

        engine.seekForwardRepeat()
        runMainLooperUntil { told() > 0 || engine.url == b }
        runFor(2_000L)

        assertEquals(a, engine.url)
        assertFalse(player.playWhenReady)
        assertFalse(engine.isSeekRepeat)
        assertTrue(files[a].finished)
        assertEquals(1, told())
    }

    @Test
    @Covers(280)
    fun pushedAtNightAForwardRepeatOnAShortFileStopsInItsLastSecondsWhereK4PlaysOnIntoTheNextFile() {
        val told = asleepTold()
        asleep = true
        setVolume(5)
        val a = short("a.mp4")
        val b = short("b.mp4")
        engine.open(a, listOf(a, b))
        ready()
        engine.push()
        // the fade-in done first, so that its steps can't hold back the repeat's second seek past the tick's end check
        runMainLooperUntil { player.volume == 1f }

        engine.seekForwardRepeat()
        runMainLooperUntil { !player.playWhenReady || engine.url == b }
        runFor(2_000L)

        assertEquals("the stop holds against the repeat's seek (P5-D47)", a, engine.url)
        assertFalse(player.playWhenReady)
        assertFalse(engine.isSeekRepeat)
        assertTrue(engine.isPushed)
        assertTrue(files[a].finished)
        assertEquals(0, told())
    }

    // a paused at 958 s of 960 at night, its pause's touch 20 min back, so untouched once a resume clears it
    private fun pausedInTheLastSecondsLongUntouched(): Pair<String, String> {
        val (a, b) = openTwoLong()
        engine.pause()
        engine.seek(SeekAction.SeekTo(958_000L, exact = true))
        run(player).untilPendingCommandsAreFullyHandled()
        touchNow += 2 * RecentlyTouched.TOUCHED_TIME
        asleep = true
        return a to b
    }

    @Test
    @Covers(280, 281)
    fun atNightAPlayOnAFilePausedInItsLastSecondsCountsAsATouchFirstSoItPlaysOnIntoTheNext() {
        val told = asleepTold()
        val (_, b) = pausedInTheLastSecondsLongUntouched()

        engine.resume()
        runMainLooperUntil { !player.playWhenReady || engine.url == b }

        assertEquals("touched before the resume's position check, where K4 stops (P5-D45)", b, engine.url)
        assertTrue(player.playWhenReady)
        assertEquals(0, told())
    }

    @Test
    @Covers(280, 281)
    fun atNightASeekTapOnAFilePausedInItsLastSecondsCountsAsATouchFirstSoItPlaysOnIntoTheNext() {
        val told = asleepTold()
        val (_, b) = pausedInTheLastSecondsLongUntouched()

        engine.seekBackward()
        runMainLooperUntil { !player.playWhenReady || engine.url == b }

        assertEquals("touched before the resume's position check, where K4 stops (P5-D45)", b, engine.url)
        assertTrue(player.playWhenReady)
        assertEquals(0, told())
    }

    @Test
    @Covers(280)
    fun atNightAForwardRepeatTouchedUnderFiveMinutesAgoGoesOnToTheNextFile() {
        val told = asleepTold()
        asleep = true
        val (_, b) = openTwoLong()
        engine.seek(SeekAction.SeekTo(900_000L))
        ready()
        engine.pause()
        engine.resume()
        touchNow += RecentlyTouched.TOUCHED_TIME_SHORT - 60_000L

        engine.seekForwardRepeat()
        runMainLooperUntil { told() > 0 || engine.url == b }

        assertEquals(b, engine.url)
        assertTrue(player.playWhenReady)
        assertEquals(0, told())
    }

    // a long clip in a subfolder, whose name K4's bounce reads in the link (zstream) or not (t)
    private fun longIn(subfolder: String, name: String): String {
        File(folder.root, subfolder).mkdirs()
        return long("$subfolder/$name")
    }

    @Test
    @Covers(116)
    fun inABounceFolderTheNextFileOfTheSameTypeGivesWayToThePreviousOneOfTheOther() {
        val jav = longIn("zstream", "AB ABC-001.mp4")
        val a = longIn("zstream", "Other 1.mp4")
        val b = longIn("zstream", "Other 2.mp4")
        files.update(jav) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(a, listOf(jav, a, b))
        ready()
        engine.seek(SeekAction.SeekTo(950_000L))

        runMainLooperUntil { engine.url != a }

        assertEquals(jav, engine.url)
        assertTrue(files[a].finished)
        assertTrue(player.playWhenReady)
        assertTrue("the JAV file resumes where it was", player.currentPosition in 120_000L..121_000L)
    }

    @Test
    @Covers(117)
    fun duringARepeatWithOneTypeLeftAndTheNextFileNeverPlayedItStopsAsAtThePlaylistsEnd() {
        val a = longIn("t", "Other 1.mp4")
        val b = longIn("t", "Other 2.mp4")
        val c = longIn("t", "Other 3.mp4")
        engine.open(a, listOf(a, b, c))
        ready()
        engine.seek(SeekAction.SeekTo(900_000L))
        ready()

        engine.seekForwardRepeat()
        runMainLooperUntil { !player.playWhenReady || engine.url != a }
        endTimers.advanceTo(PlaylistEndCloser.FINISH_DELAY)

        assertEquals(a, engine.url)
        assertFalse(player.playWhenReady)
        assertTrue(files[a].finished)
        assertFalse(engine.isSeekRepeat)
        assertTrue(closed)
    }

    @Test
    @Covers(117)
    fun withOneTypeLeftARepeatGoesOnToANextFileOfAtMostSixtyFiveMinutesAndNextWithoutARepeatAlwaysGoesOn() {
        val a = longIn("t", "Other 1.mp4")
        val b = longIn("t", "Other 2.mp4")
        val c = longIn("t", "Other 3.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b, c))
        ready()
        engine.seek(SeekAction.SeekTo(900_000L))
        ready()

        engine.seekForwardRepeat()
        runMainLooperUntil { !player.playWhenReady || engine.url != a }

        assertEquals(b, engine.url)
        assertTrue(engine.isSeekRepeat)

        engine.cancelSeekRepeat()
        engine.playNext()

        assertEquals("c, never played, plays without a repeat", c, engine.url)
        assertTrue(player.playWhenReady)
        endTimers.advanceTo(PlaylistEndCloser.FINISH_DELAY)
        assertFalse(closed)
    }

    @Test
    @Covers(118)
    fun inQuietModeARepeatInZstreamMovesOnAtTheEndOfAPartAndGoesOnInTheNextFile() {
        quiet = true
        File(folder.root, "zstream").mkdirs()
        val a = clip("long-60min.mp4", "zstream/Other 1.mp4")
        val b = longIn("zstream", "AB ABC-001.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()

        engine.seekForwardRepeat()
        runMainLooperUntil { engine.url != a || !player.playWhenReady }

        assertEquals(b, engine.url)
        assertTrue(engine.isSeekRepeat)
        assertFalse("moved on, not finished", files[a].finished)
        // from its first seek's ready at 30 s, 59.5 min left: 2 parts of 25 min (50 halved, not fast) at most, so 29:45
        // less a 30 s seek is the end of the part, and the first ready past 29:45 moves on
        assertTrue("left at ${files[a].position}", files[a].position in 1_785_001L..1_830_000L)
        runMainLooperUntil { player.currentPosition > 60_000L }
        assertTrue("the repeat goes on in the next file", engine.isSeekRepeat)
    }

    @Test
    @Covers(118)
    fun theScreensStartDropsTheBackgroundsBouncePositionSoTheNextPushDoesntMoveOnWithoutARepeat() {
        setVolume(5)
        File(folder.root, "zstream").mkdirs()
        val a = clip("long-60min.mp4", "zstream/Other 1.mp4")
        val b = longIn("zstream", "AB ABC-001.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        engine.push()
        engine.seekForwardRepeat()
        runMainLooperUntil { player.currentPosition > 60_000L }

        engine.backgroundStopped()
        engine.takeBack()
        engine.push()
        quiet = true
        engine.seek(SeekAction.SeekTo(2_400_000L))
        ready()

        assertEquals(a, engine.url)
        assertFalse(files[b].finished)
    }

    @Test
    @Covers(118)
    fun inQuietModeABouncePositionLeftFromAnEndedRepeatNeverMovesOnAndABackwardRepeatWorksOutItsOwn() {
        quiet = true
        File(folder.root, "zstream").mkdirs()
        val a = clip("long-60min.mp4", "zstream/Other 1.mp4")
        val b = longIn("zstream", "AB ABC-001.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        engine.seekForwardRepeat()
        runMainLooperUntil { player.currentPosition > 60_000L }
        engine.cancelSeekRepeat()

        engine.seek(SeekAction.SeekTo(2_400_000L))
        ready()
        assertEquals("past the part's end with no repeat, where K4 moves on (P5-D71)", a, engine.url)

        engine.seekBackwardRepeat()
        val from = player.currentPosition
        runMainLooperUntil { engine.url != a || player.currentPosition < from - 30_000L }
        assertEquals("the backward repeat's own position is ahead of it", a, engine.url)
        assertTrue(engine.isSeekRepeat)
        assertFalse(files[b].finished)
    }

    @Test
    @Covers(119)
    fun aFastRepeatInZstreamStaysFastOverAJavFileAndTurnsOffForTheNextFileOfTheOtherType() {
        val jav = longIn("zstream", "AB ABC-001.mp4")
        val other = longIn("zstream", "Other 1.mp4")
        files.update(other) { it.copy(duration = 960_000L) }
        engine.open(jav, listOf(jav, other))
        ready()

        engine.seekForwardRepeat()
        engine.toggleSeekRepeatFast()
        runMainLooperUntil { player.currentPosition > 180_000L }
        assertTrue(engine.isSeekRepeatFast)
        touchNow += RecentlyTouched.TOUCHED_TIME_SHORT + 1

        runMainLooperUntil { engine.url == other && player.currentPosition > 0L && !engine.isSeekRepeatFast }

        assertTrue(engine.isSeekRepeat)
        assertFalse("turned off by the repeat, not by hand: no touch", engine.isRecentlyTouched)
    }

    // a file playing at about 2 min, with its record's position where the seek put it
    private fun playLongAt2Min(): String {
        val a = playLong()
        engine.seek(SeekAction.SeekTo(120_000L))
        run(player).untilPositionAtLeast(120_500L)
        return a
    }

    @Test
    fun aJumpWithin1Point5sOfARemoteTapGoesFromWhereTheTapStartedAndOnlyOnce() {
        val a = playLongAt2Min()
        val start = files[a].position
        engine.markJumpStart()
        engine.seekForward()
        runFor(1_000L)

        engine.jump(120f, 0f)

        assertTrue("from $start, at ${player.currentPosition}", player.currentPosition in start + 10_000L..start + 11_000L)
        val second = files[a].position
        engine.jump(120f, 0f)
        assertTrue("the mark used up: from $second", player.currentPosition in second + 10_000L..second + 11_000L)
    }

    @Test
    fun aJumpPast1Point5sAfterARemoteTapGoesFromWhereTheFileIs() {
        val a = playLongAt2Min()
        val start = files[a].position
        engine.markJumpStart()
        engine.seekForward()
        runFor(RemoteStarts.JUMP_START_TIMEOUT + 500L)
        val now = files[a].position
        assertTrue(now > start + PlaybackRules.seekForwardOffset(960_000L))

        engine.jump(120f, 0f)

        assertTrue("from $now, at ${player.currentPosition}", player.currentPosition in now + 10_000L..now + 11_000L)
    }

    @Test
    fun aHoldAfterARemoteTapGoesBackTo10sBeforeWhereTheTapStartedOnce() {
        val a = playLongAt2Min()
        val start = files[a].position
        engine.markRestStart()
        engine.seekForward()
        runFor(1_000L)

        assertEquals(a, engine.rewindToRestStart(RemoteStarts.HOLD_REWIND))

        assertTrue("at ${player.currentPosition}", player.currentPosition in start - 10_000L..start - 9_000L)
        assertEquals(start - 10_000L, files[a].position)
        assertEquals("the mark used up", "", engine.rewindToRestStart(RemoteStarts.HOLD_REWIND))
    }

    @Test
    fun aHoldAfterTheTappedFileMovedOnPutsThatFilesPositionAndFinishedMarkBackWithNoSeek() {
        val a = long("a.mp4")
        val b = long("b.mp4")
        files.update(b) { it.copy(duration = 960_000L) }
        engine.open(a, listOf(a, b))
        ready()
        engine.seek(SeekAction.SeekTo(900_000L))
        run(player).untilPositionAtLeast(900_500L)
        val start = files[a].position
        assertFalse(files[a].finished)
        engine.markRestStart()
        engine.seek(SeekAction.PlayNext(start))
        run(player).untilPendingCommandsAreFullyHandled()
        assertEquals(b, engine.url)
        assertTrue("the move on marked a finished", files[a].finished)

        assertEquals(a, engine.rewindToRestStart(RemoteStarts.HOLD_REWIND))

        assertEquals("b plays on", b, engine.url)
        assertEquals(start - 10_000L, files[a].position)
        assertFalse(files[a].finished)
    }

    @Test
    fun aHoldPast10sAfterTheRemoteTapLeavesTheFileAsItIs() {
        val a = playLongAt2Min()
        engine.markRestStart()
        runFor(RemoteStarts.REST_START_TIMEOUT + 500L)
        val now = player.currentPosition

        assertEquals("", engine.rewindToRestStart(RemoteStarts.HOLD_REWIND))
        assertTrue(player.currentPosition >= now)
        assertTrue(files[a].position >= 120_000L)
    }

    @Test
    fun theRemotesFastOnStartsAFastForwardRepeatAndFastOffLeavesTheRepeatRunning() {
        playLong()
        engine.setSeekRepeatFast(false)
        assertFalse(engine.isSeekRepeat)

        engine.setSeekRepeatFast(true)
        assertTrue(engine.isSeekRepeat)
        assertTrue(engine.isSeekRepeatFast)

        engine.setSeekRepeatFast(false)
        assertTrue(engine.isSeekRepeat)
        assertFalse(engine.isSeekRepeatFast)

        engine.cancelSeekRepeat()
        engine.startSeekForwardRepeat()
        assertTrue(engine.isSeekRepeat)
        assertTrue(engine.isSeekForwardRepeat)
    }
}
