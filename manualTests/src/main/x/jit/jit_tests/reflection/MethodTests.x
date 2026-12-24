/**
 * Tests for reflection.Method.
 */
class MethodTests {
    void run() {
        shouldReflectMethodProperties();
        shouldRetainFormalNamesAfterSpecialization();
        shouldIdentifyMultipleFormalNames();
        shouldExcludeNestedFormalNames();
        shouldIdentifyGenericMethodFormals();
        shouldRejectInvalidFormalIndexes();
        shouldBindIndependentTargets();
        shouldPartiallyBindGenericMethod();
        shouldPartiallyBindOverloadedMethod();
        shouldBindPrimitiveTargets();
        shouldBindSignedIntegerTargets();
        shouldBindUnsignedIntegerTargets();
        shouldBindSmallFloatTargets();
        shouldBindSmallIntegerTargets();
        shouldBindPrimitiveWithArguments();
        shouldBindFloatingPointTarget();
        shouldBindBooleanTarget();
        shouldBindInt128Target();
        shouldBindUInt128Target();
        shouldBindDec128Target();
        shouldBindDurationTarget();
        shouldBindSingleSlotXvmTargets();
        shouldInvokeWithArguments();
        shouldInvokeWithoutResults();
        shouldDispatchOverride(new SpecialCounter());
        shouldDispatchInterfaceMethod();
        shouldCollectMultipleReturns();
        shouldPropagateException();
    }

    protected void guarded() {}

    private void hidden() {}

    void shouldReflectMethodProperties() {
        Method<Counter, <Int>, <Int>> add = Counter.add;
        Method<MethodTests, <>, <>> guardedMethod = MethodTests.guarded;
        Method<MethodTests, <>, <>> hiddenMethod = MethodTests.hidden;
        assert add.present;
        assert add.access == Public;
        assert guardedMethod.access == Protected;
        assert hiddenMethod.access == Private;
    }

    static class Box<T> {
        T echo(T value, Int count) = value;

        T[] echoArray(T[] values) = values;

        String select(T value, Int index) = "index";

        String select(T value, String name) = "name";
    }

    void shouldRetainFormalNamesAfterSpecialization() {
        Method method = Box<String>.echo;
        Box<String> box = new Box<String>();
        function String(String, Int) bound = box.echo;
        assert bound.params[0].ParamType == String;
        assert bound.returns[0].ReturnType == String;
        assert String[] params := method.formalParamNames(0);
        assert params.size == 1 && params[0] == "T";
        assert !method.formalParamNames(1);
        assert String[] results := method.formalReturnNames(0);
        assert results.size == 1 && results[0] == "T";

        Method<Counter, <Int>, <Int>> add = Counter.add;
        assert !add.formalParamNames(0);
        assert !add.formalReturnNames(0);
    }

    void shouldExcludeNestedFormalNames() {
        Method method = Box<String>.echoArray;
        assert !method.formalParamNames(0);
        assert !method.formalReturnNames(0);
    }

    static class Pair<A, B> {
        A | B echo(A | B value) = value;
    }

    void shouldIdentifyMultipleFormalNames() {
        Method method = Pair<String, Int>.echo;
        assert String[] params := method.formalParamNames(0);
        assert params.size == 2 && params[0] == "A" && params[1] == "B";
        assert String[] results := method.formalReturnNames(0);
        assert results.size == 2 && results[0] == params[0] && results[1] == params[1];
    }

    static class Generic {
        <T> T echo(T value) = value;
    }

    void shouldIdentifyGenericMethodFormals() {
        Method method = Generic.echo;
        assert method.params.size == 2;
        assert method.params[0].formal;
        assert !method.formalParamNames(0);
        assert String[] params := method.formalParamNames(1);
        assert params.size == 1 && params[0] == "T";
        assert String[] results := method.formalReturnNames(0);
        assert results.size == 1 && results[0] == "T";
    }

    void shouldRejectInvalidFormalIndexes() {
        Method<Counter, <Int>, <Int>> add = Counter.add;
        try {
            assert !add.formalParamNames(-1);
            assert False;
        } catch (OutOfBounds _) {}
        try {
            assert !add.formalReturnNames(1);
            assert False;
        } catch (OutOfBounds _) {}
    }

