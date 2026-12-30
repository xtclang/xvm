package org.xvm.javajit;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;

import java.lang.classfile.ClassFile;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.lang.invoke.MethodHandles;

import org.junit.jupiter.api.Test;

import org.xvm.api.XdkModules;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants;
import org.xvm.asm.FileStructure;

import org.xvm.asm.constants.Float8e4Constant;
import org.xvm.asm.constants.Float8e5Constant;
import org.xvm.asm.constants.TypeConstant;

import static java.lang.constant.ConstantDescs.CD_byte;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class JitTypeDescTest {
    @Test
    public void fp8RegistersUseIntsAndFieldsUseBytes() {
        ConstantPool pool = XdkModules.repository().loadModule(Constants.ECSTASY_MODULE)
                .getConstantPool();

        for (TypeConstant type : new TypeConstant[] {pool.typeFloat8e4(), pool.typeFloat8e5()}) {
            String name = type.getValueString();
            assertEquals(CD_int, JitTypeDesc.requireJavaPrimitive(type), name);
            assertEquals(CD_byte, JitTypeDesc.requirePrimitiveFieldClass(type), name);
            assertArrayEquals(new ClassDesc[] {CD_int}, JitTypeDesc.getXvmPrimitiveClasses(type),
                    name);
        }

        TypeConstant uint8 = pool.typeUInt8();
        assertEquals(CD_int, JitTypeDesc.requireJavaPrimitive(uint8));
        assertEquals(CD_byte, JitTypeDesc.requirePrimitiveFieldClass(uint8));
    }

    @Test
    public void fp8BridgeDescriptorsUseInts() {
        assertEquals("(II)I", Builder.MD_FP8Binary.descriptorString());
        assertEquals("(I)Z", Builder.MD_FP8Predicate.descriptorString());
        assertEquals(MethodTypeDesc.of(Builder.CD_Float8e4, CD_int), Builder.MD_Float8e4_box);
        assertEquals(MethodTypeDesc.of(Builder.CD_Float8e5, CD_int), Builder.MD_Float8e5_box);
    }

    @Test
    public void fp8FieldLoadsPreserveAllEncodings() throws ReflectiveOperationException {
        ConstantPool pool = XdkModules.repository().loadModule(Constants.ECSTASY_MODULE)
                .getConstantPool();
        ClassDesc cd = ClassDesc.of("org.xvm.javajit.Fp8Field");
        MethodTypeDesc md = MethodTypeDesc.of(CD_int, CD_int);
        for (TypeConstant type : new TypeConstant[] {pool.typeFloat8e4(), pool.typeFloat8e5()}) {
            ClassDesc field = JitTypeDesc.requirePrimitiveFieldClass(type);
            byte[] bytes = ClassFile.of().build(cd, cb -> {
                cb.withField("value", field, ClassFile.ACC_STATIC);
                cb.withMethodBody("roundTrip", md, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        code -> {
                            code.iload(0)
                                .putstatic(cd, "value", field)
                                .getstatic(cd, "value", field);
                            Builder.normalizePrimitiveField(code, type).ireturn();
                        });
            });

            Class<?> holder = MethodHandles.lookup().defineHiddenClass(bytes, true).lookupClass();
            var roundTrip = holder.getMethod("roundTrip", int.class);
            for (int i = 0; i < 256; ++i) {
                assertEquals(i, roundTrip.invoke(null, i), type.getValueString());
            }
        }
    }

    @Test
    public void fp8ConstantLoadsPreserveAllEncodings()
            throws IOException, ReflectiveOperationException {
        ConstantPool pool = new FileStructure("test").getConstantPool();
        Constant[] constants = new Constant[512];
        for (int i = 0; i < 256; ++i) {
            // deserialization can supply NaN payloads that a Java float round trip would lose
            byte[] bits = {(byte) i, (byte) i};
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bits));
            constants[i] = new Float8e4Constant(pool, Constant.Format.Float8e4, in);
            constants[i + 256] = new Float8e5Constant(pool, Constant.Format.Float8e5, in);
        }

        // store each stack value as an int so a narrowing store cannot hide a sign error
        Builder builder = new Builder(null, null) {};
        ClassDesc cd = ClassDesc.of("org.xvm.javajit.Fp8Constants");
        MethodTypeDesc md = MethodTypeDesc.of(CD_void, CD_int.arrayType());
        byte[] bytes = ClassFile.of().build(cd, cb -> cb.withMethodBody("load", md,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                    for (int i = 0; i < constants.length; ++i) {
                        code.aload(0).loadConstant(i);
                        assertEquals(CD_int, builder.loadConstant(code, constants[i]).cd());
                        code.iastore();
                    }
                    code.return_();
                }));

        Class<?> loader = MethodHandles.lookup().defineHiddenClass(bytes, true).lookupClass();
        int[] actual = new int[constants.length];
        loader.getMethod("load", int[].class).invoke(null, actual);
        for (int i = 0; i < actual.length; ++i) {
            assertEquals(i & 0xFF, actual[i], constants[i].getFormat().name());
        }
    }
}
