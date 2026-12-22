package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native representation of {@code }ecstasy.reflect.Property}.
 */
@JitGenerated
public interface Property extends Ref {
    /**
     * The native getter for the Referent property.
     */
    nType Referent$get(Ctx ctx);

    /**
     * The native implementation of the getter for the property
     * {@code @RO String name}.
     */
    String name$get(Ctx ctx);

    /**
     * The primitive implementation of the method
     * {@code conditional Referent isConstant()}.
     */
    @JitName
    boolean isConstant$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean readOnly}.
     */
    boolean readOnly$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean hasUnreachableSetter}.
     */
    boolean hasUnreachableSetter$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean formal}.
     */
    boolean formal$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean hasField}.
     */
    boolean hasField$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean injected}.
     */
    boolean injected$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean lazy}.
     */
    boolean lazy$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean atomic}.
     */
    boolean atomic$get$p(Ctx ctx);

    /**
     * The primitive implementation of the getter for the property
     * {@code @RO Boolean abstract}.
     */
    boolean abstract$get$p(Ctx ctx);

    /**
     * The native implementation of the method
     * {@code Implementation of(Target target)}.
     */
    @JitName
    Ref of(Ctx ctx, Object target);

    /**
     * The primitive implementation of the method
     * {@code conditional Target isOrigin(Ref ref)}.
     */
    @JitName
    boolean isOrigin$p(Ctx ctx, Ref ref);
}
