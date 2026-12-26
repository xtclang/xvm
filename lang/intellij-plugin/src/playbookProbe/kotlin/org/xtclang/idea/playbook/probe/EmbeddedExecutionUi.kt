package org.xtclang.idea.playbook.probe

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.build.BuildProgressListener
import com.intellij.build.BuildViewManager
import com.intellij.build.DefaultBuildDescriptor
import com.intellij.build.events.FileMessageEvent
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.OutputBuildEvent
import com.intellij.build.events.StartBuildEvent
import com.intellij.execution.ExecutionListener
import com.intellij.execution.ExecutionManager
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.filters.Filter
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionUtil
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.ui.RunContentManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ex.ConfigurableExtensionPointUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.task.ProjectTaskManager
import com.intellij.util.execution.ParametersListUtil
import com.intellij.xdebugger.XDebuggerManager
import org.jetbrains.concurrency.Promise
import org.xtclang.idea.PluginPaths
import org.xtclang.idea.run.XtcBuildMode
import org.xtclang.idea.run.XtcBuildSettings
import org.xtclang.idea.run.XtcRunConfiguration
import org.xtclang.idea.run.XtcRunConfigurationType
import org.xtclang.idea.run.XtcRunMode
import org.xvm.tool.XtcProjectCreator
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

/**
 * Drives embedded Build and Run through the IDE's own Build Project, run configurations and Run lens,
 * and records what the Build tool window and Run console receive.
 */
object EmbeddedExecutionUi {
    private val runs = ConcurrentHashMap<String, Capture>()
    private val watched = ConcurrentHashMap.newKeySet<Project>()

    /** One run's console text and exit code, captured from the moment its process starts. */
    private class Capture : ProcessListener {
        val text = StringBuffer()

        @Volatile var handler: ProcessHandler? = null

        @Volatile var exitCode: Int? = null

        override fun onTextAvailable(
            event: ProcessEvent,
            outputType: Key<*>,
        ) {
            text.append(event.text)
        }

        override fun processTerminated(event: ProcessEvent) {
            exitCode = event.exitCode
        }
    }

    /**
     * The path of the settings page with the configurable [id] in [project]'s Settings tree, by display names, as
     * `Languages & Frameworks/Ecstasy/Build and Run`; empty when no page has the id.
     */
    @JvmStatic
    fun settingsPath(
        project: Project,
        id: String,
    ): String {
        fun find(
            configurables: Array<out Configurable>,
            path: List<String>,
        ): List<String>? =
            configurables.firstNotNullOfOrNull { configurable ->
                val here = path + configurable.displayName
                if ((configurable as? SearchableConfigurable)?.id == id) {
                    here
                } else {
                    (configurable as? Configurable.Composite)?.let { find(it.configurables, here) }
                }
            }
        return find(ConfigurableExtensionPointUtil.getConfigurableGroup(project, true).configurables, emptyList())
            ?.joinToString("/")
            .orEmpty()
    }

    /** Sets the project's build mode and returns the previous one. */
    @JvmStatic
    fun mode(
        project: Project,
        value: String,
    ): String {
        val settings = XtcBuildSettings.getInstance(project)
        val previous = settings.mode
        settings.mode = XtcBuildMode.valueOf(value)
        return previous.name
    }

    /**
     * Makes an Ecstasy application project [name] in [parent] as the New Project wizard does, with the plugin's own
     * version, and returns the creator's result.
     */
    @JvmStatic
    fun newProject(
        parent: String,
        name: String,
    ): String {
        val version = PluginPaths.selfDescriptor()?.version ?: XtcProjectCreator.DEFAULT_XTC_VERSION
        val result = XtcProjectCreator(Path.of(parent, name), XtcProjectCreator.ProjectType.APPLICATION, false, version, null).create()
        return JsonObject()
            .apply {
                addProperty("success", result.success)
                addProperty("message", result.message)
            }.toString()
    }

    /**
     * Runs Build Project and returns its result, the Build tool window's output and messages, each that goes to a file
     * as the file's name, line and column there, and the output text its console filters link.
     */
    @JvmStatic
    fun build(
        project: Project,
        timeoutSeconds: Int,
    ): String {
        val watch = BuildWatch(project)
        try {
            return watch.state(watch.start().blockingGet(timeoutSeconds, TimeUnit.SECONDS)).toString()
        } finally {
            watch.close()
        }
    }

    /** The Build Project that [startBuild] started, and its answer once it has one. */
    @Volatile
    private var startedBuild: Pair<BuildWatch, Promise<ProjectTaskManager.Result>>? = null

