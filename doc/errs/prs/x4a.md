X4a: Run and test from the editors: xtc's project modules, xunit's JSON events, the Gradle plugin

What it adds. xtc deduces a project's modules and its test module: a named module in src/main/x is
found beside other sources, and xtc test, run and build take a project's test module with its
modules, linking them from the project's binary directory and compiling the test module again
when one of them changed. xunit's engine reports tests as JSON events of its own
(JsonExecutionListener), and reports a test that throws other than by failing an assertion as
aborted, keeping its later exceptions. The Gradle plugin's run and test tasks take debug settings
for Gradle-mode runs and pass them to the forked launcher, testXtc runs whenever a tool reads its
test report instead of coming from the cache, and a module compiled in another copy of the
project is not reused. The snapshot workflow names the oldest VS Code the extension installs on.
Why: the editors run and test programs through xtc, xunit and the plugin.

Start reading at tool.ModuleInfo (withProjectModules, isProjectChanged) and tool.Compiler, then
xunit_engine's JsonExecutionListener and TestExecutor, then the plugin's XtcRunTask, XtcTestTask
and ForkedCommandLineBuilder.

Skip or skim: the tests, xtc-cli.md and the plugin's and xunit's READMEs, which describe running,
testing and debugging; xtc's --debug, which they describe, comes with X4c.

Prerequisites: none to compile: on master alone it compiles and its tests pass (ModuleInfoTest
without the cases X1a-X3 add). In the series it stacks on X3, whose ModuleInfo it changes.

From #693's commits 27, 96, 98, 105 (the plugin README's debug section), 107, 116, 117, 178, 199,
204, 244 and 383 (their files outside lang/, except tool.Runner, which X4c carries with the debug
options; Runner's part of commit 178 comes with it).

Validation: javatools' main and test sources compile with no warnings; ModuleInfoTest,
CompilerTimestampTest and the plugin's 4 test classes this commit adds or changes, read from their
JUnit XML: 140 tests, 0 failures, 7 skipped (the plugin's ConfigurationCacheCompatibilityTest, which
needs RUN_INTEGRATION_TESTS). On master alone: 138 tests, 0 failures, the same 7 skipped. The
snapshot workflow parses as YAML.
