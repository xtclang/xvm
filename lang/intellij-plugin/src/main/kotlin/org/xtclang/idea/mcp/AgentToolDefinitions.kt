package org.xtclang.idea.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The language server's tools for coding agents, as its build wrote them: no server runs yet when the IDE lists them. */
internal object AgentToolDefinitions {
    private val definitions =
        checkNotNull(javaClass.getResource(RESOURCE)) { "The plugin has no $RESOURCE" }
            .let { Json.parseToJsonElement(it.readText()).jsonObject }

    /** The tools that every agent gets, as `tools/list` defines them. */
    val tools: List<JsonObject> = tools(definitions)

    /** The tools that an agent gets while [AgentToolSettings] have their group on. */
    val groups: List<Group> =
        definitions.getValue("groups").jsonArray.map { it.jsonObject }.map {
            Group(
                it.getValue("name").jsonPrimitive.content,
                it.getValue("gist").jsonPrimitive.content,
                it.getValue("on").jsonPrimitive.boolean,
                tools(it),
            )
        }

    private fun tools(of: JsonObject) = of.getValue("tools").jsonArray.map { it.jsonObject }

    /** Tools that are turned on together: the group's [name], what they answer, its [gist], and whether it is [on] at first. */
    data class Group(
        val name: String,
        val gist: String,
        val on: Boolean,
        val tools: List<JsonObject>,
    )
}

private const val RESOURCE = "agent-tools.json"
