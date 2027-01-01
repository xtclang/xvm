package org.xtclang.idea.run

import com.intellij.build.BuildProgressListener
import com.intellij.build.BuildViewManager
import com.intellij.build.DefaultBuildDescriptor
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputType
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import org.xvm.lsp.protocol.MakeInputsParams
import org.xvm.lsp.protocol.MakeInputsResult
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/**
 * Runs the Gradle tasks that make what an embedded build is about to compile and no one edits, such as a bundled web
 * interface (`xtc/makeInputs`), as a build of its own in the Build tool window. The language server asks for them only
 * for modules that have such inputs, and compiles once they have ended; the answer has the end of what Gradle printed
 * when it failed, which the build's own failure then says.
 */
internal class GradleInputs(
    private val project: Project,
    private val buildView: BuildProgressListener = project.getService(BuildViewManager::class.java),
) {
    fun make(params: MakeInputsParams): CompletableFuture<MakeInputsResult> {
        if (!TrustedProjects.isProjectTrusted(project)) {
            return CompletableFuture.failedFuture(ExecutionException("Trust this project to run its Gradle build"))
        }
        val root = Path.of(URI(params.root))
        val command =
            GeneralCommandLine(root.resolve(XtcRunConfiguration.gradleWrapper()).normalize().toString())
                .withParameters(params.tasks + "--console=plain")
                .withWorkDirectory(root.toFile())
        logger.info("Making inputs: ${command.commandLineString}")
        val descriptor =
            DefaultBuildDescriptor(
                Any(),
                "Make Inputs of ${params.modules.joinToString(", ")}",
                root.toString(),
                System.currentTimeMillis(),
            )
        val window = BuildWindow(buildView, descriptor).apply { start() }
        val handler =
            try {
                OSProcessHandler(command)
            } catch (e: ExecutionException) {
                window.output("${e.message}\n", ProcessOutputType.STDERR)
                window.finish(EmbeddedBuildResult.FAILURE)
                return CompletableFuture.failedFuture(e)
            }
        val result = CompletableFuture<MakeInputsResult>()
        val printed = StringBuffer()
        handler.addProcessListener(
            object : ProcessListener {
                override fun onTextAvailable(
                    event: ProcessEvent,
                    outputType: Key<*>,
                ) {
                    val error = outputType == ProcessOutputTypes.STDERR
                    window.output(event.text, if (error) ProcessOutputType.STDERR else ProcessOutputType.STDOUT)
                    if (outputType != ProcessOutputTypes.SYSTEM) printed.append(event.text)
                }

                override fun processTerminated(event: ProcessEvent) {
                    window.finish(
                        when {
                            result.isCancelled -> EmbeddedBuildResult.ABORTED
                            event.exitCode == 0 -> EmbeddedBuildResult.SUCCESS
                            else -> EmbeddedBuildResult.FAILURE
                        },
                    )
                    val end =
                        printed
                            .takeIf { event.exitCode != 0 }
                            ?.lines()
                            ?.takeLast(SHOWN_LINES)
                            ?.joinToString("\n")
                    result.complete(MakeInputsResult(event.exitCode, end?.trim()))
                }
            },
        )
        result.whenComplete { _, _ -> if (result.isCancelled) handler.destroyProcess() }
        handler.startNotify()
        return result
    }

    private companion object {
        val logger = logger<GradleInputs>()

        /** How much of a failed Gradle's output the answer has, which ends with what went wrong. */
        const val SHOWN_LINES = 40
    }
}
