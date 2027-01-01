package org.xvm.lsp.adapter.xdk

import org.xvm.asm.ErrorListener
import org.xvm.compiler.CompilerException
import org.xvm.compiler.Parser
import org.xvm.compiler.Source
import org.xvm.lsp.util.ExecutionTrace
import org.xvm.tool.ModuleInfo
import org.xvm.tool.ResourceDir
import org.xvm.util.Handy
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.UncheckedIOException
import java.net.URI
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.Map.copyOf as immutableMap

/** One module's immutable text and membership, with editor overlays taking precedence over disk. */
internal class XdkSources
    private constructor(
        private val root: File,
        text: Map<File, String>,
        directories: Set<File>,
        private val aliases: Map<File, String>,
        private val resources: XdkResources,
        private val configuredResourceRoots: List<File>?,
        resourceMoves: XdkResourceMoves? = null,
    ) : ModuleInfo(root, moduleName(root, text.getValue(root))) {
        // in path order, as the module's documents are listed and published: a Map.copyOf's order changes with each JVM,
        // and a directory walk's with each file system
        private val text: Map<File, String> =
            Collections.unmodifiableMap(text.entries.sortedBy { it.key.path }.associateTo(LinkedHashMap()) { it.toPair() })
        private val resourceDirectory = resourceMoves?.directory(resources) ?: resources.directory()

        /** Cache identity contains only immutable input values, never a parsed ModuleInfo tree. */
        val inputs =
            Inputs(
                this.text,
                Collections.unmodifiableSet(directories.sortedBy { it.path }.toCollection(LinkedHashSet())),
                immutableMap(aliases),
                resources,
            )

        /** Captured source text, directories, aliases and resources that identify one compilation input set. */
        data class Inputs(
            val text: Map<File, String>,
            val directories: Set<File>,
            val aliases: Map<File, String>,
            val resources: XdkResources,
        ) {
            /**
             * These inputs without the URIs that editors have their open files by, which a compile does not read: they
             * only spell the URIs of what it reports. A file that opens with its own text keeps what it keys, a project
             * query's compile of its module, whose reports a client takes by either spelling.
             */
            fun unaliased(): Inputs = if (aliases.isEmpty()) this else copy(aliases = emptyMap())

            companion object {
                /** What a capture read of a module whose root it did not find: nothing, which the root's creation changes. */
                val NONE = Inputs(emptyMap(), emptySet(), emptyMap(), XdkResources.NONE)
            }
        }

        private val entries: Map<File, List<SourceEntry>> =
            buildMap<File, MutableMap<File, SourceEntry>> {
                val boundary = File(root.parentFile, root.nameWithoutExtension)
                for (directory in directories) {
                    val _ = getOrPut(directory) { linkedMapOf() }
                    if (directory != boundary) {
                        getOrPut(directory.parentFile) { linkedMapOf() }[directory] =
                            SourceEntry(directory, true)
                    }
                }
                for (file in text.keys.filter { it != root }) {
                    getOrPut(file.parentFile) { linkedMapOf() }[file] = SourceEntry(file, false)
                    generateSequence(file.parentFile) { it.parentFile }
                        .takeWhile { it != boundary }
                        .forEach { directory -> getOrPut(directory.parentFile) { linkedMapOf() }[directory] = SourceEntry(directory, true) }
                }
            }.mapValues { (_, files) ->
                // as the compiler lists a directory: the order of the files is that of their contents in the module
                files.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.file().name })
            }

        val sourceUris: Map<String, String> = this.text.keys.associate { it.path to uri(it) }

        val documentUris: Set<String> = this.text.keys.mapTo(linkedSetOf(), ::uri)

        fun uri(file: File): String = aliases[file] ?: file.toURI().toString()

        /** ModuleInfo memoizes parsed trees. Keep graph captures free of compiler-owned state. */
        fun freshCompilationInput(): XdkSources = replay(root, inputs, text.mapKeys { it.key.path })

        fun resourcesCurrent(cancelled: () -> Boolean): Boolean =
            resources == XdkResources.capture(root, configuredResourceRoots, text.values, cancelled)

        override fun getResourceDir(): ResourceDir = resourceDirectory

        override fun getSourceFile(): File = root

        override fun getSourceDir(): File = root.parentFile

        override fun isSourceTree(): Boolean = entries.isNotEmpty()

        override fun sourceEntries(directory: File): List<SourceEntry> = entries[directory].orEmpty()

        override fun readSource(file: File): CharArray =
            text[file]?.toCharArray()
                ?: throw IOException("Source is absent from this compilation snapshot: $file")

        /** Unsaved editor text paired with its document URI for source snapshot construction. */
        private data class Overlay(
            val uri: String,
            val text: String,
        )

        companion object {
            /** Module names by their root's text, which each capture of an unchanged root reuses. */
            private val moduleNames = XdkTextMemo<String>()

            private fun moduleName(
                root: File,
                text: String,
            ): String =
                moduleNames.of(text, root.nameWithoutExtension) {
                    ExecutionTrace.api("Parser.parseModuleName(snapshot)", root.path) {
                        declaredModule(text, root.path) ?: root.nameWithoutExtension
                    }
                }

            /** The name of the module that [text], the source called [path], declares, or null when it declares none. */
            fun declaredModule(
                text: String,
                path: String,
            ): String? =
                try {
                    Parser(Source(text, path), ErrorListener.silent(ErrorListener.Silence.DISCARD)).parseModuleNameIgnoreEverythingElse()
                } catch (_: CompilerException) {
                    null
                }

            /** Replay captured source text; resources use the captured paths without filesystem writes. */
            fun replay(
                root: File,
                inputs: Inputs,
                text: Map<String, String>,
                moves: Map<String, String> = emptyMap(),
                resourceMoves: XdkResourceMoves? = null,
                members: Collection<Inputs> = listOf(inputs),
            ): XdkSources =
                XdkSources(
                    File(moves[root.path] ?: root.path),
                    members
                        .flatMap { it.text.entries }
                        .filter { (file, _) ->
                            val target = File(moves[file.path] ?: file.path)
                            val targetRoot = File(moves[root.path] ?: root.path)
                            target == targetRoot ||
                                target.toPath().startsWith(File(targetRoot.parentFile, targetRoot.nameWithoutExtension).toPath())
                        }.associate { (file, original) ->
                            val path = moves[file.path] ?: file.path
                            File(path) to (text[path] ?: original)
                        },
                    members.flatMap { it.directories }.map { File(moves[it.path] ?: it.path) }.filterTo(linkedSetOf()) {
                        val targetRoot = File(moves[root.path] ?: root.path)
                        it.toPath().startsWith(File(targetRoot.parentFile, targetRoot.nameWithoutExtension).toPath())
                    },
                    inputs.aliases.filterKeys { it.path !in moves },
                    inputs.resources,
                    inputs.resources.roots,
                    resourceMoves,
                )

            /** Convert an actual indexed Source name, never an unresolved import spelling. */
            fun sourceUri(name: String): String? =
                runCatching { URI(name).takeIf { it.isAbsolute }?.toString() }.getOrNull()
                    ?: file(name)?.toURI()?.toString()

            /**
             * The text of the source [file] on the disk as the compiler reads one (Handy.readFileChars): without a byte
             * order mark, which an editor's document of it does not have either, in the encoding that the mark names, or
             * else the platform's, UTF-8 since Java 18. With the mark, U+FEFF would start its text, which is no token,
             * and count in its first line's columns.
             */
            fun read(file: File): String = String(Handy.readFileChars(file))

            /**
             * The text of [file], or null for a member file of [root] that went after [sourceFiles] listed it as a
             * regular file, such as one that a move took away: like an entry that goes during the walk, it is no
             * source. The watcher's change of it comes after the capture, even when the file is back by then.
             */
            private fun readUnlessGone(
                file: File,
                root: File,
            ): String? =
                try {
                    read(file)
                } catch (failure: IOException) {
                    val gone = failure is FileNotFoundException || failure is NoSuchFileException
                    if (file == root || !gone) throw failure
                    null
                }

            /** Canonical paths join editor URIs, compiler source names and filesystem notifications. */
            fun file(name: String): File? =
                runCatching {
                    val uri = URI(name)
                    when (uri.scheme) {
                        "file" -> File(uri).canonicalFile
                        null if File(name).isAbsolute -> File(name).canonicalFile
                        else -> null
                    }
                }.getOrNull()

            /** The text of each of the open [documents] that has a file, by its file. */
            fun texts(documents: Map<String, String>): Map<File, String> =
                documents.mapNotNull { (uri, text) -> file(uri)?.let { it to text } }.toMap()

            fun moduleRoot(
                uri: String,
                overlays: Map<String, String>,
            ): File? = file(uri)?.let { moduleRoot(it, overlays.keys.mapNotNull(::file).toSet()) }

            /** Reuse canonical overlay paths within one operation, never across filesystem changes. */
            fun moduleRoot(
                file: File,
                openFiles: Set<File>,
            ): File =
                generateSequence(file.parentFile) { it.parentFile }
                    .takeWhile { it.parentFile != null }
                    .map { directory -> File(directory.parentFile, directory.name + ".x") }
                    .lastOrNull { it.isFile || it in openFiles } ?: file

            /**
             * The source files of the module [root] and the folders of its members, as [capture] reads them: the root, each
             * regular `.x` file and each folder under its member folder by its canonical path while that stays in the
             * folder, and each of [buffers], the open documents' files, that is in it, whether its file is there or not.
             * Runs on the compiler worker, and for a workspace pull's check of what an analysis read
             * ([XdkFileChanges.changedSources]).
             */
            fun sourceFiles(
                root: File,
                buffers: Collection<File>,
                cancelled: () -> Boolean,
            ): Pair<Set<File>, Set<File>> {
                val directory = File(root.parentFile, root.nameWithoutExtension).toPath()
                val files = linkedSetOf(root)
                val directories = linkedSetOf<File>()
                if (Files.isDirectory(directory)) {
                    Files.walkFileTree(
                        directory,
                        object : SimpleFileVisitor<Path>() {
                            override fun preVisitDirectory(
                                dir: Path,
                                attrs: BasicFileAttributes,
                            ): FileVisitResult = visit(dir)

                            override fun visitFile(
                                file: Path,
                                attrs: BasicFileAttributes,
                            ): FileVisitResult = visit(file)

                            override fun visitFileFailed(
                                file: Path,
                                exc: IOException,
                            ): FileVisitResult = gone(exc)

                            override fun postVisitDirectory(
                                dir: Path,
                                exc: IOException?,
                            ): FileVisitResult = exc?.let(::gone) ?: FileVisitResult.CONTINUE

                            private fun visit(path: Path): FileVisitResult {
                                if (cancelled()) throw CancellationException()
                                val file = path.toFile().canonicalFile
                                when {
                                    !file.toPath().startsWith(directory) -> Unit
                                    Files.isDirectory(path) -> directories += file
                                    Files.isRegularFile(path) && file.extension == "x" -> files += file
                                }
                                return FileVisitResult.CONTINUE
                            }

                            // an entry that went after its folder was listed, such as the backup file of an editor's
                            // save, is no source; the watcher's change of it comes after the walk
                            private fun gone(failure: IOException): FileVisitResult =
                                when (failure) {
                                    is NoSuchFileException -> FileVisitResult.CONTINUE
                                    else -> throw UncheckedIOException(failure)
                                }
                        },
                    )
                }
                files += buffers.filter { it.toPath().startsWith(directory) }
                return files to directories
            }

            /** Runs on the compiler worker. No source or temporary file is written by an overlay. */
            fun capture(
                root: File,
                overlays: Map<String, String>,
                resourceRoots: List<File>? = null,
                cancelled: () -> Boolean,
            ): XdkSources {
                val buffers =
                    overlays.entries
                        .mapNotNull { (uri, text) -> file(uri)?.let { it to Overlay(uri, text) } }
                        .toMap()
                val (files, directories) = sourceFiles(root, buffers.keys, cancelled)
                val text =
                    files
                        .mapNotNull { file ->
                            if (cancelled()) throw CancellationException()
                            (buffers[file]?.text ?: readUnlessGone(file, root))?.let { file to it }
                        }.toMap()
                return XdkSources(
                    root,
                    text,
                    directories,
                    buffers.filterKeys { it in files }.mapValues { it.value.uri },
                    XdkResources.capture(root, resourceRoots, text.values, cancelled),
                    resourceRoots,
                )
            }
        }
    }
