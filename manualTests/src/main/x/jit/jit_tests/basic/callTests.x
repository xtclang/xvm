package callTests {

    @Inject Console console;

    Int val1 = 42;
    Int val2.get() = 43;

    void run() {

        // const property initialization
        assert val2 - 1 == val1;

        Int i1 = testStandardWithDefault(0);
        assert i1 == 2;

        i1 = testStandardWithDefault(i1, 5);
        assert i1 == 7;

        (i1, Int i2) = testMultiReturns(0);
        assert i1 == 0 && i2 == -2;

        (Int? i1N, Int i2N) = testNullableMultiReturns(10);
        assert i1N == Null && i2N == 5;

        testMoreThanEightReturns();

        // conditional
        if (Int i3 := testConditionalPrimitive(30)) {
            assert i3 == 33;
        }
        assert testConditional();
        assert testConditionalNarrowing("hello") == 5;
        assert testConditionalNarrowing(42) == 0;

        assert testStatic(1);
        assert !testStatic(-1);

        assert testSpecificWithDefault("hi") == 2;
        assert testSpecificWithDefault() == 3;

        assert testWidened("hi") == 2;
        assert testWidened(7)    == 7;

        testWidenedReturns();
        testNullableWidenedReturns();
        testBoxedNullableReturns();
        testNullableUnion();

        assert testWidenedWithDefault("hi") == 2;
        assert testWidenedWithDefault(7)    == 7;
        assert testWidenedWithDefault()     == 42;

        assert testPrimitiveWithDefault(7)  == 7;
        assert testPrimitiveWithDefault()   == 42;

        assert testNullablePrimitive(7)     == 7;
        assert testNullablePrimitive(Null)  == 0;

        assert testNullablePrimitiveComplexFlow(1) == 6;
        assert testNullablePrimitiveComplexFlow(Null) == -1;

        Int? i5 = Null;
        assert testNullablePrimitiveComplexFlow(i5) == -1;

        i5 = 1;
        assert testNullablePrimitiveComplexFlow(i5) == 6;

        // formal type parameters
        assert i5.notLessThan(3) != i5;
        assert i5.notGreaterThan(3) == i5;

        assert testNullablePrimitiveWithDefault(7)     == 7;
        assert testNullablePrimitiveWithDefault(Null)  == 0;
        assert testNullablePrimitiveWithDefault()      == 42;

        assert testXvmPrimitiveWithDefault(7)  == 7;
        assert testXvmPrimitiveWithDefault()   == 42;

        assert testNullableXvmPrimitiveWithDefault(7) == 7;
        assert testNullableXvmPrimitiveWithDefault()  == 42;

        testSuperCall();
        testIndirectInterfaceSuperCall();
        testCovariantSuperCall();
        testInheritedCovariantBody();
        testWidenedArgumentNarrowing();
        testWidenedPrimitiveArguments();
        testWidenedNullableArguments();
        testSpecializedCapRouting();
        testCovariantMultiReturns();
        testPrivateThis();
    }

    Int testStandardWithDefault(Int i, Int j = 2) = i + j;

    (Int, Int) testMultiReturns(Int i) = (i*2, i-2);

    (Int?, Int) testNullableMultiReturns(Int i) = (Null, i/2);

    void testMoreThanEightReturns() {
        (Int i0, Int i1, Int i2, Int i3, Int i4,
         Int i5, Int i6, Int i7, Int i8, Int i9) = tenInts();
        assert i0 == 0 && i1 == 1 && i2 == 2 && i3 == 3 && i4 == 4;
        assert i5 == 5 && i6 == 6 && i7 == 7 && i8 == 8 && i9 == 9;

        (i0, i1, i2, i3, i4, i5, i6, i7, i8, i9, Int i10) = elevenInts();
        assert i0 == 10 && i1 == 11 && i2 == 12 && i3 == 13 && i4 == 14;
        assert i5 == 15 && i6 == 16 && i7 == 17 && i8 == 18 && i9 == 19 && i10 == 20;

        (String s0, String s1, String s2, String s3, String s4,
         String s5, String s6, String s7, String s8, String s9) = tenStrings();
        assert s0 == "0" && s1 == "1" && s2 == "2" && s3 == "3" && s4 == "4";
        assert s5 == "5" && s6 == "6" && s7 == "7" && s8 == "8" && s9 == "9";

        (s0, s1, s2, s3, s4, s5, s6, s7, s8, s9, String s10) = elevenStrings();
        assert s0 == "a" && s1 == "b" && s2 == "c" && s3 == "d" && s4 == "e";
        assert s5 == "f" && s6 == "g" && s7 == "h" && s8 == "i" && s9 == "j" && s10 == "k";

        (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int) tenInts() =
                (0, 1, 2, 3, 4, 5, 6, 7, 8, 9);

        (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int) elevenInts() =
                (10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20);

        (String, String, String, String, String,
         String, String, String, String, String) tenStrings() =
                ("0", "1", "2", "3", "4", "5", "6", "7", "8", "9");

        (String, String, String, String, String,
         String, String, String, String, String, String) elevenStrings() =
                ("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k");
    }

    conditional Int testConditionalPrimitive(Int i) {
        if (i > -1) {
            return True, i + 3;
        }
        return False;
    }

    Boolean testConditional() {
        assert Object ignored := presentObject();
        assert !(String missing := absentString());

        String value = "hello";
        value := absentString();
        return value == "hello";

        conditional Object presentObject() {
            return True, console;
        }

        conditional String absentString() {
            return False;
        }
    }

    Int testConditionalNarrowing(Object value) = value.is(String)?.size : 0;

    static Boolean testStatic(Int i) = i > 0;

    Int testSpecificWithDefault(String s = "bye") = s.size;

    Int testWidened(String|Int si) = si.is(Int) ? si : si.size;

    void testWidenedReturns() {
        // both the primary return and the additional result must carry boxed union values
        (Int|String first, Int|String second) = pair(5);
        assert first == 5 && second == 6;

        (first, second) = pairFinally(7);
        assert first == 7 && second == 8;

        // a nonzero upper half verifies that boxing preserves both primitive slots
        Int128 n = 0x1_0000_0000_0000_0005;
        (Int128|String first128, Int128|String second128) = pair128(n);
        assert first128.as(Int128) == n && second128.as(Int128) == n + 1;

        (first128, second128) = pair128Finally(n + 2);
        assert first128.as(Int128) == n + 2 && second128.as(Int128) == n + 3;

        (Int|String, Int|String) pair(Int n) = (n, n + 1);

        (Int|String, Int|String) pairFinally(Int n) {
            try {
                return n, n + 1;
            } finally {
                assert n >= 0;
            }
        }

        (Int128|String, Int128|String) pair128(Int128 n) = (n, n + 1);

        (Int128|String, Int128|String) pair128Finally(Int128 n) {
            try {
                return n, n + 1;
            } finally {
                assert n >= 0;
            }
        }
    }

    void testNullableWidenedReturns() {
        // each return position must preserve both Null and a boxed value
        (Int?|String first, Int?|String second) = pair(5, Null);
        assert first == 5 && second == Null;
        (first, second) = pair(Null, 6);
        assert first == Null && second == 6;

        (first, second) = pairFinally(7, Null);
        assert first == 7 && second == Null;
        (first, second) = pairFinally(Null, 8);
        assert first == Null && second == 8;

        // the null flag follows both words of the Int128 payload
        Int128 n = 0x1_0000_0000_0000_0005;
        (Int128?|String first128, Int128?|String second128) = pair128(n, Null);
        assert first128.as(Int128) == n && second128 == Null;
        (first128, second128) = pair128(Null, n + 1);
        assert first128 == Null && second128.as(Int128) == n + 1;

        (first128, second128) = pair128Finally(n + 2, Null);
        assert first128.as(Int128) == n + 2 && second128 == Null;
        (first128, second128) = pair128Finally(Null, n + 3);
        assert first128 == Null && second128.as(Int128) == n + 3;

        (Int?|String, Int?|String) pair(Int? n1, Int? n2) = (n1, n2);

        (Int?|String, Int?|String) pairFinally(Int? n1, Int? n2) {
            try {
                return n1, n2;
            } finally {
                assert n1 == Null || n2 == Null;
            }
        }

        (Int128?|String, Int128?|String) pair128(Int128? n1, Int128? n2) = (n1, n2);

        (Int128?|String, Int128?|String) pair128Finally(Int128? n1, Int128? n2) {
            try {
                return n1, n2;
            } finally {
                assert n1 == Null || n2 == Null;
            }
        }
    }

    void testBoxedNullableReturns() {
        // property destinations retain Object rather than narrowing to the callee's return types
        Results results = new Results();
        results.assign(7, Null);
        assert results.first.as(Int) == 7 && results.second == Null;
        results.assign(Null, 8);
        assert results.first == Null && results.second.as(Int) == 8;

        Int128 large = 0x1_0000_0000_0000_0005;
        results.assign128(large, Null);
        assert results.first.as(Int128) == large && results.second == Null;
        results.assign128(Null, large);
        assert results.first == Null && results.second.as(Int128) == large;

        class Results {
            Object first  = Null;
            Object second = Null;

            void assign(Int? value1, Int? value2) {
                (first, second) = pair(value1, value2);
            }

            void assign128(Int128? value1, Int128? value2) {
                (first, second) = pair128(value1, value2);
            }

            (Int?, Int?) pair(Int? value1, Int? value2) = (value1, value2);

            (Int128?, Int128?) pair128(Int128? value1, Int128? value2) = (value1, value2);
        }
    }

    void testNullableUnion() {
        Int estimateLength(Int? value) = value.estimateStringLength();
        Int estimateWideLength(Int128? value) = value.estimateStringLength();

        assert estimateLength(123) == 3 && estimateLength(Null) == 4;
        assert estimateWideLength(18446744073709551619) == 20 && estimateWideLength(Null) == 4;
    }

    Int testWidenedWithDefault(String|Int si = 42) = si.is(Int) ? si : si.size;

    Int testPrimitiveWithDefault(Int i = 42) = i;

    Int testNullablePrimitiveComplexFlow(Int? n) {
        if (n.is(Int)) {
            assert n > 0;
            n += 2;
        }

        if (n != Null) {
            assert n > 0;
            n *= 2;
        }
        return n ?: -1;
    }

    Int testNullablePrimitive(Int? i) = i == Null ? i.ordinal : i;

    Int testNullablePrimitiveWithDefault(Int? i = 42) = i == Null ? 0 : i;

    Int128 testXvmPrimitiveWithDefault(Int128 i = 42) = i;

    Int128 testNullableXvmPrimitiveWithDefault(Int128? i = 42) = i == Null ? 0 : i;

    void testSuperCall() {
        interface I0 {
            Int f() = 10;
        }

        interface I1 extends I0 {
            @Override
            Int f() = super() + 1;
        }

        class Test implements I1 {
        }

        assert new Test().f() == 11;
    }

    void testCovariantSuperCall() {
        interface Base {
            Base! self() = this;
        }

        interface Derived extends Base {
            @Override
            Derived self() = super().as(Derived);
        }

        class Test(Int value) implements Derived {
        }

        Test result = new Test(42).self();
        assert result.value == 42;
    }

    void testIndirectInterfaceSuperCall() {
        interface Base {
            Int value() = 40;
        }

        interface Middle extends Base {}

        class Test implements Middle {
            // the selected super body belongs to an indirectly implemented interface
            @Override
            Int value() = super() + 2;
        }

        assert new Test().value() == 42;
    }

    void testInheritedCovariantBody() {
        interface Base {
            Base! self() = this;
        }

        interface Derived extends Base {
            // the inherited body must also be available with this narrower return signature
            @Override
            Derived self();
        }

        class Test implements Derived {}

        Derived receiver = asDerived(new Test());
        Derived result   = receiver.self();
        assert &result == &receiver;

        Derived asDerived(Object value) = value.as(Derived);
    }

    void testWidenedArgumentNarrowing() {
        Int size(String|Int value) {
            if (value.is(String)) {
                return stringSize(value);
            }
            return 0;
        }

        Int stringSize(String value = "") = value.size;

        assert size("hello") == 5;
        assert size(42) == 0;
    }

    void testWidenedPrimitiveArguments() {
        assert nextNumber(42) == 43;
        assert nextNumber("none") == 0;

        Int128 n = 0x1_0000_0000_0000_0005;
        assert nextNumber128(n) == n + 1;
        assert nextNumber128("none") == 0;

        Int nextNumber(Int|String value) = value.is(String) ? 0 : increment(value);

        Int increment(Int value) = value + 1;

        Int128 nextNumber128(Int128|String value) = value.is(String) ? 0 : increment128(value);

        Int128 increment128(Int128 value) = value + 1;
    }

    void testWidenedNullableArguments() {
        assert callNullable(42) == 42;
        assert callNullable(0) == 0;
        assert callNullable(Null) == -1;
        assert callNullable("none") == -2;

        Int128 n = 0x1_0000_0000_0000_0005;
        assert callNullable128(n) == n;
        assert callNullable128(0) == 0;
        assert callNullable128(Null) == -1;
        assert callNullable128("none") == -2;

        Int callNullable(Int?|String value) = value.is(String) ? -2 : acceptNullable(value);

        Int acceptNullable(Int? value) = value ?: -1;

        Int128 callNullable128(Int128?|String value) =
                value.is(String) ? -2 : acceptNullable128(value);

        Int128 acceptNullable128(Int128? value) = value ?: -1;
    }

    void testSpecializedCapRouting() {
        interface Transformer<Element> {
            Element transform(Element value, Int count);

            (Int, Element) transformMany(Element value, Int count);
        }

        class StringTransformer
                implements Transformer<String> {
            @Override
            String transform(String value, Int count) = count == 2 ? value : "";

            @Override
            (Int, String) transformMany(String value, Int count) = (count, value);
        }

        Transformer<String> transformer = new StringTransformer();
        assert transformer.transform("value", 2) == "value";

        (Int count, String value) = transformer.transformMany("many", 3);
        assert count == 3 && value == "many";
    }

    void testCovariantMultiReturns() {
        verify(new Producer());

        void verify(Source source) {
            // the two Int128 returns expand independently; boxing the second must not overwrite
            // the String return that occupies the same object context slot before routing
            (Object first, Object second, String text, Int marker) = source.produce(37);
            Int128 large = 0x1_0000_0000_0000_0005;
            assert first.as(Int128) == large;
            assert second.as(Int128) == large + 1;
            assert text == "value" && marker == 37;

            // a failed conditional return must not read the previous call's payload context slots
            assert !source.find(False);
            assert Object found := source.find(True);
            assert found.as(String) == "value";
        }

        interface Source {
            (Object, Object, String, Int) produce(Int marker);

            conditional Object find(Boolean present);
        }

        class Producer implements Source {
            @Override
            (Int128, Int128, String, Int) produce(Int marker) =
                    (0x1_0000_0000_0000_0005, 0x1_0000_0000_0000_0006, "value", marker);

            @Override
            conditional String find(Boolean present) {
                if (present) {
                    return True, "value";
                }
                return False;
            }
        }
    }

    void testPrivateThis() {
        assert new Box(42).read() == 42;

        class Box(Int value) {
            private Int value;

            Int read() = new Carrier(this:private).value();
        }

        class Carrier((private Box) parent) {
            Int value() = parent.value;
        }
    }
}
