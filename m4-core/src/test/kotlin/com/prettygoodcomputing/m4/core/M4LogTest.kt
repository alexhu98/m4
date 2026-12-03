package com.prettygoodcomputing.m4.core

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M4LogTest {

    private val lines = mutableListOf<Pair<LogLevel, String>>()
    private val sink = LogSink { level, _, message, _ -> lines += level to message }
    private var now = 0L

    @Test
    @Covers(401)
    fun verboseLinesOnlyWhenSwitchedOn() {
        val quiet = M4Log(sink, verbose = false) { now }
        quiet.v("M4", "hidden")
        quiet.trace("M4", "call") { now += 2000 }
        quiet.w("M4", "shown")
        assertEquals(listOf(LogLevel.WARN to "shown"), lines)
    }

    @Test
    @Covers(401, 403)
    fun traceMarksSlowCalls() {
        val log = M4Log(sink, verbose = true) { now }
        log.trace("M4", "fast") { now += 900 }
        log.trace("M4", "slow") { now += 1500 }
        log.trace("M4", "very slow") { now += 6000 }
        val exits = lines.map { it.second }.filter { it.startsWith("exit") }
        assertEquals(listOf("exit - fast 900ms *", "exit - slow 1500ms **", "exit - very slow 6000ms ***"), exits)
        assertTrue(lines.all { it.first == LogLevel.VERBOSE })
    }
}
