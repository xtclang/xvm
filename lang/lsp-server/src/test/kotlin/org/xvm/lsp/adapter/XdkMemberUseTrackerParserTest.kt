package org.xvm.lsp.adapter

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Heavy
import java.nio.file.Path

/** The member-use tracker over the XDK's libraries ([XdkLibrariesTracker]) after edits of json's Parser. */
@Heavy
class XdkMemberUseTrackerParserTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `over the XDK's libraries, after edits of json's Parser, every module that keeps its compile compiles alike from nothing`() {
        with(XdkLibrariesTracker(directory)) {
            next("public method of json's Parser", mapOf(parser to withMember(parser.readText(), "Int trackerProbe() = 0;")))
            next("comment that moves json's Parser's declarations", mapOf(parser to "// a comment\n" + parser.readText()))
        }
    }
}
