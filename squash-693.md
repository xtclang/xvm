# Squashing #693 into reviewable pull requests

A plan only: making it changed nothing in #693. It covers the 700 commits of `errs/full-testable-lsp-20261009` over `master` (tip `21b94e9f2f`, master `4c4c84e717`, 2026-12-01), numbered 1 to 700 from the oldest, with their short hashes. Commits 1-397 were planned on 2026-11-23; the rebase onto master of 2026-11-25 kept their numbers and gave them new hashes. Commits 398-700 came after, and were placed by the same rules. Two are open on master as their own PRs, and each takes its commits out of #693 when it merges: 196, with the test fixtures of 194 (`Await` and `Watchdog`; 194's edits of #693's own tests stay), is #811; and 170 and 198 are #812, on #811's branch, as their tests wait through its fixtures. #813's four commits, 407, 465, 470 and 613 then, merged to master as ede5667376 on 2026-11-27; #693 was rebased onto it without them, which renumbered the commits after 407. #804's four commits, 467, 471, 473 and 474 then, merged to master as 2e26663249 on 2026-11-25; #693 was rebased onto it without them, which renumbered the commits after 467. #808's three, 481-483 then, merged as fb7ba82052 on 2026-11-26, and #693 was rebased onto it without them, which renumbered the commits after 480. #810, the plugin installable in every JetBrains IDE, merged as 4350e40af0 the same day; #693 was rebased onto it with no commit dropped, as its own fuller change (Gradle optional, not removed) is commit 530. #802's five commits, 458, 499, 521, 644 and 651 then, merged to master as 10ccfd7ed5 on 2026-11-30, in the form its review gave them; #693 was rebased onto it without them, which renumbered the commits after 458.

It proposes 15 pull requests, each of which changes either only files outside lang/ (xvm only: X1-X5) or only files in lang/ (lang only: L1-L10), merged in one order. To get there, the commits are first sorted into 13 topics (P1-P13), the commits of a topic that implement or fix the same thing, however far apart, are grouped to be joined, and every commit is then divided at lang/: its other files go to its topic's xvm PR, its lang/ files to its topic's lang PR.

## The pull requests, in merge order

| Order | PR | Changes only | Title | Prerequisites | Built from topics | Commits with a part in it | Added lines: main / tests |
|---|---|---|---|---|---|---|---|
| 1 | **X1** | files outside lang/ | Compiler diagnostics: the error-listener contract and repository read failures | — (master) | P1 | 12 | 2.9k / 2.8k |
| 2 | **X2** | files outside lang/ | Compiler host API: compilation outcomes, snapshots, syntax and semantic facts | X1 | P2, P11 | 15 | 5.7k / 1.1k |
| 3 | **X3** | files outside lang/ | Compiler analysis of incomplete source: recovery, cursor fitting, declarations | X2 | P3, P4 | 8 | 5.8k / 1.7k |
| 4 | **X4** | files outside lang/ | Runtime support for running, testing and debugging from the editors: the debugger and its agent, xtc, xunit and the Gradle plugin | X3 | P9, P10 | 55 | 9.3k / 5.1k |
| 5 | **X5** | files outside lang/ | Build, CI and test tooling outside lang: CI test tiers, build checks, test hang detection, the LSP4IJ and IntelliJ versions, PR previews | X4 | P4, P7, P12, P13 | 32 | 1.8k / 1.0k |
| 6 | **L1** | lang/ | Language server: the server, its protocol, document synchronization, Tree-sitter and the mock adapter | X3, X5 | P4 | 69 | 16.4k / 17.1k |
| 7 | **L2** | lang/ | Language server: the compiler adapter's core, compiling, discovery, diagnostics and workspace pulls | L1 | P1, P2, P3, P4 | 54 | 9.9k / 17.6k |
| 8 | **L3** | lang/ | Language server: the semantic model and read-only editor features | L2 | P5 | 47 | 7.5k / 8.4k |
| 9 | **L4** | lang/ | Language server: code actions and refactorings | L3 | P6 | 49 | 10.1k / 14.6k |
| 10 | **L5** | lang/ | Language server: the XDK's library sources and the XDK workspace | L3 | P11 | 25 | 3.8k / 3.8k |
| 11 | **L6** | lang/ | IntelliJ plugin, on LSP4IJ 0.30.1 | L4, L5, X5 | P7 | 84 | 10.5k / 6.6k |
| 12 | **L7** | lang/ | VS Code extension | L4, L5 | P8 | 13 | 2.7k / 379 |
| 13 | **L8** | lang/ | Embedded build, run and tests in the language server and both editors | X4, L6, L7 | P9 | 61 | 10.7k / 9.9k |
| 14 | **L9** | lang/ | Debugging: the DAP server, debug sessions, launch and attach, and both editors' debug UI | X4, L8 | P10 | 49 | 8.7k / 11.1k |
| 15 | **L10** | lang/ | Test infrastructure: the playbooks, the scenario catalog, the manual test plan and the tours | L9, X5 | P12, P13 | 254 | 11.0k / 69.7k |

Already open on master, apart from these, each leaving #693 when it merges: #811 (a hasher map's spare key per thread, 196, with 194's test fixtures); and #812 (Future callbacks and service shutdowns reported and completed, 170 and 198, on #811). #804 (runXtc keeps xtcRun's settings), #813 (the Gradle model's build-tree paths and run settings, and its reports written whole, merged as `ede5667376`), #823 (each project's XDK named in the Gradle model, with its commit and branch, merged as `4bbdfdfcca`), #820 (DirRepository's module-name cache in the user's home directory, merged as `60de91f4f6`), #827 (xtc build --qualify names a compiled module after its qualified name, merged as `fa88093428`), #830 (vscode-languageclient 12.0.0 in the VS Code extension, merged as `6080ab6e92`), #836 (a parameter with a name and no type given its extent, merged as `17d4ffd6de`), #802 (unused constructor arguments and default values, merged as `10ccfd7ed5` in the form its review gave it), #826 (a concurrent cache of rejected isA() recursions and a final Op.NO_ARGS, merged as `b6c6a3b45b`), #814 (WebSocket support, merged as `0ed19d8f6d`), #821 (the Base64URL format, merged as `4c4c84e717`), #808 (the plugin tests' one network download dropped) and #810 (the plugin installable in every JetBrains IDE) are merged; #693 was rebased on 2026-11-29 onto master `4bbdfdfcca`, which dropped #823's two commits (645 and 685 then) and renumbered the commits after 645, and then onto `60de91f4f6` (#820), which dropped none, and on 2026-11-30 onto `6080ab6e92` (#827 and #830), which dropped none, and then onto `10ccfd7ed5` (#836 and #802), which dropped #802's five commits (458, 499, 521, 644 and 651 then) and renumbered the commits after 458, and on 2026-12-01 onto `4c4c84e717` (#826, #814 and #821), which dropped none.

Prerequisites are the PRs that must be merged first; the order above satisfies all of them, so merging in it always works. Where a PR lists two, either can be merged first of the two, but both before it. Some can be reviewed side by side: L4 and L5 both need only L3, and L6 and L7 both need L4 and L5.

Lang-only PRs still depend on xvm PRs: the language server compiles against javatools from the same tree through the composite build, not against a published XDK, so L1 needs X3 (the compiler API) and X5 (the CI tiers and build checks), L6 needs X5 (the LSP4IJ version in the root version catalog), and L8 and L9 need X4 (the runtime, debugger and Gradle plugin changes they drive). The xvm PRs carry their own javatools tests, so each is tested on its own before any lang PR.

L2, L9 and L10 are large: review L2 by package, L9 as the DAP server and the editors, and L10 as L10a (playbooks, scenarios, container) and L10b (tours and video). L10 is test code, which reviewers can skim; it goes last since it tests everything. The lang docs of P13 go with L10 here, or better, into the PR each part documents.

## Cutting the PRs

- Divide every commit at lang/: `git checkout <commit> -- <paths>` takes one side. A commit whose files are all on one side goes there whole. The appendix gives, for every commit, its xvm PR and its lang PR.
- Within a PR, join the groups of its topics (the tables under each topic) with an interactive rebase.
- Build each PR on the one before it in the order, and check it compiles and passes its tests there: an xvm PR with the javatools suite, a lang PR with the lsp-server suite and, from L6 on, a playbook run in the container.

## The topics at a glance

| Topic | Title | Builds on | Only lang/? | Commits now | After squashing (about) | Added lines: main / tests |
|---|---|---|---|---|---|---|
| P1 | Compiler diagnostics: the error-listener contract and repository read failures | master | no | 12 | 3 | 2.8k / 2.9k |
| P2 | Compiler host API: compilation outcomes, snapshots, syntax and semantic facts | P1 | no | 8 | 4 | 5.8k / 3.1k |
| P3 | Compiler analysis of incomplete source: recovery, cursor fitting, declarations | P2 | no | 6 | 2 | 5.7k / 2.0k |
| P4 | Language server core: protocol, document sync, compile pipeline, discovery, diagnostics | P3 | yes, once 5 commits' other files move | 74 | 16 | 26.0k / 32.1k |
| P5 | Language server: semantic model and read-only editor features | P4 | yes | 46 | 8 | 7.6k / 8.4k |
| P6 | Language server: code actions and refactorings | P5 | yes | 48 | 10 | 10.1k / 14.6k |
| P7 | IntelliJ plugin, built against LSP4IJ 0.30.1 | P6 | nearly | 83 | 28 | 10.7k / 6.7k |
| P8 | VS Code extension | P6 | yes | 12 | 7 | 2.7k / 379 |
| P9 | Embedded build, run and tests from the editors | P4 (and P7, P8 for the editor parts) | no | 65 | 22 | 11.4k / 10.6k |
| P10 | Debugger: runtime debugger, DAP server and the editors' debugging | P9 | no | 63 | 36 | 17.3k / 15.4k |
| P11 | The XDK's library sources and the XDK workspace | P5 | yes, once 1 commit's other files move | 26 | 9 | 4.2k / 4.0k |
| P12 | Test infrastructure: playbooks, scenarios, tours and their container | P7-P11 | no | 207 | 23 | 5.6k / 70.1k |
| P13 | Documentation, build and CI | the PRs it documents | no | 50 | 6 | 6.9k / 376 |
| | **Total** | | | **700** | **174** | |

The topics group the commits; the PRs above divide them at lang/. Sizes count added lines, with commit 8 divided by package (below). They leave out only the two files that later commits delete whole (XdkColorPrototype, XdkMonikers); the rest of what the pairs in finding 2 take back is still counted, so squashed PRs come out somewhat smaller. Tests are most of every PR's size: reviewers read the main code and skim the tests.

## How each topic divides at lang/

From every file each topic's commits change (commit 8 divided by package): P5, P6 and P8 have nothing outside lang/; the others divide as the route of their files says. The "Only lang/?" column shows how close a topic already was to one side.

| Topic | Only lang/? | Files outside lang/ | What they are, and where they go |
|---|---|---|---|
| P1 | no | 166: javatools/src (152), manualTests/src (7), javatools/README.md (4), javatools/LSP-COMPILER.md (1) | javatools |
| P2 | no | 114: javatools/src (102), javatools/README.md (4), build-logic/common-plugins (4), javatools_utils/src (2) | javatools |
| P3 | no | 129: javatools/src (125), javatools/LSP-COMPILER.md (1), javatools/README.md (1), manualTests/build.gradle.kts (1) | javatools |
| P4 | yes, once 5 commits' other files move | 36: javatools/src (26), build-logic/common-plugins (4), .github/workflows (3), AGENTS.md (1) | javatools' part of 35 (style fixes of compiler classes) to P2 or P3; 42's build-logic, javatools build and AGENTS.md changes, and the .github/workflows/commit.yml changes of 13, 138 and 143, to P13 |
| P5 | yes | 0 | — |
| P6 | yes | 0 | — |
| P7 | nearly | 5: build-logic/common-plugins (3), gradle/libs.versions.toml (2) | only the LSP4IJ version in the root gradle/libs.versions.toml (325, 364) and the plugin's API checks in build-logic (14) are outside lang/; they can go to P13, which P7 then follows |
| P8 | yes | 0 | — |
| P9 | no | 54: javatools/src (39), plugin/src (5), lib_xunit_engine/src (4), doc/xtc-cli.md (2) | javatools' runtime and xtc tool, the Gradle plugin, xunit |
| P10 | no | 106: javatools/src (92), plugin/src (10), plugin/README.md (2), doc/xtc-cli.md (1) | javatools' debugger and agent, the Gradle plugin |
| P11 | yes, once 1 commit's other files move | 2: javatools/src (2) | 151's two compiler files (doc comments kept on declarations) to P2, beside 115, which keeps them too |
| P12 | no | 26: javatools/src (15), javatools_utils/src (3), build-logic/common-plugins (2), javatools/build.gradle.kts (2) | the hang detection of 148 and 194 changes javatools' and javatools_utils' tests too; the container and channel wiring is in root build files (43, 100, 146, 279, 309) |
| P13 | no | 25: build-logic/common-plugins (6), gradle.properties (2), xdk/build.gradle.kts (2), build-logic/settings-plugins (2) | build-logic, root build files, CI |

## How the commits were grouped

- Every commit's subject, files and size were read from git, and its message searched for the playbook cases and upstream items it names; each commit was placed by what it changes (the compiler, the server's packages, an editor, the debugger, the tests).
- Commits were grouped when they implement one feature in steps, or fix, extend or partly undo an earlier one. No #693 commit names another by hash (their messages cite errs' hashes), so the links come from their subjects, their files and the lines they change.
- Where a later commit removes what an earlier one added, the lines were measured: the share of the earlier commit's added lines that the later one deletes in the same file. Those pairs are the best squashes, since joined they add almost nothing.

## Findings

### 1. Commit 8 has to be split, not squashed

Commit 8, `aff745614c` "Integrate compiler-backed language support with IntelliJ and VS Code", adds 109,353 lines: the whole language server, both editors and the playbooks, from the regroup of 2026-10-28. No squash makes it reviewable. Divided by package, it goes to the PRs below; see "Splitting commit 8".

### 2. Workarounds that later commits remove again

These pairs add code and then take most of it back, mostly LSP4IJ 0.21 workarounds that LSP4IJ 0.30.1 made unneeded. Joined, they leave little or nothing; built against 0.30.1 from the start, the workaround never needs to appear.

