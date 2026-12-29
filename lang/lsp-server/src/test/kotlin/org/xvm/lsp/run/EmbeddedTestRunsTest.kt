package org.xvm.lsp.run

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.jsonrpc.json.MessageJsonHandler
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.debug.ProgramEvents
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkRunSettings
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.adapter.xdk.XdkTest
import org.xvm.lsp.protocol.DebugSessionParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.TestSelector
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.DebugSessions
import org.xvm.lsp.server.EmbeddedRuns
import org.xvm.lsp.server.TestLines
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue

/** A module's tests, as the editors find them, and their runs with xunit, with and without the debugger. */
class EmbeddedTestRunsTest {
    @TempDir lateinit var directory: Path

    @BeforeEach
    fun canonicalDirectory() {
        directory = directory.toRealPath()
        CompilerTestSupport.configure()
    }

    @Test
    fun `a module's tests are found under it and its classes, each with the selector that runs it alone`() {
        val mathy = source("Mathy.x", MATHY)
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Mathy", mathy)))
            assertThat(adapter.compile(mathy, MATHY).success).isTrue()

            val module = adapter.tests().single()
            assertThat(module.module).isEqualTo("Mathy")
            assertThat(module.uri).isEqualTo(mathy)
            val root = module.tests
            assertThat(root.kind).isEqualTo(XdkTest.MODULE)
            assertThat(root.children.map { Triple(it.selector, it.name, it.kind) }).containsExactly(
                Triple("adds", "adds", XdkTest.TEST),
                Triple("fails", "fails", XdkTest.TEST),
                Triple("Inner", "Inner", XdkTest.CLASS),
            )
            assertThat(
                root.children
                    .last()
                    .children
                    .map { it.selector },
            ).containsExactly("Inner.works")
            // each at its declaration's name, on its zero-based line
            assertThat(root.children.map { it.location?.startLine }).containsExactly(2, 7, 12)
            assertThat(
                root.children
                    .last()
                    .children
                    .single()
                    .location
                    ?.startLine,
            ).isEqualTo(14)

            // as the client reads them: the protocol's JSON writes an enum as its ordinal, so the kinds are strings
            val json =
                MessageJsonHandler(emptyMap())
                    .gson
                    .toJsonTree(module)
                    .asJsonObject["tests"]
                    .asJsonObject
            assertThat(json["kind"].asString).isEqualTo("module")
            assertThat(json["children"].asJsonArray.map { it.asJsonObject["kind"].asString }).containsExactly("test", "test", "class")
        }
    }

    @Test
    fun `a Gradle project's test module, which discovery finds beside the module it imports, has its tests listed`() {
        source("src/main/x/GradleTested.x", "module GradleTested { void run() {} }")
        val text =
            """
            module GradleTestedTest {
                package app import GradleTested;

                class MathTest {
                    @Test
                    void adds() {
                        assert 1 + 1 == 2;
                    }
                }
            }
            """.trimIndent()
        val tests = source("src/test/x/GradleTestedTest.x", text)
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.discoverSourceModules()
            val compiled = adapter.compile(tests, text)
            assertThat(compiled.success).describedAs(compiled.diagnostics.toString()).isTrue()

            val module = adapter.tests().single { it.module == "GradleTestedTest" }
            assertThat(
                module.tests.children
                    .single()
                    .children
                    .map { it.selector },
            ).containsExactly("MathTest.adds")
        }
    }

    @Test
    fun `a test is a method whose annotation is a Test of a group other than Omit, as xunit's discovery takes it`() {
        val grouped = source("Grouped.x", GROUPED)
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Grouped", grouped)))
            val compiled = adapter.compile(grouped, GROUPED)
            assertThat(compiled.success).describedAs(compiled.diagnostics.toString()).isTrue()

            // not those of Test.Omit, by name or not, nor xunit's BeforeEach, which extends Test as Test.Omit
            assertThat(
                adapter
                    .tests()
                    .single()
                    .tests.children
                    .map { it.selector },
            ).containsExactly("unit", "slow", "repeated", "smoke")
        }
    }

    @Test
    fun `a module without tests has none to run`() {
        val app = source("App.x", "module App { void run() {} }")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("App", app)))
            assertThat(adapter.compile(app, "module App { void run() {} }").success).isTrue()

            assertThat(adapter.tests()).isEmpty()
        }
    }

    @Test
    @Slow
    fun `a run of a module's tests reports each as a test event apart from the output, and a failed test fails the run`() {
        val mathy = source("Mathy.x", MATHY)
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Mathy", mathy)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                val started = runs.run(RunParams(module = "Mathy", moduleName = "Mathy", runId = "all", tests = emptyList()))
                assertThat(started.awaited().runId).isEqualTo("all")
                val exit = client.exits.awaited()!!
                val output = client.output.toString()
                val events = client.events("all")

                assertThat(events.first()).isEqualTo(TestEvent(TestEvent.RUN, version = 1))
                assertThat(events.filter { it.event == TestEvent.STARTED }.map { listOf(it.id, it.parent, it.selector, it.container) })
                    .containsExactly(
                        listOf("Mathy:", null, "", true),
                        listOf("Mathy:void adds()", "Mathy:", "adds", false),
                        listOf("Mathy:void fails()", "Mathy:", "fails", false),
                        listOf("Mathy:Inner", "Mathy:", "Inner", true),
                        listOf("Mathy:Inner.void works()", "Mathy:Inner", "Inner.works", false),
                    )
                val finished = events.filter { it.event == TestEvent.FINISHED }.associateBy { it.id }
                assertThat(finished.keys).containsExactlyInAnyOrder(
                    "Mathy:",
                    "Mathy:void adds()",
                    "Mathy:void fails()",
                    "Mathy:Inner",
                    "Mathy:Inner.void works()",
                )
                assertThat(finished.getValue("Mathy:void adds()").status).isEqualTo("passed")
                assertThat(finished.getValue("Mathy:void fails()").status).isEqualTo("failed")
                assertThat(finished.getValue("Mathy:void fails()").message).isEqualTo("one and one are not three")
                assertThat(finished.getValue("Mathy:void fails()").details).contains("one and one are not three")
                assertThat(output).contains("inside works").doesNotContain(TestEvent.MARKER)
                assertThat(exit.error).isNull()
                assertThat(exit.exitCode).isNotZero()
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `a run of a module's tests has the JVM options of Gradle's xtcTest, not xtcRun's, as its output says`() {
        val tested = source("GradleTested.x", GRADLE_TESTED)
        val client = RunClient()
        val settings =
            XdkRunSettings(
                ":app",
                null,
                null,
                listOf("-Dxvm.gradle.origin=run"),
                listOf("-Dxvm.gradle.origin=test", "-cp", "lib.jar"),
                testJit = true,
            )
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("GradleTested", tested)))
            val gradle = mapOf("GradleTested" to settings)
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS), runSettings = { gradle }).use { runs ->
                runs.run(RunParams(module = "GradleTested", moduleName = "GradleTested", runId = "gradle", tests = emptyList())).awaited()
                val exit = client.exits.awaited()!!

                assertThat(client.output.toString()).contains(
                    "From Gradle project :app's xtcTest: JVM options [-Dxvm.gradle.origin=test].",
                    "Left out of Gradle project :app's xtcTest JVM options: -cp lib.jar " +
                        "(the run's JVM has the language server's class path).",
                    "This run uses the interpreter, although Gradle project :app's xtcTest sets jit = true",
                )
                val finished = client.events("gradle").filter { it.event == TestEvent.FINISHED }.associateBy { it.id }
                assertThat(finished.getValue("GradleTested:void origin()").status)
                    .describedAs(client.output.toString())
                    .isEqualTo("passed")
                assertThat(exit.error).isNull()
                assertThat(exit.exitCode).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `a test that throws other than by failing an assertion is aborted, a disabled one skipped, and the console counts both`() {
        val broken = source("Broken.x", BROKEN)
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Broken", broken)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                runs.run(RunParams(module = "Broken", moduleName = "Broken", runId = "broken", tests = emptyList())).awaited()
                val exit = client.exits.awaited()!!
                val output = client.output.toString()
                val events = client.events("broken")
                val finished = events.filter { it.event == TestEvent.FINISHED }.associateBy { it.id }

                assertThat(finished.getValue("Broken:void passes()").status).isEqualTo("passed")
                // a plain assert throws IllegalState, and assert:once an Assertion, which extends it
                assertThat(finished.getValue("Broken:void fails()").status).isEqualTo("failed")
                assertThat(finished.getValue("Broken:void failsOnce()").status).isEqualTo("failed")
                val breaks = finished.getValue("Broken:void breaks()")
                assertThat(breaks.status).isEqualTo("aborted")
                assertThat(breaks.message).isEqualTo("not yet")
                assertThat(breaks.details).contains("Unsupported").contains("(Broken.x:23)")
                assertThat(events.filter { it.event == TestEvent.SKIPPED }.map { it.id to it.message })
                    .containsExactly("Broken:void waits()" to "later")
                assertThat(finished).doesNotContainKey("Broken:void waits()")
                // the console's summary of the module agrees with the events
                assertThat(output)
                    .contains("(passed=1 failed=2 skipped=1 errors=1)")
                    .doesNotContain("waits ran")
                assertThat(exit.exitCode).isNotZero()
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `a test whose AfterEach fails after it threw reports what it threw, and the failure after it as suppressed`() {
        val cleaned = source("Cleaned.x", CLEANED)
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Cleaned", cleaned)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                runs.run(RunParams(module = "Cleaned", moduleName = "Cleaned", runId = "cleaned", tests = emptyList())).awaited()
                client.exits.awaited()!!
                val breaks = client.events("cleaned").single { it.event == TestEvent.FINISHED && it.id == "Cleaned:void breaks()" }

                assertThat(breaks.status).isEqualTo("aborted")
                assertThat(breaks.message).isEqualTo("not yet")
                assertThat(breaks.details)
                    .contains("Unsupported: not yet")
                    .contains("(Cleaned.x:6)")
                    .contains("Suppressed: IllegalState: not cleaned up")
                    .contains("(Cleaned.x:12)")
                assertThat(client.output.toString()).contains("Suppressed: IllegalState: not cleaned up")
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `a run of one selected class runs its test alone, and passes`() {
        val mathy = source("Mathy.x", MATHY)
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Mathy", mathy)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                runs
                    .run(
                        RunParams(module = "Mathy", runId = "one", tests = listOf(TestSelector("Inner", "class"))),
                    ).awaited()
                val exit = client.exits.awaited()!!
                val tests = client.events("one").filter { it.event == TestEvent.STARTED && it.container == false }

                assertThat(tests.map { it.selector }).containsExactly("Inner.works")
                assertThat(client.output.toString()).contains("inside works")
                assertThat(exit.exitCode).isZero()
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `each event's ID starts with its module's declared name, a qualified one too, which names its Gradle project`() {
        val qualified = source("lib/src/test/x/Qualified.x", QUALIFIED)
        // the module as an imported Gradle model has it, its project's path by the module's name
        val inputs =
            XdkBuildModel
                .read(
                    listOf(
                        JsonObject().apply {
                            addProperty("schemaVersion", 1)
                            add(
                                "sourceSets",
                                Gson().toJsonTree(
                                    listOf(
                                        mapOf(
                                            "projectId" to "lib",
                                            "sourceSet" to "test",
                                            "sourceFiles" to listOf(qualified),
                                            "moduleRoots" to listOf(qualified),
                                            "resourceRoots" to emptyList<String>(),
                                            "projectDependencies" to emptyList<String>(),
                                            "modulePath" to emptyList<String>(),
                                            "buildTreePath" to ":lib",
                                        ),
                                    ),
                                ),
                            )
                        },
                    ),
                ).resolve()
        assertThat(inputs.projects).containsExactlyEntriesOf(mapOf(QUALIFIED_NAME to ":lib"))
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceBuildInputs(inputs)
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                runs
                    .run(
                        RunParams(module = QUALIFIED_NAME, moduleName = QUALIFIED_NAME, runId = "qualified", tests = emptyList()),
                    ).awaited()
                val exit = client.exits.awaited()!!
                val started = client.events("qualified").filter { it.event == TestEvent.STARTED }

                assertThat(exit.exitCode).isZero()
                assertThat(started.map { it.id }).containsExactly(
                    "$QUALIFIED_NAME:",
                    "$QUALIFIED_NAME:void adds()",
                    "$QUALIFIED_NAME:Inner",
                    "$QUALIFIED_NAME:Inner.void works()",
                )
                // the module before the ID's first colon, as the editors read it, is the name the model gives its project by
                assertThat(started.map { it.id!!.substringBefore(':') }.distinct()).containsExactlyElementsOf(inputs.projects.keys)
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `stop ends a test run that never finishes, which reports that it was stopped`() {
        val endless = source("Endless.x", ENDLESS)
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Endless", endless)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                runs.run(RunParams(module = "Endless", runId = "endless", tests = emptyList())).awaited()
                awaitUntil { "spinning" in client.output }
                assertThat(runs.stop(StopRunParams("endless"))).isTrue()

                val exit = client.exits.awaited()!!
                assertThat(exit.error).isEqualTo(TESTS_STOPPED)
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    @Test
    @Slow
    fun `the same tests run twice at once, each run with a folder of its own for xunit's files`() {
        val endless = source("Endless.x", ENDLESS)
        val embedded = directory.resolve("build/xtc/embedded")
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Endless", endless)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                listOf("first", "second").forEachIndexed { before, id ->
                    runs.run(RunParams(module = "Endless", runId = id, tests = emptyList())).awaited()
                    awaitUntil { client.output.split("spinning").size - 1 > before }
                }
                assertThat(embedded.resolve("xunit/modules")).isNotEmptyDirectory()
                assertThat(embedded.resolve("xunit-2/modules")).isNotEmptyDirectory()

                listOf("first", "second").forEach { assertThat(runs.stop(StopRunParams(it))).isTrue() }
                repeat(2) { assertThat(client.exits.awaited()!!.error).isEqualTo(TESTS_STOPPED) }
            }
        }
    }

    @Test
    @Slow
    fun `a test that reads the console finds no input, not the worker's commands, and starts in the run's directory`() {
        val reads = source("Reads.x", READS)
        val helper = source("Helper.x", "module Helper { static String quoted(String text) = $\"[{text}]\"; }")
        val data = Files.createDirectory(directory.resolve("data"))
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Helper", helper), XdkSourceModule("Reads", reads, setOf("Helper"))))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                runs.run(RunParams(module = "Reads", runId = "reads", workingDirectory = data.toString(), tests = emptyList())).awaited()
                val exit = client.exits.awaited()!!

                assertThat(client.output.toString()).contains("read [] in $data")
                assertThat(exit.error).isNull()
                assertThat(exit.exitCode).isZero()
                // the compiled modules went to the worker as data; xunit's own output goes with the build's, wherever the run is
                assertThat(directory.resolve("build/xtc/embedded/lib")).doesNotExist()
                assertThat(directory.resolve("build/xtc/embedded/xunit")).isDirectory()
                assertThat(data).isEmptyDirectory()
            }
        }
    }

    @Test
    @Slow
    fun `a JVM runs tests or a program, one at a time, and refuses another beside it`() {
        val (_, output) =
            ProcessBuilder(currentJava(), "-cp", System.getProperty("java.class.path"), EmbeddedTestsHost::class.java.name)
                .directory(directory.toFile())
                .toItsEnd()

        val lines = output.lines().filter { it.startsWith("host: ") }.map { it.removePrefix("host: ") }
        assertThat(lines).describedAs(output).hasSize(6)
        assertThat(lines[0]).describedAs(output).startsWith("second tests refused: ").contains(TAKEN)
        assertThat(lines[1]).describedAs(output).startsWith("program refused: ").contains("Tests are running in this JVM")
        assertThat(lines[2]).describedAs(output).isEqualTo("first tests ended 0 running=false")
        assertThat(lines[3]).describedAs(output).isEqualTo("third tests ended 0 running=false")
        assertThat(lines[4]).describedAs(output).isEqualTo("program printed hello")
        assertThat(lines[5]).describedAs(output).startsWith("fourth tests refused: ").contains(TAKEN)
    }

    @Test
    fun `a test event is heard whole wherever the worker's output is cut, and the text after the last line comes ahead of the exit`() {
        val heard = mutableListOf<String>()
        val lines =
            TestLines(
                object : ProgramEvents {
                    override fun output(text: String) {
                        heard += text
                    }

                    override fun tested(event: TestEvent) {
                        heard += "${event.event} ${event.id}"
                    }

                    override fun exited(
                        code: Long?,
                        error: String?,
                    ) {
                        heard += "exit $code"
                    }
                },
            )
        val event = TestEvent(event = TestEvent.STARTED, id = "Mathy.adds").line().trimEnd()
        listOf("one\ntw", "o\n${event.take(20)}", event.drop(20), "\r\n\nlast").forEach(lines::output)
        lines.exited(0, null)

        assertThat(heard).containsExactly("one\n", "two\n", "${TestEvent.STARTED} Mathy.adds", "\n", "last", "exit 0")
    }

    @Test
    @Slow
    fun `a debug session of a test stops at a breakpoint in it, and continue runs the test to its end`() {
        val mathy = source("Mathy.x", MATHY)
        val path = directory.resolve("Mathy.x").toString()
        val client = DebugClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.replaceSourceModules(listOf(XdkSourceModule("Mathy", mathy)))
            EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = LIVELOCK_LIMITS)).use { runs ->
                val sessions = DebugSessions(runs, { client })
                val id = sessions.start().sessionId
                sessions.request(id, 1, "initialize", """{"adapterID": "xtc"}""")
                sessions.request(
                    id,
                    2,
                    "launch",
                    """{"module": "Mathy", "moduleUri": "$mathy", "tests": [{"selector": "Inner.works", "kind": "test"}]}""",
                )
                sessions.request(id, 3, "setBreakpoints", """{"source": {"path": "$path"}, "breakpoints": [{"line": 17}]}""")
                sessions.request(id, 4, "configurationDone")
                val untilStop = client.until(id) { it.event == "stopped" }

                assertThat(untilStop.single { it.response == "launch" }["success"].asBoolean).isTrue()
                val stopped = untilStop.last()["body"].asJsonObject
                assertThat(stopped["reason"].asString).isEqualTo("breakpoint")
                sessions.request(id, 5, "stackTrace", """{"threadId": ${stopped["threadId"].asInt}}""")
                val top =
                    client
                        .responseBody(id, "stackTrace")["stackFrames"]
                        .asJsonArray
                        .first()
                        .asJsonObject
                assertThat(top["name"].asString).contains("works")
                assertThat(top["line"].asInt).isEqualTo(17)

                sessions.request(id, 6, "continue", """{"threadId": ${stopped["threadId"].asInt}}""")
                val rest = client.until(id) { it.event == "terminated" }
                val output =
                    (untilStop + rest).filter { it.event == "output" }.joinToString(
                        "",
                    ) { it["body"].asJsonObject["output"].asString }
                assertThat(output).contains("inside works").doesNotContain(TestEvent.MARKER)
                // the test's events come as the DAP event xtcTest, apart from the output
                val works =
                    (untilStop + rest)
                        .filter { it.event == "xtcTest" }
                        .map { it["body"].asJsonObject }
                        .filter { it["id"]?.asString == "Mathy:Inner.void works()" }
                assertThat(works.map { it["event"].asString }).containsExactly(TestEvent.STARTED, TestEvent.FINISHED)
                assertThat(works.first()["selector"].asString).isEqualTo("Inner.works")
                assertThat(works.last()["status"].asString).isEqualTo("passed")
                assertThat(rest.single { it.event == "exited" }["body"].asJsonObject["exitCode"].asInt).isZero()
                sessions.end(DebugSessionParams(id))
                assertThat(runs.tracked()).isZero()
            }
        }
    }

    /** Records the runs' output, test events and exits. */
    private class RunClient :
        XtcClientProtocol,
        LanguageClient by mock(LanguageClient::class.java) {
        val output = StringBuffer()
        val exits = LinkedBlockingQueue<RunExitedParams>()
        private val tested = ConcurrentLinkedQueue<TestEventParams>()

        /** The test events of the run [runId], in the order they came. */
        fun events(runId: String): List<TestEvent> = tested.filter { it.runId == runId }.mapNotNull { it.event }

        override fun runOutput(params: RunOutputParams) {
            output.append(params.text)
        }

        override fun testEvent(params: TestEventParams) {
            tested.add(params)
        }

        override fun runExited(params: RunExitedParams) {
            exits.add(params)
        }
    }

    private fun source(
        path: String,
        text: String,
    ): String = writeSource(directory, path, text)

    private companion object {
        /** A test that passes when the JVM it runs in has the system property `xvm.gradle.origin=test`. */
        val GRADLE_TESTED =
            """
            module GradleTested {
                @Test
                void origin() {
                    @Inject Map<String, String> properties;
                    assert properties.getOrDefault("gradle.origin", "none") == "test";
                }
            }
            """.trimIndent() + "\n"

        /** Two tests of the module, one of which fails, and one of a class in it, which prints. */
        val MATHY =
            """
            module Mathy {
                @Test
                void adds() {
                    assert 1 + 1 == 2;
                }

                @Test
                void fails() {
                    Int n = 1;
                    assert n + n == 3 as "one and one are not three";
                }

                class Inner {
                    @Test
                    void works() {
                        @Inject Console console;
                        console.print("inside works");
                    }
                }
            }
            """.trimIndent() + "\n"

        /**
         * Methods whose annotations are or are not tests: `Test` of the default group and of another, of `Test.Omit` by
         * position and by name, xunit's `BeforeEach` and `RepeatedTest`, and an annotation of its own that extends `Test`.
         */
        val GROUPED =
            """
            module Grouped {
                package xunit import xunit.xtclang.org;

                @Test
                void unit() {}

                @Test("slow")
                void slow() {}

                @Test(Test.Omit)
                void omitted() {}

                @Test(group=Test.Omit)
                void named() {}

                @xunit.annotations.BeforeEach
                void setUp() {}

                @xunit.annotations.RepeatedTest(2)
                void repeated() {}

                @Smoke
                void smoke() {}

                annotation Smoke(String group = Test.Unit)
                        extends Test(group);
            }
            """.trimIndent() + "\n"

        /**
         * Tests that pass, fail an assertion, throw another exception, which aborts the test, and are disabled; line 23
         * throws.
         */
        val BROKEN =
            """
            module Broken {
                package xunit import xunit.xtclang.org;

                @Test
                void passes() {
                    assert 1 + 1 == 2;
                }

                @Test
                void fails() {
                    Int n = 1;
                    assert n + n == 3 as "one and one are not three";
                }

                @Test
                void failsOnce() {
                    Int n = 1;
                    assert:once n + n == 3 as "one and one are still not three";
                }

                @Test
                void breaks() {
                    throw new Unsupported("not yet");
                }

                @Test
                @xunit.annotations.Disabled("later")
                void waits() {
                    @Inject Console console;
                    console.print("waits ran");
                }
            }
            """.trimIndent() + "\n"

        /** A test that throws on line 6, after which its `@AfterEach` fails an assertion on line 12. */
        val CLEANED =
            """
            module Cleaned {
                package xunit import xunit.xtclang.org;

                @Test
                void breaks() {
                    throw new Unsupported("not yet");
                }

                @xunit.annotations.AfterEach
                void cleanUp() {
                    Int n = 1;
                    assert n + n == 3 as "not cleaned up";
                }
            }
            """.trimIndent() + "\n"

        /** The qualified name of [QUALIFIED], as such names as `json.xtclang.org` are. */
        const val QUALIFIED_NAME = "qualified.example.org"

        /** A module with a qualified name, with a test of its own and one of a class in it, which both pass. */
        val QUALIFIED =
            """
            module $QUALIFIED_NAME {
                @Test
                void adds() {
                    assert 1 + 1 == 2;
                }

                class Inner {
                    @Test
                    void works() {
                        assert 2 + 2 == 4;
                    }
                }
            }
            """.trimIndent() + "\n"

        /** Why tests are refused in a JVM whose one runtime is taken. */
        const val TAKEN = "This JVM already runs other modules or tests"

        /** A test that reads the console, with a module of the workspace's. */
        val READS =
            """
            module Reads {
                package helper import Helper;

                @Test
                void reads() {
                    @Inject Console console;
                    @Inject Directory curDir;
                    console.print($"read {helper.quoted(console.readLine())} in {curDir}");
                }
            }
            """.trimIndent()

        /** A test that runs until it is stopped. */
        val ENDLESS =
            """
            module Endless {
                @Test
                void spins() {
                    @Inject Console console;
                    console.print("spinning");
                    // an empty while (True) is rejected as non-terminating
                    for (Int count = 0; count >= 0; ++count) {}
                }
            }
            """.trimIndent()
    }
}
