package org.xtclang.idea.mcp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.annotations.OptionTag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The groups of tools that coding agents get beside those that every agent does ([AgentToolDefinitions.groups]), and
 * whether the user is asked before a tool runs code ([RunQuestion]). The server says which groups are on until the user
 * chooses ([AgentToolDefinitions.Group.on]).
 */
@Service(Service.Level.APP)
@State(name = "EcstasyAgentTools", storages = [Storage("ecstasy-agent-tools.xml")])
internal class AgentToolSettings : SerializablePersistentStateComponent<AgentToolSettings.Options>(Options()) {
    /** [groups]: the names of the groups that are on; [ask]: whether the user is asked before a tool runs code. */
    data class Options(
        @JvmField val groups: Set<String> =
            AgentToolDefinitions.groups
                .filter { it.on }
                .map { it.name }
                .toSet(),
        @field:OptionTag @JvmField val ask: Boolean = true,
    )

    private val changed = MutableStateFlow(state)

    /** Gives a value at each change, and one at first. */
    val changes: Flow<Any> = changed

    fun isOn(group: String): Boolean = group in state.groups

    fun turn(
        group: String,
        on: Boolean,
    ) {
        changed.value = updateState { it.copy(groups = if (on) it.groups + group else it.groups - group) }
    }

    var asksBeforeRunning: Boolean
        get() = state.ask
        set(value) {
            updateState { it.copy(ask = value) }
        }

    override fun loadState(state: Options) {
        super.loadState(state)
        changed.value = state
    }

    companion object {
        fun getInstance(): AgentToolSettings = ApplicationManager.getApplication().getService(AgentToolSettings::class.java)
    }
}
