/**
 * Tests for reflection.Type.
 */
class TypeTests {

    void run() {
        shouldHaveForm();
        shouldHaveNoUnderlyingTypes();
        shouldHaveSingleUnderlyingType();
        shouldHaveMultipleUnderlyingTypes();
        shouldHaveZeroProperties();
        shouldHaveProperties();
        shouldHaveZeroConstants();
        shouldHaveConstants();
        shouldHaveMethods();
        shouldHaveFunctions();
        shouldHaveSingleConstructor();
        shouldHaveZeroChildTypes();
        shouldHaveChildTypes();
        shouldBeFromClass();
        shouldNotBeFromClass();
        shouldBeFromProperty();
        shouldNotBeFromProperty();
        shouldBeModifying();
        shouldNotBeModifying();
        shouldBeRelational();
        shouldNotBeRelational();
        shouldBeNamed();
        shouldNotBeNamed();
        shouldBeContained();
        shouldNotBeContained();
        shouldHaveAccess();
        shouldNotHaveAccess();
        shouldBeAnnotated();
        shouldResolveAnnotationDefaults();
        shouldNotBeAnnotated();
        shouldBeParameterized();
        shouldNotBeParameterized();
        shouldResolveFormalType();
        shouldBeRecursive();
        shouldNotBeRecursive();
        shouldBeExplicitlyImmutable();
        shouldNotBeExplicitlyImmutable();
        shouldPurify();
        shouldHaveTemplate();

        shouldBeIsA();
        shouldBeNullable();
        shouldNotBeNullable();
        shouldRecognizeInstances();
        shouldCastInstance();
        shouldRejectInvalidCast();
        shouldOrderInts();
        shouldOrderStrings();
        shouldNotOrderObject();
        shouldIdentifyHashableTypes();
        shouldHaveEmptyIterator();
        shouldRenderTypeName();
        shouldParameterize();

        shouldAddType();
        shouldOrType();
        shouldSubtractType();
    }

    typedef Int | String as TestType;

    typedef immutable String[] as ImmutableArray;

    typedef String | Int | Recursive[] as Recursive;

    static const TestA {
    }

    static const TestB(String s = "Foo", Int n = 0) extends TestA {

        static String Bar = "Bar";

        public void methodA() {
        }
        public void methodB() {
        }

        class TestC {
            String prop {
                String get() {
                    return "";
                }
                void set(String s) {
                }
            }
        }
    }

    static annotation TestAnnotation {
    }

    void shouldHaveForm() {
        Type type1 = String;
        Type type2 = TestType;
        assert type1.form == Class;
        assert type2.form == Union;
    }

    void shouldHaveNoUnderlyingTypes() {
        Type type = Int;
        assert type.underlyingTypes.empty;
    }

    void shouldHaveSingleUnderlyingType() {
        Type type = ImmutableArray;
        assert type.underlyingTypes.size == 1;
        assert type.underlyingTypes[0] == String[];
    }

    void shouldHaveMultipleUnderlyingTypes() {
        Type type = TestType;
        assert type.underlyingTypes.size == 2;
        assert type.underlyingTypes[0] == Int;
        assert type.underlyingTypes[1] == String;
    }

    void shouldHaveZeroProperties() {
        Type type = TestA;
        assert type.properties.empty;
    }

    void shouldHaveProperties() {
        Type type = TestB;
        assert type.properties.size == 2;
    }

    void shouldHaveZeroConstants() {
        Type type = TestA;
        assert type.constants.empty;
    }

    void shouldHaveConstants() {
        Type type = TestB;
        assert type.constants.size == 1;
    }

    void shouldHaveMethods() {
//        Type type = TestA;
//        assert !type.methods.empty;
// TODO requires Map support
//        assert !type.multimethods.empty;
    }

    void shouldHaveFunctions() {
//        Type type = TestA;
//        assert !type.functions.empty;
    }

    void shouldHaveSingleConstructor() {
//        Type type = TestA;
//        assert type.constructors.size == 1;
    }

