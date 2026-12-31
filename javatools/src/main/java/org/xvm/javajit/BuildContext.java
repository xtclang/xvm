package org.xvm.javajit;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;

import java.lang.constant.ClassDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DirectMethodHandleDesc.Kind;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;

import java.lang.invoke.LambdaMetafactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.function.Consumer;

import org.xvm.asm.Annotation;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants.Access;
import org.xvm.asm.GenericTypeResolver;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;
import org.xvm.asm.OpMove;
import org.xvm.asm.OpReturn;
import org.xvm.asm.Parameter;

import org.xvm.asm.constants.AnnotatedTypeConstant;
import org.xvm.asm.constants.CastTypeConstant;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.DecoratedClassConstant;
import org.xvm.asm.constants.DynamicFormalConstant;
import org.xvm.asm.constants.FormalConstant;
import org.xvm.asm.constants.FormalTypeChildConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.MethodBody;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.NativeRebaseConstant;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.RegisterConstant;
import org.xvm.asm.constants.StringConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;
import org.xvm.asm.constants.TypeParameterConstant;

import org.xvm.asm.op.CatchStart;
import org.xvm.asm.op.Enter;
import org.xvm.asm.op.Exit;
import org.xvm.asm.op.FinallyEnd;
import org.xvm.asm.op.FinallyStart;
import org.xvm.asm.op.GuardAll;
import org.xvm.asm.op.Guarded;
import org.xvm.asm.op.Jump;
import org.xvm.asm.op.MoveRef;
import org.xvm.asm.op.MoveVar;
import org.xvm.asm.op.Nop;

import org.xvm.javajit.Builder.ArgLoader;
import org.xvm.javajit.Builder.Loader;

import org.xvm.javajit.builders.AnnotationHelper;
import org.xvm.javajit.builders.CommonBuilder;
import org.xvm.javajit.builders.PropertyHosting;
import org.xvm.javajit.builders.RefBuilder;

import org.xvm.javajit.registers.ExtendedSlot;
import org.xvm.javajit.registers.MultiSlot;
import org.xvm.javajit.registers.Narrowed;
import org.xvm.javajit.registers.Ref;
import org.xvm.javajit.registers.SingleSlot;

import static java.lang.constant.ConstantDescs.CD_CallSite;
import static java.lang.constant.ConstantDescs.CD_MethodHandle;
import static java.lang.constant.ConstantDescs.CD_MethodHandles_Lookup;
import static java.lang.constant.ConstantDescs.CD_MethodType;
import static java.lang.constant.ConstantDescs.CD_String;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;
import static java.lang.constant.ConstantDescs.MTD_void;

import static org.xvm.javajit.Builder.CD_Class;
import static org.xvm.javajit.Builder.CD_ConstantPool;
import static org.xvm.javajit.Builder.CD_CtorCtx;
import static org.xvm.javajit.Builder.CD_Ctx;
import static org.xvm.javajit.Builder.CD_Exception;
import static org.xvm.javajit.Builder.CD_FormalConstant;
import static org.xvm.javajit.Builder.CD_GenericTypeResolver;
import static org.xvm.javajit.Builder.CD_JavaObject;
import static org.xvm.javajit.Builder.CD_JavaString;
import static org.xvm.javajit.Builder.CD_MethodConstant;
import static org.xvm.javajit.Builder.CD_TypeConstant;
import static org.xvm.javajit.Builder.CD_nException;
import static org.xvm.javajit.Builder.CD_nFunction;
import static org.xvm.javajit.Builder.CD_nObject;
import static org.xvm.javajit.Builder.CD_nRef;
import static org.xvm.javajit.Builder.CD_nTuple;
import static org.xvm.javajit.Builder.CD_nType;
import static org.xvm.javajit.Builder.DetachedBody;
import static org.xvm.javajit.Builder.EXT;
import static org.xvm.javajit.Builder.MD_EnsureType;
import static org.xvm.javajit.Builder.MD_TypeIsA;
import static org.xvm.javajit.Builder.MD_xvmBoolean;
import static org.xvm.javajit.Builder.MD_xvmType;
import static org.xvm.javajit.Builder.OPT;
import static org.xvm.javajit.Builder.md;
import static org.xvm.javajit.Builder.mdx;

import static org.xvm.javajit.JitFlavor.AlwaysNull;
import static org.xvm.javajit.JitFlavor.NullablePrimitive;
import static org.xvm.javajit.JitFlavor.NullableXvmPrimitive;
import static org.xvm.javajit.JitFlavor.Primitive;
import static org.xvm.javajit.JitFlavor.PrimitiveWithDefault;
import static org.xvm.javajit.JitFlavor.Specific;
import static org.xvm.javajit.JitFlavor.SpecificWithDefault;
import static org.xvm.javajit.JitFlavor.Widened;
import static org.xvm.javajit.JitFlavor.WidenedWithDefault;
import static org.xvm.javajit.JitFlavor.XvmPrimitive;
import static org.xvm.javajit.JitFlavor.XvmPrimitiveWithDefault;

import static org.xvm.javajit.registers.MultiSlot.NO_EXT;

/**
 * Whatever is necessary for the method bytecode production.
 */
public class BuildContext {
    /**
     * Compile a body at the specified zero-based depth in the method's optimized call chain,
     * retaining the remaining chain for super calls.
     */
    public BuildContext(CommonBuilder builder, TypeInfo typeInfo, MethodInfo methodInfo,
                        JitMethodDesc jmd, int callDepth) {
        this(builder, typeInfo, methodInfo, jmd, typeInfo.getType(), callDepth, null);
    }

    /**
     * Compile a contributed body using the incorporating class's receiver type. For a hosted
     * property annotation body, the receiver is the containing object.
     *
     * @param hosting  (optional) the property's hosting information
     */
    public BuildContext(CommonBuilder builder, TypeInfo typeInfo, MethodInfo methodInfo,
                        JitMethodDesc jmd, TypeConstant thisType, PropertyHosting hosting) {
        this(builder, typeInfo, methodInfo, jmd, thisType, 0, hosting);
    }

    private BuildContext(CommonBuilder builder, TypeInfo typeInfo, MethodInfo methodInfo,
                         JitMethodDesc jmd, TypeConstant thisType, int callDepth,
                         PropertyHosting hosting) {
        this.builder         = builder;
        this.typeSystem      = builder.typeSystem;
        this.className       = builder.art.className();
        this.typeInfo        = typeInfo;
        this.thisType        = thisType;
        this.jitType         = thisType.getJitType(typeSystem);
        this.callChain       = methodInfo.ensureOptimizedMethodChain(typeInfo);
        this.methodStruct    = callChain[callDepth].getMethodStructure();
        this.callDepth       = callDepth;
        this.methodDesc      = jmd;
        this.methodJitName   = methodInfo.ensureJitMethodName(typeSystem);
        this.isConstructor   = methodInfo.isCtorOrValidator();
        this.isStatic        = jmd.isStandardStatic && !isConstructor;
        this.isOptimized     = jmd.optimizedMD != null;
        this.typeMatrix      = new TypeMatrix(this);
        this.propertyHosting = hosting;
        this.isL2Primitive   = jitType.isJitPrimitiveL2Specialized(typeSystem);
    }

    /**
     * Construct {@link BuildContext} for a property accessor.
     */
    public BuildContext(CommonBuilder builder, TypeInfo typeInfo, PropertyInfo propInfo,
                        boolean isGetter, JitMethodDesc methodDesc) {
        this(builder, typeInfo, propInfo, isGetter, methodDesc, null);
    }

    /**
     * Compile an accessor with annotation state stored on the containing object.
     */
    public BuildContext(CommonBuilder builder, TypeInfo typeInfo, PropertyInfo propInfo,
                        boolean isGetter, JitMethodDesc methodDesc, PropertyHosting hosting) {
        this.builder         = builder;
        this.typeSystem      = builder.typeSystem;
        this.className       = builder.art.className();
        this.typeInfo        = typeInfo;
        this.thisType        = typeInfo.getType();
        this.jitType         = thisType.getJitType(typeSystem);
        this.callDepth       = 0;
        MethodBody[] chain   = isGetter
                ? propInfo.ensureOptimizedGetChain(typeInfo, null)
                : propInfo.ensureOptimizedSetChain(typeInfo, null);
        this.callChain       = hosting == null ? chain : hosting.getAccessorChain(chain);
        this.methodStruct    = callChain[0].getMethodStructure();
        this.methodDesc      = methodDesc;
        this.methodJitName   = isGetter
                ? propInfo.ensureGetterJitMethodName(typeSystem)
                : propInfo.ensureSetterJitMethodName(typeSystem);
        this.isStatic        = propInfo.isConstant();
        this.isConstructor   = false;
        this.isOptimized     = methodDesc.optimizedMD != null;
        this.typeMatrix      = new TypeMatrix(this);
        this.propertyHosting = hosting;
        this.isL2Primitive   = jitType.isJitPrimitiveL2Specialized(typeSystem);
    }

    /**
     * Construct {@link BuildContext} for a synthetic method in the call chain.
     */
    private BuildContext(BuildContext bctx, String jitName, int callDepth) {
        MethodBody    body = bctx.callChain[callDepth];
        JitMethodDesc jmd  = body.getJitDesc(bctx.typeSystem, bctx.getMethodTargetType());

        this.builder         = bctx.builder;
        this.typeSystem      = bctx.builder.typeSystem;
        this.className       = bctx.className;
        this.typeInfo        = bctx.typeInfo;
        this.thisType        = bctx.thisType;
        this.jitType         = bctx.jitType;
        this.callChain       = bctx.callChain;
        this.methodStruct    = body.getMethodStructure();
        this.callDepth       = callDepth;
        this.methodDesc      = bctx.methodDesc instanceof JitDetachedBodyDesc detached
                                    ? jmd.asDetached(detached.receiverCD) : jmd;
        this.methodJitName   = jitName;
        this.isStatic        = bctx.isStatic;
        this.isConstructor   = bctx.isConstructor;
        this.isOptimized     = methodDesc.optimizedMD != null;
        this.typeMatrix      = new TypeMatrix(this);
        this.propertyHosting = bctx.propertyHosting;
        this.isL2Primitive   = bctx.isL2Primitive;
    }

    /**
     * Construct {@link BuildContext} for a synthetic function or a constructor finalizer.
     *
     * Note: a synthetic body has its own calling convention, e.g. a static lambda in a constructor.
     * Note 2: constructors operate on STRUCT view, but finalizers operate on PRIVATE
     */
    private BuildContext(BuildContext bctx, String jitName, MethodBody body, JitMethodDesc jmd) {
        boolean isFinalizer = body.getMethodStructure().isConstructorFinalizer();

        this.builder         = bctx.builder;
        this.typeSystem      = bctx.builder.typeSystem;
        this.className       = bctx.className;
        this.typeInfo        = isFinalizer
                ? bctx.typeInfo.getType().ensureAccess(Access.PRIVATE).ensureTypeInfo()
                : bctx.typeInfo;
        this.thisType        = bctx.thisType;
        this.jitType         = bctx.jitType;
        this.callChain       = isFinalizer ? new MethodBody[] {body} : bctx.callChain;
        this.methodStruct    = body.getMethodStructure();
        this.callDepth       = 0;
        this.methodDesc      = jmd;
        this.methodJitName   = jitName;
        this.isConstructor   = methodStruct.isConstructor() || methodStruct.isValidator();
        this.isStatic        = jmd.isStandardStatic && !isConstructor;
        this.isOptimized     = methodDesc.optimizedMD != null;
        this.typeMatrix      = new TypeMatrix(this);
        this.propertyHosting = bctx.propertyHosting;
        this.isL2Primitive   = bctx.isL2Primitive;
    }

    public final CommonBuilder   builder;
    public final TypeSystem      typeSystem;
    public final String          className;
    public final TypeInfo        typeInfo;      // PRIVATE or STRUCT
    public final TypeConstant    thisType;      // PRIVATE or STRUCT
    public final TypeConstant    jitType;       // PUBLIC
    public final int             callDepth;
    public final MethodBody[]    callChain;
    public final MethodStructure methodStruct;
    public final JitMethodDesc   methodDesc;
    public final String          methodJitName; // standard name
    public final boolean         isOptimized;
    public final boolean         isL2Primitive; // parameterized by primitive type (e.g. List<Int>)
    public final boolean         isStatic;      // no "this" register; constructors are tracked below
    public final boolean         isConstructor;

    /**
     * Hosting information for the property's logical Ref/Var implementation whose Java receiver
     * is the containing object; null otherwise.
     */
    public final PropertyHosting propertyHosting;

    /**
     * The map of {@link RegisterInfo}s indexed by the register id.
     */
    public final Map<Integer, RegisterInfo> registerInfos = new HashMap<>();

    /**
     * The {@link TypeMatrix} for this method.
     */
    public final TypeMatrix typeMatrix;

    /**
     * The current line number.
     */
    public int lineNumber;

    /**
     * The top index of the Java stack for this method.
     */
    public int maxLocal;

    /**
     * The current scope.
     */
    public Scope scope;

    /**
     * The current op address.
     */
    private int currOpAddr;

    private BitSet branchTargets;

    /**
     * The registers whose Java slots require verifier-visible default values because they are not
     * assigned on every incoming control-flow path.
     */
    private final Set<Integer> conditionalRegisters = new HashSet<>();

    /**
     * The stack of synthetic {@link RegisterInfo}s that are used internally.
     */
    private final Deque<RegisterInfo> tempRegStack = new ArrayDeque<>();

    /**
     * The Map of registers that require Ref boxing. Values are "True" for Vars nad "False" for refs.
     */
    private Map<Integer, Boolean> refs;

    /**
     * Deferred compilation context.
     */
    private BuildContext deferred;

    /**
     * @return the ConstantPool used by this {@link BuildContext}.
     */
    public ConstantPool pool() {
        return typeSystem.pool();
    }

    /**
     * @return the {@link ClassDesc} for this context's {@link #typeInfo}
     */
    public ClassDesc cd() {
        return JitTypeDesc.getJitClass(typeSystem, thisType);
    }

    /**
     * @return the logical receiver supplying the method's generic bindings
     */
    public TypeConstant getMethodTargetType() {
        return propertyHosting == null ? thisType : propertyHosting.refType;
    }

    /**
     * Generate the method code.
     */
    public void assembleCode(CodeBuilder code) {
        Op[] ops = methodStruct.getOps();

        enterMethod(code);
        preprocess(code, ops);
        process(code, ops);

        exitMethod(code);
    }

    /**
     * Preprocess the ops and collect all necessary information to produce the code for "finally"
     * blocks.
     *
     * <p>For every GUARD_ALL - FINALLY - E_FINALLY block we create synthetic variables to generate
     * conditional jumps as necessary. As an example, for a block:
     * <pre>{@code
     *  Loop:
     *    while (True) {
     *      try {
     *          return foo();
     *      } catch (Exception1 e1) {
     *          bar1();
     *          continue;
     *      } catch (ExceptionN eN) {
     *          barN();
     *          break;
     *      } finally {
     *          fin();
     *      }
     *   }
     * }</pre>
     *
     * <p>we produce the bytecode that look like the following pseudocode:
     *
     * <pre>{@code
     *     Throwable $rethrow  = null;
     *     boolean   $jump1    = false;
     *     boolean   $jump2    = false;
     *     boolean   $doReturn = false;
     *     R1        $r1;
     *     try {
     *         try {
     *             $r1 = foo();
     *             $doReturn = true;
     *             GOTO Fin:
     *         } catch (Exception1 e1) {
     *             $rethrow = e1;
     *             bar1();
     *             $jump1 = true;
     *             GOTO Fin:
     *         } catch (ExceptionN eN) {
     *             $rethrow = eN;
     *             barn();
     *             $jump2 = true;
     *             GOTO Fin:
     *         }
     *     } catch (Throwable $t) {
     *         $rethrow = $t;
     *     }
     *
     *  Fin:
     *     fin();
     *
     *     if ($rethrow != null) throw $rethrow
     *     if ($jump1) GOTO Loop.Continue
     *     if ($jump2) GOTO Loop.Exit
     *     if ($doReturn) return $r1
     * }</pre>
     */
    public void preprocess(CodeBuilder code, Op[] ops) {
        Scope origScope = scope;
        scope = origScope.startPreprocessing();

        // these are only ever touched from inside a GuardAll region, so the op stream guarantees
        // they are set by the time they are read; we initialize them up front anyway, so that is a
        // property of the code rather than of the op stream
        Deque<Integer>       guardStack    = new ArrayDeque<>();
        Deque<List<Integer>> jumpAddrStack = new ArrayDeque<>();
        Deque<List<Integer>> jumpDestStack = new ArrayDeque<>();

        int                   guardAddr = -1;                // the address of the last GuardAll op
        int                   finAddr   = -1;                // the address of the last FinallyEnd op
        List<Integer>         jumpsAddr = new ArrayList<>(); // the addresses of Jump ops
        List<Integer>         jumpsDest = new ArrayList<>(); // the addresses of jump destinations
        Map<Integer, Boolean> refs      = null;              // the ids of registers that need to be boxed as Refs
        boolean               doReturn  = false;             // indicates whether FinallyEnd should generate returns
        for (int iPC = 0, opsCount = ops.length; iPC < opsCount; iPC++) {
            Op op = ops[currOpAddr = iPC];
            switch (op) {
            case GuardAll _:
                if (guardAddr >= 0) {
                    // nested inside an enclosing GuardAll; set its state aside
                    guardStack.push(guardAddr);
                    jumpAddrStack.push(jumpsAddr);
                    jumpDestStack.push(jumpsDest);
                }
                jumpsAddr = new ArrayList<>();
                jumpsDest = new ArrayList<>();
                guardAddr = iPC;
                break;

            case Jump jump:
                if (jump.shouldCallFinally()) {
                    jumpsAddr.add(iPC);
                }
                break;

            case OpReturn ret:
                if (ret.shouldCallFinally()) {
                    jumpsAddr.add(iPC);
                }
                break;

            case FinallyStart _:
                if (!jumpsAddr.isEmpty()) {
                    for (int jumpAddr : jumpsAddr) {
                        switch (ops[jumpAddr]) {
                        case Jump jump:
                            jumpsDest.add(jump.exchangeJump(this, code, iPC));
                            break;
                        case OpReturn ret:
                            ret.registerJump(iPC);
                            doReturn = true;
                            break;
                        default:
                             throw new IllegalStateException();
                        }
                    }
                // all the jump ops within the finally block are handled by the parent "finally"
                jumpsAddr = jumpAddrStack.isEmpty()
                        ? new ArrayList<>()
                        : jumpAddrStack.pop();
                }

                if (finAddr != -1 && doReturn) {
                    // the previous "FinallyEnd" needs to jump here upon a return
                    ((FinallyEnd) ops[finAddr]).registerJump(iPC);
                }
                break;

            case FinallyEnd finallyEnd:
                GuardAll guardAll = (GuardAll) ops[guardAddr];
                guardAddr = guardStack.isEmpty()
                        ? -1
                        : guardStack.pop();

                // only the very top GuardAll allocates the return values
                guardAll.registerJumps(jumpsDest, doReturn && guardAddr == -1);

                jumpsDest = jumpDestStack.isEmpty()
                        ? new ArrayList<>()
                        : jumpDestStack.pop();
                if (guardAddr == -1) {
                    doReturn = false;
                    finAddr  = -1;
                } else {
                    // the next FinallyEnd will tell us where to jump upon a return
                    finAddr = iPC;
                }

                if (iPC == ops.length - 1 || !ops[iPC + 1].isReachable()) {
                    finallyEnd.setCompletes(false);
                }
                break;

            case OpMove moveOp:
                if (moveOp instanceof MoveRef || moveOp instanceof MoveVar) {
                    int regId = moveOp.getRegisterId();
                    if (regId >= 0) {
                        if (refs == null) {
                            refs = new HashMap<>();
                        }
                        refs.put(regId, moveOp instanceof MoveVar);
                    }
                }
                break;

            case org.xvm.asm.op.Label label:
                // there is a chance we are compiling the same ops multiple times (for different
                // formal types)
                label.clear();
                break;

            case Guarded guarded:
                // ditto
                guarded.clear();
                break;

            default:
                break;
            }

            computeTypes(op);
        }

        if (refs == null) {
            refs = Collections.emptyMap();
        } else {
            for (Map.Entry<Integer, Boolean> entry : refs.entrySet()) {
                int regId = entry.getKey();
                if (regId < 0) {
                    // predefined registers are read-only; we can create Refs on-the-spot
                    continue;
                }
                RegisterInfo reg = registerInfos.get(regId);
                if (reg != null) {
                    // some method code takes a ref of a method argument; we need to box it right
                    // away, create a Ref object and replace the corresponding register
                    Parameter param = methodStruct.getParam(regId);
                    int       slot  = origScope.allocateLocal(regId, TypeKind.REFERENCE);
                    boolean   isVar = entry.getValue();

                    Runnable referentLoader = () -> {
                        reg.load(code);
                        if (reg.flavor().isOptimized) {
                            Builder.box(code, reg);
                        }};
                    buildCreateRef(code, param.getType(), isVar, referentLoader);

                    code.astore(slot);

                    RegisterInfo ref = new Ref(this, regId, slot, param.getName(), isVar,
                            param.getType(), reg.flavor());
                    registerInfos.put(regId, ref);
                }
            }
        }

        // finish the preprocessing phase
        this.refs  = refs;
        this.scope = origScope;
    }

