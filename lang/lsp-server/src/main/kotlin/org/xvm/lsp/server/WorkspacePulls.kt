package org.xvm.lsp.server

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Paces a client's pulls of the workspace's diagnostics. A client pulls again as soon as the server answers, as the
 * protocol has it do of a server that answers at once: LSP4IJ a second after each answer, VS Code's client two seconds
 * after. Each answer reads every source of the graph again, which in the XDK's sixty-odd modules keeps the compiler's
 * worker busy for half a second, so an idle editor kept it busy a third of the time. A pull from a client that already
 * holds the reports ([hold]'s known), with no change of the diagnostics since the last answer ([changed]), now waits
 * for a change, or until [interval] nanoseconds have passed since that answer: only a pull reads the sources again,
 * which finds a change that no watcher reported. Any other pull starts at once.
 */
internal class WorkspacePulls(
    private val interval: Long,
    private val clock: () -> Long = System::nanoTime,
) {
    private val lock = Any()

    /** Under lock: how many times the diagnostics changed. */
    private var changes = 0L

    /** Under lock: the [changes] as the last answered pull started, and when it was answered; null before an answer. */
    private var answered: Pair<Long, Long>? = null

    /** Under lock: the pulls that wait. */
    private val waiting = mutableSetOf<CompletableFuture<Unit>>()

    /** The changes so far, as a pull starts, which its answer records ([answered]). */
    fun start(): Long = synchronized(lock) { changes }

    /** Records the answer of a pull that started at [start]. */
    fun answered(start: Long) {
        synchronized(lock) { answered = start to clock() }
    }

    /** The diagnostics changed: a pull that waits starts now, and the next one does not wait. */
    fun changed() {
        val released =
            synchronized(lock) {
                changes++
                waiting.toList().also { waiting.clear() }
            }
        // never as the caller holds its lock: the pull starts on the completing thread
        released.forEach { it.completeAsync { } }
    }

    /**
     * When a pull may start: at once, unless the client [known]s reports already and nothing changed since the last
     * answer, before [interval] has passed since it. A pull that the client cancels cancels the returned future.
     */
    fun hold(known: Boolean): CompletableFuture<Unit> =
        synchronized(lock) {
            val (start, at) = answered ?: return NOW
            val left = interval - (clock() - at)
            if (!known || start != changes || left <= 0) return NOW
            CompletableFuture<Unit>().completeOnTimeout(Unit, left, TimeUnit.NANOSECONDS).also { held ->
                waiting += held
                held.whenComplete { _, _ -> synchronized(lock) { waiting -= held } }
            }
        }

    /** How many pulls wait, for tests. */
    internal val held: Int
        get() = synchronized(lock) { waiting.size }

    private companion object {
        val NOW: CompletableFuture<Unit> = CompletableFuture.completedFuture(Unit)
    }
}
