package com.prettygoodcomputing.m4.player

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSession
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.testing.Covers
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The media service on a device: MainActivity's controller opens a playlist of two local synthetic clips, then play,
 * pause, a voice "play" search through the platform session, and Stop, which shuts the service. The file that plays is
 * a minute of silence with no video track, since the emulator's hardware video decoder gives no frame without a
 * screen to draw on and the player would never leave buffering; the other is the unit tests' 5 s clip.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val clips = File(context.filesDir, "test-clips")

    @Before
    fun grantPermissions() {
        // granted first, so no prompt covers MainActivity while the service goes to the foreground
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
    }

    @After
    fun stopServiceAndDeleteClips() {
        context.stopService(Intent(context, PlaybackService::class.java))
        clips.deleteRecursively()
    }

    private fun clip(asset: String, name: String): String {
        clips.mkdirs()
        val file = File(clips, name)
        instrumentation.context.assets.open("clips/$asset").use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    private fun <T> onMain(read: () -> T): T {
        var value: T? = null
        instrumentation.runOnMainSync { value = read() }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun waitFor(what: String, state: () -> String = { "" }, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!onMain(condition)) {
            if (SystemClock.elapsedRealtime() >= end) throw AssertionError("timed out waiting for $what ${onMain(state)}")
            SystemClock.sleep(100)
        }
    }

    private fun serviceRunning(): Boolean {
        @Suppress("DEPRECATION") // still lists the caller's own services
        val running = context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
        return running.any { it.service.className == PlaybackService::class.java.name }
    }

    // the platform session's token, from the media notification Media3 posts while M4 plays
    private fun platformToken(): MediaSession.Token? =
        context.getSystemService(NotificationManager::class.java).activeNotifications.firstNotNullOfOrNull {
            @Suppress("DEPRECATION")
            it.notification.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
        }

    @Test
    @Covers(252)
    fun playPauseAVoicePlaySearchResumesAndStopShutsTheService() {
        val long = clip("silence-1min.mp4", "long.mp4")
        val short = clip("short-5s.mp4", "short.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            assertFalse("the service starts only with the player", serviceRunning())

            onMain { activity.playback.open(long, listOf(short, long)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = onMain { activity.playback.controller!! }
            waitFor("playing", { "state ${controller.playbackState}, error ${controller.playerError}" }) { controller.isPlaying }
            assertTrue(serviceRunning())
            assertEquals(long, onMain { controller.currentMediaItem!!.mediaId })
            assertEquals(Player.STATE_READY, onMain { controller.playbackState })

            waitFor("the media notification") { platformToken() != null }
            val token = onMain { platformToken()!! }

            onMain { controller.pause() }
            waitFor("paused") { !controller.playWhenReady }
            assertFalse(onMain { controller.isPlaying })

            onMain { controller.play() }
            waitFor("playing again") { controller.isPlaying }

            onMain { controller.pause() }
            waitFor("paused again") { !controller.playWhenReady }
            onMain { MediaController(context, token).transportControls.playFromSearch("", null) }
            waitFor("a voice play search to resume") { controller.isPlaying }
            assertEquals("the search didn't replace the playlist", long, onMain { controller.currentMediaItem!!.mediaId })

            onMain { controller.stop() }
            waitFor("the connection to drop") { activity.playback.controller == null }
            waitFor("the service to shut") { !serviceRunning() }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}
