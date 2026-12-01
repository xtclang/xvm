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

Prerequisites: X1a-X5c.

This commit's tree is #693's.

Validation: lsp-server's and the IntelliJ plugin's main and test sources and the VS Code extension
compile with no warnings; tsc and eslint report nothing. The suites and playbooks are #693's CI's,
on the same tree.
