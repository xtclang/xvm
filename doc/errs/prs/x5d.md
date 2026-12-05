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
lsp-compiler.md describes the reviewed code: PartialAnalysis has no three- to six-argument
constructors, and the binding classes are new, so no caller migrates their imports. It adds the
TypeInfo diagnostics publication window, the state master's clone() shares and footprint()
between compiles. It says once why BLACKHOLE went, and states the breaking change for
Java callers once in the compatibility list and once in the migration guide, without a release
number. The file appendix is gone: it covered 141 of the 231 javatools files the series changes,
described null checks the boundary rule removed, and would go stale with every change.

Changed after the review: the documents say what the code does, without history, filler or claims
it no longer bears out. AGENTS.md says that CI turns lang's flags on in the jobs that check lang,
which run when a change touches lang's inputs. The README's quickstart names xec as `xtc run`'s
alias, which Launcher's help gives, not `xtc build`'s, and loses "comprehensive" and
"production-ready"; doc/documentation.md names the grammar doc/bnf.x, not bnf.txt. javatools' README
and lsp-compiler.md drop "now", "no longer", the follow-up links and the binary AST's removal,
which is master's. xunit's README loses master's trailing space on a line it respells.

Prerequisites: X5c and the commits before it, which it describes; the renamed documents are X2c's
and doc/documentation.md, which master has.

From #693's commits 21, 42, 123, 125, 284 and 431 (their documentation outside lang/).

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes;
besides the documentation, the commit changes one comment in javatools' build.gradle.kts.
