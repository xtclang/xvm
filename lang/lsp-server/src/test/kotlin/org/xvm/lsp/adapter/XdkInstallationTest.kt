package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalArgumentException
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkInstallation
import org.xvm.lsp.adapter.xdk.XdkLibraries
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * Reads an installed XDK as the Ecstasy plugin's export reads a Gradle build's, so that the server tells it from the
 * bundled XDK by the same comparison: the bundled XDK installed is the bundled one, and its javatools has the revision
 * that the server's build recorded; another module or another javatools makes another XDK, named by its jar's build
 * information; a directory without an XDK's files says what one has, and a javatools without build information, as a
 * file that is no jar, makes no XDK; and files that cannot be read say so.
 */
class XdkInstallationTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the bundled XDK installed is the bundled one, and its javatools has the revision that the server's build recorded`() {
        assertThat(XdkInstallation.javatools(CompilerTestSupport.bundledJavatools())?.revision).isEqualTo(XdkLibraries.javatools)
        val root = CompilerTestSupport.installedXdk(directory.resolve("xdk").toFile())
        val xdk = XdkInstallation.read(root)
        assertThat(xdk.modules).containsExactlyInAnyOrderElementsOf(XdkLibraries.revisions)
        assertThat(xdk.libraries).isEqualTo(root.resolve("lib"))
        assertThat(xdk.build).isEqualTo(XdkLibraries.build)
        assertThat(xdk.bundled).isTrue()
    }

    @Test
    fun `another module or another javatools makes another XDK, which its jar's build information names`() {
        val changed = CompilerTestSupport.installedXdk(directory.resolve("changed").toFile(), changed = "json.xtc")
        assertThat(XdkInstallation.read(changed).bundled).isFalse()
        val jar = CompilerTestSupport.javatools("xdk.version=9.9.9\ngit.commit=$COMMIT\ngit.status=feature\n")
        val other = XdkInstallation.read(CompilerTestSupport.installedXdk(directory.resolve("other").toFile(), jar))
        assertThat(other.bundled).isFalse()
        assertThat(other.version).isEqualTo("9.9.9")
        assertThat(other.described("0.4.4", XdkBuildModel.Build("c459577e98f2112f7b34a1d1b0e2c3d4e5f60718", "master")))
            .isEqualTo("XDK 9.9.9 (0123456789, feature), not the bundled XDK 0.4.4 (c459577e98, master)")
    }

    @Test
    fun `a javatools jar's revision leaves out the commit and branch it was built at, as the plugin's export does`() {
        fun read(
            info: String,
            code: String = "code",
        ) = checkNotNull(XdkInstallation.javatools(CompilerTestSupport.javatools(info, code)))
        val built = read("xdk.version=1.0\ngit.commit=aaaaaaaaaa\ngit.status=master\n")
        val later = read("\nxdk.version=1.0\ngit.commit=bbbbbbbbbb\ngit.status=other\n")
        assertThat(later.revision).isEqualTo(built.revision)
        assertThat(later.build).isEqualTo(XdkBuildModel.Build("bbbbbbbbbb", "other"))
        assertThat(read("xdk.version=1.1\ngit.commit=aaaaaaaaaa\n").revision).isNotEqualTo(built.revision)
        assertThat(read("xdk.version=1.0\n", "changed").revision).isNotEqualTo(built.revision)
    }

    @Test
    fun `a directory without an XDK's files says what an XDK has`() {
        val empty = directory.resolve("empty").toFile().apply { mkdirs() }
        assertThatIllegalArgumentException()
            .isThrownBy { XdkInstallation.read(empty) }
            .withMessage("$empty is not an XDK, which has lib/ecstasy.xtc and javatools/javatools.jar")
        // an XDK's lib directory, as `xtc build -L` names it, is not the XDK
        val root = CompilerTestSupport.installedXdk(directory.resolve("xdk").toFile())
        assertThatIllegalArgumentException().isThrownBy { XdkInstallation.read(File(root, "lib")) }.withMessageContaining("is not an XDK")
    }

    @Test
    fun `a javatools jar without build information, as bytes that are no jar, makes no XDK`() {
        for ((name, jar) in mapOf("empty" to ByteArray(0), "text" to "no jar".toByteArray())) {
            val root = CompilerTestSupport.installedXdk(directory.resolve(name).toFile(), jar)
            assertThat(XdkInstallation.javatools(jar)).describedAs(name).isNull()
            assertThatIllegalArgumentException()
                .isThrownBy { XdkInstallation.read(root) }
                .withMessage("$root is not an XDK: its javatools/javatools.jar has no build-info.properties")
        }
    }

    @Test
    fun `an XDK whose files cannot be read, as a lib directory that cannot be listed, says so`() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "POSIX permissions")
        val root = CompilerTestSupport.installedXdk(directory.resolve("xdk").toFile())
        val lib = root.resolve("lib").toPath()
        // its files can be opened by name, but not listed
        Files.setPosixFilePermissions(lib, PosixFilePermissions.fromString("-wx------"))
        try {
            assumeTrue(lib.toFile().list() == null, "a user whom permissions hold, as root is not")
            assertThatIllegalArgumentException()
                .isThrownBy { XdkInstallation.read(root) }
                .withMessage("the files of the XDK in $root cannot be read (${root.resolve("lib")} cannot be listed)")
        } finally {
            Files.setPosixFilePermissions(lib, PosixFilePermissions.fromString("rwx------"))
        }
    }

    private companion object {
        const val COMMIT = "0123456789abcdef0123456789abcdef01234567"
    }
}
