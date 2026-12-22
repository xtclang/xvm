package org.xtclang.ecstasy;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;

import org.xtclang.ecstasy.collections.Array;
import org.xtclang.ecstasy.collections.ArrayᐸUInt8ᐳ;

import org.xtclang.ecstasy.numbers.BFloat16;
import org.xtclang.ecstasy.numbers.Bit;
import org.xtclang.ecstasy.numbers.Dec128;
import org.xtclang.ecstasy.numbers.Dec32;
import org.xtclang.ecstasy.numbers.Dec64;
import org.xtclang.ecstasy.numbers.Float16;
import org.xtclang.ecstasy.numbers.Float32;
import org.xtclang.ecstasy.numbers.Float64;
import org.xtclang.ecstasy.numbers.Float8e4;
import org.xtclang.ecstasy.numbers.Float8e5;
import org.xtclang.ecstasy.numbers.Int16;
import org.xtclang.ecstasy.numbers.Int128;
import org.xtclang.ecstasy.numbers.Int32;
import org.xtclang.ecstasy.numbers.Int64;
import org.xtclang.ecstasy.numbers.Int8;
import org.xtclang.ecstasy.numbers.IntN;
import org.xtclang.ecstasy.numbers.Nibble;
import org.xtclang.ecstasy.numbers.UInt128;
import org.xtclang.ecstasy.numbers.UInt16;
import org.xtclang.ecstasy.numbers.UInt32;
import org.xtclang.ecstasy.numbers.UInt64;
import org.xtclang.ecstasy.numbers.UInt8;
import org.xtclang.ecstasy.numbers.UIntN;

import org.xtclang.ecstasy.reflect.Register;

import org.xtclang.ecstasy.text.Char;
import org.xtclang.ecstasy.text.String;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.BFloat16Constant;
import org.xvm.asm.constants.ByteConstant;
import org.xvm.asm.constants.CharConstant;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.DecimalConstant;
import org.xvm.asm.constants.DecoratedClassConstant;
import org.xvm.asm.constants.EnumValueConstant;
import org.xvm.asm.constants.Float64Constant;
import org.xvm.asm.constants.Float8e4Constant;
import org.xvm.asm.constants.Float8e5Constant;
import org.xvm.asm.constants.FloatConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.IntConstant;
import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.RegisterConstant;
import org.xvm.asm.constants.SingletonConstant;
import org.xvm.asm.constants.StringConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.UInt8ArrayConstant;

import org.xvm.javajit.Builder;
import org.xvm.javajit.Ctx;

import org.xvm.javajit.JitTypeDesc;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.TypeSystem;

import org.xvm.type.Decimal;
import org.xvm.type.Decimal128;
import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;

import org.xvm.util.PackedInteger;

import static org.xvm.javajit.Builder.Instance;

/**
 * Native utility helpers for generated JIT code.
 */
public final class nUtil {
    private nUtil() {
    }

    public static void appendText(StringBuilder buffer, java.lang.String text) {
        if (!text.isEmpty() && buffer.length() <= MAX_LEN) {
            buffer.append(text);
        }
    }

    public static void appendValue(Ctx ctx, StringBuilder buffer, Object value) {
        if (buffer.length() > MAX_LEN) {
            return;
        }
        java.lang.String text = value.toString(ctx).toString();
        if (text.length() > MAX_VAL) {
            buffer.append(text, 0, MAX_VAL)
                  .append("...");
        } else {
            buffer.append(text);
        }
        if (buffer.length() > MAX_LEN) {
            buffer.append("...");
        }
    }

    private static final int MAX_VAL = 2 * 1024;
    private static final int MAX_LEN = 16 * 1024;

