package org.xvm.lsp.mcp

import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams
import org.eclipse.lsp4j.CallHierarchyPrepareParams
import org.eclipse.lsp4j.Location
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
 * the workspace, and of a library's method the callers there. The answer says what a direction leaves out
 * ([Direction.leftOut]). A change of the workspace during the walk, which leaves the server's items of the tree behind,
 * starts the call again ([Overtaken]).
 */
internal fun hierarchyTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_HIERARCHY, "Ecstasy hierarchy", DESCRIPTION, HierarchyArguments) { call ->
        val symbol = call[symbol]
        val at = call[at]
        val direction = call[direction]
        val depth = call[depth]
        val server = workspace.ready(call)
        server.withDeclarations(symbol, roots) { found ->
            val declaration = chosen(symbol, at, found.items, roots)
            val document = TextDocumentIdentifier(declaration.location.uri)
            val position = declaration.location.range.start
            val named = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
            val library = declaration.library
            if (library && !direction.ofLibrary) throw ToolError("$named is a library's. $LIBRARY")
            val docs = server.textDocumentService
            val levels = (if (library) " in the workspace" else "") + if (depth == 1) "" else ", $depth levels deep"
            val notSearched = server.notSearched(found.unasked, roots)
            val leftOut = direction.leftOut?.let { "$it\n" }.orEmpty()
            val header = "${direction.title} of $named$levels:\n$notSearched"
            val room = TEXT_LIMIT - header.length - leftOut.length - NOTICE_ROOM
            // the server's items name a compile of the workspace, and lead nowhere once it has another
            val (shown, cut) =
                if (direction.types) {
                    val prepare = { docs.prepareTypeHierarchy(TypeHierarchyPrepareParams(document, position)).answer().orEmpty() }
                    val items = prepare()
                    if (items.isEmpty()) {
                        if (declaration.kind !in TYPE_KINDS) throw ToolError("$named is no type. ${if (library) LIBRARY else CALLS}")
                        if (!library) throw ToolError(unplaced(named, "type"))
                    }
                    val next = { item: TypeHierarchyItem ->
                        direction.types(docs, item).filter { !library || XdkSources.file(it.uri)?.let(roots::holds) == true }
                    }
                    tree(items, depth, next, { it }, { it.key() }, { it.shown(roots) }).fitted(room) { prepare() == items }
                } else {
                    val prepare = { docs.prepareCallHierarchy(CallHierarchyPrepareParams(document, position)).answer().orEmpty() }
                    val items = prepare()
                    if (items.isEmpty()) {
                        if (declaration.kind !in METHOD_KINDS) {
                            throw ToolError("$named is no method or function. ${if (library) LIBRARY else TYPES}")
                        }
                        if (!library) throw ToolError(unplaced(named, "call"))
                    }
                    tree(items, depth, { direction.calls(docs, it) }, Call::item, { it.key() }, { it.shown(direction, roots) })
                        .fitted(room) { prepare() == items }
                }
            val notice = if (cut) "Shown: the first ${shown.size} lines. Lower `depth`, or follow a node.\n" else ""
            ToolResult.text(
                if (shown.isEmpty() && !cut) {
                    "$named has no ${direction.word} in the workspace" +
                        (if (notSearched.isEmpty()) ".\n" else "'s modules that compile.\n$notSearched") + leftOut
                } else {
                    header + shown.joinToString("") + notice + leftOut
                },
            )
        }
    }

/**
 * The way that a hierarchy is followed: up or down a type's, or to a callable's callers or callees; [ofLibrary] when a
 * library's declaration is followed this way too, to what the workspace has; [leftOut] what the server's hierarchies do
 * not have this way, which the answer says.
 */
private enum class Direction(
    val title: String,
    val types: Boolean,
    val ofLibrary: Boolean,
    val leftOut: String?,
) {
    SUPERTYPES("Supertypes", true, false, "A library's types are left out; $XTC_MEMBERS lists what the type takes from each."),
    SUBTYPES("Subtypes", true, true, null),
    CALLERS("Callers", false, true, CALLS_BOUND),
    CALLEES("Callees", false, false, "Calls of a library's methods are left out. $CALLS_BOUND"),
    ;

    /** The direction as the argument names it. */
    val word: String get() = name.lowercase()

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

/**
 * Why the [kind] hierarchy of [named], a workspace's declaration, has no start: the server's graph does not have it now.
 * A library's declaration that no module names has none, and so no subtypes or callers.
 */
private fun unplaced(
    named: String,
    kind: String,
): String =
    "The language server has no $kind hierarchy of $named now; a compile of the workspace may not have ended. " +
        "$XTC_STATUS says whether the compiler is busy."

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
): String = "$name  ${kindName(kind)}  ${roots.shown(Location(uri, range))}"

