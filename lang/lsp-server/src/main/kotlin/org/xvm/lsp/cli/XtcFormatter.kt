@file:JvmName("XtcFormatter")

package org.xvm.lsp.cli

import org.xvm.lsp.adapter.EditorConfig
import org.xvm.lsp.adapter.FormattingConfig
import org.xvm.lsp.adapter.FormattingOptions
import org.xvm.lsp.adapter.xdk.XdkLexical
import org.xvm.lsp.adapter.xdk.XdkLexical.Formatted
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.PrintStream
import java.io.UncheckedIOException
import java.nio.charset.CharacterCodingException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.FileOwnerAttributeView
import java.nio.file.attribute.GroupPrincipal
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.UserPrincipal
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.system.exitProcess

/**
 * Formats Ecstasy source files from the command line, as the language server formats a document for an editor that
 * sets nothing itself: with the compiler adapter's formatter, the editors' default, and the settings of each file's
 * `.editorconfig` files over the Ecstasy defaults ([EditorConfig]), its `end_of_line` too, which the editors apply
 * when they format. It starts no language server and writes nothing but the files it rewrites, no log file either.
 *
 * `java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter [--check | --write] <file or folder>...`:
 * without an option, it prints one file's formatted text, in UTF-8; `--check` lists the files that formatting would
 * change and exits with 1 if there are any; `--write` rewrites those in place, each at once where it can ([rewrite]),
 * and lists them. A folder stands for the `.x` files under it that are not links, and a file named twice is formatted
 * once.
 *
 * Exit code 1 only ever means that files would change; 2 means that the command failed, and the first line on standard
 * error says why. A command line it cannot take, a path that is not one, a run without `.x` files, a file that cannot
 * be read, is not UTF-8 or cannot be written, standard output that cannot be written, and a failure of the formatter
 * end the run with 2. A file that it does not format, as the lexer refuses it or as its formatted text would have
 * other tokens, has a line of its own and is left as it is, printed so without an option, while the other files are
 * checked or written; the run then exits with 2. A folder without `.x` files among others that have some is only
 * warned of.
 */
fun main(args: Array<String>) {
    // before anything logs: warnings go to standard error, and nothing to a log file
    if (System.getProperty(LOGGING) == null) System.setProperty(LOGGING, "logback-cli.xml")
    // the files' text in their own encoding, whatever the platform's
    val out = PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8)
    val code =
        try {
            format(args.toList(), out, System.err)
        } catch (failure: Throwable) {
            // nothing that fails exits with 1, which says that files would change
            failure.printStackTrace()
            ERROR
        }
    out.flush()
    exitProcess(code)
}

/** What the command does with the files that formatting changes, by its option. */
private enum class Mode(
    val option: String?,
) {
    PRINT(null),
    CHECK("--check"),
    WRITE("--write"),
}

/**
 * A source file, its text, and the text that formatting gives it; where formatting refuses the file, its own text, and
 * [refusal] says why.
 */
internal data class FormattedFile(
    val file: Path,
    val text: String,
    val formatted: String,
    val refusal: String? = null,
) {
    val changed get() = formatted != text
}