    /**
     * @return the value for the specified constant.
     */
    public static nObject loadConstant(Ctx ctx, Constant constant) {
        TypeSystem typeSystem = ctx.container.typeSystem;
        switch (constant) {
            case StringConstant stringConst:
                return String.of(ctx, stringConst.getValue());

            case ByteConstant byteConstant:
                int n = byteConstant.getValue();
                return switch (byteConstant.getFormat()) {
                    case Bit    -> Bit.$box(n);
                    case Nibble -> Nibble.$box(n);
                    case Int8   -> Int8.$box(n);
                    case UInt8  -> UInt8.$box(n);
                    default     -> throw Exception.$illegalState(ctx,
                                    "Unsupported ByteConstant type " + constant.getFormat());
                };

            case IntConstant intConstant:
                PackedInteger i = intConstant.getValue();
                return switch (intConstant.getFormat()) {
                    case Int16   -> Int16.$box(i.getInt());
                    case Int32   -> Int32.$box(i.getInt());
                    case Int64   -> Int64.$box(i.getLong());
                    case Int128  -> {
                        long lowValue = Int128.$fromBigInteger(ctx, i.getBigInteger());
                        yield Int128.$box(lowValue, ctx.i0);
                    }
                    case IntN    -> IntN.$box(i.getBigInteger());
                    case UInt16  -> UInt16.$box(i.getInt());
                    case UInt32  -> UInt32.$box(i.getInt());
                    case UInt64  -> UInt64.$box(i.getLong());
                    case UInt128 -> {
                        long lowValue = UInt128.$fromBigInteger(ctx, i.getBigInteger());
                        yield UInt128.$box(lowValue, ctx.i0);
                    }
                    case UIntN   -> UIntN.$box(i.getBigInteger());
                    default      -> throw Exception.$illegalState(ctx,
                                    "Unsupported IntConstant type " + constant.getFormat());
                };

            case DecimalConstant decConstant:
                Decimal value = decConstant.getValue();
                return switch (decConstant.getFormat()) {
                    case Dec32  -> Dec32.$box(((Decimal32) value).toIntBits());
                    case Dec64  -> Dec64.$box(((Decimal64) value).toLongBits());
                    case Dec128 -> Dec128.$box(((Decimal128) value).getLowBits(),
                                               ((Decimal128) value).getHighBits());
                    default     -> throw Exception.$illegalState(ctx,
                                    "Unsupported DecimalConstant type " + constant.getFormat());
                };

            case BFloat16Constant bfloatConstant:
                return BFloat16.$box(bfloatConstant.getValue());

            case FloatConstant floatConstant:
                return switch (floatConstant.getFormat()) {
                    case Float16  -> Float16.$box(floatConstant.getValue());
                    case Float32  -> Float32.$box(floatConstant.getValue());
                    case Float8e4 -> Float8e4.$box(Float8e4Constant.toBits(floatConstant.getValue()));
                    case Float8e5 -> Float8e5.$box(Float8e5Constant.toBits(floatConstant.getValue()));
                    default     -> throw Exception.$illegalState(ctx,
                                    "Unsupported FloatConstant type " + constant.getFormat());
                };

            case Float64Constant float64Constant:
                if (float64Constant.getFormat() == Constant.Format.Float64) {
                    return Float64.$box(float64Constant.getValue());
                } else {
                    throw Exception.$illegalState(ctx,
                        "Unsupported Float64Constant type " + constant.getFormat());
                }

            case RegisterConstant registerConstant:
                return Register.$box(ctx, registerConstant.getRegisterIndex());

            case SingletonConstant singleton: {
                if (singleton.getClassConstant() instanceof PropertyConstant propId) {
                    TypeConstant ownerType = propId.getClassIdentity().getType();
                    PropertyInfo propInfo  = propId.getPropertyInfo(ownerType);

                    if (!propInfo.isConstant()) {
                        // an instance property on a runtime constant (e.g. singleton)
                        return loadConstant(ctx,
                                ctx.pool().ensureSingletonConstConstant(propId.getClassIdentity()));
                    }

                    if (propInfo.isJitInflated()) {
                        return loadStaticRef(ctx, propInfo);
                    }

                    if (Builder.isContainerScoped(propInfo)) {
                        // instead of holding the value, the field contains a container-independent
                        // MethodHandle used to compute the value and cache it at the container
                        return loadStaticRef(ctx, propInfo, ownerType);
                    }

                    throw Exception.$illegalState(ctx,
                            "Unsupported SingletonConstant type " + constant);
                }

                if (singleton instanceof EnumValueConstant enumConstant) {
                    ConstantPool pool = constant.getConstantPool();
                    if (enumConstant.getType().isOnlyNullable()) {
                        return Nullable.Null.$INSTANCE;
                    }
                    else if (enumConstant.getType().isA(pool.typeBoolean())) {
                        if (enumConstant.getIntValue().getInt() == 0) {
                            return Boolean.False.$INSTANCE;
                        }
                        return Boolean.True.$INSTANCE;
                    }
                }

                TypeConstant     type    = singleton.getType();
                JitTypeDesc      jtd     = type.getJitDesc(typeSystem);
                java.lang.String clzName = jtd.cd.packageName() + "." + jtd.cd.displayName();
                // retrieve from Singleton.$INSTANCE (see CommonBuilder.assembleCLInit)
                return loadStaticRef(ctx, clzName, Instance, nObject.class);
            }

            case CharConstant ch:
                return Char.$box(ch.getValue());

            case TypeConstant type:
                assert type.isTypeOfType();
                return nType.$ensureType(ctx, type);

            case ClassConstant _:
            case DecoratedClassConstant _: {
                IdentityConstant constId = (IdentityConstant) constant;
                ConstantPool     pool    = typeSystem.pool();
                TypeConstant     type    = constId.getValueType(pool, null);

                if (type.isA(pool.typeEnumeration())) {
                    // the enum's class-of-class holds the singleton, not the generalized Enumeration
                    java.lang.String name = TypeSystem.enumerationClass(type.getParamType(0).getJitCCName(typeSystem));
                    return loadStaticRef(ctx, name, Instance, nObject.class);
                }

                assert type.isA(pool.typeClass());
                return nType.$ensureType(ctx, type.getParamType(0)).$xvmClass(ctx);
            }

            case UInt8ArrayConstant bytesConstant:
                return ArrayᐸUInt8ᐳ.$makeArray(ctx, Array.Mutability.Constant.$INSTANCE,
                        bytesConstant.getValue());

            default:
                break;
        }

        throw Exception.$unsupported(ctx, constant.toString());
    }

