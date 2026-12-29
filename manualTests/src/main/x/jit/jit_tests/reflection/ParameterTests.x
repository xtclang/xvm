/**
 * Tests for reflection.Parameter.
 */
class ParameterTests {
    void run() {
        shouldReflectParameterMetadata();
        shouldIdentifyFormalParameter();
        shouldIdentifyDefaultValues();
        shouldIdentifyNullableDefault();
        shouldIdentifyBooleanDefaults();
        shouldIdentifyEnumDefault();
        shouldIdentifyNumericDefaults();
        shouldRetainDefaultAfterBinding();
        shouldFormatParameter();
    }

    static void configure(String name, Int count = 3, String label = "test", Char separator = ':') {}

    void shouldReflectParameterMetadata() {
        val params = configure.params;
        assert params.size == 4;
        assert params[0].ordinal == 0;
        assert params[0].ParamType == String;
        assert !params[0].formal;
        assert String first := params[0].hasName();
        assert first == "name";
        assert !params[0].defaultValue();
        assert params[1].ordinal == 1;
        assert params[1].ParamType == Int;
        assert String second := params[1].hasName();
        assert second == "count";
    }

    static <T> T identity(T value) = value;

    void shouldIdentifyFormalParameter() {
        val formal = identity.params[0];
        assert formal.formal;
        assert formal.ordinal == 0;
        assert String name := formal.hasName();
        assert name == "T";
        assert !formal.defaultValue();
        assert !identity.params[1].formal;

        function String(String) fn = identity;
        val param = fn.params[0];
        assert !param.formal;
        assert param.ordinal == 0;
        assert param.ParamType == String;
        assert String valueName := param.hasName();
        assert valueName == "value";
    }

    // TODO this method is here because nParameter does not correctly work for primitive defaults,
    //   it always returns the boxed default in ctx.o0 instead of using the primitive context fields
    static Object defaultOf(Parameter param) {
        assert val value := param.defaultValue();
        return value;
    }

    void shouldIdentifyDefaultValues() {
        val params = configure.params;
        Int count = defaultOf(params[1]).as(Int);
        assert count == 3;
        String label = defaultOf(params[2]).as(String);
        assert label == "test";
        Char separator = defaultOf(params[3]).as(Char);
        assert separator == ':';
    }

    static void optional(String? required, String? text = Null) {}

    void shouldIdentifyNullableDefault() {
        assert !optional.params[0].defaultValue();
        assert val text := optional.params[1].defaultValue();
        assert text == Null;
    }

    static void flags(Boolean enabled = True, Boolean verbose = False) {}

    void shouldIdentifyBooleanDefaults() {
        Boolean enabled = defaultOf(flags.params[0]).as(Boolean);
        assert enabled;
        Boolean verbose = defaultOf(flags.params[1]).as(Boolean);
        assert !verbose;
    }

    enum Mode {Read, Write}

    static void open(Mode mode = Mode.Write) {}

    void shouldIdentifyEnumDefault() {
        Mode mode = defaultOf(open.params[0]).as(Mode);
        assert mode == Mode.Write;
    }

    static void numbers(UInt8 code = 250, Float64 ratio = -1.5, Dec64 price = 2.75) {}

    void shouldIdentifyNumericDefaults() {
        UInt8 code = defaultOf(numbers.params[0]).as(UInt8);
        assert code == 250;
        Float64 ratio = defaultOf(numbers.params[1]).as(Float64);
        assert ratio == -1.5;
        Dec64 price = defaultOf(numbers.params[2]).as(Dec64);
        assert price == 2.75;
    }

    void shouldRetainDefaultAfterBinding() {
        function void(Int, String, Char) partial = configure("item", _, _, _);
        val param = partial.params[0];
        assert param.ordinal == 0;
        assert String name := param.hasName();
        assert name == "count";
        assert val count := param.defaultValue();
        assert count.is(Int);
        assert count == 3;
    }

    void shouldFormatParameter() {
        checkFormat(configure.params[0], "String name");
        checkFormat(configure.params[1], "Int count");
        function String(String) fn = identity;
        checkFormat(fn.params[0], "String value");
    }

    void checkFormat(Parameter param, String expected) {
        StringBuffer buf = new StringBuffer();
        param.appendTo(buf);
        assert buf.toString() == expected;
        assert param.estimateStringLength() == expected.size;
        assert param.toString() == expected;
    }
}