    void shouldHaveZeroChildTypes() {
// TODO requires Map support
//        Type type = TestA;
//        assert type.childTypes.empty;
    }

    void shouldHaveChildTypes() {
// TODO requires Map support
//        Type type = TestB;
//        assert !type.childTypes.empty;
    }

    void shouldBeFromClass() {
        Type type = String;
        assert Class clz := type.fromClass();
        assert clz.toString() == "String";
    }

    void shouldNotBeFromClass() {
        Type type = TestType;
        assert !type.fromClass();
    }

    void shouldBeFromProperty() {
// TODO BuildContext.realizeRef() assert fails
//        TestB       b = new TestB();
//        TestB.TestC c = b.new TestC();
//        Ref<String> r = c.&prop;
//        assert &r.type.fromProperty();
    }

    void shouldNotBeFromProperty() {
        Type type = String;
        assert !type.fromProperty();
    }

    void shouldBeModifying() {
        Type type = ImmutableArray;
        assert Type underlying := type.modifying();
        assert underlying.isA(Array);
    }

    void shouldNotBeModifying() {
        Type type = String;
        assert !type.modifying();
    }

    void shouldBeRelational() {
        Type type = TestType;
        assert (Type t1, Type t2) := type.relational();
        assert t1 == Int;
        assert t2 == String;
    }

    void shouldNotBeRelational() {
        Type type = String;
        assert !type.relational();
    }

    void shouldBeNamed() {
        Type type = String;
        assert String name := type.named();
        assert name == "String";
    }

    void shouldNotBeNamed() {
        // TODO not sure how to get an un-named type
    }

    void shouldBeContained() {
        Type type = TestB.TestC;
        assert Type parent := type.contained();
        assert parent == TestB;
    }

    void shouldNotBeContained() {
        Type type = String;
        assert !type.contained();
    }

    void shouldHaveAccess() {
        Type type = String;
        assert Class clz := type.fromClass();
        check(clz.ProtectedType, Protected);
        check(clz.PrivateType, Private);
        check(clz.StructType, Struct);

        void check(Type view, ecstasy.reflect.Access expected) {
            assert view.form == Access;
            assert ecstasy.reflect.Access access := view.accessSpecified();
            assert access == expected;
        }
    }

    void shouldNotHaveAccess() {
        Type type = String;
        assert !type.accessSpecified();
    }

    void shouldBeAnnotated() {
        class Foo {}
        Foo foo = new @TestAnnotation Foo();
        Type type = &foo.type;
        assert ecstasy.reflect.Annotation ann := type.annotated();
    }

    void shouldResolveAnnotationDefaults() {
        annotation WithDefaults(String s, Int n = 10, Char c = 'a');
        class Foo {}

        check(new @WithDefaults("foo") Foo(), 'a');
        check(new @WithDefaults("foo", c='b') Foo(), 'b');

        void check(Foo foo, Char expected) {
            Type type = &foo.type;
            assert ecstasy.reflect.Annotation ann := type.annotated();
            val args = ann.arguments;
            assert args.size == 3;
            assert args[0].value.as(String) == "foo";
            assert args[1].value.as(Int) == 10;
            assert args[2].value.as(Char) == expected;
        }
    }

    void shouldNotBeAnnotated() {
        Type type = String;
        assert !type.annotated();
    }

    void shouldBeParameterized() {
        Type type = Map<String, Int>;
        assert Type[] params := type.parameterized();
        assert params.size == 2;
        assert params[0] == String;
        assert params[1] == Int;
    }

    void shouldNotBeParameterized() {
        Type type = String;
        assert !type.parameterized();
    }

    void shouldResolveFormalType() {
        Type type = Map<String, Int>;
        assert Type key := type.resolveFormalType("Key");
        assert key == String;
        assert Type value := type.resolveFormalType("Value");
        assert value == Int;
        assert !type.resolveFormalType("Missing");
    }

    void shouldBeRecursive() {
// TODO RecursiveTypeConstant.getDefiningConstant() throws IllegalState
//        Type type = Recursive;
//        assert type.recursive;
    }

