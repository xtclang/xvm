import org.gradle.api.logging.Logging
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestOutputEvent
import org.gradle.api.tasks.testing.TestOutputListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Logs how far a test run is, at most once a minute, from the progress lines that its test JVMs print: each a line
 * `[test-progress] <pid> <finished> <total>`, which the LSP server's tests print (their TestProgress). The run's figures
 * are the sums over every test JVM that has printed one. Gradle keeps the rest of a test's output off the console.
 */
class TestProgressOutput(
    private val label: String,
) : TestOutputListener {
    private val jvms = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val logged = AtomicLong()

    override fun onOutput(
        testDescriptor: TestDescriptor,
        outputEvent: TestOutputEvent,
    ) {
        val progress =
            outputEvent.message
                .lineSequence()
                .mapNotNull { PROGRESS.matchEntire(it.trim())?.destructured }
                .toList()
        if (progress.isEmpty()) {
            return
        }
        progress.forEach { (pid, finished, total) -> jvms[pid] = finished.toInt() to total.toInt() }
        val now = System.nanoTime()
        val last = logged.get()
        // the first line starts the minute; the later ones log once it has passed
        if (last == 0L) {
            logged.compareAndSet(0L, now)
        } else if (now - last >= INTERVAL_NANOS && logged.compareAndSet(last, now)) {
            val finished = jvms.values.sumOf { it.first }
            val total = jvms.values.sumOf { it.second }
            val percent = if (total == 0) 100 else finished * 100 / total
            LOGGER.lifecycle("$label: $finished of $total test methods done ($percent%)")
        }
    }

    private companion object {
        val PROGRESS = Regex("""\[test-progress] (\d+) (\d+) (\d+)""")
        val INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1)
        val LOGGER = Logging.getLogger(TestProgressOutput::class.java)
    }
}
