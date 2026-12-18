package org.xvm.lsp.protocol

import com.google.gson.JsonElement

/**
 * The language server's own settings, which a client sends in `initialize` as the `initializationOptions` field [KEY].
 * They hold until the server restarts. A field that is absent or null keeps its default.
 */
data class ServerOptions(
    /** Compile an opened XDK source's read-only copy with its whole library, for navigation in it. */
    val compileLibraries: Boolean = true,
    /** A workspace module named as a bundled XDK library replaces that library. */
    val replaceLibraries: Boolean = true,
    /** The directory of the XDK that the workspace folders without a Gradle build compile with; none when null or blank. */
    val folderXdk: String? = null,
) {
    companion object {
        /** The field of `initializationOptions` that holds these settings. */
        const val KEY: String = "xtcServer"

        /** The fields under [KEY] that [read] takes. */
        private val FIELDS: Set<String> = setOf("compileLibraries", "replaceLibraries", "folderXdk")

        /** The fields under [KEY] in [options] that [read] does not take, such as a misspelled one, which keep no value. */
        fun unread(options: JsonElement?): Set<String> =
            options
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.get(KEY)
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.keySet()
                ?.minus(FIELDS)
                .orEmpty()

        /**
         * The settings in [options], the `initializationOptions` as JSON, or the defaults where they have no [KEY]. Fails
         * with an [IllegalArgumentException] where [KEY] is not an object or one of its fields has the wrong type.
         */
        fun read(options: JsonElement?): ServerOptions {
            val fields =
                options
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.get(KEY)
                    ?.takeUnless { it.isJsonNull }
                    ?: return ServerOptions()
            require(fields.isJsonObject) { "$KEY must be an object" }

            fun field(name: String) = fields.asJsonObject.get(name)?.takeUnless { it.isJsonNull }

            fun flag(name: String): Boolean =
                field(name)?.let {
                    require(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) { "$KEY.$name must be a boolean" }
                    it.asBoolean
                } ?: true
            val folderXdk =
                field("folderXdk")?.let {
                    require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { "$KEY.folderXdk must be a string" }
                    it.asString
                }
            return ServerOptions(flag("compileLibraries"), flag("replaceLibraries"), folderXdk)
        }
    }
}
