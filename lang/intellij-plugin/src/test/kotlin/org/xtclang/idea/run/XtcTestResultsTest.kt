package org.xtclang.idea.run

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.testframework.TestFrameworkRunningModel
import com.intellij.execution.testframework.sm.runner.GeneralIdBasedToSMTRunnerEventsConvertor
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.icons.AllIcons.RunConfigurations.TestState
import com.intellij.openapi.ui.ComponentContainer
import com.intellij.openapi.util.Disposer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.xtclang.idea.LightEditor
import org.xvm.lsp.protocol.ServerTest
import org.xvm.lsp.protocol.TestEvent
import java.lang.reflect.Proxy
import javax.swing.JPanel

/**
 * The gutter icons' colors, from xunit's events of test runs through IntelliJ's own tree of tests and its store of their
 * results: those of repeated tests, of containers that fail themselves or whose tests ran in different runs, and of
 * skipped and stopped ones; and what Rerun Failed Tests runs of such a tree. Each test has a module of its own, as the store outlives a test.
 */
class XtcTestResultsTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @Test
    fun `a repeated test is red once one of its runs failed, though the last one passed, and green once all passed`() {
        val module = Module("Repeated", listOf("works"))
        module.run {
            container("works") {
                test("works", "passed", run = 1)
                test("works", "failed", run = 2)
                test("works", "passed", run = 3)
            }
        }
        assertThat(module.icons()).containsExactly("" to "red", "works" to "red")

        module.run { container("works") { (1..3).forEach { test("works", "passed", run = it) } } }
        assertThat(module.icons()).containsExactly("" to "green", "works" to "green")
    }

    @Test
    fun `a class whose own set-up failed is red, as is its module, until a run in which it does not`() {
        val module = Module("SetUp", listOf("Inner.works", "other"))
        module.run {
            container("Inner", status = "aborted", message = "no database") {}
            test("other", "passed")
        }
        assertThat(module.icons()).containsExactly("" to "red", "Inner" to "red", "Inner.works" to "plain", "other" to "green")
        // the console shows it as a test that failed, with the reason, which Rerun Failed Tests runs the class for
        val failed = module.root.allTests.single { it.isLeaf && it.isDefect }
        assertThat(failed.name to failed.errorMessage).isEqualTo("Before or after all tests" to "no database")
        assertThat(module.rerun()).containsExactly("Inner")

        module.run { container("Inner") { test("Inner.works", "passed") } }
        assertThat(module.icons().map { it.second }).containsOnly("green")

        // what runs after its tests failed: a run of another test leaves the class red, and so its module
        module.run { container("Inner", status = "failed") { test("Inner.works", "passed") } }
        module.run { test("other", "passed") }
        assertThat(module.icons()).containsExactly("" to "red", "Inner" to "red", "Inner.works" to "green", "other" to "green")
    }

    @Test
    fun `a run of one test leaves its containers red while another of their tests is, and plain while one never ran`() {
        val module = Module("Partly", listOf("Inner.adds", "Inner.fails"))
        module.run { container("Inner") { test("Inner.adds", "passed") } }
        assertThat(module.icons())
            .containsExactly("" to "plain", "Inner" to "plain", "Inner.adds" to "green", "Inner.fails" to "plain")

        module.run { container("Inner") { test("Inner.fails", "failed") } }
        module.run { container("Inner") { test("Inner.adds", "passed") } }
        assertThat(module.icons()).containsExactly("" to "red", "Inner" to "red", "Inner.adds" to "green", "Inner.fails" to "red")
    }

    @Test
    fun `Rerun Failed Tests runs the test that failed, not its class with the one that passed`() {
        val module = Module("Rerun", listOf("Inner.adds", "Inner.fails"))
        module.run {
            container("Inner") {
                test("Inner.adds", "passed")
                test("Inner.fails", "failed")
            }
        }
        assertThat(module.rerun()).containsExactly("Inner.fails")
    }

    @Test
    fun `a class that xunit reports twice, for its own tests and for a class in it, has the results of both`() {
        val module = Module("Twice", listOf("Outer.direct", "Outer.Middle.deep"))

        fun run(
            direct: String,
            deep: String,
        ) = module.run {
            container("Outer") { container("Outer.Middle") { test("Outer.Middle.deep", deep) } }
            container("Outer") { test("Outer.direct", direct) }
        }
        run(direct = "passed", deep = "passed")
        assertThat(module.icons().map { it.second }).containsOnly("green")

        run(direct = "failed", deep = "passed")
        assertThat(module.icons())
            .containsExactly("" to "red", "Outer" to "red", "Outer.direct" to "red", "Outer.Middle.deep" to "green")
        assertThat(module.rerun()).containsExactly("Outer.direct")

        // the first of the two failed, and the second passed
        run(direct = "passed", deep = "failed")
        assertThat(module.icons())
            .containsExactly("" to "red", "Outer" to "red", "Outer.direct" to "green", "Outer.Middle.deep" to "red")
    }

    @Test
    fun `a test that a stopped run leaves is plain, though it passed before, and one that had passed stays green`() {
        val module = Module("Stopped", listOf("adds", "waits"))
        module.run { listOf("adds", "waits").forEach { test(it, "passed") } }
        assertThat(module.icons().map { it.second }).containsOnly("green")

        module.run {
            test("adds", "passed")
            event(TestEvent.STARTED, "waits", container = false)
        }
        assertThat(module.icons()).containsExactly("" to "plain", "adds" to "green", "waits" to "plain")
    }

    @Test
    fun `a class stopped after its tests, as in what runs after them, is plain, and Rerun Failed Tests runs it again`() {
        val module = Module("After", listOf("Inner.works"))
        module.run {
            val inner = event(TestEvent.STARTED, "Inner", container = true)
            under(inner) { test("Inner.works", "passed") }
        }
        assertThat(module.icons()).containsExactly("" to "plain", "Inner" to "plain", "Inner.works" to "green")
        assertThat(module.rerun()).containsExactly("Inner")
    }

    @Test
    fun `a test that ends with no result that is known is red`() {
        val module = Module("Unknown", listOf("adds"))
        module.run { test("adds", "passed") }
        module.run { test("adds", "vanished") }
        assertThat(module.icons()).containsExactly("" to "red", "adds" to "red")
    }

    @Test
    fun `a class that is skipped is shown as skipped, and turns nothing green`() {
        val module = Module("Skipped", listOf("Inner.works"))
        module.run { event(TestEvent.SKIPPED, "Inner", container = true, message = "not today") }
        assertThat(module.icons().map { it.second }).containsOnly("plain")
        assertThat(module.skipped()).containsExactly("Inner")

        // skipped by a precondition of what runs before its tests, once it has started
        module.run { container("Inner", status = TestEvent.SKIPPED, message = "no network") {} }
        assertThat(module.icons().map { it.second }).containsOnly("plain")
        assertThat(module.skipped()).containsExactly("Before or after all tests")

        // nor does it stay green, though its test passed before
        module.run { container("Inner") { test("Inner.works", "passed") } }
        assertThat(module.icons().map { it.second }).containsOnly("green")
        module.run { container("Inner", status = TestEvent.SKIPPED, message = "no network") {} }
        assertThat(module.icons()).containsExactly("" to "plain", "Inner" to "plain", "Inner.works" to "green")
    }

    /** The module [name], which declares the tests that [tests] selects, in classes where a selector has one. */
    private inner class Module(
        private val name: String,
        tests: List<String>,
    ) {
        /** The tree of the last run. */
        lateinit var root: SMTestProxy.SMRootTestProxy
            private set

        private lateinit var properties: XtcTestConsoleProperties

        private val listed =
            ServerTest(
                children =
                    tests.groupBy { it.substringBefore('.', "") }.flatMap { (owner, selectors) ->
                        val own = selectors.map { ServerTest(it, it.substringAfter('.'), ServerTest.TEST) }
                        if (owner.isEmpty()) own else listOf(ServerTest(owner, owner, ServerTest.CLASS, children = own))
                    },
            )

        /** One run of the tests whose events [events] writes, in a console of its own, to its end. */
        fun run(events: Run.() -> Unit) {
            val project = editor.fixture.project
            val configuration = XtcRunConfiguration(project, XtcRunConfigurationType().configurationFactories.first(), "")
            properties = XtcTestConsoleProperties(configuration, DefaultRunExecutor.getRunExecutorInstance())
            root = SMTestProxy.SMRootTestProxy()
            val converter = XtcTestEventsConverter(TEST_FRAMEWORK, properties)
            val processor = GeneralIdBasedToSMTRunnerEventsConvertor(project, root, TEST_FRAMEWORK)
            Disposer.register(editor.fixture.testRootDisposable, converter)
            Disposer.register(editor.fixture.testRootDisposable, processor)
            converter.setProcessor(processor)
            processor.onStartTesting()
            Run(name) { converter.process(it.line(), ProcessOutputTypes.STDOUT) }.container("", events = events)
            processor.onFinishTesting()
        }

        /** The names of the tests that the last run's tree shows as skipped. */
        fun skipped(): List<String> = root.allTests.filter { it.isIgnored && it.isLeaf }.map { it.name }

        /** The selectors of what the last run's Rerun Failed Tests runs. */
        fun rerun(): List<String> {
            val console =
                object : ComponentContainer {
                    override fun getComponent() = JPanel()

                    override fun getPreferredFocusableComponent() = component

                    override fun dispose() = Unit
                }
            val action = XtcRerunFailedTestsAction(console).apply { init(properties) }
            // the action asks the model for its tree and its properties alone
            val model =
                Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TestFrameworkRunningModel::class.java)) { _, method, _ ->
                    mapOf("getRoot" to root, "getProperties" to properties)[method.name]
                } as TestFrameworkRunningModel
            action.setModel(model)
            return action.failed(editor.fixture.project)[name].orEmpty().map { it.selector }
        }

        /** The color of the module's icon and of each of its classes' and tests', by its selector, once the results are kept. */
        fun icons(): List<Pair<String, String>> {
            TestGutterIcons.background.submit {}.get()
            return XtcTestStateIcon.of(editor.fixture.project, name, listed).map { (test, icon) ->
                test.selector to
                    when (icon) {
                        TestState.Green2 -> "green"
                        TestState.Red2 -> "red"
                        TestState.Run, TestState.Run_run -> "plain"
                        else -> "$icon"
                    }
            }
        }
    }

    /** Writes xunit's events of a run of [module]'s tests, with IDs that start as xunit's do, to [send]. */
    private class Run(
        private val module: String,
        private val send: (TestEvent) -> Unit,
    ) {
        private val parents = ArrayDeque<String>()

        fun container(
            selector: String,
            status: String = "passed",
            message: String? = null,
            events: Run.() -> Unit,
        ) {
            val id = event(TestEvent.STARTED, selector, container = true)
            under(id, events)
            send(TestEvent(TestEvent.FINISHED, id = id, status = status, message = message))
        }

        /** Writes [events] of what is under the container of the ID [parent]. */
        fun under(
            parent: String,
            events: Run.() -> Unit,
        ) {
            parents.addLast(parent)
            events()
            parents.removeLast()
        }

        fun test(
            selector: String,
            status: String,
            run: Int? = null,
        ) {
            val id = event(TestEvent.STARTED, selector, container = false, run = run)
            send(TestEvent(TestEvent.FINISHED, id = id, status = status, durationMillis = 1))
        }

        fun event(
            event: String,
            selector: String,
            container: Boolean,
            message: String? = null,
            run: Int? = null,
        ): String {
            val id = "$module:$selector" + if (run == null) "" else "/$run"
            send(
                TestEvent(
                    event,
                    id = id,
                    parent = parents.lastOrNull(),
                    name = selector.ifEmpty { module },
                    selector = selector,
                    container = container,
                    message = message,
                ),
            )
            return id
        }
    }
}
