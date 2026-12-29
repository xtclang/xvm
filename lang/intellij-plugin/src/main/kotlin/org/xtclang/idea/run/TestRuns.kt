package org.xtclang.idea.run

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.Location
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.PsiLocation
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.TestConsoleProperties
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.SMCustomMessagesParsing
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.SMTestLocator
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.execution.ui.ConsoleView
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComponentContainer
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerManagerListener
import com.redhat.devtools.lsp4ij.LSPIJUtils
import org.xtclang.idea.lsp.XtcConnections
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.ServerTest
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestLocation
import org.xvm.lsp.protocol.TestSelector
import org.xvm.lsp.protocol.XtcServerProtocol
import java.io.OutputStream
import java.util.concurrent.CompletableFuture

/** The test framework's name, which IntelliJ's test console shows and keys its settings by. */
internal const val TEST_FRAMEWORK = "Ecstasy"

/**
 * Runs the tests of [configuration]'s module that its [XtcRunConfiguration.tests] select with xunit, embedded, in
 * IntelliJ's test console, which shows the test events the server sends with the run's output.
 */
internal class EmbeddedTestState(
    private val configuration: XtcRunConfiguration,
    private val environment: ExecutionEnvironment,
    private val request: RunParams,
    private val label: String,
) : RunProfileState {
    override fun execute(
        executor: Executor,
        runner: ProgramRunner<*>,
    ): ExecutionResult {
        val handler = EmbeddedExecution.runHandler(environment.project, request, label)
        ProcessTerminatedListener.attach(handler)
        return testResult(handler, XtcTestConsoleProperties(configuration, executor))
    }
}

/**
 * Runs the tests of [configuration]'s module with [command], Gradle's `testXtc` or `xtc test`, with xunit's `json`
 * report, in IntelliJ's test console, which reads the events from the command's output.
 */
internal class TestCommandLineState(
    private val configuration: XtcRunConfiguration,
    environment: ExecutionEnvironment,
    private val command: GeneralCommandLine,
) : CommandLineState(environment) {
    override fun startProcess(): ProcessHandler =
        OSProcessHandler(command).also(ProcessTerminatedListener::attach).also { missingTask(it, environment.project) }

    override fun execute(
        executor: Executor,
        runner: ProgramRunner<*>,
    ): ExecutionResult {
        val handler = startProcess()
        return testResult(handler, XtcTestConsoleProperties(configuration, executor))
    }
}

/**
 * A test run's result: the test console, attached to [handler], and its Rerun Failed Tests, which the run's toolbar
 * shows beside Rerun only as a restart action that the result gives it, reading the failed tests from the console's
 * tree; none under Debug, nor for Gradle's run of every test module without an imported model
 * ([XtcTestConsoleProperties.createRerunFailedTestsAction]).
 */
internal fun testResult(
    handler: ProcessHandler,
    properties: XtcTestConsoleProperties,
): ExecutionResult {
    val console = SMTestRunnerConnectionUtil.createAndAttachConsole(TEST_FRAMEWORK, handler, properties)
    return DefaultExecutionResult(console, handler).apply {
        properties.createRerunFailedTestsAction(console)?.let { rerun ->
            (console as? SMTRunnerConsoleView)?.let { view -> rerun.setModelProvider { view.resultsViewer } }
            setRestartActions(rerun)
        }
    }
}

/**
 * The test console's properties: it reads xunit's events from the output ([XtcTestEventsConverter]), builds its tree
 * from their IDs, and finds a test's `xunit://` location, its declaration in the module that the location names. A
 * failed test goes to the line of its failure ([getErrorNavigatable]).
 */
