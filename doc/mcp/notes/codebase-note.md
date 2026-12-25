# MCP for Ecstasy: what the codebase and the project's issues give us

Status: 2026-12-24. Read-only survey of `origin/master` at **eaa839b003** (2026-12-24), in a detached
worktree. No Gradle task was run. Paths are relative to the repository root; `lsp/` means
`lang/lsp-server/src/main/kotlin/org/xvm/lsp/`, `api/`, `asm/`, `tool/` and `runtime/` mean
`javatools/src/main/java/org/xvm/<pkg>/`. Each claim was read in the code or an issue unless it is
marked *(inferred)*. The MCP spec and outside prior art are the other agent's job; where this
document depends on them it says so.

Contents:
0. Summary
1. Constraints from parallel.md and dirfilerepo.md that bind a long-running server
2. (A) The toolchain as it stands
3. (A) Where an MCP server should live
4. (A) Concurrency and memory
5. (A) LSP features and CLI tools mapped to MCP tools, resources and prompts
6. (B) Ecstasy-native MCP: what the libraries and runtime give
7. Issues and PRs: MCP, the xenia set #989–#1033, the headless set #1013
8. Reusable building blocks
9. Gaps, with sizes
10. Risks
11. Appendix: how this was checked

---

## 0. Summary

**Nothing named MCP exists.** No file, issue or PR on xtclang/xvm mentions MCP or "Model Context
Protocol" (`git grep -iw mcp`, `gh search issues/prs`; the PR hits for "MCP" are false substring
matches). But the project spent December 2026 making the tooling usable by a coding agent without an
editor: tracking issue **#1013** and its children #1001–#1012, all closed except **#1011** (a guide
and an llms.txt). An MCP server can stand on that work.

