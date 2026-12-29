package org.xvm.lsp.adapter.xdk

import org.xvm.asm.Constant
import org.xvm.asm.ErrorList
import org.xvm.compiler.Lexer
import org.xvm.compiler.Source
import org.xvm.compiler.Token
import org.xvm.lsp.adapter.Position
import org.xvm.lsp.adapter.Range
import org.xvm.lsp.adapter.TextEdit
import org.xvm.lsp.adapter.WorkspaceEdit
import org.xvm.lsp.util.ExecutionTrace
import java.util.IdentityHashMap
import java.util.UUID

/** Worker-only edit planning and binding comparison. Compiler constants never escape this proof. */
internal object XdkRename {
    private val newlines = Regex("\\r\\n|\\r|\\n")

    private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")

    /** Every unproven identity, as [erased] makes it. */
    private val UNPROVEN = ProofIdentity.Unproven(UUID(0, 0))

    /** Replacement text and offsets in the original source, before any edits are applied. */
    data class Edit(
        val start: Int,
        val end: Int,
        val text: String,
    )

    /** Exact source text moved into an edit; old references must follow it during proof. */
    data class Relocation(
        val start: Int,
        val end: Int,
        val destination: Edit,
        val contentOffset: Int,
    )

    /**
     * Source snapshots, text edits and file moves for a trial refactoring. Also translates source locations
     * so bindings can be compared across the original and proposed compilations.
     */
    class Plan(
        val original: Map<String, String>,
        val edits: Map<String, List<Edit>>,
        val moves: Map<String, String> = emptyMap(),
        private val relocations: Map<String, List<Relocation>> = emptyMap(),
        val qualifications: Map<String, List<Edit>> = emptyMap(),
        val imports: Map<String, List<Edit>> = emptyMap(),
    ) {
        init {
            require(qualifications.all { (source, changes) -> changes.all { it in edits[source].orEmpty() } })
            require(imports.all { (source, changes) -> changes.all { it.start == it.end && it in edits[source].orEmpty() } })
            relocations.forEach { (source, moved) ->
                moved.forEach { relocation ->
                    val insertion = relocation.destination
                    require(insertion in edits[source].orEmpty())
                    require(relocation.start < relocation.end)
                    require(
                        original.getValue(source).substring(relocation.start, relocation.end) ==
                            insertion.text.substring(
                                relocation.contentOffset,
                                relocation.contentOffset + relocation.end - relocation.start,
                            ),
                    ) { "A relocation must preserve the exact original text" }
                }
                require(moved.sortedBy { it.start }.zipWithNext().all { (first, next) -> first.end < next.start })
            }
        }

        val proposed =
            original.entries.associate { (source, text) ->
                sourceAfter(source) to
                    edits[source]
                        .orEmpty()
                        .sortedWith(compareByDescending<Edit> { it.start }.thenByDescending { it.end })
                        .fold(text) { value, edit ->
                            value.replaceRange(edit.start, edit.end, edit.text)
                        }
            }

        fun sourceAfter(source: String): String = moves[source] ?: source

        fun map(
            source: String,
            offset: Int,
        ): Int? {
            val edits = edits[source].orEmpty()
            relocations[source].orEmpty().firstOrNull { offset in it.start..it.end }?.let { moved ->
                val preceding = edits.filter { it != moved.destination && it.end <= moved.destination.start }
                return moved.destination.start + preceding.sumOf { it.text.length - (it.end - it.start) } +
                    moved.contentOffset + offset - moved.start
            }
            if (edits.any { offset > it.start && offset < it.end }) return null
            return offset +
                edits.filter { it.end <= offset }.sumOf { it.text.length - (it.end - it.start) }
        }

        /** Translate a written position to the proposed text of the same source file. */
        fun mapPosition(
            source: String,
            at: SemanticModel.Position,
        ): SemanticModel.Position? {
            val original = original[source] ?: return null
            val changed = proposed[source] ?: return null
            val offset = offset(original, at)?.let { map(source, it) } ?: return null
            val mapped = position(changed, offset)
            return SemanticModel.Position(mapped.line, mapped.column)
        }

        fun textEdits(source: String): List<TextEdit> =
            // Keep prefix insertions separate for binding translation, but combine an insertion
            // and a renamed token at the same position for clients requiring disjoint edits.
            edits[source]
                .orEmpty()
                .groupBy { it.start }
                .values
                .map { sameStart ->
                    val ordered = sameStart.sortedBy { it.end }
                    require(ordered.dropLast(1).all { it.start == it.end })
                    Edit(ordered.first().start, ordered.last().end, ordered.joinToString("") { it.text })
                }.map { edit ->
                    val text = original.getValue(source)
                    TextEdit(Range(position(text, edit.start), position(text, edit.end)), edit.text)
                }

        /**
         * The versioned edit of these changes, each source's by the URI that [uri] gives it, with the text that each
         * source's changes were computed against, which the client checks before it applies them, and the [renames] to
         * make after them.
         */
        inline fun workspaceEdit(
            renames: Map<String, String> = emptyMap(),
            uri: (String) -> String,
        ): WorkspaceEdit {
            val documents = edits.keys.associateWith(uri)
            return WorkspaceEdit(
                documents.entries.associate { (source, document) -> document to textEdits(source) },
                versioned = true,
                renames = renames,
                texts = documents.entries.associate { (source, document) -> document to original.getValue(source) },
            )
        }

        fun callStart(
            source: String,
            offset: Int,
        ): Int? {
            val mapped = map(source, offset) ?: return null
            val prefix = qualifications[source].orEmpty().singleOrNull { it.start == offset } ?: return mapped
            val start = mapped - if (prefix.start == prefix.end) prefix.text.length else 0
            return start + (XdkQualifiedName.leadingTrivia(prefix.text) ?: return null)
        }
    }

    /** Rename the written type/module owning this file, before proving its final destination. */
    fun fileNamePlan(
        facts: CompilerRenameFacts,
        texts: Map<String, String>,
        source: String,
        oldName: String,
        newName: String,
    ): Plan? {
        if (!identifier(newName)) return null
        if (oldName == newName) return Plan(texts, emptyMap())
        // Consumer snapshots carry their own symbol IDs for this same declaration. Select the
        // declaring model here, then collect all equivalent consumer identities below.
        val symbol =
            facts.models.singleOrNull { it.sourceName == source }?.symbols?.singleOrNull {
                it.declarationSource == source && it.name == oldName && it.declaration != null &&
                    it.kind in setOf(SemanticModel.SymbolKind.TYPE, SemanticModel.SymbolKind.MODULE)
            } ?: return null
        val target = facts.constants[symbol.id] ?: return null
        val at = requireNotNull(symbol.declaration).start
        return plan(facts, texts, source, at.line, at.column, newName, facts.constants.filterValues { it == target }.keys)
    }

    /** Same-position prefix insertion plus token replacement is ordered, not overlapping. */
    fun disjoint(edits: List<Edit>): Boolean =
        edits.sortedWith(compareBy({ it.start }, { it.end })).zipWithNext().all { (first, next) ->
            first.end <= next.start && (first.start != next.start || (first.end == first.start && next.end > next.start))
        }

