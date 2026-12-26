package org.xvm.lsp.util

/**
 * Whether this thread works for a coding agent, whose tools ask the server that an editor may use at the same time. An
 * agent's work must not disturb the editor's: its queries take the place of none of the editor's and yield to them, and
 * its diagnostics are no report that the editor has. The server carries this to the threads on which a request's work
 * goes on, as it does the request's trace ([ExecutionTrace]).
 */
internal object AgentWork {
    private val agents = ThreadLocal<Boolean>()

    /** Whether the work that this thread does now is an agent's. */
    val current: Boolean get() = agents.get() == true

    /** [action]'s answer, whose work is an agent's when [agent] says so. */
    fun <T> within(
        agent: Boolean = true,
        action: () -> T,
    ): T {
        val previous = agents.get()
        agents.set(agent)
        return try {
            action()
        } finally {
            if (previous == null) agents.remove() else agents.set(previous)
        }
    }
}
