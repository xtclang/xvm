# Ecstasy Language Tooling Documentation

New to the tools? Start with the [user guide](user-guide/README.md): getting started, editing, refactoring, running, testing and debugging in IntelliJ and VS Code, with screenshots. For Codex, Claude Code and other agents, see [Coding agents](user-guide/coding-agents.md).

## Build, use and test the language tools

- [Language server](../lsp-server/README.md): compiler and Tree-sitter adapters, supported features and configuration.
- [IntelliJ plugin](../intellij-plugin/README.md): native actions, settings, tests and the Plugin Verifier.
- [VS Code extension](../vscode-extension/README.md): installation, commands and native tests.
- [Manual test plan](manual-test-plan.md): the scenarios in order, how to run them by hand and with the playbooks, and what each adapter does.
- [Configuration reference](configuration.md): every editor setting, server property, environment variable, build property and path of the tooling.
- [Embedded build and run](../lsp-server/README.md#embedded-build-and-run): building, running, debugging and testing with the language server's compiler in both IDEs.
- [Compiler architecture](../../javatools/lsp-compiler.md): why the embedding and source-analysis APIs are needed.
