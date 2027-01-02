package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunGradleParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.run.RunWorker
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.io.path.writeText

/** A client's own commands, run by a real Gradle whose task runs a program that asks for a name. */
class GradleCommandsTest {
    @TempDir lateinit var directory: Path

    private val client = Client()
    private val runs = GradleRuns({ client })
    private val commands = GradleCommands(runs) { client }

    @BeforeEach
    fun build() {
        useRepositoryGradle(directory)
        directory.resolve("settings.gradle.kts").writeText("")
        directory.resolve("Ask.java").writeText(
            """
            void main(String[] args) throws Exception {
                System.setOut(new java.io.PrintStream(System.out, true, "UTF-8"));
                System.err.println("pid " + ProcessHandle.current().pid());
                System.out.print(args[0] + " åäö? ");
                System.out.flush();
                var name = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, "UTF-8")).readLine();
                System.out.println("hello " + name);
                if (args[0].equals("wait")) Thread.sleep(Long.MAX_VALUE);
            }
            """.trimIndent(),
        )
        directory.resolve("build.gradle.kts").writeText(
            """
            tasks.register<Exec>("ask") {
                val java = ProcessHandle.current().info().command().get()
                commandLine(java, "Ask.java", providers.gradleProperty("word").get())
                standardInput = System.`in`
            }
            """.trimIndent(),
        )
    }

    @AfterEach
    fun close() = runs.close()

    @Test
    @Tag("slow")
    fun `a command has the client as its console and exits as Gradle does`() {
        start("-q", "ask", "-Pword=name")
        // the prompt ends in no new line, and comes before anything is typed
        awaitAsserted { assertThat(client.output()).isEqualTo("name åäö? ") }
        // a last line may end with the input
        assertThat(commands.input(RunInputParams(RUN, "Åke", end = true))).isTrue()
        assertThat(client.exited.awaited()).isEqualTo(RunExitedParams(RUN, 0))
        assertThat(client.output()).isEqualTo("name åäö? hello Åke\n")
        assertThat(client.errors()).startsWith("pid ")
        assertThat(commands.input(RunInputParams(RUN, "late"))).isFalse()
    }

    @Test
    @Tag("slow")
    fun `what is typed before an expected command starts reaches it`() {
        commands.expect(RUN)
        assertThat(commands.input(RunInputParams(RUN, "Åke\n"))).isTrue()
        start("-q", "ask", "-Pword=name")
        assertThat(client.exited.awaited()).isEqualTo(RunExitedParams(RUN, 0))
        assertThat(client.output()).endsWith("hello Åke\n")

        commands.expect("never")()
        assertThat(commands.input(RunInputParams("never", "late"))).isFalse()
    }

    @Test
    @Tag("slow")
    fun `a command that fails says why and exits with 1`() {
        start("nothing")
        assertThat(client.exited.awaited()).isEqualTo(RunExitedParams(RUN, 1))
        assertThat(client.errors()).contains("Task 'nothing' not found")
    }

    @Test
    @Tag("slow")
    fun `a command that Gradle cannot run exits with the reason`() {
        start("--no-such-option")
        val exited = client.exited.awaited()
        assertThat(exited.exitCode).isEqualTo(1)
        assertThat(client.errors() + exited.error.orEmpty()).containsOnlyOnce("Unknown command-line option '--no-such-option'")
    }

    @Test
    @Tag("slow")
    fun `stopping a command ends the program that it runs`() {
        start("-q", "ask", "-Pword=wait")
        commands.input(RunInputParams(RUN, "Åke\n"))
        awaitAsserted {
            assertThat(client.output()).endsWith("hello Åke\n")
            assertThat(client.errors()).containsPattern(PID)
        }
        val program =
            ProcessHandle
                .of(
                    PID
                        .toRegex()
                        .find(client.errors())!!
                        .groupValues[1]
                        .toLong(),
                ).get()
        assertThat(commands.stop(StopRunParams(RUN))).isTrue()
        assertThat(client.exited.awaited()).isEqualTo(RunExitedParams(RUN, RunWorker.STOPPED))
        assertThat(program.isAlive).isFalse()
        assertThat(commands.stop(StopRunParams(RUN))).isFalse()
    }

    @Test
    fun `a command does not run in a project that is not trusted`() {
        client.trust = CompletableFuture.completedFuture(false)
        start("ask")
        assertThat(client.exited.awaited())
            .isEqualTo(RunExitedParams(RUN, 1, "Gradle may not run in ${directory.toRealPath()}, as it is not trusted"))
    }

    @Test
    fun `a command stopped before its project is known to be trusted does not run`() {
        val answer = CompletableFuture<Boolean>()
        client.trust = answer
        start("ask")
        client.asked.awaited()
        assertThat(commands.stop(StopRunParams(RUN))).isTrue()
        assertThat(client.exited.awaited()).isEqualTo(RunExitedParams(RUN, RunWorker.STOPPED))
        // the client may have been asked just before its answer was waited for
        awaitAsserted { assertThat(answer).isCancelled() }
        assertThat(client.output() + client.errors()).isEmpty()
    }

    @Test
    fun `the server's end stops a command that waits for the client's answer`() {
        client.trust = CompletableFuture()
        start("ask")
        client.asked.awaited()
        runs.close()
        assertThat(client.exited.awaited()).isEqualTo(RunExitedParams(RUN, RunWorker.STOPPED))
    }

    private fun start(vararg arguments: String) {
        commands.start(RunGradleParams(directory.toUri().toString(), arguments.toList(), RUN)).awaited()
    }

    private class Client :
        XtcClientProtocol,
        LanguageClient by mock(LanguageClient::class.java) {
        var trust: CompletableFuture<Boolean> = CompletableFuture.completedFuture(true)
        val asked = CompletableFuture<Unit>()
        val exited = CompletableFuture<RunExitedParams>()
        private val printed = mutableListOf<RunOutputParams>()

        fun output() = text(null)

        fun errors() = text(true)

        private fun text(error: Boolean?) = synchronized(printed) { printed.filter { it.error == error }.joinToString("") { it.text } }

        override fun mayRunGradle(params: MayRunGradleParams): CompletableFuture<Boolean> = trust.also { asked.complete(Unit) }

        override fun runOutput(params: RunOutputParams) {
            synchronized(printed) { printed += params }
        }

        override fun runExited(params: RunExitedParams) {
            exited.complete(params)
        }
    }

    private companion object {
        const val RUN = "run-1"

        /** The program's line with its process ID, whole. */
        const val PID = "pid (\\d+)\\R"
    }
}
