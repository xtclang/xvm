package org.xtclang.plugin.runtime;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.management.InstanceAlreadyExistsException;
import javax.management.JMException;
import javax.management.JMX;
import javax.management.MBeanOperationInfo;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import javax.management.modelmbean.InvalidTargetObjectTypeException;
import javax.management.modelmbean.ModelMBeanInfoSupport;
import javax.management.modelmbean.ModelMBeanOperationInfo;
import javax.management.modelmbean.RequiredModelMBean;

import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

/**
 * The compile-only runtimes that EMBEDDED compiles keep between builds when {@code xtcEmbeddedKeepBetweenBuilds} asks
 * for it. None of them ever runs a program, so none holds the interpreter's JVM-wide state, and a loader that has run
 * one is never kept.
 *
 * <p>What is kept, and when it is closed:
 * <ul>
 *   <li>one runtime per javatools content and assertion setting, the content of its classpath with the plugin's code
 *       source, wherever it is, so that projects that each extracted the same XDK share one; a runtime whose javatools
 *       changed, other content at a location where it was, is closed at the end of the build that made the new one;</li>
 *   <li>at the end of each build that asked to keep, the runtimes most recently used, at most {@link #MAX_RUNTIMES},
 *       and in each the cores most recently compiled against, at most {@link #MAX_CORES}, each with one compiler and no
 *       inputs; the rest is closed;</li>
 *   <li>at the end of a build in which no compile of a build service of a plugin class loader asked to keep: what that
 *       loader kept, unless it kept in this build; and what another loader kept, unless that one kept in this build,
 *       but only by a service one of whose compiles ran, which tells it the build: a service none of whose compiles
 *       ran closes only what its own loader claimed before the service was made;</li>
 *   <li>at most one plugin class loader in the daemon keeps runtimes, so the bounds hold for the daemon. The first one
 *       to keep in a build claims the daemon for the build: if another loader kept in an earlier build, what it kept is
 *       closed; if another loader already kept in this build, as two included builds of a composite with plugin class
 *       loaders of their own may, this one's compiles are build-scoped instead, so nothing closes what the other's compiles
 *       use.</li>
 *   <li>a runtime in which a compile ended with an {@link Error} is kept no more: a class whose static initializer failed
 *       stays failed for as long as its loader lives, and would fail every later compile;</li>
 *   <li>a runtime that a compile uses is closed once the compile is done: a build nested in another, which has a start
 *       of its own, takes the enclosing build for an earlier one, and ends what it kept.</li>
 * </ul>
 *
 * <p>The daemon's keeper is registered in a map of JDK objects that every plugin class loader reaches through the
 * platform MBean server: the keeper as a {@link WeakReference}, so that the registration never keeps a plugin class
 * loader alive, and the build in which it last kept. A loader that is collected without its keeper closed leaves its
 * private copies held, some tens of megabytes on disk, until the daemon ends. A build is known by the time Gradle started it, which Gradle
 * gives every compile task of the build, whatever its plugin class loader; nothing counts builds or services, so a
 * service that is never closed holds up no later build. A claim always has it, as it happens in a compile; the end of
 * a build in which no compile of a service ran knows only the service's own loader: it closes what that loader claimed
 * before the service was made, which a sequence of this loader orders. That is an earlier build's, unless Gradle makes
 * the service of an included build only after another one's compile claimed; then this build's is closed, and the next
 * build makes its own. The registration's name has a version: a map of
 * another shape, as from another plugin version, is not used, and this loader keeps its own instead.
 */
final class KeptCompileRuntimes implements AutoCloseable {
    static final int MAX_RUNTIMES = 2;
    static final int MAX_CORES = 4;
    static final String OBJECT_NAME = "org.xtclang.plugin:type=KeptCompileRuntimes,version=1";

    // the daemon's shared state, of JDK types only: a monitor, and the keeper with the build in which it last kept
    private static final String LOCK = "lock";
    private static final String KEEPER = "keeper";
    private static final String KEPT_IN = "keptIn";

    private static final Logger LOG = Logging.getLogger(KeptCompileRuntimes.class);
    /**
     * A build that a service does not know, as one in which none of its compiles ran.
     */
    static final long UNKNOWN = Long.MIN_VALUE;

    private static final KeptCompileRuntimes INSTANCE = new KeptCompileRuntimes();
    // orders the claims of this loader and the making of its build services
    private static final AtomicLong SEQUENCE = new AtomicLong();
    // where JMX is not available: this loader's own, which keeps the bounds for this loader
    private static final Map<String, Object> LOCAL = newShared();
    // whether this loader said that it keeps its own, which it says once
    private static final AtomicBoolean KEEPS_ITS_OWN = new AtomicBoolean();

