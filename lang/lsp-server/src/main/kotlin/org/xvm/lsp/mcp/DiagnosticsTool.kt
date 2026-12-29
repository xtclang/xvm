package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File

/**
 * `xtc_diagnostics`: the workspace's problems as an editor shows them, from a workspace pull of the language server
 * once it knows the files as they are on disk ([McpWorkspace.ready]). Files with errors come before those with only
 * warnings, and each file's problems in the order of their lines; a list cut at `limit` or at [TEXT_LIMIT] leaves out
 * the least severe, and says how to narrow it. No problems is said of the files that were compiled, which it counts; what
 * was asked for and not compiled is named, and so is a module whose errors elsewhere keep what was asked for from being
 * checked whole.
 */
internal fun diagnosticsTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_DIAGNOSTICS, "Ecstasy diagnostics", DESCRIPTION, DiagnosticsArguments) { call ->
        val least = call[severity]
        val limit = call[limit]
        val paths = call[paths].map(roots::resolve)
        val detail = call[detail]
        val server = workspace.ready(call)
        call.progress(1.0, message = "Compiling the workspace")
        val report = server.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())).answer()
        server.checkCompiled()

        fun asked(file: File?): Boolean = paths.isEmpty() || (file != null && paths.any(file::startsWith))
        // the report has every document that was compiled, one without problems too
        val (compiled, others) =
            report.items
                .mapNotNull { it.left }
                .map { document -> CompiledSource(document.uri, XdkSources.file(document.uri), document.items) }
                .partition { asked(it.file) }
        val uncompiled = server.uncompiled()
        val known = compiled.map { it.file } + (uncompiled.duplicates.flatten() + uncompiled.unowned).map(XdkSources::file)
        val absent = paths.filter { path -> known.none { it?.startsWith(path) == true } }
        val notCompiled =
            roots.notCompiled(uncompiled) { asked(XdkSources.file(it)) } +
                absent.joinToString("") { "Not compiled: `${roots.shown(it)}`, as no module of the workspace has a source there.\n" }
        val elsewhere = if (others.isEmpty()) "" else server.elsewhere(compiled, others, roots)
        val problems = compiled.flatMap { it.problems(roots) }
        ToolResult.text(server.listing(problems, compiled.size, elsewhere, notCompiled, least, limit, detail, paths.isNotEmpty()))
    }

/** A source that was compiled, in [file], with what the compiler found in it. */
private class CompiledSource(
    val uri: String,
    val file: File?,
    private val diagnostics: List<Diagnostic>,
) {
    fun problems(roots: Roots): List<Problem> = diagnostics.map { Problem(uri, roots.shown(uri), it) }
}

/**
 * A line for each module with sources among those [asked] for and errors in the [others]: a compile that ends at an error,
 * as at one of syntax, or before it starts, for a module that this one imports, checks no other source of it whole.
 */
private fun XtcLanguageServer.elsewhere(
    asked: List<CompiledSource>,
    others: List<CompiledSource>,
    roots: Roots,
): String {
    val failed = others.filter { document -> document.problems(roots).any { it.severity == DiagnosticSeverity.Error } }
    if (failed.isEmpty()) return ""
    return compilerSourceModules().answer().sortedBy { it.name }.joinToString("") { module ->
        val root = XdkSources.file(module.uri)
        val folder = root?.let { File(it.parentFile, it.nameWithoutExtension) }

        fun has(document: CompiledSource) =
            document.file != null && (document.file == root || folder?.let(document.file::startsWith) == true)
        val errors = failed.filter(::has).flatMap { it.problems(roots) }.filter { it.severity == DiagnosticSeverity.Error }
        if (errors.isEmpty() || asked.none(::has)) {
            ""
        } else {
            val first = errors.sortedWith(PLACES).first()
            "Not checked whole: module `${module.name}` has ${counted(errors.size, "error")} outside the given paths, " +
                "the first at `${first.path}:${first.diagnostic.range.start.line + 1}:${first.diagnostic.range.start.character + 1}`.\n"
        }
    }
}

