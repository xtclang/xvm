package org.xvm.lsp.adapter

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Heavy
import java.nio.file.Path

/** The member-use tracker over the XDK's libraries ([XdkLibrariesTracker]) after edits of ecstasy's String. */
@Heavy
class XdkMemberUseTrackerStringTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `over the XDK's libraries, after edits of String, every module that keeps its compile compiles alike from nothing`() {
        with(XdkLibrariesTracker(directory)) {
            val length = string.readText().replace("Int estimateStringLength() = size;", "Int estimateStringLength() = size + 0;")
            next("body of a String method", mapOf(string to length))
            next("private method of String", mapOf(string to withMember(string.readText(), "private Int trackerProbe() = 0;")))
        }
    }
}
