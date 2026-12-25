package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkConsumerDiscovery
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import org.xvm.lsp.server.TraceRecording
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CancellationException

/**
 * Exercises source-module discovery, import graphs and open-buffer precedence. Healthy modules remain
 * queryable beside damaged ones, generated sources are excluded and explicit configuration retains authority.
 */
class XdkWorkspaceDiscoveryTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `discovery reads module imports ignores generated sources and honors buffers`() {
        val base = directory.source("Base", "module Base { class Box {} }")
        val app = directory.source("App", "module App { package lib import Base; }")
        directory.source("App/Member", "class Member {}")
        directory.source("build/Generated", "module Generated {}")
        directory.source("Comment", "// module Fake {}\nclass Ordinary {}")
        val modules =
            XdkWorkspaceDiscovery.scan(listOf(directory.toFile()), emptyMap(), emptyList()) {
                false
            }
        assertThat(modules.map { it.name }).containsExactly("App", "Base")
        assertThat(modules.first().dependencies).containsExactly("Base")
        val edited =
            XdkWorkspaceDiscovery.scan(
                listOf(directory.toFile()),
                mapOf(app to "module App {}", base to "module Base { class Box {} }"),
                modules,
            ) {
                false
            }
        assertThat(edited.first().dependencies).isEmpty()
        assertThatThrownBy {
            XdkWorkspaceDiscovery.scan(listOf(directory.toFile()), emptyMap(), modules) { true }
        }.isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `a discovery traces its start and one end with its parses, which it traces one by one only at DEBUG`() {
        val base = directory.source("Base", "module Base { class Box {} }")
        directory.source("App", "module App { package lib import Base; }")
        directory.source("App/Member", "class Member {}")
        val parses = setOf("Parser.parseModuleName", "Parser.parseSource(partial-discovery)")

        fun scan() = XdkWorkspaceDiscovery.scan(listOf(directory.toFile()), emptyMap(), emptyList()) { false }
        TraceRecording().use { trace ->
            scan()
            val discovered = trace.entries.filter { it["kind"].asString == "discovery" }
            // its start shows a walk that never ends
            assertThat(discovered.map { it["event"].asString }).containsExactly("start", "discovered")
            assertThat(discovered.map { it["id"].asLong }.distinct()).hasSize(1)
            discovered.last().let { walk ->
                assertThat(walk["operation"].asString).isEqualTo("walk")
                assertThat(walk["event"].asString).isEqualTo("discovered")
                assertThat(walk["outcome"].asString).isEqualTo("returned")
                assertThat(walk["parses"].asInt).isEqualTo(3)
                assertThat(walk["longestParseMs"].asDouble).isBetween(0.0, walk["parseMs"].asDouble)
                assertThat(walk["slowest"].asJsonArray.map { it.asString })
                    .hasSize(3)
                    .allSatisfy { assertThat(it).startsWith("file:") }
            }
            assertThat(trace.entries.filter { it["operation"].asString in parses }).isEmpty()
        }
        // a search that runs several discoveries, a walk and the graph's roots, is one
        TraceRecording().use { trace ->
            XdkConsumerDiscovery.discover(listOf(directory.toFile()), listOf(XdkSourceModule("Base", base)), emptyMap()) { false }
            assertThat(
                trace.entries.filter { it["kind"].asString == "discovery" }.map { "${it["operation"].asString} ${it["event"].asString}" },
            ).containsExactly("consumers start", "consumers discovered")
        }
        TraceRecording(details = true).use { trace ->
            scan()
            assertThat(trace.entries.filter { it["operation"].asString in parses && it["event"].asString == "start" }).hasSize(6)
        }
    }

    @Test
    fun `discovery leaves out hidden directories and linked worktrees, and walks submodules and nested repositories`() {
        directory.checkouts()
        assertThat(XdkWorkspaceDiscovery.scan(listOf(directory.toFile()), emptyMap(), emptyList()) { false }.map { it.name })
            .containsExactly("App", "Sub", "Vendored")
        // the files whose changes a watcher reports are in the same directories, a submodule's .git file among them
        val folder = directory.toFile().canonicalFile
        assertThat(XdkWorkspaceDiscovery.files(listOf(folder)).map { it.relativeTo(folder).invariantSeparatorsPath })
            .containsExactlyInAnyOrder("App.x", "lib/sub/.git", "lib/sub/Sub.x", "vendor/repo/Vendored.x")
        // a workspace folder itself is walked, whether it is hidden or a linked worktree, as an agent opens its own
        listOf(".claude/worktrees/agent", ".cache", "trees/feature").forEach { folder ->
            assertThat(XdkWorkspaceDiscovery.scan(listOf(directory.resolve(folder).toFile()), emptyMap(), emptyList()) { false })
                .describedAs(folder)
                .hasSize(1)
        }
    }

