# IntelliJ plugin tests

How the Ecstasy IntelliJ plugin (`lang/intellij-plugin`) is tested: its unit and light tests, the
compiler playbook, which runs the shared catalog of editor scenarios in a real IntelliJ, the harness's
own tests and the Plugin Verifier. The [configuration reference](../doc/configuration.md#tests-playbooks-tours-and-the-container)
lists every playbook, tour and container property and environment variable.

## Unit and light tests

Headless unit and manifest tests live under `src/test/kotlin`. They cover project configuration/import ownership,
watchers, source graphs, lifecycle, edit guards, startup, diagnostics and packaged resources.

The plugin's light tests use it in JUnit 5: a test registers `LightEditor` (src/test) with
`@RegisterExtension`, which opens a light in-memory project with the plugin and its dependencies
loaded, and each test opens an `.x` file in an editor there. No language server runs; they check
what IntelliJ itself does in an Ecstasy file.

```bash
./gradlew :lang:intellij-plugin:test \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

## The compiler playbook

`testCompilerPlaybook` runs the shared catalog's 366 scenarios in an IntelliJ of its own: it launches
the packaged plugin with the released LSP4IJ in a disposable profile with Ultimate disabled, from the
cached signed IntelliJ distribution and JBR, with isolated configuration, plugins and indices; the
test-only probes are absent from the shipped plugin. Startup editing, focus recovery, settings
persistence and project lifecycle are separate tests in the same task, and the large-file probe runs
only with `-PintellijLargeFileProbe=true`. The [manual test plan](../doc/manual-test-plan.md) has the
fixtures and the [client compatibility limits](../doc/manual-test-plan.md#client-compatibility-limits).

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

Use `--tests '*CompilerPlaybookTest.compilerPlaybook'` to select only feature tests, and
`-PintellijPlaybookCases=X145,X146,X147,X259` to select cases. Omit the case property for the full
catalog. The compiler is the default adapter.

The status bar shows the current case and the completed and remaining counts. The driver can restore
desktop focus, so run native editors one at a time and don't type into their fixtures, or run the
playbook in its [Linux container](#the-playbook-in-a-linux-container). A failed operation stops the
run, a fixture changed during a test fails it, and mutations, completed or timed out, are not replayed.
Unexpected IDE errors fail acceptance. IntelliJ covers 355 cases fully, 9 in part (X286, X287, X288,
X303, X314, X339, X340, X354 and X355) and 2 not at all (X302 and X335); the
[acceptance reports](../doc/manual-test-plan.md#acceptance-reports) say why.

JUnit XML is under `build/test-results/testCompilerPlaybook/`. Each run's results, live
`progress.jsonl`, IDE errors, screenshots and traces are under `build/reports/compiler-playbook/run-*`,
where `ide-paths.txt` names the disposable IDE's logs. Each case's status and the IDE errors
(`ideFailures`) are in `results.json`, not in the task's summary. The errors of an upstream bug that
the playbook expects until a release fixes it are there too, as `knownIdeFailures`, and fail no run.
Partial and unselected cases do not count as full native acceptance.

Report cleanup retains the payloads of
the five newest completed runs, and of the ten newest failed runs with their traces, however many
runs passed after them; `-PplaybookRetainedRuns=N` and `-PplaybookRetainedFailedRuns=N` change those
counts, older runs, passed or failed, keep their results, and a `.keep-artifacts` marker preserves a
run. A run is complete once its IDE has closed, whether it passed or failed; a run still in progress
is left alone. Cleanup compresses a completed run's server traces (`server-trace/lsp-trace-*.jsonl.gz`)
and its client traces of 1 MiB or more; of the passing runs that keep their payloads, the newest of
each mode (features, tour, ...) keeps its traces, and the others keep their results, screenshots and
logs without them. Pass and fail are read from `results.json`.

### Driving a newer IntelliJ

IDE Starter and its driver follow the IDE they drive: 262's cannot drive 2026.3. The playbook
drives the IDE the plugin builds against, 2026.2.3, unless `-PintellijPlaybookIde=2026.3` says
otherwise; then Starter, its driver, Kodein and the coroutines come from the
`lang-intellij-next-*` versions in `gradle/libs.versions.toml`, and the plugin itself still
builds against 2026.2.3. The few classes that touch an API that differs between the two lines
have one copy per line, under `src/starter262` and `src/starter263`, and the build compiles
the one that matches. The probes that run inside the IDE are a source set of their own,
`src/playbookProbe`, compiled against the plugin's IDE, so that either line's driver calls the
same probes.

### The playbook in a Linux container

On a desktop, the playbook's IDE takes the focus, and whatever another window does reaches it:
keystrokes typed elsewhere land in its editor (X150, X283), and IntelliJ drops an editor hint
while it is not the active application (X74, X307, X312). The playbook therefore runs in a
Linux container, on Xvfb, where nothing else is on the display. The root build's tasks start it,
with the container command that `org.xtclang.docker.command` names, as the docker build does:
`docker` by default, or `-Porg.xtclang.docker.command=podman`:

```bash
./gradlew containerPlaybookBuild                                 # xdk:installDist and publishLocal, for X303, X336 and X337
./gradlew containerPlaybookIntellij -PplaybookCases=X307,X324    # IntelliJ's features session for those cases
./gradlew containerPlaybookVsCode -PplaybookCases=X307,X324      # VS Code's playbook for them
./gradlew containerPlaybook                                      # both editors, the whole catalog
```

The first run builds the image, `localhost/xvm-playbook`. The tasks run
`lang/intellij-plugin/container/playbook.sh`, which takes other Gradle arguments too, with the
engine in `XTC_CONTAINER_COMMAND` (else `docker`, or `podman` without it):

```bash
lang/intellij-plugin/container/playbook.sh playbook X257 -Plsp4ijChannel=nightly \
    -Plsp4ijVersion=<version>                                                  # with an LSP4IJ nightly
lang/intellij-plugin/container/playbook.sh gradle :lang:vscode-extension:testVscodeExtension \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true                     # the VS Code suite
```

Each run exports the checkout as it is, uncommitted changes included, and copies its run
directories to `build/reports/compiler-playbook`, as a native run does, where the same cleanup
prunes them. A run that tests first does what `containerPlaybookBuild` does when the XDK in its
slot's volumes was built from other sources than the checkout's, and says so in its log
(`xdk: rebuilding, as ...`, or `xdk: not rebuilt, ...`). The container is
aarch64 Linux on an Apple machine, with its own fonts and timing. Pin an LSP4IJ nightly's version:
the latest may not compile against the plugin.

## Harness tests

`testPlaybookHarness` runs the playbook's and the tour's harness tests, which need no IDE:

```bash
./gradlew :lang:intellij-plugin:testPlaybookHarness -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

Readiness polling accepts a successful observation once, using a monotonic deadline. Pinned Driver
`waitFor` rechecks success and can falsely report a timeout during connection replacement.
`UiWaitsTest` covers this race, actual expiry, pending reads, cancellation and null values;
`PlaybookFailureTest` retains fatal timeout/cancellation behavior. These tests, with the other
harness tests, run without opening an IDE. The wrapper only retries observations; edit/refactoring
actions remain outside polling loops.

Multi-target navigation chooses the visible Show Usages table through its locally registered
Enter callback, once. Driver's `popup.keyboard` sends a global key rather than addressing the
popup, which can leave a visible chooser unsubmitted. The helper checks row/action
validity, then native acceptance still requires closure and exact file/caret destinations.
`NavigationChooserTest` covers the binding/selection guards without opening an IDE. This is a
harness input correction, not a production LSP4IJ workaround or a replacement protocol request.

## Case notes

X147's controlled asynchronous report probe selects **Build import** through the settings
navigation list before reading `xtc.compiler.details`. Unselected pages are detached from the
component tree. Keep its EDT publication barriers and stale-response assertions when changing
settings layouts; selecting the page does not replace the production report implementation.

### Refresh and VFS regression selection

X146 additionally keeps 16 extra documents connected and schedules 64 lens, hint and semantic-token
refreshes each while a write action delays their read passes. The test temporarily raises the sandbox
IDE tab limit and restores it afterward. The untouched consumer must still show Int, then String,
then Int hints. X259 covers hint settings and connection retirement during restart. Hints stay enabled.

The refresh and move selection is X103/X118/X130/X146/X161/X162/X163/X169/
X173/X174/X175/X176/X216/X217/X218/X259. The full suite fails on any IDE error, upstream
alerts included. `PreflightedRenamesTest` also tests the production launcher
with an unset optional class loader.

X263–X265 cover compiler workspace synchronization: nested composite input aggregation,
automatic Gradle refresh/export watching, and project/folder closure during import.
Both clients preserve explicit settings and the last accepted inputs after failed refresh.
Late daemon publication after
cancellation is guarded by import identity; the configuration cache is reused across identities.
Automatic exports require an initial imported report; VS Code uses public Gradle task events in
trusted local workspaces.

X266–X268 cover the ordered library settings. The driver operates the installed Compiler settings
components, checks cancel/reset/apply and ordering, opens the compiler-selected read-only source
snapshot, restarts the server, and checks invalid-input retention and library removal/restoration.
The shared `prepareLibraryPlaybook` task produces two versions of a binary and matching sources;
neither editor bundles test binaries in source control. Use
`-PintellijPlaybookCases=X266,X267,X268` for this selection. A URI round-trip regression test
keeps case-sensitive module names in the virtual URI path because hosts normalize URI authorities.

### Machine-local JVM tuning and log support

The README describes the
[Server Runtime and Logs page, log retention and the log export](README.md#machine-local-jvm-tuning-and-log-support).
X269–X272 cover settings, restart, live/offline export and recovery from an intentional failed JVM
launch. Full editor exit/reopen has a separate two-process persistence test. Native OS save-dialog
layout and rollover stress remain manual checks.

`--tests '*CompilerPlaybookTest.settingsPersistence'` on `testCompilerPlaybook`, with the usual
compiler adapter and both lang inclusion flags, runs the settings persistence test. It starts
and completely exits two IDE processes using one disposable project/profile. See the
[settings acceptance steps](../doc/manual-test-plan.md#settings-persistence-and-layout-acceptance-ui1ui7)
for exact commands and layout checks.

X276 checks compiler-resolved annotations, aliases, shadowing and bundled ownership, including
installed decorator markup. X277 checks lexical string/escape/keyword styles against controls,
absence of broad semantic overlays and exact damage/repair recovery. It requires
TextMate token types, rejecting a plain-text lexical fallback. Select either by its stable
X ID. Normal runs retain the current color scheme.

## Plugin Verifier

`verifyPlugin` runs the IntelliJ Plugin Verifier on the built plugin zip. It checks binary
compatibility: APIs that an IDE removed or changed, classes it lacks, and dependencies it can't
resolve. What it verifies against, and the Verifier itself, come from the version catalog,
[`gradle/libs.versions.toml`](../../gradle/libs.versions.toml), so a newer IDE, LSP4IJ or Verifier
is only ever a deliberate catalog bump:

| What | Catalog entry |
|---|---|
| The IDEs: the one the plugin compiles against, and the playbook's next one | `lang-intellij-ide`, `lang-intellij-next-ide` |
| LSP4IJ | `lang-intellij-lsp4ij` |
| The Plugin Verifier | `lang-intellij-plugin-verifier` |
| The EAP that `verifyPluginEap` reports on | `lang-intellij-eap-ide` |

The Verifier runs offline. Online, it takes a dependency that the IDE doesn't bundle from the
Marketplace, as the newest release that the IDE accepts, so a new LSP4IJ release could fail the
build on the day it came out. Offline, it takes dependencies only from the plugins that
`preparePluginVerifierHome` lays out in `build/pluginVerifierHome`, the ones the build resolves for
its sandbox. A run with `-Plsp4ijVersion`, `-Plsp4ijChannel` or `-Plsp4ijPlugin` verifies the
LSP4IJ that it builds against.

`failureLevel` fails the task on compatibility problems, an invalid plugin and missing
dependencies. `verifyPluginInternalApis` then checks each IDE's internal API report against
[`verifier-lsp4ij-apis.txt`](verifier-lsp4ij-apis.txt): it fails on an internal API that the file
doesn't name, and when the LSP4IJ that the build asks for, or the one the Verifier resolved, isn't
the version that the file reviews. `verifyPlugin` always runs it, and `publishPlugin` depends on it.

The plugin uses experimental API ([#1083](https://github.com/xtclang/xvm/issues/1083)), so no
`failureLevel` can fail on it, and the Verifier's `ignoredProblemsFile` filters only compatibility
problems, not API usages. `verifyPluginExperimentalApis` checks each IDE's experimental API report
against [`verifier-experimental-apis.txt`](verifier-experimental-apis.txt) instead: it fails on an
experimental API that no entry accepts, naming the API and the class that uses it, and on an entry
that no report uses any more, so the file shrinks with the uses and a removed API can't come back
unreviewed. An entry is one line, `<API> = <reason>`, where the API is a class, which accepts its
members, or one of its members, by the exact name that the report gives it, without parameters. The
reason says why the plugin needs the API and what would let it go, such as a stable replacement or
the LSP4IJ release that stabilizes it, so that adding an entry is a review of the API, and a later
LSP4IJ or IDE bump can tell when the entry is no longer needed. Replace a use with stable API where
one exists rather than add an entry. `verifyPlugin` always runs the check, and `publishPlugin`
depends on it; `build/reports/verifyPluginExperimentalApis/summary.txt` counts the uses by IDE and
by entry.

```bash
./gradlew :lang:intellij-plugin:verifyPlugin
```

The reports are in `build/reports/pluginVerifier/<IDE build>/plugins/org.xtclang.idea/<version>/`,
one directory per IDE, where `dependencies.txt` shows the LSP4IJ that was verified against. CI runs
`verifyPlugin` in its main build when a run verifies the plugin, and uploads the reports.

`verifyPluginEap` verifies the plugin against the IntelliJ EAP that the catalog pins,
`lang-intellij-eap-ide`: a Maven build of the next major from JetBrains' snapshots repository, which
has the EAP before its installers are out. It is a report only. No finding fails it, nothing in
`check` or `build` runs it, and the experimental and internal API checks don't read it. It downloads
and extracts a third IDE of about 1.5 GB, so CI doesn't run it. To look at a newer EAP, bump the
entry, then run it and read `build/reports/pluginVerifierEap/`:

```bash
./gradlew :lang:intellij-plugin:verifyPluginEap
```

## LSP4IJ versions

Ordinary builds, `runIde`, the native playbook, `verifyPlugin` and `installPlugin` use the Marketplace
version that the catalog pins, `lang-intellij-lsp4ij` in
[`gradle/libs.versions.toml`](../../gradle/libs.versions.toml). To test an unpushed local repair, first
run `prepareSandbox` in its checkout, then pass the same explicit override to the XVM task:

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
  --tests '*CompilerPlaybookTest.compilerPlaybook' \
  -Plsp4ijPlugin="$HOME/src/lsp4ij/build/idea-sandbox/IC-2024.2/plugins/lsp4ij" \
  -PintellijPlaybookCases=X130,X138,X139,X146,X162,X181,X185,X259 \
  -Plsp.adapter=compiler -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

`lsp4ijPlugin` must be an absolute path to the built plugin directory containing `lib/`. Gradle's
`localPlugin` dependency handles the compile/test sandbox; Starter copies that same directory
instead of downloading the Marketplace release. The native report records its path, descriptor
version and SHA-256 of sorted relative filenames and contents; startup verifies the loaded version.
The directory contents are declared task inputs, including when the snapshot version stays the
same. Omit the property to return to the released dependency. Using the built directory avoids
the Gradle plugin's temporary ZIP metadata extraction invalidating configuration-cache reuse.
No local path or snapshot is committed as a default, and no plugin is published by this task.

To test LSP4IJ fixes that are merged but not released, take LSP4IJ from a Marketplace channel
instead. `-Plsp4ijChannel=nightly` takes the newest nightly that the IDE line accepts, which
LSP4IJ's own build publishes to the Marketplace's nightly channel. `-Plsp4ijVersion=<version>`
names a version, from that channel or, without one, from the default channel:

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
  --tests '*CompilerPlaybookTest.compilerPlaybook' \
  -Plsp4ijChannel=nightly \
  -PintellijPlaybookCases=X304,X306 \
  -Plsp.adapter=compiler -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

The compile classpath, `runIde` and the playbook's IDE all take that version, and the native report
records it with its channel. Finding the newest nightly asks the Marketplace on each build, so a
newer one invalidates the configuration cache. Such a version can't be published:
`verifyPluginInternalApis` accepts only the version that its policy names. `lsp4ijPlugin` takes
neither property.

The release build keeps the Ecstasy compatibility bridges for the catalog's LSP4IJ; a run against
a locally repaired LSP4IJ does not remove them from the published plugin. See the
[client limits](../doc/manual-test-plan.md#client-compatibility-limits).

## Debugging

The shared **Run Plugin in IDE** run configuration ([`.run/`](../../.run/README.md)) launches the
development IDE; Debug (`Shift+F9`) instead of Run debugs the plugin's code in it. The language server
runs in a process of its own: a debug port for `xtcLanguageServer` on LSP4IJ's **Language Servers** page
starts it with JDWP on that port, for a Remote JVM Debug configuration to attach to. Light tests debug
from the gutter, as any JUnit test does.

## References

- [IntelliJ Platform SDK — Testing Overview](https://plugins.jetbrains.com/docs/intellij/testing-plugins.html)
- [IntelliJ Platform SDK — Tests and Fixtures](https://plugins.jetbrains.com/docs/intellij/tests-and-fixtures.html)
- [IntelliJ Platform SDK — Light and Heavy Tests](https://plugins.jetbrains.com/docs/intellij/light-and-heavy-tests.html)
- [IntelliJ Platform Gradle Plugin — Testing Extension](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-testing-extension.html)
- [Integration Tests for Plugin Developers (Feb 2025)](https://blog.jetbrains.com/platform/2025/02/integration-tests-for-plugin-developers-intro-dependencies-and-first-integration-test/)
- [Integration Tests: API Interaction (Mar 2025)](https://blog.jetbrains.com/platform/2025/03/integration-tests-for-plugin-developers-api-interaction/)
- [IntelliJ Platform SDK — IDE Development Instance](https://plugins.jetbrains.com/docs/intellij/ide-development-instance.html)
