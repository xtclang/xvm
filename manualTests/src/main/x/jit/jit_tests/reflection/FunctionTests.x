import ecstasy.TypeMismatch;
import ecstasy.reflect.Return;
import ecstasy.reflect.UnboundFormalParameter;

/**
 * Tests for reflection.Function.
 */
class FunctionTests {
    void run() {
        shouldBePresent();
        shouldInvokeWithoutArguments();
        shouldInvokeWithArguments();
        shouldInvokeBoundMethod();
        shouldInvokePartialFunction();
        shouldInvokeLambda();
        shouldBindSuccessively();
        shouldBindIntParameter();
        shouldBindAfterMultiSlotParameter();
        shouldBindDecimalParameter();
        shouldBindBoxedPrimitive();
        shouldBindLastPrimitive();
        shouldBindNullablePrimitive();
        shouldBindNullableBoolean();
        shouldBindNullableFloat();
        shouldBindNullableFloat8();
        shouldBindNullableFloat16();
        shouldBindNarrowedNumbers(-1.5, -2.5, -3.5);
        shouldBindNullableMultiSlotPrimitive();
        shouldBindErasedParameter();
        shouldBindErasedReference();
        shouldBindErasedMultiSlotValue();
        shouldBindErasedNullableValue();
        shouldBindErasedAfterMultiSlotValue();
        shouldBindWithRemainingErasure();
        shouldBindErasedReturn();
        shouldBindCovariantReturn();
        shouldBindFormalThenValue();
        shouldBindFormalThenReference();
        shouldBindFormalThenMultiSlotValue();
        shouldBindNullableFormalThenValue();
        shouldBindFormalWithNullableConstraint();
        shouldBindErasedValuesInEitherOrder();
        shouldBindBetweenErasedValues();
        shouldBindFormalType();
        shouldFullyBindGenericFunction();
        shouldPartiallyBindGenericFunction();
        shouldBindGenericMethod();
        shouldResolveDependentReturn();
        shouldBindSpecializedArgument();
        shouldRejectInvalidType(String.as(Type));
        shouldBindMultipleFormalTypes();
        shouldBindNestedType();
        shouldRejectUnboundParameter("test");
        shouldBindPartialFunction();
        shouldPartiallyApplyAfterBinding();
        shouldBindMutableArgument();
        shouldBindMethodParameter();
        shouldRejectForeignParameter();
        shouldRejectWrongType();
        shouldCollectMultipleReturns();
        shouldCollectOverflowReturns();
        shouldPropagateException();
    }

    static Int add(Int x, Int y) = x + y;

    void shouldBePresent() {
        function Int(Int, Int) fn = add;
        function Int(Int) partial = fn(1, _);
        assert fn.present;
        assert partial.present;
    }

    static String greeting() = "hello";

    static class Counter {
        Int count = 0;

        String prefix(String text) = $"[{count}] {text}";

        void increment() {
            ++count;
        }
    }

    void shouldInvokeWithoutArguments() {
        function String () f = greeting;
        assert f.invoke(())[0] == "hello";
    }

    void shouldInvokeWithArguments() {
        function Int (Int, Int) f = add;
        assert f.invoke((2, 3))[0] == 5;
    }

    void shouldInvokeBoundMethod() {
        Counter counter = new Counter();
        function void () f = counter.increment;
        assert f.invoke(()).size == 0;
        assert counter.count == 1;
    }

    void shouldInvokePartialFunction() {
        function Int (Int) f = add(2, _);
        assert f.invoke((3))[0] == 5;
    }

    void shouldInvokeLambda() {
        function String (String) f = s -> s + "!";
        assert f.invoke(("hello"))[0] == "hello!";
    }

    void shouldCollectMultipleReturns() {
        function (String, Int) () f = () -> ("answer", 42);
        val results = f.invoke(());
        assert results[0] == "answer";
        assert results[1] == 42;
    }

