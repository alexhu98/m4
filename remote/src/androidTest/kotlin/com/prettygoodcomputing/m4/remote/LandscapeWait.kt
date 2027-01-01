package com.prettygoodcomputing.m4.remote

import android.content.res.Configuration
import androidx.test.core.app.ActivityScenario

fun ActivityScenario<RemoteActivity>.waitForLandscape() {
    var seen = ""
    DeviceShell.waitFor("Remote in landscape", state = { seen }) {
        var landscape = false
        onActivity {
            val orientation = it.resources.configuration.orientation
            val view = it.window.decorView
            landscape = orientation == Configuration.ORIENTATION_LANDSCAPE && view.width > view.height
            seen = "(orientation $orientation, window ${view.width}x${view.height})"
        }
        landscape
    }
}