**Direction A (an MCP server for the toolchain).** The language server already is a headless,
compiler-backed service with a documented agent recipe (`lang/lsp-server/README.md`, "Clients
without an editor"): pull every diagnostic, wait for quiet with `xtc/busy`, build with `xtc/build`,
run and test with `xtc/run`, programs in worker JVMs. Its adapter layer (`lsp/adapter/Adapter.kt`)
is free of LSP4J types. The cheapest sound place for MCP is **a third mode of the same jar,
`--mcp`, beside `--dap` and the formatter** (both added by #1019): a new package in `lang/lsp-server`
that drives an in-process `XtcLanguageServer` through a recording client, exactly as the server's
own tests do, and translates MCP tools into those calls. A separate `lang/mcp-server` module cannot
reach the code it needs: 241 top-level declarations of `lsp-server` are Kotlin `internal`, among them
`EmbeddedRuns`, `DebugSessions`, `XdkLibraries`, `RunWorkerProcess` and `XdkBuild`.

**Direction B (Ecstasy programs as MCP servers or clients).** The parts exist in pieces: a JSON
library with a streaming parser and reflection mappings (lib_json), annotation-driven HTTP routing
on Jetty 12 (lib_web, xenia), an annotation-driven command catalog that reads parameter names,
defaults and `@Desc` descriptions by reflection (lib_cli), futures and services. Missing are a
JSON-RPC layer, an MCP protocol layer, a JSON Schema generator, and three runtime pieces that the
transports need: **a stdin that reports end of input** (`Console.readLine` returns `""` at EOF),
**a stderr** (Ecstasy has none), and **a push-style streaming response for SSE** (xenia streams
only a `BinaryInput` it drains, and ends the body at the first short read). An Ecstasy MCP
*client* over stdio is impossible today: Ecstasy cannot start a process.

**Biggest constraints:** one compile lane per server process (one serialized compile worker over
the `EmbeddingSupport` singleton's core, `lsp/adapter/xdk/XdkAdapter.kt:4149`), one interpreter per
class loader (#912) so programs run out of process, stdout reserved for the protocol, no file
watcher of the server's own, and the module-repository ownership gap of `~/dirfilerepo.md` for
anything that shares loaded modules between requests.

---

## 1. Constraints from parallel.md and dirfilerepo.md that bind a long-running server

From `~/parallel.md` (the parallel-compile plan, tracking issue #1074):

| Constraint | Where | Consequence for an MCP server |
|---|---|---|
| Compilations over one core repository object take turns (`COMPILE_LOCKS`, one lock per repository object, `api/ModuleCompiler.java:100-121`) | parallel.md 2.1, 3.2 | Every compile request in one server process queues behind every other; lifting it is P2.7, after P2.1–P2.5 |
| The language server has one compile lane; XDK-copy compiles are preempted (`yieldCopyCompiles`) | parallel.md 2.4, P3.2 | MCP work in the same process shares the lane with editor analysis; a second lane is P3.2 (M), after P2.7 |
| `EmbeddingSupport.instance()` is one runtime per class loader, because the interpreter keeps 285 per-runtime fields in JVM-wide statics | parallel.md 3.1, #912 | A server process must not run programs in its own JVM; it runs them in workers, as the language server does (D4 decides later) |
| A runtime is never freed ("lasts as long as the JVM") | #912 | A long-lived process that ran a program in-process would keep that runtime's memory for its life |
| `compileModuleSet` (one call over a module set, groups in import order, per-module outcomes, cancellation through a planner) is **not on master**: PR #891 open; the language server's use of it is PR #910 | parallel.md P0.2, P0.3 | A "build" tool should be written against `xtc/build` (which works today) and gain from #910 without change |
| Compiling never boots the interpreter | parallel.md 4.2 | A compile-only MCP host is safe in-process; running is the part that needs isolation |
| Level (c), a compile while the same host runs a program, needs `withPool` (done, #1128) and the rule that a run is never given a module a concurrent compile reads | parallel.md 4.1 | Matters only if a future design runs programs in the server JVM |

From `~/dirfilerepo.md` (the repository rewrite plan):

| Constraint | Consequence |
|---|---|
| `ModuleRepository.loadModule` says nothing about ownership; `DirRepository`/`FileRepository` hand out one shared mutable module (dirfilerepo.md 0, 1.6) | A server must not share a `DirRepository` between requests that might mutate what it returns. The language server avoids these classes for compiling and builds a fresh `BuildRepository` per attempt (`lsp/adapter/xdk/XdkDependency.kt:274-314`) |
| Repository scans throttle by wall-clock windows (1000 ms) and print read failures to stderr (`asm/DirRepository.java:437-456`, `:492`) | Change detection that a server relies on must be its own; the language server has `XdkResourceHashes` and `FileChangeSnapshots` |
| R10: a repository shared by concurrent attempts cannot own one ErrorListener; #1058 binds one at construction | Per-request diagnostics for repository problems wait on dirfilerepo.md's catalog design (steps 3–6) |
| Each project dependency is deserialized and then cloned again per attempt *(inferred in dirfilerepo.md 3.4)* | Per-request cost grows with the dependency set; a content cache is dirfilerepo.md step 5 / parallel.md P4.2 |

---

## 2. (A) The toolchain as it stands

### 2.1 The language server: what it implements

`lang/lsp-server` (Kotlin on LSP4J 1.0.0, 54k lines of main sources). One process holds one
adapter for its life (`lsp/server/XtcLanguageServerLauncher.kt:122-148`): `compiler` (default,
`XdkAdapter`), `treesitter`, or `mock`. Feature table in `lang/lsp-server/README.md` "Backend
comparison": diagnostics (push and pull), hover, completion and inline completion, signature help,
definition/declaration/type definition/implementation, references and highlights, type and call
hierarchy, document and workspace symbols (including unopened modules and the XDK), folding and
selection ranges, semantic tokens, inlay hints (inferred types, parameter names), inline values while
debugging, rename checked by recompiling (also moves files), code actions (quick fixes, imports,
extract, inline, safe delete, doc comments), formatting (document, range, on type), document links,
code lenses (run, reference counts), linked editing. It supports cancellation, work-done progress,
partial results and `$/setTrace`; positions are UTF-16.

The `xtc/` extension (`lang/protocol/src/main/kotlin/org/xvm/lsp/protocol/XtcServerProtocol.kt`),
versioned as `capabilities.experimental.xtcProtocol` (#1007): `xtc/languageServiceStatus`,
`xtc/busy`, `xtc/healthCheck`, `xtc/exportLogs`, `xtc/heapReport`, `xtc/compilerSourceModules`,
`xtc/discoverConsumers`, `xtc/endOfLine`, `xtc/rename`, `xtc/renameFiles`, `xtc/build`, `xtc/run`,
`xtc/stopRun`, `xtc/runInput`, `xtc/runLenses`, `xtc/tests`, `xtc/debugStart/End/Message`; to the
client `xtc/runOutput`, `xtc/runExited`, `xtc/testEvent`, `xtc/replacedLibraries`,
`xtc/gradleProjects`, and the request `xtc/debugTask`. The README says clients other than the editors
should use only `xtc/busy`, `xtc/healthCheck`, `xtc/languageServiceStatus`, `xtc/build` and the run
and test messages.

The **headless recipe** (README "Clients without an editor", from #1004): `initialize` with
`workspaceFolders` and `capabilities.textDocument.diagnostic = {}`; `workspace/diagnostic` answers
a full report for every document, open or closed, and writes nothing; `xtc/busy` both zero means
quiet; the server has **no file watcher of its own**, so a client must send
`workspace/didChangeWatchedFiles` (without it a pull still rereads known files,
`XdkAdapter.kt:3214-3219`, but may miss new and deleted ones); `xtc/build {"folder": …}` compiles a
folder's modules and dependencies into `<folder>/build/xtc/embedded/` and answers per-module outcomes
and diagnostics by document (`lang/protocol/…/Builds.kt:11-38`).

### 2.2 How it compiles

`Adapter` (`lsp/adapter/Adapter.kt`, 1131 lines) is the seam: `compile`/`compileAsync`,
`findSymbolAt`, `getHoverInfo`, `findDefinition`, `findReferences(Async)`, `findWorkspaceSymbols`,
`findLibrarySymbols`, `prepareTypeHierarchy`/`getSupertypes`/`getSubtypes`,
`prepareCallHierarchy`/`getIncomingCalls`/`getOutgoingCalls`, `rename(Async)`,
`getCodeActions(Async)`, `formatDocument`/`formatRange`, `getInlayHints`, `getCodeLenses` and the
rest (signatures at `Adapter.kt:121-1124`). It imports no LSP4J type (only `XdkAdapter.kt:3-5` and
`RenameRefused.kt` use LSP4J, for `ResponseErrorException`); results are its own immutable models
(`lsp/adapter/AdapterModels.kt`, `lsp/model/`).

`XdkAdapter` (4216 lines) compiles through `CompilerCalls` into the embedding API: `EmbeddingSupport`
configured once with a `BuildRepository` filled from the XDK module bytes bundled in the jar
(`lsp/adapter/xdk/XdkLibraries.kt:38-58`, configure at `:67-71`). `EmbeddingSupport`'s compile
methods delegate to a `ModuleCompiler` (#872, merged 2026-12-23): `compileModule`,
`analyzeDeclarations`, `analyzeIncomplete` (cursor-aware partial analysis), each taking an
`@NotNull ErrorListener` (`api/ModuleCompiler.java:158-363`, `api/EmbeddingSupport.java:343-638`).
`ModuleCompiler.forModulePath(List<File>)` (`:135`) builds a compiler for a `-L` path with no
singleton. `javatools/lsp-compiler.md` (1064 lines) documents the compiler changes the server needed:
per-compilation diagnostic owners, cancellation without manufactured errors, preserved semantic
facts, partial analysis.

### 2.3 Workspace and project model

- **Discovery** (`lsp/adapter/xdk/XdkWorkspaceDiscovery.kt`): walks workspace folders for module
  headers only ("Parsed headers only: no compiler pools or ASTs survive discovery", `:24`), skipping
  `build`, `out`, `node_modules` and hidden directories.
- **Source graph and libraries** can be configured by the client at `initialize`
  (`initializationOptions.xtcServer`, `lang/protocol/…/ServerOptions.kt`, `SourceGraph.kt`,
  `Libraries.kt`); a folder without Gradle can name its XDK (`lsp/server/FolderXdk.kt`, #1003/#1025).
- **Gradle model**: the editors import each module's Gradle project and its `xtcRun`/`xtcTest`
  settings (`lsp/adapter/xdk/XdkBuildModel.kt`); a module built by Gradle with another XDK has no
  embedded build (`EmbeddedRuns.kt:74-85`).
- **Dependencies** are immutable bytes plus a revision, opened into a fresh `BuildRepository` per
  attempt (`XdkDependency.kt:23-27`, `:274-314`).
- **XDK sources** ship in the jar (`lang/lsp-server/build.gradle.kts:335`, `org/xvm/lsp/xdk/sources`)
  and open read-only as `ecstasy-library:` documents (LSP 3.18 `workspace/textDocumentContent`) or
  file copies (`XdkLibrarySources.kt`).

### 2.4 Threading and caches

- **Dispatch:** LSP4J on a virtual-thread-per-task executor owned by the launcher
  (`XtcLanguageServerLauncher.kt:279`).
- **Compiles:** one `ThreadPoolExecutor(1, 1)` named `xtc-compile` (`XdkAdapter.kt:4145-4156`) and a
  debounce thread (`:4110`, 100 ms). Editor work preempts XDK-copy compiles (`yieldCopyCompiles`,
  `:1770-1779`) and background project queries (`yieldBackground`, `:1787-1795`); preempted work is
  requeued.
- **Queries** read published immutable analyses: `concurrentQueries = true` (`XdkAdapter.kt:281`),
  so a query that waits for the compiler does not block `didChange`; state changes go through
  `synchronized(lifecycle)`.
- **Caches** (`XdkAdapter.kt:4095-4135`): completed module analyses, a diagnostic index, a
  navigation index, a code-action cache, builds by module, kept compiles for closed members, query
  maps. `xtc/heapReport` reports what they hold (`lsp/server/HeapReports.kt`, `lsp/heap/`).
- **Execution trace** per session, `lsp-trace-<pid>-<start>.jsonl`: requests, compiler queue
  (`waitMs`, `runMs`), javatools call timings, discovery (README "Compiler queue and API timing").

### 2.5 Packaging and launch

- **Jar:** `:lang:lsp-server:fatJar` → `lsp-server-<version>-all.jar`, self-contained (javatools,
  the XDK modules and sources, LSP4J, Gson, logback, jtreesitter and five native Tree-sitter
  libraries). Published with each release and master's snapshot release, also at the stable URLs
  `…/releases/latest/download/lsp-server-all.jar` and `…/download/lsp-server-snapshots/lsp-server-all.jar`
  (#1001). Needs Java 25.
- **Modes** (`XtcLanguageServerLauncher.kt:174-178`, usage at `:242-255`): no argument (or
  `--stdio`) is the language server; `--dap [<folder>…]` a DAP session over stdio, attach only
  (#1012); `--version`; `--help`; and `java -cp … org.xvm.lsp.cli.XtcFormatter [--check|--write]`
  (#1006). This is the precedent for an `--mcp` mode.
- **IntelliJ** (`lang/intellij-plugin/src/main/kotlin/org/xtclang/idea/lsp/XtcLspServerSupportProvider.kt:90-210`):
  LSP4IJ's `JavaProcessCommandBuilder` with the IDE's JBR 25, JVM options inserted before `-jar`,
  `OSProcessStreamConnectionProvider`; the jar ships as `bin/xtc-lsp-server.jar`. Out of process
  because a second LSP4J would clash with LSP4IJ's (`lang/protocol/build.gradle.kts:15-19`).
- **VS Code** (`lang/vscode-extension/src/lsp-client.ts:168-207`, `java.ts:22-288`): finds Java
  (`xtc.java.home`, or downloads an Adoptium JRE), starts `server/lsp-server.jar`. Engine `^1.140.0`
  (`package.json:12-13`).
- **Shared launch policy:** `lang/protocol/src/main/resources/org/xvm/lsp/protocol/server-launch.json`
  (adaptive ZGC memory options, accepted JVM options, log retention), read by both editors.

### 2.6 JSON-RPC infrastructure

- LSP4J 1.0.0 (`gradle/libs.versions.toml:72`), Gson 2.15.0. `Launcher.Builder` subclass wraps the
  message consumers with `ProtocolTrace` and `ProtocolLifecycle` (`XtcLanguageServerLauncher.kt:279-300`).
- `lang/protocol` holds the `xtc/` interfaces and parameter types, compiled against LSP4J and Gson
  but holding neither, so the IntelliJ plugin can use LSP4IJ's.
- LSP4J frames messages with `Content-Length` headers (LSP's base protocol). MCP's stdio transport is
  newline-delimited JSON *(other agent to confirm)*, so reusing `lsp4j.jsonrpc` for MCP needs a custom
  message producer and consumer *(inferred, S)*; the run worker already speaks one JSON object per
  line with Gson (`lsp/run/RunWorker.kt:1-17`), a ready pattern for line framing.
- javatools itself bundles Gson and Jetty 12 server and WebSocket (`javatools/build.gradle.kts:51-60`),
  for xenia's native server.

### 2.7 The debug adapter

`lang/dap-server` (2.5k lines, `XtcDebugServer.kt` 1663): LSP4J debug; launch through the language
server's embedded runs, attach to `xtc run --debug listen:…`. Capabilities (`XtcDebugServer.kt:382-426`):
conditional, hit-count, function and data breakpoints, logpoints, exception info and filters,
evaluate (also for hovers), set variable, completions, modules, loaded sources, step-in targets,
single-thread execution, restart frame, cancel. Its runs go through the protocol-neutral
`DebugRuns` interface (`lang/dap-server/src/main/kotlin/org/xvm/debug/DebugRuns.kt`), which the
language server implements. Sessions run inside the LSP connection (`xtc/debugMessage`) or alone over
stdio (`lsp/cli/StdioDebugAdapter.kt`). A `--jit` program cannot be debugged (`doc/xtc-cli.md:300-316`).

### 2.8 The run worker

`lsp/run/RunWorkerProcess.kt` (853 lines) and `RunWorker.kt` (596): each running program gets a
worker JVM; idle workers are reused; limits (`RunWorkerProcess.kt:92-100`): 4 running, 60 s startup,
10 s stop, 10 min idle, 512 MB heap or 200 threads after a run retires a worker. Commands on the
worker's stdin, events over a loopback socket with a random token, so JVM noise on the worker's
stdout cannot break messages. Commands: `run`, `input`, `endInput`, `stop`, `shutdown`, the
debugger's. Events: `output`, `usage`, `ready`, `started`, `exit`, `log`. Test runs are a child
`xtc test` process (`lsp/run/TestProcess.kt`) that reads xunit's `##xunit ` JSON lines.
`EmbeddedRuns` (`lsp/server/EmbeddedRuns.kt`, 1179 lines) reports through
`(client() as? XtcClientProtocol)?.runOutput/testEvent/runExited` (`:181-192`): the one coupling an
MCP façade must satisfy with its own client object.

### 2.9 The CLI tools (`org.xvm.tool`, `doc/xtc-cli.md`)

| Tool | What an agent gets | Where |
|---|---|---|
| `xtc build --diagnostics json` | One JSON document on stdout: `succeeded` and diagnostics grouped by URI, in the shape of `xtc/build`'s result (zero-based ranges, LSP severities, code, source, message); other text on stderr; same exit code (#1005, PR #1034) | `tool/JsonDiagnostics.java`, `doc/xtc-cli.md:238-267` |
| `xtc run` | In-process run, `-M`, `-I`, `--no-recompile`, `--debug listen/connect` | `tool/Runner.java` (541 lines) |
| `xtc test` | xunit selectors `-c/-g/-p/-t`, `-I xvm.xunit.report=json`: one `##xunit {json}` line per event (`run` with `version`, `started`, `finished` with status and duration, `skipped`); `--deduce` finds `src/test/x` modules | `tool/TestRunner.java`, `lib_xunit/README.md:222-238`, #756 |
| `xtc init` | Project creation (application, library, service, multi-module) | `tool/XtcProjectCreator.java` |
| `xtc disass`, `xtc bundle` | Disassembly; multi-module `.xtc` | `tool/Disassembler.java`, `tool/Bundler.java` |
| `XtcFormatter` | `--check` (exit 1 if changes), `--write`, or print one file | `lsp/cli/XtcFormatter.kt` |

Run and test have no JSON outcome beyond xunit's events and the exit code.

### 2.10 ErrorListener and diagnostics

`asm/ErrorListener.java` (1097 lines): `log(ErrorInfo)`, `Site` (`At` a structure, `In` a source
range), severities, factories `collecting`, `cancellable(errs, BooleanSupplier)`, `tee`,
`silent(Silence)`, `branch`/`merge` for speculative diagnostics. Message templates for 366 codes in
`javatools/src/main/resources/errors.properties` (e.g. `COMPILER-43 = Type mismatch: "{0}" expected,
"{1}" found.`), a ready resource for "explain this diagnostic". Open work: PR **#1058** threads
listeners through repositories and the tools; issue **#1113** lists what still prints past every
listener (soft asserts in the compiler and type system, runtime internal checks, `xRTServer`, and
`runtime/Utils.java:376`, which writes to **stdout**); **#844** makes `tool.Console` return void.
For a stdio MCP server, stderr prints are harmless (stderr is the log channel) but stdout prints
corrupt the protocol; `--dap` handles it with `System.setOut(System.err)` before anything prints
(`lsp/cli/StdioDebugAdapter.kt:38-41`).

### 2.11 Documentation an MCP server could serve

`doc/x.md` (3989 lines, language and formal docs), `doc/bnf.x` (syntax), `doc/ops.txt`,
`doc/xtc-cli.md`, `doc/llm/ecstasy-skill.md` (already an agent skill with front matter: "Practical
notes for writing Ecstasy code…"), `lang/doc/user-guide/*.md`, `lang/doc/configuration.md`,
library READMEs (`lib_ecstasy`, `lib_xunit`, `lib_net`, `lib_crypto`, `lib_xunit_db`), the bundled
XDK sources with their doc comments. Doc comments do not survive into `.xtc` files (section 6.6), so
API documentation must come from sources, which the jar has.

---

## 3. (A) Where an MCP server should live

| Option | Reuse | Must be new | Verdict |
|---|---|---|---|
| **A1. `--mcp` mode in the lsp-server jar**: package `org.xvm.lsp.mcp`; an in-process `XtcLanguageServer` connected to a recording `XtcClientProtocol` (the tests do this: `XdkLibrarySymbolsTest.kt:91`, `ServerMemoryProbe.kt:201`); MCP tools call its LSP and `xtc/` methods as Kotlin calls | Everything: discovery, overlays, the compile queue and its preemption, diagnostics pull, rename proofs, `EmbeddedRuns`, workers, `DebugSessions`, formatter, library sources, logging and trace, the release channel of #1001 | MCP transport and dispatch; tool schemas; position and URI conversion; a file watcher or per-call rescan; run output collection; root handling (MCP roots ↔ `workspaceFolders`) | **Recommended.** Same behavior as the editors by construction, one JVM, one core; follows the `--dap` precedent |
| A2. Same package, but driving `XdkAdapter` directly | The adapter, `EmbeddedRuns` | Document lifecycle, versioning, publication, pull caching that `XtcTextDocumentService` (3272 lines) and `XtcLanguageServer` (1996) already do | Only for a few hot tools later; diverges from the editors otherwise |
| A3. New `lang/mcp-server` Gradle module | `Adapter`, `XdkAdapter`, `lang/protocol` | Opening 241 `internal` declarations or moving them; a second fat jar | No: visibility and duplication cost, nothing gained over A1 |
| A4. A bridge process that spawns the jar and speaks LSP to it | All of the server unchanged; the documented headless recipe | Full LSP client (initialize, framing, pull, busy-wait), a second JVM or a Node runtime | Workable stopgap; double processes and translation; A1 does the same in-process |
| A5. `xtc mcp` in javatools (`org.xvm.tool`) | `ModuleCompiler`, `JsonDiagnostics`, Runner, TestRunner, Gson and Jetty already bundled | All semantic queries (hover, definition, references, symbols, rename live only in Kotlin in lsp-server); program isolation (an in-process run sets interpreter statics and writes to stdout) | Only for a compile/run/test subset shipped in the XDK itself; no navigation |
| A6. A second endpoint on an editor's running server (socket) | The editor's warm state and unsaved buffers | A listener, auth for a local socket, multi-client arbitration on one compile lane, lifecycle owned by LSP4IJ or vscode-languageclient | Later, if agents must see the editor's buffers; both editors may offer their own MCP hosts (VS Code ≥1.101 API, IntelliJ's built-in MCP server; **other agent to confirm**), which could forward to A1's tools |

A1's shape, *(inferred from the code)*:
- **Entry:** `XtcLanguageServerLauncher.main` gains `"--mcp" -> exitProcess(mcpServer(args.drop(1)))`;
  `System.setOut(System.err)` first, as `debugAdapter` does.
- **Session:** on MCP `initialize`, build `XdkAdapter` and `XtcLanguageServer`, call LSP `initialize`
  with the MCP roots (or the folders on the command line) and the pull-diagnostic capability.
- **Client stub:** an `XtcClientProtocol` that collects `publishDiagnostics`, `xtc/runOutput`,
  `xtc/testEvent`, `xtc/runExited`, `window/logMessage`, progress, and turns them into MCP results,
  progress or logging notifications; it answers `workspace/configuration` from the command line.
- **Files:** agents edit on disk. After each tool call the façade reports changed, new and deleted
  files (a `WatchService` over the roots, or a snapshot diff with the stat tuple of
  `XdkResourceHashes`); its own edit tools send `didChangeWatchedFiles` directly.
- **Transport:** stdio first (one client, the agent's). Streamable HTTP later; it adds multi-client
  arbitration and local auth (section 4).

---

## 4. (A) Concurrency and memory

**Concurrency.**
- One compile lane per process (`XdkAdapter.kt:4149`), and turns per core repository object in
  `ModuleCompiler`. A build of a large graph holds the lane; queries wait behind it. The adapter's
  priorities assume an editor: an MCP request is not "editor work" for `yieldCopyCompiles` or
  `yieldBackground` unless the façade sends it as a document query. MCP requests need a priority
  class, or the façade must serialize its own calls and use cancellation.
- Cancellation exists end to end: LSP `$/cancelRequest` → futures → `ErrorListener.cancellable` and
  the planner; MCP `notifications/cancelled` maps to `CompletableFuture.cancel` *(inferred, S)*.
- Programs: at most 4 concurrent runs per server (`RunWorkerProcess.kt:93`), each in its own worker.
  An MCP run tool that waits for completion needs a time bound and `xtc/stopRun`; long runs need
  progress notifications so the client's request timeout does not fire.
- One debugger per runtime; a stop in a debugged run freezes that run's clock (parallel.md 4.2,
  "concurrent runs in one runtime"), irrelevant while each run has its worker.
- Over HTTP with several clients, every client shares the lane, the overlays and the source graph;
  per-client roots would need a server per root set *(inferred)*.

**Memory** (`lang/doc/configuration.md:46-67`, #1008):
- A small project (two modules of about 2,000 lines) works in `-Xmx256m`; 96 MB was the smallest
  that passed. Compiling an opened XDK source with its whole library needs about 1 GB.
- The adaptive policy (`server-launch.json`): ZGC, `-Xms64m`, `SoftMaxHeapSize=1G`,
  `MaxRAMPercentage=75`, uncommit after 60 s, suited to a long-lived MCP process.
- Each server JVM deserializes the bundled core once (`XdkLibraries.kt:38-58`). An MCP process beside
  an editor's server holds a second core and a second set of analyses: memory doubles for the same
  folder. A1 inside the editor's process (A6) avoids that but takes the editor's lane.
- Worker JVMs: up to 512 MB each before retirement; four at once is up to about 2 GB on top.
- `xtc/heapReport` and `ServerMemoryProbe` measure caches; the project rule is to check what caches
  hold, never heap-after-GC figures.

**Output channels.** Stdout carries only the protocol (`XtcLanguageServerLauncher.kt:43-47`); the
banner and warnings go to stderr; `server.log` and the trace go to
`~/.xtc/logs/lsp/server-<pid>-<start>/`. An MCP stdio mode inherits that discipline and the #1113
residue on stderr.

---

## 5. (A) LSP features and CLI tools mapped to MCP

### 5.1 Direct mappings (through A1's façade)

| MCP tool (name illustrative) | Backed by | Notes |
|---|---|---|
| `diagnostics(path?)` | `workspace/diagnostic`, `textDocument/diagnostic`; waits for `xtc/busy` = 0 | Whole graph or one file; the CLI equivalent is `xtc build --diagnostics json` |
| `build(folder \| module, rebuild?)` | `xtc/build` → `BuildResponse` | Writes `build/xtc/embedded/`; per-module outcomes |
| `run(module, method?, args?, input?)` | `xtc/run`, `xtc/runInput`, `xtc/stopRun`; collects `xtc/runOutput`, `xtc/runExited` | Bounded wait; output truncated with a pointer to the rest; progress notifications while running |
| `list_tests()`, `run_tests(selectors?)` | `xtc/tests`; `xtc/run` with `tests`; `xtc/testEvent` (xunit's JSON) | A summary of passed, failed with message and details, skipped |
| `describe(path, line, col)` | hover | Declaration, type, doc |
| `definition`, `type_definition`, `implementations` | definition, typeDefinition, implementation | Return file, range and a source excerpt |
| `references(path, line, col)` | references | |
| `outline(path)` | documentSymbol | |
| `search_symbols(query, includeXdk?)` | workspace/symbol, `findLibrarySymbols` | The agent's usual entry point: by name, not by position |
| `type_hierarchy`, `call_hierarchy` | prepare/supertypes/subtypes, incoming/outgoing calls | |
| `rename(path, line, col, newName)` | `xtc/rename` (edits plus source-graph change), checked by recompiling | Decide: return a WorkspaceEdit, or apply it to disk |
| `quick_fixes(path, range)`, `apply_fix` | codeAction | Imports, missing methods, extract, inline, safe delete |
| `inferred_types(path, range)` | inlayHint | Types the agent cannot see in the text |
| `format(path \| text, check?)` | formatting, `XtcFormatter` | `.editorconfig` respected |
| `status()` | `xtc/healthCheck`, `xtc/languageServiceStatus`, `xtc/busy` | Versions, bundled XDK commit (#1002) |
| resource `ecstasy-library:…` | `workspace/textDocumentContent`, `XdkLibrarySources` | XDK sources, read-only |
| debugging tools (later) | `DebugRuns` / DAP: breakpoints, stack, variables, evaluate | Stateful; L |

No value for an agent: semantic tokens, folding, selection ranges, linked editing, document links,
on-type formatting, inline completion. Completion and signature help are marginal; a members tool
(below) serves the need better.

### 5.2 New: not an LSP feature today

| Tool or resource | What it needs | Size |
|---|---|---|
| `check_snippet(source)`: compile a module from text with no project | `ModuleCompiler.compile(String, input, errs)` (`api/ModuleCompiler.java:158`), a scratch module wrapper, JSON diagnostics | S |
| `members_of(type)`, `describe_type(name)`: a type's members, signatures, docs | SemanticModel / `XdkModuleApi` (API digests) / library sources; there is no name-based type query in `Adapter` | M |
| `list_modules()`, module and package tree of the graph and the XDK | `xtc/compilerSourceModules`, `XdkLibraries.moduleNames`, discovery | S |
| `explain(code)`: a diagnostic code's message template | `errors.properties` (366 codes) | S |
| `create_project(kind, name)` | `XtcProjectCreator` (`xtc init`) | S |
| `disassemble(module)` | `Disassembler` | S |
| docs as resources: `doc/x.md`, `doc/bnf.x`, `doc/xtc-cli.md`, the user guide, library READMEs | Files in the jar or the XDK | S |
| prompt: "write Ecstasy" from `doc/llm/ecstasy-skill.md` and #1011's guide | #1011 (open) | S once #1011 lands |

---

## 6. (B) Ecstasy-native MCP: what the libraries and runtime give

### 6.1 lib_json (9,057 lines)

- `Doc` = `Nullable | Boolean | IntLiteral | FPLiteral | String | Map<String, Doc> | Array<Doc>`,
  `JsonObject`, `JsonArray`, builders (`lib_json/src/main/x/json.x:22-62`).
- `Parser` with `conditional Doc next()` (`json/Parser.x:124`): reads a sequence of documents from
  one `Reader`, which suits line-delimited JSON-RPC. `Printer`, `Lexer`, `JsonPointer`, `JsonPatch`,
  `JsonMergePatch`.
- `json.Schema` is **not JSON Schema**: it is the registry of `Mapping`s that serializes Ecstasy
  objects (`json/Schema.x:6-10`), with optional reflection (`ReflectionMapping`, one mapping per
  type via `Class.allocate` and struct fields) and metadata (`$type`, `$ref` pointers).
- Gap #883 (open): no custom JSON property names; keys that are not Ecstasy identifiers (MCP's
  `$schema`, possibly `_meta`) need a hand-written mapping or `Doc`.

### 6.2 lib_web and xenia (HTTP server)

- **Routing by annotation and reflection:** `@WebApp`, `WebService`, `@Get/@Post/@Endpoint`,
  `@BodyParam`, `@QueryParam`, `@HeaderParam`, `@Produces/@Consumes`, `@Intercept`, `@OnError`,
  `@StreamingRequest`, `@StreamingResponse` (`lib_web/src/main/x/web.x:68-581`); xenia's `Catalog`
  and `ChainBundle` bind parameters by type and decode JSON bodies (`lib_xenia/src/main/x/xenia/ChainBundle.x:167`, `:709-748`).
  An MCP `POST /mcp` endpoint taking a JSON-RPC body and answering `application/json` works today
  *(inferred)*.
- **Server:** Jetty 12 since #782; request bodies on Jetty's blocking stream on the I/O executor
  (#783/#793); bodies read lazily (#1029, fixes #989); WebSocket server and client (#814, #853, #855;
  `xRTServer.java:138-143`).
- **Streaming responses:** `Http1Response.prepare` sends `Transfer-Encoding: chunked` for a
  streaming body (`lib_xenia/src/main/x/xenia/Http1Response.x:47-51`), and the Dispatcher then calls
  `streamBodyBytes(r.body?.bodyReader())` (`Dispatcher.x:241-246`). The implementation
  (`javatools_bridge/src/main/x/_native/web/RequestInfoImpl.x:511-518`) reads
  `available.notLessThan(1Kib)` bytes and **ends the body at the first short read**
  (`final = chunk.size < chunkSize`). `@StreamingResponse` is documented for returning a `File` or
  `BinaryInput` (`web.x:278-294`). So it streams a file, not events: an SSE event of a few hundred
  bytes either waits for 1 KiB or ends the stream. The native layer can already write many
  non-final chunks (`xRTServer.java:1270-1300`, `setBodyBytes(context, bytes, final)`); what is
  missing is an Ecstasy API to push one event at a time, flush it, and learn that the client went
  away. No `text/event-stream` anywhere in the repository.
- **Binding and TLS:** `xenia.createServer` binds `IPv4Any` by default (`xenia.x:87`), always opens
  an HTTPS listener and makes a keystore in `tmpDir` under the password `"password"` when none is
  given (`xenia.x:117-142`). #1033 (open) asks for plain HTTP only; #999 was closed as not planned. A
  local MCP server must bind loopback explicitly and today still gets a TLS listener.
- **Auth:** `TokenAuthenticator` reads `Authorization: Bearer` (`web/security/TokenAuthenticator.x:87-89`);
  `lib_webauth` has `OAuthCredential` and a DB realm, no OAuth authorization-server metadata.
- **Sessions** are cookie-based (`SessionCookie.x`); MCP's session header would be the
  application's to manage *(other agent: confirm the header name and rules)*.

### 6.3 HTTP client

`web.HttpClient` over the injected `connector` (`runtime/NativeContainer.java:357-360`); the native
`xRTConnector` sends on the container's I/O executor (`scheduleIO` + `waitForIO`, the right async
pattern), but reads **the whole body into a byte array** (`BodyHandlers.ofByteArray()`,
`runtime/template/_native/web/xRTConnector.java:200-205`). An Ecstasy MCP client cannot read an SSE
response stream as it arrives.

### 6.4 lib_net

`Network`, `Socket`, `ServerSocket`, `NameService`, `IPAddress`, `Uri`, `UriTemplate`
(`lib_net/src/main/x/net/`, natives in `runtime/template/_native/net/`). Enough for a custom TCP
transport; nothing MCP needs beyond HTTP.

### 6.5 lib_cli, the console and stdin

- `Console` has two methods: `print(Object, suppressNewline)` and
  `String readLine(String prompt, Boolean suppressEcho)` (`lib_ecstasy/src/main/x/ecstasy/io/Console.x`).
- The native console (`runtime/template/_native/io/xTerminalConsole.java:122-158`): reads
  `System.in` through a `BufferedReader` synchronously on the calling fiber's thread (no
  `scheduleIO`), **returns `""` at end of input** (`sLine == null ? EMPTY_STRING`, `:137-139`), uses
  JLine on a terminal, and calls `System.exit(0)` on Ctrl-C there (`:153-155`). Output goes to
  `System.out` (`:231-236`).
- **No stderr** for Ecstasy code: no injection, no `Console` method (`git grep -i stderr` over
  `lib_*` finds nothing). The injectable resources are listed in `runtime/NativeContainer.java:305-395`:
  clocks, timer, `console`, random, file store and directories, networks, keystore, certificate
  manager, algorithms, `connector`, `server`, `linker`, `repository`, `compiler`, `injector`,
  `properties` (only `xvm.*` system properties, `:539-540`; no environment variables), `hash`.
- No logging API on master (POC PR #457, "not intended to merge"); libraries print with
  `console.print`: 16 times in lib_ecstasy, 16 in lib_xunit_engine, 5 in lib_xenia (e.g.
  `Dispatcher.x:218`, `:251`), 4 in lib_json. Each would corrupt a stdio transport's stdout.
- **lib_cli** (`lib_cli/src/main/x/cli.x`, `cli/Runner.x`): `@TerminalApp` on a module,
  `@Command("name", "description")` on methods, a catalog by reflection, parameters converted by
  type (`Destringable`, `Boolean`, nullable unions, `Runner.x:250-273`), prompts from the parameter's
  `@Desc` text or name, `@NoEcho`. This is the closest existing pattern to an MCP tool catalog.
- JIT: `console.readLine()` throws without a terminal (#867); the JIT is out of scope for now.

### 6.6 Async, services, reflection, and schemas from signatures

- **Async:** services (one fiber at a time, async calls), `@Future` with `thenDo`, `passTo`,
  `handle`, `whenComplete`, `or`, `orAny` (`lib_ecstasy/src/main/x/ecstasy/annotations/Future.x:150-391`),
  `Timer`, `Timeout`. Natives that do I/O use the container's `scheduleIO`/`waitForIO`
  (`xRTConnector.java:203-216`), so a non-blocking stdin is implementable the same way *(inferred)*.
- **Reflection:** `Method.params`, `requiredParamCount`; `Parameter.hasName()`,
  `defaultValue()`, `ParamType` (`ecstasy/reflect/Parameter.x:4-30`); `Type.form` and `relational()`
  for unions; annotations tested with `param.is(Desc)`; `Class.allocate` and `Struct` for
  reflection mappings. Enough to derive a JSON Schema for tool input from a method signature:
  names, types, required versus defaulted, nullable unions, enums, arrays, maps, and const classes
  through their fields *(inferred: no generator exists)*.
- **Descriptions do not come from doc comments at run time.** The compiler sets
  `Component.m_sDoc` (`asm/Component.java:2139-2147`, from `MethodDeclarationStatement.java:487`,
  `TypeCompositionStatement.java:589`), but nothing in `Component`'s assemble or disassemble writes
  it (`grep m_sDoc` finds only the field and its accessors), so `ComponentTemplate.doc`
  (`ecstasy/reflect/ComponentTemplate.x:138`) is null for a loaded `.xtc` *(inferred from the
  code)*. Tool and parameter descriptions must come from annotations, as lib_cli's `@Command` and
  `@Desc` do, unless the file format keeps docs (a format change: the version lock in
  `doc/xtc-bundle.md`).

### 6.7 Compiling and hosting Ecstasy from Ecstasy

The injected `compiler` (`ecstasy/lang/src/Compiler.x`: `setLibraryRepository`,
`setResultLocation`, `(Boolean success, String[] errors) compile(sources)`), `linker` and
`repository` let an Ecstasy program compile modules and run them in nested containers with chosen
injections (the platform's `HostManager` does, dirfilerepo.md R12). An Ecstasy MCP server could
offer "run this code in a sandboxed container", a capability most languages lack. The compiler API
returns errors as strings, with no ranges or codes.

---

## 7. Issues and PRs

**MCP / "model context":** none in issues, PRs or files (section 0).

**The xenia set, #989–#1033.** The range exists and mixes three things (listed with
`gh api …/issues`, every number from 989 to 1033):
- **xenia gaps from porting a strict-HTTP static server, tracked by #1000** (label `compator`):
  #989 (closed by PR #1029), #991 (closed, PR #1030), #992 and #993 (closed, not planned), #994 (open:
  the app's headers on the server's own answers), #995 (open: idle timeout and header size), #996
  (open: 304 with `Content-Length: 0`), #997 (closed), #998 (open: route every Host), #999 (closed, not
  planned: default keystore), #1014 (closed), #1032 (open: Jetty's error page shows the URI and Java
  exception), #1033 (open: plain HTTP only). PR #1016 (merged: secrets out of logs), PR #1017 (open:
  binding connection limits and the server's own answers).
- **headless tooling for a coding agent, tracked by #1013**: #1001–#1012, all closed except #1011
  (guide and llms.txt); PRs #1015, #1019, #1025, #1034, #1035 merged. #1013's own checklist is stale:
  it still shows most items unticked.
- unrelated: #990, #1018, #1020–#1024, #1026–#1028, #1031.

None of the xenia issues concerns SSE, streaming responses, or long-lived requests: those gaps are
unfiled.

**Other relevant open issues:** #883 (custom JSON property names), #867 (JIT `readLine`), #1113
(prints past every listener), #844 (`tool.Console` returns), #912 (runtime statics), #1074
(parallel compiles), #1011 (agent guide). Open PRs on the path: #891, #910, #911 (embedding stack),
#1058 (ErrorListener threading), #1127 (versioned copy), #1017 (xenia limits).

---

## 8. Reusable building blocks

Direction A:
1. `XtcLanguageServer` + `XdkAdapter` in-process, with a recording client (tests prove the pattern).
2. The headless recipe: pull diagnostics, `xtc/busy`, `xtc/build`, `xtc/run`, `xtc/tests`.
3. `Adapter` interface and its LSP4J-free models.
4. `EmbeddedRuns`, `RunWorkerProcess`, `TestProcess`: isolated, supervised, limited execution.
5. `DebugRuns` and `XtcDebugServer`: protocol-neutral debugging.
6. `lang/protocol` types: `BuildResponse`, `RunParams`, `TestEvent`, `ModuleTests`, `TestSelector`.
7. xunit's versioned JSON events; `xtc build --diagnostics json`; `JsonDiagnostics` (Java).
8. `ModuleCompiler` (no singleton), `ErrorListener.collecting`/`cancellable`/`tee`.
9. The `--dap` stdio pattern: `System.setOut(System.err)`, exit codes, stderr banner.
10. Jar distribution (release and snapshot assets, stable URLs), Java 25 discovery in VS Code.
11. `XtcFormatter`, `XtcProjectCreator`, `Disassembler`.
12. Bundled XDK sources (`ecstasy-library:`), `errors.properties`, `doc/llm/ecstasy-skill.md`.
13. Logging and the JSONL execution trace, `xtc/heapReport`.

Direction B:
1. lib_json `Doc`, `Parser.next()`, `Printer`, builders, `ReflectionMapping`.
2. lib_web/xenia annotation routing and JSON body binding; Jetty 12; chunked writes in the native layer.
3. lib_cli's reflective command catalog with `@Command` and `@Desc`.
4. Reflection on parameters (names, defaults, types, annotations).
5. Services and `@Future`; the natives' `scheduleIO`/`waitForIO`.
6. `TokenAuthenticator` (Bearer).
7. Injected `compiler`, `linker`, `repository`: sandboxed execution of generated code.
8. WebSocket server and client (a non-standard transport, if ever wanted).

---

## 9. Gaps, with sizes

S = a day or two, M = up to a week, L = more (the sizes of `~/parallel.md`).

Direction A:

| # | Gap | Size |
|---|---|---|
| A-1 | MCP transport in the jar: stdio, newline-delimited JSON-RPC (an SDK, or LSP4J's JSON handler with line framing); `--mcp` mode; initialize and capabilities | S/M |
| A-2 | Façade over an in-process `XtcLanguageServer`: recording client, roots → `workspaceFolders`, position and URI conversion, result shaping for agents (excerpts, truncation) | M |
| A-3 | File changes without a client watcher: `WatchService` or snapshot diff per call; `didChangeWatchedFiles` for the façade's own writes | S/M |
| A-4 | Tool set of 5.1 (diagnostics, build, run, tests, symbols, describe, definition, references, outline, hierarchy, format, status) with JSON Schemas | M |
| A-5 | Run and test tools that wait, bound and summarize output; progress notifications; stop on cancel | S/M |
| A-6 | Name-based type query (`members_of`, `describe_type`) that LSP lacks | M |
| A-7 | Edit tools: rename and quick fixes as edits, applied or returned; the decision | M |
| A-8 | Resources: XDK sources, docs, `errors.properties`; prompt from #1011 | S |
| A-9 | Priority class for MCP work in `XdkAdapter`'s single lane, or the façade's own serialization | S/M |
| A-10 | Tests: an MCP stdio test of the packaged jar, as `compilerStdioTest` does for LSP | S/M |
| A-11 | Docs: the server README's "Clients without an editor" gets an MCP section; client configuration examples | S |
| A-12 | Editor registration (VS Code MCP server definition, IntelliJ MCP), if wanted | S each *(other agent: API facts)* |
| A-13 | Debugging tools over `DebugRuns` (breakpoints, stack, variables, evaluate) | L |
| A-14 | Streamable HTTP transport for several clients: auth, origin checks, per-client roots, lane arbitration | M/L |
| A-15 | A second compile lane (parallel.md P3.2), after P2.7 | M (planned) |

Direction B:

| # | Gap | Size |
|---|---|---|
| B-1 | JSON-RPC 2.0 library in Ecstasy: messages, ids, errors, notifications, dispatch, cancellation | M |
| B-2 | MCP protocol library: lifecycle, capabilities, tools, resources, prompts, logging, progress, pagination | M/L |
| B-3 | `@Tool`/`@Resource`/`@Prompt` catalog by reflection, as lib_cli and xenia do; JSON args → `Tuple` → invoke | M |
| B-4 | JSON Schema from signatures and types (input; output for structured results) | M |
| B-5 | Descriptions: annotations now; doc comments only if the `.xtc` format keeps them | S (annotations) / L (format) |
| B-6 | stdin that reports end of input and does not block the service's thread (`scheduleIO`), a byte or line stream API | S/M (needs an API decision by Cam and Gene) |
| B-7 | stderr for Ecstasy code (an injection or a `Console` method) | S/M (API decision) |
| B-8 | A logging API that a stdio program can route to stderr or to MCP notifications (#457 is only a POC); libraries' `console.print` calls audited | M |
| B-9 | SSE in xenia: a push-style event-stream response (write, flush, keepalive, client-gone detection); fix `streamBodyBytes` ending at a short read | M |
| B-10 | Plain HTTP on loopback without a TLS listener or keystore (#1033) | S/M |
| B-11 | HTTP client that streams a response body (SSE client) | M |
| B-12 | Process spawning for a stdio MCP client (no API exists; a security-model question for containers) | L |
| B-13 | Custom JSON property names (#883) or hand mappings for `$schema`-style keys | S/M |
| B-14 | Structured diagnostics from the Ecstasy `Compiler` API (strings today) | M |
| B-15 | OAuth authorization for remote HTTP servers | L (optional for local servers) |

---

## 10. Risks

- **One lane, shared with the editor.** An MCP mode inside an editor's server competes with editing;
  a separate MCP process doubles memory. Until P2.7 and P3.2 land, a long build blocks every query
  in the same process.
- **Stdout corruption.** Any `System.out` print in javatools or the runtime (#1113, including
  `runtime/Utils.java:376`) or any Ecstasy `console.print` in a library breaks a stdio transport.
  For A, redirecting `System.out` to stderr covers the server's JVM, and programs run in workers;
  for B there is no such escape inside Ecstasy until B-7.
- **The disk is the truth for agents.** The server's design assumes a client watcher and overlays;
  missed new or deleted files give stale answers that look right.
- **Behavior drift if A2 is taken over A1.** The document lifecycle, publication and pull caching
  in `XtcTextDocumentService` are hard won (see the playbooks); a second orchestration would drift.
- **`internal` coupling.** A1 makes MCP code depend on many internals of one module; refactors of
  the server move it too, which is acceptable only because it lives in the same module and test
  suite.
- **Protocol churn.** The `xtc/` messages other than the five the README names change with the
  editors; the façade should call Kotlin methods, not wire messages, and keep its own stable tool
  surface. The MCP spec itself moves *(other agent)*.
- **Request timeouts.** Agents' clients time out on long tool calls; builds of the XDK's own graph and
  long runs need progress notifications or an asynchronous "start, then poll" shape.
- **Runtime maturity for B.** Ecstasy-native servers rely on xenia's open gaps (#994–#998, #1032,
  #1033), console semantics that cannot express EOF, and an HTTP client without streaming. The JIT
  is out of scope (#867), so B runs on the interpreter.
- **Security.** Tools that build and run code execute arbitrary programs; workers isolate crashes and
  hangs, not file or network access. An Ecstasy-native sandbox through nested containers is a
  strength, but it is the B track's, not A's.
- **Repository ownership.** Any design that caches loaded modules across MCP requests in one JVM
  meets dirfilerepo.md's ownership gap; A1 inherits the language server's fresh-repository-per-attempt
  pattern and its cost.
- **Sequencing with open PRs.** #891, #910 and #911 change `XdkAdapter` and the embedding API; #1058
  changes repository constructors. A1 should build on `xtc/build` and the `Adapter` methods, which
  those PRs keep.

---

## 11. Appendix: how this was checked

- Worktree `.claude/worktrees/mcp-survey`, detached at `origin/master` eaa839b003; removed afterwards.
- Read: `AGENTS.md`, `~/parallel.md` (whole), `~/dirfilerepo.md` (sections 0, 1.1–1.2, 3.4, 4, risks),
  `lang/README.md`, `lang/lsp-server/README.md`, `lang/doc/configuration.md` (memory),
  `doc/xtc-cli.md` (build, run, test), `lib_xunit/README.md` (reporting), `javatools/lsp-compiler.md`
  (outline), and the source files cited above.
- Searches: `git grep -i` for MCP, model context, JSON-RPC, `text/event-stream`, stderr, process
  spawning, `System.out`/`System.err` by package, `console.print` by library; `gh search issues` and
  `gh search prs` on xtclang/xvm for MCP, model context protocol, SSE, server-sent, streaming,
  chunked, stdin, readLine, Console, JSON schema, websocket, HttpClient, agent, llms.txt; `gh issue
  view` for #883, #844, #867, #999, #1000, #1011, #1013, #1033, #1074, #1113 and #912; `gh api` for
  every number from 989 to 1033.
- Counts: `internal` top-level declarations in `lsp-server` main sources by `grep '^internal '`
  (241) against public top-level types (82).