    fun plan(
        facts: CompilerRenameFacts,
        texts: Map<String, String>,
        source: String,
        line: Int,
        column: Int,
        name: String,
        targets: Set<SemanticModel.SymbolId>? = null,
    ): Plan? {
        if (!identifier(name) || facts.models.any { it.status != SemanticModel.Status.COMPLETE }) {
            return null
        }
        val model = facts.models.singleOrNull { it.sourceName == source } ?: return null
        val target =
            model.symbolAt(line, column)?.takeIf { it.renameable || it.id in targets.orEmpty() }
                ?: return null
        if (
            target.kind == SemanticModel.SymbolKind.MODULE &&
            model.occurrenceAt(line, column)?.name != target.name
        ) {
            return null
        }
        val selected = targets ?: setOf(target.id)
        if (
            facts.models
                .flatMap { it.symbols }
                .filter { it.id in selected }
                .all { it.name == name }
        ) {
            return Plan(texts, emptyMap())
        }
        val identities =
            facts.constants
                .filterKeys(selected::contains)
                .values
                .toSet()
        val imports = facts.typeNames.filter { it.imported && it.target in identities }.groupBy { it.location.sourceName }
        val edits =
            facts.models
                .filter { it.sourceName != null }
                .associate { view ->
                    val sourceName = view.sourceName ?: return null
                    val text = texts[sourceName] ?: return null
                    val aliases = view.imports.flatMap { it.uses + it.declaration }.toSet()
                    // an import's last name, and the packages before it
                    val imported =
                        imports[sourceName].orEmpty().map { it.terminal } +
                            view.importNames
                                .filter { target.kind == SemanticModel.SymbolKind.PACKAGE && it.symbol in selected && it.range !in aliases }
                                .map { it.range }
                    sourceName to
                        (
                            view.occurrences
                                .filter {
                                    it.symbol in selected &&
                                        it.range !in aliases &&
                                        it.name != "super" &&
                                        // Package aliases resolve to the imported module identity too;
                                        // renaming that module must leave the caller's local alias
                                        // intact.
                                        (
                                            target.kind != SemanticModel.SymbolKind.MODULE ||
                                                it.name == target.name
                                        )
                                }.map { occurrence ->
                                    val start = offset(text, occurrence.range.start) ?: return null
                                    val end = offset(text, occurrence.range.end) ?: return null
                                    if (text.substring(start, end) != occurrence.name) return null
                                    Edit(start, end, name)
                                } +
                                imported.map { range ->
                                    Edit(offset(text, range.start) ?: return null, offset(text, range.end) ?: return null, name)
                                }
                        ).distinct()
                }.filterValues { it.isNotEmpty() }
        return Plan(texts, edits)
    }

    /** Compare every written binding, including names untouched by the edit, and selected calls. */
    fun preservesBindings(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val beforePrefixes = qualificationSites(before, plan.original, plan.qualifications) ?: return false
        val afterQualifications =
            (plan.qualifications.keys + plan.imports.keys)
                .associateWith { source -> plan.qualifications[source].orEmpty() + plan.imports[source].orEmpty() }
                .entries
                .associate { (source, edits) ->
                    plan.sourceAfter(source) to
                        edits.map { edit ->
                            val mapped = plan.map(source, edit.start) ?: return false
                            val start = mapped - if (edit.start == edit.end) edit.text.length else 0
                            Edit(start, start + edit.text.length, edit.text)
                        }
                }
        val afterPrefixes = qualificationSites(after, plan.proposed, afterQualifications) ?: return false
        val expected =
            edges(before, plan.original, plan::sourceAfter, ignored = beforePrefixes, callStart = plan::callStart, unbound = true) {
                source,
                offset,
                ->
                plan.map(source, offset)
            } ?: return false
        val actual = edges(after, plan.proposed, ignored = afterPrefixes, unbound = true) { _, offset -> offset } ?: return false
        if (!equivalent(expected, actual, plan)) return false
        // Relocation must retain import targets in the new lexical owner. Ordinary source
        // actions may intentionally remove unused imports; their remaining bindings suffice.
        if (plan.moves.isNotEmpty() && (!preservesImports(before, after, plan) || !preservesResources(before, after, plan))) return false
        val expectedDispatch =
            dispatch(before, plan.original, plan::sourceAfter) { source, offset ->
                plan.map(source, offset)
            } ?: return false
        val actualDispatch = dispatch(after, plan.proposed) { _, offset -> offset } ?: return false
        // New package imports inherit Object's methods. Only that new package's declaration
        // acquires dispatch; existing declarations and every use still compare exactly.
        val retainedDispatch =
            actualDispatch
                .filterNot { route ->
                    val owner = route.owner as? Target.Declaration ?: return@filterNot false
                    if (owner.kind != SemanticModel.SymbolKind.PACKAGE) return@filterNot false
                    plan.imports.any { (source, imports) ->
                        plan.sourceAfter(source) == owner.site.source &&
                            imports.any { edit ->
                                val end = plan.map(source, edit.start) ?: return false
                                owner.site.start >= end - edit.text.length && owner.site.end <= end
                            }
                    }
                }.toSet()
        // a route through an unproven identity, which differs in each compile, is the same route once they are alike
        return expectedDispatch == retainedDispatch ||
            expectedDispatch.mapTo(hashSetOf()) { it.erased() } == retainedDispatch.mapTo(hashSetOf()) { it.erased() }
    }

    /**
     * Whether [expected] and [actual] bind each site alike. A binding that the facts cannot prove, an occurrence that the
     * model leaves unbound or one bound to an unproven identity, which is new in each compile, is alike when it is the
     * same apart from those identities and its site spells no name that [plan] changes: a rename can capture or lose only
     * the occurrences spelled with its old or new name. Every other binding compares exactly. Operators and implicit
     * conversions find their methods by their `@Op` and `@Auto` annotations, which a rename does not change. A rename in
     * a module as broad as ecstasy, whose sources use nearly every construct, otherwise found one such binding among some
     * ninety thousand and was refused, although none was the renamed declaration's.
     */
    private fun equivalent(
        expected: Map<Site, Target>,
        actual: Map<Site, Target>,
        plan: Plan,
    ): Boolean {
        if (expected.keys != actual.keys) return false
        val names = changedNames(plan)
        return expected.all { (site, before) ->
            val after = actual.getValue(site)
            if (before.unprovable() || after.unprovable()) {
                before.erased() == after.erased() && !spells(plan.proposed[site.source], site, names)
            } else {
                before == after
            }
        }
    }

    /** The identifiers that [plan]'s edits replace and write. */
    private fun changedNames(plan: Plan): Set<String> =
        plan.edits.flatMapTo(hashSetOf()) { (source, edits) ->
            val text = plan.original[source].orEmpty()
            edits.flatMap { edit ->
                (IDENTIFIER.findAll(edit.text) + IDENTIFIER.findAll(text.substring(edit.start, edit.end))).map { it.value }
            }
        }

    /** Whether [site] of [text] spells one of [names]; true when its text is not known, as nothing then shows it does not. */
    private fun spells(
        text: String?,
        site: Site,
        names: Set<String>,
    ): Boolean = text == null || IDENTIFIER.findAll(text.substring(site.start, site.end)).any { it.value in names }

    /** Whether the facts cannot prove this binding: unbound, or through an unproven identity. */
    private fun Target.unprovable(): Boolean = this == Target.Unbound || erased() != this

