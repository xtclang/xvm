/**
 * Tests for reflection.TypeParameter.
 */
class TypeParameterTests {
    import ecstasy.reflect.TypeParameter;
    import ecstasy.reflect.TypeTemplate;

    void run() {
        shouldDescribeParameter();
        shouldCopyParameter();
        shouldNarrowParameter();
        shouldRejectUnrelatedType();
    }

    TypeTemplate templateFor(Type type) {
        return type.template;
    }

    void shouldDescribeParameter() {
        TypeParameter param = new TypeParameter("Element", templateFor(Number));
        assert param.name == "Element";
        assert param.type == templateFor(Number);
    }

    void shouldCopyParameter() {
        TypeParameter original = new TypeParameter("Element", templateFor(Number));
        TypeParameter copy     = new TypeParameter(original, original.type);
        assert copy.name == original.name;
        assert copy.type == original.type;
    }

    void shouldNarrowParameter() {
        TypeParameter original = new TypeParameter("Element", templateFor(Number));
        TypeParameter copy     = new TypeParameter(original, templateFor(Int));
        assert copy.name == original.name;
        assert copy.type == templateFor(Int);
        assert original.type == templateFor(Number);
    }

    void shouldRejectUnrelatedType() {
        TypeParameter original = new TypeParameter("Element", templateFor(Number));
        try {
            new TypeParameter(original, templateFor(String));
        } catch (IllegalState e) {
            return;
        }
        assert False;
    }
}
