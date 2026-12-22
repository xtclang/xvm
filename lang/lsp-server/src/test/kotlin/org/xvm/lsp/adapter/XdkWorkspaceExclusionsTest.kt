package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery.Exclusions
import org.xvm.lsp.logged
import java.io.File
import java.net.URI
import java.nio.file.Path

/**
 * What discovery leaves out beside its own rules: the editor's excluded folders and the exclude globs, in the style of
 * VS Code's `files.exclude`. A walk, file events and open documents ([XdkWorkspaceDiscovery.includes]) leave out the
 * same, so that events and a full walk agree; a glob that does not compile is left out with a warning.
 */
class XdkWorkspaceExclusionsTest {
    @TempDir lateinit var directory: Path

    private val root: File by lazy { directory.toFile().canonicalFile }

    @Test
    fun `a glob matches the path relative to each workspace folder, and a globstar segment matches no segment too`() {
        val inner = File(root, "inner")

        fun excluded(
            glob: String,
            vararg paths: String,
        ) = Exclusions.of(emptyList(), listOf(glob)).let { exclusions ->
            paths.filter { exclusions.excludes(File(root, it), listOf(root, inner)) }
        }
        val paths = arrayOf("generated", "a/generated", "a/generated/A.x", "generatedX", "a/b/generated2")
        assertThat(excluded("**/generated", *paths)).containsExactly("generated", "a/generated")
        assertThat(excluded("vendor/**", "vendor", "vendor/x/A.x", "a/vendor", "vendorX")).containsExactly("vendor", "vendor/x/A.x")
        assertThat(excluded("a/**/b", "a/b", "a/x/y/b", "a/bb", "x/a/b")).containsExactly("a/b", "a/x/y/b")
        assertThat(excluded("a/**/**/b", "a/b", "a/x/b")).containsExactly("a/b", "a/x/b")
        // a name is the folder's own, and `*` stays within a segment
        assertThat(excluded("vendor", "vendor", "a/vendor")).containsExactly("vendor")
        assertThat(excluded("*.gen.x", "A.gen.x", "d/A.gen.x", "A.x")).containsExactly("A.gen.x")
        assertThat(excluded("**/*.gen.x", "A.gen.x", "d/A.gen.x", "A.x")).containsExactly("A.gen.x", "d/A.gen.x")
        // braces, and a slash inside them, keep Java's meaning; a trailing slash is dropped
        assertThat(excluded("{gen,tmp}/**", "gen", "tmp/A.x", "src/A.x")).containsExactly("gen", "tmp/A.x")
        assertThat(excluded("{gen/a,tmp}", "gen/a", "tmp", "gen")).containsExactly("gen/a", "tmp")
        assertThat(excluded("generated/", "generated", "a/generated")).containsExactly("generated")
        // relative to a nested workspace folder as well, but never the folder itself, nor a path outside every folder
        assertThat(excluded("top", "top", "inner/top", "a/top")).containsExactly("top", "inner/top")
        assertThat(excluded("**", "a", "a/A.x", "inner")).containsExactly("a", "a/A.x", "inner")
        assertThat(Exclusions.of(emptyList(), listOf("**")).excludes(root, listOf(root))).isFalse()
        assertThat(Exclusions.of(emptyList(), listOf("**")).excludes(File(root.parentFile, "elsewhere"), listOf(root))).isFalse()
        // an excluded folder leaves out itself; the walk leaves out what is under it
        assertThat(Exclusions.of(listOf(File(root, "out2")), emptyList()).excludes(File(root, "out2"), listOf(root))).isTrue()
    }

    @Test
    fun `a glob that does not compile is logged at WARN and left out, and the others apply`() {
        val lines = mutableListOf<String>()
        val exclusions = logged(lines) { Exclusions.of(emptyList(), listOf("{unclosed", " ", "vendor/**", "vendor/**")) }
        assertThat(exclusions.globs).containsExactly("vendor/**")
        assertThat(lines.filter { it.startsWith("Source discovery ignores the exclude glob") }).hasSize(2)
        assertThat(exclusions.excludes(File(root, "vendor/A.x"), listOf(root))).isTrue()
        // the same globs and folders, in any order, are the same exclusions
        assertThat(Exclusions.of(emptyList(), listOf("b", "a"))).isEqualTo(Exclusions.of(emptyList(), listOf("a", "b", "a")))
        assertThat(Exclusions.of(emptyList(), listOf("a"))).isNotEqualTo(Exclusions.NONE)
    }

