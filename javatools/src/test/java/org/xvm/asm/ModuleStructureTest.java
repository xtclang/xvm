package org.xvm.asm;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.xvm.compiler.Compiler;
import org.xvm.compiler.Parser;

import org.xvm.util.Severity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import static org.xvm.asm.FileStructureTest.compile;
import static org.xvm.asm.FileStructureTest.testFileStructure;

/**
 * Tests for the module structure and module-level rules and functionality.
 */
public class ModuleStructureTest {
    @Test
    public void testParseSimple()
            throws IOException {
        String src = "module test {}";
        testFileStructure(compile(src, Severity.NONE, null));
    }

    @Test
    public void testParseIllegalParams() {
        // this should fail because a module can't have type params
        String src = "module test<SomeType> {}";
        compile(src, Severity.ERROR, Compiler.TYPE_PARAMS_UNEXPECTED);
    }

    @Test
    public void testParseIllegalExtends() {
        // this should fail because a module can't have type params
        String src = "module Test extends Something extends SomethingElse {}";
        compile(src, Severity.ERROR, Compiler.MULTIPLE_EXTEND_CLAUSES);
    }

    @Test
    public void testParseIllegalImport() {
        // this should fail because a module doesn't "import"
        String src = "module Test import Something {}";
        compile(src, Severity.ERROR, Compiler.KEYWORD_UNEXPECTED);
    }

    @Test
    public void testConflictingAccess() {
        // this should fail because a class has one access
        String src = "module Test { public protected private class Test2 {} }";
        compile(src, Severity.ERROR, Parser.MODIFIER_CONFLICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"embedded", "required", "desired", "optional"})
    public void testParseIllegalImportModifier(String sModifier) {
        // this should fail because a module doesn't "import"
        String src = "module Test import " + sModifier + " Something {}";
        compile(src, Severity.ERROR, Compiler.KEYWORD_UNEXPECTED);
    }

    @Test
    public void testParseIllegalInto() {
        // this should fail because a module does mix "into" something
        String src = "module Test into Something {}";
        compile(src, Severity.ERROR, Compiler.KEYWORD_UNEXPECTED);
    }

    @Test
    public void testModuleDoc() {
        String src = "/**\n * This is a module that\n\t* has some doc.\r\n */\nmodule Test {}";
        FileStructure   struct = compile(src, Severity.NONE, null);
        ModuleStructure module = struct.getModule();
        assertEquals(module.getDocumentation(), "This is a module that\nhas some doc.");
    }

    @Test
    public void testIllegalConstructorParams() {
        // this should fail because a module can't have constructor params (without defaults)
        String src = "module Test(Int x = 1, Int y) {}";
        compile(src, Severity.ERROR, Compiler.CONSTRUCTOR_PARAM_DEFAULT_REQUIRED);
    }

    @Test
    public void testLegalConstructorParams() {
        // this should work because the constructor params have defaults, whose values a later stage of the compiler
        // fills in, so the structure cannot be written yet
        String src = "module Test(Int x = 0, String s = \"hello\") {}";
        ModuleStructure module = compile(src, Severity.NONE, null).getModule();
        assertInstanceOf(PropertyStructure.class, module.getChild("x"));
        assertInstanceOf(PropertyStructure.class, module.getChild("s"));
    }

    @Test
    public void testIllegalPublic() {
        // this should fail because a module is always public, and can't be declared so
        String src = "public module Test {}";
        compile(src, Severity.ERROR, Compiler.ILLEGAL_MODIFIER);
    }

    @Test
    public void testIllegalPublicPublic() {
        // this should fail because a module can't be public x2
        String src = "public public module Test.mycompany.com {}";
        compile(src, Severity.ERROR, Compiler.DUPLICATE_MODIFIER);
    }

    @Test
    public void testIllegalPrivate() {
        // this should fail because a module can't be private
        String src = "private module Test.mycompany.com {}";
        compile(src, Severity.ERROR, Compiler.ILLEGAL_MODIFIER);
    }

    @Test
    public void testIllegalProtected() {
        // this should fail because a module can't be protected
        String src = "protected module Test.mycompany.com {}";
        compile(src, Severity.ERROR, Compiler.ILLEGAL_MODIFIER);
    }

    @Test
    public void testIllegalStatic() {
        // this should fail because a module can't be declared static
        String src = "static module Test.mycompany.com {}";
        compile(src, Severity.ERROR, Compiler.ILLEGAL_MODIFIER);
    }
}
