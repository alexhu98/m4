package com.prettygoodcomputing.m4.remote

import android.content.res.Resources
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeFalse
import org.junit.AssumptionViolatedException
import org.junit.rules.ExternalResource

/**
 * Gives the device the A50's screen (1080 x 2340 at 420 dpi) for one test, then puts back its own screen and font scale.
 * Skips the test on a device too small to take that size.
 */
class A50Screen : ExternalResource() {

    private var size: String? = null
    private var density: String? = null
    private var savedFontScale: String? = null
    private var ownDensityDpi = 0
    private var ownFontScale = 0f
    private var ownScreenDp = emptyList<Int>()
    private var watchScreenDp = false

    override fun before() {
        size = shown(DeviceShell.run("wm size"), "Override")
        density = shown(DeviceShell.run("wm density"), "Override")
        savedFontScale = DeviceShell.run("settings get system font_scale").trim().takeUnless { it == "null" || it.isEmpty() }
        ownDensityDpi = Resources.getSystem().displayMetrics.densityDpi
        ownFontScale = Resources.getSystem().configuration.fontScale
        ownScreenDp = screenDp()
        try {
            val ownSize = DeviceShell.run("wm size").let { shown(it, "Override") ?: shown(it, "Physical") }
            DeviceShell.run("wm size ${WIDTH}x$HEIGHT")
            val taken = DeviceShell.run("wm size").let { shown(it, "Override") ?: shown(it, "Physical") }
            val tooSmall = tooSmall(taken)
            check(tooSmall || taken == "${WIDTH}x$HEIGHT") { "the device took a screen of $taken, not the A50's ${WIDTH}x$HEIGHT" }
            watchScreenDp = taken != ownSize
            if (watchScreenDp) {
                DeviceShell.waitFor("a screen of $taken") { screenDp() != ownScreenDp }
            }
            assumeFalse("the device took a screen of $taken, too small for the A50's ${WIDTH}x$HEIGHT", tooSmall)
            DeviceShell.run("wm density $DENSITY")
            DeviceShell.waitFor("the A50's density") { Resources.getSystem().displayMetrics.densityDpi == DENSITY }
            if (ownDensityDpi != DENSITY) {
                watchScreenDp = false
            }
        }
        catch (e: Throwable) {
            try {
                after()
            }
            catch (restore: Throwable) {
                if (e is AssumptionViolatedException) {
                    restore.addSuppressed(e)
                    throw restore
                }
                e.addSuppressed(restore)
            }
            throw e
        }
    }

    fun fontScale(scale: Float) {
        DeviceShell.run("settings put system font_scale $scale")
        DeviceShell.waitFor("font scale $scale") { Resources.getSystem().configuration.fontScale == scale }
    }

    override fun after() {
        DeviceShell.run(size?.let { "wm size $it" } ?: "wm size reset")
        DeviceShell.run(density?.let { "wm density $it" } ?: "wm density reset")
        DeviceShell.run(savedFontScale?.let { "settings put system font_scale $it" } ?: "settings delete system font_scale")
        DeviceShell.waitFor("the device's own screen, density and font scale") {
            Resources.getSystem().displayMetrics.densityDpi == ownDensityDpi &&
                Resources.getSystem().configuration.fontScale == ownFontScale &&
                (!watchScreenDp || screenDp() == ownScreenDp)
        }
    }

    private fun screenDp() =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext.resources.configuration.let {
            listOf(it.screenWidthDp, it.screenHeightDp).sorted()
        }

    private fun tooSmall(size: String?): Boolean {
        val sides = size?.split("x")?.mapNotNull { it.toIntOrNull() } ?: return false
        return sides.size == 2 && (sides[0] < WIDTH || sides[1] < HEIGHT)
    }

    private fun shown(output: String, label: String) =
        output.lines().firstOrNull { it.startsWith(label) }?.substringAfter(":")?.trim()

    companion object {
        const val WIDTH = 1080
        const val HEIGHT = 2340
        const val DENSITY = 420
        const val FONT_SCALE = 1.1f
    }
}
