package org.xtclang.idea.lsp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.annotations.OptionTag
import org.xvm.lsp.protocol.ServerLaunch
import org.xvm.lsp.protocol.ServerLogLevel
import org.xvm.lsp.protocol.ServerOptions

/** How the language server's JVM uses memory, chosen on the Ecstasy › Server Runtime and Logs page. */
enum class MemoryPolicy(
    private val label: String,
) {
    DEFAULT("Default"),
    ADAPTIVE("Adaptive"),
    ;

    override fun toString(): String = label
}

/** Application-owned and excluded from Settings Sync and project files. */
@Service(Service.Level.APP)
@State(name = "EcstasyServerRuntime", storages = [Storage(value = "ecstasy-server-runtime.xml", roamingType = RoamingType.DISABLED)])
internal class ServerRuntimeSettings : SerializablePersistentStateComponent<ServerRuntimeSettings.Options>(Options()) {
    /**
     * Persisted JVM, log-retention and library settings used when launching the language server. [compileLibraries]: an
     * opened XDK source is compiled with its whole library, for navigation in it. [replaceLibraries]: a workspace module
     * of a bundled library's name replaces that library, as the XVM repository's replace them all. [folderXdk]: the
     * directory of the XDK that the folders without a Gradle build compile with, which the server says when it is not
     * the bundled one; blank for none. [logLevel]: the level of the servers' own loggers, which running servers take at
     * once ([ServerLogLevels]).
     */
    data class Options(
        // Explicit bindings preserve immutable fields in IntelliJ's XML serializer.
        @field:OptionTag @JvmField val vmOptions: String = "",
        @field:OptionTag @JvmField val logHistoryDays: Int = ServerLaunch.logDefault("historyDays"),
        @field:OptionTag @JvmField val logMaxFileMb: Int = ServerLaunch.logDefault("maxFileMb"),
        @field:OptionTag @JvmField val logTotalSizeMb: Int = ServerLaunch.logDefault("totalSizeMb"),
        @field:OptionTag @JvmField val logRetainedSessions: Int = ServerLaunch.logDefault("retainedSessions"),
        @field:OptionTag @JvmField val compileLibraries: Boolean = true,
        @field:OptionTag @JvmField val replaceLibraries: Boolean = true,
        @field:OptionTag @JvmField val memoryPolicy: MemoryPolicy = MemoryPolicy.DEFAULT,
        /** The maximum heap of [MemoryPolicy.DEFAULT], as `4G`; blank for the JVM's own. */
        @field:OptionTag @JvmField val maxHeap: String = "",
        @field:OptionTag @JvmField val folderXdk: String = "",
        @field:OptionTag @JvmField val logLevel: ServerLogLevel = ServerLogLevel.DEFAULT,
    ) {
        fun arguments(): List<String> =
            ServerJvmOptions.validate(
                vmOptions
                    .lineSequence()
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .toList(),
            )

        /** The memory policy's flags, unless [arguments] choose a collector or a maximum heap. */
        fun memoryArguments(): List<String> = ServerJvmOptions.memory(memoryPolicy, maxHeap, arguments())

        /** The library settings and the folder XDK, which the server takes in its initialization options, not as JVM options. */
        fun serverOptions(): ServerOptions = ServerOptions(compileLibraries, replaceLibraries, folderXdk.trim().ifEmpty { null })
    }

    fun launchArguments(): List<String> =
        state.let {
            buildList {
                addAll(it.memoryArguments())
                addAll(it.arguments())
                addAll(it.logArguments())
            }
        }

    fun install(
        expected: Options,
        replacement: Options,
    ) {
        replacement.arguments()
        replacement.memoryArguments()
        replacement.logArguments()
        updateState {
            require(it == expected) { "Runtime settings changed while this page was open. Reset before applying." }
            replacement
        }
    }

    /** Saves [level] as the servers' log level, which [ServerLogLevels.select] tells the running servers of. */
    fun selectLogLevel(level: ServerLogLevel) {
        updateState { it.copy(logLevel = level) }
    }

    companion object {
        fun getInstance(): ServerRuntimeSettings = ApplicationManager.getApplication().getService(ServerRuntimeSettings::class.java)
    }
}

internal fun ServerRuntimeSettings.Options.logArguments(): List<String> {
    val values =
        mapOf(
            "historyDays" to logHistoryDays,
            "maxFileMb" to logMaxFileMb,
            "totalSizeMb" to logTotalSizeMb,
            "retainedSessions" to logRetainedSessions,
        )
    require(ServerLaunch.logRetentionValid(values)) { "Log retention: ${ServerLaunch.logRetentionRule}" }
    return values.map { (name, value) -> "-Dxtc.logs.$name=$value" }
}