/** A failure of the command, which it says on one line, with the stack trace of a [cause] that nothing expects. */
private class Failure(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Runs the command with its arguments, [args], printing to [out] and [err]; answers its exit code. */
internal fun format(
    args: List<String>,
    out: PrintStream,
    err: PrintStream,
): Int {
    if (args.any { it == "--help" || it == "-h" }) return OK.also { out.print(USAGE) }
    val (options, names) = args.partition { it.startsWith("-") }
    val mode =
        when (options.size) {
            0 -> Mode.PRINT
            1 -> Mode.entries.firstOrNull { it.option == options.single() }
            else -> null
        } ?: return usage(err, "Give at most one of --check and --write, and no other option: ${options.joinToString(" ")}")
    return try {
        val paths = names.map { name -> attempt("Not a path: $name") { Path.of(name) } }
        val problem =
            when {
                paths.isEmpty() -> "Give the files or folders to format"
                mode == Mode.PRINT && (paths.size > 1 || paths.single().isDirectory()) -> "Without an option, give one file"
                else -> null
            }
        if (problem != null) return usage(err, problem)
        val files =
            sources(paths, err)
                .distinctBy { attempt("Cannot read $it") { it.toRealPath() } }
                .map(::formattedFile)
        val refused = files.filter { it.refusal != null }
        refused.forEach { err.println("Cannot format ${it.file}: ${it.refusal}") }
        val changed = files.filter(FormattedFile::changed)
        when (mode) {
            Mode.PRINT -> out.print(files.single().formatted)

            Mode.CHECK -> changed.forEach { out.println(it.file) }

            Mode.WRITE -> {
                changed.forEach {
                    attempt("Cannot write ${it.file}") { rewrite(it.file, it.formatted) }
                    out.println(it.file)
                }
            }
        }
        // a PrintStream keeps a failure to write to itself
        if (out.checkError()) throw Failure("Cannot write standard output")
        when {
            refused.isNotEmpty() -> ERROR
            mode == Mode.CHECK && changed.isNotEmpty() -> UNFORMATTED
            else -> OK
        }
    } catch (failure: Failure) {
        ERROR.also {
            err.println(failure.message)
            failure.cause?.printStackTrace(err)
        }
    }
}

/** Says what is wrong with the command line, and how to use it; answers the exit code. */
private fun usage(
    err: PrintStream,
    problem: String,
): Int = ERROR.also { err.print("$problem\n$USAGE") }

/**
 * The files that [paths] name, in their order: each path itself, through a link too, or for a folder, the `.x` files
 * under it that are not links, in the order of their paths. A folder without any is warned of on [err], and fails the
 * command where no path names a file.
 */
private fun sources(
    paths: List<Path>,
    err: PrintStream,
): List<Path> {
    val found = paths.map { it to sources(it) }
    val empty = found.filter { (_, files) -> files.isEmpty() }.map { (path) -> path }
    if (empty.size == found.size) throw Failure("No .x files in ${empty.joinToString(" ")}")
    empty.forEach { err.println("No .x files in $it") }
    return found.flatMap { (_, files) -> files }
}

/** The files that [path] names, as [sources] takes them. */
private fun sources(path: Path): List<Path> =
    when {
        path.isDirectory() -> {
            attempt("Cannot list $path") {
                // a walk does not descend into the link it starts at, so a folder named through one is walked from the
                // folder it names, and its files keep the name given
                val root = if (Files.isSymbolicLink(path)) path.toRealPath() else path
                Files.walk(root).use { paths ->
                    paths
                        .filter { it.extension == "x" && it.isRegularFile(NOFOLLOW_LINKS) }
                        .map { path.resolve(root.relativize(it)) }
                        .sorted()
                        .toList()
                }
            }
        }

        path.isRegularFile() -> listOf(path)

        else -> throw Failure("No such file or folder: $path")
    }

/** [file], its text, and the text that formatting gives it. */
private fun formattedFile(file: Path): FormattedFile {
    // Files.readString, unlike readText, fails for bytes that are not UTF-8 rather than replacing them
    val text = attempt("Cannot read $file") { Files.readString(file) }
    return attempt("Cannot format $file") { formatted(file, text) }
}

/**
 * Replaces the text of [file], or of the file it links to, with [text]: at once where [replace] can, and otherwise by
 * writing [text] into the file itself, which keeps everything the file has but may leave part of [text] if it fails
 * partway. It writes into the file where its folder may not be written, so that it takes no other file, and where the
 * file has other hard links, which a new file would not have. A file that may not be written fails, although its folder
 * would let another take its place.
 */
internal fun rewrite(
    file: Path,
    text: String,
) {
    val target = file.toRealPath()
    if (!Files.isWritable(target)) throw AccessDeniedException("$file", null, "not writable")
    if (links(target) > 1 || !Files.isWritable(target.parent) || !replace(target, text)) Files.writeString(target, text)
}

/**
 * Replaces [target] with a new file in its folder, with [text], at once, so that it never has part of one text and part
 * of the other, and answers true. The new file keeps the group and permissions of [target] where they are POSIX ones,
 * but not its ACLs or extended attributes. Where the new file would have another owner, as the user running the
 * formatter does not own [target], or may not have the group of [target], as that user is not in it, it answers false
 * and leaves [target] as it is.
 */
private fun replace(
    target: Path,
    text: String,
): Boolean {
    val replacement = Files.createTempFile(target.parent, ".${target.fileName}.", ".tmp")
    try {
        if (owner(replacement) != owner(target)) return false
        val kept = Files.getFileAttributeView(target, PosixFileAttributeView::class.java)?.readAttributes()
        if (kept != null && !regroup(replacement, kept.group())) return false
        Files.writeString(replacement, text)
        // the permissions last, as changing the group or writing may clear the setuid and setgid bits
        kept?.let { Files.setPosixFilePermissions(replacement, it.permissions()) }
        try {
            Files.move(replacement, target, ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(replacement, target, REPLACE_EXISTING)
        }
        return true
    } finally {
        Files.deleteIfExists(replacement)
    }
}

/**
 * Gives [file] the [group], where it does not have it yet, and answers whether it has it; a file's owner may give it
 * only a group that the owner is in.
 */
private fun regroup(
    file: Path,
    group: GroupPrincipal,
): Boolean {
    val view = Files.getFileAttributeView(file, PosixFileAttributeView::class.java)
    if (view.readAttributes().group() == group) return true
    return try {
        view.setGroup(group)
        true
    } catch (_: FileSystemException) {
        false
    }
}

/** The owner of [file], where its file system has owners. */
private fun owner(file: Path): UserPrincipal? = Files.getFileAttributeView(file, FileOwnerAttributeView::class.java)?.owner

/** How many hard links [file] has, where its file system counts them, as a Unix one does; 1 where it does not. */
private fun links(file: Path): Int =
    if ("unix" in file.fileSystem.supportedFileAttributeViews()) Files.getAttribute(file, "unix:nlink") as Int else 1

/**
 * What [action] answers; its failure fails the command, saying [what] it was doing, and why it failed. A failure of the
 * input, an I/O or decoding failure or a path that is not one, is said in a few words; any other is a fault, and has
 * its stack trace too.
 */
private fun <T> attempt(
    what: String,
    action: () -> T,
): T =
    try {
        action()
    } catch (failure: Exception) {
        val input = failure is IOException || failure is UncheckedIOException || failure is InvalidPathException
        throw Failure("$what: ${reason(failure, what)}", failure.takeUnless { input })
    }

/** Why [failure] happened, in a few words, with the file it names where [what] does not end with it. */
internal fun reason(
    failure: Exception,
    what: String,
): String =
    when (failure) {
        is UncheckedIOException -> failure.cause?.let { reason(it, what) } ?: failure.javaClass.simpleName

        is CharacterCodingException -> "not UTF-8"

        is FileSystemException ->
            listOfNotNull(
                failure.file?.takeUnless { what.endsWith(it) },
                failure.reason ?: failure.javaClass.simpleName,
            ).joinToString(": ")

        is InvalidPathException -> failure.reason

        else -> failure.message ?: failure.javaClass.simpleName
    }

/**
 * [file], its [text], and that text as the language server formats it for an editor that sets nothing itself, as
 * `willSaveWaitUntil` does without the editor's settings: with its `.editorconfig` files' settings over the defaults,
 * and their `end_of_line`. Text that the formatter refuses stays as it is, with why.
 */
internal fun formatted(
    file: Path,
    text: String,
): FormattedFile {
    val uri = file.toAbsolutePath().toUri().toString()
    return when (val formatted = XdkLexical.formatDocument(text, EditorConfig.formatting(uri, DEFAULTS, editor = null))) {
        is Formatted.Refusal -> {
            FormattedFile(file, text, text, formatted.reason)
        }

        is Formatted.Edits -> {
            val edited = XdkLexical.applied(text, formatted.edits)
            FormattedFile(
                file,
                text,
                EditorConfig.endOfLine(uri, editor = null)?.let { edited.replace(LINE_BREAK, LINE_ENDS.getValue(it)) } ?: edited,
            )
        }
    }
}

/** The options of an editor that sets nothing itself. */
private val DEFAULTS = FormattingOptions(FormattingConfig.DEFAULT.indentSize, FormattingConfig.DEFAULT.insertSpaces)

private val LINE_BREAK = Regex("\r\n|\r|\n")

/** The line ends that `.editorconfig`'s `end_of_line` names. */
private val LINE_ENDS = mapOf("lf" to "\n", "crlf" to "\r\n", "cr" to "\r")

/** The system property that names logback's configuration. */
private const val LOGGING = "logback.configurationFile"

private const val OK = 0
private const val UNFORMATTED = 1
private const val ERROR = 2

private val USAGE =
    """
    |Usage: java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter [--check | --write] <file or folder>...
    |Formats Ecstasy source files as the language server does, with their .editorconfig files' settings.
    |  (no option)  print the formatted text of one file
    |  --check      list the files that formatting would change; exit with 1 if there are any
    |  --write      rewrite the files that formatting changes, and list them
    |A folder stands for the .x files under it that are not links. Any failure exits with 2, and so does
    |a file that it does not format, as the lexer refuses it; it leaves that one as it is.
    |
    """.trimMargin()
