Lang: the language server, both editors, embedded runs and tests, debugging, test infrastructure

What it adds. Everything of #693 in lang/: the language server (protocol, document
synchronization, the compiler adapter's compiling, discovery, diagnostics and workspace pulls),
the semantic model and read-only features, code actions and refactorings, the XDK's library
sources, the IntelliJ plugin on LSP4IJ 0.30.2 and the VS Code extension; embedded build, run and
tests from the editors, debugging through the DAP server, and the test infrastructure (playbooks,
scenarios, tours, their container) with the lang documentation.

Start reading at lang/lsp-server's server package (XtcLanguageServer, XtcTextDocumentService),
then adapter/xdk (XdkAdapter), then the editors (intellij-plugin's lsp package, vscode-extension's
extension.ts and lsp-client.ts), then the run and dap packages.

Skip or skim: the tests and the playbook (src/test, src/integrationTest, src/playbookProbe,
vscode-extension/src/test), the test fixtures and the generated grammar files.

Changed in review: HprofAnalyzer counts objects and bytes in a Tally and orders every table by one
comparator, and HprofHeap holds a field's offset and type in a FieldLayout record. The preview
script builds #838 into the pre-release where #693's previews began. The manual test plan shows the
compile log line as the server writes it, without Footprint's heap, and the run worker reads the
runtime's threads through EmbeddingSupport.runtimeThreads(). The server reads CursorBinding's and
IncompleteStatement's shortened arg names.

