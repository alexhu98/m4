package com.prettygoodcomputing.m4

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.list.AUTO_PLAY_BAR_TAG
import com.prettygoodcomputing.m4.list.PLAY_BUTTON_TAG
import com.prettygoodcomputing.m4.store.FakeDocumentsProvider
import com.prettygoodcomputing.m4.testing.Covers
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MainActivity's auto-play bar on Robolectric (K4's MainActivity.autoPlay), with a documents provider backed by a
 * temporary folder whose list is cached before M4 opens: opened from the notification, the bar names the last played
 * file of the first folder with the play button hidden, and the file plays with its folder's list once the bar has slid
 * in, shown 500 ms and slid out, 1 s in all, the play button back 200 ms later; its Cancel, or the screen stopping,
 * dismisses it and nothing plays; opened from the launcher there is no bar. Each play the bar asks for is recorded
 * instead of opening the player. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityAutoPlayTest {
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

    private fun advance(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    // the first folder, last shown, with lastPlayed as the last played file and listed in the folder's cached list
    private fun launch(lastPlayed: String, fromNotification: Boolean, vararg listed: String) {
        M4Application.folderSettings.setSelectedFolders(listOf(tree))
        M4Application.folderSettings.setLastSelectedFolder(tree)
        M4Application.folderSettings.setLastPlayItem(lastPlayed)
        assertEquals(listed.toList(), runBlocking { M4Application.fileLists.refresh(tree) })
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        if (fromNotification) intent.setAction(Intent.ACTION_VIEW).setData(Uri.parse(lastPlayed))
        scenario = ActivityScenario.launch(intent)
        scenario.onActivity { activity ->
            activity.list.onPrepare = { _, _ -> }
            activity.list.onPlay = { url, files -> plays += url to files }
        }
    }

    private fun bar() = compose.onNodeWithTag(AUTO_PLAY_BAR_TAG)

    @Test
    @Covers(276)
    fun fromTheNotificationTheBarNamesTheLastFileAndItPlays1sLater() {
        val a = write("a.mp4")
        val b = write("b.mp4")
        launch(b, fromNotification = true, a, b)

        compose.onNodeWithText("Auto Play: b").assertIsDisplayed()
        compose.onNodeWithTag(PLAY_BUTTON_TAG).assertDoesNotExist()
        advance(900)
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)

        advance(100)

        assertEquals(listOf(b to listOf(a, b)), plays)
        bar().assertDoesNotExist()
        compose.onNodeWithTag(PLAY_BUTTON_TAG).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag(PLAY_BUTTON_TAG).assertIsDisplayed()
    }

    @Test
    @Covers(276)
    fun cancelDismissesTheBarAndNothingPlays() {
        val a = write("a.mp4")
        launch(a, fromNotification = true, a)

        compose.onNodeWithText("CANCEL").performClick()
        bar().assertDoesNotExist()
        advance(2_000)

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(276)
    fun theScreenStoppingDismissesTheBarAndNothingPlays() {
        val a = write("a.mp4")
        launch(a, fromNotification = true, a)
        bar().assertIsDisplayed()

        scenario.moveToState(Lifecycle.State.CREATED)
        advance(2_000)

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(276)
    fun fromTheLauncherThereIsNoBar() {
        val a = write("a.mp4")
        launch(a, fromNotification = false, a)

        bar().assertDoesNotExist()
        advance(2_000)

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }
}
