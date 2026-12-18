package com.prettygoodcomputing.m4

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.list.AUTO_PLAY_BAR_TAG
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.player.inPx
import com.prettygoodcomputing.m4.player.muteMusic
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.store.FakeDocumentsProvider
import com.prettygoodcomputing.m4.testing.Covers
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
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
 * MainActivity.onRemoteCommand with the list showing, on Robolectric at xhdpi, each command sent to the started screen
 * as PlaybackService sends it, its swipes in px: play and the taps remove the blank screen and play the selected file,
 * or the first, with the page's list; next and previous move the selection a row per 150 dp, further when fast,
 * stopping at the ends, and select opposite picks the mirrored or nearest unfinished row, each cancelling auto play
 * and removing the blank screen, and none in selection mode; stop closes M4 keeping deleted records; Blank in quiet
 * mode blanks the list unmuted; the volume keys act as the phone's; every other command is dropped (K4's list filter).
 * The folder is a documents provider backed by a temporary folder whose list is cached before M4 opens; each play is
 * recorded instead of opening the player. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class ListRemoteCommandsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val disk = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val volumeBefore = volume()
    private val saved = context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)
    private val tree = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, "primary:t").toString()
    private val plays = mutableListOf<Pair<String, List<String>>>()
    private val mutes = mutableListOf<Boolean>()
    private var quiet = false
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        FakeDocumentsProvider.register(disk.root)
        setVolume(VOLUME)
    }

    @After
    fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
        setVolume(volumeBefore)
    }

    private fun volume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun setVolume(volume: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)

    private fun write(name: String): String {
        File(disk.root, "primary/t/$name").also {
            it.parentFile!!.mkdirs()
            it.writeBytes(ByteArray(1))
        }
        return DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), "primary:t/$name").toString()
    }

    private fun writeAll(vararg names: String): List<String> = names.map(::write)

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MILLIS))
        compose.waitForIdle()
    }

    // the folder last shown with selected as its selection and listed as its cached list; from the notification with
    // lastPlayed, auto play's bar names it, and plays it once the main looper runs on past its 500 ms
    private fun launch(listed: List<String>, selected: String = "", lastPlayed: String = "") {
        File(disk.root, "primary/t").mkdirs()
        M4Application.folderSettings.setSelectedFolders(listOf(tree))
        M4Application.folderSettings.setLastSelectedFolder(tree)
        M4Application.folderSettings.setLastSelectedItems(mapOf(tree to selected))
        M4Application.folderSettings.setLastPlayItem(lastPlayed)
        assertEquals(listed, runBlocking { M4Application.fileLists.refresh(tree) })
        val intent = Intent(context, MainActivity::class.java)
        if (lastPlayed.isNotEmpty()) intent.setAction(Intent.ACTION_VIEW).setData(Uri.parse(lastPlayed))
        scenario = ActivityScenario.launch(intent)
        scenario.onActivity { activity ->
            activity.quietMode = { quiet }
            activity.mute = { showUi ->
                mutes += showUi
                muteMusic(activity, showUi)
            }
            activity.list.onPrepare = { _, _ -> }
            activity.list.onPlay = { url, files -> plays += url to files }
        }
        compose.waitForIdle()
        assertEquals(listed, onActivity { it.list.fileList(tree) })
    }

    private fun <T> onActivity(read: (MainActivity) -> T): T {
        var value: T? = null
        scenario.onActivity { value = read(it) }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    // as PlaybackService passes a command to the started screen, its swipes in px of the screen's density
    private fun remote(command: RemoteCommand) {
        scenario.onActivity { activity ->
            val screen = checkNotNull(PlaybackService.screen) { "no started screen" }
            screen.remoteCommand(command.inPx(activity.resources.displayMetrics.density))
        }
        idle()
    }

    private fun remote(name: String) = remote(RemoteCommand.Plain(name))

    // a swipe of dp at dpPerSecond, as the remote sends it
    private fun next(dp: Float, dpPerSecond: Float = 0f) = remote(RemoteCommand.Next(distance = dp, velocity = dpPerSecond))

    private fun previous(dp: Float, dpPerSecond: Float = 0f) =
        remote(RemoteCommand.Previous(distance = dp, velocity = dpPerSecond))

    private fun showBlankScreen() {
        scenario.onActivity { it.showBlankScreen(immediate = true) }
        idle()
        assertTrue(blankScreenShown())
        mutes.clear()
        setVolume(VOLUME)
    }

    private fun blankScreenShown(): Boolean = onActivity { it.blankScreen.isShown }

    private fun selected(): String = onActivity { it.list.selectedItem() }

    private fun highlighted(): String = onActivity { it.list.highlight(tree) }

    private fun finishing(): Boolean = onActivity { it.isFinishing }

    @Test
    @Covers(320, 321, 322, 325)
    fun playAndTheTapsRemoveTheBlankScreenAndPlayTheSelectedFileWithThePagesList() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4")
        launch(files, selected = files[1])

        for ((name, quietMode) in PLAY_COMMANDS) {
            quiet = quietMode
            showBlankScreen()
            plays.clear()

            remote(name)

            assertEquals(name, listOf(files[1] to files), plays)
            assertFalse("$name removes the blank screen", blankScreenShown())
            assertEquals("$name doesn't mute", emptyList<Boolean>(), mutes)
        }
    }

    @Test
    @Covers(320, 321, 322, 325)
    fun withTheSelectionNotListedPlayAndTheTapsPlayTheFirstFile() {
        val files = writeAll("a.mp4", "b.mp4")
        launch(files, selected = "$tree/document/primary%3At%2Fgone.mp4")

        for ((name, quietMode) in PLAY_COMMANDS) {
            quiet = quietMode
            plays.clear()
            remote(name)
            assertEquals(name, listOf(files[0] to files), plays)
        }
    }

    @Test
    @Covers(320, 325)
    fun withAnEmptyListAPlayOrTapRemovesTheBlankScreenAndPlaysNothing() {
        launch(emptyList())
        showBlankScreen()

        remote(RemoteProtocol.COMMAND_TAP)

        assertFalse(blankScreenShown())
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(328, 331)
    fun nextAndPreviousMoveTheSelectionARowPer150DpFurtherWhenFastStoppingAtTheEndsAndRemoveTheBlankScreen() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4", "d.mp4", "e.mp4", "f.mp4", "g.mp4", "h.mp4")
        launch(files, selected = files[0])

        showBlankScreen()
        next(150f)
        assertEquals(files[1], selected())
        assertEquals("the page shows it selected", files[1], highlighted())
        assertEquals("saved", files[1], M4Application.folderSettings.lastSelectedItems()[tree])
        assertFalse("the blank screen removed", blankScreenShown())

        next(300f)
        assertEquals("2 rows, the px read as dp", files[3], selected())

        previous(50f)
        assertEquals("at least a row", files[2], selected())

        next(300f, 3_000f)
        assertEquals("a fast swipe goes further, stopping at the end", files[7], selected())

        next(150f)
        assertEquals(files[7], selected())

        previous(600f)
        assertEquals(files[3], selected())
        previous(300f, 3_000f)
        assertEquals("stopping at the start", files[0], selected())

        assertEquals("nothing played", emptyList<Pair<String, List<String>>>(), plays)
        assertFalse(finishing())
    }

    @Test
    @Covers(328)
    fun withTheSelectionNotListedNextOrPreviousSelectsTheFirstFile() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4")
        launch(files, selected = "$tree/document/primary%3At%2Fgone.mp4")

        previous(300f)

        assertEquals(files[0], selected())
    }

    @Test
    @Covers(330, 331)
    fun selectOppositePicksTheMirroredRowOrTheNearestUnfinishedOneAndRemovesTheBlankScreen() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4", "d.mp4", "e.mp4")
        launch(files, selected = files[0])

        showBlankScreen()
        remote(RemoteProtocol.COMMAND_SELECT_OPPOSITE)
        assertEquals(files[4], selected())
        assertEquals(files[4], highlighted())
        assertFalse(blankScreenShown())

        remote(RemoteProtocol.COMMAND_SELECT_OPPOSITE)
        assertEquals(files[0], selected())

        M4Application.fileItems.updateAll(listOf(files[4], files[3])) { items -> items.map { it.copy(finished = true) } }
        remote(RemoteProtocol.COMMAND_SELECT_OPPOSITE)
        assertEquals("the nearest unfinished row", files[2], selected())
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(331)
    fun aRemoteSelectionCancelsAutoPlay() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4")
        launch(files, lastPlayed = files[1])
        compose.onNodeWithTag(AUTO_PLAY_BAR_TAG).assertIsDisplayed()

        next(150f)

        compose.onNodeWithTag(AUTO_PLAY_BAR_TAG).assertDoesNotExist()
        assertEquals(files[2], selected())
        idle()
        idle()
        assertEquals("auto play plays nothing", emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    @Covers(328, 330)
    fun inSelectionModeTheMovesDoNothing() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4")
        launch(files, selected = files[0])
        scenario.onActivity { it.list.longPress(tree, files[1]) }
        idle()
        assertTrue(onActivity { it.list.selecting })
        showBlankScreen()

        next(150f)
        previous(150f)
        remote(RemoteProtocol.COMMAND_SELECT_OPPOSITE)

        assertEquals(files[1], selected())
        assertTrue("the blank screen stays", blankScreenShown())
        assertTrue("selection mode stays", onActivity { it.list.selecting })
    }

    @Test
    @Covers(328, 330)
    fun withAnEmptyListTheMovesDoNothing() {
        launch(emptyList())
        showBlankScreen()
        next(150f)
        remote(RemoteProtocol.COMMAND_SELECT_OPPOSITE)
        assertTrue("the blank screen stays", blankScreenShown())
        assertEquals("", selected())
    }

    @Test
    @Covers(334)
    fun stopClosesM4KeepingDeletedRecords() {
        launch(writeAll("a.mp4"))
        M4Application.fileItems.update(FileItem(GONE, deleted = true))
        M4Application.fileItems.save()

        remote(RemoteProtocol.COMMAND_STOP)

        assertTrue("M4 closes", finishing())
        assertTrue("as K4's exitApp()", saved.contains(GONE))
        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
    }

    @Test
    fun onceStopHasM4FinishingTheListTakesNoMoreCommands() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4")
        launch(files, selected = files[1])
        remote(RemoteProtocol.COMMAND_STOP)
        assertTrue(finishing())
        quiet = true

        remote(RemoteProtocol.COMMAND_TAP)
        remote(RemoteProtocol.COMMAND_VOLUME_UP)
        next(150f)
        remote(RemoteProtocol.COMMAND_BLANK)

        assertEquals("nothing played", emptyList<Pair<String, List<String>>>(), plays)
        assertEquals(files[1], selected())
        assertFalse(blankScreenShown())
    }

    @Test
    @Covers(335)
    fun inQuietModeBlankFadesTheBlankScreenInOverTheListUnmuted() {
        launch(writeAll("a.mp4"))
        quiet = true
        compose.mainClock.autoAdvance = false

        scenario.onActivity { PlaybackService.screen!!.remoteCommand(RemoteCommand.Plain(RemoteProtocol.COMMAND_BLANK)) }
        assertTrue(blankScreenShown())
        assertTrue("fading in", onActivity { it.blankScreen.alpha } < 1f)
        compose.mainClock.autoAdvance = true
        idle()

        assertEquals(1f, onActivity { it.blankScreen.alpha })
        assertEquals("not muted", emptyList<Boolean>(), mutes)
        assertEquals(VOLUME, volume())
        assertFalse("M4 stays open", finishing())

        remote(RemoteProtocol.COMMAND_BLANK)
        assertTrue("a second Blank leaves it", blankScreenShown())
        assertEquals(emptyList<Boolean>(), mutes)
    }

    @Test
    @Covers(335)
    fun outsideQuietModeBlankDoesNothing() {
        launch(writeAll("a.mp4"))

        remote(RemoteProtocol.COMMAND_BLANK)

        assertFalse(blankScreenShown())
        assertEquals(emptyList<Boolean>(), mutes)
        assertFalse(finishing())
    }

    @Test
    @Covers(336)
    fun volumeUpRemovesTheBlankScreenFirstAndOtherwisePlaysTheSelectedFile() {
        val files = writeAll("a.mp4", "b.mp4")
        launch(files, selected = files[1])
        showBlankScreen()

        remote(RemoteProtocol.COMMAND_VOLUME_UP)
        assertFalse(blankScreenShown())
        assertEquals("the blank screen's removal plays nothing", emptyList<Pair<String, List<String>>>(), plays)

        remote(RemoteProtocol.COMMAND_VOLUME_UP)
        assertEquals(listOf(files[1] to files), plays)
    }

    @Test
    @Covers(337)
    fun aSecondVolumeDownAt0BlanksTheScreenAtOnceInQuietModeAndOtherwiseClosesM4() {
        launch(writeAll("a.mp4"))
        quiet = true
        setVolume(0)

        remote(RemoteProtocol.COMMAND_VOLUME_DOWN)
        assertFalse(blankScreenShown())
        remote(RemoteProtocol.COMMAND_VOLUME_DOWN)
        assertTrue(blankScreenShown())
        assertEquals("at once", 1f, onActivity { it.blankScreen.alpha })
        assertEquals("muted without the volume panel, as the phone's key", listOf(false), mutes)
        assertFalse(finishing())

        scenario.close()
        quiet = false
        launch(writeAll("a.mp4"))
        M4Application.fileItems.update(FileItem(GONE, deleted = true))
        M4Application.fileItems.save()
        setVolume(0)
        remote(RemoteProtocol.COMMAND_VOLUME_DOWN)
        remote(RemoteProtocol.COMMAND_VOLUME_DOWN)
        assertTrue("M4 closes", finishing())
        assertTrue("keeping deleted records", saved.contains(GONE))
    }

    @Test
    @Covers(339)
    fun everyOtherCommandIsDroppedWithTheListShowing() {
        val files = writeAll("a.mp4", "b.mp4", "c.mp4")
        launch(files, selected = files[1])
        quiet = true
        showBlankScreen()

        listOf(
            RemoteProtocol.COMMAND_SEEK_FORWARD,
            RemoteProtocol.COMMAND_SEEK_BACKWARD,
            RemoteProtocol.COMMAND_REPEAT_START,
            RemoteProtocol.COMMAND_REPEAT_STOP,
            RemoteProtocol.COMMAND_REPEAT_FAST_ON,
            RemoteProtocol.COMMAND_REPEAT_FAST_OFF,
            RemoteProtocol.COMMAND_PAUSE,
            RemoteProtocol.COMMAND_HOLD_PAUSE,
            RemoteProtocol.COMMAND_TAP_RELEASE,
        ).forEach(::remote)
        remote(RemoteCommand.Jump(300f, 3_000f))
        remote(RemoteCommand.Pinch(2f, 90f))

        assertEquals(emptyList<Pair<String, List<String>>>(), plays)
        assertEquals(files[1], selected())
        assertTrue("the blank screen stays", blankScreenShown())
        assertEquals(emptyList<Boolean>(), mutes)
        assertEquals(VOLUME, volume())
        assertFalse(finishing())
    }

    private companion object {
        const val VOLUME = 7
        const val SETTLE_MILLIS = 1_000L
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fgone.mp4"

        // the play button's commands, the corner tap a tap in the list in quiet mode or not
        val PLAY_COMMANDS = listOf(
            RemoteProtocol.COMMAND_PLAY to false,
            RemoteProtocol.COMMAND_TAP to false,
            RemoteProtocol.COMMAND_BACK_TAP to false,
            RemoteProtocol.COMMAND_CORNER_TAP to false,
            RemoteProtocol.COMMAND_CORNER_TAP to true,
        )
    }
}
