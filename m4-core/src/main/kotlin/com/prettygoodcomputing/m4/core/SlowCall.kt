package com.prettygoodcomputing.m4.core

object SlowCall {
    const val SLOW_MS = 1000L
    const val VERY_SLOW_MS = 5000L

    fun marker(elapsedMs: Long, highlight: Boolean): String = when {
        highlight && elapsedMs > VERY_SLOW_MS -> "***"
        highlight && elapsedMs > SLOW_MS -> "**"
        else -> "*"
    }
}
