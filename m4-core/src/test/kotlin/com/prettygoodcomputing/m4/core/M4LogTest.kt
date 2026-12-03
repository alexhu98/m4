package com.prettygoodcomputing.m4.core

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class M4LogTest {

    private val lines = mutableListOf<Pair<LogLevel, String>>()
    private val lineErrors = mutableListOf<Throwable?>()
    private val sink = LogSink { level, _, message, error ->
        lines += level to message
        lineErrors += error
    }
    private val reported = mutableListOf<Throwable>()
    private val reportedTags = mutableListOf<String>()
    private val reporter = ErrorReporter { tag, error ->
        reportedTags += tag
        reported += error
    }
    private var now = 0L

    @Test
    @Covers(401)
    fun verboseLinesOnlyWhenSwitchedOn() {
        val quiet = M4Log(sink, verbose = false, reporter) { now }
        quiet.v("M4", "hidden")
        quiet.trace("M4", "call") { now += 2000 }
        quiet.w("M4", "shown")
        assertEquals(listOf(LogLevel.WARN to "shown"), lines)
    }

    @Test
    @Covers(401, 403)
    fun traceMarksSlowCalls() {
        val log = M4Log(sink, verbose = true, reporter) { now }
        log.trace("M4", "fast") { now += 900 }
        log.trace("M4", "slow") { now += 1500 }
        log.trace("M4", "very slow") { now += 6000 }
        val exits = lines.map { it.second }.filter { it.startsWith("exit") }
        assertEquals(listOf("exit - fast 900ms *", "exit - slow 1500ms **", "exit - very slow 6000ms ***"), exits)
        assertTrue(lines.all { it.first == LogLevel.VERBOSE })
    }

    @Test
    @Covers(402)
    fun caughtErrorsAreReported() {
        val log = M4Log(sink, verbose = false, reporter) { now }
        val caught = RuntimeException("disk gone")
        log.logException("M4Disk", caught)
        log.logException("M4List", "list size is 0")
        assertEquals(2, reported.size)
        assertEquals(listOf("M4Disk", "M4List"), reportedTags)
        assertSame(caught, reported[0])
        assertTrue(reported[1] is IllegalStateException)
        assertEquals("list size is 0", reported[1].message)
        assertEquals("caughtErrorsAreReported", reported[1].stackTrace[0].methodName)
        assertEquals(listOf(LogLevel.ERROR, LogLevel.ERROR), lines.map { it.first })
        assertSame(caught, lineErrors[0])
        assertSame(reported[1], lineErrors[1])
        assertEquals(reported[1].toString(), lines[1].second)
    }

    @Test
    @Covers(402)
    fun warningsAndErrorLinesAreNotReported() {
        val log = M4Log(sink, verbose = true, reporter) { now }
        log.v("M4", "verbose")
        log.w("M4", "warn", RuntimeException())
        log.e("M4", "error", RuntimeException())
        assertEquals(emptyList<Throwable>(), reported)
    }
}
