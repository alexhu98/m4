package com.prettygoodcomputing.m4.remote

import android.os.Handler
import android.os.Looper
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

/** Timers on the main thread, where the pad, the poller and the screen run. */
class HandlerTimers(private val handler: Handler = Handler(Looper.getMainLooper())) : Timers {

    override fun post(delayMillis: Long, action: () -> Unit): Cancelable {
        val runnable = Runnable(action)
        handler.postDelayed(runnable, delayMillis)
        return Cancelable { handler.removeCallbacks(runnable) }
    }
}
