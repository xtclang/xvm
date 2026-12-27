package org.xtclang.idea.dap

import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.redhat.devtools.lsp4ij.dap.breakpoints.DAPBreakpointHandler
import com.redhat.devtools.lsp4ij.dap.breakpoints.DAPBreakpointProperties
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptor
import javax.swing.Icon

/**
 * LSP4IJ's handler of a debug session's line breakpoints, which shows their states, verified or refused, one after the
 * other on a thread that holds none of the handler's locks.
 *
 * To show a state takes the lock of IntelliJ's breakpoints. LSP4IJ does so under its handler's lock, on the thread that
 * reads the debug adapter's answers, while IntelliJ registers a new breakpoint under its own lock and waits for the
 * handler's: a breakpoint set just as the answer for the one before arrives locked both up for good, and the UI thread,
 * which needs the breakpoints too, with them.
 */
internal class XtcBreakpointHandler(
    session: XDebugSession,
    descriptor: DebugAdapterDescriptor,
    project: Project,
) : DAPBreakpointHandler(session, descriptor, project) {
    // TODO LSP4IJ: UP115 — remove once LSP4IJ shows a breakpoint's state outside its handler's locks
    private val states = AppExecutorUtil.createBoundedApplicationPoolExecutor("Ecstasy breakpoint states", 1)

    override fun setBreakpointVerified(ijBreakpoint: XLineBreakpoint<DAPBreakpointProperties>) =
        states.execute { super.setBreakpointVerified(ijBreakpoint) }

    override fun setBreakpointInvalid(
        ijBreakpoint: XLineBreakpoint<DAPBreakpointProperties>,
        message: String?,
    ) = states.execute { super.setBreakpointInvalid(ijBreakpoint, message) }

    override fun updateBreakpointPresentation(
        ijBreakpoint: XBreakpoint<*>,
        icon: Icon?,
        errorMessage: String?,
    ) = states.execute { super.updateBreakpointPresentation(ijBreakpoint, icon, errorMessage) }
}