/** A [diagnostic] of the document at [uri], which the tools show as [path]. */
private class Problem(
    val uri: String,
    val path: String,
    val diagnostic: Diagnostic,
) {
    /** An omitted severity is an error's, as an editor shows it. */
    val severity: DiagnosticSeverity get() = diagnostic.severity ?: DiagnosticSeverity.Error
}

/** Problems by file, and in the order of their places in it. */
private val PLACES: Comparator<Problem> =
    compareBy<Problem>({ it.path }, { it.uri })
        .thenBy { it.diagnostic.range.start.line }
        .thenBy { it.diagnostic.range.start.character }

/**
 * The [problems] of the files that were compiled, [compiled] of them, down to the severity [least], under a header that
 * counts them and says what keeps those files from being checked whole, [elsewhere], and what was [notCompiled].
 */
private fun XtcLanguageServer.listing(
    problems: List<Problem>,
    compiled: Int,
    elsewhere: String,
    notCompiled: String,
    least: DiagnosticSeverity,
    limit: Int,
    detail: Detail,
    narrowed: Boolean,
): String {
    val where = if (narrowed) "in the given paths" else "in the workspace"
    if (compiled == 0 && notCompiled.isEmpty()) return "Nothing was compiled: no Ecstasy module was found $where."
    if (compiled == 0) return "Nothing was compiled $where.\n$notCompiled".trimEnd()
    val listed = problems.filter { it.severity <= least }
    if (listed.isEmpty()) {
        val kinds = SEVERITIES.values.filter { it <= least }.joined("or") { NAMES.getValue(it).many }
        val checked = if (elsewhere.isEmpty()) "in ${counted(compiled, "file")} compiled" else "but not all is checked"
        return "No $kinds $where, $checked.${leftOut(problems, least)}\n$elsewhere$notCompiled".trimEnd()
    }
    val counts = listed.groupingBy { it.severity }.eachCount().toSortedMap()
    val header =
        counts.entries.toList().joined { (severity, count) -> counted(count, NAMES.getValue(severity)) } +
            " in ${counted(
                listed.distinctBy { it.uri }.size,
                "file",
            )} $where, of $compiled compiled.${leftOut(problems, least)}\n$elsewhere$notCompiled"
    // the most severe are kept, each file's first with its path
    val sorted = listed.sortedWith(compareBy(Problem::severity).then(PLACES))
    val heads = sorted.distinctBy { it.uri }.toSet()
    val sources = mutableMapOf<String, List<String>>()
    val kept =
        sorted
            .take(limit)
            .asSequence()
            .map { it to entry(it, if (detail == Detail.FULL) sources.getOrPut(it.uri) { sourceLines(it.uri) } else emptyList()) }
            .fitting(TEXT_LIMIT - header.length) { (problem, text) -> text.length + if (problem in heads) problem.path.length + 2 else 0 }
    val notice =
        when {
            kept.size == listed.size -> ""

            else ->
                "Listed: ${kept.size} of ${listed.size}, the most severe. Narrow with `paths` or `severity`" +
                    when {
                        kept.size == limit -> if (limit < LIMITS.last) ", or raise `limit`.\n" else ".\n"
                        detail == Detail.FULL -> ", or give `detail` concise, which leaves out the source lines.\n"
                        else -> ".\n"
                    }
        }
    val files =
        kept.groupBy { (problem) -> problem.uri }.values.map { file ->
            file
                .sortedWith(compareBy({ it.first.diagnostic.range.start.line }, { it.first.diagnostic.range.start.character }))
                .joinToString("", prefix = "\n${file.first().first.path}\n") { (_, text) -> text }
        }
    return header + notice + files.joinToString("")
}

