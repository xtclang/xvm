package org.xvm.api;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.xvm.api.EmbeddingSupport.Control;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.Source;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Compiles a module from its source text and runs it, for tests of what compiled code does.
 */
final class ModuleRuns {
    private ModuleRuns() {
    }

    /**
     * @param support  the embedding support to compile and run with
     * @param text     the module's source text
     *
     * @return what the module printed when it ran, without leading and trailing white space
     */
    static String run(EmbeddingSupport support, String text) {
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
