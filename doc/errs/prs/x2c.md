X2c: Describe the compiler's support for the language server in LSP-COMPILER.md

What it adds. javatools/LSP-COMPILER.md, the design of the compiler's support for the language
server: one editor request through the compiler, source snapshots and compilation outcomes,
diagnostics, cancellation and reporting scopes, the semantic facts kept from validation,
declaration analysis of unfinished source, AST traversal and copying with the partial-analysis
package, and constant pools, caches and dependency inputs. The README's error-listener section
moves into it, and the README gains a shorter architecture overview that points to it. It
describes X1a, X2b and X3 together, so X3's partial analysis is described here before its code
arrives.

Start reading at "One editor request through the compiler".

Changed in review: the pools section says that a host reads a compilation's pool through
Compilation.pool(), since the embedding API no longer offers the runtime's (X2b); and "Declaration
analysis and unfinished source" holds the detailed boundaries of analyzeIncomplete, which X3's
Javadoc only summarizes and points to.

Prerequisites: X1b, whose README section it moves; it describes X1a and X2b.

From #693's commits 5, 10, 12 and 15 (their text in javatools' README and LSP-COMPILER.md).

Validation: javatools' main and test sources compile with no warnings; the commit changes javatools'
README and LSP-COMPILER.md only.