    /** Starts Build Project, whose state [buildState] answers, as a wait that goes on while it runs asks it. */
    @JvmStatic
    fun startBuild(project: Project) {
        startedBuild?.first?.close()
        val watch = BuildWatch(project)
        startedBuild = watch to watch.start()
    }

    /** The name and module of [project]'s selected run configuration, such as the one that New Project makes, as JSON. */
    @JvmStatic
    fun selectedConfiguration(project: Project): String =
        JsonObject()
            .apply {
                val selected = RunManager.getInstance(project).selectedConfiguration
                addProperty("name", selected?.name)
                addProperty("module", (selected?.configuration as? XtcRunConfiguration)?.moduleName)
            }.toString()

    /**
     * The state of the Build Project that [startBuild] started: whether it has ended, and once it has, what [build]
     * answers, with the titles of the builds that the Build tool window started, and how many of its tasks ran.
     */
    @JvmStatic
    fun buildState(): String {
        val (watch, promise) = requireNotNull(startedBuild) { "No Build Project has started" }
        if (promise.state == Promise.State.PENDING) return JsonObject().apply { addProperty("done", false) }.toString()
        val result = runCatching { promise.blockingGet(0) }.getOrNull()
        watch.close()
        return watch.state(result).apply { addProperty("done", true) }.toString()
    }

    /** What the Build tool window shows of the builds that a Build Project of [project] starts, until [close]. */
    private class BuildWatch(
        private val project: Project,
    ) {
        private val text = StringBuffer()
        private val links = ConcurrentLinkedQueue<String>()
        private val filters = ConcurrentLinkedQueue<Filter>()
        private val titles = ConcurrentLinkedQueue<String>()
        private val disposable = Disposer.newDisposable("Ecstasy playbook build")

        init {
            project.getService(BuildViewManager::class.java).addListener(
                BuildProgressListener { _, event ->
                    when (event) {
                        is StartBuildEvent -> {
                            titles += event.buildDescriptor.title
                            (event.buildDescriptor as? DefaultBuildDescriptor)?.executionFilters?.let(filters::addAll)
                        }

                        is FileMessageEvent -> {
                            val position = event.filePosition
                            val name = position.path?.fileName
                            text.append("$name:${position.startLine + 1}:${position.startColumn + 1}: ${kind(event)}: ${event.message}\n")
                        }

                        // the embedded build's diagnostics, each a message that goes to its file's line and column
                        is MessageEvent -> {
                            val target = event.getNavigatable(project) as? OpenFileDescriptor
                            val place = target?.let { "${it.file.name}:${it.line + 1}:${it.column + 1}: " }.orEmpty()
                            text.append("$place${kind(event)}: ${event.message}\n")
                        }

                        is OutputBuildEvent -> {
                            text.append(event.message)
                            event.message.lines().forEach { line ->
                                filters.forEach { filter ->
                                    filter.applyFilter(line, line.length)?.resultItems?.forEach {
                                        links += line.substring(it.highlightStartOffset, it.highlightEndOffset)
                                    }
                                }
                            }
                        }
                    }
                },
                disposable,
            )
        }

        fun start(): Promise<ProjectTaskManager.Result> {
            var promise: Promise<ProjectTaskManager.Result>? = null
            ApplicationManager.getApplication().invokeAndWait { promise = ProjectTaskManager.getInstance(project).buildAllModules() }
            return requireNotNull(promise)
        }

        /** What the build answered as [result], none when it did not answer, and what the Build tool window showed. */
        fun state(result: ProjectTaskManager.Result?): JsonObject {
            var tasks = 0
            var ran = 0
            result?.anyTaskMatches { _, state ->
                tasks++
                if (!state.isSkipped) ran++
                false
            }
            return JsonObject().apply {
                addProperty("aborted", result?.isAborted ?: true)
                addProperty("errors", result?.hasErrors() ?: true)
                addProperty("text", text.toString())
                add("links", JsonArray().apply { links.forEach(::add) })
                add("titles", JsonArray().apply { titles.forEach(::add) })
                addProperty("tasks", tasks)
                addProperty("ran", ran)
            }
        }

        fun close() = Disposer.dispose(disposable)
    }

    /** Runs [module] through an Ecstasy Application configuration that follows the project mode. */
    @JvmStatic
    fun run(
        project: Project,
        module: String,
        uri: String,
        arguments: String,
    ) = runWithInjections(project, module, uri, arguments, "")

