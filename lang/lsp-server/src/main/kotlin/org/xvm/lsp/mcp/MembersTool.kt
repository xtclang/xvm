package org.xvm.lsp.mcp

import org.eclipse.lsp4j.SymbolKind
import org.xvm.lsp.adapter.xdk.XdkModuleOrigin
import org.xvm.lsp.adapter.xdk.XdkTypeMember
import org.xvm.lsp.adapter.xdk.XdkTypeMembers
import org.xvm.lsp.model.Diagnostic

/**
 * `xtc_members`: the members of the type that a handle names ([declarations]), as the compiler's type information has
 * them ([org.xvm.lsp.server.XtcLanguageServer.typeMembers]): its own and those it takes from the types it extends,
 * implements or incorporates, each with its signature and the type it comes from, by kind; at public access, or at
 * private, which shows the type's private and protected members too. It writes no file.
 */
internal fun membersTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_MEMBERS, "Ecstasy type members", DESCRIPTION, MembersArguments) { call ->
        val symbol = call[symbol]
        val at = call[at]
        val private = call[access] == MemberAccess.PRIVATE
        val own = call[scope] == MemberScope.OWN
        val detail = call[detail]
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
            server.typeMembers(type, declaration.location.uri, private).answer()
                ?: throw ToolError("No module of the workspace or its libraries holds `$type`; $XTC_STATUS lists the workspace's.")
        ToolResult.text(
            when (members) {
                is XdkTypeMembers.Unavailable -> throw ToolError(members.reason)
                is XdkTypeMembers.NotCompiled -> throw ToolError(notCompiled("The module of `$type`", members.diagnostics, "members"))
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
    val byKind = shown.groupBy(XdkTypeMember::kind)
    val sections =
        byKind
            .map { (kind, list) -> section(kind, list, detail) }
            .asSequence()
            .fitting(TEXT_LIMIT - header.length - NOTICE_ROOM, first = true, length = String::length)
    val left = byKind.keys.drop(sections.size)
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

/** Where a module that the server reads compiled comes from, as a tool's answer says it. */
internal fun originText(origin: XdkModuleOrigin): String =
    when (origin) {
        XdkModuleOrigin.SOURCES -> "compiled from its sources as they are now"
        XdkModuleOrigin.BUNDLED -> "the XDK library that the language server bundles"
        XdkModuleOrigin.DEPENDENCY -> "a binary module that the workspace depends on"
    }

/**
 * Why [module], as the answer names a type's module or a module, has no [what] now, as it or one that it imports does not
 * compile: the first errors of the module's build, if it has any, for which xtc_diagnostics has the rest.
 */
internal fun notCompiled(
    module: String,
    diagnostics: List<Diagnostic>,
    what: String,
): String {
    val errors = diagnostics.filter { it.severity == Diagnostic.Severity.ERROR }
    val shown =
        if (errors.isEmpty()) {
            "."
        } else {
            ": ${counted(errors.size, "error")}" + errors.take(ERROR_LINES).joinToString("") { "\n  ${it.message.lines().first()}" }
        }
    return "$module, or one that it imports, does not compile now, so it has no $what$shown\n" +
        "$XTC_DIAGNOSTICS lists the errors."
}

/** The room kept for the notice of a cut answer. */
private const val NOTICE_ROOM = 200

/** The errors that an answer shows of a module that does not compile. */
private const val ERROR_LINES = 5

private const val DESCRIPTION =
    "Lists the members of the Ecstasy type that `symbol` names, a class, interface, mixin, enum, const, module or " +
        "package of the workspace or its libraries, as the compiler works them out: its own and those it takes from " +
        "the types it extends, implements or incorporates, each with its signature and the type it comes from, by " +
        "kind (type parameters, properties, constructors, methods, functions). `symbol` is a qualified name as " +
        "$XTC_SEARCH lists it, or any end of it after a dot or the colon, such as `HashMap`; `at`, a path:line, picks one " +
        "when several share it. `access` private adds the type's private and protected members; `scope` own leaves " +
        "out the inherited ones; `detail` concise gives each kind's names on one line. A workspace type's come " +
        "from its sources as they are now, saved or not."

private object MembersArguments : SymbolArguments(
    "A type's qualified name as $XTC_SEARCH lists it, such as ecstasy:maps.HashMap, or an end of it, such as HashMap.",
) {
    val access by choice<MemberAccess>(
        "public lists what code outside the type can use; private adds its private and protected members.",
    ).default(MemberAccess.PUBLIC)
    val scope by choice<MemberScope>(
        "all lists the inherited members too; own only those that the type declares or overrides.",
    ).default(MemberScope.ALL)
    val detail by choice<Detail>(
        "full gives each member's signature on a line; concise each kind's names on one line.",
    ).default(Detail.FULL)
}

/** What of a type is listed: what code outside it can use, or its private and protected members too. */
private enum class MemberAccess { PUBLIC, PRIVATE }

/** Whose members are listed: the inherited too, or only the type's own. */
private enum class MemberScope { ALL, OWN }
