package org.xtclang.plugin.runtime;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Members that compiles lease, each to one compile at a time: made on demand up to a size, an idle member given out
 * before a new one is made, the one given back last first, whose caches are the warmest. A member whose compile threw,
 * or hit an internal error, is closed instead of given back, so that whatever the failure left behind serves no later
 * compile.
 *
 * <p>The compile-only runtime's loader uses this from the plugin's loader, so it holds JDK types and its members only.
 *
 * @param <M> a member
 */
public final class LeasePool<M> {
    private final int size;
    private final Supplier<M> factory;
    private final Consumer<M> closer;
    private final List<M> members = new ArrayList<>();
    private final Deque<M> idle = new ArrayDeque<>();

    /**
     * @param size    the most members
     * @param factory makes a member
     * @param closer  closes a member
     */
    public LeasePool(final int size, final Supplier<M> factory, final Consumer<M> closer) {
        if (size <= 0) {
            throw new IllegalArgumentException("A pool of " + size + " members leases none");
        }
        this.size = size;
        this.factory = factory;
        this.closer = closer;
    }

    /**
     * Leases a member, waiting while every member is leased and the pool is full.
     *
     * @return the member
     * @throws InterruptedException if interrupted while waiting
     */
    public synchronized M acquire() throws InterruptedException {
        while (idle.isEmpty() && members.size() >= size) {
            wait();
        }
        if (!idle.isEmpty()) {
            return idle.pop();
        }
        final var member = factory.get();
        members.add(member);
        return member;
    }

    /**
     * Gives a leased member back, for the next lease; one that {@link #closeAll()} closed while it was leased is not
     * leased again, and one given back already is not given back twice, which would lease it to two compiles.
     *
     * @param member the member
     */
    public synchronized void release(final M member) {
        if (members.contains(member) && !idle.contains(member)) {
            idle.push(member);
        }
        notifyAll();
    }

    /**
     * Closes a leased member whose compile threw or hit an internal error, instead of giving it back; a later lease
     * makes a new one. One that {@link #closeAll()} closed while it was leased is not closed again.
     *
     * @param member the member
     */
    public synchronized void discard(final M member) {
        final boolean ours = members.remove(member);
        notifyAll();
        if (ours) {
            closer.accept(member);
        }
    }

    /**
     * Keeps the member given back last, as the given function renews it, and closes the others; every member is idle,
     * as at the end of a build.
     *
     * @param renew makes the kept member's successor, such as one that forgets what its compiles read
     * @return how many members were closed
     */
    public synchronized int trimToOne(final UnaryOperator<M> renew) {
        if (idle.isEmpty()) {
            return 0;
        }
        final var kept = idle.pop();
        final var others = members.stream().filter(member -> member != kept).toList();
        members.clear();
        idle.clear();
        others.forEach(closer);
        final var renewed = renew.apply(kept);
        members.add(renewed);
        idle.push(renewed);
        return others.size();
    }

    /**
     * Closes every member, and forgets them; a member leased now is closed under its compile, which the member's own
     * close waits for, and is not leased again.
     *
     * @return how many were closed
     */
    public synchronized int closeAll() {
        final var all = List.copyOf(members);
        members.clear();
        idle.clear();
        all.forEach(closer);
        return all.size();
    }

    /**
     * @return the members
     */
    public synchronized List<M> members() {
        return List.copyOf(members);
    }
}
