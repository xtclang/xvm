package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.MessageType
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkLibraries
import java.io.File
import java.nio.file.Path

/**
 * The XDK that the server's `folderXdk` option names for the workspace folders without a Gradle build: what the user hears of it, and
 * what the service status says, for each value it can have. Without it, or with a blank one, nothing; one that names no
 * XDK, as one whose javatools.jar is no jar, says why; the bundled XDK says nothing; another says which folders build with it, as a Gradle build's folder is said
 * to, and leaves out the folders with a Gradle build, whose model says their XDK.
 */
class FolderXdkTest {
    @TempDir lateinit var directory: Path

    private val root: File by lazy { directory.toRealPath().toFile() }

    /** A workspace folder of [name], with a Gradle build of its own where [gradle] names its build file. */
    private fun folder(
        name: String,
        gradle: String? = null,
    ): String =
        root
            .resolve(name)
            .apply { mkdirs() }
            .also { folder -> gradle?.let { folder.resolve(it).writeText("") } }
            .toURI()
            .toString()

    @Test
    fun `without the setting, or with a blank one, nothing is said`() {
        val folders = listOf(folder("app"))
        for (path in listOf(null, "", "  ")) {
            val folderXdk = FolderXdk(path)
            assertThat(listOf(folderXdk.warning(), folderXdk.notice(folders), folderXdk.status(folders)))
                .describedAs("'$path'")
                .containsOnlyNulls()
        }
    }

    @Test
    fun `a setting that names no XDK says why`() {
        val folders = listOf(folder("app"))
        val missing = root.resolve("missing").path
        val empty = root.resolve("empty").apply { mkdirs() }.path
        // an XDK's layout, but a javatools.jar that is no jar, as an empty file
        val broken = CompilerTestSupport.installedXdk(root.resolve("broken"), ByteArray(0)).path
        mapOf(
            "xdk" to "xdk is not an absolute path",
            missing to "$missing does not exist",
            empty to "$empty is not an XDK, which has lib/ecstasy.xtc and javatools/javatools.jar",
            broken to "$broken is not an XDK: its javatools/javatools.jar has no build-info.properties",
        ).forEach { (path, problem) ->
            val folderXdk = FolderXdk(path)
            assertThat(folderXdk.warning()).isEqualTo(
                MessageParams(
                    MessageType.Warning,
                    "The XDK of the folders without a Gradle build, which the folderXdk setting names, cannot be used: $problem",
                ),
            )
            assertThat(folderXdk.notice(folders)).isNull()
            assertThat(folderXdk.status(folders)).isEqualTo(mapOf("path" to path, "problem" to problem))
        }
    }

    @Test
    fun `the bundled XDK is not said`() {
        val folders = listOf(folder("app"))
        val path = CompilerTestSupport.installedXdk(root.resolve("xdk")).path
        val folderXdk = FolderXdk(path)
        assertThat(folderXdk.warning()).isNull()
        assertThat(folderXdk.notice(folders)).isNull()
        assertThat(folderXdk.status(folders)).isEqualTo(mapOf("path" to path, "bundled" to true, "folders" to emptyMap<String, String>()))
    }

    @Test
    fun `another XDK is said of the folders without a Gradle build, in a Gradle build's words`() {
        val app = folder("app")
        val tool = folder("tool")
        val gradle = folder("gradle", "build.gradle.kts")
        val settings = folder("settings", "settings.gradle")
        val jar = CompilerTestSupport.javatools("xdk.version=9.9.9\ngit.commit=0123456789abcdef0123456789abcdef01234567\n")
        val path = CompilerTestSupport.installedXdk(root.resolve("xdk"), jar).path
        val folderXdk = FolderXdk(path)
        val other = "XDK 9.9.9 (0123456789), not the bundled XDK ${XdkLibraries.version}${XdkLibraries.build.noted}"
        val reason = "builds with $other"
        val heard = "with $other, and the language server analyzes, builds and runs only with the bundled XDK"
        assertThat(folderXdk.warning()).isNull()
        assertThat(folderXdk.notice(listOf(app, gradle, tool, settings)))
            .isEqualTo(MessageParams(MessageType.Info, "The folders app, tool build $heard"))
        assertThat(folderXdk.notice(listOf(gradle, app))).isEqualTo(MessageParams(MessageType.Info, "The folder app builds $heard"))
        // folders that all have a Gradle build hear nothing of it
        assertThat(folderXdk.notice(listOf(gradle, settings))).isNull()
        assertThat(folderXdk.status(listOf(app, gradle, tool)))
            .isEqualTo(mapOf("path" to path, "bundled" to false, "folders" to mapOf(app to reason, tool to reason)))
    }
}
