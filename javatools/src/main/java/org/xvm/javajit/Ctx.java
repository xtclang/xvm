package org.xvm.javajit;

import java.lang.invoke.MethodHandle;

import java.lang.constant.MethodTypeDesc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

import java.util.function.Function;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.util.ByteHashCollector;

import static java.lang.constant.ConstantDescs.CD_MethodHandle;
import static java.lang.constant.ConstantDescs.CD_void;

import static org.xvm.javajit.Builder.CD_JavaObject;
import static org.xvm.javajit.Builder.CD_JavaString;
import static org.xvm.javajit.Builder.CD_TypeConstant;
import static org.xvm.javajit.Builder.md;

/**
 * The runtime context of a logical thread of execution. Enables multiple returns, tuple
 * return functionality, etc.
 *
 * Ideally, this struct will fit inside two cache lines, with the hot fields in the first line.
 */
public final class Ctx {
    // ----- constructors --------------------------------------------------------------------------

    public Ctx(Xvm xvm, Container container) {
        this.xvm = xvm;
        this.container = container;
    }

    // ----- fields --------------------------------------------------------------------------------

    public final Xvm xvm;
    public final Container container;
    // xSvc service;
    // etc.
    // public int depth;    // call depth
    // public int ra;
    // public int ca;

    // fields to hold additional return values
    public long     i0; // hottest at top
    public long     i1;
    public Object   o0; // unpredictable reference byte size, so double refs up for 64-bit alignment
    public Object   o1;
    public long     i2;
    public long     i3;
    public Object   o2;
    public Object   o3;
    public long     i4;
    public long     i5;
    public Object   o4;
    public Object   o5;
    public long     i6;
    public long     i7;
    public Object   o6;
    public Object   o7;
    public long[]   iN;
    public Object[] oN;

    // native Future objects are opaque here because the bridge is loaded separately
    // slots correspond to Ecstasy return indexes, including the primary result
    public Object   f0;
    public Object   f1;
    public Object   f2;
    public Object   f3;
    public Object   f4;
    public Object   f5;
    public Object   f6;
    public Object   f7;
    public Object[] fN; // coldest at the bottom (no fields should be declared below this point!)

    // ----- multi-return support ------------------------------------------------------------------

    /**
     * Store a primitive return value beyond the directly addressable context fields.
     *
     * @param value  the value to store
     * @param index  the zero-based index in the overflow array
     */
    public void storeLong(long value, int index) {
        if (iN == null) {
            iN = new long[index + 1];
        } else if (index >= iN.length) {
            iN = Arrays.copyOf(iN, index + 1);
        }
        iN[index] = value;
    }

    /**
     * Store a reference return value beyond the directly addressable context fields.
     *
     * @param value  the value to store
     * @param index  the zero-based index in the overflow array
     */
    public void storeRef(Object value, int index) {
        if (oN == null) {
            oN = new Object[index + 1];
        } else if (index >= oN.length) {
            oN = Arrays.copyOf(oN, index + 1);
        }
        oN[index] = value;
    }

    /**
     * Store an asynchronous result beyond the directly addressable Future slots.
     */
    public void storeFuture(int index, Object future) {
        if (fN == null) {
            fN = new Object[index + 1];
        } else if (index >= fN.length) {
            fN = Arrays.copyOf(fN, index + 1);
        }
        fN[index] = future;
    }

    // ----- memory accounting ---------------------------------------------------------------------

    /**
     * "Request" the specified number of bytes. This call may return immediately, wait indefinitely
     * (i.e. park this virtual thread and schedule a different fiber to run), or even kill the
     * current container.
     *
     * @param size  the size (in bytes) of memory desired
     */
    public void alloc(long size) {
        // TODO
    }

    /**
     * Report that the specified number of bytes was already taken without requesting it first. This
     * call should return immediately, but in extreme situations this call may wait indefinitely
     * (i.e. park this virtual thread and schedule a different fiber to run), or even kill the
     * current container.
     *
     * @param size  the size (in bytes) of memory that was taken without asking
     */
    public void allocated(long size) {
        // TODO
    }

    /**
     * Used when a copy is being made, such that some old memory is still (temporarily) required
     * to perform the copy, while the new memory (which could be larger or smaller) needs to be
     * allocated. Like {@link #alloc(long)}, this call may return immediately, wait
     * indefinitely (i.e. park this virtual thread and schedule a different fiber to run), or even
     * kill the current container. It is expected that the algorithm behind this differs slightly
     * from {@link #alloc(long)}, in that this method will permit the memory limits to be
     * exceeded on a temporary basis as long as the result does not imperil the health of the xvm.
     *
     * @param oldSize  the memory still being held onto temporarily that will be freed in a moment
     * @param newSize  the new memory being requested (the full amount, not just the delta amount)
     */
    public void realloc(long oldSize, long newSize) {
        // TODO
    }

    /**
     * Indicate that the specified number of bytes is no longer being held. This call can be
     * expected to return immediately.
     *
     * @param size  the size (in bytes) of memory to assume has been freed
     */
    public void free(long size) {
        // TODO
    }

    // ----- Constructor support -------------------------------------------------------------------

    public CtorCtx ctorCtx() {
        return new CtorCtx();
    }

    /**
     * The constructor context is required if a “finally” chain exists.
     */
    public static class CtorCtx {
        private final Deque<Runnable> finalizers  = new ArrayDeque<>();
        private final List<CtorCtx>   annotations = new ArrayList<>();

        /**
         * Add a finalizer with its constructor's receiver and arguments captured.
         */
        public void push(Runnable finalizer) {
            finalizers.push(finalizer);
        }

        /**
         * @return a new annotation constructor chain, preceding this class's finalizers
         *
         * @see org.xvm.javajit.builders.AnnotationHelper#invokeAnnotationConstructors
         */
        public CtorCtx addChain() {
            CtorCtx chain = new CtorCtx();
            annotations.add(chain);
            return chain;
        }

        /**
         * Run annotation chains in construction order, followed by the class chain. Each chain
         * runs in reverse constructor invocation order. A failing finalizer prevents the remaining
         * finalizers from running.
         */
        public void run() {
            for (CtorCtx annotation : annotations) {
                annotation.run();
            }
            while (!finalizers.isEmpty()) {
                finalizers.pop().run();
            }
        }
    }

    // ----- Container and Service support ---------------------------------------------------------

    /**
     * @return the container's type system ConstantPool
     */
    public ConstantPool pool() {
        return container.typeSystem.pool();
    }

    /**
     * Resolve a dynamic injection using the container's injector.
     */
    public Object inject(TypeConstant resourceType, String resourceName, Object opts) {
        Function supplier = container.injector.supplierOf(resourceType, resourceName);

        return supplier == null ? null : supplier.apply(opts);
    }

    /**
     * Resolve a container-scoped static value, caching the result for this context's container.
     */
    public Object getStatic(MethodHandle computation) {
        return container.computeStatic(computation);
    }

    public ByteHashCollector createHashCollector() {
        // TODO make the seed configurable and pass to the constructor?
        return new ByteHashCollector.Simple();
    }

    // ----- debugging support ---------------------------------------------------------------------

    public void log(java.lang.String message) {
        System.err.println(message);
    }

    // ----- method descriptors --------------------------------------------------------------------

    public static final MethodTypeDesc MD_log = md(CD_void, CD_JavaString);

    public static final MethodTypeDesc MD_inject = md(CD_JavaObject, CD_TypeConstant, CD_JavaString, CD_JavaObject);

    public static final MethodTypeDesc MD_getStatic = md(CD_JavaObject, CD_MethodHandle);
}
