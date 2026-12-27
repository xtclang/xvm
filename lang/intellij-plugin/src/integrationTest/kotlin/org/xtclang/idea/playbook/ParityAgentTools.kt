package org.xtclang.idea.playbook

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.ui
import org.xtclang.idea.playbook.probe.HANG_LIMIT
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * X367, registered after X366 in catalog order: a coding agent, here an MCP client of the playbook's own, uses the
 * Ecstasy tools through JetBrains' MCP server in the IDE.
 */
internal fun ParityScenarios.agentToolCases() {
    case("X367") { data ->
        val document = openModule(data)
        val file = directory.resolve(data.string("file"))
        val source = data.string("source")
        val server = with(driver) { service<JetBrainsMcpServer>() }
        server.start()
        try {
            val agent = AgentClient(server.getServerStreamUrl(), projectRoot)
            val missing = data.strings("tools") - agent.tools().toSet()
            check(missing.isEmpty()) { "JetBrains' MCP server has no $missing" }

            // the editor's text, which is not saved
            replace(document, source.replace(data.string("right"), data.string("wrong")))
            val problems = agent.call("xtc_diagnostics", mapOf("paths" to listOf(file.toString())))
            check(data.string("wrong") in problems) { "The unsaved error: $problems" }
            check(Files.readString(file) == source) { "A tool that only reads saved the file" }

            // an edit, of the editor's text, which it saves
            replace(document, source.replace(data.string("right"), data.string("typed")))
            agent.call("xtc_rename", mapOf("symbol" to data.string("symbol"), "newName" to data.string("newName")))
            val renamed = data.string("renamed")
            check(Files.readString(file) == renamed) { "The renamed file: ${Files.readString(file)}" }
            check(withinOrFail(HANG_LIMIT, "$id: the editor has the rename") { document.text == renamed }) { document.text }

            // the agent's own edit of the file, on disk, which nothing tells the IDE of
            Files.writeString(file, renamed.replace(data.string("typed"), data.string("wrong")))
            val written = agent.call("xtc_diagnostics", mapOf("paths" to listOf(file.toString())))
            check(data.string("wrong") in written) { "The error written to disk: $written" }
            check(data.string("wrong") in document.text) { "The editor's text after the agent's edit: ${document.text}" }
            Files.writeString(file, renamed)

            // the user is asked before a program runs, and can refuse it
            fun run(button: String): JsonObject {
                val answer = CompletableFuture.supplyAsync { agent.answer("xtc_run", mapOf("module" to data.string("module"))) }
                with(driver) {
                    val question = ui.dialog(title = "Let the Coding Agent Run Ecstasy Code?")
                    check(withinOrFail(HANG_LIMIT, "$id: the IDE asks before the program runs") { question.present() }) { "No question" }
                    withContext(OnDispatcher.EDT) { cast(question.button(button).component, NativeButton::class).doClick() }
                }
                return answer.get(HANG_LIMIT.inWholeSeconds, TimeUnit.SECONDS)
            }
            val refused = run("Deny").toString()
            check(data.string("output") !in refused) { "The refused program ran: $refused" }
            val run = run("Allow").toString()
            check(data.string("output") in run) { "The program's output: $run" }

            // a group of tools, which this agent has until the user turns it off, and one that is off at first
            val settings = with(driver) { service<AgentToolSettings>() }
            val group = data.string("group")
            val member = data.string("groupTool")
            val first = agent.tools()
            check(member in first && data.string("offTool") !in first) { "The tools at first: $first" }
            settings.turn(group, false)
            try {
                check(withinOrFail(HANG_LIMIT, "$id: $member is off") { member !in agent.tools() }) { "${agent.tools()}" }
            } finally {
                settings.turn(group, true)
            }
            check(withinOrFail(HANG_LIMIT, "$id: $member is on again") { member in agent.tools() }) { "${agent.tools()}" }
            val members = agent.call(member, mapOf("symbol" to data.string("module")))
            check(data.string("newName") in members) { "The module's members: $members" }
        } finally {
            server.stop()
        }
    }
}

