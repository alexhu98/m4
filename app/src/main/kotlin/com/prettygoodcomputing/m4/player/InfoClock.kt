package com.prettygoodcomputing.m4.player

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PlayerFragment.updateClock's text: the battery's percent and the time, "85% 9:41", after a Bluetooth device's level
 * in square brackets while one reports, "[60%] 85% 9:41" (row 412, P7-D04).
 */
class InfoClock(
    context: Context,
    private val bluetoothLevel: () -> Int? = { M4Application.bluetoothBattery.level() },
) : () -> String {
    private val context = context.applicationContext

    override fun invoke(): String {
        val time = SimpleDateFormat("h:mm", Locale.ROOT).format(Date())
        return text(context.batteryPercent(), time)
    }

    internal fun text(batteryPercent: Int, time: String): String {
        val clock = context.getString(R.string.info_clock_text, batteryPercent, time)
        val bluetooth = bluetoothLevel() ?: return clock
        return context.getString(R.string.info_clock_bluetooth_text, bluetooth, clock)
    }
}

// K4's remote-protocol Battery.kt, as M4 Remote's copy: the capacity, else the last battery broadcast's level
private fun Context.batteryPercent(): Int {
    val percent = getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
    if (percent in 1..100) return percent
    val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) level * 100 / scale else 0
}
