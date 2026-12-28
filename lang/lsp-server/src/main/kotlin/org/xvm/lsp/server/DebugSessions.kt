package org.xvm.lsp.server

import com.google.gson.JsonParser
import org.eclipse.lsp4j.services.LanguageClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.xvm.debug.AttachTarget
import org.xvm.debug.ChildFilter
import org.xvm.debug.DataBreakpointRequest
import org.xvm.debug.DebugMessageEndpoint
import org.xvm.debug.DebugRuns
import org.xvm.debug.DebugSetup
import org.xvm.debug.DebugTask
import org.xvm.debug.ExceptionStops
import org.xvm.debug.FunctionBreakpointRequest
import org.xvm.debug.LaunchResult
import org.xvm.debug.LaunchTarget
import org.xvm.debug.ProgramEvents
import org.xvm.debug.SourceBreakpoints
import org.xvm.debug.StepKind
import org.xvm.debug.XtcDebugClient
import org.xvm.debug.XtcDebugServer
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.lsp.protocol.DebugMessageParams
import org.xvm.lsp.protocol.DebugSessionParams
import org.xvm.lsp.protocol.DebugSessionResponse
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.util.snapshot
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.time.Duration

/** A debug session of a client in this process ([DebugSessions.open]). Closing it stops the program that it launched. */
internal interface DebugSession : AutoCloseable {
    /**
     * The answer of the session's debug server to [request], which it handles after those asked before; its cancel is the
     * request's. It throws [java.util.concurrent.RejectedExecutionException] once the session is closed.
     */
    fun <T> ask(request: XtcDebugServer.() -> CompletableFuture<T>): CompletableFuture<T>

    override fun close()
}

/**
 * Debug Adapter Protocol (DAP) sessions carried by the language server's own connection. A client starts one with
 * `xtc/debugStart`, exchanges DAP messages with it in `xtc/debugMessage` notifications, in both directions, and ends
 * it with `xtc/debugEnd`. Each session is an [XtcDebugServer] that launches through [runs], so a debug launch builds
 * and runs with the same embedded build and execution worker as Run, and no socket or second process is needed. A
 * launch in Gradle or command-line mode is the exception: the client runs the module's Gradle task or the xtc command
 * (`xtc/debugTask`), and the program connects to the session over a socket. A session's messages are handled in order on a thread of its own, never on
 * the connection's reader.
 *
 * Ending a session, or closing the server, stops the program the session launched. Each session has [limits], the
 * debug server's own unless a test lifts them, but for one that a client in this process opens with its own.
 */
