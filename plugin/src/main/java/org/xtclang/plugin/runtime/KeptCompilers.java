package org.xtclang.plugin.runtime;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The compilers that stay between builds, each a process ({@link CompilerProcess}), when {@code embeddedKeepBetweenBuilds}
 * asks for it.
 *
 * <p>Compiles whose compiler has the same key share one, also those of builds that are nested in one another. The end of
 * a build leaves the one used last, and closes the others, so a changed javatools takes the place of the one before it.
 * One that no compile has used for a while is closed too, and so is one in which a compile failed with an exception or an
 * internal error of the compiler, as a class whose static initializer failed stays failed for as long as its process
 * runs. This closes a compiler only once no compile uses it. A process can also end by itself, or be ended by a cancelled
 * compile that does not stop, which fails the other compiles in it; the next lease then makes another.
 *
 * <p>Gradle keeps a plugin's class loader for as long as builds in the daemon use the same plugin, and this belongs to
 * the class loader: two versions of the plugin in one daemon keep a process each.
 *
 * @param <C> the type of the compilers
 */
final class KeptCompilers<C extends KeptCompilers.Kept> {
    /**
     * How long an unused process stays, holding its heap.
     */
    static final Duration IDLE = Duration.ofMinutes(15);
    static final int MAX_COMPILERS = 1;
    static final int MAX_CORES = 4;

    private static final KeptCompilers<CompilerProcess> PROCESSES = new KeptCompilers<>(
        CompletableFuture.delayedExecutor(IDLE.toMillis(), TimeUnit.MILLISECONDS));

    // the one used last is the last
    private final LinkedHashMap<Object, Entry<C>> entries = new LinkedHashMap<>(4, 0.75f, true);
    private final Executor afterIdle;

    /**
     * @param afterIdle runs what it is given once a compiler may have been unused for long enough
     */
    KeptCompilers(final Executor afterIdle) {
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
         * Drops what later builds do not need: all but the cores used last, and the compiles' inputs.
         *
         * @param maxCores the most cores to keep
         */
        void trim(int maxCores);

        void close();
    }

    private static final class Entry<C> {
        private final C compiler;
        // how many compiles use it now, and how many have
        private int uses;
        private long leases;
        private boolean dropped;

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
     */
    synchronized Lease lease(final Object key, final Supplier<C> factory) {
        Entry<C> entry = entries.get(key);
        if (entry != null && !entry.compiler.isUsable()) {
            drop(entry);
            entry = null;
        }
        if (entry == null) {
            entry = new Entry<>(factory.get());
            entries.put(key, entry);
        }
        entry.uses++;
        entry.leases++;
        return new Lease(entry);
    }

    private synchronized void release(final Entry<C> entry) {
        entry.uses--;
        if (entry.dropped) {
            if (entry.uses == 0) {
                entry.compiler.close();
            }
        } else if (!entry.compiler.isUsable()) {
            drop(entry);
        } else if (entry.uses == 0) {
            final long last = entry.leases;
            afterIdle.execute(() -> dropUnused(entry, last));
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
        if (entry.uses == 0) {
            entry.compiler.close();
        }
    }

    /**
     * Ends a build: drops the compilers used least recently, beyond {@link #MAX_COMPILERS}, and trims the others. One
     * that a compile of an enclosing build uses is trimmed at that build's end.
     */
    synchronized void endBuild() {
        while (entries.size() > MAX_COMPILERS) {
            drop(entries.firstEntry().getValue());
        }
        entries.values().stream()
            .filter(entry -> entry.uses == 0)
            .forEach(entry -> entry.compiler.trim(MAX_CORES));
    }

    /**
     * Drops every compiler, for tests.
     */
    synchronized void dropAll() {
        while (!entries.isEmpty()) {
            drop(entries.firstEntry().getValue());
        }
    }

    /**
     * @return the compilers by their keys, for tests
     */
    synchronized Map<Object, C> compilers() {
        final Map<Object, C> compilers = new LinkedHashMap<>();
        entries.forEach((key, entry) -> compilers.put(key, entry.compiler));
        return compilers;
    }
}
