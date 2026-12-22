/**
 * Tests for reflection.TypedefTemplate.
 */
class TypedefTemplateTests {
    import ecstasy.reflect.TypedefTemplate;
    import ecstasy.reflect.TypeTemplate;

    void run() {
        shouldDescribeTypedef();
        shouldReferToClass();
        shouldPreserveTypeArguments();
        shouldReferToUnion();
    }

    static class Aliases {
        typedef String as Title;
        typedef Array<String> as Titles;
        typedef String | Boolean as Value;
    }

    TypedefTemplate typedefFor(String name) {
        Type type = Aliases;
        assert Class clz := type.fromClass();
        for (val child : clz.baseTemplate.children()) {
            if (child.name == name) {
                assert child.is(TypedefTemplate);
                return child;
            }
        }
        assert False;
    }

    void shouldDescribeTypedef() {
        TypedefTemplate title = typedefFor("Title");
        assert val parent ?= title.parent;
        assert parent.name == "Aliases";
        assert title.path == parent.path + ".Title";
        assert title.children().empty;
    }

    void shouldReferToClass() {
        TypeTemplate target = typedefFor("Title").referredToType;
        assert target.form == Class;
        assert target.name == "text.String";
    }

    void shouldPreserveTypeArguments() {
        TypeTemplate target = typedefFor("Titles").referredToType;
        Type expected = Array<String>;
        assert target == expected.template;
        assert TypeTemplate[] params := target.parameterized();
        assert params.size == 1;
        assert params[0] == typedefFor("Title").referredToType;
    }

    void shouldReferToUnion() {
        TypeTemplate target = typedefFor("Value").referredToType;
        assert target.form == Union;
        Type expected = String | Boolean;
        assert target == expected.template;
    }
}
