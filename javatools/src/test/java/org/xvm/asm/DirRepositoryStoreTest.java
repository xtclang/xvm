package org.xvm.asm;

import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DirRepository#storeModule} replaces the module of the same name, and no other's file.
 */
public class DirRepositoryStoreTest {
    @TempDir
    Path dir;

    private Path file;

    @BeforeEach
    void storeFirst() throws IOException {
        repository().storeModule(module("test.first.org"));
        file = dir.resolve("test.xtc");
    }

    @Test
    void aModuleReplacesItsOwnFileInANewRepository() throws IOException {
        Path renamed = Files.move(file, dir.resolve("other.xtc"));
        repository().storeModule(module("test.first.org"));

        assertEquals(Set.of("test.first.org"), repository().getModuleNames());
        assertEquals(Set.of(renamed.getFileName().toString()), Set.of(dir.toFile().list()));
    }

    @Test
    void aModuleInTwoFilesReplacesTheOneThatIsLoaded() throws IOException {
        // the first copy has the name that a compile with --qualify gives the file; the others are on both sides of
        // the original in any order that a directory lists its files in by name
        for (String copy : List.of("test.first.org.xtc", "a.xtc", "z.xtc")) {
            Path other = Files.copy(file, dir.resolve(copy));
            for (String version : List.of("1.0", "2.0")) {
                // as old as each other, and older than what is stored now
                Files.setLastModifiedTime(file, FileTime.fromMillis(1_000));
                Files.setLastModifiedTime(other, FileTime.fromMillis(1_000));
                repository().storeModule(module("test.first.org", version));

                assertEquals(new Version(version), repository().loadModule("test.first.org").getVersion(), copy);
            }
            Files.delete(other);
        }
    }

    @Test
    void theNewestFileOfAModuleIsLoadedWhateverItsName() throws IOException {
        // what a compile with --qualify leaves next to the file of one without it
        Path qualified = dir.resolve("test.first.org.xtc");
        write(file, "1.0", 1_000);
        write(qualified, "2.0", 2_000);
        assertEquals(new Version("2.0"), repository().loadModule("test.first.org").getVersion());

        write(file, "3.0", 3_000);
        assertEquals(new Version("3.0"), repository().loadModule("test.first.org").getVersion());
    }

    @Test
    void aModuleDoesNotReplaceAnotherOfTheSameUnqualifiedName() throws IOException {
        assertRefused("test.second.org");
    }

    @Test
    void aModuleDoesNotReplaceAnotherWhoseNameDiffersInCase() throws IOException {
        if (Files.exists(dir.resolve("TEST.xtc"))) {
            assertRefused("Test.first.org");
        } else {
            // the file system keeps the two apart
            repository().storeModule(module("Test.first.org"));
            assertEquals(Set.of("test.first.org", "Test.first.org"), repository().getModuleNames());
        }
    }

    @Test
    void aModuleDoesNotReplaceAnotherThatTookItsFileSinceTheDirectoryWasRead() throws IOException {
        DirRepository repository = repository();
        assertEquals(Set.of("test.first.org"), repository.getModuleNames());
        module("test.second.org").getFileStructure().writeTo(file.toFile());
        byte[] before = Files.readAllBytes(file);

        assertThrows(IOException.class, () -> repository.storeModule(module("test.first.org")));

        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void aFileThatIsNoModuleIsReplaced() throws IOException {
        Files.writeString(file, "not a module");
        repository().storeModule(module("test.second.org"));

        assertEquals(Set.of("test.second.org"), repository().getModuleNames());
    }

    private void assertRefused(String name) throws IOException {
        byte[]      before = Files.readAllBytes(file);
        IOException e      = assertThrows(IOException.class, () -> repository().storeModule(module(name)));

        assertTrue(e.getMessage().contains(name) && e.getMessage().contains("test.first.org"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(Set.of("test.first.org"), repository().getModuleNames());
    }

    private DirRepository repository() {
        return new DirRepository(dir.toFile(), false, null, null, new ErrorList());
    }

    private static void write(Path file, String version, long time) throws IOException {
        module("test.first.org", version).getFileStructure().writeTo(file.toFile());
        Files.setLastModifiedTime(file, FileTime.fromMillis(time));
    }

    private static ModuleStructure module(String name, String version) {
        ModuleStructure module = module(name);
        module.setVersion(new Version(version));
        return module;
    }

    private static ModuleStructure module(String name) {
        return new FileStructure(name).getModule();
    }
}
