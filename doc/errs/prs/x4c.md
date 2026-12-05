X4c: Debug programs in the runtime and run them for a host: SessionDebugger and its agent

What it adds. A debugger in the runtime (org.xvm.runtime.SessionDebugger, with the debug agent and
its protocol in org.xvm.runtime.debug): breakpoints with conditions, hit counts and log messages,
stepping into, over and out, pause, stop on entry and on exceptions, evaluation of watches and
typed expressions on the stopped fiber, frame restart, function and field-change breakpoints, and
per-fiber control. xtc gains --debug, which attaches the agent through a DebuggerProvider.
EmbeddingSupport runs and debugs programs for a host (InterpreterControl, Connector) on supervised
workers, ends each run cleanly and lets a finished runtime go; the native templates keep their
cached handles on the template instance instead of in static fields for that. Why: the editors run
and debug through these, embedded in the language server or from the command line.

Start reading at runtime.SessionDebugger and runtime.Debugger, then runtime.debug (DebugAgent,
DebugProtocol, DebugCommands), then the EmbeddingSupport run API, then tool.Runner and
LauncherOptions for --debug.

Skip or skim: the native templates' changes, and the tests, above all SessionDebuggerTest (about
3,000 lines of scenarios).

Two parts of the plan in one commit: the debug agent changes SessionDebugger and
SessionDebuggerTest with the debugger, and the debugger's test uses the agent's protocol. The
debugger also changes four of #812's files: its hunks in ServiceContext, Container, Runtime and
EmbeddingSupportTest are here, and #812's own are on master.

Changed in review: SessionDebugger reads frames through the accessors that the commit adds to Frame
and ServiceContext, as xFuture now does too; a stop request is a sealed StopRequest and a hit
count's comparison an enum; DebugProtocol holds its messages' classes typed; PureExpression reads
its five levels of left-associative operators with one loop; SessionDebuggerTest's tests share a
Debugged fixture and wait on work, never on the clock; and the runtime's and tools' new code uses
arrow switches, helpers and the lint fixes of the review. EmbeddingSupport's shutdownInterpreter()
is shutdown(), marked @TestOnly, since it shuts down whichever connector there is, and its
poolThreads() is runtimeThreads(), since a pool in javatools is a constant pool. DebugAgent's thread
starter is startDaemon(task), named for what it does (Cam). Its comments wrap
at 100 columns and its code at 120, with no line starting with +, and its comments say what the code
does rather than how it changed.

Changed by the rebase onto #833, which gives each runtime a timer of its own that shutdownXVM()
cancels: the connector's shutdown is #833's, so this commit no longer cancels the native timers'
alarms itself, and TimerHandle.cancelAlarms() is gone. RuntimeRetentionTest checks that the
shutdown cancels the runtime's timer, and SessionDebuggerTest counts the runner's polls on the
runtime's own timer, which it swaps through reflection for its run, in place of the static
xLocalClock.TIMER that #833 removed.

Changed by the rebase onto #812, which merged with the three rounds of Gene's review: X4b, which
held #812's diff, is gone, and this commit's hunks in #812's files apply to them as the review left
them. Two of its xFuture hunks went with the code they changed, which the review removed: the report
of a callback's exception as its service's unhandled exception, and reportDropped().

Changed after the review: FullyBoundHandle.chain() tells a no-op by its class, NoOpHandle, instead of
comparing it with the static NO_OP. Each runtime makes its own NO_OP, so a construction that took its
no-op finalizer before another runtime made one would have chained the earlier no-op as a finalizer
and called its null delegate. RuntimeRetentionTest chains the first runtime's no-op after the next
runtime starts: before the change it was kept as the next handle. DebugConsole.prefs, and the fields of
its VarDisplay and Watch that only their constructors set, are final: lines of master's, which javac
shows need no other change. So are VarDisplay's isArray and size, now set on both branches of the
constructor, and Frame.VarInfo's m_resolver and m_nTargetId, which the constructor without a resolver
now sets to their default value.

javac's -Xlint:all warnings that a change removes without changing behavior are gone from this
commit's files: Container's, ServiceContext's and ServiceShutdownTest's resources that only close
are unnamed (try (var _ = ...)), and xRTMethod.MethodHandle, which nothing subclasses, is final,
so its constructor's this no longer escapes to a subclass.

Prerequisites: the commits before it, whose files it changes (EmbeddingSupport above all), and
#812, on master, whose runtime files it changes too.

From #693's commits 20, 30, 34, 39, 46-53, 55, 57, 59-63, 75, 78-80, 91, 101, 103, 105, 114, 129,
141, 142, 166, 169, 174, 178 (Runner's part), 194 (its edits of the debugger's test, which wait
through #811's fixtures), 198 (ServiceShutdownTest's shutdown through the connector), 215, 318, 383,
430, 438, 608, 680 and 681 (their files outside lang/, less #812's diff, which is on master).

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes; the
9 test classes this commit adds or changes, SessionDebuggerTest, EmbeddingSupportTest,
ServiceShutdownTest and DebugAgentTest among them, read from their JUnit XML: 113 tests, 0 failures,
0 skipped, before the rebase onto #833, after it, and again after the rebase onto #812.
