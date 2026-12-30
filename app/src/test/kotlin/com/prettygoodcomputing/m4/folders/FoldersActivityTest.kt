package com.prettygoodcomputing.m4.folders

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.streaming.StreamingSetting
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import java.time.Duration
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Folders screen as its own activity on Robolectric, over M4Application's saved folders and server setting: the
 * picker's folder and its access, Discover against a stub server on localhost, the result MainActivity reads, and a
 * turn of the phone. Folder names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class FoldersActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folderT = FakeLocalFolders.folder("Movies/t")
    private val folderU = FakeLocalFolders.folder("u")
    private val servers = mutableListOf<MockWebServer>()

    @After
    fun tearDown() = servers.forEach { it.close() }

    private fun launch(vararg folders: String): ActivityScenario<FoldersActivity> {
        M4Application.folderSettings.setSelectedFolders(folders.toList())
        return ActivityScenario.launchActivityForResult(FoldersActivity::class.java).also { idle() }
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        compose.waitForIdle()
    }

    private fun ActivityScenario<FoldersActivity>.folders(): List<String> {
        var folders = emptyList<String>()
        onActivity { folders = it.model.folders.toList() }
        return folders
    }

    // "+" opens the system's folder picker, which answers with tree
    private fun ActivityScenario<FoldersActivity>.pick(tree: String) {
        compose.onNodeWithTag(ADD_FOLDER_TAG).performClick()
        onActivity { activity ->
            val request = shadowOf(activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, request.intent.action)
            shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(Uri.parse(tree)))
        }
        idle()
    }

    private fun ActivityScenario<FoldersActivity>.back() {
        onActivity { it.onBackPressedDispatcher.onBackPressed() }
        idle()
    }

    private fun server(body: String): String {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse.Builder().body(body).build()
        }
        server.start()
        servers += server
        return server.url("/").toString()
    }

    @Test
    @Covers(41)
    fun aPickedFolderIsAddedOnceAndKeepsReadAndWriteAccess() {
        launch(folderT).use { scenario ->
            scenario.pick(folderU)
            assertEquals(listOf(folderT, folderU), scenario.folders())

            scenario.pick(folderU)
            assertEquals(listOf(folderT, folderU), scenario.folders())

            val grants = context.contentResolver.persistedUriPermissions.filter { it.uri == Uri.parse(folderU) }
            assertEquals(1, grants.size)
            assertTrue(grants.single().isReadPermission && grants.single().isWritePermission)
            scenario.back()
            assertEquals(Activity.RESULT_OK, scenario.result.resultCode)
            assertArrayEquals(
                arrayOf(folderT, folderU),
                scenario.result.resultData.getStringArrayExtra(FoldersActivity.EXTRA_SELECTED_FOLDERS),
            )
        }
    }

    @Test
    @Covers(47)
    fun discoverShowsOnceTheServerAnswersWithFoldersAndAddsThem() {
        val primary = server("""[{"url":"media/xs","name":"xs"},{"url":"media/ys","name":"ys"}]""")
        StreamingSetting(context).setValue(primary)
        launch(folderT).use { scenario ->
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasTestTag(DISCOVER_BUTTON_TAG)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Discover Streaming Folders").assertIsDisplayed().performClick()
            idle()

            assertEquals(listOf(folderT, "${primary}media/xs/-/xs", "${primary}media/ys/-/ys"), scenario.folders())
        }
    }

    @Test
    @Covers(47)
    fun discoverStaysHiddenWithNoServerSetOrNoFoldersOnIt() {
        launch(folderT).use {
            compose.onNodeWithTag(DISCOVER_BUTTON_TAG).assertDoesNotExist()
        }
        StreamingSetting(context).setValue(server("[]"))
        launch(folderT).use {
            Thread.sleep(500)
            idle()
            compose.onNodeWithTag(DISCOVER_BUTTON_TAG).assertDoesNotExist()
        }
    }

    @Test
    @Covers(296)
    fun aChangeIsSavedBeforeTheScreenIsLeft() {
        launch(folderT).use { scenario ->
            scenario.pick(folderU)

            assertEquals(listOf(folderT, folderU), M4Application.folderSettings.selectedFolders())
        }
    }

    @Test
    fun leavingWithNothingChangedGivesNoFolders() {
        launch(folderT, folderU).use { scenario ->
            scenario.pick(folderU)
            scenario.back()

            assertEquals(Activity.RESULT_CANCELED, scenario.result.resultCode)
            assertNull(scenario.result.resultData?.getStringArrayExtra(FoldersActivity.EXTRA_SELECTED_FOLDERS))
        }
    }

    @Test
    fun theChangesComeBackFromTheSavedStateOnceAndroidStoppedM4() {
        val saved = SavedStateHandle()
        FoldersModel(listOf(folderT), saved) { emptyList() }.add(folderU)

        val restored = FoldersModel(listOf(folderT), saved) { emptyList() }

        assertEquals(listOf(folderT, folderU), restored.folders.toList())
        assertTrue(restored.changed)
        assertFalse(FoldersModel(listOf(folderT), SavedStateHandle()) { emptyList() }.changed)
    }

    @Test
    fun aTurnOfThePhoneKeepsTheChangesMadeBeforeIt() {
        launch(folderT).use { scenario ->
            scenario.pick(folderU)

            scenario.recreate()
            idle()
            scenario.back()

            assertEquals(Activity.RESULT_OK, scenario.result.resultCode)
            assertArrayEquals(
                arrayOf(folderT, folderU),
                scenario.result.resultData.getStringArrayExtra(FoldersActivity.EXTRA_SELECTED_FOLDERS),
            )
        }
    }
}
