package org.xtclang.plugin.runtime.impl;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.jetbrains.annotations.NotNull;

import org.xvm.api.ModuleCompiler;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.ModuleRepository;
import org.xvm.compiler.BuildRepository;

import org.xtclang.plugin.runtime.LeasePool;

/**
 * The module compilers of a runtime: for each core ({@link ModulePathSplit}), a pool of members, each a
 * compiler over a core repository of its own with the input modules that its compiles read. A compile leases a member
 * for its whole call, so a member's compiles run one at a time, and the compiles of different members, whose
 * repositories share no object, may run at the same time. A member whose compile threw or hit an internal error is
 * dropped, not reused. A compiler starts no interpreter, so nothing of this sets the runtime's JVM-wide state.
 */
final class EmbeddedCompilers implements AutoCloseable {
    // guarded by itself; the pool leased from last is the last
    private final LinkedHashMap<String, LeasePool<Member>> pools = new LinkedHashMap<>(4, 0.75f, true);
    private static final int MAX_POOLS = 4;
    private final Set<String> retired = new HashSet<>();
    private final int poolSize;
    private volatile boolean closed;
    // whether a compile threw or hit an internal error
    private volatile boolean failed;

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
     * A member leased for one compile, given back by {@link #close()}, or dropped if the compile failed.
     */
    final class Lease implements AutoCloseable {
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
            EmbeddedCompilers.this.failed();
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
     * @return the lease, which the compile closes when it is done
     * @throws InterruptedException if interrupted while waiting
     */
    Lease lease(final ModulePathSplit split) throws InterruptedException {
        if (closed) {
            throw new IllegalStateException("The embedded compilers are closed");
        }
        // a compiler holds nothing to close: a dropped one is collected once its compile in progress, if any, is done
        final LeasePool<Member> pool;
        synchronized (pools) {
            final List<File> core = split.core();
            pool = pools.computeIfAbsent(split.key(), _ -> new LeasePool<>(poolSize, () -> newMember(core), _ -> {}));
            retired.remove(split.key());
            if (pools.size() > MAX_POOLS) {
                // In-flight leases keep their own references. Only delete the copies at a quiescent build boundary.
                retired.add(pools.pollFirstEntry().getKey());
            }
        }
        return new Lease(pool, pool.acquire());
    }

    void invalidate(final String key) {
        synchronized (pools) {
            pools.remove(key);
        }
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
        return pools().stream().flatMap(pool -> pool.members().stream()).toList();
    }

    private List<LeasePool<Member>> pools() {
        synchronized (pools) {
            return List.copyOf(pools.values());
        }
    }

    /**
     * Says that a compile threw or hit an internal error, which may have left a class of this runtime's loader that can
     * never be initialized.
     */
    void failed() {
        failed = true;
    }

    /**
     * @return true if a compile threw or hit an internal error
     */
    boolean hasFailed() {
        return failed;
    }

    /**
     * Ends a build for compilers kept for later builds: keeps the pools of the cores most recently leased from, up to a
     * bound, each with its one member given back last, which forgets its inputs, and drops every other compiler. A
     * compile in progress keeps the compiler that it leased until it is done.
     *
     * @param maxCores the most cores to keep
     * @return the keys of the cores that were dropped ({@link ModulePathSplit#key})
     */
    List<String> trim(final int maxCores) {
        final List<String> dropped = new ArrayList<>();
        synchronized (pools) {
            dropped.addAll(retired);
            retired.clear();
            while (pools.size() > maxCores) {
                final var oldest = pools.pollFirstEntry();
                oldest.getValue().closeAll();
                dropped.add(oldest.getKey());
            }
        }
        pools().forEach(pool ->
            pool.trimToOne(member -> new Member(member.compiler(), new LibraryModules(), member.errs())));
        return dropped;
    }

    /**
     * Drops every compiler: what the compilers loaded is released once their compiles in progress, if any, are done.
     */
    @Override
    public void close() {
        closed = true;
        final var dropped = pools();
        synchronized (pools) {
            pools.clear();
        }
        dropped.forEach(LeasePool::closeAll);
    }
}
