import ecstasy.reflect.Signature;

/**
 * Tests for reflection.Signature.
 */
class SignatureTests {
    void run() {
        shouldIdentifyFunction();
        shouldReflectParametersAndReturns();
        shouldFindParam();
        shouldFindReturn();
        shouldResolveGenericTypes();
        shouldResolveOverriddenFormals(new Derived());
        shouldResolveOverriddenMultipleFormals(new Derived());
        shouldResolveOverriddenDependentReturn(new Derived());
        shouldResolveFormalTypes();
        shouldResolveMultipleFormals();
        shouldResolveReceiverType();
        shouldResolveNestedTypes();
        shouldForwardFormalType("hello");
        shouldForwardFormalType(42.toInt64());
        shouldReflectEmptySignature();
        shouldCountRequiredAndDefaultParameters();
        shouldMapPartialBindings();
        shouldRetainDefaultAfterBinding();
        shouldExcludeCapturedParameters(10);
        shouldRetainConditionalSignature();
        shouldRetainMethodSignature();
        shouldFormatSignatures();
    }

    static Int add(Int a, Int b) = a + b;

    static conditional Int divide(Int a, Int b) {
        return b == 0 ? False : (True, a / b);
    }

    static class Item {
        Int value() = 42;
    }

    void shouldFormatSignatures() {
        function void() noArgs = empty;
        checkFormat(noArgs, "void empty()");

        function String(String) echo = identity;
        checkFormat(echo, "String identity(String value)");

        function (String, Int) (String, Int) fn = describe;
        checkFormat(fn, "(String label, Int value) describe(String text, Int count)");
        function (String, Int) (Int) partial = fn("test", _);
        checkFormat(partial, "(String label, Int value) describe(Int count)");

        function conditional Int(Int, Int) quotient = divide;
        checkFormat(quotient, "conditional Int divide(Int a, Int b)");

        Method<Item, <>, <Int>> method = Item.value;
        checkFormat(method, "Int value()");
        checkFormat(method.bindTarget(new Item()), "Int value()");
    }

    void checkFormat(Signature signature, String expected) {
        StringBuffer buf = new StringBuffer();
        signature.appendTo(buf);
        assert buf.toString() == expected;
        assert signature.estimateStringLength() == expected.size;
    }

    void shouldIdentifyFunction() {
        function Int(Int, Int) fn = add;
        assert fn.name == "add";
        assert !fn.conditionalResult;
        assert val template := fn.hasTemplate();
        assert template.name == "add";
    }

    void shouldRetainConditionalSignature() {
        function conditional Int(Int, Int) fn = divide;
        assert fn.conditionalResult;
        function conditional Int(Int) partial = fn(_, 2);
        assert partial.name == "divide";
        assert partial.conditionalResult;
        assert val template := partial.hasTemplate();
        assert template.name == "divide";
    }

    void shouldRetainMethodSignature() {
        Method<Item, <>, <Int>> method = Item.value;
        assert method.name == "value";
        assert method.params.empty;
        assert method.returns.size == 1;
        assert method.returns[0].ReturnType == Int;
        assert !method.conditionalResult;
        assert val template := method.hasTemplate();
        assert template.name == "value";

        function Int() bound = method.bindTarget(new Item());
        assert bound.name == "value";
        assert !bound.conditionalResult;
        assert val boundTemplate := bound.hasTemplate();
        assert boundTemplate.name == "value";
    }

    static (String label, Int value) describe(String text, Int count = 3) = (text, count);

