package com.prettygoodcomputing.m4.remote

import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry

/** Shell commands on the device under test, run as the shell user, and waiting for what they show. */
object DeviceShell {

    // RFC 5737's documentation range, which no network routes
    const val UNREACHABLE_ADDRESS = "192.0.2.1:8765"

    fun run(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    }

    fun markFullScreenHintSeen() {
        if (systemUiLoadedHint) return
        run("settings put secure $FULL_SCREEN_HINT confirmed")
        val seen = run("settings get secure $FULL_SCREEN_HINT").trim()
        check(seen == "confirmed") { "Android's full-screen hint not marked seen: $seen" }
        waitForSystemUiToLoadSettings()
        systemUiLoadedHint = true
    }

    private fun waitForSystemUiToLoadSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || run("getprop ro.boot.qemu").trim() != "1") return
        val found = run("settings get secure $PRIVATE_NOTIFICATIONS").trim()
        val allowed = found !in listOf("null", "", "0")
        try {
            run("settings put secure $PRIVATE_NOTIFICATIONS ${if (allowed) "0" else "1"}")
            waitForSystemUiToAllowPrivateNotifications(!allowed)
        } finally {
            run(if (found in listOf("null", "")) "settings delete secure $PRIVATE_NOTIFICATIONS" else "settings put secure $PRIVATE_NOTIFICATIONS $found")
        }
        waitForSystemUiToAllowPrivateNotifications(allowed)
    }

    private fun waitForSystemUiToAllowPrivateNotifications(allowed: Boolean) {
        var seen = ""
        waitFor("System UI to load its settings, private notifications $allowed", SYSTEM_UI_TIMEOUT_MILLIS, { seen }) {
            seen = privateNotificationsInSystemUi()
            "{0=$allowed" in seen
        }
    }

    private fun privateNotificationsInSystemUi(): String =
        run("dumpsys activity service $SYSTEM_UI_SERVICE $PRIVATE_NOTIFICATIONS_DUMP").let { dump ->
            dump.lines().firstOrNull { it.trim().startsWith(PRIVATE_NOTIFICATIONS_DUMP_LINE) }?.trim() ?: "not in the dump: ${dump.take(300)}"
        }

    private const val FULL_SCREEN_HINT = "immersive_mode_confirmations"
    private const val PRIVATE_NOTIFICATIONS = "lock_screen_allow_private_notifications"
    private const val SYSTEM_UI_SERVICE = "com.android.systemui/.SystemUIService"
    private const val PRIVATE_NOTIFICATIONS_DUMP = "NotificationLockscreenUserManagerImpl"
    private const val PRIVATE_NOTIFICATIONS_DUMP_LINE = "mUsersUsersAllowingPrivateNotifications="
    private const val SYSTEM_UI_TIMEOUT_MILLIS = 20000L
    private var systemUiLoadedHint = false

    fun waitFor(what: String, timeoutMillis: Long = 10000L, state: () -> String = { "" }, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMillis
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "timed out waiting for $what ${state()}".trim() }
            Thread.sleep(200)
        }
    }

    // the apps listening now, not the earlier registrations listed below them; "active" before Android 10, "open event" since
    fun activeSensorConnections(): String {
        val dump = run("dumpsys sensorservice")
        val start = Regex("(active|open event) connections").find(dump)?.range?.first
        checkNotNull(start) { "no connections in dumpsys sensorservice" }
        return dump.substring(start).substringBefore("direct connections").substringBefore("Previous Registrations")
    }

    // the indented lines under every heading of that name in a dump: dumpsys wifi has two "Locks held:", the first empty
    fun section(dump: String, heading: String): List<String> {
        val lines = dump.lines()
        return lines.indices.filter { lines[it].trimStart().startsWith(heading) }.flatMap { start ->
            lines.drop(start + 1).takeWhile { it.isNotBlank() && it.first().isWhitespace() }
        }
    }
}
