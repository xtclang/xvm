package org.xvm.tool;

import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.XdkModules;

import org.xvm.asm.ErrorList;
import org.xvm.asm.FileStructure;

import org.xvm.testing.IntegrationTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.xvm.asm.Constants.ECSTASY_MODULE;

/**
 * {@code ecstasy} compiles from source without {@code mack}, the prototype module that holds NakedRef. No module imports
 * {@code mack}, so the compiler has to take it from the library itself.
 */
@IntegrationTest
class CompileEcstasyAloneTest {
    @Test
    void mackComesFromTheLibrary(@TempDir Path out) throws IOException {
        var main   = Path.of(System.getProperty("xtc.test.ecstasy.sources"));
        var errs   = new ErrorList(25);
        int result = Launcher.launch(Launcher.CMD_BUILD, new String[] {"--rebuild",
                "-r", main.resolve("resources").toString(), "-L", XdkModules.directory().getPath(),
                "-o", out.toString(), main.resolve("x/ecstasy.x").toString()}, new Console() {}, errs);

        assertEquals(0, result, () -> errs.getErrors().toString());
        try (var files = Files.list(out)) {
            assertEquals(List.of("ecstasy.xtc"), files.map(file -> file.getFileName().toString()).toList());
        }
        assertEquals(ECSTASY_MODULE,
                new FileStructure(out.resolve("ecstasy.xtc").toFile()).getModule().getName());
    }
}
