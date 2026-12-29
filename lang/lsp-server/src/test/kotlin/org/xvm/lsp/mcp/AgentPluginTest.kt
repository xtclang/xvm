package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.McpMode
import org.xvm.lsp.server.PackagedServer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The plugin for coding agents, lang/agent-plugin, starts the packaged server over the project that the agent works in.
 * Each test starts the command that the plugin has for one agent as that agent does, and needs no agent for it.
 */
@Tag("compiler-stdio")
@McpMode
class AgentPluginTest {
    @TempDir lateinit var directory: Path

    private val plugin = Path.of(System.getProperty("xtc.lsp.agentPlugin"))

    /** What the user has set where the agent starts. */
    private val environment =
        mapOf(
            "JAVA_HOME" to System.getProperty("java.home"),
            "ECSTASY_SERVER_JAR" to "${PackagedServer.jar()}",
        )

    @Test
    fun `Claude Code starts the server over its project, which the command line names`() {
        val project = project()
        val folders =
            mapOf("CLAUDE_PLUGIN_ROOT" to plugin, "CLAUDE_PLUGIN_DATA" to directory.resolve("data"), "CLAUDE_PROJECT_DIR" to project)
        val command =
            json(".mcp.json").command().map { argument ->
                folders.entries.fold(argument) { text, (name, folder) -> text.replace("\${$name}", "$folder") }
            }
        val process = ProcessBuilder(command).directory(directory.toFile()).apply { environment() += environment }
        process.environment() -= TOOLS
        assertServes(project, process, on = XTC_HIERARCHY, off = XTC_DEBUG)
    }

    @Test
    fun `Codex starts the server in its project, with the plugin installed in its home and only the variables that the plugin names`() {
        val project = project()
        val manifest = json(".codex-plugin/plugin.json")
        // the start script takes the version of the jar that it downloads from Claude Code's manifest
        assertThat(manifest["version"]).isEqualTo(json(".claude-plugin/plugin.json")["version"])
        val marketplace = json(".claude-plugin/marketplace.json")["name"].asString
        val installed = directory.resolve(".codex/plugins/cache/$marketplace/${manifest["name"].asString}/${manifest["version"].asString}")
        plugin.toFile().copyRecursively(installed.toFile())
        val named = manifest.server().getAsJsonArray("env_vars").map { it.asString }
        val folder = manifest.server()["cwd"]?.let { installed.resolve(it.asString) } ?: project
        val command = ProcessBuilder(manifest.command()).directory(folder.toFile())
        command.environment().apply {
            keys.retainAll(setOf("PATH"))
            put("HOME", "$directory")
            putAll((environment + (TOOLS to "debug")).filterKeys { it in named })
        }
        assertServes(project, command, on = XTC_DEBUG, off = XTC_HIERARCHY)
    }

    /** Checks that [command] starts a server whose workspace is [project], with the tool [on] and without the tool [off]. */
    private fun assertServes(
        project: Path,
        command: ProcessBuilder,
        on: String,
        off: String,
    ) {
        // Java takes its home, where the server logs, from the system's users and not from HOME
        command.environment()["JAVA_TOOL_OPTIONS"] = "-Duser.home=$directory"
        PackagedMcp(directory, command).use { server ->
            assertThat(server.text(XTC_STATUS)).contains("Workspace folders: $project.")
            assertThat(
                server.request("tools/list").getAsJsonArray("tools").map { it.asJsonObject["name"].asString },
            ).contains(on).doesNotContain(off)
            server.end()
        }
    }

    private fun project(): Path = Files.createDirectory(directory.resolve("a project")).toRealPath()

    private fun json(file: String): JsonObject = JsonParser.parseString(plugin.resolve(file).readText()).asJsonObject

    private fun JsonObject.server(): JsonObject = getAsJsonObject("mcpServers").getAsJsonObject("ecstasy")

    private fun JsonObject.command(): List<String> =
        server().let { server -> listOf(server["command"].asString) + server.getAsJsonArray("args").map { it.asString } }

    private companion object {
        /** The variable that names the groups of tools that are on. */
        const val TOOLS = "ECSTASY_TOOLS"
    }
}
