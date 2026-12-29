package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.xvm.api.EmbeddingSupport
import org.xvm.api.InterpreterConnector
import org.xvm.asm.BuildInfo
import org.xvm.asm.ConstantPool
import org.xvm.asm.ErrorList
import org.xvm.asm.FileStructure
import org.xvm.asm.LinkedRepository
import org.xvm.asm.ModuleStructure
import org.xvm.compiler.InstantRepository
import org.xvm.lsp.adapter.xdk.XdkLibraries
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Tests use the same bundled module artifacts as the production server. */
internal object CompilerTestSupport {
    fun configure() {
        XdkLibraries.configure()
    }

    /**
     * A Gradle model's `xdk` entry for a build whose XDK, extracted into [libraries], is [version] with the module files
     * of SHA-256 [modules] and a javatools of [javatools]: by default, the bundled XDK, as the Ecstasy Gradle plugin reads it from a
     * distribution that the server's own build made.
     */
    fun xdk(
        libraries: File,
        version: String? = XdkLibraries.version,
        modules: Collection<String> = XdkLibraries.revisions,
        javatools: String? = XdkLibraries.javatools,
    ): Map<String, Any?> =
        mapOf("version" to version, "libraries" to libraries.toURI().toString(), "modules" to modules.sorted(), "javatools" to javatools)

    /**
     * The bundled XDK installed in [root], as its distribution lays it out: its core modules in `lib/`, and in
     * `javatools/` the javatools jar that the server runs on, [javatools], with the bootstrap modules under their
     * distribution's names; [changed] appends a byte to the file of that module, which makes it another XDK. Returns [root].
     */
    fun installedXdk(
        root: File,
        javatools: ByteArray = bundledJavatools(),
        changed: String? = null,
    ): File {
        val lib = root.resolve("lib").apply { mkdirs() }
        val tools = root.resolve("javatools").apply { mkdirs() }
        XdkLibraries.packagedResources.forEach { name ->
            val bytes = checkNotNull(XdkLibraries::class.java.getResourceAsStream("/org/xvm/lsp/xdk/$name")).use { it.readBytes() }
            val file = BOOTSTRAP[name]?.let(tools::resolve) ?: lib.resolve(name)
            file.writeBytes(if (name == changed) bytes + 0.toByte() else bytes)
        }
        tools.resolve("javatools.jar").writeBytes(javatools)
        return root
    }

    /** The bytes of the javatools jar that the server runs on, the jar that the server's build records the revision of. */
    fun bundledJavatools(): ByteArray {
        val jar =
            File(
                BuildInfo::class.java.protectionDomain.codeSource.location
                    .toURI(),
            )
        check(jar.isFile && jar.extension == "jar") { "javatools is no jar on the test classpath: $jar" }
        return jar.readBytes()
    }

    /** A javatools jar with the build information [info] and one class, whose bytes are [code]. */
    fun javatools(
        info: String,
        code: String = "code",
    ): ByteArray =
        ByteArrayOutputStream()
            .also { bytes ->
                ZipOutputStream(bytes).use { zip ->
                    zip.putNextEntry(ZipEntry("org/xvm/Code.class"))
                    zip.write(code.toByteArray())
                    zip.putNextEntry(ZipEntry("build-info.properties"))
                    zip.write(info.toByteArray())
                }
            }.toByteArray()

    /** The distribution's names of the bootstrap modules' files, which the server bundles as `mack.xtc` and `_native.xtc`. */
    private val BOOTSTRAP = mapOf("mack.xtc" to "javatools_turtle.xtc", "_native.xtc" to "javatools_bridge.xtc")

    /** The module that [source] compiles to, which it must compile to without an error. */
    fun compiled(source: String): ModuleStructure {
        configure()
        val errors = ErrorList(100)
        val module = EmbeddingSupport.instance().compile(source, null, errors)
        assertThat(errors.errors).isEmpty()
        return requireNotNull(module) { "Compilation failed: ${errors.errors}" }
    }

    /** Executes the serialized module's no-argument run method through the interpreter. */
    fun execute(module: ModuleStructure): Int {
        val bytes = ByteArrayOutputStream().also { module.fileStructure.writeTo(it) }.toByteArray()
        val restored = FileStructure(ByteArrayInputStream(bytes)).module
        val repository = LinkedRepository(InstantRepository(restored), EmbeddingSupport.instance().configuredRepository)
        val connector = InterpreterConnector(repository)
        connector.loadModule(restored.name)
        connector.start(null)
        ConstantPool.withPool(connector.constantPool).use {
            connector.invoke0(connector.findMethods("run").single())
        }
        return connector.join()
    }
}
