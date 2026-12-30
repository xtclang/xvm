package org.xvm.lsp.adapter.xdk

import org.xvm.api.EmbeddingSupport
import org.xvm.asm.BuildInfo
import org.xvm.asm.FileStructure
import org.xvm.asm.LinkedRepository
import org.xvm.asm.ModuleRepository
import org.xvm.asm.ModuleStructure
import org.xvm.compiler.BuildRepository
import org.xvm.lsp.util.ExecutionTrace
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.Set.copyOf as immutableSet

/** The compiler and its matching libraries travel together in the language server. */
internal object XdkLibraries {
    /**
     * Package metadata can be displayed without constructing compiler constants or repositories.
     */
    val packagedResources: List<String> by lazy {
        Properties()
            .apply { resource("modules.properties").use { load(it) } }
            .getProperty("modules")
            .split(',')
            .sorted()
    }

    private val loaded =
        lazy {
            val index = Properties().apply { resource("modules.properties").use { load(it) } }
            val names =
                checkNotNull(index.getProperty("modules")) { "Bundled XDK module index is missing" }
            val repository = BuildRepository()
            val revisions =
                names.split(',').associate { name ->
                    val bytes = resource(name).use { it.readBytes() }
                    val module =
                        ExecutionTrace.api("FileStructure.read(bundled-library)", name) {
                            FileStructure(bytes.inputStream()).module
                        }
                    repository.storeModule(module)
                    module.name to revision(bytes)
                }
            for (module in listOf(ECSTASY, "mack.xtclang.org", "_native.xtclang.org")) {
                checkNotNull(repository.loadModule(module)) { "Bundled XDK is missing $module" }
            }
            Bundle(repository, revisions)
        }

    private val bundle by loaded

    /**
     * Every bundled library is reserved; workspace discovery must not turn it into editable source.
     */
    val moduleNames: Set<String> by lazy { immutableSet(bundle.repository.moduleNames) }

    /**
     * The embedding of the bundled libraries, which the server compiles and runs with: the process default, configured
     * with the bundle. It compiles through the ModuleCompiler over the bundle's repository, so its compilations take
     * turns with every other compilation over that repository object, those of the code and the tests that ask for
     * [EmbeddingSupport.instance] directly included. It lasts as long as the server.
     */
    val support: EmbeddingSupport by lazy {
        ExecutionTrace.api("EmbeddingSupport.configure") {
            EmbeddingSupport.instance().configure(bundle.repository, null)
        }
    }

    /** One revision for the whole bundle: equal exactly when every bundled module is byte for byte the same. */
    internal val fingerprint: String by lazy { combined(bundle.revisions) }

    /**
     * The version of the bundled XDK, which is the server's own, as the server is built with the libraries it bundles;
     * null where the server's build did not say.
     */
    internal val version: String? by lazy {
        val info = XdkLibraries::class.java.getResourceAsStream("/lsp-version.properties") ?: return@lazy null
        info.use { Properties().apply { load(it) } }.getProperty("lsp.version")
    }

    /**
     * Where the bundled XDK was built, as the build information of the javatools jar that the server bundles,
     * `build-info.properties`, names it: the commit and the branch, each none where it does not say. Messages show it
     * beside the version, which every build of a snapshot has; it takes no part in telling XDKs apart ([bundles]).
     */
    internal val build: XdkBuildModel.Build by lazy { bundledXdkBuild() }

    /**
     * The revision of each bundled module's file, as [revision] has it, by the file's name: read from the bundle's files
     * alone, without the modules in them.
     */
    private val files: Map<String, String> by lazy {
        packagedResources.associateWith { name -> resource(name).use { revision(it.readBytes()) } }
    }

    /**
     * The revisions of the bundled modules' files ([files]), which a comparison with a Gradle build's XDK needs no more
     * of.
     */
    internal val revisions: Set<String> by lazy { immutableSet(files.values) }

