package org.xtclang.idea.run

import com.intellij.build.BuildDescriptor
import com.intellij.build.BuildProgressListener
import com.intellij.build.BuildViewManager
import com.intellij.build.DefaultBuildDescriptor
import com.intellij.build.events.BuildEvent
import com.intellij.build.events.FinishBuildEvent
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.OutputBuildEvent
import com.intellij.build.events.StartBuildEvent
import com.intellij.build.events.impl.FailureResultImpl
import com.intellij.build.events.impl.SkippedResultImpl
import com.intellij.build.events.impl.SuccessResultImpl
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.pom.Navigatable
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScopesCore
import com.intellij.task.ModuleBuildTask
import com.intellij.task.ProjectTask
import com.intellij.task.ProjectTaskContext
import com.intellij.task.ProjectTaskRunner
import org.jetbrains.concurrency.AsyncPromise
import org.jetbrains.concurrency.Promise
import org.jetbrains.jps.model.java.JavaModuleSourceRootTypes
import org.xtclang.idea.XtcFileType
import org.xtclang.idea.lsp.ProjectErrors
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

/**
 * Build and Rebuild Project in embedded mode: the language server's compiler builds every source module
 * through its compile queue, and the Build tool window shows the outcome with each diagnostic linked to its
 * source. In Gradle mode these tasks stay with Gradle or the IDE's own builder. The plugin registers it before
 * Gradle's runner, which takes every module of a Gradle project that IntelliJ imported: after it, no module of
 * such a project would come here, and Build Project would run Gradle's `classes` and `testClasses`. A module
 * with Java sources stays with the runner after it, which compiles them; the embedded build compiles no Java.
 */
class XtcProjectTaskRunner : ProjectTaskRunner() {
    override fun canRun(
        project: Project,
        task: ProjectTask,
        context: ProjectTaskContext?,
    ): Boolean =
        task is ModuleBuildTask &&
            XtcBuildSettings.effective(project) == XtcBuildMode.EMBEDDED &&
            ReadAction.computeBlocking<Boolean, RuntimeException> { builds(task.module) }

    override fun run(
        project: Project,
        context: ProjectTaskContext,
        vararg tasks: ProjectTask,
    ): Promise<Result> {
        val promise = AsyncPromise<Result>()
        // the compiler builds all source modules in dependency order, so one build covers every task
        EmbeddedBuild(project, tasks.any { it is ModuleBuildTask && !it.isIncrementalBuild })
            .start()
            .whenComplete { result, _ -> promise.setResult(result ?: EmbeddedBuildResult.FAILURE) }
        return promise
    }

    /**
     * Whether the embedded build is the [module]'s builder: when it has Ecstasy sources and no Java ones, or no
     * source roots at all. A module with no source roots of its own, such as the root module of a Gradle build that
     * IntelliJ imported, holds nothing that another builder would build: left to Gradle's runner, building it runs
     * the Gradle build, which embedded mode is not to do, and the embedded build covers every source module. A
     * module with Java files, or with a Java source root that has no Ecstasy files, such as Gradle's `src/main/java`,
     * is for Gradle's runner, or the IDE's builder, to build: with the Ecstasy Gradle plugin, Gradle compiles its
     * Ecstasy sources too. A Java source root that has Ecstasy files is where they are, as a Sources Root marked on
     * `src/main/x`. While indexing, any module without a Java source root may hold Ecstasy sources; claiming it then
     * keeps Build from doing nothing.
     */
    private fun builds(module: Module): Boolean {
        val roots = ModuleRootManager.getInstance(module)
        val javaRoots = roots.getSourceRoots(JavaModuleSourceRootTypes.SOURCES)
        if (DumbService.isDumb(module.project)) return javaRoots.isEmpty()
        val content = module.moduleContentScope
        // Java's file type, which only an IDE with the Java plugin has: without it, as in PyCharm, no file is Java
        val java = FileTypeManager.getInstance().findFileTypeByName("JAVA")
        return (java == null || !FileTypeIndex.containsFileOfType(java, content)) &&
            javaRoots.all { root ->
                FileTypeIndex.containsFileOfType(XtcFileType, GlobalSearchScopesCore.directoryScope(module.project, root, true))
            } &&
            (roots.sourceRoots.isEmpty() || FileTypeIndex.containsFileOfType(XtcFileType, content))
    }
}

/**
 * How an embedded build ended, as the stable [ProjectTaskRunner.Result]: the platform's own values of it,
 * TaskRunnerResults, are experimental API (#1083). Each sets the same flags as the platform's value of its name.
 */
internal enum class EmbeddedBuildResult(
    private val aborted: Boolean,
    private val errors: Boolean,
) : ProjectTaskRunner.Result {
    SUCCESS(aborted = false, errors = false),
    FAILURE(aborted = false, errors = true),
    ABORTED(aborted = true, errors = false),
    ;

    override fun isAborted() = aborted

    override fun hasErrors() = errors
}

