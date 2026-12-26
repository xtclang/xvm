package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * A prompt that the server offers its user, as a host's slash command may: what `prompts/list` says of it, its [name],
 * [description] and [arguments], each of which a user has to give, and the user's messages that [messages] makes of them.
 */
internal class McpPrompt(
    val name: String,
    private val description: String,
    val arguments: Map<String, String> = emptyMap(),
    val messages: (Map<String, String>) -> List<Content>,
) {
    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            add("arguments", JsonArray().also { array -> arguments.forEach { (name, about) -> array.add(argument(name, about)) } })
        }

    private fun argument(
        name: String,
        about: String,
    ): JsonObject =
        JsonObject().apply {
            addProperty("name", name)
            addProperty("description", about)
            addProperty("required", true)
        }
}

/** The answer to `prompts/list`. */
internal fun List<McpPrompt>.list(): JsonObject =
    JsonObject().apply { add("prompts", JsonArray().also { array -> forEach { array.add(it.json()) } }) }

/** The answer to `prompts/get`: the messages of the prompt that [params] name, made with their arguments. */
internal fun List<McpPrompt>.get(params: JsonObject): JsonObject {
    val name = params.string("name")
    val prompt = firstOrNull { it.name == name } ?: throw McpError(Codes.INVALID_PARAMS, "Unknown prompt: $name")
    val given = params.objectMember("arguments")
    val arguments =
        prompt.arguments.keys.associateWith { argument ->
            given.string(argument) ?: throw McpError(Codes.INVALID_PARAMS, "The prompt $name needs the argument $argument")
        }
    return JsonObject().apply {
        add("messages", JsonArray().also { array -> prompt.messages(arguments).forEach { array.add(it.asMessage()) } })
    }
}

/** The answer to `completion/complete` for an argument of a prompt, none of which has values to offer, or null for others. */
internal fun List<McpPrompt>.complete(params: JsonObject): JsonObject? {
    val reference = params.objectMember("ref")
    if (reference.string("type") != "ref/prompt") return null
    if (none { it.name == reference.string("name") }) throw McpError(Codes.INVALID_PARAMS, "ref names no prompt of the server's")
    return completion(emptyList())
}

private fun Content.asMessage(): JsonObject =
    JsonObject().apply {
        addProperty("role", "user")
        add("content", json())
    }
