package org.xvm.javajit;

import java.lang.constant.ClassDesc;

import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.TypeConstant;

import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_byte;
import static java.lang.constant.ConstantDescs.CD_double;
import static java.lang.constant.ConstantDescs.CD_float;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_short;

import static java.util.Map.entry;

import static org.xvm.javajit.Builder.CD_Date;
import static org.xvm.javajit.Builder.CD_Dec128;
import static org.xvm.javajit.Builder.CD_Dec32;
import static org.xvm.javajit.Builder.CD_Dec64;
import static org.xvm.javajit.Builder.CD_Duration;
import static org.xvm.javajit.Builder.CD_Int128;
import static org.xvm.javajit.Builder.CD_Object;
import static org.xvm.javajit.Builder.CD_UInt128;
import static org.xvm.javajit.Builder.CDs_Int;
import static org.xvm.javajit.Builder.CDs_Long;
import static org.xvm.javajit.Builder.CDs_LongLong;

/**
 * Representation of an Ecstasy type in Java.
 */
public class JitTypeDesc {

    public JitTypeDesc(TypeConstant type, JitFlavor flavor, ClassDesc cd) {
        this.type   = type;
        this.flavor = flavor;
        this.cd     = cd;
    }

    public final TypeConstant type;
    public final JitFlavor    flavor;
    public final ClassDesc    cd;

    @Override
    public String toString() {
        return "type="    + type.getValueString()
            + ", cd="     + cd
            + ", flavor=" + flavor;
    }

    /**
     * @return the primitive ClassDesc if the specified type is optimizable to a primitive Java
     *         class; and a corresponding non-primitive ClassDesc otherwise.
     */
    public static ClassDesc getJitClass(TypeSystem ts, TypeConstant type) {
        ClassDesc cd = getJavaPrimitive(type);
        return cd != null
            ? cd
            : type.isSingleUnderlyingClass(true)
                ? type.getJitCCDesc(ts)
                : CD_Object;
    }

    /**
     * @return the primitive ClassDesc if the specified type is optimizable to a primitive Java
     *         class; null otherwise
     */
    public static ClassDesc getJavaPrimitive(TypeConstant type) {
        JavaPrimitive primitive = javaPrimitive(type);
        return primitive == null ? null : primitive.register();
    }

    /**
     * The same carrier as {@link #getJavaPrimitive}, for a type already known to have one.
     * Callers that have checked {@link TypeConstant#isJavaPrimitive} should use this, so they do
     * not have to answer for a null that cannot occur.
     *
     * @param type  a type optimizable to a primitive Java class
     *
     * @return the carrier, never null
     *
     * @throws IllegalArgumentException  if the type has no primitive Java carrier
     */
    public static ClassDesc requireJavaPrimitive(TypeConstant type) {
        ClassDesc cd = getJavaPrimitive(type);
        if (cd == null) {
            throw new IllegalArgumentException("Not a Java primitive type: " + type);
        }
        return cd;
    }

    /**
     * @return the primitive ClassDesc if the specified type is optimizable to a multi-slot
     *         primitive Java class; null otherwise
     */
    public static ClassDesc getNullablePrimitiveClass(TypeConstant type) {
        return type.isNullable()
            ? getJavaPrimitive(type.removeNullable())
            : null;
    }

    /**
     * @return the widening ClassDesc if the specified type needs to be widened; null otherwise
     */
    public static ClassDesc getWidenedClass(TypeSystem ts, TypeConstant type) {
        JitInfo info = type.ensureJitInfo(ts);
        return isWidened(type, info) ? info.jccDesc() : null;
    }

    static boolean isWidened(TypeConstant type, JitInfo info) {
        // annotated types are always widened (rule V.4 at "jit-class-names.txt" spec)
        return !type.isSingleUnderlyingClass(true) || info.jitType().isAnnotated();
    }

    /**
     * @return the descriptor of the underlying XVM primitive's wrapper class if {@code type}
     *         is a nullable XVM primitive, or {@code null} otherwise
     */
    public static ClassDesc getNullableXvmPrimitiveClass(TypeConstant type) {
        return type.isNullable()
                ? getXvmPrimitiveClass(type.removeNullable())
                : null;
    }

    /**
     * @return the wrapper class descriptor if {@code type} is a non-nullable XVM primitive,
     *         or {@code null} otherwise
     */
    public static ClassDesc getXvmPrimitiveClass(TypeConstant type) {
        XvmPrimitive primitive = xvmPrimitive(type);
        return primitive == null ? null : primitive.wrapper();
    }