internal class XtcTestConsoleProperties(
    configuration: XtcRunConfiguration,
    executor: Executor,
) : SMTRunnerConsoleProperties(configuration, TEST_FRAMEWORK, executor),
    SMCustomMessagesParsing {
    init {
        isIdBasedTestTree = true
    }

    override fun getTestLocator(): SMTestLocator = XtcTestLocator

    /**
     * Where Jump to Source, or a double click, goes for a failed test at [location]: the line of the test's own file
     * that the failure's [stacktrace] names first, as VS Code's Test Explorer shows a failure there. A frame names its
     * source file without its folder, as `(Tested.x:10)`. Without such a frame, the console goes to the test's
     * declaration.
     */
    override fun getErrorNavigatable(
        location: Location<*>,
        stacktrace: String,
    ): Navigatable? {
        val file = location.virtualFile
        val frame = FRAME.findAll(stacktrace).firstOrNull { it.groupValues[1] == file?.name }
        return if (file != null && frame != null) {
            OpenFileDescriptor(location.project, file, frame.groupValues[2].toInt() - 1, 0)
        } else {
            super.getErrorNavigatable(location, stacktrace)
        }
    }

    override fun createTestEventsConverter(
        testFrameworkName: String,
        consoleProperties: TestConsoleProperties,
    ): OutputToGeneralTestEventsConverter = XtcTestEventsConverter(testFrameworkName, consoleProperties)

    // under Debug, the rerun would be LSP4IJ's DAP launch, which takes the configuration itself and no rerun's profile;
    // in Gradle mode, a rerun of every test module's failed tests runs each in its module's project, which only an
    // imported model names
    override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction? {
        val all = (configuration as? XtcRunConfiguration)?.takeIf { it.allTestModules }
        val unplaced =
            all?.effectiveRunMode() == XtcRunMode.GRADLE && XtcBuildSettings.getInstance(all.project).gradleProjects.isEmpty()
        return if (executor.id == DefaultDebugExecutor.EXECUTOR_ID || unplaced) {
            null
        } else {
            XtcRerunFailedTestsAction(consoleView).also { it.init(this) }
        }
    }

    private companion object {
        /** A stack frame's source file and line, as `(Tested.x:10)`. */
        val FRAME = Regex("""\(([^()\s:]+\.x):(\d+)\)""")
    }
}

/**
 * The test console's Rerun Failed Tests: runs its configuration again, as it ran, with only the tests that failed,
 * each by the module and selector that its `xunit://` location names. After Run 'All Ecstasy Tests' it runs each module
 * that has failed tests with only those ([XtcRunConfiguration.rerun]): in Gradle mode in one build, each in its module's
 * project, and else each module in turn.
 */
internal class XtcRerunFailedTestsAction(
    console: ComponentContainer,
) : AbstractRerunFailedTestsAction(console) {
    /**
     * The failed tests of the console's run, by their modules. The containers of a failed test have failed with it, and
     * would run all of their tests; one that was stopped with none of its tests failed or stopped, as after its last one,
     * runs again itself.
     */
    internal fun failed(project: Project): Map<String, List<TestSelector>> {
        val failed = getFailedTests(project).toSet()
        val lowest = failed.filter { test -> test.children.none(failed::contains) }
        return failedTests(lowest.map { it.locationUrl }) { at ->
            XtcTestCatalog.test(project, at)?.kind
                ?: ServerTest.TEST.also { logger<XtcRerunFailedTestsAction>().warn("${at.url} is not listed, and runs again as a test") }
        }
    }

    override fun getRunProfile(environment: ExecutionEnvironment): MyRunProfile? {
        val configuration = myConsoleProperties.configuration as? XtcRunConfiguration ?: return null
        val failed = failed(configuration.project).ifEmpty { return null }
        if (configuration.allTestModules) {
            val rerun =
                configuration.rerun(failed) ?: run {
                    logger<XtcRerunFailedTestsAction>().warn(
                        "No Gradle project is known for the failed tests of ${failed.keys}, so none runs again",
                    )
                    return null
                }
            return object : MyRunProfile(configuration) {
                override fun getState(
                    executor: Executor,
                    environment: ExecutionEnvironment,
                ): RunProfileState = rerun(environment)
            }
        }
        val own = failed.values.flatten()
        return object : MyRunProfile(configuration) {
            override fun getState(
                executor: Executor,
                environment: ExecutionEnvironment,
            ): RunProfileState? = (configuration.clone() as XtcRunConfiguration).apply { tests = own }.getState(executor, environment)
        }
    }
}

/**
 * The tests that the failed tests' [locations] name, each once, as test selectors by the module that the location
 * names; none for another protocol's. A container that failed itself, as in what runs before its tests, is of the
 * [kind] that its location's is, or its module, and runs all of its tests, so none of those is named beside it.
 */
internal fun failedTests(
    locations: List<String?>,
    kind: (XtcTestLocation) -> String = { ServerTest.TEST },
): Map<String, List<TestSelector>> =
    locations
        .mapNotNull(XtcTestLocation::parse)
        .map { it.copy(run = "") }
        .distinct()
        .groupBy(XtcTestLocation::module) { TestSelector(it.selector, if (it.selector.isEmpty()) ServerTest.MODULE else kind(it)) }
        .mapValues { (_, tests) -> tests.filterNot { test -> tests.any { it holds test } } }

/** Whether this is a container that has [test] under it. */
private infix fun TestSelector.holds(test: TestSelector): Boolean =
    test.selector != selector && (selector.isEmpty() || test.selector.startsWith("$selector."))

/**
 * A test's location in the test console, by which IntelliJ also keeps the test's latest result ([XtcTestResults]): the
 * [module] whose test it is and its xunit [selector], a module's own being empty. Its [url] is
 * `xunit://<module>/<selector>`; neither a module's name nor a selector holds a `/` or a `#`. One [run] of a repeated
 * or parameterized test, by its ID, is `xunit://<module>/<selector>#<run>`, as it has a result of its own.
 */
