/**
 * Tests for reflection.PropertyTemplate.
 */
class PropertyTemplateTests {
    import ecstasy.reflect.PropertyTemplate;

    void run() {
        shouldDescribeStoredProperty();
        shouldDescribeConstant();
        shouldDescribeComputedProperty();
    }

    static class Item {
        String title = "item";
        static Int Limit = 42;
        @RO Int length.get() = title.size;
    }

    PropertyTemplate propertyFor(String name) {
        Type type = Item;
        assert Class clz := type.fromClass();
        for (PropertyTemplate prop : clz.baseTemplate.properties) {
            if (prop.name == name) {
                return prop;
            }
        }
        assert False;
    }

    void shouldDescribeStoredProperty() {
        PropertyTemplate prop = propertyFor("title");
        assert prop.type.name == "text.String";
        assert !prop.isConstant;
        assert prop.annotations.empty;
        assert !prop.findAnnotation("RO");
        assert val initial := prop.hasInitialValue();
        assert initial.as(String) == "item";
    }

    void shouldDescribeConstant() {
        PropertyTemplate prop = propertyFor("Limit");
        assert prop.isConstant;
        assert val initial := prop.hasInitialValue();
        assert initial.as(Int) == 42;
    }

    void shouldDescribeComputedProperty() {
        PropertyTemplate prop = propertyFor("length");
        assert !prop.isConstant;
        assert !prop.hasInitialValue();
        assert prop.annotations.size == 1;
        assert prop.annotations[0].template.name == "RO";
        assert val anno := prop.findAnnotation("RO");
        assert anno.template.name == "RO";
        assert !prop.findAnnotation("Lazy");
    }
}
