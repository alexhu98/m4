package com.prettygoodcomputing.m4.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FeatureListTest {

    private val features = FeatureList.load(File(System.getProperty("m4.features")))

    @Test
    fun everyRowIsNumberedOnce() {
        assertEquals((1..404).toList(), features.map { it.n })
    }

    @Test
    fun picksMatchThePlan() {
        val picks = features.groupingBy { it.pick }.eachCount()
        assertEquals(mapOf("port" to 365, "later" to 9, "drop" to 30), picks)
    }

    @Test
    fun everyPortedRowHasPhaseAndTestType() {
        val ported = features.filter { it.pick == "port" }
        assertTrue(ported.all { it.phase in 0..6 && it.test in setOf("U", "R", "C", "E", "D", "M") })
    }
}