internal data class XtcTestLocation(
    val module: String,
    val selector: String,
    val run: String = "",
) {
    /** The location as the test console keeps it, a test's location hint. */
    val url: String get() = "$PREFIX$module/$selector" + if (run.isEmpty()) "" else "#$run"

    companion object {
        private const val PREFIX = "${XtcTestLocator.PROTOCOL}://"

        /** The location whose URL's path, what follows `xunit://`, is [path]. */
        fun of(path: String): XtcTestLocation {
            val test = path.substringAfter('/')
            return XtcTestLocation(path.substringBefore('/', ""), test.substringBefore('#'), test.substringAfter('#', ""))
        }

        /** The location at [url], or null for another protocol's, or none. */
        fun parse(url: String?): XtcTestLocation? = url?.takeIf { it.startsWith(PREFIX) }?.let { of(it.removePrefix(PREFIX)) }
    }
}

/**
 * Finds a test by the module and selector that its `xunit://` location names ([XtcTestLocation]), among the tests the
 * server last listed.
 */
internal object XtcTestLocator : SMTestLocator {
    override fun getLocation(
        protocol: String,
        path: String,
        project: Project,
        scope: GlobalSearchScope,
    ): List<Location<*>> {
        if (protocol != PROTOCOL) return emptyList()
        val at = XtcTestCatalog.test(project, XtcTestLocation.of(path))?.location ?: return emptyList()
        val file = LSPIJUtils.findResourceFor(at.uri) ?: return emptyList()
        val psi = PsiManager.getInstance(project).findFile(file) ?: return emptyList()
        val offset =
            PsiDocumentManager
                .getInstance(project)
                .getDocument(psi)
                ?.takeIf { at.startLine < it.lineCount }
                ?.let { (it.getLineStartOffset(at.startLine) + at.startColumn).coerceAtMost(it.textLength) }
                ?: 0
        // an Ecstasy file's PSI is not fine-grained, so the location goes to the declaration's line and column itself
        return listOf(
            object : PsiLocation<PsiElement>(project, psi.findElementAt(offset) ?: psi) {
                override fun getOpenFileDescriptor() = OpenFileDescriptor(project, file, at.startLine, at.startColumn)
            },
        )
    }

    /** The protocol of xunit's location hints, `xunit://<module>/<selector>`. */
    const val PROTOCOL = "xunit"
}

/** The tests of the project's source modules, as the language server last listed them (`xtc/tests`). */
internal object XtcTestCatalog {
    private val latest = Key.create<List<ModuleTests>>("xtc.tests")

    /**
     * Asks the language server for the tests again; the answer is also kept for [location]. Refreshes asked while a
     * listing is in flight share the one after it ([OneAfterAnother]), as each open file's gutter asks at once.
     */
    fun refresh(project: Project): CompletableFuture<List<ModuleTests>> = project.service<XtcTestListings>().listing.ask()

    /** The language servers' listing of the tests, which [refresh] makes one at a time. */
    fun list(project: Project): CompletableFuture<List<ModuleTests>> {
        val requests =
            XtcConnections
                .of(project)
                .servers()
                .map { item ->
                    item.initializedServer.thenCompose { server ->
                        (server as? XtcServerProtocol)?.tests() ?: CompletableFuture.completedFuture(emptyList())
                    }
                }
        return CompletableFuture
            .allOf(*requests.toTypedArray())
            .thenApply { requests.flatMap { it.join() } }
            .whenComplete { modules, _ -> modules?.let { project.putUserData(latest, it) } }
    }

    /** The tests as last listed, none before the first listing. */
    fun listed(project: Project): List<ModuleTests> = project.getUserData(latest).orEmpty()

    /** The test at [location], among the tests last listed. */
    fun test(
        project: Project,
        location: XtcTestLocation,
    ): ServerTest? =
        listed(project)
            .filter { it.module == location.module }
            .firstNotNullOfOrNull { find(it.tests, location.selector) }

    private fun find(
        test: ServerTest,
        selector: String,
    ): ServerTest? = test.takeIf { it.selector == selector } ?: test.children.firstNotNullOfOrNull { find(it, selector) }
}

/** The project's listings of the tests, one at a time ([XtcTestCatalog.refresh]). */
@Service(Service.Level.PROJECT)
internal class XtcTestListings(
    project: Project,
) {
    val listing = OneAfterAnother { XtcTestCatalog.list(project) }
}

