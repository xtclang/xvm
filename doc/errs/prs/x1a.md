X1a: Require an error listener for every compiler report, and keep repository read failures

What it adds. Every report of the compiler, the runtime's linker and the tools goes to an
ErrorListener that the caller passes; none is invented on the way. Reporting is separated from the
decision to stop: a listener records a diagnostic, and a separate abort policy (a budget, a
cancellation) decides whether work goes on. Silence is explicit and carries its reason. Parser and
validation listeners are scoped and restored on every exit, and the lexer stops at a source's end.
Module repositories keep a candidate's read failure and its cause, cache an unchanged failure until
the file's metadata changes, and let another candidate supply the module, so an unreadable file no
longer hides behind a missing-module error. Why: an editor host compiles many attempts side by
side and must own each attempt's diagnostics and cancel obsolete work without false errors.

Start reading at org.xvm.asm.ErrorListener (the contract, its factories and tee), then ErrorList
and Reporting, then the compiler's side: AstNode.log, StageMgr, Expression.testFitAsType,
TypeConstant's cascade, and ValidationScope with its users (Statement, ForStatement,
ForEachStatement, WhileStatement, TryStatement, NameResolver). For the read failures:
ModuleRepository, FileRepository and ModuleCompiler.

Skip or skim: 34 compiler.ast files are mechanical call-site changes, where a null or BLACKHOLE
listener becomes silent(PROBE) or the caller's listener is passed on: AnnotationExpression,
ArrayAccessExpression, AsExpression, AssignmentStatement, CaseManager,
CmpChainExpression, CmpExpression, Context, ElseExpression, ElvisExpression, InvocationExpression,
LambdaExpression, ListExpression, MapExpression, MethodDeclarationStatement, NameExpression,
NamedTypeExpression, NewExpression, NonBindingExpression, NotNullExpression,
ParenthesizedExpression, RelOpExpression, ReturnStatement, SequentialAssignExpression,
StatementBlock, StatementExpression, TemplateExpression, TernaryExpression, TraceExpression,
TupleExpression, TypeCompositionStatement, TypeExpression, UnaryComplementExpression and
UnaryMinusExpression. So are the small asm.constants changes (silent(PROBE) at each newable check).
The tests (the ErrorListener*Test classes, ErrorListTest, ReportingTest, ValidationScopeTest,
ParserAttemptTest, CompilerDiagnosticsTest, LspRoundTripTest, the Launcher tests) are regression
tests of the contract; manualTests gains a duplicate-types check.

Two of the plan's groups in one commit: the repository read failures change FileRepository,
ModuleRepository, EmbeddingSupport and ModuleCompiler, which the listener contract changes too,
and neither part compiles alone: the contract's Launcher calls ModuleRepository.of, and the read
failures' EmbeddingSupport and ModuleCompiler report through the contract.

Changed in review: the listener tests read their source from one field, and ErrorListenerSilenceTest
runs each silence as an invocation of its own; CompilerDiagnosticsTest drops a test that
LspRoundTripTest already makes; the listener, reporting, parser and round-trip tests are briefer;
the parser's Attempt is final and its scopes go unnamed; new local collections are declared with
var; and this commit no longer touches FileRepository, where its only change was a misalignment of
three lines that X3 put back, or AnonInnerClass, where the boundary rule had left only the deletion
of master's assert. misc.x's testImplicitlyAbstract takes its values through opaque(), so its type
checks are decided at run time, as the test means, and the compiler no longer reports them as
COMPILER-137 ("it always matches"). A listener is checked only at the trust boundaries, where code
outside the compiler and runtime hands one in, and each such parameter is @NotNull: the embedding
API's public entry points, the compiler's front doors (Lexer, Parser, Compiler, StageMgr), the tools
and their commands, ModuleInfo.getSourceTree and the listener API's own wrappers. The checks inside
(SimpleCollector, Reporting's scopes, ValidationScope) are gone, and so is the tool Compiler's
one-argument constructor, which passed a null listener and so always threw. Its comments wrap at 100
columns and its code at 120, with no line starting with +, and its comments say what the code does
rather than how it changed.

Changed after the review: MethodStructure.BlackHole.f_wrappee, a line of master's whose f_ prefix
says final, is declared final, which javac shows needs no other change. So is master's
ClassStructure.SimpleTypeResolver.m_listActual: its constructor sets it once on each path, to the
caller's list or, for a list shorter than the class's type parameters, to the copy it then fills.

MethodStructure and TraceExpression, which nothing subclasses, are final, so their constructors'
this no longer escapes to a subclass, which javac's -Xlint:all reported.

Prerequisites: none; it applies to master.

From #693's commits 1-4, 9, 11, 19, 41, 384, 386, 464 and 465 (their files outside lang/, except
javatools' README, which is X1b). Where a later commit's change came first in #693 and changed the
same lines, this commit takes its own change and leaves the later one to its commit: commit 9's
change to EmbeddingSupport's embedded compiler goes with X2b, which adds that compiler; commit 19
adds the cause to ModuleInfo's read-failure report with this commit's qualified
ErrorListener.NOWHERE. Commit 384's regression tests go with the commit whose change each tests.

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes; the
22 test classes this commit adds or changes, ModuleInfoTest (with :javatools:moduleInfoTest, as
ModuleInfo changes) and the XDK's CompilerErrorsTest among them, read from their JUnit XML: 225
tests, 0 failures, 0 skipped.
