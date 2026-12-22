package org.xvm.lsp.server

import java.util.concurrent.CompletableFuture

/**
 * Requests of one key that come while a computation of that key is pending share it ([share]): each has its answer as
 * a future of its own, which it may cancel while others still wait, and the computation is canceled once none does. A
 * client that pulls a document's diagnostics again and again while the server is busy, as LSP4IJ does without canceling
 * the pulls it sent before, then has one report computed for all of them, not one for each.
 */
internal class SharedComputations<K : Any, T> {
    /** The pending computation of each key. Its lock is never held as a computation starts, or as one ends. */
    private val pending = mutableMapOf<K, Computation<T>>()

    /** Under [pending]'s lock: the future that [started] a computation, and how many requests are [waiting] for it. */
    private class Computation<T> {
        /** What the requests wait for, which completes as the computation does. */
        val result = CompletableFuture<T>()
        var started: CompletableFuture<T>? = null
        var waiting = 0
    }

    /** A request's own [answer], and whether it [joined] a computation that was pending, which another request started. */
    class Shared<R>(
        val answer: CompletableFuture<R>,
        val joined: Boolean,
    )

    /**
     * The answer of a request of [key], which [answer] makes of the result of the computation of the key that is
     * pending, or else of the one that [start] starts. Its cancellation, as the client's, cancels the computation only
     * when no other request waits for it.
     */
    fun <R> share(
        key: K,
        start: () -> CompletableFuture<T>,
        answer: (T) -> R,
    ): Shared<R> {
        val (computation, joined) =
            synchronized(pending) {
                val current = pending[key]
                val computation = current ?: Computation<T>().also { pending[key] = it }
                computation.waiting++
                computation to (current != null)
            }
        if (!joined) {
            val started =
                try {
                    start()
                } catch (failure: Throwable) {
                    CompletableFuture.failedFuture(failure)
                }
            synchronized(pending) { computation.started = started }
            started.whenComplete { value, failure ->
                // a request that comes from now on starts another, of what has changed since, if anything did
                synchronized(pending) { pending.remove(key, computation) }
                if (failure == null) computation.result.complete(value) else computation.result.completeExceptionally(failure)
            }
        }
        val own = CompletableFuture<R>()
        computation.result.whenComplete { value, failure ->
            if (failure != null) {
                own.completeExceptionally(failure)
            } else {
                try {
                    own.complete(answer(value))
                } catch (e: Exception) {
                    own.completeExceptionally(e)
                }
            }
        }
        own.whenComplete { _, _ ->
            if (!own.isCancelled) return@whenComplete
            synchronized(pending) {
                if (--computation.waiting > 0) null else computation.started.also { pending.remove(key, computation) }
            }?.cancel(false)
        }
        return Shared(own, joined)
    }
}
