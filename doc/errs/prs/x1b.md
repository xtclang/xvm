X1b: Describe the compiler's error-listener contract in javatools' README

What it adds. A section of javatools/README.md, "Compiler diagnostics and error listeners": why
the old reporting model had to change, what changed and what replaced the removed behavior, why
the compiler-backed language server needs it, its compatibility with ordinary compilation, a code
tour (one diagnostic owner per compilation, report then decide, retention or callbacks, buffering
speculative diagnostics, suppressing with a reason, migrating Java callers), the regression
evidence, and scoped parser and validation reporting. X2c moves the section into LSP-COMPILER.md.

Start reading at the code tour.

Prerequisites: X1a, which it describes; as text it applies to master.

From #693's commits 2-4 and 11 (their text in javatools' README). Commit 11's paragraph on X2b's
section waits for that section, in X2c.

Validation: javatools' main and test sources compile with no warnings; the commit changes javatools'
README only.
