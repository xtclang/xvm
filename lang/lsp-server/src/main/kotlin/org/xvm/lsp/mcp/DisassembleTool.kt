package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.XdkCompiledCode
import org.xvm.lsp.adapter.xdk.XdkCompiledMethod
import org.xvm.lsp.adapter.xdk.XdkModuleOrigin
import org.xvm.lsp.model.Diagnostic

/**
 * `xtc_disassemble`: the compiled code of a module's methods, as the `xtc disass` command prints it, which the language
 * server makes from memory ([org.xvm.lsp.server.XtcLanguageServer.compiledCode]): a workspace module's from the compile
 * of its sources as they are now, a library's or binary dependency's from its module. It reads and writes no file.
 */
internal fun disassembleTool(workspace: McpWorkspace): McpTool =
    workspaceTool(XTC_DISASSEMBLE, "Ecstasy disassembly", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val name = arguments.text("module")
        val method = arguments.string("method")
        val server = workspace.ready(call)
        val code =
            (server.compiledCode(name, method) ?: throw ToolError("The language server's adapter does not compile."))
                .answer()
                ?: throw ToolError("No module of the workspace or its libraries is named `$name`; $XTC_STATUS lists the workspace's.")
        ToolResult.text(
            when (code) {
                is XdkCompiledCode.Unavailable -> throw ToolError(code.reason)
                is XdkCompiledCode.NotCompiled -> throw ToolError(notCompiled(name, code.diagnostics, "code"))
                is XdkCompiledCode.Methods -> methods(name, method, code)
            },
        )
    }

/** The methods' code under a header that says where it comes from, cut to fit with a notice of what is left out. */
private fun methods(
    name: String,
    method: String?,
    code: XdkCompiledCode.Methods,
): String {
    if (code.methods.isEmpty()) {
        throw ToolError(if (method == null) "`$name` has no methods." else "`$name` has no method named `$method`.")
    }
    val header = "${counted(code.methods.size, "method")} of `$name`, ${originText(code.origin)}:\n"
    val blocks =
        code.methods
            .asSequence()
            .map(::block)
            .fitting(TEXT_LIMIT - header.length - NOTICE_ROOM, first = true, length = String::length)
    val left =
        code.methods
            .drop(blocks.size)
            .map { it.name }
            .distinct()
    val notice =
        if (left.isEmpty()) {
            ""
        } else {
            "\nShown: ${blocks.size} of ${code.methods.size}. Ask for one with `method`; not shown: " +
                left.joinToString().cut(NOTICE_ROOM - 60) + "\n"
        }
    return header + blocks.joinToString("") + notice
}

/** [method]'s code under its identity, or a line that says it has none. */
private fun block(method: XdkCompiledMethod): String =
    method.code?.let { "\n${method.identity}\n$it\n" } ?: "\n${method.identity}: no code, as an abstract or native method has none\n"

/** Where a module that the server reads compiled comes from, as a tool's answer says it. */
internal fun originText(origin: XdkModuleOrigin): String =
    when (origin) {
        XdkModuleOrigin.SOURCES -> "compiled from its sources as they are now"
        XdkModuleOrigin.BUNDLED -> "the XDK library that the language server bundles"
        XdkModuleOrigin.DEPENDENCY -> "a binary module that the workspace depends on"
    }

/** Why [name] has no [what] now, as it does not compile: its first errors, for which xtc_diagnostics has the rest. */
internal fun notCompiled(
    name: String,
    diagnostics: List<Diagnostic>,
    what: String,
): String {
    val errors = diagnostics.filter { it.severity == Diagnostic.Severity.ERROR }
    val shown = errors.take(ERROR_LINES).joinToString("") { "\n  ${it.message.lines().first()}" }
    return "`$name` does not compile now, so it has no $what: ${counted(errors.size, "error")}$shown\n$XTC_DIAGNOSTICS lists them all."
}

/** The room kept for the notice of a cut answer. */
private const val NOTICE_ROOM = 400

private const val ERROR_LINES = 5

private const val DESCRIPTION =
    "Shows the compiled code of an Ecstasy module's methods, op by op, as the `xtc disass` command prints it. A " +
        "workspace module's comes from the compile of its sources as they are now, saved or not, with no build first; " +
        "a library's, such as ecstasy.xtclang.org, or a binary dependency's from its module. `module` is a module's " +
        "name, as $XTC_STATUS lists the workspace's; `method` narrows it to the methods of that name, which a large " +
        "module needs. For what the compiler made of the code, such as how a construct compiles."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "module": {
          "type": "string",
          "minLength": 1,
          "description": "A module's name: the workspace's, as $XTC_STATUS lists them, or a library's, as ecstasy.xtclang.org."
        },
        "method": {
          "type": "string",
          "minLength": 1,
          "description": "The name of the methods to show; all of the module's by default."
        }
      },
      "required": ["module"],
      "additionalProperties": false
    }
    """.trimIndent()
