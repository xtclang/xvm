/**
 * Tests for reflection.ParameterTemplate.
 */
class ParameterTemplateTests {
    import ecstasy.reflect.MethodTemplate;
    import ecstasy.reflect.ParameterTemplate;

    void run() {
        shouldDescribeRequiredParameter();
        shouldDescribeDefaultParameter();
        shouldDescribeTypeParameter();
        shouldDistinguishNullDefault();
        shouldDescribeConditionalReturns();
        shouldFormatUnnamedReturn();
    }

    static interface Lookup {
        conditional String find(String key, Boolean ignoreCase = False);
        <Value> Value lookup(Value fallback, String? key = Null);
    }

    MethodTemplate methodFor(String name) {
        Type type = Lookup;
        assert Class clz := type.fromClass();
        for (val multi : clz.baseTemplate.multimethods) {
            if (multi.name == name) {
                return multi.children()[0];
            }
        }
        assert False;
    }

    void shouldDescribeRequiredParameter() {
        ParameterTemplate key = methodFor("find").parameters[0];
        assert key.name == "key";
        assert key.index == 0;
        assert key.category == RegularParameter;
        assert key.defaultValue == Null;
        assert key.type.name == "text.String";
        assert key.type.form == Class;
        assert key.toString() == "String key";
    }

    void shouldDescribeDefaultParameter() {
        ParameterTemplate flag = methodFor("find").parameters[1];
        assert flag.name == "ignoreCase";
        assert flag.index == 1;
        assert flag.category == DefaultParameter;
        assert flag.defaultValue.as(Boolean) == False;
        assert flag.type.toString() == "Boolean";
        assert flag.toString() == "Boolean ignoreCase = False";
    }

    void shouldDescribeTypeParameter() {
        ParameterTemplate formal = methodFor("lookup").parameters[0];
        assert formal.index == 0;
        assert formal.category == TypeParameter;
        assert formal.defaultValue == Null;
    }

    void shouldDistinguishNullDefault() {
        val params = methodFor("lookup").parameters;
        assert params[1].category == RegularParameter;
        assert params[1].defaultValue == Null;
        assert params[2].category == DefaultParameter;
        assert params[2].defaultValue == Null;
    }

    void shouldDescribeConditionalReturns() {
        val results = methodFor("find").returns;
        assert results.size == 2;
        assert results[0].name == Null;
        assert results[0].index == 0;
        assert results[0].category == ConditionalReturn;
        assert results[0].defaultValue == Null;
        assert results[0].type.toString() == "Boolean";
        assert results[1].name == Null;
        assert results[1].index == 1;
        assert results[1].category == RegularReturn;
        assert results[1].defaultValue == Null;
        assert results[1].type.name == "text.String";
    }

    void shouldFormatUnnamedReturn() {
        ParameterTemplate result = methodFor("find").returns[1];
        assert result.estimateStringLength() == result.type.estimateStringLength();
        assert result.toString() == "String";
    }
}
