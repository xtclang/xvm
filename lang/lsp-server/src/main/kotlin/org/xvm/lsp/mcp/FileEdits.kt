package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.RenameFile
import org.eclipse.lsp4j.ResourceOperation
import org.eclipse.lsp4j.TextDocumentEdit
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.cli.reason
import org.xvm.lsp.cli.rewrite
import org.xvm.lsp.protocol.RenameProposal
import org.xvm.lsp.server.DocumentText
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
 * they wrote, instead of answering with the edits for the agent to apply with its own tools. This is a design choice. A
 * rename changes many files at once, with edits that the compiler proved together; an agent that applied them as text,
 * file by file, could apply them wrongly or only in part. The tool checks first, as an editor does, that each file still
 * has the text that its edits were made for, and that each lies in the workspace. The diff shows the agent what changed,
 * and the language server reads the written files again before the tool answers ([McpWorkspace.wrote]), as it does the
 * agent's own edits before the next call.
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
     * its lines ([Detail.FULL]) or the lines that it changed ([Detail.CONCISE]), and last the moves. Within [TEXT_LIMIT]
     * the files whose diffs do not fit are listed by their changed lines, as asking again would not show them: they are
     * written already.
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
        val room = TEXT_LIMIT - header.length - moved.length - NOTICE_ROOM
        val brief = texts.map { block(it, Detail.CONCISE, roots) }
        val diffs = if (detail == Detail.FULL) diffs(brief, room, roots) else texts.map { null }
        val rest = brief.filterIndexed { index, _ -> diffs[index] == null }
        val listed = rest.asSequence().fitting(room - diffs.sumOf { it?.length ?: 0 }, first = true, length = String::length)
        val long = if (detail == Detail.FULL && rest.isNotEmpty()) "\nWritten too, with diffs too long to show:\n" else ""
        val cut = if (listed.size < rest.size) "  and ${counted(rest.size - listed.size, "more file")}, written all the same\n" else ""
        return header + diffs.filterNotNull().joinToString("") + long + listed.joinToString("") + cut + moved
    }

    /** Each file's diff, or null for one that does not fit in [room] beside the others' lines, as [brief] has them. */
    private fun diffs(
        brief: List<String>,
        room: Int,
        roots: Roots,
    ): List<String?> {
        var left = room - brief.sumOf(String::length)
        return texts.zip(brief) { change, lines ->
            val diff = block(change, Detail.FULL, roots)
            val more = diff.length - lines.length
            diff.takeIf { more <= left }?.also { left -= more }
        }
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
            else -> "  $name  lines ${hunks.joinToString(", ") { it.lines }}\n"
        }
    }

    companion object {
        /**
         * The files that [edit], the language server's, changes, and the moves it makes, as they will be written, once
         * each is shown to lie in [roots], and each file that [proved] names, by its URI, to still have the text with that
         * hash ([RenameProposal.textHash]), or else [again] says what to do; [write] checks that each may be written. An
         * edit that creates or deletes a file, or has a snippet, is refused, as none of the server's does that.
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
            val texts =
                operations.mapNotNull { it.left }.groupBy { roots.inside(it.textDocument.uri) }.map { (file, documents) ->
                    val before = roots.read(file)
                    val hash = proved?.get(documents.first().textDocument.uri)
                    if (hash != null && RenameProposal.textHash(before) != hash) {
                        throw ToolError("`${roots.shown(file)}` changed after the language server read it. $again")
                    }
                    val after =
                        documents.fold(before) { text, document ->
                            DocumentText(text).edited(
                                document.edits.map {
                                    it.left
                                        ?: throw ToolError("$UNSUPPORTED has a snippet. $BY_HAND")
                                },
                            )
                        }
                    TextChange(file, before, after)
                }
            val moves =
                operations.mapNotNull { it.right }.map { operation ->
                    val move = operation as? RenameFile ?: throw ToolError("$UNSUPPORTED creates or deletes a file. $BY_HAND")
                    val from = roots.inside(move.oldUri)
                    Move(from, roots.inside(move.newUri), from.isDirectory)
                }
            return FileEdits(texts.filter { it.before != it.after }, moves)
        }

        /** The file of [uri], canonical, which must lie in a workspace folder. */
        private fun Roots.inside(uri: String): File {
            val file = XdkSources.file(uri) ?: throw ToolError("The edit names `$uri`, which is no file.")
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

        /** How the tool error begins for an edit that the tools don't write, and how it ends. */
        private const val UNSUPPORTED = "Nothing was written: the language server's edit"
        private const val BY_HAND = "Make this change with your own tools."

        /** The most characters of a line that a diff shows. */
        private const val LINE_LIMIT = 300

        /** The room that the notice of a cut diff takes. */
        private const val NOTICE_ROOM = 100
    }
}

