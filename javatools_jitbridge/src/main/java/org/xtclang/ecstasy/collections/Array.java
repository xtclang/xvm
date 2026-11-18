package org.xtclang.ecstasy.collections;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.IterableᐸCharᐳ;
import org.xtclang.ecstasy.Iterator;
import org.xtclang.ecstasy.nEnum;
import org.xtclang.ecstasy.nFunction;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Object;
import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.RangeᐸInt64ᐳ;
import org.xtclang.ecstasy.ReadOnly;

import org.xtclang.ecstasy.numbers.Int64;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.Iterable;
import org.xtclang.ecstasy.nException;
import org.xtclang.ecstasy.nObject;

import org.xtclang.ecstasy.reflect.Var;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Abstract native base class implementation for all types of `ecstasy.collections.Array`. Actual
 * storage for elements is based on the element type, and huge and sliced arrays require a separate
 * implementation as well, so concrete subclasses will exist for each combination of these aspects.
 *
 * <p>The expected "hot" calls, in order of importance; these are -- by far -- the calls to
 * optimize:
 * <ul>
 * <li>element get by index -- assume 85%+ of the overall array usage</li>
 * <li>element set by index -- assume 10%</li>
 * <li>element count (size and empty properties) -- assume 2%</li>
 * <li>hash code and equals -- assume 1%</li>
 * </ul>
 *
 * <p>As a result, optimizing array element access and modification by index is pretty much the only
 * thing that matters from a performance perspective, and making sure that there are no virtual
 * calls involved in either of those two operations is the goal.
 */
