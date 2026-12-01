X5c: Catalog versions, test hang detection, build defaults and the build documentation

What it adds. The version catalog's LSP4IJ 0.30.1, IntelliJ 2026.2.3 and the newer IDE the playbook
can drive, the Plugin Verifier and ZIP Signer, the IDE Starter's test libraries, and the opt-in
static analysis tools of lang (detekt, PMD). javatools' and javatools_utils' tests detect a hang by
the CPU a test stops using instead of by wall-clock time, through #811's fixtures (X2a), and the
tests that waited on a clock wait through them. The root build gains the container playbook tasks.
The build defaults: the language server's compiler adapter by default, more metaspace for Gradle,
the XDK's libraries as one catalog bundle, javatools' build info from XTC_COMMIT and XTC_BRANCH in a
tree without .git (the container's), and javatools' errorListenerTest task. The documentation moves
to lowercase names (doc/documentation.md, javatools/lsp-compiler.md), and AGENTS.md, the READMEs,
doc/build.md and xtc-cli.md describe the build. Why: the editors' builds and CI need these, and none
of it changes the compiler or the runtime.

Start reading at gradle/libs.versions.toml, then javatools' build.gradle.kts and the test edits
(EmbeddingSupportTest, RuntimeRetentionTest), then the root build.gradle.kts.

Skip or skim: the documentation changes and moves.

Prerequisites: X1a-X4b for its edits of their tests and documents; the catalog and build files
alone are independent.

From #693's commits 8, 10, 21, 42, 100, 123, 125, 146, 148, 194, 279, 284, 309, 317, 325, 364,
379, 431, 497, 569 and 696 (their files outside lang/ and build-logic). Commit 10's
version-catalog changes come here, after the commits that set the catalog up.

Validation: javatools' main and test sources compile with no warnings; the 7 test classes this
commit changes, read from their JUnit XML: 94 tests, 0 failures, 5 skipped
(XtcProjectCreatorIntegrationTest's 4, which need RUN_INTEGRATION_TESTS, and one LexerTest case that
master disables).
