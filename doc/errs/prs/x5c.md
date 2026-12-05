X5c: Catalog versions, test hang detection and build defaults

What it adds. The version catalog's LSP4IJ 0.30.2, IntelliJ 2026.2.3 and the newer IDE the
playbook can drive, the Plugin Verifier and ZIP Signer, the IDE Starter's test libraries, and the
opt-in static analysis tools of lang (detekt, PMD). javatools' and javatools_utils' tests detect a
hang by the CPU a test stops using instead of by wall-clock time, through #811's fixtures,
and the tests that waited on a clock wait through them. The root build gains the container
playbook tasks. The build defaults: the language server's compiler adapter by default, more
metaspace for Gradle, the XDK's libraries as one catalog bundle, javatools' build info from
XTC_COMMIT and XTC_BRANCH in a tree without .git (the container's), and javatools'
errorListenerTest task. Why: the editors' builds and CI need these, and none of it changes the
compiler or the runtime.

Start reading at gradle/libs.versions.toml, then javatools' build.gradle.kts and the test edits
(EmbeddingSupportTest, RuntimeRetentionTest), then the root build.gradle.kts.

Skip or skim: the small edits of the plugin's project delegate and .gitignore.

Changed in review: ParserRecoveryTest is no longer this commit's: its parses go through X3's
PartialParse, which waits on the watchdog. The other tests' edits are as before, on the review's
versions of the tests.

Changed after the review: LSP4IJ 0.30.2 (released 2026-11-30, with eleven of our fixes) in place of
0.30.1; the plugin's bridges of those fixes went with it, in the Lang commit. The catalog's
tree-sitter comments no longer say that the CLI must match jtreesitter's major.minor, which it
doesn't (0.26.13 and 0.27.0): its version is the CLI's and the runtime library's source.

Prerequisites: X1a-X4c for its edits of their tests; the catalog and build files alone are
independent.

From #693's commits 8, 10, 42, 100, 146, 148, 194, 279, 309, 317, 325, 364, 379, 497, 569 and 696
(their files outside lang/ and build-logic, except the documentation, which is X5d). Commit 10's
version-catalog changes come here, after the commits that set the catalog up.

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes; the
6 test classes this commit changes, read from their JUnit XML: 63 tests, 0 failures, 5 skipped
(XtcProjectCreatorIntegrationTest's 4, which need RUN_INTEGRATION_TESTS, and one LexerTest case that
master disables).
