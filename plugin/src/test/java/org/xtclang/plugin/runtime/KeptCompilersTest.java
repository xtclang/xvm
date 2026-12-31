package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Which compilers stay between builds, by counts of trims and closes.
 */
class KeptCompilersTest {
    private final List<Runnable> waits = new ArrayList<>();
    private final KeptCompilers<FakeCompiler> kept = new KeptCompilers<>(waits::add);

    @Test
    void aKeyKeepsOneCompilerFromBuildToBuild() {
        final FakeCompiler first = compile("a");
        kept.endBuild();
        assertSame(first, compile("a"));
        assertEquals(List.of(KeptCompilers.MAX_CORES, 1, 0), List.of(first.maxCores, first.trims, first.closes));
    }

    @Test
    void aBuildUsesSeveralCompilersAndItsEndKeepsTheOneUsedLast() {
        final FakeCompiler a = compile("a");
        final FakeCompiler b = compile("b");
        assertSame(a, compile("a"));
        assertEquals(List.of(0, 0), List.of(a.closes, b.closes));

        kept.endBuild();
        assertEquals(List.of(0, 1), List.of(a.closes, b.closes));
        assertEquals(List.of(1, 0), List.of(a.trims, b.trims));
        assertEquals(Set.of("a"), kept.compilers().keySet());
    }

    @Test
    void theEndOfANestedBuildClosesAndTrimsNothingThatACompileUses() {
        final var used = lease("a");
        final FakeCompiler nested = compile("b");
        // the nested build used its own last, so the enclosing build's is kept no more
        kept.endBuild();
        assertEquals(0, used.compiler().closes);
        assertEquals(1, nested.trims);
        used.close();
        assertEquals(1, used.compiler().closes);

        final var shared = lease("b");
        assertSame(nested, shared.compiler());
        kept.endBuild();
        assertEquals(1, nested.trims);
        shared.close();
        assertEquals(0, nested.closes);
    }

    @Test
    void oneThatBecomesUnusableIsClosedAfterItsLastCompileAndALaterCompileGetsAnother() {
        final var one = lease("a");
        final var two = lease("a");
        final FakeCompiler broken = one.compiler();
        assertSame(broken, two.compiler());
        broken.usable = false;
        one.close();
        assertEquals(0, broken.closes);
        final FakeCompiler next = compile("a");
        assertNotSame(broken, next);
        two.close();
        assertEquals(List.of(1, 0), List.of(broken.closes, next.closes));

        // as one whose process ended between builds
        next.usable = false;
        assertNotSame(next, compile("a"));
        assertEquals(1, next.closes);
    }

    @Test
    void anUnusedCompilerIsClosedOnceNoCompileHasUsedItSinceTheWaitBegan() {
        final FakeCompiler a = compile("a");
        final var used = lease("a");
        // the first wait ends during a later use, and again after it
        waits.getFirst().run();
        assertEquals(Set.of("a"), kept.compilers().keySet());
        used.close();
        waits.getFirst().run();
        assertEquals(0, a.closes);
        waits.getLast().run();
        assertEquals(1, a.closes);
        assertTrue(kept.compilers().isEmpty());
    }

    private FakeCompiler compile(final String key) {
        try (var lease = lease(key)) {
            return lease.compiler();
        }
    }

    private KeptCompilers<FakeCompiler>.Lease lease(final String key) {
        return kept.lease(key, FakeCompiler::new);
    }

    private static final class FakeCompiler implements KeptCompilers.Kept {
        private boolean usable = true;
        private int closes;
        private int trims;
        private int maxCores;

        @Override
        public boolean isUsable() {
            return usable;
        }

        @Override
        public void trim(final int cores) {
            trims++;
            maxCores = cores;
        }

        @Override
        public void close() {
            closes++;
        }
    }
}
