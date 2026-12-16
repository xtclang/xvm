package org.xtclang.plugin.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The revision of a javatools jar ({@link XtcLspSourceSetTask#javatoolsRevision}) tells two builds of the compiler and
 * runtime apart, but not two builds of the same one at other commits or branches, whose build information alone differs;
 * the commit and branch that the build information names are read beside it, for people, and take no part in it.
 */
class JavatoolsRevisionTest {
    private static final String INFO = "#Build information generated at build time\ngit.commit=%s\ngit.status=%s\nxdk.version=%s\n";
    private static final String COMMIT = "9ef548a06695da8d26fe38cadae319589f6825d8";
    private static final String LATER = "c459577e98f2112f7b34a1d1b0e2c3d4e5f60718";
    private static final String ONLY_COMMIT = "#Build information generated at build time\ngit.commit=%s\nxdk.version=0.4.4\n";

    @Test
    void aJarBuiltAtAnotherCommitOrBranchHasTheSameRevisionAndOneWithAnotherClassOrVersionAnother() throws IOException {
        final var built = revision("org/xvm/Compiler.class", "a compiler", INFO.formatted("82488d09", "lagergren/foreign-xdk", "0.4.4"));
        // another commit and branch, and the entries in another order
        final var later = new LinkedHashMap<String, String>();
        later.put("build-info.properties", INFO.formatted("f2112f7b", "master", "0.4.4"));
        later.put("org/xvm/Compiler.class", "a compiler");
        assertEquals(built, XtcLspSourceSetTask.javatoolsRevision(jar(later)));
        assertNotEquals(built, revision("org/xvm/Compiler.class", "another compiler", INFO.formatted("82488d09", "lagergren/foreign-xdk", "0.4.4")));
        assertNotEquals(built, revision("org/xvm/Compiler.class", "a compiler", INFO.formatted("82488d09", "lagergren/foreign-xdk", "0.4.5")));
        assertNotEquals(built, revision("org/xvm/Runtime.class", "a compiler", INFO.formatted("82488d09", "lagergren/foreign-xdk", "0.4.4")));
    }

    @Test
    void theCommitAndBranchThatTheBuildInformationNamesAreReadButTakeNoPartInTheRevision() throws IOException {
        final var built = XtcLspSourceSetTask.javatools(compiler(INFO.formatted(COMMIT, "master", "0.4.4")));
        final var later = XtcLspSourceSetTask.javatools(compiler(INFO.formatted(LATER, "lagergren/xdk-model", "0.4.4")));
        assertEquals(COMMIT, built.commit());
        assertEquals("master", built.branch());
        assertEquals(LATER, later.commit());
        assertEquals("lagergren/xdk-model", later.branch());
        assertEquals(built.revision(), later.revision());
        // a commit without a branch, and neither where the build information has no git. lines, or the jar has none
        final var unbranched = XtcLspSourceSetTask.javatools(compiler(ONLY_COMMIT.formatted(COMMIT)));
        assertEquals(COMMIT, unbranched.commit());
        assertNull(unbranched.branch());
        assertEquals(built.revision(), unbranched.revision());
        final var unnamed = XtcLspSourceSetTask.javatools(compiler("#Build information generated at build time\nxdk.version=0.4.4\n"));
        assertNull(unnamed.commit());
        assertNull(unnamed.branch());
        final var uninformed = XtcLspSourceSetTask.javatools(jar(Map.of("org/xvm/Compiler.class", "a compiler")));
        assertNull(uninformed.commit());
        assertNull(uninformed.branch());
    }

    @Test
    void anXdkHasTheCommitAndBranchOfItsJavatoolsOnlyWhereItsBuildInformationNamesThem(@TempDir final Path directory) throws IOException {
        final var named = compiler(INFO.formatted(COMMIT, "master", "0.4.4"));
        final var contents = XtcLspSourceSetTask.contents(Set.of(xdk(directory.resolve("named.zip"), named)));
        assertEquals(XtcLspSourceSetTask.javatoolsRevision(named), contents.get("javatools"));
        assertEquals(COMMIT, contents.get("commit"));
        assertEquals("master", contents.get("branch"));
        final var unbranched = XtcLspSourceSetTask.contents(
            Set.of(xdk(directory.resolve("unbranched.zip"), compiler(ONLY_COMMIT.formatted(COMMIT)))));
        assertEquals(COMMIT, unbranched.get("commit"));
        assertFalse(unbranched.containsKey("branch"), unbranched.toString());
        final var unnamed = compiler("xdk.version=0.4.4\n");
        final var without = XtcLspSourceSetTask.contents(Set.of(xdk(directory.resolve("unnamed.zip"), unnamed)));
        assertEquals(XtcLspSourceSetTask.javatoolsRevision(unnamed), without.get("javatools"));
        assertEquals(Set.of("modules", "javatools"), without.keySet());
        // nor where the distribution has no javatools
        final var none = XtcLspSourceSetTask.contents(Set.of(xdk(directory.resolve("none.zip"), null)));
        assertEquals(Set.of("modules"), none.keySet());
    }

    private static String revision(final String name, final String content, final String info) throws IOException {
        final var entries = new LinkedHashMap<String, String>();
        entries.put(name, content);
        entries.put("build-info.properties", info);
        return XtcLspSourceSetTask.javatoolsRevision(jar(entries));
    }

    /**
     * A javatools jar with a class and the build information {@code info}.
     */
    private static byte[] compiler(final String info) throws IOException {
        return jar(Map.of("org/xvm/Compiler.class", "a compiler", "build-info.properties", info));
    }

    /**
     * An XDK distribution at {@code archive} with a module and the {@code javatools} jar,
     * if not null; the archive.
     */
    private static File xdk(final Path archive, final byte[] javatools) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("xdk/lib/ecstasy.xtc"));
            zip.write("the library".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if (javatools != null) {
                zip.putNextEntry(new ZipEntry("xdk/javatools/javatools.jar"));
                zip.write(javatools);
                zip.closeEntry();
            }
        }
        return archive.toFile();
    }

    private static byte[] jar(final Map<String, String> entries) throws IOException {
        final var bytes = new ByteArrayOutputStream();
        try (var jar = new ZipOutputStream(bytes)) {
            jar.putNextEntry(new ZipEntry("META-INF/"));
            jar.closeEntry();
            for (final var entry : entries.entrySet()) {
                jar.putNextEntry(new ZipEntry(entry.getKey()));
                jar.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
