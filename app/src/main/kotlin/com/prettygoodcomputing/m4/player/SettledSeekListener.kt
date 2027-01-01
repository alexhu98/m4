package com.prettygoodcomputing.m4.player

import android.os.Handler
import androidx.media3.common.Player

class SettledSeekListener(
    private val player: Player,
    private val handler: Handler,
    private val onSettledWhilePlaying: () -> Unit,
) : Player.Listener {
    private var unsettled = false
    private val settled = Runnable {
        if (player.isPlaying) {
            unsettled = false
            onSettledWhilePlaying()
        }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK && reason != Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) return
        unsettled = true
        restart()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying && unsettled) restart()
    }

    private fun restart() {
        handler.removeCallbacks(settled)
        handler.postDelayed(settled, SETTLE_DELAY)
    }

    companion object {
        const val SETTLE_DELAY = 500L
    }
}
