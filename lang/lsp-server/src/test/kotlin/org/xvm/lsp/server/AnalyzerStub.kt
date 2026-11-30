package org.xvm.lsp.server

import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Stands in for the heap dump's analyzer in a process of its own, for [HeapDumpsTest], by its first argument: `block`
 * waits forever, whatever its input does; `fail` writes the report's file, its second argument, and exits with 3.
 */
object AnalyzerStub {
    /** The command line of a stub in [mode], as [HeapDumps] takes one. */
    fun command(mode: String): (Path, Path) -> List<String> =
        { _, report ->
            listOf(
                ProcessHandle
                    .current()
                    .info()
                    .command()
                    .orElseThrow(),
                "-cp",
                System.getProperty("java.class.path"),
                AnalyzerStub::class.java.name,
                mode,
                report.toString(),
            )
        }

    @JvmStatic
    fun main(args: Array<String>) {
        val (mode, report) = args
        if (mode == "fail") {
            Files.writeString(Path.of(report), "part of a report")
            exitProcess(FAILED)
        }
        Thread.sleep(Long.MAX_VALUE)
    }

    private const val FAILED = 3
}
