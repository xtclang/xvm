package org.xvm.lsp.mcp

import org.eclipse.lsp4j.SymbolKind
import org.xvm.lsp.adapter.xdk.XdkTypeMember
import org.xvm.lsp.adapter.xdk.XdkTypeMembers

/**
 * `xtc_members`: the members of the type that a handle names ([declarations]), as the compiler's type information has
 * them ([org.xvm.lsp.server.XtcLanguageServer.typeMembers]): its own and those it takes from the types it extends,
 * implements or incorporates, each with its signature and the type it comes from, by kind; at public access, or at
 * private, which shows the type's private and protected members too. It reads and writes no file.
 */
internal fun membersTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_MEMBERS, "Ecstasy type members", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val symbol = arguments.text("symbol")
        val at = arguments.string("at")
        val private = arguments.choice("access", "public", listOf("public", "private")) == "private"
        val own = arguments.choice("scope", "all", listOf("all", "own")) == "own"
        val detail = arguments.detail()
        val server = workspace.ready(call)
        val declarations = server.declarations(symbol, roots).items
        val types = declarations.filter { it.kind in TYPE_KINDS || it.kind == SymbolKind.Module || it.kind == SymbolKind.Package }
        if (types.isEmpty() && declarations.isNotEmpty()) {
            throw ToolError(
                "`$symbol` names no type, but ${declarations.joinToString { "a ${kindName(it.kind)}" }}; $XTC_DESCRIBE describes it.",
            )
        }
        val declaration = chosen(symbol, at, types, roots)
        val type = declaration.qualifiedName
        val members =
            (
                server.typeMembers(type, declaration.location.uri, private)
                    ?: throw ToolError("The language server's adapter does not compile.")
            ).answer()
                ?: throw ToolError("No module of the workspace or its libraries holds `$type`; $XTC_STATUS lists the workspace's.")
        ToolResult.text(
            when (members) {
                is XdkTypeMembers.Unavailable -> throw ToolError(members.reason)
                is XdkTypeMembers.NotCompiled -> throw ToolError(notCompiled(type, members.diagnostics, "members"))
                is XdkTypeMembers.Members -> listing(members, private, own, detail)
            },
        )
    }

/** [members] under a header that counts them and says where they come from, by kind, cut to fit with a notice. */
private fun listing(
    members: XdkTypeMembers.Members,
    private: Boolean,
    own: Boolean,
    detail: Detail,
): String {
    val shown = members.members.filter { !own || !it.inherited }
    val inherited = members.members.count { it.inherited }
    val header =
        "`${members.type}`: ${counted(shown.size, "member")} at ${if (private) "private" else "public"} access" +
            (if (own) ", its own" else ", $inherited of them inherited") + ", ${originText(members.origin)}:\n"
    if (shown.isEmpty()) return header
    val sections =
        shown
            .groupBy(XdkTypeMember::kind)
            .map { (kind, list) -> section(kind, list, detail) }
            .asSequence()
            .fitting(TEXT_LIMIT - header.length - NOTICE_ROOM, first = true, length = String::length)
    val left = shown.map(XdkTypeMember::kind).distinct().drop(sections.size)
    val notice =
        if (left.isEmpty()) {
            ""
        } else {
            "\nNot shown, for room: the ${left.joinToString { heading(it).lowercase() }}. Ask with `scope` own or `detail` concise.\n"
        }
    return header + sections.joinToString("") + notice
}

/**
 * The members of one [kind], under its heading: at full [detail] each on a line, its signature with the type it comes
 * from when that is another, and its access when not public, and whether it is abstract; concise, their names on one.
 */
private fun section(
    kind: XdkTypeMember.Kind,
    members: List<XdkTypeMember>,
    detail: Detail,
): String =
    if (detail == Detail.CONCISE) {
        "\n${heading(kind)}: ${members.map(XdkTypeMember::name).distinct().joinToString()}\n"
    } else {
        "\n${heading(kind)}\n" +
            members.joinToString("") { member ->
                val notes =
                    listOfNotNull(
                        member.from.takeIf { member.inherited }?.let { "from $it" },
                        member.access.takeIf { it != "public" },
                        "abstract".takeIf { member.abstract },
                    )
                "  ${member.signature}${if (notes.isEmpty()) "" else "  (${notes.joinToString()})"}\n"
            }
    }

private fun heading(kind: XdkTypeMember.Kind): String =
    when (kind) {
        XdkTypeMember.Kind.TYPE_PARAMETER -> "Type parameters"
        XdkTypeMember.Kind.PROPERTY -> "Properties"
        XdkTypeMember.Kind.CONSTRUCTOR -> "Constructors"
        XdkTypeMember.Kind.METHOD -> "Methods"
        XdkTypeMember.Kind.FUNCTION -> "Functions"
    }

/** The room kept for the notice of a cut answer. */
private const val NOTICE_ROOM = 200

private const val DESCRIPTION =
    "Lists the members of the Ecstasy type that `symbol` names, a class, interface, mixin, enum, const, module or " +
        "package of the workspace or its libraries, as the compiler works them out: its own and those it takes from " +
        "the types it extends, implements or incorporates, each with its signature and the type it comes from, by " +
        "kind (type parameters, properties, constructors, methods, functions). `symbol` is a qualified name as " +
        "$XTC_SEARCH lists it, or any end of it after a dot or the colon, `HashMap`; `at`, a path:line, picks one " +
        "when several share it. `access` private adds the type's private and protected members; `scope` own leaves " +
        "out the inherited ones; `detail` concise gives each kind's names on one line. A workspace type's come " +
        "from its sources as they are now, saved or not."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A type's qualified name as $XTC_SEARCH lists it, such as ecstasy:maps.HashMap, or an end of it, such as HashMap."
        },
        "at": {
          "type": "string",
          "description": "The path:line of the type's declaration, as $XTC_SEARCH lists it, when several share the name."
        },
        "access": {
          "type": "string",
          "enum": ["public", "private"],
          "description": "public, the default, lists what code outside the type can use; private adds its private and protected members."
        },
        "scope": {
          "type": "string",
          "enum": ["all", "own"],
          "description": "all, the default, lists the inherited members too; own only those that the type declares or overrides."
        },
        "detail": {
          "type": "string",
          "enum": ["concise", "full"],
          "description": "full, the default, gives each member's signature on a line; concise each kind's names on one line."
        }
      },
      "required": ["symbol"],
      "additionalProperties": false
    }
    """.trimIndent()
