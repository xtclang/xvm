package org.xtclang.idea.dap

import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.redhat.devtools.lsp4ij.dap.DAPDebugProcess
import com.redhat.devtools.lsp4ij.dap.DebugMode
import com.redhat.devtools.lsp4ij.dap.client.DAPClient
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptor
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptorFactory
import com.redhat.devtools.lsp4ij.dap.descriptors.ServerReadyConfig
import com.redhat.devtools.lsp4ij.settings.ServerTrace
import org.eclipse.lsp4j.debug.EvaluateResponse
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xtclang.idea.run.DebugTestsTab
import org.xtclang.idea.run.EmbeddedExecution
import org.xtclang.idea.run.EvaluationLimits
import org.xtclang.idea.run.TestEventsProcessHandler
import org.xtclang.idea.run.XtcAttachConfiguration
import org.xtclang.idea.run.XtcRunConfiguration
import org.xtclang.idea.run.XtcRunMode
import java.util.concurrent.CompletableFuture

/**
 * The Ecstasy debug adapter for LSP4IJ's DAP client, registered with the `com.redhat.devtools.lsp4ij.debugAdapterServer`
 * extension point. The adapter is a debug session in the Ecstasy language server, which builds and runs the module
 * with its embedded compiler and execution worker, as Run does, or in Gradle and command-line mode has the module's
 * Gradle task or `xtc run` run it ([DebugTasks]); see [LanguageServerDebugProcessHandler].
 *
 * Debugging goes through the Ecstasy Application run configuration ([XtcRunConfiguration]), whose Debug this adapter
 * serves; its Run stays with the configuration's own embedded, Gradle or command-line run. The Ecstasy Attach
 * configuration ([XtcAttachConfiguration]) attaches instead, to a program run with the launcher's `--debug`. `.x` files are debuggable,
 * which lets line breakpoints be set in them, but LSP4IJ's own DAP run configuration is not created for them.
 */
class XtcDebugAdapterFactory : DebugAdapterDescriptorFactory() {
    override fun createDebugAdapterDescriptor(
        options: RunConfigurationOptions,
        environment: ExecutionEnvironment,
    ): DebugAdapterDescriptor = XtcDebugAdapterDescriptor(options, environment, serverDefinition)

    override fun isDebuggableFile(
        file: VirtualFile,
        project: Project,
    ): Boolean = file.extension == "x"

    override fun canRun(executorId: String): Boolean = executorId == DefaultDebugExecutor.EXECUTOR_ID

    override fun prepareConfiguration(
        configuration: RunConfiguration,
        file: VirtualFile,
        project: Project,
    ): Boolean = false

    companion object {
        /** The adapter's ID in `plugin.xml`. */
        const val SERVER_ID: String = "xtcDebugAdapter"
    }
}

/**
 * One debug launch of an Ecstasy Application configuration: its "server" is a process that carries the session over
 * the language server's connection, ready at once, and its launch arguments are the configuration's module, method
 * and arguments, whether it stops at its first line, whether evaluations run the whole program, and the time limits
 * of evaluations and lazy values, in the form the language server's `launch` takes them.
 */
