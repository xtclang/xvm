package org.xvm.lsp.run

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.OwnXdk
import java.io.File
import java.nio.file.Path

/**
 * The class loader of an execution worker of a project's own XDK ([ToolchainClassLoader]): javatools' classes come from
 * that XDK's javatools alone, never from the server's copy, while the worker's own classes, which it defines, see them.
 */
class ToolchainClassLoaderTest {
    @TempDir lateinit var directory: Path

    private val server =
        System
            .getProperty("java.class.path")
            .split(File.pathSeparator)
            .filter { it.isNotEmpty() }
            .map(::File)

    @Test
    fun `the worker's classes see the XDK's javatools, not the server's`() {
        val javatools = OwnXdk.javatools(directory.resolve("javatools.jar").toFile())
        ToolchainClassLoader(javatools, server).use { loader ->
            val constant = loader.loadClass("org.xvm.asm.Constant")
            assertThat(constant.classLoader).isSameAs(loader)
            assertThat(
                File(
                    constant.protectionDomain.codeSource.location
                        .toURI(),
                ),
            ).isEqualTo(javatools)
            // the worker itself, which the loader defines, so that what it refers to of javatools is the XDK's
            val worker = loader.loadClass("org.xvm.lsp.run.RunWorker")
            assertThat(worker.classLoader).isSameAs(loader)
            assertThat(worker).isNotSameAs(RunWorker::class.java)
            // and the XDK's resources come first
            assertThat(loader.getResource(OwnXdk.MARKER)).isNotNull()
            assertThat(javaClass.classLoader.getResource(OwnXdk.MARKER)).isNull()
        }
    }

    @Test
    fun `a class of javatools that the XDK's javatools lacks is not taken from the server's`() {
        val channel = "org/xvm/runtime/debug/DebugChannel.class"
        val javatools = OwnXdk.javatools(directory.resolve("javatools.jar").toFile(), mapOf(channel to null))
        ToolchainClassLoader(javatools, server).use { loader ->
            assertThatThrownBy { loader.loadClass("org.xvm.runtime.debug.DebugChannel") }
                .isInstanceOf(ClassNotFoundException::class.java)
                .hasMessageContaining("is not in the XDK's javatools")
        }
        assertThat(ToolchainClassLoader.javatoolsClass("org.xvm.asm.Constant")).isTrue()
        assertThat(ToolchainClassLoader.javatoolsClass("org.xvm.lsp.run.RunWorker")).isFalse()
        assertThat(ToolchainClassLoader.javatoolsClass("org.xvm.debug.ProgramEvents")).isFalse()
        assertThat(ToolchainClassLoader.javatoolsClass("kotlin.Unit")).isFalse()
    }
}
