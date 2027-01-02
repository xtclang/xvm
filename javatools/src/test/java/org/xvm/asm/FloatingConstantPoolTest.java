package org.xvm.asm;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import java.math.BigDecimal;

import java.util.List;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import org.xvm.api.XdkModules;

import org.xvm.asm.constants.BFloat16Constant;
import org.xvm.asm.constants.DecimalConstant;
import org.xvm.asm.constants.Float128Constant;
import org.xvm.asm.constants.Float16Constant;
import org.xvm.asm.constants.Float8e4Constant;
import org.xvm.asm.constants.Float8e5Constant;
import org.xvm.asm.constants.LiteralConstant;
import org.xvm.asm.constants.ValueConstant;

import org.xvm.compiler.Token;

import org.xvm.type.Decimal;
import org.xvm.type.Decimal128;
import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;
import org.xvm.type.DecimalN;

import org.xvm.util.PackedInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A constant must have its serialized identity before it is interned in a pool.
 */
public class FloatingConstantPoolTest {
    @Test
    public void narrowFormatsInternValuesAfterRounding() throws IOException {
        for (var factory : NARROW_FORMATS) {
            FileStructure file = new FileStructure("test");
            ConstantPool pool = file.getConstantPool();
            ValueConstant one = factory.apply(pool, 1.0f);

            assertSame(one, factory.apply(pool, 1.0001f));
            assertSame(factory.apply(pool, -1.0f), factory.apply(pool, -1.0001f));
            assertNotEquals(factory.apply(pool, 0.0f), factory.apply(pool, -0.0f));
            assertStablePool(file);
        }
    }

    @Test
    public void bfloat16RegressionValuesRemainInternedAfterReading() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool pool = file.getConstantPool();