class XtcDebugAdapterDescriptor(
    options: RunConfigurationOptions,
    environment: ExecutionEnvironment,
    serverDefinition: DebugAdapterServerDefinition?,
) : DebugAdapterDescriptor(options, environment, serverDefinition) {
    private val project = environment.project

    override fun startServer(): ProcessHandler {
        // a test run's tests, as its xtcTest events report them, go to a Tests tab of the session, IntelliJ's test console
        val configuration = (environment.runProfile as? XtcRunConfiguration)?.takeIf { it.tests != null }
        val events = configuration?.let { TestEventsProcessHandler() }
        val handler =
            LanguageServerDebugProcessHandler(
                DebugSessions.getInstance(project),
                output = { text -> events?.output(text) },
                tested = { event -> events?.tested(event) },
            ) {
                // the session builds the text the server holds, so the editor's edits must have reached it
                EmbeddedExecution.server(project).thenCombine(EmbeddedExecution.editsSent(project)) { server, _ -> server }
            }
        if (configuration != null && events != null) {
            handler.addProcessListener(
                object : ProcessListener {
                    override fun processTerminated(event: ProcessEvent) = events.ended(event.exitCode)
                },
            )
            DebugTestsTab.attach(project, handler, events, configuration, environment.executor)
        }
        return handler
    }

    override fun getDapParameters(): Map<String, Any> {
        (environment.runProfile as? XtcAttachConfiguration)?.let { return it.dapParameters() }
        val parameters = mutableMapOf<String, Any>("type" to "xtc", "request" to "launch")
        (environment.runProfile as? XtcRunConfiguration)?.let { configuration ->
            configuration.moduleName.takeIf { it.isNotBlank() }?.let { parameters["module"] = it }
            configuration.moduleUri.takeIf { it.isNotBlank() }?.let { parameters["moduleUri"] = it }
            configuration.methodName.takeIf { it.isNotBlank() }?.let { parameters["method"] = it }
            parameters["args"] = configuration.embeddedRequest().args.orEmpty()
            if (configuration.stopOnEntry) parameters["stopOnEntry"] = true
            if (configuration.evaluationRunsProgram) parameters["evaluationRunsProgram"] = true
            parameters.putAll(EvaluationLimits.parameters(configuration.evaluationTimeLimit, configuration.lazyValueTimeLimit))
            configuration.tests?.let { tests -> parameters["tests"] = tests.map { mapOf("selector" to it.selector, "kind" to it.kind) } }
            // the module's Gradle task or xtc run runs the program, under the session's debugger
            when (configuration.effectiveRunMode()) {
                XtcRunMode.GRADLE -> parameters["buildMode"] = "gradle"
                XtcRunMode.COMMAND_LINE -> parameters["buildMode"] = DebugTasks.COMMAND_LINE
                else -> {}
            }
        }
        return parameters
    }

    /**
     * An Ecstasy Attach configuration ([XtcAttachConfiguration]) attaches: its client sends `attach`, and on stop
     * `disconnect`, which detaches.
     */
    override fun getDebugMode(): DebugMode = if (environment.runProfile is XtcAttachConfiguration) DebugMode.ATTACH else DebugMode.LAUNCH

    /** The session's process carries it over the language server's connection, for an attach as for a launch. */
    override fun startServer(debugMode: DebugMode): ProcessHandler = startServer()

    override fun getServerReadyConfig(debugMode: DebugMode): ServerReadyConfig = ServerReadyConfig(0)

    // TODO LSP4IJ: UP106 — since 0.31.0 Evaluate Expression evaluates while the program runs (DAPGlobalEvaluator), with
    // an `evaluate` in the repl context without a frame: the request that a line typed in the Debug console sends then,
    // which the language server takes as the program's input, so the dialog's expression would reach the program as a
    // typed line. evaluateInLiveSession sends only that evaluation: it is refused, as a debug adapter that cannot
    // evaluate while the program runs refuses it (notStopped). redhat-developer/lsp4ij#2719 asked LSP4IJ to let a debug
    // adapter turn it off; redhat-developer/lsp4ij#2720 does, merged for 0.31.1, which is not released yet. Drop this
    // override once the plugin takes a release with it.
    override fun createClient(
        debugProcess: DAPDebugProcess,
        dapParameters: Map<String, Any>,
        isDebug: Boolean,
        debugMode: DebugMode,
        serverTrace: ServerTrace,
        parentClient: DAPClient?,
    ): DAPClient =
        object : DAPClient(debugProcess, dapParameters, isDebug, debugMode, serverTrace, parentClient) {
            override fun evaluateInLiveSession(
                expression: String,
                context: String,
            ): CompletableFuture<EvaluateResponse> =
                CompletableFuture.failedFuture(
                    ResponseErrorException(ResponseError(ResponseErrorCode.RequestFailed, "notStopped", null)),
                )
        }

    override fun getFileType(): FileType = FileTypeManager.getInstance().getFileTypeByExtension("x")

    override fun isDebuggableFile(
        file: VirtualFile,
        project: Project,
    ): Boolean = file.extension == "x"
}
