package com.prettygoodcomputing.m4

import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.store.FakeDocumentsProvider
import com.prettygoodcomputing.m4.testing.Covers
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
 * A Play from outside M4 while the session shows no file, as PlaybackService passes it to MainActivity's screen link
 * (K4's onPlay local broadcast), on Robolectric with a documents provider backed by a temporary folder: with the list
 * started, the folder's saved selection plays with the folder's list; a selection no longer listed plays nothing; a
 * stopped screen takes no Play. A car's pick, as K4's onPlayFromMediaId reaches the list, plays with the page's list.
 * File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityOutsidePlayTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val disk = TemporaryFolder()

    private val tree = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, "primary:t").toString()
    private val plays = mutableListOf<Pair<String, List<String>>>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        FakeDocumentsProvider.register(disk.root)
    }

    @After
    fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun write(name: String): String {
        File(disk.root, "primary/t/$name").also {
            it.parentFile!!.mkdirs()
            it.writeBytes(ByteArray(1))
        }
        return DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), "primary:t/$name").toString()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        compose.waitForIdle()
    }

    // the folder's list loads on Dispatchers.IO; with no last played file nothing is preloaded, which would bind the
    // service; each Play the list asks for is recorded instead of opening the player
    private fun launchWithSelection(selected: String, vararg listed: String) {
        M4Application.folderSettings.setSelectedFolders(listOf(tree))
        M4Application.folderSettings.setLastSelectedFolder(tree)
        M4Application.folderSettings.setLastSelectedItems(mapOf(tree to selected))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val end = SystemClock.uptimeMillis() + LOAD_MILLIS
        var loaded = emptyList<String>()
        while (loaded.size < listed.size && SystemClock.uptimeMillis() < end) {
            idle()
            Thread.sleep(50)
            scenario.onActivity { loaded = it.list.fileList(tree) }
        }
        assertEquals(listed.toList(), loaded)
        scenario.onActivity { activity -> activity.list.onPlay = { url, files -> plays += url to files } }
    }

    private fun playFromOutside() {
        scenario.onActivity { PlaybackService.screen?.play() }
        idle()
    }

    @Test
    @Covers(265)
    fun withTheListStartedAPlayFromOutsidePlaysTheSavedSelection() {
        val a = write("a.mp4")
        val b = write("b.mp4")
        launchWithSelection(b, a, b)

        playFromOutside()

        assertEquals(listOf(b to listOf(a, b)), plays)
    }

    @Test
    @Covers(265)
    fun aSelectionNoLongerListedPlaysNothing() {
        val a = write("a.mp4")
        launchWithSelection("$tree/document/primary%3At%2Fgone.mp4", a)

        playFromOutside()

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(259)
    fun withTheListStartedACarsPickPlaysWithThePagesListListedThereOrNot() {
        val a = write("a.mp4")
        val b = write("b.mp4")
        val elsewhere = "content://t/tree/primary%3AOther/document/primary%3AOther%2Fc.mp4"
        launchWithSelection(a, a, b)

        scenario.onActivity { PlaybackService.screen?.playFromCar(b) }
        idle()
        scenario.onActivity { PlaybackService.screen?.playFromCar(elsewhere) }
        idle()

        assertEquals(listOf(b to listOf(a, b), elsewhere to listOf(a, b)), plays)
    }

    @Test
    @Covers(265)
    fun aStoppedScreenTakesNoPlay() {
        val a = write("a.mp4")
        launchWithSelection(a, a)
        assertTrue(PlaybackService.screen != null)

        scenario.moveToState(Lifecycle.State.CREATED)

        assertNull("as K4's receiver goes in onStop", PlaybackService.screen)
    }

    private companion object {
        const val LOAD_MILLIS = 10_000L
    }
}
