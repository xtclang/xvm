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
