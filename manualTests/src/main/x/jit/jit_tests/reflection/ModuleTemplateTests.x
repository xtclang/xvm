/**
 * Tests for reflection.ModuleTemplate.
 */
class ModuleTemplateTests {
    import ecstasy.reflect.FileTemplate;
    import ecstasy.reflect.ModuleTemplate;

    void run() {
        Type type = ModuleTemplateTests;
        assert Class clz := type.fromClass();
        FileTemplate file = clz.baseTemplate.containingFile;
        ModuleTemplate main = file.mainModule;
        shouldDescribeMainModule(main);
        shouldDescribeDependency(file);
        shouldIdentifyContainers(main);
        shouldFormatModule(main);
    }

    void shouldDescribeMainModule(ModuleTemplate main) {
        assert main.name == "jit_tests";
        assert main.qualifiedName == "jit_tests.examples.org";
        assert main.displayName == "jit_tests";
        assert main.path == "jit_tests.examples.org:";
        assert main.version == Null;
        assert !main.fingerprint;
        assert !main.resolved;
    }

    void shouldDescribeDependency(FileTemplate file) {
        for (val child : file.children()) {
            assert child.is(ModuleTemplate);
            if (child.qualifiedName == "ecstasy.xtclang.org") {
                assert child.name == "ecstasy";
                // The JIT resolves ecstasy in its own linked file.
                assert child.displayName == "ecstasy";
                assert child.path == "ecstasy.xtclang.org:";
                assert !child.fingerprint;
                assert child.resolved;
                shouldIdentifyContainers(child);
                shouldFormatModule(child);
                return;
            }
        }
        assert False;
    }

    void shouldIdentifyContainers(ModuleTemplate template) {
        assert template.containingModule.qualifiedName == template.qualifiedName;
        FileTemplate file = template.containingFile;
        assert file.mainModule.qualifiedName == template.qualifiedName;
        assert file.resolved == template.resolved;
        assert template.parent.mainModule.qualifiedName == file.mainModule.qualifiedName;
    }

    void shouldFormatModule(ModuleTemplate template) {
        assert template.estimateStringLength() == template.qualifiedName.size;
        assert template.toString() == template.qualifiedName;
    }
}
