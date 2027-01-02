package org.xvm.type;

import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DecimalEncodingTest {
    @Test
    void interchangeVectors() {
        check32(0x3280_0001, 0x2250_0001);
        check32(0xB180_007B, 0xA230_00A3);
        check32(0x77F8_967F, 0x77F3_FCFF);
        check32(0xB280_0000, 0xA250_0000);
        check32(0xFC00_007B, 0xFC00_00A3);
        check32(0x7800_0000, 0x7800_0000);

        check64(0x31C0_0000_0000_0001L, 0x2238_0000_0000_0001L);
        check64(0x77FB_86F2_6FC0_FFFFL, 0x77FC_FF3F_CFF3_FCFFL);
        check64(0xB1C0_0000_0000_0000L, 0xA238_0000_0000_0000L);
        check64(0x7C00_0000_0000_03E7L, 0x7C00_0000_0000_00FFL);
        check64(0xF800_0000_0000_0000L, 0xF800_0000_0000_0000L);

        check128(0x3040_0000_0000_0000L, 1, 0x2208_0000_0000_0000L, 1);
        check128(0xB040_0000_0000_0000L, 0, 0xA208_0000_0000_0000L, 0);
        check128(0x5FFF_ED09_BEAD_87C0L, 0x378D_8E63_FFFF_FFFFL,
                0x77FF_CFF3_FCFF_3FCFL, 0xF3FC_FF3F_CFF3_FCFFL);
        // the declet for 123 straddles the two DPD words
        check128(0x3040_0000_0000_0006L, 0xAAF7_C851_6D0C_0000L,
                0x2208_0000_0000_000AL, 0x3000_0000_0000_0000L);
        check128(0xFC00_0000_0000_0006L, 0xAAF7_C851_6D0C_0000L,
                0xFC00_0000_0000_000AL, 0x3000_0000_0000_0000L);
    }

    private static void check32(int bid, int dpd) {
        assertEquals(dpd, Number.convD32toDPD(bid));
        assertEquals(bid, Number.convDPDtoD32(dpd));
    }

    private static void check64(long bid, long dpd) {
        assertEquals(dpd, Number.convD64toDPD(bid));
        assertEquals(bid, Number.convDPDtoD64(dpd));
        assertArrayEquals(new long[] {dpd}, Number.convDNtoDPD(new long[] {bid}));
        assertArrayEquals(new long[] {bid}, Number.convDPDtoDN(new long[] {dpd}));
    }

    private static void check128(long hi, long lo, long dpdHi, long dpdLo) {
        Decimal128.Result out = new Decimal128.Result();
        assertEquals(dpdLo, Number.convD128toDPD(lo, hi, out));
        assertEquals(dpdHi, out.getHigh());
        assertEquals(lo, Number.convDPDtoD128(dpdLo, dpdHi, out));
        assertEquals(hi, out.getHigh());
        long[] bid = {hi, lo};
        long[] dpd = {dpdHi, dpdLo};
        assertArrayEquals(dpd, Number.convDNtoDPD(bid));
        assertArrayEquals(bid, Number.convDPDtoDN(dpd));
    }

    @Test
    void finiteRoundTrips() {
        SplittableRandom random = new SplittableRandom(754);
        Decimal128.Result out = new Decimal128.Result();
        for (int i = 0; i < 4096; ++i) {
            boolean negative = random.nextBoolean();
            int x = Decimal32.pack(negative, random.nextInt(10_000_000), random.nextInt(-101, 91));
            check32(x, Number.convD32toDPD(x));
            long y = Decimal64.pack(negative, random.nextLong(10_000_000_000_000_000L),
                    random.nextInt(-398, 370));
            check64(y, Number.convD64toDPD(y));
            long lo = Decimal128.pack(out, negative, random.nextLong(10_000_000_000_000_000L),
                    random.nextLong(1_000_000_000_000_000_000L), random.nextInt(-6176, 6112));
            long hi = out.getHigh();
            long dpdLo = Number.convD128toDPD(lo, hi, out);
            check128(hi, lo, out.getHigh(), dpdLo);
        }
    }

    @Test
    void outOfRangeCoefficientsRetainSignAndQuantum() {
        assertEquals(0xA250_0000, Number.convD32toDPD(0xECB8_9680));
        assertEquals(0xA238_0000_0000_0000L, Number.convD64toDPD(0xEC73_86F2_6FC1_0000L));

        Decimal128.Result out = new Decimal128.Result();
        long hi = 0xB041_ED09_BEAD_87C0L;
        long lo = 0x378D_8E64_0000_0000L;
        assertEquals(0, Number.convD128toDPD(lo, hi, out));
        assertEquals(0xA208_0000_0000_0000L, out.getHigh());
        assertArrayEquals(new long[] {out.getHigh(), 0}, Number.convDNtoDPD(new long[] {hi, lo}));
    }

    @Test
    void adjacentToInfinity() {
        byte[] bits = new byte[32];
        bits[0] = 0x78;
        DecimalN positive = new DecimalN(bits);
        assertArrayEquals(bits, positive.nextDown().nextUp().toByteArray());

        bits[0] = (byte) 0xF8;
        DecimalN negative = new DecimalN(bits);
        assertArrayEquals(bits, negative.nextUp().nextDown().toByteArray());
    }

    @Test
    void variableWidths() {
        SplittableRandom random = new SplittableRandom(754);
        for (int width : new int[] {256, 512, 1024, 2048}) {
            DecimalN n = DecimalN.parse("-123456789.123456789", width);
            long[] bid = n.toLongArray();
            assertEquals(width / 64, bid.length);
            assertEquals(-9, n.getExponent());
            assertEquals("-123456789.123456789", n.toString());
            assertArrayEquals(bid, Number.convDPDtoDN(Number.convDNtoDPD(bid)));

            // vary every exponent word and every declet, including non-canonical declets
            for (int i = 0; i < 32; ++i) {
                long[] dpd = random.longs(width / 64).toArray();
                long[] original = dpd.clone();
                long[] value = Number.convDPDtoDN(dpd);
                assertArrayEquals(original, dpd);
                assertArrayEquals(value, Number.convDPDtoDN(Number.convDNtoDPD(value)));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> Number.convDNtoDPD(new long[3]));
    }
}
