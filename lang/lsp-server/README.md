# Ecstasy LSP Server

Language Server Protocol (LSP) implementation for the Ecstasy programming language.

The default adapter, the compiler, provides diagnostics and semantic editor features across
configured source and binary dependencies. Tree-sitter is a selectable syntax-only adapter. The
[manual playbook](../doc/manual-test-plan.md) describes supported operations, deliberate refusals,
native test commands and client compatibility limits.

## Overview

This project is the Ecstasy language server: diagnostics, hover, completion, navigation, references,
outline, refactorings and the other features of the [feature matrix](#supported-lsp-features).

The server is used by both the [IntelliJ plugin](../intellij-plugin/) and
[VS Code extension](../vscode-extension/).

The [backend comparison](#backend-comparison) and [supported features](#supported-lsp-features)
describe the adapter boundaries. For the compiler's side, start with
[the javatools guide](../../javatools/lsp-compiler.md).

> **Note:** All `./gradlew :lang:*` commands below assume `-PincludeBuildLang=true -PincludeBuildAttachLang=true` are passed when running from the project root. See [Composite build semantics](../../AGENTS.md#composite-build-semantics) in the project AGENTS.md for details.

## Adapter Architecture

The LSP server uses a pluggable adapter pattern to support different parsing backends:

```
┌───────────────────────────────────────────────────────────────┐
│                      LSP client (IDE)                         │
└───────────────────────────────┬───────────────────────────────┘
                                │ JSON-RPC over stdio
┌───────────────────────────────▼───────────────────────────────┐
│                      XtcLanguageServer                        │
│                (takes an Adapter in its constructor)          │
└───────────────────────────────┬───────────────────────────────┘
                                │
                         ┌──────┴──────┐
                         │   Adapter   │
                         └──────┬──────┘
              ┌─────────────────┼─────────────────┐
              │                 │                 │
      ┌───────┴───────┐ ┌───────┴───────┐ ┌───────┴───────┐
      │ MockAdapter   │ │ TreeSitter-   │ │ XdkAdapter    │
      │ - Regex-based │ │ Adapter       │ │ - Compiler    │
      │ - For testing │ │ - Syntax tree │ │ - Default     │
      └───────────────┘ └───────────────┘ └───────────────┘
```

## Adapter Selection

Both the compiler and Tree-sitter adapters are bundled in the server JAR. Select an adapter
in VS Code with **Ecstasy: Switch Language Adapter**, in IntelliJ with **Tools → Switch Ecstasy
Language Adapter**, or with **Ctrl+Alt+X, then A** (**Control+Option+X, then A** on macOS).
The IDE saves the choice, restarts the server and reopens unsaved buffers. Compiler provides
semantic analysis; Tree-sitter provides syntax-based features without compiler type checking.

The **Bundled default** choice uses `lsp.adapter` from `lsp-version.properties`, set by the
`lsp.adapter` Gradle property (normally `compiler`). A standalone server can override that
default at startup with `java -Dxtc.lsp.adapter=treesitter -jar <server.jar>`. Each server process
uses one adapter for its lifetime; switching requires a new process to negotiate capabilities.

### Available Adapters

| Adapter | Value | Description |
|---------|-------|-------------|
| **Mock** | `mock` | Regex-based parsing. No native dependencies. Good for testing. Also the fallback when Tree-sitter's native library cannot load, which the server then tells the user in a warning; it advertises only the features it implements, so selection ranges, signature help, semantic tokens, workspace symbols, code lenses, on-type formatting and linked editing disappear rather than answer empty. |
| **Tree-sitter** | `treesitter` | Syntax-only, AST-based parsing using tree-sitter. Requires native library. |
| **Compiler** (default) | `compiler` | Compiler diagnostics, semantic navigation and hierarchy across source graphs and binary dependencies. The full matching XDK library set is bundled. |

### Build Commands

```bash
# Build with the compiler adapter and bundled XDK (default)
./gradlew :lang:lsp-server:fatJar

# Build with Mock adapter (no native dependencies)
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=mock

# Build with the Tree-sitter adapter as the default
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=treesitter

# Run IntelliJ with specific adapter
./gradlew :lang:intellij-plugin:runIde -Plsp.adapter=compiler
```

### Setting a Default Adapter

Create or edit `gradle.properties`:

```properties
lsp.adapter=compiler
```

### Verifying the Active Backend

The server logs the active backend at startup:

```
========================================
Ecstasy Language Server v0.4.4-SNAPSHOT
backend: Ecstasy Compiler
log file: /home/user/.xtc/logs/lsp/server-<pid>-<start>/server.log
========================================
```

In IntelliJ: **View -> Tool Windows -> Language Servers** (LSP4IJ) to see server logs.

### Backend Comparison

Compiler mode implements all 27 capabilities of this project's adapter interface, plus push/pull
diagnostics and document/workspace synchronization. Several implementations are bounded, and the
interface does not cover every LSP feature. Notebooks and broader refactorings are incomplete.
See the [feature boundaries below](#supported-lsp-features).
Compiler code actions include expression/local extraction, private helper extraction for contiguous
call statements and nested expressions, adjacent single-evaluation local inline, wider constant-local
inline, selected private zero-argument method/constant-property inline and safe deletion of unused
private methods/static constants. Compiler-selected types, stable captures, evaluation order and
all remaining bindings/dispatch must survive complete proposed-graph compilation. Mutable captures,
control-flow outputs, parameter substitution and externally visible safe deletion remain refused.

Missing methods support exact generic-owner formals, method formals/constraints, conditional returns,
validated computed/chained receivers, singleton qualifiers, named arguments and typed expressions.
Destinations include writable source owners in the same module and reachable configured dependencies,
including closed companions. Required destination imports can accompany the member atomically, but
the action does not invent dependencies. Runtime Class/Type values without a proven source owner,
ambiguous inverse generic substitutions, binary/read-only destinations and unproven result contexts
remain refused. A bare zero-argument unknown constructor can create a same-module class; an unresolved
whole return value can create a same-owner read-only property with a TODO getter. Static properties
require an initializer; the action does not invent one. Property inline/delete require compiler-proven
constant values without runtime initialization.

Type spelling reuses resolved module imports and the compiler's implicit Ecstasy module constants;
this does not restrict the module path to the core library. Recursive typedef identities support
diagnostics and rename; member generation refuses aliases whose destination spelling/import route
is not proven, without suppressing unrelated actions. Both source and binary dependency types
have extraction regression coverage.
Explicit declaration lookup returns local/import-alias declarations or the inherited written
contracts of an overriding method/property, including multiple source targets. Definition and
implementation retain their separate meanings. Indexed library sources remain read-only.

| Feature | Mock | Tree-sitter | XDK compiler |
|---------|------|-------------|--------------|
| Symbol detection | Regex | Syntax AST | Compiler AST |
| Syntax diagnostics | Basic patterns | Parser errors | Compiler errors |
| Semantic diagnostics | None | None | Compiler errors and warnings |
| Incomplete syntax | Limited | Error-tolerant parse | Recovers surrounding declarations/blocks; parse errors stop semantic compilation |
| Definition / references | By spelling | Syntax and workspace index | Source identities across discovered/configured graphs; definitions also use host-supplied dependency source indices |
| Library document content | None | None | Negotiated LSP 3.18 content; revision-owned bundled source, whose URIs never change content, so no refresh; read-only file fallback |
| Hover | Declaration | Declaration | Declaration and validated type |
| Highlights | By spelling | Syntax, read/write distinction | Resolved identities, read/write distinction |
| Completion | Basic | Context-aware | Bounded scope/member/static completion and compatible argument values |
| Inline completion | No | No | Compiler names/argument values; automatic ambiguity suppression and explicit alternatives |
| Rename | Basic | Implemented with syntax limits | Proven source families, parameter slots, aliases and cross-module/resource moves; graph proofs and versioned edits |
| Code actions / formatting | Basic | Implemented with syntax limits | Proven import/member/local fixes and bounded refactorings; lexer indentation, continuations and token-boundary wrapping with literal-preservation checks |
| Documentation actions | None | Syntax-derived declaration comment skeletons | Compiler-derived declaration comment skeletons; parameter/return entries, preserved formatting and versioned edits |
| Folding / selection | Basic / none | Syntax AST | Compiler AST; strictly nested selection spans and exact closing-brace fold columns |
| Signature help | None | Same-file | Selected calls and compiler-fitted incomplete-call candidates |
| Document links | Imports | HTTP(S) URLs in comments/literals | HTTP(S) URLs in comments/literals plus resolved module/type/alias/wildcard import sources |
| Workspace symbols | None | Workspace index | Discovered/configured source graph, including unopened modules; detached per-module index reused from editor/diagnostic compilation |
| Semantic tokens | None | Syntax-based | Resolved names, annotations and bundled-library ownership; declaration/read-only/static/abstract/write and documentation modifiers. Editor lexical scopes retain string/keyword/literal detail |
| Type-definition / implementations | None | None | Source type identities and nominal type/method implementation chains |
| Call hierarchy | None | None | Static selected calls across the complete discovered/configured source graph |
| Inlay hints | None | None | Inferred local/destructured types, lambda parameters/returns and selected positional parameter names |
| Type hierarchy | None | None | Declared extends/implements across the source graph, with generic parents |
| Code lenses / linked editing | None | Module Run / implemented | Module Run and source-reference counts with native navigation / identity-based local/lambda ranges and lexical import aliases |
| Native library | Not needed | Required | Not needed |

The compiler backend bundles the same complete library set as the XDK distribution through a shared
Gradle dependency bundle. All bundled modules are available as read-only binary dependencies, with
matching read-only source targets for declarations with unambiguous compiler metadata. Application sources are discovered from workspace
folders unless an explicit source graph is configured. `sourceModules: []` disables discovery;
`sourceModules: null` restores it. Discovery refreshes on startup, watched files, unsaved header edits, close and workspace-folder changes.
Invalid edited graphs retire old semantic facts and report `SOURCE-GRAPH` until repaired. Workspace symbol
search compiles unopened modules on demand and retains healthy independent modules when others fail.
The navigation index holds one detached build per configured root, reused only when captured source
text, resources and dependency binary/source-index revisions match. Editor and workspace-diagnostic
compilation seed the same index; changing a module rebuilds its affected dependency closure. Removed
roots are evicted, and stale/canceled work cannot republish an older index generation. Refactoring
proofs start from the revision's compile, which code actions and renames share and `prepareRename`
starts, and compile only the modules that an edit changes and those that depend on them; of those, a
rename compiles only the ones that write its old or new name, use a type whose members it changes, or
name a declaration on an edited line. A move or a changed graph compiles every module. There is no disk-persistent index or incremental compiler; warm
queries still capture the graph inputs to detect closed-file changes without relying on watchers.
Workspace implementation and type/call hierarchy queries also include unopened consumers, joining
compiler identities across module artifacts. Hierarchy handles reject changed graph/source/binary
revisions. Detached query results are reused for unchanged inputs; healthy modules remain navigable
when independent neighbors fail. Exact references and refactoring require complete graph proof.
Graph rename additionally covers inline source types and static members through recompilation and
binding/dispatch comparison. Import actions remove proven-unused ordinary imports or sort contiguous
imports while retaining comments; they use versioned edits. Source property/accessor families,
explicit import aliases and member-file type/package moves also use compiler proof. Resource moves
include existing companion directories and simple discovery-owned module roots, updating closed
imports while retaining local package aliases. Versioned text edits precede file/directory moves.
They require client resource-operation support and reject collisions and symlinks. Qualified modules,
implicit package directories and bounded cross-module ownership moves use compiler proof across the affected source graph.
Explicit source-graph replacement is available through guarded native `xtc/rename` and
`xtc/renameFiles` proposals with configuration persistence and Undo; generic LSP clients cannot
apply that configuration change through a standard rename. The `construct` keyword stays unchanged.
Compiler mode handles `workspace/didRenameFiles` for local Ecstasy files, refreshing old and new
locations even without watcher events. This also enables LSP4IJ's close/open sequence for renamed
buffers, preventing stale overlays when an open member is renamed again.
Unresolved public type imports are offered only when the proposed import repairs the complete graph
without changing known bindings. Automatic discovery can add source edges; explicit graphs must
already declare them. Binary contracts, annotation/delegation dispatch and unresolved graphs remain
outside rename scope.

The standalone server closes resources and exits when its stdio client disconnects, including
without a shutdown/exit handshake.

The compiler backend needs no external XDK installation or `XDK_HOME`. It compiles a module root
and its member tree together, including unsaved member files and packages. Non-file URIs remain
single-source inputs. Source roots use the normal file/same-name-directory module layout.

## Supported LSP Features

The [manual playbook](../doc/manual-test-plan.md) has examples of these features. The Tree-sitter
backend provides:

- document symbols, same-file navigation, workspace-symbol search, and best-effort cross-file navigation
- context-aware completion
- code actions including organize imports, auto-import, and doc-comment generation
- semantic tokens
- document/range formatting and on-type formatting
- selection ranges, linked editing, folding ranges, document links, and signature help

The default compiler adapter publishes versioned diagnostics and implements every feature in the
[backend comparison](#backend-comparison). Immutable Kotlin snapshots supply semantic queries;
structural queries use per-source ASTs. Member edits invalidate all sibling views, and filesystem notifications refresh disk inputs.
Closing an overlay restores the disk version while another document keeps the module session open.

Quick fixes name the diagnostics they resolve (`CodeAction.diagnostics`): those of the request that
overlap the code a fix repairs, returned as the client's own objects, so editors offer the fix on the
problem itself (the Problems view, the error hover, IntelliJ's error tooltip). Code the compiler proves
can never run carries the `Unnecessary` tag, which editors may render faded: an operand a constant
short-circuits away (`COMPILER-208`) and a `catch` an earlier clause already catches (`COMPILER-118`).
Similar messages reported on wider or unplaced code are not tagged. Tags are sent only on response
paths whose client declares tag support. Nothing is tagged `Deprecated`: the compiler has no
deprecation contract.

Type hierarchy follows direct declared `extends` and `implements` edges and retains generic parent
arguments. It requires successful compilation and source locations in the current module. Type-definition
uses copied type identities, including flow narrowing, generic parameters and union targets.
Implementation lookup follows nominal source types and actual method override chains, including
generic, inherited and default bodies. Ordinary properties lead to their effective accessor bodies
or written backing fields; getter/setter declarations have separate implementation sets. Composed
mixin accessors are included, with no standalone inspection of the mixin's constraint.
Ref/Var annotation accessors use the host's existing composed chains, respecting annotation order
and explicit property overrides. Native annotation storage has no invented source body.
A host-supplied dependency source index also permits
definition, type-definition and inherited implementation-body links into that dependency. It does
not supply synthetic redirect targets. A discovered/configured source graph supplies workspace
implementation queries across unopened source modules. Concrete
delegation follows compiler-selected method/property signatures;
interface-valued or cyclic delegates remain unresolved. No forwarding code is generated for lookup. Old hierarchy items cannot resolve into a new compilation. Hierarchy spans the complete source graph; unindexed binary types have no source hierarchy target. Exact references additionally compile all configured source modules,
including unopened consumers and source uses of bundled binary members. No persistent index or
source target for an unindexed binary is invented.

Completion supplies visible locals/parameters with flow narrowing, implicit members, imported and
enclosing types, and static functions/constants. Qualified member prefixes and bare-name/empty
statement cursors return exact replacement edits. Empty final positional and pending named
argument slots, including direct final bare-name prefixes, offer compatible readable locals/parameters
and implicit properties/constants, fitted by the compiler with inference, conversions and
receiver-specific types. Suggestions combine applicable overloads without selecting one; edits
insert at empty slots or replace the original prefix token.
Qualified property prefixes, grouped values and slots before later written arguments use
compiler argument-type fitting, preserving the written labels, groups and later arguments.
Compound operand expressions retain ordinary scope/member completion without argument-type filtering. Literal values are not synthesized.
Property reads follow compiler narrowing rules; ordinary properties do not gain local-variable flow
narrowing. Completion does not enumerate enclosing instances or imported constants.
Signature help uses exact selected signatures
for completed calls. Incomplete qualified/implicit/static calls expose compiler-fitted candidates,
generic expected types and named parameter mappings, including a pending `name=|` and an existing
closing parenthesis. Function-valued calls also show their full function type while arguments are
missing, with active positional slots and no guessed parameter names or runtime targets. Constructor
candidates include overload filtering, named slots and defaults. Qualified/implicit inner,
virtual, annotated and formal construction reuse compiler preparation. Expected assignment/return
types constrain omitted class parameters; written arguments provide provisional class inference
that can change as more arguments are supplied. Parenthesized array initializers retain their
written dimension arguments and highlight the supplier parameter correctly. Anonymous construction
uses constructors declared inside the retained body or accessible superclass constructors, including
abstract and interface bases. Its declaration is source-owned within the cursor attempt; signature
queries do not emit forwarding constructors or run capture analysis. Repaired normal compilation
still checks the body and its captures. Single-dimensional array brackets support empty/final-name
size completion and signature help, including a missing closing bracket. Proposals fit the real
fixed-size Array constructor's Int parameter. A following supplier is parsed for recovery but is
outside that prefix proof; normal compilation still validates suppliers and element defaults.
Multidimensional construction remains unsupported. Candidates never claim final overload selection. Requests propagate cancellation
and reject stale document/module results. Missing call/group parentheses and index
brackets around the cursor retain completion and signature help at statement/outer-delimiter
boundaries; a cursor at EOF also tolerates missing block braces. Normal compiler diagnostics remain
visible until the text is repaired. Tuple, typed-tuple, list/set/collection and map closers also
recover around a cursor hole. Expression-bodied declarations/property initializers can lack their
terminator, and parameter defaults can lack `)` before a body. Incomplete property initializers use
their real source-owned compiler context. Member/return and parameter type prefixes use the
enclosing compiler scope, including flat qualified names, without registering incomplete declarations.
Explicit cursor queries also recover missing operands inside compound call arguments and validate
the complete proposed expression. Declaration/parameter names, missing map entries and
unterminated literal contents remain outside this recovery.

Declaration-header recovery retains malformed method names and source extents for outline and
folding. Compiler folds keep the heading line and a real closing brace visible; precise end columns
prevent a client from extending a method fold into following declarations. Unclosed bodies retain
their actual EOF boundary without a fabricated delimiter. Explicit cursor queries complete
member/return and parameter type prefixes through the
compiler, including unqualified empty parameter slots and flat qualified names such as
`ecstasy.text.Str`. Qualifiers respect visibility and aliases; candidates include inherited nested
types and typedefs. Only the final written identifier is replaced. No partial signatures or
parameter names are invented. Written leaf names inside parameterized/compound types and bounded
missing angle/group closers also work. These are visible-type suggestions; normal compilation
checks generic constraints. Registered class/method formals, empty generic slots and complete
parameterized qualifiers also work; aliases retain their substituted type. Mid-token queries
replace the entire final identifier, including a generic base before written type arguments.
Empty type operands, qualifier-middle edits, trailing dots, generic-method/multi-return declarations,
constraints and module/package composition headers have bounded recovery. Unregistered header
formals retain their written constraints for bound-labeled completion and hover, including
sibling constraints and virtual child types reached through those bounds. Unresolved/cyclic bounds
hide outer names without producing candidates. They do not register fabricated components.

Class/interface headers retain their written name and body for structure when a bounded header
fails. Explicit queries complete visible types in `extends`, `implements`, `delegates`, ordinary
`incorporates` and `into`, including qualified/generic leaf names. Empty composition slots also
work. The retained type has no compiler component or inheritance facts; its body never registers
against the enclosing type. Suggestions prove visibility, while normal compilation checks legal
inheritance and constraints.

Static call hierarchy groups selected source call sites by method/lambda, including unopened source
modules. It does not expand virtual dispatch, function values, constructors or binary-only sources.
Semantic tokens classify resolved names and modifiers; highlights distinguish reads and writes.
Inlay hints show inferred local/destructured types, inferred lambda parameters and validated
lambda return types after successful compilation, plus selected positional
parameter names, omitting named arguments and synthetic defaults. These queries use copied facts
and expire with the module snapshot.
Both editor plugins enable compiler hints by default; native editor inlay settings also control
their display. Tree-sitter does not advertise inferred-type hints because it has no compiler type
model.

Rename covers locals, lambda and method/constructor parameter slots, source method/property
families, primary-header properties, types, static members and aliases. Configured graphs also
support bounded mixin/delegation/annotation routes, qualified module/package moves and cross-module
ownership changes. Every proposal recompiles the affected graph and compares bindings and dispatch;
binary contracts and unsupported runtime/generated routes remain read-only or refused.
Versioned edits, current source/resource snapshots and complete graph proof are
mandatory. An explicit graph declares the proof boundary; omitted consumers remain unknown.
Explicit cursor analysis also retains binary/conditional expressions and following call
arguments, while incomplete values still cannot emit code. Structure-only diagnostics map to source
declaration tokens where available; binary-only structures keep the document fallback.
Compiler-only editor features use the Java lexer for bounded formatting and HTTP(S) links,
compiler proof for ordinary import cleanup, and copied syntax/identities for module run lenses
and local linked editing. See the bounds in the capability matrix above.
A member parse failure clears the module's normal semantic answers until a later correction;
explicit cursor inspection is a separate attempt and stale ranges are not reused. Java parser
recovery retains available per-source syntax for outline, folding and selection, including valid
sibling files. Malformed statements may be omitted; their surrounding declarations can survive.
Compiler mode uses no Tree-sitter fallback or native parser.

The adapter uses `compileModule(ModuleInfo, ...)`, with a fresh text/membership snapshot for each
attempt, and `semanticSnapshots(errors)` to copy per-source views sharing one identity domain and
inspect implementation chains through the cancellable host listener. The no-argument
`semanticSnapshots()` remains passive. Both implementation and explicit cursor inspection can build
TypeInfo on the serialized compiler worker; request threads query copied facts.
Because those facts are immutable, compiler-mode requests hold the server's document lock only to
check that the document is current, not while they wait for the worker (`Adapter.concurrentQueries`).
A hover or cross-module navigation that waits for a compilation therefore never delays `didChange`,
`$/cancelRequest` or other requests on the JSON-RPC reader; a result for a document that changed
meanwhile is still rejected with `ContentModified`. The Tree-sitter and mock adapters keep queries
and document updates serialized.
`Compilation.sourceTrees()` supplies structural
views even when parsing errors prevent an assembled `parsed()` tree.

### Editor source-module configuration

With a compiler build, VS Code can configure automatic source dependency compilation in workspace
settings, without a custom Kotlin host:

```json
{
  "xtc.compiler.sourceModules": [
    { "name": "Library", "uri": "Library.x", "resourceRoots": ["assets/templates"] },
    { "name": "Consumer", "uri": "Consumer.x", "dependencies": ["Library"] }
  ]
}
```

A root is an absolute `file:` URI or a URI relative to the sole workspace folder. Multi-root
workspaces use absolute file URIs; URI-encode spaces. Names must match the module declarations.
Settings changes apply without restarting and reanalyze open consumers at their existing versions.
Malformed, cyclic, overlapping or duplicate graphs are rejected as a whole, preserving the previous
graph and showing an error. Identical graphs preserve current analyses; an empty list clears the
configured graph and disables discovery. Setting `sourceModules` to `null` restores discovery.
No Gradle process is started by analysis or edits.

Each module may supply ordered `resourceRoots` using the same URI rules. Explicit roots come
before the compiler's layout deduction (the module's source directory and conventional
`src/main/resources`), as the command line's `-r` does; an empty array disables resource lookup,
and omitted/null uses the deduction alone. The evaluated Gradle model
can supply custom source sets and processed resource roots. IntelliJ exposes these
paths in **Languages & Frameworks > Ecstasy > Compiler**, and VS Code uses the workspace schema.
Resource contents and root changes invalidate the owning module and its consumers, including
closed-file diagnostic pulls. Resource watchers cover external roots when the client supports
dynamic registration.

Other LSP clients can send the same `{ "sourceModules": [...] }` object in
`initializationOptions.xtcCompiler`, answer `workspace/configuration` for `xtc.compiler`, or send
`workspace/didChangeConfiguration` with `{ "xtc": { "compiler": { "sourceModules": [...] } } }`.
Absent settings preserve the current host graph; late replies and replies after shutdown are ignored.

Consumers outside the workspace are never found on their own: rename covers exactly the graph. A host can
search folders with `xtc/discoverConsumers` (`{ "roots": [folder URIs] }`). It returns the modules there
that import the current graph, directly or through each other, as `modules`, and modules whose names
the graph or another found module already uses as `conflicts`. It installs nothing; the host adds the
modules it wants to `sourceModules`, which stays the only manifest. Both editors offer this as
**Add consumers from folders**.
This configures source graphs only; binary artifacts/source indices still use the host API below.
The Tree-sitter backend ignores compiler settings.

### Dependency artifacts supplied by a host

The Kotlin `Compilation.toDependency()` extension exports a successful module as immutable bytes
with a detached declaration source index. `XdkDependency.fromBinary(bytes)` accepts a binary without
source locations. A host installs the complete dependency set with
`XtcLanguageServer.replaceCompilerDependencies(dependencies)`; the server invalidates affected
analyses and republishes diagnostics at the current document versions. Direct adapter users can
call `XdkAdapter.replaceDependencies(dependencies)` and reschedule the returned scope keys themselves.
Each compiler attempt deserializes fresh structures. Symbol keys identify a constant only within
the exact artifact/source-index revision; they are not permanent identities across library rebuilds.

This is the Kotlin host API. Editor clients also configure ordered libraries and attached sources
through their Compiler settings. There is no persistent workspace reference database. Bundled XDK sources use the matching `xtc-sources` Gradle
variant and existing compiler source/debug metadata. Library files open as read-only source views;
they do not become editable compiler sessions. Missing or ambiguous metadata supplies no target.

### Automatic recompilation of configured source modules

The host can register source roots and direct dependency edges with
`XtcLanguageServer.replaceCompilerSourceModules(listOf(XdkSourceModule(...), ...))`.
Edits, closes and watched file changes then rebuild affected dependencies and open consumers
automatically, preserving unchanged consumer document versions. Unsaved buffers override disk.
The whole source closure is captured before compiling in dependency order on the serialized worker;
100 ms debouncing coalesces edits. Only detached artifacts with matching source/dependency inputs
are reused, and obsolete compiler/cursor results cannot publish.

Failed dependencies publish their original source diagnostics and block consumers with
`DEPENDENCY-FAILED`; an old successful artifact is not reused. Deleted/unreadable roots report
`SOURCE-UNAVAILABLE`, and a declared/configured module-name mismatch reports `PROJECT-MODULE`.
Blocked consumers keep their syntax-only views, the outline, folding and selection ranges, parsed
from their own sources; semantic views (hover, navigation, semantic tokens, completion) and their
own compiler diagnostics return when the dependencies recover. Cyclic or
overlapping source graphs are rejected (`SOURCE-GRAPH`). Closing sessions prunes unused cached artifacts.
These server-reported codes, `ANALYSIS-FAILED` for an unexpected analysis failure,
`DOCUMENT-OUT-OF-SYNC` (see [document synchronization](#document-synchronization)) and the `Ecstasy`
diagnostic source are defined once in `Diagnostic.Codes` and `Diagnostic.SOURCE`
(`org.xvm.lsp.model`); compiler codes such as `COMPILER-43` come from the compiler.

This uses the discovered workspace graph or an explicit host configuration. Discovery reads module
declarations and source import edges at startup and on watched-file changes; it does not infer Gradle
settings. After startup, a file event updates discovery before the server reads its next message, so
a request sent after the event sees it: only the paths the event names are read (a source file again,
a new folder walked, anything deleted dropped with what was under it). A walk of the whole workspace
then runs on a background `xtc-discovery` thread to catch events the watcher missed; a burst of events
costs one or two walks, no lock is held while the walk reads the disk, and it changes the graph only if
it finds a difference. A walk is adopted only if no edit or newer graph changed what it read; otherwise
it walks again. Workspace folders a client adds are walked on that thread too, and workspace-wide
requests sent after the change start once the walk has finished. Unsaved import-edge edits and
document close also refresh discovery.

A file event for a module whose analysis is still running is judged against the sources that analysis
reads: one that has not read them yet already includes the change, so the watcher reporting a file or
folder the editor has just created does not cancel the first compile or the requests waiting for it.
It runs no Gradle build on edits. See the
[two-module host playbook](../doc/manual-test-plan.md#automatic-source-recompilation-host-checks).

### Document synchronization

The server uses full-text synchronization unless a client sets
`initializationOptions.xtcDocumentSync.incremental`; then it applies UTF-16 range edits in order,
preserving CRLF and bare CR. A batch is applied whole or not at all, and stale versions are ignored.
If a batch cannot be applied (a range outside the document, or a range edit without negotiated
incremental sync), the editor has the edit and the server does not, so the server no longer knows the
text. It then reports only `DOCUMENT-OUT-OF-SYNC` for that file, shows one warning, and refuses other
requests on it with `RequestFailed` instead of answering for the wrong text. Later range edits are
ignored. A change that carries the whole text (with any edits after it) resynchronizes, as does
closing and reopening the file; in full-sync mode the next keystroke does this.

### Embedded build and run

IDE clients can build and run source modules without Gradle. The editor integrations use this as
their *embedded* mode ([VS Code](../vscode-extension/README.md#building-and-running),
[IntelliJ](../intellij-plugin/README.md#running-your-application)). Only the compiler adapter supports it;
other adapters fail these requests. `xtc/languageServiceStatus` reports `embeddedExecution: true`.

| Message | Direction | Purpose |
|---------|-----------|---------|
| `xtc/build` `{module?, rebuild?, folder?}` | request | Builds the module (a name or any member URI) and its dependencies; without one, the modules of the workspace folder `folder` (a URI) and their dependencies, or every source module; and returns per-module outcomes and diagnostics grouped by document |
| `xtc/run` `{module, moduleName?, method?, args?, workingDirectory?, runId?, tests?}` | request | Builds as above, then starts the entry method, or with `tests` runs those tests; returns the build and the run ID, which is null when the build failed |
| `xtc/tests` | request | Each source module's xunit tests from its latest compilation, as a tree of its packages, classes and tests, each with its `selector`, `kind` and location |
| `xtc/testEvent` `{runId, event}` | notification | An event of the tests a run with `tests` runs, as xunit's `json` report gives it, apart from the output |
| `xtc/stopRun` `{runId}` | request | Stops a run, or keeps one that is still building from starting; `xtc/runExited` still follows, unless the build fails. False when no such run is active |
| `xtc/runInput` `{runId, text?, end?}` | request | Console input for the program, as typed with line ends, or `end: true` for the end of input. False when no such run is building or running |
| `xtc/runLenses` `{uri}` | request | The document's Run lenses, each its `module` and zero-based `line`; IntelliJ marks these lines with its gutter Run icons |
| `xtc/runOutput` `{runId, text}` | notification | Program output, in order, after the runtime's warnings for the run, such as `Warning: Method "run" does not take any parameters; ignoring the specified arguments.` |
| `xtc/runExited` `{runId, exitCode?, error?}` | notification | The run's single terminal outcome. As with `xtc run`, a run ends once its entry method has returned and its services have nothing left to do: one still at work or waiting, or a server or `keepAlive` alarm, keeps it running until it is stopped, and then nothing of it runs on. A run that cannot start has no exit code, and `error` says why as `xtc run` does, such as `Missing method "run" in module Library` |
| `xtc/debugStart` | request | Starts a Debug Adapter Protocol (DAP) session carried by this connection, and returns its `sessionId` |
| `xtc/debugMessage` `{sessionId, message}` | notification, both ways | One DAP message of the session: the client's requests, the server's responses and events |
| `xtc/debugEnd` `{sessionId}` | notification | Ends the session, which stops the program it launched |
| `xtc/debugTask` `{sessionId, module, method?, args, debug, buildMode, tests?}` | request to the client | Runs a Gradle-mode or command-line launch's module, or its `tests`, with the launcher's `--debug` options `debug`, and answers with the task's exit code once it has ended; canceling it ends the task |

Builds compile the text the server holds when the build is requested, open documents included,
saved or not; neither client saves files for a build (VS Code may, per `task.saveBeforeRun`, and
IntelliJ saves before a run). Edits made after that belong to the next build. They
run on the same serialized compile queue and through the same module-closure compile as editor
analysis, and write `build/xtc/embedded/lib` and `build/xtc/embedded/dependencies` in the workspace
folder that owns the module. A module whose sources and dependency revisions are exactly those of an
earlier compile, by an earlier build or by editor analysis, is not compiled again: its outcome
reports `reused: true`, and every module reports its artifact's SHA-256 `revision`. `rebuild`
compiles every requested module again. A module that fails loses its previous artifact, so a run can
never pick up an old one, and a module whose dependency fails is reported as skipped.
`build/xtc/embedded/manifest.json` records, for each module, the SHA-256 of every source document as
compiled, the revisions of the modules it compiled against, and its own revision. A run whose module
no longer declares the requested entry method is refused by the runner's entry check before any of
its code runs.

Clients choose `runId` so they can route output that arrives before the `xtc/run` response.
`module` is a module name or root URI. Both clients send a saved run target's root URI there and
its name as `moduleName`, which the server uses when the URI no longer names a source module, as
after the root file was renamed or moved; a module renamed in its source is still found by its URI.
`args` reach the method exactly as given, never shell-parsed. The entry method follows the
command-line runner's rule: exactly one method of that name on the module's type, including methods
its annotations contribute (a function of that name is not an entry point, since the runtime calls
methods), with at most one required parameter; a `String[]` is passed when the
method requires one, or when arguments are given and it accepts a parameter. The Run lens appears
only on modules with such a `run` method, found the same way when the module compiles. A module that
does not build yet offers Run when it declares `run` itself, so the run can report why it failed.

Programs run in separate execution worker JVMs, started from the server's own classpath and Java
runtime; each run gets a fresh application container, and the runner's HTTP host is not started.
Each running program has a worker of its own, so up to four programs run at once; a fifth run
fails with a message saying four are already running. A worker is reused for later runs: one idle
worker is kept and exits after 10 minutes idle, any other exits when its run ends. The server
supervises the workers: one that does not report ready within 60 seconds is ended and its run
fails with that reason; a program still running 10 seconds after Stop has its worker ended, and the
run reports why; a worker that dies ends its run with an error, and the next run gets a new worker.
Shutting down the server shuts down every worker and ends active runs.

A worker receives nothing until it reports its protocol version and the bundled XDK it runs, and
these must be the server's own. They differ when the server's files are replaced while it runs, as
by a plugin update; such a worker is ended, and its run says to restart the language server. After
each run a worker reports the heap the JVM left in use after its own latest collections (the worker
forces none), its live threads, the threads of the runtime's own pool, and the consoles and runs it
still holds for ended programs, which the server logs. A worker is not used again when it keeps more
than 512 MB after a collection or 200 threads, when its runtime pool grew, or when it still holds a
console or run of an ended program. A worker exits when the server's pipe closes, also when the
server process is killed. A program's output
is sent in batches: text goes out 20 ms after it is printed, or as soon as 16,384 characters wait,
and no more than that waits in the worker. The server forwards output to the client as it reads it,
so a program printing faster than the client reads waits in its print rather than piling up output.

`Console.readLine()` reads the lines clients send with `xtc/runInput`. Input sent while the module is
still building is held and delivered when the program starts. After `end`, or when the run is stopped,
a program waiting for a line gets an empty one, as at the end of terminal input. Clients echo what the
user types, so `readLine`'s `suppressEcho` is not honored. A run stopped while its module still builds
never starts, and its exit says `Stopped before the program started.`

`xtc/tests` answers each source module's tests, as `{module, uri, tests}`, a tree under the module
of its packages, classes and `@Test` methods, each with its xunit `selector`, `name`, `kind`
(`module`, `package`, `class` or `test`) and source `location`. A run's `tests`, an array of
`{selector, kind}` from that tree, an empty one for all of the module's tests, builds the module as
above and then runs those tests with xunit instead of the entry method: `xtc test` from the server's
own class path, in a process of its own, with the bundled XDK's libraries and xunit's `json` report
(`-I xvm.xunit.report=json`). The server reads the report's events from the output once and sends
each as an `xtc/testEvent`, xunit's event object as it is (`run`, then `started`, `finished` with its
`status`, or `skipped`), before `xtc/runExited`; they are not in `xtc/runOutput`. Stopping the run
ends the process.

A debug session's `launch` builds and runs the module the same way, in the same execution workers.
Its arguments are `module` (a name), `moduleUri` (a source URI of the module, used in place of the
name when given), `method`, `args` (an array passed as given, or a comma-separated string), `cwd` (the
program's root directory), `tests` (as `xtc/run` takes them, whose events then arrive as the DAP
event `xtcTest`), `buildMode` (below) and `noDebug`. The program starts after the client's `configurationDone`,
however long the client takes to send it, as DAP has a client do once it has set its breakpoints, and
the launch is answered once it has started; a session that ends first starts nothing. Its output arrives as DAP `output` events and its exit as `exited` and `terminated`; a failed
build reports its diagnostics as output and fails the launch. The session owns the program it
launched: `terminate` and `disconnect` stop it, also while it still builds, and so do `xtc/debugEnd`
and the server shutting down. A line the client sends as a `repl` `evaluate` while the program runs
is its console input.

A launch without `noDebug` runs the program under the runtime debugger (`SessionDebugger`), in the
execution worker beside it. The breakpoints the client sets before the program starts are
answered as pending and installed before its first line, and `breakpoint` events then report each
as installed, on the line it was put on, or not installed, with the reason. A breakpoint on a line
without code moves to the next line with code in its method. Breakpoints set later are installed
at once. A breakpoint or `assert:debug` stops the program with every fiber stopped:
`threads` lists the fibers that wait at a line first, then the program's other fibers, of its
services in its own container and those nested in it, each named by its service with what it does
(waiting, paused, not started, running or ending); `stackTrace` gives a fiber's stack, innermost
frame first, with each frame's file and line, without variables for one that does not wait at a
line, and none for one that runs; and `continue` resumes it. A frame of a bundled XDK library's code is in the
library's bundled source, the read-only copy that navigation opens, since the source directory the
library records is the one it was built in. `scopes` gives a stopped frame's Locals, and
`variables` its `this` and named variables, an object's fields and an array's elements (the first
100, or the part a request's `start` and `count` name, as its `filter` of `named` or `indexed`
takes them; an array's variable has `indexedVariables`, its size), each with its value and type in words; they are read on the waiting fiber's own thread, and a
reference lasts until the program resumes. An object's fields are followed by lazy variables
(`presentationHint.lazy`), its computed properties and its `toString()`, valued `(...)`: `variables`
of a lazy variable's reference runs its code on the waiting fiber, for at most a second, and answers
with one variable that has the value, or fails with the reason. A mutable object's or array's value
ends with its identity code, such as `#1023456`. With `supportsValueFormattingOptions`, a `variables`
or `evaluate` request's `format` with `hex` shows integers in hexadecimal (`0xFF`, a negative one in
its type's two's complement); the session's own request `xtc/valueFormat` (`{"hex": true}`) sets the
format of the requests that name none, which VS Code's Variables view uses, since VS Code never sends
a format, and is followed by `invalidated` for `variables`. `setVariable` (`supportsSetVariable`)
gives a local, a field or an array element the value of an expression, evaluated as a watch is, a
literal of the variable's type; a value of another type, `this`, a field of an immutable object, a
computed property or what a `Ref` holds is refused with the reason. `completions`
(`supportsCompletionsRequest`, triggered by `.`) completes the name that ends at the request's
column: after a dot, with the public fields, properties and methods of the value of the path before
it, evaluated as a watch is; otherwise with the frame's variables, innermost first, `this` and its
members; only the names that start with what is typed of it. Each replaces what is typed, its
`length` before the cursor, and has no `start`, which LSP4IJ and VS Code read as a 0-based index
although `columnsStartAt1` says otherwise. A frame of a fiber that called the stopped one has no
scopes, and another service's state is not expanded. `next`, `stepIn` and `stepOut` step a fiber
over a call, into one, or out of its method, and the program stops again with the reason `step`;
a step over a return, or out of a method, stops at the caller's next line, and a breakpoint on the
way ends the step. A breakpoint may have a condition, an expression whose `Boolean` value must be
`True`; a hit condition, `N` to stop at the Nth hit or `>= N`, `> N` or `% N`, counting the hits
whose condition holds; and a log message, which makes it a logpoint: the message, with each
`{expression}` in it replaced by its value, is console output, and the program runs on. A condition
that cannot be evaluated stops the program and says why; one that is not such an expression leaves
the breakpoint unverified, with the reason. Breakpoints and stacks follow the text the program was
built from: once a debugged file is edited, saved or not, a breakpoint's line is matched to that
text, line by line, ignoring whitespace at a line's ends, and a frame's line to where it is now; a
breakpoint on a line changed since the build is unverified, with the reason. The exception filters "Uncaught Exceptions", on by default, and "All Exceptions"
stop the program where such an exception is thrown, with the reason `exception` and the exception's
type and text; it is the frame's first variable, `<exception>`. Each filter takes exception classes,
separated by commas, as its condition (`filterOptions`), and then stops only at them and the classes
that extend them. `exceptionInfo` answers the exception's type, text and stack trace, `unhandled`
when no frame catches it and `always` otherwise. A function breakpoint names a method, alone or
after its class's or module's name, as the call stack names it, such as `twice` or `Point.move`, and
stops at the first line of each of the program's methods of that name with the reason `function
breakpoint`, and a condition and hit condition as a line's; one that no method has is unverified
with the reason. `dataBreakpointInfo` offers a field of a mutable object in `variables`, for writes,
and a data breakpoint on it stops the program with the reason `data breakpoint` at the next line
that a fiber of the object's service reaches once the field's value has changed, saying from what to
what, such as `Counter.count changed from 0 to 2`. `stepInTargets` lists the calls of the line where
a fiber waits, in the order of its code, each named by what it calls, such as `twice(Int)`, and
`stepIn` with a `targetId` steps into that one. `restartFrame` leaves a frame and those above it
without running more of their code, and its caller makes the call again with the values its
arguments hold now, stopping at the call's first line with the reason `restart`; a frame's
`canRestart` says whether it can. `modules` lists the program's modules as the runtime linked them,
a page at a time, `isUserCode` for its own, and `loadedSources` their files, a bundled library's in
its bundled source. With `singleThread`, `continue`, `next`, `stepIn` and `stepOut` run one fiber
alone, with the fibers of the services it calls, while the program's other fibers stay stopped.
`pause` stops a running program at
the next line one of its fibers reaches, and a launch with `stopOnEntry` stops it at the first line
of its own modules, with the reason `entry`; while it runs and no fiber is stopped, `threads` shows
one thread, named after the module, for an editor's Pause to act on. `evaluate` in a stopped frame,
for a watch, a hover or a line typed in the debug console, evaluates an expression without running
the program's code: names (`this`, `<exception>`, the frame's innermost variable of that name, or
else a field of `this`), their fields (`.name`) and array elements (`[i - 1]`); integer, decimal,
character and string literals, `True`, `False` and `Null`; and Ecstasy's operators with its
precedence, such as `point.x + 1` or `0 < i && ints[i] > 0`, which run the runtime's own native
operations, so they compute what the program would. The value expands like a variable, and what
cannot be evaluated fails with the reason, such as `There is no variable "nope" in this frame.`, or,
for an operation that would run the program's code, the method it would run: `s + i would run
Stringable.toString(), which the debugger does not run here.` A line typed in the debug console
that this refuses, such as a call, runs as code, compiled in the frame, on the fiber that waits
there, for at most two seconds; only the fibers of the services it calls run meanwhile, and the
program stays stopped. Its answer is its value's `toString()`, `(no value)` for a statement, or the
reason it failed: a compile error, what it threw, or its time limit. `cancel` ends it sooner, and
it answers `cancelled`. What the code changes stays changed, and once it has run, an `invalidated`
event for the `variables` area tells a client that takes it to read the variables again. A launch
with `evaluationRunsProgram` lets the whole program run while such code does, for code that waits
on work that the program's other fibers do: they run without stopping at breakpoints, exceptions or
pauses, its clocks run, and once the code has run they wait again at their next line, so the
`invalidated` event is then for `all` areas. Without a
frame, a line typed in the debug console is the program's input. What
the program printed before it stopped is sent before the stop. Terminating or disconnecting a
stopped program ends it where it is, without running more of it. The session advertises
`configurationDone`, `terminate`, evaluation for hovers, conditional and hit-conditional breakpoints,
function and data breakpoints, logpoints, `exceptionInfo`, `cancel`, value formatting options,
`setVariable`, `completions` with `.` as its trigger character, `modules`, `loadedSources`,
`stepInTargets`, single-thread execution requests, `restartFrame`, and its exception filters with
their options. It attaches to a program that the launcher runs with `--debug` (`attach`, with
`host`, `port`, `token` and `stopOnEntry`), and a launch with `buildMode` `gradle` or
`commandLine` has the client run the module's Gradle task or `xtc run` under the debugger
(`xtc/debugTask`, whose `buildMode` says which), attaching to the program as it connects; stopping
that launch ends the task. A
run without the debugger, such as `xtc/run` or a `noDebug` launch, passes `assert:debug`, since an
embedding host has no terminal for the command-line debugger.

## Clients without an editor

A client without an editor, such as a coding agent in a terminal or a CI script, can ask the server
for every error and warning in a folder, and tell when nothing more is coming. The server needs
Java 25 and, started without arguments, speaks LSP over stdin and stdout only:

```bash
java -jar lsp-server-<version>-all.jar
```

A small project, such as two modules of about 2,000 lines each, works with a maximum heap of
256 MB, `java -Xmx256m -jar lsp-server-<version>-all.jar`; the
[configuration reference](../doc/configuration.md#21-command-line) says what needs more.

The jar is the `fatJar` task's ([Building](#building)). Stderr has the startup banner and warnings;
the [configuration reference](../doc/configuration.md#4-files-and-directories) lists every file the
server and the tools write, and what moves each.

1. **Initialize.** Send `initialize` with the folder in `workspaceFolders` (or `rootUri`), and with
   `capabilities.textDocument.diagnostic` set, as `{}`, to declare pull diagnostics; then
   `initialized`. The result's `serverInfo` is `{"name": "Ecstasy Language Server", "version":
   "<version>+<commit>"}`, where the commit is the one the bundled XDK, the compiler that analyzes
   the code, was built at; `xtc/languageServiceStatus` and `xtc/healthCheck` give it alone, as
   `xdkCommit`. Where the build names no commit, as a build outside git does, the version has no
   `+<commit>` part, and `xdkCommit` is `?`. The commit is the checkout's `HEAD` when the XDK was
   built, with uncommitted changes or without: a local build from a modified tree names the commit
   it started from, so only a build from a clean tree, as CI's and the releases' are, carries
   exactly that commit's compiler. `capabilities.experimental.xtcProtocol` is the
   version of the `xtc/` messages (`XtcProtocol` in `lang/protocol`), raised with any
   incompatible change to one of them. `--version` prints the three without starting the server
   ([Versions](#versions)).
2. **Pull every diagnostic once.** `workspace/diagnostic` with `{"identifier": "xtc",
   "previousResultIds": []}` compiles the source graph and answers with a full report for each of
   its documents, open or closed. Each pull reads the sources that the client has not opened from
   disk again, and a pull writes nothing. Pulls need the compiler adapter, the default, and the
   declared capability; without it, the server refuses them. A pull with an earlier answer's
   `previousResultIds` waits until the diagnostics change, or until `xtc.lsp.workspacePullSeconds`
   (30) have passed since that answer, and reports `unchanged` for each document whose result ID is
   still current.
3. **Know that analysis is done.** `xtc/busy` answers `{"requests": n, "compilerJobs": m}`: the
   client's requests that the server has not answered, this one left out, and its compiler's jobs,
   running, queued or waiting out their 100 ms debounce. Both 0 means that the server has nothing
   in hand. `xtc/languageServiceStatus` adds the detail: `openRequests`, their methods;
   `compilerQueue`; `unreportedDiagnostics`, the documents whose current diagnostics no report has
   given the client yet; and `watchedFileChanges`, when the server received each file's latest
   watched-file event, recorded once it has acted on it, by URI, in milliseconds since the epoch.
4. **After a file changes on disk,** send `workspace/didChangeWatchedFiles` with the file's URI and
   its `type` (1 created, 2 changed, 3 deleted). The server has no file watcher of its own: it asks
   the client to watch only when the client declares
   `workspace.didChangeWatchedFiles.dynamicRegistration`. It applies an event before it reads the
   next message, so a pull sent after the event sees the change. Without the event, a pull still
   reads the sources it knows again, but the server may miss new and deleted files and modules.
   Once `watchedFileChanges` has the file at or after the time of the change, and `xtc/busy`
   reports 0, the diagnostics are current.
5. **Build, if the client wants the modules too.** `xtc/build` with `{"folder": "<folder URI>"}`
   compiles the folder's modules and their dependencies. Its answer has `succeeded`, `cancelled`,
   each module's outcome in `modules` (`name`, `uri`, `succeeded`, `skipped`, `artifact`,
   `reused`, `revision`), `outputDirectory`, and the diagnostics grouped by document in
   `diagnostics`, each a `uri` with its `diagnostics` in the shape of `publishDiagnostics`. Unlike
   a pull, a build writes: `<folder>/build/xtc/embedded/lib/<module>.xtc`, `dependencies/` and
   `manifest.json` ([Embedded build and run](#embedded-build-and-run)).

Of the `xtc/` messages, other clients may rely on `xtc/busy`, `xtc/healthCheck`, `xtc/build`,
`xtc/run` with `xtc/runOutput`, `xtc/runExited`, `xtc/runInput` and `xtc/stopRun`, `xtc/tests` with
`xtc/testEvent`, and the `xtc/languageServiceStatus` fields named here. The others serve the
editors' own features and change with them. An incompatible change to any `xtc/` message raises
`xtcProtocol`; a new message, or a new field that a client may ignore, keeps it.

## Context-Aware Completion

The tree-sitter adapter classifies the cursor context before returning completions,
filtering results to show only what makes sense at that position:

| Context | Trigger | What is shown |
|---------|---------|---------------|
| After `.` | `.` trigger char | Methods and properties from the enclosing class body |
| In type position | Typed | Only type names (classes, interfaces, enums, mixins, services, consts) |
| After `extends`/`implements` | Typed | Only type names |
| After `@` | Typed | Known annotation names (common ones + annotations found in the file) |
| Inside `import` statement | Typed | Qualified names from the workspace index |
| Default (anywhere else) | Typed or Ctrl+Space | Full set: keywords + built-in types + document symbols + imports |

Context detection works by examining the AST node ancestry at the cursor position.
For example, if the cursor is inside an `annotation` node, only annotation names are
returned; if inside a `type_expression` or `type_name` node, only type completions
appear.

### Limitations of syntax-only completion

Because the tree-sitter adapter has no semantic model, member completion after `.`
is limited to the current class body's declarations. It cannot resolve:
- The actual type of the expression before the `.` (e.g., `person.` cannot show
  `Person`'s members if `Person` is defined in another file)
- Inherited members from supertypes
- Method overloads or return type narrowing
- Conditional mixins or generic type parameters

### Compiler-backed completion

Compiler completion enumerates accessible members with receiver-substituted types, visible
locals/parameters with shadowing and narrowing, and static/imported names in supported cursor
contexts. Incomplete-call signatures use compiler argument fitting and generic inference, without
claiming an overload has been selected. It does not cover broader malformed expressions and
callable forms, and has no smart import suggestions or relevance ranking.

## Key Components

| Component | Description |
|-----------|-------------|
| `XtcLanguageServer` | LSP protocol handler, wires all LSP methods to adapter |
| `Adapter` | Interface defining core LSP operations |
| `AbstractAdapter` | Base class with shared logging, hover formatting, utilities |
| `FormattingConfig` | Formatting configuration with defaults and config file resolution |
| `LanguageConstants` | Shared keywords, built-in types, symbol mappings |
| `MockAdapter` | Regex-based implementation for testing |
| `TreeSitterAdapter` | Tree-sitter based syntax intelligence |
| `XdkAdapter` | Serialized compiler worker, bundled XDK, diagnostics and document lifecycle |
| `SemanticModel` / builder | Immutable per-analysis semantic facts and queries; no retained compiler objects |
| `XdkDependency` | Immutable module bytes, revisioned symbol keys and optional detached source locations |
| `XdkBuild` | Embedded build of a source-module order into `build/xtc/embedded`, with per-module outcomes |
| `EmbeddedRuns` | `xtc/build`/`xtc/run` service: builds on the compile queue, then runs in the execution worker |
| `DebugSessions` | DAP sessions over the client connection; each is `dap-server`'s `XtcDebugServer`, launching through `EmbeddedRuns` |
| `RunWorkerProcess` / `RunWorker` | The execution worker JVM and its JSON-lines control protocol |

## Building

```bash
# Build the project (with lang enabled)
./gradlew :lang:lsp-server:build -PincludeBuildLang=true -PincludeBuildAttachLang=true

# Run the default tests: all but the slow and heavy ones, each parameterized test with its first case only
./gradlew :lang:lsp-server:test -PincludeBuildLang=true -PincludeBuildAttachLang=true

# Run every test and every case, the slow and heavy ones too
./gradlew :lang:lsp-server:test -PlspTests=all -PincludeBuildLang=true -PincludeBuildAttachLang=true

# Create fat JAR with all dependencies
./gradlew :lang:lsp-server:fatJar -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

Tests run in separate JVM workers, half the machine's cores by default and at most eight, each
reusing its own bundled XDK repository. Test methods remain sequential within each JVM because some
tests change compiler globals. Use `-PlspTestForks=1` to run with one worker on memory-constrained
machines.

The tests come in three tiers, by their JUnit tags:

| Tier | Annotation | Tests | In the default run |
|---|---|---|---|
| default | none | everything else: the compiler regressions, protocol and server tests, and a 36-cycle retention test covering every expression/header variant | yes |
| `slow` | `@Slow` | tests that start real processes: execution workers, `xtc` commands, a program under the debugger | no |
| `heavy` | `@Heavy` | long repetition workloads: the extended 120-cycle retention workload and the repeated builds, runs and debug sessions on one worker | no |

The Tree-sitter adapter's own tests, tagged `tree-sitter` (`@TreeSitter`, which marks
`TreeSitterTestBase`'s subclasses too), run in no tier unless `-PlspTreeSitterTests=true`: the
compiler adapter is the default, and Tree-sitter a selectable syntax-only one. The property also
runs `compilerStdioTest`'s Tree-sitter server cases. Its grammar and native libraries are built
either way, as the server bundles them.

The default run also runs only the first case of each parameterized test: `ParameterizedCases`, a
JUnit extension that `junit-platform.properties` registers, disables the other cases, which the
reports count as skipped.

`-PlspTests` chooses them: `default` (or none) runs the default tier, `all` runs every test and
every case, and any other value is a JUnit tag expression for the tests to run, with every case,
such as `slow`, `heavy`, `"slow | heavy"`, or `"!slow & !heavy"` for the default tests with every
case. The focused tasks, such as `graphQueryTest`, follow it too. A test that starts processes is
`@Slow`, and a long workload is `@Heavy`; a test may be both. A run from the IDE runs every case.
`-Plsp.retentionCycles=N` controls the extended retention workload's length.

PR CI and master pushes run the default tier and the packaged-server stdio tests
(`compilerStdioTest`, tagged `compiler-stdio`, which only that task runs). The nightly build runs
every tier. None of them runs the Tree-sitter tests or parses the XDK corpus with the Tree-sitter
grammar: dispatch **Verify Commit** with **include-lang** and **tree-sitter-tests** for those.
For a fresh run, add `--rerun-tasks --no-build-cache` and inspect the JUnit XML under
`build/test-results/test` and `build/test-results/compilerStdioTest`.

To run every tier before merging, dispatch **Verify Commit** on the branch with both
**include-lang** and **lsp-heavy-tests** enabled.

## Command line

Besides the language server, which `java -jar lsp-server-<version>-all.jar` starts (`--stdio` and
any argument it does not know, which it warns of, start it too), the fat JAR,
`build/libs/lsp-server-<version>-all.jar`, has two entry points that need no editor: a formatter
and a debug adapter. Neither starts the language server.

### Versions

```bash
java -jar lsp-server-<version>-all.jar --version
```

prints what a client of the server gets, without starting the server or writing a file: its name
and version, as `serverInfo` has them; `xdkCommit`, the commit that the bundled XDK, the compiler
that analyzes the code, was built at, `?` where the build names none; and `xtcProtocol`, the version
of the `xtc/` messages:

```text
Ecstasy Language Server 0.5.1-SNAPSHOT
xdkCommit 0123456789abcdef0123456789abcdef01234567
xtcProtocol 1
```

### Formatting files

```bash
# List the files that formatting would change; exits with 1 if there are any
java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter --check src/main/x

# Rewrite them in place, and list them
java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter --write src/main/x

# Print one file's formatted text
java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter src/main/x/App.x
```

It formats as the server does for an editor that sets nothing itself: with the compiler adapter's
formatter, and each file's `.editorconfig` settings over the Ecstasy defaults, `end_of_line` too
([Formatting Configuration](#formatting-configuration)). A folder stands for the `.x` files under it
that are not links, and a file named twice is formatted once. The files are read and printed in
UTF-8.

`--write` replaces each file at once: a new file in its folder, with the formatted text, takes its
place, so that the file never has part of the old text and part of the new. The new file keeps the
POSIX group and permissions, but not ACLs or extended attributes. Where a new file cannot take the
place of the old one, or would lose more, `--write` writes into the file itself instead: when the
folder may not be written, when the file has other hard links, and when the user running it does not
own the file or is not in its group. Written in place, the file keeps its owner, group, links, ACLs
and attributes, but a write that fails partway may leave part of the new text.

Exit code 1 only ever means that files would change; 2 means that the run failed, and the first line
on stderr says why. A usage error, a file that cannot be read, is not UTF-8 or cannot be written,
stdout that cannot be written, and a run that finds no `.x` file end the run with 2. A file that it
does not format, as the lexer refuses it or as its formatted text would have other tokens, gets a
line of its own and is left as it is, printed so without an option, while `--check` and `--write`
go on with the other files, and the run exits with 2. It writes nothing but the files it rewrites:
its warnings, such as for a folder without `.x` files among others or an `.editorconfig` value it
ignores, go to stderr, and there is no log file.

### Debugging over stdio

```bash
java -jar lsp-server-<version>-all.jar --dap [<folder>...]
```

speaks the Debug Adapter Protocol over stdin and stdout, so that any DAP client can debug a program
that runs with `--debug listen:<host>:<port>`. Start the program, for example with
`xtc run --debug listen:127.0.0.1:5005,suspend src/main/x/App.x`, then send `initialize`, `attach`
with `{"port": 5005}` (and `host` and `token`, if the program has them), the breakpoints, and
`configurationDone`. The debugger finds the sources of the program's modules under the folders
given, the working directory by default. `disconnect` detaches, and the program runs on; the
adapter reads nothing after it, and exits with 0 once it has answered it, whether or not its stdin
ends. When its stdin ends first, the adapter answers the requests it has read, waiting up to 15
seconds for them and up to 10 more for the events they send after their answers, and exits with 0.
A folder that is not one, input that is not framed as DAP says or is not DAP, and stdout that cannot
be written exit with 2, and the first line on stderr says why.

This mode only attaches. A `launch` builds the module with the server's compiler, from the editor's
workspace and the Gradle build model that the editor applies, which this mode has none of, so it is
answered with an error that says so. Only DAP goes to stdout: warnings go to stderr, and the rest to
the [server log](#log-file-location).

## Tree-sitter Native Library

The tree-sitter adapter requires native libraries (`libtree-sitter-xtc`). These are built
on-demand using Zig cross-compilation for all 5 platforms and cached in
`~/.gradle/caches/tree-sitter-xtc/`.

See [tree-sitter/README.md](../tree-sitter/README.md) for details.

## Configuration Reference

The [configuration reference](../doc/configuration.md) lists every setting, property, environment variable and path of the lang tooling, with the code that reads each.

It also says how `xdkProperties` resolves a property, from the environment, the Gradle properties,
the JVM's system properties and the root's property files.

### Examples

```bash
# Run IntelliJ sandbox with DEBUG logging
./gradlew :lang:intellij-plugin:runIde -Plog=DEBUG

# Run LSP server tests with TRACE logging
./gradlew :lang:lsp-server:test -Plog=TRACE

# Build with mock adapter (no native dependencies)
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=mock

# Set log level via environment (persists across commands)
export XTC_LOG_LEVEL=DEBUG
./gradlew :lang:intellij-plugin:runIde
```

## Logging

The LSP server logs to a file, and its warnings and errors also to stderr, which IntelliJ shows in LSP4IJ's
Language Servers window and VS Code in the server's output channel. Stderr also gets the startup banner, which
names the file, and a line that names it again once the editor has initialized the server.
`-Dxtc.logs.stderrLevel=INFO` or `XTC_LSP_STDERR_LEVEL=INFO` puts the rest on stderr as well.

### Log File Location

```bash
~/.xtc/logs/lsp/server-*/server.log
```

Log messages use SLF4J with a short class name (`%logger{0}`) to identify their source:

| Logger Name | Source |
|-------------|--------|
| `XtcLanguageServer` | LSP protocol handler |
| `XtcLanguageServerLauncherKt` | Server startup |
| `XdkAdapter` | Compiler adapter |
| `TreeSitterAdapter` | Syntax-level intelligence |
| `MockAdapter` | Regex-based adapter |
| `XtcParser` | Tree-sitter native parser |
| `XtcQueryEngine` | Tree-sitter query execution |
| `WorkspaceIndexer` | Background file scanner |
| `WorkspaceIndex` | Symbol index |

### Compiler queue and API timing

Execution tracing is enabled at INFO in ordinary runs and tests. Each process writes JSON lines to
`~/.xtc/logs/lsp/server-<pid>-<process-start>/lsp-trace-<pid>-<process-start>.jsonl`, besides stderr and the server log.
Use `XTC_LSP_TRACE_DIR` or `-Dxtc.trace.directory` to select a directory; use
`XTC_LSP_TRACE_LEVEL=OFF` or `-Dxtc.trace.level=OFF` to disable it. System properties take precedence.
Files roll at 10 MB by default with seven days/50 MB of archives retained per stream.
Active files are additional. Machine-local plugin settings control these limits and keep up to
five stopped-server sessions; pruning runs on startup and protects active processes. A running server
holds an OS lock on `server.lock` in its session directory, which the system releases when the process ends,
and pruning keeps a session whose lock is held whatever the PID and start time in its name say; a session
without that file, from an earlier server, is judged by them. Use
`XTC_LSP_LOG_DIR` or `-Dxtc.logs.directory` to change the parent directory for both logs; an
explicit trace-directory override remains independent. Export from either plugin saves bounded
recent tails and status, with truncation described in the ZIP manifest.

Each event records sequence, wall time, process/thread, operation, URI and span/parent IDs.
Compiler queue events include `queueSize` and the ordered `queuedJobs` list, plus separate
`debouncingSize`/`debouncingJobs` and `runningSize`/`runningJobs`. Job labels have the form
`#91 compile file:///workspace/Startup.x`; cursor, project-query and rename-proof jobs are named too.
Submission, enqueue and execution counters distinguish debounce/coalescing from actual compiler work.
Cancellation of running work remains visible until the worker returns. `waitMs` includes debounce;
`runMs` measures execution and `elapsedMs` includes the entire job lifetime.

Javatools spans time full/source-tree/cursor compilation, parser/lexer operations, dependency
read/write, TypeInfo queries, footprint inspection and semantic-copy phases. AST/constant getters
inside a copy phase are included in its duration rather than emitting a line for every getter.
`activeApiThreads` counts threads inside instrumented API boundaries; nested calls on the same
thread do not imply parallel compilation. A returned compilation can still contain diagnostics.
Source discovery, which parses the headers of a workspace's files to find its modules, writes two
events of kind `discovery` per discovery, for a `walk`, `file-events`, a `document`'s text, or a
search of `consumers` or a `build-model` that reads several: `start`, so that one that never ends
shows, and `discovered` at its end, with its `outcome`, how many headers it parsed (`parses`), their time in all (`parseMs`) and the longest (`longestParseMs`), and
the three slowest (`slowest`, each a URI and its milliseconds). The parses' own javatools events,
`Parser.parseModuleName` and `Parser.parseSource(partial-discovery)` for each file, are written only
at DEBUG.
Request spans run from server receipt through reply serialization/write; they include asynchronous
queue waits, but not the editor's later rendering time. A request (`lsp-request`) writes two events:
`start`, and `end` with its `outcome` and, for a reply the server wrote, `writeMs`, so that the reply
was ready at `elapsedMs` less `writeMs`; a request with no `end` has not been answered. The server's
work for a request (`lsp-query`, the request's child) writes `start` and `end` too, the end with its
`outcome` and the time each phase was reached, in milliseconds from the query's start:
`analysisReadyMs`, `startedMs`, `backendCompleteMs` and `convertedMs`, each absent when the query
ended before it. At DEBUG (`xtc.trace.level`), each phase
is also an event when it is reached (`analysis-ready`, `started`, `backend-complete`, `converted`),
so that a query that never ends shows how far it came, and a query's `end` also says what it
answered: for a diagnostic pull, the report's kind, result ID and items by severity and code, and
each related document's report by its result ID and number of items. An answer that repeats the
document's previous one has only what was asked (`previousResultId`) and `"answer": "repeated"`, as
a client that pulls every few seconds gets the same answer most times. Notifications record
document versions and diagnostic counts. Source buffers, protocol payloads and exception messages
are excluded.

JVM test logs and traces share retained `build/reports/server-logs/server-<PID>-<start>/` directories; packaged-server tests use per-test
subdirectories there so their traces survive temporary workspace cleanup. IntelliJ playbook runs
place each child server's trace in their report's `server-trace/` directory, preserving restarts as
separate files.
The IntelliJ provider forwards the trace directory/level JVM properties to its child server.

### Following a run through the logs

Embedded builds, runs and the execution workers log lines with the same `key=value` fields, so one
run can be followed from its build to the worker that ran it:

- `XdkAdapter`: `embedded build: build=28 scope=... outcome=succeeded modules=Logged@614fdb35d3c9`.
  A build's ID is that of its compiler queue job, the `id` of the trace's `embedded-build` events.
  Each module is given with the start of its artifact's revision (SHA-256), and `(reused)` when an
  earlier compile supplied it.
- `DebugSessions`: `debug session launches a run: session=... run=...`, for a debug session's run.
- `EmbeddedRuns`: `run starting: run=correlated build=28 artifact=Logged@614fdb35d3c9 debug=false`,
  with ` gradle=:app` after it where the run takes its Gradle project's run settings from the
  imported model; instead `run not started` when the build failed, or `run stopped before it started`.
- `RunWorkerProcess`: `run assigned: workerRun=1 run=correlated worker=87623 generation=1 module=Logged
  method=run`, then `run exited: ... code=7` (or `error=...`) and `execution worker after a run:` with
  what the worker kept. `worker` is the worker's process ID, `generation` counts the workers this
  server started, from 1, and `workerRun` is the worker's own number for the run. A worker's
  `started`, `ready`, `serves no further run` and `exited` lines give the same `worker` and
  `generation`. A worker with JVM options from Gradle has ` options=[...]` at the end of its `started`
  line and of its runs' `run assigned` lines. What a worker's JVM writes to its standard output and error
  outside the protocol, as `-Xlog` does, goes to the output of the run it hosts. Outside a run, the first
  20 lines of standard output are logged at debug, `execution worker output outside a run:`, and their
  number when it exits; the first 20 of standard error are warnings, `execution worker errors outside a
  run:`, as an idle worker's crash says why there, and when it exits a warning has their number and the
  last 20 of the rest.

```bash
grep -E 'run=correlated|build=28 |worker=87623 ' ~/.xtc/logs/lsp/server-*/server.log
```

### Tailing Logs

```bash
tail -f ~/.xtc/logs/lsp/server-*/server.log
```

## Code Formatting

The LSP server provides three levels of formatting support:

| Capability | Trigger | What It Does |
|------------|---------|--------------|
| **Document Formatting** | Reformat action (`Ctrl+Alt+L`) | Adapter-specific indentation/layout plus configured whitespace cleanup |
| **Range Formatting** | Format selection | The same rules, confined to the selected lines |
| **On-Type Formatting** | Typing `Enter`, `}`, `)`, `;` | Auto-indentation using the adapter's syntax model; compiler mode uses its Java lexer |

Compiler mode uses the Java lexer for nesting/operator continuation indentation, wrapping at
expression/list token boundaries using `maxLineWidth`, and standalone block-comment margins.
Code and literal token spellings are verified after formatting. Literal/template contents and
relative comment layout are preserved, and literals are not split. With `wrapComments` (off by default), a doc or
block comment's paragraphs that run past `maxLineWidth` are refilled (`XdkCommentReflow`).
Range formatting is confined to selected lines. On-type formatting adjusts indentation without
wrapping lines. A lexical error refuses formatting.

### On-Type Formatting (Auto-Indent)

In Tree-sitter mode, typing a trigger character uses the Tree-sitter AST context to
determine the correct indentation and sends back edits to fix it. It takes into account:

- Nesting depth (counts matched braces across the entire file, not just the current line)
- Continuation lines (`extends`, `implements`, `incorporates`, `delegates` get double indent)
- Switch/case indentation (`case` labels at the same indent as `switch`)
- String literal awareness (no indent adjustment inside strings)

**Trigger characters:**

| Character | Behavior |
|-----------|----------|
| `\n` (Enter) | Indent the new line based on what the previous line ends with: `{` adds one indent level, `case ...:` adds one level, continuation keywords use double indent, `}` maintains brace indent |
| `}` | Outdent the closing brace to match the line where the corresponding `{` lives |
| `)` | Outdent the closing parenthesis to match the line where the corresponding `(` lives |
| `;` | Reserved for future use (currently no-op) |

### Formatting Configuration

A checked-in `.editorconfig` file is the project-level source of truth, with editor settings as
fallback.

**Resolution order** (highest priority first):

1. The file's `.editorconfig` files, read at each formatting request, from its directory up to one
   with `root = true`; an editor can turn this off (`xtc.formatting` `editorConfig`)
2. Editor settings forwarded via `workspace/configuration`: IntelliJ Code Style settings
   (Settings > Editor > Code Style > Ecstasy) or VS Code's `xtc.formatting`
3. LSP `FormattingOptions` from the editor (`tabSize`, `insertSpaces`)
4. Ecstasy defaults (4-space indent, 8-space continuation, no tabs)

The LSP specification only provides `tabSize` and `insertSpaces` in `FormattingOptions`;
the continuation indent, max line width and the other settings come from `.editorconfig` or the
editor's settings. The [configuration reference](../doc/configuration.md) lists the `.editorconfig`
properties the server reads.

**Defaults:**

| Setting | Value | Convention |
|---------|-------|------------|
| Indent size | 4 spaces | Matches `lib_ecstasy/` source style |
| Continuation indent | 8 spaces | For `extends`/`implements` lines |
| Tab character | Never (spaces only) | Ecstasy convention |
| Max line width | 120 | Standard for modern codebases |
| Brace style | K&R (opening `{` on same line) | Ecstasy convention |

The IntelliJ plugin provides a Code Style settings page (Settings > Editor > Code Style > Ecstasy)
where users can configure indent size, continuation indent, tab usage, and right margin. These
settings are forwarded to the LSP server via `workspace/configuration` at startup and whenever
the configuration changes. The server uses them where no `.editorconfig` file sets a value.

## Known Issues: IntelliJ Platform and LSP4IJ

Issues in third-party dependencies that affect the Ecstasy IntelliJ plugin. These are not bugs in our code
but behaviors we must work around.

### LSP4IJ Issues

| Issue | Impact | Workaround | Reference |
|-------|--------|------------|-----------|
| **Duplicate server spawning** | LSP4IJ may call `start()` concurrently for multiple `.x` files, briefly spawning extra LSP server processes | Harmless -- extras are killed within milliseconds. We guard notifications with `AtomicBoolean` to avoid duplicates | [lsp4ij#888](https://github.com/redhat-developer/lsp4ij/issues/888) |
| **"Show Logs" link in error popups** | When the LSP server returns an error (e.g., internal exception), the error notification shows "Show Logs" / "Disable error reporting". The "Show Logs" link opens `idea.log`, **not** the LSP server log file, and may be unclickable | Tail the actual LSP log directly: `tail -f ~/.xtc/logs/lsp/server-*/server.log`. Also check the LSP Console: **View -> Tool Windows -> Language Servers -> Logs tab** | LSP4IJ limitation |
| **Error notification popup not actionable** | The `textDocument/semanticTokens Internal error` popup's links ("Show Logs", "Disable error reporting", "More") may not respond to clicks in some IntelliJ versions | The popup auto-dismisses. Check the LSP Console Logs tab for the actual server-side stack trace | LSP4IJ UI limitation |

### IntelliJ Platform Issues

| Issue | Impact | Workaround | Reference |
|-------|--------|------------|-----------|
| **`intellijIdea()` downloads Ultimate (IU)** | JetBrains deprecated `intellijIdeaCommunity()` in Platform Gradle Plugin 2.11 for 2025.3+. The replacement `intellijIdea()` downloads IntelliJ Ultimate which bundles 50+ plugins requiring `com.intellij.modules.ultimate`. These all fail to load with WARN messages | We disable `com.intellij.modules.ultimate` and Kubernetes plugins in `disabled_plugins.txt` via the `configureDisabledPlugins` task. Remaining warnings are cosmetic | JetBrains 2025.3 unified distribution |
| **EDT "slow operations" / "prohibited" warnings** | IntelliJ reports plugins that perform I/O or heavy work on the Event Dispatch Thread | Ensure no IntelliJ platform API calls are in `init {}` blocks or constructors. The LSP connection provider configures commands in `init {}` using `JavaProcessCommandBuilder` which is safe | IntelliJ strict EDT enforcement |
| **CDS warning in tests** | `[warning][cds] Archived non-system classes are disabled because the java.system.class.loader property is specified` appears in test output | Harmless -- IntelliJ sets `-Djava.system.class.loader=com.intellij.util.lang.PathClassLoader` for plugin classloading. Suppressed with `-Xlog:cds=off` in test config | Standard for all IntelliJ plugin tests |

### Debugging Tips

**Where to find logs:**

| Log | Location | Contents |
|-----|----------|----------|
| LSP server log | `~/.xtc/logs/lsp/server-*/server.log` | All server messages, such as `XtcLanguageServer`'s and the adapter's (`XdkAdapter`, `TreeSitterAdapter`) |
| IntelliJ `idea.log` | Sandbox `log/idea.log` (path shown at `runIde` startup) | Platform errors, plugin loading, EDT violations |
| LSP Console (IDE) | **View -> Tool Windows -> Language Servers -> Logs** | JSON-RPC traces, server stderr |
| Gradle console | Terminal running `runIde` | Build output + tailed LSP log (real-time) |

**When "Show Logs" doesn't work:**

The LSP4IJ error popup's "Show Logs" link points to `idea.log`, which typically does not
contain the actual LSP server error. Instead:

1. Open the **Language Servers** tool window (bottom panel, next to Terminal)
2. Select **Ecstasy Language Server** -> **Logs** tab
3. Look for `SEVERE:` or stack traces in the log output
4. Or tail the server log directly: `tail -f ~/.xtc/logs/lsp/server-*/server.log`

**When IntelliJ complains about "slow operations":**

IntelliJ 2025.3 strictly enforces EDT rules. If you see "plugin to blame: Ecstasy Language Support"
in slow operation reports:

1. Check `idea.log` for the exact stack trace (search for "SlowOperations")
2. The stack trace shows which of the plugin's code ran on the EDT
3. Fix: move the offending call to a background thread or `ApplicationManager.executeOnPooledThread()`

## Documentation

- [Tree-sitter Feature Matrix](../tree-sitter/doc/functionality.md) - What Tree-sitter can/cannot do
- [Compiler architecture](../../javatools/lsp-compiler.md) - Embedding, diagnostics and source-analysis contracts
- [Manual playbook](../doc/manual-test-plan.md) - Feature examples, native tests and client limitations

The server uses UTF-16 positions and adapts hover, outline, symbol
kinds and push diagnostic metadata to client capabilities. Long compiler queries support negotiated
work-done progress and request-owned cancellation. Refresh requests are coalesced for negotiated
diagnostics, semantic tokens, inlays, lenses and folding. `$/setTrace` accepts `off`, `messages` and
`verbose`; server `$/logTrace` messages include timing and correlation metadata without source
buffers. Client-supplied partial-result tokens stream bounded batches for references, workspace
symbols/diagnostics, outlines, navigation and hierarchy relations. Ordinary requests retain full
responses. Tree-sitter's initial workspace scan reports progress until it finishes.

The compiler adapter copies successful constant-initializer facts before the initializer's temporary
method is discarded, preserving navigation and rename.
Completion kinds and code-action forms/preferred metadata follow negotiation; legacy action clients
use one-use, revision-checked commands only if they support `workspace.applyEdit`.

### Library document content

Matching bundled library declarations answer hover and Go to Definition directly, including declarations
not previously referenced by a consumer. Ambiguous source spans answer nothing.
Supporting clients receive `ecstasy-library` URIs through LSP 3.18 `workspace/textDocumentContent`.
URIs include the binary and source-archive revisions; registered content comes from the matching
bundle, never from an arbitrary path or an editor overlay. Compiler input replacement refreshes
fetched views; immutable revision URIs keep their original text. Closing the server retires its
content registry. Clients without this capability retain protected file views (LSP4IJ).
External host source indexes remain host-owned file locations: they supply declaration ranges,
not verified source text, and are not silently promoted to virtual library snapshots.

The server has no `textDocument/moniker` provider. Neither editor uses monikers: LSP4IJ never sends the request,
and VS Code has no moniker view.

## Compiler inline completion

Compiler mode negotiates `textDocument/inlineCompletion` separately from popup completion.
Suggestions reuse copied semantic facts and replace only a prefix ending at the caret. Automatic
requests offer one unambiguous name/value; explicit requests can offer alternatives. Selected
popup items constrain both range and extension. Imports requiring additional edits, snippets with
placeholders, mid-token edits and read-only libraries are excluded. Cancellation and newer
versions retire pending suggestions. No generative service is involved.

Both editor clients have native providers. IntelliJ's direct invocation sends Automatic and omits
popup selection.
