/**
 * Tests for reflection.Signature.
 */
class SignatureTests {
    void run() {
        shouldIdentifyFunction();
        shouldReflectParametersAndReturns();
        shouldResolveGenericTypes();
        shouldReflectEmptySignature();
        shouldMapPartialBindings();
        shouldRetainDefaultAfterBinding();
        shouldExcludeCapturedParameters(10);
        shouldRetainConditionalSignature();
        shouldRetainMethodSignature();
    }

    static Int add(Int a, Int b) = a + b;

    static conditional Int divide(Int a, Int b) {
        return b == 0 ? False : (True, a / b);
    }

    static class Item {
        Int value() = 42;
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

    static class Box<Element> {
        Element echo(Element input) = input;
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

    static void empty() {}

    void shouldReflectEmptySignature() {
        function void() fn = empty;
        assert fn.params.empty;
        assert fn.returns.empty;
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
