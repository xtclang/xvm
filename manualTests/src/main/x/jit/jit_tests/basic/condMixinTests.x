package condMixinTests {
    TestConsole console = new TestConsole();

    void run() {

        test1();
        test2();
        testBothParameters();
        testIndependentParameters();
        testIncompatibleConditions();
        testGrandchild();
        testStaticChild();
        testAnnotationConditions();
        testL1Widening();
        testL1Construction();
        testDependentConstraint();

        // TODO: both runtimes construct Outer but skip Numeric for Printable<Number>.
        // testNestedConditions();

        // TODO: the JIT reports ClassCircularityError for Parent.Child.Leaf's Pure interface.
        // testGrandchildWithoutParameters();

        // TODO: both runtimes select Holder.Element instead of Child.Element.
        // testShadowedParameter();
    }

    void test1() {
        import t1.*;

        console.reset();
        Test<String> ts = new Test("hello");
        assert ts.size() == 5;
        assert ts.Element.is(Type<String>);
        assert console.output() == \|MixS
                                    |
                                    ;

        Test<Int> ti = new Test(42);
        assert ti.Element.is(Type<Int>);
        assert console.output() == \|MixS
                                    |MixN
                                    |MixS
                                    |
                                    ;
        assert ti.value() == 42;

        // Number satisfies both constraints without taking the primitive path used by Int.
        console.reset();
        Test<Number> tn = new Test<Number>(Int:42);
        assert console.output() == "MixN\nMixS\n";
        assert tn.value() == 42;
    }

    void test2() {
        import t2.*;

        console.reset();
        Test<String> ts = new Test("hello");
        assert ts.Element.is(Type<String>);
        assert console.output() == \|MixS
                                    |
                                    ;
        assert ts.size() == 5;

        Test<Int> ti = new Test(42);
        assert ti.Element.is(Type<Int>);
        assert console.output() == \|MixS
                                    |MixN
                                    |
                                    ;
        assert ti.value() == 42;
    }

    void testBothParameters() {
        console.reset();
        new Pair<String, Object>();
        new Pair<Object, Number>();
        assert console.output() == "";

        new Pair<String, Number>();
        assert console.output() == "Both\n";
    }

    class Pair<Key, Value>
            incorporates conditional Both<Key extends Hashable, Value extends Number> {}

    mixin Both<Key extends Hashable, Value extends Number> into Object {
        construct() {
            console.print("Both");
        }
    }

    void testIndependentParameters() {
        console.reset();
        new independent.Pair<Object, Object>();
        check("");

        new independent.Pair<Hashable, Object>();
        check("KeyHasher\n");
        new independent.Pair<Int, Object>();
        check("KeyHasher\n");

        new independent.Pair<Object, Number>();
        check("ValueNumeric\n");
        new independent.Pair<Object, Int>();
        check("ValueNumeric\n");

        new independent.Pair<Hashable, Number>();
        check("KeyHasher\nValueNumeric\n");
        new independent.Pair<Int, Number>();
        check("KeyHasher\nValueNumeric\n");
        new independent.Pair<Hashable, Int>();
        check("KeyHasher\nValueNumeric\n");
        new independent.Pair<Int, Int>();
        check("KeyHasher\nValueNumeric\n");

        void check(String expected) {
            assert console.output() == expected;
            console.reset();
        }
    }

    package independent {
        class Pair<Key, Value>
                incorporates conditional KeyHasher<Key extends Hashable>
                incorporates conditional ValueNumeric<Value extends Number> {}

        mixin KeyHasher<Key extends Hashable> into Object {
            construct() {
                console.print("KeyHasher");
            }
        }

        mixin ValueNumeric<Value extends Number> into Object {
            construct() {
                console.print("ValueNumeric");
            }
        }
    }

    void testIncompatibleConditions() {
        console.reset();
        new TextOnly<Number>();
        assert console.output() == "";

        new TextOnly<String>();
        assert console.output() == "Outer\n";
    }

    void testNestedConditions() {
        console.reset();
        new Printable<Number>();
        assert console.output() == "Numeric\nOuter\n";
    }

    class TextOnly<Element>
            incorporates conditional Outer<Element extends String> {}

    class Printable<Element>
            incorporates conditional Outer<Element extends Stringable> {}

    mixin Outer<Element> into Object
            incorporates conditional Numeric<Element extends Number> {
        construct() {
            console.print("Outer");
        }
    }

    mixin Numeric<Element extends Number> into Object {
        construct() {
            console.print("Numeric");
        }
    }

    void testGrandchild() {
        console.reset();
        val objects = new Parent<Object>().new Child();
        val numbers = new Parent<Number>().new Child();
        objects.new Grandchild<String>();
        numbers.new Grandchild<Object>();
        assert console.output() == "";

        numbers.new Grandchild<String>();
        assert console.output() == "Both\n";
    }

    void testGrandchildWithoutParameters() {
        console.reset();
        new Parent<Object>().new Child().new Leaf();
        assert console.output() == "";

        new Parent<Number>().new Child().new Leaf();
        assert console.output() == "Numeric\n";
    }

    class Parent<Element> {
        class Child {
            class Grandchild<Key>
                    incorporates conditional Both<Key extends Hashable, Element extends Number> {}

            class Leaf
                    incorporates conditional Numeric<Element extends Number> {}
        }
    }

    void testStaticChild() {
        console.reset();
        new Holder<Number>.Nested<String>();
        assert console.output() == "";

        new Holder<String>.Nested<Number>();
        assert console.output() == "Numeric\n";
    }

    void testShadowedParameter() {
        console.reset();
        new Holder<Number>().new Child<String>();
        assert console.output() == "";

        new Holder<String>().new Child<Number>();
        assert console.output() == "Numeric\n";
    }

    class Holder<Element> {
        static class Nested<Element>
                incorporates conditional Numeric<Element extends Number> {}

        class Child<Element>
                incorporates conditional Numeric<Element extends Number> {}
    }

    void testAnnotationConditions() {
        console.reset();
        new Item<Number>();
        new @ForInstance Item<String>();
        assert console.output() == "";

        new @ForInstance Item<Number>();
        assert console.output() == "Numeric\n";
    }

    @Metadata
    class Item<Element> {}

    annotation Metadata<Element> into Class<Item>
            incorporates conditional Numeric<Element extends Number> {}

    annotation ForInstance<Element> into Item<Element>
            incorporates conditional Numeric<Element extends Number> {}

    void testL1Widening() {
        Bag<More> bag = new Bag();
        assert read(bag) == 42;

        Int read(Bag<Value> bag) = bag.answer();
    }

    void testL1Construction() {
        static <Element extends Value> Bag<Element> makeBag(Element value) = new Bag<Element>();

        Bag<More> bag = makeBag(new More());
        assert bag.answer() == 42;
    }

    void testDependentConstraint() {
        Narrow<More, More> narrow = new Narrow(new More());
        assert read(narrow).is(More);

        Value read(Narrow<Value, Value> view) = view.value;

        class Narrow<Wide extends Value, Element extends Wide>(Element value)
                extends Bag<Wide> {}
    }

    class Value {}
    class More extends Value {}

    class Bag<Element extends Value>
            incorporates conditional Extra<Element extends More> {
        Int answer() = 42;
    }

    mixin Extra<Element extends More> into Bag<Element> {}

    package t1 {
        class Test<Element>(Element el)
            incorporates conditional MixN<Element extends Number>
            incorporates conditional MixS<Element extends Stringable> {
        }

        static mixin MixS<Element extends Stringable>
                into Test<Element> {
            construct() {
                console.print("MixS");
            }

            Int size() = el.estimateStringLength();
        }

        static mixin MixN<Element extends Number>
                into Test<Element> {
            construct() {
                console.print("MixN");
            }

            Int value() {
                if (Int n := el.is(Int)) {
                    return n;
                }
                return -1;
            }
        }
    }

    package t2 {
        class Test<Element>(Element el)
            incorporates conditional MixN<Element extends Int>
            incorporates conditional MixS<Element extends String> {
        }

        static mixin MixS<Element extends String>
                into Test<Element> {
            construct() {
                console.print("MixS");
            }

            Int size() = el.size;
        }

        static mixin MixN<Element extends Int>
                into Test<Element> {
            construct() {
                console.print("MixN");
            }

            Int value() = el;
        }
   }
}