    private void computeTypes(Op op) {
        // process scope changes even in unreachable code
        if (typeMatrix.isReached(currOpAddr) || op.isEnter() || op.isExit()) {
            op.computeTypes(this);
        }
    }

    /**
     * Recompute the types from LOOP at {@code loopAddr} up to, but excluding, LOOP_END at
     * {@code endAddr}.
     */
    public void recomputeLoopTypes(int loopAddr, int endAddr) {
        Op[] ops = methodStruct.getOps();

        for (currOpAddr = loopAddr; currOpAddr < endAddr; currOpAddr++) {
            computeTypes(ops[currOpAddr]);
        }
    }

    /**
     * Process the ops - build the corresponding bytecode.
     */
    public void process(CodeBuilder code, Op[] ops) {
        for (int iPC = 0, c = ops.length; iPC < c; iPC++) {
            try {
                Op op = ops[currOpAddr = iPC];
                // specialized switches can leave whole cases unreachable
                if (!typeMatrix.isReached(iPC) && !op.isEnter() && !op.isExit()) {
                    continue;
                }
                int skipTo = op.build(this, code);
                if (skipTo != -1) {
                    iPC = skipTo - 1;
                }
            } catch (Throwable e) {
                MethodStructure struct = methodStruct;
                StringBuilder sb = new StringBuilder();
                sb.append(className)
                    .append('.')
                    .append(struct.getIdentityConstant().getName())
                    .append('(')
                    .append(struct.getContainingClass().getSourceFileName());

                int nLine = struct.calculateLineNumber(iPC);
                if (nLine > 0) {
                    sb.append(':').append(nLine);
                } else {
                    sb.append(" iPC=").append(iPC);
                }
                sb.append(')');
                throw new RuntimeException("Failed to generate code for " +
                    "op=" + Op.toName(ops[iPC].getOpCode()) + "\n" + sb, e);
            }
        }
    }

    /**
     * Add a deferred compilation context.
     */
    public void deferAssembly(BuildContext bctx) {
        if (this.deferred != null) {
            bctx.deferred = this.deferred;
        }
        this.deferred = bctx;
    }

    /**
     * @return (optional) deferred compilation context
     */
    public BuildContext getDeferred() {
        return deferred;
    }

    /**
     * Add an action for the specified op address.
     */
    public void addAction(int opAddr, OpAction action) {
        assert opAddr > currOpAddr;

        Op[] ops = methodStruct.getOps();
        Op   op  = ops[opAddr];

        if (op instanceof org.xvm.asm.op.Label label) {
            label.setAction(action);
        } else {
            org.xvm.asm.op.Label label = new org.xvm.asm.op.Label(opAddr);
            label.setAction(action);
            label.append(op);
            ops[opAddr] = label;
        }
    }

    /**
     * Get the constant for the specified argument index.
     */
    public Constant getConstant(int argId) {
        assert argId <= Op.CONSTANT_OFFSET;
        return methodStruct.getLocalConstants()[Op.CONSTANT_OFFSET - argId];
    }

    /**
     * @return true iff the argument id represents a register
     */
    public boolean isRegister(int argId) {
        return argId >= 0 || argId == Op.A_THIS;
    }

    /**
     * @return true iff the argument id represents a local property
     */
    public boolean isProperty(int argId) {
        if (argId <= Op.CONSTANT_OFFSET) {
            assert getConstant(argId) instanceof PropertyConstant;
            return true;
        }
        return false;
    }

    /**
     * @return true iff the argument id represents a generic property
     */
    public boolean isGenericProperty(int argId) {
        return argId <= Op.CONSTANT_OFFSET &&
                getConstant(argId) instanceof PropertyConstant prop && prop.isFormalType();
    }

    /**
     * Obtain the Constant at the specified index, verifying it is of the expected type.
     *
     * @param argId  the argument id
     * @param type   the expected type of the constant
     * @param <T>    the Constant type
     *
     * @return the constant, cast to the expected type
     *
     * @throws IllegalStateException if the constant is not of the expected type
     */
    public <T extends Constant> T getConstant(int argId, Class<T> type) {
        Constant constant = getConstant(argId);
        try {
            return type.cast(constant);
        } catch (ClassCastException e) {
            throw new IllegalStateException("Expected " + type.getSimpleName() +
                ", found " + (constant == null ? "null" : constant.getClass().getSimpleName()), e);
        }
    }

    /**
     * Get the String value for the specified argument index.
     */
    public String getString(int argId) {
        return getConstant(argId, StringConstant.class).getValue();
    }

    /**
     * Get the type for the specified argument index.
     */
    public TypeConstant getTypeConstant(int argId) {
        return resolveSpecialized(getConstant(argId, TypeConstant.class));
    }

    /**
     * Prepare the compilation.
     */
    public void enterMethod(CodeBuilder code) {
        boolean debugInfo = builder.isDebugInfo();

        lineNumber = 1; // XVM ops are 0 based; Java is 1-based
        scope      = new Scope(this, code);
        code
            .lineNumber(methodStruct.getSourceLineNumber() + 1)
            .labelBinding(scope.startLabel);

        if (debugInfo) {
            int ctxParam = isOptimized ? methodDesc.optimizedCtx() : methodDesc.standardCtx();
            code.localVariable(code.parameterSlot(ctxParam), "$ctx", CD_Ctx,
                    scope.startLabel, scope.endLabel);
        }

        Constant[] constants = methodStruct.getLocalConstants();
        for (int i = 0, c = constants.length; i < c; i++) {
            int argId = Op.CONSTANT_OFFSET - i;
            Constant constant = constants[i];
            if (constant instanceof PropertyConstant prop && prop.isFormalType()) {
                typeMatrix.declareGenericProperty(argId, prop);
            }
        }

        int            implicitCount = methodDesc.getImplicitParamCount(); // e.g. $ctx, $cctx, thi$
        ClassDesc      CD_this       = builder.getThisCD(this);
        JitParamDesc[] params        = isOptimized
                ? methodDesc.optimizedParams : methodDesc.standardParams;
        if (isConstructor) {
            TypeConstant structType = thisType.ensureAccess(Access.STRUCT);
            registerInfos.put(Op.A_THIS,
                    new SingleSlot(Op.A_THIS, implicitCount - 1, Specific,
                            structType, CD_this, "thi$"));
            declareThis(structType);
        } else if (isStatic) {
            typeMatrix.ensureMutableView(0);
        } else if (!thisType.isJitPrimitive()) {
            RegisterInfo regThis = new SingleSlot(Op.A_THIS, 0, Specific, thisType, CD_this, "thi$");

            // interface bodies may need a native-class view of this (e.g. Service -> nService);
            // native Ref/Var bodies already use their concrete receiver type
            if (thisType.isInterfaceType() && !thisType.isNativeRef()) {
                ClassDesc cdValue = builder.getCCDesc(thisType);
                if (!cdValue.equals(CD_this)) {
                    regThis = new Narrowed(Op.A_THIS, regThis.slots(), thisType, Specific, cdValue,
                            regThis.slotCds(), "thi$", 0, regThis);
                }
            }

            registerInfos.put(Op.A_THIS, regThis);
            declareThis(thisType);
        }

        for (int i = 0, c = params.length; i < c; i++) {
            JitParamDesc paramDesc = params[i];
            int          varIndex  = paramDesc.index;
            boolean      isThis    = varIndex == -1;
            Parameter    param;
            String       name;
            TypeConstant type;
            int          slot;
            if (isThis) {
                // primitive "thi$"
                varIndex = Op.A_THIS;
                param    = null;        // not used by Primitive or XvmPrimitive flavors
                name     = "thi$";
                type     = thisType;
                slot     = code.parameterSlot(0);
            } else {
                param = methodStruct.getParam(varIndex);
                name  = param.getName();
                type  = resolveSpecialized(param.getType());
                slot  = code.parameterSlot(implicitCount + i); // compensate for implicits
            }

            if (debugInfo) {
                code.localVariable(slot, name, paramDesc.cd, scope.startLabel, scope.endLabel);
            }
            scope.topReg = Math.max(scope.topReg, varIndex + 1);

            JitFlavor flavor      = paramDesc.flavor;
            boolean   withDefault = false;

            if ((flavor == Specific || flavor == SpecificWithDefault) &&
                    !paramDesc.cd.equals(builder.getCCDesc(type))) {
                // a resolved parameter can be narrower than its erased Java signature
                flavor = flavor == Specific ? Widened : WidenedWithDefault;
            }

            // HasherMap.hashCode declares "value" as CompileType, but the Java parameter can
            // be iHasherMap<Int, Shareable>. Keep CompileType in the type matrix so adjustRegister
            // can cast from the slot's actual type when the body needs the central HasherMap
            TypeConstant regType = flavor.isOptimized || type.isTypeParameter()
                    ? paramDesc.type : type;
            switch (flavor) {
            case Primitive, Specific, Widened: {
                registerInfos.put(varIndex,
                        new SingleSlot(varIndex, slot, flavor, regType, paramDesc.cd, name));
                break;
            }

            case PrimitiveWithDefault, SpecificWithDefault, WidenedWithDefault: {
                // "thi$" can never be of "*WithDefault" flavor so param is set here and other
                // cases below
                assert param != null && param.hasDefaultValue();

                Label ifNotDefault = code.newLabel();
                if (flavor == PrimitiveWithDefault) {
                    // if the "extSlot" is "true", use the value from the method structure
                    int extSlot = code.parameterSlot(implicitCount + i + 1);
                    i++; // we consumed the next param
                    code.iload(extSlot)
                        .ifeq(ifNotDefault);
                } else {
                    // if the value is "null", use the value from the method structure
                    code.aload(slot)
                        .ifnonnull(ifNotDefault);
                }
                RegisterInfo defaultReg = loadConstant(code, param.getDefaultValue());
                assert defaultReg.type().isA(type);

                if (defaultReg.cd().isPrimitive() && flavor != PrimitiveWithDefault) {
                    Builder.box(code, defaultReg);
                }
                Builder.store(code, paramDesc.cd, slot);
                code.labelBinding(ifNotDefault);

                flavor = flavor.baseFlavor;

                registerInfos.put(varIndex,
                        new SingleSlot(varIndex, slot, flavor, regType, paramDesc.cd, name));
                break;
            }

            case NullablePrimitiveWithDefault: {
                assert param != null && param.hasDefaultValue();

                Label ifNotDefault = code.newLabel();
                int   extSlot      = code.parameterSlot(implicitCount + i + 1);

                // if the "extSlot" is -1, use the default value from the method structure,
                // otherwise it's a NullablePrimitive
                code.iload(extSlot)
                    .iconst_m1()
                    .if_icmpne(ifNotDefault);

                RegisterInfo defaultReg = loadConstant(code, param.getDefaultValue());
                assert defaultReg.type().isA(type);

                if (defaultReg.type().isOnlyNullable()) {
                    // Null value; get rid of it and store "true"
                    code.pop()
                        .iconst_1();
                } else {
                    // not Null - store the primitive and "false"
                    assert defaultReg.flavor() == Primitive;
                    Builder.store(code, defaultReg.cd(), slot);
                    code.iconst_0();
                }
                code.istore(extSlot)
                    .labelBinding(ifNotDefault);
                // fall through!
            }

            case NullablePrimitive: {
                int extSlot = code.parameterSlot(implicitCount + i + 1);
                i++; // we consumed the next param

                registerInfos.put(varIndex,
                    new ExtendedSlot(varIndex, slot, extSlot, NullablePrimitive,
                        paramDesc.type, paramDesc.cd, name));
                break;
            }

            case XvmPrimitiveWithDefault, NullableXvmPrimitiveWithDefault: {
                assert param != null && param.hasDefaultValue();

                ClassDesc[] cds          = JitTypeDesc.getXvmPrimitiveClasses(paramDesc.type);
                Label       ifNotDefault = code.newLabel();
                int         extSlot      = code.parameterSlot(implicitCount + i + cds.length);

                code.iload(extSlot);
                if (flavor == XvmPrimitiveWithDefault) {
                    // if the "extSlot" is 1, use the default value from the method structure;
                    // otherwise it's an XvmPrimitive
                    code.iconst_1();
                } else {
                    // if the "extSlot" is -1, use the default value from the method structure;
                    // otherwise it's a NullableXvmPrimitive
                    code.iconst_m1();
                }
                code.if_icmpne(ifNotDefault);

                RegisterInfo defaultReg = loadConstant(code, param.getDefaultValue());
                assert defaultReg.type().isA(type);

                if (defaultReg.type().isOnlyNullable()) {
                    // Null value; get rid of it and store "true"
                    code.pop()
                        .iconst_1();
                } else {
                    // not Null - store the multi-slot primitives (in the reverse order) and "false"
                    assert defaultReg.flavor() == XvmPrimitive;
                    for (int j = cds.length - 1; j >= 0; j--) {
                        slot = code.parameterSlot(implicitCount + i + j);
                        Builder.store(code, cds[j], slot);
                    }
                    code.iconst_0();
                }
                code.istore(extSlot)
                    .labelBinding(ifNotDefault);
                flavor      = flavor.baseFlavor;
                withDefault = true;
                // fall through!
            }

            case XvmPrimitive, NullableXvmPrimitive: {
                ClassDesc[] cds   = JitTypeDesc.getXvmPrimitiveClasses(paramDesc.type);
                int[]       slots = new int[cds.length];

                for (int j = 0; j < cds.length; j++) {
                    slots[j] = code.parameterSlot(isThis ? j : implicitCount + i + j);
                }
                i += cds.length - 1; // we consumed the next params

                int extSlot;
                if (flavor == XvmPrimitive) {
                    extSlot = NO_EXT;
                    if (withDefault) {
                        i++; // skip the next param
                    }
                } else {
                    extSlot = code.parameterSlot(implicitCount + i + 1);
                    i++; // we consumed the next param
                }

                ClassDesc cd = flavor == NullableXvmPrimitive
                        ? JitTypeDesc.getNullableXvmPrimitiveClass(paramDesc.type)
                        : JitTypeDesc.getXvmPrimitiveClass(paramDesc.type);

                registerInfos.put(varIndex, new MultiSlot(varIndex, slots, extSlot,
                        flavor, paramDesc.type, cd, cds, name));
                break;
            }
            }
        typeMatrix.declare(-1, varIndex, type);
        }

        MethodStructure finalizer = methodStruct.isConstructor()
                ? methodStruct.getConstructFinally() : null;
        if (finalizer != null) {
            // capture this constructor's finalizer for invocation after construction succeeds
            MethodBody    body = new MethodBody(finalizer);
            JitMethodDesc desc = body.getJitDesc(typeSystem, getMethodTargetType());

            if (thisType.isJitDerivedVirtualChild()) {
                // a derived child's receiver may not extend the Java class holding the body
                desc = desc.asDetached(CD_this);
            }

            MethodConstant id = body.getIdentity();
            if (propertyHosting != null) {
                // the same annotation on different properties has distinct hosted state;
                // scope the finalizer identity to the property so each gets its own body
                id = propertyHosting.nestedIdentity(id);
            }

            // two annotations can have finalizers with the same signature
            String name = "finally$" + pool().register(id).getPosition();
            deferAssembly(new BuildContext(this, name, body, desc));

            registerFinalizer(code, name, desc, implicitCount, params);
        }
    }

    /**
     * Declare the type of {@code this} in the {@link TypeMatrix} at method entry.
     *
     * <p>Preserve the formal type parameters of {@code this} so that property reads and method
     * calls retain the same formal types as the method's parameters and local variables.
     *
     * <p>In a mixin body, {@code this} must satisfy the mixin's constraints and provide access to
     * the incorporating class's members.
     *
     * @param thisType  the type of {@code this} with {@code PRIVATE} or {@code STRUCT} access
     */
    private void declareThis(TypeConstant thisType) {
        if (propertyHosting == null && !isL2Primitive && builder.isSpecialized()) {
            // for example, when embedding ListMapIndex.buildIndex() in ListMap, combine
            // ListMapIndex<Key, Value> and ListMap<Key, Value> to compile:
            //
            //     for (Key key : keyArray) {
            //         Int hash = Key.hashCode(key);
            //     }
            //
            // ListMap declares the "Key[] keyArray" property, while ListMapIndex
            // constrains Key to Hashable
            TypeConstant declaringType = methodStruct.getContainingClass().getFormalType();
            TypeConstant hostingType   = typeInfo.getIdentity().getFormalType();

            thisType = declaringType.combine(pool(), hostingType).ensureAccess(thisType.getAccess());
        }
        typeMatrix.declare(-1, Op.A_THIS, thisType);
    }

