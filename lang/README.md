# Ecstasy Language Tooling

The compiler-backed LSP is the default server for the IntelliJ and VS Code integrations.
It provides diagnostics, semantic highlighting, navigation, completion and compiler-checked
refactorings, including analysis of incomplete source. Both editors can also build, run, debug and
test modules with that compiler (embedded mode), beside Gradle and, in IntelliJ, `xtc` itself, and
debug a program run outside the editor; see
[embedded build and run](lsp-server/README.md#embedded-build-and-run). Tree-sitter is a
selectable syntax-only adapter. Coding agents, such as Codex and Claude Code, can use the server too; see
[Coding agents](doc/user-guide/coding-agents.md). See the [manual playbook](doc/manual-test-plan.md) for feature
boundaries, test fixtures, native harness commands and client compatibility limits.

## Status

The IntelliJ plugin and the VS Code extension are released with the XDK, from 0.5.0 on, on the JetBrains
Marketplace and the VS Code Marketplace, and builds of master are on IntelliJ's alpha channel and VS Code's
pre-releases. Features and settings may still change between releases. Bug reports and feedback are welcome.

## Enabling the Lang Build

The root `gradle.properties` leaves the lang build out, since lang resolves the IntelliJ Platform, the VS Code
tooling and their dependencies, which an ordinary XDK build shouldn't pay for. Two properties control it:

| Property | Purpose |
|----------|---------|
| `includeBuildLang` | Include lang as a build (for IDE visibility and `./gradlew lang:*` tasks) |
| `includeBuildAttachLang` | Attach lang lifecycle tasks to root build (so `./gradlew build` includes lang) |

### Option 1: Command Line (Temporary)

```bash
./gradlew build -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

### Option 2: Environment Variables (Session/Shell)

```bash
export ORG_GRADLE_PROJECT_includeBuildLang=true
export ORG_GRADLE_PROJECT_includeBuildAttachLang=true
./gradlew build
```

### Option 3: Edit gradle.properties (Persistent)

In the root `gradle.properties`, change:

```properties
includeBuildLang=true
includeBuildAttachLang=true
```

Commits leave both off; CI turns them on in the jobs that check lang, as
[composite build semantics](../AGENTS.md#composite-build-semantics) in AGENTS.md describes.

## Testing the Tree-sitter Parser

The tree-sitter adapter is tested against the entire XDK corpus (the `.x` files of the `lib_*` directories and `manualTests`).
This ensures the grammar can parse real-world Ecstasy code.

```bash
# Run the full corpus test (requires lang build enabled)
./gradlew :lang:tree-sitter:testTreeSitterParse 

# Filter to specific files (comma-separated patterns)
./gradlew :lang:tree-sitter:testTreeSitterParse -PtestFiles=ecstasy/numbers

# Disable timing output
./gradlew :lang:tree-sitter:testTreeSitterParse -PshowTiming=false
```

The test outputs parse timing sorted by slowest files, helping identify grammar bottlenecks.

## Subprojects

| Project | Description |
|---------|-------------|
| [dsl](./dsl/) | Language model DSL and editor support generators |
| [tree-sitter](./tree-sitter/) | Tree-sitter grammar for incremental parsing |
| [lsp-server](./lsp-server/) | Language Server Protocol implementation |
| [dap-server](./dap-server/) | Debug Adapter Protocol implementation, which the language server hosts |
| [intellij-plugin](./intellij-plugin/) | IntelliJ IDEA plugin |
| [vscode-extension](./vscode-extension/) | VS Code extension |

## Building

```bash
# Build everything
./gradlew build

# Build specific projects
./gradlew :lang:dsl:build
./gradlew :lang:lsp-server:build
./gradlew :lang:intellij-plugin:buildPlugin
./gradlew :lang:vscode-extension:build
```

## Kotlin Formatting

Spotless runs ktlint over Kotlin sources, tests, IntelliJ integration tests
and the `lang` Gradle scripts. Versions are pinned in
the shared version catalog. The local `.editorconfig` permits concise single-expression `when`
entries alongside entries that need blocks. Generated build outputs are excluded. From the repository root:

```bash
# Format all lang Kotlin sources and Gradle scripts
./gradlew :lang:spotlessApply -PincludeBuildLang=true -PincludeBuildAttachLang=true

# Verify without modifying files
./gradlew :lang:spotlessCheck -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

For one module, use a task such as `:lang:lsp-server:spotlessCheck`. Local Kotlin compilation
formats that module's sources before compiling, and local `check` also applies formatting first.
When `CI` is set, compilation and checks only verify formatting. Explicit `spotlessCheck` is always
read-only. Spotless invokes the ktlint engine directly; the separate ktlint Gradle plugin is not
used. Formatting and ktlint's non-formatting rules (such as naming) are both checked.

## Native Library Build (Tree-sitter)

The Tree-sitter adapter parses with a native library compiled from the generated grammar. Zig
cross-compiles it for every platform from any machine, and the server jar packages the libraries,
so building the server builds them.

```bash
# Build the native libraries for every platform, cached in ~/.gradle/caches (downloads Zig)
./gradlew :lang:tree-sitter:buildAllNativeLibrariesOnDemand

# Run the IDE with the Tree-sitter adapter
./gradlew :lang:intellij-plugin:runIde -Plsp.adapter=treesitter
```

### Supported Platforms

| Platform | Output | Architecture |
|----------|--------|--------------|
| darwin-arm64 | `libtree-sitter-xtc.dylib` | Mach-O arm64 |
| darwin-x64 | `libtree-sitter-xtc.dylib` | Mach-O x86_64 |
| linux-x64 | `libtree-sitter-xtc.so` | ELF x86-64 |
| linux-arm64 | `libtree-sitter-xtc.so` | ELF aarch64 |
| windows-x64 | `libtree-sitter-xtc.dll` | PE32+ x86-64 |

For detailed documentation on native library builds, Zig cross-compilation, and LSP adapter integration,
see **[tree-sitter/README.md → Native Library Build](./tree-sitter/README.md#native-library-build)**.

## IntelliJ Plugin

The [plugin's README](./intellij-plugin/README.md) says how to install it, from the JetBrains Marketplace (a
release, or master's builds on its alpha channel) or from a ZIP, how to build and run it in a development IDE, and
how it is published.

## Generating Editor Support

The DSL project generates syntax highlighting files for multiple editors:

```bash
# Generate all editor support files
./gradlew :lang:dsl:generateEditorSupport

# Update the checked-in examples
./gradlew :lang:updateGeneratedExamples
```

Generated files:
- `xtc.tmLanguage.json` - TextMate grammar (VS Code, IntelliJ, Sublime)
- `language-configuration.json` - VS Code language config
- `xtc.vim` - Vim syntax file
- `xtc-mode.el` - Emacs major mode
- `grammar.js` - Tree-sitter grammar
- `highlights.scm` - Tree-sitter highlights

## Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                     IDE / Editor                                │
│            (VSCode, IntelliJ, Vim, Emacs, etc.)                 │
└─────────────────────────┬───────────────────────────────────────┘
                          │ LSP (JSON-RPC)
┌─────────────────────────▼───────────────────────────────────────┐
│                   lsp-server                                    │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │                  Adapter (interface)                    │    │
│  │  ┌──────────────┬──────────────┬──────────────┐         │    │
│  │  │ Mock         │ TreeSitter   │ Xdk          │         │    │
│  │  │ (regex)      │ (syntax)     │ (compiler)   │         │    │
│  │  └──────────────┴──────────────┴──────────────┘         │    │
│  └─────────────────────────────────────────────────────────┘    │
└─────────────────────────────────────────────────────────────────┘
```

### LSP Adapter Selection

```bash
# Tree-sitter (explicit syntax-only alternative) - syntax-aware features and workspace index
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=treesitter

# Mock - regex-based, for testing without native libraries
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=mock

# Compiler (default) - diagnostics and semantic features, with bundled XDK modules
./gradlew :lang:lsp-server:fatJar -Plsp.adapter=compiler
```

Compiler mode is the default. Its semantic features and dependency host API are described in the
[LSP server README](./lsp-server/README.md), including supported requests and
project/workspace limits. No external XDK installation is required.

## Feature and Architecture Guides

- [LSP server](./lsp-server/README.md): adapter capabilities, runtime and configuration.
- [Configuration reference](./doc/configuration.md): every editor setting, server property, environment variable,
  build property and path of the tooling, and how each setting reaches the language server.
- [Manual playbook](./doc/manual-test-plan.md): runnable examples, native IDE tests and feature limits.
- [Compiler architecture](../javatools/lsp-compiler.md):
  why tooling needs compiler facts, diagnostic ownership and bounded partial analysis.
- [IntelliJ plugin](./intellij-plugin/README.md) and [VS Code extension](./vscode-extension/README.md):
  installation, settings and publication.
- [Tree-sitter](./tree-sitter/README.md): grammar and native library builds.

## Why the server runs in a process of its own

The editors start the language server as a Java process of its own; IntelliJ starts it with its own
JBR through LSP4IJ's `JavaProcessCommandBuilder`. That keeps the server's lsp4j apart from the one in
LSP4IJ, keeps a crash or a full heap in the server out of the editor, and gives the Tree-sitter
adapter's jtreesitter the Java 23 or later that its FFM bindings need. The versions of lsp4j, LSP4IJ,
jtreesitter, the Tree-sitter CLI and the IntelliJ Platform are in `gradle/libs.versions.toml`.

## Naming

The language is Ecstasy, and what users read says so: VS Code's display name, command titles and
categories, settings groups and debugger label, and IntelliJ's language, wizard and run configuration
names. Identifiers keep `xtc` where other tools depend on it, such as the TextMate scope `source.xtc`
and the `xtc.tmLanguage.json` file names.
