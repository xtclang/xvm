package org.xvm.lsp.protocol

/** The `workspace/configuration` sections that the language server asks its client for. */
object ConfigurationSections {
    /** Whether the server's lenses show each declaration's references: `{ "references": Boolean }`. */
    const val CODE_LENS: String = "xtc.codeLens"

    /** The compiler's source modules, build models and libraries, which a client's settings hold under `xtc` and `compiler`. */
    const val COMPILER: String = "xtc.compiler"

    /** The editor's formatting options: indent, continuation indent and tab sizes, spaces or tabs, and line width. */
    const val FORMATTING: String = "xtc.formatting"
}

/** The system properties that a client starts the language server's JVM with, as `-D` options, and the server reads. */
object ServerProperties {
    /** Where the server writes its logs, a session directory for each process. */
    const val LOGS_DIRECTORY: String = "xtc.logs.directory"

    /** The lowest level of what the server logs to stderr, which an editor shows as its console; `WARN` without it. */
    const val STDERR_LEVEL: String = "xtc.logs.stderrLevel"

    /** Where the server writes its protocol and execution traces; its session's log directory without it. */
    const val TRACE_DIRECTORY: String = "xtc.trace.directory"

    /** Whether an XDK source opened in an editor is compiled with its whole library, for navigation in it. */
    const val COMPILE_LIBRARIES: String = "xtc.lsp.compileLibraries"

    /** Whether a workspace module named as a bundled XDK library replaces it. */
    const val REPLACE_LIBRARIES: String = "xtc.lsp.replaceLibraries"

    /** The directory of the XDK that the workspace folders without a Gradle build compile with; the server says when it is another. */
    const val FOLDER_XDK: String = "xtc.lsp.folderXdk"

    /** Whether the server offers semantic tokens. */
    const val SEMANTIC_TOKENS: String = "xtc.lsp.semanticTokens"

    /** A test seam: the file whose reference searches wait until they are canceled, which only the IntelliJ playbook sets. */
    const val HOLD_REFERENCES: String = "xtc.lsp.test.holdReferences"
}

/**
 * The version of the language server's `xtc/` messages, which the server advertises in its `initialize` result as the
 * experimental capability [CAPABILITY], so that a client other than the IntelliJ plugin and the VS Code extension, which
 * ship with the server they start, can tell which shapes the server speaks. It covers every `xtc/` request and
 * notification, both ways: those of [XtcServerProtocol] and [XtcClientProtocol], and the server's `xtc/healthCheck`, with
 * the types they carry and the fields of the maps they answer with, as `xtc/busy`'s and `xtc/languageServiceStatus`'s.
 * It does not cover the DAP messages that `xtc/debugMessage` carries, which are DAP's; `xtc/rename` and `xtc/renameFiles`
 * also have experimental capabilities of their own.
 *
 * Raise [VERSION] with any incompatible change to such a message's shape: a message or a field removed or renamed, a
 * field's type or meaning changed, a parameter made required. A new message, or a new field that a client may ignore,
 * keeps the version. The language server's `XtcProtocolVersionTest` compares the messages and their types' fields with
 * a snapshot of the version, and fails on a change that the snapshot does not have.
 */
object XtcProtocol {
    /** The name of the experimental capability, `experimental.xtcProtocol`. */
    const val CAPABILITY: String = "xtcProtocol"

    /** The version of the `xtc/` messages that this server speaks. */
    const val VERSION: Int = 1
}