    /**
     * Capture a constructor finalizer as a Runnable and register it with the constructor context,
     * preserving the captured values' JVM representations.
     *
     * @param name           the finalizer's method name without the optimization suffix
     * @param desc           the descriptor of the finalizer body
     * @param implicitCount  the number of implicit constructor parameters, ending with the receiver
     * @param params         the constructor's explicit JVM parameters, including primitive
     *                       components and default flags
     */
    private void registerFinalizer(CodeBuilder code, String name, JitMethodDesc desc,
                                   int implicitCount, JitParamDesc[] params) {
        // ordinary finalizers are instance methods, but virtual-child bodies can be detached
        MethodTypeDesc         finalizerMD     = desc.isOptimized ? desc.optimizedMD : desc.standardMD;
        Kind                   kind            = desc instanceof JitDetachedBodyDesc ? Kind.STATIC : Kind.VIRTUAL;
        DirectMethodHandleDesc finalizerHandle = MethodHandleDesc.ofMethod(kind,
                builder.art.CD(), name + (desc.isOptimized ? OPT : ""), finalizerMD);

        // the handle's invocation type includes the receiver for either calling convention
        // factoryMD: (C, Ctx, X, Y, Z) -> Runnable; captures the supplied values
        // runMD:     () -> void; Runnable.run() forwards those values to the finalizer body
        // primitive body parameters remain primitive factory parameters; no boxing is needed
        ClassDesc      CD_runnable = ClassDesc.of(Runnable.class.getName());
        MethodTypeDesc runMD       = MTD_void;
        MethodTypeDesc factoryMD   = finalizerHandle.invocationType().changeReturnType(CD_runnable);

        // describe the bootstrap method the JVM uses to link the factory
        DirectMethodHandleDesc bootstrap = MethodHandleDesc.ofMethod(Kind.STATIC,
                ClassDesc.of(LambdaMetafactory.class.getName()), "metafactory",
                md(CD_CallSite,
                        CD_MethodHandles_Lookup, // caller access supplied by the JVM
                        CD_String,               // invokedynamic method name: "run"
                        CD_MethodType,           // invokedynamic factory signature
                        CD_MethodType,           // declared interface method signature
                        CD_MethodHandle,         // finalizer implementation to invoke
                        CD_MethodType));         // adapted interface method signature

        // at linkage the JVM calls metafactory with (caller Lookup, "run", factoryMD), followed
        // by these three constants; executions of the linked factory create captured Runnables
        // Runnable has no generic signature to adapt, so its declared and adapted runMD match
        DynamicCallSiteDesc factory = DynamicCallSiteDesc.of(bootstrap, "run", factoryMD,
                runMD,           // Runnable's declared run() signature
                finalizerHandle, // the implementation invoked by run()
                runMD);          // run() signature after adaptation; unchanged for Runnable

        // capture arguments before the constructor can change its parameter registers
        // final X savedX = x;
        // final Y savedY = y;
        // final Z savedZ = z;
        // cctx.push(() -> thi$.finally$17(ctx, savedX, savedY, savedZ));
        loadCtorCtx(code);

        // the receiver is the last implicit constructor parameter
        code.aload(code.parameterSlot(implicitCount - 1));
        loadCtx(code);

        // copy each JVM component directly, including primitives and their auxiliary flags
        for (int i = 0; i < params.length; i++) {
            Builder.load(code, params[i].cd, code.parameterSlot(implicitCount + i));
        }

        // stack: cctx, thi$, ctx, args...; the factory consumes the captured values
        code.invokedynamic(factory);

        // stack: cctx, Runnable; register it for invocation after construction succeeds
        code.invokevirtual(CD_CtorCtx, "push", md(CD_void, CD_runnable));
    }

    /**
     * Finish the compilation.
     */
    public void exitMethod(CodeBuilder code) {
        code.labelBinding(scope.endLabel);
    }

    /**
     * @return the newly entered scope
     */
    public Scope enterScope(CodeBuilder code) {
        scope = scope.enter(currOpAddr);

        if (!scope.preprocess) {
            code.labelBinding(scope.startLabel);
        }
        return scope;
    }

    /**
     * @return the exited scope
     */
    public Scope exitScope(CodeBuilder code) {
        Scope prevScope = scope;
        scope = prevScope.exit();

        boolean isReached = typeMatrix.isReached(currOpAddr);

        // clear up the old scope's entries
        typeMatrix.removeRegisters(isReached ? currOpAddr : currOpAddr + 1, scope.topReg);

        if (!scope.preprocess) {
            for (var it = registerInfos.entrySet().iterator(); it.hasNext();) {
                var entry = it.next();
                if (entry.getKey() >= scope.topReg) {
                    // remove the register
                    it.remove();
                }
                if (entry.getValue() instanceof Narrowed narrowedReg &&
                        narrowedReg.scopeDepth() > scope.depth) {
                    // copy the data and reset the register type
                    // TODO: track the data change to prevent unnecessary copy
                    RegisterInfo origReg = narrowedReg.origReg();
                    if (narrowedReg.slot() != origReg.slot()) {
                        moveRegister(code, narrowedReg.load(code), origReg);
                    }
                    entry.setValue(origReg);
                } else if (entry.getValue() instanceof Ref narrowedRef &&
                        narrowedRef.origRef() != null && narrowedRef.scopeDepth() > scope.depth) {
                    entry.setValue(narrowedRef.origRef());
                }
            }
        }

        return prevScope;
    }

    /**
     * @return {@code true} if there is a {@link org.xvm.asm.op.Label} op associated with the
     *         specified Op address and its label has been bound.
     */
    public boolean isOpLabeled(int opAddress) {
        Op[] ops = methodStruct.getOps();
        Op   op  = ops[opAddress];
        return op instanceof org.xvm.asm.op.Label && ((org.xvm.asm.op.Label) op).isBound();
    }

    /**
     * Check for incoming branches during preprocessing, before Java labels have been bound.
     */
    public boolean isBranchTarget(int address) {
        if (branchTargets == null) {
            Op[] ops = methodStruct.getOps();
            branchTargets = new BitSet(ops.length);
            List<Integer> offsets = new ArrayList<>();
            for (int i = 0; i < ops.length; i++) {
                if (ops[i].branches(ops, offsets)) {
                    for (int offset : offsets) {
                        branchTargets.set(i + offset);
                    }
                    offsets.clear();
                }
            }
        }
        return branchTargets.get(address);
    }

    /**
     * Ensure there is a Java label associated with the specified Op address.
     */
    public java.lang.classfile.Label ensureLabel(CodeBuilder code, int opAddress) {
        Op[] ops = methodStruct.getOps();
        Op   op  = ops[opAddress];
        if (op instanceof org.xvm.asm.op.Label label) {
            java.lang.classfile.Label javaLabel = label.getLabel();
            if (javaLabel == null) {
                label.setLabel(javaLabel = code.newLabel());
            }
            return javaLabel;
        }
        // replace the original op with a Label op
        java.lang.classfile.Label javaLabel = code.newLabel();
        org.xvm.asm.op.Label      xvmLabel  = new org.xvm.asm.op.Label(opAddress);

        xvmLabel.setLabel(javaLabel);
        xvmLabel.append(op);
        ops[opAddress] = xvmLabel;
        return javaLabel;
    }

    /**
     * Add a {@link Guarded} label to the specified {@link CatchStart} or {@link FinallyStart} op.
     */
    public void ensureGuarded(int opAddress) {
        Op[] ops = methodStruct.getOps();
        Op   op  = ops[opAddress];
        if (op instanceof Guarded guarded) {
            guarded.setScope(scope);
        } else if (op instanceof CatchStart catchOp) {
            Guarded xvmLabel = new Guarded(scope);
            xvmLabel.append(catchOp);
            ops[opAddress] = xvmLabel;
        } else {
            throw new IllegalStateException("Only CatchStart can be guarded");
        }
    }

    /**
     * Build the code to load the Ctx instance on the Java stack.
     */
    public CodeBuilder loadCtx(CodeBuilder code) {
        code.aload(ctxSlot(code));
        return code;
    }

    /**
     * @return the Java slot containing the current context
     */
    public int ctxSlot(CodeBuilder code) {
        int ctxParam = isOptimized ? methodDesc.optimizedCtx() : methodDesc.standardCtx();
        return code.parameterSlot(ctxParam);
    }

    /**
     * Store a return value into the current context.
     */
    public void storeToContext(CodeBuilder code, ClassDesc cd, int returnIndex) {
        Builder.storeToContext(code, cd, returnIndex, ctxSlot(code));
    }

    /**
     * Store a range of optimized return components from the Java stack into the current context.
     * The components are stored in reverse order to match their stack order.
     */
    public void storeOptReturnsToContext(CodeBuilder code, int[] returnIndexes, int first, int count) {
        for (int i = first + count - 1; i >= first; i--) {
            JitParamDesc retDesc = methodDesc.optimizedReturns[returnIndexes[i]];
            storeToContext(code, retDesc.cd, retDesc.altIndex);
        }
    }

    /**
     * Load a return value from the current context.
     */
    public void loadFromContext(CodeBuilder code, ClassDesc cd, int returnIndex) {
        Builder.loadFromContext(code, cd, returnIndex, ctxSlot(code));
    }

    /**
     * Load the optimized components of the specified Ecstasy return that reside in the current
     * context onto the Java stack. The primary component of return zero is already on the stack.
     */
    public void loadFromContext(CodeBuilder code, JitMethodDesc jmd, int returnIndex) {
        int[] returnIndexes = jmd.getAllOptimizedReturnIndexes(returnIndex);
        int   first         = returnIndex == 0 ? 1 : 0;
        loadFromContext(code, jmd, returnIndexes, first, returnIndexes.length - first);
    }

    /**
     * Load a range of optimized return values from the current context onto the Java stack.
     */
    public void loadFromContext(CodeBuilder code, JitMethodDesc jmd, int[] returnIndexes,
                                int first, int count) {
        for (int i = first, end = first + count; i < end; i++) {
            JitParamDesc retDesc = jmd.optimizedReturns[returnIndexes[i]];
            loadFromContext(code, retDesc.cd, retDesc.altIndex);
        }
    }

    /**
     * Build the code to load or create a CtorCtx instance on the Java stack.
     */
    public CodeBuilder loadCtorCtx(CodeBuilder code) {
        assert isConstructor;
        if (methodDesc instanceof JitCtorDesc ctorDesc && ctorDesc.hasCtorCtx()) {
            code.aload(code.parameterSlot(1));
        } else {
            loadCtx(code).invokevirtual(CD_Ctx, "ctorCtx", md(CD_CtorCtx));
        }
        return code;
    }

    /**
     * Build the code to load "this" instance on the Java stack.
     */
    public RegisterInfo loadThis(CodeBuilder code) {
        assert isConstructor || !isStatic;

        RegisterInfo reg = adjustRegister(code, getRegisterInfo(Op.A_THIS));
        return reg.load(code);
    }

    /**
     * Obtain the type of the specified argument.
     */
    public TypeConstant getArgumentType(int argId) {
        return getArgumentType(argId, false);
    }

    /**
     * Use the local's declared type for a reference unless the compiler explicitly inferred
     * a reference to the narrowed value (e.g. {@code val ref = &item}).
     */
    public TypeConstant getReferentType(int fromId, int toId) {
        TypeConstant type = getArgumentType(fromId);
        while (fromId >= 0 && type instanceof CastTypeConstant cast) {
            TypeConstant dest = typeMatrix.getType(toId, currOpAddr);
            if (dest != null && dest.isA(pool().typeRef()) &&
                    dest.getParamType(0).equals(cast.getUnderlyingType2())) {
                return dest.getParamType(0);
            }
            type = cast.getBaseType();
        }
        return type.removeAccess();
    }

    /**
     * Obtain the type of the specified return value.
     *
     * <p>Note: during the {@link Op#computeTypes} cycle, the ops most commonly use the {@link
     * TypeMatrix#assign} API to assign the type of the corresponding register, which stores
     * that type for that register at the **next** op address. For example, "MOVE src, dest"
     * computes the type of "dest" to be consumed by the ops that follow the "MOVE" op. Similarly,
     * "CALL_01 function, dest" op computes the type or "dest" to be consumed by the following ops.
     *
     * <p>Sometimes however, there are scenarios where that computed "destination" type needs to be
     * known during the {@link Op#build} cycle by **that same op** that has just computed it. A
     * common use case is represented by the {@link org.xvm.asm.OpInvocable}, which assigns the
     * type of the "retValue" at the end of {@link org.xvm.asm.OpInvocable#computeInvokeTypes}
     * method and needs to use it at the end of its {@code buildInvoke} method via the call to
     * {@link #assignReturns}.
     *
     * <p>To facilitate that, all we need is to look up the computed type at the very next op
     * address.
     */
    public TypeConstant getReturnType(int argId) {
        return getArgumentType(argId, true);
    }

    /**
     * Obtain the type of the specified argument or return value.
     *
     * @return the argument type, or {@code null} if {@code argId} identifies a register for which
     *         the type matrix has no entry at the current op, for example because the op is
     *         unreachable or the register has gone out of scope
     */
    private TypeConstant getArgumentType(int argId, boolean isReturn) {
        if (argId >= 0) {
            return isReturn ? typeMatrix.getType(argId, currOpAddr + 1)
                            : typeMatrix.getType(argId, currOpAddr);
        }

        ConstantPool pool = pool();
        if (argId <= Op.CONSTANT_OFFSET) {
            Constant     constant = getConstant(argId);
            TypeConstant type;
            if (constant instanceof ClassConstant ||
                    constant instanceof DecoratedClassConstant) {
                IdentityConstant constId = (IdentityConstant) constant;
                type = constId.getValueType(pool, null);
            } else if (constant instanceof PropertyConstant propId) {
                int addr = isReturn ? currOpAddr + 1 : currOpAddr;

                TypeConstant target = isStatic ? thisType : typeMatrix.getType(Op.A_THIS, 0);
                PropertyInfo prop   = propertyHosting == null ? null : propertyHosting.getField(propId);
                if (prop == null) {
                    prop = getTypeInfo(target).findProperty(propId);
                }
                if (prop == null) {
                    // the property may only be visible on a narrowed "this"
                    target = getArgumentType(Op.A_THIS);
                    prop   = propId.getPropertyInfo(target);
                }
                assert prop != null;

                type = prop.inferImmutable(target).resolveAutoNarrowing(pool, false, target, null);
                type = typeMatrix.augmentPropertyType(propId, type, addr);
            } else if (constant instanceof MethodConstant methodId && methodId.isLambda()) {
                MethodStructure lambda = (MethodStructure) methodId.getComponent();
                type = new MethodBody(lambda).asJitFunctionType(pool, typeSystem, thisType);
            } else {
                type = constant.getType();

                // if the type is an enum value, widen it to its parent Enumeration
                if (type.isEnumValue()) {
                    type = type.getSingleUnderlyingClass(false).getNamespace().getType();
                }
            }

            return type;
        }

        return switch (argId) {
            case Op.A_THIS,
                 Op.A_PROTECTED,
                 Op.A_PRIVATE,
                 Op.A_STRUCT -> typeMatrix.getType(Op.A_THIS, currOpAddr);
            case Op.A_SUPER  -> {
                TypeConstant typeSuper = callChain[callDepth + 1].getIdentity().getType();
                assert typeSuper.isMethod();
                yield pool.bindMethodTarget(typeSuper);
            }
            case Op.A_CLASS   -> typeInfo.getIdentity().getValueType(pool, null);
            case Op.A_SERVICE -> pool.typeService();
            default           -> throw new UnsupportedOperationException("id=" + argId);
        };
    }

    /**
     * Build the code to load an argument value on the Java stack. If the argument represents a
     * constant, the corresponding value gets loaded on the Java stack directly, without allocating
     * a Java slot, in which case the RegisterInfo.slot() returns the value of {@link Op#A_STACK}
     * (-1).
     */
    public RegisterInfo loadArgument(CodeBuilder code, int argId) {
        return argId >= 0
            ? ensureRegister(code, argId).load(code)
            : argId <= Op.CONSTANT_OFFSET
                ? loadConstant(code, argId)
                : loadPredefineArgument(code, argId);
    }

    /**
     * Adjust the register type based on the type matrix type. This applies to non-primitive or
     * boxed registers, as well as nullable primitives that the type matrix proves to be non-null.
     */
    protected RegisterInfo adjustRegister(CodeBuilder code, RegisterInfo reg) {
        if (reg.isJavaStack()) {
            return reg;
        }

        // obtain the semantic type for this register at the current op
        TypeConstant mtxType = typeMatrix.getType(reg.regId(), currOpAddr);

        // declareThis() deliberately preserves the formal type for type inference; keep the
        // original register unless its type has been narrowed
        if (mtxType == null ||
                reg.regId() == Op.A_THIS && mtxType.equals(typeMatrix.getType(Op.A_THIS, 0))) {
            return reg;
        }

        // refs always retain their nRef storage; adjust only the referent type view
        if (reg instanceof Ref ref) {
            if (mtxType.equals(ref.referentType())) {
                return ref;
            }

            return ref.narrow(mtxType, scope.depth);
        }

        // retain a matching view, including a native-class view installed during method entry
        if (mtxType.equals(reg.type())) {
            return reg;
        }

        // discard stale flow views until finding the matrix type or reaching the register's
        // canonical representation
        while (reg instanceof Narrowed narrowedReg) {
            reg = narrowedReg.origReg();
            if (mtxType.equals(reg.type())) {
                return reg;
            }
        }

        TypeConstant regType  = reg.type();
        TypeConstant baseType = regType.removeNullable();
        if (baseType.isJitPrimitive()) {
            // primitive narrowing may require a different physical representation
            if (mtxType.containsAutoNarrowing(true)) {
                mtxType = mtxType.resolveAutoNarrowing(pool(), false, baseType, null);
            }
            if (!mtxType.equals(regType) &&
                    (mtxType.isOnlyNullable() || mtxType.isEquivalent(baseType))) {
                return narrowRegister(code, reg, currOpAddr, mtxType);
            }
        } else {
            if (reg.cd().isPrimitive()) {
                assert reg.flavor() == NullablePrimitive &&
                    (mtxType.isJavaPrimitive() || mtxType.isTypeParameter());
                return reg;
            }

            // while it seems natural to assume the following invariant here:
            //      assert mtxType.isA(regType);
            // it may not work for pure consumer types; for example, after Key.is(Type<Orderable>),
            //      function Ordered(Object, Object)
            // becomes
            //      function Ordered(Orderable, Orderable)

            // keep the register's canonical representation; the narrowed view is only used by the
            // current op to select and invoke the appropriate boxed implementation
            ClassDesc narrowedCD = builder.getCCDesc(mtxType);
            JitFlavor flavor     = regType.getJitDesc(typeSystem).flavor;

            return new Narrowed(reg.regId(), reg.slots(), mtxType, flavor, narrowedCD,
                    reg.slotCds(), reg.name(), scope.depth, reg);
        }
        return reg;
    }