| Earlier commit | Later commit | Lines of the earlier one that the later one deletes |
|---|---|---|
| 89 `0871ad9667` | 366 `e2dd9fd9c0` Let LSP4IJ find a stack frame's source in a folder the VFS has not see | 89 of 94 |
| 84 `32bc76db46` | 345 `0e60d9b785` Let LSP4IJ order document notifications and check server edits (UP09,  | 66 of 70 |
| 203 `58f3c222dd` | 374 `ab075948ae` Drop the server's code action budget, which no client asks for since L | 338 of 381 |
| 245 `0ce2cd2547` | 369 `ebd0711ebb` Let LSP4IJ document a completion item from its resolve (UP78) | 75 of 83 |
| 225 `b9a2715793` | 367 `e4136e5d81` Let LSP4IJ keep Run to Cursor's breakpoint until the program stops (UP | 113 of 155 |
| 181 `270bd62cbe` | 363 `66395d72e8` Let LSP4IJ send the edits it holds before a request (UP73) | 136 of 234 |
| 191 `a923fa71f2` | 373 `2202e78300` Let LSP4IJ pull the workspace's diagnostics for closed documents (UP69 | 381 of 910 |
| 159 `a39b8f792e` | 362 `3e4f32376a` Let LSP4IJ evaluate a line typed in the Debug console (UP71) | 102 of 358 |
| 197 `e16325bdaf` | 360 `82aeea6c7f` Let LSP4IJ make the debugger's expression fragments physical (UP37) | 55 of 100 |
| 108 `4e88bf3139` | 112 `f163bb3bf8` Report tests as xunit's own JSON events, which the language server rea | 197 of 1493 |
| 79 `3183b4d0b2` | 105 `0e6090e06a` Move the debugger agent into javatools, with the protocol as records | 870 of 3104 |
| 8 `aff745614c` | 36 `3107ff83d3` Remove the document-color prototype | 1227 (the document-color prototype) |
| 8 `aff745614c` | 387 `f574202189` Remove monikers from the language server, as neither editor uses them | 884 (the monikers) |

### 3. The LSP4IJ 0.30 series folds away

Commits 325-378 (and 392, 393, 395) move the plugin and the playbook from LSP4IJ 0.21 to 0.30.0 and then 0.30.1: a version bump each, about fifteen commits that each remove one workaround (UP01-UP77), and the playbook cases adjusted to the new version. Since the PRs go to master after 0.30.1 is out, write P7 and P12 against 0.30.1 from their first commit: the bumps become one commit, and each "Let LSP4IJ ..." commit folds into the commit that added its workaround, which then simply doesn't add it.

### 4. Mixed commits to divide by path

These commits change files outside the components of the PR they are placed in, most often a test in another component (the playbook, the server's tests of a compiler API). When the PRs are cut, divide them by path, each part going to the PR of its files, or keep such a test with the change it tests if the PR it would go to comes later:

- 5 `72089c07d9` Expose host compilation outcomes, snapshots, cancellation and cached diagnostics, in P2 (+1,699; also touches: server)
- 6 `cc6de5fdd2` Expose compilation-owned syntax and resolved semantic facts, in P2 (+2,200; also touches: server)
- 7 `826377aa97` Expose recovery, cursor fitting and declaration analysis to compiler hosts, in P3 (+5,654; also touches: server)
- 9 `b1de2edcfc` Report repository read attempts without inferring dependency failures, in P1 (+344; also touches: server)
- 10 `ca4ae6726b` Clarify tooling contracts and isolate partial AST helpers, in P2 (+3,383; also touches: intellij, playbook, server, vscode)
- 11 `0e55f9f32f` Keep unchanged repository read failures cached until file metadata changes, in P1 (+215; also touches: server)
- 15 `f782c84830` Document compiler support for the language server, in P2 (+1,345; also touches: playbook)
- 16 `b9f70d76d1` Guard code actions and renames at synthetic bodies and locked library sources, in P6 (+254; also touches: intellij)
- 17 `0d226f1e99` Restart editor-owned language servers from a project-scoped CLI, in P7 (+607; also touches: playbook, vscode)
- 18 `23aa3d771f` Group source bindings, clean up the compiler AST and share duplicated code, in P3 (+1,704; also touches: intellij, server)
- 20 `a65af3a131` Build and run with the embedded compiler in the server and both editors, in P9 (+2,902; also touches: compiler, playbook)
- 22 `b0ed7a84c9` Cover embedded build, run, debug launches and the adapter chooser in the shared playbook, in P12 (+1,165; also touches: intellij, vscode)
- 23 `e6cee48371` Keep documents current and the server responsive, and name its own diagnostics, in P4 (+1,211; also touches: intellij, playbook, vscode)
- 25 `bebe9e7ee9` Let embedded runs read console input in both editors, in P9 (+719; also touches: playbook)
- 27 `70d1f8564e` Make embedded the default build mode, chosen per editor, in P9 (+636; also touches: playbook)
- 29 `695d994729` Run programs side by side in supervised execution workers, in P9 (+1,282; also touches: playbook)
- 30 `571aed1804` Find entry methods through the module's type and pass them with their arguments, in P9 (+477; also touches: compiler)
- 31 `90a7d03240` Keep indentation while typing, and lay out switches as the XDK does, in P5 (+850; also touches: intellij, playbook, vscode)
- 34 `3ff2e8bef0` Build and run the editor's text unsaved, and report why a run cannot start, in P9 (+605; also touches: compiler, playbook)
- 35 `a9ed71ba26` Declare fields first and use plain names in the new classes, in P4 (+699; also touches: compiler, intellij, playbook, runtime)
- 37 `a1feee8963` Rename adopted properties, widen extraction, and move and rename discovered roots, in P6 (+1,270; also touches: intellij, playbook, vscode)
- 38 `0dd71149cd` Show a Run icon in IntelliJ's gutter, and build a generated project with real Gradle, in P9 (+682; also touches: playbook)
- 39 `2b3cbadc5b` End runs and workers cleanly, and measure them without waiting for the collector, in P9 (+696; also touches: compiler)
- 42 `204a0455e5` Keep the build's jars whole and its test runs focused, in P4 (+405; also touches: compiler, intellij, playbook, vscode)
- 43 `65289b5566` Take LSP4IJ from a Marketplace channel, and keep the playbooks' checks and roots clean, in P12 (+356; also touches: intellij)
- 46 `de10298597` Debug programs from VS Code and IntelliJ through the language server, in P10 (+4,010; also touches: compiler, playbook)
- 47 `fb0c6ab5da` Show a stopped frame's variables, and step over, into and out of calls, in P10 (+1,762; also touches: compiler, playbook)
- 48 `2997e6bf03` Stop at exceptions, pause a running program, and stop on entry, in P10 (+1,663; also touches: compiler, playbook)
- 49 `5dbf935aa5` Evaluate watches and hovers on paths in a stopped frame, in P10 (+677; also touches: compiler, playbook)
- 50 `4918f5ac2a` Conditional breakpoints, hit counts, logpoints and exception classes, in P10 (+1,217; also touches: compiler, playbook)
- 51 `9e5f1ced20` Evaluate expressions with operators without running the program's code, in P10 (+1,263; also touches: compiler, playbook)
- 53 `2e9c034761` Run code typed in the Debug Console on the stopped fiber, in P10 (+2,734; also touches: compiler, playbook)
- 55 `abb0b455f3` Lazy properties, hexadecimal values, paged arrays, Set Value, completions, in P10 (+3,135; also touches: compiler, playbook)
- 56 `75ca0aadef` Place breakpoints on the lines a debugged program was built from, in P10 (+636; also touches: playbook)
- 57 `ae7f5b38dc` Soak runs and debug sessions on one worker, and let finished runtimes go, in P9 (+902; also touches: compiler, playbook)
- 58 `2f664c7c89` Check Run to Cursor in both editors, in P12 (+223; also touches: server)
- 59 `bee4f93a08` Show library frames in their bundled source, every fiber, and modules, in P10 (+1,266; also touches: compiler, playbook)
- 60 `645b3041be` Step into a chosen call of the stopped line, in P10 (+704; also touches: compiler, playbook)
- 61 `d86096cf5e` Stop where a method of a name is entered, in P10 (+654; also touches: compiler, playbook)
- 62 `8bfe823fb0` Restart a stopped frame, which its caller then calls again, in P10 (+478; also touches: compiler, playbook)
- 63 `14ee61143b` Stop once a watched field of an object has changed, in P10 (+849; also touches: compiler, playbook)
- 64 `2e3bfd08a2` Check Reset Frame and function breakpoints in IntelliJ, for LSP4IJ's fixes, in P12 (+302; also touches: server)
- 65 `a5d5554348` Answer inline values with the stopped method's variables, in P10 (+459; also touches: playbook)
- 73 `c0405c64b1` Inline every use of a private member and remove it, in P6 (+496; also touches: intellij, playbook, vscode)
- 79 `3183b4d0b2` Attach the debugger to a program run with --debug, in P10 (+3,104; also touches: compiler, playbook)
- 93 `d9433b3bdd` Let the playbooks' diagnostics waits accept only a report for the current text, in P12 (+304; also touches: intellij, vscode)
- 96 `ff2345b7a5` Debug Gradle-mode runs in VS Code and IntelliJ, in P10 (+1,279; also touches: playbook)
- 101 `63c7d609e9` Continue, step or pause one fiber while the others stay stopped, in P10 (+751; also touches: compiler)
- 104 `fcfb37a177` Debug a command-line run: xtc run runs the program, which connects, in P10 (+553; also touches: playbook)
- 105 `0e6090e06a` Move the debugger agent into javatools, with the protocol as records, in P10 (+1,525; also touches: compiler, playbook)
- 108 `4e88bf3139` Run and debug a module's xunit tests from the editors, embedded, in P9 (+1,493; also touches: dap, playbook)
- 110 `852e6c2754` Run and debug Ecstasy tests from IntelliJ, in its test console, in P9 (+1,049; also touches: playbook)
- 111 `bc2df3a9ac` Run and debug tests in Gradle and command-line mode, from both editors, in P9 (+636; also touches: dap, playbook)
- 112 `f163bb3bf8` Report tests as xunit's own JSON events, which the language server reads once, in P9 (+891; also touches: dap, playbook)
- 148 `507a987a32` Let tests wait for a hang only, not for a fast machine, in P12 (+1,748; also touches: compiler, dap, intellij, runtime, server)
- 150 `3f4d542325` Record a tour of the IntelliJ plugin on a card game, checking what it shows, in P12 (+4,329; also touches: intellij)
- 154 `9e33ced34c` Remove unused imports with Organize imports, run from IntelliJ's Optimize Imports, in P7 (+518; also touches: playbook, server)
- 161 `1f40e9179d` Complete names and show a call's signature where they are typed at a line's end, in P3 (+229; also touches: server)
- 164 `a9e3266d37` Name a server's log session by the server alone, and tell a live one by its lock, in P4 (+264; also touches: intellij)
- 166 `ad91cf3bfc` Make SessionDebuggerTest independent of how its threads are scheduled, in P10 (+221; also touches: compiler)
- 171 `e84f8f15df` Prove only the code actions a request asks for, and share a revision's proofs, in P6 (+726; also touches: intellij)
- 174 `ad989a1311` Let a debugger condition name an enum value by its enumeration, in P10 (+242; also touches: compiler)
- 178 `a6f858977b` Let xtc test, run and build take a project's test module with its modules, in P9 (+296; also touches: compiler)
- 191 `a923fa71f2` Get a closed file's errors to IntelliJ from the server's workspace report, in P7 (+910; also touches: playbook, vscode)
- 194 `8ab9d8e592` Find a test's hang by the CPU it stops using, not by an hour on the clock, in P12 (+2,369; also touches: compiler, dap, intellij, runtime, server)
- 203 `58f3c222dd` Wait for LSP4IJ's automatic code action answers only a budget, in P6 (+381; also touches: intellij)
- 229 `95491ed6b5` Check the plugin's features through the IntelliJ tour, and detect its hangs from the IDE's state, in P12 (+4,913; also touches: intellij)
- 230 `aeaf1b6384` Compose the tours' video from their recorded clips, each step from a run where it passed, in P12 (+298; also touches: intellij)
- 240 `d39d067024` Fail the playbooks' diagnostics waits once their reports are final, in P12 (+262; also touches: vscode)
- 241 `02a60d250f` Add playbook cases X342-X349 for xunit tests, in both editors, in P12 (+875; also touches: vscode)
- 243 `6d282c7de4` Record a tour of the VS Code extension that checks what it shows, in P12 (+5,393; also touches: vscode)
- 274 `6f78103d1f` Navigate the XDK's library sources: definitions from their names, frames at their methods, in P11 (+302; also touches: dap)
- 278 `53fe0bfc7c` Compile an opened XDK source with its whole library, for navigation in all of it, in P11 (+467; also touches: intellij, vscode)
- 309 `d3771df4f7` Drive IntelliJ 2026.3 from the playbook, while the plugin still builds against 2026.2.3, in P12 (+342; also touches: intellij)
- 319 `6a7311869f` Wait in the VS Code playbook until the server has heard of a case's changes on disk, in P12 (+243; also touches: server)
- 388 `7c38a4e9f6` Show Got It tooltips in IntelliJ when the server starts with Tree-sitter and when it stops unexpectedly, in P7 (+218; also touches: playbook)

76 commits of 200 added lines or more; smaller mixed commits divide the same way.
- 400 `9add066122` Show an Ecstasy hover that takes LSP4IJ 0.30.1 longer than 500 ms in Quick Documentation (UP82), in P7 (+272; also touches: playbook)
- 409 `af424be34c` Run a module's Gradle tasks in its own project in VS Code, which reaches a composite's included builds (#774), in P9 (+114; also touches: playbook)
- 414 `41741d6460` Add an editor setting for whether the workspace's own modules replace bundled XDK libraries, in P9 (+55; also touches: playbook)
- 420 `1edca6b052` Choose how the language server's JVM uses memory: the JVM's default or a set maximum, or adaptive, in P7 (+141; also touches: playbook, server, vscode)
- 421 `c0fec909ae` Keep a replaced library to the workspace folder that replaces it, so a window's other projects build embedded, in P9 (+220; also touches: playbook)
- 422 `25972b26e1` Show the embedded compiler as not available where the project's own modules replace bundled libraries, in P9 (+133; also touches: playbook)
- 423 `226f8910a4` Add a user guide for the Ecstasy language tooling, with screenshots from both editor tours, in P13 (+754; also touches: intellij, vscode)
- 424 `f459f3a3ce` Put every Ecstasy settings page of the IntelliJ plugin under Languages & Frameworks \| Ecstasy, in P7 (+277; also touches: playbook, server)
- 425 `aa8905a997` Make the user guide's screenshots from tagged tour steps, rebuilt by guide.py from any tour run, in P13 (+193; also touches: intellij, playbook)
- 426 `01727b885e` Fit IntelliJ's Language Service and Server Runtime pages to the Settings dialog, and show both in the user guide, in P7 (+73; also touches: playbook)
- 427 `39aead7ae6` Rerun the failed tests of Run 'All Ecstasy Tests' in IntelliJ, each module's in turn with only its own, in P9 (+447; also touches: playbook)
- 428 `2062ecc592` Show IntelliJ and VS Code side by side in the user guide wherever both tours show the feature, in P13 (+251; also touches: playbook)
- 429 `69e854daef` Move the user guide into lang/doc/user-guide, with its screenshots in images, in P13 (+996; also touches: intellij, playbook, vscode)
- 430 `6595ad9e93` Let a debug launch or attach set how long evaluations and lazy values may run, in P10 (+716; also touches: playbook)
- 431 `e159be52f2` Say that gradle.properties leaves the lang build flags off, and pass them in the playbook container's gradle mode, in P12 (+5; also touches: build, intellij)
- 432 `f31ee6a807` Rerun the failed tests of Run 'All Ecstasy Tests' in Gradle mode, each module's in its own project's testXtc, in P9 (+485; also touches: playbook)
- 434 `ce4731ceb5` Give testing its own chapter in the user guide: write, find, run, read, rerun, debug, build modes, troubleshooting, in P13 (+125; also touches: playbook)
- 435 `f46e46384b` Say, when a rename or safe delete changes a public declaration, that modules outside the workspace are not changed, in P6 (+589; also touches: intellij, playbook, vscode)
- 440 `1fcfb83c11` Bind a local or parameter used for its formal type, as in t1.DataType, to its declaration, in P5 (+110; also touches: javatools)
- 442 `5f50373ded` Bind the names of a method's multiple return values to the values they declare, in P5 (+65; also touches: javatools)
- 443 `8fc4579095` Bind this in a lazy property's calc() and super in a method reference to what they name, in P5 (+147; also touches: javatools)
- 444 `35b7be75db` Say, when a file move or rename or a plain rename changes a public declaration, that modules outside the workspace are not changed, in P6 (+275; also touches: playbook)
- 453 `5bb8017d3b` Keep the initializer facts of a property declared in a loop's body, such as a static local, in P5 (+47; also touches: javatools)
- 459 `ed4bd9928d` Digest the API of each declaration of a module apart (DeclarationDigests), in P11 (+622; also touches: javatools)
- 461 `85bcc66bba` Keep diagnostics working when a restart opens another server's library copy again, in P11 (+294; also touches: playbook)
- 463 `440e3bd77e` Run embedded programs with their Gradle project's xtcRun and xtcTest settings, and say so in both editors, in P9 (+1,453; also touches: playbook)
- 466 `4a3601fe04` Link DeclarationDigests' Javadoc to XvmStructure.registerConstants, which javadoc could not find as its own, in P11 (+1; also touches: javatools)
- 468 `381f4e9243` Split the user guide into a landing page, one page per chapter, and features and shortcuts pages, in P13 (+1,264; also touches: intellij)
- 469 `39a9f5e1bb` Keep each language server's whole trace in playbook runs, with what each diagnostic pull answered, in P12 (+141; also touches: intellij, server)
- 489 `1c135fbb16` Compress the playbook runs' traces once a run ends, and keep whole traces only for failures and the newest passing run, in P12 (+367; also touches: build, intellij, vscode)
- 507 `cfe14ce095` Keep the cause of a refused settings change, undo or range format, which detekt found swallowed, in P13 (+17; also touches: intellij, server)
- 508 `efd4faf5f2` Fix detekt's small findings in the language server: an unused parameter, an empty flush, shadowed its, range loops, in P13 (+16; also touches: server)
- 509 `2592fd108f` Narrow two of the 55 catch-alls that detekt found in lang's main code, and keep the rest, which are deliberate, in P13 (+2; also touches: server)
- 510 `7b79b98173` Share the IntelliJ plugin's duplicated action and Enter-repair code: XtcProjectAction, blockSplit and repair, in P13 (+60; also touches: intellij)
- 511 `03c28c39ca` Share the language server's location requests and edit conversion, and say the semantic tokens setting once, in P13 (+32; also touches: server)
- 512 `d2db02b3de` Share the tree-sitter code's duplicated helpers: shorthand properties, typed declarations, a template's end, in P13 (+40; also touches: server)
- 513 `e3f41c6ced` Share the compiler adapter's duplicated refactoring code: a source's plan and edit, a removal, a module's alias, in P13 (+68; also touches: server)
- 515 `5a7c57ccc5` Build the extension's invalid-settings message once, and offer a Gradle build's Test and Clean tasks once for either build mode, in P13 (+7; also touches: vscode)
- 516 `b26a07f6b4` Share the language server's cancellation-owning future and its formatter's parenthesis search, in P13 (+23; also touches: server)
- 519 `98846e8acd` Run as many playbook containers at once as the engine's memory holds, each slot with its own lock and work volume, in P12 (+57; also touches: intellij)
- 520 `2b67255ba3` Give each playbook container slot its own Gradle and Maven volumes, which two containers can't share, in P12 (+14; also touches: intellij)
- 523 `03a90e8102` Fit playbook container runs to a smaller machine: a run's memory at most the machine's, and slots by CPUs too, in P12 (+23; also touches: intellij)
- 527 `572dc0c55a` Find the plugin's Call Hierarchy browser in playbook case X39, which UP88's workaround renamed, in P7 (+10; also touches: playbook)
- 529 `73437726b7` Slow the tour videos down for a viewer to follow: clips at a third of their speed, longer holds and reading times, in P12 (+15; also touches: intellij)
- 530 `69a61e2f1a` Add lang/protocol, the module the IntelliJ plugin and the servers share, with xunit's TestEvent, in P4 (+285; also touches: dap, intellij)
- 531 `0697bc9e41` Move the xtc/ extension's interfaces and types into lang/protocol, as the server puts them on the wire, in P4 (+1,129; also touches: dap, intellij, playbook)
- 532 `52df7bd2c4` Share the xtc.* keys and a build's summary text through lang/protocol, in P4 (+188; also touches: intellij, playbook)
- 533 `db2959da33` Share the compiler's library settings through lang/protocol: their shape and how a path names a file, in P4 (+224; also touches: intellij)
- 540 `94ec80da37` Launch XtcDebugServerTest's session through shared helpers instead of repeating the steps, in P12 (+52; also touches: dap)
- 542 `055d8b52cf` Share the plugin unit tests' disk files, connection, waits and opens through LightEditor, in P12 (+125; also touches: intellij)
- 543 `a019a5cd7b` Start the lsp-server run tests' debug sessions through one fixture instead of copying the setup, in P12 (+201; also touches: server)
- 544 `61898a2e94` Share the lsp-server adapter tests' source writer and text edit application, in P12 (+190; also touches: server)
- 545 `16f93e7730` Share the embedding's incomplete analysis in the header tests, and merge their identical cases, in P12 (+137; also touches: server)
- 546 `7b6229b5c8` Shorten the code action tests with the shared edits and per-class helpers, in P12 (+81; also touches: server)
- 547 `f52f506043` Share an adapter with a module compile hook among the tests that count or hold compiles, in P12 (+84; also touches: server)
- 548 `3385be52c0` Share the rename tests' App.x workspace, rename-at-offset and library/consumer fixtures, in P12 (+121; also touches: server)
- 549 `1288e0b87e` Merge FormattingConfigRoundTripTest's mock clients and server setup, in P12 (+48; also touches: server)
- 550 `4901f5d515` Apply the missing member, extraction and initializer tests' edits with the shared apply, in P12 (+7; also touches: server)
- 551 `15534c7a95` Check XdkMemberUseTrackerTest's renames of foo through one helper, in P12 (+36; also touches: server)
- 552 `58f33adc60` Share the marker comment position of the navigation, lookup and occurrence tests, in P12 (+77; also touches: server)
- 553 `5a11470e4f` Fix the ten detekt findings the test deduplication brought: a named analysis, two commented overrides, TestConsole's file, in P12 (+91; also touches: server)
- 554 `a0404684d5` Let the IntelliJ plugin's Compiler settings page open when the library settings hold a key it doesn't know, in P4 (+31; also touches: intellij)
- 562 `3d23fde1b1` Refill doc and block comment paragraphs that run past the margin, with a wrapComments formatting setting (K7), in P5 (+677; also touches: intellij, vscode)
- 563 `84d32b349b` Say, when a rename leaves string literals and comments that spell the old name, how many and where, in P6 (+232; also touches: playbook)
- 564 `b0406c9126` Give each playbook container slot its own /out, so that one checkout's runs in two slots keep each other's recording, in P12 (+10; also touches: intellij)
- 565 `b861367c21` Terminate the extension's tasks also when the terminate comes before VS Code has started them, in P9 (+91; also touches: playbook)
- 569 `ccfcee5a75` Build the playbook container's XDK first when the slot's build is of other sources than the checkout's, in P12 (+85; also touches: build, intellij)
- 570 `a48f847110` Let playbook container runs take the first free slot, in the order they asked, instead of their checkout's slot, in P12 (+123; also touches: intellij)
- 585 `3814e2eb35` Find the XDK's declarations in Go to Symbol in Workspace, after the workspace's own, so that X356 passes in both editors, in P11 (+263; also touches: playbook)
- 587 `2dd855a017` Press Ctrl+Alt+X, B and Ctrl+Alt+X, R as keys in both editor tours, and check what each does, in P12 (+79; also touches: build)
- 597 `902eb16576` Remove the Gradle caches and wrappers of other Gradle versions from a container slot before its run, in P12 (+16; also touches: intellij)
- 599 `634e3bb0d8` Make lang's three copies of Awaiting.kt one test fixture, org.xvm.testing's, in a new project, lang/test-support, in P12 (+252; also touches: build, dap, intellij, server)
- 600 `c8902f0d42` Say in VS Code why a rename is refused, as IntelliJ's plugin does, instead of VS Code's "No result.", in P6 (+101; also touches: playbook, vscode)
- 606 `c8da8faa54` Copy back only the VS Code runs that a container made, not every run its slot's work volume keeps, in P12 (+27; also touches: intellij)
- 607 `9e9207f996` Answer a rename that can't be proven, or that a change overtook, for what it is, and let a cancel reach a plain rename's proof, in P6 (+584; also touches: intellij, playbook, vscode)
- 609 `eb4f8c30c8` Show nothing in IntelliJ for a rename that the user cancels, not "Rename failed: null", in P6 (+33; also touches: intellij)
- 610 `04608ba925` Ask the server again for a move's edits when a document's release cancelled or overtook its proof, not move without them, in P8 (+74; also touches: playbook)
- 615 `4474081595` Run the server's suites before a full VS Code playbook run only when asked, and print the icon task's files only on request, in P12 (+19; also touches: vscode)
- 616 `02d1b74730` Drop the IntelliJ plugin's own save of the closed documents a rename changes, which LSP4IJ 0.30.1 does (UP21), in P7 (+37; also touches: playbook)
- 617 `d9afd6ffe4` Give the playbook container a session bus and a stand-in system bus, so VS Code's Chromium stops logging D-Bus errors, in P12 (+14; also touches: intellij)
- 621 `8db2e2f761` Run the IntelliJ playbook's harness tests in a category of their own, first in every playbook and tour run, in P12 (+30; also touches: intellij)
- 627 `b3a053b3b4` Let a rename or a move in VS Code outlast the release of a document whose text its file has, as the server's proof does, in P6 (+48; also touches: playbook, vscode)
- 629 `f735d8bc7e` Give the editor the keyboard in VS Code's playbook again until it takes, and wait for the workbench's widgets while it works, not for fixed seconds, in P12 (+318; also touches: vscode)
- 631 `4cfb2811e2` Report a VS Code playbook case that fails with a known host bug's exact symptom as a known host failure, apart, and leave the run green, in P12 (+155; also touches: build)
- 632 `ed34feab7b` Run VS Code's playbook and tour harness tests in a group of their own, first in every playbook and tour run, not in the extension suite, in P12 (+167; also touches: vscode)
- 635 `a319411350` Read .editorconfig files in IntelliJ only while IntelliJ applies them itself, as its EditorConfig switch says, in P5 (+142; also touches: intellij)
- 637 `6c319b2c9c` Apply a file's end_of_line from .editorconfig in VS Code's Format Document, which no formatting edit can do, in P5 (+93; also touches: build, playbook, vscode)
- 638 `ff7537177d` Keep the lines between IntelliJ's formatter markers as they are, and read the wiki's continuation_indent_size too, in P5 (+421; also touches: intellij, vscode)
- 639 `4f7061b9a3` Pad the aligned Markdown tables under lang/ so their columns line up again, in P13 (+101; also touches: vscode)
- 641 `d3f2985a85` Refuse embedded builds and runs of a project on another XDK, and tell the editors which folders build with Gradle and why, in P9 (+663; also touches: build)
- 642 `1112b4f9e7` Build a folder on another XDK with Gradle in both editors, and say which XDK it builds with, in P9 (+315; also touches: playbook)
- 646 `de5a2e4c5b` Answer a file move that can't be proven, or that a change overtook, for what it is, as a rename answers, and show its reason in both editors, in P6 (+394; also touches: build, intellij, playbook, vscode)
- 649 `969aac499e` Run a module's Gradle tasks in its own folder's Gradle build in a VS Code window of several folders, in P9 (+119; also touches: playbook)
- 650 `c415b71acb` Add X361–X366 to the VS Code playbook, in P12 (+391; also touches: vscode)
- 652 `c96dde0cc3` Run an included build's Gradle tasks in VS Code from the build that includes it, as its imported model says, in P9 (+274; also touches: playbook)
- 653 `fa6a147bc4` Ask which folder's build runs Run Module's module when no folder holds it, in a VS Code window of several folders, in P9 (+68; also touches: playbook)
- 654 `ccdc10e0f9` Give VS Code's notice that a folder builds with Gradle once a session for each folder while it is in the window, in P9 (+80; also touches: playbook)
- 656 `8e6593ef51` Give an Ecstasy file .editorconfig's end_of_line at IntelliJ's Reformat Code, and check X363's unchanged formats through it, in P5 (+165; also touches: intellij, playbook)
- 664 `fa1e8c6168` Keep a rename's proof current through a document opened with its file's text or deleted before the request, in P6 (+217; also touches: intellij)
- 665 `19d90ec8ee` Refuse a rename whose edit reaches a document with unsaved changes that the server never read, saved since or not, in P6 (+72; also touches: intellij)
- 669 `4b6c5d9a1d` Write the narration of the IntelliJ and VS Code tours, a paragraph per section and step, in P12 (+1,137; also touches: intellij)
- 670 `056397238c` Narrate editor tours with local voices and synchronized subtitles, in P12 (+628; also touches: intellij)
- 671 `ca3a578abd` Count xtc/endOfLine among the server's xtc messages in the plugin's protocol endpoints test, in P5 (+1; also touches: intellij)
- 672 `2f51edb7e7` Prove each edit of a rename or a move against the text the server computed it from, by its hash, in P6 (+683; also touches: build, intellij, playbook, vscode)
- 679 `c932083f8c` Name the commit and branch of each XDK in the reason that a project on another XDK builds with Gradle, in P9 (+205; also touches: playbook)
- 682 `276d1e15e3` Test the line separator that XtcFormattingService gives a file on its synchronous path, on save and headless, in P5 (+164; also touches: intellij)
- 684 `181df0f3ba` Walk what the language server's caches hold, on request, as xtc/heapReport, with an IntelliJ action and a VS Code command, in P4 (+1,145; also touches: intellij, playbook, vscode)
- 685 `b255894ae8` Dump the language server's heap on request and analyze the dump in a JVM of its own, by the same roots as the cache walk, in P4 (+2,031; also touches: intellij, playbook, vscode)
- 691 `82cc6d000c` Show the heap dump's progress in both editors, and the server's reason when a heap report is refused, in P4 (+140; also touches: intellij, playbook, vscode)
- 695 `25d76fe929` Verify the IntelliJ plugin offline against the catalog's IDEs and LSP4IJ, in P7 (+48; also touches: build)
- 696 `fb38d09f20` Pin the Plugin Verifier and the Marketplace ZIP Signer in the version catalog, in P7 (+6; also touches: build)
- 697 `32c8a92013` Install the LSP4IJ that the build uses with installPlugin, in place of a newer one too, in P7 (+114; also touches: build)

## Splitting commit 8

| Goes to | Main lines | Test lines | What |
|---|---|---|---|
| P4 | 15,525 | 24,972 | server/, the adapter core (XdkAdapter, sources, discovery, build model, dispatch), Tree-sitter, mock, util, index, the DSL and Tree-sitter builds, the server README |
| P5 | 5,222 | 4,711 | the semantic model and the read-only features' adapter files and tests |
| P6 | 6,045 | 8,251 | the refactoring and code action adapter files and tests |
| P7 | 6,443 | 2,216 | intellij-plugin src/main and src/test (not dap/ or run/) |
| P8 | 2,282 | 0 | vscode-extension src (not its tests) |
| P9 | 13 | 0 | the run/ packages |
| P10 | 21 | 0 | the debug and dap packages |
| P11 | 377 | 100 | XdkLibrarySources and XdkAttachedSources |
| P12 | 504 | 31,920 | the IntelliJ playbook and probes, the VS Code tests, the scenarios, the manual test plan, scripts |
| P13 | 319 | 121 | build logic and root files |
| dropped | 311 | 0 | XdkColorPrototype and XdkMonikers: leave them out (36 and 387 delete them, and about 1,800 more lines of their tests and wiring) |

The division is by file; inside XdkAdapter.kt, the largest file (2,448 lines), all of it goes to P4, which the later PRs build on. Cut so, each PR compiles on the one before it, but that has to be checked commit by commit.

## Topic P1: Compiler diagnostics: the error-listener contract and repository read failures

**Scope.** javatools: every report goes to an explicit ErrorListener, with a reason for silence; parser and validation listeners scoped and restored; module repository read failures kept, cached and reported.

**Builds on** master. **Commits:** 12 now, about 3 after squashing. **Added lines:** 2,945 main, 2,949 tests.

| Join into | Commits | Why |
|---|---|---|
| Keep, cache and report module repository read failures | 1 `458612b98f` Preserve module repository read failures without blocking usable candidates<br>9 `b1de2edcfc` Report repository read attempts without inferring dependency failures<br>11 `0e55f9f32f` Keep unchanged repository read failures cached until file metadata changes | Three steps of one change to ModuleRepository's failure handling: preserve the failures, report the attempts without inferring dependency failures, keep them cached until file metadata changes. |
| Require explicit error listeners, separate reporting from abort policy | 2 `5bd9c575fe` Separate diagnostic reporting from listener abort policy<br>3 `5fd5d59271` Require explicit compiler listeners and reasons for silence<br>4 `42e4c6dc29` Scope parser diagnostics and restore validation listeners on every exit<br>19 `ea599001ec` Route repository and runtime reports through error listeners<br>41 `61afe08a2c` Stop the lexer at a source's end and keep diagnostics that only look like duplicates<br>464 `4bef9fbd69` Drop TypeConstant's import of Silence.PROBE, whose only use went with getJitICType()<br>465 `613e242cac` Say silent(PROBE) at each newable check of #803's JIT code, and drop the helper that chose a listener for them | One contract change (ErrorListener) made over five commits: separate reporting from abort, require listeners and reasons for silence, scope parser diagnostics, route repository and runtime reports, and the lexer fix that the new duplicate check exposed. |
| Regression tests for diagnostics, embedding, cancellation and duplicate types | 384 `e47014fb66` Add errs' regression tests for compiler diagnostics, embedding, cancellation and duplicate types<br>386 `addb2b1ea5` Check duplicate source types through the command line, and implicitly abstract classes, in manualTests | Tests of the behaviour above, added later from errs; put them with the change they test. The embedding and cancellation test classes of 384 belong to P2 instead: split 384 by test class. |

## Topic P2: Compiler host API: compilation outcomes, snapshots, syntax and semantic facts

**Scope.** javatools api and compiler: compilation outcomes, snapshots, cancellation and cached diagnostics for hosts; compilation-owned syntax and resolved semantic facts; doc comments kept on structures.

**Builds on** P1. **Commits:** 8 now, about 4 after squashing. **Added lines:** 5,832 main, 3,116 tests.

| Join into | Commits | Why |
|---|---|---|
| A spare key per thread in the hasher map | 196 `2a855f0f5e` Give each thread its own spare key for a hasher map's lookups | A thread-safety fix that concurrent compiler hosts need; keep as its own commit. |
| Expose host compilation outcomes, snapshots, cancellation and cached diagnostics | 5 `72089c07d9` Expose host compilation outcomes, snapshots, cancellation and cached diagnostics<br>160 `be711c34fd` Report every class's errors from an embedded compile, not only the first's | 160 completes 5: an embedded compile reports every class's errors, not only the first's. |
| Expose compilation-owned syntax and resolved semantic facts | 6 `cc6de5fdd2` Expose compilation-owned syntax and resolved semantic facts<br>10 `ca4ae6726b` Clarify tooling contracts and isolate partial AST helpers<br>12 `c171333225` Verify compiler output without binary AST dependencies<br>115 `52fdf5748a` Keep the doc comments of properties and methods on their structures | The facts API (6), its contracts and partial-AST helpers (10), the output check without binary AST dependencies (12) and the doc comments kept on structures for hover (115) are one API surface. |
| Document compiler support for the language server | 15 `f782c84830` Document compiler support for the language server | Keep as the PR's documentation commit, or fold into the group above. |

## Topic P3: Compiler analysis of incomplete source: recovery, cursor fitting, declarations

**Scope.** javatools compiler: recovery, cursor fitting and declaration analysis for editors, with the completion fixes at a line's end and the AST cleanup.

**Builds on** P2. **Commits:** 6 now, about 2 after squashing. **Added lines:** 5,708 main, 2,022 tests.

| Join into | Commits | Why |
|---|---|---|
| Expose recovery, cursor fitting and declaration analysis to compiler hosts | 7 `826377aa97` Expose recovery, cursor fitting and declaration analysis to compiler hosts<br>131 `af64087d09` Complete a member access typed at the end of a line<br>144 `fe6cac0e2e` Complete a member with the cursor right after its dot<br>161 `1f40e9179d` Complete names and show a call's signature where they are typed at a line's end<br>385 `42319502f6` Ask testFit's TypeInfo of a conversion as a probe, not with the runtime's silent form | 131, 144 and 161 fix the same cursor-fitting cases (a member access or a name typed at a line's end, the cursor right after a dot) that 7 introduced; 385 makes testFit's probe silent, also 7's code. |
| Group source bindings and clean up the compiler AST | 18 `23aa3d771f` Group source bindings, clean up the compiler AST and share duplicated code | Mixed commit: keep its compiler part here; its language server and IntelliJ parts go with P4 and P7. |

## Topic P4: Language server core: protocol, document sync, compile pipeline, discovery, diagnostics

**Scope.** lsp-server: the server and its text document service, document synchronization, the compiler adapter's compile queue, workspace discovery and build model, diagnostics (push and workspace pull), server status, the Tree-sitter and mock adapters, and the test tiers. Commit 8's server/, util/, index/, lexer/, treesitter/, mock/ and the adapter core (XdkAdapter, XdkSources, XdkSourceModule, XdkWorkspaceDiscovery, XdkBuildModel, XdkDependency, CompilerDispatch, CompilerQueueTrace, XdkAst, XdkLexical) with their tests. Large: review it as P4a (the server, its protocol and document synchronization, Tree-sitter and the mock adapter: commit 8's server/ and the groups on documents, status and tests) and P4b (the compiler adapter's core: compiling, discovery, diagnostics and workspace pulls).

**Builds on** P3. **Commits:** 74 now, about 16 after squashing. **Added lines:** 25,951 main, 32,185 tests.

| Join into | Commits | Why |
|---|---|---|
| Server tests that check what they claim, not how long they wait | 81 `07dc43187c` Let XdkLanguageServerTest's pending analyses publish before finish() returns<br>82 `c61a65da80` Drop the sleeps FormattingConfigRoundTripTest takes before reading a stored reply<br>83 `04e7215840` Let two run tests check what they claim instead of how long they wait<br>301 `bf13552867` Make the retention test's cancellations and the library content test's refresh check independent of timing<br>556 `276b0f042a` Read XdkPullDiagnosticsTest's traced answers in the order their queries came, not the order their ends were written | Four fixes of timing in existing tests: fold each into the test it fixes. |
| Integrate compiler-backed language support (split by package, see below) | 8 `aff745614c` Integrate compiler-backed language support with IntelliJ and VS Code<br>36 `3107ff83d3` Remove the document-color prototype<br>266 `87034002ce` Remove the unused xtc/runnableTargets request<br>387 `f574202189` Remove monikers from the language server, as neither editor uses them | Commit 8 is 109,353 added lines and cannot be reviewed as one commit. Split it by package across P4-P8 and P12 (see "Splitting commit 8"). 36 deletes the document-color prototype (1,227 of 8's lines), 387 the monikers (884 lines) and 266 the unused xtc/runnableTargets request: leave that code out of the split instead of adding and removing it. |
| Keep documents current and the server responsive | 23 `e6cee48371` Keep documents current and the server responsive, and name its own diagnostics<br>28 `e53e66a518` Judge file events against a running analysis and apply them in order<br>92 `7cc214bad7` Analyze again an open document whose analysis was retired without a replacement<br>184 `a440c0af81` Answer requests that a restarted client sends while it opens its files again<br>534 `f30af2f2b4` Answer xtc/tests when a document's close retires the compile it waits for (X342)<br>535 `8b3ec7490b` Keep listed code actions resolvable across a close that leaves a document's text as on disk<br>584 `0f7bf4e208` Answer Find References again when documents only opened or closed while it ran, not with the cancellation that showed X251 none<br>625 `c027168e6e` End no workspace request when the editor releases a document outside the graph, or closes one the server does not have open<br>626 `55203f0365` Pull a workspace document's diagnostics without waiting for a library source's compile, which Go to Definition starts<br>628 `2c04410a51` End no workspace request when VS Code releases a library's source that Go to Definition opened<br>644 `cb37a6f76c` Keep workspace requests and analyses through the close or open of a graph member with its file's text<br>645 `c2385ccc40` Answer a request whose work the server retired for a change with ContentModified, and a document's diagnostic pull with a cancellation<br>658 `b6fa3efe34` Let the queries on a module's compile go on when a member's open with its file's text replaces that compile<br>659 `f24f09b775` Keep a document's own requests through its release or its open with its file's text, and say in ContentModified what overtook a request<br>660 `cd75345d80` Let a request share a pending graph query that asks what it asks of the same inputs, instead of taking its place<br>661 `25543c73e5` Test that a shared graph query ends only with its last request, and end a closed file's query that no analysis answers<br>668 `9f02c79f2c` Test that a watcher's creation and deletion of a closed member come and go in the workspace's pull, in and out of the graph<br>673 `4e13567506` Recheck the sources of open modules outside the graph at each workspace pull, for a change that no watcher reported | One concern, document currency and analysis scheduling: keep documents current (23), judge file events against a running analysis (28), re-analyze a retired document (92), answer a restarted client while it reopens its files (184). |
| Workspace diagnostic pulls | 201 `2c82818ae3` Answer an idle client's workspace pull of an unchanged graph without a job<br>210 `5bf33da8e5` List a closed test module's tests from the workspace pull's compile<br>237 `2c979eaf13` Clear a deleted file's diagnostics in the next workspace pull<br>248 `c9986bb8ac` Clear a removed file's report once in workspace pulls that name its result ID<br>289 `ac9c36d9c8` Make a test added to an open test module a new report of its own diagnostic pull | The workspace pull's behaviour, fixed case by case: an unchanged graph without a job, a closed test module's tests, a deleted or removed file's report cleared once, a test added to an open module. |
| Report what the server is still doing | 208 `59c9eb6203` Say which requests the language server is still answering, and which diagnostics it has still to report<br>226 `8eb92e9e3f` Answer xtc/busy with the server's open requests and its compiler's jobs<br>298 `3349d9de23` Report the server's heap after collections and its compile queue's waits in xtc/languageServiceStatus | xtc/busy, the open requests and diagnostics still to report, the heap and compile queue in xtc/languageServiceStatus: one status feature built in three steps. |
| Isolate the LSP test workers and split them into tiers | 13 `b8586ff156` Isolate parallel LSP test workers and keep CI and lint checks clean<br>138 `80f7209327` Split the LSP tests into a fast default tier and complete runs<br>143 `910bf1dcd0` Let the compiler-consumer gate accept the default tier's later cases | Test infrastructure of the server: parallel workers, the fast default tier and the CI gate that accepts it. |
| Style and concurrency fixes of the new classes | 35 `a9ed71ba26` Declare fields first and use plain names in the new classes<br>95 `9ceb40cbda` Spell XtcTextDocumentService's analyze and analyzeOne the American way<br>109 `330e3595ce` Compile a closure as a fold, without mutable accumulators<br>137 `ce693d8ca0` Name the properties that hold behavior or mutable state in camel case<br>44 `a85a5c739c` Synchronize the semantic token history that concurrent queries share<br>163 `d24462aee9` Copy a concurrent map's entries without failing when one goes meanwhile | Fold each into the commit that introduced the code it fixes (mostly commit 8): fields first and plain names, American spelling, a closure as a fold, camel case, and two concurrency fixes. |
| Keep the build's jars whole and fail on compiler warnings | 42 `204a0455e5` Keep the build's jars whole and its test runs focused<br>97 `ede8819d77` Fail the lang build on compiler warnings, and fix the ten it had | Build hygiene of the lang build. |
| Time and heap logs of the server's work | 418 `641728aeee` Log each project query's and each compile's time and heap<br>419 `459aa7a4a8` Log what the server did in each minute in which it worked, and over its session<br>684 `181df0f3ba` Walk what the language server's caches hold, on request, as xtc/heapReport, with an IntelliJ action and a VS Code command<br>685 `b255894ae8` Dump the language server's heap on request and analyze the dump in a JVM of its own, by the same roots as the cache walk<br>686 `b237ff5a64` Leave the dump's description of its roots and weak references out of the dump's dominator tree, so that retained sizes hold<br>687 `8f37c3c450` Keep heap dumps and reports out of the server's support bundle, and delete a closed session's dumps at once<br>688 `49b1ef9317` End a heap dump's analysis with the server, take one dump at a time where it fits, and name every failure<br>689 `b1e8942075` Bound the cache walk's table rather than its work, report the compiler's singleton, and clear detekt's findings<br>690 `348f99e400` Harden the heap dump's parser, keep its state private, and check the javatools fields the analysis reads by name<br>691 `82cc6d000c` Show the heap dump's progress in both editors, and the server's reason when a heap report is refused<br>692 `f7023e7ae5` Measure the language server's memory for workspaces of N modules with a probe run on request<br>693 `c8ab5de882` Keep a module analysis' document URIs as a copy, so that the build cache keeps no compile<br>694 `046a1ef23a` Keep an outline of each document's tree in its analysis, so that the analysis keeps no compile<br>699 `11cb81a495` Read a typeless type parameter's extent from the compiler, now that errs has #836 | the server's own logs of what each compile, query and minute of work cost; 684-691 add its heap report on request (xtc/heapReport), a walk of what its caches hold and a dump of its heap analyzed in a JVM of its own by the same roots, from an IntelliJ action and a VS Code command, kept out of its support bundle; 692-694 add a memory probe run on request, and keep no compile in the build cache or in an analysis, which the heap report's dumps found; 699 reads a typeless type parameter's extent from the compiler, with #836 on master, in place of 694's workaround |
| Trace less: one end per request, answers only when changed, one start and end per discovery | 490 `647fb23c97` Trace a request and its query as a start and one end that carries the phases' times, in place of an event per phase<br>491 `b824c23daf` Trace a pull's answer at DEBUG only when it differs from the document's previous one, and name related reports by count<br>492 `34ea2342f7` Trace a source discovery as a start and one end with its parses' count and times, and each parse only at DEBUG | the INFO trace keeps a start and one end with the phases' times; DEBUG keeps the phases and writes a pull's answer only when it differs |
| One xtc/ protocol, shared by the plugin and the servers: lang/protocol | 530 `69a61e2f1a` Add lang/protocol, the module the IntelliJ plugin and the servers share, with xunit's TestEvent<br>531 `0697bc9e41` Move the xtc/ extension's interfaces and types into lang/protocol, as the server puts them on the wire<br>532 `52df7bd2c4` Share the xtc.* keys and a build's summary text through lang/protocol<br>533 `db2959da33` Share the compiler's library settings through lang/protocol: their shape and how a path names a file<br>554 `a0404684d5` Let the IntelliJ plugin's Compiler settings page open when the library settings hold a key it doesn't know | the plugin and the servers each kept their own copy of the xtc/ extension's interfaces and wire types, TestEvent, the xtc.* keys, a build's summary text and the library settings, and the copies had drifted; lang/protocol is the one copy (compileOnly on LSP4J and Gson), which the plugin ships as its own jar; 554 lets the plugin's Compiler page open when the library settings hold a key it doesn't know |

Kept as they are:

- 24 `ab5fae1cb0` Stop advertising features that do not work, and warn when Tree-sitter falls back to the Mock adapter
- 164 `a9e3266d37` Name a server's log session by the server alone, and tell a live one by its lock
- 172 `8b5afb4def` Keep the execution trace's events out of stderr and server.log
- 173 `4b30170251` Let one source that discovery cannot read cost only itself
- 180 `0613cee562` Keep a project's module, source and library order the same in every JVM
- 261 `f9c6de1c06` Keep prepareLibraryPlaybook's JVM to SLF4J's warnings

## Topic P5: Language server: semantic model and read-only editor features

**Scope.** lsp-server: the semantic model (SemanticModelBuilder, SemanticModel, PartialSemanticModel), cursor queries, hover, definition, references, symbols, semantic tokens, folding, inlay hints, code lens, completion, signature help, linked editing and formatting.

**Builds on** P4. **Commits:** 46 now, about 8 after squashing. **Added lines:** 7,623 main, 8,284 tests.

| Join into | Commits | Why |
|---|---|---|
| Completion: keywords, types of other modules with their import, method calls | 134 `f7faf09c56` Complete with the language model's keywords and built-in types<br>162 `8e4e19d7ba` Complete a type of another module where a statement starts, with its import<br>185 `da647b8caf` Insert a method's call when its completion is chosen | Three completion features of the same provider. |
| Hover, inlay hint and code lens presentation fixes | 132 `4abc916471` Name a type by what it is when hovering its name<br>156 `1efab496c2` Give a constructor's finally block no references lens of its own<br>157 `80fbdde4ef` Name an inferred local's type in its hint as the source names it | Small presentation fixes of the read-only features: a type's hover, a constructor's finally block lens, an inferred local's hint. |
| Formatting: indentation while typing, switches, on-type formatting | 31 `90a7d03240` Keep indentation while typing, and lay out switches as the XDK does<br>135 `cc0dcf4209` Share the formatter's empty-block skeleton and whitespace edits<br>186 `fddc3b344b` Answer on-type formatting without waiting for the change to compile<br>562 `3d23fde1b1` Refill doc and block comment paragraphs that run past the margin, with a wrapComments formatting setting (K7)<br>634 `382b218347` Format each file with the settings its .editorconfig files give, over the editor's, and describe the formatting settings in the user guide<br>635 `a319411350` Read .editorconfig files in IntelliJ only while IntelliJ applies them itself, as its EditorConfig switch says<br>636 `025467dea1` Trim trailing whitespace in the Tree-sitter and base formatters only as the options ask, for a whole document too<br>637 `6c319b2c9c` Apply a file's end_of_line from .editorconfig in VS Code's Format Document, which no formatting edit can do<br>638 `ff7537177d` Keep the lines between IntelliJ's formatter markers as they are, and read the wiki's continuation_indent_size too<br>640 `ae7c821cff` Ask for the trim in the server test that formats a document whose only fault is its trailing whitespace<br>656 `8e6593ef51` Give an Ecstasy file .editorconfig's end_of_line at IntelliJ's Reformat Code, and check X363's unchanged formats through it<br>671 `ca3a578abd` Count xtc/endOfLine among the server's xtc messages in the plugin's protocol endpoints test<br>682 `276d1e15e3` Test the line separator that XtcFormattingService gives a file on its synchronous path, on save and headless | The formatter's typing support, its shared whitespace edits and on-type formatting without waiting for a compile. |
| Bind more names in the semantic model | 440 `1fcfb83c11` Bind a local or parameter used for its formal type, as in t1.DataType, to its declaration<br>441 `4272251219` Make the _ placeholder no occurrence in the semantic model<br>442 `5f50373ded` Bind the names of a method's multiple return values to the values they declare<br>443 `8fc4579095` Bind this in a lazy property's calc() and super in a method reference to what they name<br>452 `426f1625af` Bind a primary constructor's parameter passed in an extends or incorporates clause to the property it declares<br>453 `5bb8017d3b` Keep the initializer facts of a property declared in a loop's body, such as a static local<br>454 `4c8376ad3a` Bind a local or parameter used as a type, as in new Pair<String, type>(), to its declaration<br>455 `45e97ae3f6` Declare the names of a function type's values in the semantic model, as of its return values in a typedef<br>456 `836fc0fff2` Bind a reserved name such as this:class in a property's accessor, as in a method of the class<br>457 `ddf534adc9` Bind this.Outer in a virtual child to ecstasy's Outer interface, the class its name spells | each adds a kind of binding; the compiler facts that 440, 442, 443 and 453 add go to X2 |
| The semantic model's censuses, and the bindings they found missing | 477 `4b5e059ddb` Keep the semantic model's census of the libraries as a heavy test, which fails on an unbound occurrence<br>479 `5008030bd7` Bind a formal type's child, as Element in CompileType.Element, to the formal type its constraint declares<br>482 `7e497679aa` Count the dispatch chains that hold an unproven identity in the semantic model's census<br>483 `8d502d8992` Bind a formal type that the compiler adds to a mixin or annotation to the contribution's, as Inner in annotation Cap into Holder<br>485 `1afe1e64f6` Count the bindings that no proof can place in the semantic model's census, and fail on one<br>498 `8ecfdf660c` Count in the semantic model's census what hover, definition, references and highlights miss at a name<br>499 `626c02349a` Bind the parameters of a constructor with a finally block, in its body and named arguments, to their declarations<br>500 `95ab4dbf17` Declare a label as a symbol, which a break, a continue and its variable, as Loop in Loop.first, refer to<br>502 `3d2b3a80d4` Count in the editor's census the references whose declaration is in no source of the workspace<br>503 `c01c27ba21` Compile the census's libraries as one workspace folder, as an editor that opens the repository does<br>557 `0552528a89` Bind a named argument of another module's method, as inPlace in freeze(inPlace=True), to its parameter in that module's source<br>558 `b6f1d3842c` Bind a formal type that a lambda names, as To in n -> n.toIntN().as(To), to the method's or the class's formal type<br>559 `bbaea9d13b` Bind a parameter of a constructor with a finally block that only lambdas in its body name to its declaration<br>560 `f3a5f795e9` Place a label written with unicode escapes where it is written, in its declaration, a break and a continue | the census of the 21 libraries as a heavy test, counting dispatch chains and unplaceable bindings, and the formal children and implicit formals it found unbound; the editor's census of what hover, definition, references and highlights miss, over the repository as one workspace folder, and the parameters of a constructor with a finally block and labels it found unbound |

Kept as they are:

- 102 `4035831765` Link a local's ranges when the caret is just after its name
- 235 `db7bbff869` Fold comments and runs of imports with the compiler adapter
- 347 `302c9b0371` Send no signature parameters without their metadata

## Topic P6: Language server: code actions and refactorings

**Scope.** lsp-server: quick fixes, rename (with its facts and guards), moves, extraction, inlining, safe delete and the proof compiles that check code actions. Commit 8's XdkProjectQueries, XdkRename, CompilerRenameFacts, CompilerMissingMethod, XdkMissingMethods, XdkMissingDeclarations, XdkMethodExtraction, XdkLocalExtraction, XdkTypeMoves, XdkLocalInline, XdkMemberInline, XdkMemberActions and CompilerMemberAction with their tests.

**Builds on** P5. **Commits:** 48 now, about 10 after squashing. **Added lines:** 10,276 main, 14,671 tests.

| Join into | Commits | Why |
|---|---|---|
| No code action budget (drop all three) | 203 `58f3c222dd` Wait for LSP4IJ's automatic code action answers only a budget<br>220 `fc8447ce5f` Ask the language server for full code action answers again, not ones within a budget, in IntelliJ<br>374 `ab075948ae` Drop the server's code action budget, which no client asks for since LSP4IJ 0.30.0 (UP74) | Net zero: 203 added a budget for automatic code action answers, 220 stopped IntelliJ asking for it and 374 removed it (it deletes 338 of 203's 381 lines). Squashed, the three leave almost nothing; check the residue and drop it if it is empty. |
| Prove code actions with incremental compiles | 171 `e84f8f15df` Prove only the code actions a request asks for, and share a revision's proofs<br>192 `6caabb4960` Prove a code action by compiling only the modules its edit reaches<br>193 `121f8799f9` Start a revision's code action compile from the previous one's, and log its cost<br>205 `6921051d0b` Keep the compiles of the modules that depend on an edited one whose API stayed<br>246 `178e44afc5` Keep the compiles of modules that compiled when only private declarations move<br>436 `ed9cba65b7` Start a rename's proof from the revision's compile, and compile after the edit only what it reaches<br>449 `0b55b4a3fc` After a rename's edit, compile only the modules depending on the edited ones that it can reach | One performance feature in five steps: prove only the requested actions and share a revision's proofs, compile only the modules an edit reaches, start from the previous revision, keep dependents whose API stayed, keep modules when only private declarations move. |
| Safely delete an unused member | 76 `78500db317` Safely delete an unused public or protected member<br>214 `5ce184ea3b` Safely delete a member whose body has an annotation, as an injected local | 214 fixes 76 for a body with an annotation. |
| Extract statements | 168 `109a5be0d3` Extract statements that use an injected local, passing its value<br>177 `40edaed273` Extract statements from a selection of whole lines | 177 extends 168's extraction to a selection of whole lines. |
| Moves: rename adopted properties, widen extraction, move and rename roots | 37 `a1feee8963` Rename adopted properties, widen extraction, and move and rename discovered roots<br>167 `ba4af0e32f` Import a moved type where its new package's name is a property | 167 fixes the import of a moved type introduced with 37. |
| Rename guards and proofs | 16 `b9f70d76d1` Guard code actions and renames at synthetic bodies and locked library sources<br>70 `8ff2f5a5f9` Prove a rename past a register the semantic model cannot place<br>394 `54abaffe2a` Refuse a plain rename that also changes the configured source modules, and say why<br>411 `73d4eb76e1` Prove a rename in a workspace module that replaces a bundled library as the workspace's sources<br>415 `e6aab73eaf` Find a text's line breaks once per comparison in a rename's proof, not once per position<br>416 `2f052a40f3` Prove a rename where the facts cannot prove every binding, unless one spells a name the rename changes<br>417 `e8cdae8619` Refuse a rename over ecstasy's sources below a 2 GB heap, and test a rename of the workspace's ecstasy<br>458 `862896e2ae` Prove XdkRenameUnprovableTest's refusal on a binding that stays unprovable, CompileType.Element<br>600 `c8902f0d42` Say in VS Code why a rename is refused, as IntelliJ's plugin does, instead of VS Code's "No result."<br>601 `5ad967d538` Answer xtc/rename's refusals with their reason, as textDocument/rename does, instead of as an internal error<br>607 `9e9207f996` Answer a rename that can't be proven, or that a change overtook, for what it is, and let a cancel reach a plain rename's proof<br>609 `eb4f8c30c8` Show nothing in IntelliJ for a rename that the user cancels, not "Rename failed: null"<br>627 `b3a053b3b4` Let a rename or a move in VS Code outlast the release of a document whose text its file has, as the server's proof does<br>646 `de5a2e4c5b` Answer a file move that can't be proven, or that a change overtook, for what it is, as a rename answers, and show its reason in both editors<br>664 `fa1e8c6168` Keep a rename's proof current through a document opened with its file's text or deleted before the request<br>665 `19d90ec8ee` Refuse a rename whose edit reaches a document with unsaved changes that the server never read, saved since or not<br>672 `2f51edb7e7` Prove each edit of a rename or a move against the text the server computed it from, by its hash | Guards and proofs of the same rename: synthetic bodies and locked libraries (16), a register the model cannot place (70), the refusal of a plain rename that changes the source modules (394). |
| Quick fixes: a const with toString, Create class, declared action kinds | 145 `98ab252928` Offer code actions in a module that has a const with a toString<br>176 `c8410331ad` Offer Create class for the diagnostic of a statement that constructs it<br>211 `52db3597f1` Declare the code action kinds the language server's actions have | Small fixes and additions to the same quick-fix provider. |
| Say what a change to a public declaration reaches outside the workspace | 435 `f46e46384b` Say, when a rename or safe delete changes a public declaration, that modules outside the workspace are not changed<br>444 `35b7be75db` Say, when a file move or rename or a plain rename changes a public declaration, that modules outside the workspace are not changed<br>563 `84d32b349b` Say, when a rename leaves string literals and comments that spell the old name, how many and where | renames, safe deletes and file moves say when a public declaration changes for modules outside it |
| A client's cancellation reaches the adapter's work | 437 `7e7d8e399f` Let a client's cancellation of a rename, or of xtc/build, reach the adapter's work<br>450 `22b19fcefa` Ask an adapter's work to stop on every cancellation of a converted result, also once the result is done | cancelling a rename or xtc/build stops the adapter's work, also once a result is converted |
| Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | 478 `c262aefaeb` Prove an anonymous class's this and construction by the span of the type it constructs<br>480 `4276025db6` Prove a union receiver's call of a method that the runtime implements, as a const's appendTo<br>481 `a8b85730e1` Prove a call on a union receiver whose legs share one route, as toString on a Point?<br>484 `8066f6a319` Prove the methods that the compiler merges over a union, as those of an annotation into Class \| Method<br>486 `df1b750716` Make the binding tests' must-stay-refused renames show that the proof refuses them, and for the reason they name<br>501 `167a52c8fb` Prove the Referent that the compiler adds to a property with code or a Ref annotation by its property | an anonymous class's this and constructors by the span and the constructor they pass to, calls whose union legs share a route or a runtime body, methods merged for an annotation into a union, the Referent the compiler adds to a property by its property, and tests that the refusals that must stay are the proof's |

Kept as they are:

- 73 `c0405c64b1` Inline every use of a private member and remove it

## Topic P7: IntelliJ plugin, built against LSP4IJ 0.30.1

**Scope.** lang/intellij-plugin main and unit tests (not the playbook): the LSP4IJ integration, settings, restart, rename and move handlers, Undo of server edits, Project Errors, the Ecstasy PSI and editing, Code Style, live templates, tips and Got It tooltips. Commit 8's intellij-plugin/src/main and src/test, written against LSP4IJ 0.30.1 from the start.

**Builds on** P6. **Commits:** 83 now, about 28 after squashing. **Added lines:** 10,706 main, 6,812 tests.

| Join into | Commits | Why |
|---|---|---|
| Send the server a file's current text when its didOpen was older (UP83) | 397 `d1f572343c` Send the language server a file's current text when its didOpen was older, on LSP4IJ 0.30.1 (UP83)<br>494 `7d6153d8d7` Type in XtcCompletionTest's typed prefix cases once LSP4IJ has connected the file, as LSP4IJ loses an edit typed before (UP83) | A workaround that stays until a release has redhat-developer/lsp4ij#2127, unlike the ones that fold away: LSP4IJ 0.30.1 loses an edit made while it connects a file. Its TourScript part, which drops the kill step's wait (4 of the 7 lines 391 added), goes to P12 and joins 391. |
| Build against LSP4IJ 0.30.1 | 325 `aa2cd71edd` Build against LSP4IJ 0.30.0, and format every range IntelliJ asks for<br>364 `321d1b4571` Build against LSP4IJ 0.30.1, which is 0.30.0's code<br>356 `706837d40c` Review the internal LSP4IJ APIs for 0.30.0<br>392 `6d6fd13053` Name LSP4IJ 0.30.1 in the plugin's README and two test comments<br>398 `ea7c3569f5` Accept the lifecycle listener that OpenedTextRepair implements among the reviewed LSP4IJ internal APIs (UP83)<br>400 `9add066122` Show an Ecstasy hover that takes LSP4IJ 0.30.1 longer than 500 ms in Quick Documentation (UP82)<br>695 `25d76fe929` Verify the IntelliJ plugin offline against the catalog's IDEs and LSP4IJ<br>696 `fb38d09f20` Pin the Plugin Verifier and the Marketplace ZIP Signer in the version catalog<br>697 `32c8a92013` Install the LSP4IJ that the build uses with installPlugin, in place of a newer one too<br>698 `575b3b0993` Describe the pinned, offline Plugin Verifier and the catalog's LSP4IJ in testing.md | Two version bumps (0.30.0, then 0.30.1, the same code), the API review and the README naming them: one commit, first in the PR, so that nothing before it is written for 0.21. 695 has the Plugin Verifier check that LSP4IJ, offline, against the catalog's IDEs, not the newest Marketplace release; 696-698 pin the Verifier and the ZIP Signer in the catalog, have installPlugin install that LSP4IJ, in place of a newer one too, and describe both in testing.md. |
| Fold into the commits that added each workaround | 326 `c1bf14bc0d` Decode related diagnostic reports with LSP4IJ's adapter (UP06)<br>327 `8333c4d9c9` Keep explicit null settings with LSP4IJ's adapter (UP08)<br>328 `ee05e7ff5d` Let snippet completions insert as they are (UP18)<br>339 `5bb1fb3abc` Use LSP4IJ's own Parameter Info for Ecstasy (UP10)<br>340 `6c585b88e7` Let LSP4IJ reconnect documents below a moved directory (UP19)<br>341 `a5b28179d0` Let LSP4IJ batch the editor refreshes (UP27)<br>342 `a76d79f119` Let LSP4IJ watch the compiler roots outside the project (UP05)<br>343 `87049ae443` Let LSP4IJ resolve and apply lazy code actions (UP11)<br>344 `6a94b0ab93` Let LSP4IJ keep pull results and quick fixes (UP07)<br>346 `d042defeed` Let LSP4IJ's process provider own its start and stop (UP01)<br>348 `a66555beb3` Let LSP4IJ save the documents a rename changes without an editor (UP21)<br>359 `ca9611b545` Let LSP4IJ keep a disposed language server stopped (UP76)<br>361 `d06ee8e3c2` Let LSP4IJ keep the problem mark of a file that opens or closes (UP70)<br>372 `687029fd7d` Keep the stub server's stop from throwing as a plain rule, not for LSP4IJ (UP77)<br>393 `05e7af5f15` Let LSP4IJ 0.30.1 outdate its cached answers, without UP14's semantic-result retirement | Each removes a workaround for LSP4IJ 0.21 (UP06, UP08, UP18, UP10, UP19, UP27, UP05, UP11, UP07, UP01, UP21, UP76, UP70, UP77, UP14) that commit 8 or a later commit added. With the PR built against 0.30.1 from the start, neither the workaround nor its removal needs to be in the history. |
| Document notification order (net almost zero) | 84 `32bc76db46` Drop the change a restart's retired document synchronizer still sends<br>345 `0e60d9b785` Let LSP4IJ order document notifications and check server edits (UP09, UP04) | 345 deletes 66 of 84's 70 lines: 84's workaround for a retired synchronizer goes once LSP4IJ orders document notifications (UP09). |
| Held edits before completion and signature help (net small) | 181 `270bd62cbe` Send LSP4IJ's held edits before it asks for completions or a call's signature<br>363 `66395d72e8` Let LSP4IJ send the edits it holds before a request (UP73) | 363 deletes 136 of 181's 234 lines: LSP4IJ sends its held edits itself (UP73). |
| Completion item documentation on Ctrl+Q (net small) | 222 `28144bc068` Show a completion item's documentation on Ctrl+Q in IntelliJ, from its resolve<br>245 `0ce2cd2547` Give a completion item's resolved documentation to Ctrl+Q through public API only, in IntelliJ<br>369 `ebd0711ebb` Let LSP4IJ document a completion item from its resolve (UP78) | 245 rewrote 222 with public API, and 369 removes most of it (75 of 245's 83 lines): LSP4IJ documents an item from its resolve (UP78). |
| Project Errors: a closed file's errors and the embedded build's | 191 `a923fa71f2` Get a closed file's errors to IntelliJ from the server's workspace report<br>221 `e2d1ac1a34` Put the embedded build's errors in the Problems window's Project Errors<br>292 `39765605d3` List a closed file's errors in IntelliJ's Project Errors without a Build, and once after one<br>294 `2c9772762d` Depend optionally on IntelliJ 2026.3's Problems view plugin, whose classes Project Errors needs<br>295 `2a0e134572` Report the embedded build's errors to the Build window as messages to their file and line<br>373 `2202e78300` Let LSP4IJ pull the workspace's diagnostics for closed documents (UP69) | One feature built over six commits; 373 deletes 381 of 191's 910 lines once LSP4IJ pulls workspace diagnostics for closed documents (UP69). |
| Undo of a server's edits | 165 `4f5710021f` Undo a server's edit of one file without asking, as IntelliJ's quick fixes are<br>212 `954682c350` Ask the server for no edit of a rename that Undo makes, and report a stale refactoring without a dialog<br>213 `0fcc410087` Test that Undo takes a resolved code action's edit of one file back without asking<br>223 `31c15695a5` Check that Ctrl+Z's Undo action takes a resolved code action's edit back<br>254 `0696c3e744` Ask before Undo takes back a rename or move that changed several files | Undo of one file's edit without asking, no edit for a rename Undo makes, its tests, and the question before Undo takes back a rename or move of several files. |
| The Ecstasy PSI and typing in an Ecstasy file | 152 `b35d16348d` Give Ecstasy files a PSI of the Ecstasy language<br>153 `f1648b712a` Close a block that Enter opens after a { in an Ecstasy file<br>155 `a846178f87` Keep an Ecstasy file's brackets and words as plain text had them<br>182 `0c85a2fdf3` Indent the rest of a line that Enter moves into the block it opens | The PSI, Enter after a {, plain-text brackets and words, and the indentation Enter moves. |
| Code Style page and live templates | 139 `3564431e0f` Give Ecstasy its Code Style settings page<br>140 `86a19d1198` Load the Ecstasy live templates, and offer them in Ecstasy files only | Two small editor settings additions. |
| Ctrl+Alt+X shortcuts: restart (R) and build mode (B) | 302 `c898bce8d5` Restart the Ecstasy language server with Ctrl+Alt+X, then R<br>307 `aece9e98c5` Choose the Ecstasy build mode with Ctrl+Alt+X, then B, in both editors | The same key scheme; VS Code's half (304) goes with P8. |
| Tips of the Day and Got It tooltips | 380 `6b23743f8e` Show Ecstasy tips in IntelliJ's Tip of the Day, the tips of features not yet used first<br>388 `7c38a4e9f6` Show Got It tooltips in IntelliJ when the server starts with Tree-sitter and when it stops unexpectedly | Onboarding hints of the same kind. |
| Light test fixes | 207 `817a4eefab` Keep each light test's stub server and wrappers to that test<br>209 `97eaf32662` Tag the light tests' workarounds of two LSP4IJ gaps<br>285 `3cbafb07a6` Give a document gone from the stub server's workspace report an empty report, as the real server does<br>297 `e592ee004f` Keep the stale instrumented classes of an older build off the plugin's unit tests<br>555 `b063c0532a` Hold ClosedFileProblemsTest's later workspace pulls until its next refresh, so that none lands after its build | Fold into the tests they fix. |
| Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | 377 `5cf2a173af` Keep ClosedRefactoringDocuments for a rename that also moves its directory (UP21, X116)<br>395 `99a9b26c2b` Say why XtcRenameHandler stays, instead of tagging it as an LSP4IJ workaround (UP04)<br>616 `02d1b74730` Drop the IntelliJ plugin's own save of the closed documents a rename changes, which LSP4IJ 0.30.1 does (UP21) | Two comments that explain why kept workarounds stay (UP21, UP04). |
| The language server JVM's memory setting | 420 `1edca6b052` Choose how the language server's JVM uses memory: the JVM's default or a set maximum, or adaptive | a setting in both editors with its server side; divide by path |
| Every IntelliJ settings page under one Ecstasy node | 424 `f459f3a3ce` Put every Ecstasy settings page of the IntelliJ plugin under Languages & Frameworks \| Ecstasy<br>426 `01727b885e` Fit IntelliJ's Language Service and Server Runtime pages to the Settings dialog, and show both in the user guide | one Ecstasy node in IntelliJ's settings, its pages fitted to the dialog |
| Marks that LSP4IJ made before it connected a file's document (UP86) | 471 `91bd667db4` Take back an editor's marks that LSP4IJ made before it connected the file's document (UP86)<br>487 `5da1e9d070` Count an unchanged diagnostic report's items from the report it names, which closes the UP86 bridge's gap | refreshes an editor's marks once the connected document holds its own report; lsp4ij#2231 and our fix #2232 would retire it |
| Callers that a write action interrupted in the Call Hierarchy (UP88) | 504 `4e7ad1282a` Show a method's callers when a write action interrupts the Call hierarchy's wait for them (UP88)<br>518 `1ffe7ec4ab` Wait in XtcCallHierarchyProviderTest until LSP4IJ has connected the file, before asking for the call hierarchy<br>527 `572dc0c55a` Find the plugin's Call Hierarchy browser in playbook case X39, which UP88's workaround renamed | LSP4IJ 0.30.1's call hierarchy returns no children when a write action cancels its wait for the server; the provider rethrows the cancellation so IntelliJ asks again; redhat-developer/lsp4ij#2278 would retire it |
| Installable in every JetBrains IDE: no Java dependency, Gradle optional | 524 `53075c2f0b` Make the IntelliJ plugin installable in every JetBrains IDE: no Java dependency, and Gradle only where the IDE has it<br>528 `18f04d74c4` Name the plugin's required-dependency test as master's #810 does, with the test runner among them | the plugin required the Java and Gradle plugins, which kept the Marketplace to IntelliJ IDEA, Android Studio and MPS; master's #810 dropped them where nothing used them, and here Gradle's three uses are optional (xtc-gradle.xml); 528 gives the dependency test master's name |

Kept as they are:

- 14 `4f0c92a3d8` Verify the LSP4IJ APIs the plugin uses, and prepare the runIde sandbox
- 17 `0d226f1e99` Restart editor-owned language servers from a project-scoped CLI
- 32 `5f3e06da14` Read in cancellable read actions where a long read could freeze IntelliJ
- 40 `adff281c40` Cancel IntelliJ requests whose connection ends
- 99 `09c040d27a` Keep the language server running while a run or debug session uses it
- 130 `4eac0abaf9` Give IntelliJ's missing breakpoint pass count its own LSP4IJ fix
- 136 `049c09c3cf` Build an embedded run's process handler in one place
- 154 `9e33ced34c` Remove unused imports with Organize imports, run from IntelliJ's Optimize Imports
- 299 `0e49d0a659` Run the language server on ZGC with a 1 GB soft heap limit unless its JVM options choose otherwise
- 357 `2960280876` Describe both save formatting owners in IntelliJ (UP02)

## Topic P8: VS Code extension

**Scope.** lang/vscode-extension main: the language client, commands, settings, moves with refactoring auto-save off, Restart and build mode shortcuts, the Get Started walkthrough and the extension's build. Commit 8's vscode-extension/src (not its tests).

**Builds on** P6. **Commits:** 12 now, about 7 after squashing. **Added lines:** 2,731 main, 379 tests.

| Join into | Commits | Why |
|---|---|---|
| Moves in the Explorer | 77 `9a159787c1` Apply the Ecstasy edits of an Explorer move with refactoring auto-save off<br>238 `1d84191375` Say when a move leaves the uses of its sources as they were<br>250 `ed07d98d9c` Ask the server again for a move's edits when a change overtook its answer<br>610 `04608ba925` Ask the server again for a move's edits when a document's release cancelled or overtook its proof, not move without them | Apply a move's edits with refactoring auto-save off, say when a move leaves uses as they were, ask again when a change overtook the answer: one feature. |
| Fold into the extension's client commit | 71 `cf303e8f58` Drop the startup workarounds that vscode-languageclient 11.0.0 makes unneeded | With vscode-languageclient 11 from the start, its startup workarounds need not appear. |
| Extension build: clean out/, dev tool advisories | 217 `6f71b249c8` Compile the VS Code extension's TypeScript into an empty out/<br>272 `89b7150794` Upgrade the VS Code extension's npm dev tools past the MSAL, glob and minimatch advisories | Build hygiene of the extension. |
| npm dependencies of master's #805 | 496 `e83a2aa96c` Bring #805's npm changes into the VS Code extension's package.json, and its package-lock.json from npm | the rebase onto master kept the branch's package.json and lock; this brings in #805's glob 14 and minimatch 11 overrides and regenerates the lock |

Kept as they are:

- 119 `9d82379a19` List every VS Code command in the extension README, by its own title
- 234 `32a3c9c881` Trace the language server's messages when xtc.trace.server says so
- 304 `908ead1d3d` Give VS Code's Restart Language Server the same shortcut, Ctrl+Alt+X, then R
- 381 `0523cc9e1e` Add a Get Started walkthrough to the VS Code extension

## Topic P9: Embedded build, run and tests from the editors

**Scope.** The server's run/ package (execution workers, embedded builds, console input), xunit runs and reports, xtc tool and Gradle plugin changes for test modules, and the run and test UI of both editors (run icons, run configurations, test consoles, Run All tests).

**Builds on** P4 (and P7, P8 for the editor parts). **Commits:** 65 now, about 22 after squashing. **Added lines:** 11,487 main, 10,703 tests.

| Join into | Commits | Why |
|---|---|---|
| Runtime: report a dropped Future callback and a failed service shutdown | 170 `1ab2894b22` Report a Future callback that throws or that a terminated service drops<br>198 `c897b2b85d` Complete a service's shutdown however it goes, and report its failure | Two runtime reporting fixes that embedded runs exposed. |
| Report the embedded runs the server tracks | 239 `45eb6bd7ab` Say how many embedded runs the server tracks, and where a test is | Fold into the workers group. |
| Build and run with the embedded compiler, the default build mode | 20 `a65af3a131` Build and run with the embedded compiler in the server and both editors<br>27 `70d1f8564e` Make embedded the default build mode, chosen per editor<br>179 `eb271d9e01` Build a Gradle-imported project embedded in embedded mode<br>565 `b861367c21` Terminate the extension's tasks also when the terminate comes before VS Code has started them<br>598 `b008020221` Tag the extension's repeated task terminate with UP91, VS Code's dropped early terminate (microsoft/vscode#350588) | The embedded build and run, embedded as each editor's default, and a Gradle-imported project built embedded in embedded mode. |
| Run the editor's text unsaved, with console input | 25 `bebe9e7ee9` Let embedded runs read console input in both editors<br>34 `3ff2e8bef0` Build and run the editor's text unsaved, and report why a run cannot start | Two halves of what a run reads. |
| Reuse unchanged modules, rebuild when files change while compiling | 26 `dd18fb1e48` Build the editor's snapshot and reuse unchanged modules in embedded builds<br>269 `45994b5314` Compile a run's embedded build again when its files change on disk as it compiles<br>700 `21b94e9f2f` Say why an embedded build stopped when its files changed on disk during every attempt | 269 fixes 26's snapshot reuse; 700 says why a build stops when its files change on disk during every attempt. |
| Supervised execution workers | 29 `695d994729` Run programs side by side in supervised execution workers<br>33 `bac036fc42` Fix two close races in embedded runs and cover the embedding API's runs<br>39 `2b3cbadc5b` End runs and workers cleanly, and measure them without waiting for the collector<br>57 `ae7f5b38dc` Soak runs and debug sessions on one worker, and let finished runtimes go<br>113 `5becfecc3c` Lift the lazy-value time limit for the embedded execution tests' worker<br>462 `9439496e45` Take the execution worker's events off its standard output, onto a loopback socket of their own<br>680 `0e979af2ac` Count no console code of an ended run in what the execution worker keeps, also before the code's answer has come | Workers (29), their close races (33), clean ends (39), soak runs and runtimes let go (57), the lazy-value time limit (113). |
| xtc deduction of a project's modules and its test module | 107 `9e517dcd22` Let deduction find a named module in src/main/x beside other sources<br>178 `a6f858977b` Let xtc test, run and build take a project's test module with its modules | Both in xtc's tool code. |
| Run and debug a module's xunit tests, reported as xunit's JSON events | 108 `4e88bf3139` Run and debug a module's xunit tests from the editors, embedded<br>112 `f163bb3bf8` Report tests as xunit's own JSON events, which the language server reads once | 112 replaced 108's report format (it deletes 197 of 108's lines). |
| IntelliJ's test console: run, debug, rerun failed tests | 110 `852e6c2754` Run and debug Ecstasy tests from IntelliJ, in its test console<br>158 `21aea5af0d` Rerun only the failed Ecstasy tests from the test console<br>202 `8ff0d138e1` Show Rerun Failed Tests on an IntelliJ test run | One IntelliJ feature in three commits. |
| Run All Ecstasy Tests in IntelliJ | 206 `95d1d6a39b` Run every test module's tests at once in IntelliJ: Run 'All Ecstasy Tests'<br>219 `13eb488ec6` Offer Run 'All Ecstasy Tests' before Gradle's Tests in on Ecstasy-only test sources<br>224 `f4e2a30390` Find Run All Ecstasy Tests' existing configuration, not make "(1)" of it<br>268 `810f1e6591` Offer Run All Ecstasy Tests beside Gradle's Tests in on mixed test folders<br>427 `39aead7ae6` Rerun the failed tests of Run 'All Ecstasy Tests' in IntelliJ, each module's in turn with only its own<br>432 `f31ee6a807` Rerun the failed tests of Run 'All Ecstasy Tests' in Gradle mode, each module's in its own project's testXtc | The action, where it is offered (Ecstasy-only and mixed test folders) and its configuration reuse. |
| Gradle and command-line runs and tests from both editors | 111 `bc2df3a9ac` Run and debug tests in Gradle and command-line mode, from both editors<br>233 `8445fe0b80` Pass a run task's args in Gradle and command-line mode<br>236 `171d8c8387` Run the editor's module from its Run button and context menu<br>649 `969aac499e` Run a module's Gradle tasks in its own folder's Gradle build in a VS Code window of several folders<br>652 `c96dde0cc3` Run an included build's Gradle tasks in VS Code from the build that includes it, as its imported model says<br>653 `fa6a147bc4` Ask which folder's build runs Run Module's module when no folder holds it, in a VS Code window of several folders | Task args and the Run button: the same mode support. |
| Gradle plugin fixes | 98 `665cb623e3` Don't reuse a module compiled in another copy of the project<br>204 `4775cdb265` Run testXtc whenever a tool reads its test report, never from the cache<br>244 `748c6ebd1b` Drop XtcRunConfigurationTest's redundant casts to TaskOutputsInternal | Small plugin fixes needed by the editors' Gradle mode. |
| Describe running and testing in the READMEs | 117 `af7408c21a` Describe running and debugging tests from both editors in the READMEs<br>121 `0b9389a631` List the editors' test, attach and debug-task sources, and when xtc is needed | Fold into this PR's docs. |
| Library replacement in Gradle mode, per workspace folder, with the editors' setting | 406 `ee4871a7a1` Build, run and debug with Gradle while the workspace's own modules replace bundled libraries<br>414 `41741d6460` Add an editor setting for whether the workspace's own modules replace bundled XDK libraries<br>421 `c0fec909ae` Keep a replaced library to the workspace folder that replaces it, so a window's other projects build embedded<br>422 `25972b26e1` Show the embedded compiler as not available where the project's own modules replace bundled libraries<br>641 `d3f2985a85` Refuse embedded builds and runs of a project on another XDK, and tell the editors which folders build with Gradle and why<br>642 `1112b4f9e7` Build a folder on another XDK with Gradle in both editors, and say which XDK it builds with<br>643 `c7ac5779b6` Describe the Gradle mode of a project on another XDK in the user guide and the configuration reference<br>654 `ccdc10e0f9` Give VS Code's notice that a folder builds with Gradle once a session for each folder while it is in the window<br>679 `c932083f8c` Name the commit and branch of each XDK in the reason that a project on another XDK builds with Gradle | the workspace's own modules replacing bundled libraries: in Gradle mode, kept to the folder that replaces them, the editors' setting, and the embedded compiler shown as not available; the editor parts need L6 and L7, so the group goes to L8 |
| Gradle tasks in each module's own project (#774) | 407 `800934acb1` Tell the client each module's Gradle project from the imported build model (#774)<br>408 `af5d24446b` Run a module's Gradle tasks in its own project in IntelliJ, which reaches a composite's included builds (#774)<br>409 `af424be34c` Run a module's Gradle tasks in its own project in VS Code, which reaches a composite's included builds (#774)<br>410 `09c62b10af` Expect the XVM repository's Gradle-mode Run, Debug and tests to reach its included builds in manual check 18a.20 (#774) | the server names each module's Gradle project, and both editors run its tasks there, reaching a composite's included builds |
| Embedded runs with their Gradle project's xtcRun and xtcTest settings | 463 `440e3bd77e` Run embedded programs with their Gradle project's xtcRun and xtcTest settings, and say so in both editors<br>677 `154478801d` Cancel a run's build when the run is stopped before its program starts, which stops the compile and writes nothing | embedded runs take the Gradle project's method, arguments and JVM options, from the Gradle model's export of them, which #813 brought to master |

Kept as they are:

- 30 `571aed1804` Find entry methods through the module's type and pass them with their arguments
- 38 `0dd71149cd` Show a Run icon in IntelliJ's gutter, and build a generated project with real Gradle
- 133 `8c8e42845e` Deliver a run's events to dap-server's ProgramEvents, not a copy of it
- 188 `a5e77b1643` Report a stopped run's end without the failure its stop causes
- 199 `21e19c8a17` Report a test that throws other than by failing an assertion as aborted, keep its later exceptions, and count skipped tests
- 216 `7560fec597` End the tests of the modules a stopped VS Code test run did not reach

## Topic P10: Debugger: runtime debugger, DAP server and the editors' debugging

**Scope.** javatools' SessionDebugger and its agent, the dap-server, the language server's debug sessions, launch and attach (embedded, Gradle and command-line), and the debug UI of both editors. Large: review it as two PRs, P10a (javatools and dap-server: 46-53, 55, 59-63, 65, 72, 75, 78, 80, 91, 101, 103, 141, 142, 166, 169, 174, 183, 215) and P10b (launch, attach, agent, editors: the rest).

**Builds on** P9. **Commits:** 63 now, about 36 after squashing. **Added lines:** 17,361 main, 15,383 tests.

| Join into | Commits | Why |
|---|---|---|
| Attach the debugger to a program run with --debug, with the agent in javatools | 79 `3183b4d0b2` Attach the debugger to a program run with --debug<br>105 `0e6090e06a` Move the debugger agent into javatools, with the protocol as records<br>114 `1b5ed750db` Debug with the agent jar's provider by its name, and javatools' own without one<br>368 `5fe367ecac` Attach in LSP4IJ's attach mode, with the session's own process (UP64) | 105 moved 79's agent into javatools (it deletes 870 of 79's lines), 114 names the agent's provider, 368 attaches in LSP4IJ's attach mode (UP64). |
| The debugger finds sources where its host names them | 318 `e530ea8d92` Let the debugger find a module's sources where the language server says<br>383 `73e60f9d59` Find a module's sources only where the debugger's host names them, as modules no longer record where they were compiled<br>396 `ee3f135133` Name a launched module's source directory from the file the launch names it by, when the source graph lacks it<br>405 `40c2ef00a7` Find a debugged module's sources in the workspace when no source graph names it | One change in three commits: the host gives the source directories, nothing reads them from a binary, and a launch names its module's directory by its file (today's X337 fix). |
| Debug through the language server | 46 `de10298597` Debug programs from VS Code and IntelliJ through the language server<br>72 `bf79261e06` Send a step's response before the stop where the step ends<br>591 `6116dcbe36` Tell a debug session where a debugged file's breakpoints are as an edit moves them, so VS Code moves its markers without a save | 72 fixes the step response order of the DAP server. |
| Stop at exceptions, pause, stop on entry | 48 `2997e6bf03` Stop at exceptions, pause a running program, and stop on entry<br>75 `9998105990` Stop at an uncaught exception that only the runner would catch | 75 fixes 48 for an exception only the runner catches. |
| Conditional breakpoints, hit counts, logpoints | 50 `4918f5ac2a` Conditional breakpoints, hit counts, logpoints and exception classes<br>183 `09634ef7bc` Say on the debug console why a breakpoint's condition cannot be evaluated | 183 explains an unevaluable condition. |
| Lazy properties and their time limit | 55 `abb0b455f3` Lazy properties, hexadecimal values, paged arrays, Set Value, completions<br>78 `b32d9533a7` Let a host give lazy variables' code longer than ON_DEMAND<br>430 `6595ad9e93` Let a debug launch or attach set how long evaluations and lazy values may run | 78 lets a host give lazy variables longer. |
| Restart a stopped frame | 62 `8bfe823fb0` Restart a stopped frame, which its caller then calls again<br>215 `8d3a3beb65` Restart a frame whose fiber ran code in its stop | 215 fixes it for a fiber that ran code in its stop. |
| SessionDebuggerTest made independent of timing | 80 `b76144e889` Let SessionDebuggerTest's runs show they started before it ends them<br>91 `ab1a398206` Let two SessionDebuggerTest cases check what their sleeps waited for<br>142 `4c76d1ea88` Lift SessionDebuggerTest's time limit to an hour<br>166 `ad91cf3bfc` Make SessionDebuggerTest independent of how its threads are scheduled<br>608 `4f810b8564` Print a stalled close's fibers before the watchdog fails it, which in CI they never were | Four fixes of the same test class; fold into the commit that added it. |
| A line typed in the Debug console (net small) | 159 `a39b8f792e` Take a line typed in IntelliJ's Debug console to the debug session<br>362 `3e4f32376a` Let LSP4IJ evaluate a line typed in the Debug console (UP71) | 362 deletes 102 of 159's 358 lines once LSP4IJ evaluates the line (UP71). |
| Physical expression fragments (net small) | 197 `e16325bdaf` Make the debugger's expression fragment physical, which ends a paused session's daemon loop<br>360 `82aeea6c7f` Let LSP4IJ make the debugger's expression fragments physical (UP37) | 360 deletes 55 of 197's 100 lines once LSP4IJ makes them physical (UP37). |
| Run to Cursor's breakpoint (net small) | 225 `b9a2715793` Keep Run to Cursor's temporary breakpoint until the program stops, in IntelliJ<br>367 `e4136e5d81` Let LSP4IJ keep Run to Cursor's breakpoint until the program stops (UP44) | 367 deletes 113 of 225's 155 lines once LSP4IJ keeps the breakpoint (UP44). |
| A library frame's source in a folder the VFS has not seen (net almost zero) | 89 `0871ad9667` Let the VFS find a library frame's source before LSP4IJ reads the frames<br>366 `e2dd9fd9c0` Let LSP4IJ find a stack frame's source in a folder the VFS has not seen (UP65) | 366 deletes 89 of 89's 94 lines (UP65). |
| Debug Gradle-mode and command-line runs | 96 `ff2345b7a5` Debug Gradle-mode runs in VS Code and IntelliJ<br>104 `fcfb37a177` Debug a command-line run: xtc run runs the program, which connects<br>149 `931a41ee61` Wait for configurationDone before a debug session starts its program | Gradle-mode and command-line launches through the same task path, and configurationDone before the program starts. |
| VS Code breakpoints and F5 | 231 `26387c2f3e` Let VS Code set breakpoints in Ecstasy files<br>232 `127c86b8d1` Debug the module of a class's file with F5 | Two small VS Code debugging additions. |
| Describe debugging in the READMEs | 116 `f4f6e2f5dc` Describe the debugger's attach and R9-R12 features in the READMEs<br>129 `382c41a8d0` Name javatools' debugger, agent and provider in its README | Fold into this PR's docs. |
| End a debug run with the exit code LSP4IJ 0.30.1 keeps (UP56) | 401 `2bad8111ea` End a debug run with the exit code LSP4IJ 0.30.1 keeps from the exited event (UP56) | LSP4IJ 0.30.1 keeps the exit code from the exited event; one commit |
| Debugged stacks end at the host's fiber; failed requests say why | 438 `0ff30821df` End a debugged program's stack at the host's fiber, also when it has moved on from its call<br>439 `5f2b624657` Answer a failed stack trace, scopes or exception request with its reason, not "Internal error."<br>681 `0417eb99c0` Leave the host's calls into the runtime's own services, such as its clock, alone in the debugger, so a close ends | the runtime ends a debugged program's stack at the host's fiber (X4), the DAP server answers a failed request with its reason (L9) |

Kept as they are:

- 47 `fb0c6ab5da` Show a stopped frame's variables, and step over, into and out of calls
- 49 `5dbf935aa5` Evaluate watches and hovers on paths in a stopped frame
- 51 `9e5f1ced20` Evaluate expressions with operators without running the program's code
- 52 `28464dd70a` Leave the runner's frames out of the debugger's stacks and traces
- 53 `2e9c034761` Run code typed in the Debug Console on the stopped fiber
- 54 `4389a932b0` Stop at the program's first line from IntelliJ's configuration
- 56 `75ca0aadef` Place breakpoints on the lines a debugged program was built from
- 59 `bee4f93a08` Show library frames in their bundled source, every fiber, and modules
- 60 `645b3041be` Step into a chosen call of the stopped line
- 61 `d86096cf5e` Stop where a method of a name is entered
- 63 `14ee61143b` Stop once a watched field of an object has changed
- 65 `a5d5554348` Answer inline values with the stopped method's variables
- 101 `63c7d609e9` Continue, step or pause one fiber while the others stay stopped
- 103 `21bf92ae04` Test that a part of a value's variables from past its end is empty
- 106 `46802880bb` Keep a debugged task's last output, and X325's queued fiber
- 141 `6f7cc7df2a` Debug a program that has an interface
- 169 `ff5e012ed8` Keep earlier debugger stops out of a clock alarm set for a given time
- 174 `ad989a1311` Let a debugger condition name an enum value by its enumeration
- 195 `76d29253af` Show a stopped run as stopped, without what its stop made it print

## Topic P11: The XDK's library sources and the XDK workspace

**Scope.** Navigation into the bundled libraries' sources (ecstasy-library documents, hover and definition there, frames at their methods), the XDK's own sources as a workspace, duplicate module names, and the server's temporary directories. Commit 8's XdkLibrarySources and XdkAttachedSources.

**Builds on** P5. **Commits:** 26 now, about 9 after squashing. **Added lines:** 4,237 main, 4,090 tests.

| Join into | Commits | Why |
|---|---|---|
| Navigate the XDK's library sources | 267 `2119a2e83a` Answer hover and Go to Definition in a library copy that the debugger opens<br>274 `6f78103d1f` Navigate the XDK's library sources: definitions from their names, frames at their methods<br>278 `53fe0bfc7c` Compile an opened XDK source with its whole library, for navigation in all of it<br>280 `2fc91d5672` Compile a library source's ecstasy-library content with its library, as its copy is<br>585 `3814e2eb35` Find the XDK's declarations in Go to Symbol in Workspace, after the workspace's own, so that X356 passes in both editors | Hover and definition in a library copy, definitions from names and frames at methods, an opened XDK source compiled with its library, and ecstasy-library content compiled the same way. |
| Library copies: no diagnostics, compiled on their own | 218 `0d09664c25` Report no diagnostics for a library source's read-only copy<br>249 `ad3fe1790f` Compile a library source's copy on its own even once a compile has named it<br>461 `85bcc66bba` Keep diagnostics working when a restart opens another server's library copy again | Two fixes of the same copies. |
| Temporary directories and their locks | 275 `a19d8ec89e` Delete the language server's temporary directories once no server needs them<br>277 `8628246e8d` Keep a server directory's lock beside it, where reading the directory cannot release it<br>493 `d344a1580d` Never look at a lock that this process holds, whose look releases it, and take a kind's guard one thread at a time<br>675 `13f8626fb3` Keep the language server's temporary files in a directory of the user's own, and never follow a link deleting them<br>676 `b2c3f0e6f1` Wait at most two minutes for another server's hold of a temporary directory's guard, and fail what needed it with why | 277 fixes 275's lock placement. |
| Discovered modules that share a name | 311 `3b726fa716` Keep discovered modules that share a name out of the graph, instead of failing every file<br>313 `07f37b7f73` Warn of duplicate discovered module names only while the discovered graph is in use | 313 limits 311's warning to the discovered graph. |
| The XDK's own libraries from source | 312 `0ec5dfe017` Analyze the XDK's own libraries from their sources in the XVM repository, instead of the bundled XDK<br>314 `598b7691f8` Replace a bundled library with any workspace module of its name, however the project is configured | 314 generalizes 312's replacement of the bundle. |
| Replaced libraries: their import candidates and their errors | 412 `3a35d09363` Offer a replaced library's import candidates from the workspace's compiled library, not the bundle's<br>413 `3045369d14` Say on a replaced library with errors that the server's own compiler may be older than the repository's | two server follow-ups of library replacement |
| Compile only what an edit changes: declaration digests and the member-use tracker | 447 `1791a06525` Name the constants of an artifact's API by their index in its stripped pool, which needs none of its dependencies<br>448 `cd9ce7ef66` Take an artifact's API fingerprint from javatools' FileStructure.writeApiTo, as Gradle's builds do<br>459 `ed4bd9928d` Digest the API of each declaration of a module apart (DeclarationDigests)<br>460 `45a08ac0ae` Compile again, after an edit, only the modules that use what it changed (member-use tracker)<br>466 `4a3601fe04` Link DeclarationDigests' Javadoc to XvmStructure.registerConstants, which javadoc could not find as its own | DeclarationDigests in javatools (X2), the artifact API fingerprint and the member-use tracker in the server (L5); 466 fixes 459's Javadoc, fold it in |

Kept as they are:

- 45 `2466da4319` Keep moved module containers as missing inputs, and stop refetching library documents
- 151 `3a2e41738e` Show a library declaration's doc comment in hover, from its source

## Topic P12: Test infrastructure: playbooks, scenarios, tours and their container

**Scope.** Test code only: the IntelliJ and VS Code playbooks and their probes, the scenario catalog and the manual test plan, the editor tours and their video, and the playbook container. Commit 8's intellij-plugin/src/integrationTest, test-fixtures and lang/doc/manual-test-plan.md. Reviewers can skim it; it goes last because it tests everything above. Split into P12a (playbooks, scenarios, container) and P12b (tours and video) if it is too large to read.

**Builds on** P7-P11. **Commits:** 207 now, about 23 after squashing. **Added lines:** 5,631 main, 70,170 tests.

| Join into | Commits | Why |
|---|---|---|
| The IntelliJ tour, its recording and video | 150 `3f4d542325` Record a tour of the IntelliJ plugin on a card game, checking what it shows<br>229 `95491ed6b5` Check the plugin's features through the IntelliJ tour, and detect its hangs from the IDE's state<br>230 `aeaf1b6384` Compose the tours' video from their recorded clips, each step from a run where it passed<br>242 `0d6991a15a` Give a VS Code tour's run its screen recording, and every run only its own, in the container<br>262 `a2c53e9369` Print the IntelliJ tour's progress in the build's output, step by step<br>264 `b1fdff4473` Report the written video's real length from the tour composer<br>276 `ede85e6206` Name the tours' video and deck after their editor, tour-intellij and tour-vscode<br>286 `557109299b` Compose recorded tours again, and write the deck to its own file, in the tour composer<br>227 `dbcfbf6f3c` Record a playbook run's screen as video in the container<br>228 `fd6ae99ba9` Delete a playbook run's IDE folder once its logs are copied, in the container<br>529 `73437726b7` Slow the tour videos down for a viewer to follow: clips at a third of their speed, longer holds and reading times | The tour (150), its feature checks and hang detection (229), the video composer (230, 264, 286), its progress output (262), names (276) and the container's recording (227, 228, 242). |
| IntelliJ tour step fixes | 252 `9c406017a2` Press the keymap's own Undo key in the IntelliJ tour<br>253 `e150b98de6` Undo in the IntelliJ tour from the editor as the change left it<br>255 `f32f12d8af` Answer Undo's question in the IntelliJ tour and playbook as it offers<br>256 `da345cefe6` Rename a method of four files in the IntelliJ tour, and show Undo's question<br>260 `51fd05e0f9` Wait in the IntelliJ tour for Go to symbol's popup to close, and never fill a file's editor<br>270 `2af95284f2` Wait in the IntelliJ tour for the new server's didOpen before File Structure<br>287 `fc16159986` Wait for the run widget's Debug of Current File before clicking it, in the IntelliJ tour<br>390 `650ba62e63` Show the tour's first documentation after a restart at the next Ctrl+Q when the hover is late (UP82)<br>391 `b40d1e66a6` Edit in the tour's kill step only once the restarted server has the file open (UP83)<br>403 `c3109dd0eb` Check that one server comes back when the tour kills the server's process (UP72)<br>404 `75e076a62e` Show the tour's LSP4IJ card as what 0.30.1 brings to the IDE, not what 0.30.0 will<br>446 `6431246788` Close the language server's messages as the IntelliJ tour restores the project, so a rename's note stays in its own frames<br>472 `4f5fca8b6d` Press Ctrl+F1 in the tour's Warnings step once the edit's code lenses are in place<br>488 `4c29e3a506` Press the tour's Parameter info once the file's code lenses are in place, as the Warnings step's popup does<br>495 `a19dfb76e8` Press Ctrl+F1 in the tour's error-message step once the edit's code lenses are in place, as the Warnings step does<br>588 `6290049843` Check Rebuild Project, Ctrl+Shift+F10 and a Gradle-mode Build Project in the IntelliJ tour<br>593 `69c6b1397c` Bring the IntelliJ tour's coverage map up to LSP4IJ 0.30.1, and list the plugin's build mode, restart and Run All Tests actions<br>602 `c2a594df71` Report a tour wait in IntelliJ about once a minute, as the VS Code tour's waits do<br>603 `d24e7e9ad6` Read the IntelliJ tour's negative checks once what could cause them has run, instead of waiting out the hang's bound<br>604 `1c21c90f9d` Report the IntelliJ tour's start-up waits about once a minute, as its other waits now do<br>605 `3b54d3f001` Report a tour wait once a minute, not in a burst after a blocked call, and leave no wait after a probe timeout silent<br>618 `564192faa3` Count as a tour wait's progress only what could make its condition hold, and give the start-up waits the idle check<br>620 `c88b55acb1` Show the IntelliJ tour's conditional breakpoint balloon once Deck.x's lenses are in place, past the build mode's balloon<br>623 `c436e53783` Say in the IntelliJ tour's Ctrl+Alt+X, L check's failure what the IDE got of the chord's keys | Fixes of individual tour steps (Undo, Go to symbol, didOpen, Debug of Current File, UP82, UP83): fold into the tour. |
| The VS Code tour | 243 `6d282c7de4` Record a tour of the VS Code extension that checks what it shows<br>251 `1291a2142d` Make the VS Code tour pass as one whole run, unrecorded<br>257 `e476e1a8fc` Rename cardMatches across four files in the VS Code tour, undone by Ctrl+Z<br>258 `2cbb93a798` Check in the VS Code tour that Ctrl+Z takes a quick fix back whole<br>259 `cf5e34e831` Show the VS Code tour's Undo of the four-file rename as steps<br>271 `5c6c4b9b9e` Wait in the VS Code tour for the $xtc problem matcher's error after a failed build<br>288 `4d1efd78c3` Make .vscode before writing launch.json in the VS Code tour's Debugging, recorded or not<br>389 `aa03654be7` Step X306 only once VS Code shows the stop, and read each step's stack from after its stop<br>566 `cda62eb80e` Stop tasks again while any are left in the VS Code tour's stopAll, and wait for the embedded runs' ends<br>567 `1fab08bf13` Count no silent embedded run as work in the VS Code tour's waits, so a stop that does not take fails within the hang window<br>568 `553217866f` Wait for the VS Code tour's clicks and focus as its waits do, and close the context menu that a failed step leaves<br>586 `5edfc99487` Open the VS Code tour's Explorer name box in Rename a file once the tree has the keyboard on Hand.x, and again until it shows<br>587 `2dd855a017` Press Ctrl+Alt+X, B and Ctrl+Alt+X, R as keys in both editor tours, and check what each does<br>589 `2df1cd61ae` Check in the VS Code tour that the language server comes back when its process dies<br>590 `9143c15d7c` Show refactoring's refusals in both editor tours: a rename that would change what the code means, and one of the XDK's name<br>592 `9f7b21fd8b` Show breakpoints while you edit in both editor tours: one that follows its line as a line is typed above it<br>594 `c4cc962ad2` Show Go to Definition from a named argument into the XDK's source, read-only, in both editor tours<br>595 `e1bf2291fd` Choose a context menu's item by Enter in the VS Code tour when its click only gave it the keyboard<br>613 `5a09339c9f` Open a file by Quick Open in the VS Code tour again until it takes, typing only once the box has the keyboard<br>614 `72f3f6e4d3` Count no edit of a log as work under way in the VS Code tour's waits<br>630 `e911f6ab61` Press Enter on a VS Code tour menu's item only once the window has run what the click started, not into what it opened<br>678 `e5670ceec1` Count a debug session or a task in the VS Code tour's waits only by what it shows, on the playbook's record, and no server work for a wait only the window can satisfy | The tour and its step fixes. |
| Detect hangs, not slowness | 148 `507a987a32` Let tests wait for a hang only, not for a fast machine<br>194 `8ab9d8e592` Find a test's hang by the CPU it stops using, not by an hour on the clock<br>265 `56ead2fa35` Fail the debugger probe's waits when nothing is in progress for a minute<br>310 `37c0eca287` Let a playbook run shorten its hang bound with -PintellijPlaybookHang<br>321 `b66b3e9346` Count an IntelliJ playbook case as hung after ten minutes, not an hour | One rule applied in five commits: wait for a hang only, find it by the CPU a test stops using, fail the debugger probe after a minute of nothing, shorten the bound, count a case hung after ten minutes. |
| Diagnostics waits accept only a final report for the current text | 93 `d9433b3bdd` Let the playbooks' diagnostics waits accept only a report for the current text<br>240 `d39d067024` Fail the playbooks' diagnostics waits once their reports are final | 240 completes 93. |
| Tell the IDE of disk changes, and wait until the server has them | 300 `8d261fb381` Tell IntelliJ of the playbook's disk changes at once, and wait for finished test results in X339 and X340<br>306 `475e299d3b` Move and rename through the playbook's probes only once IntelliJ has finished indexing<br>308 `6c40b12860` Refresh files IntelliJ has only after a case changes them on disk, not when a case reads them<br>319 `6a7311869f` Wait in the VS Code playbook until the server has heard of a case's changes on disk<br>322 `b3f9c26697` Tell IntelliJ at once of the Gradle files the compiler-import playbook cases change<br>323 `f3b22b649b` Wait in the IntelliJ playbook's source Move check while IntelliJ has no document of a moved file yet<br>324 `c8847f9576` Wait in the IntelliJ playbook until the server has heard of a change on disk, by its own record | The same synchronization problem fixed case by case in both playbooks. |
| The playbook container and the IDE it drives | 90 `7ecb5b293f` Run the IntelliJ playbook in a Linux container on a virtual display<br>94 `fb73b3ccf1` Fix the container's IntelliJ playbook runs: a user, an init process, JDK 25 and mavenLocal<br>100 `a602403110` Run the editor playbooks in the container from Gradle, with any engine<br>146 `c261350e77` Queue playbook container runs on one machine lock, each with its own export<br>147 `29eb043bef` Start the playbook's IDE from one place, without the plugins it does not use<br>309 `d3771df4f7` Drive IntelliJ 2026.3 from the playbook, while the plugin still builds against 2026.2.3<br>431 `e159be52f2` Say that gradle.properties leaves the lang build flags off, and pass them in the playbook container's gradle mode<br>519 `98846e8acd` Run as many playbook containers at once as the engine's memory holds, each slot with its own lock and work volume<br>520 `2b67255ba3` Give each playbook container slot its own Gradle and Maven volumes, which two containers can't share<br>522 `50b6ca1fbc` Print, at most every two minutes, how many of a playbook run's cases have run, are left, passed and failed<br>523 `03a90e8102` Fit playbook container runs to a smaller machine: a run's memory at most the machine's, and slots by CPUs too<br>564 `b0406c9126` Give each playbook container slot its own /out, so that one checkout's runs in two slots keep each other's recording<br>569 `ccfcee5a75` Build the playbook container's XDK first when the slot's build is of other sources than the checkout's<br>570 `a48f847110` Let playbook container runs take the first free slot, in the order they asked, instead of their checkout's slot<br>597 `902eb16576` Remove the Gradle caches and wrappers of other Gradle versions from a container slot before its run<br>606 `c8da8faa54` Copy back only the VS Code runs that a container made, not every run its slot's work volume keeps<br>615 `4474081595` Run the server's suites before a full VS Code playbook run only when asked, and print the icon task's files only on request<br>617 `d9afd6ffe4` Give the playbook container a session bus and a stand-in system bus, so VS Code's Chromium stops logging D-Bus errors<br>621 `8db2e2f761` Run the IntelliJ playbook's harness tests in a category of their own, first in every playbook and tour run<br>632 `ed34feab7b` Run VS Code's playbook and tour harness tests in a group of their own, first in every playbook and tour run, not in the extension suite | The container (90, 94), Gradle tasks with any engine (100), the machine lock (146), the IDE start (147) and IntelliJ 2026.3 as the driven IDE (309). |
| The playbook on LSP4IJ 0.30.1 | 329 `d7a774e39f` Offer server save formatting in IntelliJ (UP02)<br>330 `cc2af2e23f` Open bundled library sources as the server's virtual documents (UP25)<br>331 `f8a4fb271f` Check inline completion's invocation and selection natively (UP26)<br>332 `cfdd882cf9` Open a document link from Ctrl+Click, and retire the replacement gates (UP52)<br>333 `6fd1ad90fb` Run the debugger cases 0.30.0 implements in IntelliJ (UP30, UP33-UP34, UP45-UP48, UP50)<br>334 `b5934fbdc6` Check the exception hint, logpoints and hit conditions in IntelliJ (UP31-UP33, UP55)<br>335 `e2fc8f56c5` Call LSP4IJ 0.30.0's APIs directly in the playbook's probe (UP34, UP45, UP46)<br>336 `3e210714b1` Check lazy variables, hexadecimal values and paged variables in IntelliJ (UP35, UP36, UP42)<br>337 `36479c6381` Check that IntelliJ rebuilds its debugger views on invalidated (UP40)<br>338 `19443d3b9c` Check what a chosen completion inserts in Evaluate Expression (UP37)<br>349 `71eeb66a87` Check two-range formatting, Go to Symbol and inlay tooltips natively (UP54, UP59, UP60)<br>350 `0401ff56d5` Read a signature without parameters in the playbook<br>351 `14e65bb133` Fix the native run's X132, X146 and X254 for LSP4IJ 0.30.0<br>352 `7ac73fc921` Fix the native run's X254 for LSP4IJ 0.30.0<br>353 `02d051f201` Check X254's library view through the server<br>354 `80a90a86ea` Read X5's library target from the server until LSP4IJ connects it<br>355 `ed0c55c276` Wait for X131's Ctrl+Click resolve in the console's trace<br>358 `840aa933fc` Expect X20's signature without parameters in VS Code<br>365 `d72a3fa0b2` Expect an expression editor's fragment as an Ecstasy file, as LSP4IJ 0.30.0 makes it<br>370 `4624cbbeea` Ask LSP4IJ whether a file's diagnostics are still to be painted (UP75)<br>371 `dd4ce1cbba` Restart with X259's change still pending, as LSP4IJ closes it cleanly (UP09)<br>375 `8dd6fe6653` Ask X254's definition again when the restarted server retires its analysis<br>376 `d08913d8dc` Check X350 in IntelliJ through the server's library documents (UP25)<br>378 `7cda3d612b` Mark IntelliJ's X350 partial: Go to Definition doesn't navigate inside a library view<br>399 `7313d05411` Record LSP4IJ 0.30.1's IDE error for a stopped server's closed documents as known in the playbook (UP81)<br>402 `b92b510e79` Type with linked editing on in IntelliJ's X133, now that LSP4IJ 0.30.1 has it (UP53)<br>624 `856c92b8c6` Say what the IntelliJ playbook's UP07 waits are, and reopen the intention menu once nothing could show it<br>683 `f86e1a0f37` Tag the playbook's Language Servers view opening as UP98, and name UP73 in StructureViews' stale symbols TODO | The cases that check LSP4IJ 0.30's fixes natively, and the case fixes the new version needed. With the playbook written for 0.30.1 from the start, these fold into the cases they change. |
| Individual playbook case fixes | 85 `fe62371744` Wait for LSP4IJ to reopen X259's consumer after the restart<br>86 `c655f8493e` Send X259's library edit to the old server before the restart<br>87 `882e0a2db4` Wait for X257's Invoked request to reach the LSP console<br>88 `9d209c1dc5` Reopen a popup under inspection after the IDE was deactivated<br>175 `4d83ae34ce` Give X145 a reference search that waits until it is canceled<br>282 `bcea8cae07` Wait for a fully decorated editor before the UP17 probe's decorated replacement<br>291 `cd84b4b375` Make the UP17 probe's decorated replacement start past the highlighter tree's root<br>303 `3fa8a490da` Treat the driver's own Structure tree expansion timeout as not yet expanded<br>320 `fdf3c0b869` Ask the Structure view again when LSP4IJ before 0.30.0 keeps an edit's empty symbols<br>382 `653fe189de` Wait in the IntelliJ playbook until LSP4IJ's Go to request ends, and close a modal dialog a case leaves open<br>445 `37e189dacd` Give the VS Code client its own handler of the server's messages back after the playbook's CFG2<br>536 `79b591b55d` Open a companion destination in IntelliJ's playbook after the quick fix's edit has changed it (X214)<br>611 `9eb7b779bf` Wait for a moved type's files in VS Code's playbook while VS Code's events of them come, not for a fixed 30 s<br>612 `af6f389701` Let one case's failure in VS Code's playbook fail that case alone, and restore the editor, not end the run<br>619 `b200df6d56` Wait for the IntelliJ playbook's Structure tree as the tour's waits do, not with the driver's fixed ten and five seconds<br>622 `04af0af9bc` Find the IntelliJ playbook's Structure window by its own title, not by names that the Project window can have<br>629 `f735d8bc7e` Give the editor the keyboard in VS Code's playbook again until it takes, and wait for the workbench's widgets while it works, not for fixed seconds<br>631 `4cfb2811e2` Report a VS Code playbook case that fails with a known host bug's exact symptom as a known host failure, apart, and leave the run green<br>633 `37d31b112c` Press X130's Redo only once VS Code's Undo has ended with its didRenameFiles, not as soon as the folders are back on disk<br>647 `f67b184c45` Wait in VS Code's playbook while what could end a wait or a case is under way, not for fixed bounds<br>662 `44951ffefd` Wait in a native Go to check until the EDT has run LSP4IJ's answer, before the case closes its file<br>663 `e43f8bf45a` Fail a playbook wait for a refactoring's edit at once with the IDE's refusal, and by the idle rule<br>666 `e519cef861` Make the VS Code harness's own waits hear only what they are fed, and count no change of the window's focus as work<br>667 `ff24427b6c` Make X27's folders one at a time in VS Code, each once the server heard of it, and wait for the watcher's events of Bad.x<br>674 `ca592d784f` Drive the IDE's refusal of a file rename by notification in X128, and the rename dialog's error text in X58 | Fold each into the case it fixes. 320 (an LSP4IJ before 0.30.0) can go: 0.30.1 is the baseline. |
| Playbook cases added after the catalog | 22 `b0ed7a84c9` Cover embedded build, run, debug launches and the adapter chooser in the shared playbook<br>241 `02a60d250f` Add playbook cases X342-X349 for xunit tests, in both editors<br>281 `b49f620f3b` Add playbook case X350 for navigation inside an XDK library's source, in both editors<br>293 `190eaa598c` Check IntelliJ's Project Errors in X341: a closed member's errors without a Build, once after one<br>296 `e5a4a84d23` Check in X341 that only the provider lists a Build's errors, and read the Build window's messages by their target<br>58 `2f664c7c89` Check Run to Cursor in both editors<br>64 `2e3bfd08a2` Check Reset Frame and function breakpoints in IntelliJ, for LSP4IJ's fixes<br>66 `4391318621` Check data breakpoints, Pause, exception filters and loaded sources in IntelliJ<br>67 `9465fd449c` Check a document link's Ctrl+Click in IntelliJ's X131<br>574 `13e956c0db` Check in both editors' X269 that the memory policy and the maximum heap reach the restarted server, and that JVM options win<br>575 `4246c1e97d` Add X352 to both editors' playbooks: a loop's label, its hover, highlights, references, definition and renames<br>576 `e745b91e7b` Add X353 to both editors' playbooks: a constructor's parameter with a finally block, from its body and a named argument<br>577 `5ef7dda409` Add X354 to both editors' playbooks: Build and Run in the automatic build mode, beside a Gradle build and without one<br>578 `0cf700b58a` Add X355 to both editors' playbooks: tests that don't show, of a module that doesn't parse and of one whose dependency has an error<br>579 `9672c5281d` Add X356 to both editors' playbooks: Go to Symbol in Workspace finds the XDK's declarations, read-only<br>580 `2d0c068fef` Add X357 to both editors' playbooks: Organize Imports removes an unused import and sorts the rest, in one edit<br>581 `be9ec48e06` Add X358 to both editors' playbooks: hover and Quick Documentation of the XDK's types and methods show their doc comments<br>582 `4a9a2604b2` Add X359 to both editors' playbooks: Go to Definition on a named argument of an XDK method opens its parameter, read-only<br>583 `6b3d9e6d3a` Add X360 to both editors' playbooks: a method's type parameter named in a lambda is the method's<br>648 `de74e8afd6` Describe X361–X366 in the playbook catalog and the manual test plan: formatting from .editorconfig, and a folder on another XDK<br>650 `c415b71acb` Add X361–X366 to the VS Code playbook<br>651 `58fca6ecb8` Add X361–X363, X365 and X366 to the IntelliJ playbook<br>655 `a1b955bfa7` Read X366's Gradle run output in VS Code's task terminal, check its notice always, and make its XDKs from this tree's installDist<br>657 `229a5f1b70` Open X366's and X303's Gradle builds as IntelliJ projects of their own, whose Build Project runs Gradle | New cases (run and debug, X342-X349, X350, X341, Run to Cursor, debugger checks, X131): keep with the catalog, or with the feature PR whose behaviour they check. |
| Playbook documentation | 118 `d709b52400` Give the playbook catalog's size as its 342 cases everywhere<br>122 `56d819aca5` Point the playbook instructions at the playbook container<br>127 `cbc97be5a8` List the test and debug-task messages and a test row in the playbook's 18a<br>526 `b6622a608a` Drop the retired X273-X275 from the scope that the VS Code playbook's results.json reports | Fold into the catalog's documentation. |
| What a failing diagnostics wait saw: whole server traces and what LSP4IJ holds | 469 `39a9f5e1bb` Keep each language server's whole trace in playbook runs, with what each diagnostic pull answered<br>470 `07a8c597e2` Say in the tour's failing diagnostics waits what LSP4IJ holds, and in a popup step what could close it | the playbook keeps each server's whole trace, with each pull's answer at DEBUG only, and the tour's waits and popup steps say what LSP4IJ holds and what could close them |
| Playbook traces: compressed, kept whole for failures and the newest pass | 489 `1c135fbb16` Compress the playbook runs' traces once a run ends, and keep whole traces only for failures and the newest passing run | the pruning compresses a finished run's traces, keeps the newest 10 failed runs and the newest passing run of each mode whole, and judges pass and fail from results.json |
| Test code shared instead of copied | 537 `521960c8fb` Share the IntelliJ playbook executors' repeated steps instead of copying them per case<br>538 `6cc978c425` Share the playbook probe's breakpoint states, variable paths and child nodes<br>539 `d9f66d23b3` Share the IntelliJ tour's repeated test-run, attach and adapter steps<br>540 `94ec80da37` Launch XtcDebugServerTest's session through shared helpers instead of repeating the steps<br>541 `0e9292a7ff` Share the playbook's semantic-token reads, workspace models and xunit case heads<br>542 `055d8b52cf` Share the plugin unit tests' disk files, connection, waits and opens through LightEditor<br>543 `a019a5cd7b` Start the lsp-server run tests' debug sessions through one fixture instead of copying the setup<br>544 `61898a2e94` Share the lsp-server adapter tests' source writer and text edit application<br>545 `16f93e7730` Share the embedding's incomplete analysis in the header tests, and merge their identical cases<br>546 `7b6229b5c8` Shorten the code action tests with the shared edits and per-class helpers<br>547 `f52f506043` Share an adapter with a module compile hook among the tests that count or hold compiles<br>548 `3385be52c0` Share the rename tests' App.x workspace, rename-at-offset and library/consumer fixtures<br>549 `1288e0b87e` Merge FormattingConfigRoundTripTest's mock clients and server setup<br>550 `4901f5d515` Apply the missing member, extraction and initializer tests' edits with the shared apply<br>551 `15534c7a95` Check XdkMemberUseTrackerTest's renames of foo through one helper<br>552 `58f33adc60` Share the marker comment position of the navigation, lookup and occurrence tests<br>553 `5a11470e4f` Fix the ten detekt findings the test deduplication brought: a named analysis, two commented overrides, TestConsole's file<br>571 `3b7dab9f2b` Share the VS Code playbook's fixture steps across its files: one module, a Gradle model, the server's status, the outside-uses message<br>572 `ac880ec486` Run the VS Code playbook's debug cases through one Debugger, its runs through Executions, and its tests through one TestWatch<br>573 `e4c0d4b6b7` Share the VS Code playbook's completion and argument steps: names without snippets, a replaced range, a signature, an accepted name<br>599 `634e3bb0d8` Make lang's three copies of Awaiting.kt one test fixture, org.xvm.testing's, in a new project, lang/test-support | the duplicated test code CPD found in lsp-server, dap-server, the plugin's unit tests, the playbook, its probe and the IntelliJ tour, shared as helpers and fixtures without dropping a check |
| Narration of the editor tours | 669 `4b6c5d9a1d` Write the narration of the IntelliJ and VS Code tours, a paragraph per section and step<br>670 `056397238c` Narrate editor tours with local voices and synchronized subtitles | The tours' narration, a paragraph per section and step, and its local voices with synchronized subtitles. |

Kept as they are:

- 43 `65289b5566` Take LSP4IJ from a Marketplace channel, and keep the playbooks' checks and roots clean
- 74 `c91d56318a` Apply X103's rename as a refactoring and check the member after Undo
- 187 `8011b64888` Check that Debug of Current File launches an Ecstasy configuration
- 189 `e195bc4855` Check 7a.9 against the compiler's error budget, which the server keeps
- 190 `c6eaedbc29` Run the VS Code playbook after the extension suite, not with it
- 200 `c1fa3bb818` Count the code actions at the tour's unused import and unused local
- 247 `c7d469c752` Expect the card game's Hand to keep heading when Safe delete removes display
- 263 `f491da6508` Print both compiler playbooks' progress per case in the build's output
- 279 `0b438301c0` Keep Python bytecode out of the repository

## Topic P13: Documentation, build and CI

**Scope.** The lang docs and READMEs, the configuration reference, packaging and install tasks, the PR previews, and build hygiene. Fold feature documentation into the feature PRs where it describes them; keep the rest here.

**Builds on** the PRs it documents. **Commits:** 50 now, about 6 after squashing. **Added lines:** 6,886 main, 376 tests.

| Join into | Commits | Why |
|---|---|---|
| The lang documentation | 21 `0d28251269` Rename the compiler guide and testing documents, and correct stale documentation<br>68 `c84a7e4314` Drop the references to documents and plans this branch does not carry<br>69 `a1ce98add4` Describe debugging, and the run changes, in the server and editor READMEs<br>120 `270928d694` Fix lang/README's task paths, versions and feature summary<br>123 `20448f7cba` Use American spelling in the shippable docs<br>124 `4650b2c8d9` Name testing in the embedded build and run index entry<br>125 `a9f0b986c3` Name the editors' UI as it reads, Ecstasy, where the docs said XTC<br>126 `c76e7fd966` Call the server and the IntelliJ plugin by their names in the lang docs<br>128 `aeab3fde29` Say that every adapter needs Java 25 in editor-setup.md<br>283 `dd0bb56e4e` Add lang/doc/configuration.md, one reference for the lang tooling's configuration<br>290 `581f3dfa11` Correct six statements in the lang docs that the configuration reference found out of date<br>305 `6da116495e` Point the docs' line citations at the lines today's changes moved<br>639 `4f7061b9a3` Pad the aligned Markdown tables under lang/ so their columns line up again | Twelve documentation commits, most of a few lines (names, spelling, task paths, line citations): one or two commits, or each folded into the PR it documents. |
| Publish previews of the editor plugins from a pull request | 315 `3e1d491db5` Publish previews of the IntelliJ plugin and VS Code extension from a pull request<br>316 `9a66390918` Name the previews "Ecstasy Language Support (bleeding edge)", and warn of a trailing space in the repository URL | 316 names and checks 315's previews. |
| Packaging tasks and build defaults | 273 `5e110144e0` Add IDE plugin packaging and install tasks, and quiet vsce's file tree<br>317 `b8fafe74fe` Leave the lang build out of the root build by default again<br>379 `d5b2816738` Suppress UnstableApiUsage where the build still calls incubating Gradle API unsuppressed<br>284 `6886f6008a` Say in AGENTS.md that gradle.properties turns the lang build flags on<br>561 `6e4f559618` Say what MarketplaceListingTest's listing numbers are: a real listing's, and which of them the reader uses | Install tasks, the lang build left out of the root build by default, incubating API suppressions. Check 284 against 317: 284 says gradle.properties turns the lang flags on, 317 turns them off. |
| The user guide, with screenshots from the tours | 423 `226f8910a4` Add a user guide for the Ecstasy language tooling, with screenshots from both editor tours<br>425 `aa8905a997` Make the user guide's screenshots from tagged tour steps, rebuilt by guide.py from any tour run<br>428 `2062ecc592` Show IntelliJ and VS Code side by side in the user guide wherever both tours show the feature<br>429 `69e854daef` Move the user guide into lang/doc/user-guide, with its screenshots in images<br>433 `4108469dc0` Say in the user guide that embedded tests run with the server's XDK and xunit, not the build's<br>434 `ce4731ceb5` Give testing its own chapter in the user guide: write, find, run, read, rerun, debug, build modes, troubleshooting<br>451 `fef8e85c82` Say in the user guide what a rename doesn't change or check<br>467 `07b1ad21c9` Tighten the user guide: one place for each fact, plainer sentences, and what a newcomer needs<br>468 `381f4e9243` Split the user guide into a landing page, one page per chapter, and features and shortcuts pages<br>473 `e8f16aa3e1` Mark the user guide's keys up as keys, and the names it left plain as code<br>474 `4023d6d159` Add an index of every page and section of the user guide to its landing page<br>475 `3c4ccfa499` Give the user guide's long sections subsections, and its index the third level<br>476 `7b91acba67` Box the user guide's single screenshots with their captions, as its pairs are<br>525 `23cd3df46d` Correct the user guide where the playbooks show it wrong, and add links and implement or override<br>596 `51a58657ef` Say in the user guide that only a parse error hides a test module's tests, and how IntelliJ finds the XDK's symbols | the guide, its testing chapter and its screenshots, made from tagged tour steps |
| Opt-in static analysis of lang: detekt and CPD | 497 `76d5d208d2` Add opt-in static analysis to lang: detekt over its Kotlin, and CPD over its Kotlin and TypeScript<br>505 `f9f64128c4` Configure lang's detekt for its style, and baseline what is left, so that a run reports only new findings<br>506 `79afbd9e7d` Find duplicated code in lang as IntelliJ's "Duplicated code fragment" inspection does, renamed copies too<br>521 `c60cd24b86` Declare lang's detekt and PMD tool configurations with create(), not the delegated property Gradle 9.9 deprecates | lang's tasks for detekt over its Kotlin and CPD over its Kotlin and TypeScript, reporting only, not in check; the two tools' version pins in the root catalog go to X5 |
| Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | 507 `cfe14ce095` Keep the cause of a refused settings change, undo or range format, which detekt found swallowed<br>508 `efd4faf5f2` Fix detekt's small findings in the language server: an unused parameter, an empty flush, shadowed its, range loops<br>509 `2592fd108f` Narrow two of the 55 catch-alls that detekt found in lang's main code, and keep the rest, which are deliberate<br>510 `7b79b98173` Share the IntelliJ plugin's duplicated action and Enter-repair code: XtcProjectAction, blockSplit and repair<br>511 `03c28c39ca` Share the language server's location requests and edit conversion, and say the semantic tokens setting once<br>512 `d2db02b3de` Share the tree-sitter code's duplicated helpers: shorthand properties, typed declarations, a template's end<br>513 `e3f41c6ced` Share the compiler adapter's duplicated refactoring code: a source's plan and edit, a removal, a module's alias<br>514 `a8611f36b2` Escape a C char literal in one place in the scanner generator: escapeForC, which CCodeDsl had twice over<br>515 `5a7c57ccc5` Build the extension's invalid-settings message once, and offer a Gradle build's Test and Clean tasks once for either build mode<br>516 `b26a07f6b4` Share the language server's cancellation-owning future and its formatter's parenthesis search<br>517 `e0e0f9a4bd` Generate TextMate's operator patterns from one list of categories, not seven copies of the same block | detekt's and the duplicate checks' (CPD, IntelliJ's) findings fixed in lang's main code; it touches files of L1-L9, so it goes last, in L10, or is divided by path into each file's PR when the PRs are cut |

## Notes for review

- X1–X3 are the breaking listener and embedding API across `org.xvm.asm`, `compiler` and `api`; release 0.5.0 is
  the agreed boundary ([remaining.md, section 5](doc/errs/remaining.md#5-pull-requests-and-the-release)). Master's
  callers take the explicit-listener contract.
- X1 is the successor of the closed #683 and #685: one PR, as #685 was, not #680–#682's pieces again.
- `errs/compiler-semantic-facts-20261009` and `errs/compiler-partial-analysis-20261009` are stale snapshots of
  X2's and X3's compiler work; build X2 and X3 from #693, not from them.
- X4 holds the javatools half of the debugger (about 7k lines in `org.xvm.runtime`), most of it in commits split
  with L9, so it is assembled by path. The plugin's debug options need the javatools agent; gate plugin changes with
  `:plugin:validatePlugins` and a real task run. The xtc tool and xunit fixes in it (107, 178, 199, 386) are
  independent of each other and could go as one-commit PRs.
- X5's CI and preview-publishing changes need a maintainer's go-ahead; 42's AGENTS.md comment rule can go alone.
- L6 is written against LSP4IJ 0.30.1, so the workarounds that 0.30.x retired never appear; every workaround left
  carries its `TODO LSP4IJ: UPxx` tag.
- L10's playbooks and tours run in the container only.

## Doing it

1. Start each PR's branch from the one before it in the merge order (X1 from master), and take its commits in their #693 order, each divided at lang/ and, for commit 8 and the mixed commits, by path.
2. Join each group with an interactive rebase (`fixup`/`squash`), keeping the group's earliest commit as the message to edit; a "fold into" group goes into the commit that introduced what it fixes.
3. After every joined commit: compile, and run the affected tests; after every PR: the javatools suite for an xvm PR, the lsp-server suite for a lang PR, and from L6 on one playbook run in the container. Nothing in this plan was compiled.
4. Compare the end: after L10, the tree must equal #693's tip (the document colors and monikers left out on purpose are deleted by #693's own later commits, so the trees still match).

## Limits of this plan

- It reads commits, not a build: a group that looks like one change can still need its middle steps to compile, and a "fold into" can conflict. Each squash has to be checked by compiling.
- The sizes count added lines; renames and moved code count as added.
- A few commits could sit in either of two PRs (a run fix that the debugger needs, a test case of a feature); the table puts each in one, and moving it is cheap.
- 384 (errs' regression tests) holds tests for P1 and P2; divide it by test class.

## Appendix: every commit

| # | Commit | Topic | xvm PR | lang PR | Group | Subject |
|---|---|---|---|---|---|---|
| 1 | `458612b98f` | P1 | X1 | — | Keep, cache and report module repository read failures | Preserve module repository read failures without blocking usable candidates |
| 2 | `5bd9c575fe` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Separate diagnostic reporting from listener abort policy |
| 3 | `5fd5d59271` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Require explicit compiler listeners and reasons for silence |
| 4 | `42e4c6dc29` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Scope parser diagnostics and restore validation listeners on every exit |
| 5 | `72089c07d9` | P2 | X2 | L2 | Expose host compilation outcomes, snapshots, cancellation and cached diagnostics | Expose host compilation outcomes, snapshots, cancellation and cached diagnostics |
| 6 | `cc6de5fdd2` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Expose compilation-owned syntax and resolved semantic facts |
| 7 | `826377aa97` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Expose recovery, cursor fitting and declaration analysis to compiler hosts |
| 8 | `aff745614c` | P4 | X5 | L1, L2, L3, L4, L5, L6, L7, L8, L9, L10 | Integrate compiler-backed language support (split by package, see below) | Integrate compiler-backed language support with IntelliJ and VS Code |
| 9 | `b1de2edcfc` | P1 | X1 | L2 | Keep, cache and report module repository read failures | Report repository read attempts without inferring dependency failures |
| 10 | `ca4ae6726b` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Clarify tooling contracts and isolate partial AST helpers |
| 11 | `0e55f9f32f` | P1 | X1 | L2 | Keep, cache and report module repository read failures | Keep unchanged repository read failures cached until file metadata changes |
| 12 | `c171333225` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Verify compiler output without binary AST dependencies |
| 13 | `b8586ff156` | P4 | X5 | L1, L2 | Isolate the LSP test workers and split them into tiers | Isolate parallel LSP test workers and keep CI and lint checks clean |
| 14 | `4f0c92a3d8` | P7 | X5 | L6 | — | Verify the LSP4IJ APIs the plugin uses, and prepare the runIde sandbox |
| 15 | `f782c84830` | P2 | X2 | L2 | Document compiler support for the language server | Document compiler support for the language server |
| 16 | `b9f70d76d1` | P6 | — | L4 | Rename guards and proofs | Guard code actions and renames at synthetic bodies and locked library sources |
| 17 | `0d226f1e99` | P7 | — | L6 | — | Restart editor-owned language servers from a project-scoped CLI |
| 18 | `23aa3d771f` | P3 | X3 | L2 | Group source bindings and clean up the compiler AST | Group source bindings, clean up the compiler AST and share duplicated code |
| 19 | `ea599001ec` | P1 | X1 | L2 | Require explicit error listeners, separate reporting from abort policy | Route repository and runtime reports through error listeners |
| 20 | `a65af3a131` | P9 | X4 | L8 | Build and run with the embedded compiler, the default build mode | Build and run with the embedded compiler in the server and both editors |
| 21 | `0d28251269` | P13 | X5 | L10 | The lang documentation | Rename the compiler guide and testing documents, and correct stale documentation |
| 22 | `b0ed7a84c9` | P12 | — | L10 | Playbook cases added after the catalog | Cover embedded build, run, debug launches and the adapter chooser in the shared playbook |
| 23 | `e6cee48371` | P4 | — | L1, L2 | Keep documents current and the server responsive | Keep documents current and the server responsive, and name its own diagnostics |
| 24 | `ab5fae1cb0` | P4 | — | L1, L2 | — | Stop advertising features that do not work, and warn when Tree-sitter falls back to the Mock adapter |
| 25 | `bebe9e7ee9` | P9 | — | L8 | Run the editor's text unsaved, with console input | Let embedded runs read console input in both editors |
| 26 | `dd18fb1e48` | P9 | — | L8 | Reuse unchanged modules, rebuild when files change while compiling | Build the editor's snapshot and reuse unchanged modules in embedded builds |
| 27 | `70d1f8564e` | P9 | X4 | L8 | Build and run with the embedded compiler, the default build mode | Make embedded the default build mode, chosen per editor |
| 28 | `e53e66a518` | P4 | — | L1, L2 | Keep documents current and the server responsive | Judge file events against a running analysis and apply them in order |
| 29 | `695d994729` | P9 | — | L8 | Supervised execution workers | Run programs side by side in supervised execution workers |
| 30 | `571aed1804` | P9 | X4 | L8 | — | Find entry methods through the module's type and pass them with their arguments |
| 31 | `90a7d03240` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Keep indentation while typing, and lay out switches as the XDK does |
| 32 | `5f3e06da14` | P7 | — | L6 | — | Read in cancellable read actions where a long read could freeze IntelliJ |
| 33 | `bac036fc42` | P9 | X4 | L8 | Supervised execution workers | Fix two close races in embedded runs and cover the embedding API's runs |
| 34 | `3ff2e8bef0` | P9 | X4 | L8 | Run the editor's text unsaved, with console input | Build and run the editor's text unsaved, and report why a run cannot start |
| 35 | `a9ed71ba26` | P4 | X3, X5 | L1, L2 | Style and concurrency fixes of the new classes | Declare fields first and use plain names in the new classes |
| 36 | `3107ff83d3` | P4 | — | L1, L2 | Integrate compiler-backed language support (split by package, see below) | Remove the document-color prototype |
| 37 | `a1feee8963` | P6 | — | L4 | Moves: rename adopted properties, widen extraction, move and rename roots | Rename adopted properties, widen extraction, and move and rename discovered roots |
| 38 | `0dd71149cd` | P9 | — | L8 | — | Show a Run icon in IntelliJ's gutter, and build a generated project with real Gradle |
| 39 | `2b3cbadc5b` | P9 | X4 | L8 | Supervised execution workers | End runs and workers cleanly, and measure them without waiting for the collector |
| 40 | `adff281c40` | P7 | — | L6 | — | Cancel IntelliJ requests whose connection ends |
| 41 | `61afe08a2c` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Stop the lexer at a source's end and keep diagnostics that only look like duplicates |
| 42 | `204a0455e5` | P4 | X3, X5 | L1 | Keep the build's jars whole and fail on compiler warnings | Keep the build's jars whole and its test runs focused |
| 43 | `65289b5566` | P12 | X5 | L10 | — | Take LSP4IJ from a Marketplace channel, and keep the playbooks' checks and roots clean |
| 44 | `a85a5c739c` | P4 | — | L1 | Style and concurrency fixes of the new classes | Synchronize the semantic token history that concurrent queries share |
| 45 | `2466da4319` | P11 | — | L5 | — | Keep moved module containers as missing inputs, and stop refetching library documents |
| 46 | `de10298597` | P10 | X4 | L9 | Debug through the language server | Debug programs from VS Code and IntelliJ through the language server |
| 47 | `fb0c6ab5da` | P10 | X4 | L9 | — | Show a stopped frame's variables, and step over, into and out of calls |
| 48 | `2997e6bf03` | P10 | X4 | L9 | Stop at exceptions, pause, stop on entry | Stop at exceptions, pause a running program, and stop on entry |
| 49 | `5dbf935aa5` | P10 | X4 | L9 | — | Evaluate watches and hovers on paths in a stopped frame |
| 50 | `4918f5ac2a` | P10 | X4 | L9 | Conditional breakpoints, hit counts, logpoints | Conditional breakpoints, hit counts, logpoints and exception classes |
| 51 | `9e5f1ced20` | P10 | X4 | L9 | — | Evaluate expressions with operators without running the program's code |
| 52 | `28464dd70a` | P10 | X4 | L9 | — | Leave the runner's frames out of the debugger's stacks and traces |
| 53 | `2e9c034761` | P10 | X4 | L9 | — | Run code typed in the Debug Console on the stopped fiber |
| 54 | `4389a932b0` | P10 | — | L9 | — | Stop at the program's first line from IntelliJ's configuration |
| 55 | `abb0b455f3` | P10 | X4 | L9 | Lazy properties and their time limit | Lazy properties, hexadecimal values, paged arrays, Set Value, completions |
| 56 | `75ca0aadef` | P10 | — | L9 | — | Place breakpoints on the lines a debugged program was built from |
| 57 | `ae7f5b38dc` | P9 | X4 | L8 | Supervised execution workers | Soak runs and debug sessions on one worker, and let finished runtimes go |
| 58 | `2f664c7c89` | P12 | — | L10 | Playbook cases added after the catalog | Check Run to Cursor in both editors |
| 59 | `bee4f93a08` | P10 | X4 | L9 | — | Show library frames in their bundled source, every fiber, and modules |
| 60 | `645b3041be` | P10 | X4 | L9 | — | Step into a chosen call of the stopped line |
| 61 | `d86096cf5e` | P10 | X4 | L9 | — | Stop where a method of a name is entered |
| 62 | `8bfe823fb0` | P10 | X4 | L9 | Restart a stopped frame | Restart a stopped frame, which its caller then calls again |
| 63 | `14ee61143b` | P10 | X4 | L9 | — | Stop once a watched field of an object has changed |
| 64 | `2e3bfd08a2` | P12 | — | L10 | Playbook cases added after the catalog | Check Reset Frame and function breakpoints in IntelliJ, for LSP4IJ's fixes |
| 65 | `a5d5554348` | P10 | — | L9 | — | Answer inline values with the stopped method's variables |
| 66 | `4391318621` | P12 | — | L10 | Playbook cases added after the catalog | Check data breakpoints, Pause, exception filters and loaded sources in IntelliJ |
| 67 | `9465fd449c` | P12 | — | L10 | Playbook cases added after the catalog | Check a document link's Ctrl+Click in IntelliJ's X131 |
| 68 | `c84a7e4314` | P13 | — | L10 | The lang documentation | Drop the references to documents and plans this branch does not carry |
| 69 | `a1ce98add4` | P13 | — | L10 | The lang documentation | Describe debugging, and the run changes, in the server and editor READMEs |
| 70 | `8ff2f5a5f9` | P6 | — | L4 | Rename guards and proofs | Prove a rename past a register the semantic model cannot place |
| 71 | `cf303e8f58` | P8 | — | L7 | Fold into the extension's client commit | Drop the startup workarounds that vscode-languageclient 11.0.0 makes unneeded |
| 72 | `bf79261e06` | P10 | — | L9 | Debug through the language server | Send a step's response before the stop where the step ends |
| 73 | `c0405c64b1` | P6 | — | L4 | — | Inline every use of a private member and remove it |
| 74 | `c91d56318a` | P12 | — | L10 | — | Apply X103's rename as a refactoring and check the member after Undo |
| 75 | `9998105990` | P10 | X4 | — | Stop at exceptions, pause, stop on entry | Stop at an uncaught exception that only the runner would catch |
| 76 | `78500db317` | P6 | — | L4 | Safely delete an unused member | Safely delete an unused public or protected member |
| 77 | `9a159787c1` | P8 | — | L7 | Moves in the Explorer | Apply the Ecstasy edits of an Explorer move with refactoring auto-save off |
| 78 | `b32d9533a7` | P10 | X4 | — | Lazy properties and their time limit | Let a host give lazy variables' code longer than ON_DEMAND |
| 79 | `3183b4d0b2` | P10 | X4 | L9 | Attach the debugger to a program run with --debug, with the agent in javatools | Attach the debugger to a program run with --debug |
| 80 | `b76144e889` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Let SessionDebuggerTest's runs show they started before it ends them |
| 81 | `07dc43187c` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Let XdkLanguageServerTest's pending analyses publish before finish() returns |
| 82 | `c61a65da80` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Drop the sleeps FormattingConfigRoundTripTest takes before reading a stored reply |
| 83 | `04e7215840` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Let two run tests check what they claim instead of how long they wait |
| 84 | `32bc76db46` | P7 | — | L6 | Document notification order (net almost zero) | Drop the change a restart's retired document synchronizer still sends |
| 85 | `fe62371744` | P12 | — | L10 | Individual playbook case fixes | Wait for LSP4IJ to reopen X259's consumer after the restart |
| 86 | `c655f8493e` | P12 | — | L10 | Individual playbook case fixes | Send X259's library edit to the old server before the restart |
| 87 | `882e0a2db4` | P12 | — | L10 | Individual playbook case fixes | Wait for X257's Invoked request to reach the LSP console |
| 88 | `9d209c1dc5` | P12 | — | L10 | Individual playbook case fixes | Reopen a popup under inspection after the IDE was deactivated |
| 89 | `0871ad9667` | P10 | — | L9 | A library frame's source in a folder the VFS has not seen (net almost zero) | Let the VFS find a library frame's source before LSP4IJ reads the frames |
| 90 | `7ecb5b293f` | P12 | — | L10 | The playbook container and the IDE it drives | Run the IntelliJ playbook in a Linux container on a virtual display |
| 91 | `ab1a398206` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Let two SessionDebuggerTest cases check what their sleeps waited for |
| 92 | `7cc214bad7` | P4 | — | L1 | Keep documents current and the server responsive | Analyze again an open document whose analysis was retired without a replacement |
| 93 | `d9433b3bdd` | P12 | — | L10 | Diagnostics waits accept only a final report for the current text | Let the playbooks' diagnostics waits accept only a report for the current text |
| 94 | `fb73b3ccf1` | P12 | — | L10 | The playbook container and the IDE it drives | Fix the container's IntelliJ playbook runs: a user, an init process, JDK 25 and mavenLocal |
| 95 | `9ceb40cbda` | P4 | — | L1, L2 | Style and concurrency fixes of the new classes | Spell XtcTextDocumentService's analyze and analyzeOne the American way |
| 96 | `ff2345b7a5` | P10 | X4 | L9 | Debug Gradle-mode and command-line runs | Debug Gradle-mode runs in VS Code and IntelliJ |
| 97 | `ede8819d77` | P4 | — | L1, L2 | Keep the build's jars whole and fail on compiler warnings | Fail the lang build on compiler warnings, and fix the ten it had |
| 98 | `665cb623e3` | P9 | X4 | — | Gradle plugin fixes | Don't reuse a module compiled in another copy of the project |
| 99 | `09c040d27a` | P7 | — | L6 | — | Keep the language server running while a run or debug session uses it |
| 100 | `a602403110` | P12 | X5 | L10 | The playbook container and the IDE it drives | Run the editor playbooks in the container from Gradle, with any engine |
| 101 | `63c7d609e9` | P10 | X4 | L9 | — | Continue, step or pause one fiber while the others stay stopped |
| 102 | `4035831765` | P5 | — | L3 | — | Link a local's ranges when the caret is just after its name |
| 103 | `21bf92ae04` | P10 | X4 | — | — | Test that a part of a value's variables from past its end is empty |
| 104 | `fcfb37a177` | P10 | — | L9 | Debug Gradle-mode and command-line runs | Debug a command-line run: xtc run runs the program, which connects |
| 105 | `0e6090e06a` | P10 | X4 | L9 | Attach the debugger to a program run with --debug, with the agent in javatools | Move the debugger agent into javatools, with the protocol as records |
| 106 | `46802880bb` | P10 | — | L9 | — | Keep a debugged task's last output, and X325's queued fiber |
| 107 | `9e517dcd22` | P9 | X4 | L8 | xtc deduction of a project's modules and its test module | Let deduction find a named module in src/main/x beside other sources |
| 108 | `4e88bf3139` | P9 | — | L8 | Run and debug a module's xunit tests, reported as xunit's JSON events | Run and debug a module's xunit tests from the editors, embedded |
| 109 | `330e3595ce` | P4 | — | L2 | Style and concurrency fixes of the new classes | Compile a closure as a fold, without mutable accumulators |
| 110 | `852e6c2754` | P9 | — | L8 | IntelliJ's test console: run, debug, rerun failed tests | Run and debug Ecstasy tests from IntelliJ, in its test console |
| 111 | `bc2df3a9ac` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run and debug tests in Gradle and command-line mode, from both editors |
| 112 | `f163bb3bf8` | P9 | — | L8 | Run and debug a module's xunit tests, reported as xunit's JSON events | Report tests as xunit's own JSON events, which the language server reads once |
| 113 | `5becfecc3c` | P9 | — | L8 | Supervised execution workers | Lift the lazy-value time limit for the embedded execution tests' worker |
| 114 | `1b5ed750db` | P10 | X4 | — | Attach the debugger to a program run with --debug, with the agent in javatools | Debug with the agent jar's provider by its name, and javatools' own without one |
| 115 | `52fdf5748a` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Keep the doc comments of properties and methods on their structures |
| 116 | `f4f6e2f5dc` | P10 | X4 | L9 | Describe debugging in the READMEs | Describe the debugger's attach and R9-R12 features in the READMEs |
| 117 | `af7408c21a` | P9 | X4 | L8 | Describe running and testing in the READMEs | Describe running and debugging tests from both editors in the READMEs |
| 118 | `d709b52400` | P12 | — | L10 | Playbook documentation | Give the playbook catalog's size as its 342 cases everywhere |
| 119 | `9d82379a19` | P8 | — | L7 | — | List every VS Code command in the extension README, by its own title |
| 120 | `270928d694` | P13 | — | L10 | The lang documentation | Fix lang/README's task paths, versions and feature summary |
| 121 | `0b9389a631` | P9 | — | L8 | Describe running and testing in the READMEs | List the editors' test, attach and debug-task sources, and when xtc is needed |
| 122 | `56d819aca5` | P12 | — | L10 | Playbook documentation | Point the playbook instructions at the playbook container |
| 123 | `20448f7cba` | P13 | X5 | L10 | The lang documentation | Use American spelling in the shippable docs |
| 124 | `4650b2c8d9` | P13 | — | L10 | The lang documentation | Name testing in the embedded build and run index entry |
| 125 | `a9f0b986c3` | P13 | X5 | L10 | The lang documentation | Name the editors' UI as it reads, Ecstasy, where the docs said XTC |
| 126 | `c76e7fd966` | P13 | — | L10 | The lang documentation | Call the server and the IntelliJ plugin by their names in the lang docs |
| 127 | `cbc97be5a8` | P12 | — | L10 | Playbook documentation | List the test and debug-task messages and a test row in the playbook's 18a |
| 128 | `aeab3fde29` | P13 | — | L10 | The lang documentation | Say that every adapter needs Java 25 in editor-setup.md |
| 129 | `382c41a8d0` | P10 | X4 | — | Describe debugging in the READMEs | Name javatools' debugger, agent and provider in its README |
| 130 | `4eac0abaf9` | P7 | — | L6 | — | Give IntelliJ's missing breakpoint pass count its own LSP4IJ fix |
| 131 | `af64087d09` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Complete a member access typed at the end of a line |
| 132 | `4abc916471` | P5 | — | L3 | Hover, inlay hint and code lens presentation fixes | Name a type by what it is when hovering its name |
| 133 | `8c8e42845e` | P9 | — | L8 | — | Deliver a run's events to dap-server's ProgramEvents, not a copy of it |
| 134 | `f7faf09c56` | P5 | — | L3 | Completion: keywords, types of other modules with their import, method calls | Complete with the language model's keywords and built-in types |
| 135 | `cc0dcf4209` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Share the formatter's empty-block skeleton and whitespace edits |
| 136 | `049c09c3cf` | P7 | — | L6 | — | Build an embedded run's process handler in one place |
| 137 | `ce693d8ca0` | P4 | — | L1, L2 | Style and concurrency fixes of the new classes | Name the properties that hold behavior or mutable state in camel case |
| 138 | `80f7209327` | P4 | X5 | L1, L2 | Isolate the LSP test workers and split them into tiers | Split the LSP tests into a fast default tier and complete runs |
| 139 | `3564431e0f` | P7 | — | L6 | Code Style page and live templates | Give Ecstasy its Code Style settings page |
| 140 | `86a19d1198` | P7 | — | L6 | Code Style page and live templates | Load the Ecstasy live templates, and offer them in Ecstasy files only |
| 141 | `6f7cc7df2a` | P10 | X4 | — | — | Debug a program that has an interface |
| 142 | `4c76d1ea88` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Lift SessionDebuggerTest's time limit to an hour |
| 143 | `910bf1dcd0` | P4 | X5 | — | Isolate the LSP test workers and split them into tiers | Let the compiler-consumer gate accept the default tier's later cases |
| 144 | `fe6cac0e2e` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Complete a member with the cursor right after its dot |
| 145 | `98ab252928` | P6 | — | L4 | Quick fixes: a const with toString, Create class, declared action kinds | Offer code actions in a module that has a const with a toString |
| 146 | `c261350e77` | P12 | X5 | L10 | The playbook container and the IDE it drives | Queue playbook container runs on one machine lock, each with its own export |
| 147 | `29eb043bef` | P12 | — | L10 | The playbook container and the IDE it drives | Start the playbook's IDE from one place, without the plugins it does not use |
| 148 | `507a987a32` | P12 | X5 | L10 | Detect hangs, not slowness | Let tests wait for a hang only, not for a fast machine |
| 149 | `931a41ee61` | P10 | — | L9 | Debug Gradle-mode and command-line runs | Wait for configurationDone before a debug session starts its program |
| 150 | `3f4d542325` | P12 | — | L10 | The IntelliJ tour, its recording and video | Record a tour of the IntelliJ plugin on a card game, checking what it shows |
| 151 | `3a2e41738e` | P11 | X2 | L5 | — | Show a library declaration's doc comment in hover, from its source |
| 152 | `b35d16348d` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Give Ecstasy files a PSI of the Ecstasy language |
| 153 | `f1648b712a` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Close a block that Enter opens after a { in an Ecstasy file |
| 154 | `9e33ced34c` | P7 | — | L6 | — | Remove unused imports with Organize imports, run from IntelliJ's Optimize Imports |
| 155 | `a846178f87` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Keep an Ecstasy file's brackets and words as plain text had them |
| 156 | `1efab496c2` | P5 | — | L3 | Hover, inlay hint and code lens presentation fixes | Give a constructor's finally block no references lens of its own |
| 157 | `80fbdde4ef` | P5 | — | L3 | Hover, inlay hint and code lens presentation fixes | Name an inferred local's type in its hint as the source names it |
| 158 | `21aea5af0d` | P9 | — | L8 | IntelliJ's test console: run, debug, rerun failed tests | Rerun only the failed Ecstasy tests from the test console |
| 159 | `a39b8f792e` | P10 | — | L9 | A line typed in the Debug console (net small) | Take a line typed in IntelliJ's Debug console to the debug session |
| 160 | `be711c34fd` | P2 | X2 | L2 | Expose host compilation outcomes, snapshots, cancellation and cached diagnostics | Report every class's errors from an embedded compile, not only the first's |
| 161 | `1f40e9179d` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Complete names and show a call's signature where they are typed at a line's end |
| 162 | `8e4e19d7ba` | P5 | — | L3 | Completion: keywords, types of other modules with their import, method calls | Complete a type of another module where a statement starts, with its import |
| 163 | `d24462aee9` | P4 | — | L1, L2 | Style and concurrency fixes of the new classes | Copy a concurrent map's entries without failing when one goes meanwhile |
| 164 | `a9e3266d37` | P4 | — | L1 | — | Name a server's log session by the server alone, and tell a live one by its lock |
| 165 | `4f5710021f` | P7 | — | L6 | Undo of a server's edits | Undo a server's edit of one file without asking, as IntelliJ's quick fixes are |
| 166 | `ad91cf3bfc` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Make SessionDebuggerTest independent of how its threads are scheduled |
| 167 | `ba4af0e32f` | P6 | — | L4 | Moves: rename adopted properties, widen extraction, move and rename roots | Import a moved type where its new package's name is a property |
| 168 | `109a5be0d3` | P6 | — | L4 | Extract statements | Extract statements that use an injected local, passing its value |
| 169 | `ff5e012ed8` | P10 | X4 | — | — | Keep earlier debugger stops out of a clock alarm set for a given time |
| 170 | `1ab2894b22` | P9 | X4 | — | Runtime: report a dropped Future callback and a failed service shutdown | Report a Future callback that throws or that a terminated service drops |
| 171 | `e84f8f15df` | P6 | — | L4 | Prove code actions with incremental compiles | Prove only the code actions a request asks for, and share a revision's proofs |
| 172 | `8b5afb4def` | P4 | — | L1 | — | Keep the execution trace's events out of stderr and server.log |
| 173 | `4b30170251` | P4 | — | L2 | — | Let one source that discovery cannot read cost only itself |
| 174 | `ad989a1311` | P10 | X4 | — | — | Let a debugger condition name an enum value by its enumeration |
| 175 | `4d83ae34ce` | P12 | — | L10 | Individual playbook case fixes | Give X145 a reference search that waits until it is canceled |
| 176 | `c8410331ad` | P6 | — | L4 | Quick fixes: a const with toString, Create class, declared action kinds | Offer Create class for the diagnostic of a statement that constructs it |
| 177 | `40edaed273` | P6 | — | L4 | Extract statements | Extract statements from a selection of whole lines |
| 178 | `a6f858977b` | P9 | X4 | L8 | xtc deduction of a project's modules and its test module | Let xtc test, run and build take a project's test module with its modules |
| 179 | `eb271d9e01` | P9 | — | L8 | Build and run with the embedded compiler, the default build mode | Build a Gradle-imported project embedded in embedded mode |
| 180 | `0613cee562` | P4 | — | L2 | — | Keep a project's module, source and library order the same in every JVM |
| 181 | `270bd62cbe` | P7 | — | L6 | Held edits before completion and signature help (net small) | Send LSP4IJ's held edits before it asks for completions or a call's signature |
| 182 | `0c85a2fdf3` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Indent the rest of a line that Enter moves into the block it opens |
| 183 | `09634ef7bc` | P10 | — | L9 | Conditional breakpoints, hit counts, logpoints | Say on the debug console why a breakpoint's condition cannot be evaluated |
| 184 | `a440c0af81` | P4 | — | L1, L2 | Keep documents current and the server responsive | Answer requests that a restarted client sends while it opens its files again |
| 185 | `da647b8caf` | P5 | — | L3 | Completion: keywords, types of other modules with their import, method calls | Insert a method's call when its completion is chosen |
| 186 | `fddc3b344b` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Answer on-type formatting without waiting for the change to compile |
| 187 | `8011b64888` | P12 | — | L10 | — | Check that Debug of Current File launches an Ecstasy configuration |
| 188 | `a5e77b1643` | P9 | — | L8 | — | Report a stopped run's end without the failure its stop causes |
| 189 | `e195bc4855` | P12 | — | L10 | — | Check 7a.9 against the compiler's error budget, which the server keeps |
| 190 | `c6eaedbc29` | P12 | — | L10 | — | Run the VS Code playbook after the extension suite, not with it |
| 191 | `a923fa71f2` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Get a closed file's errors to IntelliJ from the server's workspace report |
| 192 | `6caabb4960` | P6 | — | L4 | Prove code actions with incremental compiles | Prove a code action by compiling only the modules its edit reaches |
| 193 | `121f8799f9` | P6 | — | L4 | Prove code actions with incremental compiles | Start a revision's code action compile from the previous one's, and log its cost |
| 194 | `8ab9d8e592` | P12 | X5 | L10 | Detect hangs, not slowness | Find a test's hang by the CPU it stops using, not by an hour on the clock |
| 195 | `76d29253af` | P10 | — | L9 | — | Show a stopped run as stopped, without what its stop made it print |
| 196 | `2a855f0f5e` | P2 | X2 | — | A spare key per thread in the hasher map | Give each thread its own spare key for a hasher map's lookups |
| 197 | `e16325bdaf` | P10 | — | L9 | Physical expression fragments (net small) | Make the debugger's expression fragment physical, which ends a paused session's daemon loop |
| 198 | `c897b2b85d` | P9 | X4 | L8 | Runtime: report a dropped Future callback and a failed service shutdown | Complete a service's shutdown however it goes, and report its failure |
| 199 | `21e19c8a17` | P9 | X4 | L8 | — | Report a test that throws other than by failing an assertion as aborted, keep its later exceptions, and count skipped tests |
| 200 | `c1fa3bb818` | P12 | — | L10 | — | Count the code actions at the tour's unused import and unused local |
| 201 | `2c82818ae3` | P4 | — | L1, L2 | Workspace diagnostic pulls | Answer an idle client's workspace pull of an unchanged graph without a job |
| 202 | `8ff0d138e1` | P9 | — | L8 | IntelliJ's test console: run, debug, rerun failed tests | Show Rerun Failed Tests on an IntelliJ test run |
| 203 | `58f3c222dd` | P6 | — | L4 | No code action budget (drop all three) | Wait for LSP4IJ's automatic code action answers only a budget |
| 204 | `4775cdb265` | P9 | X4 | — | Gradle plugin fixes | Run testXtc whenever a tool reads its test report, never from the cache |
| 205 | `6921051d0b` | P6 | — | L4 | Prove code actions with incremental compiles | Keep the compiles of the modules that depend on an edited one whose API stayed |
| 206 | `95d1d6a39b` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Run every test module's tests at once in IntelliJ: Run 'All Ecstasy Tests' |
| 207 | `817a4eefab` | P7 | — | L6 | Light test fixes | Keep each light test's stub server and wrappers to that test |
| 208 | `59c9eb6203` | P4 | — | L1 | Report what the server is still doing | Say which requests the language server is still answering, and which diagnostics it has still to report |
| 209 | `97eaf32662` | P7 | — | L6 | Light test fixes | Tag the light tests' workarounds of two LSP4IJ gaps |
| 210 | `5bf33da8e5` | P4 | — | L1, L2 | Workspace diagnostic pulls | List a closed test module's tests from the workspace pull's compile |
| 211 | `52db3597f1` | P6 | — | L4 | Quick fixes: a const with toString, Create class, declared action kinds | Declare the code action kinds the language server's actions have |
| 212 | `954682c350` | P7 | — | L6 | Undo of a server's edits | Ask the server for no edit of a rename that Undo makes, and report a stale refactoring without a dialog |
| 213 | `0fcc410087` | P7 | — | L6 | Undo of a server's edits | Test that Undo takes a resolved code action's edit of one file back without asking |
| 214 | `5ce184ea3b` | P6 | — | L4 | Safely delete an unused member | Safely delete a member whose body has an annotation, as an injected local |
| 215 | `8d3a3beb65` | P10 | X4 | L9 | Restart a stopped frame | Restart a frame whose fiber ran code in its stop |
| 216 | `7560fec597` | P9 | — | L8 | — | End the tests of the modules a stopped VS Code test run did not reach |
| 217 | `6f71b249c8` | P8 | — | L7 | Extension build: clean out/, dev tool advisories | Compile the VS Code extension's TypeScript into an empty out/ |
| 218 | `0d09664c25` | P11 | — | L5 | Library copies: no diagnostics, compiled on their own | Report no diagnostics for a library source's read-only copy |
| 219 | `13eb488ec6` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Offer Run 'All Ecstasy Tests' before Gradle's Tests in on Ecstasy-only test sources |
| 220 | `fc8447ce5f` | P6 | — | L4 | No code action budget (drop all three) | Ask the language server for full code action answers again, not ones within a budget, in IntelliJ |
| 221 | `e2d1ac1a34` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Put the embedded build's errors in the Problems window's Project Errors |
| 222 | `28144bc068` | P7 | — | L6 | Completion item documentation on Ctrl+Q (net small) | Show a completion item's documentation on Ctrl+Q in IntelliJ, from its resolve |
| 223 | `31c15695a5` | P7 | — | L6 | Undo of a server's edits | Check that Ctrl+Z's Undo action takes a resolved code action's edit back |
| 224 | `f4e2a30390` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Find Run All Ecstasy Tests' existing configuration, not make "(1)" of it |
| 225 | `b9a2715793` | P10 | — | L9 | Run to Cursor's breakpoint (net small) | Keep Run to Cursor's temporary breakpoint until the program stops, in IntelliJ |
| 226 | `8eb92e9e3f` | P4 | — | L1 | Report what the server is still doing | Answer xtc/busy with the server's open requests and its compiler's jobs |
| 227 | `dbcfbf6f3c` | P12 | — | L10 | The IntelliJ tour, its recording and video | Record a playbook run's screen as video in the container |
| 228 | `fd6ae99ba9` | P12 | — | L10 | The IntelliJ tour, its recording and video | Delete a playbook run's IDE folder once its logs are copied, in the container |
| 229 | `95491ed6b5` | P12 | — | L10 | The IntelliJ tour, its recording and video | Check the plugin's features through the IntelliJ tour, and detect its hangs from the IDE's state |
| 230 | `aeaf1b6384` | P12 | — | L10 | The IntelliJ tour, its recording and video | Compose the tours' video from their recorded clips, each step from a run where it passed |
| 231 | `26387c2f3e` | P10 | — | L9 | VS Code breakpoints and F5 | Let VS Code set breakpoints in Ecstasy files |
| 232 | `127c86b8d1` | P10 | — | L9 | VS Code breakpoints and F5 | Debug the module of a class's file with F5 |
| 233 | `8445fe0b80` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Pass a run task's args in Gradle and command-line mode |
| 234 | `32a3c9c881` | P8 | — | L7 | — | Trace the language server's messages when xtc.trace.server says so |
| 235 | `db7bbff869` | P5 | — | L3 | — | Fold comments and runs of imports with the compiler adapter |
| 236 | `171d8c8387` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run the editor's module from its Run button and context menu |
| 237 | `2c979eaf13` | P4 | — | L1 | Workspace diagnostic pulls | Clear a deleted file's diagnostics in the next workspace pull |
| 238 | `1d84191375` | P8 | — | L7 | Moves in the Explorer | Say when a move leaves the uses of its sources as they were |
| 239 | `45eb6bd7ab` | P9 | — | L8 | Report the embedded runs the server tracks | Say how many embedded runs the server tracks, and where a test is |
| 240 | `d39d067024` | P12 | — | L10 | Diagnostics waits accept only a final report for the current text | Fail the playbooks' diagnostics waits once their reports are final |
| 241 | `02a60d250f` | P12 | — | L10 | Playbook cases added after the catalog | Add playbook cases X342-X349 for xunit tests, in both editors |
| 242 | `0d6991a15a` | P12 | — | L10 | The IntelliJ tour, its recording and video | Give a VS Code tour's run its screen recording, and every run only its own, in the container |
| 243 | `6d282c7de4` | P12 | — | L10 | The VS Code tour | Record a tour of the VS Code extension that checks what it shows |
| 244 | `748c6ebd1b` | P9 | X4 | — | Gradle plugin fixes | Drop XtcRunConfigurationTest's redundant casts to TaskOutputsInternal |
| 245 | `0ce2cd2547` | P7 | — | L6 | Completion item documentation on Ctrl+Q (net small) | Give a completion item's resolved documentation to Ctrl+Q through public API only, in IntelliJ |
| 246 | `178e44afc5` | P6 | — | L4 | Prove code actions with incremental compiles | Keep the compiles of modules that compiled when only private declarations move |
| 247 | `c7d469c752` | P12 | — | L10 | — | Expect the card game's Hand to keep heading when Safe delete removes display |
| 248 | `c9986bb8ac` | P4 | — | L1 | Workspace diagnostic pulls | Clear a removed file's report once in workspace pulls that name its result ID |
| 249 | `ad3fe1790f` | P11 | — | L5 | Library copies: no diagnostics, compiled on their own | Compile a library source's copy on its own even once a compile has named it |
| 250 | `ed07d98d9c` | P8 | — | L7 | Moves in the Explorer | Ask the server again for a move's edits when a change overtook its answer |
| 251 | `1291a2142d` | P12 | — | L10 | The VS Code tour | Make the VS Code tour pass as one whole run, unrecorded |
| 252 | `9c406017a2` | P12 | — | L10 | IntelliJ tour step fixes | Press the keymap's own Undo key in the IntelliJ tour |
| 253 | `e150b98de6` | P12 | — | L10 | IntelliJ tour step fixes | Undo in the IntelliJ tour from the editor as the change left it |
| 254 | `0696c3e744` | P7 | — | L6 | Undo of a server's edits | Ask before Undo takes back a rename or move that changed several files |
| 255 | `f32f12d8af` | P12 | — | L10 | IntelliJ tour step fixes | Answer Undo's question in the IntelliJ tour and playbook as it offers |
| 256 | `da345cefe6` | P12 | — | L10 | IntelliJ tour step fixes | Rename a method of four files in the IntelliJ tour, and show Undo's question |
| 257 | `e476e1a8fc` | P12 | — | L10 | The VS Code tour | Rename cardMatches across four files in the VS Code tour, undone by Ctrl+Z |
| 258 | `2cbb93a798` | P12 | — | L10 | The VS Code tour | Check in the VS Code tour that Ctrl+Z takes a quick fix back whole |
| 259 | `cf5e34e831` | P12 | — | L10 | The VS Code tour | Show the VS Code tour's Undo of the four-file rename as steps |
| 260 | `51fd05e0f9` | P12 | — | L10 | IntelliJ tour step fixes | Wait in the IntelliJ tour for Go to symbol's popup to close, and never fill a file's editor |
| 261 | `f9c6de1c06` | P4 | — | L1 | — | Keep prepareLibraryPlaybook's JVM to SLF4J's warnings |
| 262 | `a2c53e9369` | P12 | — | L10 | The IntelliJ tour, its recording and video | Print the IntelliJ tour's progress in the build's output, step by step |
| 263 | `f491da6508` | P12 | — | L10 | — | Print both compiler playbooks' progress per case in the build's output |
| 264 | `b1fdff4473` | P12 | — | L10 | The IntelliJ tour, its recording and video | Report the written video's real length from the tour composer |
| 265 | `56ead2fa35` | P12 | — | L10 | Detect hangs, not slowness | Fail the debugger probe's waits when nothing is in progress for a minute |
| 266 | `87034002ce` | P4 | — | L1, L2 | Integrate compiler-backed language support (split by package, see below) | Remove the unused xtc/runnableTargets request |
| 267 | `2119a2e83a` | P11 | — | L5 | Navigate the XDK's library sources | Answer hover and Go to Definition in a library copy that the debugger opens |
| 268 | `810f1e6591` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Offer Run All Ecstasy Tests beside Gradle's Tests in on mixed test folders |
| 269 | `45994b5314` | P9 | — | L8 | Reuse unchanged modules, rebuild when files change while compiling | Compile a run's embedded build again when its files change on disk as it compiles |
| 270 | `2af95284f2` | P12 | — | L10 | IntelliJ tour step fixes | Wait in the IntelliJ tour for the new server's didOpen before File Structure |
| 271 | `5c6c4b9b9e` | P12 | — | L10 | The VS Code tour | Wait in the VS Code tour for the $xtc problem matcher's error after a failed build |
| 272 | `89b7150794` | P8 | — | L7 | Extension build: clean out/, dev tool advisories | Upgrade the VS Code extension's npm dev tools past the MSAL, glob and minimatch advisories |
| 273 | `5e110144e0` | P13 | X5 | L10 | Packaging tasks and build defaults | Add IDE plugin packaging and install tasks, and quiet vsce's file tree |
| 274 | `6f78103d1f` | P11 | — | L5 | Navigate the XDK's library sources | Navigate the XDK's library sources: definitions from their names, frames at their methods |
| 275 | `a19d8ec89e` | P11 | — | L5 | Temporary directories and their locks | Delete the language server's temporary directories once no server needs them |
| 276 | `ede85e6206` | P12 | — | L10 | The IntelliJ tour, its recording and video | Name the tours' video and deck after their editor, tour-intellij and tour-vscode |
| 277 | `8628246e8d` | P11 | — | L5 | Temporary directories and their locks | Keep a server directory's lock beside it, where reading the directory cannot release it |
| 278 | `53fe0bfc7c` | P11 | — | L5 | Navigate the XDK's library sources | Compile an opened XDK source with its whole library, for navigation in all of it |
| 279 | `0b438301c0` | P12 | X5 | — | — | Keep Python bytecode out of the repository |
| 280 | `2fc91d5672` | P11 | — | L5 | Navigate the XDK's library sources | Compile a library source's ecstasy-library content with its library, as its copy is |
| 281 | `b49f620f3b` | P12 | — | L10 | Playbook cases added after the catalog | Add playbook case X350 for navigation inside an XDK library's source, in both editors |
| 282 | `bcea8cae07` | P12 | — | L10 | Individual playbook case fixes | Wait for a fully decorated editor before the UP17 probe's decorated replacement |
| 283 | `dd0bb56e4e` | P13 | — | L10 | The lang documentation | Add lang/doc/configuration.md, one reference for the lang tooling's configuration |
| 284 | `6886f6008a` | P13 | X5 | — | Packaging tasks and build defaults | Say in AGENTS.md that gradle.properties turns the lang build flags on |
| 285 | `3cbafb07a6` | P7 | — | L6 | Light test fixes | Give a document gone from the stub server's workspace report an empty report, as the real server does |
| 286 | `557109299b` | P12 | — | L10 | The IntelliJ tour, its recording and video | Compose recorded tours again, and write the deck to its own file, in the tour composer |
| 287 | `fc16159986` | P12 | — | L10 | IntelliJ tour step fixes | Wait for the run widget's Debug of Current File before clicking it, in the IntelliJ tour |
| 288 | `4d1efd78c3` | P12 | — | L10 | The VS Code tour | Make .vscode before writing launch.json in the VS Code tour's Debugging, recorded or not |
| 289 | `ac9c36d9c8` | P4 | — | L1 | Workspace diagnostic pulls | Make a test added to an open test module a new report of its own diagnostic pull |
| 290 | `581f3dfa11` | P13 | — | L10 | The lang documentation | Correct six statements in the lang docs that the configuration reference found out of date |
| 291 | `cd84b4b375` | P12 | — | L10 | Individual playbook case fixes | Make the UP17 probe's decorated replacement start past the highlighter tree's root |
| 292 | `39765605d3` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | List a closed file's errors in IntelliJ's Project Errors without a Build, and once after one |
| 293 | `190eaa598c` | P12 | — | L10 | Playbook cases added after the catalog | Check IntelliJ's Project Errors in X341: a closed member's errors without a Build, once after one |
| 294 | `2c9772762d` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Depend optionally on IntelliJ 2026.3's Problems view plugin, whose classes Project Errors needs |
| 295 | `2a0e134572` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Report the embedded build's errors to the Build window as messages to their file and line |
| 296 | `e5a4a84d23` | P12 | — | L10 | Playbook cases added after the catalog | Check in X341 that only the provider lists a Build's errors, and read the Build window's messages by their target |
| 297 | `e592ee004f` | P7 | — | L6 | Light test fixes | Keep the stale instrumented classes of an older build off the plugin's unit tests |
| 298 | `3349d9de23` | P4 | — | L1, L2 | Report what the server is still doing | Report the server's heap after collections and its compile queue's waits in xtc/languageServiceStatus |
| 299 | `0e49d0a659` | P7 | — | L6 | — | Run the language server on ZGC with a 1 GB soft heap limit unless its JVM options choose otherwise |
| 300 | `8d261fb381` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Tell IntelliJ of the playbook's disk changes at once, and wait for finished test results in X339 and X340 |
| 301 | `bf13552867` | P4 | — | L1, L2 | Server tests that check what they claim, not how long they wait | Make the retention test's cancellations and the library content test's refresh check independent of timing |
| 302 | `c898bce8d5` | P7 | — | L6 | Ctrl+Alt+X shortcuts: restart (R) and build mode (B) | Restart the Ecstasy language server with Ctrl+Alt+X, then R |
| 303 | `3fa8a490da` | P12 | — | L10 | Individual playbook case fixes | Treat the driver's own Structure tree expansion timeout as not yet expanded |
| 304 | `908ead1d3d` | P8 | — | L7 | — | Give VS Code's Restart Language Server the same shortcut, Ctrl+Alt+X, then R |
| 305 | `6da116495e` | P13 | — | L10 | The lang documentation | Point the docs' line citations at the lines today's changes moved |
| 306 | `475e299d3b` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Move and rename through the playbook's probes only once IntelliJ has finished indexing |
| 307 | `aece9e98c5` | P7 | — | L6 | Ctrl+Alt+X shortcuts: restart (R) and build mode (B) | Choose the Ecstasy build mode with Ctrl+Alt+X, then B, in both editors |
| 308 | `6c40b12860` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Refresh files IntelliJ has only after a case changes them on disk, not when a case reads them |
| 309 | `d3771df4f7` | P12 | X5 | L10 | The playbook container and the IDE it drives | Drive IntelliJ 2026.3 from the playbook, while the plugin still builds against 2026.2.3 |
| 310 | `37c0eca287` | P12 | — | L10 | Detect hangs, not slowness | Let a playbook run shorten its hang bound with -PintellijPlaybookHang |
| 311 | `3b726fa716` | P11 | — | L5 | Discovered modules that share a name | Keep discovered modules that share a name out of the graph, instead of failing every file |
| 312 | `0ec5dfe017` | P11 | — | L5 | The XDK's own libraries from source | Analyze the XDK's own libraries from their sources in the XVM repository, instead of the bundled XDK |
| 313 | `07f37b7f73` | P11 | — | L5 | Discovered modules that share a name | Warn of duplicate discovered module names only while the discovered graph is in use |
| 314 | `598b7691f8` | P11 | — | L5 | The XDK's own libraries from source | Replace a bundled library with any workspace module of its name, however the project is configured |
| 315 | `3e1d491db5` | P13 | — | L10 | Publish previews of the editor plugins from a pull request | Publish previews of the IntelliJ plugin and VS Code extension from a pull request |
| 316 | `9a66390918` | P13 | — | L10 | Publish previews of the editor plugins from a pull request | Name the previews "Ecstasy Language Support (bleeding edge)", and warn of a trailing space in the repository URL |
| 317 | `b8fafe74fe` | P13 | X5 | — | Packaging tasks and build defaults | Leave the lang build out of the root build by default again |
| 318 | `e530ea8d92` | P10 | X4 | L9 | The debugger finds sources where its host names them | Let the debugger find a module's sources where the language server says |
| 319 | `6a7311869f` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Wait in the VS Code playbook until the server has heard of a case's changes on disk |
| 320 | `fdf3c0b869` | P12 | — | L10 | Individual playbook case fixes | Ask the Structure view again when LSP4IJ before 0.30.0 keeps an edit's empty symbols |
| 321 | `b66b3e9346` | P12 | — | L10 | Detect hangs, not slowness | Count an IntelliJ playbook case as hung after ten minutes, not an hour |
| 322 | `b3f9c26697` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Tell IntelliJ at once of the Gradle files the compiler-import playbook cases change |
| 323 | `f3b22b649b` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Wait in the IntelliJ playbook's source Move check while IntelliJ has no document of a moved file yet |
| 324 | `c8847f9576` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Wait in the IntelliJ playbook until the server has heard of a change on disk, by its own record |
| 325 | `aa2cd71edd` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Build against LSP4IJ 0.30.0, and format every range IntelliJ asks for |
| 326 | `c1bf14bc0d` | P7 | — | L6 | Fold into the commits that added each workaround | Decode related diagnostic reports with LSP4IJ's adapter (UP06) |
| 327 | `8333c4d9c9` | P7 | — | L6 | Fold into the commits that added each workaround | Keep explicit null settings with LSP4IJ's adapter (UP08) |
| 328 | `ee05e7ff5d` | P7 | — | L6 | Fold into the commits that added each workaround | Let snippet completions insert as they are (UP18) |
| 329 | `d7a774e39f` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Offer server save formatting in IntelliJ (UP02) |
| 330 | `cc2af2e23f` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Open bundled library sources as the server's virtual documents (UP25) |
| 331 | `f8a4fb271f` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check inline completion's invocation and selection natively (UP26) |
| 332 | `cfdd882cf9` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Open a document link from Ctrl+Click, and retire the replacement gates (UP52) |
| 333 | `6fd1ad90fb` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Run the debugger cases 0.30.0 implements in IntelliJ (UP30, UP33-UP34, UP45-UP48, UP50) |
| 334 | `b5934fbdc6` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check the exception hint, logpoints and hit conditions in IntelliJ (UP31-UP33, UP55) |
| 335 | `e2fc8f56c5` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Call LSP4IJ 0.30.0's APIs directly in the playbook's probe (UP34, UP45, UP46) |
| 336 | `3e210714b1` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check lazy variables, hexadecimal values and paged variables in IntelliJ (UP35, UP36, UP42) |
| 337 | `36479c6381` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check that IntelliJ rebuilds its debugger views on invalidated (UP40) |
| 338 | `19443d3b9c` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check what a chosen completion inserts in Evaluate Expression (UP37) |
| 339 | `5bb1fb3abc` | P7 | — | L6 | Fold into the commits that added each workaround | Use LSP4IJ's own Parameter Info for Ecstasy (UP10) |
| 340 | `6c585b88e7` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ reconnect documents below a moved directory (UP19) |
| 341 | `a5b28179d0` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ batch the editor refreshes (UP27) |
| 342 | `a76d79f119` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ watch the compiler roots outside the project (UP05) |
| 343 | `87049ae443` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ resolve and apply lazy code actions (UP11) |
| 344 | `6a94b0ab93` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ keep pull results and quick fixes (UP07) |
| 345 | `0e60d9b785` | P7 | — | L6 | Document notification order (net almost zero) | Let LSP4IJ order document notifications and check server edits (UP09, UP04) |
| 346 | `d042defeed` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ's process provider own its start and stop (UP01) |
| 347 | `302c9b0371` | P5 | — | L3 | — | Send no signature parameters without their metadata |
| 348 | `a66555beb3` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ save the documents a rename changes without an editor (UP21) |
| 349 | `71eeb66a87` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check two-range formatting, Go to Symbol and inlay tooltips natively (UP54, UP59, UP60) |
| 350 | `0401ff56d5` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Read a signature without parameters in the playbook |
| 351 | `14e65bb133` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Fix the native run's X132, X146 and X254 for LSP4IJ 0.30.0 |
| 352 | `7ac73fc921` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Fix the native run's X254 for LSP4IJ 0.30.0 |
| 353 | `02d051f201` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check X254's library view through the server |
| 354 | `80a90a86ea` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Read X5's library target from the server until LSP4IJ connects it |
| 355 | `ed0c55c276` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Wait for X131's Ctrl+Click resolve in the console's trace |
| 356 | `706837d40c` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Review the internal LSP4IJ APIs for 0.30.0 |
| 357 | `2960280876` | P7 | — | L6 | — | Describe both save formatting owners in IntelliJ (UP02) |
| 358 | `840aa933fc` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Expect X20's signature without parameters in VS Code |
| 359 | `ca9611b545` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ keep a disposed language server stopped (UP76) |
| 360 | `82aeea6c7f` | P10 | — | L9 | Physical expression fragments (net small) | Let LSP4IJ make the debugger's expression fragments physical (UP37) |
| 361 | `d06ee8e3c2` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ keep the problem mark of a file that opens or closes (UP70) |
| 362 | `3e4f32376a` | P10 | — | L9 | A line typed in the Debug console (net small) | Let LSP4IJ evaluate a line typed in the Debug console (UP71) |
| 363 | `66395d72e8` | P7 | — | L6 | Held edits before completion and signature help (net small) | Let LSP4IJ send the edits it holds before a request (UP73) |
| 364 | `321d1b4571` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Build against LSP4IJ 0.30.1, which is 0.30.0's code |
| 365 | `d72a3fa0b2` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Expect an expression editor's fragment as an Ecstasy file, as LSP4IJ 0.30.0 makes it |
| 366 | `e2dd9fd9c0` | P10 | — | L9 | A library frame's source in a folder the VFS has not seen (net almost zero) | Let LSP4IJ find a stack frame's source in a folder the VFS has not seen (UP65) |
| 367 | `e4136e5d81` | P10 | — | L9 | Run to Cursor's breakpoint (net small) | Let LSP4IJ keep Run to Cursor's breakpoint until the program stops (UP44) |
| 368 | `5fe367ecac` | P10 | — | L9 | Attach the debugger to a program run with --debug, with the agent in javatools | Attach in LSP4IJ's attach mode, with the session's own process (UP64) |
| 369 | `ebd0711ebb` | P7 | — | L6 | Completion item documentation on Ctrl+Q (net small) | Let LSP4IJ document a completion item from its resolve (UP78) |
| 370 | `4624cbbeea` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Ask LSP4IJ whether a file's diagnostics are still to be painted (UP75) |
| 371 | `dd4ce1cbba` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Restart with X259's change still pending, as LSP4IJ closes it cleanly (UP09) |
| 372 | `687029fd7d` | P7 | — | L6 | Fold into the commits that added each workaround | Keep the stub server's stop from throwing as a plain rule, not for LSP4IJ (UP77) |
| 373 | `2202e78300` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Let LSP4IJ pull the workspace's diagnostics for closed documents (UP69) |
| 374 | `ab075948ae` | P6 | — | L4 | No code action budget (drop all three) | Drop the server's code action budget, which no client asks for since LSP4IJ 0.30.0 (UP74) |
| 375 | `8dd6fe6653` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Ask X254's definition again when the restarted server retires its analysis |
| 376 | `d08913d8dc` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check X350 in IntelliJ through the server's library documents (UP25) |
| 377 | `5cf2a173af` | P7 | — | L6 | Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | Keep ClosedRefactoringDocuments for a rename that also moves its directory (UP21, X116) |
| 378 | `7cda3d612b` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Mark IntelliJ's X350 partial: Go to Definition doesn't navigate inside a library view |
| 379 | `d5b2816738` | P13 | X5 | L10 | Packaging tasks and build defaults | Suppress UnstableApiUsage where the build still calls incubating Gradle API unsuppressed |
| 380 | `6b23743f8e` | P7 | — | L6 | Tips of the Day and Got It tooltips | Show Ecstasy tips in IntelliJ's Tip of the Day, the tips of features not yet used first |
| 381 | `0523cc9e1e` | P8 | — | L7 | — | Add a Get Started walkthrough to the VS Code extension |
| 382 | `653fe189de` | P12 | — | L10 | Individual playbook case fixes | Wait in the IntelliJ playbook until LSP4IJ's Go to request ends, and close a modal dialog a case leaves open |
| 383 | `73e60f9d59` | P10 | X4 | L9 | The debugger finds sources where its host names them | Find a module's sources only where the debugger's host names them, as modules no longer record where they were compiled |
| 384 | `e47014fb66` | P1 | X1 | — | Regression tests for diagnostics, embedding, cancellation and duplicate types | Add errs' regression tests for compiler diagnostics, embedding, cancellation and duplicate types |
| 385 | `42319502f6` | P3 | X3 | — | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Ask testFit's TypeInfo of a conversion as a probe, not with the runtime's silent form |
| 386 | `addb2b1ea5` | P1 | X1 | — | Regression tests for diagnostics, embedding, cancellation and duplicate types | Check duplicate source types through the command line, and implicitly abstract classes, in manualTests |
| 387 | `f574202189` | P4 | — | L1, L2 | Integrate compiler-backed language support (split by package, see below) | Remove monikers from the language server, as neither editor uses them |
| 388 | `7c38a4e9f6` | P7 | — | L6 | Tips of the Day and Got It tooltips | Show Got It tooltips in IntelliJ when the server starts with Tree-sitter and when it stops unexpectedly |
| 389 | `aa03654be7` | P12 | — | L10 | The VS Code tour | Step X306 only once VS Code shows the stop, and read each step's stack from after its stop |
| 390 | `650ba62e63` | P12 | — | L10 | IntelliJ tour step fixes | Show the tour's first documentation after a restart at the next Ctrl+Q when the hover is late (UP82) |
| 391 | `b40d1e66a6` | P12 | — | L10 | IntelliJ tour step fixes | Edit in the tour's kill step only once the restarted server has the file open (UP83) |
| 392 | `6d6fd13053` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Name LSP4IJ 0.30.1 in the plugin's README and two test comments |
| 393 | `05e7af5f15` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ 0.30.1 outdate its cached answers, without UP14's semantic-result retirement |
| 394 | `54abaffe2a` | P6 | — | L4 | Rename guards and proofs | Refuse a plain rename that also changes the configured source modules, and say why |
| 395 | `99a9b26c2b` | P7 | — | L6 | Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | Say why XtcRenameHandler stays, instead of tagging it as an LSP4IJ workaround (UP04) |
| 396 | `ee3f135133` | P10 | — | L9 | The debugger finds sources where its host names them | Name a launched module's source directory from the file the launch names it by, when the source graph lacks it |
| 397 | `d1f572343c` | P7 | — | L6 | Send the server a file's current text when its didOpen was older (UP83) | Send the language server a file's current text when its didOpen was older, on LSP4IJ 0.30.1 (UP83) |
| 398 | `ea7c3569f5` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Accept the lifecycle listener that OpenedTextRepair implements among the reviewed LSP4IJ internal APIs (UP83) |
| 399 | `7313d05411` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Record LSP4IJ 0.30.1's IDE error for a stopped server's closed documents as known in the playbook (UP81) |
| 400 | `9add066122` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Show an Ecstasy hover that takes LSP4IJ 0.30.1 longer than 500 ms in Quick Documentation (UP82) |
| 401 | `2bad8111ea` | P10 | — | L9 | End a debug run with the exit code LSP4IJ 0.30.1 keeps (UP56) | End a debug run with the exit code LSP4IJ 0.30.1 keeps from the exited event (UP56) |
| 402 | `b92b510e79` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Type with linked editing on in IntelliJ's X133, now that LSP4IJ 0.30.1 has it (UP53) |
| 403 | `c3109dd0eb` | P12 | — | L10 | IntelliJ tour step fixes | Check that one server comes back when the tour kills the server's process (UP72) |
| 404 | `75e076a62e` | P12 | — | L10 | IntelliJ tour step fixes | Show the tour's LSP4IJ card as what 0.30.1 brings to the IDE, not what 0.30.0 will |
| 405 | `40c2ef00a7` | P10 | — | L9 | The debugger finds sources where its host names them | Find a debugged module's sources in the workspace when no source graph names it |
| 406 | `ee4871a7a1` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Build, run and debug with Gradle while the workspace's own modules replace bundled libraries |
| 407 | `800934acb1` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Tell the client each module's Gradle project from the imported build model (#774) |
| 408 | `af5d24446b` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Run a module's Gradle tasks in its own project in IntelliJ, which reaches a composite's included builds (#774) |
| 409 | `af424be34c` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Run a module's Gradle tasks in its own project in VS Code, which reaches a composite's included builds (#774) |
| 410 | `09c62b10af` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Expect the XVM repository's Gradle-mode Run, Debug and tests to reach its included builds in manual check 18a.20 (#774) |
| 411 | `73d4eb76e1` | P6 | — | L4 | Rename guards and proofs | Prove a rename in a workspace module that replaces a bundled library as the workspace's sources |
| 412 | `3a35d09363` | P11 | — | L5 | Replaced libraries: their import candidates and their errors | Offer a replaced library's import candidates from the workspace's compiled library, not the bundle's |
| 413 | `3045369d14` | P11 | — | L5 | Replaced libraries: their import candidates and their errors | Say on a replaced library with errors that the server's own compiler may be older than the repository's |
| 414 | `41741d6460` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Add an editor setting for whether the workspace's own modules replace bundled XDK libraries |
| 415 | `e6aab73eaf` | P6 | — | L4 | Rename guards and proofs | Find a text's line breaks once per comparison in a rename's proof, not once per position |
| 416 | `2f052a40f3` | P6 | — | L4 | Rename guards and proofs | Prove a rename where the facts cannot prove every binding, unless one spells a name the rename changes |
| 417 | `e8cdae8619` | P6 | — | L4 | Rename guards and proofs | Refuse a rename over ecstasy's sources below a 2 GB heap, and test a rename of the workspace's ecstasy |
| 418 | `641728aeee` | P4 | — | L1, L2 | Time and heap logs of the server's work | Log each project query's and each compile's time and heap |
| 419 | `459aa7a4a8` | P4 | — | L1 | Time and heap logs of the server's work | Log what the server did in each minute in which it worked, and over its session |
| 420 | `1edca6b052` | P7 | — | L6 | The language server JVM's memory setting | Choose how the language server's JVM uses memory: the JVM's default or a set maximum, or adaptive |
| 421 | `c0fec909ae` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Keep a replaced library to the workspace folder that replaces it, so a window's other projects build embedded |
| 422 | `25972b26e1` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Show the embedded compiler as not available where the project's own modules replace bundled libraries |
| 423 | `226f8910a4` | P13 | — | L10 | The user guide, with screenshots from the tours | Add a user guide for the Ecstasy language tooling, with screenshots from both editor tours |
| 424 | `f459f3a3ce` | P7 | — | L6 | Every IntelliJ settings page under one Ecstasy node | Put every Ecstasy settings page of the IntelliJ plugin under Languages & Frameworks \| Ecstasy |
| 425 | `aa8905a997` | P13 | — | L10 | The user guide, with screenshots from the tours | Make the user guide's screenshots from tagged tour steps, rebuilt by guide.py from any tour run |
| 426 | `01727b885e` | P7 | — | L6 | Every IntelliJ settings page under one Ecstasy node | Fit IntelliJ's Language Service and Server Runtime pages to the Settings dialog, and show both in the user guide |
| 427 | `39aead7ae6` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Rerun the failed tests of Run 'All Ecstasy Tests' in IntelliJ, each module's in turn with only its own |
| 428 | `2062ecc592` | P13 | — | L10 | The user guide, with screenshots from the tours | Show IntelliJ and VS Code side by side in the user guide wherever both tours show the feature |
| 429 | `69e854daef` | P13 | — | L10 | The user guide, with screenshots from the tours | Move the user guide into lang/doc/user-guide, with its screenshots in images |
| 430 | `6595ad9e93` | P10 | X4 | L9 | Lazy properties and their time limit | Let a debug launch or attach set how long evaluations and lazy values may run |
| 431 | `e159be52f2` | P12 | X5 | L10 | The playbook container and the IDE it drives | Say that gradle.properties leaves the lang build flags off, and pass them in the playbook container's gradle mode |
| 432 | `f31ee6a807` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Rerun the failed tests of Run 'All Ecstasy Tests' in Gradle mode, each module's in its own project's testXtc |
| 433 | `4108469dc0` | P13 | — | L10 | The user guide, with screenshots from the tours | Say in the user guide that embedded tests run with the server's XDK and xunit, not the build's |
| 434 | `ce4731ceb5` | P13 | — | L10 | The user guide, with screenshots from the tours | Give testing its own chapter in the user guide: write, find, run, read, rerun, debug, build modes, troubleshooting |
| 435 | `f46e46384b` | P6 | — | L4 | Say what a change to a public declaration reaches outside the workspace | Say, when a rename or safe delete changes a public declaration, that modules outside the workspace are not changed |
| 436 | `ed9cba65b7` | P6 | — | L4 | Prove code actions with incremental compiles | Start a rename's proof from the revision's compile, and compile after the edit only what it reaches |
| 437 | `7e7d8e399f` | P6 | — | L4 | A client's cancellation reaches the adapter's work | Let a client's cancellation of a rename, or of xtc/build, reach the adapter's work |
| 438 | `0ff30821df` | P10 | X4 | — | Debugged stacks end at the host's fiber; failed requests say why | End a debugged program's stack at the host's fiber, also when it has moved on from its call |
| 439 | `5f2b624657` | P10 | — | L9 | Debugged stacks end at the host's fiber; failed requests say why | Answer a failed stack trace, scopes or exception request with its reason, not "Internal error." |
| 440 | `1fcfb83c11` | P5 | X2 | L3 | Bind more names in the semantic model | Bind a local or parameter used for its formal type, as in t1.DataType, to its declaration |
| 441 | `4272251219` | P5 | — | L3 | Bind more names in the semantic model | Make the _ placeholder no occurrence in the semantic model |
| 442 | `5f50373ded` | P5 | X2 | L3 | Bind more names in the semantic model | Bind the names of a method's multiple return values to the values they declare |
| 443 | `8fc4579095` | P5 | X2 | L3 | Bind more names in the semantic model | Bind this in a lazy property's calc() and super in a method reference to what they name |
| 444 | `35b7be75db` | P6 | — | L4 | Say what a change to a public declaration reaches outside the workspace | Say, when a file move or rename or a plain rename changes a public declaration, that modules outside the workspace are not changed |
| 445 | `37e189dacd` | P12 | — | L10 | Individual playbook case fixes | Give the VS Code client its own handler of the server's messages back after the playbook's CFG2 |
| 446 | `6431246788` | P12 | — | L10 | IntelliJ tour step fixes | Close the language server's messages as the IntelliJ tour restores the project, so a rename's note stays in its own frames |
| 447 | `1791a06525` | P11 | — | L5 | Compile only what an edit changes: declaration digests and the member-use tracker | Name the constants of an artifact's API by their index in its stripped pool, which needs none of its dependencies |
| 448 | `cd9ce7ef66` | P11 | — | L5 | Compile only what an edit changes: declaration digests and the member-use tracker | Take an artifact's API fingerprint from javatools' FileStructure.writeApiTo, as Gradle's builds do |
| 449 | `0b55b4a3fc` | P6 | — | L4 | Prove code actions with incremental compiles | After a rename's edit, compile only the modules depending on the edited ones that it can reach |
| 450 | `22b19fcefa` | P6 | — | L4 | A client's cancellation reaches the adapter's work | Ask an adapter's work to stop on every cancellation of a converted result, also once the result is done |
| 451 | `fef8e85c82` | P13 | — | L10 | The user guide, with screenshots from the tours | Say in the user guide what a rename doesn't change or check |
| 452 | `426f1625af` | P5 | — | L3 | Bind more names in the semantic model | Bind a primary constructor's parameter passed in an extends or incorporates clause to the property it declares |
| 453 | `5bb8017d3b` | P5 | X2 | L3 | Bind more names in the semantic model | Keep the initializer facts of a property declared in a loop's body, such as a static local |
| 454 | `4c8376ad3a` | P5 | — | L3 | Bind more names in the semantic model | Bind a local or parameter used as a type, as in new Pair<String, type>(), to its declaration |
| 455 | `45e97ae3f6` | P5 | — | L3 | Bind more names in the semantic model | Declare the names of a function type's values in the semantic model, as of its return values in a typedef |
| 456 | `836fc0fff2` | P5 | — | L3 | Bind more names in the semantic model | Bind a reserved name such as this:class in a property's accessor, as in a method of the class |
| 457 | `ddf534adc9` | P5 | — | L3 | Bind more names in the semantic model | Bind this.Outer in a virtual child to ecstasy's Outer interface, the class its name spells |
| 458 | `862896e2ae` | P6 | — | L4 | Rename guards and proofs | Prove XdkRenameUnprovableTest's refusal on a binding that stays unprovable, CompileType.Element |
| 459 | `ed4bd9928d` | P11 | X2 | — | Compile only what an edit changes: declaration digests and the member-use tracker | Digest the API of each declaration of a module apart (DeclarationDigests) |
| 460 | `45a08ac0ae` | P11 | — | L5 | Compile only what an edit changes: declaration digests and the member-use tracker | Compile again, after an edit, only the modules that use what it changed (member-use tracker) |
| 461 | `85bcc66bba` | P11 | — | L5 | Library copies: no diagnostics, compiled on their own | Keep diagnostics working when a restart opens another server's library copy again |
| 462 | `9439496e45` | P9 | — | L8 | Supervised execution workers | Take the execution worker's events off its standard output, onto a loopback socket of their own |
| 463 | `440e3bd77e` | P9 | — | L8 | Embedded runs with their Gradle project's xtcRun and xtcTest settings | Run embedded programs with their Gradle project's xtcRun and xtcTest settings, and say so in both editors |
| 464 | `4bef9fbd69` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Drop TypeConstant's import of Silence.PROBE, whose only use went with getJitICType() |
| 465 | `613e242cac` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Say silent(PROBE) at each newable check of #803's JIT code, and drop the helper that chose a listener for them |
| 466 | `4a3601fe04` | P11 | X2 | — | Compile only what an edit changes: declaration digests and the member-use tracker | Link DeclarationDigests' Javadoc to XvmStructure.registerConstants, which javadoc could not find as its own |
| 467 | `07b1ad21c9` | P13 | — | L10 | The user guide, with screenshots from the tours | Tighten the user guide: one place for each fact, plainer sentences, and what a newcomer needs |
| 468 | `381f4e9243` | P13 | — | L10 | The user guide, with screenshots from the tours | Split the user guide into a landing page, one page per chapter, and features and shortcuts pages |
| 469 | `39a9f5e1bb` | P12 | — | L10 | What a failing diagnostics wait saw: whole server traces and what LSP4IJ holds | Keep each language server's whole trace in playbook runs, with what each diagnostic pull answered |
| 470 | `07a8c597e2` | P12 | — | L10 | What a failing diagnostics wait saw: whole server traces and what LSP4IJ holds | Say in the tour's failing diagnostics waits what LSP4IJ holds, and in a popup step what could close it |
| 471 | `91bd667db4` | P7 | — | L6 | Marks that LSP4IJ made before it connected a file's document (UP86) | Take back an editor's marks that LSP4IJ made before it connected the file's document (UP86) |
| 472 | `4f5fca8b6d` | P12 | — | L10 | IntelliJ tour step fixes | Press Ctrl+F1 in the tour's Warnings step once the edit's code lenses are in place |
| 473 | `e8f16aa3e1` | P13 | — | L10 | The user guide, with screenshots from the tours | Mark the user guide's keys up as keys, and the names it left plain as code |
| 474 | `4023d6d159` | P13 | — | L10 | The user guide, with screenshots from the tours | Add an index of every page and section of the user guide to its landing page |
| 475 | `3c4ccfa499` | P13 | — | L10 | The user guide, with screenshots from the tours | Give the user guide's long sections subsections, and its index the third level |
| 476 | `7b91acba67` | P13 | — | L10 | The user guide, with screenshots from the tours | Box the user guide's single screenshots with their captions, as its pairs are |
| 477 | `4b5e059ddb` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Keep the semantic model's census of the libraries as a heavy test, which fails on an unbound occurrence |
| 478 | `c262aefaeb` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove an anonymous class's this and construction by the span of the type it constructs |
| 479 | `5008030bd7` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a formal type's child, as Element in CompileType.Element, to the formal type its constraint declares |
| 480 | `4276025db6` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove a union receiver's call of a method that the runtime implements, as a const's appendTo |
| 481 | `a8b85730e1` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove a call on a union receiver whose legs share one route, as toString on a Point? |
| 482 | `7e497679aa` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count the dispatch chains that hold an unproven identity in the semantic model's census |
| 483 | `8d502d8992` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a formal type that the compiler adds to a mixin or annotation to the contribution's, as Inner in annotation Cap into Holder |
| 484 | `8066f6a319` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove the methods that the compiler merges over a union, as those of an annotation into Class \| Method |
| 485 | `1afe1e64f6` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count the bindings that no proof can place in the semantic model's census, and fail on one |
| 486 | `df1b750716` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Make the binding tests' must-stay-refused renames show that the proof refuses them, and for the reason they name |
| 487 | `5da1e9d070` | P7 | — | L6 | Marks that LSP4IJ made before it connected a file's document (UP86) | Count an unchanged diagnostic report's items from the report it names, which closes the UP86 bridge's gap |
| 488 | `4c29e3a506` | P12 | — | L10 | IntelliJ tour step fixes | Press the tour's Parameter info once the file's code lenses are in place, as the Warnings step's popup does |
| 489 | `1c135fbb16` | P12 | X5 | L10 | Playbook traces: compressed, kept whole for failures and the newest pass | Compress the playbook runs' traces once a run ends, and keep whole traces only for failures and the newest passing run |
| 490 | `647fb23c97` | P4 | — | L1 | Trace less: one end per request, answers only when changed, one start and end per discovery | Trace a request and its query as a start and one end that carries the phases' times, in place of an event per phase |
| 491 | `b824c23daf` | P4 | — | L1 | Trace less: one end per request, answers only when changed, one start and end per discovery | Trace a pull's answer at DEBUG only when it differs from the document's previous one, and name related reports by count |
| 492 | `34ea2342f7` | P4 | — | L1, L2 | Trace less: one end per request, answers only when changed, one start and end per discovery | Trace a source discovery as a start and one end with its parses' count and times, and each parse only at DEBUG |
| 493 | `d344a1580d` | P11 | — | L5 | Temporary directories and their locks | Never look at a lock that this process holds, whose look releases it, and take a kind's guard one thread at a time |
| 494 | `7d6153d8d7` | P7 | — | L6 | Send the server a file's current text when its didOpen was older (UP83) | Type in XtcCompletionTest's typed prefix cases once LSP4IJ has connected the file, as LSP4IJ loses an edit typed before (UP83) |
| 495 | `a19dfb76e8` | P12 | — | L10 | IntelliJ tour step fixes | Press Ctrl+F1 in the tour's error-message step once the edit's code lenses are in place, as the Warnings step does |
| 496 | `e83a2aa96c` | P8 | — | L7 | npm dependencies of master's #805 | Bring #805's npm changes into the VS Code extension's package.json, and its package-lock.json from npm |
| 497 | `76d5d208d2` | P13 | X5 | L10 | Opt-in static analysis of lang: detekt and CPD | Add opt-in static analysis to lang: detekt over its Kotlin, and CPD over its Kotlin and TypeScript |
| 498 | `8ecfdf660c` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count in the semantic model's census what hover, definition, references and highlights miss at a name |
| 499 | `626c02349a` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind the parameters of a constructor with a finally block, in its body and named arguments, to their declarations |
| 500 | `95ab4dbf17` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Declare a label as a symbol, which a break, a continue and its variable, as Loop in Loop.first, refer to |
| 501 | `167a52c8fb` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove the Referent that the compiler adds to a property with code or a Ref annotation by its property |
| 502 | `3d2b3a80d4` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count in the editor's census the references whose declaration is in no source of the workspace |
| 503 | `c01c27ba21` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Compile the census's libraries as one workspace folder, as an editor that opens the repository does |
| 504 | `4e7ad1282a` | P7 | — | L6 | Callers that a write action interrupted in the Call Hierarchy (UP88) | Show a method's callers when a write action interrupts the Call hierarchy's wait for them (UP88) |
| 505 | `f9f64128c4` | P13 | — | L10 | Opt-in static analysis of lang: detekt and CPD | Configure lang's detekt for its style, and baseline what is left, so that a run reports only new findings |
| 506 | `79afbd9e7d` | P13 | — | L10 | Opt-in static analysis of lang: detekt and CPD | Find duplicated code in lang as IntelliJ's "Duplicated code fragment" inspection does, renamed copies too |
| 507 | `cfe14ce095` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Keep the cause of a refused settings change, undo or range format, which detekt found swallowed |
| 508 | `efd4faf5f2` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Fix detekt's small findings in the language server: an unused parameter, an empty flush, shadowed its, range loops |
| 509 | `2592fd108f` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Narrow two of the 55 catch-alls that detekt found in lang's main code, and keep the rest, which are deliberate |
| 510 | `7b79b98173` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the IntelliJ plugin's duplicated action and Enter-repair code: XtcProjectAction, blockSplit and repair |
| 511 | `03c28c39ca` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the language server's location requests and edit conversion, and say the semantic tokens setting once |
| 512 | `d2db02b3de` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the tree-sitter code's duplicated helpers: shorthand properties, typed declarations, a template's end |
| 513 | `e3f41c6ced` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the compiler adapter's duplicated refactoring code: a source's plan and edit, a removal, a module's alias |
| 514 | `a8611f36b2` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Escape a C char literal in one place in the scanner generator: escapeForC, which CCodeDsl had twice over |
| 515 | `5a7c57ccc5` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Build the extension's invalid-settings message once, and offer a Gradle build's Test and Clean tasks once for either build mode |
| 516 | `b26a07f6b4` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the language server's cancellation-owning future and its formatter's parenthesis search |
| 517 | `e0e0f9a4bd` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Generate TextMate's operator patterns from one list of categories, not seven copies of the same block |
| 518 | `1ffe7ec4ab` | P7 | — | L6 | Callers that a write action interrupted in the Call Hierarchy (UP88) | Wait in XtcCallHierarchyProviderTest until LSP4IJ has connected the file, before asking for the call hierarchy |
| 519 | `98846e8acd` | P12 | — | L10 | The playbook container and the IDE it drives | Run as many playbook containers at once as the engine's memory holds, each slot with its own lock and work volume |
| 520 | `2b67255ba3` | P12 | — | L10 | The playbook container and the IDE it drives | Give each playbook container slot its own Gradle and Maven volumes, which two containers can't share |
| 521 | `c60cd24b86` | P13 | — | L10 | Opt-in static analysis of lang: detekt and CPD | Declare lang's detekt and PMD tool configurations with create(), not the delegated property Gradle 9.9 deprecates |
| 522 | `50b6ca1fbc` | P12 | — | L10 | The playbook container and the IDE it drives | Print, at most every two minutes, how many of a playbook run's cases have run, are left, passed and failed |
| 523 | `03a90e8102` | P12 | — | L10 | The playbook container and the IDE it drives | Fit playbook container runs to a smaller machine: a run's memory at most the machine's, and slots by CPUs too |
| 524 | `53075c2f0b` | P7 | — | L6 | Installable in every JetBrains IDE: no Java dependency, Gradle optional | Make the IntelliJ plugin installable in every JetBrains IDE: no Java dependency, and Gradle only where the IDE has it |
| 525 | `23cd3df46d` | P13 | — | L10 | The user guide, with screenshots from the tours | Correct the user guide where the playbooks show it wrong, and add links and implement or override |
| 526 | `b6622a608a` | P12 | — | L10 | Playbook documentation | Drop the retired X273-X275 from the scope that the VS Code playbook's results.json reports |
| 527 | `572dc0c55a` | P7 | — | L6 | Callers that a write action interrupted in the Call Hierarchy (UP88) | Find the plugin's Call Hierarchy browser in playbook case X39, which UP88's workaround renamed |
| 528 | `18f04d74c4` | P7 | — | L6 | Installable in every JetBrains IDE: no Java dependency, Gradle optional | Name the plugin's required-dependency test as master's #810 does, with the test runner among them |
| 529 | `73437726b7` | P12 | — | L10 | The IntelliJ tour, its recording and video | Slow the tour videos down for a viewer to follow: clips at a third of their speed, longer holds and reading times |
| 530 | `69a61e2f1a` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Add lang/protocol, the module the IntelliJ plugin and the servers share, with xunit's TestEvent |
| 531 | `0697bc9e41` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Move the xtc/ extension's interfaces and types into lang/protocol, as the server puts them on the wire |
| 532 | `52df7bd2c4` | P4 | — | L1, L2 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Share the xtc.* keys and a build's summary text through lang/protocol |
| 533 | `db2959da33` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Share the compiler's library settings through lang/protocol: their shape and how a path names a file |
| 534 | `f30af2f2b4` | P4 | — | L1, L2 | Keep documents current and the server responsive | Answer xtc/tests when a document's close retires the compile it waits for (X342) |
| 535 | `8b3ec7490b` | P4 | — | L1 | Keep documents current and the server responsive | Keep listed code actions resolvable across a close that leaves a document's text as on disk |
| 536 | `79b591b55d` | P12 | — | L10 | Individual playbook case fixes | Open a companion destination in IntelliJ's playbook after the quick fix's edit has changed it (X214) |
| 537 | `521960c8fb` | P12 | — | L10 | Test code shared instead of copied | Share the IntelliJ playbook executors' repeated steps instead of copying them per case |
| 538 | `6cc978c425` | P12 | — | L10 | Test code shared instead of copied | Share the playbook probe's breakpoint states, variable paths and child nodes |
| 539 | `d9f66d23b3` | P12 | — | L10 | Test code shared instead of copied | Share the IntelliJ tour's repeated test-run, attach and adapter steps |
| 540 | `94ec80da37` | P12 | — | L10 | Test code shared instead of copied | Launch XtcDebugServerTest's session through shared helpers instead of repeating the steps |
| 541 | `0e9292a7ff` | P12 | — | L10 | Test code shared instead of copied | Share the playbook's semantic-token reads, workspace models and xunit case heads |
| 542 | `055d8b52cf` | P12 | — | L10 | Test code shared instead of copied | Share the plugin unit tests' disk files, connection, waits and opens through LightEditor |
| 543 | `a019a5cd7b` | P12 | — | L10 | Test code shared instead of copied | Start the lsp-server run tests' debug sessions through one fixture instead of copying the setup |
| 544 | `61898a2e94` | P12 | — | L10 | Test code shared instead of copied | Share the lsp-server adapter tests' source writer and text edit application |
| 545 | `16f93e7730` | P12 | — | L10 | Test code shared instead of copied | Share the embedding's incomplete analysis in the header tests, and merge their identical cases |
| 546 | `7b6229b5c8` | P12 | — | L10 | Test code shared instead of copied | Shorten the code action tests with the shared edits and per-class helpers |
| 547 | `f52f506043` | P12 | — | L10 | Test code shared instead of copied | Share an adapter with a module compile hook among the tests that count or hold compiles |
| 548 | `3385be52c0` | P12 | — | L10 | Test code shared instead of copied | Share the rename tests' App.x workspace, rename-at-offset and library/consumer fixtures |
| 549 | `1288e0b87e` | P12 | — | L10 | Test code shared instead of copied | Merge FormattingConfigRoundTripTest's mock clients and server setup |
| 550 | `4901f5d515` | P12 | — | L10 | Test code shared instead of copied | Apply the missing member, extraction and initializer tests' edits with the shared apply |
| 551 | `15534c7a95` | P12 | — | L10 | Test code shared instead of copied | Check XdkMemberUseTrackerTest's renames of foo through one helper |
| 552 | `58f33adc60` | P12 | — | L10 | Test code shared instead of copied | Share the marker comment position of the navigation, lookup and occurrence tests |
| 553 | `5a11470e4f` | P12 | — | L10 | Test code shared instead of copied | Fix the ten detekt findings the test deduplication brought: a named analysis, two commented overrides, TestConsole's file |
| 554 | `a0404684d5` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Let the IntelliJ plugin's Compiler settings page open when the library settings hold a key it doesn't know |
| 555 | `b063c0532a` | P7 | — | L6 | Light test fixes | Hold ClosedFileProblemsTest's later workspace pulls until its next refresh, so that none lands after its build |
| 556 | `276b0f042a` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Read XdkPullDiagnosticsTest's traced answers in the order their queries came, not the order their ends were written |
| 557 | `0552528a89` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a named argument of another module's method, as inPlace in freeze(inPlace=True), to its parameter in that module's source |
| 558 | `b6f1d3842c` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a formal type that a lambda names, as To in n -> n.toIntN().as(To), to the method's or the class's formal type |
| 559 | `bbaea9d13b` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a parameter of a constructor with a finally block that only lambdas in its body name to its declaration |
| 560 | `f3a5f795e9` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Place a label written with unicode escapes where it is written, in its declaration, a break and a continue |
| 561 | `6e4f559618` | P13 | X5 | — | Packaging tasks and build defaults | Say what MarketplaceListingTest's listing numbers are: a real listing's, and which of them the reader uses |
| 562 | `3d23fde1b1` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Refill doc and block comment paragraphs that run past the margin, with a wrapComments formatting setting (K7) |
| 563 | `84d32b349b` | P6 | — | L4 | Say what a change to a public declaration reaches outside the workspace | Say, when a rename leaves string literals and comments that spell the old name, how many and where |
| 564 | `b0406c9126` | P12 | — | L10 | The playbook container and the IDE it drives | Give each playbook container slot its own /out, so that one checkout's runs in two slots keep each other's recording |
| 565 | `b861367c21` | P9 | — | L8 | Build and run with the embedded compiler, the default build mode | Terminate the extension's tasks also when the terminate comes before VS Code has started them |
| 566 | `cda62eb80e` | P12 | — | L10 | The VS Code tour | Stop tasks again while any are left in the VS Code tour's stopAll, and wait for the embedded runs' ends |
| 567 | `1fab08bf13` | P12 | — | L10 | The VS Code tour | Count no silent embedded run as work in the VS Code tour's waits, so a stop that does not take fails within the hang window |
| 568 | `553217866f` | P12 | — | L10 | The VS Code tour | Wait for the VS Code tour's clicks and focus as its waits do, and close the context menu that a failed step leaves |
| 569 | `ccfcee5a75` | P12 | X5 | L10 | The playbook container and the IDE it drives | Build the playbook container's XDK first when the slot's build is of other sources than the checkout's |
| 570 | `a48f847110` | P12 | — | L10 | The playbook container and the IDE it drives | Let playbook container runs take the first free slot, in the order they asked, instead of their checkout's slot |
| 571 | `3b7dab9f2b` | P12 | — | L10 | Test code shared instead of copied | Share the VS Code playbook's fixture steps across its files: one module, a Gradle model, the server's status, the outside-uses message |
| 572 | `ac880ec486` | P12 | — | L10 | Test code shared instead of copied | Run the VS Code playbook's debug cases through one Debugger, its runs through Executions, and its tests through one TestWatch |
| 573 | `e4c0d4b6b7` | P12 | — | L10 | Test code shared instead of copied | Share the VS Code playbook's completion and argument steps: names without snippets, a replaced range, a signature, an accepted name |
| 574 | `13e956c0db` | P12 | — | L10 | Playbook cases added after the catalog | Check in both editors' X269 that the memory policy and the maximum heap reach the restarted server, and that JVM options win |
| 575 | `4246c1e97d` | P12 | — | L10 | Playbook cases added after the catalog | Add X352 to both editors' playbooks: a loop's label, its hover, highlights, references, definition and renames |
| 576 | `e745b91e7b` | P12 | — | L10 | Playbook cases added after the catalog | Add X353 to both editors' playbooks: a constructor's parameter with a finally block, from its body and a named argument |
| 577 | `5ef7dda409` | P12 | — | L10 | Playbook cases added after the catalog | Add X354 to both editors' playbooks: Build and Run in the automatic build mode, beside a Gradle build and without one |
| 578 | `0cf700b58a` | P12 | — | L10 | Playbook cases added after the catalog | Add X355 to both editors' playbooks: tests that don't show, of a module that doesn't parse and of one whose dependency has an error |
| 579 | `9672c5281d` | P12 | — | L10 | Playbook cases added after the catalog | Add X356 to both editors' playbooks: Go to Symbol in Workspace finds the XDK's declarations, read-only |
| 580 | `2d0c068fef` | P12 | — | L10 | Playbook cases added after the catalog | Add X357 to both editors' playbooks: Organize Imports removes an unused import and sorts the rest, in one edit |
| 581 | `be9ec48e06` | P12 | — | L10 | Playbook cases added after the catalog | Add X358 to both editors' playbooks: hover and Quick Documentation of the XDK's types and methods show their doc comments |
| 582 | `4a9a2604b2` | P12 | — | L10 | Playbook cases added after the catalog | Add X359 to both editors' playbooks: Go to Definition on a named argument of an XDK method opens its parameter, read-only |
| 583 | `6b3d9e6d3a` | P12 | — | L10 | Playbook cases added after the catalog | Add X360 to both editors' playbooks: a method's type parameter named in a lambda is the method's |
| 584 | `0f7bf4e208` | P4 | — | L1 | Keep documents current and the server responsive | Answer Find References again when documents only opened or closed while it ran, not with the cancellation that showed X251 none |
| 585 | `3814e2eb35` | P11 | — | L5 | Navigate the XDK's library sources | Find the XDK's declarations in Go to Symbol in Workspace, after the workspace's own, so that X356 passes in both editors |
| 586 | `5edfc99487` | P12 | — | L10 | The VS Code tour | Open the VS Code tour's Explorer name box in Rename a file once the tree has the keyboard on Hand.x, and again until it shows |
| 587 | `2dd855a017` | P12 | — | L10 | The VS Code tour | Press Ctrl+Alt+X, B and Ctrl+Alt+X, R as keys in both editor tours, and check what each does |
| 588 | `6290049843` | P12 | — | L10 | IntelliJ tour step fixes | Check Rebuild Project, Ctrl+Shift+F10 and a Gradle-mode Build Project in the IntelliJ tour |
| 589 | `2df1cd61ae` | P12 | — | L10 | The VS Code tour | Check in the VS Code tour that the language server comes back when its process dies |
| 590 | `9143c15d7c` | P12 | — | L10 | The VS Code tour | Show refactoring's refusals in both editor tours: a rename that would change what the code means, and one of the XDK's name |
| 591 | `6116dcbe36` | P10 | — | L9 | Debug through the language server | Tell a debug session where a debugged file's breakpoints are as an edit moves them, so VS Code moves its markers without a save |
| 592 | `9f7b21fd8b` | P12 | — | L10 | The VS Code tour | Show breakpoints while you edit in both editor tours: one that follows its line as a line is typed above it |
| 593 | `69c6b1397c` | P12 | — | L10 | IntelliJ tour step fixes | Bring the IntelliJ tour's coverage map up to LSP4IJ 0.30.1, and list the plugin's build mode, restart and Run All Tests actions |
| 594 | `c4cc962ad2` | P12 | — | L10 | The VS Code tour | Show Go to Definition from a named argument into the XDK's source, read-only, in both editor tours |
| 595 | `e1bf2291fd` | P12 | — | L10 | The VS Code tour | Choose a context menu's item by Enter in the VS Code tour when its click only gave it the keyboard |
| 596 | `51a58657ef` | P13 | — | L10 | The user guide, with screenshots from the tours | Say in the user guide that only a parse error hides a test module's tests, and how IntelliJ finds the XDK's symbols |
| 597 | `902eb16576` | P12 | — | L10 | The playbook container and the IDE it drives | Remove the Gradle caches and wrappers of other Gradle versions from a container slot before its run |
| 598 | `b008020221` | P9 | — | L8 | Build and run with the embedded compiler, the default build mode | Tag the extension's repeated task terminate with UP91, VS Code's dropped early terminate (microsoft/vscode#350588) |
| 599 | `634e3bb0d8` | P12 | — | L10 | Test code shared instead of copied | Make lang's three copies of Awaiting.kt one test fixture, org.xvm.testing's, in a new project, lang/test-support |
| 600 | `c8902f0d42` | P6 | — | L4 | Rename guards and proofs | Say in VS Code why a rename is refused, as IntelliJ's plugin does, instead of VS Code's "No result." |
| 601 | `5ad967d538` | P6 | — | L4 | Rename guards and proofs | Answer xtc/rename's refusals with their reason, as textDocument/rename does, instead of as an internal error |
| 602 | `c2a594df71` | P12 | — | L10 | IntelliJ tour step fixes | Report a tour wait in IntelliJ about once a minute, as the VS Code tour's waits do |
| 603 | `d24e7e9ad6` | P12 | — | L10 | IntelliJ tour step fixes | Read the IntelliJ tour's negative checks once what could cause them has run, instead of waiting out the hang's bound |
| 604 | `1c21c90f9d` | P12 | — | L10 | IntelliJ tour step fixes | Report the IntelliJ tour's start-up waits about once a minute, as its other waits now do |
| 605 | `3b54d3f001` | P12 | — | L10 | IntelliJ tour step fixes | Report a tour wait once a minute, not in a burst after a blocked call, and leave no wait after a probe timeout silent |
| 606 | `c8da8faa54` | P12 | — | L10 | The playbook container and the IDE it drives | Copy back only the VS Code runs that a container made, not every run its slot's work volume keeps |
| 607 | `9e9207f996` | P6 | — | L4 | Rename guards and proofs | Answer a rename that can't be proven, or that a change overtook, for what it is, and let a cancel reach a plain rename's proof |
| 608 | `4f810b8564` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Print a stalled close's fibers before the watchdog fails it, which in CI they never were |
| 609 | `eb4f8c30c8` | P6 | — | L4 | Rename guards and proofs | Show nothing in IntelliJ for a rename that the user cancels, not "Rename failed: null" |
| 610 | `04608ba925` | P8 | — | L7 | Moves in the Explorer | Ask the server again for a move's edits when a document's release cancelled or overtook its proof, not move without them |
| 611 | `9eb7b779bf` | P12 | — | L10 | Individual playbook case fixes | Wait for a moved type's files in VS Code's playbook while VS Code's events of them come, not for a fixed 30 s |
| 612 | `af6f389701` | P12 | — | L10 | Individual playbook case fixes | Let one case's failure in VS Code's playbook fail that case alone, and restore the editor, not end the run |
| 613 | `5a09339c9f` | P12 | — | L10 | The VS Code tour | Open a file by Quick Open in the VS Code tour again until it takes, typing only once the box has the keyboard |
| 614 | `72f3f6e4d3` | P12 | — | L10 | The VS Code tour | Count no edit of a log as work under way in the VS Code tour's waits |
| 615 | `4474081595` | P12 | — | L10 | The playbook container and the IDE it drives | Run the server's suites before a full VS Code playbook run only when asked, and print the icon task's files only on request |
| 616 | `02d1b74730` | P7 | — | L6 | Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | Drop the IntelliJ plugin's own save of the closed documents a rename changes, which LSP4IJ 0.30.1 does (UP21) |
| 617 | `d9afd6ffe4` | P12 | — | L10 | The playbook container and the IDE it drives | Give the playbook container a session bus and a stand-in system bus, so VS Code's Chromium stops logging D-Bus errors |
| 618 | `564192faa3` | P12 | — | L10 | IntelliJ tour step fixes | Count as a tour wait's progress only what could make its condition hold, and give the start-up waits the idle check |
| 619 | `b200df6d56` | P12 | — | L10 | Individual playbook case fixes | Wait for the IntelliJ playbook's Structure tree as the tour's waits do, not with the driver's fixed ten and five seconds |
| 620 | `c88b55acb1` | P12 | — | L10 | IntelliJ tour step fixes | Show the IntelliJ tour's conditional breakpoint balloon once Deck.x's lenses are in place, past the build mode's balloon |
| 621 | `8db2e2f761` | P12 | — | L10 | The playbook container and the IDE it drives | Run the IntelliJ playbook's harness tests in a category of their own, first in every playbook and tour run |
| 622 | `04af0af9bc` | P12 | — | L10 | Individual playbook case fixes | Find the IntelliJ playbook's Structure window by its own title, not by names that the Project window can have |
| 623 | `c436e53783` | P12 | — | L10 | IntelliJ tour step fixes | Say in the IntelliJ tour's Ctrl+Alt+X, L check's failure what the IDE got of the chord's keys |
| 624 | `856c92b8c6` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Say what the IntelliJ playbook's UP07 waits are, and reopen the intention menu once nothing could show it |
| 625 | `c027168e6e` | P4 | — | L1, L2 | Keep documents current and the server responsive | End no workspace request when the editor releases a document outside the graph, or closes one the server does not have open |
| 626 | `55203f0365` | P4 | — | L1, L2 | Keep documents current and the server responsive | Pull a workspace document's diagnostics without waiting for a library source's compile, which Go to Definition starts |
| 627 | `b3a053b3b4` | P6 | — | L4 | Rename guards and proofs | Let a rename or a move in VS Code outlast the release of a document whose text its file has, as the server's proof does |
| 628 | `2c04410a51` | P4 | — | L1 | Keep documents current and the server responsive | End no workspace request when VS Code releases a library's source that Go to Definition opened |
| 629 | `f735d8bc7e` | P12 | — | L10 | Individual playbook case fixes | Give the editor the keyboard in VS Code's playbook again until it takes, and wait for the workbench's widgets while it works, not for fixed seconds |
| 630 | `e911f6ab61` | P12 | — | L10 | The VS Code tour | Press Enter on a VS Code tour menu's item only once the window has run what the click started, not into what it opened |
| 631 | `4cfb2811e2` | P12 | X5 | L10 | Individual playbook case fixes | Report a VS Code playbook case that fails with a known host bug's exact symptom as a known host failure, apart, and leave the run green |
| 632 | `ed34feab7b` | P12 | — | L10 | The playbook container and the IDE it drives | Run VS Code's playbook and tour harness tests in a group of their own, first in every playbook and tour run, not in the extension suite |
| 633 | `37d31b112c` | P12 | — | L10 | Individual playbook case fixes | Press X130's Redo only once VS Code's Undo has ended with its didRenameFiles, not as soon as the folders are back on disk |
| 634 | `382b218347` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Format each file with the settings its .editorconfig files give, over the editor's, and describe the formatting settings in the user guide |
| 635 | `a319411350` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Read .editorconfig files in IntelliJ only while IntelliJ applies them itself, as its EditorConfig switch says |
| 636 | `025467dea1` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Trim trailing whitespace in the Tree-sitter and base formatters only as the options ask, for a whole document too |
| 637 | `6c319b2c9c` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Apply a file's end_of_line from .editorconfig in VS Code's Format Document, which no formatting edit can do |
| 638 | `ff7537177d` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Keep the lines between IntelliJ's formatter markers as they are, and read the wiki's continuation_indent_size too |
| 639 | `4f7061b9a3` | P13 | — | L10 | The lang documentation | Pad the aligned Markdown tables under lang/ so their columns line up again |
| 640 | `ae7c821cff` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Ask for the trim in the server test that formats a document whose only fault is its trailing whitespace |
| 641 | `d3f2985a85` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Refuse embedded builds and runs of a project on another XDK, and tell the editors which folders build with Gradle and why |
| 642 | `1112b4f9e7` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Build a folder on another XDK with Gradle in both editors, and say which XDK it builds with |
| 643 | `c7ac5779b6` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Describe the Gradle mode of a project on another XDK in the user guide and the configuration reference |
| 644 | `cb37a6f76c` | P4 | — | L1, L2 | Keep documents current and the server responsive | Keep workspace requests and analyses through the close or open of a graph member with its file's text |
| 645 | `c2385ccc40` | P4 | — | L1 | Keep documents current and the server responsive | Answer a request whose work the server retired for a change with ContentModified, and a document's diagnostic pull with a cancellation |
| 646 | `de5a2e4c5b` | P6 | — | L4 | Rename guards and proofs | Answer a file move that can't be proven, or that a change overtook, for what it is, as a rename answers, and show its reason in both editors |
| 647 | `f67b184c45` | P12 | — | L10 | Individual playbook case fixes | Wait in VS Code's playbook while what could end a wait or a case is under way, not for fixed bounds |
| 648 | `de74e8afd6` | P12 | — | L10 | Playbook cases added after the catalog | Describe X361–X366 in the playbook catalog and the manual test plan: formatting from .editorconfig, and a folder on another XDK |
| 649 | `969aac499e` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run a module's Gradle tasks in its own folder's Gradle build in a VS Code window of several folders |
| 650 | `c415b71acb` | P12 | — | L10 | Playbook cases added after the catalog | Add X361–X366 to the VS Code playbook |
| 651 | `58fca6ecb8` | P12 | — | L10 | Playbook cases added after the catalog | Add X361–X363, X365 and X366 to the IntelliJ playbook |
| 652 | `c96dde0cc3` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run an included build's Gradle tasks in VS Code from the build that includes it, as its imported model says |
| 653 | `fa6a147bc4` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Ask which folder's build runs Run Module's module when no folder holds it, in a VS Code window of several folders |
| 654 | `ccdc10e0f9` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Give VS Code's notice that a folder builds with Gradle once a session for each folder while it is in the window |
| 655 | `a1b955bfa7` | P12 | — | L10 | Playbook cases added after the catalog | Read X366's Gradle run output in VS Code's task terminal, check its notice always, and make its XDKs from this tree's installDist |
| 656 | `8e6593ef51` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Give an Ecstasy file .editorconfig's end_of_line at IntelliJ's Reformat Code, and check X363's unchanged formats through it |
| 657 | `229a5f1b70` | P12 | — | L10 | Playbook cases added after the catalog | Open X366's and X303's Gradle builds as IntelliJ projects of their own, whose Build Project runs Gradle |
| 658 | `b6fa3efe34` | P4 | — | L1, L2 | Keep documents current and the server responsive | Let the queries on a module's compile go on when a member's open with its file's text replaces that compile |
| 659 | `f24f09b775` | P4 | — | L1, L2 | Keep documents current and the server responsive | Keep a document's own requests through its release or its open with its file's text, and say in ContentModified what overtook a request |
| 660 | `cd75345d80` | P4 | — | L1, L2 | Keep documents current and the server responsive | Let a request share a pending graph query that asks what it asks of the same inputs, instead of taking its place |
| 661 | `25543c73e5` | P4 | — | L1, L2 | Keep documents current and the server responsive | Test that a shared graph query ends only with its last request, and end a closed file's query that no analysis answers |
| 662 | `44951ffefd` | P12 | — | L10 | Individual playbook case fixes | Wait in a native Go to check until the EDT has run LSP4IJ's answer, before the case closes its file |
| 663 | `e43f8bf45a` | P12 | — | L10 | Individual playbook case fixes | Fail a playbook wait for a refactoring's edit at once with the IDE's refusal, and by the idle rule |
| 664 | `fa1e8c6168` | P6 | — | L4 | Rename guards and proofs | Keep a rename's proof current through a document opened with its file's text or deleted before the request |
| 665 | `19d90ec8ee` | P6 | — | L4 | Rename guards and proofs | Refuse a rename whose edit reaches a document with unsaved changes that the server never read, saved since or not |
| 666 | `e519cef861` | P12 | — | L10 | Individual playbook case fixes | Make the VS Code harness's own waits hear only what they are fed, and count no change of the window's focus as work |
| 667 | `ff24427b6c` | P12 | — | L10 | Individual playbook case fixes | Make X27's folders one at a time in VS Code, each once the server heard of it, and wait for the watcher's events of Bad.x |
| 668 | `9f02c79f2c` | P4 | — | L1 | Keep documents current and the server responsive | Test that a watcher's creation and deletion of a closed member come and go in the workspace's pull, in and out of the graph |
| 669 | `4b6c5d9a1d` | P12 | — | L10 | Narration of the editor tours | Write the narration of the IntelliJ and VS Code tours, a paragraph per section and step |
| 670 | `056397238c` | P12 | — | L10 | Narration of the editor tours | Narrate editor tours with local voices and synchronized subtitles |
| 671 | `ca3a578abd` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Count xtc/endOfLine among the server's xtc messages in the plugin's protocol endpoints test |
| 672 | `2f51edb7e7` | P6 | — | L4 | Rename guards and proofs | Prove each edit of a rename or a move against the text the server computed it from, by its hash |
| 673 | `4e13567506` | P4 | — | L1, L2 | Keep documents current and the server responsive | Recheck the sources of open modules outside the graph at each workspace pull, for a change that no watcher reported |
| 674 | `ca592d784f` | P12 | — | L10 | Individual playbook case fixes | Drive the IDE's refusal of a file rename by notification in X128, and the rename dialog's error text in X58 |
| 675 | `13f8626fb3` | P11 | — | L5 | Temporary directories and their locks | Keep the language server's temporary files in a directory of the user's own, and never follow a link deleting them |
| 676 | `b2c3f0e6f1` | P11 | — | L5 | Temporary directories and their locks | Wait at most two minutes for another server's hold of a temporary directory's guard, and fail what needed it with why |
| 677 | `154478801d` | P9 | — | L8 | Embedded runs with their Gradle project's xtcRun and xtcTest settings | Cancel a run's build when the run is stopped before its program starts, which stops the compile and writes nothing |
| 678 | `e5670ceec1` | P12 | — | L10 | The VS Code tour | Count a debug session or a task in the VS Code tour's waits only by what it shows, on the playbook's record, and no server work for a wait only the window can satisfy |
| 679 | `c932083f8c` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Name the commit and branch of each XDK in the reason that a project on another XDK builds with Gradle |
| 680 | `0e979af2ac` | P9 | X4 | — | Supervised execution workers | Count no console code of an ended run in what the execution worker keeps, also before the code's answer has come |
| 681 | `0417eb99c0` | P10 | X4 | — | Debugged stacks end at the host's fiber; failed requests say why | Leave the host's calls into the runtime's own services, such as its clock, alone in the debugger, so a close ends |
| 682 | `276d1e15e3` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Test the line separator that XtcFormattingService gives a file on its synchronous path, on save and headless |
| 683 | `f86e1a0f37` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Tag the playbook's Language Servers view opening as UP98, and name UP73 in StructureViews' stale symbols TODO |
| 684 | `181df0f3ba` | P4 | — | L1, L2 | Time and heap logs of the server's work | Walk what the language server's caches hold, on request, as xtc/heapReport, with an IntelliJ action and a VS Code command |
| 685 | `b255894ae8` | P4 | — | L1 | Time and heap logs of the server's work | Dump the language server's heap on request and analyze the dump in a JVM of its own, by the same roots as the cache walk |
| 686 | `b237ff5a64` | P4 | — | L1 | Time and heap logs of the server's work | Leave the dump's description of its roots and weak references out of the dump's dominator tree, so that retained sizes hold |
| 687 | `8f37c3c450` | P4 | — | L1 | Time and heap logs of the server's work | Keep heap dumps and reports out of the server's support bundle, and delete a closed session's dumps at once |
| 688 | `49b1ef9317` | P4 | — | L1 | Time and heap logs of the server's work | End a heap dump's analysis with the server, take one dump at a time where it fits, and name every failure |
| 689 | `b1e8942075` | P4 | — | L1, L2 | Time and heap logs of the server's work | Bound the cache walk's table rather than its work, report the compiler's singleton, and clear detekt's findings |
| 690 | `348f99e400` | P4 | — | L1 | Time and heap logs of the server's work | Harden the heap dump's parser, keep its state private, and check the javatools fields the analysis reads by name |
| 691 | `82cc6d000c` | P4 | — | L1 | Time and heap logs of the server's work | Show the heap dump's progress in both editors, and the server's reason when a heap report is refused |
| 692 | `f7023e7ae5` | P4 | — | L1 | Time and heap logs of the server's work | Measure the language server's memory for workspaces of N modules with a probe run on request |
| 693 | `c8ab5de882` | P4 | — | L1, L2 | Time and heap logs of the server's work | Keep a module analysis' document URIs as a copy, so that the build cache keeps no compile |
| 694 | `046a1ef23a` | P4 | — | L1, L2 | Time and heap logs of the server's work | Keep an outline of each document's tree in its analysis, so that the analysis keeps no compile |
| 695 | `25d76fe929` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Verify the IntelliJ plugin offline against the catalog's IDEs and LSP4IJ |
| 696 | `fb38d09f20` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Pin the Plugin Verifier and the Marketplace ZIP Signer in the version catalog |
| 697 | `32c8a92013` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Install the LSP4IJ that the build uses with installPlugin, in place of a newer one too |
| 698 | `575b3b0993` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Describe the pinned, offline Plugin Verifier and the catalog's LSP4IJ in testing.md |
| 699 | `11cb81a495` | P4 | — | L2 | Time and heap logs of the server's work | Read a typeless type parameter's extent from the compiler, now that errs has #836 |
| 700 | `21b94e9f2f` | P9 | — | L8 | Reuse unchanged modules, rebuild when files change while compiling | Say why an embedded build stopped when its files changed on disk during every attempt |
