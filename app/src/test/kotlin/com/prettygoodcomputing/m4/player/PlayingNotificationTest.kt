package com.prettygoodcomputing.m4.player

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.os.bundleOf
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * K4's playing notification built by the provider over a real session and engine (Media3's fake renderers and clock,
 * as in SessionPlayerTest), and the buttons the session gives Android 13 and later through the media notification
 * controller. Robolectric's platform MediaController doesn't read the platform session, so the emulator test
 * (PlaybackServiceTest) checks what Android 13 and later draw from it.
 */
@RunWith(RobolectricTestRunner::class)
class PlayingNotificationTest {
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
    private var stops = 0
    private val callback =
        PlaybackSessionCallback(engine, BluetoothPlayGuard { 10_000_000L }, log, PlayingNotification.platformButtons(context))
    private val session = MediaSession.Builder(context, SessionPlayer(engine, files, { false }, { stops++ }))
        .setId("PlayingNotificationTest")
        .setCallback(callback)
        .build()
    private val provider = PlayingNotification(context) { engine.playingDuration }
    private val controllers = mutableListOf<ListenableFuture<MediaController>>()

    // each player command's intent names the command, so a test can read which one a button sends
    private val actionFactory = object : MediaNotification.ActionFactory {
        override fun createMediaAction(mediaSession: MediaSession, icon: IconCompat, title: CharSequence, command: Int) =
            NotificationCompat.Action(icon, title, createMediaActionPendingIntent(mediaSession, command))

        override fun createCustomAction(mediaSession: MediaSession, icon: IconCompat, title: CharSequence, customAction: String, extras: Bundle) =
            throw AssertionError("K4's notification has no custom action: $customAction")

        override fun createCustomActionFromCustomCommandButton(mediaSession: MediaSession, customCommandButton: CommandButton) =
            throw AssertionError("K4's notification has no custom action: ${customCommandButton.displayName}")

        override fun createMediaActionPendingIntent(mediaSession: MediaSession, command: Int): PendingIntent =
            PendingIntent.getBroadcast(context, command, Intent("$COMMAND$command"), PendingIntent.FLAG_IMMUTABLE)
    }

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

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        run(engine.player).untilPendingCommandsAreFullyHandled()
    }

    private fun play(url: String, files: List<String>) {
        engine.open(url, files)
        run(engine.player).untilState(Player.STATE_READY)
        settle()
    }

    private fun notification(): Notification =
        provider.createNotification(session, ImmutableList.of(), actionFactory) {}.notification

    private fun command(intent: PendingIntent): Int = shadowOf(intent).savedIntent.action!!.removePrefix(COMMAND).toInt()

    private fun connectAsTheNotification(): MediaController {
        val future = MediaController.Builder(context, session.token)
            .setConnectionHints(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
            .buildAsync()
        controllers += future
        repeat(100) { if (!future.isDone) shadowOf(Looper.getMainLooper()).idle() }
        assertTrue("the controller connects", future.isDone)
        return future.get()
    }

    @Test
    @Covers(246, 248, 249)
    fun aLongFileShowsK4sFourButtonsItsNameAndWhilePlayingTheElapsedClock() {
        val long = clip("long-16min.mp4", "long.mp4")
        play(long, listOf(long))
        engine.player.seekTo(65_000L)
        run(engine.player).untilState(Player.STATE_READY)
        settle()

        val playing = notification()

        assertEquals(
            listOf("Next", "Seek backward", "Seek forward", "Stop"),
            playing.actions.map { it.title.toString() },
        )
        assertEquals(
            listOf(R.drawable.ic_media_next, R.drawable.ic_media_seek_backward, R.drawable.ic_media_seek_forward, R.drawable.ic_media_stop),
            playing.actions.map { it.getIcon().resId },
        )
        assertEquals(
            listOf(Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_STOP),
            playing.actions.map { command(it.actionIntent) },
        )
        assertArrayEquals("Seek back and Stop in the compact view", intArrayOf(1, 3), playing.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS))
        assertEquals(LibraryText.formatFileName(long), playing.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull("only the name, as K4", playing.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(R.drawable.ic_notification_icon, playing.smallIcon.resId)
        assertEquals(0xFF111111.toInt(), playing.color)
        assertTrue("local only", playing.flags and Notification.FLAG_LOCAL_ONLY != 0)
        assertEquals(Notification.VISIBILITY_PUBLIC, playing.visibility)
        assertEquals("a swipe sends Stop", Player.COMMAND_STOP, command(playing.deleteIntent))
        assertTrue("the elapsed clock runs", playing.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        val elapsedSince = System.currentTimeMillis() - engine.player.contentPosition
        assertTrue("the clock counts from the position", abs(playing.`when` - elapsedSince) < 2_000L)

        engine.pause()
        settle()
        val paused = notification()
        assertFalse("no clock while paused", paused.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertFalse(paused.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertEquals(4, paused.actions.size)

        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(paused.channelId)
        assertEquals(PlayingNotification.CHANNEL_ID, channel.id)
        assertEquals("Playing", channel.name.toString())
        assertEquals("low importance, so silent", NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    @Test
    @Covers(246)
    fun aFileOf15MinutesOrLessShowsThe10Icons() {
        val short = clip("short-5s.mp4", "short.mp4")
        play(short, listOf(short))

        assertEquals(
            listOf(R.drawable.ic_media_next, R.drawable.ic_media_seek_backward_10, R.drawable.ic_media_seek_forward_10, R.drawable.ic_media_stop),
            notification().actions.map { it.getIcon().resId },
        )
    }

    @Test
    @Covers(248)
    fun aTapOpensM4AfreshAtThePlayingFile() {
        val url = "file:///storage/emulated/0/Movies/a.mp4"

        val tap = shadowOf(PlayingNotification.tapIntent(context, url))

        assertTrue(tap.isActivity)
        assertEquals(MainActivity::class.java.name, tap.savedIntent.component!!.className)
        assertEquals(Intent.ACTION_VIEW, tap.savedIntent.action)
        assertEquals(Uri.parse(url), tap.savedIntent.data)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, tap.savedIntent.flags)
    }

    @Test
    @Covers(247)
    fun withNothingPlayingTheNotificationHasOnlyPlayAndStopAndNoTitle() {
        val idle = PlayingNotification.idle(context, session, "")

        assertEquals(listOf("Play", "Stop"), idle.actions.map { it.title.toString() })
        assertEquals(listOf(R.drawable.ic_media_play, R.drawable.ic_media_stop), idle.actions.map { it.getIcon().resId })
        val keys = idle.actions.map { shadowOf(it.actionIntent) }.onEach {
            assertTrue("sent to the service", it.isService)
            assertEquals(PlaybackService::class.java.name, it.savedIntent.component!!.className)
            assertEquals(Intent.ACTION_MEDIA_BUTTON, it.savedIntent.action)
        }.map {
            @Suppress("DEPRECATION")
            it.savedIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)!!.keyCode
        }
        assertEquals(listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP), keys)
        assertArrayEquals("both in the compact view", intArrayOf(0, 1), idle.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS))
        assertTrue("no title", idle.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrEmpty())
        assertNull(idle.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertFalse(idle.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertFalse(idle.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(R.drawable.ic_notification_icon, idle.smallIcon.resId)
        assertEquals(0xFF111111.toInt(), idle.color)
        assertTrue("local only", idle.flags and Notification.FLAG_LOCAL_ONLY != 0)
        @Suppress("DEPRECATION")
        assertEquals(session.platformToken, idle.extras.getParcelable<android.media.session.MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION))
        assertEquals(PlayingNotification.CHANNEL_ID, idle.channelId)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(idle.channelId)
        assertEquals("Playing", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals(MainActivity::class.java.name, shadowOf(idle.contentIntent).savedIntent.component!!.className)
    }

    @Test
    fun eachSessionPostsUnderItsOwnNotificationIdEvenFromTheNextService() {
        val first = provider.createNotification(session, ImmutableList.of(), actionFactory) {}.notificationId
        assertEquals(first, provider.createNotification(session, ImmutableList.of(), actionFactory) {}.notificationId)
        session.release()

        val next = MediaSession.Builder(context, session.player).setId("PlayingNotificationTest next").build()
        val nextService = PlayingNotification(context) { engine.playingDuration }
        try {
            assertNotEquals(first, nextService.createNotification(next, ImmutableList.of(), actionFactory) {}.notificationId)
        } finally {
            next.release()
        }
    }

    private fun anotherApp(trusted: Boolean): ControllerInfo = ControllerInfo.createTestOnlyControllerInfo(
        "com.example.car",
        1,
        Process.myUid() + 1,
        MediaLibraryInfo.VERSION_INT,
        0,
        trusted,
        Bundle.EMPTY,
        false,
    )

    @Test
    @Covers(246)
    fun anotherAppGetsNextFileAndStopOnlyWithMediaControlRights() {
        val untrusted = callback.onConnect(session, anotherApp(trusted = false))
        assertFalse(untrusted.availableSessionCommands.contains(PlaybackCommands.NEXT_FILE))
        assertFalse(untrusted.availableSessionCommands.contains(PlaybackCommands.STOP))
        assertFalse(untrusted.availablePlayerCommands.contains(Player.COMMAND_PLAY_PAUSE))

        val trusted = callback.onConnect(session, anotherApp(trusted = true))
        assertTrue(trusted.availableSessionCommands.contains(PlaybackCommands.NEXT_FILE))
        assertTrue(trusted.availableSessionCommands.contains(PlaybackCommands.STOP))
        assertFalse("only M4 opens a playlist", trusted.availableSessionCommands.contains(PlaybackCommands.OPEN))
        assertTrue(trusted.availablePlayerCommands.contains(Player.COMMAND_PLAY_PAUSE))
    }

    @Test
    @Covers(246)
    fun android13AndLaterGetNextFileAndStopButtonsAndASeekBarThatCantBeDragged() {
        val long = clip("long-16min.mp4", "long.mp4")
        val short = clip("short-5s.mp4", "short.mp4")
        play(long, listOf(long, short))
        engine.pause()
        settle()

        val notification = connectAsTheNotification()
        settle()

        assertFalse(notification.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertTrue(notification.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(notification.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertEquals(
            listOf(PlaybackCommands.NEXT_FILE to R.drawable.ic_media_next, PlaybackCommands.STOP to R.drawable.ic_media_stop),
            notification.mediaButtonPreferences.map { it.sessionCommand to it.iconResId },
        )
        assertEquals(listOf("Next", "Stop"), notification.mediaButtonPreferences.map { it.displayName.toString() })

        notification.sendCustomCommand(PlaybackCommands.NEXT_FILE, Bundle.EMPTY)
        settle()
        assertEquals("Next plays the next file", short, engine.url)

        notification.sendCustomCommand(PlaybackCommands.STOP, Bundle.EMPTY)
        settle()
        assertEquals("Stop shuts the service", 1, stops)
        assertFalse(engine.player.playWhenReady)
    }

    private companion object {
        const val COMMAND = "command "
    }
}
