package org.xvm.lsp.server

import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageType
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.HeapReportResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Offers the user a heap report with a warning about the heap: `window/showMessageRequest`, whose two actions make the
 * report, as `xtc/heapReport` does, with or without a heap dump, and open it in the editor (`window/showDocument`), or
 * log its path where the client cannot open it. It asks at most once every [INTERVAL], and not while the user
 * has not answered the last request, so that a heap that keeps growing does not ask again and again.
 *
 * [warned] is called on the thread that tells of a collection, under the heap's lock; the request is sent from
 * [executor], and nothing waits for its answer.
 */
internal class HeapReportOffer(
    /** Asks the user, as `window/showMessageRequest` does; null without a client. */
    private val ask: (ShowMessageRequestParams) -> CompletableFuture<MessageActionItem?>?,
    /** The report, as `xtc/heapReport` makes it: with a heap dump, or only the walk of the caches. */
    private val report: (dump: Boolean) -> CompletableFuture<HeapReportResponse>,
    /** Opens the file at the URI in the editor, as `window/showDocument` does; false where the client cannot. */
    private val show: (uri: String) -> Boolean,
    private val time: TimeSource = TimeSource.Monotonic,
    private val executor: Executor = ForkJoinPool.commonPool(),
) {
    private val lock = Any()

    /** Under [lock]: whether a request has not been answered yet. */
    private var asking = false

    /** Under [lock]: when the last request was sent; null before the first. */
    private var asked: TimeMark? = null

    /** Offers the report with the heap's warning [text], unless the last offer is too recent or not yet answered. */
    fun warned(text: String) {
        synchronized(lock) {
            if (asking || asked?.let { it.elapsedNow() < INTERVAL } == true) return
            asking = true
            asked = time.markNow()
        }
        executor.execute {
            val answer =
                runCatching {
                    ask(
                        ShowMessageRequestParams(listOf(MessageActionItem(REPORT), MessageActionItem(REPORT_WITH_DUMP))).apply {
                            type = MessageType.Warning
                            message = "$text. A heap report shows what the Ecstasy server's caches hold."
                        },
                    )
                }.getOrElse { failure ->
                    logger.warn("Could not offer a heap report", failure)
                    null
                }
            if (answer == null) {
                synchronized(lock) { asking = false }
            } else {
                val _ =
                    answer.whenComplete { chosen, _ ->
                        synchronized(lock) { asking = false }
                        chosen?.title?.let(::chosen)
                    }
            }
        }
    }

    private fun chosen(title: String) {
        val dump =
            when (title) {
                REPORT -> false
                REPORT_WITH_DUMP -> true
                else -> return
            }
        val _ =
            report(dump).whenComplete { response, failure ->
                when {
                    failure != null -> logger.warn("The heap report that the user asked for failed", failure)
                    !show(Path.of(response.path).toUri().toString()) -> logger.warn("The heap report is in {}", response.path)
                }
            }
    }

    companion object {
        /** How long after an offer the next may come, at the earliest. */
        val INTERVAL = 10.minutes

        /** The action that makes the report of what the caches hold. */
        const val REPORT = "Heap Report"

        /** The action that makes the report after a heap dump, which takes a full collection and the dump's parse. */
        const val REPORT_WITH_DUMP = "Heap Report with a Heap Dump (Slow)"

        private val logger = LoggerFactory.getLogger(HeapReportOffer::class.java)
    }
}