    /** This binding with each unproven identity replaced by one that is the same in every compile. */
    private fun Target.erased(): Target =
        when (this) {
            is Target.External -> if (constant is ProofIdentity.Unproven) Target.External(UNPROVEN) else this

            is Target.Parameter -> copy(method = method.erased())

            is Target.MethodFormal -> copy(method = method.erased())

            is Target.PrimaryConstructor -> copy(owner = owner.erased())

            is Target.Generated -> copy(owner = owner.erased(), contracts = contracts.map { it.erased() })

            is Target.Super -> copy(method = method.erased())

            is Target.Receiver -> copy(owner = owner.erased())

            is Target.Composed ->
                copy(
                    owner = owner.erased(),
                    members = members.map { it.erased() },
                    delegates = delegates.map { it.erased() },
                    cycles = cycles.map { it.erased() },
                    alternatives = alternatives.map { it.erased() },
                )

            is Target.Alternatives -> copy(targets = targets.mapTo(linkedSetOf()) { it.erased() })

            is Target.TypeShape -> copy(components = components.map { it.erased() })

            is Target.Declaration, is Target.Directory, is Target.SourceProof, Target.Unbound -> this
        }

    private fun Dispatch.erased(): Dispatch =
        copy(
            owner = owner.erased(),
            members = members.map { it.erased() },
            cycles = cycles.map { it.erased() },
            alternatives = alternatives.map { it.erased() },
        )

    /** Only static namespace/type prefixes may disappear; terminal bindings and calls still match. */
    private fun qualificationSites(
        facts: CompilerRenameFacts,
        texts: Map<String, String>,
        qualifications: Map<String, List<Edit>>,
    ): Set<SemanticModel.SourceLocation>? =
        buildSet {
            facts.models.forEach { model ->
                val source = model.sourceName ?: return@forEach
                if (source !in qualifications) return@forEach
                val text = texts[source] ?: return null
                model.occurrences.forEach { occurrence ->
                    val start = offset(text, occurrence.range.start) ?: return null
                    val end = offset(text, occurrence.range.end) ?: return null
                    if (qualifications[source].orEmpty().any { start >= it.start && end <= it.end }) {
                        val symbol = occurrence.symbol?.let(model::symbol) ?: return null
                        if (symbol.kind !in
                            setOf(SemanticModel.SymbolKind.MODULE, SemanticModel.SymbolKind.PACKAGE, SemanticModel.SymbolKind.TYPE)
                        ) {
                            return null
                        }
                        add(SemanticModel.SourceLocation(source, occurrence.range))
                    }
                }
            }
        }

    fun preservesResources(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
    ): Boolean {
        fun values(
            facts: CompilerRenameFacts,
            texts: Map<String, String>,
            moved: (String) -> String,
            translate: (String, Int) -> Int?,
        ): Map<Site, String>? =
            facts.resourceValues.entries.associate { (location, value) ->
                val site = translatedSite(location, texts, moved, translate) ?: return null
                site to (value ?: return null)
            }
        val expected = values(before, plan.original, plan::sourceAfter, plan::map) ?: return false
        return expected == values(after, plan.proposed, { it }) { _, offset -> offset }
    }

    private fun preservesImports(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
    ): Boolean {
        fun imported(
            facts: CompilerRenameFacts,
            texts: Map<String, String>,
            moved: (String) -> String,
            translate: (String, Int) -> Int?,
        ): Map<Site, Target>? =
            facts.typeNames.filter { it.imported }.associate { name ->
                val location = SemanticModel.SourceLocation(name.location.sourceName, name.terminal)
                val site = translatedSite(location, texts, moved, translate) ?: return null
                site to (composedTarget(name.target, texts, moved, translate) ?: return null)
            }
        val expected = imported(before, plan.original, plan::sourceAfter, plan::map) ?: return false
        // The imports the plan adds are new; the names they serve are compared with every other binding.
        val added =
            plan.imports.flatMap { (source, edits) ->
                edits.map { edit ->
                    val end = plan.map(source, edit.start) ?: return false
                    Site(plan.sourceAfter(source), end - edit.text.length, end)
                }
            }
        val actual =
            imported(after, plan.proposed, { it }) { _, offset -> offset }
                ?.filterKeys { site -> added.none { it.source == site.source && site.start >= it.start && site.end <= it.end } }
                ?: return false
        return expected == actual
    }

    /** A repair may bind unresolved names, but cannot change any binding already established. */
    fun preservesKnownBindings(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val (expected, actual) = repairBindingComparison(before, after, plan) ?: return false
        if (expected.any { (site, target) -> actual[site] != target }) return false
        val knownDispatch =
            dispatch(before, plan.original) { source, offset -> plan.map(source, offset) }
                ?: return false
        val actualDispatch = dispatch(after, plan.proposed) { _, offset -> offset } ?: return false
        return actualDispatch.containsAll(knownDispatch)
    }

