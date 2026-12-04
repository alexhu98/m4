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
 * K4 registers it when its service starts with the app, so M4 registers it with the app, not with its service, which
 * runs only while the player is open. The ACL broadcasts come from the Bluetooth process, so the receiver is exported;
 * only the system may send them.
 */
object BluetoothWatch {
    fun register(context: Context, guard: BluetoothPlayGuard) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> guard.onConnected()
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> guard.onDisconnected()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }
}
