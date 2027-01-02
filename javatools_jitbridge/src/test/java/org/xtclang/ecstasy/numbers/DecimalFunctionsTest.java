package org.xtclang.ecstasy.numbers;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The reference values were computed with high-precision arithmetic before decimal rounding.
 */
class DecimalFunctionsTest {
    @Test
    void decimal32Functions() {
        int one  = Dec32.$parse("1");
        int two  = Dec32.$parse("2");
        int half = Dec32.$parse("0.5");

        assertEquals(Dec32.$parse("2.718282"), Dec32.$exp(one));
        assertEquals(Dec32.$parse("0.6931472"), Dec32.$log(two));
        assertEquals(Dec32.$parse("-3"), Dec32.$log2(Dec32.$parse("0.125")));
        assertEquals(Dec32.$parse("0.3010300"), Dec32.$log10(two));
        assertEquals(Dec32.$parse("0.8414710"), Dec32.$sin(one));
        assertEquals(Dec32.$parse("0.5403023"), Dec32.$cos(one));
        assertEquals(Dec32.$parse("1.557408"), Dec32.$tan(one));
        assertEquals(Dec32.$parse("0.5235988"), Dec32.$asin(half));
        assertEquals(Dec32.$parse("1.047198"), Dec32.$acos(half));
        assertEquals(Dec32.$parse("0.7853982"), Dec32.$atan(one));
        assertEquals(Dec32.$parse("1.175201"), Dec32.$sinh(one));
        assertEquals(Dec32.$parse("1.543081"), Dec32.$cosh(one));
        assertEquals(Dec32.$parse("0.7615942"), Dec32.$tanh(one));
        assertEquals(Dec32.$parse("0.8813736"), Dec32.$asinh(one));
        assertEquals(Dec32.$parse("1.316958"), Dec32.$acosh(two));
        assertEquals(Dec32.$parse("0.5493061"), Dec32.$atanh(half));
        assertEquals(Dec32.$parse("57.29578"), Dec32.$rad2deg(one));
        assertEquals(Dec32.$parse("0.01745329"), Dec32.$deg2rad(one));
    }

    @Test
    void decimal32SpecialValues() {
        int zero = Dec32.$parse("0");
        int neg  = Dec32.$parse("-0");
        int inf  = Dec32.$parse("Infinity");
        int ninf = Dec32.$parse("-Infinity");
        int nan  = Dec32.$parse("NaN");

        assertEquals(ninf, Dec32.$log(neg));
        assertEquals(nan,  Dec32.$log(ninf));
        assertEquals(zero, Dec32.$exp(ninf));
        assertEquals(nan,  Dec32.$sin(inf));
        assertEquals(nan,  Dec32.$asin(Dec32.$parse("2")));
        assertEquals(neg,  Dec32.$sin(neg));
        assertEquals(neg,  Dec32.$asinh(neg));
        assertEquals(ninf, Dec32.$atanh(Dec32.$parse("-1")));
        assertEquals(inf,  Dec32.$cosh(ninf));
        assertTrue(Dec32.$isNaN(Dec32.$tan(0xFC00_0042)));
    }

    @Test
    void decimal32Powers() {
        int two = Dec32.$parse("2");
        int neg = Dec32.$parse("-2");

        assertEquals(Dec32.$parse("-8"),
                Dec32.$pow(neg, Dec32.$parse("3.00")));
        assertEquals(Dec32.$parse("1.414214"),
                Dec32.$pow(two, Dec32.$parse("0.5")));
        assertEquals(Dec32.$parse("NaN"),
                Dec32.$pow(neg, Dec32.$parse("0.5")));
        assertEquals(Dec32.$parse("-Infinity"),
                Dec32.$pow(Dec32.$parse("-0"), Dec32.$parse("-3")));

        // 2⁻¹¹ = 0.00048828125, exactly halfway with an even digit below
        assertEquals(Dec32.$parse("0.0004882812"),
                Dec32.$pow(two, Dec32.$parse("-11")));
    }

    @Test
    void decimal32IntegerPowerBoundaries() {
        // 2⁶² fits in a positive long, and 2⁶³ needs a wider intermediate
        int two = Dec32.$parse("2");
        assertEquals(Dec32.$parse("4.611686E18"),
                Dec32.$pow(two, Dec32.$parse("62")));
        assertEquals(Dec32.$parse("9.223372E18"),
                Dec32.$pow(two, Dec32.$parse("63")));
        assertEquals(Dec32.$parse("-1.728000"),
                Dec32.$pow(Dec32.$parse("-1.20"), Dec32.$parse("3")));

        // The unrounded cube has 21 digits.
        assertEquals(Dec32.$parse("9.999997E20"),
                Dec32.$pow(Dec32.$parse("9999999"), Dec32.$parse("3")));

        assertEquals(Dec32.$parse("1E-10"),
                Dec32.$pow(Dec32.$parse("10"), Dec32.$parse("-10")));

        // 10¹⁸ / 95528² gives 109581850 with a nonzero remainder, just above the midpoint
        assertEquals(Dec32.$parse("1.095819E-10"),
                Dec32.$pow(Dec32.$parse("95528"), Dec32.$parse("-2")));
    }

