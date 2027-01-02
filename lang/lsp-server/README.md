# Ecstasy Language Server

This is the language server for Ecstasy. It implements the Language Server Protocol (LSP) and speaks
JSON-RPC over stdin and stdout. The [IntelliJ plugin](../intellij-plugin/README.md) and the
[VS Code extension](../vscode-extension/README.md) ship it and start it. Any other LSP client can run
it too: see [Clients without an editor](#clients-without-an-editor).

The same process also builds, runs and tests Ecstasy modules, and hosts debug sessions. The editors
need no Gradle and no installed XDK for that.

The [configuration reference](../doc/configuration.md) lists every setting, property, environment
variable and file location. This README does not repeat them.

## Backends

The server analyzes code through an adapter, its backend. A server process keeps one adapter for its
whole life.

| Adapter | Value | What it is for |
|---------|-------|----------------|
| Compiler (default) | `compiler` | The Ecstasy compiler and the XDK libraries bundled in the jar: diagnostics, semantics, refactoring, build, run and debug |
| Tree-sitter | `treesitter` | Syntax only, from a Tree-sitter parse, with no type checking |
| Mock | `mock` | A regex-based subset for tests, and the fallback when Tree-sitter's native library fails to load |

The compiler adapter needs no installed XDK. When the server falls back to Mock, it warns the user.

To choose one:

- **In an editor:** run **Ecstasy: Switch Language Adapter** in VS Code, or **Tools > Switch Ecstasy
  Language Adapter** in IntelliJ. Both also take **Ctrl+Alt+X, then A**. The editor restarts the
  server and keeps unsaved buffers.
- **By hand:** start the server with `-Dxtc.lsp.adapter=treesitter` (or `compiler`, `mock`).
- **Otherwise:** the server uses the default built into the jar. That is the `lsp.adapter` Gradle
  property, `compiler` unless you set it.

The startup banner on stderr names the active backend and the log file, as a `file:` URI, which
the editors' consoles turn into a link that opens it:

```text
========================================
Ecstasy Language Server v0.5.1-SNAPSHOT
backend: Ecstasy Compiler
log file: file:///home/user/.xtc/logs/lsp/server-<pid>-<start>/server.log
========================================
```

## Features

### Backend comparison

The compiler adapter offers every feature below. Tree-sitter offers the syntax-based ones. The server
advertises only what the active adapter implements. The Mock adapter offers a regex-based subset:
symbols, hover, keyword completion, same-file navigation and rename, folding, organize imports,
formatting and import links.

| Feature | Compiler | Tree-sitter |
|---------|----------|-------------|
| Diagnostics | Compiler errors and warnings; push and pull | Parser errors |
| Hover | Declaration and type | Declaration |
| Completion | Scope, members, statics and argument values | From the syntax context |
| Inline completion | Names and argument values | No |
| Signature help | Selected and candidate overloads | Same file |
| Definition, references, highlights | Across the source graph and the XDK | Syntax and a workspace index |
| Declaration, type definition, implementation | Yes | No |
| Type and call hierarchy | Yes | No |
| Document and workspace symbols | Yes, including unopened modules | Yes |
| Folding and selection ranges | Yes | Yes |
| Semantic tokens | Resolved names and modifiers | Syntax-based |
| Inlay hints | Inferred types and parameter names | No |
| Inline values while debugging | Yes | No |
| Rename | Checked by recompiling the source graph; also moves files | Syntax-based |
| Code actions | Quick fixes, imports, extract, inline, safe delete, doc comments | Organize imports, doc comments |
| Formatting: document, range, on type | Yes | Yes |
| Document links | URLs and import targets | URLs |
| Code lenses | Run and reference counts | Run |
| Linked editing | Yes | Yes |

The [manual test plan](../doc/manual-test-plan.md) shows every feature by example, per adapter.
[Tree-sitter functionality](../tree-sitter/doc/functionality.md) says what syntax alone can and
cannot do.

The compiler adapter finds the source modules in the workspace folders by itself. An editor can also
configure the source graph and libraries; see the configuration reference. XDK library sources open
read-only. Clients that support LSP 3.18's `workspace/textDocumentContent` get them as
`ecstasy-library:` documents; others get read-only file copies.

The server uses UTF-16 positions. It supports request cancellation, work-done progress, partial
results for large answers, and `$/setTrace`.

### Extensions

Besides LSP's own messages, the server speaks an `xtc/` extension. The `initialize` result
advertises its version as `capabilities.experimental.xtcProtocol`. That number goes up with any
incompatible change to an `xtc/` message; a new message or an optional new field keeps it.

| Message | Direction | Purpose |
|---------|-----------|---------|
| `xtc/languageServiceStatus` | request | The server's state: adapter, version, logs, queues and open requests |
| `xtc/busy` | request | `{requests, compilerJobs}`: both 0 means the server has nothing in hand |
| `xtc/healthCheck` | request | Whether the adapter is healthy, with the version and bundled XDK commit |
| `xtc/exportLogs` | request | A bounded archive of recent logs and traces, for a support bundle |
| `xtc/heapReport` | request | What the server's caches hold; with `dump`, a heap dump analysis too |
| `xtc/compilerSourceModules` | request | The source modules the compiler works with |
| `xtc/discoverConsumers` | request | Modules under given folders that import the current source graph |
| `xtc/endOfLine` | request | The line ending a file's `.editorconfig` asks for |
| `xtc/rename`, `xtc/renameFiles` | request | A rename's edits plus the source-graph change to apply with them |
| `xtc/build` | request | Build modules and their dependencies |
| `xtc/run` | request | Build, then run a module's entry method or its tests |
| `xtc/stopRun`, `xtc/runInput` | request | Stop a run; send it console input |
| `xtc/importGradle` | request | Import a Gradle build's model |
| `xtc/runGradle` | request | Run a Gradle command, with a run's output, input and stop |
| `xtc/runLenses` | request | A document's Run lenses |
| `xtc/tests` | request | Each module's xunit tests, as a tree |
| `xtc/debugStart`, `xtc/debugEnd` | request, notification | Start and end a debug (DAP) session carried over the LSP connection |
| `xtc/debugMessage` | both ways | One DAP message of such a session |
| `xtc/runOutput`, `xtc/runExited` | to the client | A run's output and its single final outcome |
| `xtc/testEvent` | to the client | xunit's events for a test run |
| `xtc/replacedLibraries` | to the client | Bundled libraries the workspace replaces, and folders that must build with Gradle |
| `xtc/gradleProjects` | to the client | The Gradle project of each source module |
| `xtc/debugTask` | request to the client | Run a module's Gradle task or `xtc run` under the debugger |
| `xtc/mayRunGradle` | request to the client | Whether the user trusts a Gradle build, which may be outside the workspace, so that the server may run it |

The message and parameter types are in [`lang/protocol`](../protocol/src/main/kotlin/org/xvm/lsp/protocol/).
Clients other than the two editors should use only `xtc/busy`, `xtc/healthCheck`,
`xtc/languageServiceStatus`, `xtc/build`, and the run and test messages. The others serve the
editors' own features and change with them.

### Embedded build and run

The compiler adapter can build, run, test and debug source modules without Gradle, except that Gradle
first makes the inputs that the imported model says it makes. The editors call this their *embedded* build mode. Other adapters refuse these requests.

- A build compiles the text the server holds, including unsaved buffers. It shares the compile
  queue with editor analysis and reuses a module whose inputs have not changed.
- A build compiles into memory. With `write`, which the editors' Build commands send, it also writes
  the modules to `build/xtc/embedded/` in the workspace folder that owns them: `lib/`,
  `dependencies/` and `manifest.json`.
- A program's or a test run's worker receives the compiled modules with the `run` command. Tests
  have what `xtc test` gives them (`EmbeddingSupport.runTests`), in a worker that ends with them.
- Programs and tests never run inside the server. Each run has an execution worker JVM of its own, up
  to four at a time.
- Test runs use xunit and report each test as an `xtc/testEvent`.
- Debug sessions launch through the same build and workers. They can also attach to a program run
  with `xtc run --debug`.

The [user guide](../doc/user-guide/building-and-running.md) describes the build modes and runs from
the editor's side, and [the debugger](../doc/user-guide/debugging.md) the debugging features.

#### How a build uses the module-set call

A build makes one `EmbeddingSupport.compileModuleSet` call for the folder's modules, in the order
of their dependencies (`XdkCompileEngine`'s `build`):

- If earlier compiles of the same sources and dependencies answer every module, and the build does
  not ask to rebuild, it makes no call.
- Each module whose sources the server could read becomes a source module of the set. It reads the
  captured text, unsaved buffers included, and sees only the project modules of its configured
  dependencies and the binary dependencies, as Gradle's build of it does. The binary dependencies
  are the set's input. A module whose sources could not be read is not in the set, and reports why.
- The call orders the modules by their imports and compiles them group by group, in memory, each
  against what the groups before it compiled to.
- The server's planner decides each module's turn as an editor's compile does. A module that lacks
  a declared dependency is skipped. One whose sources and dependencies match an earlier compile
  reuses that compile's module, unless the build asks to rebuild. Every other module compiles.
- As each module's group finishes, the planner records its outcome, so that the next compile can
  reuse it, and turns it into the build's answer for the module. When the client cancels
  the build, the planner cancels the call. When a module's files changed on disk while it compiled,
  the planner ends the call as it hears of the module, and the build compiles again, at most three
  times.
- `XdkLibraries.support`, the embedding of the bundled libraries, makes the call. It also compiles
  the editors' analyses, so a build and an analysis take turns over the one repository of the
  bundled libraries.

## Clients without an editor

A client without an editor, such as a coding agent or a CI script, can ask the server for every
error and warning in a folder. It can also tell when no more are coming. The server needs Java 25:

```bash
java -jar lsp-server-<version>-all.jar
```

A small project, such as two modules of about 2,000 lines each, works with a 256 MB heap:
`java -Xmx256m -jar lsp-server-<version>-all.jar`. The configuration reference says what needs more.

The jar comes from the `fatJar` task (see [Building and testing](#building-and-testing)). Each
[release](https://github.com/xtclang/xvm/releases) after 0.5.0 also has it as
`lsp-server-<version>-all.jar`, with its `.sha256`, as does master's
[language server snapshot release](https://github.com/xtclang/xvm/releases/tag/lsp-server-snapshots).
Both also have it as `lsp-server-all.jar`, at a URL that stays the same from one version to the next:
<https://github.com/xtclang/xvm/releases/latest/download/lsp-server-all.jar> is the latest release's, and
<https://github.com/xtclang/xvm/releases/download/lsp-server-snapshots/lsp-server-all.jar> is master's.
Stderr carries the startup banner and warnings. Stdout carries only the protocol.

1. **Initialize.** Send `initialize` with the folder in `workspaceFolders`. Set
   `capabilities.textDocument.diagnostic` to `{}` to declare pull diagnostics. Then send
   `initialized`. The result's `serverInfo.version` is `<version>+<commit>`, where the commit, when
   known, is the one the bundled XDK was built from.
2. **Pull every diagnostic.** Send `workspace/diagnostic` with
   `{"identifier": "xtc", "previousResultIds": []}`. The server compiles the source graph and
   answers with a full report for every document, open or closed. A pull writes nothing.
3. **Wait for quiet.** `xtc/busy` answers `{"requests": n, "compilerJobs": m}`. Both 0 means the
   server has nothing in hand. `xtc/languageServiceStatus` gives the detail.
4. **Report file changes.** The server has no file watcher of its own. After a file changes on disk,
   send `workspace/didChangeWatchedFiles` with its URI and type. Without it, a pull still rereads
   known files, but may miss new and deleted ones.
5. **Build, if you want the modules.** `xtc/build` with `{"folder": "<folder URI>"}` compiles the
   folder's modules and their dependencies in memory. It answers with each module's outcome and the
   diagnostics by document. With `"write": true` it also writes the modules to
   `<folder>/build/xtc/embedded/`, and names each one's file.

Pulls need the compiler adapter and the declared capability. A pull that sends earlier result IDs
waits until the diagnostics change, or until a timeout (30 seconds by default) passes. To connect
the server to an editor such as Neovim or Emacs, see [editor setup](editor-setup.md).

### Coding agents over MCP

`--mcp` serves the language server to coding agents, such as Claude Code, Codex or GitHub Copilot, over
the [Model Context Protocol](https://modelcontextprotocol.io). The folders are the workspace, or the
working directory when none is given. Add it to Claude Code or Codex from the project's folder:

```bash
claude mcp add ecstasy -- java -jar /path/to/lsp-server-<version>-all.jar --mcp
codex mcp add ecstasy -- java -jar /path/to/lsp-server-<version>-all.jar --mcp
```

The first ten tools only read, and so do `xtc_docs`, `xtc_check_snippet` and `xtc_disassemble`.
`xtc_rename`, `xtc_fix` and `xtc_format` write the workspace's files, and answer with a diff of what they
wrote, and `xtc_new_project` writes a new folder. The others build and run the workspace's own code. Each
tool's annotations say what it may do, so that an agent can ask first:

| Tool | What it answers |
|---|---|
| `xtc_status` | The server's version and state, the workspace's folders and its source modules |
| `xtc_diagnostics` | The problems of the files as they are on disk, by file, and how many files were compiled |
| `xtc_search` | The declarations of the workspace and its libraries, the XDK's among them, by name |
| `xtc_describe` | One declaration, by the name that `xtc_search` gives: its signature, its comment and its source |
| `xtc_references` | The uses in the workspace of one of its declarations, or of a library's |
| `xtc_outline` | What a file, a folder or a module declares, with the types that each takes and gives |
| `xtc_hierarchy` | A type's supertypes or subtypes, or a method's callers or callees, as a tree; of a library's, its subtypes or callers in the workspace |
| `xtc_implementations` | What implements an interface or a method, or extends a class, in the workspace, also of a library's |
| `xtc_members` | A type's members, the inherited ones too, each with its signature and the type it comes from, as the compiler works them out |
| `xtc_inferred_types` | The types that the compiler infers for a file's declarations that name none, as `val` and `var`, and lambdas' return types |
| `xtc_rename` | Renames a declaration and its uses, and moves the file or folder named after it, as an editor's Rename does |
| `xtc_fix` | The quick fixes and refactorings at a place or a selection, or, given one's title, what applying it changed |
| `xtc_format` | Formats files or folders, each with its `.editorconfig` settings |
| `xtc_docs` | Notes on writing Ecstasy, the language's design and grammar, the `xtc` command line and the user guide, by topic or by the sections that mention a query; and the compiler's message for a diagnostic code, or what one of the language server's own codes means |
| `xtc_check_snippet` | The errors and warnings of a piece of Ecstasy that no file holds, a module or what goes in one, compiled apart from the workspace |
| `xtc_build` | Whether the modules compile, each by its outcome; it writes `.xtc` files only when asked |
| `xtc_test` | How many of the modules' xunit tests passed, and each failure with its message, place and the start of its stack |
| `xtc_run` | What a module printed and how it ended, with console input if given |
| `xtc_debug` | Where a module, or a test of it, stopped under the debugger, at a breakpoint, an exception or a step: its source lines, variables and stack |
| `xtc_evaluate` | The values of expressions, or of all variables, in a frame of a program that `xtc_debug` stopped |
| `xtc_new_project` | A new project in a new folder of the workspace, as the editors' New Project makes one: its files and modules |
| `xtc_disassemble` | The compiled code of a module's methods, as `xtc disass` prints it, from memory: a workspace module's sources as they are now, or a library's |

The tools come in groups, as an agent's host may put each tool's definition in the model's context, used
or not: the four after `xtc_outline` are the group `explore`, which is on at first; `xtc_check_snippet`,
`xtc_new_project` and `xtc_disassemble` the group `project`, also on at first; and the debugger's two
tools, `xtc_debug` and `xtc_evaluate`, the group `debug`, which is off. `--tools` after `--mcp` names the
groups that are on, as in `claude mcp add ecstasy -- java -jar … --mcp --tools=explore,project,debug`,
and `--tools=none` turns all off.

Before a rename, the compiler checks it over every module of the workspace that can use the declaration.
A rename that would change what another name means is refused, and so is one that it can't check. The
three that edit write only files inside the folders, and nothing when one of them changed while the edit
was made. There is no undo: a write that fails part way says what it wrote.

Tests and programs run in a process of their own, with the server's rights: what they do is up to their
code. xunit keeps its working files for a test run under the folder's `build/xtc/embedded`. A cancelled
call ends what it started. A program that outlives the `wait` of `xtc_run` or `xtc_debug` runs on under an
ID, by which later calls go on with it. It is stopped when no call has asked about it for 10 minutes, and
when the server ends.

The agent makes other edits itself. Before each call the server looks at what changed on disk, so an
answer is for the files as they are. An answer names what it could not take into account: modules that
do not compile, files in no module, module files that share a name, and what a limit cut. Places are
`path:line:column`, counted from 1.

One stream speaks both protocol eras: 2026-07-28, whose requests each name it, and the 2025-11-25
handshake, `initialize`. Stdout carries only MCP. Stderr has the startup banner, warnings and errors, and
the server log, whose path `xtc_status` gives, has everything. Keep the input open until the last answer: a
call that still runs 10 s after its end is cancelled, with an error. The server then exits with 0, or with 2
for an argument that is not a folder or a tool group, for input or output that fails, and, over HTTP, for a
port or a token that can't be used.

#### Over HTTP

With `--http=<port>` the server listens on `http://127.0.0.1:<port>/mcp` until it is stopped, so that
several agents can share it, its folders and the programs that they start; `0` takes any free port. Start
the server in one terminal, and add it to Claude Code or Codex in another:

```bash
export XTC_MCP_TOKEN=$(openssl rand -hex 32)   # the same value in both terminals
java -jar /path/to/lsp-server-<version>-all.jar --mcp --http=7420 /path/to/project

claude mcp add --transport http ecstasy http://127.0.0.1:7420/mcp --header 'Authorization: Bearer ${XTC_MCP_TOKEN}'
codex mcp add ecstasy --url http://127.0.0.1:7420/mcp --bearer-token-env-var XTC_MCP_TOKEN
```

Both read the token from the variable each time they start, and keep only its name in their settings. For
Claude Code the single quotes see to that. It adds the server to the project in whose folder it is run, and
Codex to every project.

- **The token.** The tools write files and run programs, so each request needs the header
  `Authorization: Bearer <token>`. The token is that of `XTC_MCP_TOKEN` in the server's environment, or
  else one that the server makes up and prints on stderr with its address.
- **Who is refused.** Requests that name another host, or that come from another host's web page. The answer
  and the server log say why a request is refused.
- **Both protocol eras**, as over stdio, with nothing to set: a request that names the 2026-07-28 revision is
  served as that has it, and a client that starts with `initialize` agrees on 2025-11-25 or 2025-06-18.
- **Cancelling.** An answer that takes over a second, or reports progress, is an event stream, and a client that
  closes it cancels the call, as an earlier revision's `notifications/cancelled` does. The server notices within a
  few seconds, but it can miss a client that leaves just before the answer. `xtc_status` lists the programs that
  still run, with the IDs to stop them by.

##### Several agents on one server

Share a server between agents that work on the same files at the same time, such as Codex and Claude Code side by
side in one project. The workspace is then compiled in one process instead of one for each agent, each agent's answers
take in what the others changed, and their renames and fixes don't collide. Agents that work on different things are
better off with a git worktree each, and a server each: over stdio, or over HTTP at another port. In one folder, an
agent's half-made change is an error in every other agent's build.

- **Reading.** Calls run side by side. One that another agent's edit overtakes starts again by itself, for the files
  as they are then.
- **Editing.** `xtc_rename`, `xtc_fix` and `xtc_format` run one at a time, each on the files as the last one left
  them. When two agents rename the same method, the second is told that no declaration has that name any more. The
  server can't do this for what agents edit with their own tools: two that write one file can overwrite each other.
- **Programs.** At most four run at once for all agents together, test runs among them, and a fifth is refused.
  `xtc_status` lists the programs, so that an agent can stop one that another left running. Test runs may
  overlap, also of one module.
- **Answers and cancels** go to the agent whose they are, though every agent numbers its requests alike. An agent that
  leaves cancels only its own calls.
- **Connections.** The server takes 100 at once, more than a few agents need, and closes those beyond.
- **The log** says which agent called what: see [Following an agent](#following-an-agent).

Every number here, and every other limit of the tools, is in the configuration reference, under
[Coding agents: every limit](../doc/configuration.md#coding-agents-every-limit).

## Command line

Without arguments, the jar starts the language server. `--help`, `--version` and `--dap` do
something else and start no server. `--mcp` serves MCP, with a language server in the same process
(see [Coding agents over MCP](#coding-agents-over-mcp)).

```bash
# the language server over stdio; it takes --stdio, and warns of any other argument
java -jar lsp-server-<version>-all.jar

# usage
java -jar lsp-server-<version>-all.jar --help

# the server's version, the bundled XDK's commit, and the xtc/ protocol version
java -jar lsp-server-<version>-all.jar --version

# a Debug Adapter Protocol session over stdio, attach only
java -jar lsp-server-<version>-all.jar --dap [<folder>...]

# an MCP server over stdio or HTTP, whose tools read, edit, build and run the code in the folders
java -jar lsp-server-<version>-all.jar --mcp [--http=<port>] [--tools=<group>,...] [<folder>...]
```

`--version` prints, for example:

```text
Ecstasy Language Server 0.5.1-SNAPSHOT
xdkCommit 0123456789abcdef0123456789abcdef01234567
xtcProtocol 2
```

### Debugging over stdio

`--dap` lets any DAP client debug a program started with `--debug listen:<host>:<port>`. For example,
start the program with `xtc run --debug listen:127.0.0.1:5005,suspend src/main/x/App.x`. Then send
`initialize`, `attach` with `{"port": 5005}`, the breakpoints, and `configurationDone`.

The adapter finds the program's sources under the folders given, or the working directory. It only
attaches: a `launch` needs the editor's workspace and is refused. On `disconnect` the program runs on
and the adapter exits.

### Formatting files

```bash
# list the files that formatting would change; exit code 1 if there are any
java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter --check src/main/x

# rewrite them in place, and list them
java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter --write src/main/x

# print one file's formatted text
java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter src/main/x/App.x
```

The formatter works as the server does for an editor that sets nothing itself. It uses the compiler
adapter's formatter and each file's `.editorconfig` (see [Formatting](#formatting)). A folder stands
for the `.x` files under it. Exit code 1 only means that files would change; 2 means the run failed,
and the first line on stderr says why. It writes no log file.

## Building and testing

The `lang` build is off by default. From the repository root, every `:lang:*` task needs both
`-PincludeBuildLang=true -PincludeBuildAttachLang=true`. The
[lang README](../README.md#enabling-the-lang-build) shows other ways to turn it on.

```bash
# build and check the server
./gradlew :lang:lsp-server:build -PincludeBuildLang=true -PincludeBuildAttachLang=true

# the self-contained jar: lang/lsp-server/build/libs/lsp-server-<version>-all.jar
./gradlew :lang:lsp-server:fatJar -PincludeBuildLang=true -PincludeBuildAttachLang=true

# the default tests
./gradlew :lang:lsp-server:test -PincludeBuildLang=true -PincludeBuildAttachLang=true

# every test and every case
./gradlew :lang:lsp-server:test -PlspTests=all -PincludeBuildLang=true -PincludeBuildAttachLang=true

# the packaged jar over stdio, as a client starts it
./gradlew :lang:lsp-server:compilerStdioTest -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

`-Plsp.adapter=treesitter` or `mock` builds a jar with another default backend. The IntelliJ plugin
ships the same jar as `bin/xtc-lsp-server.jar`, the VS Code extension as `server/lsp-server.jar`.

### Tests

- **Tiers.** By default `test` leaves out tests tagged `slow` (they start processes) and `heavy`
  (long repetition workloads). It also runs only the first case of each parameterized test.
  `-PlspTests=all` runs everything. Any other value is a JUnit tag expression, such as `slow`.
- **MCP.** `:lang:lsp-server:mcpTest` runs only the MCP server's tests; `-PlspMcpTests=false` leaves them out of `test`.
  A pull request runs them only when it changes the MCP server.
- **Tree-sitter.** The Tree-sitter adapter's own tests run only with `-PlspTreeSitterTests=true`.
- **Parallelism.** Tests run in several JVMs: half the cores, at most eight. Use `-PlspTestForks=1`
  on a machine short of memory.
- **Logging.** `-Plog=DEBUG` or `-Plog=TRACE` raises the tests' log level.
- **Fresh runs.** Add `--rerun-tasks --no-build-cache`. Read the results from the JUnit XML under
  `build/test-results/test` and `build/test-results/compilerStdioTest`.

`build.gradle.kts` also defines focused tasks, such as `graphQueryTest` and `dependencyHostTest`.

CI runs the default tier and `compilerStdioTest` for changes that touch lang. The nightly build runs
every tier. To run the rest before merging, dispatch **Verify Commit** with **include-lang** and
**lsp-heavy-tests** or **tree-sitter-tests**.

### Tree-sitter native library

The Tree-sitter adapter needs `libtree-sitter-xtc`, a native library. The build compiles it for five
platforms with Zig, which it downloads, and caches it under `~/.gradle/caches/tree-sitter-xtc/`. The
jar bundles all five. To build them alone, run `./gradlew :lang:tree-sitter:buildAllNativeLibrariesOnDemand`.
See the [Tree-sitter README](../tree-sitter/README.md).

## Architecture

The server is Kotlin on LSP4J. Its sources are under `src/main/kotlin/org/xvm/lsp/`.

- **Launcher** (`XtcLanguageServerLauncher.kt`): reads the command line, picks the adapter, and
  connects the server to stdio. It exits when stdin closes.
- **Server** (`XtcLanguageServer`): the LSP entry point. It negotiates capabilities with the client
  and answers the `xtc/` requests.
- **Text document service** (`XtcTextDocumentService`): document sync and the per-document features,
  such as hover, completion and formatting.
- **Workspace service** (`XtcWorkspaceService`): workspace diagnostics and symbols, configuration,
  watched files, file renames and library document content.
- **Adapters** (`adapter/`): the `Adapter` interface and its backends. `XdkAdapter` drives the
  compiler on one serialized worker thread. `TreeSitterAdapter` and `MockAdapter` are the others.
- **Embedded runs** (`EmbeddedRuns`, `XdkBuild`): `xtc/build` and `xtc/run`. Builds go through the
  compiler queue; runs go to a worker.
- **Run worker** (`run/RunWorkerProcess`, `run/RunWorker`): the execution worker JVMs and their
  line-based JSON protocol.
- **Debug adapter** (`DebugSessions`): DAP sessions over the LSP connection. Each session is the
  [`dap-server`](../dap-server/) project's `XtcDebugServer`, launching through the embedded runs.
- **MCP server** (`mcp/`): what `--mcp` serves. `McpServer` speaks the protocol, `McpHttp` serves it
  over HTTP, and `StdioMcpServer` is the mode. `McpWorkspace` holds the language server in the same process and tells it what changed on
  disk before each call (`FileSnapshot`). Each tool is a `*Tool.kt` file over the language server's own
  requests; `WorkspaceTools.kt` lists them.

The [compiler guide](../../javatools/lsp-compiler.md) explains the compiler APIs the adapter uses.

## Logging

Each server process logs to its own session directory:

```bash
~/.xtc/logs/lsp/server-<pid>-<start>/server.log
```

Warnings and errors also go to stderr. IntelliJ shows stderr in LSP4IJ's **Language Servers** tool
window, and VS Code in the server's output channel. The server prunes old sessions at startup.

To raise the level, choose it in the editor: its `xtc.server.logLevel` setting, which a running server
takes at once, or **Ctrl+Alt+X, then V** for the next level and **Ctrl+Alt+X, then Shift+V** to
choose one. Starting the server with `-Dxtc.logLevel=DEBUG` or `XTC_LOG_LEVEL=DEBUG` keeps it at that
level whatever the editor's setting says. Gradle takes `-Plog=DEBUG` for `runIde` and the tests. To
follow the newest logs:

```bash
tail -f ~/.xtc/logs/lsp/server-*/server.log
```

The configuration reference lists every logging knob: directory, retention, stderr level and trace.

### Compiler queue and API timing

Each server also writes an execution trace, `lsp-trace-<pid>-<start>.jsonl`, in its session
directory. It holds one JSON object per line and never contains source text. Every event records its
sequence, time, process and thread, span and parent IDs, kind, operation and URI. It is on at `INFO`
by default.

- **Requests** (`lsp-request`, `lsp-query`, and `mcp-request` for a coding agent's): a `start` and an `end`
  event with the outcome. A request with no `end` was never answered.
- **Compiler queue:** the queued, debouncing and running jobs, by label, such as
  `#91 compile file:///workspace/Startup.x`. `waitMs` includes the debounce, `runMs` the work, and
  `elapsedMs` the whole job.
- **Compiler calls** (`javatools`): the time of each call into the compiler, such as compilation,
  parsing, dependency reads and writes, and type queries.
- **Discovery** (`discovery`): each scan for modules, with its header parse count and time.

At `DEBUG`, the trace also records each query's phases and what each diagnostic pull answered.

### Following an agent

With `--mcp`, `server.log` has a line for each tool call of an agent, once it ends:

```
MCP request: "tools/call xtc_rename" client="claude-code 2.1.358" id=7 outcome=completed in 912ms
```

The outcome is `completed`, `tool-error` for an answer that tells the agent what to correct, `refused`,
`failed`, `cancelled`, or `unanswered` when the agent had left. Over HTTP, a client of an earlier protocol revision
names itself only once, so its lines have `client="session <id>"`, and a line `a legacy client, …, starts with …` says
whose session that is. At `DEBUG`, the log also has the other requests, and what each asks for, which can
include source text and a program's input.

```bash
tail -f ~/.xtc/logs/lsp/server-*/server.log | grep 'MCP request'
```

### Following a run

Embedded builds, runs and workers log the same `key=value` fields to `server.log`. Follow one run
from its build to its worker by its run ID, build ID and worker process ID:

```bash
grep -E 'run=<run id>|build=<build id> |worker=<worker pid> ' ~/.xtc/logs/lsp/server-*/server.log
```

The lines to look for start with `embedded build:`, `run starting:`, `run assigned:` and
`run exited:`.

## Formatting

The server offers document, range and on-type formatting. On-type formatting re-indents the line
after Enter, `}` and `)`, and in the compiler adapter after `;` too.

- **Compiler adapter:** formats from the compiler's lexer. It indents by nesting and continuation,
  and wraps long lines at expression and list token boundaries. It never splits a literal. It
  refuses text the lexer rejects, and drops any result that would change a token.
- **Tree-sitter adapter:** indents from the syntax tree.

Settings come from these places, the first that sets a value winning:

1. The file's `.editorconfig` files, from its folder up to one with `root = true`, while the editor's EditorConfig
   switch (`editorConfig`, on by default) is on.
2. The editor's settings: IntelliJ's **Code Style > Ecstasy** page, or VS Code's `xtc.formatting`.
3. LSP's own formatting options, `tabSize` and `insertSpaces`.
4. Ecstasy's defaults: 4-space indent, 8-space continuation indent, spaces, 120 columns.

The configuration reference lists the `.editorconfig` properties and editor settings the server
reads. The [user guide](../doc/user-guide/editing-and-navigation.md#formatting-settings) covers them
from the editor's side.

## Known issues

These come from LSP4IJ and the IntelliJ Platform, not from the server.

- **Extra server processes:** LSP4IJ may start several servers at once for several `.x` files; the
  extras exit at once ([lsp4ij#888](https://github.com/redhat-developer/lsp4ij/issues/888)).
- **"Show Logs" in error popups:** LSP4IJ's link opens `idea.log`, not the server log, and may not
  respond. Use the **Language Servers** tool window or tail `server.log` instead.
- **Ultimate plugin warnings:** `intellijIdea()` downloads IntelliJ Ultimate, whose bundled
  plugins fail to load in the sandbox. The build disables them (`configureDisabledPlugins`).
- **EDT warnings:** IntelliJ reports plugin work on the event dispatch thread. Look in `idea.log` for
  `SlowOperations` and move that work to a background thread.
- **CDS warning in plugin tests:** harmless; the test tasks pass `-Xlog:cds=off` to hide it.

## Further documentation

- [User guide](../doc/user-guide/README.md): the features from the editor's side.
- [Configuration reference](../doc/configuration.md): every setting, property, variable and path.
- [Manual test plan](../doc/manual-test-plan.md): every feature by example, per adapter.
- [Editor setup](editor-setup.md): the server in Neovim, Emacs and other editors.
- [IntelliJ plugin](../intellij-plugin/README.md) and [VS Code extension](../vscode-extension/README.md).
- [Tree-sitter](../tree-sitter/README.md) and its [functionality](../tree-sitter/doc/functionality.md).
- [Compiler support for the language server](../../javatools/lsp-compiler.md).
- [Language tooling overview](../README.md).
