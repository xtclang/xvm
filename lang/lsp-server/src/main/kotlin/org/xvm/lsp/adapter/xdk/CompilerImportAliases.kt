package org.xvm.lsp.adapter.xdk

import org.xvm.asm.Component.Format
import org.xvm.asm.Constant
import org.xvm.asm.Constants.ECSTASY_MODULE
import org.xvm.asm.Constants.X_PKG_IMPORT
import org.xvm.asm.PackageStructure
import org.xvm.asm.constants.IdentityConstant
import org.xvm.asm.constants.ModuleConstant
import org.xvm.asm.constants.MultiMethodConstant
import org.xvm.asm.constants.PackageConstant
import org.xvm.compiler.Source
import org.xvm.compiler.Token
import org.xvm.compiler.ast.AstNode
import org.xvm.compiler.ast.ImportStatement
import org.xvm.compiler.ast.NameExpression
import org.xvm.compiler.ast.NamedTypeExpression
import org.xvm.compiler.ast.StatementBlock
import org.xvm.compiler.ast.TypeCompositionStatement

/** Copy explicit aliases using resolved identity and lexical import ownership; retain no syntax. */
internal fun compilerImportAliases(
    nodes: List<AstNode>,
    source: String?,
    occurrences: Map<SemanticModel.SourceLocation, SemanticModel.Occurrence>,
    constants: Map<Constant, SemanticModel.SymbolId>,
): List<SemanticModel.ImportAlias> {
    val imports =
        nodes.filterIsInstance<ImportStatement>().filter {
            it.source?.fileName == source && !it.isWildcard
        }
    return imports
        // A written "as Box" is an alias even when it currently matches the imported name.
        // Conditional imports use the compiler's resolved scope and retain its warning.
        .filter { it.aliasToken !== it.qualifiedNameTokens.lastOrNull() }
        .mapNotNull { alias ->
            val token = alias.aliasToken ?: return@mapNotNull null
            val identity = alias.importedIdentity ?: return@mapNotNull null
            val target = constants[identity]

            fun range(
                start: Long,
                end: Long,
            ) = SemanticModel.Range(
                SemanticModel.Position(
                    Source.calculateLine(start),
                    Source.calculateOffset(start),
                ),
                SemanticModel.Position(Source.calculateLine(end), Source.calculateOffset(end)),
            )
            val uses =
                nodes
                    .filter { it.source?.fileName == source }
                    .mapNotNull { node ->
                        val first =
                            when (node) {
                                is NameExpression -> node.nameToken.takeIf { node.leftExpression == null }
                                is NamedTypeExpression -> node.nameBindings.firstOrNull()?.name()
                                else -> null
                            } ?: return@mapNotNull null
                        if (first.valueText != alias.aliasName) return@mapNotNull null
                        val at = range(first.startPosition, first.endPosition)
                        val occurrence = occurrences[SemanticModel.SourceLocation(source, at)]
                        if (target == null || occurrence?.symbol != target) return@mapNotNull null
                        val owner =
                            generateSequence(node.parent) { it.parent }
                                .filterIsInstance<StatementBlock>()
                                .firstNotNullOfOrNull { block ->
                                    imports.lastOrNull {
                                        it.parentBlock === block &&
                                            it.aliasName == alias.aliasName &&
                                            it.startPosition < first.startPosition
                                    }
                                }
                        at.takeIf { owner === alias }
                    }.distinct()
            SemanticModel.ImportAlias(
                alias.aliasName,
                range(token.startPosition, token.endPosition),
                uses,
            )
        }
}

/**
 * What the names that each source's import statements write refer to: the alias, the imported name and the packages and
 * types it is in. The compiler gives only the import's own target: a type that only inherits it, and the names before
 * that one, are left out, and so is a method, as its name can be several.
 */
internal fun compilerImportNames(
    nodes: List<AstNode>,
    symbol: (IdentityConstant) -> SemanticModel.SymbolId?,
): Map<String?, List<SemanticModel.Occurrence>> =
    nodes
        .filterIsInstance<ImportStatement>()
        .flatMap { statement ->
            val names = statement.qualifiedNameTokens.filter { it.id == Token.Id.IDENTIFIER }
            val imported = statement.importedIdentity?.takeUnless { it is MultiMethodConstant } ?: return@flatMap emptyList()
            // what a module or a package has is its own, by whatever name the module was imported
            val path =
                names.asReversed().zip(generateSequence(imported) { it.parentConstant }.asIterable()).takeWhile { (name, target) ->
                    target === imported || target is ModuleConstant || target is PackageConstant || target.name == name.valueText
                }
            val alias = statement.aliasToken?.takeIf { it !== statement.qualifiedNameTokens.lastOrNull() }?.let { it to imported }
            (path + listOfNotNull(alias)).mapNotNull { (name, target) ->
                fun position(at: Long) = SemanticModel.Position(Source.calculateLine(at), Source.calculateOffset(at))
                symbol(target)?.let {
                    val range = SemanticModel.Range(position(name.startPosition), position(name.endPosition))
                    statement.source?.fileName to
                        SemanticModel.Occurrence(range, name.valueText, SemanticModel.Role.REFERENCE, it, type = null)
                }
            }
        }.groupBy({ it.first }, { it.second })

/** The language's implicit module name, independent of the configured module path. */
internal val implicitModuleAliases: Map<String, String> = mapOf(ECSTASY_MODULE to X_PKG_IMPORT)

/** Module-level imports can be spelled in any member of the same compilation. */
internal fun compilerModuleAliases(nodes: List<AstNode>): Map<String, String> =
    nodes
        .filterIsInstance<TypeCompositionStatement>()
        .mapNotNull { node ->
            val structure = node.component as? PackageStructure ?: return@mapNotNull null
            if (!structure.isModuleImport || structure.parent.format != Format.MODULE) return@mapNotNull null
            // A compilation that failed before linking its imported modules has none to reuse.
            val imported = structure.importedModule ?: return@mapNotNull null
            imported.identityConstant.name to structure.identityConstant.pathString
        }.toMap() + implicitModuleAliases
