package org.xvm.lsp.cli

/** What a command answered: its exit code, and what it printed to standard output and standard error. */
internal data class Outcome(
    val code: Int,
    val out: String,
    val err: String,
)

/** The line end that a command prints. */
internal val EOL: String = System.lineSeparator()