    @Test
    void decimal32AngleConversionBoundaries() {
        // the two bounds on each conversion factor round differently for these inputs
        assertEquals(Dec32.$parse("18006.34"),
                Dec32.$deg2rad(Dec32.$parse("1031687")));
        assertEquals(Dec32.$parse("-20207.26"),
                Dec32.$deg2rad(Dec32.$parse("-1157791")));
        assertEquals(Dec32.$parse("5.888431E7"),
                Dec32.$rad2deg(Dec32.$parse("1027725")));
        assertEquals(Dec32.$parse("7.248437E7"),
                Dec32.$rad2deg(Dec32.$parse("1265091")));

        assertEquals(Dec32.$parse("-0E-101"),
                Dec32.$deg2rad(Dec32.$parse("-1E-101")));
        assertEquals(Dec32.$POS_INFINITY,
                Dec32.$rad2deg(Dec32.$parse("9.999999E96")));
    }

    @Test
    void decimal32Angles() {
        int pi = Dec32.$parse("3.141593");
        assertEquals(Dec32.$parse("-3.464102e-7"), Dec32.$sin(pi));
        assertEquals(Dec32.$parse("0.5142028"),
                Dec32.$sin(Dec32.$parse("1e96")));

        int zero = Dec32.$parse("0");
        int neg  = Dec32.$parse("-0");
        assertEquals(pi, Dec32.$atan2(neg, zero));
        assertEquals(neg, Dec32.$atan2(zero, neg));
        assertEquals(Dec32.$parse("2.356194"),
                Dec32.$atan2(Dec32.$parse("-1"), Dec32.$parse("1")));
    }

    @Test
    void decimal64RangeReduction() {
        assertEquals(Dec64.$parse("2.384626433832795e-16"),
                Dec64.$sin(Dec64.$parse("3.141592653589793")));
        assertEquals(Dec64.$parse("-2626266436731868"),
                Dec64.$tan(Dec64.$parse("1.570796326794897")));
        assertEquals(Dec64.$parse("0.9939922664063663"),
                Dec64.$cos(Dec64.$parse("9.999999999999999e384")));
        assertEquals(Dec64.$parse("1.745329251994330e-382"),
                Dec64.$deg2rad(Dec64.$parse("1e-380")));
        assertEquals(Dec64.$parse("9.999999966666667e-5"),
                Dec64.$atan2(Dec64.$parse("1e-394"), Dec64.$parse("1e-398")));
        assertEquals(Dec64.$parse("2.356194490192345"),
                Dec64.$atan2(Dec64.$NEG_INFINITY,
                        Dec64.$POS_INFINITY));
    }

    @Test
    void decimal64Exponentials() {
        assertEquals(Dec64.$parse("2.726374572112567e347"),
                Dec64.$exp(Dec64.$parse("800")));
        assertEquals(Dec64.$parse("4e-398"),
                Dec64.$exp(Dec64.$parse("-915")));
        assertEquals(Dec64.$parse("-916.4288670116302"),
                Dec64.$log(Dec64.$parse("1e-398")));
        assertEquals(Dec64.$parse("384"),
                Dec64.$log10(Dec64.$parse("1e384")));

        // exp(887) overflows decimal64, but sinh(887) fits
        assertEquals(Dec64.$parse("8.282767152491226e384"),
                Dec64.$sinh(Dec64.$parse("887")));
        assertEquals(Dec64.$parse("-875.6754825182973"),
                Dec64.$asinh(Dec64.$parse("-1e380")));
        assertEquals(Dec64.$parse("4.472135954999579e-8"),
                Dec64.$acosh(Dec64.$parse("1.000000000000001")));
        assertEquals(Dec64.$parse("18.76725433423234"),
                Dec64.$atanh(Dec64.$parse("0.9999999999999999")));
    }

    @Test
    void decimal64Powers() {
        assertEquals(Dec64.$parse("1.192092895507812e-7"),
                Dec64.$pow(Dec64.$parse("2"), Dec64.$parse("-23")));
        assertEquals(Dec64.$parse("2.718281828459044"),
                Dec64.$pow(Dec64.$parse("1.000000000000001"),
                        Dec64.$parse("1e15")));
        assertEquals(Dec64.$parse("-1"),
                Dec64.$pow(Dec64.$parse("-1"),
                        Dec64.$parse("9007199254740993")));
    }
}
