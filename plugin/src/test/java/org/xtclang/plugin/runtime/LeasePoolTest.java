package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * Leases of a core's pool of members, by counts and identities of members made and closed.
 */
class LeasePoolTest {
    private final List<Object> made = new ArrayList<>();
    private final List<Object> closed = new ArrayList<>();

    @Test
    void twoLeasesAtOnceGetTwoMembersAndTheMemberGivenBackLastIsLeasedNext() throws Exception {
        final var pool = pool(2);
        final var first = pool.acquire();
        final var second = pool.acquire();
        assertNotSame(first, second);
        pool.release(second);
        assertSame(second, pool.acquire());
        assertEquals(2, made.size());
    }

    @Test
    void aLeaseOfAFullPoolWaitsForAMemberToBeGivenBack() throws Exception {
        final var pool = pool(2);
        final var first = pool.acquire();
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
        pool.release(first);
        waiting.join();
        assertSame(first, third.get());
        assertEquals(2, made.size());
    }

    @Test
    void aMemberWhoseCompileFailedIsClosedAndReplaced() throws Exception {
        final var pool = pool(1);
        final var failed = pool.acquire();
        pool.discard(failed);
        assertEquals(List.of(failed), closed);
        final var next = pool.acquire();
        assertNotSame(failed, next);
        assertEquals(List.of(next), pool.members());
    }

    @Test
    void theEndOfABuildKeepsTheMemberGivenBackLastRenewedAndClosesTheOthers() throws Exception {
        final var pool = pool(2);
        final var first = pool.acquire();
        final var second = pool.acquire();
        pool.release(first);
        pool.release(second);
        final var renewed = new Object();
        assertEquals(1, pool.trimToOne(member -> {
            assertSame(second, member);
            return renewed;
        }));
        assertEquals(List.of(first), closed);
        assertEquals(List.of(renewed), pool.members());
        assertSame(renewed, pool.acquire());
    }

    @Test
    void closingAllClosesEveryMember() throws Exception {
        final var pool = pool(2);
        final var first = pool.acquire();
        final var second = pool.acquire();
        pool.release(first);
        pool.release(second);
        assertEquals(2, pool.closeAll());
        assertEquals(List.of(), pool.members());
        assertEquals(2, closed.size());
    }

    @Test
    void aMemberClosedWhileLeasedIsNotLeasedAgainNorClosedTwice() throws Exception {
        final var pool = pool(2);
        final var leased = pool.acquire();
        assertEquals(1, pool.closeAll());
        pool.release(leased);
        final var next = pool.acquire();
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
