X5d: Give the documentation lowercase names, and bring AGENTS.md and the guides up to date

What it adds. The documentation moves to lowercase names (doc/documentation.md,
javatools/lsp-compiler.md), and the links to it follow. AGENTS.md says when lang's two build flags
are on (gradle.properties and CI's push and pull request builds leave them off, a manual run of
commit.yml turns them on) and how inline comments follow the surrounding code. lsp-compiler.md runs
its focused tests through javatools' errorListenerTest (X5c) and lang's embeddingConsumerTest, and
javatools' build names the renamed document where it registers errorListenerTest. xtc-cli.md names
the IntelliJ plugin Ecstasy, and doc/build.md and xunit's README use American spelling. Why: the
documents follow the build and the names the earlier commits use.

Start reading at AGENTS.md.

Changed in review: lsp-compiler.md names the merged test classes, ErrorListenerCancelTest and
AstTreeCopyTest, where it named the classes they replace. EmbeddingSupport's two analyzeIncomplete
Javadocs, which point to the document's detailed boundaries, name it lsp-compiler.md.

Prerequisites: X5c and the commits before it, which it describes; the renamed documents are X2c's
and doc/documentation.md, which master has.

From #693's commits 21, 42, 123, 125, 284 and 431 (their documentation outside lang/).

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes;
besides the documentation, the commit changes one comment in javatools' build.gradle.kts.
