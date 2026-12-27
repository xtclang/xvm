package org.xvm.lsp.adapter.xdk

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.xvm.asm.ErrorList
import org.xvm.asm.ErrorListener
import org.xvm.compiler.CompilerException
import org.xvm.compiler.Parser
import org.xvm.compiler.Source
import org.xvm.compiler.ast.AstNode
import org.xvm.compiler.ast.CompositionNode
import org.xvm.compiler.ast.NamedTypeExpression
import org.xvm.lsp.util.ExecutionTrace
import java.io.File
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.PathMatcher
import java.util.concurrent.CancellationException

/** Parsed headers only: no compiler pools or ASTs survive discovery. */
internal object XdkWorkspaceDiscovery {
    private val logger: Logger = LoggerFactory.getLogger(XdkWorkspaceDiscovery::class.java)

    /** Build outputs and installed packages, which a walk leaves out beside the hidden directories ([skipped]). */
    private val outputs = setOf("build", "out", "node_modules")

    /** A segment of a glob that matches any number of segments. */
    private const val GLOBSTAR = "**"

    /** How the line of a `.git` file that names the repository directory of its checkout begins. */
    private const val GITDIR = "gitdir:"

    /** How many of a discovery's slowest parses its trace event names. */
    private const val SLOWEST = 3

    /** The parses of the discovery that this thread runs; null outside one. */
    private val discovery = ThreadLocal<Parses>()

    /** How long each header that one discovery parsed took, on the thread that runs it. */
    private class Parses {
        private val parsed = mutableListOf<Pair<File, Double>>()

        fun parsed(
            file: File,
            ms: Double,
        ) {
            parsed += file to ms
        }

        /** How many it parsed, in how long in all, the longest, and the slowest files with their times. */
        fun fields(): Map<String, Any?> =
            mapOf(
                "parses" to parsed.size,
                "parseMs" to parsed.sumOf { it.second },
                "longestParseMs" to parsed.maxOfOrNull { it.second },
                "slowest" to parsed.sortedByDescending { it.second }.take(SLOWEST).map { (file, ms) -> "${file.toURI()} $ms" },
            )
    }

    /**
     * Runs [discover], a discovery of [operation] (a walk, file events or a document's text, or a search that runs
     * several), of the document at [uri] if it is one, which the trace has as its start and one event at its end: how
     * many headers it parsed and how long they took, which a parse's own events say only at DEBUG. One that runs in
     * another counts in the other's events.
     */
    internal fun <T> traced(
        operation: String,
        uri: String? = null,
        discover: () -> T,
    ): T {
        if (discovery.get() != null) return discover()
        val span = ExecutionTrace.span("discovery", operation, uri)
        // one start for the discovery, however many files it parses, shows one that never ends
        ExecutionTrace.event(span, "start")
        val parses = Parses()
        discovery.set(parses)
        val result =
            try {
                runCatching(discover)
            } finally {
                discovery.remove()
            }
        val outcome =
            result.exceptionOrNull()?.let { if (it is CancellationException) "cancelled" else "failed" } ?: "returned"
        ExecutionTrace.event(span, "discovered", mapOf("outcome" to outcome) + parses.fields())
        return result.getOrThrow()
    }

