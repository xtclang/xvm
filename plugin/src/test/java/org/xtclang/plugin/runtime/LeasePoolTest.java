package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Leases of a core's pool of members, by counts and identities of members made and closed.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class LeasePoolTest {
    private final List<Object> made = new ArrayList<>();
    private final List<Object> closed = new ArrayList<>();

    @Test
    void twoLeasesAtOnceGetTwoMembersAndTheMemberGivenBackLastIsLeasedNext() throws Exception {
        final LeasePool<Object> pool = pool(2);
        final Object first = pool.acquire();
        final Object second = pool.acquire();
        assertNotSame(first, second);
        pool.release(second);
        assertSame(second, pool.acquire());
        assertEquals(2, made.size());
    }

    @Test
    void aLeaseOfAFullPoolWaitsForAMemberToBeGivenBack() throws Exception {
        final LeasePool<Object> pool = pool(2);
        final Object first = pool.acquire();
        pool.acquire();
        final var third = new AtomicReference<Object>();
        final var waiting = new Thread(() -> {
            try {
                third.set(pool.acquire());
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        waiting.start();
        // until it waits in acquire, or has ended, as it does in a pool that does not wait
        while (waiting.getState() != Thread.State.WAITING && waiting.isAlive()) {
            Thread.onSpinWait();
        }
        assertTrue(waiting.isAlive());
        assertNull(third.get());
        pool.release(first);
        // a bound only against a hang: the release wakes it at once
        waiting.join(Duration.ofMinutes(1));
        assertFalse(waiting.isAlive());
        assertSame(first, third.get());
        assertEquals(2, made.size());
    }

    @Test
    void aMemberGivenBackTwiceIsLeasedToOneCompileAtATime() throws Exception {
        final LeasePool<Object> pool = pool(2);
        final Object first = pool.acquire();
        pool.release(first);
        pool.release(first);
        assertSame(first, pool.acquire());
        assertNotSame(first, pool.acquire());
    }

    @Test
    void aPoolOfNoMembersIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> pool(0));
    }

    @Test
    void aMemberWhoseCompileFailedIsClosedAndReplaced() throws Exception {
        final LeasePool<Object> pool = pool(1);
        final Object failed = pool.acquire();
        pool.discard(failed);
        assertEquals(List.of(failed), closed);
        final Object next = pool.acquire();
        assertNotSame(failed, next);
        assertEquals(List.of(next), pool.members());
    }

    @Test
    void trimmingKeepsTheMemberGivenBackLastRenewedAndClosesTheOthersALeasedOneIncluded() throws Exception {
        final LeasePool<Object> pool = pool(3);
        final Object first = pool.acquire();
        final Object second = pool.acquire();
        final Object leased = pool.acquire();
        pool.release(first);
        pool.release(second);
        final var renewed = new Object();
        pool.trimToOne(member -> {
            assertSame(second, member);
            return renewed;
        });
        assertEquals(List.of(first, leased), closed);
        pool.release(leased);
        assertEquals(List.of(renewed), pool.members());
        assertSame(renewed, pool.acquire());

        // none is idle
        pool.trimToOne(_ -> new Object());
        assertEquals(List.of(renewed), pool.members());
    }

    @Test
    void closingAllClosesEveryMember() throws Exception {
        final LeasePool<Object> pool = pool(2);
        final Object first = pool.acquire();
        final Object second = pool.acquire();
        pool.release(first);
        pool.release(second);
        assertEquals(2, pool.closeAll());
        assertEquals(List.of(), pool.members());
        assertEquals(2, closed.size());
    }

    @Test
    void aMemberClosedWhileLeasedIsNotLeasedAgainNorClosedTwice() throws Exception {
        final LeasePool<Object> pool = pool(2);
        final Object leased = pool.acquire();
        assertEquals(1, pool.closeAll());
        pool.release(leased);
        final Object next = pool.acquire();
        assertNotSame(leased, next);
        pool.discard(next);
        pool.discard(leased);
        assertEquals(List.of(leased, next), closed);
    }

    private LeasePool<Object> pool(final int size) {
        return new LeasePool<>(size, () -> {
            final var member = new Object();
            made.add(member);
            return member;
        }, closed::add);
    }
}
