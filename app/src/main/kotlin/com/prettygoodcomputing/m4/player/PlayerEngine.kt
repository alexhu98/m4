package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.AutoBounce
import com.prettygoodcomputing.m4.core.playback.Bounce
import com.prettygoodcomputing.m4.core.playback.FocusRules
import com.prettygoodcomputing.m4.core.playback.PlayItem
import com.prettygoodcomputing.m4.core.playback.PlaybackRules
import com.prettygoodcomputing.m4.core.playback.Playlist
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.playback.RecentlyTouched
import com.prettygoodcomputing.m4.core.playback.RemoteStarts
import com.prettygoodcomputing.m4.core.playback.SaveCadence
import com.prettygoodcomputing.m4.core.playback.SeekAction
import com.prettygoodcomputing.m4.core.playback.SeekQueue
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.core.streaming.StreamingServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The player and the playlist it plays, with no Android lifecycle of its own, so a service or a screen can host it. */
interface PlayerHolder {
    val player: Player
    val url: String
    val fileList: List<String>

    // PlayerController.getDuration: the player's duration, else the playing file's saved one
    val playingDuration: Long

    // plays url from its start point, with files rotated so url is first; a playlist prepare left with the same files,
    // not in error, plays url in it instead, as PlayerFragment.playItem with mPreparedItem
    fun open(url: String, files: List<String>)

    // PlayerFragment.prepareItem: url's playlist loaded, paused at url's start point, for an open to start at once
    fun prepare(url: String, files: List<String>)

    // prepared by prepare and not opened since
    val isPreloaded: Boolean

    // K4's STATE_STOPPED: a stop or a full focus loss gave up the focus, until it plays again
    val isStopped: Boolean

    // plays url in the open playlist; false when it moved to another file
    fun playItem(url: String): Boolean

    fun playNext()
    fun playPrevious()
    fun resume()
    fun pause()
    fun stop()
    fun seekForward()
    fun seekBackward()
    fun seek(action: SeekAction)

    // PlayerController's seek repeat: seeks on about every 300 ms until a tap, a pause or a cancel stops it
    fun seekForwardRepeat()
    fun seekBackwardRepeat()
    fun cancelSeekRepeat()

    // a fast repeat seeks forward twice as far
    fun toggleSeekRepeatFast()

    val isSeekRepeat: Boolean
    val isSeekRepeatFast: Boolean

    // PlayerController.isSeekForwardRepeat: forward seeks are counted, by a repeat or by taps while a seek loads
    val isSeekForwardRepeat: Boolean

    // PlayerController's playback speed, which a resume applies to the player again
    val playbackSpeed: Float

    // PlayerController.stepFastForward: stops a repeat and steps the speed 1x, 3x, 6x, back to 1x
    fun stepSpeed()

    // PlayerController.cancelFastForward: back to 1x
    fun cancelSpeed()

    // PlayerController.jump: a horizontal swipe on the video, in px and px/s
    fun jump(swipeDistance: Float, swipeVelocity: Float)

    // PlayerFragment's diagonal swipes mark the playing file finished before moving on
    fun markFinished()

    // PlayerFragment.onFling's `interactive = true`: any swipe on the video counts as a touch (RecentlyTouched)
    fun touch()

    // PlayerController's remote marks, rewind, repeat start and fast set (RemoteStarts)
    fun markJumpStart()
    fun markRestStart()
    fun rewindToRestStart(before: Long = 0L): String
    fun startSeekForwardRepeat()
    fun setSeekRepeatFast(fast: Boolean)

    // releases the player for good
    fun release()
}

