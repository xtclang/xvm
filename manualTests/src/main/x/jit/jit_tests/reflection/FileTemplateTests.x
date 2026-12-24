/**
 * Tests for reflection.FileTemplate.
 */
class FileTemplateTests {
    import ecstasy.reflect.FileTemplate;
    import ecstasy.reflect.ModuleTemplate;

    void run() {
        Type type = FileTemplateTests;
        assert Class clz := type.fromClass();
        FileTemplate file = clz.baseTemplate.containingFile;
        shouldIdentifyMainModule(file);
        shouldDescribeFileKind(file);
        shouldListModuleNames(file);
        shouldContainModuleChildren(file);
        shouldHaveCreationTime(file);
        shouldReadContentsRepeatedly(file);
    }

    void shouldIdentifyMainModule(FileTemplate file) {
        assert file.mainModule.qualifiedName == "jit_tests.examples.org";
        assert file.parent == Null;
        assert file.containingFile.mainModule.qualifiedName == file.mainModule.qualifiedName;
    }

    void shouldDescribeFileKind(FileTemplate file) {
        // The JIT loads the test module and ecstasy into an unlinked library.
        assert file.kind == Library;
        assert file.bundle;
        assert !file.resolved;
    }

    void shouldListModuleNames(FileTemplate file) {
        Boolean foundMain    = False;
        Boolean foundEcstasy = False;
        for (String name : file.moduleNames) {
            foundMain    |= name == file.mainModule.qualifiedName;
            foundEcstasy |= name == "ecstasy.xtclang.org";
        }
        assert foundMain && foundEcstasy;
    }

    void shouldContainModuleChildren(FileTemplate file) {
        val children = file.children();
        // TODO FileTemplate.modules fails in Array.toArray() calling nService.passableAs.
        // assert file.modules.size == children.size;
        assert children.size >= file.moduleNames.size;
        Boolean foundMain = False;
        for (val child : children) {
            assert child.is(ModuleTemplate);
            foundMain |= child.qualifiedName == file.mainModule.qualifiedName;
        }
        assert foundMain;
    }

    void shouldHaveCreationTime(FileTemplate file) {
        assert val created ?= file.created;
        assert created.epochPicos > 0;
    }

    void shouldReadContentsRepeatedly(FileTemplate file) {
        val first = file.contents;
        shouldHaveXtcHeader(first);
        val second = file.contents;
        shouldHaveXtcHeader(second);
        assert second.size == first.size;

        shouldIdentifyMainModule(file);
        shouldContainModuleChildren(file);
    }

    void shouldHaveXtcHeader(Byte[] bytes) {
        assert bytes.size > 4;
        assert bytes[0] == 0xEC;
        assert bytes[1] == 0x57;
        assert bytes[2] == 0xA5;
        assert bytes[3] == 0xEE;
    }
}
