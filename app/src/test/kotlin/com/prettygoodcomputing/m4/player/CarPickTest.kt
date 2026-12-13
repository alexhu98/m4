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
import com.prettygoodcomputing.m4.core.playback.NextPlayIgnore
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
 * An item picked by its media id from outside M4, as a car picks from the browse tree (PlayerService.onPlayFromMediaId),
 * on a real session over the engine with Media3's fake renderers and clock, as in NoFilePlayTest: the id goes to
 * onPlayFromMediaId, with or without a file showing, and the session's player never takes the item; M4's own controller
 * and a voice "play" are not picks. After a pick M4's screen took, the next Play or Pause from outside M4 within 2 s is
 * dropped, as K4's mIgnoreNextOnPlay, and M4's own Play is never dropped.
 */
@RunWith(RobolectricTestRunner::class)
class CarPickTest {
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
    private val ignore = NextPlayIgnore { now }
    private val picks = mutableListOf<String>()
    private var screenPlays = 0
    private val callback = PlaybackSessionCallback(
        engine,
        BluetoothPlayGuard { now },
        log,
        PlayingNotification.platformButtons(context),
        onPlayWithNoFile = { screenPlays++ },
        onPlayFromMediaId = { mediaId ->
            picks += mediaId
            ignore.picked()
        },
        ignoresPlay = ignore::ignoresPlay,
    )
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, {}))
        .setId("CarPickTest")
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

    // a controller from outside M4 in this process: the notification's, which isM4 leaves out
    private fun connectFromOutside(): MediaController =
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

    // as a platform controller's playFromMediaId, which the legacy session handles to its end before the next command;
    // a Media3 controller's next command is checked as it arrives, before the item it set is handled
    private fun pick(controller: MediaController, mediaId: String) {
        controller.setMediaItem(MediaItem.Builder().setMediaId(mediaId).build())
        settle()
    }

    @Suppress("DEPRECATION")
    private fun requestFrom(controller: ControllerInfo): Int =
        callback.onPlayerCommandRequest(session, controller, Player.COMMAND_PLAY_PAUSE)

    @Test
    @Covers(259)
    fun withNoFileShowingAPickGoesToM4AndThePlayRightAfterItIsDropped() {
        val car = connectFromOutside()

        pick(car, "content://t/tree/primary%3AFirst/document/primary%3AFirst%2Fa.mp4")
        car.play()
        settle()

        assertEquals(listOf("content://t/tree/primary%3AFirst/document/primary%3AFirst%2Fa.mp4"), picks)
        assertEquals("the car's Play after its pick doesn't play the list's selection", 0, screenPlays)
        assertTrue("the session's player took nothing", engine.player.currentTimeline.isEmpty)
        assertFalse(engine.player.playWhenReady)
    }

    @Test
    @Covers(259)
    fun withAFileShowingAPickGoesToM4AndTheCarsPauseRightAfterItIsDropped() {
        val a = clip("a.mp4")
        engine.open(a, listOf(a))
        run(engine.player).untilState(Player.STATE_READY)
        settle()
        val car = connectFromOutside()

        pick(car, "b")
        car.pause()
        settle()

        assertEquals(listOf("b"), picks)
        assertTrue("still playing: the Pause within 2 s of the pick is dropped", engine.player.playWhenReady)
        assertEquals("the session's player kept its playlist", a, engine.url)
        assertEquals(1, engine.player.mediaItemCount)

        car.pause()
        settle()
        assertFalse("only the first one is dropped", engine.player.playWhenReady)
    }

    @Test
    @Covers(259)
    fun aPlayFromOutside2sAfterThePickGoesOnAndM4sOwnPlayIsNeverDropped() {
        val a = clip("a.mp4")
        engine.open(a, listOf(a))
        run(engine.player).untilState(Player.STATE_READY)
        engine.pause()
        settle()

        connect()
        val m4 = session.connectedControllers.first { isM4(session, it) }

        ignore.picked()
        assertEquals("M4's own", SessionResult.RESULT_SUCCESS, requestFrom(m4))
        assertEquals("another app's within 2 s", SessionError.ERROR_INVALID_STATE, requestFrom(anotherApp()))

        ignore.picked()
        now += NextPlayIgnore.TIME_IGNORE_NEXT_ON_PLAY
        val car = connectFromOutside()
        car.play()
        settle()
        assertTrue("2 s after the pick", engine.player.playWhenReady)
    }

    @Test
    fun m4sOwnItemsAndAVoicePlayAreNotPicks() {
        val m4 = connect()
        m4.setMediaItem(MediaItem.Builder().setMediaId("a").build())
        settle()
        val car = connectFromOutside()
        car.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("").build()).build())
        settle()

        assertEquals(emptyList<String>(), picks)
        assertEquals("the voice play", 1, screenPlays)
    }
}
