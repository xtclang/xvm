package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.BuiltModule
import java.io.File

/**
 * `xtc_build`: the language server's embedded build (`xtc/build`), of the files as they are on disk, or as an editor has
 * them open ([McpWorkspace.ready]): every module, a workspace folder's, or one module and those it depends on, into the server's
 * memory, and with `write` to .xtc files too, as an editor's Build writes them. It says each module's outcome and the
 * build's errors and warnings, one line each, up to [PROBLEM_LINES]. A cancelled call cancels the build.
 */
internal fun buildTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_BUILD, "Ecstasy build", DESCRIPTION, SCHEMA, BUILDS) { call ->
        val arguments = call.arguments
        val module = arguments.get("module")?.let { arguments.text("module") }
        val folder = arguments.get("folder")?.let { arguments.text("folder") }?.let { folder(it, roots) }
        if (module != null && folder != null) throw ToolError("Give `module` or `folder`, or neither for every module.")
        val rebuild = arguments.flag("rebuild")
        val write = arguments.flag("write")
        val server = workspace.ready(call)
        module?.let(server::sourceModule)
        val what = module?.let { "`$it`" } ?: folder?.let { "the modules of `${roots.shown(it)}`" } ?: "the workspace's modules"
        call.progress(1.0, message = "Building $what")
        val built = server.build(BuildParams(module, rebuild, folder?.toURI()?.toString(), write)).answer()
        ToolResult.text(buildReport(built, roots))
    }

/** The workspace folder that [path] names; a tool error for another folder or a file. */
private fun folder(
    path: String,
    roots: Roots,
): File =
    roots.resolve(path).takeIf { it in roots.folders }
        ?: throw ToolError("`$path` is no workspace folder; they are ${roots.folders.joinToString { "`${it.path}`" }}.")

/** The build as the tools say it: its outcome, then each module's, then its errors and warnings. */
internal fun buildReport(
    build: BuildResponse,
    roots: Roots,
): String {
    val modules = build.modules
    if (modules.isEmpty()) return "Nothing was built: there are no source modules to build."
    val failed = modules.count { !it.succeeded && !it.skipped }
    val skipped = modules.count { it.skipped }
    val outcome =
        when {
            build.cancelled -> "The build was cancelled."

            build.succeeded -> "The build succeeded: ${counted(modules.size, "module")}."

            else ->
                "The build failed: $failed of ${counted(modules.size, "module")} did not compile" +
                    if (skipped > 0) ", and $skipped were not built." else "."
        }
    val problems =
        build.diagnostics
            .flatMap { document -> document.diagnostics.map { document.uri to it } }
            .filter { (_, diagnostic) -> (diagnostic.severity ?: BuildDiagnostic.ERROR) <= BuildDiagnostic.WARNING }
            .sortedWith(
                compareBy({ it.second.severity ?: BuildDiagnostic.ERROR }, { roots.shown(it.first) }, { it.second.range.start.line }),
            )
    return buildString {
        appendLine(outcome)
        modules.forEach { appendLine(line(it, roots)) }
        if (problems.isNotEmpty()) {
            val errors = problems.count { (it.second.severity ?: BuildDiagnostic.ERROR) == BuildDiagnostic.ERROR }
            val warnings = problems.size - errors
            val counts =
                listOfNotNull(
                    errors.takeIf { it > 0 }?.let { counted(it, "error") },
                    warnings.takeIf { it > 0 }?.let { counted(it, "warning") },
                )
            appendLine().appendLine(counts.joinToString(" and ") + ":")
            problems.take(PROBLEM_LINES).forEach { (uri, diagnostic) -> appendLine(problem(roots.shown(uri), diagnostic)) }
            val more = if (problems.size > PROBLEM_LINES) "${problems.size - PROBLEM_LINES} more; " else ""
            appendLine("${more}$XTC_DIAGNOSTICS lists the problems with their source lines.")
        }
    }
}

/** A module's outcome: `✓` and the file it was written to, if any, `✗`, or `-` for one not built, as one that it depends on failed. */
private fun line(
    module: BuiltModule,
    roots: Roots,
): String =
    when {
        module.succeeded ->
            "  ✓ ${module.name}" + module.artifact?.let { "  ${roots.shown(File(it))}" }.orEmpty() +
                if (module.reused) ", reused: an earlier compile had the same sources" else ""

        module.skipped -> "  - ${module.name}  not built, as a module that it depends on failed"

        else -> "  ✗ ${module.name}"
    }

/** A problem on one line: `path:line:column severity code: message`, 1-based. */
private fun problem(
    path: String,
    diagnostic: BuildDiagnostic,
): String {
    val start = diagnostic.range.start
    val severity = if ((diagnostic.severity ?: BuildDiagnostic.ERROR) == BuildDiagnostic.ERROR) "error" else "warning"
    val code = diagnostic.code
    // the compiler's message starts with its code, which the line has already
    val message =
        diagnostic.message
            .removePrefix("$code: ")
            .lines()
            .joinToString(" ")
            .trim()
            .cut(MESSAGE_LIMIT)
    return "  $path:${start.line + 1}:${start.character + 1} $severity${code?.let { " $it" }.orEmpty()}: $message"
}

/** A build writes nothing but, with `write`, the embedded output, the same for the same sources. */
private val BUILDS = ToolHints(readOnly = false, destructive = false, idempotent = true, openWorld = false)

private const val PROBLEM_LINES = 20
private const val MESSAGE_LIMIT = 300

private const val DESCRIPTION =
    "Builds the workspace's Ecstasy modules: compiles them with the XDK that the language server bundles, into the " +
        "server's memory, which $XTC_RUN and $XTC_TEST reuse, and says each module's outcome and the build's " +
        "errors and warnings. `write` also writes them as .xtc files to each workspace folder's build folder, as an " +
        "editor's Build does, for use outside the server, and names each file. `module` builds a module, as $XTC_STATUS " +
        "lists it, and those it depends on; `folder` a workspace folder's modules; neither, every module. A module whose sources and " +
        "dependencies an earlier compile had is reused, unless `rebuild`. It builds the files as they " +
        "are on disk. A folder whose Gradle build has another XDK, or whose modules replace the XDK's own, is refused, " +
        "with the reason: build it with Gradle."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "module": {
          "type": "string",
          "minLength": 1,
          "description": "A module's name, as $XTC_STATUS lists it: it and the modules that it depends on are built."
        },
        "folder": {
          "type": "string",
          "minLength": 1,
          "description": "A workspace folder, relative or absolute, whose modules are built, instead of module."
        },
        "rebuild": {
          "type": "boolean",
          "description": "Compile every module again, even one whose sources an earlier compile had; false by default."
        },
        "write": {
          "type": "boolean",
          "description": "Write the modules as .xtc files too, for use outside the server; false by default."
        }
      },
      "additionalProperties": false
    }
    """.trimIndent()