    void shouldNotBeRecursive() {
        Type type = Int;
        assert !type.recursive;
    }

    void shouldBeExplicitlyImmutable() {
        immutable Array<String> array = [];
        assert &array.type.explicitlyImmutable;
    }

    void shouldNotBeExplicitlyImmutable() {
        Type type = Int;
        assert !type.explicitlyImmutable;
    }

    void shouldPurify() {
        // TODO not implementation in xRTType to copy
    }

    void shouldHaveTemplate() {
        Type type = String;
        ecstasy.reflect.TypeTemplate template = type.template;
        assert template.name == "text.String";
        assert template.form == type.form;
    }

    void shouldBeIsA() {
        assert testIsA(String, Int) == False;
        assert testIsA(Int, Number);
    }

    Boolean testIsA(Type type, Type other) {
        return type.isA(other);
    }

    void shouldBeNullable() {
        Type type = String?;
        assert Type underlying := type.isNullable();
        assert underlying == String;
    }

    void shouldNotBeNullable() {
        Type type = String;
        assert !type.isNullable();
    }

    void shouldRecognizeInstances() {
        Type type = String;
        assert type.isInstance("abc");
        assert !type.isInstance(42);

        Int n = 1;
        Type union = TestType;
        assert union.isInstance(n);
        assert union.isInstance("abc");
        assert !union.isInstance(True);
    }

    void shouldCastInstance() {
        Type type = String;
        Object value = "abc";
        assert type.cast(value).as(String) == "abc";
    }

    void shouldRejectInvalidCast() {
        Type type = String;
        try {
            type.cast(42);
            assert False;
        } catch (ecstasy.reflect.InvalidType e) {
        }
    }

    void shouldOrderInts() {
        Type<Int> type = Int;
        assert Type<Int>.Orderer compare := type.ordered();
        assert compare(1, 2) == Lesser;
        assert compare(2, 2) == Equal;
        assert compare(3, 2) == Greater;
    }

    void shouldOrderStrings() {
        Type<String> type = String;
        assert Type<String>.Orderer compare := type.ordered();
        assert compare("a", "b") == Lesser;
        assert compare("b", "b") == Equal;
        assert compare("c", "b") == Greater;
    }

    void shouldNotOrderObject() {
        Type type = Object;
        assert !type.ordered();
    }

    void shouldIdentifyHashableTypes() {
        Type type = String;
        assert type.hashed();
        type = Object;
        assert !type.hashed();
    }

    void shouldHaveEmptyIterator() {
        Type type = String;
        assert !type.emptyIterator.next();
    }

    void shouldRenderTypeName() {
        Type type = String;
        assert type.estimateStringLength() > 0;
        assert type.toString() == "String";
    }

    void shouldParameterize() {
        Type type   = Array;
        Type result = type.parameterize();
        assert result == Array<Object>;

        result = type.parameterize([String]);
        assert result == Array<String>;

        type = Map;
        result = type.parameterize([Int, String]);
        assert result == Map<Int, String>;
    }

    void shouldAddType() {
        Type type1  = String;
        Type type2  = Nullable;
        Type result = type1 + type2;
        assert result.form == Intersection;
        assert result.underlyingTypes.size == 2;
        assert result.underlyingTypes[0] == String;
        assert result.underlyingTypes[1] == Nullable;
    }

    void shouldOrType() {
        Type type1  = String;
        Type type2  = Nullable;
        Type result = type1 | type2;
        assert result.form == Union;
        assert result.underlyingTypes.size == 2;
        assert result.underlyingTypes[0] == String;
        assert result.underlyingTypes[1] == Nullable;
    }

    void shouldSubtractType() {
        Type type1  = String?;
        Type type2  = Nullable;
        Type result = type1 - type2;
        assert result.form == Difference;
        assert result.underlyingTypes.size == 2;
        assert result.underlyingTypes[0] == String?;
        assert result.underlyingTypes[1] == Nullable;
    }
}
