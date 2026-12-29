package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.XdkCompiledCode
import org.xvm.lsp.adapter.xdk.XdkCompiledMethod
import org.xvm.lsp.adapter.xdk.XdkSources

/**
 * `xtc_disassemble`: the compiled code of a module's methods, as the `xtc disass` command prints it, which the language
 * server makes from memory ([org.xvm.lsp.server.XtcLanguageServer.compiledCode]): a workspace module's from the compile
 * of its sources as they are now, a library's or binary dependency's from its module. It writes no file, and needs no
 * build on disk.
 */
internal fun disassembleTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_DISASSEMBLE, "Ecstasy disassembly", DESCRIPTION, DisassembleArguments) { call ->
        val name = call[module]
        val method = call[method]
        val server = workspace.ready(call)
        val code =
            server.compiledCode(name, method).answer() ?: run {
                // two files that declare the name keep its module out of the graph
                val uncompiled = server.uncompiled()
                val twins =
                    uncompiled.duplicates
                        .flatten()
                        .filter { declares(it, name) }
                        .toSet()
                throw ToolError(
                    (
                        "No module of the workspace or its libraries is named `$name`; $XTC_STATUS lists the workspace's.\n" +
                            roots.whyNotCompiled(uncompiled) { it in twins }
                    ).trimEnd(),
                )
            }
        ToolResult.text(
            when (code) {
                is XdkCompiledCode.Unavailable -> throw ToolError(code.reason)
                is XdkCompiledCode.NotCompiled -> throw ToolError(notCompiled("The module `$name`", code.diagnostics, "code"))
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
            val shown = "\nShown: ${blocks.size} of ${code.methods.size}. Ask for one with `method`; not shown: "
            shown + left.joinToString().cut(NOTICE_ROOM - shown.length - 1) + "\n"
        }
    return header + blocks.joinToString("") + notice
}

/** Whether the file at [uri] declares the module [name]; a file that is gone declares none. */
private fun declares(
    uri: String,
    name: String,
): Boolean = XdkSources.file(uri)?.let { runCatching { XdkSources.declaredModule(XdkSources.read(it), it.path) }.getOrNull() } == name

/** [method]'s code under its identity, or a line that says it has none. */
private fun block(method: XdkCompiledMethod): String =
    method.code?.let { "\n${method.identity}\n$it\n" } ?: "\n${method.identity}: no code, as an abstract or native method has none\n"

/** The room kept for the notice of a cut answer. */
private const val NOTICE_ROOM = 400

private const val DESCRIPTION =
    "Shows the compiled code of an Ecstasy module's methods, op by op, as the `xtc disass` command prints it. A " +
        "workspace module's comes from the compile of its sources as they are now, saved or not, with no build first; " +
        "a library's, such as ecstasy.xtclang.org, or a binary dependency's from its module. `module` is a module's " +
        "name, as $XTC_STATUS lists the workspace's; `method` narrows it to the methods of that name, which a large " +
        "module needs. Use it to see what the compiler made of the code, such as how a construct compiles. A workspace " +
        "module that does not compile, or imports one that does not, gives its build's first errors instead."

private object DisassembleArguments : ToolArguments() {
    val module by text("A module's name: the workspace's, as $XTC_STATUS lists them, or a library's, as ecstasy.xtclang.org.")
    val method by text("The name of the methods to show; without it, all of the module's.").optional()
}
