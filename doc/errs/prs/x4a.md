Run and test programs from the editors through xtc, xunit and the Gradle plugin

xtc deduces a project's modules and its test module: a named module in src/main/x is found beside
other sources, and xtc test, run and build take a project's test module with its modules, linking
them from the project's binary directory and compiling the test module again when one of them
changed.

xunit's engine reports tests as JSON events of its own (JsonExecutionListener), and reports a test
that throws other than by failing an assertion as aborted, keeping its later exceptions.

The Gradle plugin's run and test tasks take debug settings for Gradle-mode runs and pass them to the
forked launcher; testXtc runs whenever a tool reads its test report instead of coming from the build
cache; and a module compiled in another copy of the project is not reused. The snapshot workflow
names the oldest VS Code the extension installs on. xtc-cli.md and the plugin's and xunit's READMEs
describe running, testing and debugging, including xtc's --debug, which comes with the debugger in
the next commit.

Why: the editors run and test programs through xtc, xunit and the Gradle plugin.

Also: ModuleInfo.DirNode.m_fileSrc and FileNode.m_text are final.

Validation: javatools compiles with no warnings; ModuleInfoTest, CompilerTimestampTest and four
Gradle plugin test classes pass: 140 tests, 7 skipped (the plugin's
ConfigurationCacheCompatibilityTest, which needs RUN_INTEGRATION_TESTS).