    /** New helper parameters may replace only the selected reads; their call arguments still bind
     * to the original plain values. Every moved call and every unaffected edge remains identical. */
    fun preservesMethodExtraction(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        candidate: XdkMethodExtraction.Candidate,
    ): Boolean {
        if (before.models.any { it.status != SemanticModel.Status.COMPLETE } ||
            after.models.any { it.status != SemanticModel.Status.COMPLETE }
        ) {
            return false
        }
        val source = candidate.expression.sourceName ?: return false
        val original = plan.original[source] ?: return false
        val proposed = plan.proposed[source] ?: return false
        val insertion = candidate.insertion
        val insertionStart =
            insertion.start +
                plan.edits[source]
                    .orEmpty()
                    .filter { it != insertion && it.end <= insertion.start }
                    .sumOf { it.text.length - (it.end - it.start) }
        // The old expression maps to its relocated body, not to the replacement call.
        val replacementStart =
            candidate.replacement.start +
                plan.edits[source]
                    .orEmpty()
                    .filter { it != candidate.replacement && it.end <= candidate.replacement.start }
                    .sumOf { it.text.length - (it.end - it.start) }
        val callStart = replacementStart + candidate.callOffset

        fun oldSite(at: SemanticModel.SourceLocation): Site? {
            if (at.sourceName != source) return null
            val start = offset(original, at.range.start)?.let { plan.map(source, it) } ?: return null
            val end = offset(original, at.range.end)?.let { plan.map(source, it) } ?: return null
            return Site(source, start, end)
        }

        fun location(
            start: Int,
            end: Int,
        ): SemanticModel.SourceLocation {
            fun at(offset: Int) = position(proposed, offset).let { SemanticModel.Position(it.line, it.column) }
            return SemanticModel.SourceLocation(source, SemanticModel.Range(at(start), at(end)))
        }

        fun sameType(
            old: SemanticModel.SourceLocation,
            new: SemanticModel.SourceLocation,
        ): Boolean {
            val expected =
                before.extraction.types[old]?.let { type -> composedTarget(type, plan.original, { it }, plan::map) } ?: return false
            val actual =
                after.extraction.types[new]?.let { type -> composedTarget(type, plan.proposed, { it }, { _, at -> at }) } ?: return false
            return expected == actual
        }
        val expressionStart = insertionStart + candidate.relocation.contentOffset
        val expressionEnd = expressionStart + candidate.relocation.end - candidate.relocation.start
        if (!candidate.statements && !sameType(candidate.expression, location(expressionStart, expressionEnd))) return false
        val expected = edges(before, plan.original, sourceParameters = true, translate = plan::map) ?: return false
        val actual = edges(after, plan.proposed, sourceParameters = true) { _, at -> at } ?: return false
        val captures =
            candidate.captures.associate { capture ->
                if (capture.declaration !in before.extraction.plainValues) return false
                val parameterStart = insertionStart + capture.parameterOffset
                val parameterEnd = parameterStart + capture.name.length
                val parameter = Target.Declaration(Site(source, parameterStart, parameterEnd), SemanticModel.SymbolKind.PARAMETER)
                val originalTarget = Target.Declaration(oldSite(capture.declaration) ?: return false, capture.kind)
                if (actual[parameter.site] != parameter ||
                    !sameType(capture.declaration, location(parameterStart, parameterEnd))
                ) {
                    return false
                }
                val argumentStart = callStart + capture.argumentOffset
                if (actual[Site(source, argumentStart, argumentStart + capture.name.length)] != originalTarget) return false
                parameter to originalTarget
            }
        if (expected.any { (site, target) ->
                val value = actual[site]
                val relocatedRead =
                    site.source == source && !site.call &&
                        site.start >= expressionStart && site.end <= expressionEnd
                value != target && (!relocatedRead || captures[value] != target)
            }
        ) {
            return false
        }
        val helperStart = insertionStart + candidate.methodOffset
        val helper = Target.Declaration(Site(source, helperStart, helperStart + candidate.name.length), SemanticModel.SymbolKind.METHOD)
        if (actual[helper.site] != helper ||
            actual[Site(source, callStart, callStart + candidate.name.length, true)] != helper
        ) {
            return false
        }
        val model = after.models.singleOrNull { it.sourceName == source } ?: return false
        if (candidate.statements) {
            val at = position(proposed, helperStart)
            val symbol = model.symbolAt(at.line, at.column) ?: return false
            val returns = symbol.signature?.returns ?: return false
            if (returns.size != if (candidate.result == null) 0 else 1) return false
        }
        candidate.result?.let { result ->
            // The call assigns back to the original local, the helper returns its own parameter, and the call has
            // exactly the local's type, so the value the statements leave behind is the one the caller sees.
            val parameterStart = insertionStart + result.parameterOffset
            val parameter =
                Target.Declaration(
                    Site(source, parameterStart, parameterStart + result.name.length),
                    SemanticModel.SymbolKind.PARAMETER,
                )
            val local = Target.Declaration(oldSite(result.declaration) ?: return false, result.kind)
            val returned = insertionStart + candidate.returnOffset
            if (actual[Site(source, replacementStart, replacementStart + result.name.length)] != local ||
                actual[Site(source, returned, returned + result.name.length)] != parameter
            ) {
                return false
            }
            val arguments = candidate.captures.joinToString(", ") { it.name }
            if (!sameType(result.declaration, location(callStart, callStart + candidate.name.length + arguments.length + 2))) return false
        }
        val call = model.calls.singleOrNull { it.callee == location(callStart, callStart + candidate.name.length).range } ?: return false
        if (call.arguments.size != candidate.captures.size ||
            call.arguments.withIndex().any { (index, argument) ->
                val capture = candidate.captures[index]
                val start = callStart + capture.argumentOffset
                argument.parameterIndex != index || argument.range != location(start, start + capture.name.length).range
            }
        ) {
            return false
        }
        val oldDispatch = dispatch(before, plan.original, translate = plan::map) ?: return false
        val newDispatch = dispatch(after, plan.proposed) { _, at -> at } ?: return false
        // A fresh private helper can add its own chain, but cannot override or redirect old members.
        return newDispatch
            .filterNot {
                it.members == listOf(helper) && it.supported && it.cycles.isEmpty() && it.alternatives.isEmpty()
            }.toSet() == oldDispatch
    }

    /** Contextual inference must not change the value's type when its expression moves. */
    fun preservesRelocatedType(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        expression: SemanticModel.SourceLocation,
    ): Boolean {
        val source = expression.sourceName ?: return false
        val original = plan.original[source] ?: return false
        val proposed = plan.proposed[source] ?: return false

        fun mapped(at: SemanticModel.Position): SemanticModel.Position? {
            val offset = offset(original, at)?.let { plan.map(source, it) } ?: return null
            return position(proposed, offset).let { SemanticModel.Position(it.line, it.column) }
        }
        val range = SemanticModel.Range(mapped(expression.range.start) ?: return false, mapped(expression.range.end) ?: return false)
        val expected = before.extraction.types[expression] ?: return false
        val actual = after.extraction.types[SemanticModel.SourceLocation(source, range)] ?: return false
        return sameType(expected, actual, plan)
    }

    /** Copy precisely the selected member body, preserving its bindings and the use's result type. */
    fun preservesMemberInline(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        candidate: XdkMemberInline.Candidate,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val source = candidate.source
        val original = plan.original[source] ?: return false
        val proposed = plan.proposed[source] ?: return false
        val oldStart = offset(original, candidate.expression.start)?.let { plan.map(source, it) } ?: return false
        val oldEnd = offset(original, candidate.expression.end)?.let { plan.map(source, it) } ?: return false
        // This action has one replacement and deliberately keeps the member declaration.
        if (plan.edits != mapOf(source to listOf(candidate.edit))) return false
        val copyStart = candidate.edit.start + 1
        val expected =
            edges(before, plan.original, ignored = candidate.ignored, ignoredCalls = candidate.ignored, translate = plan::map)
                ?: return false
        val copies =
            expected
                .filterKeys { it.source == source && it.start >= oldStart && it.end <= oldEnd }
                .mapKeys { (site, _) -> site.copy(start = copyStart + site.start - oldStart, end = copyStart + site.end - oldStart) }
        val actual = edges(after, plan.proposed) { _, at -> at } ?: return false
        if (actual != expected + copies) return false

        fun at(offset: Int) = position(proposed, offset).let { SemanticModel.Position(it.line, it.column) }
        val copied = SemanticModel.SourceLocation(source, SemanticModel.Range(at(copyStart), at(copyStart + oldEnd - oldStart)))
        val oldType = before.extraction.types[SemanticModel.SourceLocation(source, candidate.use)] ?: return false
        val newType = after.extraction.types[copied] ?: return false
        if (!sameType(oldType, newType, plan)) return false
        val oldDispatch = dispatch(before, plan.original, translate = plan::map) ?: return false
        val newDispatch = dispatch(after, plan.proposed) { _, at -> at } ?: return false
        return oldDispatch == newDispatch
    }

