Give the documentation lowercase names, and bring AGENTS.md and the guides up to date

The documentation moves to lowercase names (doc/documentation.md, javatools/lsp-compiler.md), and
the links to it follow. AGENTS.md says when lang's two build flags are on (gradle.properties and
CI's push and pull request builds leave them off; CI turns them on in the jobs that check lang, and
a manual run of commit.yml for every lang check) and how inline comments follow the surrounding
code.

lsp-compiler.md runs its focused tests through javatools' errorListenerTest and lang's
embeddingConsumerTest, names the test classes as they are, states the breaking change for Java
callers in its compatibility list and its migration guide, and describes the TypeInfo diagnostics
publication window and the state that clone() shares and footprint() reports between compiles.
xtc-cli.md names the IntelliJ plugin Ecstasy; the README's quickstart names xec as xtc run's alias;
doc/documentation.md names the grammar doc/bnf.x; and doc/build.md and xunit's README use American
spelling.

Why: the documents follow the build and the names the commits before use, and say what the code
does.

Validation: javatools compiles with no warnings; besides the documentation, the commit changes one
comment in javatools' build.gradle.kts.