/** One embedded build of every source module, reported in the Build tool window, which [buildView] is unless a test's. */
internal class EmbeddedBuild(
    private val project: Project,
    private val rebuild: Boolean,
    private val buildView: BuildProgressListener = project.getService(BuildViewManager::class.java),
) {
    fun start(): CompletableFuture<EmbeddedBuildResult> {
        val editsSent = EmbeddedExecution.editsSent(project)
        return start {
            EmbeddedExecution
                .server(project)
                .thenCombine(editsSent) { server, _ -> server }
                .thenCompose { it.build(BuildParams(rebuild = rebuild, write = true)) }
        }
    }

    /** Starts the build in the Build window, runs it with [build], and reports how it ended there. */
    internal fun start(build: () -> CompletableFuture<BuildResponse>): CompletableFuture<EmbeddedBuildResult> {
        val title = if (rebuild) "Rebuild Ecstasy Modules" else "Build Ecstasy Modules"
        val descriptor =
            DefaultBuildDescriptor(Any(), title, project.basePath.orEmpty(), System.currentTimeMillis())
                .withExecutionFilter(BuildSettingsLink)
        val window = BuildWindow(buildView, descriptor).apply { start() }
        // the previous build's errors leave Project Errors as this one starts, as a build view's leave the Build window
        ProjectErrors.getInstance(project).buildStarted()
        window.output("${if (rebuild) "Rebuilding" else "Building"} with the embedded compiler...\n", ProcessOutputType.STDOUT)
        XtcBuildSettings.gradleNotUsed(project.basePath?.let(Path::of))?.let { window.output("$it\n", ProcessOutputType.STDOUT) }
        return build()
            .handle { response, failure ->
                val result =
                    if (failure != null) {
                        val cause = if (failure is CompletionException) failure.cause else failure
                        window.output("Build failed: ${cause?.message}\n", ProcessOutputType.STDERR)
                        EmbeddedBuildResult.FAILURE
                    } else {
                        report(window, response)
                        when {
                            response.cancelled -> EmbeddedBuildResult.ABORTED
                            response.succeeded -> EmbeddedBuildResult.SUCCESS
                            else -> EmbeddedBuildResult.FAILURE
                        }
                    }
                result.also(window::finish)
            }
    }

    /**
     * Reports [build]'s diagnostics to the Build window, each a message that goes to its file's line and column, and its
     * errors to Project Errors through [ProjectErrors] alone. A file message would group them by file in the Build
     * window, but IntelliJ 2026.3 copies a build view's file messages into Project Errors (BuildViewProblemsService),
     * where they would show beside the provider's and stay after a fix until the next Build; so each message names its
     * file and line in its title instead.
     */
    internal fun report(
        window: BuildWindow,
        build: BuildResponse,
    ) {
        build.copy(diagnostics = emptyList()).summary().forEach { window.output("$it\n", ProcessOutputType.STDOUT) }
        ProjectErrors.getInstance(project).built(build)
        build.diagnostics.forEach { document ->
            val file = EmbeddedExecution.file(document.uri)
            val source = file?.let(LocalFileSystem.getInstance()::findFileByNioFile)
            document.diagnostics.forEach { diagnostic ->
                val message = diagnostic.message + diagnostic.code?.let { " [$it]" }.orEmpty()
                val kind = kind(diagnostic.severity)
                if (file == null) {
                    // nothing to navigate to, so the diagnostic stays in the build output
                    window.output("${document.uri}: $message\n", ProcessOutputType.STDERR)
                } else {
                    val start = diagnostic.range.start
                    val place = "${file.fileName}:${start.line + 1}:${start.character + 1}"
                    val title = "$place: ${diagnostic.message.lineSequence().first()}"
                    val navigatable = source?.let { OpenFileDescriptor(project, it, start.line, start.character) }
                    window.message(title, "$file:${start.line + 1}:${start.character + 1}\n$message", kind, navigatable)
                }
            }
        }
    }

    /** LSP severities: 1 error, 2 warning, 3 information, 4 hint. */
    private fun kind(severity: Int?): MessageEvent.Kind =
        when (severity) {
            2 -> MessageEvent.Kind.WARNING
            3, 4 -> MessageEvent.Kind.INFO
            else -> MessageEvent.Kind.ERROR
        }
}

/**
 * One build in the Build tool window, which its [view] shows from the build's events: its start, its output and messages,
 * and its finish with the build's result. They are the events that the platform's BuildProgress sends to the view, in its
 * order, made by the events' own builders: BuildProgress and BuildViewManager.createBuildProgress are experimental API,
 * and the events' classes are internal (#1083).
 */
internal class BuildWindow(
    private val view: BuildProgressListener,
    private val descriptor: BuildDescriptor,
) {
    fun start() = send(StartBuildEvent.builder(RUNNING, descriptor).build())

    fun output(
        text: String,
        type: ProcessOutputType,
    ) = send(
        OutputBuildEvent
            .builder(text)
            .withParentId(descriptor.id)
            .withOutputType(type)
            .build(),
    )

    /** A message titled [title], which goes to [navigatable] when it has one. */
    fun message(
        title: String,
        detail: String,
        kind: MessageEvent.Kind,
        navigatable: Navigatable?,
    ) = send(
        MessageEvent
            .builder(title, kind)
            .withParentId(descriptor.id)
            .withDescription(detail)
            .withNavigatable(navigatable)
            .build(),
    )

    /** Ends the build as BuildProgress's finish, fail and cancel do: successful, failed or cancelled. */
    fun finish(outcome: EmbeddedBuildResult) {
        val (status, result) =
            when (outcome) {
                EmbeddedBuildResult.SUCCESS -> FINISHED to SuccessResultImpl(false)
                EmbeddedBuildResult.FAILURE -> FAILED to FailureResultImpl()
                EmbeddedBuildResult.ABORTED -> CANCELLED to SkippedResultImpl()
            }
        send(FinishBuildEvent.builder(descriptor.id, status, result).withTime(System.currentTimeMillis()).build())
    }

    private fun send(event: BuildEvent) = view.onEvent(descriptor.id, event)

    private companion object {
        // the statuses that BuildProgress gives its start and finish, from the platform's bundle, which is internal API
        const val RUNNING = "running\u2026"
        const val FINISHED = "finished"
        const val FAILED = "failed"
        const val CANCELLED = "cancelled"
    }
}
