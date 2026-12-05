This replaces #693 with the same work as 12 commits, each a review unit whose message is its review guide, and a 13th that calls the language Ecstasy wherever text names it. It lands by **Rebase and merge**, so master keeps all 13.

It is the compiler-backed language tooling for Ecstasy, a language server with its IntelliJ and VS Code integrations, and the compiler and runtime changes it needs:

- **Compiler:** explicit diagnostic listeners and reporting sites; compilation outcomes, snapshots and cancellation for hosts; the compiler's syntax and semantic facts; recovery and cursor fitting on incomplete source; repository read failures that no longer hide usable modules.
- **Language server and editors:** diagnostics, navigation, completion, hierarchies, semantic highlighting, code lenses, formatting and checked refactorings from the compiler, on unsaved and incomplete source. A Tree-sitter adapter is available as a switch.
- **Build and run:** both editors build with the server's embedded compiler, also beside a Gradle build, and run each program in a supervised worker of its own.
- **Debugging:** a runtime debugger in javatools, with Debug Adapter Protocol sessions over the language server's own connection.
- **Tests:** compiler, runtime, server and packaged-server suites, and a catalog of editor scenarios that both editors' playbooks run.

# Commits

Commits 1–11 change only files outside `lang/`; commit 12 holds all of `lang/`. Each compiles, with no warnings, and passes the tests it adds or changes, which its message lists. Commit 13, on top, changes XTC to Ecstasy where docs, comments, the tours and the tools' messages name the language, in `lang/` and in five lines of the earlier commits' documentation; identifiers such as `xtc.*`, `source.xtc` and the Gradle plugin's id stay.

| # | Commit | What it holds | Files | Lines | Review |
| ---: | --- | --- | ---: | --- | --- |
| 1 | [X1a](https://github.com/xtclang/xvm/pull/838/commits/edfc7c7269ac82fd007bd37ce5a0b2345c429be1) | The error-listener contract and repository read failures | 115 | +3,784 −745 | Gene, Cam |
| 2 | [X1b](https://github.com/xtclang/xvm/pull/838/commits/a4b642e11c6d77e39a26069426a45de5663abf8c) | The error-listener contract in javatools' README | 1 | +380 −1 | Gene, Cam |
| 3 | [X2b](https://github.com/xtclang/xvm/pull/838/commits/2a2b30b375771af1e09843f51bcfa03a481bc599) | Compilation outcomes, snapshots, cancellation and the compiler's semantic facts | 59 | +3,959 −386 | Gene, Cam |
| 4 | [X2c](https://github.com/xtclang/xvm/pull/838/commits/30aaa06dd247beb7444383d9d1be87dd5b87396b) | The compiler's support for the language server, LSP-COMPILER.md | 2 | +1,386 −378 | Gene, Cam |
| 5 | [X3](https://github.com/xtclang/xvm/pull/838/commits/fe79dda18b033f08aa26e4f6904a12304a3601c0) | Analysis of incomplete source, grouped source bindings and the AST cleanup | 109 | +8,650 −2,375 | Gene, Cam |
| 6 | [X4a](https://github.com/xtclang/xvm/pull/838/commits/ba814e7afc3005a53f4a8988c4e92fba7c153bd4) | Running and testing from the editors: xtc, xunit and the Gradle plugin | 25 | +775 −97 | Gene, Cam |
| 7 | [X4c](https://github.com/xtclang/xvm/pull/838/commits/d8cdc747b98da8aed9deadab235f82b4947dd629) | The runtime debugger and its agent, and runs for a host | 48 | +11,678 −173 | Gene, Cam |
| 8 | [X5a](https://github.com/xtclang/xvm/pull/838/commits/a96c6fdf8e71a0b01c674873e3406a8ed169f538) | `lang/`'s CI jobs: test tiers and parts, change classification, the Tree-sitter dispatch | 5 | +703 −342 | light review |
| 9 | [X5b](https://github.com/xtclang/xvm/pull/838/commits/193f69de294fc8919c2fafb79eb54ce403ef5151) | The build checks in build-logic: the Plugin Verifier gate, `installPlugin` and test timing reports | 16 | +1,677 −37 | light review |
| 10 | [X5c](https://github.com/xtclang/xvm/pull/838/commits/cf972fc608db9d75f87a29a36d480ee6178d7676) | Catalog versions, test hang detection and build defaults | 13 | +183 −95 | light review |
| 11 | [X5d](https://github.com/xtclang/xvm/pull/838/commits/448e6b96c2a572c9032182409594d2d18e37403d) | The documentation's lowercase names, AGENTS.md and the guides | 10 | +122 −387 | light review |
| 12 | [Lang](https://github.com/xtclang/xvm/pull/838/commits/9f7e1eee347800d644502ef06f698670cfa370b4) | Everything in `lang/`: the language server, both editors, embedded runs and tests, debugging and the test infrastructure | 1,132 | +212,206 −18,087 | me |

# Documentation

- [javatools/lsp-compiler.md](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/javatools/lsp-compiler.md): the compiler changes, why the language server needs them, and their contracts.
- [lang/lsp-server/README.md](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/lsp-server/README.md): the server, its protocol extensions and its debug sessions.
- The [IntelliJ plugin](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/intellij-plugin/README.md) and [VS Code extension](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/vscode-extension/README.md) READMEs: each editor's features, settings, runs and debugging.
- [The manual test plan](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/doc/manual-test-plan.md): every editor scenario with its program, actions and expected result, and how to run the playbooks.

# Validation

CI passes on the head. On 2026-12-05, in a Linux container, IntelliJ's full playbook catalog passed (364 cases, 9 of them partial), VS Code's passed except X218 (below), and every section of both editors' tours passed at a person's pace.

# Known issues

- VS Code's X218, the Undo of a batch move, fails on VS Code's own Undo order (microsoft/vscode#344765; our fix is microsoft/vscode#344772). X130 passes through a workaround for VS Code's Explorer after a refresh (microsoft/vscode#219122; our fix is microsoft/vscode#344760).
- The upstream issues this work found in LSP4IJ, LSP4J, VS Code and the IntelliJ Platform are tracked in #741.