/** A diagnostic's lines: `line:column severity code: message`, 1-based, then its source line from [lines]. */
private fun entry(
    problem: Problem,
    lines: List<String>,
): String {
    val start = problem.diagnostic.range.start
    val code =
        problem.diagnostic.code
            ?.get()
            ?.toString()
    // the compiler's message starts with its code, which the line has already
    val message =
        problem.diagnostic.message
            .map({ it }, { it.value })
            .removePrefix("$code: ")
            .lines()
            .joinToString(" ")
            .trim()
            .cut(MESSAGE_LIMIT)
    val source =
        lines
            .getOrNull(start.line)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { "    ${it.cut(SOURCE_LINE_LIMIT)}\n" }
            .orEmpty()
    val severity = NAMES.getValue(problem.severity).one
    return "  ${start.line + 1}:${start.character + 1} $severity${code?.let { " $it" }.orEmpty()}: $message\n$source"
}

/** What the severity [least] leaves out of [problems], as a sentence that starts with a space, or nothing. */
private fun leftOut(
    problems: List<Problem>,
    least: DiagnosticSeverity,
): String {
    val counts =
        problems
            .filter { it.severity > least }
            .groupingBy { it.severity }
            .eachCount()
            .toSortedMap()
    if (counts.isEmpty()) return ""
    val severity = counts.lastKey()
    return " Below ${NAMES.getValue(least).one}, not listed: " +
        counts.entries.toList().joined { (it, count) -> counted(count, NAMES.getValue(it)) } +
        "; `severity`: `${SEVERITIES.entries.first { it.value == severity }.key}` lists them."
}

/** The items as words: "a", "a and b", "a, b and c", or with another [conjunction]. */
private fun <T> List<T>.joined(
    conjunction: String = "and",
    word: (T) -> String,
): String =
    when (size) {
        0, 1 -> joinToString(transform = word)
        else -> dropLast(1).joinToString(", ", transform = word) + " $conjunction " + word(last())
    }

private fun counted(
    count: Int,
    noun: Noun,
): String = counted(count, noun.one, noun.many)

/** A severity's name, for one of it and for many. */
private class Noun(
    val one: String,
    val many: String,
)

/** The `severity` argument's values, by the least severe that each lists. */
private val SEVERITIES =
    mapOf(
        "error" to DiagnosticSeverity.Error,
        "warning" to DiagnosticSeverity.Warning,
        "information" to DiagnosticSeverity.Information,
        "hint" to DiagnosticSeverity.Hint,
    )

/** Each severity's name, one and many. */
private val NAMES =
    mapOf(
        DiagnosticSeverity.Error to Noun("error", "errors"),
        DiagnosticSeverity.Warning to Noun("warning", "warnings"),
        DiagnosticSeverity.Information to Noun("information", "information"),
        DiagnosticSeverity.Hint to Noun("hint", "hints"),
    )

/** How many problems an answer may be asked to list at most. */
private val LIMITS = 1..1000

private const val DESCRIPTION =
    "Compiles the workspace's Ecstasy modules from the files as they are on disk now, and lists their problems by " +
        "file: each with its line:column (1-based), severity, code and message, and the source line. Files with " +
        "errors come first. A file that no module has is named as not compiled. A module's later checks run once its " +
        "earlier errors are gone, so with `paths`, errors elsewhere in a module are named too. " +
        "Call it after every edit. `severity` is the least severe kind that it lists, for information or hints too, " +
        "or only errors. `paths` narrows it to files or folders, absolute or relative to a workspace folder. " +
        "`limit` bounds how many it lists; a cut list says what it left out. " +
        "`detail` concise leaves out the source lines."

private object DiagnosticsArguments : ToolArguments() {
    val paths by strings(
        "Files or folders whose problems to list, absolute or relative to a workspace folder; all when it is empty.",
    ).default(emptyList())
    val severity by choice(SEVERITIES, "The least severe kind to list.").default(DiagnosticSeverity.Warning)
    val limit by integer(LIMITS, "How many problems to list at most.").default(100)
    val detail by choice<Detail>(
        "full gives each problem's source line; concise only its line:column, code and message.",
    ).default(Detail.FULL)
}
