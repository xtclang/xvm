package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.tool.XtcProjectCreator
import java.io.File

/**
 * `xtc_new_project`: a new Ecstasy project in a folder of the workspace that is not there yet or is empty, as the
 * editors' New Project makes one ([XtcProjectCreator]): a Gradle build with the XTC plugin, a module named after the
 * folder, and a test. The language server is told of each file it writes, so that the next call finds the module.
 */
internal fun newProjectTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(
        XTC_NEW_PROJECT,
        "New Ecstasy project",
        DESCRIPTION,
        SCHEMA,
        ToolHints(destructive = false, idempotent = false, openWorld = false),
    ) { call ->
        val arguments = call.arguments
        val path = arguments.text("path")
        val kind = arguments.choice("kind", "application", KINDS)
        val multiModule = arguments.flag("multiModule")
        val given = File(path)
        val folder = (if (given.isAbsolute) given else File(roots.folders.first(), path)).canonicalFile
        if (!roots.holds(folder) || roots.folders.any { it == folder }) {
            throw ToolError("`$path` is no new folder inside the workspace folders: ${roots.folders.joinToString()}")
        }
        val server = workspace.ready(call)
        workspace.editing {
            val created =
                XtcProjectCreator(folder.toPath(), XtcProjectCreator.ProjectType.fromString(kind), multiModule).create()
            if (!created.success) throw ToolError(created.message)
            val files =
                folder
                    .walkTopDown()
                    .filter(File::isFile)
                    .sortedBy { it.path }
                    .toList()
            workspace.wrote(files.map { FileEvent(it.toURI().toString(), FileChangeType.Created) }).answer()
            val modules =
                server.compilerSourceModules().answer().filter { XdkSources.file(it.uri)?.canonicalFile?.startsWith(folder) == true }
            ToolResult.text(
                buildString {
                    append("Created the ${if (multiModule) "multi-module " else ""}$kind project `${roots.shown(folder)}`, ")
                    append("a Gradle build with the XTC plugin: ${counted(files.size, "file")}.\n")
                    if (modules.isNotEmpty()) {
                        append("\nModules:\n")
                        modules.sortedBy { it.name }.forEach { append("  ${it.name}  ${roots.shown(it.uri)}\n") }
                    }
                    append("\nFiles:\n")
                    files.forEach { append("  ${roots.shown(it)}\n") }
                },
            )
        }
    }

private val KINDS = listOf("application", "library", "service")

private const val DESCRIPTION =
    "Creates a new Ecstasy project in `path`, a folder inside a workspace folder that is not there yet or is empty, as " +
        "the editors' New Project and `xtc init` do: a Gradle build with the XTC plugin, a module named after the folder, and a " +
        "test. `kind` is application (the default, with a run method), library or service; `multiModule` makes an " +
        "application and a library it uses. The folder's name must be a module name: letters, digits and underscores. " +
        "It answers the files it wrote, and the modules that the language server now finds."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "path": {
          "type": "string",
          "minLength": 1,
          "description": "The new project's folder, relative to the first workspace folder or absolute; its name is the module's."
        },
        "kind": {
          "type": "string",
          "enum": ["application", "library", "service"],
          "description": "What the module is; application by default."
        },
        "multiModule": {
          "type": "boolean",
          "description": "Whether to make an application and a library that it uses; false by default."
        }
      },
      "required": ["path"],
      "additionalProperties": false
    }
    """.trimIndent()
