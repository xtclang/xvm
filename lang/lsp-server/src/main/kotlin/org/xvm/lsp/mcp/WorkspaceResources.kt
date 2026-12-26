package org.xvm.lsp.mcp

import org.xvm.asm.ErrorListener
import org.xvm.lsp.adapter.xdk.XdkLibrarySources

/**
 * What the server offers to read: the documents that `xtc_docs` serves, the compiler's message for each diagnostic code,
 * and the sources of the XDK's libraries, all as the server's jar has them, so none waits for the language server.
 *
 * They are a second way to what the tools give, for a host whose user picks what the model reads, as with an `@` mention.
 * Not every host has one, so the tools never point to a resource.
 */
internal fun workspaceResources(): McpResources =
    McpResources(
        docResources(),
        listOf(
            McpResourceTemplate(
                "xtc://code/{code}",
                "Diagnostic code",
                "The compiler's message for a diagnostic code, such as COMPILER-01",
                "text/plain",
                { ErrorListener.RESOURCES.keySet() },
                ::codeMessage,
            ),
            McpResourceTemplate(
                "xtc://xdk/{+path}",
                "XDK source",
                "A source file of the XDK's libraries, by its path under its library, such as ecstasy/collections/List.x",
                "text/plain",
                XdkLibrarySources::paths,
                XdkLibrarySources::text,
            ),
        ),
    )
