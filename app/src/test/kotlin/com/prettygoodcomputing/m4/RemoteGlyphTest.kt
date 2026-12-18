package com.prettygoodcomputing.m4

import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.list.REMOTE_INDICATOR_TAG
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.store.FakeDocumentsProvider
import com.prettygoodcomputing.m4.testing.Covers
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * K4 Remote's glyph in the list's toolbar on Robolectric, as M4's started screen hears of a remote through
 * PlaybackService's screen link (K4's onRemoteConnectionChanged local broadcast): a real server on a free port of
 * 127.0.0.1, its connection changes passed to the screen as the service passes them, with a documents provider backed by
 * a temporary folder so the subtitle has its text. A request shows the glyph for 30 s, on the main looper's virtual
 * time; disconnect clears it at once. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class RemoteGlyphTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val disk = TemporaryFolder()

    private val tree = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, "primary:t").toString()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var server: RemoteServer

    private val listener = object : RemoteServer.Listener {
        override fun onRemoteCommand(command: RemoteCommand) {}

        override fun remoteStatus() = RemoteStatus()

        override fun onRemoteConnectionChanged() {
            PlaybackService.screen?.remoteConnectionChanged(server.connected)
        }
    }

    private val advertiser = object : RemoteServer.Advertiser {
        override fun register(port: Int) {}

        override fun unregister() {}
    }

    @Before
    fun setUp() {
        FakeDocumentsProvider.register(disk.root)
        server = RemoteServer(CODE, listener, ClockTimers(), SystemClock::elapsedRealtime, {}, advertiser, M4Application.log, 0, "127.0.0.1")
        server.startServer()
    }

    @After
    fun tearDown() {
        server.stopServer()
        if (::scenario.isInitialized) scenario.close()
    }

    private fun idleFor(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    // the folder's list loads on Dispatchers.IO; the subtitle has its text once it has the file
    private fun launchWithAFile() {
        val file = File(disk.root, "primary/t/a.mp4")
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(1))
        val url = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), "primary:t/a.mp4").toString()
        M4Application.folderSettings.setSelectedFolders(listOf(tree))
        M4Application.folderSettings.setLastSelectedFolder(tree)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val end = SystemClock.uptimeMillis() + LOAD_MILLIS
        var loaded = emptyList<String>()
        while (loaded.isEmpty() && SystemClock.uptimeMillis() < end) {
            idleFor(1_000)
            Thread.sleep(50)
            scenario.onActivity { loaded = it.list.fileList(tree) }
        }
        assertEquals(listOf(url), loaded)
    }

    private fun glyphShown() = compose.onAllNodesWithTag(REMOTE_INDICATOR_TAG).fetchSemanticsNodes().isNotEmpty()

    // the main thread runs what the server posts, with no time passing, until the reply is in
    private fun request(path: String, method: String): Int {
        val reply = CompletableFuture.supplyAsync {
            val connection = URL("http://127.0.0.1:${server.listeningPort}$path").openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.setRequestProperty(RemoteProtocol.HEADER_CODE, CODE)
                connection.readTimeout = 5_000
                if (method == "POST") {
                    connection.doOutput = true
                    connection.outputStream.close()
                }
                connection.responseCode
            } finally {
                connection.disconnect()
            }
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!reply.isDone && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        val code = reply.get(1, TimeUnit.SECONDS)
        compose.waitForIdle()
        return code
    }

    private fun status() = assertEquals(200, request(RemoteProtocol.PATH_STATUS, "GET"))

    private fun command(name: String) = assertEquals(200, request(RemoteProtocol.PATH_COMMAND + name, "POST"))

    @Test
    @Covers(314)
    fun aRequestShowsTheGlyphForThirtySeconds() {
        launchWithAFile()
        assertFalse("no remote yet", glyphShown())

        status()
        assertTrue("shown once a remote asks", glyphShown())
        idleFor(RemoteServer.CONNECTED_TIMEOUT - 1_000)
        assertTrue("still shown within 30 s", glyphShown())
        status()
        idleFor(RemoteServer.CONNECTED_TIMEOUT - 1_000)
        assertTrue("each request starts the 30 s again", glyphShown())
        idleFor(2_000)
        assertFalse("gone 30 s after the last request", glyphShown())
    }

    @Test
    @Covers(315)
    fun disconnectClearsTheGlyphAtOnce() {
        launchWithAFile()
        status()
        assertTrue(glyphShown())

        command(RemoteProtocol.COMMAND_DISCONNECT)
        assertFalse(glyphShown())
    }

    private companion object {
        const val CODE = "123456"
        const val LOAD_MILLIS = 10_000L
    }
}
