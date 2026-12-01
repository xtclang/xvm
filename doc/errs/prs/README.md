# #693 as one pull request, reviewed commit by commit

#693 goes to master as one pull request whose commits are the review units: the compiler and
runtime side as eleven commits (X1a-X5c), which Gene and Cam review, and lang/ as one commit, which
I review. The branch is `lagergren/lsp-pr-series`, on master `4c4c84e717`; its last commit's tree
is #693's (`21b94e9f2f`) exactly.

| # | Commit | Unit | Files | Reviewers | Description |
|---|---|---|---|---|---|
| 1 | `e938112963` | X1a: the error-listener contract and repository read failures | 117 | Gene, Cam | [x1a.md](x1a.md) |
| 2 | `711fbede82` | X1b: the error-listener contract in javatools' README | 1 | Gene, Cam | [x1b.md](x1b.md) |
| 3 | `dfc36b54a3` | X2a: a hasher map's spare key per thread (#811), with the hang-detection fixtures | 7 | Gene, Cam | [x2a.md](x2a.md) |
| 4 | `a6e818413d` | X2b: compilation outcomes, snapshots, cancellation and the compiler's semantic facts | 60 | Gene, Cam | [x2b.md](x2b.md) |
| 5 | `002ce83ec1` | X2c: the compiler's support for the language server, LSP-COMPILER.md | 2 | Gene, Cam | [x2c.md](x2c.md) |
| 6 | `bb97c518a3` | X3: analysis of incomplete source, grouped source bindings and the AST cleanup | 114 | Gene, Cam | [x3.md](x3.md) |
| 7 | `bbf9ef1bc1` | X4a: running and testing from the editors: xtc, xunit and the Gradle plugin | 24 | Gene, Cam | [x4a.md](x4a.md) |
| 8 | `057ab582f7` | X4b: the runtime debugger and its agent, runs for a host, and #812 | 50 | Gene, Cam | [x4b.md](x4b.md) |
| 9 | `d62896aca9` | X5a: CI's test tiers for lang | 1 | light review | [x5a.md](x5a.md) |
| 10 | `b7844324de` | X5b: the build checks in build-logic: the Plugin Verifier gate and installPlugin | 15 | light review | [x5b.md](x5b.md) |
| 11 | `0e62b93c42` | X5c: catalog versions, test hang detection, build defaults and documentation | 24 | light review | [x5c.md](x5c.md) |
| 12 | `c7f074cd89` | Lang: everything of #693 in lang/ | 1,115 | me | [lang.md](lang.md) |

## How to review

Review one commit at a time, in order: each builds on the ones before it, compiles, and passes the
tests it adds or changes (its description says which ran and how many). In GitHub's pull request,
pick the commit in the Commits tab or the "Changes from" menu. Each description says what the
commit adds and why, where to start reading, what to skip (tests, mechanical call-site changes,
documentation), and what it needs of the earlier commits.

The commits divide the X side by file: each file's change is in one commit, so no commit holds
half of another's change to a file, and no history had to be reordered. Commits 1-11 change only
files outside lang/, commit 12 only files in it.

## What each commit needs

Four commits stand on master alone: X1a is the first; X2a, X4a and X5b also compile on master
without the others and pass their tests there. X1b and X2c are text about X1a, X2b and X3. X2b
needs X1a, X3 needs X2b, and X4b needs X3 and the commits before it, whose files it changes. X5a
runs lang's tasks, which commit 12 adds, and X5c's edits of tests and documents need X1a-X4b.

## Parts of the plan in one commit

The squash plan's groups would make sixteen X commits. Four sets of them change the same files in
a way that neither order compiles alone, so each set is one commit:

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
- X4b: the debugger, the debug agent and #812. The agent shares SessionDebugger and
  SessionDebuggerTest with the debugger, whose test uses the agent's protocol. #812 shares
  ServiceContext, Container, Runtime and EmbeddingSupportTest with the debugger: its xFuture calls
  the ServiceContext method the debugger opens, and EmbeddingSupportTest's test of #812 fails
  without xFuture's change.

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

From #693's history, already on master: #804, #808, #810, #813, #820, #823, #826, #827, #830,
#836 and #802. Open separately:

- #811 is X2a, its own commit. #811 has a third commit that #693 lacks (up to four spare keys per
  thread), so when #811 merges, a rebase drops X2a and keeps master's TransientHasherReference and
  its test.
- #812 is part of X4b, which shares four files with it. #812's own diff applies to master and to
  X4a unchanged; when it merges, its part of X4b is already on master and a rebase drops it.