    /**
     * Count the values in the unboxed representation returned by {@link #getXvmPrimitiveClasses}.
     * Each {@code long} or {@code double} counts as one value.
     *
     * @param type  a Java or XVM primitive type, possibly nullable
     *
     * @return the number of values, excluding any null indicator
     *
     * @throws IllegalArgumentException  if the underlying type is neither a Java nor an XVM primitive
     */
    public static int getXvmPrimitiveSlotCount(TypeConstant type) {
        return getXvmPrimitiveClasses(type).length;
    }

    /**
     * Get the Java primitive descriptors for an unboxed value in an optimized signature.
     * For example, {@code Date} uses one {@code int} and {@code Int128} uses two {@code long}s.
     *
     * @param type  a Java or XVM primitive type, possibly nullable
     *
     * @return the descriptors in signature order, excluding any null indicator. The array
     *         may be shared and must be treated as read-only.
     *
     * @throws IllegalArgumentException  if the underlying type is neither a Java nor an XVM primitive
     */
    public static ClassDesc[] getXvmPrimitiveClasses(TypeConstant type) {
        TypeConstant baseType  = type.removeNullable();
        XvmPrimitive primitive = xvmPrimitive(baseType);
        if (primitive != null) {
            return primitive.slots();
        }

        ClassDesc cd = getJavaPrimitive(baseType);
        if (cd != null) {
            return new ClassDesc[]{cd};
        }
        throw new IllegalArgumentException("Unsupported primitive: " + baseType);
    }

    /**
     * @return the ClassDesc to use for a primitive field if the specified type is optimizable to a
     *         single Java primitive ClassDesc; null otherwise
     */
    public static ClassDesc getPrimitiveFieldClass(TypeConstant type) {
        JavaPrimitive primitive = javaPrimitive(type.removeNullable());
        return primitive == null ? null : primitive.field();
    }

    /**
     * The same carrier as {@link #getPrimitiveFieldClass}, for a type already known to have one.
     * Callers that have checked {@link TypeConstant#isJavaPrimitive} should use this, so they do
     * not have to answer for a null that cannot occur.
     *
     * @param type  a type with a Java primitive carrier; a nullable form is accepted
     *
     * @return the carrier, never null
     *
     * @throws IllegalArgumentException  if the type has no Java primitive carrier
     */
    public static ClassDesc requirePrimitiveFieldClass(TypeConstant type) {
        ClassDesc cd = getPrimitiveFieldClass(type);
        if (cd == null) {
            throw new IllegalArgumentException("Not a Java primitive type: " + type);
        }
        return cd;
    }

    /**
     * Compute the ClassDesc to use for a property's backing field.
     *
     * <p>A Java primitive is the only flavor whose field carrier can differ from the carrier the
     * same value has in a register (on the Java stack, in a local slot or in a method signature).
     * The JVM has no sub-int computational type, so a register holds {@code Bit}, {@code Nibble},
     * {@code Byte}, {@code Int8}, {@code UInt8}, {@code Int16}, {@code UInt16}, {@code Float8e4}
     * and {@code Float8e5} as an {@code int}, while the field declares the narrow carrier
     * ({@code boolean}, {@code byte} or {@code short}) that {@link #getPrimitiveFieldClass}
     * returns, to reduce the memory footprint. Every other flavor uses the very same ClassDesc in
     * both places.
     *
     * <p>Note: {@link #getPrimitiveFieldClass} strips the Nullable part and returns the carrier
     * of the "base" field.
     *
     * @param type    the property type; a nullable form is accepted
     * @param cdSlot  the register carrier, used for any type without a narrower field carrier
     *
     * @return the field carrier for a Java primitive type, {@code cdSlot} otherwise
     */
    public static ClassDesc getFieldClass(TypeConstant type, ClassDesc cdSlot) {
        ClassDesc fieldCD = getPrimitiveFieldClass(type);
        return fieldCD == null ? cdSlot : fieldCD;
    }

    private static JavaPrimitive javaPrimitive(TypeConstant type) {
        TypeConstant base = primitiveType(type);
        return base == null ? null : base.getConstantPool().getJitPrimitives().javaTypes.get(base);
    }

    private static XvmPrimitive xvmPrimitive(TypeConstant type) {
        TypeConstant base = primitiveType(type);
        return base == null ? null : base.getConstantPool().getJitPrimitives().xvmTypes.get(base);
    }

