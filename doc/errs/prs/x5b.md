X5b: Check the editor plugins' builds in build-logic: the Plugin Verifier gate and installPlugin

What it adds. The build checks of build-logic for the IntelliJ plugin and the VS Code extension:
the Plugin Verifier offline against the catalog's IDEs, with LSP4IJ's internal APIs that the
plugin uses reviewed and listed (VerifyPluginInternalApis); installPlugin into a local IntelliJ
(InstallIntellijPluginTask); run-IDE support with the server's log tails; archive checks that keep
the build's jars whole (ArchiveChecks, CopyFileTask); the Marketplace channel's version; and test
report pruning that keeps failures' traces and the newest pass. The settings plugin passes the
build's defaults on. Why: the plugin must not ship against internal APIs nobody reviewed, or with
a jar missing its parts.

Start reading at VerifyPluginInternalApis with InternalApiPolicyTest, then
InstallIntellijPluginTask and ArchiveChecks.

Skip or skim: the tests, and PruneTestReportsTask's retention rules.

Prerequisites: none: on master alone it compiles and its tests pass.

From #693's commits 8, 10, 14, 35, 42, 43, 273, 379, 489, 561, 631, 695 and 697 (their files in
build-logic). Commit 10's build-logic changes come here, after the commits that set those files up.

Validation: javatools' main and test sources compile with no warnings; build-logic's 6 test classes
this commit adds or changes, read from their JUnit XML: 38 tests, 0 failures, 0 skipped, in the
series and on master alone.
