package com.prettygoodcomputing.m4.remote

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.prettygoodcomputing.m4.core.remote.StatusPoller
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.testing.Covers
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The real activity, its HttpRemoteClient talking to a MockWebServer standing in for K4. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteActivityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val server = MockWebServer()
    private val requests = LinkedBlockingQueue<RecordedRequest>()
    private var statusCode = 200
    private val app get() = RuntimeEnvironment.getApplication()
    private val settings get() = RemoteSettings(app)
    private var scenario: ActivityScenario<RemoteActivity>? = null

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.put(request)
                return when (request.url.encodedPath) {
                    RemoteProtocol.PATH_STATUS -> MockResponse.Builder().code(statusCode).body(RemoteRig.KEEP_RUNNING.toJson()).build()
                    else -> MockResponse.Builder().code(statusCode).build()
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        scenario?.close()
        server.close()
    }

    private fun launch(pairingCode: String = CODE): ActivityScenario<RemoteActivity> {
        settings.address = "127.0.0.1:${server.port}"
        settings.pairingCode = pairingCode
        return ActivityScenario.launch(RemoteActivity::class.java).also { scenario = it }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    // a request the main thread sends reaches the server on OkHttp's own thread
    private fun nextRequest(): RecordedRequest {
        repeat(200) {
            idle()
            requests.poll(50, TimeUnit.MILLISECONDS)?.let { return it }
        }
        error("no request")
    }

    private fun noRequest(): RecordedRequest? {
        repeat(10) {
            idle()
            requests.poll(50, TimeUnit.MILLISECONDS)?.let { return it }
        }
        return null
    }

    private fun nextCommands(count: Int): List<String> {
        val commands = mutableListOf<String>()
        while (commands.size < count) {
            nextRequest().takeIf { it.method == "POST" }?.let { commands += it.command() }
        }
        return commands
    }

    private fun RecordedRequest.command() = url.encodedPath.removePrefix(RemoteProtocol.PATH_COMMAND)

    private fun connected(scenario: ActivityScenario<RemoteActivity>) {
        assertEquals(RemoteProtocol.PATH_STATUS, nextRequest().url.encodedPath)
        repeat(200) {
            idle()
            var done = false
            scenario.onActivity { done = it.model.control.poller.connected }
            if (done) return
            Thread.sleep(10)
        }
        error("not connected")
    }

    @Test
    @Covers(341)
    fun remoteIsLandscapeOnlyAndReopensTheSameScreen() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, RemoteActivity::class.java), 0)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, info.screenOrientation)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
    }

    @Test
    @Covers(344)
    fun systemBarsAreHiddenUntilSwipedIn() {
        launch().onActivity { activity ->
            val controller = activity.window.insetsController!!
            assertEquals(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, controller.systemBarsBehavior)
            val insets = activity.window.decorView.rootWindowInsets
            assertFalse(insets.isVisible(android.view.WindowInsets.Type.statusBars()))
            assertFalse(insets.isVisible(android.view.WindowInsets.Type.navigationBars()))
        }
    }

    @Test
    @Covers(355)
    fun connectionDialogOpensByItselfWithNoPairingCode() {
        launch(pairingCode = "")
        compose.onNodeWithText(app.getString(R.string.connection_message)).assertExists()
    }

    @Test
    @Covers(355)
    fun noDialogOnceAPairingCodeIsSaved() {
        launch()
        compose.onNodeWithText(app.getString(R.string.connection_message)).assertDoesNotExist()
    }

    @Test
    @Covers(358)
    fun backDoesNothing() {
        launch().onActivity { activity ->
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(activity.isFinishing)
        }
    }

    @Test
    @Covers(359)
    fun volumeKeysPressK4sVolumeKeysWithoutRepeating() {
        val scenario = launch()
        connected(scenario)
        scenario.onActivity { activity ->
            assertTrue(activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
            assertTrue(activity.dispatchKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1)))
            assertTrue(activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)))
        }
        assertEquals(listOf(RemoteProtocol.COMMAND_VOLUME_UP, RemoteProtocol.COMMAND_VOLUME_DOWN), nextCommands(2).sorted().reversed())
        assertEquals(emptyList<String>(), generateSequence { noRequest() }.filter { it.method == "POST" }.map { it.command() }.toList())
    }

    @Test
    @Covers(391)
    fun leavingTheScreenStopsPollingAndSendsDisconnect() {
        val scenario = launch()
        connected(scenario)
        scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals(listOf(RemoteProtocol.COMMAND_DISCONNECT), nextCommands(1))
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
        }
        assertEquals(null, noRequest())
    }

    @Test
    @Covers(357)
    fun exitClosesTheRemoteAndTellsK4ItIsGone() {
        val scenario = launch()
        connected(scenario)
        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Exit").performClick()
        var finishing = false
        scenario.onActivity { finishing = it.isFinishing }
        assertTrue(finishing)
        // Robolectric leaves a finishing activity where it is; Android pauses and destroys it
        scenario.moveToState(Lifecycle.State.DESTROYED)
        assertEquals(listOf(RemoteProtocol.COMMAND_DISCONNECT), nextCommands(1))
    }

    @Test
    @Covers(389)
    fun wrongPairingCodeIsShownAndRetriedEveryFifteenSeconds() {
        statusCode = StatusPoller.HTTP_UNAUTHORIZED
        launch()
        val first = nextRequest()
        assertEquals(CODE, first.headers[RemoteProtocol.HEADER_CODE])
        compose.onNodeWithText("Wrong pairing code. Check K4 Settings › Remote Control.").assertExists()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(14900))
        assertEquals(null, noRequest())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertEquals(RemoteProtocol.PATH_STATUS, nextRequest().url.encodedPath)
    }

    companion object {
        const val CODE = "123456"
    }
}
