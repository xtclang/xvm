package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.RenameFile
import org.eclipse.lsp4j.ResourceOperation
import org.eclipse.lsp4j.TextDocumentEdit
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.xvm.lsp.cli.rewrite
import org.xvm.lsp.protocol.RenameProposal
import org.xvm.lsp.util.firstLineBreak
import java.io.File
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Files

/**
 * What an edit tool writes: the files whose text it changes ([texts]), each from the text it read to the text it
 * writes, and then the files and folders that it moves ([moves]), all inside the workspace's folders.
 *
 * The edit tools, `xtc_rename`, `xtc_fix` and `xtc_format`, write the files themselves and answer with a diff of what
 * they wrote, instead of answering with the edits for the agent to apply with its own tools. This is a design choice,
 * D4 of doc/mcp/xtcmcp.md. A rename changes many files at once, with edits that the compiler proved together; an agent
 * that applied them as text, file by file, could apply them wrongly or only in part. The tool checks first, as an
 * editor does, that each file still has the text that its edits were made for, and that each lies in the workspace.
 * The diff shows the agent what changed, and the language server reads the written files again before the tool answers
 * ([McpWorkspace.wrote]), as it does the agent's own edits before the next call.
 */
internal class FileEdits(
    val texts: List<TextChange>,
    val moves: List<Move>,
) {
    /** A file whose text the edit changes, from [before], as it was read, to [after]. */
    data class TextChange(
        val file: File,
        val before: String,
        val after: String,
    )

    /** A move of a file or a [folder], from [from] to [to], where nothing is yet. */
    data class Move(
        val from: File,
        val to: File,
        val folder: Boolean,
    )

    /** Whether the edit changes nothing. */
    val isEmpty: Boolean get() = texts.isEmpty() && moves.isEmpty()

    /** Where [file], of the workspace as it was, is once the first [made] moves are made. */
    fun moved(
        file: File,
        made: Int = moves.size,
    ): File =
        moves.take(made).fold(file) { at, move ->
            when {
                at == move.from -> move.to
                at.toPath().startsWith(move.from.toPath()) -> File(move.to, at.relativeTo(move.from).path)
                else -> at
            }
        }

    /** What the edit changes, as "changed 2 files and moved 1 file". */
    fun counts(): String =
        listOfNotNull(
            texts.takeIf { it.isNotEmpty() }?.let { "changed ${counted(it.size, "file")}" },
            moves.takeIf { it.isNotEmpty() }?.let { moves ->
                val folders = moves.count(Move::folder)
                "moved " +
                    when (folders) {
                        0 -> counted(moves.size, "file")
                        moves.size -> counted(folders, "folder")
                        else -> counted(moves.size, "file or folder", "files and folders")
                    }
            },
        ).joinToString(" and ")

    /**
     * What an edit tool answers once it wrote this edit: [headline], then each of [notes], then, by file, the diff of
     * its lines ([Detail.FULL]) or the lines that it changed ([Detail.CONCISE]), and last the moves. A diff cut at
     * [TEXT_LIMIT] says so; every file was written all the same.
     */
    fun answer(
        headline: String,
        notes: List<String>,
        detail: Detail,
        roots: Roots,
    ): String {
        val header = notes.joinToString("") { "$it\n" }.let { "$headline\n$it" }
        val moved =
            moves
                .joinToString("") { "  ${roots.shown(it.from)} to ${roots.shown(it.to)}\n" }
                .let { if (it.isEmpty()) "" else "\nMoved:\n$it" }
        val blocks =
            texts
                .asSequence()
                .map { change -> block(change, detail, roots) }
                .fitting(TEXT_LIMIT - header.length - moved.length - NOTICE_ROOM, first = true)
        val notice =
            when {
                blocks.size == texts.size -> ""
                detail == Detail.FULL -> "\nShown: ${blocks.size} of ${texts.size} files, all written. `detail` concise lists them all.\n"
                else -> "\nShown: ${blocks.size} of ${texts.size} files, all written.\n"
            }
        return header + blocks.joinToString("") + notice + moved
    }

    /** What [change] did to its file, under the name that it has once the moves are made. */
    private fun block(
        change: TextChange,
        detail: Detail,
        roots: Roots,
    ): String {
        val name = roots.shown(moved(change.file))
        val hunks = lineDiff(change.before.lines(), change.after.lines())
        return when {
            hunks.isEmpty() -> "\n$name\n  only its line breaks, now ${lineBreak(change.after)}\n"
            detail == Detail.FULL -> "\n$name\n" + hunks.joinToString("") { it.text(LINE_LIMIT) }
            else -> "  $name  lines ${hunks.joinToString(", ") { "${it.after + 1}" }}\n"
        }
    }

    companion object {
        /**
         * The files that [edit], the language server's, changes, and the moves it makes, as they will be written, once
         * each is shown to lie in [roots], and each file that [proved] names, by its URI, to still have the text with that
         * hash ([RenameProposal.textHash]); [write] checks that each may be written. A tool error says what stops it, and
         * [again], what to do: no file is written then. An edit that creates or deletes a file, or has a snippet, is
         * refused, as none of the server's does that.
         */
        fun of(
            edit: WorkspaceEdit,
            roots: Roots,
            again: String,
            proved: Map<String, String>? = null,
        ): FileEdits {
            val operations: List<Either<TextDocumentEdit, ResourceOperation>> =
                edit.documentChanges
                    ?: edit.changes.orEmpty().map { (uri, edits) ->
                        Either.forLeft(TextDocumentEdit(VersionedTextDocumentIdentifier(uri, null), edits.map { Either.forLeft(it) }))
                    }
            val planned =
                operations.fold(Planned()) { planned, operation ->
                    if (operation.isLeft) {
                        planned.edited(
                            operation.left,
                            roots,
                            again,
                            proved,
                        )
                    } else {
                        planned.moved(operation.right, roots, again)
                    }
                }
            return FileEdits(planned.texts.values.filter { it.before != it.after }, planned.moves)
        }

        /** The texts as the edit's operations so far leave them, in the order it names their files, and its moves. */
        private data class Planned(
            val texts: Map<File, TextChange> = emptyMap(),
            val moves: List<Move> = emptyList(),
        ) {
            /** These, with [document]'s edits applied to its text, which [proved] may give the hash of as it was read. */
            fun edited(
                document: TextDocumentEdit,
                roots: Roots,
                again: String,
                proved: Map<String, String>?,
            ): Planned {
                val uri = document.textDocument.uri
                val file = roots.inside(uri)
                val edits = document.edits.map { it.left ?: throw ToolError("The language server's edit has a snippet. $again") }
                val earlier = texts[file]
                val before = earlier?.before ?: roots.read(file)
                val hash = proved?.get(uri)
                if (earlier == null && hash != null && RenameProposal.textHash(before) != hash) {
                    throw ToolError("`${roots.shown(file)}` changed after the language server read it. $again")
                }
                return copy(texts = texts + (file to TextChange(file, before, applied(earlier?.after ?: before, edits))))
            }

            /** These, with the move that [operation] makes, of a file or folder that is there to where nothing is. */
            fun moved(
                operation: ResourceOperation,
                roots: Roots,
                again: String,
            ): Planned {
                val rename = operation as? RenameFile ?: throw ToolError("The language server's edit creates or deletes a file. $again")
                val from = roots.inside(rename.oldUri)
                val to = roots.inside(rename.newUri)
                if (!from.exists()) throw ToolError("The edit moves `${roots.shown(from)}`, which is not there. $again")
                if (to.exists()) throw ToolError("The edit moves `${roots.shown(from)}` to `${roots.shown(to)}`, which is there already.")
                return copy(moves = moves + Move(from, to, from.isDirectory))
            }
        }

        /** The file of [uri], canonical, which must lie in a workspace folder. */
        private fun Roots.inside(uri: String): File {
            val file =
                try {
                    Roots.file(uri)?.canonicalFile
                } catch (failure: IOException) {
                    throw ToolError("The edit names `$uri`, which cannot be read: ${failure.message}")
                } ?: throw ToolError("The edit names `$uri`, which is no file.")
            if (!holds(file)) throw ToolError("The edit would change `$file`, outside the workspace folders: ${folders.joinToString()}")
            return file
        }

        /** The kind of the first line break of [text], LF, CRLF or CR, which formatting gives every line. */
        private fun lineBreak(text: String): String =
            when (text.firstLineBreak()) {
                "\r\n" -> "CRLF"
                "\r" -> "CR"
                else -> "LF"
            }

        /** The most characters of a line that a diff shows. */
        private const val LINE_LIMIT = 300

        /** The room that the notice of a cut diff takes. */
        private const val NOTICE_ROOM = 100
    }
}