/** Runs or debugs tests of a module from the editor, as a temporary Ecstasy Application configuration with tests. */
internal object XtcTestRuns {
    /**
     * Runs [test] of [module], whose source is [uri], with [executor]: a module runs all of its tests, a package or a
     * class those under it, and a test itself; with the project's build mode, embedded, Gradle's `testXtc` or `xtc test`.
     */
    fun start(
        project: Project,
        module: String,
        uri: String,
        test: ServerTest,
        executor: Executor,
    ) {
        val runManager = RunManager.getInstance(project)
        val factory = ConfigurationTypeUtil.findConfigurationType(XtcRunConfigurationType::class.java).configurationFactories.first()
        val settings = runManager.createConfiguration(name(module, test), factory)
        (settings.configuration as XtcRunConfiguration).apply {
            moduleName = module
            moduleUri = uri
            tests = if (test.kind == ServerTest.MODULE) emptyList() else listOf(TestSelector(test.selector, test.kind))
        }
        runManager.setTemporaryConfiguration(settings)
        ProgramRunnerUtil.executeConfiguration(settings, executor)
    }

    /** A test run's name: the module's tests, or the test's or container's own name. */
    fun name(
        module: String,
        test: ServerTest,
    ): String = if (test.kind == ServerTest.MODULE) "Tests of $module" else "Test ${test.selector}"
}

/**
 * The test events of a debugged test run, as a process whose output IntelliJ's test console reads: the session's
 * program output, and the events of its tests as their lines among it ([XtcTestEventsConverter]). What comes before the
 * console attaches waits for it; the events end with the debug session's process.
 */
internal class TestEventsProcessHandler : ProcessHandler() {
    private val lock = Any()
    private val pending = StringBuilder()
    private var started = false
    private var exitCode: Int? = null

    /** One piece of the program's output. */
    fun output(text: String) {
        synchronized(lock) {
            if (!started) {
                pending.append(text)
                return
            }
        }
        notifyTextAvailable(text, ProcessOutputTypes.STDOUT)
    }

    /** An event of the session's tests. */
    fun tested(event: TestEvent) = output(event.line())

    /** The debug session's process ended with [code]. */
    fun ended(code: Int) {
        synchronized(lock) {
            if (!started) {
                exitCode = code
                return
            }
        }
        notifyProcessTerminated(code)
    }

    /**
     * The console is attached, and this is started: what waited goes to it, and an end that came first ends the events. Not
     * on the UI thread, as it goes on for as long as the program prints faster than the console takes it.
     */
    fun attached() {
        generateSequence(::waited).forEach { notifyTextAvailable(it, ProcessOutputTypes.STDOUT) }
        synchronized(lock) { exitCode }?.let(::notifyProcessTerminated)
    }

    /**
     * Takes the text that waits; null once none does, and only from then on does output go straight to the console. What
     * comes while the console gets the text before it waits too, so no output overtakes another.
     */
    private fun waited(): String? =
        synchronized(lock) {
            started = pending.isEmpty()
            if (started) null else pending.toString().also { pending.setLength(0) }
        }

    override fun destroyProcessImpl() = notifyProcessTerminated(exitCode ?: 1)

    override fun detachProcessImpl() = notifyProcessDetached()

    override fun detachIsDefault() = false

    override fun getProcessInput(): OutputStream? = null
}

/** The Tests tab of a debug session that runs tests. */
internal object DebugTestsTab {
    /**
     * Adds IntelliJ's test console over the session's [events] to the Debug tool window of the session whose process is
     * [process], once it starts.
     */
    fun attach(
        project: Project,
        process: ProcessHandler,
        events: TestEventsProcessHandler,
        configuration: XtcRunConfiguration,
        executor: Executor,
    ) {
        val connection = project.messageBus.connect()
        connection.subscribe(
            XDebuggerManager.TOPIC,
            object : XDebuggerManagerListener {
                override fun processStarted(debugProcess: XDebugProcess) {
                    if (debugProcess.processHandler !== process) return
                    connection.disconnect()
                    debugProcess.session.runWhenUiReady { ui ->
                        ApplicationManager.getApplication().invokeLater({
                            val console =
                                SMTestRunnerConnectionUtil.createConsole(
                                    TEST_FRAMEWORK,
                                    XtcTestConsoleProperties(configuration, executor),
                                )
                            console.attachToProcess(events)
                            val content =
                                ui.createContent(
                                    CONTENT_ID,
                                    console.component,
                                    "Tests",
                                    AllIcons.Nodes.Test,
                                    console.preferredFocusableComponent,
                                )
                            Disposer.register(content, console)
                            ui.addContent(content)
                            ui.selectAndFocus(content, false, false)
                            events.startNotify()
                            ApplicationManager.getApplication().executeOnPooledThread { events.attached() }
                        }, project.disposed)
                    }
                }
            },
        )
    }

    /** The tab's ID in the Debug tool window. */
    const val CONTENT_ID = "XtcTests"
}
