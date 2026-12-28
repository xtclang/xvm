# Welcome to Ecstasy! #

[![Verify Commit](https://github.com/xtclang/xvm/actions/workflows/commit.yml/badge.svg?branch=master)](https://github.com/xtclang/xvm/actions/workflows/commit.yml)
[![Nightly](https://github.com/xtclang/xvm/actions/workflows/nightly.yml/badge.svg?branch=master)](https://github.com/xtclang/xvm/actions/workflows/nightly.yml)
[![Publish Snapshots](https://github.com/xtclang/xvm/actions/workflows/publish-snapshot.yml/badge.svg?branch=master)](https://github.com/xtclang/xvm/actions/workflows/publish-snapshot.yml)
[![Publish Docker Images](https://github.com/xtclang/xvm/actions/workflows/publish-docker.yml/badge.svg?branch=master)](https://github.com/xtclang/xvm/actions/workflows/publish-docker.yml)

[![Latest release](https://img.shields.io/github/v/release/xtclang/xvm?label=release)](https://github.com/xtclang/xvm/releases/latest)
[![GitHub release downloads](https://img.shields.io/github/downloads/xtclang/xvm/total?label=GitHub%20release%20downloads)](https://github.com/xtclang/xvm/releases)
[![Latest snapshot](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fcentral.sonatype.com%2Frepository%2Fmaven-snapshots%2Forg%2Fxtclang%2Fxdk%2Fmaven-metadata.xml&label=snapshot)](https://github.com/xtclang/xvm/releases/tag/xdk-snapshots)
[![Homebrew](https://img.shields.io/badge/Homebrew-xtclang%2Fxvm%2Fxdk-orange?logo=homebrew)](https://github.com/xtclang/homebrew-xvm)
[![Docker](https://img.shields.io/badge/Docker-ghcr.io%2Fxtclang%2Fxvm-blue?logo=docker)](https://github.com/xtclang/xvm/pkgs/container/xvm)
[![Maven Central](https://img.shields.io/maven-central/v/org.xtclang/xdk?label=Maven%20Central)](https://central.sonatype.com/artifact/org.xtclang/xdk)
[![Gradle Plugin Portal](https://img.shields.io/gradle-plugin-portal/v/org.xtclang.xtc-plugin?label=Gradle%20Plugin%20Portal)](https://plugins.gradle.org/plugin/org.xtclang.xtc-plugin)
[![JetBrains Marketplace](https://img.shields.io/jetbrains/plugin/v/31202?label=JetBrains%20Marketplace)](https://plugins.jetbrains.com/plugin/31202-ecstasy-language-support)
[![VS Code Marketplace](https://vsmarketplacebadges.dev/version-short/xtclang.xtc-language.svg?label=VS%20Code%20Marketplace)](https://marketplace.visualstudio.com/items?itemName=xtclang.xtc-language)

This is the public repository for the Ecstasy language ([xtclang.org](http://xtclang.org/)) and the
Ecstasy virtual machine (XVM) project.

## Quick Start

**Want to try Ecstasy right now? Here's the fastest way:**

### Option 1: Homebrew (macOS/Linux) - Recommended
```bash
# Install Homebrew if you don't have it: https://brew.sh/
brew install xtclang/xvm/xdk     # the latest release; xtclang/xvm/xdk-latest is master's latest snapshot

# Create your first Ecstasy program
echo 'module HelloWorld { void run() { @Inject Console console; console.print("Hello, World!"); } }' > HelloWorld.x

# Compile and run it
xtc build HelloWorld.x
xtc run HelloWorld
```

### Option 2: Docker - Works everywhere
```bash
# Create your first program
echo 'module HelloWorld { void run() { @Inject Console console; console.print("Hello, World!"); } }' > HelloWorld.x

# Compile and run using Docker. The tag latest is master's latest snapshot;
# a release's tag is its version (see doc/downloads.md)
docker run --rm -v $(pwd):/workspace ghcr.io/xtclang/xvm:latest xtc build /workspace/HelloWorld.x
docker run --rm -v $(pwd):/workspace ghcr.io/xtclang/xvm:latest xtc run /workspace/HelloWorld
```

### Option 3: Build from source
```bash
git clone https://github.com/xtclang/xvm.git
cd xvm
./gradlew xdk:installDist
export PATH=$PWD/xdk/build/install/xdk/bin:$PATH

# Now you can use xtc commands
```

**Next Steps:**
- [Learn Ecstasy Language Basics](https://github.com/xtclang/xvm/wiki)
- [Releases and downloads](doc/downloads.md)
- [XDK Development Kit Guide](#installation-options) (below)
- [Docker Development Guide](docker/README.md)
- [GitHub Actions & CI Documentation](.github/github-workflows.md)

---

## Documentation Navigation

The repository's documentation is organized as follows:

### Core Documentation
- **[Main README](README.md)** (this file) - Platform overview, quickstart, and XDK installation
- **[Releases and Downloads](doc/downloads.md)** - Where each release and master's latest snapshot are, for every artifact
- **[Contributing Guide](CONTRIBUTING.md)** - How to contribute to the Ecstasy project
- **[Code of Conduct](CODE_OF_CONDUCT.md)** - Community guidelines and expectations

### Build & Development
- **[Building Ecstasy From Source](doc/build.md)** - Build tasks, distributions, clean semantics, debugging, versioning, and publishing
- **[Git Workflow](doc/git-workflow.md)** - Rebase-only linear history, branch workflow, and GitHub branch protection
- **[Gradle Fundamentals](doc/assumed-gradle-knowledge.md)** - Essential Gradle concepts for developers new to Gradle

### Tools & CLI
- **[Ecstasy CLI Reference](doc/xtc-cli.md)** - Command-line tools: `xtc init`, `xtc build`, `xtc run`, `xtc test`
- **[Editors](lang/doc/user-guide/README.md)** - The Ecstasy plugin for IntelliJ IDEA and extension for VS Code
- **[Coding agents](lang/doc/user-guide/coding-agents.md)** - Ecstasy's compiler, tests and refactorings as tools for Codex, Claude Code and others (MCP)
- **[Docker Guide](docker/README.md)** - Container development, build instructions, and CI integration
- **[GitHub Actions](/.github/github-workflows.md)** - CI/CD pipeline, workflows, and automation documentation

### Language Documentation
- **[Ecstasy Language Wiki](https://github.com/xtclang/xvm/wiki)** - Language specification, tutorials, and examples
- **[Ecstasy Language Website](http://xtclang.org/)** - Official language website and resources
- **[Core Documentation](doc/documentation.md)** - Language specification files, BNF grammar, and VM instruction set

---

## What is Ecstasy?

<table style="border-collapse: collapse; border: none; border-spacing: 0; padding: 0;">
<tr style="border: none;"><td style="border: none; padding: 0;">

![Ecstasy](./doc/logo/x.jpg "The Ecstasy Project")

</td><td style="border: none; padding: 0;">

Ecstasy is an application programming language, designed to enable modular development and long-term
sustainability of secure, "serverless cloud" applications. Ecstasy leverages a reactive,
event-driven, service- and fiber-based execution model within a container-based architecture to
achieve energy-efficient, high-density, autonomically-managed deployments. In a nut-shell, Ecstasy
is designed to be secure, easy to deploy, easy to monitor, easy to manage, and easy to evolve.

</td></tr></table>

The Ecstasy project includes: a development kit (the Ecstasy development kit, the "xdk") that is
produced from this git repo; a programming language specification; a core set of runtime modules
(libraries); a portable, type-safe, and verifiable Intermediate Representation (IR); a
proof-of-concept interpreted runtime; a JIT compiler targeting the JVM (in development); and a
tool-chain with both Java and Ecstasy implementations being actively developed.

The Ecstasy language supports first class modules, including versioning and conditionality; first
class functions, including currying and partial application; type-safe object orientation,
including support for auto-narrowing types, type-safe covariance, mixins, and duck-typed interfaces;
type inference; first class deeply-immutable types; first class asynchronous services, including
both automatic `async/await`-style and promises-based (`@Future`) programming models; and first
class software containers, including resource injection and transitively-closed, immutable type
systems. _And much, much more._

Read more at: [https://github.com/xtclang/xvm/wiki](https://github.com/xtclang/xvm/wiki)

Find out more about [how you can contribute to Ecstasy](CONTRIBUTING.md).

And please respect our [code of conduct](CODE_OF_CONDUCT.md) and each other.

## Installation Options

[Releases and Downloads](doc/downloads.md) lists where each release and master's latest snapshot are. Between
releases, the XDK is published as snapshots of the next version, `<version>-SNAPSHOT`, which change with every push
to master; a release, such as `0.5.0`, never changes. [GitHub Workflows](.github/github-workflows.md) describes how
and when CI publishes each.

### Homebrew (macOS/Linux)

The tap [xtclang/homebrew-xvm](https://github.com/xtclang/homebrew-xvm) has two formulae: `xdk`, the latest release,
and `xdk-latest`, master's latest snapshot, which CI rebuilds on every push to master.

```bash
# Install Homebrew if you have not already done so: https://brew.sh/
brew install xtclang/xvm/xdk           # the latest release
brew install xtclang/xvm/xdk-latest    # or master's latest snapshot

# Upgrade
brew update && brew upgrade xdk          # to a new release
brew update && brew upgrade xdk-latest   # to the latest snapshot
```

Both install the `xtc` command, so only one of them can be installed at a time: `brew uninstall` one
before installing the other. Installing by the full name, as above, is what trusts a third-party tap's formula since
Homebrew 6; the [tap's README](https://github.com/xtclang/homebrew-xvm#readme) gives the other ways to trust it.

Each snapshot gets a unique timestamp-based version (`<version>-SNAPSHOT.<timestamp>`). Run `brew update` first
to refresh the tap; then `brew upgrade xdk-latest` detects the newer build.

### Windows

Download `xdk-<version>.zip` from the [latest release](https://github.com/xtclang/xvm/releases/latest), unzip it, and
add its `bin` directory, which has `xtc.bat`, to `PATH`. The XDK needs Java 25.

### Docker Container

The tag `latest` is master's latest snapshot; a release's tag is its version, `ghcr.io/xtclang/xvm:<version>`.

```bash
# Run XDK commands in container
docker run --rm -v $(pwd):/workspace ghcr.io/xtclang/xvm:latest xtc build /workspace/MyModule.x
docker run --rm -v $(pwd):/workspace ghcr.io/xtclang/xvm:latest xtc run /workspace/MyModule

# Interactive development shell
docker run -it --rm -v $(pwd):/workspace ghcr.io/xtclang/xvm:latest sh
```

The image runs natively on `linux/amd64` and `linux/arm64`. The [Docker guide](docker/README.md) covers its tags and
building it, and [.devcontainer/README.md](.devcontainer/README.md) the VS Code development container.

### Ecstasy Command-Line Tools

The XDK's `xtc` command creates, builds, runs, tests and bundles Ecstasy modules: `xtc init`, `xtc build`, `xtc run`,
`xtc test` and `xtc bundle`. The **[Ecstasy CLI Reference](doc/xtc-cli.md)** documents them.

### Building from Source

The Quick Start's third option builds and installs the XDK. **[Building Ecstasy From Source](doc/build.md)** covers what
the build needs, its tasks, distributions, debugging and publishing.

## Development

### Gradle Plugin and Build System Testing

For examples of using the [Ecstasy Gradle plugin](plugin/README.md) and testing Ecstasy applications, see the [**manualTests**](manualTests/build.gradle.kts) inline documentation. This project demonstrates:

- Ecstasy Gradle plugin configuration and usage
- Build lifecycle best practices and caching
- Configuration cache compatibility
- Custom task creation and testing scenarios
- Debugging and troubleshooting Ecstasy builds

The manualTests project serves as both integration tests and documentation for the Ecstasy build system.

### Git Workflow

We use a **rebase-only, linear history** workflow. Never merge from master to branches - always rebase. For the full workflow including branch setup, conflict resolution, commit cleanup, and GitHub branch protection, see the **[Git Workflow Guide](doc/git-workflow.md)**.

## Status

Version 0.5. That's way _before_ version 1.0. In other words, Ecstasy is about as mature as
Windows 3.1 was.

**Warning:** The Ecstasy project is not yet certified for production use. This is a large and
extremely ambitious project, and _it may yet be several years before this project is certified for
production use_.

Our goal is to always honestly communicate the status of this project, and to respect those who
contribute and use the project by facilitating a healthy, active community, and a useful,
high-quality project. Whether you are looking to learn about language design and development,
compiler technology, or the applicability of language design to the serverless cloud, we have a
place for you here. Feel free to lurk. Feel free to fork the project. Feel free to contribute.

We only "_get one chance to make a good first impression_", and we are determined not to waste it.
We will not ask developers to waste their time attempting to use an incomplete project, so if you
are here for a work reason, it's probably still a bit too early for you to be using this for your
day job. On the other hand, if you are here to learn and/or contribute, then you are right on time!
Our doors are open.

## License

The license for source code is Apache 2.0, unless explicitly noted. We chose Apache 2.0 for its
compatibility with almost every reasonable use, and its compatibility with almost every license,
reasonable or otherwise.

The license for documentation (including any the embedded markdown API documentation and/or
derivative forms thereof) is Creative Commons CC-BY-4.0, unless explicitly noted.

To help ensure clean IP (which will help us keep this project free and open source), pull requests
for source code changes require a signed contributor agreement to be submitted in advance. We use
the Apache contributor model agreements (modified to identify this specific project), which can be
found in the [license](./license) directory. Contributors are required to sign and submit an Ecstasy
Project Individual Contributor License Agreement (ICLA), or be a named employee on an Ecstasy
Project Corporate Contributor License Agreement (CCLA), both derived directly from the Apache
agreements of the same name. (Sorry for the paper-work! We hate it, too!)

The Ecstasy name is a trademark owned and administered by The Ecstasy Project. Unlicensed use of the
Ecstasy trademark is prohibited and will constitute infringement.

All content of the project not covered by the above terms is probably an accident that we need to be
made aware of, and remains (c) The Ecstasy Project, all rights reserved.

## Layout

The project is organized as a number of subprojects, with the important ones to know about being:

* The Ecstasy core library is in the [xvm/lib_ecstasy](./lib_ecstasy) directory, and is conceptually
  like `stdlib` for C, or `rt.jar` for Java. When the XDK is built, the resulting module is located
  at `xdk/lib/ecstasy.xtc`. This module contains portions of the Ecstasy tool chain, including the
  lexer and parser. (Ecstasy source files use an `.x` extension, and are compiled into a single
  module file with an `.xtc` extension.)

* The Java tool chain (including an Ecstasy compiler and interpreter) is located in the
  [xvm/javatools](./javatools) directory. When the XDK is built, the resulting `.jar` file is
  located at `xdk/javatools/javatools.jar`.

* There is an Ecstasy library in [xvm/javatools_bridge](./javatools_bridge) that is used by the Java
  interpreter to bootstrap the runtime. When the XDK is built, the resulting module is located at
  `xdk/javatools/javatools_bridge.xtc`.

* The wiki documentation is [online](https://github.com/xtclang/xvm/wiki). There is an
  [introduction to Ecstasy](https://github.com/xtclang/xvm/wiki/lang-intro) that is being written
  for new users.

* Various other directories will have a `README.md` file that explains their purpose.

To clone and build the project, see the Quick Start's third option and
[Building Ecstasy From Source](doc/build.md). [Contributing to Ecstasy](CONTRIBUTING.md) says how to get started.

## Related Repositories

The xtclang organization maintains several repositories supporting the Ecstasy ecosystem:

### Core Platform
- **[platform](https://github.com/xtclang/platform)** - Ecstasy "Platform as a Service" implementation for cloud deployment
- **[examples](https://github.com/xtclang/examples)** - Examples of web applications hosted by the platform

### Getting Started
- **[xtc-app-template](https://github.com/xtclang/xtc-app-template)** - A template repository for the simplest Ecstasy
  application, built with the Ecstasy Gradle plugin

### Distribution & Packaging
- **[homebrew-xvm](https://github.com/xtclang/homebrew-xvm)** - Homebrew tap for macOS/Linux XDK installations

### Research & Extensions
- **[jmixin](https://github.com/xtclang/jmixin)** - Java port of Ecstasy mixin functionality for research and comparison

## Questions?

To submit a contributor agreement, sign up for very hard work, fork over a giant
pile of cash, or in case of emergency: "info _at_ xtclang _dot_ org", but please
understand if we cannot respond to every e-mail. Thank you.
