package org.xvm.lsp.run

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.debug.BreakpointRequest
import org.xvm.debug.BreakpointState
import org.xvm.debug.DebugSetup
import org.xvm.debug.ProgramEvents
import org.xvm.debug.SourceBreakpoints
import org.xvm.debug.StopState
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.OwnXdk
import org.xvm.lsp.adapter.xdk.ToolchainCompile
import org.xvm.lsp.adapter.xdk.XdkToolchain
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Execution workers started from a project's own XDK, in the own-XDK mode: they compile with that XDK's compiler and
 * libraries, run and debug with its runtime, report what its files hold, and are refused where that is not what the
 * build model says. The other XDK is the bundled one with another javatools ([OwnXdk]), as the X366 playbook case's.
 */
@Slow
class OwnXdkWorkerTest {
    @TempDir lateinit var directory: Path

    private lateinit var root: File
    private lateinit var toolchain: XdkToolchain

    /** One run's output, its debugger's events and its single exit. */
    private class Run : ProgramEvents {
        val output = StringBuffer()
        val stops = CopyOnWriteArrayList<StopState>()
        val placed = CopyOnWriteArrayList<BreakpointState>()
        val stopped = CompletableFuture<StopState>()
        val exited = CompletableFuture<Pair<Long?, String?>>()

        override fun output(text: String) {
            output.append(text)
        }

        override fun breakpoints(
            path: String,
            states: List<BreakpointState>,
        ) {
            placed += states
        }

        override fun stopped(stop: StopState) {
            stops += stop
            stopped.complete(stop)
        }

        override fun exited(
            code: Long?,
            error: String?,
        ) {
            check(exited.complete(code to error)) { "A run exits once" }
        }
    }

