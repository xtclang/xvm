Give compiler hosts compilation outcomes, snapshots, cancellation and the compiler's semantic facts

EmbeddingSupport compiles a host's snapshot of module and member sources, unsaved text included, and
returns a Compilation that keeps what the attempt produced whether or not it succeeded: the file
structure, the assembled tree, the trees of each source and the diagnostics. A host cancels an
attempt through its listener (ErrorListener.cancellable). compile(String) compiles through
compileModule(), and getConstantPool() and ensureRuntimePool(), which started a runtime and which
nothing used, are gone.

The compiler records the facts an editor needs where it establishes them: InvocationBinding, each
call's selected method, function or constructor and its argument mapping, and InitializerBinding,
facts that constant folding would otherwise discard. DeclarationDigests digests each declaration's
API on its own, so that a host can compile only what an edit changes. Doc comments of properties and
methods stay on their structures.

Why: navigation, references and rename need the compiler's own answers rather than a re-derivation
in the editor. It builds on the error-listener contract of the commits before.

Also: ErrorListener.ErrorInfo is immutable and FileStructure.m_fLazyDeser final. Resources that only
close are unnamed (try (var _ = ...)), FileStructure's VersionTrees take the diamond,
Launcher.LauncherException has a serialVersionUID, and FileStructure, MethodInfo and PropertyInfo,
which nothing subclasses, are final; javac's -Xlint:all reported each.

Validation: javatools compiles with no warnings; 17 test classes (EmbeddingSupportTest,
BindingIdentitySnapshotTest, the digest, provenance and cancellation tests and
CompilerDuplicateTypeTest among them) and ModuleInfoTest pass: 202 tests.