@JitGenerated
public abstract class Array
        extends nObject {

    protected Array(Ctx ctx, TypeConstant type) {
        super(ctx);
        $type = type;
    }

    // ----- constants --------------------------------------------------------------------------------

    protected static final int  $CONSTANT     = 0;     // Array.Mutability.Constant
    protected static final int  $PERSISTENT   = 1;     // Array.Mutability.Persistent
    protected static final int  $FIXED        = 2;     // Array.Mutability.Fixed
    protected static final int  $MUTABLE      = 3;     // Array.Mutability.Mutable

    protected static final int  $SIZE_MASK    = -1 >>> 2;
    protected static final int  $MUT_MASK     = ~$SIZE_MASK;
    protected static final int  $MUT_SHIFT    = 30;
    protected static final int  $INPLACE_MASK = 0b10 << $MUT_SHIFT;    // i.e. either Fixed or Mutable
    protected static final int  $MIN_CAP      = 8;
    protected static final long $CAP_MASK     = 0x0000FFFFFFFFFFFFL;

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The array type.
     */
    public TypeConstant $type;

    /**
     * A 32-bit value containing a 30-bit Ecstasy element count (aka array size) and a 2-bit
     * Mutability enum.
     */
    protected int $sizeEtc;

    /**
     * A 64-bit value containing the cached hash code iff non-zero and mutability==Constant.
     * Otherwise, if storage is not allocated, the lower 48 bits are the configured capacity.
     */
    protected long $hashEtc;

    // ---- inner enum FreezableArray --------------------------------------------------------------

    /**
     * The native implementation of the inner mixin type:
     *
     * <pre>{@code
     *     private static mixin FreezableArray<Element extends Shareable>
     * }</pre>
     */
    @JitGenerated
    public static class FreezableArray {
        /**
         * Native implementation of:
         *
         * <pre>{@code
         *     immutable Array freeze(Boolean inPlace = False)
         * }</pre>
         */
        @JitName
        @JitGenerated
        public Array freeze$p(Ctx ctx, boolean inPlace, boolean inPlace$dflt) {
            throw new UnsupportedOperationException("TODO");
        }
    }

    // ---- inner enum Mutability ------------------------------------------------------------------

    public static class Mutability extends nEnum {
        private Mutability(long ordinal, String name) {
            super(null);
            $ordinal = ordinal;
            $name    = name;
        }

        public final long   $ordinal;
        public final String $name;

        @Override
        public String name$get(Ctx ctx, boolean async) {
            return $name;
        }

        @Override
        public long ordinal$get$p(Ctx ctx, boolean async) {
            return $ordinal;
        }

        // ----- debugging support ---------------------------------------------------------------------

        @Override
        public java.lang.String toString() {
            return "Mutability." + $name.toString();
        }

        public static class Constant extends Mutability {
            public static Constant $INSTANCE = new Constant();
            public Constant() {
                super(0, String.of(null, false, "Constant"));
            }
        }

        public static class Persistent extends Mutability {
            public static Persistent $INSTANCE = new Persistent();
            public Persistent() {
                super(1, String.of(null, false, "Persistent"));
            }
        }

        public static class Fixed extends Mutability {
            public static Fixed $INSTANCE = new Fixed();
            public Fixed() {
                super(2, String.of(null, false, "Fixed"));
            }
        }

        public static class Mutable extends Mutability {
            public static Mutable $INSTANCE = new Mutable();
            public Mutable() {
                super(3, String.of(null, false, "Mutable"));
            }
        }
    }

    // ----- nObject API ------------------------------------------------------------------------------

    @Override public TypeConstant $xvmType(Ctx ctx, boolean async) {
        return $isImmut() ? $type.freeze() : $type;
    }

    /**
     * Note: Arrays are immutable iff their "mutability==Constant"
     */
    @Override public boolean $isImmut() {
        return $mut() == $CONSTANT;
    }

    @Override
    public void $makeImmut(Ctx ctx, boolean async) {
        $mut($CONSTANT);
    }

    // ----- Stringable API ------------------------------------------------------------------------

    // TODO: this is very temporary; remove when Collection.x compiles
    public long estimateStringLength$p(Ctx ctx, boolean async) {
        return toString(ctx, false).size$get$p(ctx, false);
    }

    public AppenderᐸCharᐳ appendTo(Ctx ctx, boolean async, AppenderᐸCharᐳ appender) {
        return toString(ctx, false).appendTo(ctx, false, appender);
    }

    // ----- Array API -----------------------------------------------------------------------------

    /**
     * The Element type.
     */
    public nType Element$get(Ctx ctx, boolean async) {
        return nType.$ensureType(ctx, false, $type.getParamType(0));
    }

    /**
     * Array Constructor: construct(Int capacity = 0)
     */
    public static Array $new$p(Ctx ctx, boolean async, TypeConstant type, long capacity,
            boolean _capacity) {
        throw new UnsupportedOperationException(); // must be implemented by all subclasses
    }

    /**
     * Array Constructor: construct(Int size, Element | function Element (Int) supply)
     */
    public static Array $new$1$p(Ctx ctx, boolean async, TypeConstant type, long size,
            Object supply) {
        throw new UnsupportedOperationException(); // must be implemented by subclasses
    }

    /**
     * Array Constructor: {@code construct(Mutability mutability, Iterable<Element> elements = [])}
     */
    public static Array $new$2(Ctx ctx, boolean async, TypeConstant type, Mutability mutability,
            Iterable elements) {
        // TODO this is temporary; review and if possible remove the overrides
        TypeConstant elementType = type.getParamType(0);
        if (!elementType.isJitPrimitive()) {
            return ArrayᐸObjectᐳ.$new$2(ctx, false, type, mutability, elements);
        }

        return switch(elementType.getSingleUnderlyingClass(true).getName()) {
            case "Bit"      -> ArrayᐸBitᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Boolean"  -> ArrayᐸBooleanᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Char"     -> ArrayᐸCharᐳ.$new$2(ctx, false, type, mutability,
                    (IterableᐸCharᐳ) elements);
            case "Dec32"    -> ArrayᐸDec32ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Dec64"    -> ArrayᐸDec64ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Dec128"   -> ArrayᐸDec128ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Float8e4" -> ArrayᐸFloat8e4ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Float8e5" -> ArrayᐸFloat8e5ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "BFloat16" -> ArrayᐸBFloat16ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Float32"  -> ArrayᐸFloat32ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Float64"  -> ArrayᐸFloat64ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Int8"     -> ArrayᐸInt8ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Int16"    -> ArrayᐸInt16ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Int32"    -> ArrayᐸInt32ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Int64"    -> ArrayᐸInt64ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Int128"   -> ArrayᐸInt128ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Nibble"   -> ArrayᐸNibbleᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "UInt8"    -> ArrayᐸUInt8ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "UInt16"   -> ArrayᐸUInt16ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "UInt32"   -> ArrayᐸUInt32ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "UInt64"   -> ArrayᐸUInt64ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "UInt128"  -> ArrayᐸUInt128ᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Date"     -> ArrayᐸDateᐳ.$new$2$p(ctx, false, type, mutability, elements);
            case "Duration" -> ArrayᐸDurationᐳ.$new$2$p(ctx, false, type, mutability, elements);
            default -> throw new UnsupportedOperationException("Unsupported array type " + type);
        };
    }

    /**
     * Array Constructor: construct(Array that)
     */
    public static Array $new$3(Ctx ctx, boolean async, TypeConstant type, Array that) {
        throw new UnsupportedOperationException(); // must be implemented by subclasses
    }

    /**
     * Array Constructor:
     *
     * <pre>{@code
     *     protected construct(ArrayDelegate<Element> delegate, Mutability mutability)
     * }</pre>
     */
    public static Array $new$4(Ctx ctx, boolean async, TypeConstant type, ArrayDelegate delegate,
            Mutability mutability) {
        throw new UnsupportedOperationException(); // must be implemented by subclasses
    }

    /**
     * @return the current storage capacity of the array; this is the "delegate.capacity" value
     *         referred to by Array.x
     */
    public long capacity$get$p(Ctx ctx, boolean async) {
        // reasonably efficient implementation at the base class level, but likely to be overridden
        // for hot classes
        Array delegate = $delegate();
        if (delegate != null) {
            return delegate.capacity$get$p(ctx, false);
        }

        java.lang.Object storage = $storage();
        return storage == null
                ? $capCfg(ctx)
                : $elementCapacity(java.lang.reflect.Array.getLength(storage));
    }

    /**
     * @param cap the desired storage capacity for the array; this is the "delegate.capacity" value
     *            referred to by Array.x
     */
    public void capacity$set$p(Ctx ctx, boolean async, long cap) {
        if ($isImmut()) {
            throw $ro(ctx);
        }

        Array delegate = $delegate();
        if (delegate != null) {
            delegate.capacity$set$p(ctx, false, cap);
            return;
        }

        // validate new capacity
        if (cap < 0 || cap > $CAP_MASK) {
            throw $oob(ctx, cap);
        }

        // before allocating storage, the desired capacity is only a plan
        java.lang.Object storage = $storage();
        if (storage == null) {
            $capCfg(ctx, cap);
            return;
        }

        // a class with no delegate but with element storage is only responsible for non-huge sizes;
        // delegate the handling of huge sizes
        if (cap > $SIZE_MASK) {
            $growHuge(ctx, cap);
            return;
        }

        int smallCap = (int) cap;
        int existCap = (int) capacity$get$p(ctx, false);
        if (smallCap > existCap) {
            $growInPlace(ctx, smallCap);
        } else if (smallCap < existCap && smallCap == size$get$p(ctx, false)) {
            $shrinkToSize(ctx);
        }
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Boolean empty;
     * }</pre>
     *
     * @return `true` iff the array contains no elements
     */
    public boolean empty$get$p(Ctx ctx, boolean async) {
        Array delegate = $delegate();
        return delegate == null ? size$get$p(ctx, false) == 0 : delegate.empty$get$p(ctx, false);
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Int size;
     * }</pre>
     *
     * @return the length of the string in characters
     */
    public long size$get$p(Ctx ctx, boolean async) {
        Array delegate = $delegate();
        return delegate == null ? ($sizeEtc & $SIZE_MASK) : delegate.size$get$p(ctx, false);
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Var<Element> elementAt(Int index)
     * }</pre>
     *
     * <p>Obtain the Var for the specified index in the array.
     *
     * @param index  the element index
     *
     * @return a Var object representing the storage for the element in the array
     */
    @JitName
    public Var elementAt$p(Ctx ctx, boolean async, long index) {
        // TODO need a Var<T> impl, possibly a child class of Array
        throw $oob(ctx, index);
    }

    /**
     * The native implementation of:
     *
     * <pre>{@code
     *     Object getElement(Int index)
     * }</pre>
     */
    @JitName
    @JitGenerated
    public Object getElement(Ctx ctx, Int64 index) {
        return null;
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     immutable Array freeze(Boolean inPlace = False)
     * }</pre>
     */
    @JitName
    public Array freeze$p(Ctx ctx, boolean async, boolean inPlace, boolean inPlace$dflt) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     immutable Array makeImmutable()
     * }</pre>
     */
    @JitName
    public Array makeImmutable(Ctx ctx, boolean async) {
        $mut($CONSTANT);
        return this;
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array add(Element element)
     * }</pre>
     */
    @JitName
    public Array add(Ctx ctx, boolean async, Object element) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array addAll(Iterable<Element> values)
     * }</pre>
     *
     */
    @JitName
    public Array addAll(Ctx ctx, boolean async, Iterable values) {
        throw new UnsupportedOperationException("Should never be called");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array insert(Int index, Element value)
     * }</pre>
     */
    @JitName
    public Array insert$p(Ctx ctx, boolean async, long index, Object element) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * The native implementation of:
     *
     * <pre>{@code
     *     Array insertAll(Int index, Iterable<Element> values)
     * }</pre>
     */
    @JitName
    @JitGenerated
    public Array insertAll$p(Ctx ctx, long index, Iterable values) {
        return null;
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array delete(Int index)
     * }</pre>
     */
    @JitName
    public Array delete$p(Ctx ctx, boolean async, long index) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     (Array, Int) removeAll(function Boolean(Element) shouldRemove)
     * }</pre>
     */
    @JitName
    @JitGenerated
    public Array removeAll(Ctx ctx, nFunction shouldRemove) {
        return null;
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array clear()
     * }</pre>
     */
    public Array clear(Ctx ctx, boolean async) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array! reify(Mutability? mutability = Null)
     * }</pre>
     *
     * <p>Reify the array, i.e. make sure it's not a view of a different mutable array:
     *
     * @param ctx         the XVM context
     * @param mutability  the requested mutability, or {@code Null} to retain the current mutability
     *
     * @return a reified array
     */
    @JitName
    public Array reify(Ctx ctx, boolean async, Object mutability) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Array slice(Range<Int> indexes)
     * }</pre>
     *
     * <p>Obtain a slice of this array.
     *
     * @param ctx    the XVM context
     * @param range  the range of indexes to slice
     *
     * @return the specified array slice
     */
    @JitName
    public Array slice(Ctx ctx, boolean async, RangeᐸInt64ᐳ range) {
        if (range.$rangeTo128(ctx)) {
            return slice$p(ctx, false, ctx.i0, ctx.i1);
        } else {
            long lower = range.effectiveLowerBound$get$p(ctx, false);
            throw $oob(ctx, lower < 0 ? lower : range.effectiveUpperBound$get$p(ctx, false));
        }
    }

    /**
     * Obtain a slice of this array.
     *
     * @param ctx  the XVM context
     * @param n1   the first part of a 128-bit primitive {@code Range<Int64>} representation
     * @param n2   the second part of a 128-bit primitive {@code Range<Int64>} representation
     *
     * @return the specified array slice
     */
    public Array slice$p(Ctx ctx, boolean async, long n1, long n2) {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Mutability mutability.get()
     * }</pre>
     */
    public Mutability mutability$get(Ctx ctx, boolean async) {
        return switch ($mut()) {
            case 0  -> Mutability.Constant.$INSTANCE;
            case 1  -> Mutability.Persistent.$INSTANCE;
            case 2  -> Mutability.Fixed.$INSTANCE;
            case 3  -> Mutability.Mutable.$INSTANCE;
            default -> throw new IllegalStateException();
        };
    }

    public abstract Iterator iterator(Ctx ctx, boolean async);

    // ----- Array internals -----------------------------------------------------------------------

    /**
     * A delegate for handling all special situations and features.
     *
     * <p>Subclasses aren't intended to use this accessor. Instead, this accessor simply enables
     * each subclass to expose its delegate to this base class, and the base class doesn't implement
     * any of the "hot" methods using this, so the virtual cost is irrelevant. Subclasses implement
     * the "hot" methods using that field directly, so when the array type is known at JIT time, the
     * code can be generated not against this Array class, but rather against a specific subclass,
     * relying on the JVM's inline cache to avoid virtual calls for the common case, and accepting
     * the virtual call cost for delegate arrays (slices and/or huge arrays).
     */
    protected Array $delegate() {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * The storage for the contents of this array. It should never be the case that an array has
     * both a non-null "$delegate()" and a non-null "$storage()".
     */
    protected java.lang.Object $storage() {
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * @return the configured capacity of this array; this value only has meaning up to the point
     *         where storage is allocated
     */
    protected long $capCfg(Ctx ctx) {
        long cap = $hashEtc & $CAP_MASK;
        return $isImmut() ? 0 : cap == 0 ? $MIN_CAP : cap;
    }

    /**
     * Configure the size that will be pre-allocated for the array when storage is first allocated.
     *
     * <p>If the Array is immutable, then this method should never be called.
     *
     * @param cap the capacity value to use when storage is first allocated
     */
    protected void $capCfg(Ctx ctx, long cap) {
        // this internal method must only be called when no storage has been allocated
        assert $delegate() == null && $storage() == null && !$isImmut();
        $hashEtc = ($hashEtc & ~$CAP_MASK) | (cap & $CAP_MASK);
    }

    protected int $elementCapacity(int javaArrayLength) {
        // base class assumes 1:1
        return javaArrayLength;
    }

    protected int $javaArrayLength(int elementCapacity) {
        // base class assumes 1:1
        return elementCapacity;
    }

    protected abstract boolean $growInPlace(Ctx ctx, long minCap);

    protected abstract void $growHuge(Ctx ctx, long cap);

    protected abstract void $shrinkToSize(Ctx ctx);

    /**
     * @return one of {@link #$MUTABLE}, {@link #$FIXED}, {@link #$PERSISTENT}, or {@link #$CONSTANT}
     */
    protected int $mut() {
        Array delegate = $delegate();
        return delegate == null ? ($sizeEtc >>> $MUT_SHIFT) : delegate.$mut();
    }

    /**
     * Store the mutability value for this Array. This implementation does not include any logic
     * from Array.x; it just stores the mutability value.
     *
     * @param mutability one of {@link #$MUTABLE}, {@link #$FIXED}, {@link #$PERSISTENT}, or
     *        {@link #$CONSTANT}
     */
    protected void $mut(int mutability) {
        Array delegate = $delegate();
        if (delegate == null) {
            $sizeEtc = ($sizeEtc & $SIZE_MASK) | (mutability << $MUT_SHIFT);
        } else {
            delegate.$mut(mutability);
        }
    }

    /**
     * @param size  the size to store
     */
    protected void $size(int size) {
        assert size >= 0 && size <= $SIZE_MASK;
        $sizeEtc = $sizeEtc & $MUT_MASK | size;
    }

    /**
     * Throw a {@link ReadOnly} exception if this array is not "inPlace" writable.
     */
    public void $ensureWriteable(Ctx ctx, boolean async) {
        if ($mut() < $FIXED) {
            ReadOnly ro = new ReadOnly(ctx);
            throw ro.$init(ctx, false, "");
        }
    }

    /**
     * @return true iff mutating array operations are in-place; false if the array is a "persistent"
     *         data structure, such that "mutating" operations result in a new array
     */
    protected final boolean $mutInPlace() {
        return $mut() >= $FIXED;
    }

    /**
     * @return true iff the array is "mutability==Fixed"
     */
    protected final boolean $mutFixed() {
        return $mut() == $FIXED;
    }

    /**
     * Insert storage for the specified number of elements at the specified index, shifting all
     * subsequent elements up by `count` indexes. The inserted elements should be assumed to be
     * unassigned, and must be assigned by the caller.
     *
     * <p>If the Array is immutable, then this method should never be called.
     *
     * @param ctx    the XVM context
     * @param index  the element index
     * @param count  the number of elements to insert
     */
    protected abstract void $insert(Ctx ctx, long index, long count);

    /**
     * Remove the element at the specified index, shifting all subsequent elements down by `count`
     * indexes.
     *
     * <p>If the Array is immutable, then this method should never be called.
     *
     * @param index  the element index
     * @param count  the number of elements to delete
     */
    protected abstract void $delete(Ctx ctx, long index, long count);

    public interface ArrayDelegate {
    }

    // ----- exception helpers ---------------------------------------------------------------------

    /**
     * Throw an exception for an invalid array index.
     *
     * @param ctx    the XVM context
     * @param index  an illegal index
     *
     * @return (never returns)
     *
     * @throws nException wrapping an {@link OutOfBounds}, always
     */
    protected nException $oob(Ctx ctx, long index) {
        if (index < 0) {
            throw Exception.$oob(ctx, "negative index: " + index);
        }
        throw Exception.$oob(ctx, "index: " + index + " (size=" + size$get$p(ctx, false) + ")");
    }

    /**
     * Throw an exception for an attempt to modify a read-only array.
     *
     * @param ctx  the XVM context
     *
     * @return (never returns)
     *
     * @throws nException wrapping a {@link ReadOnly}, always
     */
    protected nException $ro(Ctx ctx) {
        throw Exception.$ro(ctx, "array mutability=" + $mutDesc());
    }

    // ----- debugging support ---------------------------------------------------------------------

    public java.lang.String $mutDesc() {
        return switch ($mut()) {
            case $CONSTANT   -> "Constant";
            case $PERSISTENT -> "Persistent";
            case $FIXED      -> "Fixed";
            case $MUTABLE    -> "Mutable";
            default          -> throw new IllegalStateException();
        };
    }

    @Override public java.lang.String toString() {
        // TODO keep it small, show relevant info like size, type, a few elements ...
        return "Array";
    }
}