    /** [run] with the configuration's Injections field, [injections], as its settings editor shows them. */
    @JvmStatic
    fun runWithInjections(
        project: Project,
        module: String,
        uri: String,
        arguments: String,
        injections: String,
    ) {
        watch(project)
        runs.remove(module)
        ApplicationManager.getApplication().invokeAndWait {
            val runManager = RunManager.getInstance(project)
            val factory = ConfigurationTypeUtil.findConfigurationType(XtcRunConfigurationType::class.java).configurationFactories.first()
            val settings = runManager.createConfiguration("Playbook $module", factory)
            (settings.configuration as XtcRunConfiguration).apply {
                moduleName = module
                moduleUri = uri
                moduleArguments = arguments
                // as the settings editor reads its Injections field
                this.injections = ParametersListUtil.parse(injections)
                runWith = XtcRunMode.PROJECT
            }
            runManager.setTemporaryConfiguration(settings)
            ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
        }
    }

    /** Whether the Run and Debug executors have a runner for the module's Ecstasy Application configuration. */
    @JvmStatic
    fun runners(
        project: Project,
        module: String,
    ): String {
        val factory = ConfigurationTypeUtil.findConfigurationType(XtcRunConfigurationType::class.java).configurationFactories.first()
        val configuration =
            (factory.createTemplateConfiguration(project) as XtcRunConfiguration).apply {
                moduleName = module
                runWith = XtcRunMode.PROJECT
            }
        return JsonObject()
            .apply {
                addProperty("run", ProgramRunner.getRunner(DefaultRunExecutor.EXECUTOR_ID, configuration) != null)
                addProperty("debug", ProgramRunner.getRunner(DefaultDebugExecutor.EXECUTOR_ID, configuration) != null)
            }.toString()
    }

    /** Starts capturing runs for a module whose Run lens the driver is about to click. */
    @JvmStatic
    fun expect(
        project: Project,
        module: String,
    ) {
        watch(project)
        runs.remove(module)
    }

    @JvmStatic
    fun output(module: String): String = runs[module]?.text?.toString().orEmpty()

    /** The run's exit code, or `Int.MIN_VALUE` while it is unknown or still running. */
    @JvmStatic
    fun exitCode(module: String): Int = runs[module]?.exitCode ?: Int.MIN_VALUE

    /** Presses Rerun for the module's run, as the Run tool window does; the new run replaces its capture. */
    @JvmStatic
    fun rerun(
        project: Project,
        module: String,
    ) {
        val handler = requireNotNull(runs[module]?.handler) { "No run of $module has started" }
        ApplicationManager.getApplication().invokeAndWait {
            val descriptor = RunContentManager.getInstance(project).allDescriptors.single { it.processHandler === handler }
            runs.remove(module)
            ExecutionUtil.restart(descriptor)
        }
    }

    /**
     * Shows the module's run in the Run tool window, as a click on its tab does, so that what works on the selected
     * run, such as typing in the Run console and its Send EOF, reaches this run and not an earlier case's run or debug
     * session; answers whether it is the selected run, which it is once the window is active.
     */
    @JvmStatic
    fun show(
        project: Project,
        module: String,
    ): Boolean {
        val handler = requireNotNull(runs[module]?.handler) { "No run of $module has started" }
        var shown = false
        ApplicationManager.getApplication().invokeAndWait {
            val manager = RunContentManager.getInstance(project)
            val descriptor = manager.allDescriptors.single { it.processHandler === handler }
            manager.selectRunContent(descriptor)
            manager.getToolWindowByDescriptor(descriptor)?.activate(null)
            shown = manager.selectedContent === descriptor
        }
        return shown
    }

    /** Presses Stop for the module's run. */
    @JvmStatic
    fun stop(module: String) {
        val handler = requireNotNull(runs[module]?.handler) { "No run of $module has started" }
        ApplicationManager.getApplication().invokeAndWait { handler.destroyProcess() }
    }

    /** How many of the project's runs have not ended, and how many debug sessions are open. */
    @JvmStatic
    fun active(project: Project): String =
        JsonObject()
            .apply {
                addProperty("runs", ExecutionManager.getInstance(project).getRunningProcesses().count { !it.isProcessTerminated })
                addProperty("debugSessions", XDebuggerManager.getInstance(project).debugSessions.size)
            }.toString()

    /** A Build window message's kind as the probe's text names it: error, warning, info or statistics. */
    private fun kind(event: MessageEvent): String = if (event.kind == MessageEvent.Kind.ERROR) "error" else event.kind.name.lowercase()

    private fun watch(project: Project) {
        if (!watched.add(project)) return
        project.messageBus.connect().subscribe(
            ExecutionManager.EXECUTION_TOPIC,
            object : ExecutionListener {
                override fun processStarting(
                    executorId: String,
                    env: ExecutionEnvironment,
                    handler: ProcessHandler,
                ) {
                    val configuration = env.runProfile as? XtcRunConfiguration ?: return
                    val capture = Capture().also { it.handler = handler }
                    handler.addProcessListener(capture)
                    runs[configuration.moduleName] = capture
                }
            },
        )
    }
}
