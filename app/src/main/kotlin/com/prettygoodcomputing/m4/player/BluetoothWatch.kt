package com.prettygoodcomputing.m4.player

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard

/**
 * PlayerService.registerBluetoothBroadcastReceiver: tells the guard when a Bluetooth device connects or disconnects.
 * As K4, PlaybackService registers it in its onCreate and unregisters it in its onDestroy, so a connect while M4's
 * service doesn't run is never seen (P4-D06), and the guard starts over with each service, as K4's field does, so a
 * disconnect missed meanwhile leaves no connect behind. The ACL broadcasts come from the Bluetooth process, so the
 * receiver is exported; only the system may send them.
 */
class BluetoothWatch(private val guard: BluetoothPlayGuard) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> guard.onConnected()
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> guard.onDisconnected()
        }
    }

    fun register(context: Context) {
        guard.onDisconnected()
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, this, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun unregister(context: Context) {
        context.unregisterReceiver(this)
    }
}
