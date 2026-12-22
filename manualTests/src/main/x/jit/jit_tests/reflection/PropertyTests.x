/**
 * Tests for reflection.Property.
 */
class PropertyTests {

    void run() {
        shouldDescribeStoredProperty();
        shouldDescribeConstant();
        shouldReturnInitializedConstants();
        shouldIncludeInheritedAndComputedProperties();
        shouldResolveParameterizedProperty();
        shouldIdentifyRestrictedSetter();
        shouldIdentifyFormalType();
        shouldIdentifyAbstractProperty();
        shouldIdentifyAnnotatedProperties();
        shouldBindProperty();
        shouldIdentifyOrigin();
        shouldBindComputedProperty();
        shouldGetAndSetProperty();
        shouldRespectPrivateSetter();
        shouldBindPrimitiveProperty();
        shouldTrackAssignment();
    }

    static class Item {
        String title = "item";
        static Int Limit = 42;
    }

    void shouldBindProperty() {
        Type<Item> type = Item;
        Property<Item> prop = type.properties[0];
        Item item = new Item();
        Ref ref = prop.of(item);
        assert ref.get().as(String) == "item";
        item.title = "changed";
        assert ref.get().as(String) == "changed";
        ref.as(Var<String>).set("updated");
        assert item.title == "updated";
    }

    void shouldIdentifyOrigin() {
        Type<Item> type = Item;
        Property<Item> prop = type.properties[0];
        Item first = new Item();
        Item second = new Item();
        Ref ref = prop.of(first);
        assert Item target := prop.isOrigin(ref);
        assert &target == &first;
        assert Item other := prop.isOrigin(prop.of(second));
        assert &other == &second;
        String local = first.title;
        assert !prop.isOrigin(&local);
    }

    void shouldBindComputedProperty() {
        Type<NamedItem> type = NamedItem;
        val props = type.properties;
        NamedItem item = new NamedItem();
        for (Int i : 0 ..< props.size) {
            Property<NamedItem> prop = props[i];
            if (prop.name == "length") {
                Ref ref = prop.of(item);
                assert ref.get().as(Int) == 4;
                item.title = "updated";
                assert ref.get().as(Int) == 7;
                assert !ref.is(Var<Int>);
                Type<Item> base = Item;
                assert !base.properties[0].isOrigin(ref);
                return;
            }
        }
        assert False;
    }

    void shouldGetAndSetProperty() {
        Type<Item> type = Item;
        Property<Item> prop = type.properties[0];
        Item item = new Item();
        assert prop.get(item).as(String) == "item";
        prop.set(item, "updated");
        assert item.title == "updated";
    }

    static class NamedItem extends Item {
        @RO Int length.get() = title.size;
    }

    static class Initialized {
        static Int    Answer = calculate();
        static UInt8  Small  = small();
        static Int128 Wide   = wide();
        static String Text   = text();

        static Int    calculate() = 42;
        static UInt8  small()     = 255;
        static Int128 wide()      = 123;
        static String text()      = "test";
    }

    static class Restricted {
        public/private Int count = 0;
    }

    void shouldRespectPrivateSetter() {
        Type<Restricted> type = Restricted;
        Property<Restricted> prop = type.properties[0];
        Restricted target = new Restricted();
        Ref ref = prop.of(target);
        assert ref.get().as(Int) == 0;
        assert !ref.is(Var<Int>);
        try {
            prop.set(target, 1);
        } catch (Exception e) {
            assert target.count == 0;
            return;
        }
        assert False;
    }

    static class Counter {
        Int count = 0;
    }

    static class Pending {
        @Unassigned String value;
    }

    void shouldTrackAssignment() {
        Type<Pending> type = Pending;
        Property<Pending> prop = type.properties[0];
        Pending pending = new Pending();
        Ref ref = prop.of(pending);
        assert !ref.assigned;
        pending.value = "ready";
        assert ref.assigned;
        assert ref.get().as(String) == "ready";
        assert Pending target := prop.isOrigin(ref);
        assert &target == &pending;
    }

    void shouldBindPrimitiveProperty() {
        Type<Counter> type = Counter;
        Property<Counter> prop = type.properties[0];
        Counter counter = new Counter();
        Ref ref = prop.of(counter);
        ref.as(Var<Int>).set(42);
        assert counter.count == 42;
        assert ref.get().as(Int) == 42;
    }

    static class Box<Element> {}