    /**
     * Check if the specified argument has been already assigned a Java slot. If the argument points
     * to a constant, create a temporary Java slot for it. Otherwise, the register must have already
     * been allocated a Java slot for.
     *
     * <p>In either case, the corresponding value is **not** loaded on the Java stack.
     */
    public RegisterInfo ensureRegister(CodeBuilder code, int argId) {
        if (argId >= 0) {
            RegisterInfo reg = registerInfos.get(argId);
            assert reg != null;
            return adjustRegister(code, reg);
        }

        if (argId == Op.A_THIS) {
            return adjustRegister(code, getRegisterInfo(Op.A_THIS));
        }

        RegisterInfo reg = argId <= Op.CONSTANT_OFFSET
                ? loadConstant(code, argId)
                : loadPredefineArgument(code, argId);

        return storeTempRegister(code, argId, reg);
    }

    /**
     * @return the {@link RegisterInfo} for the specified register id, or null if the register has
     *         not been introduced yet
     */
    public RegisterInfo getRegisterInfo(int regId) {
        return registerInfos.get(regId);
    }

    /**
     * Ensure an unnamed {@link RegisterInfo} for the specified register id and an optimized
     * ClassDesc for the specified type.
     */
    public RegisterInfo ensureRegister(CodeBuilder code, int regId, TypeConstant type) {
        return ensureRegister(code, regId, type, JitTypeDesc.getJitClass(typeSystem, type), "");
    }

    /**
     * Ensure a {@link RegisterInfo} for the specified register id, type, ClassDesc and name.
     */
    public RegisterInfo ensureRegister(CodeBuilder code, int regId, TypeConstant type,
                                       ClassDesc cd, String name) {
        return regId == Op.A_IGNORE
            ? new SingleSlot(regId, -2, Specific, type, cd, name)
            : registerInfos.computeIfAbsent(regId, ix -> {

                JitTypeDesc jitDesc = type.getJitDesc(typeSystem);
                Boolean     isVar   = refs.get(regId);
                if (isVar == null) {
                    JitFlavor flavor   = jitDesc.flavor;
                    ClassDesc cdActual = jitDesc.cd;
                    switch (flavor) {
                    case Specific, Widened, Primitive:
                        return new SingleSlot(regId, scope.allocateLocal(ix, cdActual), flavor,
                                type, cdActual, name);

                    case NullablePrimitive:
                        return new ExtendedSlot(regId,
                                scope.allocateLocal(regId, cdActual),
                                scope.allocateLocal(regId, TypeKind.BOOLEAN),
                                flavor, type, cdActual, name);

                    case XvmPrimitive, NullableXvmPrimitive:
                        ClassDesc[] cds   = JitTypeDesc.getXvmPrimitiveClasses(type);
                        int[]       slots = new int[cds.length];
                        for (int i = 0; i < slots.length; i++) {
                            slots[i] = scope.allocateLocal(regId, cds[i]);
                        }
                        int extSlot = flavor == NullableXvmPrimitive
                                ? scope.allocateLocal(regId, TypeKind.BOOLEAN)
                                : NO_EXT;
                        return new MultiSlot(regId, slots, extSlot,
                                flavor, type, cdActual, cds, name);

                    default:
                        throw new UnsupportedOperationException(
                                "Unsupported register flavor: " + flavor);
                    }
                } else {
                    int slot = scope.allocateLocal(regId, TypeKind.REFERENCE);
                    Ref ref  = new Ref(this, regId, slot, name, isVar, type, jitDesc.flavor);
                    ref.addStartLabel(code.newLabel());
                    return ref;
                }
            }
        );
    }

    /**
     * @return true iff this register has been assigned
     */
    public boolean isAssigned(RegisterInfo reg) {
        return !reg.original().isAssignmentPending();
    }

    /**
     * Ensure the scope for the Java slot associated with the specified register.
     *
     * @return true iff this is the first time the register is assigned
     */
    public boolean ensureRegisterScope(CodeBuilder code, RegisterInfo reg) {
        return reg.bindStartLabel(code);
    }

    /**
     * Build the code to load a value for a constant on the Java stack.
     *
     * <p>We **always** load a primitive value if possible.
     */
    public RegisterInfo loadConstant(CodeBuilder code, int argId) {
        Constant     constant = getConstant(argId);
        RegisterInfo reg      = loadConstant(code, constant);

        if (constant instanceof PropertyConstant) {
            TypeConstant type = getArgumentType(argId);
            if (!type.equals(reg.type())) {
                // a property type can be narrowed through one of its generic types; reference
                // narrowing only requires a cast while XVM primitives require a temp
                JitTypeDesc jtd = type.getJitDesc(typeSystem);
                if (reg.isSingle() && !reg.cd().isPrimitive() && !jtd.cd.isPrimitive()) {
                    if (!reg.cd().equals(jtd.cd)) {
                        generateCheckCast(code, type);
                    }
                    return new SingleSlot(type, jtd.flavor, jtd.cd, "");
                }

                RegisterInfo narrowedReg = createTempRegister(type);
                moveRegister(code, reg, narrowedReg);
                return narrowedReg.load(code);
            }
        }
        return reg;
    }

    /**
     * Build the code to load a value for a constant on the Java stack.
     *
     * <p>We **always** load a primitive value if possible.
     */
    public RegisterInfo loadConstant(CodeBuilder code, Constant constant) {
        if (propertyHosting != null && constant instanceof PropertyConstant id &&
                propertyHosting.getField(id) instanceof PropertyInfo field) {
            return propertyHosting.loadField(this, code, loadThis(code), field);
        }
        return builder.loadConstant(this, code, constant);
    }

    /**
     * Generate a load of the specified TypeConstant, resolving formal types against this build
     * context when possible.
     *
     * <p>For example, a method on {@code List<Int>} loading {@code Array<Element>} loads
     * {@code Array<Int>}.
     *
     * <p>Out: TypeConstant on Java stack
     */
    public void loadTypeConstant(CodeBuilder code, TypeConstant type) {
        builder.loadPoolConstant(code, type);

        if (type.containsFormalType(true)) {
            Set<TypeConstant> formals = new HashSet<>();
            type.collectFormalTypes(true, formals);

            // for (FormalConstat formal : formals) {
            //   if (canResolveFromMethodRegisters(formal))
            //      type = ctx.resolveType(type, formal, loadResolvedFormalType(formal).$dataType)
            // }
            for (TypeConstant formalType : formals) {
                FormalConstant formal = (FormalConstant) formalType.getDefiningConstant();
                FormalConstant parent = formal;
                while (parent instanceof FormalTypeChildConstant child) {
                    parent = child.getParentConstant();
                }

                // only read register indices owned by this method if:
                // - T in Array<T> comes from the type argument passed by the caller
                // - a dynamic formal comes from the register holding the value it describes
                if (methodStruct.indexOfTypeParameter(parent) >= 0 ||
                        parent instanceof DynamicFormalConstant dynamic &&
                            dynamic.getMethod().equals(methodStruct.getIdentityConstant())) {
                    loadCtx(code).swap();
                    builder.loadPoolConstant(code, formal);
                    loadResolvedFormalType(code, formal);
                    code.getfield(CD_nType, Builder.DataType, CD_TypeConstant)
                        .invokevirtual(CD_Ctx, "resolveType",
                                md(CD_TypeConstant, CD_TypeConstant, CD_FormalConstant, CD_TypeConstant));
                }
            }
        }

        if (!isStatic && type.containsFormalType(true)) {
            code.dup()
                .invokevirtual(CD_TypeConstant, "getConstantPool", md(CD_ConstantPool));

            RegisterInfo regThis = loadThis(code);
            if (regThis.type().isJitCCInterface(typeSystem)) {
                code.checkcast(CD_nObject);
            }
            loadCtx(code);
            code.invokevirtual(CD_nObject, "$xvmType", MD_xvmType)
                .invokevirtual(CD_TypeConstant, "resolveGenerics",
                        md(CD_TypeConstant, CD_ConstantPool, CD_GenericTypeResolver));
        }
    }

    /**
     * Load the {@code nType} for the specified represented type, resolving formal types against
     * this build context.
     */
    public CodeBuilder loadType(CodeBuilder code, TypeConstant type) {
        loadCtx(code);
        loadTypeConstant(code, type);
        return code.invokestatic(CD_nType, "$ensureType", MD_EnsureType);
    }

    /**
     * Generate a "load" for an nType object for the specified TypeConstant that must be a
     * {@link TypeConstant#isTypeOfType() type-of-type}.
     *
     * <p>Out: nType object instance
     */
    public RegisterInfo loadDataType(CodeBuilder code, TypeConstant type) {
        TypeConstant dataType;
        if (type.isFormalType()) {
            if (type.isGenericType()) {
                dataType = type.resolveConstraints();
                assert !dataType.isGenericType();
            } else {
                return loadResolvedFormalType(code, (FormalConstant) type.getDefiningConstant());
            }
        } else {
            assert type.isTypeOfType();
            dataType = type.getParamType(0);
        }

        if (dataType.isFormalType()) {
            if (dataType.isGenericType()) {
                String       name    = ((FormalConstant) dataType.getDefiningConstant()).getName();
                RegisterInfo regThis = loadThis(code);
                if (regThis.type().isJitCCInterface(typeSystem)) {
                    code.checkcast(CD_nObject);
                }
                Builder.loadTypeForName(code, name, ctxSlot(code));
                return new SingleSlot(type, Specific, CD_nType, "");
            }

            return loadResolvedFormalType(code, (FormalConstant) dataType.getDefiningConstant());
        }

        loadType(code, dataType);
        return new SingleSlot(type, Specific, CD_nType, "");
    }

    /**
     * Load the actual {@code nType} represented by the specified formal constant. Method type
     * parameters come from the caller's type arguments. Child and dynamic formals use a runtime
     * type resolution.
     *
     * @return the register information for the loaded {@code nType}
     */
    private RegisterInfo loadResolvedFormalType(CodeBuilder code, FormalConstant formalConst) {
        if (formalConst instanceof TypeParameterConstant typeParam) {
            return loadArgument(code, typeParam.getRegister());
        }

        if (formalConst instanceof FormalTypeChildConstant child) {
            RegisterInfo targetReg = loadResolvedFormalType(code, child.getParentConstant());
            return loadResolvedFormalType(code, targetReg, child);
        }

        if (formalConst instanceof DynamicFormalConstant dynamic) {
            RegisterInfo targetReg = loadArgument(code, dynamic.getRegisterIndex());
            return loadResolvedFormalType(code, targetReg, dynamic.getFormalConstant());
        }

        throw new UnsupportedOperationException("FormalConstant=" + formalConst);
    }

    /**
     * Resolve and load the actual {@code nType} for the target already on the Java stack. The
     * target is either the parent type of a child formal or an object with a formal type property.
     *
     * @return the register information for the loaded {@code nType}
     */
    public RegisterInfo loadResolvedFormalType(CodeBuilder code, RegisterInfo targetReg,
                                               FormalConstant formal) {
        if (formal instanceof FormalTypeChildConstant child) {
            assert targetReg.type().isTypeOfType();

            // consider a method with a formal type parameter:
            //    <T extends Iterable> Type elementType(T iter) = T.Element;
            // since T is supplied by the caller, we need to load T's runtime TypeConstant from the
            // incoming nType's $dataType, and then resolve Element on that type
            loadCtx(code);
            code.ldc(child.getName())
                .invokevirtual(CD_nType, "$dataTypeForName", mdx(CD_nType, CD_JavaString));
            return new SingleSlot(child.getFormalValueType(), Specific, CD_nType, "");
        }

        if (targetReg.type().isJitCCInterface(typeSystem)) {
            code.checkcast(CD_nObject);
        }
        Builder.loadTypeForName(code, formal.getName(), ctxSlot(code));

        return new SingleSlot(formal.getType(), Specific, CD_nType, "");
    }

    /**
     * Build the code to load a value for a predefine constant on the Java stack.
     */
    public RegisterInfo loadPredefineArgument(CodeBuilder code, int argId) {
        switch (argId) {
        case Op.A_STACK:
            // this refers to a synthetic RegInfo created by the pushTempRegister() method
            RegisterInfo reg = tempRegStack.pop();
            return reg.load(code);

        case Op.A_THIS:
        case Op.A_PROTECTED:
        case Op.A_PRIVATE:
            return loadThis(code);

        case Op.A_STRUCT: {
            if (isConstructor || methodStruct.isPropertyInitializer()) {
                return loadThis(code);
            }
            Builder.throwTypeMismatch(code, "\"this\" is not a structure", ctxSlot(code));
        }

        case Op.A_SUPER: {
            return loadSuper(code);
        }

        case Op.A_CLASS: {
            // TODO: this:class will NPE for now
            code.aconst_null();
            return new SingleSlot(typeInfo.getIdentity().getValueType(pool(), null), Specific, CD_Class, "");
        }

        case Op.A_SERVICE: {
            // TODO: track the current service in Ctx; this:service will NPE for now
            TypeConstant type = pool().typeService();
            code.aconst_null();
            return new SingleSlot(type, Specific, builder.getCCDesc(type), "");
        }

        default:
            throw new UnsupportedOperationException("id=" + argId);
        }
    }

    /**
     * Build the code to load "super()" function instance on the Java stack.
     */
    private SingleSlot loadSuper(CodeBuilder code) {
        // instantiate a function object (see Builder.loadConstant for MethodConstant)

        int         nDepth   = callDepth + 1;
        MethodBody  body     = callChain[nDepth];
        JitCallDesc callDesc = resolveSuperCall();

        DirectMethodHandleDesc stdMD = callDesc.toMethodHandle(false);
        DirectMethodHandleDesc optMD = isOptimized && callDesc.jmd().isOptimized
                ? callDesc.toMethodHandle(true) : null;

        TypeConstant fnType = body.getIdentity().getType();
        assert fnType.isMethod();

        fnType = pool().bindMethodTarget(fnType);

        MethodTypeDesc bindDesc = md(CD_MethodHandle, CD_JavaObject);
        ClassDesc      cd       = CD_nFunction;
        code.new_(cd)
            .dup();
        loadCtx(code);
        loadTypeConstant(code, fnType);
        builder.loadMethodIdentity(code, body);
        code.ldc(stdMD)
            .aload(0)
            .invokevirtual(CD_MethodHandle, "bindTo", bindDesc);

        boolean hasReceiver = callDesc.receiverCD() != null && callDesc.isVirtual();
        if (hasReceiver) {
            // bind both the super-router method's Java receiver and its explicit body receiver
            code.aload(0).invokevirtual(CD_MethodHandle, "bindTo", bindDesc);
        }
        if (optMD == null) {
            code.aconst_null();
        } else {
            code.ldc(optMD)
                .aload(0)
                .invokevirtual(CD_MethodHandle, "bindTo", bindDesc);
            if (hasReceiver) {
                code.aload(0).invokevirtual(CD_MethodHandle, "bindTo", bindDesc);
            }
        }
        code.iconst_1() // immutable = true
            .invokespecial(cd, INIT_NAME, mdx(CD_void, CD_TypeConstant, CD_MethodConstant,
                CD_MethodHandle, CD_MethodHandle, CD_boolean));
        return new SingleSlot(fnType, Specific, cd, "");
    }

    /**
     * Obtain the call descriptor to be used by super calls for this method.
     */
    public JitCallDesc resolveSuperCall() {
        return builder.resolveSuperCall(this);
    }

    /**
     * Store one or two values at the Java stack into the Java slot for the specified register.
     */
    public void storeValue(CodeBuilder code, RegisterInfo reg) {
        storeValue(code, reg, null);
    }

    /**
     * Store the values on the Java stack.
     *
     * <p>If the register represents a property, the property value will be updated with the values
     * on the stack, otherwise the values on the stack will be stored into the register's slots.
     *
     * @param code  the {@link CodeBuilder} to use to generate byte codes
     * @param reg   the register to store the values from the stack into
     * @param type  (optional) the known destination type
     */
    public void storeValue(CodeBuilder code, RegisterInfo reg, TypeConstant type) {
        if (reg.isProperty()) {
            // the register represents a property that the value(s) on the stack must be stored into
            buildSetPropertyFromStack(code, reg.regId(), reg.type(), reg.flavor());
        } else {
            reg.store(this, code, type);
            ensureRegisterScope(code, reg);
        }
    }

    /**
     * Store the values on the Java stack.
     *
     * <p>If the register represents a property, the property value will be updated with the values
     * on the stack, otherwise the values on the stack will be stored into the register's slots.
     *
     * @param code   the {@link CodeBuilder} to use to generate byte codes
     * @param regId  the register to store the values from the stack into
     * @param type   (optional) the known destination type
     */
    public void storeValue(CodeBuilder code, int regId, TypeConstant type) {
        if (isProperty(regId)) {
            JitTypeDesc jitDesc = type.getJitDesc(typeSystem);

            // the register represents a property that the value(s) on the stack must be stored into
            buildSetPropertyFromStack(code, regId, type, jitDesc.flavor);
        } else {
            RegisterInfo reg = adjustRegister(code, ensureRegister(code, regId, type));
            reg.store(this, code, type);
            ensureRegisterScope(code, reg);
        }
    }

    /**
     * Introduce a new register for the specified type id, name id style and an optional value.
     *
     * @param regId   the XVM register id
     * @param typeId  a "relative" (negative) number representing the TypeConstant representing
     *                the type
     * @param nameId  a "relative" (negative) number representing the StringConstant for the name
     *                or zero for unnamed vars
     */
    public RegisterInfo introduceRegister(CodeBuilder code, int regId, int typeId, int nameId) {
        TypeConstant type = (TypeConstant) getConstant(typeId);
        String       name = nameId == 0 ? "" : ((StringConstant) getConstant(nameId)).getValue();

        return introduceRegister(code, regId, type, name);
    }

