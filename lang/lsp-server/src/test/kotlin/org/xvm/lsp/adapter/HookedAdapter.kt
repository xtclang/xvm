package org.xvm.lsp.adapter

import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.tool.ModuleInfo

/**
 * An adapter that compiles and analyzes with the embedding, as the server's does, and runs [beforeCompile] with the sources
 * of each module compile before it, an editor's or a build's: so a test counts the compiles, or holds one.
 */
internal fun hookedAdapter(beforeCompile: (ModuleInfo) -> Unit): XdkAdapter {
    val support = EmbeddingSupport.instance()
    return XdkAdapter(
        { source, repository, errors -> support.compileModule(source, repository, errors) },
        { sources, repository, errors ->
            beforeCompile(sources)
            support.compileModule(sources, repository, errors)
        },
        { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
        compileSet = hookedSet(support) { beforeCompile(it.sources.get()) },
    )
}

/**
 * The embedding's module-set compile, as an embedded build calls it, which runs [beforeCompile] with each module that is
 * to compile, before its group compiles, as a test's hook of an editor's compile runs before it. A hook that needs the
 * module's sources asks the member's supplier, which answers a replay of its own.
 */
internal fun hookedSet(
    support: EmbeddingSupport,
    beforeCompile: (ModuleSet.Member) -> Unit,
): (ModuleSet, ModuleSet.Listener) -> ModuleSetBuild =
    { set, listener ->
        support.compileModuleSet(
            set,
            object : ModuleSet.Listener {
                override fun plan(member: ModuleSet.Member): ModuleSet.Plan =
                    listener.plan(member).also { if (it is ModuleSet.Plan.Compile) beforeCompile(member) }

                override fun finished(
                    outcome: ModuleSetBuild.Outcome,
                    compilation: EmbeddingSupport.Compilation?,
                ) = listener.finished(outcome, compilation)
            },
        )
    }
