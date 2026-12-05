Update the version catalog, detect test hangs by CPU, and set the build's defaults for lang

The version catalog takes LSP4IJ 0.30.2, IntelliJ 2026.2.3 and the newer IDE the playbook can drive,
the Plugin Verifier and ZIP Signer, the IDE Starter's test libraries, and lang's opt-in static
analysis tools (detekt, PMD). Its tree-sitter comments say that the version is the source of both
the CLI and the runtime library.

javatools' and javatools_utils' tests detect a hang by the CPU a test stops using rather than by
wall-clock time, through the hang-detection fixtures on master, and the tests that waited on a clock
wait through them.

The root build gains the container playbook tasks. The build's defaults: the language server's
compiler adapter, more metaspace for Gradle, the XDK's libraries as one catalog bundle, javatools'
build info from XTC_COMMIT and XTC_BRANCH in a tree without .git (as in the playbook container), and
javatools' errorListenerTest task.

Why: the editors' builds and CI need these; none of it changes the compiler or the runtime.

Validation: javatools compiles with no warnings; the six test classes it changes pass: 63 tests, 5
skipped (XtcProjectCreatorIntegrationTest's 4, which need RUN_INTEGRATION_TESTS, and a LexerTest
case that master disables).
