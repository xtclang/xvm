package org.xtclang.idea.run

import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.testframework.TestConsoleProperties
import com.intellij.execution.testframework.sm.runner.GeneralTestEventsProcessor
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter
import com.intellij.execution.testframework.sm.runner.events.TestFailedEvent
import com.intellij.execution.testframework.sm.runner.events.TestFinishedEvent
import com.intellij.execution.testframework.sm.runner.events.TestIgnoredEvent
import com.intellij.execution.testframework.sm.runner.events.TestStartedEvent
import com.intellij.execution.testframework.sm.runner.events.TestSuiteFinishedEvent
import com.intellij.execution.testframework.sm.runner.events.TestSuiteStartedEvent
import com.intellij.openapi.util.Key
import org.xvm.lsp.protocol.TestEvent

/**
 * Reads a test run's output for IntelliJ's test console: each line of its standard output that is one of xunit's
 * events ([TestEvent]) is an event of the console's tree, built from the events' IDs, and the rest is output, of the
 * test that runs. A test's location is `xunit://<module>/<selector>` ([XtcTestLocation]), which [XtcTestLocator] finds,
 * the module that the event's ID names ([TestEvent.module]), as a Gradle build's one stream of every module's events
 * says no other way. The standard output is read in whole lines, as an event's may come in pieces. The tests' results
 * are kept as they end ([XtcTestResults]).
 */
internal class XtcTestEventsConverter(
    testFrameworkName: String,
    properties: TestConsoleProperties,
) : OutputToGeneralTestEventsConverter(testFrameworkName, properties) {
    /** The tests and containers that started and have not finished, by their IDs. */
    private val running = HashMap<String, Node>()

    /** How often each container and test has started, by its ID ([start]). */
    private val starts = HashMap<String, Int>()

    /** The standard output after its last line end, which waits for the rest of its line. */
    private val partial = StringBuilder()

    private val results = XtcTestResults(properties.project)

    /** A test or container that the console's tree has as [id]. */
    private class Node(
        val id: String,
        val name: String,
        val container: Boolean,
        val location: XtcTestLocation,
    )

    override fun setProcessor(processor: GeneralTestEventsProcessor?) {
        super.setProcessor(processor)
        processor?.addEventsListener(results)
    }

    override fun process(
        text: String,
        outputType: Key<*>,
    ) {
        if (outputType != ProcessOutputTypes.STDOUT) return super.process(text, outputType)
        synchronized(partial) {
            partial.append(text)
            val end = partial.lastIndexOf("\n") + 1
            val lines = partial.substring(0, end)
            partial.delete(0, end)
            lines.lineSequence().filter { it.isNotEmpty() }.forEach { line(it, outputType) }
        }
    }

    override fun flushBufferOnProcessTermination(code: Int) {
        synchronized(partial) {
            partial.toString().takeIf { it.isNotEmpty() }?.let { line(it, ProcessOutputTypes.STDOUT) }
            partial.setLength(0)
        }
        super.flushBufferOnProcessTermination(code)
    }

    /** A whole line of the standard output, without its line end: an event, or output. */
    private fun line(
        text: String,
        outputType: Key<*>,
    ) {
        val event = TestEvent.parse(text)
        if (event == null) {
            super.process("$text\n", outputType)
        } else {
            processor?.let { apply(it, event) }
        }
    }

    private fun apply(
        processor: GeneralTestEventsProcessor,
        event: TestEvent,
    ) {
        when (event.event) {
            TestEvent.STARTED -> start(processor, event)

            TestEvent.FINISHED -> finish(processor, event)

            // a container's tests have no events then, so it is shown as the one test that was skipped
            TestEvent.SKIPPED -> {
                start(processor, event.copy(container = false))
                finish(processor, event.copy(status = TestEvent.SKIPPED))
            }

            // the format's version, and the events it does not know
            else -> {}
        }
    }

    /**
     * Shows that a test or container started. xunit reports a class that has both tests and a class with tests as two
     * containers of one ID, one after the other. The console adds nothing to a container that has finished, so the second
     * has an ID of its own there.
     */
    private fun start(
        processor: GeneralTestEventsProcessor,
        event: TestEvent,
    ) {
        val reported = event.id ?: return
        val times = starts.getOrDefault(reported, 0) + 1
        starts[reported] = times
        val id = if (times == 1) reported else "$reported#$times"
        val location = XtcTestLocation(event.module(), event.selector.orEmpty())
        // the runs of a repeated or parameterized test have its selector, and each a result of its own
        val repeats = running[event.parent]?.location == location
        val node = Node(id, event.name ?: reported, event.container == true, if (repeats) location.copy(run = id) else location)
        val parent = event.parent?.let { running[it]?.id ?: it } ?: ROOT
        running[reported] = node
        if (node.container) {
            processor.onSuiteStarted(TestSuiteStartedEvent(node.name, id, parent, node.location.url, null, null, null, true))
        } else {
            processor.onTestStarted(TestStartedEvent(node.name, id, parent, node.location.url, null, null, null, true))
        }
    }

    private fun finish(
        processor: GeneralTestEventsProcessor,
        event: TestEvent,
    ) {
        val node = running.remove(event.id ?: return) ?: return
        val id = node.id
        if (node.container) {
            // its own failure, of what runs before or after all of its tests, is no test's: as for Java, it is shown as
            // one; so is a precondition of theirs that skips them all
            if (event.status != PASSED) {
                val own = "$id$OWN"
                processor.onTestStarted(TestStartedEvent(SET_UP, own, id, node.location.url, null, null, null, true))
                end(processor, event.copy(id = own), SET_UP)
            }
            processor.onSuiteFinished(TestSuiteFinishedEvent(node.name, id))
        } else {
            end(processor, event.copy(id = id), node.name)
        }
    }

    /**
     * Ends the test [name], which is shown by the ID of [event], with the event's status. One that ends without a status
     * that this knows didn't pass, as far as this can tell, so it is an error.
     */
    private fun end(
        processor: GeneralTestEventsProcessor,
        event: TestEvent,
        name: String,
    ) {
        val id = event.id
        when (event.status) {
            PASSED -> {}

            TestEvent.SKIPPED -> processor.onTestIgnored(TestIgnoredEvent(name, id, event.message.orEmpty(), null))

            else ->
                processor.onTestFailure(
                    TestFailedEvent(
                        name,
                        id,
                        event.message
                            ?: if (event.status == FAILED ||
                                event.status == ABORTED
                            ) {
                                ""
                            } else {
                                "xunit reported no known result: ${event.status}"
                            },
                        event.details,
                        event.status != FAILED,
                        null,
                        null,
                        null,
                        null,
                        false,
                        false,
                        event.durationMillis ?: -1,
                    ),
                )
        }
        processor.onTestFinished(TestFinishedEvent(name, id, event.durationMillis))
    }

    private companion object {
        /** The ID of the console tree's root, the parent of the run's root. */
        const val ROOT = "0"

        /** What a container's ID has after it as the ID of the test that shows the container's own failure or skip. */
        const val OWN = "#own"

        /** The name of the test that shows a container's own failure or skip. */
        const val SET_UP = "Before or after all tests"

        const val PASSED = "passed"

        const val FAILED = "failed"

        /** A test that ended in an exception other than a failed assertion, an error in IntelliJ's console. */
        const val ABORTED = "aborted"
    }
}
