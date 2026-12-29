package org.xvm.lsp.adapter.xdk

import org.xvm.lsp.adapter.Range
import org.xvm.lsp.util.firstLineBreak

/** Immutable contracts and atomic class-member edits. */
internal object XdkMemberActions {
    /** Import declaration and its insertion position in the destination source. */
    data class Import(
        val position: SemanticModel.Position,
        val declaration: String,
    )

    /** Generated member insertion and any imports needed by its signature. */
    data class Edits(
        val member: XdkRename.Edit,
        val imports: List<XdkRename.Edit>,
    ) {
        val all: List<XdkRename.Edit>
            get() = imports + member
    }

    /** Compiler-derived member contract and proposed implementation at a specific owner. */
    data class Candidate(
        val owner: SemanticModel.SourceLocation,
        val contract: ProofIdentity,
        val insertion: SemanticModel.Position,
        val declaration: String,
        val implementation: Boolean,
        val requiredCount: Int,
        val imports: List<Import>,
    ) {
        val title: String
            get() = "${if (implementation) "Implement" else "Override"} $declaration"

        fun selected(
            source: String,
            range: Range,
        ): Boolean =
            owner.sourceName == source &&
                owner.range.start <= SemanticModel.Position(range.end.line, range.end.column) &&
                owner.range.end >= SemanticModel.Position(range.start.line, range.start.column)
    }

    /** Group of member implementations offered together as one code action. */
    data class Action(
        val members: List<Candidate>,
    ) {
        init {
            require(members.isNotEmpty())
            require(members.map { it.owner to it.insertion }.distinct().size == 1)
            require(
                members.size == 1 ||
                    members.all { it.implementation && it.requiredCount == members.size },
            )
        }

        val title: String
            get() =
                members.singleOrNull()?.title ?: "Implement all required members (${members.size})"

        fun edit(text: String): Edits? {
            val owner = members.first().owner
            val at = XdkRename.offset(text, members.first().insertion) ?: return null
            if (text.getOrNull(at) != '}') return null
            val newline = if ("\r\n" in text) "\r\n" else "\n"
            val lineStart = text.lastIndexOf('\n', at - 1) + 1
            val whitespace = text.substring(lineStart, at)
            val ownLine = whitespace.all { it == ' ' || it == '\t' }
            val ownerLine = text.lineSequence().elementAtOrNull(owner.range.start.line).orEmpty()
            val indent = ownerLine.takeWhile { it == ' ' || it == '\t' }
            val memberIndent = "$indent    "
            val body =
                members.joinToString(newline) { member ->
                    "$memberIndent@Override$newline$memberIndent${member.declaration} {$newline" +
                        "$memberIndent    TODO();$newline$memberIndent}$newline"
                }
            val memberEdit =
                if (ownLine) {
                    XdkRename.Edit(lineStart, lineStart, body)
                } else {
                    XdkRename.Edit(at, at, "$newline$body$indent")
                }
            val imports = importEdits(text, members.flatMap { it.imports }) ?: return null
            return Edits(memberEdit, imports)
        }
    }

    /** Reuse existing aliases and allocate deterministic names that cannot capture source tokens. */
    fun moduleAliases(
        modules: Collection<String>,
        existing: Map<String, String>,
        names: Set<String>,
    ): Map<String, String> =
        modules.distinct().sorted().fold(existing) { known, module ->
            if (module in known) {
                known
            } else {
                known + (module to moduleAlias(module) { it in names || it in known.values })
            }
        }

    /** The first of [module]'s alias names, its first name in lower case and then numbered, that is an identifier not [taken]. */
    fun moduleAlias(
        module: String,
        taken: (String) -> Boolean,
    ): String {
        val base = module.substringBefore('.').replaceFirstChar { it.lowercase() }
        return generateSequence(0) { it + 1 }
            .map { if (it == 0) base else "$base$it" }
            .first { !taken(it) && XdkRename.identifier(it) }
    }

    /** Both member intentions and missing-method fixes apply imports and declarations atomically. */
    fun importEdits(
        text: String,
        imports: List<Import>,
    ): List<XdkRename.Edit>? {
        val newline = text.firstLineBreak()
        return imports.distinct().groupBy { it.position }.map { (position, declarations) ->
            val offset = XdkRename.offset(text, position) ?: return null
            if (offset != 0 && text.getOrNull(offset - 1) != '{') return null
            val block = declarations.joinToString(newline, postfix = newline) { it.declaration }
            XdkRename.Edit(offset, offset, if (offset == 0) block else "$newline$block")
        }
    }

    fun actions(
        candidates: List<Candidate>,
        source: String,
        range: Range,
    ): List<Action> {
        val selected = candidates.filter { it.selected(source, range) }.distinct()
        val combined =
            selected
                .filter { it.implementation }
                .groupBy { it.owner to it.insertion }
                .values
                .filter { it.size > 1 && it.size == it.first().requiredCount }
                .map { Action(it.sortedBy(Candidate::declaration)) }
        // A combined repair must contain all available required members, even when individual
        // actions exceed the query limit. The compiler can accept implicitly abstract classes, so
        // successful compilation alone does not establish that all required members were generated.
        return (
            combined +
                selected.sortedByDescending { it.implementation }.map { Action(listOf(it)) }
        ).take(32)
    }
}
