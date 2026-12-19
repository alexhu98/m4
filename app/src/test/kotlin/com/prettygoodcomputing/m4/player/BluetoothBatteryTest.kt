package com.prettygoodcomputing.m4.player

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.playback.BluetoothPlayGuard
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Row 412: the info clock shows the Bluetooth device's battery level before the phone's, "(60%)  85% 9:41", from
 * Android's battery level broadcasts to the service's Bluetooth watch and the paired devices' levels when it starts.
 */
@RunWith(RobolectricTestRunner::class)
class BluetoothBatteryTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private val buds = adapter.getRemoteDevice("00:11:22:33:AA:BB")
    private val watch = adapter.getRemoteDevice("00:11:22:33:CC:DD")
    private val battery = BluetoothBattery()
    private val clock = InfoClock(context, battery::level)
    private var seeded = mapOf<BluetoothDevice, Int>()
    private val bluetoothWatch = BluetoothWatch(BluetoothPlayGuard { 0L }, battery) { seeded.getValue(it) }

    @Before
    fun grantBluetooth() {
        shadowOf(context).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    }

    @After
    fun release() {
        runCatching { bluetoothWatch.unregister(context) }
    }

    private fun clockText() = clock.text(85, "9:41")

    private fun send(intent: Intent) {
        context.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun level(device: BluetoothDevice, level: Int) = send(
        Intent(BluetoothWatch.ACTION_BATTERY_LEVEL_CHANGED)
            .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
            .putExtra(BluetoothWatch.EXTRA_BATTERY_LEVEL, level),
    )

    private fun disconnect(device: BluetoothDevice?) = send(
        Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED).apply { device?.let { putExtra(BluetoothDevice.EXTRA_DEVICE, it) } },
    )

    @Test
    @Covers(412)
    fun theClockShowsTheReportingDevicesLevelInBracketsBeforeThePhonesBattery() {
        bluetoothWatch.register(context)
        assertEquals("85% 9:41", clockText())

        level(buds, 60)
        assertEquals("(60%)  85% 9:41", clockText())

        level(buds, 55)
        assertEquals("(55%)  85% 9:41", clockText())
    }

    @Test
    @Covers(412)
    fun theLatestDeviceToReportWinsAndItsDisconnectGivesTheClockBackToTheOther() {
        bluetoothWatch.register(context)
        level(buds, 60)
        level(watch, 90)
        assertEquals("(90%)  85% 9:41", clockText())

        disconnect(watch)
        assertEquals("(60%)  85% 9:41", clockText())

        disconnect(buds)
        assertEquals("85% 9:41", clockText())
    }

    @Test
    @Covers(412)
    fun aDisconnectKeepsADeviceWhoseLevelStillReadsWithoutGivingItTheClock() {
        bluetoothWatch.register(context)
        level(buds, 60)
        level(watch, 90)
        seeded = mapOf(buds to 60, watch to -1)

        disconnect(buds)
        assertEquals("(90%)  85% 9:41", clockText())

        disconnect(watch)
        assertEquals("(60%)  85% 9:41", clockText())
    }

    @Test
    @Covers(412)
    fun anUnknownLevelDropsTheDeviceAndADisconnectWithNoDeviceChangesNothing() {
        bluetoothWatch.register(context)
        level(buds, 60)
        disconnect(null)
        assertEquals("(60%)  85% 9:41", clockText())

        level(buds, -1)
        assertEquals("85% 9:41", clockText())

        level(buds, 40)
        level(buds, -100)
        assertEquals("85% 9:41", clockText())
    }

    @Test
    @Covers(412)
    fun eachServiceStartsFromThePairedDevicesLevelsAndItsEndClearsThem() {
        shadowOf(adapter).setBondedDevices(setOf(buds, watch))
        seeded = mapOf(buds to 70, watch to -1)
        battery.report("00:11:22:33:EE:FF", 20)

        bluetoothWatch.register(context)
        assertEquals("(70%)  85% 9:41", clockText())

        bluetoothWatch.unregister(context)
        assertEquals("85% 9:41", clockText())
        level(buds, 60)
        assertEquals("85% 9:41", clockText())
    }

    @Test
    @Covers(412)
    fun aPairedDeviceWhoseLevelCantBeReadShowsNothingUntilItReports() {
        shadowOf(adapter).setBondedDevices(setOf(buds))
        val blocked = BluetoothWatch(BluetoothPlayGuard { 0L }, battery) { throw NoSuchMethodException("getBatteryLevel") }

        blocked.register(context)
        try {
            assertEquals("85% 9:41", clockText())
            level(buds, 60)
            assertEquals("(60%)  85% 9:41", clockText())
        } finally {
            blocked.unregister(context)
        }
    }
}
