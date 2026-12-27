package org.xvm.lsp.mcp

import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams
import org.eclipse.lsp4j.CallHierarchyPrepareParams
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TypeHierarchyItem
import org.eclipse.lsp4j.TypeHierarchyPrepareParams
import org.eclipse.lsp4j.TypeHierarchySubtypesParams
import org.eclipse.lsp4j.TypeHierarchySupertypesParams
import org.eclipse.lsp4j.services.TextDocumentService
import org.xvm.lsp.adapter.xdk.XdkSources

/**
 * `xtc_hierarchy`: a type's supertypes or subtypes, or a method's callers or callees, as the language server's type and
 * call hierarchies give them from the name of the declaration that a handle names ([declarations]): a tree, `depth`
 * levels deep, each node with its name, kind and `path:line`; a call's node also has the lines of its calls. A node
 * already on its own path, as a recursive call is, is marked and not followed. Of a library's type it has the subtypes in
 * the workspace: the library's own are known only while an editor has its source open.
 */
internal fun hierarchyTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_HIERARCHY, "Ecstasy hierarchy", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val symbol = arguments.text("symbol")
        val at = arguments.string("at")
        val direction = Direction.valueOf(arguments.choice("direction", Direction.entries.map { it.word }).uppercase())
        val depth = arguments.integer("depth", 1, 1..MAX_DEPTH)
        val server = workspace.ready(call)
        server.withDeclarations(symbol, roots) { found ->
            val declaration = chosen(symbol, at, found.items, roots)
            val document = TextDocumentIdentifier(declaration.location.uri)
            val position = declaration.location.range.start
            val named = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
            val library = declaration.library
            if (library && direction != Direction.SUBTYPES) throw ToolError("$named is a library's. $LIBRARY")
            val docs = server.textDocumentService
            val nodes =
                if (direction.types) {
                    val items = docs.prepareTypeHierarchy(TypeHierarchyPrepareParams(document, position)).answer().orEmpty()
                    if (items.isEmpty() && declaration.kind !in TYPE_KINDS) throw ToolError("$named is no type. $CALLS")
                    val next = { item: TypeHierarchyItem ->
                        direction.types(docs, item).filter { !library || XdkSources.file(it.uri)?.let(roots::holds) == true }
                    }
                    tree(items.flatMap(next), depth, next, { it.shown(roots) }, { it.key() }, items.map { it.key() }.toSet())
                } else {
                    val items = docs.prepareCallHierarchy(CallHierarchyPrepareParams(document, position)).answer().orEmpty()
                    if (items.isEmpty()) throw ToolError("$named is no method or function. $TYPES")
                    tree(
                        items.flatMap { direction.calls(docs, it) },
                        depth,
                        { direction.calls(docs, it.item) },
                        { it.shown(direction, roots) },
                        { it.item.key() },
                        items.map { it.key() }.toSet(),
                    )
                }
            val levels = (if (library) " in the workspace" else "") + if (depth == 1) "" else ", $depth levels deep"
            // the walk asks the server as it goes, so that it stops where the answer is full
            val lines = nodes.take(NODE_LIMIT + 1).toList()
            val notSearched = server.notSearched(found.unasked, roots)
            val header = "${direction.title} of $named$levels:\n$notSearched"
            val shown =
                lines
                    .take(NODE_LIMIT)
                    .asSequence()
                    .map { "$it\n" }
                    .fitting(TEXT_LIMIT - header.length - NOTICE_ROOM, length = String::length)
            val notice = if (shown.size < lines.size) "Shown: the first ${shown.size} lines. Lower `depth`, or follow a node.\n" else ""
            ToolResult.text(
                if (lines.isEmpty()) {
                    "$named has no ${direction.word} in the workspace${if (notSearched.isEmpty()) "." else "'s modules that compile.\n$notSearched"}"
                } else {
                    header + shown.joinToString("") +
                        notice
                },
            )
        }
    }

/** The way that a hierarchy is followed: up or down a type's, or to a callable's callers or callees. */
private enum class Direction(
    val word: String,
    val title: String,
    val types: Boolean,
) {
    SUPERTYPES("supertypes", "Supertypes", true),
    SUBTYPES("subtypes", "Subtypes", true),
    CALLERS("callers", "Callers", false),
    CALLEES("callees", "Callees", false),
    ;

    /** The types one step from [item] this way. */
    fun types(
        docs: TextDocumentService,
        item: TypeHierarchyItem,
    ): List<TypeHierarchyItem> =
        when (this) {
            SUPERTYPES -> docs.typeHierarchySupertypes(TypeHierarchySupertypesParams(item)).answer()
            else -> docs.typeHierarchySubtypes(TypeHierarchySubtypesParams(item)).answer()
        }.orEmpty()

    /** The calls one step from [item] this way: each callable, with where its calls are. */
    fun calls(
        docs: TextDocumentService,
        item: CallHierarchyItem,
    ): List<Call> =
        when (this) {
            CALLERS ->
                docs
                    .callHierarchyIncomingCalls(
                        CallHierarchyIncomingCallsParams(item),
                    ).answer()
                    .orEmpty()
                    .map { Call(it.from, it.fromRanges) }

            else ->
                docs
                    .callHierarchyOutgoingCalls(
                        CallHierarchyOutgoingCallsParams(item),
                    ).answer()
                    .orEmpty()
                    .map { Call(it.to, it.fromRanges) }
        }
}

