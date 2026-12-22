package org.xvm.lsp.protocol

import com.google.gson.JsonElement

/**
 * The levels that an editor's `xtc.server.logLevel` ([ConfigurationSections.LOG_LEVEL]) sets the language server's own
 * loggers to, by logback's names, from the one that logs the least to the one that logs the most. `OFF` is not one of
 * them: it would also silence the server's warnings and errors, which the editors' consoles show and a bug report
 * needs; `-Dxtc.logLevel=OFF` still turns the loggers off.
 */
enum class ServerLogLevel {
    ERROR,
    WARN,
    INFO,
    DEBUG,
    TRACE,
    ;

    /** The level that logs more than this one, and after [TRACE], which logs the most, [ERROR]: the editors' cycle. */
    fun next(): ServerLogLevel = entries[(ordinal + 1) % entries.size]

    /**
     * What keeps a server at its level for its whole life, whatever an editor's setting says: the system property
     * [ServerProperties.LOG_LEVEL] or the environment variable [VARIABLE], by [source], with the [value] it is set to.
     */
    data class Override(
        val source: String,
        val value: String,
    ) {
        override fun toString(): String = "$source=$value"
    }

    companion object {
        /** The level without a setting or an override. */
        val DEFAULT: ServerLogLevel = INFO

        /** The environment variable that sets the level when [ServerProperties.LOG_LEVEL] does not. */
        const val VARIABLE: String = "XTC_LOG_LEVEL"

        /** The level of [name], in any case, or none for another name. */
        fun named(name: String): ServerLogLevel? = entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

        /**
         * The override of a server started with the system property [property] and the environment variable [variable],
         * as its logback.xml reads them: the property where it is set, else the variable, else none. A blank value is
         * not set.
         */
        fun override(
            property: String?,
            variable: String?,
        ): Override? =
            property?.takeIf(String::isNotBlank)?.let { Override(ServerProperties.LOG_LEVEL, it.trim()) }
                ?: variable?.takeIf(String::isNotBlank)?.let { Override(VARIABLE, it.trim()) }

        /**
         * The level of an editor's [setting], its answer to `workspace/configuration` for [ConfigurationSections.LOG_LEVEL]:
         * none for null, JSON null or an empty object, which a client without the setting answers, and otherwise a
         * level's name, in any case. Fails with an [IllegalArgumentException] for anything else.
         */
        fun read(setting: JsonElement?): ServerLogLevel? {
            if (setting == null || setting.isJsonNull || (setting.isJsonObject && setting.asJsonObject.isEmpty)) return null
            val name = setting.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            return name?.let(::named)
                ?: throw IllegalArgumentException(
                    "${ConfigurationSections.LOG_LEVEL} must be one of ${entries.joinToString()}, not $setting",
                )
        }
    }
}
