Add the compiler-backed Ecstasy language server, its IntelliJ and VS Code integrations, and debugging

lang/ gains the language tooling: the language server (the protocol, document synchronization, and
the compiler adapter's compiling, discovery, diagnostics and workspace pulls), its semantic model
and read-only features, code actions and checked refactorings, the XDK's library sources, the
IntelliJ plugin, built on LSP4IJ 0.30.2, and the VS Code extension; building, running and testing
programs from both editors with the server's embedded compiler or Gradle; debugging through the
Debug Adapter Protocol, carried over the language server's own connection; and the test
infrastructure: suites for the server, the packaged server over stdio and both editors, a shared
catalog of editor scenarios that both editors' playbooks run, tours that record and check the
features, and a Linux container to run them in. The Tree-sitter adapter remains, behind a switch.

The IntelliJ plugin uses four LSP4IJ internal APIs (ten usages), each reviewed, and no deprecated
IntelliJ API: it compiles with Kotlin's JvmDefaultMode.NO_COMPATIBILITY and opens files through
OpenFileDescriptor. XtcConnections, a project service, holds the started Ecstasy servers, so finding
a running server never starts one. The plugin's file rename and move stay Ecstasy refactorings: the
server proves them with xtc/renameFilesProposal, whose answer carries the module graph's change, and
they stop a rename the server refuses (redhat-developer/lsp4ij#2436). The Code Style page shows only
the indentation options the formatter honors, and the Settings dialog's search finds the Ecstasy
pages by xtc and lsp too (XtcSettingsSearchWords).

An import completion proves each candidate import from the revision's compile, which code actions
and renames share, so that a proof compiles only the module it edits: completing a type of another
module in a test module takes 17 module compiles rather than 72.

CI runs the server's tests in two parts (TestParts, a post-discovery filter that splits by a SHA-256
of each test method); compilerStdioTest runs two tests at a time, each server with a 1 GB heap, and
the first session trains a JDK AOT cache that the later ones map. The Tree-sitter adapter's own
tests are tagged tree-sitter and run only with -PlspTreeSitterTests=true.

The documents describe the tools: the server's and both editors' READMEs, a user guide, the
configuration reference, and the manual test plan, which lists every scenario of the catalog with
how to run it, by hand or in the playbooks. lang's Kotlin names its properties as Kotlin's
conventions do.

Validation: lsp-server's whole suite with every case: 365 classes, 2,994 tests, 0 failures, 3
skipped; the import-completion change passes its 46 tests. The IntelliJ plugin's unit tests: 276, 0
failures. The Plugin Verifier: compatible with IU-262.10968.63 and IU-263.7307.200, its internal-API
usages all reviewed. In the container: IntelliJ's full playbook catalog (364 cases, 9 of them
partial), VS Code's, all but X218, which fails on VS Code's own Undo order
(microsoft/vscode#344765), and every section of both editors' tours at a person's pace.
