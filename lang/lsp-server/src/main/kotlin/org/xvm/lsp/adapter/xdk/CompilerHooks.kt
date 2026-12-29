package org.xvm.lsp.adapter.xdk

import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.asm.ErrorListener
import org.xvm.asm.ModuleRepository
import org.xvm.compiler.Source
import org.xvm.tool.ModuleInfo

/**
 * The calls of the embedding that the adapter compiles and analyzes with, each the bundled libraries' own unless a test
 * passes one that it counts, holds or fails.
 */
internal class CompilerHooks(
    /** Compiles a module from one source alone. */
    val compileSource: (Source, ModuleRepository?, ErrorListener) -> EmbeddingSupport.Compilation =
        { source, repository, errors -> XdkLibraries.support.compileModule(source, repository, errors) },
    /** Compiles a module from its source tree. */
    val compileTree: (ModuleInfo, ModuleRepository?, ErrorListener) -> EmbeddingSupport.Compilation =
        { sources, repository, errors -> XdkLibraries.support.compileModule(sources, repository, errors) },
    /** Analyzes incomplete source up to a cursor: a source alone, or as part of the source tree it is given. */
    val analyzeCursor: (Source, ModuleInfo?, Long, ModuleRepository?, ErrorListener) -> EmbeddingSupport.PartialAnalysis =
        { source, sources, cursor, repository, errors ->
            if (sources == null) {
                XdkLibraries.support.analyzeIncomplete(source, cursor, repository, errors)
            } else {
                val file = checkNotNull(XdkSources.file(source.fileName))
                XdkLibraries.support.analyzeIncomplete(sources, file, cursor, repository, errors)
            }
        },
    /** Compiles an embedded build's modules as one module set. */
    val compileSet: (ModuleSet, ModuleSet.Planner) -> ModuleSetBuild =
        { set, planner -> XdkLibraries.support.compileModuleSet(set, planner) },
)