    // by content and assertion setting, least recently used first
    private final Map<String, KeptRuntime> runtimes = new LinkedHashMap<>(4, 0.75f, true);
    // the content last seen at each classpath location
    private final Map<String, String> contentAt = new HashMap<>();
    // the runtimes whose javatools changed, which the end of the build closes, when no compile uses them
    private final List<KeptRuntime> retired = new ArrayList<>();
    // how many compiles use each runtime now, and the runtimes to close once none does
    private final Map<KeptRuntime, Integer> uses = new IdentityHashMap<>();
    private final Set<KeptRuntime> closing = Collections.newSetFromMap(new IdentityHashMap<>());
    // the builds in which this keeper claimed the daemon, or was refused it, under the shared monitor
    private volatile long claimedIn = UNKNOWN;
    private volatile long refusedIn = UNKNOWN;
    // when, in this loader's sequence, this keeper last claimed
    private volatile long claimedAt = -1;

    /**
     * A runtime that can be kept: closed when it is kept no more, and trimmed at the end of each build.
     */
    interface KeptRuntime extends DirectRuntimeBuildService.IsolatedRuntime {
        /**
         * Ends a build: keeps at most the given number of cores, each with one compiler and no inputs.
         *
         * @param maxCores the most cores to keep
         * @return how many compilers were dropped
         */
        int endBuild(int maxCores);
    }

    /**
     * @return the runtimes that this plugin class loader keeps
     */
    static KeptCompileRuntimes instance() {
        return INSTANCE;
    }

    /**
     * Claims the daemon's keeper for a build, once per build: if another plugin class loader's keeper kept in an
     * earlier build, what it kept is closed; if it kept in this build, this one is refused for the build.
     *
     * @param server the MBean server
     * @param build  the build: the time Gradle started it
     * @return true if this keeps for the build; false if its compiles are build-scoped
     */
    boolean claim(final MBeanServer server, final long build) {
        if (claimedIn == build) {
            return true;
        }
        if (refusedIn == build) {
            return false;
        }
        final Map<String, Object> shared = shared(server);
        synchronized (shared.get(LOCK)) {
            final var keptIn = (AtomicLong) shared.get(KEPT_IN);
            final AutoCloseable keeper = keeper(shared);
            if (keeper != null && keeper != this) {
                if (keptIn.get() == build) {
                    refusedIn = build;
                    LOG.lifecycle("[plugin] [EMBEDDED] Another plugin class loader keeps compile-only runtimes in" +
                        " this build; this one's compiles are build-scoped");
                    return false;
                }
                closeOther(keeper);
            }
            shared.put(KEEPER, new WeakReference<AutoCloseable>(this));
            keptIn.set(build);
            claimedIn = build;
            claimedAt = nextSequence();
            return true;
        }
    }

    /**
     * @return the next in this loader's sequence, which orders its claims and the making of its build services
     */
    static long nextSequence() {
        return SEQUENCE.incrementAndGet();
    }

    /**
     * Ends a build in which no compile of a build service of this plugin class loader asked to keep: closes what this
     * loader kept, unless it kept in this build, and what the daemon's keeper of another loader kept, unless that one
     * kept in this build. A service that does not know the build, none of its compiles having run, closes only what
     * this loader claimed before the service was made, so in an earlier build.
     *
     * @param server the MBean server
     * @param build  the build: the time Gradle started it; {@link #UNKNOWN} if the service does not know it
     * @param since  when, in this loader's sequence, the service was made
     * @return how many runtimes were closed
     */
    int endBuildWithoutKeeping(final MBeanServer server, final long build, final long since) {
        final Map<String, Object> shared = isRegistered(server) ? shared(server) : LOCAL;
        synchronized (shared.get(LOCK)) {
            final long keptIn = ((AtomicLong) shared.get(KEPT_IN)).get();
            final AutoCloseable keeper = keeper(shared);
            int closed = 0;
            if (build != UNKNOWN && keeper != null && keeper != this && keptIn != build) {
                shared.remove(KEEPER);
                closed += closeOther(keeper);
            }
            if (build != UNKNOWN ? claimedIn != build : claimedAt < since) {
                if (keeper == this) {
                    shared.remove(KEEPER);
                }
                closed += closeAll();
            }
            return closed;
        }
    }

    private static int closeOther(final AutoCloseable keeper) {
        if (keeper instanceof KeptCompileRuntimes own) {
            return own.closeAll();
        }
        try {
            // another plugin class loader's, whose class is not this one
            keeper.close();
            LOG.info("[plugin] [EMBEDDED] Closed the compile-only runtimes kept by another plugin class loader");
            return 1;
        } catch (final Exception e) {
            LOG.warn("[plugin] [EMBEDDED] Cannot close the compile-only runtimes that another plugin class loader kept",
                e);
            return 0;
        }
    }

