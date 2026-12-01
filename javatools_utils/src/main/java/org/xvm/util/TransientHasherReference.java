package org.xvm.util;

/**
 * A pooled {@link HasherReference} intended for use in short-lived operations.
 *
 * <p>{@link TransientHasherReference} are obtained from the pool via {@link #of} and returned to the pool via
 * {@link #close}. Each thread has a pool of its own, a stack that only that thread takes from and returns to, so a
 * reference is never held by two threads at once: one thread's close() would reset the key of the other's map
 * operation under it. A thread's stack grows to as many references as its lookups hold at once, nested ones included,
 * and a reference is dropped after {@link #USES} uses, so that a stack that nested lookups grew shrinks again.
 */
public class TransientHasherReference<T>
        extends HasherReference<T> implements AutoCloseable {
    /**
     * How many uses a reference serves before {@link #close} drops it instead of returning it to the pool.
     */
    static final int USES = 1024;

    /**
     * The top of each thread's stack of {@link TransientHasherReference}s.
     */
    private static final ThreadLocal<TransientHasherReference<?>> HEADS = new ThreadLocal<>();

    /**
     * The next in our stack
     */
    private TransientHasherReference<?> next;

    /**
     * How many times this reference was returned to the pool.
     */
    private int uses;

    /**
     * Construct a {@link TransientHasherReference}.
     *
     * @param referent the referent
     * @param hasher   the hasher
     */
    protected TransientHasherReference(T referent, Hasher<? super T> hasher) {
        super(referent, hasher);
    }

    /**
     * Return a {@link TransientHasherReference}.
     *
     * @param referent the referent
     * @return the reference
     */
    public static <T> TransientHasherReference<T> of(T referent, Hasher<? super T> hasher) {
        TransientHasherReference<?> ref = HEADS.get();
        if (ref == null) {
            return new TransientHasherReference<>(referent, hasher);
        }
        HEADS.set(ref.next);

        @SuppressWarnings("unchecked")
        TransientHasherReference<T> keyRef = (TransientHasherReference<T>) ref;

        keyRef.next = null;
        keyRef.reset(referent, hasher);
        return keyRef;
    }

    /**
     * Recycle this ref, unless it has served {@link #USES} uses.
     */
    @Override
    public void close() {
        reset(null, null);
        if (++uses < USES) {
            next = HEADS.get();
            HEADS.set(this);
        }
    }
}
