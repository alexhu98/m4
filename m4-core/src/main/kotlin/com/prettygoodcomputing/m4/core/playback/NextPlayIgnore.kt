package com.prettygoodcomputing.m4.core.playback

/**
 * MainActivity.mIgnoreNextOnPlay: once M4's screen took an item a car picked to play, the next Play or Pause from outside
 * M4 is ignored if it comes within 2 s, as a car sends Play after its pick, which would otherwise toggle the file that
 * just started, or play the list's selection over it. Only the first one counts, ignored or not.
 */
class NextPlayIgnore(private val elapsedRealtime: () -> Long) {
    private var pickedAt = 0L

    fun picked() {
        pickedAt = elapsedRealtime()
    }

    fun ignoresPlay(): Boolean {
        val ignores = pickedAt > 0 && elapsedRealtime() - pickedAt < TIME_IGNORE_NEXT_ON_PLAY
        pickedAt = 0L
        return ignores
    }

    companion object {
        // MainActivity.TIME_IGNORE_NEXT_ON_PLAY
        const val TIME_IGNORE_NEXT_ON_PLAY = 2_000L
    }
}
