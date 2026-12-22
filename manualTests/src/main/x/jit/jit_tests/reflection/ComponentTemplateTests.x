/**
 * Tests for reflection.ComponentTemplate.
 */
class ComponentTemplateTests {
    import ecstasy.reflect.ClassTemplate;
    import ecstasy.reflect.ComponentTemplate;
    import ecstasy.reflect.PropertyTemplate;

    void run() {
        shouldIdentifyFormatRuntimeType();
        shouldDescribeClass();
        shouldDescribeProperty();
        shouldListChildren();
        shouldFindContainingClass();
        shouldFindContainingModuleAndFile();
        shouldFormatPath();
    }

    static class Item {
        private String title = "";

        void reset() {
            title = "";
        }

        class Detail {}
    }

    ClassTemplate itemTemplate() {
        Type type = Item;
        assert Class clz := type.fromClass();
        return clz.baseTemplate;
    }

    void shouldDescribeClass() {
        ComponentTemplate item = itemTemplate();
        assert item.name == "Item";
        assert item.format == Class;
        assert item.access == Public;
        assert item.isStatic;
        assert !item.isAbstract;
        assert !item.synthetic;
        assert item.doc == Null;
        assert val parent ?= item.parent;
        assert parent.name == "ComponentTemplateTests";
        assert item.path == parent.path + ".Item";
    }

    void shouldIdentifyFormatRuntimeType() {
        Object format = itemTemplate().format;
        assert &format.type == ComponentTemplate.Format.Class;
    }

    void shouldDescribeProperty() {
        ComponentTemplate title = itemTemplate().properties[0];
        assert title.name == "title";
        assert title.format == Property;
        assert title.access == Private;
        assert !title.isStatic;
        assert title.path == itemTemplate().path + ".title";
    }

    void shouldListChildren() {
        ComponentTemplate item = itemTemplate();
        Boolean foundClass    = False;
        Boolean foundProperty = False;
        Boolean foundMethod   = False;
        for (ComponentTemplate child : item.children()) {
            assert val parent ?= child.parent;
            assert parent.path == item.path;
            foundClass  |= child.name == "Detail";
            foundMethod |= child.name == "reset";
            if (child.name == "title") {
                assert child.is(PropertyTemplate);
                assert child.type.name == "text.String";
                foundProperty = True;
            }
        }
        assert foundClass && foundProperty && foundMethod;
    }

    void shouldFindContainingClass() {
        for (val multi : itemTemplate().multimethods) {
            if (multi.name == "reset") {
                ComponentTemplate method = multi.children()[0];
                assert method.format == Method;
                assert val owner ?= method.containingClass;
                assert owner.path == itemTemplate().path;
                return;
            }
        }
        assert False;
    }

    void shouldFindContainingModuleAndFile() {
        ComponentTemplate title = itemTemplate().properties[0];
        assert val owner ?= title.containingModule;
        val file = title.containingFile;
        assert owner.qualifiedName == file.mainModule.qualifiedName;
        assert title.path.startsWith(owner.qualifiedName + ":");
        assert file.parent == Null;
    }

    void shouldFormatPath() {
        ComponentTemplate title = itemTemplate().properties[0];
        assert title.estimateStringLength() == title.path.size;
        assert title.toString() == title.path;
    }
}
