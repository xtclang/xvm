package org.xvm.lsp.adapter

import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkAdapter
import java.nio.file.Path

/**
 * Shared base class for the compiler adapter's tests over a workspace of files that they write in a temporary
 * directory: the renames and moves of its files, folders and types.
 */
abstract class XdkWorkspaceTestBase {
    @TempDir lateinit var directory: Path

    /** Runs [body] with a compiler adapter over the workspace, at its real path, which the adapter's answers name. */
    protected fun session(body: (XdkAdapter) -> Unit) {
        CompilerTestSupport.configure()
        directory = directory.toRealPath()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            body(adapter)
        }
    }

    /** Writes [source] to the workspace's [file], and the folders it needs. */
    protected fun write(
        file: String,
        source: String,
    ) {
        directory.resolve(file).toFile().apply {
            parentFile.mkdirs()
            writeText(source)
        }
    }

    /** The URI of the workspace's [file], without the slash that ends a folder's. */
    protected fun uri(file: String) =
        directory
            .resolve(file)
            .toFile()
            .toURI()
            .toString()
            .removeSuffix("/")
}
