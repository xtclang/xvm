package org.xvm.lsp.heap

import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.xvm.api.EmbeddingSupport
import org.xvm.lsp.adapter.xdk.CompilerHooks
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.server.HeapDumps
import org.xvm.lsp.server.XtcLanguageServer
import org.xvm.lsp.server.XtcTextDocumentService
import org.xvm.lsp.server.editorInitializeParams
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * A measuring tool rather than a test: the language server's memory for a workspace of N modules, in a chain and in a
 * fan, by heap walks and heap dumps of a server in this JVM, at four points: after an embedded build with nothing open,
 * with the last module open, with every module open, and after a build again, with a dump also as the last, large
 * module's compile ends. It checks nothing, and runs only when `XTC_LSP_MEMORY_PROBE` names the sizes, as in
 * `XTC_LSP_MEMORY_PROBE=2,10,30 ./gradlew :lang:lsp-server:test --tests '*ServerMemoryProbe' -PlspTests=all --rerun`.
 * It writes its reports and their summary to `XTC_LSP_MEMORY_PROBE_DIR`, by default the build's `memory-probe`
 * directory, and keeps its dumps there when `XTC_LSP_MEMORY_PROBE_KEEP` is set.
 */
@EnabledIfEnvironmentVariable(named = "XTC_LSP_MEMORY_PROBE", matches = "[0-9, ]+")
class ServerMemoryProbe {
    @TempDir lateinit var directory: Path

    private val output = Path.of(System.getenv("XTC_LSP_MEMORY_PROBE_DIR") ?: "build/memory-probe")

    private val summary = StringBuilder()

    @Test
    fun `measure the server's memory for workspaces of N modules`() {
        Files.createDirectories(output)
        System.getenv("XTC_LSP_MEMORY_PROBE").split(',').map { it.trim().toInt() }.forEach { n ->
            Shape.entries.forEach { shape ->
                measure(shape, n)
                Files.writeString(output.resolve("summary.txt"), summary)
            }
        }
    }

    private fun measure(
        shape: Shape,
        n: Int,
    ) {
        val name = "${shape.name.lowercase()}-$n"
        val folder = directory.resolve(name).toFile().also { it.mkdirs() }
        val modules = shape.write(folder, n)
        val big = modules.last()
        summary.appendLine("== $name: ${modules.size} modules, the last, ${big.name}, of $BIG_CLASSES classes")
        Probe(folder, big.name, output.resolve(name), summary).use { probe ->
            val (built, buildTime) = timed { probe.server.build(BuildParams()).awaited() }
            check(built.succeeded && built.modules.size == n) { built.toString() }
            probe.walk("A-built-nothing-open", "built in $buildTime")
            probe.dumped("A-built-nothing-open")

            val (_, lastTime) =
                timed {
                    probe.open(big)
                    probe.analyzed(big)
                }
            probe.walk("B-last-open", "opened and analyzed in $lastTime")
            probe.dumped("B-last-open")

            val (_, openTime) =
                timed {
                    modules.forEach(probe::open)
                    modules.forEach(probe::analyzed)
                }
            probe.walk("C-all-open", "opened and analyzed in $openTime")

            probe.armed.set(big.name)
            val (rebuilt, rebuildTime) = timed { probe.server.build(BuildParams(rebuild = true)).awaited() }
            check(rebuilt.succeeded) { rebuilt.toString() }
            probe.analyze("D-mid-build", "as ${big.name}'s compile ended")
            probe.walk("D-rebuilt-all-open", "rebuilt in $rebuildTime")
            probe.dumped("D-rebuilt-all-open")
        }
    }

    private enum class Shape {
        /** Each module imports the one before it. */
        CHAIN {
            override fun write(
                folder: File,
                n: Int,
            ): List<Module> =
                (1..n).map { index ->
                    val name = "M%02d".format(index)
                    val imports = if (index == 1) "" else "package dep import M%02d;\n".format(index - 1)
                    val value = if (index == 1) "1" else "dep.value() + 1"
                    Module(folder, name, source(name, imports, value, index == n))
                }
        },

