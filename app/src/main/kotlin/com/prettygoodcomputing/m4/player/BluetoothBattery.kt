package com.prettygoodcomputing.m4.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * The Bluetooth devices' battery levels for the info clock (row 412): each device's latest report, by address. The
 * clock shows the level of the device that reported last among those still here; a level outside 0..100 (Android's
 * -1 for unknown, -100 for Bluetooth off) or a disconnect that leaves it no level drops the device. Each change of the
 * level shown counts up changes, which the player screen follows to redraw a shown clock at once (P7-D57).
 */
class BluetoothBattery {
    private val levels = LinkedHashMap<String, Int>()

    var changes by mutableIntStateOf(0)
        private set

    @Synchronized
    fun report(address: String, level: Int) = change {
        levels.remove(address)
        if (level in 0..100) levels[address] = level
    }

    @Synchronized
    fun disconnected(address: String) = change { levels.remove(address) }

    @Synchronized
    fun clear() = change { levels.clear() }

    @Synchronized
    fun level(): Int? = levels.values.lastOrNull()

    private inline fun change(update: () -> Unit) {
        val shown = level()
        update()
        if (level() != shown) changes++
    }
}
