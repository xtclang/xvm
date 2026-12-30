package org.xtclang.ecstasy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.xtclang.ecstasy.collections.Array;
import org.xtclang.ecstasy.collections.Hashable;

import org.xtclang.ecstasy.numbers.*;

import org.xtclang.ecstasy.reflect.Access;
import org.xtclang.ecstasy.reflect.Annotation;
import org.xtclang.ecstasy.reflect.Class;
import org.xtclang.ecstasy.reflect.InvalidType;
import org.xtclang.ecstasy.reflect.nProperty;
import org.xtclang.ecstasy.reflect.nTypeTemplate;
import org.xtclang.ecstasy.reflect.Type;
import org.xtclang.ecstasy.reflect.TypeTemplate;

import org.xtclang.ecstasy.temporal.Duration;
import org.xtclang.ecstasy.temporal.Date;

import org.xtclang.ecstasy.text.Char;
import org.xtclang.ecstasy.text.String;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.PseudoConstant;
import org.xvm.asm.constants.RecursiveTypeConstant;
import org.xvm.asm.constants.RelationalTypeConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.TypeSystem;

import org.xvm.util.ByteHashCollector;

import static org.xvm.javajit.Builder.NEW;

/**
 * All Ecstasy `Type` types must extend this class.
 */
public class nType
        extends nConst
        implements Type {

    private nType(Ctx ctx, TypeConstant type) {
        super(ctx);

        assert !type.containsFormalType(true);

        $dataType = type;
    }

    public final TypeConstant $dataType;

    private Method equalsMethod;
    private Method compareMethod;
    private Method hashCodeMethod;
    private Class  xvmClass;

    /**
     * Context and represented type precede the values in equals, compare and hashCode methods.
     */
    private static final java.lang.Class<?>[] METHOD_PARAMETER_PREFIX = {Ctx.class, nType.class};

    public static final nType[] NO_TYPES = new nType[0];

    public nObject alloc(Ctx ctx) {
        throw Exception.$unsupported(ctx, "Type " + $dataType);
    }

    /**
     * @return  an instance of the {@link Class class of class} for this type
     */
    public Class $xvmClass(Ctx ctx) {
        if (xvmClass == null) {
            xvmClass = Class.$xvmClass(ctx, $dataType);
        }
        return xvmClass;
    }

    /**
     * Resolve a named generic parameter against the represented {@link #$dataType} rather than the
     * {@link #$xvmType}, which {@link #$typeForName} would do.
     *
     * @throws nException wrapping an {@link nXvmError} if the represented type has no formal with
     *         the specified name
     *
     * @see org.xvm.javajit.BuildContext#loadResolvedFormalType
     */
    public nType $dataTypeForName(Ctx ctx, java.lang.String name) {
        TypeConstant type = $dataType.resolveGenericType(name);
        if (type == null) {
            throw Exception.$xvmError(ctx, "Unresolvable formal type \"" + name + "\" in " +
                    $dataType.getValueString(), null);
        }
        return $ensureType(ctx, type);
    }

    @Override public TypeConstant $xvmType(Ctx ctx) {
        return $dataType.getType();
    }

    @Override public boolean $isA(Ctx ctx, nType t) {
        return $dataType.isA(t.$dataType);
    }

    @Override
    public Boolean structConstructor(Ctx ctx, Type OuterType, Object outer) {
        throw Exception.$unsupported(ctx, "Type " + $dataType);
    }

    // ----- state representation ------------------------------------------------------------------

    public nType DataType$get(Ctx ctx) {
        return $typeForName(ctx, "DataType");
    }

    public nType OuterType$get(Ctx ctx) {
        return $typeForName(ctx, "OuterType");
    }

    @Override
    public org.xtclang.ecstasy.reflect.TypeSystem typeSystem$get(Ctx ctx) {
        // TODO
        throw Exception.$unsupported(ctx, "TODO");
    }

    @Override
    public TypeTemplate.Form form$get(Ctx ctx) {
        return $getForm(ctx, $dataType);
    }

    /**
     * @return the {@link TypeTemplate.Form} for the specified type
     */
    private TypeTemplate.Form $getForm(Ctx ctx, TypeConstant type) {
        switch (type.getFormat()) {
            case TerminalType:
                if (!type.isShared(ctx.pool())) {
                    return TypeTemplate.Form.Pure.$INSTANCE;
                }
                if (type.isSingleDefiningConstant()) {
                    return switch (type.getDefiningConstant().getFormat()) {
                        case NativeClass ->
                                TypeTemplate.Form.Pure.$INSTANCE;

                        case Module, Package, Class, ThisClass, ParentClass, ChildClass,
                             IsClass, IsConst, IsEnum, IsModule, IsPackage ->
                                TypeTemplate.Form.Class.$INSTANCE;

                        case Property ->
                               TypeTemplate.Form.FormalProperty.$INSTANCE;

                        case TypeParameter ->
                                TypeTemplate.Form.FormalParameter.$INSTANCE;

                        case FormalTypeChild ->
                                TypeTemplate.Form.FormalChild.$INSTANCE;

                        default ->
                                throw Exception.$illegalState(ctx, "unsupported format: " +
                                        type.getDefiningConstant().getFormat());
                    };
                } else {
                    return TypeTemplate.Form.Typedef.$INSTANCE;
                }

            case ImmutableType:
                return TypeTemplate.Form.Immutable.$INSTANCE;

            case AccessType:
                return TypeTemplate.Form.Access.$INSTANCE;

            case AnnotatedType:
                return TypeTemplate.Form.Annotated.$INSTANCE;

            case ServiceType:
                return TypeTemplate.Form.Service.$INSTANCE;

            case ParameterizedType:
                // the underlying type will be "Class" or "Child"
                return $getForm(ctx, type.getUnderlyingType());

            case TurtleType:
                return TypeTemplate.Form.Sequence.$INSTANCE;

            case VirtualChildType:
                return TypeTemplate.Form.Child.$INSTANCE;

            case InnerChildType:
            case AnonymousClassType:
                return TypeTemplate.Form.Class.$INSTANCE;

            case PropertyClassType:
                return TypeTemplate.Form.Property.$INSTANCE;

            case UnionType:
                return TypeTemplate.Form.Union.$INSTANCE;

            case IntersectionType:
                return TypeTemplate.Form.Intersection.$INSTANCE;

            case DifferenceType:
                return TypeTemplate.Form.Difference.$INSTANCE;

            case RecursiveType:
                return TypeTemplate.Form.Typedef.$INSTANCE;

            case UnresolvedType:
            default:
                throw Exception.$illegalState(ctx, "unsupported type: " + type);
        }
    }

    /**
     * The native implementation of the property
     * {@code @RO Type!<>[] underlyingTypes}.
     */
    public Array underlyingTypes$get(Ctx ctx) {
        // TODO what about foreign types?
        nType[] underlying;
        if ($dataType.isModifyingType()) {
            underlying = new nType[] {$ensureType(ctx, $dataType.getUnderlyingType())};
        } else if ($dataType.isRelationalType()) {
            underlying = new nType[] {
                    $ensureType(ctx, $dataType.getUnderlyingType()),
                    $ensureType(ctx, $dataType.getUnderlyingType2())
            };
        } else if ($dataType.isFormalTypeSequence()) {
            underlying = new nType[] {this}; // turtle type
        } else {
            underlying = NO_TYPES;
        }

        return Array.$makeArray(ctx, ctx.pool().typeType(), underlying);
    }

    /**
     * The native implementation of the property
     * {@code @RO Property<DataType>[] properties}.
     */
    public Array properties$get(Ctx ctx) {
        // TODO what about foreign types?
        var             props = $dataType.ensureTypeInfo().sortedProperties();
        List<nProperty> list  = new ArrayList<>(props.length);

        for (Map.Entry<PropertyConstant, PropertyInfo> entry : props) {
            PropertyConstant idProp = entry.getKey();
            PropertyInfo infoProp = entry.getValue();
            if (!infoProp.isConstant() && idProp.isTopLevel()) {
                list.add(new nProperty(ctx, $dataType, infoProp));
            }
        }
        return Array.$makeArray(ctx, ctx.pool().typeProperty(), list);
    }

    @Override
    public Array constants$get(Ctx ctx) {
        // TODO what about foreign types?
        var             props = $dataType.ensureTypeInfo().sortedProperties();
        List<nProperty> list  = new ArrayList<>(props.length);

        for (Map.Entry<PropertyConstant, PropertyInfo> entry : props) {
            PropertyInfo infoProp = entry.getValue();
            if (infoProp.isConstant()) {
                list.add(new nProperty(ctx, $dataType, infoProp));
            }
        }
        return Array.$makeArray(ctx, ctx.pool().typeProperty(), list);
    }

    public Array methods$get(Ctx ctx) {
        // TODO
        return Array.$makeArray(ctx, ctx.pool().typeMethod());
    }

    public Array functions$get(Ctx ctx)  {
        // TODO
        return Array.$makeArray(ctx, ctx.pool().typeFunction());
    }

    @Override
    public boolean fromClass$p(Ctx ctx) {
        if ($dataType.isExplicitClassIdentity(true)) {
            ctx.o0 = $xvmClass(ctx);
            return true;
        }
        return false;
    }

    @Override
    public boolean fromProperty$p(Ctx ctx) {
        if ($dataType.isSingleDefiningConstant()) {
            Constant constant = $dataType.getDefiningConstant();
            if (constant instanceof PropertyConstant prop) {
                TypeConstant parent = prop.getParentConstant().getType();
                ConstantPool pool   = ctx.pool();
                PropertyInfo info   = pool.ensureAccessTypeConstant(parent, Constants.Access.PRIVATE)
                                          .ensureTypeInfo()
                                          .findProperty(prop, true);
                if (info != null) {
                    ctx.o0 = new nProperty(ctx, parent, info);
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean modifying$p(Ctx ctx) {
        if ($dataType.isModifyingType()) {
            ctx.o0 = $ensureType(ctx, $dataType.getUnderlyingType());
            return true;
        }
        return false;
    }

    @Override
    public boolean relational$p(Ctx ctx) {
        if ($dataType.isRelationalType()) {
            ctx.o0 = $ensureType(ctx, $dataType.getUnderlyingType());
            ctx.o1 = $ensureType(ctx, $dataType.getUnderlyingType2());
            return true;
        }
        return false;
    }

    @Override
    public boolean named$p(Ctx ctx) {
        java.lang.String name = null;
        if ($dataType.isSingleDefiningConstant()) {
            Constant id = $dataType.getDefiningConstant();
            name = switch (id.getFormat()) {
                case Module, Package, Class, NativeClass, Property, TypeParameter, FormalTypeChild,
                     Typedef -> ((IdentityConstant) id).getName();
                case ThisClass, ParentClass, ChildClass ->
                        ((PseudoConstant) id).getDeclarationLevelClass().getName();
                default -> null;
            };
        } else if ($dataType instanceof RecursiveTypeConstant typeRecursive) {
            name = typeRecursive.getTypedef().getName();
        }

        if (name != null) {
            ctx.o0 = String.of(ctx, name);
            return true;
        }
        return false;
    }

    @Override
    public boolean contained$p(Ctx ctx) {
        if ($dataType.isVirtualChild() || $dataType.isAnonymousClass()) {
            ctx.o0 = $ensureType(ctx, $dataType.getParentType());
            return true;
        }
        return false;
    }

    @Override
    public boolean accessSpecified$p(Ctx ctx) {
        if ($dataType.isAccessSpecified()) {
            ctx.o0 = Access.$convert(ctx, $dataType.getAccess());
            return true;
        }
        return false;
    }

    @Override
    public boolean annotated$p(Ctx ctx) {
        if ($dataType.isAnnotated()) {
            ctx.o0 = Annotation.$convert(ctx, $dataType.getAnnotations()[0]);
            return true;
        }
        return false;
    }

    @Override
    public boolean parameterized$p(Ctx ctx) {
        if ($dataType.isParamsSpecified()) {
            List<nType> params = Arrays.stream($dataType.getParamTypesArray())
                                       .map(type -> $ensureType(ctx, type))
                                       .toList();
            ctx.o0 = Array.$makeArray(ctx, ctx.pool().typeType(), params);
            return true;
        }
        return false;
    }

    @Override
    public boolean recursive$get$p(Ctx ctx) {
        return $dataType.containsRecursiveType();
    }

    @Override
    public boolean explicitlyImmutable$get$p(Ctx ctx) {
        return $dataType.isImmutabilitySpecified();
    }

    @Override
    public nType purify(Ctx ctx) {
        // TODO
        throw Exception.$unsupported(ctx, "TODO");
    }

    @Override
    public nTypeTemplate template$get(Ctx ctx) {
        return nTypeTemplate.$create(ctx, $dataType);
    }

    // ----- type operations -----------------------------------------------------------------------

    @Override
    public boolean isA$p(Ctx ctx, nType other) {
        return $dataType.isA(other.$dataType);
    }

    @Override
    public boolean isNullable$p(Ctx ctx) {
        if ($dataType.isNullable()) {
            ctx.o0 = $ensureType(ctx, $dataType.removeNullable());
            return true;
        }
        return false;
    }

    @Override
    public boolean resolveFormalType$p(Ctx ctx, String typeName) {
        TypeConstant typeR = $dataType.resolveGenericType(typeName.toString());
        if (typeR != null) {
            ctx.o0 = $ensureType(ctx, typeR);
            return true;
        }
        return false;
    }

    @Override
    public nType parameterize(Ctx ctx, Array paramTypes) {
        TypeConstant[] types;

        if (paramTypes != null) {
            long count = paramTypes.size$get$p(ctx);
            types = new TypeConstant[(int) count];
            for (long i = 0; i < count; i++) {
                nType paramType = (nType) paramTypes.getElement$p(ctx, i);
                types[(int) i] = paramType.$dataType;
            }
        } else {
            // default paramTypes parameter is empty array
            types = TypeConstant.NO_TYPES;
        }
        return $ensureType(ctx, $dataType.adoptParameters(ctx.pool(), types));
    }

    @Override
    public nType annotate(Ctx ctx, Annotation anno) {
        throw Exception.$unsupported(ctx, "TODO");
    }

    @Override
    public nType add(Ctx ctx, nType other) {
        if ($dataType.isOnlyImmutable()) {
            return ensureImmutable(ctx, other);
        } else if (other.$dataType.isOnlyImmutable()) {
            return ensureImmutable(ctx, this);
        }
        return makeRelationalType(ctx, $dataType, other.$dataType, RelationalOp.Add);
    }

    @Override
    public nType or(Ctx ctx, nType other) {
        return makeRelationalType(ctx, $dataType, other.$dataType, RelationalOp.Or);
    }

    @Override
    public nType and(Ctx ctx, nType other) {
        throw Exception.$unsupported(ctx, "TODO");
    }

    @Override
    public nType sub(Ctx ctx, nType other) {
        return makeRelationalType(ctx, $dataType, other.$dataType, RelationalOp.Sub);
    }

    // ----- operators -----------------------------------------------------------------------------

    /**
     * Native implementation of {@code conditional Hasher<DataType> hashed()}.
     *
     * TODO: this is temporary - it needs to be removed here and naturally generated
     */
    @Override
    public boolean hashed$p(Ctx ctx) {
        ConstantPool pool = ctx.pool();
        if (!$dataType.isA(pool.typeHashable())) {
            return false;
        }
        if (!$dataType.isSingleUnderlyingClass(true)) {
            throw Exception.$unsupported(ctx, "Type.hashed() for " + $dataType.getValueString());
        }
        if ($dataType.findCallable(pool.sigHashCode()) == null ||
                $dataType.findCallable(pool.sigEquals()) == null) {
            return false;
        }

        TypeConstant hasherType = pool.ensureParameterizedTypeConstant(
                pool.ensureEcstasyTypeConstant("collections.NaturalHasher"), $dataType);
        TypeSystem       ts      = ctx.container.typeSystem;
        MethodConstant   ctorId  = hasherType.ensureTypeInfo().findConstructor();
        java.lang.String newName = ctorId.ensureJitMethodName(ts).replace("construct", NEW);
        try {
            // use the generated factory so the hasher implements the correct specialized interface
            java.lang.Class<?> hasherClass = ts.loader.loadClass(hasherType.getJitICName(ts));
            ctx.o0 = hasherClass.getDeclaredMethod(newName, Ctx.class, TypeConstant.class)
                    .invoke(null, ctx, hasherType);
            return true;
        } catch (ReflectiveOperationException e) {
            throw new Exception(ctx).$init(ctx,
                    "Failed to create a natural hasher for " + $dataType.getValueString(), e);
        }
    }

    /**
     * @return nType instance for the specified type
     */
    public static nType $ensureType(Ctx ctx, TypeConstant type) {
        // TODO: cache type -> nType
        return new nType(ctx, type);
    }

    /**
     * Native implementation of: {@code static <CompileType extends Type> Boolean
     * equals(CompileType value1, CompileType value2)}.
     */
    public static boolean equals$p(Ctx ctx, nType CompileType, nType value1, nType value2) {
        return value1.$dataType.equals(value2.$dataType);
    }

    /**
     * "Comparable" interface  support.
     */
    public boolean equals$p(Ctx ctx, Object value1, Object value2) {
        if (value1 == value2) {
            return true;
        }

        if ($dataType.equals(ctx.pool().typeEnum())) {
            // Enum inherits Const.equals(), whose native implementation uses ordinal equality
            return nEnum.equals$p(ctx, this, (nEnum) value1, (nEnum) value2);
        }

        nType type1 = ((nObject) value1).$type(ctx);
        nType type2 = ((nObject) value2).$type(ctx);
        if ($dataType.isJitPrimitive()) {
            if (!type1.$dataType.equals(type2.$dataType)) {
                return false;
            }
            return switch (value1) {
                case Bit n1     -> n1.$value    == ((Bit)     value2).$value;
                case Boolean b1 -> b1.$value    == ((Boolean) value2).$value;
                case Char c1    -> c1.codepoint == ((Char)    value2).codepoint;
                case Nibble n1  -> n1.$value    == ((Nibble)  value2).$value;
                case Int8 n1    -> n1.$value    == ((Int8)    value2).$value;
                case Int16 n1   -> n1.$value    == ((Int16)   value2).$value;
                case Int32 n1   -> n1.$value    == ((Int32)   value2).$value;
                case Int64 n1   -> n1.$value    == ((Int64)   value2).$value;
                case UInt8 n1   -> n1.$value    == ((UInt8)   value2).$value;
                case UInt16 n1  -> n1.$value    == ((UInt16)  value2).$value;
                case UInt32 n1  -> n1.$value    == ((UInt32)  value2).$value;
                case UInt64 n1  -> n1.$value    == ((UInt64)  value2).$value;

                case Int128 n1 -> Int128.$equals(n1.$lowValue, n1.$highValue,
                        ((Int128) value2).$lowValue, ((Int128) value2).$highValue);
                case UInt128 n1 -> UInt128.$equals(n1.$lowValue, n1.$highValue,
                        ((UInt128) value2).$lowValue, ((UInt128) value2).$highValue);

                // TODO verify correctness of FP comparisons w.r.t. zeros, NaNs
                case BFloat16 n1 -> n1.$value == ((BFloat16) value2).$value;
                case Float16  n1 -> n1.$value == ((Float16) value2).$value;
                case Float8e4 n1 -> Float8e4.$compare(n1.$value, ((Float8e4) value2).$value) == 0;
                case Float8e5 n1 -> Float8e5.$compare(n1.$value, ((Float8e5) value2).$value) == 0;
                case Float32  n1 -> Float.compare(n1.$value, ((Float32) value2).$value) == 0;
                case Float64  n1 -> Double.compare(n1.$value, ((Float64) value2).$value) == 0;

                case Dec32  n1 -> Dec32.$equals(n1.$bits, ((Dec32) value2).$bits);
                case Dec64  n1 -> Dec64.$equals(n1.$bits, ((Dec64) value2).$bits);
                case Dec128 n1 -> Dec128.$equals(n1.$lowBits, n1.$highBits,
                        ((Dec128) value2).$lowBits, ((Dec128) value2).$highBits);

                case Date d1 -> Date.$equals(d1.epochDay, ((Date) value2).epochDay);
                case Duration d1 -> Duration.$equals(d1.picoseconds$0, d1.picoseconds$1,
                        ((Duration) value2).picoseconds$0, ((Duration) value2).picoseconds$1);

                default -> throw new UnsupportedOperationException($dataType.getValueString());
            };
        }

        if (equalsMethod == null) {
            equalsMethod = $ensureMethod(ctx, "equals$p", 2);
        }

        try {
            java.lang.Boolean result = (java.lang.Boolean)
                    equalsMethod.invoke($xvmClass(ctx), ctx, this, value1, value2);
            return result.booleanValue();
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw Exception.$unsupported(ctx,
                "Failed to invoke 'equals()` on class " + $dataType.getValueString());
        }
    }

    /**
     * "Orderable" interface  support.
     */
    public Ordered compare(Ctx ctx, Orderable value1, Orderable value2) {
        if (value1 == value2) {
            return Ordered.Equal.$INSTANCE;
        }

        nType type1 = ((nObject) value1).$type(ctx);
        nType type2 = ((nObject) value2).$type(ctx);
        if ($dataType.isJitPrimitive() && type1.$dataType.equals(type2.$dataType)) {
            int result = switch (value1) {
                case Bit n1    -> n1.$value - ((Bit)    value2).$value;
                case Nibble n1 -> n1.$value - ((Nibble) value2).$value;
                case Int8 n1   -> n1.$value - ((Int8)   value2).$value;
                case Int16 n1  -> n1.$value - ((Int16)  value2).$value;
                case Int32 n1  -> n1.$value - ((Int32)  value2).$value;
                case Int64 n1  -> Long.compare(n1.$value, ((Int64)  value2).$value);
                case UInt8 n1  -> n1.$value - ((UInt8)  value2).$value;
                case UInt16 n1 -> n1.$value - ((UInt16) value2).$value;
                case UInt32 n1 -> n1.$value - ((UInt32) value2).$value;
                case UInt64 n1 -> Long.compareUnsigned(n1.$value, ((UInt64) value2).$value);

                case Int128 n1 -> Int128.$compare(n1.$lowValue, n1.$highValue,
                        ((Int128)  value2).$lowValue, ((Int128)  value2).$highValue);
                case UInt128 n1 -> UInt128.$compare(n1.$lowValue, n1.$highValue,
                        ((UInt128) value2).$lowValue, ((UInt128) value2).$highValue);

                // TODO verify correctness of FP comparisons w.r.t. zeros, NaNs
                case BFloat16 n1 -> Float.compare(BFloat16.toFloat32$p(n1.$value, ctx),
                        BFloat16.toFloat32$p(((BFloat16) value2).$value, ctx));
                case Float8e4 n1 -> Float8e4.$compare(n1.$value, ((Float8e4) value2).$value);
                case Float8e5 n1 -> Float8e5.$compare(n1.$value, ((Float8e5) value2).$value);
                case Float16  n1 -> Float.compare(Float16.toFloat32$p(n1.$value, ctx),
                        Float16.toFloat32$p(((Float16) value2).$value, ctx));
                case Float32  n1 -> Float.compare(n1.$value, ((Float32) value2).$value);
                case Float64  n1 -> Double.compare(n1.$value, ((Float64) value2).$value);

                case Dec32  n1 -> Dec32.$compare(n1.$bits, ((Dec32)  value2).$bits);
                case Dec64  n1 -> Dec64.$compare(n1.$bits, ((Dec64)  value2).$bits);
                case Dec128 n1 -> Dec128.$compare(n1.$lowBits, n1.$highBits,
                        ((Dec128) value2).$lowBits, ((Dec128) value2).$highBits);

                case Date d1 -> Date.$compare(d1.epochDay, ((Date) value2).epochDay);

                case Duration d1 -> Duration.$compare(d1.picoseconds$0, d1.picoseconds$1,
                        ((Duration) value2).picoseconds$0, ((Duration) value2).picoseconds$1);

                default -> throw new UnsupportedOperationException($dataType.getValueString());
            };
            return result < 0 ? Ordered.Lesser.$INSTANCE
                    : result > 0 ? Ordered.Greater.$INSTANCE
                    : Ordered.Equal.$INSTANCE;
        }

        if (compareMethod == null) {
            compareMethod = $ensureMethod(ctx, "compare", 2);
        }

        try {
            return (Ordered) compareMethod.invoke($xvmClass(ctx), ctx, this, value1, value2);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw Exception.$unsupported(ctx,
                "Failed to invoke 'compare()` on class " + $dataType.getValueString());
        }
    }

    public long hashCode$p(Ctx ctx, Hashable value) {
        if ($dataType.isJitPrimitive() ) {
            ByteHashCollector collector = ctx.createHashCollector();
            collector = switch (value) {
                case Bit     n1 -> collector.addInt8(n1.$value);
                case Boolean b  -> collector.addInt8(b.$value ? 1 : 0);
                case Char    c  -> collector.addInt32(c.codepoint);
                case Nibble n1  -> collector.addInt8(n1.$value);
                case Int8   n1  -> collector.addInt8(n1.$value);
                case Int16  n1  -> collector.addInt16(n1.$value);
                case Int32  n1  -> collector.addInt32(n1.$value);
                case Int64  n1  -> collector.addLong(n1.$value);
                case UInt8  n1  -> collector.addInt8(n1.$value);
                case UInt16 n1  -> collector.addInt16(n1.$value);
                case UInt32 n1  -> collector.addInt32(n1.$value);
                case UInt64 n1  -> collector.addLong(n1.$value);

                case Int128  n1 -> collector.addLong(n1.$lowValue).addLong(n1.$highValue);
                case UInt128 n1 -> collector.addLong(n1.$lowValue).addLong(n1.$highValue);

                case BFloat16 n1 -> collector.addInt16(n1.$value);
                case Float16  n1 -> collector.addInt16(n1.$value);
                case Float8e4 n1 -> collector.addInt8(Float8e4.$NaN(n1.$value) ? 0x7F : n1.$value);
                case Float8e5 n1 -> collector.addInt8(Float8e5.$NaN(n1.$value) ? 0x7F : n1.$value);
                case Float32  n1 -> collector.addInt32(Float.floatToRawIntBits(n1.$value));
                case Float64  n1 -> collector.addLong(Double.doubleToRawLongBits(n1.$value));

                case DecimalFPNumber n1 -> collector.addInt32(n1.$numericHashCode());

                case Date     d -> collector.addInt32(d.epochDay);
                case Duration d -> collector.addLong(d.picoseconds$0).addLong(d.picoseconds$1);

                default -> throw new UnsupportedOperationException($dataType.getValueString());
            };
            return collector.compute();
        }

        if (hashCodeMethod == null) {
            hashCodeMethod = $ensureMethod(ctx, "hashCode$p", 1);
        }

        try {
            return (long) hashCodeMethod.invoke($xvmClass(ctx), ctx, this, value);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw Exception.$unsupported(ctx,
                    "Failed to invoke 'hashCode$p()` on class " + $dataType.getValueString());
        }

    }

    // ----- JIT helpers ---------------------------------------------------------------------------

    private Method $ensureMethod(Ctx ctx, java.lang.String methodName, int valueCount) {
        TypeSystem         typeSystem = ctx.container.typeSystem;
        java.lang.String   className  = $dataType.getJitCCName(typeSystem);
        java.lang.Class<?> targetClass;
        try {
            targetClass = typeSystem.loader.loadClass(className);
        } catch (ClassNotFoundException e) {
            throw Exception.$unsupported(ctx, "No such class " + className);
        }

        int paramCount   = METHOD_PARAMETER_PREFIX.length + valueCount;
        var paramClasses = Arrays.copyOf(METHOD_PARAMETER_PREFIX, paramCount);

        // native classes can provide the concrete funky implementation directly; walk the target
        // hierarchy to account for an implementation inherited from a native Ecstasy superclass
        java.lang.Class<?> valueClass = targetClass;
        do {
            Arrays.fill(paramClasses, METHOD_PARAMETER_PREFIX.length, paramCount, valueClass);

            try {
                return valueClass.getDeclaredMethod(methodName, paramClasses);
            } catch (NoSuchMethodException ignore) {
                valueClass = valueClass.getSuperclass();
            }
        } while (valueClass != null);

        // fall through to the class-of-class routing method; its value parameters use the funky
        // declaration types rather than the concrete target type represented by paramClasses
        java.lang.Class<?> classOfClass = $xvmClass(ctx).getClass();
        for (Method method : classOfClass.getDeclaredMethods()) {
            if (!method.getName().equals(methodName) ||
                    method.getParameterCount() != paramCount) {
                continue;
            }

            java.lang.Class<?>[] methodParams = method.getParameterTypes();
            boolean              matches      = methodParams[0].equals(Ctx.class) &&
                                                methodParams[1].equals(nType.class);
            for (int i = METHOD_PARAMETER_PREFIX.length; matches && i < methodParams.length; i++) {
                matches = methodParams[i].isAssignableFrom(targetClass);
            }
            if (matches) {
                return method;
            }
        }

        throw Exception.$unsupported(ctx,
            "No method " + methodName + " on class " + $dataType.getValueString());
    }

    private nType ensureImmutable(Ctx ctx, nType type) {
        return type.$dataType.isImmutabilitySpecified()
                ? type
                : $ensureType(ctx, type.$dataType.freeze());
    }

    private nType makeRelationalType(Ctx ctx, TypeConstant type1, TypeConstant type2, RelationalOp op) {

        ConstantPool pool;
        if (type1.isShared(type2.getConstantPool())) {
            pool = type2.getConstantPool();
        } else if (type2.isShared(type1.getConstantPool())) {
            pool = type1.getConstantPool();
        } else {
            throw InvalidType.$create(ctx,"No common TypeSystem for "
                    + type1.getValueString() + " and " + type2.getValueString());
        }

        TypeConstant typeResult = switch (op) {
            case Add -> pool.ensureIntersectionTypeConstant(type1, type2);
            case Sub -> pool.ensureDifferenceTypeConstant(type1, type2);
            case Or -> pool.ensureUnionTypeConstant(type1, type2);
        };

        if (typeResult instanceof RelationalTypeConstant typeRel) {
            typeResult = typeRel.simplify(pool);
        }
        return $ensureType(ctx, typeResult);
    }

    // ----- inner enum: RelationalOp --------------------------------------------------------------

    private enum RelationalOp {
        Add, Sub, Or
    }
}
