package com.prettygoodcomputing.m4.core

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Test

@Covers(403)
class SlowCallTest {

    @Test
    fun markerMatchesK4Thresholds() {
        assertEquals("*", SlowCall.marker(1000, highlight = true))
        assertEquals("**", SlowCall.marker(1001, highlight = true))
        assertEquals("**", SlowCall.marker(5000, highlight = true))
        assertEquals("***", SlowCall.marker(5001, highlight = true))
    }

    @Test
    fun markerIsPlainWithoutHighlight() {
        assertEquals("*", SlowCall.marker(9000, highlight = false))
    }
}
