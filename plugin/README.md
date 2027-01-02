# Ecstasy Gradle Plugin

The plugin compiles Ecstasy sources, runs programs and executes XUnit tests. Compiles
reuse a compiler process across tasks and builds: see [Embedded Compilation](#embedded-compilation).

## Table of Contents

- [Overview](#overview)
- [Configuration](#configuration)
  - [Basic Setup](#basic-setup)
  - [Launcher Configuration](#launcher-configuration)
  - [Compilation Configuration](#compilation-configuration)
  - [Embedded Compilation](#embedded-compilation)
  - [Runtime Configuration](#runtime-configuration)
  - [Test Configuration](#test-configuration)
- [Build Lifecycle](#build-lifecycle)
- [Module Path Resolution](#module-path-resolution)
- [IDE Model](#ide-model)
- [Debugging](#debugging)
- [Performance Optimization](#performance-optimization)
- [Troubleshooting](#troubleshooting)
- [Architecture](#architecture)
  - [Launcher System](#launcher-system)
  - [Programmatic API Access](#programmatic-api-access)
  - [Compiler Process Lifecycle](#compiler-process-lifecycle)
  - [Publishing Modules](#publishing-modules)
- [Configuration Cache Compatibility](#configuration-cache-compatibility)
- [Contributing](#contributing)

## Overview

Each Gradle source set gets an Ecstasy source directory and a compile task. For example, `compileXtc`
compiles `src/main/x` into `build/xtc/main/lib`. The `compileTestXtc` task compiles `src/test/x` with
the main modules on its module path. Use `runXtc` to run a program and `testXtc` to run its tests.
A program that `runXtc` runs in `attached` mode, the default, reads what you type, or what you pipe into
Gradle. If a build runs several programs, piped input may all go to the first. Tests have no input.

## Configuration

### Basic Setup

Apply the plugin in `build.gradle.kts` and replace `X.Y.Z` with the plugin version.

```kotlin
plugins {
    id("org.xtclang.xtc-plugin") version "X.Y.Z"
}
```

### Launcher Configuration

By default, Gradle compiles in a JVM that it keeps for later compiles, and starts a JVM for each run or test task and
waits for it to finish. Change `executionMode` on `xtcCompile`,
`xtcRun` or `xtcTest` to set a project convention, or use `--mode` on an individual task.

| Mode | Tasks | What Gradle does |
| --- | --- | --- |
| `attached` (default of run and test) | Compile, run, test | Starts a fresh JVM, forwards its output and waits for its exit code. |
| `embedded` (default of compile) | Compile | Calls the compiler API in a reusable JVM. The first compile starts it. |
| `detached` | Run, test | Starts a background JVM and returns immediately. Logs go to timestamped files under `build/xtc` by default. |

The `xtcDefaultExecutionMode` property and `--mode` accept upper or lower case. `embedded`
as the build default leaves run and test tasks in `attached` mode. Explicitly asking a run or test
task to execute `embedded` fails, as does asking a compile task to run `detached`.

For example, this starts a service that runs on after the build.

```kotlin
import org.xtclang.plugin.launchers.ExecutionMode

xtcRun {
    executionMode = ExecutionMode.DETACHED
}
```

### Compilation Configuration

Set compiler options once in `xtcCompile` (`XtcCompilerExtension`). All compile tasks in the project
inherit them, including `compileTestXtc`. A task can override a convention. The plugin resolves the
module path from `xtcModule` dependencies unless you supply a [custom path](#manual-override-advanced).

```kotlin
xtcCompile {
    strict = true
    enableAssertions = true
}
```

`jvmArg(...)` and `jvmArgs(...)` append to the inherited arguments. `setJvmArgs(...)` or `jvmArgs.set(...)`
replaces that list. The launcher prepends its own options, including `--enable-native-access=ALL-UNNAMED`
and, by default, `-ea`. Set `enableAssertions = false` to omit `-ea`.

### Embedded Compilation

The first compile starts a separate JVM and loads the compiler and shared libraries. Later compiles
can reuse them, even on the next build. This saves the most time when you compile several projects
or repeatedly rebuild a small module.

Use the XDK of the plugin's version. With an older one, whose compiler lacks the call that compiles a
set of modules, the compile fails and says so. To start a compiler JVM for each task instead, add one
line to `gradle.properties`, or pass it with `-P` for one build.

```properties
xtcDefaultExecutionMode=attached
```

An included build in a composite reads its own `gradle.properties`. Use `-P` to pass a setting across
the composite, or use a Gradle project property in the environment, for example
`ORG_GRADLE_PROJECT_xtcEmbeddedMaxKeptProcesses=2`.

#### How much to keep

By default, one compiler stays available for 15 minutes after its last compile or until the Gradle
daemon exits. Each compiler uses the selected Java toolchain and has its own heap.

| Goal | Setting on `xtcCompile` |
| --- | --- |
| Release the compiler at the end of each build | Set `embeddedMaxKeptProcesses = 0`. Tasks in the build still share an isolated JVM. |
| Alternate between two sets of JVM arguments | Set `embeddedMaxKeptProcesses = 2` if you have memory for both. |
| Step from plugin code into the compiler | Set `embeddedKeepBetweenBuilds = false` to [compile inside Gradle](#debugging). A compiler crash or heap exhaustion can then take down the Gradle daemon. |

For example, this `build.gradle.kts` block keeps two configurations warm with up to 1 GiB of heap
each. Put it in a convention plugin to share the settings across projects.

```kotlin
xtcCompile {
    embeddedMaxHeap = "1g"
    embeddedMaxKeptProcesses = 2
}
```

| `xtcCompile` setting | Gradle property | Default |
| --- | --- | --- |
| `executionMode` | `xtcDefaultExecutionMode` | `embedded` |
| `embeddedKeepBetweenBuilds` | `xtcEmbeddedKeepBetweenBuilds` | `true` |
| `embeddedMaxHeap` | `xtcEmbeddedMaxHeap` | One quarter of the machine's or container's memory, capped at 4 GiB, or a larger initial heap in `jvmArgs` |
| `embeddedMaxKeptProcesses` | `xtcEmbeddedMaxKeptProcesses` | `1` (range `0` to `3`) |

Use the same retention limit across projects sharing a compiler pool. Conflicting limits fail the build.
Lowering the limit takes effect even when the compile tasks are up to date. Changing the heap takes
effect the next time a compile runs. Neither change invalidates compiled modules by itself.

#### Checking reuse

Run with `--info` and look for `Using compiler process <pid> after <n> compile(s)`. The same PID
and an increasing count show reuse. An `UP-TO-DATE` or `FROM-CACHE` task needs no compiler.
To exercise the compiler twice with unchanged sources, run this command twice in the same project.

```bash
./gradlew compileXtc --rerun --no-build-cache --info
```

Changing the toolchain, XDK or JVM arguments can start a new process. If the build reports
`EMBEDDED compiles run ATTACHED instead`, it also gives the [reason](#when-the-compiler-runs-attached).

#### Differences from the command line

With `rebuild = false`, a task keeps its modules if nothing that they were made from changed, except for the
compiler: the sources, the resources, the libraries on the module path and the task's settings. Otherwise it
compiles all of them. A forked compile decides for each module, by whether its file is as new as its sources
and resources. An embedded one compares content, with a record that the last embedded compile left in
`build/xtc/<sourceSet>/.xtc-compiled`. Without that record, as after a forked compile or a restore from the
build cache, or if the task has `outputFilenames`, it compiles them. Warnings of kept modules are not
repeated. A source that a module embeds as a `File` keeps the time that it had at the last compile. Use
Gradle's `--info` for compiler activity.

`showVersion`, `stdoutPath` and `stderrPath` do the same as for a forked compile, except that what the
compiler prints by itself, not as a diagnostic, stays in the build's log if the compile runs in the daemon. `verbose` prints what
became of each module and the files written, in place of the command line's stages.
A compile inside Gradle (`embeddedKeepBetweenBuilds = false`) leaves what the compiler prints with
`System.out` in the build's output.

Run and test tasks always use their own JVMs.

### Runtime Configuration

**Extension**: `XtcRuntimeExtension`

**Note**: In most cases, you don't need to configure the module path manually. The plugin automatically resolves:
- All dependencies declared with `xtcModule(...)` in your build file
- Compiled Ecstasy modules from all project dependencies (including composite builds)
- Build output directories from the current project and its dependencies

**Minimal Configuration** (recommended for most projects):
```kotlin
xtcRun {
    // The module to run - this is usually all you need! Its method is run by default
    moduleName("myapp")
}
```

**Full Configuration** (for advanced scenarios):
```kotlin
import org.xtclang.plugin.launchers.ExecutionMode

xtcRun {
    // A module, its method and its arguments
    module {
        moduleName = "myapp"
        methodName = "run"  // the default
        moduleArgs("arg1", "arg2")
        inject("greeting", "hello")  // this module's own injection, after the extension's
    }

    // Injections of every module, as `xtc run -I name=value`
    inject("db.url", "jdbc:h2:mem:")

    // Custom module path (only if you need to override automatic resolution)
    modulePath.from(files("runtime/modules"))

    // JVM arguments of the forked JVM
    jvmArgs("-Xmx1g")

    // Execution mode
    executionMode = ExecutionMode.ATTACHED  // A forked JVM (default)
}
```

A task that names its own modules (`moduleName`, `moduleNames`, `module { }`) runs those instead of its extension's
(`xtcRun`'s, or `xtcTest`'s for a test task); a task that names none runs the extension's. Within the extension or a
task, those calls add, and `setModuleNames(...)`/`setModules(...)` replace.

**Injections** are what a module injects by name, `@Inject("greeting") String greeting`, as `xtc run -I` and
`xtc test -I` give them: `inject(name, value)` adds one, and `injections` holds them as `name=value`. A module runs
with the extension's, then those that the task adds, then its own, then the task's `--inject` options:

```bash
./gradlew runXtc --inject=greeting=hi --inject=greeting=hello
./gradlew testXtc --inject=db.url=jdbc:h2:mem:
```

The module gets them as `xtc run -I` gives them: a `String` that it injects by the name gets the last value, a
`List<String>` every value, and an enum, such as `Boolean`, or another type made from text, such as `Int`, the last
value converted. A null value, such as an environment variable that is not set, is refused, and so are names that
start with `xvm.xunit.`, which are reserved for xunit. Do not inject secrets: a run has its injections on its
command line, which other processes can read.

### Test Configuration

**Extension**: `XtcTestExtension`

**Note**: In most cases, you don't need to configure the module path manually. The plugin automatically resolves:
- All dependencies declared with `xtcModule(...)` in your build file
- Compiled Ecstasy modules from all project dependencies (including composite builds)
- Build output directories from the current project and its dependencies

**Minimal Configuration** (recommended for most projects):
```kotlin
xtcTest {
    // Test module - this is usually all you need!
    moduleName("myapp")
}
```

**Running Chosen Tests**:

`testXtc` runs all of the test module's tests unless its options choose some, by their paths in the
module; each option can be given more than once, and xunit runs the tests that any of them selects:

| Option | Effect |
|--------|--------|
| `--test-package=<path>` | Runs the tests of a package, such as `tests` |
| `--test-class=<path>` | Runs the tests of a class, such as `tests.MathTest` |
| `--test-method=<path>` | Runs one test method, such as `tests.MathTest.adds`, or a module-level test by its name |
| `--test-report=json` | Also prints xunit's `json` report, an event per line, for a tool that reads the execution from the output, such as an IDE; xunit refuses a report it does not know |

```bash
./gradlew testXtc --test-class=tests.MathTest --test-method=tests.OtherTest.works
./gradlew testXtc --module=MyAppTest --test-report=json
```

The editors' test runs in Gradle mode use these options. `--inject` and `xtcTest`'s `inject` give the tested
code its injections, as for a run.

**Skipping Tests**:

The plugin supports standard Gradle/Maven conventions for skipping tests during development:

| Flag | Effect |
|------|--------|
| `-PskipTests` | Skips all Ecstasy tests (`testXtc`) across all projects (recommended) |
| `-PskipAllTests` | Skips both Java tests (`test`) and Ecstasy tests (`testXtc`) |
| `-x :project:testXtc` | Excludes a specific project's Ecstasy test task only (not subprojects) |
| `-x test` | Excludes Java tests only |

> **Note**: The `-x` flag only excludes the specifically named task, not tasks in subprojects.
> Use `-PskipTests` to skip all Ecstasy tests across all projects in a multi-project build.

**Examples**:
```bash
# Skip all Ecstasy tests during rapid iteration (recommended)
./gradlew build -PskipTests

# Skip all tests (Java and Ecstasy) during development
./gradlew build -PskipAllTests

# Exclude a specific project's test task only
./gradlew build -x :myproject:testXtc
```

## Build Lifecycle

### Standard Build Flow

1. **Configuration**: the plugin applies Gradle's Java plugin, gives each source set an `x` source directory and a
   compile task (`compileXtc`, `compileTestXtc`), and registers the XDK and javatools configurations.

2. **Compilation** (`compileXtc`): after `extractXdk` has extracted the XDK's core modules to `build/xtc/xdk/lib`,
   the task resolves the module path and javatools.jar, runs the compiler in its execution mode, and writes the
   source set's modules to `build/xtc/main/lib`, its resources going to `build/xtc/main/resources`.

3. **Test compilation** (`compileTestXtc`): runs after `compileXtc` and compiles the test sources into
   `build/xtc/test/lib`, with the main modules on its module path.

4. **Lifecycle**: each source set's `classes` task depends on its compile task, so `build` compiles every source
   set; `testXtc` runs with `check`.

### Task Dependencies

```
extractXdk → compileXtc → classes → build
                ↓
          compileTestXtc → testClasses
```

### Incremental Compilation

Gradle tracks the source files, resources, module dependency APIs, compiler settings and generated
modules. It can skip a task when those inputs and outputs are unchanged. Changing only a dependency's
method body can leave the task up to date if its API stays the same.

Ordinary rebuilds can share byte-identical outputs across execution modes. With `strict = true`,
the plugin also tracks the execution mode because diagnostics can differ. A strict embedded compile also tracks `XTC_CACHE_DIR` and the JVM options in the
environment. The Gradle build cache stores task outputs. The [compiler process](#embedded-compilation)
retains loaded compiler state in memory. Either can be used without the other.

## Module Path Resolution

The module path determines where the Ecstasy compiler and runtime look for dependencies.

**Important**: The plugin automatically resolves the module path for you. You rarely need to configure it manually.

### Automatic Resolution (Default Behavior)

The plugin automatically builds the module path from:

1. **XDK Contents**: the XDK's core modules, such as `ecstasy.xtc`, from `build/xtc/xdk/lib`

2. **Ecstasy Module Dependencies**: the files of the dependencies declared with `xtcModule(...)`, and for another
   source set with its own configuration, such as `xtcModuleTest(...)`, from other projects of the build, composite
   builds included, or from a repository

3. **Project Build Outputs**: the `build/xtc/<source set>/lib` directories that exist

A compile gets the dependencies and outputs of its own source set and of `main`, so main code does not see what only
the tests declare. `runXtc` and `testXtc` get those of every source set.

**This means**:
- For **single projects**: Just declare dependencies, the plugin handles the rest
- For **composite builds**: All project dependencies are automatically discovered and included
- For **runtime**: `xtcRun` includes everything compiled by your dependencies

### Manual Override (Advanced)

For a custom layout, set `modulePath` explicitly. It replaces the `xtcModule` dependency entries.
The XDK modules and source set outputs stay on the path.

```kotlin
xtcCompile {
    modulePath.from(files("custom/modules"))
}
```

### Example Resolution

For a project with dependencies:
```kotlin
dependencies {
    xtcModule("org.xtclang:lib-json:1.0.0")
    xtcModuleTest("org.xtclang:lib-test:1.0.0")
}
```

**Module Path** (main compilation):
```
[
  build/xtc/xdk/lib/,
  <Gradle cache>/lib-json-1.0.0.xtc,
  build/xtc/main/lib/
]
```

**Module Path** (test compilation):
```
[
  build/xtc/xdk/lib/,
  <Gradle cache>/lib-json-1.0.0.xtc,
  <Gradle cache>/lib-test-1.0.0.xtc,
  build/xtc/main/lib/,
  build/xtc/test/lib/
]
```

## IDE Model

`exportXtcLspModel` writes what the Ecstasy editors' language server needs to know of the build to
`.gradle/xtc/lsp-model.json` at the root project, one entry per source set: its sources, module
roots, resources, project dependencies and module path, its project's `xtcRun` and `xtcTest` run
settings, and the XDK that its project compiles and runs with. `prepareXtcLspModel` also processes
the resources first. The editors run either task when they import the build; neither compiles a
module.

A project's XDK is its `xdk` entry, the same in each of its source sets:

```json
"xdk": {
  "version": "0.4.4",
  "libraries": "file:/home/me/app/build/xtc/xdk/lib/",
  "modules": ["0f3a…", "…"],
  "javatools": "9c41…",
  "commit": "9ef548a06695da8d26fe38cadae319589f6825d8",
  "branch": "master"
}
```

`version` is the version that the project's `xdkDistribution` or `xdk` dependency resolves to,
and `libraries` the directory where the plugin extracts that XDK's `ecstasy.xtc` and other core
modules for `compileXtc`, `runXtc` and `testXtc`. For an XDK from a repository, or of a file
dependency, which names no version and so has none, the export reads its distribution archive,
without extracting it, and gives the SHA-256 of each module file in it, in order, as `modules`,
and the revision of its `javatools.jar`, the compiler and runtime, as `javatools`: the SHA-256 of
a line `<name>=<SHA-256>` for each file in the jar, in name order, with `build-info.properties`
taken without its blank lines and its `git.` lines, which name the commit and branch the jar was
built at and so change with every commit, as javatools' own build leaves them out of its
classpath's normalization. A language server that compiles and runs modules itself, with the XDK
it bundles, compares those with its own to tell whether the project builds with the same XDK,
which a snapshot version alone cannot tell, as every build of it has the same.

`commit` and `branch` are the commit the jar was built at and the branch it was built from, as its
`build-info.properties` names them in its `git.commit` and `git.status` lines, each absent where the
jar has no such line. They are there for people to read, as a message about the XDK can show them:
the commit says which build of a snapshot, whose builds all have one version, the XDK is, and the
branch says where to find that commit, as one on a branch that was never pushed cannot be looked up,
and what kind of build it is. They take no part in telling XDKs apart, which `modules` and
`javatools` do without them, and could not: a build of a working tree with uncommitted changes names
the same commit as a clean one, while its content hashes differ.

Where the export cannot say what the XDK holds, the entry says why instead of `modules`,
`javatools`, `commit` and `branch`:

- `project`: the path in the build tree of the project that makes the XDK, for one that a build
  of the build tree makes, as a composite build's included XDK is. The export neither builds it nor
  reads what an earlier build extracted, which may be another XDK by now.
- `problem`: why the import could not resolve the dependency, or fetch or read the archive. No such
  failure fails the export. For a dependency that does not resolve, `version` is the version it
  asks for. The export of a problem leaves a new token in `build/xtc/lsp/<source set>.xdk-retry`,
  which the next export reads as Gradle configures the build, so that it configures it again and
  resolves the XDK anew, rather than reuse a configuration cache entry that kept the failure.

A project without an XDK dependency, whose core modules come over its module path, has no `xdk`
entry, as an older plugin's model has none. `extractXdk` syncs the distribution into its
directory, so that the modules of an XDK extracted there before do not stay on the module path.

## Debugging

### Stepping from the plugin into the compiler

Run a single compile inside the Gradle daemon and attach your Java debugger to `localhost:5005`.
Gradle waits for the connection before starting the build.

```bash
./gradlew compileXtc --rerun -PxtcEmbeddedKeepBetweenBuilds=false \
    -Dorg.gradle.debug=true
```

In this mode, the compiler uses Gradle's JVM and heap. Use `org.gradle.jvmargs` to configure them.
The compiler ignores task `jvmArgs`, so a JVM property that would cause a strict compile to fail in
a separate process may have no effect here. The plugin logs a reminder when arguments are present.

### Debugging a forked JVM

To debug only the compiler, use `ATTACHED` and set JDWP options on `xtcCompile`. For a program,
put them on `xtcRun`. For example, this waits for a Java debugger before starting the program.

```kotlin
xtcRun {
    jvmArgs("-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=5005")
}
```

The plugin runs in a separate JVM. Set a breakpoint in javatools, for example in `Launcher.launch`.

### Debugging with an Ecstasy Debugger

To debug the Ecstasy program itself, with breakpoints in its `.x` sources, a run task can run it under
the launcher's `--debug`, which an IDE's Ecstasy debugger attaches to. The Gradle properties `xtcDebug`
and `xtcDebugAgent` set it for `runXtc`, the other run tasks and `testXtc`; the `debug` and
`debugAgent` properties of `xtcRun`, `xtcTest` or a task set it in the build script:

```bash
./gradlew runXtc --module=MyApp -PxtcDebug=listen:127.0.0.1:5005,suspend
```

The program then waits for a debugger, such as VS Code's or IntelliJ's Ecstasy Attach configuration on
port 5005. The IDEs set `xtcDebug` themselves when they debug a module in Gradle mode, with `connect:` to
their own port. The XDK's javatools has the debugger's agent; `xtcDebugAgent` names a jar with another
one, which the launcher then loads instead.
A debugged `testXtc` always runs, and its results are not cached.

## Performance Optimization

Gradle can avoid configuration, skip work with unchanged inputs, and restore cached task outputs.
For projects with independent tasks, Gradle can also run them in parallel.

```properties
org.gradle.configuration-cache=true
org.gradle.caching=true
org.gradle.parallel=true
```

[Embedded compilation](#embedded-compilation) saves time on tasks that actually run. Start with one
retained process. Check the process IDs and compile counts before increasing the limit. A second
compiler helps when builds regularly switch between two incompatible configurations. Each process
can retain hundreds of MiB even when idle.

## Troubleshooting

### When the compiler runs ATTACHED

Look for the reason in the build log. A fallback starts the command-line compiler in a fresh JVM
in the project directory. It uses the task's `jvmArgs`. The embedded process's `embeddedMaxHeap`
does not apply to a forked command-line compile.

| Reason | What to check |
| --- | --- |
| A JVM option requires a fresh launch | Check for `@files`, agents, recording or logging flags, any other option that is not listed under [Selection](#compiler-process-lifecycle), or nonblank `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS` or `_JAVA_OPTIONS`. With `strict = true`, an embedded task that has `@files` or agents also reruns in each build, because Gradle cannot see what they hold. |
| The compiler process could not start | Inspect the startup error, heap setting, toolchain and temporary directory. The plugin remembers a failed startup for that configuration until the build ends. |
| Compilation inside Gradle is unavailable | Check that the daemon's Java supports the XDK's class files and preview features, and that its maximum heap is at least 512 MiB. Large builds need 1 GiB or more. |

### Compiler exits or runs out of memory

If the compiler crashes or exhausts its heap after accepting work, all tasks using that process
fail. Gradle does not replay the work. Run the build again to start a fresh compiler as needed.
A JVM crash leaves `xtc-compiler-process-<pid>.log` in the system's temporary directory.

For a heap error, first identify the JVM in the log. Increase `xtcEmbeddedMaxHeap` for an isolated
embedded compiler. An explicit maximum in `jvmArgs`, such as `-Xmx2g`, takes precedence. An initial
heap such as `-Xms64m` alone leaves the default maximum in effect, and a larger one raises it. For an
`attached` compile, set `jvmArgs("-Xmx2g")` on `xtcCompile`. For compilation inside Gradle, adjust
`org.gradle.jvmargs`.

### Compilation Failures

Read the first module diagnostic. The compiler names the failing module and any modules skipped
because an import failed. Use `--info` to inspect the module path. `verbose = true` on `xtcCompile`
also prints the compiler's progress.

With `strict = true`, a warning is an error. For example, `REPOSITORY-03` means the compiler
could not use the requested directory for its on-disk module index. Set `-Dxtc.cache.directory`
or `XTC_CACHE_DIR` to an absolute path, set it to `off`, or remove the override. The system property
takes precedence over the environment variable.

### Configuration Cache Issues

**Error**: `Configuration cache problems found`

**Solution**:
1. Ensure no custom task code accesses `Project` during execution
2. Use injected services instead of direct project access
3. Capture configuration at task creation time

### Forked JVM Issues

**Error**: Forked process fails or hangs

**Solution**:
1. Check JVM arguments are valid:
   ```kotlin
   xtcRun {
       jvmArgs("-Xmx1g")  // Verify memory settings
   }
   ```
2. Enable verbose logging to see process output
3. For debugging, add JDWP args and attach debugger

### Module Path Conflicts

**Error**: `Duplicate module name: "..."`

**Solution**:
1. Check dependency tree: `./gradlew dependencies --configuration xtcModule`
2. Exclude transitive dependencies:
   ```kotlin
   dependencies {
       xtcModule("org.xtclang:lib-json:1.0.0") {
           exclude(group = "org.xtclang", module = "lib-net")
       }
   }
   ```
3. Use custom module path to override

## Architecture

### Core Components

`XtcPlugin` applies the Java plugin, configures module dependencies and registers tasks for each
source set. `XtcCompileTask`, `XtcRunTask` and `XtcTestTask` share launcher settings through
`XtcLauncherTask`. See [Build Lifecycle](#build-lifecycle) for task ordering and output directories.

### Launcher System

The task selects an execution strategy from `org.xtclang.plugin.launchers`. `AttachedStrategy`
and `DetachedStrategy` start the tool's main class on the javatools class path. `EmbeddedStrategy`
builds an `EmbeddedCompileRequest` containing source paths, resources, the module path, output
location and compiler options.

### Programmatic API Access

The runtime bridge in `org.xtclang.plugin.runtime.impl` compiles against javatools through
`compileOnly(libs.javatools)`. At runtime it uses the project's resolved javatools JAR.

With process reuse enabled, `CompilerProcess` and `CompilerProcessMain` exchange typed
`CompileMessage` records over stdin and stdout using Java object streams. Both ends run the
same plugin version. Request IDs associate log lines and results with each task. The daemon sends
paths and options. The child reads and writes module files locally, so compiler objects and loaded
libraries stay in that JVM.

Inside the child, `IsolatedEmbeddedCompiler` calls `ModuleCompiler.compileModuleSet` once for the
task. It groups modules by imports and builds dependencies first. The compiler reuses a private copy
of each module path entry that holds `ecstasy`, `mack` or `_native`, usually the XDK's whole library
directory, and checks module contents before reusing loaded inputs. If such an entry cannot be read,
or a module in it occurs twice on the path, the compile reads the ordered module path afresh.

For [in-daemon debugging](#stepping-from-the-plugin-into-the-compiler), `EmbeddedRuntimeBuildService`
loads the bridge and javatools in an isolated class loader for each runtime and assertion setting.
It calls the same Java API directly and closes those loaders at the end of the build.

### Compiler Process Lifecycle

**Selection.** Within a Gradle daemon, each plugin class loader owns a pool. A process matches
the plugin and javatools contents, Java executable, assertion setting, effective heap, ordered
JVM arguments and `XTC_CACHE_DIR`. A larger heap does not override a smaller requested limit.
Supported options are heap and stack sizes, `-XX:MaxMetaspaceSize`, `-XX:ReservedCodeCacheSize`,
`-ea`, `-da`, `--enable-preview`, `--enable-native-access=ALL-UNNAMED` and system properties. Use
absolute paths in JVM options because the shared compiler runs in its own temporary directory. See
[fallback conditions](#when-the-compiler-runs-attached).

**Capacity.** The pool has three slots. If all slots are occupied, a new configuration displaces the
least recently used idle process or waits for a slot. Each process runs one compile at a time with
a heap below 1 GiB and up to two otherwise. At build end, the pool keeps the most recently used
processes up to the [retention limit](#how-much-to-keep) and trims their cached inputs.

**Shutdown.** An idle process expires after 15 minutes. It also exits when its connection to
Gradle closes. The plugin removes private copies when the process exits. On Windows, files still
open when the Gradle daemon dies can remain in the temporary directory.

**Timeouts.** The startup handshake has a five-minute deadline, against a hang. After one minute without
a reply, Gradle asks whether the request is still running. Five more minutes without a response end the
process. A responsive compile has no fixed time limit. A cancelled compile has five seconds to
stop before Gradle terminates the child, which also fails other tasks using it.

### Publishing Modules

`ModuleSetBuild.write` stages compiled modules in the output directory. It rejects conflicting
filenames, including names that differ only by case. It removes stale files for modules that
failed and replaces successful outputs one file at a time. A cancelled compile writes nothing if
the cancel arrives before staging starts. A later one fails the task after the modules are written, and
the next compile rebuilds them.

Before it compiles, a task that compiles all its modules deletes those of the build before, so that none
stays whose source is gone or whose file name changed, as with `qualifiedOutputName`. A failed compile
therefore leaves no older modules. With `rebuild = false`, a forked compile keeps them, and an embedded one
if they [are up to date](#differences-from-the-command-line).

The embedded compiler creates `build/xtc/<sourceSet>/.xtc-incomplete` before writing any modules.
The Gradle task removes the marker after it finishes renaming outputs. If the marker or an abandoned
staging directory remains, the next compile discards suspect generated modules before resolving
imports, even if the build switches to `ATTACHED`.

A reader outside Gradle, such as a detached run of an earlier build, finds no modules while a task
compiles all of them or after an attached compile that failed, and could see a partially updated set
during publication. Gradle consumers should depend on the compile task.

## Configuration Cache Compatibility

The plugin is fully compatible with Gradle's configuration cache through careful design:

### Principles

1. **No Project Access During Execution**:
   - All project state captured at configuration time
   - Stored in Provider/Property types

2. **Lazy Configuration**:
   - Use `Provider<T>` and `Property<T>` for deferred values
   - Avoid calling `.get()` during configuration

3. **Serializable State**:
   - No lambda captures
   - No script object references
   - Injected services for execution

### Implementation Patterns

**Configuration-Time Capture**:
```java
// Captured at construction (configuration phase)
this.xdkContentsDir = XtcConfigurations.getXdkContentsDir(project);
this.sourceSetNames = sourceSets.stream().map(SourceSet::getName).toList();

// Used at execution (no Project access)
@TaskAction
public void executeTask() {
    File xdkDir = xdkContentsDir.get().getAsFile();
    // ... compilation logic
}
```

**Injected Services**:
```java
@Inject
public abstract ExecOperations getExecOperations();

@TaskAction
public void executeTask() {
    // Use injected service, not project.exec()
    getExecOperations().javaexec(spec -> {
        // ...
    });
}
```

### Validation

Run with `--configuration-cache` to enable. Note that configuration cache should *always* be enabled
in the gradle.properties for all projects, including the XVM build, for a faster build, and so that
incompatible code fails at once.

```bash
./gradlew compileXtc --configuration-cache
```

Gradle will report any violations:
- `Project.getLogger()` calls during execution
- Direct project property access
- Non-serializable task state

## Contributing

When modifying the plugin, follow these guidelines:

### Code Style

1. **Configuration Cache First**: Always design for configuration cache compatibility
2. **Capture Early**: Capture configuration state in task constructors, or better, need none
3. **No Project in Actions**: Never access `Project` in `@TaskAction` methods
4. **Newlines**: End every file with a newline, as `AGENTS.md` requires
5. **Final State**: Make fields final unless they must change, and create state during construction

### Testing

1. Run tests: `./gradlew plugin:test`
2. Test configuration cache: `./gradlew compileXtc --configuration-cache`
3. Test all launcher types
4. Verify multi-module scenarios

### Profiling

For a shared embedded compiler, get the PID from `--info` and attach Java Flight Recorder to the
running JVM. For example, start a 60-second recording and run the compile during that interval.

```bash
pid=12345  # Replace with the compiler PID from --info
jcmd "$pid" JFR.start duration=60s filename="$PWD/compile.jfr" settings=profile
```

For `ATTACHED`, start the recording in the task's JVM. These flags also trigger a fresh JVM if you
requested a reusable compiler.

```kotlin
xtcCompile {
    jvmArgs("-XX:StartFlightRecording=filename=compile.jfr,settings=profile")
}
```

Open the recording with JDK Mission Control or `jfr print compile.jfr`. For an in-daemon compile,
profile the Gradle daemon.
