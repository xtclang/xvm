# #693 as one pull request, reviewed commit by commit

#693 goes to master as #838, one pull request whose commits are the review units: the compiler and
runtime side as twelve commits (X1a-X5d), which Gene and Cam review, and lang/ as one commit,
which I review. The branch is `lagergren/lsp-pr-series`, on master `7463c7af1e`. It started from
#693's head, `21b94e9f2f`; the review's changes are folded into the commits that own their files.
X2a, #811's diff, dropped out when #811 merged, and X4c leaves a finished runtime's alarms to
#833's timer of its own, which merged too.

| # | Commit | Unit | Files | Reviewers | Description |
|---|---|---|---|---|---|
| 1 | `3ec01ed7c3` | X1a: the error-listener contract and repository read failures | 116 | Gene, Cam | [x1a.md](x1a.md) |
| 2 | `ad70ebca30` | X1b: the error-listener contract in javatools' README | 1 | Gene, Cam | [x1b.md](x1b.md) |
| 3 | `2449823139` | X2b: compilation outcomes, snapshots, cancellation and the compiler's semantic facts | 60 | Gene, Cam | [x2b.md](x2b.md) |
| 4 | `a555f2d071` | X2c: the compiler's support for the language server, LSP-COMPILER.md | 2 | Gene, Cam | [x2c.md](x2c.md) |
| 5 | `84afd7246d` | X3: analysis of incomplete source, grouped source bindings and the AST cleanup | 109 | Gene, Cam | [x3.md](x3.md) |
| 6 | `6d2b07ecca` | X4a: running and testing from the editors: xtc, xunit and the Gradle plugin | 25 | Gene, Cam | [x4a.md](x4a.md) |
| 7 | `1840a6f0f6` | X4b: Future callbacks and service shutdowns (#812) | 6 | Gene, Cam | [x4b.md](x4b.md) |
| 8 | `c0862db7a7` | X4c: the runtime debugger and its agent, and runs for a host | 48 | Gene, Cam | [x4c.md](x4c.md) |
| 9 | `619561e86f` | X5a: CI's test tiers for lang | 1 | light review | [x5a.md](x5a.md) |
| 10 | `46332f4edc` | X5b: the build checks in build-logic: the Plugin Verifier gate and installPlugin | 15 | light review | [x5b.md](x5b.md) |
| 11 | `81424fdeaf` | X5c: catalog versions, test hang detection and build defaults | 13 | light review | [x5c.md](x5c.md) |
| 12 | `787d2366fa` | X5d: the documentation's lowercase names, AGENTS.md and the guides | 9 | light review | [x5d.md](x5d.md) |
| 13 | `687d64f4f5` | Lang: everything of #693 in lang/ | 1,110 | me | [lang.md](lang.md) |

## How to review

Review one commit at a time, in order: each builds on the ones before it, compiles, and passes the
tests it adds or changes (its description says which ran and how many). In GitHub's pull request,
pick the commit in the Commits tab or the "Changes from" menu. Each description says what the
commit adds and why, where to start reading, what to skip (tests, mechanical call-site changes,
documentation), and what it needs of the earlier commits.

The commits divide the X side by file: each file's change is in one commit, so no commit holds half
of another's change to a file, and no history had to be reordered. The one exception is #812 (X4b):
it is #812's own diff with the review's changes to it, placed before the debugger, whose hunks in
four of #812's files follow in X4c. Commits 1-12 change only files outside lang/, commit 13 only
files in it.

## What each commit needs

X1a is the first commit. X5b also compiles on master without the others and passes its tests
there. X1b and X2c are text about X1a, X2b and X3. X2b needs X1a, X3 needs X2b, X4a needs X3 and the
commits before it (ModuleInfoTest's moved tests and the plugin tests' waits), X4b needs #811's
fixtures, on master, and X2b's XdkModules, and X4c needs X4b and the commits before it, whose files
it changes. X5a runs lang's tasks, which commit 13 adds; X5c's edits of tests need X1a-X4c, and X5d
describes the build as X5c leaves it.

## Changes in review

The review of #838 changed ten commits, each change in the commit that owns its file, and in lang/
only the heap analyzer's two Java files. Each commit's description says what changed in it under
"Changed in review": among them the BindingCollectors record and the dropped compatibility
constructors (X2b, X3), the parameterized parser and listener tests (X1a, X3), the watchdog's own
commands and the tests that wait on work, never on the clock (X2a, now #811, X4a, X4c), xFuture's
callThen() (X4b) and the debugger's typed stop requests (X4c). Every commit compiles, passes
spotlessCheck and passes the tests it adds or changes.

## Parts of the plan in one commit

The squash plan's groups would make more X commits. Three sets of them change the same files in a
way that neither order compiles alone, so each set is one commit:

- X1a: the error-listener contract and the repository read failures share FileRepository,
  ModuleRepository, EmbeddingSupport and ModuleCompiler. The contract's Launcher calls
  ModuleRepository.of, and the read failures' EmbeddingSupport and ModuleCompiler report through
  the contract.
- X2b: the compilation outcomes and the semantic facts share Compiler, Parser, EmbeddingSupport,
  ModuleInfo, FileStructure and others. Compiler's change, which the outcomes need, uses the
  facts' InvocationBinding, and the facts' EmbeddingSupport and ModuleInfo cancel through the
  outcomes' ErrorListener.cancellable.
- X3: recovery with cursor fitting and declarations, and the grouped source bindings with the AST
  cleanup, share 26 files. Recovery's files import the bindings from compiler.ast.bindings, which
  the grouping creates, and the grouping's move of the bindings leaves recovery's files with the
  old ones.

The debugger and its debug agent (X4c) are one commit too: the agent shares SessionDebugger and
SessionDebuggerTest with the debugger, whose test uses the agent's protocol.

## The lang units

The plan was two lang commits: Lang A (L1-L7: the server, code actions, the XDK's library sources,
both editors) and Lang B (L8-L10: embedded build, run and tests, debugging, the test
infrastructure). I keep lang/ as one commit. Lang A without Lang B does not exist in #693's
history: Lang B's commits wove embedded builds, runs and debugging into the server's core files
before later Lang A commits changed those files, so a Lang A built by replaying its commits needs
hand resolution of 63 hunks in 17 files (XdkAdapter.kt, both XtcLanguageServer.kt files,
XtcLanguageClient.kt, XdkLibraries.kt and their tests among them), and taking Lang B's code back
into Lang A instead pulls in 33 of Lang B's 37 main-code files. The VS Code side divides cleanly.

## Already merged separately

From #693's history, already on master: #804, #808, #810, #811, #813, #820, #823, #826, #827,
#830, #836 and #802. #811 was X2a: its three commits (the third, spare keys for nested lookups, is
one #693 lacked) and the review's changes, squashed into `7463c7af1e`; the rebase onto it dropped
X2a. #833 merged too: it gives each runtime a timer of its own, which shutdownXVM() cancels, so X4c
no longer cancels a finished runtime's alarms itself. Open separately:

- #812 is X4b: #812 as it stands, its two commits and the review's changes (xFuture's callThen(),
  a dropped callback reported through Runtime.reportFailure, and ServiceShutdownTest's shared
  XdkModules fixture), which #812 has as a third commit with its own copy of XdkModules. When #812
  merges, a rebase drops X4b, and X2b's identical XdkModules then adds nothing. #693's version of it differs outside lang/ in
  one line of ServiceShutdownTest, which shuts the runtime down through X4c's connector and comes
  with X4c.
