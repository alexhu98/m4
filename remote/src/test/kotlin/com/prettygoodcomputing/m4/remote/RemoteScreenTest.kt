package com.prettygoodcomputing.m4.remote

import android.graphics.Color
import android.view.KeyEvent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.core.remote.RemoteControl
import com.prettygoodcomputing.m4.core.remote.StatusPoller
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.remote.RemoteRig.Companion.KEEP_RUNNING
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
class RemoteScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private var rig = RemoteRig()
    private val shown = mutableStateOf<RemoteModel?>(null)

    private fun string(id: Int, vararg args: Any) = rig.context.getString(id, *args)

    private fun show() {
        if (shown.value == null) {
            compose.setContent {
                RemoteTheme {
                    shown.value?.let { RemoteScreen(it) }
                }
            }
        }
        shown.value = rig.model
        compose.waitForIdle()
    }

    private fun connect(status: RemoteStatus = KEEP_RUNNING) {
        rig.connect(status)
        compose.waitForIdle()
    }

    private fun advanceTo(time: Long) {
        rig.advanceTo(time)
        compose.waitForIdle()
    }

    private fun commands() = rig.client.commands.map { it.command!!.name }.filter { it != RemoteProtocol.COMMAND_WAKE }

    private fun tapPad(yFraction: Float) {
        compose.onNodeWithTag(PAD_TAG).performTouchInput {
            down(center.copy(y = height * yFraction))
            up()
        }
        advanceTo(rig.timers.now + 200)
    }

    @Test
    @Covers(344)
    fun padIsBlackWithDimGreyText() {
        show()
        connect()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val pixels = IntArray(image.width * image.height).also { image.getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
        assertEquals(Color.BLACK, pixels[0])
        assertEquals(Color.BLACK, pixels[pixels.size / 2 + image.width / 4])
        val brightest = pixels.maxBy { Color.red(it) + Color.green(it) + Color.blue(it) }
        assertEquals(0x61, Color.red(brightest))
        assertEquals(Color.red(brightest), Color.green(brightest))
        assertEquals(Color.red(brightest), Color.blue(brightest))
    }

    @Test
    @Covers(345)
    fun dividerSplitsThePad1Point3To1AndTapsFollowIt() {
        show()
        val pad = compose.onNodeWithTag(PAD_TAG).getBoundsInRoot()
        val divider = compose.onNodeWithTag(DIVIDER_TAG).getBoundsInRoot()
        assertEquals(1.dp, divider.bottom - divider.top)
        val above = (divider.top - pad.top).value
        val below = (pad.bottom - divider.bottom).value
        assertTrue("$above : $below", abs(above / below - 1.3f) < 0.01f)
        connect()
        tapPad(0.5f)
        tapPad(0.6f)
        assertEquals(listOf(RemoteProtocol.COMMAND_TAP, RemoteProtocol.COMMAND_BACK_TAP), commands())
    }

    @Test
    @Covers(346)
    fun connectionLineSaysWhereTheRemoteStands() {
        rig = RemoteRig(address = "")
        show()
        compose.onNodeWithText(string(R.string.searching)).assertIsDisplayed()
        rig = RemoteRig()
        show()
        compose.onNodeWithText(string(R.string.not_connected, RemoteRig.ADDRESS)).assertIsDisplayed()
        connect()
        compose.onNodeWithText(string(R.string.connected_to, RemoteRig.ADDRESS)).assertIsDisplayed()
        rig.advanceTo(1000)
        rig.client.polls.last().answer(RemoteClient.Result(StatusPoller.HTTP_UNAUTHORIZED, null))
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.wrong_pairing_code)).assertIsDisplayed()
    }

    @Test
    @Covers(389)
    fun wrongPairingCodeIsShownAndRetriedEveryFifteenSeconds() {
        show()
        rig.model.start()
        rig.client.polls.last().answer(RemoteClient.Result(StatusPoller.HTTP_UNAUTHORIZED, null))
        compose.waitForIdle()
        compose.onNodeWithText("Wrong pairing code. Check K4 Settings › Remote Control.").assertIsDisplayed()
        advanceTo(15000)
        rig.client.polls.last().answer(RemoteClient.Result(StatusPoller.HTTP_UNAUTHORIZED, null))
        advanceTo(30000)
        assertEquals(listOf(0L, 15000L, 30000L), rig.client.polls.map { it.time })
        compose.onNodeWithText("Wrong pairing code. Check K4 Settings › Remote Control.").assertIsDisplayed()
    }

    @Test
    @Covers(347)
    fun titleTakesUpToTwoLinesOnlyWhilePlayerIsOpen() {
        val longTitle = List(40) { "word" }.joinToString(" ")
        show()
        connect(KEEP_RUNNING.copy(title = longTitle))
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(longTitle).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals(2, layouts.single().lineCount)
        assertTrue(layouts.single().hasVisualOverflow)
        rig.advanceTo(1000)
        rig.client.polls.last().answer(KEEP_RUNNING.copy(active = false, title = longTitle, version = 8))
        compose.waitForIdle()
        compose.onNodeWithText(longTitle).assertDoesNotExist()
    }

    @Test
    @Covers(347)
    fun titleIsHiddenWhenNotConnected() {
        show()
        connect()
        compose.onNodeWithText("Keep Running").assertIsDisplayed()
        rig.client.hasAddress = true
        rig.model.findAgain()
        compose.waitForIdle()
        compose.onNodeWithText("Keep Running").assertDoesNotExist()
        compose.onNodeWithText("3:03:56").assertDoesNotExist()
        compose.onNodeWithText("Playing").assertDoesNotExist()
    }

    @Test
    @Covers(348)
    fun durationIsTheWholeLengthNeverThePosition() {
        show()
        connect()
        compose.onNodeWithText("3:03:56").assertIsDisplayed()
        compose.onNodeWithText("20:34").assertDoesNotExist()
        assertEquals("59:59", RemoteModel.formatTime(3599999L))
        assertEquals("0:00", RemoteModel.formatTime(0L))
        assertEquals("10:00:01", RemoteModel.formatTime(36001000L))
    }

    @Test
    @Covers(349)
    fun playStateShowsPlayingOrPausedAndTheRepeat() {
        show()
        connect()
        compose.onNodeWithText("Playing").assertIsDisplayed()
        listOf(
            KEEP_RUNNING.copy(playing = false) to "Paused",
            KEEP_RUNNING.copy(repeat = true) to "Playing · Repeat",
            KEEP_RUNNING.copy(playing = false, repeat = true, repeatFast = true) to "Paused · Repeat fast",
        ).forEachIndexed { i, (status, text) ->
            rig.advanceTo(rig.timers.now + 1000)
            rig.client.polls.last().answer(status.copy(version = 10L + i))
            compose.waitForIdle()
            compose.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    @Covers(350)
    fun batteryAndTwelveHourClockAtBottomRightTurnOverOnTheMinute() {
        val time = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 3, 22, 5, 30); set(Calendar.MILLISECOND, 0) }.timeInMillis
        rig = RemoteRig(wallClock = time)
        val model = rig.model
        show()
        model.start()
        compose.waitForIdle()
        val pad = compose.onNodeWithTag(PAD_TAG).getBoundsInRoot()
        val clock = compose.onNodeWithText("94% 10:05").assertExists().getBoundsInRoot()
        assertTrue("$pad $clock", pad.right - clock.right < 20.dp && pad.bottom - clock.bottom < 20.dp)
        rig.battery = 93
        advanceTo(29999)
        compose.onNodeWithText("94% 10:05").assertExists()
        advanceTo(30000)
        compose.onNodeWithText("93% 10:06").assertExists()
        advanceTo(90000)
        compose.onNodeWithText("93% 10:07").assertExists()
        model.leave()
        advanceTo(200000)
        compose.onNodeWithText("93% 10:07").assertExists()
    }

    @Test
    @Covers(351)
    fun hintShowsOnEveryOpenAndFadesFiveSecondsAfterACommand() {
        show()
        connect()
        val hint = compose.onNodeWithText(rig.model.hint)
        hint.assertIsDisplayed()
        assertTrue(rig.model.hint.startsWith("Top tap: play / forward\n"))
        assertTrue(rig.model.hint.endsWith("\nFlip face down: blank screen\nRest a finger 5 s: blank screen"))
        advanceTo(60000)
        hint.assertIsDisplayed()
        rig.model.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, 0)
        advanceTo(63000)
        rig.model.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, 0)
        compose.mainClock.autoAdvance = false
        advanceTo(67999)
        compose.onNodeWithText(rig.model.hint).assertExists()
        rig.advanceTo(68000)
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText(rig.model.hint).assertExists()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText(rig.model.hint).assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        rig.model.leave()
        rig.model.start()
        compose.waitForIdle()
        compose.onNodeWithText(rig.model.hint).assertIsDisplayed()
        rig.model.leave()
        advanceTo(200000)
        compose.onNodeWithText(rig.model.hint).assertIsDisplayed()
    }

    @Test
    @Covers(352)
    fun dimMenuButtonSitsTopRight() {
        show()
        val root = compose.onRoot().getBoundsInRoot()
        val button = compose.onNodeWithText("MENU").assertIsDisplayed().getBoundsInRoot()
        assertTrue(button.top < 30.dp && root.right - button.right < 30.dp)
        rig.model.start()
        rig.faceDown()
        advanceTo(500)
        compose.onNodeWithText("MENU").assertDoesNotExist()
    }

    @Test
    @Covers(353)
    fun pauseWhenIdleIsAMenuTickBoxOffByDefault() {
        show()
        connect()
        assertFalse(rig.settings.pauseWhenIdle)
        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Pause K4 after 60 min idle").performClick()
        compose.waitForIdle()
        assertTrue(rig.settings.pauseWhenIdle)
        advanceTo(RemoteControl.IDLE_TIMEOUT)
        assertEquals(listOf(RemoteProtocol.COMMAND_PAUSE), commands())
        rig.client.commands.last().answer(KEEP_RUNNING.copy(playing = false))
        assertEquals(listOf(RemoteProtocol.COMMAND_PAUSE, RemoteProtocol.COMMAND_IDLE), commands())
        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Pause K4 after 60 min idle").performClick()
        compose.waitForIdle()
        assertFalse(rig.settings.pauseWhenIdle)
    }

    @Test
    @Covers(356)
    fun findAgainForgetsTheAddressAndSearchesUntilTheRemoteLeaves() {
        show()
        connect()
        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Find K4 again").performClick()
        compose.waitForIdle()
        assertEquals("", rig.settings.address)
        assertTrue(rig.discovery.running)
        compose.onNodeWithText(string(R.string.searching)).assertIsDisplayed()
        advanceTo(400000)
        assertTrue(rig.discovery.running)
        rig.model.leave()
        assertFalse(rig.discovery.running)
    }

    @Test
    @Covers(357)
    fun exitInTheMenuClosesTheRemote() {
        show()
        connect()
        compose.onNodeWithText("MENU").performClick()
        compose.onNodeWithText("Exit").performClick()
        compose.waitForIdle()
        assertEquals(1, rig.exits)
    }

    @Test
    @Covers(359)
    fun volumeKeysSendK4VolumeOncePerPress() {
        show()
        connect()
        assertTrue(rig.model.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, 0))
        assertTrue(rig.model.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, 1))
        assertTrue(rig.model.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, 0))
        assertTrue(rig.model.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, 5))
        assertFalse(rig.model.onKeyDown(KeyEvent.KEYCODE_ENTER, 0))
        assertEquals(listOf(RemoteProtocol.COMMAND_VOLUME_UP, RemoteProtocol.COMMAND_VOLUME_DOWN), commands())
    }

    @Test
    @Covers(394)
    fun faceDownHidesThePadAndMenuIgnoresTouchesAndFaceUpPollsAtOnce() {
        show()
        connect()
        assertTrue(rig.wifiLocksHeld)
        rig.faceDown()
        advanceTo(500)
        compose.onNodeWithText("Keep Running").assertDoesNotExist()
        compose.onNodeWithText(rig.model.hint).assertDoesNotExist()
        compose.onNodeWithText("MENU").assertDoesNotExist()
        compose.onNodeWithTag(DIVIDER_TAG).assertDoesNotExist()
        assertFalse(rig.wifiLocksHeld)
        assertEquals(listOf(RemoteProtocol.COMMAND_BLANK), commands())
        tapPad(0.3f)
        advanceTo(2000)
        assertEquals(listOf(RemoteProtocol.COMMAND_BLANK), commands())
        val polls = rig.client.polls.size
        rig.faceUp()
        compose.waitForIdle()
        assertEquals(listOf(2000L), rig.client.polls.drop(polls).map { it.time })
        assertTrue(rig.wifiLocksHeld)
        compose.onNodeWithText("Keep Running").assertIsDisplayed()
        compose.onNodeWithText("MENU").assertIsDisplayed()
        tapPad(0.3f)
        assertEquals(listOf(RemoteProtocol.COMMAND_BLANK, RemoteProtocol.COMMAND_TAP), commands())
    }
}
