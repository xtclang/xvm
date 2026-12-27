package org.xtclang.idea.lsp

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileDocumentSynchronizationVetoer
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.runInEdtAndWait
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextEdit
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import java.nio.file.Path

/**
 * The line separator that XtcFormattingService gives a file on its synchronous path, a format on save's or a headless
 * format's, which a test's headless IDE takes: a whole-file format gives the file the separator that its `.editorconfig`
 * asks for, as the server answers `xtc/endOfLine`, for the save after it to write, when the save writes the document, as
 * it does when the format or the user changed it. A format that changes nothing of a saved file leaves its separator, as
 * no save writes it. The server is the stub, as the Ecstasy server.
 */
class XtcFormattingServiceTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor(StubLanguageServer(formatting = true, xtc = true))

    @TempDir
    lateinit var directory: Path

    private val server: StubLanguageServer
        get() = editor.server

    @Test
    fun `a format that changes the text gives the file the separator its editorconfig asks for, which the save writes`() {
        server.endOfLine = { "crlf" }
        server.formats = { listOf(TextEdit(Range(Position(0, 14), Position(0, 14)), " ")) }
        val file = connected("Formats.x", "module Formats{\n}\n")
        reformat(file)
        assertThat(server.requests).contains("textDocument/formatting", "xtc/endOfLine")
        assertThat(separator(file)).isEqualTo("\r\n")
        save(file)
        assertThat(saved(file)).isEqualTo("module Formats {\r\n}\r\n")
    }

    @Test
    fun `a format on save that changes nothing gives the file the separator, which the save writes with its changes`() {
        server.endOfLine = { "crlf" }
        val file = connected("Edited.x", "module Edited {\n}\n")
        val project = editor.fixture.project
        runInEdtAndWait {
            val document = checkNotNull(FileDocumentManager.getInstance().getDocument(file))
            WriteCommandAction.runWriteCommandAction(project) { document.insertString(document.textLength, "\n") }
            // as an editor's typing is before a format: the format is of the whole file, not of the text it had
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
        // a format on save comes before its save writes the document, which has the changes meanwhile; an explicit
        //  format saves the document first, which nothing may while it runs here
        val saving = Disposer.newDisposable()
        FileDocumentSynchronizationVetoer.EP_NAME.point.registerExtension(
            object : FileDocumentSynchronizationVetoer() {
                override fun maySaveDocument(
                    document: Document,
                    isSaveExplicit: Boolean,
                ) = false
            },
            saving,
        )
        try {
            reformat(file)
        } finally {
            Disposer.dispose(saving)
        }
        assertThat(server.requests).contains("textDocument/formatting", "xtc/endOfLine")
        assertThat(separator(file)).isEqualTo("\r\n")
        save(file)
        assertThat(saved(file)).isEqualTo("module Edited {\r\n}\r\n\r\n")
    }

    @Test
    fun `a format that changes nothing of a saved file leaves its separator, as no save writes it`() {
        server.endOfLine = { "crlf" }
        val file = connected("Formatted.x", "module Formatted {\n}\n")
        reformat(file)
        assertThat(server.requests).contains("textDocument/formatting", "xtc/endOfLine")
        assertThat(separator(file)).isEqualTo("\n")
        save(file)
        assertThat(saved(file)).isEqualTo("module Formatted {\n}\n")
    }

    @Test
    fun `a format while IntelliJ indexes the project is the server's too`() {
        server.formats = { listOf(TextEdit(Range(Position(0, 14), Position(0, 14)), " ")) }
        val file = connected("Indexed.x", "module Indexed{\n}\n")
        val indexing = DumbModeTestUtils.startEternalDumbModeTask(editor.fixture.project)
        try {
            reformat(file)
        } finally {
            DumbModeTestUtils.endEternalDumbModeTaskAndWaitForSmartMode(editor.fixture.project, indexing)
        }
        save(file)
        assertThat(saved(file)).isEqualTo("module Indexed {\n}\n")
    }

    /** The file [name] in the test's directory on disk, with [text], open in an editor and connected to the server. */
    private fun connected(
        name: String,
        text: String,
    ): VirtualFile = editor.file(directory, name, text).also(editor::openConnected)

    /** Reformats the whole of [file], as Code | Reformat Code does, which a headless IDE formats synchronously. */
    private fun reformat(file: VirtualFile) =
        runInEdtAndWait {
            val project = editor.fixture.project
            val psi = checkNotNull(PsiManager.getInstance(project).findFile(file))
            WriteCommandAction.runWriteCommandAction(project) { CodeStyleManager.getInstance(project).reformat(psi) }
        }

    /** The line separator that a save of [file] writes. */
    private fun separator(file: VirtualFile): String = FileDocumentManager.getInstance().getLineSeparator(file, editor.fixture.project)

    private fun save(file: VirtualFile) =
        runInEdtAndWait {
            FileDocumentManager.getInstance().saveDocument(
                checkNotNull(FileDocumentManager.getInstance().getDocument(file)),
            )
        }

    /**
     * The text of [file] as the local file system has it after a save. IntelliJ's local file system may write a save's
     * content to the disk after the save returned, which a read of the disk then misses, so this reads through the file
     * system, which answers with the content it has yet to write.
     */
    private fun saved(file: VirtualFile): String = String(LocalFileSystem.getInstance().contentsToByteArray(file), Charsets.UTF_8)
}
