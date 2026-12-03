package com.prettygoodcomputing.m4.core

import com.prettygoodcomputing.m4.core.StartupPermissions.BLUETOOTH_CONNECT
import com.prettygoodcomputing.m4.core.StartupPermissions.POST_NOTIFICATIONS
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Test

@Covers(300)
class StartupPermissionsTest {

    @Test
    fun nothingToAskBeforeAndroid12() {
        assertEquals(emptyList<String>(), StartupPermissions.toRequest(30) { false })
    }

    @Test
    fun bluetoothFromAndroid12() {
        assertEquals(listOf(BLUETOOTH_CONNECT), StartupPermissions.toRequest(31) { false })
    }

    @Test
    fun bluetoothAndNotificationsFromAndroid13() {
        assertEquals(listOf(BLUETOOTH_CONNECT, POST_NOTIFICATIONS), StartupPermissions.toRequest(36) { false })
    }

    @Test
    fun grantedPermissionsAreNotAskedAgain() {
        assertEquals(listOf(POST_NOTIFICATIONS), StartupPermissions.toRequest(36) { it == BLUETOOTH_CONNECT })
    }
}
