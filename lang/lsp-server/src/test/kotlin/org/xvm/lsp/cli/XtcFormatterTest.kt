package org.xvm.lsp.cli

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.GroupPrincipal
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createParentDirectories
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/**
 * The formatter's command line formats as the language server does: `--check` lists the files that formatting would
 * change and fails for them with 1, `--write` rewrites them in place, keeping their group and permissions, without an
 * option it prints one file's formatted text, and each file's `.editorconfig` files set its settings. `--write`
 * replaces a file with a new one, but writes into a file whose folder may not be written or that has other hard links.
 * A folder stands for its `.x` files that are not links, and a file named twice counts once. Everything else fails with
 * 2 and says why: a command line it cannot take, a file that is not UTF-8, may not be written or that it does not
 * format, as the lexer refuses it, which it leaves as it is, a folder it cannot list, a run without `.x` files, and
 * standard output that cannot be written. A folder without `.x` files among others is only warned of.
 */
class XtcFormatterTest {
    @TempDir lateinit var directory: Path

    @BeforeEach
    fun stopEditorConfigSearch() {
        // no .editorconfig file above the temporary folder takes part
        write(".editorconfig", "root = true\n")
    }

    @Test
    fun `a check lists the files that formatting would change, fails for them only, and changes none`() {
        val formatted = write("Formatted.x", FORMATTED)
        val unformatted = write("nested/Unformatted.x", UNFORMATTED)
        write("nested/notes.txt", UNFORMATTED)

        assertThat(run("--check", "$formatted")).isEqualTo(Outcome(0, "", ""))
        assertThat(run("--check", "$unformatted")).isEqualTo(Outcome(1, listed(unformatted), ""))
        // a folder stands for its .x files, at any depth
        assertThat(run("--check", "$directory")).isEqualTo(Outcome(1, listed(unformatted), ""))
        assertThat(unformatted.readText()).isEqualTo(UNFORMATTED)
    }

    @Test
    fun `a write rewrites the files that formatting changes in place, after which a check passes`() {
        val formatted = write("Formatted.x", FORMATTED)
        val unformatted = write("Unformatted.x", UNFORMATTED)

        assertThat(run("--write", "$directory")).isEqualTo(Outcome(0, listed(unformatted), ""))
        assertThat(unformatted.readText()).isEqualTo(FORMATTED)
        assertThat(formatted.readText()).isEqualTo(FORMATTED)
        assertThat(run("--check", "$directory")).isEqualTo(Outcome(0, "", ""))
    }

    @Test
    fun `without an option, it prints one file's formatted text, and the file's editorconfig files set how`() {
        write("two/.editorconfig", "[*.x]\nindent_size = 2\nend_of_line = crlf\n")
        val unformatted = write("two/Unformatted.x", UNFORMATTED)

        assertThat(run("$unformatted")).isEqualTo(Outcome(0, FORMATTED.replace("    ", "  ").replace("\n", "\r\n"), ""))
        assertThat(unformatted.readText()).isEqualTo(UNFORMATTED)
    }

    @Test
    fun `help prints the usage, and a command line it cannot take fails with 2, and says why`() {
        val file = write("Unformatted.x", UNFORMATTED)
        val other = write("Other.x", UNFORMATTED)

        val help = run("--help")
        assertThat(help.code).isZero()
        assertThat(help.out).startsWith("Usage:")
        assertThat(help.err).isEmpty()
        assertThat(run("-h", "$file")).isEqualTo(help)
        assertThat(run("--check", "--write", "$file").code).isEqualTo(2)
        assertThat(run("--fix", "$file").err).startsWith("Give at most one of --check and --write, and no other option: --fix")
        assertThat(run("--check").err).startsWith("Give the files or folders to format")
        assertThat(run("$directory").err).startsWith("Without an option, give one file")
        assertThat(run("$file", "$other").err).startsWith("Without an option, give one file")
        assertThat(run("--check", "${directory.resolve("Absent.x")}").err)
            .startsWith("No such file or folder: ${directory.resolve("Absent.x")}")
        assertThat(run("--check", "nul\u0000.x")).isEqualTo(Outcome(2, "", "Not a path: nul\u0000.x: Nul character not allowed$EOL"))
        assertThat(file.readText()).isEqualTo(UNFORMATTED)
        assertThat(other.readText()).isEqualTo(UNFORMATTED)
    }

    @Test
    fun `a file that is not UTF-8 fails with 2, and nothing is rewritten`() {
        val unformatted = write("Unformatted.x", UNFORMATTED)
        // é in ISO-8859-1, a byte that UTF-8 has no character for
        val latin = directory.resolve("Latin.x").apply { writeBytes("module Latin {\n// caf\u00e9\n}\n".toByteArray(Charsets.ISO_8859_1)) }
        val bytes = latin.readBytes()

        assertThat(run("--write", "$directory")).isEqualTo(Outcome(2, "", "Cannot read $latin: not UTF-8$EOL"))
        assertThat(latin.readBytes()).isEqualTo(bytes)
        assertThat(unformatted.readText()).isEqualTo(UNFORMATTED)
        assertThat(run("--check", "$latin").code).isEqualTo(2)
    }