    // whether a loader of the daemon ever kept: a build that keeps nothing registers nothing
    private static boolean isRegistered(final MBeanServer server) {
        try {
            return server.isRegistered(new ObjectName(OBJECT_NAME));
        } catch (final JMException | RuntimeException e) {
            LOG.debug("[plugin] [EMBEDDED] Cannot look up the daemon's kept compile-only runtimes", e);
            return false;
        }
    }

    private static AutoCloseable keeper(final Map<String, Object> shared) {
        return shared.get(KEEPER) instanceof WeakReference<?> reference && reference.get() instanceof AutoCloseable keeper
            ? keeper
            : null;
    }

    /**
     * @return the daemon's shared state, registered under {@link #OBJECT_NAME} by the first plugin class loader that
     *         needs it, as a JDK model MBean over an {@link AtomicReference}; this loader's own if JMX fails, or if
     *         what is registered there is not of the shape that this class reads
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> shared(final MBeanServer server) {
        try {
            final var name = new ObjectName(OBJECT_NAME);
            if (!server.isRegistered(name)) {
                try {
                    register(server, name, newShared());
                } catch (final InstanceAlreadyExistsException e) {
                    // another plugin class loader registered it first
                }
            }
            // the model MBean's get operation answers the Supplier's get(), through a proxy that only this loader holds
            if (JMX.newMBeanProxy(server, name, Supplier.class).get() instanceof Map<?, ?> shared
                    && shared.get(LOCK) != null && shared.get(KEPT_IN) instanceof AtomicLong
                    && (shared.get(KEEPER) == null || shared.get(KEEPER) instanceof WeakReference<?>)) {
                return (Map<String, Object>) shared;
            }
            if (KEEPS_ITS_OWN.compareAndSet(false, true)) {
                LOG.warn("[plugin] [EMBEDDED] The daemon's kept compile-only runtimes are registered in another" +
                    " shape; this plugin class loader keeps its own");
            }
            return LOCAL;
        } catch (final JMException | InvalidTargetObjectTypeException | RuntimeException e) {
            if (KEEPS_ITS_OWN.compareAndSet(false, true)) {
                LOG.warn("[plugin] [EMBEDDED] Cannot reach the daemon's kept compile-only runtimes; this plugin class" +
                    " loader keeps its own", e);
            }
            return LOCAL;
        }
    }

    /**
     * Registers a shared state, as {@link #shared} does the first time; for tests, one of another shape.
     *
     * <p>It is a JDK model MBean over an {@link AtomicReference}, so that the registration, which lasts as long as the
     * daemon, holds only JDK objects, and no class of this plugin, whose class loader it would then hold for as long.
     */
    static void register(final MBeanServer server, final ObjectName name, final Map<String, Object> shared)
            throws JMException, InvalidTargetObjectTypeException {
        final var get = new ModelMBeanOperationInfo("get", "the daemon's shared state", null, Object.class.getName(),
            MBeanOperationInfo.INFO);
        final var info = new ModelMBeanInfoSupport(AtomicReference.class.getName(),
            "the XTC plugin's kept compile-only runtimes", null, null, new ModelMBeanOperationInfo[] {get}, null);
        final var mbean = new RequiredModelMBean(info);
        mbean.setManagedResource(new AtomicReference<>(shared), "ObjectReference");
        server.registerMBean(mbean, name);
    }

    private static Map<String, Object> newShared() {
        final Map<String, Object> shared = new ConcurrentHashMap<>();
        shared.put(LOCK, new Object());
        shared.put(KEPT_IN, new AtomicLong(UNKNOWN));
        return shared;
    }

