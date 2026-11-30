package org.xvm.lsp.heap

import org.xvm.asm.ErrorList
import org.xvm.compiler.Parser
import org.xvm.compiler.Source
import org.xvm.lsp.server.HeapDumps
import java.lang.ref.WeakReference
import java.nio.file.Path

/**
 * A small JVM's heap dump with a heap report's roots, for [HprofAnalyzerTest]: run as a main class, it holds three
 * holders in a static field, as the server's caches hold their objects, and dumps its heap, as the server does
 * ([HeapDumps]), to the file that its argument names. The first holds an array; the second a weak reference to that
 * array and a copy of it, and its root names the array too, as a description of the roots may name what another root
 * holds: neither keeps the array alive, which only the first holder does. The third holds a source's syntax tree.
 */
object HeapDumpFixture {
    /** The arrays' length: large enough that their copy leads the dump's duplicates. */
    const val LENGTH = 1 shl 20

    /** What the fixture's cache holds, apart from the roots that describe it. */
    @Suppress("unused")
    private var held: List<Holder> = emptyList()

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
        val dump = Path.of(args.single())
        // kept, as a request that keeps its dump does: the cleanup at the JVM's exit deletes the dumps it still owns
        HeapDumps().run {
            dump(roots(), emptyList(), dump)
            release(dump, keep = true)
        }
    }

    /** The cache's roots, built where no frame of the dumping thread holds what they name but through them. */
    private fun roots(): List<HeapRoot> {
        val array = ByteArray(LENGTH) { it.toByte() }
        val first = Holder(array)
        val second = Holder(WeakReference(array), array.copyOf())
        val third = Holder(Parser(Source("module M { Int f() = 1; }", "M.x"), ErrorList(1)).parseSource())
        held = listOf(first, second, third)
        return listOf(
            HeapRoot("folder", "first", "cache", listOf(first)),
            HeapRoot("folder", "second", "cache", listOf(second, array)),
            HeapRoot("folder", "third", "cache", listOf(third)),
        )
    }
}
