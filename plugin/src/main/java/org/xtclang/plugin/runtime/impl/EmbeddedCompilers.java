package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.jetbrains.annotations.NotNull;

import org.xvm.api.ModuleCompiler;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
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
     *
     * @param errs what the core's repository reported, such as a module file that cannot be read. It reads a file once,
     *             for whichever compile needs it first, but every compile with the member has the problem
     */
    record Member(ModuleCompiler compiler, LibraryModules inputs, ErrorList errs) {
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
         * @param errs    the listener that a module file that cannot be read is reported to
         * @param log     hears of each module file whether it was read or reused
         * @return the compile's input repository, over the member's library modules; null if there are no entries
         */
        ModuleRepository inputRepository(final List<File> entries, final @NotNull ErrorListener errs,
                final Consumer<String> log) {
            return member.inputs().inputRepository(entries, errs, log);
        }

        /**
         * @return what the core's repository has reported so far, for this compile or an earlier one
         */
        List<ErrorInfo> coreErrors() {
            return List.copyOf(member.errs().getErrors());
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
            () -> newMember(split.core()), _ -> {}), copy.retain()));
        return new Lease(core.pool(), core.pool().acquire());
    }

    private static Member newMember(final List<File> core) {
        // without core entries, as ecstasy's and mack's own compile has, the core is empty, as the command line's
        final var errs = new ErrorList(ErrorList.UNLIMITED);
        return new Member(
            core.isEmpty() ? new ModuleCompiler(new BuildRepository()) : ModuleCompiler.forModulePath(core, errs),
            new LibraryModules(), errs);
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
     * Drops every compiler: what the compilers loaded is released once their compiles in progress, if any, are done.
     */
    @Override
    public void close() {
        closed = true;
        final var dropped = List.copyOf(pools.values());
        pools.values().removeAll(dropped);
        dropped.forEach(CorePool::closeAll);
    }
}