    @Test
    fun `a walk leaves out excluded folders and what the globs match, but walks a workspace folder inside them`() {
        writeSources()
        val exclusions = Exclusions.of(listOf(File(root, "vendor")), listOf("**/generated", "*.gen.x"))
        assertThat(walk(listOf(root), Exclusions.NONE)).containsExactly("Deep", "Gen", "GenTop", "Nested", "Top", "Vendored")
        assertThat(walk(listOf(root), exclusions)).containsExactly("Nested", "Top")
        // a workspace folder inside an excluded folder is walked as its own, with the globs relative to it
        val vendored = File(root, "vendor/lib")
        assertThat(walk(listOf(root, vendored), exclusions)).containsExactly("Nested", "Top", "Vendored")
        assertThat(walk(listOf(vendored), Exclusions.of(emptyList(), listOf("Vendored.x")))).isEmpty()
    }

    @Test
    fun `file events and documents leave out the same as the walk, which agrees with them`() {
        directory.source("App", "module App {}")
        XdkAdapter().use { adapter ->
            adapter.excludeSources(Exclusions.of(listOf(File(root, "vendor")), listOf("**/generated")))
            adapter.initializeWorkspace(listOf(directory.toString()))
            val created = writeSources()
            val kept = listOf(directory.source("App", "module App {}"), created.getValue("Nested"), created.getValue("Top"))
            val folders = listOf(root)
            val exclusions = adapter.sourceExclusions()
            assertThat(created.values.filter { XdkWorkspaceDiscovery.includes(folders, File(URI(it)), exclusions) })
                .containsExactlyInAnyOrder(created.getValue("Nested"), created.getValue("Top"), created.getValue("GenTop"))

            fun graph() = adapter.sourceModuleInputs().map { it.uri }.sorted()

            // a watcher reports the files and the folders that hold them
            val events = created.values.flatMap { listOf(it, File(URI(it)).parentFile.toURI().toString()) }
            assertThat(adapter.applyFileEvents(events)).describedAs("installed").isNotNull()
            assertThat(graph()).containsExactlyElementsOf((kept + created.getValue("GenTop")).sorted())
            // a document opened where they leave out is not read as a source
            listOf("Deep", "Gen", "Vendored").forEach { adapter.updateDocument(created.getValue(it), "module Opened$it {}") }
            assertThat(graph()).containsExactlyElementsOf((kept + created.getValue("GenTop")).sorted())
            adapter.refreshDiscoveredSources()
            assertThat(graph()).containsExactlyElementsOf((kept + created.getValue("GenTop")).sorted())

            // other exclusions take effect with the next walk, for what is there and for later events
            adapter.excludeSources(Exclusions.of(emptyList(), listOf("*.gen.x")))
            adapter.refreshDiscoveredSources()
            assertThat(adapter.sourceModuleInputs().map { it.name }).containsExactlyInAnyOrder(
                "App",
                "Nested",
                "Top",
                "OpenedDeep",
                "OpenedGen",
                "OpenedVendored",
            )
            val later = directory.source("vendor/Later", "module Later {}")
            val skipped = directory.source("Skipped.gen", "module Skipped {}")
            assertThat(adapter.applyFileEvents(listOf(later, skipped))).describedAs("installed").isNotNull()
            assertThat(adapter.sourceModuleInputs().map { it.name }).contains("Later").doesNotContain("Skipped")
        }
    }

    /**
     * Writes sources here, each declaring the module of its name, and returns their URIs by module: `Gen` in
     * `generated`, `Deep` in a nested `generated`, `Vendored` under `vendor`, `GenTop` as `GenTop.gen.x`, and `Nested`
     * and `Top`, which nothing here leaves out.
     */
    private fun writeSources(): Map<String, String> =
        listOf(
            "generated/Gen",
            "src/generated/Deep",
            "vendor/lib/Vendored",
            "GenTop.gen",
            "src/Nested",
            "Top",
        ).associate { path ->
            val name = path.substringAfterLast('/').removeSuffix(".gen")
            name to directory.source(path, "module $name {}")
        }

    /** The names of the modules that a walk of [folders] finds, without what [exclusions] leave out, sorted. */
    private fun walk(
        folders: List<File>,
        exclusions: Exclusions,
    ): List<String> =
        XdkWorkspaceDiscovery
            .Catalog()
            .rescan(folders, emptyMap(), exclusions) { false }
            .modules(emptyList(), folders)
            .map { it.name }
            .sorted()
}
