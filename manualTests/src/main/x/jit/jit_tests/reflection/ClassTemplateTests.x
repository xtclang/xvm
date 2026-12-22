/**
 * Tests for reflection.ClassTemplate.
 */
class ClassTemplateTests {
    import ecstasy.reflect.ClassTemplate;

    void run() {
        shouldHaveNames();
        shouldDescribeClass();
        shouldIdentifySingleton();
        shouldIdentifyDefaultValue();
        shouldListChildClasses();
        shouldListProperties();
        shouldListMultiMethods();
        shouldDescribeTypeParameters();
        shouldDescribeSuperclass();
    }

    static class Parent {
        Int count = 0;

        void increment() {
            count++;
        }

        class Child {}
    }

    static class Derived extends Parent {}

    static class Box<Element extends Number> {}

    ClassTemplate templateFor(Type type) {
        assert Class clz := type.fromClass();
        return clz.baseTemplate;
    }

    void shouldHaveNames() {
        ClassTemplate template = templateFor(String);
        assert template.name == "String";
        assert template.implicitName == "String";
        assert template.displayName == "String";
        assert template.estimateStringLength() > 0;
        assert template.toString() == "String";
        assert templateFor(Parent).implicitName == Null;
    }

    void shouldDescribeClass() {
        ClassTemplate template = templateFor(Parent);
        assert template.baseTemplate.name == "Parent";
        assert template.type.form == Class;
        assert template.isStatic;
        assert !template.synthetic;
        assert !template.fromProperty();
        assert !template.deannotate();
    }

    void shouldIdentifySingleton() {
        assert templateFor(SingletonService).singleton;
        assert !templateFor(Parent).singleton;
    }

    void shouldIdentifyDefaultValue() {
        assert templateFor(Int).hasDefault;
        assert !templateFor(Parent).hasDefault;
    }

    void shouldListChildClasses() {
        ClassTemplate template = templateFor(Parent);
        assert !template.virtualChild;
        assert template.classes.size == 1;
        ClassTemplate child = template.classes[0];
        assert child.name == "Child";
        assert child.virtualChild;
        assert !child.isStatic;
        assert val parent ?= child.parent;
        assert parent.name == template.name;
        assert child.classes.empty;
    }

    void shouldListProperties() {
        ClassTemplate template = templateFor(Parent);
        assert template.properties.size == 1;
        assert template.properties[0].name == "count";
        assert templateFor(Derived).properties.empty;
    }

    void shouldListMultiMethods() {
        for (val method : templateFor(Parent).multimethods) {
            if (method.name == "increment") {
                return;
            }
        }
        assert False;
    }

    void shouldDescribeTypeParameters() {
        assert templateFor(Parent).typeParams.empty;
        val params = templateFor(Box<Int>).typeParams;
        assert params.size == 1;
        assert params[0].name == "Element";
        assert params[0].type.name == "numbers.Number";
    }

    void shouldDescribeSuperclass() {
        val contribs = templateFor(Derived).contribs;
        assert contribs.size == 1;
        assert contribs[0].action == Extends;
        assert contribs[0].ingredient.name == templateFor(Parent).type.name;
    }

    // TODO nClassTemplate.sourceInfo$get reads the source path as an integer
    // void shouldHaveSourceInfo() {
    //     assert val info ?= templateFor(Parent).sourceInfo;
    //     assert info.sourceFile.endsWith("ClassTemplateTests.x");
    //     assert info.lineNumber > 0;
    // }
}
