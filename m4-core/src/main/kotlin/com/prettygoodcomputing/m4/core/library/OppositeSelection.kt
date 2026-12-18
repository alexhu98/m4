package com.prettygoodcomputing.m4.core.library

// K4's OppositeSelection: the row the remote's select_opposite moves the list's selection to
object OppositeSelection {

    // the first and the last swap, the second and the one before last, and so on; no selection (-1) counts as the first;
    // a finished row gives way to the closest unfinished one, the earlier on a tie, and stays if every row is finished
    fun getIndex(size: Int, selectedIndex: Int, isFinished: (Int) -> Boolean): Int {
        val opposite = size - 1 - selectedIndex.coerceAtLeast(0)
        for (distance in 0 until size) {
            val earlier = opposite - distance
            if (earlier >= 0 && !isFinished(earlier)) return earlier
            val later = opposite + distance
            if (later < size && !isFinished(later)) return later
        }
        return opposite
    }
}
