package com.prettygoodcomputing.m4.player

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/**
 * The service's start commands on Robolectric: an exit made before the service took M4's start stops it 10 s after it
 * starts, unless a screen opened since (P4-D58); a start M4 didn't send, with any action or none, goes to the
 * foreground and stops at once when nothing needs the service, and keeps the idle notification in the foreground when
 * M4 started it or its screen is started (P4-D115). An exit's stop waits for a file action still running.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackServiceStartTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val services = mutableListOf<ServiceController<PlaybackService>>()

    @Before
    fun noScreen() {
        PlaybackService.screen = null
    }

    @After
    fun destroy() {
        PlaybackService.screen = null
        services.forEach { it.destroy() }
    }

    private fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    // the intent M4's screen sends from its onCreate
    private fun m4sStart(): Intent {
        PlaybackService.start(context)
        return shadowOf(context).nextStartedService
    }

    private fun service(intent: Intent): ServiceController<PlaybackService> =
        Robolectric.buildService(PlaybackService::class.java, intent).create().also { services += it }

    private fun notifications() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    @Covers(245)
    fun anExitBeforeTheServiceTookM4sStartStopsIt10sAfterItStarts() {
        val start = m4sStart()
        PlaybackService.stopLater()
        val controller = service(start).startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        assertFalse("the idle notification in the foreground", shadow.isForegroundStopped)

        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG - 100)
        assertFalse("still running", shadow.isStoppedBySelf)
        idle(200)
        assertTrue("stopped 10 s after it started", shadow.isStoppedBySelf)
        assertTrue(shadow.isForegroundStopped)
    }

    @Test
    @Covers(245)
    fun anExitBetweenTheServicesCreateAndItsStartStillStopsIt() {
        val controller = service(m4sStart())
        PlaybackService.stopLater()
        controller.startCommand(0, 1)
        val shadow = shadowOf(controller.get())

        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG - 100)
        assertFalse(shadow.isStoppedBySelf)
        idle(200)
        assertTrue("the start didn't cancel the exit's stop", shadow.isStoppedBySelf)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    @Covers(245)
    fun anExitsStopWaitsForARunningFileAction() {
        val scheduler = TestCoroutineScheduler()
        CoroutineScope(StandardTestDispatcher(scheduler)).launch(start = CoroutineStart.UNDISPATCHED) {
            M4Application.listActions.delete(emptyList())
        }
        assertTrue(M4Application.listActions.isRunning)
        val controller = service(m4sStart()).startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        PlaybackService.stopLater()

        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG * 3)
        assertFalse("still running", shadow.isStoppedBySelf)
        assertFalse("still in the foreground", shadow.isForegroundStopped)

        scheduler.advanceUntilIdle()
        assertFalse(M4Application.listActions.isRunning)
        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG)
        assertTrue("stopped once the action ended", shadow.isStoppedBySelf)
    }

    @Test
    @Covers(245)
    fun aScreenOpenedAfterTheExitKeepsTheService() {
        val first = m4sStart()
        PlaybackService.stopLater()
        val second = m4sStart()
        val controller = service(first).startCommand(0, 1)
        controller.withIntent(second).startCommand(0, 2)

        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG * 2)
        assertFalse("the reopened screen's start cancels the stop", shadowOf(controller.get()).isStoppedBySelf)
        assertFalse(shadowOf(controller.get()).isForegroundStopped)
    }

    @Test
    @Covers(245)
    fun anExitLongBeforeTheNextOpenDoesntStopTheNextService() {
        PlaybackService.stopLater()
        val controller = service(m4sStart()).startCommand(0, 1)

        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG * 2)
        assertFalse(shadowOf(controller.get()).isStoppedBySelf)
    }

    @Test
    fun aStartM4DidntSendWithNothingNeedingTheServiceStopsItAtOnce() {
        val forged = m4sStart()
        val starts = listOf(
            "an unknown action" to Intent(context, PlaybackService::class.java).setAction("com.example.UNKNOWN"),
            "no action" to Intent(context, PlaybackService::class.java),
            "M4's start action without its token" to Intent(context, PlaybackService::class.java).setAction(forged.action),
            "M4's start action with another token" to Intent(forged).putExtra(forged.extras!!.keySet().single(), "forged"),
            "a media button with no key" to Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, PlaybackService::class.java),
            "a Play key" to Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, PlaybackService::class.java)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)),
            "Media3's notification action" to Intent("androidx.media3.session.CUSTOM_NOTIFICATION_ACTION")
                .setClass(context, PlaybackService::class.java)
                .putExtra("androidx.media3.session.EXTRAS_KEY_CUSTOM_NOTIFICATION_ACTION", "com.example.ACTION"),
        )
        starts.forEachIndexed { index, (what, intent) ->
            val controller = service(intent).startCommand(0, index + 1)
            val shadow = shadowOf(controller.get())
            assertTrue("$what: went to the foreground", shadow.lastForegroundNotificationId != 0)
            assertTrue("$what: left it", shadow.isForegroundStopped)
            assertTrue("$what: stopped", shadow.isStoppedBySelf)
            assertEquals("$what: the start's own id", index + 1, shadow.stopSelfId)
            assertTrue("$what: no notification left: ${notifications()}", notifications().isEmpty())
            controller.destroy()
            services -= controller
        }
    }

    @Test
    fun aStartM4DidntSendAfterM4sOwnKeepsTheIdleNotificationInTheForeground() {
        val controller = service(m4sStart()).startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        val idleId = shadow.lastForegroundNotificationId

        controller.withIntent(Intent(context, PlaybackService::class.java).setAction("com.example.UNKNOWN")).startCommand(0, 2)
        idle(PlaybackRules.STOP_FOREGROUND_SERVICE_DELAY_LONG * 2)
        assertFalse(shadow.isStoppedBySelf)
        assertFalse(shadow.isForegroundStopped)
        assertEquals("the idle notification", idleId, shadow.lastForegroundNotificationId)
    }

    @Test
    fun aStartM4DidntSendWhileItsScreenIsStartedPutsTheIdleNotificationInTheForeground() {
        PlaybackService.screen = object : PlaybackService.Screen {
            override fun sessionStopped() {}

            override fun play() {}
        }
        val controller = service(Intent(context, PlaybackService::class.java).setAction("com.example.UNKNOWN")).startCommand(0, 1)
        val shadow = shadowOf(controller.get())

        assertFalse(shadow.isStoppedBySelf)
        assertFalse(shadow.isForegroundStopped)
        assertEquals("the idle notification", listOf("Play", "Stop"), shadow.lastForegroundNotification.actions.orEmpty().map { it.title.toString() })
    }

    @Test
    fun aMediaButtonIsLeftToMedia3() {
        val controller = service(m4sStart()).startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        controller.withIntent(Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, PlaybackService::class.java)).startCommand(0, 2)
        assertFalse(shadow.isStoppedBySelf)
        assertFalse(shadow.isForegroundStopped)
    }
}