        /** One base that every other module imports. */
        FAN {
            override fun write(
                folder: File,
                n: Int,
            ): List<Module> =
                listOf(Module(folder, "Base", source("Base", "", "1", false))) +
                    (1 until n).map { index ->
                        val name = "Leaf%02d".format(index)
                        Module(folder, name, source(name, "package base import Base;\n", "base.value() + $index", index == n - 1))
                    }
        }, ;

        abstract fun write(
            folder: File,
            n: Int,
        ): List<Module>

        fun source(
            name: String,
            imports: String,
            value: String,
            big: Boolean,
        ): String =
            buildString {
                appendLine("module $name {")
                append(imports)
                appendLine("    static Int value() = $value;")
                (1..if (big) BIG_CLASSES else SMALL_CLASSES).forEach { index ->
                    appendLine("    class C$index {")
                    appendLine("        String name = \"c$index\";")
                    appendLine("        Int scaled(Int x) = x * $index + value();")
                    appendLine("        String describe() = name + \": \" + scaled($index).toString();")
                    appendLine("    }")
                }
                appendLine("}")
            }
    }

    private class Module(
        folder: File,
        val name: String,
        val text: String,
    ) {
        val uri: String = File(folder, "$name.x").also { it.writeText(text) }.toURI().toString()
    }

    /**
     * A real server over [folder]'s modules, which writes its reports next to [output] and their lines to [summary], and
     * dumps the heap as the compile of [armed]'s module ends.
     */
    private class Probe(
        folder: File,
        big: String,
        private val output: Path,
        private val summary: StringBuilder,
    ) : AutoCloseable {
        val armed = AtomicReference<String?>()
        private val dumps = HeapDumps()
        private val published = CopyOnWriteArrayList<PublishDiagnosticsParams>()
        private val support = EmbeddingSupport.instance()
        private val adapter =
            XdkAdapter(
                CompilerHooks(
                    compileSource = { source, repository, errors ->
                        XdkLibraries.configure()
                        support.compileModule(source, repository, errors)
                    },
                    compileTree = { sources, repository, errors ->
                        XdkLibraries.configure()
                        support.compileModule(sources, repository, errors).also {
                            if (sources.fileSpec.nameWithoutExtension == big && armed.compareAndSet(big, null)) {
                                dumps.dump(roots(), boundaries(), file("D-mid-build"))
                            }
                        }
                    },
                    analyzeCursor = { source, _, cursor, repository, errors ->
                        XdkLibraries.configure()
                        support.analyzeIncomplete(source, cursor, repository, errors)
                    },
                ),
            )
        val server = XtcLanguageServer(adapter)

        init {
            val client = mock(LanguageClient::class.java)
            doAnswer { call ->
                published.add(call.getArgument(0))
                null
            }.`when`(client)
                .publishDiagnostics(any())
            server.connect(client)
            val workspace = WorkspaceFolder(folder.toURI().toString(), "probe")
            server.initialize(editorInitializeParams().apply { workspaceFolders = listOf(workspace) }).awaited()
        }

        fun open(module: Module) =
            server.textDocumentService.didOpen(DidOpenTextDocumentParams(TextDocumentItem(module.uri, "xtc", 1, module.text)))

        fun analyzed(module: Module) =
            awaitAsserted {
                val last = published.lastOrNull { it.uri == module.uri && it.version == 1 }
                if (last == null || last.diagnostics.isNotEmpty()) throw AssertionError("${module.name}: $last")
            }

        /** The walk of every root, then a walk of each module cache's roots alone after the bundle's, a summary line each. */
        fun walk(
            phase: String,
            note: String,
        ) {
            val report = adapter.onCompilerWorker("probe-walk") { HeapWalk(boundaries()).walk(roots()) }.awaited()
            Files.writeString(output.resolveSibling("${output.fileName}-$phase-walk.txt"), report.text())
            summary.appendLine("  $phase ($note), walked: ${HeapReport.size(report.bytes)}; ${report.summary}")
            val modules = report.roots.filter { it.folder !in PSEUDO }
            summary.appendLine("    bundle: ${tally(report.roots.filter { it.folder == HeapRoot.BUNDLED })}")
            summary.appendLine("    modules: ${tally(modules)}, ${modules.map { it.module }.distinct().size} of them")
            CACHES.forEach { cache ->
                val alone =
                    adapter
                        .onCompilerWorker("probe-walk-$cache") {
                            val all = roots()
                            val first = all.filter { it.folder == HeapRoot.BUNDLED }
                            HeapWalk(boundaries()).walk(first + all.filter { it.cache == cache && it.folder !in PSEUDO })
                        }.awaited()
                val held = modules.filter { it.cache == cache }
                summary.appendLine("      $cache: ${tally(held)}; alone: ${tally(alone.roots.filter { it.folder !in PSEUDO })}")
            }
        }

        /** Dumps the heap now, and analyzes the dump. */
        fun dumped(phase: String) {
            dumps.dump(roots(), boundaries(), file(phase))
            analyze(phase, "after")
        }

        /** The analysis of the dump of [phase], with a summary line for each module cache, the modules' together. */
        fun analyze(
            phase: String,
            note: String,
        ) {
            val file = file(phase)
            val text = dumps.analyze(file).awaited()
            Files.writeString(output.resolveSibling("${output.fileName}-$phase-dump.txt"), text)
            summary.appendLine("  $phase dump, $note: ${text.lines().firstOrNull { it.startsWith("The dump:") }}")
            text
                .lines()
                .mapNotNull { ROW.matchEntire(it)?.groupValues }
                .groupBy { it[1] }
                .forEach { (cache, rows) ->
                    val size = HeapReport.size(rows.sumOf { bytes(it[2]) })
                    val retained = HeapReport.size(rows.sumOf { bytes(it[3]) })
                    summary.appendLine(
                        "      $cache: $size, retains $retained, ${rows.sumOf { it[4].toLong() }} pools, ${rows.size} modules",
                    )
                }
            dumps.release(file, keep = System.getenv("XTC_LSP_MEMORY_PROBE_KEEP") != null)
        }

        override fun close() {
            server.shutdown().awaited()
            dumps.close()
        }

        private fun file(phase: String): Path = output.resolveSibling("${output.fileName}-$phase.hprof")

        private fun documents() = server.textDocumentService as XtcTextDocumentService

        private fun boundaries(): List<Any> = listOf(adapter, documents(), server.workspaceService, server)

        /** The server's roots, as its heap report's: the adapter's, then the documents' and the rest of its services. */
        private fun roots(): List<HeapRoot> =
            adapter.heapRoots() + documents().heapRoots +
                listOf(
                    HeapRoot(HeapRoot.REMAINDER, "", "adapter", listOf(adapter)),
                    HeapRoot(HeapRoot.REMAINDER, "", "text documents", listOf(documents())),
                    HeapRoot(HeapRoot.REMAINDER, "", "workspace", listOf(server.workspaceService)),
                    HeapRoot(HeapRoot.REMAINDER, "", "server", listOf(server)),
                )
    }

