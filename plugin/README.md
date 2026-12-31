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
- **Programmatic API Access**: A runtime bridge compiled against javatools' own types, with a typed compile request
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
`org.xtclang.plugin.launchers`, one for each execution mode: `AttachedStrategy`, `DetachedStrategy` and
`EmbeddedStrategy`.

**Execution Modes** (`executionMode` on a task or extension, or the Gradle property `xtcDefaultExecutionMode`).
The property and `--mode` take a mode in lower or upper case:

1. **`ATTACHED`**, the default: a forked JVM for each task, whose output goes to the build's
   - Isolated from the Gradle daemon: a compiler crash or a large heap stays in that JVM
   - About a second of JVM startup for each task
   - Its JVM can be debugged with JDWP options, see [Debugging](#debugging)

2. **`DETACHED`**: a forked JVM that keeps running after Gradle exits, for background services
   - Output redirected to timestamped log files
   - Returns immediately without waiting

3. **`EMBEDDED`**, for compile tasks only: compiles in the Gradle daemon, through the embedding API's module-set
   call. Set it on a task, or for the build with `-PxtcDefaultExecutionMode=embedded`
   - Writes the same module files as `ATTACHED`, byte for byte, on the same Java and with assertions on or off. A
     task that fails names each module that did not compile, and why
   - Never runs a program, so the interpreter's JVM-wide state is never set in the daemon. A run or test set to
     `EMBEDDED`, by `xtcRun`, `xtcTest`, its task or `--mode`, fails the build. As the build's default,
     `EMBEDDED` applies to compiles, and runs and tests are `ATTACHED`
   - Faster than `ATTACHED` for a build with several compile tasks: no JVM starts for each, and the libraries that every
     compile links (ecstasy, mack and `_native`) are loaded once for each of the build's compilers, two at most, which
     its compile tasks share. Each build loads the compiler and those libraries again, so one that compiles a single
     small module can take a little longer than `ATTACHED`
   - Takes `enableAssertions`, as a forked compile's `-ea`, so a compiler assertion that fails a forked compile fails
     it too. It does not take a task's `jvmArgs`, which configure a forked compile's JVM. They change nothing in the
     modules that the compiler writes, but a warning that they cause, as an unusable `-Dxtc.cache.directory` does, is
     missing, and `strict` does not fail for it. Nor does it take `rebuild = false`: it compiles every module of a task
     that runs, and a task runs if its inputs changed, the compiler among them. Nor does it print the compiler's version
     and progress, which `showVersion` and `verbose` make a forked compile print, or write to `stdoutPath` and
     `stderrPath`. The build says each once
   - Reads private copies of javatools and the shared libraries, about 20 MB in the system's temporary directory, so a
     clean, or a project that extracts another XDK, never changes what the daemon reads. They are deleted when the build
     is done
   - A compiler crash or an out-of-memory error takes the daemon down
   - Needs at least 512 MiB of maximum daemon heap, Gradle's default; large builds, such as the XDK's own, want 1 GiB
     or more
   - Falls back to `ATTACHED`, with one line saying why, only where the daemon cannot run the compile: its Java is
     older than the one javatools needs, or lacks the preview features that javatools uses; the XDK predates the
     module-set call; or its maximum heap is below 512 MiB
   - **Keeping the compiler between builds** (opt-in, off by default): `embeddedKeepBetweenBuilds = true` on
     `xtcCompile`, or the Gradle property `xtcEmbeddedKeepBetweenBuilds=true`, in `gradle.properties` or with `-P`. An
     included build of a composite does not get the properties of the root's `gradle.properties`. The compiles then run
     in a compiler process, not in the daemon, and later builds find its compiler and libraries loaded, so a build that
     compiles one small module is faster than `ATTACHED` too
     - A compiler that runs out of memory or crashes fails the compiles that use it, and not the daemon. The next
       compile starts another process
     - It runs the toolchain's Java, as a forked compile does, so neither the daemon's Java nor its heap matters. Its
       own maximum heap is `embeddedMaxHeap` on `xtcCompile`, or the Gradle property `xtcEmbeddedMaxHeap`; 1g by default
     - It ends with the daemon, or once no build has used it for 15 minutes. After a build one process stays, the one
       used last, so a changed javatools takes the place of the one before it. Two versions of the plugin in one daemon
       have one each
     - It also ends after a compile in it failed with an internal error of the compiler, and the next compile starts
       another
     - It needs only an XDK with the module-set call; with an older one the compile runs `ATTACHED`
     - Its private copies are deleted when it ends. On Windows, those of a process that ended because the daemon did
       stay in the system's temporary directory

**Implementation Details:**
`ATTACHED` and `DETACHED` start `java -cp javatools.jar` with the tool's main class, such as `org.xvm.tool.Compiler`.
`EMBEDDED` loads javatools.jar and the plugin's runtime bridge (`org.xtclang.plugin.runtime.impl`) into an isolated
classloader, with assertions on or off as the task's `enableAssertions` sets them for a forked compile, which never
runs a program and which `EmbeddedRuntimeBuildService` keeps for the build. The bridge is compiled against
javatools' types through a `compileOnly` dependency, see [Programmatic API Access](#programmatic-api-access):
```kotlin
// plugin/build.gradle.kts
dependencies {
    compileOnly(libs.javatools)  // Type information only, not bundled
}
```

**How `EMBEDDED` compiles:**
- The task first asks `EmbeddedFallback` whether the daemon, or the compiler process, can run the compile at all; where
  it cannot, the task compiles `ATTACHED`.
- The task's source files become one `ModuleSet`: a source module for each, with the task's resource directory, and
  the task's version, timestamp and warning options. The set's input is the module path without the shared libraries.
- `IsolatedEmbeddedCompiler` makes one `compileModuleSet` call for the set (`ModuleSetCompile`), on a thread of its
  own, with a `ModuleCompiler` that it leases from `EmbeddedCompilers`, a pool for each set of shared libraries. The call orders
  the modules by their imports and compiles them group by group, each against what the groups before it compiled to.
- When the call ends, the task logs each module's diagnostics, and `ModuleSetBuild.write` writes the modules' files,
  named as the command line names them, and deletes the earlier file of a module that did not compile. It writes
  and deletes nothing where two modules would get one file, or two that a file system may take for one, as names that
  differ only in case; the output directory then keeps the files of earlier compiles. A build that is cancelled before
  the files are written cancels the call and writes nothing, and the task waits for the call to end.
- The compiler runs in an isolated class loader for each javatools content and `enableAssertions` setting, which
  `EmbeddedRuntimeBuildService` keeps for the build. `PrivateCopies` makes the private copies that the class loader and
  the pools read, and deletes them when the build is done.
- With `embeddedKeepBetweenBuilds`, the same `IsolatedEmbeddedCompiler` runs in a process (`CompilerProcessMain`), which
  `CompilerProcess` starts and talks to through its standard input and output, with the messages of `CompileMessage`.
  `KeptCompilers` keeps it for later builds. A cancelled compile gets 5 seconds to stop; after that its process is
  ended, with any other compile in it.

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

#### Stepping from the Plugin into the Compiler (`EMBEDDED`)

Without `embeddedKeepBetweenBuilds`, an `EMBEDDED` compile runs in the Gradle daemon, so one debugger session sees the
plugin and the compiler it calls:

1. Start Gradle with debug enabled:
   ```bash
   ./gradlew compileXtc --rerun -PxtcDefaultExecutionMode=embedded -PxtcEmbeddedKeepBetweenBuilds=false \
       -Dorg.gradle.debug=true
   ```

2. Gradle waits for a debugger connection on port 5005

3. Attach your IDE debugger to `localhost:5005`

This allows stepping through both plugin code and the compiler.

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
A debugged `testXtc` always runs, and its results are not cached.

#### Which to use

- **An Ecstasy program**: `xtcDebug`, with an IDE's Ecstasy debugger, as above
- **The plugin, or the compiler with it**: `EMBEDDED` without `embeddedKeepBetweenBuilds` for a compile, with the Gradle
  daemon's debugger
- **The compiler or runtime alone**: `ATTACHED`, the default, with JDWP options in `jvmArgs`
- **`DETACHED`**: its JVM runs on after Gradle exits, so a debugger attaches to it as to any other JVM

### Programmatic API Access

In `EMBEDDED` mode the plugin calls the compiler through its Java API rather than its command line, with a typed request
(`EmbeddedCompileRequest`) built from the task's settings.

#### Architecture

**Compile-Time Types**: the runtime bridge, `org.xtclang.plugin.runtime.impl`, is compiled against javatools:
```kotlin
// Plugin declares compile-only dependency
dependencies {
    compileOnly(libs.javatools)  // Provides types at compile time
}
```

**Runtime Loading**: `EmbeddedRuntimeBuildService` loads the resolved javatools.jar
(`XtcJavaToolsRuntime.resolveRuntime`) and the bridge into an isolated classloader, once for each javatools content
and `enableAssertions` setting, and keeps it for the rest of the build. With `embeddedKeepBetweenBuilds`, a compiler
process has them on its class path instead.

**Invocation**: the plugin calls the bridge through an interface of its own, `EmbeddedCompiler`, and only making the
compiler takes reflection. The bridge then calls javatools' `ModuleCompiler` directly.

#### Benefits

- **Compile-Time Safety**: The bridge's calls into javatools are type-checked when the plugin builds
- **Debugging**: One debugger session steps from the plugin into the compiler, see [Debugging](#debugging)
- **No JVM Startup**: The compiler stays loaded for the rest of the build
- **Isolation**: The compiler has a classloader of its own, apart from the plugin's and Gradle's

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

    // Execution mode: ATTACHED (a forked JVM, the default), or EMBEDDED (the Gradle daemon, or a kept process)
    executionMode = ExecutionMode.ATTACHED

    // Compile EMBEDDED in a process that is kept for later builds (default: xtcEmbeddedKeepBetweenBuilds, or false),
    // and its maximum heap (default: xtcEmbeddedMaxHeap, or 1g)
    embeddedKeepBetweenBuilds = false
    embeddedMaxHeap = "1g"

    // JVM arguments of the forked JVM (not used in EMBEDDED mode)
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

### Launcher Configuration

**Common Scenarios**:

| Scenario | Configuration | Description |
|----------|---------------|-------------|
| Default, memory isolation | `ATTACHED` (default) | A forked JVM for each task, apart from the Gradle daemon |
| Builds with several compile tasks | `EMBEDDED` | In the Gradle daemon, or a kept process, no JVM startup for each |
| Debugging the plugin and the compiler | `EMBEDDED` | Attach to the Gradle daemon |
| Debugging javatools alone | `ATTACHED` + JDWP `jvmArgs` | Attach to the task's JVM |
| Debugging an Ecstasy program | `xtcDebug` | An IDE's Ecstasy debugger, see [Debugging](#debugging) |
| Background services | `DETACHED` | Runs after Gradle exits |

**Execution Flow**:
```
executionMode
  ├─ ATTACHED (DEFAULT) → AttachedStrategy: forked JVM, wait for completion
  ├─ EMBEDDED           → EmbeddedStrategy: compiles in the Gradle daemon, or in a kept process; refused for a run or a test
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
compile links stay loaded for the build, or in a process of their own with `embeddedKeepBetweenBuilds`, for later builds:
```kotlin
xtcCompile {
    executionMode = ExecutionMode.EMBEDDED
}
```

Or for every compile task of a build, `-PxtcDefaultExecutionMode=embedded`. A compiler crash or an out-of-memory error
then takes the daemon down, unless `-PxtcEmbeddedKeepBetweenBuilds=true` has it compile in a process of its own, see
[Launcher System](#launcher-system).

**Adjust Memory for Large Projects**: a task's own JVM, in the default `ATTACHED` mode, takes its heap from the
task's `jvmArgs`, such as `jvmArgs("-Xmx4g")`; in `EMBEDDED` mode the compiler runs in the Gradle daemon, whose
heap `org.gradle.jvmargs` sets, or with `embeddedKeepBetweenBuilds` in a process whose heap `embeddedMaxHeap` sets:
```properties
# gradle.properties
org.gradle.jvmargs=-Xmx4g
# with xtcEmbeddedKeepBetweenBuilds=true
xtcEmbeddedMaxHeap=4g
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

`jfr print compile.jfr` or JDK Mission Control reads the recording. In `EMBEDDED` mode the compiler runs in the Gradle
daemon, so the options go to `org.gradle.jvmargs` instead. A process that `embeddedKeepBetweenBuilds` keeps takes
neither, so turn that off to profile.
