package org.xvm.asm;

import java.io.File;
import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;
import java.util.Set;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests of where {@link DirRepository} keeps its persistent cache of module names. Each test gives
 * the repository its own cache and temporary directories, so none touches the user's real cache.
 */
public class DirRepositoryCacheTest {
    @TempDir
    Path temp;

    /**
     * The cache is in the user's home directory, in the same place on every platform, and there is
     * none without a usable home directory.
     */
    @Test
    public void userCacheDirIsInTheHomeDirectory() {
        Path home = temp.resolve("home");

        assertEquals(home.resolve(".xtclang/cache/dir-repository"),
                DirRepository.getUserCacheDir(home.toString()));

        assertNull(DirRepository.getUserCacheDir("relative"));
        assertNull(DirRepository.getUserCacheDir(null));
    }

    /**
     * A repository writes its cache, making the directories it needs, and a later repository for
     * the same directory reads it back instead of loading the module files.
     */
    @Test
    public void cacheIsWrittenAndReadBack() throws IOException {
        Path dirCache = temp.resolve("home/.xtclang/cache/dir-repository");
        Path dirRepo  = repository("repo", "one", "two");

        assertEquals(Set.of(name("one"), name("two")),
                new CountingRepository(dirRepo, dirCache).getModuleNames());
        assertEquals(1, cacheFiles(dirCache).size());

        CountingRepository repo = new CountingRepository(dirRepo, dirCache);
        assertEquals(Set.of(name("one"), name("two")), repo.getModuleNames());
        assertEquals(0, repo.loaded);
    }

    /**
     * Two repositories whose canonical paths have the same {@link String#hashCode} keep their
     * caches in two files.
     */
    @Test
    public void collidingPathsGetSeparateCaches() throws IOException {
        Path dirCache = temp.resolve("cache");
        Path dirOne   = repository("Aa", "one");
        Path dirTwo   = repository("BB", "two");
        assertEquals(dirOne.toFile().getCanonicalPath().hashCode(),
                dirTwo.toFile().getCanonicalPath().hashCode());

        assertEquals(Set.of(name("one")), new CountingRepository(dirOne, dirCache).getModuleNames());
        assertEquals(Set.of(name("two")), new CountingRepository(dirTwo, dirCache).getModuleNames());

        assertEquals(2, cacheFiles(dirCache).size());
    }

    /**
     * A repository in the temporary directory is a throwaway one, and writes no cache.
     */
    @Test
    public void temporaryRepositoryIsNotCached() throws IOException {
        Files.createDirectory(temp.resolve("tmp"));
        Path dirCache = temp.resolve("cache");
        Path dirRepo  = repository("tmp/repo", "one");

        assertEquals(Set.of(name("one")), new CountingRepository(dirRepo, dirCache).getModuleNames());

        assertEquals(List.of(), cacheFiles(dirCache));
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * A repository with the test's cache directory, and {@code tmp} in the test's directory as its
     * temporary directory, that counts the module files it loads to index them.
     */
    private class CountingRepository extends DirRepository {
        int loaded;

        CountingRepository(Path dirRepo, Path dirCache) throws IOException {
            super(dirRepo.toFile(), true, dirCache, temp.toRealPath().resolve("tmp"));
        }

        @Override
        protected ModuleInfo createModuleInfo(File file) {
            ++loaded;
            return super.createModuleInfo(file);
        }
    }

    /**
     * @param dirName  the repository directory's path in the test's directory
     * @param modules  the simple names of the modules to write there, each in a file of its name
     *
     * @return the repository directory
     */
    private Path repository(String dirName, String... modules) throws IOException {
        Path dir = Files.createDirectory(temp.resolve(dirName));
        for (String module : modules) {
            new FileStructure(name(module)).writeTo(dir.resolve(module + ".xtc").toFile());
        }
        return dir;
    }

    private static String name(String module) {
        return module + ".test.xtclang.org";
    }

    private static List<Path> cacheFiles(Path dirCache) throws IOException {
        if (!Files.isDirectory(dirCache)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dirCache)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".cache")).toList();
        }
    }
}
