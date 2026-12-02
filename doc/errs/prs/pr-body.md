This pull request replaces #693. It started from the same code as #693's head, `21b94e9f2f`, cut into 14 commits instead of #693's 700, each a review unit with its own review guide; the review's changes since are folded into the commits whose files they change. X2a dropped out when it merged as #811, which leaves 13. It stays in draft while the first reviews start.

Start with [javatools/lsp-compiler.md — Compiler support for the language server](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/javatools/lsp-compiler.md). It explains what changed in javatools, why the compiler-backed language server needs it, how the mechanisms work, and their compatibility and validation contracts, with a file-by-file appendix of every changed javatools file.

# Summary

This is the compiler-backed language tooling for Ecstasy: the language server, its IntelliJ and VS Code integrations, building, running and debugging programs from both editors, and the compiler and runtime mechanisms outside `lang/` that make them possible.

## Why?

- The compiler-backed tooling spans compiler APIs, incomplete-source analysis, the language server, two editors and a debugger; only together do they give the complete editing and debugging experience.
- One buildable checkout lets reviewers try the assembled implementation and judge whether its compiler foundations support the intended workflows.
- The commits are small enough to review one at a time, the compiler and runtime first, and each says why its mechanisms are needed.

## What it holds

- **Compiler foundations:** explicit diagnostic listeners and reporting sites, host compilation outcomes, snapshots and cancellation, compilation-owned syntax and semantic facts, recovery and cursor fitting on incomplete source, and repository read failures that never block usable candidates.
- **Language server and editors:** compiler-derived diagnostics, navigation, completion, hierarchies, semantic highlighting, CodeLens, formatting and checked refactorings, working on unsaved and incomplete source; the compiler adapter is the default, with Tree-sitter available through an adapter switch that restarts the server and restores open buffers.
- **Build and run:** the editors build with the language server's embedded compiler, also beside a Gradle build, and run each program in a supervised execution worker of its own, with console input.
- **Debugging:** a runtime debugger in javatools, and Debug Adapter Protocol sessions carried over the language server's own connection, in both editors ([Debug a program](#debug-a-program)).
- **Tests:** compiler, runtime, server and packaged-server suites, and a shared catalog of native editor scenarios that both editors' playbooks run.

# How to review

Review one commit at a time, in order: each builds on the ones before it, compiles, and passes the tests it adds or changes. Each commit's message is its review guide: what the commit adds and why, where to start reading, what to skip (tests, mechanical call-site changes, documentation), what it needs of the earlier commits, which of #693's commits it comes from, and how it was validated. Pick a commit in the Commits tab or the "Changes from" menu. I name the commits by their labels; their hashes change with every rebase.

