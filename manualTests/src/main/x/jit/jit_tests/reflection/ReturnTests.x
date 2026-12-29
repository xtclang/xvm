import ecstasy.reflect.Return;

/**
 * Tests for reflection.Return.
 */
class ReturnTests {
    void run() {
        shouldIdentifyNamedReturns();
        shouldIdentifyUnnamedReturn();
        shouldIdentifyConditionalReturns();
        shouldResolveGenericReturn();
        shouldFormatReturns();
    }

    static (String label, Int count) describe(String text) = (text, text.size);

    static Int length(String text) = text.size;

    static conditional Int divide(Int a, Int b) {
        return b == 0 ? False : (True, a / b);
    }

    static <T> T identity(T value) = value;

    void shouldIdentifyNamedReturns() {
        val results = describe.returns;
        assert results.size == 2;
        assert results[0].ordinal == 0;
        assert results[0].ReturnType == String;
        assert String first := results[0].hasName();
        assert first == "label";

        assert results[1].ordinal == 1;
        assert results[1].ReturnType == Int;
        assert String second := results[1].hasName();
        assert second == "count";
    }

    void shouldIdentifyUnnamedReturn() {
        val result = length.returns[0];
        assert result.ordinal == 0;
        assert result.ReturnType == Int;
        assert !result.hasName();
    }

    void shouldIdentifyConditionalReturns() {
        val results = divide.returns;
        assert results.size == 2;
        assert results[0].ordinal == 0;
        assert results[0].ReturnType == Boolean;
        assert results[1].ordinal == 1;
        assert results[1].ReturnType == Int;
    }

    void shouldResolveGenericReturn() {
        function String(String) text = identity;
        function Int(Int) number = identity;
        assert text.returns[0].is(Return<String>);
        assert text.returns[0].ReturnType == String;
        assert number.returns[0].is(Return<Int>);
        assert number.returns[0].ReturnType == Int;
    }

    void shouldFormatReturns() {
        checkFormat(describe.returns[0], "String label");
        checkFormat(describe.returns[1], "Int count");
        checkFormat(length.returns[0], "Int");
        function String(String) text = identity;
        checkFormat(text.returns[0], "String");
    }

    void checkFormat(Return result, String expected) {
        StringBuffer buf = new StringBuffer();
        result.appendTo(buf);
        assert buf.toString() == expected;
        assert result.estimateStringLength() == expected.size;
        assert result.toString() == expected;
    }
}
