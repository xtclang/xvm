package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import javax.management.MBeanServer;
import javax.management.MBeanServerFactory;
import javax.management.ObjectName;

import org.junit.jupiter.api.Test;

/**
 * Eviction of the compile-only runtimes kept between builds, by counts of runtimes, trims and closes.
 */
class KeptCompileRuntimesTest {
    private final List<FakeRuntime> made = new ArrayList<>();

    @Test
    void aFingerprintKeepsOneRuntimeForEachAssertionSetting() {
        final var kept = new KeptCompileRuntimes();
        final KeptCompileRuntimes.KeptRuntime enabled =
            kept.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make);
        assertSame(enabled, kept.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make));
        assertNotSame(enabled, kept.getOrCreateHere(fingerprint("javatools.jar", "a"), false, this::make));
        assertEquals(2, made.size());
        assertEquals(2, kept.runtimes());
    }

    @Test
    void projectsWithTheirOwnCopiesOfOneJavatoolsShareOneRuntime() {
        final var kept = new KeptCompileRuntimes();
        final KeptCompileRuntimes.KeptRuntime first =
            kept.getOrCreateHere(fingerprint("auth/build/xtc/xdk/lib/javatools.jar", "a"), true, this::make);
        assertSame(first, kept.getOrCreateHere(fingerprint("host/build/xtc/xdk/lib/javatools.jar", "a"), true, this::make));
        assertEquals(1, made.size());
        assertEquals(0, made.getFirst().closes);
    }

    @Test
    void aRuntimeWhoseJavatoolsChangedIsClosedAtTheEndOfTheBuild() {
        final var kept = new KeptCompileRuntimes();
        kept.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make);
        final KeptCompileRuntimes.KeptRuntime replacement =
            kept.getOrCreateHere(fingerprint("javatools.jar", "b"), true, this::make);
        // retired, and closed at the end of the build, when no compile uses it
        assertEquals(1, kept.runtimes());
        assertEquals(0, made.getFirst().closes);
        kept.endBuild(List.of(replacement));
        assertEquals(1, made.getFirst().closes);
        assertEquals(0, made.getLast().closes);
    }

    @Test
    void theEndOfABuildTrimsTheRuntimesItUsedAndClosesTheLeastRecentlyUsedBeyondTheBound() {
        final var kept = new KeptCompileRuntimes();
        final KeptCompileRuntimes.KeptRuntime a =
            kept.getOrCreateHere(fingerprint("a/javatools.jar", "a"), true, this::make);
        final KeptCompileRuntimes.KeptRuntime b =
            kept.getOrCreateHere(fingerprint("b/javatools.jar", "b"), true, this::make);
        final KeptCompileRuntimes.KeptRuntime c =
            kept.getOrCreateHere(fingerprint("c/javatools.jar", "c"), true, this::make);
        kept.getOrCreateHere(fingerprint("a/javatools.jar", "a"), true, this::make);
        assertEquals(KeptCompileRuntimes.MAX_RUNTIMES + 1, kept.runtimes());

        kept.endBuild(List.of(a, c));
        assertEquals(List.of(1, 0, 1), made.stream().map(runtime -> runtime.trims).toList());
        assertEquals(KeptCompileRuntimes.MAX_CORES, made.getFirst().maxCores);
        // b was used least recently
        assertEquals(List.of(0, 1, 0), made.stream().map(runtime -> runtime.closes).toList());
        assertEquals(KeptCompileRuntimes.MAX_RUNTIMES, kept.runtimes());
        assertSame(a, kept.getOrCreateHere(fingerprint("a/javatools.jar", "a"), true, this::make));
        assertFalse(kept.find(fingerprint("b/javatools.jar", "b"), true).isPresent());
        assertSame(b, made.get(1));
    }

    @Test
    void theDaemonHasOneKeeperWhichTheRegistrationHoldsOnlyWeakly() throws Exception {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        final var name = new ObjectName(KeptCompileRuntimes.OBJECT_NAME);
        final var earlier = new KeptCompileRuntimes();
        assertTrue(earlier.claim(server, 1_000));
        earlier.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make);
        // a JDK model MBean over JDK objects, the keeper a WeakReference, so the registration roots no plugin loader
        assertEquals(AtomicReference.class.getName(), server.getObjectInstance(name).getClassName());
        assertFalse(server.isInstanceOf(name, KeptCompileRuntimes.class.getName()));
        final Map<String, Object> shared = KeptCompileRuntimes.shared(server);
        assertTrue(shared.values().stream().allMatch(value -> value.getClass().getClassLoader() == null));

        // another plugin class loader's keeper keeps in the next build, and what the earlier one kept is closed
        final var later = new KeptCompileRuntimes();
        assertTrue(later.claim(server, 2_000));
        assertEquals(1, made.getFirst().closes);
        assertEquals(0, earlier.runtimes());
    }

    @Test
    void twoKeepersInOneBuildDoNotCloseWhatTheOtherUses() {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        final var xdk = new KeptCompileRuntimes();
        final var manualTests = new KeptCompileRuntimes();
        // a composite build whose two included builds have plugin class loaders of their own, each with its service,
        // both of which know the build by when Gradle started it
        final long build = 1_000;
        assertTrue(xdk.claim(server, build));
        xdk.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make);
        // the other loader's compiles are build-scoped, and nothing that the first one's compiles use is closed
        assertFalse(manualTests.claim(server, build));
        assertFalse(manualTests.claim(server, build));
        assertTrue(xdk.claim(server, build));
        assertEquals(0, made.getFirst().closes);
        // its service, which kept nothing, ends the build first: what the other kept in this build stays
        assertEquals(0, manualTests.endBuildWithoutKeeping(server, build, KeptCompileRuntimes.nextSequence()));
        assertEquals(0, made.getFirst().closes);
        xdk.endBuild(List.of(made.getFirst()));

        // the next build in which no compile keeps closes it
        assertEquals(1, manualTests.endBuildWithoutKeeping(server, 2_000, KeptCompileRuntimes.nextSequence()));
        assertEquals(1, made.getFirst().closes);
    }

    @Test
    void aNestedBuildClosesNothingThatACompileOfTheEnclosingBuildUses() {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        final var keeper = new KeptCompileRuntimes();
        final var fingerprint = fingerprint("javatools.jar", "a");
        final KeptCompileRuntimes.KeptRuntime used =
            keeper.getOrCreate(server, 1_000, fingerprint, true, this::make).orElseThrow();
        // a nested build, with a start of its own, in which no compile keeps, ends while the compile runs
        assertEquals(1, keeper.endBuildWithoutKeeping(server, 2_000, KeptCompileRuntimes.nextSequence()));
        assertEquals(0, made.getFirst().closes);
        keeper.done(used);
        assertEquals(1, made.getFirst().closes);

        // the enclosing build's next compile claims the keeper again, so that a later build finds what it kept
        keeper.done(keeper.getOrCreate(server, 1_000, fingerprint, true, this::make).orElseThrow());
        assertEquals(2, made.size());
        assertEquals(1, new KeptCompileRuntimes().endBuildWithoutKeeping(server, 3_000, KeptCompileRuntimes.nextSequence()));
        assertEquals(1, made.getLast().closes);
    }

    @Test
    void aCompileWhoseClaimAnotherBuildEndsBeforeItGetsItsRuntimeClaimsAgain() throws Exception {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        final var keeper = new KeptCompileRuntimes();
        final var compile = new Thread(() -> keeper.done(
            keeper.getOrCreate(server, 1_000, fingerprint("javatools.jar", "a"), true, this::make).orElseThrow()));
        synchronized (keeper) {
            compile.start();
            // it has claimed, and waits for the monitor to get its runtime
            while (compile.isAlive() && compile.getState() != Thread.State.BLOCKED) {
                Thread.onSpinWait();
            }
            keeper.endBuildWithoutKeeping(server, 2_000, KeptCompileRuntimes.nextSequence());
        }
        compile.join();
        assertEquals(1, keeper.runtimes());
        // the daemon knows its keeper, so that another plugin class loader's build closes what it kept
        assertEquals(1, new KeptCompileRuntimes().endBuildWithoutKeeping(server, 3_000, KeptCompileRuntimes.nextSequence()));
        assertEquals(1, made.getFirst().closes);
    }

    @Test
    void aBuildThatKeepsNothingRegistersNothing() throws Exception {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        assertEquals(0, new KeptCompileRuntimes().endBuildWithoutKeeping(server, 1_000, KeptCompileRuntimes.nextSequence()));
        assertFalse(server.isRegistered(new ObjectName(KeptCompileRuntimes.OBJECT_NAME)));
    }

    @Test
    void aRegistrationOfAnotherShapeIsNotUsedAndThisLoaderKeepsItsOwn() throws Exception {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        // as another plugin version might register it, under this version's name
        final Map<String, Object> other = new ConcurrentHashMap<>();
        other.put("lock", new Object());
        other.put("keptIn", "the build of another plugin version");
        KeptCompileRuntimes.register(server, new ObjectName(KeptCompileRuntimes.OBJECT_NAME), other);
        assertTrue(KeptCompileRuntimes.OBJECT_NAME.endsWith(",version=1"));
        assertNotSame(other, KeptCompileRuntimes.shared(server));

        final var keeper = new KeptCompileRuntimes();
        assertTrue(keeper.claim(server, 1_000));
        keeper.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make);
        assertEquals(1, keeper.endBuildWithoutKeeping(server, 2_000, KeptCompileRuntimes.nextSequence()));
        assertEquals("the build of another plugin version", other.get("keptIn"));
    }

    @Test
    void aServiceThatDoesNotKnowItsBuildClosesOnlyWhatItsLoaderClaimedBeforeIt() {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        final var keeper = new KeptCompileRuntimes();
        // claimed in an earlier build, before the service of this build was made
        assertTrue(keeper.claim(server, 1_000));
        keeper.getOrCreateHere(fingerprint("javatools.jar", "a"), true, this::make);
        final long service = KeptCompileRuntimes.nextSequence();
        assertEquals(1, keeper.endBuildWithoutKeeping(server, KeptCompileRuntimes.UNKNOWN, service));
        assertEquals(1, made.getFirst().closes);

        // claimed in this build, by another service of this loader, after this one was made: kept
        final long since = KeptCompileRuntimes.nextSequence();
        assertTrue(keeper.claim(server, 2_000));
        keeper.getOrCreateHere(fingerprint("javatools.jar", "b"), true, this::make);
        assertEquals(0, keeper.endBuildWithoutKeeping(server, KeptCompileRuntimes.UNKNOWN, since));
        assertEquals(1, keeper.runtimes());
        // another loader's keeper is not closed by a service that does not know the build
        final var other = new KeptCompileRuntimes();
        assertEquals(0, other.endBuildWithoutKeeping(server, KeptCompileRuntimes.UNKNOWN, since));
        assertEquals(1, keeper.runtimes());
    }

    @Test
    void aDiscardedRuntimeIsClosedWhenNoCompileUsesItAndALaterCompileGetsAnother() {
        final MBeanServer server = MBeanServerFactory.newMBeanServer();
        final var keeper = new KeptCompileRuntimes();
        final var fingerprint = fingerprint("javatools.jar", "a");
        final KeptCompileRuntimes.KeptRuntime broken =
            keeper.getOrCreate(server, 1_000, fingerprint, true, this::make).orElseThrow();
        // another compile of the build uses it too
        assertSame(broken, keeper.getOrCreate(server, 1_000, fingerprint, true, this::make).orElseThrow());
        keeper.discard(broken);
        keeper.done(broken);
        assertEquals(0, made.getFirst().closes);
        assertNotSame(broken, keeper.getOrCreate(server, 1_000, fingerprint, true, this::make).orElseThrow());
        keeper.done(broken);
        assertEquals(1, made.getFirst().closes);
        assertEquals(0, made.getLast().closes);
        assertEquals(1, keeper.runtimes());
    }

    @Test
    void aKeptRuntimeThatFailsToEndItsBuildIsClosedAndTheOthersEndTheirs() {
        final var kept = new KeptCompileRuntimes();
        final KeptCompileRuntimes.KeptRuntime failing =
            kept.getOrCreateHere(fingerprint("a/javatools.jar", "a"), true, () -> {
            final var runtime = new FakeRuntime();
            runtime.fails = true;
            made.add(runtime);
            return runtime;
        });
        final KeptCompileRuntimes.KeptRuntime other =
            kept.getOrCreateHere(fingerprint("b/javatools.jar", "b"), true, this::make);
        kept.endBuild(List.of(failing, other));
        assertEquals(List.of(1, 0), made.stream().map(runtime -> runtime.closes).toList());
        assertEquals(1, made.getLast().trims);
        assertEquals(1, kept.runtimes());
    }

    private KeptCompileRuntimes.KeptRuntime make() {
        final var runtime = new FakeRuntime();
        made.add(runtime);
        return runtime;
    }

    private static DirectRuntimeFingerprint fingerprint(final String jar, final String content) {
        return new DirectRuntimeFingerprint("xdkJavaTools configuration", "/plugin.jar::p", List.of(jar + "::" + content));
    }

    private static final class FakeRuntime implements KeptCompileRuntimes.KeptRuntime {
        private int closes;
        private int trims;
        private int maxCores;
        private boolean fails;

        @Override
        public int endBuild(final int cores) {
            if (fails) {
                throw new IllegalStateException("cannot trim");
            }
            trims++;
            maxCores = cores;
            return 0;
        }

        @Override
        public void close() {
            closes++;
        }
    }
}
