package org.xvm.lsp.adapter

import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.lsp.adapter.xdk.CompilerHooks
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.tool.ModuleInfo

/**
 * An adapter that compiles and analyzes with the embedding, as the server's does, and runs [beforeCompile] with the sources
 * of each module compile before it, an editor's or a build's: so a test counts the compiles, or holds one.
 */
internal fun hookedAdapter(
    reusesCompileOnOpen: Boolean = true,
    beforeCompile: (ModuleInfo) -> Unit,
): XdkAdapter {
    val support = EmbeddingSupport.instance()
    return XdkAdapter(
        CompilerHooks(
            compileTree = { sources, repository, errors ->
                beforeCompile(sources)
                support.compileModule(sources, repository, errors)
            },
            analyzeCursor = { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
            compileSet = hookedSet(support) { module, _ -> beforeCompile(module.sources.get()) },
        ),
        reusesCompileOnOpen = reusesCompileOnOpen,
    )
}

/**
 * The embedding's module-set compile, as an embedded build calls it, which runs [beforeCompile] with each module that is
 * to compile, before its group compiles, as a test's hook of an editor's compile runs before it, and with the build's
 * cancel, which the hook can wait for. A hook that needs the module's sources asks the source module's supplier, which
 * answers a replay of its own.
 */
internal fun hookedSet(
    support: EmbeddingSupport,
    beforeCompile: (ModuleSet.SourceModule, () -> Boolean) -> Unit,
): (ModuleSet, ModuleSet.Planner) -> ModuleSetBuild =
    { set, planner ->
        support.compileModuleSet(
            set,
            object : ModuleSet.Planner {
                override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan =
                    planner.plan(turn).also {
                        if (it is ModuleSet.Plan.Compile) beforeCompile(turn.sourceModule(), planner::cancelled)
                    }

                override fun finished(done: ModuleSet.Done) = planner.finished(done)

                override fun cancelled() = planner.cancelled()
            },
        )
    }