/**
 * K4's PlayerController on Media3: one ExoPlayer with a quarter of the heap as its buffer, the playlist repeating and
 * seeks to the next sync frame. Media3's own audio focus and "becoming noisy" handling stay off; AudioFocus does K4's
 * (P4-D07): nothing plays without the focus, its losses stop or pause as FocusRules says, and unplugged headphones
 * pause while it plays (P4-D47). While it plays, a tick every
 * second stores the position, duration and finished mark on the file and saves on SaveCadence's beats; the last 3 s
 * mark the file finished and play the next one, unless the asleep check holds (from 00:00 to 05:59 with a dim screen,
 * untouched), which pauses there, as does a forward repeat reaching the end, pushed or not, and tells asleepListener
 * (row 280); an error moves the file 5 min on, marks it errored and plays the next, or only loads it while the playlist
 * is preloaded. A network error on a streaming link first probes the servers, and if another one answers now, the same
 * file loads again from it at its saved position (row 109). Pushed to the
 * background, or with M4's screen in split screen or picture-in-picture, the volume turned down to 0 while it plays
 * pauses it, and for the screen, zeroVolumeListener is told (row 133).
 * A resume fades in and sets the media volume, quiet or full, as do the focus coming back and a take back, through
 * AudioEffects, which plays the folder's Audio Effects mode (rows 232-234, 237-239).
 * Seeks go through K4's SeekQueue, which the player's events tell when a seek has loaded. The repeat, whether forward
 * seeks are counted, fast and the speed go to seekRepeatListener whenever one changes. Every ready first asks AutoBounce
 * (rows 118, 119): during a repeat in zstream it may turn fast off or on, and in quiet mode past the end of the part it
 * moves on to the next file, the repeat going on there; as the touches, the screen's and the background's have their own.
 * As K4's controller, a pause, a seek the queue doesn't run itself, a jump, fast toggled and the next file going on to
 * one under 3 min count as a touch, and a resume and a move to another file end it but for its time (RecentlyTouched,
 * row 281); every Play counts too, and a tapped seek counts before its resume's position check, where K4's don't
 * (P5-D45). As K4's screen and background each have a controller, a push hands the touches to the background's own,
 * and the screen's start afresh, as K4's screen closes, and so do a new screen's; the background's count the screen's
 * every start and its close to the list (K4's stopBackgroundPlayer) and the push's end by a take back, a Stop or an open.
 * Every change to a record goes through FileItemStore.update(url) so it merges onto the record held then.
 * Call it on the looper the player was built on.
 */
