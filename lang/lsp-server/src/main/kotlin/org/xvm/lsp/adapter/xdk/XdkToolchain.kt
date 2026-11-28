package org.xvm.lsp.adapter.xdk

import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.ServerProperties
import org.xvm.lsp.util.SessionLock
import org.xvm.runtime.debug.DebugProtocol
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.constantpool.IntegerEntry
import java.nio.channels.FileLock
import java.nio.file.Files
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
 * the build model names, copied from where the model says it is into a [directory] of the temporary directory, which
 * the servers of that XDK share, once they hold exactly what the model says. [key] says what it holds, and is the
 * identity that an execution worker started from it reports; [protocol] is the worker protocol of its javatools, which
 * is the server's. [source] is where it was copied from: the XDK's distribution archive, or the directory where a Gradle
 * build extracted a build tree's own XDK.
 */
@ConsistentCopyVisibility
data class XdkToolchain internal constructor(
    val version: String?,
    val key: String,
    val directory: File,
    val protocol: Int,
    val source: File,
) {
    /** Its compiler and runtime. */
    val javatools: File get() = File(directory, JAVATOOLS)

    /** The directory of its module files, `ecstasy.xtc` and the other core modules. */
    val libraries: File get() = File(directory, LIBRARIES)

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

        /** The prefix of each toolchain's directory in the temporary directory. */
        private const val PREFIX = "xtc-lsp-toolchain-"

        /** The file that marks a toolchain's directory complete, which holds its key. */
        private const val COMPLETE = ".complete"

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

        /** The toolchains' directories that this process holds, by key, with its shared hold on each. */
        private val held = ConcurrentHashMap<String, Shared>()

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
         * Whether [resolved] still holds: a reason that is [Resolved.Unusable.lasting], or a toolchain whose directory this
         * process holds, and whose files are there, as a cleaner of the temporary directory can have deleted them.
         */
        private fun current(resolved: Resolved): Boolean =
            when (resolved) {
                Resolved.Bundled -> true

                is Resolved.Unusable -> resolved.lasting

                is Resolved.Own -> {
                    val toolchain = resolved.toolchain
                    held[toolchain.key]?.directory == toolchain.directory &&
                        File(toolchain.directory, COMPLETE).let { it.isFile && it.readText() == toolchain.key } &&
                        toolchain.javatools.isFile
                }
            }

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
         * Forgets [toolchain], whose files are not what its key says, as a worker started from them found: the next
         * resolution of its XDK makes its directory again.
         */
        internal fun forget(toolchain: XdkToolchain) {
            logger.warn("toolchain: {} does not hold what its key says, and is read again by the next import", toolchain)
            letGo(toolchain.key)
            resolutions.entries.removeIf { (_, resolution) ->
                resolution.isDone && (resolution.join() as? Resolved.Own)?.toolchain?.key == toolchain.key
            }
        }

        /** Gives up this process's hold on the directory of the toolchain [key], if it has one. */
        private fun letGo(key: String) {
            held.remove(key)?.let { SessionLock.unshare(SessionLock.beside(it.directory.toPath()), it.lock) }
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

        /** The toolchain of the module files [files], by file name, and the javatools [jar], copied from [source]. */
        private fun own(
            version: String?,
            files: Map<String, ByteArray>,
            jar: ByteArray,
            source: File,
        ): Resolved {
            val protocol = protocolOf(jar)
            val key = key(files.values.map(::sha256), javatoolsRevision(jar))
            return when {
                protocol == null -> Resolved.Unusable("its javatools speaks no worker protocol")

                protocol != DebugProtocol.VERSION ->
                    Resolved.Unusable("its javatools speaks worker protocol $protocol, not the server's ${DebugProtocol.VERSION}")

                else ->
                    try {
                        Resolved.Own(XdkToolchain(version, key, directory(key, files, jar), protocol, source))
                    } catch (failure: IOException) {
                        Resolved.Unusable("its files could not be copied to the temporary directory (${failure.message})", lasting = false)
                    }
            }
        }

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

        /**
         * The directory of the toolchain [key], with the module [files] under [LIBRARIES] and the javatools [jar]: written
         * once for the key, under the temporary directory, and complete once its [COMPLETE] file names the key; one that
         * is there already is taken only where its files are, byte for byte, those of the toolchain, and written again
         * otherwise. This process shares a hold on it while a project or a worker uses it ([hold]), as on the bundled
         * libraries' directory ([XdkLibraries.directory]), and making one deletes those of other toolchains that no
         * process holds. Another server's hold of the lock of their kind is waited for at most [LOCK_LIMIT].
         */
        private fun directory(
            key: String,
            files: Map<String, ByteArray>,
            jar: ByteArray,
        ): File {
            held[key]?.takeIf { holds(it.directory, key, files, jar) }?.let { return it.directory }
            letGo(key)
            val temporary = Path.of(System.getProperty("java.io.tmpdir"))
            val dir = temporary.resolve("$PREFIX${key.take(16)}").toFile()
            val waited = { time: Duration ->
                logger.info("toolchain: waiting for another server to make or delete a toolchain, for {} s", time.toSeconds())
            }
            return SessionLock.guard(temporary.resolve(".${PREFIX}lock"), LOCK_LIMIT, waited) { guarded ->
                // another thread of this process may have made it, and holds it, meanwhile
                held[key]?.takeIf { holds(it.directory, key, files, jar) }?.let { return@guard it.directory }
                if (!holds(dir, key, files, jar)) {
                    val staging = Files.createTempDirectory(temporary, "${dir.name}.").toFile()
                    File(staging, LIBRARIES).mkdirs()
                    files.forEach { (name, bytes) -> File(File(staging, LIBRARIES), name).writeBytes(bytes) }
                    File(staging, JAVATOOLS).writeBytes(jar)
                    File(staging, COMPLETE).writeText(key)
                    // one left incomplete, as by a server that was killed while it wrote it, or one whose files changed
                    dir.deleteRecursively()
                    if (!staging.renameTo(dir)) {
                        staging.deleteRecursively()
                        throw IOException("$dir could not be written")
                    }
                }
                val lock = SessionLock.share(SessionLock.beside(dir.toPath()))
                if (guarded) {
                    SessionLock.unheld(dir.toPath(), "$PREFIX*").forEach {
                        it.toFile().deleteRecursively()
                        Files.deleteIfExists(SessionLock.beside(it))
                    }
                }
                Shared(dir, lock).also { held[key] = it }.directory
            }
        }

        /** Whether [dir] holds the toolchain [key], its module [files] and its javatools [jar], byte for byte. */
        private fun holds(
            dir: File,
            key: String,
            files: Map<String, ByteArray>,
            jar: ByteArray,
        ): Boolean {
            val libraries = File(dir, LIBRARIES)
            return File(dir, COMPLETE).let { it.isFile && it.readText() == key } &&
                File(dir, JAVATOOLS).let { it.isFile && it.readBytes().contentEquals(jar) } &&
                moduleFiles(libraries).map { it.name }.toSet() == files.keys &&
                files.all { (name, bytes) -> File(libraries, name).readBytes().contentEquals(bytes) }
        }

        private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    /** A toolchain's directory, and this process's shared hold on it, which the reference keeps until it is let go. */
    private class Shared(
        val directory: File,
        val lock: FileLock?,
    )
}
