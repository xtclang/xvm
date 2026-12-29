# Configuration Reference

The settings, properties, environment variables and files of the language tooling under `lang/`: the language
server, the debug adapter, the two editors, the build and the tests. The
[language server README](../lsp-server/README.md) describes what the server does; this page lists what changes it.

## How a setting reaches the server

A setting takes the first of these channels that fits it.

| Channel | Read | For |
|---------|------|-----|
| JVM options | When the JVM starts | The heap, the collector and other JVM options |
| System properties (`-D`) and environment variables | When the server starts, before `initialize` | The process: adapter, logs and traces, semantic tokens, caches, test seams |
| `initializationOptions` | At `initialize`; fixed for the connection | The connection: document synchronization, source roots, the server's library and XDK options |
| `workspace/configuration` | After `initialize`, and again on `workspace/didChangeConfiguration` | Settings that apply without a restart: the compiler's source graph and libraries, formatting, code lenses |

The editors build a server's command line from JVM options and process settings only. A setting the server reads
from `initializationOptions` or `workspace/configuration` is never also a `-D` option, except source roots, whose three
channels are merged, and the log level, which `xtc.logLevel` and `XTC_LOG_LEVEL` keep for the server's life
([The log level](#the-log-level)). Otherwise a system property wins over the environment variable of the same setting.

`lang/protocol/src/main/resources/org/xvm/lsp/protocol/server-launch.json` defines what both editors and the server
share about a launch: the adaptive memory policy's options, the JVM options the editors accept, and the log
retention defaults and ranges.

## The language server

### Command line

```bash
java [JVM options] -jar lsp-server.jar            # LSP over stdin and stdout; also takes --stdio
java -jar lsp-server.jar --dap [<folder>...]     # a DAP session over stdio, attach only
java -jar lsp-server.jar --mcp [--http=<port>] [--tools=<group>,...] [<folder>...]  # MCP, for coding agents; always with the compiler
java -jar lsp-server.jar --version               # the versions; --help prints the usage
```

`--mcp --tools=<group>,...` names the groups of tools that are on, of `explore`, `project` and `debug`; `--tools=none`
turns all off, and without it `explore` and `project` are on. The language server ignores any other argument with a
warning; the MCP mode exits with 2 for one.
Stdout carries only the protocol; stderr has the banner and warnings.

The editors add these:

| Editor | Adds | Working directory |
|--------|------|-------------------|
| VS Code | `--enable-native-access=ALL-UNNAMED -Dapple.awt.UIElement=true -Djava.awt.headless=true`; `-agentlib:jdwp=...,address=5005` while the extension itself is debugged | The extension's directory |
| IntelliJ | `-Dapple.awt.UIElement=true -Djava.awt.headless=true`; LSP4IJ's debug options when its debug port is set | The project's base directory |

### Memory

The server's heap need grows with the project.

- A small project, such as two modules of about 2,000 lines each, works with `-Xmx256m`. 96 MB was the smallest heap
  that passed; at 64 MB it ran out of memory.
- Compiling an opened XDK source with its whole library (`compileLibraries`) needs a maximum heap of 1 GB less
  64 MB. With less, each XDK source compiles alone, with one warning in the log.
- Replacing bundled libraries with the workspace's own `ecstasy.xtclang.org` (`replaceLibraries`) needs the same.

Without options, the JVM's maximum heap is a quarter of the machine's memory. The *adaptive* policy uses ZGC, starts
small, stays near a 1 GB soft target, gives back memory unused for a minute, and uses at most three quarters of the
machine's memory. These are its options, which a client without an editor can pass too:

```bash
java -XX:+UseZGC -Xms64m -XX:SoftMaxHeapSize=1G -XX:MaxRAMPercentage=75 -XX:ZUncommitDelay=60 -jar lsp-server.jar
```

The editors' JVM option settings accept only these, one per item, and refuse anything else, `-D` options included:
`-Xms`, `-Xmx`, `-Xss`, `-XX:MaxMetaspaceSize=` and `-XX:ReservedCodeCacheSize=` with a size in K, M or G;
`-XX:ActiveProcessorCount=` from 1 to 1024; and `-XX:+UseG1GC`, `UseSerialGC`, `UseParallelGC` or `UseZGC`. A
collector or an `-Xmx` among them overrides the memory policy and the maximum heap.

### System properties and environment variables

| Property | Variable | Default | What it does |
|----------|----------|---------|--------------|
| `xtc.lsp.adapter` | | The jar's `lsp.adapter`, `compiler` | The backend: `compiler` (also `xtc`, `full`), `treesitter` (also `tree-sitter`) or `mock`. Another value fails the start. Tree-sitter falls back to mock, with a warning, when its native library does not load. |
| `xtc.lsp.semanticTokens` | `XTC_LSP_SEMANTIC_TOKENS` | The jar's `lsp.semanticTokens`, `true` | Whether the server offers semantic tokens. |
| `xtc.lsp.workspacePullSeconds` | | `30` | How long a `workspace/diagnostic` pull with `previousResultIds` waits, at most, for the diagnostics to change. |
| `xtc.sourceRoots` | `XTC_SOURCE_ROOTS` | none | Extra source roots, split on the platform's path separator. The property, the variable and `xtcSourceRoots` are merged. For clients that cannot send that option, IntelliJ among them. |
| | `XTC_MCP_TOKEN` | A random one, which the server prints | The token that requests to the MCP server over HTTP (`--mcp --http=<port>`) must carry: visible ASCII characters, without a space. |
| `xtc.logLevel` | `XTC_LOG_LEVEL` | `INFO` | The level of the server's and the debug adapter's loggers (`org.xvm.lsp`, `org.xvm.debug`) in `server.log`. Other loggers stay at `WARN`, LSP4J's at `ERROR`. |
| `xtc.logs.directory` | `XTC_LSP_LOG_DIR` | `~/.xtc/logs/lsp` | The log root. |
| `xtc.logs.historyDays` | | `7` | Days of rolled logs kept, 1 to 90; also the age at which closed sessions are pruned. |
| `xtc.logs.maxFileMb` | | `10` | The size at which `server.log` and the trace roll, 1 to 100. |
| `xtc.logs.totalSizeMb` | | `50` | The cap on each stream's rolled files, from `maxFileMb` to 1000. |
| `xtc.logs.retainedSessions` | | `5` | Closed sessions kept, 1 to 20. |
| | `XTC_MCP_TOKEN` | A random one, which the server prints | The token that requests to the MCP server over HTTP (`--mcp --http`) must carry. |
| `xtc.logs.stderrLevel` | `XTC_LSP_STDERR_LEVEL` | `WARN` | The lowest level logged to stderr. The banner, which names `server.log`, is always there. |
| `xtc.trace.directory` | `XTC_LSP_TRACE_DIR` | The session directory | Where the execution trace is written. |
| `xtc.trace.level` | `XTC_LSP_TRACE_LEVEL` | `INFO` | The trace's level. `OFF` turns it off; `DEBUG` adds each query's phases and answers. |
| `xtc.trace.totalSizeMb` | | `xtc.logs.totalSizeMb` | The cap on the trace's rolled files. |
| `xtc.cache.directory` | `XTC_CACHE_DIR` | `~/.xtc/cache` | The root of javatools' module index cache. An absolute path moves it; `off` turns it off; any other value turns it off with a warning (nothing expands `~`). Read once per JVM. Run workers and test runs get the variable, not the property. |
| `xtc.lsp.test.holdReferences` | `XTC_LSP_TEST_HOLD_REFERENCES` | unset | Test seam: reference searches in the file of that name wait until canceled. The IntelliJ playbook's X145 sets the property, VS Code's the variable. |

A non-integer `xtc.logs.*` value counts as unset. A value out of range fails the start, with the reason on stderr;
both editors check the ranges before they start the server.

Both editors start the server with their own environment, so the variables above reach it from there. IntelliJ also
passes on those of `xtc.logLevel`, `xtc.lsp.semanticTokens`, `xtc.trace.*`, `xtc.logs.directory`,
`xtc.logs.stderrLevel` and `xtc.lsp.test.holdReferences` that are set in its own JVM; `runIde` sets the first from
`-Plog`, when it is given, and the second from `-Pxtc.intellij.semanticTokens`.

#### The log level

The level of the server's own loggers, `org.xvm.lsp` and the debug adapter's `org.xvm.debug`, is one of `ERROR`,
`WARN`, `INFO`, `DEBUG` and `TRACE`, from the fewest lines in `server.log` to the most. It is `INFO` at the start, or
what `xtc.logLevel`, else `XTC_LOG_LEVEL`, sets. Once the handshake completes, the server asks the editor for its
`xtc.server.logLevel` ([`workspace/configuration` sections](#workspaceconfiguration-sections)), and again at each
`workspace/didChangeConfiguration`, and sets its loggers to it at once, saying so in `server.log`.

- `xtc.logLevel` or `XTC_LOG_LEVEL` wins: while either is set, the server keeps its level for its whole life, never
  asks for the editor's, and says so in `server.log`. The editors' commands still save the setting, and say that the
  override keeps the servers at its level.
- What the server logs before the editor's level arrives, as `initialize`, is at the start's level.
- The trace (`xtc.trace.level`), stderr (`xtc.logs.stderrLevel`) and the other loggers keep their own levels.
- `xtc/languageServiceStatus` reports it as `logLevel`: the `level`, and the `override` that keeps it, if any.

Each editor has the setting, a command that moves it from the level it is at to the next, which logs more, and from
`TRACE` to `ERROR` again, so that from the default, `INFO`, the presses give `DEBUG`, `TRACE`, `ERROR`, `WARN` and
`INFO`, with <kbd>Ctrl+Alt+X</kbd>, then <kbd>V</kbd>, and one that chooses it from a list, with <kbd>Ctrl+Alt+X</kbd>,
then <kbd>Shift+V</kbd>; on macOS, <kbd>Control+Option+X</kbd>, then the key. After each, a notification names the
level in effect for a few seconds, in place of the one before. `OFF` is not one of the levels, as it would also silence
the warnings and errors that the editors' consoles show; `-Dxtc.logLevel=OFF` still turns the loggers off.

### Initialization options

| Field | Type, default | Sent by | What it does |
|-------|---------------|---------|--------------|
| `xtcDocumentSync.incremental` | boolean, `false` | Both editors | Incremental rather than full document synchronization. |
| `xtcDocumentSync.formatOnSave` | boolean, `false` | Both editors | The server formats on save, through `willSaveWaitUntil`, for a client that declares it. |
| `xtcServer.compileLibraries` | boolean, `true` | Both editors | Compile an opened XDK source with its whole library, so that navigation works for every name in it. Needs the heap of [Memory](#memory). |
| `xtcServer.replaceLibraries` | boolean, `true` | Both editors | A workspace module named as a bundled library, such as `json.xtclang.org`, replaces it. See [Replaced libraries](#replaced-libraries). |
| `xtcServer.folderXdk` | path, none | Both editors | The XDK that workspace folders without a Gradle build compile with. See [A folder's XDK](#a-folders-xdk). |
| `xtcSourceRoots` | string array, `[]` | VS Code | Extra source roots, merged with `xtc.sourceRoots`. Missing paths are logged and skipped. |
| `xtcAddConsumers` | string, absent | Both editors | How the user adds consumer folders, which the server names when a rename or safe delete affects modules outside the workspace. |
| `xtcCompiler` | object, absent | Both editors | A first compiler configuration, in the shape of the `xtc.compiler` section, used before the server asks for that section. IntelliJ sends only `exclude` and `excludedFolders`, so that the first walk leaves them out. |
| `trace` (LSP's own) | `off`, `messages` or `verbose` | Both editors | The protocol trace; `$/setTrace` changes it later. |

A value of the wrong type in `xtcDocumentSync`, `xtcServer` or `xtcCompiler` fails `initialize` with `InvalidParams`,
naming the field.

#### Replaced libraries

With `replaceLibraries` on, the server analyzes such a module from the workspace's sources, every module that imports
it compiles against them, and Go to Definition opens them. The XVM repository's `lib_*` folders replace every
library. `mack.xtclang.org` and `_native.xtclang.org` are never replaced.

- A replacement reaches only the modules of the workspace folder that holds it.
- Modules built against a replaced library have no embedded builds or runs, since those run the bundled XDK. The
  editors build, run and debug those folders with Gradle, whatever the build mode, and say why.
- The server sends `xtc/replacedLibraries` with the libraries, the folders and the reasons, and lists them in
  `xtc/languageServiceStatus` as `replacedLibraries`, `replacedFolders` and `gradleFolders`.

With the option off, or a maximum heap under 1 GB less 64 MB in a workspace with `ecstasy.xtclang.org`'s sources,
every library stays bundled.

#### A folder's XDK

`folderXdk` names an installed XDK, a directory with `lib/ecstasy.xtc` and `javatools/javatools.jar`, such as
`/opt/xdk`. A folder with a Gradle build has that build's XDK instead. The server reads the XDK in the background and
compares it with the bundled one as it compares a Gradle build's.

- Where it is another XDK, the server says which folders build with it, once the handshake completes and again for
  each new folder, as in *The folder app builds with XDK 0.5.0 (abc1234567, master), not the bundled XDK*. It still
  analyzes, builds and runs those folders with the bundled XDK.
- A path that names no XDK gets a warning that says why. The bundled XDK's path gets no message.
- `xtc/languageServiceStatus` reports it as `folderXdk`. Only the compiler adapter reads it.

### `workspace/configuration` sections

The server asks for these only when the client declares `workspace.configuration`.

| Section | Field | Type, default | What it does |
|---------|-------|---------------|--------------|
| `xtc.compiler` | `sourceModules` | null or array, `null` | The source graph: `null` discovers modules, `[]` none, an array lists `{name, uri, dependencies, resourceRoots}`. Relative URIs need exactly one workspace folder. |
| | `buildModels` | array, absent | The Gradle source sets of the imported model, used while `sourceModules` is `null`. Each carries the `xtcRun` and `xtcTest` JVM options and run arguments that embedded runs take, and whether each sets `jit`, which embedded runs only report. |
| | `libraries.modulePath` | null or path array, `null` | Binary libraries; `null` takes the build model's. |
| | `libraries.sourceAttachments` | array, `[]` | `[{module, roots}]`: read-only sources for binary modules. |
| | `exclude` | string array, `[]` | Globs of what discovery leaves out, relative to each workspace folder, as VS Code's `files.exclude` writes them: `**/generated`, `vendor/**`. See [What discovery leaves out](#what-discovery-leaves-out). |
| | `excludedFolders` | file URI array, `[]` | Folders that discovery leaves out, with all under them, such as IntelliJ's excluded roots. |
| `xtc.formatting` | `indentSize` | integer 1 to 32, `4` | The indent. |
| | `continuationIndentSize` | integer 1 to 32, `8` | The continuation indent. |
| | `insertSpaces` | boolean, `true` | Spaces or tabs. |
| | `maxLineWidth` | integer 1 to 1000, `120` | The width the compiler adapter wraps at. |
| | `editorConfig` | boolean, `true` | Whether formatting reads `.editorconfig` files. |
| | `wrapComments` | boolean, `false` | Refill the paragraphs of doc and block comments that run past `maxLineWidth`. |
| | `formatterTagsEnabled` | boolean, `false` | Leave the lines from a comment with the off tag to the next with the on tag as they are. |
| | `formatterOffTag`, `formatterOnTag` | strings, `@formatter:off`, `@formatter:on` | The tags. An empty tag matches nothing. |
| | `formatterTagsAcceptRegexp` | boolean, `false` | The tags are regular expressions. |
| `xtc.codeLens` | `references` | boolean, `true` | Reference-count lenses, asked per document. Without an answer in 10 seconds, the lenses are off. |
| `xtc.server.logLevel` | (the section itself) | string, `INFO` | The level of the server's own loggers, in any case ([The log level](#the-log-level)). Null or an empty object keeps the level; another value keeps it, with a warning. Not asked for while `xtc.logLevel` or `XTC_LOG_LEVEL` is set. |

On `workspace/didChangeConfiguration` the server asks for `xtc.server.logLevel` and `xtc.formatting` again and
refreshes inlay hints and lenses. It asks for `xtc.compiler` again unless the notification names only `formatting`,
`presentation`, `languageService` or `server`, which the editors send for a change of the log level. An invalid compiler configuration keeps the previous one and shows an error.

#### What discovery leaves out

While `sourceModules` is `null` and no Gradle model is imported, the server finds the modules by walking each
workspace folder for `.x` files. The walk, file events and opened documents leave out the same:

- **Its own rules:** hidden directories (any name that starts with `.`, as `.git`, `.gradle` and editors' and agents'
  state are), `build`, `out` and `node_modules`, symbolic links, and linked Git worktrees, whose `.git` file names a
  directory in a repository's `worktrees`. Submodules and nested repositories are walked.
- **The editor's exclusions,** which the editors add to the section: IntelliJ's excluded folders, those you mark
  **Excluded** and those a Gradle import excludes, as `excludedFolders`, and its ignored file and folder names as
  `**/name` globs; VS Code's `files.exclude` patterns whose value is `true`, as `exclude`.
- **The `exclude` setting,** `xtc.compiler.exclude` in VS Code.

A glob is matched against the path of a file or directory relative to each workspace folder that holds it, with
Java's `glob:` syntax, except that a `**` segment also matches no segment, as in VS Code: `**/generated` also leaves out
a top-level `generated`, and `vendor/**` leaves out `vendor` itself. A glob that does not compile is logged at `WARN`
and ignored; a field that is not an array of strings is an invalid configuration. A workspace folder is always walked,
even inside an excluded folder. A change of the exclusions walks the workspace again. The server runs no Git or other
command to find what is ignored.

### `.editorconfig`

For a file on disk, each format reads the file's `.editorconfig` files, from its folder up to one with
`root = true`, while `editorConfig` is on. What they set wins over `xtc.formatting` and the request's options.

| Property | Sets |
|----------|------|
| `indent_style`, `indent_size`, `tab_width` | Indentation |
| `ij_ecstasy_continuation_indent_size`, else `ij_continuation_indent_size`, else `continuation_indent_size` | The continuation indent |
| `max_line_length` | The margin; `off` wraps nothing |
| `trim_trailing_whitespace`, `insert_final_newline` | Whitespace at line and file ends |
| `ij_ecstasy_wrap_comments` | `wrapComments` |
| `ij_formatter_tags_enabled`, `ij_formatter_off_tag`, `ij_formatter_on_tag`, `ij_formatter_tags_accept_regexp` | The formatter tags |
| `end_of_line` | Answered by `xtc/endOfLine`, for the editor to apply |

`unset` keeps the editor's value. A value out of range is skipped with a warning. The `ij_` names are IntelliJ's, so
that one `.editorconfig` serves both editors.

### Defaults built into the jar

The build writes them into `lsp-version.properties`; [Build properties](#build-properties) says how to set them.

| Key | Default | Used for |
|-----|---------|----------|
| `lsp.adapter` | `compiler` | The backend without `-Dxtc.lsp.adapter` |
| `lsp.semanticTokens` | `true` | Semantic tokens without either override |
| `lsp.version` | The project version | The banner, the status and `serverInfo`, whose version adds `+<commit>` of the bundled XDK |
| `lsp.build.time` | The build's time, or `sourceDateEpoch` | The banner |

## Logs and traces

Each server writes to a session directory of its own, `<log root>/server-<pid>-<start>/`:

- `server.log`, rolled to `server.<date>.<n>.log`. The debug adapter logs here too, at the same level.
- `lsp-trace-<pid>-<start>.jsonl`, the execution trace, rolled the same way. It never holds source text.
- `server.lock`, held while the server runs.

At startup a server prunes closed sessions beyond `retainedSessions` or older than `historyDays`. A directory with
unknown files or links is kept. The editors' **Export Server Logs** commands save recent logs, traces and the status
as a ZIP file, at most 512 KB per file and 4 MB in all.

## Files and directories

What a user's servers and editors keep from one session to the next is under `~/.xtc`, in the same place on every
platform: the logs, the module index cache and the editors' CLI control. What lasts only while servers run is in the
temporary root, which each platform gives the user alone. Build output is in the workspace folder, and what an editor
keeps for itself is in that editor's own storage.

| What | Where | Kept |
|------|-------|------|
| Log sessions | `~/.xtc/logs/lsp/server-<pid>-<start>/` ([Logs and traces](#logs-and-traces)) | Pruned at a later start |
| Temporary root | `xtc-lsp-<user>/` under `$XDG_RUNTIME_DIR`, else under the cache, `$XDG_CACHE_HOME` or `~/.cache`, on Linux; under `java.io.tmpdir`, the user's own, on macOS and Windows | Shared by the user's servers |
| Library source copies | `<temporary root>/xtc-library-sources-<random>/`, the read-only XDK sources that navigation opens | Deleted when the server exits, or by the next server |
| Attached source snapshots | `<temporary root>/xtc-attached-sources-<random>/` | As the copies |
| Tree-sitter native libraries | `java.io.tmpdir` | Deleted when the server exits |
| Embedded build output | `<workspace folder>/build/xtc/embedded/`: `lib/`, `dependencies/`, `manifest.json`, `xunit/` | Rewritten by each build that asks for the files, as the editors' Build does, and `xunit/` by each test run, or `xunit-2/` and so on while another test run has it; other builds and the runs take the modules from memory |
| Module index cache | `~/.xtc/cache/dir-repository/` ([`xtc.cache.directory`](#system-properties-and-environment-variables)) | Rewritten when a folder's modules change |
| Gradle model | `<Gradle root>/.gradle/xtc/lsp-model.json` and `lsp-workspace.json`, written when an editor imports | Rewritten by each import |
| Editor control | `~/.xtc/editor-control/<id>.json`, one per editor session, for `xtc-lsp restart`; `XTC_EDITOR_CONTROL_DIR`, an absolute path, moves it for both editors and `xtc-lsp` | Removed with the session; one that an editor that exited left, by the next editor that starts |
| Downloaded Java | `<VS Code global storage>/jre` | Kept |

A home directory that several machines share holds the editor control of each. An editor that starts deletes a record
whose process it does not find, which on another machine may still be running, so give each machine its own
`XTC_EDITOR_CONTROL_DIR` there.

The temporary root is its owner's alone. A server that finds it unsafe, such as one another user made in a shared
`/tmp`, logs why and uses a root of its own. `lang/scripts/xtc-lsp`, in both plugins' `bin` directories, restarts a
server through its editor: `xtc-lsp list`, and `xtc-lsp restart` with `--project`, `--ide`, `--session` and
`--timeout`.

## Debugging and runs

The debug adapter (`lang/dap-server`) is a library of the language server: each debug session runs in the server's
process. Programs and tests run in worker JVMs.

### Launch and attach arguments

VS Code declares them in `package.json`; IntelliJ's run configurations send the same.

| Argument | Request | Default | What it does |
|----------|---------|---------|--------------|
| `module`, `moduleUri` | launch | | The module to run, by name or by source; `moduleUri` wins. |
| `method` | launch | Gradle's `xtcRun` method, else `run` | The method to invoke. |
| `args` | launch | Gradle's `xtcRun` arguments, else none | Program arguments, as an array or a comma-separated string. |
| `workingDirectory`, else `cwd` | launch | The build's workspace folder | The working directory. |
| `tests` | launch | absent | `[{selector, kind}]`: run tests instead; `kind` is `module`, `package`, `class` or `test`. |
| `stopOnEntry` | both | `false` | Stop at the program's first line. |
| `noDebug` | launch | `false` | Run without the debugger. |
| `evaluationRunsProgram` | launch | `false` | The program runs on while console code runs. |
| `evaluationTimeLimit` | both | 2000 ms | How long Debug Console or Evaluate Expression code may take, 100 to 60000 ms; IntelliJ allows up to 30000. |
| `lazyValueTimeLimit` | both | 1000 ms | How long a lazy value in the Variables view, such as a getter, may take, 100 to 30000 ms. |
| `buildMode` | launch | absent | `gradle` or `commandLine`: the editor runs the program with `--debug connect:`; absent, the server builds and runs it. |
| `port` | attach | VS Code: 5005 | The port of the program's `--debug` option. Required. |
| `host` | attach | `localhost` | Where the program listens. |
| `token` | attach | none | The token of the program's `--debug` option. |

### Fixed limits

No setting changes these, except the two time limits above.

| Limit | Value |
|-------|-------|
| Programs and test runs at once, each in its own worker | 4 |
| Worker startup; worker stop | 60 seconds; 10 seconds |
| An idle worker is kept for | 10 minutes |
| A worker serves no further run above | 512 MB of heap, or 200 threads, after a run |
| Stopping a run inside the worker | 5 seconds |
| Program output per event | 16,384 characters, sent after 20 ms |
| Connecting to an attached program | 10 seconds |

### Child processes

| Process | Command |
|---------|---------|
| Run worker | The server's `java`, `-Dfile.encoding=UTF-8 [JVM options] -cp <server class path> org.xvm.lsp.run.RunWorker`, in the server's working directory, or for tests in the run's, by default the workspace folder |

The JVM options are those of the module's Gradle `xtcRun` or `xtcTest`, from the imported model, or none. The
worker leaves out options it cannot run with, such as its own class path or main class, a Java debugger's agent,
options that print and exit, and argument files; the run's output names them. A relative path in an option resolves
against the worker's working directory, not the project's; the run's output names those too. What the worker's JVM
writes itself, as `-Xlog` does, goes to the run's output.

## Coding agents: every limit

The numbers built into the MCP server (`--mcp`), which the [user guide](user-guide/coding-agents.md) and the
[server's README](../lsp-server/README.md#coding-agents-over-mcp) explain in use. No setting changes them. Where an
argument of a tool does, for one call, the table names it. An answer that leaves something out says so. The names in the
last column are those in the code, under `lang/lsp-server/src/main/kotlin/org/xvm/lsp/mcp` unless another file is
named; change a value here when you change it there. The room that an answer keeps for one of its parts is not listed.

### Programs and tests

The [fixed limits](#fixed-limits) of runs and debugging above hold too.

| Limit | Value | What happens there | In the code |
|-------|-------|--------------------|-------------|
| Programs, test runs and debugged programs at once, of all agents together | 4 | The next one is refused, until one ends or is stopped. | `Limits.running` in `run/RunWorkerProcess.kt` |
| How long `xtc_run` and `xtc_debug` wait for a program | 30 seconds; `wait`, 0 to 3,600 | The call answers, and the program goes on under its ID. | `MAX_WAIT` for the most |
| How long `xtc_test` takes, builds and tests together | 600 seconds; `wait`, 1 to 3,600 | The tests are stopped, and those that ended are reported. | `MAX_WAIT` for the most |
| A program that no call asks about | 10 minutes | It is stopped, so that none outlives the agent's interest in it. | `IDLE_MINUTES` |
| How long a call waits for a program that it stops | 20 seconds | It answers without the end. The program's process is ended after 10 seconds. | `stopLimit` |
| Code that `xtc_evaluate` runs, for each expression | 30 seconds | The code is ended. An editor's console has 2 seconds, as a person waits there. | `EVALUATION_LIMIT` |

### How much an answer holds

An agent's host puts each answer in the model's context, and may cut or warn of a long one.

| Limit | Value | What happens there | In the code |
|-------|-------|--------------------|-------------|
| An answer | 20,000 characters | A list ends early. A diff leaves out files, which it names. `xtc_evaluate` reads no further expression, and names those left. | `TEXT_LIMIT` |
| Problems that `xtc_diagnostics` lists | 100; `limit`, 1 to 1,000 | The rest are counted. | `LIMITS` |
| Uses that `xtc_references` lists, and what `xtc_implementations` lists | 100; `limit`, 1 to 1,000 | The rest are counted. | `LISTED` |
| Declarations that `xtc_search` lists | 50; `limit`, 1 to 500 | The rest are counted. | `LIMITS` |
| Levels of the tree that `xtc_outline` shows | 3; `depth`, 1 to 10 | A declaration says how many members it has below. | `depth` |
| Levels of the tree that `xtc_hierarchy` shows | 1; `depth`, 1 to 5 | The tree ends there. | `depth` |
| Lines of that tree | 500 | It says how many it shows, and to follow a node. | `NODE_LIMIT` |
| Errors that `xtc_members` and `xtc_disassemble` show of a module that does not compile | 5 | The rest are counted; `xtc_diagnostics` has them all. | `ERROR_LINES` |
| Room of the sections that `xtc_docs` gives in full | 16,000 characters | Further ones are listed by place. A longer topic gives its contents, and the first section, when longer, is cut at a paragraph. | `SECTIONS_ROOM` |
| Overloads that `xtc_describe` describes | 10 | The rest are listed by place. | `DECLARATION_LIMIT` |
| Lines of a declaration's source | 20 | It says on which line the declaration ends. | `EXCERPT_LINES` |
| Problems of a failed build | 20 | The rest are counted; `xtc_diagnostics` has them all. | `PROBLEM_LINES` |
| A program's output | its first 2,000 and last 4,000 characters | A line says how many are left out between them. | `HEAD`, `TAIL` |
| What a debugged test run reports | 10,000 characters | The report ends early. | `TESTS_LIMIT` |
| Lines of a failed test's stack | 12 | The rest are left out. | `DETAIL_LINES` |
| Source lines around a stop of the debugger | 3 before and 3 after | | `AROUND` |
| Variables, stack frames and fibers at a stop | 40, 15 and 10 | The rest are counted, or shown as `…`. | `VARIABLES`, `FRAMES`, `FIBERS` |
| Fields or elements of a value that `xtc_evaluate` shows | 30 | The rest are counted. | `CHILDREN` |
| Lines that a diff removes and adds in one file | 1,000 | The diff shows one block of all the lines from the first change to the last, as a shorter one takes too long to find. | `MAX_CHANGED` |

Lines and names are cut, with a `…`, so that one of them can't fill the answer:

| Limit | Value | In the code |
|-------|-------|-------------|
| A source line beside a problem or a use | 160 characters | `SOURCE_LINE_LIMIT` |
| A compiler's message | 300 characters | `MESSAGE_LIMIT` |
| A line of a diff, and of the debugger's answers | 300 characters | `LINE_LIMIT`, `DEBUG_LINE_LIMIT` |
| A line of a failed test's report | 200 characters | `LINE_LIMIT` |
| An expression before its value | 100 characters | `NAME_LIMIT` |
| Modules that `xtc_status` lists | 100 | `MODULE_LIMIT` |
| Places of declarations that share a name | 50 | `PLACE_LIMIT` |
| Names close to one that no declaration has | 5 | `NEAR_MATCHES` |
| Tests named when none has the name asked for | 30 | `SELECTOR_LIMIT` |
| Modules that a search left out, as they don't compile | 20 | `UNASKED_LIMIT` |
| Files that are in no module | 10 | `UNOWNED_LIMIT` |
| Modules over which a rename was proved | 10 | `MODULES_NAMED` |
| Files that `xtc_format` could not format | 20 | `REFUSED_LISTED` |
| Further places that `xtc_docs` names | 20 | `ALSO_LIMIT` |
| Diagnostic codes that start as an unknown one does | 20 | `NEAR_CODES` |

### The server and its connections

| Limit | Value | What happens there | In the code |
|-------|-------|--------------------|-------------|
| Connections over HTTP at once | 100 | A further one is closed without an answer. | `HTTP_LIMITS` |
| How long a request over HTTP takes to arrive | 10 seconds | Its connection is closed. The time of the answer doesn't count. | `HTTP_LIMITS` |
| A request over HTTP | 8 MiB | It is refused with 413. | `BODY_LIMIT` |
| How often a client that waits is written to | every second | The server sees only then that a client left, and cancels its call. | `KEEP_ALIVE` |
| A token that the server makes up | 32 random bytes, as 64 hex digits | | `TOKEN_BYTES` |
| A call that a change of the files overtakes | 5 new tries | The agent is told to call again. | `OVERTAKEN_LIMIT` |
| Calls that still run when standard input ends | 10 seconds | They are cancelled, with an error, and have 10 more to stop. | `ANSWER_LIMIT`, `CANCEL_LIMIT` |
| A language server that still starts when the MCP server ends | 30 seconds | The process no longer waits for it. | `START_LIMIT` |
| How long a client may keep the lists of tools, resources and prompts, and a resource | 1 hour; none from an editor's server | It asks again. They are the same while the server runs, but an editor's settings can change its tools. | `CACHE_TTL` |
| Values that complete a resource's name | 100 | The rest are counted. It is the most that MCP allows. | `COMPLETION_LIMIT` |
| How long a tool waits until the editor has reloaded a file that a tool changed | 5 seconds | The file counts as unsaved in the editor, and no tool edits it. | `reloadLimit` |

## Editor settings

### VS Code

The settings of `contributes.configuration` in `lang/vscode-extension/package.json`. The machine-scoped ones are read
from the user settings only: `xtc.java.vmOptions` and every `xtc.server.*` setting.

| Setting | Default | Reaches the server as |
|---------|---------|-----------------------|
| `xtc.languageService.adapter` | `default` | `-Dxtc.lsp.adapter`, left out for `default` |
| `xtc.languageService.textSynchronization` | `full` | `xtcDocumentSync.incremental` |
| `xtc.languageService.saveFormatting` | `editor` | `xtcDocumentSync.formatOnSave`. VS Code's own `editor.formatOnSave` wins, so two formatters never run. |
| `xtc.sourceRoots` | `[]` | `xtcSourceRoots` |
| `xtc.compiler.sourceModules` | `null` | `xtcCompiler` and the `xtc.compiler` section |
| `xtc.compiler.libraries` | `{"modulePath": null, "sourceAttachments": []}` | `xtcCompiler` and the `xtc.compiler` section |
| `xtc.compiler.exclude` | `[]` | `exclude` in `xtcCompiler` and the `xtc.compiler` section, with VS Code's own `files.exclude` patterns that are `true`, of the window and of each folder |
| `xtc.formatting.*` | as the section | The `xtc.formatting` section: `indentSize`, `continuationIndentSize`, `insertSpaces`, `maxLineWidth`, `editorConfig`, `wrapComments` and the formatter tags |
| `xtc.codeLens.references` | `true` | The `xtc.codeLens` section |
| `xtc.inlayHints.enabled` | `true` | Not sent; the client skips the request |
| `xtc.build.mode` | `embedded` | Not sent; how Build, Run and Rebuild work: `embedded`, `auto` (Gradle when the folder has a Gradle build) or `gradle`. A folder that the server says builds with Gradle always does. |
| `xtc.trace.server` | `off` | `trace` and `$/setTrace` |
| `xtc.java.home` | `""` | The `java` that runs the server; empty finds one (`JAVA_HOME`, `PATH`, SDKMAN and others), else downloads one |
| `xtc.java.vmOptions` | `[]` | JVM options ([Memory](#memory)) |
| `xtc.server.memoryPolicy` | `default` | `default`: `-Xmx` of `xtc.server.maxHeap`, or none. `adaptive`: the adaptive options ([Memory](#memory)). |
| `xtc.server.maxHeap` | `""` | `-Xmx<value>` with the default policy; empty for the JVM's own |
| `xtc.server.compileLibraries` | `true` | `xtcServer.compileLibraries` |
| `xtc.server.replaceLibraries` | `true` | `xtcServer.replaceLibraries` |
| `xtc.server.folderXdk` | `""` | `xtcServer.folderXdk`, left out while empty |
| `xtc.server.logs` | `{"historyDays": 7, "maxFileMb": 10, "totalSizeMb": 50, "retainedSessions": 5}` | `-Dxtc.logs.<name>` |
| `xtc.agents.http` | `false` | `xtc/agentServer`; serves the tools over HTTP to agents in VS Code's terminals ([Coding agents](user-guide/coding-agents.md#an-agent-in-vs-codes-terminal)). User settings only |
| `xtc.agents.toolGroups` | `["explore", "project"]` | `xtc/agentServer`, while `xtc.agents.http` is on; the groups of tools, `explore`, `project` and `debug`, that coding agents in VS Code get beside those that are always on ([Coding agents](user-guide/coding-agents.md#choose-the-tools)) |
| `xtc.server.logLevel` | `INFO` | The `xtc.server.logLevel` section ([The log level](#the-log-level)); **Ecstasy: Cycle Language Server Log Level** and **Ecstasy: Select Language Server Log Level** set it too |

A change of `xtc.java.home`, `xtc.sourceRoots` or `xtc.languageService.*` restarts the server. A change of
`xtc.java.vmOptions` or `xtc.server.*` applies at the next start, and a notice offers to restart, except
`xtc.server.logLevel`, which applies at once. The others apply at
once. `package.json` also sets VS Code's own defaults for `[xtc]` files, such as `editor.tabSize` 4 and
`editor.formatOnType`.

### IntelliJ

The plugin's pages are under **Settings | Languages & Frameworks | Ecstasy**.

| Page | Stored | Fields, and how each reaches the server |
|------|--------|------------------------------------------|
| **Server Runtime and Logs** | Per machine, in `ecstasy-server-runtime.xml`, not synced | Memory policy and maximum heap, and JVM options, as VS Code's. Log retention as `-Dxtc.logs.*`. Compile libraries, replace libraries and the XDK of folders without a Gradle build as `xtcServer`. Apply saves for the next start; the page's button restarts running servers. Log level as the `xtc.server.logLevel` section, which applies at once; **Tools \| Cycle Ecstasy Server Log Level** and **Tools \| Select Ecstasy Server Log Level** set it too. |
| **Language Service Defaults** (application) and **Language Service** (project) | LSP4IJ's settings for `xtcLanguageServer`, under `xtc.languageService`; a project value wins key by key | Language adapter (`-Dxtc.lsp.adapter`), text synchronization and save formatting (`xtcDocumentSync`), reference lenses (`xtc.codeLens`), inlay hints (not sent) |
| **Compiler** | LSP4IJ's project settings, under `xtc.compiler` | Source modules and libraries, as the `xtc.compiler` section, with `buildModels` from the Gradle model |
| **Build and Run** | The project's `ecstasy-build.xml` | The build mode, as VS Code's `xtc.build.mode` |
| **Coding Agents** | Per application, in `ecstasy-agent-tools.xml` | The groups of tools, as VS Code's `xtc.agents.toolGroups`, and whether the IDE asks before an agent runs code, on by default; not sent |

The `xtc.compiler` section also carries the project's excluded folders, of every module's content roots, as
`excludedFolders`, and **Editor | File Types | Ignored Files and Folders** as `exclude` globs; marking or unmarking a
folder **Excluded** sends the section again.

**Editor | Code Style | Ecstasy** answers the `xtc.formatting` section: Indent, Continuation indent, Use tab character
(inverted to `insertSpaces`), Hard wrap at (`maxLineWidth`), and Comments: Wrap at right margin (`wrapComments`).
**Code Style | General** gives the formatter markers and its EditorConfig switch (`editorConfig`), which is off while
the EditorConfig plugin is disabled. The server runs on IntelliJ's bundled Java. LSP4IJ's **Language Servers** page
keeps the trace level and the debug port.

## Build properties

Most properties are read through `xdkProperties`, which takes the first of: the environment variable in upper snake
case (`lsp.adapter` is `LSP_ADAPTER`), the Gradle property, the system property, and the root's `gradle.properties`,
`xdk.properties` and `version.properties`. Those marked *Gradle only* are read only as Gradle properties (`-P`,
`gradle.properties` or `ORG_GRADLE_PROJECT_<name>`).

### Composite and lang build

| Property | Default | What it does |
|----------|---------|--------------|
| `includeBuildLang` | `false` in `gradle.properties` | Include `lang` (Gradle only). |
| `includeBuildAttachLang` | `false` in `gradle.properties` | Attach lang's lifecycle tasks to the root's (Gradle only). |
| `includeBuildAttachIntellijPlugin`, `includeBuildAttachVsCodeExtension` | `false` | Attach an editor's build to lang's lifecycle (Gradle only). |
| `idePluginsDir` | unset | `assembleIdePlugins` also copies both plugin packages there (Gradle only). |
| `CI` (environment) | unset | `check` runs `spotlessCheck` instead of `spotlessApply`; the IntelliJ build keeps its IDE downloads in the checkout. |
| `org.xtclang.java.jdk` | `25` | The JDK toolchain of every lang project. |

### Language server

| Property | Default | What it does |
|----------|---------|--------------|
| `lsp.adapter` | `compiler` | The jar's default backend. With the compiler, `check` also runs `compilerStdioTest`. |
| `lsp.semanticTokens` | `true` | The jar's default for semantic tokens. |
| `log` | `XTC_LOG_LEVEL`, else `INFO` | The log level of the server tests. |
| `sourceDateEpoch`, else `SOURCE_DATE_EPOCH` | The build's time | `lsp.build.time`, for reproducible builds (Gradle only). |
| `lspTests` | `default` | Which tests run: `default` leaves out the `slow` and `heavy` tags and runs the first case of each parameterized test; `all` runs everything; another value is a JUnit tag expression (Gradle only). |
| `lspMcpTests` | `true` | Whether `test` runs the MCP server's tests too; CI passes `false` and runs them by `mcpTest`, when the MCP server changed (Gradle only). |
| `lspStdioTests` | none | A JUnit tag expression that narrows `compilerStdioTest`; the MCP server's CI job passes `mcp`, for those that start the MCP mode (Gradle only). |
| `lspTestForks` | Half the processors, 1 to 8 | Test JVMs in parallel (Gradle only). |
| `lspTreeSitterTests` | `false` | Also run the Tree-sitter adapter's tests (Gradle only). |
| `lsp.retentionCycles`, `lsp.soakRounds` | `120`, `5` | The cycles of the retention test and the rounds of the execution soak test (Gradle only). |

The test JVMs get a 1 GB heap, 2 GB when `lspTests` is not `default`.

### IntelliJ plugin

| Property | Default | What it does |
|----------|---------|--------------|
| `lsp4ijPlugin` | unset | A built LSP4IJ plugin directory to use instead of the Marketplace release (Gradle only). |
| `lsp4ijChannel`, `lsp4ijVersion` | The catalog's version | The LSP4IJ to use from the Marketplace: a channel's newest, or a version (Gradle only). |
| `log` | `XTC_LOG_LEVEL`, else none | `runIde`'s `xtc.logLevel` and `XTC_LOG_LEVEL`, which reach the server and override the Log level setting; without either, the setting applies. |
| `xtc.intellij.semanticTokens` | `true` | `runIde`'s `xtc.lsp.semanticTokens` and `XTC_LSP_SEMANTIC_TOKENS`. |
| `XTC_LSP_LOG_DIR` (environment) | `~/.xtc/logs/lsp` | The directory whose server log `runIde` tails. |
| `lsp.buildSearchableOptions` | `false` | Build the settings search index. |
| `org.xtclang.idea.home`, `org.xtclang.idea.pluginsDir` | unset | The installed, closed IntelliJ that `installPlugin` installs into, and its plugins directory (Gradle only). |
| `enablePublish`, `xdk.intellij.release.channel` | `false`, `alpha` | Allow `publishPlugin` (Gradle only), and its Marketplace channel. |
| `jetbrains.token`, `jetbrains.publish.suffix` | `""` | The Marketplace token (`JETBRAINS_TOKEN`), and a snapshot's version suffix. |
| `JETBRAINS_CERTIFICATE_CHAIN`, `JETBRAINS_PRIVATE_KEY`, `JETBRAINS_PRIVATE_KEY_PASSWORD` (environment) | unset | Plugin signing. |

### VS Code extension and Tree-sitter

| Property | Default | What it does |
|----------|---------|--------------|
| `vscode.version.suffix` | `""` | A suffix for a VSIX outside the Marketplace, such as `alpha.1` for `0.5.1-alpha.1` (Gradle only). |
| `vscode.prerelease.patch` | unset | The patch of a Marketplace pre-release, which CI sets to master's commit count, so `0.5.9686` (Gradle only). |
| `testFiles`, `showTiming` | unset, shown | Limit `testTreeSitterParse` to some files, and hide its timing with `false` (Gradle only). |

The Tree-sitter build caches Zig and its native libraries in Gradle's user home, under `caches/zig` and
`caches/tree-sitter-xtc`.

## Tests, playbooks, tours and the container

### Language server tests

The test tasks set these system properties for the test code: `xtc.lsp.parameterizedCases` (from `lspTests`),
`xtc.lsp.treeSitterTests`, `xtc.lsp.retentionCycles`, `xtc.lsp.soakRounds`, `xtc.composite.root`, `xtc.lsp.jar` (the
fat jar, for the process tests) and `xtc.logs.directory` (`build/reports/server-logs`).

### IntelliJ playbook and tour

`testCompilerPlaybook` passes these Gradle properties to the test IDE as system properties (all Gradle only, except
`lsp.adapter`).

| Gradle property | System property | Default | What it does |
|-----------------|-----------------|---------|--------------|
| `intellijPlaybookCases` | `xtc.playbook.cases` | All cases | Comma-separated case IDs. |
| `intellijPlaybookIde` | `xtc.playbook.ideVersion` | The IDE the plugin builds against | The IntelliJ to drive: this, or `lang-intellij-next-ide` in the version catalog. |
| `intellijPlaybookHang` | `xtc.playbook.hang` | Ten minutes | Seconds before a case counts as hung, or IntelliJ's UI thread as frozen, which ends the IDE. |
| `intellijLargeFileProbe` | `xtc.playbook.largeFileProbe` | `false` | Run the large-file editing probe. |
| `intellijTour` | `xtc.tour` | `false` | Run the tour. |
| `intellijTourSections` | `xtc.tour.sections` | All sections | The tour's sections. |
| `intellijTourVisible` | `xtc.tour.visible` | `false` | Show the pointer, keys and typing without a recording. |
| `intellijTourHang` | `xtc.tour.hang` | The playbook's | Seconds before a tour step counts as hung. |
| `lsp.adapter` | `xtc.playbook.adapter` | `compiler` | The adapter the playbook expects. |
| `lsp4ijPlugin`, `lsp4ijVersion`, `lsp4ijChannel` | `xtc.playbook.lsp4ij*` | The release | The LSP4IJ the test IDE installs. |
| `playbookRetainedRuns`, `playbookRetainedFailedRuns` | | `5`, `10` | Run directories kept under `build/reports/compiler-playbook`; failed runs keep their traces. Also for VS Code. |
| `playbookReports` | | `build/reports/compiler-playbook` | The directory that `pruneCompilerPlaybookReports` prunes. |

The tour also reads `XTC_RECORD_VIDEO` (`1`: show actions for the recording) and `XTC_RECORDING_START_FILE` (default
`/out/screen.start`).

### VS Code tests

`testCompilerPlaybook` passes its Gradle properties to `npm run test:playbook` or `test:tour` (all Gradle only).

| Gradle property | Runner argument | Default | What it does |
|-----------------|-----------------|---------|--------------|
| `compilerPlaybookCases` | `--cases=<ids>` | All cases | The cases to run |
| `playbookHostChecks` | none | `false` | Before a run of every case, the server's unit and packaged-stdio suites, reported as host checks |
| `compilerPlaybookMultiRoot` | `--multi-root` | `false` | A two-folder workspace |
| `compilerPlaybookCancelUi` | `--cancel-ui` | `false` | Cancel through the UI |
| `vscodeTour` | `--tour` | `false` | Run the tour instead |
| `vscodeTourSections` | `--tour-sections=<ids>` | All sections | The tour's sections |
| `vscodeTourHang` | `--tour-hang=<seconds>` | An hour | Seconds before a tour step counts as hung |

The runner also takes `--theme=<name>`, `--lexical-baseline`, `--project-lifecycle` with `--shared-process`,
`--explorer-move-probe` with `--refresh-during-move`, and `--settings-persistence`. On Linux without `DISPLAY` it runs
under `xvfb-run`. Each run gets a new profile and workspace. The runners hand their options to the test code as
`XTC_PLAYBOOK_*`, `XTC_TOUR_*`, `XTC_LIFECYCLE_*`, `XTC_EXPLORER_PROBE_*` and `XTC_SETTINGS_PHASE` variables, and set
`XTC_LSP_LOG_DIR` to the run's `server-logs`. `XTC_VSCODE_TEST_CACHE` moves the VS Code download cache.

### Composing a tour video

From the repository root, give the composer the editor's narration, one or more saved run directories, and an
output directory:

```bash
tour=lang/intellij-plugin/tour
python3 "$tour/compose.py" --narration "$tour/narration-vscode.md" \
    --tts piper --piper-model ~/.local/share/piper-voices/en_GB-jenny_dioco-medium.onnx \
    "$run_dir" "$out_dir"
```

For IntelliJ, use `narration-intellij.md`. The composer needs Pillow, python-pptx, ffmpeg and ffprobe; Piper needs
`piper` and the model's `.onnx.json` beside it. On macOS, leave out the Piper options to use `say`, with `--voice`.
Speech is cached under `$XDG_CACHE_HOME/xtc-tour/speech`. `--sentence-pause` (default 0.75 seconds) and
`--narration-pad` (default 0.6) set the pacing. The composer also writes `.srt` and `.vtt` subtitles;
`--burn-subtitles` draws them into the picture. Without `--narration` it composes a silent video. Missing and unused
narration paragraphs are listed in the console and in `failures.md`.

### The playbook container

The root tasks `containerPlaybook`, `containerPlaybookImage`, `containerPlaybookBuild`,
`containerPlaybookIntellij` and `containerPlaybookVsCode` run `lang/intellij-plugin/container/playbook.sh`.

| Name | Kind, default | What it does |
|------|---------------|--------------|
| `playbookCases` | Gradle property, all | The cases for both editors' container tasks. |
| `intellijPlaybookHang` | Gradle property, none | Passed on to IntelliJ's playbook. |
| `org.xtclang.docker.command` | `xdkProperties`, `docker` | The container engine, such as `podman`; passed as `XTC_CONTAINER_COMMAND`. |
| `XTC_CONTAINER_COMMAND` | Environment; `docker`, else `podman` | The engine `playbook.sh` runs. |
| `XTC_CONTAINER_MEMORY` | Environment, `14g` | A run's memory limit; on a smaller machine, its memory less 1 GiB, with a warning. The IntelliJ playbook and tours need `14g`. |
| `XTC_CONTAINER_SLOTS` | Environment; by the engine's memory and CPUs | How many runs go at once. |
| `XTC_CONTAINER_SLOT` | Environment, none | Pin a run to one slot. |
| `XTC_RECORD_VIDEO` | Environment, empty | `1` records the virtual display to `/out/screen.mp4`. |
| `XTC_COMMIT`, `XTC_BRANCH`, `XTC_PLAYBOOK_DIRTY`, `XTC_XDK_FINGERPRINT` | Set by `playbook.sh` from git | What the export, which has no `.git`, needs to know about the checkout. |

Inside, Gradle runs with a 2 GB heap and four workers. Each slot has its own volumes (`xvm-playbook-gradle`,
`-work` and `-m2`, with `-sN` for slot N) and its own lock in the repository's git directory. Waiting runs queue,
and a run takes the first free slot in the order runs asked.
