X5a: Run lang's tests in CI by tiers, with the compiler adapter

What it adds. commit.yml builds lang with the compiler adapter instead of Tree-sitter, verifies
the packaged compiler language server over stdio, and runs the language server's tests in tiers:
pull requests run the default tier (no tests that start processes, no long repetition workload,
each parameterized test's first case only), pushes and a dispatch with lsp-heavy-tests run every
test and case. A step fails the run on a skipped test that the tier does not explain, and the
results and timings are uploaded. Why: the compiler-backed server is the default, and a pull
request's run has to stay short without hiding a test that did not run.

Start reading at the lspTests tier and the "Verify the packaged compiler LSP over stdio" step.

Prerequisites: none to apply; the tasks and properties it runs are lang's, in the last commit.

From #693's commits 8, 13, 138 and 143 (their change to commit.yml).

Validation: commit.yml parses as YAML; javatools' main and test sources compile with no warnings.
The workflow itself runs on the pull request.
