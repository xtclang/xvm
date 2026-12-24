package org.xvm.asm;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import org.xvm.asm.Constants.Access;
import org.xvm.asm.Component.Format;

import org.xvm.asm.constants.CastTypeConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.MethodBody;
import org.xvm.asm.constants.MethodBody.Implementation;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;
import org.xvm.asm.constants.UnionTypeConstant;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.Builder;
import org.xvm.javajit.JitCallDesc;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.RegisterInfo;
import org.xvm.javajit.TypeMatrix;
import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.builders.PropertyHosting;

import org.xvm.runtime.CallChain;
import org.xvm.runtime.CallChain.VirtualConstructorChain;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.PropertyComposition;
import org.xvm.runtime.ServiceContext;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.reflect.xRef.RefHandle;

import static org.xvm.util.Handy.readPackedInt;
import static org.xvm.util.Handy.writePackedLong;

/**
 * Common base for NVOK_ ops.
 */
public abstract class OpInvocable extends Op {
    /**
     * Construct an op based on the passed arguments.
     *
     * @param argTarget    the target Argument
     * @param constMethod  the method constant
     */
    protected OpInvocable(Argument argTarget, MethodConstant constMethod) {
        m_argTarget   = argTarget;
        m_constMethod = constMethod;
    }

    /**
     * Deserialization constructor.
     *
     * @param in      the DataInput to read from
     * @param aconst  an array of constants used within the method
     */
    protected OpInvocable(DataInput in, Constant[] aconst)
            throws IOException {
        m_nTarget   = readPackedInt(in);
        m_nMethodId = readPackedInt(in);
    }

    @Override
    public void write(DataOutput out, ConstantRegistry registry)
            throws IOException {
        super.write(out, registry);

        if (m_argTarget != null) {
            m_nTarget = encodeArgument(m_argTarget, registry);
            m_nMethodId = encodeArgument(m_constMethod, registry);
        }

        writePackedLong(out, m_nTarget);
        writePackedLong(out, m_nMethodId);
    }

    /**
     * A "virtual constant" indicating whether or not this op has multiple return values.
     *
     * @return true iff the op has multiple return values.
     */
    protected boolean isMultiReturn() {
        return false;
    }

    /**
     * @return true iff the op packages the callee's return values into a Tuple.
     */
    protected boolean isTupleReturn() {
        return false;
    }

    /**
     * @return the method that this op invokes, as the specified frame has it
     */
    public MethodConstant getInvokedMethod(Frame frame) {
        return frame.getConstant(m_nMethodId, MethodConstant.class);
    }

    @Override
    public void resetSimulation() {
        if (isMultiReturn()) {
            resetRegisters(m_aArgReturn);
        } else {
            resetRegister(m_argReturn);
        }
    }

    @Override
    public void simulate(Scope scope) {
        if (isMultiReturn()) {
            checkNextRegisters(scope, m_aArgReturn, m_anRetValue);
        } else {
            checkNextRegister(scope, m_argReturn, m_nRetValue);
        }
    }

    @Override
    public void registerConstants(ConstantRegistry registry) {
        m_argTarget = registerArgument(m_argTarget, registry);
        m_constMethod = (MethodConstant) registerArgument(m_constMethod, registry);

        if (isMultiReturn()) {
            registerArguments(m_aArgReturn, registry);
        } else {
            m_argReturn = registerArgument(m_argReturn, registry);
        }
    }

