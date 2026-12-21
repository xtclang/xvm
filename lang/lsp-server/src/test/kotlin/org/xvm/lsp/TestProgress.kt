package org.xvm.lsp

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.TestPlan
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Prints how far this test JVM is through its tests, a line that starts with [PREFIX], when its test plan starts, every
 * [SECONDS] seconds while it runs, and when it ends: the JVM's process ID, the test methods it has finished, and how
 * many it has, after [TestParts] chose them. A parameterized test or a test factory counts as one method. Gradle keeps
 * a test's output off the console; the build's TestProgressOutput takes these lines from every test JVM of a run and
 * logs how far the run is, once a minute. JUnit registers it through its service file, and it prints only when the
 * system property [PROPERTY] is `true`, as the build's -PlspTestProgress=true sets it.
 */
class TestProgress : TestExecutionListener {
    private val enabled = System.getProperty(PROPERTY).toBoolean()
    private val plan = AtomicReference<TestPlan>()
    private val unfinished = ConcurrentHashMap.newKeySet<String>()
    private val total = AtomicInteger()
    private val timer =
        Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "test-progress").apply { isDaemon = true } }

    override fun testPlanExecutionStarted(testPlan: TestPlan) {
        if (!enabled) return
        plan.set(testPlan)
        testPlan.roots
            .flatMap(testPlan::getDescendants)
            .filter { it.source.orElse(null) is MethodSource }
            .mapTo(unfinished) { it.uniqueId }
        total.set(unfinished.size)
        report()
        timer.scheduleAtFixedRate(::report, SECONDS, SECONDS, TimeUnit.SECONDS)
    }

    override fun executionSkipped(
        testIdentifier: TestIdentifier,
        reason: String,
    ) = finished(testIdentifier)

    override fun executionFinished(
        testIdentifier: TestIdentifier,
        testExecutionResult: TestExecutionResult,
    ) = finished(testIdentifier)

    override fun testPlanExecutionFinished(testPlan: TestPlan) {
        if (!enabled) return
        timer.shutdownNow()
        report()
    }

    /** [identifier] and what it holds are done: a class whose setup failed runs none of its methods. */
    private fun finished(identifier: TestIdentifier) {
        unfinished.remove(identifier.uniqueId)
        plan.get()?.getDescendants(identifier)?.forEach { unfinished.remove(it.uniqueId) }
    }

    private fun report() = println("$PREFIX ${ProcessHandle.current().pid()} ${total.get() - unfinished.size} ${total.get()}")

    companion object {
        /** The system property that turns the progress lines on. */
        const val PROPERTY = "xtc.lsp.testProgress"

        /** What starts a progress line: then the process ID, the methods finished, and the methods in the plan. */
        const val PREFIX = "[test-progress]"

        /** How often a test JVM prints its progress, in seconds. */
        const val SECONDS = 20L
    }
}