    void shouldPartiallyBindGenericMethod() {
        Box<Int> numbers = new Box<Int>();
        function Int(Int) answer = numbers.echo(42, _);
        assert answer(3) == 42;

        Box<String> strings = new Box<String>();
        function String(Int) hello = strings.echo("hello", _);
        assert hello(2) == "hello";

        function String(String) echo = strings.echo(_, 1);
        assert echo("world") == "world";
        assert echo.params[0].ParamType == String;
        assert echo.returns[0].ReturnType == String;
    }

    void shouldPartiallyBindOverloadedMethod() {
        Box<Int> box = new Box<Int>();
        function String(Int) byIndex = box.select(_, 1);
        function String(Int) byName  = box.select(_, "one");
        assert byIndex(42) == "index";
        assert byName(42) == "name";
    }

    static interface Named {
        String describe();
    }

    static class Counter implements Named {
        Int count = 0;

        Int add(Int amount) {
            count += amount;
            return count;
        }

        void reset() {
            count = 0;
        }

        @Override
        String describe() = "counter";

        (String, Int) snapshot() = (describe(), count);

        void fail() {
            throw new IllegalState("expected");
        }
    }

    static class SpecialCounter extends Counter {
        @Override
        String describe() = "special";

        @Override
        Int add(Int delta) = super(delta);

    }

    void shouldBindIndependentTargets() {
        Method<Counter, <Int>, <Int>> method = Counter.add;
        Counter first  = new Counter();
        Counter second = new Counter();
        function Int (Int) addFirst  = method.bindTarget(first);
        function Int (Int) addSecond = method.bindTarget(second);
        assert addFirst(2) == 2;
        assert addSecond(3) == 3;
        assert addFirst(5) == 7;
        assert first.count == 7;
        assert second.count == 3;
    }

    void shouldInvokeWithArguments() {
        Method<Counter, <Int>, <Int>> method = Counter.add;
        Counter counter = new Counter();
        assert method.invoke(counter, (3))[0] == 3;
        assert method.bindTarget(counter).invoke((4))[0] == 7;
    }

    void shouldInvokeWithoutResults() {
        Method<Counter, <>, <>> method = Counter.reset;
        Counter counter = new Counter();
        counter.add(5);
        assert method.invoke(counter, ()).size == 0;
        assert counter.count == 0;
    }

    void shouldDispatchOverride(Counter special) {
        Method<Counter, <>, <String>> method = Counter.describe;
        assert method.bindTarget(new Counter())() == "counter";
        assert method.invoke(special, ())[0] == "special";

        Method<Counter, <Int>, <Int>> add = Counter.add;
        function Int(Int) bound = add.bindTarget(special);
        assert String original := add.params[0].hasName();
        assert original == "amount";
        assert String name := bound.params[0].hasName();
        assert name == "delta";
        assert val template := bound.hasTemplate();
        assert template.parameters[0].name == "delta";

        function Int(Int) direct = special.add;
        assert String directName := direct.params[0].hasName();
        assert directName == "delta";
        assert direct(2) == 2;
    }

    void shouldDispatchInterfaceMethod() {
        Method<Named, <>, <String>> method = Named.describe;
        assert method.bindTarget(new SpecialCounter())() == "special";
        assert method.invoke(new Counter(), ())[0] == "counter";
    }

    void shouldCollectMultipleReturns() {
        Method<Counter, <>, <String, Int>> method = Counter.snapshot;
        Counter counter = new Counter();
        counter.add(42);
        val results = method.invoke(counter, ());
        assert results[0] == "counter";
        assert results[1] == 42;
    }

    void shouldPropagateException() {
        Method<Counter, <>, <>> method = Counter.fail;
        try {
            method.invoke(new Counter(), ());
        } catch (IllegalState e) {
            assert e.message == "expected";
            return;
        }
        assert False;
    }

    void shouldBindPrimitiveTargets() {
        Method<Int, <>, <Int>> abs = Int.abs;
        function Int() negative = abs.bindTarget(-37);
        function Int() positive = abs.bindTarget(5);
        assert negative() == 37;
        assert positive() == 5;
        assert negative.invoke(())[0] == 37;
        assert abs.invoke(-12, ())[0] == 12;

        Int value = -18;
        function Int() direct = value.abs;
        assert direct() == 18;
    }

    void shouldBindPrimitiveWithArguments() {
        Method<UInt, <UInt>, <UInt>> add = UInt.add;
        function UInt(UInt) plusTwo = add.bindTarget(2);
        assert plusTwo(3) == 5;

        Method<Char, <Int>, <Char>> skip = Char.skip;
        assert skip.bindTarget('a')(2) == 'c';
    }