    private static TypeConstant primitiveType(TypeConstant type) {
        if (type.isSingleUnderlyingClass(false) &&
                type.getSingleUnderlyingClass(false) instanceof ClassConstant id &&
                id.getModuleConstant().isEcstasyModule()) {
            // True and False use the representation of Boolean
            TypeConstant base = id.getType();
            return base.isEnumValue() ? id.getParentConstant().getType() : base;
        }
        return null;
    }

    /**
     * Primitive types and their JVM representations for one constant pool.
     */
    public static final class JitPrimitives {
        private final Map<TypeConstant, JavaPrimitive> javaTypes;
        private final Map<TypeConstant, XvmPrimitive>  xvmTypes;
        private final List<TypeConstant>               nonNullable;
        private final Set<TypeConstant>                all;

        public JitPrimitives(ConstantPool pool) {
            javaTypes = Map.ofEntries(
                    entry(pool.typeBit(),      new JavaPrimitive(CD_int,     CD_boolean)),
                    entry(pool.typeNibble(),   new JavaPrimitive(CD_int,     CD_byte)),
                    entry(pool.typeBoolean(),  new JavaPrimitive(CD_boolean, CD_boolean)),
                    entry(pool.typeChar(),     new JavaPrimitive(CD_int,     CD_int)),
                    entry(pool.typeInt8(),     new JavaPrimitive(CD_int,     CD_byte)),
                    entry(pool.typeInt16(),    new JavaPrimitive(CD_int,     CD_short)),
                    entry(pool.typeInt32(),    new JavaPrimitive(CD_int,     CD_int)),
                    entry(pool.typeInt64(),    new JavaPrimitive(CD_long,    CD_long)),
                    entry(pool.typeUInt8(),    new JavaPrimitive(CD_int,     CD_byte)),
                    entry(pool.typeUInt16(),   new JavaPrimitive(CD_int,     CD_short)),
                    entry(pool.typeUInt32(),   new JavaPrimitive(CD_int,     CD_int)),
                    entry(pool.typeUInt64(),   new JavaPrimitive(CD_long,    CD_long)),
                    entry(pool.typeFloat8e4(), new JavaPrimitive(CD_int,     CD_byte)),
                    entry(pool.typeFloat8e5(), new JavaPrimitive(CD_int,     CD_byte)),
                    entry(pool.typeBFloat16(), new JavaPrimitive(CD_float,   CD_float)),
                    entry(pool.typeFloat16(),  new JavaPrimitive(CD_float,   CD_float)),
                    entry(pool.typeFloat32(),  new JavaPrimitive(CD_float,   CD_float)),
                    entry(pool.typeFloat64(),  new JavaPrimitive(CD_double,  CD_double)));

            xvmTypes = Map.ofEntries(
                    entry(pool.typeInt128(),   new XvmPrimitive(CD_Int128,   CDs_LongLong)),
                    entry(pool.typeUInt128(),  new XvmPrimitive(CD_UInt128,  CDs_LongLong)),
                    entry(pool.typeDec32(),    new XvmPrimitive(CD_Dec32,    CDs_Int)),
                    entry(pool.typeDec64(),    new XvmPrimitive(CD_Dec64,    CDs_Long)),
                    entry(pool.typeDec128(),   new XvmPrimitive(CD_Dec128,   CDs_LongLong)),
                    entry(pool.typeDate(),     new XvmPrimitive(CD_Date,     CDs_Int)),
                    entry(pool.typeDuration(), new XvmPrimitive(CD_Duration, CDs_LongLong)));

            nonNullable = Stream.concat(javaTypes.keySet().stream(), xvmTypes.keySet().stream())
                    .sorted().toList();
            all = nonNullable.stream()
                    .flatMap(type -> Stream.of(type, type.ensureNullable()))
                    .collect(Collectors.toUnmodifiableSet());
        }

        /**
         * @return the non-nullable JIT primitive types in natural order
         */
        public List<TypeConstant> nonNullable() {
            return nonNullable;
        }

        /**
         * @return the set of JIT primitive types, and their nullable forms, for this pool
         */
        public Set<TypeConstant> all() {
            return all;
        }
    }

    /**
     * The JVM representations of a Java primitive in registers and fields.
     */
    private record JavaPrimitive(ClassDesc register, ClassDesc field) {}

    /**
     * The wrapper class and unboxed JVM slots of an XVM primitive.
     */
    private record XvmPrimitive(ClassDesc wrapper, ClassDesc[] slots) {}
}
