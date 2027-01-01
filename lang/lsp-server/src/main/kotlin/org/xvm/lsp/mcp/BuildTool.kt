package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.BuiltModule
import java.io.File

/**
 * `xtc_build`: the language server's embedded build (`xtc/build`), of the files as they are on disk: every module, a
 * workspace folder's, or one module and those it depends on, into the server's memory, and with `write` to .xtc files
 * too, as an editor's Build writes them. It says each module's outcome and the build's errors and warnings, one line
 * each, up to [PROBLEM_LINES]. A cancelled call cancels the build.
 */
internal fun buildTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_BUILD, "Ecstasy build", DESCRIPTION, BuildArguments, BUILDS) { call ->
        val module = call[module]
        val folder = call[folder]?.let { folder(it, roots) }
        if (module != null && folder != null) throw ToolError("Give `module` or `folder`, or neither for every module.")
        val server = workspace.ready(call)
        server.checkCompiled()
        module?.let(server::sourceModule)
        val what = module?.let { "`$it`" } ?: folder?.let { "the modules of `${roots.shown(it)}`" } ?: "the workspace's modules"
        call.progress(1.0, message = "Building $what")
        val built = server.build(BuildParams(module, call[rebuild], folder?.toURI()?.toString(), call[write])).answer()
        val left =
            if (module != null) {
                ""
            } else {
                roots.notCompiled(server.uncompiled()) { uri -> folder == null || XdkSources.file(uri)?.startsWith(folder) == true }
            }
        ToolResult.text(buildReport(built, roots) + if (left.isEmpty()) "" else "\n$left")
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
    if (modules.isEmpty() && build.diagnostics.isEmpty() && !build.cancelled) {
        return "Nothing was built: there are no source modules to build.\n"
    }
    val failed = modules.count { !it.succeeded && !it.skipped }
    val skipped = modules.count { it.skipped }
    val outcome =
        when {
            // a build that stopped for a reason of its own says it as a problem
            modules.isEmpty() && build.diagnostics.isNotEmpty() -> "The build did not finish."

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
            if (modules.isNotEmpty()) appendLine("${more}$XTC_DIAGNOSTICS lists the problems with their source lines.")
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

private const val DESCRIPTION =
    "Builds the workspace's Ecstasy modules: compiles them with the XDK that the language server bundles, into the " +
        "server's memory, which $XTC_RUN and $XTC_TEST reuse, and says each module's outcome and the build's " +
        "errors and warnings. `write` also writes them as .xtc files to a workspace folder's build folder, as an " +
        "editor's Build does, for use outside the server, and names each file. `module` builds a module, as $XTC_STATUS " +
        "lists it, and those it depends on; `folder` a workspace folder's modules; neither, every module. A module whose " +
        "sources and dependencies an earlier compile had is reused, unless `rebuild`. It builds the files as they are " +
        "on disk. A module whose Gradle build has another XDK is refused, with the reason, and so is a build that " +
        "includes one: build it with Gradle. A module of a folder whose modules replace the XDK's own is built, but " +
        "$XTC_RUN, $XTC_TEST and $XTC_DEBUG refuse it: run it with Gradle."

private object BuildArguments : ToolArguments() {
    val module by text("A module's name, as $XTC_STATUS lists it: it and the modules that it depends on are built.").optional()
    val folder by text("A workspace folder, relative or absolute, whose modules are built, instead of module.").optional()
    val rebuild by flag("Compile every module again, even one whose sources an earlier compile had.").default(false)
    val write by flag("Write the modules as .xtc files too, for use outside the server.").default(false)
}