    /**
     * What discovery leaves out of the workspace beside its own rules ([skipped]), as the editor and the user's settings
     * say: [folders], the editor's excluded folders, and [globs], the exclude globs. A file or directory that either
     * names is left out, and a directory with all under it, by a walk, by file events and by [includes] alike. A
     * workspace folder itself is always walked, as it is by the walk's own rules.
     *
     * - An excluded folder is an absolute, canonical path. It leaves out that path, and so all under it, but not a
     *   workspace folder inside it, which discovery walks as its own.
     * - A glob is matched with the default file system's `glob:` [PathMatcher] against the path of a file or directory
     *   relative to a workspace folder that holds it, so that `vendor` names only the folder's own `vendor` and
     *   `*.x` only its top-level sources. Where workspace folders nest, a path is left out when its path relative to
     *   any of them matches.
     * - As in VS Code's `files.exclude`, a `**` that is a whole segment of the glob, outside braces and brackets,
     *   matches zero or more segments, where Java's needs one at least: `**`/generated also matches `generated` at
     *   the top, a/`**`/b matches `a/b`, and vendor/`**` matches `vendor` itself. Repeated `**` segments count as one,
     *   and a trailing `/` is dropped. Everything else is Java's glob syntax: `*` and `?` match within a segment,
     *   `{a,b}` either and `[abc]` one of the characters; on Windows matching ignores case.
     * - A glob that does not compile, as one with an unclosed brace, or that is blank, is logged at WARN and left out:
     *   it never fails discovery.
     */
    class Exclusions private constructor(
        /** The editor's excluded folders, canonical. */
        val folders: Set<File>,
        /** The matcher of each glob, by the glob as given, in order. */
        private val matchers: Map<String, Glob>,
    ) {
        /** The exclude globs, as given, in order. */
        val globs: List<String> get() = matchers.keys.toList()

        /**
         * A glob's [matcher], of the whole relative path, or only of its last segment for a glob of a [name] at any depth,
         * as `**` and a slash before a segment is, which an editor's ignored names are and which so need no path.
         */
        private class Glob(
            val matcher: PathMatcher,
            val name: Boolean,
        ) {
            fun matches(relative: Path): Boolean = matcher.matches(if (name) relative.fileName else relative)
        }

        /** Whether these leave out [path], a file or directory, of the workspace [folders]. */
        fun excludes(
            path: File,
            folders: List<File>,
        ): Boolean =
            path in this.folders ||
                (
                    matchers.isNotEmpty() &&
                        folders.any { folder ->
                            path != folder &&
                                path.toPath().startsWith(folder.toPath()) &&
                                folder.toPath().relativize(path.toPath()).let { relative -> matchers.values.any { it.matches(relative) } }
                        }
                )

        override fun equals(other: Any?): Boolean = other is Exclusions && folders == other.folders && matchers.keys == other.matchers.keys

        override fun hashCode(): Int = 31 * folders.hashCode() + matchers.keys.hashCode()

        override fun toString(): String = "Exclusions(folders=$folders, globs=$globs)"

        companion object {
            /** No exclusions: discovery leaves out only what its own rules do. */
            val NONE = Exclusions(emptySet(), emptyMap())

            /**
             * The exclusions of the canonical [folders] and of those of the [globs] that compile; each other glob is logged
             * at WARN and left out.
             */
            fun of(
                folders: Collection<File>,
                globs: Collection<String>,
            ): Exclusions =
                Exclusions(
                    folders.toSet(),
                    globs
                        .distinct()
                        .mapNotNull { glob ->
                            try {
                                require(glob.isNotBlank()) { "it is blank" }
                                glob to compiled(glob)
                            } catch (failure: IllegalArgumentException) {
                                logger.warn("Source discovery ignores the exclude glob '{}': {}", glob, failure.message)
                                null
                            }
                        }.toMap(),
                )

            /**
             * [glob] compiled in Java's syntax, with each `**` segment outside braces and brackets made to match no segment
             * too: a leading one as an optional `**` and a slash, a trailing one as an optional slash and `**`, and one
             * between segments as an optional `**` and a slash after the slash before it. A glob of a name at any depth
             * matches the last segment alone, which is the same.
             */
            private fun compiled(glob: String): Glob {
                val segments =
                    segments(glob.trimEnd('/')).fold(listOf<String>()) { kept, segment ->
                        if (segment == GLOBSTAR && kept.lastOrNull() == GLOBSTAR) kept else kept + segment
                    }
                val name = segments.size == 2 && segments.first() == GLOBSTAR && segments.last() != GLOBSTAR && '/' !in segments.last()
                val pattern = if (name) segments.last() else globstars(segments)
                return Glob(FileSystems.getDefault().getPathMatcher("glob:$pattern"), name)
            }

            /** The [segments] of a glob joined in Java's syntax, each `**` among them made to match no segment too. */
            private fun globstars(segments: List<String>): String {
                if (segments.size == 1) return segments.single()
                return segments.withIndex().joinToString("") { (index, segment) ->
                    val last = index == segments.lastIndex
                    // the slash before a trailing globstar is its own, as it may match no segment
                    val beforeTrailing = index + 1 == segments.lastIndex && segments.last() == GLOBSTAR
                    when {
                        segment != GLOBSTAR -> if (last || beforeTrailing) segment else "$segment/"
                        !last -> "{**/,}"
                        else -> "{/**,}"
                    }
                }
            }

            /** The segments of [glob] between the slashes that are outside braces and brackets and not escaped. */
            private fun segments(glob: String): List<String> {
                val segments = mutableListOf(StringBuilder())
                var braces = 0
                var bracket = false
                var escaped = false
                glob.forEach { char ->
                    when {
                        escaped -> escaped = false

                        char == '\\' -> escaped = true

                        bracket -> bracket = char != ']'

                        char == '[' -> bracket = true

                        char == '{' -> braces++

                        char == '}' && braces > 0 -> braces--

                        char == '/' && braces == 0 -> {
                            segments += StringBuilder()
                            return@forEach
                        }
                    }
                    segments.last().append(char)
                }
                return segments.map(StringBuilder::toString)
            }
        }
    }