/** An MCP client of [url], the Streamable HTTP address of an IDE's MCP server, for the project at [project]. */
internal class AgentClient(
    private val url: String,
    private val project: Path,
) {
    private val http = HttpClient.newHttpClient()
    private val gson = GsonBuilder().create()
    private val session: String

    init {
        val client = mapOf("name" to "playbook", "version" to "1")
        val initialize = mapOf("protocolVersion" to PROTOCOL, "capabilities" to emptyMap<String, Any>(), "clientInfo" to client)
        val answer = post(mapOf("id" to 0, "method" to "initialize", "params" to initialize), null)
        session = answer.headers().firstValue(SESSION).orElseThrow { IllegalStateException("No session: ${answer.body()}") }
        post(mapOf("method" to "notifications/initialized"), session)
        // the server's own messages, which this agent has no use for: JetBrains' server ends a session that does not
        // open their stream within 15 seconds
        val _ = http.sendAsync(to(session).header("Accept", "text/event-stream").GET().build(), HttpResponse.BodyHandlers.discarding())
    }

    fun tools(): List<String> = request("tools/list", emptyMap()).getAsJsonArray("tools").map { it.asJsonObject.string("name") }

    /** The text that [tool] answers with, which is no error's. */
    fun call(
        tool: String,
        arguments: Map<String, Any>,
    ): String =
        answer(tool, arguments).let { answer ->
            check(answer["isError"]?.asBoolean != true) { "$tool failed: $answer" }
            answer.getAsJsonArray("content").joinToString("\n") { it.asJsonObject.string("text") }
        }

    fun answer(
        tool: String,
        arguments: Map<String, Any>,
    ): JsonObject = request("tools/call", mapOf("name" to tool, "arguments" to arguments))

    private fun request(
        method: String,
        params: Map<String, Any>,
    ): JsonObject {
        val body = post(mapOf("id" to 1, "method" to method, "params" to params), session).body()
        // the answer alone, or the last of a stream's events
        val message = body.lines().lastOrNull { it.startsWith("data:") && "\"id\"" in it }?.removePrefix("data:") ?: body
        val answer = JsonParser.parseString(message).asJsonObject
        return checkNotNull(answer.getAsJsonObject("result")) { "$method failed: $answer" }
    }

    private fun post(
        message: Map<String, Any>,
        session: String?,
    ): HttpResponse<String> {
        val request =
            to(session)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(message + ("jsonrpc" to "2.0"))))
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).also {
            check(it.statusCode() in 200..299) { "${message["method"]}: ${it.statusCode()} ${it.body()}" }
        }
    }

    private fun to(session: String?): HttpRequest.Builder =
        HttpRequest
            .newBuilder(URI(url))
            .header("MCP-Protocol-Version", PROTOCOL)
            .header("IJ_MCP_SERVER_PROJECT_PATH", project.toString())
            .apply { session?.let { header(SESSION, it) } }

    private companion object {
        const val PROTOCOL = "2025-06-18"
        const val SESSION = "mcp-session-id"
    }
}

/** JetBrains' MCP server, which the IDE runs once a user turns it on in Settings, Tools, MCP Server. */
@Remote("com.intellij.mcpserver.impl.McpServerService", plugin = "com.intellij.mcpServer")
internal interface JetBrainsMcpServer {
    fun start()

    fun stop()

    fun getServerStreamUrl(): String
}

/** The groups of tools that are on, as Settings, Languages & Frameworks, Ecstasy, Coding Agents does. */
@Remote("org.xtclang.idea.mcp.AgentToolSettings", plugin = "org.xtclang.idea")
internal interface AgentToolSettings {
    fun turn(
        group: String,
        on: Boolean,
    )
}
