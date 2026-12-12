package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.streaming.StreamingServer
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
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
 * The engine's streaming failover (K4's recoverStreamingServer) on Robolectric with Media3's fake renderers, against
 * streaming servers on localhost only: a main server whose port is closed, so its loads fail with a connection error,
 * and a backup that answers K4's probe and serves the synthetic 16 min clip (a grey 16x16 frame at 1 fps). The file's
 * link is saved with the main server, as K4 saves them.
 */
@RunWith(RobolectricTestRunner::class)
class StreamingFailoverTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val settings = FolderSettings(stores)
    private val clock = FakeClock(true)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val renderers = RenderersFactory { handler, video, audio, _, _ ->
        val clockHandler = clock.createHandler(handler.looper, null)
        arrayOf(FakeVideoRenderer(clockHandler, video), FakeAudioRenderer(clockHandler, audio))
    }
    private val clip = checkNotNull(javaClass.getResourceAsStream("/clips/long-16min.mp4")).use { it.readBytes() }
    private val backupTargets = CopyOnWriteArrayList<String>()

    @Volatile
    private var probeDelayMillis = 0L

    @Volatile
    private var probeCode = 200
    private val backup = MockWebServer().also { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                backupTargets += request.target
                return when (request.target) {
                    MEDIA, MEDIA_B -> MockResponse.Builder().body(Buffer().write(clip)).build()
                    PROBE -> {
                        Thread.sleep(probeDelayMillis)
                        MockResponse.Builder().code(probeCode).body("[]").build()
                    }
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }
    private val backupPath = backup.url("/").toString()

    // a port that refuses connections: a server started and closed again
    private val downPath = MockWebServer().let { server ->
        server.start()
        server.url("/").toString().also { server.close() }
    }

    private var setting = "$downPath,$backupPath"
    private val servers = StreamingServer({ setting }, log)
    private val engine = PlayerEngine(
        context,
        files,
        settings,
        resolve = servers::resolve,
        log = log,
        endCloser = PlaylistEndCloser(FakeTimers()) {},
        timers = ClockTimers(clock, Looper.getMainLooper()),
        elapsedRealtime = clock::elapsedRealtime,
        builder = ExoPlayer.Builder(context, renderers).setClock(clock),
        servers = servers,
    )
    private val player get() = engine.player
    private val changes = mutableListOf<String>()

    init {
        engine.playlistChangeListener = { changes += it }
    }

    @After
    fun tearDown() {
        engine.release()
        backup.close()
    }

    private fun runMainLooperUntil(condition: () -> Boolean) =
        RobolectricUtil.runMainLooperUntil({ condition() }, WAIT_MILLIS, Clock.DEFAULT)

    private fun local(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private val playingUri get() = player.currentMediaItem?.localConfiguration?.uri.toString()

    @Test
    @Covers(109)
    fun aNetworkErrorPlaysTheSameFileFromTheServerThatAnswersAtItsSavedPosition() {
        val url = "${downPath}media/a.mp4"
        files.update(url) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(url, listOf(url))

        runMainLooperUntil { playingUri.startsWith(backupPath) && player.playbackState == Player.STATE_READY }

        assertEquals(url, engine.url)
        assertEquals(listOf(url), engine.fileList)
        assertEquals("${backupPath}media/a.mp4", playingUri)
        assertTrue(player.playWhenReady)
        assertTrue("from the saved position: ${player.currentPosition}", player.currentPosition >= 120_000L)
        assertFalse(files[url].error)
        assertEquals(listOf(url), changes)
        assertTrue(backupTargets.contains(MEDIA))
    }

    @Test
    @Covers(109)
    fun withNoOtherServerAnsweringTheErrorSkipsToTheNextFile() {
        setting = "$downPath,http://127.0.0.1:1/"
        val url = "${downPath}media/a.mp4"
        val next = local("next.mp4")
        files.update(url) { it.copy(position = 120_000L, duration = 3_600_000L) }
        engine.open(url, listOf(url, next))

        runMainLooperUntil { engine.url == next && player.playbackState == Player.STATE_READY }

        assertTrue(files[url].error)
        assertEquals(420_000L, files[url].position)
        assertTrue(player.playWhenReady)
    }

    @Test
    @Covers(109)
    fun anErrorThatIsntTheNetworksSkipsToTheNextFileWithoutAProbe() {
        setting = "$backupPath,$downPath"
        val url = "${backupPath}media/missing.mp4"
        val next = local("next.mp4")
        engine.open(url, listOf(url, next))

        runMainLooperUntil { engine.url == next && player.playbackState == Player.STATE_READY }

        assertTrue(files[url].error)
        assertFalse("no probe: $backupTargets", backupTargets.contains("/api/media"))
    }

    @Test
    @Covers(109)
    fun aStopDuringTheProbeLeavesTheFileStopped() {
        val url = "${downPath}media/a.mp4"
        files.update(url) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(url, listOf(url))
        runMainLooperUntil { player.playerError != null }

        engine.stop()
        runMainLooperUntil { servers.getActive() == backupPath }
        val until = System.currentTimeMillis() + SETTLE_MILLIS
        runMainLooperUntil { System.currentTimeMillis() >= until }

        assertFalse(player.playWhenReady)
        assertFalse(playingUri.startsWith(backupPath))
        assertFalse(files[url].error)
    }

    @Test
    @Covers(109)
    fun aMoveToAnotherFileDuringTheProbePlaysThatFileFromTheServerThatAnswers() {
        val url = "${downPath}media/a.mp4"
        val next = "${downPath}media/b.mp4"
        engine.open(url, listOf(url, next))
        runMainLooperUntil { player.playerError != null }

        engine.playNext()
        runMainLooperUntil { playingUri.startsWith(backupPath) && player.playbackState == Player.STATE_READY }

        assertEquals(next, engine.url)
        assertEquals("${backupPath}media/b.mp4", playingUri)
        assertTrue(player.playWhenReady)
        assertFalse(files[next].error)
    }

    @Test
    @Covers(109)
    fun anOpenOfThePreloadedFileDuringItsProbeIsntSkippedWhenThatProbeEnds() {
        probeDelayMillis = PROBE_DELAY_MILLIS
        var errors = 0
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                errors++
            }
        })
        val url = "${downPath}media/a.mp4"
        val next = local("next.mp4")
        files.update(url) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.prepare(url, listOf(url, next))
        runMainLooperUntil { player.playerError != null }

        engine.open(url, listOf(url, next))
        runMainLooperUntil { backupTargets.count { it == PROBE } >= 2 && playingUri.startsWith(backupPath) }
        engine.pause()
        val until = System.currentTimeMillis() + PROBE_DELAY_MILLIS + SETTLE_MILLIS
        runMainLooperUntil { System.currentTimeMillis() >= until }

        assertEquals("the open's load failed too", 2, errors)
        assertEquals(url, engine.url)
        assertEquals("${backupPath}media/a.mp4", playingUri)
        assertFalse(files[url].error)
        assertEquals(listOf(url), changes)
    }

    @Test
    @Covers(109)
    fun aPauseDuringTheProbeKeepsTheFileLoadedFromTheServerThatAnswersPaused() {
        probeDelayMillis = PROBE_DELAY_MILLIS
        val url = "${downPath}media/a.mp4"
        files.update(url) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(url, listOf(url))
        runMainLooperUntil { player.playerError != null }

        engine.pause()
        runMainLooperUntil { playingUri.startsWith(backupPath) && player.playbackState == Player.STATE_READY }

        assertEquals(url, engine.url)
        assertFalse(player.playWhenReady)
        assertFalse(engine.isStopped)
        assertFalse(files[url].error)
    }

    @Test
    @Covers(109)
    fun aPauseDuringTheProbeKeepsTheNextFilePausedWhenNoOtherServerAnswers() {
        probeDelayMillis = PROBE_DELAY_MILLIS
        probeCode = 503
        val url = "${downPath}media/a.mp4"
        val next = local("next.mp4")
        files.update(url) { it.copy(position = 120_000L, duration = 3_600_000L) }
        engine.open(url, listOf(url, next))
        runMainLooperUntil { player.playerError != null }

        engine.pause()
        runMainLooperUntil { engine.url == next && player.playbackState == Player.STATE_READY }

        assertTrue(files[url].error)
        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(109)
    fun aPauseDuringTheProbeKeepsTheFilesSkippedAfterItPaused() {
        probeDelayMillis = PROBE_DELAY_MILLIS
        probeCode = 503
        val url = "${downPath}media/a.mp4"
        val second = "${downPath}media/b.mp4"
        val third = local("third.mp4")
        engine.open(url, listOf(url, second, third))
        runMainLooperUntil { player.playerError != null }

        engine.pause()
        runMainLooperUntil { engine.url == third && player.playbackState == Player.STATE_READY }

        assertTrue(files[second].error)
        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(109)
    fun aFullFocusLossDuringTheProbeLeavesTheFileLoadedFromTheServerThatAnswersStopped() {
        probeDelayMillis = PROBE_DELAY_MILLIS
        val url = "${downPath}media/a.mp4"
        files.update(url) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.open(url, listOf(url))
        runMainLooperUntil { player.playerError != null }

        audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        runMainLooperUntil { playingUri.startsWith(backupPath) && player.playbackState == Player.STATE_READY }

        assertFalse(player.playWhenReady)
        assertTrue(engine.isStopped)
    }

    @Test
    @Covers(109)
    fun aPauseAfterAnOpenOfThePreloadedFileDuringItsProbeKeepsItPaused() {
        probeDelayMillis = PROBE_DELAY_MILLIS
        var errors = 0
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                errors++
            }
        })
        val url = "${downPath}media/a.mp4"
        val next = local("next.mp4")
        files.update(url) { it.copy(position = 120_000L, duration = 960_000L) }
        engine.prepare(url, listOf(url, next))
        runMainLooperUntil { player.playerError != null }

        engine.open(url, listOf(url, next))
        runMainLooperUntil { errors == 2 }
        engine.pause()
        runMainLooperUntil { playingUri.startsWith(backupPath) && player.playbackState == Player.STATE_READY }

        assertEquals(url, engine.url)
        assertFalse(player.playWhenReady)
    }

    private companion object {
        const val MEDIA = "/media/a.mp4"
        const val MEDIA_B = "/media/b.mp4"
        const val PROBE = "/api/media"
        const val PROBE_DELAY_MILLIS = 500L
        const val WAIT_MILLIS = 30_000L
        const val SETTLE_MILLIS = 1_000L
    }
}