    /** Source header and imports discovered without requiring a successful module compilation. */
    data class Header(
        val text: String,
        val module: String?,
        val imports: Set<String>,
        val incomplete: Boolean,
    )

    /**
     * Immutable inventory of discovered source headers. Source changes produce a new catalog so a queued
     * query can retain a consistent view.
     */
    class Catalog(
        private val files: Map<File, Header> = emptyMap(),
        // A file the last events added with exactly the text of a file they removed: a rename or move.
        private val moved: Map<File, File> = emptyMap(),
    ) {
        fun withSource(
            file: File,
            text: String?,
            cancelled: () -> Boolean,
        ): Catalog =
            traced("document", file.toURI().toString()) {
                if (text == null) {
                    Catalog(files - file)
                } else {
                    Catalog(withoutLeftBuffers(files + (file to header(file, text, files[file], cancelled)), mapOf(file to text)))
                }
            }

        /**
         * The catalog's modules, under the library replacement of the workspace [folders] ([XdkLibraryReplacement]), which
         * [replaceLibraries] turns off.
         */
        fun modules(
            previous: Collection<XdkSourceModule>,
            folders: List<File> = emptyList(),
            replaceLibraries: Boolean = true,
        ): List<XdkSourceModule> {
            // the first module at each root, as a search of previous finds it
            val before = previous.distinctBy { it.root }.associateBy { it.root }
            val declared =
                files
                    .mapNotNull { (file, header) -> (header.module ?: previousAt(file, before)?.name)?.let { file to it } }
                    .toMap()
            val roots = declared.filterValues { it !in XdkLibraryReplacement.BOOTSTRAP }
            val names = roots.values.toSet()
            val sources = headers(roots.keys)
            val modules =
                roots.entries
                    .sortedBy { it.key.path }
                    .map { (root, name) ->
                        val headers = sources[root].orEmpty()
                        val imports =
                            headers.flatMap { it.imports } +
                                if (headers.any { it.incomplete }) {
                                    previousAt(root, before)?.dependencies.orEmpty()
                                } else {
                                    emptySet()
                                }
                        XdkSourceModule(name, root.toURI().toString(), imports.filterTo(linkedSetOf()) { it in names && it != name })
                    }
            return XdkLibraryReplacement.apply(modules, folders, replaceLibraries)
        }

        /** The sources that none of the modules at [roots] has: neither a root, nor under the directory beside one. */
        fun unowned(roots: Set<File>): List<File> {
            val directories = roots.mapTo(hashSetOf()) { File(it.parentFile, it.nameWithoutExtension) }
            return files.keys
                .filter { file -> file !in roots && generateSequence(file) { it.parentFile }.none(directories::contains) }
                .sorted()
        }

        /** Those of the modules at [roots] whose imports are not all known, as a header among their sources does not parse. */
        fun incomplete(roots: Set<File>): Set<File> = headers(roots).filterValues { it.any(Header::incomplete) }.keys

        /**
         * The headers of each of the [roots]' sources, in the catalog's order: the root itself, and each file under the
         * directory beside it that has the root's name. A file counts once for each root it belongs to, so for each of
         * nested directories, and for each root that shares a directory. A file's own path and those above it find its
         * roots, where comparing every file with every root takes as long as roots times files.
         */
        private fun headers(roots: Set<File>): Map<File, List<Header>> {
            val directories = roots.groupBy { File(it.parentFile, it.nameWithoutExtension).toPath() }
            return files.entries
                .flatMap { (file, header) ->
                    val owners =
                        listOfNotNull(file.takeIf { it in roots }) +
                            generateSequence(file.toPath()) { it.parent }.flatMap { directories[it].orEmpty() }
                    owners.distinct().map { it to header }
                }.groupBy({ it.first }, { it.second })
        }

        /**
         * The module [previous], by root, had at [file], or at the path [file] was moved from. A header that does not
         * parse keeps the name and imports it had, also after a rename, until it parses again.
         */
        private fun previousAt(
            file: File,
            previous: Map<File, XdkSourceModule>,
        ): XdkSourceModule? = previous[file] ?: moved[file]?.let(previous::get)

        /** The sources that a walk of the workspace [folders] finds, without what [exclusions] leave out. */
        fun rescan(
            folders: List<File>,
            overlays: Map<String, String>,
            exclusions: Exclusions = Exclusions.NONE,
            cancelled: () -> Boolean,
        ): Catalog =
            traced("walk") {
                val buffers = buffers(overlays)
                val sources =
                    folders
                        .flatMap { folder ->
                            checkCurrent(cancelled)
                            if (!folder.isDirectory) emptyList() else walk(folder, folders, exclusions, cancelled)
                        }.toSet() + buffers.keys.filter { includes(folders, it, exclusions) }
                Catalog(
                    withoutLeftBuffers(
                        sources
                            .mapNotNull { file ->
                                checkCurrent(cancelled)
                                read(file, buffers, files[file], cancelled)?.let { file to it }
                            }.toMap(),
                        buffers,
                    ),
                )
            }

        /**
         * This catalog after file events at [paths], reading only what they name: a source file is read again,
         * a folder is walked, and a path that is gone takes its sources with it. The result is what [rescan]
         * would find with the same [exclusions], without walking the workspace; open buffers keep their headers.
         */
        fun withEvents(
            folders: List<File>,
            paths: Collection<File>,
            overlays: Map<String, String>,
            exclusions: Exclusions = Exclusions.NONE,
            cancelled: () -> Boolean,
        ): Catalog =
            traced("file-events") {
                val buffers = buffers(overlays)
                val sources = files.toMutableMap()
                val before = files.toMap()
                for (path in paths) {
                    checkCurrent(cancelled)
                    sources.keys.removeIf { (it == path || it.toPath().startsWith(path.toPath())) && it !in buffers }
                    val found =
                        when {
                            !reachable(folders, path, exclusions) -> emptyList()
                            Files.isDirectory(path.toPath()) -> walk(path, folders, exclusions, cancelled)
                            path.isFile && source(path, folders, exclusions) && !Files.isSymbolicLink(path.toPath()) -> listOf(path)
                            else -> emptyList()
                        }
                    found.forEach { file ->
                        checkCurrent(cancelled)
                        read(file, buffers, files[file], cancelled)?.let { sources[file] = it }
                    }
                }
                val current = withoutLeftBuffers(sources, buffers)
                val removed = (before.keys - current.keys).groupBy { before.getValue(it).text }
                val moves =
                    (current.keys - before.keys)
                        .mapNotNull { file -> removed[current.getValue(file).text]?.singleOrNull()?.let { file to it } }
                        .toMap()
                Catalog(current, moves)
            }
    }

