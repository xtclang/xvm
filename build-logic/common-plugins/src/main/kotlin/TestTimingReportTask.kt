import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.w3c.dom.Element
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Logs where a test task's time went, from the JUnit XML it wrote: its wall time against the time its tests took,
 * that time by package area and by class-name prefix, and its slowest classes and tests. A Markdown copy goes to
 * [markdownFile] for a CI job summary. A finalizer of the test task, it reports a failed run too; it is up to date,
 * and says nothing, when the results have not changed since its last report, as when the test task was up to date.
 */
@DisableCachingByDefault(because = "It reports on the test run that just happened")
abstract class TestTimingReportTask : DefaultTask() {
    /** The test task's JUnit XML results. */
    @get:InputFiles
    @get:SkipWhenEmpty
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val results: ConfigurableFileCollection

    /** The package the tests are under, such as `org.xvm.lsp`; the segment after it is a test's area. */
    @get:Input
    abstract val packageRoot: Property<String>

    /** What the report is of, such as `LSP test`. */
    @get:Input
    abstract val title: Property<String>

    @get:OutputFile
    abstract val markdownFile: RegularFileProperty

    @TaskAction
    fun report() {
        // a file it cannot read is left out of the report, which must not fail the build
        val suites =
            results.files.filter { it.isFile && it.name.endsWith(".xml") }.mapNotNull { file ->
                runCatching { readSuite(file) }
                    .onFailure { logger.warn("Cannot read {}: {}", file, it.message) }
                    .getOrNull()
            }
        val timings = Timings(suites, packageRoot.get())
        timings.text(title.get()).forEach(logger::lifecycle)
        markdownFile.get().asFile.writeText(timings.markdown(title.get()))
    }

    private fun readSuite(file: File): Suite {
        val factory =
            DocumentBuilderFactory.newInstance().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
        val suite = factory.newDocumentBuilder().parse(file).documentElement
        val cases = suite.getElementsByTagName("testcase")
        // a suite with a display name is named by it; its cases, and its file, keep the class's own name
        val className =
            (cases.item(0) as Element?)?.getAttribute("classname")?.takeIf(String::isNotEmpty)
                ?: file.name.removePrefix("TEST-").removeSuffix(".xml")
        return Suite(
            className = className,
            tests = suite.getAttribute("tests").toIntOrNull() ?: 0,
            seconds = suite.getAttribute("time").toDoubleOrNull() ?: 0.0,
            start = instant(suite.getAttribute("timestamp")),
            cases =
                (0 until cases.length).map { i ->
                    val case = cases.item(i) as Element
                    Case(case.getAttribute("name"), case.getAttribute("time").toDoubleOrNull() ?: 0.0)
                },
        )
    }

    private data class Suite(
        val className: String,
        val tests: Int,
        val seconds: Double,
        val start: Instant?,
        val cases: List<Case>,
    )

    private data class Case(val name: String, val seconds: Double)

    /** A group of tests and the time they took. */
    private data class Share(val name: String, val tests: Int, val seconds: Double)

    private class Timings(private val suites: List<Suite>, private val root: String) {
        val tests = suites.sumOf(Suite::tests)
        val seconds = suites.sumOf(Suite::seconds)

        /** From the first suite's start to the last one's end; the forks run their suites side by side. */
        val wall: Double =
            suites
                .mapNotNull { suite -> suite.start?.let { it to it.plusNanos((suite.seconds * 1e9).toLong()) } }
                .takeIf(List<*>::isNotEmpty)
                ?.let { spans ->
                    Duration.between(spans.minOf { it.first }, spans.maxOf { it.second }).toMillis() / 1000.0
                }
                ?: seconds

        val byArea = shares { area(it.className) }
        val byPrefix = shares { prefix(it.className) }
        val slowestClasses = suites.sortedByDescending(Suite::seconds).take(SLOWEST)
        val slowestTests =
            suites
                .flatMap { suite -> suite.cases.map { local(suite.className) + "." + it.name to it.seconds } }
                .sortedByDescending { it.second }
                .take(SLOWEST)