/** The text of [file], which must be UTF-8, as the compiler reads it. */
internal fun Roots.read(file: File): String =
    try {
        Files.readString(file.toPath())
    } catch (_: CharacterCodingException) {
        throw ToolError("`${shown(file)}` is not UTF-8.")
    } catch (failure: IOException) {
        throw ToolError("`${shown(file)}` cannot be read: ${failure.message}")
    }

/**
 * What [edit], the language server's, writes ([FileEdits.of]). It is of the text that the server answers for, so a file
 * of which an editor has text that is not on disk stops it, as a tool error.
 */
internal fun McpWorkspace.edits(
    edit: WorkspaceEdit,
    roots: Roots,
    again: String,
    proved: Map<String, String>? = null,
): FileEdits {
    val uris = edit.documentChanges?.mapNotNull { it.left?.textDocument?.uri } ?: edit.changes.orEmpty().keys
    val files = uris.mapNotNull { Roots.file(it)?.canonicalFile }.toSet()
    requireSaved(roots, files::contains)
    return FileEdits.of(edit, roots, again, proved)
}

/** Stops an edit with a tool error when an editor has text that is not on disk of a file that the edit [touches]. */
private fun McpWorkspace.requireSaved(
    roots: Roots,
    touches: (File) -> Boolean,
) {
    val unsaved = unsaved().firstOrNull(touches) ?: return
    throw ToolError(
        "`${roots.shown(unsaved)}` has changes in the editor that are not on disk. Nothing was written: ask the user to " +
            "save the file, or to discard its changes, and call the tool again.",
    )
}

