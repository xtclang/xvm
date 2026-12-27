package org.xvm.lsp.run

import org.xvm.testing.awaited
import java.nio.file.Files

/**
 * Runs the command to its end, and returns its exit code and its output, standard error with it. The output goes to a
 * file, so that the wait is for the process, which has a limit, and not for the output's end, which has none.
 */
internal fun ProcessBuilder.toItsEnd(): Pair<Int, String> {
    val output = Files.createTempFile("xtc-process", ".log")
    val process = redirectErrorStream(true).redirectOutput(output.toFile()).start()
    try {
        check(process.awaited()) { "${command().last()} did not end:\n${Files.readString(output)}" }
        return process.exitValue() to Files.readString(output)
    } finally {
        process.destroyForcibly()
        Files.delete(output)
    }
}
