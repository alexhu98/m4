package com.prettygoodcomputing.m4

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Covers(29)
class M4ThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun themeIsAlwaysDark() {
        var background = 1f
        compose.setContent {
            M4Theme {
                background = MaterialTheme.colorScheme.background.luminance()
                Text(stringResource(R.string.app_name))
            }
        }
        compose.onNodeWithText("M4").assertExists()
        assertTrue("background luminance $background", background < 0.2f)
    }
}
