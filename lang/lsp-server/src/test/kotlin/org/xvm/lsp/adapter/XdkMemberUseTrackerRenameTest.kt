package org.xvm.lsp.adapter

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Heavy
import java.nio.file.Path

/**
 * The member-use tracker over the XDK's libraries ([XdkLibrariesTracker]) after two renames, each proven by the rename's
 * own proof first: of a method of json, and of a method of ecstasy's String that json calls, which the workspace adds.
 */
@Heavy
class XdkMemberUseTrackerRenameTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `over the XDK's libraries, after proven renames, every module that keeps its compile compiles alike from nothing`() {
        with(XdkLibrariesTracker(directory)) {
            val expect = "rename of json's Parser.expectString"
            next(expect, renamed(expect, parser, "    String expectString() {", "expectString", "expectText"))
            val only = "rename of String.workspaceOnly"
            next(only, renamed(only, string, "    Int workspaceOnly() = 1;", "workspaceOnly", "workspaceRenamed"))
        }
    }
}
