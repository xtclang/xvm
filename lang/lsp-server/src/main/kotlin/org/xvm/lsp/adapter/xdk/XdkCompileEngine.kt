package org.xvm.lsp.adapter.xdk

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.asm.ConstantPool
import org.xvm.asm.ErrorList
import org.xvm.asm.ErrorListener
import org.xvm.asm.ModuleStructure
import org.xvm.asm.MultiMethodStructure
import org.xvm.asm.constants.TypeInfo
import org.xvm.compiler.Parser
import org.xvm.compiler.Source
import org.xvm.compiler.Token
import org.xvm.compiler.ast.AstNode
import org.xvm.compiler.ast.TypeCompositionStatement
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.Location
import org.xvm.lsp.util.ExecutionTrace
import org.xvm.lsp.util.inSeconds
import java.io.File
import java.io.IOException
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Compiles the adapter's requests on the compiler's worker, one at a time: an editor's module with its dependency closure
 * ([compile]) and an embedded build's modules as one module set ([build]). It keeps what each project module last
 * compiled to, with the inputs that it compiled from, and may answer a module that no change since affects ([closureStep])
 * from that: a dependency of an editor's module, or any module of a build that is not a rebuild.
 *
 * What is wanted is the adapter's to say ([Control]); the engine knows neither the open documents nor the queue.
 */
