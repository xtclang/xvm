package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.adapter.xdk.XdkToolchain
import org.xvm.runtime.debug.DebugProtocol
import java.io.File
import java.nio.file.Path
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
        // its copy holds the distribution's files, in the temporary directory, which its key says
        assertThat(toolchain.directory.parentFile.canonicalFile).isEqualTo(File(System.getProperty("java.io.tmpdir")).canonicalFile)
        assertThat(
            toolchain.libraries.listFiles().orEmpty().map {
                it.name
            },
        ).containsExactlyInAnyOrderElementsOf(OwnXdk.bundledModules.map { it.name })
        // its javatools, as its revision says, which a copy of the same files, such as another archive's, has too
        assertThat(
            XdkToolchain.javatoolsRevision(toolchain.javatools.readBytes()),
        ).isEqualTo(XdkToolchain.javatoolsRevision(javatools.readBytes()))
        assertThat(XdkToolchain.keyOf(toolchain.libraries, toolchain.javatools)).isEqualTo(toolchain.key)
        assertThat(XdkToolchain.key(xdk.modules!!, xdk.javatools!!)).isEqualTo(toolchain.key)
        assertThat(toolchain.directory.resolve(".complete").readText()).isEqualTo(toolchain.key)
        assertThat(toolchain.described).isEqualTo("XDK 0.9.0")
        // the same distribution again is the same toolchain, and so is another archive of the same files
        assertThat(XdkToolchain.resolve(xdk)).isEqualTo(resolved)
        val copy = OwnXdk.distribution(root.resolve("elsewhere/xdk.zip"), javatools)
        val again = XdkToolchain.resolve(OwnXdk.xdk(copy)) as XdkToolchain.Resolved.Own
        assertThat(again.toolchain.key).isEqualTo(toolchain.key)
        assertThat(again.toolchain.directory).isEqualTo(toolchain.directory)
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
        assertThat(XdkToolchain.javatoolsRevision(own.toolchain.javatools.readBytes()))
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
    fun `a toolchain whose directory is deleted or whose files change is made again, and one that nothing uses is let go`() {
        val javatools = OwnXdk.javatools(root.resolve("other/javatools.jar"), mapOf("META-INF/case.txt" to "made again".toByteArray()))
        val xdk = OwnXdk.xdk(OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), javatools))
        val revision = XdkToolchain.javatoolsRevision(javatools.readBytes())
        val toolchain = (XdkToolchain.resolve(xdk) as XdkToolchain.Resolved.Own).toolchain
        // a cleaner of the temporary directory deletes it, as macOS and systemd-tmpfiles do after some days
        toolchain.directory.deleteRecursively()
        val again = (XdkToolchain.resolve(xdk) as XdkToolchain.Resolved.Own).toolchain
        assertThat(again).isEqualTo(toolchain)
        assertThat(XdkToolchain.javatoolsRevision(again.javatools.readBytes())).isEqualTo(revision)
        // its files change, which a worker started from it finds: forgotten, and made again from the archive
        again.javatools.writeText("not a javatools")
        XdkToolchain.forget(again)
        val fresh = (XdkToolchain.resolve(xdk) as XdkToolchain.Resolved.Own).toolchain
        assertThat(XdkToolchain.javatoolsRevision(fresh.javatools.readBytes())).isEqualTo(revision)
        // a project uses it, then none: let go, so that the next resolution holds it anew
        XdkToolchain.hold(listOf(fresh))
        val used = XdkToolchain.resolution(xdk)
        assertThat(XdkToolchain.resolution(xdk)).isSameAs(used)
        XdkToolchain.release(listOf(fresh))
        assertThat(XdkToolchain.resolution(xdk)).isNotSameAs(used)
    }

    @Test
    fun `the bundled javatools speaks the server's worker protocol and has the revision that the build recorded`() {
        val jar = OwnXdk.bundledJavatools.readBytes()
        assertThat(XdkToolchain.protocolOf(jar)).isEqualTo(DebugProtocol.VERSION)
        assertThat(XdkToolchain.javatoolsRevision(jar)).isEqualTo(XdkLibraries.javatools)
    }

    private fun reason(xdk: XdkBuildModel.Xdk): String? = (XdkToolchain.resolve(xdk) as? XdkToolchain.Resolved.Unusable)?.reason
}
