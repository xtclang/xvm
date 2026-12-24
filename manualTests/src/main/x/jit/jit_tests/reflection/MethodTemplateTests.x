/**
 * Tests for reflection.MethodTemplate.
 */
class MethodTemplateTests {
    import ecstasy.reflect.MethodTemplate;

    void run() {
        shouldDescribeMethod();
        shouldDescribeAbstractMethod();
        shouldIdentifyConstructor();
        shouldDescribeSignature();
        shouldDescribeParent();
    }

    static interface Resettable {
        void reset();
    }

    static class Item(String title) implements Resettable {
        @Override
        void reset() {
            title = "";
        }

        (String, Boolean) describe(String prefix, Boolean active, String suffix) {
            return prefix + title + suffix, active;
        }
    }

    MethodTemplate methodFor(Type type, String name) {
        assert Class clz := type.fromClass();
        for (val multi : clz.baseTemplate.multimethods) {
            if (multi.name == name) {
                val methods = multi.children();
                assert methods.size == 1;
                return methods[0];
            }
        }
        assert False;
    }

    void shouldDescribeMethod() {
        MethodTemplate method = methodFor(Item, "reset");
        assert method.name == "reset";
        assert !method.isConstructor;
        assert method.hasCode;
        assert method.parameters.empty;
        assert method.returns.empty;
        assert method.annotations.size == 1;
    }

    void shouldDescribeAbstractMethod() {
        MethodTemplate method = methodFor(Resettable, "reset");
        assert !method.hasCode;
        assert method.annotations.empty;
    }

    void shouldIdentifyConstructor() {
        MethodTemplate ctor = methodFor(Item, "construct");
        assert ctor.isConstructor;
        assert ctor.parameters.size == 1;
    }

    void shouldDescribeSignature() {
        MethodTemplate method = methodFor(Item, "describe");
        val params = method.parameters;
        assert params.size == 3;
        assert params[0].name == "prefix";
        assert params[1].name == "active";
        assert params[2].name == "suffix";

        val results = method.returns;
        assert results.size == 2;
        assert results[0].name == Null;
        assert results[0].type.name == "text.String";
        assert results[1].type.name == params[1].type.name;
    }

    void shouldDescribeParent() {
        MethodTemplate method = methodFor(Item, "reset");
        assert method.parent.name == method.name;
        assert method.path == method.parent.path + "()";
    }
}
