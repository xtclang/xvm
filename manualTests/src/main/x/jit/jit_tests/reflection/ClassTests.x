/**
 * Tests for reflection.Class.
 */
class ClassTests {

    void run() {
        shouldHaveNames();
        shouldHaveBaseTemplate();
        shouldIdentifyAbstractClasses();
        shouldIdentifySuperclass();
        shouldIdentifyImplementedInterface();
        shouldIdentifyIncorporatedMixin();
        shouldIdentifyAnnotation();
        shouldPreserveAnnotationArguments();
        shouldResolveSkippedAnnotationDefault();
        shouldResolveTrailingAnnotationDefaults();
        shouldIdentifyDerivation();
        shouldRejectUnrelatedClasses();
        shouldIdentifyVirtualChildren();
        shouldExposeAccessTypes();
        shouldReturnSingletonInstance();
        shouldReturnEnumValue();
        shouldNotBeSingleton();
        shouldReturnDefaultValue();
        shouldHaveNoDefaultValue();
        shouldRenderClassName();
    }

    static class Parent {
        class Child {}
    }

    static class Derived extends Parent implements Contract {
        @Override
        void test() {}
    }

    static class Grandchild extends Derived {}

    static interface Contract {
        void test();
    }

    static mixin Feature {}
    static class Featured incorporates Feature {}

    static annotation Marker {}
    static @Marker class Marked {}

    static annotation Label(String text, Int count = 10, Char suffix = '!');
    static @Label("test", 3, '?') class Labeled {}
    static @Label("test", suffix='?') class SkippedDefault {}
    static @Label("test") class TrailingDefaults {}

    Class classFor(Type type) {
        assert Class clz := type.fromClass();
        return clz;
    }

    void shouldHaveNames() {
        Class clz = classFor(String);
        assert clz.name == "String";
        assert clz.implicitName == "String";
        assert clz.displayName == "String";

        Class parent = classFor(Parent);
        assert parent.name == "Parent";
        assert parent.implicitName == Null;
    }

    void shouldHaveBaseTemplate() {
        Class clz = classFor(Parent);
        assert clz.present;
        assert clz.composition.is(ecstasy.reflect.ClassTemplate);
        assert clz.baseTemplate.name == "Parent";
        assert clz.toType() == Parent;
    }

    void shouldIdentifyAbstractClasses() {
        assert classFor(Contract).abstract;
        assert !classFor(Parent).abstract;
    }

    void shouldIdentifySuperclass() {
        Class derived = classFor(Derived);
        Class parent  = classFor(Parent);
        assert derived.extends(parent);
        assert !parent.extends(derived);
        assert !derived.extends(classFor(Contract));
    }

    void shouldIdentifyImplementedInterface() {
        Class contract = classFor(Contract);
        assert classFor(Derived).implements(contract);
        assert !classFor(Parent).implements(contract);
    }

    void shouldIdentifyIncorporatedMixin() {
        Class feature = classFor(Feature);
        assert classFor(Featured).incorporates(feature);
        assert !classFor(Parent).incorporates(feature);
    }

    void shouldIdentifyAnnotation() {
        Class marker = classFor(Marker);
        assert !classFor(Parent).annotatedBy(marker);
        assert ecstasy.reflect.AnnotationTemplate anno := classFor(Marked).annotatedBy(marker);
        assert anno.template == marker.baseTemplate;
    }

    void shouldPreserveAnnotationArguments() {
        assert val anno := classFor(Labeled).annotatedBy(classFor(Label));
        val args = anno.arguments;
        assert args.size == 3;
        assert args[0].value.as(String) == "test";
        assert args[1].value.as(Int) == 3;
        assert args[2].value.as(Char) == '?';
    }

    void shouldResolveSkippedAnnotationDefault() {
        assert val anno := classFor(SkippedDefault).annotatedBy(classFor(Label));
        val args = anno.arguments;
        assert args.size == 3;
        assert args[1].value.as(Int) == 10;
        assert args[2].value.as(Char) == '?';
    }

    void shouldResolveTrailingAnnotationDefaults() {
        assert val anno := classFor(TrailingDefaults).annotatedBy(classFor(Label));
        val args = anno.arguments;
        assert args.size == 3;
        assert args[0].value.as(String) == "test";
        assert args[1].value.as(Int) == 10;
        assert args[2].value.as(Char) == '!';
    }

    void shouldIdentifyDerivation() {
        Class derived = classFor(Derived);
        // TODO Enable when Class.equals() can compare canonicalParams with Map support.
        // assert derived.derivesFrom(derived);
        assert derived.derivesFrom(classFor(Parent));
        assert derived.derivesFrom(classFor(Contract));
        assert classFor(Featured).derivesFrom(classFor(Feature));
        assert classFor(Marked).derivesFrom(classFor(Marker));

        Class grandchild = classFor(Grandchild);
        assert grandchild.derivesFrom(classFor(Parent));
        assert grandchild.derivesFrom(classFor(Contract));
    }

    void shouldRejectUnrelatedClasses() {
        Class parent = classFor(Parent);
        assert !parent.derivesFrom(classFor(Derived));
        assert !parent.derivesFrom(classFor(Contract));
        assert !parent.derivesFrom(classFor(Feature));
        assert !parent.derivesFrom(classFor(Marker));
    }

    void shouldIdentifyVirtualChildren() {
        assert classFor(Parent.Child).virtualChild;
        assert !classFor(Parent).virtualChild;
    }

    void shouldExposeAccessTypes() {
        Class clz = classFor(String);
        assert !clz.PublicType.accessSpecified();
        assert ecstasy.reflect.Access prot := clz.ProtectedType.accessSpecified();
        assert prot == Protected;
        assert ecstasy.reflect.Access priv := clz.PrivateType.accessSpecified();
        assert priv == Private;
        assert ecstasy.reflect.Access structAccess := clz.StructType.accessSpecified();
        assert structAccess == Struct;
    }

    void shouldReturnSingletonInstance() {
        Class clz = classFor(SingletonService);
        assert Object instance := clz.isSingleton();
        Object expected = SingletonService;
        assert &instance == &expected;
    }

    void shouldReturnEnumValue() {
        Class clz = classFor(Color.Red);
        assert Object instance := clz.isSingleton();
        Object expected = Color.Red;
        assert &instance == &expected;
    }

    enum Color {Red, Blue}

    void shouldNotBeSingleton() {
        Class clz = classFor(Parent);
        assert !clz.isSingleton();
    }

    void shouldReturnDefaultValue() {
        Int n = 42;
        Class clz = &n.class;
        assert Object value := clz.defaultValue();
        assert value.as(Int) == 0;
    }

    void shouldHaveNoDefaultValue() {
        Class clz = classFor(Parent);
        assert !clz.defaultValue();
    }

    void shouldRenderClassName() {
        Class clz = classFor(String);
        assert clz.estimateStringLength() > 0;
        assert clz.toString() == "String";
    }

    // TODO canonicalParams requires Map support
    // TODO childClasses and formalTypes are excluded from JIT compilation
}