    /**
     * Introduce a new register for the specified type and name.
     *
     * @param regId  the XVM register id
     * @param type   the variable type
     * @param name   the variable name
     */
    public RegisterInfo introduceRegister(CodeBuilder code, int regId, TypeConstant type, String name) {
        if (regId < 0) {
            throw new IllegalArgumentException("Invalid var index: " + regId);
        }

        if (name.isEmpty()) {
            name = "v$" + regId;
        } else {
            name = name.replace('#', '$').replace('.', '$');
        }

        type = resolveSpecialized(type);

        boolean      debugInfo = builder.isDebugInfo();
        Label        varStart  = code.newLabel();
        JitTypeDesc  jtd       = type.getJitDesc(typeSystem);
        RegisterInfo reg;

        if (isRef(regId)) {
            int slot = scope.allocateLocal(regId, TypeKind.REFERENCE);
            reg = new Ref(this, regId, slot, name, refs.get(regId), type, jtd.flavor);
        } else {
            reg = switch (jtd.flavor) {
                case Specific, Widened, Primitive -> {
                    int slotPrime = scope.allocateLocal(regId, jtd.cd);
                    if (debugInfo) {
                        code.localVariable(slotPrime, name, jtd.cd, varStart, scope.endLabel);
                    }

                    yield new SingleSlot(regId, slotPrime, jtd.flavor, type, jtd.cd, name);
                }
                case NullablePrimitive -> {
                    int slotPrime = scope.allocateLocal(regId, jtd.cd);
                    int slotExt   = scope.allocateLocal(regId, TypeKind.BOOLEAN);

                    if (debugInfo) {
                        code.localVariable(slotPrime, name, jtd.cd, varStart, scope.endLabel);
                        code.localVariable(slotExt,   name + EXT, CD_boolean, varStart, scope.endLabel);
                    }

                    yield new ExtendedSlot(regId, slotPrime, slotExt, NullablePrimitive, type, jtd.cd, name);
                }
                case XvmPrimitive -> {
                    ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(type);
                    assert cds != null && cds.length > 0;

                    int[] slots = new int[cds.length];
                    for (int i = 0; i < cds.length; i++) {
                        slots[i] = scope.allocateLocal(regId, cds[i]);
                        if (debugInfo) {
                            code.localVariable(slots[i], name + "$" + i, cds[i], varStart, scope.endLabel);
                        }
                    }
                    yield new MultiSlot(regId, slots, NO_EXT, XvmPrimitive, jtd.type, jtd.cd, cds, name);

                }
                case NullableXvmPrimitive -> {
                    ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(type);
                    assert cds != null && cds.length > 0;

                    int[] slots = new int[cds.length];
                    for (int i = 0; i < cds.length; i++) {
                        slots[i] = scope.allocateLocal(regId, cds[i]);
                        if (debugInfo) {
                            code.localVariable(slots[i], name + "$" + i, cds[i], varStart, scope.endLabel);
                        }
                    }
                    int slotExt = scope.allocateLocal(regId, TypeKind.BOOLEAN);
                    if (debugInfo) {
                        code.localVariable(slotExt, name + EXT, CD_boolean, varStart, scope.endLabel);
                    }
                    yield new MultiSlot(regId, slots, slotExt, NullableXvmPrimitive, type, jtd.cd, cds, name);
                }

                default -> throw new UnsupportedOperationException("Not implemented: " + jtd.flavor);
            };
        }

        registerInfos.put(regId, reg);
        reg.addStartLabel(varStart);
        if (conditionalRegisters.contains(regId)) {
            // ensure a verifier-visible value
            Builder.defaultStore(code, reg);
        }
        return reg;
    }

    /**
     * Register the arguments of a conditional return.
     */
    public void registerConditionalReturn(int[] retArgs) {
        assert methodStruct.isConditionalReturn() && retArgs.length > 1;

        for (int i = 1; i < retArgs.length; i++) {
            int regId = retArgs[i];
            if (regId >= 0) {
                conditionalRegisters.add(regId);
            }
        }
    }

    /**
     * Register a local whose assignment is conditional on the control-flow path.
     */
    public void registerConditionalAssignment(int regId) {
        if (regId >= 0) {
            conditionalRegisters.add(regId);
        }
    }

    /**
     * Build the code that moves the value between the vars.
     */
    public void moveRegister(CodeBuilder code, int fromVarId, int toVarId) {
        RegisterInfo regFrom = loadArgument(code, fromVarId);
        RegisterInfo regTo   = ensureRegister(code, toVarId, regFrom.type());

        moveRegister(code, regFrom, regTo);
    }

    /**
     * Build the code that moves the value between the vars represented by the corresponding
     * registers.
     *
     * <p>Note: the value of the "regFrom" has already been loaded on Java stack.
     */
    public void moveRegister(CodeBuilder code, RegisterInfo regFrom, RegisterInfo regTo) {
        TypeConstant typeFrom  = regFrom.type();
        TypeConstant typeTo    = regTo.type();
        ClassDesc    cdFrom    = regFrom.cd();
        JitFlavor    srcFlavor = regFrom.flavor();

        if (regTo instanceof Narrowed narrowedReg) {
            regTo  = resetRegister(narrowedReg);
            typeTo = regTo.type();
        }

        // an AlwaysNull register loads the Null singleton directly, regardless of its cd
        if (srcFlavor != AlwaysNull && srcFlavor != NullablePrimitive &&
                !typeFrom.isJitAssignableTo(typeSystem, typeTo)) {
            if (cdFrom.isPrimitive()) {
                // this can only be caused by a dead/unreachable code
                ensureRegisterScope(code, regTo);
                Builder.throwTypeMismatch(code, "Unreconcilable types " +
                        typeFrom.getValueString() + " -> " + typeTo.getValueString(), ctxSlot(code));
                // unfortunately, if generated for any reachable code, this will throw
                // during the verification phase without any useful information to debug
                System.err.println("*** Unreconcilable types " +
                        typeFrom.getValueString() + " -> " + typeTo.getValueString());
                return;
            }

            // TODO: re-run the checkcast audit after long-arm specialization is implemented
            if (!srcFlavor.isOptimized && !cdFrom.equals(regTo.cd())) {
                // trust the compiler; Ecstasy assignability alone is not sufficient when the Java
                // descriptors differ (e.g. D_iC1 needs a cast to its hard-left class B_C1)
                generateCheckCast(code, typeTo);
            }
        }

        // a captured local stores a referent value; Ref.store() handles the backing nRef
        JitFlavor dstFlavor = regTo instanceof Ref ref ? ref.referentFlavor() : regTo.flavor();

        if (srcFlavor == AlwaysNull) {
            // a narrowed Null is loaded as the boxed singleton, just like a Null constant
            srcFlavor = Specific;
        }
        if (srcFlavor != dstFlavor) {
            // additional transformations are required for these scenarios:
            //  - Specific  -> Primitive          (Int n := o.is(Int);)
            //  - Specific  -> NullablePrimitive  (Int? n = 5; or Int? n = Null;)
            //  - Widened   -> NullablePrimitive  (Int?|String v narrowed to Int?; Int? n = v;)
            //  - Primitive -> Widened            (n = 5; where Int|String n;)
            //  - Primitive -> NullablePrimitive  (n = 5; where Int? n;)
            //  - NullablePrimitive -> Primitive  (Int? n = 5; assert call(n);)
            //  - NullablePrimitive -> Specific   (Int? n = Null; assert call(n);)

            switch (srcFlavor.name() + "->" + dstFlavor.name()) {
            case "Specific->Primitive",
                 "Specific->XvmPrimitive",
                 "Widened->Primitive",
                 "Widened->XvmPrimitive":
                Builder.unbox(code, typeTo);
                break;

            case "Specific->Widened":
                // no additional transformations
                break;

            case "Specific->NullablePrimitive":
                assert typeFrom.isOnlyNullable();
                code.pop(); // throw away Null; load the default value and "true"
                Builder.defaultLoad(code, regTo.cd());
                code.iconst_1();
                break;

            case "Specific->NullableXvmPrimitive":
                assert typeFrom.isOnlyNullable();
                code.pop(); // throw away Null; load the default values and "true"
                for (ClassDesc cd : JitTypeDesc.getXvmPrimitiveClasses(typeTo)) {
                    Builder.defaultLoad(code, cd);
                }
                code.iconst_1();
                break;

            case "Primitive->Specific",
                 "Primitive->Widened",
                 "XvmPrimitive->Specific",
                 "XvmPrimitive->Widened":
                Builder.box(code, typeFrom);
                break;

            case "Primitive->NullablePrimitive",
                 "XvmPrimitive->NullableXvmPrimitive":
                // the value is already on Java stack; just load "false"
                code.iconst_0();
                break;

            case "Widened->Specific":
                // we must have added "checkcast" above already
                break;

            case "Widened->NullablePrimitive",
                 "Widened->NullableXvmPrimitive":
                Builder.unboxNullable(code, typeTo, builder.getCCDesc(typeTo.removeNullable()));
                break;

            case "NullablePrimitive->Specific",
                 "NullableXvmPrimitive->Specific":
                // the value and its "is_Null" flag are on the stack; the flag decides between
                // boxing the value and storing Null
                Builder.boxNullable(code, typeFrom);
                break;

            case "NullablePrimitive->Primitive",
                 "NullableXvmPrimitive->XvmPrimitive":
                // the boolean and the value(s) are on the Java stack; just pop the boolean
                code.pop();
                break;

            default:
                throw new UnsupportedOperationException("Not implemented: src=" + srcFlavor +
                                                        "; dst=" + dstFlavor);
            }
        }
        storeValue(code, regTo, typeTo);
    }

    /**
     * Build the code that allocates a Java slot for a `Ref` object of the specified type and name.
     *
     * <p>The "Ref" object has dual properties; it holds (boxes) the underlying referent value,
     * while allowing the standard ops that operate on this register id use the underlying value,
     * rather than the Ref itself. The only ops that are allowed to "see" the Ref object itself are
     * MOV_REF and MOV_VAR.
     *
     * <p>There is one notable exception: if the reference type is annotated by "Inject", this method
     * creates a regular register and loads the corresponding injection value.
     *
     * <p>The Ref/Var type uses a {@link NativeRebaseConstant}, retaining its parameters and runtime
     * annotations. This runtime-only type is used as a JIC. VAR_C/VAR_CN callers remove annotations
     * before calling this method because they bind existing references.
     *
     * @param type  the Ref/Var type, including any runtime annotations
     */
    public RegisterInfo introduceRef(CodeBuilder code, int regId, TypeConstant type, String name,
                                     boolean isVar) {
        type = AnnotationHelper.filterAnnotations(type);

        if (type instanceof AnnotatedTypeConstant annoType) {
            Annotation anno = annoType.getAnnotation();
            if (anno.getAnnotationClass().equals(pool().clzInject())) {
                TypeConstant resourceType = type.getUnderlyingType().getParamType(0);
                Constant[]   params       = anno.getParams();
                int          paramCount   = params.length;

                Constant nameConst    = paramCount > 0 ? params[0] : null;
                Constant optsConst    = paramCount > 1 ? params[1] : null;
                String   resourceName = nameConst instanceof StringConstant stringConst
                                ? stringConst.getValue()
                                : name;

                Runnable optsLoader;
                if (optsConst == null || optsConst instanceof RegisterConstant constReg &&
                        constReg.getRegisterIndex() == Op.A_DEFAULT) {
                    optsLoader = code::aconst_null;
                } else {
                    optsLoader = () -> {
                        RegisterInfo reg = optsConst instanceof RegisterConstant constReg
                                ? loadArgument(code, constReg.getRegisterIndex())
                                : loadConstant(code, optsConst);
                        if (reg.flavor().isOptimized) {
                            Builder.box(code, reg);
                        }
                    };
                }

                Label        varStart   = code.newLabel();
                ClassDesc    resourceCD = builder.getCCDesc(resourceType);
                int          slot       = scope.allocateLocal(regId, TypeKind.REFERENCE);
                RegisterInfo reg        = new SingleSlot(regId, slot, Specific, resourceType,
                                            resourceCD, name);
                if (builder.isDebugInfo()) {
                    code.localVariable(slot, name, resourceCD, varStart, scope.endLabel);
                }

                registerInfos.put(regId, reg);

                loadCtx(code);
                loadTypeConstant(code, resourceType);
                code.ldc(resourceName);
                optsLoader.run();
                code.invokevirtual(CD_Ctx, "inject", Ctx.MD_inject)
                    .checkcast(reg.cd());
                storeValue(code, reg);
                code.labelBinding(varStart);
                return reg;
            }
        }

        ConstantPool     pool = pool();
        IdentityConstant id   = type.getSingleUnderlyingClass(true);
        assert id.equals(pool.clzRef()) || id.equals(pool.clzVar());

        TypeConstant referentType = type.getParamType(0);
        TypeConstant nativeType   = referentType.asNativeRef(pool, isVar);
        if (type.isAnnotated()) {
            nativeType = nativeType.adoptAnnotations(pool, type);
        }

        int          slot = scope.allocateLocal(regId, TypeKind.REFERENCE);
        JitTypeDesc  jtd  = referentType.getJitDesc(typeSystem);
        RegisterInfo ref  = new Ref(this, regId, slot, name, isVar, referentType, jtd.flavor);

        registerInfos.put(regId, ref);
        ref.addStartLabel(code.newLabel());

        if (nativeType.isAnnotated()) {
            // annotation constructors need to run at declaration
            RefBuilder.createRef(this, code, nativeType);
            code.astore(slot);
            ensureRegisterScope(code, ref);
        }
        return ref;
    }

    /**
     * Load arguments for a method invocation.
     */
    public void loadCallArguments(CodeBuilder code, JitMethodDesc jmd, int[] anArgValue) {
        loadCallArguments(code, jmd, anArgValue, null);
    }

    /**
     * Load arguments (not including `this` or `thi$` or any implicit parameters such as Ctx) for a
     * method invocation.
     *
     * @param typeTarget if not null, the call represents a "new" call for the specified target
     */
    public void loadCallArguments(CodeBuilder code, JitMethodDesc jmd, int[] anArgValue,
                                 TypeConstant typeTarget) {
        loadCallArguments(code, jmd,
                i -> i < anArgValue.length && anArgValue[i] != Op.A_DEFAULT
                        ? loadArgument(code, anArgValue[i])
                        : null,
                typeTarget);
    }

    /**
     * Load call arguments using the supplied value loader.
     *
     * @param argLoader  for a zero-based explicit argument index, if an argument value is supplied,
     *                   push that value onto the Java stack and return {@link RegisterInfo};
     *                   if the argument is omitted or represented by an explicit default marker,
     *                   return {@code null} and leave the stack unchanged
     */
    public void loadCallArguments(CodeBuilder code, JitMethodDesc jmd,
                                  ArgLoader argLoader, TypeConstant typeTarget) {
        for (int i = 0, c = jmd.standardParams.length; i < c; i++ ) {
            JitParamDesc pd        = jmd.getParam(i);
            RegisterInfo srcReg    = argLoader.load(i);
            JitFlavor    dstFlavor = pd.flavor;

            if (srcReg == null) {
                switch (dstFlavor) {
                case SpecificWithDefault, WidenedWithDefault:
                    code.aconst_null();
                    break;

                case PrimitiveWithDefault:
                    assert jmd.isOptimized;
                    // default primitive with an additional `true`
                    Builder.defaultLoad(code, pd.cd);
                    code.iconst_1();
                    break;

                case NullablePrimitiveWithDefault:
                    assert jmd.isOptimized;
                    // default primitive with an additional `-1`
                    Builder.defaultLoad(code, pd.cd);
                    code.iconst_m1();
                    break;

                case XvmPrimitiveWithDefault: {
                    assert jmd.isOptimized;
                    // default primitives with an additional `true`
                    ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(pd.type);
                    for (ClassDesc cd : cds) {
                        Builder.defaultLoad(code, cd);
                    }
                    code.iconst_1();
                    break;
                }

                case NullableXvmPrimitiveWithDefault: {
                    assert jmd.isOptimized;
                    // default primitives with an additional `-1`
                    ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(pd.type);
                    for (ClassDesc cd : cds) {
                        Builder.defaultLoad(code, cd);
                    }
                    code.iconst_m1();
                    break;
                }

                case Specific, Widened: {
                    // in general, this should not happen, but there is one place where the
                    // Ecstasy compiler generates a default argument for a non-default signature -
                    // for fix size Array constructor (see  NewExpression.java):
                    //      construct(Int size, Element | function Element (Int) supply)
                    // we need to replace it with the default value for the Element type;
                    // when Element resolves to Object, the union collapses to a Specific parameter
                    if (typeTarget != null && typeTarget.isArray() &&
                            typeTarget.getParamType(0).getDefaultValue() instanceof Constant dfltValue) {
                        RegisterInfo regValue = loadConstant(code, dfltValue);
                        if (regValue.flavor().isOptimized) {
                            // the corresponding array constructor always takes an "Object"
                            Builder.box(code, regValue);
                        }
                        break;
                    }
                    // fall through
                }

                default:
                    throw new UnsupportedOperationException(
                        "Unsupported default argument for: " + dstFlavor);
                }
                continue;
            }

            builder.convertCallArgument(code, jmd, i, srcReg, ctxSlot(code));
        }
    }

    /**
     * Create a register info for the specified register id and the specified referent type.
     *
     * <p>Similarly to {@link #introduceRef}, a newly introduced reference uses a
     * {@link NativeRebaseConstant} for Ref/Var.
     */
    public RegisterInfo realizeRef(CodeBuilder code, int regId, TypeConstant referentType, boolean isVar) {
        RegisterInfo reg = registerInfos.get(regId);
        if (reg == null) {
            return introduceRegister(code, regId, referentType.asNativeRef(pool(), isVar), "");
        } else {
            assert reg.flavor() != JitFlavor.Ref;
            assert reg.type().isA(pool().typeRef()) && reg.type().getParamType(0).equals(referentType);
            return reg;
        }
    }

    /**
     * Narrow the type of the specified register for the duration of the current op. This may
     * cause moving data between Java slots.
     *
     * @param code          the code builder
     * @param origReg       the register to narrow
     * @param narrowedType  the narrowed type
     *
     * @return the narrowed register (if applied)
     */
    public RegisterInfo narrowRegister(CodeBuilder code, RegisterInfo origReg,
                                       TypeConstant narrowedType) {
        return narrowRegister(code, origReg, currOpAddr + 1, narrowedType);
    }

