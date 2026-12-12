package com.prettygoodcomputing.m4.player

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaLibraryService.LibraryParams
import com.prettygoodcomputing.m4.core.playback.CarBrowseItem
import com.prettygoodcomputing.m4.core.playback.CarBrowseTree

/**
 * K4's PlayerService.onGetRoot and onLoadChildren as Media3 items: the root carries K4's tabs and list-style hints,
 * and each folder or file shows its name as title, subtitle and description, as K4's createMediaDescription.
 */
class CarLibrary(private val tree: CarBrowseTree, private val isCarUiMode: () -> Boolean) {
    val root: MediaItem = MediaItem.Builder()
        .setMediaId(CarBrowseTree.ROOT_ID)
        .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build())
        .build()

    val rootParams: LibraryParams
        get() = LibraryParams.Builder().setExtras(
            Bundle().apply {
                putBoolean(TABS_OPT_IN_HINT, true)
                putBoolean(CONTENT_STYLE_SUPPORTED, true)
                putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
                putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
            },
        ).build()

    fun children(parentId: String): List<MediaItem> = tree.children(parentId, isCarUiMode()).map(::item)

    companion object {
        const val TABS_OPT_IN_HINT = "android.media.browse.AUTO_TABS_OPT_IN_HINT"
        const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1

        fun item(item: CarBrowseItem): MediaItem = MediaItem.Builder()
            .setMediaId(item.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.title)
                    .setDisplayTitle(item.title)
                    .setSubtitle(item.title)
                    .setDescription(item.title)
                    .setIsBrowsable(item.browsable)
                    .setIsPlayable(!item.browsable)
                    .setExtras(item.mimeType?.let { Bundle().apply { putString(CarBrowseTree.MIME_TYPE_KEY, it) } })
                    .build(),
            )
            .build()
    }
}
