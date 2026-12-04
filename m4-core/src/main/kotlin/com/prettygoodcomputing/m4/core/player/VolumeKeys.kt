package com.prettygoodcomputing.m4.core.player

enum class VolumeKey { UP, DOWN }

/** What a volume key asks of the player; the volume bar shows after every one. */
enum class VolumeKeyAction { RESUME, RAISE, LOWER, PAUSE, CLOSE_TO_LIST }

/**
 * PlayerFragment.onKeyDown: volume up resumes a paused player and raises a playing one's volume; volume down lowers it,
 * and at 0 pauses a playing player or stops and closes a paused one to the file list. Playing is K4's isPlaying
 * (playWhenReady); volume is the music stream's.
 */
object VolumeKeys {
    fun action(key: VolumeKey, playing: Boolean, volume: Int): VolumeKeyAction = when (key) {
        VolumeKey.UP -> if (playing) VolumeKeyAction.RAISE else VolumeKeyAction.RESUME
        VolumeKey.DOWN -> when {
            volume > 0 -> VolumeKeyAction.LOWER
            playing -> VolumeKeyAction.PAUSE
            else -> VolumeKeyAction.CLOSE_TO_LIST
        }
    }
}

/**
 * PlayerFragment.showVolumeBar and updateProgress: a show keeps the volume it was given, and the 1 s tick hides the bar
 * once more than 5 s have passed since the last show. Hidden until first shown.
 */
class VolumeBarTimer(private val now: () -> Long) {
    private var shownAt = 0L

    var isShown = false
        private set

    var progress = 0
        private set

    var max = 0
        private set

    fun show(volume: Int, maxVolume: Int) {
        shownAt = now()
        progress = volume
        max = maxVolume
        isShown = true
    }

    fun tick() {
        if (now() - shownAt > SHOW_TIME) isShown = false
    }

    companion object {
        // PlayerFragment.VOLUME_BAR_SHOW_TIME
        const val SHOW_TIME = 5_000L
    }
}