/** A type as a node shows it: its qualified name, which the other tools take, its kind and place. */
private fun TypeHierarchyItem.shown(roots: Roots): String = nodeLine(detail ?: name, kind, uri, selectionRange, roots)

/** A callable as a node shows it: its name, kind and place, and the lines of its calls. */
private fun Call.shown(
    direction: Direction,
    roots: Roots,
): String {
    val lines = sites.map { it.start.line + 1 }.distinct()
    val calls = if (direction == Direction.CALLERS) "calls it at line" else "called at line"
    val plural = if (lines.size == 1) "" else "s"
    return nodeLine(item.name, item.kind, item.uri, item.selectionRange, roots) +
        if (lines.isEmpty()) "" else ", $calls$plural ${lines.joinToString(", ")}"
}

/**
 * The tree's first lines that fit in [room], each with its newline, at most [NODE_LIMIT], made as the walk asks the server
 * for them, so that it stops where the answer is full, and whether it has more; [Overtaken] unless the tree's start is
 * [unchanged] after the walk.
 */
private fun Sequence<String>.fitted(
    room: Int,
    unchanged: () -> Boolean,
): Pair<List<String>, Boolean> {
    var made = 0
    val shown =
        take(NODE_LIMIT + 1)
            .onEach { made++ }
            .map { "$it\n" }
            .fitting(room, length = String::length)
            .take(NODE_LIMIT)
    if (!unchanged()) throw Overtaken("The workspace changed")
    return shown to (made > shown.size)
}

/**
 * The lines of the tree that starts at [starts], indented by their level, [depth] levels deep: the nodes that [next]
 * leads each to, made as they are read, each followed by its own; [shown] names a node, [item] is the start of its next
 * step, and [key] tells those apart, so that a node on its path from the tree's start is marked as such and not followed.
 */
private fun <I, N> tree(
    starts: List<I>,
    depth: Int,
    next: (I) -> List<N>,
    item: (N) -> I,
    key: (I) -> String,
    shown: (N) -> String,
): Sequence<String> {
    fun walk(
        nodes: List<N>,
        path: Set<String>,
        level: Int,
    ): Sequence<String> =
        nodes.asSequence().flatMap { node ->
            val line = "  ".repeat(level) + shown(node)
            val id = key(item(node))
            when {
                id in path -> sequenceOf("$line  (already above: not followed)")

                level == depth -> sequenceOf(line)

                else ->
                    sequence {
                        yield(line)
                        yieldAll(walk(next(item(node)), path + id, level + 1))
                    }
            }
        }
    return walk(starts.flatMap(next), starts.map(key).toSet(), 1)
}

/** How many lines of a tree are made at most, each node one request of the server, before they are fitted into the answer. */
private const val NODE_LIMIT = 500

/** The room kept for the notice of a cut tree. */
private const val NOTICE_ROOM = 100

private const val CALLS = "A type has `supertypes` and `subtypes`; a method or function has `callers` and `callees`."
private const val TYPES = "A method or function has `callers` and `callees`; a type has `supertypes` and `subtypes`."
private const val CALLS_BOUND =
    "A call is one of the method that the compiler binds it to, such as an interface's, and not of those that override " +
        "it; calls by an operator are left out."
private const val LIBRARY =
    "Of a library's declarations, only a type's `subtypes` and a method's `callers` in the workspace are followed; " +
        "$XTC_REFERENCES lists what uses one."

private const val DESCRIPTION =
    "Follows the Ecstasy declaration that `symbol` names through a hierarchy: a type's `supertypes` or `subtypes`, " +
        "or a method's or function's `callers` or `callees`; of a library's, the `subtypes` or `callers` in the workspace. It " +
        "answers a tree, `depth` levels deep: each node with its name, kind and path:line " +
        "(1-based), a type's by its qualified name, which the other tools take, and a call's with the lines of its " +
        "calls, each one of the method that the compiler binds it to, such as an interface's. `symbol` is a qualified " +
        "name as $XTC_SEARCH lists it, or any end of it after a dot or the colon; " +
        "overloads share a name, and `at`, a path:line, picks one."

private object HierarchyArguments : SymbolArguments() {
    val direction by choice<Direction>("supertypes or subtypes of a type; callers or callees of a method or function.")
    val depth by integer(1..5, "How many levels of the tree to follow.").default(1)
}