    @BeforeEach
    fun toolchain() {
        root = directory.toRealPath().toFile()
        val archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), OwnXdk.javatools(root.resolve("other/javatools.jar")))
        toolchain = (XdkToolchain.resolve(OwnXdk.xdk(archive)) as XdkToolchain.Resolved.Own).toolchain
    }

    /** The module [name] of the source [text], as a build's compile has it. */
    private fun module(
        name: String,
        text: String,
        depends: Set<String> = emptySet(),
    ): ToolchainCompile.Module {
        val file =
            root.resolve("src/$name.x").apply {
                parentFile.mkdirs()
                writeText(text)
            }
        return ToolchainCompile.Module(name, file, mapOf(file to text), null, depends)
    }

    @Test
    fun `a worker of a project's own XDK compiles a build with that XDK and runs it, and serves the next run`() {
        RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
            val lib = root.resolve("build/xtc/embedded/lib")
            val compiled =
                workers
                    .compile(
                        toolchain,
                        ToolchainCompile(
                            listOf(
                                module(
                                    "Hello",
                                    "module Hello { void run() { @Inject Console console; console.print(\"hello from its own XDK\"); } }",
                                ),
                            ),
                            emptyList(),
                            lib,
                        ),
                    ).awaited()
            val hello = compiled.single()
            assertThat(hello.artifact).isEqualTo(lib.resolve("Hello.xtc"))
            assertThat(hello.revision).isEqualTo(OwnXdk.sha256(lib.resolve("Hello.xtc").readBytes()))
            assertThat(hello.diagnostics).isEmpty()
            // the worker that compiled it runs it, started from the toolchain's worker entry point with its javatools
            val run = Run()
            workers.start(RunWorkerProcess.Request(listOf(lib.path), "Hello", "run", emptyList(), root.path, toolchain = toolchain), run)
            assertThat(run.exited.awaited()).isEqualTo(0L to null)
            assertThat(run.output.toString()).contains("hello from its own XDK")
            val command = workers.workerCommands().values.single()
            assertThat(command).contains(ToolchainWorker::class.java.name)
            val again = Run()
            workers.start(RunWorkerProcess.Request(listOf(lib.path), "Hello", "run", emptyList(), root.path, toolchain = toolchain), again)
            assertThat(again.exited.awaited()).isEqualTo(0L to null)
            assertThat(workers.workerCommands()).hasSize(1)
            // a run with the bundled XDK has a worker of its own, and the idle one of the other XDK is retired
            val bundled = Run()
            workers.start(RunWorkerProcess.Request(listOf(lib.path), "Hello", "run", emptyList(), root.path), bundled)
            assertThat(bundled.exited.awaited()).isEqualTo(0L to null)
            assertThat(workers.workerCommands().values.single()).doesNotContain(ToolchainWorker::class.java.name)
        }
    }

    @Test
    fun `a compile with the XDK says where its errors are, and skips a module that depends on one that did not compile`() {
        RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
            val broken = module("Broken", "module Broken {\n    void run() {\n        Int x = \"text\";\n    }\n}\n")
            val user = module("User", "module User { package broken import Broken; }", setOf("Broken"))
            val lib = root.resolve("lib")
            lib.mkdirs()
            // an artifact that an earlier build wrote is not left in the place of one that does not compile
            lib.resolve("Broken.xtc").writeText("an earlier build's")
            val (failed, skipped) = workers.compile(toolchain, ToolchainCompile(listOf(broken, user), emptyList(), lib)).awaited()
            assertThat(failed.artifact).isNull()
            assertThat(lib.resolve("Broken.xtc")).doesNotExist()
            val error = failed.diagnostics.first { it.severity == "ERROR" }
            assertThat(error.file).isEqualTo(broken.root.path)
            assertThat(error.startLine).isEqualTo(2)
            assertThat(error.code).isNotNull()
            // the message is the other XDK's compiler's, not the bundled one's, which the server's class path has too
            assertThat(error.message).contains(OwnXdk.MESSAGES)
            assertThat(skipped.skipped).isTrue()
            assertThat(skipped.artifact).isNull()
        }
    }

    @Test
    fun `a program of a project's own XDK runs under its debugger, which stops it at a breakpoint`() {
        RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
            val pause =
                module(
                    "Pause",
                    "module Pause {\n    void run() {\n        @Inject Console console;\n        console.print(\"before\");\n" +
                        "        console.print(\"after\");\n    }\n}\n",
                )
            val lib = root.resolve("lib")
            assertThat(
                workers
                    .compile(toolchain, ToolchainCompile(listOf(pause), emptyList(), lib))
                    .awaited()
                    .single()
                    .artifact,
            ).isNotNull()
            val run = Run()
            val setup = DebugSetup(listOf(SourceBreakpoints(pause.root.path, listOf(BreakpointRequest(1, 5)))))
            val id =
                workers.start(
                    RunWorkerProcess.Request(
                        listOf(lib.path),
                        "Pause",
                        "run",
                        emptyList(),
                        root.path,
                        debug = setup,
                        sourceDirs = mapOf("Pause" to pause.root.parent),
                        toolchain = toolchain,
                    ),
                    run,
                )
            val stop = run.stopped.awaited()
            assertThat(stop.breakpointIds).containsExactly(1)
            assertThat(run.placed.single().verified).isTrue()
            assertThat(run.output.toString()).contains("before").doesNotContain("after")
            workers.resume(id)
            assertThat(run.exited.awaited()).isEqualTo(0L to null)
            assertThat(run.output.toString()).contains("after")
        }
    }

    @Test
    fun `a canceled compile ends its worker, and the next compile has a worker of its own`() {
        RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
            val request = ToolchainCompile(listOf(module("Hello", "module Hello {}")), emptyList(), root.resolve("lib"))
            val canceled = workers.compile(toolchain, request)
            val worker = workers.workerPids().single()
            canceled.cancel(true)
            awaitUntil("the canceled compile's worker ended") { worker !in workers.workerPids() }
            assertThat(
                workers
                    .compile(toolchain, request)
                    .awaited()
                    .single()
                    .artifact,
            ).isNotNull()
        }
    }

    @Test
    fun `a worker whose XDK does not hold what the build model says is ended before it receives anything`() {
        RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
            val other = toolchain.copy(key = "a-key-that-the-model-says")
            val run = Run()
            workers.start(RunWorkerProcess.Request(emptyList(), "Hello", "run", emptyList(), root.path, toolchain = other), run)
            val (code, error) = run.exited.awaited()
            assertThat(code).isNull()
            assertThat(error)
                .contains("runs protocol ${RunWorkerIdentity.PROTOCOL} with XDK ${toolchain.key.take(12)}")
                .contains("XDK 0.9.0")
                .contains("import the build again")
            // and a compile with it fails with the same reason
            assertThatThrownBy {
                workers
                    .compile(
                        other,
                        ToolchainCompile(listOf(module("Hello", "module Hello {}")), emptyList(), root.resolve("lib")),
                    ).awaited()
            }.hasMessageContaining("import the build again")
        }
    }
}
