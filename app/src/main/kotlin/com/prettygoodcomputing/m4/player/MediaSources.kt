package com.prettygoodcomputing.m4.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.core.library.MediaSourceType
import com.prettygoodcomputing.m4.core.playback.PlayItem

/**
 * K4's sources (PlayerController.getMediaSourceFactory): HLS with chunkless preparation and DASH over HTTP with the
 * app's user agent, everything else progressive. The source type comes from the PlayItem, carried as the item's tag,
 * so it follows K4's rule on the URL's ending rather than Media3's own guess.
 */
@OptIn(UnstableApi::class)
class MediaSources(context: Context) : MediaSource.Factory {
    private val http = DefaultHttpDataSource.Factory().setUserAgent(Util.getUserAgent(context, context.getString(R.string.app_name)))
    private val hls = HlsMediaSource.Factory(http).setAllowChunklessPreparation(true)
    private val dash = DashMediaSource.Factory(http)
    private val progressive = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
    private val factories = listOf<MediaSource.Factory>(hls, dash, progressive)

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
        factories.forEach { it.setDrmSessionManagerProvider(provider) }
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
        factories.forEach { it.setLoadErrorHandlingPolicy(policy) }
    }

    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_DASH, C.CONTENT_TYPE_OTHER)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val factory = when (mediaItem.localConfiguration?.tag) {
            MediaSourceType.HLS -> hls
            MediaSourceType.DASH -> dash
            else -> progressive
        }
        return factory.createMediaSource(mediaItem)
    }

    companion object {
        // PlayerController.createMediaItem: the file name as title, description and subtitle
        fun mediaItem(item: PlayItem): MediaItem {
            val metadata = MediaMetadata.Builder()
                .setTitle(item.title)
                .setDescription(item.title)
                .setSubtitle(item.title)
                .build()
            return MediaItem.Builder()
                .setUri(item.uri)
                .setMediaId(item.mediaId)
                .setMediaMetadata(metadata)
                .setTag(item.sourceType)
                .build()
        }
    }
}
