Debug programs in the runtime and run them for an editor host: SessionDebugger and its agent

org.xvm.runtime.SessionDebugger is a debugger in the runtime, with the debug agent and its protocol
in org.xvm.runtime.debug: breakpoints with conditions, hit counts and log messages; stepping into,
over and out; pause; stopping on entry and on exceptions; evaluating watches and typed expressions
on the stopped fiber; restarting a frame; function and field-change breakpoints; and control of each
fiber. xtc gains --debug, which attaches the agent through a DebuggerProvider.

EmbeddingSupport runs and debugs programs for a host (InterpreterControl, Connector) on supervised
workers, ends each run cleanly and lets a finished runtime go. For that, the native templates keep
their cached handles on the template instance rather than in static fields, each runtime makes its
own no-op finalizer, and a runtime's alarms are left to its own timer, which shutdownXVM() cancels.
FullyBoundHandle.chain() tells a no-op by its class, so a construction that holds an earlier
runtime's no-op never chains it as a finalizer. SessionDebugger reads frames through accessors that
Frame and ServiceContext gain. EmbeddingSupport.shutdown() (@TestOnly) shuts down whichever
connector there is, and runtimeThreads() names the runtime's threads.

Why: the editors run and debug programs through these, embedded in the language server or from the
command line.

Also: DebugConsole.prefs and the fields of its VarDisplay and Watch that only their constructors set
are final, and so are Frame.VarInfo's m_resolver and m_nTargetId. Container's, ServiceContext's and
ServiceShutdownTest's resources that only close are unnamed, and xRTMethod.MethodHandle, which
nothing subclasses, is final.

Validation: javatools compiles with no warnings; nine test classes (SessionDebuggerTest's debugging
scenarios, EmbeddingSupportTest, ServiceShutdownTest, DebugAgentTest and RuntimeRetentionTest among
them) pass: 113 tests.