internal class XdkCompileEngine(
    private val calls: CompilerCalls,
    /** Takes the declarations and uses of each module that compiles as one of its project. */
    private val navigationIndex: XdkNavigationIndex,
    private val control: Control,
) {
    /** What the adapter decides of a request that the engine compiles. */
    interface Control {
        /** Whether [request] is to stop: nothing wants it any more, or other work goes before it. */
        fun isStale(request: CompileRequest): Boolean

        /**
         * Has [store] keep a result of [request], under the adapter's lock, so that no change retires the request
         * meanwhile.
         *
         * @throws CancellationException if the request is stale; nothing is stored then
         */
        fun record(
            request: CompileRequest,
            store: () -> Unit,
        )
    }

    private val builds = ConcurrentHashMap<String, CachedBuild>()

    /** The sources that the last compile of the module [name] read, if its build is kept. */
    fun sourcesOf(name: String): XdkSources.Inputs? = builds[name]?.key?.sources

    /** The kept build of the module [name], for the heap report alone, which measures what it holds. */
    fun heapRoot(name: String): Any? = builds[name]

    /** Drops the kept builds of all modules that are not among [names]. */
    fun retain(names: Set<String>) {
        builds.keys.retainAll(names)
    }

    /** Drops every kept build. */
    fun clear() = builds.clear()

    /**
     * Capture the complete dependency closure before compiling any of it. Retain detached
     * dependency outputs; the target's analysis keeps its documents' outlines, and no tree.
     */
    fun compile(request: CompileRequest): ModuleAnalysis {
        request.problem?.let {
            return unavailableProjectModule(request.uri, request.dependencies, Diagnostic.Codes.SOURCE_GRAPH, it)
        }
        val order = request.project.buildOrder(request.scope)
        if (order.isEmpty()) {
            val analysis =
                compileOne(
                    request,
                    request.uri,
                    request.reading({ it?.inputs }) { captureSources(request) { control.isStale(request) } },
                    request.dependencies,
                )
            return if (request.duplicateOf.isEmpty()) analysis else analysis.withDiagnostic(duplicateWarning(request))
        }
        val (target, kept) =
            compileClosure(request, order, { it.uri != request.scope }) { _, analysis, _, _ ->
                analysis.diagnostics to analysis.documentUris
            }
        return target.copy(
            diagnostics = kept.flatMap { (diagnostics, _) -> diagnostics },
            dependencies = target.dependencies + order.map { it.name },
            documentUris = kept.flatMapTo(linkedSetOf()) { (_, documents) -> documents },
        )
    }

    /** Says that other module files declare [request]'s module name, which keeps all of them out of the module graph. */
    private fun duplicateWarning(request: CompileRequest): Diagnostic =
        Diagnostic(
            // the document's own URI, as the editor names it, as the module's other diagnostics have it
            Location(request.uri, 0, 0, 0, 0),
            Diagnostic.Severity.WARNING,
            "Another module file declares this module's name too: " +
                request.duplicateOf.joinToString { XdkSources.file(it)?.path ?: it } +
                ". Neither is part of the workspace's module graph, so no module can import it; each is analyzed on its own.",
            Diagnostic.Codes.SOURCE_GRAPH,
            Diagnostic.SOURCE,
        )

    fun captureSources(
        request: CompileRequest,
        cancelled: () -> Boolean,
    ): XdkSources? =
        XdkSources
            .file(request.scope)
            ?.takeIf {
                it.isFile ||
                    it != XdkSources.file(request.uri) ||
                    File(it.parentFile, it.nameWithoutExtension).isDirectory
            }?.let { root ->
                val resources =
                    request.project.modules.values
                        .firstOrNull { it.root == root }
                        ?.resourceFiles
                XdkSources.capture(root, request.overlays, resources, cancelled)
            }

    /**
     * Compiles [order], a dependency-ordered closure, from one capture of its sources. A module whose
     * sources match an earlier compile, and which no change in its dependencies since affects, is answered from that
     * compile when [reusable] allows it. [keep] takes what the caller keeps of each module's outcome, in order, so
     * dependency trees are released as the fold moves on.
     *
     * @return the last module's analysis, and what [keep] took of each module
     */
    private fun <T> compileClosure(
        request: CompileRequest,
        order: List<XdkSourceModule>,
        reusable: (XdkSourceModule) -> Boolean,
        keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
    ): Pair<ModuleAnalysis, List<T>> {
        val captured = captureClosure(request, order)
        // A source-owned module must never fall back to an older host-supplied binary.
        val start = Closure<T>(request.dependencies.modules.filterKeys { it !in request.project.modules }, emptyList(), null)
        val done =
            order.fold(start) { closure, module ->
                if (control.isStale(request)) throw CancellationException()
                val sources = captured.getValue(module)
                val (analysis, reused) = compileInClosure(request, module, sources, closure.artifacts, reusable)
                Closure(
                    analysis.artifact?.let { closure.artifacts + (module.name to it) } ?: closure.artifacts,
                    closure.kept + keep(module, analysis, reused, sources.getOrNull()),
                    analysis,
                )
            }
        return checkNotNull(done.last) { "An empty closure has no module to compile" } to done.kept
    }

    /** Captures the sources of every module of [order], a closure, before any of it compiles. */
    private fun captureClosure(
        request: CompileRequest,
        order: List<XdkSourceModule>,
    ): Map<XdkSourceModule, Result<XdkSources>> =
        request.reading(
            { reads ->
                reads.entries
                    .firstOrNull { it.key.uri == request.scope }
                    ?.value
                    ?.getOrNull()
                    ?.inputs
            },
        ) {
            order.associateWith { module ->
                try {
                    Result.success(
                        XdkSources.capture(module.root, request.overlays, module.resourceFiles) {
                            control.isStale(request)
                        },
                    )
                } catch (failure: IOException) {
                    Result.failure(failure)
                }
            }
        }

    /**
     * Compiles [order], a dependency-ordered closure, for an embedded build, as [compileClosure] does for an editor's
     * compile, but in one call of the embedding's module-set compile: each module compiles against what the modules
     * before it compiled to, in memory, and the embedding orders them by their imports. The server still decides each
     * module's turn as [compileInClosure] does: a module that lacks a declared dependency is skipped, one whose
     * sources match an earlier compile, and which no change in its dependencies since affects, is answered from it when
     * [reusable] allows, and every outcome is recorded for later reuse. A module whose sources cannot be read is not in
     * the set; it reports why.
     *
     * @return what [keep] took of each module, in [order]
     */
    fun <T> build(
        request: CompileRequest,
        order: List<XdkSourceModule>,
        reusable: (XdkSourceModule) -> Boolean,
        keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
    ): List<T> {
        val captured = captureClosure(request, order)
        // a source-owned module must never fall back to an older host-supplied binary
        val artifacts = request.dependencies.modules.filterKeys { it !in request.project.modules }
        // a closure that earlier compiles answer whole needs no call, which would load every module's
        // sources before it plans any
        upToDate(request, order, captured, artifacts, reusable)?.let { answered ->
            return answered.map { (step, analysis) ->
                recordStep(request, step, analysis)
                keep(step.module, analysis, true, step.sources)
            }
        }
        return EmbeddedBuild(request, order, captured, artifacts, reusable, keep).compile()
    }

    /**
     * One embedded build's module-set call, as [build] describes it, and the planner of its modules' turns: the
     * source modules of [order] whose [captured] sources could be read, and what [keep] takes of each module.
     */
    private inner class EmbeddedBuild<T>(
        private val request: CompileRequest,
        private val order: List<XdkSourceModule>,
        private val captured: Map<XdkSourceModule, Result<XdkSources>>,
        // what the modules after each one compile against: the binary dependencies, then what each module compiled to
        private var artifacts: Map<String, XdkDependency>,
        private val reusable: (XdkSourceModule) -> Boolean,
        private val keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
    ) : ModuleSet.Planner {
        private val kept = HashMap<String, T>()
        private val turns = IdentityHashMap<ModuleSet.SourceModule, BuildTurn>()
        private val planned = IdentityHashMap<ModuleSet.SourceModule, Planned>()

        /** Makes the call, and answers what [keep] took of each module, in [order]. */
        fun compile(): List<T> {
            // the binary dependencies, which every module of the set sees and may import, as in a compile of its own; Gradle
            // gives each source set only those of its own module path, which the server does not tell apart
            val binaryNames = artifacts.keys.toSet()
            val sourceModules =
                order.mapNotNull { module ->
                    captured.getValue(module).getOrNull()?.let { sources ->
                        val heard = ErrorList()
                        // the call asks for a fresh replay of the captured sources, which it owns and drops with the module's
                        // group, and the server keeps the captured sources, from which it answers, and the compilation it is
                        // handed; each module sees the project modules of its configured closure, as Gradle's build of it
                        // does, and the binary dependencies
                        val visible = request.project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name } + binaryNames
                        ModuleSet.SourceModule({ sources.freshCompilationInput() }, heard, ModuleSet.Visibility.only(visible)).also {
                            turns[it] = BuildTurn(module, sources, heard)
                        }
                    }
                }

            val binaries = XdkDependencies(artifacts.values.toList()).open()
            val build =
                calls.compileSet(
                    request.scope,
                    ModuleSet(sourceModules, binaries.repository, ModuleSet.Options.DEFAULT),
                    this,
                )
            // the server keeps no module where the embedding has none
            build.outcomes().forEach { outcome ->
                val module = turns.getValue(outcome.sourceModule()).module
                check(outcome.status().hasModule() || module.name !in artifacts) {
                    "The embedded build kept an artifact of ${module.name}, which ended ${outcome.status()}"
                }
            }
            // the modules whose sources could not be read, which need nothing that was compiled
            order.filter { it.name !in kept }.forEach { module ->
                val step = closureStep(request, module, captured.getValue(module), artifacts, reusable)
                finish(step, checkNotNull(uncompiledAnalysis(step)) { "${module.name} was neither built nor unreadable" }, false)
            }
            return order.map { kept.getValue(it.name) }
        }

        // the client's cancel, or the server's close, cancels the call, whose modules that have not compiled then end
        // CANCELLED; an edit does not
        override fun cancelled() = control.isStale(request)

        override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan {
            if (control.isStale(request)) throw CancellationException()
            val state = turns.getValue(turn.sourceModule())
            val step = closureStep(request, state.module, Result.success(state.sources), artifacts, reusable)
            planned[turn.sourceModule()] = Planned(step, TimeSource.Monotonic.markNow(), heapInUse())
            return when {
                step.missing.isNotEmpty() -> ModuleSet.Plan.SKIP

                step.cached != null ->
                    step.cached.artifact?.let { ModuleSet.Plan.reuse(it.bytes()) }
                        ?: ModuleSet.Plan.SKIP

                else -> ModuleSet.Plan.COMPILE
            }
        }

        override fun finished(done: ModuleSet.Done) {
            val state = turns.getValue(done.outcome().sourceModule())
            // a module that the embedding skipped for a failed dependency was never planned, nor was one that
            // failed before its turn, as when its sources did not load or it imports a module it may not see
            val plan =
                planned[done.outcome().sourceModule()]
                    ?: Planned(
                        closureStep(request, state.module, Result.success(state.sources), artifacts, reusable),
                        TimeSource.Monotonic.markNow(),
                        heapInUse(),
                    )
            val analysis = builtAnalysis(request, state, plan, done)
            finish(plan.step, analysis, done.outcome().status() == ModuleSetBuild.Status.REUSED)
        }

        private fun finish(
            step: ClosureStep,
            analysis: ModuleAnalysis,
            reused: Boolean,
        ) {
            recordStep(request, step, analysis)
            analysis.artifact?.let { artifacts = artifacts + (step.module.name to it) }
            kept[step.module.name] = keep(step.module, analysis, reused, step.sources)
        }
    }

    /**
     * The analysis of a module of an embedded build, as the embedding's outcome in [done] says, never an earlier
     * compile's in place of what the embedding did: what it compiled or failed to compile, the earlier compile it
     * reused, the dependencies whose failure skipped it, or the server's own skip of its [plan]'s step. Each module sees
     * only the project modules of its configured closure and the binary dependencies, which its source module says, so
     * an import of a project module that its configuration does not declare fails as Gradle's build does, and nothing it
     * links is outside its reuse key.
     */
    private fun builtAnalysis(
        request: CompileRequest,
        turn: BuildTurn,
        plan: Planned,
        done: ModuleSet.Done,
    ): ModuleAnalysis {
        val step = plan.step
        val outcome = done.outcome()
        return when (outcome.status()) {
            ModuleSetBuild.Status.COMPILED, ModuleSetBuild.Status.FAILED -> {
                val built = checkNotNull(done.compilation()) { "The embedding compiled ${turn.module.name} without its compilation" }
                analyzeCompiled(
                    request,
                    step.uri,
                    turn.sources,
                    step.inputs,
                    turn.module.name,
                    // the listener the compile logged to, which the semantic views' phase logs to as well and
                    // stops on once the request is stale, as compileOne's does: the embedding's own no longer
                    // asks the planner once it gave the module to finished(); and the file the embedding wrote
                    // the module to, which is the artifact
                    Compiled(
                        built,
                        turn.heard,
                        ErrorListener.cancellable(done.errs()) { control.isStale(request) },
                        step.inputs.open(),
                        plan.started,
                        plan.heapBefore,
                        outcome.file()?.bytes(),
                    ),
                )
            }

            ModuleSetBuild.Status.REUSED ->
                checkNotNull(
                    uncompiledAnalysis(step),
                ) { "${turn.module.name} was reused without its earlier compile" }

            // its listener asks to stop only once the request is stale
            ModuleSetBuild.Status.CANCELLED -> throw CancellationException()

            ModuleSetBuild.Status.SKIPPED -> {
                val failed = outcome.failedDependencies()
                when {
                    // the server's own skip, from its plan: a lacking dependency, or an earlier compile's failure
                    failed.isEmpty() -> checkNotNull(uncompiledAnalysis(step)) { "${turn.module.name} was skipped unplanned" }

                    else -> {
                        val unavailable = step.missing.ifEmpty { failed.toList() }
                        unavailableProjectModule(
                            step.uri,
                            step.inputs,
                            Diagnostic.Codes.DEPENDENCY_FAILED,
                            "Dependencies unavailable: ${unavailable.joinToString()}",
                            turn.sources.documentUris,
                            structure = turn.sources,
                        )
                    }
                }
            }
        }
    }

    /** A module's turn in an embedded build: its sources and the diagnostics heard of it. */
    private class BuildTurn(
        val module: XdkSourceModule,
        val sources: XdkSources,
        val heard: ErrorList,
    )

    /** What a module's plan in an embedded build found, its [step], and when and at what heap its compile started. */
    private class Planned(
        val step: ClosureStep,
        val started: TimeMark,
        val heapBefore: Long,
    )

    /**
     * The steps of a closure that earlier compiles answer whole, each with its analysis, when
     * [reusable] allows: every module's sources were read, it lacks no declared dependency, and its earlier compile
     * left an artifact, which the modules after it compile against; null if any module is to be compiled or skipped.
     */
    private fun upToDate(
        request: CompileRequest,
        order: List<XdkSourceModule>,
        captured: Map<XdkSourceModule, Result<XdkSources>>,
        artifacts: Map<String, XdkDependency>,
        reusable: (XdkSourceModule) -> Boolean,
    ): List<Pair<ClosureStep, ModuleAnalysis>>? {
        var known = artifacts
        return order.map { module ->
            val step = closureStep(request, module, captured.getValue(module), known, reusable)
            val analysis = step.cached?.takeIf { step.sources != null && step.missing.isEmpty() }?.let { uncompiledAnalysis(step) }
            val artifact = analysis?.artifact ?: return null
            known = known + (module.name to artifact)
            step to analysis
        }
    }

    /** A closure compiled so far: the artifacts its next modules compile against, what was kept, the last analysis. */
    private data class Closure<T>(
        val artifacts: Map<String, XdkDependency>,
        val kept: List<T>,
        val last: ModuleAnalysis?,
    )

    /**
     * Compiles [module] of a closure, from its [captured] sources, against the closure's [artifacts], or answers from
     * an earlier compile that still holds when [reusable] allows it, and records the outcome for later reuse.
     *
     * @return the module's analysis, and whether it was the earlier compile's
     */
    private fun compileInClosure(
        request: CompileRequest,
        module: XdkSourceModule,
        captured: Result<XdkSources>,
        artifacts: Map<String, XdkDependency>,
        reusable: (XdkSourceModule) -> Boolean,
    ): Pair<ModuleAnalysis, Boolean> {
        val step = closureStep(request, module, captured, artifacts, reusable)
        val analysis = uncompiledAnalysis(step) ?: compileOne(request, step.uri, step.sources, step.inputs, module.name)
        recordStep(request, step, analysis)
        return analysis to (step.cached != null)
    }

    /**
     * Where [module]'s turn in a closure starts: its sources' URI, the closure's [artifacts] it compiles against, the
     * declared dependencies it lacks, and the earlier compile that may answer it: one of the same sources, against the
     * same dependencies or ones whose API is the same ([keeps]).
     */
    private class ClosureStep(
        val module: XdkSourceModule,
        val uri: String,
        val captured: Result<XdkSources>,
        val inputs: XdkDependencies,
        val missing: List<String>,
        val key: BuildKey?,
        val cached: CachedBuild?,
    ) {
        val sources: XdkSources? get() = captured.getOrNull()
    }

    private fun closureStep(
        request: CompileRequest,
        module: XdkSourceModule,
        captured: Result<XdkSources>,
        artifacts: Map<String, XdkDependency>,
        reusable: (XdkSourceModule) -> Boolean,
    ): ClosureStep {
        val closure = request.project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name }
        val inputs =
            XdkDependencies(
                artifacts.filterKeys { it !in request.project.modules || it in closure }.values.toList(),
            )
        val sources = captured.getOrNull()
        val uri = sources?.uri(module.root) ?: module.uri
        val missing =
            module.dependencies.filter { it !in artifacts && it !in XdkLibraries.moduleNames }
        val key =
            sources?.let {
                BuildKey(it.inputs, inputs.modules.mapValues { (_, artifact) -> artifact.revision })
            }
        // a module that shared its name with another one failed for the other's source, which its key does not have
        val cached =
            builds[module.name]?.takeIf {
                key != null && it.key.sources == key.sources && reusable(module) &&
                    it.diagnostics.none { diagnostic -> diagnostic.code == EmbeddingSupport.ERR_DUPLICATE_MODULE } &&
                    (it.key == key || keeps(module, it, inputs, closure))
            }
        return ClosureStep(module, uri, captured, inputs, missing, key, cached)
    }

    /**
     * Whether [module] would compile to the same against [inputs] as in its [earlier] compile, whose sources are the
     * same: that compile succeeded, and the API of every module that changed since, all of its [closure], is as it was
     * ([XdkDependency.api]), as Gradle decides it. A module that another set of dependencies, or a changed binary one,
     * is given to compiles again.
     */
    private fun keeps(
        module: XdkSourceModule,
        earlier: CachedBuild,
        inputs: XdkDependencies,
        closure: Set<String>,
    ): Boolean {
        val before = earlier.dependencies
        if (earlier.artifact == null || before.keys != inputs.modules.keys) return false
        val changed = inputs.modules.filter { (name, artifact) -> before.getValue(name).revision != artifact.revision }
        val affecting =
            changed.filter { (name, artifact) ->
                name !in closure || artifact.api.let { it == null || it != before.getValue(name).api }
            }
        logger.debug("compile: {} after {} changed: the API changed of {}", module.name, changed.keys, affecting.keys)
        return affecting.isEmpty()
    }

    /** The analysis of a [step] that compiles nothing: unreadable sources, a lacking dependency, or a matching earlier compile; else null. */
    private fun uncompiledAnalysis(step: ClosureStep): ModuleAnalysis? {
        val sources = step.sources
        return when {
            sources == null -> {
                val reason = step.captured.exceptionOrNull()?.message
                unavailableProjectModule(
                    step.uri,
                    step.inputs,
                    Diagnostic.Codes.SOURCE_UNAVAILABLE,
                    "Cannot read source for ${step.module.name}: $reason",
                )
            }

            step.missing.isNotEmpty() -> {
                unavailableProjectModule(
                    step.uri,
                    step.inputs,
                    Diagnostic.Codes.DEPENDENCY_FAILED,
                    "Dependencies unavailable: ${step.missing.joinToString()}",
                    sources.documentUris,
                    structure = sources,
                )
            }

            step.cached != null -> {
                ModuleAnalysis(
                    documents = emptyMap(),
                    diagnostics = step.cached.diagnostics,
                    dependencies = emptySet(),
                    succeeded = step.cached.artifact != null,
                    dependencySources = emptyMap(),
                    inputs = step.inputs,
                    artifact = step.cached.artifact,
                    documentUris = step.cached.documentUris,
                )
            }

            else -> null
        }
    }

    /** Records the outcome of [step] for later reuse, unless the request is stale. */
    private fun recordStep(
        request: CompileRequest,
        step: ClosureStep,
        analysis: ModuleAnalysis,
    ) {
        control.record(request) {
            // what the closure read of the module, which the module's open with its file's text is judged against
            // (XdkAdapter's opensUnchanged): its sources, or nothing, as of a root that a move had not put in place yet, which its
            // consumer's analysis then compiled against no artifact of it
            builds[step.module.name] =
                CachedBuild(
                    step.key ?: BuildKey(XdkSources.Inputs.NONE, step.inputs.modules.mapValues { (_, artifact) -> artifact.revision }),
                    // a module that did not compile is compared by its key alone
                    step.inputs.modules
                        .takeIf { analysis.artifact != null }
                        .orEmpty(),
                    analysis.artifact,
                    analysis.diagnostics,
                    analysis.documentUris,
                )
        }
    }

    /** The exact source inputs and dependency revisions of a compile, whose outcome answers one of the same without more. */
    private data class BuildKey(
        val sources: XdkSources.Inputs,
        val dependencies: Map<String, String>,
    )

    /**
     * Reusable build output and diagnostics indexed by the exact inputs that give them, with the [dependencies] of those
     * inputs, whose APIs a later compile's are compared with; none for a module that did not compile.
     */
    private data class CachedBuild(
        val key: BuildKey,
        val dependencies: Map<String, XdkDependency>,
        val artifact: XdkDependency?,
        val diagnostics: List<Diagnostic>,
        val documentUris: Set<String>,
    )

    /**
     * A module that cannot be compiled reports only why. With readable [structure] it keeps syntax-only
     * views, outline, folding and selection, from parsing each source alone, which needs no dependency;
     * semantic views stay absent rather than guess at a module that did not compile.
     */
    private fun unavailableProjectModule(
        uri: String,
        inputs: XdkDependencies,
        code: String,
        message: String,
        documents: Set<String> = setOf(uri),
        structure: XdkSources? = null,
    ): ModuleAnalysis {
        val diagnostics = listOf(Diagnostic(Location(uri, 0, 0, 0, 0), Diagnostic.Severity.ERROR, message, code, Diagnostic.SOURCE))
        return ModuleAnalysis(
            documents = structure?.let { structuralViews(it, diagnostics) }.orEmpty(),
            diagnostics = diagnostics,
            dependencies = emptySet(),
            succeeded = false,
            dependencySources = emptyMap(),
            inputs = inputs,
            documentUris = documents,
        )
    }

    /** Parse errors are not reported: the module's own diagnostic already says why it was not compiled. */
    private fun structuralViews(
        sources: XdkSources,
        diagnostics: List<Diagnostic>,
    ): Map<String, Analysis> =
        sources.inputs.text.entries.associate { (file, text) ->
            val uri = sources.uri(file)
            val ast =
                ExecutionTrace.api("Parser.parseSource(structure)", uri) {
                    runCatching { Parser(Source(text, file.path), ErrorList(MAX_STRUCTURE_ERRORS)).parseSource() }.getOrNull()
                }
            uri to Analysis(diagnostics.filter { it.location.uri == uri }, XdkSymbols.of(uri, ast), ast?.let(XdkAst::outline))
        }

    /** Compile and copy all source views on the single worker. */
    private fun compileOne(
        request: CompileRequest,
        uri: String,
        sources: XdkSources?,
        inputs: XdkDependencies,
        moduleName: String? = null,
    ): ModuleAnalysis {
        val heard = ErrorList()
        val errs = ErrorListener.cancellable(heard) { control.isStale(request) }
        val source = Source(request.overlays[uri].orEmpty(), uri)
        val dependencies = inputs.open()
        val started = TimeSource.Monotonic.markNow()
        val heapBefore = heapInUse()
        val compilation =
            if (sources == null) {
                calls.compileSource(source, dependencies.repository, errs)
            } else {
                calls.compileTree(sources.freshCompilationInput(), dependencies.repository, errs)
            }
        return analyzeCompiled(
            request,
            uri,
            sources,
            inputs,
            moduleName,
            Compiled(compilation, heard, errs, dependencies, started, heapBefore),
        )
    }

    /**
     * What one module's compile produced, with what its analysis needs: the diagnostics heard, the listener that heard
     * them, the dependencies opened for it, when and at what heap it started, and for a module of an embedded build that
     * compiled, the bytes the build wrote it to.
     */
    private class Compiled(
        val compilation: EmbeddingSupport.Compilation,
        val heard: ErrorList,
        val errs: ErrorListener,
        val dependencies: XdkDependencies.Open,
        val started: TimeMark,
        val heapBefore: Long,
        val emitted: ByteArray? = null,
    )

    /** Copy all source views of a module's [compiled] compile on the single worker, as [compileOne] does once it compiled. */
    private fun analyzeCompiled(
        request: CompileRequest,
        uri: String,
        sources: XdkSources?,
        inputs: XdkDependencies,
        moduleName: String?,
        compiled: Compiled,
    ): ModuleAnalysis {
        val compilation = compiled.compilation
        val heard = compiled.heard
        val errs = compiled.errs
        val dependencies = compiled.dependencies
        val started = compiled.started
        val heapBefore = compiled.heapBefore
        val source = Source(request.overlays[uri].orEmpty(), uri)
        if (control.isStale(request)) throw CancellationException()
        if (sources != null && !sources.resourcesCurrent { control.isStale(request) }) {
            throw CancellationException()
        }
        val footprint =
            ExecutionTrace.api("EmbeddingSupport.footprint", request.uri) {
                XdkLibraries.support.footprint(compilation)
            }
        logger.info(
            "compile: scope={} in {}, heap {} -> {} [{}]",
            request.scope,
            started.elapsedNow().inSeconds(),
            megabytes(heapBefore),
            megabytes(heapInUse()),
            footprint,
        )
        val roots =
            buildMap {
                compilation.sourceTrees().forEach { putAll(XdkAst.rootsBySource(it)) }
            }
        val library = XdkLibrarySources.isCopy(request.scope)
        val semantics =
            compilation.compiledSemantics(
                dependencies,
                errs,
                navigation = moduleName != null && !library,
                library = library,
                emitted = compiled.emitted,
            )
        val navigation = semantics.navigation
        val views = semantics.models
        val sourceUris = sources?.sourceUris ?: roots.keys.associateWith { it }
        val fallback = if (sources == null) source else Source("", sources.uri(sources.sourceFile))
        val declarations = XdkAst.declarationLocations(compilation.sourceTrees(), sourceUris)
        val diagnostics = heard.errors.map { it.toDiagnostic(fallback, sourceUris, declarations) }
        val documentUris = sources?.documentUris ?: setOf(uri)
        val moduleStructure = roots.values.firstNotNullOfOrNull(::moduleDeclaration)?.component as? ModuleStructure
        val entryMethods = moduleStructure?.let { entryMethodsOf(it, compilation.succeeded()) }.orEmpty()
        val tests =
            moduleStructure?.let { structure ->
                ConstantPool.withPool(structure.constantPool).use { XdkTests.of(structure, compilation.sourceTrees(), declarations) }
            }
        val documents =
            documentUris.associateWith { uri ->
                val sourceName = sourceUris.entries.firstOrNull { it.value == uri }?.key ?: uri
                val ast = roots[sourceName]
                Analysis(
                    diagnostics.filter { it.location.uri == uri },
                    XdkSymbols.of(uri, ast),
                    ast?.let(XdkAst::outline),
                    views.firstOrNull { it.sourceName == sourceName },
                )
            }
        val dependencySources =
            dependencies.declarations.values
                .mapNotNull { declaration ->
                    val name = declaration.location.sourceName ?: return@mapNotNull null
                    val uri = XdkSources.sourceUri(name)
                    uri?.let { name to it }
                }.toMap()
        val artifact = semantics.artifact?.takeIf { moduleName != null }
        if (artifact != null && artifact.module != moduleName) {
            return unavailableProjectModule(
                uri,
                inputs,
                Diagnostic.Codes.PROJECT_MODULE,
                "Expected module $moduleName, found ${artifact.module}",
                documentUris,
            )
        }
        if (navigation != null && artifact != null && sources != null) {
            control.record(request) {
                navigationIndex.record(
                    request.project.modules
                        .getValue(artifact.module)
                        .uri,
                    XdkNavigationIndex.Build(
                        XdkNavigationIndex.Key(
                            artifact.module,
                            sources.inputs.unaliased(),
                            inputs.modules.mapValues { it.value.revision },
                        ),
                        navigation,
                        artifact,
                    ),
                )
            }
        }
        return ModuleAnalysis(
            documents = documents,
            diagnostics = diagnostics,
            dependencies =
                compilation
                    .file()
                    ?.moduleIds()
                    ?.mapTo(linkedSetOf()) { it.name }
                    .orEmpty(),
            succeeded = compilation.succeeded(),
            dependencySources = dependencySources,
            inputs = inputs,
            artifact = artifact,
            sourceInputs = sources?.inputs,
            sourceTexts =
                sources
                    ?.inputs
                    ?.text
                    ?.entries
                    ?.associate { (file, text) -> file.path to text }
                    ?: mapOf(uri to request.overlays.getValue(uri)),
            entryMethods = entryMethods,
            tests = tests,
        )
    }

    private fun moduleDeclaration(node: AstNode): TypeCompositionStatement? =
        if (node is TypeCompositionStatement && node.category.id == Token.Id.MODULE) {
            node
        } else {
            node.childNodes().firstNotNullOfOrNull(::moduleDeclaration)
        }

    /**
     * Entry methods the runner can call in [module]: a `run` method, not a function, with at most one
     * required parameter. A module that [compiled] is asked through its type, which includes the methods
     * its annotations contribute, as the runner finds them; one that did not offers the `run` it declares,
     * so its run reports why it cannot start. Runs on the compiler worker, which owns the module's
     * structures.
     */
    private fun entryMethodsOf(
        module: ModuleStructure,
        compiled: Boolean,
    ): List<String> {
        val runs =
            if (compiled) {
                ConstantPool.withPool(module.constantPool).use {
                    val info =
                        ExecutionTrace.api("TypeConstant.ensureTypeInfo(entry-methods)") {
                            module.identityConstant.type.ensureTypeInfo(ErrorList())
                        }
                    info.findMethods("run", -1, TypeInfo.MethodKind.Method).mapNotNull { info.getMethodById(it)?.head?.methodStructure }
                }
            } else {
                (module.getChild("run") as? MultiMethodStructure)?.methods().orEmpty()
            }
        return if (runs.any { !it.isFunction && it.requiredParamCount <= 1 }) listOf("run") else emptyList()
    }

    private companion object {
        /** Enough to keep parsing past ordinary mistakes; structural views do not report them. */
        const val MAX_STRUCTURE_ERRORS = 100

        val logger: Logger = LoggerFactory.getLogger(XdkCompileEngine::class.java)
    }
}