    void shouldReflectParametersAndReturns() {
        function (String, Int) (String, Int) fn = describe;
        val params = fn.params;
        assert params.size == 2;
        assert params[0].ordinal == 0;
        assert params[0].ParamType == String;
        assert !params[0].formal;
        assert String first := params[0].hasName();
        assert first == "text";
        assert !params[0].defaultValue();
        assert params[1].ordinal == 1;
        assert params[1].ParamType == Int;
        assert String second := params[1].hasName();
        assert second == "count";
        assert val count := params[1].defaultValue();
        assert count.is(Int);
        assert count == 3;

        val results = fn.returns;
        assert results.size == 2;
        assert results[0].ordinal == 0;
        assert results[0].ReturnType == String;
        assert String label := results[0].hasName();
        assert label == "label";
        assert results[1].ordinal == 1;
        assert results[1].ReturnType == Int;
        assert String value := results[1].hasName();
        assert value == "value";

        // TODO: use JITLA's Array.$makeArray() in nUtil.loadConstant() for array defaults
        // static void configure(String[] labels = ["A", "B"], Int[] weights = [2, 3]) {}

        // function void(String[], Int[]) arrays = configure;
        // assert val labels := arrays.params[0].defaultValue();
        // assert labels.is(String[]);
        // assert labels.mutability == Constant;
        // assert labels.size == 2 && labels[0] == "A" && labels[1] == "B";
        //
        // assert val weights := arrays.params[1].defaultValue();
        // assert weights.is(Int[]);
        // assert weights.mutability == Constant;
        // assert weights.size == 2 && weights[0] == 2 && weights[1] == 3;
    }

    void shouldFindParam() {
        function (String, Int) (String, Int) fn = describe;
        assert val count := fn.findParam("count");
        assert count.ordinal == 1;
        assert count.ParamType == Int;
        assert !fn.findParam("label");

        function (String, Int) (Int) partial = fn("test", _);
        assert !partial.findParam("text");
        assert val remaining := partial.findParam("count");
        assert remaining.ordinal == 0;
    }

    void shouldFindReturn() {
        function (String, Int) (String, Int) fn = describe;
        assert val value := fn.findReturn("value");
        assert value.ordinal == 1;
        assert value.ReturnType == Int;
        assert !fn.findReturn("count");

        function (String, Int) (Int) partial = fn("test", _);
        assert val label := partial.findReturn("label");
        assert label.ordinal == 0;
        assert label.ReturnType == String;

        function Int(Int, Int) sum = add;
        assert !sum.findReturn("value");
    }

    static class Base {
        <T> T echo(T value) = value;
        <A, B> B second(A a, B b) = b;
        <C extends List> C.Element first(C values) = values[0];
    }

    static class Derived extends Base {
        @Override
        <T> T echo(T input) = input;

        @Override
        <A, B> B second(A a, B b) = b;

        @Override
        <C extends List> C.Element first(C values) = values[0];
    }

    void shouldResolveOverriddenFormals(Base target) {
        function String(String) fn = target.echo;
        val param = fn.params[0];
        assert String name := param.hasName();
        assert name == "input";
        assert param.ParamType == String;
        assert fn.returns[0].ReturnType == String;
        assert fn("hello") == "hello";

        val bound = fn.bind(param.as(Parameter<String>), "world");
        assert bound.is(function String());
        assert bound() == "world";
    }

    void shouldResolveOverriddenMultipleFormals(Base target) {
        function Int(String, Int) fn = target.second;
        assert fn.params[0].ParamType == String;
        assert fn.params[1].ParamType == Int;
        assert fn.returns[0].ReturnType == Int;
        assert fn("hello", 42) == 42;
    }

    void shouldResolveOverriddenDependentReturn(Base target) {
        String[] values = ["hello"];
        function String() bound = target.&first(values);
        assert bound.returns[0].ReturnType == String;
        assert bound() == "hello";
    }

    static class Box<Element> {
        Element echo(Element input) = input;

        function Element(Element) getIdentity() = identity;
    }

    void shouldResolveGenericTypes() {
        Box<String> box = new Box<String>();
        function String(String) bound = box.echo;
        assert bound.params[0].ParamType == String;
        assert bound.returns[0].ReturnType == String;
        assert String name := bound.params[0].hasName();
        assert name == "input";
        assert !bound.returns[0].hasName();

        Box<Int> numbers = new Box<Int>();
        function Int(Int) numeric = numbers.echo;
        assert numeric.params[0].ParamType == Int;
        assert numeric.returns[0].ReturnType == Int;
    }

    static <Element> Element identity(Element value) = value;

    void shouldResolveFormalTypes() {
        function String(String) text = identity;
        assert text.params.size == 1;
        assert !text.params[0].formal;
        assert String name := text.params[0].hasName();
        assert name == "value";
        assert text.params[0].ParamType == String;
        assert text.returns[0].ReturnType == String;
        assert text("hello") == "hello";

        function Int(Int) number = identity;
        assert number.params[0].ParamType == Int;
        assert number.returns[0].ReturnType == Int;
        assert number(42) == 42;
    }

