package org.xvm.util;

import java.util.ArrayList;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;

import org.junit.jupiter.api.Test;

import org.xvm.testing.Await;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A {@link TransientHasherReference} is held by one thread at a time, and only the thread that gave one back takes it
 * again, until the reference has served its uses. Two threads hand their steps to each other; nothing is timed.
 */
public class TransientHasherReferenceTest {
    @Test
    public void aReferenceGivenBackGoesOnlyToTheThreadThatGaveItBack() throws Exception {
        Hasher<String> hasher = Hasher.natural();
        try (Agent first = new Agent(); Agent second = Agent.sharingSlotWith(first)) {
            // the first thread takes a reference, and the second thread one of its own meanwhile
            TransientHasherReference<String> held = first.call(() -> TransientHasherReference.of("first", hasher));
            TransientHasherReference<String> other = second.call(() -> TransientHasherReference.of("second", hasher));
            assertNotSame(held, other);

            // the second thread gives its reference back and takes one again, while the first still holds its own
            second.run(() -> {
                other.close();
                try (var again = TransientHasherReference.of("again", hasher)) {
                    assertSame(other, again);
                }
            });
            assertEquals("first", held.get());
            assertEquals(hasher.hash("first"), held.hashCode());

            // a reference that the first thread gives back is the first thread's own spare, never the second's
            first.run(held::close);
            TransientHasherReference<String> taken = second.call(() -> TransientHasherReference.of("second", hasher));
            assertNotSame(held, taken);
            assertSame(other, taken);
            assertSame(held, first.call(() -> TransientHasherReference.of("first", hasher)));
        }
    }

    @Test
    public void aThreadReusesItsReferencesForLookupsNestedAsDeepAsBefore() throws Exception {
        var hasher = Hasher.<String>natural();
        try (var agent = new Agent()) {
            agent.run(() -> {
                // references held at once, as nested lookups hold them, and given back as they end, the innermost
                // first
                var held = new ArrayList<TransientHasherReference<String>>();
                for (int i = 0; i < 5; ++i) {
                    held.add(TransientHasherReference.of("level " + i, hasher));
                }
                held.reversed().forEach(TransientHasherReference::close);

                // lookups nested as deep again take the same references, the outermost first, and one deeper a new one
                var again = new ArrayList<TransientHasherReference<String>>();
                for (int i = 0; i <= held.size(); ++i) {
                    again.add(TransientHasherReference.of("again " + i, hasher));
                }
                for (int i = 0; i < held.size(); ++i) {
                    assertSame(held.get(i), again.get(i));
                    assertEquals("again " + i, again.get(i).get());
                }
                // by identity: a reference given back has no hasher to compare with
                assertFalse(held.stream().anyMatch(ref -> ref == again.getLast()));
            });
        }
    }

    @Test
    public void aReferenceIsDroppedOnceItHasServedItsUses() throws Exception {
        var hasher = Hasher.<String>natural();
        try (var agent = new Agent()) {
            agent.run(() -> {
                // a nested lookup leaves the thread two references, the outer one on top
                var outer = TransientHasherReference.of("outer", hasher);
                var inner = TransientHasherReference.of("inner", hasher);
                inner.close();
                outer.close();

                // single lookups take the outer one, until its last use drops it; then they take the inner one
                for (int use = 2; use <= TransientHasherReference.USES; ++use) {
                    try (var ref = TransientHasherReference.of("single", hasher)) {
                        assertSame(outer, ref);
                    }
                }
                try (var ref = TransientHasherReference.of("single", hasher)) {
                    assertSame(inner, ref);
                }
            });
        }
    }

    /**
     * A thread that runs what it is given, one call at a time, and returns each call's result.
     */
    private static final class Agent implements AutoCloseable {
        /**
         * The call that ends the thread.
         */
        private static final FutureTask<?> STOP = new FutureTask<>(() -> null);

        private final Thread                       thread;
        private final BlockingQueue<FutureTask<?>> calls = new LinkedBlockingQueue<>();

        /**
         * A thread that is not started yet, for its identity hash. The pool that threads once shared took the slot of
         * its lock-free stacks from that hash, so the second thread is one that would have shared the first's slot.
         */
        static Agent sharingSlotWith(Agent agent) {
            int mask = (Integer.highestOneBit(Runtime.getRuntime().availableProcessors()) << 1) - 1;
            while (true) {
                Agent candidate = new Agent();
                if ((candidate.thread.hashCode() & mask) == (agent.thread.hashCode() & mask)) {
                    candidate.thread.start();
                    return candidate;
                }
            }
        }

        Agent() {
            thread = new Thread(this::serve, "TransientHasherReferenceTest");
            thread.setDaemon(true);
        }

        <T> T call(Callable<T> task) throws Exception {
            if (thread.getState() == Thread.State.NEW) {
                thread.start();
            }
            var call = new FutureTask<T>(task);
            calls.add(call);
            return Await.get(call);
        }

        void run(Runnable task) throws Exception {
            call(() -> {
                task.run();
                return null;
            });
        }

        @Override
        public void close() {
            if (thread.getState() != Thread.State.NEW) {
                calls.add(STOP);
                try {
                    Await.join(thread);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("interrupted waiting for the agent's thread to end", e);
                }
            }
        }

        private void serve() {
            try {
                for (FutureTask<?> call; (call = calls.take()) != STOP; ) {
                    call.run();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

    }
}
