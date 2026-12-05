Run lang's checks in CI in jobs of their own, in tiers and in parts, with the compiler adapter

commit.yml builds lang with the compiler adapter instead of Tree-sitter, and runs lang's checks in
jobs of their own beside build-and-test, which no longer includes lang:

- lang-plan works out which of lang's checks a change needs, and whether to publish, from pass
  markers of each check's inputs. The lang job runs everything but the server's tests in one Gradle
  invocation with lang attached, and verifies the packaged compiler language server over stdio.
  lsp-tests runs the server's tests in two parts side by side (-PlspTestPart=k/2), each building the
  XDK and the server itself. lang-complete checks the 17 suites that drive the compiler across both
  parts' results (.github/scripts/lsp-test-results.py), and only then records the pass markers.
  build-complete and trigger-publishing require these jobs or their skip. lang and lsp-tests stop at
  40 minutes, lang-plan and lang-complete at 10, so a lost runner fails a job rather than hanging
  it.
- The server's tests run in tiers: pull requests run the default tier (no tests that start
  processes, no long repetition workload, each parameterized test's first case only), and pushes and
  a dispatch with lsp-heavy-tests run every test and case. A step fails the run on a skipped test
  that the tier does not explain; the results and timings are uploaded, and each test task's timing
  report goes to the job summary.
- A dispatch input, tree-sitter-tests, runs the Tree-sitter adapter's tests and has the lang job
  validate the grammar and parse the XDK corpus with it.
- ci-changes.py counts the VS Code extension's README and LICENSE.md as documentation, so a change
  to them alone runs no check; github-workflows.md's table of groups says so.
- The lang job orders its heaviest tasks so they don't run side by side, and logs every 30 seconds
  the runner's memory, swap, free disk and each kind of process of 100 MB or more. The setup
  action's Gradle checksum fetch retries on any error.

Why: the compiler-backed server is the default. Inside build-and-test's XDK step, lang's checks took
25 to 36 minutes when the IntelliJ checks ran; a pull request's run has to stay short and within the
runner's 16 GB, without hiding a test that did not run. The tasks and properties it runs are lang's,
which a later commit adds, and the timing report is build-logic's TestTimingReportTask, from the
next commit.

Validation: commit.yml parses and actionlint reports nothing new. On its pull request the lang job
took 13 minutes, the server's test parts 13 each and build-and-test 10, without swap and never below
8.5 GB available. lsp-test-results.py passes on real results and fails on missing ones.
