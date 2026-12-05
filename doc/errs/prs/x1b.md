Describe the compiler's error-listener contract in javatools' README

javatools/README.md gains "Compiler diagnostics and error listeners", on the contract that the
commit before adds: why the old reporting model had to change and what replaced its removed
behavior, why the compiler-backed language server needs it, its compatibility with ordinary
compilation, and a code tour (one diagnostic owner per compilation, report then decide, retention or
callbacks, buffering speculative diagnostics, suppressing with a reason, migrating Java callers),
with scoped parser and validation reporting and the regression evidence. A later commit moves the
section into javatools/LSP-COMPILER.md.

Documentation only.
