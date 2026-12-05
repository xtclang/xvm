# Ecstasy Language Tooling Documentation

New to the tools? Start with the [user guide](user-guide/README.md): getting started, editing, refactoring, running, testing and debugging in IntelliJ and VS Code, with screenshots.

## Build, use and test the language tools

- [Language server](../lsp-server/README.md): compiler and Tree-sitter adapters, supported features and configuration.
- [IntelliJ plugin](../intellij-plugin/README.md) and [testing](../intellij-plugin/testing.md): native actions, settings and test harnesses.
- [VS Code extension](../vscode-extension/README.md): installation, commands and native tests.
- [Manual test plan](manual-test-plan.md): the scenarios in order, how to run them by hand and with the playbooks, and what each adapter does.
- [Configuration reference](configuration.md): every editor setting, server property, environment variable, build property and path of the tooling, with the code that reads each.
- [Embedded build and run](../lsp-server/README.md#embedded-build-and-run): building, running, debugging and testing with the language server's compiler in both IDEs; the [execution plan](../../doc/errs/plan-embedded-execution.md) records their design and delivery.
- [Compiler architecture](../../javatools/README.md#compiler-architecture-for-language-tooling): why the embedding and source-analysis APIs are needed.
