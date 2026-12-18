package com.prettygoodcomputing.m4.core.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionSwipeTest {

    @Test
    fun shortestSwipeMovesOneRow() {
        assertEquals(1, SelectionSwipe.getRows(48f, 400f))
    }

    @Test
    fun deliberateSwipeMovesOneRow() {
        assertEquals(1, SelectionSwipe.getRows(150f, 1200f))
        assertEquals(1, SelectionSwipe.getRows(200f, 1500f))
    }

    @Test
    fun anOlderRemoteWithoutTheSwipeMovesOneRow() {
        assertEquals(1, SelectionSwipe.getRows(0f, 0f))
    }

    @Test
    fun aSwipeWithNoDistanceAndASpeedPastFloatsRangeMovesOneRow() {
        assertEquals(1, SelectionSwipe.getRows(0f, 1e23f))
    }

    @Test
    fun shortFastFlickMovesMoreThanOneRow() {
        assertTrue(SelectionSwipe.getRows(120f, 4000f) > 1)
    }

    @Test
    fun longSlowDragMovesMoreThanOneRow() {
        assertTrue(SelectionSwipe.getRows(500f, 800f) > 1)
    }

    @Test
    fun fastSwipeMovesFarMoreThanASlowOneAsLong() {
        assertEquals(1, SelectionSwipe.getRows(150f, 1200f))
        assertEquals(4, SelectionSwipe.getRows(150f, 3000f))
        assertEquals(11, SelectionSwipe.getRows(150f, 5000f))
    }

    @Test
    fun longFastSwipeMovesMany() {
        assertTrue(SelectionSwipe.getRows(500f, 4500f) >= 10)
    }

    @Test
    fun fastFullSwipeTravelsFarMoreThanTwiceAShortOneAsFast() {
        assertEquals(16, SelectionSwipe.getRows(300f, 3000f))
        assertEquals(45, SelectionSwipe.getRows(300f, 4000f))
        assertEquals(89, SelectionSwipe.getRows(300f, 5000f))
    }

    @Test
    fun longSwipeAtOrdinarySpeedIsNotBoosted() {
        assertEquals(2, SelectionSwipe.getRows(300f, 1500f))
    }

    @Test
    fun rowsNeverDropAsTheSwipeGoesFurtherOrFaster() {
        val distances = (48..800 step 8).map { it.toFloat() }
        val velocities = (400..8000 step 100).map { it.toFloat() }
        for (velocity in velocities) {
            distances.zipWithNext().forEach { (shorter, longer) ->
                assertTrue(SelectionSwipe.getRows(shorter, velocity) <= SelectionSwipe.getRows(longer, velocity))
            }
        }
        for (distance in distances) {
            velocities.zipWithNext().forEach { (slower, faster) ->
                assertTrue(SelectionSwipe.getRows(distance, slower) <= SelectionSwipe.getRows(distance, faster))
            }
        }
    }
}
