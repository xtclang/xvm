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
| 7 | [`42c1a0230f`](https://github.com/xtclang/xvm/pull/838/commits/42c1a0230ff49359ece1d6b46014a2273335cd5b) | The runtime debugger and its agent, and runs for a host | 48 | +11,680 −173 | Gene, Cam |
| 8 | [`b135b1373d`](https://github.com/xtclang/xvm/pull/838/commits/b135b1373dd1ba6cee5edbcb9cf9167c10c6a931) | `lang/`'s CI jobs: test tiers and parts, change classification, the Tree-sitter dispatch | 5 | +703 −342 | light review |
| 9 | [`a0e5d763a7`](https://github.com/xtclang/xvm/pull/838/commits/a0e5d763a77b5fc327643e67a6253c3e9eb30267) | The build checks in build-logic: the Plugin Verifier gate, `installPlugin` and test timing reports | 16 | +1,677 −37 | light review |
| 10 | [`f5695f3167`](https://github.com/xtclang/xvm/pull/838/commits/f5695f31670fdd66e7a3925dad03b15b3e751ccc) | Catalog versions, test hang detection and build defaults | 13 | +183 −95 | light review |
| 11 | [`e992ee2370`](https://github.com/xtclang/xvm/pull/838/commits/e992ee237002cccd5ea7e5ecffe14480653a40fa) | The documentation's lowercase names, AGENTS.md and the guides | 10 | +110 −372 | light review |
| 12 | [`0963dcb7ea`](https://github.com/xtclang/xvm/pull/838/commits/0963dcb7ea708fe6bff3f9e96fe1073833939bc9) | Everything in `lang/`: the language server, both editors, embedded runs and tests, debugging and the test infrastructure | 1,132 | +212,190 −18,087 | me |
| 13 | [`4e1490f830`](https://github.com/xtclang/xvm/pull/838/commits/4e1490f83004ca8d0110e9aa6268348f1f648e5d) | The language called Ecstasy wherever text names it, XTC kept for identifiers, search and speech | 101 | +228 −228 | me |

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
