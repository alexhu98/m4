package com.prettygoodcomputing.m4.player

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * A playlist of videos as ExoPlayer reports it: a move to another file has no tracks until that file is prepared
 * (ExoPlayerImpl.maskTimelineAndPosition), with its video track or with only subtitles, a flow into the next file,
 * prepared while the last one played, has its video track at once, and each first frame shows when the test renders it.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlaylistPlayer(private val urls: List<String>) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var index = 0
    private var prepared = true
    private var firstFrame = false
    private var tracks = VIDEO_TRACKS

    fun moveTo(index: Int) {
        this.index = index
        prepared = false
        invalidateState()
    }

    fun flowTo(index: Int) {
        this.index = index
        tracks = VIDEO_TRACKS
        prepared = true
        invalidateState()
    }

    fun loadTracks(video: Boolean = true) {
        tracks = if (video) VIDEO_TRACKS else SUBTITLE_TRACKS
        prepared = true
        invalidateState()
    }

    fun renderFirstFrame() {
        firstFrame = true
        invalidateState()
    }

    override fun getState(): State {
        val playlist = urls.mapIndexed { i, url ->
            MediaItemData.Builder(url)
                .setMediaItem(MediaItem.Builder().setMediaId(url).build())
                .setTracks(if (i == index && prepared) tracks else Tracks.EMPTY)
                .build()
        }
        val state = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        Player.COMMAND_SET_VIDEO_SURFACE,
                        Player.COMMAND_GET_TRACKS,
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    )
                    .build(),
            )
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(index)
            .setPlaybackState(Player.STATE_READY)
            .setVideoSize(VideoSize(1920, 1080))
            .setNewlyRenderedFirstFrame(firstFrame)
            .build()
        firstFrame = false
        return state
    }

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()

    private companion object {
        val VIDEO_TRACKS = tracksOf(MimeTypes.VIDEO_H264)

        val SUBTITLE_TRACKS = tracksOf(MimeTypes.AUDIO_AAC, MimeTypes.TEXT_VTT)

        fun tracksOf(vararg mimeTypes: String) = Tracks(
            mimeTypes.map { mimeType ->
                Tracks.Group(
                    TrackGroup(Format.Builder().setSampleMimeType(mimeType).build()),
                    false,
                    intArrayOf(C.FORMAT_HANDLED),
                    booleanArrayOf(true),
                )
            },
        )
    }
}
