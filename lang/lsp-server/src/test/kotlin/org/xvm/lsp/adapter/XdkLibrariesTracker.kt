package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.xvm.api.EmbeddingSupport
import org.xvm.lsp.adapter.xdk.XdkCodeActionCache
import org.xvm.lsp.adapter.xdk.XdkDependencies
import org.xvm.lsp.adapter.xdk.XdkProject
import org.xvm.lsp.adapter.xdk.XdkProjectQueries
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import java.io.File
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The XDK's libraries for a check that the member-use tracker ([org.xvm.lsp.adapter.xdk.XdkMemberUseTracker]) is sound
 * over them: the 22 modules of all 21, compiled from copies of the repository's sources in [directory], ecstasy among
 * them, with a method that only the workspace's String has, which json calls, for a rename of a String method. After
 * each edit ([next]), the next revision's compile, which starts from the first one, gives each module that depends on an
 * edited one, and keeps its compile, the facts, artifact and errors that compiling every module from nothing gives it.
 * Each prints the modules it compiles, by count, never timed. A check compiles every library from source several times,
 * which needs the heap that a rename's proof over ecstasy does: its tests are heavy, and a few edits each, so that they
 * run side by side.
 */
internal class XdkLibrariesTracker(
    directory: Path,
) {
    private val workspace = directory.toRealPath().toFile()

    /** Ecstasy's String, with a method that only the workspace has. */
    val string = workspace.resolve("lib_ecstasy/src/main/x/ecstasy/text/String.x")

    /** Json's Parser. */
    val parser = workspace.resolve("lib_json/src/main/x/json/Parser.x")

    private val compiled = CopyOnWriteArrayList<String>()
    private val project: XdkProject
    private val first: XdkProjectQueries
    private val before: XdkCodeActionCache.Base

    init {
        CompilerTestSupport.configure()
        val root = File(requireNotNull(System.getProperty("xtc.composite.root")) { "xtc.composite.root is not set" })
        root
            .listFiles { file -> file.isDirectory && file.name.startsWith("lib_") }!!
            .forEach { library -> library.resolve("src/main").copyRecursively(workspace.resolve("${library.name}/src/main")) }
        // a method that only the workspace's String has, which json calls, for a rename of a String method
        string.writeText(withMember(string.readText(), "Int workspaceOnly() = 1;"))
        val input = workspace.resolve("lib_json/src/main/x/json/DocInput.x")
        input.writeText(withMember(input.readText(), "void probe() { Int n = \"x\".workspaceOnly(); }"))
        val modules = XdkWorkspaceDiscovery.scan(listOf(workspace), emptyMap(), emptyList()) { false }
        // the 21 libraries hold 22 modules: lib_runner holds runnerClient too
        assertThat(modules).hasSize(22)
        project = XdkProject(modules)
        val cache = XdkCodeActionCache()
        first = queries(actions = cache)
        first.prepareRename()
        before = requireNotNull(cache.base()) { "the libraries compile" }
        assertThat(compiled).hasSize(22)
        assertThat(before.errors.values.flatten()).noneMatch { it.startsWith("ERROR") }
    }

    /**
     * The next revision's compile after [edits], as editor buffers over the files, from the first one, and the compile of
     * every module from nothing, which each module that depends on an edited one, and keeps its compile, must compile as;
     * it prints what it compiled. The files stay as they are, as a module's resources would take a file written again for
     * another.
     */
    fun next(
        case: String,
        edits: Map<File, String>,
    ) {
        val overlays = edits.mapKeys { it.key.toURI().toString() }
        compiled.clear()
        val tracked = requireNotNull(queries(overlays).revisionCompile(before))
        val tracking = compiled.toList()
        val edited = edits.keys.mapNotNullTo(hashSetOf()) { project.scope(it) }
        val downstream = edited.flatMapTo(linkedSetOf(), project::affected) - edited
        val kept = project.modules.values.filter { it.uri in downstream && it.name !in tracking }
        val keptFacts = kept.associate { it.name to factsText(tracked.facts.module(it.uri)) }
        val keptArtifacts = kept.associate { it.name to tracked.artifacts[it.name]?.revision }
        val keptErrors = kept.associate { it.name to tracked.errors[it.name] }
        println("tracker case=$case compiled=${tracking.size} (${tracking.joinToString()}) kept=${kept.size} of ${downstream.size}")
        compiled.clear()
        val scratch = requireNotNull(queries(overlays).revisionCompile())
        kept.forEach { module ->
            assertThat(factsText(scratch.facts.module(module.uri)))
                .describedAs("$case: ${module.name}'s facts")
                .isEqualTo(keptFacts[module.name])
            assertThat(scratch.artifacts[module.name]?.revision)
                .describedAs("$case: ${module.name}'s artifact")
                .isEqualTo(keptArtifacts[module.name])
            assertThat(scratch.errors[module.name]).describedAs("$case: ${module.name}'s errors").isEqualTo(keptErrors[module.name])
        }
    }

    /**
     * The edits of a rename of [name], declared on the first line of [file] that holds [line], to [renamed], which the
     * rename's proof proves, and which compiles after the edit only what the tracker does not keep.
     */
    fun renamed(
        case: String,
        file: File,
        line: String,
        name: String,
        renamed: String,
    ): Map<File, String> {
        val lines = file.readText().lines()
        val at = lines.indexOfFirst { line in it }
        compiled.clear()
        val edit = requireNotNull(first.rename(file.toURI().toString(), at, lines[at].indexOf(name), renamed)) { "$case is refused" }
        println("tracker case=$case proof compiled=${compiled.size} (${compiled.joinToString()})")
        return edit.changes.entries.associate { (uri, edits) ->
            val target = File(URI(uri))
            target to apply(target.readText(), edits)
        }
    }

    /** [text], a class's source, with [member] added at its end. */
    fun withMember(
        text: String,
        member: String,
    ) = text.substring(0, text.trimEnd().lastIndexOf('}')) + "\n    $member\n}\n"

    private fun queries(
        overlays: Map<String, String> = emptyMap(),
        actions: XdkCodeActionCache = XdkCodeActionCache(),
    ) = XdkProjectQueries(
        project,
        overlays,
        XdkDependencies(emptyList()),
        { sources, repository, errors ->
            EmbeddingSupport.instance().compileModule(sources, repository, errors).also { compiled += sources.qualifiedModuleName }
        },
        { false },
        actionCache = actions,
    )
}
