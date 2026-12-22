import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.nio.file.Path

/**
 * Checks the verifier's experimental API reports against the experimental APIs that the plugin accepts, one entry per
 * API with the reason it is used. The verifier's ignored-problems file filters compatibility problems only, not API
 * usages, and failing on experimental API fails on every use, so neither lets the accepted uses pass and a new one fail.
 * A use that no entry accepts fails here, named with the class that uses it, and so does an entry that no report uses
 * any more, so that the list shrinks as the uses do.
 */
@DisableCachingByDefault(because = "Reads the verifier's reports, which is cheaper than caching the result")
abstract class VerifyPluginExperimentalApis : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val reportsDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val acceptedApis: RegularFileProperty

    /** Each IDE's uses of experimental API, and the uses that each entry accepts. */
    @get:OutputFile
    abstract val summary: RegularFileProperty

    @TaskAction
    fun verify() {
        val accepted = acceptedApis.get().asFile
        val uses = ExperimentalApiPolicy.verify(reportsDirectory.get().asFile.toPath(), accepted.readLines(), accepted.name)
        summary.get().asFile.writeText(uses.summary(accepted.name))
        logger.lifecycle(
            "Plugin experimental API check: {}; all accepted by {} entries of {}",
            uses.byIde.entries.joinToString { (ide, count) -> "$count uses in $ide" },
            uses.byEntry.size,
            accepted.name,
        )
    }
}

/** The uses of experimental API in each IDE's report, and how many of each IDE's each entry accepts. */
internal data class ExperimentalApiUses(
    val byIde: Map<String, Int>,
    val byEntry: Map<String, Map<String, Int>>,
) {
    fun summary(policy: String): String =
        buildString {
            appendLine("# Uses of experimental API in the Plugin Verifier's reports, by IDE and by the entry of $policy that accepts them")
            byIde.forEach { (ide, count) -> appendLine("$ide $count") }
            appendLine()
            byEntry.forEach { (entry, uses) -> appendLine("$entry ${uses.entries.joinToString(" ") { (ide, count) -> "$ide:$count" }}") }
        }
}

/**
 * Matches the verifier's experimental API usages against entries that each name a class, which covers its members and
 * nested classes, or a class's member, with the reason after `=`. Unfamiliar report lines and incomplete reports fail.
 */
internal object ExperimentalApiPolicy {
    private val USAGE =
        Regex(
            "Experimental API (\\w+) (.+?) is [a-z]+(?: [a-z]+)* (?:in|by) (?:class |interface )?(.+?)\\. " +
                "This \\w+ can be changed in a future release leading to incompatibilities",
        )
    private val ENTRY = Regex("[\\w$]+(?:\\.[\\w$]+)+(?:\\.<init>)?")
    private val COUNT = Regex("(\\d+) usages? of experimental API")

    /** A use of [api], the class or member that the report names, by [user], the top-level class whose code uses it. */
    private data class Use(
        val ide: String,
        val api: String,
        val user: String,
    )

    fun verify(
        reports: Path,
        policy: List<String>,
        name: String,
    ): ExperimentalApiUses {
        val entries = entries(policy, name)
        val verdicts = reports.toFile().walkTopDown().filter { it.name == "verification-verdict.txt" }.sortedBy { it.path }.toList()
        check(verdicts.isNotEmpty()) { "No Plugin Verifier verdicts found in $reports" }
        val byIde = sortedMapOf<String, Int>()
        val uses =
            verdicts.flatMap { verdict ->
                // <reports>/<IDE>/plugins/<plugin id>/<plugin version>/verification-verdict.txt
                val ide = reports.relativize(verdict.toPath()).getName(0).toString()
                val count = COUNT.find(verdict.readText())?.groupValues?.get(1)?.toInt() ?: 0
                val report = verdict.resolveSibling("experimental-api-usages.txt")
                val lines = if (report.isFile) report.readLines().filter(String::isNotBlank) else emptyList()
                check(lines.size == count) { "Incomplete experimental API report beside $verdict: expected $count, found ${lines.size}" }
                byIde.merge(ide, count, Int::plus)
                lines.map { line ->
                    val (type, symbol, location) =
                        checkNotNull(USAGE.matchEntire(line.trim())) { "Unrecognized experimental API usage in $report:\n$line" }.destructured
                    Use(ide, api(type, symbol), user(location))
                }
            }
        val unknown = uses.filter { use -> entries.none { covers(it, use.api) } }
        val unused = entries.filter { entry -> uses.none { covers(entry, it.api) } }
        check(unknown.isEmpty() && unused.isEmpty()) {
            buildList {
                if (unknown.isNotEmpty()) {
                    add("Experimental API that $name does not accept; use a stable API, or add an entry with the reason the plugin needs it:")
                    unknown
                        .groupBy({ "${it.api}, used in ${it.user}" }, Use::ide)
                        .toSortedMap()
                        .forEach { (use, ides) -> add("  $use (${ides.distinct().sorted().joinToString()})") }
                }
                if (unused.isNotEmpty()) {
                    add("Entries of $name that no verifier report uses any more; remove them:")
                    unused.forEach { add("  $it") }
                }
            }.joinToString("\n")
        }
        val byEntry =
            entries
                .associateWith { entry -> byIde.keys.associateWith { ide -> uses.count { it.ide == ide && covers(entry, it.api) } }.filterValues { it > 0 } }
                .toSortedMap()
        return ExperimentalApiUses(byIde, byEntry)
    }

    /** The entries' APIs, each with a reason, none twice and none covered by another. */
    private fun entries(
        policy: List<String>,
        name: String,
    ): List<String> {
        val entries =
            policy.map(String::trim).filter { it.isNotEmpty() && !it.startsWith('#') }.map { line ->
                val api = line.substringBefore('=').trim()
                require('=' in line && line.substringAfter('=').isNotBlank()) { "An entry of $name gives no reason after '=': $line" }
                require(ENTRY.matches(api)) { "An entry of $name names a class or a member, without wildcards or parameters: $line" }
                api
            }
        val duplicates = entries.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        require(duplicates.isEmpty()) { "Entries of $name that are listed twice: ${duplicates.joinToString()}" }
        val covered = entries.filter { entry -> entries.any { it != entry && covers(it, entry) } }
        require(covered.isEmpty()) { "Entries of $name that another entry covers: ${covered.joinToString()}" }
        return entries
    }

    /** Whether [entry], a class or a member, covers [api]: it is the API, or the class of the member or nested class. */
    private fun covers(
        entry: String,
        api: String,
    ) = api == entry || api.startsWith("$entry.") || api.startsWith("$entry$")

    /** The class that [symbol] names, or a member's class and name without its signature. */
    private fun api(
        type: String,
        symbol: String,
    ) = when (type) {
        "method", "constructor" -> symbol.substringBefore('(')
        "field" -> symbol.substringBefore(" : ")
        else -> symbol.substringBefore('<')
    }

    /**
     * The top-level class of the method, field or class that [location] names: its first capitalized name. The verifier
     * writes a nested class's name with a dot, `EmbeddedBuild.start.progress$1`, and a lambda's method with a dollar.
     */
    private fun user(location: String): String {
        val names = location.substringBefore('(').substringBefore(" : ").split('.')
        val top = names.indexOfFirst { it.firstOrNull()?.isUpperCase() == true }
        return if (top < 0) names.joinToString(".") else names.take(top + 1).joinToString(".").substringBefore('$')
    }
}
