package org.xtclang.idea.run

import com.intellij.execution.BeforeRunTask
import com.intellij.execution.BeforeRunTaskProvider
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.actions.ExecutorAction
import com.intellij.execution.actions.RunContextAction
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.impl.ExecutionManagerImpl
import com.intellij.execution.runners.AsyncProgramRunner
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.runInEdtAndWait
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.resolvedPromise
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/**
 * The run widget's Run and Debug with "Current File" selected, on a module file: what IntelliJ finds for the file,
 * and whether it can launch it under the debugger, as its Debug button would, and as the file's context menu does;
 * while IntelliJ indexes too.
 */
class XtcCurrentFileDebugTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @TempDir lateinit var directory: Path

    @Test
    fun `Debug of Current File on a module file finds an Ecstasy configuration that the debugger launches`() {
        // a file on disk, as the IDE's are: the light fixture's own files are in memory, where a path cannot be had
        val source = Files.writeString(directory.resolve("cardGame.x"), "module cardGame {\n    void run() {}\n}\n")
        runInEdtAndWait {
            val project = editor.fixture.project
            val virtual = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source))
            val file = requireNotNull(PsiManager.getInstance(project).findFile(virtual))

            // all of it while IntelliJ indexes too, as the file's creation on disk can make it do: IntelliJ then asks only
            // the producers that are dumb aware, and shows and starts only the configurations whose type is
            DumbModeTestUtils.runInDumbModeSynchronously(project) {
                // what the widget's buttons find for Current File: the producers' configurations from the file's context
                val settings = ExecutorAction.getRunConfigsForCurrentFile(file, true).single { it.configuration is XtcRunConfiguration }
                val configuration = settings.configuration as XtcRunConfiguration
                assertThat(configuration.moduleName).isEqualTo("cardGame")
                assertThat(configuration.moduleUri).isEqualTo(source.toUri().toString())
                configuration.checkConfiguration()

                // each button keeps a configuration only when a runner runs it with that button's executor
                assertThat(ProgramRunner.getRunner(DefaultDebugExecutor.EXECUTOR_ID, configuration)).isNotNull
                assertThat(ProgramRunner.getRunner(DefaultRunExecutor.EXECUTOR_ID, configuration)).isNotNull

                // the file's context menu shows its Debug
                val debug = DefaultDebugExecutor.getDebugExecutorInstance()
                val menu = RunContextAction(debug)
                val event =
                    TestActionEvent.createTestEvent(
                        menu,
                        SimpleDataContext
                            .builder()
                            .add(CommonDataKeys.PROJECT, project)
                            .add(CommonDataKeys.PSI_ELEMENT, file)
                            .add(PlatformCoreDataKeys.PSI_ELEMENT_ARRAY, arrayOf<PsiElement>(file))
                            .build(),
                    )
                menu.update(event)
                assertThat(event.presentation.isEnabledAndVisible).isTrue()

                // and the Debug executor's launch starts now, with the state to start, not once indexing ends: IntelliJ
                // holds a launch back after the steps before it, as Build or a Gradle task is one, which a unit test's
                // launch takes only when forceCompilationInTests says so
                @Suppress("UNCHECKED_CAST")
                BeforeRunTaskProvider.EP_NAME
                    .getPoint(project)
                    .registerExtension(Steps() as BeforeRunTaskProvider<BeforeRunTask<*>>, editor.fixture.testRootDisposable)
                configuration.beforeRunTasks = listOf(Step().apply { isEnabled = true })
                val executions = ExecutionManagerImpl.getInstance(project)
                val forced = executions.forceCompilationInTests
                executions.forceCompilationInTests = true
                try {
                    val launch = Launch()
                    ProgramRunnerUtil.executeConfiguration(
                        ExecutionEnvironmentBuilder.create(debug, settings).runner(launch).build(),
                        false,
                        true,
                    )
                    PlatformTestUtil.waitWithEventsDispatching("The launch waits for indexing to end", { launch.state.isDone }, 60)
                    assertThat(launch.state.join()).isInstanceOf(RunProfileState::class.java)
                } finally {
                    executions.forceCompilationInTests = forced
                }
            }
        }
    }

    /** A step before a launch, done at once. */
    private class Step : BeforeRunTask<Step>(STEP)

    /** The steps before a launch that [Step]s are. */
    private class Steps : BeforeRunTaskProvider<Step>() {
        override fun getId(): Key<Step> = STEP

        override fun getName(): String = "Step"

        override fun createTask(configuration: RunConfiguration): Step? = null

        override fun executeTask(
            context: DataContext,
            configuration: RunConfiguration,
            environment: ExecutionEnvironment,
            task: Step,
        ): Boolean = true
    }

    /**
     * A runner as LSP4IJ's Debug runner is one, which IntelliJ gives the configuration's state to start once the launch
     * may start: where that one starts the debug session with it, this one only takes it.
     */
    private class Launch : AsyncProgramRunner<RunnerSettings>() {
        val state = CompletableFuture<RunProfileState>()

        override fun getRunnerId(): String = "xtc.test.launch"

        override fun canRun(
            executorId: String,
            profile: RunProfile,
        ): Boolean = profile is XtcRunConfiguration

        override fun execute(
            environment: ExecutionEnvironment,
            state: RunProfileState,
        ): Promise<RunContentDescriptor?> {
            this.state.complete(state)
            return resolvedPromise()
        }
    }

    private companion object {
        val STEP: Key<Step> = Key.create("xtc.test.step")
    }
}
