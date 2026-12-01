Lang: the language server, both editors, embedded runs and tests, debugging, test infrastructure

What it adds. Everything of #693 in lang/: the language server (protocol, document
synchronization, the compiler adapter's compiling, discovery, diagnostics and workspace pulls),
the semantic model and read-only features, code actions and refactorings, the XDK's library
sources, the IntelliJ plugin on LSP4IJ 0.30.1 and the VS Code extension; embedded build, run and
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

Prerequisites: X1a-X5d.

The series' tree is #693's head with the review's changes, and the preview script's.

Validation: lsp-server's main and test sources compile with no warnings, and spotlessCheck passes;
the heap classes' tests in the complete tier (HeapWalkTest, HprofAnalyzerTest, HprofHeapTest,
HeapDumpsTest, HeapReportServerTest), read from their JUnit XML: 26 tests, 0 failures, 0 skipped. At
the previous head, the IntelliJ plugin's and the VS Code extension's compile, tsc and eslint
reported nothing; this review does not change them.
