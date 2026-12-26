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
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.protocol.RenameProposal
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the edit tools write of the language server's edit ([FileEdits]): the texts as LSP's positions place the edits,
 * line breaks of every kind kept, and nothing at all when a file lies outside the workspace, changed after the server
 * read it, or a move would replace what is there.
 */
class FileEditsTest {
    @TempDir lateinit var directory: Path

    private val roots by lazy { Roots { listOf(directory.toFile().canonicalFile) } }

    @Test
    fun `an edit applies by line and character, in any line breaks, and inserts at one place in their order`() {
        val text = "one\r\ntwo\rthree\nfour"
        val edits =
            listOf(
                TextEdit(Range(Position(1, 0), Position(1, 3)), "TWO"),
                TextEdit(Range(Position(3, 4), Position(3, 4)), "!"),
                TextEdit(Range(Position(3, 4), Position(3, 4)), "?"),
                // a character past a line's end is its end, and a line past the last is the text's end
                TextEdit(Range(Position(0, 99), Position(0, 99)), ";"),
                TextEdit(Range(Position(9, 0), Position(9, 0)), "\n"),
            )
        assertThat(applied(text, edits)).isEqualTo("one;\r\nTWO\rthree\nfour!?\n")
        assertThatThrownBy { applied(text, listOf(edit(0, 0, 0, 3, "a"), edit(0, 1, 0, 2, "b"))) }
            .hasMessage("The language server's edit has overlapping changes")
    }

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
            .hasMessage("The language server's edit has a snippet. Again.")

        val taken = write("b.x", "module B {}\n")
        assertThatThrownBy { FileEdits.of(moves(RenameFile(uri, taken.toURI().toString())), roots, "Again.") }
            .hasMessage("The edit moves `a.x` to `b.x`, which is there already.")
        val moved = FileEdits.of(moves(RenameFile(uri, File(directory.toFile(), "c/a.x").toURI().toString())), roots, "Again.")
        assertThat(moved.counts()).isEqualTo("moved 1 file")
        assertThat(moved.moved(file)).isEqualTo(File(directory.toFile().canonicalFile, "c/a.x"))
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
