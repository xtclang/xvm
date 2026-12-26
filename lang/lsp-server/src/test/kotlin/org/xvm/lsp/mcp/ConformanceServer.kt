package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * The MCP server's protocol layer with the tools, resources and prompts that the MCP conformance suite calls by name, over
 * HTTP on the port that the first argument gives, 0 for any: it prints its endpoint, then serves until its process ends.
 * They have fixed answers and touch nothing, so the endpoint asks for no token, which the suite cannot send.
 */
fun main(args: Array<String>) {
    val server =
        McpServer(
            Implementation("xtc-conformance", "1"),
            tools(),
            resources = McpResources(listOf(TEXT, BINARY), listOf(TEMPLATE)),
            prompts = prompts(),
        )
    println(McpHttp(server, args.firstOrNull()?.toInt() ?: 0, token = null).uri)
    Thread.currentThread().join()
}

private fun tools(): List<McpTool> =
    listOf(
        tool("test_simple_text") { listOf(Content.Text("This is a simple text response for testing.")) },
        tool("test_image_content") { listOf(IMAGE) },
        tool("test_audio_content") { listOf(Json("""{"type": "audio", "data": "$WAV", "mimeType": "audio/wav"}""")) },
        tool("test_embedded_resource") { listOf(embedded("test://embedded-resource", "This is an embedded resource content.")) },
        tool("test_multiple_content_types") {
            listOf(
                Content.Text("Multiple content types test:"),
                IMAGE,
                Json(
                    """{"type": "resource", "resource": {"uri": "test://mixed-content-resource", "mimeType": "application/json",
                        "text": "{\"test\":\"data\",\"value\":123}"}}""",
                ),
            )
        },
        McpTool("test_error_handling", "Fails", SCHEMA) { ToolResult.error("This tool intentionally returns an error for testing") },
        tool("test_tool_with_progress") { call ->
            listOf(0.0, 50.0, 100.0).forEach { call.progress(it, 100.0) }
            listOf(Content.Text("The progress is reported."))
        },
        // the suite looks at what else these two send: the layer has no log messages, nor requests of its own, to send
        tool("test_streaming_elicitation") { listOf(Content.Text("The server asks nothing on a stream.")) },
        tool("test_logging_tool") { listOf(Content.Text("The server logs nothing to its client.")) },
        tool("test_missing_capability") { call ->
            if (!call.capabilities.has("sampling")) {
                throw McpError(
                    Codes.MISSING_CLIENT_CAPABILITY,
                    "The tool needs the client's sampling",
                    JsonParser.parseString("""{"requiredCapabilities": {"sampling": {}}}"""),
                )
            }
            listOf(Content.Text("The client samples."))
        },
    )

private fun tool(
    name: String,
    content: (ToolCall) -> List<Content>,
) = McpTool(name, "A tool of the conformance suite", SCHEMA) { ToolResult(content(it)) }

private fun prompts(): List<McpPrompt> =
    listOf(
        McpPrompt("test_simple_prompt", "No arguments") { listOf(Content.Text("This is a simple prompt for testing.")) },
        McpPrompt("test_prompt_with_arguments", "Two arguments", mapOf("arg1" to "The first", "arg2" to "The second")) {
            listOf(Content.Text("Prompt with arguments: arg1='${it["arg1"]}', arg2='${it["arg2"]}'"))
        },
        McpPrompt("test_prompt_with_embedded_resource", "A resource", mapOf("resourceUri" to "The resource's URI")) {
            listOf(
                embedded(it.getValue("resourceUri"), "Embedded resource content for testing."),
                Content.Text("Please process the embedded resource above."),
            )
        },
        McpPrompt("test_prompt_with_image", "An image") { listOf(IMAGE, Content.Text("Please analyze the image above.")) },
    )

/** A content of a kind that the server's own tools don't give, as its JSON. */
private class Json(
    private val json: String,
) : Content {
    override fun json(): JsonObject = JsonParser.parseString(json).asJsonObject
}

private fun embedded(
    uri: String,
    text: String,
) = Json("""{"type": "resource", "resource": {"uri": "$uri", "mimeType": "text/plain", "text": "$text"}}""")

private val SCHEMA: JsonObject = JsonParser.parseString("""{"type": "object", "properties": {}}""").asJsonObject

/** A PNG image of one pixel. */
private const val PNG =
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="

/** A WAV file with no samples. */
private const val WAV = "UklGRiQAAABXQVZFZm10IBAAAAABAAEARKwAAIhYAQACABAAZGF0YQAAAAA="

private val IMAGE = Json("""{"type": "image", "data": "$PNG", "mimeType": "image/png"}""")

private val TEXT =
    McpResource("test://static-text", "text", "A text", "text/plain") { "This is the content of the static text resource." }

private val BINARY =
    object : McpResource("test://static-binary", "binary", "An image", "image/png", { PNG }) {
        override fun contents(): JsonObject = super.contents().apply { add("blob", remove("text")) }
    }

private val TEMPLATE =
    McpResourceTemplate("test://template/{id}/data", "template", "A text by its ID", "application/json", { listOf("123") }) { id ->
        """{"id":"$id","templateTest":true,"data":"Data for ID: $id"}"""
    }
