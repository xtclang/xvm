package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.RenameFile
import org.eclipse.lsp4j.ResourceOperation
import org.eclipse.lsp4j.SnippetTextEdit
import org.eclipse.lsp4j.StringValue
import org.eclipse.lsp4j.TextDocumentEdit
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.protocol.RenameProposal
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the edit tools write of the language server's edit ([FileEdits]): the texts as LSP's positions place the edits,
 * and nothing at all when a file lies outside the workspace or changed after the server read it.
 */
class FileEditsTest {
    @TempDir lateinit var directory: Path

    private val roots by lazy { Roots { listOf(directory.toFile().canonicalFile) } }

    @Test
    fun `the edit's files are read, checked and planned, and nothing is planned when one check fails`() {
        val file = write("a.x", "module A {}\n")
        val uri = file.toURI().toString()
        val proved = mapOf(uri to RenameProposal.textHash("module A {}\n"))
        val planned = FileEdits.of(documents(uri, edit(0, 7, 0, 8, "B")), roots, "Again.", proved)
        assertThat(planned.texts.single().after).isEqualTo("module B {}\n")

        assertThatThrownBy { FileEdits.of(documents(uri, edit(0, 7, 0, 8, "B")), roots, "Again.", mapOf(uri to "stale")) }
            .hasMessage("`a.x` changed after the language server read it. Again.")
        val outside = File(directory.toFile().parentFile, "elsewhere.x").toURI().toString()
        assertThatThrownBy { FileEdits.of(documents(outside, edit(0, 0, 0, 0, "x")), roots, "Again.") }
            .hasMessageStartingWith("The edit would change `")
            .hasMessageContaining("outside the workspace folders")
        val snippet =
            TextDocumentEdit(
                VersionedTextDocumentIdentifier(uri, null),
                listOf(Either.forRight(SnippetTextEdit(range(0, 0, 0, 0), StringValue().apply { value = "${'$'}1" }))),
            )
        assertThatThrownBy { FileEdits.of(WorkspaceEdit(listOf(Either.forLeft(snippet))), roots, "Again.") }
            .hasMessage("Nothing was written: the language server's edit has a snippet. Make this change with your own tools.")

        val moved = FileEdits.of(moves(RenameFile(uri, File(directory.toFile(), "c/a.x").toURI().toString())), roots, "Again.")
        assertThat(moved.counts()).isEqualTo("moved 1 file")
        assertThat(moved.moved(file)).isEqualTo(File(directory.toFile().canonicalFile, "c/a.x"))

        val inFolder =
            File(
                directory
                    .resolve("d")
                    .toFile()
                    .canonicalFile
                    .apply(File::mkdir),
                "e.x",
            )
        val folder = inFolder.parentFile
        val folderMoved =
            FileEdits.of(
                moves(RenameFile(folder.toURI().toString(), folder.resolveSibling("f").toURI().toString())),
                roots,
                "",
            )
        assertThat(folderMoved.counts()).isEqualTo("moved 1 folder")
        assertThat(folderMoved.moved(inFolder)).isEqualTo(File(folder.resolveSibling("f"), "e.x"))

        Files.write(directory.resolve("latin.x"), "module L { String s = \"é\"; }".toByteArray(Charsets.ISO_8859_1))
        assertThatThrownBy { roots.read(roots.resolve("latin.x")) }.hasMessage("`latin.x` is not UTF-8.")
    }

    @Test
    @DisabledOnOs(OS.WINDOWS, disabledReason = "a link needs a privilege there")
    fun `a link in the workspace does not let an edit out of it`(
        @TempDir elsewhere: Path,
    ) {
        val file = write("a.x", "module A {}\n")
        val outside = Files.writeString(elsewhere.resolve("b.x"), "module B {}\n")

        fun uri(path: String) = directory.resolve(path).toUri().toString()
        Files.createSymbolicLink(directory.resolve("link.x"), outside)
        Files.createSymbolicLink(directory.resolve("linked"), elsewhere)
        listOf(
            documents(uri("link.x"), edit(0, 7, 0, 8, "C")),
            moves(RenameFile(file.toURI().toString(), uri("linked/New.x"))),
        ).forEach { edit ->
            assertThatThrownBy { FileEdits.of(edit, roots, "") }.hasMessageContaining("outside the workspace folders")
        }
    }

    @Test
    fun `a diff too long for the answer is told by its changed lines, beside the diffs that fit`() {
        val long = List(3000) { "line $it" }
        val edits =
            FileEdits(
                listOf(
                    FileEdits.TextChange(write("a.x", ""), long.joinToString("\n"), long.joinToString("\n") { " $it" }),
                    FileEdits.TextChange(write("b.x", ""), "module B {}", "module C {}"),
                ),
                emptyList(),
            )
        assertThat(edits.answer("Done.", emptyList(), Detail.FULL, roots)).isEqualTo(
            "Done.\n\nb.x\n@@ -1 +1 @@\n-module B {}\n+module C {}\n\nWritten too, with diffs too long to show:\n  a.x  lines 1-3000\n",
        )
    }

    private fun write(
        path: String,
        text: String,
    ): File =
        directory
            .resolve(path)
            .also { Files.writeString(it, text) }
            .toFile()
            .canonicalFile

    private fun edit(
        line: Int,
        character: Int,
        endLine: Int,
        endCharacter: Int,
        text: String,
    ) = TextEdit(range(line, character, endLine, endCharacter), text)

    private fun range(
        line: Int,
        character: Int,
        endLine: Int,
        endCharacter: Int,
    ) = Range(Position(line, character), Position(endLine, endCharacter))

    private fun documents(
        uri: String,
        vararg edits: TextEdit,
    ): WorkspaceEdit {
        val document = TextDocumentEdit(VersionedTextDocumentIdentifier(uri, null), edits.map { Either.forLeft(it) })
        return WorkspaceEdit(listOf(Either.forLeft<TextDocumentEdit, ResourceOperation>(document)))
    }

    private fun moves(vararg moves: RenameFile) = WorkspaceEdit(moves.map { Either.forRight<TextDocumentEdit, ResourceOperation>(it) })
}
