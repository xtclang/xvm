package org.xvm.lsp.protocol

/** The `workspace/configuration` sections that the language server asks its client for. */
object ConfigurationSections {
    /** Whether the server's lenses show each declaration's references: `{ "references": Boolean }`. */
    const val CODE_LENS: String = "xtc.codeLens"

    /**
     * The compiler's source modules, build models and libraries, and what discovery leaves out ([SourceExclusions]), which
     * a client's settings hold under `xtc` and `compiler`.
     */
    const val COMPILER: String = "xtc.compiler"

    /**
     * The editor's formatting options: indent and continuation indent sizes, spaces or tabs, line width, comment
     * wrapping, the EditorConfig switch and the formatter tags.
     */
    const val FORMATTING: String = "xtc.formatting"

    /**
     * The level of the server's own loggers, one of [ServerLogLevel]'s names, which a client's settings hold as
     * `xtc.server.logLevel`. The server sets its loggers to it at once, unless [ServerProperties.LOG_LEVEL] or
     * [ServerLogLevel.VARIABLE] keeps them at theirs.
     */
    const val LOG_LEVEL: String = "xtc.server.logLevel"
}

/**
 * The fields of the compiler's section, [ConfigurationSections.COMPILER], that say what the language server's discovery
 * of the workspace's modules leaves out beside its own rules. Each is an array of strings; either absent is none.
 */
object SourceExclusions {
    /**
     * Globs relative to each workspace folder, in the style of VS Code's `files.exclude`, such as `**`/generated and
     * vendor/`**`: the user's own, and those the editor ignores. A glob that does not compile is logged and left out.
     */
    const val EXCLUDE: String = "exclude"

    /**
     * The folders that the editor excludes, as absolute `file:` URIs, such as IntelliJ's excluded roots. Each leaves out
     * itself and all under it, but not a workspace folder inside it.
     */
    const val EXCLUDED_FOLDERS: String = "excludedFolders"
}

/** The system properties that a client starts the language server's JVM with, as `-D` options, and the server reads. */
object ServerProperties {
    /**
     * The level of the server's own loggers for its whole life, which [ConfigurationSections.LOG_LEVEL] does not change;
     * [ServerLogLevel.VARIABLE] where it is not set.
     */
    const val LOG_LEVEL: String = "xtc.logLevel"

    /** Where the server writes its logs, a session directory for each process. */
    const val LOGS_DIRECTORY: String = "xtc.logs.directory"

    /** The lowest level of what the server logs to stderr, which an editor shows as its console; `WARN` without it. */
    const val STDERR_LEVEL: String = "xtc.logs.stderrLevel"

    /** Where the server writes its protocol and execution traces; its session's log directory without it. */
    const val TRACE_DIRECTORY: String = "xtc.trace.directory"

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
    const val VERSION: Int = 2
}
