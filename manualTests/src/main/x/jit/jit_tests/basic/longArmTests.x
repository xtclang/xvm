package longArmTests {

    void run() {
        testSimple();
        testConditionalMixin();
        testClasses();
    }

    void testSimple() {
        Box<String> boxS = new Box("hello");
        assert boxS.get() == "hello";

        Box<Int> boxI = new Box(42);
        assert boxI.get() == 42;

        Box<Object> asBoxObj(Box box) = box;

        Box<Object> b1 = asBoxObj(boxS);
        Box<Object> b2 = asBoxObj(boxI);
        assert b1.get().as(String) == "hello";
        assert b2.get().as(Int64)  == 42;
        b1.set("bye");
        b2.set(99);
        assert b1.get().as(String) == "bye";
        assert b2.get().as(Int64)  == 99;
    }

    void testConditionalMixin() {
        HBox<String> boxS = new HBox("hello");
        assert boxS.get() == "hello";
        assert boxS.hash() == "hello".hashCode();

        Int value = 42;
        HBox<Int> boxI = new HBox(value);
        assert boxI.get() == value;
        assert boxI.hash() == value.hashCode();

        Simple simple = new Simple("hello");
        HBox<Simple> boxSimple = new HBox(simple);
        assert boxSimple.get() == simple;
    }

    void testClasses() {
        // loading these constants forces the class-of-class artifact for every variant
        Class boxS = Box<String>;
        Class boxI = Box<Int>;

//        Class hBoxS = HBox<String>;
//        Class hBoxI = HBox<Int>;
//        Class hBoxSimple = HBox<Simple>;
    }

    class Box<Element>(Element value) {
        Element get() = value;
        void set(Element newValue) {
            value = newValue;
        }
    }

    class HBox<Element>(Element value)
            extends Box<Element>(value)
            incorporates conditional BoxHasher<Element extends Hashable> {
    }

    mixin BoxHasher<Element extends Hashable>
            into HBox<Element> {
        Int hash() = Element.hashCode(value);
    }

    class Simple(String text);
}
