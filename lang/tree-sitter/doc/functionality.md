# Tree-sitter LSP Functionality

This document describes the Tree-sitter adapter's capabilities and limitations. The
[manual test plan's appendix](../../doc/manual-test-plan.md#appendix-features-by-adapter) compares it
with the compiler and mock adapters.

## What tree-sitter provides well

Tree-sitter is the syntax and structure layer of the Tree-sitter LSP adapter, which is selected explicitly; the
compiler adapter is the default:

- fast incremental parsing
- error-tolerant parsing of incomplete or invalid code
- document symbols / outline
- same-file navigation and references by syntax/name
- selection ranges and folding ranges
- syntax-aware completion context classification
- syntax-aware code actions such as organize imports, auto-import candidates, and doc comments
- semantic-token classification from AST context
- on-type formatting and document/range formatting

The implementation is `TreeSitterAdapter` in [`lang/lsp-server`](../../lsp-server/).

## What tree-sitter cannot do alone

Tree-sitter does not compile. Without the compiler adapter it cannot:

- resolve exact receiver types across files
- compute truly semantic member completions
- resolve declarations/implementations with full type awareness
- produce semantic diagnostics
- provide compiler-checked refactorings and quick fixes

## Other features

- context-aware completions
- auto-imports from the workspace index; document links only for URLs in comments and strings,
  not for imports
- read and write kinds in document highlights
- semantic tokens, on by default
- IntelliJ-side Enter repair to complement LSP on-type formatting where the editor does not
  reliably send the first Enter-after-`{` through LSP
