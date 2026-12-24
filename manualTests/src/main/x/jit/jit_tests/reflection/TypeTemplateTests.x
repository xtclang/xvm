/**
 * Tests for reflection.TypeTemplate.
 */
class TypeTemplateTests {
    import ecstasy.reflect.TypeTemplate;

    void run() {
        shouldDescribeClass();
        shouldRecognizeSubtypes();
        shouldDescribeUnion();
        shouldDescribeIntersection();
        shouldDescribeDifference();
        shouldDescribeImmutableType();
        shouldIdentifyParent();
        shouldDescribeAccess();
        shouldDescribeAnnotation();
        shouldParameterize();
        shouldUseCanonicalParameters();
        shouldRejectRepeatedParameterization();
    }

    static class Parent {
        class Child {}
    }

    static annotation Marker {}

    TypeTemplate templateFor(Type type) {
        return type.template;
    }

    void shouldDescribeClass() {
        TypeTemplate template = templateFor(String);
        assert template.form == Class;
        assert template.name == "text.String";
        assert template.desc.endsWith("String");
        assert template.underlyingTypes.empty;
        assert ecstasy.reflect.ClassTemplate.Composition composition := template.fromClass();
        assert composition.baseTemplate.name == "String";
        assert template.toString() == "String";
        assert !template.fromProperty();
        assert !template.modifying();
        assert !template.relational();
        assert !template.contained();
        assert !template.accessSpecified();
        assert !template.annotated();
        assert !template.parameterized();
        assert !template.recursive;
        assert !template.explicitlyImmutable;
    }

    void shouldRecognizeSubtypes() {
        TypeTemplate integer = templateFor(Int);
        TypeTemplate number = templateFor(Number);
        assert integer == templateFor(Int);
        assert integer.isA(number);
        assert !number.isA(integer);
        assert !integer.isA(templateFor(String));
    }

    void shouldDescribeUnion() {
        TypeTemplate union = templateFor(Int | String);
        assert union.form == Union;
        assert union.name == Null;
        assert !union.fromClass();
        assert (TypeTemplate left, TypeTemplate right) := union.relational();
        assert left.name == templateFor(Int).name;
        assert right.name == templateFor(String).name;
        assert union.underlyingTypes.size == 2;
        assert union.underlyingTypes[0] == left;
        assert union.underlyingTypes[1] == right;
    }

    void shouldDescribeIntersection() {
        Type string = String;
        Type nullable = Nullable;
        TypeTemplate template = templateFor(string + nullable);
        assert template.form == Intersection;
        assert (TypeTemplate left, TypeTemplate right) := template.relational();
        assert left == string.template;
        assert right == nullable.template;
    }

    void shouldDescribeDifference() {
        Type optional = String?;
        Type nullable = Nullable;
        TypeTemplate template = templateFor(optional - nullable);
        assert template.form == Difference;
        assert (TypeTemplate left, TypeTemplate right) := template.relational();
        assert left == optional.template;
        assert right == nullable.template;
    }

    void shouldDescribeImmutableType() {
        TypeTemplate template = templateFor(immutable String[]);
        assert template.form == Immutable;
        assert template.explicitlyImmutable;
        assert TypeTemplate underlying := template.modifying();
        assert underlying.isA(templateFor(String[]));
        assert template.underlyingTypes.size == 1;
        assert template.underlyingTypes[0] == underlying;
    }

    void shouldIdentifyParent() {
        TypeTemplate child = templateFor(Parent.Child);
        assert child.form == Child;
        assert child.name == "Child";
        assert TypeTemplate parent := child.contained();
        assert parent.name == templateFor(Parent).name;
    }

    void shouldDescribeAccess() {
        Type type = String;
        assert Class clz := type.fromClass();
        TypeTemplate template = templateFor(clz.PrivateType);
        assert template.form == Access;
        assert ecstasy.reflect.Access access := template.accessSpecified();
        assert access == Private;
    }

    void shouldParameterize() {
        Type type = Array;
        assert Class clz := type.fromClass();
        TypeTemplate array = clz.baseTemplate.type;
        TypeTemplate strings = array.parameterize([templateFor(String)]);
        assert TypeTemplate[] params := strings.parameterized();
        assert params.size == 1 && params[0] == templateFor(String);
        assert strings.isA(templateFor(Array<String>));
        assert !strings.isA(templateFor(Array<Int>));
    }

    void shouldUseCanonicalParameters() {
        Type type = Array;
        assert Class clz := type.fromClass();
        TypeTemplate array = clz.baseTemplate.type;
        TypeTemplate canonical = array.parameterize();
        assert TypeTemplate[] params := canonical.parameterized();
        assert params.size == 1 && params[0] == templateFor(Object);
        assert canonical == templateFor(Array<Object>);
        assert canonical == array.parameterize([]);
    }

    void shouldRejectRepeatedParameterization() {
        TypeTemplate strings = templateFor(Array<String>);
        assert TypeTemplate[] params := strings.parameterized();
        assert params.size == 1 && params[0] == templateFor(String);
        try {
            strings.parameterize([templateFor(Int)]);
            assert False;
        } catch (ecstasy.reflect.InvalidType e) {
        }
    }

    void shouldDescribeAnnotation() {
        class Foo {}
        Foo foo = new @Marker Foo();
        TypeTemplate template = templateFor(&foo.type);
        assert template.form == Annotated;
        assert ecstasy.reflect.AnnotationTemplate anno := template.annotated();
        assert anno.template.name == "Marker";
        assert anno.arguments.empty;
    }
}
