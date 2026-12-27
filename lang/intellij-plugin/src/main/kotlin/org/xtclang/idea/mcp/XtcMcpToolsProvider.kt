package org.xtclang.idea.mcp

import com.google.gson.JsonParser
import com.intellij.mcpserver.McpTool
import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolCallResultContent
import com.intellij.mcpserver.McpToolCategory
import com.intellij.mcpserver.McpToolDescriptor
import com.intellij.mcpserver.McpToolSchema
import com.intellij.mcpserver.McpToolsProvider
import com.intellij.mcpserver.project
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.xtclang.idea.run.EmbeddedExecution
import org.xvm.lsp.protocol.AgentToolParams
import kotlin.coroutines.coroutineContext
import kotlin.reflect.full.primaryConstructor

/**
 * The Ecstasy language server's tools in JetBrains' MCP server, for the coding agents that work through the IDE. The
 * plugin lists them as the server's build wrote them ([AgentToolDefinitions]), since JetBrains' server takes the list as the IDE
 * starts, before any language server runs, and passes each call on to the project's language server (`xtc/agentTool`). Those of
 * a group are listed too, and [XtcMcpToolFilter] leaves them out until the user turns the group on.
 */
class XtcMcpToolsProvider : McpToolsProvider {
    private val defined by lazy {
        AgentToolDefinitions.tools.map { XtcMcpTool(it, null) } +
            AgentToolDefinitions.groups.flatMap { group -> group.tools.map { XtcMcpTool(it, group.name) } }
    }

    override fun getTools(): List<McpTool> = defined
}

/** One of the language server's tools, as `tools/list` defines it in [definition], of a [group] or, with none, every agent's. */
internal class XtcMcpTool(
    definition: JsonObject,
    val group: String?,
) : McpTool {
    private val name = definition.getValue("name").jsonPrimitive.content
    private val hints = definition.getValue("annotations").jsonObject.mapValues { it.value.jsonPrimitive.boolean }
    private val readOnly = hints.getValue("readOnlyHint")

    /** Whether the tool runs the workspace's code, whose effects reach beyond the workspace, as no other tool's do. */
    private val runsCode = hints.getValue("openWorldHint")

    override val descriptor: McpToolDescriptor =
        schema(definition.getValue("inputSchema").jsonObject).let { schema ->
            val title = definition.getValue("title").jsonPrimitive.content
            // the constructors of the descriptor and the category have more parameters in some IDEs than in others
            create(
                "name" to name,
                "title" to title,
                "description" to definition.getValue("description").jsonPrimitive.content,
                "category" to create<McpToolCategory>("shortName" to "Ecstasy", "fullyQualifiedName" to CATEGORY),
                "fullyQualifiedName" to "$CATEGORY.$name",
                "inputSchema" to schema,
                "annotations" to create<ToolAnnotations>("title" to title, *hints.toList().toTypedArray()),
            )
        }

    override suspend fun call(args: JsonObject): McpToolCallResult {
        val project = coroutineContext.project
        if (runsCode && !RunQuestion.allows(project, name, args.toString())) {
            return result("The user did not let `$name` run code. Nothing was run.", isError = true)
        }
        bringUpToDate(project)
        return try {
            val arguments = JsonParser.parseString(args.toString()).asJsonObject
            // a cancelled call cancels the request, which interrupts the tool
            val answer =
                EmbeddedExecution
                    .server(project)
                    .await()
                    .agentTool(AgentToolParams(name, arguments))
                    .await()
            result(answer.text, answer.isError)
        } catch (failure: ResponseErrorException) {
            result(failure.responseError.message, isError = true)
        } finally {
            // the files that the tool wrote, or that the program it ran did
            if (!readOnly) VirtualFileManager.getInstance().asyncRefresh(null)
        }
    }

    /**
     * Brings the IDE's documents, the files and the language server to one text: the open files are read again where the
     * agent changed them on disk, and the server has what was typed last. A tool that writes files or runs code finds
     * the documents saved, as IntelliJ saves them before its own refactorings and runs.
     */
    private suspend fun bringUpToDate(project: Project) {
        withContext(Dispatchers.IO) {
            val open = FileEditorManager.getInstance(project).openFiles.filter { it.isInLocalFileSystem }
            VfsUtil.markDirtyAndRefresh(false, false, false, *open.toTypedArray())
        }
        if (!readOnly) withContext(Dispatchers.EDT) { FileDocumentManager.getInstance().saveAllDocuments() }
        withContext(Dispatchers.IO) { EmbeddedExecution.editsSent(project) }.await()
    }

    private fun result(
        text: String,
        isError: Boolean,
    ) = McpToolCallResult(arrayOf(McpToolCallResultContent.Text(text)), null, isError)
}

/** The JSON schema of a tool's arguments, whose object JetBrains' server has in parts. */
private fun schema(arguments: JsonObject) =
    McpToolSchema(
        arguments["properties"]?.jsonObject ?: JsonObject(emptyMap()),
        (arguments["required"] ?: JsonArray(emptyList())).jsonArray.mapTo(LinkedHashSet()) { it.jsonPrimitive.content },
        emptyMap(),
        McpToolSchema.DEFAULT_DEFINITIONS_PATH,
    )

/** A new [T] from its constructor's parameters by name, those not among [values] at their defaults. */
private inline fun <reified T : Any> create(vararg values: Pair<String, Any?>): T {
    val constructor = checkNotNull(T::class.primaryConstructor) { "${T::class} has no primary constructor" }
    val given = values.toMap()
    return constructor.callBy(constructor.parameters.filter { it.name in given }.associateWith { given[it.name] })
}

/** The tools' category in the IDE's settings, whose tools a filter names by it. */
private const val CATEGORY = "org.xtclang.idea.mcp"
