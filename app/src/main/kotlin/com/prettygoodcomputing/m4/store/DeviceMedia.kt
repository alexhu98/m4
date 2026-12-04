package com.prettygoodcomputing.m4.store

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.StatFs
import android.os.storage.StorageManager
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.store.MediaInfo
import com.prettygoodcomputing.m4.core.store.MediaInfoReader

/** K4's MediaInfoRetriever: duration, width and height from a file's metadata, all 0 when it can't be read. */
class RetrieverMediaInfo(context: Context, private val log: M4Log) : MediaInfoReader {
    private val context = context.applicationContext
    private val retriever by lazy { MediaMetadataRetriever() }
    private var opened = false

    override fun read(url: String): MediaInfo = try {
        opened = true
        retriever.setDataSource(context, Uri.parse(url))
        MediaInfo(
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L,
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0,
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0,
        )
    } catch (e: Exception) {
        log.logException(TAG, e)
        MediaInfo()
    }

    override fun close() {
        if (opened) {
            try {
                retriever.release()
            } catch (e: Exception) {
                log.logException(TAG, e)
            }
        }
    }

    private companion object {
        const val TAG = "MediaInfoRetriever"
    }
}

object DeviceStorage {
    fun bytesFree(path: String): Long = StatFs(path).let { it.blockSizeLong * it.availableBlocksLong }

    // the system's name for a mounted volume, as K4's formatFolderName asks StorageManager for it
    fun volumeName(context: Context, uuid: String): String? =
        context.getSystemService(StorageManager::class.java).storageVolumes.find { it.uuid == uuid }?.getDescription(context)
}