internal class DebugSessions(
    private val runs: EmbeddedRuns,
    private val client: () -> LanguageClient?,
    private val limits: XtcDebugServer.Limits = XtcDebugServer.Limits(),
) : Closeable {
    private val sessions = ConcurrentHashMap<String, Session>()

    private open inner class Session(
        limits: XtcDebugServer.Limits,
    ) : DebugSession {
        val id = UUID.randomUUID().toString()
        val messages: ExecutorService =
            Executors.newSingleThreadExecutor { task -> Thread(task, "xtc-debug-$id").apply { isDaemon = true } }
        val server = XtcDebugServer(Launches(runs, id), messages, limits)

        override fun <T> ask(request: XtcDebugServer.() -> CompletableFuture<T>): CompletableFuture<T> {
            val asked = CompletableFuture.supplyAsync({ server.request() }, messages)
            val answer = asked.thenCompose { it }
            // thenCompose passes no cancel on
            answer.whenComplete { _, _ -> if (answer.isCancelled) asked.thenAccept { it.cancel(false) } }
            return answer
        }

        /** Stops the program that the session launched; the session is no longer among [sessions]. */
        override fun close() {
            server.close()
            if (sessions.remove(id) == null) return
            logger.info("debug session {} ended", id)
            // a launch asked for already, which the thread of the messages has yet to take, is stopped once it is taken
            messages.execute(server::close)
            messages.shutdown()
        }
    }

    /** A session whose client is the language server's, with which it exchanges DAP messages. */
    private inner class MessageSession : Session(limits) {
        val endpoint =
            DebugMessageEndpoint(server) { message ->
                (client() as? XtcClientProtocol)?.debugMessage(DebugMessageParams(id, JsonParser.parseString(message).asJsonObject))
            }
    }

    fun start(): DebugSessionResponse = DebugSessionResponse(started(MessageSession()).id)

    /**
     * Starts a session for [client], one in this process: it asks the session's debug server itself, and hears its events
     * as they are, with no DAP messages between them. The session has [limits].
     */
    fun open(
        client: XtcDebugClient,
        limits: XtcDebugServer.Limits,
    ): DebugSession = started(Session(limits)).also { it.server.connect(client) }

    private fun <S : Session> started(session: S): S {
        sessions[session.id] = session
        logger.info("debug session {} started", session.id)
        return session
    }

    fun receive(params: DebugMessageParams) {
        val session = sessions[params.sessionId] as? MessageSession
        if (session == null) {
            logger.warn("debug message for unknown session {}", params.sessionId)
            return
        }
        val message = params.message.toString()
        session.messages.execute { session.endpoint.receive(message) }
    }

    fun end(params: DebugSessionParams) {
        params.sessionId?.let(sessions::get)?.close()
    }

    override fun close() = sessions.values.snapshot().forEach(Session::close)

    /** Sessions started and not yet ended, for tests. */
    internal fun tracked(): Int = sessions.size

    /** A session's launches, as [runs]' embedded runs; the debug adapter's stdio mode has its session's so too. */
    internal class Launches(
        private val runs: EmbeddedRuns,
        private val session: String,
    ) : DebugRuns {
        override fun launch(
            runId: String,
            target: LaunchTarget,
            events: ProgramEvents,
            ready: CompletionStage<out DebugSetup?>,
        ): CompletableFuture<LaunchResult> {
            logger.info("debug session launches a run: session={} run={}", session, runId)
            return runs
                .launch(
                    RunParams(target.module, target.method, target.args, target.workingDirectory, runId, target.moduleName, target.tests),
                    events,
                    ready,
                ).thenApply { LaunchResult(it.runId, it.build.summary().joinToString("\n")) }
        }

        override fun attach(
            runId: String,
            target: AttachTarget,
            events: ProgramEvents,
            ready: CompletionStage<out DebugSetup>,
        ): CompletableFuture<String> {
            logger.info("debug session attaches: session={} run={} at={}:{}", session, runId, target.host, target.port)
            return runs.attach(runId, target, events, ready)
        }

        override fun launchWithTask(
            runId: String,
            target: LaunchTarget,
            task: DebugTask,
            events: ProgramEvents,
            ready: CompletionStage<out DebugSetup>,
        ): CompletableFuture<String> {
            logger.info(
                "debug session runs {}: session={} run={} module={}",
                task.tool,
                session,
                runId,
                target.moduleName ?: target.module,
            )
            return runs.launchWithTask(runId, session, target, task, events, ready)
        }

        override fun input(
            runId: String,
            text: String,
        ) = runs.input(RunInputParams(runId, text))

        override fun stop(runId: String) = runs.stop(StopRunParams(runId))

        override fun setBreakpoints(
            runId: String,
            breakpoints: SourceBreakpoints,
        ) = runs.setBreakpoints(runId, breakpoints)

        override fun dataBreakpointInfo(
            runId: String,
            reference: Int,
            name: String,
        ) = runs.dataBreakpointInfo(runId, reference, name)

        override fun setDataBreakpoints(
            runId: String,
            breakpoints: List<DataBreakpointRequest>,
        ) = runs.setDataBreakpoints(runId, breakpoints)

        override fun setFunctionBreakpoints(
            runId: String,
            breakpoints: List<FunctionBreakpointRequest>,
        ) = runs.setFunctionBreakpoints(runId, breakpoints)

        override fun setExceptionStops(
            runId: String,
            stops: ExceptionStops,
        ) = runs.setExceptionStops(runId, stops)

        override fun threads(runId: String) = runs.threads(runId)

        override fun modules(runId: String) = runs.modules(runId)

        override fun stepInTargets(
            runId: String,
            frameId: Int,
        ) = runs.stepInTargets(runId, frameId)

        override fun stepInto(
            runId: String,
            threadId: Int,
            targetId: Int,
            alone: Boolean,
        ) = runs.stepInto(runId, threadId, targetId, alone)

        override fun restartFrame(
            runId: String,
            frameId: Int,
        ) = runs.restartFrame(runId, frameId)

        override fun stackTrace(
            runId: String,
            threadId: Int,
        ) = runs.stackTrace(runId, threadId)

        override fun scopes(
            runId: String,
            frameId: Int,
        ) = runs.scopes(runId, frameId)

        override fun variables(
            runId: String,
            reference: Int,
            hex: Boolean,
            filter: ChildFilter,
            start: Int,
            count: Int,
        ) = runs.variables(runId, reference, hex, filter, start, count)

        override fun evaluate(
            runId: String,
            frameId: Int,
            expression: String,
            hex: Boolean,
        ) = runs.evaluate(runId, frameId, expression, hex)

        override fun setVariable(
            runId: String,
            reference: Int,
            name: String,
            expression: String,
            hex: Boolean,
        ) = runs.setVariable(runId, reference, name, expression, hex)

        override fun completions(
            runId: String,
            frameId: Int,
            text: String,
            offset: Int,
        ) = runs.completions(runId, frameId, text, offset)

        override fun run(
            runId: String,
            frameId: Int,
            expression: String,
            limit: Duration,
            program: Boolean,
            hex: Boolean,
        ) = runs.runCode(runId, frameId, expression, limit, program, hex)

        override fun exceptionInfo(
            runId: String,
            threadId: Int,
        ) = runs.exceptionInfo(runId, threadId)

        override fun step(
            runId: String,
            threadId: Int,
            kind: StepKind,
            alone: Boolean,
        ) = runs.step(runId, threadId, kind, alone)

        override fun pause(runId: String) = runs.pause(runId)

        override fun resume(runId: String) = runs.resume(runId)

        override fun resumeAlone(
            runId: String,
            threadId: Int,
        ) = runs.resumeAlone(runId, threadId)

        override fun librarySource(
            module: String,
            path: String,
        ) = XdkLibrarySources.file(module, path)

        override fun libraryLine(
            module: String,
            path: String,
            name: String,
        ) = XdkLibrarySources.methodLine(module, path, name)
    }

    private companion object {
        val logger: Logger = LoggerFactory.getLogger(DebugSessions::class.java)
    }
}