    /**
     * Returns the kept runtime for a fingerprint's content and an assertion setting, or makes one, if this keeps for
     * the build ({@link #claim}). The compile that asks uses it until it calls {@link #done}, and until then nothing
     * closes it, not even a build nested in this one, which Gradle starts at a time of its own. A kept runtime whose javatools changed, other content at one of its locations, is
     * retired, and the end of the build closes it.
     *
     * @param server           the MBean server
     * @param build            the build: the time Gradle started it
     * @param fingerprint      the javatools fingerprint
     * @param enableAssertions whether the runtime's compiles run with assertions enabled
     * @param factory          makes the runtime
     * @return the runtime; empty if another plugin class loader keeps in this build
     */
    Optional<KeptRuntime> getOrCreate(final MBeanServer server, final long build,
            final DirectRuntimeFingerprint fingerprint, final boolean enableAssertions,
            final Supplier<KeptRuntime> factory) {
        while (claim(server, build)) {
            synchronized (this) {
                // the end of another build may have closed all, and given up the claim, since
                if (claimedIn == build) {
                    final KeptRuntime runtime = getOrCreateHere(fingerprint, enableAssertions, factory);
                    uses.merge(runtime, 1, Integer::sum);
                    return Optional.of(runtime);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Says that a compile that {@link #getOrCreate} gave a runtime is done with it. The last one closes the runtime, if
     * it was to be closed meanwhile.
     *
     * @param runtime the runtime
     */
    synchronized void done(final KeptRuntime runtime) {
        if (uses.computeIfPresent(runtime, (_, count) -> count == 1 ? null : count - 1) == null && closing.remove(runtime)) {
            close(runtime);
        }
    }

    /**
     * Keeps a runtime no more, and closes it once no compile uses it. A later compile gets another.
     *
     * @param runtime the runtime
     */
    synchronized void discard(final KeptRuntime runtime) {
        if (runtimes.values().remove(runtime)) {
            close(runtime);
        }
    }

    /**
     * As {@link #getOrCreate}, without claiming the daemon's keeper, for tests.
     */
    synchronized KeptRuntime getOrCreateHere(final DirectRuntimeFingerprint fingerprint, final boolean enableAssertions,
            final Supplier<KeptRuntime> factory) {
        final String key = fingerprint.content() + "|assertions=" + enableAssertions;
        final List<String> locations = fingerprint.locations();
        final KeptRuntime existing = runtimes.get(key);
        if (existing != null) {
            locations.forEach(location -> contentAt.put(location, fingerprint.content()));
            return existing;
        }
        final Set<String> changed = new HashSet<>();
        locations.forEach(location -> {
            final String before = contentAt.put(location, fingerprint.content());
            if (before != null && !before.equals(fingerprint.content())) {
                runtimes.keySet().stream().filter(kept -> kept.startsWith(before + "|")).forEach(changed::add);
            }
        });
        changed.forEach(kept -> retired.add(runtimes.remove(kept)));
        final KeptRuntime made = Objects.requireNonNull(factory.get());
        runtimes.put(key, made);
        return made;
    }

    /**
     * Ends a build that asked to keep: closes the retired runtimes, trims each runtime that it used, and closes the
     * runtimes beyond the most recently used {@link #MAX_RUNTIMES}. A runtime that fails to end its build is closed,
     * and the others end theirs.
     *
     * @param used the runtimes that the build used
     * @return how many compilers were dropped and runtimes closed
     */
    synchronized int endBuild(final List<KeptRuntime> used) {
        int closed = 0;
        for (final KeptRuntime runtime : retired) {
            LOG.lifecycle("[plugin] [EMBEDDED] Closing a compile-only runtime kept from an earlier build: its" +
                " javatools changed");
            close(runtime);
            closed++;
        }
        retired.clear();
        for (final KeptRuntime runtime : used) {
            // one that a compile of an enclosing build uses is trimmed at that build's end
            if (runtimes.containsValue(runtime) && !uses.containsKey(runtime)) {
                try {
                    closed += runtime.endBuild(MAX_CORES);
                } catch (final RuntimeException e) {
                    LOG.warn("[plugin] [EMBEDDED] Failed to end the build of a kept compile-only runtime, which is closed",
                        e);
                    runtimes.values().remove(runtime);
                    close(runtime);
                    closed++;
                }
            }
        }
        final var eldest = new ArrayList<>(runtimes.keySet());
        for (int i = 0; i < eldest.size() - MAX_RUNTIMES; i++) {
            close(runtimes.remove(eldest.get(i)));
            closed++;
        }
        // so that the locations of every checkout that the daemon ever built do not add up
        contentAt.values().removeIf(content -> runtimes.keySet().stream().noneMatch(kept -> kept.startsWith(content + "|")));
        return closed;
    }

    /**
     * @return how many runtimes are kept
     */
    synchronized int runtimes() {
        return runtimes.size();
    }

    /**
     * Closes every kept runtime.
     *
     * @return how many were closed
     */
    synchronized int closeAll() {
        final var all = new ArrayList<>(runtimes.values());
        all.addAll(retired);
        runtimes.clear();
        retired.clear();
        contentAt.clear();
        // a later compile claims the daemon's keeper anew, as this may be the keeper no more
        claimedIn = UNKNOWN;
        all.forEach(this::close);
        return all.size();
    }

    @Override
    public void close() {
        closeAll();
    }

    /**
     * @return the kept runtime for a fingerprint's content and an assertion setting, if any, for tests
     */
    synchronized Optional<KeptRuntime> find(final DirectRuntimeFingerprint fingerprint, final boolean enableAssertions) {
        return Optional.ofNullable(runtimes.get(fingerprint.content() + "|assertions=" + enableAssertions));
    }

    private void close(final KeptRuntime runtime) {
        if (uses.containsKey(runtime)) {
            closing.add(runtime);
            return;
        }
        try {
            runtime.close();
        } catch (final RuntimeException e) {
            LOG.warn("[plugin] [EMBEDDED] Failed to close a kept compile-only runtime", e);
        }
    }
}
