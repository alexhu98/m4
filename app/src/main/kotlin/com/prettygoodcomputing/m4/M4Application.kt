package com.prettygoodcomputing.m4

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.CustomKeysAndValues
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.LogLevel
import com.prettygoodcomputing.m4.core.LogSink
import com.prettygoodcomputing.m4.core.M4Log

class M4Application : Application() {

    override fun onCreate() {
        super.onCreate()
        log = M4Log(AndroidLogSink, Log.isLoggable(LOG_TAG, Log.VERBOSE), crashReporter(), SystemClock::elapsedRealtime)
    }

    private fun crashReporter(): ErrorReporter {
        if (FirebaseApp.getApps(this).isEmpty()) {
            Log.w(LOG_TAG, "Firebase is not set up, so caught errors go to logcat only")
            return ErrorReporter { _, _ -> }
        }
        val crashlytics = FirebaseCrashlytics.getInstance()
        return ErrorReporter { tag, error ->
            crashlytics.recordException(error, CustomKeysAndValues.Builder().putString("tag", tag).build())
        }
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
