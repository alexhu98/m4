package com.prettygoodcomputing.m4.remote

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
        run("settings put secure $FULL_SCREEN_HINT confirmed")
        val seen = run("settings get secure $FULL_SCREEN_HINT").trim()
        check(seen == "confirmed") { "Android's full-screen hint not marked seen: $seen" }
    }

    private const val FULL_SCREEN_HINT = "immersive_mode_confirmations"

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