    private companion object {
        const val SMALL_CLASSES = 2
        const val BIG_CLASSES = 400
        val CACHES = listOf("analysis", "compiles", "build", "diagnostic index", "navigation index")
        val PSEUDO = setOf(HeapRoot.BUNDLED, HeapRoot.BINARIES, HeapRoot.ADAPTER, HeapRoot.DOCUMENTS, HeapRoot.REMAINDER)

        /** A module cache's row of a dump's table: its cache, size, retained size and pools. */
        val ROW = Regex(""" {4}(${CACHES.joinToString("|")})\s+[\d,]+\s+([\d.]+ [KMG]?B)\s+([\d.]+ [KMG]?B)\s+[\d,]+ \((\d+)\).*""")
        val UNITS = mapOf("B" to 1L, "KB" to (1L shl 10), "MB" to (1L shl 20), "GB" to (1L shl 30))

        /** The bytes of a size as [HeapReport.size] writes it. */
        fun bytes(size: String): Long = size.split(' ').let { (number, unit) -> (number.toDouble() * UNITS.getValue(unit)).toLong() }

        fun tally(roots: List<RootTally>): String =
            "${HeapReport.size(roots.sumOf { it.bytes })}, ${roots.sumOf { it.pools }} pools, " +
                "${HeapReport.count(roots.sumOf { it.structures.values.sum() })} structures, " +
                "${HeapReport.count(roots.sumOf { it.astNodes })} AST nodes"

        fun <T> timed(work: () -> T): Pair<T, String> {
            val started = System.nanoTime()
            return work() to "%.1f s".format((System.nanoTime() - started) / 1e9)
        }
    }
}
