package org.xvm.javajit.registers;

import java.lang.classfile.CodeBuilder;

import java.lang.constant.ClassDesc;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.Builder;
import org.xvm.javajit.JitFlavor;
import org.xvm.javajit.JitTypeDesc;
import org.xvm.javajit.RegisterInfo;

import static java.lang.constant.ConstantDescs.CD_void;

import static org.xvm.javajit.Builder.CD_Object;
import static org.xvm.javajit.Builder.CD_nRef;
import static org.xvm.javajit.Builder.MD_xvmObject;
import static org.xvm.javajit.Builder.mdx;

/**
 * A register that holds a Ref to an underlying value.
 */
public class Ref
        extends AbstractRegisterInfo {

    /**
     * @param bctx            the {@link BuildContext} associated with this register
     * @param regId           the register id
     * @param slot            the Java slot that holds the reference
     * @param name            the register name
     * @param isVar           true for a Var; false for a Ref
     * @param referentType    the {@link TypeConstant} for the referent
     * @param referentFlavor  the flavor of the referent type
     * @param scopeDepth      the scope depth this narrowed Ref was introduced at
     * @param origRef         if not null, the original Ref this Ref is narrowing
     */
    public Ref(BuildContext bctx, int regId, int slot, String name, boolean isVar,
               TypeConstant referentType, JitFlavor referentFlavor, int scopeDepth, Ref origRef) {
        super(regId, JitFlavor.Ref, referentType, CD_nRef, name);

        this.bctx           = bctx;
        this.slot           = slot;
        this.isVar          = isVar;
        this.referentFlavor = referentFlavor;
        this.scopeDepth     = scopeDepth;
        this.origRef        = origRef;
    }

    /**
     * Create an initial Ref.
     */
    public Ref(BuildContext bctx, int regId, int slot, String name, boolean isVar,
                  TypeConstant referentType, JitFlavor referentFlavor) {
        this(bctx, regId, slot, name, isVar, referentType, referentFlavor, 0, null);
    }

    @Override
    public int slot() {
        return slot;
    }

    /**
     * @return true iff this register represents a {@code Var}
     */
    public boolean isVar() {
        return isVar;
    }

    /**
     * @return the referent type in this view, which may be narrower than
     *         {@link #declaredReferentType()}
     */
    public TypeConstant referentType() {
        return type();
    }

    /**
     * Return the type of the storage shared by all narrowed views of this reference.
     */
    public TypeConstant declaredReferentType() {
        Ref ref = this;
        while (ref.origRef != null) {
            ref = ref.origRef;
        }
        return ref.referentType();
    }

    /**
     * @return the JIT flavor of the referent value on the Java stack
     */
    public JitFlavor referentFlavor() {
        return referentFlavor;
    }

    /**
     * @return the scope depth of this narrowing, or zero for the initial Ref
     */
    public int scopeDepth() {
        return scopeDepth;
    }

    /**
     * @return the Ref from which this view was narrowed, or null for the initial Ref
     */
    public Ref origRef() {
        return origRef;
    }

    /**
     * Narrow this Ref to the specified referent type.
     */
    public Ref narrow(TypeConstant narrowedType, int scopeDepth) {
        return new Ref(bctx, regId, slot, name, isVar, narrowedType, referentFlavor, scopeDepth, this);
    }

    @Override
    public boolean isSingle() {
        return true;
    }

    @Override
    public RegisterInfo load(CodeBuilder code) {
        ClassDesc referentCd = bctx.builder.getCCDesc(referentType());
        String    refName    = "⅋" + name;

        super.load(code);
        bctx.loadCtx(code);
        code.invokevirtual(CD_nRef, "get", MD_xvmObject);
        code.checkcast(referentCd);

        return switch (referentFlavor) {
            case Specific, Widened ->
                new SingleSlot(referentType(), referentFlavor, referentCd, refName);

            case Primitive -> {
                Builder.unbox(code, referentType());
                yield new SingleSlot(referentType(), referentFlavor,
                    JitTypeDesc.requireJavaPrimitive(referentType()), refName);
            }

            default -> throw new UnsupportedOperationException("flavor: " + referentFlavor);
        };
    }

    /**
     * Store the value on the Java stack as the referent. The first assignment creates the
     * reference using its declared referent type, even if this view is narrowed.
     *
     * @return this register if the value fits the current view, or a new view for the assigned type
     */
    @Override
    public RegisterInfo store(BuildContext bctx, CodeBuilder code, TypeConstant type) {
        // the actual value is on the Java stack
        switch (referentFlavor) {
            case Specific, Widened -> {}

            case Primitive
                -> Builder.box(code, referentType());

            default
                -> throw new UnsupportedOperationException("flavor: " + referentFlavor);
        }

        int tempSlot = bctx.storeTempValue(code, bctx.builder.getCCDesc(type));
        if (bctx.isAssigned(this)) {
            super.load(code); // nRef
            bctx.loadCtx(code)
                .aload(tempSlot)
                .invokevirtual(CD_nRef, "set", mdx(CD_void, CD_Object));

            if (!type.isA(referentType())) {
                return bctx.narrowRegister(code, origRef, type);
            }
        }
        else {
            // the Ref has not been created yet
            bctx.buildCreateRef(code, declaredReferentType(), isVar, () -> code.aload(tempSlot));
            code.astore(slot());
        }
        return this;
    }

    @Override
    public String toString() {
        return super.toString()
            + ", slot="       + slot
            + ", refFlavor="  + referentFlavor
            + ", scopeDepth=" + scopeDepth
            + (origRef == null ? "" : ", origRefType=" + origRef.referentType().getValueString());
    }

    private final BuildContext bctx;
    private final int          slot;
    private final boolean      isVar;
    private final JitFlavor    referentFlavor;
    private final int          scopeDepth;
    private final Ref          origRef;
}
