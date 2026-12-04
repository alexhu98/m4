package com.prettygoodcomputing.m4.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoverageReportTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val features = listOf(
        Feature(1, "port", 2, "U"),
        Feature(2, "port", 2, "C"),
        Feature(3, "port", 2, "C"),
        Feature(4, "port", 3, "E"),
        Feature(5, "later", null, null),
        Feature(6, "drop", null, null),
        Feature(7, "port", 4, "M"),
        Feature(8, "port", 4, "R"),
    )

    @Test
    fun readsClassMultiRowAndWrappedTags() {
        val text = """
            @RunWith(RobolectricTestRunner::class)
            @Covers(1)
            class A {
                @Test
                @Covers(2, 3)
                fun b() {}

                @Test @Covers(
                    4,
                    8,
                )
                fun c() {}
            }
        """.trimIndent()
        val (tags, unreadable) = CoverageReport.scan("A.kt", text)
        assertEquals(
            listOf(CoversTag("A.kt", 2, listOf(1)), CoversTag("A.kt", 5, listOf(2, 3)), CoversTag("A.kt", 8, listOf(4, 8))),
            tags,
        )
        assertEquals(emptyList<String>(), unreadable)
    }

    @Test
    fun readsAQualifiedTag() {
        val (tags, unreadable) = CoverageReport.scan("A.kt", "@com.prettygoodcomputing.m4.testing.Covers(1)")
        assertEquals(listOf(CoversTag("A.kt", 1, listOf(1))), tags)
        assertEquals(emptyList<String>(), unreadable)
    }

    @Test
    fun skipsTagsInCommentsAndStrings() {
        val text = """
            // @Covers(5)
            fun a() {} // was @Covers(6)
            /**
             * @Covers(5)
             */
            /* @Covers(6) */
            /*
            @Covers(5)
            */
            val s = "@Covers(6)"
        """.trimIndent()
        assertEquals(emptyList<CoversTag>() to emptyList<String>(), CoverageReport.scan("A.kt", text))
        assertEquals(
            emptyList<CoversTag>() to emptyList<String>(),
            CoverageReport.scan("A.kt", "val s = \"\"\"\n@Covers(5)\n\"\"\""),
        )
    }

    @Test
    fun readsTagsAfterCommentsAndStrings() {
        val text = "val s = \"\"\"\n@Covers(5)\n\"\"\"\n/* flaky */ @Covers(1)\n@Covers(2) // see \"x\""
        assertEquals(
            listOf(CoversTag("A.kt", 4, listOf(1)), CoversTag("A.kt", 5, listOf(2))) to emptyList<String>(),
            CoverageReport.scan("A.kt", text),
        )
    }

    @Test
    fun aTagItCannotReadIsBad() {
        val (tags, unreadable) = CoverageReport.scan("A.kt", "@Covers(ROW)\n@Covers()\n@Covers\nfun a() {}")
        assertEquals(emptyList<CoversTag>(), tags)
        assertEquals(3, unreadable.size)
        val coverage = CoverageReport.check(features, tags, unreadable)
        assertEquals(unreadable, coverage.badTags)
    }

    @Test
    fun tagsOnLaterDropOrUnknownRowsAreBad() {
        val coverage = CoverageReport.check(features, listOf(CoversTag("A.kt", 3, listOf(1, 5)), CoversTag("B.kt", 9, listOf(6, 999))))
        assertEquals(
            listOf(
                "A.kt:3: row 5 is a Later row",
                "B.kt:9: row 6 is a Drop row",
                "B.kt:9: row 999 is not in docs/features.json",
            ),
            coverage.badTags,
        )
    }

    @Test
    fun listsUntestedRowsByPhaseAndManualRowsApart() {
        val coverage = CoverageReport.check(features, listOf(CoversTag("A.kt", 1, listOf(2)), CoversTag("B.kt", 1, listOf(8))))
        assertEquals(mapOf(2 to listOf(1, 3), 3 to listOf(4)), coverage.untested)
        assertEquals(listOf(7), coverage.manual.map { it.n })
        assertEquals(mapOf(2 to listOf(1, 2, 3), 3 to listOf(4), 4 to listOf(7, 8)), coverage.ported)
        assertEquals(emptyList<String>(), coverage.badTags)
    }

    @Test
    fun formatsRowsAsRanges() {
        assertEquals("1–3, 5, 7–8", CoverageReport.ranges(listOf(8, 1, 2, 3, 5, 7)))
        assertEquals("", CoverageReport.ranges(emptyList()))
    }

    @Test
    fun reportCountsAndTable() {
        val text = CoverageReport.format(CoverageReport.check(features, listOf(CoversTag("A.kt", 1, listOf(2)))))
        assertTrue(text, "6 ported rows: 1 with a test, 1 checked by hand, 4 with no test. 0 bad tags." in text)
        assertTrue(text, "| 2 | 3 | 1 | 0 | 2 |" in text)
        assertTrue(text, "| 4 | 2 | 0 | 1 | 1 |" in text)
        assertTrue(text, "- Phase 2 (2): 1, 3" in text)
        assertTrue(text, "7 (Phase 4)" in text)
    }

    @Test
    fun scansOnlyTestSourceSets() {
        val root = temp.root
        root.resolve("app/src/main/kotlin").mkdirs()
        root.resolve("app/src/main/kotlin/Main.kt").writeText("@Covers(5)")
        root.resolve("app/src/test/kotlin").mkdirs()
        root.resolve("app/src/test/kotlin/UnitTest.kt").writeText("@Covers(1)")
        root.resolve("app/src/androidTest/kotlin").mkdirs()
        root.resolve("app/src/androidTest/kotlin/DeviceTest.kt").writeText("@Covers(4)")
        root.resolve("app/src/testDebug/kotlin").mkdirs()
        root.resolve("app/src/testDebug/kotlin/DebugTest.kt").writeText("@Covers(2)")
        root.resolve("app/src/testFixtures/kotlin").mkdirs()
        root.resolve("app/src/testFixtures/kotlin/Fixture.kt").writeText("@Covers(5)")
        val featuresFile = root.resolve("features.json")
        featuresFile.writeText(
            features.joinToString(",\n", "[\n", "\n]") {
                """{"n":${it.n},"pick":"${it.pick}","phase":${it.phase},"test":${it.test?.let { t -> "\"$t\"" }}}"""
            },
        )

        val coverage = CoverageReport.run(featuresFile, root, listOf(root.resolve("app"), root.resolve("missing")))

        assertEquals(emptyList<String>(), coverage.badTags)
        assertEquals(mapOf(2 to listOf(3), 4 to listOf(8)), coverage.untested)
    }
}
