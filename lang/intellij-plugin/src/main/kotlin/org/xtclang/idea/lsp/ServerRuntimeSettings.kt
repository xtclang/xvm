package org.xtclang.idea.lsp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.annotations.OptionTag
import org.xvm.lsp.protocol.ServerProperties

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
     * the bundled one; blank for none.
     */
    data class Options(
        // Explicit bindings preserve immutable fields in IntelliJ's XML serializer.
        @field:OptionTag @JvmField val vmOptions: String = "",
        @field:OptionTag @JvmField val logHistoryDays: Int = 7,
        @field:OptionTag @JvmField val logMaxFileMb: Int = 10,
        @field:OptionTag @JvmField val logTotalSizeMb: Int = 50,
        @field:OptionTag @JvmField val logRetainedSessions: Int = 5,
        @field:OptionTag @JvmField val compileLibraries: Boolean = true,
        @field:OptionTag @JvmField val replaceLibraries: Boolean = true,
        @field:OptionTag @JvmField val memoryPolicy: MemoryPolicy = MemoryPolicy.DEFAULT,
        /** The maximum heap of [MemoryPolicy.DEFAULT], as `4G`; blank for the JVM's own. */
        @field:OptionTag @JvmField val maxHeap: String = "",
        @field:OptionTag @JvmField val folderXdk: String = "",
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
    }

    fun launchArguments(): List<String> =
        state.let {
            buildList {
                addAll(it.memoryArguments())
                addAll(it.arguments())
                addAll(it.logArguments())
                addAll(it.libraryArguments())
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

    companion object {
        fun getInstance(): ServerRuntimeSettings = ApplicationManager.getApplication().getService(ServerRuntimeSettings::class.java)
    }
}

/**
 * Whether the server compiles an opened XDK source's whole library, whether the workspace's own modules replace bundled
 * libraries of their names, and the XDK of the folders without a Gradle build, where one is named, as the server's
 * `xtc.lsp.compileLibraries`, `xtc.lsp.replaceLibraries` and `xtc.lsp.folderXdk` take them.
 */
internal fun ServerRuntimeSettings.Options.libraryArguments(): List<String> =
    listOfNotNull(
        "-D${ServerProperties.COMPILE_LIBRARIES}=$compileLibraries",
        "-D${ServerProperties.REPLACE_LIBRARIES}=$replaceLibraries",
        folderXdk.trim().takeIf { it.isNotEmpty() }?.let { "-D${ServerProperties.FOLDER_XDK}=$it" },
    )

internal fun ServerRuntimeSettings.Options.logArguments(): List<String> {
    require(logHistoryDays in 1..90 && logMaxFileMb in 1..100 && logTotalSizeMb in logMaxFileMb..1000 && logRetainedSessions in 1..20) {
        "Log retention: days 1–90, file MB 1–100, archive MB at least file MB and at most 1000, retired sessions 1–20"
    }
    return listOf(
        "-Dxtc.logs.historyDays=$logHistoryDays",
        "-Dxtc.logs.maxFileMb=$logMaxFileMb",
        "-Dxtc.logs.totalSizeMb=$logTotalSizeMb",
        "-Dxtc.logs.retainedSessions=$logRetainedSessions",
    )
}