    /**
     * Copy the member's expression at every use and remove the member: each copy binds as the expression did and has
     * the use's type, the member's own chain goes, and every other binding and dispatch stays exact.
     */
    fun preservesMemberRemoval(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        candidate: XdkMemberInline.Removal,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val source = candidate.source
        val original = plan.original[source] ?: return false
        val proposed = plan.proposed[source] ?: return false
        if (plan.edits != mapOf(source to candidate.edits)) return false
        val expressionStart = offset(original, candidate.expression.start) ?: return false
        val expressionEnd = offset(original, candidate.expression.end) ?: return false
        // The expression goes with the declaration: its sites are kept relative to it, beyond any offset in the
        // proposed text, and placed at each copy.
        val relative = Int.MAX_VALUE / 2
        val expected =
            edges(before, plan.original, ignored = candidate.ignored, ignoredCalls = candidate.ignored) { path, at ->
                if (path == source && at in expressionStart..expressionEnd) relative + at - expressionStart else plan.map(path, at)
            } ?: return false
        val (copied, kept) = expected.entries.partition { (site, _) -> site.source == source && site.start >= relative }
        val copies =
            candidate.uses.flatMap { use ->
                val copyStart = (plan.map(source, use.edit.start) ?: return false) + 1
                copied.map { (site, target) ->
                    site.copy(start = copyStart + site.start - relative, end = copyStart + site.end - relative) to target
                }
            }
        val actual = edges(after, plan.proposed) { _, at -> at } ?: return false
        if (actual != kept.associate { it.toPair() } + copies) return false

        fun at(offset: Int) = position(proposed, offset).let { SemanticModel.Position(it.line, it.column) }
        if (candidate.uses.any { use ->
                val copyStart = (plan.map(source, use.edit.start) ?: return false) + 1
                val copy =
                    SemanticModel.SourceLocation(
                        source,
                        SemanticModel.Range(at(copyStart), at(copyStart + expressionEnd - expressionStart)),
                    )
                val oldType = before.extraction.types[SemanticModel.SourceLocation(source, use.range)] ?: return false
                val newType = after.extraction.types[copy] ?: return false
                !sameType(oldType, newType, plan)
            }
        ) {
            return false
        }
        val oldDispatch = dispatch(before, plan.original, removedMembers = setOf(candidate.identity), translate = plan::map) ?: return false
        val newDispatch = dispatch(after, plan.proposed) { _, at -> at } ?: return false
        return oldDispatch == newDispatch
    }

    /** Removing a local may remove its declaration, written type and sole read, but no other edges. */
    fun preservesLocalRemoval(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        removed: Set<SemanticModel.SourceLocation>,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val expected = edges(before, plan.original, ignored = removed, translate = plan::map) ?: return false
        val actual = edges(after, plan.proposed) { _, offset -> offset } ?: return false
        if (expected != actual) return false
        val expectedDispatch = dispatch(before, plan.original, translate = plan::map) ?: return false
        val actualDispatch = dispatch(after, plan.proposed) { _, offset -> offset } ?: return false
        return expectedDispatch == actualDispatch
    }

    /** Remove only the selected private member's own chain; every surviving route stays exact. */
    fun preservesSafeDelete(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        candidate: XdkSafeDelete.Candidate,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val expected =
            edges(before, plan.original, ignored = candidate.removed, ignoredCalls = candidate.removed, translate = plan::map)
                ?: return false
        val actual = edges(after, plan.proposed) { _, at -> at } ?: return false
        if (expected != actual) return false
        val oldDispatch = dispatch(before, plan.original, removedMembers = setOf(candidate.identity), translate = plan::map) ?: return false
        val newDispatch = dispatch(after, plan.proposed) { _, at -> at } ?: return false
        return oldDispatch == newDispatch
    }

    /**
     * Allow exactly the selected implementations and their inherited effects; preserve other
     * bindings.
     */
    fun preservesMemberAdditions(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
        candidates: List<XdkMemberActions.Candidate>,
        insertion: Edit,
    ): Boolean {
        if (after.models.any { it.status != SemanticModel.Status.COMPLETE }) return false
        val owner = candidates.firstOrNull()?.owner ?: return false
        if (candidates.any { it.owner != owner }) return false
        val source = owner.sourceName ?: return false
        val edits = plan.edits[source] ?: return false
        if (plan.edits.size != 1 || insertion !in edits || edits.any { it.start != it.end }) {
            return false
        }
        val insertionStart =
            insertion.start + edits.filter { it.start < insertion.start }.sumOf { it.text.length }
        val oldDispatch =
            dispatch(before, plan.original) { path, offset -> plan.map(path, offset) }
                ?.let(::memberDispatch) ?: return false
        val importRanges =
            edits
                .filter { it != insertion }
                .map { edit ->
                    val start =
                        edit.start + edits.filter { it.start < edit.start }.sumOf { it.text.length }
                    start until start + edit.text.length
                }
        // New package aliases have their own inherited dispatch chains. They have no previous
        // owner to preserve; only package declarations inside the generated import insertions
        // are excluded. All existing owners and every old reference still participate in proof.
        val newDispatch =
            dispatch(after, plan.proposed) { _, offset -> offset }
                ?.let(::memberDispatch)
                ?.filterNot { chain ->
                    val declaration = chain.owner as? Target.Declaration
                    declaration?.kind == SemanticModel.SymbolKind.PACKAGE &&
                        declaration.site.source == source &&
                        importRanges.any {
                            declaration.site.start in it && declaration.site.end - 1 in it
                        }
                }?.toSet() ?: return false

        fun matches(
            target: Target,
            location: SemanticModel.SourceLocation,
        ): Boolean {
            val declaration = target as? Target.Declaration ?: return false
            val path = location.sourceName ?: return false
            val text = plan.original[path] ?: return false
            val start =
                offset(text, location.range.start)?.let { plan.map(path, it) } ?: return false
            val end = offset(text, location.range.end)?.let { plan.map(path, it) } ?: return false
            return declaration.site == Site(path, start, end)
        }

        fun matchesContract(
            target: Target,
            contract: ProofIdentity,
        ): Boolean =
            when (contract) {
                is ProofIdentity.Source -> {
                    if (contract.location.sourceName in plan.original) {
                        matches(target, contract.location)
                    } else {
                        target == Target.External(contract)
                    }
                }

                is ProofIdentity.Binary,
                is ProofIdentity.Method,
                -> target == Target.External(contract)

                else -> false
            }
        val changed = newDispatch - oldDispatch
        val additions =
            candidates
                .map { candidate ->
                    val removed =
                        (oldDispatch - newDispatch).singleOrNull { chain ->
                            matches(chain.owner, owner) &&
                                chain.members.any { matchesContract(it, candidate.contract) }
                        } ?: return false
                    val added =
                        changed.singleOrNull { chain ->
                            chain.owner == removed.owner &&
                                chain.members.containsAll(removed.members) &&
                                (chain.members - removed.members.toSet()).size == 1
                        } ?: return false
                    val member =
                        (added.members - removed.members.toSet()).single() as? Target.Declaration
                            ?: return false
                    if (
                        member.kind != SemanticModel.SymbolKind.METHOD ||
                        member.site.source != source ||
                        member.site.start < insertionStart ||
                        member.site.end > insertionStart + insertion.text.length
                    ) {
                        return false
                    }
                    member to removed
                }.toMap()
        if (additions.size != candidates.size) return false
        // Removing exactly these new methods must reconstruct every original chain in order,
        // including descendants, overloads and properties. Each method belongs to its own family.
        if (
            changed.any { chain ->
                !chain.supported ||
                    chain.members.count { it in additions } != 1 ||
                    chain.copy(members = chain.members.filterNot(additions::containsKey)) !in
                    oldDispatch
            }
        ) {
            return false
        }
        if (
            newDispatch.mapTo(linkedSetOf()) { chain ->
                if (chain in changed) {
                    chain.copy(members = chain.members.filterNot(additions::containsKey))
                } else {
                    chain
                }
            } != oldDispatch
        ) {
            return false
        }
        val (expected, actual) = repairBindingComparison(before, after, plan) ?: return false
        val oldParameters =
            memberParameterSlots(before, plan.original) { path, offset -> plan.map(path, offset) }
        val newParameters = memberParameterSlots(after, plan.proposed) { _, offset -> offset }

        fun declarationSite(
            target: Target,
            chains: Set<Dispatch>,
        ): Site? =
            when (target) {
                is Target.Declaration -> target.site
                is Target.SourceProof -> target.site
                is Target.Composed -> (memberBridge(target, chains)?.firstOrNull() as? Target.Declaration)?.site
                else -> null
            }

        fun selectedRebinding(
            old: Target,
            new: Target,
        ): Boolean {
            val oldSite = declarationSite(old, oldDispatch)
            val newSite = declarationSite(new, newDispatch) ?: return false
            return additions.any { (member, original) ->
                member.site == newSite &&
                    original.members.any {
                        it == old ||
                            (oldSite != null && declarationSite(it, oldDispatch) == oldSite)
                    }
            }
        }

        return expected.all { (site, target) ->
            val replacement = actual[site] ?: return@all false
            if (target == replacement || selectedRebinding(target, replacement)) return@all true
            // Named arguments may now identify the new override's parameter. Only the same
            // compiler-proven slot on the selected method family is allowed to change owner.
            val oldSlot = oldParameters[target] ?: target as? Target.Parameter ?: return@all false
            val newSlot =
                newParameters[replacement] ?: replacement as? Target.Parameter ?: return@all false
            oldSlot.index == newSlot.index && selectedRebinding(oldSlot.method, newSlot.method)
        }
    }