@OptIn(UnstableApi::class)
class PlayerEngine(
    context: Context,
    private val files: FileItemStore,
    private val settings: FolderSettings,
    private val resolve: (String) -> String,
    private val log: M4Log,
    private val endCloser: PlaylistEndCloser,
    private val timers: Timers = ClockTimers(),
    elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    maxMemory: Long = Runtime.getRuntime().maxMemory(),
    voice: VoiceProcessor = VoiceProcessor(log),
    builder: ExoPlayer.Builder = ExoPlayer.Builder(context, ScanSwitchRenderersFactory(context, voice)),
    private val servers: StreamingServer? = null,
    private val musicVolume: () -> Int = {
        context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC)
    },
    private val screenTouches: RecentlyTouched = RecentlyTouched(elapsedRealtime),
    private val backgroundTouches: RecentlyTouched = RecentlyTouched(elapsedRealtime),
    // TimeProfile.nightTimeInteractiveRequired, read at each check (row 280)
    private val asleepCheck: () -> Boolean = { false },
    // TimeProfile.quietMode, read at each auto bounce check (row 118)
    private val quietMode: () -> Boolean = { false },
    // TimeProfile.getMediaVolume, read at each resume, focus gain and take back (row 233)
    private val mediaVolume: () -> Float = { 1f },
    effectsSupported: Boolean = AudioEffects.isSupported(),
    newDynamics: (audioSessionId: Int) -> AudioEffects.Dynamics = AudioEffects::platformDynamics,
) : PlayerHolder {

    override val player: ExoPlayer = builder
        .setMediaSourceFactory(MediaSources(context))
        .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(PlaybackRules.targetBufferBytes(maxMemory)).build())
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
        .setHandleAudioBecomingNoisy(false)
        .setSeekParameters(SeekParameters.NEXT_SYNC)
        .build()

    private val effects = AudioEffects(context, player, voice, settings, log, timers, elapsedRealtime, effectsSupported, newDynamics)

    var playlistChangeListener: ((String) -> Unit)? = null

    var seekRepeatListener: ((SeekRepeatState) -> Unit)? = null

    // a full focus loss stopped the player
    var focusStopListener: (() -> Unit)? = null

    // PlayerController.pauseWhenZeroVolume's activity check: M4's screen is in split screen or picture-in-picture
    var windowedScreen: () -> Boolean = { false }

    // a drop to volume 0 paused a file that wasn't pushed, so M4's screen exits
    var zeroVolumeListener: (() -> Unit)? = null

    // PlayerControlListener.onPlayerNonInteractive: untouched at night, the file that wasn't pushed stopped at its end,
    // so M4's screen closes
    var asleepListener: (() -> Unit)? = null

    var seekRepeatState = SeekRepeatState()
        private set

    // PlayerController.interactive (row 281), of the screen's controller or, while pushed, the background's
    val isRecentlyTouched: Boolean
        get() = touches.isTouched(seeks.repeat)

    private val touches: RecentlyTouched
        get() = if (isPushed) backgroundTouches else screenTouches

    private val screenBounce = AutoBounce()
    private val backgroundBounce = AutoBounce()

    // PlayerController's mAutoBouncePosition and auto fast flags, of the screen's controller or, while pushed, the
    // background's
    private val autoBounce: AutoBounce
        get() = if (isPushed) backgroundBounce else screenBounce

    private var playlist = Playlist(emptyList())
    private var currentIndex = 0
    private var prepared = false
    private var released = false
    private var preparedFiles = emptyList<String>()

    override var isPreloaded = false
        private set

    override var isStopped = false
        private set

    // PlayerService's controller: M4's screen pushed the open playlist to the background (row 241), until a Stop, a
    // release, M4 opening or preloading a playlist, or M4's screen taking it back
    var isPushed = false
        private set
    private var closedByStop = false
    private var pausedInError = false
    private var asleepStopped = false
    private var loadPending = false
    private var reloadedAfterError: String? = null
    private val cadence = SaveCadence()
    private var tick: Cancelable? = null
    private val seeks = SeekQueue(timers, elapsedRealtime, ::seekForward, ::seekBackward, ::seekRepeatChanged)
    private val focusRules = FocusRules(elapsedRealtime)
    private val remoteStarts = RemoteStarts(elapsedRealtime)
    private val focus = AudioFocus(context, player.applicationLooper, ::focusChanged, ::headphonesUnplugged)
    private val probes = CoroutineScope(SupervisorJob() + Handler(player.applicationLooper).asCoroutineDispatcher())

    // PlayerController.mStreamingServer: the server the playlist was loaded from
    private var loadedServer = ""

    // PlayerController.mLastVolume, which each of K4's controllers starts at 1
    private var lastVolume = 1

    override var playbackSpeed = PlaybackRules.PLAYBACK_SPEED_NORMAL
        private set(value) {
            field = value
            seekRepeatChanged()
        }

    override var url = ""
        private set

    override val fileList: List<String> get() = playlist.urls

    init {
        player.repeatMode = Player.REPEAT_MODE_ALL
        player.addListener(Events())
    }

    override fun open(url: String, files: List<String>) {
        log.v(TAG, "open() url = $url, files = ${files.size}")
        if (released) return
        if (isPushed) backgroundTouches.touch()
        isPushed = false
        val preloaded = isPreloaded
        isPreloaded = false
        if (preloaded && player.playerError == null && PlaybackRules.sameFiles(preparedFiles, files)) {
            playItem(url)
            return
        }
        if (prepared && !preloaded) {
            setPlaybackState()
            this.files.save()
        }
        reloadedAfterError = null
        load(url, files)
        resumePlayer()
    }

    // nothing once a playlist was opened, until a stop, as K4 prepares only with the player closed; the same file and
    // files again keep the prepared player
    override fun prepare(url: String, files: List<String>) {
        log.v(TAG, "prepare() url = $url, files = ${files.size}")
        if (released || (prepared && !isPreloaded && !isStopped)) return
        if (isPreloaded && url == this.url && PlaybackRules.sameFiles(preparedFiles, files)) return
        preparedFiles = files.toList()
        isPreloaded = true
        isPushed = false
        reloadedAfterError = null
        load(url, files)
    }

    // PlayerController.setUrl and preparePlayer on a new player, which starts paused: the playlist from url, then
    // url's start point
    private fun load(url: String, files: List<String>) {
        player.playWhenReady = false
        isStopped = false
        closedByStop = false
        pausedInError = false
        loadPending = true
        playlist = Playlist.startingAt(url, files)
        currentIndex = 0
        this.url = url
        loadedServer = servers?.getActive().orEmpty()
        player.setMediaItems(playlist.urls.map { MediaSources.mediaItem(PlayItem.of(this.files[it], resolve)) })
        player.prepare()
        prepared = true
        seekTo(applyStartPoint(url))
    }

    override fun playItem(url: String): Boolean {
        log.v(TAG, "playItem() url = $url")
        var ready = true
        if (released) return ready
        if (!files[url].deleted) {
            val index = playlist.urls.indexOf(url)
            if (index >= 0 && index != currentIndex) {
                ready = false
                this.url = url
                currentIndex = index
                seekTo(index, applyStartPoint(url))
                playlistChangeListener?.invoke(url)
                updateLastPlayItem()
            }
        }
        resumeInternal()
        autoBounce.reset()
        return ready
    }

    override fun playNext() = playNext(recreate = false)

    // PlayerController.playNext: during a repeat with one type left it stops as at the playlist's end (row 117), and in
    // a bounce folder it may play the previous file instead (row 116)
    private fun playNext(recreate: Boolean, resume: Boolean = true) {
        if (released) return
        if (seeks.repeat && Bounce.stopsWhenOneTypeLeft(playlist, currentIndex, files::get)) {
            log.v(TAG, "playNext() finished because single file type")
            playlistEnded()
            return
        }
        val offset = PlaybackRules.seekForwardOffset(playingDuration, seeks.fast)
        val index = Bounce.nextIndex(playlist, currentIndex, url, files::get, offset)
        if (index == Playlist.PLAYLIST_ENDED) {
            playlistEnded()
            return
        }
        val next = playlist.urls[index]
        if (recreate) {
            reload(next, resume)
            playlistChangeListener?.invoke(next)
        } else {
            val start = applyStartPoint(next)
            url = next
            seekTo(index, start)
        }
        if (PlaybackRules.endsFastRepeat(files[next].duration)) {
            seeks.cancelFast()
            touches.touch()
        }
        autoBounce.reset()
    }

    override fun playPrevious() {
        if (released) return
        val index = playlist.findPrevious(currentIndex, files::get)
        if (index == Playlist.PLAYLIST_ENDED) {
            playlistEnded()
            return
        }
        val previous = playlist.urls[index]
        val start = applyStartPoint(previous)
        url = previous
        seekTo(index, start)
        autoBounce.reset()
    }

    private fun playlistEnded() {
        pauseInternal()
        if (!isPreloaded) endCloser.playlistEnded()
    }

    override fun resume() {
        touches.touch()
        resumePlayer()
    }

    // PlayerService.pushToBackground: the playlist plays on at 1x, started again if paused, as adoptPlayer resumes it
    // once handOffPlayer stopped a repeat and pending seeks and gave up the focus, which is then asked for afresh
    fun push() {
        if (released) return
        screenTouches.reset()
        screenBounce.clear()
        isPushed = true
        lastVolume = 1
        seeks.cancel()
        cancelSpeed()
        focus.unregisterNoisy()
        focus.abandon()
        resumePlayer()
    }

    // PlayerService.handOffBackgroundPlayer: the playing playlist goes back to M4's screen as it is, with a repeat and
    // pending seeks stopped as handOffPlayer, and the media volume set again as adoptPlayer's resume
    fun takeBack() {
        if (released) return
        backgroundTouches.touch()
        isPushed = false
        lastVolume = 1
        seeks.cancel()
        effects.setVolume(mediaVolume())
    }

    // PlayerController.resumePlayer and playInternal, with K4's debug toast when the focus is refused
    private fun resumePlayer() {
        focusRules.clearResume()
        if (released) return
        if (prepared) {
            when (focus.request()) {
                true -> {
                    touches.clear()
                    resumeInternal()
                }
                false -> {
                    if (seeks.repeat) seeks.cancel()
                    focus.showRefused(isPushed)
                }
            }
        }
        updatePosition()
        updateLastPlayItem()
    }

    private fun resumeInternal() {
        if (prepared && !released && focus.request()) {
            isStopped = false
            closedByStop = false
            pausedInError = false
            if (!player.playWhenReady) {
                effects.fadeIn()
            }
            player.playWhenReady = true
            effects.setVolume(mediaVolume())
            player.setPlaybackSpeed(playbackSpeed)
            setPlaybackState()
            focus.registerNoisy()
        }
        files.save()
    }

    // unplugged while a focus loss had paused it, it stays paused when the sound comes back (P4-D51)
    private fun headphonesUnplugged() {
        focusRules.clearResume()
        pause()
    }

    // PlayerController.pausePlayer
    override fun pause() {
        pauseInternal()
        setPlaybackState()
        focus.unregisterNoisy()
    }

    // PlayerFragment.stopPlayer also stops a repeat and the speed
    override fun stop() {
        lastVolume = 1
        cancelSpeed()
        stopPlayer()
        isPushed = false
        closedByStop = true
    }

    // PlayerService.stopBackgroundPlayer, which K4 runs on every start of its screen and as its player closes to the
    // list: the background controller's stopPlayer counts as a touch for the next push, and its pauseInternal resets
    // the background's auto bounce
    fun backgroundStopped() {
        if (released) return
        backgroundTouches.touch()
        backgroundBounce.reset()
    }

    fun screenStarted() {
        if (released) return
        screenTouches.reset()
        screenBounce.clear()
    }

    // PlayerController.stopPlayer, also for a full focus loss: paused, and the focus given up
    private fun stopPlayer() {
        isStopped = true
        focusRules.clearResume()
        pauseInternal()
        setPlaybackState()
        focus.unregisterNoisy()
        focus.abandon()
    }

    // PlayerController.onAudioFocusChange
    private fun focusChanged(change: FocusRules.Change) {
        if (change == FocusRules.Change.GAIN && !released) {
            effects.setVolume(mediaVolume())
        }
        when (focusRules.onChange(change, prepared && player.playWhenReady, !released)) {
            FocusRules.Action.NONE -> {}
            FocusRules.Action.STOP -> {
                stopPlayer()
                focusStopListener?.invoke()
            }
            FocusRules.Action.PAUSE -> {
                pauseInternal()
                setPlaybackState()
            }
            FocusRules.Action.RESUME -> resumePlayer()
        }
    }

    private fun pauseInternal() {
        touches.touch()
        seeks.cancel()
        autoBounce.reset()
        if (prepared && player.playWhenReady) {
            if (player.playerError != null) pausedInError = true
            player.playWhenReady = false
            files.save()
        }
    }

    override fun seekForward() {
        if (released) return
        asleepStopped = false
        if (!seeks.runsOwnSeek) touches.touch()
        resumePlayer()
        if (asleepHolds()) return
        resumeInternal()
        if (!seeks.runsOwnSeek) tapped()
        if (seeks.forward()) {
            val action = PlaybackRules.seekForward(player.currentPosition, player.duration, seeks.fast)
            if (action is SeekAction.PlayNext && seeks.repeat && isAsleep()) {
                files.update(url) { it.copy(position = action.finishedAt, finished = true) }
                stopAsleep()
                return
            }
            seek(action)
        }
    }

    override fun seekBackward() {
        if (released) return
        asleepStopped = false
        if (!seeks.runsOwnSeek) touches.touch()
        resumePlayer()
        if (asleepHolds()) return
        resumeInternal()
        if (!seeks.runsOwnSeek) tapped()
        if (seeks.backward()) {
            seek(PlaybackRules.seekBackward(player.currentPosition, playingDuration))
        }
    }

    // a seek the queue doesn't run itself, touched again past the resume's clear, as K4's seekForward
    private fun tapped() {
        touches.touch()
        autoBounce.reset()
    }

    override fun seekForwardRepeat() {
        if (released) return
        seeks.startForwardRepeat()
        autoBounce.reset()
    }

    override fun seekBackwardRepeat() {
        if (released) return
        seeks.startBackwardRepeat()
        autoBounce.reset()
    }

    override fun cancelSeekRepeat() = seeks.cancelRepeat()

    // PlayerController.toggleSeekRepeatFast(isInteractive = true)
    override fun toggleSeekRepeatFast() {
        touches.touch()
        seeks.toggleFast()
        autoBounce.fastToggled(seeks.fast)
    }

    // PlayerController.startSeekForwardRepeat: the remote's hold starts a forward repeat unless one runs
    override fun startSeekForwardRepeat() {
        if (!seeks.repeat) seekForwardRepeat()
    }

    // PlayerController.setSeekRepeatFast: fast on starts the repeat first, which can end at once, as at the playlist's end
    override fun setSeekRepeatFast(fast: Boolean) {
        if (fast) startSeekForwardRepeat()
        if (seeks.fast != (fast && seeks.repeat)) toggleSeekRepeatFast()
    }

    // PlayerController.markJumpStart and markRestStart, on a remote tap, from the playing file's record
    override fun markJumpStart() {
        remoteStarts.markJumpStart(url, files[url].position)
    }

    override fun markRestStart() {
        val item = files[url]
        remoteStarts.markRestStart(url, item.position, item.finished)
    }

    // PlayerController.rewindToRestStart: stops the repeat and puts the file the resting finger's tap marked back where
    // it was, less before, its finished mark as it was; the url, which the repeat may have left for a later file, or ""
    // when no tap was marked within 10 s
    override fun rewindToRestStart(before: Long): String {
        val start = remoteStarts.takeRestStart(before) ?: return ""
        if (released) return ""
        seeks.cancelPending()
        seeks.cancelRepeat()
        if (start.url == url) seekTo(start.position)
        // written after the seek, whose position update rewrites the record while playing
        files.update(start.url) { it.copy(position = start.position, finished = start.finished) }
        return start.url
    }

    override val isSeekRepeat get() = seeks.repeat

    override val isSeekRepeatFast get() = seeks.fast

    override val isSeekForwardRepeat get() = seeks.isForward

    override fun stepSpeed() {
        if (released) return
        seeks.cancelRepeat()
        setSpeed(PlaybackRules.stepSpeed(playbackSpeed))
    }

    override fun cancelSpeed() {
        if (released) return
        setSpeed(PlaybackRules.PLAYBACK_SPEED_NORMAL)
    }

    // a paused player takes the speed when it resumes
    private fun setSpeed(speed: Float) {
        playbackSpeed = speed
        if (prepared && player.playWhenReady) {
            player.setPlaybackSpeed(speed)
        }
    }

    private fun seekRepeatChanged() {
        val state = SeekRepeatState(seeks.repeat, seeks.isForward, seeks.fast, playbackSpeed)
        if (state == seekRepeatState) return
        seekRepeatState = state
        seekRepeatListener?.invoke(state)
    }

    override fun seek(action: SeekAction) {
        if (released) return
        when (action) {
            SeekAction.None -> {}
            is SeekAction.SeekTo -> when (action.exact) {
                true -> {
                    player.setSeekParameters(SeekParameters.EXACT)
                    seekTo(action.position)
                    player.setSeekParameters(SeekParameters.NEXT_SYNC)
                }
                false -> seekTo(action.position)
            }
            is SeekAction.PlayNext -> {
                files.update(url) { it.copy(position = action.finishedAt, finished = true) }
                playNext()
            }
        }
    }

    override fun jump(swipeDistance: Float, swipeVelocity: Float) {
        if (released) return
        val item = files[url]
        if (item.duration > 0) {
            touches.touch()
            autoBounce.reset()
        }
        val from = remoteStarts.jumpFrom(url, item.position)
        val action = PlaybackRules.jump(from, item.duration, swipeDistance, swipeVelocity, playingDuration)
        if (action is SeekAction.SeekTo) {
            seeks.cancelPending()
        }
        seek(action)
    }

    override fun markFinished() {
        if (released || url.isEmpty()) return
        files.update(url) { it.copy(finished = true) }
    }

    override fun touch() = touches.touch()

    override fun release() {
        if (released) return
        released = true
        isPushed = false
        setPlaybackState()
        player.playWhenReady = false
        effects.release()
        player.release()
        prepared = false
        tick?.cancel()
        tick = null
        probes.cancel()
        seeks.release()
        endCloser.cancel()
        focus.unregisterNoisy()
        focus.abandon()
        files.save()
    }

    // PlayerController.setMediaPlaybackState: every play, pause, stop and track change saves the last played file and
    // starts the save cadence again
    private fun setPlaybackState() {
        updateLastPlayItem()
        cadence.reset()
    }

    private fun updateLastPlayItem() {
        if (url.isNotEmpty()) {
            settings.setLastPlayItem(url)
        }
    }

    private fun seekTo(position: Long) {
        seeks.seekStarted()
        player.seekTo(position)
        updatePosition()
    }

    private fun seekTo(index: Int, position: Long) {
        seeks.fileSeekStarted()
        player.seekTo(index, position)
        updatePosition()
    }

    // PlayerController.calculateStartPosition: where url starts, its finished and error marks cleared on the record
    private fun applyStartPoint(url: String): Long {
        var start = 0L
        val duration = playingDuration
        files.update(url) { item ->
            PlaybackRules.startPoint(item, duration).also { start = it.position }.item
        }
        return start
    }

    override val playingDuration: Long
        get() = when (val duration = player.duration) {
            C.TIME_UNSET -> if (url.isNotEmpty()) files[url].duration else 0L
            else -> duration
        }

    // PlayerController.updatePosition, every second; K4 counts a player as playing while playWhenReady is set,
    // buffering included
    private fun updatePosition() {
        if (prepared && player.playWhenReady && player.playerError == null) {
            seeks.onPositionUpdate()
            val position = player.currentPosition
            val duration = player.duration
            val item = files.update(url) {
                when (duration) {
                    C.TIME_UNSET -> it.copy(position = position)
                    else -> it.copy(position = position, duration = duration, finished = PlaybackRules.finishedAt(position, duration))
                }
            }
            if (cadence.onPositionUpdate()) {
                files.save()
            }
            if (PlaybackRules.isEnding(item.position, item.duration)) {
                files.update(url) { it.copy(finished = true) }
                files.save()
                when {
                    isAsleep() -> stopAsleep()
                    !PlaybackRules.flowsIntoNext(playingDuration, ::isNextVideoReady) -> playNext()
                }
            }
        }
        pauseAtZeroVolume()
        tick?.cancel()
        tick = if (released) null else timers.post(PlaybackRules.UPDATE_POSITION_INTERVAL) { updatePosition() }
    }

    // PlayerController.shouldAutoBounce, whose fast toggles are neither a touch nor a reset
    private fun autoBounces(): Boolean = autoBounce.shouldBounce(
        url = url,
        name = files[url].name,
        repeat = seeks.repeat,
        fast = seeks.fast,
        duration = playingDuration,
        currentPosition = player.currentPosition,
        nextDuration = { Bounce.nextDuration(playlist, currentIndex, files::get) },
        toggleFast = seeks::toggleFast,
        quietMode = quietMode,
    )

    // PlayerController's `nightTimeInteractiveRequired() && !interactive`, read before the stop's pause marks a touch
    private fun isAsleep(): Boolean = asleepCheck() && !isRecentlyTouched

    // the night stop at a file's end: only paused, as K4's pauseInternal, and only the screen's controller has the
    // listener that closes M4's screen
    private fun stopAsleep() {
        log.v(TAG, "stopAsleep() pushed = $isPushed")
        asleepStopped = true
        pauseInternal()
        if (!isPushed) asleepListener?.invoke()
    }

    // the stop holds against the seek that ran into it, as K4's screen controller is released at once; K4's background
    // controller resumes past it and plays the next file, which M4's background doesn't (P5-D47)
    private fun asleepHolds(): Boolean = asleepStopped

    // PlayerController.updatePosition's pauseWhenZeroVolume: every second while pushed or in a windowed screen, the
    // volume turned down to 0 while playing pauses, and the screen's controller exits M4; a volume already 0 when the
    // check began counts as turned down, and one 0 since then doesn't
    private fun pauseAtZeroVolume() {
        if (released || !(isPushed || windowedScreen())) return
        val volume = musicVolume()
        if (volume == 0 && lastVolume != volume && prepared && player.playWhenReady) {
            log.v(TAG, "pauseAtZeroVolume() pushed = $isPushed")
            pause()
            if (!isPushed) zeroVolumeListener?.invoke()
        }
        lastVolume = volume
    }

    // PlayerController.isNextVideoReady: whether the player's own repeat can carry on into the next file. As in K4, it
    // applies the next file's start point even when the answer is already no, which clears its finished and error marks
    private fun isNextVideoReady(): Boolean {
        val urls = playlist.urls
        if (urls.isEmpty()) return false
        val index = if (currentIndex >= urls.size - 1) 0 else currentIndex + 1
        if (index == currentIndex) return false
        val next = files[urls[index]]
        var ready = !next.deleted && !next.finished
        if (applyStartPoint(next.url) != 0L) {
            ready = false
        }
        return ready
    }

    // PlayerController.checkPlaylistChange: the player moved to another file, by its own repeat or by a seek to it; the
    // bounce position worked out for the file it left goes too, where K4 keeps it (P5-D71)
    private fun checkPlaylistChange() {
        val index = player.currentMediaItemIndex
        if (released || !prepared || index == currentIndex || index !in playlist.urls.indices) return
        currentIndex = index
        url = playlist.urls[index]
        updateLastPlayItem()
        files.update(url) { it.copy(finished = false) }
        seekTo(applyStartPoint(url))
        touches.clear()
        autoBounce.reset()
        setPlaybackState()
        playlistChangeListener?.invoke(url)
    }

    // PlayerController's new player for url: it plays, unless the playlist is only preloaded (P3-D118) or a pause, an
    // unplug or a focus loss paused it while it held an error or while it loaded, which keeps it paused through the
    // files that error and are skipped after it, and stopped if it was (P4-D100)
    private fun reload(url: String, resume: Boolean) {
        val stopped = isStopped
        load(url, playlist.urls)
        when {
            isPreloaded -> updateLastPlayItem()
            resume -> resumeInternal()
            else -> {
                isStopped = stopped
                pausedInError = true
                updateLastPlayItem()
            }
        }
    }

    // PlayerController.recoverStreamingServer: the servers probed again; if the player still holds the error and another
    // server answers now than the one it loaded from, or it moved to another file meanwhile, the file it is on loads
    // again at its saved position, else the plain error skip. A load or a Stop meanwhile wins, and a preloaded playlist
    // stays paused, as recoverPlayerError's (P3-D118, P4-D97); one paused during the probe stays paused (P4-D100)
    private fun recoverStreamingServer(error: PlaybackException, servers: StreamingServer) {
        val url = url
        log.v(TAG, "recoverStreamingServer()")
        probes.launch {
            val server = try {
                servers.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.logException(TAG, e)
                loadedServer
            }
            if (released || !prepared || closedByStop || player.playerError == null) return@launch
            val current = this@PlayerEngine.url
            val resume = !pausedInError
            if (current == url && server == loadedServer) {
                recoverPlayerError(error, resume)
                return@launch
            }
            log.v(TAG, "recoverStreamingServer() loads again")
            reload(current, resume)
            playlistChangeListener?.invoke(current)
        }
    }

    // PlayerController.recoverPlayerError
    private fun recoverPlayerError(error: PlaybackException, resume: Boolean) {
        val duration = playingDuration
        files.update(url) { PlaybackRules.afterError(it, duration) }
        files.save()
        log.w(TAG, "onPlayerError()", error)
        if (error.errorCode != PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
            log.logException(TAG, error)
        }
        playNext(recreate = true, resume = resume)
    }

    private fun retriesLoad(error: PlaybackException): Boolean =
        loadPending && reloadedAfterError != url &&
            (error as? ExoPlaybackException)?.type == ExoPlaybackException.TYPE_UNEXPECTED

    private fun reloadAfterError(error: PlaybackException) {
        val current = url
        log.w(TAG, "onPlayerError() loads again", error)
        log.logException(TAG, error)
        reloadedAfterError = current
        reload(current, player.playWhenReady)
        playlistChangeListener?.invoke(current)
    }

    private inner class Events : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = updatePosition()

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            checkPlaylistChange()
            seeks.onPositionDiscontinuity()
        }

        override fun onTracksChanged(tracks: Tracks) {
            seeks.onTracksChanged()
            checkPlaylistChange()
        }

        // PlayerController.schedulePendingSeek
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY && prepared && !released) {
                loadPending = false
                reloadedAfterError = null
                seeks.dropScheduled()
                when (autoBounces()) {
                    true -> {
                        log.v(TAG, "autoBounce() playNext")
                        playNext()
                    }
                    false -> seeks.onReady()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (prepared && !released && !closedByStop) {
                val servers = servers
                if (retriesLoad(error)) {
                    reloadAfterError(error)
                } else if (servers != null && FolderUrls.isStreamingLink(url) && error.errorCode in NETWORK_ERRORS) {
                    recoverStreamingServer(error, servers)
                } else {
                    recoverPlayerError(error, !pausedInError)
                }
            }
        }
    }

    companion object {
        private const val TAG = "PlayerEngine"

        // PlayerController.isNetworkError
        private val NETWORK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
    }
}
