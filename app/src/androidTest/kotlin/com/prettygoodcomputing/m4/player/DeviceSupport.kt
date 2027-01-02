package com.prettygoodcomputing.m4.player

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.session.MediaSession
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.library.FileItem
import java.io.File
import org.junit.Assert.assertEquals

/**
 * What the emulator tests share: the permissions granted, Android's full-screen hint marked seen and its notification
 * rate limit lifted before a case, local clips with their records, the main thread, waits, the system bars, and the
 * service's state.
 */
class DeviceSupport {
    val instrumentation = InstrumentationRegistry.getInstrumentation()!!
    val context = instrumentation.targetContext!!
    private val clips = File(context.filesDir, "test-clips")

    // granted first, so no prompt covers MainActivity while the service goes to the foreground
    fun grantPermissions() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
    }

    fun markFullScreenHintSeen() {
        if (systemUiLoadedHint) return
        shell("settings put secure $FULL_SCREEN_HINT confirmed")
        val seen = shell("settings get secure $FULL_SCREEN_HINT").trim()
        assertEquals("Android's full-screen hint marked seen", "confirmed", seen)
        waitForSystemUiToLoadSettings()
        systemUiLoadedHint = true
    }

    private fun waitForSystemUiToLoadSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || shell("getprop ro.boot.qemu").trim() != "1") return
        val found = shell("settings get secure $PRIVATE_NOTIFICATIONS").trim()
        val allowed = found !in listOf("null", "", "0")
        try {
            shell("settings put secure $PRIVATE_NOTIFICATIONS ${if (allowed) "0" else "1"}")
            waitForSystemUiToAllowPrivateNotifications(!allowed)
        } finally {
            shell(if (found in listOf("null", "")) "settings delete secure $PRIVATE_NOTIFICATIONS" else "settings put secure $PRIVATE_NOTIFICATIONS $found")
        }
        waitForSystemUiToAllowPrivateNotifications(allowed)
    }

    private fun waitForSystemUiToAllowPrivateNotifications(allowed: Boolean) {
        var seen = ""
        waitFor("System UI to load its settings, private notifications $allowed", { seen }) {
            seen = privateNotificationsInSystemUi()
            "{0=$allowed" in seen
        }
    }

    private fun privateNotificationsInSystemUi(): String =
        shell("dumpsys activity service $SYSTEM_UI_SERVICE $PRIVATE_NOTIFICATIONS_DUMP").let { dump ->
            dump.lines().firstOrNull { it.trim().startsWith(PRIVATE_NOTIFICATIONS_DUMP_LINE) }?.trim() ?: "not in the dump: ${dump.take(300)}"
        }

    private var notificationRateLimit: String? = null

    fun liftNotificationRateLimit() {
        notificationRateLimit = shell("settings get global $NOTIFICATION_RATE_LIMIT").trim()
        shell("settings put global $NOTIFICATION_RATE_LIMIT $LIFTED_NOTIFICATION_RATE")
        val limit = shell("settings get global $NOTIFICATION_RATE_LIMIT").trim()
        assertEquals("Android's notification rate limit lifted", LIFTED_NOTIFICATION_RATE, limit)
    }

    fun putBackNotificationRateLimit() {
        val found = (notificationRateLimit ?: return).takeUnless { it in listOf("null", "", LIFTED_NOTIFICATION_RATE) }
        shell("settings put global $NOTIFICATION_RATE_LIMIT ${found ?: DEFAULT_NOTIFICATION_RATE}")
        if (found != null) return
        waitFor("Android's own notification rate limit", { "at ${notificationRate()}" }) {
            notificationRate() == DEFAULT_NOTIFICATION_RATE.toFloat()
        }
        shell("settings delete global $NOTIFICATION_RATE_LIMIT")
    }

    private fun notificationRate(): Float? = shell("dumpsys notification").lines()
        .firstOrNull { it.trim().startsWith(NOTIFICATION_RATE_DUMP) }?.substringAfter("=")?.toFloatOrNull()

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    fun stopServiceAndDeleteClips() {
        try {
            if (serviceRunning()) {
                onMain { PlaybackService.stopLater() }
                waitFor("the service's own stop") { !serviceRunning() }
            }
        } finally {
            context.stopService(Intent(context, PlaybackService::class.java))
            clips.deleteRecursively()
        }
    }

    // the clip copied from the test assets, with a fresh record
    fun clip(asset: String, name: String, record: (String) -> FileItem = ::FileItem): String {
        clips.mkdirs()
        val file = File(clips, name)
        instrumentation.context.assets.open("clips/$asset").use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString().also { M4Application.fileItems.update(record(it)) }
    }

    fun <T> onMain(read: () -> T): T {
        var value: T? = null
        instrumentation.runOnMainSync { value = read() }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    fun waitFor(what: String, state: () -> String = { "" }, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!onMain(condition)) {
            if (SystemClock.elapsedRealtime() >= end) throw AssertionError("timed out waiting for $what ${onMain(state)}")
            SystemClock.sleep(100)
        }
    }

    // below Android 11, WindowInsetsCompat can't tell a hidden status bar from the root insets, so the window's
    // windowFullscreen flag and the decor's flag from the insets controller; read on the main thread
    @Suppress("DEPRECATION")
    fun statusBarShown(activity: Activity): Boolean {
        val window = activity.window
        if (Build.VERSION.SDK_INT < 30) {
            return window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN == 0 &&
                window.decorView.windowSystemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN == 0
        }
        return ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars()) != false
    }

    @Suppress("DEPRECATION")
    fun navigationBarShown(activity: Activity): Boolean {
        val decor = activity.window.decorView
        if (Build.VERSION.SDK_INT < 30) return decor.windowSystemUiVisibility and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION == 0
        return ViewCompat.getRootWindowInsets(decor)?.isVisible(WindowInsetsCompat.Type.navigationBars()) != false
    }

    // started and not stopped since: once M4's session has played, SystemUI's media resumption binds the exported
    // service, and that binding can keep a stopped service alive with no notification
    fun serviceRunning(): Boolean = playbackService()?.started == true

    fun serviceAlive(): Boolean = playbackService() != null

    fun serviceBound(): Boolean = playbackService()?.let { !it.started } == true

    fun serviceInForeground(): Boolean = playbackService()?.foreground == true

    // when the running service was started, which tells one service from the next
    fun serviceActiveSince(): Long? = playbackService()?.activeSince

    @Suppress("DEPRECATION") // still lists the caller's own services
    private fun playbackService(): ActivityManager.RunningServiceInfo? =
        context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .firstOrNull { it.service.className == PlaybackService::class.java.name }

    // the platform session's token, from the media notification Media3 posts while M4 plays
    fun platformToken(): MediaSession.Token? = playingNotification()?.let {
        @Suppress("DEPRECATION")
        it.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
    }

    fun waitForRotationToSettle() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val end = SystemClock.elapsedRealtime() + TIMEOUT_MS
        var settledSince: Long? = null
        while (true) {
            val display = shell("dumpsys window displays")
            val now = SystemClock.elapsedRealtime()
            val settled = INSETS_STATE_CONTROLLER in display && ASYNC_ROTATION !in display
            settledSince = if (settled) settledSince ?: now else null
            if (settledSince != null && now - settledSince >= ROTATION_SETTLED_MS) return
            if (now >= end) {
                throw AssertionError("timed out waiting for the last rotation to settle: ${display.substringAfter(ASYNC_ROTATION).take(500)}")
            }
            SystemClock.sleep(100)
        }
    }

    fun waitForTouchesToReach(window: String, x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val end = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (windowTakingTouchAt(x, y)?.endsWith(" $window") != true) {
            if (SystemClock.elapsedRealtime() >= end) {
                throw AssertionError(
                    "timed out waiting for $window to take a touch at ($x, $y): ${inputDispatcherState()}; " +
                        "window manager: ${windowInsetsState()}",
                )
            }
            SystemClock.sleep(100)
        }
    }

    fun windowInsetsState(): String {
        val display = shell("dumpsys window displays").lines()
        val focus = display.filter { WINDOW_FOCUS.containsMatchIn(it) }.map { it.trim() }
        var part = ""
        var barProvider = false
        val insets = display.dropWhile { it.trim() != INSETS_STATE_CONTROLLER }.takeWhile { !it.startsWith("  DisplayWindowSettings") }
            .map { it.trim() }
            .filter { line ->
                if (line.isEmpty()) part = "" else INSETS_PARTS.firstOrNull { line.endsWith(it) }?.let { part = it }
                if (line.startsWith("mSource=")) barProvider = BAR_TYPE.containsMatchIn(line)
                INSETS_PARTS.any { line.endsWith(it) } || when (part) {
                    CONTROL_MAP -> line.endsWith(":") || BAR_TYPE.containsMatchIn(line)
                    SOURCE_PROVIDERS -> barProvider && PROVIDER_LINE.containsMatchIn(line)
                    INSETS_POLICY -> true
                    else -> BAR_TYPE.containsMatchIn(line)
                }
            }
        return (focus + insets).joinToString("; ")
    }

    private fun windowTakingTouchAt(x: Float, y: Float): String? {
        val dispatcher = inputDispatcherLines()
        val (width, height) = dispatcher.firstNotNullOfOrNull { LOGICAL_SIZE.find(it)?.destructured }
            ?.let { (width, height) -> width.toFloat() to height.toFloat() } ?: return null
        val (physicalX, physicalY) = when (dispatcher.firstNotNullOfOrNull { ROTATION.find(it)?.groupValues?.get(1) }) {
            "ROT_0" -> x to y
            "ROT_90" -> y to width - x
            "ROT_180" -> width - x to height - y
            "ROT_270" -> height - y to x
            else -> return null
        }
        return dispatcher.mapNotNull { INPUT_WINDOW.find(it)?.destructured }
            .firstOrNull { (_, flags, _, touchable) ->
                listOf("NOT_VISIBLE", "NOT_TOUCHABLE", "SPY").none { it in flags } &&
                    TOUCHABLE_RECT.findAll(touchable).any {
                        val (left, top, right, bottom) = it.destructured
                        physicalX >= left.toFloat() && physicalX < right.toFloat() &&
                            physicalY >= top.toFloat() && physicalY < bottom.toFloat()
                    }
            }
            ?.component1()
    }

    private fun inputDispatcherLines(): List<String> =
        shell("dumpsys input").lines().dropWhile { !it.startsWith(INPUT_DISPATCHER) }.drop(1)
            .takeWhile { it.isBlank() || it.startsWith(" ") }

    fun inputDispatcherState(): String {
        val dispatcher = inputDispatcherLines()
        val rotation = dispatcher.firstNotNullOfOrNull { ROTATION.find(it)?.groupValues?.get(1) }
        val windows = dispatcher.mapNotNull { INPUT_WINDOW.find(it)?.destructured }
            .filterNot { (_, flags, _, touchable) ->
                "NO_INPUT_CHANNEL" in flags &&
                    ("NOT_VISIBLE" in flags || "NOT_TOUCHABLE" in flags || touchable == "<empty>")
            }
            .joinToString("; ") { (name, flags, frame, touchable) -> "$name [$flags] frame $frame touchable $touchable" }
        return "input rotation $rotation, windows: $windows"
    }

    fun drawsWithGlesTranslatorOnSwiftShader(): Boolean =
        shell("dumpsys SurfaceFlinger").contains("OpenGL ES Translator (Google SwiftShader)")

    fun playingNotification(): Notification? = mediaNotifications().firstOrNull { !isIdle(it) }

    // K4's idle notification: only Play and Stop
    fun idleNotification(): Notification? = mediaNotifications().firstOrNull(::isIdle)

    fun mediaNotifications(): List<Notification> =
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .map { it.notification }
            .filter { it.channelId == PlayingNotification.CHANNEL_ID && it.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) }

    private fun isIdle(notification: Notification) = notification.actions.orEmpty().map { it.title.toString() } == listOf("Play", "Stop")

    companion object {
        const val TIMEOUT_MS = 20_000L
        private const val ROTATION_SETTLED_MS = 1_000L
        private const val FULL_SCREEN_HINT = "immersive_mode_confirmations"
        private const val PRIVATE_NOTIFICATIONS = "lock_screen_allow_private_notifications"
        private const val SYSTEM_UI_SERVICE = "com.android.systemui/.SystemUIService"
        private const val PRIVATE_NOTIFICATIONS_DUMP = "NotificationLockscreenUserManagerImpl"
        private const val PRIVATE_NOTIFICATIONS_DUMP_LINE = "mUsersUsersAllowingPrivateNotifications="
        private var systemUiLoadedHint = false
        private const val NOTIFICATION_RATE_LIMIT = "max_notification_enqueue_rate"
        private const val LIFTED_NOTIFICATION_RATE = "1000"
        private const val DEFAULT_NOTIFICATION_RATE = "5"
        private const val NOTIFICATION_RATE_DUMP = "mMaxPackageEnqueueRate="
        private const val INPUT_DISPATCHER = "Input Dispatcher State"
        private const val ASYNC_ROTATION = "AsyncRotationController"
        private const val INSETS_STATE_CONTROLLER = "WindowInsetsStateController"
        private const val CONTROL_MAP = "Control map:"
        private const val SOURCE_PROVIDERS = "InsetsSourceProviders:"
        private const val INSETS_POLICY = "InsetsPolicy"
        private val INSETS_PARTS = listOf(CONTROL_MAP, SOURCE_PROVIDERS, INSETS_POLICY)
        private val WINDOW_FOCUS = Regex(
            """^\s+(mFocusedWindow|mTopFullscreenOpaqueWindowState|mSystemUiControllingWindow|mRemoteInsetsControlTarget)=""",
        )
        private val BAR_TYPE = Regex("""\b(statusBars|navigationBars|ITYPE_STATUS_BAR|ITYPE_NAVIGATION_BAR)\b""")
        private val PROVIDER_LINE = Regex("""^(mSource|mControl|mWin|mWindowContainer|mControlTarget|mPendingControlTarget|mFakeControlTarget)=""")
        private val ROTATION = Regex("""^\s+transform \((ROT_\d+)\)""")
        private val INPUT_WINDOW = Regex(
            """^\s+\d+: name='?(.*?)'?, id=\d+, displayId=\d+, inputConfig=(.*?), alpha=.*?, frame=(\S+?), .*?touchableRegion=(<empty>|(?:\|?\[[^\]]*\])+)""",
        )
        private val LOGICAL_SIZE = Regex("""^\s+logicalSize=(\d+)x(\d+)""")
        private val TOUCHABLE_RECT = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")
    }
}
