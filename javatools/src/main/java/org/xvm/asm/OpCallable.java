package org.xvm.asm;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import org.xvm.asm.Component.Format;
import org.xvm.asm.Constants.Access;

import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.FormalConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.MethodBody;
import org.xvm.asm.constants.MethodBody.Implementation;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeConstant.Origin;
import org.xvm.asm.constants.TypeInfo;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.Builder;
import org.xvm.javajit.JitCallDesc;
import org.xvm.javajit.JitCtorDesc;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.RegisterInfo;
import org.xvm.javajit.TypeMatrix;
import org.xvm.javajit.TypeSystem;

import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.ExceptionHandle;
import org.xvm.runtime.ServiceContext;
import org.xvm.runtime.TypeComposition;
import org.xvm.runtime.Utils;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template._native.reflect.xRTType.TypeHandle;

import static java.lang.constant.ConstantDescs.CD_MethodHandle;
import static java.lang.constant.ConstantDescs.CD_MethodType;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_void;

import static org.xvm.javajit.Builder.CD_TypeConstant;
import static org.xvm.javajit.Builder.CD_nFunction;
import static org.xvm.javajit.Builder.CD_nType;
import static org.xvm.javajit.Builder.MD_xvmClass;
import static org.xvm.javajit.Builder.md;

import static org.xvm.util.Handy.readPackedInt;
import static org.xvm.util.Handy.writePackedLong;

/**
 * Common base for CALL_ ops.
 */
public abstract class OpCallable extends Op {
    /**
     * Construct an op based on the passed argument.
     *
     * @param argFunction  the function Argument
     */
    protected OpCallable(Argument argFunction) {
        m_argFunction = argFunction;
    }

    /**
     * Deserialization constructor.
     *
     * @param in      the DataInput to read from
     * @param aconst  an array of constants used within the method
     */
    protected OpCallable(DataInput in, Constant[] aconst)
            throws IOException {
        m_nFunctionId = readPackedInt(in);
    }

    @Override
    public void write(DataOutput out, ConstantRegistry registry)
            throws IOException {
        super.write(out, registry);

        if (m_argFunction != null) {
            m_nFunctionId = encodeArgument(m_argFunction, registry);
        }

        writePackedLong(out, m_nFunctionId);
    }

    @Override
    public boolean usesSuper() {
        return m_nFunctionId == A_SUPER;
    }

    /**
     * @return the function or constructor that this op calls, as the specified frame has it, or
     *         null if the op calls a function that a register holds, or the super function
     */
    public MethodConstant getCalledMethod(Frame frame) {
        return m_nFunctionId <= CONSTANT_OFFSET
                ? frame.getConstant(m_nFunctionId, MethodConstant.class)
                : null;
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
        m_argFunction = registerArgument(m_argFunction, registry);

        if (isMultiReturn()) {
            registerArguments(m_aArgReturn, registry);
        } else {
            m_argReturn = registerArgument(m_argReturn, registry);
        }
    }

    @Override
    public String toString() {
        return super.toString() + ' ' + getFunctionString() + '(' + getParamsString() + ") -> " + getReturnsString();
    }

