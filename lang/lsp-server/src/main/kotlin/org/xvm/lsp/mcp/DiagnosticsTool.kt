package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import java.io.File
import java.io.IOException

/**
 * `xtc_diagnostics`: the workspace's problems as an editor shows them, from a workspace pull of the language server
 * once it knows the files as they are on disk ([McpWorkspace.ready]). Errors come before warnings, and each file's
 * problems in the order of their lines; a list cut at `limit` or at [TEXT_LIMIT] says how to narrow it.
 */
internal fun diagnosticsTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool("xtc_diagnostics", "Ecstasy diagnostics", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val least = SEVERITIES.getValue(arguments.choice("severity", "warning", SEVERITIES.keys))
        val limit = arguments.integer("limit", DEFAULT_LIMIT, 1..MAX_LIMIT)
        val paths = arguments.strings("paths").map(roots::resolve)
        val server = workspace.ready(call)
        call.progress(1.0, message = "Compiling the workspace")
        val report = server.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())).get()
        val problems =
            report.items
                .mapNotNull { it.left }
                .flatMap { document -> document.items.map { Problem(document.uri, Roots.file(document.uri), it) } }
                .filter { problem -> paths.isEmpty() || paths.any { problem.file?.toPath()?.startsWith(it.toPath()) == true } }
        ToolResult.text(listing(problems, least, limit, roots, paths.isNotEmpty()))
    }

/** A diagnostic of the document at [uri], whose [file] it is when it is one. */
private class Problem(
    val uri: String,
    val file: File?,
    val diagnostic: Diagnostic,
) {
    /** An omitted severity is an error's, as an editor shows it. */
    val severity: DiagnosticSeverity get() = diagnostic.severity ?: DiagnosticSeverity.Error
}

private fun listing(
    problems: List<Problem>,
    least: DiagnosticSeverity,
    limit: Int,
    roots: Roots,
    narrowed: Boolean,
): String {
    val listed = problems.filter { it.severity <= least }
    val where = if (narrowed) "in the given paths" else "in the workspace"
    if (listed.isEmpty()) {
        val kinds = SEVERITIES.values.filter { it <= least }.joined("or") { NAMES.getValue(it).second }
        return "No $kinds $where.${leftOut(problems, least)}"
    }
    val sorted =
        listed.sortedWith(
            compareBy<Problem>({ it.severity }, { roots.shown(it.uri) })
                .thenBy { it.diagnostic.range.start.line }
                .thenBy { it.diagnostic.range.start.character },
        )
    val text = StringBuilder()
    val counts = listed.groupingBy { it.severity }.eachCount().toSortedMap()
    val files = listed.distinctBy { it.uri }.size
    text.append(counts.entries.toList().joined { (severity, count) -> counted(count, NAMES.getValue(severity)) })
    text.append(" in ${counted(files, "file")} $where.").append(leftOut(problems, least)).append('\n')
    val shown = mutableListOf<Problem>()
    val lines = mutableMapOf<String, List<String>>()
    val body = StringBuilder()
    for ((uri, group) in sorted.take(limit).groupBy { it.uri }.toSortedMap(compareBy { roots.shown(it) })) {
        val block =
            buildString {
                append('\n').append(roots.shown(uri)).append('\n')
                group.sortedBy { it.diagnostic.range.start.line }.forEach { append(entry(it, lines)) }
            }
        if (text.length + body.length + block.length > TEXT_LIMIT) break
        body.append(block)
        shown += group
    }
    if (shown.size < listed.size) {
        text.append(
            "Listed: ${shown.size} of ${listed.size}, most severe first. " +
                "Narrow with `paths` or `severity`" + if (shown.size == limit) ", or raise `limit`.\n" else ".\n",
        )
    }
    return text.append(body).toString()
}

/** A diagnostic's lines: `line:column severity code: message`, 1-based, then its source line, from [lines]' cache. */
private fun entry(
    problem: Problem,
    lines: MutableMap<String, List<String>>,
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
            .getOrPut(problem.uri) {
                try {
                    problem.file?.readLines().orEmpty()
                } catch (_: IOException) {
                    emptyList()
                }
            }.getOrNull(start.line)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { "    ${it.cut(EXCERPT_LIMIT)}\n" }
            .orEmpty()
    return "  ${start.line + 1}:${start.character + 1} ${NAMES.getValue(
        problem.severity,
    ).first}${code?.let { " $it" }.orEmpty()}: $message\n$source"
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
    return " Below ${NAMES.getValue(least).first}, not listed: " +
        counts.entries.toList().joined { (it, count) -> counted(count, NAMES.getValue(it)) } +
        "; `severity`: `${SEVERITIES.entries.first { it.value == severity }.key}` lists them."
}

/** The items as words: "a", "a and b", "a, b and c", or with another [conjunction]. */
private fun <T> List<T>.joined(
    conjunction: String = "and",
    word: (T) -> String,
): String =
    if (size <=
        1
    ) {
        joinToString(transform = word)
    } else {
        dropLast(1).joinToString(", ", transform = word) + " $conjunction " + word(last())
    }

private fun String.cut(limit: Int): String = if (length <= limit) this else take(limit - 1) + "…"

private fun counted(
    count: Int,
    names: Pair<String, String>,
): String = counted(count, names.first, names.second)

/** The `severity` argument's values, by the least severe that each lists. */
private val SEVERITIES =
    linkedMapOf(
        "error" to DiagnosticSeverity.Error,
        "warning" to DiagnosticSeverity.Warning,
        "information" to DiagnosticSeverity.Information,
        "hint" to DiagnosticSeverity.Hint,
    )

/** Each severity's name, one and many. */
private val NAMES =
    mapOf(
        DiagnosticSeverity.Error to ("error" to "errors"),
        DiagnosticSeverity.Warning to ("warning" to "warnings"),
        DiagnosticSeverity.Information to ("information" to "information"),
        DiagnosticSeverity.Hint to ("hint" to "hints"),
    )

private const val DEFAULT_LIMIT = 100
private const val MAX_LIMIT = 1000

/** The most characters of a listing, below a host's warning for a long result. */
private const val TEXT_LIMIT = 20_000
private const val MESSAGE_LIMIT = 300
private const val EXCERPT_LIMIT = 160

private const val DESCRIPTION =
    "Compiles the workspace's Ecstasy modules from the files as they are on disk now, and lists their problems by " +
        "file: each with its line:column (1-based), severity, code and message, and the source line. Errors come " +
        "first. Call it after every edit. By default it lists errors and warnings; `severity` lists down to " +
        "information or hints, or only errors. `paths` narrows it to files or folders, absolute or relative to a " +
        "workspace folder. `limit` bounds how many it lists (100 by default); a cut list says what it left out."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "paths": {
          "type": "array",
          "items": {"type": "string"},
          "description": "Files or folders whose problems to list, absolute or relative to a workspace folder; all by default."
        },
        "severity": {
          "type": "string",
          "enum": ["error", "warning", "information", "hint"],
          "description": "The least severe kind to list; warning by default."
        },
        "limit": {
          "type": "integer",
          "minimum": 1,
          "maximum": 1000,
          "description": "How many problems to list at most; 100 by default."
        }
      },
      "additionalProperties": false
    }
    """.trimIndent()