    /**
     * Load the container's shared Ref instance for an inflated static property.
     */
    public static nObject loadStaticRef(Ctx ctx, PropertyInfo prop) {
        TypeConstant ownerType = prop.getIdentity().getClassIdentity().getType();
        return loadStaticRef(ctx, prop, ownerType);
    }

    /**
     * Load the container's shared Ref instance for an inflated static property.
     */
    public static nObject loadStaticRef(Ctx ctx, PropertyInfo prop, TypeConstant ownerType) {
        TypeSystem       typeSystem = ctx.container.typeSystem;
        java.lang.String jitCCName  = ownerType.getJitCCName(typeSystem);
        java.lang.String propName   = prop.ensureJitName(typeSystem);
        return loadStaticRef(ctx, jitCCName, propName, nObject.class);
    }

    /**
     * Load a static value, resolving container-scoped initializers through the current context.
     */
    public static <V> V loadStaticRef(Ctx ctx, java.lang.String className,
                                      java.lang.String propName, Class<V> expected) {
        try {
            Class<?> clz   = ctx.container.typeSystem.loader.loadClass(className);
            Field    field = clz.getDeclaredField(propName);
            var      value = field.get(null);
            return expected.cast(value instanceof MethodHandle handle ? ctx.getStatic(handle) : value);
        } catch (ClassNotFoundException | NoSuchFieldException | IllegalAccessException e) {
            throw Exception.$xvmError(ctx, e.getMessage(), e);
        }
    }

    public static Class<?> loadJavaICClass(Ctx ctx, TypeConstant type)
            throws ReflectiveOperationException {
        TypeSystem   ts      = ctx.container.typeSystem;
        ModuleLoader loader  = ts.findOwnerLoader(type);
        JitInfo      jitInfo = type.ensureJitInfo(ts);
        var          name    = jitInfo.isNewable() ? jitInfo.jicName() : jitInfo.jImplName();
        return loader.loadClass(name);
    }
}
