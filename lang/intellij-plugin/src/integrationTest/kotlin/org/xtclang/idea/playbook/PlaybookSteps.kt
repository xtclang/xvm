package org.xtclang.idea.playbook

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.StepsProvider
import com.intellij.driver.sdk.ui.Finder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * The IntelliJ driver's steps, written whole to a file in the directory of the playbook's or the tour's run, which CI
 * uploads with the rest of the run.
 *
 * The driver's own provider prints each step to the console as it starts and as it finishes, with all of the text that
 * the step sets: a nightly's IntelliJ playbook printed some 18,000 such lines into its CI log, most of them generated
 * sources that a "Set text" step names twice. The driver takes the first provider that [java.util.ServiceLoader] finds,
 * so this one, which `META-INF/services` names, takes its place. In a run, each step goes to the run's file, with its
 * time and how long it took, or how it failed; the console gets only a step that fails, by the first line of its name.
 * Outside a run, such as in the harness's tests, the console gets the driver's own lines.
 *
 * @param console  where the lines for the console go
 */
class PlaybookSteps internal constructor(
    private val console: (String) -> Unit,
) : StepsProvider {
    /** The provider that the driver loads, which prints to the standard output. */
    constructor() : this(::println)

    override fun <T> step(
        name: String,
        action: () -> T,
    ): T = logged(name, action)

    override fun <T> Driver.step(
        name: String,
        action: () -> T,
    ): T = logged(name, action)

    override fun <T> Finder.step(
        name: String,
        action: () -> T,
    ): T = logged(name, action)

    private fun <T> logged(
        name: String,
        action: () -> T,
    ): T {
        val log = current ?: return driverLines(name, action)
        val started = System.nanoTime()
        append(log, "Step '$name' is started")
        try {
            return action().also { append(log, "Step '$name' is finished in ${since(started)}") }
        } catch (failure: Throwable) {
            append(log, "Step '$name' failed after ${since(started)}: $failure")
            console("Step '${shown(name)}' failed after ${since(started)}: $failure; the run's steps are in $log")
            throw failure
        }
    }

    /** The lines that the driver's own provider prints. */
    private fun <T> driverLines(
        name: String,
        action: () -> T,
    ): T {
        console("Step '$name' is started")
        return action().also { console("Step '$name' is finished") }
    }

    companion object {
        /** The most characters of a step's name that the console shows. */
        private const val SHOWN = 120

        /** The file of the run in progress, or null outside a run. */
        @Volatile private var current: Path? = null

        /**
         * Runs [block], a playbook's or a tour's run, with the driver's steps written to [log].
         *
         * @return what [block] returns
         */
        fun <T> recordedIn(
            log: Path,
            block: () -> T,
        ): T {
            println("IntelliJ driver steps: $log")
            val previous = current
            current = log
            try {
                return block()
            } finally {
                current = previous
            }
        }

        /** Adds [line] to [log], after the time; steps that run at once take turns. */
        private fun append(
            log: Path,
            line: String,
        ) = synchronized(this) {
            Files.writeString(log, "${LocalTime.now().truncatedTo(ChronoUnit.MILLIS)} $line\n", CREATE, APPEND)
        }

        private fun since(started: Long): String = "${(System.nanoTime() - started) / 1_000_000} ms"

        /** [name]'s first line, of at most [SHOWN] characters, with an ellipsis if that is not all of it. */
        private fun shown(name: String): String {
            val head = name.lineSequence().first().take(SHOWN)
            return if (head.length < name.length) "$head…" else name
        }
    }
}
