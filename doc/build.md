# Building Ecstasy From Source

This document covers all Gradle build details for the XVM project: tasks, distributions, clean semantics, 
debugging, versioning, and publishing.

**See also:** [Gradle Fundamentals](assumed-gradle-knowledge.md) for developers new to Gradle.

## Prerequisites

- Git, to clone the repository: `git clone https://github.com/xtclang/xvm.git`.
- Any Java 17 or later, to run the Gradle wrapper. Gradle provisions the JDK that the build compiles with, so no
  other Java installation is needed.
- No Gradle installation: always use the wrapper, `./gradlew` (`gradlew.bat` on Windows), which runs the Gradle version
  that the build expects.

---

## Maven Artifacts and IDE Integration

**For Most Developers:** Use the Ecstasy Gradle plugin in your IDE instead of command-line tools:

```kotlin
// In your build.gradle.kts
plugins {
    id("org.xtclang.xtc-plugin") version "<version>"
}
```

**Repositories:** Releases, such as `0.5.0`, are on Maven Central, and the Gradle plugin's releases are also on the
[Gradle Plugin Portal](https://plugins.gradle.org/plugin/org.xtclang.xtc-plugin), so a release needs no repository
configuration. Snapshots, such as `0.5.1-SNAPSHOT`, are on Maven Central's snapshot repository; neither needs
credentials. To use snapshots, add that repository in `settings.gradle.kts`, as
[xtc-app-template](https://github.com/xtclang/xtc-app-template) does:

```kotlin
pluginManagement {
    repositories {
        maven("https://central.sonatype.com/repository/maven-snapshots/") {
            mavenContent { snapshotsOnly() }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        maven("https://central.sonatype.com/repository/maven-snapshots/") {
            mavenContent { snapshotsOnly() }
        }
        mavenCentral()
        mavenLocal() // builds of your own, from publishLocal
    }
}
```

Snapshots are also on GitHub Packages, `https://maven.pkg.github.com/xtclang/xvm`, which needs a GitHub token with the
`read:packages` scope.

The plugin handles all XDK dependencies automatically - most Ecstasy developers won't need the command-line tools.
For the plugin's DSL, see [plugin/README.md](../plugin/README.md).

---

## Gradle Build Tasks and XDK Setup

The XVM project uses Gradle for building and distribution management. Understanding the different build tasks and installation options is essential for development and deployment.

### Core Build Tasks

- **`./gradlew build`** - Executes the complete build lifecycle including compilation, testing, and packaging. This
  creates all XDK components but doesn't install them locally.

- **`./gradlew xdk:installDist`** - Installs the XDK to `xdk/build/install/xdk/`, with the `xtc` command and the
  legacy `xcc` and `xec` (and their `.bat` files) in `bin/`. This is the recommended installation for development.

- **`./gradlew xdk:distZip`** / **`./gradlew xdk:distTar`** - The same XDK as archives, `xdk-<version>.zip` and
  `xdk-<version>.tar.gz` in `xdk/build/distributions/`, for distribution to other systems.

### Quick Development Setup

For developers who want a working XDK installation on their local machine, such as to try the latest development
version:

1. **Build and install:**
   ```bash
   ./gradlew xdk:installDist
   ```

2. **Add the XDK bin directory to your PATH**, ahead of any installed XDK, such as Homebrew's, which the build leaves
   alone:
   ```bash
   export PATH="/path/to/xvm/xdk/build/install/xdk/bin:$PATH"
   ```

**Tip for Local Development:** You can create a symlink from your home directory to simplify path management:
```bash
ln -sf "/path/to/xvm/xdk/build/install/xdk" ~/xdk-latest
export PATH="$HOME/xdk-latest/bin:$PATH"
```

**Important:** The default `installDist` task creates a complete, self-contained XDK installation with proper classpath configuration and ready-to-use launchers. There's no need to run platform-specific configuration scripts like `cfg_macos.sh` - these are legacy approaches that have been superseded by the current Gradle-based distribution system.

### Environment Configuration

The launchers in `bin/` find the XDK they belong to by themselves, so adding `bin/` to `PATH` is all the setup there
is. `XDK_HOME` is optional: when it names an XDK installation, such as `xdk/build/install/xdk`, the `xtc`, `xcc` and
`xec` commands of any XDK on the `PATH` use that XDK instead.

### Understanding the Build Artifacts

After running any install task, you'll find:

- **`lib/`** - Core Ecstasy modules (`ecstasy.xtc`, `collections.xtc`, etc.)
- **`javatools/`** - Java-based toolchain (`javatools.jar`, bridge modules)
- **`bin/`** - The launchers: `xtc`, and `xcc` and `xec`, the legacy names of `xtc build` and `xtc run`

The difference between `build` and `installDist` is that `build` creates all the necessary artifacts but leaves them in their individual project build directories, while `installDist` assembles everything into a unified, deployable XDK structure ready for use.

---

## Understanding Gradle Clean vs Make Clean

Gradle's `clean` deletes the build outputs, as `make clean` does, but a Gradle build rarely needs it:

```bash
./gradlew clean
```

- Gradle's incremental build tracks each task's inputs and outputs, and reruns only the tasks whose inputs changed
- The build cache restores the outputs of tasks it has seen before, even after a `clean`
- A `clean` makes the next build run every task whose outputs the build cache doesn't have

**Only use `clean` when:**
- You suspect build cache corruption
- You're troubleshooting unusual build behavior
- You're preparing for a completely fresh build for testing

### Composite Build Limitation

**Critical:** Due to our parallel composite build architecture, **never combine `clean` with other build tasks** in a single command:

```bash
# DON'T DO THIS - will cause build failures
./gradlew clean build

# DO THIS INSTEAD - run separately
./gradlew clean
./gradlew build
```

The parallel composite build runs subprojects concurrently, and `clean` will interfere with other tasks that are simultaneously creating files, leading to race conditions and build failures.

Should you, for any reason, need to clear the caches, and really start fresh, you can run the script

./bin/purge-all-build-state.sh

Or do the equivalent actions manually:

1) Close any open Ecstasy projects in your IDEs, to avoid restarting them with a large state change under the hood.
   Optionally, also close your IDE processes.
2) Kill all Gradle daemons.
3) Delete the `$GRADLE_USER_HOME/caches` and `$GRADLE_USER_HOME/daemons` directories. *NOTE: this invalidates
   caches for all Gradle builds on your current system, and rebuilds a new Gradle version.*