    void shouldResolveReceiverType() {
        val fn = new Box<String>().getIdentity();
        assert fn.params[0].ParamType == String;
        assert fn.returns[0].ReturnType == String;
    }

    static <First, Second> (Second, First) reverse(First a, Second b) = (b, a);

    void shouldResolveMultipleFormals() {
        function (Int, String) (String, Int) fn = reverse;
        assert fn.params.size == 2;
        assert fn.params[0].ParamType == String;
        assert fn.params[1].ParamType == Int;
        assert fn.returns[0].ReturnType == Int;
        assert fn.returns[1].ReturnType == String;
    }

    static <Element> Element[] copyOf(Element[] values) = values;

    void shouldResolveNestedTypes() {
        function String[](String[]) fn = copyOf;
        assert fn.params[0].ParamType == String[];
        assert fn.returns[0].ReturnType == String[];
    }

    static <Value> void shouldForwardFormalType(Value sample) {
        function Value(Value) fn = identity;
        assert fn.params[0].ParamType == Value;
        assert fn.returns[0].ReturnType == Value;
    }

    static void empty() {}

    void shouldReflectEmptySignature() {
        function void() fn = empty;
        assert fn.params.empty;
        assert fn.returns.empty;
        assert !fn.findParam("text");
        assert !fn.findReturn("label");
    }

    static Int combine(Int a, Int b, Int c, Int d) = a + b + c + d;

    void shouldMapPartialBindings() {
        function Int(Int, Int, Int, Int) original = combine;
        function Int(Int, Int) partial = original(1, _, 3, _);
        val params = partial.params;
        assert params.size == 2;
        assert params[0].ordinal == 0;
        assert params[1].ordinal == 1;
        assert String first := params[0].hasName();
        assert String second := params[1].hasName();
        assert first == "b";
        assert second == "d";

        function Int(Int) last = partial(2, _);
        assert last.params.size == 1;
        assert last.params[0].ordinal == 0;
        assert String remaining := last.params[0].hasName();
        assert remaining == "d";
        assert last.name == "combine";
        assert last.returns[0].ReturnType == Int;
        assert last(4) == 10;

        function Int(Int) other = partial(_, 4);
        assert String sibling := other.params[0].hasName();
        assert sibling == "b";
        assert partial.params.size == 2;
        assert original.params.size == 4;
        assert String initial := original.params[0].hasName();
        assert initial == "a";
    }

    void shouldCountRequiredAndDefaultParameters() {
        function void() noArgs = empty;
        assert noArgs.requiredParamCount == 0;
        assert noArgs.defaultParamCount == 0;

        function Int(Int, Int) sum = add;
        assert sum.requiredParamCount == 2;
        assert sum.defaultParamCount == 0;

        function (String, Int) (String, Int) fn = describe;
        assert fn.requiredParamCount == 1;
        assert fn.defaultParamCount == 1;

        function (String, Int) (Int) optional = fn("test", _);
        assert optional.requiredParamCount == 0;
        assert optional.defaultParamCount == 1;

        function (String, Int) (String) required = fn(_, 5);
        assert required.requiredParamCount == 1;
        assert required.defaultParamCount == 0;
    }

    void shouldRetainDefaultAfterBinding() {
        function (String, Int) (String, Int) fn = describe;
        function (String, Int) (Int) partial = fn("test", _);
        assert partial.params.size == 1;
        val param = partial.params[0];
        assert param.ordinal == 0;
        assert param.ParamType == Int;
        assert String name := param.hasName();
        assert name == "count";
        assert val count := param.defaultValue();
        assert count.is(Int);
        assert count == 3;
    }

    void shouldExcludeCapturedParameters(Int offset) {
        function Int(Int, Int) fn = (Int x, Int y) -> x + y + offset;
        assert fn.params.size == 2;
        assert String first := fn.params[0].hasName();
        assert first == "x";
        function Int(Int) partial = fn(2, _);
        assert partial.params.size == 1;
        assert partial.params[0].ordinal == 0;
        assert String name := partial.params[0].hasName();
        assert name == "y";
        assert partial(3) == offset + 5;
    }
}
