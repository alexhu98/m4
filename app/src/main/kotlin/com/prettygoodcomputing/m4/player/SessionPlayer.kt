package com.prettygoodcomputing.m4.player

import androidx.annotation.OptIn
import androidx.core.os.bundleOf
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.playback.SeekAction
import com.prettygoodcomputing.m4.core.store.FileItemStore

/**
 * The player the media session shows (PlayerService.MediaSessionCallback): Play, Pause and Stop go through the holder,
 * so its saves run as they do for M4's own buttons; Next and Previous seek forward and back, fast forward plays the next
 * file and rewind seeks back; Stop also shuts the service. Its metadata is K4's now-playing info, blank until a playlist
 * opens and after a stop or a full focus loss. A preloaded playlist stays out of sight, as K4 prepares it in the player screen, not the
 * service, and so does one a Stop or the service's own stop closed, which only an open plays again, and an engine that
 * never opened one: no file,
 * so only the idle notification, and no command but the screen's surface, Play and a voice "play" (which
 * PlaybackSessionCallback sends to M4's list; this player ignores Play and Pause), Stop (the idle notification's) and
 * release until a playlist opens. Repeat and shuffle never change the engine's modes: K4 shows their values in a
 * toast and then, as its car's buttons, repeat toggles the screen's brightness while M4's screen is started, and
 * otherwise, as shuffle always does, plays the next file of a playlist the session shows.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(
    private val holder: PlayerHolder,
    private val files: FileItemStore,
    private val isCarMode: () -> Boolean,
    private val onStop: () -> Unit,
    private val toast: (String) -> Unit = {},
    private val brightnessOnScreen: () -> Boolean = { false },
) : ForwardingSimpleBasePlayer(holder.player) {
    private var stopped = false

    val showsNoPlaylist: Boolean
        get() = holder.isPreloaded || stopped || holder.player.currentTimeline.isEmpty

    override fun getState(): State {
        if (showsNoPlaylist) return NO_PLAYLIST
        val state = super.getState()
        val commands = state.availableCommands.buildUpon()
            .removeAll(*ENGINE_ONLY_COMMANDS)
            .addIf(Player.COMMAND_SEEK_FORWARD, !state.timeline.isEmpty)
            .addAll(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE)
            .build()
        val session = state.buildUpon().setAvailableCommands(commands)
        if (!state.timeline.isEmpty) session.setPlaylist(state.timeline, state.currentTracks, nowPlaying())
        return session.build()
    }

    private fun nowPlaying(): MediaMetadata {
        val url = holder.url
        if (holder.isStopped || url.isEmpty()) return MediaMetadata.EMPTY
        return NowPlaying.metadata(url, holder.fileList, files[url].duration, isCarMode())
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (showsNoPlaylist) return Futures.immediateVoidFuture()
        when (playWhenReady) {
            true -> holder.resume()
            false -> holder.pause()
        }
        return Futures.immediateVoidFuture()
    }

    fun open(url: String, files: List<String>) {
        stopped = false
        holder.open(url, files)
        invalidateState()
    }

    // the holder's stop changed what the session shows
    fun refresh() = invalidateState()

    // PlayerService.stopForegroundService's mController.release()
    fun close() {
        holder.stop()
        stopped = true
        invalidateState()
    }

    fun prepare(url: String, files: List<String>) {
        holder.prepare(url, files)
        invalidateState()
    }

    // PlayerService.onStop: stop the player and shut the service
    override fun handleStop(): ListenableFuture<*> {
        holder.stop()
        stopped = true
        onStop()
        return Futures.immediateVoidFuture()
    }

    // PlayerService.onSkipToNext, onSkipToPrevious, onRewind and onFastForward, and the player screen's seek bar
    // (PlayerController.seekTo, which saves the new position while playing). K4 sends them on to PlayerFragment while
    // the player is open, as M4's always is, and its seekForward and seekBackward first set the speed back to 1x. A seek
    // bar's seek, the screen's, a car's or the notification's, counts as a touch first, where K4's doesn't (P5-D46)
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                holder.cancelSpeed()
                holder.seekForward()
            }
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_BACK -> {
                holder.cancelSpeed()
                holder.seekBackward()
            }
            Player.COMMAND_SEEK_FORWARD -> holder.playNext()
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> {
                holder.touch()
                holder.seek(SeekAction.SeekTo(positionMs))
            }
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }

    // PlayerService.onSetRepeatMode: MainActivity's toggleBrightnessControl, list or player, else playNext
    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        toast("onSetRepeatMode $repeatMode")
        if (!brightnessOnScreen() && !showsNoPlaylist) holder.playNext()
        return Futures.immediateVoidFuture()
    }

    // PlayerService.onSetShuffleMode: onFastForward, which only an open player or the background player takes
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        toast("onSetShuffleMode ${if (shuffleModeEnabled) 1 else 0}")
        if (!showsNoPlaylist) holder.playNext()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        holder.release()
        return Futures.immediateVoidFuture()
    }

    private companion object {
        val NO_PLAYLIST: State = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder().addAll(
                    Player.COMMAND_SET_VIDEO_SURFACE,
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_SET_MEDIA_ITEM,
                    Player.COMMAND_SET_REPEAT_MODE,
                    Player.COMMAND_SET_SHUFFLE_MODE,
                    Player.COMMAND_STOP,
                    Player.COMMAND_RELEASE,
                ).build(),
            )
            .build()

        val ENGINE_ONLY_COMMANDS = intArrayOf(
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_SET_SPEED_AND_PITCH,
        )
    }
}

/**
 * PlayerService.createMetadata: the file name as the title, its saved duration as the subtitle (the album in a car, the
 * artist elsewhere), and track N of M in the playlist. Media3 doesn't pass the track fields on to the platform session,
 * so they also go in the extras under the platform's keys, with K4's advertisement flag.
 */
object NowPlaying {
    const val KEY_ADVERTISEMENT = "android.media.metadata.ADVERTISEMENT"
    const val KEY_TRACK_NUMBER = "android.media.metadata.TRACK_NUMBER"
    const val KEY_NUM_TRACKS = "android.media.metadata.NUM_TRACKS"

    @OptIn(UnstableApi::class)
    fun metadata(url: String, fileList: List<String>, duration: Long, carMode: Boolean): MediaMetadata {
        val title = LibraryText.formatFileName(url)
        val subtitle = LibraryText.formatTime(duration)
        val trackNumber = fileList.indexOf(url) + 1
        return MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setDescription(title)
            .setArtist(if (carMode) "" else subtitle)
            .setAlbumTitle(if (carMode) subtitle else "")
            .setSubtitle(subtitle)
            .setDurationMs(duration.takeIf { it >= 0 })
            .setTrackNumber(trackNumber)
            .setTotalTrackCount(fileList.size)
            .setExtras(
                bundleOf(
                    KEY_ADVERTISEMENT to 1L,
                    KEY_TRACK_NUMBER to trackNumber.toLong(),
                    KEY_NUM_TRACKS to fileList.size.toLong(),
                ),
            )
            .build()
    }
}
