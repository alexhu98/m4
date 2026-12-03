package com.prettygoodcomputing.m4.testing

import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

/** Timers on a virtual clock: advanceTo runs what is due by then, in time order, ties in the order posted. */
class FakeTimers : Timers {
    private class Entry(val due: Long, val order: Long, val action: () -> Unit) {
        var canceled = false
    }

    private val entries = mutableListOf<Entry>()
    private var posted = 0L

    var now = 0L
        private set

    override fun post(delayMillis: Long, action: () -> Unit): Cancelable {
        val entry = Entry(now + maxOf(0L, delayMillis), posted++, action)
        entries += entry
        return Cancelable { entry.canceled = true }
    }

    /** When the next timer is due, or null with none waiting. */
    val nextDue get() = entries.filter { !it.canceled }.minOfOrNull { it.due }

    fun advanceTo(time: Long) {
        require(time >= now) { "time only goes forward" }
        while (true) {
            entries.removeAll { it.canceled }
            val next = entries.filter { it.due <= time }.minWithOrNull(compareBy({ it.due }, { it.order })) ?: break
            entries -= next
            now = next.due
            next.action()
        }
        now = time
    }
}
