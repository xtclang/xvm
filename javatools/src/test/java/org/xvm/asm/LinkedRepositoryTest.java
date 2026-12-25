package org.xvm.asm;

import java.io.File;

import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.compiler.BuildRepository;

import org.xvm.util.Severity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a repository that keeps a copy of each module it reads reports a module that it
 * cannot copy to its ErrorListener.
 */
class LinkedRepositoryTest {
    private static final String NAME = "Uncopied";

    @TempDir
    File directory;

    @Test
    void reportsAModuleThatItCannotCopy() {
        assertReported(repo -> repo.loadModule(NAME));
    }

    @Test
    void reportsAModuleOfAVersionThatItCannotCopy() {
        assertReported(repo -> repo.loadModule(NAME, null, false));
    }

    private void assertReported(Function<ModuleRepository, ModuleStructure> load) {
        var errs = new ErrorList();
        // a read-only repository stores nothing
        var first  = new DirRepository(directory, true, errs);
        var second = new BuildRepository();
        second.storeModule(new FileStructure(NAME).getModule());

        assertNull(load.apply(new LinkedRepository(true, errs, first, second)));

        assertEquals(1, errs.getErrors().size(), errs::toString);
        var report = errs.getErrors().getFirst();
        assertEquals(ModuleRepository.UNCOPIED_MODULE, report.getCode());
        assertEquals(Severity.ERROR, report.getSeverity());
        assertTrue(report.getMessage().contains(NAME), report::toString);
        assertTrue(report.getMessage().contains("read-only"), report::toString);
        assertFalse(first.getModuleNames().contains(NAME));
    }
}
