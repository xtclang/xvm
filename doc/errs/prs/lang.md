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
script builds #838 into the pre-release where #693's previews began.

Changed after the review: the IntelliJ Code Style page shows only the indentation options the
formatter honors (errs' fix of 2026-12-01, which #693 never had). The plugin builds against LSP4IJ
0.30.2, and the bridges of the fixes it brings are gone: LateHoverDocumentation (UP82),
OpenedTextRepair (UP83), XtcClientFeatures' refresh of a connected document's marks (UP86) and the
plugin's own call hierarchy (UP88), with five plus three reviewed internal APIs; the server leaves a
commanded code action's edit for resolve again (UP85); and the playbook drops its waits and filters
of UP81, UP89 and UP98, and checks that IntelliJ enables Pause Program (UP30, X308). UP03's rename
and move entry points stay: they also stop a rename the server refuses, which LSP4IJ drops
(redhat-developer/lsp4ij#2436).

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
failures; lsp-server's code-action classes, 209 tests, 0 failures, XdkRenameServerTest with every
case 42; the full IntelliJ catalog in the container, 355 passed, the same 10 partial and 2 not
implemented as on 0.30.1 (run-13982037903589867399, whose run failed on an IDE freeze in X77 under a
second container's load, UP99, redhat-developer/lsp4ij#2434; X77 alone passes); VS Code's X334; the
IntelliJ tour's Reading code, Navigation, and Settings and the server sections.
