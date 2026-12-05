Require an error listener for every compiler report, and keep module repositories' read failures

Every report of the compiler, the runtime's linker and the tools now goes to an ErrorListener that
the caller passes; none is created along the way. Reporting is separate from deciding to stop: a
listener records a diagnostic, and an abort policy (a budget, a cancellation) decides whether work
goes on. Silence is explicit and states its reason, as silent(PROBE) does for a speculative check
that must not report. Parser and validation listeners are scoped and restored on every exit, and the
lexer stops at the end of its source.

A listener is checked where code outside the compiler and runtime hands one in, and each such
parameter is @NotNull: the embedding API's entry points, Lexer, Parser, Compiler and StageMgr, the
tools and their commands, ModuleInfo.getSourceTree and the listener API's own wrappers. The tool
Compiler's one-argument constructor, which passed a null listener and so always threw, is gone.

Module repositories keep a candidate's read failure with its cause, cache an unchanged failure until
the file's metadata changes, and let another candidate supply the module, so an unreadable file no
longer hides behind a missing-module error.

Why: an editor host compiles many attempts side by side; it must own each attempt's diagnostics, and
cancel obsolete work, without false errors or reports leaking between attempts.

Also: misc.x's testImplicitlyAbstract takes its values through opaque(), so its type checks are
decided at run time, as the test means, rather than reported as COMPILER-137 ("it always matches").
MethodStructure.BlackHole.f_wrappee and ClassStructure.SimpleTypeResolver.m_listActual are final,
and so are MethodStructure and TraceExpression, which nothing subclasses.

Validation: javatools compiles with no warnings. The listener contract's tests (the ErrorListener
tests, ErrorListTest, ReportingTest, ValidationScopeTest, ParserAttemptTest,
CompilerDiagnosticsTest, LspRoundTripTest and the Launcher tests), ModuleInfoTest and the XDK's
CompilerErrorsTest, 22 classes, pass: 225 tests. manualTests checks duplicate types.
