package com.prettygoodcomputing.m4

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.folders.FoldersActivity
import com.prettygoodcomputing.m4.list.FOLDER_PAGE_TAG
import com.prettygoodcomputing.m4.list.LIST_TITLE_TAG
import com.prettygoodcomputing.m4.list.MENU_BUTTON_TAG
import com.prettygoodcomputing.m4.settings.SettingsActivity
import com.prettygoodcomputing.m4.streaming.StreamingSetting
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import java.time.Duration
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The list's way to the Folders and Settings screens on Robolectric, over M4Application's saved data: the drawer opens
 * each, the Folders screen's folders rebuild the pages, and coming back from Settings looks up the server again and
 * redraws the list. Folder names are synthetic; the server is a stub on localhost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")
    private val folderW = FakeLocalFolders.folder("w")
    private val servers = mutableListOf<MockWebServer>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @After
    fun tearDown() {
        scenario.close()
        servers.forEach { it.close() }
    }

    private fun launch(vararg folders: String) {
        M4Application.folderSettings.setSelectedFolders(folders.toList())
        scenario = ActivityScenario.launch(MainActivity::class.java)
        idle()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        compose.waitForIdle()
    }

    private fun title() = compose.onNodeWithTag(LIST_TITLE_TAG)

    private fun nextPage() {
        compose.onNodeWithTag(FOLDER_PAGE_TAG).performTouchInput { swipeLeft() }
        idle()
    }

    // the drawer's item, and the screen it asked for
    private fun openFromDrawer(item: String): Intent {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        idle()
        compose.onNodeWithText(item).performClick()
        idle()
        lateinit var request: Intent
        scenario.onActivity { request = shadowOf(it).nextStartedActivityForResult.intent }
        return request
    }

    private fun returnFolders(request: Intent, resultCode: Int, vararg folders: String) {
        val data = Intent().putExtra(FoldersActivity.EXTRA_SELECTED_FOLDERS, arrayOf(*folders))
        scenario.onActivity { shadowOf(it).receiveResult(request, resultCode, data) }
        idle()
    }

    @Test
    @Covers(48)
    fun theFoldersComeBackAsPagesOnTheSameFolderOrElseTheFirst() {
        launch(folderT, folderU, folderW)
        nextPage()
        title().assertTextEquals("u")

        val request = openFromDrawer("Folders")
        assertEquals(FoldersActivity::class.java.name, request.component?.className)
        returnFolders(request, Activity.RESULT_OK, folderW, folderU)

        title().assertTextEquals("u")
        assertEquals(listOf(folderW, folderU), M4Application.folderSettings.selectedFolders())
        assertEquals(folderU, M4Application.folderSettings.lastSelectedFolder())

        returnFolders(openFromDrawer("Folders"), Activity.RESULT_OK, folderT, folderW)
        title().assertTextEquals("t")
        assertEquals(listOf(folderT, folderW), M4Application.folderSettings.selectedFolders())
    }

    @Test
    @Covers(48)
    fun reorderedFoldersRebuildThePagesInTheirNewOrder() {
        launch(folderT, folderU, folderW)
        nextPage()

        returnFolders(openFromDrawer("Folders"), Activity.RESULT_OK, folderT, folderW, folderU)

        title().assertTextEquals("u")
        nextPage()
        title().assertTextEquals("t")
    }

    @Test
    @Covers(48)
    fun theFirstFolderPickedShowsTheSpinnerWhileItsListLoads() {
        launch()
        val request = openFromDrawer("Folders")

        scenario.moveToState(Lifecycle.State.CREATED)
        val data = Intent().putExtra(FoldersActivity.EXTRA_SELECTED_FOLDERS, arrayOf(folderU))
        scenario.onActivity { shadowOf(it).receiveResult(request, Activity.RESULT_OK, data) }
        scenario.moveToState(Lifecycle.State.RESUMED)

        scenario.onActivity {
            assertEquals(folderU, it.list.currentFolder)
            assertTrue("the spinner on", it.list.refreshing)
        }
    }

    @Test
    @Covers(48)
    fun leavingTheFoldersScreenWithNothingChangedKeepsThePages() {
        launch(folderT, folderU)
        nextPage()

        returnFolders(openFromDrawer("Folders"), Activity.RESULT_CANCELED)

        title().assertTextEquals("u")
        assertEquals(listOf(folderT, folderU), M4Application.folderSettings.selectedFolders())
    }

    @Test
    @Covers(75)
    fun theDrawersSettingsOpensTheSettingsScreen() {
        launch(folderT)

        val request = openFromDrawer("Settings")

        assertEquals(SettingsActivity::class.java.name, request.component?.className)
    }

    @Test
    @Covers(82)
    fun comingBackFromSettingsLooksUpTheServerAgainAndRedrawsTheList() {
        val backup = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = MockResponse.Builder().body("[]").build()
            }
            start()
        }
        servers += backup
        val main = "http://127.0.0.1:1/"
        StreamingSetting(context).setValue("$main,${backup.url("/")}")
        launch(folderT)
        assertEquals(main, M4Application.streamingServer.getActive())
        var redraws = 0
        scenario.onActivity { redraws = it.list.recordChanges }

        val request = openFromDrawer("Settings")
        scenario.onActivity { shadowOf(it).receiveResult(request, Activity.RESULT_CANCELED, null) }
        idle()

        val deadline = System.currentTimeMillis() + 5_000
        while (M4Application.streamingServer.getActive() == main && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(backup.url("/").toString(), M4Application.streamingServer.getActive())
        scenario.onActivity { assertTrue("the list redrawn", it.list.recordChanges > redraws) }
    }
}
