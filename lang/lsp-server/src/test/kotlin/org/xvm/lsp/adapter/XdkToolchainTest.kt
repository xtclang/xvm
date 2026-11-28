package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.adapter.xdk.XdkToolchain
import org.xvm.lsp.util.SessionLock
import org.xvm.lsp.util.UserTemporary
import org.xvm.runtime.debug.DebugProtocol
import java.io.File
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The own-XDK mode's toolchains ([XdkToolchain]): what the server builds and runs a project's modules with when its
 * Gradle build has another XDK, taken from the distribution that the build model names once it holds what the model
 * says, or from what a Gradle build extracted of a build tree's own XDK, and why there is none where it cannot be used.
 */
class XdkToolchainTest {
    @TempDir lateinit var directory: Path

    private val root: File get() = directory.toRealPath().toFile()

    @Test
    fun `the distribution of another XDK that holds what the model says is the toolchain that the server builds with`() {
        val javatools = OwnXdk.javatools(root.resolve("other/javatools.jar"))
        val archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), javatools)
        val xdk = OwnXdk.xdk(archive)
        assertThat(xdk.bundled).isFalse()
        val resolved = XdkToolchain.resolve(xdk)
        assertThat(resolved).isInstanceOf(XdkToolchain.Resolved.Own::class.java)
        val toolchain = (resolved as XdkToolchain.Resolved.Own).toolchain
        assertThat(toolchain.version).isEqualTo("0.9.0")
        assertThat(toolchain.source).isEqualTo(archive)
        assertThat(toolchain.protocol).isEqualTo(DebugProtocol.VERSION)
        // its copy, in this user's temporary root, holds the distribution's files, which its key says
        val temporary = UserTemporary(root.resolve("temporary").toPath().also { Files.createDirectories(it) }, "tester")
        val located = toolchain.located(temporary)
        assertThat(located.directory.parent).isEqualTo(temporary.root())
        assertThat(names(located.libraries)).containsExactlyInAnyOrderElementsOf(OwnXdk.bundledModules.map { it.name })
        // its javatools, as its revision says, which a copy of the same files, such as another archive's, has too
        assertThat(XdkToolchain.javatoolsRevision(Files.readAllBytes(located.javatools)))
            .isEqualTo(XdkToolchain.javatoolsRevision(javatools.readBytes()))
        assertThat(XdkToolchain.keyOf(located.libraries.toFile(), located.javatools.toFile())).isEqualTo(toolchain.key)
        assertThat(XdkToolchain.key(xdk.modules!!, xdk.javatools!!)).isEqualTo(toolchain.key)
        assertThat(toolchain.described).isEqualTo("XDK 0.9.0")
        // the same distribution again is the same toolchain, and so is another archive of the same files, in one directory
        assertThat(XdkToolchain.resolve(xdk)).isEqualTo(resolved)
        val copy = OwnXdk.distribution(root.resolve("elsewhere/xdk.zip"), javatools)
        val again = XdkToolchain.resolve(OwnXdk.xdk(copy)) as XdkToolchain.Resolved.Own
        assertThat(again.toolchain.key).isEqualTo(toolchain.key)
        assertThat(again.toolchain.located(temporary).directory).isEqualTo(located.directory)
    }

    @Test
    fun `a toolchain's directory that is a link, holds other files or is another user's is not used, and is written again or refused`() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "POSIX links and permissions")
        val javatools = OwnXdk.javatools(root.resolve("other/javatools.jar"))
        val archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), javatools)
        val toolchain = (XdkToolchain.resolve(OwnXdk.xdk(archive)) as XdkToolchain.Resolved.Own).toolchain
        val stranger = AtomicBoolean()
        val temporary =
            UserTemporary(root.resolve("temporary").toPath().also { Files.createDirectories(it) }, "tester") {
                // the toolchain's directory alone, once set, as another user's who made it at its name
                !(stranger.get() && it.fileName.toString().matches(Regex("xtc-lsp-toolchain-[0-9a-f]{16}")))
            }
        val dir = toolchain.located(temporary).directory
        val revisions = revisions(dir)
        // its javatools changed, a module more and a folder more: written again, as a worker would load them all
        Files.writeString(dir.resolve("javatools.jar"), "not a javatools")
        Files.writeString(dir.resolve("lib/planted.xtc"), "a module more")
        Files.createDirectory(dir.resolve("planted"))
        assertThat(toolchain.located(temporary).directory).isEqualTo(dir)
        assertThat(revisions(dir)).isEqualTo(revisions)
        // a module that is a link, though to a file of its very bytes, which can change under it
        val module = dir.resolve("lib").resolve(OwnXdk.bundledModules.first().name)
        val outside = Files.copy(module, root.resolve("outside.xtc").toPath())
        Files.delete(module)
        Files.createSymbolicLink(module, outside)
        assertThat(toolchain.located(temporary).directory).isEqualTo(dir)
        assertThat(Files.isSymbolicLink(module)).isFalse()
        assertThat(revisions(dir)).isEqualTo(revisions)
        assertThat(outside).describedAs("What the link named, which the server leaves").exists()
        // the directory is a link to one with the very files: the link goes, not what it names
        val elsewhere = root.resolve("elsewhere").toPath()
        Files.move(dir, elsewhere)
        Files.createSymbolicLink(dir, elsewhere)
        assertThat(toolchain.located(temporary).directory).isEqualTo(dir)
        assertThat(Files.isSymbolicLink(dir)).isFalse()
        assertThat(revisions(dir)).isEqualTo(revisions)
        assertThat(revisions(elsewhere)).describedAs("The directory that the link named").isEqualTo(revisions)
        // another user's, which holds other files: neither used nor deleted, but refused
        Files.writeString(dir.resolve("javatools.jar"), "another user's javatools")
        stranger.set(true)
        assertThatThrownBy {
            toolchain.located(
                temporary,
            )
        }.isInstanceOf(IOException::class.java).hasMessageContaining("cannot be made to hold")
        assertThat(Files.readString(dir.resolve("javatools.jar"))).isEqualTo("another user's javatools")
        // and a source that no longer holds the toolchain writes nothing
        stranger.set(false)
        Files.writeString(dir.resolve("javatools.jar"), "another javatools")
        OwnXdk.distribution(archive, null)
        assertThatThrownBy {
            toolchain.located(
                temporary,
            )
        }.isInstanceOf(IOException::class.java).hasMessageContaining("import the build again")
    }

    @Test
    fun `an XDK whose distribution the server cannot use has a reason and no toolchain`() {
        val javatools = OwnXdk.javatools(root.resolve("other/javatools.jar"))
        val archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), javatools)
        val xdk = OwnXdk.xdk(archive)
        assertThat(
            reason(xdk.copy(distribution = null)),
        ).isEqualTo("the Gradle model names no distribution of it, as an XTC plugin older than the server's")
        assertThat(
            reason(xdk.copy(distribution = root.resolve("gone.zip"))),
        ).startsWith("its distribution ${root.resolve("gone.zip")} cannot be read")
        // one that holds other module files than the model says, as when the archive was replaced since the import
        assertThat(reason(xdk.copy(modules = xdk.modules!!.drop(1))))
            .isEqualTo("its distribution $archive no longer holds what the Gradle model says; import the build again")
        assertThat(reason(xdk.copy(javatools = "another")))
            .isEqualTo("its distribution $archive no longer holds what the Gradle model says; import the build again")
        // a javatools without the worker protocol, as every released one, or with another protocol
        val protocol = "org/xvm/runtime/debug/DebugProtocol.class"
        val unnumbered =
            OwnXdk.distribution(
                root.resolve("unnumbered.zip"),
                OwnXdk.javatools(
                    root.resolve("unnumbered/javatools.jar"),
                    mapOf(protocol to null),
                ),
            )
        assertThat(reason(OwnXdk.xdk(unnumbered))).isEqualTo("its javatools speaks no worker protocol")
        val older =
            OwnXdk.distribution(
                root.resolve("older.zip"),
                OwnXdk.javatools(
                    root.resolve("older/javatools.jar"),
                    mapOf(protocol to OwnXdk.protocolClass(3)),
                ),
            )
        assertThat(reason(OwnXdk.xdk(older))).isEqualTo("its javatools speaks worker protocol 3, not the server's ${DebugProtocol.VERSION}")
        // and a distribution without a javatools
        val bare = OwnXdk.distribution(root.resolve("bare.zip"), null)
        assertThat(reason(xdk.copy(distribution = bare))).isEqualTo("its distribution $bare has no javatools.jar")
    }

    @Test
    fun `a build tree's own XDK is what a Gradle build extracted of it, and the bundled XDK where that is the bundle`() {
        val libraries = root.resolve("app/build/xtc/xdk/lib")
        val xdk = XdkBuildModel.Xdk("0.4.5-SNAPSHOT", libraries, project = ":xdk")
        assertThat(reason(xdk)).isEqualTo("no Gradle build of the project has extracted it into $libraries yet")
        // the plugin's extractXdk puts the XDK's module files and its javatools in one directory
        libraries.mkdirs()
        OwnXdk.bundledModules.forEach { it.copyTo(libraries.resolve(it.name)) }
        OwnXdk.bundledJavatools.copyTo(libraries.resolve("javatools.jar"))
        assertThat(XdkToolchain.resolve(xdk)).isEqualTo(XdkToolchain.Resolved.Bundled)
        // once a build extracted another javatools there, it is another XDK, which the server builds with
        OwnXdk.javatools(libraries.resolve("javatools.jar"))
        val own = XdkToolchain.resolve(xdk) as XdkToolchain.Resolved.Own
        assertThat(own.toolchain.source).isEqualTo(libraries)
        assertThat(XdkToolchain.javatoolsRevision(Files.readAllBytes(own.toolchain.located().javatools)))
            .isEqualTo(XdkToolchain.javatoolsRevision(libraries.resolve("javatools.jar").readBytes()))
    }

    @Test
    fun `a failure to read an XDK is tried again, a lasting reason is kept, and a file whose name could be a path is refused`() {
        val javatools = OwnXdk.javatools(root.resolve("other/javatools.jar"))
        val archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), javatools)
        val gone = OwnXdk.xdk(archive).copy(distribution = root.resolve("gone.zip"))
        val failed = XdkToolchain.resolution(gone).also { it.join() }
        assertThat((failed.join() as XdkToolchain.Resolved.Unusable).lasting).isFalse()
        assertThat(XdkToolchain.resolution(gone)).isNotSameAs(failed)
        val mismatched = OwnXdk.xdk(archive).copy(javatools = "another")
        val kept = XdkToolchain.resolution(mismatched).also { it.join() }
        assertThat(XdkToolchain.resolution(mismatched)).isSameAs(kept)
        // an entry named as Windows takes a path, which a copy of its files would write elsewhere
        val sneaky = root.resolve("sneaky.zip")
        ZipOutputStream(sneaky.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("xdk/lib/a\\..\\..\\x.xtc"))
            out.write(OwnXdk.bundledModules.first().readBytes())
            out.closeEntry()
        }
        assertThat(reason(OwnXdk.xdk(archive).copy(distribution = sneaky)))
            .isEqualTo("its distribution $sneaky holds a file named xdk/lib/a\\..\\..\\x.xtc, which the server does not take")
    }

    @Test
    fun `a toolchain whose directory is deleted is made again at its next use, and one that nothing uses is let go`() {
        val javatools = OwnXdk.javatools(root.resolve("other/javatools.jar"), mapOf("META-INF/case.txt" to "made again".toByteArray()))
        val xdk = OwnXdk.xdk(OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), javatools))
        val revision = XdkToolchain.javatoolsRevision(javatools.readBytes())
        val toolchain = (XdkToolchain.resolve(xdk) as XdkToolchain.Resolved.Own).toolchain
        val temporary = UserTemporary(root.resolve("temporary").toPath().also { Files.createDirectories(it) }, "tester")
        val dir = toolchain.located(temporary).directory
        // a cleaner of old files deletes it, as macOS and systemd-tmpfiles do after some days
        assertThat(temporary.delete(dir)).isTrue()
        assertThat(XdkToolchain.javatoolsRevision(Files.readAllBytes(toolchain.located(temporary).javatools))).isEqualTo(revision)
        // a project uses it, then none: its hold is let go, which another process can then take for none
        XdkToolchain.hold(listOf(toolchain))
        assertThat(SessionLock.held(dir, SessionLock.beside(dir))).isTrue()
        XdkToolchain.release(listOf(toolchain))
        assertThat(SessionLock.held(dir, SessionLock.beside(dir))).isFalse()
        // and its next use holds it again
        toolchain.located(temporary)
        assertThat(SessionLock.held(dir, SessionLock.beside(dir))).isTrue()
    }

    @Test
    fun `the bundled javatools speaks the server's worker protocol and has the revision that the build recorded`() {
        val jar = OwnXdk.bundledJavatools.readBytes()
        assertThat(XdkToolchain.protocolOf(jar)).isEqualTo(DebugProtocol.VERSION)
        assertThat(XdkToolchain.javatoolsRevision(jar)).isEqualTo(XdkLibraries.javatools)
    }

    private fun reason(xdk: XdkBuildModel.Xdk): String? = (XdkToolchain.resolve(xdk) as? XdkToolchain.Resolved.Unusable)?.reason

    private fun names(directory: Path): List<String> = Files.list(directory).use { files -> files.toList() }.map { it.fileName.toString() }

    /** The SHA-256 of each file under [directory], by its path in it; an entry that is no file, not followed, has none. */
    private fun revisions(directory: Path): Map<String, String?> =
        Files
            .walk(directory)
            .use { files ->
                files.toList()
            }.filter { it != directory && !Files.isDirectory(it, NOFOLLOW_LINKS) }
            .associate {
                directory.relativize(it).toString() to
                    it.takeIf { Files.isRegularFile(it, NOFOLLOW_LINKS) }?.let { file -> OwnXdk.sha256(Files.readAllBytes(file)) }
            }
}
