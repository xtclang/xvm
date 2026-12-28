package org.xvm.lsp.adapter.xdk

import java.util.UUID
import java.util.List.copyOf as immutableList
import java.util.Map.copyOf as immutableMap

/**
 * Immutable semantic facts copied from one compilation, with no compiler or LSP protocol objects.
 * Queries can run concurrently without an ambient constant pool or error listener. IDs belong to
 * this compilation snapshot; document views from one extraction share IDs. The adapter associates
 * them with source versions. Missing facts are null, never inferred from spelling.
 */
class SemanticModel
    internal constructor(
        val id: UUID,
        val status: Status,
        val sourceName: String?,
        private val facts: Facts,
        occurrences: List<Occurrence>,
        expressions: List<ExpressionType>,
        calls: List<CallSite> = emptyList(),
        functionCalls: List<FunctionCallSite> = emptyList(),
        imports: List<ImportAlias> = emptyList(),
        lambdas: List<LambdaSite> = emptyList(),
        sourceLinks: List<SourceLink> = emptyList(),
        importNames: List<Occurrence> = emptyList(),
    ) {
        /** How much semantic information this compilation snapshot could establish. */
        enum class Status {
            UNAVAILABLE,
            PARTIAL,
            COMPLETE,
        }

        /** Language declaration category exposed independently of compiler implementation classes. */
        enum class SymbolKind {
            MODULE,
            PACKAGE,
            TYPE,
            METHOD,
            PROPERTY,
            VARIABLE,
            PARAMETER,
            TYPE_PARAMETER,
        }

        /** Whether a source occurrence declares a symbol or refers to an existing declaration. */
        enum class Role {
            DECLARATION,
            REFERENCE,
        }

        /** Read/write role of a bound source occurrence. */
        enum class Usage {
            READ,
            WRITE,
            READ_WRITE,
        }

        /** Declaration properties used by editor presentation and semantic highlighting. */
        enum class Modifier {
            READONLY,
            STATIC,
            ABSTRACT,
        }

        /** Resolved class format, including declarations supplied by binary dependencies. */
        enum class TypeCategory {
            CLASS,
            INTERFACE,
            MIXIN,
            SERVICE,
            CONST,
            ENUM,
            ENUM_VALUE,
        }

        /** Structural type form retained without exposing a compiler TypeConstant. */
        enum class TypeForm {
            NAMED,
            FORMAL,
            PARAMETERIZED,
            IMMUTABLE,
            SERVICE,
            ACCESS,
            ANNOTATED,
            UNION,
            INTERSECTION,
            DIFFERENCE,
            RECURSIVE,
            OTHER,
        }

        /** Zero-based line and UTF-16 column. */
        data class Position(
            val line: Int,
            val column: Int,
        ) : Comparable<Position> {
            init {
                require(line >= 0 && column >= 0) { "Negative source position" }
            }

            override fun compareTo(other: Position): Int = compareValuesBy(this, other, Position::line, Position::column)
        }

        /** Half-open range within [sourceName]. */
        data class Range(
            val start: Position,
            val end: Position,
        ) {
            init {
                require(start <= end) { "Reversed source range" }
            }

            operator fun contains(position: Position): Boolean = position in start..<end
        }

        /** Snapshot-local symbol identity; the snapshot token prevents mixing IDs from different analyses. */
        data class SymbolId(
            val snapshot: UUID,
            val index: Int,
        )

        /** Snapshot-local type identity; indices are meaningful only within their originating analysis. */
        data class TypeId(
            val snapshot: UUID,
            val index: Int,
        )

        /**
         * A declaration location in the source tree; the name follows the compiler's Source identity.
         */
        data class SourceLocation(
            val sourceName: String?,
            val range: Range,
        )

        /** A written import and its resolved source declaration; targets may be read-only libraries. */
        data class SourceLink(
            val range: Range,
            val target: SourceLocation,
        )

        val sourceLinks: List<SourceLink> = immutableList(sourceLinks)

        /**
         * Arguments are generic arguments; underlying types are a modifier's base or a relational
         * type's ordered operands. Display text is for presentation, not identity or assignability.
         */
        @ConsistentCopyVisibility
        data class Type
            internal constructor(
                val id: TypeId,
                val displayName: String,
                val form: TypeForm,
                val arguments: List<TypeId>,
                val underlying: List<TypeId>,
                val nullable: Boolean,
            )

        /** Detached signature parameter, including formal-type and default-value flags. */
        data class Parameter(
            val name: String?,
            val type: TypeId,
            val typeParameter: Boolean,
            val defaulted: Boolean,
        )

        /** Compiler-selected visible parameter slot, independent of its spelling and register. */
        data class ParameterSlot(
            val method: SymbolId,
            val index: Int,
        )

        /** Declared signature, including formal type parameters and conditional returns. */
        @ConsistentCopyVisibility
        data class Signature
            internal constructor(
                val parameters: List<Parameter>,
                val returns: List<TypeId>,
                val conditional: Boolean,
            )

        /** Detached declaration facts shared by navigation, references, signatures and highlighting. */
        data class Symbol(
            val id: SymbolId,
            val name: String,
            val kind: SymbolKind,
            val declaration: Range?,
            val type: TypeId?,
            val signature: Signature?,
            val declarationSource: String?,
            val modifiers: Set<Modifier> = emptySet(),
            val inferred: Boolean = false,
            val dependency: XdkDependency.SymbolKey? = null,
            val renameable: Boolean = false,
            val documentation: String? = null,
            val typeCategory: TypeCategory? = null,
            /** A static callable excluding constructors, as defined by the compiler. */
            val isFunction: Boolean = false,
            /** Resolved ownership in the bundled XDK, independently of source attachments. */
            val isDefaultLibrary: Boolean = false,
            /** First written header token, including modifiers/annotations; absent on generated declarations. */
            val headerStart: Position? = null,
            /**
             * Where its identity places it; null for a module, which is in none, and for a declaration whose identity is in
             * no module or that has none.
             */
            val place: Place? = null,
        )

        /**
         * The qualified name of the module that declares a declaration, and the names of the packages, types, properties
         * and methods that it is in there, outermost first, as a source writes them.
         */
        data class Place(
            val module: String,
            val containers: List<String>,
        )

        /** A written name; a null symbol explicitly represents an unresolved occurrence. */
        data class Occurrence(
            val range: Range,
            val name: String,
            val role: Role,
            val symbol: SymbolId?,
            val type: TypeId?,
            val usage: Usage? = null,
            /** This particular use names an annotation; ordinary uses retain their type category. */
            val annotation: Boolean = false,
        )

        /** Source expression range paired with its type in this semantic snapshot. */
        data class ExpressionType(
            val range: Range,
            val type: TypeId,
        )

        /** Validated source lambda signature; capture parameters are absent from its function type. */
        data class LambdaSite(
            val arrow: Range,
            val signature: Signature,
        )

        /** Mapping from a written argument range to its compiler-selected parameter slot. */
        data class CallArgument(
            val range: Range,
            val parameterIndex: Int,
            val named: Boolean = false,
        )

        /** Selected signature after inference; parameter indices exclude hidden type parameters. */
        @ConsistentCopyVisibility
        data class CallSite
            internal constructor(
                val range: Range,
                val callee: Range,
                val method: SymbolId,
                val signature: Signature,
                val arguments: List<CallArgument>,
                val caller: SymbolId? = null,
            )

        /** Validated function signature without an invented runtime target or parameter names. */
        @ConsistentCopyVisibility
        data class FunctionCallSite
            internal constructor(
                val range: Range,
                val callee: Range,
                val signature: Signature,
                val arguments: List<CallArgument>,
            )

        /**
         * Source callable boundaries, including lambdas whose compiler methods have synthetic names.
         */
        data class Callable(
            val symbol: SymbolId,
            val location: SourceLocation,
            val selection: Range,
        )

        /** Declared symbol and the resolved supertype contributed to it. */
        data class Supertype(
            val symbol: SymbolId,
            val type: TypeId,
        )

        /**
         * Direct declared extends/implements relationships, copied only from a successful compilation.
         */
        data class TypeDeclaration(
            val symbol: SymbolId,
            val category: String,
            val location: SourceLocation,
            val parents: List<Supertype>,
        )

        /**
         * Explicit local import name and the compiler-bound occurrences visible through this import.
         */
        class ImportAlias(
            val name: String,
            val declaration: Range,
            uses: List<Range>,
        ) {
            val uses: List<Range> = immutableList(uses)
        }

        val imports: List<ImportAlias> = immutableList(imports)

        fun importAt(
            line: Int,
            column: Int,
        ): ImportAlias? =
            imports.singleOrNull { alias ->
                val position = Position(line, column)
                position in alias.declaration || alias.uses.any { position in it }
            }

        val symbols: List<Symbol> = facts.symbols
        val types: List<Type> = facts.types
        val occurrences: List<Occurrence> = immutableList(occurrences)

        /**
         * The names that import statements write, as uses of what they name ([compilerImportNames]). [occurrences] has
         * none of them, as refactorings edit by those: a rename finds imports by [CompilerRenameFacts.typeNames], and the
         * others compile their result.
         */
        val importNames: List<Occurrence> = immutableList(importNames)
        val expressions: List<ExpressionType> = immutableList(expressions)
        val calls: List<CallSite> = immutableList(calls)
        val functionCalls: List<FunctionCallSite> = immutableList(functionCalls)
        val lambdas: List<LambdaSite> = immutableList(lambdas)
        val typeDeclarations: Map<SymbolId, TypeDeclaration> = facts.typeDeclarations
        val callables: Map<SymbolId, Callable> = facts.callables
        val parameters: Map<SymbolId, ParameterSlot> = facts.parameters

        /** One immutable symbol/type table shared by every source view of the compilation. */
        internal class Facts(
            symbols: Map<SymbolId, Symbol>,
            types: Map<TypeId, Type>,
            typeDeclarations: Map<SymbolId, TypeDeclaration> = emptyMap(),
            typeDefinitions: Map<TypeId, List<SymbolId>> = emptyMap(),
            implementations: Map<SymbolId, List<SymbolId>> = emptyMap(),
            callables: Map<SymbolId, Callable> = emptyMap(),
            declarations: Map<SymbolId, List<SymbolId>> = emptyMap(),
            parameters: Map<SymbolId, ParameterSlot> = emptyMap(),
        ) {
            val symbolsById: Map<SymbolId, Symbol> = immutableMap(symbols)
            val typesById: Map<TypeId, Type> = immutableMap(types)
            val symbols: List<Symbol> = immutableList(symbols.values)
            val types: List<Type> = immutableList(types.values)
            val typeDeclarations: Map<SymbolId, TypeDeclaration> = immutableMap(typeDeclarations)
            val typeDefinitions: Map<TypeId, List<SymbolId>> = immutableMap(typeDefinitions.mapValues { immutableList(it.value) })
            val implementations: Map<SymbolId, List<SymbolId>> = immutableMap(implementations.mapValues { immutableList(it.value) })
            val callables: Map<SymbolId, Callable> = immutableMap(callables)
            val declarations: Map<SymbolId, List<SymbolId>> = immutableMap(declarations.mapValues { immutableList(it.value) })
            val parameters: Map<SymbolId, ParameterSlot> = immutableMap(parameters)
        }

        /** IDs from another snapshot return no result. */
        fun symbol(id: SymbolId): Symbol? = facts.symbolsById[id]

        /** IDs from another snapshot return no result. */
        fun type(id: TypeId): Type? = facts.typesById[id]

        fun occurrenceAt(
            line: Int,
            column: Int,
        ): Occurrence? {
            val position = Position(line, column)
            return occurrences
                .filter { position in it.range }
                .minWithOrNull(compareBy(innermost) { it.range })
        }

        fun symbolAt(
            line: Int,
            column: Int,
        ): Symbol? = occurrenceAt(line, column)?.symbol?.let(::symbol)

        /** The symbol whose references a client asks for here: [symbolAt], or what a name in an import statement names. */
        fun referencedAt(
            line: Int,
            column: Int,
        ): SymbolId? =
            occurrenceAt(line, column)?.symbol
                ?: importNames.firstOrNull { Position(line, column) in it.range }?.symbol

        /** An unresolved written name must not borrow an enclosing call's type. */
        fun typeAt(
            line: Int,
            column: Int,
        ): Type? {
            occurrenceAt(line, column)?.let {
                return it.type?.let(::type)
            }
            val position = Position(line, column)
            return expressions
                .filter { position in it.range }
                .minWithOrNull(compareBy(innermost) { it.range })
                ?.type
                ?.let(::type)
        }

        fun definitionAt(
            line: Int,
            column: Int,
        ): Range? = definitionLocationAt(line, column)?.takeIf { it.sourceName == sourceName }?.range

        /** Resolve a declaration in any source of this compilation, retaining its source identity. */
        fun definitionLocationAt(
            line: Int,
            column: Int,
        ): SourceLocation? =
            symbolAt(line, column)?.let { symbol ->
                symbol.declaration?.let { SourceLocation(symbol.declarationSource, it) }
            }

        /** Local aliases stay local; overrides expose their written contracts, never runtime bodies. */
        fun declarationLocationsAt(
            line: Int,
            column: Int,
        ): List<SourceLocation> {
            importAt(line, column)?.let {
                return listOf(SourceLocation(sourceName, it.declaration))
            }
            val symbol = symbolAt(line, column) ?: return emptyList()
            return locations(facts.declarations[symbol.id].orEmpty()).ifEmpty {
                locations(listOf(symbol.id))
            }
        }

        /**
         * Nominal types, flow-narrowed values and selected call results; never follow generic
         * arguments.
         */
        fun typeDefinitionLocationsAt(
            line: Int,
            column: Int,
        ): List<SourceLocation> {
            val symbol = symbolAt(line, column)
            symbol
                ?.takeIf { it.kind == SymbolKind.TYPE || it.kind == SymbolKind.TYPE_PARAMETER }
                ?.let {
                    return locations(listOf(it.id))
                }
            val position = Position(line, column)
            val resultTypes =
                if (symbol?.kind == SymbolKind.METHOD) {
                    val signature =
                        calls.firstOrNull { position in it.callee }?.signature
                            ?: symbol.signature.takeIf {
                                occurrenceAt(line, column)?.role == Role.DECLARATION
                            }
                    signature?.returns.orEmpty()
                } else {
                    listOfNotNull(typeAt(line, column)?.id)
                }
            return locations(resultTypes.flatMap { facts.typeDefinitions[it].orEmpty() })
        }

        /**
         * Worker inspection copies type/member implementations, including property fields and
         * accessors.
         */
        fun implementationLocationsAt(
            line: Int,
            column: Int,
        ): List<SourceLocation> {
            val symbol = symbolAt(line, column) ?: return emptyList()
            return implementationLocations(listOf(symbol.id))
        }

        /** What implements any of the declarations [ids]. */
        fun implementationLocations(ids: List<SymbolId>): List<SourceLocation> =
            locations(ids.flatMap { facts.implementations[it].orEmpty() })

        private fun locations(ids: List<SymbolId>): List<SourceLocation> =
            ids
                .mapNotNull { id ->
                    symbol(id)?.let { symbol ->
                        symbol.declaration?.let { SourceLocation(symbol.declarationSource, it) }
                    }
                }.distinct()

        fun referencesAt(
            line: Int,
            column: Int,
            includeDeclaration: Boolean,
        ): List<Range> {
            val symbol = symbolAt(line, column) ?: return emptyList()
            return occurrences
                .asSequence()
                .filter {
                    it.symbol == symbol.id && (includeDeclaration || it.role != Role.DECLARATION)
                }.map { it.range }
                .distinct()
                .sortedWith(sourceOrder)
                .toList()
        }

        internal companion object {
            private val sourceOrder = compareBy(Range::start, Range::end)
            private val innermost = compareByDescending(Range::start).thenBy(Range::end)

            /**
             * Merge detached tables after the compiler worker has proven cross-module identity aliases.
             */
            fun joined(
                models: List<SemanticModel>,
                aliases: Map<SymbolId, SymbolId>,
            ): List<SemanticModel> {
                fun canonical(id: SymbolId): SymbolId = aliases[id] ?: id
                val tables = models.distinctBy { it.id }.map { it.facts }
                val symbols = tables.flatMap { it.symbols }.associateBy { it.id }
                val facts =
                    Facts(
                        symbols.values
                            .groupBy { canonical(it.id) }
                            .mapValues { (id, candidates) ->
                                symbols[id] ?: candidates.first().copy(id = id)
                            },
                        tables.flatMap { it.types }.associateBy { it.id },
                        tables
                            .flatMap { it.typeDeclarations.values }
                            .associate { declaration ->
                                val id = canonical(declaration.symbol)
                                id to
                                    declaration.copy(
                                        symbol = id,
                                        parents =
                                            declaration.parents.map {
                                                it.copy(symbol = canonical(it.symbol))
                                            },
                                    )
                            },
                        tables
                            .flatMap { it.typeDefinitions.entries }
                            .associate { (type, ids) -> type to ids.map(::canonical).distinct() },
                        tables
                            .flatMap { it.implementations.entries }
                            .groupBy({ canonical(it.key) }, { it.value })
                            .mapValues { (_, groups) -> groups.flatten().map(::canonical).distinct() },
                        tables
                            .flatMap { it.callables.values }
                            .associate { callable ->
                                val id = canonical(callable.symbol)
                                id to callable.copy(symbol = id)
                            },
                        tables
                            .flatMap { it.declarations.entries }
                            .groupBy({ canonical(it.key) }, { it.value })
                            .mapValues { (_, groups) -> groups.flatten().map(::canonical).distinct() },
                        tables
                            .flatMap { it.parameters.entries }
                            .associate { (id, slot) ->
                                canonical(id) to slot.copy(method = canonical(slot.method))
                            },
                    )
                return models.map { model ->
                    SemanticModel(
                        model.id,
                        model.status,
                        model.sourceName,
                        facts,
                        model.occurrences.map { it.copy(symbol = it.symbol?.let(::canonical)) },
                        model.expressions,
                        model.calls.map {
                            it.copy(method = canonical(it.method), caller = it.caller?.let(::canonical))
                        },
                        model.functionCalls,
                        model.imports,
                        lambdas = model.lambdas,
                        sourceLinks = model.sourceLinks,
                        importNames = model.importNames.map { it.copy(symbol = it.symbol?.let(::canonical)) },
                    )
                }
            }
        }
    }
