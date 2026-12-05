Check the editor plugins' builds in build-logic: the Plugin Verifier gate, installPlugin and test timing

build-logic gains the build checks of the IntelliJ plugin and the VS Code extension: the Plugin
Verifier, offline against the catalog's IDEs, with the LSP4IJ internal APIs that the plugin uses
reviewed and listed (VerifyPluginInternalApis); installPlugin into a local IntelliJ
(InstallIntellijPluginTask); run-IDE support with the server's log tails; archive checks that keep
the build's jars whole (ArchiveChecks, CopyFileTask); the Marketplace channel's version; test report
pruning that keeps failures' traces and the newest pass; and TestTimingReportTask, which logs where
a test task's time went (wall time against test time, by package area and class-name prefix, and the
slowest classes and tests) and writes a Markdown copy for a CI job summary. The settings plugin
passes the build's defaults on.

Why: the plugin must not ship against internal APIs nobody reviewed, or with a jar missing its
parts.

It stands alone: on master by itself it compiles and its tests pass.

Validation: build-logic's six test classes pass, 38 tests, here and on master alone; javatools
compiles with no warnings.
