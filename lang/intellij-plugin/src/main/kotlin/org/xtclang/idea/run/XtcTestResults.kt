package org.xtclang.idea.run

import com.intellij.execution.TestStateStorage
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.execution.testframework.sm.runner.SMTRunnerEventsAdapter
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.icons.AllIcons.RunConfigurations.TestState
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import org.xvm.lsp.protocol.ServerTest
import java.util.Date
import javax.swing.Icon

/**
 * Keeps the latest result of each test of a run as the test ends, where IntelliJ keeps every test's, by its location
 * ([XtcTestLocation]), and shows it on the test's gutter icon ([TestGutterIcons]). IntelliJ itself keeps the results by
 * the location's URL, and only some time after the whole run has ended, when a later run may have newer ones, so these
 * have a key of their own ([key]). A run's own console has it ([XtcTestEventsConverter]), so an earlier run that is
 * opened from the test history changes no result.
 */
internal class XtcTestResults(
    private val project: Project,
) : SMTRunnerEventsAdapter() {
    /** What has failed in this run, by its key: a class that xunit reports twice stays red if either failed. */
    private val failed = HashSet<String>()

    override fun onTestFinished(test: SMTestProxy) = keep(listOf(test))

    override fun onSuiteFinished(suite: SMTestProxy) = keep(listOf(suite))

    // a stopped run ends the tests that it leaves, and their containers, which no other event says; the others' results
    // are kept already, and a later run may have newer ones
    override fun onTestingFinished(testsRoot: SMTestProxy.SMRootTestProxy) = keep(testsRoot.allTests.filter { it.isInterrupted })

    private fun keep(tests: List<SMTestProxy>) {
        val results =
            tests.mapNotNull { test ->
                test.locationUrl?.let {
                    Result(
                        key(it),
                        test.isDefect && !test.isInterrupted,
                        TestStateStorage.Record(test.magnitude, Date(), 0, 0, null, null, null),
                    )
                }
            }
        if (results.isEmpty()) return
        // not on the thread that reads the run's output, or on the EDT, where a debug session's first events come
        TestGutterIcons.background.execute {
            if (!project.isDisposed) {
                val kept = TestStateStorage.getInstance(project)
                results.filter { it.failed }.mapTo(failed) { it.key }
                results.filter { it.failed || it.key !in failed }.forEach { kept.writeState(it.key, it.record) }
                // once they are written, so that icons that are about to be shown without them are shown again
                TestGutterIcons.showResults(project)
            }
        }
    }

    private class Result(
        val key: String,
        val failed: Boolean,
        val record: TestStateStorage.Record,
    )

    companion object {
        /** What the result of the test at the location [url] is kept by. */
        fun key(url: String) = "$url!"
    }
}

/** The icons of tests' latest results, as IntelliJ gives them to the line markers of a language with PSI. */
internal object XtcTestStateIcon : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? = null

    /**
     * [test] of [module] and everything under it, each with its icon. A test's is that of its latest result. A
     * container's is red if one under it is, or if it failed itself, as when what runs before its tests did, and green
     * if everything under it is and it passed itself: a run of one of its tests says nothing about the others, and one
     * that skipped it, or was stopped in it, didn't pass it.
     */
    fun of(
        project: Project,
        module: String,
        test: ServerTest,
    ): List<Pair<ServerTest, Icon>> {
        val below = test.children.flatMap { of(project, module, it) }
        val own = getTestStateIcon(XtcTestResults.key(XtcTestLocation(module, test.selector).url), project, test.kind != ServerTest.TEST)
        val icon =
            when {
                test.kind == ServerTest.TEST -> own
                own == TestState.Red2 || below.any { (_, icon) -> icon == TestState.Red2 } -> TestState.Red2
                own == TestState.Green2 && below.isNotEmpty() && below.all { (_, icon) -> icon == TestState.Green2 } -> TestState.Green2
                else -> TestState.Run_run
            }
        return listOf(test to icon) + below
    }
}
