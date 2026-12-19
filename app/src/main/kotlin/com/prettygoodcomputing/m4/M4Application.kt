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
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.core.player.TimeProfile
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.ListActions
import com.prettygoodcomputing.m4.core.store.MediaScan
import com.prettygoodcomputing.m4.core.store.VolumeNames
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.core.streaming.StreamingMedia
import com.prettygoodcomputing.m4.core.streaming.StreamingServer
import com.prettygoodcomputing.m4.store.DeviceStorage
import com.prettygoodcomputing.m4.store.RetrieverMediaInfo
import com.prettygoodcomputing.m4.list.FrameThumbnails
import com.prettygoodcomputing.m4.list.ThumbnailLoader
import com.prettygoodcomputing.m4.store.SafFolders
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.player.BluetoothBattery
import com.prettygoodcomputing.m4.player.systemScreenBrightness
import com.prettygoodcomputing.m4.streaming.NetworkWatch
import com.prettygoodcomputing.m4.streaming.StreamingSetting

open class M4Application : Application() {

    override fun onCreate() {
        super.onCreate()
        log = M4Log(AndroidLogSink, Log.isLoggable(LOG_TAG, Log.VERBOSE), crashReporter(), SystemClock::elapsedRealtime)
        val stores = SharedPreferencesStores(this)
        fileItems = FileItemStore(stores, System::currentTimeMillis)
        folderSettings = FolderSettings(stores)
        preferences = stores.open(StreamingSetting.fileName(this))
        timeProfile = TimeProfile(preferences, brightness = { systemScreenBrightness(this, log) })
        val setting = StreamingSetting(this)
        streamingServer = StreamingServer(setting::value, log)
        streamingMedia = StreamingMedia(streamingServer, log)
        NetworkWatch.register(this, streamingServer::refreshAsync)
        val freeSpace = FreeSpace(DeviceStorage::bytesFree)
        val safFolders = SafFolders(this, log)
        fileLists = FileLists(
            fileItems, folderSettings, FileSorter(), safFolders, streamingMedia, log, freeSpace, SystemClock::elapsedRealtime,
        )
        listActions = ListActions(fileItems, fileLists, safFolders, streamingMedia, freeSpace, log)
        folderTotals = FolderTotals(fileItems, fileLists, freeSpace)
        mediaScan = MediaScan(fileItems, fileLists) { RetrieverMediaInfo(this, log) }
        volumeNames = VolumeNames(stores) { DeviceStorage.volumeName(this, it) }
        bluetoothPlayGuard = BluetoothPlayGuard(SystemClock::elapsedRealtime)
        bluetoothBattery = BluetoothBattery()
        thumbnails = lazy { ThumbnailLoader(FrameThumbnails(this, log, streamingServer::resolve)) }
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

        lateinit var bluetoothBattery: BluetoothBattery
            private set

        // K4's default preferences file, root_preferences.xml's settings
        lateinit var preferences: KeyValueStore
            private set

        lateinit var timeProfile: TimeProfile
            internal set

        lateinit var fileLists: FileLists
            private set

        lateinit var folderTotals: FolderTotals
            private set

        lateinit var listActions: ListActions
            private set

        lateinit var mediaScan: MediaScan
            private set

        lateinit var volumeNames: VolumeNames
            private set

        // K4's ThumbnailLoader object: one cache and its two threads for the process, made when a row first asks
        private lateinit var thumbnails: Lazy<ThumbnailLoader>

        val thumbnailLoader: ThumbnailLoader
            get() = thumbnails.value

        // a folder's name as the list's title and the Folders screen show it
        fun folderName(folder: String): String = LibraryText.formatFolderName(folder, volumeNames::name)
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
