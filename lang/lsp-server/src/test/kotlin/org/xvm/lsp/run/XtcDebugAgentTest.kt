package org.xvm.lsp.run

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.debug.BreakpointRequest
import org.xvm.debug.BreakpointState
import org.xvm.debug.ChildFilter
import org.xvm.debug.DebugSetup
import org.xvm.debug.DebugTask
import org.xvm.debug.ProgramEvents
import org.xvm.debug.SourceBreakpoints
import org.xvm.debug.StepKind
import org.xvm.debug.StopState
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.adapter.xdk.XdkRunSettings
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.protocol.DebugTaskParams
import org.xvm.lsp.protocol.DebugTaskResult
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.DebugSessions
import org.xvm.lsp.server.EmbeddedRuns
import org.xvm.testing.LIVELOCK
import org.xvm.testing.awaitCall
import org.xvm.testing.awaited
import org.xvm.testing.what
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Programs that the launcher runs with `--debug`, in a JVM of their own from the test classpath, where the launcher
 * finds javatools' `DebugAgent` through its service file, as it does in an XDK: a debugger attaches over the
 * socket before the program's first line, stops it at a breakpoint, or at its first line, and sees it exit; a detach
 * lets it run on without the breakpoints; the debugger's setup sets how long a lazy variable's code may run; a wrong
 * token is refused; the agent connects to a debugger that waits for the program; and with no debugger attached,
 * `assert:debug` does not hold the program. A language server's debug session
 * attaches so too, and its disconnect detaches, as does the debug adapter's stdio mode, over a stream of its own.
 * A Gradle launch has its client run the program as the task would, with
 * the task's `--debug`: the program connects, stops at a breakpoint and exits; stopping the launch ends the task, and
 * the program with it; and a task that ends before its program connects fails the launch. The runner compiles each
 * program from its source, so its breakpoints are on its source file's lines.
 */
