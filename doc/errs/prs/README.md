# #693 as one pull request, reviewed commit by commit

#693 goes to master as one pull request whose commits are the review units: the compiler and
runtime side as five units (X1-X5), which Gene and Cam review, and lang/ as large units, which the
user reviews. The branch is `lagergren/lsp-pr-series`, on master `4c4c84e717`; its last commit's
tree is #693's (`21b94e9f2f`) exactly.

| # | Commit | Unit | Reviewers | Description |
|---|---|---|---|---|
| 1 | `c812a85cf7` | X1: compiler diagnostics, the error-listener contract and repository read failures | Gene, Cam | [x1.md](x1.md) |
| 2 | `f71d2a1b0c` | X2: compiler host API, compilation outcomes, snapshots and semantic facts | Gene, Cam | [x2.md](x2.md) |
| 3 | `7bbac808e4` | X3: compiler analysis of incomplete source | Gene, Cam | [x3.md](x3.md) |
| 4 | `09fdfe2856` | X4: runtime for running, testing and debugging from the editors | Gene, Cam | [x4.md](x4.md) |
| 5 | `6442fc48a8` | X5: build, CI and test tooling outside lang/ | light review | [x5.md](x5.md) |
| 6 | `63356075b9` | Lang: everything of #693 in lang/ | the user | [lang.md](lang.md) |

## How to review

Review one commit at a time, in order: each builds on the ones before it, compiles, and passes the
tests of its unit (its description says which ran). In GitHub's pull request, pick the commit in the
Commits tab or the "Changes from" menu. Each description says what the unit adds and why, where to
start reading, what to skip (tests, mechanical call-site changes, documentation), and what it needs
of the earlier commits.

Commits 1-5 change only files outside lang/, commit 6 only files in it. The X units are each other's
prerequisites as their descriptions say: X2 needs X1, X3 needs X2, X4 needs X1 and X2 but not X3
(it compiles on master with them alone), and X5's edits of existing tests need X1-X4.

## The lang units

The plan was two lang commits: Lang A (L1-L7: the server, code actions, the XDK's library sources,
both editors) and Lang B (L8-L10: embedded build, run and tests, debugging, the test
infrastructure). They are one commit for now. Lang A without Lang B does not exist in #693's
history: Lang B's commits wove embedded builds, runs and debugging into the server's core files
before later Lang A commits changed those files, so a Lang A built by replaying its commits needs
hand resolution of 63 hunks in 17 files (XdkAdapter.kt, both XtcLanguageServer.kt files,
XtcLanguageClient.kt, XdkLibraries.kt and their tests among them), and taking Lang B's code back
into Lang A instead pulls in 33 of Lang B's 37 main-code files. The VS Code side divides cleanly.

## Already merged separately

From #693's history, already on master: #804, #808, #810, #813, #820, #823, #826, #827, #830,
#836 and #802. Open separately: #811 (a hasher map's spare key per thread, in X2 with its test
fixtures) and #812 (Future callbacks and service shutdowns, in X4); each leaves the series when it
merges.
