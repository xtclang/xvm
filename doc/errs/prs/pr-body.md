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
| 1 | [`2045f9774a`](https://github.com/xtclang/xvm/pull/838/commits/2045f9774a036f1307a124dc94bcff813042dea7) | The error-listener contract and repository read failures | 115 | +3,784 −745 | Gene, Cam |
| 2 | [`04a1f1f4b1`](https://github.com/xtclang/xvm/pull/838/commits/04a1f1f4b1d52b5b01832bb56424ba77a7832029) | The error-listener contract in javatools' README | 1 | +380 −1 | Gene, Cam |
| 3 | [`a959353f40`](https://github.com/xtclang/xvm/pull/838/commits/a959353f4027938ec4e7c06c594f7784b14275bd) | Compilation outcomes, snapshots, cancellation and the compiler's semantic facts | 59 | +3,959 −386 | Gene, Cam |
| 4 | [`736d2a2cc1`](https://github.com/xtclang/xvm/pull/838/commits/736d2a2cc196769198b9fb3134cb08b71b90e47e) | The compiler's support for the language server, LSP-COMPILER.md | 2 | +1,386 −378 | Gene, Cam |
| 5 | [`1bf7fdd91e`](https://github.com/xtclang/xvm/pull/838/commits/1bf7fdd91e014e38f8b424c885240f24688a6b35) | Analysis of incomplete source, grouped source bindings and the AST cleanup | 109 | +8,650 −2,375 | Gene, Cam |
| 6 | [`a38e7134e7`](https://github.com/xtclang/xvm/pull/838/commits/a38e7134e7e638a9c7bff644f8bcbad4cdc760e5) | Running and testing from the editors: xtc, xunit and the Gradle plugin | 25 | +775 −97 | Gene, Cam |
| 7 | [`43af247471`](https://github.com/xtclang/xvm/pull/838/commits/43af24747186948f9c492683b9cd119a49c53237) | The runtime debugger and its agent, and runs for a host | 48 | +11,678 −173 | Gene, Cam |
| 8 | [`622acaecf7`](https://github.com/xtclang/xvm/pull/838/commits/622acaecf724b9cb02105168aeb9f3383271be16) | `lang/`'s CI jobs: test tiers and parts, change classification, the Tree-sitter dispatch | 5 | +703 −342 | light review |
| 9 | [`be9bad149a`](https://github.com/xtclang/xvm/pull/838/commits/be9bad149ac5f05f816d2a3e191d40d9b034b8a7) | The build checks in build-logic: the Plugin Verifier gate, `installPlugin` and test timing reports | 16 | +1,677 −37 | light review |
| 10 | [`d4253cb594`](https://github.com/xtclang/xvm/pull/838/commits/d4253cb59491405df9d764e2a6cb598d00380375) | Catalog versions, test hang detection and build defaults | 13 | +183 −95 | light review |
| 11 | [`81752dc5c2`](https://github.com/xtclang/xvm/pull/838/commits/81752dc5c20b68dbbcfbaf2439b6d1e76bfb7477) | The documentation's lowercase names, AGENTS.md and the guides | 10 | +122 −387 | light review |
| 12 | [`583c19504e`](https://github.com/xtclang/xvm/pull/838/commits/583c19504e2480693ded783edaaddeb1977f7c0e) | Everything in `lang/`: the language server, both editors, embedded runs and tests, debugging and the test infrastructure | 1,132 | +212,206 −18,087 | me |
| 13 | [`3f8976fa8b`](https://github.com/xtclang/xvm/pull/838/commits/3f8976fa8bf9f2371002fb4ad9bf5683a2aaa76a) | The language called Ecstasy wherever text names it, XTC kept for identifiers, search and speech | 101 | +228 −228 | me |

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