    // helper methods
    protected CallChain getCallChain(Frame frame, ObjectHandle hTarget) {
        ServiceContext  context   = frame.f_context;
        CallChain       chain     = (CallChain) context.getOpInfo(this, Category.Chain);
        TypeComposition clazzPrev = (TypeComposition) context.getOpInfo(this, Category.Composition);
        TypeComposition clazz     = hTarget.getComposition();

        if (chain != null && clazz == clazzPrev) {
            return chain;
        }

        context.setOpInfo(this, Category.Composition, clazz);

        MethodConstant  idMethod = frame.getConstant(m_nMethodId, MethodConstant.class);
        MethodStructure method   = (MethodStructure) idMethod.getComponent();

        m_constMethod = idMethod; // used by "toString()" only

        if (method != null && method.getAccess() == Access.PRIVATE) {
            chain = new CallChain(method);

            context.setOpInfo(this, Category.Chain, chain);
            return chain;
        }

        if (idMethod.getName().equals("construct")) {
            chain = new VirtualConstructorChain(frame.poolContext(), idMethod, hTarget);
            context.setOpInfo(this, Category.Chain, chain);
            return chain;
        }

        PropertyConstant idProp = clazz instanceof PropertyComposition
                ? null
                : checkPropertyAccessor(idMethod);
        if (idProp == null) {
            Object nid = idMethod.resolveNestedIdentity(
                    frame.poolContext(), frame.getGenericsResolver(true));

            chain = clazz.getMethodCallChain(nid);
            if (chain.isEmpty()) {
                if (hTarget instanceof RefHandle hRef && hRef.isProperty()) {
                    // this is likely an invocation on a dynamically created Ref for a non-inflated
                    // property; try to call the referent itself
                    chain = hRef.getReferentHolder().getComposition().getMethodCallChain(nid);
                } else {
                    // try an unresolved nid
                    chain = clazz.getMethodCallChain(
                            idMethod.resolveNestedIdentity(frame.poolContext(), null));
                }
            }
        } else {
            chain = "get".equals(idMethod.getName())
                    ? clazz.getPropertyGetterChain(idProp)
                    : clazz.getPropertySetterChain(idProp);
        }

        if (chain.isEmpty()) {
            return new CallChain.ExceptionChain(xException.makeHandle(frame,
                "Missing method \"" + idMethod.getValueString() +
                "\" on " + hTarget.getType().getValueString()));
        }

        context.setOpInfo(this, Category.Chain, chain);
        return chain;
    }

    /**
     * Ensure that register for the return value is allocated.
     *
     * TODO: the register type should be injected by the compiler/verifier
     */
    protected void checkReturnRegister(Frame frame, ObjectHandle hTarget) {
        assert !isMultiReturn();

        if (frame.isNextRegister(m_nRetValue)) {
            frame.introduceMethodReturnVar(m_nRetValue, m_nMethodId, 0);
        }
    }

    /**
     * Ensure that register for the return Tuple value is allocated.
     *
     * TODO: the register type should be injected by the compiler/verifier
     */
    protected void checkReturnTupleRegister(Frame frame, ObjectHandle hTarget) {
        assert !isMultiReturn();

        if (frame.isNextRegister(m_nRetValue)) {
            frame.introduceMethodReturnVar(m_nRetValue, m_nMethodId, -1);
        }
    }

    /**
     * Ensure that registers for the return values are allocated.
     *
     * TODO: the register types should be injected by the compiler/verifier
     */
    protected void checkReturnRegisters(Frame frame, ObjectHandle hTarget) {
        assert isMultiReturn();

        int[] anRet = m_anRetValue;
        for (int i = 0, c = anRet.length; i < c; i++) {
            if (frame.isNextRegister(anRet[i])) {
                frame.introduceMethodReturnVar(anRet[i], m_nMethodId, i);
            }
        }
    }

    /**
     * Check if the specified method represents a property accessor. Note that the actual accessor
     * signature could be "extended" from a canonical signature by adding default arguments or
     * augmenting the return types.
     *
     * @param idMethod  the method constant
     *
     * @return the corresponding PropertyConstant or null
     */
    private PropertyConstant checkPropertyAccessor(MethodConstant idMethod) {
        IdentityConstant idParent = idMethod.getNamespace();
        if (idParent instanceof PropertyConstant idProp) {
            SignatureConstant sig   = idMethod.getSignature();
            String            sName = sig.getName();

            if ("get".equals(sName) && sig.getRawReturns()[0].isA(idProp.getType())) {
                return idProp;
            }

            if ("set".equals(sName) && sig.getRawParams()[0].isA(idProp.getType())) {
                return idProp;
            }
        }
        return null;
    }

