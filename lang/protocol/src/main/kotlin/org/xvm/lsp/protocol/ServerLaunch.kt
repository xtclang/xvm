package org.xvm.lsp.protocol

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * How a client starts the language server's JVM, as `server-launch.json` beside this class says it for every client:
 * the IntelliJ plugin reads it here, the VS Code extension reads the copy that its build puts beside the server's jar,
 * and the server checks its log settings against it.
 */
object ServerLaunch {
    /** A log-retention setting, `-Dxtc.logs.<name>`: its default and range, and the setting that it is at least, if any. */
    data class Limit(
        val default: Int,
        val minimum: Int,
        val maximum: Int,
        val atLeast: String? = null,
    )

    private val launch: JsonObject =
        requireNotNull(ServerLaunch::class.java.getResourceAsStream("server-launch.json")) { "server-launch.json is missing" }
            .reader()
            .use { JsonParser.parseReader(it).asJsonObject }

    private val jvm = launch.getAsJsonObject("jvmOptions")

    /** The JVM options of the adaptive memory policy: ZGC, which keeps the heap near a 1 GB soft target. */
    val adaptiveMemory: List<String> = launch.getAsJsonArray("adaptiveMemory").map { it.asString }

    /** The prefixes of the size options, each followed by a size such as `512m`, that the editors accept. */
    val sizeOptions: List<String> = jvm.getAsJsonArray("sizes").map { it.asString }

    /** The collectors that the editors accept, as in `-XX:+Use<collector>GC`. */
    val collectors: List<String> = jvm.getAsJsonArray("collectors").map { it.asString }

    /** The most processors that `-XX:ActiveProcessorCount` may name. */
    val maxProcessors: Int = jvm["maxProcessors"].asInt

    /** The log-retention settings, by name, in order. */
    val logRetention: Map<String, Limit> =
        launch.getAsJsonObject("logRetention").entrySet().associate { (name, limit) ->
            val fields = limit.asJsonObject
            name to
                Limit(
                    fields["default"].asInt,
                    fields["minimum"].asInt,
                    fields["maximum"].asInt,
                    fields["atLeast"]?.asString,
                )
        }

    /** The default of the log-retention setting [name]. */
    fun logDefault(name: String): Int = logRetention.getValue(name).default

    /**
     * Whether the log-retention [values], by name, keep their limits: each in its range, and at least the setting that
     * its limit names.
     */
    fun logRetentionValid(values: Map<String, Int>): Boolean =
        logRetention.all { (name, limit) ->
            val value = values.getValue(name)
            value in limit.minimum..limit.maximum && (limit.atLeast == null || value >= values.getValue(limit.atLeast))
        }

    /** What the log-retention limits are, for an error message. */
    val logRetentionRule: String =
        logRetention.entries.joinToString(", ") { (name, limit) ->
            "$name ${limit.minimum}–${limit.maximum}" + (limit.atLeast?.let { ", at least $it" } ?: "")
        }
}
