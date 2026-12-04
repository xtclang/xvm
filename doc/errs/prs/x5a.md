X5a: Run lang's checks in CI in jobs of their own, by tiers and in parts, with the compiler adapter

What it adds. commit.yml builds lang with the compiler adapter instead of Tree-sitter and runs
lang's checks in jobs of their own, beside build-and-test, which never includes lang:

- lang-plan computes which lang checks a change needs, and whether to publish, from pass markers of
  each check's inputs; the lang job runs everything but the server's tests in one Gradle invocation
  with lang attached, verifying the packaged compiler language server over stdio; lsp-tests runs the
  server's tests in two parts side by side (-PlspTestPart=k/2), each building the XDK and the
  server itself; lang-complete checks the 17 suites that drive the compiler across both parts'
  results (.github/scripts/lsp-test-results.py) and only then records the pass markers.
  build-complete and trigger-publishing require these jobs or their skip. lang and lsp-tests stop
  at 40 minutes, lang-plan and lang-complete at 10, so a lost runner fails a job instead of hanging
  it.
- The server's tests run in tiers: pull requests run the default tier (no tests that start
  processes, no long repetition workload, each parameterized test's first case only), pushes and a
  dispatch with lsp-heavy-tests every test and case. A step fails the run on a skipped test that
  the tier does not explain; the results and timings are uploaded, and each test task's timing
  report goes to the job summary.
- A dispatch input, tree-sitter-tests, runs the Tree-sitter adapter's tests and has the lang job
  validate the grammar and parse the XDK corpus with it; pull requests and master pushes run none
  of these.
- ci-changes.py counts the VSIX's README and LICENSE.md as documentation, so a change to them alone
  runs no check; the logo, which the extension's icons are made from, stays a VS Code input.
  github-workflows.md's table of groups says so.
- The lang job orders its heaviest tasks so they don't run side by side and logs, every 30 seconds,
  the runner's memory, swap, free disk and each kind of process of 100 MB or more. The setup
  action's Gradle checksum fetch retries five times on any error.

Why: the compiler-backed server is the default. Inside build-and-test's XDK step the lang checks
took 24.7 to 35.7 minutes when the IntelliJ checks ran, all in one job, and a pull request's run
has to stay short, within the 16 GB runner's memory, without hiding a test that did not run.

Start reading at commit.yml's lang-plan, lang and lsp-tests jobs, then lsp-test-results.py.

Prerequisites: none to apply; the tasks and properties it runs are lang's, in the last commit, and
the timing report is X5b's TestTimingReportTask.

From #693's commits 8, 13, 138 and 143 (their change to commit.yml), and the review's.

Validation: commit.yml parses and actionlint reports nothing new; javatools' main and test sources
compile with no warnings. The workflow runs on the pull request: run 47310228860 passed with the
lang job in 13.2 minutes, the server test parts in 13.3 and 12.6, and build-and-test in 10.3; the
lang job's log never fell below 8.5 GB available and used no swap. lsp-test-results.py passes on
real results and fails on missing ones. ci-changes.py on four one-file changes: the README and
LICENSE.md give docs-only and no check, the logo and package.json the VS Code check.