    @Override
    public String toString() {
        return super.toString() + ' ' + getTargetString() + '.' + getMethodString() +
                '(' + getParamsString() + ") -> " + getReturnsString();
    }
    protected String getTargetString() {
        return Argument.toIdString(m_argTarget, m_nTarget);
    }
    protected String getMethodString() {
        return Argument.toIdString(m_constMethod, m_nMethodId);
    }
    protected String getParamsString() {
        return "";
    }
    protected static String getParamsString(int[] anArgValue, Argument[] aArgValue) {
        StringBuilder sb = new StringBuilder();
        int cArgNums = anArgValue == null ? 0 : anArgValue.length;
        int cArgRefs = aArgValue == null ? 0 : aArgValue.length;
        for (int i = 0, c = Math.max(cArgNums, cArgRefs); i < c; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(Argument.toIdString(i < cArgRefs ? aArgValue[i] : null,
                                          i < cArgNums ? anArgValue[i] : Register.UNKNOWN));
        }
        return sb.toString();
    }
    protected String getReturnsString() {
        if (m_anRetValue != null || m_aArgReturn != null) {
            // multi-return
            StringBuilder sb = new StringBuilder();
            int cArgNums = m_anRetValue == null ? 0 : m_anRetValue.length;
            int cArgRefs = m_aArgReturn == null ? 0 : m_aArgReturn.length;
            for (int i = 0, c = Math.max(cArgNums, cArgRefs); i < c; ++i) {
                sb.append(i == 0 ? "(" : ", ")
                  .append(Argument.toIdString(i < cArgRefs ? m_aArgReturn[i] : null,
                                              i < cArgNums ? m_anRetValue[i] : Register.UNKNOWN));
            }
            return sb.append(')').toString();
        }

        if (m_nRetValue != A_IGNORE || m_argReturn != null) {
            return Argument.toIdString(m_argReturn, m_nRetValue);
        }

        return "void";
    }

    // ----- JIT support ---------------------------------------------------------------------------

    /**
     * ComputeType support for NVOK_ ops.
     */
    public void computeInvokeTypes(BuildContext bctx, int[] anArgValue) {
        TypeMatrix tmx = bctx.typeMatrix;

        if (m_nRetValue == A_IGNORE && m_anRetValue == null) {
            // no return - no type change
            tmx.follow(getAddress());
            return;
        }

        ConstantPool pool       = bctx.pool();
        TypeConstant typeTarget = bctx.getArgumentType(m_nTarget);
        if (m_nTarget == A_THIS || m_nTarget == A_STRUCT) {
            // apply branch narrowing to the resolved receiver, not the declaration's formal type;
            // e.g. List<Char>.SubList must retain its Char parent parameter
            TypeConstant typeNarrow = tmx.augmentPropertyType(bctx.thisType.removeAccess(), getAddress());

            typeTarget = typeTarget.removeAccess().combine(pool, typeNarrow).
                    ensureAccess(typeTarget.getAccess()); // PRIVATE or STRUCT
        }

        MethodInfo        infoMethod = computeMethodInfo(bctx, typeTarget);
        SignatureConstant sig        = infoMethod.getSignature();

        if (sig.containsAutoNarrowing(true)) {
            sig = sig.resolveAutoNarrowing(pool, typeTarget, null);
        }

        if (sig.containsTypeParameters()) {
            MethodStructure method = (MethodStructure) infoMethod.getIdentity().getComponent();
            assert method != null;
            sig = sig.resolveGenericTypes(pool, bctx.createTypeResolver(method, anArgValue));
        }

        TypeConstant[] atypeResult = sig.getRawReturns();
        if (isMultiReturn()) {
            tmx.assignAll(getAddress(), m_anRetValue, atypeResult);
        } else {
            TypeConstant typeResult = isTupleReturn()
                    ? pool.ensureTupleType(atypeResult)
                    : atypeResult[0];
            if (typeResult.isTuple()) {
                // a Tuple method can declare Tuple!<> while the compiler infers a more precise
                // type for the destination register
                TypeConstant typeDest = bctx.getArgumentType(m_nRetValue);
                if (typeDest != null && typeDest.isA(typeResult)) {
                    typeResult = typeDest;
                }
            }
            tmx.assign(getAddress(), m_nRetValue, typeResult);
        }
    }

