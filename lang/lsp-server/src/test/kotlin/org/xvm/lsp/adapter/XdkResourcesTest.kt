package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkResources
import org.xvm.tool.ModuleInfo
import org.xvm.tool.ResourceDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks a module's resource roots: the roots that a build or host gives come before the ones the compiler deduces,
 * as the compiler searches them with `-r`, and an empty list turns resources off. When the container moves away while
 * the compiler deduces them, as when a move is undone and redone at once, the server keeps the container as a missing
 * input, as it does for one already gone, rather than reject the source configuration.
 */
class XdkResourcesTest {
    @TempDir lateinit var directory: Path

    private val container by lazy { Files.createDirectories(directory.resolve("second")).toFile() }
    private val module by lazy { File(container, "Library.x").apply { writeText("module Library {}\n") } }

    @Test
    fun `a build's roots come first and the ones the compiler deduces follow, as it searches them with -r`() {
        val processed = Files.createDirectories(directory.resolve("build/resources")).toFile()
        val deduced = ResourceDir.forSource(module, true).locations.map { it.canonicalFile }
        assertThat(deduced).isNotEmpty()
        assertThat(XdkResources.roots(module, listOf(processed))).containsExactlyElementsOf(listOf(processed) + deduced)
        assertThat(XdkResources.roots(module, null)).containsExactlyElementsOf(deduced)
    }

    @Test
    fun `a root given that the compiler deduces too is searched once`() {
        val deduced = ResourceDir.forSource(module, true).locations.map { it.canonicalFile }
        assertThat(XdkResources.roots(module, deduced)).containsExactlyElementsOf(deduced)
    }

    @Test
    fun `an empty list of roots turns resources off`() {
        assertThat(XdkResources.roots(module, emptyList())).isEmpty()
    }

    @Test
    fun `a container that moves away before the compiler finds the module is a missing input`() {
        val roots =
            XdkResources.roots(module, null) {
                check(container.deleteRecursively())
                ResourceDir.forSource(it, true).locations
            }
        assertThat(roots).containsExactly(container.canonicalFile)
    }

    @Test
    fun `a container that moves away before the compiler checks its source directory is a missing input`() {
        // ResourceDir.forSource's two steps, with the move between them
        val roots =
            XdkResources.roots(module, null) {
                val source = ModuleInfo(it, true).sourceDir
                check(container.deleteRecursively())
                ResourceDir(listOf(source)).locations
            }
        assertThat(roots).containsExactly(container.canonicalFile)
    }

    @Test
    fun `the compiler's refusal of a container that is still there is not taken for a move`() {
        assertThatThrownBy { XdkResources.roots(module, null) { throw IllegalArgumentException("refused") } }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("refused")
    }
}