| # | Commit | What it holds | Files | Lines | Review |
| ---: | --- | --- | ---: | --- | --- |
| 1 | [X1a](https://github.com/xtclang/xvm/pull/838/commits/3ec01ed7c35614e0279fb694f2d690206a9e8132) | The error-listener contract and repository read failures | 116 | +3,787 −758 | Gene, Cam |
| 2 | [X1b](https://github.com/xtclang/xvm/pull/838/commits/ad70ebca3063a0bcbff9bccd3cedd2ffb0ea6d94) | The error-listener contract in javatools' README | 1 | +380 −1 | Gene, Cam |
| 3 | [X2b](https://github.com/xtclang/xvm/pull/838/commits/24498231399e8836b0ef24a91b3b3b3cb012aaa0) | Compilation outcomes, snapshots, cancellation and the compiler's semantic facts | 60 | +4,035 −356 | Gene, Cam |
| 4 | [X2c](https://github.com/xtclang/xvm/pull/838/commits/a555f2d071bc6c2210352eb2df4b5353971a56a4) | The compiler's support for the language server, LSP-COMPILER.md | 2 | +1,338 −378 | Gene, Cam |
| 5 | [X3](https://github.com/xtclang/xvm/pull/838/commits/84afd7246da66aa78d3748bea9bc271916d77636) | Analysis of incomplete source, grouped source bindings and the AST cleanup | 109 | +8,559 −2,302 | Gene, Cam |
| 6 | [X4a](https://github.com/xtclang/xvm/pull/838/commits/6d2b07ecca23b5f1bedb4d30189357297d28514c) | Running and testing from the editors: xtc, xunit and the Gradle plugin | 25 | +767 −87 | Gene, Cam |
| 7 | [X4b](https://github.com/xtclang/xvm/pull/838/commits/1840a6f0f6bc58181d57198b032812370ac0d82c) | Future callbacks and service shutdowns (#812) | 6 | +325 −68 | Gene, Cam |
| 8 | [X4c](https://github.com/xtclang/xvm/pull/838/commits/c0862db7a7a92af5d79a20cb11bf18f3c38c7e7d) | The runtime debugger and its agent, and runs for a host | 48 | +11,538 −152 | Gene, Cam |
| 9 | [X5a](https://github.com/xtclang/xvm/pull/838/commits/619561e86f6a3ee99f196b76b81f82658b757095) | CI's test tiers for `lang/` | 1 | +79 −7 | light review |
| 10 | [X5b](https://github.com/xtclang/xvm/pull/838/commits/46332f4edc8fe96e64b8fc6de2fe614a31b9307d) | The build checks in build-logic: the Plugin Verifier gate and `installPlugin` | 15 | +1,467 −37 | light review |
| 11 | [X5c](https://github.com/xtclang/xvm/pull/838/commits/81424fdeaf92d34af69b3595bdbd66d8444276df) | Catalog versions, test hang detection and build defaults | 13 | +178 −93 | light review |
| 12 | [X5d](https://github.com/xtclang/xvm/pull/838/commits/787d2366fad75653c8a7284163cd6e3393fe0b79) | The documentation's lowercase names, AGENTS.md and the guides | 9 | +28 −31 | light review |
| 13 | [Lang](https://github.com/xtclang/xvm/pull/838/commits/ee6ceefd0e31feec336498f16e57178f980df322) | Everything in `lang/`: the language server, both editors, embedded runs and tests, debugging and the test infrastructure | 1,110 | +212,623 −7,166 | me |

Commits 1–12 change only files outside `lang/`, commit 13 only files in it. The X commits divide the work by file: each file's change is in one commit, so no commit holds half of another's change to a file, and none of #693's history had to be reordered. The one exception is #812 (X4b): it is #812's own diff, placed before the debugger, whose hunks in four of #812's files follow in X4c.

## What each commit needs

- X1a is the first commit. X5b also compiles on master without the others and passes its tests there.
- X1b and X2c are text about X1a, X2b and X3.
- X2b needs X1a, X3 needs X2b, X4a needs X3 and the commits before it, X4b needs #811's test fixtures, on master, and X2b's `XdkModules`, and X4c needs X4b and the commits before it, whose files it changes.
- X5a runs `lang/`'s tasks, which commit 13 adds; X5c's edits of tests need X1a–X4c, and X5d describes the build as X5c leaves it.

## Parts that stayed together

The plan behind the series has more groups than commits. Three sets of them change the same files in a way that neither order compiles alone, so each set is one commit:

- **X1a:** the error-listener contract and the repository read failures share `FileRepository`, `ModuleRepository`, `EmbeddingSupport` and `ModuleCompiler`. The contract's `Launcher` calls `ModuleRepository.of`, and the read failures' `EmbeddingSupport` and `ModuleCompiler` report through the contract.
- **X2b:** the compilation outcomes and the semantic facts share `Compiler`, `Parser`, `EmbeddingSupport`, `ModuleInfo`, `FileStructure` and others. `Compiler`'s change, which the outcomes need, uses the facts' `InvocationBinding`, and the facts' `EmbeddingSupport` and `ModuleInfo` cancel through the outcomes' `ErrorListener.cancellable`.
- **X3:** recovery with cursor fitting and declarations, and the grouped source bindings with the AST cleanup, share 26 files. Recovery's files import the bindings from `compiler.ast.bindings`, which the grouping creates, and the grouping's move of the bindings leaves recovery's files with the old ones.

The debugger and its debug agent (X4c) are one commit too: the agent shares `SessionDebugger` and `SessionDebuggerTest` with the debugger, whose test uses the agent's protocol.

`lang/` is one commit. The plan had two: the server, code actions, the XDK's library sources and both editors first, then embedded build, run and tests, debugging and the test infrastructure. The first does not exist without the second in #693's history: the second's commits wove embedded builds, runs and debugging into the server's core files before later commits of the first changed them, so replaying the first alone needs 63 hunks in 17 files resolved by hand, and taking the second's code back into it pulls in 33 of its 37 main-code files.

## #811, #812 and #833

- **#811 was X2a** and merged as `7463c7af1e`: its three commits (the third, spare keys for nested lookups, is one #693 lacked) and the review's changes. The rebase onto it dropped X2a.
- **#833 merged too.** It gives each runtime a timer of its own, which `shutdownXVM()` cancels, so X4c's connector leaves a finished runtime's alarms to it instead of canceling them itself.
- **#812 is X4b**, still open as a pull request of its own: #812 as it stands, its two commits and the review's changes (xFuture's `callThen()`, a dropped callback reported through `Runtime.reportFailure`, and `ServiceShutdownTest`'s shared `XdkModules` fixture), which #812 has as a third commit with its own copy of `XdkModules`. When #812 merges, a rebase drops X4b, and X2b's identical `XdkModules` then adds nothing. #693's version of it differs outside `lang/` in one line of `ServiceShutdownTest`, which shuts the runtime down through X4c's connector and comes with X4c.

# Try it

### Previews

Previews of the IntelliJ plugin and the VS Code extension are on the prerelease [intellij-plugin-pr693](https://github.com/xtclang/xvm/releases/tag/intellij-plugin-pr693). It keeps #693's name for continuity, so a plugin repository added for #693 keeps working. In IntelliJ, add `https://github.com/xtclang/xvm/releases/download/intellij-plugin-pr693/updatePlugins.xml` once under Settings | Plugins | ⚙️ | Manage Plugin Repositories, without a trailing space, and install "Ecstasy Language Support (bleeding edge)"; for VS Code, download the release's `.vsix` and run **Extensions: Install from VSIX...**.

### Keyboard shortcuts, logs and server restart

Both editors use two-step shortcuts: press **Control+Option+X** on macOS (**Ctrl+Alt+X** on Windows/Linux), release the keys, then press **L** or **A**. On macOS this is **Control**, not Command. Custom keymaps may override these defaults.

| Action | IntelliJ IDEA | VS Code |
| --- | --- | --- |
| Show/hide the server log | **Control+Option+X, then L** (macOS) / **Ctrl+Alt+X, then L**; also **Tools → Toggle Ecstasy Language Server Log** | Same shortcut; also **Ecstasy: Show Language Server Output** / **Ecstasy: Hide Language Server Output** in the Command Palette |
| Switch Compiler / Tree-sitter and restart | **Control+Option+X, then A** (macOS) / **Ctrl+Alt+X, then A**; also **Tools → Switch Ecstasy Language Adapter** | Same shortcut with an Ecstasy editor active; also **Ecstasy: Switch Language Adapter**, or click the ready Ecstasy status-bar item |
| Restart without changing adapter | **Settings → Ecstasy Server Runtime and Logs → Restart running Ecstasy servers with saved settings** (restarts running Ecstasy servers in this IDE), or the project-specific CLI below | **Ecstasy: Restart Language Server** in the Command Palette |
| Export logs for a bug report | **Tools → Export Ecstasy Server Logs** | **Ecstasy: Export Server Logs** in the Command Palette |

The restart and export actions have no plugin-defined keyboard shortcut; assign one in the editor's Keymap / Keyboard Shortcuts if desired. Open VS Code's Command Palette with **Command+Shift+P** on macOS or **Ctrl+Shift+P** on Windows/Linux. The log toggle retains history while hidden; use it directly if an error notification's **Show Logs** link does not bring the IntelliJ tool window forward.

For a terminal-controlled restart, run from this checkout with Python 3 installed:

```bash
# Discover the editor sessions and their exact project roots.
python3 lang/scripts/xtc-lsp list

# Replace /path/to/project with a root reported by list; choose the relevant editor.
python3 lang/scripts/xtc-lsp restart --project /path/to/project --ide intellij
python3 lang/scripts/xtc-lsp restart --project /path/to/project --ide vscode
```

The plugins also bundle this CLI as `bin/xtc-lsp`. The project must be open in an editor running the updated plugin; for IntelliJ, open an Ecstasy file at least once to start its server. If multiple sessions match, select one using `--session <id>` from `list`. Restart goes through the owning editor, restores unsaved buffers without saving them, and remains available after a language-server crash. It does not require restarting the IDE or sending a process signal. Installing the updated plugin into an already-running IDE requires the usual one-time editor reload/restart first.

See the [IntelliJ controls](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/intellij-plugin/README.md#quick-server-log-access) and [VS Code controls](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/vscode-extension/README.md#quick-server-log-access) for settings and shortcut customization.

### Run the native editor playbooks

The [manual playbook on this branch](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/doc/manual-test-plan.md#try-the-complete-implementation) contains the launch instructions, copyable demo programs, scenario actions and expected results for the catalog's 350 scenarios. Use it to manually explore any feature; the [shared scenario catalog](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/test-fixtures/compiler-playbook/scenarios.json) contains additional source variants and per-case manual notes.

From the repository root, run the full native suites **one at a time** on a graphical desktop:

```bash
# IntelliJ: feature catalog plus startup, focus, settings and project lifecycle
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    --rerun-tasks --no-build-cache

# VS Code: feature catalog plus server and packaged-stdio regression suites
./gradlew :lang:vscode-extension:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    --rerun-tasks --no-build-cache
```

Use JDK 25 or newer to start Gradle. Dependencies and isolated IDE profiles are prepared by the build. To keep the test IDEs off the desktop, run the playbooks in a Linux container on a virtual display instead: `./gradlew containerPlaybookBuild`, then `./gradlew containerPlaybook -PplaybookCases=X1,X2` (both editors; all cases without the property), or `containerPlaybookIntellij` / `containerPlaybookVsCode`. They use `docker`, or the command `-Porg.xtclang.docker.command=podman` names. VS Code can use `xvfb-run` on headless Linux. Leave the test window to the harness; manual interaction can change the active file and invalidate a case.

For a short selection covering structure, diagnostics, hover and typed completion:

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
    --tests '*CompilerPlaybookTest.compilerPlaybook' \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    -PintellijPlaybookCases=X1,X2,X3,X6 --rerun --no-build-cache
./gradlew :lang:vscode-extension:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    -PcompilerPlaybookCases=X1,X2,X3,X6
```

Replace the IDs with the cases you want to examine. The IntelliJ method filter limits this selection to the feature session, and the selected VS Code task does not schedule the host regression suites. These selected runs do not establish whole-catalog acceptance.

Reports are written to `lang/intellij-plugin/build/reports/compiler-playbook/run-*/` and `lang/vscode-extension/build/reports/compiler-playbook/run-*/`; VS Code also writes `latest-run.txt`. Check per-case results, selected/excluded cases, errors and the recorded revision. The [acceptance instructions](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/doc/manual-test-plan.md#acceptance-reports) explain logs, coverage limits and expected negative-test notifications.

### Explore the demo programs manually

To try the product:

1. Check out this pull request's branch, `lagergren/lsp-pr-series`, and launch either editor from the repository root; run native editor sessions sequentially because their actions use desktop focus.

   ```bash
   ./gradlew :lang:intellij-plugin:runIde -PincludeBuildLang=true -PincludeBuildAttachLang=true
   ./gradlew :lang:vscode-extension:runCode -PincludeBuildLang=true -PincludeBuildAttachLang=true
   ```

2. Open an Ecstasy module, introduce and repair an error without saving, then try hover, completion, references and rename; copy the named demo programs from the [manual walkthrough](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/doc/manual-test-plan.md#manually-verify-the-demo-programs), preserving their filenames and module layout, then follow the case actions and expected results.
3. Switch between Compiler and Tree-sitter using **Tools → Switch Ecstasy Language Adapter** in IntelliJ or **Ecstasy: Switch Language Adapter** in VS Code; confirm that the restarted server restores the unsaved buffers.
4. Use the [native acceptance commands and report instructions](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/doc/manual-test-plan.md#acceptance-reports) when recording a review finding, including the scenario ID and the actual editor/server logs.

### Debug a program

With the embedded compiler, both editors debug Ecstasy programs: VS Code with F5 or a `launch.json` configuration, IntelliJ with **Debug** on an Ecstasy Application configuration. A debug session builds and runs the module as Run does, in the same execution workers, under the runtime debugger `SessionDebugger`; the editor's DAP messages reach it over the language server's own connection, so no second process, port or credentials are needed. Both editors also attach to a program started outside them with `xec --debug`, and debug Gradle-mode and command-line runs.

Follow the [debugging cases X304–X331](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/doc/manual-test-plan.md#debugging-and-repeated-runs-x304x331) in the manual playbook, or the debugging sections of the [IntelliJ](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/intellij-plugin/README.md#running-your-application) and [VS Code](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/vscode-extension/README.md#debugging) READMEs. The session's messages and capabilities are described in the [language server README](https://github.com/xtclang/xvm/blob/lagergren/lsp-pr-series/lang/lsp-server/README.md).

# Validation

The series was checked commit by commit:

- **The code:** the series started from #693's head, `21b94e9f2f`; the review's changes are folded into the commits that own their files. Commits 1–12 change nothing in `lang/`.
- **A gate per commit:** each X commit compiles javatools' main and test sources with no warnings, passes `spotlessCheck`, and passes the test classes it adds or changes, with `ModuleInfoTest` wherever `ModuleInfo` changes, read from their JUnit XML, not the console. Commit 13 compiles the language server's main and test sources with no warnings and passes its heap classes' tests and `spotlessCheck`.

| Commit | Tests run | Passed | Skipped |
| --- | --- | ---: | ---: |
| X1a | 22 classes, the listener contract's and `ModuleInfoTest` among them | 225 | 0 |
| X2b | 17 classes and `ModuleInfoTest` | 202 | 0 |
| X3 | 15 classes, `ModuleInfoTest` among them, most cases parameterized | 362 | 0 |
| X4a | `ModuleInfoTest`, `CompilerTimestampTest` and 4 Gradle plugin classes | 140 | 7 |
| X4b | `EmbeddingSupportTest`, `ServiceShutdownTest` | 34 | 0 |
| X4c | 9 classes, `SessionDebuggerTest` included | 113 | 0 |
| X5b | 6 build-logic classes; the same on master alone | 38 | 0 |
| X5c | 6 classes | 63 | 5 |
| Lang | the heap classes' tests, in the complete tier | 26 | 0 |

X1b, X2c and X5d change documentation (X5d also one comment in javatools' build), and X5a the CI workflow, which parses; each compiles.

After the rebase onto master with #811 and #833, every X commit compiles again, and the classes of the commits the rebase touched, rerun at their own commits, pass with no failures: X1a's 21 classes and `ModuleInfoTest` (through its own task, 97 cases), 317 tests; X2b, 202; X3, 362; X4a, 140 with the same 7 skipped; X4b, 34; X4c, 113; X5c, 63 with the same 5 skipped. X4a's skips are the plugin's `ConfigurationCacheCompatibilityTest`, which needs `RUN_INTEGRATION_TESTS`; X5c's are `XtcProjectCreatorIntegrationTest`'s 4, for the same reason, and one `LexerTest` case that master disables.

#693's CI passed on its head, `21b94e9f2f`, on 2026-12-01: the build and tests outside `lang/`, and in `lang/` the language server's default test tier, the packaged compiler server over stdio, the DAP server, the Plugin Verifier with its internal-API check, and the VS Code extension's build. #693's description keeps the history of its suite and playbook runs.

# Already on master

Parts of this work landed on master as pull requests of their own, and the branch was rebased onto each: #699 and #700 (comparison and equality chains, tuple foreach targets), #703 (running a named entry method with arguments and console input), #709, #716 (ending embedded runs, and kills with a pending call), #717 (the lexer at a source's end), #718 (`assert:debug` in embedded runs), #720 (weak map arrays), #723 (`Nibble` from its bits), #724 (a JSON string's `\u` escapes, and a `Char`'s), #731, #734 (the temporary module file), #735 (the console debugger's `E` with injected variables), #742 (the caller's javadoc for `Runtime`'s debugger accessors), #743 (the javadoc errors, with javadoc in `check`), #744 (three Dependabot alerts, and `vscode-languageclient` 11.0.0), #755, #756, #757, #764, #772, #776, #800, #802 (unused constructor arguments and default values), #804 (`runXtc` keeps `xtcRun`'s settings), #808 (the plugin tests' one network download dropped), #810 (the IntelliJ plugin installable in every JetBrains IDE), #811 (a hasher map's spare key per thread, with the hang-detection test fixtures), #813, #820, #823, #826, #827, #830, #833 (DIRECT runs that take turns, and a runtime's own timer) and #836.

# Known follow-ups

- **Review and landing order:** X1a–X4c for review by Gene and Cam, X5a–X5d for a lighter look, and `lang/` by me. #812 can merge first; the series drops X4b on its next rebase.
- **Upstream fixes:** every upstream issue and pull request this work filed, in LSP4IJ, LSP4J, VS Code and the IntelliJ Platform, with its state and the release it goes into, is tracked in #741. The plugin builds against LSP4IJ 0.30.2, released 2026-11-30, which has every LSP4IJ fix of ours merged by its release, IntelliJ's Pause Program among them; the plugin's workarounds for them are gone. Its own file rename and move stay as Ecstasy refactorings: their answer from the server carries the module graph's change, and they stop a rename the server refuses, which LSP4IJ's own path renames all the same (redhat-developer/lsp4ij#2436). Filed on 2026-12-02 and open: redhat-developer/lsp4ij#2434, an accepted completion item's resolve that waits on the EDT, and #2436.
- **Native editor limits:** VS Code's X218, the Undo of a batch move, fails on VS Code's own Undo order (microsoft/vscode#344765; our fix is microsoft/vscode#344772). X130 passes through a workaround for VS Code's Explorer after a refresh (microsoft/vscode#219122; our fix is microsoft/vscode#344760).
- **Release and defaults:** review the broad build defaults and older setup prose before any of this merges; Marketplace publishing authentication is set up separately.
