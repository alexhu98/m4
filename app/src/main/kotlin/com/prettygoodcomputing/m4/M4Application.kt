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
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.streaming.StreamingMedia
import com.prettygoodcomputing.m4.core.streaming.StreamingServer
import com.prettygoodcomputing.m4.player.BluetoothWatch
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.streaming.NetworkWatch
import com.prettygoodcomputing.m4.streaming.StreamingSetting

class M4Application : Application() {

    override fun onCreate() {
        super.onCreate()
        log = M4Log(AndroidLogSink, Log.isLoggable(LOG_TAG, Log.VERBOSE), crashReporter(), SystemClock::elapsedRealtime)
        val stores = SharedPreferencesStores(this)
        fileItems = FileItemStore(stores, System::currentTimeMillis)
        folderSettings = FolderSettings(stores)
        val setting = StreamingSetting(this)
        streamingServer = StreamingServer(setting::value, log)
        streamingMedia = StreamingMedia(streamingServer, log)
        NetworkWatch.register(this, streamingServer::refreshAsync)
        bluetoothPlayGuard = BluetoothPlayGuard(SystemClock::elapsedRealtime)
        BluetoothWatch.register(this, bluetoothPlayGuard)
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

        lateinit var fileItems: FileItemStore
            private set

        lateinit var folderSettings: FolderSettings
            private set

        lateinit var streamingServer: StreamingServer
            private set

        lateinit var streamingMedia: StreamingMedia
            private set

        lateinit var bluetoothPlayGuard: BluetoothPlayGuard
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