/**
 * Writes [edits], once each of its files may be written: each text at once where it can ([rewrite]), then the moves,
 * which never replace what is there. The language server is told of the files written, also of those that a failure
 * part way leaves written, before it answers, which a tool error then lists, with what it could not write.
 */
internal fun McpWorkspace.write(
    edits: FileEdits,
    roots: Roots,
) {
    val unwritable = edits.texts.firstOrNull { !Files.isWritable(it.file.toPath()) }
    if (unwritable != null) throw ToolError("`${roots.shown(unwritable.file)}` may not be written.")
    requireSaved(roots) { file -> edits.texts.any { it.file == file } || edits.moved(file) != file }
    val steps =
        edits.texts.map { change -> Step("write `${roots.shown(change.file)}`") { rewrite(change.file.toPath(), change.after) } } +
            edits.moves.map { move ->
                Step("move `${roots.shown(move.from)}` to `${roots.shown(move.to)}`") {
                    Files.createDirectories(move.to.toPath().parent)
                    Files.move(move.from.toPath(), move.to.toPath())
                }
            }
    // the steps up to the first that fails, which stops the writing
    val failed =
        steps.withIndex().firstNotNullOfOrNull { (index, step) ->
            try {
                step.action()
                null
            } catch (failure: IOException) {
                Failed(index, failure)
            }
        }
    val made = failed?.index ?: steps.size
    // the server reads again the files written; a look at the disk finds the moves, which no timestamp can hide
    val written = edits.texts.take(made).map { edits.moved(it.file, maxOf(0, made - edits.texts.size)) }
    wrote(written.map { FileEvent(it.toURI().toString(), FileChangeType.Changed) }).answer()
    if (failed != null) {
        val done = steps.take(made).joinToString("") { "\n  ${it.what}" }.ifEmpty { " nothing" }
        val reason = failed.failure.message ?: failed.failure.javaClass.simpleName
        throw ToolError("Could not ${steps[made].what}: $reason. Done before it:$done. Nothing after it was written.")
    }
}

/** The step of [write] at [index] that failed, with its [failure]. */
private class Failed(
    val index: Int,
    val failure: IOException,
)

/** A step of [write], which [what] says, as "write `a.x`". */
private class Step(
    val what: String,
    val action: () -> Unit,
)

/** [text] with [edits], LSP's: their ranges are of [text], by line and UTF-16 character, and never overlap. */
internal fun applied(
    text: String,
    edits: List<TextEdit>,
): String {
    val lines = LineStarts(text)
    val spans =
        edits
            .withIndex()
            .map { (index, edit) -> Span(lines.offset(edit.range.start), lines.offset(edit.range.end), edit.newText, index) }
            // inserts at one place go in the order of the edits
            .sortedWith(compareBy(Span::start, Span::index))
    return buildString {
        val end =
            spans.fold(0) { from, span ->
                check(span.start >= from && span.end >= span.start) { "The language server's edit has overlapping changes" }
                append(text, from, span.start).append(span.text)
                span.end
            }
        append(text, end, text.length)
    }
}

/** An edit of a text, from its offset [start] to [end], with [text], the [index]th of its edits. */
private data class Span(
    val start: Int,
    val end: Int,
    val text: String,
    val index: Int,
)

/** The lines of [text], whose breaks are LF, CRLF or CR, by where each starts, as LSP's positions count them. */
private class LineStarts(
    private val text: String,
) {
    private val starts: IntArray =
        (
            listOf(0) +
                text.indices.filter { text[it] == '\n' || (text[it] == '\r' && text.getOrNull(it + 1) != '\n') }.map { it + 1 }
        ).toIntArray()

    /** The offset of [position]; one past its line's end is its end, and one past the last line is the end of [text]. */
    fun offset(position: Position): Int {
        if (position.line >= starts.size) return text.length
        val start = starts[position.line]
        return minOf(start + position.character, end(position.line))
    }

    /** Where [line] ends, before its line break. */
    private fun end(line: Int): Int {
        if (line + 1 >= starts.size) return text.length
        val start = starts[line]
        val next = starts[line + 1]
        val lf = if (next > start && text[next - 1] == '\n') 1 else 0
        val cr = if (next - lf > start && text[next - lf - 1] == '\r') 1 else 0
        return next - lf - cr
    }
}