4) Run `git clean -xfd` in your build root. Note that this may also delete any IDE configuration that resides
   in your build. You may want to preserve e.g. the `.idea` directory, and then you can do `git clean -xfd -e .idea`
   or perform a dry run `git clean -xfdn`, to see what will be deleted. Note that if you are at this level of
   purging stuff, it's likely a bad idea to hang on to your IDE state anyway.

---

## Debugging the Build

The build should be debuggable through any IDE, for example IntelliJ, using its Gradle tooling API
hook. You can run any task in the project in debug mode from within the IDE, with breakpoints in
the build scripts and/or the underlying non-Ecstasy code, for example in Javatools, to debug the
compiler, runner or disassembler.

### Augmenting the Build Output

The build follows Gradle best practice, and you can run the build, or any task therein, with the standard
verbosity flags. For example, to run the build with more verbose output, use:

```
./gradlew build --info --stacktrace
```

The build also supports Gradle build scans, which can be generated with:

```
./gradlew build --scan --stacktrace
```

Note that build scans are published to the Gradle online build scan repository (as configured
through the Develocity settings plugin, `com.gradle.develocity`), so make sure that you aren't logging any
secrets, and avoid publishing build scans in "--debug" mode, as it may be a potential security
hazard.

You can also combine the above flags, and use all other standard Gradle flags, like `--stacktrace`,
and so on.

### Tasks

To see the list of available tasks for the XDK build, use:

```
./gradlew tasks
```

---

## Versioning and Publishing XDK Artifacts

* Use `publishLocal` to publish an XDK build to the local Maven repository only.
* Use `publish` to publish to both local Maven and remote repositories (GitHub Packages, optionally Maven Central and Gradle Plugin Portal). A GitHub token with permissions is required for remote publishing.
* For release versions (without -SNAPSHOT suffix), you must use `publish -Porg.xtclang.allowRelease=true` to prevent accidental releases.

*Note*: Some publish tasks may have race conditions due to parallel execution. If you encounter publishing errors:

```bash
./gradlew clean
./gradlew publish --no-parallel
```

Remember to run `clean` and the `publish` task separately due to our composite build architecture.

The group and version of the current XDK build and the Ecstasy Gradle plugin are defined in
the properties file "version.properties". Here, we define the version of the current XDK
and the Ecstasy Gradle plugin, as well as their group. The default behavior is to only define the XDK, since
at this point, the Plugin, while decoupled, tracks and maps to the XDK version pretty much 1-1.
This can be taken apart with different semantic versioning, should we need to. Nothing is assuming
the plugin has the same version or group as the XDK. It's just convenient for time being.

The file `gradle/libs.versions.toml` contains all internal and external by-artifact version
dependencies to the XDK project. If you need to add a new plugin, library, or bundle, always define
its details in this version catalog, and nowhere else. The XDK build logic, will dynamically plug in
in values for the XDK and Ecstasy Gradle plugin artifacts that will be used only as references outside this file.

Typically, the project version of anything that is unreleased should be "x.y.z-SNAPSHOT", and the first
action after a release of the XDK is to change the version in "version.properties" to the next micro
version with a SNAPSHOT suffix, by an ordinary PR (see [the release process](../.github/github-release-process.md)).

---

## Releasing and Publishing

Releases go through one workflow, `release.yml`, which builds a release from master and publishes it to Maven
Central, the Gradle Plugin Portal, the JetBrains Marketplace, the VS Code Marketplace and GitHub Releases.
[The release process](../.github/github-release-process.md) describes it. Snapshots are published on every push
to master.

To use a build of your own in an Ecstasy project, publish it to your local Maven repository with
`./gradlew publishLocal`, and add `mavenLocal()` to the project's repositories, as the snapshot configuration in
[Maven Artifacts and IDE Integration](#maven-artifacts-and-ide-integration) does.
