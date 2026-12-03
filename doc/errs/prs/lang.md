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
plugin's own call hierarchy (UP88), with five plus three reviewed internal APIs; the server leaves a
commanded code action's edit for resolve again (UP85); and the playbook drops its waits and filters
of UP80, UP81, UP89 and UP98, and checks that IntelliJ enables Pause Program (UP30, X308).
IntelliJ's X350 checks native Go to Definition in a library view again
(redhat-developer/lsp4ij#2028), and the playbook IDE no longer syncs files when it is activated
again (X116, X118, #2031). The plugin's own file rename and move (UP03) stay as Ecstasy
refactorings: the server proves them with xtc/renameFilesProposal, whose answer carries the module
graph's change, which LSP4IJ's standard willRenameFiles can't carry, and they stop a rename the
server refuses, which LSP4IJ's own path renames all the same (redhat-developer/lsp4ij#2436).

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