        fun text(title: String): List<String> =
            buildList {
                add("$title timings: $tests tests in ${time(wall)} wall, ${time(seconds)} of test time ${parallel()}")
                add("  by area:")
                byArea.forEach { add("    ${row(it)}") }
                add("  by class-name prefix:")
                byPrefix.forEach { add("    ${row(it)}") }
                add("  slowest classes:")
                slowestClasses.forEach {
                    add("    %9s  %s (%d tests)".format(time(it.seconds), local(it.className), it.tests))
                }
                add("  slowest tests:")
                slowestTests.forEach { add("    %9s  %s".format(time(it.second), it.first)) }
            }

        fun markdown(title: String): String =
            buildString {
                appendLine("### $title timings")
                appendLine()
                appendLine("$tests tests in ${time(wall)} wall, ${time(seconds)} of test time ${parallel()}.")
                appendLine()
                table("Area", byArea)
                table("Class-name prefix", byPrefix)
                appendLine("| Slowest classes | Tests | Time |")
                appendLine("| --- | ---: | ---: |")
                slowestClasses.forEach {
                    appendLine("| `${local(it.className)}` | ${it.tests} | ${time(it.seconds)} |")
                }
                appendLine()
                appendLine("| Slowest tests | Time |")
                appendLine("| --- | ---: |")
                slowestTests.forEach { appendLine("| `${it.first}` | ${time(it.second)} |") }
                appendLine()
            }

        private fun StringBuilder.table(heading: String, shares: List<Share>) {
            appendLine("| $heading | Tests | Time | Share |")
            appendLine("| --- | ---: | ---: | ---: |")
            shares.forEach { appendLine("| ${it.name} | ${it.tests} | ${time(it.seconds)} | ${percent(it.seconds)} |") }
            appendLine()
        }

        private fun shares(key: (Suite) -> String): List<Share> =
            suites
                .groupBy(key)
                .map { (name, group) -> Share(name, group.sumOf(Suite::tests), group.sumOf(Suite::seconds)) }
                .sortedByDescending(Share::seconds)

        private fun row(share: Share) =
            "%-22s %5d tests %9s %4s".format(share.name, share.tests, time(share.seconds), percent(share.seconds))

        private fun parallel() = if (wall > 0) "(%.1fx in parallel)".format(seconds / wall) else ""

        private fun percent(part: Double) = if (seconds > 0) "%d%%".format((100 * part / seconds).toInt()) else "-"

        /** The class name without [root], as `adapter.XdkRenameTest`. */
        private fun local(className: String) = className.removePrefix("$root.")

        /** The package segment after [root], such as `adapter`, or `(root)` for a class directly in it. */
        private fun area(className: String) =
            when {
                !className.startsWith("$root.") -> "(other)"
                '.' in local(className) -> local(className).substringBefore('.')
                else -> "(root)"
            }

        /** The first word of the class, or of the class a nested one is in, such as `Xdk` for `XdkRenameTest`. */
        private fun prefix(className: String) =
            className.substringAfterLast('.').substringBefore('$').let { PREFIX.find(it)?.value ?: it }
    }

    private companion object {
        const val SLOWEST = 10

        /** Gradle writes a suite's start in UTC, as `2026-12-03T16:53:27.226Z`; older writers leave out the zone. */
        fun instant(timestamp: String): Instant? =
            runCatching { Instant.parse(timestamp) }
                .recoverCatching { LocalDateTime.parse(timestamp).toInstant(ZoneOffset.UTC) }
                .getOrNull()

        val PREFIX = Regex("^[A-Z][a-z0-9]*")

        fun time(seconds: Double): String =
            when {
                seconds < 60 -> "%.1fs".format(seconds)
                else -> "%dm %02ds".format((seconds / 60).toInt(), seconds.toInt() % 60)
            }
    }
}