    @Test
    fun `a file named twice is formatted once, and a folder's links are not followed, while a link named is, to a file or a folder`() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "links")
        val unformatted = write("sources/Unformatted.x", UNFORMATTED)
        val elsewhere = write("elsewhere/Elsewhere.x", UNFORMATTED)
        val link = Files.createSymbolicLink(directory.resolve("sources/Link.x"), elsewhere)
        val linkedFolder = Files.createSymbolicLink(directory.resolve("linked"), elsewhere.parent)
        val sources = unformatted.parent

        assertThat(run("--check", "$sources")).isEqualTo(Outcome(1, listed(unformatted), ""))
        assertThat(run("--write", "$sources", "$unformatted")).isEqualTo(Outcome(0, listed(unformatted), ""))
        assertThat(elsewhere.readText()).isEqualTo(UNFORMATTED)
        // a folder named through a link is walked, and its files keep the name given
        assertThat(run("--check", "$linkedFolder")).isEqualTo(Outcome(1, listed(linkedFolder.resolve("Elsewhere.x")), ""))
        assertThat(run("--check", "$link")).isEqualTo(Outcome(1, listed(link), ""))
        // a write replaces the file that the link names, and the link stays
        assertThat(run("--write", "$link")).isEqualTo(Outcome(0, listed(link), ""))
        assertThat(link).isSymbolicLink()
        assertThat(elsewhere.readText()).isEqualTo(FORMATTED)
    }

    @Test
    fun `a file that it does not format is left as it is and fails with 2, once the other files are checked or written`() {
        // a line end that it does not apply either
        write("crlf/.editorconfig", "[*.x]\nend_of_line = crlf\n")
        val text = "module Refused {\n    String text = \"unfinished\n"
        val refused = write("crlf/Refused.x", text)
        val unformatted = write("Unformatted.x", UNFORMATTED)
        val why = "Cannot format $refused: the lexer refuses it$EOL"

        assertThat(run("$refused")).isEqualTo(Outcome(2, text, why))
        assertThat(run("--check", "$directory")).isEqualTo(Outcome(2, listed(unformatted), why))
        assertThat(run("--write", "$directory")).isEqualTo(Outcome(2, listed(unformatted), why))
        assertThat(unformatted.readText()).isEqualTo(FORMATTED)
        assertThat(refused.readText()).isEqualTo(text)
    }

    @Test
    fun `a run without x files fails with 2, while a folder without any among others is only warned of`() {
        val empty = Files.createDirectory(directory.resolve("empty"))
        val unformatted = write("sources/Unformatted.x", UNFORMATTED)

        assertThat(run("--check", "$empty")).isEqualTo(Outcome(2, "", "No .x files in $empty$EOL"))
        val both = run("--check", "$empty", "${unformatted.parent}")
        assertThat(both).isEqualTo(Outcome(1, listed(unformatted), "No .x files in $empty$EOL"))
    }

    @Test
    fun `a write keeps a file's permissions, and a file that may not be written or a folder that cannot be listed fails with 2`() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "POSIX permissions")
        val shared = PosixFilePermissions.fromString("rw-r-----")
        val first = write("First.x", UNFORMATTED).apply { setPosixFilePermissions(shared) }
        val locked = write("Locked.x", UNFORMATTED).apply { setPosixFilePermissions(PosixFilePermissions.fromString("r--r--r--")) }
        assumeFalse(Files.isWritable(locked), "a user who may write any file")

        // the files before it are written, and listed
        assertThat(run("--write", "$directory")).isEqualTo(Outcome(2, listed(first), "Cannot write $locked: not writable$EOL"))
        assertThat(first.readText()).isEqualTo(FORMATTED)
        assertThat(first.getPosixFilePermissions()).isEqualTo(shared)
        assertThat(locked.readText()).isEqualTo(UNFORMATTED)
        // nor is a temporary file left beside them
        val names = directory.listDirectoryEntries().map { it.fileName.toString() }
        assertThat(names).containsExactlyInAnyOrder(".editorconfig", "First.x", "Locked.x")

        val listed = Files.createDirectory(directory.resolve("listed"))
        val closed = Files.createDirectory(listed.resolve("closed"))
        closed.setPosixFilePermissions(emptySet())
        try {
            assertThat(run("--check", "$listed")).isEqualTo(Outcome(2, "", "Cannot list $listed: $closed: AccessDeniedException$EOL"))
        } finally {
            closed.setPosixFilePermissions(PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun `a write rewrites a file in a folder that may not be written by writing into it, after which a check passes`() {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "POSIX permissions")
        val file = write("closed/Unformatted.x", UNFORMATTED)
        val folder = file.parent.apply { setPosixFilePermissions(PosixFilePermissions.fromString("r-x------")) }
        try {
            assumeFalse(Files.isWritable(folder), "a user who may write any folder")

            assertThat(run("--write", "$folder")).isEqualTo(Outcome(0, listed(file), ""))
            assertThat(file.readText()).isEqualTo(FORMATTED)
            assertThat(run("--check", "$folder")).isEqualTo(Outcome(0, "", ""))
        } finally {
            folder.setPosixFilePermissions(PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun `a write replaces a file with a new one, but writes into a file with other hard links, so that they have the new text too`() {
        assumeTrue("unix" in FileSystems.getDefault().supportedFileAttributeViews(), "hard links")
        val single = write("Single.x", UNFORMATTED)
        val linked = write("Linked.x", UNFORMATTED)
        val link = Files.createLink(directory.resolve("other/Linked.txt").createParentDirectories(), linked)
        val before = listOf(single, linked).map { Files.getAttribute(it, "unix:ino") }

        assertThat(run("--write", "$single", "$linked")).isEqualTo(Outcome(0, listed(single, linked), ""))
        assertThat(single.readText()).isEqualTo(FORMATTED)
        assertThat(link.readText()).isEqualTo(FORMATTED)
        // the file without other links is a new one; the linked one is the same file
        val after = listOf(single, linked).map { Files.getAttribute(it, "unix:ino") }
        assertThat(after[0]).isNotEqualTo(before[0])
        assertThat(after[1]).isEqualTo(before[1])
    }

    @Test
    fun `a write gives the new file the group of the file it replaces`() {
        assumeTrue("unix" in FileSystems.getDefault().supportedFileAttributeViews(), "POSIX groups")
        val file = write("Grouped.x", UNFORMATTED)
        // a group of the user's other than the one a new file in the folder gets, which the file is given
        val own = Files.getAttribute(file, "posix:group")
        val other =
            groups()
                .filter { it != own }
                .firstOrNull { runCatching { Files.setAttribute(file, "posix:group", it) }.isSuccess }
        assumeTrue(other != null, "a user in a second group")
        val before = Files.getAttribute(file, "unix:ino")

        assertThat(run("--write", "$file")).isEqualTo(Outcome(0, listed(file), ""))
        assertThat(file.readText()).isEqualTo(FORMATTED)
        assertThat(Files.getAttribute(file, "posix:group")).isEqualTo(other)
        // replaced, not written into
        assertThat(Files.getAttribute(file, "unix:ino")).isNotEqualTo(before)
    }

    @Test
    fun `standard output that cannot be written fails with 2`() {
        val file = write("Formatted.x", FORMATTED)
        val closed =
            object : OutputStream() {
                override fun write(byte: Int) = throw IOException("Stream closed")
            }
        val err = ByteArrayOutputStream()
        val code = PrintStream(err, true, Charsets.UTF_8).use { stderr -> format(listOf("$file"), PrintStream(closed), stderr) }

        assertThat(Outcome(code, "", err.toString(Charsets.UTF_8))).isEqualTo(Outcome(2, "", "Cannot write standard output$EOL"))
    }

    private fun write(
        path: String,
        text: String,
    ): Path = directory.resolve(path).createParentDirectories().apply { writeText(text) }

    private fun run(vararg args: String): Outcome {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code =
            PrintStream(out, true, Charsets.UTF_8).use { stdout ->
                PrintStream(err, true, Charsets.UTF_8).use { stderr -> format(args.toList(), stdout, stderr) }
            }
        return Outcome(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    /** The groups of the user running the tests, as `id -Gn` names them; none where it cannot say. */
    private fun groups(): List<GroupPrincipal> {
        val names =
            runCatching {
                val id = ProcessBuilder("id", "-Gn").redirectErrorStream(true).start()
                val output = id.inputStream.bufferedReader().readText()
                if (id.waitFor() == 0) output.split(Regex("\\s+")).filter { it.isNotEmpty() } else emptyList()
            }.getOrDefault(emptyList())
        val lookup = directory.fileSystem.userPrincipalLookupService
        return names.mapNotNull { runCatching { lookup.lookupPrincipalByGroupName(it) }.getOrNull() }
    }

    /** The files as the command lists them, a line each. */
    private fun listed(vararg files: Path) = files.joinToString("") { "$it$EOL" }

    private companion object {
        /** A module as the formatter leaves it. */
        val FORMATTED =
            """
            module Demo {
                void run() {
                    @Inject Console console;
                    console.print("hello");
                }
            }

            """.trimIndent()

        /** The same module, with its indentation off, trailing spaces, and no line break at its end. */
        const val UNFORMATTED = "module Demo {\nvoid run() {\n      @Inject Console console;   \n  console.print(\"hello\");\n        }\n}"
    }
}
