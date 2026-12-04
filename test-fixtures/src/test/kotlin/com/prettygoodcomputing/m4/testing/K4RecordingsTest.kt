package com.prettygoodcomputing.m4.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class K4RecordingsTest {

    private val library = K4Library.load()
    private val playback = K4Playback.load()

    @Test
    fun everySortStepOrdersTheFilesItWasGiven() {
        val steps = library.sorts.flatMap { case -> case.steps.map { case.name to it } }
        val wrong = steps.filterNot { (_, step) ->
            val names = step.files.map { it.name }.sorted()
            step.sorted.sorted() == names && step.compared.sorted() == names
        }
        assertEquals(emptyList<String>(), wrong.map { it.first })
        assertEquals(
            setOf(K4Library.SORT_BY_NAME, K4Library.SORT_BY_DATE, K4Library.SORT_BY_SIZE, K4Library.SORT_BY_DURATION),
            library.sorts.map { it.sortBy }.toSet(),
        )
    }

    @Test
    fun everyClosestFileIsInItsListOrNone() {
        val wrong = library.closest.filterNot { case -> case.closest.isEmpty() || case.files.any { it.name == case.closest } }
        assertEquals(emptyList<String>(), wrong.map { it.name })
    }

    @Test
    fun onlyRows98And112And114AreMarkedAsIntendedDifferences() {
        val outcomes = playback.nextAndPrevious.flatMap { listOf(it.next, it.previous) }
        val marked = (outcomes.mapNotNull { it.intendedDifference } + playback.mediaItems.mapNotNull { it.intendedDifference })
            .map { it.substringBefore(":") }
            .toSet()
        assertEquals(setOf("row 98", "row 112", "row 114"), marked)
        assertTrue("a K4 hang is not marked", outcomes.filter { it.hangs }.all { it.intendedDifference != null })
    }

    @Test
    fun bothRecordingsComeFromTheSameEmulator() {
        assertEquals(library.environment.sdk, playback.environment.sdk)
        assertEquals(library.environment.locale, playback.environment.locale)
    }
}
