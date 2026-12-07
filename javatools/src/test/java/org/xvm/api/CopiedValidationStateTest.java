package org.xvm.api;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.xvm.api.EmbeddingSupport.Control;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.Source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The compiler validates copies of a tree and keeps either the copy or the original: what a node keeps
 * from its validation belongs to that node, and a copy of a validated node must still compile.
 */
class CopiedValidationStateTest {
    private static EmbeddingSupport support;

    @BeforeAll
    static void configure() {
        support = new EmbeddingSupport().configure(XdkModules.repository(), null);
    }

    @AfterAll
    static void shutdown() {
        support.shutdown();
    }

    /**
     * An anonymous class's arguments are validated where the class is created, and its capture analysis
     * validates a copy of the class with copies of them: a copied lambda has no method of its own (#874).
     */
    @Test
    void lambdaArgumentsOfAnAnonymousClassCompileAndRun() {
        assertEquals("1 2 4", run("""
                module AnonymousLambdas {
                    class Base(function Int() f) {
                        Int value() = f();
                    }

                    void run() {
                        @Inject Console console;
                        Int  n        = 1;
                        Base plain    = new Base(() -> 1) {};
                        Base captures = new Base(() -> n + 1) {};
                        Base extended = new Base(() -> n + 1) {
                            @Override
                            Int value() = super() * 2;
                        };
                        console.print($"{plain.value()} {captures.value()} {extended.value()}");
                    }
                }
                """));
    }

    private static String run(String text) {
        var             errs   = new ErrorList(25);
        ModuleStructure module = support.compileModule(new Source(text), null, errs).module();
        assertFalse(errs.hasSeriousErrors(), () -> "compile errors: " + errs.getErrors());
        assertNotNull(module, () -> "no module: " + errs.getErrors());

        var output = new StringWriter();
        try (Control control = support.run(module, new PrintWriter(output, true), null, null, errs)) {
            assertNotNull(control, () -> "did not start: " + errs.getErrors());
            control.join();
        }
        return output.toString().strip();
    }
}