    /**
     * A generic cap is equivalent only when the compiler also supplies that exact written chain.
     */
    private fun memberBridge(
        target: Target.Composed,
        chains: Set<Dispatch>,
    ): List<Target>? {
        val owner = (target.owner as? Target.SourceProof)?.site ?: return null
        if (target.delegates.isNotEmpty() || target.cycles.isNotEmpty() || target.alternatives.isNotEmpty()) return null
        val written =
            target.members.map {
                when (it) {
                    is Target.SourceProof -> {
                        if (it.format != Constant.Format.Method) return null
                        Target.Declaration(it.site, SemanticModel.SymbolKind.METHOD)
                    }

                    is Target.External -> {
                        if (
                            it.constant !is ProofIdentity.Binary &&
                            it.constant !is ProofIdentity.Method
                        ) {
                            return null
                        }
                        it
                    }

                    else -> return null
                }
            }
        return written.takeIf {
            chains.any { chain ->
                chain.supported &&
                    (chain.owner as? Target.Declaration)?.site == owner &&
                    chain.members == written
            }
        }
    }

    private fun memberDispatch(chains: Set<Dispatch>): Set<Dispatch> =
        chains.mapTo(linkedSetOf()) { chain ->
            if (!chain.supported) return@mapTo chain
            val members =
                chain.members
                    .flatMap { target ->
                        if (target is Target.Composed) {
                            memberBridge(target, chains) ?: listOf(target)
                        } else {
                            listOf(target)
                        }
                    }.distinct()
            // An inherited cap may belong to a base owner. Require the descendant's own explicit
            // chain too, so a bridge never invents a new dispatch relationship for that descendant.
            chain.copy(members = members).takeIf { it in chains } ?: chain
        }

    private fun memberParameterSlots(
        facts: CompilerRenameFacts,
        texts: Map<String, String>,
        translate: (String, Int) -> Int?,
    ): Map<Target, Target.Parameter> =
        facts.models
            .flatMap { it.symbols }
            .mapNotNull { symbol ->
                val identity =
                    facts.constants[symbol.id] as? ProofIdentity.Parameter ?: return@mapNotNull null
                val source = symbol.declarationSource ?: return@mapNotNull null
                val text = texts[source] ?: return@mapNotNull null
                val range = symbol.declaration ?: return@mapNotNull null
                val start =
                    offset(text, range.start)?.let { translate(source, it) }
                        ?: return@mapNotNull null
                val end =
                    offset(text, range.end)?.let { translate(source, it) } ?: return@mapNotNull null
                val slot =
                    composedTarget(identity, texts, { it }, translate) as? Target.Parameter
                        ?: return@mapNotNull null
                Target.Declaration(Site(source, start, end), symbol.kind) to slot
            }.toMap()

    /** Renamed owner and contribution chain used to detect unintended override or dispatch changes. */
    private data class Dispatch(
        val owner: Target,
        val members: List<Target>,
        val supported: Boolean,
        val cycles: List<Target> = emptyList(),
        val alternatives: List<Target> = emptyList(),
    )

    /** A compiling rename can add an override without changing any written name or call binding. */
    private fun dispatch(
        facts: CompilerRenameFacts,
        texts: Map<String, String>,
        moved: (String) -> String = { it },
        removedMembers: Set<ProofIdentity> = emptySet(),
        translate: (String, Int) -> Int?,
    ): Set<Dispatch>? {
        val lines = LineIndexes()
        val declarations =
            facts.models
                .flatMap { it.symbols }
                .distinctBy { it.id }
                .mapNotNull { symbol -> facts.constants[symbol.id]?.let { it to symbol } }
                .toMap()

        fun target(constant: ProofIdentity): Target? {
            if (constant is ProofIdentity.Directory) return Target.Directory(moved(constant.path))
            // a method that the compiler merges over a union is its legs' routes, whose declarations the edit can move
            if (constant is ProofIdentity.Composed || constant is ProofIdentity.Generated || constant is ProofIdentity.Alternatives) {
                return composedTarget(constant, texts, moved, translate, lines)
            }
            val symbol = declarations[constant]
            // a source identity that no symbol declares, as an anonymous class's, the span of the type it constructs,
            // is placed by its own location, through the edit
            if (constant is ProofIdentity.Source && symbol?.declaration == null) {
                return composedTarget(constant, texts, moved, translate, lines)
            }
            symbol ?: return Target.External(constant)
            val source = symbol.declarationSource ?: return Target.External(constant)
            val text = texts[source] ?: return Target.External(constant)
            val range = symbol.declaration ?: return null
            val start = lines.offset(text, range.start)?.let { translate(source, it) } ?: return null
            val end = lines.offset(text, range.end)?.let { translate(source, it) } ?: return null
            return Target.Declaration(Site(moved(source), start, end), symbol.kind)
        }
        return (facts.methods.chains + facts.properties.chains)
            .filterNot { chain ->
                chain.members.singleOrNull() in removedMembers && chain.supported &&
                    chain.cycles.isEmpty() && chain.alternatives.isEmpty()
            }.mapTo(linkedSetOf()) { chain ->
                Dispatch(
                    target(chain.owner) ?: return null,
                    chain.members.map { target(it) ?: return null },
                    chain.supported,
                    chain.cycles.map { composedTarget(it, texts, moved, translate, lines) ?: return null },
                    chain.alternatives.map { composedTarget(it, texts, moved, translate, lines) ?: return null },
                )
            }
    }