    protected int buildInvoke(BuildContext bctx, CodeBuilder code, int[] anArgValue) {
        // load the "this" (which can be the primitive form) onto the JVM stack
        RegisterInfo regTarget  = bctx.loadArgument(code, m_nTarget);
        ClassDesc    cdTarget   = regTarget.cd();
        TypeConstant typeTarget = regTarget.type();
        TypeInfo     infoTarget = bctx.getTypeInfo(typeTarget);
        MethodInfo   infoMethod = computeMethodInfo(bctx, typeTarget);

        MethodBody bodyHead = infoMethod.getHead();
        if (bodyHead.isUnion()) {
            if (typeTarget instanceof CastTypeConstant typeCast) {
                typeTarget = typeCast.getUnderlyingType();
            }
            if (typeTarget instanceof UnionTypeConstant typeUnion) {
                if (regTarget.flavor().isOptimized) {
                    // union dispatch tests the boxed value, including the nullable extension flag
                    Builder.box(code, regTarget);
                    cdTarget = Builder.CD_Object;
                }
                int   slotTarget = bctx.storeTempValue(code, cdTarget);
                Label labelEnd   = code.newLabel();

                buildInvokeBranch(bctx, code, cdTarget, slotTarget, typeUnion.getUnderlyingType(),
                        bodyHead.getUnionLeft(), labelEnd, anArgValue);
                buildInvokeBranch(bctx, code, cdTarget, slotTarget, typeUnion.getUnderlyingType2(),
                        bodyHead.getUnionRight(), labelEnd, anArgValue);

                Builder.throwTypeMismatch(code, typeUnion.getValueString(), bctx.ctxSlot(code));
                code.labelBinding(labelEnd);
                return -1;
            }
            throw new IllegalStateException("Union method target is not a union type: " + typeTarget);
        }

        buildSingleInvoke(bctx, code, cdTarget, typeTarget, infoTarget,
                regTarget.flavor().isOptimized, infoMethod, anArgValue);
        return -1;
    }

    private void buildInvokeBranch(BuildContext bctx, CodeBuilder code, ClassDesc cdTarget,
                                   int slotTarget, TypeConstant typeTarget, MethodInfo infoMethod,
                                   Label labelEnd, int[] anArgValue) {
        MethodBody bodyHead = infoMethod.getHead();
        if (bodyHead.isUnion()) {
            if (typeTarget instanceof CastTypeConstant typeCast) {
                typeTarget = typeCast.getUnderlyingType();
            }
            if (typeTarget instanceof UnionTypeConstant typeUnion) {
                buildInvokeBranch(bctx, code, cdTarget, slotTarget, typeUnion.getUnderlyingType(),
                        bodyHead.getUnionLeft(), labelEnd, anArgValue);
                buildInvokeBranch(bctx, code, cdTarget, slotTarget, typeUnion.getUnderlyingType2(),
                        bodyHead.getUnionRight(), labelEnd, anArgValue);
                return;
            }
            throw new IllegalStateException("Union method branch is not a union type: " + typeTarget);
        }

        ClassDesc cdPart    = bctx.builder.getCCDesc(typeTarget);
        Label     labelNext = code.newLabel();

        Builder.load(code, cdTarget, slotTarget);
        code.dup()
            .instanceOf(cdPart)
            .ifeq(labelNext)
            .checkcast(cdPart);

        buildSingleInvoke(bctx, code, cdPart, typeTarget, bctx.getTypeInfo(typeTarget), false,
            infoMethod, anArgValue);
        code.goto_(labelEnd);
        code.labelBinding(labelNext)
            .pop();
    }

