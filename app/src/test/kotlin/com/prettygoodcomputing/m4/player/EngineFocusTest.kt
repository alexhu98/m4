package com.prettygoodcomputing.m4.player

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaMetadata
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
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.playback.FocusRules
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.playback.SeekQueue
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * The engine's audio focus and becoming-noisy receiver on Robolectric, whose audio manager grants the focus unless told
 * otherwise and hands back the listener, so each focus change is sent straight to it. Times run on the fake clock that
 * also drives the player, so the minute in which the sound coming back resumes is the clock's, not real time.
 */
@RunWith(RobolectricTestRunner::class)
class EngineFocusTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    // K4 counts a loss time of 0 as no loss, so the clock starts after boot
    private val clock = FakeClock(10_000L, true)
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
        musicVolume = { PUSH_VOLUME },
    )
    private val player get() = engine.player

    @After
    fun releaseEngine() {
        engine.release()
    }

    private fun long(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun runMainLooperUntil(condition: () -> Boolean) = RobolectricUtil.runMainLooperUntil { condition() }

    private fun playing(): String {
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        run(player).untilState(Player.STATE_READY)
        assertTrue(player.playWhenReady)
        return a
    }

    private fun focusChange(change: Int) = audio.lastAudioFocusRequest.listener.onAudioFocusChange(change)

    private fun noisyReceivers() = shadowOf(context as android.app.Application).registeredReceivers
        .count { it.intentFilter.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) }

    @Test
    @Covers(228)
    fun aFullLossPausesGivesUpTheFocusAndKeepsTheSpeed() {
        playing()
        val request = audio.lastAudioFocusRequest.audioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, request.focusGain)
        assertTrue("pauses rather than ducks", request.willPauseWhenDucked())
        assertEquals(AudioManager.STREAM_MUSIC, request.audioAttributes.volumeControlStream)
        engine.stepSpeed()

        focusChange(AudioManager.AUDIOFOCUS_LOSS)

        assertFalse(player.playWhenReady)
        assertSame(request, audio.lastAbandonedAudioFocusRequest)
        assertEquals(0, noisyReceivers())
        assertEquals("the controller's stop keeps the speed", PlaybackRules.stepSpeed(PlaybackRules.PLAYBACK_SPEED_NORMAL), engine.playbackSpeed)
        focusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse("a full loss never resumes", player.playWhenReady)
    }

    // K4's STATE_STOPPED, for which the session shows no file and the service its idle notification (P4-D48)
    @Test
    @Covers(228)
    fun aFullLossStopsUntilItPlaysAgainAndTheSessionShowsNoFile() {
        val a = playing()
        var told = 0
        engine.focusStopListener = { told++ }
        val session = SessionPlayer(engine, files, { false }, {})
        assertEquals(LibraryText.formatFileName(a), session.mediaMetadata.title.toString())
        engine.pause()
        assertFalse("a pause isn't a stop", engine.isStopped)

        focusChange(AudioManager.AUDIOFOCUS_LOSS)

        assertTrue(engine.isStopped)
        assertEquals(1, told)
        session.refresh()
        assertEquals(MediaMetadata.EMPTY, session.mediaMetadata)
        assertTrue("the open player's Play still resumes it", session.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))

        engine.resume()
        assertTrue(player.playWhenReady)
        assertFalse(engine.isStopped)
        session.refresh()
        assertEquals(LibraryText.formatFileName(a), session.mediaMetadata.title.toString())
        session.release()
    }

    @Test
    @Covers(229)
    fun aCallPausesAndTheSoundComingBackWithinAMinuteResumes() {
        playing()

        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(player.playWhenReady)
        assertNull("a short loss keeps the focus", audio.lastAbandonedAudioFocusRequest)
        clock.advanceTime(FocusRules.MAX_RESUME_TIME - 1_000L)
        focusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(player.playWhenReady)

        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        clock.advanceTime(FocusRules.MAX_RESUME_TIME + 1_000L)
        focusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse("a minute or more after the loss, it stays paused", player.playWhenReady)

        engine.resume()
        assertTrue("a resume during a call uses the focus still held, as K4", player.playWhenReady)
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertFalse("ducking pauses", player.playWhenReady)
        focusChange(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        assertTrue(player.playWhenReady)
    }

    @Test
    @Covers(229)
    fun aPauseDuringTheCallIsKeptWhenTheSoundComesBack() {
        playing()
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        engine.resume()
        engine.pause()

        focusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(230)
    fun aRefusedFocusShowsK4sToastAndNothingPlaysUntilItIsGranted() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        run(player).untilState(Player.STATE_READY)

        assertFalse(player.playWhenReady)
        assertEquals(AudioFocus.REFUSED_TOAST, ShadowToast.getTextOfLatestToast())
        assertEquals(0, noisyReceivers())

        ShadowToast.reset()
        engine.resume()
        assertFalse("asked again and refused again (P4-D46)", player.playWhenReady)
        assertEquals(AudioFocus.REFUSED_TOAST, ShadowToast.getTextOfLatestToast())

        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        engine.resume()
        assertTrue(player.playWhenReady)
    }

    // PlayerService's controller has its own tag (P4-D49): once pushed, a refused focus says "PS.", until M4 opens a
    // playlist again
    @Test
    @Covers(230)
    fun aPushedPlaylistShowsPlayerServicesToastWhenTheFocusIsRefused() {
        val a = playing()
        engine.pause()
        focusChange(AudioManager.AUDIOFOCUS_LOSS)
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        ShadowToast.reset()

        engine.push()
        assertTrue(engine.isPushed)
        assertFalse(player.playWhenReady)
        assertEquals(AudioFocus.PUSHED_REFUSED_TOAST, ShadowToast.getTextOfLatestToast())

        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        engine.open(a, listOf(a))
        assertFalse("M4 opened it again", engine.isPushed)
        assertEquals(AudioFocus.REFUSED_TOAST, ShadowToast.getTextOfLatestToast())
    }

    // PlayerService.pushToBackground's resumePlayer: a paused playlist plays once pushed, and a Stop ends the push
    @Test
    fun aPausedPlaylistPlaysWhenPushedAndAStopEndsThePush() {
        playing()
        engine.pause()

        engine.push()
        assertTrue(player.playWhenReady)
        assertTrue(engine.isPushed)

        engine.stop()
        assertFalse(engine.isPushed)
    }

    @Test
    fun aPushStopsASeekRepeatAndTheSpeed() {
        playing()
        engine.stepSpeed()
        engine.seekForwardRepeat()
        assertTrue(engine.isSeekRepeat)

        engine.push()

        assertFalse(engine.isSeekRepeat)
        assertEquals(PlaybackRules.PLAYBACK_SPEED_NORMAL, engine.playbackSpeed)
        assertEquals(PlaybackRules.PLAYBACK_SPEED_NORMAL, player.playbackParameters.speed)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun aPushDuringACallAsksForTheFocusAfreshAndStaysPaused() {
        playing()
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        ShadowToast.reset()

        engine.push()

        assertFalse(player.playWhenReady)
        assertEquals(AudioFocus.PUSHED_REFUSED_TOAST, ShadowToast.getTextOfLatestToast())
    }

    @Test
    @Covers(230)
    fun aSeekRepeatWhileTheFocusIsRefusedStopsAtItsFirstToast() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        run(player).untilState(Player.STATE_READY)
        ShadowToast.reset()

        engine.seekForwardRepeat()
        runMainLooperUntil { !engine.isSeekRepeat }
        val stoppedAt = clock.elapsedRealtime()
        runMainLooperUntil { clock.elapsedRealtime() >= stoppedAt + SeekQueue.SEEK_REPEAT_DELAY_LONG * 4 }

        assertEquals(1, ShadowToast.shownToastCount())
        assertFalse(engine.isSeekRepeat)
        assertFalse(player.playWhenReady)
    }

    @Test
    @Covers(231)
    fun unpluggedHeadphonesPauseWhilePlaying() {
        playing()
        assertEquals(1, noisyReceivers())

        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        runMainLooperUntil { !player.playWhenReady }

        assertEquals("watched only while playing", 0, noisyReceivers())
        assertNull("a pause keeps the focus", audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    @Covers(231)
    fun aPreloadedFileThatStartsPlayingIsWatchedTooAndAPreloadTakesNoFocus() {
        val a = long("a.mp4")
        engine.prepare(a, listOf(a))
        run(player).untilState(Player.STATE_READY)
        assertNull("no focus asked for a preload", audio.lastAudioFocusRequest)
        assertEquals(0, noisyReceivers())

        engine.open(a, listOf(a))
        assertTrue(player.playWhenReady)
        assertEquals(1, noisyReceivers())
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        runMainLooperUntil { !player.playWhenReady }
    }

    @Test
    @Covers(231)
    fun unpluggedDuringACallItStaysPausedWhenTheSoundComesBack() {
        playing()
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(player.playWhenReady)
        assertEquals("still watched while the call may resume it", 1, noisyReceivers())

        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        runMainLooperUntil { noisyReceivers() == 0 }
        focusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertFalse("no resume on the speaker (P4-D51)", player.playWhenReady)
    }

    @Test
    fun aStopOrReleaseGivesUpTheFocusAndTheReceiver() {
        playing()
        val request = audio.lastAudioFocusRequest.audioFocusRequest

        engine.stop()
        assertSame(request, audio.lastAbandonedAudioFocusRequest)
        assertEquals(0, noisyReceivers())
        assertEquals("PlayerFragment's stop sets the speed back", PlaybackRules.PLAYBACK_SPEED_NORMAL, engine.playbackSpeed)

        engine.resume()
        assertTrue(player.playWhenReady)
        engine.release()
        assertEquals(0, noisyReceivers())
        assertSame(request, audio.lastAbandonedAudioFocusRequest)
    }

    private companion object {
        const val PUSH_VOLUME = 5
    }
}
