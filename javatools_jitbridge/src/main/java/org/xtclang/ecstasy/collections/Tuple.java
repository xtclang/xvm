package org.xtclang.ecstasy.collections;

import org.xtclang.ecstasy.Boolean;
import org.xtclang.ecstasy.nObject;
import org.xtclang.ecstasy.nTuple;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;
import org.xtclang.ecstasy.RangeᐸInt64ᐳ;

import org.xtclang.ecstasy.reflect.Ref;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native implementation for `ecstasy.collections.Tuple`.
 */
@JitGenerated
public interface Tuple {
    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     static <CompileType extends Tuple> Boolean equals(CompileType value1, CompileType value2)
     * }</pre>
     */
    @JitName
    static boolean equals$p(Ctx ctx, boolean async, nType type, nTuple value1, nTuple value2) {
        if (value1 == value2) {
            return true;
        }

        nObject[] values1 = value1.$values;
        nObject[] values2 = value2.$values;
        int       count   = values1.length;
        if (count != values2.length) {
            return false;
        }

        TypeConstant[] types1 = value1.$type.getParamTypesArray();
        TypeConstant[] types2 = value2.$type.getParamTypesArray();
        TypeConstant   object = ctx.pool().typeObject();
        for (int i = 0; i < count; i++) {
            nObject element1 = values1[i];
            nObject element2 = values2[i];
            if (element1 == element2) {
                continue;
            }
            if (element1 == Nullable.Null.$INSTANCE || element2 == Nullable.Null.$INSTANCE) {
                return false;
            }

            TypeConstant type1 = (i < types1.length ? types1[i] : object).removeNullable();
            TypeConstant type2 = (i < types2.length ? types2[i] : object).removeNullable();
            if (!type1.equals(type2) ||
                    !nType.$ensureType(ctx, false, type1).equals$p(ctx, false, element1,
                            element2)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Int size;
     * }</pre>
     */
    long size$get$p(Ctx ctx);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     <Element> Tuple!<> add(Element value)
     * }</pre>
     */
    @JitName
    nTuple add(Ctx ctx, nType elementType, Object value);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Tuple!<> addAll(Tuple!<> that)
     * }</pre>
     */
    @JitName
    nTuple addAll(Ctx ctx, nTuple that);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Ref<Object> elementAt(Int index)
     * }</pre>
     */
    @JitName
    Ref elementAt$p(Ctx ctx, long index);

    /**
     * Primitive implementation of:
     *
     * <pre>{@code
     *     immutable Tuple freeze(Boolean inPlace = False)
     * }</pre>
     */
    @JitName
    nTuple freeze$p(Ctx ctx, boolean inPlace, boolean inPlace$dflt);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Object getElement(Int index)
     * }</pre>
     */
    @JitName
    Object getElement$p(Ctx ctx, long index);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Tuple!<> remove(Int index)
     * }</pre>
     */
    @JitName
    nTuple remove$p(Ctx ctx, long index);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Tuple!<> removeAll(Interval<Int> interval)
     * }</pre>
     */
    @JitName
    @JitGenerated
    nTuple removeAll(Ctx ctx, RangeᐸInt64ᐳ interval);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Tuple replace(Int index, Object value)
     * }</pre>
     */
    @JitName
    nTuple replace$p(Ctx ctx, long index, Object value);

    /**
     * Native implementation of:
     *
     * <pre>{@code
     *     Tuple!<> slice(Range<Int> interval)
     * }</pre>
     */
    @JitName
    nTuple slice(Ctx ctx, RangeᐸInt64ᐳ interval);
}
