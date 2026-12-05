X2b: Give compiler hosts compilation outcomes, snapshots and the compiler's semantic facts

What it adds. EmbeddingSupport compiles a host's snapshot of module and member sources, unsaved
text included, and returns a Compilation that keeps what the attempt produced whether or not it
succeeded: the file structure, the assembled tree, the per-source trees and the diagnostics, with
cancellation through the listener (ErrorListener.cancellable). The compiler records the facts an
editor needs where it establishes them: InvocationBinding (the selected method, function or
constructor and the argument mapping of each call) and InitializerBinding (facts that constant
folding would otherwise discard). DeclarationDigests digests each declaration's API apart, for
compiling only what an edit changes. Doc comments of properties and methods stay on their
structures. Why: navigation, references and rename need the compiler's own answers, not a
re-derivation in the editor.

Start reading at EmbeddingSupport (Compilation, compileModule, the snapshot hooks of ModuleInfo),
then ErrorListener.cancellable and FileStructure's listener, then compiler.InvocationBinding and
InitializerBinding, then asm.DeclarationDigests.

Skip or skim: the binding call sites in compiler.ast, and the tests (EmbeddingSupportTest's facts,
BindingIdentitySnapshotTest, the digest and provenance tests, the cancellation tests,
CompilerDuplicateTypeTest).

Two of the plan's groups in one commit: the compilation outcomes and the semantic facts change the
same compiler files (Compiler, Parser, EmbeddingSupport, ModuleInfo, FileStructure, Annotation,
StatementBlock, NameResolver), and neither part compiles alone: Compiler's change, which the
outcomes need, uses the facts' InvocationBinding, and EmbeddingSupport and ModuleInfo, which the
facts change, cancel through the outcomes' ErrorListener.cancellable.

Changed in review: InvocationBinding's Facts and Argument keep only their canonical constructors,
since nothing on master or in lang/ calls the others; ModuleInfo parses each source through a
SourceParser; DeclarationDigests and this commit's compiler code use the review's shared helpers,
switches and loops; ErrorListenerCancellationTest's two tests move into ErrorListenerCancelTest; and
the tests are briefer, with shared fixtures: XdkModules for the XDK's modules, which #812 brought to
master, and AstFixtures for parsed trees. Footprint's string leaves out the heap, which the language
server's compile line already logs before and after the compile; the record keeps it for the host.
EmbeddingSupport's getConstantPool(), which read like an accessor but started a runtime, is gone,
and so is ensureRuntimePool(), the name it had taken: nothing used either. Compilation keeps only
its canonical constructor, whose parameters' docs are aligned: the others kept older shapes of the
record, which is new in this commit. compile(String) compiles through compileModule(), and
compile(Source), which only it called, is gone; compileModule()'s doc says why a document needs its
name. Its comments wrap at 100 columns and its code at 120, with no line starting with +, and its
comments say what the code does rather than how it changed.

Changed after the review: master's ErrorListener.ErrorInfo fields and FileStructure.m_fLazyDeser are
final. The constructors that left them at their default value now assign it, so every value is as
before, and ErrorInfo is immutable.

javac's -Xlint:all warnings that a change removes without changing behavior are gone from this
commit's files: FileStructure's and TypeConstant's resources that only close are unnamed (try (var
_ = ...)), FileStructure's two VersionTrees take the diamond, Launcher.LauncherException has a
serialVersionUID, and FileStructure, MethodInfo and PropertyInfo, which nothing subclasses, are
final, so their constructors' this no longer escapes to a subclass.

Prerequisites: X1a, whose listener contract it builds on in the files X1a changes.

From #693's commits 5, 6, 10, 12, 115, 151, 160, 384 (two of its tests), 440, 442, 443, 459 and
466 (their files outside lang/, except javatools' README and LSP-COMPILER.md, which are X2c).
Commit 10 (contracts and the partial AST helpers) goes with X3 where it moves commit 7's
partial-analysis code into compiler.ast.partial and documents X3's members; its Javadoc of this
commit's constructors stays here. Commit 160's embedded compile reports every class's errors
through the attempt's listener, here without X3's partial goal.

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes; the
17 test classes this commit adds or changes, and ModuleInfoTest, as ModuleInfo changes, read from
their JUnit XML: 202 tests, 0 failures, 0 skipped.