    /**
     * Drops an open buffer whose file is gone when a file on disk has exactly its text: an editor left open on a file
     * renamed or moved outside the IDE, which would otherwise declare the module a second time. Once its text changes
     * it is a source again, like any unsaved buffer.
     */
    private fun withoutLeftBuffers(
        sources: Map<File, Header>,
        buffers: Map<File, String>,
    ): Map<File, Header> {
        val onDisk = sources.filterKeys { it !in buffers || it.isFile }.values.mapTo(mutableSetOf()) { it.text }
        return sources.filter { (file, header) -> file !in buffers || file.isFile || header.text !in onDisk }
    }

    private fun buffers(overlays: Map<String, String>): Map<File, String> =
        overlays
            .mapNotNull { (uri, text) -> XdkSources.file(uri)?.let { it to text } }
            .toMap()

    /** The source files under [directory] that a walk of the workspace [folders] finds, without what [exclusions] leave out. */
    private fun walk(
        directory: File,
        folders: List<File>,
        exclusions: Exclusions,
        cancelled: () -> Boolean,
    ): List<File> =
        directory
            .walkTopDown()
            .onEnter {
                checkCurrent(cancelled)
                !skipped(it, folders, exclusions)
            }.filter {
                it.isFile &&
                    source(it, folders, exclusions) &&
                    !Files.isSymbolicLink(it.toPath())
            }.mapNotNull { file ->
                // a walk skips what goes from under it; the canonical path of what it found is the other per-file step
                try {
                    file.canonicalFile
                } catch (failure: IOException) {
                    logger.warn("Source discovery cannot resolve {}, which it leaves out: {}", file.toURI(), failure.toString())
                    null
                }
            }.toList()

