package org.xtclang.idea.playbook

import com.intellij.driver.sdk.WaitForException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

/** Stops the playbook when cleanup cannot restore a safe state for subsequent scenarios. */
internal class PlaybookCleanupFailure(
    cause: Throwable,
) : IllegalStateException("Could not restore the playbook workspace", cause)

/** The status of a case that failed with a [KnownHostFailure], as VS Code's playbook reports it. */
internal const val KNOWN_HOST_FAILURE = "known-host-failure"

/**
 * A case's failure with exactly the symptom of a bug in IntelliJ itself, which issue #741 registers as [up]. The case is
 * reported as "known host failure", apart from both the passed and the failed cases, and leaves the run green, as in VS
 * Code's playbook (knownHostFailures.ts). It is no pass, and any other failure of the case fails it.
 */
internal class KnownHostFailure(
    up: String,
    bug: String,
) : IllegalStateException("$up: $bug")

/** An unfinished operation or failed cleanup cannot share an IDE with subsequent cases. */
internal fun Throwable.mustStopPlaybook(): Boolean =
    this is WaitForException || this is TimeoutException || this is CancellationException ||
        this is InterruptedException || this is PlaybookCleanupFailure ||
        cause?.mustStopPlaybook() == true || suppressed.any(Throwable::mustStopPlaybook)