    /**
     * The "this" (which can be the primitive form) is already on the JVM stack.
     *
     * @param fUnboxed  true iff the target value has already been unboxed (optimized)
     */
    private void buildSingleInvoke(BuildContext bctx, CodeBuilder code, ClassDesc cdTarget,
                                   TypeConstant typeTarget, TypeInfo infoTarget, boolean fUnboxed,
                                   MethodInfo infoMethod, int[] anArgValue) {
        TypeSystem      ts         = bctx.typeSystem;
        MethodBody      bodyHead   = infoMethod.getHead();
        TypeConstant    typeInvoke = typeTarget;
        JitInfo         jitInvoke  = typeInvoke.ensureJitInfo(ts);
        ClassDesc       cdInvoke   = cdTarget;
        MethodConstant  methodId   = bctx.getConstant(m_nMethodId, MethodConstant.class);
        PropertyHosting hosting    = bctx.getPropertyHosting(typeTarget);
        boolean         isPropCall = hosting != null && hosting.findMethod(methodId) != null;
        JitCallDesc     call;

        if (isPropCall) {
            call = hosting.resolveCall(infoMethod);
        } else {
            // Test<String>.size() is supplied by MixS and is absent from central Test.
            TypeConstant typeJit = jitInvoke.jitType();
            if (typeJit.isAnnotated() || bodyHead.isMixin() && !typeJit.equals(jitInvoke.jccType())) {
                // annotated targets are widened; dispatch through the declaring callable contract
                typeInvoke = bodyHead.resolveDeclaringType(bctx.pool(), typeTarget);
                jitInvoke  = typeInvoke.ensureJitInfo(ts);
                cdInvoke   = jitInvoke.jccDesc();
                if (!cdInvoke.equals(cdTarget)) {
                    code.checkcast(cdInvoke);
                }
                infoTarget = bctx.getTypeInfo(typeInvoke);
            }

            if (bodyHead.getImplementation() == Implementation.FromInto) {
                TypeConstant typeOwner = methodId.getNamespace().getType();
                if (!typeOwner.equals(typeTarget)) {
                    typeInvoke = typeOwner;
                    jitInvoke  = typeInvoke.ensureJitInfo(ts);
                    cdInvoke   = jitInvoke.jccDesc();
                    if (!typeTarget.isJitAssignableTo(ts, typeOwner)) {
                        // the target type could be a mixin, which is a Java interface, so invoking a
                        // method from its "into" class requires a cast to that class
                        code.checkcast(cdInvoke);
                    }
                    infoTarget = bctx.getTypeInfo(typeOwner);
                    infoMethod = computeMethodInfo(bctx, typeOwner);
                    bodyHead   = infoMethod.getHead();
                }
            }

            // private detached methods require a static call with a receiver as the first argument
            call = bctx.builder.resolvePrivateDetachedCall(infoMethod, typeInvoke);
        }

        JitMethodDesc jmd = call == null
                ? infoMethod.getJitDesc(ts, jitInvoke.jccType())
                : call.jmd();

        if (isTupleReturn()) {
            if (jmd.isPrimitivized() && fUnboxed) {
                Builder.box(code, typeInvoke);
                cdInvoke = jitInvoke.jccDesc();
                fUnboxed = false;
            }
            jmd = jmd.asStandardOnly();
        }

        boolean fOptimized = jmd.isOptimized;
        boolean fPrimitive = jmd.isPrimitivized();
        int     cReturns   = infoMethod.getSignature().getReturnCount();
        boolean fCond      = infoMethod.isConditionalReturn(infoTarget);

        if (fPrimitive && !fUnboxed) {
            // the register contains a boxed primitive, but the optimized method takes thi$
            Builder.unbox(code, typeInvoke);
        }

        String   methodName = infoMethod.ensureJitMethodName(ts);
        TypeInfo infoOwner  = infoMethod.getTypeInfo();
        if (!isPropCall) {
            IdentityConstant idNamespace = bodyHead.getIdentity().getNamespace();
            if (infoOwner == null ||
                    idNamespace.isNested() &&
                        !idNamespace.equals(infoOwner.getType().getDefiningConstant())) {
                // direct members are assembled by their type's method loop; nested methods
                // and methods absent from TypeInfo are assembled on demand
                bctx.buildMethod(methodName, bodyHead);
            }
        }

        MethodTypeDesc md;
        if (fOptimized) {
            md          = jmd.optimizedMD;
            methodName += Builder.OPT;
        }
        else {
            md = jmd.standardMD;
        }

        bctx.loadCtx(code);
        bctx.loadCallArguments(code, jmd, anArgValue);

        if (call != null) {
            call.invoke(code, fOptimized);
        } else if (fPrimitive) {
            code.invokestatic(jitInvoke.jccDesc(), methodName, md);
        } else if (jitInvoke.isJccInterface()) {
            // the receiver register for "this" can still name the implementation class
            code.invokeinterface(jitInvoke.jccDesc(), methodName, md);
        } else {
            code.invokevirtual(cdInvoke, methodName, md);
        }

        if (cReturns > 0 || isTupleReturn()) {
            if (isTupleReturn()) {
                bctx.assignTupleReturns(code, jmd, m_nRetValue);
            } else {
                int[] anRet = isMultiReturn() ? m_anRetValue : new int[] {m_nRetValue};
                bctx.assignReturns(code, jmd, cReturns, anRet, fCond);
            }
        }
    }

