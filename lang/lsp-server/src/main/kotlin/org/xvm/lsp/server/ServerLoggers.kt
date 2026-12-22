package org.xvm.lsp.server

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import com.google.gson.Gson
import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.ServerLogLevel
import org.xvm.lsp.protocol.ServerProperties
import java.util.concurrent.atomic.AtomicLong

/**
 * The level of the server's own loggers, [NAMES], in [context]. logback.xml starts them at [override]'s level, else at
 * [ServerLogLevel.DEFAULT]. An editor's `xtc.server.logLevel` ([ConfigurationSections.LOG_LEVEL]) then sets them, while
 * the server runs, unless [override] is set, which keeps its level for the server's whole life.
 */
internal class ServerLoggers(
    /** `-Dxtc.logLevel`, else `XTC_LOG_LEVEL`, as logback.xml reads them; none without either. */
    val override: ServerLogLevel.Override? =
        ServerLogLevel.override(System.getProperty(ServerProperties.LOG_LEVEL), System.getenv(ServerLogLevel.VARIABLE)),
    /** The loggers' context: logback's, unless another SLF4J provider logs, whose levels the server cannot set. */
    private val context: LoggerContext? = LoggerFactory.getILoggerFactory() as? LoggerContext,
) {
    /** The latest request for the editor's level: an answer to an earlier one is too late to apply. */
    private val revision = AtomicLong()

    /** Whether an editor's level applies, as no [override] keeps the loggers at theirs. */
    val editable: Boolean
        get() = override == null

    /** The loggers' level now, by logback's name; none where logback does not log. */
    fun level(): String? = context?.getLogger(NAMES.first())?.effectiveLevel?.toString()

    /** What `xtc/languageServiceStatus` reports: the level, and the [override] that keeps it, if any. */
    fun status(): Map<String, String?> = mapOf("level" to level(), "override" to override?.toString())

    /** A request for the editor's level, whose answer [accept] takes while no later request has been made. */
    fun request(): Long = revision.incrementAndGet()

    /**
     * Sets the loggers to the level of [setting], the answer to request [revision], unless a later request was made,
     * the setting names none, or the loggers are at it already; [changed] is told of a change with the level before
     * it, at the moment when INFO is enabled at either level. Fails with an [IllegalArgumentException] for a setting
     * that is not a level ([ServerLogLevel.read]).
     */
    @Synchronized
    fun accept(
        revision: Long,
        setting: Any?,
        changed: (ServerLogLevel, String?) -> Unit,
    ) {
        val level = ServerLogLevel.read(Gson().toJsonTree(setting)) ?: return
        val loggers = context ?: return
        val before = level()
        if (revision != this.revision.get() || level.name == before) return
        val info = loggers.getLogger(NAMES.first()).isInfoEnabled
        if (info) changed(level, before)
        NAMES.forEach { loggers.getLogger(it).level = Level.toLevel(level.name) }
        if (!info) changed(level, before)
    }

    companion object {
        /** The loggers of the server and of the debug adapter, which runs in the server's process, as logback.xml names them. */
        val NAMES: List<String> = listOf("org.xvm.lsp", "org.xvm.debug")
    }
}
