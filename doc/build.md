# Building Ecstasy From Source

This document covers all Gradle build details for the XVM project: tasks, distributions, clean semantics, 
debugging, versioning, and publishing.

**See also:** [Gradle Fundamentals](assumed-gradle-knowledge.md) for developers new to Gradle.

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

---

## Gradle Build Tasks and XDK Setup

The XVM project uses Gradle for building and distribution management. Understanding the different build tasks and installation options is essential for development and deployment.

### Core Build Tasks

- **`./gradlew build`** - Executes the complete build lifecycle including compilation, testing, and packaging. This creates all XDK components but doesn't install them locally.

- **`./gradlew xdk:installDist`** - Installs the complete XDK distribution to `xdk/build/install/xdk/` with cross-platform shell script launchers (`xtc`, `xcc`, `xec`) ready to use immediately. This is the recommended installation method for development.

### Distribution Tasks

#### Installation Tasks (creates local installations):

1. **`./gradlew xdk:installDist`** - **Recommended** default installation with cross-platform shell script launchers
    - **Output**: `xdk/build/install/xdk/`
    - **Contents**: Cross-platform script launchers (`xtc`, `xcc`, `xec` and their `.bat` files)
    - **Ready to use**: Just add `bin/` to your PATH - no configuration needed

#### Archive Tasks (creates distributable archives):

1. **`./gradlew xdk:distZip`** / **`./gradlew xdk:distTar`** - **Recommended** default archives with cross-platform script launchers
    - **Output**: `xdk-{version}.zip` / `xdk-{version}.tar.gz`
    - **Contents**: Cross-platform script launchers (`xtc`, `xcc`, `xec` and their `.bat` files)
    - **Ready to use**: Extract and add `bin/` to PATH

The archive tasks produce the same XDK installation content as their corresponding installation tasks, but package them as ZIP and tar.gz files in the `xdk/build/distributions/` directory. These archives are suitable for distribution and deployment to other systems.

**Archive filenames**, with `<version>` the XDK's version:
- `xdk-<version>.zip` and `xdk-<version>.tar.gz`, with cross-platform script launchers

### Quick Development Setup

For developers who want a working XDK installation on their local machine:

1. **Build and install:**
   ```bash
   ./gradlew xdk:installDist
   ```

2. **Add the XDK bin directory to your PATH:**
   ```bash
   export PATH="/path/to/xvm/xdk/build/install/xdk/bin:$PATH"
   ```

3. **Set XDK_HOME environment variable:**
   ```bash
   export XDK_HOME="/path/to/xvm/xdk/build/install/xdk"
   ```

**Tip for Local Development:** You can create a symlink from your home directory to simplify path management:
```bash
# Recommended for development:
ln -sf "/path/to/xvm/xdk/build/install/xdk" ~/xdk-latest
export PATH="~/xdk-latest/bin:$PATH"
export XDK_HOME="~/xdk-latest"
```

This approach shouldn't be controversial since production installations are handled by package managers anyway.

**Important:** The default `installDist` task creates a complete, self-contained XDK installation with proper classpath configuration and ready-to-use launchers. There's no need to run platform-specific configuration scripts like `cfg_macos.sh` - these are legacy approaches that have been superseded by the current Gradle-based distribution system.

### Environment Configuration

Once you have an XDK installation (via any of the `install` group tasks), configure your environment:

- **XDK_HOME**: Set this to the root of your XDK installation directory (e.g., `xdk/build/install/xdk`)
- **PATH**: Add `$XDK_HOME/bin` to your PATH to access `xec` and `xcc` launchers

When `XDK_HOME` is properly set and the launchers are in your PATH, any `xec` (Ecstasy runner) or `xcc` (Ecstasy compiler) command will automatically use the correct XDK libraries and classpath.

### Understanding the Build Artifacts

After running any install task, you'll find:

- **`lib/`** - Core Ecstasy modules (`ecstasy.xtc`, `collections.xtc`, etc.)
- **`javatools/`** - Java-based toolchain (`javatools.jar`, bridge modules)
- **`bin/`** - Executable launchers (if using launcher variants)
    - `xec` - Ecstasy code runner
    - `xcc` - Ecstasy compiler

The difference between `build` and `installDist` is that `build` creates all the necessary artifacts but leaves them in their individual project build directories, while `installDist` assembles everything into a unified, deployable XDK structure ready for use.

---

## Understanding Gradle Clean vs Make Clean

**Important:** Gradle's `clean` is fundamentally different from traditional `make clean`:

- **Make clean**: Simply deletes all build outputs ("delete everything" semantic)
- **Gradle clean**: Intelligently removes only outputs that need to be rebuilt, leveraging Gradle's incremental build system and caching

### When to Use Clean

```bash
./gradlew clean
```

Gradle's incremental build system tracks input/output relationships and only rebuilds what has changed. You should **rarely need** to run `clean` because:

- Gradle automatically detects when files need to be rebuilt
- The build cache preserves intermediate outputs for faster rebuilds
- Clean invalidates all cached work, making subsequent builds slower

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
3) Delete the `$GRADLE_USER_HOME/cache` and `$GRADLE_USER_HOME/daemons` directories. *NOTE: this invalidates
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
through the `gradle-enterprise` settings plugin.), so make sure that you aren't logging any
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
* For release versions (without -SNAPSHOT suffix), you must use `publish -PallowRelease=true` to prevent accidental releases.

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

## Bleeding Edge for Developers

If you would like to contribute to the Ecstasy Project, use the latest development version by building and installing locally:

```
./gradlew xdk:installDist
```

*Note*: this builds the XDK into `xdk/build/install/xdk` and leaves an installed XDK, such as Homebrew's, alone. Put
`xdk/build/install/xdk/bin` ahead of it on your `PATH` to use the build.

For more information about the Ecstasy Gradle plugin's DSL, see [plugin/README.md](../plugin/README.md).

---

## Releasing and Publishing

Releases go through one workflow, `release.yml`, which builds a release from master and publishes it to Maven
Central, the Gradle Plugin Portal, the JetBrains Marketplace, the VS Code Marketplace and GitHub Releases.
[The release process](../.github/github-release-process.md) describes it. Snapshots are published on every push
to master.

To use a build of your own in an Ecstasy project, publish it to your local Maven repository with
`./gradlew publishLocal`, and add that repository to the project:

```
repositories {
   mavenLocal()
}
```

---

## Appendix: Gradle Fundamentals

This project follows industry-standard Gradle/Maven conventions. The build is designed to "just work" - clone and run `./gradlew build`.

**For developers new to Gradle**, we've documented the essential concepts you'll need:

**[Assumed Gradle Knowledge](assumed-gradle-knowledge.md)** - Covers the build lifecycle, source sets, artifacts, repositories, and the Gradle wrapper.

Key points:
- Always use `./gradlew` (the wrapper), never a system-installed `gradle`
- The build uses standard Maven artifact conventions (`group:name:version`)
- Gradle's `clean` is different from `make clean` - you rarely need it
