package org.xtclang.idea.dap

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import org.xtclang.idea.run.EmbeddedExecution
import org.xtclang.idea.run.XtcBuildSettings
import org.xtclang.idea.run.XtcRunConfiguration
import org.xvm.lsp.protocol.DebugTaskParams
import org.xvm.lsp.protocol.DebugTaskResult
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.WholeLines
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import kotlin.io.path.Path

/**
 * Runs the task that a Gradle-mode or command-line debug session's launch asks for (`xtc/debugTask`): the module's
 * Gradle run, in a JVM of its own, or `xtc run`, with the debug options that make the launcher run the program under the
 * session's debugger, which the program then connects to. The task's output goes to the session's console, as an
 * embedded debugged run's does; the server cancels the task when the session stops, which ends it, and the program with
 * it.
 */
internal object DebugTasks {
    private val logger = logger<DebugTasks>()

    /** The `buildMode` of a command-line launch, whose task is `xtc run`. */
    const val COMMAND_LINE = "commandLine"

    fun run(
        project: Project,
        params: DebugTaskParams,
    ): CompletableFuture<DebugTaskResult> {
        val settings = XtcBuildSettings.getInstance(project)
        val handler =
            try {
                process(project, params, settings.gradleProjects)
            } catch (e: ExecutionException) {
                return CompletableFuture.failedFuture(e)
            }
        val result = CompletableFuture<DebugTaskResult>()
        val sessions = DebugSessions.getInstance(project)
        // a test run's events are lines of its output, for the session's Tests tab rather than its console
        val lines = params.tests?.let { WholeLines { sessions.testLine(params.sessionId, it) } }
        handler.addProcessListener(
            object : ProcessListener {
                override fun onTextAvailable(
                    event: ProcessEvent,
                    outputType: Key<*>,
                ) {
                    when (outputType) {
                        ProcessOutputTypes.STDOUT -> lines?.add(event.text) ?: sessions.output(params.sessionId, event.text, "stdout")

                        ProcessOutputTypes.STDERR -> {
                            sessions.output(params.sessionId, event.text, "stderr")
                        }
                    }
                }

                override fun processTerminated(event: ProcessEvent) {
                    lines?.rest()?.takeIf { it.isNotEmpty() }?.let { sessions.testLine(params.sessionId, it) }
                    result.complete(DebugTaskResult(event.exitCode))
                }
            },
        )
        result.whenComplete { _, failure -> if (failure is CancellationException) handler.destroyProcess() }
        handler.startNotify()
        return result
    }

    /** A [line] of a test task's standard output for the debug session [sessionId]: one of xunit's events, or output. */
    private fun DebugSessions.testLine(
        sessionId: String,
        line: String,
    ) {
        TestEvent.parse(line)?.let { tested(sessionId, it) } ?: output(sessionId, "$line\n", "stdout")
    }

    /** The task's process: for a command-line launch, `xtc`'s; otherwise Gradle's, with the module's project from [projects]. */
    private fun process(
        project: Project,
        params: DebugTaskParams,
        projects: Map<String, String>,
    ): ProcessHandler =
        if (params.buildMode == COMMAND_LINE) {
            val command = commandLine(params).withWorkDirectory(project.basePath?.let { Path(it).toFile() })
            logger.info("Running under the debugger: ${command.commandLineString}")
            OSProcessHandler(command)
        } else {
            EmbeddedExecution.gradleHandler(project, gradleArguments(params, projects))
        }

    /** A command-line launch's command line: `xtc run` or `xtc test` as a command-line Run has it, with `--debug`. */
    internal fun commandLine(params: DebugTaskParams): GeneralCommandLine =
        params.tests?.let { XtcRunConfiguration.xtcTestCommandLine(params.module, it, params.debug) }
            ?: XtcRunConfiguration.xtcCommandLine(params.module, params.method, params.args, params.debug)

    /**
     * Gradle's arguments for a launch: the module's run, or its chosen tests, with the debug property, in the module's
     * project from [projects], the imported model's, by its path in the build tree.
     */
    internal fun gradleArguments(
        params: DebugTaskParams,
        projects: Map<String, String> = emptyMap(),
    ): List<String> {
        val tests = params.tests
        return buildList {
            add("-q")
            add(XtcBuildSettings.gradleTask(projects, params.module, if (tests == null) "runXtc" else "testXtc"))
            add("--mode=attached")
            add("--module=${params.module}")
            if (tests == null) {
                params.method?.let { add("--method=$it") }
                params.args.takeIf { it.isNotEmpty() }?.let { add("--args=${it.joinToString(",")}") }
            } else {
                addAll(XtcRunConfiguration.gradleTestOptions(tests))
            }
            add("-PxtcDebug=${params.debug}")
        }
    }
}
