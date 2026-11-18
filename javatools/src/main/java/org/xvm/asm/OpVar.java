package org.xvm.asm;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;

import org.xvm.asm.constants.StringConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.UnassignedTypeConstant;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.Builder;
import org.xvm.javajit.JitMethodDesc;

import org.xvm.javajit.RegisterInfo;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ServiceContext;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.collections.xArray;

import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_void;

import static java.lang.constant.ConstantDescs.INIT_NAME;
import static org.xvm.javajit.Builder.CD_Ctx;
import static org.xvm.javajit.Builder.CD_TypeConstant;
import static org.xvm.javajit.Builder.CD_nObject;
import static org.xvm.javajit.Builder.CD_nTuple;
import static org.xvm.javajit.Builder.MD_xvmVoid;
import static org.xvm.javajit.Builder.md;
import static org.xvm.javajit.Builder.mdx;

import static org.xvm.util.Handy.readPackedInt;
import static org.xvm.util.Handy.writePackedLong;

/**
 * Base class for all "VAR" ops.
 */
public abstract class OpVar
        extends Op {
    /**
     * Construct a variable that corresponds to the specified register.
     *
     * @param reg  the register for the variable
     */
    protected OpVar(Register reg) {
        assert reg != null;
        m_reg = reg;
    }

    /**
     * Deserialization constructor.
     *
     * @param in      the DataInput to read from
     * @param aconst  an array of constants used within the method
     */
    protected OpVar(DataInput in, Constant[] aconst)
            throws IOException {
        if (isTypeAware()) {
            m_nType = readPackedInt(in);
        }
    }

    @Override
    public void write(DataOutput out, ConstantRegistry registry)
            throws IOException {
        super.write(out, registry);

        if (isTypeAware()) {
            m_nType = encodeArgument(getRegisterType(), registry);

            writePackedLong(out, m_nType);
        }
    }

    /**
     * @param aconst  (optional) an array of constants to retrieve constants by index from
     *
     * @return the variable name, iff the variable has a name (otherwise null)
     */
    protected String getName(Constant[] aconst) {
        return null;
    }

    /**
     * @return the variable name based on any of the present information
     */
    protected String getName(Constant[] aconst, StringConstant constName, int nNameId) {
        if (constName != null) {
            return constName.getValue();
        }

        if (aconst != null) {
            return ((StringConstant) aconst[convertId(nNameId)]).getValue();
        }

        // we cannot use Argument.toIdString(), since it returns a quoted string
        try {
            if (nNameId <= Op.CONSTANT_OFFSET) {
                ServiceContext context = ServiceContext.getCurrentContext();
                if (context != null) {
                    return ((StringConstant) context.getCurrentFrame().
                            localConstants()[convertId(nNameId)]).getValue();
                }
            }
        } catch (Throwable ignore) {}

        return "?";
    }

    /**
     * @param aconst  (optional) an array of constants to retrieve constants by index from
     *
     * @return the variable type
     */
    protected TypeConstant getType(Constant[] aconst) {
        return m_reg == null
                ? (TypeConstant) aconst[convertId(m_nType)]
                : m_reg.getType();
    }

    /**
     * @return true iff this op carries the type information
     */
    protected boolean isTypeAware() {
        // majority of Var_* op-codes carry the type; only Var_C and Var_CN don't
        return true;
    }

    /**
     * Helper method to calculate a TypeComposition for a sequence array.
     *
     * @param frame     the current frame
     * @param typeList  the sequence type
     *
     * @return the corresponding array class composition
     */
    protected TypeComposition getArrayClass(Frame frame, TypeConstant typeList) {
        ServiceContext  context  = frame.f_context;
        TypeComposition clzArray = (TypeComposition) context.getOpInfo(this, Category.Composition);
        TypeConstant    typePrev = (TypeConstant)    context.getOpInfo(this, Category.Type);

        if (clzArray == null || !typeList.equals(typePrev)) {
            TypeConstant typeEl = typeList.resolveGenericType("Element");

            clzArray = xArray.INSTANCE.ensureParameterizedClass(context.f_container, typeEl);

            context.setOpInfo(this, Category.Composition, clzArray);
            context.setOpInfo(this, Category.Type, typeList);
        }

        return clzArray;
    }

    /**
     * Note: Used only during compilation.
     *
     * @return the type of the register
     */
    public TypeConstant getRegisterType() {
        return m_reg.isVar()
                ? m_reg.ensureRegType(!m_reg.isWritable())
                : m_reg.getType();
    }

    /**
     * Note: Used only during compilation.
     *
     * @return the Register that holds the variable's value
     */
    public Register getRegister() {
        return m_reg;
    }

    @Override
    public void resetSimulation() {
        resetRegister(m_reg);
    }

    @Override
    public void simulate(Scope scope) {
        m_nVar = m_reg == null
                ? scope.allocVar()
                : m_reg.assignIndex(scope.allocVar());
    }

    @Override
    public void registerConstants(ConstantRegistry registry) {
        m_reg.registerConstants(registry);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(super.toString());

        String sName = getName(null);
        if (sName != null) {
            sb.append(' ')
              .append(sName)
              .append(',');
        }

        if (isTypeAware()) {
            sb.append(' ')
              .append(Argument.toIdString(null, m_nType))
              .append(',');
        }

        sb.append(' ');
        if (m_reg == null) {
            sb.append('#').append(m_nVar);
        } else {
            sb.append(m_reg);
        }

        return sb.toString();
    }

    // ----- JIT support ---------------------------------------------------------------------------

    @Override
    public void computeTypes(BuildContext bctx) {
        if (isTypeAware()) {
            TypeConstant typeVar = switch (getOpCode()) {
                case OP_VAR, OP_VAR_P, OP_VAR_N ->
                    new UnassignedTypeConstant(bctx.getTypeConstant(m_nType));

                case OP_VAR_I, OP_VAR_IN, OP_VAR_S, OP_VAR_SN, OP_VAR_T, OP_VAR_TN ->
                    bctx.getTypeConstant(m_nType);

                case OP_VAR_D, OP_VAR_DN ->
                    bctx.getTypeConstant(m_nType).getParamType(0);

                default -> throw new UnsupportedOperationException(Op.toName(getOpCode()));
            };

            bctx.typeMatrix.declare(getAddress(), m_nVar, typeVar);
        } else {
            throw new UnsupportedOperationException(Op.toName(getOpCode()));
        }
    }

    /**
     * Build an array variable (for VAR_S, VAR_SN).
     *
     * @param anArgValue  the array of values to add to the new array
     * @param sName       the name of the variable, or empty string for unnamed
     */
    protected int buildArray(BuildContext bctx, CodeBuilder code, int[] anArgValue, String sName) {
        TypeConstant  type    = bctx.getTypeConstant(m_nType);
        TypeConstant  typeEl  = type.getParamType(0);
        RegisterInfo  reg     = bctx.introduceRegister(code, m_nVar, type, sName);
        ClassDesc     cdArray = reg.cd();
        boolean       fOpt    = !typeEl.isNullable() && typeEl.isJitPrimitive(); // TODO: support for Int?[]
        TypeConstant  typeArg = fOpt ? typeEl : bctx.pool().typeObject();        // TODO: support for L1 specialization
        JitMethodDesc jmdAdd  = JitMethodDesc.of(bctx.builder, type, JitMethodDesc.JMD_VIRTUAL,
                new TypeConstant[] {typeArg}, new TypeConstant[] {type}, 1);

        assert fOpt == jmdAdd.isOptimized;

        bctx.loadCtx(code);
        bctx.loadTypeConstant(code, type.removeImmutable());
        code.loadConstant((long) anArgValue.length)
                .iconst_0()
                .invokestatic(cdArray, "$new$p", mdx(cdArray, CD_TypeConstant, CD_long, CD_boolean));

        for (int nArg : anArgValue) {
            code.dup();
            bctx.loadCtx(code);
            bctx.loadCallArguments(code, jmdAdd, new int[] {nArg});

            if (fOpt) {
                code.invokevirtual(cdArray, "add$p", jmdAdd.optimizedMD);
            } else {
                code.invokevirtual(cdArray, "add", jmdAdd.standardMD);
            }
            code.pop();
        }

        if (type.isImmutable()) {
            code.dup();
            bctx.loadCtx(code);
            code.invokevirtual(cdArray, "$makeImmut", MD_xvmVoid);
        }

        reg.store(bctx, code, type);
        return -1;
    }

    /**
     * Build a Tuple variable (for VAR_T, VAR_TN).
     *
     * @param anArgValue  the array of values to add to the new array
     * @param sName       the name of the variable, or empty string for unnamed
     */
    protected int buildTuple(BuildContext bctx, CodeBuilder code, int[] anArgValue, String sName) {
        TypeConstant type = bctx.getTypeConstant(m_nType);
        RegisterInfo reg  = bctx.introduceRegister(code, m_nVar, type, sName);

        // new nTuple(ctx, type, values)
        code.new_(CD_nTuple)
            .dup();
        bctx.loadCtxOnly(code);
        bctx.loadTypeConstant(code, type);
        code.loadConstant(anArgValue.length)
            .anewarray(CD_nObject);

        for (int i = 0; i < anArgValue.length; i++) {
            code.dup()
                .loadConstant(i);

            RegisterInfo arg = bctx.loadArgument(code, anArgValue[i]);
            if (arg.flavor().isOptimized) {
                Builder.box(code, arg);
            } else if (arg.type().isJitCCInterface(bctx.typeSystem)) {
                code.checkcast(CD_nObject);
            }
            code.aastore();
        }
        code.invokespecial(CD_nTuple, INIT_NAME,
                md(CD_void, CD_Ctx, CD_TypeConstant, CD_nObject.arrayType()));
        reg.store(bctx, code, type);
        return -1;
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The register that the VAR op is responsible for creating.
     */
    protected transient Register m_reg;

    /**
     * The var index.
     */
    protected transient int m_nVar = -1;

    /**
     * The type constant id.
     */
    protected int m_nType;

    // categories for cached info
    enum Category {Composition, Type}
}