    void shouldBindSignedIntegerTargets() {
        Method<Int8, <>, <Int8>> abs8 = Int8.abs;
        assert abs8.bindTarget(-120)() == 120;
        Method<Int16, <>, <Int16>> abs16 = Int16.abs;
        assert abs16.bindTarget(-32000)() == 32000;
        Method<Int32, <>, <Int32>> abs32 = Int32.abs;
        assert abs32.bindTarget(-100000)() == 100000;
    }

    void shouldBindUnsignedIntegerTargets() {
        Method<UInt8, <>, <String>> convertUInt8 = UInt8.toString;
        assert convertUInt8.bindTarget(250)() == "250";
        Method<UInt16, <>, <String>> convertUInt16 = UInt16.toString;
        assert convertUInt16.bindTarget(65000)() == "65000";
        Method<UInt32, <>, <String>> convertUInt32 = UInt32.toString;
        assert convertUInt32.bindTarget(4_000_000_000)() == "4000000000";
    }

    void shouldBindSmallFloatTargets() {
        Method<Float8e4, <>, <Float32>> convertFloat8e4 = Float8e4.toFloat32;
        assert convertFloat8e4.bindTarget(-1.5)() == -1.5;
        Method<Float8e5, <>, <Float32>> convertFloat8e5 = Float8e5.toFloat32;
        assert convertFloat8e5.bindTarget(-2.5)() == -2.5;
        Method<Float16, <>, <Float32>> convertFloat16 = Float16.toFloat32;
        assert convertFloat16.bindTarget(-3.5)() == -3.5;
        Method<BFloat16, <>, <Float32>> convertBFloat16 = BFloat16.toFloat32;
        assert convertBFloat16.bindTarget(-4.5)() == -4.5;
    }

    void shouldBindSmallIntegerTargets() {
        Method<Bit, <>, <String>> convertBit = Bit.toString;
        assert convertBit.bindTarget(1)() == "1";
        Method<Nibble, <>, <String>> convertNibble = Nibble.toString;
        assert convertNibble.bindTarget(0xE)() == "E";
    }

    void shouldBindFloatingPointTarget() {
        Method<Float32, <>, <Float32>> abs32 = Float32.abs;
        assert abs32.bindTarget(-1.5)() == 1.5;

        Method<Float64, <>, <Float64>> abs = Float64.abs;
        assert abs.bindTarget(-1.5)() == 1.5;
    }

    void shouldBindBooleanTarget() {
        Method<Boolean, <>, <Boolean>> negate = Boolean.not;
        assert negate.bindTarget(True)() == False;
        assert negate.bindTarget(False)() == True;
    }

    void shouldBindInt128Target() {
        Int128 value = -0x1_0000_0000_0000_0003;
        Method<Int128, <>, <Int128>> abs = Int128.abs;
        function Int128() bound = abs.bindTarget(value);
        assert bound() == 0x1_0000_0000_0000_0003;
        assert bound.invoke(())[0] == 0x1_0000_0000_0000_0003;
        function Int128() direct = value.abs;
        assert direct() == bound();
    }

    void shouldBindUInt128Target() {
        UInt128 value = 0x2_FFFF_FFFF_FFFF_FFFF;
        Method<UInt128, <UInt128>, <UInt128>> add = UInt128.add;
        function UInt128(UInt128) bound = add.bindTarget(value);
        assert bound(1) == 0x3_0000_0000_0000_0000;
    }

    void shouldBindDec128Target() {
        Method<Dec128, <>, <Dec128>> abs = Dec128.abs;
        function Dec128() bound = abs.bindTarget(-123.45);
        assert bound() == 123.45;
    }

    void shouldBindDurationTarget() {
        Method<Duration, <Duration>, <Duration>> add = Duration.add;
        Duration value = Duration.ofPicos(0x1_0000_0000_0000_0003);
        function Duration(Duration) bound = add.bindTarget(value);
        assert bound(Duration.ofPicos(2)) == Duration.ofPicos(0x1_0000_0000_0000_0005);
    }

    void shouldBindSingleSlotXvmTargets() {
        Method<Dec32, <>, <Dec32>> abs32 = Dec32.abs;
        Method<Dec64, <>, <Dec64>> abs64 = Dec64.abs;
        assert abs32.bindTarget(-2.5)() == 2.5;
        assert abs64.bindTarget(-3.5)() == 3.5;

        Method<Date, <Int>, <Date>> skip = Date.skip;
        assert skip.bindTarget(new Date(2024, 2, 28))(1) == new Date(2024, 2, 29);
    }
}