    /**
     * Narrow the type of the specified register in the code starting at the "from" op address.
     * Note, that passing the current address **does not** put the narrowed register into the
     * registry.
     *
     * <p>Note, that unlike the dead code elimination below, the narrowing could "stop" at any point an
     * assignment is made to the register.
     *
     * @param origReg        the register to narrow
     * @param fromAddr       the beginning address at which the narrowing should apply
     * @param narrowingType  the type to narrow to
     *
     * @return the narrowed register (if applied)
     */
    public RegisterInfo narrowRegister(CodeBuilder code, RegisterInfo origReg,
                                       int fromAddr, TypeConstant narrowingType) {
        TypeConstant origType = origReg.type();

        if (origReg.isJavaStack() || origReg.isProperty() ||
                narrowingType.removeImmutable().equals(origType)) {
            return origReg;
        }

        // we can apply the narrowing type in two scenarios:
        //  - the specified address is the next op
        //  - the specified address points to a start of a new scope
        boolean isNewScope = isScopeEnter(fromAddr);
        if (fromAddr > currOpAddr + 1 && !isNewScope) {
            // there is nothing to apply the narrowing to
            return origReg;
        }

        ClassDesc    narrowedCD;
        ClassDesc[]  narrowedSlotCds;
        int[]        narrowedSlots;
        int          scopeDepth = isNewScope ? scope.depth + 1 : scope.depth;
        RegisterInfo narrowedReg;
        if (origReg instanceof Ref ref) {
            narrowedCD      = origReg.cd();
            narrowedSlots   = origReg.slots();
            narrowedSlotCds = origReg.slotCds();
            narrowedReg     = ref.narrow(narrowingType, scopeDepth);
        } else {
            JitTypeDesc narrowedDesc   = narrowingType.getJitDesc(typeSystem);
            JitFlavor   narrowedFlavor = narrowedDesc.flavor;
                        narrowedCD     = narrowedDesc.cd;
            if (narrowingType.isJavaPrimitive()) {
                if (origReg.cd().equals(narrowedCD) || origReg.flavor() == NullablePrimitive) {
                    narrowedSlots   = origReg.slots();
                    narrowedSlotCds = origReg.slotCds();
                } else {
                    narrowedSlots   = new int[] {scope.allocateJavaSlot(narrowedCD)};
                    narrowedSlotCds = new ClassDesc[] {narrowedCD};
                }
            } else if (narrowingType.isXvmPrimitive()) {
                ClassDesc[] xvmCds = JitTypeDesc.getXvmPrimitiveClasses(narrowingType);
                if (Arrays.equals(origReg.slotCds(), xvmCds) || origReg.flavor() == NullableXvmPrimitive) {
                    narrowedSlots   = origReg.slots();
                    narrowedSlotCds = origReg.slotCds();
                } else {
                    narrowedSlotCds = xvmCds;
                    narrowedSlots   = new int[narrowedSlotCds.length];
                    for (int i = 0; i < narrowedSlotCds.length; i++) {
                        narrowedSlots[i] = scope.allocateJavaSlot(narrowedSlotCds[i]);
                    }
                }
            } else {
                if (narrowingType.isOnlyNullable()) {
                    narrowedFlavor = AlwaysNull;
                }
                narrowedSlots   = origReg.slots();
                narrowedSlotCds = new ClassDesc[] {narrowedCD};
            }

            narrowedReg = new Narrowed(origReg.regId(), narrowedSlots, narrowingType,
                narrowedFlavor, narrowedCD, narrowedSlotCds, origReg.name(), scopeDepth, origReg);
        }

        boolean applyInfo = fromAddr > currOpAddr;
        OpAction action = () -> {
            if (applyInfo) {
                registerInfos.put(narrowedReg.regId(), narrowedReg);
            }

            if (origReg.slot() != narrowedSlots[0] || !narrowedCD.equals(origReg.cd())) {
                // even if the narrowed register uses the same slot, we need to let the Java verifier
                // know that
                if (narrowedCD.isPrimitive()) {
                    if (origReg.cd().isPrimitive()) {
                        // this can only mean that the original was a NullablePrimitive
                        assert origReg instanceof ExtendedSlot extSlot &&
                                extSlot.flavor() == NullablePrimitive &&
                                !narrowingType.isNullable();
                        Builder.load(code, origReg.cd(), origReg.slot());
                    } else {
                        origReg.load(code);
                        code.checkcast(builder.getCCDesc(narrowingType)); // boxed
                        Builder.unbox(code, narrowedReg);
                    }
                } else if (narrowingType.isXvmPrimitive()) {
                    // this can only mean that the original was a NullableXvmPrimitive
                    if (origType.removeNullable().isXvmPrimitive()) {
                        if (!(origReg instanceof MultiSlot multiSlot)) {
                            throw new IllegalStateException(
                                    "Expected a multi-slot register, not " + origReg);
                        }
                        assert multiSlot.flavor() == NullableXvmPrimitive &&
                                !narrowingType.isNullable();

                        int slotCount = multiSlot.slotCount();
                        for (int i = 0; i < slotCount; i++) {
                            Builder.load(code, multiSlot.slotCds()[i], multiSlot.slots()[i]);
                        }
                    } else {
                        origReg.load(code);
                        code.checkcast(builder.getCCDesc(narrowingType)); // boxed
                        Builder.unbox(code, narrowedReg);
                    }
                } else if (narrowingType.isOnlyNullable()) {
                    switch (origReg.flavor()) {
                        case NullablePrimitive, NullableXvmPrimitive -> {
                            // reuse the ExtendedSlot
                            return -1;
                        }
                        case Specific, Widened ->
                            Builder.loadNull(code);
                        default ->
                            throw new IllegalStateException();
                    }
                } else {
                    if (origType.removeNullable().isJavaPrimitive()) {
                        // this can only mean that the original was a NullablePrimitive
                        if (!(origReg instanceof ExtendedSlot extSlot)) {
                            throw new IllegalStateException(
                                    "Expected an extended-slot register, not " + origReg);
                        }
                        assert extSlot.flavor() == NullablePrimitive &&
                                narrowingType.isOnlyNullable();

                        code.iconst_1()
                            .istore(extSlot.extSlot()); // `true`
                        Builder.defaultLoad(code, extSlot.cd());
                        return -1;
                    } else if (origType.removeNullable().isXvmPrimitive()) {
                        // this can only mean that the original was a NullableXvmPrimitive
                        if (!(origReg instanceof MultiSlot multiSlot)) {
                            throw new IllegalStateException(
                                    "Expected a multi-slot register, not " + origReg);
                        }
                        assert multiSlot.flavor() == NullableXvmPrimitive &&
                                narrowingType.isOnlyNullable();

                        code.iconst_1()
                            .istore(multiSlot.extSlot()); // `true`
                        for (ClassDesc cd : multiSlot.slotCds()) {
                            Builder.defaultLoad(code, cd);
                        }
                        return -1;
                    } else {
                        origReg.load(code);
                        code.checkcast(narrowedCD);
                    }
                }
                // store into the narrowed slots in reverse order
                for (int i = narrowedSlots.length - 1; i >= 0; i--) {
                    Builder.store(code, narrowedSlotCds[i], narrowedSlots[i]);
                }
            }
            return -1;
        };

        if (fromAddr <= currOpAddr + 1) {
            action.prepare();
        } else {
            addAction(fromAddr, action);
        }
        return narrowedReg;
    }

    /**
     * @return the type info for the specified type while adjusting access for types that are
     *         "nest mates" to this context's type
     */
    public TypeInfo getTypeInfo(TypeConstant type) {
        if (type.isFormalType()) {
            return type.ensureTypeInfo();
        }

        TypeConstant publicType = thisType.removeAccess();
        if (type.removeAccess().equals(publicType) || type instanceof CastTypeConstant castType &&
                castType.getUnderlyingType2().removeAccess().isEquivalent(publicType)) {
            return typeInfo;
        }

        if (publicType.isSingleUnderlyingClass(true) && type.isSingleUnderlyingClass(true)) {
            IdentityConstant thisId = publicType.getSingleUnderlyingClass(true);
            IdentityConstant thatId = type.getSingleUnderlyingClass(true);

            if (thatId.isNestMateOf(thisId)) {
                return type.adjustAccess(thisId).ensureTypeInfo();
            }
        }

        return type.isEquivalent(publicType)
                ? type.ensureAccess(Access.PROTECTED).ensureTypeInfo()
                : type.ensureTypeInfo();
    }

    /**
     * Reset the narrowed register info.
     */
    public RegisterInfo resetRegister(RegisterInfo reg) {
        RegisterInfo origReg =
            reg instanceof Narrowed narrowed ? narrowed.origReg() :
            reg instanceof Ref      ref      ? ref.origRef() :
                                               null;
        if (origReg == null) {
            throw new IllegalStateException();
        }
        registerInfos.put(reg.regId(), origReg);
        return origReg;
    }

    /**
     * Mark the ops in the specified range as "unreachable". If "addrTo" is -1, compute the
     * "addrTo" address based on the corresponding scope exit.
     *
     * @param fromAddr  the beginning address of the dead code (inclusive)
     * @param toAddr    the ending address of the dead code (exclusive; could be -1)
     *
     * @return true iff the end of scope was computed and the "skip" action was generated
     */
    public boolean markDeadCode(int fromAddr, int toAddr) {
        int endAdr = toAddr == -1
            ? computeEndScopeAddr(fromAddr)
            : toAddr;

        if (endAdr > fromAddr) {
            addAction(fromAddr, () -> endAdr);
            return true;
        }
        return false;
    }

    /**
     * @return the hosting information for the specified receiver type
     */
    public PropertyHosting getPropertyHosting(TypeConstant receiverType) {
        return receiverType.removeAccess().equals(thisType.removeAccess())
                ? propertyHosting
                : null;
    }

    /**
     * Get the property value. The target register value is already on Java stack.
     */
    public void buildGetProperty(CodeBuilder code, RegisterInfo targetReg, int propIdIndex, int retId) {
        PropertyConstant propId  = getConstant(propIdIndex, PropertyConstant.class);
        PropertyHosting  hosting = getPropertyHosting(targetReg.type());

        if (hosting != null && hosting.getField(propId) instanceof PropertyInfo field) {
            RegisterInfo value = hosting.loadField(this, code, targetReg, field);
            storeValue(code, retId, value.type());
            return;
        }

        if (propId.isFormalType()) {
            loadResolvedFormalType(code, targetReg, propId);

            storeValue(code, retId, propId.getFormalValueType());
            return;
        }

        TypeConstant  targetType = targetReg.type();
        PropertyInfo  propInfo   = propId.getPropertyInfo(targetType);
        JitMethodDesc jmdGet     = loadProperty(code, targetReg, propId, propInfo);
        assignReturns(code, jmdGet, 1, new int[] {retId});
    }

    /**
     * Get the property value and store it in a temporary register.
     *
     * @return the temporary register containing the property value
     */
    public RegisterInfo buildGetProperty(CodeBuilder code, RegisterInfo targetReg, int propIdIndex) {
        PropertyConstant propId = getConstant(propIdIndex, PropertyConstant.class);
        assert !propId.isFormalType();

        PropertyHosting hosting = getPropertyHosting(targetReg.type());
        if (hosting != null && hosting.getField(propId) instanceof PropertyInfo field) {
            return hosting.loadField(this, code, targetReg, field);
        }

        TypeConstant  targetType = targetReg.type();
        PropertyInfo  propInfo   = propId.getPropertyInfo(targetType);
        TypeConstant  propType   = propInfo.getType().resolveAutoNarrowing(pool(), false, targetType, null);
        RegisterInfo  regValue   = createTempRegister(propType);
        JitMethodDesc jmdGet     = loadProperty(code, targetReg, propId, propInfo);

        assignReturn(code, jmdGet, jmdGet.isOptimized, regValue.regId(), regValue.type(), regValue, 0);
        return regValue;
    }

    /**
     * Load a property value onto the Java stack.
     */
    private JitMethodDesc loadProperty(CodeBuilder code, RegisterInfo targetReg,
                                       PropertyConstant propId, PropertyInfo propInfo) {
        TypeConstant  targetType = targetReg.type();
        JitMethodDesc jmdGet     = propInfo.getGetterJitDesc(typeSystem, targetType);

        if (targetType.getAccess() == Access.STRUCT && !propInfo.isFormalType()) {
            buildGetPropertyField(code, targetReg, propInfo, jmdGet,
                    propInfo.ensureJitName(typeSystem), null);
        } else {
            builder.loadProperty(code, targetType, propId, true, ctxSlot(code));
        }
        return jmdGet;
    }

    /**
     * Create a Ref or Var for a property.
     *
     * <p>Similarly to {@link #introduceRef}, a newly introduced reference register uses a
     * {@link NativeRebaseConstant} for Ref/Var treated as a JIC.
     */
    public void buildPropertyRef(CodeBuilder code, int targetId, int propIdIndex, int retId,
                                 boolean isVar) {
        ConstantPool     pool         = pool();
        TypeConstant     targetType   = getArgumentType(targetId);
        PropertyConstant propId       = getConstant(propIdIndex, PropertyConstant.class);
        PropertyInfo     propInfo     = propId.getPropertyInfo(targetType);
        TypeConstant     referentType = propInfo.getType().resolveAutoNarrowing(pool, false, targetType, null);
        RegisterInfo     refReg       = realizeRef(code, retId, referentType, isVar);

        if (propInfo.isConstant()) {
            if (propInfo.isJitInflated()) {
                builder.loadStaticRef(code, propInfo, ctxSlot(code));
                code.astore(refReg.slot());
                return;
            }

            assert !isVar;

            Constant initial  = propInfo.getInitialValue();
            Constant referent = initial == null
                    ? pool.ensureSingletonConstConstant(propInfo.getIdentity())
                    : initial;
            buildCreateRef(code, referentType, false, () -> {
                RegisterInfo valueReg = loadConstant(code, referent);
                if (valueReg.flavor().isOptimized) {
                    Builder.box(code, valueReg);
                }
            });
            code.astore(refReg.slot());
            return;
        }

        RegisterInfo  targetReg = ensureRegister(code, targetId);
        TypeConstant  callType  = propInfo.getCallableOwnerType(typeSystem, targetType);
        PropertyInfo  callProp  = propId.getPropertyInfo(callType);
        JitMethodDesc getterJmd = callProp.getGetterJitDesc(typeSystem, callType);
        boolean       isHosted  = builder.isHostedProperty(propInfo);
        TypeConstant  refType   = isHosted
                ? pool.ensurePropertyClassTypeConstant(targetType, propInfo.getIdentity())
                : referentType.asNativeRef(pool(), isVar);

        ClassDesc refClass = builder.getICDesc(refType);
        code.new_(refClass)
            .dup();
        loadCtx(code);
        loadTypeConstant(code, isHosted ? refType : referentType);
        Builder.loadBoolean(code, isVar);

        if (isHosted) {
            targetReg.load(code);
        }
        loadPropertyAccessor(code, targetReg, propInfo,
                propInfo.ensureGetterJitMethodName(typeSystem), getterJmd);

        if (isVar) {
            JitMethodDesc setterJmd = callProp.getSetterJitDesc(typeSystem, callType);
            loadPropertyAccessor(code, targetReg, propInfo,
                    propInfo.ensureSetterJitMethodName(typeSystem), setterJmd);
        } else {
            code.aconst_null();
        }

        loadPropertyAssigned(code, targetReg, propInfo);

        MethodTypeDesc init = isHosted
                ? mdx(CD_void, CD_TypeConstant, CD_boolean, CD_nObject,
                        CD_MethodHandle, CD_MethodHandle, CD_MethodHandle)
                : mdx(CD_void, CD_TypeConstant, CD_boolean,
                        CD_MethodHandle, CD_MethodHandle, CD_MethodHandle);
        code.invokespecial(refClass, INIT_NAME, init)
            .astore(refReg.slot());
    }

    /**
     * Load a property accessor MethodHandle, bound to the target for an instance property.
     */
    private void loadPropertyAccessor(CodeBuilder code, RegisterInfo targetReg,
                                      PropertyInfo propInfo, String methodName, JitMethodDesc jmd) {
        JitInfo owner       = jmd.typeTarget.ensureJitInfo(typeSystem);
        boolean isInterface = !propInfo.isNative() && owner.isJccInterface();

        assert !jmd.isStandardStatic;

        code.ldc(MethodHandleDesc.ofMethod(isInterface ? Kind.INTERFACE_VIRTUAL : Kind.VIRTUAL,
                owner.jccDesc(), methodName, jmd.standardMD));

        RegisterInfo loadedTarget = targetReg.load(code);
        if (loadedTarget.flavor().isOptimized) {
            Builder.box(code, loadedTarget);
        }
        code.invokevirtual(CD_MethodHandle, "bindTo", md(CD_MethodHandle, CD_JavaObject));
    }

    /**
     * Load an assignment check MethodHandle that is backed by raw storage; null for known to be
     * assigned properties.
     */
    private void loadPropertyAssigned(CodeBuilder code, RegisterInfo targetReg, PropertyInfo prop) {
        if (!prop.isJitPotentiallyUnassigned()) {
            // null means "always assigned"
            code.aconst_null();
            return;
        }

        JitInfo owner = prop.getFieldOwnerType(pool(), targetReg.type()).ensureJitInfo(typeSystem);
        Kind    kind  = owner.isJccInterface() ? Kind.INTERFACE_VIRTUAL : Kind.VIRTUAL;

        // -> prop$assigned$get()
        code.ldc(MethodHandleDesc.ofMethod(kind, owner.jccDesc(),
                prop.ensureJitName(typeSystem) + Builder.AssignedGet, MD_xvmBoolean));
        targetReg.load(code);
        code.invokevirtual(CD_MethodHandle, "bindTo", md(CD_MethodHandle, CD_JavaObject));
    }

    /**
     * Load a property value directly from its backing field.
     *
     * <p>Before calling this method, the stack contains the target. The first value remains on the
     * stack; any additional values are stored in the context using the getter return convention.
     *
     * @param storageOwner  the ClassDesc that declares the backing field, or null to infer it from
     *                      the property
     */
    private void buildGetPropertyField(CodeBuilder code, RegisterInfo targetReg, PropertyInfo propInfo,
                                       JitMethodDesc jmd, String fieldName, ClassDesc storageOwner) {
        if (builder.isPrimitivePseudoField(targetReg.type(), propInfo.getIdentity())) {
            builder.loadPrimitivePseudoField(code, targetReg, propInfo.getIdentity(), ctxSlot(code));
            return;
        }
        assert !targetReg.flavor().isOptimized;

        JitParamDesc   first   = jmd.getReturn(0);
        JitParamDesc[] returns = jmd.isOptimized
                ? jmd.getAllOptimizedReturns(0) : new JitParamDesc[] {first};
        ClassDesc      fieldCD = jmd.isOptimized
                ? JitTypeDesc.getFieldClass(propInfo.getType(), first.cd) : first.cd;

        TypeConstant ownerType = storageOwner == null
                ? propInfo.getFieldOwnerType(pool(), targetReg.type())
                : null;

        for (int i = 0; i < returns.length; i++) {
            JitParamDesc ret = returns[i];
            if (i > 0) {
                targetReg.load(code);
            }
            String name = ret.extension
                    ? fieldName + EXT
                    : ret.flavor == XvmPrimitive || ret.flavor == NullableXvmPrimitive
                        ? fieldName + "$" + i
                        : fieldName;
            ClassDesc cd = i == 0 ? fieldCD : ret.cd;

            if (storageOwner == null) {
                if (!targetReg.type().isJitAssignableTo(typeSystem, ownerType)) {
                    // may happen for a derived child's receiver
                    code.checkcast(builder.getCCDesc(ownerType));
                }
                builder.loadField(code, ownerType, name, cd);
            } else {
                if (!targetReg.cd().equals(storageOwner)) {
                    code.checkcast(storageOwner);
                }
                code.getfield(storageOwner, name, cd);
            }

            if (i == 0) {
                Builder.normalizePrimitiveField(code, propInfo.getType());
            } else {
                storeToContext(code, cd, ret.altIndex);
            }
        }
    }

    /**
     * Set a property value using the specified register.
     *
     * @param code      the code builder
     * @param targetId  the identifier for the register referencing the parent object containing
     *                  the property to set
     * @param propId    the index of the property to set
     * @param argId     the identifier for the register referencing the slots containing the
     *                  value to set into the property
     */
    public void buildSetProperty(CodeBuilder code, int targetId, int propId, int argId) {
        PropertyConstant prop = getConstant(propId, PropertyConstant.class);
        RegisterInfo     reg  = ensureRegister(code, targetId);

        buildSetProperty(code,
                reg.type(), () -> reg.load(code),
                prop, () -> loadArgument(code, argId));
    }

