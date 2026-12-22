package com.prettygoodcomputing.m4.baselineprofile

import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.regex.Pattern
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M4's baseline profile: the cold start to the list, the list flung down and back, which at its top also pulls it to
 * refresh, and a swipe to the next folder and back. The two folders hold copies of a generated clip and are added
 * through the system's folder picker before the profile is collected, so neither the picker nor the Folders screen is
 * in it.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfile = BaselineProfileRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val picker = Pattern.compile(".*documentsui")

    @Before
    fun setUp() {
        removeFolders()
        shell("pm clear $M4")
        listOf("BLUETOOTH_CONNECT", "POST_NOTIFICATIONS").forEach { shell("pm grant $M4 android.permission.$it") }
        makeFolders()
        shell("monkey -p $M4 -c android.intent.category.LAUNCHER 1")
        click(By.desc("Open navigation drawer"))
        click(By.text("Folders"))
        FOLDERS.keys.forEach(::pick)
        device.pressBack()
        find(row(FIRST_CLIPS))
    }

    @After
    fun tearDown() = removeFolders()

    @Test
    fun coldStartToTheListAndScrolling() = baselineProfile.collect(M4) {
        startActivityAndWait()
        find(row(FIRST_CLIPS))
        flingDownAndBack()
        swipeFolder(from = 0.8f, to = 0.2f)
        find(row(SECOND_CLIPS))
        flingDownAndBack()
        swipeFolder(from = 0.2f, to = 0.8f)
        find(row(FIRST_CLIPS))
    }

    private fun MacrobenchmarkScope.flingDownAndBack() {
        listOf(0.8f to 0.3f, 0.8f to 0.3f, 0.3f to 0.8f, 0.3f to 0.8f).forEach { (from, to) ->
            val x = device.displayWidth / 3
            device.swipe(x, (device.displayHeight * from).toInt(), x, (device.displayHeight * to).toInt(), FLING_STEPS)
            SystemClock.sleep(SETTLE)
        }
    }

    private fun MacrobenchmarkScope.swipeFolder(from: Float, to: Float) {
        val y = device.displayHeight / 2
        device.swipe((device.displayWidth * from).toInt(), y, (device.displayWidth * to).toInt(), y, FLING_STEPS)
        SystemClock.sleep(SETTLE)
    }

    private fun makeFolders() {
        @Suppress("DEPRECATION")
        val clip = File(instrumentation.context.externalMediaDirs.first(), CLIP)
        instrumentation.context.assets.open("clips/$CLIP").use { input -> clip.outputStream().use { input.copyTo(it) } }
        FOLDERS.forEach { (folder, clips) ->
            shell("mkdir -p /sdcard/$folder")
            for (n in 1..CLIPS_PER_FOLDER) shell("cp ${clip.path} /sdcard/$folder/$clips%02d.mp4".format(n))
        }
        clip.delete()
    }

    private fun removeFolders() = FOLDERS.keys.forEach { shell("rm -rf /sdcard/$it") }

    // the picker's saved place is cleared first, so it opens at the storage's top
    private fun pick(folder: String) {
        shell("pm list packages documentsui").lines().map { it.substringAfter("package:").trim() }
            .filter { it.isNotEmpty() }.forEach { shell("pm clear $it") }
        click(By.desc("Add folder"))
        val item = By.pkg(picker).res("android:id/title").text(folder)
        click(item)
        device.wait(Until.gone(item), WAIT)
        click(By.pkg(picker).text(Pattern.compile("(?i)use this folder")))
        click(By.pkg(picker).text(Pattern.compile("(?i)allow")))
        device.wait(Until.gone(By.pkg(picker)), WAIT)
        find(By.pkg(M4).textContains(folder))
    }

    private fun row(clips: String): BySelector = By.pkg(M4).textStartsWith(clips)

    private fun find(selector: BySelector) =
        checkNotNull(device.wait(Until.findObject(selector), WAIT)) { "nothing on screen matches $selector" }

    private fun click(selector: BySelector) {
        try {
            find(selector).click()
        } catch (e: StaleObjectException) {
            device.waitForIdle()
            find(selector).click()
        }
    }

    private fun shell(command: String): String = device.executeShellCommand(command)

    private companion object {
        const val M4 = "com.prettygoodcomputing.m4"
        const val CLIP = "dark-light-90s.mp4"
        const val FIRST_CLIPS = "clip-a-"
        const val SECOND_CLIPS = "clip-b-"
        val FOLDERS = mapOf("0M4ProfileA" to FIRST_CLIPS, "0M4ProfileB" to SECOND_CLIPS)
        const val CLIPS_PER_FOLDER = 40
        const val FLING_STEPS = 8
        const val SETTLE = 1_500L
        const val WAIT = 15_000L
    }
}
