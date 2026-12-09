package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.xvm.api.EmbeddingSupport;
import org.xvm.asm.ModuleRepository;
import org.xvm.compiler.BuildRepository;

import org.xtclang.plugin.runtime.ContentStore;
import org.xtclang.plugin.runtime.LeasePool;

/**
 * The embedding instances of a compile-only runtime: for each core ({@link ModulePathSplit}), a pool of members, each
 * an instance over a core repository of its own with the input modules that its compiles read. A compile leases a
 * member for its whole call, so a member's compiles run one at a time, and the compiles of different members, whose
 * repositories share no object, may run at the same time. A member whose compile threw or hit an internal error is
 * closed, not reused. Each pool holds its core's private copy, which its members read, until it is closed. No instance
 * runs a program, so none starts an interpreter, and nothing of this sets the runtime's JVM-wide state.
 */
final class EmbeddedCompilers implements AutoCloseable {
    private final Map<String, CorePool> pools = new ConcurrentHashMap<>();
    // when each core's pool was leased last, by the count of leases
    private final Map<String, Long> lastLeases = new ConcurrentHashMap<>();
    private final AtomicLong leases = new AtomicLong();
    private final int poolSize;
    private volatile boolean closed;

    /**
     * @param poolSize the most members of one core's pool
     */
    EmbeddedCompilers(final int poolSize) {
        this.poolSize = poolSize;
    }

    /**
     * An instance and the library modules of its inputs, which only the compile that leases it uses.
     */
    record Member(EmbeddingSupport support, LibraryModules inputs) {
    }

    /**
     * A core's pool, and the hold on the core's private copy, which its members read, released when they are closed.
     */
    private record CorePool(LeasePool<Member> pool, ContentStore.Hold copy) {
        int closeAll() {
            try {
                return pool.closeAll();
            } finally {
                copy.close();
            }
        }
    }

    /**
     * A member leased for one compile, given back by {@link #close()}, or closed if the compile failed.
     */
    static final class Lease implements AutoCloseable {
        private final LeasePool<Member> pool;
        private final Member member;
        private boolean failed;

        private Lease(final LeasePool<Member> pool, final Member member) {
            this.pool = pool;
            this.member = member;
        }

        EmbeddingSupport support() {
            return member.support();
        }

        LibraryModules inputs() {
            return member.inputs();
        }

        /**
         * @param entries the compile's input entries
         * @return the compile's input repository, over the member's library modules; null if there are no entries
         */
        ModuleRepository inputRepository(final List<File> entries) {
            return member.inputs().inputRepository(entries);
        }

        /**
         * Says that the compile failed, as by an exception or an internal error, so that the member is closed instead
         * of given back: a failure can leave state behind in the modules that the member's repositories hold, such as
         * the recursion depth that copies of a type share, which would fail its later compiles.
         */
        void failed() {
            failed = true;
        }

        @Override
        public void close() {
            if (failed) {
                pool.discard(member);
            } else {
                pool.release(member);
            }
        }
    }

    /**
     * Leases a member of the pool for a compile's core, waiting while every member is leased and the pool is full.
     *
     * @param split the compile's module path, split, its core in its private copy
     * @param copy  the compile's hold on the copy, which a new pool retains for as long as it lives
     * @return the lease, which the compile closes when it is done
     * @throws InterruptedException if interrupted while waiting
     */
    Lease lease(final ModulePathSplit split, final ContentStore.Hold copy) throws InterruptedException {
        if (closed) {
            throw new IllegalStateException("The embedded compilers are closed");
        }
        final var core = pools.computeIfAbsent(split.key(), key -> new CorePool(new LeasePool<>(poolSize,
            () -> newMember(split.core()), member -> member.support().close()), copy.retain()));
        lastLeases.put(split.key(), leases.incrementAndGet());
        return new Lease(core.pool(), core.pool().acquire());
    }

    private static Member newMember(final List<File> core) {
        // without core entries, as ecstasy's and mack's own compile has, the core is empty, as the command line's
        return new Member(core.isEmpty() ? new EmbeddingSupport(new BuildRepository()) : EmbeddingSupport.forModulePath(core),
            new LibraryModules());
    }

    /**
     * @return how many times the members' compiles took an input module that an earlier compile had read
     */
    int inputReuses() {
        return members().stream().mapToInt(member -> member.inputs().reuses()).sum();
    }

    /**
     * @return the instances made so far, and not closed
     */
    List<EmbeddingSupport> instances() {
        return members().stream().map(Member::support).toList();
    }

    private List<Member> members() {
        return pools.values().stream().flatMap(core -> core.pool().members().stream()).toList();
    }

    /**
     * Closes every instance, each of which waits for a compile in progress on it, and forgets it, so that a later
     * compile makes a new one: what the instances loaded is released, and this stays open.
     *
     * @return how many instances were closed
     */
    int release() {
        final var released = List.copyOf(pools.values());
        pools.values().removeAll(released);
        return released.stream().mapToInt(CorePool::closeAll).sum();
    }

    /**
     * Ends a build for instances kept for later builds: keeps the pools of the cores most recently leased, up to a
     * bound, each with its one member given back last, which forgets its inputs, and closes every other instance. No
     * compile is in progress then.
     *
     * @param maxCores the most cores to keep
     * @return how many instances were closed
     */
    int trim(final int maxCores) {
        final var byRecency = pools.keySet().stream()
            .sorted((a, b) -> Long.compare(lastLeases.getOrDefault(b, 0L), lastLeases.getOrDefault(a, 0L)))
            .toList();
        int closed = 0;
        for (int i = 0; i < byRecency.size(); i++) {
            final var key = byRecency.get(i);
            if (i < maxCores) {
                closed += pools.get(key).pool().trimToOne(member -> new Member(member.support(), new LibraryModules()));
            } else {
                lastLeases.remove(key);
                closed += pools.remove(key).closeAll();
            }
        }
        return closed;
    }

    /**
     * @return the number of cores with a pool
     */
    int cores() {
        return pools.size();
    }

    /**
     * Closes every instance, as {@link #release()} does, and then this.
     */
    @Override
    public void close() {
        closed = true;
        release();
    }
}
