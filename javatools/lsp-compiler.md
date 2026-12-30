# Compiler support for the language server

The compiler-backed language server uses the Ecstasy compiler to answer questions about source
code: which declaration a name refers to, which overload a call selects, what types are visible
at a cursor, and whether an edit preserves those relationships. This document explains the parts
of `javatools` that make those answers available, why each is needed, and where the language
server consumes it.

The central idea is that compilation is an operation that a host can own and inspect. A host
supplies a consistent source snapshot, dependencies, a diagnostic destination and a cancellation
policy. The compiler returns the structures and facts that the operation actually established.
An unsuccessful compilation can expose useful syntax and partial progress without claiming that
it produced an executable module.

These mechanisms are general Java embedding APIs. `javatools` does not depend on LSP4J, LSP4IJ,
IntelliJ, VS Code, TextMate or tree-sitter. Protocol messages, document versions, scheduling,
editor presentation and refactoring edits remain in `lang/lsp-server`.

The [diagnostic design and migration guide](#diagnostics-cancellation-and-reporting-scopes) below
includes the error-listener rationale and API examples. Java source links are relative to this
directory.

## Contents

- [Why the previous compiler interface was insufficient](#why-the-previous-compiler-interface-was-insufficient)
- [One editor request through the compiler](#one-editor-request-through-the-compiler)
- [Source snapshots and compilation outcomes](#source-snapshots-and-compilation-outcomes)
- [Diagnostics, cancellation and reporting scopes](#diagnostics-cancellation-and-reporting-scopes)
- [Why explicit probes and a final propagated listener](#why-explicit-probes-and-a-final-propagated-listener)
- [Preserving semantic facts from successful validation](#preserving-semantic-facts-from-successful-validation)
- [Declaration analysis and unfinished source](#declaration-analysis-and-unfinished-source)
- [AST traversal, copying and the partial-analysis package](#ast-traversal-copying-and-the-partial-analysis-package)
- [Constant pools, caches and dependency inputs](#constant-pools-caches-and-dependency-inputs)
- [Contracts carried through ordinary AST and runtime code](#contracts-carried-through-ordinary-ast-and-runtime-code)
- [Compatibility and limits](#compatibility-and-limits)
- [Tests and reproduction](#tests-and-reproduction)

## Why the previous compiler interface was insufficient

A batch compiler can report errors, abandon its intermediate state and return failure. An editor
must continue helping while that failure is the normal state of the buffer. It must also avoid
publishing an answer from an older version after the user has typed something else.

| Previous limitation | Concrete editor failure | Compiler mechanism added or corrected |
| --- | --- | --- |
| A failed embedding compilation returned no module and lost access to its intermediate state. | An erroneous method body could leave the host with no way to inspect the declarations or source tree that had already been built. | `Compilation` retains available syntax, file structure, pool and validated binding facts independently of executable success. |
| Disk discovery and source reading were coupled to the CLI's module loading. | A saved module root and an unsaved member file could be analyzed as different revisions; virtual or newly created members were difficult to represent. | `ModuleInfo` exposes source-text and membership hooks while preserving normal package/resource assembly. |
| Listener substitution, null-to-discard conventions and implicit stop behavior obscured who owned diagnostics. | Reports could disappear during a probe or cached lookup; a host could be stopped by a budget it had not chosen. | Explicit reporting ownership, branches, suppression reasons, stateful collectors and abort queries. |
| Useful bindings were temporary validation decisions, or were rewritten away. | Name matching could select the wrong overload; constant folding could make a reference disappear from rename. | Attempt-owned call collectors, initializer provenance and source-binding accessors. |
| A valid parse and completed validation were prerequisites for many semantic queries. | Completion after a member-access dot or inside an unfinished argument could not use the real lexical scope. | Explicit cursor analysis, bounded recovery nodes and compiler-fitted candidate facts. |
| Compiler structures and working context were mutable and sometimes retained operation state. | Repeated editor requests could retain old listeners or accidentally inspect constants under the wrong working pool. | Scoped reporting/validation state, explicit pool scopes and detached adapter snapshots. |

Parsing command-line output cannot recover selected overloads, local-register identity or facts
discarded by a rewrite. A separate editor type checker would have to reproduce Ecstasy's access,
generic inference, composition and overload rules. Instead, the compiler exports decisions where
it already makes them, and partial queries reuse its existing validation and fitting operations.

## One editor request through the compiler

```mermaid
flowchart TD
    A[Editor document and workspace revisions] --> B[LSP adapter captures source and dependency inputs]
    B --> C[Serialized compiler worker]
    C --> D[EmbeddingSupport delegates to ModuleCompiler]
    D --> E[Attempt-owned diagnostics, syntax, structures and bindings]
    E --> F[SemanticModelBuilder copies facts into detached models]
    F --> G[Adapter checks that input revisions are still current]
    G --> H[LSP response or diagnostic publication]
```

The ownership transition happens when **SemanticModelBuilder copies facts into detached models**.
An immutable collection of AST references is still a collection of compiler-owned objects. The host
must finish inspecting and copying them while it exclusively owns the attempt; it cannot hand the
AST or constant pool to arbitrary request threads.

The production path is visible in these files:

| Responsibility | Implementation |
| --- | --- |
| Capture module text, membership, URI aliases and resources; create fresh compilation inputs. | [XdkSources.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkSources.kt) |
| Schedule and serialize work, cancel obsolete attempts, and gate publication against current inputs. | [XdkAdapter.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkAdapter.kt) |
| Compile a module's dependency closure or a build's module set, and reuse the results whose inputs are unchanged. | [XdkCompileEngine.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkCompileEngine.kt) |
| Call and time the embedding APIs for ordinary, dependency and refactoring compilations. | [CompilerCalls.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerCalls.kt) |
| Delegate compilation and analysis to the compiler for the configured core repository. | [EmbeddingSupport.java](src/main/java/org/xvm/api/EmbeddingSupport.java) |
| Drive parsing, linking, resolution, validation and emission, or stop at the requested analysis goal. | [ModuleCompiler.java](src/main/java/org/xvm/api/ModuleCompiler.java), [tool/Compiler.java](src/main/java/org/xvm/tool/Compiler.java), [compiler/Compiler.java](src/main/java/org/xvm/compiler/Compiler.java) |
| Convert compiler objects and source positions to independently owned semantic data. | [SemanticModelBuilder.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/SemanticModelBuilder.kt), [SemanticModel.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/SemanticModel.kt), [PartialSemanticModel.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/PartialSemanticModel.kt) |

The compiler does not know a document's LSP version or decide whether a response is stale. The
adapter supplies cancellation and rejects superseded results. Compiler cancellation checkpoints
make that policy effective during compilation rather than only after it finishes.

## Source snapshots and compilation outcomes

### Configure compiler libraries without starting an interpreter

The language server calls `EmbeddingSupport.instance().configure(bundle.repository, null)` in
[XdkLibraries.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkLibraries.kt).
The singleton keeps one `ModuleCompiler` for that core repository and delegates compilation,
declaration analysis and incomplete-source analysis to it. Compiling does not start the interpreter.

If the host leaves the singleton unconfigured, it looks for libraries in `XDK_HOME/lib` and
`XDK_HOME/javatools`. The compiler needs the bootstrap turtle module (`mack.xtclang.org`) and
native bridge (`_native.xtclang.org`) before it can analyze the user's source.

To compile against another set of libraries, use `new ModuleCompiler(coreRepository)` or
`ModuleCompiler.forModulePath(path, errs)`. The latter searches directories and `.xtc` files in the
order supplied, and reports a module file that it cannot read to `errs`. Neither changes the singleton's configuration.

### Sharing repositories across compilations

All `ModuleCompiler` instances using the **same core repository object** share a lock, including
the compiler used by `EmbeddingSupport`. They compile one at a time. For `compile(File, ...)`,
the lock also covers storing the module in the output repository.

Compilations over independent repositories can run concurrently. Distinct core repository objects
have separate locks even if they share loaded modules. For example, if two `LinkedRepository`
instances wrap one `DirRepository`, use one shared wrapper as the core repository or serialize
those compilations in the host.

The lock covers only the core repository. The host must also serialize compilations over
different core repositories that share an input or output repository, or that use one
compilation's core repository as another's input or output.

The lock does not cover inspection of a returned AST or constant pool. The host must prevent
that inspection from overlapping another compilation over the same repository. The LSP adapter
uses one worker for both compilation and inspection, then hands detached data to request threads.

### Reuse normal module assembly with host-provided inputs

[ModuleInfo.java](src/main/java/org/xvm/tool/ModuleInfo.java) still implements module discovery,
member/package assembly and resource association. Its host hooks let the adapter replace the
inputs to that machinery:

- `readSource(File)` supplies the captured characters for a source file.
- `sourceEntries(File)` supplies a directory's captured source membership, including added or
  removed members, instead of rediscovering membership during the attempt.
- The protected `(File sourceFile, String moduleName)` constructor establishes a source identity
  without requiring the source root to exist on disk. Subclasses provide the corresponding source
  tree and resource behavior.
- `getSourceTree(errors, parser)` allows a selected member to use cursor-aware parsing while the
  other members use ordinary parsing and the same assembly path.
- `getParsedSources()` exposes the available per-source trees, including syntax retained when an
  error prevents construction of a usable assembled root.

The LSP implementation overrides these hooks in `XdkSources`. Open buffers take precedence over
disk text. Source URIs, source membership and captured resource inputs belong to the same analysis
request. Refactoring proofs can replay captured inputs with proposed text or path changes without
first writing those changes to the user's files.

**Use a fresh `ModuleInfo` for each attempt.** It caches assembled compiler trees. The adapter
therefore retains immutable input values and creates a fresh `XdkSources` when replaying them,
rather than treating a previously parsed `ModuleInfo` as a reusable immutable snapshot.

### Return progress without calling failure success

The `compileModule(Source, ...)` and `compileModule(ModuleInfo, ...)` overloads return
`EmbeddingSupport.Compilation`. Its fields have deliberately different meanings:

| Result member | What the host can rely on |
| --- | --- |
| `module()` / `succeeded()` | Only a successful attempt returns a module. If the final cancellation check stops the attempt after emission, `module()` is null and `succeeded()` is false. |
| `file()` / `pool()` | Registration got far enough to construct a file structure and its constant pool. Their existence alone does not establish successful validation. |
| `ast()` / `parsed()` | The assembled source root is available after loading/parsing succeeded. Semantic validation may still have failed. |
| `sourceTrees()` | Available per-source syntax, including recovered trees when parsing failed. Positions belong to each tree's own `Source`; recovered trees may not yet have parent links. |
| Binding maps | Facts established by the relevant successful validations and retained by the collector. Their presence does not turn the whole compilation into a successful one. |

`ModuleCompiler` creates a fresh embedded compiler for each attempt and drives the normal tool
compiler pipeline. The result retains the syntax, structures and binding facts available when
the attempt failed or was canceled. Expected compiler aborts remain distinct from unexpected
exceptions and assertions, which are reported as internal failures even if an earlier source
diagnostic exists.

Both `ModuleCompiler` and `EmbeddingSupport` provide `compile(String, ...)` to callers that need
only the module or null. `ModuleCompiler.compile(File, ...)` returns a boolean and stores the
module only on success when an output repository is supplied. Use the `compileModule` method if you
need to be able to inspect intermediate state.

For example, with `embedding` already configured and `dependencies` supplied by the host:

```java
var reports = new ErrorList();
var obsolete = new AtomicBoolean();
var errors = ErrorListener.cancellable(reports, obsolete::get);
var result = embedding.compileModule(new Source(text, documentName), dependencies, errors);

if (result.succeeded()) {
    ModuleStructure module = result.module();
    // The executable result is available.
}
if (result.pool() != null) {
    try (var scope = ConstantPool.withPool(result.pool())) {
        // Inspect available compiler facts and copy the values needed by the host.
        // This is still the compiler worker, not an arbitrary LSP request thread.
    }
}
// The host still checks its input revision before publishing reports or copied facts.
```

The host can set `obsolete` from its request lifecycle. Cancellation need not produce a source
error, so the absence of diagnostics is not a substitute for checking whether an attempt is current.

## Diagnostics, cancellation and reporting scopes

### Why the old reporting model had to change

The old error-listener API did not provide a reliable contract for embedding the compiler.
Accepting a listener at the entry point was not enough: deeper calls could substitute `BLACKHOLE`,
accept null as an implicit request to discard reports, or find a different listener through a
shared structure. The caller could receive only part of an attempt's diagnostics without knowing
anything had been lost. Suppression, ownership and stopping policy were spread across unrelated
call sites, so adding a callback at the outer API could not repair what happened underneath it.

This caused observable failures. The default branch for a host listener imposed a one-error
budget the host had never requested: the lexer stopped at the first recoverable error and never
reported the next one. A previously created branch could also ignore its parent's later abort
request. The [listener regression tests](#listener-regression-tests) reproduce both failures.

Reporting also had inconsistent control-flow effects. `log` returned an abort decision, but the
fallback `RuntimeErrorListener` instead threw an exception for ERROR and FATAL. Selecting a
diagnostic destination could therefore change how the operation failed. An editor must be able to
collect an ordinary source error as data, distinguish it from an internal compiler failure, and
let the compiler stop at an appropriate checkpoint. The destination receiving a report should not
introduce a different failure path merely because that report has a particular severity.

### Changes and enhancements

* **Separate reporting from stopping.** `log(ErrorInfo)` delivers a diagnostic;
  `isAbortDesired()` answers whether work should stop. The lexer and parser retain explicit stop
  checkpoints, and forwarding listeners preserve the owner's policy.
* **Make host callbacks usable by the compiler.** `collecting` forwards structured diagnostics
  while remembering severity and error codes. A bare callback receives reports but does not
  implement those state queries automatically.
* **Make branching consistent.** A host's default branch buffers without an arbitrary one-error
  limit. `ErrorList` branches retain their configured budget, and both observe their parent's
  current abort request.
* **Make suppression explicit.** Named reasons distinguish probes, cascade suppression and
  intentional discards. A derived silence discards messages while retaining the owner's stop
  policy.
* **Require a reporting destination at active compilation boundaries.** An omitted listener is
  rejected before compilation starts; intentional silence is supplied as an explicit listener.
* **Keep ownership stable.** Constructor-owned listeners remain attached to their operation.
  Temporary suppression derives a local listener instead of overwriting the original destination.
* **Preserve diagnostic structure.** `Site` describes source spans, structures or unpositioned
  reports. Severity helpers take message arguments as trailing varargs; `tee` forwards reports to
  two destinations while combining their state.

### Removed behavior and its replacement

* **The boolean return from `log`** is replaced by a reporting call followed by an explicit policy
  query where the caller needs to stop. There is one continuation query for wrappers to preserve.
* **`BLACKHOLE` and `BlackholeErrorListener`** are replaced by named suppression factories, so
  each caller states its reason for silence and whether a parent's abort policy must survive.
* **Null-to-discard fallback at compilation boundaries** is replaced by a required listener.
  Passing `silent(DISCARD)` still supports a caller that deliberately wants no reports; accidentally
  omitting the destination no longer looks like a successful choice of silence.
* **The silent default in `ResolutionCollector.getErrorListener()`** is removed. Implementations
  must provide their destination, and `SimpleCollector` retains the listener it was given.
* **Reassigning a TypeInfo build's listener to `BLACKHOLE`** is replaced by local cascade
  suppression. The original listener continues to identify the operation and its stop policy.
* **Severity-triggered exceptions in the fallback runtime listener** are replaced by recorded
  abort state. The compiler or runtime caller decides how to end its operation. This does not
  remove the command-line launcher's deliberate fatal-error and exit handling.
* **The listener parameter on `Expression.testFitAsType`** is removed because that operation is
  a probe. Its staging and fit checks use explicit probe silence; selected validation can still
  retain and merge its diagnostics.

The legacy positional reporting overloads remain available after recompilation, but are
deprecated in favor of `Site` and trailing arguments. Their source re-anchoring behavior is tested.

### Why explicit probes and a final propagated listener

A probe asks a question whose answer can legitimately be “no.” For example, overload resolution
can test whether a written argument fits an `Int` parameter, reject that candidate and then
select a `String` overload. Reporting the rejected fit as a source error would diagnose a valid
program. Completion performs similar trials on proposed arguments. Silent probing is therefore
necessary; the redesign makes its policy explicit instead of removing it.

The old representations combined several different decisions:

| Previous pattern | What a reviewer or embedding host could not determine reliably | Explicit replacement |
| --- | --- | --- |
| Pass `null` and let a deeper helper choose a sink. | Was silence deliberate, was the caller missing a listener, and which helpers would discard, substitute or dereference it? | Require a listener at the active boundary; pass an explicit silence when that is the intended policy. |
| Pass `BLACKHOLE` for every kind of suppression. | Was this an alternative fit, a cascade after an existing error, or a deliberately unused destination? Should the current attempt's abort request still apply? | Name the suppression reason and choose standalone silence versus a wrapper derived from the current owner. |
| Reassign the operation's listener to a discard sink. | Which later validations or callbacks still reach the original owner, and can they still see cancellation or its error budget? | Keep the owner stable and derive a local listener for only the affected calls. |
| Store a listener on a shared structure and find it implicitly. | Which request owns a later cached lookup, particularly after the structure outlives the request? | Pass the current attempt's listener through compiler operations; retain diagnostics as replayable data rather than retaining their previous destination. |

The operation-owned references in `Compiler`, `StageMgr`, `Launcher` and resolution collectors
are final where their lifetime has one owner. This prevents accidental reassignment to a sink or
another request's destination. The compiler passes that owner, or a deliberately derived child,
through the calls that perform the work. It is one **logical reporting owner**, not a requirement
that every nested operation receive the exact same listener object.

A branch, tee, cancellation wrapper or derived silence can legitimately be a different object.
What matters is preserving the required relationship to the owner. Diagnostic retention and
error counters can change while the reference remains final. Final references do not make the
listener, parser or compiler thread-safe, nor do they make an AST immutable.

In particular, suppressing a message and suppressing a stop request are different decisions:

| Operation | Appropriate listener | Reports and stopping |
| --- | --- | --- |
| Validate the selected source construct. | The operation's listener. | Real diagnostics reach their owner; its state and stop policy remain available. |
| Ask an alternative-fit question within an active attempt. | `errors.silence(PROBE)`. | Trial messages are discarded, but the current parent abort/cancellation request remains visible. |
| Perform a deliberately independent silent query with no parent policy. | `silent(PROBE)`. | No reports, retained errors or abort request; this is the standalone behavior formerly supplied by a blackhole. |
| Try work whose diagnostics may be needed if it is accepted. | `errors.branch(node)`. | Reports are buffered; merge accepted reports once. The branch also observes parent abort and its own configured policy. |
| Suppress follow-on errors from already incomplete information. | `errors.silence(CASCADE)`. | Avoids flooding the owner with consequences while retaining its stop request. |

This distinction is why replacing every old `BLACKHOLE` with the real reporting listener would
also be wrong: rejected alternatives would become user errors. Conversely, replacing everything
with standalone `silent(PROBE)` would not preserve host cancellation. Existing standalone probe
sites remain standalone where that is their deliberate contract; they do not acquire cancellation
propagation merely because the factory has a clearer name. Work that must observe the active
attempt's policy needs a derived listener and a checkpoint that queries it.

For instance, related trials within one operation can share a derived probe:

```java
final ErrorListener probe = errors.silence(ErrorListener.Silence.PROBE);
var firstFit = first.testFit(context, candidateType, false, probe);
var secondFit = second.testFit(context, candidateType, false, probe);
// The fit results answer the trial questions; selected validation still receives errors.
```

The wrapper reads the parent's current abort state; it does not snapshot that state when created.
Creating it before two branches therefore does not lose a later cancellation request. It must
still belong to that operation, not be cached globally or reused for a different compilation.
The standalone `silent(PROBE)` factory already returns a shared stateless sink, so repeated calls
do not allocate a fresh listener. A local variable is useful when it makes a group of trials
clearer, not as a required allocation optimization. Buffers and branches are different: they
retain diagnostics and must not be shared between unrelated trials just to shorten the code.

`PROBE`, `CASCADE` and `DISCARD` are explanatory reasons, not levels or compiler modes. Changing
the enum value does not change how messages are discarded. The substantive improvement is explicit
ownership, appropriate retention and stop propagation. Keeping a deprecated `BLACKHOLE` alias was
technically possible; removing it forces old call sites to be reviewed instead of silently keeping
an unexplained policy. A caller that deliberately wants the old independent discard behavior can
still choose it explicitly.

Non-null active listeners also eliminate two meanings for the same value: an intentionally silent
operation and an accidentally omitted destination. Boundary checks reject the latter early;
annotations describe that contract to Java/Kotlin callers and IDEs. This does not forbid meaningful
absence elsewhere, such as an inactive resolver having no current reporting scope.

Some temporary destination changes remain necessary for parser speculation and parameterless
resolution callbacks. They are enclosed in `Reporting.Scope`, with restoration on nested, normal
and exceptional exits, rather than arbitrary reassignment of the operation's owner. The scoped
mechanism below is the deliberate exception to permanent ownership, not a return to ambient
listener swapping.

### Why this is a prerequisite for the compiler-backed LSP

Reliable diagnostic ownership and abort propagation are required for the compiler-backed LSP.
The adapter must associate reports with the requested compilation, reject unusable semantic
results, and stop obsolete work at compiler checkpoints. It cannot reconstruct diagnostics that
the compiler discarded or obtain errors from work that an unintended one-error budget prevented.
Leaving those failures in place blocks a reliable compiler-backed adapter, regardless of how much
code is added around the public entry point. These changes establish the reporting foundation;
the result, source-snapshot and cached-diagnostic APIs described in this guide complete the
host-facing path.

### Compatibility with ordinary compilation

Normal command-line compilation continues to use the existing compiler pipeline, console and
exit policy. Users do not need new flags or changes to their Ecstasy source. The CLI supplies an
explicit discard listener only for its external delegate; its console still reports diagnostics.
`ErrorList` retains its configured serious-error budget, fatal reports still request an abort,
and the lexer/parser still stop when the applicable policy requires it. The changes repair
diagnostic delivery and listener ownership without introducing an IDE dependency into the compiler.

The [listener regression tests](#listener-regression-tests) cover reporting, aborts, boundary
validation and launcher behavior directly.

**The Java embedding API changes incompatibly.** Existing Java callers and listener
implementations must migrate and recompile: changed return types, removed symbols, rejected nulls
and the runtime listener's new exception behavior rule out source or binary compatibility, even
for a Java consumer that is not a language server. The migration steps below list the changes so
ordinary consumers can keep their intended behavior.

### Code tour and practical usage

#### 1. Give each compilation its own diagnostic owner

Start at [ModuleCompiler](src/main/java/org/xvm/api/ModuleCompiler.java) or
[EmbeddingSupport](src/main/java/org/xvm/api/EmbeddingSupport.java). Supply the attempt's listener
at the entry point and keep it available until the result and diagnostics have been consumed.
For example, with a configured core repository and source text:

```java
final var errors = new ErrorList(100);
var compiler = new ModuleCompiler(coreRepository);
var module = compiler.compile(sourceText, null, errors);
var diagnostics = List.copyOf(errors.getErrors());

if (module == null || errors.hasSeriousErrors()) {
    // Publish the diagnostics and do not treat this as a successful compilation.
    return;
}
// The caller can now use the successfully compiled module.
```

The null argument here is the optional dependency repository, not the listener. The required
listener also reaches launcher construction and dispatch, the compiler, lexer/parser,
[StageMgr](src/main/java/org/xvm/compiler/ast/StageMgr.java), anonymous-class construction and
[Component.SimpleCollector](src/main/java/org/xvm/asm/Component.java).
[ResolutionCollector](src/main/java/org/xvm/asm/ComponentResolver.java) implementations must
return their selected destination. AST reporting and validation helpers reject a missing
listener.

Use a fresh collector for an independent attempt. An `ErrorList` is mutable; even `clear()` keeps
its previously seen diagnostic UIDs. A new operation should not inherit that deduplication history.
Serialize callbacks to the same listener. Independent attempts can use separate listeners
concurrently, subject to the [repository sharing rules](#sharing-repositories-across-compilations).

#### 2. Report data, then make the control-flow decision

[ErrorListener](src/main/java/org/xvm/asm/ErrorListener.java) remains the central interface.
Its nested `ErrorInfo` carries severity, code, message arguments and location. `Site.In`, `Site.At`
and `Site.None` describe the location independently of the message:

```java
errors.error(code, ErrorListener.in(source, start, end), arguments);
if (errors.isAbortDesired()) {
    return;
}
```

Use `in(source, start, end)` for source text, `at(structure)` for an assembled structure, and
`NOWHERE` for a report without either location. Source positions are the encoded values returned
by `Source.getPosition()`, not raw byte offsets or LSP positions. The `error`, `warn`, `info` and
`fatal` helpers select severity and delegate to `log`; they do not transfer control themselves.

`isAbortDesired()` and `hasSeriousErrors()` answer different questions. An operation can have
errors while remaining within its budget, and a host may request a stop without reporting an
error. Callers use the first query at stop checkpoints and the second when deciding whether a
result is usable. `hasError(code)` checks whether a particular diagnostic was recorded.

`RuntimeErrorListener` prints diagnostics and records an abort request for ERROR/FATAL
instead of throwing from `log`. Its abort flag remains set for that instance's
lifetime; the shared `RUNTIME` sink is not a fresh per-attempt collector. A reporting callback
can still throw its own exception, which forwarding helpers propagate. The redesign removes the
fallback sink's severity-driven exception policy, not Java exception handling in general.

#### 3. Choose retention, callback delivery or both

[ErrorList](src/main/java/org/xvm/asm/ErrorList.java) retains the first report for each diagnostic
UID in insertion order. ERROR/FATAL reports spend its count budget; warnings do not. Its
no-argument constructor uses the shared `ErrorListener.DEFAULT_MAX_ERRORS` (512), `FIRST_ERROR`
selects one, and `UNLIMITED` disables the count limit. A retained FATAL requests an abort with
any budget. Pass an explicit limit to `ErrorList(int)` when an operation needs a different policy.

When a host wants every report delivered to a callback, use:

```java
ErrorListener errors = ErrorListener.collecting(hostDiagnostics::add);
```

`collecting` forwards every report, including duplicates, and tracks severity and codes before
calling the consumer. It has no count budget and requests an abort on FATAL. A bare lambda
implements only `log` and inherits state queries that return false, so it is not a substitute
when the compiler relies on those queries.

`tee(first, second)` delivers to both destinations in order and observes either destination's
abort, serious-error and code state. This supports reporting to a host while recording diagnostics
for later replay. `ErrorList.logTo(destination)` replays retained reports without clearing them;
deduplication belongs to the destination. If the first destination throws, the second is not called.

#### 4. Buffer speculative diagnostics until a result is accepted

`branch(node)` creates an `ErrorList.BranchedErrorListener`. Pass it to speculative work and merge
it once if that work's diagnostics should be retained:

```java
var trial = errors.branch(node);
// Run the candidate validation with trial as its listener.
if (keepDiagnostics) {
    trial.merge();
}
```

Unmerged diagnostics remain local to the branch. A default host branch has an unlimited count
budget, while an `ErrorList` branch copies its parent's configured limit. Both observe the
parent's current abort request, and a local FATAL still stops the branch. A node-associated
branch re-anchors structure reports to that node's source span; explicit source spans remain intact.

Merging an unbranched listener returns that listener. Merging a branch forwards its reports and
returns the parent without clearing the buffer. Do not repeatedly merge an accepted branch:
an `ErrorList` parent can deduplicate replay, but an arbitrary callback need not.

#### 5. Suppress reports without losing the operation's owner

`Silence` and `SilentErrorListener`, nested in `ErrorListener`, make suppression explicit.
`PROBE`, `CASCADE` and `DISCARD` are **reasons, not severity levels**. They have identical discard
behavior; compiler algorithms must not depend on which name is selected.

| Reason | Use it when |
|---|---|
| `PROBE` | Testing an alternative, such as whether an expression fits a candidate type. Failure is the answer to that query, not necessarily a problem in the selected program. |
| `CASCADE` | Examining already incomplete information whose follow-on errors would obscure the original failure. |
| `DISCARD` | Deliberately ignoring this destination, such as the CLI's external delegate when its console already reports diagnostics. |

The important behavioral distinction is between a standalone sink and a derived silence:

```java
// No parent listener or stop policy: an independent, deliberately silent probe.
ErrorListener independent = ErrorListener.silent(ErrorListener.Silence.PROBE);

// Suppress follow-on reports but continue to honor this operation's abort request.
ErrorListener quiet = errors.silence(ErrorListener.Silence.CASCADE);
```

`independent` never requests an abort. `quiet.isAbortDesired()` observes `errors`, even when
no diagnostic caused that stop request. Neither retains discarded messages; use a branch when
diagnostics might later be needed. `suppressed()` exposes a derived silence's parent, not a buffer
of hidden diagnostics. Re-silencing an existing silence returns the same instance and reason.

For a separately constructed standalone sink, `new SilentErrorListener(reason)` needs no
explicit null parent. The two-argument constructor retains an optional parent for callers that
need its stop policy. Required factory arguments and results use `@NotNull`; intentional absence
uses `@Nullable`, including `suppressed()` on a standalone sink. Public construction boundaries
still reject invalid null arguments immediately; annotations also expose the contract to IDEs
and Kotlin callers.

The names make intent searchable and reviewable. Callers that want exactly the old standalone
discard behavior use `silent(DISCARD)`.

Stable ownership is equally important. In
[TypeConstant](src/main/java/org/xvm/asm/constants/TypeConstant.java), `cascade(incomplete, errors)`
derives suppression at affected calls instead of assigning a sink to the `errors` parameter.
The original destination remains available throughout the build. Constructor-owned references,
such as those in `StageMgr`, `SimpleCollector` and `Launcher`, are final so they cannot drift to
another destination during the operation. Their listeners' counters can still change.

Non-null means that an active reporting boundary has an explicit owner or an explicit discard
policy. It does not mean that every listener field everywhere must be permanently non-null or
final: nested parser/resolver work needs temporary destinations and scoped restoration. That
ownership work is described separately below.

#### 6. Migrate Java callers and implementations

Recompile Java clients and listener implementations after applying these changes; Java cannot
keep compatibility overloads that differ only by the return type of `log`.

| Previous use | Replacement and consequence |
|---|---|
| `if (errors.log(...))` | Report first, then query `errors.isAbortDesired()` and perform the same return/throw at that checkpoint. Update custom implementations to `void log(ErrorInfo)`. |
| `BLACKHOLE` or `BlackholeErrorListener` | Choose a named standalone silence or derive one from the current owner when its abort policy must survive. |
| Null at a compilation/launcher boundary | Pass the operation's listener or explicit `silent(DISCARD)`. Missing listeners fail at the boundary. |
| A `ResolutionCollector` relying on the default sink | Implement `getErrorListener()` and retain the intended destination. |
| `testFitAsType(..., errors)` | Remove the listener argument; the operation owns its probe policy. |
| Depending on `RUNTIME.log` to throw on severity | Check `isAbortDesired()` and explicitly choose the operation's failure handling. |
| Legacy positional reporting overloads | They remain callable after recompilation but are deprecated; migrate to `Site` and trailing message arguments. |

### Give temporary reporting state a bounded lifetime

`Parser.attempt()` replaces `Parser.SafeLookAhead`: use `Attempt.keep()` in place of
`keepResults()`. A kept attempt merges its buffered diagnostics, including warnings; a discarded
attempt restores its tokens and recovery state. Nested attempts observe their parent's abort
request. This removes a public nested parser class, so its callers migrate and recompile too.

Parser and resolver destinations use `Reporting` scopes, closed in reverse order with
try-with-resources. `NameResolver.getErrorListener()` is null outside `resolve`; callbacks borrow
the caller's non-null listener only during that call. These scopes restore destinations on every
exit. They do not make a parser, resolver, AST or listener safe for concurrent use. Lexical
reports also follow the active attempt, preserving lexical rollback from the parser correction.
Module-name-only scans can supply an explicit discard listener when reports are unwanted.

Loop and try/finally label variables retain their context/listener as one immutable
`ValidationScope` value. Each statement restores its previous value on normal, early and
exceptional exits, and `Statement.validate` likewise restores its common validation context.
The temporary references stay on the AST because label-variable and jump callbacks need the
currently validating statement. No shared mutable holder is added to cloned AST nodes.
`EvalCompiler` and `ModuleInfo.Node` own final diagnostic buffers from construction onward.

The unit regressions cover nested reporting, failed host/resolver callbacks, token rollback,
abort propagation and exceptional statement exits without requiring installed modules. Compile
and run the `manualTests/src/main/x/loop.x` and `exceptions.x` exercises with the built
XDK to check lazy label variables and try/finally behavior through code generation and execution.
The separate Gradle compiler-consumer test supplies its compiled modules through dependencies.

### Replay diagnostics from cached type information

Structures do not discover the current listener through a mutable listener attached to a file
or constant pool. Explicit inspection supplies it, for example through
`TypeConstant.ensureTypeInfo(errors)` and `XvmStructure.log(errors, ...)`.

[TypeConstant.java](src/main/java/org/xvm/asm/constants/TypeConstant.java) retains diagnostics from
a successful TypeInfo build and replays them on later explicit lookups. This covers the case where
a silent probe populated a cache before the selected source use: the real consumer must still
receive the warning. An `ErrorList` deduplicates repeated reports; a raw callback can observe each
replay. Invalidation replaces the cached facts and their retained reports. The diagnostics are
recorded just after the TypeInfo is published, not with it: a thread that reads the TypeInfo in
that window replays the previous list.

The no-argument TypeInfo lookup remains an explicitly silent metadata query. Diagnostic-sensitive
code must choose the listener-taking operation. Some inspections build TypeInfo and can report new
diagnostics; they are compiler work, not harmless getters safe to invoke on any thread.

### Cancel obsolete work without manufacturing errors

`ErrorListener.cancellable` decorates the operation listener, preserving reporting, state,
branching and merging while polling the host predicate at abort checkpoints. A valid token stream
also polls; cancellation cannot depend on finding a source error. Module-member loading and phase
boundaries retain the same policy. This is cooperative cancellation, not arbitrary interruption:
the host must keep its predicate true once an attempt becomes obsolete. Other attempts have
separate policies, and the adapter still checks input revisions before publishing their results.

## Preserving semantic facts from successful validation

### Keep binding facts and their writers together

`org.xvm.compiler.ast.bindings` groups `InvocationBinding`, `InitializerBinding`, `CursorBinding`,
`LambdaBindings` and `AnonymousClassBindings` alongside the `ast.partial` analysis package. These
classes describe established source associations or inspected cursor candidates; the ordinary AST
still owns validation and register allocation. The LSP consumes the resulting facts through the
embedding results and source-node accessors.

Lambda and anonymous-class bindings expose read-only accessors that return immutable collection
snapshots. Their nested `Collector` classes provide the compiler-facing recording operations and
retain the method/construction identity used to reject facts requested through a copied node.
Each writer stays with its existing validation context or construction. It does not introduce a
global cache, a second capture pass or a new lifecycle for the AST.

The [BindingAst](src/main/java/org/xvm/compiler/ast/BindingAst.java) bridge has one operation:
associate an existing lambda parameter register with its written declaration and return the name
token. That operation needs the AST's protected parameter lists and package-private binding setter.
Keeping it in `ast` preserves their visibility. The other binding classes use public source
accessors and require no additional AST bridge. The collector and bridge APIs are public for Java
cross-package access, but are internal compiler operations; embedding hosts read published facts.

### Names, declarations and source identity

The source AST carries locations that assembled components alone cannot provide. Tooling accessors
expose written declaration-name tokens, documentation, local registers, resolved name targets,
import aliases and qualified-name components. Relevant changes are in:

- [NameExpression](src/main/java/org/xvm/compiler/ast/NameExpression.java) and
  [NamedTypeExpression](src/main/java/org/xvm/compiler/ast/NamedTypeExpression.java): resolved
  targets and per-token type-name bindings.
- [ImportStatement](src/main/java/org/xvm/compiler/ast/ImportStatement.java): written alias and
  qualified-name tokens, plus the imported identity.
- [Parameter](src/main/java/org/xvm/compiler/ast/Parameter.java),
  [VariableDeclarationStatement](src/main/java/org/xvm/compiler/ast/VariableDeclarationStatement.java),
  [MethodDeclarationStatement](src/main/java/org/xvm/compiler/ast/MethodDeclarationStatement.java),
  [PropertyDeclarationStatement](src/main/java/org/xvm/compiler/ast/PropertyDeclarationStatement.java)
  and [TypeCompositionStatement](src/main/java/org/xvm/compiler/ast/TypeCompositionStatement.java):
  written names and the compiler identities associated with declarations.

The adapter can consequently distinguish two same-spelled names in different scopes, a reference
to an import alias from a reference to its target, and a written declaration from a generated one.
These identities support navigation, references, rename and theme-based semantic highlighting.

### Capture selected calls before rewrites obscure them

[InvocationBinding.java](src/main/java/org/xvm/compiler/ast/bindings/InvocationBinding.java) records
a selected method identity, its instantiated signature and the association between written argument
spans and visible parameter indices. Named-argument labels retain their written ranges. Synthetic
default arguments are not presented as arguments the user wrote. If a rewrite prevents a reliable
association, the collector omits that tooling fact rather than guessing or changing compilation.

Method calls, function-valued calls and constructor calls remain distinct. A function-valued
invocation can have a validated signature without having a statically selected runtime method;
`FunctionCall` records the former without inventing the latter. Constructors are keyed by their
`NewExpression` nodes and carry the same kind of argument provenance.

The collector belongs to the compilation attempt. It is passed through
[Compiler](src/main/java/org/xvm/compiler/Compiler.java),
[StageMgr](src/main/java/org/xvm/compiler/ast/StageMgr.java), method/root contexts, deferred bodies
and nested compilation. [InvocationExpression](src/main/java/org/xvm/compiler/ast/InvocationExpression.java)
and [NewExpression](src/main/java/org/xvm/compiler/ast/NewExpression.java) record facts when real
validation succeeds. Retried validation invalidates earlier entries. Publication retains only
eligible nodes surviving in the final tree, excluding discarded speculative clones, and clears
the collector's scratch state.

Maps use AST identity, not structural equality. Their collection wrappers are immutable, but the
AST nodes and constants remain owned by the compiler worker. Ordinary compiler constructors use
`Collector.NONE`; normal compilation does not need to retain optional tooling call maps.

This gives signature help and parameter hints the compiler's actual argument mapping. It also
lets rename and call hierarchy distinguish overloads, instead of treating all calls with the same
spelling as references to one declaration.

### Keep references that constant folding would discard

Successful constant-initializer compilation can discard the temporary method used to validate an
initializer. [InitializerBinding.java](src/main/java/org/xvm/compiler/ast/bindings/InitializerBinding.java)
captures source references, expression types and selected calls before that method disappears,
and anchors them to the surviving source property.

For example, if an initializer refers to another constant, replacing the initializer with its
computed value must not erase the original occurrence from references or rename. The retained
record stores source spans and compiler constants, not the temporary clone nodes, contexts,
registers or mutable tokens. The adapter then copies the needed identities into its detached model.

### Relate generated implementation details to written source

[LambdaBindings.java](src/main/java/org/xvm/compiler/ast/bindings/LambdaBindings.java) distinguishes written
lambda parameters from synthetic capture parameters and maps capture registers back to their
source registers. [AnonymousClassBindings.java](src/main/java/org/xvm/compiler/ast/bindings/AnonymousClassBindings.java)
provides the corresponding origin information for anonymous-class captures. A captured local
must still rename as the same source variable even when generated methods or properties access it.

For implementation and super navigation,
[MethodInfo.getSuperMethod](src/main/java/org/xvm/asm/constants/MethodInfo.java) exposes a written
super-dispatch target when one exists, without generating forwarding code.
[MethodBody.getIntoMethodInfo](src/main/java/org/xvm/asm/constants/MethodBody.java) exposes an
existing mixin constraint chain. Field, native and synthetic implementation details are not
misrepresented as source methods. The adapter's
[CompilerMethodRelations.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerMethodRelations.kt)
and [CompilerPropertyRelations.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerPropertyRelations.kt)
turn that metadata into navigation facts.

## Declaration analysis and unfinished source

These are separate operations with narrower guarantees than successful compilation:

| Operation | Work performed | Result guarantee |
| --- | --- | --- |
| `compileModule` | Ordinary parse, registration, linking/resolution, validation and emission. | Successful module only when compilation succeeds; available partial progress otherwise. |
| `analyzeDeclarations` | Ordinary parsing and declaration resolution, stopping before body validation/emission. | `Optional<DeclarationAnalysis>` containing a resolved declaration graph; no executable artifact. Syntax, linkage, declaration failure or cancellation prevents a successful result. |
| `analyzeIncomplete` | Explicitly selected partial parsing plus ordinary compiler inspection of supported intact syntax. | `PartialAnalysis` with available syntax and proved cursor facts; never a promise of an executable module or a selected incomplete call. |

### Recover syntax without validating damaged code as if it were complete

[Parser.java](src/main/java/org/xvm/compiler/Parser.java) can retain useful syntax after errors by
recovering at statement/declaration boundaries. The host still sees those errors. An ordinary
`compileModule` attempt does not proceed to semantic compilation merely because a recovered tree
exists. This preserves structural information for diagnostics and outlines without making an
invalid program valid.

Cursor-aware parsing is enabled explicitly with `Parser.forPartialAnalysis`, through
`EmbeddingSupport.analyzeIncomplete`. It retains the original source text and positions, including
declarations after the cursor. It does not truncate the document and rebase later locations, nor
does it replace every syntax error with invented valid code.

The overload without an explicit cursor is deliberately narrow. It analyzes the intact prefix of one
trailing incomplete expression statement at the end of a single source module, a member-access dot
or an unfinished call, with complete declarations, statements and arguments before it. Other syntax
errors prevent semantic analysis; returns, assignments, incomplete nested arguments and module
member files are outside its contract; and complete input has no incomplete site and is not
compiled. Parsing reports to the host as it goes and respects its budget and cancellation. Only the
recognized EOF boundary may enter compiler passes: the incomplete statement validates its intact
children in the real method context, then fails validation before method emission, and its
repeated EOF diagnostic stops the compiler internally without reaching the host twice. Other
diagnostics and unexpected failures stay visible.

The explicit-cursor overloads support a broader set of editing contexts, including one selected
member file in a module snapshot. They must receive a position produced by `Source.getPosition()`
for the exact source being analyzed; the source text is unchanged, and later declarations keep
their positions.

### Retain a bounded incomplete site and inspect its real context

The explicit-cursor path supports the following groups, whose boundaries the paragraphs after the
table detail:

| Editing context | Retained information |
| --- | --- |
| A member-access suffix, bare-name prefix or empty statement boundary. | Written prefix, receiver where available, visible variables/types and enclosing-instance access. |
| An unfinished call, including named and nested arguments. | Written argument positions and labels, candidate signatures, argument mappings and candidate value insertions. Assignment, initializer, return and compound-expression contexts remain attached to their real enclosing syntax. |
| Construction, including inner/virtual/annotated types. | Ordinary type preparation and constructor fitting, including available generic inference. Anonymous construction prepares the declaration and fits constructors without emitting forwarding constructors or running capture analysis. |
| A single-dimensional array size slot. | Fitting against the fixed-size constructor's size parameter. A following supplier is parsed for recovery but is not proved by this prefix analysis; multidimensional construction is unsupported. |
| Missing delimiters or a terminator around a supported site. | Bounded missing parentheses, brackets, angle/group closers and, at an EOF cursor, block braces. No invented operand, declaration name/type or literal contents. |
| Unfinished member/return/parameter types and declaration headers. | Visible types, qualified-name components and written formals with their shadowing constraints. Unfinished methods/properties do not register completed declarations or invented parameters. A root module header registers only its written namespace/core import. |

**Expression contexts.** Standalone statements, assignment and initializer values, single return
values, and nested call arguments, including named arguments and existing closing parentheses.
Member tokens keep their completion prefix. A cursor before a call's closing parenthesis inspects
its receiver and written arguments even when the selected syntax is complete; the selected member
or call itself is not validated. Bare-name prefixes and empty statement boundaries expose the
visible scope, and a named argument awaiting its value keeps its label. Candidate signatures infer
types from the written arguments. Compound and conditional values, and arguments after the cursor,
keep their real contexts.

**Recovery.** Missing call, group and tuple parentheses and missing index, list and map brackets are
retained at statement or outer-delimiter boundaries. Declaration values can retain missing
terminators, parameter defaults a missing closing parenthesis before a body, and a cursor at EOF
missing block braces. Recovery doesn't invent operands, declaration names or types, or literal
contents, and doesn't repair unrelated errors.

**Construction.** Construction reuses the ordinary receiver and type preparation, including virtual,
inner and annotated types, required-type and argument-derived class inference, and parenthesized
array initializers. Anonymous construction prepares the retained declaration and fits its own or
its superclass's constructors without emitting forwarding constructors or running capture analysis.
Single-dimensional array brackets fit the fixed-size constructor's size parameter, including an
empty or final-name slot and a missing closing bracket. A following supplier is parsed for
recovery but isn't part of the prefix proof, and multidimensional construction is unsupported.

**Declarations.** Member, return and method-parameter type prefixes resolve through the enclosing
compiler scope. Flat qualified names resolve their qualifier and visible nested types, replacing
only the final written identifier, and unqualified empty parameter slots are supported. An
unfinished header keeps its written name and range but registers no method, property component or
parameters. Written leaf names inside parameterized and compound types take part, including bounded
missing angle and group closers; these are visible-type suggestions, not proof of generic
constraints. Empty type and qualified slots, selected qualifier tokens, parameterized qualifiers,
generic base names, and function and sequence types are supported.

**Headers.** Generic-method, multiple-return and type-composition headers query their enclosing
scope. Unregistered formals hide outer names without acquiring invented identities. A root module
header registers only its written namespace and core import; its incomplete body and compositions
can't emit or contribute facts. Other syntax errors prevent semantic analysis, cursors outside the
supported boundaries yield no site, and partial facts never promise executable output.

The embedding implementation requires one selected innermost incomplete site and rejects semantic
analysis if other serious syntax errors remain outside its recognized boundary. Recognized boundary
diagnostics still reach the host. Repeated delivery of the same boundary report is deduplicated;
other errors and unexpected failures remain visible.

The incomplete node inspects intact children in the actual compiler context and prevents the
incomplete operation from becoming an emitted method. A non-null pool only means semantic work
started. Child types are usable only when the child validated successfully with a fitting result;
placeholder types left by failed validation are not semantic proof.

### Export scope and candidate facts while the context exists

[CursorBinding.java](src/main/java/org/xvm/compiler/ast/bindings/CursorBinding.java) captures
narrowed local types and readability, the enclosing receiver, visible type names, method/function
candidates, written argument mappings and compiler-fitted insertion proposals. Written formals can
hide outer names without being assigned fictitious completed declaration identities.

`callsInspected` distinguishes **no fitting candidates** from **the call was not inspected**.
That prevents an empty list from being interpreted as evidence that no overload is legal when
fitting never ran. A candidate whose written arguments fit is still a candidate: missing arguments
cannot establish that the complete operation will validate or select that method.

Candidate fitting uses ordinary compiler operations on disposable syntax. Variable/property reads,
literals, enclosing-instance expressions and supported source templates are checked in context;
they are not accepted solely by comparing type names in the LSP server. The adapter consumes the
copied results through [XdkCursorQueries.kt](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkCursorQueries.kt)
and its completion/signature-help code.

## AST traversal, copying and the partial-analysis package

### Give a source-tree copy a precise contract

[AstNode.copyTree](src/main/java/org/xvm/compiler/ast/AstNode.java) names the operation that
`clone()` leaves implicit. It preserves the concrete node type, source positions and
compilation stage, recursively copies registered syntax children, and parents copied children
to their copied owners. Copying does not reparent the original tree. The copy's root initially
retains its original parent until the caller adopts it elsewhere.

This is **not a fresh parse or a deep copy of the compiler**. The default implementation still
starts with shallow cloning and reflectively copies registered child fields. Non-child bindings
and transient fields can remain shared unless an override handles them. A validated clone must not
be treated as an independent unvalidated program.

`Expression`, `Statement`, `TypeExpression` and specialized nodes use covariant `copyTree` return
types, so callers do not need to cast a copied expression back from `AstNode`. Constructor-based
partial-node copies adopt their children explicitly and preserve root metadata with
`copyTreeMetadataTo`. Legacy `clone()` delegates to the same implementation, avoiding two competing
copy contracts.

The related `childNodes()` API starts a fresh traversal for each iterator. `children()` retains
its existing one-shot mutable traversal semantics for compiler passes. Neither is a synchronized
snapshot; callers must own the tree and copy a list if they need a stable collection.

### Keep partial-analysis policy out of ordinary node implementations

The incomplete syntax and fitting helpers live under
[`org.xvm.compiler.ast.partial`](src/main/java/org/xvm/compiler/ast/partial):

| Classes | Responsibility |
| --- | --- |
| `IncompleteStatement`, `IncompleteExpression` | Retain a selected unfinished operation and its intact children in statement/expression contexts. |
| `IncompleteLocalDeclaration`, `IncompleteDeclarationStatement`, `IncompleteTypeCompositionStatement` | Preserve written declaration/header syntax without inventing successfully registered declarations. |
| `PartialSyntax` | Inspect retained sites and deferred anonymous source bodies without changing child ownership. |
| `PartialQueries`, `CursorScope` | Coordinate cursor inspection and capture the visible lexical scope. |
| `PartialCallResolver`, `PartialConstructionResolver` | Fit call/constructor candidates with the ordinary compiler's rules. |
| `PartialArgument`, `ProposedLiteralToken` | Build disposable proposed arguments and retain appropriate source anchoring for trials. |

Java subpackages do not share package-private access. The single documented
[PartialAst.java](src/main/java/org/xvm/compiler/ast/PartialAst.java) bridge exposes the ordinary
parenting, validation, type inspection, scope and fitting operations needed by these helpers.
Existing AST operations keep their protected/package-private visibility. The five coordinating
helpers (`PartialQueries`, `CursorScope`, `PartialCallResolver`, `PartialConstructionResolver` and
`PartialArgument`) remain package private.

The bridge is public for Java package access, **not a supported embedding facade**. Its arguments
are live compiler nodes and contexts. Hosts use `EmbeddingSupport` results; the bridge neither
installs proposals in the source tree nor implements an alternative type checker. Parser hooks
and a few ordinary-node hooks remain necessary because only those components know the syntactic
or validation context in which the incomplete site occurs.

## Constant pools, caches and dependency inputs

### Make the working context explicit

[ConstantPool.withPool](src/main/java/org/xvm/asm/ConstantPool.java) scopes the working pool and
restores its predecessor on close. A constant's owning pool is not automatically the working pool:
cross-pool resolution can deliberately register or resolve into another pool. Inspection after
compilation therefore establishes the appropriate scope explicitly. Scopes are opened and closed
on the same thread; asynchronous work must establish its own context.

The adapter serializes access to compiler state and shared repositories. Its detached models do
not contain compiler objects; snapshot-local symbol/type identities are separate from live
registers and constants. Some worker-only projections deliberately build TypeInfo using the
attempt's listener, while ordinary snapshot extraction avoids resuming validation. Those two
operations have different cost and reporting contracts.

`EmbeddingSupport.footprint(compilation)` inspects the supplied attempt's pool without starting an
interpreter. A host reads a compilation's pool, successful or not, through `Compilation.pool()`;
the runtime's own pool is not part of the embedding API. `footprint()` without a compilation
measures the repository and heap between compiles, also without starting the runtime. The heap
count is JVM-wide used heap, not a measurement of memory owned exclusively by that compilation.

The supporting [TransientThreadLocal](../javatools_utils/src/main/java/org/xvm/util/TransientThreadLocal.java)
correction treats null as absence instead of storing a null-valued entry that still retains its
key in the per-thread map. Setting or computing null removes the entry. This matters for repeated
compiler use, including deferred TypeInfo state; it makes no claim of compiler thread safety.

### Preserve tolerant repositories and validate explicit dependency inputs

[FileRepository](src/main/java/org/xvm/asm/FileRepository.java) and
[DirRepository](src/main/java/org/xvm/asm/DirRepository.java) retain their best-effort behavior:
an unreadable candidate is unavailable, and another candidate or repository may still satisfy
the request. A damaged unrelated file does not prove why a requested module is absent.

Repositories report a file that they cannot read to their `ErrorListener`, as a warning. For explicit dependency inputs,
the LSP validates owned bytes through `FileStructure` before accepting them into
[XdkDependency](../lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkDependency.kt). It can
then retain immutable bytes and reopen compiler-owned structures for an attempt. This keeps useful
dependency diagnostics separate from tolerant repository scans and avoids sharing a mutable
`FileStructure` across requests. Compiler queue/progress presentation belongs to the adapter.

## Contracts carried through ordinary AST and runtime code

Several contracts must be carried through existing compiler operations rather than implemented only
at an entry point:

| Change group | Why existing files participate |
| --- | --- |
| Listener migration across expressions, constants, structures and tools. | Every reporting/probing call must select an owner or an explicit silence and preserve the appropriate abort policy. Most such edits do not change an expression's language semantics. |
| Collector propagation through stages, root contexts, method bodies and nested construction. | The same attempt must see successful bindings established inside deferred or nested validation. An outer wrapper cannot reconstruct these decisions afterward. |
| Name/source accessors and capture provenance. | The relevant written token or resolved register is owned by the node that parsed or validated it. Exposing that fact avoids re-resolving the name in the adapter. |
| Copy and child-traversal overrides. | Each node must honor syntax-child ownership; specialized state cannot be made safe by changing only the base class. |
| Partial-syntax hooks in expressions and declarations. | The parser and enclosing node must retain the unfinished site in its real context while preventing normal emission of the unfinished operation. |
| Tool/runtime embedding call sites. | `Launcher`, tool drivers, `InterpreterControl`, `EvalCompiler`, `xRTCompiler` and `xRTType` must use the revised reporting/API contracts too. They do not gain an LSP dependency. |

Two compiler correctness rules apply to ordinary compilation and tooling probes alike:

- Bound callable references must retain their callable type, including generic method references.
  Function fitting must not return a usable type after an argument-count or argument-type failure
  merely because the required return types match. The
  [function-typing regressions](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/CompilerFunctionTypingTest.kt)
  check the fitting contract, rejected calls, and successful execution after serialization.
- A constant Boolean result does not imply that evaluating its operands has no effects.
  `probe() && False` must still evaluate `probe()` once, as must `probe() || True`. The
  [conditional-effects regression](../manualTests/src/main/x/conditionalEffects.x) checks
  assignment, conditional, negated and argument contexts as well as the corresponding nonconstant
  cases.

Emitted programs and tooling probes must use one consistent set of rules. These are not alternate
semantics enabled by an editor flag.

## Compatibility and limits

- **Ordinary Ecstasy compilation uses the same pipeline and validation rules.** Optional binding
  collectors default to `NONE` in ordinary compiler construction. Cursor analysis is explicitly
  requested; recovered syntax does not authorize emission of an invalid program.
- **The Java embedding API is intentionally not source or binary compatible.** Listener
  signatures changed, `BLACKHOLE` and `SafeLookAhead` are removed, listeners are required and the
  fallback runtime listener does not throw. Existing Java consumers must migrate and recompile;
  see the [migration guide](#6-migrate-java-callers-and-implementations).
- **Partial facts have narrower guarantees than complete results.** An available syntax tree,
  resolved declaration graph, fitted candidate and emitted module answer different questions.
  Unsupported source damage yields diagnostics or absent facts, not invented semantic certainty.
- **Live objects from a compilation remain confined to their worker.** Immutable binding-map wrappers,
  final listeners and `copyTree()` do not make a compilation safe for concurrent access.
- **Cancellation is cooperative.** Polling and phase checks stop obsolete work where supported;
  the adapter must still check revisions before publication.
- **This is not a fully incremental compiler API.** The adapter captures/reuses input and detached
  result data, schedules work and avoids unnecessary requests. Fresh attempts still run compiler
  phases for their module snapshot rather than incrementally mutating an AST shared with the IDE.
- **Editor policy stays outside the compiler.** LSP message handling, themes, text edits,
  URI/version management, client workarounds and UI progress remain in `lang`. Syntax-only fallback
  behavior and compiler-derived semantic answers remain distinct sources of information.

### Java result records and nullable progress

The source-binding classes live in `org.xvm.compiler.ast.bindings`. `CursorBinding` has fourteen
components; prefer its accessors to record patterns, which break whenever a component is added.

`PartialAnalysis` holds a nullable `ConstantPool`, like `Compilation`: null means semantic analysis
did not start. Optional return values elsewhere remain appropriate where their API declares them.

Collection snapshots retain compiler-owned values. Constructor compatibility and immutable
collection wrappers do not extend those values' lifetime or permit concurrent AST/pool access.

## Tests and reproduction

The tests work at three levels: contracts tested directly in `javatools`, Java embedding
consumers exercised with compiled XDK modules, and packaged-server/editor acceptance tests. A
passing parser unit test alone does not demonstrate that the distributed LSP preserves a fact
through its transport and editor integration.

| Contract | Representative tests |
| --- | --- |
| Repository locking, concurrent compilation with independent libraries and cancellation after emission. | [ModuleCompilerTest](src/test/java/org/xvm/api/ModuleCompilerTest.java). |
| Callback delivery, budgets, branches, suppression and cancellation. | [ErrorListenerHostRegressionTest](src/test/java/org/xvm/asm/ErrorListenerHostRegressionTest.java), [ErrorListenerBranchTest](src/test/java/org/xvm/asm/ErrorListenerBranchTest.java), [ErrorListenerSilenceTest](src/test/java/org/xvm/asm/ErrorListenerSilenceTest.java), [ErrorListenerCancelTest](src/test/java/org/xvm/asm/ErrorListenerCancelTest.java), [CompilerCancellationTest](src/test/java/org/xvm/compiler/CompilerCancellationTest.java). |
| Reporting restoration and parser speculation. | [ReportingTest](src/test/java/org/xvm/asm/ReportingTest.java), [ParserAttemptTest](src/test/java/org/xvm/compiler/ParserAttemptTest.java), [NameResolverReportingTest](src/test/java/org/xvm/compiler/ast/NameResolverReportingTest.java), [ValidationScopeTest](src/test/java/org/xvm/compiler/ast/ValidationScopeTest.java). |
| Tree copying, traversal and source provenance. | [AstTreeCopyTest](src/test/java/org/xvm/compiler/ast/AstTreeCopyTest.java), [AstChildTraversalTest](src/test/java/org/xvm/compiler/ast/AstChildTraversalTest.java), [DeclarationProvenanceTest](src/test/java/org/xvm/compiler/ast/DeclarationProvenanceTest.java), [RegisteredChildFieldsTest](src/test/java/org/xvm/compiler/ast/partial/RegisteredChildFieldsTest.java). |
| Snapshot inputs, outcomes and cached diagnostics through the embedding boundary. | [EmbeddingSourceSnapshotTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddingSourceSnapshotTest.kt), [EmbeddingDiagnosticsTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddingDiagnosticsTest.kt), [TypeInfoDiagnosticsTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/TypeInfoDiagnosticsTest.kt), [TypeInfoFinalCompositionTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/TypeInfoFinalCompositionTest.kt). |
| Selected calls, functions, constructors and folded initializers. | [CompilerBindingFactsTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/CompilerBindingFactsTest.kt), [BindingIdentitySnapshotTest](src/test/java/org/xvm/api/BindingIdentitySnapshotTest.java). |
| Declaration analysis, cursor candidates and recovery. | [CompilerDeclarationAnalysisTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/CompilerDeclarationAnalysisTest.kt), [CompilerPartialFactsTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/CompilerPartialFactsTest.kt), [ParserRecoveryTest](src/test/java/org/xvm/compiler/ParserRecoveryTest.java), [XdkPartialAnalysisTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/XdkPartialAnalysisTest.kt), [XdkDeclarationHeaderTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/XdkDeclarationHeaderTest.kt). |
| Packaged compiler server and editor behavior. | [XdkStdioTest](../lang/lsp-server/src/test/kotlin/org/xvm/lsp/server/XdkStdioTest.kt) and the [manual/automated editor playbook](../lang/doc/manual-test-plan.md). |

### Listener regression tests

The two [host regression tests](src/test/java/org/xvm/asm/ErrorListenerHostRegressionTest.java)
reproduce the failures described [above](#why-the-old-reporting-model-had-to-change). Their source
compiles against the listener API on both sides of the reporting change:

* `hostBranchLetsLexerReportBothErrors` sends two bad string escapes through the real lexer and
  checks that it completes the scan and publishes both reports when the branch is merged, where a
  default branch with a one-error budget threw after the first error.
* `parentAbortReachesTheLexerThroughAnExistingBranch` aborts the parent after creating its branch
  and checks that the lexer honors the parent at its reporting checkpoint, where a branch that
  considered only its local state let the lexer continue.

[ErrorListenerMigrationTest](src/test/java/org/xvm/asm/ErrorListenerMigrationTest.java) also checks
that derived silence preserves a host stop request without publishing an error. Its parser/lexer
budget tests and source-reanchoring test guard existing behavior. The branch, site, silence and
abort suites cover collection, forwarding, replay and suppression.
[ErrorListenerBoundaryTest](src/test/java/org/xvm/api/ErrorListenerBoundaryTest.java) checks
required listeners and destination retention.

Run the focused tests, `errorListenerTest`, from the repository root:

```bash
./gradlew :javatools:errorListenerTest --rerun-tasks --no-build-cache
```

These focused cases do not require installed XDK modules. The commands below cover
compiled-module consumers and packaged-server integration.

### Run the compiler and embedding consumers

Run commands from the repository root. Build the XDK outputs first when exercising tests that
require installed modules:

```bash
./gradlew :xdk:installDist
./gradlew :javatools:test --rerun-tasks --no-build-cache
```

A focused embedding-consumer run, `embeddingConsumerTest`, exercises the embedding API boundaries
without launching an IDE:

```bash
./gradlew :lang:lsp-server:embeddingConsumerTest \
  -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
  --rerun-tasks --no-build-cache
```

Exercise the packaged artifact separately:

```bash
./gradlew :lang:lsp-server:compilerStdioTest \
  -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
  --rerun-tasks --no-build-cache
```

Check the JUnit XML under `javatools/build/test-results/test` and
`lang/lsp-server/build/test-results/{test,compilerStdioTest}` for failures **and skips**. Some Java
tests conditionally skip when compiled modules are absent; a green task alone does not establish
that they ran.