    /**
     * Set a property using the values from the stack.
     *
     * <p>The target object that owns the property is assumed to be in this context's "this" register.
     *
     * @param code       the code builder
     * @param propId     the index of the property to set
     * @param srcType    the type of the value on the stack
     * @param srcFlavor  the flavor of the value on the stack
     */
    public void buildSetPropertyFromStack(CodeBuilder code, int propId, TypeConstant srcType,
                                          JitFlavor srcFlavor) {
        PropertyConstant prop = getConstant(propId, PropertyConstant.class);
        RegisterInfo     src  = storeTempRegister(code, Op.A_THIS, srcType, srcFlavor);
        TypeConstant     type = getRegisterInfo(Op.A_THIS).type();

        buildSetProperty(code,
                type, () -> loadThis(code),
                prop, () -> src.load(code));
    }

    /**
     * Set the property value.
     *
     * @param code          the code builder
     * @param targetType    the type of the target object containing the property to be set
     * @param targetLoader  the loader for the target object
     * @param prop          the property to set
     * @param valueLoader   the loader for the new property value
     */
    public void buildSetProperty(CodeBuilder code, TypeConstant targetType, Loader targetLoader,
                                 PropertyConstant prop, Loader valueLoader) {
        PropertyHosting hosting = getPropertyHosting(targetType);
        if (hosting != null && hosting.getField(prop) instanceof PropertyInfo field) {
            hosting.storeField(this, code, field, targetLoader, valueLoader);
            return;
        }

        PropertyInfo propInfo = prop.getPropertyInfo(targetType);
        assert !propInfo.isConstant();

        // A setter on central Test takes Object even when Test<Number> stores a Number.
        boolean      useField = targetType.getAccess() == Access.STRUCT;
        TypeConstant callType = targetType;
        if (!useField) {
            callType = propInfo.getCallableOwnerType(typeSystem, targetType);
            propInfo = prop.getPropertyInfo(callType);
        }

        JitMethodDesc jmd        = propInfo.getSetterJitDesc(typeSystem, callType);
        String        setterName = propInfo.ensureSetterJitMethodName(typeSystem);

        MethodTypeDesc md;
        if (jmd.isOptimized) {
            md          = jmd.optimizedMD;
            setterName += Builder.OPT;
        } else {
            md = jmd.standardMD;
        }

        RegisterInfo targetReg = targetLoader.load();
        if (!targetReg.isSingle()) {
            throw new UnsupportedOperationException("Multislot P_Set");
        }

        ClassDesc targetCD    = targetReg.cd();
        boolean   isInterface = false;
        if (!useField && !jmd.isOptimizedStatic) {
            JitInfo info = callType.ensureJitInfo(typeSystem);
            targetCD    = info.jccDesc();
            isInterface = info.isJccInterface();
            if (!targetCD.equals(targetReg.cd())) {
                code.checkcast(targetCD);
            }
        }

        if (!useField) {
            loadCtx(code);
        }

        loadPropertyValue(code, propInfo, valueLoader, jmd.getParam(0));

        if (useField) {
            buildSetPropertyField(code, targetReg, propInfo, jmd, propInfo.ensureJitName(typeSystem), null);
        } else if (jmd.isOptimizedStatic) {
            code.invokestatic(builder.getCCDesc(jmd.typeTarget), setterName, md);
        } else if (isInterface) {
            code.invokeinterface(targetCD, setterName, md);
        } else {
            code.invokevirtual(targetCD, setterName, md);
        }
    }

    /**
     * Load a property's new value in the representation required by its destination.
     *
     * @param pd  the destination descriptor
     */
    private void loadPropertyValue(CodeBuilder code, PropertyInfo propInfo,
                                   Loader valueLoader, JitParamDesc pd) {
        RegisterInfo srcReg    = valueLoader.load();
        TypeConstant srcType   = srcReg.type();
        JitFlavor    srcFlavor = srcReg.flavor();
        JitFlavor    dstFlavor = pd.flavor;
        if (srcFlavor != dstFlavor) {
            // additional transformations are required for these scenarios:
            //  - Specific  -> Primitive          (Int n; n := o.is(Int);)
            //  - Specific  -> NullablePrimitive  (Int? n; n = Null;)
            //  - Primitive -> Widened            (Int|String n; n = 5)
            //  - Primitive -> NullablePrimitive  (Int? n; n = 5)
            //  - NullablePrimitive -> Primitive  (Int? n = 5; assert call(n);)
            //  - NullablePrimitive -> Specific   (Int? n = Null; assert call(n);)

            switch (srcFlavor.name() + "->" + dstFlavor.name()) {
            case "Specific->Primitive",
                 "Specific->XvmPrimitive" ->
                Builder.unbox(code, pd.type);

            case "Specific->Widened" -> {} // nothing to do

            case "Specific->NullablePrimitive" -> {
                if (srcType.isOnlyNullable()) {
                    code.pop(); // throw away Null; load the default value and "true"
                    Builder.defaultLoad(code, pd.cd);
                    code.iconst_1();
                } else {
                    Builder.unbox(code, pd.type);
                    code.iconst_0();
                }
            }

            case "Specific->NullableXvmPrimitive" -> {
                if (srcType.isOnlyNullable()) {
                    code.pop(); // throw away Null; load the default values and "true"
                    for (ClassDesc cd : JitTypeDesc.getXvmPrimitiveClasses(pd.type)) {
                        Builder.defaultLoad(code, cd);
                    }
                    code.iconst_1();
                } else {
                    Builder.unbox(code, pd.type);
                    code.iconst_0();
                }
            }

            case "Widened->Specific" -> {
                TypeConstant dstType = propInfo.getType();
                if (!srcType.isJitAssignableTo(typeSystem, dstType)) {
                    code.checkcast(builder.getCCDesc(dstType));
                }
            }

            case "Widened->Primitive",
                 "Widened->XvmPrimitive" -> {
                generateCheckCast(code, pd.type);
                Builder.unbox(code, pd.type);
            }

            case "Primitive->Specific",
                 "Primitive->Widened",
                 "XvmPrimitive->Specific",
                 "XvmPrimitive->Widened" ->
                Builder.box(code, srcType);

            case "Primitive->NullablePrimitive",
                 "XvmPrimitive->NullableXvmPrimitive" ->
                // the value is already on Java stack; just load "false"
                code.iconst_0();

            case "NullablePrimitive->Specific",
                 "NullablePrimitive->Widened" -> {
                Label ifNull = code.newLabel();
                Label endIf  = code.newLabel();

                code.ifne(ifNull);
                Builder.box(code, srcType);
                code.goto_(endIf)
                    .labelBinding(ifNull);
                Builder.pop(code, typeSystem, srcType);
                Builder.loadNull(code);
                code.labelBinding(endIf);
            }

            case "NullablePrimitive->Primitive",
                 "NullableXvmPrimitive->XvmPrimitive" ->
                code.pop(); // throw away boolean null flag;

            case "NullableXvmPrimitive->Specific",
                 "NullableXvmPrimitive->Widened" -> {
                Label ifNull = code.newLabel();
                Label endIf  = code.newLabel();

                code.ifne(ifNull);
                Builder.box(code, srcType);
                code.goto_(endIf)
                    .labelBinding(ifNull);
                for (ClassDesc cd : JitTypeDesc.getXvmPrimitiveClasses(srcType)) {
                    Builder.pop(code, cd);
                }
                Builder.loadNull(code);
                code.labelBinding(endIf);
            }

            default ->
                throw new UnsupportedOperationException("Not implemented: src=" + srcFlavor +
                                                        "; dst=" + dstFlavor);
            }
        }
    }

    /**
     * Set a property backing field.
     *
     * <p>Before calling this method, the stack contains the target followed by the converted
     * property value. The value may occupy multiple JVM stack entries.
     *
     * @param storageOwner  the JVM class declaring the backing field, or null
     *                      to infer it from the property
     */
    private void buildSetPropertyField(CodeBuilder code, RegisterInfo targetReg, PropertyInfo propInfo,
                                       JitMethodDesc jmd, String fieldName, ClassDesc storageOwner) {
        JitParamDesc[] params;
        ClassDesc      fieldCD;
        if (jmd.isOptimized) {
            params  = jmd.getAllOptimizedParams(0);
            fieldCD = JitTypeDesc.getFieldClass(propInfo.getType(), params[0].cd);
        } else {
            params  = new JitParamDesc[] {jmd.standardParams[0]};
            fieldCD = jmd.standardParams[0].cd;
        }

        int[] slots = new int[params.length];
        for (int i = params.length - 1; i >= 0; i--) {
            slots[i] = storeTempValue(code, params[i].cd);
        }

        TypeConstant typeOwner = storageOwner == null
                ? propInfo.getFieldOwnerType(pool(), targetReg.type())
                : null;

        for (int i = 0; i < params.length; i++) {
            JitParamDesc param = params[i];
            if (i > 0) {
                targetReg.load(code);
            }
            if (storageOwner != null && !targetReg.cd().equals(storageOwner)) {
                code.checkcast(storageOwner);
            } else if (typeOwner != null && !targetReg.type().isJitAssignableTo(typeSystem, typeOwner)) {
                // may happen for a derived child's receiver
                code.checkcast(builder.getCCDesc(typeOwner));
            }
            boolean setAssigned = i == 0 && propInfo.requiresJitAssignedBit();
            if (setAssigned) {
                code.dup();
            }
            Builder.load(code, param.cd, slots[i]);

            String name = param.extension
                    ? fieldName + EXT
                    : param.flavor == XvmPrimitive || param.flavor == NullableXvmPrimitive
                        ? fieldName + "$" + i
                        : fieldName;
            ClassDesc cd = i == 0 ? fieldCD : param.cd;

            if (storageOwner == null) {
                builder.storeField(code, typeOwner, name, cd);
            } else {
                code.putfield(storageOwner, name, cd);
            }

            if (setAssigned) {
                code.iconst_1();
                if (storageOwner == null) {
                    builder.storeField(code, typeOwner, fieldName + Builder.Assigned, CD_boolean);
                } else {
                    code.putfield(storageOwner, fieldName + Builder.Assigned, CD_boolean);
                }
            }
        }
    }

    /**
     * Store a property value from the Java stack in temporary slots.
     */
    private RegisterInfo storeTempRegister(CodeBuilder code, int regId,
                                           TypeConstant type, JitFlavor flavor) {
        JitTypeDesc jtd = type.getJitDesc(typeSystem);
        RegisterInfo reg = switch (flavor) {
            case Specific, Widened, Primitive, AlwaysNull ->
                new SingleSlot(type, flavor, jtd.cd, "");

            case NullablePrimitive ->
                new ExtendedSlot(Op.A_STACK, RegisterInfo.JAVA_STACK,
                    RegisterInfo.JAVA_STACK, flavor, type, jtd.cd, "");

            case XvmPrimitive, NullableXvmPrimitive ->
                new MultiSlot(flavor, type, jtd.cd, JitTypeDesc.getXvmPrimitiveClasses(type));

            default -> throw new UnsupportedOperationException("Not implemented: " + flavor);
        };
        return storeTempRegister(code, regId, reg);
    }

    /**
     * Create an empty temporary register for the specified type.
     */
    private RegisterInfo createTempRegister(TypeConstant type) {
        JitTypeDesc  jitDesc = type.getJitDesc(typeSystem);
        JitFlavor    flavor  = jitDesc.flavor;
        ClassDesc    cd      = jitDesc.cd;
        RegisterInfo reg;

        switch (flavor) {
        case Specific, Widened, Primitive, AlwaysNull:
            reg = new SingleSlot(Op.A_STACK, scope.allocateJavaSlot(cd), flavor, type, cd, "");
            break;

        case NullablePrimitive:
            reg = new ExtendedSlot(Op.A_STACK,
                    scope.allocateJavaSlot(cd), scope.allocateJavaSlot(CD_boolean),
                    flavor, type, cd, "");
            break;

        case XvmPrimitive, NullableXvmPrimitive:
            ClassDesc[] cds   = JitTypeDesc.getXvmPrimitiveClasses(type);
            int[]       slots = new int[cds.length];
            for (int i = 0; i < cds.length; i++) {
                slots[i] = scope.allocateJavaSlot(cds[i]);
            }
            int extSlot = flavor == NullableXvmPrimitive
                    ? scope.allocateJavaSlot(CD_boolean)
                    : NO_EXT;
            reg = new MultiSlot(Op.A_STACK, slots, extSlot, flavor, type, cd, cds, "");
            break;

        default:
            throw new UnsupportedOperationException("Not implemented: " + flavor);
        }
        return reg;
    }

    /**
     * Store a value described by the specified register from the Java stack in temporary slots.
     */
    public RegisterInfo storeTempRegister(CodeBuilder code, int regId, RegisterInfo reg) {
        TypeConstant type   = reg.type();
        JitFlavor    flavor = reg.flavor();
        String       name   = reg.name();

        return switch (flavor) {
            case Specific, Widened, Primitive, AlwaysNull -> {
                ClassDesc cd   = reg.cd();
                int       slot = storeTempValue(code, cd);
                yield new SingleSlot(regId, slot, flavor, type, cd, name);
            }

            case NullablePrimitive -> {
                int extSlot = storeTempValue(code, CD_boolean);
                ClassDesc cd = reg.cd();
                int slot     = storeTempValue(code, cd);
                yield new ExtendedSlot(regId, slot, extSlot, flavor, type, cd, name);
            }

            case XvmPrimitive, NullableXvmPrimitive -> {
                ClassDesc[] cds     = reg.slotCds();
                int         extSlot = flavor == NullableXvmPrimitive
                                    ? storeTempValue(code, CD_boolean)
                                    : NO_EXT;
                int[]       slots   = new int[cds.length];
                for (int i = cds.length - 1; i >= 0; i--) {
                    slots[i] = storeTempValue(code, cds[i]);
                }
                yield new MultiSlot(regId, slots, extSlot, flavor, type, reg.cd(), cds, name);
            }

            default -> throw new UnsupportedOperationException("Not implemented: " + flavor);
        };
    }

    /**
     * Load a hosted annotation field from the receiver already on the Java stack.
     */
    public RegisterInfo loadHostedField(CodeBuilder code, RegisterInfo target,
                                        PropertyInfo prop, String fieldName) {
        JitMethodDesc jmd    = prop.getGetterJitDesc(typeSystem, thisType);
        RegisterInfo  result = createTempRegister(prop.getType());

        buildGetPropertyField(code, target, prop, jmd, fieldName, builder.art.CD());
        assignReturn(code, jmd, jmd.isOptimized, result.regId(), result.type(), result, 0);
        return result.load(code);
    }

    /**
     * Store a hosted annotation field on the containing object using the supplied loaders.
     */
    public void storeHostedField(CodeBuilder code, PropertyInfo prop, String fieldName,
                                 Loader targetLoader, Loader valueLoader) {
        assert !prop.isConstant();

        JitMethodDesc jmd       = prop.getSetterJitDesc(typeSystem, thisType);
        RegisterInfo  targetReg = targetLoader.load();

        if (!targetReg.isSingle()) {
            throw new UnsupportedOperationException("Multislot P_Set");
        }

        loadPropertyValue(code, prop, valueLoader, jmd.getParam(0));
        buildSetPropertyField(code, targetReg, prop, jmd, fieldName, builder.art.CD());
    }

    /**
     * Call the "new$" [static] method, optionally supplying the enclosing object.
     *
     * @param outerId  the outer object's register id, or {@link Op#A_IGNORE} for a non-child
     * @param argIds   the ids for the argument values
     */
    public JitMethodDesc buildNew(CodeBuilder code, TypeConstant typeTarget,
                                  MethodConstant idCtor, int outerId, int[] argIds) {
        RegisterInfo outer = outerId == Op.A_IGNORE ? null : ensureRegister(code, outerId);
        return builder.callNew(this, code, typeTarget, idCtor, outer,
                jmdNew -> loadCallArguments(code, jmdNew, argIds, typeTarget), ctxSlot(code));
    }

    /**
     * Call the "new$" [static] method.
     *
     * @param argsLoader  the function (consumer) that is responsible for loading the arguments
     *                    on the Java stack
     */
    public JitMethodDesc buildNew(CodeBuilder code, TypeConstant typeTarget,
                                  MethodConstant idCtor, Consumer<JitMethodDesc> argsLoader) {
        return builder.callNew(this, code, typeTarget, idCtor, argsLoader, ctxSlot(code));
    }

    /**
     * Assign return values from a method invocation.
     */
    public void assignReturns(CodeBuilder code, JitMethodDesc jmd, int cReturns, int[] anVar) {
        assignReturns(code, jmd, cReturns, anVar, false);
    }

    /**
     * Assign return values from a method invocation. If it's a conditional return, the boolean
     * value is on the Java stack.
     */
    public void assignReturns(CodeBuilder code, JitMethodDesc jmd, int cReturns, int[] anVar,
                              boolean isConditional) {
        boolean isOptimized = jmd.isOptimized;

        if (isConditional) {
            assignConditionalReturns(code, jmd, cReturns, anVar, isOptimized);
        } else {
            for (int i = 0; i < cReturns; i++) {
                assignReturn(code, jmd, isOptimized, anVar[i], i);
            }
        }
    }

    /**
     * Package the return values from a standard invocation into an {@code nTuple}.
     */
    public void assignTupleReturns(CodeBuilder code, JitMethodDesc jmd, int regId) {
        assert !jmd.isOptimized;

        JitParamDesc[] returns     = jmd.standardReturns;
        int            returnCount = returns.length;

        if (regId == Op.A_IGNORE) {
            if (returnCount > 0) {
                Builder.pop(code, returns[0].cd);
            }
            return;
        }

        TypeConstant tupleType = getReturnType(regId);
        assert tupleType.isTuple();

        int primarySlot = returnCount == 0
                ? -1
                : storeTempValue(code, returns[0].cd);

        code.new_(CD_nTuple)
            .dup();
        loadCtx(code);
        loadTypeConstant(code, tupleType);
        code.loadConstant(returnCount)
            .anewarray(CD_nObject);

        for (int i = 0; i < returnCount; i++) {
            JitParamDesc ret = returns[i];

            code.dup()
                .loadConstant(i);
            if (i == 0) {
                Builder.load(code, ret.cd, primarySlot);
            } else {
                loadFromContext(code, ret.cd, ret.altIndex);
            }
            if (ret.type.isJitCCInterface(typeSystem)) {
                code.checkcast(CD_nObject);
            }
            code.aastore();
        }

        code.invokespecial(CD_nTuple, INIT_NAME,
                mdx(CD_void, CD_TypeConstant, CD_nObject.arrayType()));
        storeValue(code, regId, tupleType);
    }

    private void assignConditionalReturns(CodeBuilder code, JitMethodDesc jmd, int cReturns,
                                          int[] anVar, boolean isOptimized) {
        assert cReturns > 1;

        // keep a copy of the condition after assignReturn() stores the Boolean result
        code.dup();
        assignReturn(code, jmd, isOptimized, anVar[0], 0);

        for (int i = 1; i < cReturns; i++) {
            int regId = anVar[i];
            if (regId == Op.A_IGNORE || isProperty(regId)) {
                continue;
            }

            TypeConstant destType = getReturnType(regId);
            assert destType != null;

            RegisterInfo reg = ensureRegister(code, regId, destType);
            if (typeMatrix.needsInitialization(regId, currOpAddr)) {
                // the False path still needs initialized slots for the Java verifier
                Builder.defaultStore(code, reg);
            }
        }

        // condition is both the first return and the gate for payload stores
        Label ifFalse = code.newLabel();
        code.ifeq(ifFalse);
        for (int i = 1; i < cReturns; i++) {
            assignReturn(code, jmd, isOptimized, anVar[i], i);
        }
        code.labelBinding(ifFalse);
    }

