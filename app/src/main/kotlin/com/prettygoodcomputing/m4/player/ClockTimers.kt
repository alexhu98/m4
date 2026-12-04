package com.prettygoodcomputing.m4.player

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

/** Timers on a looper through a Media3 clock, so the player's position tick runs on the same clock as the player. */
@OptIn(UnstableApi::class)
class ClockTimers(clock: Clock = Clock.DEFAULT, looper: Looper = Util.getCurrentOrMainLooper()) : Timers {
    private val handler = clock.createHandler(looper, null)

    override fun post(delayMillis: Long, action: () -> Unit): Cancelable {
        val runnable = Runnable(action)
        handler.postDelayed(runnable, delayMillis)
        return Cancelable { handler.removeCallbacks(runnable) }
    }
}
