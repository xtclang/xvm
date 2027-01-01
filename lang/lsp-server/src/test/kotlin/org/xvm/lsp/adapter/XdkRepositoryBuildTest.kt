package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.asm.FileStructure
import org.xvm.lsp.Heavy
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.model.Diagnostic
import org.xvm.testing.awaited
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Path

/**
 * An embedded build of the repository's own libraries, whose modules replace every bundled one. Heavy: it compiles all
 * of them from source.
 */
@Heavy
class XdkRepositoryBuildTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the repository's libraries build to the modules of Gradle's build, and an edit that leaves one as it was compiles it alone`() {
        val root = File(requireNotNull(System.getProperty("xtc.composite.root")) { "xtc.composite.root is not set" })
        val workspace = directory.toRealPath().toFile()
        root
            .listFiles { file -> file.name.startsWith("lib_") && file.resolve("src/main/x").isDirectory }
            .orEmpty()
            .forEach { it.resolve("src/main").copyRecursively(workspace.resolve("${it.name}/src/main")) }
        val folder = workspace.toURI().toString()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(workspace.path))

            fun build() = adapter.buildAsync(null, rebuild = false, folder = folder).awaited()
            val built = build()
            assertThat(built.diagnostics.filter { it.severity == Diagnostic.Severity.ERROR }).isEmpty()
            assertThat(built.succeeded).isTrue()
            // the bundled libraries are Gradle's, which stamps the XDK's version on each; both are written again, which
            // leaves out the constants that nothing uses, and are then the same bytes
            val replaced = XdkLibraries.moduleNames - setOf("mack.xtclang.org", "_native.xtclang.org")
            assertThat(built.modules.map { it.name }).containsExactlyInAnyOrderElementsOf(replaced)
            val different =
                built.artifacts.filterNot {
                    stamped(it.bytes()).contentEquals(written(requireNotNull(XdkLibraries.module(it.module)).fileStructure))
                }
            assertThat(different.map { it.module }).isEmpty()

            val json = workspace.resolve("lib_json/src/main/x/json.x")
            json.appendText("\n")
            adapter.didChangeWatchedFile(json.toURI().toString(), 2)
            assertThat(build().modules.filterNot { it.reused }.map { it.name }).containsExactly("json.xtclang.org")
        }
    }

    /** The module in [bytes], written with the version that the bundled one of its name has. */
    private fun stamped(bytes: ByteArray): ByteArray {
        val file = FileStructure(bytes.inputStream())
        file.module.setVersion(XdkLibraries.module(file.module.name)?.version)
        return written(file)
    }

    private fun written(file: FileStructure): ByteArray = ByteArrayOutputStream().also { file.writeTo(it) }.toByteArray()
}
