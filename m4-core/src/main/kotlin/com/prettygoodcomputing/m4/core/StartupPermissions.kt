package com.prettygoodcomputing.m4.core

object StartupPermissions {
    const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

    private const val ANDROID_12 = 31
    private const val ANDROID_13 = 33

    fun toRequest(sdkInt: Int, isGranted: (String) -> Boolean): List<String> =
        buildList {
            if (sdkInt >= ANDROID_12) add(BLUETOOTH_CONNECT)
            if (sdkInt >= ANDROID_13) add(POST_NOTIFICATIONS)
        }.filterNot(isGranted)
}
