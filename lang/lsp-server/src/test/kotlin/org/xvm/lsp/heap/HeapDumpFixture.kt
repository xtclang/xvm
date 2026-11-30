package org.xvm.lsp.heap

import org.xvm.lsp.server.HeapDumps
import java.nio.file.Path

/**
 * A small JVM's heap dump with a heap report's roots, for [HprofAnalyzerTest]: run as a main class, it holds two roots
 * that share an array, the second with a copy of that array beside it, and dumps its heap, as the server does
 * ([HeapDumps]), to the file that its argument names.
 */
object HeapDumpFixture {
    /** The arrays' length: large enough that their copy leads the dump's duplicates. */
    const val LENGTH = 1 shl 20

    /** What a root holds, in a class that the dump names. */
    class Holder(
        val value: Any?,
        val other: Any? = null,
    )

    /** A [HeapDumpFixture] in a process of its own, which dumps its heap to [dump]. */
    fun start(dump: Path): Process =
        ProcessBuilder(
            listOf(
                ProcessHandle
                    .current()
                    .info()
                    .command()
                    .orElseThrow(),
                "-Xmx64m",
                "-cp",
                System.getProperty("java.class.path"),
                HeapDumpFixture::class.java.name,
                dump.toString(),
            ),
        ).redirectErrorStream(true)
            .start()

    @JvmStatic
    fun main(args: Array<String>) {
        val shared = ByteArray(LENGTH) { it.toByte() }
        val roots =
            listOf(
                HeapRoot("folder", "first", "cache", listOf(Holder(shared))),
                HeapRoot("folder", "second", "cache", listOf(Holder(shared, shared.copyOf()))),
            )
        HeapDumps().dump(roots, emptyList(), Path.of(args.single()))
    }
}
