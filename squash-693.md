# Squashing #693 into reviewable pull requests

A plan only: making it changed nothing in #693. It covers the 687 commits of `errs/full-testable-lsp-20261009` over `master` (tip `f45a7c2a8b`, master `60de91f4f6`, 2026-11-29), numbered 1 to 687 from the oldest, with their short hashes. Commits 1-397 were planned on 2026-11-23; the rebase onto master of 2026-11-25 kept their numbers and gave them new hashes. Commits 398-687 came after, and were placed by the same rules. Three are open on master as their own PRs, and each takes its commits out of #693 when it merges: 458, with 499, 521, 644 and 652 its review rounds, is #802; 196, with the test fixtures of 194 (`Await` and `Watchdog`; 194's edits of #693's own tests stay), is #811; and 170 and 198 are #812, on #811's branch, as their tests wait through its fixtures. #813's four commits, 407, 465, 470 and 613 then, merged to master as ede5667376 on 2026-11-27; #693 was rebased onto it without them, which renumbered the commits after 407. #804's four commits, 467, 471, 473 and 474 then, merged to master as 2e26663249 on 2026-11-25; #693 was rebased onto it without them, which renumbered the commits after 467. #808's three, 481-483 then, merged as fb7ba82052 on 2026-11-26, and #693 was rebased onto it without them, which renumbered the commits after 480. #810, the plugin installable in every JetBrains IDE, merged as 4350e40af0 the same day; #693 was rebased onto it with no commit dropped, as its own fuller change (Gradle optional, not removed) is commit 530.

It proposes 15 pull requests, each of which changes either only files outside lang/ (xvm only: X1-X5) or only files in lang/ (lang only: L1-L10), merged in one order. To get there, the commits are first sorted into 13 topics (P1-P13), the commits of a topic that implement or fix the same thing, however far apart, are grouped to be joined, and every commit is then divided at lang/: its other files go to its topic's xvm PR, its lang/ files to its topic's lang PR.

## The pull requests, in merge order

| Order | PR | Changes only | Title | Prerequisites | Built from topics | Commits with a part in it | Added lines: main / tests |
|---|---|---|---|---|---|---|---|
| 1 | **X1** | files outside lang/ | Compiler diagnostics: the error-listener contract and repository read failures | — (master) | P1 | 12 | 2.9k / 2.8k |
| 2 | **X2** | files outside lang/ | Compiler host API: compilation outcomes, snapshots, syntax and semantic facts | X1 | P2, P11 | 15 | 5.7k / 1.1k |
| 3 | **X3** | files outside lang/ | Compiler analysis of incomplete source: recovery, cursor fitting, declarations | X2 | P3, P4 | 8 | 5.8k / 1.7k |
| 4 | **X4** | files outside lang/ | Runtime support for running, testing and debugging from the editors: the debugger and its agent, xtc, xunit and the Gradle plugin | X3 | P9, P10 | 55 | 9.3k / 5.1k |
| 5 | **X5** | files outside lang/ | Build, CI and test tooling outside lang: CI test tiers, build checks, test hang detection, the LSP4IJ and IntelliJ versions, PR previews | X4 | P4, P7, P12, P13 | 29 | 1.7k / 1.0k |
| 6 | **L1** | lang/ | Language server: the server, its protocol, document synchronization, Tree-sitter and the mock adapter | X3, X5 | P4 | 58 | 12.2k / 15.7k |
| 7 | **L2** | lang/ | Language server: the compiler adapter's core, compiling, discovery, diagnostics and workspace pulls | L1 | P1, P2, P3, P4 | 49 | 9.7k / 17.6k |
| 8 | **L3** | lang/ | Language server: the semantic model and read-only editor features | L2 | P5 | 47 | 7.5k / 8.4k |
| 9 | **L4** | lang/ | Language server: code actions and refactorings | L3 | P6 | 49 | 10.1k / 14.6k |
| 10 | **L5** | lang/ | Language server: the XDK's library sources and the XDK workspace | L3 | P11 | 25 | 3.8k / 3.8k |
| 11 | **L6** | lang/ | IntelliJ plugin, on LSP4IJ 0.30.1 | L4, L5, X5 | P7 | 80 | 10.5k / 6.6k |
| 12 | **L7** | lang/ | VS Code extension | L4, L5 | P8 | 13 | 2.7k / 379 |
| 13 | **L8** | lang/ | Embedded build, run and tests in the language server and both editors | X4, L6, L7 | P9 | 60 | 10.7k / 9.9k |
| 14 | **L9** | lang/ | Debugging: the DAP server, debug sessions, launch and attach, and both editors' debug UI | X4, L8 | P10 | 49 | 8.7k / 11.1k |
| 15 | **L10** | lang/ | Test infrastructure: the playbooks, the scenario catalog, the manual test plan and the tours | L9, X5 | P12, P13 | 253 | 11.0k / 69.7k |

Already open on master, apart from these, each leaving #693 when it merges: #802 (unused constructor arguments, commits 458, 499, 521, 644 and 651); #811 (a hasher map's spare key per thread, 196, with 194's test fixtures); and #812 (Future callbacks and service shutdowns reported and completed, 170 and 198, on #811). #804 (runXtc keeps xtcRun's settings), #813 (the Gradle model's build-tree paths and run settings, and its reports written whole, merged as `ede5667376`), #823 (each project's XDK named in the Gradle model, with its commit and branch, merged as `4bbdfdfcca`), #820 (DirRepository's module-name cache in the user's home directory, merged as `60de91f4f6`), #808 (the plugin tests' one network download dropped) and #810 (the plugin installable in every JetBrains IDE) are merged; #693 was rebased on 2026-11-29 onto master `4bbdfdfcca`, which dropped #823's two commits (645 and 685 then) and renumbered the commits after 645, and then onto `60de91f4f6` (#820), which dropped none.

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
| P1 | Compiler diagnostics: the error-listener contract and repository read failures | master | no | 17 | 4 | 3.1k / 3.3k |
| P2 | Compiler host API: compilation outcomes, snapshots, syntax and semantic facts | P1 | no | 8 | 4 | 5.8k / 3.1k |
| P3 | Compiler analysis of incomplete source: recovery, cursor fitting, declarations | P2 | no | 6 | 2 | 5.7k / 2.0k |
| P4 | Language server core: protocol, document sync, compile pipeline, discovery, diagnostics | P3 | yes, once 5 commits' other files move | 62 | 16 | 21.6k / 30.7k |
| P5 | Language server: semantic model and read-only editor features | P4 | yes | 46 | 8 | 7.6k / 8.4k |
| P6 | Language server: code actions and refactorings | P5 | yes | 48 | 10 | 10.1k / 14.6k |
| P7 | IntelliJ plugin, built against LSP4IJ 0.30.1 | P6 | nearly | 79 | 28 | 10.6k / 6.7k |
| P8 | VS Code extension | P6 | yes | 12 | 7 | 2.7k / 379 |
| P9 | Embedded build, run and tests from the editors | P4 (and P7, P8 for the editor parts) | no | 64 | 22 | 11.4k / 10.6k |
| P10 | Debugger: runtime debugger, DAP server and the editors' debugging | P9 | no | 63 | 36 | 17.3k / 15.4k |
| P11 | The XDK's library sources and the XDK workspace | P5 | yes, once 1 commit's other files move | 26 | 9 | 4.2k / 4.0k |
| P12 | Test infrastructure: playbooks, scenarios, tours and their container | P7-P11 | no | 206 | 23 | 5.6k / 70.1k |
| P13 | Documentation, build and CI | the PRs it documents | no | 50 | 6 | 6.9k / 376 |
| | **Total** | | | **687** | **175** | |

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

Commit 8, `7416e86397` "Integrate compiler-backed language support with IntelliJ and VS Code", adds 109,353 lines: the whole language server, both editors and the playbooks, from the regroup of 2026-10-28. No squash makes it reviewable. Divided by package, it goes to the PRs below; see "Splitting commit 8".

### 2. Workarounds that later commits remove again

These pairs add code and then take most of it back, mostly LSP4IJ 0.21 workarounds that LSP4IJ 0.30.1 made unneeded. Joined, they leave little or nothing; built against 0.30.1 from the start, the workaround never needs to appear.

