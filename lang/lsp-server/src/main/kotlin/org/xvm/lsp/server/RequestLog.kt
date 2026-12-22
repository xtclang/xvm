package org.xvm.lsp.server

import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.slf4j.Logger
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * A request's lines in server.log: that it started, with what it asks, and how it ended, at DEBUG, as a client sends
 * many, such as a pull of each open document's diagnostics, and of its Run lenses, every few seconds, and of the
 * workspace's every half a minute; its end at INFO only when it failed with an internal error, or took [SLOW] or more,
 * unless it waits by design, as the stuck-message watchdog's [MessageWatch.WAITING_BY_DESIGN] do: a workspace pull, a
 * build, a run and a heap report.
 */
internal object RequestLog {
    /**
     * How long a request takes at least for the line of its end to be at INFO: as long as the stuck-message watchdog
     * waits before its first warning ([MessageWatch.FIRST_WARNING_MILLIS]).
     */
    val SLOW: Duration = MessageWatch.FIRST_WARNING_MILLIS.milliseconds

    /** How a request that failed with an internal error ended, which the line of its end says at INFO. */
    const val FAILED = "failed"

    /**
     * How a request ended, by its [failure], none if it completed: canceled, rejected with an error the protocol names,
     * or [FAILED] with an internal error.
     */
    fun outcome(failure: Throwable?): String {
        val cause = generateSequence(failure) { (it as? CompletionException)?.cause }.lastOrNull()
        return when {
            cause == null -> "completed"
            cause is CancellationException -> "canceled"
            cause is ResponseErrorException && cause.responseError.code != ResponseErrorCode.InternalError.value -> "rejected"
            else -> FAILED
        }
    }

    /** That a request of [method] started, for [subject], or the method alone for none, as of the workspace. */
    fun started(
        logger: Logger,
        method: String,
        subject: String,
    ) {
        if (subject.isEmpty()) logger.debug("{}", method) else logger.debug("{}: {}", method, subject)
    }

    /**
     * That a request of [method] ended, as [outcome] says, after [elapsed]: at INFO when it [failed], or when that is
     * [SLOW] or more of a request that does not wait by design ([MessageWatch.WAITING_BY_DESIGN]), unless the line is
     * [inner] to a request whose own end has the line at INFO, as a text document query's.
     */
    fun ended(
        logger: Logger,
        method: String,
        outcome: String,
        elapsed: Duration,
        failed: Boolean = outcome == FAILED,
        inner: Boolean = false,
    ) {
        if (!inner && (failed || (elapsed >= SLOW && method !in MessageWatch.WAITING_BY_DESIGN))) {
            logger.info("{}: {} in {}", method, outcome, elapsed)
        } else {
            logger.debug("{}: {} in {}", method, outcome, elapsed)
        }
    }
}