    /** Preserve every known input binding while requiring resolved bindings in the repaired source. */
    private fun repairBindingComparison(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: Plan,
    ): Pair<Map<Site, Target>, Map<Site, Target>>? {
        val expected = edges(before, plan.original, allowUnresolved = true, sourceParameters = true, translate = plan::map) ?: return null
        val actual = edges(after, plan.proposed, sourceParameters = true) { _, offset -> offset } ?: return null
        return expected to actual
    }

    /** Both range boundaries must survive the edit before a proof can compare their targets. */
    private fun translatedSite(
        location: SemanticModel.SourceLocation,
        texts: Map<String, String>,
        moved: (String) -> String,
        translate: (String, Int) -> Int?,
    ): Site? {
        val source = location.sourceName ?: return null
        val text = texts[source] ?: return null
        val start = offset(text, location.range.start)?.let { translate(source, it) } ?: return null
        val end = offset(text, location.range.end)?.let { translate(source, it) } ?: return null
        return Site(moved(source), start, end)
    }

    /** Source occurrence translated through a refactoring, distinguishing calls from other bindings. */
    private data class Site(
        val source: String,
        val start: Int,
        val end: Int,
        val call: Boolean = false,
    )

    /** Binding identity normalized through a proposed edit for comparison across compilation attempts. */
    private sealed interface Target {
        /**
         * An occurrence in compiled code that the semantic model leaves without a symbol, such as a name of a function
         * type's return values, or a name in a class's extends clause or in a default value of its constructor's
         * parameters ([preservesBindings]).
         */
        data object Unbound : Target

        /** Written declaration identified by its translated location and symbol kind. */
        data class Declaration(
            val site: Site,
            val kind: SemanticModel.SymbolKind,
        ) : Target

        /** Detached dependency identity unaffected by source-location translation. */
        data class External(
            val constant: ProofIdentity,
        ) : Target

        /** Translated directory identity for an implicit package. */
        data class Directory(
            val path: String,
        ) : Target

        /** Value parameter identified by the translated method and parameter slot. */
        data class Parameter(
            val method: Target,
            val index: Int,
        ) : Target

        /** Generic method parameter identified separately from visible value parameters. */
        data class MethodFormal(
            val method: Target,
            val index: Int,
        ) : Target

        /** Compiler-generated primary constructor identified by its translated owner. */
        data class PrimaryConstructor(
            val owner: Target,
        ) : Target

        /** Compiler-generated method identified by its translated owner and the contracts it implements. */
        data class Generated(
            val owner: Target,
            val contracts: List<Target>,
        ) : Target

        /** Super receiver interpreted relative to its translated method. */
        data class Super(
            val method: Target,
        ) : Target

        /** Predefined receiver identified by its translated owner and compiler register. */
        data class Receiver(
            val owner: Target,
            val register: Int,
        ) : Target

        /** Translated source declaration and constant kind used in a detached proof. */
        data class SourceProof(
            val site: Site,
            val format: Constant.Format,
        ) : Target

        /** Translated dispatch composition, preserving member order, delegates, cycles and alternatives. */
        data class Composed(
            val owner: Target,
            val members: List<Target>,
            val delegates: List<Target>,
            val cycles: List<Target>,
            val alternatives: List<Target>,
        ) : Target

        /** Unordered possible bindings whose translated identities must remain equivalent. */
        data class Alternatives(
            val targets: Set<Target>,
        ) : Target

        /** Translated structural type identity with its component bindings. */
        data class TypeShape(
            val format: Constant.Format,
            val components: List<Target>,
        ) : Target
    }

    /** Compare detached compiler types, translating source identities through the proposed edit. */
    internal fun sameType(
        before: ProofIdentity,
        after: ProofIdentity,
        plan: Plan,
    ): Boolean {
        val expected = composedTarget(before, plan.original, { it }, plan::map) ?: return false
        val actual = composedTarget(after, plan.proposed, { it }, { _, at -> at }) ?: return false
        return expected == actual
    }

    private fun composedTarget(
        identity: ProofIdentity,
        texts: Map<String, String>,
        moved: (String) -> String,
        translate: (String, Int) -> Int?,
        lines: LineIndexes = LineIndexes(),
    ): Target? {
        return when (identity) {
            is ProofIdentity.TypeShape ->
                Target.TypeShape(
                    identity.format,
                    identity.components.map {
                        composedTarget(it, texts, moved, translate, lines)
                            ?: return null
                    },
                )

            is ProofIdentity.Alternatives -> {
                Target.Alternatives(
                    identity.targets.mapTo(linkedSetOf()) {
                        composedTarget(it, texts, moved, translate, lines) ?: return null
                    },
                )
            }

            is ProofIdentity.Parameter -> {
                composedTarget(identity.method, texts, moved, translate, lines)?.let {
                    Target.Parameter(it, identity.index)
                }
            }

            is ProofIdentity.MethodFormal -> {
                composedTarget(identity.method, texts, moved, translate, lines)?.let {
                    Target.MethodFormal(it, identity.index)
                }
            }

            is ProofIdentity.PrimaryConstructor -> {
                composedTarget(identity.owner, texts, moved, translate, lines)
                    ?.let(Target::PrimaryConstructor)
            }

            is ProofIdentity.Generated -> {
                val owner = composedTarget(identity.owner, texts, moved, translate, lines) ?: return null
                val contracts =
                    identity.contracts.map {
                        composedTarget(it, texts, moved, translate, lines) ?: return null
                    }
                Target.Generated(owner, contracts)
            }

            is ProofIdentity.Super -> composedTarget(identity.method, texts, moved, translate, lines)?.let(Target::Super)

            is ProofIdentity.Receiver ->
                composedTarget(
                    identity.owner,
                    texts,
                    moved,
                    translate,
                )?.let { Target.Receiver(it, identity.register) }

            is ProofIdentity.Composed -> {
                val owner = composedTarget(identity.owner, texts, moved, translate, lines) ?: return null
                val members =
                    identity.members.map {
                        composedTarget(it, texts, moved, translate, lines) ?: return null
                    }
                val delegates =
                    identity.delegates.map {
                        composedTarget(it, texts, moved, translate, lines) ?: return null
                    }
                val cycles = identity.cycles.map { composedTarget(it, texts, moved, translate, lines) ?: return null }
                val alternatives = identity.alternatives.map { composedTarget(it, texts, moved, translate, lines) ?: return null }
                Target.Composed(owner, members, delegates, cycles, alternatives)
            }

            is ProofIdentity.Source -> {
                val source = identity.location.sourceName ?: return null
                val text = texts[source] ?: return Target.External(identity)
                val start =
                    lines.offset(text, identity.location.range.start)?.let { translate(source, it) }
                        ?: return null
                val end =
                    lines.offset(text, identity.location.range.end)?.let { translate(source, it) }
                        ?: return null
                Target.SourceProof(Site(moved(source), start, end), identity.format)
            }

            else -> Target.External(identity)
        }
    }

    /** A variable the model resolved but cannot place: no declaration in source and no compiler identity. */
    private fun unplaced(
        facts: CompilerRenameFacts,
        model: SemanticModel,
        id: SemanticModel.SymbolId?,
    ): Boolean {
        val symbol = id?.let(model::symbol) ?: return false
        return symbol.kind == SemanticModel.SymbolKind.VARIABLE && symbol.declaration == null && facts.constants[id] == null
    }

