Describe the compiler's support for the language server in javatools/LSP-COMPILER.md

LSP-COMPILER.md describes how the compiler serves the language server: one editor request through
the compiler, source snapshots and compilation outcomes, diagnostics, cancellation and reporting
scopes, the semantic facts kept from validation, declaration analysis of unfinished source with
analyzeIncomplete's detailed boundaries, AST traversal and copying with the partial-analysis
package, and constant pools (a host reads a compilation's pool through Compilation.pool()), caches
and dependency inputs. It covers the error-listener contract, the compilation outcomes and the
incomplete-source analysis of the next commit together.

The README's error-listener section moves into it, and the README gains a shorter architecture
overview that points to it.

Documentation only.
