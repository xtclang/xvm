package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.protocol.unwrapped
import org.xvm.tool.XtcProjectCreator
import org.xvm.tool.XtcProjectCreator.ProjectType
import java.io.File

/**
 * `xtc_new_project`: a new Ecstasy project in a folder of the workspace that is not there yet or is empty but for an
 * editor's files, as the editors' New Project makes one ([XtcProjectCreator]): a Gradle build with the XTC plugin, and a
 * module named after the folder with a test, or for several modules a module `app` and a library `lib` that it uses,
 * each with a test. The language server is told of each file it writes, so that the next call finds the modules; a
 * module whose name another module of the workspace has too, as a second project of several modules has, is named as not
 * compiled. A failure after the create says that the project is there, as another try would only find the folder taken.
 */
internal fun newProjectTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(
        XTC_NEW_PROJECT,
        "New Ecstasy project",
        DESCRIPTION,
        NewProjectArguments,
        ToolHints(destructive = false, idempotent = false, openWorld = false),
    ) { call ->
        val path = call[path]
        val kind = call[kind]
        val multiModule = call[multiModule]
        val given = File(path)
        val folder = (if (given.isAbsolute) given else File(roots.folders.first(), path)).canonicalFile
        if (!roots.holds(folder) || roots.folders.any { it == folder }) {
            throw ToolError("`$path` is no new folder inside the workspace folders: ${roots.folders.joinToString()}")
        }
        val server = workspace.ready(call)

        fun inFolder(uri: String) = XdkSources.file(uri)?.canonicalFile?.startsWith(folder) == true
        workspace.editing {
            // the creator takes a folder of only an editor's files (.idea, *.iml) as empty; they are not its own
            val before = folder.files()
            val entries = folder.list().orEmpty().toSet()

            // a create that fails as it writes leaves what it wrote, which keeps another try out of the folder
            fun failed(reason: String): Nothing {
                val left =
                    folder
                        .list()
                        .orEmpty()
                        .filter { it !in entries }
                        .sorted()
                        .joinToString { "`$it`" }
                throw ToolError(reason + if (left.isEmpty()) "" else "; it left $left in `${roots.shown(folder)}`, to remove first")
            }
            val created =
                try {
                    XtcProjectCreator(folder.toPath(), kind, multiModule).create()
                } catch (failure: RuntimeException) {
                    logger.warn("the project creator failed", failure)
                    failed("The project creator failed: ${failure.message ?: failure.javaClass.simpleName}")
                }
            if (!created.success) failed(created.message)
            val project = "the ${if (multiModule) "multi-module " else ""}${kind.getName()} project `${roots.shown(folder)}`"
            val files = folder.files() - before
            val (modules, unbuilt) =
                try {
                    workspace.wrote(files.map { FileEvent(it.toURI().toString(), FileChangeType.Created) }).answer()
                    val found = server.compilerSourceModules().answer().filter { inFolder(it.uri) }
                    found to roots.whyNotCompiled(server.uncompiled(), ::inFolder)
                } catch (interrupted: InterruptedException) {
                    throw interrupted
                } catch (failure: Exception) {
                    if (failure !is ToolError) logger.warn("the language server failed to take in a new project", failure)
                    val cause =
                        when (failure) {
                            is Overtaken -> "the workspace changed"
                            else -> failure.unwrapped().let { it.message?.removeSuffix(".") ?: it.javaClass.simpleName }
                        }
                    throw ToolError(
                        "Created $project, but the language server's answer for it failed: $cause. $XTC_STATUS lists its modules.",
                    )
                }
            ToolResult.text(
                buildString {
                    append("Created $project, a Gradle build with the XTC plugin: ${counted(files.size, "file")}.\n")
                    if (modules.isNotEmpty() || unbuilt.isNotEmpty()) append("\n")
                    if (modules.isNotEmpty()) {
                        append("Modules:\n")
                        modules.sortedBy { it.name }.forEach { append("  ${it.name}  ${roots.shown(it.uri)}\n") }
                    }
                    append(unbuilt)
                    append("\nFiles:\n")
                    files.forEach { append("  ${roots.shown(it)}\n") }
                },
            )
        }
    }

/** The files under this folder, sorted, or none when there is no such folder. */
private fun File.files(): List<File> =
    walkTopDown()
        .filter(File::isFile)
        .sortedBy { it.path }
        .toList()

private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.NewProjectTool")

private const val DESCRIPTION =
    "Creates a new Ecstasy project in `path`, a folder inside a workspace folder that is not there yet or is empty but " +
        "for an editor's files (.idea, *.iml), as " +
        "the editors' New Project and `xtc init` do: a Gradle build with the XTC plugin, and a module named after the folder " +
        "with a test. `kind` is application (with a run method), library or service; `multiModule` makes instead a module " +
        "`app` and a library `lib` that it uses, each with a test. The folder's name must be a module name: letters, digits " +
        "and underscores, starting with a letter or an underscore. It answers the files it wrote, and the modules that the " +
        "language server finds in them, or the files that it does not compile, as when another project has modules of the " +
        "same names."

private object NewProjectArguments : ToolArguments() {
    val path by text(
        "The new project's folder, relative to the first workspace folder or absolute; its name is the module's, or with " +
            "`multiModule` the Gradle project's.",
    )
    val kind by choice<ProjectType>(
        "What the module is; with `multiModule`, `app` has a run method and `lib` is a library whatever the kind.",
    ).default(ProjectType.APPLICATION)
    val multiModule by flag("Whether to make an application and a library that it uses.").default(false)
}
