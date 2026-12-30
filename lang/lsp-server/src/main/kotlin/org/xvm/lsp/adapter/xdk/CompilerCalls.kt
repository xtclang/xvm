package org.xvm.lsp.adapter.xdk

import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.asm.ErrorListener
import org.xvm.asm.ModuleRepository
import org.xvm.compiler.Source
import org.xvm.lsp.util.ExecutionTrace
import org.xvm.tool.ModuleInfo

/** All normal, dependency and refactoring-proof compilations cross this timed boundary. */
internal class CompilerCalls(
    private val hooks: CompilerHooks,
) {
    fun compileSource(
        source: Source,
        repository: ModuleRepository?,
        errors: ErrorListener,
    ): EmbeddingSupport.Compilation =
        ExecutionTrace.api("EmbeddingSupport.compileModule(source)", source.fileName) {
            hooks.compileSource(source, repository, errors)
        }

    fun compileTree(
        sources: ModuleInfo,
        repository: ModuleRepository?,
        errors: ErrorListener,
    ): EmbeddingSupport.Compilation =
        ExecutionTrace.api(
            "EmbeddingSupport.compileModule(tree)",
            sources.sourceFile.toURI().toString(),
        ) {
            hooks.compileTree(sources, repository, errors)
        }

    fun analyzeCursor(
        source: Source,
        sources: ModuleInfo?,
        cursor: Long,
        repository: ModuleRepository?,
        errors: ErrorListener,
    ): EmbeddingSupport.PartialAnalysis =
        ExecutionTrace.api("EmbeddingSupport.analyzeIncomplete", source.fileName) {
            hooks.analyzeCursor(source, sources, cursor, repository, errors)
        }

    /** An embedded build's compile of its modules, as one module set, which [scope] names in the trace. */
    fun compileSet(
        scope: String,
        set: ModuleSet,
        planner: ModuleSet.Planner,
    ): ModuleSetBuild =
        ExecutionTrace.api("EmbeddingSupport.compileModuleSet", scope) {
            hooks.compileSet(set, planner)
        }
}
