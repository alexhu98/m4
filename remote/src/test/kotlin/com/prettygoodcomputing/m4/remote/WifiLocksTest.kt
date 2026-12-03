package com.prettygoodcomputing.m4.remote

import android.Manifest
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class WifiLocksTest {

    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun holdAcquiresAndReleasesEveryLock() {
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        assertTrue(Manifest.permission.WAKE_LOCK in permissions.orEmpty())
        val wifiLocks = WifiLocks(app)
        assertEquals(listOf(false, false), wifiLocks.locks.map { it.isHeld })
        wifiLocks.hold(true)
        wifiLocks.hold(true)
        assertEquals(listOf(true, true), wifiLocks.locks.map { it.isHeld })
        wifiLocks.hold(false)
        assertEquals(listOf(false, false), wifiLocks.locks.map { it.isHeld })
        wifiLocks.hold(false)
        assertEquals(listOf(false, false), wifiLocks.locks.map { it.isHeld })
    }

    @Suppress("DEPRECATION")
    @Test
    fun lowLatencyFromAndroid10HighPerformanceAlways() {
        assertEquals(listOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF), WifiLocks.getLockModes(28))
        assertEquals(listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WifiManager.WIFI_MODE_FULL_HIGH_PERF), WifiLocks.getLockModes(29))
        assertEquals(listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WifiManager.WIFI_MODE_FULL_HIGH_PERF), WifiLocks.getLockModes(36))
    }
}
