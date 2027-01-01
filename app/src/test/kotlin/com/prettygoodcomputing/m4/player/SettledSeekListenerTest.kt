package com.prettygoodcomputing.m4.player

import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.test.utils.StubPlayer
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SettledSeekListenerTest {
    private var state = Player.STATE_READY
    private var playing = true
    private var calls = 0
    private val player = object : StubPlayer() {
        override fun getPlaybackState() = state
        override fun getPlayWhenReady() = playing
        override fun getPlaybackSuppressionReason() = Player.PLAYBACK_SUPPRESSION_REASON_NONE
    }
    private val listener = SettledSeekListener(player, Handler(Looper.getMainLooper())) { calls++ }
    private val position = Player.PositionInfo(null, 0, null, null, 0, 0L, 0L, -1, -1)

    private fun jump(reason: Int) = listener.onPositionDiscontinuity(position, position, reason)

    private fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    @Test
    fun aSeekWhilePlayingIsToldOnceItSettles() {
        jump(Player.DISCONTINUITY_REASON_SEEK)
        idle(SettledSeekListener.SETTLE_DELAY - 1)
        assertEquals(0, calls)
        idle(1)
        assertEquals(1, calls)
    }

    @Test
    fun aRunOfSeeksIsToldOnceAfterTheLast() {
        repeat(10) {
            jump(Player.DISCONTINUITY_REASON_SEEK)
            jump(Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
            idle(SettledSeekListener.SETTLE_DELAY / 2)
        }
        assertEquals(0, calls)
        idle(SettledSeekListener.SETTLE_DELAY)
        assertEquals(1, calls)
    }

    @Test
    fun aSeekThatLoadsPastTheDelayIsToldOnceAfterItPlays() {
        state = Player.STATE_BUFFERING
        jump(Player.DISCONTINUITY_REASON_SEEK)
        idle(SettledSeekListener.SETTLE_DELAY * 2)
        assertEquals(0, calls)
        state = Player.STATE_READY
        listener.onIsPlayingChanged(true)
        idle(SettledSeekListener.SETTLE_DELAY - 1)
        assertEquals(0, calls)
        idle(1)
        assertEquals(1, calls)
        idle(SettledSeekListener.SETTLE_DELAY * 2)
        assertEquals(1, calls)
    }

    @Test
    fun playingAgainWithNoSeekIsNotTold() {
        jump(Player.DISCONTINUITY_REASON_SEEK)
        idle(SettledSeekListener.SETTLE_DELAY)
        listener.onIsPlayingChanged(false)
        listener.onIsPlayingChanged(true)
        idle(SettledSeekListener.SETTLE_DELAY * 2)
        assertEquals(1, calls)
    }

    @Test
    fun aSeekThatSettlesPausedIsNotTold() {
        jump(Player.DISCONTINUITY_REASON_SEEK)
        playing = false
        idle(SettledSeekListener.SETTLE_DELAY * 2)
        assertEquals(0, calls)
    }

    @Test
    fun aJumpThatIsNoSeekIsNotTold() {
        jump(Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        jump(Player.DISCONTINUITY_REASON_REMOVE)
        idle(SettledSeekListener.SETTLE_DELAY * 2)
        assertEquals(0, calls)
    }
}
