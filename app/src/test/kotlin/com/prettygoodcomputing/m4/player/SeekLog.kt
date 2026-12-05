package com.prettygoodcomputing.m4.player

import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import com.prettygoodcomputing.m4.core.playback.SeekQueue
import org.junit.Assert.assertTrue

/**
 * The seeks a player makes, each with the clock's time and how far it went from where the player was, and the times
 * the player became ready. With an auto-advancing FakeClock, how long a load takes on that clock follows the real
 * loader thread, so a repeat's pace is checked against the readies it waited for rather than as a fixed total.
 */
class SeekLog(player: Player, private val clock: Clock) {
    class Seek(val at: Long, val step: Long)

    val seeks = mutableListOf<Seek>()
    private val readies = mutableListOf<Long>()

    val size get() = seeks.size

    init {
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    seeks += Seek(clock.elapsedRealtime(), newPosition.positionMs - oldPosition.positionMs)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) readies += clock.elapsedRealtime()
            }
        })
    }

    fun steps(from: Int = 0): List<Long> = seeks.drop(from).map { it.step }

    // K4's repeat: each seek at least 300 ms after the one before, and at most 300 ms after the ready it waited for
    fun assertRepeatPace(from: Int) {
        seeks.drop(from).zipWithNext { earlier, later ->
            val ready = readies.lastOrNull { it in earlier.at..later.at }
            val pace = "seeks at ${earlier.at} and ${later.at}, ready at $ready"
            assertTrue(pace, later.at - earlier.at >= SeekQueue.SEEK_REPEAT_DELAY_LONG)
            assertTrue(pace, ready != null && later.at - ready <= SeekQueue.SEEK_REPEAT_DELAY_LONG)
        }
    }
}
