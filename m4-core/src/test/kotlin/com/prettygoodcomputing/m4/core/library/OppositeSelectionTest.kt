package com.prettygoodcomputing.m4.core.library

import org.junit.Assert.assertEquals
import org.junit.Test

class OppositeSelectionTest {

    private fun getIndex(finished: String, selectedIndex: Int) =
        OppositeSelection.getIndex(finished.length, selectedIndex) { finished[it] == 'F' }

    @Test
    fun withNothingFinishedTheEndsSwap() {
        assertEquals(4, getIndex(".....", 0))
        assertEquals(0, getIndex(".....", 4))
        assertEquals(3, getIndex(".....", 1))
        assertEquals(2, getIndex(".....", 2))
    }

    @Test
    fun noSelectionCountsAsTheFirst() {
        assertEquals(4, getIndex(".....", -1))
    }

    @Test
    fun aFinishedLastRowGivesWayToTheClosestUnfinishedOne() {
        assertEquals(2, getIndex("...FF", 0))
    }

    @Test
    fun aFinishedRowCanGiveWayToALaterOne() {
        assertEquals(2, getIndex("FF...", 4))
    }

    @Test
    fun aTieGoesToTheEarlierRow() {
        assertEquals(1, getIndex("..F..", 2))
    }

    @Test
    fun theSelectedRowCanBeTheClosestUnfinishedOne() {
        assertEquals(0, getIndex(".FFFF", 0))
    }

    @Test
    fun withEveryRowFinishedTheOppositeRowIsSelected() {
        assertEquals(3, getIndex("FFFF", 0))
    }

    @Test
    fun aSingleRowStaysSelected() {
        assertEquals(0, getIndex(".", 0))
        assertEquals(0, getIndex("F", 0))
    }
}
