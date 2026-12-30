package com.prettygoodcomputing.m4

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Looper
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.list.AUTO_PLAY_BAR_TAG
import com.prettygoodcomputing.m4.list.DRAWER_TAG
import com.prettygoodcomputing.m4.list.FOLDER_PAGE_TAG
import com.prettygoodcomputing.m4.list.PLAY_BUTTON_TAG
import com.prettygoodcomputing.m4.list.REFRESH_BUTTON_TAG
import com.prettygoodcomputing.m4.list.SORT_POPUP_TAG
import com.prettygoodcomputing.m4.store.FakeDocumentsProvider
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.player.TimeProfile
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.TimePin
import java.io.File
import java.time.Duration
import java.time.LocalTime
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
 * in, shown 500 ms from the slide in's end however late its first frame comes, and slid out, the play button back
 * 200 ms later; its Cancel, or the screen stopping, dismisses it and nothing plays; a tap on its message reaches no row
 * under it; opened from the launcher there is no bar at the pin's 20:00, but by day (row 275) the bar shows for
 * Snackbar.LENGTH_SHORT and the file plays, unless Enable auto play is off. Any action on the list cancels it the same way (row 277): a
 * row's tap, which plays that row alone, Refresh, the sort popup opening, the drawer once open and a swipe of the
 * pages. Opened again over an hour after it closed, M4 rescans the folder (row 21) and auto plays all the same. Each
 * play the bar or a row asks for is recorded instead of opening the player. File names are synthetic.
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
        open(lastPlayed, fromNotification)
    }

    private fun open(lastPlayed: String, fromNotification: Boolean) {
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
    @Covers(21)
    fun openedAgainOverAnHourAfterItClosedM4RescansTheFolderAndStillAutoPlays() {
        val a = write("a.mp4")
        launch(a, fromNotification = true, a)
        scenario.close()
        val b = write("b.mp4")
        advance(ListRules.AUTO_REFRESH_TIME + 1)
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).setComponentNameAndServiceForBindService(ComponentName(context, PlaybackService::class.java), Binder())

        open(a, fromNotification = true)

        val deadline = System.currentTimeMillis() + 5_000
        while (M4Application.fileLists.cached(tree) != listOf(a, b) && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(listOf(a, b), M4Application.fileLists.cached(tree))
        compose.onNodeWithText("Auto Play: a").assertIsDisplayed()
        advance(600)
        bar().assertDoesNotExist()
        assertEquals(listOf(a), plays.map { it.first })
    }

    @Test
    @Covers(276)
    fun fromTheNotificationTheBarNamesTheLastFileAndItPlaysOnceShown500MsAndSlidOut() {
        val a = write("a.mp4")
        val b = write("b.mp4")
        launch(b, fromNotification = true, a, b)

        compose.onNodeWithText("Auto Play: b").assertIsDisplayed()
        compose.onNodeWithTag(PLAY_BUTTON_TAG).assertDoesNotExist()
        advance(400)
        bar().assertIsDisplayed()
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)

        advance(200)
        bar().assertDoesNotExist()

        assertEquals(listOf(b to listOf(a, b)), plays)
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

    @Test
    @Covers(275)
    fun byDayFromTheLauncherTheBarNamesTheLastFileAndItPlaysOnceShown1500MsAndSlidOut() {
        M4Application.timeProfile = TimePin.profile(M4Application.preferences, time = LocalTime.NOON)
        val a = write("a.mp4")
        val b = write("b.mp4")
        launch(b, fromNotification = false, a, b)

        compose.onNodeWithText("Auto Play: b").assertIsDisplayed()
        advance(1_400)
        bar().assertIsDisplayed()
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)

        advance(200)
        bar().assertDoesNotExist()

        assertEquals(listOf(b to listOf(a, b)), plays)
    }

    @Test
    @Covers(275)
    fun byDayWithAutoPlayDisabledTheLauncherShowsNoBar() {
        M4Application.preferences.edit { putBoolean(TimeProfile.AUTO_PLAY_ENABLED, false) }
        M4Application.timeProfile = TimePin.profile(M4Application.preferences, time = LocalTime.NOON)
        val a = write("a.mp4")
        launch(a, fromNotification = false, a)

        bar().assertDoesNotExist()
        advance(2_000)

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(276)
    fun theBarsTimeStartsOnceItHasSlidIn() {
        val a = write("a.mp4")
        compose.mainClock.autoAdvance = false
        launch(a, fromNotification = true, a)

        advance(2_000)
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)

        compose.mainClock.autoAdvance = true
        bar().assertIsDisplayed()
        advance(400)
        bar().assertIsDisplayed()
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
        advance(200)
        bar().assertDoesNotExist()

        assertEquals(listOf(a to listOf(a)), plays)
    }

    @Test
    @Covers(276)
    fun aTapOnTheBarsMessagePlaysNoRowUnderIt() {
        val files = (1..12).map { write("f%02d.mp4".format(it)) }
        launch(files.last(), fromNotification = true, *files.toTypedArray())

        compose.onNodeWithText("Auto Play: f12").performClick()

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
        bar().assertIsDisplayed()
    }

    // the bar up over the first folder's a and b, b the last played file
    private fun launchWithTheBar(): List<String> {
        val files = listOf(write("a.mp4"), write("b.mp4"))
        launch(files.last(), fromNotification = true, *files.toTypedArray())
        bar().assertIsDisplayed()
        return files
    }

    // after the list's action, the bar's time and slides go by: nothing plays but what the action itself played
    private fun assertTheBarIsCancelled(played: List<Pair<String, List<String>>> = emptyList()) {
        compose.waitForIdle()
        advance(2_000)

        bar().assertDoesNotExist()
        assertEquals(played, plays.toList())
    }

    @Test
    @Covers(277)
    fun aRowsTapCancelsTheBarAndPlaysThatRowAlone() {
        val (a, b) = launchWithTheBar()
        compose.onNodeWithTag(a).performClick()
        assertTheBarIsCancelled(played = listOf(a to listOf(a, b)))
    }

    @Test
    @Covers(277)
    fun refreshCancelsTheBar() {
        launchWithTheBar()
        compose.onNodeWithTag(REFRESH_BUTTON_TAG).performClick()
        assertTheBarIsCancelled()
    }

    @Test
    @Covers(277)
    fun theSortPopupOpeningCancelsTheBar() {
        launchWithTheBar()
        compose.onNodeWithContentDescription("Sort").performClick()
        compose.onNodeWithTag(SORT_POPUP_TAG).assertIsDisplayed()
        assertTheBarIsCancelled()
    }

    @Test
    @Covers(277)
    fun theDrawerOnceOpenCancelsTheBar() {
        launchWithTheBar()
        compose.onNodeWithContentDescription("Open navigation drawer").performClick()
        compose.onNodeWithTag(DRAWER_TAG).assertIsDisplayed()
        assertTheBarIsCancelled()
    }

    @Test
    @Covers(277)
    fun aSwipeOfThePagesCancelsTheBar() {
        launchWithTheBar()
        compose.onNodeWithTag(FOLDER_PAGE_TAG).performTouchInput { swipeLeft() }
        assertTheBarIsCancelled()
    }
}