/** A callable of a call hierarchy, and the ranges of its calls: in it for a caller, in the one that calls it for a callee. */
private data class Call(
    val item: CallHierarchyItem,
    val sites: List<Range>,
)

/** A type's identity in a tree: its file and the place of its name. */
private fun TypeHierarchyItem.key(): String = "$uri@${selectionRange.start}"

/** A callable's identity in a tree: its file and the place of its name. */
private fun CallHierarchyItem.key(): String = "$uri@${selectionRange.start}"

/** A node's line: [name], its kind and its place. */
private fun nodeLine(
    name: String,
    kind: SymbolKind,
    uri: String,
    range: Range,
    roots: Roots,
): String = "$name  ${kindName(kind)}  ${roots.shown(uri)}:${range.start.line + 1}"

/** A type as a node shows it: its qualified name, which the other tools take, its kind and place. */
private fun TypeHierarchyItem.shown(roots: Roots): String = nodeLine(detail ?: name, kind, uri, selectionRange, roots)

/** A callable as a node shows it: its name, kind and place, and the lines of its calls. */
private fun Call.shown(
    direction: Direction,
    roots: Roots,
): String {
    val lines = sites.map { it.start.line + 1 }.distinct().joinToString(", ")
    val calls = if (direction == Direction.CALLERS) "calls it at line" else "called at line"
    val plural = if (sites.map { it.start.line }.distinct().size == 1) "" else "s"
    return nodeLine(item.name, item.kind, item.uri, item.selectionRange, roots) + if (lines.isEmpty()) "" else ", $calls$plural $lines"
}

/**
 * The lines of the tree of [items], indented by their level, [depth] levels deep, each followed by what [next] leads it
 * to, made as they are read; [shown] names a node, and [key] tells nodes apart, so that one on its [path], from the
 * tree's start, is marked as such and not followed.
 */
private fun <T> tree(
    items: List<T>,
    depth: Int,
    next: (T) -> List<T>,
    shown: (T) -> String,
    key: (T) -> String,
    path: Set<String>,
    level: Int = 1,
): Sequence<String> =
    items.asSequence().flatMap { item ->
        val line = "  ".repeat(level) + shown(item)
        when {
            key(item) in path -> sequenceOf("$line  (already above: not followed)")
            level == depth -> sequenceOf(line)
            else -> sequenceOf(line) + tree(next(item), depth, next, shown, key, path + key(item), level + 1)
        }
    }

private const val MAX_DEPTH = 5

/** How many lines of a tree are made at most, each node one request of the server, before they are fitted into the answer. */
private const val NODE_LIMIT = 500

/** The room kept for the notice of a cut tree. */
private const val NOTICE_ROOM = 100

private const val CALLS = "A type has `supertypes` and `subtypes`; a method or function has `callers` and `callees`."
private const val TYPES = "A method or function has `callers` and `callees`; a type has `supertypes` and `subtypes`."
private const val LIBRARY =
    "Of a library's declarations, only a type's `subtypes` in the workspace are followed; $XTC_REFERENCES lists what uses one."

private const val DESCRIPTION =
    "Follows the Ecstasy declaration that `symbol` names through a hierarchy: a type's `supertypes` or `subtypes`, " +
        "or a method's or function's `callers` or `callees`; of a library's type, the `subtypes` in the workspace. It " +
        "answers a tree, `depth` levels deep (1 by default, at most 5): each node with its name, kind and path:line " +
        "(1-based), a type's by its qualified name, which the other tools take, and a call's with the lines of its " +
        "calls. `symbol` is a qualified name as $XTC_SEARCH lists it, or any end of it after a dot or the colon; " +
        "overloads share a name, and `at`, a path:line, picks one."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A qualified name as $XTC_SEARCH lists it, such as Shapes:Shape, or an end of it."
        },
        "at": {
          "type": "string",
          "description": "The path:line of the declaration, as $XTC_SEARCH lists it, when several share the name."
        },
        "direction": {
          "type": "string",
          "enum": ["supertypes", "subtypes", "callers", "callees"],
          "description": "supertypes or subtypes of a type; callers or callees of a method or function."
        },
        "depth": {
          "type": "integer",
          "minimum": 1,
          "maximum": 5,
          "description": "How many levels of the tree to follow; 1 by default."
        }
      },
      "required": ["symbol", "direction"],
      "additionalProperties": false
    }
    """.trimIndent()
