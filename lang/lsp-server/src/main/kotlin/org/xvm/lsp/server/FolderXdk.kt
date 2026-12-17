package org.xvm.lsp.server

import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.MessageType
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkInstallation
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.protocol.ServerProperties
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

/**
 * The XDK that the workspace folders without a Gradle build compile with, as `xtc build` does with the XDK that runs it,
 * which [path], the value of `xtc.lsp.folderXdk`, names: the directory of an installed XDK ([XdkInstallation]). A folder
 * with a Gradle build has its build's XDK, as the build's model says it ([XdkBuildModel.Xdk]). The server compares the
 * named XDK with the bundled one as it compares a Gradle build's, by the SHA-256 of their files
 * ([XdkBuildModel.Xdk.bundled]), and says when it is another, in a Gradle build's words ([XdkBuildModel.Xdk.described]),
 * as it analyzes, builds and runs only with the bundled XDK; and says why, when [path] names no XDK. Without a [path], or
 * with a blank one, it says nothing. It reads the XDK's files once, off the caller's thread ([read]), and its [status]
 * answers while it reads them, so that the JSON-RPC reader thread never waits for them.
 */
internal class FolderXdk(
    path: String? = System.getProperty(ServerProperties.FOLDER_XDK),
    /** Reads the XDK installed in a directory, as [XdkInstallation.read] does; a test holds it back. */
    private val installation: (File) -> XdkBuildModel.Xdk = XdkInstallation::read,
) {
    /** The [path], trimmed; none where it is null or blank. */
    val setting: String? = path?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * What [setting] names, read once, on a pool thread, from when it is first asked for, as [read] is at the handshake: null
     * without one. Every failure to read it, as a file that cannot be read, makes it [Unusable], with the reason, so that it
     * never completes exceptionally and neither the messages nor the status fail for it.
     */
    private val named: CompletableFuture<Named?> by lazy {
        setting?.let { text ->
            CompletableFuture
                .supplyAsync<Named?> { readSetting(text) }
                .exceptionally { failure ->
                    val cause = (failure as? CompletionException)?.cause ?: failure
                    unusable(text, "the XDK in $text cannot be read ($cause)", cause)
                }
        } ?: CompletableFuture.completedFuture(null)
    }

    /**
     * Starts reading what [setting] names, once, off the caller's thread, and completes when it has, never exceptionally: at
     * once without a [setting]. [warning] and [notice] wait for it; [status] does not.
     */
    fun read(): CompletableFuture<*> = named

    /** The XDK that [text] names, or why it names none; what else fails to read it, [named] makes [Unusable]. */
    private fun readSetting(text: String): Named =
        try {
            val root = File(text)
            require(root.isAbsolute) { "$text is not an absolute path" }
            require(root.exists()) { "$text does not exist" }
            val xdk = installation(root.canonicalFile)
            Installed(text, xdk.bundled, xdk.described()).also {
                logger.info("{}: {} has {}", ServerProperties.FOLDER_XDK, text, if (it.bundled) "the bundled XDK" else it.described)
            }
        } catch (failure: IllegalArgumentException) {
            unusable(text, failure.message.orEmpty(), failure)
        } catch (failure: IOException) {
            unusable(text, "$text cannot be read (${failure.message})", failure)
        }

    private fun unusable(
        text: String,
        problem: String,
        failure: Throwable,
    ): Unusable = Unusable(text, problem).also { logger.warn("{}: {}", ServerProperties.FOLDER_XDK, problem, failure) }

    /**
     * Why [setting] names no XDK, as a warning that the user hears once; none where it names one, or without one. It waits
     * for the [read], so the server asks once the read has completed, off the reader thread.
     */
    fun warning(): MessageParams? =
        (named.join() as? Unusable)?.let {
            MessageParams(
                MessageType.Warning,
                "The XDK of the folders without a Gradle build, which ${ServerProperties.FOLDER_XDK} names, cannot be used: ${it.problem}",
            )
        }

    /**
     * Which of the workspace [folders], as file URIs, build with the XDK that [setting] names, where it is another than the
     * bundled one: those without a Gradle build, as the server says of a Gradle build's folder, as in `The folder app
     * builds with XDK 0.5.0 (abc1234567, master), not the bundled XDK 0.4.4 (9ef548a066, main), …`. None where it is the
     * bundled XDK, where every folder has a Gradle build, where [setting] names no XDK ([warning]), or without one. It waits
     * for the [read], as [warning] does.
     */
    fun notice(folders: Collection<String>): MessageParams? {
        val named = named.join() as? Installed ?: return null
        val names = others(named, folders).values.map(File::getName)
        return when (names.size) {
            0 -> null
            1 -> "The folder ${names.single()} builds"
            else -> "The folders ${names.joinToString()} build"
        }?.let {
            MessageParams(
                MessageType.Info,
                "$it with ${named.described}, and the language server analyzes, builds and runs only with the bundled XDK",
            )
        }
    }

    /**
     * What `xtc/languageServiceStatus` says of it for the workspace [folders], at once, as it never waits for the [read]: the
     * [setting], and `reading` while the server still reads it; then why it names no XDK, its `problem`; or whether it
     * names the `bundled` XDK, and, by file URI, the `folders` that build with it while it is another, each with why, as
     * `gradleFolders` has a Gradle build's. Null without a [setting].
     */
    fun status(folders: Collection<String>): Map<String, Any>? {
        val path = setting ?: return null
        return when (val named = named.getNow(null)) {
            null -> mapOf("path" to path, "reading" to true)

            is Unusable -> mapOf("path" to named.path, "problem" to named.problem)

            is Installed -> {
                val reason = "builds with ${named.described}"
                mapOf("path" to named.path, "bundled" to named.bundled, "folders" to others(named, folders).mapValues { reason })
            }
        }
    }

    /**
     * The folders of [folders], as file URIs, that build with [named]'s XDK while it is another than the bundled one,
     * those without a Gradle build of their own, by URI: none while it is the bundled XDK.
     */
    private fun others(
        named: Installed,
        folders: Collection<String>,
    ): Map<String, File> =
        if (named.bundled) {
            emptyMap()
        } else {
            folders
                .mapNotNull { uri -> XdkSources.file(uri)?.takeIf { it.isDirectory && !gradle(it) }?.let { uri to it } }
                .toMap()
        }

    /** Whether [folder] has a Gradle build of its own, whose model says which XDK it builds with. */
    private fun gradle(folder: File): Boolean = GRADLE_BUILD_FILES.any { File(folder, it).isFile }

    /** What [path] names. */
    private sealed interface Named {
        val path: String
    }

    /**
     * The XDK installed in the directory that [path] names: whether it is the [bundled] one, and what a message calls it,
     * [described], as [XdkBuildModel.Xdk.described] says it.
     */
    private data class Installed(
        override val path: String,
        val bundled: Boolean,
        val described: String,
    ) : Named

    /** Why [path] names no XDK, its [problem]. */
    private data class Unusable(
        override val path: String,
        val problem: String,
    ) : Named

    private companion object {
        /** The files that make a folder a Gradle build, as the editors tell one. */
        val GRADLE_BUILD_FILES = listOf("build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle")

        val logger = LoggerFactory.getLogger(FolderXdk::class.java)
    }
}
