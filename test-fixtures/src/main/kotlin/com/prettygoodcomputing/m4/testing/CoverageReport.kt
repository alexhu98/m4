package com.prettygoodcomputing.m4.testing

import java.io.File
import kotlin.system.exitProcess

data class CoversTag(val file: String, val line: Int, val rows: List<Int>)

data class Coverage(
    val ported: Map<Int, List<Int>>,
    val untested: Map<Int, List<Int>>,
    val manual: List<Feature>,
    val badTags: List<String>,
)

object CoverageReport {

    private val tag = Regex("""@(?:[\w.]+\.)?Covers\b(?:\(([^)]*)\))?""")
    private val commentOrString = Regex("""//[^\n]*|/\*[\s\S]*?\*/|"{3}[\s\S]*?"{3}|"(?:\\.|[^"\\\n])*"""")
    private val notNewline = Regex("""[^\n]""")
    private val testSourceSet = Regex("""^(test|androidTest)(?!Fixtures)\w*$""")

    fun scan(file: String, text: String): Pair<List<CoversTag>, List<String>> {
        val tags = mutableListOf<CoversTag>()
        val unreadable = mutableListOf<String>()
        val code = commentOrString.replace(text) { it.value.replace(notNewline, " ") }
        for (match in tag.findAll(code)) {
            val line = code.substring(0, match.range.first).count { it == '\n' } + 1
            val parts = match.groupValues[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val rows = parts.map { it.toIntOrNull() }
            if (rows.isEmpty() || null in rows) {
                unreadable += "$file:$line: can't read the row numbers in ${match.value.replace(Regex("""\s+"""), " ")}"
            } else {
                tags += CoversTag(file, line, rows.filterNotNull())
            }
        }
        return tags to unreadable
    }

    fun check(features: List<Feature>, tags: List<CoversTag>, unreadable: List<String> = emptyList()): Coverage {
        val byRow = features.associateBy { it.n }
        val bad = unreadable.toMutableList()
        val covered = mutableSetOf<Int>()
        for (t in tags) {
            for (row in t.rows) {
                val feature = byRow[row]
                when {
                    feature == null -> bad += "${t.file}:${t.line}: row $row is not in docs/features.json"
                    feature.pick != "port" -> bad += "${t.file}:${t.line}: row $row is a ${feature.pick.replaceFirstChar { it.uppercase() }} row"
                    else -> covered += row
                }
            }
        }
        val ported = features.filter { it.pick == "port" }
        return Coverage(
            ported = ported.groupBy({ it.phase ?: -1 }, { it.n }).toSortedMap(),
            untested = ported.filter { it.n !in covered && it.test != "M" }.groupBy({ it.phase ?: -1 }, { it.n }).toSortedMap(),
            manual = ported.filter { it.n !in covered && it.test == "M" },
            badTags = bad,
        )
    }

    fun format(coverage: Coverage): String = buildString {
        val portedCount = coverage.ported.values.sumOf { it.size }
        val untestedCount = coverage.untested.values.sumOf { it.size }
        val testedCount = portedCount - untestedCount - coverage.manual.size
        appendLine("## @Covers report (plan 5.4)")
        appendLine()
        appendLine(
            "$portedCount ported rows: $testedCount with a test, ${coverage.manual.size} checked by hand, " +
                "$untestedCount with no test. ${coverage.badTags.size} bad tags.",
        )
        appendLine()
        appendLine("| Phase | Ported | With a test | By hand | No test |")
        appendLine("|---|---|---|---|---|")
        for ((phase, rows) in coverage.ported) {
            val untested = coverage.untested[phase].orEmpty().size
            val manual = coverage.manual.count { it.phase == phase }
            appendLine("| $phase | ${rows.size} | ${rows.size - untested - manual} | $manual | $untested |")
        }
        appendLine()
        appendLine("### Ported rows with no test")
        appendLine()
        if (coverage.untested.isEmpty()) appendLine("None.")
        for ((phase, rows) in coverage.untested) appendLine("- Phase $phase (${rows.size}): ${ranges(rows)}")
        if (coverage.manual.isNotEmpty()) {
            appendLine()
            appendLine("### Manual rows, checked by hand (plan 5.1)")
            appendLine()
            appendLine(coverage.manual.joinToString(", ") { "${it.n} (Phase ${it.phase})" })
        }
        appendLine()
        appendLine("### Bad tags: unreadable, or pointing at Later, Drop or unknown rows")
        appendLine()
        if (coverage.badTags.isEmpty()) appendLine("None.")
        for (bad in coverage.badTags) appendLine("- $bad")
    }

    fun ranges(rows: List<Int>): String {
        val sorted = rows.sorted()
        val out = mutableListOf<String>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j + 1 < sorted.size && sorted[j + 1] == sorted[j] + 1) j++
            out += if (j == i) "${sorted[i]}" else "${sorted[i]}–${sorted[j]}"
            i = j + 1
        }
        return out.joinToString(", ")
    }

    fun testSources(root: File, modules: List<File>): List<File> = modules.flatMap { module ->
        module.resolve("src").listFiles().orEmpty()
            .filter { it.isDirectory && testSourceSet.matches(it.name) }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
    }.sortedBy { it.relativeTo(root).path }

    fun run(features: File, root: File, modules: List<File>): Coverage {
        val tags = mutableListOf<CoversTag>()
        val unreadable = mutableListOf<String>()
        for (source in testSources(root, modules)) {
            val (found, bad) = scan(source.relativeTo(root).path, source.readText())
            tags += found
            unreadable += bad
        }
        return check(FeatureList.load(features), tags, unreadable)
    }
}

fun main(args: Array<String>) {
    require(args.size >= 4) { "usage: <features.json> <report file> <repo root> <module dir>..." }
    val coverage = CoverageReport.run(File(args[0]), File(args[2]), args.drop(3).map(::File))
    val text = CoverageReport.format(coverage)
    File(args[1]).apply { parentFile.mkdirs() }.writeText(text)
    print(text)
    if (coverage.badTags.isNotEmpty()) exitProcess(1)
}
