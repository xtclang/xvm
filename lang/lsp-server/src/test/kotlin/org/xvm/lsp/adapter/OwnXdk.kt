package org.xvm.lsp.adapter

import org.xvm.api.EmbeddingSupport
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.adapter.xdk.XdkToolchain
import java.io.File
import java.lang.classfile.ClassFile
import java.lang.classfile.attribute.ConstantValueAttribute
import java.lang.constant.ClassDesc
import java.lang.constant.ConstantDescs
import java.lang.reflect.AccessFlag
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Another XDK for the own-XDK mode's tests, as the X366 playbook case makes one: the bundled module files, and the
 * bundled javatools with one entry more, which makes it another javatools to the server, though its classes are the
 * bundled ones, so that what the server builds and runs with it works as with the bundled XDK. Its compiler's messages
 * start with [MESSAGES], which tells a diagnostic of its compile from one of the bundled compiler's.
 */
internal object OwnXdk {
    /** The entry that tells the other XDK's javatools from the bundled one. */
    const val MARKER = "META-INF/xtc-own-xdk-test.txt"

    /** What each message of the other XDK's compiler starts with, after its code, in its `errors.properties`. */
    const val MESSAGES = "[the other XDK] "

    /** The bundled javatools' compiler messages, `errors.properties`, with [MESSAGES] at the start of each. */
    private val messages: ByteArray by lazy {
        ZipFile(bundledJavatools).use { jar ->
            jar
                .getInputStream(jar.getEntry("errors.properties"))
                .use { it.readBytes() }
                .toString(Charsets.ISO_8859_1)
                .lines()
                .joinToString("\n") { line -> line.replace(Regex("^([A-Z][A-Z0-9_-]*\\s*=\\s*)"), "$1$MESSAGES") }
                .toByteArray(Charsets.ISO_8859_1)
        }
    }

    /** The javatools jar that the server bundles, which the tests run with. */
    val bundledJavatools: File by lazy {
        File(
            EmbeddingSupport::class.java.protectionDomain.codeSource.location
                .toURI(),
        )
    }

    /** The bundled module files. */
    val bundledModules: List<File> get() =
        XdkLibraries.directory
            .listFiles()
            .orEmpty()
            .filter { it.extension == "xtc" }
            .sortedBy { it.name }

    /**
     * A copy of the bundled javatools at [target], with [entries] in place of its own of their names, or more, and without
     * those whose bytes are null, and with [MARKER] more and its compiler's messages starting with [MESSAGES].
     */
    fun javatools(
        target: File,
        entries: Map<String, ByteArray?> = emptyMap(),
    ): File {
        val all = mapOf(MARKER to "another XDK's javatools\n".toByteArray(), "errors.properties" to messages) + entries
        target.parentFile.mkdirs()
        ZipFile(bundledJavatools).use { jar ->
            ZipOutputStream(target.outputStream()).use { out ->
                jar.entries().asSequence().filter { it.name !in all }.forEach { entry ->
                    out.putNextEntry(ZipEntry(entry.name))
                    jar.getInputStream(entry).use { it.copyTo(out) }
                    out.closeEntry()
                }
                all.forEach { (name, bytes) ->
                    if (bytes != null) {
                        out.putNextEntry(ZipEntry(name))
                        out.write(bytes)
                        out.closeEntry()
                    }
                }
            }
        }
        return target
    }

    /** The class file of a `DebugProtocol` whose `VERSION` is [version], the worker protocol of a javatools that has it. */
    fun protocolClass(version: Int): ByteArray =
        ClassFile.of().build(ClassDesc.of("org.xvm.runtime.debug.DebugProtocol")) { type ->
            type.withField("VERSION", ConstantDescs.CD_int) { field ->
                field.withFlags(AccessFlag.PUBLIC, AccessFlag.STATIC, AccessFlag.FINAL)
                field.with(ConstantValueAttribute.of(type.constantPool().intEntry(version)))
            }
        }

    /** An XDK distribution archive at [target], as `xdk:distZip` makes one: [modules] under `xdk/lib` and [javatools], if any. */
    fun distribution(
        target: File,
        javatools: File?,
        modules: List<File> = bundledModules,
    ): File {
        target.parentFile.mkdirs()
        ZipOutputStream(target.outputStream()).use { out ->
            modules.forEach { module ->
                out.putNextEntry(ZipEntry("xdk/lib/${module.name}"))
                out.write(module.readBytes())
                out.closeEntry()
            }
            javatools?.let {
                out.putNextEntry(ZipEntry("xdk/javatools/javatools.jar"))
                out.write(it.readBytes())
                out.closeEntry()
            }
        }
        return target
    }

    /**
     * The Gradle model's `xdk` entry of a project whose XDK is [version] from the distribution [archive], as the XTC
     * plugin reads it, extracted into [libraries].
     */
    fun entry(
        archive: File,
        libraries: File,
        version: String = "0.9.0",
    ): Map<String, Any?> {
        val (modules, javatools) = contents(archive)
        return mapOf(
            "version" to version,
            "libraries" to libraries.toURI().toString(),
            "modules" to modules,
            "javatools" to javatools,
            "distribution" to archive.toURI().toString(),
        )
    }

    /** The model's XDK of [archive], as [XdkBuildModel] reads [entry]. */
    fun xdk(
        archive: File,
        version: String = "0.9.0",
    ): XdkBuildModel.Xdk {
        val (modules, javatools) = contents(archive)
        return XdkBuildModel.Xdk(version, null, modules, javatools, distribution = archive)
    }

    /** The SHA-256 of each module file of [archive], in order, and the revision of its javatools. */
    private fun contents(archive: File): Pair<List<String>, String> =
        ZipFile(archive).use { zip ->
            val entries =
                zip
                    .entries()
                    .asSequence()
                    .filterNot { it.isDirectory }
                    .toList()
            entries
                .filter { it.name.endsWith(".xtc") }
                .map {
                    sha256(
                        zip.getInputStream(it).use { input ->
                            input.readBytes()
                        },
                    )
                }.sorted() to
                XdkToolchain.javatoolsRevision(
                    zip.getInputStream(entries.single { it.name.endsWith("javatools.jar") }).use { it.readBytes() },
                )
        }

    fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
}
