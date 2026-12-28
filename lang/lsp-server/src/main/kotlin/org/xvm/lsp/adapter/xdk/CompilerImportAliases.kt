package org.xvm.lsp.adapter.xdk

import org.xvm.asm.Component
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
            val target = constants[alias.namedIdentities().lastOrNull() ?: identity]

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
 * What the names that each source's import statements write refer to: the imported name, the alias, and the types, packages
 * and module before them, each as the compiler resolved it. The name of a method is left out, as it can stand for several.
 */
internal fun compilerImportNames(
    nodes: List<AstNode>,
    symbol: (IdentityConstant) -> SemanticModel.SymbolId?,
): Map<String?, List<SemanticModel.Occurrence>> =
    nodes
        .filterIsInstance<ImportStatement>()
        .flatMap { statement ->
            val named = statement.namedIdentities()
            val alias = statement.aliasToken?.takeIf { it !== statement.qualifiedNameTokens.lastOrNull() }
            (statement.names().zip(named) + listOfNotNull(alias?.to(named.lastOrNull())))
                .mapNotNull { (name, target) ->
                    fun position(at: Long) = SemanticModel.Position(Source.calculateLine(at), Source.calculateOffset(at))
                    (target as? IdentityConstant)?.takeUnless { it is MultiMethodConstant }?.let(symbol)?.let {
                        val range = SemanticModel.Range(position(name.startPosition), position(name.endPosition))
                        statement.source?.fileName to
                            SemanticModel.Occurrence(range, name.valueText, SemanticModel.Role.REFERENCE, it, type = null)
                    }
                }
        }.groupBy({ it.first }, { it.second })

private fun ImportStatement.names(): List<Token> = qualifiedNameTokens.filter { it.id == Token.Id.IDENTIFIER }

/** What each name of this import names, as far as the compiler resolved them: [namedIdentity]. */
private fun ImportStatement.namedIdentities(): List<Constant> =
    nameResolver.resolvedNames.let { resolved ->
        names().zip(resolved).mapIndexed { index, (name, target) ->
            namedIdentity(this, name.valueText, resolved.getOrNull(index - 1), target)
        }
    }

/**
 * What [name] names, which the compiler resolved to [target], in the type or import [node], after a name that it resolved to
 * [before], or as the first. The compiler goes on from a package that imports a module to that module, and keeps the module
 * alone. The name is the package's where one of that name, in [before] or else around [node], innermost first, or imported
 * there, imports that very module; any other name is what the compiler resolved it to.
 */
internal fun namedIdentity(
    node: AstNode,
    name: String,
    before: Constant?,
    target: Constant,
): Constant = (target as? ModuleConstant)?.let { importingPackage(node, name, before, it) } ?: target

private fun importingPackage(
    node: AstNode,
    name: String,
    before: Constant?,
    module: ModuleConstant,
): PackageConstant? {
    // no source declares the package that each module has for ecstasy
    fun Component.importing(): PackageConstant? =
        (getChild(name) as? PackageStructure)
            ?.takeIf { name != X_PKG_IMPORT && it.isModuleImport && it.importedModule?.identityConstant == module }
            ?.identityConstant as? PackageConstant

    fun ImportStatement.importing(): PackageConstant? =
        when {
            isWildcard -> importedIdentity?.component?.importing()
            aliasName == name && importedIdentity == module -> namedIdentities().lastOrNull() as? PackageConstant
            else -> null
        }

    if (before != null) return (before as? IdentityConstant)?.component?.importing()
    return generateSequence(node.parent) { it.parent }.firstNotNullOfOrNull { around ->
        when (around) {
            is StatementBlock ->
                around
                    .childNodes()
                    .filterIsInstance<ImportStatement>()
                    .filter { it !== node }
                    .firstNotNullOfOrNull { it.importing() }

            is TypeCompositionStatement -> around.component?.importing()

            else -> null
        }
    }
}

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
