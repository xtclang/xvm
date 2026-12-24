package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.Boolean;
import org.xtclang.ecstasy.Const;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native representation of `ecstasy.reflect.Type`.
 */
@JitGenerated
public interface Type extends Const {

    // ----- constructor helpers -------------------------------------------------------------------

    /**
     * {@code conditional function DataType(Struct) structConstructor(OuterType? outer = Null)}
     */
    Boolean structConstructor(Ctx ctx, Type OuterType, Object outer);

    // ----- state representation ------------------------------------------------------------------

    /**
     * The native implementation of the property:
     * {@code @RO TypeSystem typeSystem}.
     */
    TypeSystem typeSystem$get(Ctx ctx);

    /**
     * The native implementation of the property:
     * {@code @RO Form form}.
     */
    TypeTemplate.Form form$get(Ctx ctx);

    /**
     * The native implementation of the property
     * {@code @RO Property<DataType>[] constants}.
     */
    ArrayᐸObjectᐳ constants$get(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Class<DataType> fromClass()}.
     */
    @JitName
    @JitGenerated
    boolean fromClass$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Property fromProperty()}.
     */
    @JitName
    @JitGenerated
    boolean fromProperty$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Type!<> modifying()}.
     */
    @JitName
    @JitGenerated
    boolean modifying$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional (Type!<>, Type!<>) relational()}.
     */
    @JitName
    @JitGenerated
    boolean relational$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional String named()}.
     */
    @JitName
    @JitGenerated
    boolean named$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Type!<> contained()}.
     */
    @JitName
    @JitGenerated
    boolean contained$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Access accessSpecified()}.
     */
    @JitName
    @JitGenerated
    boolean accessSpecified$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Annotation annotated()}.
     */
    @JitName
    @JitGenerated
    boolean annotated$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Type!<>[] parameterized()}.
     */
    @JitName
    @JitGenerated
    boolean parameterized$p(Ctx ctx);

    /**
     * The primitive getter for the property:
     * {@code @RO Boolean recursive}.
     */
    @JitGenerated
    boolean recursive$get$p(Ctx ctx);

    /**
     * The primitive getter for the property:
     * {@code @RO Boolean explicitlyImmutable}.
     */
    @JitGenerated
    boolean explicitlyImmutable$get$p(Ctx ctx);

    /**
     * The native implementation of the method:
     * {@code Type!<> purify()}.
     */
    @JitName
    @JitGenerated
    nType purify(Ctx ctx);

    /**
     * The primitive getter for the property:
     * {@code @RO TypeTemplate template}.
     */
    @JitGenerated
    TypeTemplate template$get(Ctx ctx);

    @JitName
    @JitGenerated
    default boolean hashed$p(Ctx ctx) {
        return false;
    }

    // ----- type operations -----------------------------------------------------------------------

    /**
     * The primitive implementation of the method
     * {@code Boolean isA(Type!<> that)}.
     */
    @JitName
    @JitGenerated
    boolean isA$p(Ctx ctx, nType other);

    /**
     * The primitive implementation of the method
     * {@code conditional Type!<> isNullable()}.
     */
    @JitName
    @JitGenerated
    boolean isNullable$p(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Type!<> resolveFormalType(String typeName)}.
     */
    @JitName
    @JitGenerated
    boolean resolveFormalType$p(Ctx ctx, String typeName);

    /**
     * The native implementation of the method
     * {@code Type!<> parameterize(Type!<>[] paramTypes = [])}.
     */
    @JitName
    @JitGenerated
    nType parameterize(Ctx ctx, ArrayᐸObjectᐳ paramTypes);

    /**
     * The native implementation of the method
     * {@code Type!<> annotate(Annotation anno)}.
     */
    @JitName
    @JitGenerated
    nType annotate(Ctx ctx, Annotation anno);

    /**
     * The native implementation of the method
     * {@code @Op("+") Type!<> add(Type!<> that)}.
     */
    @JitName
    @JitGenerated
    nType add(Ctx ctx, nType other);

    /**
     * The native implementation of the method
     * {@code @Op("|") Type!<> or(Type!<> that)}.
     */
    @JitName
    @JitGenerated
    nType or(Ctx ctx, nType other);

    /**
     * The native implementation of the method
     * {@code @Op("&") Type!<> and(Type!<> that)}.
     */
    @JitName
    @JitGenerated
    nType and(Ctx ctx, nType other);

    /**
     * The native implementation of the method
     * {@code @Op("+") Type!<> add(Type!<> that)}.
     */
    @JitName
    @JitGenerated
    nType sub(Ctx ctx, nType other);

    @JitName
    default AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        return appendTo(ctx, appender, Boolean.False.$INSTANCE);
    }

    @JitName
    @JitGenerated
    default AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender, Boolean insideUnion) {
        return appender;
    }
}
