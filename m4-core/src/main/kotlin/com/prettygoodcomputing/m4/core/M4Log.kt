package com.prettygoodcomputing.m4.core

enum class LogLevel { VERBOSE, WARN, ERROR }

fun interface LogSink {
    fun write(level: LogLevel, tag: String, message: String, error: Throwable?)
}

fun interface ErrorReporter {
    fun report(tag: String, error: Throwable)
}

class M4Log(
    private val sink: LogSink,
    val verbose: Boolean,
    private val reporter: ErrorReporter,
    private val clock: () -> Long,
) {
    fun v(tag: String, message: String) {
        if (verbose) sink.write(LogLevel.VERBOSE, tag, message, null)
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        sink.write(LogLevel.WARN, tag, message, error)
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        sink.write(LogLevel.ERROR, tag, message, error)
    }

    fun logException(tag: String, error: Throwable) {
        sink.write(LogLevel.ERROR, tag, error.toString(), error)
        reporter.report(tag, error)
    }

    fun logException(tag: String, reason: String) {
        val error = IllegalStateException(reason)
        error.stackTrace = error.stackTrace.dropWhile { it.className == M4Log::class.java.name }.toTypedArray()
        logException(tag, error)
    }

    fun <T> trace(tag: String, name: String, block: () -> T): T {
        if (!verbose) return block()
        val start = clock()
        v(tag, "enter - $name ${SlowCall.marker(0, highlight = false)}")
        try {
            return block()
        } finally {
            val elapsed = clock() - start
            v(tag, "exit - $name ${elapsed}ms ${SlowCall.marker(elapsed, highlight = true)}")
        }
    }
}