    protected MethodInfo computeMethodInfo(BuildContext bctx, TypeConstant typeTarget) {
        if (typeTarget.containsFormalType(true)) {
            for (TypeConstant typeParam : typeTarget.getParamTypesArray()) {
                if (typeParam.isRelationalType()) {
                    // if the specialization combines the concrete and formal parameter (e.g. Bit +
                    // List.Element), its TypeInfo signature is not a usable invocation signature
                    // TODO: this is a vert blunt compensation; may need to reconsider
                    typeTarget = typeTarget.resolveConstraints().ensureAccess(Access.PRIVATE);
                    break;
                }
            }
        }

        TypeInfo       infoTarget = bctx.getTypeInfo(typeTarget);
        MethodConstant idMethod   = bctx.getConstant(m_nMethodId, MethodConstant.class);

        if (bctx.getPropertyHosting(typeTarget) instanceof PropertyHosting hosting &&
                hosting.findMethod(idMethod) instanceof MethodInfo method) {
            return method;
        }

        MethodInfo infoMethod = infoTarget.getMethodById(idMethod, true); // runtime hack
        if (infoMethod == null) {
            SignatureConstant sig    = idMethod.getSignature();
            boolean           fForce = sig.containsTypeParameters();

            // resolve the caller's formals before looking up the method on the target
            sig = sig.resolveGenericTypes(bctx.pool(), bctx::resolveFormalType);

            infoMethod = infoTarget.getMethodBySignature(sig);
            if (infoMethod == null && fForce) {
                // a cast from a specialized receiver to a method-formal parameterized type can
                // retain the actual specialized type; for example, in Collection<Char>.flatMap,
                // clear().as(Collection<Value>) remains Collection<Char>, while Value resolves to
                // its Object constraint; allow addAll(Iterable<Char>) to match Iterable<Object>
                infoMethod = infoTarget.getMethodBySignature(sig, true);
            }

            if (infoMethod == null && typeTarget instanceof CastTypeConstant cast) {
                // an inferred union may omit a method guaranteed by its base type
                infoMethod = bctx.getTypeInfo(cast.getBaseType()).getMethodById(idMethod, true);
            }

            if (infoMethod == null) {
                // private and nested (they are always private) mixin methods can be absent from the
                // target's TypeInfo
                MethodStructure method = (MethodStructure) idMethod.getComponent();

                assert method != null : "Failed to find MethodInfo for " + idMethod.getValueString();
                assert method.getContainingClass().getFormat() == Format.MIXIN &&
                       method.getAccess() == Access.PRIVATE;

                infoMethod = new MethodInfo(new MethodBody(method), -1);
            }
        }
        return infoMethod;
    }

    // ----- fields --------------------------------------------------------------------------------

    protected int   m_nTarget;
    protected int   m_nMethodId;
    protected int   m_nRetValue = A_IGNORE;
    protected int[] m_anRetValue;

    protected Argument       m_argTarget;
    protected MethodConstant m_constMethod;
    protected Argument       m_argReturn;  // optional
    protected Argument[]     m_aArgReturn; // optional

    // categories for cached info
    protected enum Category {Chain, Composition}
}
