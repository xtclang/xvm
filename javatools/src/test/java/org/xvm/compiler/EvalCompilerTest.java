package org.xvm.compiler;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that an evaluation compiler owns a usable diagnostic buffer before compilation begins. Callers must
 * not depend on a later pipeline phase to initialize reporting.
 */
class EvalCompilerTest {
    @Test
    void diagnosticsAreAvailableBeforeCompilation() {
        var compiler = new EvalCompiler(null, "return 1;");
        assertEquals(List.of(), compiler.getErrors());
    }
}