| Earlier commit | Later commit | Lines of the earlier one that the later one deletes |
|---|---|---|
| 89 `21687436d4` | 366 `bb3d760470` Let LSP4IJ find a stack frame's source in a folder the VFS has not see | 89 of 94 |
| 84 `a978cfe542` | 345 `30ed74af95` Let LSP4IJ order document notifications and check server edits (UP09,  | 66 of 70 |
| 203 `3b773e9b20` | 374 `3da8eef89e` Drop the server's code action budget, which no client asks for since L | 338 of 381 |
| 245 `dd39a7f1e5` | 369 `81ba2fcba5` Let LSP4IJ document a completion item from its resolve (UP78) | 75 of 83 |
| 225 `f1853d78e7` | 367 `65394b54fd` Let LSP4IJ keep Run to Cursor's breakpoint until the program stops (UP | 113 of 155 |
| 181 `87491f1a60` | 363 `9f17b83813` Let LSP4IJ send the edits it holds before a request (UP73) | 136 of 234 |
| 191 `cd0f747923` | 373 `92307e7c04` Let LSP4IJ pull the workspace's diagnostics for closed documents (UP69 | 381 of 910 |
| 159 `868bded99a` | 362 `08642aa436` Let LSP4IJ evaluate a line typed in the Debug console (UP71) | 102 of 358 |
| 197 `a721a46a7b` | 360 `7174b2e38d` Let LSP4IJ make the debugger's expression fragments physical (UP37) | 55 of 100 |
| 108 `b94851c0aa` | 112 `c2d13c4128` Report tests as xunit's own JSON events, which the language server rea | 197 of 1493 |
| 79 `b1f262fe5b` | 105 `b1672bb11f` Move the debugger agent into javatools, with the protocol as records | 870 of 3104 |
| 8 `7416e86397` | 36 `dd980cc361` Remove the document-color prototype | 1227 (the document-color prototype) |
| 8 `7416e86397` | 387 `8257cedae1` Remove monikers from the language server, as neither editor uses them | 884 (the monikers) |

### 3. The LSP4IJ 0.30 series folds away

Commits 325-378 (and 392, 393, 395) move the plugin and the playbook from LSP4IJ 0.21 to 0.30.0 and then 0.30.1: a version bump each, about fifteen commits that each remove one workaround (UP01-UP77), and the playbook cases adjusted to the new version. Since the PRs go to master after 0.30.1 is out, write P7 and P12 against 0.30.1 from their first commit: the bumps become one commit, and each "Let LSP4IJ ..." commit folds into the commit that added its workaround, which then simply doesn't add it.

### 4. Mixed commits to divide by path

These commits change files outside the components of the PR they are placed in, most often a test in another component (the playbook, the server's tests of a compiler API). When the PRs are cut, divide them by path, each part going to the PR of its files, or keep such a test with the change it tests if the PR it would go to comes later:

- 5 `8da93be47c` Expose host compilation outcomes, snapshots, cancellation and cached diagnostics, in P2 (+1,699; also touches: server)
- 6 `eab4b6c312` Expose compilation-owned syntax and resolved semantic facts, in P2 (+2,200; also touches: server)
- 7 `d77375d746` Expose recovery, cursor fitting and declaration analysis to compiler hosts, in P3 (+5,654; also touches: server)
- 9 `64c4095e72` Report repository read attempts without inferring dependency failures, in P1 (+344; also touches: server)
- 10 `bbc64b2dbb` Clarify tooling contracts and isolate partial AST helpers, in P2 (+3,383; also touches: intellij, playbook, server, vscode)
- 11 `8898d093fc` Keep unchanged repository read failures cached until file metadata changes, in P1 (+215; also touches: server)
- 15 `8b715e55be` Document compiler support for the language server, in P2 (+1,345; also touches: playbook)
- 16 `44c62fbb75` Guard code actions and renames at synthetic bodies and locked library sources, in P6 (+254; also touches: intellij)
- 17 `46796d8097` Restart editor-owned language servers from a project-scoped CLI, in P7 (+607; also touches: playbook, vscode)
- 18 `61fadd0dce` Group source bindings, clean up the compiler AST and share duplicated code, in P3 (+1,704; also touches: intellij, server)
- 20 `2f6491f796` Build and run with the embedded compiler in the server and both editors, in P9 (+2,902; also touches: compiler, playbook)
- 22 `7eb9dfae0b` Cover embedded build, run, debug launches and the adapter chooser in the shared playbook, in P12 (+1,165; also touches: intellij, vscode)
- 23 `81ae9c0a9d` Keep documents current and the server responsive, and name its own diagnostics, in P4 (+1,211; also touches: intellij, playbook, vscode)
- 25 `f3c95042e1` Let embedded runs read console input in both editors, in P9 (+719; also touches: playbook)
- 27 `2ceadf8e8e` Make embedded the default build mode, chosen per editor, in P9 (+636; also touches: playbook)
- 29 `aee3c7ac7d` Run programs side by side in supervised execution workers, in P9 (+1,282; also touches: playbook)
- 30 `c34f3f32ed` Find entry methods through the module's type and pass them with their arguments, in P9 (+477; also touches: compiler)
- 31 `52f38e7ed6` Keep indentation while typing, and lay out switches as the XDK does, in P5 (+850; also touches: intellij, playbook, vscode)
- 34 `d5de1fac83` Build and run the editor's text unsaved, and report why a run cannot start, in P9 (+605; also touches: compiler, playbook)
- 35 `78eb7b0ab1` Declare fields first and use plain names in the new classes, in P4 (+699; also touches: compiler, intellij, playbook, runtime)
- 37 `042c733530` Rename adopted properties, widen extraction, and move and rename discovered roots, in P6 (+1,270; also touches: intellij, playbook, vscode)
- 38 `530dd35973` Show a Run icon in IntelliJ's gutter, and build a generated project with real Gradle, in P9 (+682; also touches: playbook)
- 39 `fec5c98974` End runs and workers cleanly, and measure them without waiting for the collector, in P9 (+696; also touches: compiler)
- 42 `d1a74db635` Keep the build's jars whole and its test runs focused, in P4 (+405; also touches: compiler, intellij, playbook, vscode)
- 43 `ed2772ee7f` Take LSP4IJ from a Marketplace channel, and keep the playbooks' checks and roots clean, in P12 (+356; also touches: intellij)
- 46 `976d843566` Debug programs from VS Code and IntelliJ through the language server, in P10 (+4,010; also touches: compiler, playbook)
- 47 `173bf16ca2` Show a stopped frame's variables, and step over, into and out of calls, in P10 (+1,762; also touches: compiler, playbook)
- 48 `bf2bae739d` Stop at exceptions, pause a running program, and stop on entry, in P10 (+1,663; also touches: compiler, playbook)
- 49 `f3de305f6d` Evaluate watches and hovers on paths in a stopped frame, in P10 (+677; also touches: compiler, playbook)
- 50 `59494df61d` Conditional breakpoints, hit counts, logpoints and exception classes, in P10 (+1,217; also touches: compiler, playbook)
- 51 `8bdbfd30f1` Evaluate expressions with operators without running the program's code, in P10 (+1,263; also touches: compiler, playbook)
- 53 `4a807125b6` Run code typed in the Debug Console on the stopped fiber, in P10 (+2,734; also touches: compiler, playbook)
- 55 `d9c25952de` Lazy properties, hexadecimal values, paged arrays, Set Value, completions, in P10 (+3,135; also touches: compiler, playbook)
- 56 `02aaf4e0cf` Place breakpoints on the lines a debugged program was built from, in P10 (+636; also touches: playbook)
- 57 `33bb125024` Soak runs and debug sessions on one worker, and let finished runtimes go, in P9 (+902; also touches: compiler, playbook)
- 58 `65038e03d1` Check Run to Cursor in both editors, in P12 (+223; also touches: server)
- 59 `3acabe6d19` Show library frames in their bundled source, every fiber, and modules, in P10 (+1,266; also touches: compiler, playbook)
- 60 `bdf561781f` Step into a chosen call of the stopped line, in P10 (+704; also touches: compiler, playbook)
- 61 `5458441cf9` Stop where a method of a name is entered, in P10 (+654; also touches: compiler, playbook)
- 62 `934560e4c4` Restart a stopped frame, which its caller then calls again, in P10 (+478; also touches: compiler, playbook)
- 63 `1c95d8e257` Stop once a watched field of an object has changed, in P10 (+849; also touches: compiler, playbook)
- 64 `0fd557c9a6` Check Reset Frame and function breakpoints in IntelliJ, for LSP4IJ's fixes, in P12 (+302; also touches: server)
- 65 `b706dee43a` Answer inline values with the stopped method's variables, in P10 (+459; also touches: playbook)
- 73 `872c578032` Inline every use of a private member and remove it, in P6 (+496; also touches: intellij, playbook, vscode)
- 79 `b1f262fe5b` Attach the debugger to a program run with --debug, in P10 (+3,104; also touches: compiler, playbook)
- 93 `52399b871a` Let the playbooks' diagnostics waits accept only a report for the current text, in P12 (+304; also touches: intellij, vscode)
- 96 `890363ebdd` Debug Gradle-mode runs in VS Code and IntelliJ, in P10 (+1,279; also touches: playbook)
- 101 `4ac2a8febc` Continue, step or pause one fiber while the others stay stopped, in P10 (+751; also touches: compiler)
- 104 `619d346059` Debug a command-line run: xtc run runs the program, which connects, in P10 (+553; also touches: playbook)
- 105 `b1672bb11f` Move the debugger agent into javatools, with the protocol as records, in P10 (+1,525; also touches: compiler, playbook)
- 108 `b94851c0aa` Run and debug a module's xunit tests from the editors, embedded, in P9 (+1,493; also touches: dap, playbook)
- 110 `082c1cc156` Run and debug Ecstasy tests from IntelliJ, in its test console, in P9 (+1,049; also touches: playbook)
- 111 `e1c94b30db` Run and debug tests in Gradle and command-line mode, from both editors, in P9 (+636; also touches: dap, playbook)
- 112 `c2d13c4128` Report tests as xunit's own JSON events, which the language server reads once, in P9 (+891; also touches: dap, playbook)
- 148 `d9c1ba5f62` Let tests wait for a hang only, not for a fast machine, in P12 (+1,748; also touches: compiler, dap, intellij, runtime, server)
- 150 `03d9eb82ee` Record a tour of the IntelliJ plugin on a card game, checking what it shows, in P12 (+4,329; also touches: intellij)
- 154 `0527ad513d` Remove unused imports with Organize imports, run from IntelliJ's Optimize Imports, in P7 (+518; also touches: playbook, server)
- 161 `a3c924428b` Complete names and show a call's signature where they are typed at a line's end, in P3 (+229; also touches: server)
- 164 `57e964f9ea` Name a server's log session by the server alone, and tell a live one by its lock, in P4 (+264; also touches: intellij)
- 166 `f4fc7ebd65` Make SessionDebuggerTest independent of how its threads are scheduled, in P10 (+221; also touches: compiler)
- 171 `5c21c16ed6` Prove only the code actions a request asks for, and share a revision's proofs, in P6 (+726; also touches: intellij)
- 174 `d48522e5f1` Let a debugger condition name an enum value by its enumeration, in P10 (+242; also touches: compiler)
- 178 `1252138fdb` Let xtc test, run and build take a project's test module with its modules, in P9 (+296; also touches: compiler)
- 191 `cd0f747923` Get a closed file's errors to IntelliJ from the server's workspace report, in P7 (+910; also touches: playbook, vscode)
- 194 `38d0b89aad` Find a test's hang by the CPU it stops using, not by an hour on the clock, in P12 (+2,369; also touches: compiler, dap, intellij, runtime, server)
- 203 `3b773e9b20` Wait for LSP4IJ's automatic code action answers only a budget, in P6 (+381; also touches: intellij)
- 229 `b7323233ba` Check the plugin's features through the IntelliJ tour, and detect its hangs from the IDE's state, in P12 (+4,913; also touches: intellij)
- 230 `d0072c09b6` Compose the tours' video from their recorded clips, each step from a run where it passed, in P12 (+298; also touches: intellij)
- 240 `09ee1ea3af` Fail the playbooks' diagnostics waits once their reports are final, in P12 (+262; also touches: vscode)
- 241 `36c04dcdd8` Add playbook cases X342-X349 for xunit tests, in both editors, in P12 (+875; also touches: vscode)
- 243 `41ca260438` Record a tour of the VS Code extension that checks what it shows, in P12 (+5,393; also touches: vscode)
- 274 `f229680f14` Navigate the XDK's library sources: definitions from their names, frames at their methods, in P11 (+302; also touches: dap)
- 278 `cad80ca702` Compile an opened XDK source with its whole library, for navigation in all of it, in P11 (+467; also touches: intellij, vscode)
- 309 `d87cabe7e8` Drive IntelliJ 2026.3 from the playbook, while the plugin still builds against 2026.2.3, in P12 (+342; also touches: intellij)
- 319 `a385e8aac6` Wait in the VS Code playbook until the server has heard of a case's changes on disk, in P12 (+243; also touches: server)
- 388 `82306b140e` Show Got It tooltips in IntelliJ when the server starts with Tree-sitter and when it stops unexpectedly, in P7 (+218; also touches: playbook)

76 commits of 200 added lines or more; smaller mixed commits divide the same way.
- 400 `f19666be86` Show an Ecstasy hover that takes LSP4IJ 0.30.1 longer than 500 ms in Quick Documentation (UP82), in P7 (+272; also touches: playbook)
- 409 `af83307da3` Run a module's Gradle tasks in its own project in VS Code, which reaches a composite's included builds (#774), in P9 (+114; also touches: playbook)
- 414 `94bde0c5c1` Add an editor setting for whether the workspace's own modules replace bundled XDK libraries, in P9 (+55; also touches: playbook)
- 420 `530cac78cd` Choose how the language server's JVM uses memory: the JVM's default or a set maximum, or adaptive, in P7 (+141; also touches: playbook, server, vscode)
- 421 `42e39c2beb` Keep a replaced library to the workspace folder that replaces it, so a window's other projects build embedded, in P9 (+220; also touches: playbook)
- 422 `bc2cca4f6a` Show the embedded compiler as not available where the project's own modules replace bundled libraries, in P9 (+133; also touches: playbook)
- 423 `470a951d2e` Add a user guide for the Ecstasy language tooling, with screenshots from both editor tours, in P13 (+754; also touches: intellij, vscode)
- 424 `897182aa8a` Put every Ecstasy settings page of the IntelliJ plugin under Languages & Frameworks \| Ecstasy, in P7 (+277; also touches: playbook, server)
- 425 `4197d32d1a` Make the user guide's screenshots from tagged tour steps, rebuilt by guide.py from any tour run, in P13 (+193; also touches: intellij, playbook)
- 426 `3a852276ba` Fit IntelliJ's Language Service and Server Runtime pages to the Settings dialog, and show both in the user guide, in P7 (+73; also touches: playbook)
- 427 `587bb6d8ec` Rerun the failed tests of Run 'All Ecstasy Tests' in IntelliJ, each module's in turn with only its own, in P9 (+447; also touches: playbook)
- 428 `7c0da864e1` Show IntelliJ and VS Code side by side in the user guide wherever both tours show the feature, in P13 (+251; also touches: playbook)
- 429 `a91cbe2970` Move the user guide into lang/doc/user-guide, with its screenshots in images, in P13 (+996; also touches: intellij, playbook, vscode)
- 430 `74ceb47ec0` Let a debug launch or attach set how long evaluations and lazy values may run, in P10 (+716; also touches: playbook)
- 431 `f3200bcc5a` Say that gradle.properties leaves the lang build flags off, and pass them in the playbook container's gradle mode, in P12 (+5; also touches: build, intellij)
- 432 `a56de7238c` Rerun the failed tests of Run 'All Ecstasy Tests' in Gradle mode, each module's in its own project's testXtc, in P9 (+485; also touches: playbook)
- 434 `3754bda022` Give testing its own chapter in the user guide: write, find, run, read, rerun, debug, build modes, troubleshooting, in P13 (+125; also touches: playbook)
- 435 `fe4e3ca595` Say, when a rename or safe delete changes a public declaration, that modules outside the workspace are not changed, in P6 (+589; also touches: intellij, playbook, vscode)
- 440 `282b129206` Bind a local or parameter used for its formal type, as in t1.DataType, to its declaration, in P5 (+110; also touches: javatools)
- 442 `5e4228efdb` Bind the names of a method's multiple return values to the values they declare, in P5 (+65; also touches: javatools)
- 443 `a8c5c5b867` Bind this in a lazy property's calc() and super in a method reference to what they name, in P5 (+147; also touches: javatools)
- 444 `05a87c4ac2` Say, when a file move or rename or a plain rename changes a public declaration, that modules outside the workspace are not changed, in P6 (+275; also touches: playbook)
- 453 `500b0422ae` Keep the initializer facts of a property declared in a loop's body, such as a static local, in P5 (+47; also touches: javatools)
- 458 `54dd725d99` Report constructor arguments and default values that no constructor uses, in P1 (+129; also touches: xdk)
- 460 `d0e92f5ca6` Digest the API of each declaration of a module apart (DeclarationDigests), in P11 (+622; also touches: javatools)
- 462 `59faa96770` Keep diagnostics working when a restart opens another server's library copy again, in P11 (+294; also touches: playbook)
- 464 `df15fbb7db` Run embedded programs with their Gradle project's xtcRun and xtcTest settings, and say so in both editors, in P9 (+1,453; also touches: playbook)
- 467 `02c5b82a75` Link DeclarationDigests' Javadoc to XvmStructure.registerConstants, which javadoc could not find as its own, in P11 (+1; also touches: javatools)
- 469 `93af31a3a1` Split the user guide into a landing page, one page per chapter, and features and shortcuts pages, in P13 (+1,264; also touches: intellij)
- 470 `a4b95d1439` Keep each language server's whole trace in playbook runs, with what each diagnostic pull answered, in P12 (+141; also touches: intellij, server)
- 490 `d6cb564783` Compress the playbook runs' traces once a run ends, and keep whole traces only for failures and the newest passing run, in P12 (+367; also touches: build, intellij, vscode)
- 499 `2b1d42e141` Allow contribution arguments and shorthand defaults that match the explicit constructor, in P1 (+400; also touches: xdk)
- 509 `104b151e8c` Keep the cause of a refused settings change, undo or range format, which detekt found swallowed, in P13 (+17; also touches: intellij, server)
- 510 `3f8705e57f` Fix detekt's small findings in the language server: an unused parameter, an empty flush, shadowed its, range loops, in P13 (+16; also touches: server)
- 511 `a773d3989d` Narrow two of the 55 catch-alls that detekt found in lang's main code, and keep the rest, which are deliberate, in P13 (+2; also touches: server)
- 512 `e95e34d7a5` Share the IntelliJ plugin's duplicated action and Enter-repair code: XtcProjectAction, blockSplit and repair, in P13 (+60; also touches: intellij)
- 513 `5a4bcda780` Share the language server's location requests and edit conversion, and say the semantic tokens setting once, in P13 (+32; also touches: server)
- 514 `e6304d10fd` Share the tree-sitter code's duplicated helpers: shorthand properties, typed declarations, a template's end, in P13 (+40; also touches: server)
- 515 `a9e7a8c61f` Share the compiler adapter's duplicated refactoring code: a source's plan and edit, a removal, a module's alias, in P13 (+68; also touches: server)
- 517 `0fd0b24251` Build the extension's invalid-settings message once, and offer a Gradle build's Test and Clean tasks once for either build mode, in P13 (+7; also touches: vscode)
- 518 `ae019e859d` Share the language server's cancellation-owning future and its formatter's parenthesis search, in P13 (+23; also touches: server)
- 522 `703e8a80a4` Run as many playbook containers at once as the engine's memory holds, each slot with its own lock and work volume, in P12 (+57; also touches: intellij)
- 523 `c07daf4c30` Give each playbook container slot its own Gradle and Maven volumes, which two containers can't share, in P12 (+14; also touches: intellij)
- 526 `d778893957` Fit playbook container runs to a smaller machine: a run's memory at most the machine's, and slots by CPUs too, in P12 (+23; also touches: intellij)
- 530 `8b05f4707b` Find the plugin's Call Hierarchy browser in playbook case X39, which UP88's workaround renamed, in P7 (+10; also touches: playbook)
- 532 `d9d6e73565` Slow the tour videos down for a viewer to follow: clips at a third of their speed, longer holds and reading times, in P12 (+15; also touches: intellij)
- 533 `bb23451d74` Add lang/protocol, the module the IntelliJ plugin and the servers share, with xunit's TestEvent, in P4 (+285; also touches: dap, intellij)
- 534 `86fa3a911c` Move the xtc/ extension's interfaces and types into lang/protocol, as the server puts them on the wire, in P4 (+1,129; also touches: dap, intellij, playbook)
- 535 `3f4431c62f` Share the xtc.* keys and a build's summary text through lang/protocol, in P4 (+188; also touches: intellij, playbook)
- 536 `e4e1e94424` Share the compiler's library settings through lang/protocol: their shape and how a path names a file, in P4 (+224; also touches: intellij)
- 543 `b87cfb22d3` Launch XtcDebugServerTest's session through shared helpers instead of repeating the steps, in P12 (+52; also touches: dap)
- 545 `0a4208e091` Share the plugin unit tests' disk files, connection, waits and opens through LightEditor, in P12 (+125; also touches: intellij)
- 546 `6a7883dd2a` Start the lsp-server run tests' debug sessions through one fixture instead of copying the setup, in P12 (+201; also touches: server)
- 547 `2a99bbd1a6` Share the lsp-server adapter tests' source writer and text edit application, in P12 (+190; also touches: server)
- 548 `be67555e29` Share the embedding's incomplete analysis in the header tests, and merge their identical cases, in P12 (+137; also touches: server)
- 549 `cec1ee63a7` Shorten the code action tests with the shared edits and per-class helpers, in P12 (+81; also touches: server)
- 550 `f3acbcf219` Share an adapter with a module compile hook among the tests that count or hold compiles, in P12 (+84; also touches: server)
- 551 `c3e4d03a64` Share the rename tests' App.x workspace, rename-at-offset and library/consumer fixtures, in P12 (+121; also touches: server)
- 552 `be55d8a64d` Merge FormattingConfigRoundTripTest's mock clients and server setup, in P12 (+48; also touches: server)
- 553 `19a152c649` Apply the missing member, extraction and initializer tests' edits with the shared apply, in P12 (+7; also touches: server)
- 554 `4feea48e1c` Check XdkMemberUseTrackerTest's renames of foo through one helper, in P12 (+36; also touches: server)
- 555 `24b7cc524b` Share the marker comment position of the navigation, lookup and occurrence tests, in P12 (+77; also touches: server)
- 556 `e84784d85c` Fix the ten detekt findings the test deduplication brought: a named analysis, two commented overrides, TestConsole's file, in P12 (+91; also touches: server)
- 557 `e35a96cc07` Let the IntelliJ plugin's Compiler settings page open when the library settings hold a key it doesn't know, in P4 (+31; also touches: intellij)
- 565 `1fc3118ab5` Refill doc and block comment paragraphs that run past the margin, with a wrapComments formatting setting (K7), in P5 (+677; also touches: intellij, vscode)
- 566 `25382bff2d` Say, when a rename leaves string literals and comments that spell the old name, how many and where, in P6 (+232; also touches: playbook)
- 567 `e9bedfde2d` Give each playbook container slot its own /out, so that one checkout's runs in two slots keep each other's recording, in P12 (+10; also touches: intellij)
- 568 `045882719b` Terminate the extension's tasks also when the terminate comes before VS Code has started them, in P9 (+91; also touches: playbook)
- 572 `b1d7967cf7` Build the playbook container's XDK first when the slot's build is of other sources than the checkout's, in P12 (+85; also touches: build, intellij)
- 573 `86d22c6ca5` Let playbook container runs take the first free slot, in the order they asked, instead of their checkout's slot, in P12 (+123; also touches: intellij)
- 588 `0bb1e5315f` Find the XDK's declarations in Go to Symbol in Workspace, after the workspace's own, so that X356 passes in both editors, in P11 (+263; also touches: playbook)
- 590 `0b0cf9079a` Press Ctrl+Alt+X, B and Ctrl+Alt+X, R as keys in both editor tours, and check what each does, in P12 (+79; also touches: build)
- 600 `c20e7ff900` Remove the Gradle caches and wrappers of other Gradle versions from a container slot before its run, in P12 (+16; also touches: intellij)
- 602 `b0dac7848e` Make lang's three copies of Awaiting.kt one test fixture, org.xvm.testing's, in a new project, lang/test-support, in P12 (+252; also touches: build, dap, intellij, server)
- 603 `5bc0f8c276` Say in VS Code why a rename is refused, as IntelliJ's plugin does, instead of VS Code's "No result.", in P6 (+101; also touches: playbook, vscode)
- 609 `714a1603ad` Copy back only the VS Code runs that a container made, not every run its slot's work volume keeps, in P12 (+27; also touches: intellij)
- 610 `4ee3914dd1` Answer a rename that can't be proven, or that a change overtook, for what it is, and let a cancel reach a plain rename's proof, in P6 (+584; also touches: intellij, playbook, vscode)
- 612 `041448b8c7` Show nothing in IntelliJ for a rename that the user cancels, not "Rename failed: null", in P6 (+33; also touches: intellij)
- 613 `1f91051810` Ask the server again for a move's edits when a document's release cancelled or overtook its proof, not move without them, in P8 (+74; also touches: playbook)
- 618 `c4d03913bc` Run the server's suites before a full VS Code playbook run only when asked, and print the icon task's files only on request, in P12 (+19; also touches: vscode)
- 619 `8a6b20bfde` Drop the IntelliJ plugin's own save of the closed documents a rename changes, which LSP4IJ 0.30.1 does (UP21), in P7 (+37; also touches: playbook)
- 620 `56d9aa5c77` Give the playbook container a session bus and a stand-in system bus, so VS Code's Chromium stops logging D-Bus errors, in P12 (+14; also touches: intellij)
- 624 `1e4e603f9c` Run the IntelliJ playbook's harness tests in a category of their own, first in every playbook and tour run, in P12 (+30; also touches: intellij)
- 630 `a03d65a6ea` Let a rename or a move in VS Code outlast the release of a document whose text its file has, as the server's proof does, in P6 (+48; also touches: playbook, vscode)
- 632 `ca8ed2a129` Give the editor the keyboard in VS Code's playbook again until it takes, and wait for the workbench's widgets while it works, not for fixed seconds, in P12 (+318; also touches: vscode)
- 634 `1dbcb88ebf` Report a VS Code playbook case that fails with a known host bug's exact symptom as a known host failure, apart, and leave the run green, in P12 (+155; also touches: build)
- 635 `7a1bd06e53` Run VS Code's playbook and tour harness tests in a group of their own, first in every playbook and tour run, not in the extension suite, in P12 (+167; also touches: vscode)
- 638 `628dac3f28` Read .editorconfig files in IntelliJ only while IntelliJ applies them itself, as its EditorConfig switch says, in P5 (+142; also touches: intellij)
- 640 `dc19f941e6` Apply a file's end_of_line from .editorconfig in VS Code's Format Document, which no formatting edit can do, in P5 (+93; also touches: build, playbook, vscode)
- 641 `e8f7684c20` Keep the lines between IntelliJ's formatter markers as they are, and read the wiki's continuation_indent_size too, in P5 (+421; also touches: intellij, vscode)
- 642 `fc547689d2` Pad the aligned Markdown tables under lang/ so their columns line up again, in P13 (+101; also touches: vscode)
- 645 `a17655edd8` Refuse embedded builds and runs of a project on another XDK, and tell the editors which folders build with Gradle and why, in P9 (+663; also touches: build)
- 646 `c0301a63b8` Build a folder on another XDK with Gradle in both editors, and say which XDK it builds with, in P9 (+315; also touches: playbook)
- 650 `e469e90b72` Answer a file move that can't be proven, or that a change overtook, for what it is, as a rename answers, and show its reason in both editors, in P6 (+394; also touches: build, intellij, playbook, vscode)
- 651 `ebc8d449cf` Move the negative constructor argument tests to the XDK's compiler-errors suite, in P1 (+105; also touches: xdk)
- 654 `8affcfbaef` Run a module's Gradle tasks in its own folder's Gradle build in a VS Code window of several folders, in P9 (+119; also touches: playbook)
- 655 `6c60206fe1` Add X361–X366 to the VS Code playbook, in P12 (+391; also touches: vscode)
- 657 `bd4fcf8eb7` Run an included build's Gradle tasks in VS Code from the build that includes it, as its imported model says, in P9 (+274; also touches: playbook)
- 658 `1fd8b22843` Ask which folder's build runs Run Module's module when no folder holds it, in a VS Code window of several folders, in P9 (+68; also touches: playbook)
- 659 `0a33e5a752` Give VS Code's notice that a folder builds with Gradle once a session for each folder while it is in the window, in P9 (+80; also touches: playbook)
- 661 `3570449ffd` Give an Ecstasy file .editorconfig's end_of_line at IntelliJ's Reformat Code, and check X363's unchanged formats through it, in P5 (+165; also touches: intellij, playbook)
- 669 `0e92f88452` Keep a rename's proof current through a document opened with its file's text or deleted before the request, in P6 (+217; also touches: intellij)
- 670 `bef10356ca` Refuse a rename whose edit reaches a document with unsaved changes that the server never read, saved since or not, in P6 (+72; also touches: intellij)
- 674 `180b8d04c2` Write the narration of the IntelliJ and VS Code tours, a paragraph per section and step, in P12 (+1,137; also touches: intellij)
- 675 `8df9ba8614` Narrate editor tours with local voices and synchronized subtitles, in P12 (+628; also touches: intellij)
- 676 `bf4ca9a1e1` Count xtc/endOfLine among the server's xtc messages in the plugin's protocol endpoints test, in P5 (+1; also touches: intellij)
- 677 `573b7d036a` Prove each edit of a rename or a move against the text the server computed it from, by its hash, in P6 (+683; also touches: build, intellij, playbook, vscode)
- 684 `cbbb9b8769` Name the commit and branch of each XDK in the reason that a project on another XDK builds with Gradle, in P9 (+205; also touches: playbook)
- 687 `f45a7c2a8b` Test the line separator that XtcFormattingService gives a file on its synchronous path, on save and headless, in P5 (+164; also touches: intellij)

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

**Builds on** master. **Commits:** 17 now, about 4 after squashing. **Added lines:** 3,198 main, 3,352 tests.

| Join into | Commits | Why |
|---|---|---|
| Keep, cache and report module repository read failures | 1 `7e4a4bd812` Preserve module repository read failures without blocking usable candidates<br>9 `64c4095e72` Report repository read attempts without inferring dependency failures<br>11 `8898d093fc` Keep unchanged repository read failures cached until file metadata changes | Three steps of one change to ModuleRepository's failure handling: preserve the failures, report the attempts without inferring dependency failures, keep them cached until file metadata changes. |
| Require explicit error listeners, separate reporting from abort policy | 2 `9decdef5f3` Separate diagnostic reporting from listener abort policy<br>3 `f2bd0f3b06` Require explicit compiler listeners and reasons for silence<br>4 `9beb11e779` Scope parser diagnostics and restore validation listeners on every exit<br>19 `37e215dac1` Route repository and runtime reports through error listeners<br>41 `72a1f61691` Stop the lexer at a source's end and keep diagnostics that only look like duplicates<br>465 `c03495b470` Drop TypeConstant's import of Silence.PROBE, whose only use went with getJitICType()<br>466 `e478ebe639` Say silent(PROBE) at each newable check of #803's JIT code, and drop the helper that chose a listener for them | One contract change (ErrorListener) made over five commits: separate reporting from abort, require listeners and reasons for silence, scope parser diagnostics, route repository and runtime reports, and the lexer fix that the new duplicate check exposed. |
| Regression tests for diagnostics, embedding, cancellation and duplicate types | 384 `db8d33f708` Add errs' regression tests for compiler diagnostics, embedding, cancellation and duplicate types<br>386 `6a5204690e` Check duplicate source types through the command line, and implicitly abstract classes, in manualTests | Tests of the behaviour above, added later from errs; put them with the change they test. The embedding and cancellation test classes of 384 belong to P2 instead: split 384 by test class. |
| Unused constructor arguments and defaults (open PR #802) | 458 `54dd725d99` Report constructor arguments and default values that no constructor uses<br>499 `2b1d42e141` Allow contribution arguments and shorthand defaults that match the explicit constructor<br>521 `0390124f18` Test that a class without constructors compiles and uses its contribution's arguments<br>644 `30cce8e3d9` Say plainly what is unused and what to do in COMPILER-188 and COMPILER-210<br>651 `ebc8d449cf` Move the negative constructor argument tests to the XDK's compiler-errors suite | already open on master as #802, with 499, 521, 644 and 652 its review rounds; they drop out of #693 when #802 merges |

## Topic P2: Compiler host API: compilation outcomes, snapshots, syntax and semantic facts

**Scope.** javatools api and compiler: compilation outcomes, snapshots, cancellation and cached diagnostics for hosts; compilation-owned syntax and resolved semantic facts; doc comments kept on structures.

**Builds on** P1. **Commits:** 8 now, about 4 after squashing. **Added lines:** 5,832 main, 3,116 tests.

| Join into | Commits | Why |
|---|---|---|
| A spare key per thread in the hasher map | 196 `244428f018` Give each thread its own spare key for a hasher map's lookups | A thread-safety fix that concurrent compiler hosts need; keep as its own commit. |
| Expose host compilation outcomes, snapshots, cancellation and cached diagnostics | 5 `8da93be47c` Expose host compilation outcomes, snapshots, cancellation and cached diagnostics<br>160 `7de1705191` Report every class's errors from an embedded compile, not only the first's | 160 completes 5: an embedded compile reports every class's errors, not only the first's. |
| Expose compilation-owned syntax and resolved semantic facts | 6 `eab4b6c312` Expose compilation-owned syntax and resolved semantic facts<br>10 `bbc64b2dbb` Clarify tooling contracts and isolate partial AST helpers<br>12 `b4c779d3ca` Verify compiler output without binary AST dependencies<br>115 `e50b4e470d` Keep the doc comments of properties and methods on their structures | The facts API (6), its contracts and partial-AST helpers (10), the output check without binary AST dependencies (12) and the doc comments kept on structures for hover (115) are one API surface. |
| Document compiler support for the language server | 15 `8b715e55be` Document compiler support for the language server | Keep as the PR's documentation commit, or fold into the group above. |

## Topic P3: Compiler analysis of incomplete source: recovery, cursor fitting, declarations

**Scope.** javatools compiler: recovery, cursor fitting and declaration analysis for editors, with the completion fixes at a line's end and the AST cleanup.

**Builds on** P2. **Commits:** 6 now, about 2 after squashing. **Added lines:** 5,708 main, 2,022 tests.

| Join into | Commits | Why |
|---|---|---|
| Expose recovery, cursor fitting and declaration analysis to compiler hosts | 7 `d77375d746` Expose recovery, cursor fitting and declaration analysis to compiler hosts<br>131 `abb73ead24` Complete a member access typed at the end of a line<br>144 `ec827498bb` Complete a member with the cursor right after its dot<br>161 `a3c924428b` Complete names and show a call's signature where they are typed at a line's end<br>385 `52f5b3c474` Ask testFit's TypeInfo of a conversion as a probe, not with the runtime's silent form | 131, 144 and 161 fix the same cursor-fitting cases (a member access or a name typed at a line's end, the cursor right after a dot) that 7 introduced; 385 makes testFit's probe silent, also 7's code. |
| Group source bindings and clean up the compiler AST | 18 `61fadd0dce` Group source bindings, clean up the compiler AST and share duplicated code | Mixed commit: keep its compiler part here; its language server and IntelliJ parts go with P4 and P7. |

## Topic P4: Language server core: protocol, document sync, compile pipeline, discovery, diagnostics

**Scope.** lsp-server: the server and its text document service, document synchronization, the compiler adapter's compile queue, workspace discovery and build model, diagnostics (push and workspace pull), server status, the Tree-sitter and mock adapters, and the test tiers. Commit 8's server/, util/, index/, lexer/, treesitter/, mock/ and the adapter core (XdkAdapter, XdkSources, XdkSourceModule, XdkWorkspaceDiscovery, XdkBuildModel, XdkDependency, CompilerDispatch, CompilerQueueTrace, XdkAst, XdkLexical) with their tests. Large: review it as P4a (the server, its protocol and document synchronization, Tree-sitter and the mock adapter: commit 8's server/ and the groups on documents, status and tests) and P4b (the compiler adapter's core: compiling, discovery, diagnostics and workspace pulls).

**Builds on** P3. **Commits:** 62 now, about 16 after squashing. **Added lines:** 21,554 main, 30,768 tests.

| Join into | Commits | Why |
|---|---|---|
| Server tests that check what they claim, not how long they wait | 81 `9c0674dad1` Let XdkLanguageServerTest's pending analyses publish before finish() returns<br>82 `aa13fa80ad` Drop the sleeps FormattingConfigRoundTripTest takes before reading a stored reply<br>83 `eec7877b71` Let two run tests check what they claim instead of how long they wait<br>301 `30c49c9fdc` Make the retention test's cancellations and the library content test's refresh check independent of timing<br>559 `41e01211a1` Read XdkPullDiagnosticsTest's traced answers in the order their queries came, not the order their ends were written | Four fixes of timing in existing tests: fold each into the test it fixes. |
| Integrate compiler-backed language support (split by package, see below) | 8 `7416e86397` Integrate compiler-backed language support with IntelliJ and VS Code<br>36 `dd980cc361` Remove the document-color prototype<br>266 `026bb7a1dd` Remove the unused xtc/runnableTargets request<br>387 `8257cedae1` Remove monikers from the language server, as neither editor uses them | Commit 8 is 109,353 added lines and cannot be reviewed as one commit. Split it by package across P4-P8 and P12 (see "Splitting commit 8"). 36 deletes the document-color prototype (1,227 of 8's lines), 387 the monikers (884 lines) and 266 the unused xtc/runnableTargets request: leave that code out of the split instead of adding and removing it. |
| Keep documents current and the server responsive | 23 `81ae9c0a9d` Keep documents current and the server responsive, and name its own diagnostics<br>28 `6836afe32f` Judge file events against a running analysis and apply them in order<br>92 `ab43757b97` Analyze again an open document whose analysis was retired without a replacement<br>184 `1018251a71` Answer requests that a restarted client sends while it opens its files again<br>537 `4cbe35c205` Answer xtc/tests when a document's close retires the compile it waits for (X342)<br>538 `1c83935de9` Keep listed code actions resolvable across a close that leaves a document's text as on disk<br>587 `615759620f` Answer Find References again when documents only opened or closed while it ran, not with the cancellation that showed X251 none<br>628 `5941603fb7` End no workspace request when the editor releases a document outside the graph, or closes one the server does not have open<br>629 `aee87e34e9` Pull a workspace document's diagnostics without waiting for a library source's compile, which Go to Definition starts<br>631 `8cb02563d9` End no workspace request when VS Code releases a library's source that Go to Definition opened<br>648 `3760485635` Keep workspace requests and analyses through the close or open of a graph member with its file's text<br>649 `8d84d30a6c` Answer a request whose work the server retired for a change with ContentModified, and a document's diagnostic pull with a cancellation<br>663 `abd722743e` Let the queries on a module's compile go on when a member's open with its file's text replaces that compile<br>664 `9bdcc6eb06` Keep a document's own requests through its release or its open with its file's text, and say in ContentModified what overtook a request<br>665 `674f10dd23` Let a request share a pending graph query that asks what it asks of the same inputs, instead of taking its place<br>666 `295fcec965` Test that a shared graph query ends only with its last request, and end a closed file's query that no analysis answers<br>673 `451fb64208` Test that a watcher's creation and deletion of a closed member come and go in the workspace's pull, in and out of the graph<br>678 `36c9b481d3` Recheck the sources of open modules outside the graph at each workspace pull, for a change that no watcher reported | One concern, document currency and analysis scheduling: keep documents current (23), judge file events against a running analysis (28), re-analyze a retired document (92), answer a restarted client while it reopens its files (184). |
| Workspace diagnostic pulls | 201 `598786a091` Answer an idle client's workspace pull of an unchanged graph without a job<br>210 `281cd23806` List a closed test module's tests from the workspace pull's compile<br>237 `da676165ee` Clear a deleted file's diagnostics in the next workspace pull<br>248 `c4c0140283` Clear a removed file's report once in workspace pulls that name its result ID<br>289 `1af43379d8` Make a test added to an open test module a new report of its own diagnostic pull | The workspace pull's behaviour, fixed case by case: an unchanged graph without a job, a closed test module's tests, a deleted or removed file's report cleared once, a test added to an open module. |
| Report what the server is still doing | 208 `99769b71ea` Say which requests the language server is still answering, and which diagnostics it has still to report<br>226 `f98e0962f1` Answer xtc/busy with the server's open requests and its compiler's jobs<br>298 `a53effb270` Report the server's heap after collections and its compile queue's waits in xtc/languageServiceStatus | xtc/busy, the open requests and diagnostics still to report, the heap and compile queue in xtc/languageServiceStatus: one status feature built in three steps. |
| Isolate the LSP test workers and split them into tiers | 13 `bba2e970d9` Isolate parallel LSP test workers and keep CI and lint checks clean<br>138 `5cbb0cccf7` Split the LSP tests into a fast default tier and complete runs<br>143 `33e7f541bf` Let the compiler-consumer gate accept the default tier's later cases | Test infrastructure of the server: parallel workers, the fast default tier and the CI gate that accepts it. |
| Style and concurrency fixes of the new classes | 35 `78eb7b0ab1` Declare fields first and use plain names in the new classes<br>95 `ed760347a4` Spell XtcTextDocumentService's analyze and analyzeOne the American way<br>109 `4bc6b7377c` Compile a closure as a fold, without mutable accumulators<br>137 `8609525aba` Name the properties that hold behavior or mutable state in camel case<br>44 `801398e567` Synchronize the semantic token history that concurrent queries share<br>163 `5687504465` Copy a concurrent map's entries without failing when one goes meanwhile | Fold each into the commit that introduced the code it fixes (mostly commit 8): fields first and plain names, American spelling, a closure as a fold, camel case, and two concurrency fixes. |
| Keep the build's jars whole and fail on compiler warnings | 42 `d1a74db635` Keep the build's jars whole and its test runs focused<br>97 `ae300e3928` Fail the lang build on compiler warnings, and fix the ten it had | Build hygiene of the lang build. |
| Time and heap logs of the server's work | 418 `462d4f3fec` Log each project query's and each compile's time and heap<br>419 `65cbd5f2d0` Log what the server did in each minute in which it worked, and over its session | the server's own logs of what each compile, query and minute of work cost |
| Trace less: one end per request, answers only when changed, one start and end per discovery | 491 `31d2e40900` Trace a request and its query as a start and one end that carries the phases' times, in place of an event per phase<br>492 `481dc3134b` Trace a pull's answer at DEBUG only when it differs from the document's previous one, and name related reports by count<br>493 `8f0635ebc0` Trace a source discovery as a start and one end with its parses' count and times, and each parse only at DEBUG | the INFO trace keeps a start and one end with the phases' times; DEBUG keeps the phases and writes a pull's answer only when it differs |
| One xtc/ protocol, shared by the plugin and the servers: lang/protocol | 533 `bb23451d74` Add lang/protocol, the module the IntelliJ plugin and the servers share, with xunit's TestEvent<br>534 `86fa3a911c` Move the xtc/ extension's interfaces and types into lang/protocol, as the server puts them on the wire<br>535 `3f4431c62f` Share the xtc.* keys and a build's summary text through lang/protocol<br>536 `e4e1e94424` Share the compiler's library settings through lang/protocol: their shape and how a path names a file<br>557 `e35a96cc07` Let the IntelliJ plugin's Compiler settings page open when the library settings hold a key it doesn't know | the plugin and the servers each kept their own copy of the xtc/ extension's interfaces and wire types, TestEvent, the xtc.* keys, a build's summary text and the library settings, and the copies had drifted; lang/protocol is the one copy (compileOnly on LSP4J and Gson), which the plugin ships as its own jar; 560 lets the plugin's Compiler page open when the library settings hold a key it doesn't know |

Kept as they are:

- 24 `7b35f2f0f2` Stop advertising features that do not work, and warn when Tree-sitter falls back to the Mock adapter
- 164 `57e964f9ea` Name a server's log session by the server alone, and tell a live one by its lock
- 172 `cd506a2a62` Keep the execution trace's events out of stderr and server.log
- 173 `9775184bfa` Let one source that discovery cannot read cost only itself
- 180 `5924c32b00` Keep a project's module, source and library order the same in every JVM
- 261 `1046516ee8` Keep prepareLibraryPlaybook's JVM to SLF4J's warnings

## Topic P5: Language server: semantic model and read-only editor features

**Scope.** lsp-server: the semantic model (SemanticModelBuilder, SemanticModel, PartialSemanticModel), cursor queries, hover, definition, references, symbols, semantic tokens, folding, inlay hints, code lens, completion, signature help, linked editing and formatting.

**Builds on** P4. **Commits:** 46 now, about 8 after squashing. **Added lines:** 7,623 main, 8,284 tests.

| Join into | Commits | Why |
|---|---|---|
| Completion: keywords, types of other modules with their import, method calls | 134 `39e8b01452` Complete with the language model's keywords and built-in types<br>162 `92cf1c6012` Complete a type of another module where a statement starts, with its import<br>185 `106f664f14` Insert a method's call when its completion is chosen | Three completion features of the same provider. |
| Hover, inlay hint and code lens presentation fixes | 132 `386f82a37d` Name a type by what it is when hovering its name<br>156 `0459de8605` Give a constructor's finally block no references lens of its own<br>157 `7c1747d53c` Name an inferred local's type in its hint as the source names it | Small presentation fixes of the read-only features: a type's hover, a constructor's finally block lens, an inferred local's hint. |
| Formatting: indentation while typing, switches, on-type formatting | 31 `52f38e7ed6` Keep indentation while typing, and lay out switches as the XDK does<br>135 `2b8da31de7` Share the formatter's empty-block skeleton and whitespace edits<br>186 `9ab1507b34` Answer on-type formatting without waiting for the change to compile<br>565 `1fc3118ab5` Refill doc and block comment paragraphs that run past the margin, with a wrapComments formatting setting (K7)<br>637 `c7665fd5d6` Format each file with the settings its .editorconfig files give, over the editor's, and describe the formatting settings in the user guide<br>638 `628dac3f28` Read .editorconfig files in IntelliJ only while IntelliJ applies them itself, as its EditorConfig switch says<br>639 `833504ac55` Trim trailing whitespace in the Tree-sitter and base formatters only as the options ask, for a whole document too<br>640 `dc19f941e6` Apply a file's end_of_line from .editorconfig in VS Code's Format Document, which no formatting edit can do<br>641 `e8f7684c20` Keep the lines between IntelliJ's formatter markers as they are, and read the wiki's continuation_indent_size too<br>643 `8136d624cb` Ask for the trim in the server test that formats a document whose only fault is its trailing whitespace<br>661 `3570449ffd` Give an Ecstasy file .editorconfig's end_of_line at IntelliJ's Reformat Code, and check X363's unchanged formats through it<br>676 `bf4ca9a1e1` Count xtc/endOfLine among the server's xtc messages in the plugin's protocol endpoints test<br>687 `f45a7c2a8b` Test the line separator that XtcFormattingService gives a file on its synchronous path, on save and headless | The formatter's typing support, its shared whitespace edits and on-type formatting without waiting for a compile. |
| Bind more names in the semantic model | 440 `282b129206` Bind a local or parameter used for its formal type, as in t1.DataType, to its declaration<br>441 `0fff088807` Make the _ placeholder no occurrence in the semantic model<br>442 `5e4228efdb` Bind the names of a method's multiple return values to the values they declare<br>443 `a8c5c5b867` Bind this in a lazy property's calc() and super in a method reference to what they name<br>452 `87c930a327` Bind a primary constructor's parameter passed in an extends or incorporates clause to the property it declares<br>453 `500b0422ae` Keep the initializer facts of a property declared in a loop's body, such as a static local<br>454 `a026997131` Bind a local or parameter used as a type, as in new Pair<String, type>(), to its declaration<br>455 `e6cd136892` Declare the names of a function type's values in the semantic model, as of its return values in a typedef<br>456 `c5470b09cf` Bind a reserved name such as this:class in a property's accessor, as in a method of the class<br>457 `d26341ab12` Bind this.Outer in a virtual child to ecstasy's Outer interface, the class its name spells | each adds a kind of binding; the compiler facts that 441, 443, 444 and 454 add go to X2 |
| The semantic model's censuses, and the bindings they found missing | 478 `f81c2e9d5a` Keep the semantic model's census of the libraries as a heavy test, which fails on an unbound occurrence<br>480 `ea9588aecb` Bind a formal type's child, as Element in CompileType.Element, to the formal type its constraint declares<br>483 `8d2dfda9f4` Count the dispatch chains that hold an unproven identity in the semantic model's census<br>484 `e83f2c2826` Bind a formal type that the compiler adds to a mixin or annotation to the contribution's, as Inner in annotation Cap into Holder<br>486 `831173a9f3` Count the bindings that no proof can place in the semantic model's census, and fail on one<br>500 `005e1801ee` Count in the semantic model's census what hover, definition, references and highlights miss at a name<br>501 `8941c120aa` Bind the parameters of a constructor with a finally block, in its body and named arguments, to their declarations<br>502 `ed2b8bbcc5` Declare a label as a symbol, which a break, a continue and its variable, as Loop in Loop.first, refer to<br>504 `09df8b9916` Count in the editor's census the references whose declaration is in no source of the workspace<br>505 `7008241abf` Compile the census's libraries as one workspace folder, as an editor that opens the repository does<br>560 `0a7176c157` Bind a named argument of another module's method, as inPlace in freeze(inPlace=True), to its parameter in that module's source<br>561 `477979b5f5` Bind a formal type that a lambda names, as To in n -> n.toIntN().as(To), to the method's or the class's formal type<br>562 `c43dc90e49` Bind a parameter of a constructor with a finally block that only lambdas in its body name to its declaration<br>563 `ce524f79f1` Place a label written with unicode escapes where it is written, in its declaration, a break and a continue | the census of the 21 libraries as a heavy test, counting dispatch chains and unplaceable bindings, and the formal children and implicit formals it found unbound; the editor's census of what hover, definition, references and highlights miss, over the repository as one workspace folder, and the parameters of a constructor with a finally block and labels it found unbound |

Kept as they are:

- 102 `aaf49911d2` Link a local's ranges when the caret is just after its name
- 235 `ed2063c186` Fold comments and runs of imports with the compiler adapter
- 347 `fd79002c65` Send no signature parameters without their metadata

## Topic P6: Language server: code actions and refactorings

**Scope.** lsp-server: quick fixes, rename (with its facts and guards), moves, extraction, inlining, safe delete and the proof compiles that check code actions. Commit 8's XdkProjectQueries, XdkRename, CompilerRenameFacts, CompilerMissingMethod, XdkMissingMethods, XdkMissingDeclarations, XdkMethodExtraction, XdkLocalExtraction, XdkTypeMoves, XdkLocalInline, XdkMemberInline, XdkMemberActions and CompilerMemberAction with their tests.

**Builds on** P5. **Commits:** 48 now, about 10 after squashing. **Added lines:** 10,276 main, 14,671 tests.

| Join into | Commits | Why |
|---|---|---|
| No code action budget (drop all three) | 203 `3b773e9b20` Wait for LSP4IJ's automatic code action answers only a budget<br>220 `29085177c3` Ask the language server for full code action answers again, not ones within a budget, in IntelliJ<br>374 `3da8eef89e` Drop the server's code action budget, which no client asks for since LSP4IJ 0.30.0 (UP74) | Net zero: 203 added a budget for automatic code action answers, 220 stopped IntelliJ asking for it and 374 removed it (it deletes 338 of 203's 381 lines). Squashed, the three leave almost nothing; check the residue and drop it if it is empty. |
| Prove code actions with incremental compiles | 171 `5c21c16ed6` Prove only the code actions a request asks for, and share a revision's proofs<br>192 `65ef75e75d` Prove a code action by compiling only the modules its edit reaches<br>193 `b789640acf` Start a revision's code action compile from the previous one's, and log its cost<br>205 `a91a76b601` Keep the compiles of the modules that depend on an edited one whose API stayed<br>246 `c4654af14e` Keep the compiles of modules that compiled when only private declarations move<br>436 `5dc68eb51b` Start a rename's proof from the revision's compile, and compile after the edit only what it reaches<br>449 `0c050e8d29` After a rename's edit, compile only the modules depending on the edited ones that it can reach | One performance feature in five steps: prove only the requested actions and share a revision's proofs, compile only the modules an edit reaches, start from the previous revision, keep dependents whose API stayed, keep modules when only private declarations move. |
| Safely delete an unused member | 76 `8da6658695` Safely delete an unused public or protected member<br>214 `9dd2a6e37d` Safely delete a member whose body has an annotation, as an injected local | 214 fixes 76 for a body with an annotation. |
| Extract statements | 168 `df429cbdd8` Extract statements that use an injected local, passing its value<br>177 `7f5509e44c` Extract statements from a selection of whole lines | 177 extends 168's extraction to a selection of whole lines. |
| Moves: rename adopted properties, widen extraction, move and rename roots | 37 `042c733530` Rename adopted properties, widen extraction, and move and rename discovered roots<br>167 `359e09e83a` Import a moved type where its new package's name is a property | 167 fixes the import of a moved type introduced with 37. |
| Rename guards and proofs | 16 `44c62fbb75` Guard code actions and renames at synthetic bodies and locked library sources<br>70 `13d8f03a77` Prove a rename past a register the semantic model cannot place<br>394 `fcf07d11d7` Refuse a plain rename that also changes the configured source modules, and say why<br>411 `55e14ea92f` Prove a rename in a workspace module that replaces a bundled library as the workspace's sources<br>415 `e9a3a1f9fa` Find a text's line breaks once per comparison in a rename's proof, not once per position<br>416 `478186d99e` Prove a rename where the facts cannot prove every binding, unless one spells a name the rename changes<br>417 `544c4b3d0c` Refuse a rename over ecstasy's sources below a 2 GB heap, and test a rename of the workspace's ecstasy<br>459 `40921501c6` Prove XdkRenameUnprovableTest's refusal on a binding that stays unprovable, CompileType.Element<br>603 `5bc0f8c276` Say in VS Code why a rename is refused, as IntelliJ's plugin does, instead of VS Code's "No result."<br>604 `120f387ad5` Answer xtc/rename's refusals with their reason, as textDocument/rename does, instead of as an internal error<br>610 `4ee3914dd1` Answer a rename that can't be proven, or that a change overtook, for what it is, and let a cancel reach a plain rename's proof<br>612 `041448b8c7` Show nothing in IntelliJ for a rename that the user cancels, not "Rename failed: null"<br>630 `a03d65a6ea` Let a rename or a move in VS Code outlast the release of a document whose text its file has, as the server's proof does<br>650 `e469e90b72` Answer a file move that can't be proven, or that a change overtook, for what it is, as a rename answers, and show its reason in both editors<br>669 `0e92f88452` Keep a rename's proof current through a document opened with its file's text or deleted before the request<br>670 `bef10356ca` Refuse a rename whose edit reaches a document with unsaved changes that the server never read, saved since or not<br>677 `573b7d036a` Prove each edit of a rename or a move against the text the server computed it from, by its hash | Guards and proofs of the same rename: synthetic bodies and locked libraries (16), a register the model cannot place (70), the refusal of a plain rename that changes the source modules (394). |
| Quick fixes: a const with toString, Create class, declared action kinds | 145 `0e3fa52c93` Offer code actions in a module that has a const with a toString<br>176 `3dfab4a43e` Offer Create class for the diagnostic of a statement that constructs it<br>211 `b6ca119914` Declare the code action kinds the language server's actions have | Small fixes and additions to the same quick-fix provider. |
| Say what a change to a public declaration reaches outside the workspace | 435 `fe4e3ca595` Say, when a rename or safe delete changes a public declaration, that modules outside the workspace are not changed<br>444 `05a87c4ac2` Say, when a file move or rename or a plain rename changes a public declaration, that modules outside the workspace are not changed<br>566 `25382bff2d` Say, when a rename leaves string literals and comments that spell the old name, how many and where | renames, safe deletes and file moves say when a public declaration changes for modules outside it |
| A client's cancellation reaches the adapter's work | 437 `a16a95d0ac` Let a client's cancellation of a rename, or of xtc/build, reach the adapter's work<br>450 `bbb3ef5fab` Ask an adapter's work to stop on every cancellation of a converted result, also once the result is done | cancelling a rename or xtc/build stops the adapter's work, also once a result is converted |
| Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | 479 `c9e869e244` Prove an anonymous class's this and construction by the span of the type it constructs<br>481 `1c7016d146` Prove a union receiver's call of a method that the runtime implements, as a const's appendTo<br>482 `5da64725b9` Prove a call on a union receiver whose legs share one route, as toString on a Point?<br>485 `f155938cdd` Prove the methods that the compiler merges over a union, as those of an annotation into Class \| Method<br>487 `42cc150cfc` Make the binding tests' must-stay-refused renames show that the proof refuses them, and for the reason they name<br>503 `6e9d831c5e` Prove the Referent that the compiler adds to a property with code or a Ref annotation by its property | an anonymous class's this and constructors by the span and the constructor they pass to, calls whose union legs share a route or a runtime body, methods merged for an annotation into a union, the Referent the compiler adds to a property by its property, and tests that the refusals that must stay are the proof's |

Kept as they are:

- 73 `872c578032` Inline every use of a private member and remove it

## Topic P7: IntelliJ plugin, built against LSP4IJ 0.30.1

**Scope.** lang/intellij-plugin main and unit tests (not the playbook): the LSP4IJ integration, settings, restart, rename and move handlers, Undo of server edits, Project Errors, the Ecstasy PSI and editing, Code Style, live templates, tips and Got It tooltips. Commit 8's intellij-plugin/src/main and src/test, written against LSP4IJ 0.30.1 from the start.

**Builds on** P6. **Commits:** 79 now, about 28 after squashing. **Added lines:** 10,551 main, 6,767 tests.

| Join into | Commits | Why |
|---|---|---|
| Send the server a file's current text when its didOpen was older (UP83) | 397 `8b4dd4c578` Send the language server a file's current text when its didOpen was older, on LSP4IJ 0.30.1 (UP83)<br>495 `42c152a3a5` Type in XtcCompletionTest's typed prefix cases once LSP4IJ has connected the file, as LSP4IJ loses an edit typed before (UP83) | A workaround that stays until a release has redhat-developer/lsp4ij#2127, unlike the ones that fold away: LSP4IJ 0.30.1 loses an edit made while it connects a file. Its TourScript part, which drops the kill step's wait (4 of the 7 lines 391 added), goes to P12 and joins 391. |
| Build against LSP4IJ 0.30.1 | 325 `ec6d44f8d0` Build against LSP4IJ 0.30.0, and format every range IntelliJ asks for<br>364 `377c440d00` Build against LSP4IJ 0.30.1, which is 0.30.0's code<br>356 `0cedd55cfe` Review the internal LSP4IJ APIs for 0.30.0<br>392 `b14abb6eb6` Name LSP4IJ 0.30.1 in the plugin's README and two test comments<br>398 `9174405ee9` Accept the lifecycle listener that OpenedTextRepair implements among the reviewed LSP4IJ internal APIs (UP83)<br>400 `f19666be86` Show an Ecstasy hover that takes LSP4IJ 0.30.1 longer than 500 ms in Quick Documentation (UP82) | Two version bumps (0.30.0, then 0.30.1, the same code), the API review and the README naming them: one commit, first in the PR, so that nothing before it is written for 0.21. |
| Fold into the commits that added each workaround | 326 `73a30e402a` Decode related diagnostic reports with LSP4IJ's adapter (UP06)<br>327 `305a1c02c3` Keep explicit null settings with LSP4IJ's adapter (UP08)<br>328 `0a2de8f14f` Let snippet completions insert as they are (UP18)<br>339 `bbcec186e8` Use LSP4IJ's own Parameter Info for Ecstasy (UP10)<br>340 `fd028459aa` Let LSP4IJ reconnect documents below a moved directory (UP19)<br>341 `2b14b90a54` Let LSP4IJ batch the editor refreshes (UP27)<br>342 `13ac983096` Let LSP4IJ watch the compiler roots outside the project (UP05)<br>343 `c2729abe56` Let LSP4IJ resolve and apply lazy code actions (UP11)<br>344 `e9d8d6bb45` Let LSP4IJ keep pull results and quick fixes (UP07)<br>346 `da431d734c` Let LSP4IJ's process provider own its start and stop (UP01)<br>348 `d7f813590a` Let LSP4IJ save the documents a rename changes without an editor (UP21)<br>359 `771ed0f876` Let LSP4IJ keep a disposed language server stopped (UP76)<br>361 `86eefe10b3` Let LSP4IJ keep the problem mark of a file that opens or closes (UP70)<br>372 `824bd2525d` Keep the stub server's stop from throwing as a plain rule, not for LSP4IJ (UP77)<br>393 `4f4c5fe04b` Let LSP4IJ 0.30.1 outdate its cached answers, without UP14's semantic-result retirement | Each removes a workaround for LSP4IJ 0.21 (UP06, UP08, UP18, UP10, UP19, UP27, UP05, UP11, UP07, UP01, UP21, UP76, UP70, UP77, UP14) that commit 8 or a later commit added. With the PR built against 0.30.1 from the start, neither the workaround nor its removal needs to be in the history. |
| Document notification order (net almost zero) | 84 `a978cfe542` Drop the change a restart's retired document synchronizer still sends<br>345 `30ed74af95` Let LSP4IJ order document notifications and check server edits (UP09, UP04) | 345 deletes 66 of 84's 70 lines: 84's workaround for a retired synchronizer goes once LSP4IJ orders document notifications (UP09). |
| Held edits before completion and signature help (net small) | 181 `87491f1a60` Send LSP4IJ's held edits before it asks for completions or a call's signature<br>363 `9f17b83813` Let LSP4IJ send the edits it holds before a request (UP73) | 363 deletes 136 of 181's 234 lines: LSP4IJ sends its held edits itself (UP73). |
| Completion item documentation on Ctrl+Q (net small) | 222 `d723c92ae0` Show a completion item's documentation on Ctrl+Q in IntelliJ, from its resolve<br>245 `dd39a7f1e5` Give a completion item's resolved documentation to Ctrl+Q through public API only, in IntelliJ<br>369 `81ba2fcba5` Let LSP4IJ document a completion item from its resolve (UP78) | 245 rewrote 222 with public API, and 369 removes most of it (75 of 245's 83 lines): LSP4IJ documents an item from its resolve (UP78). |
| Project Errors: a closed file's errors and the embedded build's | 191 `cd0f747923` Get a closed file's errors to IntelliJ from the server's workspace report<br>221 `c7c0e9bdb8` Put the embedded build's errors in the Problems window's Project Errors<br>292 `ddd227a2e8` List a closed file's errors in IntelliJ's Project Errors without a Build, and once after one<br>294 `d329db4417` Depend optionally on IntelliJ 2026.3's Problems view plugin, whose classes Project Errors needs<br>295 `f1c0a6df77` Report the embedded build's errors to the Build window as messages to their file and line<br>373 `92307e7c04` Let LSP4IJ pull the workspace's diagnostics for closed documents (UP69) | One feature built over six commits; 373 deletes 381 of 191's 910 lines once LSP4IJ pulls workspace diagnostics for closed documents (UP69). |
| Undo of a server's edits | 165 `89120b4c57` Undo a server's edit of one file without asking, as IntelliJ's quick fixes are<br>212 `b475d016f0` Ask the server for no edit of a rename that Undo makes, and report a stale refactoring without a dialog<br>213 `fbf2261c3e` Test that Undo takes a resolved code action's edit of one file back without asking<br>223 `803dcdae9d` Check that Ctrl+Z's Undo action takes a resolved code action's edit back<br>254 `3fc0975ae6` Ask before Undo takes back a rename or move that changed several files | Undo of one file's edit without asking, no edit for a rename Undo makes, its tests, and the question before Undo takes back a rename or move of several files. |
| The Ecstasy PSI and typing in an Ecstasy file | 152 `3df66d8850` Give Ecstasy files a PSI of the Ecstasy language<br>153 `346ed7823f` Close a block that Enter opens after a { in an Ecstasy file<br>155 `35a9dd2f7b` Keep an Ecstasy file's brackets and words as plain text had them<br>182 `f1845fcbeb` Indent the rest of a line that Enter moves into the block it opens | The PSI, Enter after a {, plain-text brackets and words, and the indentation Enter moves. |
| Code Style page and live templates | 139 `cca43cd48f` Give Ecstasy its Code Style settings page<br>140 `882b0dbc1f` Load the Ecstasy live templates, and offer them in Ecstasy files only | Two small editor settings additions. |
| Ctrl+Alt+X shortcuts: restart (R) and build mode (B) | 302 `b69f45dbc6` Restart the Ecstasy language server with Ctrl+Alt+X, then R<br>307 `359153f0b5` Choose the Ecstasy build mode with Ctrl+Alt+X, then B, in both editors | The same key scheme; VS Code's half (304) goes with P8. |
| Tips of the Day and Got It tooltips | 380 `74a0ef3831` Show Ecstasy tips in IntelliJ's Tip of the Day, the tips of features not yet used first<br>388 `82306b140e` Show Got It tooltips in IntelliJ when the server starts with Tree-sitter and when it stops unexpectedly | Onboarding hints of the same kind. |
| Light test fixes | 207 `5aaeb6cf3f` Keep each light test's stub server and wrappers to that test<br>209 `173ca88fd5` Tag the light tests' workarounds of two LSP4IJ gaps<br>285 `1522a57a9d` Give a document gone from the stub server's workspace report an empty report, as the real server does<br>297 `28a9c52d58` Keep the stale instrumented classes of an older build off the plugin's unit tests<br>558 `0b71f161d7` Hold ClosedFileProblemsTest's later workspace pulls until its next refresh, so that none lands after its build | Fold into the tests they fix. |
| Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | 377 `845cc4720a` Keep ClosedRefactoringDocuments for a rename that also moves its directory (UP21, X116)<br>395 `96759e510f` Say why XtcRenameHandler stays, instead of tagging it as an LSP4IJ workaround (UP04)<br>619 `8a6b20bfde` Drop the IntelliJ plugin's own save of the closed documents a rename changes, which LSP4IJ 0.30.1 does (UP21) | Two comments that explain why kept workarounds stay (UP21, UP04). |
| The language server JVM's memory setting | 420 `530cac78cd` Choose how the language server's JVM uses memory: the JVM's default or a set maximum, or adaptive | a setting in both editors with its server side; divide by path |
| Every IntelliJ settings page under one Ecstasy node | 424 `897182aa8a` Put every Ecstasy settings page of the IntelliJ plugin under Languages & Frameworks \| Ecstasy<br>426 `3a852276ba` Fit IntelliJ's Language Service and Server Runtime pages to the Settings dialog, and show both in the user guide | one Ecstasy node in IntelliJ's settings, its pages fitted to the dialog |
| Marks that LSP4IJ made before it connected a file's document (UP86) | 472 `825108f1eb` Take back an editor's marks that LSP4IJ made before it connected the file's document (UP86)<br>488 `bcce4036fe` Count an unchanged diagnostic report's items from the report it names, which closes the UP86 bridge's gap | refreshes an editor's marks once the connected document holds its own report; lsp4ij#2231 and our fix #2232 would retire it |
| Callers that a write action interrupted in the Call Hierarchy (UP88) | 506 `b5e43d82f6` Show a method's callers when a write action interrupts the Call hierarchy's wait for them (UP88)<br>520 `28b030c2fc` Wait in XtcCallHierarchyProviderTest until LSP4IJ has connected the file, before asking for the call hierarchy<br>530 `8b05f4707b` Find the plugin's Call Hierarchy browser in playbook case X39, which UP88's workaround renamed | LSP4IJ 0.30.1's call hierarchy returns no children when a write action cancels its wait for the server; the provider rethrows the cancellation so IntelliJ asks again; redhat-developer/lsp4ij#2278 would retire it |
| Installable in every JetBrains IDE: no Java dependency, Gradle optional | 527 `b2b53e1b30` Make the IntelliJ plugin installable in every JetBrains IDE: no Java dependency, and Gradle only where the IDE has it<br>531 `982a46ec83` Name the plugin's required-dependency test as master's #810 does, with the test runner among them | the plugin required the Java and Gradle plugins, which kept the Marketplace to IntelliJ IDEA, Android Studio and MPS; master's #810 dropped them where nothing used them, and here Gradle's three uses are optional (xtc-gradle.xml); 534 gives the dependency test master's name |

Kept as they are:

- 14 `f5f2512a02` Verify the LSP4IJ APIs the plugin uses, and prepare the runIde sandbox
- 17 `46796d8097` Restart editor-owned language servers from a project-scoped CLI
- 32 `a7b536d555` Read in cancellable read actions where a long read could freeze IntelliJ
- 40 `2140fd280e` Cancel IntelliJ requests whose connection ends
- 99 `3fb7a479a7` Keep the language server running while a run or debug session uses it
- 130 `23d13e4265` Give IntelliJ's missing breakpoint pass count its own LSP4IJ fix
- 136 `afadabc874` Build an embedded run's process handler in one place
- 154 `0527ad513d` Remove unused imports with Organize imports, run from IntelliJ's Optimize Imports
- 299 `f52d64fab4` Run the language server on ZGC with a 1 GB soft heap limit unless its JVM options choose otherwise
- 357 `447a17ec60` Describe both save formatting owners in IntelliJ (UP02)

## Topic P8: VS Code extension

**Scope.** lang/vscode-extension main: the language client, commands, settings, moves with refactoring auto-save off, Restart and build mode shortcuts, the Get Started walkthrough and the extension's build. Commit 8's vscode-extension/src (not its tests).

**Builds on** P6. **Commits:** 12 now, about 7 after squashing. **Added lines:** 2,731 main, 379 tests.

| Join into | Commits | Why |
|---|---|---|
| Moves in the Explorer | 77 `5a1f5bfed5` Apply the Ecstasy edits of an Explorer move with refactoring auto-save off<br>238 `541b9e18b2` Say when a move leaves the uses of its sources as they were<br>250 `381e5c6707` Ask the server again for a move's edits when a change overtook its answer<br>613 `1f91051810` Ask the server again for a move's edits when a document's release cancelled or overtook its proof, not move without them | Apply a move's edits with refactoring auto-save off, say when a move leaves uses as they were, ask again when a change overtook the answer: one feature. |
| Fold into the extension's client commit | 71 `51631793ad` Drop the startup workarounds that vscode-languageclient 11.0.0 makes unneeded | With vscode-languageclient 11 from the start, its startup workarounds need not appear. |
| Extension build: clean out/, dev tool advisories | 217 `fcf9e718c8` Compile the VS Code extension's TypeScript into an empty out/<br>272 `e2ccd8a299` Upgrade the VS Code extension's npm dev tools past the MSAL, glob and minimatch advisories | Build hygiene of the extension. |
| npm dependencies of master's #805 | 497 `2d5fe19c02` Bring #805's npm changes into the VS Code extension's package.json, and its package-lock.json from npm | the rebase onto master kept the branch's package.json and lock; this brings in #805's glob 14 and minimatch 11 overrides and regenerates the lock |

Kept as they are:

- 119 `252ed38779` List every VS Code command in the extension README, by its own title
- 234 `8c3e744986` Trace the language server's messages when xtc.trace.server says so
- 304 `1d0cab8fd3` Give VS Code's Restart Language Server the same shortcut, Ctrl+Alt+X, then R
- 381 `12034886a2` Add a Get Started walkthrough to the VS Code extension

## Topic P9: Embedded build, run and tests from the editors

**Scope.** The server's run/ package (execution workers, embedded builds, console input), xunit runs and reports, xtc tool and Gradle plugin changes for test modules, and the run and test UI of both editors (run icons, run configurations, test consoles, Run All tests).

**Builds on** P4 (and P7, P8 for the editor parts). **Commits:** 64 now, about 22 after squashing. **Added lines:** 11,470 main, 10,677 tests.

| Join into | Commits | Why |
|---|---|---|
| Runtime: report a dropped Future callback and a failed service shutdown | 170 `cd2fc5be23` Report a Future callback that throws or that a terminated service drops<br>198 `6af29a7d5c` Complete a service's shutdown however it goes, and report its failure | Two runtime reporting fixes that embedded runs exposed. |
| Report the embedded runs the server tracks | 239 `68b46b094a` Say how many embedded runs the server tracks, and where a test is | Fold into the workers group. |
| Build and run with the embedded compiler, the default build mode | 20 `2f6491f796` Build and run with the embedded compiler in the server and both editors<br>27 `2ceadf8e8e` Make embedded the default build mode, chosen per editor<br>179 `066c209b31` Build a Gradle-imported project embedded in embedded mode<br>568 `045882719b` Terminate the extension's tasks also when the terminate comes before VS Code has started them<br>601 `6a5839f518` Tag the extension's repeated task terminate with UP91, VS Code's dropped early terminate (microsoft/vscode#350588) | The embedded build and run, embedded as each editor's default, and a Gradle-imported project built embedded in embedded mode. |
| Run the editor's text unsaved, with console input | 25 `f3c95042e1` Let embedded runs read console input in both editors<br>34 `d5de1fac83` Build and run the editor's text unsaved, and report why a run cannot start | Two halves of what a run reads. |
| Reuse unchanged modules, rebuild when files change while compiling | 26 `ea1a023d73` Build the editor's snapshot and reuse unchanged modules in embedded builds<br>269 `dcfdd848e2` Compile a run's embedded build again when its files change on disk as it compiles | 269 fixes 26's snapshot reuse. |
| Supervised execution workers | 29 `aee3c7ac7d` Run programs side by side in supervised execution workers<br>33 `9672cebd6e` Fix two close races in embedded runs and cover the embedding API's runs<br>39 `fec5c98974` End runs and workers cleanly, and measure them without waiting for the collector<br>57 `33bb125024` Soak runs and debug sessions on one worker, and let finished runtimes go<br>113 `5f233c49f4` Lift the lazy-value time limit for the embedded execution tests' worker<br>463 `fab7e216bb` Take the execution worker's events off its standard output, onto a loopback socket of their own<br>685 `cc4a94eb5d` Count no console code of an ended run in what the execution worker keeps, also before the code's answer has come | Workers (29), their close races (33), clean ends (39), soak runs and runtimes let go (57), the lazy-value time limit (113). |
| xtc deduction of a project's modules and its test module | 107 `80490b56df` Let deduction find a named module in src/main/x beside other sources<br>178 `1252138fdb` Let xtc test, run and build take a project's test module with its modules | Both in xtc's tool code. |
| Run and debug a module's xunit tests, reported as xunit's JSON events | 108 `b94851c0aa` Run and debug a module's xunit tests from the editors, embedded<br>112 `c2d13c4128` Report tests as xunit's own JSON events, which the language server reads once | 112 replaced 108's report format (it deletes 197 of 108's lines). |
| IntelliJ's test console: run, debug, rerun failed tests | 110 `082c1cc156` Run and debug Ecstasy tests from IntelliJ, in its test console<br>158 `9c119a9963` Rerun only the failed Ecstasy tests from the test console<br>202 `da57385aab` Show Rerun Failed Tests on an IntelliJ test run | One IntelliJ feature in three commits. |
| Run All Ecstasy Tests in IntelliJ | 206 `0084911524` Run every test module's tests at once in IntelliJ: Run 'All Ecstasy Tests'<br>219 `d9581ac01b` Offer Run 'All Ecstasy Tests' before Gradle's Tests in on Ecstasy-only test sources<br>224 `5829139388` Find Run All Ecstasy Tests' existing configuration, not make "(1)" of it<br>268 `d1b84cc617` Offer Run All Ecstasy Tests beside Gradle's Tests in on mixed test folders<br>427 `587bb6d8ec` Rerun the failed tests of Run 'All Ecstasy Tests' in IntelliJ, each module's in turn with only its own<br>432 `a56de7238c` Rerun the failed tests of Run 'All Ecstasy Tests' in Gradle mode, each module's in its own project's testXtc | The action, where it is offered (Ecstasy-only and mixed test folders) and its configuration reuse. |
| Gradle and command-line runs and tests from both editors | 111 `e1c94b30db` Run and debug tests in Gradle and command-line mode, from both editors<br>233 `3fe9faf4dc` Pass a run task's args in Gradle and command-line mode<br>236 `36e9347d3e` Run the editor's module from its Run button and context menu<br>654 `8affcfbaef` Run a module's Gradle tasks in its own folder's Gradle build in a VS Code window of several folders<br>657 `bd4fcf8eb7` Run an included build's Gradle tasks in VS Code from the build that includes it, as its imported model says<br>658 `1fd8b22843` Ask which folder's build runs Run Module's module when no folder holds it, in a VS Code window of several folders | Task args and the Run button: the same mode support. |
| Gradle plugin fixes | 98 `07fd2cafb9` Don't reuse a module compiled in another copy of the project<br>204 `260e81466e` Run testXtc whenever a tool reads its test report, never from the cache<br>244 `846b0703c3` Drop XtcRunConfigurationTest's redundant casts to TaskOutputsInternal | Small plugin fixes needed by the editors' Gradle mode. |
| Describe running and testing in the READMEs | 117 `0a282d559d` Describe running and debugging tests from both editors in the READMEs<br>121 `d88571bb10` List the editors' test, attach and debug-task sources, and when xtc is needed | Fold into this PR's docs. |
| Library replacement in Gradle mode, per workspace folder, with the editors' setting | 406 `9aac9aeeaf` Build, run and debug with Gradle while the workspace's own modules replace bundled libraries<br>414 `94bde0c5c1` Add an editor setting for whether the workspace's own modules replace bundled XDK libraries<br>421 `42e39c2beb` Keep a replaced library to the workspace folder that replaces it, so a window's other projects build embedded<br>422 `bc2cca4f6a` Show the embedded compiler as not available where the project's own modules replace bundled libraries<br>645 `a17655edd8` Refuse embedded builds and runs of a project on another XDK, and tell the editors which folders build with Gradle and why<br>646 `c0301a63b8` Build a folder on another XDK with Gradle in both editors, and say which XDK it builds with<br>647 `def7e0e123` Describe the Gradle mode of a project on another XDK in the user guide and the configuration reference<br>659 `0a33e5a752` Give VS Code's notice that a folder builds with Gradle once a session for each folder while it is in the window<br>684 `cbbb9b8769` Name the commit and branch of each XDK in the reason that a project on another XDK builds with Gradle | the workspace's own modules replacing bundled libraries: in Gradle mode, kept to the folder that replaces them, the editors' setting, and the embedded compiler shown as not available; the editor parts need L6 and L7, so the group goes to L8 |
| Gradle tasks in each module's own project (#774) | 407 `ba2d4cafbe` Tell the client each module's Gradle project from the imported build model (#774)<br>408 `9c469b8c45` Run a module's Gradle tasks in its own project in IntelliJ, which reaches a composite's included builds (#774)<br>409 `af83307da3` Run a module's Gradle tasks in its own project in VS Code, which reaches a composite's included builds (#774)<br>410 `cb67300c10` Expect the XVM repository's Gradle-mode Run, Debug and tests to reach its included builds in manual check 18a.20 (#774) | the server names each module's Gradle project, and both editors run its tasks there, reaching a composite's included builds |
| Embedded runs with their Gradle project's xtcRun and xtcTest settings | 464 `df15fbb7db` Run embedded programs with their Gradle project's xtcRun and xtcTest settings, and say so in both editors<br>682 `0612a3b763` Cancel a run's build when the run is stopped before its program starts, which stops the compile and writes nothing | embedded runs take the Gradle project's method, arguments and JVM options, from 465's export |

Kept as they are:

- 30 `c34f3f32ed` Find entry methods through the module's type and pass them with their arguments
- 38 `530dd35973` Show a Run icon in IntelliJ's gutter, and build a generated project with real Gradle
- 133 `d173f089f2` Deliver a run's events to dap-server's ProgramEvents, not a copy of it
- 188 `686f348544` Report a stopped run's end without the failure its stop causes
- 199 `966bdab55a` Report a test that throws other than by failing an assertion as aborted, keep its later exceptions, and count skipped tests
- 216 `431df77fec` End the tests of the modules a stopped VS Code test run did not reach

## Topic P10: Debugger: runtime debugger, DAP server and the editors' debugging

**Scope.** javatools' SessionDebugger and its agent, the dap-server, the language server's debug sessions, launch and attach (embedded, Gradle and command-line), and the debug UI of both editors. Large: review it as two PRs, P10a (javatools and dap-server: 46-53, 55, 59-63, 65, 72, 75, 78, 80, 91, 101, 103, 141, 142, 166, 169, 174, 183, 215) and P10b (launch, attach, agent, editors: the rest).

**Builds on** P9. **Commits:** 63 now, about 36 after squashing. **Added lines:** 17,361 main, 15,383 tests.

| Join into | Commits | Why |
|---|---|---|
| Attach the debugger to a program run with --debug, with the agent in javatools | 79 `b1f262fe5b` Attach the debugger to a program run with --debug<br>105 `b1672bb11f` Move the debugger agent into javatools, with the protocol as records<br>114 `f30177567d` Debug with the agent jar's provider by its name, and javatools' own without one<br>368 `5b9f792c06` Attach in LSP4IJ's attach mode, with the session's own process (UP64) | 105 moved 79's agent into javatools (it deletes 870 of 79's lines), 114 names the agent's provider, 368 attaches in LSP4IJ's attach mode (UP64). |
| The debugger finds sources where its host names them | 318 `5870fb4992` Let the debugger find a module's sources where the language server says<br>383 `894375b72c` Find a module's sources only where the debugger's host names them, as modules no longer record where they were compiled<br>396 `5246a1c08f` Name a launched module's source directory from the file the launch names it by, when the source graph lacks it<br>405 `4c79015eef` Find a debugged module's sources in the workspace when no source graph names it | One change in three commits: the host gives the source directories, nothing reads them from a binary, and a launch names its module's directory by its file (today's X337 fix). |
| Debug through the language server | 46 `976d843566` Debug programs from VS Code and IntelliJ through the language server<br>72 `2a2ffd6f22` Send a step's response before the stop where the step ends<br>594 `30ecfcf0ef` Tell a debug session where a debugged file's breakpoints are as an edit moves them, so VS Code moves its markers without a save | 72 fixes the step response order of the DAP server. |
| Stop at exceptions, pause, stop on entry | 48 `bf2bae739d` Stop at exceptions, pause a running program, and stop on entry<br>75 `1a25615f51` Stop at an uncaught exception that only the runner would catch | 75 fixes 48 for an exception only the runner catches. |
| Conditional breakpoints, hit counts, logpoints | 50 `59494df61d` Conditional breakpoints, hit counts, logpoints and exception classes<br>183 `716b636580` Say on the debug console why a breakpoint's condition cannot be evaluated | 183 explains an unevaluable condition. |
| Lazy properties and their time limit | 55 `d9c25952de` Lazy properties, hexadecimal values, paged arrays, Set Value, completions<br>78 `bc1d2f132f` Let a host give lazy variables' code longer than ON_DEMAND<br>430 `74ceb47ec0` Let a debug launch or attach set how long evaluations and lazy values may run | 78 lets a host give lazy variables longer. |
| Restart a stopped frame | 62 `934560e4c4` Restart a stopped frame, which its caller then calls again<br>215 `46f6deca4d` Restart a frame whose fiber ran code in its stop | 215 fixes it for a fiber that ran code in its stop. |
| SessionDebuggerTest made independent of timing | 80 `2094d343b6` Let SessionDebuggerTest's runs show they started before it ends them<br>91 `ac2a6b1daa` Let two SessionDebuggerTest cases check what their sleeps waited for<br>142 `82e2ff4abe` Lift SessionDebuggerTest's time limit to an hour<br>166 `f4fc7ebd65` Make SessionDebuggerTest independent of how its threads are scheduled<br>611 `4fe72e81fd` Print a stalled close's fibers before the watchdog fails it, which in CI they never were | Four fixes of the same test class; fold into the commit that added it. |
| A line typed in the Debug console (net small) | 159 `868bded99a` Take a line typed in IntelliJ's Debug console to the debug session<br>362 `08642aa436` Let LSP4IJ evaluate a line typed in the Debug console (UP71) | 362 deletes 102 of 159's 358 lines once LSP4IJ evaluates the line (UP71). |
| Physical expression fragments (net small) | 197 `a721a46a7b` Make the debugger's expression fragment physical, which ends a paused session's daemon loop<br>360 `7174b2e38d` Let LSP4IJ make the debugger's expression fragments physical (UP37) | 360 deletes 55 of 197's 100 lines once LSP4IJ makes them physical (UP37). |
| Run to Cursor's breakpoint (net small) | 225 `f1853d78e7` Keep Run to Cursor's temporary breakpoint until the program stops, in IntelliJ<br>367 `65394b54fd` Let LSP4IJ keep Run to Cursor's breakpoint until the program stops (UP44) | 367 deletes 113 of 225's 155 lines once LSP4IJ keeps the breakpoint (UP44). |
| A library frame's source in a folder the VFS has not seen (net almost zero) | 89 `21687436d4` Let the VFS find a library frame's source before LSP4IJ reads the frames<br>366 `bb3d760470` Let LSP4IJ find a stack frame's source in a folder the VFS has not seen (UP65) | 366 deletes 89 of 89's 94 lines (UP65). |
| Debug Gradle-mode and command-line runs | 96 `890363ebdd` Debug Gradle-mode runs in VS Code and IntelliJ<br>104 `619d346059` Debug a command-line run: xtc run runs the program, which connects<br>149 `a37cc0d0cb` Wait for configurationDone before a debug session starts its program | Gradle-mode and command-line launches through the same task path, and configurationDone before the program starts. |
| VS Code breakpoints and F5 | 231 `bdc82eb9dc` Let VS Code set breakpoints in Ecstasy files<br>232 `ba4531cc60` Debug the module of a class's file with F5 | Two small VS Code debugging additions. |
| Describe debugging in the READMEs | 116 `5a7fb7a5eb` Describe the debugger's attach and R9-R12 features in the READMEs<br>129 `d4bb37d06e` Name javatools' debugger, agent and provider in its README | Fold into this PR's docs. |
| End a debug run with the exit code LSP4IJ 0.30.1 keeps (UP56) | 401 `3feea1de03` End a debug run with the exit code LSP4IJ 0.30.1 keeps from the exited event (UP56) | LSP4IJ 0.30.1 keeps the exit code from the exited event; one commit |
| Debugged stacks end at the host's fiber; failed requests say why | 438 `6c5fa8dcf7` End a debugged program's stack at the host's fiber, also when it has moved on from its call<br>439 `21b90bd2b2` Answer a failed stack trace, scopes or exception request with its reason, not "Internal error."<br>686 `42d6445eec` Leave the host's calls into the runtime's own services, such as its clock, alone in the debugger, so a close ends | the runtime ends a debugged program's stack at the host's fiber (X4), the DAP server answers a failed request with its reason (L9) |

Kept as they are:

- 47 `173bf16ca2` Show a stopped frame's variables, and step over, into and out of calls
- 49 `f3de305f6d` Evaluate watches and hovers on paths in a stopped frame
- 51 `8bdbfd30f1` Evaluate expressions with operators without running the program's code
- 52 `a5b1ef18f7` Leave the runner's frames out of the debugger's stacks and traces
- 53 `4a807125b6` Run code typed in the Debug Console on the stopped fiber
- 54 `3bf0b92dee` Stop at the program's first line from IntelliJ's configuration
- 56 `02aaf4e0cf` Place breakpoints on the lines a debugged program was built from
- 59 `3acabe6d19` Show library frames in their bundled source, every fiber, and modules
- 60 `bdf561781f` Step into a chosen call of the stopped line
- 61 `5458441cf9` Stop where a method of a name is entered
- 63 `1c95d8e257` Stop once a watched field of an object has changed
- 65 `b706dee43a` Answer inline values with the stopped method's variables
- 101 `4ac2a8febc` Continue, step or pause one fiber while the others stay stopped
- 103 `8e83126ae3` Test that a part of a value's variables from past its end is empty
- 106 `7bfcdbcbeb` Keep a debugged task's last output, and X325's queued fiber
- 141 `d51020a7cc` Debug a program that has an interface
- 169 `82f20b30d5` Keep earlier debugger stops out of a clock alarm set for a given time
- 174 `d48522e5f1` Let a debugger condition name an enum value by its enumeration
- 195 `d164715259` Show a stopped run as stopped, without what its stop made it print

## Topic P11: The XDK's library sources and the XDK workspace

**Scope.** Navigation into the bundled libraries' sources (ecstasy-library documents, hover and definition there, frames at their methods), the XDK's own sources as a workspace, duplicate module names, and the server's temporary directories. Commit 8's XdkLibrarySources and XdkAttachedSources.

**Builds on** P5. **Commits:** 26 now, about 9 after squashing. **Added lines:** 4,237 main, 4,090 tests.

| Join into | Commits | Why |
|---|---|---|
| Navigate the XDK's library sources | 267 `13b8e81845` Answer hover and Go to Definition in a library copy that the debugger opens<br>274 `f229680f14` Navigate the XDK's library sources: definitions from their names, frames at their methods<br>278 `cad80ca702` Compile an opened XDK source with its whole library, for navigation in all of it<br>280 `fb9951ae01` Compile a library source's ecstasy-library content with its library, as its copy is<br>588 `0bb1e5315f` Find the XDK's declarations in Go to Symbol in Workspace, after the workspace's own, so that X356 passes in both editors | Hover and definition in a library copy, definitions from names and frames at methods, an opened XDK source compiled with its library, and ecstasy-library content compiled the same way. |
| Library copies: no diagnostics, compiled on their own | 218 `4a58f6535e` Report no diagnostics for a library source's read-only copy<br>249 `8ad0cd2344` Compile a library source's copy on its own even once a compile has named it<br>462 `59faa96770` Keep diagnostics working when a restart opens another server's library copy again | Two fixes of the same copies. |
| Temporary directories and their locks | 275 `ece48b01d1` Delete the language server's temporary directories once no server needs them<br>277 `82cff6519f` Keep a server directory's lock beside it, where reading the directory cannot release it<br>494 `c07461e566` Never look at a lock that this process holds, whose look releases it, and take a kind's guard one thread at a time<br>680 `834899a60b` Keep the language server's temporary files in a directory of the user's own, and never follow a link deleting them<br>681 `a4ce421ee9` Wait at most two minutes for another server's hold of a temporary directory's guard, and fail what needed it with why | 277 fixes 275's lock placement. |
| Discovered modules that share a name | 311 `e50d82e7fe` Keep discovered modules that share a name out of the graph, instead of failing every file<br>313 `ba6833ac66` Warn of duplicate discovered module names only while the discovered graph is in use | 313 limits 311's warning to the discovered graph. |
| The XDK's own libraries from source | 312 `c8a2f84a83` Analyze the XDK's own libraries from their sources in the XVM repository, instead of the bundled XDK<br>314 `a028e1c757` Replace a bundled library with any workspace module of its name, however the project is configured | 314 generalizes 312's replacement of the bundle. |
| Replaced libraries: their import candidates and their errors | 412 `314bfe09c0` Offer a replaced library's import candidates from the workspace's compiled library, not the bundle's<br>413 `9bebda97c9` Say on a replaced library with errors that the server's own compiler may be older than the repository's | two server follow-ups of library replacement |
| Compile only what an edit changes: declaration digests and the member-use tracker | 447 `6efaf18a86` Name the constants of an artifact's API by their index in its stripped pool, which needs none of its dependencies<br>448 `d9deb555ad` Take an artifact's API fingerprint from javatools' FileStructure.writeApiTo, as Gradle's builds do<br>460 `d0e92f5ca6` Digest the API of each declaration of a module apart (DeclarationDigests)<br>461 `dacca9b495` Compile again, after an edit, only the modules that use what it changed (member-use tracker)<br>467 `02c5b82a75` Link DeclarationDigests' Javadoc to XvmStructure.registerConstants, which javadoc could not find as its own | DeclarationDigests in javatools (X2), the artifact API fingerprint and the member-use tracker in the server (L5); 469 fixes 461's Javadoc, fold it in |

Kept as they are:

- 45 `993aef066e` Keep moved module containers as missing inputs, and stop refetching library documents
- 151 `e4dd1ace51` Show a library declaration's doc comment in hover, from its source

## Topic P12: Test infrastructure: playbooks, scenarios, tours and their container

**Scope.** Test code only: the IntelliJ and VS Code playbooks and their probes, the scenario catalog and the manual test plan, the editor tours and their video, and the playbook container. Commit 8's intellij-plugin/src/integrationTest, test-fixtures and lang/doc/manual-test-plan.md. Reviewers can skim it; it goes last because it tests everything above. Split into P12a (playbooks, scenarios, container) and P12b (tours and video) if it is too large to read.

**Builds on** P7-P11. **Commits:** 206 now, about 23 after squashing. **Added lines:** 5,631 main, 70,159 tests.

| Join into | Commits | Why |
|---|---|---|
| The IntelliJ tour, its recording and video | 150 `03d9eb82ee` Record a tour of the IntelliJ plugin on a card game, checking what it shows<br>229 `b7323233ba` Check the plugin's features through the IntelliJ tour, and detect its hangs from the IDE's state<br>230 `d0072c09b6` Compose the tours' video from their recorded clips, each step from a run where it passed<br>242 `0fe76c235b` Give a VS Code tour's run its screen recording, and every run only its own, in the container<br>262 `8a579a8790` Print the IntelliJ tour's progress in the build's output, step by step<br>264 `ba043cd346` Report the written video's real length from the tour composer<br>276 `a42ef8bb0e` Name the tours' video and deck after their editor, tour-intellij and tour-vscode<br>286 `579effd3ae` Compose recorded tours again, and write the deck to its own file, in the tour composer<br>227 `c8e9ea9f21` Record a playbook run's screen as video in the container<br>228 `43492f08a1` Delete a playbook run's IDE folder once its logs are copied, in the container<br>532 `d9d6e73565` Slow the tour videos down for a viewer to follow: clips at a third of their speed, longer holds and reading times | The tour (150), its feature checks and hang detection (229), the video composer (230, 264, 286), its progress output (262), names (276) and the container's recording (227, 228, 242). |
| IntelliJ tour step fixes | 252 `db052bc1af` Press the keymap's own Undo key in the IntelliJ tour<br>253 `db70db3729` Undo in the IntelliJ tour from the editor as the change left it<br>255 `e8c51e16c1` Answer Undo's question in the IntelliJ tour and playbook as it offers<br>256 `d9ac7e5b90` Rename a method of four files in the IntelliJ tour, and show Undo's question<br>260 `bfe4f8b065` Wait in the IntelliJ tour for Go to symbol's popup to close, and never fill a file's editor<br>270 `d11d515a8a` Wait in the IntelliJ tour for the new server's didOpen before File Structure<br>287 `5b03d03524` Wait for the run widget's Debug of Current File before clicking it, in the IntelliJ tour<br>390 `1fb9d4cc62` Show the tour's first documentation after a restart at the next Ctrl+Q when the hover is late (UP82)<br>391 `71355efa81` Edit in the tour's kill step only once the restarted server has the file open (UP83)<br>403 `5a21c0b5c8` Check that one server comes back when the tour kills the server's process (UP72)<br>404 `46e12add00` Show the tour's LSP4IJ card as what 0.30.1 brings to the IDE, not what 0.30.0 will<br>446 `15ae9d0f13` Close the language server's messages as the IntelliJ tour restores the project, so a rename's note stays in its own frames<br>473 `9e0e324013` Press Ctrl+F1 in the tour's Warnings step once the edit's code lenses are in place<br>489 `a0c76bf026` Press the tour's Parameter info once the file's code lenses are in place, as the Warnings step's popup does<br>496 `d5436007a4` Press Ctrl+F1 in the tour's error-message step once the edit's code lenses are in place, as the Warnings step does<br>591 `fed113dd16` Check Rebuild Project, Ctrl+Shift+F10 and a Gradle-mode Build Project in the IntelliJ tour<br>596 `76c29d9e10` Bring the IntelliJ tour's coverage map up to LSP4IJ 0.30.1, and list the plugin's build mode, restart and Run All Tests actions<br>605 `7060ab57bf` Report a tour wait in IntelliJ about once a minute, as the VS Code tour's waits do<br>606 `4efebfc01c` Read the IntelliJ tour's negative checks once what could cause them has run, instead of waiting out the hang's bound<br>607 `1fc06c2f07` Report the IntelliJ tour's start-up waits about once a minute, as its other waits now do<br>608 `9a8cb9aed9` Report a tour wait once a minute, not in a burst after a blocked call, and leave no wait after a probe timeout silent<br>621 `765dd25458` Count as a tour wait's progress only what could make its condition hold, and give the start-up waits the idle check<br>623 `1c83a31078` Show the IntelliJ tour's conditional breakpoint balloon once Deck.x's lenses are in place, past the build mode's balloon<br>626 `a690a80ba2` Say in the IntelliJ tour's Ctrl+Alt+X, L check's failure what the IDE got of the chord's keys | Fixes of individual tour steps (Undo, Go to symbol, didOpen, Debug of Current File, UP82, UP83): fold into the tour. |
| The VS Code tour | 243 `41ca260438` Record a tour of the VS Code extension that checks what it shows<br>251 `0629c922f9` Make the VS Code tour pass as one whole run, unrecorded<br>257 `6906f4a24d` Rename cardMatches across four files in the VS Code tour, undone by Ctrl+Z<br>258 `c2f6314788` Check in the VS Code tour that Ctrl+Z takes a quick fix back whole<br>259 `ffc9c38338` Show the VS Code tour's Undo of the four-file rename as steps<br>271 `d16a018d28` Wait in the VS Code tour for the $xtc problem matcher's error after a failed build<br>288 `a3d9a1b283` Make .vscode before writing launch.json in the VS Code tour's Debugging, recorded or not<br>389 `d5eb0de819` Step X306 only once VS Code shows the stop, and read each step's stack from after its stop<br>569 `c8b938813e` Stop tasks again while any are left in the VS Code tour's stopAll, and wait for the embedded runs' ends<br>570 `ee48017193` Count no silent embedded run as work in the VS Code tour's waits, so a stop that does not take fails within the hang window<br>571 `5aabd3020c` Wait for the VS Code tour's clicks and focus as its waits do, and close the context menu that a failed step leaves<br>589 `5cde9e15c4` Open the VS Code tour's Explorer name box in Rename a file once the tree has the keyboard on Hand.x, and again until it shows<br>590 `0b0cf9079a` Press Ctrl+Alt+X, B and Ctrl+Alt+X, R as keys in both editor tours, and check what each does<br>592 `99c54a4fad` Check in the VS Code tour that the language server comes back when its process dies<br>593 `0b484f7f0d` Show refactoring's refusals in both editor tours: a rename that would change what the code means, and one of the XDK's name<br>595 `c997d1be30` Show breakpoints while you edit in both editor tours: one that follows its line as a line is typed above it<br>597 `1e07c58c57` Show Go to Definition from a named argument into the XDK's source, read-only, in both editor tours<br>598 `e5d0d9ff58` Choose a context menu's item by Enter in the VS Code tour when its click only gave it the keyboard<br>616 `8cfe5a3582` Open a file by Quick Open in the VS Code tour again until it takes, typing only once the box has the keyboard<br>617 `41083297a5` Count no edit of a log as work under way in the VS Code tour's waits<br>633 `9b4ef1f1f2` Press Enter on a VS Code tour menu's item only once the window has run what the click started, not into what it opened<br>683 `71181b3ae9` Count a debug session or a task in the VS Code tour's waits only by what it shows, on the playbook's record, and no server work for a wait only the window can satisfy | The tour and its step fixes. |
| Detect hangs, not slowness | 148 `d9c1ba5f62` Let tests wait for a hang only, not for a fast machine<br>194 `38d0b89aad` Find a test's hang by the CPU it stops using, not by an hour on the clock<br>265 `f81afef35e` Fail the debugger probe's waits when nothing is in progress for a minute<br>310 `d8bb97256b` Let a playbook run shorten its hang bound with -PintellijPlaybookHang<br>321 `9c9b2e1622` Count an IntelliJ playbook case as hung after ten minutes, not an hour | One rule applied in five commits: wait for a hang only, find it by the CPU a test stops using, fail the debugger probe after a minute of nothing, shorten the bound, count a case hung after ten minutes. |
| Diagnostics waits accept only a final report for the current text | 93 `52399b871a` Let the playbooks' diagnostics waits accept only a report for the current text<br>240 `09ee1ea3af` Fail the playbooks' diagnostics waits once their reports are final | 240 completes 93. |
| Tell the IDE of disk changes, and wait until the server has them | 300 `a4bc1f4b8c` Tell IntelliJ of the playbook's disk changes at once, and wait for finished test results in X339 and X340<br>306 `4d46269859` Move and rename through the playbook's probes only once IntelliJ has finished indexing<br>308 `6009c23e77` Refresh files IntelliJ has only after a case changes them on disk, not when a case reads them<br>319 `a385e8aac6` Wait in the VS Code playbook until the server has heard of a case's changes on disk<br>322 `198502a539` Tell IntelliJ at once of the Gradle files the compiler-import playbook cases change<br>323 `7f12a59266` Wait in the IntelliJ playbook's source Move check while IntelliJ has no document of a moved file yet<br>324 `76a3786a0d` Wait in the IntelliJ playbook until the server has heard of a change on disk, by its own record | The same synchronization problem fixed case by case in both playbooks. |
| The playbook container and the IDE it drives | 90 `ce70eb0171` Run the IntelliJ playbook in a Linux container on a virtual display<br>94 `2617608c1e` Fix the container's IntelliJ playbook runs: a user, an init process, JDK 25 and mavenLocal<br>100 `e80df0f044` Run the editor playbooks in the container from Gradle, with any engine<br>146 `27ba1961ff` Queue playbook container runs on one machine lock, each with its own export<br>147 `5b8a96a5fc` Start the playbook's IDE from one place, without the plugins it does not use<br>309 `d87cabe7e8` Drive IntelliJ 2026.3 from the playbook, while the plugin still builds against 2026.2.3<br>431 `f3200bcc5a` Say that gradle.properties leaves the lang build flags off, and pass them in the playbook container's gradle mode<br>522 `703e8a80a4` Run as many playbook containers at once as the engine's memory holds, each slot with its own lock and work volume<br>523 `c07daf4c30` Give each playbook container slot its own Gradle and Maven volumes, which two containers can't share<br>525 `f7e630e39e` Print, at most every two minutes, how many of a playbook run's cases have run, are left, passed and failed<br>526 `d778893957` Fit playbook container runs to a smaller machine: a run's memory at most the machine's, and slots by CPUs too<br>567 `e9bedfde2d` Give each playbook container slot its own /out, so that one checkout's runs in two slots keep each other's recording<br>572 `b1d7967cf7` Build the playbook container's XDK first when the slot's build is of other sources than the checkout's<br>573 `86d22c6ca5` Let playbook container runs take the first free slot, in the order they asked, instead of their checkout's slot<br>600 `c20e7ff900` Remove the Gradle caches and wrappers of other Gradle versions from a container slot before its run<br>609 `714a1603ad` Copy back only the VS Code runs that a container made, not every run its slot's work volume keeps<br>618 `c4d03913bc` Run the server's suites before a full VS Code playbook run only when asked, and print the icon task's files only on request<br>620 `56d9aa5c77` Give the playbook container a session bus and a stand-in system bus, so VS Code's Chromium stops logging D-Bus errors<br>624 `1e4e603f9c` Run the IntelliJ playbook's harness tests in a category of their own, first in every playbook and tour run<br>635 `7a1bd06e53` Run VS Code's playbook and tour harness tests in a group of their own, first in every playbook and tour run, not in the extension suite | The container (90, 94), Gradle tasks with any engine (100), the machine lock (146), the IDE start (147) and IntelliJ 2026.3 as the driven IDE (309). |
| The playbook on LSP4IJ 0.30.1 | 329 `336d1a1ca5` Offer server save formatting in IntelliJ (UP02)<br>330 `626255e852` Open bundled library sources as the server's virtual documents (UP25)<br>331 `c89a8275ae` Check inline completion's invocation and selection natively (UP26)<br>332 `0b2a67c279` Open a document link from Ctrl+Click, and retire the replacement gates (UP52)<br>333 `93c74c1d06` Run the debugger cases 0.30.0 implements in IntelliJ (UP30, UP33-UP34, UP45-UP48, UP50)<br>334 `8ee4979aaa` Check the exception hint, logpoints and hit conditions in IntelliJ (UP31-UP33, UP55)<br>335 `404fa28dfc` Call LSP4IJ 0.30.0's APIs directly in the playbook's probe (UP34, UP45, UP46)<br>336 `53616f467e` Check lazy variables, hexadecimal values and paged variables in IntelliJ (UP35, UP36, UP42)<br>337 `cc079442ac` Check that IntelliJ rebuilds its debugger views on invalidated (UP40)<br>338 `a2df7f4563` Check what a chosen completion inserts in Evaluate Expression (UP37)<br>349 `2970ed11ae` Check two-range formatting, Go to Symbol and inlay tooltips natively (UP54, UP59, UP60)<br>350 `ca448a4044` Read a signature without parameters in the playbook<br>351 `2f94ab9f78` Fix the native run's X132, X146 and X254 for LSP4IJ 0.30.0<br>352 `717e6e546c` Fix the native run's X254 for LSP4IJ 0.30.0<br>353 `ab9786d019` Check X254's library view through the server<br>354 `b124518630` Read X5's library target from the server until LSP4IJ connects it<br>355 `307769b151` Wait for X131's Ctrl+Click resolve in the console's trace<br>358 `6c7bc9dd6b` Expect X20's signature without parameters in VS Code<br>365 `18d4ff8193` Expect an expression editor's fragment as an Ecstasy file, as LSP4IJ 0.30.0 makes it<br>370 `f445f412af` Ask LSP4IJ whether a file's diagnostics are still to be painted (UP75)<br>371 `8c7f61e6b8` Restart with X259's change still pending, as LSP4IJ closes it cleanly (UP09)<br>375 `f4a9017872` Ask X254's definition again when the restarted server retires its analysis<br>376 `bb55929c9b` Check X350 in IntelliJ through the server's library documents (UP25)<br>378 `7af6ffcf43` Mark IntelliJ's X350 partial: Go to Definition doesn't navigate inside a library view<br>399 `db6d82079a` Record LSP4IJ 0.30.1's IDE error for a stopped server's closed documents as known in the playbook (UP81)<br>402 `97ef36bcc0` Type with linked editing on in IntelliJ's X133, now that LSP4IJ 0.30.1 has it (UP53)<br>627 `24586dcc31` Say what the IntelliJ playbook's UP07 waits are, and reopen the intention menu once nothing could show it | The cases that check LSP4IJ 0.30's fixes natively, and the case fixes the new version needed. With the playbook written for 0.30.1 from the start, these fold into the cases they change. |
| Individual playbook case fixes | 85 `863c0027ef` Wait for LSP4IJ to reopen X259's consumer after the restart<br>86 `967af341ba` Send X259's library edit to the old server before the restart<br>87 `ac376c8ed8` Wait for X257's Invoked request to reach the LSP console<br>88 `556d3cdf16` Reopen a popup under inspection after the IDE was deactivated<br>175 `e88a4e9aec` Give X145 a reference search that waits until it is canceled<br>282 `99a985a12b` Wait for a fully decorated editor before the UP17 probe's decorated replacement<br>291 `027ea0cfd6` Make the UP17 probe's decorated replacement start past the highlighter tree's root<br>303 `9a3e402260` Treat the driver's own Structure tree expansion timeout as not yet expanded<br>320 `065f250581` Ask the Structure view again when LSP4IJ before 0.30.0 keeps an edit's empty symbols<br>382 `ed6ed235e6` Wait in the IntelliJ playbook until LSP4IJ's Go to request ends, and close a modal dialog a case leaves open<br>445 `ab871a330b` Give the VS Code client its own handler of the server's messages back after the playbook's CFG2<br>539 `568a88f17d` Open a companion destination in IntelliJ's playbook after the quick fix's edit has changed it (X214)<br>614 `c33b9d9895` Wait for a moved type's files in VS Code's playbook while VS Code's events of them come, not for a fixed 30 s<br>615 `b863a11b00` Let one case's failure in VS Code's playbook fail that case alone, and restore the editor, not end the run<br>622 `53454dd6ff` Wait for the IntelliJ playbook's Structure tree as the tour's waits do, not with the driver's fixed ten and five seconds<br>625 `f1a9a799f2` Find the IntelliJ playbook's Structure window by its own title, not by names that the Project window can have<br>632 `ca8ed2a129` Give the editor the keyboard in VS Code's playbook again until it takes, and wait for the workbench's widgets while it works, not for fixed seconds<br>634 `1dbcb88ebf` Report a VS Code playbook case that fails with a known host bug's exact symptom as a known host failure, apart, and leave the run green<br>636 `12b712f8c5` Press X130's Redo only once VS Code's Undo has ended with its didRenameFiles, not as soon as the folders are back on disk<br>652 `a48dfe0b0d` Wait in VS Code's playbook while what could end a wait or a case is under way, not for fixed bounds<br>667 `3d1e897dcc` Wait in a native Go to check until the EDT has run LSP4IJ's answer, before the case closes its file<br>668 `b60df1c541` Fail a playbook wait for a refactoring's edit at once with the IDE's refusal, and by the idle rule<br>671 `711720cdc1` Make the VS Code harness's own waits hear only what they are fed, and count no change of the window's focus as work<br>672 `92d9b8f859` Make X27's folders one at a time in VS Code, each once the server heard of it, and wait for the watcher's events of Bad.x<br>679 `196de6b1e7` Drive the IDE's refusal of a file rename by notification in X128, and the rename dialog's error text in X58 | Fold each into the case it fixes. 320 (an LSP4IJ before 0.30.0) can go: 0.30.1 is the baseline. |
| Playbook cases added after the catalog | 22 `7eb9dfae0b` Cover embedded build, run, debug launches and the adapter chooser in the shared playbook<br>241 `36c04dcdd8` Add playbook cases X342-X349 for xunit tests, in both editors<br>281 `b2e45b07b5` Add playbook case X350 for navigation inside an XDK library's source, in both editors<br>293 `84242194fa` Check IntelliJ's Project Errors in X341: a closed member's errors without a Build, once after one<br>296 `985ff2b445` Check in X341 that only the provider lists a Build's errors, and read the Build window's messages by their target<br>58 `65038e03d1` Check Run to Cursor in both editors<br>64 `0fd557c9a6` Check Reset Frame and function breakpoints in IntelliJ, for LSP4IJ's fixes<br>66 `fedb398c8f` Check data breakpoints, Pause, exception filters and loaded sources in IntelliJ<br>67 `685a5713f4` Check a document link's Ctrl+Click in IntelliJ's X131<br>577 `cf1ee8b06c` Check in both editors' X269 that the memory policy and the maximum heap reach the restarted server, and that JVM options win<br>578 `603bd23f38` Add X352 to both editors' playbooks: a loop's label, its hover, highlights, references, definition and renames<br>579 `d9712157d2` Add X353 to both editors' playbooks: a constructor's parameter with a finally block, from its body and a named argument<br>580 `f1609b714b` Add X354 to both editors' playbooks: Build and Run in the automatic build mode, beside a Gradle build and without one<br>581 `13dd23fbf7` Add X355 to both editors' playbooks: tests that don't show, of a module that doesn't parse and of one whose dependency has an error<br>582 `2da4cd5a31` Add X356 to both editors' playbooks: Go to Symbol in Workspace finds the XDK's declarations, read-only<br>583 `61de915639` Add X357 to both editors' playbooks: Organize Imports removes an unused import and sorts the rest, in one edit<br>584 `12feedd8ce` Add X358 to both editors' playbooks: hover and Quick Documentation of the XDK's types and methods show their doc comments<br>585 `b7ca655a46` Add X359 to both editors' playbooks: Go to Definition on a named argument of an XDK method opens its parameter, read-only<br>586 `c7bfa4495c` Add X360 to both editors' playbooks: a method's type parameter named in a lambda is the method's<br>653 `c75396fd78` Describe X361–X366 in the playbook catalog and the manual test plan: formatting from .editorconfig, and a folder on another XDK<br>655 `6c60206fe1` Add X361–X366 to the VS Code playbook<br>656 `e5cf12bc4f` Add X361–X363, X365 and X366 to the IntelliJ playbook<br>660 `da2f8ebddd` Read X366's Gradle run output in VS Code's task terminal, check its notice always, and make its XDKs from this tree's installDist<br>662 `09bac49bc6` Open X366's and X303's Gradle builds as IntelliJ projects of their own, whose Build Project runs Gradle | New cases (run and debug, X342-X349, X350, X341, Run to Cursor, debugger checks, X131): keep with the catalog, or with the feature PR whose behaviour they check. |
| Playbook documentation | 118 `cd12833ef7` Give the playbook catalog's size as its 342 cases everywhere<br>122 `467e6e0c1f` Point the playbook instructions at the playbook container<br>127 `d2c258e130` List the test and debug-task messages and a test row in the playbook's 18a<br>529 `8655acc4fe` Drop the retired X273-X275 from the scope that the VS Code playbook's results.json reports | Fold into the catalog's documentation. |
| What a failing diagnostics wait saw: whole server traces and what LSP4IJ holds | 470 `a4b95d1439` Keep each language server's whole trace in playbook runs, with what each diagnostic pull answered<br>471 `e0aad3f3b1` Say in the tour's failing diagnostics waits what LSP4IJ holds, and in a popup step what could close it | the playbook keeps each server's whole trace, with each pull's answer at DEBUG only, and the tour's waits and popup steps say what LSP4IJ holds and what could close them |
| Playbook traces: compressed, kept whole for failures and the newest pass | 490 `d6cb564783` Compress the playbook runs' traces once a run ends, and keep whole traces only for failures and the newest passing run | the pruning compresses a finished run's traces, keeps the newest 10 failed runs and the newest passing run of each mode whole, and judges pass and fail from results.json |
| Test code shared instead of copied | 540 `b6549225ed` Share the IntelliJ playbook executors' repeated steps instead of copying them per case<br>541 `ece44bed93` Share the playbook probe's breakpoint states, variable paths and child nodes<br>542 `4fe8ff8733` Share the IntelliJ tour's repeated test-run, attach and adapter steps<br>543 `b87cfb22d3` Launch XtcDebugServerTest's session through shared helpers instead of repeating the steps<br>544 `d88ff53633` Share the playbook's semantic-token reads, workspace models and xunit case heads<br>545 `0a4208e091` Share the plugin unit tests' disk files, connection, waits and opens through LightEditor<br>546 `6a7883dd2a` Start the lsp-server run tests' debug sessions through one fixture instead of copying the setup<br>547 `2a99bbd1a6` Share the lsp-server adapter tests' source writer and text edit application<br>548 `be67555e29` Share the embedding's incomplete analysis in the header tests, and merge their identical cases<br>549 `cec1ee63a7` Shorten the code action tests with the shared edits and per-class helpers<br>550 `f3acbcf219` Share an adapter with a module compile hook among the tests that count or hold compiles<br>551 `c3e4d03a64` Share the rename tests' App.x workspace, rename-at-offset and library/consumer fixtures<br>552 `be55d8a64d` Merge FormattingConfigRoundTripTest's mock clients and server setup<br>553 `19a152c649` Apply the missing member, extraction and initializer tests' edits with the shared apply<br>554 `4feea48e1c` Check XdkMemberUseTrackerTest's renames of foo through one helper<br>555 `24b7cc524b` Share the marker comment position of the navigation, lookup and occurrence tests<br>556 `e84784d85c` Fix the ten detekt findings the test deduplication brought: a named analysis, two commented overrides, TestConsole's file<br>574 `8f643845ed` Share the VS Code playbook's fixture steps across its files: one module, a Gradle model, the server's status, the outside-uses message<br>575 `b014beb4aa` Run the VS Code playbook's debug cases through one Debugger, its runs through Executions, and its tests through one TestWatch<br>576 `30b39a9c65` Share the VS Code playbook's completion and argument steps: names without snippets, a replaced range, a signature, an accepted name<br>602 `b0dac7848e` Make lang's three copies of Awaiting.kt one test fixture, org.xvm.testing's, in a new project, lang/test-support | the duplicated test code CPD found in lsp-server, dap-server, the plugin's unit tests, the playbook, its probe and the IntelliJ tour, shared as helpers and fixtures without dropping a check |
| Narration of the editor tours | 674 `180b8d04c2` Write the narration of the IntelliJ and VS Code tours, a paragraph per section and step<br>675 `8df9ba8614` Narrate editor tours with local voices and synchronized subtitles | The tours' narration, a paragraph per section and step, and its local voices with synchronized subtitles. |

Kept as they are:

- 43 `ed2772ee7f` Take LSP4IJ from a Marketplace channel, and keep the playbooks' checks and roots clean
- 74 `6a0bdfc561` Apply X103's rename as a refactoring and check the member after Undo
- 187 `1a9ae21b24` Check that Debug of Current File launches an Ecstasy configuration
- 189 `bbe9645259` Check 7a.9 against the compiler's error budget, which the server keeps
- 190 `b941d56c7e` Run the VS Code playbook after the extension suite, not with it
- 200 `7384b6b397` Count the code actions at the tour's unused import and unused local
- 247 `1acc50cfcb` Expect the card game's Hand to keep heading when Safe delete removes display
- 263 `09f8b0f0bd` Print both compiler playbooks' progress per case in the build's output
- 279 `35e7bd0303` Keep Python bytecode out of the repository

## Topic P13: Documentation, build and CI

**Scope.** The lang docs and READMEs, the configuration reference, packaging and install tasks, the PR previews, and build hygiene. Fold feature documentation into the feature PRs where it describes them; keep the rest here.

**Builds on** the PRs it documents. **Commits:** 50 now, about 6 after squashing. **Added lines:** 6,886 main, 376 tests.

| Join into | Commits | Why |
|---|---|---|
| The lang documentation | 21 `6e721716d6` Rename the compiler guide and testing documents, and correct stale documentation<br>68 `b21307431f` Drop the references to documents and plans this branch does not carry<br>69 `a20fcdfa8f` Describe debugging, and the run changes, in the server and editor READMEs<br>120 `521fc495ed` Fix lang/README's task paths, versions and feature summary<br>123 `7f1896b1ba` Use American spelling in the shippable docs<br>124 `427acba625` Name testing in the embedded build and run index entry<br>125 `d3d7c330ea` Name the editors' UI as it reads, Ecstasy, where the docs said XTC<br>126 `39c66c5ca7` Call the server and the IntelliJ plugin by their names in the lang docs<br>128 `4735f0b06a` Say that every adapter needs Java 25 in editor-setup.md<br>283 `740be76376` Add lang/doc/configuration.md, one reference for the lang tooling's configuration<br>290 `b1c3df12f8` Correct six statements in the lang docs that the configuration reference found out of date<br>305 `7db15c0979` Point the docs' line citations at the lines today's changes moved<br>642 `fc547689d2` Pad the aligned Markdown tables under lang/ so their columns line up again | Twelve documentation commits, most of a few lines (names, spelling, task paths, line citations): one or two commits, or each folded into the PR it documents. |
| Publish previews of the editor plugins from a pull request | 315 `b4dc081543` Publish previews of the IntelliJ plugin and VS Code extension from a pull request<br>316 `855604b34b` Name the previews "Ecstasy Language Support (bleeding edge)", and warn of a trailing space in the repository URL | 316 names and checks 315's previews. |
| Packaging tasks and build defaults | 273 `4054d4b6d9` Add IDE plugin packaging and install tasks, and quiet vsce's file tree<br>317 `88d8187d5b` Leave the lang build out of the root build by default again<br>379 `8100700e45` Suppress UnstableApiUsage where the build still calls incubating Gradle API unsuppressed<br>284 `151bbb87ab` Say in AGENTS.md that gradle.properties turns the lang build flags on<br>564 `b3b51e0c6a` Say what MarketplaceListingTest's listing numbers are: a real listing's, and which of them the reader uses | Install tasks, the lang build left out of the root build by default, incubating API suppressions. Check 284 against 317: 284 says gradle.properties turns the lang flags on, 317 turns them off. |
| The user guide, with screenshots from the tours | 423 `470a951d2e` Add a user guide for the Ecstasy language tooling, with screenshots from both editor tours<br>425 `4197d32d1a` Make the user guide's screenshots from tagged tour steps, rebuilt by guide.py from any tour run<br>428 `7c0da864e1` Show IntelliJ and VS Code side by side in the user guide wherever both tours show the feature<br>429 `a91cbe2970` Move the user guide into lang/doc/user-guide, with its screenshots in images<br>433 `4170dd7f46` Say in the user guide that embedded tests run with the server's XDK and xunit, not the build's<br>434 `3754bda022` Give testing its own chapter in the user guide: write, find, run, read, rerun, debug, build modes, troubleshooting<br>451 `45cbc2d009` Say in the user guide what a rename doesn't change or check<br>468 `dbb60db1dd` Tighten the user guide: one place for each fact, plainer sentences, and what a newcomer needs<br>469 `93af31a3a1` Split the user guide into a landing page, one page per chapter, and features and shortcuts pages<br>474 `5755ca0e85` Mark the user guide's keys up as keys, and the names it left plain as code<br>475 `25fe609431` Add an index of every page and section of the user guide to its landing page<br>476 `2d3a2a5bf1` Give the user guide's long sections subsections, and its index the third level<br>477 `5ea3f4df39` Box the user guide's single screenshots with their captions, as its pairs are<br>528 `ef85ba1184` Correct the user guide where the playbooks show it wrong, and add links and implement or override<br>599 `daf00834e4` Say in the user guide that only a parse error hides a test module's tests, and how IntelliJ finds the XDK's symbols | the guide, its testing chapter and its screenshots, made from tagged tour steps |
| Opt-in static analysis of lang: detekt and CPD | 498 `1f413a8628` Add opt-in static analysis to lang: detekt over its Kotlin, and CPD over its Kotlin and TypeScript<br>507 `05c143f9fd` Configure lang's detekt for its style, and baseline what is left, so that a run reports only new findings<br>508 `5feb97e230` Find duplicated code in lang as IntelliJ's "Duplicated code fragment" inspection does, renamed copies too<br>524 `30ca005698` Declare lang's detekt and PMD tool configurations with create(), not the delegated property Gradle 9.9 deprecates | lang's tasks for detekt over its Kotlin and CPD over its Kotlin and TypeScript, reporting only, not in check; the two tools' version pins in the root catalog go to X5 |
| Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | 509 `104b151e8c` Keep the cause of a refused settings change, undo or range format, which detekt found swallowed<br>510 `3f8705e57f` Fix detekt's small findings in the language server: an unused parameter, an empty flush, shadowed its, range loops<br>511 `a773d3989d` Narrow two of the 55 catch-alls that detekt found in lang's main code, and keep the rest, which are deliberate<br>512 `e95e34d7a5` Share the IntelliJ plugin's duplicated action and Enter-repair code: XtcProjectAction, blockSplit and repair<br>513 `5a4bcda780` Share the language server's location requests and edit conversion, and say the semantic tokens setting once<br>514 `e6304d10fd` Share the tree-sitter code's duplicated helpers: shorthand properties, typed declarations, a template's end<br>515 `a9e7a8c61f` Share the compiler adapter's duplicated refactoring code: a source's plan and edit, a removal, a module's alias<br>516 `23d4aca6b5` Escape a C char literal in one place in the scanner generator: escapeForC, which CCodeDsl had twice over<br>517 `0fd0b24251` Build the extension's invalid-settings message once, and offer a Gradle build's Test and Clean tasks once for either build mode<br>518 `ae019e859d` Share the language server's cancellation-owning future and its formatter's parenthesis search<br>519 `581016cdb5` Generate TextMate's operator patterns from one list of categories, not seven copies of the same block | detekt's and the duplicate checks' (CPD, IntelliJ's) findings fixed in lang's main code; it touches files of L1-L9, so it goes last, in L10, or is divided by path into each file's PR when the PRs are cut |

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
| 1 | `7e4a4bd812` | P1 | X1 | — | Keep, cache and report module repository read failures | Preserve module repository read failures without blocking usable candidates |
| 2 | `9decdef5f3` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Separate diagnostic reporting from listener abort policy |
| 3 | `f2bd0f3b06` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Require explicit compiler listeners and reasons for silence |
| 4 | `9beb11e779` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Scope parser diagnostics and restore validation listeners on every exit |
| 5 | `8da93be47c` | P2 | X2 | L2 | Expose host compilation outcomes, snapshots, cancellation and cached diagnostics | Expose host compilation outcomes, snapshots, cancellation and cached diagnostics |
| 6 | `eab4b6c312` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Expose compilation-owned syntax and resolved semantic facts |
| 7 | `d77375d746` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Expose recovery, cursor fitting and declaration analysis to compiler hosts |
| 8 | `7416e86397` | P4 | X5 | L1, L2, L3, L4, L5, L6, L7, L8, L9, L10 | Integrate compiler-backed language support (split by package, see below) | Integrate compiler-backed language support with IntelliJ and VS Code |
| 9 | `64c4095e72` | P1 | X1 | L2 | Keep, cache and report module repository read failures | Report repository read attempts without inferring dependency failures |
| 10 | `bbc64b2dbb` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Clarify tooling contracts and isolate partial AST helpers |
| 11 | `8898d093fc` | P1 | X1 | L2 | Keep, cache and report module repository read failures | Keep unchanged repository read failures cached until file metadata changes |
| 12 | `b4c779d3ca` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Verify compiler output without binary AST dependencies |
| 13 | `bba2e970d9` | P4 | X5 | L1, L2 | Isolate the LSP test workers and split them into tiers | Isolate parallel LSP test workers and keep CI and lint checks clean |
| 14 | `f5f2512a02` | P7 | X5 | L6 | — | Verify the LSP4IJ APIs the plugin uses, and prepare the runIde sandbox |
| 15 | `8b715e55be` | P2 | X2 | L2 | Document compiler support for the language server | Document compiler support for the language server |
| 16 | `44c62fbb75` | P6 | — | L4 | Rename guards and proofs | Guard code actions and renames at synthetic bodies and locked library sources |
| 17 | `46796d8097` | P7 | — | L6 | — | Restart editor-owned language servers from a project-scoped CLI |
| 18 | `61fadd0dce` | P3 | X3 | L2 | Group source bindings and clean up the compiler AST | Group source bindings, clean up the compiler AST and share duplicated code |
| 19 | `37e215dac1` | P1 | X1 | L2 | Require explicit error listeners, separate reporting from abort policy | Route repository and runtime reports through error listeners |
| 20 | `2f6491f796` | P9 | X4 | L8 | Build and run with the embedded compiler, the default build mode | Build and run with the embedded compiler in the server and both editors |
| 21 | `6e721716d6` | P13 | X5 | L10 | The lang documentation | Rename the compiler guide and testing documents, and correct stale documentation |
| 22 | `7eb9dfae0b` | P12 | — | L10 | Playbook cases added after the catalog | Cover embedded build, run, debug launches and the adapter chooser in the shared playbook |
| 23 | `81ae9c0a9d` | P4 | — | L1, L2 | Keep documents current and the server responsive | Keep documents current and the server responsive, and name its own diagnostics |
| 24 | `7b35f2f0f2` | P4 | — | L1, L2 | — | Stop advertising features that do not work, and warn when Tree-sitter falls back to the Mock adapter |
| 25 | `f3c95042e1` | P9 | — | L8 | Run the editor's text unsaved, with console input | Let embedded runs read console input in both editors |
| 26 | `ea1a023d73` | P9 | — | L8 | Reuse unchanged modules, rebuild when files change while compiling | Build the editor's snapshot and reuse unchanged modules in embedded builds |
| 27 | `2ceadf8e8e` | P9 | X4 | L8 | Build and run with the embedded compiler, the default build mode | Make embedded the default build mode, chosen per editor |
| 28 | `6836afe32f` | P4 | — | L1, L2 | Keep documents current and the server responsive | Judge file events against a running analysis and apply them in order |
| 29 | `aee3c7ac7d` | P9 | — | L8 | Supervised execution workers | Run programs side by side in supervised execution workers |
| 30 | `c34f3f32ed` | P9 | X4 | L8 | — | Find entry methods through the module's type and pass them with their arguments |
| 31 | `52f38e7ed6` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Keep indentation while typing, and lay out switches as the XDK does |
| 32 | `a7b536d555` | P7 | — | L6 | — | Read in cancellable read actions where a long read could freeze IntelliJ |
| 33 | `9672cebd6e` | P9 | X4 | L8 | Supervised execution workers | Fix two close races in embedded runs and cover the embedding API's runs |
| 34 | `d5de1fac83` | P9 | X4 | L8 | Run the editor's text unsaved, with console input | Build and run the editor's text unsaved, and report why a run cannot start |
| 35 | `78eb7b0ab1` | P4 | X3, X5 | L1, L2 | Style and concurrency fixes of the new classes | Declare fields first and use plain names in the new classes |
| 36 | `dd980cc361` | P4 | — | L1, L2 | Integrate compiler-backed language support (split by package, see below) | Remove the document-color prototype |
| 37 | `042c733530` | P6 | — | L4 | Moves: rename adopted properties, widen extraction, move and rename roots | Rename adopted properties, widen extraction, and move and rename discovered roots |
| 38 | `530dd35973` | P9 | — | L8 | — | Show a Run icon in IntelliJ's gutter, and build a generated project with real Gradle |
| 39 | `fec5c98974` | P9 | X4 | L8 | Supervised execution workers | End runs and workers cleanly, and measure them without waiting for the collector |
| 40 | `2140fd280e` | P7 | — | L6 | — | Cancel IntelliJ requests whose connection ends |
| 41 | `72a1f61691` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Stop the lexer at a source's end and keep diagnostics that only look like duplicates |
| 42 | `d1a74db635` | P4 | X3, X5 | L1 | Keep the build's jars whole and fail on compiler warnings | Keep the build's jars whole and its test runs focused |
| 43 | `ed2772ee7f` | P12 | X5 | L10 | — | Take LSP4IJ from a Marketplace channel, and keep the playbooks' checks and roots clean |
| 44 | `801398e567` | P4 | — | L1 | Style and concurrency fixes of the new classes | Synchronize the semantic token history that concurrent queries share |
| 45 | `993aef066e` | P11 | — | L5 | — | Keep moved module containers as missing inputs, and stop refetching library documents |
| 46 | `976d843566` | P10 | X4 | L9 | Debug through the language server | Debug programs from VS Code and IntelliJ through the language server |
| 47 | `173bf16ca2` | P10 | X4 | L9 | — | Show a stopped frame's variables, and step over, into and out of calls |
| 48 | `bf2bae739d` | P10 | X4 | L9 | Stop at exceptions, pause, stop on entry | Stop at exceptions, pause a running program, and stop on entry |
| 49 | `f3de305f6d` | P10 | X4 | L9 | — | Evaluate watches and hovers on paths in a stopped frame |
| 50 | `59494df61d` | P10 | X4 | L9 | Conditional breakpoints, hit counts, logpoints | Conditional breakpoints, hit counts, logpoints and exception classes |
| 51 | `8bdbfd30f1` | P10 | X4 | L9 | — | Evaluate expressions with operators without running the program's code |
| 52 | `a5b1ef18f7` | P10 | X4 | L9 | — | Leave the runner's frames out of the debugger's stacks and traces |
| 53 | `4a807125b6` | P10 | X4 | L9 | — | Run code typed in the Debug Console on the stopped fiber |
| 54 | `3bf0b92dee` | P10 | — | L9 | — | Stop at the program's first line from IntelliJ's configuration |
| 55 | `d9c25952de` | P10 | X4 | L9 | Lazy properties and their time limit | Lazy properties, hexadecimal values, paged arrays, Set Value, completions |
| 56 | `02aaf4e0cf` | P10 | — | L9 | — | Place breakpoints on the lines a debugged program was built from |
| 57 | `33bb125024` | P9 | X4 | L8 | Supervised execution workers | Soak runs and debug sessions on one worker, and let finished runtimes go |
| 58 | `65038e03d1` | P12 | — | L10 | Playbook cases added after the catalog | Check Run to Cursor in both editors |
| 59 | `3acabe6d19` | P10 | X4 | L9 | — | Show library frames in their bundled source, every fiber, and modules |
| 60 | `bdf561781f` | P10 | X4 | L9 | — | Step into a chosen call of the stopped line |
| 61 | `5458441cf9` | P10 | X4 | L9 | — | Stop where a method of a name is entered |
| 62 | `934560e4c4` | P10 | X4 | L9 | Restart a stopped frame | Restart a stopped frame, which its caller then calls again |
| 63 | `1c95d8e257` | P10 | X4 | L9 | — | Stop once a watched field of an object has changed |
| 64 | `0fd557c9a6` | P12 | — | L10 | Playbook cases added after the catalog | Check Reset Frame and function breakpoints in IntelliJ, for LSP4IJ's fixes |
| 65 | `b706dee43a` | P10 | — | L9 | — | Answer inline values with the stopped method's variables |
| 66 | `fedb398c8f` | P12 | — | L10 | Playbook cases added after the catalog | Check data breakpoints, Pause, exception filters and loaded sources in IntelliJ |
| 67 | `685a5713f4` | P12 | — | L10 | Playbook cases added after the catalog | Check a document link's Ctrl+Click in IntelliJ's X131 |
| 68 | `b21307431f` | P13 | — | L10 | The lang documentation | Drop the references to documents and plans this branch does not carry |
| 69 | `a20fcdfa8f` | P13 | — | L10 | The lang documentation | Describe debugging, and the run changes, in the server and editor READMEs |
| 70 | `13d8f03a77` | P6 | — | L4 | Rename guards and proofs | Prove a rename past a register the semantic model cannot place |
| 71 | `51631793ad` | P8 | — | L7 | Fold into the extension's client commit | Drop the startup workarounds that vscode-languageclient 11.0.0 makes unneeded |
| 72 | `2a2ffd6f22` | P10 | — | L9 | Debug through the language server | Send a step's response before the stop where the step ends |
| 73 | `872c578032` | P6 | — | L4 | — | Inline every use of a private member and remove it |
| 74 | `6a0bdfc561` | P12 | — | L10 | — | Apply X103's rename as a refactoring and check the member after Undo |
| 75 | `1a25615f51` | P10 | X4 | — | Stop at exceptions, pause, stop on entry | Stop at an uncaught exception that only the runner would catch |
| 76 | `8da6658695` | P6 | — | L4 | Safely delete an unused member | Safely delete an unused public or protected member |
| 77 | `5a1f5bfed5` | P8 | — | L7 | Moves in the Explorer | Apply the Ecstasy edits of an Explorer move with refactoring auto-save off |
| 78 | `bc1d2f132f` | P10 | X4 | — | Lazy properties and their time limit | Let a host give lazy variables' code longer than ON_DEMAND |
| 79 | `b1f262fe5b` | P10 | X4 | L9 | Attach the debugger to a program run with --debug, with the agent in javatools | Attach the debugger to a program run with --debug |
| 80 | `2094d343b6` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Let SessionDebuggerTest's runs show they started before it ends them |
| 81 | `9c0674dad1` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Let XdkLanguageServerTest's pending analyses publish before finish() returns |
| 82 | `aa13fa80ad` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Drop the sleeps FormattingConfigRoundTripTest takes before reading a stored reply |
| 83 | `eec7877b71` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Let two run tests check what they claim instead of how long they wait |
| 84 | `a978cfe542` | P7 | — | L6 | Document notification order (net almost zero) | Drop the change a restart's retired document synchronizer still sends |
| 85 | `863c0027ef` | P12 | — | L10 | Individual playbook case fixes | Wait for LSP4IJ to reopen X259's consumer after the restart |
| 86 | `967af341ba` | P12 | — | L10 | Individual playbook case fixes | Send X259's library edit to the old server before the restart |
| 87 | `ac376c8ed8` | P12 | — | L10 | Individual playbook case fixes | Wait for X257's Invoked request to reach the LSP console |
| 88 | `556d3cdf16` | P12 | — | L10 | Individual playbook case fixes | Reopen a popup under inspection after the IDE was deactivated |
| 89 | `21687436d4` | P10 | — | L9 | A library frame's source in a folder the VFS has not seen (net almost zero) | Let the VFS find a library frame's source before LSP4IJ reads the frames |
| 90 | `ce70eb0171` | P12 | — | L10 | The playbook container and the IDE it drives | Run the IntelliJ playbook in a Linux container on a virtual display |
| 91 | `ac2a6b1daa` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Let two SessionDebuggerTest cases check what their sleeps waited for |
| 92 | `ab43757b97` | P4 | — | L1 | Keep documents current and the server responsive | Analyze again an open document whose analysis was retired without a replacement |
| 93 | `52399b871a` | P12 | — | L10 | Diagnostics waits accept only a final report for the current text | Let the playbooks' diagnostics waits accept only a report for the current text |
| 94 | `2617608c1e` | P12 | — | L10 | The playbook container and the IDE it drives | Fix the container's IntelliJ playbook runs: a user, an init process, JDK 25 and mavenLocal |
| 95 | `ed760347a4` | P4 | — | L1, L2 | Style and concurrency fixes of the new classes | Spell XtcTextDocumentService's analyze and analyzeOne the American way |
| 96 | `890363ebdd` | P10 | X4 | L9 | Debug Gradle-mode and command-line runs | Debug Gradle-mode runs in VS Code and IntelliJ |
| 97 | `ae300e3928` | P4 | — | L1, L2 | Keep the build's jars whole and fail on compiler warnings | Fail the lang build on compiler warnings, and fix the ten it had |
| 98 | `07fd2cafb9` | P9 | X4 | — | Gradle plugin fixes | Don't reuse a module compiled in another copy of the project |
| 99 | `3fb7a479a7` | P7 | — | L6 | — | Keep the language server running while a run or debug session uses it |
| 100 | `e80df0f044` | P12 | X5 | L10 | The playbook container and the IDE it drives | Run the editor playbooks in the container from Gradle, with any engine |
| 101 | `4ac2a8febc` | P10 | X4 | L9 | — | Continue, step or pause one fiber while the others stay stopped |
| 102 | `aaf49911d2` | P5 | — | L3 | — | Link a local's ranges when the caret is just after its name |
| 103 | `8e83126ae3` | P10 | X4 | — | — | Test that a part of a value's variables from past its end is empty |
| 104 | `619d346059` | P10 | — | L9 | Debug Gradle-mode and command-line runs | Debug a command-line run: xtc run runs the program, which connects |
| 105 | `b1672bb11f` | P10 | X4 | L9 | Attach the debugger to a program run with --debug, with the agent in javatools | Move the debugger agent into javatools, with the protocol as records |
| 106 | `7bfcdbcbeb` | P10 | — | L9 | — | Keep a debugged task's last output, and X325's queued fiber |
| 107 | `80490b56df` | P9 | X4 | L8 | xtc deduction of a project's modules and its test module | Let deduction find a named module in src/main/x beside other sources |
| 108 | `b94851c0aa` | P9 | — | L8 | Run and debug a module's xunit tests, reported as xunit's JSON events | Run and debug a module's xunit tests from the editors, embedded |
| 109 | `4bc6b7377c` | P4 | — | L2 | Style and concurrency fixes of the new classes | Compile a closure as a fold, without mutable accumulators |
| 110 | `082c1cc156` | P9 | — | L8 | IntelliJ's test console: run, debug, rerun failed tests | Run and debug Ecstasy tests from IntelliJ, in its test console |
| 111 | `e1c94b30db` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run and debug tests in Gradle and command-line mode, from both editors |
| 112 | `c2d13c4128` | P9 | — | L8 | Run and debug a module's xunit tests, reported as xunit's JSON events | Report tests as xunit's own JSON events, which the language server reads once |
| 113 | `5f233c49f4` | P9 | — | L8 | Supervised execution workers | Lift the lazy-value time limit for the embedded execution tests' worker |
| 114 | `f30177567d` | P10 | X4 | — | Attach the debugger to a program run with --debug, with the agent in javatools | Debug with the agent jar's provider by its name, and javatools' own without one |
| 115 | `e50b4e470d` | P2 | X2 | L2 | Expose compilation-owned syntax and resolved semantic facts | Keep the doc comments of properties and methods on their structures |
| 116 | `5a7fb7a5eb` | P10 | X4 | L9 | Describe debugging in the READMEs | Describe the debugger's attach and R9-R12 features in the READMEs |
| 117 | `0a282d559d` | P9 | X4 | L8 | Describe running and testing in the READMEs | Describe running and debugging tests from both editors in the READMEs |
| 118 | `cd12833ef7` | P12 | — | L10 | Playbook documentation | Give the playbook catalog's size as its 342 cases everywhere |
| 119 | `252ed38779` | P8 | — | L7 | — | List every VS Code command in the extension README, by its own title |
| 120 | `521fc495ed` | P13 | — | L10 | The lang documentation | Fix lang/README's task paths, versions and feature summary |
| 121 | `d88571bb10` | P9 | — | L8 | Describe running and testing in the READMEs | List the editors' test, attach and debug-task sources, and when xtc is needed |
| 122 | `467e6e0c1f` | P12 | — | L10 | Playbook documentation | Point the playbook instructions at the playbook container |
| 123 | `7f1896b1ba` | P13 | X5 | L10 | The lang documentation | Use American spelling in the shippable docs |
| 124 | `427acba625` | P13 | — | L10 | The lang documentation | Name testing in the embedded build and run index entry |
| 125 | `d3d7c330ea` | P13 | X5 | L10 | The lang documentation | Name the editors' UI as it reads, Ecstasy, where the docs said XTC |
| 126 | `39c66c5ca7` | P13 | — | L10 | The lang documentation | Call the server and the IntelliJ plugin by their names in the lang docs |
| 127 | `d2c258e130` | P12 | — | L10 | Playbook documentation | List the test and debug-task messages and a test row in the playbook's 18a |
| 128 | `4735f0b06a` | P13 | — | L10 | The lang documentation | Say that every adapter needs Java 25 in editor-setup.md |
| 129 | `d4bb37d06e` | P10 | X4 | — | Describe debugging in the READMEs | Name javatools' debugger, agent and provider in its README |
| 130 | `23d13e4265` | P7 | — | L6 | — | Give IntelliJ's missing breakpoint pass count its own LSP4IJ fix |
| 131 | `abb73ead24` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Complete a member access typed at the end of a line |
| 132 | `386f82a37d` | P5 | — | L3 | Hover, inlay hint and code lens presentation fixes | Name a type by what it is when hovering its name |
| 133 | `d173f089f2` | P9 | — | L8 | — | Deliver a run's events to dap-server's ProgramEvents, not a copy of it |
| 134 | `39e8b01452` | P5 | — | L3 | Completion: keywords, types of other modules with their import, method calls | Complete with the language model's keywords and built-in types |
| 135 | `2b8da31de7` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Share the formatter's empty-block skeleton and whitespace edits |
| 136 | `afadabc874` | P7 | — | L6 | — | Build an embedded run's process handler in one place |
| 137 | `8609525aba` | P4 | — | L1, L2 | Style and concurrency fixes of the new classes | Name the properties that hold behavior or mutable state in camel case |
| 138 | `5cbb0cccf7` | P4 | X5 | L1, L2 | Isolate the LSP test workers and split them into tiers | Split the LSP tests into a fast default tier and complete runs |
| 139 | `cca43cd48f` | P7 | — | L6 | Code Style page and live templates | Give Ecstasy its Code Style settings page |
| 140 | `882b0dbc1f` | P7 | — | L6 | Code Style page and live templates | Load the Ecstasy live templates, and offer them in Ecstasy files only |
| 141 | `d51020a7cc` | P10 | X4 | — | — | Debug a program that has an interface |
| 142 | `82e2ff4abe` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Lift SessionDebuggerTest's time limit to an hour |
| 143 | `33e7f541bf` | P4 | X5 | — | Isolate the LSP test workers and split them into tiers | Let the compiler-consumer gate accept the default tier's later cases |
| 144 | `ec827498bb` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Complete a member with the cursor right after its dot |
| 145 | `0e3fa52c93` | P6 | — | L4 | Quick fixes: a const with toString, Create class, declared action kinds | Offer code actions in a module that has a const with a toString |
| 146 | `27ba1961ff` | P12 | X5 | L10 | The playbook container and the IDE it drives | Queue playbook container runs on one machine lock, each with its own export |
| 147 | `5b8a96a5fc` | P12 | — | L10 | The playbook container and the IDE it drives | Start the playbook's IDE from one place, without the plugins it does not use |
| 148 | `d9c1ba5f62` | P12 | X5 | L10 | Detect hangs, not slowness | Let tests wait for a hang only, not for a fast machine |
| 149 | `a37cc0d0cb` | P10 | — | L9 | Debug Gradle-mode and command-line runs | Wait for configurationDone before a debug session starts its program |
| 150 | `03d9eb82ee` | P12 | — | L10 | The IntelliJ tour, its recording and video | Record a tour of the IntelliJ plugin on a card game, checking what it shows |
| 151 | `e4dd1ace51` | P11 | X2 | L5 | — | Show a library declaration's doc comment in hover, from its source |
| 152 | `3df66d8850` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Give Ecstasy files a PSI of the Ecstasy language |
| 153 | `346ed7823f` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Close a block that Enter opens after a { in an Ecstasy file |
| 154 | `0527ad513d` | P7 | — | L6 | — | Remove unused imports with Organize imports, run from IntelliJ's Optimize Imports |
| 155 | `35a9dd2f7b` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Keep an Ecstasy file's brackets and words as plain text had them |
| 156 | `0459de8605` | P5 | — | L3 | Hover, inlay hint and code lens presentation fixes | Give a constructor's finally block no references lens of its own |
| 157 | `7c1747d53c` | P5 | — | L3 | Hover, inlay hint and code lens presentation fixes | Name an inferred local's type in its hint as the source names it |
| 158 | `9c119a9963` | P9 | — | L8 | IntelliJ's test console: run, debug, rerun failed tests | Rerun only the failed Ecstasy tests from the test console |
| 159 | `868bded99a` | P10 | — | L9 | A line typed in the Debug console (net small) | Take a line typed in IntelliJ's Debug console to the debug session |
| 160 | `7de1705191` | P2 | X2 | L2 | Expose host compilation outcomes, snapshots, cancellation and cached diagnostics | Report every class's errors from an embedded compile, not only the first's |
| 161 | `a3c924428b` | P3 | X3 | L2 | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Complete names and show a call's signature where they are typed at a line's end |
| 162 | `92cf1c6012` | P5 | — | L3 | Completion: keywords, types of other modules with their import, method calls | Complete a type of another module where a statement starts, with its import |
| 163 | `5687504465` | P4 | — | L1, L2 | Style and concurrency fixes of the new classes | Copy a concurrent map's entries without failing when one goes meanwhile |
| 164 | `57e964f9ea` | P4 | — | L1 | — | Name a server's log session by the server alone, and tell a live one by its lock |
| 165 | `89120b4c57` | P7 | — | L6 | Undo of a server's edits | Undo a server's edit of one file without asking, as IntelliJ's quick fixes are |
| 166 | `f4fc7ebd65` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Make SessionDebuggerTest independent of how its threads are scheduled |
| 167 | `359e09e83a` | P6 | — | L4 | Moves: rename adopted properties, widen extraction, move and rename roots | Import a moved type where its new package's name is a property |
| 168 | `df429cbdd8` | P6 | — | L4 | Extract statements | Extract statements that use an injected local, passing its value |
| 169 | `82f20b30d5` | P10 | X4 | — | — | Keep earlier debugger stops out of a clock alarm set for a given time |
| 170 | `cd2fc5be23` | P9 | X4 | — | Runtime: report a dropped Future callback and a failed service shutdown | Report a Future callback that throws or that a terminated service drops |
| 171 | `5c21c16ed6` | P6 | — | L4 | Prove code actions with incremental compiles | Prove only the code actions a request asks for, and share a revision's proofs |
| 172 | `cd506a2a62` | P4 | — | L1 | — | Keep the execution trace's events out of stderr and server.log |
| 173 | `9775184bfa` | P4 | — | L2 | — | Let one source that discovery cannot read cost only itself |
| 174 | `d48522e5f1` | P10 | X4 | — | — | Let a debugger condition name an enum value by its enumeration |
| 175 | `e88a4e9aec` | P12 | — | L10 | Individual playbook case fixes | Give X145 a reference search that waits until it is canceled |
| 176 | `3dfab4a43e` | P6 | — | L4 | Quick fixes: a const with toString, Create class, declared action kinds | Offer Create class for the diagnostic of a statement that constructs it |
| 177 | `7f5509e44c` | P6 | — | L4 | Extract statements | Extract statements from a selection of whole lines |
| 178 | `1252138fdb` | P9 | X4 | L8 | xtc deduction of a project's modules and its test module | Let xtc test, run and build take a project's test module with its modules |
| 179 | `066c209b31` | P9 | — | L8 | Build and run with the embedded compiler, the default build mode | Build a Gradle-imported project embedded in embedded mode |
| 180 | `5924c32b00` | P4 | — | L2 | — | Keep a project's module, source and library order the same in every JVM |
| 181 | `87491f1a60` | P7 | — | L6 | Held edits before completion and signature help (net small) | Send LSP4IJ's held edits before it asks for completions or a call's signature |
| 182 | `f1845fcbeb` | P7 | — | L6 | The Ecstasy PSI and typing in an Ecstasy file | Indent the rest of a line that Enter moves into the block it opens |
| 183 | `716b636580` | P10 | — | L9 | Conditional breakpoints, hit counts, logpoints | Say on the debug console why a breakpoint's condition cannot be evaluated |
| 184 | `1018251a71` | P4 | — | L1, L2 | Keep documents current and the server responsive | Answer requests that a restarted client sends while it opens its files again |
| 185 | `106f664f14` | P5 | — | L3 | Completion: keywords, types of other modules with their import, method calls | Insert a method's call when its completion is chosen |
| 186 | `9ab1507b34` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Answer on-type formatting without waiting for the change to compile |
| 187 | `1a9ae21b24` | P12 | — | L10 | — | Check that Debug of Current File launches an Ecstasy configuration |
| 188 | `686f348544` | P9 | — | L8 | — | Report a stopped run's end without the failure its stop causes |
| 189 | `bbe9645259` | P12 | — | L10 | — | Check 7a.9 against the compiler's error budget, which the server keeps |
| 190 | `b941d56c7e` | P12 | — | L10 | — | Run the VS Code playbook after the extension suite, not with it |
| 191 | `cd0f747923` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Get a closed file's errors to IntelliJ from the server's workspace report |
| 192 | `65ef75e75d` | P6 | — | L4 | Prove code actions with incremental compiles | Prove a code action by compiling only the modules its edit reaches |
| 193 | `b789640acf` | P6 | — | L4 | Prove code actions with incremental compiles | Start a revision's code action compile from the previous one's, and log its cost |
| 194 | `38d0b89aad` | P12 | X5 | L10 | Detect hangs, not slowness | Find a test's hang by the CPU it stops using, not by an hour on the clock |
| 195 | `d164715259` | P10 | — | L9 | — | Show a stopped run as stopped, without what its stop made it print |
| 196 | `244428f018` | P2 | X2 | — | A spare key per thread in the hasher map | Give each thread its own spare key for a hasher map's lookups |
| 197 | `a721a46a7b` | P10 | — | L9 | Physical expression fragments (net small) | Make the debugger's expression fragment physical, which ends a paused session's daemon loop |
| 198 | `6af29a7d5c` | P9 | X4 | L8 | Runtime: report a dropped Future callback and a failed service shutdown | Complete a service's shutdown however it goes, and report its failure |
| 199 | `966bdab55a` | P9 | X4 | L8 | — | Report a test that throws other than by failing an assertion as aborted, keep its later exceptions, and count skipped tests |
| 200 | `7384b6b397` | P12 | — | L10 | — | Count the code actions at the tour's unused import and unused local |
| 201 | `598786a091` | P4 | — | L1, L2 | Workspace diagnostic pulls | Answer an idle client's workspace pull of an unchanged graph without a job |
| 202 | `da57385aab` | P9 | — | L8 | IntelliJ's test console: run, debug, rerun failed tests | Show Rerun Failed Tests on an IntelliJ test run |
| 203 | `3b773e9b20` | P6 | — | L4 | No code action budget (drop all three) | Wait for LSP4IJ's automatic code action answers only a budget |
| 204 | `260e81466e` | P9 | X4 | — | Gradle plugin fixes | Run testXtc whenever a tool reads its test report, never from the cache |
| 205 | `a91a76b601` | P6 | — | L4 | Prove code actions with incremental compiles | Keep the compiles of the modules that depend on an edited one whose API stayed |
| 206 | `0084911524` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Run every test module's tests at once in IntelliJ: Run 'All Ecstasy Tests' |
| 207 | `5aaeb6cf3f` | P7 | — | L6 | Light test fixes | Keep each light test's stub server and wrappers to that test |
| 208 | `99769b71ea` | P4 | — | L1 | Report what the server is still doing | Say which requests the language server is still answering, and which diagnostics it has still to report |
| 209 | `173ca88fd5` | P7 | — | L6 | Light test fixes | Tag the light tests' workarounds of two LSP4IJ gaps |
| 210 | `281cd23806` | P4 | — | L1, L2 | Workspace diagnostic pulls | List a closed test module's tests from the workspace pull's compile |
| 211 | `b6ca119914` | P6 | — | L4 | Quick fixes: a const with toString, Create class, declared action kinds | Declare the code action kinds the language server's actions have |
| 212 | `b475d016f0` | P7 | — | L6 | Undo of a server's edits | Ask the server for no edit of a rename that Undo makes, and report a stale refactoring without a dialog |
| 213 | `fbf2261c3e` | P7 | — | L6 | Undo of a server's edits | Test that Undo takes a resolved code action's edit of one file back without asking |
| 214 | `9dd2a6e37d` | P6 | — | L4 | Safely delete an unused member | Safely delete a member whose body has an annotation, as an injected local |
| 215 | `46f6deca4d` | P10 | X4 | L9 | Restart a stopped frame | Restart a frame whose fiber ran code in its stop |
| 216 | `431df77fec` | P9 | — | L8 | — | End the tests of the modules a stopped VS Code test run did not reach |
| 217 | `fcf9e718c8` | P8 | — | L7 | Extension build: clean out/, dev tool advisories | Compile the VS Code extension's TypeScript into an empty out/ |
| 218 | `4a58f6535e` | P11 | — | L5 | Library copies: no diagnostics, compiled on their own | Report no diagnostics for a library source's read-only copy |
| 219 | `d9581ac01b` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Offer Run 'All Ecstasy Tests' before Gradle's Tests in on Ecstasy-only test sources |
| 220 | `29085177c3` | P6 | — | L4 | No code action budget (drop all three) | Ask the language server for full code action answers again, not ones within a budget, in IntelliJ |
| 221 | `c7c0e9bdb8` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Put the embedded build's errors in the Problems window's Project Errors |
| 222 | `d723c92ae0` | P7 | — | L6 | Completion item documentation on Ctrl+Q (net small) | Show a completion item's documentation on Ctrl+Q in IntelliJ, from its resolve |
| 223 | `803dcdae9d` | P7 | — | L6 | Undo of a server's edits | Check that Ctrl+Z's Undo action takes a resolved code action's edit back |
| 224 | `5829139388` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Find Run All Ecstasy Tests' existing configuration, not make "(1)" of it |
| 225 | `f1853d78e7` | P10 | — | L9 | Run to Cursor's breakpoint (net small) | Keep Run to Cursor's temporary breakpoint until the program stops, in IntelliJ |
| 226 | `f98e0962f1` | P4 | — | L1 | Report what the server is still doing | Answer xtc/busy with the server's open requests and its compiler's jobs |
| 227 | `c8e9ea9f21` | P12 | — | L10 | The IntelliJ tour, its recording and video | Record a playbook run's screen as video in the container |
| 228 | `43492f08a1` | P12 | — | L10 | The IntelliJ tour, its recording and video | Delete a playbook run's IDE folder once its logs are copied, in the container |
| 229 | `b7323233ba` | P12 | — | L10 | The IntelliJ tour, its recording and video | Check the plugin's features through the IntelliJ tour, and detect its hangs from the IDE's state |
| 230 | `d0072c09b6` | P12 | — | L10 | The IntelliJ tour, its recording and video | Compose the tours' video from their recorded clips, each step from a run where it passed |
| 231 | `bdc82eb9dc` | P10 | — | L9 | VS Code breakpoints and F5 | Let VS Code set breakpoints in Ecstasy files |
| 232 | `ba4531cc60` | P10 | — | L9 | VS Code breakpoints and F5 | Debug the module of a class's file with F5 |
| 233 | `3fe9faf4dc` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Pass a run task's args in Gradle and command-line mode |
| 234 | `8c3e744986` | P8 | — | L7 | — | Trace the language server's messages when xtc.trace.server says so |
| 235 | `ed2063c186` | P5 | — | L3 | — | Fold comments and runs of imports with the compiler adapter |
| 236 | `36e9347d3e` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run the editor's module from its Run button and context menu |
| 237 | `da676165ee` | P4 | — | L1 | Workspace diagnostic pulls | Clear a deleted file's diagnostics in the next workspace pull |
| 238 | `541b9e18b2` | P8 | — | L7 | Moves in the Explorer | Say when a move leaves the uses of its sources as they were |
| 239 | `68b46b094a` | P9 | — | L8 | Report the embedded runs the server tracks | Say how many embedded runs the server tracks, and where a test is |
| 240 | `09ee1ea3af` | P12 | — | L10 | Diagnostics waits accept only a final report for the current text | Fail the playbooks' diagnostics waits once their reports are final |
| 241 | `36c04dcdd8` | P12 | — | L10 | Playbook cases added after the catalog | Add playbook cases X342-X349 for xunit tests, in both editors |
| 242 | `0fe76c235b` | P12 | — | L10 | The IntelliJ tour, its recording and video | Give a VS Code tour's run its screen recording, and every run only its own, in the container |
| 243 | `41ca260438` | P12 | — | L10 | The VS Code tour | Record a tour of the VS Code extension that checks what it shows |
| 244 | `846b0703c3` | P9 | X4 | — | Gradle plugin fixes | Drop XtcRunConfigurationTest's redundant casts to TaskOutputsInternal |
| 245 | `dd39a7f1e5` | P7 | — | L6 | Completion item documentation on Ctrl+Q (net small) | Give a completion item's resolved documentation to Ctrl+Q through public API only, in IntelliJ |
| 246 | `c4654af14e` | P6 | — | L4 | Prove code actions with incremental compiles | Keep the compiles of modules that compiled when only private declarations move |
| 247 | `1acc50cfcb` | P12 | — | L10 | — | Expect the card game's Hand to keep heading when Safe delete removes display |
| 248 | `c4c0140283` | P4 | — | L1 | Workspace diagnostic pulls | Clear a removed file's report once in workspace pulls that name its result ID |
| 249 | `8ad0cd2344` | P11 | — | L5 | Library copies: no diagnostics, compiled on their own | Compile a library source's copy on its own even once a compile has named it |
| 250 | `381e5c6707` | P8 | — | L7 | Moves in the Explorer | Ask the server again for a move's edits when a change overtook its answer |
| 251 | `0629c922f9` | P12 | — | L10 | The VS Code tour | Make the VS Code tour pass as one whole run, unrecorded |
| 252 | `db052bc1af` | P12 | — | L10 | IntelliJ tour step fixes | Press the keymap's own Undo key in the IntelliJ tour |
| 253 | `db70db3729` | P12 | — | L10 | IntelliJ tour step fixes | Undo in the IntelliJ tour from the editor as the change left it |
| 254 | `3fc0975ae6` | P7 | — | L6 | Undo of a server's edits | Ask before Undo takes back a rename or move that changed several files |
| 255 | `e8c51e16c1` | P12 | — | L10 | IntelliJ tour step fixes | Answer Undo's question in the IntelliJ tour and playbook as it offers |
| 256 | `d9ac7e5b90` | P12 | — | L10 | IntelliJ tour step fixes | Rename a method of four files in the IntelliJ tour, and show Undo's question |
| 257 | `6906f4a24d` | P12 | — | L10 | The VS Code tour | Rename cardMatches across four files in the VS Code tour, undone by Ctrl+Z |
| 258 | `c2f6314788` | P12 | — | L10 | The VS Code tour | Check in the VS Code tour that Ctrl+Z takes a quick fix back whole |
| 259 | `ffc9c38338` | P12 | — | L10 | The VS Code tour | Show the VS Code tour's Undo of the four-file rename as steps |
| 260 | `bfe4f8b065` | P12 | — | L10 | IntelliJ tour step fixes | Wait in the IntelliJ tour for Go to symbol's popup to close, and never fill a file's editor |
| 261 | `1046516ee8` | P4 | — | L1 | — | Keep prepareLibraryPlaybook's JVM to SLF4J's warnings |
| 262 | `8a579a8790` | P12 | — | L10 | The IntelliJ tour, its recording and video | Print the IntelliJ tour's progress in the build's output, step by step |
| 263 | `09f8b0f0bd` | P12 | — | L10 | — | Print both compiler playbooks' progress per case in the build's output |
| 264 | `ba043cd346` | P12 | — | L10 | The IntelliJ tour, its recording and video | Report the written video's real length from the tour composer |
| 265 | `f81afef35e` | P12 | — | L10 | Detect hangs, not slowness | Fail the debugger probe's waits when nothing is in progress for a minute |
| 266 | `026bb7a1dd` | P4 | — | L1, L2 | Integrate compiler-backed language support (split by package, see below) | Remove the unused xtc/runnableTargets request |
| 267 | `13b8e81845` | P11 | — | L5 | Navigate the XDK's library sources | Answer hover and Go to Definition in a library copy that the debugger opens |
| 268 | `d1b84cc617` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Offer Run All Ecstasy Tests beside Gradle's Tests in on mixed test folders |
| 269 | `dcfdd848e2` | P9 | — | L8 | Reuse unchanged modules, rebuild when files change while compiling | Compile a run's embedded build again when its files change on disk as it compiles |
| 270 | `d11d515a8a` | P12 | — | L10 | IntelliJ tour step fixes | Wait in the IntelliJ tour for the new server's didOpen before File Structure |
| 271 | `d16a018d28` | P12 | — | L10 | The VS Code tour | Wait in the VS Code tour for the $xtc problem matcher's error after a failed build |
| 272 | `e2ccd8a299` | P8 | — | L7 | Extension build: clean out/, dev tool advisories | Upgrade the VS Code extension's npm dev tools past the MSAL, glob and minimatch advisories |
| 273 | `4054d4b6d9` | P13 | X5 | L10 | Packaging tasks and build defaults | Add IDE plugin packaging and install tasks, and quiet vsce's file tree |
| 274 | `f229680f14` | P11 | — | L5 | Navigate the XDK's library sources | Navigate the XDK's library sources: definitions from their names, frames at their methods |
| 275 | `ece48b01d1` | P11 | — | L5 | Temporary directories and their locks | Delete the language server's temporary directories once no server needs them |
| 276 | `a42ef8bb0e` | P12 | — | L10 | The IntelliJ tour, its recording and video | Name the tours' video and deck after their editor, tour-intellij and tour-vscode |
| 277 | `82cff6519f` | P11 | — | L5 | Temporary directories and their locks | Keep a server directory's lock beside it, where reading the directory cannot release it |
| 278 | `cad80ca702` | P11 | — | L5 | Navigate the XDK's library sources | Compile an opened XDK source with its whole library, for navigation in all of it |
| 279 | `35e7bd0303` | P12 | X5 | — | — | Keep Python bytecode out of the repository |
| 280 | `fb9951ae01` | P11 | — | L5 | Navigate the XDK's library sources | Compile a library source's ecstasy-library content with its library, as its copy is |
| 281 | `b2e45b07b5` | P12 | — | L10 | Playbook cases added after the catalog | Add playbook case X350 for navigation inside an XDK library's source, in both editors |
| 282 | `99a985a12b` | P12 | — | L10 | Individual playbook case fixes | Wait for a fully decorated editor before the UP17 probe's decorated replacement |
| 283 | `740be76376` | P13 | — | L10 | The lang documentation | Add lang/doc/configuration.md, one reference for the lang tooling's configuration |
| 284 | `151bbb87ab` | P13 | X5 | — | Packaging tasks and build defaults | Say in AGENTS.md that gradle.properties turns the lang build flags on |
| 285 | `1522a57a9d` | P7 | — | L6 | Light test fixes | Give a document gone from the stub server's workspace report an empty report, as the real server does |
| 286 | `579effd3ae` | P12 | — | L10 | The IntelliJ tour, its recording and video | Compose recorded tours again, and write the deck to its own file, in the tour composer |
| 287 | `5b03d03524` | P12 | — | L10 | IntelliJ tour step fixes | Wait for the run widget's Debug of Current File before clicking it, in the IntelliJ tour |
| 288 | `a3d9a1b283` | P12 | — | L10 | The VS Code tour | Make .vscode before writing launch.json in the VS Code tour's Debugging, recorded or not |
| 289 | `1af43379d8` | P4 | — | L1 | Workspace diagnostic pulls | Make a test added to an open test module a new report of its own diagnostic pull |
| 290 | `b1c3df12f8` | P13 | — | L10 | The lang documentation | Correct six statements in the lang docs that the configuration reference found out of date |
| 291 | `027ea0cfd6` | P12 | — | L10 | Individual playbook case fixes | Make the UP17 probe's decorated replacement start past the highlighter tree's root |
| 292 | `ddd227a2e8` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | List a closed file's errors in IntelliJ's Project Errors without a Build, and once after one |
| 293 | `84242194fa` | P12 | — | L10 | Playbook cases added after the catalog | Check IntelliJ's Project Errors in X341: a closed member's errors without a Build, once after one |
| 294 | `d329db4417` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Depend optionally on IntelliJ 2026.3's Problems view plugin, whose classes Project Errors needs |
| 295 | `f1c0a6df77` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Report the embedded build's errors to the Build window as messages to their file and line |
| 296 | `985ff2b445` | P12 | — | L10 | Playbook cases added after the catalog | Check in X341 that only the provider lists a Build's errors, and read the Build window's messages by their target |
| 297 | `28a9c52d58` | P7 | — | L6 | Light test fixes | Keep the stale instrumented classes of an older build off the plugin's unit tests |
| 298 | `a53effb270` | P4 | — | L1, L2 | Report what the server is still doing | Report the server's heap after collections and its compile queue's waits in xtc/languageServiceStatus |
| 299 | `f52d64fab4` | P7 | — | L6 | — | Run the language server on ZGC with a 1 GB soft heap limit unless its JVM options choose otherwise |
| 300 | `a4bc1f4b8c` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Tell IntelliJ of the playbook's disk changes at once, and wait for finished test results in X339 and X340 |
| 301 | `30c49c9fdc` | P4 | — | L1, L2 | Server tests that check what they claim, not how long they wait | Make the retention test's cancellations and the library content test's refresh check independent of timing |
| 302 | `b69f45dbc6` | P7 | — | L6 | Ctrl+Alt+X shortcuts: restart (R) and build mode (B) | Restart the Ecstasy language server with Ctrl+Alt+X, then R |
| 303 | `9a3e402260` | P12 | — | L10 | Individual playbook case fixes | Treat the driver's own Structure tree expansion timeout as not yet expanded |
| 304 | `1d0cab8fd3` | P8 | — | L7 | — | Give VS Code's Restart Language Server the same shortcut, Ctrl+Alt+X, then R |
| 305 | `7db15c0979` | P13 | — | L10 | The lang documentation | Point the docs' line citations at the lines today's changes moved |
| 306 | `4d46269859` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Move and rename through the playbook's probes only once IntelliJ has finished indexing |
| 307 | `359153f0b5` | P7 | — | L6 | Ctrl+Alt+X shortcuts: restart (R) and build mode (B) | Choose the Ecstasy build mode with Ctrl+Alt+X, then B, in both editors |
| 308 | `6009c23e77` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Refresh files IntelliJ has only after a case changes them on disk, not when a case reads them |
| 309 | `d87cabe7e8` | P12 | X5 | L10 | The playbook container and the IDE it drives | Drive IntelliJ 2026.3 from the playbook, while the plugin still builds against 2026.2.3 |
| 310 | `d8bb97256b` | P12 | — | L10 | Detect hangs, not slowness | Let a playbook run shorten its hang bound with -PintellijPlaybookHang |
| 311 | `e50d82e7fe` | P11 | — | L5 | Discovered modules that share a name | Keep discovered modules that share a name out of the graph, instead of failing every file |
| 312 | `c8a2f84a83` | P11 | — | L5 | The XDK's own libraries from source | Analyze the XDK's own libraries from their sources in the XVM repository, instead of the bundled XDK |
| 313 | `ba6833ac66` | P11 | — | L5 | Discovered modules that share a name | Warn of duplicate discovered module names only while the discovered graph is in use |
| 314 | `a028e1c757` | P11 | — | L5 | The XDK's own libraries from source | Replace a bundled library with any workspace module of its name, however the project is configured |
| 315 | `b4dc081543` | P13 | — | L10 | Publish previews of the editor plugins from a pull request | Publish previews of the IntelliJ plugin and VS Code extension from a pull request |
| 316 | `855604b34b` | P13 | — | L10 | Publish previews of the editor plugins from a pull request | Name the previews "Ecstasy Language Support (bleeding edge)", and warn of a trailing space in the repository URL |
| 317 | `88d8187d5b` | P13 | X5 | — | Packaging tasks and build defaults | Leave the lang build out of the root build by default again |
| 318 | `5870fb4992` | P10 | X4 | L9 | The debugger finds sources where its host names them | Let the debugger find a module's sources where the language server says |
| 319 | `a385e8aac6` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Wait in the VS Code playbook until the server has heard of a case's changes on disk |
| 320 | `065f250581` | P12 | — | L10 | Individual playbook case fixes | Ask the Structure view again when LSP4IJ before 0.30.0 keeps an edit's empty symbols |
| 321 | `9c9b2e1622` | P12 | — | L10 | Detect hangs, not slowness | Count an IntelliJ playbook case as hung after ten minutes, not an hour |
| 322 | `198502a539` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Tell IntelliJ at once of the Gradle files the compiler-import playbook cases change |
| 323 | `7f12a59266` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Wait in the IntelliJ playbook's source Move check while IntelliJ has no document of a moved file yet |
| 324 | `76a3786a0d` | P12 | — | L10 | Tell the IDE of disk changes, and wait until the server has them | Wait in the IntelliJ playbook until the server has heard of a change on disk, by its own record |
| 325 | `ec6d44f8d0` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Build against LSP4IJ 0.30.0, and format every range IntelliJ asks for |
| 326 | `73a30e402a` | P7 | — | L6 | Fold into the commits that added each workaround | Decode related diagnostic reports with LSP4IJ's adapter (UP06) |
| 327 | `305a1c02c3` | P7 | — | L6 | Fold into the commits that added each workaround | Keep explicit null settings with LSP4IJ's adapter (UP08) |
| 328 | `0a2de8f14f` | P7 | — | L6 | Fold into the commits that added each workaround | Let snippet completions insert as they are (UP18) |
| 329 | `336d1a1ca5` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Offer server save formatting in IntelliJ (UP02) |
| 330 | `626255e852` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Open bundled library sources as the server's virtual documents (UP25) |
| 331 | `c89a8275ae` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check inline completion's invocation and selection natively (UP26) |
| 332 | `0b2a67c279` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Open a document link from Ctrl+Click, and retire the replacement gates (UP52) |
| 333 | `93c74c1d06` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Run the debugger cases 0.30.0 implements in IntelliJ (UP30, UP33-UP34, UP45-UP48, UP50) |
| 334 | `8ee4979aaa` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check the exception hint, logpoints and hit conditions in IntelliJ (UP31-UP33, UP55) |
| 335 | `404fa28dfc` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Call LSP4IJ 0.30.0's APIs directly in the playbook's probe (UP34, UP45, UP46) |
| 336 | `53616f467e` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check lazy variables, hexadecimal values and paged variables in IntelliJ (UP35, UP36, UP42) |
| 337 | `cc079442ac` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check that IntelliJ rebuilds its debugger views on invalidated (UP40) |
| 338 | `a2df7f4563` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check what a chosen completion inserts in Evaluate Expression (UP37) |
| 339 | `bbcec186e8` | P7 | — | L6 | Fold into the commits that added each workaround | Use LSP4IJ's own Parameter Info for Ecstasy (UP10) |
| 340 | `fd028459aa` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ reconnect documents below a moved directory (UP19) |
| 341 | `2b14b90a54` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ batch the editor refreshes (UP27) |
| 342 | `13ac983096` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ watch the compiler roots outside the project (UP05) |
| 343 | `c2729abe56` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ resolve and apply lazy code actions (UP11) |
| 344 | `e9d8d6bb45` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ keep pull results and quick fixes (UP07) |
| 345 | `30ed74af95` | P7 | — | L6 | Document notification order (net almost zero) | Let LSP4IJ order document notifications and check server edits (UP09, UP04) |
| 346 | `da431d734c` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ's process provider own its start and stop (UP01) |
| 347 | `fd79002c65` | P5 | — | L3 | — | Send no signature parameters without their metadata |
| 348 | `d7f813590a` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ save the documents a rename changes without an editor (UP21) |
| 349 | `2970ed11ae` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check two-range formatting, Go to Symbol and inlay tooltips natively (UP54, UP59, UP60) |
| 350 | `ca448a4044` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Read a signature without parameters in the playbook |
| 351 | `2f94ab9f78` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Fix the native run's X132, X146 and X254 for LSP4IJ 0.30.0 |
| 352 | `717e6e546c` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Fix the native run's X254 for LSP4IJ 0.30.0 |
| 353 | `ab9786d019` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check X254's library view through the server |
| 354 | `b124518630` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Read X5's library target from the server until LSP4IJ connects it |
| 355 | `307769b151` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Wait for X131's Ctrl+Click resolve in the console's trace |
| 356 | `0cedd55cfe` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Review the internal LSP4IJ APIs for 0.30.0 |
| 357 | `447a17ec60` | P7 | — | L6 | — | Describe both save formatting owners in IntelliJ (UP02) |
| 358 | `6c7bc9dd6b` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Expect X20's signature without parameters in VS Code |
| 359 | `771ed0f876` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ keep a disposed language server stopped (UP76) |
| 360 | `7174b2e38d` | P10 | — | L9 | Physical expression fragments (net small) | Let LSP4IJ make the debugger's expression fragments physical (UP37) |
| 361 | `86eefe10b3` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ keep the problem mark of a file that opens or closes (UP70) |
| 362 | `08642aa436` | P10 | — | L9 | A line typed in the Debug console (net small) | Let LSP4IJ evaluate a line typed in the Debug console (UP71) |
| 363 | `9f17b83813` | P7 | — | L6 | Held edits before completion and signature help (net small) | Let LSP4IJ send the edits it holds before a request (UP73) |
| 364 | `377c440d00` | P7 | X5 | L6 | Build against LSP4IJ 0.30.1 | Build against LSP4IJ 0.30.1, which is 0.30.0's code |
| 365 | `18d4ff8193` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Expect an expression editor's fragment as an Ecstasy file, as LSP4IJ 0.30.0 makes it |
| 366 | `bb3d760470` | P10 | — | L9 | A library frame's source in a folder the VFS has not seen (net almost zero) | Let LSP4IJ find a stack frame's source in a folder the VFS has not seen (UP65) |
| 367 | `65394b54fd` | P10 | — | L9 | Run to Cursor's breakpoint (net small) | Let LSP4IJ keep Run to Cursor's breakpoint until the program stops (UP44) |
| 368 | `5b9f792c06` | P10 | — | L9 | Attach the debugger to a program run with --debug, with the agent in javatools | Attach in LSP4IJ's attach mode, with the session's own process (UP64) |
| 369 | `81ba2fcba5` | P7 | — | L6 | Completion item documentation on Ctrl+Q (net small) | Let LSP4IJ document a completion item from its resolve (UP78) |
| 370 | `f445f412af` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Ask LSP4IJ whether a file's diagnostics are still to be painted (UP75) |
| 371 | `8c7f61e6b8` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Restart with X259's change still pending, as LSP4IJ closes it cleanly (UP09) |
| 372 | `824bd2525d` | P7 | — | L6 | Fold into the commits that added each workaround | Keep the stub server's stop from throwing as a plain rule, not for LSP4IJ (UP77) |
| 373 | `92307e7c04` | P7 | — | L6 | Project Errors: a closed file's errors and the embedded build's | Let LSP4IJ pull the workspace's diagnostics for closed documents (UP69) |
| 374 | `3da8eef89e` | P6 | — | L4 | No code action budget (drop all three) | Drop the server's code action budget, which no client asks for since LSP4IJ 0.30.0 (UP74) |
| 375 | `f4a9017872` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Ask X254's definition again when the restarted server retires its analysis |
| 376 | `bb55929c9b` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Check X350 in IntelliJ through the server's library documents (UP25) |
| 377 | `845cc4720a` | P7 | — | L6 | Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | Keep ClosedRefactoringDocuments for a rename that also moves its directory (UP21, X116) |
| 378 | `7af6ffcf43` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Mark IntelliJ's X350 partial: Go to Definition doesn't navigate inside a library view |
| 379 | `8100700e45` | P13 | X5 | L10 | Packaging tasks and build defaults | Suppress UnstableApiUsage where the build still calls incubating Gradle API unsuppressed |
| 380 | `74a0ef3831` | P7 | — | L6 | Tips of the Day and Got It tooltips | Show Ecstasy tips in IntelliJ's Tip of the Day, the tips of features not yet used first |
| 381 | `12034886a2` | P8 | — | L7 | — | Add a Get Started walkthrough to the VS Code extension |
| 382 | `ed6ed235e6` | P12 | — | L10 | Individual playbook case fixes | Wait in the IntelliJ playbook until LSP4IJ's Go to request ends, and close a modal dialog a case leaves open |
| 383 | `894375b72c` | P10 | X4 | L9 | The debugger finds sources where its host names them | Find a module's sources only where the debugger's host names them, as modules no longer record where they were compiled |
| 384 | `db8d33f708` | P1 | X1 | — | Regression tests for diagnostics, embedding, cancellation and duplicate types | Add errs' regression tests for compiler diagnostics, embedding, cancellation and duplicate types |
| 385 | `52f5b3c474` | P3 | X3 | — | Expose recovery, cursor fitting and declaration analysis to compiler hosts | Ask testFit's TypeInfo of a conversion as a probe, not with the runtime's silent form |
| 386 | `6a5204690e` | P1 | X1 | — | Regression tests for diagnostics, embedding, cancellation and duplicate types | Check duplicate source types through the command line, and implicitly abstract classes, in manualTests |
| 387 | `8257cedae1` | P4 | — | L1, L2 | Integrate compiler-backed language support (split by package, see below) | Remove monikers from the language server, as neither editor uses them |
| 388 | `82306b140e` | P7 | — | L6 | Tips of the Day and Got It tooltips | Show Got It tooltips in IntelliJ when the server starts with Tree-sitter and when it stops unexpectedly |
| 389 | `d5eb0de819` | P12 | — | L10 | The VS Code tour | Step X306 only once VS Code shows the stop, and read each step's stack from after its stop |
| 390 | `1fb9d4cc62` | P12 | — | L10 | IntelliJ tour step fixes | Show the tour's first documentation after a restart at the next Ctrl+Q when the hover is late (UP82) |
| 391 | `71355efa81` | P12 | — | L10 | IntelliJ tour step fixes | Edit in the tour's kill step only once the restarted server has the file open (UP83) |
| 392 | `b14abb6eb6` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Name LSP4IJ 0.30.1 in the plugin's README and two test comments |
| 393 | `4f4c5fe04b` | P7 | — | L6 | Fold into the commits that added each workaround | Let LSP4IJ 0.30.1 outdate its cached answers, without UP14's semantic-result retirement |
| 394 | `fcf07d11d7` | P6 | — | L4 | Rename guards and proofs | Refuse a plain rename that also changes the configured source modules, and say why |
| 395 | `96759e510f` | P7 | — | L6 | Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | Say why XtcRenameHandler stays, instead of tagging it as an LSP4IJ workaround (UP04) |
| 396 | `5246a1c08f` | P10 | — | L9 | The debugger finds sources where its host names them | Name a launched module's source directory from the file the launch names it by, when the source graph lacks it |
| 397 | `8b4dd4c578` | P7 | — | L6 | Send the server a file's current text when its didOpen was older (UP83) | Send the language server a file's current text when its didOpen was older, on LSP4IJ 0.30.1 (UP83) |
| 398 | `9174405ee9` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Accept the lifecycle listener that OpenedTextRepair implements among the reviewed LSP4IJ internal APIs (UP83) |
| 399 | `db6d82079a` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Record LSP4IJ 0.30.1's IDE error for a stopped server's closed documents as known in the playbook (UP81) |
| 400 | `f19666be86` | P7 | — | L6 | Build against LSP4IJ 0.30.1 | Show an Ecstasy hover that takes LSP4IJ 0.30.1 longer than 500 ms in Quick Documentation (UP82) |
| 401 | `3feea1de03` | P10 | — | L9 | End a debug run with the exit code LSP4IJ 0.30.1 keeps (UP56) | End a debug run with the exit code LSP4IJ 0.30.1 keeps from the exited event (UP56) |
| 402 | `97ef36bcc0` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Type with linked editing on in IntelliJ's X133, now that LSP4IJ 0.30.1 has it (UP53) |
| 403 | `5a21c0b5c8` | P12 | — | L10 | IntelliJ tour step fixes | Check that one server comes back when the tour kills the server's process (UP72) |
| 404 | `46e12add00` | P12 | — | L10 | IntelliJ tour step fixes | Show the tour's LSP4IJ card as what 0.30.1 brings to the IDE, not what 0.30.0 will |
| 405 | `4c79015eef` | P10 | — | L9 | The debugger finds sources where its host names them | Find a debugged module's sources in the workspace when no source graph names it |
| 406 | `9aac9aeeaf` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Build, run and debug with Gradle while the workspace's own modules replace bundled libraries |
| 407 | `ba2d4cafbe` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Tell the client each module's Gradle project from the imported build model (#774) |
| 408 | `9c469b8c45` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Run a module's Gradle tasks in its own project in IntelliJ, which reaches a composite's included builds (#774) |
| 409 | `af83307da3` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Run a module's Gradle tasks in its own project in VS Code, which reaches a composite's included builds (#774) |
| 410 | `cb67300c10` | P9 | — | L8 | Gradle tasks in each module's own project (#774) | Expect the XVM repository's Gradle-mode Run, Debug and tests to reach its included builds in manual check 18a.20 (#774) |
| 411 | `55e14ea92f` | P6 | — | L4 | Rename guards and proofs | Prove a rename in a workspace module that replaces a bundled library as the workspace's sources |
| 412 | `314bfe09c0` | P11 | — | L5 | Replaced libraries: their import candidates and their errors | Offer a replaced library's import candidates from the workspace's compiled library, not the bundle's |
| 413 | `9bebda97c9` | P11 | — | L5 | Replaced libraries: their import candidates and their errors | Say on a replaced library with errors that the server's own compiler may be older than the repository's |
| 414 | `94bde0c5c1` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Add an editor setting for whether the workspace's own modules replace bundled XDK libraries |
| 415 | `e9a3a1f9fa` | P6 | — | L4 | Rename guards and proofs | Find a text's line breaks once per comparison in a rename's proof, not once per position |
| 416 | `478186d99e` | P6 | — | L4 | Rename guards and proofs | Prove a rename where the facts cannot prove every binding, unless one spells a name the rename changes |
| 417 | `544c4b3d0c` | P6 | — | L4 | Rename guards and proofs | Refuse a rename over ecstasy's sources below a 2 GB heap, and test a rename of the workspace's ecstasy |
| 418 | `462d4f3fec` | P4 | — | L1, L2 | Time and heap logs of the server's work | Log each project query's and each compile's time and heap |
| 419 | `65cbd5f2d0` | P4 | — | L1 | Time and heap logs of the server's work | Log what the server did in each minute in which it worked, and over its session |
| 420 | `530cac78cd` | P7 | — | L6 | The language server JVM's memory setting | Choose how the language server's JVM uses memory: the JVM's default or a set maximum, or adaptive |
| 421 | `42e39c2beb` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Keep a replaced library to the workspace folder that replaces it, so a window's other projects build embedded |
| 422 | `bc2cca4f6a` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Show the embedded compiler as not available where the project's own modules replace bundled libraries |
| 423 | `470a951d2e` | P13 | — | L10 | The user guide, with screenshots from the tours | Add a user guide for the Ecstasy language tooling, with screenshots from both editor tours |
| 424 | `897182aa8a` | P7 | — | L6 | Every IntelliJ settings page under one Ecstasy node | Put every Ecstasy settings page of the IntelliJ plugin under Languages & Frameworks \| Ecstasy |
| 425 | `4197d32d1a` | P13 | — | L10 | The user guide, with screenshots from the tours | Make the user guide's screenshots from tagged tour steps, rebuilt by guide.py from any tour run |
| 426 | `3a852276ba` | P7 | — | L6 | Every IntelliJ settings page under one Ecstasy node | Fit IntelliJ's Language Service and Server Runtime pages to the Settings dialog, and show both in the user guide |
| 427 | `587bb6d8ec` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Rerun the failed tests of Run 'All Ecstasy Tests' in IntelliJ, each module's in turn with only its own |
| 428 | `7c0da864e1` | P13 | — | L10 | The user guide, with screenshots from the tours | Show IntelliJ and VS Code side by side in the user guide wherever both tours show the feature |
| 429 | `a91cbe2970` | P13 | — | L10 | The user guide, with screenshots from the tours | Move the user guide into lang/doc/user-guide, with its screenshots in images |
| 430 | `74ceb47ec0` | P10 | X4 | L9 | Lazy properties and their time limit | Let a debug launch or attach set how long evaluations and lazy values may run |
| 431 | `f3200bcc5a` | P12 | X5 | L10 | The playbook container and the IDE it drives | Say that gradle.properties leaves the lang build flags off, and pass them in the playbook container's gradle mode |
| 432 | `a56de7238c` | P9 | — | L8 | Run All Ecstasy Tests in IntelliJ | Rerun the failed tests of Run 'All Ecstasy Tests' in Gradle mode, each module's in its own project's testXtc |
| 433 | `4170dd7f46` | P13 | — | L10 | The user guide, with screenshots from the tours | Say in the user guide that embedded tests run with the server's XDK and xunit, not the build's |
| 434 | `3754bda022` | P13 | — | L10 | The user guide, with screenshots from the tours | Give testing its own chapter in the user guide: write, find, run, read, rerun, debug, build modes, troubleshooting |
| 435 | `fe4e3ca595` | P6 | — | L4 | Say what a change to a public declaration reaches outside the workspace | Say, when a rename or safe delete changes a public declaration, that modules outside the workspace are not changed |
| 436 | `5dc68eb51b` | P6 | — | L4 | Prove code actions with incremental compiles | Start a rename's proof from the revision's compile, and compile after the edit only what it reaches |
| 437 | `a16a95d0ac` | P6 | — | L4 | A client's cancellation reaches the adapter's work | Let a client's cancellation of a rename, or of xtc/build, reach the adapter's work |
| 438 | `6c5fa8dcf7` | P10 | X4 | — | Debugged stacks end at the host's fiber; failed requests say why | End a debugged program's stack at the host's fiber, also when it has moved on from its call |
| 439 | `21b90bd2b2` | P10 | — | L9 | Debugged stacks end at the host's fiber; failed requests say why | Answer a failed stack trace, scopes or exception request with its reason, not "Internal error." |
| 440 | `282b129206` | P5 | X2 | L3 | Bind more names in the semantic model | Bind a local or parameter used for its formal type, as in t1.DataType, to its declaration |
| 441 | `0fff088807` | P5 | — | L3 | Bind more names in the semantic model | Make the _ placeholder no occurrence in the semantic model |
| 442 | `5e4228efdb` | P5 | X2 | L3 | Bind more names in the semantic model | Bind the names of a method's multiple return values to the values they declare |
| 443 | `a8c5c5b867` | P5 | X2 | L3 | Bind more names in the semantic model | Bind this in a lazy property's calc() and super in a method reference to what they name |
| 444 | `05a87c4ac2` | P6 | — | L4 | Say what a change to a public declaration reaches outside the workspace | Say, when a file move or rename or a plain rename changes a public declaration, that modules outside the workspace are not changed |
| 445 | `ab871a330b` | P12 | — | L10 | Individual playbook case fixes | Give the VS Code client its own handler of the server's messages back after the playbook's CFG2 |
| 446 | `15ae9d0f13` | P12 | — | L10 | IntelliJ tour step fixes | Close the language server's messages as the IntelliJ tour restores the project, so a rename's note stays in its own frames |
| 447 | `6efaf18a86` | P11 | — | L5 | Compile only what an edit changes: declaration digests and the member-use tracker | Name the constants of an artifact's API by their index in its stripped pool, which needs none of its dependencies |
| 448 | `d9deb555ad` | P11 | — | L5 | Compile only what an edit changes: declaration digests and the member-use tracker | Take an artifact's API fingerprint from javatools' FileStructure.writeApiTo, as Gradle's builds do |
| 449 | `0c050e8d29` | P6 | — | L4 | Prove code actions with incremental compiles | After a rename's edit, compile only the modules depending on the edited ones that it can reach |
| 450 | `bbb3ef5fab` | P6 | — | L4 | A client's cancellation reaches the adapter's work | Ask an adapter's work to stop on every cancellation of a converted result, also once the result is done |
| 451 | `45cbc2d009` | P13 | — | L10 | The user guide, with screenshots from the tours | Say in the user guide what a rename doesn't change or check |
| 452 | `87c930a327` | P5 | — | L3 | Bind more names in the semantic model | Bind a primary constructor's parameter passed in an extends or incorporates clause to the property it declares |
| 453 | `500b0422ae` | P5 | X2 | L3 | Bind more names in the semantic model | Keep the initializer facts of a property declared in a loop's body, such as a static local |
| 454 | `a026997131` | P5 | — | L3 | Bind more names in the semantic model | Bind a local or parameter used as a type, as in new Pair<String, type>(), to its declaration |
| 455 | `e6cd136892` | P5 | — | L3 | Bind more names in the semantic model | Declare the names of a function type's values in the semantic model, as of its return values in a typedef |
| 456 | `c5470b09cf` | P5 | — | L3 | Bind more names in the semantic model | Bind a reserved name such as this:class in a property's accessor, as in a method of the class |
| 457 | `d26341ab12` | P5 | — | L3 | Bind more names in the semantic model | Bind this.Outer in a virtual child to ecstasy's Outer interface, the class its name spells |
| 458 | `54dd725d99` | P1 | #802 | — | Unused constructor arguments and defaults (open PR #802) | Report constructor arguments and default values that no constructor uses |
| 459 | `40921501c6` | P6 | — | L4 | Rename guards and proofs | Prove XdkRenameUnprovableTest's refusal on a binding that stays unprovable, CompileType.Element |
| 460 | `d0e92f5ca6` | P11 | X2 | — | Compile only what an edit changes: declaration digests and the member-use tracker | Digest the API of each declaration of a module apart (DeclarationDigests) |
| 461 | `dacca9b495` | P11 | — | L5 | Compile only what an edit changes: declaration digests and the member-use tracker | Compile again, after an edit, only the modules that use what it changed (member-use tracker) |
| 462 | `59faa96770` | P11 | — | L5 | Library copies: no diagnostics, compiled on their own | Keep diagnostics working when a restart opens another server's library copy again |
| 463 | `fab7e216bb` | P9 | — | L8 | Supervised execution workers | Take the execution worker's events off its standard output, onto a loopback socket of their own |
| 464 | `df15fbb7db` | P9 | — | L8 | Embedded runs with their Gradle project's xtcRun and xtcTest settings | Run embedded programs with their Gradle project's xtcRun and xtcTest settings, and say so in both editors |
| 465 | `c03495b470` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Drop TypeConstant's import of Silence.PROBE, whose only use went with getJitICType() |
| 466 | `e478ebe639` | P1 | X1 | — | Require explicit error listeners, separate reporting from abort policy | Say silent(PROBE) at each newable check of #803's JIT code, and drop the helper that chose a listener for them |
| 467 | `02c5b82a75` | P11 | X2 | — | Compile only what an edit changes: declaration digests and the member-use tracker | Link DeclarationDigests' Javadoc to XvmStructure.registerConstants, which javadoc could not find as its own |
| 468 | `dbb60db1dd` | P13 | — | L10 | The user guide, with screenshots from the tours | Tighten the user guide: one place for each fact, plainer sentences, and what a newcomer needs |
| 469 | `93af31a3a1` | P13 | — | L10 | The user guide, with screenshots from the tours | Split the user guide into a landing page, one page per chapter, and features and shortcuts pages |
| 470 | `a4b95d1439` | P12 | — | L10 | What a failing diagnostics wait saw: whole server traces and what LSP4IJ holds | Keep each language server's whole trace in playbook runs, with what each diagnostic pull answered |
| 471 | `e0aad3f3b1` | P12 | — | L10 | What a failing diagnostics wait saw: whole server traces and what LSP4IJ holds | Say in the tour's failing diagnostics waits what LSP4IJ holds, and in a popup step what could close it |
| 472 | `825108f1eb` | P7 | — | L6 | Marks that LSP4IJ made before it connected a file's document (UP86) | Take back an editor's marks that LSP4IJ made before it connected the file's document (UP86) |
| 473 | `9e0e324013` | P12 | — | L10 | IntelliJ tour step fixes | Press Ctrl+F1 in the tour's Warnings step once the edit's code lenses are in place |
| 474 | `5755ca0e85` | P13 | — | L10 | The user guide, with screenshots from the tours | Mark the user guide's keys up as keys, and the names it left plain as code |
| 475 | `25fe609431` | P13 | — | L10 | The user guide, with screenshots from the tours | Add an index of every page and section of the user guide to its landing page |
| 476 | `2d3a2a5bf1` | P13 | — | L10 | The user guide, with screenshots from the tours | Give the user guide's long sections subsections, and its index the third level |
| 477 | `5ea3f4df39` | P13 | — | L10 | The user guide, with screenshots from the tours | Box the user guide's single screenshots with their captions, as its pairs are |
| 478 | `f81c2e9d5a` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Keep the semantic model's census of the libraries as a heavy test, which fails on an unbound occurrence |
| 479 | `c9e869e244` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove an anonymous class's this and construction by the span of the type it constructs |
| 480 | `ea9588aecb` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a formal type's child, as Element in CompileType.Element, to the formal type its constraint declares |
| 481 | `1c7016d146` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove a union receiver's call of a method that the runtime implements, as a const's appendTo |
| 482 | `5da64725b9` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove a call on a union receiver whose legs share one route, as toString on a Point? |
| 483 | `8d2dfda9f4` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count the dispatch chains that hold an unproven identity in the semantic model's census |
| 484 | `e83f2c2826` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a formal type that the compiler adds to a mixin or annotation to the contribution's, as Inner in annotation Cap into Holder |
| 485 | `f155938cdd` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove the methods that the compiler merges over a union, as those of an annotation into Class \| Method |
| 486 | `831173a9f3` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count the bindings that no proof can place in the semantic model's census, and fail on one |
| 487 | `42cc150cfc` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Make the binding tests' must-stay-refused renames show that the proof refuses them, and for the reason they name |
| 488 | `bcce4036fe` | P7 | — | L6 | Marks that LSP4IJ made before it connected a file's document (UP86) | Count an unchanged diagnostic report's items from the report it names, which closes the UP86 bridge's gap |
| 489 | `a0c76bf026` | P12 | — | L10 | IntelliJ tour step fixes | Press the tour's Parameter info once the file's code lenses are in place, as the Warnings step's popup does |
| 490 | `d6cb564783` | P12 | X5 | L10 | Playbook traces: compressed, kept whole for failures and the newest pass | Compress the playbook runs' traces once a run ends, and keep whole traces only for failures and the newest passing run |
| 491 | `31d2e40900` | P4 | — | L1 | Trace less: one end per request, answers only when changed, one start and end per discovery | Trace a request and its query as a start and one end that carries the phases' times, in place of an event per phase |
| 492 | `481dc3134b` | P4 | — | L1 | Trace less: one end per request, answers only when changed, one start and end per discovery | Trace a pull's answer at DEBUG only when it differs from the document's previous one, and name related reports by count |
| 493 | `8f0635ebc0` | P4 | — | L1, L2 | Trace less: one end per request, answers only when changed, one start and end per discovery | Trace a source discovery as a start and one end with its parses' count and times, and each parse only at DEBUG |
| 494 | `c07461e566` | P11 | — | L5 | Temporary directories and their locks | Never look at a lock that this process holds, whose look releases it, and take a kind's guard one thread at a time |
| 495 | `42c152a3a5` | P7 | — | L6 | Send the server a file's current text when its didOpen was older (UP83) | Type in XtcCompletionTest's typed prefix cases once LSP4IJ has connected the file, as LSP4IJ loses an edit typed before (UP83) |
| 496 | `d5436007a4` | P12 | — | L10 | IntelliJ tour step fixes | Press Ctrl+F1 in the tour's error-message step once the edit's code lenses are in place, as the Warnings step does |
| 497 | `2d5fe19c02` | P8 | — | L7 | npm dependencies of master's #805 | Bring #805's npm changes into the VS Code extension's package.json, and its package-lock.json from npm |
| 498 | `1f413a8628` | P13 | X5 | L10 | Opt-in static analysis of lang: detekt and CPD | Add opt-in static analysis to lang: detekt over its Kotlin, and CPD over its Kotlin and TypeScript |
| 499 | `2b1d42e141` | P1 | #802 | — | Unused constructor arguments and defaults (open PR #802) | Allow contribution arguments and shorthand defaults that match the explicit constructor |
| 500 | `005e1801ee` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count in the semantic model's census what hover, definition, references and highlights miss at a name |
| 501 | `8941c120aa` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind the parameters of a constructor with a finally block, in its body and named arguments, to their declarations |
| 502 | `ed2b8bbcc5` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Declare a label as a symbol, which a break, a continue and its variable, as Loop in Loop.first, refer to |
| 503 | `6e9d831c5e` | P6 | — | L4 | Proofs the census found missing: anonymous classes, runtime-implemented and union-merged methods, Referents | Prove the Referent that the compiler adds to a property with code or a Ref annotation by its property |
| 504 | `09df8b9916` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Count in the editor's census the references whose declaration is in no source of the workspace |
| 505 | `7008241abf` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Compile the census's libraries as one workspace folder, as an editor that opens the repository does |
| 506 | `b5e43d82f6` | P7 | — | L6 | Callers that a write action interrupted in the Call Hierarchy (UP88) | Show a method's callers when a write action interrupts the Call hierarchy's wait for them (UP88) |
| 507 | `05c143f9fd` | P13 | — | L10 | Opt-in static analysis of lang: detekt and CPD | Configure lang's detekt for its style, and baseline what is left, so that a run reports only new findings |
| 508 | `5feb97e230` | P13 | — | L10 | Opt-in static analysis of lang: detekt and CPD | Find duplicated code in lang as IntelliJ's "Duplicated code fragment" inspection does, renamed copies too |
| 509 | `104b151e8c` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Keep the cause of a refused settings change, undo or range format, which detekt found swallowed |
| 510 | `3f8705e57f` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Fix detekt's small findings in the language server: an unused parameter, an empty flush, shadowed its, range loops |
| 511 | `a773d3989d` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Narrow two of the 55 catch-alls that detekt found in lang's main code, and keep the rest, which are deliberate |
| 512 | `e95e34d7a5` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the IntelliJ plugin's duplicated action and Enter-repair code: XtcProjectAction, blockSplit and repair |
| 513 | `5a4bcda780` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the language server's location requests and edit conversion, and say the semantic tokens setting once |
| 514 | `e6304d10fd` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the tree-sitter code's duplicated helpers: shorthand properties, typed declarations, a template's end |
| 515 | `a9e7a8c61f` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the compiler adapter's duplicated refactoring code: a source's plan and edit, a removal, a module's alias |
| 516 | `23d4aca6b5` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Escape a C char literal in one place in the scanner generator: escapeForC, which CCodeDsl had twice over |
| 517 | `0fd0b24251` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Build the extension's invalid-settings message once, and offer a Gradle build's Test and Clean tasks once for either build mode |
| 518 | `ae019e859d` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Share the language server's cancellation-owning future and its formatter's parenthesis search |
| 519 | `581016cdb5` | P13 | — | L10 | Static analysis fixes across lang: causes kept, catch-alls narrowed, duplicates shared | Generate TextMate's operator patterns from one list of categories, not seven copies of the same block |
| 520 | `28b030c2fc` | P7 | — | L6 | Callers that a write action interrupted in the Call Hierarchy (UP88) | Wait in XtcCallHierarchyProviderTest until LSP4IJ has connected the file, before asking for the call hierarchy |
| 521 | `0390124f18` | P1 | #802 | — | Unused constructor arguments and defaults (open PR #802) | Test that a class without constructors compiles and uses its contribution's arguments |
| 522 | `703e8a80a4` | P12 | — | L10 | The playbook container and the IDE it drives | Run as many playbook containers at once as the engine's memory holds, each slot with its own lock and work volume |
| 523 | `c07daf4c30` | P12 | — | L10 | The playbook container and the IDE it drives | Give each playbook container slot its own Gradle and Maven volumes, which two containers can't share |
| 524 | `30ca005698` | P13 | — | L10 | Opt-in static analysis of lang: detekt and CPD | Declare lang's detekt and PMD tool configurations with create(), not the delegated property Gradle 9.9 deprecates |
| 525 | `f7e630e39e` | P12 | — | L10 | The playbook container and the IDE it drives | Print, at most every two minutes, how many of a playbook run's cases have run, are left, passed and failed |
| 526 | `d778893957` | P12 | — | L10 | The playbook container and the IDE it drives | Fit playbook container runs to a smaller machine: a run's memory at most the machine's, and slots by CPUs too |
| 527 | `b2b53e1b30` | P7 | — | L6 | Installable in every JetBrains IDE: no Java dependency, Gradle optional | Make the IntelliJ plugin installable in every JetBrains IDE: no Java dependency, and Gradle only where the IDE has it |
| 528 | `ef85ba1184` | P13 | — | L10 | The user guide, with screenshots from the tours | Correct the user guide where the playbooks show it wrong, and add links and implement or override |
| 529 | `8655acc4fe` | P12 | — | L10 | Playbook documentation | Drop the retired X273-X275 from the scope that the VS Code playbook's results.json reports |
| 530 | `8b05f4707b` | P7 | — | L6 | Callers that a write action interrupted in the Call Hierarchy (UP88) | Find the plugin's Call Hierarchy browser in playbook case X39, which UP88's workaround renamed |
| 531 | `982a46ec83` | P7 | — | L6 | Installable in every JetBrains IDE: no Java dependency, Gradle optional | Name the plugin's required-dependency test as master's #810 does, with the test runner among them |
| 532 | `d9d6e73565` | P12 | — | L10 | The IntelliJ tour, its recording and video | Slow the tour videos down for a viewer to follow: clips at a third of their speed, longer holds and reading times |
| 533 | `bb23451d74` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Add lang/protocol, the module the IntelliJ plugin and the servers share, with xunit's TestEvent |
| 534 | `86fa3a911c` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Move the xtc/ extension's interfaces and types into lang/protocol, as the server puts them on the wire |
| 535 | `3f4431c62f` | P4 | — | L1, L2 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Share the xtc.* keys and a build's summary text through lang/protocol |
| 536 | `e4e1e94424` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Share the compiler's library settings through lang/protocol: their shape and how a path names a file |
| 537 | `4cbe35c205` | P4 | — | L1, L2 | Keep documents current and the server responsive | Answer xtc/tests when a document's close retires the compile it waits for (X342) |
| 538 | `1c83935de9` | P4 | — | L1 | Keep documents current and the server responsive | Keep listed code actions resolvable across a close that leaves a document's text as on disk |
| 539 | `568a88f17d` | P12 | — | L10 | Individual playbook case fixes | Open a companion destination in IntelliJ's playbook after the quick fix's edit has changed it (X214) |
| 540 | `b6549225ed` | P12 | — | L10 | Test code shared instead of copied | Share the IntelliJ playbook executors' repeated steps instead of copying them per case |
| 541 | `ece44bed93` | P12 | — | L10 | Test code shared instead of copied | Share the playbook probe's breakpoint states, variable paths and child nodes |
| 542 | `4fe8ff8733` | P12 | — | L10 | Test code shared instead of copied | Share the IntelliJ tour's repeated test-run, attach and adapter steps |
| 543 | `b87cfb22d3` | P12 | — | L10 | Test code shared instead of copied | Launch XtcDebugServerTest's session through shared helpers instead of repeating the steps |
| 544 | `d88ff53633` | P12 | — | L10 | Test code shared instead of copied | Share the playbook's semantic-token reads, workspace models and xunit case heads |
| 545 | `0a4208e091` | P12 | — | L10 | Test code shared instead of copied | Share the plugin unit tests' disk files, connection, waits and opens through LightEditor |
| 546 | `6a7883dd2a` | P12 | — | L10 | Test code shared instead of copied | Start the lsp-server run tests' debug sessions through one fixture instead of copying the setup |
| 547 | `2a99bbd1a6` | P12 | — | L10 | Test code shared instead of copied | Share the lsp-server adapter tests' source writer and text edit application |
| 548 | `be67555e29` | P12 | — | L10 | Test code shared instead of copied | Share the embedding's incomplete analysis in the header tests, and merge their identical cases |
| 549 | `cec1ee63a7` | P12 | — | L10 | Test code shared instead of copied | Shorten the code action tests with the shared edits and per-class helpers |
| 550 | `f3acbcf219` | P12 | — | L10 | Test code shared instead of copied | Share an adapter with a module compile hook among the tests that count or hold compiles |
| 551 | `c3e4d03a64` | P12 | — | L10 | Test code shared instead of copied | Share the rename tests' App.x workspace, rename-at-offset and library/consumer fixtures |
| 552 | `be55d8a64d` | P12 | — | L10 | Test code shared instead of copied | Merge FormattingConfigRoundTripTest's mock clients and server setup |
| 553 | `19a152c649` | P12 | — | L10 | Test code shared instead of copied | Apply the missing member, extraction and initializer tests' edits with the shared apply |
| 554 | `4feea48e1c` | P12 | — | L10 | Test code shared instead of copied | Check XdkMemberUseTrackerTest's renames of foo through one helper |
| 555 | `24b7cc524b` | P12 | — | L10 | Test code shared instead of copied | Share the marker comment position of the navigation, lookup and occurrence tests |
| 556 | `e84784d85c` | P12 | — | L10 | Test code shared instead of copied | Fix the ten detekt findings the test deduplication brought: a named analysis, two commented overrides, TestConsole's file |
| 557 | `e35a96cc07` | P4 | — | L1 | One xtc/ protocol, shared by the plugin and the servers: lang/protocol | Let the IntelliJ plugin's Compiler settings page open when the library settings hold a key it doesn't know |
| 558 | `0b71f161d7` | P7 | — | L6 | Light test fixes | Hold ClosedFileProblemsTest's later workspace pulls until its next refresh, so that none lands after its build |
| 559 | `41e01211a1` | P4 | — | L1 | Server tests that check what they claim, not how long they wait | Read XdkPullDiagnosticsTest's traced answers in the order their queries came, not the order their ends were written |
| 560 | `0a7176c157` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a named argument of another module's method, as inPlace in freeze(inPlace=True), to its parameter in that module's source |
| 561 | `477979b5f5` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a formal type that a lambda names, as To in n -> n.toIntN().as(To), to the method's or the class's formal type |
| 562 | `c43dc90e49` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Bind a parameter of a constructor with a finally block that only lambdas in its body name to its declaration |
| 563 | `ce524f79f1` | P5 | — | L3 | The semantic model's censuses, and the bindings they found missing | Place a label written with unicode escapes where it is written, in its declaration, a break and a continue |
| 564 | `b3b51e0c6a` | P13 | X5 | — | Packaging tasks and build defaults | Say what MarketplaceListingTest's listing numbers are: a real listing's, and which of them the reader uses |
| 565 | `1fc3118ab5` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Refill doc and block comment paragraphs that run past the margin, with a wrapComments formatting setting (K7) |
| 566 | `25382bff2d` | P6 | — | L4 | Say what a change to a public declaration reaches outside the workspace | Say, when a rename leaves string literals and comments that spell the old name, how many and where |
| 567 | `e9bedfde2d` | P12 | — | L10 | The playbook container and the IDE it drives | Give each playbook container slot its own /out, so that one checkout's runs in two slots keep each other's recording |
| 568 | `045882719b` | P9 | — | L8 | Build and run with the embedded compiler, the default build mode | Terminate the extension's tasks also when the terminate comes before VS Code has started them |
| 569 | `c8b938813e` | P12 | — | L10 | The VS Code tour | Stop tasks again while any are left in the VS Code tour's stopAll, and wait for the embedded runs' ends |
| 570 | `ee48017193` | P12 | — | L10 | The VS Code tour | Count no silent embedded run as work in the VS Code tour's waits, so a stop that does not take fails within the hang window |
| 571 | `5aabd3020c` | P12 | — | L10 | The VS Code tour | Wait for the VS Code tour's clicks and focus as its waits do, and close the context menu that a failed step leaves |
| 572 | `b1d7967cf7` | P12 | X5 | L10 | The playbook container and the IDE it drives | Build the playbook container's XDK first when the slot's build is of other sources than the checkout's |
| 573 | `86d22c6ca5` | P12 | — | L10 | The playbook container and the IDE it drives | Let playbook container runs take the first free slot, in the order they asked, instead of their checkout's slot |
| 574 | `8f643845ed` | P12 | — | L10 | Test code shared instead of copied | Share the VS Code playbook's fixture steps across its files: one module, a Gradle model, the server's status, the outside-uses message |
| 575 | `b014beb4aa` | P12 | — | L10 | Test code shared instead of copied | Run the VS Code playbook's debug cases through one Debugger, its runs through Executions, and its tests through one TestWatch |
| 576 | `30b39a9c65` | P12 | — | L10 | Test code shared instead of copied | Share the VS Code playbook's completion and argument steps: names without snippets, a replaced range, a signature, an accepted name |
| 577 | `cf1ee8b06c` | P12 | — | L10 | Playbook cases added after the catalog | Check in both editors' X269 that the memory policy and the maximum heap reach the restarted server, and that JVM options win |
| 578 | `603bd23f38` | P12 | — | L10 | Playbook cases added after the catalog | Add X352 to both editors' playbooks: a loop's label, its hover, highlights, references, definition and renames |
| 579 | `d9712157d2` | P12 | — | L10 | Playbook cases added after the catalog | Add X353 to both editors' playbooks: a constructor's parameter with a finally block, from its body and a named argument |
| 580 | `f1609b714b` | P12 | — | L10 | Playbook cases added after the catalog | Add X354 to both editors' playbooks: Build and Run in the automatic build mode, beside a Gradle build and without one |
| 581 | `13dd23fbf7` | P12 | — | L10 | Playbook cases added after the catalog | Add X355 to both editors' playbooks: tests that don't show, of a module that doesn't parse and of one whose dependency has an error |
| 582 | `2da4cd5a31` | P12 | — | L10 | Playbook cases added after the catalog | Add X356 to both editors' playbooks: Go to Symbol in Workspace finds the XDK's declarations, read-only |
| 583 | `61de915639` | P12 | — | L10 | Playbook cases added after the catalog | Add X357 to both editors' playbooks: Organize Imports removes an unused import and sorts the rest, in one edit |
| 584 | `12feedd8ce` | P12 | — | L10 | Playbook cases added after the catalog | Add X358 to both editors' playbooks: hover and Quick Documentation of the XDK's types and methods show their doc comments |
| 585 | `b7ca655a46` | P12 | — | L10 | Playbook cases added after the catalog | Add X359 to both editors' playbooks: Go to Definition on a named argument of an XDK method opens its parameter, read-only |
| 586 | `c7bfa4495c` | P12 | — | L10 | Playbook cases added after the catalog | Add X360 to both editors' playbooks: a method's type parameter named in a lambda is the method's |
| 587 | `615759620f` | P4 | — | L1 | Keep documents current and the server responsive | Answer Find References again when documents only opened or closed while it ran, not with the cancellation that showed X251 none |
| 588 | `0bb1e5315f` | P11 | — | L5 | Navigate the XDK's library sources | Find the XDK's declarations in Go to Symbol in Workspace, after the workspace's own, so that X356 passes in both editors |
| 589 | `5cde9e15c4` | P12 | — | L10 | The VS Code tour | Open the VS Code tour's Explorer name box in Rename a file once the tree has the keyboard on Hand.x, and again until it shows |
| 590 | `0b0cf9079a` | P12 | — | L10 | The VS Code tour | Press Ctrl+Alt+X, B and Ctrl+Alt+X, R as keys in both editor tours, and check what each does |
| 591 | `fed113dd16` | P12 | — | L10 | IntelliJ tour step fixes | Check Rebuild Project, Ctrl+Shift+F10 and a Gradle-mode Build Project in the IntelliJ tour |
| 592 | `99c54a4fad` | P12 | — | L10 | The VS Code tour | Check in the VS Code tour that the language server comes back when its process dies |
| 593 | `0b484f7f0d` | P12 | — | L10 | The VS Code tour | Show refactoring's refusals in both editor tours: a rename that would change what the code means, and one of the XDK's name |
| 594 | `30ecfcf0ef` | P10 | — | L9 | Debug through the language server | Tell a debug session where a debugged file's breakpoints are as an edit moves them, so VS Code moves its markers without a save |
| 595 | `c997d1be30` | P12 | — | L10 | The VS Code tour | Show breakpoints while you edit in both editor tours: one that follows its line as a line is typed above it |
| 596 | `76c29d9e10` | P12 | — | L10 | IntelliJ tour step fixes | Bring the IntelliJ tour's coverage map up to LSP4IJ 0.30.1, and list the plugin's build mode, restart and Run All Tests actions |
| 597 | `1e07c58c57` | P12 | — | L10 | The VS Code tour | Show Go to Definition from a named argument into the XDK's source, read-only, in both editor tours |
| 598 | `e5d0d9ff58` | P12 | — | L10 | The VS Code tour | Choose a context menu's item by Enter in the VS Code tour when its click only gave it the keyboard |
| 599 | `daf00834e4` | P13 | — | L10 | The user guide, with screenshots from the tours | Say in the user guide that only a parse error hides a test module's tests, and how IntelliJ finds the XDK's symbols |
| 600 | `c20e7ff900` | P12 | — | L10 | The playbook container and the IDE it drives | Remove the Gradle caches and wrappers of other Gradle versions from a container slot before its run |
| 601 | `6a5839f518` | P9 | — | L8 | Build and run with the embedded compiler, the default build mode | Tag the extension's repeated task terminate with UP91, VS Code's dropped early terminate (microsoft/vscode#350588) |
| 602 | `b0dac7848e` | P12 | — | L10 | Test code shared instead of copied | Make lang's three copies of Awaiting.kt one test fixture, org.xvm.testing's, in a new project, lang/test-support |
| 603 | `5bc0f8c276` | P6 | — | L4 | Rename guards and proofs | Say in VS Code why a rename is refused, as IntelliJ's plugin does, instead of VS Code's "No result." |
| 604 | `120f387ad5` | P6 | — | L4 | Rename guards and proofs | Answer xtc/rename's refusals with their reason, as textDocument/rename does, instead of as an internal error |
| 605 | `7060ab57bf` | P12 | — | L10 | IntelliJ tour step fixes | Report a tour wait in IntelliJ about once a minute, as the VS Code tour's waits do |
| 606 | `4efebfc01c` | P12 | — | L10 | IntelliJ tour step fixes | Read the IntelliJ tour's negative checks once what could cause them has run, instead of waiting out the hang's bound |
| 607 | `1fc06c2f07` | P12 | — | L10 | IntelliJ tour step fixes | Report the IntelliJ tour's start-up waits about once a minute, as its other waits now do |
| 608 | `9a8cb9aed9` | P12 | — | L10 | IntelliJ tour step fixes | Report a tour wait once a minute, not in a burst after a blocked call, and leave no wait after a probe timeout silent |
| 609 | `714a1603ad` | P12 | — | L10 | The playbook container and the IDE it drives | Copy back only the VS Code runs that a container made, not every run its slot's work volume keeps |
| 610 | `4ee3914dd1` | P6 | — | L4 | Rename guards and proofs | Answer a rename that can't be proven, or that a change overtook, for what it is, and let a cancel reach a plain rename's proof |
| 611 | `4fe72e81fd` | P10 | X4 | — | SessionDebuggerTest made independent of timing | Print a stalled close's fibers before the watchdog fails it, which in CI they never were |
| 612 | `041448b8c7` | P6 | — | L4 | Rename guards and proofs | Show nothing in IntelliJ for a rename that the user cancels, not "Rename failed: null" |
| 613 | `1f91051810` | P8 | — | L7 | Moves in the Explorer | Ask the server again for a move's edits when a document's release cancelled or overtook its proof, not move without them |
| 614 | `c33b9d9895` | P12 | — | L10 | Individual playbook case fixes | Wait for a moved type's files in VS Code's playbook while VS Code's events of them come, not for a fixed 30 s |
| 615 | `b863a11b00` | P12 | — | L10 | Individual playbook case fixes | Let one case's failure in VS Code's playbook fail that case alone, and restore the editor, not end the run |
| 616 | `8cfe5a3582` | P12 | — | L10 | The VS Code tour | Open a file by Quick Open in the VS Code tour again until it takes, typing only once the box has the keyboard |
| 617 | `41083297a5` | P12 | — | L10 | The VS Code tour | Count no edit of a log as work under way in the VS Code tour's waits |
| 618 | `c4d03913bc` | P12 | — | L10 | The playbook container and the IDE it drives | Run the server's suites before a full VS Code playbook run only when asked, and print the icon task's files only on request |
| 619 | `8a6b20bfde` | P7 | — | L6 | Keep XtcRenameHandler and ClosedRefactoringDocuments, with the reasons | Drop the IntelliJ plugin's own save of the closed documents a rename changes, which LSP4IJ 0.30.1 does (UP21) |
| 620 | `56d9aa5c77` | P12 | — | L10 | The playbook container and the IDE it drives | Give the playbook container a session bus and a stand-in system bus, so VS Code's Chromium stops logging D-Bus errors |
| 621 | `765dd25458` | P12 | — | L10 | IntelliJ tour step fixes | Count as a tour wait's progress only what could make its condition hold, and give the start-up waits the idle check |
| 622 | `53454dd6ff` | P12 | — | L10 | Individual playbook case fixes | Wait for the IntelliJ playbook's Structure tree as the tour's waits do, not with the driver's fixed ten and five seconds |
| 623 | `1c83a31078` | P12 | — | L10 | IntelliJ tour step fixes | Show the IntelliJ tour's conditional breakpoint balloon once Deck.x's lenses are in place, past the build mode's balloon |
| 624 | `1e4e603f9c` | P12 | — | L10 | The playbook container and the IDE it drives | Run the IntelliJ playbook's harness tests in a category of their own, first in every playbook and tour run |
| 625 | `f1a9a799f2` | P12 | — | L10 | Individual playbook case fixes | Find the IntelliJ playbook's Structure window by its own title, not by names that the Project window can have |
| 626 | `a690a80ba2` | P12 | — | L10 | IntelliJ tour step fixes | Say in the IntelliJ tour's Ctrl+Alt+X, L check's failure what the IDE got of the chord's keys |
| 627 | `24586dcc31` | P12 | — | L10 | The playbook on LSP4IJ 0.30.1 | Say what the IntelliJ playbook's UP07 waits are, and reopen the intention menu once nothing could show it |
| 628 | `5941603fb7` | P4 | — | L1, L2 | Keep documents current and the server responsive | End no workspace request when the editor releases a document outside the graph, or closes one the server does not have open |
| 629 | `aee87e34e9` | P4 | — | L1, L2 | Keep documents current and the server responsive | Pull a workspace document's diagnostics without waiting for a library source's compile, which Go to Definition starts |
| 630 | `a03d65a6ea` | P6 | — | L4 | Rename guards and proofs | Let a rename or a move in VS Code outlast the release of a document whose text its file has, as the server's proof does |
| 631 | `8cb02563d9` | P4 | — | L1 | Keep documents current and the server responsive | End no workspace request when VS Code releases a library's source that Go to Definition opened |
| 632 | `ca8ed2a129` | P12 | — | L10 | Individual playbook case fixes | Give the editor the keyboard in VS Code's playbook again until it takes, and wait for the workbench's widgets while it works, not for fixed seconds |
| 633 | `9b4ef1f1f2` | P12 | — | L10 | The VS Code tour | Press Enter on a VS Code tour menu's item only once the window has run what the click started, not into what it opened |
| 634 | `1dbcb88ebf` | P12 | X5 | L10 | Individual playbook case fixes | Report a VS Code playbook case that fails with a known host bug's exact symptom as a known host failure, apart, and leave the run green |
| 635 | `7a1bd06e53` | P12 | — | L10 | The playbook container and the IDE it drives | Run VS Code's playbook and tour harness tests in a group of their own, first in every playbook and tour run, not in the extension suite |
| 636 | `12b712f8c5` | P12 | — | L10 | Individual playbook case fixes | Press X130's Redo only once VS Code's Undo has ended with its didRenameFiles, not as soon as the folders are back on disk |
| 637 | `c7665fd5d6` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Format each file with the settings its .editorconfig files give, over the editor's, and describe the formatting settings in the user guide |
| 638 | `628dac3f28` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Read .editorconfig files in IntelliJ only while IntelliJ applies them itself, as its EditorConfig switch says |
| 639 | `833504ac55` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Trim trailing whitespace in the Tree-sitter and base formatters only as the options ask, for a whole document too |
| 640 | `dc19f941e6` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Apply a file's end_of_line from .editorconfig in VS Code's Format Document, which no formatting edit can do |
| 641 | `e8f7684c20` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Keep the lines between IntelliJ's formatter markers as they are, and read the wiki's continuation_indent_size too |
| 642 | `fc547689d2` | P13 | — | L10 | The lang documentation | Pad the aligned Markdown tables under lang/ so their columns line up again |
| 643 | `8136d624cb` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Ask for the trim in the server test that formats a document whose only fault is its trailing whitespace |
| 644 | `30cce8e3d9` | P1 | #802 | — | Unused constructor arguments and defaults (open PR #802) | Say plainly what is unused and what to do in COMPILER-188 and COMPILER-210 |
| 645 | `a17655edd8` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Refuse embedded builds and runs of a project on another XDK, and tell the editors which folders build with Gradle and why |
| 646 | `c0301a63b8` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Build a folder on another XDK with Gradle in both editors, and say which XDK it builds with |
| 647 | `def7e0e123` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Describe the Gradle mode of a project on another XDK in the user guide and the configuration reference |
| 648 | `3760485635` | P4 | — | L1, L2 | Keep documents current and the server responsive | Keep workspace requests and analyses through the close or open of a graph member with its file's text |
| 649 | `8d84d30a6c` | P4 | — | L1 | Keep documents current and the server responsive | Answer a request whose work the server retired for a change with ContentModified, and a document's diagnostic pull with a cancellation |
| 650 | `e469e90b72` | P6 | — | L4 | Rename guards and proofs | Answer a file move that can't be proven, or that a change overtook, for what it is, as a rename answers, and show its reason in both editors |
| 651 | `ebc8d449cf` | P1 | #802 | — | Unused constructor arguments and defaults (open PR #802) | Move the negative constructor argument tests to the XDK's compiler-errors suite |
| 652 | `a48dfe0b0d` | P12 | — | L10 | Individual playbook case fixes | Wait in VS Code's playbook while what could end a wait or a case is under way, not for fixed bounds |
| 653 | `c75396fd78` | P12 | — | L10 | Playbook cases added after the catalog | Describe X361–X366 in the playbook catalog and the manual test plan: formatting from .editorconfig, and a folder on another XDK |
| 654 | `8affcfbaef` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run a module's Gradle tasks in its own folder's Gradle build in a VS Code window of several folders |
| 655 | `6c60206fe1` | P12 | — | L10 | Playbook cases added after the catalog | Add X361–X366 to the VS Code playbook |
| 656 | `e5cf12bc4f` | P12 | — | L10 | Playbook cases added after the catalog | Add X361–X363, X365 and X366 to the IntelliJ playbook |
| 657 | `bd4fcf8eb7` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Run an included build's Gradle tasks in VS Code from the build that includes it, as its imported model says |
| 658 | `1fd8b22843` | P9 | — | L8 | Gradle and command-line runs and tests from both editors | Ask which folder's build runs Run Module's module when no folder holds it, in a VS Code window of several folders |
| 659 | `0a33e5a752` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Give VS Code's notice that a folder builds with Gradle once a session for each folder while it is in the window |
| 660 | `da2f8ebddd` | P12 | — | L10 | Playbook cases added after the catalog | Read X366's Gradle run output in VS Code's task terminal, check its notice always, and make its XDKs from this tree's installDist |
| 661 | `3570449ffd` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Give an Ecstasy file .editorconfig's end_of_line at IntelliJ's Reformat Code, and check X363's unchanged formats through it |
| 662 | `09bac49bc6` | P12 | — | L10 | Playbook cases added after the catalog | Open X366's and X303's Gradle builds as IntelliJ projects of their own, whose Build Project runs Gradle |
| 663 | `abd722743e` | P4 | — | L1, L2 | Keep documents current and the server responsive | Let the queries on a module's compile go on when a member's open with its file's text replaces that compile |
| 664 | `9bdcc6eb06` | P4 | — | L1, L2 | Keep documents current and the server responsive | Keep a document's own requests through its release or its open with its file's text, and say in ContentModified what overtook a request |
| 665 | `674f10dd23` | P4 | — | L1, L2 | Keep documents current and the server responsive | Let a request share a pending graph query that asks what it asks of the same inputs, instead of taking its place |
| 666 | `295fcec965` | P4 | — | L1, L2 | Keep documents current and the server responsive | Test that a shared graph query ends only with its last request, and end a closed file's query that no analysis answers |
| 667 | `3d1e897dcc` | P12 | — | L10 | Individual playbook case fixes | Wait in a native Go to check until the EDT has run LSP4IJ's answer, before the case closes its file |
| 668 | `b60df1c541` | P12 | — | L10 | Individual playbook case fixes | Fail a playbook wait for a refactoring's edit at once with the IDE's refusal, and by the idle rule |
| 669 | `0e92f88452` | P6 | — | L4 | Rename guards and proofs | Keep a rename's proof current through a document opened with its file's text or deleted before the request |
| 670 | `bef10356ca` | P6 | — | L4 | Rename guards and proofs | Refuse a rename whose edit reaches a document with unsaved changes that the server never read, saved since or not |
| 671 | `711720cdc1` | P12 | — | L10 | Individual playbook case fixes | Make the VS Code harness's own waits hear only what they are fed, and count no change of the window's focus as work |
| 672 | `92d9b8f859` | P12 | — | L10 | Individual playbook case fixes | Make X27's folders one at a time in VS Code, each once the server heard of it, and wait for the watcher's events of Bad.x |
| 673 | `451fb64208` | P4 | — | L1 | Keep documents current and the server responsive | Test that a watcher's creation and deletion of a closed member come and go in the workspace's pull, in and out of the graph |
| 674 | `180b8d04c2` | P12 | — | L10 | Narration of the editor tours | Write the narration of the IntelliJ and VS Code tours, a paragraph per section and step |
| 675 | `8df9ba8614` | P12 | — | L10 | Narration of the editor tours | Narrate editor tours with local voices and synchronized subtitles |
| 676 | `bf4ca9a1e1` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Count xtc/endOfLine among the server's xtc messages in the plugin's protocol endpoints test |
| 677 | `573b7d036a` | P6 | — | L4 | Rename guards and proofs | Prove each edit of a rename or a move against the text the server computed it from, by its hash |
| 678 | `36c9b481d3` | P4 | — | L1, L2 | Keep documents current and the server responsive | Recheck the sources of open modules outside the graph at each workspace pull, for a change that no watcher reported |
| 679 | `196de6b1e7` | P12 | — | L10 | Individual playbook case fixes | Drive the IDE's refusal of a file rename by notification in X128, and the rename dialog's error text in X58 |
| 680 | `834899a60b` | P11 | — | L5 | Temporary directories and their locks | Keep the language server's temporary files in a directory of the user's own, and never follow a link deleting them |
| 681 | `a4ce421ee9` | P11 | — | L5 | Temporary directories and their locks | Wait at most two minutes for another server's hold of a temporary directory's guard, and fail what needed it with why |
| 682 | `0612a3b763` | P9 | — | L8 | Embedded runs with their Gradle project's xtcRun and xtcTest settings | Cancel a run's build when the run is stopped before its program starts, which stops the compile and writes nothing |
| 683 | `71181b3ae9` | P12 | — | L10 | The VS Code tour | Count a debug session or a task in the VS Code tour's waits only by what it shows, on the playbook's record, and no server work for a wait only the window can satisfy |
| 684 | `cbbb9b8769` | P9 | — | L8 | Library replacement in Gradle mode, per workspace folder, with the editors' setting | Name the commit and branch of each XDK in the reason that a project on another XDK builds with Gradle |
| 685 | `cc4a94eb5d` | P9 | X4 | — | Supervised execution workers | Count no console code of an ended run in what the execution worker keeps, also before the code's answer has come |
| 686 | `42d6445eec` | P10 | X4 | — | Debugged stacks end at the host's fiber; failed requests say why | Leave the host's calls into the runtime's own services, such as its clock, alone in the debugger, so a close ends |
| 687 | `f45a7c2a8b` | P5 | — | L3 | Formatting: indentation while typing, switches, on-type formatting | Test the line separator that XtcFormattingService gives a file on its synchronous path, on save and headless |
