package org.xvm.lsp.adapter.xdk

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.zip.ZipInputStream

/**
 * An installed XDK, as its distribution lays it out and `xtc` runs it: the core modules in `lib/`, and the compiler and
 * runtime, `javatools.jar`, in `javatools/`, with the bootstrap modules beside it. What it holds is read as the Ecstasy
 * plugin's export reads a Gradle build's XDK from its distribution archive: the SHA-256 of each module file, and the
 * revision of its `javatools.jar` ([javatools]), with the version, commit and branch that the jar's build information
 * names. The server tells it from the bundled XDK as it tells a Gradle build's ([XdkBuildModel.Xdk.bundled]).
 */
internal object XdkInstallation {
    /**
     * The XDK installed in [root]: fails with an [IllegalArgumentException] that says why, where [root] has no
     * `lib/ecstasy.xtc` and `javatools/javatools.jar`, its jar has no build information, as one that is no jar, or its
     * files cannot be read, a directory that cannot be listed too.
     */
    fun read(root: File): XdkBuildModel.Xdk {
        val lib = File(root, "lib")
        val tools = File(root, "javatools")
        val jar = File(tools, JAVATOOLS)
        require(File(lib, "ecstasy.xtc").isFile && jar.isFile) { "$root is not an XDK, which has lib/ecstasy.xtc and javatools/$JAVATOOLS" }
        val (modules, javatools) =
            try {
                val modules =
                    listOf(lib, tools)
                        .flatMap { dir -> (dir.listFiles() ?: throw IOException("$dir cannot be listed")).toList() }
                        .filter { it.isFile && it.extension == "xtc" }
                        .map { XdkLibraries.revision(it.readBytes()) }
                        .sorted()
                modules to javatools(jar.readBytes())
            } catch (failure: IOException) {
                throw IllegalArgumentException("the files of the XDK in $root cannot be read (${failure.message})", failure)
            }
        requireNotNull(javatools) { "$root is not an XDK: its javatools/$JAVATOOLS has no $BUILD_INFO" }
        return XdkBuildModel.Xdk(javatools.version, lib, modules, javatools.revision, build = javatools.build)
    }

    /**
     * The javatools jar whose bytes are [jar]: its revision, the SHA-256 of a line `<name>=<SHA-256>` for each file in it,
     * in name order, with `build-info.properties` taken without its blank lines and its `git.` lines, which name the
     * commit and branch it was built at, as the Ecstasy plugin's export (`XtcLspSourceSetTask.javatoolsRevision`) and the
     * server's build, for the bundled jar ([XdkLibraries.javatools]), take it; and the version, the commit and the branch
     * that its build information names. Null where it has no build information, as bytes that are no jar, which a zip
     * stream reads as one without entries.
     */
    internal fun javatools(jar: ByteArray): Javatools? {
        val revisions = sortedMapOf<String, String>()
        val info = Properties()
        ZipInputStream(jar.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.filterNot { it.isDirectory }.forEach { entry ->
                val bytes = zip.readBytes()
                val buildInfo = entry.name == BUILD_INFO
                if (buildInfo) info.load(bytes.inputStream())
                revisions[entry.name] = XdkLibraries.revision(if (buildInfo) withoutGit(bytes) else bytes)
            }
        }
        if (BUILD_INFO !in revisions) return null

        fun named(key: String) = info.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
        val revision = XdkLibraries.revision(revisions.entries.joinToString("") { (name, sha) -> "$name=$sha\n" }.toByteArray())
        return Javatools(revision, named("xdk.version"), XdkBuildModel.Build(named("git.commit"), named("git.status")))
    }

    /** A javatools jar's [revision], and the [version] and [build] that its build information names. */
    internal data class Javatools(
        val revision: String,
        val version: String?,
        val build: XdkBuildModel.Build,
    )

    /** The lines of [properties] but the blank ones and the `git.` ones, which name a build's commit and branch. */
    private fun withoutGit(properties: ByteArray): ByteArray =
        String(properties, Charsets.ISO_8859_1)
            .lines()
            .filter { it.isNotBlank() && !it.startsWith("git.") }
            .joinToString("\n")
            .toByteArray(Charsets.ISO_8859_1)

    private const val JAVATOOLS = "javatools.jar"

    private const val BUILD_INFO = "build-info.properties"
}