    /** Whether a walk of [folders] enters every directory above [path], and so would find what is there. */
    private fun reachable(
        folders: List<File>,
        path: File,
        exclusions: Exclusions,
    ): Boolean = folders.any { it.isDirectory && walked(it, path, folders, exclusions) }

    /**
     * Whether [file] is a source that a walk of [folders] finds, without what [exclusions] leave out, so that discovery
     * reads it, as an open document.
     */
    fun includes(
        folders: List<File>,
        file: File,
        exclusions: Exclusions = Exclusions.NONE,
    ): Boolean = source(file, folders, exclusions) && folders.any { walked(it, file, folders, exclusions) }

    /**
     * Every file in the directories that a walk of the workspace [folders] enters, sources or not, without what
     * [exclusions] leave out: the files whose changes a client's watcher reports for the workspace, as a client without a
     * watcher finds them on disk. A symbolic link is left out, as a walk leaves it out of the sources.
     */
    fun files(
        folders: List<File>,
        exclusions: Exclusions = Exclusions.NONE,
    ): List<File> =
        folders
            .filter(File::isDirectory)
            .flatMap { folder ->
                folder
                    .walkTopDown()
                    .onEnter { !skipped(it, folders, exclusions) }
                    .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && !exclusions.excludes(it, folders) }
                    .toList()
            }.distinct()

    /** Whether [path] is in [folder], one of the workspace [folders], and a walk of it enters every directory above [path]. */
    private fun walked(
        folder: File,
        path: File,
        folders: List<File>,
        exclusions: Exclusions,
    ): Boolean =
        path.toPath().startsWith(folder.toPath()) &&
            generateSequence(path.parentFile) { it.parentFile }
                .takeWhile { it.toPath().startsWith(folder.toPath()) }
                .none { skipped(it, folders, exclusions) }

    /** Whether [file] is named as a source, and [exclusions] do not leave it out of the workspace [folders]. */
    private fun source(
        file: File,
        folders: List<File>,
        exclusions: Exclusions,
    ): Boolean = file.extension == "x" && !exclusions.excludes(file, folders)

    /**
     * Whether a walk of the workspace [folders] leaves out [directory], and all under it: a hidden directory, as `.git`,
     * `.gradle` and the state of editors and coding agents are, a build output, one that [exclusions] leave out, a
     * symbolic link, or a linked worktree ([worktree]). A workspace folder itself is always walked.
     */
    private fun skipped(
        directory: File,
        folders: List<File>,
        exclusions: Exclusions,
    ): Boolean =
        directory !in folders &&
            (
                directory.name.startsWith(".") ||
                    directory.name in outputs ||
                    exclusions.excludes(directory, folders) ||
                    Files.isSymbolicLink(directory.toPath()) ||
                    worktree(directory)
            )

    /**
     * Whether [directory] is a linked worktree, as `git worktree add` makes one: its `.git` is a file whose `gitdir:`
     * line names a directory in a repository's `worktrees`. It is another checkout of a repository, often the
     * workspace's own, which coding agents make many of, and declares each of its modules again. A submodule's `.git`
     * file names a directory in `modules`, and a nested repository's `.git` is a directory: discovery walks both.
     */
    private fun worktree(directory: File): Boolean {
        val git = directory.toPath().resolve(".git")
        if (!Files.isRegularFile(git, LinkOption.NOFOLLOW_LINKS)) return false
        val line =
            try {
                Files.newBufferedReader(git).use { it.readLine() }
            } catch (failure: IOException) {
                logger.debug("Source discovery cannot read {}, and walks {}: {}", git.toUri(), directory.toURI(), failure.toString())
                null
            }
        val gitdir = line?.takeIf { it.startsWith(GITDIR) }?.removePrefix(GITDIR)?.trim() ?: return false
        return try {
            Path
                .of(gitdir)
                .parent
                ?.fileName
                ?.toString() == "worktrees"
        } catch (_: InvalidPathException) {
            false
        }
    }

    fun scan(
        folders: List<File>,
        overlays: Map<String, String>,
        previous: Collection<XdkSourceModule>,
        replaceLibraries: Boolean = true,
        cancelled: () -> Boolean,
    ): List<XdkSourceModule> = Catalog().rescan(folders, overlays, cancelled = cancelled).modules(previous, folders, replaceLibraries)

    /**
     * [file]'s header, from its open buffer or its text on disk; null when the file cannot be read, as one deleted
     * after the walk found it. One file's failure costs only that file: the others of the same events or walk are
     * read still, where a failure that escaped would drop them all.
     */
    private fun read(
        file: File,
        buffers: Map<File, String>,
        previous: Header?,
        cancelled: () -> Boolean,
    ): Header? {
        val text =
            buffers[file] ?: try {
                XdkSources.read(file)
            } catch (failure: IOException) {
                logger.warn("Source discovery cannot read {}, which it leaves out: {}", file.toURI(), failure.toString())
                return null
            }
        return header(file, text, previous, cancelled)
    }

    /** [file]'s header; one that fails to parse is incomplete, and so keeps the module's name and imports it had. */
    private fun header(
        file: File,
        text: String,
        previous: Header?,
        cancelled: () -> Boolean,
    ): Header {
        checkCurrent(cancelled)
        if (previous?.text == text) return previous
        return try {
            parsedHeader(file, text, cancelled)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: RuntimeException) {
            // a superseded read stops by aborting its tokenization; the caller reads it again
            if (cancelled()) throw failure
            logger.warn("Source discovery cannot read the header of {}, which keeps what it had: {}", file.toURI(), failure.toString())
            Header(text, null, emptySet(), incomplete = true)
        }
    }

    private fun parsedHeader(
        file: File,
        text: String,
        cancelled: () -> Boolean,
    ): Header {
        val start = System.nanoTime()
        val heard = ErrorList()
        val errors = ErrorListener.cancellable(heard, cancelled)
        // a source without a token, as a file that an editor has just created is, stops the parser as it starts, as
        // the snapshot's own read of a root's name knows: it names no module
        val name =
            try {
                ExecutionTrace.api("Parser.parseModuleName", file.toURI().toString(), detail = true) {
                    Parser(Source(text, file.path), errors).parseModuleNameIgnoreEverythingElse()
                }
            } catch (_: CompilerException) {
                null
            }
        val tree =
            try {
                ExecutionTrace.api(
                    "Parser.parseSource(partial-discovery)",
                    file.toURI().toString(),
                    detail = true,
                ) {
                    Parser.forPartialAnalysis(Source(text, file.path), errors).parseSource()
                }
            } catch (_: CompilerException) {
                null
            }
        checkCurrent(cancelled)
        val imports =
            tree
                ?.let(::nodes)
                .orEmpty()
                .filterIsInstance<CompositionNode.Import>()
                .mapNotNull { (it.type as? NamedTypeExpression)?.name }
                .toSet()
        discovery.get()?.parsed(file, ExecutionTrace.elapsed(start))
        return Header(text, name, imports, tree == null || heard.hasSeriousErrors())
    }

    private fun checkCurrent(cancelled: () -> Boolean) {
        if (cancelled()) throw CancellationException()
    }

    private fun nodes(node: AstNode): List<AstNode> = listOf(node) + node.childNodes().flatMap(::nodes)
}
