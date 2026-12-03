package com.prettygoodcomputing.m4

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.prettygoodcomputing.m4.core.LogLevel
import com.prettygoodcomputing.m4.core.LogSink
import com.prettygoodcomputing.m4.core.M4Log

class M4Application : Application() {

    override fun onCreate() {
        super.onCreate()
        log = M4Log(AndroidLogSink, Log.isLoggable(LOG_TAG, Log.VERBOSE), SystemClock::elapsedRealtime)
    }

    companion object {
        const val LOG_TAG = "M4"

        lateinit var log: M4Log
            private set
    }
}

private object AndroidLogSink : LogSink {
    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        when (level) {
            LogLevel.VERBOSE -> Log.v(tag, message, error)
            LogLevel.WARN -> Log.w(tag, message, error)
            LogLevel.ERROR -> Log.e(tag, message, error)
        }
    }
}
