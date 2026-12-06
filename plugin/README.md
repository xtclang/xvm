# Ecstasy Gradle Plugin

A Gradle plugin that teaches Gradle the Ecstasy programming language: it compiles, tests and runs Ecstasy
projects. This document describes how it works and how to configure it.

## Table of Contents

- [Overview](#overview)
- [Architecture](#architecture)
  - [Core Components](#core-components)
  - [Launcher System](#launcher-system)
  - [Debugging](#debugging)
  - [Programmatic API Access](#programmatic-api-access)
- [Configuration](#configuration)
  - [Basic Setup](#basic-setup)
  - [Compilation Configuration](#compilation-configuration)
  - [Runtime Configuration](#runtime-configuration)
  - [Test Configuration](#test-configuration)
  - [Launcher Configuration](#launcher-configuration)
- [Build Lifecycle](#build-lifecycle)
- [Module Path Resolution](#module-path-resolution)
- [IDE Model](#ide-model)
- [Configuration Cache Compatibility](#configuration-cache-compatibility)
- [Performance Optimization](#performance-optimization)
- [Troubleshooting](#troubleshooting)
- [Contributing](#contributing)

## Overview

The Ecstasy Gradle Plugin integrates the Ecstasy language into Gradle's build ecosystem by providing:

- **Source Set Integration**: Ecstasy source directories alongside Java/Kotlin code
- **Dependency Management**: Transitive dependencies between Ecstasy modules
- **Execution Modes**: A forked JVM for each task (the default), the Gradle daemon (`EMBEDDED` for compiles), or a
  detached background JVM
- **Programmatic API Access**: A runtime bridge compiled against javatools' own types, with typed requests
- **Configuration Cache**: Full support for Gradle's configuration cache
- **Incremental Compilation**: Smart up-to-date checking for fast rebuilds
- **Flexible Module Path**: Custom module path resolution for complex project structures

## Architecture

### Core Components

#### 1. **XtcPlugin** (`org.xtclang.plugin.XtcPlugin`)
The main plugin entry point that:
- Applies Java plugin as a foundation
- Creates Ecstasy-specific configurations for dependencies
- Registers source sets and compilation tasks
- Sets up the launcher framework
- Configures project extensions

#### 2. **Source Set Support**
Each Gradle source set (`main`, `test`, etc.) gets:
- An `x` source directory (e.g., `src/main/x`)
- A compilation task (`compileXtc`, `compileTestXtc`)
- Output directories under `build/xtc/<sourceSet>/`
- Dependency configurations for Ecstasy modules

#### 3. **Task System**
Key task types:
- **XtcCompileTask**: Compiles Ecstasy source files to `.xtc` modules
- **XtcRunTask**: Executes Ecstasy applications
- **XtcTestTask**: Executes XUnit tests for a module
- **XtcLauncherTask**: Abstract base for all launcher-based tasks

### Launcher System

The plugin runs every Ecstasy tool (the compiler, the runner and the test runner) through an execution strategy in
`org.xtclang.plugin.launchers`, one for each execution mode: `AttachedStrategy`, `DirectStrategy`,
`DetachedStrategy` and `EmbeddedStrategy`.

**Execution Modes** (`executionMode` on a task or extension, or the Gradle property `xtcDefaultExecutionMode`):

1. **`ATTACHED`**, the default: a forked JVM for each task, whose output goes to the build's
   - Isolated from the Gradle daemon: a compiler crash or a large heap stays in that JVM
   - About a second of JVM startup for each task
   - Its JVM can be debugged with JDWP options, see [Debugging](#debugging)

2. **`DIRECT`**: in the Gradle daemon, through an isolated classloader for each javatools runtime and build
   - No JVM startup, and the compiler stays loaded for the rest of the build
   - A compile takes the library modules, such as ecstasy, that an earlier compile of the build loaded from
     memory, as long as their files have the same content. The compiles of a build run one at a time
   - One debugger session steps from the plugin into javatools, see [Debugging](#debugging)
   - A compiler crash or an out-of-memory error takes the daemon down, and runs and tests in the daemon share the
     interpreter's JVM-wide state

3. **`DETACHED`**: a forked JVM that keeps running after Gradle exits, for background services
   - Output redirected to timestamped log files
   - Returns immediately without waiting

4. **`EMBEDDED`**, for compile tasks only: in the Gradle daemon, through the embedding API's module-set call
   - Byte-identical to `ATTACHED`'s output on the same Java with the same `enableAssertions`, which `EMBEDDED`
     applies to its compile-only class loader. JVM options that could change the output, the plugin's own or the
     task's `jvmArgs`, and the compiler's system properties in the daemon make the compile run `ATTACHED` (see
     below); options that only size or observe the JVM (`-Xmx`, `-XX` sizing and collector flags, `-Xlog`) do not
     apply in the daemon, which the build says once, and `-Xss` gives the compile's thread its stack
   - Each module's file is written as its group finishes, and a task that fails names each module that did not
     compile and why
   - Compiles in a class loader that never runs a program, so no interpreter state is ever set in the daemon. A run
     or test task set to `EMBEDDED` runs as `ATTACHED`
   - The libraries that every compile links (ecstasy, mack and `_native`, or an extracted XDK's directory) are
     loaded once per build and shared by the compile tasks; each task's other dependencies are shared by content.
     Compiles that share them take turns; two such pools per core let two compile at once. A compile that throws
     closes the pool member it used
   - **Private copies:** the compile-only class loader reads a copy of the javatools jar, and the shared libraries
     are read from a copy, both under the Gradle user home in `caches/xtc-embedded`, one per content, made once and
     never written. So a clean, or a project that extracts another XDK, never changes what the daemon reads, and on
     Windows never meets a jar the daemon holds open. When a copy is made, the 3 most recently used javatools copies
     (18 MB each) and 6 core copies stay, and none unused for 7 days; a copy that a daemon is reading, which holds a
     file lock on a marker of it, is never removed, and one that a daemon held until it crashed is. A copy is moved
     away before it is deleted, and one not marked complete is made again
   - On a warm daemon, the XDK's own libraries compile in about 16.5 s, against 36 s `ATTACHED` and 19.5 s `DIRECT`;
     platform's 11 modules in about 6 s, against 12 to 16 s for either
   - **Memory:** at least 512 MiB of configured maximum daemon heap, Gradle's default; 1 GiB or more for the XDK's
     own libraries, and for two compiles at once per pool (below 1 GiB, one)
   - **Falls back to `ATTACHED`**, with one line in the build's output saying why, where the daemon cannot compile:
     the plugin's own JVM options or the task's `jvmArgs` hold one that could change what the compiler writes (`-D`
     properties, `-ea`, `-da` and their variants, agents, `--enable-preview`, or anything not known to only size or
     observe the JVM), the daemon has a system property that the compiler reads (an `xtc.` one, as
     `org.gradle.jvmargs=-Dxtc.debug=false` or `systemProp.xtc.debug=false` give it), which a forked compile would
     not have, the daemon's Java is older than the one javatools needs (the toolchain's Java then runs the compile),
     its javatools jar has no module-set call (an older XDK), or its configured maximum heap is below 512 MiB
   - **Keeping state between builds** (opt-in): `-PxtcEmbeddedKeepBetweenBuilds=true` keeps the compile-only
     loader and each core's libraries in the daemon for the next build, which saves reloading them and warming the
     compiler again: platform's modules compile in about 3.3 s instead of 6 s, the XDK's libraries in 12 s instead of
     16.5 s. The daemon then holds a few tens of MB more after a build, up to about 200 MB after many changes to the
     XDK's own libraries. It needs a maximum heap of 1 GiB, or keeps nothing and says so. What it keeps is bounded (4
     cores per javatools, 2 javatools), and closed when its javatools change, when another plugin version in the
     daemon keeps state in a later build, and at the end of any build of the same plugin version in which no compile
     asks to keep, even one that runs no `EMBEDDED` compile, as all of its tasks are up to date or `ATTACHED`. A
     build of another plugin version that keeps nothing closes it only if one of that build's `EMBEDDED` compiles
     ran, which tells the build apart from the one that kept. In a composite build whose included builds have plugin
     class loaders of their own, the first to keep keeps for the build, and the others' compiles are build-scoped

**`DIRECT`'s future.** `EMBEDDED` replaces `DIRECT`'s compiles, and `DIRECT`'s in-daemon runs and tests are retired:
user code in the daemon has no isolation, and the interpreter allows one runtime per class loader. The plan is:
1. Now, `DIRECT` stays as it is.
2. When `EMBEDDED` lands, `DIRECT` is deprecated: a compile task set to `DIRECT` compiles as `EMBEDDED`, and a run or
   test task set to it forks as `ATTACHED`, each with a one-time deprecation warning.
3. A release or two later, `DIRECT` is removed.

**Implementation Details:**
`ATTACHED` and `DETACHED` start `java -cp javatools.jar` with the tool's main class, such as `org.xvm.tool.Compiler`.
`DIRECT` loads javatools.jar and the plugin's runtime bridge (`org.xtclang.plugin.runtime.impl`) into an isolated
classloader, which `DirectRuntimeBuildService` keeps for the rest of the build. `EMBEDDED` loads them into another
isolated classloader of its own, with assertions on or off as the task's `enableAssertions` sets them for a forked
compile, which never runs a program and which the same service keeps for the build, or for later builds with
`xtcEmbeddedKeepBetweenBuilds`. The bridge is compiled against
javatools' types through a `compileOnly` dependency, see [Programmatic API Access](#programmatic-api-access):
```kotlin
// plugin/build.gradle.kts
dependencies {
    compileOnly(libs.javatools)  // Type information only, not bundled
}
```

**Configuration:**
```kotlin
import org.xtclang.plugin.launchers.ExecutionMode

xtcCompile {
    executionMode = ExecutionMode.EMBEDDED
}

xtcRun {
    executionMode = ExecutionMode.DETACHED
}
```

### Debugging

The plugin supports debugging Ecstasy code through standard Java debugging tools.

#### Stepping from the Plugin into javatools (`EMBEDDED`, `DIRECT`)

An `EMBEDDED` compile or a `DIRECT` task runs javatools in the Gradle daemon, so one debugger session sees the plugin
and the compiler or runtime it calls:

1. Start Gradle with debug enabled:
   ```bash
   ./gradlew compileXtc --rerun -PxtcDefaultExecutionMode=EMBEDDED -Dorg.gradle.debug=true
   ```

2. Gradle waits for a debugger connection on port 5005

3. Attach your IDE debugger to `localhost:5005`

This allows stepping through both plugin code and javatools (compiler/runtime) code.

#### Debugging a Forked JVM (`ATTACHED`, `DETACHED`)

A forked task's JVM takes standard JDWP options from `jvmArgs`:

```kotlin
xtcRun {
    jvmArgs("-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=5005")
}
```

The plugin code runs in the Gradle daemon and javatools in the forked JVM, so stepping does not cross from one into
the other: set a breakpoint where javatools starts, such as `Launcher.launch`.

#### Debugging with an Ecstasy Debugger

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
A `DIRECT` run cannot be debugged so, since the agent would run in the Gradle daemon; run it with
`--mode=ATTACHED`. A debugged `testXtc` always runs, and its results are not cached.

#### Which to use

- **An Ecstasy program**: `xtcDebug`, with an IDE's Ecstasy debugger, as above
- **The plugin, or the compiler with it**: `EMBEDDED` for a compile, with the Gradle daemon's debugger
- **The plugin, or the runtime with it**: `DIRECT`, with the Gradle daemon's debugger
- **The compiler or runtime alone**: `ATTACHED`, the default, with JDWP options in `jvmArgs`
- **`DETACHED`**: its JVM runs on after Gradle exits, so a debugger attaches to it as to any other JVM

### Programmatic API Access

In `DIRECT` mode the plugin calls javatools through its Java API rather than its command line, with typed requests
(`DirectCompileRequest`, `DirectRunRequest`, `DirectTestRequest`) built from the task's settings.

#### Architecture

**Compile-Time Types**: the runtime bridge, `org.xtclang.plugin.runtime.impl`, is compiled against javatools:
```kotlin
// Plugin declares compile-only dependency
dependencies {
    compileOnly(libs.javatools)  // Provides types at compile time
}
```

**Runtime Loading**: `DirectRuntimeBuildService` loads the resolved javatools.jar
(`XtcJavaToolsRuntime.resolveRuntime`) and the bridge into an isolated classloader, once for each javatools runtime,
and keeps it for the rest of the build.

**Invocation**: when it creates a runtime, the plugin looks up the bridge's `executeCompile`, `executeRun` and
`executeTest` by reflection; the bridge then calls javatools' compiler, `Runner` and `TestRunner` directly.

#### Benefits

- **Compile-Time Safety**: The bridge's calls into javatools are type-checked when the plugin builds
- **Debugging**: One debugger session steps from the plugin into the compiler, see [Debugging](#debugging)
- **No JVM Startup**: The compiler stays loaded for the rest of the build
- **Isolation**: Each javatools runtime has its own classloader, apart from the plugin's and Gradle's

## Configuration

### Basic Setup

Apply the plugin in your `build.gradle.kts`:

```kotlin
plugins {
    id("org.xtclang.xtc-plugin") version "X.Y.Z"
}

// Optional: Configure compilation
xtcCompile {
    verbose.set(true)
}
```

### Compilation Configuration

**Extension**: `XtcCompilerExtension`

**Note**: Module path is automatically resolved from your `xtcModule(...)` dependencies. Manual configuration is rarely needed.

```kotlin
import org.xtclang.plugin.launchers.ExecutionMode

xtcCompile {
    // Compiler verbosity
    verbose.set(true)

    // Show the XDK version during compilation
    showVersion.set(true)

    // Execution mode: ATTACHED (a forked JVM, the default), DIRECT (the Gradle daemon) or DETACHED
    executionMode = ExecutionMode.ATTACHED

    // JVM arguments of the forked JVM (not used in DIRECT mode)
    jvmArgs("-Xmx2g", "-Xms512m")
}
```

`jvmArgs(...)` and `jvmArg(...)` add JVM arguments, and `setJvmArgs(...)` (or `jvmArgs.set(...)`) replaces them, on an
extension and on a task alike, as on Gradle's own `JavaExec` and `Test` tasks. A task starts from its extension's. The
list holds only the build script's arguments: the launched JVM also gets, before them, `-ea` while `enableAssertions`
is true, its default, and the plugin's own options, such as `--enable-native-access=ALL-UNNAMED`, which no
`setJvmArgs` removes. Turn assertions off with `enableAssertions = false` (`enableAssertions.set(false)`), as Gradle's
`enableAssertions` does.

```kotlin
// Advanced: Custom module path (overrides automatic resolution)
// Only use if you need non-standard module locations
xtcCompile {
    modulePath.from(files("custom/modules"))
}
```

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

    // JVM arguments of the forked JVM (not used in DIRECT mode)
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
start with `xvm.xunit.`, which are reserved for xunit. Do not inject secrets: a forked run, the default, has its
injections on its command line, which other processes can read.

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

### Launcher Configuration

**Common Scenarios**:

| Scenario | Configuration | Description |
|----------|---------------|-------------|
| Default, memory isolation | `ATTACHED` (default) | A forked JVM for each task, apart from the Gradle daemon |
| Fast local iteration | `DIRECT` | In the Gradle daemon, no JVM startup |
| Debugging the plugin and javatools | `DIRECT` | Attach to the Gradle daemon |
| Debugging javatools alone | `ATTACHED` + JDWP `jvmArgs` | Attach to the task's JVM |
| Debugging an Ecstasy program | `xtcDebug` | An IDE's Ecstasy debugger, see [Debugging](#debugging) |
| Background services | `DETACHED` | Runs after Gradle exits |

**Execution Flow**:
```
executionMode
  ├─ ATTACHED (DEFAULT) → AttachedStrategy: forked JVM, wait for completion
  ├─ DIRECT             → DirectStrategy: in the Gradle daemon, isolated classloader
  └─ DETACHED           → DetachedStrategy: forked JVM, background execution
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

The plugin uses Gradle's up-to-date checking based on:
- **Input files**: Ecstasy source files
- **Input configuration**: Module path, compiler args, launcher settings
- **Output files**: Generated `.xtc` modules

Change any input → task re-executes.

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

Only specify a custom module path if you need non-standard module locations:

A custom `modulePath` replaces the `xtcModule` dependencies; the XDK's modules and the outputs above stay
on the module path. Use it only for special aggregator projects or custom layouts.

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
this.xdkContentsDir = XtcProjectDelegate.getXdkContentsDir(project);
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

## Performance Optimization

The Ecstasy Gradle Plugin is fully compatible with Gradle's standard performance features:

- **Configuration Cache**: Dramatically speeds up subsequent builds by caching configuration phase
- **Build Cache**: Reuses outputs from previous builds or shared across machines
- **Parallel Execution**: Runs the tasks of independent projects at the same time

These features are fully supported and should be enabled in your `gradle.properties`:
```properties
org.gradle.configuration-cache=true
org.gradle.caching=true
org.gradle.parallel=true
```

### Ecstasy-Specific Optimizations

**Compile in the Gradle Daemon** (`EMBEDDED`, opt-in): no JVM startup, and the compiler and the libraries that every
compile links stay loaded for the build, or with `xtcEmbeddedKeepBetweenBuilds` for later builds:
```kotlin
xtcCompile {
    executionMode = ExecutionMode.EMBEDDED
}
```

Or for every task of a build, `-PxtcDefaultExecutionMode=DIRECT`. A compiler crash or an out-of-memory error then
takes the daemon down, see [Launcher System](#launcher-system).

**Adjust Memory for Large Projects**: a task's own JVM, in the default `ATTACHED` mode, takes its heap from the
task's `jvmArgs`, such as `jvmArgs("-Xmx4g")`; in `DIRECT` mode the compiler runs in the Gradle daemon, whose heap
`org.gradle.jvmargs` sets:
```properties
# gradle.properties
org.gradle.jvmargs=-Xmx4g
```

## Troubleshooting

### Compilation Failures

**Error**: `Compilation failed with exit code: 1`

**Solution**:
1. Enable verbose logging:
   ```kotlin
   xtcCompile {
       verbose.set(true)
   }
   ```
2. Check module path resolution in logs
3. Verify dependencies are available
4. Check for Ecstasy syntax errors in source files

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
3. Try `DIRECT` mode to isolate the issue:
   ```kotlin
   executionMode = ExecutionMode.DIRECT
   ```
4. For debugging, add JDWP args and attach debugger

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

Profile the JVM that the compiler or runtime runs in. In the default `ATTACHED` mode that is the task's own JVM,
so a profiler's options go to the task's `jvmArgs`, as for Java Flight Recorder:

```kotlin
xtcCompile {
    jvmArgs("-XX:StartFlightRecording=filename=compile.jfr,settings=profile")
}
```

`jfr print compile.jfr` or JDK Mission Control reads the recording. In `DIRECT` mode the compiler runs in the
Gradle daemon, so the options go to `org.gradle.jvmargs` instead.
