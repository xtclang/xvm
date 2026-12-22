/**
 * Tests for reflection.MultiMethodTemplate.
 */
class MultiMethodTemplateTests {
    import ecstasy.reflect.MethodTemplate;
    import ecstasy.reflect.MultiMethodTemplate;

    void run() {
        shouldContainSingleMethod();
        shouldGroupOverloadsByName();
    }

    static interface Writer {
        void write(String text);
        void write(Boolean flag);
        void flush();
    }

    MultiMethodTemplate multiMethodFor(String name) {
        Type type = Writer;
        assert Class clz := type.fromClass();
        for (val multi : clz.baseTemplate.multimethods) {
            if (multi.name == name) {
                return multi;
            }
        }
        assert False;
    }

    void shouldContainSingleMethod() {
        MultiMethodTemplate multi = multiMethodFor("flush");
        MethodTemplate[] methods = multi.children();
        assert methods.size == 1;
        assert methods[0].name == "flush";
        assert methods[0].parameters.empty;
        assert methods[0].parent.path == multi.path;
    }

    void shouldGroupOverloadsByName() {
        MultiMethodTemplate multi = multiMethodFor("write");
        MethodTemplate[] methods = multi.children();
        assert methods.size == 2;

        Boolean foundString  = False;
        Boolean foundBoolean = False;
        for (MethodTemplate method : methods) {
            assert method.name == "write";
            assert method.parent.path == multi.path;
            val params = method.parameters;
            assert params.size == 1;
            String typeName = params[0].type.toString();
            foundString  |= typeName == "String";
            foundBoolean |= typeName == "Boolean";
        }
        assert foundString && foundBoolean;
    }
}
