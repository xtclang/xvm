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
| 1 | [`61fd1b4332`](https://github.com/xtclang/xvm/pull/838/commits/61fd1b43329d874fc2977412e6cc28823b943b5c) | The error-listener contract and repository read failures | 115 | +3,784 −745 | Gene, Cam |
| 2 | [`7534466249`](https://github.com/xtclang/xvm/pull/838/commits/7534466249ab758420d3b400a32adca6e967ff7a) | The error-listener contract in javatools' README | 1 | +380 −1 | Gene, Cam |
| 3 | [`94caae46f5`](https://github.com/xtclang/xvm/pull/838/commits/94caae46f53bfad808a3a50174905045e15c8167) | Compilation outcomes, snapshots, cancellation and the compiler's semantic facts | 59 | +3,959 −386 | Gene, Cam |
| 4 | [`77ea0701d7`](https://github.com/xtclang/xvm/pull/838/commits/77ea0701d72cf52836fefc181223f9323e826a74) | The compiler's support for the language server, LSP-COMPILER.md | 2 | +1,289 −381 | Gene, Cam |
| 5 | [`63b23c0521`](https://github.com/xtclang/xvm/pull/838/commits/63b23c0521c5b0b9ac570222f769ec44a0a83979) | Analysis of incomplete source, grouped source bindings and the AST cleanup | 108 | +8,645 −2,375 | Gene, Cam |
| 6 | [`c27a0c50aa`](https://github.com/xtclang/xvm/pull/838/commits/c27a0c50aaf4d63940bc7f5410ea4782d8a1311c) | Running and testing from the editors: xtc, xunit and the Gradle plugin | 25 | +775 −97 | Gene, Cam |
| 7 | [`a9141f32bc`](https://github.com/xtclang/xvm/pull/838/commits/a9141f32bce1d34a94b398985eb742f66643c4fc) | The runtime debugger and its agent, and runs for a host | 48 | +11,680 −173 | Gene, Cam |
| 8 | [`e81dbd8ebc`](https://github.com/xtclang/xvm/pull/838/commits/e81dbd8ebccab77762117bcda2f64204341a39b1) | `lang/`'s CI jobs: test tiers and parts, change classification, the Tree-sitter dispatch | 5 | +703 −342 | light review |
| 9 | [`53dc7b35a1`](https://github.com/xtclang/xvm/pull/838/commits/53dc7b35a1bbd660a9fe50b8c671e8a4143de404) | The build checks in build-logic: the Plugin Verifier gate, `installPlugin` and test timing reports | 16 | +1,677 −37 | light review |
| 10 | [`3102bde138`](https://github.com/xtclang/xvm/pull/838/commits/3102bde138dd9830e2a468ab7453e8c47305d88c) | Catalog versions, test hang detection and build defaults | 13 | +183 −95 | light review |
| 11 | [`52a46f7fcf`](https://github.com/xtclang/xvm/pull/838/commits/52a46f7fcf3da52355f785cb64c8e8fa8a011778) | The documentation's lowercase names, AGENTS.md and the guides | 10 | +110 −372 | light review |
| 12 | [`1ea7d149c3`](https://github.com/xtclang/xvm/pull/838/commits/1ea7d149c3e8212ae11300805eff9f25e3ee30e6) | Everything in `lang/`: the language server, both editors, embedded runs and tests, debugging and the test infrastructure | 1,132 | +212,048 −19,305 | me |
| 13 | [`b694f79413`](https://github.com/xtclang/xvm/pull/838/commits/b694f79413d2f4a4d2c420c2f5442838e44095e7) | The language called Ecstasy wherever text names it, XTC kept for identifiers, search and speech | 95 | +206 −206 | me |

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
