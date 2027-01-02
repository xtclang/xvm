module TestGenerics {
    @Inject ecstasy.io.Console console;

    void run() {
        console.print("Generic tests");

        testArrayType();
        testVirtualChild();
        testTypeParams();
        testGenericPropertyVariance();
        testTurtleType();
        testConditionalMixins();
        testGenericResultArray();
        testTypeParameterByContribution();
        testUnionArgument();
    }

    void testArrayType() {
        String[] list = new String[];
        list += "one";

        console.print("type=" + list.Element);

        list.Element el0 = list[0];
        console.print($"{el0=}");
    }

    void testVirtualChild() {
        Type t1 = Base<Int>.Child;
        assert t1.toString() == "Base<Int>.Child";
        Type t2 = Base<Int>.Child2<String>;
        assert t2.toString() == "Base<Int>.Child2<String>";

        Base<Int> bi = new Base();

        Base<Int>.Child c1 = bi.new Child();
        console.print("bi.c1=" + c1);

        Base<Int>.Child2<String> c2 = bi.new Child2<String>();
        console.print("bi.c2=" + c2);

        bi.createChild();
    }

    interface Runnable {
        void run();
    }

    class Base<BaseType> {
        Base<BaseType>? nextBase;
        Child? nextChild;

        class Child {
            @Override
            String toString() {
                return super() + " outer = " + this.Base;
            }
        }

        class Child2<ChildType> {
            @Override
            String toString() {
                return super() + " outer = " + this.Base + " type=" + ChildType;
            }
        }

        void createChild() {
            Child c1 = new Child(); // compile time type is B<T>.C
            console.print($"{c1=}");

            Base<Int> b2 = new Base<Int>();
            Base<Int>.Child c2 = b2.new Child();
            console.print($"{c2=}");

            Base<> b3 = createBase();
            Base<>.Child c3 = b3.new Child();
            console.print($"{c3=}");

            Base<String> b4 = new Derived<String>();
            Base<String>.Child c4 = b4.new Child();
            console.print($"{c4=}");

            Base<Int>.Child2<String> c5 = b2.new Child2<String>();
            console.print($"{c5=}");
        }

        Base!<> createBase() {
            return new Base<String>();
        }
    }

    class Derived<DerivedType>
            extends Base<DerivedType> {}

    class Derived2<Derived2Type>
            extends Derived<Derived2Type> {}

    void testTypeParams() {
        Derived<String>  d1 = new Derived();
        Derived2<String> d2 = new Derived2();

        foo(d1, d2, d2);
    }

    <CompileType1 extends Base, CompileType2 extends CompileType1, CompileType3 extends CompileType2>
            void foo(CompileType1 c1, CompileType2 c2, CompileType3 c3) {
        assert c2.as(CompileType1) != c1;
    }

    void testGenericPropertyVariance() {
        // Slot class is a consumer for Value due to the "put" method and a producer due to
        // generic Value property - hence the widening should be allowed
        Slot<Stringable> slot = new Slot<String>("value");
        assert slot.value == "value";

        class Slot<Value>(Value value) {
            void put(Value value) {
                this.value = value;
            }
        }
    }

    void testTurtleType() {
        TestTurtle<<Int, String>> turtle = new TestTurtle<<Int, String>>();
        console.print($"{turtle.getType(0)=}");

        class TestTurtle<TurtleTypes extends Tuple<TurtleTypes>> {
            Type getType(Int index) {
                UniformIndexed<Int, Type> types = TurtleTypes;
                return types[index];
            }
        }
    }

    void testConditionalMixins() {
        import testConditional.*;

        Derived1 d1 = new Derived1();
        assert d1.mi == 1;

        Derived2 d2 = new Derived2();
        assert d2.mi == 1 && d2.bi == 2;

        Derived2a d2a = new Derived2a(3);
        assert d2a.mi == 4 && d2a.bi == 5;

        Derived3<Number> d3n = new Derived3(Int:3);
        assert d3n.bi == 1;

        Derived3<Int> d3i = new Derived3(3);
        assert d3i.bi == 1 && d3i.mi == 4;

        Derived4<String> d4s = new Derived4("hello");
        assert d4s.get() == "hello";
        assert d4s.hash() == "hello".hashCode();

        Int           val = 42;
        Derived4<Int> d4i = new Derived4(val);
        assert d4i.get() == val;
        assert d4i.hash() == val.hashCode();

        Derived4<Object> d4o = d4i;
        assert d4o.get().as(Int) == val;

        Simple           simple   = new Simple("hello");
        Derived4<Simple> d4simple = new Derived4(simple);
        assert d4simple.get() == simple;
    }

    package testConditional {
        const Base {}

        const Base2(Int bi)
                extends Base {}

        mixin Mix<Element>(Int mi)
                into Base {}

        const Derived1 extends Base
                incorporates Mix(1) {}

        const Derived2
                incorporates Mix(1)
                extends Base2(2) {}

        const Derived2a(Int d2i)
                incorporates Mix(d2i+1)
                extends Base2(d2i+2) {}

        const Derived3<Value>(Value d3i)
                extends Base2(1)
                incorporates conditional Mix<Value extends Int>(d3i+1) {}

        class Base3<Element>(Element value) {
            Element get() = value;
        }

        class Derived4<Element>(Element value)
                extends Base3<Element>(value)
                incorporates conditional Mix4<Element extends Hashable> {}

        mixin Mix4<Element extends Hashable>
                into Derived4<Element> {
            // when the interpreter defers reading the "value" property, it must dispatch
            // Element.hashCode() to the native implementation for String or Int
            Int hash() = Element.hashCode(value);
        }

        class Simple(String text);
    }

    void testGenericResultArray() {
        console.print("testGenericResultArray");

        // a function whose type parameter is named as Array's is, but stands for another type
        // than the returned array's elements; a target type of Int[] used to resolve it to Int
        // (#901)
        static <Element, Result> Result[] each(Iterable<Element> items, function Result(Element) f) {
            Result[] results = new Result[];
            for (Element e : items) {
                results.add(f(e));
            }
            return results;
        }

        String[] words = ["a", "bb"];

        Int[] sizes = each(words, s -> s.size);
        assert sizes == [1, 2];

        Int[] typed = each(words, (String s) -> s.size);
        assert typed == [1, 2];

        Int[] sizesOf(String[] words) = each(words, s -> s.size);
        assert sizesOf(words) == [1, 2];

        Int[] typedSizesOf(String[] words) = each(words, (String s) -> s.size);
        assert typedSizesOf(words) == [1, 2];
    }

    void testTypeParameterByContribution() {
        console.print("testTypeParameterByContribution");

        // String isn't parameterized, but it is an Iterable<Char>, which resolves a function's
        // type parameter, whether or not it is named as Iterable's
        static <E> E first(Iterable<E> items) {
            assert E e := items.iterator().next();
            return e;
        }

        static <Element> Element firstElement(Iterable<Element> items) {
            assert Element e := items.iterator().next();
            return e;
        }

        val c = first("ab");
        Char ch = c;
        assert ch == 'a';

        val e = firstElement("ab");
        ch = e;
        assert ch == 'a';

        // a nullable formal type resolves it by its non-nullable part
        static <E> Type extractType(Iterable<E>? items) = E;

        assert extractType("ab") == Char;
        String? s = "ab";
        assert extractType(s) == Char;
        assert extractType(['a']) == Char;
    }

    void testUnionArgument() {
        console.print("testUnionArgument");

        // an argument that a union's type without type parameters takes, such as Null for E? or
        // an Int for E | Int, leaves E to the other arguments, and resolves it to that type only
        // when nothing else does
        static <E> Type typeOf(E? a, E? b) = E;

        assert typeOf('c', Null) == Char;
        assert typeOf(Null, 'c') == Char;
        assert typeOf(Null, Null) == Nullable;

        static <E> Type elementOf(Iterable<E> items, E? extra) = E;

        assert elementOf(['a'], Null) == Char;

        static <E> Type orInt(E | Int a, E b) = E;

        assert orInt(1, 'c') == Char;
    }
}
