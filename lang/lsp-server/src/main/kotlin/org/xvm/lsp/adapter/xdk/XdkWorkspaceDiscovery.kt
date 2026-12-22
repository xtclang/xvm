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
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.CancellationException

/** Parsed headers only: no compiler pools or ASTs survive discovery. */
internal object XdkWorkspaceDiscovery {
    private val logger: Logger = LoggerFactory.getLogger(XdkWorkspaceDiscovery::class.java)

    /** Build outputs and installed packages, which a walk leaves out beside the hidden directories ([skipped]). */
    private val excluded = setOf("build", "out", "node_modules")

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

        fun rescan(
            folders: List<File>,
            overlays: Map<String, String>,
            cancelled: () -> Boolean,
        ): Catalog =
            traced("walk") {
                val buffers = buffers(overlays)
                val sources =
                    folders
                        .flatMap { folder ->
                            checkCurrent(cancelled)
                            if (!folder.isDirectory) emptyList() else walk(folder, folders, cancelled)
                        }.toSet() + buffers.keys.filter { includes(folders, it) }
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
         * would find, without walking the workspace; open buffers keep their headers.
         */
        fun withEvents(
            folders: List<File>,
            paths: Collection<File>,
            overlays: Map<String, String>,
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
                            !reachable(folders, path) -> emptyList()
                            Files.isDirectory(path.toPath()) -> walk(path, folders, cancelled)
                            path.isFile && path.extension == "x" && !Files.isSymbolicLink(path.toPath()) -> listOf(path)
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

    /** The source files under [directory] that a walk of the workspace [folders] finds. */
    private fun walk(
        directory: File,
        folders: List<File>,
        cancelled: () -> Boolean,
    ): List<File> =
        directory
            .walkTopDown()
            .onEnter {
                checkCurrent(cancelled)
                !skipped(it, folders)
            }.filter {
                it.isFile &&
                    it.extension == "x" &&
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
    ): Boolean = folders.any { it.isDirectory && walked(it, path, folders) }

    /** Whether [file] is a source that a walk of [folders] finds, so that discovery reads it, as an open document. */
    fun includes(
        folders: List<File>,
        file: File,
    ): Boolean = file.extension == "x" && folders.any { walked(it, file, folders) }

    /** Whether [path] is in [folder], one of the workspace [folders], and a walk of it enters every directory above [path]. */
    private fun walked(
        folder: File,
        path: File,
        folders: List<File>,
    ): Boolean =
        path.toPath().startsWith(folder.toPath()) &&
            generateSequence(path.parentFile) { it.parentFile }
                .takeWhile { it.toPath().startsWith(folder.toPath()) }
                .none { skipped(it, folders) }

    /**
     * Whether a walk of the workspace [folders] leaves out [directory], and all under it: a hidden directory, as `.git`,
     * `.gradle` and the state of editors and coding agents are, a build output, a symbolic link, or a linked worktree
     * ([worktree]). A workspace folder itself is always walked.
     */
    private fun skipped(
        directory: File,
        folders: List<File>,
    ): Boolean =
        directory !in folders &&
            (
                directory.name.startsWith(".") ||
                    directory.name in excluded ||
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
    ): List<XdkSourceModule> = Catalog().rescan(folders, overlays, cancelled).modules(previous, folders, replaceLibraries)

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
