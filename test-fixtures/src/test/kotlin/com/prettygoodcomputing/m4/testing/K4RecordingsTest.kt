package com.prettygoodcomputing.m4.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class K4RecordingsTest {

    private val library = K4Library.load()
    private val playback = K4Playback.load()
    private val sortBys = setOf(K4Library.SORT_BY_NAME, K4Library.SORT_BY_DATE, K4Library.SORT_BY_SIZE, K4Library.SORT_BY_DURATION)

    private fun label(case: K4Playback.FindCase) =
        "${case.name}, disabled ${case.disabled}, background ${case.backgroundController}, released ${case.released}"

    @Test
    fun everySortStepListsExactlyTheFilesItWasGiven() {
        val steps = library.sorts.flatMap { case -> case.steps.map { case.name to it } }
        val wrong = steps.filterNot { (_, step) ->
            val names = step.files.map { it.name }.sorted()
            step.sorted.sorted() == names && step.compared.sorted() == names
        }
        assertEquals(emptyList<String>(), wrong.map { it.first })
        assertEquals(sortBys, library.sorts.map { it.sortBy }.toSet())
    }

    @Test
    fun everyClosestCaseLeavesTheSelectedFileOutAndPicksOneOfTheRestOrNone() {
        val wrong = library.closest.filterNot { case ->
            case.sortBy in sortBys &&
                case.files.none { it.name == case.selected.name } &&
                (case.closest.isEmpty() || case.files.any { it.name == case.closest })
        }
        assertEquals(emptyList<String>(), wrong.map { it.name })
    }

    @Test
    fun rows98And112And114AreMarkedOnlyInTheirOwnSections() {
        fun rows(differences: List<String?>) = differences.filterNotNull().map { it.substringBefore(":") }.toSet()
        assertEquals(setOf("row 98"), rows(playback.mediaItems.map { it.intendedDifference }))
        assertEquals(setOf("row 112"), rows(playback.nextAndPrevious.map { it.next.intendedDifference }))
        assertEquals(setOf("row 114"), rows(playback.nextAndPrevious.map { it.previous.intendedDifference }))
        val outcomes = playback.nextAndPrevious.flatMap { listOf(it.next, it.previous) }
        assertTrue("a K4 hang is not marked", outcomes.filter { it.hangs }.all { it.intendedDifference != null })
    }

    @Test
    fun everyOutcomeIsOnlyAnIndexOrAHangOrAnError() {
        val wrong = playback.nextAndPrevious.filterNot { case ->
            listOf(case.next, case.previous).all { outcome ->
                listOf(outcome.index != null, outcome.hangs, outcome.error != null).count { held -> held } == 1
            }
        }
        assertEquals(emptyList<String>(), wrong.map(::label))
    }

    @Test
    fun previousOnAnEmptyListIsTheOnlyUnmarkedThrow() {
        val unmarkedThrows = playback.nextAndPrevious.flatMap { case ->
            listOf("next" to case.next, "previous" to case.previous)
                .filter { (_, outcome) -> outcome.error != null && outcome.intendedDifference == null }
                .map { (method, _) -> case.files.size to method }
        }
        assertEquals(setOf(0 to "previous"), unmarkedThrows.toSet())
    }

    @Test
    fun bothRecordingsComeFromTheSameSdkAndLocale() {
        assertEquals(library.environment.sdk, playback.environment.sdk)
        assertEquals(library.environment.locale, playback.environment.locale)
    }
}
