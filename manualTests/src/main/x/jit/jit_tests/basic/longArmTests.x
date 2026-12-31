package longArmTests {

    import ecstasy.TypeMismatch;

    void run() {
        testSimple();
        testNullableElement();
        // testPartialSpecialization();
        // testDependentWidening();
        testConditionalMixin();
        testFormalReturnType();
        testClasses();
    }

    void testSimple() {
        Bag<String> bagS = new Bag("hello");
        assert bagS.get() == "hello";

        Bag<Int> bagI = new Bag(42);
        assert bagI.get() == 42;

        Bag<Object> asBagObj(Bag bag) = bag;

        Bag<Object> b1 = asBagObj(bagS);
        Bag<Object> b2 = asBagObj(bagI);
        assert b1.get().as(String) == "hello";
        assert b2.get().as(Int64)  == 42;
        b1.set("bye");
        b2.set(Int:99);
        assert b1.get().as(String) == "bye";
        assert b2.get().as(Int64)  == 99;

        try {
            b2.set(97);
            assert as "expected TypeMismatch";
        } catch (TypeMismatch e) {
            assert b2.get().as(Int64) == 99;
        }
    }

    void testNullableElement() {
        Bag<Int?> bag = new Bag<Int?>(Null);
        assert bag.get() == Null;
        bag.set(Int:42);
        assert bag.get() == 42;

        Bag<Object> view = bag;
        view.set(Null);
        assert bag.get() == Null;
    }

    void testPartialSpecialization() {
        // TODO support widening Pair<Int, Int> to Pair<Object, Int>;
        //      the interpreter returns 2; the JIT throws VerifyError
        Pair<Int, Int> pair = new Pair(1, 2);
        assert read(pair) == 2;

        Int read(Pair<Object, Int> pair) = pair.right;

        class Pair<L, R>(L left, R right) {}
    }

    void testDependentWidening() {
        // TODO the JIT omits iNarrow<Object, Int> from Narrow<Int, Int>, causing
        //      IncompatibleClassChangeError when read() accesses the value
        Narrow<Int, Int> narrow = new Narrow(42);
        assert read(narrow) == 42;

        Int read(Narrow<Object, Int> view) = view.value;

        class Narrow<Wide, Value extends Wide>(Value value) {}
    }

    void testConditionalMixin() {
        HBag<Object> asHBagObj(HBag bag) = bag;

        HBag<String> bagS = new HBag("hello");
        assert bagS.get() == "hello";
        assert bagS.hash() == "hello".hashCode();

        Int value = 42;
        HBag<Int> bagI = new HBag(value);
        assert bagI.get() == value;
        assert bagI.hash() == value.hashCode();

        HBag<Object> view = asHBagObj(bagI);
        assert view.get().as(Int) == value;

        Simple simple = new Simple("hello");
        HBag<Simple> bagSimple = new HBag(simple);
        assert bagSimple.get() == simple;
    }

    void testFormalReturnType() {
        Index<String> index = new Index(["one", "two"]);
        assert index.first() == "one";

        class Index<Key>(Key[] keys)
                incorporates conditional Hasher<Key extends immutable Hashable> {
            Key[] allKeys() = keys;

            Key first() {
                List<Key> list = allKeys();
                return list[0];
            }
        }

        mixin Hasher<Key extends immutable Hashable> into Index<Key> {}
    }

    void testClasses() {
        // loading these constants forces the class-of-class artifact for every variant
        Class bagS = Bag<String>;
        Class bagI = Bag<Int>;

//        Class hBagS = HBag<String>;
//        Class hBagI = HBag<Int>;
//        Class hBagSimple = HBag<Simple>;
    }

    class Bag<Element>(Element value) {
        Element get() = value;
        void set(Element newValue) {
            value = newValue;
        }
    }

    class HBag<Element>(Element value)
            extends Bag<Element>(value)
            incorporates conditional BagHasher<Element extends Hashable> {
    }

    mixin BagHasher<Element extends Hashable>
            into HBag<Element> {
        Int hash() = Element.hashCode(value);
    }

    class Simple(String text);
}