    private fun edges(
        facts: CompilerRenameFacts,
        texts: Map<String, String>,
        moved: (String) -> String = { it },
        allowUnresolved: Boolean = false,
        sourceParameters: Boolean = false,
        ignored: Set<SemanticModel.SourceLocation> = emptySet(),
        ignoredCalls: Set<SemanticModel.SourceLocation> = emptySet(),
        callStart: ((String, Int) -> Int?)? = null,
        unbound: Boolean = false,
        translate: (String, Int) -> Int?,
    ): Map<Site, Target>? {
        val lines = LineIndexes()
        val declarations =
            facts.models
                .flatMap { it.symbols }
                .filter { it.declaration != null && it.declarationSource in texts }
                .mapNotNull { symbol -> facts.constants[symbol.id]?.let { it to symbol } }
                .toMap()

        fun site(
            source: String,
            range: SemanticModel.Range,
            call: Boolean = false,
        ): Site? {
            val text = texts[source] ?: return null
            val start =
                lines.offset(text, range.start)?.let { (if (call) callStart else null)?.invoke(source, it) ?: translate(source, it) }
                    ?: return null
            val end = lines.offset(text, range.end)?.let { translate(source, it) } ?: return null
            return Site(moved(source), start, end, call)
        }

        fun target(
            model: SemanticModel,
            id: SemanticModel.SymbolId?,
        ): Target? {
            val original = id?.let(model::symbol) ?: return null
            val identity = facts.constants[id]
            val symbol =
                if (original.declaration == null) {
                    declarations[facts.constants[id]] ?: original
                } else {
                    original
                }
            // Before repairing an unresolved signature, the compiler can identify its written
            // parameter but cannot assign a method slot yet. Compare the same source identity
            // after repair; generated/composed slots still require their normal dispatch proof.
            if (
                sourceParameters &&
                symbol.kind == SemanticModel.SymbolKind.PARAMETER &&
                symbol.declarationSource in texts &&
                symbol.declaration != null
            ) {
                return site(requireNotNull(symbol.declarationSource), symbol.declaration)?.let {
                    Target.Declaration(it, symbol.kind)
                }
            }
            if (identity is ProofIdentity.Directory) return Target.Directory(moved(identity.path))
            if (
                identity is ProofIdentity.Composed ||
                identity is ProofIdentity.Alternatives ||
                identity is ProofIdentity.Super ||
                identity is ProofIdentity.Receiver ||
                identity is ProofIdentity.PrimaryConstructor ||
                identity is ProofIdentity.Generated ||
                identity is ProofIdentity.Parameter ||
                identity is ProofIdentity.MethodFormal
            ) {
                return composedTarget(identity, texts, moved, translate, lines)
            }
            // a source identity that no symbol declares, as an anonymous class's, the span of the type it constructs,
            // is placed by its own location, through the edit
            if (identity is ProofIdentity.Source && symbol.declaration == null) {
                return composedTarget(identity, texts, moved, translate, lines)
            }
            val source = symbol.declarationSource
            val range = symbol.declaration
            return if (source != null && range != null && source in texts) {
                site(source, range)?.let { Target.Declaration(it, symbol.kind) }
            } else {
                facts.constants[id]?.let { Target.External(it) }
            }
        }
        val result = linkedMapOf<Site, Target>()
        facts.models
            .filter { it.sourceName != null }
            .forEach { model ->
                val source = model.sourceName ?: return null
                model.occurrences.forEach occurrences@{ occurrence ->
                    if (SemanticModel.SourceLocation(source, occurrence.range) !in ignored &&
                        (!allowUnresolved || occurrence.symbol != null)
                    ) {
                        val callable = facts.callables[SemanticModel.SourceLocation(source, occurrence.range)]
                        val bound =
                            if (callable != null) {
                                composedTarget(callable, texts, moved, translate, lines) ?: return null
                            } else {
                                target(model, occurrence.symbol)
                                    // a register the model cannot place, which no source declares, is left out on
                                    // both sides, as an unresolved name is: the edited source must still compile, and
                                    // a new binding of the name is still a difference
                                    ?: when {
                                        unplaced(facts, model, occurrence.symbol) -> return@occurrences

                                        // compared by its spelling, which only a rename's proof asks for
                                        unbound && occurrence.symbol == null -> Target.Unbound

                                        else -> return null
                                    }
                            }
                        result[site(source, occurrence.range) ?: return null] = bound
                    }
                }
                model.calls.filter { SemanticModel.SourceLocation(source, it.callee) !in ignoredCalls }.forEach { call ->
                    val callable = facts.callables[SemanticModel.SourceLocation(source, call.callee)]
                    result[site(source, call.callee, true) ?: return null] =
                        if (callable != null) {
                            composedTarget(callable, texts, moved, translate, lines) ?: return null
                        } else {
                            target(model, call.method) ?: return null
                        }
                }
            }
        return result
    }

    internal fun identifier(name: String): Boolean =
        ExecutionTrace.api("Lexer.identifier(rename)") {
            val errors = ErrorList()
            val lexer = Lexer(Source(name), errors)
            if (!lexer.hasNext()) return@api false
            val token = lexer.next()
            token.id == Token.Id.IDENTIFIER &&
                token.valueText == name &&
                !lexer.hasNext() &&
                !errors.hasSeriousErrors()
        }

    internal fun offset(
        text: String,
        position: SemanticModel.Position,
    ): Int? = LineIndex(text).offset(position)

    /** A function from a compiler's packed source position to its offset in [text], or null past the end of its line; [text]'s line breaks are found once for all positions. */
    internal fun offsets(text: String): (Long) -> Int? {
        val lines = LineIndex(text)
        return { position -> lines.offset(XdkAst.modelPositionOf(position)) }
    }

    /** A text's line breaks, found once for the many positions a proof converts in it, where [offset] finds them for one. */
    private class LineIndex(
        text: String,
    ) {
        private val length = text.length
        private val breaks: List<IntRange> = newlines.findAll(text).map { it.range }.toList()

        fun offset(position: SemanticModel.Position): Int? {
            val start = if (position.line == 0) 0 else breaks.getOrNull(position.line - 1)?.last?.plus(1) ?: return null
            val end = breaks.getOrNull(position.line)?.first ?: length
            return (start + position.column).takeIf { it <= end }
        }
    }

    /**
     * The line indexes of one comparison's texts, by identity, as each text of a proof is its own: a comparison converts
     * positions in a whole module's sources, and finding a large file's line breaks for each one made it take minutes.
     */
    private class LineIndexes {
        private val indexes = IdentityHashMap<String, LineIndex>()

        fun offset(
            text: String,
            position: SemanticModel.Position,
        ): Int? = indexes.getOrPut(text) { LineIndex(text) }.offset(position)
    }

    internal fun position(
        text: String,
        offset: Int,
    ): Position {
        val breaks = newlines.findAll(text).takeWhile { it.range.last < offset }.toList()
        return Position(
            breaks.size,
            offset - (
                breaks
                    .lastOrNull()
                    ?.range
                    ?.last
                    ?.plus(1) ?: 0
            ),
        )
    }
}
