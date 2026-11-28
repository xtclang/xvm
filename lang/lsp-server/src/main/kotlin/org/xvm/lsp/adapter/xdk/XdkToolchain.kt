package org.xvm.lsp.adapter.xdk

import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.ServerProperties
import org.xvm.lsp.util.SessionLock
import org.xvm.lsp.util.UserTemporary
import org.xvm.runtime.debug.DebugProtocol
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.constantpool.IntegerEntry
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * A Gradle project's own XDK, with which the server builds, runs and debugs the project's modules out of process in its
 * own-XDK mode ([enabled]), instead of with the XDK it bundles: the `javatools.jar` and the module files of the XDK that
 * the build model names, read from where the model says it is, once they hold exactly what the model says, and copied
 * into a directory of this user's temporary root ([UserTemporary]), which the user's servers of that XDK share, and
 * which is checked again at each use ([located]). [key] says what it holds, and is the identity that an execution worker
 * started from it reports; [protocol] is the worker protocol of its javatools, which is the server's. [source] is where
 * it was read from: the XDK's distribution archive, or the directory where a Gradle build extracted a build tree's own
 * XDK; [files] is the SHA-256 of each of its files, by its path in its directory: `javatools.jar` and `lib/<module>`.
 */
@ConsistentCopyVisibility
data class XdkToolchain internal constructor(
    val version: String?,
    val key: String,
    val protocol: Int,
    val source: File,
    internal val files: Map<String, String>,
) {
    /**
     * The toolchain's directory in [temporary]'s root, as a worker or `xtc test` takes its files from it now: checked at
     * this use, and written again from [source] where it does not hold them, as after a cleaner of old files, or
     * refused, by an [IOException], where it cannot be made to.
     */
    internal fun located(temporary: UserTemporary = UserTemporary.current): Located = Located(place(this, temporary))

    /** A toolchain's directory, as [located] checked it: its [javatools] and its [libraries]. */
    internal data class Located(
        val directory: Path,
    ) {
        /** Its compiler and runtime. */
        val javatools: Path get() = directory.resolve(JAVATOOLS)

        /** The directory of its module files, `ecstasy.xtc` and the other core modules. */
        val libraries: Path get() = directory.resolve(LIBRARIES)
    }

    /** The toolchain as a run's output names it: `XDK 0.9.0`. */
    val described: String get() = version?.let { "XDK $it" } ?: "the project's XDK"

    override fun toString() = "$described@${key.take(SHOWN)}"

    /** What the own-XDK mode makes of a build model's XDK that is not the bundled one. */
    internal sealed interface Resolved {
        /** The bundled XDK after all, as a build tree's own XDK can be once what a Gradle build extracted is read. */
        data object Bundled : Resolved

        /** The XDK as the server builds and runs with it. */
        data class Own(
            val toolchain: XdkToolchain,
        ) : Resolved

        /**
         * Why the server cannot build with it, as the editors say it after the XDK; one that is not [lasting], as a
         * failure to read or write a file, is not kept, so that the next import tries again.
         */
        data class Unusable(
            val reason: String,
            val lasting: Boolean = true,
        ) : Resolved
    }

    companion object {
        /** The file of a toolchain's javatools in its [directory]. */
        internal const val JAVATOOLS = "javatools.jar"

        /** The directory of a toolchain's module files in its [directory]. */
        internal const val LIBRARIES = "lib"

        /** The class of a javatools whose constant `VERSION` is the worker protocol it speaks. */
        private const val PROTOCOL_CLASS = "org/xvm/runtime/debug/DebugProtocol.class"

        /** How much of a key the logs show, as of the bundled XDK's fingerprint. */
        private const val SHOWN = 12

        /** The prefix of each toolchain's directory in this user's temporary root. */
        private const val PREFIX = "xtc-lsp-toolchain-"

        /**
         * Whether the server builds, runs and debugs a module whose Gradle build has another XDK with that XDK, rather than
         * leave it to Gradle: `-Dxtc.lsp.ownXdk=true`, which the editors' setting gives the server; off by default.
         */
        internal val enabled: Boolean get() = System.getProperty(ServerProperties.OWN_XDK)?.toBooleanStrictOrNull() == true

        /**
         * What each distribution or build tree directory resolves to, by what it held when it was read: the resolution under
         * way, or done, while it is [current].
         */
        private val resolutions = ConcurrentHashMap<Any, CompletableFuture<Resolved>>()

        /**
         * This process's shared hold on the directory of each toolchain that it uses, by key, [SessionLock.beside] it,
         * which the references keep until it is let go; taken once for each directory, and again where its lock file
         * is gone, as a cleaner of old files deletes it.
         */
        private val shares = ConcurrentHashMap<String, Shared>()

        /**
         * How many projects and workers use each toolchain, by key ([hold]): the directory of one that none uses any more
         * is let go, which a later server may then delete. Guarded by itself.
         */
        private val uses = HashMap<String, Int>()

        /** Where toolchains are read and copied: off the threads that ask, as LSP4J's message reader asks as it applies a model. */
        private val reading = Executor { Thread.ofVirtual().name("xtc-toolchain-read").start(it) }

        /** How long making a toolchain's directory waits for another process that holds the lock of their kind. */
        private val LOCK_LIMIT: Duration = Duration.ofMinutes(2)

        private val logger = LoggerFactory.getLogger(XdkToolchain::class.java)

        /**
         * The key of a toolchain whose module files have the SHA-256 [modules] and whose javatools has the revision
         * [javatools]: what the build model says of an XDK, and what a worker started from it computes from its files.
         */
        internal fun key(
            modules: Collection<String>,
            javatools: String,
        ): String = sha256(("javatools=$javatools\n" + modules.sorted().joinToString("") { "$it\n" }).toByteArray())

        /** The key of the toolchain whose module files are in [libraries] and whose javatools is [jar], read from the files. */
        internal fun keyOf(
            libraries: File,
            jar: File,
        ): String = key(moduleFiles(libraries).map { sha256(it.readBytes()) }, javatoolsRevision(jar.readBytes()))

        /** The toolchain of [xdk], as [resolution] has it, waiting for it. */
        internal fun resolve(xdk: XdkBuildModel.Xdk): Resolved = resolution(xdk).join()

        /**
         * The toolchain of [xdk], which is not the bundled XDK, or why there is none, once it is read, which happens off the
         * calling thread: for one read from a distribution, the archive's files once they hold what the model says; for
         * one that a project of the build tree makes, what a Gradle build of the project extracted into its libraries
         * directory, which can be the bundled XDK; for any other, why the model cannot say what it holds. A javatools must
         * speak the server's worker protocol. What an archive or a directory resolves to is kept while it holds what it
         * did and is [current]; a resolution of it already under way or done is the one answered.
         */
        internal fun resolution(xdk: XdkBuildModel.Xdk): CompletableFuture<Resolved> =
            when {
                xdk.problem != null -> CompletableFuture.completedFuture(Resolved.Unusable(xdk.problem))

                xdk.project != null -> fromBuildTree(xdk.version, xdk.libraries)

                xdk.modules == null -> CompletableFuture.completedFuture(Resolved.Unusable("the Gradle model does not say what it holds"))

                xdk.javatools == null ->
                    CompletableFuture.completedFuture(Resolved.Unusable("the Gradle model does not say what its javatools is"))

                xdk.distribution == null ->
                    CompletableFuture.completedFuture(
                        Resolved.Unusable("the Gradle model names no distribution of it, as an XTC plugin older than the server's"),
                    )

                else -> {
                    val archive = xdk.distribution
                    memo(listOf(archive.path, archive.length(), archive.lastModified(), xdk.modules.sorted(), xdk.javatools)) {
                        fromArchive(xdk.version, archive, xdk.modules, xdk.javatools)
                    }
                }
            }

        /** The toolchain of a build tree's XDK, what a Gradle build of the project extracted into [directory], if any. */
        private fun fromBuildTree(
            version: String?,
            directory: File?,
        ): CompletableFuture<Resolved> {
            val jar = directory?.let { File(it, JAVATOOLS) }?.takeIf(File::isFile)
            return if (directory == null || jar == null) {
                CompletableFuture.completedFuture(
                    Resolved.Unusable("no Gradle build of the project has extracted it into ${directory ?: "its libraries directory"} yet"),
                )
            } else {
                val read = listOf(jar) + moduleFiles(directory)
                memo(read.map { Triple(it.path, it.length(), it.lastModified()) }) { fromDirectory(version, directory, jar) }
            }
        }

        /**
         * The resolution of what [key] names, which [read] makes off the calling thread: the one under way or done, while it
         * is [current], else a new one, which is kept only if it is current once done.
         */
        private fun memo(
            key: Any,
            read: () -> Resolved,
        ): CompletableFuture<Resolved> {
            resolutions[key]?.takeIf { it.isDone && !current(it.join()) }?.let { resolutions.remove(key, it) }
            var made: CompletableFuture<Resolved>? = null
            val resolution = resolutions.computeIfAbsent(key) { CompletableFuture<Resolved>().also { made = it } }
            made?.let { future ->
                reading.execute {
                    val resolved =
                        runCatching(read).getOrElse { Resolved.Unusable("it could not be read (${it.message ?: it})", lasting = false) }
                    if (!current(resolved)) resolutions.remove(key, future)
                    future.complete(resolved)
                }
            }
            return resolution
        }

        /**
         * Whether [resolved] still holds: a reason that is [Resolved.Unusable.lasting], or a toolchain, whose directory each
         * use checks again ([located]).
         */
        private fun current(resolved: Resolved): Boolean = (resolved as? Resolved.Unusable)?.lasting ?: true

        /**
         * Has projects and workers use [toolchains] ([release]); each project of a model and each worker holds its
         * toolchain, so that its directory stays while any uses it.
         */
        internal fun hold(toolchains: Collection<XdkToolchain>) =
            synchronized(uses) { toolchains.forEach { uses.merge(it.key, 1, Int::plus) } }

        /** No longer uses [toolchains]: the directory of one that none uses any more is let go. */
        internal fun release(toolchains: Collection<XdkToolchain>) =
            synchronized(uses) {
                toolchains.forEach { toolchain ->
                    val left = (uses[toolchain.key] ?: return@forEach) - 1
                    if (left > 0) {
                        uses[toolchain.key] = left
                    } else {
                        uses.remove(toolchain.key)
                        letGo(toolchain.key)
                    }
                }
            }

        /**
         * Gives up the hold on the directory of [toolchain], whose files were not what its key says, as a worker started from
         * them found: the next use checks them again, and writes them again from the toolchain's source.
         */
        internal fun forget(toolchain: XdkToolchain) {
            logger.warn("toolchain: {} did not hold what its key says, and is checked again at its next use", toolchain)
            letGo(toolchain.key)
        }

        /** Gives up this process's hold on the directory of the toolchain [key], if it has one. */
        private fun letGo(key: String) {
            shares.remove(key)?.let { SessionLock.unshare(SessionLock.beside(it.directory), it.lock) }
        }

        /** The toolchain of the distribution [archive], whose module files should have the SHA-256 [modules] and javatools the revision [javatools]. */
        private fun fromArchive(
            version: String?,
            archive: File,
            modules: List<String>,
            javatools: String,
        ): Resolved =
            try {
                val (files, jar) = read(archive)
                when {
                    jar == null -> Resolved.Unusable("its distribution $archive has no $JAVATOOLS")

                    files.values.map(::sha256).sorted() != modules.sorted() || javatoolsRevision(jar) != javatools ->
                        Resolved.Unusable("its distribution $archive no longer holds what the Gradle model says; import the build again")

                    else -> own(version, files, jar, archive)
                }
            } catch (failure: IOException) {
                Resolved.Unusable("its distribution $archive cannot be read (${failure.message})", lasting = false)
            } catch (failure: IllegalArgumentException) {
                Resolved.Unusable("its distribution $archive ${failure.message}")
            }

        /** The toolchain of a build tree's XDK that a Gradle build extracted into [directory], with its javatools [jar]. */
        private fun fromDirectory(
            version: String?,
            directory: File,
            jar: File,
        ): Resolved =
            try {
                val files = moduleFiles(directory).associate { it.name to it.readBytes() }
                val javatools = jar.readBytes()
                if (XdkLibraries.bundles(files.values.map(::sha256), javatoolsRevision(javatools))) {
                    Resolved.Bundled
                } else {
                    own(version, files, javatools, directory)
                }
            } catch (failure: IOException) {
                Resolved.Unusable("what a Gradle build extracted into $directory cannot be read (${failure.message})", lasting = false)
            }

        /** The toolchain of the module files [files], by file name, and the javatools [jar], read from [source]. */
        private fun own(
            version: String?,
            files: Map<String, ByteArray>,
            jar: ByteArray,
            source: File,
        ): Resolved {
            val protocol = protocolOf(jar)
            val key = key(files.values.map(::sha256), javatoolsRevision(jar))
            val contents = contents(files, jar)
            return when {
                protocol == null -> Resolved.Unusable("its javatools speaks no worker protocol")

                protocol != DebugProtocol.VERSION ->
                    Resolved.Unusable("its javatools speaks worker protocol $protocol, not the server's ${DebugProtocol.VERSION}")

                else ->
                    try {
                        val toolchain = XdkToolchain(version, key, protocol, source, contents.mapValues { (_, bytes) -> sha256(bytes) })
                        ensure(UserTemporary.current, toolchain) { contents }
                        Resolved.Own(toolchain)
                    } catch (failure: IOException) {
                        Resolved.Unusable(
                            "its files could not be copied to this user's temporary root (${failure.message})",
                            lasting = false,
                        )
                    } catch (failure: IllegalStateException) {
                        Resolved.Unusable(
                            "its files could not be copied to this user's temporary root (${failure.message})",
                            lasting = false,
                        )
                    }
            }
        }

        /** A toolchain's files, by their paths in its directory, of its module [files], by file name, and its javatools [jar]. */
        private fun contents(
            files: Map<String, ByteArray>,
            jar: ByteArray,
        ): Map<String, ByteArray> = files.mapKeys { (name, _) -> "$LIBRARIES/$name" } + (JAVATOOLS to jar)

        /**
         * The module files of the distribution [archive], by file name, wherever in it they are, and its javatools;
         * two module files of one name, or a name that a file system could take for a path, as `a\..\x.xtc` on
         * Windows, make it one the server does not take.
         */
        private fun read(archive: File): Pair<Map<String, ByteArray>, ByteArray?> =
            ZipFile(archive).use { zip ->
                val files = linkedMapOf<String, ByteArray>()
                var jar: ByteArray? = null
                zip.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
                    val name = entry.name.substringAfterLast('/')
                    if (name.endsWith(".xtc") || name == JAVATOOLS) {
                        require(
                            '\\' !in name && ':' !in name && !name.startsWith("."),
                        ) { "holds a file named ${entry.name}, which the server does not take" }
                    }
                    when {
                        name.endsWith(".xtc") -> {
                            require(files.put(name, zip.getInputStream(entry).use { it.readBytes() }) == null) {
                                "holds two module files named $name"
                            }
                        }

                        name == JAVATOOLS -> jar = zip.getInputStream(entry).use { it.readBytes() }
                    }
                }
                files to jar
            }

        /**
         * The worker protocol that the javatools [jar] speaks, the constant `VERSION` of its `DebugProtocol`, read from the
         * class file without loading it; null for a javatools without one, as every one released before it.
         */
        internal fun protocolOf(jar: ByteArray): Int? {
            val bytes =
                ZipInputStream(ByteArrayInputStream(jar)).use { zip ->
                    generateSequence { zip.nextEntry }.firstOrNull { it.name == PROTOCOL_CLASS }?.let { zip.readAllBytes() }
                } ?: return null
            return try {
                ClassFile
                    .of()
                    .parse(bytes)
                    .fields()
                    .firstOrNull { it.fieldName().equalsString("VERSION") }
                    ?.findAttribute(Attributes.constantValue())
                    ?.orElse(null)
                    ?.constant()
                    .let { it as? IntegerEntry }
                    ?.intValue()
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        /**
         * The revision of the javatools jar whose bytes are [jar], as the XTC plugin's export gives it and the server's build
         * records the bundled one's: the SHA-256 of a line `<name>=<SHA-256>` for each file in it, in name order, with
         * `build-info.properties` taken without its blank and `git.` lines, which change with every commit.
         */
        internal fun javatoolsRevision(jar: ByteArray): String {
            val revisions = sortedMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(jar)).use { zip ->
                generateSequence { zip.nextEntry }.filterNot { it.isDirectory }.forEach { entry ->
                    val bytes = zip.readAllBytes()
                    revisions[entry.name] = sha256(if (entry.name == "build-info.properties") withoutGit(bytes) else bytes)
                }
            }
            return sha256(revisions.entries.joinToString("") { (name, revision) -> "$name=$revision\n" }.toByteArray())
        }

        private fun withoutGit(properties: ByteArray): ByteArray =
            String(properties, Charsets.ISO_8859_1)
                .lines()
                .filter { it.isNotBlank() && !it.startsWith("git.") }
                .joinToString("\n")
                .toByteArray(Charsets.ISO_8859_1)

        /** The module files in [directory], in name order. */
        private fun moduleFiles(directory: File): List<File> =
            directory
                .listFiles()
                .orEmpty()
                .filter { it.isFile && it.extension == "xtc" }
                .sortedBy { it.name }

        /** [toolchain]'s directory in [temporary]'s root, as [located] has it, its files read again from its source where it needs them. */
        private fun place(
            toolchain: XdkToolchain,
            temporary: UserTemporary,
        ): Path = ensure(temporary, toolchain) { reread(toolchain) }

        /**
         * [toolchain]'s directory in [temporary]'s root, whose root is taken once for the call, with the toolchain's files
         * and nothing else, each a file, not a link, of its SHA-256 ([holds]); otherwise written again, from the files
         * that [contents] gives, staged beside it and moved in, and refused, by an [IOException], where it cannot be made
         * to hold them, as where another user owns it. This process shares a hold on it while a project or a worker uses
         * it ([hold]), as on the bundled libraries' directory ([XdkLibraries.bundled]), and a server that makes one deletes
         * those of other toolchains that no process holds. Another server's hold of the lock of their kind is waited for
         * at most [LOCK_LIMIT].
         */
        private fun ensure(
            temporary: UserTemporary,
            toolchain: XdkToolchain,
            contents: () -> Map<String, ByteArray>,
        ): Path {
            val root = temporary.root()
            val dir = root.resolve("$PREFIX${toolchain.key.take(16)}")
            val waited = { time: Duration ->
                logger.info("toolchain: waiting for another server to make or delete a toolchain, for {} s", time.toSeconds())
            }
            return SessionLock.guard(root.resolve(".${PREFIX}lock"), LOCK_LIMIT, waited) { guarded ->
                if (!holds(dir, toolchain.files)) {
                    val files = contents()
                    val staging = Files.createTempDirectory(root, "${dir.fileName}.")
                    files.forEach { (path, bytes) -> temporary.write(staging.resolve(path), bytes) }
                    // one left with other files, as by a server that was killed while it wrote it, or one whose files changed
                    if (!holds(dir, toolchain.files)) temporary.delete(dir)
                    try {
                        Files.move(staging, dir)
                    } catch (_: IOException) {
                        temporary.delete(staging)
                    }
                }
                if (!holds(dir, toolchain.files)) throw IOException("$dir cannot be made to hold $toolchain")
                share(toolchain.key, dir)
                if (guarded) {
                    SessionLock.unheld(dir, "$PREFIX*").forEach {
                        temporary.delete(it)
                        temporary.delete(SessionLock.beside(it))
                    }
                }
                dir
            }
        }

        /**
         * Takes this process's shared hold on [dir], the directory of the toolchain [key], unless it holds it already and its
         * lock file is there: a hold taken twice in one JVM fails, and one on a lock file that is gone holds nothing.
         */
        private fun share(
            key: String,
            dir: Path,
        ) {
            val lock = SessionLock.beside(dir)
            val shared = shares[key]
            if (shared != null && shared.directory == dir && Files.isRegularFile(lock, NOFOLLOW_LINKS)) return
            letGo(key)
            SessionLock.share(lock)?.let { shares[key] = Shared(dir, it) }
        }

        /** [toolchain]'s files, read again from its source, once they are still those of its key. */
        private fun reread(toolchain: XdkToolchain): Map<String, ByteArray> {
            val source = toolchain.source
            val contents =
                if (source.isDirectory) {
                    contents(moduleFiles(source).associate { it.name to it.readBytes() }, File(source, JAVATOOLS).readBytes())
                } else {
                    read(source).let { (files, jar) -> contents(files, jar ?: ByteArray(0)) }
                }
            if (contents.mapValues { (_, bytes) -> sha256(bytes) } != toolchain.files) {
                throw IOException("$source no longer holds $toolchain; import the build again")
            }
            return contents
        }

        /**
         * Whether [dir] is a directory with the files whose SHA-256 [files] has, by their paths in it, and nothing else,
         * each a file, not a link, and its folder a directory, not a link.
         */
        private fun holds(
            dir: Path,
            files: Map<String, String>,
        ): Boolean {
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false
            val libraries = dir.resolve(LIBRARIES)
            val entries =
                Files
                    .list(dir)
                    .use { it.toList() }
                    .map { it.fileName.toString() }
                    .toSet()
            return entries == setOf(JAVATOOLS, LIBRARIES) &&
                Files.isDirectory(libraries, NOFOLLOW_LINKS) &&
                Files
                    .list(libraries)
                    .use { it.toList() }
                    .map { "$LIBRARIES/${it.fileName}" }
                    .toSet() + JAVATOOLS == files.keys &&
                files.all { (path, revision) ->
                    val file = dir.resolve(path)
                    Files.isRegularFile(file, NOFOLLOW_LINKS) && sha256(Files.readAllBytes(file)) == revision
                }
        }

        private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    /** A toolchain's directory, and this process's shared hold on it, which the reference keeps until it is let go. */
    private class Shared(
        val directory: Path,
        val lock: FileLock,
    )
}
