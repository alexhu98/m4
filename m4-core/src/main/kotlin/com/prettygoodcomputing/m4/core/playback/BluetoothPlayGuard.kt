package com.prettygoodcomputing.m4.core.playback

/**
 * K4's Bluetooth play guard (PlayerService.onPlay): Play from outside M4 is ignored for 120 s after a Bluetooth device
 * connects, so a car or headset that sends Play on connecting doesn't start a video. A disconnect lifts it. As in K4,
 * the last connect time starts at 0, so the guard also holds in the first 120 s of elapsed time since boot.
 */
class BluetoothPlayGuard(private val elapsedRealtime: () -> Long) {
    @Volatile
    private var lastConnectedTime = 0L

    fun onConnected() {
        lastConnectedTime = elapsedRealtime()
    }

    fun onDisconnected() {
        lastConnectedTime = 0L
    }

    fun blocksPlay(): Boolean = elapsedRealtime() - lastConnectedTime < CONNECTION_AND_PLAY_MIN_TIME

    companion object {
        // PlayerService.BLUETOOTH_CONNECTION_AND_PLAY_MIN_TIME
        const val CONNECTION_AND_PLAY_MIN_TIME = 120_000L
    }
}
