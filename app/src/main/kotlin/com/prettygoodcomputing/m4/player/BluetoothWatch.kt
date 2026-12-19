package com.prettygoodcomputing.m4.player

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard

/**
 * PlayerService.registerBluetoothBroadcastReceiver: tells the guard when a Bluetooth device connects or disconnects.
 * As K4, PlaybackService registers it in its onCreate and unregisters it in its onDestroy, so a connect while M4's
 * service doesn't run is never seen (P4-D06), and the guard starts over with each service, as K4's field does, so a
 * disconnect missed meanwhile leaves no connect behind. The ACL broadcasts come from the Bluetooth process, so the
 * receiver is exported; only the system may send them.
 *
 * It also keeps the devices' battery levels for the info clock (row 412) from Android's battery level broadcast, a
 * system API read by its names, and starts them over with each service from the paired devices' current levels,
 * read through the system API's getBatteryLevel, which gives -1 for a device that isn't connected.
 */
class BluetoothWatch(
    private val guard: BluetoothPlayGuard,
    private val battery: BluetoothBattery,
    private val batteryLevel: (BluetoothDevice) -> Int = ::systemBatteryLevel,
) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> guard.onConnected()
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                guard.onDisconnected()
                intent.device()?.let { device ->
                    if (runCatching { batteryLevel(device) }.getOrDefault(-1) !in 0..100) battery.disconnected(device.address)
                }
            }
            ACTION_BATTERY_LEVEL_CHANGED ->
                intent.device()?.let { battery.report(it.address, intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)) }
        }
    }

    fun register(context: Context) {
        guard.onDisconnected()
        battery.clear()
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
        }
        ContextCompat.registerReceiver(context, this, filter, ContextCompat.RECEIVER_EXPORTED)
        pairedDevices(context).forEach { device ->
            runCatching { batteryLevel(device) }.onSuccess { battery.report(device.address, it) }
        }
    }

    fun unregister(context: Context) {
        context.unregisterReceiver(this)
        battery.clear()
    }

    private fun Intent.device(): BluetoothDevice? =
        IntentCompat.getParcelableExtra(this, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)

    @SuppressLint("MissingPermission")
    private fun pairedDevices(context: Context): Set<BluetoothDevice> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            return emptySet()
        }
        return runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices }.getOrNull().orEmpty()
    }

    companion object {
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        private fun systemBatteryLevel(device: BluetoothDevice): Int =
            BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(device) as Int
    }
}
