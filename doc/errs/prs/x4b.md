X4b: Debug programs in the runtime and run them for a host; report dropped Future callbacks

What it adds. A debugger in the runtime (org.xvm.runtime.SessionDebugger, with the debug agent and
its protocol in org.xvm.runtime.debug): breakpoints with conditions, hit counts and log messages,
stepping into, over and out, pause, stop on entry and on exceptions, evaluation of watches and
typed expressions on the stopped fiber, frame restart, function and field-change breakpoints, and
per-fiber control. xtc gains --debug, which attaches the agent through a DebuggerProvider.
EmbeddingSupport runs and debugs programs for a host (InterpreterControl, Connector) on supervised
workers, ends each run cleanly and lets a finished runtime go; the native templates keep their
cached handles per runtime instead of in statics for that. Futures report a callback that throws
or that a terminated service drops, and a service's shutdown completes however it goes (#812).
Why: the editors run and debug through these, embedded in the language server or from the
command line.

Start reading at runtime.SessionDebugger and runtime.Debugger, then runtime.debug (DebugAgent,
DebugProtocol, DebugCommands), then the EmbeddingSupport run API, then tool.Runner and
LauncherOptions for --debug, then xFuture and ServiceContext for #812.

Skip or skim: the native templates' changes, and the tests, above all SessionDebuggerTest (about
3,000 lines of scenarios).

Three parts of the plan in one commit. The debug agent changes SessionDebugger and
SessionDebuggerTest with the debugger, and the debugger's test uses the agent's protocol. #812
changes ServiceContext, Container, Runtime and EmbeddingSupportTest with the debugger: its xFuture
calls the ServiceContext method that the debugger's ServiceContext opens, and EmbeddingSupportTest
tests #812, which fails without xFuture's change. #812's own diff applies to master and to X4a
unchanged; when #812 merges, its part of this commit is already on master and a rebase drops it.

Prerequisites: X3 and the commits before it, whose files it changes (EmbeddingSupport above all).

From #693's commits 20, 30, 34, 39, 46-53, 55, 57, 59-63, 75, 78-80, 91, 101, 103, 105, 114, 129,
141, 142, 166, 169, 170, 174, 178 (Runner's part), 194 (its edits of the debugger's test, which
wait through #811's fixtures from X2a), 198, 215, 318, 383, 430, 438, 608, 680 and 681 (their
files outside lang/).

Validation: javatools' main and test sources compile with no warnings; the 9 test classes this
commit adds or changes, SessionDebuggerTest, EmbeddingSupportTest, ServiceShutdownTest and
DebugAgentTest among them, read from their JUnit XML: 111 tests, 0 failures, 0 skipped.
