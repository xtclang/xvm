package org.xvm.compiler;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvalCompilerTest {
    @Test
    void diagnosticsAreAvailableBeforeCompilation() {
        var compiler = new EvalCompiler(null, "return 1;");
        assertEquals(List.of(), compiler.getErrors());
    }
}
