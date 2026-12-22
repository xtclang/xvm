/**
 * Tests for reflection.PackageTemplate.
 */
class PackageTemplateTests {
    import ecstasy.reflect.ModuleTemplate;
    import ecstasy.reflect.PackageTemplate;

    void run() {
        Type type = PackageTemplateTests;
        assert Class clz := type.fromClass();
        assert val parent ?= clz.baseTemplate.parent;
        assert parent.is(PackageTemplate);
        shouldDescribeLocalPackage(parent);
        shouldListClasses(parent);
        shouldIdentifyModuleImport(clz.baseTemplate.containingFile.mainModule);
    }

    void shouldDescribeLocalPackage(PackageTemplate pkg) {
        assert pkg.name == "reflection";
        assert pkg.path == "jit_tests.examples.org:reflection";
        assert !pkg.imported();
        assert val parent ?= pkg.parent;
        assert parent.is(ModuleTemplate);
        assert parent.qualifiedName == "jit_tests.examples.org";
    }

    void shouldListClasses(PackageTemplate pkg) {
        for (val child : pkg.classes) {
            if (child.name == "PackageTemplateTests") {
                assert child.path == pkg.path + ".PackageTemplateTests";
                return;
            }
        }
        assert False;
    }

    void shouldIdentifyModuleImport(ModuleTemplate main) {
        for (val child : main.children()) {
            if (child.name == "ecstasy") {
                assert child.is(PackageTemplate);
                assert child.path == main.path + "ecstasy";
                assert ModuleTemplate imported := child.imported();
                assert imported.qualifiedName == "ecstasy.xtclang.org";
                return;
            }
        }
        assert False;
    }
}
