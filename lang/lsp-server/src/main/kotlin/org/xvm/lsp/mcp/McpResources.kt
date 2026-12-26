package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * What the server offers to read beside its tools, for a host to show its user or to put in the model's context:
 * [resources], each at a URI of its own, and [templates], each for many texts whose URIs differ in one part, which a
 * client can have completed.
 *
 * None of them changes while the server runs, so a client may keep what it read, and the server declares neither of the
 * protocol's notifications of changes. A URI is looked up among those that the server has, never taken as a file's.
 */
internal class McpResources(
    private val resources: List<McpResource> = emptyList(),
    private val templates: List<McpResourceTemplate> = emptyList(),
) {
    /** The answer to `resources/list`. */
    fun list(): JsonObject = JsonObject().apply { add("resources", resources.map(McpResource::json).array()) }

    /** The answer to `resources/templates/list`. */
    fun templates(): JsonObject = JsonObject().apply { add("resourceTemplates", templates.map(McpResourceTemplate::json).array()) }

    /** The answer to `resources/read`: the text at the URI that [params] name. */
    fun read(params: JsonObject): JsonObject {
        val uri = params.string("uri") ?: throw invalid("resources/read names no uri")
        val contents =
            resources.firstOrNull { it.uri == uri }?.contents()
                ?: templates.firstNotNullOfOrNull { it.contents(uri) }
                ?: throw McpError(Codes.INVALID_PARAMS, "Resource not found", JsonObject().apply { addProperty("uri", uri) })
        return JsonObject().apply { add("contents", listOf(contents).array()) }
    }

    /** The answer to `completion/complete`: what the part of a template's URI that [params] begin may be. */
    fun complete(params: JsonObject): JsonObject {
        val reference = params.objectMember("ref")
        val argument = params.objectMember("argument")
        val uri = reference.string("uri").takeIf { reference.string("type") == "ref/resource" }
        val template = templates.firstOrNull { it.uriTemplate == uri } ?: throw invalid("ref names no resource template of the server's")
        val value =
            argument.string("value").takeIf { argument.string("name") == template.variable }
                ?: throw invalid("argument gives no value of ${template.variable}, the part that $uri leaves open")
        return completion(template.complete(value))
    }

    private companion object {
        fun invalid(message: String) = McpError(Codes.INVALID_PARAMS, message)

        fun List<JsonObject>.array(): JsonArray = JsonArray().also { array -> forEach(array::add) }
    }
}

/** The answer to `completion/complete` that offers [values], best first. */
internal fun completion(values: List<String>): JsonObject =
    JsonObject().apply {
        add(
            "completion",
            JsonObject().apply {
                add("values", values.take(COMPLETION_LIMIT).json())
                addProperty("total", values.size)
                addProperty("hasMore", values.size > COMPLETION_LIMIT)
            },
        )
    }

/** The most values that the protocol lets one answer give. */
private const val COMPLETION_LIMIT = 100

/** A text at [uri], which [text] gives: what `resources/list` says of it, and its contents. */
internal open class McpResource(
    val uri: String,
    private val name: String,
    private val description: String,
    private val mimeType: String,
    private val text: () -> String,
) {
    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("uri", uri)
            addProperty("name", name)
            addProperty("description", description)
            addProperty("mimeType", mimeType)
            addProperty("size", text().toByteArray().size)
        }

    open fun contents(): JsonObject =
        JsonObject().apply {
            addProperty("uri", uri)
            addProperty("mimeType", mimeType)
            addProperty("text", text())
        }
}

/**
 * Texts whose URIs [uriTemplate] gives, a URI template (RFC 6570) with one variable, `{name}`, or `{+name}` for values
 * with slashes: a value is one of [values], and [text] gives its text.
 */
internal class McpResourceTemplate(
    val uriTemplate: String,
    private val name: String,
    private val description: String,
    private val mimeType: String,
    private val values: () -> Collection<String>,
    private val text: (String) -> String,
) {
    private val prefix = uriTemplate.substringBefore('{')
    private val suffix = uriTemplate.substringAfter('}')

    /** The name of the variable. */
    val variable = uriTemplate.substringAfter('{').substringBefore('}').removePrefix("+")

    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("uriTemplate", uriTemplate)
            addProperty("name", name)
            addProperty("description", description)
            addProperty("mimeType", mimeType)
        }

    /** The contents at [uri], or null when it is no URI of this template's. */
    fun contents(uri: String): JsonObject? =
        uri
            .takeIf { it.startsWith(prefix) && it.endsWith(suffix) && it.length >= prefix.length + suffix.length }
            ?.removeSurrounding(prefix, suffix)
            ?.takeIf { it in values() }
            ?.let { value -> McpResource(uri, value, description, mimeType) { text(value) }.contents() }

    /** The values that have [part], whatever its case: those that start with it first, then those whose last name does. */
    fun complete(part: String): List<String> =
        values()
            .filter { it.contains(part, ignoreCase = true) }
            .sortedWith(
                compareBy(
                    { !it.startsWith(part, ignoreCase = true) },
                    { !it.substringAfterLast('/').startsWith(part, ignoreCase = true) },
                    { it },
                ),
            )
}