    protected String getFunctionString() {
        return Argument.toIdString(m_argFunction, m_nFunctionId);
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

    // ----- helper methods ------------------------------------------------------------------------

    /**
     * @return the encoded function argument id
     */
    public int getFunctionId() {
        return m_nFunctionId;
    }

    /**
     * This Op holds a constant for the constructor of a child of the compile-time parent.
     * The run-time type of the parent could extend the compile-time type and that parent
     * may have a corresponding child extension.
     *
     * @return a child constructor for the specified parent; null if it cannot be found
     */
    protected MethodStructure getChildConstructor(Frame frame, ObjectHandle hParent) {
        // suffix "C" indicates the compile-time constants; "R" - the run-time
        IdentityConstant idParentR   = hParent.getTemplate().getClassConstant();
        ServiceContext   context     = frame.f_context;
        MethodStructure  constructor = (MethodStructure) context.getOpInfo(this, Category.Constructor);
        if (constructor != null) {
            IdentityConstant idParent = (IdentityConstant) context.getOpInfo(this, Category.TargetClass);
            if (idParent.equals(idParentR)) {
                // cached constructor fits the parent's class
                return constructor;
            }
        }

        constructor = getMethodStructure(frame);
        if (constructor == null) {
            return null;
        }

        ClassStructure clzTargetC = (ClassStructure) constructor.getParent().getParent();
        if (clzTargetC.isVirtualChild()) {
            ClassStructure clzParentC = (ClassStructure) clzTargetC.getParent();

            // if the parent is an annotation part of the virtual child type - no virtualization
            if (clzParentC.getFormat() != Format.ANNOTATION &&
                    !idParentR.equals(clzParentC.getIdentityConstant())) {
                // find the run-time target's constructor;
                // note that we don't need to resolve the actual types
                ClassStructure clzParentR = idParentR.getClassStructure();
                ClassStructure clzChild   = clzParentR.getVirtualChild(clzTargetC.getSimpleName());
                if (clzChild == null) {
                    return null;
                }
                TypeInfo infoTarget = clzChild.getFormalType().
                        ensureAccess(Access.PROTECTED).ensureTypeInfo();
                MethodInfo infoConstr = infoTarget.getMethodBySignature(
                        constructor.getIdentityConstant().getSignature(), true);
                if (infoConstr == null) {
                    return null;
                }
                constructor = infoConstr.getTopmostMethodStructure(infoTarget);
            }
        }

        context.setOpInfo(this, Category.TargetClass, idParentR);
        context.setOpInfo(this, Category.Constructor, constructor);
        return constructor;
    }

    /**
     * This Op holds a constant for the constructor of the compile-time target.
     * The run-time type of the target could extend the compile-time type and that target
     * must have the corresponding constructor
     *
     * @return a constructor for the specified type
     */
    protected MethodStructure getTypeConstructor(Frame frame, TypeHandle hType) {
        TypeConstant     typeR       = hType.getDataType();
        IdentityConstant idTargetR   = typeR.getSingleUnderlyingClass(false);
        ServiceContext   context     = frame.f_context;
        MethodStructure  constructor = (MethodStructure) context.getOpInfo(this, Category.Constructor);
        if (constructor != null) {
            IdentityConstant idTarget = (IdentityConstant) context.getOpInfo(this, Category.TargetClass);
            if (idTarget.equals(idTargetR)) {
                // cached constructor fits the parent's class
                return constructor;
            }
        }

        constructor = getMethodStructure(frame);
        if (constructor == null) {
            return null;
        }

        ClassStructure   clzTargetC = (ClassStructure) constructor.getParent().getParent();
        IdentityConstant idTargetC  = clzTargetC.getIdentityConstant();

        if (!idTargetR.equals(idTargetC)) {
            TypeInfo infoTarget = typeR.ensureTypeInfo();

            MethodInfo info = infoTarget.getMethodBySignature(
                                constructor.getIdentityConstant().getSignature(), true);
            if (info == null) {
                return null;
            }
            constructor = info.getTopmostMethodStructure(infoTarget);
        }

        context.setOpInfo(this, Category.TargetClass, idTargetR);
        context.setOpInfo(this, Category.Constructor, constructor);
        return constructor;
    }

    /**
     * @return R_EXCEPTION
     */
    protected int reportMissingConstructor(Frame frame, ObjectHandle hParent) {
        MethodStructure constructor = getMethodStructure(frame);
        if (constructor == null) {
            // getMethodStructure() must've already created an exception
            return R_EXCEPTION;
        }

        IdentityConstant idParent = hParent instanceof TypeHandle
                ? ((TypeHandle) hParent).getDataType().getSingleUnderlyingClass(false)
                : hParent.getType().getSingleUnderlyingClass(false);

        return frame.raiseException(
                "Missing constructor \"" + constructor.getIdentityConstant().getPathString() +
                "\" at class " + idParent.getValueString());
    }

    /**
     * @return R_EXCEPTION
     */
    protected int reportNonExtendable(Frame frame, MethodStructure constructor) {
        return frame.raiseException(xException.unsupported(frame,
            "Class \"" + constructor.getContainingClass().getIdentityConstant().getPathString() +
            "\" is not extendable"));
    }

    /**
     * Retrieve the constructor to be used by this Construct_* op code.
     *
     * @return the method structure or null if cannot be found, in which case an exception
     *         has been raised on the frame
     */
    protected MethodStructure getConstructor(Frame frame) {
        assert frame.f_function.isConstructor();

        ServiceContext  context     = frame.f_context;
        MethodStructure constructor = (MethodStructure) context.getOpInfo(this, Category.Function);
        TypeConstant    typePrev    = (TypeConstant) context.getOpInfo(this, Category.TargetType);
        TypeConstant    typeThis    = frame.getThis().getType();

        if (constructor != null && typeThis.equals(typePrev)) {
            return constructor;
        }
        constructor = null;

        ConstantPool        pool       = frame.poolContext();
        GenericTypeResolver resolver   = frame.getGenericsResolver(false);
        MethodConstant      idCtor     = frame.getConstant(m_nFunctionId, MethodConstant.class);
        IdentityConstant    idTarget   = idCtor.getNamespace();
        TypeConstant        typeTarget = idTarget.resolveType(pool, resolver);

        Virtual:
        if (typeTarget.isVirtualChild()) {
            if (!typeThis.isVirtualChild()) {
                frame.raiseException("Not a virtual child: \"" + typeTarget.getValueString() + '"');
                return null;
            }

            String sNameCurrent = frame.f_function.getIdentityConstant().getNamespace().getName();
            String sNameTarget  = idTarget.getName();
            if (sNameCurrent.equals(sNameTarget)) {
                break Virtual;
            }

            TypeConstant typeVirtTarget =
                    typeTarget.ensureVirtualParent(typeThis.getParentType(), true);
            if (typeVirtTarget == typeTarget) {
                break Virtual;
            }

            constructor = pool.ensureAccessTypeConstant(typeVirtTarget, Access.PROTECTED).
                    findCallable(idCtor.getSignature().resolveGenericTypes(pool, resolver));
        }

        if (constructor == null) {
            constructor = (MethodStructure) idCtor.getComponent();
            if (constructor == null) {
                constructor = pool.ensureAccessTypeConstant(typeTarget, Access.PRIVATE).
                    findCallable(idCtor.getSignature().resolveGenericTypes(pool, resolver));
            }

            if (constructor == null) {
                frame.raiseException("Unresolvable constructor \"" +
                    idCtor.getValueString() + "\" for " + typeTarget.getValueString());
                return null;
            }
        }

        context.setOpInfo(this, Category.Function, constructor);
        context.setOpInfo(this, Category.TargetType, typeThis);

        return constructor;
    }

    /**
     * Retrieve the method structure for this op-code and cache the parent's template
     * to be used by {@link #getNativeTemplate}.
     *
     * @return the method structure or null if cannot be found, in which case an exception
     *         has been raised on the frame
     */
    protected MethodStructure getMethodStructure(Frame frame) {
        ServiceContext   context    = frame.f_context;
        MethodConstant   idFunction = frame.getConstant(m_nFunctionId, MethodConstant.class);
        MethodStructure  function   = (MethodStructure) context.getOpInfo(this, Category.Function);
        IdentityConstant idTarget   = idFunction.getNamespace();

        switch (idTarget.getFormat()) {
        case Module:
        case Package:
        case Class: {
            if (function == null) {
                ConstantPool        pool     = frame.poolContext();
                GenericTypeResolver resolver = frame.getGenericsResolver(false);

                TypeConstant typeTarget = idTarget.resolveType(pool, resolver);

                function = (MethodStructure) idFunction.getComponent();
                if (function == null) {
                    function = pool.ensureAccessTypeConstant(typeTarget, Access.PRIVATE).
                        findCallable(idFunction.getSignature().resolveGenericTypes(pool, resolver));
                }

                if (function == null) {
                    frame.raiseException("Unresolvable or ambiguous function \"" +
                        idFunction.getValueString() + "\" for " + typeTarget.getValueString());
                    return null;
                }

                context.setOpInfo(this, Category.Function, function);
                context.setOpInfo(this, Category.Template,
                        context.f_container.getTemplate(typeTarget));
            }
            break;
        }

        case FormalTypeChild:
        case Property:
        case TypeParameter:
        case DynamicFormal: {
            GenericTypeResolver resolver   = frame.getGenericsResolver(true);
            TypeConstant        typeTarget = ((FormalConstant) idTarget).resolve(resolver);
            TypeConstant        typePrev   = (TypeConstant) context.getOpInfo(this, Category.TargetType);
            if (function == null || !typeTarget.equals(typePrev)) {
                function = typeTarget.findCallable(idFunction.getSignature());
                if (function == null) {
                    frame.raiseException("Unresolvable or ambiguous function \"" +
                        idFunction.getValueString() + "\" for " + typeTarget.getValueString());
                    return null;
                }

                context.setOpInfo(this, Category.Function, function);
                context.setOpInfo(this, Category.TargetType, typeTarget);
                context.setOpInfo(this, Category.Template,
                    typeTarget.isSingleDefiningConstant()
                        ? context.f_container.getTemplate(typeTarget)
                        : context.f_container.getTemplate(
                                function.getContainingClass().getIdentityConstant()));
            }
            break;
        }

        case Method: {
            if (function == null) {
                function = (MethodStructure) idFunction.getComponent();
                assert !function.isNative();

                // since the function is never native, no need to save the template
                context.setOpInfo(this, Category.Function, function);
            }
            break;
        }

        default:
            throw new IllegalStateException();
        }

        return function;
    }

    /**
     * @return the ClassTemplate that defines a native implementation for the specified function
     *         using the information collected by {@link #getMethodStructure}
     */
    protected ClassTemplate getNativeTemplate(Frame frame, MethodStructure function) {
        assert function == frame.f_context.getOpInfo(this, Category.Function);
        return (ClassTemplate) frame.f_context.getOpInfo(this, Category.Template);
    }

    /**
     * Call a function identified by a method constant with multiple arguments.
     */
    protected int callFunction(Frame frame, int[] anArgValue)
            throws ExceptionHandle.WrapperException {
        MethodStructure function = getMethodStructure(frame);
        if (function == null) {
            return R_EXCEPTION;
        }

        // evaluating a deferred argument could re-enter this op and change the cached template
        ClassTemplate  template = function.isNative() ? getNativeTemplate(frame, function) : null;
        ObjectHandle[] ahVar    = frame.getArguments(anArgValue, function.getMaxVars());

        if (anyDeferred(ahVar)) {
            Frame.Continuation stepNext = frameCaller ->
                completeCall(frameCaller, function, template, ahVar);

            return new Utils.GetArguments(ahVar, stepNext).doNext(frame);
        }

        return completeCall(frame, function, template, ahVar);
    }

    /**
     * Invoke the native or Ecstasy function once all arguments are available.
     */
    private int completeCall(Frame frame, MethodStructure function, ClassTemplate template,
                             ObjectHandle[] ahVar) {
        if (isMultiReturn()) {
            checkReturnRegisters(frame, function);
            return template == null
                    ? frame.callN(function, null, ahVar, m_anRetValue)
                    : template.invokeNativeNN(frame, function, null, ahVar, m_anRetValue);
        }

        if (isTupleReturn()) {
            checkReturnTupleRegister(frame, function);
            return template == null
                    ? frame.callT(function, null, ahVar, m_nRetValue)
                    : template.invokeNativeT(frame, function, null, ahVar, m_nRetValue);
        }

        checkReturnRegister(frame, function);
        return template == null
                ? frame.call1(function, null, ahVar, m_nRetValue)
                : template.invokeNativeN(frame, function, null, ahVar, m_nRetValue);
    }

    /**
     * Call a constructor for the virtual or inner child class.
     */
    protected int constructChild(Frame frame, MethodStructure constructor,
                                 ObjectHandle hParent, TypeConstant typeChild, ObjectHandle[] ahVar) {
        ConstantPool   pool        = frame.poolContext();
        ClassStructure structChild = (ClassStructure) constructor.getParent().getParent();
        TypeConstant   typeParent  = hParent.getComposition().getInceptionType().removeAccess();
        TypeConstant   typeTarget;

        if (structChild.isVirtualChild()) {
            typeTarget = pool.ensureVirtualChildTypeConstant(typeParent, structChild.getName());
            if (typeChild != null) {
                // transfer the type parameters
                if (typeChild.isParamsSpecified()) {
                    typeTarget = pool.ensureParameterizedTypeConstant(typeTarget,
                                        typeChild.getParamTypesArray());
                }

                // transfer the annotations
                if (typeChild.isAnnotated()) {
                    typeTarget = typeTarget.adoptAnnotations(pool, typeChild);
                }
            }
        } else if (typeChild == null) {
            typeTarget = structChild.isInnerChild()
                    ? pool.ensureInnerChildTypeConstant(typeParent,
                        (ClassConstant) structChild.getIdentityConstant())
                    : structChild.getNormalizedType();
        } else {
            typeTarget = typeChild;
        }

        TypeComposition clzTarget = typeTarget.ensureClass(frame);
        if (frame.isNextRegister(m_nRetValue)) {
            frame.introduceResolvedVar(m_nRetValue, clzTarget.getType());
        }

        return clzTarget.getTemplate().construct(
                frame, constructor, clzTarget, hParent, ahVar, m_nRetValue);
    }

    protected int constructChild(Frame frame, MethodStructure constructor,
                                 ObjectHandle hParent, ObjectHandle[] ahVar) {
        return constructChild(frame, constructor, hParent, null, ahVar);
    }

    /**
     * Allocate a register for the return value if necessary.
     */
    protected void checkReturnRegister(Frame frame, MethodStructure method) {
        assert !isMultiReturn();

        if (frame.isNextRegister(m_nRetValue)) {
            int nMethodId = m_nFunctionId;
            if (nMethodId == Op.A_SUPER) {
                // the position should refer to the frame's context pool
                nMethodId = frame.poolContext().getConstant(
                                method.getIdentityConstant()).getPosition();
            }
            frame.introduceMethodReturnVar(m_nRetValue, nMethodId, 0);
        }
    }

    /**
     * Allocate a register for the return Tuple value if necessary.
     */
    protected void checkReturnTupleRegister(Frame frame, MethodStructure method) {
        assert !isMultiReturn();

        if (frame.isNextRegister(m_nRetValue)) {
            int nMethodId = m_nFunctionId;
            if (nMethodId == Op.A_SUPER) {
                nMethodId = frame.poolContext().getConstant(
                                method.getIdentityConstant()).getPosition();
            }
            frame.introduceMethodReturnVar(m_nRetValue, nMethodId, 0);
        }
    }

    /**
     * Allocate registers for the return values if necessary.
     */
    protected void checkReturnRegisters(Frame frame, MethodStructure method) {
        assert isMultiReturn();

        int nMethodId = m_nFunctionId;

        int[] anRet = m_anRetValue;
        for (int i = 0, c = anRet.length; i < c; i++) {
            if (frame.isNextRegister(anRet[i])) {
                if (nMethodId == Op.A_SUPER) {
                    frame.introduceResolvedVar(anRet[i],
                        frame.resolveType(method.getReturn(i).getType()));
                } else {
                    frame.introduceMethodReturnVar(anRet[i], nMethodId, i);
                }
            }
        }
    }

    // ----- JIT support ---------------------------------------------------------------------------

    /**
     * ComputeType support for CALL_ ops.
     */
    protected void computeCallTypes(BuildContext bctx, int[] anArgValue) {
        TypeMatrix tmx = bctx.typeMatrix;

        if (m_nRetValue == A_IGNORE && m_anRetValue == null) {
            // no return - no type change
            tmx.follow(getAddress());
            return;
        }

        TypeConstant[] atypeResult;
        if (m_nFunctionId == A_SUPER) {
            MethodBody bodySuper = bctx.callChain[bctx.callDepth + 1];

            TypeConstant typeThis = bctx.typeMatrix.getType(A_THIS, getAddress());
            atypeResult = bodySuper.getSignature().
                            resolveAutoNarrowing(bctx.pool(), typeThis, null).
                            resolveGenericTypes(bctx.pool(), typeThis).getRawReturns();
        } else if (m_nFunctionId <= CONSTANT_OFFSET) {
            MethodConstant idMethod = bctx.getConstant(m_nFunctionId, MethodConstant.class);

            if (idMethod.isConstructor()) {
                tmx.assign(getAddress(), m_nRetValue, idMethod.getNamespace().getType());
                return;
            }
            atypeResult = resolveReturnTypes(bctx, idMethod, anArgValue);
        } else {
            TypeConstant typeFn = bctx.getArgumentType(m_nFunctionId);
            assert typeFn.isFunction();

            atypeResult = bctx.pool().extractFunctionReturns(typeFn);
        }

        if (isMultiReturn()) {
            tmx.assignAll(getAddress(), m_anRetValue, atypeResult);
        } else if (m_nRetValue != A_IGNORE) {
            TypeConstant typeResult = isTupleReturn()
                    ? bctx.pool().ensureTupleType(atypeResult)
                    : atypeResult[0];
            tmx.assign(getAddress(), m_nRetValue, typeResult);
        }
    }

    protected TypeConstant[] resolveReturnTypes(BuildContext bctx, MethodConstant idMethod,
                                                int[] anArgValue) {
        SignatureConstant   sig         = idMethod.getSignature();
        TypeConstant[]      atypeResult = sig.getRawReturns();
        GenericTypeResolver resolver    = null;
        for (int i = 0, c = atypeResult.length; i < c; i++) {
            TypeConstant type = atypeResult[i];
            if (type.containsTypeParameter(true)) {
                if (resolver == null) {
                    MethodStructure method = (MethodStructure) idMethod.getComponent();
                    if (method == null && idMethod.getNamespace() instanceof FormalConstant idFormal) {
                        // a call on a formal type; transform to a call on the constraint type
                        TypeInfo   infoConstraint = bctx.getTypeInfo(idFormal.getConstraintType());
                        MethodInfo methodInfo     = infoConstraint.getMethodBySignature(sig);
                        method = methodInfo.getTopmostMethodStructure(infoConstraint);
                    }
                    resolver = bctx.createTypeResolver(method, anArgValue);
                    atypeResult = atypeResult.clone();
                }
                atypeResult[i] = type.resolveGenerics(bctx.pool(), resolver);
            }
        }
        return atypeResult;
    }

    /**
     * ComputeType support for NEW_C ops.
     */
    protected void computeChildType(BuildContext bctx, int nParentArg) {
        TypeConstant   typeParent = bctx.getArgumentType(nParentArg);
        MethodConstant idCtor     = bctx.getConstant(m_nFunctionId, MethodConstant.class);
        assert idCtor.isConstructor();

        ConstantPool   pool        = bctx.pool();
        ClassStructure structChild = (ClassStructure) idCtor.getComponent().getParent().getParent();
        TypeConstant   typeChild   = structChild.isVirtualChild()
                ? pool.ensureVirtualChildTypeConstant(typeParent, structChild.getName())
                : structChild.getNormalizedType();

        bctx.typeMatrix.assign(getAddress(), m_nRetValue, typeChild);
    }

    /**
     * Build support for CALL_ ops.
     */
    protected int buildCall(BuildContext bctx, CodeBuilder code, int[] anArgValue) {
        TypeSystem   ts   = bctx.typeSystem;
        ConstantPool pool = ts.pool();

        ClassDesc     cdTarget;
        String        sJitName;
        JitMethodDesc jmdCall;
        JitCallDesc   callSuper = null;
        boolean       fInterface;
        boolean       fCond;
        boolean       fFunky;

        if (m_nFunctionId == A_SUPER) {
            int        nDepth    = bctx.callDepth + 1;
            MethodBody bodySuper = bctx.callChain[nDepth];

            code.aload(0); // super() can only be on "this"
            if (bodySuper.getImplementation() == Implementation.Delegating) {
                // super() can reach a synthetic delegation body; invoke the method on the
                // delegate property instead of looking for executable code on that body
                TypeConstant typeTarget = bctx.builder.loadProperty(code, bctx.thisType,
                        bodySuper.getPropertyConstant(), false, bctx.ctxSlot(code)).getType();
                TypeInfo     infoTarget = bctx.getTypeInfo(typeTarget);
                MethodInfo   infoMethod = infoTarget.getMethodBySignature(bodySuper.getSignature());
                JitInfo      jitTarget  = typeTarget.ensureJitInfo(ts);

                cdTarget   = jitTarget.jccDesc();
                sJitName   = infoMethod.ensureJitMethodName(ts);
                jmdCall    = infoMethod.getJitDesc(ts, typeTarget);
                fInterface = jitTarget.isJccInterface();
                fCond      = infoMethod.isConditionalReturn(infoTarget);
            } else {
                callSuper  = bctx.resolveSuperCall();
                cdTarget   = callSuper.owner();
                sJitName   = callSuper.name();
                jmdCall    = callSuper.jmd();
                fInterface = false;

                ClassDesc cdReceiver = callSuper.receiverCD();
                if (cdReceiver != null) {
                    if (callSuper.isVirtual()) {
                        // a super-router call uses this for Java dispatch and as the explicit
                        // body receiver
                        code.aload(0);
                    }
                    code.checkcast(cdReceiver);
                }

                // absence of MethodStructure indicates a synthetic field; it's never conditional
                MethodStructure methodSuper = bodySuper.getMethodStructure();
                fCond = methodSuper != null && methodSuper.isConditionalReturn();
            }
            fFunky = false;
        } else if (m_nFunctionId <= CONSTANT_OFFSET) {
            MethodConstant   idMethod = bctx.getConstant(m_nFunctionId, MethodConstant.class);
            IdentityConstant idCallee = idMethod.getNamespace();

            FormalConstant idFormal = idCallee instanceof FormalConstant
                    ? (FormalConstant) idCallee
                    : null;

            TypeConstant typeTarget = idFormal == null
                    ? idMethod.getClassIdentity().getType()
                    : idFormal.getConstraintType();

            TypeInfo   infoTarget = bctx.getTypeInfo(typeTarget);
            MethodInfo infoMethod = idFormal == null
                    ? infoTarget.getMethodById(idMethod)
                    : infoTarget.getMethodBySignature(idMethod.getSignature());

            // a Bjarne call to an abstract function may carry the concrete target as a method type
            // argument; for example, String.hashCode() carries CompileType=String
            if (idFormal == null && infoMethod.containsAbstractFunction()) {
                MethodStructure method = infoMethod.getAbstractFunction().getMethodStructure();
                if (method.getTypeParamCount() == 1) {
                    GenericTypeResolver resolver = bctx.createTypeResolver(method, anArgValue);
                    Parameter           param    = method.getParam(0);
                    TypeConstant        type     = resolver.resolveFormalType(
                            param.asTypeParameterConstant(method.getIdentityConstant()));
                    if (type != null && !type.containsFormalType(true) && type.isA(typeTarget)) {
                        typeTarget = type;
                        infoTarget = bctx.getTypeInfo(typeTarget);
                        infoMethod = infoTarget.getMethodById(idMethod);
                    }
                }
            }

            sJitName = infoMethod.ensureJitMethodName(ts);

            MethodBody body = infoMethod.getHead();
            if (body.getIdentity().getNestedDepth() > 2) {
                // methods nested inside methods need to be built on-the-spot
                bctx.buildMethod(sJitName, body);
            }

            fCond  = infoMethod.isConditionalReturn(infoTarget);
            fFunky = idFormal != null && infoMethod.containsAbstractFunction();

            if (fFunky) {
                MethodBody     bodyFunky = infoMethod.getAbstractFunction();
                MethodConstant idFunky   = bodyFunky.getIdentity();
                TypeConstant   typeFunky = idFunky.getNamespace().getType();

                assert typeFunky.isInterfaceType();

                cdTarget   = ClassDesc.of(TypeSystem.funkyInterface(typeFunky.getJitCCName(ts)));
                sJitName   = idFunky.ensureJitMethodName(ts);
                jmdCall    = bodyFunky.getJitDesc(ts, typeFunky);
                fInterface = true;

                // abstract constraint functions are virtual methods on the runtime class-of-class
                if (idFormal instanceof PropertyConstant) {
                    bctx.loadConstant(code, idFormal);
                } else {
                    bctx.loadDataType(code, idFormal.getType());
                }
                // generated class-of-class extends Class and implements the funky interface
                bctx.loadCtx(code);
                code.invokevirtual(CD_nType, "$xvmClass", MD_xvmClass)
                    .checkcast(cdTarget);
            } else {
                // inherited functions live on their declaring implementation; for virtual children,
                // that implementation may be outside the target's Java superclass chain
                TypeConstant typeImpl = body.resolveDeclaringType(pool, typeTarget);

                cdTarget   = typeImpl.getJitImplDesc(ts);
                fInterface = typeImpl.isJitImplInterface(ts);
                jmdCall    = infoMethod.getJitDesc(ts, typeImpl);
            }
        } else {
            RegisterInfo regFn = bctx.loadArgument(code, m_nFunctionId);
            // call "$invoke(Ctx ctx, Object... args)" via the corresponding MethodHandle
            int slotFn = bctx.storeTempValue(code, CD_nFunction);

            TypeConstant typeFn = regFn.type();
            assert typeFn.isFunction();

            TypeConstant[] atypeParams  = pool.extractFunctionParams(typeFn);
            TypeConstant[] atypeReturns = pool.extractFunctionReturns(typeFn);

            fCond   = pool.isConditionalReturn(typeFn);
            jmdCall = JitMethodDesc.of(ts,
                    null, JitMethodDesc.JMD_STATIC, atypeParams, atypeReturns, atypeParams.length);

            boolean fTuple = isTupleReturn();
            if (fTuple) {
                jmdCall = jmdCall.asStandardOnly();
            }

            int[] anRet = isMultiReturn()
                    ? m_anRetValue
                    : m_nRetValue == Op.A_IGNORE
                        ? NO_ARGS
                        : new int[] {m_nRetValue};

            Label lblEnd = null;
            if (jmdCall.isOptimized) {
                Label lblStd = code.newLabel();
                lblEnd = code.newLabel();

                loadOptimizedHandle(bctx, code, slotFn, typeFn, jmdCall, lblStd);
                bctx.loadCtx(code);
                bctx.loadCallArguments(code, jmdCall, anArgValue);
                code.invokevirtual(CD_MethodHandle, "invoke", jmdCall.optimizedMD);

                if (anRet.length == 0) {
                    if (jmdCall.optimizedMD.returnType() != CD_void) {
                        Builder.pop(code, jmdCall.optimizedMD.returnType());
                    }
                } else {
                    bctx.assignReturns(code, jmdCall, anRet.length, anRet, fCond);
                }

                code.goto_(lblEnd)
                    .labelBinding(lblStd);
                jmdCall = new JitMethodDesc(null,
                        jmdCall.standardReturns, jmdCall.standardParams, null, null, true);
            }

            code.aload(slotFn)
                .getfield(CD_nFunction, "stdMethod", CD_MethodHandle);
            bctx.loadCtx(code);
            bctx.loadCallArguments(code, jmdCall, anArgValue);
            code.invokevirtual(CD_MethodHandle, "invoke", jmdCall.standardMD);

            if (anRet.length == 0) {
                if (jmdCall.standardMD.returnType() != CD_void) {
                    Builder.pop(code, jmdCall.standardMD.returnType());
                }
            } else if (fTuple) {
                bctx.assignTupleReturns(code, jmdCall, m_nRetValue);
            } else {
                bctx.assignReturns(code, jmdCall, anRet.length, anRet, fCond);
            }

            if (lblEnd != null) {
                code.labelBinding(lblEnd);
            }
            return -1;
        }

        if (isTupleReturn()) {
            jmdCall = jmdCall.asStandardOnly();
        }

        MethodTypeDesc mdCall;
        if (jmdCall.isOptimized) {
            mdCall    = jmdCall.optimizedMD;
            sJitName += Builder.OPT;
        } else {
            mdCall = jmdCall.standardMD;
        }

        bctx.loadCtx(code);
        bctx.loadCallArguments(code, jmdCall, anArgValue);

        if (callSuper != null) {
            callSuper.invoke(code, jmdCall.isOptimized);
        } else if (fFunky || m_nFunctionId == A_SUPER) {
            // funky functions and delegating super calls dispatch on the loaded receiver
            if (fInterface) {
                code.invokeinterface(cdTarget, sJitName, mdCall);
            } else {
                code.invokevirtual(cdTarget, sJitName, mdCall);
            }
        } else {
            code.invokestatic(cdTarget, sJitName, mdCall, fInterface);
        }

        int[] anRet = isMultiReturn()
            ? m_anRetValue
            : m_nRetValue == Op.A_IGNORE
                ? NO_ARGS
                : new int[] {m_nRetValue};

        if (isTupleReturn()) {
            bctx.assignTupleReturns(code, jmdCall, m_nRetValue);
        } else if (anRet.length == 0 && mdCall.returnType() != CD_void) {
            // there are no returns to be assigned, but the method has a return, so it must be
            // popped from the stack
            Builder.pop(code, mdCall.returnType());
        } else{
            bctx.assignReturns(code, jmdCall, anRet.length, anRet, fCond);
        }
        return -1;
    }

    /**
     * Load the optimized function handle, branching to the standard path if the calling
     * conventions differ.
     * <p>
     * A non-null handle may retain erased parameters for subsequent binding, so its JVM
     * signature must be checked against the call site before invocation.
     */
    protected void loadOptimizedHandle(BuildContext bctx, CodeBuilder code, int slotFn,
                                       TypeConstant typeFn, JitMethodDesc jmd, Label lblStd) {
        // function parameter contravariance can place "function Int(Object)" in a
        // "function Int(Int)" register; the standard signatures are compatible, but the
        // optimized MethodHandle signatures are not
        code.aload(slotFn)
            .ldc(jmd.optimizedMD);
        if (jmd.optimizedReturns.length > 1) {
            // check the Ecstasy return type; the JVM signature omits results passed through the
            // context; e.g. (Int, Int) and (Int, Object) both return a long, but the second result
            // goes into ctx.i0 and ctx.o0 respectively
            bctx.builder.loadPoolConstant(code, typeFn.getParamType(1));
            code.invokevirtual(CD_nFunction, "$hasOptMethod",
                    md(CD_boolean, CD_MethodType, CD_TypeConstant));
        } else {
            code.invokevirtual(CD_nFunction, "$hasOptMethod", md(CD_boolean, CD_MethodType));
        }
        code.ifeq(lblStd)
            .aload(slotFn)
            .getfield(CD_nFunction, "optMethod", CD_MethodHandle);
    }

    /**
     * Support for NEW_ and NEW_C ops.
     *
     * @param nParentArg  the parent argument, or {@link #A_IGNORE} for a non-child
     */
    protected int buildNew(BuildContext bctx, CodeBuilder code, int nParentArg, int[] anArgValue) {
        MethodConstant   idCtor   = bctx.getConstant(m_nFunctionId, MethodConstant.class);
        IdentityConstant idTarget = idCtor.getNamespace();
        TypeConstant     typeTarget;

        if (nParentArg == A_IGNORE) {
            typeTarget = idTarget.getType();
        } else {
            // since the parent is specified, we know it's a NEW_C op
            ConstantPool   pool        = bctx.pool();
            ClassStructure structChild = idTarget.getClassStructure();
            TypeConstant   typeParent  = bctx.getArgumentType(nParentArg).removeAccess();

            if (structChild.isVirtualChild()) {
                typeTarget = pool.ensureVirtualChildTypeConstant(typeParent, structChild.getName());
            } else {
                typeTarget = structChild.isInnerChild()
                        ? pool.ensureInnerChildTypeConstant(typeParent,
                            (ClassConstant) structChild.getIdentityConstant())
                        : structChild.getNormalizedType();
            }
        }

        JitMethodDesc jmdNew = bctx.buildNew(code, typeTarget, idCtor, nParentArg, anArgValue);
        bctx.assignReturns(code, jmdNew, 1, new int[] {m_nRetValue});
        return -1;
    }

    /**
     * Support for NEW_G and NEW_CG ops.
     *
     * @param nParentArg  the parent argument, or {@link #A_IGNORE} for a non-child
     */
    protected int buildNewG(BuildContext bctx, CodeBuilder code, int nParentArg, int nTypeArg,
                            int[] anArgValue) {
        TypeConstant typeTarget;
        if (nTypeArg <= CONSTANT_OFFSET) {
            typeTarget = bctx.getTypeConstant(nTypeArg);
        } else {
            assert nTypeArg >= 0;
            RegisterInfo regXType = bctx.loadArgument(code, nTypeArg);
            assert regXType.type().isTypeOfType();
            throw new UnsupportedOperationException("ToDo dynamic type");
        }

        MethodConstant idCtor = (MethodConstant) bctx.getConstant(m_nFunctionId);
        JitMethodDesc  jmdNew = bctx.buildNew(code, typeTarget, idCtor, nParentArg, anArgValue);
        bctx.assignReturns(code, jmdNew, 1, new int[] {m_nRetValue});
        return -1;
    }

    /**
     * Support for NEW_V ops.
     */
    protected int buildNewV(BuildContext bctx, CodeBuilder code, int nTypeArg, int[] anArgValue) {
        MethodConstant idCtor  = bctx.getConstant(m_nFunctionId, MethodConstant.class);
        TypeConstant   typeArg = bctx.getArgumentType(nTypeArg);
        assert typeArg.isTypeOfType();

        // similar to getTypeConstructor(), resolve the constructor against the type being
        // instantiated; find its virtual origin and invoke the corresponding "$new" method on the
        // runtime class-of-class through that origin's interface
        TypeConstant typeTarget = typeArg.getParamType(0);
        TypeInfo     infoTarget = bctx.getTypeInfo(typeTarget);
        MethodInfo   infoCtor   = infoTarget.getMethodBySignature(idCtor.getSignature(), true);
        if (infoCtor == null || !infoCtor.containsVirtualConstructor()) {
            throw new IllegalStateException("No virtual constructor for " + idCtor + " in " +
                    typeTarget);
        }
        MethodBody   bodyCtor      = infoCtor.getVirtualConstructor();
        TypeConstant typeInterface = bodyCtor.getIdentity().getNamespace().getType();
        TypeInfo     infoInterface = bctx.getTypeInfo(typeInterface);
        ClassDesc    cdInterface   = bctx.builder.getCCDesc(typeInterface);

        JitMethodDesc jmdNew = Builder.convertConstructToNew(infoInterface, cdInterface,
                (JitCtorDesc) bodyCtor.getJitDesc(bctx.typeSystem, typeInterface));
        String jitName = bodyCtor.getIdentity().ensureJitMethodName(bctx.typeSystem).
                replace("construct", Builder.NEW);

        MethodTypeDesc mdNew;
        if (jmdNew.isOptimized) {
            jitName += Builder.OPT;
            mdNew    = jmdNew.optimizedMD;
        } else {
            mdNew = jmdNew.standardMD;
        }

        RegisterInfo regType = bctx.loadArgument(code, nTypeArg);
        assert regType.type().isTypeOfType();

        // generated class-of-class must implement the virtual constructor interface
        bctx.loadCtx(code);
        code.invokevirtual(CD_nType, "$xvmClass", MD_xvmClass)
            .checkcast(cdInterface);
        bctx.loadCtx(code);

        if (infoInterface.hasGenericTypes()) {
            bctx.loadArgument(code, nTypeArg);
            code.getfield(CD_nType, Builder.DataType, CD_TypeConstant);
        }
        bctx.loadCallArguments(code, jmdNew, anArgValue);
        code.invokeinterface(cdInterface, jitName, mdNew);

        bctx.assignReturns(code, jmdNew, 1, new int[] {m_nRetValue});
        return -1;
    }

    /**
     * Support for CONSTR_ ops.
     */
    protected int buildConstruct(BuildContext bctx, CodeBuilder code, int[] anArgValue) {
        TypeSystem       ts         = bctx.typeSystem;
        MethodConstant   idCtor     = (MethodConstant) bctx.getConstant(m_nFunctionId);
        IdentityConstant idTarget   = idCtor.getNamespace();
        TypeConstant     typeOwner  = idTarget.getType();
        TypeInfo         infoTarget = bctx.getTypeInfo(typeOwner);
        MethodInfo       infoCtor   = infoTarget.getMethodById(idCtor);

        if (infoCtor == null) {
            throw new RuntimeException("Unresolvable constructor \"" +
                idCtor.getValueString() + "\" for " + typeOwner.getValueString());
        }

        // CONSTR_* opcodes can only point to a super class of "this" class or a mixin;
        // in either case the exact target type derives from "this" type
        TypeConstant typeTarget;
        ClassDesc    cdTarget;
        String       sJitCtor;
        if (idCtor.isJitEmbedded()) {
            // omit the no-op call and its synthetic body, matching the check in
            // AnnotationHelper.assembleAnnotationConstructors()
            if (infoCtor.getHead().getMethodStructure().isNoOp()) {
                return -1;
            }

            typeTarget = bctx.thisType;
            cdTarget   = bctx.builder.art.CD();
            sJitCtor   = idTarget.getName() + "$" + infoCtor.ensureJitMethodName(ts);

            bctx.buildMethod(sJitCtor, infoCtor.getHead());
        } else {
            Origin origin = bctx.typeInfo.getClassChain().get(idCtor.getClassIdentity());
            assert origin != null;

            typeTarget = origin.getType();
            cdTarget   = typeTarget.getJitImplDesc(ts);
            sJitCtor   = infoCtor.ensureJitMethodName(ts);
        }

        JitCallDesc call    = bctx.builder.resolveConstructorCall(infoCtor, typeTarget, cdTarget, sJitCtor);
        JitCtorDesc jmdCtor = (JitCtorDesc) call.jmd();

        if (call.isVirtual()) {
            bctx.loadThis(code);
            code.checkcast(call.owner());
        }
        bctx.loadCtx(code);
        if (jmdCtor.hasCtorCtx()) {
            bctx.loadCtorCtx(code);
        }
        bctx.loadThis(code);

        // we need a cast when an interface-typed "this" is passed to a constructor whose receiver
        // parameter is a Java class; e.g. a super-constructor call from D.C0 to B.C0 loads "this"
        // as D_iC0 and casts it to B_C0;
        // another example: Bag<Object>.construct requires the implementation class (Bag<Object>)
        // even though ordinary calls use central Bag
        TypeConstant typeReceiver = jmdCtor.typeTarget;
        if (bctx.thisType.isJitCCInterface(ts) &&
                !typeReceiver.isJitImplInterface(ts) && !typeReceiver.isJitDerivedVirtualChild()) {
            code.checkcast(typeReceiver.getJitImplDesc(ts));
        }
        bctx.loadCallArguments(code, jmdCtor, anArgValue);
        call.invoke(code, jmdCtor.isOptimized);
        return -1;
    }

    // ----- fields --------------------------------------------------------------------------------

    protected int   m_nFunctionId;
    protected int   m_nRetValue = A_IGNORE;
    protected int[] m_anRetValue;

    protected Argument   m_argFunction;
    protected Argument   m_argReturn;  // optional
    protected Argument[] m_aArgReturn; // optional

    // categories for cached info
    protected enum Category {Function, Template, TargetClass, TargetType, Constructor}
}