    static class Holder<Value>(Value item) {}

    static interface Described {
        @RO String description;
    }

    static class Annotated {
        @Inject Console console;
        @Lazy Int total.calc() = 42;
        @Atomic Int counter = 0;
    }

    // Compare as Type so the JIT does not use the unresolved formal as the comparison type.
    void checkType(Type actual, Type expected) {
        assert actual == expected;
    }

    void shouldDescribeStoredProperty() {
        Type type = Item;
        val props = type.properties;
        assert props.size == 1;
        Property prop = props[0];
        assert prop.name == "title";
        assert !prop.isConstant();
        assert prop.present;
        assert !prop.readOnly;
        assert !prop.hasUnreachableSetter;
        assert !prop.formal;
        assert prop.hasField;
        assert !prop.injected;
        assert !prop.lazy;
        assert !prop.atomic;
        assert !prop.abstract;
        Type referent = String;
        assert prop.estimateStringLength() == referent.estimateStringLength() + 1 + "title".size;

        checkType(prop.Target, Item);
        checkType(prop.Referent, String);
        assert prop.toString() == "String title";
    }

    void shouldDescribeConstant() {
        Type type = Item;
        val constants = type.constants;
        assert constants.size == 1;
        Property prop = constants[0];
        assert prop.name == "Limit";
        checkType(prop.Target, Item);
        checkType(prop.Referent, Int);
        assert prop.present;
        assert prop.readOnly;
        Type referent = Int;
        assert prop.estimateStringLength() == referent.estimateStringLength() + 1 + "Limit".size;

        assert Object value := prop.isConstant();
        assert value.as(Int) == 42;
    }

    void shouldReturnInitializedConstants() {
        Type type = Initialized;
        val constants = type.constants;
        assert constants.size == 4;
        for (Int i : 0 ..< constants.size) {
            Property prop = constants[i];
            assert Object value := prop.isConstant();
            switch (prop.name) {
            case "Answer":
                assert value.as(Int) == 42;
                break;
            case "Small":
                assert value.as(UInt8) == 255;
                break;
            case "Wide":
                assert value.as(Int128) == 123;
                break;
            case "Text":
                assert value.as(String) == "test";
                break;
            default:
                assert False;
            }
        }
    }

    void shouldIncludeInheritedAndComputedProperties() {
        Type type = NamedItem;
        val props = type.properties;
        assert props.size == 2;
        Boolean inherited = False;
        Boolean computed  = False;
        for (Int i : 0 ..< props.size) {
            Property prop = props[i];
            assert prop.present;
            if (prop.name == "title") {
                checkType(prop.Target, NamedItem);
                checkType(prop.Referent, String);
                assert !prop.readOnly && prop.hasField;
                inherited = True;
            } else if (prop.name == "length") {
                checkType(prop.Target, NamedItem);
                checkType(prop.Referent, Int);
                assert prop.readOnly && !prop.hasField;
                assert !prop.hasUnreachableSetter;
                computed = True;
            }
        }
        assert inherited && computed;
    }

    void shouldResolveParameterizedProperty() {
        Type type = Holder<String>;
        val props = type.properties;
        for (Int i : 0 ..< props.size) {
            Property prop = props[i];
            if (prop.name == "item") {
                checkType(prop.Target, Holder<String>);
                checkType(prop.Referent, String);
                return;
            }
        }
        assert False;
    }

    void shouldIdentifyRestrictedSetter() {
        // The public view exposes the getter but not the private setter.
        Type type = Restricted;
        Property prop = type.properties[0];
        assert prop.name == "count";
        assert prop.readOnly && prop.hasUnreachableSetter;
    }

    void shouldIdentifyFormalType() {
        Type type = Box<String>;
        Property prop = type.properties[0];
        assert prop.name == "Element";
        assert prop.formal;
    }

    void shouldIdentifyAbstractProperty() {
        Type type = Described;
        Property prop = type.properties[0];
        assert prop.name == "description";
        assert prop.abstract;
    }

    void shouldIdentifyAnnotatedProperties() {
        Type type = Annotated;
        val props = type.properties;
        assert props.size == 3;
        for (Int i : 0 ..< props.size) {
            Property prop = props[i];
            switch (prop.name) {
            case "console":
                assert prop.injected;
                break;
            case "total":
                assert prop.lazy;
                break;
            case "counter":
                assert prop.atomic;
                break;
            default:
                assert False;
            }
        }
    }
}
