package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.xvm.api.ModuleCompiler;
import org.xvm.asm.ModuleRepository;
import org.xvm.compiler.BuildRepository;

import org.xtclang.plugin.runtime.ContentStore;
import org.xtclang.plugin.runtime.LeasePool;

/**
 * The module compilers of a compile-only runtime: for each core ({@link ModulePathSplit}), a pool of members, each a
 * compiler over a core repository of its own with the input modules that its compiles read. A compile leases a member
 * for its whole call, so a member's compiles run one at a time, and the compiles of different members, whose
 * repositories share no object, may run at the same time. A member whose compile threw or hit an internal error is
 * dropped, not reused. Each pool holds its core's private copy, which its members read, until it is closed. A compiler
 * starts no interpreter, so nothing of this sets the runtime's JVM-wide state.
 */
final class EmbeddedCompilers implements AutoCloseable {
    private final Map<String, CorePool> pools = new ConcurrentHashMap<>();
    private final int poolSize;
    private volatile boolean closed;

    /**
     * @param poolSize the most members of one core's pool
     */
    EmbeddedCompilers(final int poolSize) {
        this.poolSize = poolSize;
    }

    /**
     * A compiler and the library modules of its inputs, which only the compile that leases it uses.
     */
    record Member(ModuleCompiler compiler, LibraryModules inputs) {
    }

    /**
     * A core's pool, and the hold on the core's private copy, which its members read, released when the pool is closed.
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
     * A member leased for one compile, given back by {@link #close()}, or dropped if the compile failed.
     */
    static final class Lease implements AutoCloseable {
        private final LeasePool<Member> pool;
        private final Member member;
        private boolean failed;

        private Lease(final LeasePool<Member> pool, final Member member) {
            this.pool = pool;
            this.member = member;
        }

        ModuleCompiler compiler() {
            return member.compiler();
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
         * Says that the compile failed, as by an exception or an internal error, so that the member is dropped instead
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
        // a compiler holds nothing to close: a dropped one is collected once its compile in progress, if any, is done,
        // which holds the core's copy itself
        final CorePool core = pools.computeIfAbsent(split.key(), key -> new CorePool(new LeasePool<>(poolSize,
            () -> newMember(split.core()), member -> {}), copy.retain()));
        return new Lease(core.pool(), core.pool().acquire());
    }

    private static Member newMember(final List<File> core) {
        // without core entries, as ecstasy's and mack's own compile has, the core is empty, as the command line's
        return new Member(core.isEmpty() ? new ModuleCompiler(new BuildRepository()) : ModuleCompiler.forModulePath(core),
            new LibraryModules());
    }

    /**
     * @return how many times the members' compiles took an input module that an earlier compile had read
     */
    int inputReuses() {
        return members().stream().mapToInt(member -> member.inputs().reuses()).sum();
    }

    /**
     * @return the compilers made so far, and not dropped
     */
    List<ModuleCompiler> moduleCompilers() {
        return members().stream().map(Member::compiler).toList();
    }

    private List<Member> members() {
        return pools.values().stream().flatMap(core -> core.pool().members().stream()).toList();
    }

    /**
     * Drops every compiler, so that a later compile makes a new one: what the compilers loaded is released once their
     * compiles in progress, if any, are done, and this stays open.
     *
     * @return how many compilers were dropped
     */
    int release() {
        final var released = List.copyOf(pools.values());
        pools.values().removeAll(released);
        return released.stream().mapToInt(CorePool::closeAll).sum();
    }

    /**
     * Drops every compiler, as {@link #release()} does, and closes this.
     */
    @Override
    public void close() {
        closed = true;
        release();
    }
}