        assertSame(pool.ensureBFloat16Constant(-1.578125f),
                pool.ensureBFloat16Constant(-1.5748398f));
        assertSame(pool.ensureBFloat16Constant(1.0f),
                pool.ensureBFloat16Constant(1.00390625f));
        assertStablePool(file);
    }

    @Test
    public void floatingConstantsSurviveWriteReadAndFurtherRegistration() throws IOException {
        for (var factory : FLOAT_FORMATS) {
            FileStructure file = new FileStructure("test");
            ConstantPool pool = file.getConstantPool();
            for (float value : new float[] {0.0f, -0.0f, 1.0f, -1.0f, 1.0001f,
                    Float.MIN_VALUE, -Float.MIN_VALUE, Float.POSITIVE_INFINITY,
                    Float.NEGATIVE_INFINITY, Float.NaN}) {
                factory.apply(pool, value);
            }
            assertStablePool(file);
        }
    }

    @Test
    public void signedFp8NaNsKeepDistinctEncodedIdentities() throws IOException {
        for (var factory : NARROW_FORMATS.subList(0, 2)) {
            FileStructure file = new FileStructure("test");
            ConstantPool pool = file.getConstantPool();
            ValueConstant positive = factory.apply(pool, Float.NaN);
            ValueConstant negative = factory.apply(pool, Float.intBitsToFloat(0xFFC00000));

            assertNotEquals(positive, negative);
            assertSame(positive, factory.apply(pool, Float.NaN));
            assertSame(negative, factory.apply(pool, Float.intBitsToFloat(0xFFC00000)));
            assertStablePool(file);
        }
    }

    @Test
    public void fp8ConstantsPreserveEveryEncoding() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool  pool = file.getConstantPool();

        for (int bits = 0; bits < 256; ++bits) {
            byte[] bytes = {(byte) bits, (byte) bits};
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            assertEquals(bits, pool.register(
                    new Float8e4Constant(pool, Constant.Format.Float8e4, in)).getBits());
            assertEquals(bits, pool.register(
                    new Float8e5Constant(pool, Constant.Format.Float8e5, in)).getBits());
        }
        assertStablePool(file);
    }

    @Test
    public void fp16NaNsKeepTheirEncodedIdentity() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool  pool = file.getConstantPool();

        // widening to a Java float can change the NaN bit pattern
        for (int bits : new int[] {0x7C01, 0x7E01, 0x7E02, 0xFC01}) {
            Float16Constant half = pool.register(new Float16Constant(pool, (short) bits));
            assertEquals((short) bits, half.getBits());
        }
        for (int bits : new int[] {0x7F81, 0x7FC1, 0x7FC2, 0xFF81}) {
            BFloat16Constant brain = pool.register(new BFloat16Constant(pool, (short) bits));
            assertEquals((short) bits, brain.getBits());
        }
        assertStablePool(file);
    }

    @Test
    public void decimalCoefficientsWithCollidingHashesStayDistinct() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool pool = file.getConstantPool();
        Decimal128 one = Decimal128.POS_ONE;
        Decimal128 twoTo32 = new Decimal128(one.getHighBits(), 1L << 32);

        assertNotEquals(one, twoTo32);
        assertNotEquals(pool.ensureDecConstant(one), pool.ensureDecConstant(twoTo32));
        assertEquals(twoTo32, decimal(pool, "4294967296"));
        assertStablePool(file);
    }

    @Test
    public void decimalConstantsStoreBidBits() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool  pool = file.getConstantPool();

        for (Decimal value : List.of(Decimal32.POS_ONE, Decimal64.POS_ONE, Decimal128.POS_ONE)) {
            assertBidBytes(pool.ensureDecConstant(value), value.toByteArray());
        }
        for (int width : new int[] {32, 64, 128, 256}) {
            byte[] bits = DecimalN.parse("-123.45", width).toByteArray();
            assertBidBytes(pool.ensureDecNConstant(bits), bits);
        }
        assertStablePool(file);
    }

    private static void assertBidBytes(Constant constant, byte[] bits) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        constant.assemble(new DataOutputStream(bytes));
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(constant.getFormat().ordinal(), in.readUnsignedByte());
        if (constant.getFormat() == Constant.Format.DecN) {
            assertEquals(Integer.numberOfTrailingZeros(bits.length), in.readUnsignedByte());
        }
        assertArrayEquals(bits, in.readAllBytes());
    }

    @Test
    public void otherNumericRepresentationsKeepTheirSerializedIdentity() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool pool = file.getConstantPool();
        for (String text : List.of("0", "1", "-1", "1.23456789012345678901234567890123456789")) {
            BigDecimal value = new BigDecimal(text);
            pool.ensureDecConstant(new Decimal32(value));
            pool.ensureDecConstant(new Decimal64(value));
            pool.ensureDecConstant(new Decimal128(value));
        }
        for (Constant.Format format : List.of(Constant.Format.Int8, Constant.Format.UInt8,
                Constant.Format.Bit, Constant.Format.Nibble)) {
            pool.ensureByteConstant(format, 0);
            pool.ensureByteConstant(format, 1);
        }
        for (Constant.Format format : List.of(Constant.Format.Int16, Constant.Format.UInt16,
                Constant.Format.Int32, Constant.Format.UInt32, Constant.Format.Int64,
                Constant.Format.UInt64, Constant.Format.Int128, Constant.Format.UInt128,
                Constant.Format.IntN, Constant.Format.UIntN)) {
            pool.ensureIntConstant(PackedInteger.ZERO, format);
            pool.ensureIntConstant(PackedInteger.valueOf(12345), format);
        }
        pool.ensureFloat128Constant(0, 0);
        for (int length : new int[] {4, 8, 16, 32, 64}) {
            pool.ensureFloatNConstant(new byte[length]);
            pool.ensureDecNConstant(new byte[length]);
        }
        assertStablePool(file);
    }

    @Test
    public void comparingLiteralsDoesNotRoundSubsequentConversions() {
        ConstantPool pool = XdkModules.repository().loadModule(Constants.ECSTASY_MODULE)
                .getConstantPool();
        String text = "0x1.00000000000001p0";
        LiteralConstant n = pool.ensureLiteralConstant(Constant.Format.FPLiteral, text);
        LiteralConstant one = pool.ensureLiteralConstant(Constant.Format.FPLiteral, "1.0");
        LiteralConstant hex = pool.ensureLiteralConstant(Constant.Format.FPLiteral, "0x1.0p0");
        Float128Constant before = quad(pool, text);

        assertEquals(1L << 56, before.getLowBits());
        Constant equal = n.apply(Token.Id.COMP_EQ, one);
        assertSame(before, quad(pool, text));
        assertSame(pool.valFalse(), equal);
        assertSame(pool.valGreater(), n.apply(Token.Id.COMP_ORD, hex));
    }

    @Test
    public void floatingExponentsHaveTheirOwnRadix() {
        ConstantPool pool = new FileStructure("test").getConstantPool();
        assertSame(quad(pool, "125"), quad(pool, "1.25e0x2"));
        assertSame(quad(pool, "125"), quad(pool, "1.25e+0o2"));
        assertEquals(decimal(pool, "0.0125"), decimal(pool, "1.25e-0b10"));
        assertSame(quad(pool, "8"), quad(pool, "0x1p0b11"));
        assertEquals(0.0, pool.ensureLiteralConstant(Constant.Format.FPLiteral, "0x1p-65536")
                .getDouble());
        assertEquals(-0.0f, pool.ensureLiteralConstant(Constant.Format.FPLiteral, "-1p-65536")
                .getFloat());
        assertThrows(NumberFormatException.class, () -> quad(pool, "1.0e0b2"));
        assertThrows(ArithmeticException.class, () -> quad(pool, "1.0e0x1_0001"));
    }

    @Test
    public void floatingLiteralArithmeticPreservesPrecisionAndSign() {
        ConstantPool pool = new FileStructure("test").getConstantPool();
        LiteralConstant n = pool.ensureLiteralConstant(Constant.Format.FPLiteral,
                "0x1.00000000000001p0");
        LiteralConstant one = pool.ensureLiteralConstant(Constant.Format.FPLiteral, "0x1.0p0");
        LiteralConstant delta = (LiteralConstant) n.apply(Token.Id.SUB, one);
        assertSame(quad(pool, "0x1p-56"), delta.toFloat128Constant());
        assertSame(n.toFloat128Constant(),
                ((LiteralConstant) one.apply(Token.Id.ADD, delta)).toFloat128Constant());

        LiteralConstant zero = pool.ensureLiteralConstant(Constant.Format.FPLiteral, "-0.0");
        LiteralConstant kilo = pool.ensureLiteralConstant(Constant.Format.IntLiteral, "1Ki");
        assertSame(quad(pool, "-0.0"),
                ((LiteralConstant) kilo.apply(Token.Id.MUL, zero)).toFloat128Constant());
        assertSame(quad(pool, "0x1p-10"),
                ((LiteralConstant) one.apply(Token.Id.DIV, kilo)).toFloat128Constant());

        LiteralConstant three = pool.ensureLiteralConstant(Constant.Format.IntLiteral, "3");
        LiteralConstant third = (LiteralConstant) one.apply(Token.Id.DIV, three);
        assertEquals("0.3333333333333333", third.getValue());

        LiteralConstant infinity = (LiteralConstant) one.apply(Token.Id.DIV, zero);
        LiteralConstant nan = (LiteralConstant) zero.apply(Token.Id.DIV, zero);
        assertEquals(0xFFFF_0000_0000_0000L, infinity.toFloat128Constant().getHighBits());
        assertEquals(Decimal128.NEG_INFINITY, infinity.getDecimal(Constant.Format.Dec128));
        assertEquals(0x7FFF_8000_0000_0000L, nan.toFloat128Constant().getHighBits());
    }

    @Test
    public void binary128WordsAreHighFirst() throws IOException {
        ConstantPool pool = new FileStructure("test").getConstantPool();
        long high = 0xBFFF_0123_4567_89ABL;
        long low  = 0xCDEF_0000_0000_0001L;
        Float128Constant value = pool.ensureFloat128Constant(high, low);
        long[] words = value.getValue();
        assertArrayEquals(new long[] {high, low}, words);
        words[0] = words[1] = 0;
        assertEquals(high, value.getHighBits());
        assertEquals(low, value.getLowBits());
        assertSame(value, pool.ensureFloat128Constant(high, low));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ((Constant) value).assemble(new DataOutputStream(bytes));
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(Constant.Format.Float128.ordinal(), in.readUnsignedByte());
        assertEquals(high, in.readLong());
        assertEquals(low, in.readLong());
        assertEquals(-1, in.read());
    }

    @Test
    public void binary128LiteralsAndRounding() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool pool = file.getConstantPool();
        Float128Constant one = quad(pool, "1");
        assertSame(one, quad(pool, "0x1.0000_0000_0000_0000_0000_0000_0000_8p0"));
        Float128Constant next = quad(pool, "0x1.0000_0000_0000_0000_0000_0000_0001p0");
        assertSame(next, quad(pool, "0x1.0000_0000_0000_0000_0000_0000_0000_81p0"));
        assertSame(next, one.add(quad(pool, "0x1p-112")));
        assertSame(next, quad(pool, next.getValueString()));
        assertEquals(0x3FFF_0000_0000_0000L, next.getHighBits());
        assertEquals(1, next.getLowBits());

        assertEquals(Long.MIN_VALUE, quad(pool, "-0.0").getHighBits());
        assertEquals(0, quad(pool, "0x1p-16495").getLowBits());
        assertEquals(1, quad(pool, "0x1.1p-16495").getLowBits());
        assertEquals(0x7FFE_FFFF_FFFF_FFFFL,
                quad(pool, "0x1.FFFF_FFFF_FFFF_FFFF_FFFF_FFFF_FFFFp16383").getHighBits());
        assertEquals(0x7FFF_0000_0000_0000L, quad(pool, "0x1p16384").getHighBits());
        assertStablePool(file);
    }

    private static Float128Constant quad(ConstantPool pool, String text) {
        return (Float128Constant) pool.ensureLiteralConstant(Constant.Format.Float128, text, null);
    }

    @Test
    public void decimal128LiteralsAndRounding() throws IOException {
        FileStructure file = new FileStructure("test");
        ConstantPool pool = file.getConstantPool();
        assertEquals(Decimal128.NEG_ZERO, decimal(pool, "-0.0"));
        assertEquals(Decimal128.POS_ZERO, decimal(pool, "0.5e-6176"));
        assertEquals(new Decimal128(0, 1), decimal(pool, "0.51e-6176"));
        assertEquals(6111, decimal(pool, "1e6144").getExponent());
        assertEquals(decimal(pool, "3"), decimal(pool, "0x1.8p1"));
        assertEquals(decimal(pool, "1.234567890123456789012345678901234"),
                decimal(pool, "1.2345678901234567890123456789012345"));
        assertEquals(decimal(pool, "1.234567890123456789012345678901236"),
                decimal(pool, "1.2345678901234567890123456789012355"));
        assertThrows(ArithmeticException.class, () -> decimal(pool, "1e6145"));
        assertStablePool(file);
    }

    private static Decimal128 decimal(ConstantPool pool, String text) {
        DecimalConstant c = (DecimalConstant) pool.ensureLiteralConstant(
                Constant.Format.Dec128, text, null);
        return (Decimal128) c.getValue();
    }

    private static void assertStablePool(FileStructure file) throws IOException {
        // Retain these constants even though the synthetic module has no code referencing them.
        file.reregisterConstants(false);
        var expected = List.of(file.getConstantPool().getConstants());
        var bytes = new ByteArrayOutputStream();
        file.assemble(new DataOutputStream(bytes));
        ConstantPool reread = new FileStructure(new ByteArrayInputStream(bytes.toByteArray()))
                .getConstantPool();

        assertEquals(expected, List.of(reread.getConstants()));
        // Reading alone does not build the lookup tables; the JIT registers additional constants.
        assertDoesNotThrow(() -> reread.ensureStringConstant("after reading"));
        for (Constant constant : expected) {
            Constant registered = assertDoesNotThrow(() -> reread.register(constant));
            assertEquals(constant.getPosition(), registered.getPosition());
        }
    }

    private static final List<BiFunction<ConstantPool, Float, ValueConstant>> NARROW_FORMATS =
            List.of(ConstantPool::ensureFloat8e4Constant, ConstantPool::ensureFloat8e5Constant,
                    ConstantPool::ensureFloat16Constant, ConstantPool::ensureBFloat16Constant);

    private static final List<BiFunction<ConstantPool, Float, ValueConstant>> FLOAT_FORMATS =
            List.of(ConstantPool::ensureFloat8e4Constant, ConstantPool::ensureFloat8e5Constant,
                    ConstantPool::ensureFloat16Constant, ConstantPool::ensureBFloat16Constant,
                    ConstantPool::ensureFloat32Constant,
                    (pool, value) -> pool.ensureFloat64Constant(value));
}