    /**
     * The revision of the javatools jar that the server bundles, its compiler and runtime, as its build recorded it: over
     * the jar's files, with its build information taken without the commit and branch it was built at, which change with
     * every commit, as the Ecstasy plugin's export gives a Gradle build's XDK's.
     */
    internal val javatools: String? by lazy {
        resource("modules.properties").use { Properties().apply { load(it) } }.getProperty("javatools")?.takeIf { it.isNotBlank() }
    }

    /**
     * Whether a Gradle build's XDK, whose module files have the SHA-256 [modules] and whose `javatools.jar` has the
     * revision [javatools], is the bundled one: the same module files, byte for byte, and the same compiler and runtime,
     * which a version cannot tell, as every build of a snapshot has the same. A module file or a javatools outside the
     * bundle makes it another, whatever the modules' names.
     */
    internal fun bundles(
        modules: Collection<String>,
        javatools: String?,
    ): Boolean = this.javatools != null && javatools == this.javatools && modules.toSet() == revisions

    /** The SHA-256 of a module's file, [bytes], in hex: the module's revision. */
    internal fun revision(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** One revision for the modules whose [revisions] these are, by module name, in name order. */
    private fun combined(revisions: Map<String, String>): String =
        revisions.entries
            .sortedBy { it.key }
            .joinToString("\n") { (name, revision) -> "$name=$revision" }
            .let { HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }

    private const val ECSTASY = "ecstasy.xtclang.org"

    /** Bundled compiler repository and the SHA-256 revision of each bundled module's file, by module name. */
    private data class Bundle(
        val repository: BuildRepository,
        val revisions: Map<String, String>,
    )

    internal fun module(name: String) = bundle.repository.loadModule(name)

    /**
     * The bundled module [name], linked to the modules that it imports, as a compile links those that it uses: until one
     * does, the types in it name classes of the others that can't be found. Linking what is linked changes nothing. Asked
     * for on the compiler worker, as a compile is, since the modules are shared.
     */
    internal fun linkedModule(name: String): ModuleStructure? =
        module(name)?.also { module ->
            val missing = module.fileStructure.linkModules(bundle.repository, false)
            check(missing == null) { "Bundled XDK is missing ${missing?.name}, which $name imports" }
        }

    /**
     * The module [name] of [libraries], linked as [linkedModule] links a bundled one, to modules of [libraries] and to
     * bundled ones; null when a module that it imports is in neither.
     */
    internal fun linked(
        libraries: ModuleRepository,
        name: String,
    ): ModuleStructure? =
        libraries.loadModule(name)?.takeIf {
            it.fileStructure.linkModules(LinkedRepository(libraries, bundle.repository), false) == null
        }

    /**
     * The bundled modules, the core library first and the others in name order, once the bundle is read; none before,
     * as this does not read it.
     */
    internal fun loadedModules(): List<ModuleStructure> =
        if (loaded.isInitialized()) {
            bundle.repository.moduleNames
                .sortedWith(compareBy({ it != ECSTASY }, { it }))
                .mapNotNull(bundle.repository::loadModule)
        } else {
            emptyList()
        }

    internal fun revision(name: String): String = bundle.revisions.getValue(name)

    /** Reads the bundle and configures [support], the process default, with it, or fails if the bundle cannot be read. */
    fun configure() {
        support
    }

    private fun resource(name: String) =
        checkNotNull(XdkLibraries::class.java.getResourceAsStream("/org/xvm/lsp/xdk/$name")) {
            "Bundled XDK resource is missing: $name"
        }
}

/**
 * Where the bundled XDK was built, as [XdkLibraries.build] has it: read on its own, outside [XdkLibraries], so that the
 * server's `--version` starts no logging.
 */
internal fun bundledXdkBuild(): XdkBuildModel.Build {
    val info = Properties()
    BuildInfo::class.java.getResourceAsStream("/build-info.properties")?.use { info.load(it) }

    fun text(key: String) = info.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
    return XdkBuildModel.Build(text("git.commit"), text("git.status"))
}