    void shouldCollectOverflowReturns() {
        function (Int, Int, Int, Int, Int, Int, Int, Int, Int) () nine =
                () -> (1, 2, 3, 4, 5, 6, 7, 8, 9);
        function (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int) () ten =
                () -> (1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        function (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int) () eleven =
                () -> (1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);

        assert nine.invoke(())[8] == 9;
        assert eleven.invoke(())[10] == 11;
        val results = ten.invoke(());
        assert results.size == 10;
        assert results[0] == 1;
        assert results[8] == 9;
        assert results[9] == 10;
        assert nine.invoke(())[8] == 9;
    }

    static void fail() {
        throw new IllegalState("expected");
    }

    void shouldPropagateException() {
        function void () f = fail;
        try {
            f.invoke(());
        } catch (IllegalState e) {
            assert e.message == "expected";
            return;
        }
        assert False;
    }

    static String join(String left, String middle, String right) = left + middle + right;

    static <Element> Element identity(Element value) = value;

    static <Element extends Number> Element numeric(Element value) = value;

    void shouldRejectInvalidType(Object value) {
        try {
            numeric.bind(numeric.params[0], value);
        } catch (TypeMismatch e) {
            return;
        }
        assert False;
    }

    void shouldBindFormalType() {
        val formal = identity.params[0];
        assert formal.formal;
        assert formal.is(Parameter<Type>);
        val fn = identity.bind(formal, String.as(Type));
        assert fn.params.size == 1;
        assert !fn.params[0].formal;
        assert fn.params[0].ordinal == 0;
        assert fn.params[0].ParamType == String;
        assert fn.returns[0].ReturnType == String;
        assert fn.is(function String(String));
        assert fn("hello") == "hello";

        val value = fn.params[0];
        assert value.is(Parameter<String>);
        val bound = fn.bind(value, "test");
        assert bound.is(function String());
        assert bound() == "test";
    }

    static <First, Second> (Second, First) reverse(First a, Second b) = (b, a);

    void shouldBindMultipleFormalTypes() {
        val first = reverse.params[0].as(Parameter<Type>);
        val partial = reverse.bind(first, String.as(Type));
        assert partial.params.size == 3;
        assert partial.params[0].formal;
        assert partial.params[1].ParamType == String;
        val second = partial.params[0].as(Parameter<Type>);
        val fn = partial.bind(second, Int.as(Type));
        assert fn.params.size == 2;
        assert fn.params[0].ParamType == String;
        assert fn.params[1].ParamType == Int;
        assert fn.returns[0].ReturnType == Int;
        assert fn.returns[1].ReturnType == String;
        assert fn.is(function (Int, String) (String, Int));
        val results = fn.invoke(("abc", 42));
        assert results[0] == 42;
        assert results[1] == "abc";
    }

    static <Element> Element[] copyOf(Element[] values) = values;

    void shouldBindNestedType() {
        val formal = copyOf.params[0].as(Parameter<Type>);
        val fn = copyOf.bind(formal, String.as(Type));
        assert fn.params[0].ParamType == String[];
        assert fn.returns[0].ReturnType == String[];
    }

    void shouldRejectUnboundParameter(Object value) {
        try {
            identity.bind(identity.params[1], value);
        } catch (UnboundFormalParameter e) {
            return;
        }
        assert False;
    }

    void shouldBindIntParameter() {
        function Int(Int, Int) fn = add;
        val param = fn.params[0];
        assert param.is(Parameter<Int>);
        Int x = 2;
        val bound = fn.bind(param, x);
        assert bound.is(function Int(Int));
        assert bound.params[0].is(Parameter<Int>);
        assert bound.returns[0].is(Return<Int>);
        assert bound(3) == 5;
    }

    static Int128 increase(Int128 value, Int amount) = value + amount.toInt128();

    void shouldBindAfterMultiSlotParameter() {
        function Int128(Int128, Int) fn = increase;
        Int128 value = 0x1_0000_0000_0000_0003;
        Int amount = 5;
        val partial = fn.bind(fn.params[1].as(Parameter<Int>), amount);
        assert partial.is(function Int128(Int128));
        assert partial(value) == 0x1_0000_0000_0000_0008;

        val complete = partial.bind(partial.params[0].as(Parameter<Int128>), value);
        assert complete.is(function Int128());
        assert complete() == 0x1_0000_0000_0000_0008;
        assert complete.invoke(())[0] == 0x1_0000_0000_0000_0008;
    }

    static Dec64 magnitude(Dec64 value) = value.abs();

    void shouldBindDecimalParameter() {
        Dec64 value = -7.5;
        val bound = bindFirst(magnitude, value);
        assert bound.is(function Dec64());
        assert bound() == 7.5;
    }

    static Int addBoxed(Object value, Int amount) = value.as(Int) + amount;

    void shouldBindBoxedPrimitive() {
        Int value = 42;
        val partial = bindFirst(addBoxed, value);
        assert partial.is(function Int(Int));
        assert partial(3) == 45;
    }

    static String ifPositive(Int count, String text) = count > 0 ? text : "";

    void shouldBindLastPrimitive() {
        Int count = 1;
        val partial = bindFirst(ifPositive, count);
        assert partial.is(function String(String));
        assert partial("hello") == "hello";
    }

    void shouldBindNullablePrimitive() {
        static Int addNullable(Int? value, Int amount) = (value ?: 10) + amount;

        function Int(Int) direct = addNullable(Null, _);
        assert direct(5) == 15;

        val partial = bindFirst(addNullable, Null);
        assert partial.is(function Int(Int));
        assert partial(5) == 15;

        Int value = 0;
        val zero = bindFirst(addNullable, value);
        assert zero.is(function Int(Int));
        assert zero(5) == 5;
    }

    static Boolean defaultTrue(Boolean? value) = value ?: True;

    void shouldBindNullableBoolean() {
        val absent = bindFirst(defaultTrue, Null);
        assert absent.is(function Boolean());
        assert absent();
        val present = bindFirst(defaultTrue, False);
        assert present.is(function Boolean());
        assert !present();
    }

    static Float64 defaultFloat(Float64? value) = value ?: 1.5;

    void shouldBindNullableFloat() {
        val absent = bindFirst(defaultFloat, Null);
        assert absent.is(function Float64());
        assert absent() == 1.5;
        Float64 value = -2.5;
        val present = bindFirst(defaultFloat, value);
        assert present.is(function Float64());
        assert present() == value;
    }

    static Float8e4 defaultE4(Float8e4? value) = value ?: 1.5;
    static Float8e5 defaultE5(Float8e5? value) = value ?: 2.5;

    void shouldBindNullableFloat8() {
        val absentE4 = bindFirst(defaultE4, Null);
        val absentE5 = bindFirst(defaultE5, Null);
        assert absentE4.is(function Float8e4());
        assert absentE5.is(function Float8e5());
        assert absentE4() == 1.5 && absentE5() == 2.5;

        val presentE4 = bindFirst(defaultE4, Float8e4:-3.5);
        val presentE5 = bindFirst(defaultE5, Float8e5:-3.5);
        assert presentE4.is(function Float8e4());
        assert presentE5.is(function Float8e5());
        assert presentE4() == -3.5 && presentE5() == -3.5;
    }

    static Float16  defaultHalf(Float16? value)   = value ?: 1.5;
    static BFloat16 defaultBrain(BFloat16? value) = value ?: 2.5;

    void shouldBindNullableFloat16() {
        val absentHalf  = bindFirst(defaultHalf, Null);
        val absentBrain = bindFirst(defaultBrain, Null);
        assert absentHalf.is(function Float16());
        assert absentBrain.is(function BFloat16());
        assert absentHalf() == 1.5 && absentBrain() == 2.5;

        val presentHalf  = bindFirst(defaultHalf, Float16:-3.5);
        val presentBrain = bindFirst(defaultBrain, BFloat16:-3.5);
        assert presentHalf.is(function Float16());
        assert presentBrain.is(function BFloat16());
        assert presentHalf() == -3.5 && presentBrain() == -3.5;
    }

    void shouldBindNarrowedNumbers(Float8e4 x, Float8e5 y, Dec128 z) {
        Object a = x;
        Object b = y;
        Object c = z;
        function Float8e4(Float8e4) add4 = addE4(a, _);
        function Float8e5(Float8e5) add5 = addE5(b, _);
        function Dec128(Dec128) add128 = addDec128(c, _);
        assert add4(2.0) == 0.5;
        assert add5(2.0) == -0.5;
        assert add128(2.0) == -1.5;
    }

    static Float8e4 addE4(Float8e4 a, Float8e4 b) = a + b;
    static Float8e5 addE5(Float8e5 a, Float8e5 b) = a + b;
    static Dec128 addDec128(Dec128 a, Dec128 b) = a + b;

    static Int128 choose(Int128 fallback, Int128? value) = value ?: fallback;

    void shouldBindNullableMultiSlotPrimitive() {
        function Int128(Int128, Int128?) fn = choose;
        val param = fn.params[1].as(Parameter<Int128?>);
        Int128 fallback = 0x2_0000_0000_0000_0001;
        val absent = fn.bind(param, Null);
        assert absent.is(function Int128(Int128));
        assert absent(fallback) == fallback;

        Int128 value = 0x1_0000_0000_0000_0003;
        val present = fn.bind(param, value);
        assert present.is(function Int128(Int128));
        assert present(fallback) == value;
    }

    void shouldBindErasedParameter() {
        function Int(Int, Int) fn = example;
        Int value = 42;
        val partial = bindFirst(fn, value);
        assert partial.is(function Int(Int));
        assert partial(5) == 5;
        val complete = bindFirst(partial, value);
        assert complete.is(function Int());
        assert complete() == 42;
    }

    void shouldBindErasedReference() {
        function Int(String, Int) fn = example;
        val partial = bindFirst(fn, "hello");
        assert partial.is(function Int(Int));
        assert partial(6) == 6;
    }

    void shouldBindErasedMultiSlotValue() {
        function Int(Int128, Int) fn = example;
        Int128 value = 0x1_0000_0000_0000_0003;
        val partial = bindFirst(fn, value);
        assert partial.is(function Int(Int));
        assert partial(7) == 7;
    }

    void shouldBindErasedNullableValue() {
        function Int(Int?, Int) fn = example;
        val absent = bindFirst(fn, Null);
        assert absent.is(function Int(Int));
        assert absent(8) == 8;
        Int value = 42;
        val present = bindFirst(fn, value);
        assert present.is(function Int(Int));
        assert present(9) == 9;
    }

    static <T> Int128 keepFirst(Int128 first, T second) = first;

    void shouldBindErasedAfterMultiSlotValue() {
        function Int128(Int128, Int) fn = keepFirst;
        Int value = 42;
        val partial = fn.bind(fn.params[1].as(Parameter<Int>), value);
        assert partial.is(function Int128(Int128));
        Int128 first = 0x1_0000_0000_0000_0003;
        assert partial(first) == first;
    }

    static <T> Int keepCount(T first, T second, Int count) = count;

    void shouldBindWithRemainingErasure() {
        function Int(Int, Int) fn = example;
        Int value = 42;
        val last = fn.bind(fn.params[1].as(Parameter<Int>), value);
        assert last.is(function Int(Int));
        assert last(3) == 42;
        Int[] initialized = new Array<Int>(3, last);
        assert initialized[0] == 42 && initialized[2] == 42;

        function Int(Int, Int, Int) both = keepCount;
        val partial = bindFirst(both, value);
        assert partial.is(function Int(Int, Int));
        assert partial(4, 5) == 5;
    }

    void shouldBindErasedReturn() {
        static <T> (Int, T) countAndValue(T value, Int count) = (count, value);

        function Int(Int, Int) fn = first;
        Int value = 42;
        val partial = bindFirst(fn, value);
        assert partial.is(function Int(Int));
        assert partial(5) == 42;

        function (Int, Int) (Int) direct = countAndValue(value, _);
        (Int count, Int result) = direct(5);
        assert count == 5 && result == value;

        function (Int, Int) (Int, Int) pair = countAndValue;
        val bound = bindFirst(pair, value);
        assert bound.is(function (Int, Int) (Int));
        (count, result) = bound(5);
        assert count == 5 && result == value;

        val formal = countAndValue.params[0];
        assert formal.is(Parameter<Type>);
        val specialized = countAndValue.bind(formal, String.as(Type));
        val named = bindFirst(specialized, "hello");
        assert named.is(function (Int, String) (Int));
        (Int number, String text) = named(6);
        assert number == 6 && text == "hello";
    }

    void shouldBindCovariantReturn() {
        function (Int, Int)(Int, Int) pair = (a, b) -> (a, b);
        Int value = 5;
        val bound = bindFirst(pair, value);
        assert bound.is(function (Int, Object)(Int));
        (Int first, Object second) = bound(42);
        assert first == value;
        assert second.is(Int) && second == 42;

        function (Int, Object)() complete = &bound(43);
        (first, second) = complete();
        assert first == value;
        assert second.is(Int) && second == 43;
    }

    void shouldBindFormalThenValue() {
        val formal = example.params[0];
        assert formal.is(Parameter<Type>);
        val specialized = example.bind(formal, Int.as(Type));
        assert specialized.is(function Int(Int, Int));
        assert specialized(3, 7) == 7;
        Int value = 42;
        val partial = bindFirst(specialized, value);
        assert partial.is(function Int(Int));
        assert partial(5) == 5;
    }

    void shouldBindFormalThenReference() {
        val formal = example.params[0];
        assert formal.is(Parameter<Type>);
        val specialized = example.bind(formal, String.as(Type));
        assert specialized.is(function Int(String, Int));
        assert specialized("hello", 4) == 4;
        val partial = bindFirst(specialized, "world");
        assert partial.is(function Int(Int));
        assert partial(5) == 5;
    }

    void shouldBindFormalThenMultiSlotValue() {
        val formal = example.params[0];
        assert formal.is(Parameter<Type>);
        val specialized = example.bind(formal, Int128.as(Type));
        assert specialized.is(function Int(Int128, Int));
        Int128 value = 0x1_0000_0000_0000_0003;
        assert specialized(value, 6) == 6;
        val partial = bindFirst(specialized, value);
        assert partial.is(function Int(Int));
        assert partial(7) == 7;
    }

    static <T> Int nullableCount(T? value, Int count) = value == Null ? 0 : count;

    void shouldBindNullableFormalThenValue() {
        val formal = nullableCount.params[0];
        assert formal.is(Parameter<Type>);
        val specialized = nullableCount.bind(formal, Int.as(Type));
        assert specialized.is(function Int(Int?, Int));
        assert specialized(Null, 3) == 0;

        val absent = bindFirst(specialized, Null);
        assert absent.is(function Int(Int));
        assert absent(4) == 0;

        Int value = 42;
        val present = bindFirst(specialized, value);
        assert present.is(function Int(Int));
        assert present(5) == 5;
    }

    static <T extends Number?> Int constrainedCount(T value, Int count) = count;

    void shouldBindFormalWithNullableConstraint() {
        val formal = constrainedCount.params[0];
        assert formal.is(Parameter<Type>);
        val specialized = constrainedCount.bind(formal, Int.as(Type));
        assert specialized.is(function Int(Int, Int));
        assert specialized(3, 2) == 2;

        Int value = 42;
        val partial = bindFirst(specialized, value);
        assert partial.is(function Int(Int));
        assert partial(5) == 5;
    }

    void shouldBindErasedValuesInEitherOrder() {
        function Int(Int128, Int128, Int) fn = keepCount;
        Int128 a = 0x1_0000_0000_0000_0003;
        Int128 b = 0x2_0000_0000_0000_0004;
        val left = bindFirst(fn, a);
        assert left.is(function Int(Int128, Int));
        assert left(b, 3) == 3;
        val right = fn.bind(fn.params[1].as(Parameter<Int128>), b);
        assert right.is(function Int(Int128, Int));
        assert right(a, 4) == 4;
        val forward = bindFirst(left, b);
        val reverseOrder = bindFirst(right, a);
        assert forward.is(function Int(Int));
        assert reverseOrder.is(function Int(Int));
        assert forward(5) == 5;
        assert reverseOrder(6) == 6;
    }

    static <T> Int combineErased(T a, Int amount, T b, Int? extra, Int count) =
            amount + (extra ?: 10) + count;

    void shouldBindBetweenErasedValues() {
        function Int(Int128, Int, Int128, Int?, Int) fn = combineErased;
        Int128 value = 0x1_0000_0000_0000_0003;
        val left = bindFirst(fn, value);
        assert left.is(function Int(Int, Int128, Int?, Int));
        Int amount = 2;
        val middle = bindFirst(left, amount);
        assert middle.is(function Int(Int128, Int?, Int));
        assert middle(value, Null, 3) == 15;
        val nullable = middle.bind(middle.params[1].as(Parameter<Int?>), Null);
        assert nullable.is(function Int(Int128, Int));
        assert nullable(value, 4) == 16;
        val recovered = bindFirst(nullable, value);
        assert recovered.is(function Int(Int));
        assert recovered(5) == 17;
    }

    void shouldBindSuccessively() {
        function String(String, String, String) fn = join;
        val middle = fn.params[1];
        assert middle.is(Parameter<String>);
        val pair = fn.bind(middle, "b");
        assert pair.name == "join";
        assert pair.params.size == 2;
        assert String name := pair.params[1].hasName();
        assert name == "right";
        assert pair.params[1].ordinal == 1;
        assert pair.is(function String(String, String));
        assert pair("a", "c") == "abc";

        val right = pair.params[1];
        assert right.is(Parameter<String>);
        val single = pair.bind(right, "c");
        val left = single.params[0];
        assert left.is(Parameter<String>);
        val complete = single.bind(left, "a");
        assert complete.params.empty;
        assert complete.is(function String());
        assert complete.invoke(())[0] == "abc";
        assert fn("x", "y", "z") == "xyz";
    }

    void shouldBindPartialFunction() {
        function String(String, String) fn = join("a", _, _);
        val middle = fn.params[0];
        assert middle.is(Parameter<String>);
        val last = fn.bind(middle, "b");
        assert last.is(function String(String));
        assert last.invoke(("c"))[0] == "abc";
    }

    static Int length(String text, Int x, Int y) = text.size + x + y;

    void shouldPartiallyApplyAfterBinding() {
        function Int(String, Int, Int) fn = length;
        val text = fn.params[0];
        assert text.is(Parameter<String>);
        val pair = fn.bind(text, "abc");
        assert pair.is(function Int(Int, Int));
        assert pair(2, 4) == 9;
        function Int(Int) last = pair(2, _);
        assert last(4) == 9;
        assert String name := last.params[0].hasName();
        assert name == "y";
    }

    static Int readCount(Counter counter) = counter.count;

    void shouldBindMutableArgument() {
        Counter counter = new Counter();
        function Int(Counter) fn = readCount;
        val param = fn.params[0];
        assert param.is(Parameter<Counter>);
        val bound = fn.bind(param, counter);
        assert bound.is(function Int());
        assert bound() == 0;
        counter.increment();
        assert bound() == 1;
    }

    void shouldBindMethodParameter() {
        Counter counter = new Counter();
        Method<Counter, <String>, <String>> method = Counter.prefix;
        val fn = method.bindTarget(counter);
        val text = fn.params[0];
        assert text.is(Parameter<String>);
        val bound = fn.bind(text, "hello");
        assert bound.is(function String());
        counter.increment();
        assert bound() == "[1] hello";
    }

    void shouldRejectForeignParameter() {
        function String(String, String, String) fn = join;
        function String(String) other = s -> s;
        val param = other.params[0];
        assert param.is(Parameter<String>);
        try {
            fn.bind(param, "x");
        } catch (IllegalArgument e) {
            return;
        }
        assert False;
    }

    static Function bindFirst(Function fn, Object value) = fn.bind(fn.params[0], value);

    void shouldRejectWrongType() {
        function String(String, String, String) fn = join;
        try {
            bindFirst(fn, True);
        } catch (ecstasy.TypeMismatch e) {
            return;
        }
        assert False;
    }

    static class Generic {
        <T> T echo(T value) = value;

        <C extends List> C.Element first(C values) = values[0];

        <T> Int count(T value, Int amount) = amount;
    }

    void shouldBindGenericMethod() {
        Generic target = new Generic();
        function String(String) fn = target.echo;
        assert fn.params[0].ParamType == String;
        assert fn.returns[0].ReturnType == String;
        val param = fn.params[0].as(Parameter<String>);
        val bound = fn.bind(param, "hello");
        assert bound.is(function String());
        assert bound() == "hello";
    }

    void shouldResolveDependentReturn() {
        Generic target = new Generic();
        String[] values = ["hello"];
        function String() bound = target.&first(values);
        assert bound.params.empty;
        assert bound.returns[0].ReturnType == String;
        assert bound() == "hello";
    }

    void shouldFullyBindGenericFunction() {
        String value = "hello";
        function String() bound = &identity(value);
        assert bound.params.empty;
        assert bound.returns.size == 1;
        assert bound.returns[0].ReturnType == String;
        assert bound() == value;
    }

    static <T> T first(T value, Int index) = value;

    void shouldPartiallyBindGenericFunction() {
        String value = "hello";
        function String(Int) partial = first(value, _);
        assert partial.params.size == 1;
        assert partial.params[0].ordinal == 0;
        assert partial.params[0].ParamType == Int;
        assert String name := partial.params[0].hasName();
        assert name == "index";
        assert partial.returns.size == 1;
        assert partial.returns[0].ReturnType == String;
        assert partial(0) == value;
    }

    static <T> Int example(T value, Int count) = count;

    void shouldBindSpecializedArgument() {
        function Int(Int, Int) fn = example;
        function Int(Int) partial = fn(42, _);
        assert partial(5) == 5;

        Generic target = new Generic();
        function Int(Int, Int) method = target.count;
        assert method.params[0].ParamType == Int;
        function Int(Int) bound = method(42, _);
        assert bound(7) == 7;
    }
}
