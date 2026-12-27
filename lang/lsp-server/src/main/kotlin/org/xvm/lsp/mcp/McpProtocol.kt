package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/*
 * The Model Context Protocol's messages as the server speaks them, in both of its eras. A modern request (2026-07-28 and
 * later) names its revision and the client's capabilities in its `_meta` and stands alone; a legacy client (2025-11-25
 * and earlier) opens with an `initialize` handshake, which agrees on a revision for the rest of the stream. For what
 * the server offers, the eras differ only in the envelope of an answer, which [complete] gives, and in the three
 * methods of the handshake; the methods' results are the same in both.
 */

/** The modern revisions, which a request names in its `_meta`, newest first. */
internal val MODERN_VERSIONS: List<String> = listOf("2026-07-28")

/**
 * The legacy revisions that `initialize` agrees on, newest first. 2025-06-18 is the oldest whose tools have the shape
 * that the server gives them, with a title; a client that asks for an older one, or one that the
 * server doesn't know, is offered the newest, and may then end the stream, as the handshake has a client do.
 */
internal val LEGACY_VERSIONS: List<String> = listOf("2025-11-25", "2025-06-18")

/** The `_meta` key of a modern request's revision. */
internal const val PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"

/** The `_meta` key of the client that sends a modern request. */
internal const val CLIENT_INFO = "io.modelcontextprotocol/clientInfo"

/** The `_meta` key of the capabilities that a modern request's client declares for it. */
internal const val CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"

/** The `_meta` key of the server's identity, which a modern result carries. */
internal const val SERVER_INFO = "io.modelcontextprotocol/serverInfo"

/** The `_meta` key of the token by which a request asks for progress notifications, in both eras. */
internal const val PROGRESS_TOKEN = "progressToken"

/**
 * How long a client may keep a result that the server marks as one to cache, unless the server says otherwise: a
 * server of its own process has the same capabilities, tools and resources for the life of it.
 */
internal val CACHE_TTL = 1.hours

/** The error codes of JSON-RPC and MCP that the server answers with. */
internal object Codes {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603

    /** An HTTP request's headers don't say what its body does. */
    const val HEADER_MISMATCH = -32020

    /** A call needs what the client doesn't declare that it can do; the error's data names it. */
    const val MISSING_CLIENT_CAPABILITY = -32021

    /** A modern request names a revision that the server doesn't serve; the error's data names those it does. */
    const val UNSUPPORTED_PROTOCOL_VERSION = -32022
}

/** A request's failure, which its answer carries as a JSON-RPC error: [code], the message, and [data] unless null. */
internal class McpError(
    val code: Int,
    message: String,
    val data: JsonElement = JsonNull.INSTANCE,
) : Exception(message, null, false, false) {
    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("code", code)
            addProperty("message", message)
            if (!data.isJsonNull) add("data", data)
        }
}

/** A server's or a client's identity: its [name] and [version]. */
internal data class Implementation(
    val name: String,
    val version: String,
) {
    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("name", name)
            addProperty("version", version)
        }
}

/** How a request is served. It decides only the envelope of the answer ([complete]). */
internal sealed interface Era {
    /** A request whose `_meta` names a modern revision: it is served by itself, whatever came before it. */
    data object Modern : Era

    /** A request of a client that opened the stream with `initialize`. */
    data object Legacy : Era
}

/**
 * Fills in [result] as the answer to a request of this era. A modern answer says that it is complete and which server
 * gives it, and, where a client may keep it, for how long ([ttl]) and that any client may; a legacy one stays as it is.
 */
internal fun Era.complete(
    result: JsonObject,
    info: Implementation,
    ttl: Duration? = null,
): JsonObject =
    when (this) {
        Era.Modern ->
            result.apply {
                addProperty("resultType", "complete")
                add("_meta", (get("_meta") as? JsonObject ?: JsonObject()).apply { add(SERVER_INFO, info.json()) })
                if (ttl != null) {
                    addProperty("ttlMs", ttl.inWholeMilliseconds)
                    addProperty("cacheScope", "public")
                }
            }

        Era.Legacy -> result
    }

/**
 * The era of a request whose [meta] names its revision: modern, once that is one of [MODERN_VERSIONS] and the request
 * declares the client's capabilities. An unknown revision fails with the ones that the server serves, so that the
 * client can ask again with one of them.
 */
internal fun modernEra(meta: JsonObject): Era {
    val version = meta.string(PROTOCOL_VERSION) ?: throw McpError(Codes.INVALID_PARAMS, "_meta.$PROTOCOL_VERSION is not a string")
    if (version !in MODERN_VERSIONS) {
        throw McpError(
            Codes.UNSUPPORTED_PROTOCOL_VERSION,
            "Unsupported protocol version",
            JsonObject().apply {
                add("supported", MODERN_VERSIONS.json())
                addProperty("requested", version)
            },
        )
    }
    if (meta[CLIENT_CAPABILITIES]?.isJsonObject != true) {
        throw McpError(Codes.INVALID_PARAMS, "_meta.$CLIENT_CAPABILITIES is missing, or not an object")
    }
    return Era.Modern
}

/** The legacy revision that `initialize` agrees on for a client that asks for [requested]. */
internal fun legacyVersion(requested: String?): String = requested?.takeIf { it in LEGACY_VERSIONS } ?: LEGACY_VERSIONS.first()

/** The answer [result] to the request [id]. */
internal fun response(
    id: JsonElement,
    result: JsonObject,
): JsonObject =
    message().apply {
        add("id", id)
        add("result", result)
    }

/** The failure [error] of the request [id], or without one when it can't be read, as MCP's schema has no null there. */
internal fun errorResponse(
    id: JsonElement?,
    error: McpError,
): JsonObject =
    message().apply {
        id?.let { add("id", it) }
        add("error", error.json())
    }

/** The notification [method] with [params]. */
internal fun notification(
    method: String,
    params: JsonObject,
): JsonObject =
    message().apply {
        addProperty("method", method)
        add("params", params)
    }

/** The member [name], when it is a JSON string. */
internal fun JsonObject.string(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

/** The member [name], when it is an object; an empty one when it is absent or null; else the request is invalid. */
internal fun JsonObject.objectMember(name: String): JsonObject =
    when (val member = get(name)) {
        null, JsonNull.INSTANCE -> JsonObject()
        is JsonObject -> member
        else -> throw McpError(Codes.INVALID_PARAMS, "$name is not an object")
    }

/** Whether this is a request's ID, or a progress token: a string or a number. */
internal fun JsonElement.isIdentifier(): Boolean = isJsonPrimitive && asJsonPrimitive.let { it.isString || it.isNumber }

/** The strings as a JSON array. */
internal fun List<String>.json(): JsonArray = JsonArray().also { array -> forEach(array::add) }

private fun message(): JsonObject = JsonObject().apply { addProperty("jsonrpc", "2.0") }
