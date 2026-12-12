package com.prettygoodcomputing.m4.testing

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class FeatureListTest {

    private val features = FeatureList.load(
        File(requireNotNull(System.getProperty("m4.features")) { "m4.features is unset; run through Gradle" }),
    )

    @Test
    fun everyRowIsNumberedOnce() {
        assertEquals((1..404).toList(), features.map { it.n })
    }

    @Test
    fun picksMatchThePlan() {
        val picks = features.groupingBy { it.pick }.eachCount()
        assertEquals(mapOf("port" to 363, "later" to 10, "drop" to 31), picks)
    }

    @Test
    fun everyPortedRowHasPhaseAndTestType() {
        val ported = features.filter { it.pick == "port" }
        val wrong = ported.filterNot { it.phase in 0..6 && it.test in setOf("U", "R", "C", "E", "D", "M") }
        assertEquals(emptyList<Int>(), wrong.map { it.n })
    }

    @Test
    fun everyLaterOrDroppedRowHasNoPhaseOrTestType() {
        val notPorted = features.filter { it.pick != "port" }
        val wrong = notPorted.filterNot { it.phase == null && it.test == null }
        assertEquals(emptyList<Int>(), wrong.map { it.n })
    }
}
