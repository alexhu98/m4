package com.prettygoodcomputing.m4.player

/**
 * The Bluetooth devices' battery levels for the info clock (row 412): each device's latest report, by address. The
 * clock shows the level of the device that reported last among those still here; a level outside 0..100 (Android's
 * -1 for unknown, -100 for Bluetooth off) or a disconnect that leaves it no level drops the device.
 */
class BluetoothBattery {
    private val levels = LinkedHashMap<String, Int>()

    @Synchronized
    fun report(address: String, level: Int) {
        levels.remove(address)
        if (level in 0..100) levels[address] = level
    }

    @Synchronized
    fun disconnected(address: String) {
        levels.remove(address)
    }

    @Synchronized
    fun clear() = levels.clear()

    @Synchronized
    fun level(): Int? = levels.values.lastOrNull()
}