    @Test
    fun `a file event or document in a hidden directory or a linked worktree is outside the discovered workspace`() {
        directory.source("App", "module App {}")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            val created = directory.checkouts()
            val expected =
                listOf("App" to "App", "Sub" to "lib/sub/Sub", "Vendored" to "vendor/repo/Vendored").map { (name, path) ->
                    name to directory.uri(path)
                }
            val folders = listOf(directory.toFile().canonicalFile)
            assertThat(created.filter { XdkWorkspaceDiscovery.includes(folders, File(URI(it))) }).isEqualTo(expected.map { it.second })
            // a watcher reports the files, and the folders and .git files that hold them
            val events =
                created.flatMap { uri ->
                    val parent = File(URI(uri)).parentFile
                    listOf(uri, parent.toURI().toString(), File(parent, ".git").toURI().toString())
                }
            assertThat(adapter.applyFileEvents(events)).describedAs("installed").isNotNull()

            fun graph() = adapter.sourceModuleInputs().map { it.name to it.uri }.sortedBy { it.second }
            assertThat(graph()).isEqualTo(expected)
            // a document opened there is not read as a source
            (created - expected.map { it.second }.toSet()).forEach { adapter.updateDocument(it, "module Opened {}") }
            assertThat(graph()).isEqualTo(expected)
            adapter.refreshDiscoveredSources()
            assertThat(graph()).isEqualTo(expected)
        }
    }

    @Test
    fun `a module's sources are its root and the files under its directory, also where directories nest or are shared`() {
        val root = directory.toFile().canonicalFile

        fun uri(path: String) = File(root, path).toURI().toString()

        // each source that parses imports a module named for its path, so a module's dependencies name its sources
        val sources =
            listOf(
                "A.x" to "A",
                "A/a.x" to null,
                "A/B.x" to "B",
                "A/B/b.x" to null,
                "A/B/C.x" to "C",
                "A/B/C/c.x" to null,
                // a bootstrap module is no module of the graph, but still a source of the module whose directory holds it
                "A/mack.x" to "mack.xtclang.org",
                // a directory whose name only begins with a module's is not that module's
                "Ab/x.x" to null,
                "Lib.x" to "Lib",
                // a root named only ".x" has the directory that holds it as its own, which it so shares with Lib
                "Lib/.x" to "Dot",
                "Lib/l.x" to null,
            ).associate { (path, module) -> File(root, path) to XdkWorkspaceDiscovery.Header("", module, setOf(path), false) }
        // headers that do not parse: one in Lib's directory, a root that keeps its name, and a root moved from Gone.x
        val broken =
            listOf("Lib/broken.x", "Old.x", "Moved.x").associate {
                File(root, it) to XdkWorkspaceDiscovery.Header("", null, emptySet(), true)
            }
        val previous =
            listOf("Lib" to "Lib.x", "Dot" to "Lib/.x", "Old" to "Old.x", "Gone" to "Gone.x", "C" to "A/B/C.x").map { (name, path) ->
                XdkSourceModule(name, uri(path), setOf("before.$name"))
            }
        val markers =
            (sources.values.flatMap { it.imports } + previous.map { "before.${it.name}" })
                .mapIndexed { index, name -> File(root, "markers/$index.x") to XdkWorkspaceDiscovery.Header("", name, emptySet(), false) }
                .toMap()
        val modules =
            XdkWorkspaceDiscovery
                .Catalog(sources + broken + markers, mapOf(File(root, "Moved.x") to File(root, "Gone.x")))
                .modules(previous)
        // in the order of their roots' paths, the markers' last
        assertThat(modules.filterNot { it.uri.contains("/markers/") }.map { Triple(it.name, it.uri, it.dependencies) })
            .containsExactly(
                Triple("A", uri("A.x"), setOf("A.x", "A/a.x", "A/B.x", "A/B/b.x", "A/B/C.x", "A/B/C/c.x", "A/mack.x")),
                Triple("B", uri("A/B.x"), setOf("A/B.x", "A/B/b.x", "A/B/C.x", "A/B/C/c.x")),
                // a module whose sources all parse does not keep what it had
                Triple("C", uri("A/B/C.x"), setOf("A/B/C.x", "A/B/C/c.x")),
                // one that does not parse keeps the dependencies it had, for each module it counts for
                Triple("Lib", uri("Lib.x"), setOf("Lib.x", "Lib/.x", "Lib/l.x", "before.Lib")),
                Triple("Dot", uri("Lib/.x"), setOf("Lib/.x", "Lib/l.x", "before.Dot")),
                Triple("Gone", uri("Moved.x"), setOf("before.Gone")),
                Triple("Old", uri("Old.x"), setOf("before.Old")),
            )
        assertThat(modules.drop(7).map { it.uri }).allSatisfy { assertThat(it).contains("/markers/") }
    }

    @Test
    fun `the modules of a catalog take time in proportion to its sources, not to its roots times its sources`() {
        val root = directory.toFile().canonicalFile
        val count = 5_000
        val catalog =
            XdkWorkspaceDiscovery.Catalog(
                (0 until count)
                    .flatMap { index ->
                        val module = "group${index % 50}/Module$index"
                        val header = XdkWorkspaceDiscovery.Header("", "Module$index", setOf("Module${(index + 1) % count}"), false)
                        val member = XdkWorkspaceDiscovery.Header("", null, emptySet(), false)
                        listOf(File(root, "$module.x") to header) +
                            (1 until 20).map { File(root, "$module/package${it % 4}/Member$it.x") to member }
                    }.toMap(),
            )
        val first = catalog.modules(emptyList())
        // with an installed graph as the previous one, as the server has, each member looks up the module at its path
        val start = System.nanoTime()
        val modules = catalog.modules(first)
        val elapsed = Duration.ofNanos(System.nanoTime() - start)
        assertThat(modules).hasSize(count)
        assertThat(modules.map { it.name to it.dependencies }).isEqualTo(first.map { it.name to it.dependencies })
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5))
    }

    @Test
    fun `a workspace's own module replaces the bundled library of its name, and its own ecstasy is everyone's`() {
        val json = "json.xtclang.org"
        val ecstasy = "ecstasy.xtclang.org"
        directory.source("lib_json/json", "module json.xtclang.org {}")
        directory.source("App", "module App { package json import json.xtclang.org; }")
        directory.source("javatools_turtle/mack", "module mack.xtclang.org {}")

        fun graph(replaceLibraries: Boolean = true) =
            XdkWorkspaceDiscovery
                .scan(listOf(directory.toFile()), emptyMap(), emptyList(), replaceLibraries) { false }
                .associate { it.name to it.dependencies }
        assertThat(graph()).isEqualTo(mapOf("App" to setOf(json), json to emptySet()))
        // as in the XVM repository: every module imports ecstasy without saying so, and mack stays bundled
        directory.source("lib_ecstasy/ecstasy", "module ecstasy.xtclang.org {}")
        assertThat(graph()).isEqualTo(mapOf("App" to setOf(ecstasy, json), ecstasy to emptySet(), json to setOf(ecstasy)))
        // turned off, the libraries stay bundled, and no module depends on their sources
        assertThat(graph(replaceLibraries = false)).isEqualTo(mapOf("App" to emptySet<String>()))
    }

    @Test
    fun `unopened graph resolves imports and indexes independent healthy modules despite a broken neighbor`() {
        val base = directory.source("Base", "module Base { static Int answer() = 42; }")
        val appText = "module App { package lib import Base; Int run() = lib.answer(); }"
        val app = directory.source("App", appText)
        directory.source("Broken", "module Broken { Missing value; }")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            assertThat(
                adapter
                    .findWorkspaceSymbols("answer")
                    .single()
                    .location.uri,
            ).isEqualTo(base)
            assertThat(adapter.compile(app, appText).diagnostics).isEmpty()
            assertThat(adapter.findDefinition(app, 0, appText.indexOf("answer"))!!.uri)
                .isEqualTo(base)
            val added = directory.source("Added", "module Added { class AddedType {} }")
            adapter.refreshDiscoveredSources()
            assertThat(
                adapter
                    .findWorkspaceSymbols("AddedType")
                    .single()
                    .location.uri,
            ).isEqualTo(added)
            directory.resolve("Added.x").toFile().delete()
            adapter.refreshDiscoveredSources()
            assertThat(adapter.findWorkspaceSymbols("AddedType")).isEmpty()
        }
    }

    @Test
    fun `explicit graphs win and invalid replacements preserve automatic discovery`() {
        val base = directory.source("Base", "module Base { class Box {} }")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            val module = XdkSourceModule("Base", base)
            assertThatThrownBy { adapter.replaceSourceModules(listOf(module, module)) }
                .isInstanceOf(IllegalArgumentException::class.java)
            val other = directory.source("Other", "module Other { class OtherBox {} }")
            adapter.refreshDiscoveredSources()
            assertThat(
                adapter
                    .findWorkspaceSymbols("OtherBox")
                    .single()
                    .location.uri,
            ).isEqualTo(other)
            adapter.replaceSourceModules(emptyList())
            adapter.refreshDiscoveredSources()
            assertThat(adapter.findWorkspaceSymbols("Box")).isEmpty()
            adapter.discoverSourceModules()
            assertThat(adapter.findWorkspaceSymbols("Box")).hasSize(2)
        }
    }

    @Test
    fun `file events bring discovery to what a full walk finds, reading only the paths they name`() {
        directory.source("Base", "module Base { class Box {} }")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))

            fun graph() = adapter.sourceModuleInputs().map { Triple(it.name, it.uri, it.dependencies) }.toSet()

            /** Applies the events, then checks that a walk of the whole workspace finds nothing more. */
            fun applied(vararg uris: String): Map<String, Set<String>> {
                assertThat(adapter.applyFileEvents(uris.toList())).describedAs("installed").isNotNull()
                val incremental = graph()
                adapter.refreshDiscoveredSources()
                assertThat(graph()).describedAs("a full walk after %s", uris.toList()).isEqualTo(incremental)
                return incremental.associate { (name, _, dependencies) -> name to dependencies }
            }
            val app = directory.source("App", "module App {}")
            assertThat(applied(app)).isEqualTo(mapOf("App" to emptySet<String>(), "Base" to emptySet()))

            // a watcher may report only the folder that holds a new file
            val members = directory.source("App/lib", "package lib import Base;").substringBeforeLast("/lib.x")
            assertThat(applied(members)).containsEntry("App", setOf("Base"))
            directory.resolve("App/lib.x").toFile().delete()
            assertThat(applied("$members/lib.x")).containsEntry("App", emptySet<String>())

            // a new folder with a module and its members, then the folder moved and deleted
            directory.source("Nested/Tool", "module Tool {}")
            directory.source("Nested/Tool/base", "package base import Base;")
            val nested = directory.resolve("Nested").toFile()
            assertThat(applied(nested.toURI().toString())).containsEntry("Tool", setOf("Base"))
            val moved = directory.resolve("Moved").toFile()
            assertThat(nested.renameTo(moved)).isTrue()
            assertThat(applied(nested.toURI().toString(), moved.toURI().toString())).containsEntry("Tool", setOf("Base"))
            assertThat(graph().single { it.first == "Tool" }.second).startsWith(moved.canonicalFile.toURI().toString())
            moved.deleteRecursively()
            assertThat(applied(moved.toURI().toString())).doesNotContainKey("Tool")

            // generated sources stay out, as in a full walk
            val generated = directory.source("build/Generated", "module Generated {}")
            assertThat(applied(generated, generated.substringBeforeLast("/Generated.x"))).doesNotContainKey("Generated")

            // an open buffer outlives its file
            adapter.updateDocument(app, "module App {}")
            directory.resolve("App.x").toFile().delete()
            assertThat(applied(app)).containsKey("App")
        }
    }

    @Test
    fun `an empty source, as an editor creates a file, is read as a member, by a file event and by a walk`() {
        directory.source("App", "module App {}")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            val empty = directory.source("App/Joker", "")
            // its event, as VS Code's Explorer sends on creating the file, and a walk that finds it
            assertThat(adapter.applyFileEvents(listOf(empty))).describedAs("installed").isNotNull()
            adapter.refreshDiscoveredSources()
            assertThat(adapter.sourceModuleInputs().map { it.name }).containsExactly("App")
            assertThat(XdkWorkspaceDiscovery.scan(listOf(directory.toFile()), emptyMap(), emptyList()) { false }.map { it.name })
                .containsExactly("App")
        }
    }

    @Test
    fun `a source that cannot be read costs only itself, in a file event's batch and in a walk`() {
        directory.source("App", "module App {}")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            val unreadable = directory.source("App/Locked", "class Locked {}")
            val tool = directory.source("Tool", "module Tool {}")
            val locked = directory.resolve("App/Locked.x").toFile()
            assertThat(locked.setReadable(false)).isTrue()
            try {
                // one batch, as a watcher reports several files at once: the readable sibling is found
                assertThat(adapter.applyFileEvents(listOf(unreadable, tool))).describedAs("installed").isNotNull()
                assertThat(adapter.sourceModuleInputs().map { it.name }).containsExactlyInAnyOrder("App", "Tool")
                adapter.refreshDiscoveredSources()
                assertThat(adapter.sourceModuleInputs().map { it.name }).containsExactlyInAnyOrder("App", "Tool")
            } finally {
                locked.setReadable(true)
            }
        }
    }

    @Test
    fun `a root whose header does not parse keeps its name and imports when it is renamed`() {
        directory.source("Base", "module Base {}")
        val app = directory.source("App", "module App { package lib import Base; }")
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))

            fun graph() = adapter.sourceModuleInputs().associate { it.name to (it.uri to it.dependencies) }
            assertThat(graph()["App"]).isEqualTo(app to setOf("Base"))

            // the header stops parsing: discovery keeps what it knew about the root
            val file = directory.resolve("App.x").toFile()
            file.writeText("modul App { package lib import Base; }")
            assertThat(adapter.applyFileEvents(listOf(app))).isNotNull()
            assertThat(graph()["App"]).isEqualTo(app to setOf("Base"))

            // renamed while it still does not parse, as an IDE rename reports it: the old path deleted, the new created
            val renamed = directory.resolve("Renamed.x").toFile()
            assertThat(file.renameTo(renamed)).isTrue()
            val uri = renamed.canonicalFile.toURI().toString()
            assertThat(adapter.applyFileEvents(listOf(app, uri))).isNotNull()
            assertThat(graph()["App"]).isEqualTo(uri to setOf("Base"))

            // a full walk finds the same
            adapter.refreshDiscoveredSources()
            assertThat(graph()["App"]).isEqualTo(uri to setOf("Base"))
        }
    }

    @Test
    fun `an editor left open on a root renamed outside the IDE does not declare its module twice`() {
        directory.source("Base", "module Base {}")
        val text = "module App { package lib import Base; }"
        val app = directory.source("App", text)
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(directory.toString()))
            adapter.updateDocument(app, text)

            fun graph() = adapter.sourceModuleInputs().map { it.name to it.uri }

            val renamed = directory.resolve("Renamed.x").toFile()
            assertThat(directory.resolve("App.x").toFile().renameTo(renamed)).isTrue()
            val uri = renamed.canonicalFile.toURI().toString()
            assertThat(adapter.applyFileEvents(listOf(app, uri))).isNotNull()
            assertThat(graph().filter { it.first == "App" }).containsExactly("App" to uri)

            // a full walk still sees the open buffer, and leaves it out the same way
            adapter.refreshDiscoveredSources()
            assertThat(graph().filter { it.first == "App" }).containsExactly("App" to uri)

            // an edit makes the buffer a source again, as any unsaved buffer is
            adapter.updateDocument(app, "module Draft {}")
            assertThat(graph()).contains("Draft" to app, "App" to uri)
        }
    }

    /** The canonical URI of the source `<path>.x` in this directory. */
    private fun Path.uri(path: String): String =
        resolve("$path.x")
            .toFile()
            .canonicalFile
            .toURI()
            .toString()

    /**
     * Writes a module `App` here, beside other checkouts of it, and returns the URIs of the sources it writes. Those of
     * `.claude`, an agent's state, of `.cache` and of a linked worktree are left out by a walk; a submodule's and a
     * nested repository's are not.
     */
    private fun Path.checkouts(): List<String> {
        fun git(
            path: String,
            gitdir: String,
        ) = resolve("$path/.git").toFile().writeText("gitdir: $gitdir\n")

        // as `git worktree add` writes it: the main repository's directory for the worktree, by its name
        fun worktree(path: String) = git(path, resolve(".git/worktrees/${path.substringAfterLast('/')}").toString())
        return listOf(
            source("App", "module App {}"),
            source(".claude/worktrees/agent/App", "module App {}").also { worktree(".claude/worktrees/agent") },
            source(".cache/Hidden", "module Hidden {}"),
            source("trees/feature/App", "module App {}").also { worktree("trees/feature") },
            source("lib/sub/Sub", "module Sub {}").also { git("lib/sub", "../../.git/modules/lib/sub") },
            source("vendor/repo/Vendored", "module Vendored {}").also { Files.createDirectories(resolve("vendor/repo/.git")) },
        )
    }
}
