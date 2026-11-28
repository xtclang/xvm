package org.xvm.lsp.adapter.xdk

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
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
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

        /** Why the server cannot build with it, as the editors say it after the XDK. */
        data class Unusable(
            val reason: String,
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

        /** What each distribution or build tree directory resolved to, by what it held when it was read. */
        private val resolved = ConcurrentHashMap<Any, Resolved>()

        /** The toolchains' directories that this process holds, by key, with its shared hold on each. */
        private val held = ConcurrentHashMap<String, Shared>()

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

        /**
         * The toolchain of [xdk], which is not the bundled XDK, or why there is none: for one read from a distribution,
         * the archive's files once they hold what the model says; for one that a project of the build tree makes, what a
         * Gradle build of the project extracted into its libraries directory, which can be the bundled XDK; for any
         * other, why the model cannot say what it holds. A javatools must speak the server's worker protocol. What an
         * archive or a directory resolves to is kept while it holds what it did.
         */
        internal fun resolve(xdk: XdkBuildModel.Xdk): Resolved =
            when {
                xdk.problem != null -> Resolved.Unusable(xdk.problem)

                xdk.project != null -> fromBuildTree(xdk.version, xdk.libraries)

                xdk.modules == null -> Resolved.Unusable("the Gradle model does not say what it holds")

                xdk.javatools == null -> Resolved.Unusable("the Gradle model does not say what its javatools is")

                xdk.distribution == null ->
                    Resolved.Unusable("the Gradle model names no distribution of it, as an XTC plugin older than the server's")

                else -> {
                    val archive = xdk.distribution
                    resolved.computeIfAbsent(
                        listOf(archive.path, archive.length(), archive.lastModified(), xdk.modules.sorted(), xdk.javatools),
                    ) {
                        fromArchive(xdk.version, archive, xdk.modules, xdk.javatools)
                    }
                }
            }

        /** The toolchain of a build tree's XDK, what a Gradle build of the project extracted into [directory], if any. */
        private fun fromBuildTree(
            version: String?,
            directory: File?,
        ): Resolved {
            val jar = directory?.let { File(it, JAVATOOLS) }?.takeIf(File::isFile)
            return if (directory == null || jar == null) {
                Resolved.Unusable("no Gradle build of the project has extracted it into ${directory ?: "its libraries directory"} yet")
            } else {
                val read = listOf(jar) + moduleFiles(directory)
                resolved.computeIfAbsent(
                    read.map { Triple(it.path, it.length(), it.lastModified()) },
                ) { fromDirectory(version, directory, jar) }
            }
        }

        /** The toolchain of the distribution [archive], whose module files should have the SHA-256 [modules] and javatools the revision [javatools]. */
        private fun fromArchive(
            version: String?,
            archive: File,
            modules: List<String>,
            javatools: String,
        ): Resolved =
            runCatching { read(archive) }.fold(
                { (files, jar) ->
                    when {
                        jar == null -> Resolved.Unusable("its distribution $archive has no $JAVATOOLS")

                        files.values.map(::sha256).sorted() != modules.sorted() || javatoolsRevision(jar) != javatools ->
                            Resolved.Unusable(
                                "its distribution $archive no longer holds what the Gradle model says; import the build again",
                            )

                        else -> own(version, files, jar, archive)
                    }
                },
                { failure ->
                    when (failure) {
                        is IOException -> Resolved.Unusable("its distribution $archive cannot be read (${failure.message})")
                        is IllegalArgumentException -> Resolved.Unusable("its distribution $archive ${failure.message}")
                        else -> throw failure
                    }
                },
            )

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
                Resolved.Unusable("what a Gradle build extracted into $directory cannot be read (${failure.message})")
            }

        /** The toolchain of the module files [files], by file name, and the javatools [jar], copied from [source]. */
        private fun own(
            version: String?,
            files: Map<String, ByteArray>,
            jar: ByteArray,
            source: File,
        ): Resolved {
            val protocol = protocolOf(jar) ?: return Resolved.Unusable("its javatools speaks no worker protocol")
            if (protocol != DebugProtocol.VERSION) {
                return Resolved.Unusable("its javatools speaks worker protocol $protocol, not the server's ${DebugProtocol.VERSION}")
            }
            val key = key(files.values.map(::sha256), javatoolsRevision(jar))
            return try {
                Resolved.Own(XdkToolchain(version, key, directory(key, files, jar), protocol, source))
            } catch (failure: IOException) {
                Resolved.Unusable("its files could not be copied to the temporary directory (${failure.message})")
            }
        }

        /**
         * The module files of the distribution [archive], by file name, wherever in it they are, and its javatools;
         * two module files of one name make it one the server does not take.
         */
        private fun read(archive: File): Pair<Map<String, ByteArray>, ByteArray?> =
            ZipFile(archive).use { zip ->
                val files = linkedMapOf<String, ByteArray>()
                var jar: ByteArray? = null
                zip.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
                    val name = entry.name.substringAfterLast('/')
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
         * once for the key, under the temporary directory, and complete once its [COMPLETE] file names the key. This
         * process shares a hold on it while it runs, as on the bundled libraries' directory ([XdkLibraries.directory]), and
         * making one deletes those of other toolchains that no process holds.
         */
        private fun directory(
            key: String,
            files: Map<String, ByteArray>,
            jar: ByteArray,
        ): File =
            held[key]?.directory ?: run {
                val temporary = Path.of(System.getProperty("java.io.tmpdir"))
                val dir = temporary.resolve("$PREFIX${key.take(16)}").toFile()
                SessionLock.guard(temporary.resolve(".${PREFIX}lock")) { guarded ->
                    // another thread of this process may have made it, and holds it, meanwhile
                    held[key]?.let { return@guard it.directory }
                    if (File(dir, COMPLETE).takeIf(File::isFile)?.readText() != key) {
                        val staging = Files.createTempDirectory(temporary, "${dir.name}.").toFile()
                        File(staging, LIBRARIES).mkdirs()
                        files.forEach { (name, bytes) -> File(File(staging, LIBRARIES), name).writeBytes(bytes) }
                        File(staging, JAVATOOLS).writeBytes(jar)
                        File(staging, COMPLETE).writeText(key)
                        // one left incomplete, as by a server that was killed while it wrote it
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

        private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    /** A toolchain's directory, and this process's shared hold on it, which the reference keeps while the process runs. */
    private class Shared(
        val directory: File,
        val lock: FileLock?,
    )
}
