package org.xtclang.idea.run

import java.util.concurrent.CompletableFuture

/**
 * [start]'s requests, one at a time. A request asked while one is in flight gets the one that starts after it ends, and
 * every request asked meanwhile shares that one: a burst of asks makes two requests, and each answer comes from a request
 * that started after its ask.
 */
internal class OneAfterAnother<T>(
    private val start: () -> CompletableFuture<T>,
) {
    private val lock = Any()

    /** The request in flight, if one is. */
    private var running: CompletableFuture<T>? = null

    /** The answer of the request that starts once the one in flight ends, which the asks since it started share. */
    private var queued: CompletableFuture<T>? = null

    fun ask(): CompletableFuture<T> =
        synchronized(lock) {
            queued ?: running?.let { CompletableFuture<T>().also { queued = it } } ?: launch()
        }

    /** Under the lock: starts a request, which, as it ends, starts the queued one. */
    private fun launch(): CompletableFuture<T> =
        start().also { started ->
            running = started
            started.whenComplete { _, _ -> ended(started) }
        }

    private fun ended(request: CompletableFuture<T>) {
        val (next, answer) =
            synchronized(lock) {
                if (running !== request) return
                running = null
                val answer = queued ?: return
                queued = null
                launch() to answer
            }
        next.whenComplete { value, failure -> if (failure == null) answer.complete(value) else answer.completeExceptionally(failure) }
    }
}
