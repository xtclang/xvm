package org.xvm.tool;

import static java.time.temporal.ChronoUnit.SECONDS;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import java.time.Duration;
import java.time.Instant;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.asm.ErrorList;
import org.xvm.asm.FileStructure;

/**
 * {@code xtc build --qualify} names a compiled module file after the module's qualified name; without
 * the option, {@code module Hello.example.org} in {@code Hello.x} compiles to {@code Hello.xtc}.
 */
class CompilerQualifyTest {
    private static final String QUALIFIED = "Hello.example.org.xtc";
    private static final String SIMPLE    = "Hello.xtc";

    @TempDir
    Path work;

    private Path source;

    @BeforeEach
    void writeSource() throws IOException {
        // in a directory of its own, as the compiler takes the source's directory for its resources
        source = Files.createDirectory(work.resolve("src")).resolve("Hello.x");
        Files.writeString(source, "module Hello.example.org {}\n");
    }

    @Test
    void theOptionNamesTheFileAfterTheQualifiedModuleName() throws IOException, URISyntaxException {
        Path out = build("--qualify");
        assertTrue(Files.isRegularFile(out.resolve(QUALIFIED)), () -> QUALIFIED + " is missing from " + list(out));
        assertFalse(Files.exists(out.resolve(SIMPLE)), () -> SIMPLE + " was written: " + list(out));
        assertEquals("Hello.example.org", new FileStructure(out.resolve(QUALIFIED).toFile()).getModuleId().getName());
    }

    @Test
    void withoutTheOptionTheFileHasTheSimpleName() throws IOException, URISyntaxException {
        Path out = build();
        assertTrue(Files.isRegularFile(out.resolve(SIMPLE)), () -> SIMPLE + " is missing from " + list(out));
        assertFalse(Files.exists(out.resolve(QUALIFIED)), () -> QUALIFIED + " was written: " + list(out));
    }

    @Test
    void refusesOutputNamesThatFoldToOneBeforeWriting() throws IOException, URISyntaxException {
        Path first  = Files.createDirectory(work.resolve("first"));
        Path second = Files.createDirectory(work.resolve("second"));
        for (String name : List.of("Stra\u00DFe", "STRASSE", "STRA\u1E9EE")) {
            source = Files.writeString(first.resolve("Stra\u00DFe.x"), "module First {}\n");
            Path other = Files.writeString(second.resolve(name + ".x"), "module Second {}\n");
            Path out   = Files.createTempDirectory(work, "out");
            assertEquals(1, launch(out, other.toString()));
            assertTrue(list(out).isEmpty(), () -> "Unexpected output: " + list(out));
            assertEquals(0, launch(out, "--qualify", other.toString()));
            assertEquals(List.of("First.xtc", "Second.xtc"), list(out));
        }
    }

    @Test
    void aSecondBuildWithTheOptionFindsTheModuleUpToDate() throws IOException, URISyntaxException {
        Path out    = build("--qualify");
        Path binary = out.resolve(QUALIFIED);
        assertTrue(Files.isRegularFile(binary), () -> QUALIFIED + " is missing from " + list(out));

        // the source an hour older than the binary, both older than the build, so that a rebuild shows in the
        // binary's time; whole seconds, which every file system keeps
        Instant  built   = Files.getLastModifiedTime(binary).toInstant().truncatedTo(SECONDS);
        FileTime binTime = FileTime.from(built.minus(Duration.ofHours(1)));
        FileTime srcTime = FileTime.from(built.minus(Duration.ofHours(2)));
        Files.setLastModifiedTime(source, srcTime);
        Files.setLastModifiedTime(source.getParent(), srcTime);
        Files.setLastModifiedTime(binary, binTime);

        assertEquals(0, launch(out, "--qualify"));
        assertEquals(binTime.toMillis(), Files.getLastModifiedTime(binary).toMillis(),
                "the up-to-date module was rebuilt");
        assertFalse(Files.exists(out.resolve(SIMPLE)), () -> SIMPLE + " was written: " + list(out));

        // and a source newer than the binary has it rebuilt
        Files.setLastModifiedTime(source, FileTime.from(built));
        assertEquals(0, launch(out, "--qualify"));
        assertTrue(Files.getLastModifiedTime(binary).toMillis() > binTime.toMillis(),
                "the out-of-date module was not rebuilt");
    }

    /**
     * @return the directory that {@code xtc build} wrote the module to, with the specified extra options
     */
    private Path build(String... options) throws IOException, URISyntaxException {
        Path out = Files.createTempDirectory(work, "out");
        assertEquals(0, launch(out, options));
        return out;
    }

    private int launch(Path out, String... options) throws URISyntaxException {
        var modules = CompilerQualifyTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");

        List<String> args = new ArrayList<>(List.of(options));
        args.addAll(List.of("-L", new File(modules.toURI()).getPath(), "-o", out.toString(), source.toString()));
        return Launcher.launch(Launcher.CMD_BUILD, args.toArray(String[]::new), new Console() {}, new ErrorList(25));
    }

    private static List<String> list(Path dir) {
        try (var files = Files.list(dir)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            return List.of(e.toString());
        }
    }
}