    /**
     * Assign a return value to the specified destination register.
     *
     * @param jmd          the method descriptor describing the Java returns
     * @param isOptimized  true iff the invocation used the optimized descriptor
     * @param regId        the destination register id
     * @param returnIndex  the zero-based Ecstasy return index; an optimized return may occupy
     *                     multiple Java return positions
     */
    private void assignReturn(CodeBuilder code, JitMethodDesc jmd, boolean isOptimized,
                              int regId, int returnIndex) {
        TypeConstant destType = regId == Op.A_IGNORE ? null : getReturnType(regId);
        assignReturn(code, jmd, isOptimized, regId, destType, null, returnIndex);
    }

    /**
     * Assign a logical Ecstasy return value using the supplied destination information.
     *
     * @param jmd          the method descriptor describing the Java returns
     * @param isOptimized  true iff the invocation used the optimized descriptor
     * @param regId        the destination register id when {@code reg} is null
     * @param destType     the resolved destination type, or null to discard the return
     * @param reg          an explicit temporary destination register, or null to use {@code regId}
     * @param returnIndex  the zero-based Ecstasy return index; an optimized return may occupy
     *                     multiple Java return positions
     */
    private void assignReturn(CodeBuilder code, JitMethodDesc jmd, boolean isOptimized,
                              int regId, TypeConstant destType, RegisterInfo reg, int returnIndex) {
        JitParamDesc pdRet = jmd.getReturn(returnIndex);

        if (destType == null) {
            // the return is explicitly ignored or its destination has gone out of scope;
            // if returnIndex == 0, we need to pop the value from the stack, otherwise the return
            // value is in the context, so we can just ignore it
            if (returnIndex == 0) {
                Builder.pop(code, pdRet.cd);
            }
            return;
        }

        JitTypeDesc tdDest     = destType.getJitDesc(typeSystem);
        JitFlavor   destFlavor = tdDest.flavor;
        JitFlavor   retFlavor  = pdRet.flavor;
        String      transform  = retFlavor.name() + "->" + destFlavor.name();

        if (returnIndex == 0) {
            switch (transform) {
            case "Primitive->Specific",
                 "Primitive->Widened",
                 "XvmPrimitive->Specific",
                 "XvmPrimitive->Widened" -> {
                assert isOptimized;
                // process the remaining primitives by loading from the context
                loadFromContext(code, jmd, returnIndex);
                Builder.box(code, pdRet.type);
            }

            case "NullablePrimitive->Specific",
                 "NullablePrimitive->Widened",
                 "NullableXvmPrimitive->Specific",
                 "NullableXvmPrimitive->Widened" -> {
                assert isOptimized;

                // if the value is `True`, then the return value is Ecstasy `Null`
                // load the remaining components, including the null flag, from the context
                loadFromContext(code, jmd, returnIndex);
                Builder.boxNullable(code, pdRet.type);
            }

            case "Primitive->Primitive",
                 "NullablePrimitive->NullablePrimitive",
                 "XvmPrimitive->XvmPrimitive",
                 "NullableXvmPrimitive->NullableXvmPrimitive" -> {
                assert isOptimized;
                // process the remaining primitives by loading from the context
                loadFromContext(code, jmd, returnIndex);
            }

            case "Specific->Specific" -> {
                TypeConstant retType = pdRet.type;
                if (retType.isAutoNarrowing() || !retType.equals(destType)) {
                    generateCheckCast(code, destType);
                }
            }

            case "Specific->Widened",
                 "Widened->Specific",
                 "Widened->Widened" -> {
                // nothing to do
            }

            case "Specific->Primitive",
                 "Specific->XvmPrimitive",
                 "Widened->Primitive",
                 "Widened->XvmPrimitive" -> {
                generateCheckCast(code, destType);
                Builder.unbox(code, destType);
            }

            case "Specific->NullablePrimitive",
                 "Specific->NullableXvmPrimitive",
                 "Widened->NullablePrimitive",
                 "Widened->NullableXvmPrimitive" -> {
                TypeConstant typeSansNull = destType.removeNullable();
                Builder.unboxNullable(code, destType, builder.getCCDesc(typeSansNull));
            }

            default ->
                throw new UnsupportedOperationException("cannot store return flavor "
                        + retFlavor + " into " + destFlavor);
            }
        } else {
            switch (transform) {
            case "Primitive->Specific",
                 "Primitive->Widened",
                 "XvmPrimitive->Specific",
                 "XvmPrimitive->Widened" -> {
                assert isOptimized;
                // process the primitives by loading from the context
                loadFromContext(code, jmd, returnIndex);
                Builder.box(code, pdRet.type);
            }

            case "Primitive->Primitive",
                 "NullablePrimitive->NullablePrimitive",
                 "XvmPrimitive->XvmPrimitive",
                 "NullableXvmPrimitive->NullableXvmPrimitive" -> {
                assert isOptimized;
                // process the primitives by loading from the context
                loadFromContext(code, jmd, returnIndex);
            }

            case "NullablePrimitive->Specific",
                 "NullablePrimitive->Widened",
                 "NullableXvmPrimitive->Specific",
                 "NullableXvmPrimitive->Widened" -> {
                assert isOptimized;

                // if the value is `True`, then the return value is Ecstasy `Null`
                loadFromContext(code, jmd, returnIndex);
                Builder.boxNullable(code, pdRet.type);
            }

            case "Specific->Specific",
                 "Specific->Widened",
                 "Widened->Specific",
                 "Widened->Widened" ->
                loadFromContext(code, tdDest.cd, pdRet.altIndex);

            case "Specific->Primitive",
                 "Specific->XvmPrimitive",
                 "Widened->Primitive",
                 "Widened->XvmPrimitive" -> {
                loadFromContext(code, pdRet.cd, pdRet.altIndex);
                generateCheckCast(code, destType);
                Builder.unbox(code, destType);
            }

            case "Specific->NullablePrimitive",
                 "Specific->NullableXvmPrimitive",
                 "Widened->NullablePrimitive",
                 "Widened->NullableXvmPrimitive" -> {
                loadFromContext(code, pdRet.cd, pdRet.altIndex);
                TypeConstant typeSansNull = destType.removeNullable();
                Builder.unboxNullable(code, destType, builder.getCCDesc(typeSansNull));
            }

            default ->
                throw new UnsupportedOperationException("cannot store return flavor "
                        + retFlavor + " into " + destFlavor);
            }
        }

        if (reg == null) {
            storeValue(code, regId, destType);
        } else {
            storeValue(code, reg, destType);
        }
    }

    /**
     * Add the code to throw an "Unsupported" exception.
     */
    public void throwUnsupported(CodeBuilder code) {
        loadCtx(code);
        code.aconst_null()
            .invokestatic(CD_Exception, "$unsupported", mdx(CD_nException, CD_JavaString))
            .athrow();
    }

    /**
     * Create a temporary {@link RegisterInfo} for internal "use once within a scope" scenarios.
     * This register can only be addressed via the synthetic register -1, at which point it will be
     * "popped".
     */
    public RegisterInfo pushTempRegister(TypeConstant type, ClassDesc cd) {
        int          tempSlot = scope.allocateJavaSlot(cd);
        RegisterInfo tempReg  = new SingleSlot(Op.A_THIS, tempSlot,
                                    type.getJitDesc(typeSystem).flavor, type, cd, "");
        tempRegStack.push(tempReg);
        return tempReg;
    }

    /**
     * Create a temporary {@link RegisterInfo} for internal "use once within a scope" scenarios.
     * This register can only be addressed via the synthetic register -1, at which point it will be
     * "popped".
     */
    public RegisterInfo pushTempMultiRegister(TypeConstant type, ClassDesc[] cds) {
        int[] tempSlots = new int[cds.length];
        for (int i = 0; i < cds.length; i++) {
            tempSlots[i] = scope.allocateJavaSlot(cds[i]);
        }
        ClassDesc    cd      = builder.getCCDesc(type);
        JitFlavor    flavor  = type.getJitDesc(typeSystem).flavor;
        RegisterInfo tempReg = new MultiSlot(Op.A_STACK, tempSlots, NO_EXT, flavor, type, cd, cds, "");
        tempRegStack.push(tempReg);
        return tempReg;
    }

    /**
     * Store a value for the specified ClassDesc on Java stack onto a temporary slot.
     */
    public int storeTempValue(CodeBuilder code, ClassDesc cd) {
        int slot = scope.allocateJavaSlot(cd);
        if (builder.isDebugInfo()) {
            code.localVariable(slot, "temp$" + slot, cd, scope.startLabel, scope.endLabel);
        }
        Builder.store(code, cd, slot);
        return slot;
    }

    /**
     * Assemble the runtime type check for the specified register.
     *
     * <p>Loads the register and leaves the boolean result of "isA" on the Java stack.
     */
    public CodeBuilder generateIsA(CodeBuilder code, RegisterInfo targetReg, TypeConstant testType) {
        targetReg.load(code);

        return generateIsA(code, targetReg.type(), testType);
    }

    /**
     * Assemble the runtime type check for a reference already on the Java stack.
     *
     * <p>Consumes the reference and leaves the boolean result of "isA" on the Java stack.
     */
    public CodeBuilder generateIsA(CodeBuilder code, TypeConstant targetType, TypeConstant testType) {
        // target.$xvmType(ctx).isA(typeTest)
        if (targetType.isJitCCInterface(typeSystem)) {
            code.checkcast(CD_nObject);
        }
        loadCtx(code)
            .invokevirtual(CD_nObject, "$xvmType", MD_xvmType); // target type
        loadTypeConstant(code, testType);                       // test type

        return code.invokevirtual(CD_TypeConstant, "isA", MD_TypeIsA);
    }

    /**
     * Generate a "checkcast" that transforms a potential CCE into a TypeMismatch.
     */
    public void generateCheckCast(CodeBuilder code, TypeConstant typeTo) {
        builder.generateCheckCast(code, typeTo, ctxSlot(code));
    }

    /**
     * Create a "deferred" context to generate a synthetic method representing a "super" method
     * in a call chain that originates from a mixin or annotation.
     */
    public void buildSuper(String jitName, int depth) {
        deferAssembly(new BuildContext(this, jitName, depth));
    }

    /**
     * Create a "deferred" context to generate a synthetic Java method representing a method or
     * function that originates from a mixin, annotation or a lambda.
     */
    public void buildMethod(String jitName, MethodBody body) {
        JitMethodDesc jmd = body.getJitDesc(typeSystem, getMethodTargetType());

        if (methodDesc instanceof JitDetachedBodyDesc detached &&
                !body.getMethodStructure().isStatic()) {
            // nested methods must accept the same interface receiver as their enclosing body
            jmd     = jmd.asDetached(detached.receiverCD);
            jitName = DetachedBody + jitName;
        }
        deferAssembly(new BuildContext(this, jitName, body, jmd));
    }

    /**
     * Wrapper around {@link TypeConstant#combine} that considers primitive and formal types.
     */
    public TypeConstant combine(TypeConstant baseType, TypeConstant inferredType) {
        if (baseType.isJavaPrimitive()) {
            assert baseType.isA(inferredType) || inferredType.isFormalType();
            return baseType;
        }

        if (inferredType.isJavaPrimitive()) {
            // a value carried as Element.as(Object) can still narrow to Int after a type test
            assert inferredType.isA(baseType.resolveConstraints());
            return inferredType;
        }

        if (baseType.isFormalType() && inferredType.isA(baseType.resolveConstraints())) {
            // use non-formal type
            return inferredType;
        }

        if (inferredType.isFormalType() && baseType.isA(inferredType.resolveConstraints())) {
            return baseType;
        }

        return new CastTypeConstant(pool(), baseType, inferredType);
    }

    /**
     * Wrapper around {@link TypeConstant#andNot} that considers primitive and formal types.
     */
    public TypeConstant andNot(TypeConstant baseType, TypeConstant inferredType) {
        TypeConstant notType = baseType.andNot(pool(), inferredType);
        return notType == null || notType.equals(baseType)
            ? baseType
            : new CastTypeConstant(pool(), baseType, notType);
    }

    // ----- helper methods ------------------------------------------------------------------------

    /**
     * @return true iff the specified address starts a new scope
     */
    private boolean isScopeEnter(int addr) {
        Op[] ops     = methodStruct.getOps();
        Op   startOp = ops[addr].ensureOp();

        while (startOp instanceof Nop) {
            startOp = ops[++addr].ensureOp();
        }

        return startOp.ensureOp().isEnter();
    }

    /**
     * @return the last address (exclusive) to which the action should apply
     */
    private int computeEndScopeAddr(int fromAddr) {
        Op[] ops     = methodStruct.getOps();
        Op   startOp = ops[fromAddr].ensureOp();
        if (startOp instanceof OpReturn) {
            return fromAddr;
        }
        if (startOp.isEnter()) {
            int depth = 1;
            int addr  = fromAddr + 1;
            while (true) {
                switch (ops[addr++].ensureOp()) {
                    case Enter _ -> depth++;
                    case Exit _  -> {if (--depth == 0) {return addr;}}
                    default      -> {}
                }
            }
        }
        return fromAddr;
    }

    /**
     * @return true iff the specified register should be a Ref
     */
    protected boolean isRef(int regId) {
        return refs.containsKey(regId);
    }

    /**
     * Generate code that creates a Ref object for the specified compile-time referent type.
     *
     * <p>In:  the referent instance on the Java stack<br>
     * Out: the Ref or Var object on the Java stack
     */
    public void buildCreateRef(CodeBuilder code, TypeConstant referentType, boolean isVar,
                               Runnable referentLoader) {
        ClassDesc cd = CD_nRef;
        code.new_(cd)
            .dup();
        loadCtx(code);
        referentLoader.run();
        if (referentType.isJitCCInterface(typeSystem)) {
            code.checkcast(CD_nObject);
        }
        loadTypeConstant(code, referentType);
        Builder.loadBoolean(code, isVar);
        code.invokespecial(cd, INIT_NAME, mdx(CD_void, CD_nObject, CD_TypeConstant, CD_boolean));
    }

    /**
     * @return a GenericTypeResolver for FormalTypeParameters within the current context
     */
    public GenericTypeResolver createTypeResolver(MethodStructure method, int[] argIds) {
        return constFormal -> {
            int iParam = method.indexOfTypeParameter(constFormal);
            if (iParam < 0) {
                return null;
            }

            TypeConstant type = getArgumentType(argIds[iParam]);

            // the register the type parameter points to must be an nType instance;
            // its type is a type-of-type-of-type
            assert type.getParamType(0).isTypeOfType();
            return type.getParamType(0).getParamType(0);
        };
    }

    /**
     * Resolve formal and auto-narrowing types against {@link #jitType} when compiling an
     * instance method or lambda for a {@link #isL2Primitive primitive specialization}
     * or a hosted property.
     */
    protected TypeConstant resolveSpecialized(TypeConstant type) {
        // TODO: remove the isL2Primitive guard by resolving only bindings fixed for this body
        if ((isL2Primitive || propertyHosting != null) &&
                (!methodStruct.isFunction() || methodStruct.isLambda())) {
            if (type.isAutoNarrowing()) {
                type = type.resolveAutoNarrowing(pool(), false, jitType, null);
            }

            if (type.containsFormalType(true)) {
                type = type.resolveGenerics(pool(), BuildContext.this::resolveFormalType);
            }
        }
        return type;
    }

    /**
     * Resolve a named type parameter within this compilation context, giving hosted Ref/Var
     * bindings precedence over those of the containing type.
     *
     * @param sFormalName  the type parameter name
     *
     * @return the bound type, or null if the parameter cannot be resolved in this context
     */
    protected TypeConstant resolveGenericType(String sFormalName) {
        TypeConstant type = propertyHosting == null
                ? null
                : propertyHosting.refType.resolveGenericType(sFormalName);
        return type == null
                ? jitType.resolveGenericType(sFormalName)
                : type;
    }

    /**
     * Resolve a generic property, a type parameter of the current method, or a formal type child
     * using the bindings available to this compilation context.
     *
     * @param formalConst  the formal constant to resolve
     *
     * @return the resolved type, or null if the formal cannot be resolved in this context
     */
    public TypeConstant resolveFormalType(FormalConstant formalConst) {
        int regId;

        FindRegister:
        switch (formalConst.getFormat()) {
        case Property: {
            MethodStructure method     = methodStruct;
            String          formalName = formalConst.getName();
            if (method.isLambda() && method.isStatic()) {
                // generic types are passed to "static" lambdas as type parameters
                for (int i = 0, c = method.getTypeParamCount(); i < c; i++) {
                    Parameter param = method.getParam(i);

                    if (formalName.equals(param.getName())) {
                        regId = i;
                        break FindRegister;
                    }
                }
                // an unmatched formal belongs to the enclosing specialized class
            }
            return resolveGenericType(formalName);
        }

        case TypeParameter: {
            // look for a match only amongst the method's formal type parameters
            TypeParameterConstant typeParam = (TypeParameterConstant) formalConst;
            MethodConstant        methodId  = typeParam.getMethod();

            if (methodId.equals(methodStruct.getIdentityConstant())) {
                regId = typeParam.getRegister();
                break;
            }
            return null;
        }

        case FormalTypeChild:
            FormalTypeChildConstant childConst = (FormalTypeChildConstant) formalConst;
            TypeConstant            parentType = resolveFormalType(childConst.getParentConstant());
            return parentType == null
                    ? null
                    : parentType.resolveGenericType(childConst.getName());

        default:
            throw new IllegalStateException();
        }

        TypeConstant typeType = methodStruct.getParam(regId).getType();

        // type parameter's type must be of Type<DataType, OuterType>
        assert typeType.isTypeOfType() && typeType.getParamsCount() >= 1;
        TypeConstant typeParam = typeType.getParamType(0).resolveGenerics(pool(), thisType);
        return typeParam.isAutoNarrowing()
                ? typeParam.resolveAutoNarrowing(pool(), false, jitType, null)
                : typeParam;
    }

    // ----- Actions -------------------------------------------------------------------------------

    @FunctionalInterface
    public interface OpAction {
        /**
         * Prepare for the compilation for a particular op.
         *
         * @return -1 to proceed to the next op or a positive op address to eliminate all code up to
         *         that address
         */
        int prepare();
    }

    /**
     * Chain two actions together.
     */
    public record ActionChain(OpAction act1, OpAction act2)
            implements OpAction {
        @Override
        public int prepare() {
            int next = act1.prepare();
            if (next > 0) {
                return next;
            }
            return act2.prepare();
        }
    }

    // ----- debugging support ---------------------------------------------------------------------

    @Override
    public String toString() {
        return className + " " + methodStruct.getIdentityConstant().getValueString() +
            ":" + methodStruct.calculateLineNumber(currOpAddr) + " #" + currOpAddr;
    }
}
