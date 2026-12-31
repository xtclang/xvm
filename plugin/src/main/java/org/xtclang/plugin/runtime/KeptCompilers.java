package org.xtclang.plugin.runtime;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import org.gradle.api.logging.Logging;

/**
 * The compilers that stay between builds, each a process ({@link CompilerProcess}), unless
 * {@code embeddedKeepBetweenBuilds} is off.
 *
 * <p>At most {@link EmbeddedCompilerSettings#MAX_PROCESSES} run at a time: a lease for another key closes the unused one
 * that was used least recently, or waits. Compiles whose compiler has the same key share one, also those of builds that
 * are nested in one another. The end of a build keeps the most recently used processes up to its configured limit and
 * closes the others that no compile uses. One that no compile has used for a while is closed too, and so is one in
 * which a compile failed with an exception or an internal error of the compiler, as a class whose static initializer
 * failed stays failed for as long as its process runs. This closes a compiler only once no compile uses it. A process
 * can also end by itself, or be ended by a cancelled compile that does not stop, which fails the other compiles in it;
 * the next lease then makes another.
 *
 * <p>Gradle keeps a plugin's class loader for as long as builds in the daemon use the same plugin, and this belongs to
 * the class loader: two versions of the plugin in one daemon have separate pools.
 *
 * @param <C> the type of the compilers
 */
final class KeptCompilers<C extends KeptCompilers.Kept> {
    /**
     * How long an unused process stays, holding its heap.
     */
    static final Duration IDLE = Duration.ofMinutes(15);

    private static final KeptCompilers<CompilerProcess> PROCESSES = new KeptCompilers<>(KeptCompilers::expire);

    private static Runnable expire(final Runnable drop) {
        final var timer = new CompletableFuture<Void>();
        timer.completeOnTimeout(null, IDLE.toMillis(), TimeUnit.MILLISECONDS).thenRunAsync(() -> {
            try {
                drop.run();
            } catch (final RuntimeException | Error e) {
                // no build waits for it, or logs it
                Logging.getLogger(KeptCompilers.class).debug("[plugin] [EMBEDDED] Cannot end an unused compiler process", e);
            }
        });
        return () -> timer.cancel(false);
    }

    // the one used last is the last
    private final LinkedHashMap<Object, Entry<C>> entries = new LinkedHashMap<>(4, 0.75f, true);
    private final Set<Object> starting = new HashSet<>();
    // Processes removed from the map by a nested build still occupy a slot until their last lease ends.
    private int draining;
    private final Function<Runnable, Runnable> afterIdle;

    /**
     * @param afterIdle runs what it is given once a compiler may have been unused for long enough, returning a cancellation
     */
    KeptCompilers(final Function<Runnable, Runnable> afterIdle) {
        this.afterIdle = afterIdle;
    }

    /**
     * A compiler that can stay between builds. None of these calls waits for it.
     */
    interface Kept {
        /**
         * @return false if it has ended, or no later compile should use it
         */
        boolean isUsable();

        /**
         * Drops what later builds do not need: the compiles' inputs, and the files of the cores that it no longer holds.
         */
        void trim();

        void close();
    }

    private static final class Entry<C> {
        private final C compiler;
        // how many compiles use it now, and how many have
        private int uses;
        private long leases;
        private boolean dropped;
        private Runnable cancelExpiry = () -> {};

        private Entry(final C compiler) {
            this.compiler = compiler;
        }
    }

    /**
     * The use of a compiler by one compile, until it is closed.
     */
    final class Lease implements AutoCloseable {
        private final Entry<C> entry;

        private Lease(final Entry<C> entry) {
            this.entry = entry;
        }

        C compiler() {
            return entry.compiler;
        }

        @Override
        public void close() {
            release(entry);
        }
    }

    /**
     * @return the compiler processes that this plugin class loader keeps
     */
    static KeptCompilers<CompilerProcess> processes() {
        return PROCESSES;
    }

    /**
     * Leases the compiler of a key to a compile, making it if there is none that can be used.
     *
     * @param key     what makes two compilers differ
     * @param factory makes the compiler
     * @return the lease, which the compile closes when it is done
     * @throws IllegalStateException if interrupted while waiting for a process to end or start
     */
    Lease lease(final Object key, final Supplier<C> factory) {
        synchronized (this) {
            while (true) {
                final Entry<C> entry = entries.get(key);
                if (entry != null) {
                    if (entry.compiler.isUsable()) {
                        if (entry.uses == 0) {
                            entry.cancelExpiry.run();
                            entry.cancelExpiry = () -> {};
                        }
                        return acquire(entry);
                    }
                    drop(entry);
                }
                if (!starting.contains(key) && reserveSlot()) {
                    starting.add(key);
                    break;
                }
                try {
                    wait();
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted waiting for a compiler process", e);
                }
            }
        }
        // Startup can block. Other keys must still be able to acquire and release their compilers.
        try {
            final var created = new Entry<>(factory.get());
            synchronized (this) {
                entries.put(key, created);
                return acquire(created);
            }
        } finally {
            synchronized (this) {
                starting.remove(key);
                notifyAll();
            }
        }
    }

    private boolean reserveSlot() {
        if (entries.size() + starting.size() + draining < EmbeddedCompilerSettings.MAX_PROCESSES) {
            return true;
        }
        final var idle = entries.values().stream().filter(entry -> entry.uses == 0).findFirst();
        idle.ifPresent(this::drop);
        return idle.isPresent();
    }

    private Lease acquire(final Entry<C> entry) {
        entry.uses++;
        entry.leases++;
        return new Lease(entry);
    }

    private synchronized void release(final Entry<C> entry) {
        entry.uses--;
        notifyAll();
        if (entry.dropped) {
            if (entry.uses == 0) {
                draining--;
                entry.compiler.close();
            }
        } else if (!entry.compiler.isUsable()) {
            drop(entry);
        } else if (entry.uses == 0) {
            final long last = entry.leases;
            entry.cancelExpiry = afterIdle.apply(() -> dropUnused(entry, last));
        }
    }

    // under the lock that a compile leases with, so that no compile gets a compiler that this closes
    private synchronized void dropUnused(final Entry<C> entry, final long last) {
        if (entry.leases == last && !entry.dropped) {
            drop(entry);
        }
    }

    // closed now, or by the last compile that uses it
    private void drop(final Entry<C> entry) {
        entries.values().remove(entry);
        entry.dropped = true;
        entry.cancelExpiry.run();
        notifyAll();
        if (entry.uses == 0) {
            entry.compiler.close();
        } else {
            draining++;
        }
    }

    /**
     * Ends a build: drops the unused compilers used least recently, beyond the retention limit, and trims the others. One
     * that a compile of an enclosing build uses is left to that build's end, and counts against the limit.
     *
     * @param limit how many to keep
     * @param trim  whether to trim them
     * @return how many are left
     */
    synchronized int endBuild(final int limit, final boolean trim) {
        entries.values().stream()
            .filter(entry -> entry.uses == 0)
            .limit(Math.max(0, entries.size() - limit))
            .toList()
            .forEach(this::drop);
        if (trim) {
            entries.values().stream()
                .filter(entry -> entry.uses == 0)
                .forEach(entry -> entry.compiler.trim());
        }
        return entries.size();
    }

    /**
     * @return the compilers by their keys, for tests
     */
    synchronized Map<Object, C> compilers() {
        final var compilers = new LinkedHashMap<Object, C>();
        entries.forEach((key, entry) -> compilers.put(key, entry.compiler));
        return compilers;
    }
}
