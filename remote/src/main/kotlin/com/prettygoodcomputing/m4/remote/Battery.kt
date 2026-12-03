package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

fun Context.batteryPercent(): Int {
    val percent = getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
    if (percent in 1..100) return percent
    val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) level * 100 / scale else 0
}