/** The text of [file], which must be UTF-8, as the compiler reads it: without a byte order mark, which [write] keeps. */
internal fun Roots.read(file: File): String =
    try {
        Files.readString(file.toPath()).removePrefix(BYTE_ORDER_MARK)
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
    val files = uris.mapNotNull { XdkSources.file(it) }.toSet()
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
 * Writes [edits], while no other tool edits ([McpWorkspace.editing]): each text at once where it can ([rewrite]), then the
 * moves. First it checks that each file may be written, still has the text that the edit was made from, and is as it was
 * in [known], the look at the disk ([McpWorkspace.known]) before the language server was asked for the edit; that no
 * editor has text of one that is not on disk; and that nothing is where a move leads. A call that is cancelled by then
 * writes nothing, and one cancelled later is written to its end. The language server is told of the files written before
 * the tool answers. A step that fails is a tool error that names it and lists the steps done before it.
 */
internal fun McpWorkspace.write(
    edits: FileEdits,
    roots: Roots,
    known: FileSnapshot,
) = editing {
    fun refuse(
        file: File,
        why: String,
    ): Nothing = throw ToolError("`${roots.shown(file)}` $why. Nothing was written.")
    requireSaved(roots) { file -> edits.texts.any { it.file == file } || edits.moved(file) != file }
    // an edit's places are of the text that the server knew, and then of the text that the tool read
    val changed = known.changes(FileSnapshot.of(folders)).map { it.uri }.toSet()
    edits.texts.forEach { (file, before) ->
        if (file.toURI().toString() in changed || roots.read(file) != before) {
            refuse(file, "changed on disk while the edit was made, so its lines may have moved")
        }
        if (!Files.isWritable(file.toPath())) refuse(file, "is not writable")
    }
    edits.moves.forEach { (from, to) ->
        if (!from.exists()) refuse(from, "is to be moved, but is not there")
        if (to.exists()) refuse(from, "is to be moved to `${roots.shown(to)}`, which is there already")
    }
    val steps =
        edits.texts.map { change -> Step("write `${roots.shown(change.file)}`") { change.write() } } +
            edits.moves.map { move ->
                Step("move `${roots.shown(move.from)}` to `${roots.shown(move.to)}`") {
                    Files.createDirectories(move.to.toPath().parent)
                    Files.move(move.from.toPath(), move.to.toPath())
                }
            }
    if (Thread.interrupted()) throw InterruptedException()
    // the steps up to the first that fails, which stops the writing
    val failed =
        steps.withIndex().firstNotNullOfOrNull { (index, step) ->
            try {
                step.action()
                null
            } catch (failure: Exception) {
                IndexedValue(index, reason(failure, step.what))
            }
        }
    val made = failed?.index ?: steps.size
    // the server reads again the files written; a look at the disk finds the moves, which no timestamp can hide
    val written = edits.texts.take(made).map { edits.moved(it.file, maxOf(0, made - edits.texts.size)) }
    val done = steps.take(made).joinToString("") { "\n  ${it.what}" }.ifEmpty { " nothing" }
    val stopped = failed?.let { "Could not ${steps[made].what}: ${it.value}. Done before it:$done\nNothing after it was written." }
    logger.info("an edit of {} steps did:{}", steps.size, done)
    try {
        wrote(written.map { FileEvent(it.toURI().toString(), FileChangeType.Changed) }).answer()
    } catch (interrupted: InterruptedException) {
        throw interrupted
    } catch (failure: Exception) {
        logger.warn("the language server could not be told of the files written", failure)
        throw ToolError(
            (stopped ?: "The edit was written:$done") + "\nThe language server could not be told of it: ${failure.message}",
        )
    }
    if (stopped != null) throw ToolError(stopped)
}

/**
 * Writes the text after the change, behind the byte order mark that the file starts with, if it has one. A failure says
 * so when the file does not have its old text any more, as it can when it is written in place ([rewrite]).
 */
private fun FileEdits.TextChange.write() {
    val path = file.toPath()
    val marked = Files.newBufferedReader(path).use { it.read() } == BYTE_ORDER_MARK.single().code
    val mark = if (marked) BYTE_ORDER_MARK else ""
    try {
        rewrite(path, mark + after)
    } catch (failure: IOException) {
        val whole = runCatching { Files.readString(path) == mark + before }.getOrDefault(false)
        throw if (whole) failure else IOException("${reason(failure, "")}; its old text is gone, so look at what it has", failure)
    }
}

private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.FileEdits")

private const val BYTE_ORDER_MARK = "\uFEFF"

/** A step of [write], which [what] says, as "write `a.x`". */
private class Step(
    val what: String,
    val action: () -> Unit,
)

/** What `detail` says of a tool that writes files. */
internal const val DIFF_DETAIL = "full gives the diff of each file; concise the numbers of each file's changed lines."
