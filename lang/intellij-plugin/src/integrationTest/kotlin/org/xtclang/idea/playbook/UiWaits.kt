package org.xtclang.idea.playbook

import com.intellij.driver.sdk.WaitForException
import com.intellij.openapi.diagnostic.fileLogger
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private val logger = fileLogger()

/**
 * Observe readiness promptly without shortening the existing failure deadlines. [timeout] ends only a hang: it is
 * [HANG_LIMIT] unless a caller has a reason for another, so that no case's result depends on the machine's speed.
 * Only observations go in [condition]: an edit or a refactoring runs once, outside the wait, which may call
 * [condition] many times.
 */
internal fun awaitUi(
    message: String? = null,
    timeout: Duration = HANG_LIMIT,
    errorMessage: (() -> String)? = null,
    condition: () -> Boolean,
) {
    awaitUi(
        message,
        timeout,
        errorMessage = errorMessage?.let { describe -> { _: Boolean -> describe() } },
        getter = condition,
        checker = { it },
    )
}

internal fun <T> awaitUi(
    message: String? = null,
    timeout: Duration = HANG_LIMIT,
    errorMessage: ((T) -> String)? = null,
    getter: () -> T,
    checker: (T) -> Boolean,
): T {
    // TODO INTELLIJ: UP29 — Driver waitFor checks a successful remote predicate again before
    // returning. A connection restart between those reads produces an immediate false timeout.
    // Keep this until Driver accepts each observation once and uses a monotonic deadline.
    val started = TimeSource.Monotonic.markNow()
    message?.let { logger.info("Await: '$it' with timeout $timeout") }
    while (true) {
        val result = getter()
        if (checker(result)) {
            message?.let { logger.info("Await: '$it' completed in ${started.elapsedNow()}") }
            return result
        }
        val remaining = timeout - started.elapsedNow()
        if (remaining <= Duration.ZERO) {
            throw WaitForException(
                timeout,
                errorMessage?.invoke(result)
                    ?: ("Failed: $message" + if (result is Boolean) "" else ". Actual: $result"),
            )
        }
        Thread.sleep(minOf(remaining, 100.milliseconds).inWholeMilliseconds.coerceAtLeast(1))
    }
}

internal fun <T> awaitUiNotNull(
    message: String? = null,
    timeout: Duration = HANG_LIMIT,
    getter: () -> T?,
): T = awaitUi(message, timeout, getter = getter, checker = { it != null })!!

/**
 * Waits until the file at [path] has [expected] on the disk, once IntelliJ has saved it: a save returns before the file is
 * written, which a background thread does, so a read right after a save can still find the old text. Another text that
 * stays there fails the case once nothing in progress could still change it, and the playbook goes on.
 */
internal fun awaitSaved(
    path: Path,
    expected: String,
) {
    val bytes = expected.toByteArray()
    check(within(HANG_LIMIT, "$path is saved") { Files.readAllBytes(path).contentEquals(bytes) }) {
        "The disk does not have the saved text of $path, but: ${Files.readString(path)}; ${Quiescence.stuck}"
    }
}