@Slow
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class XtcDebugAgentTest {
    @TempDir lateinit var directory: Path

    /** The bundled XDK's modules, as files the launcher's module path takes. */
    private lateinit var xdk: File

    @BeforeAll
    fun extractXdk() {
        xdk = Files.createTempDirectory("xtc-agent-xdk").toFile()
        XdkLibraries.packagedResources.forEach { name ->
            checkNotNull(javaClass.getResourceAsStream("/org/xvm/lsp/xdk/$name")) { "Missing bundled module: $name" }.use { input ->
                File(xdk, name).outputStream().use(input::copyTo)
            }
        }
    }

    @AfterAll
    fun removeXdk() {
        xdk.deleteRecursively()
    }

    @Test
    fun `a debugger attaches before the first line, stops the program at a breakpoint and sees it exit`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend").use { program ->
            val events = Events()
            val attached = AttachedProgram.attach("127.0.0.1", program.port(), null, events, ATTACH_LIMIT)
            assertThat(attached.module).isEqualTo("Looped")
            attached.debug(program.sourceDirs, program.breakpointAt(LOOP_LINE)).awaited()
            assertThat(events.next()).isEqualTo("breakpoints ${program.source} [true]")
            assertThat(events.next()).isEqualTo("stopped breakpoint [1]")

            val thread = attached.threads(AttachedProgram.RUN).awaited().first()
            assertThat(
                attached
                    .stackTrace(AttachedProgram.RUN, thread.id)
                    .awaited()
                    .first()
                    .line,
            ).isEqualTo(LOOP_LINE)
            attached.setBreakpoints(AttachedProgram.RUN, SourceBreakpoints(program.source, emptyList())).awaited()
            attached.resume(AttachedProgram.RUN)

            assertThat(events.next()).isEqualTo("exited 0")
            assertThat(program.exit()).isEqualTo(0)
            assertThat(program.output).contains("sum 3")
        }
    }

    @Test
    fun `a debugger continues and steps one fiber alone, which stops again while the program's other fibers wait`() {
        launch(COUNTERS, "listen:127.0.0.1:0,suspend").use { program ->
            val events = Events()
            val attached = AttachedProgram.attach("127.0.0.1", program.port(), null, events, ATTACH_LIMIT)
            attached.debug(program.sourceDirs, program.firstCounterAt(1000)).awaited()
            assertThat(events.next()).isEqualTo("breakpoints ${program.source} [true]")
            assertThat(events.next()).isEqualTo("stopped breakpoint [1]")
            val alone =
                attached
                    .threads(AttachedProgram.RUN)
                    .awaited()
                    .first()
                    .id

            attached.setBreakpoints(AttachedProgram.RUN, program.firstCounterAt(1500).breakpoints.single()).awaited()
            assertThat(attached.resumeAlone(AttachedProgram.RUN, alone).awaited()).isTrue()
            assertThat(events.next()).isEqualTo("stopped breakpoint [1]")
            // the fiber that ran alone is the stopped one again
            assertThat(
                attached
                    .threads(AttachedProgram.RUN)
                    .awaited()
                    .first()
                    .id,
            ).isEqualTo(alone)
            attached.setBreakpoints(AttachedProgram.RUN, SourceBreakpoints(program.source, emptyList())).awaited()
            assertThat(attached.step(AttachedProgram.RUN, alone, StepKind.OVER, alone = true).awaited()).isTrue()
            assertThat(events.next()).isEqualTo("stopped step []")

            attached.resume(AttachedProgram.RUN)
            assertThat(events.next()).isEqualTo("exited 0")
            assertThat(program.exit()).isEqualTo(0)
            assertThat(program.output).contains("sum 5000000")
        }
    }

    @Test
    fun `a debug session attaches to the program, stops it at a breakpoint, and once it disconnects the program runs on`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend").use { program ->
            val client = DebugClient()
            // an attach gives the debugger the directories of the source graph's modules, as the compiler has them
            XdkAdapter().use { adapter ->
                adapter.replaceSourceModules(listOf(XdkSourceModule("Looped", File(program.source).toURI().toString())))
                val runs = EmbeddedRuns(adapter, { client }, attachLimit = ATTACH_LIMIT)
                DebugSessions(runs, { client }).use { sessions ->
                    val id = sessions.start().sessionId
                    sessions.attachAtLoop(id, program)
                    val untilStop = client.until(id) { it.event == "stopped" }
                    assertThat(untilStop.single { it.response == "attach" }["success"].asBoolean).isTrue()
                    val installed = untilStop.single { it.event == "breakpoint" }["body"].asJsonObject["breakpoint"].asJsonObject
                    assertThat(installed["verified"].asBoolean).isTrue()
                    val stopped = untilStop.last()["body"].asJsonObject
                    assertThat(stopped["reason"].asString).isEqualTo("breakpoint")

                    sessions.request(id, 5, "stackTrace", """{"threadId": ${stopped["threadId"].asInt}}""")
                    val frames =
                        client
                            .responseBody(id, "stackTrace")["stackFrames"]
                            .asJsonArray
                    assertThat(frames.first().asJsonObject["line"].asInt).isEqualTo(LOOP_LINE)

                    sessions.request(id, 6, "disconnect")
                    val end = client.until(id) { it.event == "terminated" }
                    assertThat(end.filter { it.event == "output" }.joinToString("") { it["body"].asJsonObject["output"].asString })
                        .contains("Detached from Looped, which runs on.")
                    assertThat(end.none { it.event == "exited" }).isTrue()
                    assertThat(program.exit()).isEqualTo(0)
                    assertThat(program.output).contains("sum 3")
                    assertThat(runs.tracked()).isZero()
                }
            }
        }
    }

    @Test
    fun `an attach finds the program's module in the workspace's folders when no source graph names it`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend").use { program ->
            val client = DebugClient()
            // no compiler, so no source graph: only the workspace's folders have the module's directory
            val folder = File(program.source).parentFile
            val runs = EmbeddedRuns(mock(Adapter::class.java), { client }, attachLimit = ATTACH_LIMIT) { listOf(folder) }
            DebugSessions(runs, { client }).use { sessions ->
                val id = sessions.start().sessionId
                sessions.attachAtLoop(id, program)
                // a refused breakpoint is a breakpoint event too, and then no stop comes
                val installed =
                    client
                        .eventBody(id, "breakpoint")["breakpoint"]
                        .asJsonObject
                assertThat(installed["verified"].asBoolean).describedAs(installed.toString()).isTrue()
                val stopped = client.eventBody(id, "stopped")
                assertThat(stopped["reason"].asString).isEqualTo("breakpoint")

                sessions.request(id, 5, "disconnect")
                client.until(id) { it.event == "terminated" }
                assertThat(program.exit()).isEqualTo(0)
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    fun `the debug adapter's stdio mode attaches to the program, stops it at a breakpoint, and once it disconnects the program runs on`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend").use { program ->
            // no language server: only the folders the adapter was given have the module's directory
            val folder = File(program.source).parentFile
            EmbeddedRuns(null, { null }, attachLimit = ATTACH_LIMIT) { listOf(folder) }.use { runs ->
                val ended =
                    DapStreamClient.stdio(runs) { client ->
                        client.request(1, "initialize", """{"adapterID": "xtc"}""")
                        client.request(2, "attach", """{"port": ${program.port()}}""")
                        client.request(
                            3,
                            "setBreakpoints",
                            """{"source": {"path": "${program.source}"}, "breakpoints": [{"line": $LOOP_LINE}]}""",
                        )
                        client.request(4, "configurationDone")
                        val untilStop = client.until { it.event == "stopped" }
                        assertThat(untilStop.single { it.response == "attach" }["success"].asBoolean).isTrue()
                        val installed = untilStop.single { it.event == "breakpoint" }["body"].asJsonObject["breakpoint"].asJsonObject
                        assertThat(installed["verified"].asBoolean).describedAs(installed.toString()).isTrue()
                        assertThat(untilStop.last()["body"].asJsonObject["reason"].asString).isEqualTo("breakpoint")

                        // a client that ends its input right after its disconnect, whose answer comes once the program
                        // has let go of the debugger
                        client.request(5, "disconnect")
                        client.close()
                        client
                    }
                assertThat(ended.rest().single { it.response == "disconnect" }["success"].asBoolean).isTrue()
                assertThat(program.exit()).isEqualTo(0)
                assertThat(program.output).contains("sum 3")
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    fun `a Gradle launch has the client run the program, which connects, stops at a breakpoint and exits`() {
        TaskClient(LOOPED).use { client ->
            val runs = EmbeddedRuns(mock(Adapter::class.java), { client }, attachLimit = ATTACH_LIMIT)
            DebugSessions(runs, { client }).use { sessions ->
                val id = sessions.start().sessionId
                val source = directory.resolve("Looped.x").toFile().canonicalPath
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(id, 2, "launch", """{"module": "Looped", "moduleUri": "${File(source).toURI()}", "buildMode": "gradle"}""")
                sessions.request(id, 3, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": [{"line": $LOOP_LINE}]}""")
                sessions.request(id, 4, "configurationDone")
                val untilStop = client.messages.until(id) { it.event == "stopped" }
                assertThat(untilStop.single { it.response == "launch" }["success"].asBoolean).isTrue()
                val task = client.tasks.single()
                assertThat(task.sessionId).isEqualTo(id)
                assertThat(task.module).isEqualTo("Looped")
                assertThat(task.buildMode).isEqualTo("gradle")
                // a launch without tests has the task run the module
                assertThat(task.tests).isNull()
                assertThat(task.debug).matches("connect:127\\.0\\.0\\.1:\\d+,suspend,token=[-0-9a-f]+")
                val stopped = untilStop.last()["body"].asJsonObject
                assertThat(stopped["reason"].asString).isEqualTo("breakpoint")

                sessions.request(id, 5, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": []}""")
                sessions.request(id, 6, "continue", """{"threadId": ${stopped["threadId"].asInt}}""")
                val end = client.messages.until(id) { it.event == "terminated" }
                assertThat(end.single { it.event == "exited" }["body"].asJsonObject["exitCode"].asInt).isZero()
                val program = client.programs.single()
                assertThat(program.exit()).isEqualTo(0)
                assertThat(program.output).contains("sum 3")
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    fun `a Gradle launch that names its module only by name finds it in the workspace's folders`() {
        TaskClient(LOOPED).use { client ->
            val folder = directory.toRealPath().toFile()
            // no compiler, so no source graph, and no source file in the launch: only the workspace's folders
            val runs = EmbeddedRuns(mock(Adapter::class.java), { client }, attachLimit = ATTACH_LIMIT) { listOf(folder) }
            DebugSessions(runs, { client }).use { sessions ->
                val id = sessions.start().sessionId
                val source = File(folder, "Looped.x").path
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(id, 2, "launch", """{"module": "Looped", "buildMode": "gradle"}""")
                sessions.request(id, 3, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": [{"line": $LOOP_LINE}]}""")
                sessions.request(id, 4, "configurationDone")
                // a refused breakpoint is a breakpoint event too, and then no stop comes
                val installed =
                    client.messages
                        .eventBody(id, "breakpoint")["breakpoint"]
                        .asJsonObject
                assertThat(installed["verified"].asBoolean).describedAs(installed.toString()).isTrue()
                val stopped =
                    client.messages
                        .eventBody(id, "stopped")
                assertThat(stopped["reason"].asString).isEqualTo("breakpoint")

                sessions.request(id, 5, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": []}""")
                sessions.request(id, 6, "continue", """{"threadId": ${stopped["threadId"].asInt}}""")
                val end = client.messages.until(id) { it.event == "terminated" }
                assertThat(end.single { it.event == "exited" }["body"].asJsonObject["exitCode"].asInt).isZero()
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    fun `a line typed to a Gradle launch goes to its Gradle command, and stopping it ends the task, and the program with it`() {
        TaskClient(LOOPED).use { client ->
            val typed = LinkedBlockingQueue<RunInputParams>()
            val runs = EmbeddedRuns(mock(Adapter::class.java), { client }, attachLimit = ATTACH_LIMIT, gradleInput = typed::add)
            DebugSessions(runs, { client }).use { sessions ->
                val id = sessions.start().sessionId
                val source = directory.resolve("Looped.x").toFile().canonicalPath
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(id, 2, "launch", """{"module": "Looped", "moduleUri": "${File(source).toURI()}", "buildMode": "gradle"}""")
                sessions.request(id, 3, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": [{"line": $LOOP_LINE}]}""")
                sessions.request(id, 4, "configurationDone")
                client.messages.until(id) { it.event == "stopped" }

                sessions.request(id, 5, "evaluate", """{"expression": "Grace", "context": "repl"}""")
                assertThat(typed.awaited("the typed line")).isEqualTo(RunInputParams(client.tasks.single().runId, "Grace\n"))

                sessions.request(id, 6, "disconnect")
                val end = client.messages.until(id) { it.event == "terminated" }
                assertThat(end.filter { it.event == "output" }.joinToString("") { it["body"].asJsonObject["output"].asString })
                    .contains(EmbeddedRuns.stoppedWith(DebugTask.GRADLE))
                assertThat(client.programs.single().exit()).isNotZero()
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    fun `a Gradle launch whose task ends before the program connects fails with the task's exit code, and names what asks for the JIT`() {
        val messages = DebugClient()
        val client =
            object : XtcClientProtocol by messages {
                override fun debugTask(params: DebugTaskParams) = CompletableFuture.completedFuture(DebugTaskResult(3))
            }
        // the launcher refuses the debugger for a program on the JIT, which Jitted's xtcRun and Looped's xtcTest ask for
        val jitted = XdkRunSettings(":app", null, null, emptyList(), emptyList(), jit = true)
        val runs =
            EmbeddedRuns(
                mock(Adapter::class.java),
                { client },
                attachLimit = ATTACH_LIMIT,
                runSettings = { mapOf("Jitted" to jitted, "Looped" to jitted.copy(jit = false, testJit = true)) },
            )
        DebugSessions(runs, { client }).use { sessions ->
            fun failure(launch: String): String {
                val id = sessions.start().sessionId
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(id, 2, "launch", launch)
                sessions.request(id, 3, "configurationDone")
                val answer = messages.until(id) { it.response == "launch" }.last()
                assertThat(answer["success"].asBoolean).isFalse()
                return answer["message"].asString
            }
            val ended = "Run failed: Gradle ended with exit code 3 before the program started; its output says why."

            fun refused(setting: String) =
                "$ended The debugger works only with the interpreter, but Gradle project :app's $setting sets jit = true. To debug, " +
                    "set it to false and refresh the Gradle model."
            assertThat(failure("""{"module": "Looped", "buildMode": "gradle"}""")).isEqualTo(ended)
            assertThat(failure("""{"module": "Looped", "buildMode": "gradle", "tests": []}""")).isEqualTo(refused("xtcTest"))
            assertThat(failure("""{"module": "Jitted", "buildMode": "gradle"}""")).isEqualTo(refused("xtcRun"))
            assertThat(runs.tracked()).isZero()
        }
    }

    @Test
    fun `a command-line launch has the client run the xtc command, whose program connects, stops at a breakpoint and exits`() {
        TaskClient(LOOPED).use { client ->
            val runs = EmbeddedRuns(mock(Adapter::class.java), { client }, attachLimit = ATTACH_LIMIT)
            DebugSessions(runs, { client }).use { sessions ->
                val id = sessions.start().sessionId
                val source = directory.resolve("Looped.x").toFile().canonicalPath
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(
                    id,
                    2,
                    "launch",
                    """{"module": "Looped", "moduleUri": "${File(source).toURI()}", "args": ["a"], "buildMode": "commandLine"}""",
                )
                sessions.request(id, 3, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": [{"line": $LOOP_LINE}]}""")
                sessions.request(id, 4, "configurationDone")
                val untilStop = client.messages.until(id) { it.event == "stopped" }
                assertThat(untilStop.single { it.response == "launch" }["success"].asBoolean).isTrue()
                val task = client.tasks.single()
                assertThat(task.buildMode).isEqualTo("commandLine")
                assertThat(task.module).isEqualTo("Looped")
                assertThat(task.args).containsExactly("a")
                assertThat(task.debug).matches("connect:127\\.0\\.0\\.1:\\d+,suspend,token=[-0-9a-f]+")

                sessions.request(id, 5, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": []}""")
                sessions.request(id, 6, "continue", """{"threadId": ${untilStop.last()["body"].asJsonObject["threadId"].asInt}}""")
                val end = client.messages.until(id) { it.event == "terminated" }
                assertThat(end.single { it.event == "exited" }["body"].asJsonObject["exitCode"].asInt).isZero()
                assertThat(
                    (untilStop + end).filter { it.event == "output" }.joinToString("") { it["body"].asJsonObject["output"].asString },
                ).contains("Running Looped with xtc under the debugger...", "Debugging Looped, which xtc runs.")
                assertThat(client.programs.single().exit()).isEqualTo(0)
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    fun `stopping a command-line launch ends the xtc command, and one that ends first fails with its exit code`() {
        TaskClient(LOOPED).use { client ->
            val runs = EmbeddedRuns(mock(Adapter::class.java), { client }, attachLimit = ATTACH_LIMIT)
            DebugSessions(runs, { client }).use { sessions ->
                val id = sessions.start().sessionId
                val source = directory.resolve("Looped.x").toFile().canonicalPath
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(
                    id,
                    2,
                    "launch",
                    """{"module": "Looped", "moduleUri": "${File(source).toURI()}", "buildMode": "commandLine"}""",
                )
                sessions.request(id, 3, "setBreakpoints", """{"source": {"path": "$source"}, "breakpoints": [{"line": $LOOP_LINE}]}""")
                sessions.request(id, 4, "configurationDone")
                client.messages.until(id) { it.event == "stopped" }

                sessions.request(id, 5, "disconnect")
                val end = client.messages.until(id) { it.event == "terminated" }
                assertThat(end.filter { it.event == "output" }.joinToString("") { it["body"].asJsonObject["output"].asString })
                    .contains("Stopped, with its xtc command.")
                assertThat(client.programs.single().exit()).isNotZero()
                assertThat(runs.tracked()).isZero()
            }
        }

        val messages = DebugClient()
        val ended =
            object : XtcClientProtocol by messages {
                override fun debugTask(params: DebugTaskParams) = CompletableFuture.completedFuture(DebugTaskResult(3))
            }
        // xtc takes nothing from the Gradle build, so its failure names no setting of it
        val jitted = XdkRunSettings(":app", null, null, emptyList(), emptyList(), jit = true)
        val runs =
            EmbeddedRuns(mock(Adapter::class.java), { ended }, attachLimit = ATTACH_LIMIT, runSettings = { mapOf("Looped" to jitted) })
        DebugSessions(runs, { ended }).use { sessions ->
            val id = sessions.start().sessionId
            sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
            sessions.request(id, 2, "launch", """{"module": "Looped", "buildMode": "commandLine"}""")
            sessions.request(id, 3, "configurationDone")
            val launch = messages.until(id) { it.response == "launch" }.last()
            assertThat(launch["message"].asString)
                .isEqualTo("Run failed: xtc ended with exit code 3 before the program started; its output says why.")
            assertThat(runs.tracked()).isZero()
        }
    }

    @Test
    fun `a detach lets the program run on without the debugger's breakpoints`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend").use { program ->
            val events = Events()
            val attached = AttachedProgram.attach("127.0.0.1", program.port(), null, events, ATTACH_LIMIT)
            attached.debug(program.sourceDirs, program.breakpointAt(LOOP_LINE)).awaited()
            assertThat(events.next()).startsWith("breakpoints")
            assertThat(events.next()).startsWith("stopped")

            attached.detach()
            assertThat(events.next()).isEqualTo("detached null")
            assertThat(program.exit()).isEqualTo(0)
            assertThat(program.output).contains("sum 3")
        }
    }

    @Test
    fun `a debugger that asks for it stops a waiting program at its first line`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend").use { program ->
            val events = Events()
            val attached = AttachedProgram.attach("127.0.0.1", program.port(), null, events, ATTACH_LIMIT)
            attached.debug(emptyMap(), DebugSetup(emptyList(), stopOnEntry = true)).awaited()
            assertThat(events.next()).isEqualTo("stopped entry []")
            val thread = attached.threads(AttachedProgram.RUN).awaited().first()
            assertThat(
                attached
                    .stackTrace(AttachedProgram.RUN, thread.id)
                    .awaited()
                    .first()
                    .line,
            ).isEqualTo(FIRST_LINE)

            attached.resume(AttachedProgram.RUN)
            assertThat(events.next()).isEqualTo("exited 0")
            assertThat(program.exit()).isEqualTo(0)
        }
    }

    @Test
    fun `the debugger's setup sets how long a lazy variable's code may run, and code that never ends stops then`() {
        launch(SPINNING, "listen:127.0.0.1:0,suspend").use { program ->
            val events = Events()
            val attached = AttachedProgram.attach("127.0.0.1", program.port(), null, events, ATTACH_LIMIT)
            attached.debug(program.sourceDirs, program.breakpointAt(SPINNING_LINE).copy(onDemand = 300.milliseconds)).awaited()
            assertThat(events.next()).isEqualTo("breakpoints ${program.source} [true]")
            assertThat(events.next()).isEqualTo("stopped breakpoint [1]")

            fun variables(reference: Int) =
                attached.variables(AttachedProgram.RUN, reference, false, ChildFilter.ALL, 0, 0).awaited().associateBy { it.name }
            val thread = attached.threads(AttachedProgram.RUN).awaited().first()
            val frame = attached.stackTrace(AttachedProgram.RUN, thread.id).awaited().first()
            val locals = attached.scopes(AttachedProgram.RUN, frame.id).awaited().single()
            val spinner = variables(locals.variablesReference).getValue("spinner")
            val spins = variables(spinner.variablesReference).getValue("spins")
            assertThat(spins.lazy).isTrue()
            assertThatThrownBy { variables(spins.variablesReference) }
                .isInstanceOf(ExecutionException::class.java)
                .cause()
                .hasMessage("spins did not finish within 300 ms, so it was ended.")

            attached.setBreakpoints(AttachedProgram.RUN, SourceBreakpoints(program.source, emptyList())).awaited()
            attached.resume(AttachedProgram.RUN)
            assertThat(events.next()).isEqualTo("exited 0")
            assertThat(program.exit()).isEqualTo(0)
        }
    }

    @Test
    fun `a debugger without the program's token is refused, and the program waits for one with it`() {
        launch(LOOPED, "listen:127.0.0.1:0,suspend,token=secret").use { program ->
            val port = program.port()
            assertThatThrownBy { AttachedProgram.attach("127.0.0.1", port, "guess", Events(), ATTACH_LIMIT) }
                .isInstanceOf(IOException::class.java)
                .hasMessageContaining("The token does not match")

            val events = Events()
            AttachedProgram
                .attach(
                    "127.0.0.1",
                    port,
                    "secret",
                    events,
                ).debug(emptyMap(), DebugSetup(emptyList()))
                .awaited()
            assertThat(events.next()).isEqualTo("exited 0")
            assertThat(program.exit()).isEqualTo(0)
        }
    }

    @Test
    fun `the agent connects to a debugger that waits for the program, and a command it cannot take fails alone`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            launch(LOOPED, "connect:127.0.0.1:${server.localPort},suspend").use { program ->
                server.soTimeout = LIVELOCK.inWholeMilliseconds.toInt()
                // the conversation runs on a thread of its own, which the watchdog watches; the socket's limit is a guard
                awaitCall("the debugger's conversation with the agent") {
                    server.accept().use { socket ->
                        socket.soTimeout = LIVELOCK.inWholeMilliseconds.toInt()
                        val out = PrintStream(socket.getOutputStream(), true, Charsets.UTF_8)
                        val lines = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                        out.println("""{"command":"attach","id":7}""")
                        val ready = JsonParser.parseString(lines.readLine()).asJsonObject
                        assertThat(ready["event"].asString).isEqualTo("ready")
                        assertThat(ready["protocol"].asInt).isEqualTo(RunWorkerIdentity.PROTOCOL)
                        assertThat(ready["module"].asString).isEqualTo("Looped")

                        // a blank line and a command without its request change nothing: the debugger stays attached
                        out.println()
                        out.println("""{"command":"threads","id":7}""")
                        out.println("""{"command":"debug","id":7}""")
                        val events = generateSequence { lines.readLine() }.map { JsonParser.parseString(it).asJsonObject }.toList()
                        assertThat(events.map { it.name() }).containsExactly("log", "started 7", "exit 7")
                        assertThat(events.first()["text"].asString).startsWith("The debugger command threads failed")
                        assertThat(events.last()["code"].asInt).isEqualTo(0)
                    }
                }
                assertThat(program.exit()).isEqualTo(0)
            }
        }
    }

    @Test
    fun `with no debugger attached, assert debug does not hold the program`() {
        launch(BREAKS, "listen:127.0.0.1:0").use { program ->
            program.port()
            assertThat(program.exit()).isEqualTo(0)
            assertThat(program.output).contains("before", "after")
        }
    }

    /** Initializes the debug session [id], attaches it to [program] with a breakpoint on its loop's line, and ends the configuration. */
    private fun DebugSessions.attachAtLoop(
        id: String,
        program: Program,
    ) {
        request(id, 1, "initialize", """{"adapterID": "xtc"}""")
        request(id, 2, "attach", """{"port": ${program.port()}}""")
        request(id, 3, "setBreakpoints", """{"source": {"path": "${program.source}"}, "breakpoints": [{"line": $LOOP_LINE}]}""")
        request(id, 4, "configurationDone")
    }

    /** Runs a program from its source with `--debug` and the [options] given, in a JVM of its own. */
    private fun launch(
        text: String,
        options: String,
    ): Program {
        val name = Regex("module (\\w+)").find(text)!!.groupValues[1]
        val source = directory.resolve("$name.x").toFile().apply { writeText(text.trimIndent()) }
        val process =
            ProcessBuilder(
                currentJava(),
                "-cp",
                System.getProperty("java.class.path"),
                "org.xvm.tool.Launcher",
                "run",
                "-L",
                xdk.path,
                "-o",
                directory.toString(),
                "--debug",
                options,
                source.path,
            ).redirectErrorStream(true).start()
        return Program(process, source.canonicalPath, name)
    }

    /** A program's JVM, its output lines as they come, its source file, and the name of its module. */
    private class Program(
        private val process: Process,
        val source: String,
        module: String,
    ) : AutoCloseable {
        private val lines = LinkedBlockingQueue<String>()
        private val seen = CopyOnWriteArrayList<String>()

        /** The directory of the program's source, by its module's name, as a host gives it to the debugger. */
        val sourceDirs = mapOf(module to File(source).parent)

        init {
            Thread.ofVirtual().start {
                process.inputReader(Charsets.UTF_8).lineSequence().forEach { line ->
                    seen += line
                    lines += line
                }
            }
        }

        /** Everything the program printed so far. */
        val output: String get() = seen.joinToString("\n")

        /** The port the agent listens on, as it printed it. */
        fun port(): Int {
            while (true) {
                val line = lines.awaited(what { "the agent to listen:\n$output" })
                LISTENING.find(line)?.let { return it.groupValues[1].toInt() }
            }
        }

        fun breakpointAt(line: Int) = DebugSetup(listOf(SourceBreakpoints(source, listOf(BreakpointRequest(1, line)))))

        /** A breakpoint on the line where the first of Counters' counters counts, at the specified count. */
        fun firstCounterAt(count: Int) =
            DebugSetup(listOf(SourceBreakpoints(source, listOf(BreakpointRequest(1, COUNT_LINE, "n == $count && limit == 2000000")))))

        fun exit(): Int {
            check(process.awaited(what { "the program to end:\n$output" }))
            return process.exitValue()
        }

        override fun close() {
            process.destroyForcibly()
        }
    }

    /**
     * A client that runs each debug task, a Gradle task's or the xtc command's, as a program from [text]'s source, with
     * the task's `--debug`, and answers with the program's exit; canceling a task ends its program, as an editor's
     * Gradle run or xtc command ends. [messages] has the DAP messages of the sessions.
     */
    private inner class TaskClient(
        private val text: String,
        val messages: DebugClient = DebugClient(),
    ) : XtcClientProtocol by messages,
        AutoCloseable {
        val tasks = CopyOnWriteArrayList<DebugTaskParams>()
        val programs = CopyOnWriteArrayList<Program>()

        override fun debugTask(params: DebugTaskParams): CompletableFuture<DebugTaskResult> {
            tasks += params
            val program = launch(text, params.debug)
            programs += program
            val task = CompletableFuture.supplyAsync { DebugTaskResult(program.exit()) }
            task.whenComplete { _, failure -> if (failure != null) program.close() }
            return task
        }

        override fun close() = programs.forEach(Program::close)
    }

    /** A run's events, each in words, in order. */
    private class Events : ProgramEvents {
        private val events = LinkedBlockingQueue<String>()

        fun next(): String = events.awaited("an event")

        override fun output(text: String) {
            events += "output $text"
        }

        override fun exited(
            code: Long?,
            error: String?,
        ) {
            events += "exited ${code ?: error}"
        }

        override fun breakpoints(
            path: String,
            states: List<BreakpointState>,
        ) {
            events += "breakpoints $path ${states.map { it.verified }}"
        }

        override fun stopped(stop: StopState) {
            events += "stopped ${stop.reason} ${stop.breakpointIds}"
        }

        override fun detached(reason: String?) {
            events += "detached $reason"
        }
    }

    private fun JsonObject.name() = listOfNotNull(this["event"].asString, this["id"]?.asLong).joinToString(" ")

    private companion object {
        /** How long attaching waits for the program to answer: an hour, so that only a hang reaches it. */
        val ATTACH_LIMIT = LIVELOCK

        val LISTENING = Regex("Listening for the debugger at [^ ]+:(\\d+)$")

        /** A module whose run() adds in a loop on line 6 and prints the sum. */
        const val LOOPED = """
            module Looped {
                void run() {
                    @Inject Console console;
                    Int sum = 0;
                    for (Int i : 0 ..< 3) {
                        sum += i;
                    }
                    console.print($"sum {sum}");
                }
            }
            """

        const val LOOP_LINE = 6

        /** The first line of Looped's code: its injection. */
        const val FIRST_LINE = 3

        /**
         * A module whose run() has two Counter services count at once, one to 2,000,000 and one to 3,000,000, on line
         * 7, and prints the sum of their counts once both are done.
         */
        const val COUNTERS = """
            module Counters {
                service Counter {
                    Int n;

                    void count(Int limit) {
                        for (Int i : 0 ..< limit) {
                            ++n;
                        }
                    }

                    Int counted() = n;
                }

                void run() {
                    Counter first  = new Counter();
                    Counter second = new Counter();
                    first.count^(2_000_000);
                    second.count^(3_000_000);
                    @Inject Console console;
                    console.print($"sum {first.counted() + second.counted()}");
                }
            }
            """

        const val COUNT_LINE = 7

        /** A module whose run() stops on line 14 with a Spinner, whose spins never ends. */
        const val SPINNING = """
            module Spinning {
                class Spinner {
                    Int spins.get() {
                        Int count = 0;
                        while (True) {
                            ++count;
                        }
                    }
                }

                void run() {
                    Spinner spinner = new Spinner();
                    @Inject Console console;
                    console.print("spinner");
                }
            }
            """

        const val SPINNING_LINE = 14

        const val BREAKS = """
            module Breaks {
                void run() {
                    @Inject Console console;
                    console.print("before");
                    assert:debug;
                    console.print("after");
                }
            }
            """
    }
}