Changed after the review: the IntelliJ Code Style page shows only the indentation options the
formatter honors (errs' fix of 2026-12-01, which #693 never had). The plugin builds against LSP4IJ
0.30.2, and the bridges of the fixes it brings are gone: LateHoverDocumentation (UP82),
OpenedTextRepair (UP83), XtcClientFeatures' refresh of a connected document's marks (UP86) and the
plugin's own call hierarchy (UP88), and the plugin uses four LSP4IJ internal APIs instead of seven
(10 usages instead of 64): XtcConnections, a project service, holds the started Ecstasy servers as
XtcClientFeatures reports them, so finding a running server never starts one; Format, Rename and
Optimize Imports keep LSP4IJ's per-file acquisition, and the opened documents' text still needs the
server wrapper (UP101, redhat-developer/lsp4ij#2462); the server leaves a
commanded code action's edit for resolve again (UP85); and the playbook drops its waits and filters
of UP80, UP81, UP89 and UP98, and checks that IntelliJ enables Pause Program (UP30, X308).
IntelliJ's X350 checks native Go to Definition in a library view again
(redhat-developer/lsp4ij#2028), and the playbook IDE no longer syncs files when it is activated
again (X116, X118, #2031). The plugin's own file rename and move (UP03) stay as Ecstasy
refactorings: the server proves them with xtc/renameFilesProposal, whose answer carries the module
graph's change, which LSP4IJ's standard willRenameFiles can't carry, and they stop a rename the
server refuses, which LSP4IJ's own path renames all the same (redhat-developer/lsp4ij#2436).

The plugin uses no deprecated IntelliJ API: it compiles with Kotlin's
JvmDefaultMode.NO_COMPATIBILITY, so it gets no compatibility bridges for the platform's default
methods, and opens files through OpenFileDescriptor, as 2026.3 deprecates
FileEditorManager.openFile(file, focus). CI runs the server's tests in two parts (TestParts, a
post-discovery filter that splits by a SHA-256 of each test method), each test task finalized by
X5b's TestTimingReportTask; compilerStdioTest runs two tests at a time, each server with a 1 GB
heap, and the first session trains a JDK AOT cache the later ones map. The Tree-sitter adapter's own
tests are tagged tree-sitter and run only with -PlspTreeSitterTests=true (CI's tree-sitter-tests
dispatch), since the compiler adapter is the default. The manual test plan says that the playbooks
automate every catalog scenario (X1-X366, CFG1-CFG3, 7a.8/7a.9), leads its acceptance reports with
the container playbook tasks, and counts as the catalog does.

The documents say what the tools do now. The manual test plan lists the catalog's scenarios in its
order and how to run each by hand, after how to run the playbooks and read their reports: its
per-feature checks expect the compiler adapter, and one appendix table says what the compiler,
Tree-sitter and mock adapters each do, as their capability sets in the server have it. Run
receipts, dated audits, batch checklists and notes to the playbooks' operators are gone from it and
from the other documents, with filler and statements the code no longer bears out: among them the
server README's "opt-in" compiler adapter and its mock code lenses, the IntelliJ debugger features
said to wait on LSP4IJ 0.21.0, scenario counts of 342 and 350, configuration.md's references into
the code, which name the code's current lines, and the DSL README's generators, tasks and plugins
that don't exist. The design notes under lang/doc/plans, plan-dap-debugging.md and
lsp-implementations-survey.md, which master has, are deleted with the links to them, and so is
testing.md's section on build changes the build has made. The IntelliJ tour's card on what
LSP4IJ brings is titled for 0.30.2, the version the plugin builds against, not 0.30.1.

lang's Kotlin follows Kotlin's naming convention for properties: the nine all-caps ones that held
objects with behavior or mutable data (a reflected field, the heap report's columns, and test constants
of LSP4J's mutable Range, Position, TextEdit and FormattingOptions) are camelCase, and the six
camelCase ones of top-level or object scope that held constant data are all-caps. Regex constants keep
their all-caps names.

Four comments no longer name documents that only errs has: three name issue #741, which tracks
the UP ids, and one gives the date of the tour runs it cites.

HprofHeap.Malformed has a serialVersionUID, so lsp-server's Java compiles with javac's
-Xlint:all under its -Werror.

Both editors' tours at a person's pace (2026-12-05) found two failures. An import completion in the
card game's PlayerTest, after the game module was edited, proved each of its eight candidates by
compiling the whole project from nothing: 72 module compiles in 19 s, during which IntelliJ's dumb
mode hid the completion list, so its answer came to none. Its proofs now start from the revision's
compile, which code actions and renames share, and compile only the module they edit: 17 compiles
in 2.4 s, and XdkIncrementalBaseTest checks that no other module compiles more than once. The VS
Code tour's inline completion check raced the suggestion list, whose late answer made the inline
request send its selected item, which ghost text only extends; the check keeps the list closed.
Both sections then passed at the same pace. And no settings page shows xtc, so the Settings
dialog's search found none by it: XtcSettingsSearchWords adds xtc to every page and lsp to the
language server's, and PluginManifestTest keeps them in step with plugin.xml. A release build's
buildSearchableOptions, which master runs for the first time with these pages, indexes all of them.

Prerequisites: X1a-X5d.

The series' tree is #693's head with the review's changes, the preview script's, the Code Style
page's options and the bump to LSP4IJ 0.30.2.

Validation: lsp-server's main and test sources compile with no warnings, and spotlessCheck passes;
the heap classes' tests in the complete tier (HeapWalkTest, HprofAnalyzerTest, HprofHeapTest,
HeapDumpsTest, HeapReportServerTest), read from their JUnit XML: 26 tests, 0 failures, 0 skipped. At
the previous head, the IntelliJ plugin's and the VS Code extension's compile, tsc and eslint
reported nothing; this review does not change them.

On LSP4IJ 0.30.2: the IntelliJ plugin's main, test and integration-test sources compile;
verifyPlugin is compatible with IU-262.10968.63 and IU-263.7307.200, and verifyPluginInternalApis
finds 128 known LSP4IJ usages, none unreviewed; the plugin's unit tests, 63 classes, 276 tests, 0
failures; lsp-server's whole suite with every case (-PlspTests=all), 365 classes, 2,994 tests, 0
failures, 3 skipped; the full IntelliJ catalog in the container, 356 passed, 9 partial and 2 not
implemented, X350 full again, no IDE failure (run-6380434546173122457); the full VS Code catalog,
365 of 366 passed and X218's known VS Code Undo order (run-FBTA7U); the IntelliJ tour's Reading
code, Navigation, and Settings and the server sections. An earlier full IntelliJ catalog, run beside
a second container, failed on an IDE freeze in X77 while the server stalled under that load (UP99,
redhat-developer/lsp4ij#2434); X77 alone passes.

After those: verifyPlugin against IU-262.10968.63 and IU-263.7307.200, both compatible, with 10
internal usages of 4 APIs and 0 deprecated ones; the plugin's unit tests, 276, 0 failures, 0
skipped; playbook X139 (Save All formats a closed dirty tab) in the container; compilerStdioTest,
82 tests, 0 failures, at most three servers at once; the two test parts of five packages run
disjoint sets whose union is the unsplit run; by default the tree-sitter tagged classes don't run
and LspProcessLifecycleTest has 10 cases, with -PlspTreeSitterTests=true all run and it has 15;
the manual test plan's case rows and xtc fixtures still match the catalog, which VS Code's playbook
checks.

For the documents: the manual test plan's 361 X rows are the catalog's X IDs in its order, and each
of its 15 fixtures matches one of its xtc blocks, as the IntelliJ and VS Code playbooks and
XdkTeachingWorkspaceTest read them (XdkTeachingWorkspaceTest: 5 tests, 0 failures, the default
tier's 2 later cases skipped); every relative link and anchor in the changed Markdown files
resolves; both tour narration scripts parse into the same 106 and 112 entries as before; lang's
spotlessCheck, lsp-server's Kotlin compile (no warnings) and the root spotlessCheck pass.
