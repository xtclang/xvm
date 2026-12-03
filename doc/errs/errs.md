**Embedded build and run (2026-10-15):** both IDEs can build with the language server's compiler and
run in a persistent execution worker JVM, beside the Gradle path: VS Code `xtc.build.mode`, IntelliJ
Build, Execution, Deployment › Ecstasy. This is a first delivery of R2–R5 in the
[execution plan](plan-embedded-execution.md#first-delivery-2026-10-15); debugging
is not included, and followed as R6–R13, done by 2026-11-03
([remaining.md](remaining.md#3-embedded-run-and-debugging)). Commits, extraction targets and validation are in the
[integration plan](errs-integration-plan.md#embedded-build-and-run-r2r5-2026-10-15).

**Build/test artifact retention (2026-10-06):** cleanup reduced this checkout from approximately
23 GiB to 13 GiB while preserving all Git worktrees and compact test receipts. Gradle editor tests
now retain five completed payloads, protect pinned/unfinished runs and remove disposable IntelliJ
sandbox state after confirmed shutdown. Native IntelliJ reuses its matching signed installation;
backend traces share process-log retention. See the
[cleanup receipt](errs-integration-plan.md#build-and-test-artifact-retention-2026-10-06).

**Compiler default (2026-10-06):** compiler mode now ships by default in `gradle.properties`,
packaged server metadata and missing-metadata fallbacks. Explicit Tree-sitter/mock builds remain
available. The three adapter-selection regressions and a no-override IntelliJ START/X135 run pass.
Earlier entries describing Tree-sitter as the shipped default are historical. See the
[default checkpoint](errs-integration-plan.md#compiler-default-2026-10-06).

**Machine-local JVM settings and log support (2026-10-06):** both clients now validate JVM tuning
and log retention before replacing launch settings. Saving requires an explicit restart. Server
logs are isolated by PID/start time; export creates a bounded ZIP of recent logs, timing traces and
status. Shared X269/X270 bring the catalog to 275 cases. The selected tests pass: 3 server-log
regressions, 3 development-tail regressions, 117 IntelliJ units, 44 VS Code extension tests and
X135/X269/X270 in both editors. IntelliJ required a corrected Restart selector and focused rerun;
see the [contract and receipt](errs-integration-plan.md#machine-local-jvm-settings-and-log-support-ui5ui6-2026-10-06).

**Ordered compiler libraries and attached sources (2026-10-06):** both editors now expose ordered
external binary paths and per-module source-directory attachments. Null paths inherit Gradle;
empty paths remove external libraries while retaining the bundled XDK. Attachments supply read-only
navigation snapshots, not writable compilation units. Invalid replacements retain accepted inputs.
Shared X266–X268 extend the catalog to 273 cases. The final headless/client gate passes 33
backend tests, 114 IntelliJ units and 41 VS Code extension tests without failures or skips.
X266–X268 pass both editors after the URI and fixture corrections; existing X254 retains UP25
in IntelliJ. Exact native validation and corrections are recorded in the [batch receipt](errs-integration-plan.md#ordered-libraries-and-attached-sources-batch-ui3ui4ui6-2026-10-06).
No AST or Java embedding API change was needed.

**Compiler workspace synchronization (2026-10-05):** both clients now aggregate evaluated nested
Gradle builds, refresh previously imported inputs after successful native Gradle sync/tasks, show
processed-resource readiness, and retire imports when their project/folder closes. Shared
X129/X260–X265 pass both editors (IntelliJ across the initial run and focused corrections).
The batch passes 112 IntelliJ units, 37 VS Code extension tests, three Gradle model tests and five
backend build-model tests. Testing exposed late daemon publication after cancellation and an
IntelliJ malformed-report summary failure; both are fixed with regressions. The catalog now has
270 cases; this batch did not rerun all 270. See the [contract, receipts and commit map](errs-integration-plan.md#compiler-workspace-synchronization-batch-ui5ui6-2026-10-05).

**Post-rebase acceptance (2026-10-05):** master `7a4e29e577` is integrated and lease-pushed.
The fresh headless batch passes 3,068 tests with 54 existing skips. VS Code 1.140.0 is the sole
minimum/test baseline: 34 smoke tests pass; the 267-case catalog passes 266 and retains X218/UP23.
IntelliJ covers all 267 cases across the full attempt and corrected continuation: 265 pass, two
retain UP25/UP26 partial status, and there are zero IDE errors. Two fixture-isolation failures
were repaired and rerun; this is not an uninterrupted green full run. Both editors' lifecycle
checks pass. See the [complete receipt](errs-integration-plan.md#modern-vs-code-baseline-and-complete-rebase-acceptance-2026-10-05)
and [rebase commit map](errs-rebase-2026-10-05.tsv).

UI5/UI6 now guards compiler build imports in both editors: cancellable project-owned progress,
one import at a time, and acceptance only after successful task completion and model validation.
Failed/canceled output cannot replace the previous model through a watcher read. All 106 IntelliJ
unit tests, 34 VS Code extension tests and X129 in both editors pass. Shared X260–X262 now also
pass both editors, including the visible import Cancel button, overlap refusal, rejected output
and retry. The first IntelliJ X260 attempt exposed a fixture retirement assumption, corrected in
its focused rerun with zero IDE errors. See the [implementation and receipt](errs-integration-plan.md#compiler-import-progress-and-accepted-model-ownership-ui5ui6-2026-10-05).
The [shared acceptance receipt and remaining UI list](errs-integration-plan.md#shared-compiler-import-acceptance-and-remaining-ui-work-2026-10-05)
keeps advanced runtime controls and broader settings acceptance open;
ordered library/source-attachment controls are implemented by the October 6 batch above;
automatic build sync and import retirement are now covered by the synchronization batch above. Color support awaits a recognized Ecstasy API; notebooks are explicitly deferred.
Five separately committed local LSP4IJ repairs are recorded in the [upstream register](errs-upstream-issues.md);
they are unpushed and not installed in this branch. UP17 remains an open IntelliJ Platform defect.

L82 has a new combined post-fix backend checkpoint: **2,991 passed, 44 existing skips, zero failures**.
Real platform sources exposed a recursive-type adapter crash and repeatable empty-thread-local
retention on a long-lived compiler worker; both now have regression-tested fixes in separate commits.
The [L82 receipt](errs-integration-plan.md#l82-combined-regression-and-retention-checkpoint-2026-10-05)
records the before/after evidence, remaining native acceptance and extraction boundaries.
Both 264-case editor catalogs have been exercised. VS Code retains UP23. The
[local IntelliJ repairs](errs-integration-plan.md#l82-intellij-refresh-and-vfs-repair-2026-10-05)
now cover 262 passes plus two known partial cases across two segments, with zero IDE errors or
freeze dumps. UP27 is locally bridged; redundant UP03 waits are removed, while generic upstream
VFS waits remain. A corrected native popup-harness failure means one uninterrupted clean full run
is still pending. The new client/launcher regressions bring the focused plugin suite to 98 passes.
No embedding or AST API change was needed. Compiler inlay hints remain enabled by default;
the former disabled syntax-adapter placeholder is now an active negative capability test.

L76 validation: 46 backend/protocol tests and the packaged UTF-16 round trip pass, without failures
or skips. VS Code `run-B6sogF` passes X7/X31/X255–X258. IntelliJ
`run-13088584184602426732` passes START/X7/X31/X255/X256/X258, with X257 explicitly partial for
UP26 and zero IDE failures. Both drivers compile and formatting checks pass. See the
[L76 contract and commit map](errs-integration-plan.md#l76-compiler-inline-completion-2026-10-05).

L75 is implemented and validated: negotiated read-only library content/refresh and direct artifact
monikers in matching bundled source views. VS Code passes all six selected cases; IntelliJ passes
five plus startup, and X254 passes its file-fallback checks with explicit partial status (UP25).
No AST/Java embedding changes were needed. See the [contract, limits and receipts](errs-integration-plan.md#l75-read-only-library-content-2026-10-05).

L74 is implemented and validated: portable artifact identities now match source declarations and
binary consumers through `textDocument/moniker`. Shared X31/X252/X253 pass in both editors.
No AST changes were needed. L75 subsequently adds read-only document content/refresh;
see the [contract, limits and receipts](errs-integration-plan.md#l74-artifact-identities-2026-10-05).

L81's bounded acceptance is complete: both editors pass real visible Cancel, dependency refresh,
late report ownership and new X259 displayed-inlay/settings/restart overlap. VS Code now also passes
two windows sharing one Electron process, with independent compiler PIDs and hot-exit restoration.
The 19 focused backend/transport checks pass without failures or skips. UP15 remains an explicitly
recorded upstream error-classification defect; reader recovery is verified. Full-catalog, scale and
cross-platform release acceptance remain in L82. See the [closure receipt and extraction map](errs-integration-plan.md#l81-native-acceptance-closure-2026-10-05).

Upstream defects and compatibility bridges are tracked in [errs-upstream-issues.md](errs-upstream-issues.md).

L80 final capability audit: current response producers and all 26 adapter provider gates are now
reviewed. Missing link-tooltip, per-signature active-parameter and pull-related-information gates
are fixed; legacy signature highlighting is preserved, and compiler rename proposals are advertised
only in compiler mode. No AST/embedding change is needed. See the
[audit and validation](errs-integration-plan.md#l80-final-capability-contract-audit-2026-10-01).
The existing X130 upstream failure and L82 release acceptance remain open.

X130 follow-up: the repaint exception is now reproduced twice **without Ecstasy or any LSP server**
by refreshing Explorer while a rename participant is pending. The normal X118–X130 run passes the
first twelve cases and reproduces X130 after successful Move/Undo/Redo/resource checks. Its compiler
reply is an empty edit. The latest checked VS Code release and upstream main still contain the
unguarded repaint; no safe extension-side repair was found. A separate native-focus correction fixes
the preceding Undo test failures. See the [X130 diagnosis](errs-integration-plan.md#x130-isolated-host-defect-and-harness-focus-correction-2026-10-01).
The host acceptance failure stays open; isolation is complete and an upstream repair remains.

Current reliability follow-up: four separate checkpoints add the extension-free X130 probe,
shared X146/X147 provider-refresh and late-report regressions, a packaged platform workload, and
an evidence-based remaining-scope checklist. The 152-case catalog's new cases pass both editors:
VS Code passes all eight selected cases; IntelliJ passes the same selection across its initial run
and focused settings correction. Both report zero IDE/host errors in their final selected receipts.
The native test exposed a service-settings ownership gap, now fixed along with the reply-to-EDT
publication window. No compiler AST or embedding API changes were needed.

All 74 packaged stdio and 80 IntelliJ unit tests pass. The platform workload passes thirty overlay
cycles and cancellations across three self-terminating server processes, with unchanged sources;
cold eleven-module diagnostics take about 4.9 seconds and edit-to-outline p95 is 352–366 ms here.
These are local baselines, not release budgets or a prolonged soak. The extension-free X130 probe
did not reproduce the intermittent failure, and X130 passes the selected attempt; the earlier
failed full-catalog receipt is not erased or declared fixed. See the
[current validation receipt](errs-integration-plan.md#reliability-validation-receipt-2026-10-01)
for commit boundaries, measurements, failures and remaining acceptance.

Previous batch: native server text-edit ownership (L80, `992b47f26`) and real editor progress,
cancellation and pending-work restart acceptance (L81, `7a312dd9d`). X144 passes both clients;
X145 passes both clients, including their final full-catalog runs.
A live stack sample also found quadratic lexical line scans; `3987e26c1` fixes them with immutable
per-call indexes, without AST/embedding changes. The catalog contains 150 cases. The broad
compiler/backend/stdio/plugin unit batch and focused performance regressions pass; the extended
360-cycle workload passes with zero retained sampled compiler objects. IntelliJ passes all 150 cases
plus startup in one uninterrupted run, with zero IDE errors and successful shutdown. The corrected
full VS Code run passes 149/150 cases:
all 23 incomplete-query failures are fixed by `f8fa59c86` (38 focused regressions pass).
X130 verifies Move/Undo/Redo and resources but still reports VS Code's post-Paste Explorer repaint
exception. The full catalog is therefore not clean; the native host follow-up remains tracked.
The native run also exposed a closed-tab Save All failure in LSP4IJ; `8254048a0` fixes it and
X139 passes for open and closed tabs. Harness lifecycle/fixture corrections are `cff4c1283`.
Both VS Code test runners now show completed/remaining counts in the status bar; the ordinary
smoke suite passes 23/23. Final backend results are 1,504 passed plus three existing disabled tests,
74 packaged stdio tests passed, and 80 IntelliJ unit tests passed. See the integration plan for
the final receipts, preserved failures and remaining acceptance limits.

Previous implementation checkpoint: three concurrency fixes, L83 detached initializer facts, and
L80/L81 capability/partial-result/indexing follow-ups are committed separately. The shared catalog
then contained 148 scenarios (new X142/X143); backend/transport validation and selected acceptance
in both editors pass, with focused corrections documented in the receipt. The earlier
X136/X137/X140/X141 receipt remains valid for that earlier scope, not this new batch. See the
[follow-up extraction and validation record](errs-integration-plan.md#concurrency-and-initializer-follow-up-batch-2026-09-30)
and [wire-format audit](errs-audit.md#l80-wire-format-and-edit-application-audit). The new generic edit guard is recorded above; the prior receipt does not validate it.

# Threading `errs` through the compiler

Current settings checkpoint: UI1–UI7's bounded editor integration is written in five slices, with
shared X136–X139 (144 scenarios total). X118/X132/X135–X139 pass in both editors, plus IntelliJ
startup with no IDE errors. This is selected acceptance, not a full-catalog rerun. Both editors expose
transport/presentation preferences and effective state; IntelliJ retains native save formatting
because LSP4IJ has no `willSaveWaitUntil` implementation. See the current editor-settings section
in [the integration plan](errs-integration-plan.md#editor-settings-implementation-batch-ui1ui7-2026-09-30).

**Current L70–L72/watch batch:** all six lazy resolve endpoints, IntelliJ's selected-action
Undo/Redo bridge, native batch Move, external source/resource watch ownership, negotiated save
hooks, opt-in incremental synchronization and multiple-range formatting are implemented. The
backend batch passes 1,449 enabled tests (three existing disabled placeholders), 72 packaged
protocol tests; the final plugin suite passes 68 IntelliJ unit tests and 16 VS Code extension tests. Final watcher/recreation and deterministic rename-race
corrections pass another 24 focused backend tests and all 72 protocol tests. Full sync/no save
edits remain the defaults; no incremental compiler or new settings UI is implied.

All 19 selected VS Code cases now have passing receipts: `run-iGx1M2` passes 18 and the corrected
Explorer selection passes X130 in `run-YMDUeW`. The earlier failed Explorer receipts remain recorded;
no applied Move or Undo was retried. IntelliJ passes the same 19 selected cases across
`run-17174738471798629344` and
`run-1746762976235942700`, plus START, with zero IDE errors. This is not a full
140-case rerun. See the [current validation record](errs-integration-plan.md#watcher-move-and-log-view-acceptance-follow-up-2026-09-30).

Both plugins have a server-log show/hide shortcut: **Ctrl+Alt+X, then L** (macOS:
Control+Option+X, then L). It reuses each host's existing log panel; X135 checks the actions.
Formatting is deliberately bounded: Java-lexer indentation, operator continuations, expression/list
wrapping and standalone comment margins, guarded by code/literal token equality. Operator-spacing
normalization, declaration alignment, literal/comment reflow and `xtc-format.toml` are not implemented.

**Previous L69–L71 / PLAT2c checkpoint:** selected native testing fixed a diagnostic-refresh/Rename
deadlock and file-event ordering. It temporarily kept code-action edits eager because LSP4IJ's
lazy path broke Redo; the current bridge replaces that workaround. Previous X124 receipts used
explicit VFS refresh and do not validate the new automatic ownership.

**Earlier hardening batch validated:** L12 fixes anonymous declaration token overlap; L16/L27
add project source-graph settings; L68 adds negotiated pull diagnostics, including closed roots
and result IDs. The combined run passes 861 compiler/backend, 54 packaged-stdio and 50 IntelliJ
unit tests (965 total), with zero failures/errors/skips. Updated X76/X118 and new X123 pass in both
editors; IntelliJ reports zero IDE failures. This is selected acceptance, not a full 128-case
catalog run. See the [batch receipt](errs-integration-plan.md#l12-project-settings-and-l62l68-hardening-batch-2026-09-29)
and the newly found [real-platform blockers](errs-integration-plan.md#platform-demo-blockers-2026-09-29).

**PLAT1 AST correction:** `CompositionNode.getSource()` now handles a typeless `default(...)`
composition before parser parent adoption. It returns null until a real source is available and
uses the ordinary parent source afterward. This is the existing general AST source contract,
not partial/LSP-only behavior; no state or clone work was added. The parsed-enum reproduction and
closed-diagnostic repair regression pass; the full-platform pull now returns 49 clean reports.

**PLAT2/PLAT3 implementation:** source modules now carry optional ordered resource roots through
both editors and the server. Compiler resource lookup, cache identities and resource watchers share
those inputs; evaluated Gradle import and a richer paths/origins UI remain planned. Hover uses the
resolved occurrence, completed-call whitespace retains parameter mapping, and inferred/narrowed
types collect their nominal declarations before detached semantic tables are frozen.

Member prefixes before existing call parentheses use the existing partial AST nodes. `Parser`
retains the original callee hole and written arguments; `PartialQueries` validates that retained
callee in its real context so the attempt's collector owns the correct source binding. These are
parser/validation responsibilities, not editor logic. No field, public API, clone protocol or new
partial node is introduced. Hover/type presentation stays in Kotlin. Focused platform regressions
pass, including preservation of nullable-type navigation to its underlying type. The combined
batch exercised 878 backend, 70 stdio and 51 IntelliJ tests; after corrections, 113 affected
backend tests and the new packaged resource test pass. The detailed receipt and remaining native
coverage/build-import tasks are in the integration plan.

**L64 completion batch:** guarded recursive formal names can now retain explicitly written
constraints without invented type identities. Literal argument proposals reuse normal compiler
fitting and validation. Detached completion/signature results carry documentation and deterministic
ordering; shared X97/X108 exercise both editor drivers. The corrected batch passes 337 Java,
adapter/server and packaged-stdio tests with zero failures/errors/skips. Both drivers compile;
VS Code and IntelliJ pass all 37 selected variants, and IntelliJ also passes START with zero IDE
errors. This bounded batch is complete; the wider L64 scope remains open. See the
[active batch](errs-integration-plan.md#l64-completion-and-signature-batch-2026-09-29).

The compiler API adds literal spellings to `CursorBinding`/`CallFacts` and written constraint text
to `Formal`, retaining earlier constructors. Record-pattern consumers must migrate; a syntax-only
recursive formal has no resolved constraint type. `MethodDeclarationStatement.getDocumentation()`
decodes its existing comment token. This passive AST accessor adds no field, cache or cloning work;
Kotlin owns documentation presentation. Parser value-prefix recovery reuses its existing boundary
guards for mid-token cursors. No separate name/type resolver or Kotlin dependency enters javatools.

**Execution architecture:** the accepted [embedded Run and debugging plan](plan-embedded-execution.md)
keeps the compiler PR focused while defining how compilation artifacts feed reusable runtime
sessions. Both IDEs will use the same build/run contract; a supervised execution worker reuses
EmbeddingSupport/lib_runner and creates fresh application containers. R1–R8 cover the runtime and
DAP work. Compiler ASTs/pools stay worker-owned, compile-only paths never start the VM, and source
revisions remain paired with emitted artifacts for reruns and future breakpoint mapping. The
[first delivery](plan-embedded-execution.md#first-delivery-2026-10-15) (2026-10-15)
implements embedded Build/Run in both IDEs; compile-only paths still never start the runtime.

**L63 member actions:** the compiler adapter implements individual and atomic all-required-member
stubs at a class name. The latest implementation adds bundled/binary contracts, qualified foreign
signature types with atomic imports, compound/nullable/immutable types and literal defaults during
fresh declaration repair. TypeInfo chooses the signature; private whole-graph compilation proves
the inserted methods and their intended inherited call/descendant effects while preserving other
bindings. Library artifacts stay read-only. Missing implementations use fresh declaration analysis,
never a resumed failed compiler. Bodies use `TODO()`. Unvalidated computed/named defaults,
unsupported constant kinds and annotated/otherwise unrenderable type spellings remain refusals.
Already validated primitive constants can be emitted even if originally computed. No new Java AST
state or API is required. Combined validation passed 114 LSP and 15 compiler tests; the final
all-required guard then passed 47 member-action tests. All eleven X122 variants pass in both
editors, plus IntelliJ X105. The [commit map and receipts](errs-integration-plan.md#l63-librarycomplete-repair-validation-and-extraction)
separate implementation checkpoints, validation corrections and selected native acceptance.

**L63 local transformations:** whole-return and explicitly typed initializer extraction, adjacent
single-use local inline into a same-written-type return/initializer, and unused constant local
removal are implemented. Every candidate recompiles the complete configured graph and proves
unaffected bindings/calls/dispatch. Removal additionally requires compiler-validated constant and
side-effect facts; runtime evaluation, Ref/Var annotations and internal comments refuse. X177–X180
and the October 4 acceptance receipt cover this batch. The private expression-helper continuation
below adds bounded extract-method support. Fresh-declaration missing-method repair is implemented
for supported same-owner calls, now including compiler-established block locals and typed local
initializer results and compiler-proven same-owner receivers (acceptance receipts below).
Other missing declarations, general statement extraction,
global safe delete and broader evaluation contexts remain open. No Java AST API or state was added.

The four incomplete syntax nodes now live in `org.xvm.compiler.ast.partial`. The stateless
`PartialQueries` boundary and package-private semantic helpers stay beside ordinary AST validation.
Registered child fields support traversal across the package boundary without public fields or
module-opening flags. See the [implementation and validation map](errs-integration-plan.md#next-checkpoint-isolate-partial-ast-syntax)
and the [broader separation inventory](#broader-ast-placement-inventory). P1–P4 validation passes 107 Java
and 395 LSP tests, with zero failures or skips, plus root/lang Spotless. AST5 adds shared read-only
syntax queries in `partial` and passes another focused 258-test batch. AST1 and AST3 move scope
collection and capture projection into their existing helpers; their combined 200-test batch and
root/lang Spotless checks pass. AST2 subsequently moves candidate-result preparation into
`PartialCallResolver`, with 260 distinct regression tests passing. AST4's ownership audit is complete:
retain declaration associations and live resolver history with their current owners; a unified
collector would add lifecycle plumbing without simplifying compiler queries.
Moving every compiler fix into a tooling package would misrepresent its ownership.

**Process lifecycle:** Gene's orphan-server report exposed missing EOF cleanup and an IntelliJ
startup/cancellation race. Both have isolated fixes and process regressions; see
[the diagnosis and master extraction notes](errs-lsp-process-lifecycle.md). These defects are
independent of the compiler error-listener/AST changes.

The active [full compiler LSP completion checklist (L55–L83)](errs-integration-plan.md#full-compiler-lsp-completion-checklist)
now distinguishes remaining semantic coverage, reliability investigations, unimplemented LSP
operations and native validation. The compiler now implements 27 adapter capability categories, including declaration lookup, monikers and inline completion;
that is not full protocol or language coverage. See the
[current capability/absence inventory](../../lang/doc/plans/plan-ide-integration.md#compiler-completeness-snapshot).
L55's real-workspace acceptance, the bounded L56–L59 work and native parity checkpoint are
complete. L61–L82 feature/protocol scopes and their remaining limits stay on the active checklist.

L60 established IntelliJ implementations for its 113 shared playbook cases, including the 50
previously missing cases. All 113 pass together in `run-6034631232732848040`, with zero IDE errors
and zero JUnit failures/errors/skips, closing L60. X20 has an Ecstasy Parameter
Info rendering fix, X81/X82 inspect completion kinds, and X57 verifies a native rename guard
against obsolete edits. Dependency diagnostic publications also retire completed IntelliJ
semantic caches. See the [case-by-case validation checklist](errs-integration-plan.md#intellij-parity-backlog-l60).
These changes do not add compiler/AST state or modify the error-listener API.
Earlier runs exposed X41's unguarded PSI read, session/focus handling and X30's missing document
readiness after restart. Their corrections are included in the full pass. Both harnesses now
show live case progress; native waits are faster and focus recovery never replays accepted edits.
Separate startup acceptance also verifies that the untouched information balloon disappears.

L55 now has a 24-root regression for graph-proof heap retention. Dependency-closure filtering
prevents undeclared imports and unnecessary deserialization; copied compiler-proven comparison
keys let completed roots release their pools before the next root compiles. Success, rejection,
cancellation and failure release all observed compiler objects under the existing 512 MiB heap.
The real 25-root teaching workspace also passes with one and five unsaved buffers, including
successful/refused property renames, unchanged diagnostics and collection of query-owned objects. See the
[memory checkpoint](errs-integration-plan.md#large-graph-proof-memory-checkpoint-l55).

L54 native validation also exposed compiler-worker and JSON-RPC cancellation lock cycles, now
covered by server regressions. File-rename notifications preserve the client close/open lifecycle
and refresh diagnostics at both paths. These fixes change server delivery, not `ErrorListener` or
AST ownership; details are in the current C28/L53/L54 record below.

C28/L53 extends explicit header queries to empty type operands, trailing dots, qualifier tokens,
multiple-return declarations, generic constraints and module/package compositions. Immutable written
formal-name sets prevent accidental lookup of shadowed outer types; root recovery retains only the
written module namespace. The parser and AST ownership changes, native parity additions and
validation are documented in the [current batch](errs-integration-plan.md#header-slots-and-native-editor-parity-c28l53l54).

Live workspace/source navigation (L47–L49): unsaved headers and workspace-folder changes refresh the
compiler graph; detached graph queries are reused, and healthy modules remain navigable beside a
broken neighbor. Matching bundled XDK declarations open read-only source files. Complete reference
and refactoring proofs still fail closed. This adds no AST state or compiler listener changes.
See [scope, ownership and validation](errs-integration-plan.md#live-workspace-and-source-navigation-checkpoint-l47l49).


Scoping document for making `ErrorListener` an always-present, non-null, immutable part of the
compiler's call stack, so that an embedding host — an LSP server above all — can rely on hearing
every diagnostic the compiler produces.

For a focused explanation of the final contract and why the pipeline changes were necessary, see
[Error listeners in the compiler and embedding API](errs-error-listeners.md). That document also
separates the pre-existing ambient-pool defects from this branch's ownership changes.

**Five-area functionality batch (2026-09-26, C25–C26 / L42–L46).**
Separate development commits add fitted qualified/grouped argument values and earlier slots,
automatic workspace module discovery with unopened-source indexing, cross-module navigation and
hierarchy, proven inline-type/static-member rename and import cleanup, and bounded Java-lexer
editor features plus generic base-name completion. The LSP now bundles all 24 XDK distribution
module artifacts through the same Gradle dependency bundle as the distribution. Every bundled
module name is reserved against workspace replacement; binary targets remain read-only.
The Java changes derive argument ownership and generic cursor selection from existing syntax;
no mutable AST field or new cloning burden is introduced. Compiler mode remains Java-only and
Tree-sitter remains the shipped default. Shared X97/X98 run through both editor drivers; native
IntelliJ execution is deferred. See the [five-area scope and verification record](errs-integration-plan.md#five-area-functionality-batch)
for commit boundaries, validation status and remaining limitations.

**Generic type completion batch (2026-09-26, C24 `1f843896f` / L41 `45e3a0998`).**
Registered class/method formals, empty generic slots, complete parameterized qualifiers and
middle-of-final-token edits now have compiler/LSP consumers. Parameterized aliases preserve the
compiler's substituted type. No mutable AST fields are added: prefix text is derived from existing
syntax, and qualifier resolution uses disposable copies with cancellable collecting PROBE listeners.
Shared X96 covers eight acceptance variants in both drivers; native IntelliJ remains deferred.
Targeted parser/LSP/stdio checks and focused VS Code X94–X96 pass; the final formal-shadowing
follow-up passes all 35 generic-header cases. See the
[scope, API compatibility and verification record](errs-integration-plan.md#generic-type-completion-batch).

**Class/interface composition headers (2026-09-26, `ef2b0b870` / `9ff95ec35`).**
Bounded malformed headers retain the written name and body. Composition type queries resolve in
the enclosing scope, including qualified and nested generic leaf prefixes. The new syntax-only
recovery node has a final immutable cursor list and an explicit constructor-based clone; no partial
class, inheritance or body components register. Shared X95 is implemented in both clients; native
IntelliJ execution remains deferred. See [C23/L39](errs-integration-plan.md#class-and-interface-composition-headers)
for verification status, bounds and the remaining functionality order. Validation passes 493
compiler and 1,097 LSP tests (existing skips recorded separately), all 50 stdio tests and all
100 VS Code scenarios. All 2,443 tracked objects are released. The subsequent L40 harness change (`0b82e609f`)
adds focused case reruns with explicit `not-selected` reporting and verified configuration-cache reuse.

**Parameterized/compound declaration types (2026-09-26, `3571d265d` / `3c68c2dfe`).**
Header queries now select written leaf types inside nested generics, unions/intersections/differences
and grouped/nullable/array/immutable syntax. They reuse the existing owned cursor target and compiler
lookup; there are no new AST fields, clone rules or semantic caches. Bounded missing type closers
permit a query but remain normal diagnostics. Candidates are visible types, not generic-constraint
proof. Shared X94 exercises nine edit/repair variants in both clients. See
[C22/L37 and the separate IntelliJ parity work](errs-integration-plan.md#parameterized-and-compound-declaration-types)
for scope, verification and extraction boundaries. Initial feature validation passes 478 compiler, 1,074 LSP,
48 stdio and 99 VS Code cases; existing skips are listed separately in the plan. All 2,445 tracked
compiler objects are released. The expanded IntelliJ driver compiles; its native checkpoint is
recorded separately from implemented assertion counts. The later modernization/folding checkpoint
passes 491 Java, 1,077 LSP, 49 packaged stdio and all 99 VS Code cases; the integration plan records
the existing skips and incomplete native run explicitly.

**Qualified declaration types (2026-09-26, `2478bf7fb`).**
Header type queries now retain flat qualified syntax such as `ecstasy.text.Str`, resolve the
qualifier through the compiler, and offer visible nested/inherited types and typedefs. Imported
qualifiers and unsaved module overlays work; only the final token is replaced. Hidden ancestors,
private/protected children outside their permitted scope, and values are excluded. No node field,
compiler component, result shape or clone rule is added. Shared X93 covers both native clients;
trailing dots, parameterized/compound and type-composition headers remain follow-ups. See
[C21/L36](errs-integration-plan.md#qualified-declaration-type-prefixes) for full evidence.
Validation passes 477 compiler, 1,041 LSP, 45 stdio and 98 VS Code cases; existing skips are
listed separately in the plan. All 2,450 observed compiler objects are released. The IntelliJ driver
compiles; native X93 execution is explicitly deferred to the next occasional checkpoint.

**Unfinished declaration headers (2026-09-25, `68a291c0f`).**
Malformed method parameter headers now retain a written outline name and source extent. Explicit
cursor queries complete simple unqualified member/return and parameter types through the actual
enclosing compiler scope, including imports, aliases and shadowing. The syntax node registers no
component, parameters or method context. Metadata is final; its cursor child uses ordinary AST
ownership and cloning. Diagnostics remain until the source is repaired. Shared X91–X92 cover type
edits, incomplete outlines/folds and repair; IntelliJ labels its missing outline/fold checks partial.
See [C20/L35](errs-integration-plan.md#unfinished-declaration-headers) for boundaries and verification.
Validation passes 477 executed compiler tests, 1,019 executed LSP tests, 43 stdio cases and all
97 VS Code cases. IntelliJ passes startup plus 18 full and 15 partial scenarios, with no IDE
failures. The 120-cycle retention workload releases all 2,441 observed compiler objects.

**Array dimension cursors (2026-09-25, `0b800c392`).**
Single-dimensional size slots now retain empty/prefix cursors and missing brackets. The compiler
fits proposed names against the real fixed-size Array constructor, including narrowing and read
access checks. Existing cursor facts and Kotlin mappings suffice; no API component, AST field or
clone rule is added. The parser isolates type-lookahead diagnostics and consumes a following
supplier without claiming to validate it. Shared X90 covers signature help, prefix replacement,
diagnostic persistence and repair in both editors. See
[C19/L34](errs-integration-plan.md#array-dimension-cursors) for validation and remaining limits.
All 474 executed Java compiler tests, 1,000 executed LSP tests, 41 stdio cases and 95 VS Code
cases pass. IntelliJ passes startup and all 31 implemented/partial feature cases, with zero IDE
failures. The bounded retention workload releases all 2,431 observed compiler objects.

**Native IntelliJ signature help (2026-09-25, `ec85fcb98`).**
The driver now covers X15–X20 and constructor variants X74, X83–X85 and X88–X89. It invokes
Parameter Info, reads that action's completed result, and checks the actual popup's parameter
text and bold argument. Invalid calls must clear an earlier hint. This brings coverage to
seventeen full and thirteen partial scenarios plus startup, with 64 unimplemented entries.
X20 exposes an LSP4IJ display limitation: suppressed ambiguous parameter metadata is rendered as
`<no parameters>` even though the response retains the full signature. Completion acceptance and
selected-call navigation remain explicit partial checks. No production API or AST changes are
needed. Validation passes all 94 VS Code cases, IntelliJ startup plus 30 implemented/partial cases,
986 executed LSP tests and 38 packaged stdio tests. See [L33 and the remaining order](errs-integration-plan.md#native-intellij-signature-help).

**Shared editor scenarios (2026-09-25, `019d3f811`).**
All 94 scenarios now get their inputs, expectations and manual-check notes from one shared JSON
catalog. VS Code retains the full assertion set. At this checkpoint IntelliJ implemented twelve scenarios fully and
six partially, plus startup; its report names the missing assertions for all remaining 76 cases.
Its error/warning cases also open Problems → Current File and check row locations/counts and
clearing. Both reports include catalog IDs and SHA-256. Shared data does not imply editor parity.
No compiler, embedding API or AST change is involved. See
[L32](errs-integration-plan.md#shared-editor-scenario-data) for scope, remaining work and validation.

**Anonymous constructors (2026-09-25, `cd1732d42`).**
Cursor queries now prepare the source-owned anonymous declaration and fit its own or superclass
constructors. Interface/abstract implementations, generic and annotated bases, named slots and
captured-local syntax have consumers. No new AST member or public embedding signature is needed.
Preparation stops before forwarding constructors, capture analysis and emission; Kotlin hides
generated class names in help. See [C18/L31](errs-integration-plan.md#anonymous-constructor-cursor-support)
for ownership, limits and validation. Manual/automated cases are X88–X89. All 473 executed Java,
986 executed LSP, 38 packaged-stdio and 94 editor cases pass; existing skips and retry evidence are
recorded there. The retention workload releases all 2,421 observed compiler objects.

**Specialized constructors and declaration/literal recovery (2026-09-25, `46d6c1442`).**
Qualified/implicit inner, virtual, annotated and formal constructor calls reuse normal compiler
preparation. Required types constrain omitted generics; written arguments provide provisional
class inference. Array initializer slots include dimensions in their parameter mapping. Cursor
recovery now covers tuple/collection/map closers, declaration value terminators and default-value
parameter closers. Incomplete property initializers use source-owned validation so their cursor
facts survive. No mutable AST fields or clone/reset rules are added. The full AST inventory below
records each hook and its placement. See [C16/L29/C17/L30](errs-integration-plan.md#specialized-constructors-and-declarationliteral-cursor-recovery)
for tests, extraction boundaries and remaining limits. All 36 new adapter cases and all 92 editor
cases pass, alongside the Java/LSP/protocol checks. Manual/automated additions are X83–X87.

**Property/constant argument completion (2026-09-25, `ace732d5c`).**
Implicit properties and constants now join locals in compiler-fitted argument suggestions. Normal
name validation supplies their identities and receiver-substituted types; access, static context,
shadowing and conversions remain compiler decisions. Bundled module properties participate too.
`CursorBinding.argumentProperties` is an immutable additive fact; prior constructors remain,
while record patterns grow to nine components. There are no AST changes or clone obligations.
Ordinary property reads do not acquire local-variable flow narrowing. See
[C15/L28, limits and verification](errs-integration-plan.md#property-and-constant-argument-completion).
All 19 new property regressions and 87 editor playbook cases pass, alongside the full backend
checks. The playbook now includes property/constant argument acceptance and static-context controls.

**IntelliJ client/playbook hardening (2026-09-25, `4e46becb6`).**
The client now delegates compiler configuration to LSP4IJ while retaining Ecstasy formatting
settings. The IntelliJ target is 2026.2.3 (build 262+) with LSP4IJ 0.21.0; the free Community
feature set is required. An opt-in Starter/Driver suite exercises real editor diagnostics,
completion, navigation and source graph changes. Eight editor cases and 24 plugin tests pass,
with Ultimate unloaded throughout. It adds no compiler or AST modifications.
See [I8/L27 and the validation scope](errs-integration-plan.md#intellij-compiler-playbook-and-client-configuration).

**Typed argument-prefix completion (2026-09-25, `dc3218d81`).**
Direct final argument prefixes, including named values, now use the compiler's argument fitter.
The editor replaces the exact original token, preserving labels and delimiters. Overload alternatives,
inference, conversions and narrowing remain compiler decisions. The AST adds only a final syntax
token on `IncompleteStatement`, with a factory/getter and a syntax accessor on `IncompleteExpression`;
semantic facts still use the existing immutable `CursorBinding.argumentValues`. There are no new
record components, mutable semantic caches or clone-reset rules. See
[C14/L26, AST placement, limits and verification](errs-integration-plan.md#typed-argument-prefix-completion).

**Argument-value completion (2026-09-24, `f2896916b`).**
Empty final positional slots and pending named values now offer compatible readable locals and
parameters. Compiler trial fitting preserves conversions, inference, narrowing and overload
alternatives; Kotlin copies the accepted facts and supplies insertion edits. The only Java API
addition is immutable `CursorBinding.argumentValues`: existing constructors remain, while record
patterns grow to eight components. There are no new AST fields or clone/reset obligations. Typed
prefix filtering, literal synthesis and implicit-property values remain follow-ups. See
[C13/L25, ownership, limits and validation](errs-integration-plan.md#argument-value-completion).

**Missing delimiter recovery (2026-09-24, `aa65860d0`).**
Explicit cursor analysis retains missing call/group parentheses and index brackets around the
cursor, including nested signatures and member completion. At EOF it also retains unfinished
blocks. Normal compiler diagnostics and source text remain unchanged. The parser reuses existing
syntax children and zero-width end markers; no AST fields, semantic caches, clone rules or public
record components are added. Scope, limits and extraction groups C12/L24 are recorded in
[the recovery checkpoint](errs-integration-plan.md#missing-delimiter-cursor-recovery).

**Atomic emission audit (2026-09-24, `d0809cd83`).**
Atomic increment/decrement binary ASTs now retain their value type; singleton and enclosing-instance
owners no longer hit an unhandled lookup case, and generic Ref/Var receiver types remain concrete.
The outer assignment AST now uses its owner's register type instead of the property's value type.
These are existing code-generation defects also present in the local master source, not new listener
requirements. Dense-switch conversion metadata probes pass without changing `ToIntExpression`.
No AST fields, clone rules or embedding record components were added. The 36 new audit cases,
469 executed Java tests, 843 executed LSP tests and 18 packaged stdio tests pass; existing skips
and retained-object checks are recorded in the
[I7 audit and validation](errs-integration-plan.md#atomic-binary-ast-and-switch-conversion-audit).

**Incomplete-call signature help (2026-09-24, `abbc89f88`).**
Function values and ordinary constructors now expose signatures while arguments are missing.
Compiler probes reject incompatible/unreadable values, retain function parameter types without
inventing names or runtime targets, and fit constructor overloads with named/default arguments and
explicit class type substitutions. The parser retains constructor syntax using existing children;
all candidate facts remain immutable and attempt-owned, with no new AST fields or clone rules.
A separate invocation-validation fix prevents return-type success from erasing argument failure.
See [C11/L23/I6, scope and verification](errs-integration-plan.md#incomplete-function-and-constructor-signature-help).

**Ref/Var annotation lookup follow-up (2026-09-24, `abbc89f88`).**
Property implementation lookup now copies source annotation getter/setter targets from the host's
existing nested method chains. Generic annotations, annotation order, explicit accessor overrides,
inheritance, concrete delegation and indexed dependency locations have regressions. Native
annotation storage and binary-only bodies have no invented source target. This is a Kotlin consumer
change with no new Java/AST API, compiler state or listener suppression. See
[L22 and its validation record](errs-integration-plan.md#refvar-annotation-accessor-follow-up).

**Semantic and diagnostic hardening follow-up (2026-09-24, `570a7e870`).**
The four follow-ups after L18 now have implementations and focused regressions. Concrete delegation
follows compiler-selected method/property chains, with cycle protection and no generated forwarding
code. `super(...)` records its selected written parent body. Function-valued calls publish separate
signature/argument facts without claiming a runtime method target. Cursor analysis retains binary
and conditional expressions and following call arguments. Structure diagnostics map to their exact
source declarations; duplicate/superfluous annotation warnings now identify the redeclaration.
The bound-generic function audit reproduced an emission failure after exposing an earlier hidden-
parameter type error; both the bound function type and binary AST are now generated consistently.
Validation passes 788 executed LSP tests (three existing skips), 16 packaged stdio tests, 29
focused Java tests and all 76 editor cases. The 120-cycle retention workload releases all 2,400
tracked compiler objects. Full evidence and extraction boundaries are in
[the integration plan](errs-integration-plan.md#post-l18-hardening).
Earlier dated checkpoints below preserve what was supported at those commits.

**Automated playbook follow-up (2026-09-24).**
[`testCompilerPlaybook`](../../lang/doc/manual-test-plan.md#automated-vs-code-run) now exercises the
X1–X94 compiler scenarios in an isolated VS Code extension host and runs the host/protocol checks.
Its first complete pass (X1–X58) found two Kotlin consumer gaps: redundant file notifications canceled
queries for unchanged open overlays, and abstract parameter declarations lacked a copied type
because they have no body register. The server now preserves the authoritative overlay, and the
semantic builder reads the resolved method signature for that declaration type. Both fixes have
focused regressions; neither requires another Java embedding/AST accessor or retained compiler state.
The [integration record](errs-integration-plan.md#automated-compiler-playbook-2026-09-24) maps them
to L8 and L10, with the full acceptance runner in L16. Visual/editor interaction and prolonged
memory testing remain separate from automated provider passes.

**Configured-graph query follow-up (2026-09-24).** References now compile the complete explicit
source graph and join exact compiler identities across artifacts, including unopened/transitive
consumers and uses of bundled binary members. Ordinary instance-method rename follows compiler
override families, including generic contracts, and validates every written binding, selected call
and dispatch chain after replaying proposed edits. Binary contracts cannot be renamed, including
source overrides of bundled XDK methods. No Java embedding/AST change is needed: dispatch metadata
already exists. The Kotlin copier now gives bodyless parameters a source declaration identity from
the resolved signature and original span, rather than requiring a nonexistent body register.
`super(...)` exposed a remaining register-backed invocation gap; rename fails closed and that case
belongs to the next function-valued-call pass. See the [L17 integration record](errs-integration-plan.md#l17--configured-graph-references-and-method-rename)
and manual playbook X59–X63. Problems-view checks now explicitly cover error/warning severity,
compiler codes, source navigation, independent file groups and clearing after unsaved corrections.
`VERIFY-75` still has a file-level position from `Site.At`; precise structure-diagnostic source
anchoring is recorded in the audit, and is not claimed as implemented.
Validation passes all 68 editor cases, 766 executed LSP tests (three existing skips) and 15 packaged
stdio tests; the [integration record](errs-integration-plan.md#configured-graph-implementation-evidence)
contains the report path, commit mapping and remaining manual checks.

**Property/accessor follow-up (2026-09-24).** Implementation lookup now copies ordinary property
composition: fields, explicit/default/inherited getter/setter bodies, generic contracts and composed
mixin accessors. It distinguishes the getter and setter declarations and excludes unrelated names.
Property uses have the same declaration-level set as their property declaration. Closed-file source
positions follow overlays, failed analysis clears results, and inherited dependency accessors use
the host source index. Delegation and Ref/Var annotation dispatch remain separate. L50 adds ordinary source property-family rename.
This extends the Kotlin copier using existing compiler metadata; no Java/AST API or state changed.
See playbook X64–X67 and the [integration evidence](errs-integration-plan.md#propertyaccessor-implementation-evidence).
All 72 editor cases, 773 executed LSP tests (three existing skips) and 16 packaged stdio tests pass;
the integration record maps this checkpoint to L18 for future extraction.

**Current hardening status (2026-09-23).** This document preserves the investigation's chronology;
some later sections describe limitations that subsequent work removed. The current execution and
integration record is [errs-integration-plan.md](errs-integration-plan.md), and the refreshed failure
triage is at the end of [errs-audit.md](errs-audit.md). Compiler tests now require their dependencies
and cannot silently skip. The server bundles its compiled core/bootstrap libraries, publishes
versioned diagnostics, rejects stale work, preserves foreign-source attribution, and supports
identity-based navigation for locals, method/lambda parameters, constructor-generated properties,
lambda capture chains and qualified type segments. Stdio exit and repository failure reporting are
covered by the hardening passes. An immutable Kotlin semantic snapshot in the LSP server now backs
typed hover and navigation; it holds structured types, symbol identities, declared signatures and
source occurrences without retaining compiler objects. Module sessions now combine disk sources and
unsaved overlays, publish diagnostics per file and support cross-file definition/references and
direct type hierarchy within the compiled module. Permanent TypeInfo regressions cover the fifteen
investigated final compositions and an invalid-override control. Java parser recovery now retains
per-source syntax for outlines, folding and selection around malformed statements and unfinished
bodies. Ordinary compilation still rejects parse errors. An explicit `analyzeIncomplete` probe now
validates intact receivers and arguments at supported source cursors, including module overlays
and assignment/return/nested-call contexts, without producing a compiled module. Copied call/member
facts now support bounded completion and signature help through the adapter and server, with
request cancellation and document/module lifetime checks. Scope completion, static/type lookup,
candidate argument fitting, inferred expected types and named slots now have bounded consumers.
Type-definition and nominal type/method implementation lookup now use copied source identities and
compiler method chains. These consumers need no new Java embedding or AST accessors; explicit
TypeInfo inspection takes the host listener, and all retained relationships live in Kotlin.
Broader syntax, cross-module indexing and the unexamined TypeInfo families remain open.
Static call hierarchy, resolved-name semantic tokens, read/write highlights and bounded inlay
hints now have consumers. Bounded local/private-parameter rename now copies named-label references and recompiles proposed
edits while checking every recorded binding, rejecting silent capture. Serialized-dependency and snapshot-lifetime probes are recorded in the
integration plan. A versioned dependency host API now exports detached source indices, replaces
immutable artifact sets and invalidates direct/transitive consumers, with server diagnostic refresh
at unchanged document versions. Definition/type-definition and inherited implementation bodies can
resolve into host-indexed sources. An explicit source graph now rebuilds dependencies and affected
consumers automatically on editor/file events, including unsaved overlays, failures and recovery at
unchanged consumer versions. Initialization options and live `xtc.compiler` settings now configure
explicit source graphs, with a VS Code workspace setting. Automatic discovery, external hierarchy and a
persistent cross-module reference index remain open.
Class/method type parameters and anonymous-class capture origins now have regressions; see the
AST placement inventory below. Tree-sitter remains the shipped default and compiler use is opt-in.

**Status.** All seven phases are implemented on `lagergren/errs`, plus the follow-on work that
came out of review:

- the array-shaped reporting overloads are deprecated, with no callers left in the tree;
- an in-memory document can be named, so a host compiling several of them stops losing diagnostics;
- the three silences are one concept with the reason as a value, and a derived silence keeps what
  it silenced;
- nothing rebinds an `errs` parameter any more - not `TypeConstant`, not the parser's module-name
  scan;
- the parser's speculation is a `branch`, not a second reporting mechanism of its own;
- the compile-time silence is a scope with a stated lifetime, not a setter on a shared structure;
- one `Reporting` holder owns the only mutable listener reference left, so every listener field
  in `javatools/src/main` is final;
- the ambient listener lookup is gone rather than propagated through - see *Deleting the ambient
  lookup* below;
- the language server compiles through the embedding API and publishes real diagnostics, which is
  the first thing that actually consumes any of this;
- a warning master loses entirely is reported again - see *A warning master never shows you* in
  the appendix, which is worth an issue against master on its own.

**Behavior change worth calling out:** source that compiled silently before can now emit
`VERIFY-75`. Anyone with a duplicated property annotation will see a new warning. That is the
point - master was dropping it - but it is a visible change and not only a refactor.

What remains is one decision and the work that follows from it; see *What is left*.

If you are here to *use* the thing rather than to read how it got this way, skip to *Using it*.

Measurements throughout are of `origin/master` at `794bf23e6` - the state this was written against,
kept as the record of what was wrong. Where that has since changed:

| | before | after |
|---|---|---|
| null-coalescing sites | 33 | 1, plus one assert - the `FileStructure` pair is gone with the ambient lookup |
| names for the listener | 6 | 1 - `errs` |
| kinds of silence | 1 undifferentiated | one concept, 3 named reasons: `PROBE` (134), `DISCARD` (3), `CASCADE` (2) |
| fields using null as a state flag | 4 | 0 |
| `new Object[]` at report sites | 31 | 0 (4 left in the tree, none of them report sites) |
| callers of the array-shaped `log` overloads | all of them | 0 — the overloads are `@Deprecated` |
| `errs` parameters rebound mid-method | 8 in `TypeConstant` | 0 |
| tests covering the listener contract | 0 | 50, in 12 files, plus 15 in the language server |
| mutable listener references | 15 fields | 1, inside `Reporting` |
| unguarded reads of the ambient constant pool | 18 | 0 |
| reporting mechanisms in the parser | 2, checked in order | 1 |
| `catch (… ignore)` naming an exception only to drop it | 62 | 0 - the unnamed variable instead |

## Why

An LSP server needs three things the current design cannot promise:

1. **Every diagnostic reaches the host.** Today a listener is optional at most boundaries, so
   "I deliberately discard errors" and "I did not think about errors" compile to the same call.
2. **Diagnostics are attributable to a request.** A listener that can be replaced through a setter
   on a shared structure is not owned by the request that created it.
3. **Speculative work is silent without being invisible.** The compiler probes constantly —
   "would this expression fit this type?" — and those failures are answers, not errors. They must
   not reach the host, but they must be distinguishable in the source from genuine indifference.

The prior art is the experimental branch `lagergren/lazy-instance` in a sibling checkout, which did
this work and wrote it up at `docs/errorlistener/README.md` (690 lines) and
`docs/reentrancy/plans/master-enhancement-submissions.md` (rows E32, E34, E35, E47). That branch is
a much larger "make the source beautiful" effort; the errs portion is roughly 1,500–2,500 lines of
real signal out of a ~123k-line diff, so it is separable, but it is not cherry-pickable — the errs
edits sit in files that were heavily churned for unrelated reasons. This document is a
re-derivation, not a port.

## What was true, and what the phases changed

| | |
|---|---|
| Files mentioning `ErrorListener` | 137 of 804 (17%) |
| Method/constructor declarations taking one | 586 |
| Parameters already named `errs` | 587 of 676 (87%) |
| Fields holding one | 15 — 11 final, 4 mutable/transient |
| `silent(DISCARD)` references | 80, in 33 files |
| `branch(` / `merge()` call sites | 44 / 56 |
| Null-check lines involving a listener | 35 |
| `@param errs … (optional)` javadoc lines | ~29 |

**The type change is nearly free.** The parameter is already non-null in practice almost
everywhere, and `errs` is already the name. Three places already reject null outright —
`Lexer.java:46`, `Parser.java:59`, `compiler/Compiler.java:36`. The invariant exists; it simply is
not propagated.

**The real work is small and concentrated**: about 13 null-substitution sites
(`errs == null ? silent(DISCARD) : errs`) and 10 conditional-logging sites (`if (errs != null)`), across
roughly 16 files.

**Most `BLACKHOLE` use is legitimate and must survive.** Of the 80 references, ~52 are speculative
probes — `testFit`, `getImplicitType`, `resolveRawArgument`, `isNewable`, `selectCommonType` — where
the *return value* is the answer and the diagnostics are genuinely unwanted. Only ~7 are
null-substitution placeholders.

### Original design questions

These describe the pre-change compiler and explain the implemented phases below. They are not
current outages; the status at the top and the integration plan record what remains.

**1. "Absent listener" currently means two opposite things.**
`XvmStructure.ensureErrorListener(errs)` and `FileStructure.getErrorListener()` fall back to
`ErrorListener.RUNTIME`, which *throws* on `Severity.ERROR`. Meanwhile `compiler/Compiler.java:125`
parks the file structure on `BLACKHOLE`, which *swallows*, and resets it to `null` at `:293`. So the
same missing listener aborts compilation or silently discards, depending only on timing.

**2. Four fields use `null` as a state flag, not as "no listener".**
`ForStatement.m_errsLabelVars`, `ForEachStatement.m_errsLabelVars`, `WhileStatement.m_errsLabelVars`
and `TryStatement.m_errsValidatingFinally` are set on entry to a validation region and cleared on
exit; `null` means "not currently inside it". Annotating these `@NotNull` would be wrong — they need
a different idiom, not a non-null type.

**3. A setter can silence a subtree it does not own.**
`XvmStructure.setErrorListener(errs)` delegates the mutation *to its parent*, so any structure can
redirect the diagnostics of its whole containment tree. It has exactly two call sites, both in
`compiler/Compiler.java`.

**4. `merge()`'s default implementation throws.**
`ErrorListener.merge()` is a `default` method whose body is
`throw new UnsupportedOperationException("nothing to merge")`. Any listener that is not an
`ErrorList` — including the lambda an LSP server would naturally write, and including
`tool.Launcher` and `ModuleInfo.Node` — blows up if `merge()` reaches it.

**5. `branch()`'s default budget is 1.**
`ErrorListener.branch(node)` defaults to `new ErrorList.BranchedErrorListener(this, 1, node)`,
while `ErrorList.branch()` overrides it to propagate `f_cMaxErrors`. A method body is validated
through such a branch, and a branched listener reports `isAbortDesired()` as soon as its budget is
spent — so a custom listener that inherits the default makes the compiler **abandon validation of a
method after its first error**. The prior-art branch hit exactly this and had to override it.

**6. The CLI drains errors by downcast.**
`tool/Compiler.java:328-337` flushes a stage's errors with `if (errs instanceof ErrorList list)`.
A listener that is not an `ErrorList` is silently skipped. Relatedly, `:649` identity-compares
`m_errors != BLACKHOLE`, which becomes meaningless once `BLACKHOLE` stops being the
null stand-in.

## The target contract

- A listener is **never null**. Not "is asserted non-null" — cannot be null, because nothing
  produces one.
- It is **taken as a constructor parameter and stored in a final field**, or passed as a parameter
  named `errs`. It is never found ambiently and never replaced.
- **Silence is requested, not defaulted.** A caller that wants no diagnostics says so by naming a
  silent listener, and the name says which kind of silence it means.
- **Speculation branches or probes; it does not coalesce.** A trial whose failure the user should
  hear about if every alternative also fails uses `branch()`/`merge()`. A trial whose failure *is*
  the answer uses a named silent listener.
- **`@NotNull` means enforced.** An annotation with no `requireNonNull` behind it is a comment with
  syntax. Enforcement lives at the boundaries where a listener enters the system or is stored — not
  on all 586 parameters, which would be decoration.

### Written formal syntax in incomplete headers (L57)

`IncompleteDeclarationStatement` and `IncompleteTypeCompositionStatement` now retain the parsed
formal `Parameter` children instead of just a set of names. This belongs on the AST because the
constraints are written source syntax. Both use final lists and clone those children independently;
no resolved bound, compiler context or mutable semantic cache is stored on a node. `CursorScope`
performs bound resolution on disposable copies, and the attempt-owned `CursorBinding` carries
source names and compiler-resolved bounds. The LSP copies these into detached facts and labels
bounds explicitly, without fabricating declaration identities for unfinished headers.

### Compound value cursor ownership (L58)

`Parser` now creates the existing zero-width `IncompleteExpression` at a missing primary operand
only for an explicit cursor. `IncompleteStatement.getArgumentCall` follows enclosing expression
syntax, and the separate `PartialArgument` helper clones and substitutes the selected hole while
retaining operators. No operator node, mutable AST field or per-node semantic cache is added.
`PartialCallResolver` owns callable fallbacks; receiver insertion is immutable candidate metadata
copied by the Kotlin host. Ordinary compiler argument fitting proves each suggested insertion.

### Inferred lambda presentation (L59)

`LambdaExpression.getOperator()` exposes the existing arrow token for an exact source hint
position. This is a passive syntax accessor and introduces no field or cloning requirement.
The Kotlin builder copies the validated function signature, marks parameters whose existing
syntax omits types, and excludes generated capture parameters. Destructured local hints use the
compiler's existing per-variable registers; no inferred type is guessed from source spelling.

## Using it

Worked examples of the API the phases arrived at. Each is real code from the tree or the tests,
not a sketch.

### Compiling from a host

The embedding API accepts named in-memory source and preserves the result of each compilation:

```java
// the document carries its own name, so its diagnostics are distinguishable from another
// unsaved document's - the name belongs to the document, not to the act of compiling it;
// and a failed compilation no longer answers with nothing but null: the structures a
// verification error was raised against still exist, and the pool they were interned in is
// the only way to reach them
Compilation result = embedding.compileModule(new Source(text, uri), null, errs);
result.succeeded();   // a module came out
result.file();        // what was built, either way
result.pool();        // what it interned into
result.parsed();      // and the AST, which is the only thing that knows where anything is
```

**Where symbols come from, which is not where you would look first.** A `ClassStructure` knows
its name, its kind, its members and their types - it is the resolved side of the compiler, and it
is the side with all the answers - and it knows nothing whatever about the text it was written in.
It carries no source position. An editor cannot use a symbol it cannot point at, so the resolved
side is the wrong source for an outline and the AST is the right one.

That is the whole reason `Compilation` carries the parsed source. It costs precision: an AST node
knows what was *written*, not what it *resolved to*, so names are as they appear and nothing is
qualified. That is enough for `documentSymbol` and for finding what the cursor is inside. It is
not enough for completion or go-to-definition, which need to know what a name refers to.

The runtime's pool is not that pool, and the embedding API no longer offers it. Master's
`getConstantPool()` read like an accessor but booted an interpreter - a connector builds a
NativeContainer, which loads a native template for every core module - so it needed the whole
library, not just the part the compiler bootstraps against. Nothing used it or its renamed
`ensureRuntimePool()`, and #838's review removed both.

### Embedding API changes for editor hosts

| Change | Why the host needs it |
|---|---|
| `Source(text, name)` and `compileModule(Source, repository, errs)` | Unsaved text carries its source identity into diagnostics. The existing string entry point remains a convenience (#838's review removed `compile(Source, ...)`, which only it called). |
| `compileModule(...)` and `Compilation` | Keep the AST, file structure and compilation pool produced before an error; `succeeded()` describes whether a module was completed. `Compilation.forFile(...)` names a partial result without positional null arguments. |
| Explicit, non-null listeners | Reporting reaches the supplied host listener through parsing, resolution, validation, TypeInfo construction and repository failures. Diagnostic sites, collectors, branch/merge, budgets and cancellation have explicit contracts. |
| Diagnostic identity and TypeInfo replay | Distinct source/position/message combinations survive deduplication; a later reporting consumer can receive diagnostics from cached TypeInfo. |
| Failure and cancellation handling | Already-canceled work does not parse. Expected aborts do not invent internal errors; an unexpected failure remains reportable after a source error. |
| Pool and bootstrap ownership | `Compilation.pool()` is the compilation pool; the runtime's pool is not part of the API (`getConstantPool()` removed in #838's review). XDK auto-configuration includes `lib` and `javatools`. |
| `footprint()` / `footprint(compilation)` | Observe repository, heap and compilation-pool counts without starting an interpreter. Hosts must serialize compilations sharing the configured repository. |
| Passive AST source bindings | Resolved names, selected methods, declaration tokens, formals and capture origins connect compiler identities to source. The [AST inventory](#ast-changes-for-embedding-and-lsp-ownership-and-placement) records their ownership and placement. |
| `Compilation.sourceTrees()` / `ModuleInfo.getParsedSources()` | Preserve per-file syntax after a loading/parsing error without presenting it as an assembled or semantically valid module. Structural queries can retain current outlines and ranges. |
| `runMethod(repository, module, version, entry, console, consoleIn, rootDir, errs)` | Embedded IDE Run: invokes `entry`, an `EntryPoint` of a method name and an exact argument list (`EntryPoint.RUN` is `run` with no arguments), using the command-line runner's selection rule (exactly one method of that name, at most one required parameter; `entryMethod` and `passesArguments`). The runtime connector no longer starts the runner's HTTP host, and `lib_runner` tasks take the method and arguments. The existing `run(...)` overloads call it with `EntryPoint.RUN` and `ConsoleInput.NONE`; the new entry point has a distinct name so existing all-null calls stay unambiguous. |
| `analyzeIncomplete(...)` / `PartialAnalysis` | Opt-in probe for an incomplete `receiver.` or call. The original Source overload supports a standalone trailing EOF statement; explicit-cursor Source and ModuleInfo overloads support statement, simple assignment/initializer, single return and final nested-argument contexts, with unchanged text and module overlays. Retains intact syntax, receiver/argument validation and lexical parentage; never returns a compiled module or selects an incomplete call's overload. Normal compilation is unchanged. |

The source-tree API adds `compileModule(ModuleInfo, repository, errs)` and the protected
`ModuleInfo.readSource(File)` and `sourceEntries(File)` hooks. A fresh source-tree input uses the
CLI's existing assembly; overrides can supply both unsaved text and source membership while retaining
resource context. `SourceEntry` distinguishes files from directories without requiring them on disk.
Single-source input and tree input feed one compilation pipeline. The existing `compile(File, ...)`
convenience now delegates to tree compilation, so its documented directory/member-file behavior
actually works. Member parsing carries the host's cancellation request through its local collectors;
Lexer checks abort at token boundaries even for valid input. `Launcher` forwards a structured FATAL
diagnostic to the host before console reporting can throw and terminate the stage.

The Kotlin `XdkSources` consumer captures canonical source paths, editor URI aliases, directory
membership and overlay text for one attempt. New unsaved members and implicit packages require no
temporary files. Module versions, invalidation and publication belong to the adapter/server, not to
`ModuleInfo` or the AST. Resource-only and empty package directories remain visible to assembly;
resource assets themselves are read from the original filesystem.

The Kotlin consumer now offers `Compilation.semanticSnapshots()` for per-source views sharing one
immutable symbol/type table and identity domain. `semanticSnapshot()` remains the single-source
convenience and rejects a multi-source result. Declaration locations retain their source name;
identical offsets in different files cannot overwrite each other. IDs remain scoped to one
compilation and do not establish a persistent workspace index. XdkAdapter replaces all views of a
module together after an edit. Definitions and references span those views; direct extends/implements
edges supply type hierarchy, including generic parent arguments. Obsolete hierarchy items are
rejected. See the [eighth pass](errs-integration-plan.md#eighth-pass-module-sessions-and-hierarchy-2026-09-22)
for publication rules, regressions and limits.

The Java-only recovery pass adds statement/declaration-boundary recovery to Parser. Recovered
syntax omits malformed statements; missing braces retain completed headers with an EOF range.
Speculation, cancellation and error budgets still stop recovery. The embedding parser's local
collector forwards reports while separating parser recovery from the launcher's stage-abort policy.
`parsed()` remains absent after parse errors, so semantic snapshots stay unavailable; `sourceTrees()`
retains structural input for each file. The three-argument Compilation constructor is retained,
but adding a record component requires callers using record patterns to migrate. See the
[ninth pass](errs-integration-plan.md#ninth-pass-java-parser-recovery-2026-09-22).

The listener migration is deliberately breaking: `boolean log(ErrorInfo)` becomes `void`, null
listeners are rejected and ambient listener setters/lookups are removed. Listener implementors
must migrate and recompile. The pool rename retains its deprecated alias. See the
[compatibility policy](errs-integration-plan.md#readiness-review-before-extracting-prs-2026-09-22).

### Which listener do I want?

| situation | use |
|---|---|
| I am the compiler and someone passed me one | the `errs` parameter. Pass it on; never replace it |
| I want to collect diagnostics | `new ErrorList()`, or `ErrorListener.collecting(sink)` |
| I am trying something and its failure *is* my answer | `PROBE` |
| I am trying something and want the errors only if I keep the result | `errs.branch(node)`, then `merge()` on the branch you keep |
| My result is already known to be incomplete | `errs.silence(CASCADE)` |
| I genuinely want no diagnostics at all | `silent(DISCARD)` |
| I want to both act on them and watch them | `ErrorListener.tee(act, watch)` |

The three silences behave identically on purpose — nothing may branch on which one it holds — so
the choice is documentation for the next reader, and `grep PROBE` is the list of the compiler's
speculative paths.

They are one concept with the reason as a value, not three different constructs. Two entry points,
differing only by whether you have a listener to derive from:

```java
silent(why)        // you have none: a shared constant per reason
errs.silence(why)  // you have one: a wrapper that keeps it reachable via suppressed()
```

`silenceReason()` gives the reason back, so a host that republishes diagnostics can tell a probe
from a cascade — which is what lets it offer the second as related information and drop the first.
Of the 160 sites that reach for a probe, 76 have no listener in scope at all, which is why both
entry points exist rather than one.


### Report a diagnostic

The message parameters are the trailing arguments. The location is a `Site`, which is what makes
that possible: an `Object[]` in the middle of the signature is what used to force every call site
to build an array by hand.

Static-import the site factories and the silences rather than qualifying them; `ErrorListener.`
repeated on every line is noise, and these names do not collide with anything:

```java
import static org.xvm.asm.ErrorListener.at;
import static org.xvm.asm.ErrorListener.in;
import static org.xvm.asm.ErrorListener.NOWHERE;

errs.error(Compiler.NAME_UNRESOLVABLE, at(this), getValueString());
errs.warn (Compiler.SUSPICIOUS_CAST, in(source, lStart, lEnd), typeFrom, typeTo);
errs.fatal(Parser.FATAL_ERROR, NOWHERE);
```

Three ways to say where, and they are a closed set, so a host can switch over them exhaustively:

| | means |
|---|---|
| `in(source, lPosStart, lPosEnd)` | a span of source text |
| `at(xs)` | an XVM structure, which has no source location of its own |
| `NOWHERE` | genuinely nowhere: a whole-compilation failure |

The older `log(severity, sCode, Object[], source, start, end)` overloads still exist and are
deprecated. Nothing in the tree calls them; `javatools` compiles under `-Xlint:all` with no
deprecation warning, which is the check that keeps it that way.

### Ask what a listener has seen

Recording a diagnostic and deciding to abandon the work are separate questions. `log` is `void`
precisely so that they cannot be confused.

```java
if (errs.isAbortDesired()) {          // budget spent, or a FATAL arrived
    throw new CompilerException("error list is full: " + errs);
}
if (errs.hasSeriousErrors()) { ... }  // an ERROR or worse has been reported
if (errs.hasError(Compiler.NAME_MISSING)) { ... }  // this specific code
```

### Choose a budget

Three named values, defined once on `ErrorList` and nowhere else:

```java
new ErrorList()                      // no reason to choose a number: DEFAULT_MAX_ERRORS
new ErrorList(ErrorList.UNLIMITED)   // only a FATAL stops the work
new ErrorList(ErrorList.FIRST_ERROR) // stop at the first serious error
```

### Speculate

Two different things, and picking the wrong one is the classic bug in this area.

**A trial whose failure the user should hear about** if every alternative also fails — branch,
then merge only the attempt you keep:

```java
ErrorListener errsAttempt = errs.branch(node);
Expression    exprNew     = expr.validate(ctx, typeTarget, errsAttempt);
if (exprNew != null) {
    errsAttempt.merge();   // it was the right road; the diagnostics count
}                          // otherwise drop it: nothing was reported
```

**A trial whose failure *is* the answer** — "would this expression fit that type?" — probe. The
return value is what the caller acts on, so the diagnostics are noise by construction:

```java
if (!ctx.requireThis(getStartPosition(), silent(PROBE))) {
    return null;   // a question, not an assertion
}
```

### Suppress a cascade

Different again from both of the above. Once a result is known to be built from incomplete
information, everything after it describes the incompleteness rather than the user's code, and
reporting it buries the one diagnostic that matters.

```java
private static ErrorListener cascade(boolean fIncomplete, ErrorListener errs) {
    return fIncomplete ? errs.silence(CASCADE) : errs;
}
```

Choose at each use rather than rebinding the listener, so that an `errs` parameter still means
what its signature says all the way down a method:

```java
if (!collectChildInfo(constId, ..., cascade(fIncomplete, errs))) {
    fIncomplete = true;
}
```

`silence(CASCADE)` wraps the receiver instead of returning a shared constant, so the suppression
is a decision about one computation, and what was suppressed is still reachable:

```java
ErrorListener quiet = errs.silence(CASCADE);
assert quiet.isSilent();
assert quiet.silenceReason() == CASCADE;
assert ((SilentErrorListener) quiet).suppressed() == errs;
assert quiet.silence(CASCADE) == quiet;   // idempotent; safe to call per use
```

### Say you want nothing

```java
compile(source, silent(DISCARD));   // "I do not want them"
```

`DISCARD` and `PROBE` behave identically and deliberately so — nothing may branch on which one a
listener holds. They are separate reasons because they are separate intentions, and because
`grep PROBE` is the list of the compiler's speculative paths.

### Host it

A host implements the interface, or takes the one-liner. A bare lambda is a trap: it supplies
only `log`, and inherits defaults that answer as though nothing had been reported, which the
compiler asks around a hundred times to decide whether a stage may proceed.

```java
// WRONG: receives the diagnostics, then tells the compiler they did not happen
ErrorListener naive = problems::add;
assert !naive.hasSeriousErrors();   // even after an ERROR

// RIGHT: same one-liner, answers truthfully
ErrorListener host = collecting(problems::add);
```

Report to two places at once — one to act on, one to watch — with `tee`:

```java
ErrorList recorder = new ErrorList(ErrorList.UNLIMITED);
buildSomething(tee(errs, recorder));
// later, replay to a different caller; deduplication makes it idempotent
recorder.logTo(errsLater);
```

### Publish to a problem view

What an LSP adapter actually needs. `Site` being a closed set is what lets the mapping be
exhaustive instead of testing which nullable field happened to be populated:

```java
ErrorListener host = collecting(err -> publish(switch (err.site()) {
    case Site.In   site -> diagnostic(err, site.source(), site.lPosStart(), site.lPosEnd());
    case Site.At   site -> diagnostic(err, site.xs().getDescription());
    case Site.None ignore -> wholeFileDiagnostic(err);
}));
```

**Name every document.** A diagnostic's identity includes the name of the source it came from,
and an `ErrorList` drops anything whose identity it has already seen. Two unnamed in-memory
documents with a problem at the same offset therefore collide, and the second is discarded
uncounted. An editor's unsaved buffers are exactly that case — not on disk, but the host knows
the URI:

```java
new Source(text, uri.toString())   // not new Source(text)
```

### Tutorial: wiring a host from scratch

What an embedding host — an editor's language server, say — has to do, end to end. Each step is
one of the guarantees the phases exist to provide.

**1. Build a listener that answers truthfully.** Do not pass a bare lambda. `ErrorListener` is a
functional interface, so a lambda compiles, but it supplies only `log` and inherits defaults that
say nothing was reported. The compiler asks those defaults around a hundred times to decide
whether a stage may proceed.

```java
List<ErrorInfo> problems = new ArrayList<>();
ErrorListener   errs     = collecting(problems::add);   // NOT problems::add on its own
```

**2. Name the document.** A diagnostic's identity includes the name of the source it came from,
and an `ErrorList` drops anything whose identity it has already seen. Two unnamed in-memory
documents with a problem at the same offset collide, and the second is silently discarded.

```java
Source source = new Source(text, uri.toString());
```

**3. Compile, and expect failure to be ordinary.** Source that does not compile is the normal
case for an editor, not an exceptional one. Aborting because the source has errors is not an
internal error, and the diagnostics have already been reported through the listener.

```java
try {
    new Parser(source, errs).parseSource();
} catch (CompilerException ignore) {
    // an unrecoverable parse abandons its progress; the diagnostics are the point
}
```

**4. Ask the listener, not the exception, what happened.**

```java
if (errs.hasSeriousErrors()) { ... }
```

**5. Turn each diagnostic into whatever your protocol wants.** `Site` is a sealed interface, so
this switch is exhaustive and the compiler will tell you if a new shape is ever added — which is
the whole reason it is a closed set rather than three nullable fields.

```java
for (ErrorInfo err : problems) {
    publish(switch (err.site()) {
        case Site.In   site   -> range(site.source(), site.lPosStart(), site.lPosEnd());
        case Site.At   site   -> wholeSymbol(site.xs().getDescription());
        case Site.None ignore -> wholeFile();
    }, err.getSeverity(), err.getCode(), err.getMessage());
}
```

**6. Reuse the listener across documents if you want one problem list** — that works, provided
step 2 was done. `CompilerDiagnosticsTest` pins both halves of this: that named documents
accumulate, and, as the positive control, that unnamed ones do not.

### Writing compiler code that reports

Five rules, each of which is a phase:

1. **Take `errs` as a parameter and pass it on.** Never find one ambiently, never store one you
   were not given, never assign over the parameter. If you need a different listener for part of
   the work, choose it at the point of use.
2. **Never accept `null`.** There is nothing to check, because nothing produces one. A caller that
   wants silence names it.
3. **Report through the severity-named methods**, with the parameters trailing:
   `errs.error(CODE, at(this), a, b)`. The array-shaped overloads are deprecated.
4. **Recording is not deciding.** `log` is `void`. If you need to stop, ask `isAbortDesired()`.
5. **Say which silence you mean.** `PROBE`, `CASCADE` and `DISCARD` are three intentions, not
   three spellings — and the reason travels with the listener, so a host can tell them apart.
6. **Speculate with `branch`.** A trial whose diagnostics count only if you keep the result is a
   branch; the parser's `attempt()` is one. Do not build a second mechanism for it.

### Testing diagnostics

The contract is covered by six test classes; add to them rather than re-deriving. The pattern that
catches the most is a **positive control** — assert the thing still fails when the fix is removed:

```java
@Test
public void testUnnamedDocumentsAreIndistinguishable() {
    ErrorList errs = new ErrorList(UNLIMITED);
    parse(new Source(DOC), errs);
    parse(new Source(DOC), errs);
    assertEquals(1, errs.getErrors().size(),
            "identical unnamed sources produce one identity, so one diagnostic");
}
```

### Divert reporting for a stretch of work

Most code takes a listener as a parameter and passes it on. Three things cannot: the parser
(threading one through two hundred parse methods is not a refactor), a `FileStructure` (an interned
`TypeConstant` asked to build a `TypeInfo` has no caller to ask), and a `NameResolver` (the
callbacks it makes have no listener of their own). Those report through a destination, and
`Reporting` is where the destination lives.

```java
private final Reporting f_errs;              // the holder is final

f_errs.get().log(...);                       // where diagnostics go right now

try (Reporting.Scope quiet = f_errs.to(silent(DISCARD))) {
    ...                                      // and for this stretch, somewhere else
}                                            // put back on every exit, exceptions included
```

It is the only mutable `ErrorListener` reference left in the compiler. **It fixes lifetime, not
ownership**: the destination is reachable by anything holding the owner, so two threads through one
owner still interfere. Ownership is fixed by a parameter. Do not add a fourth user without first
asking whether a parameter would do.

### A note on budgets

`ErrorList` takes a number of serious errors to tolerate. Most call sites in the tree pass a
literal, and the literals are arbitrary: instrumenting every construction across the whole test
suite and a full XDK build shows that **no budget except a deliberate one in a budget test ever
binds** — the largest number of errors any list actually accumulated was 50, against budgets of
5, 10, 24, 25, 100 and 1000.

So do not agonise. `new ErrorList()` is the answer unless you have a reason; name `UNLIMITED` or
`FIRST_ERROR` when you do.

### Style

`ErrorListener.` repeated on every line is noise. Static-import what you use — none of these
names collide with anything in the tree:

```java
import static org.xvm.asm.ErrorList.FIRST_ERROR;
import static org.xvm.asm.ErrorList.UNLIMITED;
import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.Silence.PROBE;
import static org.xvm.asm.ErrorListener.at;
import static org.xvm.asm.ErrorListener.collecting;
import static org.xvm.asm.ErrorListener.in;
```


## Plan

Seven phases, each independently reviewable and revertable, ordered so the mechanical work lands
before anything semantic. Phases 1-3 are worth doing even if the rest is deferred.

### Phase 1 — Fix the diagnostic deduplication bug *(independent, do first)*

`ErrorInfo.genUID()` builds a key that `ErrorList.log` uses to drop duplicates — and a collision
drops the diagnostic entirely, since the whole body is inside `if (f_setUID.add(uid))`. The key is
wrong twice:

```java
    .append(m_lPosStart)
    .append(':')
    .append(m_lPosStart);     // <- the second is meant to be m_lPosEnd
...
    .append(Arrays.hashCode(m_aoParam));   // 32-bit digest of the parameters
```

Two diagnostics about an expression and about the larger expression containing it start at the same
character, so this is not a contrived shape. Demonstrated against `origin/master`:

```
logged 2 diagnostics with different end positions
  errors retained : 1
     [1:1..1:11] PARSER-03: Expected token a; found b. ("")
```

The second diagnostic is not reported, not counted, and nothing indicates that anything was
suppressed. The user fixes the reported error, recompiles, and is shown the next one — so it
presents as a compiler that reports errors one at a time rather than as a bug.

Two one-line edits, no signature change, plus a test. This is the highest value-per-line change in
the document and does not depend on anything else here.

### Phase 2 — A reporting API that can be called without ceremony *(additive)*

Today every diagnostic is reported through one of two positional overloads:

```java
boolean log(Severity severity, String sCode, Object[] aoParam, Source source, long start, long end);
boolean log(Severity severity, String sCode, Object[] aoParam, XvmStructure xs);
```

which forces call sites to write the parameters as an explicit array:

```java
errs.log(Severity.ERROR, Compiler.NAME_UNRESOLVABLE, new Object[]{getValueString()}, this);
```

There are **31 `new Object[]` sites in 13 files**, and of 122 `log(Severity…)` call sites **30 pass
`null`** where the array would go. Varargs cannot simply be added: `aoParam` sits in position three,
*before* the location arguments, so `log(Severity, String, Object...)` is ambiguous with
`log(Severity, String, Object[], XvmStructure)` — and the 30 sites passing a literal `null` would
become ambiguous too.

The fix is to make the location a **type** rather than a variable-length tail, which frees the tail
for the parameters. Small, sealed, three cases:

```java
sealed interface Site {
    record At(XvmStructure xs)                          implements Site {}
    record In(Source source, long lPosStart, long lPosEnd) implements Site {}
    // plus a NONE for diagnostics with no location
}

static Site at(XvmStructure xs);
static Site in(Source source, long lPosStart, long lPosEnd);
```

which makes the parameters a genuine tail, and lets the severity read as the verb:

```java
default boolean log  (Severity severity, String sCode, Site site, Object... aoParam);
default boolean error(String sCode, Site site, Object... aoParam);
default boolean warn (String sCode, Site site, Object... aoParam);
default boolean info (String sCode, Site site, Object... aoParam);
default boolean fatal(String sCode, Site site, Object... aoParam);
```

```java
errs.error(Compiler.NAME_UNRESOLVABLE, at(this), getValueString());
```

**This phase is purely additive.** The two existing overloads stay and keep working, so nothing has
to move; only the 31 `new Object[]` sites are migrated, as a demonstration and to retire the worst
of the noise. The remaining ~90 call sites migrate opportunistically, or never.

**Why a type and not just more overloads.** `Site` is also the thing an LSP server needs. An LSP
`Diagnostic` is a range plus a severity plus a message, and today a listener receives the location
as either a `Source` and two `long`s or an `XvmStructure`, and has to work out which. A sealed
three-case type is directly switchable:

```java
ErrorListener toLsp = err -> publish(switch (err.site()) {
    case Site.In in -> range(in.source(), in.lPosStart(), in.lPosEnd());
    case Site.At at -> rangeOf(at.xs());
    case Site.None n -> WHOLE_FILE;
});
```

That is the shape the prior-art branch arrived at, and the reason it could offer decorators —
a tee, an SLF4J sink, a JFR sink — as ordinary listeners. Those are **not** in scope here; the point
is only that this phase does not paint us out of them.

**Severity is decided, not inherited.** Worth writing down as the convention while adding the verbs:
report at `WARNING` when the compiler recovers, `ERROR` when the caller's operation failed, `INFO`
when only tracing, and `FATAL` immediately before throwing. Never make control flow depend on what
the listener does with it.

### Phase 3 — Make the two traps safe for a custom listener

Both bite the moment someone writes the LSP listener, and neither is a sweep.

- Give `merge()` a default that is safe on a non-branched listener, or make branching the only way
  to obtain something mergeable.
- Make `branch()`'s default budget agree with `ErrorList`'s rather than silently being 1.

### Phase 4 — Never null *(the mechanical core)*

- Delete the ~13 `errs == null ? silent(DISCARD) : errs` substitutions and the ~10 `if (errs != null)`
  guards, in `StageMgr`, `Expression`, `InvocationExpression`, `TypeExpression`, `ElvisExpression`,
  `NameExpression`, `LambdaExpression`, `NewExpression`, `Launcher`, `api/EmbeddingSupport`.
- Add `requireNonNull(errs, "errs")` at the boundaries only: the constructors that store one, and
  the public entry points (`EmbeddingSupport.compile`/`run`, the six `tool/` launcher constructors,
  `Launcher.launch`).
- Annotate those boundary parameters and the fields `@NotNull`
  (`org.jetbrains.annotations`, already wired as `compileOnly` in `javatools` and
  `javatools_utils`; the existing house pattern is `Lazy.java` — `requireNonNull(x, "x")`).
- Convert every literal `null` argument into a named silent listener, so the call site states its
  intent.
- Delete the ~29 `@param errs … (optional)` javadoc lines, which will then be false. Two are
  already false today: `ModuleInfo.getSourceTree` and `Context.markVarWrite` both document `errs`
  as optional and dereference it unconditionally — there is a test asserting the resulting NPE.

**Prove it the way the prior-art branch did**: add the `requireNonNull` calls first, then run a
clean `./gradlew xdk:installDist`. Every remaining offender names itself in a stack trace. Do not
rely on grep — that branch found a site (`Expression.testFitAsType`) whose behavior silently
depended on whether its caller passed null.

### Phase 5 — Single ownership, no setters

Done:

- Deleted `XvmStructure.setErrorListener`, which delegated the mutation to its *parent*, so any
  structure could redirect the diagnostics of its whole containment tree. Removing it broke exactly
  one line - the `@Override` on `FileStructure` - which is how little it was used for anything
  legitimate.
- Deleted `XvmStructure.ensureErrorListener`: once the listener was required it could only return
  its own argument.
- Fixed the restore in `compiler/Compiler`. The file is parked on a silent listener for the
  duration of a compilation, but the restore sat inside an "if no serious errors" branch, so a
  compilation that reported errors left the file permanently silenced - which matters for a
  resident compiler that reuses structures across requests. It is a `finally` now.

*Since built:* the park is a scope rather than a setting. `setErrorListener` is gone;
`reportingTo()` hands out a `Reporting.Scope` that restores on close and nests, and the compiler
holds it for exactly as long as the compilation lasts. The silence is derived from the caller's
listener as a `CASCADE`, so what it suppresses stays reachable - which matters, because
instrumenting it showed the park swallows about sixty ERROR-severity diagnostics during a
*successful* XDK build:

| code | count | |
|---|---|---|
| `VERIFY-70` | 30 | `@Override` indicated, no super method found |
| `VERIFY-67` | 24 | property information contains conflicting types |
| `COMPILER-140` | 4 | annotation not applicable |
| `COMPILER-38` | 3 | name unresolvable |

All twenty distinct messages sit on anonymous inner classes and unbound generics - one names
`Future<PendingTypeParameter>`, an internal placeholder for a type parameter that has not resolved
- which is the signature of a `TypeInfo` built on half-finished structures. They are very probably
artifacts. Nobody could have known, because until now they were destroyed rather than suppressed.
**Whether any is real is a type-system question and deserves an owner.**

*And then deleted.* The park existed only to quieten one line - `TypeConstant.ensureTypeInfo()`,
which walked up to the file because an interned value has no caller to ask. Two measurements
settled what that line should do instead:

- across a full XDK build and test run, `ErrorListener.RUNTIME` - the end of the walk, which
  prints to stdout - received **nothing** from real code. The one hit was a test calling it
  deliberately. So the ~68 runtime and JIT callers never reported anything;
- during a compilation the file was parked on a silence anyway, so the ~46 compile-time callers
  were already quiet.

Both halves were therefore already silent, by arrangement rather than by design.
`ensureTypeInfo()` says its own silence now, and the arrangement is gone with it:
`FileStructure.getErrorListener` and its pool-then-RUNTIME fallback, `FileStructure.reportingTo`
and its holder, `XvmStructure.getErrorListener`, and the compiler's park. 166 lines deleted, 57
added, and the XDK compiles to byte-identical modules.

The lesson worth keeping: **ownership here was not fixed by propagating a listener to 115 call
sites, it was fixed by deleting the thing that let 115 call sites exist.** What remains is the
optional, incremental part - the ~46 compile-time sites can each be given a real listener one at a
time, turning a deliberate silence into a diagnostic, visibly and reviewably.

The prior art put ownership on `ConstantPool`, with a documented argument: the two callers of the
old setter were the compiler patching in a listener it already had (a constructor parameter written
as a mutation) and an engine pointing a *shared library pool* at one host's sink (a race, last
writer winning).

### Phase 6 — Name the kinds of silence

Split the single `BLACKHOLE` by intent. The prior art used `PROBE` for "speculative work whose
failure is the answer" and kept `BLACKHOLE` for "no sink attached", behaviorally identical and
deliberately so, so that nothing can branch on which it holds. The value is that
`grep PROBE` becomes the list of the compiler's speculative paths.

Also replace the ~10 `errs = silent(DISCARD)` reassignments in `TypeConstant` — which mean
"this result is provisional, stop reporting" — with a named method conveying that, e.g.
`errs.silence(CASCADE)`. **Do not make these sites report.** They exist to prevent error cascades
from incomplete `TypeInfo` builds; "fixing" them regresses the compiler into cascades.

*As built, this went further than planned.* Review pointed out that naming the decision was not
enough while it was still carried out by assigning over the `errs` **parameter**, which in all four
methods stopped meaning what its signature said partway down. Two changes followed:

- the choice is made at each use — `cascade(fIncomplete, errs)` — so nothing is rebound;
- `errs.silence(CASCADE)` returns a `SilentErrorListener` wrapping the receiver, instead of the
  shared `PROBE` constant. A probe and a cascade are not the same silence: a probe's failure *is*
  the answer and nobody ever wants those diagnostics, whereas a cascade's are real diagnostics
  that happen to be consequences of a known-missing piece. Keeping the receiver is what leaves
  that difference recoverable for a host that wants them as related information.

Verified byte-for-byte: the whole XDK compiles to identical modules before and after, all 22 of
them, once the wall-clock timestamp stamped into each one is masked out.

### Phase 7 — The state-flag fields

Replace the `null`-as-state-flag idiom in the four `m_errs*LabelVars` /
`m_errsValidatingFinally` fields. Last, because it is the only phase that needs a real redesign
rather than a deletion, and nothing else depends on it.

## What not to do

- **Do not introduce a `Diagnostics` type.** The prior-art branch assessed exactly this
  (`docs/reentrancy/plans/diagnostics-vehicle-assessment.md`) and rejected it: a 639-parameter,
  1814-argument, 164-file rename that fixes none of the four things actually broken. The vehicle is
  fine.
- **Do not make it ambient.** A thread-local or context object would rebuild
  `ConstantPool.getCurrentPool()`, which is already a known smell here —
  `FileStructure.getErrorListener()` consults it and has a comment saying ownership belongs in a
  parameter.
- **Do not branch the speculative probes.** The user's instinct was "use `branch` instead of
  `BLACKHOLE` for speculative execution", and that is right for trials whose failure the user
  should eventually hear about. It is wrong for the ~52 `testFit`/`isA` probes: the return value is
  the answer, and branching would allocate a listener per probe on a hot path to collect
  diagnostics nobody reads. The prior art re-scoped its own plan for this reason. Those become a
  *named* silent listener (Phase 5), not a branch.
- **Do not annotate all 586 parameters.** Enforcement at boundaries, not decoration everywhere.

## Verification

Per phase:

1. `./gradlew :javatools:test --tests "org.xvm.asm.*" --rerun-tasks --no-build-cache`, reading the
   JUnit XML rather than the console. A new test pins the dedup fix.
2. A test that a non-`ErrorList` listener survives `branch()`/`merge()` and does not abort early.
3. Clean `./gradlew xdk:installDist` with the `requireNonNull` calls in place — the stack traces
   are the work list. Then full `./gradlew build`.
4. Full `./gradlew build`, plus the JIT test module run interpreted and under `--jit`.
5. `grep PROBE` should enumerate the speculative paths and nothing else; the XDK must still build
   with identical output.
6. Full `./gradlew build`; the loop-label tests are the coverage that matters.

Throughout: `./gradlew spotlessCheck` alone before every commit, since locally `check` runs
`spotlessApply` and silently repairs the tree.

### The gate that actually catches things

A green build says less than it looks. Three things caught real mistakes in this work and are
worth repeating on anything that touches reporting:

**Compiled output, byte for byte.** Every change here claims not to alter what the compiler emits,
and that is checkable: build the XDK before and after and compare the modules. The only difference
between two builds of identical source is the wall-clock timestamp stamped into each module
(`FileStructure(String)` uses `Instant.now()`; the `(String, Instant)` overload exists for
reproducibility and the tests use it). Mask that and the comparison is exact - 179 differing bytes
across 22 modules, every one of them inside an ISO-8601 timestamp.

```java
Pattern TS = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d+Z");
// blank the timestamps, then compare xdk/build/install/xdk/lib/*.xtc before and after
```

**A positive control.** A test that passes proves nothing until you have watched it fail. Every
guard added here was checked by reverting the fix and confirming the test catches it - the naming
fix, the kept-attempt warning. A guard nobody has seen fail is a guard nobody knows works.

**Measuring rather than asserting.** Several confident-sounding claims in this document started out
wrong and were corrected by instrumenting: that the park discarded nothing (it discards about
sixty diagnostics a build), that the error budgets were chosen (no budget ever binds), that a
cascade decorator would be too costly (7040 allocations over a whole XDK build). If a claim about
behavior can be counted, count it.

## Historical parity assessment

This assessment records the branch before the later hardening passes. The rationale below includes
decisions that have since been implemented, notably `void log`, nonthrowing `RUNTIME`, final listener
ownership and TypeInfo replay. It is not the current backlog. Use
[the integration plan](errs-integration-plan.md#remaining-work-to-establish-the-full-api-poc-2026-09-23)
for current limits and the pre-extraction review.

### Gap to full parity

| | state |
|---|---|
| Dedup key, the named silences, `Site` + varargs, never-null, no parent-mutating setter, no null-as-state | done, phases 1-7 |
| `log()` returns `void`, abort asked separately | done |
| `ErrorListener.RUNTIME` stops throwing from inside `log()` | done |
| `ResolutionCollector.getErrorListener()` - the listener smuggled through a callback interface | done |
| `TypeInfo` carries and replays its own diagnostics | mechanism POC done; the 126-call-site migration is not |
| `EvalCompiler` / `ModuleInfo.Node` listeners final and created with their owner | done |
| every listener field final; one mutable reference, inside `Reporting` | done |
| the parser's speculation expressed as `branch`/`merge` rather than its own mechanism | done |
| the compile-time park expressed as a scope with a stated lifetime | done |
| an end-to-end test of what an editor is told | done - `LspRoundTripTest` |
| the LSP server's `XdkAdapter` wired to the compiler | done - it compiles through the embedding API and publishes diagnostics |
| an outline from the compiler: `documentSymbol`, and the symbol under the cursor | done - from the AST, since the structures carry no positions |
| completion, go-to-definition, find-references | definition and references done for one document, on two new accessors; completion blocked, see below |
| the ambient listener lookup | deleted rather than propagated through |
| cancellation of a stale compilation | done, coarsely - `ErrorListener.cancellable` drives `isAbortDesired()` from "a newer edit exists", and the compiler asks between stages |
| Runtime-side listener: `Container`, the connector, `recordRuntimeFailure` | not started |
| Failures with nowhere to go: 56 `System.err`, 35 empty catches | audited; see `errs-audit.md` |
| `Origin` (thread, fiber) stamped on each diagnostic | POC done, unconsumed |
| Decorators - tee, SLF4J, JFR sinks | `tee` done, the rest not needed until a host asks |
| `ErrorList` thread-safety | **answered differently**; see below |

None of it blocks an LSP that compiles a document with its own listener and reads what it
collected. Why you would do each, and why you might not:

**`ResolutionCollector.getErrorListener()` - done, and smaller than expected.** It defaulted to a
silent listener, so name resolution reported into a sink nobody chose. Both collectors in the tree
already overrode it, so the default was never reached and existed only as a trap for the next one:
deleting it compiles untouched and is enforced from here on. The prior art threaded `errs` through
the three resolution methods instead, which would have meant 8 implementors and 18 call sites of
`resolveName` to enforce an invariant two implementations already kept.

**`RUNTIME` throwing from `log()` - a correctness hazard, not a style one.** It throws
`IllegalStateException` from inside the reporting call at `ERROR` and above, so the throw pre-empts
whatever the detecting code was about to throw, and the exception *type* ends up depending on who
is listening. Against: something must still fail loudly when nobody is listening, and the
no-listener case is exactly where nobody is watching, so the replacement behavior has to be
decided. Entangled with the next item.

**`log()` returning `void` - the one thing between us and an honest host listener.** The boolean
means *abort*, conflating recording with control flow: a host that only wants to watch has no
correct value to return, since `false` suppresses a legitimate abort and `true` invents one.
Mechanically tiny - six readers, of which only `Lexer` and `Parser` branch on it. Against: it is
public API, so any external implementor breaks. Postponed for that reason alone.

**`TypeInfo` diagnostics - the highest-value correctness item, and its own project.** `TypeInfo` is
memoized, so whichever caller builds it first owns its diagnostics; if that is a speculative probe,
the probe produces the user-visible errors and the caller that cared gets the cache and hears
nothing. Ownership decided by call ordering is not something anyone can reason about. It also
finishes the never-null story by deletion rather than relocation. Against: 126 `ensureTypeInfo()`
call sites if the no-arg overload goes, and replay must be idempotent per listener or it
reintroduces the double-reporting that phase 1 fixed.

**`EvalCompiler` / `ModuleInfo.Node` listeners final - cheap, low value.** `EvalCompiler.m_errs` is
null until `createLambda` runs, so `getErrors()` throws if asked first, and it is one-shot so it
should be final. Local and near-zero risk, but it unblocks nothing.

**The runtime side - not yet.** A host cannot observe VM-level failures today:
`recordRuntimeFailure` captures a defect for `join()` to rethrow and prints it. That matters for a
debugger or a test runner that *runs* code, and not at all for an LSP that compiles. Do it when
there is a host that runs code.

**`Origin` (thread, fiber) - not yet, and carefully when it happens.** It earns its keep only with
parallel compilation or a server multiplexing requests. It is also a trap: it must never enter the
deduplication key, which is the mechanism phase 1 repaired, so adding it early risks re-breaking
that for no current benefit.

**Decorators - when a host asks.** Small and additive, and trivial to add later precisely because
the interface is now clean. That is the payoff of the phases, not more work to do up front.

**The 56 `System.err` sites and 34 empty catches - an audit, not a refactor.** These are places
where a failure has nowhere to go, and the prior art found real bugs in this category: a DNS
continuation that turned an `Error` into "host not found", a swallowed keystore delete so a
certificate revocation reported success. Each of the ninety needs a judgment call, and the output
is bug reports rather than a diff. Worth doing as its own investigation.

### Why not ScopedValue

A dynamically-scoped ambient value is the obvious modern answer to "who hears a diagnostic nobody
was given a listener for", and Java 25 has `ScopedValue`. It was considered and rejected.

It would fix the lifetime and the thread-confinement of the ambient lookup while preserving the
actual defect: a signature still would not say where diagnostics go. A missed binding would not
fail - it would fall back silently, here to `RUNTIME`, which prints. That is the same failure class
this work exists to remove, and the invisibility to the type system is exactly how 110 of the 124
`ensureTypeInfo()` call sites came to have no listener in scope in the first place.

Explicit propagation is the correct fix. It is not affordable yet, and the measurement says why:
those 110 sites are not a mechanical rename but 110 decisions about where a listener comes from,
each cascading into its callers. Approach it from the leaves, if and when someone is working on the
type system anyway.

### The decision, and what follows from it

#### Ownership: the request owns it, and nothing else should

Decided by looking at the two consumers rather than in the abstract.

**The Gradle plugin already does the right thing.** `IsolatedDirectExecutor` builds a fresh
`ErrorList(100)` per compile, per run and per test, and passes it in:

```java
final var err = new ErrorList(DEFAULT_ERROR_LIMIT);
return Launcher.launch(options, console, err);
```

One listener per request, created by the caller, discarded with the result. Gradle runs tasks in
parallel, so several of these can be live at once in one JVM.

**The language server needs exactly the same shape.** `Adapter.compile(uri, content)` returns a
`CompilationResult` carrying `List<Diagnostic>`, where `Diagnostic` is already an immutable record
of location, severity, message and code - which is `ErrorInfo` plus `Site` under a different name.
The existing adapters note that `compile()` runs on the LSP message thread while reads happen on
the ForkJoin pool, so per-document results are already held in a `ConcurrentHashMap`. A compiler
adapter would compile a document with its own listener and convert what it collected.

**So the listener must not be owned by a long-lived structure.** Putting it on `ConstantPool` -
which is what the prior-art branch did - is wrong for these two consumers, and for the reason that
branch itself gives when arguing against a shared sink: a pool outlives the request, and library
pools are shared across requests, so two concurrent compiles would race, last writer winning, each
reporting the other's diagnostics. A `FileStructure` outlives the request too; that is exactly why
leaving one silenced after a failed compile was a bug worth fixing.

The listener is therefore a **parameter**, which it already is at 586 sites and is now non-null.
Nothing needs re-homing.

**Which reframes the remaining 8 sites.** They are not an ownership question. They exist to serve
`ensureTypeInfo()` with no argument, and `XvmStructure.log` where no listener is in hand - and the
reason those have no listener is that `TypeInfo` is *memoized*. Whichever caller builds it first
produces its diagnostics; a later caller that actually cared gets the cached result and hears
nothing. Which caller owns them is decided by call ordering.

The fix is to make `TypeInfo` carry its own diagnostics and replay them to whoever asks, rather
than to find an ambient listener to report them to once. Then:

- `ensureTypeInfo()` with no argument either goes away or means "the cached info, reporting
  nothing";
- `FileStructure.getErrorListener()`, its field and the ambient pool lookup are deleted rather than
  re-homed;
- the `RUNTIME`-throws-versus-silent asymmetry goes with them, because nothing looks for an absent
  listener any more.

That is a bigger piece of work than the seven phases and should be its own plan. It is a
memoization problem wearing an ownership problem's clothes.

#### Thread safety without synchronization

`ErrorList` is not thread-safe. The way to keep it that way is for a listener never to be shared:
one per request, as both consumers already do, so there is nothing to synchronize. A branch is
per-subtree and merges back into its parent on one thread, which does not change that.

Where something genuinely does cross threads, make it immutable rather than locked. `ErrorInfo`
and `Site` are already values and should become records; a host that fans diagnostics out to
another thread is then safe by construction. If a concurrent sink is ever unavoidable - parallel
compilation reporting into one list - it should accumulate lock-free rather than with a monitor,
and be a separate implementation of the interface rather than a change to `ErrorList`, so the
single-threaded path pays nothing.

## Language-server investigation and current status

The original work groups below explain how the compiler adapter grew beyond diagnostics and an
outline. Most are now implemented. The adapter also supplies typed hover, definition, references,
identity-based highlights, folding, selection and symbols from compiled open documents. These
answers now use a Kotlin semantic snapshot for semantic facts and the retained AST for structure.
The tables distinguish completed work from remaining compiler and editor limitations.

Two historical findings shaped this list; both have since been addressed:

1. **The XDK-backed tests never run in CI.** `XdkAdapterTest` and `TypeInfoDiagnosticsTest`
   `assumeTrue` on `XDK_HOME`, `lang/lsp-server`'s test task does not set it, and CI does not
   either. They skip silently - green, having executed nothing. Everything below is untested
   until this is fixed, so it is first.
2. **A validated AST node already knows what a name resolved to; it just will not say.**
   `NameExpression.m_arg` is a `private transient Argument`, set during resolution and still
   there when `compileModule` returns, with no accessor. The document said the side with
   positions does not know the answer. After validation that is not true - the answer is on the
   node, out of reach. That changes definition, hover and references from "needs a new
   resolution layer" into "needs an accessor and a walk".

   **Done**, along with group 2 and most of group 3: see "What the compiler adapter can and
   cannot do, measured" below for what that turned out to cost and where it stops.

### 1. Make what exists actually run *(nothing new; it is all testing)*

| | task |
|---|---|
| 1.1 | Done: Gradle consumes compiled module variants directly and bundles them in the server. Required compiler-consumer tests fail on missing resources; no `installDist`, extraction task, `XDK_HOME` or skip assumption is needed |
| 1.2 | Done: CI requires the selected consumer classes to execute with `skipped=0` |
| 1.3 | Done: `XdkLanguageServerTest` covers protocol behavior; `XdkStdioTest` launches the packaged server and exercises real stdio, bundled resources and process exit |
| 1.4 | Done: controlled lifecycle/protocol tests cover stale-result rejection, cancellation and close/reopen; the packaged test exercises rapid edits |

### 2. What the AST alone can answer *(no compiler change)*

`Analysis` now retains the AST for structural queries and a separate immutable semantic snapshot.
The original structural work list is complete; highlights moved to resolved-identity matching:

| | task | notes |
|---|---|---|
| 2.1 | Keep the parsed AST on the cached analysis | everything in this group depends on it |
| 2.2 | `documentHighlight` | implemented by resolved identity; reads are READ, assignment and compound-assignment targets WRITE, declarations TEXT |
| 2.3 | `foldingRange`, `selectionRange` | both are node extents, which the AST has exactly |
| 2.4 | `workspaceSymbol` | the per-document symbols are already cached per URI; this is a query over them |
| 2.5 | Hover, the declaration half | the signature of the declaration under the cursor, from the same walk the outline uses |

**The remaining design choice.** Tree-sitter already supplies these structural queries on an
error-tolerant parse. A hybrid could preserve syntax features while the compiler cannot parse an
edit, but it needs explicit document-version ownership so syntax and semantic ranges cannot be
mixed across edits. This is the incomplete-source decision; the current adapter remains compiler-only.

### 3. The bridge: what a name refers to *(a small compiler API, then the features)*

| | task | notes |
|---|---|---|
| 3.1 | Expose the resolved target of a name: an accessor on `NameExpression` for what it resolved to, or a visitor over the returned AST that yields (position, `Constant`) pairs | the information exists and is retained; this is about reach, not computation. Read-only, and it cannot change what the compiler decides |
| 3.2 | Go-to-definition, same file | name -> `IdentityConstant` -> the declaring node in this document |
| 3.3 | Hover with types | the node's resolved type, which is what makes hover worth more than a signature |
| 3.4 | Find-references, same file | the inverse of 3.2 over one AST |
| 3.5 | Project compilation and cross-file source ownership, then an index | partial: shared module compilation with unsaved overlays owns cross-file definition/references; definition, references and workspace symbols span discovered/configured source graphs, including unopened modules. A persistent workspace index is not implemented. Snapshot-scoped IDs from separate compilations cannot simply be joined |
| 3.6 | Completion after a dot | bounded: an explicit compiler-only probe drives completion and signature help for the supported cursor contexts, with scope/member lookup and call-site substitutions (finding 1 below); broader incomplete syntax remains bounded. Snapshot queries must not trigger TypeInfo construction on request threads |

### 4. The diagnostics work this branch left open

These are `errs` tasks rather than LSP tasks, but each changes what an editor can show:

| | task | why the editor cares |
|---|---|---|
| 4.1 | Preserve the `VERIFY-75` reproducer with the replay PR | fixed and regression-tested here. The original base lost the warning; filing a remote issue remains a separate authorized action, not a coding blocker |
| 4.2 | Follow up the fresh TypeInfo capture | 37 distinct messages are classified by source/caller; the array assigned-property, XODB anonymous map and XML cursor final-type checks are retained in `TypeInfoFinalCompositionTest` ([follow-up](errs-audit.md#final-composition-follow-up-2026-09-22)). The historical 70-message survey is not declared complete |
| 4.3 | Audit generic/external-type uses and reporting ownership | the refreshed audit counted 121 no-argument calls, including runtime/JIT paths. Four source-use cases plus generic and serialized-dependency cases preserve the warning. No blanket migration or general claim that used types lose diagnostics is justified |
| 4.4 | Continue the classified failure-path audit | the seven historical broad catches include runtime and display fallbacks. Only reachable, reproduced compiler losses justify fixes in this milestone |

### What the compiler adapter can and cannot do, measured

Groups 2 and the same-document parts of 3 were implemented with the compiler alone. The original
accessor investigation below is retained as rationale; semantic queries now read the immutable
snapshot instead of traversing compiler objects on request threads.

**Structural features.** Folding, selection expansion, workspace symbols and the declaration half
of hover use the AST or copied outline. Highlights use resolved identities from the snapshot.
`AstNode` supplies parent/child relationships and source spans for structural queries.
`NamedTypeExpression.getIdentityConstant()` was already public, so a type name already knew its
class.

**Initial navigation, after two accessors.** Both expose information the compiler already computes and
keeps on the node, where nothing outside the compiler could read it:

| accessor | what it answers | why it has to be there |
|---|---|---|
| `NameExpression.getResolvedTarget()` | what a name refers to - a `PropertyConstant`, a `Register` | decided during validation, kept in a `private transient` field |
| `InvocationExpression.getResolvedMethod()` | which method a call is a call to | the name in a call resolves to nothing by itself: `print` means nothing without knowing what it is called on and with what |

With those, go-to-definition and find-references work within a document for locals, properties,
types and method calls - and references tell `Holder.x` from `Point.x`, which no text search can.

**Findings from the original adapter investigation, with current status:**

1. **Incomplete-source semantics remain bounded.** The original investigation found no AST for
   `console.`. The ninth pass retains structural syntax; the tenth adds an explicit compiler-only
   probe that validates a trailing receiver and complete arguments in their real method scope.
   This probe is separate from normal compilation and now drives XdkAdapter completion/signature
   help. Scope/member lookup, candidate-specific expected types and call-site substitutions have
   consumers and regressions; broader syntax remains bounded. Compiler mode stays Java-only.
2. **Local identity: fixed.** `Register.equals` is unsuitable for source identity, but the existing
   `getOriginalRegister()` connects narrowed shadows to their original register. The adapter now
   compares those objects by identity and reads the declaration register through a public accessor.
   The earlier claim that the compiler retained no such identity was incorrect.
3. **Cross-file ownership now covers a module.** Shared module compilation and unsaved overlays
   provide source spans and identity-based definition/references across member files. Dependency
   artifacts now carry optional detached source indices, allowing definition/type-definition and
   inherited body links across that boundary. References and workspace-wide implementation searches
   still need broader ownership and indexing; artifact replacement does not build changed libraries.
4. **Constructor-parameter properties: fixed.** The compiler does synthesize property declaration
   statements with the parameter's source token. The parameter now retains the corresponding
   identity, so navigation also works when requested at the declaration. Ordinary method parameters
   retain their registers. Lambda parameters and nested/mutable/narrowed lambda captures now retain
   source associations through a context-owned helper. The AST inventory below covers the
   additional anonymous-class and type-parameter bindings.
5. **The same node is reachable by two paths.** A constructor parameter appears under the
   declaration and under the property it becomes, so a walk sees it twice. Harmless once known -
   the snapshot builder visits nodes by identity and deduplicates occurrences by span.

The snapshot builder checks validation state before reading expression types and excludes
unresolved names' placeholder types. Queries need no compiler state. The adapter still retains
the AST per open document for folding and selection; hover and navigation use the copied snapshot.

**Remaining consumers.** Completion and signature help now have the bounded compiler-backed
consumers described below. Local/private-parameter rename now has conflict/edit validation;
workspace-wide changes still require broader ownership and indexing. Call hierarchy, resolved-name tokens and bounded inlay hints now use
copied facts; the current requirements matrix and negative rename probes are in the integration plan.
The dependency host API now provides versioned artifact/source ownership and consumer invalidation.
Configured source modules now rebuild automatically; editor project discovery/wiring and a
persistent workspace index remain separate from the host contract.

### AST changes for embedding and LSP: ownership and placement

L55/L61/L62 add no Java AST fields, methods or clone hooks. Declaration targets are copied from
existing TypeInfo method/property chains into immutable Kotlin facts. Simple delegate-name
bindings come from `CompositionNode.Delegates.getContribution().getDelegatePropertyConstant()`;
that contribution already records the compiler's selected target. The composition node remains
the natural owner of the fact, while copying, navigation and rename proof policy stay in the LSP
adapter. Resource moves replay captured module trees without mutating their ASTs.

L50 adds two passive `ImportStatement` accessors: `getAliasToken()` returns existing written syntax;
`getImportedIdentity()` returns the existing resolver identity, or null before resolution. Neither
performs resolution or creates state. Import syntax and identity belong on that node; lexical alias
ownership, detached copying, property-family inspection and rename/import proofs stay in Kotlin.
There is no added cloning/reset burden. See the [refactoring checkpoint](errs-integration-plan.md#broader-refactoring-checkpoint-l50).

**Binding publication cleanup (2026-09-26):** invocation and cursor fact maps now explicitly
preserve AST-key identity when copied for publication. Equal but distinct nodes remain distinct;
the detached maps are unmodifiable and reject null keys/values. Identity-based map/value equality
is intentional here, because these facts describe particular compiler objects, not structural
lookalikes. Three regression cases cover invocation, function and cursor publication boundaries.

`CursorBinding.CallFacts` groups the immutable candidate, inspection and accepted-argument facts
used together by the compiler and Kotlin copier. The existing nine record components, constructors,
accessors and record-pattern shape remain intact. Updates preserve the distinction between an
uninspected call and an inspected call with no accepted candidates. This is a result-value helper;
it adds no AST field, context retention, cache or clone/reset obligation. Four tests cover grouped
construction, independent updates, inspection state and defensive list copies.

**Child traversal compatibility cleanup (2026-09-26):** `AstNode.childNodes()` adds a plain
`Iterable<AstNode>` view that starts an independent traversal for each iterator. It belongs on
the AST because the existing reflective child-field model defines child order and membership.
It adds no field, cached list, source ownership or clone/reset rule. The view is live and does
not synchronize compiler mutation; LSP readers copy it when they need a stable list.

The existing `children(): ChildIterator` signature, both of that interface's supertypes, and
its one-shot `iterator() == this`, `replaceWith` and removal behavior remain unchanged.
This compatibility matters: enhanced-for compiler passes can replace the node selected by that
same cursor. The dual-interface design originated in `efff0a7cf` (2018-02-02), already on
master; the Kotlin `asSequence()` ambiguity exposed it during modernization. New LSP readers use
`childNodes()`, so they see only the iterable contract. Regression coverage explicitly checks
independent/interleaved traversal, live views versus copied snapshots, scalar/list mutation,
legacy enhanced-for replacement, empty children and parent adoption. All six cases pass with
zero skips; LSP compilation, Kotlin checks and root Spotless also pass.

#### Broader AST placement inventory

**Current boundary review, October 7:** `ast.partial` now contains seven files: the original four
incomplete nodes, `IncompleteLocalDeclaration`, `PartialSyntax` and `ProposedLiteralToken`.
These own incomplete syntax, source spans, traversal and proposal-only tokens. `PartialQueries`
remains the narrow public semantic bridge in the root AST package; `CursorScope`,
`PartialArgument`, `PartialCallResolver` and `PartialConstructionResolver` retain package-private
access to compiler validation/parenting. Moving them mechanically would expose internals or
duplicate type rules. AST1/AST2/AST3/AST5 are complete. AST2 moves candidate-result preparation
from `AstNode` into `PartialCallResolver`, sharing the unchanged fitter through a package-private
final callback overload; 260 distinct regression tests pass in the
[October 7 checkpoint](errs-integration-plan.md#ast2-candidate-result-ownership-2026-10-07).
The [AST4 audit](errs-integration-plan.md#ast4-declaration-provenance-ownership-audit-2026-10-07)
is also complete: retain declaration/resolver associations with their current compiler owners;
their live-query and clone lifetimes differ from final call-fact publication. Complete-program
provenance remains with compiler owners and attempt collectors as appropriate. Detached models,
indexing, edits and IDE policy remain in Kotlin under
`lang/lsp-server`. The [current compatibility contract](errs-integration-plan.md#compatibility-and-migration-contract)
now lists the fourteen-component cursor result; older dated arity descriptions below are historical.

P1–P4 isolates all four branch-added incomplete-syntax nodes in `ast.partial`. The table accounts
for every changed Java file beneath `compiler/ast` relative to merge-base `4a1eae6f7` through P3:
**49 modified existing files and 12 additions**. Several files contain more than one kind of change;
the placement decision covers the whole file while future PRs still separate unrelated hunks.

| Files | Placement and further separation decision |
| --- | --- |
| `partial.IncompleteStatement`, `partial.IncompleteExpression`, `partial.IncompleteDeclarationStatement`, `partial.IncompleteTypeCompositionStatement` | Incomplete syntax, original ranges, child ownership, failure diagnostics and non-emission. Moved. Their own child fields are private; final header lists still clone by fresh construction. |
| `PartialQueries`, `CursorScope`, `PartialArgument`, `PartialCallResolver`, `PartialConstructionResolver` | Stateless partial-query semantics in the ordinary package. Only the semantic boundary is public; helpers retain package access to validation, inference and type representation. AST1 moved scope collection here; AST2 moves candidate-result preparation into `PartialCallResolver`. AST5 extracted shared read-only syntax operations into `partial`. |
| `LambdaBindings`, `AnonymousClassBindings` | Existing extracted provenance helpers for complete and incomplete programs, tied to register/capture allocation. Keep write access package-private. AST3 moved anonymous-property projection into its current owner; AST4 retains the existing lifetimes after auditing generated-method and clone ownership. |
| `AstNode`, `Context`, `StageMgr`, `Statement`, `StatementBlock` | Traversal, validation bookkeeping, attempt-owned collectors and register allocation belong to ordinary compilation. AST1 removed cursor-specific scope collection from `Context`; AST2 removes candidate-result preparation from `AstNode`, retaining its ordinary fitter and synchronous package-private observer. Preserve real compiler phase hooks. |
| `InvocationExpression`, `LambdaExpression`, `NewExpression` | Passive syntax/selected-method access and capture/call publication at the point the compiler establishes the facts. Required hooks remain; no additional query cache. Ordinary constructor preparation is shared by real validation and probes, not duplicated. |
| `MethodDeclarationStatement`, `PropertyDeclarationStatement`, `TypeCompositionStatement` | Declaration tokens, parameter association, collector propagation and source-owned initializer/header staging. These changes require the actual declaration and stage; small passive getters remain appropriate. |
| `Parameter`, `NameResolver`, `NamedTypeExpression` | Parameters and qualified source segments retain actual compiler bindings; `getNameBindings()` is also used by compiler-side visibility checks, not just Kotlin. AST4 retains these owners: a unified collector needs additional phase/probe propagation, publication rules and compatibility plumbing. New lifecycle tests cover deferred/failed resolution, declarations, lazy registers and clones. |
| `ImportStatement`, `TypedefStatement`, `VariableDeclarationStatement` | Passive alias/name/register access. These are natural syntax/semantic observation APIs, with no new query algorithm to extract. |
| `NameExpression`, `AssignmentStatement`, `SequentialAssignExpression` | Passive resolved-name access plus ordinary generic method-value/atomic binary-AST fixes and reporting changes. Keep code generation in its compiler owner; extract those bug fixes as independent PR hunks, not tooling classes. |
| `ValidationScope`, `ForEachStatement`, `ForStatement`, `WhileStatement`, `TryStatement` | Paired context/listener state and guaranteed restoration around real compiler callbacks. These are error-listener correctness changes, not partial-AST features. |
| `AnnotationExpression`, `AnonInnerClass`, `ArrayAccessExpression`, `AsExpression`, `CaseManager`, `CmpChainExpression`, `CmpExpression`, `ElseExpression`, `ElvisExpression`, `Expression`, `ListExpression`, `MapExpression`, `NonBindingExpression`, `NotNullExpression`, `ParenthesizedExpression`, `RelOpExpression`, `ReturnStatement`, `StatementExpression`, `TemplateExpression`, `TernaryExpression`, `TraceExpression`, `TupleExpression`, `TypeExpression`, `UnaryComplementExpression`, `UnaryMinusExpression` | Explicit listeners/probe silence, diagnostic calls and small touched-code style changes. They apply to ordinary compilation and stay in their current classes. Moving wrappers into `partial` would obscure the purpose and add indirection. |

`PartialQueries` remains in `ast` because Java subpackages do not share package access. It needs
ordinary validation on arbitrary expression children, not merely inherited protected access on its
own instance. After AST5 the two-operation semantic bridge keeps that detail out of the partial
nodes. Inspection reuses `replaceChild` for adoption, retains attempt-local contexts and leaves final incomplete-source
diagnostics in the syntax nodes. Explicit scope/formal inputs remove helper-only header getters.
`NewExpression.getArguments()` exposes a defensive list snapshot of existing compiler-owned children;
it does not copy their mutable nodes or promise thread-safe reads during compilation.

The Kotlin adapter already owns detached semantic models, source indices, hierarchy/dispatch and
rename proofs, editor ranges, scheduling and protocol features. None of the audited remaining node
methods is an LSP response builder that can simply be moved there. The [AST1–AST5 plan](errs-integration-plan.md#broader-ast-separation-audit-and-follow-up-plan)
identifies concrete reductions and their acceptance tests; it explicitly rejects wider public
internals or duplicate compiler semantics merely to increase the number of moved files.

**AST5 syntax follow-up:** `partial.PartialSyntax` shares containment, exact cursor matching and
argument/call selection between the parser, incomplete nodes and ordinary compiler helpers.
`ArgumentCursor` is the only slot-selection record. Root-package `PartialArgument` now owns only
trial construction and protected parenting; `PartialQueries` contains only semantic operations.
This adds no node field, cache, clone override or public mutation API. Nine dedicated regressions
cover selection boundaries and source/trial/clone ownership. The AST5 batch passes 37 Java and
221 LSP tests, with zero failures/errors/skips, plus root/lang Spotless. See the
[implementation and validation record](errs-integration-plan.md#shared-partial-syntax-implementation-ast5).

**AST1/AST3 helper follow-ups:** `CursorScope.capture(Context)` now owns variable snapshot
collection for all three partial-query consumers; protected compiler access is unchanged.
`AnonymousClassBindings.propertyOrigins(Component)` now builds the immutable synthetic-property
map. `NewExpression` retains its validated/component/owner guards, so clones cannot expose the
original expression's captures. These moves introduce no fields, caches or clone rules and do not
change editor capabilities. The combined batch passes 4 Java and 196 LSP tests with zero
failures/errors/skips, plus root/lang Spotless. See the
[commit map and receipt](errs-integration-plan.md#scope-and-capture-helper-follow-ups-ast1-and-ast3).

**Constructor/declaration recovery follow-up (2026-09-25):**

| Changed source | Why it belongs here | State / ownership |
|---|---|---|
| `IncompleteStatement.isCall()` and delimiter display (C19) | Bracket sizes are arguments of array construction; the retained opening token distinguishes them from ordinary index expressions. | Existing target/argument children and final token only. No new field, public signature or clone/reset rule. `getLeadingArguments()` stays empty for size slots; initializer-parenthesis slots still include their preceding dimensions. |
| `Parser` dimension lookahead (C19) | Type parsing must count dimensions before `NewExpression` owns their expressions. A cursor must survive that ambiguity and report once. | Existing listener branch is discarded on token restore and merged when consumed/failed. The owning parse retains original cursor tokens. A following supplier is consumed for recovery but is outside the retained prefix proof. |
| `IncompleteDeclarationStatement` (C20) | Preserve written declaration kind/name/range when no valid method or property component can be registered; own the selected type cursor. | Final metadata, including written formal `Parameter` syntax and bounds (L57, extending C28), and ordinary AST child list adoption/cloning. The skipped body contributes only its original range. No component, parameter register, retained Context or lazy cache. AST placement is required for source ownership, structural features and stage traversal. |
| `IncompleteStatement.getArgumentCall()` / package-local `PartialArgument` (C25) | Derive the containing call and selected argument by walking written labels/groups. Trial replacements preserve later arguments and receiver syntax for ordinary compiler fitting. | No new field, cache or clone override. Copies belong to the query; multidimensional array syntax is excluded from ordinary positional-call fitting. AST placement follows real child/parent ownership, not LSP state. |
| `Parser` function/sequence header recovery (C27) | Function returns use `Parameter` children and sequence arguments use their own delimiters; the parser owns finding the written leaf and respecting those boundaries. | Existing explicit-header flag and original leaf node only. No AST field, cached resolver, new context or clone/reset rule. Partial queries preserve ordinary missing-closer diagnostics and do not invent signatures. |
| `Parser.declarationTypePrefix` generic-base selection (C26) | Select a base identifier before its written type arguments, including a cursor inside that identifier. | Reuses the existing owned `NamedTypeExpression` and cursor token. Normal child adoption/cloning suffices; the parser regression verifies independent parameter children and source ancestry. |
| `IncompleteStatement.getCompletionPrefix()` (C24) | Derive the decoded text before the cursor while retaining the entire written token for replacement. | No field or cache; requires normal source adoption. Mid-token syntax and cloned qualifier children remain independently owned. |
| `CursorScope` parameterized/formal queries and `CursorBinding.NamedType.type()` (C24) | Resolve registered formal names and preserve qualifier-substituted candidate types for the host. | Probe syntax, compiler staging, TypeInfo and listeners are call-local. Nothing is stored on ordinary AST nodes; the result lives only in the existing compilation-attempt binding collector. The old two-argument candidate constructor remains; two-component record patterns need migration. |
| `IncompleteTypeCompositionStatement` (C23), plus a protected syntax constructor on `TypeCompositionStatement` | Retain the written category/name/body/range and selected header cursor, including a member-file type root. | Final immutable cursor list; explicit clone constructs fresh cursor/body children and preserves parent/stage. Classes/packages register no component. C28 root-module recovery retains the written qualified name and registers only its namespace/core import, never the unfinished compositions or body. Final formal-parameter children preserve written bounds and prevent shadowed outer bindings; clone independently owns those children (L57). No Context or resolver cache. AST placement owns source, module assembly and stage traversal; only module roots report `isComponentNode()` true. |
| `TypeCompositionStatement` stage traversal (C28) | Honor explicit child deferral when registering/resolving an incomplete root module namespace. | The ordinary path still visits every child. Recovery defers before calling the base implementation, so selected header syntax and body declarations cannot register or resolve accidentally. No added field or cache. |
| `IncompleteStatement.isTypeCompletion()` and `CursorScope.declarationTypes` (C20) | Distinguish a type-only header query and resolve enclosing type candidates without inventing a method scope. | Kind is derived from the real parent; existing NameResolver performs lookup. Existing CursorBinding.NamedType carries copied identities. No new cursor field or host-side type resolver. |
| `Parser` header recovery (C20) | Parser owns missing-header boundaries and distinguishes unqualified type prefixes from values. | Retains an actual name only when written; stops at body/semicolon/enclosing brace/EOF and checks cancellation while skipping the body. Qualified names are extended by C21 below; generic/type-composition headers remain follow-ups. |
| `IncompleteStatement.forDeclarationType` (C21) | Preserve the complete written qualified type, and identify the final identifier for replacement. | Existing target child owns the original unvalidated NamedTypeExpression. Its final token is reused as cursor metadata; ordinary adoption/cloning handles independent ownership. No new fields or cached resolver. |
| `partial.IncompleteStatement.forDeclarationName` / `getDeclarationType` (L64) | Retain an absent property/parameter name after a complete named, wrapped or compound type. Parser grammar identifies the slot; Kotlin chooses a syntax-derived name. | Existing target/token/cursor fields and ordinary independent cloning; no fabricated name or new AST field. The earlier named-type factory, unused, was removed on 2026-12-01. These sites cannot acquire semantic bindings or emit code. |
| `NewExpression.getUnregisteredBody` and the body-cursor validation branch (L64) | The platform anonymous iterator exposed that deferred bodies are not ordinary compiler children, and capture trials discard their cursor identities. | The accessor lends the deferred source body to `partial.PartialSyntax.children`; compiler child ownership is unchanged. Body-cursor validation uses the actual anonymous class and existing enclosing capture context, then returns failure before capture rewriting/construction emission. It uses the existing context field under try/finally, with no new mutable node state. This small bridge belongs beside the compiler's anonymous-class lifecycle; moving it would expose its private state. |
| `partial.ProposedLiteralToken` (L64) | Numeric argument trials need a spelling even though their source insertion span is empty. | An immutable proposal-only token overrides source spelling; it is never installed as a written source token. Ordinary literal conversion and complete argument validation still decide acceptance. |
| `Parser.IncompleteHeader` written type and `CursorScope` bound trials (L64) | Self completion inside `Chain<Ele>` needs the complete written bound, not only the selected leaf. | The parser exception carries the written expression in a final field; the existing retained formal owns an independent invalid-type wrapper. Disposable bound copies test guarded recursion and all other operands. No formal/type identity, mutable AST cache or registered declaration is invented. |
| `Parser` qualified header selection and `CursorScope` lookup (C21) | Parser recognizes flat qualified syntax; the compiler helper resolves the qualifier and visible child identities using NameResolver/TypeInfo. | Stack-local resolvers and cancellation-aware PROBE listeners; no retained Context, NameResolver or host type rules. Existing CursorBinding.NamedType supplies the result. Parameterized/compound/type-composition headers remain separate. |
| `Parser` nested/compound header selection (C22) | Recognize the written leaf inside type grammar and bounded missing angle/group closers. | Moves only the original leaf into the existing cursor target; no AST node changes, stored mode, resolver cache, component or clone rule. The discarded outer type is not claimed valid; normal compilation checks constraints and missing syntax. |
| `PartialConstructionResolver` array filter (C19) | Select the fixed-size constructor by its compiler declaration identity, then reuse normal argument fitting. Specialized TypeInfo method IDs alone do not equal the declaration ID. | Stack-local lookup through existing `ArrayTypeExpression.getSupplyConstructor()` and MethodInfo. No ArrayTypeExpression/NewExpression change or host-side type-rule copy. |
| `NewExpression.prepareConstruction` and its nested `Construction` record | Share normal receiver/type preparation, annotation checks, inner/formal rules and array setup with explicit cursor probes; avoid duplicating language rules in Kotlin. | Package-local helper and stack-owned record. Normal validation uses the same prefix. Ordinary probes mutate trial syntax; anonymous probes prepare the retained source-owned declaration in the partial-analysis attempt. No new AST field. |
| `PartialConstructionResolver` | Constructor fitting and class inference need the live compiler Context and existing argument fitter. | Separate compiler helper, discarded child contexts and cloned arguments. Anonymous class components stay under their source-owned `anon` child; superclass candidates need no generated forwarding constructor. Immutable existing `CursorBinding.Candidate` results; no node caches or callbacks retained. |
| `Statement.validate` overload, `IncompleteExpression` and `IncompleteStatement` | Carry an enclosing required type into constructor inspection while preserving Statement's validation/break bookkeeping. | A synchronous Supplier runs inside the existing context scope. Required type stays on the call stack, never in a field. |
| `IncompleteStatement.getLeadingArguments()` | Array dimensions are real source arguments preceding the initializer's parenthesis. | Read-only view of existing NewExpression argument children; ordinary AST cloning already owns them. Kotlin copies ranges and an integer offset. |
| `PartialSyntax.contains` (AST5; formerly `PartialQueries.isWithin`) | Identify retained cursor syntax before a declaration's disposable constant probe. | Shared read-only query in `ast.partial`; no cached flag or context. |
| `PropertyDeclarationStatement.validateContent` | A property/default initializer's lexical context and synthetic method are compiler-owned. A cursor hole cannot become a constant; probing a discarded clone loses the source-owned facts. | In explicit cursor analysis only, use the existing real initializer field and collectors directly. Failed validation prevents emission. Normal compilation retains its constant probe. No new field or clone-remapping mechanism. |
| `Parser` constructor/declaration/tuple/literal paths | The parser owns delimiter ambiguity, original source ranges and recovery boundaries. | Existing Incomplete nodes and zero-width closing markers. Anonymous bodies remain owned syntax so constructor probes resolve the retained declaration instead of treating it as a following block. No invented operands or declaration names/types. |

This is an additive syntax accessor and internal refactoring, with no new Java public record
components. C16 and C17 have independent semantic responsibilities; shared files must be split by
hunk when extracting PRs. The Kotlin model, parameter highlighting, editor edits and LSP requests
remain under `lang`. Tests cover clone separation, source preservation, non-emission and unchanged
cached normal diagnostics. Shorthand constructor defaults can pass through generated property
initialization and therefore require the same source-owned initializer path.

**Ref/Var annotation follow-up (2026-09-24):** no AST or Java change. The compiler already layers
annotation bodies into the adopting host's nested accessor chains. `CompilerImplementations` reads
those chains under the existing worker/listener boundary, without constructing a property-class
TypeInfo or retaining compiler objects in snapshots. Native storage remains unavailable as a source
body. The output/purity regression now includes annotated and lazy properties.

**Property/accessor follow-up (2026-09-24):** no AST field, accessor, clone rule or Java API change.
The Kotlin implementation copier uses `PropertyInfo`/`PropertyBody` composition, existing
`PropertyStructure.getGetter()`/`getSetter()` and written declaration tokens. It reads ordinary
effective accessor chains and uses the compiler-ordered property bodies for mixin accessors absent
from the host method table. Field/default precedence follows `PropertyInfo`'s existing rule.
No synthetic forwarding method or separate Ref/Var TypeInfo is created. The builder also copies
dependency accessor identities found by inspection, even when no written call registered them in
the consumer constant table. Only immutable IDs and source locations survive worker inspection.

**Configured-graph follow-up (2026-09-24):** no AST field, accessor, clone rule or Java API change.
`CompilerMethodRelations` reads existing `MethodConstant`, `MethodInfo`/`MethodBody` chains and
`ClassStructure` metadata on the worker under the compilation pool with an explicit listener.
These temporary compiler objects never enter published snapshots, artifacts or caches. Source
capture/replay, override-family closure, binding/dispatch comparison and cancellation belong in
Kotlin's `XdkProjectQueries`/`XdkRename` and adapter/server lifecycle. Bodyless parameter identities
are copied from existing signature slots and source tokens in `SemanticModelBuilder`; no register
or retained field is fabricated. Register-backed `super` call provenance remains an explicit gap,
not an accessor added speculatively to the AST.

**Resource rename checkpoint (2026-09-28; backend validated):** implicit package identities are
derived from compiler parent identities and the captured source-directory layout, without invented
AST source spans. Proposed directory moves replay the whole captured membership. Qualified module
renames replace the simple name and preserve the domain. An immutable host-facing rename proposal
also carries the replacement explicit module graph; the host must persist and install it when
accepting the edit. The later native-persistence checkpoint below implements that transaction
through `xtc/rename`; ordinary LSP rename still refuses graph changes for generic clients.
This checkpoint adds no Java API, AST field or clone rule.

**Composition rename checkpoint (2026-09-28; backend validated):** Kotlin worker inspection follows
existing `MethodInfo`/`MethodBody` into, narrowing and delegation links. Detached generated-method
identities include their host, written contracts and receiver properties, so before/after proof
can compare a forwarding route without pretending it is a written declaration. Source mixin and
Ref/Var-annotated property families use existing compiler composition metadata. No AST field,
AST API, optimized-chain generation or forwarding-method generation is added. The existing
`MethodBody.getIntoMethodInfo()` accessor is now public so the Kotlin copier can inspect a mixin
constraint chain on the compiler worker; it adds no state and does not promise a completed chain.
Unsupported routes
and binary contracts remain non-editable; regression fixtures cover mixins, Lazy properties and
delegation through interface and concrete receiver types.
For a mixin `super` register, the copier records the enclosing written method instead of inventing
a fixed runtime callee; the graph proof also compares adopting-host chains. This fact lives only
in worker-owned rename inspection and detached comparison data, with no AST or call-hierarchy edge.

**Public-parameter rename checkpoint (2026-09-28; backend validated):** successful
`NewExpression.validate` records the selected constructor and written argument labels in the
existing attempt-owned `InvocationBinding.Collector`, before argument validation rewrites the
expressions. `Compilation.constructorBindings` publishes immutable identity snapshots for surviving
validated nodes. This hook belongs at constructor selection, where the compiler knows both the
source arguments and the selected constructor. It adds no AST field, accessor or clone rule;
discarded trial nodes do not survive collector publication. Compilation has only its canonical
constructor (#838's review removed the others); record deconstruction patterns must add the
constructor-binding component. Detached
Kotlin parameter-slot facts join public declarations, override slots and named
callers across source modules. Escaped method values and binary contracts still refuse edits.
Primary-constructor property parameters and lambda parameters remain outside this checkpoint.
The combined run passed 76 LSP tests and 10 Java API tests with no failures or skips. Subsequent
shared X109–X118 acceptance passes in both clients; see the native-persistence checkpoint below
and the integration commit map for the distinct validation receipts.

**Rename follow-up (2026-09-23):** no AST field, accessor or clone rule was added. The existing
attempt-owned `InvocationBinding.Argument` now carries a nullable immutable `Label(name, start, end)`
record copied from `LabeledExpression` before argument rewriting. Positional arguments and legacy
constructors have no label. Parameter association uses the selected `MethodConstant` and visible
parameter index; Kotlin derives that index from the existing parameter register and method formal
count. Module import names use the package's existing linked module identity because they bypass
ordinary type-name resolution. Both associations belong in the Kotlin copier, not on source nodes.

`XdkRename` and two temporary compiler attempts implement edit planning and binding comparison on
the serialized worker. Compiler constants used to compare external bindings never enter editor
snapshots or live caches. Request cancellation, immutable text replay, closed-file checks and
versioned edits belong to the adapter/server. The bounded policy excludes public parameters,
lambda/constructor parameters, method-value escapes and member/override/workspace rename.
See [the implementation and compatibility record](errs-integration-plan.md#bounded-rename-lifetime-and-compatibility-2026-09-23).

**Automatic recompilation follow-up (2026-09-23):** no Java embedding or AST changes. Kotlin
`XdkSourceModule`/`XdkProject` own source roots and dependency ordering; XdkAdapter snapshots source
closures, caches detached artifacts and cancels obsolete work. XtcTextDocumentService owns versioned
refresh/publication across source consumers. Cache entries contain immutable source values and
artifacts, never dependency ASTs, compiler pools or compilations. This is host scheduling policy,
so none of it belongs on an AST node or adds cloning responsibilities.

**Dependency host API follow-up (2026-09-23):** no Java embedding, AST or cloning changes were
needed. `Compilation.toDependency()` serializes the successful output and copies existing declaration
locations into an immutable Kotlin index keyed by emitted constant-table positions. Consumer
attempts match identities by compiler equality and read semantic metadata from the linked consumer
pool, never from the detached artifact's unlinked constants. `XdkDependency` retains only bytes,
locations and revisioned keys; fresh compiler objects live within each attempt. The source index
belongs in the host layer because the host owns source/artifact revisions and replacement policy.
The audit records the cross-pool mistake caught while implementing this copier separately from
pre-existing ambient-pool defects.

**Remaining-consumer verification (2026-09-23):** no AST fields, getters or cloning changes were
needed. Kotlin derives caller ownership from method/lambda nodes and parent boundaries, source
usage from assignment/lvalue syntax, and modifiers from validated registers/components. Inferred
declarations retain their existing `VariableTypeExpression` child. The only new Java fact is
`InvocationBinding.Argument.named`, captured before argument rewriting in the existing immutable,
attempt-owned provenance record. It belongs at that boundary because the final invocation no
longer reliably retains written labels. Its three-argument constructor remains; record-pattern
arity changes are documented in the integration plan. Rename label ranges were a separate
fact at that point; the rename follow-up below now adds that model.

**Type-definition/implementation consumer follow-up (2026-09-23):** no AST fields, clone rules or
Java API changes were added. Type-definition links use existing `TypeConstant` identities and
source declarations. `CompilerImplementations.kt` inspects successful source types through
`ensureTypeInfo(errors)` and copies nominal ancestry and method-chain declaration identities,
including generic overrides. The passive snapshot overload remains passive; the explicit reporting
overload runs on the serialized compiler worker. Queries hold only Kotlin IDs/locations and may
run without a constant pool. Property/accessor and synthetic redirect/delegation targets remain
outside this consumer. See the current acceptance evidence in `errs-integration-plan.md`.

This inventory covers the branch's source-binding additions and its changes to reporting inside
`javatools/compiler/ast`. The AST is the compiler's source-positioned, progressively validated
representation. The assembler structures have identities but generally lack source tokens; a
Tree-sitter tree has tokens but cannot know which overload or narrowed register the compiler chose.
A passive link between a source token and that existing compiler decision belongs here. Building an
editor index, copying types, deciding LSP capabilities and answering protocol requests do not.

The module-session and hierarchy pass adds no semantic fields or hooks to AST nodes. Source
membership and cancellation forwarding live in `ModuleInfo`; valid-token cancellation polling lives
in `Lexer`; fatal-report forwarding lives in `Launcher`. Per-source AST traversal, immutable symbol
tables, copied inheritance edges and the reverse subtype index live in Kotlin under `lang/lsp-server`.
Hierarchy extraction reads existing class contributions after successful compilation; it does not
construct TypeInfo or resume validation from an LSP request.

The ninth recovery pass added no AST fields or recovery-expression nodes. It wires Parser's existing
skip helpers into its declaration/statement loops and exposes the resulting source trees through
ModuleInfo and Compilation. This belongs in the compiler parser because it owns tokens, balanced
delimiters and speculative rollback. LSP-specific retention and queries remain in Kotlin.

#### Incomplete statements for explicit partial analysis

The tenth pass adds `IncompleteStatement`, a compiler syntax node created only by
`Parser.forPartialAnalysis`. It represents an unfinished standalone statement at EOF: the written
receiver/callee, dot or opening parenthesis, complete arguments, top-level commas and source end.
It is not an expression and has no fabricated result type. This belongs in the AST because only
the compiler's statement validation supplies the correct lexical and flow-narrowed context.
The embedding API must not reconstruct that scope by matching names or compiling altered text.

Its `validateImpl` validates intact receiver/argument children, reports the original EOF boundary
and returns failure. The normal method-body validation gate prevents emission; its `emit` method
also rejects direct use. Overload selection and expected parameter types remain unavailable;
lambda and unbound arguments are retained without contextual validation. A failed child's
placeholder type is not a semantic answer: consumers require successful TypeFit as well as
validation and an available target/type.

The only mutable fields are ordinary AST child references that validation may replace. Existing
child-field adoption and cloning copy them; the clone regression verifies independent receiver,
callee and argument nodes. No validation Context, callback, scope map or separate semantic cache
is stored, and no clone-reset override is added. No existing AST class gains fields or accessors in
this pass. Kotlin consumer tests exercise the API, but model copying, completion queries and LSP
integration remain subsequent work in the existing LSP module.

The cursor/module follow-up extends this same node to an explicit source position before existing
closing braces or a semicolon. Its additional final `diagnosticCode` is syntax provenance: EOF keeps
`PARSER-02`, while an explicit cursor uses `PARSER-31`. Validation replays that exact boundary error
to prevent emission. The field is immutable and needs no clone handling; no Context or semantic
lookup state is added. The parser owns cursor recognition and resumes after the intact prefix, so
an unclosed call cannot consume the method's closing brace during recovery. Source is never cut
off, rewritten or padded. The later value-context extension is described below.

`ModuleInfo.getSourceTree` accepts an attempt-owned parsing function, passed through its existing
source-tree traversal rather than stored in a node. The embedding API selects one source/cursor;
only its recognized incomplete-boundary diagnostic is deferred for assembly. Other file errors
still prevent semantics. Kotlin copies all module facts into the selected source view, preserving
cross-file symbol identities and the original source positions. The parser cursor is a final
primitive with a named `NO_CURSOR` sentinel, not an Optional field or lazy mutable cache.

The value-context extension adds `IncompleteExpression` as a small AST wrapper around the existing
site marker. The real AssignmentStatement or ReturnStatement remains its parent, so the compiler
owns declaration visibility, shadowing and inference context. The wrapper provides no implicit
type, never claims a successful type fit, validates the intact prefix and then fails. It supplies
no replacement value. This belongs in the AST because moving it to Kotlin would require recreating
those validation rules or compiling changed source. The only field is the ordinary child marker;
the existing child-field cloning mechanism copies its receiver/arguments. There is no stored
Context, callback, inferred-result cache or clone override. No fields are added to assignment,
return or invocation nodes.

Here, cloning ownership means that each copied AST parent gets its own mutable syntax children:
validation of a trial copy must not rewrite children belonging to the original tree. The existing
`AstNode.clone()` mechanism already enforces this for declared child fields. The regression checks
that the new wrapper participates in that mechanism; it does not introduce a new copying policy.
Embedding/LSP consumers use copied immutable semantic facts and do not manage AST clones.

Nested call prefixes retain preceding arguments and named arguments without selecting an overload
using a missing value. The embedding result exposes the innermost site; its traversal follows child
links because the parser has not installed parent links yet. Tests cover assignment/return contexts
in module overlays, a receiver-shadowing comparison with valid ordinary compilation, independently
copied syntax children and unknown-receiver diagnostics. Compound/conditional value prefixes, multiple returns
and arguments after the incomplete argument remain unavailable. These are compiler/consumer
probes. The adapter's internal cursor request API now serializes partial analysis and copying on
the compiler worker, invalidating requests on edit, supersession, cancellation, close and shutdown.
It returns immutable facts without changing normal diagnostics. The subsequent Kotlin-only protocol
slice connects completion/signature requests and checks document/module lifetime before delivering
responses. No further AST or embedding hook was required for that slice.

The typed-prefix/closing-parenthesis follow-up adds one final `Token memberName` reference to
`IncompleteStatement`, a constructor overload and the Optional-returning `getMemberName()`.
It is null when no member token was written; Optional is not stored in the node. The parser owns
recognition in both qualified name chains (`value.si`) and postfix expressions (`getValue().si`).
Keeping the original token here is appropriate: its decoded text and original source span are
syntax that the AST already owns, not inferred semantics or LSP policy. Kotlin copies those facts
to `PartialSemanticModel.MemberPrefix`, filters candidates and creates a token replacement edit.
No additional mutable field, semantic cache, clone override or clone-reset rule is introduced;
the existing clone regression also checks preservation of the written token.

Explicit cursor probes now also inspect calls before an existing closing parenthesis. A selected
member/call can be syntactically complete: only the separate probe bypasses that operation's
validation, validates intact children and prevents emission. Normal compilation is unchanged,
and successfully resolved calls keep their selected-signature facts. Existing embedding overloads
cover both cases. Tests exercise original source preservation, later declarations, module overlays,
flow narrowing, escaped/UTF-16 replacement spans and listener budgets/cancellation without duplicate
diagnostics. The scope/call follow-up below extends those consumers.

The scope/call follow-up reuses the same final token field, renamed `cursorName`, for a bare member
prefix or the final named-argument label. `isNameCompletion()`, `getPendingArgumentName()` and the
named-argument factory describe syntax only. Empty statement completion uses a zero-width token
as an insertion anchor; it supplies no value or type and does not rewrite the source. The parser
creates it only at supported boundaries and prevents duplicate sites inside recovered values.

`IncompleteStatement.validateImpl` sends scope and candidate facts to an attempt-owned
`CursorBinding.Collector`. The syntax node stores no facts, Context or callback. `CursorScope.capture(Context)`
uses existing variable enumeration, assignment checks and branch-aware type lookup while that scope
exists. AST1 moved this collection out of `Context` without widening protected access. The same
package-private helper enumerates type-name candidates and delegates
their meaning to normal contextual lookup, preserving imports, shadowing and access rules.

| Location | Scope/call change | Why it belongs there |
|---|---|---|
| `Context` / `StatementBlock.RootContext` / `CursorScope` | Contexts expose/forward the attempt collector; `CursorScope.capture` copies visible variables and narrowed types through existing context APIs. | Lexical scope and assignment state exist during validation, not in a later AST walk. Scope-query orchestration stays in the package-private helper, with no additional AST semantic cache. |
| `Compiler` / `StageMgr` | Carry a final collector reference through stages; preserve old constructors with a disabled collector. | The compilation attempt owns facts and cleanup. No ambient thread local. |
| `AstNode.catchUpChildren`, method/property/lambda/type declarations, `NewExpression` | Forward the collector through existing nested compilation paths. | Mechanical propagation, with no new fields on those AST nodes. |
| `AstNode` argument-fit helper | Expose tentative matching signatures/mappings to `PartialCallResolver`; existing full-call selection keeps its behavior. | Argument fitting already lives here. The helper reuses its named ordering, conversions and inference, with trial argument clones and a child context. No new clone/reset rule. |
| `PartialCallResolver` | Inspect accessible method/ordinary-constructor candidates and function-valued callees; retain written parameter mappings and fit proposed readable argument variables. | Compiler-side query while Context exists; orchestration is outside AST nodes. Proposed syntax is never installed as source children; trial clones use child contexts and locally collecting speculative listeners. Candidates never masquerade as successful invocations. |
| `Parser` / `IncompleteStatement` constructor syntax | Reuse the call-argument cursor parser and retain an existing `NewExpression` prefix as the target child. | This is source syntax: the type belongs on the existing constructor node, and arguments on the existing incomplete site. No new AST field, semantic cache or clone/reset rule. |
| `Parser` / `IncompleteStatement` argument-prefix syntax; `IncompleteExpression.getSite()` | Associate a direct final bare-name prefix with its owning call. Retain its original final `Token` separately from the pending named label and complete argument children. The wrapper accessor exposes its existing syntax child. | Call ownership and the replacement span are parser facts. The token uses existing token-sharing on clone; receiver/complete arguments retain normal child cloning. No semantic cache, phase-assigned field, extra Context retention or clone-reset hook is added. Qualified/compound/grouped expressions and earlier argument slots retain their existing syntax sites. |
| `InvocationExpression.testFunction` | Preserve argument validity when checking return fit (`fValid &= fit.isFit()`). | The existing full-call validator owns the correctness decision. Successful return fitting must not publish a failed call as validated; no new state or listener suppression. |
| `NameExpression`, `SequentialAssignExpression`, `AssignmentStatement` atomic emission | Reuse a computed property-owner Ref/Var type for lookup and binary ASTs; preserve sequential result types and the outer register's owner type. | These correct existing emission logic. The protected helper reads the established access plan and retains no Context or new state; there are no clone/reset changes or new embedding hooks. |
| `CursorBinding` / embedding `PartialAnalysis` | Immutable scope/candidate records and a collector keyed by site identity; publication filters surviving syntax and clears scratch entries. | Attempt ownership avoids phase-assigned node fields and leaking validation contexts. Previous three-/six-/seven-argument constructors remain; `CursorBinding` has eight record components, including function candidates and compatible argument values. Record patterns must migrate. |
| `ConstantPool.getImplicitImportNames()` | Copy the existing language import-name set without resolving components. | The compiler owns this vocabulary; the LSP must not maintain another built-in type list. |

The Kotlin LSP module copies these records to compiler-free scope/member/candidate values. Expected
types and named parameter highlights are candidate-specific. Missing arguments do not select an
overload, and unresolved method formals remain formal. The final cursor token is still ordinary
syntax; the only mutable node references remain the pre-existing replaceable syntax children.

#### Call facts owned by the compilation attempt

The eleventh pass records selected, instantiated method-call signatures and written argument to
visible parameter mappings. `InvocationExpression.validateMulti` is the authoritative capture
point: named arguments have been ordered, receiver and method type parameters have been resolved,
and successful `finishValidations` establishes that the call fits. The mapping is made before
argument conversion can replace the original expressions. Synthetic defaults get no source span.

The invocation node owns **no new field**. `InvocationBinding` is an immutable Java record and its
collector is scratch space owned by one embedding attempt. This avoids both a phase-assigned AST
cache and a final Lazy/AtomicReference wrapper whose mutable contents would be shared by clones.
No ambient thread local or ErrorListener semantic callback is involved.

| Compiler location | Why the hook belongs there |
|---|---|
| `Compiler`, `StageMgr` | Carry the explicitly supplied collector through stage changes; existing constructors use a no-op collector. These are pipeline owners, not source nodes. |
| `Context`, `StatementBlock.RootContext` | Nested validation contexts delegate to the root's final collector reference. Method compilation installs the enclosing attempt's collector. |
| `MethodDeclarationStatement`, `LambdaExpression` | Forward the stage manager's collector into real body validation and default-parameter contexts. |
| `TypeCompositionStatement` | Supply the same collector to the compiler-generated shorthand constructor context. |
| `AstNode.catchUpChildren`, `NewExpression`, `PropertyDeclarationStatement` | Forward it when deferred children and actual property initializers enter compiler stages. Temporary capture/probe stages may remain unobserved; final compilation records the surviving nodes. |
| `InvocationExpression` | Invalidate any previous entry when validation starts; submit the resolved record only after successful completion. No new node state or clone handling. |
| `EmbeddingSupport` | Filter entries to successfully validated invocations in the surviving source tree, return an immutable map, and clear collector scratch entries, including discarded clones. Existing constructors remain available; record-pattern arity changes. |

The map is still compiler-worker data: keys are AST identities and records refer to constants in
that attempt's pool. Kotlin copies them into `SemanticModel.CallSite` values and retains no compiler
objects. Failed or unvisited calls, function-valued invocations, partial applications and
receiver-to-argument rewrites have no selected-call record.

`PartialSemanticModel` copies incomplete syntax, known receiver/argument types, lexical method
identity and accessible receiver members. This explicit worker operation can build TypeInfo through
its supplied listener; ordinary semantic copying remains passive. Candidate signatures include
receiver substitution. The scope/call extension adds compiler-tested applicability, method-type
inference and named argument mappings through the separate CursorBinding records described above.
`XdkCursorQueries` now presents scope/member completion, candidate-specific signature help and exact
selected-call signatures. Unknown mappings keep labels without parameter highlights. These bounded
features are advertised in compiler mode. Broader incomplete syntax and additional callable forms
remain open; see the current
[capability matrix](../../lang/doc/plans/plan-ide-integration.md).

#### Passive source facts on nodes

| Location | Change and reason for placement | Ownership / limits |
|---|---|---|
| `NameExpression` | `getResolvedTarget()` exposes the existing resolved `Argument`. | No new resolution or cache. A failed/unvisited name can return null. The consumer distinguishes register object identity from constant equality. |
| `InvocationExpression` | `getInvokedExpression()` and `getResolvedMethod()` expose the callee expression and selected overload. | Only invocation validation knows which overload won. A bare method name is insufficient. Call-site substitutions are recorded separately in the attempt-owned collector described above. |
| `VariableDeclarationStatement` | Public access to its existing declaration register. | Connects the written local declaration to its uses without matching names or register numbers. Narrowed shadows use `getOriginalRegister()`. |
| `MethodDeclarationStatement`, `PropertyDeclarationStatement`, `TypeCompositionStatement`, `TypedefStatement` | Small `getNameToken()` accessors for the written declaration. | The node already owns the token; consumers must not reverse-engineer a name span from `toString()` or component names. |
| `Parameter` | Name token and an optional retained resolved target; its setter remains package-private. | Unlike declarations backed by components, ordinary parameters need a link to a register. Constructor parameters can instead denote synthetic properties; class/method formals denote formal constants. Missing links remain unknown. |
| `StatementBlock.RootContext.initNameMap` | Associates ordinary source parameters with the registers the compiler has just allocated. | This is where the register-to-parameter relationship is authoritative. Generated methods without matching source parameters are excluded. |
| `TypeCompositionStatement` | Associates constructor parameters with generated property identities and class type parameters with the properties returned by `addTypeParam`. | Record at synthesis, where both source and generated identity are available. No alternative property creation or inference is introduced. |
| `MethodDeclarationStatement.resolveNames` | Associates source type parameters with the method's formal parameter constants. | Uses the compiler's existing formal-parameter API. Interfaces and methods without bodies still have declarations; body-register allocation alone cannot supply them. |
| `NameResolver` | Remembers each successfully resolved qualified segment, returning a copied list. | This is the only place that knows a prefix succeeded before a later segment failed. Reading the list cannot resume its resolution state machine. |
| `NamedTypeExpression` | `NameBinding(Token, Constant)` and `getNameBindings()` join written segments to that resolved prefix. | Handles a qualified left-hand type recursively; unresolved suffixes have null targets. It avoids the older accessor that can initiate resolution. |

#### Captures: compiler provenance, with helper logic outside nodes

`LambdaBindings` is a separate Java helper owned by `LambdaExpression.LambdaContext`. It records
source parameter tokens and capture-register origins while `StatementBlock` allocates parameters
or replaces implicit Ref/Var captures with dereferenced registers. `LambdaExpression` only exposes
the helper and forwards the binding event. The helper checks the generated method's identity;
a cloned lambda cannot read bindings from the original validation context. No new lambda clone
reset/copy implementation is needed.

Anonymous classes use a different compiler path: a captured variable becomes a synthetic property,
and a method reading it allocates a fresh register. `StatementBlock.RootContext.resolveRegularName`
records that register's origin at the point of allocation. `AnonymousClassBindings` holds the
identity map outside `NewExpression`, alongside the existing captured-name/register map. This
replaces that earlier map field with one capture-analysis result, created at the same phase
boundary. All helper fields are final; there is no additional nullable helper cache and no manual
`if (helper == null) helper = ...` initialization. The result remains phase-assigned because
capture analysis happens after parsing. A final `Lazy.Bound` on the node would be shared by a
shallow clone and bound to the wrong owner; this representation avoids that problem. The temporary
capture-analysis context is discarded before consumers see the final tree. `NewExpression` exposes
these bindings and a copied map from generated capture properties to their existing enclosing
registers. AST3 places that projection in `AnonymousClassBindings`; the node retains the checks
for validation, the anonymous component and the helper's expression owner, so cloning cannot
expose the original's map.
The node's existing capture maps remain compiler implementation data; no second name resolver or
register allocator is added for the editor.

This is a deliberate distinction in lifetime, not a request to move all capture logic into AST
nodes. The small node link is needed to recover provenance after compilation; association tables,
parameter/capture classification and copying belong in helpers. The Kotlin snapshot builder follows
these links by register identity, including nested captures. It owns symbol IDs, type copying,
occurrence deduplication, hover and navigation. Those remain in `lang/lsp-server`; javatools has no
Kotlin dependency and the branch adds no separate semantic library.

#### Reporting changes in the AST package

These changes support any compiler host, not just LSP. They remain at the compiler operations that
know whether a diagnostic is a real validation failure, a rejected candidate, or a cascade.

| Compiler locations | Change and why it belongs there |
|---|---|
| `AstNode`, `Context` | Report through the supplied non-null listener and explicit source/nowhere sites; `AstNode.log` returns void. Reserved-name, `this` and assignment errors no longer invent null-listener behavior. |
| `NameResolver` | A `Reporting` scope binds callbacks to the current operation and releases the listener when resolution returns, including exceptional paths. Source bindings are separate from this listener lifetime. |
| `StageMgr` | Requires and retains the supplied non-null listener instead of silently replacing null. Its existing abort checks at stage boundaries now observe that listener. Cancellation is cooperative; this does not make individual compiler stages preemptible. |
| `ValidationScope`, `ForStatement`, `ForEachStatement`, `WhileStatement`, `TryStatement` | Group each active label-variable context/listener in one immutable value on the validating statement. The previous value is restored in `finally`, and `Statement.validate` restores its common context. These C3 extraction fixes are now also present on `errs`; the historical record alone did not provide exceptional cleanup. |
| `Expression`, `NameExpression`, `NamedTypeExpression`, `ArrayAccessExpression`, `InvocationExpression`, `LambdaExpression`, `NewExpression`, `TypeExpression` | Replace implicit/blackhole reporting with explicit probe silences where a fit or staging attempt is speculative; real validation continues through its caller's listener. `testFitAsType` has no reporting-listener parameter because its result, not a rejected candidate diagnostic, is the answer. |
| `AnnotationExpression`, `AnonInnerClass`, `AsExpression`, `AssignmentStatement`, `CaseManager`, `CmpChainExpression`, `CmpExpression`, `ElseExpression`, `ElvisExpression`, `ListExpression`, `MapExpression`, `NonBindingExpression`, `NotNullExpression`, `ParenthesizedExpression`, `RelOpExpression`, `ReturnStatement`, `SequentialAssignExpression`, `StatementExpression`, `TemplateExpression`, `TernaryExpression`, `TraceExpression`, `TupleExpression`, `UnaryComplementExpression`, `UnaryMinusExpression` | Update callers to the explicit reporting/probe contract. These are compiler fit, conversion and validation operations; moving them into the adapter would change compiler behavior according to the host. |
| `ForEachStatement`, `StatementBlock`, `TypeCompositionStatement`, `MethodDeclarationStatement`, `Parameter` | Update source-site reporting and explicit listeners in loop generation, body validation, declaration synthesis and parameter diagnostics, alongside the separately listed source-binding hooks. |

The inventory does not imply that every no-argument TypeInfo read should become a reporting read.
The [TypeInfo audit](errs-audit.md#fresh-typeinfo-capture-2026-09-22) classifies the observed callers.
No LSP request is allowed to continue validation or build TypeInfo. Ordinary snapshot extraction
copies existing facts; explicit partial member inspection runs separately on the compiler worker
with a reporting listener before copying. Partial validation can leave gaps, and unsupported
or unresolved names must remain unknown.

Verification belongs with these boundaries: resolved/unresolved qualified segments; constructor,
class and method parameters; overloads and aliases; nested generic types; narrowed, nested and
mutable captures; cloned-node isolation; immutable snapshot queries without an ambient pool; and
packaged-server queries after edits and close/reopen. Each extracted compiler slice must run its
own applicable tests before the consumer slice is introduced.

The [local extraction record](errs-integration-plan.md#fourth-local-extraction-batch-c3-2026-09-24)
now includes I3's required compiler consumer, C1's listener contract, C2's explicit propagation
and C3's scoped lifetimes, each validated against its own base/prerequisites. C1 changes the `AstNode.log` return type; C2
removes its silent null handling and names probe/cascade/discard choices throughout the compiler.
These changes belong to compiler validation and fit decisions and add no persistent AST state.
C3's scoped ownership is recorded in the fourth extraction batch; its added fixes and regressions
are now also on `errs`, as recorded in the synchronization pass. File/pool ambient ownership
remains assigned to C4 for extraction. The AST inventory describes the integrated state; it is not
a set of changes to import wholesale into an early slice.

### What this is not

Not a plan for the runtime-side listener, and not a plan for the `Container` work. Those are in
"Gap to full parity" and nothing in the language server needs them.

## Open questions

- ~~Should `log()` keep returning `boolean`?~~ **Answered: no, and it should not return anything
  else either.** It is `void`; `isAbortDesired()` is asked separately. The old `boolean` meant
  *abort*, which conflated recording with control flow and left a listener that only wants to
  watch with no correct value to return. Exactly three call sites on master read it —
  `Lexer.java:2507`, `Parser.java:5580`, `Token.java:328` — all of them asking "is the error list
  full?", which is now its own question.

  Returning `this` for fluent chaining was considered and rejected: nowhere in
  `javatools/src/main/java` are two diagnostics reported in a row to the same listener, so
  chaining has no customer, and re-introducing a value on `log` re-opens the ambiguity that
  removing one closed.
Thread safety is answered above: per-request listeners, immutable value types, and no explicit
synchronization.

## Appendix: what this work found and did not fix

Things turned up along the way that are real, are not this branch's to fix, and would otherwise be
forgotten. Each is written with what was measured, so the next person does not have to re-derive
it.

### The ambient constant pool *(explicit scopes retained after I2 review)*

**Review correction, 2026-10-08:** the owner-fallback proposal described in earlier versions of
this document was withdrawn in [PR #678](https://github.com/xtclang/xvm/pull/678). Gene correctly
identified the compiler contract: operations that depend on the current pool enter a
`ConstantPool.withPool(pool)` scope. Compiler result inspection is also such an operation. A host
worker binds its own context, restores the caller's context on exit, and copies facts before
exposing them to concurrent request threads.

The original MethodBody failure was observed while formatting an assertion outside that scope.
It demonstrated an unscoped inspection failure, not a requirement to change eighteen readers or
make the owning pool an implicit fallback. The later broad audit was preventative, not eighteen
independently reproduced compiler-adapter failures. The recorded module-output comparison tested
ordinary build compatibility of the old proposal; it did not establish that the proposal was
necessary.

`currentOr`, `poolInUse` and their consumers are removed. Following the October 9 review response,
I2 is documentation-only; the added `ConstantPoolAmbientTest` and `MethodBodyAmbientPoolTest`
classes were removed from the PR and the integrated branch. The adapter retains scoped semantic
extraction and detached snapshots;
`CompilerPoolScopeTest` tests its entry and exit behavior with absent and unrelated caller pools.
This does not change compiler concurrency or diagnostic-listener ownership.

The earlier `FileStructure.getErrorListener()` null-pool fix was already on master in
`5effa757d` (#548, 2026-08-31). Its provenance and the later removal of ambient listener lookup are
separate from this decision; see the
[source/history breakdown](errs-error-listeners.md#ambient-constant-pools-pre-existing-defects-versus-branch-changes).

### Propagating a listener to the TypeInfo builders

`ensureTypeInfo()` - the form that takes no listener - is called at **124 sites**, and since the
ambient lookup was deleted each one visibly says `silent(CASCADE)`: "I am deliberately not
reporting". They divide:

| | sites | what a listener would mean |
|---|---|---|
| runtime and JIT | 69 | nothing - there is no compilation |
| compile-time | 55 | a real diagnostic |
| …whose own method already takes a listener | 2 | done - see below |
| …whose method does not | 53 | a decision per site, and its callers too |

The rest cluster - `RelOpExpression`, `TypeConstant`, `ArrayAccessExpression` - so a single file is
a contained change. This is no longer a transitive closure; it is a backlog.

Later: a [fresh recount](errs-audit.md#compilerembedding-follow-up-2026-09-22) finds 121
no-argument calls by directory, not by call graph; the 124- and 53-site figures here are not a
current migration list. Item 4.3 in the
[open diagnostics work](#4-the-diagnostics-work-this-branch-left-open) tracks the caller audit.

**The two that were one hop away are done, and they are the warning for the rest.** They wanted
*opposite* treatment:

- `StatementBlock.resolveReservedName` is resolving `super`. If the TypeInfo for the context type
  cannot be built, that is the caller's business, so it reports to the `errs` it was given.
- `RelOpExpression`'s site is inside `testFit`, which is the speculative question - the return
  value is the answer and a diagnostic would be noise. It now says `silent(PROBE)` rather than
  using the no-arg form, whose javadoc says it is for the runtime and whose silence is a cascade.

A sweep would have made both report and one would have been wrong. Whoever takes the remaining
sites should expect to read each one.

### A TypeInfo that could not describe itself *(fixed)*

Recorded here first as "`ensureTypeInfo` throws on a later call", which was wrong - a misreading
of a stack trace. `ensureTypeInfo` is fine; what threw was `TypeInfo.toString()`, called by AssertJ
while formatting an assertion failure. The failure it was formatting got lost behind the
NullPointerException it raised.

The cause was `MethodBody.pool()`, which was
`return ConstantPool.getCurrentPool()` - the ambient thread-local again, null on any thread that
has never had a pool pushed. It is reached from `isOp()` and from `toString()`, so printing a
MethodBody threw out of the code meant to describe it, and an assertion failure mentioning one
could not report itself. Exactly the fault `FileStructure.getErrorListener()` had, from the same
thread-local. The owner fallback first added for it was withdrawn in the I2 review (see
[the ambient constant pool](#the-ambient-constant-pool-explicit-scopes-retained-after-i2-review)):
`MethodBody.pool()` still reads the ambient pool, so inspection, including formatting an assertion,
belongs inside a `ConstantPool.withPool` scope.

**What that probe established about caching:**

- `ensureTypeInfo` on such a type *rebuilds* rather than replaying, and deliberately: a build that
  reports a serious error does not cache its TypeInfo, which `TypeConstant` says in as many words -
  `if (errs.hasSeriousErrors()) { // we need to return what we've got, but don't cache it`. So for
  an error the recording and the cached path are mutually exclusive by construction, and the later
  caller hears the diagnostics from a fresh build instead. That rule is on master too, unchanged.

  A **warning** is the case where they do meet, because only a *serious* error prevents caching. A
  warning-only build caches its TypeInfo and keeps its recording, so the next caller takes the
  cached path and is told what the first caller was told. That is the whole reason the memoized
  diagnostics exist, it is the only condition under which they can fire, and it is now covered -
  measured firing as `REPLAYED VERIFY-75 ... (cached path, not rebuilt)`. I had concluded the memo
  was dead code on the strength of error cases alone and was about to delete it.

The original note also proposed auditing the remaining ambient reads. That audit became
`610873fb6`; its guard and the corrected provenance are described above. The old count of
"19 call sites left" is not a current backlog.

### A warning master never shows you *(fix here; file against master)*

**This one should be an issue.** On `origin/master`, this compiles and reports *nothing at all*:

```
module M {
    class Base    { @Atomic Int x = 1; }
    class Derived extends Base { @Atomic @Override Int x = 2; }
}
```

The compiler does detect it - `VERIFY-75: The annotation "Atomic" on property "x" on "M:Derived"
duplicates an annotation that is already present from the base property; the annotation on the
derived property is ignored` - and then loses it. The author is never told, and their annotation
is silently dropped.

Reproduced, attributed and fixed:

| | master | this branch |
|---|---|---|
| what the compilation reports | **0 diagnostics** | 1 - `WARNING VERIFY-75` |

Instrumenting master's park prints `### PARK SWALLOWED WARNING VERIFY-75` at the moment it goes.
The cause is `Compiler.generateInitialFileStructure`, which set the file structure's listener to
`BLACKHOLE` for the duration of a compilation; a diagnostic raised while a TypeInfo was assembled
reached that listener rather than the caller's. Deleting the ambient lookup removed the park and
with it the loss, so the fix is already here - but the **bug is master's** and wants an issue of
its own, because it is user-visible, silent, and has nothing to do with error listeners as far as
anyone reading the symptom would be able to tell.

It is a warning, not an error: the duplicate is redundant, the base already carries the
annotation, and the code compiles and runs correctly. Nothing crashes. What is wrong is only that
you are not told.

`TypeInfoDiagnosticsTest` covers it, and covers the replay below.

### The same diagnostic, twice *(filtered, not fixed)*

A consequence of the replay, found while writing the manual test plan for the language server.
The VERIFY-75 above reaches a raw listener **twice** in one compilation:

```
heard VERIFY-75  <- AstNode.ensureTypeInfo -> BranchedErrorListener.merge
                    (TypeCompositionStatement.validateContent, the type being laid out)
heard VERIFY-75  <- TypeConstant.replayDiagnostics
                    (PropertyDeclarationStatement.generateCode, a later stage asking again)
```

Neither is wrong on its own. The first is the warning being produced; the second is the memo
doing exactly what it is for - answering a later `ensureTypeInfo` with what the build found,
instead of silently losing it. But a caller that keeps everything it hears shows the author two
identical warnings.

Nothing in the compiler noticed, because everything in the compiler collects into `ErrorList`,
which filters by `ErrorInfo.genUID()` - including source identity, full span, severity, code and parameters - and so has always
collapsed repeats like this one. It is only visible to a *new* kind of caller: an embedding that
collects into its own structure. The language server was exactly that, and the fix was to stop
being it - `XdkAdapter` collects into an `ErrorList` like everyone else, and gets the compiler's
own idea of what counts as the same diagnostic along with the hundred-error budget.

So this is filtered rather than fixed, and worth writing down for the next embedder:

- **A raw `ErrorListener` lambda will hear duplicates.** `collecting(...)` deduplicates nothing,
  by design - it is the unopinionated one.
- The deduplication rule lives in `ErrorList.log`, not in the listener interface, so it is opt-in
  by choice of collector.
- Whether the *compiler* should report a memoized diagnostic to a stage that has already heard it
  is a real question, and not one to answer from the language server. Answering it means knowing
  which stages share a listener, which is the ownership question this branch only half settles.

`XdkAdapterTest.a warning heard twice is shown once` is the guard.

### The parked diagnostics nobody has read

The same park swallowed about sixty ERROR-severity diagnostics during a *successful* XDK build -
`VERIFY-70` x30, `VERIFY-67` x24, `COMPILER-140` x4, `COMPILER-38` x3. All twenty distinct
messages sit on anonymous inner classes and unbound generics, one naming
`Future<PendingTypeParameter>`, which is the signature of a TypeInfo built on half-finished
structures.

I assumed these were all artifacts. **`VERIFY-75` above is the reason not to.** It was lost by the
same mechanism, it looked like more of the same, and it turned out to be signal - it only surfaced
because a specific source shape was constructed to provoke it. "Probably noise" was an assumption,
not a finding.

These differ from `VERIFY-75` in a way that matters: they are ERRORs. If any is genuine then the
XDK built successfully while the compiler was suppressing errors that should have failed it. That
is a different order of problem from a missing warning, and **it is a type-system question that
deserves an owner.** They are recoverable now rather than destroyed, so the triage is possible
where before it was not.

#### A first pass at the triage

With the park gone, these now reach the explicit `silent(CASCADE)` in `ensureTypeInfo()` instead,
so they can be captured there. Over an XDK build that is **70 distinct** ERROR-severity messages,
dominated by `VERIFY-70`. Three were followed to their source, chosen to be different shapes:

| | what it is | why the `@Override` has no super |
|---|---|---|
| `maps.ListMapIndex.clear()` | `mixin ListMapIndex into ListMap` | `ListMap` declares `clear()`; the super exists only once the mixin is layered onto its `into` target |
| `Interval.adjoins(…)` | `mixin Interval into Range` | the same |
| `json:ObjectInputStream.PeekAhead.openObject(…)` | `annotation PeekAhead` | the same |

So the dominant shape is a TypeInfo built for a mixin or annotation **in isolation**, where by
construction the members it overrides are not yet present. The `VERIFY-67`s are on
`…Object:1.element…`, anonymous inner classes with unbound type parameters, and the `COMPILER-38`
names `Future<PendingTypeParameter>`, an internal placeholder. All consistent with building a type
that is not yet in its final composition - which is what a cascade suppression is *for*.

On this evidence the cascade silence is doing its job and the park was the over-broad one: it
silenced everything for the whole compilation, which is how it caught a real warning as well.

**Three of seventy is a sample, not a survey.** It is recorded so the next person starts from a
hypothesis rather than from nothing, not so they can skip the other sixty-seven.

### Printed failures and empty catches

`doc/errs/errs-audit.md` has the full count: 56 places that print a failure instead of reporting it,
and 35 `catch` blocks with empty bodies. Deliberately not swept - each needs a judgment about
whether the failure is real and where it should go, and those judgments belong to whoever owns
the code. The prior-art branch found real bugs in this category, not just untidiness.

### Smaller things

- `EmbeddingSupport` is a singleton that takes its configuration once, so two tests cannot
  configure it differently in one JVM. Awkward for testing; not wrong for its purpose.
- The language server's cancellation is coarse. `ErrorListener.cancellable` drives
  `isAbortDesired()` from "a newer edit exists for this document", and the compiler asks at about
  twenty points - but those points are between stages, not inside them, so a compilation is
  abandoned at the next boundary rather than promptly. Good enough while compilations take tens
  of milliseconds; the thing to watch is `waited` in the adapter's log.
- Completion on incomplete source is bounded: an explicit compiler-only probe supplies completion
  and signature help for the supported cursor contexts (see
  [the measured adapter findings](#what-the-compiler-adapter-can-and-cannot-do-measured)).
  Same-document definition and references now use retained compiler identities; the earlier
  statement that the AST cannot expose them was superseded by the public accessors and source
  associations described above.

### AST placement additions after L18

| Change | Placement and ownership |
|---|---|
| `InvocationExpression.validateMulti` | Record successful function and `super` calls where validation knows the function type, original arguments and selected super chain. Uses the existing attempt-owned `InvocationBinding.Collector`; no new AST fields or clone bookkeeping. |
| `InvocationBinding.FunctionCall` and `Facts` | Immutable records outside the AST. Method and function maps are separate so an unknown runtime target cannot be mistaken for a selected method. Finishing releases both scratch maps and filters discarded clones. |
| `EmbeddingSupport.Compilation` / `PartialAnalysis` | Add immutable `functionBindings()` maps. Old constructors and method-only `callBindings()` remain; record component/pattern compatibility requires the existing unreleased-API policy. |
| `MethodInfo.getSuperMethod` | Compiler composition metadata belongs in MethodInfo. It shares the compiler's super selection and excludes field/native/delegating/into bodies; Kotlin never duplicates the dispatch algorithm. |
| `Parser.parsePostfixExpression` | Retain the existing `IncompleteExpression` inside enclosing operators and conditionals. Following call arguments stay real syntax children. The hole never supplies a type or reaches emission. No new incomplete-node state. |
| `Parser.expectPartialClose`, call/statement endings and EOF containers | Retain existing grouping/index/call syntax only around the selected cursor hole at a statement or outer delimiter. Missing ends use zero-width positions in the unchanged source. This is parser recovery, not new AST semantics: existing child adoption/cloning and failed validation prevent emission. No AST class or collector changes are needed. |
| `NameExpression` generic binding | A compiler correctness fix in existing name validation/emission, not LSP state. Remove bound hidden parameters from the exposed function type and emit a `BindFunctionAST` for the same arguments as FBind. The existing AST result field is reused. |
| `PropertyInfo.layerOn` / Kotlin `XdkAst` | The compiler warning names the contributed declaration; Kotlin maps its structure/identity to the existing declaration token. This does not add source positions to runtime structures or retain another compiler graph. |

### L62 client persistence and remaining rename identities (2026-09-28)

X109–X118 move the parameter/composition/resource acceptance fixtures into shared data for both
editor drivers, including closed consumers and Undo/Redo. Native Rename uses `xtc/rename` to carry
an expected graph, replacement graph and versioned edit; each host persists its settings with
the source transaction. No AST state, accessor or Java compiler pipeline change was needed.

At that checkpoint, primary-constructor properties, lambda parameters and escaped method
values were refused. The subsequent batch below enables them using existing compiler facts;
the [rename boundary audit](errs-integration-plan.md#rename-boundary-audit) records current limits. Explicit graph scope is different: unknown consumers are omitted, not
automatically rejected. The host must include every intended consumer. New regression and editor
fixtures pass: all ten new editor scenarios have selected receipts in both clients, 54 LSP tests
and four IntelliJ settings tests pass. The catalog now has 123 cases; its preceding 113-case full
checkpoint remains historical, not a new full run. VS Code edited-file moves require its normal
refactoring auto-save policy; disabling that policy is explicitly refused because unsaved
resource Undo is not reliable. See the [validation and extraction map](errs-integration-plan.md#shared-rename-and-native-settings-validation).


### Primary-constructor rename association (implementation checkpoint)

The remaining-rename batch reads existing compiler facts in Kotlin: `Parameter.getResolvedTarget`
links a written class-header parameter to its property; `MethodStructure.isSynthetic` and
`isShorthandConstructor` identify the generated constructor whose parameter initializes that
property. These flags survive dependency serialization. Named constructor labels use the property
identity, and written header properties join dispatch proof. A detached primary-constructor key
records its owner for before/after call selection checks without inventing a source declaration.
No Java API, AST field, compiler hook or clone rule is added. Explicit constructors keep their
own written parameter slots. The combined backend run and shared X119 pass in both editors.

### Lambda, method-value and external-consumer rename facts

Lambda parameter renames use their original source/register identity and existing capture
normalization. They remain local source contracts even when the lambda is returned or passed.
The former method-value refusal was too conservative: `InvocationExpression.testFunction`
rejects named arguments on function values with `COMPILER-141`. Parameter renames still prove
all direct labels, method references, bindings and dispatch before returning an edit. No new
callable-flow AST state is necessary for this operation. Unsupported generated/union/native
composition routes retain their refusals.

The existing sourceModules graph is also the external-consumer manifest: absolute roots outside
workspace folders participate in the same proof. Project proposals now publish an immutable
scope receipt (configured/discovered boundary, modules, source URIs and revision). Missing
registered sources or changed input snapshots refuse a proposal; unregistered consumers remain
unknown. No Java API/AST modification or clone-ownership change is introduced by these five
checkpoints. Shared editor cases X119–X121 and the batch regressions are recorded in the
[integration plan](errs-integration-plan.md#remaining-rename-implementation-batch-2026-09-28).

The rename batch passes 94 LSP tests, six IntelliJ settings tests and five pure VS Code settings
tests, all without failures or skips. Selected native X57/X118–X121 and CFG1–CFG3 now pass in both
editors; IntelliJ also passes START and its IDE-error gate. The integration plan records the
initial failures, corrections, exact receipts and commit map. Native multi-root/settings-race
acceptance and exhaustive unsupported-dispatch fixtures remained follow-ups at that checkpoint.
The later P1–P4 checkpoint implements the bounded `ast.partial` move described above.

The L63 follow-up adds an explicit declaration-only embedding query, with single-Source and
ModuleInfo entry points. It shares normal compiler linkage/name resolution and stops before
body validation/emission. Only a successfully resolved fresh attempt exposes queryable TypeInfo;
failed normal compilation is never resumed for member generation. This adds no AST state.

### L83 initializer ownership (2026-09-30)

`PropertyDeclarationStatement` now passes an attempt-local invocation collector to its existing
speculative initializer compilation. Only successful constant folding copies `InitializerBinding`
facts before disposal. They contain immutable source spans/names, compiler constants/types and
call provenance; no clone nodes, tokens, contexts or registers escape. Nonconstant and function-valued
initializers continue to validate the source-owned method normally. No AST fields were added.

The hook belongs in this AST node because it owns the fold-versus-method decision and temporary
method lifetime. `InitializerBinding` is in `org.xvm.compiler`, alongside `InvocationBinding`:
these are successful full-compilation facts, not partial syntax. The existing attempt collector
publishes them only for surviving source properties and clears its scratch maps. The new
`Compilation.initializerBindings()` accessor retains all older construction overloads; record-pattern
consumers must add the eighth component under the existing unreleased-API migration policy. LSP model
conversion remains in Kotlin under `lang`; constants must still be copied on the compiler worker.

Backend identity/navigation/rename/token regressions and shared X142 pass in both editors,
including native rename and Undo. The follow-up receipt records failed runs and corrections.


### L64 compiler-backed completion continuation (2026-10-01)

The preceding missing-name slice is `fb0925569`. The next continuation adds wrapped/compound
name syntax, eleven contextual templates, compiler-validated scalar/collection proposals,
qualified enclosing instances in argument slots and wrapped/self-referential written bounds.
`CursorBinding` and `CallFacts` add immutable `argumentExpressions`, separate from literals;
existing constructors remain available, but record-pattern clients must add this component.
The compatibility test covers that migration and updates preserve all independent facts.

The unchanged CircularBuffer class from platform `b8be627` is checked in as a standalone test
module, with provenance. Tests compile it, request completion inside its anonymous iterator,
complete an array dimension and inspect its real formatter signature. They need no sibling
checkout, credentials or platform services. See the integration plan for validation and the
explicit remaining L64 boundaries; this does not imply arbitrary damaged-source recovery.


L64 closure adds `partial.IncompleteLocalDeclaration`: final cursor/initializer children retain an
unnamed inferred local without a register, fabricated name or semantic type. Independent cloning
re-adopts both children; validation and emission cannot complete the declaration. This belongs
in `partial`, while literal/construction naming policy stays in Kotlin. The compiler's existing
partial-query helpers own disposable enclosing-instance and lambda validation because those
operations require package-level Context/inference access. `CursorBinding` adds immutable
ordinary-expression and argument-template lists with previous constructors preserved; record
patterns migrate. No new mutable fields are added to ordinary AST nodes.


The L64 broad gate also checks primary-constructor default publication. The written parameter and
its generated property getter can reference the same incomplete cursor. EmbeddingSupport now
publishes each surviving cursor identity once; it does not choose a different validation scope or
add AST fields. The existing binding remains keyed by that identity. Backend and shared X87
regressions check completion without emission or cached-compilation mutation.

October 2 L63 proof update: returned-expression extraction and adjacent single-use returned-local
inline use the existing Java parser/AST read APIs and detached semantic graph. No new AST fields
or public compiler accessors were needed. Exact source relocations are tracked by the Kotlin edit
plan, and compiler facts verify preserved bindings/dispatch after recompilation. The adversarial
same-spelling/different-parameter relocation is rejected. The focused extraction/inline/proof
batch passed 31 tests without skips; shared X156/X157 editor execution remains pending.

October 2 continuation: L62 conditional/bodyless rename proofs, L63 complete returned-expression
extraction and adjacent typed single-use returned-local inline, and L66 resolved import links plus
lexical alias linked editing are implemented. Focused backend receipts are in the integration
plan. L67 fixes dropped lambda signatures when joining detached graph views and adds replacement
lifecycle regressions, including a fix for lost binary source URIs in unopened workspace navigation.
All 20 L67 backend tests passed; the selected X155–X158 editor receipt follows below. These additions
do not close the broader L62/L63/L66/L67 task families.

October 2 validation receipt: the combined continuation passes 204 LSP tests, zero failures/errors/
skips, plus LSP/IntelliJ formatting checks. X155–X158 pass in VS Code `run-Um9auo` and IntelliJ
`run-13592235693442712133` (START also passes, zero IDE errors). These selected receipts supersede
the pending editor notes above; broader feature and release gates remain open in the integration
plan. No Java AST changes were introduced by this continuation.

The subsequent L62 boundary audit (`30fa27215`) adds eight compiler regressions and shared
X159/X160 for conditional members without host contracts and nested generic delegates across
closed source consumers. The existing compiler proof already handles these cases; no new AST or
embedding API is required. All 78 audit tests pass without failures/errors/skips, and X159/X160
pass in both editors. The first IntelliJ attempt was blocked by macOS permission dialogs and is
retained as a failed receipt. The integration plan now separates the remaining implementation
work: cross-package qualification rewrites, explicit graph relocation, and richer static identities
for union/generated/cyclic callable routes.


October 2 L62 type relocation follow-up: same-name class files can now move between compiler-proven
packages in one module. Detached compiler name/namespace facts drive import and qualification
edits, including closed consumers and old-package sibling references. Companion sources/resources
follow the move. Prefix changes have a narrow proof allowance; retained bindings, calls, import
targets and dispatch must remain equivalent. No Java AST or embedding API changes were needed.
The final 118-test backend gate passes (17 suites, zero failures/errors/skips), including the
organize-import regression corrected by `2ad97134f`; X161 Move/Undo/Redo passes in VS Code `run-KieFUI` and IntelliJ
`run-15583928886685829346` (including START, no IDE errors). The following graph-relocation checkpoint extends this scope. Interacting batch qualifications
and richer union/generated/cyclic callable identities remain open; see `errs-integration-plan.md` for limits.

October 2 L62 graph relocation follow-up: `xtc/renameFiles` carries complete move operations and
source/resource graph before/after values. Both editor integrations persist the replacement using
the existing guarded Undo/Redo transaction. Module-root moves preserve companion trees and pin
default resource paths left behind; custom roots retain order and `[]` semantics. Proposed-path
resource lookup and detached embedded-value hashes reject changed fallback contents, including
consumers without source-dependency edges. The parser's lowered string/byte includes are covered.
Shared X162/X163 cover these paths; selected validation and remaining refusals are recorded in
[the relocation receipt](errs-integration-plan.md#l62-explicit-source-graph-relocation-2026-10-02).
No Java AST/embedding change is added. Broader L62 and the VS Code non-veto/Explorer limits remain.
The gate passes 80 backend and 15 IntelliJ unit tests, with zero failures/errors/skips, plus selected
X118/X161/X162/X163 in both editors. IntelliJ's UP19 descendant-connection repair also verifies
post-Redo unsaved typing and diagnostic recovery; its fix and removal gate are documented separately.


October 3 L62 callable continuation: existing `NameExpression` receiver and selected-method APIs
now supply per-site detached union/cyclic dispatch facts in Kotlin. Method constants alone can
name only one written contract and therefore cannot preserve a union target set. Proof retains
receiver identities, ordered contracts/delegate properties and finite recursive back edges;
untranslatable facts refuse the edit. No Java AST field or public embedding API was added.
Generated shorthand/implicit virtual constructors stay construction contracts; runtime-only
implementation lookup remains conservative. X164/X165 share closed-consumer rename and Undo
across both drivers, alongside existing X119/X120/X121 regression coverage. The final gate passes
202 backend tests (zero failures/errors/skips), both driver compilations and formatting checks. All
five selected cases pass in VS Code `run-VqFiDW` and IntelliJ `run-12344641320847299097` (START
also passes; no IDE failures or internal-error log markers). See the October 3 integration-plan
section for commit dependencies and remaining generic/generated-route boundaries. L62 remains open.


October 3 L62 substituted-receiver continuation: detached callable facts now retain ordered
generic arguments, source formals, annotation identities and supported annotation values. Nested
union delegation preserves each branch's receiver/contract/property route and typed cycle anchors.
The adapter uses existing compiler APIs; no Java AST state or embedding API is added. Validation
corrected identity lookup for concrete nested substitutions, access handling on relational delegate
receivers and cycles closing on a union. Large fixtures use multiline Kotlin raw strings with
line-aware caret/edit helpers.

The combined gate passes 228 backend tests across 21 suites with zero failures/errors/skips; both
drivers compile and formatting checks pass. X164–X168 pass in VS Code `run-oSVuMJ`. IntelliJ's
first selected attempt stalled in the test Driver's focus call while Rename was open; compiler
preparation had already finished and the worker was idle. The test-only modal dispatch repair and
its acceptance are tracked under UP20 in `errs-upstream-issues.md`. Repaired IntelliJ
`run-907034856191389577` passes START and X164–X168; `run-7549109475022481665` passes
the dedicated focus/replay guard test. JUnit confirms two passing tests without failures/errors/skips;
IDE/server logs contain no internal-error markers. The integration plan maps the local checkpoints,
required proof correction and separately extractable harness repair.

L62 stays partial: unsupported annotation constants/type shapes, whole-relational annotations,
wider escaped/generated transformations and broader relocation remain open. Binary contracts
remain read-only; unconfigured consumers remain unknown.


October 3 L62 combined-relocation continuation: compiler mode can rename a type while moving it
between proven namespaces in one module, relocate and rename explicit module roots with their
dependency/resource settings, and plan interacting type moves against one final graph. Explicit
import aliases keep their names; imported targets, bare uses, constructors and closed consumers
follow the renamed identity. Inline collisions refuse before compilation. Shared X169–X172 and
both native drivers cover these paths, companion resources and Undo/Redo.

The combined gate passes 222 backend and seven IntelliJ unit tests, without failures/errors/skips.
VS Code `run-TjE279` and IntelliJ `run-14394987299477639656` pass X161/X163/X169–X172 (plus
IntelliJ START), with no editor/internal-error log markers. Initial IntelliJ X169 failed because
LSP4IJ left edited closed buffers unsaved; UP21 now persists only affected closed documents at the
end of apply/Undo/Redo. Assertions check disk contents and diagnostics, not only editor buffers.
Formatting checks pass. This is selected acceptance, not a full-catalog run or complete L62.

The same validation exposed [compiler issue #667](https://github.com/xtclang/xvm/issues/667),
reproduced through the CLI on clean master `7a4e29e57`. Unconditional duplicate type declarations
became an ambiguous CompositeComponent and crashed a ClassStructure cast. Separate commit
`2793efdd9` reports existing COMPILER-148 during structure registration; it adds no LSP/partial
AST hooks or embedding API. The unit test has two failing cases on master and all four pass with
the fix, including conditional and distinct-scope controls; 108 selected master Java tests pass.
Nine targeted Java and 46 affected LSP tests also pass on errs after this compiler repair.

The integration plan maps the four implementation checkpoints, required correction `494a18f6c`
and IntelliJ correction `2ce6029cf` for future PR extraction. Broader L62 exclusions remain
explicit, including uncaptured incoming resources: a fresh reverse refactoring can refuse while
Undo still restores its previously proven transaction. No changes have been pushed in this batch.


### L62 empty-package and trivia continuation (2026-10-04)

The compiler adapter now plans same-module type moves into captured empty package directories
and preserves comments/whitespace in qualified import, type and call names. Replay must prove
every moved declaration's destination identity and preserve all existing bindings, dispatch and
resources. Cross-module ownership, uncaptured/nonexistent directories, class-owned destinations,
specialized names and overlapping companion moves remain unsupported. No new AST/embedding
API is required. Shared X173–X176 cover empty nested packages, aliases, closed consumers,
companions/resources, prefix removal, inline collisions, interacting batches and Undo/Redo in
both editor drivers. Catalog: 181 scenarios. Selected acceptance is recorded below.

The independent compiler duplicate-declaration repair is [PR #668](https://github.com/xtclang/xvm/pull/668).
Errs includes its corrected three Java tests and five CLI manual cases, wired to the manual
check/sequential/parallel tasks. The previous artificial conditional-parser test is removed.

Selected acceptance passes X169/X171/X173–X176 in VS Code `run-ElUMIl` and IntelliJ
`run-13159045223223510909` (plus START), with zero editor errors. The combined gate passes
155 LSP tests, 103 Java tests and five manual CLI scenarios with no failures or skips; the
manual task reuses configuration cache. Both drivers compile. These are selected receipts,
not a full 181-case run. The extraction map and remaining exclusions are recorded in
[the integration plan](errs-integration-plan.md#l62-empty-destination-batch-acceptance-and-extraction).


### L63 typed initializers and unused locals (2026-10-04)

The compiler adapter now extracts whole explicitly typed local initializers and inlines a local
into an adjacent, single-use typed initializer with the same written expected type. It can also
remove an unused plain local whose initializer the compiler proves constant and free of side
effects. Complete-graph compilation and binding/dispatch proof remain mandatory. Comments and
contextual numeric/function types are preserved; inference, changed type contexts, intervening
statements, runtime initialization and Ref/Var annotations remain refusals. The deletion facts
are immutable source locations captured on the compiler worker, with no retained AST/constants
or new Java AST API. Shared X177–X180 cover native application and Undo/Redo plus installed
refusal checks. All 129 backend tests pass without failures or skips; X156/X157/X177–X180 pass
in VS Code `run-nDHZOH` and IntelliJ `run-232740531754002686` (plus START, zero IDE failures).
These are selected runs from the 185-case catalog. The independent ordinary-compiler `&& False`
code-generation repair has a failing-master CLI reproduction and 22 passing manual runtime
checks; keep its two commits separate in the extraction map. L63 remains partial for wider contexts,
extract-method, missing declarations, broader inline and global safe delete.


### L63 private expression helpers (2026-10-04)

Complete return expressions and explicitly typed local initializers can be extracted to private
helpers in the same type. Stable locals/parameters become explicit typed inputs; compiler
identities prove their types, moved bindings/calls, argument-to-parameter mapping and unchanged
existing dispatch. The compiler's effectively-final/non-reference register evidence prevents
reading mutable captured values early. Written expected types and exact moved expression text
are preserved. Generic owners and ordinary implicit instance calls are supported; method formals,
mutable/reference-backed captures, lambda/anonymous-class creation, async calls, conditional returns
and general statement extraction remain refused.

The implementation stays in Kotlin. Existing `Register.isEffectivelyFinal()`, `isVar()` and type
APIs suffice; there are no new Java AST fields, accessors, parent mutation or embedding entry points.
A local ownership map is necessary because a fresh parser tree has not adopted parent links. The
existing local-extraction reader also now skips typeless method-formal parser parameters instead
of dereferencing their missing type. Only detached type identities/source locations survive the
compiler worker. All 151 selected backend tests pass without failures/errors/skips. X156/X177/
X181–X184 pass in VS Code `run-ZhuPaV` and IntelliJ `run-5839432120705984532` (plus START,
zero IDE failures); both verify exact edits, diagnostics and Undo/Redo, while X184 verifies refusal
through the installed connection. These are selected runs from the 189-case catalog, not full
suite reruns. The integration plan records the failed first run, fixes and extraction commit map.


### L63 missing-method declaration evidence (2026-10-04)

The next repair action creates a private method in the caller's module/class from a fresh
successful declaration analysis. It never asks failed-validation TypeInfo for a signature.
Enclosing method parameters/returns provide resolved compiler types; supported literals use
compiler implicit types within the same attempt. Immutable action facts retain only rendered
text and positions. Full proposed compilation, known binding/dispatch preservation, selected-call
target and existing current-input guards protect publication. Both editors gain shared
X185–X188 with initial error, repair and Undo/Redo diagnostics. The combined gate passes 180
backend and 89 IntelliJ unit tests; X122/X181/X185–X188 pass in VS Code `run-dzR5d9` and IntelliJ
`run-16733856986922464734`, zero editor failures. These are selected runs. Native acceptance also
exposed and fixed UP07 equal-full diagnostic reports retaining canceled quick fixes in unchanged
annotations. The client-only correction and failure receipts are in the integration plan.

No Java AST or embedding API change is needed. At that checkpoint, receiver/closure/overload
contexts, method formals, inferred/computed/named arguments and ambiguous numeric literal
representations remained refusals; the continuation below adds compiler-established locals.
See [the current scope and commit map](errs-integration-plan.md#l63-missing-method-quick-fixes-2026-10-04).


### L63 local argument and initializer evidence (2026-10-04)

Missing private-method creation now accepts prior typed block locals and compiler-inferred
`var`/`val` locals whose initializers have validated. An explicitly typed local initializer supplies
the new method's result type. Resolved register types are copied to detached strings/locations;
failed validation is never resumed and its TypeInfo is never requested. Fresh declaration analysis
still checks owner/member eligibility. The complete proposed graph must prove each local argument
binds to its original declaration, as well as preserving known bindings and resolving the call to
the inserted method. No Java AST or embedding API/state was added.

All 198 selected backend tests pass, including 47 missing-method cases/proofs. X181/X185/X189–X192
pass in VS Code `run-mRmX6Y` and IntelliJ `run-1236802406694405307` (plus START), zero editor
errors. Both use the 197-case catalog; these are selected runs. New cases verify exact edits,
diagnostics and Undo/Redo plus inferred-result refusal. The commit map, build interruption and
acceptance receipts are tracked in the [integration plan](errs-integration-plan.md#l63-local-arguments-and-typed-initializer-repairs-2026-10-04).
Cross-owner creation, named/computed arguments, generic/conditional signatures, inferred result
contexts and broader missing-declaration generation remain open. The continuations below add
same-owner instance receivers and named class qualifiers.


### L63 same-owner receiver evidence (2026-10-04)

Missing private-method creation now accepts `this`, `this:private` and plain parameter/local
receivers whose validated compiler type has the exact enclosing class identity. Body evidence is
copied into immutable Kotlin inputs alongside the local type strings; no compiler object escapes,
failed validation is not resumed and failed TypeInfo is not queried. The generated method remains
an instance method even when the caller is static. Full proposed compilation must preserve the
receiver binding and resolve the selected leaf token to the inserted declaration. A compiling
change from `peer` to `this` is rejected by binding proof.

Shared X193–X196 cover explicit `this`, an inferred local receiver in a static caller, another-owner
refusal and public-view refusal. All 219 selected backend tests pass. X181/X185/X190/X193–X196
pass in VS Code `run-nvquYD` and IntelliJ `run-15968094076069950349` (plus START), zero editor
errors. Both use the 201-case catalog; these are selected runs. Acceptance receipts and extraction
commits are in the [integration plan](errs-integration-plan.md#l63-same-owner-receiver-repairs-2026-10-04).
No Java AST/embedding API or plugin production change was needed. The continuations below add
type-qualified static calls and bounded same-module destinations. Computed/chained receivers and
broader missing declarations remain open.


### L63 class qualifier and dispatch evidence (2026-10-04)

Missing-method creation now accepts named enclosing-class qualifiers, including fully qualified
names. A validated class constant must equal the enclosing class identity; runtime Class/Type
values and class-name spelling alone are insufficient. Detached evidence records instance/static
dispatch, and the completed proposed graph must bind the call to the inserted declaration with
that dispatch. A class qualifier creates a static helper even in an instance caller; a parameter
shadowing the class name still creates an instance helper. No compiler objects escape, failed
TypeInfo is not queried, and no Java AST/embedding API or plugin production change is required.

X197–X200 add class/qualified-class acceptance, runtime-Type refusal and shadowed-name instance
dispatch to both shared drivers. The combined backend gate passes 232 tests, including four
repair proofs; an otherwise compiling call redirected to another class is rejected. The next continuation adds
bounded cross-owner creation. Computed/chained receivers, runtime Class/Type values, explicit
generic/singleton qualifiers and broader missing declarations remain open. The current commit map and native
acceptance are in the [integration plan](errs-integration-plan.md#l63-class-qualified-static-repairs-2026-10-04).


X181/X185/X193/X197–X200 pass in VS Code `run-3Vm6C9` and IntelliJ
`run-11432411846060652594` (plus START), zero editor errors. Both use the 205-case catalog; these
are selected runs. IntelliJ Ultimate is disabled. Root/LSP/IntelliJ read-only Spotless passes.


### L63 cross-owner destination evidence (2026-10-04)

The adapter now proposes an explicitly public method in another writable ordinary source class
of the same module, including a closed companion. Compiler identities select the owner; detached
source locations carry that evidence into fresh declaration analysis. The final graph must prove
the inserted target, public access, instance/static dispatch and exact signature type identities,
as well as retaining known bindings and current inputs. A return-type substitution that still
compiles is rejected. Server regressions verify the destination URI and its open/closed version.

Temporary signature constants remain worker/attempt-owned and are detached by the existing
identity collector. No Java AST field/API, clone obligation or embedding entry point was added.
Native companion testing exposed a report-copy bug in the existing IntelliJ diagnostic bridge;
the corrected copy preserves decoded related reports (UP06/UP07). X201–X204 extend both shared drivers with source/companion edits
and refusal controls. The next continuation adds cross-owner locals/typed initializers;
generic/interface destinations and other configured modules remain separate tasks. See the [current scope and commit map](errs-integration-plan.md#l63-cross-owner-source-destinations-2026-10-04).


Final selected acceptance: **256 backend tests** and **90 IntelliJ unit tests** pass without
failures/errors/skips. X181/X185/X195/X197/X201–X204 pass in VS Code `run-hOIsOh` and IntelliJ
`run-18176000411609180309` (plus START), zero editor failures; Ultimate is disabled. The shared
catalog has 209 cases. The native report-copy failure, its regression and the separate open UP22
lifecycle defect are documented in the [upstream register](errs-upstream-issues.md#up06up07-companion-report-copy-correction-2026-10-04).
These are selected acceptance runs; no full-catalog rerun or new packaged-stdio gate is claimed.


### L63 detached local types across source owners (2026-10-04)

Public same-module missing-method repairs now accept earlier compiler-typed local arguments and
whole explicitly typed local initializers, including companion destinations. The failed attempt's
register types are detached by the existing identity collector before fresh declaration analysis;
its compiler constants never cross that boundary. Final compilation proves the exact parameter/
return identities, original local binding, public access, destination and dispatch. Compiling
parameter widening, result narrowing and argument rebinding are regression counterexamples.
No Java AST/API or plugin production change is needed. X205–X208 extend the shared catalog to 213.
Cross-module destinations, generic/computed receivers and broader missing declarations remain open.
See the [scope and validation record](errs-integration-plan.md#l63-cross-owner-local-arguments-and-initializer-results-2026-10-04).


Selected acceptance: **275 backend tests** pass without failures/errors/skips. X181/X185/X190/
X202/X205–X208 pass in VS Code `run-RpTVz1` and IntelliJ `run-14627770467027596087` (plus START),
zero editor failures. Both use the 213-case catalog; Ultimate is disabled. Root/LSP/IntelliJ
read-only Spotless passes. These are selected runs, not a full-catalog or new packaged-protocol gate.
The [integration plan](errs-integration-plan.md#l63-cross-owner-local-arguments-and-initializer-results-2026-10-04)
records the proof boundary, receipts and commit extraction map.


L63 cross-module continuation: public missing-method repairs now select reachable, writable
configured source dependencies, including closed companions, and render types using the destination's
existing imports. Source indexes alone do not authorize edits; reverse dependency needs remain a
refusal. The proof verifies the exact destination signature across module-local symbol IDs, complete
graph compilation and preservation of existing bindings. Shared X209–X212 cover editor behavior;
validation and extraction status are tracked in the [integration plan](errs-integration-plan.md#l63-cross-module-missing-method-destinations-2026-10-04).
No Java AST/embedding API or plugin production change is introduced.

Acceptance for this continuation: 296 backend tests and X201/X202/X205/X206/X209–X212 in both
editors pass. Receipts: VS Code `run-B54Y1R`, IntelliJ `run-14965910820534049086` (plus START,
Ultimate disabled), zero editor failures. The first IntelliJ attempt exposed cancellation during
synchronous native popup discovery; the driver now uses the ordinary UI action queue and retains
its no-edit-replay guard. UP07 tracks the evidence. These are selected 217-catalog receipts;
no fresh packaged-protocol or IntelliJ production-unit run is claimed.


L63 destination-import continuation adds atomic imports and missing methods only for dependencies
already available to the destination. Alias selection reserves source names across companions;
required imports travel with detached local type spelling. Signature proof accounts for preceding
import edits. Package imports go in the module root; a companion method and its root import share
one atomic versioned workspace edit. X213–X215 cover editor acceptance; the [integration plan](errs-integration-plan.md#l63-destination-import-insertion-2026-10-04)
records validation and consolidates the eight remaining L63 work areas. No Java AST or embedding
API change is introduced.

Validation: **310 backend tests pass**, zero failures/errors/skips. VS Code `run-u5kDXk` and IntelliJ
`run-4588144426201480586` pass **X122/X209–X215** (IntelliJ also START, Ultimate disabled), zero
editor failures, using the same 220-case catalog. X214 proves the import in the module root and
method in its closed companion are one native Undo/Redo transaction. IntelliJ fixture isolation
and graph-before-open setup avoid unrelated case churn; UP07's broader production transition
remains open. These are selected receipts, not full-catalog or fresh packaged-stdio acceptance.


The L62 closure batch now covers cross-module source ownership, ordered overlapping moves,
captured incoming resources and broader detached annotation/receiver proof. Shared X216–X220
are implemented in both drivers (225 cases total). Acceptance and the UP23 host exception are
recorded below. The [closure record](errs-integration-plan.md#l62-ownership-and-relocation-closure-batch-2026-10-04)
contains the four commit groups, support boundaries and compiler header-expression limitation.
No Java AST or embedding API change is introduced. L63 now resumes.

L62 closure validation: 178 backend/protocol tests and 7 IntelliJ unit tests passed; the final
affected backend rerun passed 58 tests. Selected IntelliJ X169/X173/X216–X220 all pass. VS Code
passes six; X218 still fails on native overlapping-move Undo (UP23), whose failing assertion stays.
The user explicitly accepted carrying that host limitation and continuing to L63. See the
[integration receipt](errs-integration-plan.md#l62-ownership-and-relocation-closure-batch-2026-10-04).


### L63 eight-area implementation batch (2026-10-04)

The current batch adds exact generic-owner/method-formal and conditional missing signatures,
compiler-validated receivers/named or computed arguments, missing class/instance-property stubs,
statement/nested-expression extraction, wider constant-local and selected private member inline,
and configured-graph safe deletion of unused private methods/constants. No compiler AST state or
embedding API has been added. Source type spelling uses actual module imports plus the compiler's
implicit module constants; both source and binary dependency types are covered.

The implementations retain explicit ownership, initialization, control-flow/capture, type and
binding/dispatch refusals. They are bounded refactorings, not arbitrary source transformations or
proof of unknown external consumers. Shared X221–X242 bring the catalog to **247 scenarios** and
pass selected acceptance in both editors. The final combined backend/protocol gate passes
**498 tests**, zero failures/errors/skips. L63 is closed within its documented supported/refused
forms; this does not claim arbitrary refactorings or a full-catalog rerun. UP23 remains open.
See the [closure and acceptance record](errs-integration-plan.md#l63-bounded-closure-and-acceptance-2026-10-04).

### L66 import source spans (2026-10-05)

`ImportStatement.getQualifiedNameTokens()` returns an immutable copy of its existing syntax tokens
for exact wildcard container spans. The tokens already belong to the AST and follow its existing
clone ownership; no new field, state or phase coupling is introduced. Kotlin copies the resolved
identity and source range on the compiler worker. The current parser rejects conditional import
source syntax before the latent AST COMPILER-29 path; X244 tests diagnostics and absence of guessed
links. No conditional-compilation syntax has been added.


### L67 detached navigation reuse (2026-10-05)

The LSP-side module index reuses exact detached semantic models, source/binary identities and
artifacts across graph queries and seeds them from editor/diagnostic compilation. It does not retain
ASTs or compiler pools, add AST/embedding API, or authorize edits from cached proof facts. Source,
resource and dependency source-index revisions select reuse; removed roots and retired generations
cannot leak back into current results. See the [L67 record](errs-integration-plan.md#l67-module-navigation-index-2026-10-05)
for validation and the persistence decision.

L67 acceptance is closed for this bounded implementation: 33/129-module compile-count and
retention controls pass under the existing heap, including collection during a still-running graph
query. Packaged first references on 20,000-method fixtures improve from 8–11 s to 0.4–0.6 s.
X45/X59/X63/X143/X251 pass in both editors; no full-catalog rerun or disk-persistent index is claimed.

### L74 artifact identities (2026-10-05)

`textDocument/moniker` now has a compiler-only provider. The `ecstasy-artifact-v1` scheme
uses a SHA-256 digest of the normalized emitted module plus its normalized constant-table index.
Normalization removes build timestamps and checkout directories in a private deserialized copy;
module versions, code, signatures, embedded resources and relative source/debug data otherwise
participate in identity. Unchanged recompilation and relocating a checkout keep
IDs; changing an artifact changes its symbol IDs. Identical normalized artifacts intentionally
share IDs across projects. Equal names in different artifacts do not establish identity.
Source-index metadata is not part of this portable key, so attaching/removing matching sources
cannot change binary identity. Existing source-index revisions and fresh rename proofs are unchanged.

Public/protected declarations with externally visible owners export their identity; consumers
import the same identity. Private components, method-local types and their members are local. The uniqueness is `scheme`, not a claim
of an independently registered global identifier. Missing emitted entries, register locals,
parameters, lambdas, unresolved names and unsuccessful compilations return no moniker. The feature
is an exact artifact identity API, not a fuzzy symbol search or an LSIF exporter. Compiler-generated
routes without an exact emitted declaration remain unavailable. No Java/AST API was added.

Extraction runs on the serialized compiler worker; retained tables contain only immutable scalar
facts. The request uses the existing document/configuration guards, cancellation and optional
partial-result path. Shared X252/X253 and updated X31 exercise the connected clients in both IDEs;
there is no native moniker browser in either editor, and protocol checks must not be described as
native moniker UI coverage. Backend tests cover source/binary matching, overloads, unchanged
recompilation, checkout relocation, distinct same-name artifacts, visibility, incomplete source,
closed graph views and replacement. Selected acceptance passes in both editors; receipts below.

Companion views share an immutable identity table per compilation, including after graph joining.
At the L74 checkpoint, parsed-only library source views returned no moniker when queried directly.
L75 adds exact artifact-backed declaration identities to those views; consumer imports already had
binary identities. This is not a claim of complete library-document
language support.

L74 validation: **137 distinct backend/protocol unit cases** pass across the recorded selections,
plus all **64 packaged `XdkStdioTest` cases**. The final visibility/table-sharing check reruns 39
backend cases and the packaged moniker case successfully. All have zero failures/errors/skips.
LSP and IntelliJ Spotless checks, TypeScript compilation and IntelliJ harness compilation pass.
VS Code `run-EGMh6B` passes X31/X252/X253. IntelliJ `run-10438075944069511128` passes the same three
plus START, with no IDE failures. Its first run (`run-11826261276184041200`) passed X31 but failed
the two new cases because the test driver decoded `Moniker[]` as an object; adding the method to
its existing collection-response set fixes both. This was a harness omission, not an LSP4IJ defect.
The final method-local visibility refinement has backend/packaged coverage; it did not trigger
another GUI run. No full-catalog run is claimed. The catalog has **258 cases**, SHA-256
`7f4170148797ce5828bcb36ec96dd35ca9c4a0670768b7b7dcc81826535f91d5`.

### L76 compiler inline completion

Implementation adds a 27th, compiler-only adapter capability, using existing copied cursor facts.
Unique automatic name/argument suggestions and explicit alternatives are single-range plain text;
selection context, cancellation and document versions constrain publication. Shared X255–X258
cover native accept/undo, dismissal/continued typing, ambiguity/selection and incomplete calls.
LSP4IJ's missing invocation/selection context is UP26; IntelliJ X257 is explicitly partial.
No embedding or AST changes were needed.
