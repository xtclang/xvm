package org.xvm.asm;

import java.io.File;
import java.io.IOException;

import java.lang.management.ManagementFactory;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import java.util.function.BiConsumer;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.XdkModules;

import org.xvm.testing.Await;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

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

        assertEquals(home.resolve(".xtc/cache/dir-repository"),
                DirRepository.getUserCacheDir(home.toString()));

        assertNull(DirRepository.getUserCacheDir("relative"));
        assertNull(DirRepository.getUserCacheDir(null));
    }

    /**
     * The setting moves the cache into the root it names, the system property's before the
     * environment variable's, and a blank value is no setting. {@code off} turns the cache off;
     * so does any other value that is not an absolute path, {@code ~/...} too, as nothing expands
     * it, and one that is no path at all, each with a warning that names the setting and its
     * value. Without a setting, the cache stays in the home directory.
     */
    @Test
    public void settingMovesTheCacheOrTurnsItOff() {
        String       home     = temp.resolve("home").toString();
        Path         moved    = temp.resolve("moved");
        Path         other    = temp.resolve("other");
        List<String> warnings = new ArrayList<>();
        BiConsumer<String, String> refuse = (name, value) -> warnings.add(name + "=" + value);

        assertEquals(moved.resolve("dir-repository"),
                DirRepository.getCacheDir(moved.toString(), null, home, refuse));
        assertEquals(moved.resolve("dir-repository"),
                DirRepository.getCacheDir(null, moved.toString(), home, refuse));
        assertEquals(moved.resolve("dir-repository"),
                DirRepository.getCacheDir(moved.toString(), other.toString(), home, refuse));
        assertEquals(moved.resolve("dir-repository"),
                DirRepository.getCacheDir(" ", moved.toString(), home, refuse));

        assertNull(DirRepository.getCacheDir("off", moved.toString(), home, refuse));
        assertNull(DirRepository.getCacheDir(null, "off", home, refuse));

        Path dirDefault = DirRepository.getUserCacheDir(home);
        assertEquals(dirDefault, DirRepository.getCacheDir(null, null, home, refuse));
        assertEquals(dirDefault, DirRepository.getCacheDir(null, "", home, refuse));
        assertEquals(dirDefault, DirRepository.getCacheDir("", " ", home, refuse));
        assertEquals(List.of(), warnings);

        assertNull(DirRepository.getCacheDir(null, "relative", home, refuse));
        assertNull(DirRepository.getCacheDir("~/cache", moved.toString(), home, refuse));
        assertNull(DirRepository.getCacheDir(null, "/x\0y", home, refuse));
        assertEquals(List.of("XTC_CACHE_DIR=relative", "xtc.cache.directory=~/cache",
                "XTC_CACHE_DIR=/x\0y"), warnings);
    }

    /**
     * The setting reaches the repositories of a JVM that a process starts: the environment
     * variable {@code XTC_CACHE_DIR} moves the cache out of the home directory, {@code off} turns
     * it off, so that nothing is written, a relative path turns it off with one warning on
     * standard error, and the system property {@code xtc.cache.directory} wins over the variable.
     * Each run is a JVM of its own, as the setting is read when the class loads.
     */
    @Test
    public void settingReachesAStartedJvm() throws IOException, InterruptedException {
        Path   dirRepo = repository("repo", "one");
        Path   home    = temp.resolve("home");
        Path   moved   = temp.resolve("moved");
        String listed  = "[" + name("one") + "]";

        assertEquals(listed, probe(dirRepo, null, moved.toString()));
        assertEquals(1, cacheFiles(moved.resolve("dir-repository")).size());
        assertFalse(Files.exists(home));

        List<Path> before = paths();
        assertEquals(listed, probe(dirRepo, null, "off"));
        assertEquals(before, paths());

        // the warning and the listing share the output, in either order
        assertEquals(List.of("WARNING: REPOSITORY-03: XTC_CACHE_DIR=\"relative\" is not an"
                        + " absolute path, so the module index cache is off; \"off\" turns it off"
                        + " without this warning", listed),
                probe(dirRepo, null, "relative").lines().sorted().toList());
        assertEquals(before, paths());

        Path property = temp.resolve("property");
        Path other    = temp.resolve("other");
        assertEquals(listed, probe(dirRepo, property.toString(), other.toString()));
        assertEquals(1, cacheFiles(property.resolve("dir-repository")).size());
        assertFalse(Files.exists(other));
        assertFalse(Files.exists(home));
    }

    /**
     * A repository writes its cache, making the directories it needs, and a later repository for
     * the same directory reads it back instead of loading the module files.
     */
    @Test
    public void cacheIsWrittenAndReadBack() throws IOException {
        Path dirCache = temp.resolve("home/.xtc/cache/dir-repository");
        Path dirRepo  = repository("repo", "one", "two");

        assertEquals(Set.of(name("one"), name("two")),
                new CountingRepository(dirRepo, dirCache).getModuleNames());
        assertEquals(1, cacheFiles(dirCache).size());

        CountingRepository repo = new CountingRepository(dirRepo, dirCache);
        assertEquals(Set.of(name("one"), name("two")), repo.getModuleNames());
        assertEquals(0, repo.loaded);
    }

    /**
     * A module file that cannot be read is reported to each repository's listener, also where the
     * index that an earlier repository saved has it as unreadable, and once however often the
     * repository is asked.
     */
    @Test
    public void unreadableFileIsReportedToEachRepositoryOnce() throws IOException {
        Path dirCache = temp.resolve("cache");
        Path dirRepo  = repository("repo", "one");
        Path broken   = Files.writeString(dirRepo.resolve("broken.xtc"), "not a module");

        for (int i = 0; i < 2; ++i) {
            List<String>  reports = new ArrayList<>();
            DirRepository repo    = new CountingRepository(dirRepo, dirCache, err -> reports.add(err.getCode() + " " + err.getParams()[0]));
            assertEquals(Set.of(name("one")), repo.getModuleNames());
            assertNull(repo.loadModule("broken"));
            assertEquals(List.of(ModuleRepository.UNREADABLE_MODULE + " " + broken), reports);
            assertEquals(1, cacheFiles(dirCache).size());
        }
    }

    /**
     * A module file that the saved index has as readable, and that cannot be read when its module
     * is asked for, is reported once, however often the module is asked for.
     */
    @Test
    public void fileThatTheIndexTakesForReadableIsReportedOnce() throws IOException {
        Path dirCache = temp.resolve("cache");
        Path dirRepo  = repository("repo", "one");
        Path file     = dirRepo.resolve("one.xtc");
        assertEquals(Set.of(name("one")), new CountingRepository(dirRepo, dirCache).getModuleNames());

        // the same size and time, which is all that the index compares
        var time = Files.getLastModifiedTime(file);
        Files.write(file, new byte[(int) Files.size(file)]);
        Files.setLastModifiedTime(file, time);

        List<String>  reports = new ArrayList<>();
        DirRepository repo    = new CountingRepository(dirRepo, dirCache, err -> reports.add(err.getCode()));
        assertNull(repo.loadModule(name("one")));
        assertNull(repo.loadModule(name("one")));
        assertEquals(List.of(ModuleRepository.UNREADABLE_MODULE), reports);
    }

    @Test
    public void aSavedIndexCannotHideAChangeInReadPermission() throws IOException {
        Path dirCache = temp.resolve("cache");
        Path dirRepo  = repository("repo", "one");
        File file     = dirRepo.resolve("one.xtc").toFile();
        assertEquals(Set.of(name("one")), new CountingRepository(dirRepo, dirCache).getModuleNames());
        try {
            assumeTrue(file.setReadable(false, false) && !file.canRead());
            var errors = new ArrayList<String>();
            var repo   = new CountingRepository(dirRepo, dirCache, err -> errors.add(err.getCode()));
            assertEquals(Set.of(), repo.getModuleNames());
            assertEquals(List.of(ModuleRepository.UNREADABLE_MODULE), errors);

            errors.clear();
            var single = new FileRepository(file, true, err -> errors.add(err.getCode()));
            assertEquals(Set.of(), single.getModuleNames());
            assertEquals(List.of(ModuleRepository.UNREADABLE_MODULE), errors);
        } finally {
            file.setReadable(true);
        }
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
     * The main class of the JVMs that {@link #probe} starts: it prints the module names of the
     * repository in the directory {@code args[0]}, which the constructor that a tool uses reads.
     */
    public static final class Probe {
        public static void main(String[] args) {
            System.out.println(new DirRepository(new File(args[0]), true, ErrorListener.STDERR).getModuleNames());
        }
    }

    /**
     * Run {@link Probe} over a repository in a JVM of its own, with {@code home} in the test's
     * directory as its home directory, {@code tmp} as its temporary directory, which
     * {@link #paths} leaves out, and the cache setting: {@code xtc.cache.directory} and
     * {@code XTC_CACHE_DIR}, each null for none. Its wait ends only when the JVM does, or when
     * nothing has used CPU for a while, which fails the test, so no speed of the machine decides
     * the result.
     *
     * @param dirRepo    the repository directory
     * @param sProperty  the system property's value, or null
     * @param sEnv       the environment variable's value, or null
     *
     * @return what the JVM wrote to standard output and standard error, stripped
     */
    private String probe(Path dirRepo, String sProperty, String sEnv)
            throws IOException, InterruptedException {
        Path         dirTmp  = Files.createDirectories(temp.resolve("tmp"));
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (ManagementFactory.getRuntimeMXBean().getInputArguments().contains("--enable-preview")) {
            command.add("--enable-preview");
        }
        command.addAll(List.of("-cp", System.getProperty("java.class.path"),
                "-Duser.home=" + temp.resolve("home"), "-Djava.io.tmpdir=" + dirTmp));
        if (sProperty != null) {
            command.add("-Dxtc.cache.directory=" + sProperty);
        }
        command.addAll(List.of(Probe.class.getName(), dirRepo.toString()));

        Path           output  = Files.createTempFile(dirTmp, "probe", ".out");
        ProcessBuilder builder = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment().remove("XTC_CACHE_DIR");
        if (sEnv != null) {
            builder.environment().put("XTC_CACHE_DIR", sEnv);
        }

        Process process = builder.start();
        try {
            Await.waitFor(process, "the cache probe");
        } finally {
            process.destroyForcibly();
        }
        assertEquals(0, process.exitValue());
        return Files.readString(output).strip();
    }

    /**
     * A repository with the test's cache directory, and {@code tmp} in the test's directory as its
     * temporary directory, that counts the module files it loads to index them.
     */
    private class CountingRepository extends DirRepository {
        int loaded;

        CountingRepository(Path dirRepo, Path dirCache) throws IOException {
            this(dirRepo, dirCache, XdkModules.FAIL_ON_UNREADABLE);
        }

        CountingRepository(Path dirRepo, Path dirCache, ErrorListener errs) throws IOException {
            super(dirRepo.toFile(), true, dirCache, temp.toRealPath().resolve("tmp"), errs);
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

    /**
     * @return every file and directory in the test's directory, in order, but those in the
     *         temporary directory of the JVMs that {@link #probe} starts
     */
    private List<Path> paths() throws IOException {
        Path dirTmp = temp.resolve("tmp");
        try (Stream<Path> paths = Files.walk(temp)) {
            return paths.filter(path -> !path.startsWith(dirTmp)).sorted().toList();
        }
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
