# Full MCP support for Ecstasy: what it means, what it takes, and how to get there

Status: 2026-12-27. A1, A2.1 to A2.3, A2.5 to A2.11, A3.3 and A3.5 are done on the
`lagergren/mcp` branch; A2.4 is parked. The task list below is ticked as the work lands, and [`remaining.md`](remaining.md)
collects the refinements and limits found on the way. The 2026-07-28 specification is kept as
[`spec/mcp-2026-07-28.md`](spec/mcp-2026-07-28.md). The plan was written on 2026-12-24, before any
of it was built, and rests on two research notes of that day: **the spec note** ([`notes/spec-note.md`](notes/spec-note.md):
the Model Context Protocol, MCP, as of the 2026-07-28 revision; the Java and Kotlin SDKs; the
conformance suite; prior art; proposed tiers) and **the codebase note**
([`notes/codebase-note.md`](notes/codebase-note.md): a survey of xtclang/xvm `origin/master` at
eaa839b003: the language server, the debug adapter, the run workers, the CLI tools, lib_json, lib_web
and xenia, lib_cli).

Paths are relative to the xvm root; `lsp/` means `lang/lsp-server/src/main/kotlin/org/xvm/lsp/` and
`runtime/` means `javatools/src/main/java/org/xvm/runtime/`. Claims the notes could not confirm keep
their marks: **[unverified]** for outside facts, *(inferred)* for facts read from code but not run.
Section 7.2 lists where the notes disagree or leave a question open, and which this plan resolves.

Contents:
1. Summary
2. What "full MCP support" means for Ecstasy
3. The quick win before any MCP code
4. Direction A: an MCP server for the toolchain
5. Direction B: Ecstasy programs as MCP servers and clients
6. Roadmap and task list
7. Decisions, open questions and risks
8. Sources

---

## 1. Summary

**Recommendation: direction A.** Direction B is parked, as a future project of its own (decided
2026-12-27): nothing in A needs it, and it waits on runtime API decisions.
- **Where.** A third mode of the language server's self-contained jar, `--mcp`, beside `--dap` and the
  formatter. It drives an in-process `XtcLanguageServer` through a recording client, as the server's
  tests do, so agents get the editors' answers from the jar we already publish.
- **Eras.** Both protocol eras on stdio from the first PR: the stateless 2026-07-28 revision and the
  2025-11-25 handshake. Claude Code probes and falls back; the Inspector and most SDK clients still
  default to the handshake.
- **Protocol layer.** Our own thin layer over Gson for the minimum tier: no new dependency, and one
  stream serves both eras, which the Java SDK cannot do in one server. Seams keep transport, envelope
  and result building apart, so the Java SDK's modern server can take over if HTTP, multi round-trip
  requests (MRTR) and conformance cost more than it would. HTTP and conformance did not (D3, taken
  again at A2.8).
- **Tools.** Symbol-addressed tools, 20 of the 22 on by default; the debugger's two are opt-in (4.3).

**Direction B, parked,** is lib_mcp, so that Ecstasy programs can be MCP servers or clients. Its stdio transport
waits on a stdin that reports end of input and on a stderr, both runtime API decisions; HTTP waits on
push-style streaming in xenia; a stdio client waits on process spawning. Its JSON-RPC, protocol,
catalog and schema code can start now against in-memory streams.

**Host-neutral.** The server speaks MCP and nothing else. It reads no host's environment variables,
assumes no host's limits, and every host starts it with the same command line. Anything host-specific,
such as registration, a plugin or skills, is packaging, with one item per host (A1.9, A2.9 to A2.11).
The Claude Code plugin over Claude Code's LSP support (0.1) is one such item. It is not MCP, and no
step of the MCP path waits on it.

**First three steps:**
1. **Phase 0:** the LSP plugin and skill, the tracking issue, decisions D1 to D3 (direction, eras, SDK). S.
2. **A1.1 to A1.3:** the protocol layer, the `--mcp` mode, file-change snapshots before each tool call.
   M, S, S/M.
3. **A1.4 to A1.8:** the ten tools, output caps and instructions, a stdio test of the packaged jar in
   both eras, an Inspector smoke test in CI. M, M, S, S/M, S.

**Rough size** for one engineer (S a day or two, M up to a week, L more), inferred from the codebase
note's sizes, not measured: Phase 0 about a week; A minimum 5 to 6 weeks; A solid about 2 months more;
A full about 2 months more (the debugger is the L); B's runtime prerequisites about 2 months (process
spawning is L); B's library to full 3 to 4 months. **Both to full: about a person-year, or six months
with two people.**

---

## 2. What "full MCP support" means for Ecstasy

Two directions, independent except that A's experience should shape B's tool catalog:
- **(A)** an MCP server for the Ecstasy toolchain, so that AI agents can write, build, run, test and
  navigate Ecstasy code;
- **(B)** Ecstasy-native MCP: libraries so that Ecstasy programs can be MCP servers or clients.

Nothing named MCP exists in the repository, its issues or its PRs (codebase note, section 0). The
groundwork for A does exist: the headless-tooling work tracked by #1013 (children #1001 to #1012, all
closed except #1011).

### 2.1 Direction A tiers

| | Minimum | Solid | Full |
|---|---|---|---|
| Transport | stdio | plus Streamable HTTP (modern), loopback only | plus legacy Streamable HTTP, or an explicit decision to stay modern-only; an attached mode that sees the editor's buffers |
| Protocol eras | dual-era on stdio: 2026-07-28 and 2025-11-25 | the same, on HTTP too (A3.4) | the same |
| Capabilities | `tools` | plus `resources` with templates, `completions`, `prompts` | plus MRTR (elicitation), the Tasks extension, `listChanged` and `subscribe` once a resource changes (A3.9), optionally the Skills extension |
| Tools | 10 default: status, diagnostics, search, describe, references, outline, build, test, run, docs | plus edit (rename, fix, format), explore (hierarchies, implementations, inferred types, members), project (snippet check, new project, disassemble); `structuredContent` with `outputSchema` | plus debugging over `DebugRuns`; long builds and tests as tasks |
| Utilities | progress, cancellation, caching hints on `server/discover` and `tools/list`, deterministic tool order, server instructions | plus pagination, if a list outgrows one page | plus `subscriptions/listen` (A3.9) |
| Workspace | from arguments, else the working directory; an optional folder or path on each call | several roots | the editor's open buffers (attached mode) |
| Validation | our own unit and packaged-jar tests; Inspector CLI in both eras | the official conformance suite on the required 2026-07-28 server scenarios other than MRTR, run against a fixture server on our layer | 100% of the required 2026-07-28 scenarios, plus the legacy set if A3.4 keeps legacy HTTP |
| Hosts | configuration snippets for Claude Code, VS Code (Copilot), Cursor, Codex, Gemini CLI, JetBrains AI Assistant and others | a VS Code server definition provider, the Claude Code plugin with MCP, LSP and skills, IntelliJ tools in JetBrains' MCP server | an OCI or MCPB listing in the MCP Registry |

### 2.2 Direction B tiers (parked)

| | Minimum | Solid | Full |
|---|---|---|---|
| Runtime | stdin with end of input; stderr; no library prints to stdout | xenia push-style SSE responses; plain HTTP on loopback (#1033) | a streaming HTTP client; process spawning |
| Library | JSON-RPC 2.0; modern envelope, `server/discover`, the legacy handshake on stdio; tools from annotated methods with JSON Schema generated from their signatures; progress; cancellation | Streamable HTTP over xenia with Origin checks; resources, prompts, completion, pagination, caching hints | MRTR with an integrity-protected `requestState`; the client side (HTTP, then stdio); the Tasks extension; optionally an OAuth resource server |
| Validation | xunit tests against in-memory streams; Inspector CLI over stdio | conformance server scenarios other than MRTR, against an Ecstasy fixture server | 100% of server and client scenarios: what the SDK tiers call Tier 1 |

"Full" for B is a Tier 1-equivalent SDK (spec note 1.14), which is a large target. Solid is enough for
Ecstasy services to expose tools to agents.

### 2.3 Which protocol revision or revisions to implement

**The situation** (spec note, sections 0, 1.2 and 1.4):
- **Legacy (2025-11-25 and earlier):** an `initialize`/`initialized` handshake, `ping`,
  `logging/setLevel`; on HTTP, sessions (`MCP-Session-Id`), a GET stream and resumability; requests
  from server to client (`roots/list`, `sampling/createMessage`, `elicitation/create`).
- **Modern (2026-07-28, current):** no handshake, every request carries
  `io.modelcontextprotocol/protocolVersion` and `clientCapabilities` in `_meta`; `server/discover` is
  required and every result carries `resultType`; MRTR replaces server requests and
  `subscriptions/listen` the GET stream; caching hints (`ttlMs`, `cacheScope`) are required on
  discover, lists and reads; roots, sampling and logging are deprecated; Tasks became an extension.
- **Next:** 2027-03-30, whose roadmap names a new tool-result shape, "HTTP over stdio" and progressive
  discovery of tools.

| Client | What it speaks | Source (spec note) |
|---|---|---|
| Claude Code (TS SDK 2.x, v2.1.323 on) | probes with `server/discover` on stdio, falls back to the handshake; `MCP_PROTOCOL_NEGOTIATION=auto\|legacy`; may skip probing a stdio server for 7 days after it exits when asked | 3.1 |
| MCP Inspector (2.20.0) | legacy by default (no probe); `auto` or `modern` per server | 1.15 |
| TS SDK v2 clients | legacy by default, no probe; servers are dual-era by default | 1.4 |
| Kotlin SDK client | `VersionNegotiationMode` Legacy by default; Auto and Pin exist | 2 |
| Java SDK | a legacy client and a separate modern client | 2 |
| VS Code Copilot harness | not stated in the notes **[open]** | 3.1 |
| JetBrains AI Assistant, JetBrains' MCP server | not determined **[unverified]** | 3.1, 3.2 |
| Conformance suite v0.2.0 | `--spec-version` from 2025-03-26 to 2026-07-28; frozen `--requirements 2026-07-28` | 1.14 |

**What this means for us:**
- **stdio: dual-era from the first PR.** A request whose `_meta` names 2026-07-28 is served
  statelessly; `initialize` selects legacy semantics for the process; the spec lets one server do both
  at once (1.4). For a tools-only server the eras differ only in the envelope and three lifecycle
  methods (`initialize`, `initialized`, `ping`), not in the tool handlers, so this costs little. Legacy
  means 2025-11-25; whether to also accept 2025-06-18 (the first with structured tool output) is an S
  detail of A1.1.
- **Never silent.** A silent stdio server stalls a client's probe (1.4, 1.15). Answer
  `server/discover` and `initialize` at once, before discovery or compiling; never exit on an unknown
  method.
- **HTTP: modern only at first.** Legacy Streamable HTTP needs sessions, a GET stream and resumability,
  a chunk of work for clients that are moving to modern anyway. A3.4 added it on 2026-12-28, as Codex needs it:
  with a session's ID, and without the GET stream and resumability, which the legacy revisions let a server leave out.
- **No deprecated features:** no roots (arguments instead), no sampling, no logging notifications
  (logs go to stderr, the spec's own migration advice, 1.6).
- **Keep the parts apart for 2027-03-30.** Transport, envelope and result building stay separate from
  the tool catalog, so a new result shape or an HTTP-over-stdio binding is a local change.
- **Direction B** follows the same policy: modern first, the legacy handshake on stdio as an addition.

---

## 3. The quick win before any MCP code

### 3.1 What exists today for an agent

The codebase note (sections 2.1 and 2.9) and #1013 describe an agent workflow that works now:

| Need | Today |
|---|---|
| Every diagnostic, and knowing analysis is done | The language server's headless recipe (`lang/lsp-server/README.md`, "Clients without an editor", #1004). `initialize` with pull diagnostics, then `workspace/diagnostic`, then `xtc/busy` = 0. Requires an LSP client |
| Build | `xtc build --diagnostics json` writes one JSON document on stdout (#1005); or `xtc/build` through the server |
| Test | `xtc test -I xvm.xunit.report=json` writes one `##xunit {json}` line per event (#756) |
| Format | `java -cp … org.xvm.lsp.cli.XtcFormatter --check\|--write` (#1006) |
| Debug | `java -jar lsp-server-all.jar --dap` over stdio, attach only (#1012) |
| Writing Ecstasy | `doc/llm/ecstasy-skill.md`, which mixes idioms with XDK-build notes; the guide and `llms.txt` are #1011 (open) |
| Getting the server | `lsp-server-all.jar` at stable release and snapshot URLs (#1001); needs Java 25 |

**What it gives:** an agent with a shell can build, test and format with machine-readable output,
against a pinned XDK and with no Gradle: #1013's client, which "may write only inside its project and
a temporary folder".

**What it lacks:** semantic navigation without an LSP client; warm state (every `xtc build` compiles
cold); one output shape (each tool has its own, and a run has no JSON outcome beyond its exit code);
and instructions on how to work with Ecstasy, apart from a skill the agent must be given.

### 3.2 The Claude Code LSP plugin route

Claude Code can use a language server directly. A plugin's `.lsp.json` (or `lspServers`) entry gives
`command`, `args`, the required `extensionToLanguage`, `initializationOptions`, `settings`,
`workspaceFolder`, timeouts, restart policy and `diagnostics` (push after edits, on by default).
Claude then gets a read-only `LSP` tool (definition, references, type info, file symbols, workspace
symbol search, implementations, call hierarchy) and diagnostics after its own edits (spec note 3.5).
JetBrains offers its Kotlin language server to Claude Code the same way (spec note 3.3). For Ecstasy
this reuses `lang/lsp-server` unchanged.

Sketch, illustrative only (the exact shape is in the plugins reference):

```json
{
  "ecstasy": {
    "command": "java",
    "args": ["-Xmx512m", "-jar", "<plugin dir>/server/lsp-server-all.jar"],
    "extensionToLanguage": { ".x": "ecstasy" }
  }
}
```

**What it gives:** the server's navigation and its diagnostics after every edit, XDK symbols included,
for the cost of a plugin manifest. The same plugin can ship `doc/llm/ecstasy-skill.md`, and later the
#1011 guide, as skills.

**What it lacks:**
- **Writes:** no rename, code actions or formatting; the tool is read-only.
- **Build, test and run:** the agent still shells out to `xtc`.
- **Addressing:** positions, which gopls found models get wrong (spec note 3.3); whether Claude Code's
  LSP tool also takes names is **[unverified]**.
- **Reach:** plugin language servers do not run in cloud sessions, and other hosts (Copilot, Cursor)
  need MCP or their own LSP support.

**Checked in Phase 0.1** (its answers are in 6.2; the XDK of a folder without Gradle is still open):
- Does Claude Code's LSP client send `didOpen`/`didChange` for the files it edits, and
  `workspace/didChangeWatchedFiles` for created and deleted ones? The server has no watcher, so without
  them it may miss new and deleted files (codebase note 2.1).
- Does it take pushed diagnostics, which the server also sends? How does it answer the server's
  requests to a client, such as `workspace/configuration` and progress creation?
- How does a folder without Gradle name its XDK through `initializationOptions.xtcServer` (#1003, #1025)?

The plugin stays useful after MCP lands: Claude Code uses both routes together, LSP for diagnostics
after edits and MCP for build, test, run and writes.

---

## 4. Direction A: an MCP server for the toolchain

### 4.1 Where it lives

The codebase note weighs six options (its section 3). The spec note adds gopls' two modes: detached
(`gopls mcp` on stdio, saved files only), which is A1, and attached (HTTP sharing the editor's LSP
session, unsaved buffers included), which is A6.

| Option | For | Against | Verdict |
|---|---|---|---|
| **A1** `--mcp` in the lsp-server jar: package `org.xvm.lsp.mcp`, an in-process `XtcLanguageServer` with a recording `XtcClientProtocol`, as `XdkLibrarySymbolsTest.kt:91` and `ServerMemoryProbe.kt:201` do | Everything already built and tested is reused: discovery, overlays, the compile queue, pull diagnostics, rename proofs, `EmbeddedRuns` and its workers, `DebugSessions`, the formatter, XDK sources, logs and trace, the release channel. It behaves as the editors do by construction. The `--dap` precedent (`XtcLanguageServerLauncher.kt:174-178`) | Depends on many `internal` declarations of one module, which is acceptable inside the same module and test suite. A separate process beside an editor doubles memory | **Do this** |
| A2 The same package, driving `XdkAdapter` directly | Faster for a few hot tools | Re-does the document lifecycle, versioning and pull caching that `XtcTextDocumentService` (3,272 lines) and `XtcLanguageServer` (1,996) already do, and would drift from the editors | Only later, per tool, if measured |
| A3 A new `lang/mcp-server` module | A clean module boundary | 241 top-level `internal` declarations stand in the way (`EmbeddedRuns`, `DebugSessions`, `XdkLibraries`, `RunWorkerProcess`, `XdkBuild`); a second fat jar | No |
| A4 A bridge process that spawns the jar and speaks LSP to it | The server stays unchanged; the documented headless recipe | Two processes, a full LSP client to write, and translation; A1 does the same in process | Only as a stopgap; existing bridges such as mcp-language-server (spec note 3.4) can do it today with no work of ours |
| A5 `xtc mcp` in javatools | Ships in the XDK itself; `ModuleCompiler`, `JsonDiagnostics`, the runners | No navigation: hover, definition, references, symbols and rename exist only in Kotlin. An in-process run sets interpreter statics and writes to stdout | No; at most a launcher that execs the jar (4.10) |
| A6 A second endpoint on an editor's running server | Warm state, unsaved buffers, no second JVM or core | A listener with local authentication; several clients on one compile lane; the lifecycle belongs to LSP4IJ or vscode-languageclient | Later (A3.5); in IntelliJ, JetBrains' MCP server gives this route through an `McpToolset` (4.9) |

A1's façade, refined from the codebase note's sketch to fit the modern, stateless protocol:
- **Start-up.** `"--mcp" -> exitProcess(mcpServer(args.drop(1)))`. Before anything prints, keep
  `FileOutputStream(FileDescriptor.out)` as the protocol stream and call `System.setOut(System.err)`,
  as `debugAdapter` does (`lsp/cli/StdioDebugAdapter.kt:38-41`).
- **When to build the server.** The codebase note builds it on MCP `initialize`, which the modern
  protocol lacks. So the façade builds it **at process start**, calls LSP `initialize` with the roots of
  4.8 and the pull-diagnostic capability, and starts discovery in the background.
- **Client stub.** It turns `publishDiagnostics`, `xtc/runOutput`, `xtc/testEvent`, `xtc/runExited`
  and progress into tool results and progress notifications, sends `window/logMessage` to stderr, and
  answers `workspace/configuration` from the command line. `EmbeddedRuns` reaches it through
  `(client() as? XtcClientProtocol)` (`EmbeddedRuns.kt:181-192`), the one coupling to satisfy.
- **Calls** go to Kotlin methods of `XtcLanguageServer` and its services, not wire messages: the `xtc/`
  messages beyond the README's five change with the editors.
- **Generic logic goes in the servers.** What another client could use too, such as a query by name
  (gap A-6) or a member list, goes into the language server or the debug adapter, with its tests
  there, as a method of their services or an `xtc/` request. The façade only adapts it into tools.

### 4.2 SDK choice

| | Java SDK | Kotlin SDK | Our own layer |
|---|---|---|---|
| Tier, version | Tier 2; v2.2.1 (2026-12-10), modern server since 2.2.0 | Tier 3; 0.17.0 (2026-12-22) | n/a |
| Both eras on one stdio stream | **No.** The modern server rejects `initialize`; legacy clients need the separate legacy server, so we would write the demultiplexer ourselves **[open: whether the two can share one stream]** | **Yes**, one server serves both lifecycles | **Yes**, one dispatcher |
| MRTR on the modern path | Yes, with an HMAC `requestState` codec | **No**: sampling, elicitation, roots, subscriptions, ping, logging and tasks fail with `-32601` on a modern connection | Ours to write (A3.1) |
| Conformance | The modern server passes all 37 required 2026-07-28 scenarios | Not stated | 25 of the 37: all 23 without MRTR, 2 of the 14 with it (A2.8) |
| Dependencies added to the jar | Reactor, Jackson 3 by default (2 pluggable), SLF4J; the exact set **[unverified]** | kotlinx-coroutines, kotlinx.serialization, Ktor for HTTP; the exact set **[unverified]** | None: Gson 2.15.0 is already in the jar |
| Fit with lsp-server | Java API in a Kotlin module; the reactive core sits beside LSP4J's `CompletableFuture`s and virtual threads | Kotlin, but lsp-server uses no coroutines today (no `kotlinx.coroutines` in its main sources) | Same style as `RunWorker`'s line-JSON over Gson (`lsp/run/RunWorker.kt`) |
| API stability | The modern API "may still change in minor releases until 3.0" | 0.x | Ours |
| License | MIT | Apache-2.0 badge, LICENSE text describes an MIT→Apache transition **[open]** | Ours |
| Following the spec | Tier 2: new features within 6 months | No commitment | Ours: the 2027-03-30 revision is our work |

**Kotlin 2.3.** The Kotlin SDK needs Kotlin 2.3 as of 0.17.0. The repository builds lang with Kotlin
2.5.0 (`gradle/libs.versions.toml:62`), and lsp-server pins no API version. The IntelliJ plugin pins
`apiVersion` 2.4 because it runs on the IDE's stdlib (`lang/intellij-plugin/build.gradle.kts:1366`).
The floor is met everywhere, so it is not the obstacle. The obstacles are Tier 3, no MRTR on the
modern path, the license wording, and coroutines plus Ktor in a jar that uses neither.
kotlinx.serialization 1.13.0 is in the catalog, used only by `lang/dsl`.

**Framing.** MCP's stdio is newline-delimited JSON-RPC with no embedded newlines (the spec note
confirms what the codebase note asked); LSP4J frames with `Content-Length` (codebase note 2.6). Our own
layer could use **LSP4J's `jsonrpc` with a line `MessageProducer` and `MessageConsumer`** (S), but its
endpoint machinery is shaped for LSP (`$/cancelRequest` where MCP has `notifications/cancelled` with a
`requestId`; Gson adapters for LSP types), and a modern server never sends requests, so its outgoing
correlation buys nothing. **Plain Gson** (a line reader, one serialized writer, dispatch on virtual
threads) is the run worker's pattern and the smaller of the two.

**Recommendation (D3):**
- **A1: our own layer on plain Gson:** transport, dispatcher, era envelope (legacy handshake or modern
  `_meta`), result builders, and a catalog of tools as plain Kotlin functions over the façade.
- **A2: revisited at A2.8 (2026-12-26): our own layer stays.** Measured on the SDK's 2.2.1 jars, and
  not by a prototype behind the catalog, as these settle it:
  - It adds 14 jars of 6.7 MB (Jackson 3, Reactor, a JSON Schema validator) to a jar of 38.6 MB.
  - Its server's HTTP transport is a servlet, so it needs a servlet container as well, where ours
    runs on the JDK's `HttpServer`.
  - Its modern and its legacy stdio transports are two classes, so the dispatcher that serves both
    eras on one stream stays ours. What it would replace is mostly `McpHttp`, 231 lines.
  - Conformance is no longer a difference, but for MRTR, which it has and ours lacks. Take the
    decision again only if A3.1 turns out large.
- **The Kotlin SDK: not now;** look again if it reaches Tier 2 with MRTR. Any SDK adopted is pinned in
  the catalog, and its upstream gaps get rows in #741.

### 4.3 The tool catalog

Prior art converges on a few symbol-level tools (spec note 3.3, 3.4, 3.9). gopls ships 8 by default
and turned off position-based references because "models tend to get [locations] wrong", and its
token-heavy context tool. Serena avoids line numbers; JetBrains hides tools behind a router. Claude
Code loads only tool names up front, cuts descriptions at 4,096 characters, warns at 10,000 tokens of
output, cuts at 25,000 and saves text over 50,000 characters to a file.

**Addressing.** Tools take a **symbol**: a qualified name such as `collections.HashMap.put` in module
`ecstasy.xtclang.org`, with parameter types for an overload; `path:line:column` is the fallback. Every
result names symbols in the form the other tools accept, with `path:line` beside them. Names resolve
through workspace symbols and `findLibrarySymbols` with an exact-match filter; the `Adapter` has no
query by name (gap A-6, M), so a type's full member list comes in A2.3. The exact spelling follows what
workspace symbols already report, decided in A1.4: the module-colon form that #1155 gives their
containers, `ecstasy:maps.Map.getOrDefault`, which the language server's own query of the symbols (`XtcLanguageServer.symbols`) returns and,
with `exact`, finds again, also by any end of it that starts after a dot or the colon
(`Map.getOrDefault`).

**Default tools** (the ten of A1; the three that edit came with A2.2). The prefix `xtc_` keeps names clear in hosts that merge several servers'
tools, as gopls' `go_` does.

| Tool | Input | Backed by | Hints | Output |
|---|---|---|---|---|
| `xtc_status` | — | `xtc/healthCheck`, `xtc/languageServiceStatus`, `xtc/busy`, `serverInfo` with the bundled XDK commit (#1002) | read-only | version, XDK commit, roots, modules found, busy or idle |
| `xtc_diagnostics` | `paths?`, `severity?` (default errors and warnings), `limit?` | `workspace/diagnostic` once `xtc/busy` is 0 | read-only | by file: `line:col`, code, message, a one-line excerpt; totals; what was cut and how to narrow |
| `xtc_search` | `query`, `kind?`, `scope?` (workspace, libraries, all), `limit?` | `workspace/symbol`'s search, with qualified names (`symbols`) | read-only | symbol, kind, `path:line` |
| `xtc_describe` | `symbol` | `symbols` with `exact`, hover at the declaration's name, its source on disk | read-only | signature, doc comment, declared type, a bounded source excerpt; each overload |
| `xtc_references` | `symbol`, `at?` (an overload's `path:line`), `limit?` | `symbols` with `exact`, references at the declaration's name | read-only | grouped by file, one line each |
| `xtc_outline` | `path` (a file or folder) or `module`, `depth?` | a workspace pull, then document symbols; `xtc/compilerSourceModules` | read-only | a tree to a given depth |
| `xtc_build` | `folder?` or `module?` | `xtc/build` (`BuildResponse`) | writes no file, as the build stays in memory; idempotent | per-module outcome, diagnostics summary; progress while building |
| `xtc_test` | `module?`, `selectors?` (class, group, package, test) | `xtc/tests`; `xtc/run` with tests; `xtc/testEvent` (xunit's JSON, #756) | runs code | counts; each failure with message and location; progress |
| `xtc_run` | `module`, `method?`, `args?`, `input?`, `wait?`; or `runId` with `action` (output, input, stop) | `xtc/run`, `xtc/runInput`, `xtc/stopRun`, `xtc/runOutput`, `xtc/runExited` | runs code, open world | exit code and the head and tail of the output; or a `runId` with its lifetime stated, if still running |
| `xtc_docs` | `topic?`, `query?`, `code?` | `doc/x.md`, `doc/bnf.x`, `doc/xtc-cli.md`, the user guide, the skill and #1011's guide; `errors.properties` (366 codes) for a diagnostic code | read-only | a bounded section |

**Opt-in groups** (`--mcp-tools=edit,explore,project`, A2):
- **edit:** `xtc_rename(symbol, newName)` through `xtc/rename` (checked by recompiling; moves files),
  `xtc_fix(path, line?, code?)` through code actions (imports, missing methods, extract, inline, safe
  delete), `xtc_format(paths, check?)` through `XtcFormatter`. Writing to disk or returning edits is
  D4; the recommendation is to write and return a summary diff, since agents edit on disk anyway.
- **explore:** `xtc_hierarchy(symbol, direction)` (type and call), `xtc_implementations(symbol)`,
  `xtc_members(type)` (A-6), `xtc_inferred_types(path, lines)` (inlay hints).
- **project:** `xtc_check_snippet(source)` (`ModuleCompiler.compile(String, …)`),
  `xtc_new_project(kind, name)` (`XtcProjectCreator`), `xtc_disassemble(module)`.
- **debug** (A3.3): `xtc_debug(module, tests?, breakpoints?, exceptions?, wait?)`, then `debugId` with
  `action`; `xtc_evaluate(debugId, expressions?, frame?, run?)`.

**How many are on.** 20 of the 22 tools are on by default since 2026-12-27; the two of `debug` are off until
the user turns them on. Until then `explore` and `project` were off too. Their definitions, measured 2026-12-27 as the characters of their JSON
divided by 4:

| On by default | Tools | Tokens in the agent's context |
|---|---|---|
| the tools without a group | 13 | about 4,600 |
| and `explore` | 17 | about 6,000 |
| and `project`, the default | 20 | about 6,800 |
| and `debug`, so all | 22 | about 7,900 |

- **For turning all on.** Nobody turns on a tool they do not know of, and an agent cannot tell the user
  that one is off, nor which group has it. Without them it falls back to text search and guesses, which
  the tools are there to replace. JetBrains' server turns on every tool by default, so our filter and
  settings page could go. Six of the nine only read.
- **For leaving some off.** A definition takes room whether used or not, beside the tools of the editor
  and of other servers: Copilot's Local agent starts grouping tools at 64 and takes at most 128. More
  tools with near meanings (`xtc_describe` and `xtc_members`, `xtc_run` and `xtc_debug`) make a wrong
  choice likelier.
- **What does not decide it.** Safety: `xtc_run`, `xtc_test` and `xtc_rename` are on, and already run code
  or write files. Room, in a host that loads a definition only when a search finds it, which not all do.

**A trial, 2026-12-27.** Claude Code with Sonnet 5.6, its file tools and ours but no shell, and every
definition in the context, on a workspace of three small modules; each task twice with each set:

| | 13 tools | 20 | 22 |
|---|---|---|---|
| Right answers, of 10 | 9 | 10 | 10 |
| Tool calls | 91 | 59 | 53 |
| Tokens read, mostly from the cache | 888,000 | 667,000 | 646,000 |
| Tokens written | 16,400 | 8,800 | 8,300 |
| Calls that failed | 0 | 0 | 0 |

- **Where the groups answer the question,** the types that `val` infers and whether a snippet compiles, 13
  tools took 53 calls and the other sets 19 and 18. To find out, the agent wrote probes into the
  workspace's own sources and took them out again, in three of the four runs. The fourth guessed one type, wrongly.
- **Where they do not,** a failing test, a rename and what implements a method, all sets did as well. The
  longer list cost more tokens read, about a quarter to a third, and no wrong choice of a tool.
- **What it does not show.** Two of the five tasks were chosen because a group answers them, so the totals
  say what the groups are worth when they are needed, not how often they are. No run called `xtc_debug`,
  also not for the failing test, so nothing speaks for `debug`. One model, one host, a small workspace.

So `explore` and `project` are on, and `debug` is off.

**No value as tools** (codebase note 5.1): semantic tokens, folding, selection ranges, linked editing,
document links, on-type formatting and inline completion. Completion and signature help add little
once `xtc_members` exists.

**Output rules:**
- **Size.** Each result stays under about 25,000 characters by default, below Claude Code's warning.
  Lists take `limit`, data tools `detail: concise|full`, and a cut result says what it left out and how
  to narrow (spec note 3.9).
- **Lines and paths.** Text uses 1-based `line:col`, as compilers print, and paths relative to the
  root. Structured content reuses `xtc build --diagnostics json`'s shape (zero-based ranges, LSP
  severities, #1005), so the CLI and MCP share one JSON shape; A1.4 confirms the two bases.
- **Arguments** are declared once, in Kotlin (`ToolArguments`), each with its type, limits, default and
  description. The JSON Schema that a client gets is generated from that, and a call is read and checked
  by it. Every fixed default is in the schema, as `default`, and no description repeats it; a default that
  depends on the call, such as a file's last line, is in the description. The spec makes `default` a note
  for the client, so the server fills it in. A client may also send a default that it read there, so an
  argument that only goes with another counts as given only when it differs from its default.
- **Errors** are `isError` results with actionable text ("no symbol `Foo.bar`; near matches: …; use
  `xtc_search`"), never stack traces. Tool order is deterministic; descriptions stay under 4,096
  characters.
- **Instructions,** through `server/discover` (and `initialize` in the legacy era), are a short
  workflow as gopls' are: `xtc_status` first; find with `xtc_search`, read with `xtc_describe`;
  `xtc_references` before changing a declaration; edit with the host's own tools; `xtc_diagnostics`
  after every edit, then `xtc_test`; `xtc_docs` for how Ecstasy differs from Java.
- **Vendor hints.** Host-specific `_meta` keys such as Claude Code's `anthropic/maxResultSizeChars`
  stay out of the catalog; if ever needed they live in one host profile, so our layer speaks only the
  standard.

### 4.4 Resources and prompts

Hosts differ: Claude Code exposes resources as `@` mentions and prompts as commands, while VS Code's
Copilot harness exposes no prompts and uses resources only for MCP Apps (spec note 3.1). So anything
essential is a tool first, as `xtc_docs` and `xtc_describe` are. Resources and prompts are the Solid
tier:
- **Resources:** what the server's jar has and never changes: the documents `xtc_docs` serves
  (`xtc://doc/<topic>`), and by template, with `completions`, the diagnostic codes
  (`xtc://code/{code}`) and the XDK's sources (`xtc://xdk/{+path}`). Decided with A2.5, on 2026-12-26:
  - No `listChanged` and no `subscribe`: the spec has both optional, and none of these changes while
    the server runs. They come with the first resource that does (A3.9).
  - No resource for the last build's log: a build has no log of its own, only its problems, which
    `xtc_build` answers with and `xtc_diagnostics` lists as the files are now.
  - No `resource_link` in the tools' answers: Copilot reads no resources, and the tools name files,
    the libraries' read-only copies too, which every agent can open. The one exception is an attached
    source, whose `ecstasy-library:` URI names no file (A3.9).
- **Prompts:** "write Ecstasy" (the skill and #1011's guide), "fix the diagnostics in this folder",
  "add an xunit test for this symbol".
- **Skills:** the Skills extension (Beta) could serve the same text as `SKILL.md` resources (A3, if
  hosts adopt it); until then the Claude Code plugin ships the skill files.

### 4.5 Concurrency and memory

**Concurrency:**
- **Dispatch.** Each request runs on its own virtual thread; one writer serializes stdout. Requests
  interleave, which the modern spec allows ("a stdio process is not a conversation or session").
  Server caches are fine, but nothing the protocol sees may depend on an earlier request; runs are
  referenced by an explicit `runId`, the spec's stateful-tool pattern.
- **The compile lane.** One per process (`XdkAdapter.kt:4145-4156`); compiles over one core take turns
  (`api/ModuleCompiler.java:100-121`). In detached `--mcp` the agent is the only client, but its own
  calls share the lane. Queries read published analyses (`concurrentQueries = true`), so a search does
  not wait for a build, though it may wait for a fresh compile.
- **Priorities.** The adapter's (`yieldCopyCompiles`, `yieldBackground`) assume an editor; an MCP query
  enters as a document query. A class of its own (A2.1) matters once a second client shares the lane
  (HTTP, or the attached mode). A second lane is parallel.md's P3.2, after its P2.7 (#1074).
- **Cancellation.** `notifications/cancelled` cancels the request's future, which reaches
  `ErrorListener.cancellable` and the planner; on HTTP a disconnect is the cancel.
- **Long operations.** Build and test send progress when the request has a `progressToken`; Claude
  Code counts progress as activity and backgrounds calls over 2 minutes. `xtc_run` waits a bounded
  time, then returns a `runId`. Up to 4 programs run at once in worker JVMs (`RunWorkerProcess.kt:92-100`).
  Tasks are A3.2.
- **Start and end.** A host gives a stdio server only a limited time to answer its first message.
  Claude Code's limit is 30 s unless `MCP_TIMEOUT` is raised; the notes found no other host's limit.
  So the server answers before the core is deserialized and discovery is done. A1.2 measures the time
  to a first answer and a first diagnostics result. On end of stdin it cancels everything, stops runs and
  workers, and exits 0, as `--dap` does.

**Memory** (codebase note 4; `lang/doc/configuration.md`, #1008):
- **Heap.** A small project works in 256 MB (96 MB was the smallest that passed); compiling an opened
  XDK source with its library needs about 1 GB. Each worker JVM may reach 512 MB before retirement,
  about 2 GB for 4.
- **Policy.** The shared launch policy (`server-launch.json`: ZGC, `-Xms64m`, `SoftMaxHeapSize=1G`,
  uncommit after 60 s) suits a process that idles between calls.
- **Doubling.** A detached process beside an editor's server holds a second core and set of analyses,
  and Claude Code starts one server per session. The attached routes (A3.5, IntelliJ's `McpToolset`)
  avoid it. `xtc/heapReport` and `ServerMemoryProbe` measure what caches hold, never heap-after-GC.

### 4.6 Stdout hygiene (#1113)

The stdio transport dies if anything but protocol reaches stdout. In the A1 mode:
- **The protocol stream** is `FileOutputStream(FileDescriptor.out)`, taken before
  `System.setOut(System.err)`. #1113's residue (soft asserts in the compiler and type system, runtime
  internal checks, `xRTServer`, and `runtime/Utils.java:376`, which prints to stdout) lands on stderr,
  where the spec allows logs. Logback writes to stderr and `~/.xtc/logs/lsp/`, as today.
- **Programs** run in workers; their output comes over a loopback socket and back as tool results.
- **A test (A1.7)** drives a path that prints and checks every stdout line still parses.
- **Reports.** #1113 and PR #1058 still matter: a problem printed to stderr is invisible to the agent,
  while one sent to an `ErrorListener` becomes a diagnostic.

### 4.7 File watching

The server has no file watcher, and agents edit on disk with the host's tools. Without change events a
pull rereads known files but may miss new and deleted ones (`XdkAdapter.kt:3214-3219`). So before each
tool call the façade snapshots the roots (path, size, modified time, or `XdkResourceHashes`' stat
tuple), skips what discovery skips (`build`, `out`, `node_modules`, hidden directories), diffs against
the last snapshot and sends `workspace/didChangeWatchedFiles` (A1.3). That is deterministic and needs
no thread or timing; it costs a directory walk per call, small for the projects in view. Edit tools
report their own changes. A `WatchService` comes only if large trees or `listChanged` need it.

### 4.8 Workspace roots

Roots are deprecated, and implementations take the workspace from arguments or configuration (spec
note 3.7): JetBrains' `projectPath`, Dart's walk up to `pubspec.yaml`, mcp-language-server's
`--workspace`, Claude Code's `CLAUDE_PROJECT_DIR`.
- **Order:** the folders given to `--mcp`, else the working directory. The language server already
  takes several workspace folders. The server reads no host's variables. Each host passes its
  workspace as an argument, filled from its own variable (`${workspaceFolder}` in VS Code and Cursor,
  `CLAUDE_PROJECT_DIR` in Claude Code), and A1.9's snippets show how **[unverified per host]**.
- **Per call:** an optional `folder` or `path`, which must lie inside a root; a path outside is a tool
  error. Writes go only inside the roots, their `build/` directories and the temporary folder, which is
  #1013's constraint.
- **Hints:** a legacy client's roots are ignored at first, later at most a hint. Folders without
  Gradle name their XDK as for the language server (`lsp/server/FolderXdk.kt`, #1003).

### 4.9 Registration in the editors and hosts

| Host | How | Size | Open |
|---|---|---|---|
| Claude Code | A plugin bundling `.mcp.json` (`java -jar …/lsp-server-all.jar --mcp`), the `.lsp.json` of 3.2 and the skills; servers start when the plugin is enabled; also `claude mcp add --transport stdio ecstasy -- java -jar … --mcp` | S | Where the plugin lives and whether it goes to a marketplace (D6) |
| VS Code | The extension registers the tools with VS Code itself (`contributes.languageModelTools`, `vscode.lm.registerTool`) and passes each call to the editor's own server (`xtc/agentTool`), so they see unsaved text and need no second JVM (A3.5). Until 2026-12-27 it offered the stdio server through an MCP server definition provider (A2.9). Without the extension, a native `.mcp.json` | S | No test calls them from Copilot, which needs a signed-in account |
| IntelliJ | **(a)** An `McpToolset` in the plugin, with an optional dependency on `com.intellij.mcpServer`, that adds Ecstasy tools to JetBrains' built-in MCP server. JetBrains already configures Junie, Claude Code, Codex and Copilot CLI for that server. The tools forward to the LSP4IJ-run server through `lang/protocol`'s `xtc/` interfaces, so they see unsaved buffers and need no second JVM. They share the editor's lane, so A2.1 comes first. **(b)** For AI Assistant, document the stdio server's `mcpServers` JSON | M; S | Only public LSP4IJ API may be used, because Marketplace rejects `@ApiStatus.Internal` use. Whether JetBrains' generic `get_file_problems` and `rename_refactoring` already work for LSP4IJ-backed languages is **[unverified]** |
| Others (Cursor, Codex, Gemini CLI and other MCP hosts) | Configuration snippets in the server README | S | — |

**Which of VS Code's agents get an extension's tools** (VS Code's source at 1.146.0, with the same code in
1.151.1, and its docs of 2026-12-15):

| Agent | An extension's tools | An MCP server that an extension offers |
|---|---|---|
| Copilot, Claude and Codex, in VS Code's agent host | yes, unless the user turns them off; an extension that declares no tool set gets one of its own | only definitions that qualify are forwarded, and the docs say not to rely on one that is resolved when it starts, as ours was |
| Local, in the extension host | yes | yes; VS Code removes this agent by February 2027 |
| Cursor, a VS Code fork | no, its staff said on 2026-02-21 | only through its own `vscode.cursor.mcp.registerServer()` |

So the tools reach every agent that VS Code hosts, and the server as well would give some of them each tool
twice. VS Code does not ask by itself before an extension's tool runs: ours say so for each tool that
writes files or runs code.

### 4.10 Distribution

- **The jar:** the same one, no new artifact; releases and master's snapshot release carry
  `lsp-server-all.jar` at stable URLs (#1001). Snippets pin a version.
- **Java 25:** IntelliJ uses its JBR 25 and VS Code finds or downloads a JRE. The Claude Code plugin
  needs a small bash launcher that finds Java 25 and fetches the pinned jar with its `.sha256`, or
  prints an actionable error on stderr. Whether the XDK should ship the jar, so `xtc mcp` could exec
  it, is open.
- **The MCP Registry** has no Maven type (spec note 1.17); a listing would be an OCI image or an MCPB
  bundle *(inferred)*, perhaps from the repository's `docker` build (A3.6).

### 4.11 Testing

- **Unit (A1.7).** The protocol layer over in-memory streams: both eras, `_meta` checks (`-32602`),
  unsupported versions (`-32022` with `data.supported`), `resultType`, caching hints, cancellation, end
  of input. Tools against fixtures through the in-process server, as the existing tests drive it.
  Waits go through futures and `xtc/busy`, never sleeps; an outer bound is a last resort.
- **Packaged jar (A1.7).** `mcpStdioTest` beside `compilerStdioTest` (`XdkStdioTest.kt`): starts
  `java -jar … --mcp <fixture>`, runs the legacy path (`initialize`, `tools/list`, `tools/call`) and the
  modern one (`server/discover`, `tools/call`); every stdout line must parse, also after a path that
  prints.
- **Inspector CLI (A1.8).** `npx @modelcontextprotocol/inspector --cli <cmd> --method tools/list` in
  both eras, in the lang CI jobs; Node 22.23.4 or later; the version pinned.
- **Conformance (A2.8).** The server runner takes only `--url`, so it needs A2.7's HTTP (a stdio runner
  is **[unverified]**). The server scenarios call tools a test server defines (text, image, audio,
  embedded resource, progress, errors) *(inferred; confirm in `SDK_INTEGRATION.md`)*, so they score our
  protocol layer through a small fixture server on it, not the toolchain tools. Run pinned, with
  `--requirements 2026-07-28`.
- **Editors and agents.** VS Code registration and IntelliJ tools are checked in the container
  playbooks. A scripted agent session on a fixture runs by hand when the catalog changes, never as a
  CI gate, since agent runs are not deterministic.

---

## 5. Direction B: Ecstasy programs as MCP servers and clients

**Parked on 2026-12-27, as a future project.** What follows is the state of the research, for whoever takes it up.

### 5.1 What exists

From the codebase note (section 6):
- **lib_json:** `Doc` with builders; `Parser.next()`, which reads a sequence of documents from one
  `Reader` and suits line-delimited JSON-RPC; `Printer`, `JsonPointer`, the patches, reflection
  mappings. `json.Schema` is the serialization registry, **not** JSON Schema.
- **lib_web and xenia:** annotation routing (`@WebApp`, `@Post`, `@BodyParam`, `@HeaderParam`) on Jetty
  12 with JSON body binding; a `POST /mcp` endpoint answering `application/json` works today *(inferred)*.
- **lib_cli:** `@TerminalApp` on a module, `@Command(cmd, descr)` and `@Desc(text)` on methods and
  parameters (`lib_cli/src/main/x/cli.x:110`), found by reflection: the closest pattern to a tool catalog.
- **Reflection** gives parameter names, defaults, types and annotations, enough to derive JSON Schema
  from a signature *(inferred: no generator exists)*. **Async:** services, `@Future`, timers, natives
  doing I/O through `scheduleIO`/`waitForIO`.
- **Hosting:** the injected `compiler`, `linker` and `repository` with nested containers, so an Ecstasy
  MCP server could offer "run this code in a sandboxed container", which few languages can.

### 5.2 What is missing

| Gap | Today | Needed | Size | Issue |
|---|---|---|---|---|
| stdin with end of input | `Console.readLine` returns `""` at end of input, which an empty line also gives (`xTerminalConsole.java:137-139`). It reads synchronously on the calling fiber's thread with no `scheduleIO`, and calls `System.exit(0)` on Ctrl-C on a terminal | A line or byte stream from stdin that reports the end, read through `scheduleIO` | S/M; an API decision by the runtime's owners | new |
| stderr | None: no injection and no `Console` method | An injectable error stream, or a `Console` method | S/M; an API decision | new (#844 is the Java-side `tool.Console`, a different thing) |
| Library prints | `console.print` 16 times in lib_ecstasy, 16 in lib_xunit_engine, 5 in lib_xenia, 4 in lib_json | No library prints to stdout; a logging API (PR #457 is a proof of concept "not intended to merge") | M | new, with #457 |
| JSON names | No custom property names | `$schema` and `_meta` style keys; until then, hand mappings over `Doc` | S/M | #883 |
| SSE responses | `@StreamingResponse` streams a drained `BinaryInput`. `streamBodyBytes` ends the body at the first read shorter than 1 KiB (`RequestInfoImpl.x:511-518`). No `text/event-stream` anywhere. The native layer can write non-final chunks (`xRTServer.java:1270-1300`) | Push one event at a time, flush, keep-alive comments, and learn that the client left (MCP treats a disconnect as cancel) | M | new; the short read also as its own bug |
| Loopback HTTP | `xenia.createServer` binds `IPv4Any` by default and always opens HTTPS with a keystore in `tmpDir` under `"password"` (`xenia.x:87-142`) | Plain HTTP on 127.0.0.1 only; Origin validation is the application's, with headers available | S/M | #1033 (tracked by #1000; #999 was closed as not planned) |
| Streaming HTTP client | `xRTConnector` reads the whole body (`BodyHandlers.ofByteArray()`) | Read a body as it arrives (an SSE client) | M | new |
| Process spawning | None | Start a process and talk over its stdin and stdout, for a stdio MCP client; a question for the container security model | L | new |
| JSON Schema generation | None | Schemas from `Method`/`Type`: primitives, arrays, maps, enums, nullable as not required, defaults; descriptions from annotations; plus input validation | M | new |
| Doc comments at run time | The compiler sets `Component.m_sDoc`, but nothing writes it into `.xtc`, so `ComponentTemplate.doc` is null *(inferred)* | Descriptions from annotations now; keeping docs in `.xtc` is a format change (`doc/xtc-bundle.md`'s version lock) | S (annotations) / L (format) | new, as a question |
| HMAC for `requestState` | The native table lists `HmacSHA256` (`xRTAlgorithms.java:252`); whether lib_crypto exposes it to Ecstasy code is **[unverified]** | An HMAC to integrity-protect MRTR state | S to check | — |
| Structured compiler errors | The `Compiler` API returns strings, with no ranges or codes | Only for an Ecstasy-hosted "compile this" tool | M | new, if wanted |

The JIT is out of scope: `console.readLine()` throws there without a terminal (#867), and JIT work
waits until it is ready. Direction B runs on the interpreter.

### 5.3 The library's shape

One module, `mcp.xtclang.org` in `lib_mcp`, importing `json.xtclang.org`, and `web.xtclang.org` only
for the HTTP transport:

| Package | Contents |
|---|---|
| `rpc` | JSON-RPC 2.0 over `Doc`: ids, requests, notifications, responses, errors with MCP's code ranges; a line reader over `Parser.next()`; one writer service; a dispatcher that runs each request on its own fiber; cancellation through `@Future` |
| `protocol` | revisions (modern 2026-07-28; legacy 2025-11-25 on stdio); the `_meta` envelope and its checks (`-32602`, `-32021`, `-32022`); `resultType`; `server/discover`; capabilities; the legacy handshake |
| `server` | an `McpServer` service; a catalog by reflection over `@Tool`, `@Resource` and `@Prompt` methods, as lib_cli and xenia build theirs; a tool context with progress, cancellation and `_meta`; caching hints; pagination |
| `schema` | JSON Schema 2020-12 from signatures and types; input validation for the keywords it generates |
| `transport` | `StdioTransport` (needs stdin with end of input and stderr); `HttpTransport` as a xenia `@WebApp` with a POST endpoint, JSON or SSE answers, Origin checks, loopback binding |
| `client` (later) | discover and era probe with fallback; the MRTR retry loop; HTTP first (needs the streaming client), stdio last (needs process spawning) |

Illustrative use. The syntax follows lib_cli, and the names are not final:

```
@McpServer("notes", "0.1.0")
module notes.example.org {
    package mcp import mcp.xtclang.org;
    import mcp.Desc;
    import mcp.Tool;

    @Tool("add_note", "Store a note under a title.")
    String addNote(@Desc("Short title") String title, @Desc("Note text") String text) {...}

    @Tool("find_notes", "Find the notes whose title contains the text.")
    String[] findNotes(String text, Int limit = 20) {...}
}
```

`xtc run notes.example.org` then serves stdio. Whether `@Desc` moves from lib_cli to a shared place or
lib_mcp keeps its own is a design question for B1.3.

### 5.4 Build order

1. **The runtime API decisions** (B0.1, B0.2) go to the runtime's owners first: they gate stdio.
2. **`rpc`, `protocol`, `server` and `schema` against in-memory streams** (B1.1 to B1.4): no runtime
   change, so startable now and testable with xunit.
3. **The stdio transport** (B1.5) once stdin, stderr and the print audit land; an example server under
   the Inspector CLI.
4. **HTTP:** JSON-only POST first (works today, *inferred*), then SSE (B0.6), loopback without TLS
   (#1033) and Origin checks (B2.1).
5. **A conformance fixture server and the suite in CI** (B2.2); resources, prompts, completion (B2.3);
   the sandboxed "run this code" tool (B2.4).
6. **MRTR** (B3.1), **the HTTP client** (B3.2), **the stdio client** after process spawning (B3.3);
   Tasks and OAuth last, optional.

Wrapping the Java SDK in natives is rejected: it ties the library to the interpreter's natives and to
Reactor, and leaves open the runtime gaps other Ecstasy programs need closed anyway.

---

## 6. Roadmap and task list

### 6.1 The path

```
Phase 0  LSP plugin + skill, #1011, tracking issue, D1–D3 ─────────────────────────────┐
                                                                                       │
A1 minimum   A1.1 protocol ── A1.2 --mcp ──┬── A1.3 snapshots ── A1.4 read tools ──┐   │
                                           └── A1.5 build/test/run ────────────────┴── A1.6 shaping ── A1.7 tests ── A1.8 Inspector CI ── A1.9 docs
A2 solid     A2.1 lane priority   A2.2 edit   A2.3 explore/project   A2.4 structured   A2.5 resources   A2.6 prompts
             A2.7 HTTP ── A2.8 conformance (D3 revisited here)        A2.9 VS Code   A2.10 Claude Code plugin   A2.11 IntelliJ (needs A2.1)
A3 full      A3.1 MRTR   A3.2 tasks   A3.3 debugger (L)   A3.4 legacy HTTP or not   A3.5 attached mode   A3.6 registry   A3.7 2027-03-30   A3.9 changing resources

B0 runtime   B0.1 stdin end, B0.2 stderr (API decisions) ── B0.3 no library prints
             B0.4 #883   B0.5 #1033 ── B0.6 SSE   B0.7 streaming client   B0.8 processes (L)   B0.9 docs in .xtc (question)
B1 minimum   B1.1 rpc ── B1.2 protocol ── B1.3 catalog + B1.4 schema ── B1.5 stdio (needs B0.1–B0.3) ── B1.6 example
B2 solid     B2.1 HTTP (needs B0.5, B0.6) ── B2.2 conformance   B2.3 resources/prompts   B2.4 sandbox tool
B3 full      B3.1 MRTR   B3.2 HTTP client (B0.7)   B3.3 stdio client (B0.8)   B3.4 tasks   B3.5 OAuth (optional)
```

The B track is parked (section 5). The A and B tracks share nothing in code. B's catalog should learn from A's tool descriptions and
output rules.

### 6.2 Task list

Legend: `[x]` done, `[~]` in progress, `[ ]` open, `[-]` dropped. Size: S (a day or two), M (up to a
week), L (more). `needs:` names what a task waits on. "Touches" names existing issues and PRs; "New"
points to 6.3.

#### Phase 0. Before any MCP code (startable from master now)

- [x] **0.1 A Claude Code plugin that runs the language server for `.x` files** — S
  - [x] `.lsp.json` over the released jar; a bash launcher that finds Java 25 and fetches the pinned jar
    with its `.sha256`. No skill: a plugin can't hold a link to `doc/llm/ecstasy-skill.md`, and in a
    session with an ordinary task Claude read the same text through `xtc_docs`, as the MCP server's
    instructions say
  - [x] Check what Claude Code's LSP client sends and answers (3.2), and a folder without Gradle; file
    what is missing. A fixture session by hand: definition, references, diagnostics after an edit
  - Done 2026-12-26, with A2.10, in `lang/agent-plugin`. Claude Code 2.1.358 starts the server at the
    first `.x` file, over the project's folder, and sends `didOpen`, full-text `didChange` and `didSave`
    for the files that Claude edits; it takes pushed diagnostics, and gives them to Claude with a later
    call. It sends no `didChangeWatchedFiles` and no `didClose`, and declares no
    `workspace/configuration`
  - Touches: #1013, #1001, #1003, #1004. New: N2
- [ ] **0.2 The guide and `llms.txt`** — S/M. The input for the skill, server instructions, `xtc_docs`
  and prompts; split `ecstasy-skill.md`'s XDK-build notes from its idioms. Touches: #1011, #1013
- [ ] **0.3 The tracking issue** — S: this plan's directions, tiers and phases; links #1013, #1000 and
  #1074. New: N1
- [ ] **0.4 Decisions D1 to D3** (7.1): direction order, eras, SDK

#### A1. Direction A, minimum: `--mcp` over stdio (startable from master now)

- [x] **A1.1 Protocol layer: newline JSON-RPC over Gson, both eras** — M, needs: D2, D3
  - [x] Line reader; one writer on the protocol stream; dispatch on virtual threads;
    `notifications/cancelled` to future cancellation; progress with `progressToken`
  - [x] Legacy: `initialize` (2025-11-25; whether to accept 2025-06-18 too), `initialized`, `ping`,
    `tools/list`, `tools/call`
  - [x] Modern: `_meta` checks, `server/discover` with `supportedVersions`, `resultType`, `serverInfo`
    in `_meta`, `ttlMs`/`cacheScope` on discover and list, `-32022` with `data.supported`, the
    `-32020..-32099` codes
  - [x] Seams: transport, envelope, result builders and catalog, each replaceable (2027-03-30; D3 at A2)
  - New: N3
  - Done in `org.xvm.lsp.mcp` (lsp-server), with no tools yet: 2025-06-18 is accepted too. Of the
    reserved codes only `-32022` is used: `-32020` is HTTP's, and `-32021` waits for a tool that
    needs a client capability.
- [x] **A1.2 The `--mcp [folder…]` mode** — S, needs: A1.1
  - [x] Protocol stream taken, then `System.setOut(System.err)`, as `debugAdapter` does; usage; exit codes
  - [x] In-process `XtcLanguageServer` and recording client at process start; roots from 4.8; discovery
    in the background; `server/discover` answered at once; end of stdin cancels, stops, exits 0
  - [x] Measure the time to a first answer and a first diagnostics result, against the strictest
    known host limit (30 s, Claude Code's, so far)
  - [x] Check it first with a vendor-neutral client, the pinned MCP Inspector CLI in both eras, and
    only then in any host
  - Done in `org.xvm.lsp.mcp` (`StdioMcpServer.kt`, `McpWorkspace.kt`). The in-process client
    declares pull diagnostics and nothing it cannot honor. The workspace's diagnostics are pulled
    once, at start. On `manualTests` (288 `.x` files): the first answer after 0.23 s, the language
    server ready after 0.8 s, the first diagnostics after 21 s (286 documents). Inspector CLI 2.20.0:
    `tools/list` in the legacy, auto and modern eras; auto stays modern. Not yet tried in a host.
  - Touches: #1113, #1012 (the pattern), #1008. New: N3
- [x] **A1.3 Files changed on disk** — S/M, needs: A1.2
  - [x] Snapshot and diff before each tool call; `workspace/didChangeWatchedFiles`; discovery's skips
  - [x] Tests: a created, a changed and a deleted file each show in the next `xtc_diagnostics`
  - New: N4
  - Done as `FileSnapshot` and `McpWorkspace.current()`, which A1.4's tools take the server through.
    The first look comes before the server walks the folders. The walk is discovery's own
    (`XdkWorkspaceDiscovery.files`). Until `xtc_diagnostics` exists, the tests use the workspace pull
    after `current()`, and a pull without a look misses the created file. One look: 7.5 ms over
    `manualTests` (349 files), 80 ms over the whole repository (3,959 files).
- [x] **A1.4 Read tools** — M, needs: A1.2, A1.3
  - [x] `xtc_status`, `xtc_diagnostics`, `xtc_search`, `xtc_describe`, `xtc_references`,
    `xtc_outline`, `xtc_docs`
    - [x] The tool plumbing (read-only hints, argument checks, paths relative to a workspace
      folder, tool errors), `xtc_status` and `xtc_diagnostics`
    - [x] `xtc_search`, over the language server's new query of the symbols
    - [x] `xtc_describe`
    - [x] `xtc_references`
    - [x] `xtc_outline`
    - [x] `xtc_docs`, and instructions that name every read tool
  - [x] Symbol handles: the spelling, resolution through workspace and library symbols, overloads,
    near matches in errors
    - [x] The spelling and its resolution: `XtcLanguageServer.symbols` (`QualifiedSymbol`)
    - [x] Overloads, each described, and near matches in the error for a name that names nothing
      (`declarations`, which every tool that takes `symbol` resolves it through)
  - [x] `xtc_docs` serves docs and the skill from the jar, and diagnostic codes from `errors.properties`
  - Touches: #1002, #1004, #1011. New: N5, N6 (the first part)
- [x] **A1.5 Build, test and run tools** — M, needs: A1.2
  - [x] `xtc_build` over `xtc/build`; `xtc_test` over `xtc/tests` and xunit's events; `xtc_run` with a
    bounded wait, a `runId`, input and stop; progress; cancellation stops the build or run
    - [x] `xtc_build`, with each module's outcome and the build's problems; a cancelled call cancels
      the build
    - [x] `xtc_test`, with the counts, each failure's message, place and the start of its stack, and the
      tests that a stop leaves running; `wait` and a cancelled call stop the run
    - [x] `xtc_run`, with input at its start or later, a program that outlives its call under its
      `runId`, whose output each call reads on from the last, and a stop; a run that no call asks
      about for 10 minutes is stopped
  - [x] Summaries: per-module outcomes, failed tests with message and location, output head and tail
  - Touches: #756, #1005, PR #910 (its closure builds help unchanged). New: N5
- [x] **A1.6 Output shaping and instructions** — S, needs: A1.4, A1.5
  - [x] Limits, cut notices, `detail`, 1-based text positions beside #1005's JSON shape, relative paths;
    `detail` on `xtc_diagnostics`, `xtc_describe` and `xtc_references`, and the JSON waits for A2.4
  - [x] Descriptions under 4,096 characters; deterministic order; the server's workflow instructions
- [x] **A1.7 Tests** — S/M, needs: A1.4, A1.5
  - [x] Protocol unit tests (both eras, every error code); tool tests on fixtures in process
  - [x] `mcpStdioTest` over the packaged jar beside `compilerStdioTest`, both eras; every stdout line
    parses, also after a path that prints; as `CommandLineJarTest`'s cases in `compilerStdioTest`,
    which builds the jar and runs in lang's CI job, rather than a task of its own
- [x] **A1.8 The Inspector CLI in the lang CI jobs** — S, needs: A1.7; pinned version, Node 22.23.4+,
  both eras
  - Done as lsp-server's `mcpInspectorTest`: Inspector 2.20.0, pinned in
    `lang/lsp-server/mcp-checks/package-lock.json`, runs `inspector.mjs` on lang's one Node (the
    catalog's `lang-node`, moved to 24.24.0 for the Inspector's engines; the root build now sets up
    node-gradle for every project). Legacy, auto and modern: `tools/list --strict`, an `xtc_docs`
    answer (with the server's name in `_meta` in the modern era only, so auto shows that it got
    modern), and `xtc_search` without its query as an error result. In `check` beside
    `compilerStdioTest`, and in the lang job's core tasks; 9 s on a built jar.
- [x] **A1.9 Docs** — S, needs: A1.6
  - [x] An MCP section in the server README's "Clients without an editor"; snippets for Claude Code,
    Copilot's `.mcp.json`, JetBrains AI Assistant and Cursor
  - [x] A user-guide page for agents (`lang/doc/user-guide/`), written once the tools are stable and
    tried in a host
  - [x] The rest of the server README: `mcp/` in "Architecture", `--mcp` in "Command line", and
    `mcpInspectorTest` and `mcp-checks/` in "Building and testing", whose CI line names the MCP
    checks too. A README of its own anywhere (`mcp-checks/`, `doc/mcp/`) shrinks the text that
    described that part before to a line and a link
  - [x] This plan's status line, which still says that nothing was changed, and links from its head
    to `remaining.md` and `spec/`
  - Done as the user guide's `coding-agents.md`: the tools, the requirements, one `mcpServers` entry
    and where each host takes it (Claude Code, Codex, Copilot in VS Code, Cursor, JetBrains AI
    Assistant), long runs, and troubleshooting. The server README's "Agents over MCP" keeps the
    mode's contract (folders, both eras, stdout, exit codes) and links the page; its "Command line",
    "Architecture" and "Building and testing" name `--mcp`, `mcp/` and `mcpInspectorTest`. Tried in
    two hosts: Claude Code 2.1.358 connected with either negotiation, and Codex 0.173.0 called
    `xtc_status` and `xtc_diagnostics` in an agent session. The other three rows follow their docs.
  - Touches: #1013, #1011

#### A2. Direction A, solid

- [x] **A2.2 Edit tools** — M, needs: A1.7, D4
  - [x] `xtc_rename` over `xtc/rename`, `xtc_fix` over code actions, `xtc_format` over `XtcFormatter`
  - [x] Write, then return a summary diff; never outside the roots; hints set honestly. Touches: #1006
  - Done 2026-12-25, with D4 as proposed: the tools write, and `FileEdits.kt` says why that is a design
    choice. They apply the server's `WorkspaceEdit` as an editor does, folder moves too, after checking
    that every file lies in the workspace and, for a rename, still has the text that the compiler
    proved; one edit at a time, and the server is told of every file written. A rename opens its
    document in the server first, as an editor has it open: the proof starts from the compile of
    the document's module. Its notes, of outside uses and spellings left as they are, come in the
    answer, through `provedRename`, an internal sibling of `xtc/rename` that does not show them.
    Limits in [`remaining.md`](remaining.md)
- [x] **A2.3 Explore and project tools** — M, needs: A1.4
  - [x] Opt-in by flag: `--mcp --tools=<group>,...` (`ToolGroup`); the instructions name only the tools
    that are on, and `xtc_status` names the groups that are off and the option that turns them on.
    The edit tools of A2.2 stay on by default
  - [x] `xtc_hierarchy` (a type's supertypes or subtypes, a callable's callers or callees, a tree to a
    depth, a recursive call followed once), `xtc_implementations`, `xtc_inferred_types` (type inlay
    hints), the `explore` group, over the server's own requests; 2026-12-25
  - [x] `xtc_members` (gap A-6), in the `explore` group; describe by type name is A1.4's; 2026-12-26.
    The member list is the language server's (`XtcLanguageServer.typeMembers`): the compiler's type
    information of the type's module as the disassembly has it, from memory, copied to text on the
    compiler's worker, each member with its signature as Ecstasy declares it and the type it comes
    from; at public or private access, all or only the type's own
  - [x] `xtc_check_snippet`, `xtc_new_project`, `xtc_disassemble`, the `project` group; 2026-12-25.
    The snippet check compiles on the compiler's worker against the workspace's libraries
    (`XtcLanguageServer.checkSource`); the disassembly comes from the server's memory
    (`XtcLanguageServer.compiledCode`): a workspace module's from the compile of its sources as they
    are now, a library's or binary dependency's from its module, linked first, with no build and no
    file. A new project is `XtcProjectCreator`'s, as the IntelliJ wizard makes one, which the server
    is told of as an editor's file events tell it. Master fixes found on the way: `xtc disass` (#1164)
  - New: N6
- [ ] **A2.4 `structuredContent` with `outputSchema`** on data tools, text mirror kept — S, needs: A1.6
  - Parked 2026-12-26: Claude Code, VS Code and Codex give the model only `structuredContent` when a
    result has it, so the text would not be kept beside it; the findings are in
    [`remaining.md`](remaining.md)'s first section
- [x] **A2.5 Resources, templates and completion** — M, needs: A1.4. XDK sources, docs, diagnostic
  codes, in both eras
  - Done 2026-12-26. `McpResources` is the protocol's part, and `WorkspaceResources.kt` lists what the
    server offers, all from its jar, so none waits for the language server. A URI is looked up among
    those that the server has, never read as a path. The change notifications, a build's log and
    `resource_link` are left out, for the reasons in 4.4; A3.9 has what would bring them back
- [x] **A2.6 Prompts** — S, needs: 0.2 (#1011): write Ecstasy, fix the diagnostics, add a test
- [x] **A2.7 Streamable HTTP on loopback** — M, needs: A1.7. New: N8
  - [x] One POST endpoint on the JDK's `HttpServer`; JSON or SSE answers; `Mcp-Method`, `Mcp-Name`,
    `MCP-Protocol-Version` checked
  - [x] Origin validation, 127.0.0.1 only, a disconnect as cancel; modern only at first, both eras since A3.4
  - Done as `McpHttp` and `--mcp --http=<port>`, over the dispatch that stdio uses
    (`McpServer.exchange` serves one request). Beyond the plan: a bearer token, always, from
    `XTC_MCP_TOKEN` or made up at the start, as another user of the machine could otherwise run
    programs through the tools; and the `Host` header is checked like `Origin`. Tried on the packaged
    jar: the Inspector in the modern and auto eras, and Claude Code 2.1.358, which connects by default.
- [x] **A2.8 Conformance** — M, needs: A2.7. New: N8
  - [x] A fixture server on our layer with the tools the scenarios call; the suite pinned in CI with
    `--requirements 2026-07-28`; every required scenario except the 14 MRTR ones
  - [x] Decide D3 again: the Java SDK against ours: **ours stays** (4.2)
  - Done as lsp-server's `mcpConformanceTest`: the suite 0.2.0, pinned beside the Inspector in
    `lang/lsp-server/mcp-checks/`, against `ConformanceServer` in the tests. All 23 required scenarios
    without MRTR pass, and 2 of the 14 with it. The other 12 are in `conformance-baseline.yml`, which
    fails the check when one of them passes, too. The layer got prompts for it, which A2.6 fills.
- [x] **A2.9 VS Code: an MCP server definition provider** — S, needs: A1.9; check the API's status at
  `^1.140.0` first; container playbook. New: N9
  - Done 2026-12-25. The API is stable in `@types/vscode` 1.140.0 and needs no proposal. `mcp-server.ts`
    offers one stdio server, **Ecstasy**, over the workspace's file folders: the bundled jar's `--mcp`,
    with the Java that the language server uses and the settings' JVM options, both found when VS Code
    starts it (`resolveMcpServerDefinition`, as finding Java may download it), and the extension's
    version, so an update tells VS Code that the tools may have changed. A folder change fires
    `onDidChangeMcpServerDefinitions`. No playbook case: the test profile has VS Code's AI features off
    (`chat.disableAIFeatures`), so VS Code starts no MCP server there; the suite's test resolves the
    definition and starts the server from it, and VS Code's log of the run shows the server registered
  - Replaced 2026-12-27 by the extension's own tools (A3.5), which see the editor's unsaved text; `mcp-server.ts` is gone
- [x] **A2.10 The Claude Code plugin gains the MCP server** beside its LSP entry — S, needs: 0.1, A1.9,
  D6
  - Done 2026-12-26: `lang/agent-plugin`, which is also a marketplace of itself, so that
    `claude plugin marketplace add` takes it from a checkout. The plugin's version names the release
    whose jar it downloads. Since 2026-12-27 `ECSTASY_SERVER_VERSION` names another release, or the
    nightly snapshot
- [x] **A2.1 A priority for a second client in the one compile lane** — S/M, needs: A1.4. A class for
  MCP work in `XdkAdapter`'s scheduling; editor work keeps precedence in the attached mode
  - [x] A tool's work is marked as an agent's (`AgentWork`) on every thread that it goes on. Its queries
    of the graph replace none of the editor's, nor another agent's, and yield to the editor's work; its
    pulls of the workspace's diagnostics are no report that the editor has
  - Moved here on 2026-12-25: under `--mcp` the tools are the server's only client, so a priority
    orders nothing until a second client shares the lane, which A2.11 and A3.5 bring
  - Touches: #1074 (parallel.md P3.2 is the real fix), PR #910. New: N7
- [x] **A2.11 IntelliJ: Ecstasy tools in JetBrains' MCP server** — M, needs: A2.1. New: N10
  - [x] First check what JetBrains' generic tools already do for Ecstasy: problems, a signature and the
    build, but no search and no rename (open question 5)
  - [x] The tools (`McpToolsProvider`) behind an optional dependency on `com.intellij.mcpServer`, forwarding to the
    LSP4IJ-run server (`xtc/agentTool`); public API only; container playbook X367. A tool that runs code
    asks first, by the plugin's own dialog and setting: JetBrains' own question, and how its brave mode is
    read, moved or closed in 2026.3 and 2027.1

- [x] **A2.12 A Codex plugin** — S, needs: A2.10
  - Done 2026-12-27: `.codex-plugin/plugin.json` in `lang/agent-plugin`, beside Claude Code's files, with the
    same start script and marketplace. MCP only, as Codex runs no language servers. `AgentPluginTest` checks
    both agents' commands with no agent installed

#### A3. Direction A, full

- [ ] **A3.1 MRTR** — M, needs: A2.8. Form elicitation for confirmations (a rename across many files, a
  run with effects), only when the client declares it; an HMAC `requestState` bound to its request and
  a TTL; legacy `elicitation/create`; the 14 MRTR conformance scenarios
- [ ] **A3.2 The Tasks extension** for build, test and run — M, needs: A1.5. `tasks/get`,
  `tasks/update` and `tasks/cancel`; a task result only when the request carries the extension
- [x] **A3.3 Debugging tools over `DebugRuns`** — L, needs: A1.5. Breakpoints, stack, variables and
  evaluate, behind a session handle; `--jit` programs cannot be debugged
  - [x] `xtc_debug` starts a module or its tests with breakpoints (condition, hit count, log), methods
    and exceptions, waits for the program to stop or end, and goes on by `debugId`: continue, over,
    into, out, pause, wait, stop. A stop's answer has the source lines, the variables and the stack, so
    that it takes no second call to see where the program is
  - [x] `xtc_evaluate` reads expressions, or the frame's variables, in any frame of a stopped fiber,
    and runs code only with `run`
  - [x] In the language server: a debug session for a client in the same process (`DebugSessions.open`),
    which calls the debug server's typed interface, with no DAP messages between
- [x] **A3.4 Legacy Streamable HTTP** — M, needs: A2.7. Decided 2026-12-28: both eras. Claude Code 2.1.358 needs no
  legacy HTTP, but Codex 0.173.0 speaks nothing else there by default, and VS Code 1.151.1 has only 2025-11-25. An
  `initialize` gets a session ID, by which a later cancel finds its call; the server keeps no session. Done in
  #1241 and here
- [x] **A3.5 Attached mode**: the agent sees the editor's buffers through the editor's running server
  — L, needs: A2.1, D7
  - [x] The tools on an editor's server: `xtc/agentTool` calls one, over the connection that the editor
    has. They answer for the editor's text, saved or not; an edit is written to disk, for the editor to
    read again, and is refused for a file with unsaved changes; a program that a tool runs or debugs
    reports to the tool
  - [x] VS Code: the extension registers the tools with VS Code (`vscode.lm.registerTool`) and passes the
    calls to `xtc/agentTool`, as the IntelliJ plugin does in JetBrains' MCP server. Decided 2026-12-26,
    in place of `McpHttpServerDefinition`: VS Code 1.151.1 speaks only 2025-11-25, our HTTP only
    2026-07-28. It replaces A2.9's offer of the stdio server, as every agent that VS Code hosts gets an
    extension's tools
  - [x] A way in for an agent that the editor does not host: HTTP on VS Code's server (`McpHttp`, `xtc/agentServer`),
    which the user turns on with `xtc.agents.http`; terminals get its address and token in their environment. In
    IntelliJ, JetBrains' MCP server is that way in
- [ ] **A3.6 A registry listing** (OCI or MCPB, `server.json`) — S/M, needs: A2.10
- [ ] **A3.7 Follow the 2027-03-30 revision**: the tool-result shape, HTTP over stdio, progressive
  discovery, Tasks in core — M when it lands
- [ ] **A3.8 A second compile lane** — planned as parallel.md P3.2 (#1074), needs its P2.7
- [ ] **A3.9 Resources that change, and links to them** — M, needs: A2.5, and a host that uses them.
  Left out of A2.5; take each up when its condition holds
  - [ ] The workspace's problems as a resource, for a host that keeps a resource in the model's context
    as it changes: `subscribe` through `subscriptions/listen`, and `resources/subscribe` for legacy
    clients. The server finds out what changed on disk only when a tool is called, so it needs a
    watcher first (4.7), or A3.5, where the editor reports each change
  - [ ] `listChanged`, once the list depends on the workspace, as with its libraries' attached sources
  - [ ] `resource_link` from `xtc_search` and `xtc_describe` to an attached source, which no file tool
    can read, once its text is a resource. Not needed since: its read-only copy is a file, and the
    answers name that

#### B0. Direction B, runtime and library prerequisites

B0 to B3 are parked, as a future project (section 5).

B0.1, B0.2 and B0.8 change the runtime's API and need their owners' decision before code.

- [ ] **B0.1 stdin that reports its end and does not block the fiber's thread** — S/M, needs: an API
  decision. New: N11
- [ ] **B0.2 A standard error stream for Ecstasy programs** — S/M, needs: an API decision. Touches: #844
  (related, Java side). New: N12
- [ ] **B0.3 No prints to stdout from library code**, and a logging API — M, needs: B0.2. Touches:
  PR #457. New: N13
- [ ] **B0.4 Custom JSON property names** — S/M. Touches: #883
- [ ] **B0.5 Plain HTTP on loopback with no TLS listener or keystore** — S/M. Touches: #1033, #1000,
  PR #1017
- [ ] **B0.6 Push-style SSE responses in xenia**, and the short-read end of streamed bodies — M, needs:
  B0.5 for local use. Touches: #1000 (none of its issues covers streaming). New: N14, N15
- [ ] **B0.7 An HTTP client that streams the response body** — M. New: N16
- [ ] **B0.8 Process spawning** — L, needs: a security-model decision for containers. New: N17
- [ ] **B0.9 Doc comments in `.xtc`** — L, a question; annotations serve meanwhile. New: N20
- [ ] **B0.10 Check that lib_crypto gives Ecstasy code an HMAC** — S

#### B1. Direction B, minimum: lib_mcp over stdio

- [ ] **B1.1 `rpc`: JSON-RPC 2.0 over `Doc`** — M (startable now, against in-memory streams). Touches:
  #883. New: N18
- [ ] **B1.2 `protocol`: the modern envelope, `server/discover`, and the legacy handshake** — M, needs:
  B1.1
- [ ] **B1.3 `server`: a catalog of `@Tool` methods by reflection; JSON arguments to a `Tuple`;
  invoke** — M, needs: B1.2. Decide where `@Desc` lives
- [ ] **B1.4 `schema`: JSON Schema from signatures and types, with input validation** — M, needs: B1.3.
  New: N19
- [ ] **B1.5 The stdio transport** — S, needs: B0.1, B0.2, B0.3, B1.2
- [ ] **B1.6 An example server, xunit tests, the Inspector CLI over stdio** — S, needs: B1.5

#### B2. Direction B, solid

- [ ] **B2.1 The HTTP transport on xenia** — M, needs: B0.5, B0.6, B1.2. JSON first, then SSE; Origin
  checks; Touches: #994, #995, #1032 as found
- [ ] **B2.2 An Ecstasy conformance fixture server and the suite in CI** — M, needs: B2.1
- [ ] **B2.3 Resources, prompts, completion, pagination, caching hints** — M, needs: B1.3
- [ ] **B2.4 A sandboxed "run this code" tool through nested containers** — M, needs: B1.3

#### B3. Direction B, full

- [ ] **B3.1 MRTR with an HMAC `requestState`** — M, needs: B0.10, B2.2
- [ ] **B3.2 The client over HTTP**: probe and fallback, the MRTR loop, subscriptions — M, needs: B0.7
- [ ] **B3.3 The client over stdio** — M, needs: B0.8, B3.2
- [ ] **B3.4 The client conformance scenarios; the Tasks extension** — M, needs: B3.2
- [ ] **B3.5 An OAuth resource server for remote deployment** — L, optional

### 6.3 New issues to file

None of these exists yet. The codebase note found no MCP issue. Titles are proposals. An area label
`mcp` would fit, in a non-red hue.

| # | Proposed title | Task |
|---|---|---|
| N1 | MCP support for Ecstasy: a server for the toolchain, and a library for Ecstasy programs (tracking) | 0.3 |
| N2 | Language server: a Claude Code plugin that starts the server for `.x` files and ships the Ecstasy skill | 0.1, A2.10 |
| N3 | Language server: an MCP mode (`--mcp`) over stdio that speaks both the 2026-07-28 and the 2025-11-25 protocol | A1.1, A1.2 |
| N4 | Language server: see the files a client created, changed or deleted on disk without a file watcher | A1.3 |
| N5 | Language server MCP: tools for diagnostics, symbols, docs, build, test and run | A1.4, A1.5 |
| N6 | Language server: find a declaration by qualified name, and list a type's members | A1.4, A2.3 |
| N7 | Language server: a priority for a second client's requests in the one compile lane | A2.1 |
| N8 | Language server MCP: Streamable HTTP on loopback, and the MCP conformance suite in CI | A2.7, A2.8 |
| N9 | VS Code extension: offer the Ecstasy MCP server through an MCP server definition provider | A2.9 |
| N10 | IntelliJ plugin: Ecstasy tools in JetBrains' built-in MCP server | A2.11 |
| N11 | Ecstasy: read standard input to its end, and tell the end from an empty line | B0.1 |
| N12 | Ecstasy: a standard error stream for programs | B0.2 |
| N13 | Libraries: no prints to the console from library code | B0.3 |
| N14 | Xenia: a response that sends server-sent events as they happen | B0.6 |
| N15 | Xenia: a streamed response body ends at the first read shorter than 1 KiB | B0.6 |
| N16 | web.HttpClient: read a response body as it arrives | B0.7 |
| N17 | Ecstasy: start a process and talk to it over its standard streams | B0.8 |
| N18 | lib_mcp: an MCP library for Ecstasy servers and clients (tracking for direction B) | B1 |
| N19 | Generate JSON Schema from Ecstasy method signatures and types | B1.4 |
| N20 | Keep doc comments in `.xtc` files, so that reflection can read them (question) | B0.9 |

### 6.4 Existing issues and PRs this touches

| Issue or PR | State | Where |
|---|---|---|
| #1013 headless tooling for a coding agent | open, tracking; its checklist is stale (it shows closed items unticked) | 0.1, A1.2, A1.4, A1.9; N1 links it |
| #1011 the guide and `llms.txt` | open | 0.2, A1.4, A2.6 |
| #1001, #1002, #1003, #1004, #1005, #1006, #1008, #1012 | closed; the foundations | A1.2 to A1.5, A2.2 |
| #1113 prints past every listener | open | A1.2, 4.6 |
| PR #1058 listeners through repositories and tools | open | 4.6 |
| #912 runtime statics | open | why programs stay in workers; A needs nothing from it |
| #1074 parallel compiles; PRs #891, #910, #911 | open | A2.1, A3.8; build on `xtc/build` and `Adapter` methods, which those PRs keep |
| #883 custom JSON property names | open | B0.4, B1.1 |
| #1000 xenia for a strict HTTP contract: #994, #995, #996, #998, #1032, #1033; PR #1017 | open | B0.5, B2.1 |
| #844 `tool.Console`'s returns | open | B0.2 (related) |
| #867 JIT `readLine` | open; the JIT is out of scope | B |
| #756 xunit's JSON events | merged | A1.5 |
| PR #457 injectable logging (proof of concept) | open, not for merging | B0.3 |
| #741 upstream issues of the IDE integration | open | A2.11, D3 |

---

## 7. Decisions, open questions and risks

### 7.1 Decisions only the user can make

| | Decision | Recommendation | Needed by |
|---|---|---|---|
| D1 | Which direction first | A. It gives agents value from code that exists. B waits on runtime API decisions; start those decisions and B1's in-memory work in parallel if wanted | Phase 0 |
| D2 | Which spec revisions | Dual-era on stdio (2026-07-28 and 2025-11-25); on HTTP too since A3.4; no deprecated features | A1.1 |
| D3 | An official SDK or our own layer | Our own thin Gson layer for A1, isolated; confirmed against the Java SDK 2.2.1 at A2.8 (4.2); not the Kotlin SDK while it is Tier 3 without modern MRTR | A1.1, again at A2.8 |
| D4 | Edit tools write to disk, or return edits | Write within the roots, return a summary diff | A2.2 |
| D5 | Tool names and the default set | The `xtc_` prefix; the ten of 4.3 | A1.4 |
| D6 | Where the Claude Code plugin lives (`lang/` in xvm, or its own repository) and whether it goes to a marketplace | Decided 2026-12-26: in `lang/` in xvm, installed from a checkout; since 2026-12-27 `lang/agent-plugin`, for Codex too; a marketplace later | 0.1 |
| D7 | A detached process (memory doubles beside an editor) or an attached mode | Detached first; attached through IntelliJ's `McpToolset` (A2.11), then A3.5 | A2.11 |
| D8 | Direction B's runtime APIs: stdin with an end, stderr, process spawning | For the runtime's owners; this plan only asks | B0 |
| D9 | Whether to list in the MCP Registry, and in which form | Later, after A2 | A3.6 |

### 7.2 Open questions, and where the notes disagree

Resolved here, where the codebase note assumed what the spec note corrects:
- **`initialize`:** the codebase note builds the server "on MCP `initialize`"; modern has no
  handshake, so the server starts at process start (4.1).
- **Logging:** its client stub sends logging notifications and its gap B-2 lists "lifecycle …
  logging"; both are deprecated or gone, so logs go to stderr and the handshake is a legacy add-on (2.3).
- **Sessions:** it asked about "MCP's session header"; `MCP-Session-Id` is legacy HTTP only (A3.4).
- **Framing:** it asked whether stdio is newline-delimited; it is (4.2).
- **Roots:** it maps "MCP roots ↔ `workspaceFolders`"; roots are deprecated, so arguments come first (4.8).

Still open:
1. **The VS Code API:** the codebase note says "VS Code ≥1.101"; the spec note found neither stability
   nor a minimum engine. Check at `^1.140.0` (A2.9).
2. **Conformance:** is there a stdio server runner, and do the server scenarios need a fixture server
   with named test tools *(inferred)*? Read `SDK_INTEGRATION.md` (A2.8).
3. **Client eras:** which revision do JetBrains AI Assistant and JetBrains' MCP server speak? VS Code
   1.151.1's client speaks 2025-11-25 only, by the revisions in its code (2026-12-26).
4. **Claude Code's LSP client:** what it sends and answers (3.2); Phase 0.1 finds out.
5. **JetBrains' generic tools:** do `get_file_problems` and `rename_refactoring` work for LSP4IJ-backed
   Ecstasy already? Answered 2026-12-27, IntelliJ 2026.2.3 with LSP4IJ 0.31.1, for one file open in an editor:
   `get_file_problems` and `lint_files` give the compiler's problems, `get_symbol_info` a method's signature, and
   `build_project` builds with our build and gives its errors. `rename_refactoring` finds no Ecstasy symbol, and
   `search_symbol` finds none or only the file. So ours are needed for search, references and edits, beside
   members, tests, runs and debugging.
6. **The Java SDK on one stream:** can its legacy and modern servers share one stdio stream behind a
   demultiplexer of ours?
7. **SDK details:** the Kotlin SDK's license (Apache-2.0 badge, a mixed transition in LICENSE); the
   exact dependencies and jar size each SDK would add.
8. **Start-up time** to a first answer and a first diagnostics result, against the hosts' limits (A1.2):
   answered in A1.2, 0.23 s and 21 s on `manualTests`.
9. **The XDK distribution:** does it ship the language server jar? If so, an `xtc mcp` launcher is possible.
10. **Position bases:** 1-based text beside #1005's zero-based JSON; confirm in A1.4. Answered in A1.6:
    every tool's text is 1-based, as `line:column` or `path:line`; the JSON comes with A2.4.
11. **Inferred, not run:** doc comments are absent from `.xtc`; a JSON-only xenia POST endpoint works
    today; the fat jar carries Jetty through the shaded javatools jar; lib_crypto gives Ecstasy code an
    HMAC.

### 7.3 Risks

- **Spec churn.** 2027-03-30 may change the tool-result shape and the stdio binding; the Java SDK's
  modern API may change until 3.0. Mitigation: isolated layers (A1.1), pinned versions, A3.7.
- **Ecosystem mid-migration.** Clients that probe and clients that do not must both work; silence
  stalls probes, and Claude Code may skip probing a stdio server for a week after it exits when asked.
  Mitigation: dual-era from day one, prompt answers, no exit on unknown methods.
- **One compile lane, and memory.** A long build delays fresh queries; a detached server beside an
  editor doubles memory. Mitigation: concurrent queries on published analyses; the attached routes
  (A2.11, A3.5); parallel.md's P3.2.
- **Stdout corruption.** One stray print kills stdio. A is safe by redirection plus workers; B has no
  such escape inside Ecstasy until B0.2 and B0.3.
- **Stale answers that look right.** The disk is the agent's truth, and the server expects a client
  watcher. Mitigation: snapshots before every call (A1.3), with a test for each kind of change.
- **Output size, tool count, host differences.** Hosts cut large results, every tool costs context, and
  Copilot shows no prompts. Mitigation: ten default tools, limits and cut notices, opt-in groups,
  essentials as tools.
- **Security.** Build, test and run execute arbitrary code; workers isolate crashes and hangs, not file
  or network access. Source comments and program output reach the model as tool results, and tool
  annotations are only hints. Mitigation: paths confined to the roots; HTTP loopback-only with Origin
  checks; nothing runs without a tool whose description says it runs code; in B, nested containers can
  sandbox generated code.
- **`internal` coupling.** The façade depends on one module's internals; acceptable because it shares
  that module's tests, and a refactor of the server moves it too.
- **Sequencing with open PRs.** #891, #910 and #911 change `XdkAdapter` and the embedding API; #1058
  changes repository constructors. Build on `xtc/build` and the `Adapter` methods those PRs keep.
- **Java 25 for users** is friction for a one-line install; the editors handle it, and the Claude Code
  launcher must.
- **Direction B's runtime maturity:** the open xenia issues, a console that cannot express end of
  input, an HTTP client without streaming, no processes, the JIT out of scope. Every B phase past B1's
  in-memory work waits on someone else's decision.

---

## 8. Sources

The specification is at `https://modelcontextprotocol.io/specification/2026-07-28/` (`S/` below)
unless named. All were cited by the spec note on 2026-12-24.

| Topic | URLs |
|---|---|
| Changes, versions | `S/changelog`; https://blog.modelcontextprotocol.io/posts/2026-07-28/; https://modelcontextprotocol.io/specification/versioning; `S/basic/versioning` |
| Base, patterns | `S/basic/index`; `S/basic/patterns`; `S/basic/patterns/mrtr`; `S/basic/patterns/subscriptions`; `S/basic/patterns/cancellation`; `S/basic/patterns/progress` |
| Server | `S/server/discover`; `S/server/tools`; `S/server/resources`; `S/server/prompts`; `S/server/utilities/caching`; `S/server/utilities/pagination` |
| Client | `S/client/elicitation`; `S/client/roots` |
| Transports, auth | `S/basic/transports/stdio`; `S/basic/transports/streamable-http`; https://modelcontextprotocol.io/specification/2025-11-25/basic/transports; `S/basic/authorization` |
| Schema | https://github.com/modelcontextprotocol/specification/tree/main/schema/2026-07-28 |
| Extensions | https://modelcontextprotocol.io/extensions/overview; https://modelcontextprotocol.io/extensions/tasks/overview; https://modelcontextprotocol.io/extensions/client-matrix |
| Roadmap | https://modelcontextprotocol.io/development/roadmap; https://modelcontextprotocol.io/community/release-cycle |
| SDKs | https://modelcontextprotocol.io/docs/sdk; https://modelcontextprotocol.io/community/sdk-tiers; https://github.com/modelcontextprotocol/java-sdk (releases/tag/v2.2.0, docs/server-modern.md); https://github.com/modelcontextprotocol/kotlin-sdk (releases/tag/0.17.0); https://ts.sdk.modelcontextprotocol.io/v2/protocol-versions |
| Conformance | https://github.com/modelcontextprotocol/conformance (requirements/2026-07-28.yaml, SDK_INTEGRATION.md) |
| Inspector, registry, security | https://modelcontextprotocol.io/docs/2026-07-28/tools/inspector (and /protocol-eras); https://modelcontextprotocol.io/registry/package-types; https://modelcontextprotocol.io/docs/2026-07-28/tutorials/security/local-server-security |
| Claude Code | https://code.claude.com/docs/en/mcp; https://code.claude.com/docs/en/plugins-reference; https://code.claude.com/docs/en/plugins/code-intelligence; https://code.claude.com/docs/en/tools-reference; https://claude.com/plugins/kotlin-lsp |
| VS Code | https://code.visualstudio.com/api/extension-guides/ai/mcp; https://code.visualstudio.com/docs/agents/reference/mcp-configuration; https://code.visualstudio.com/api/extension-guides/ai/ai-extensibility-overview |
| JetBrains | https://www.jetbrains.com/help/idea/2026.3/mcp-server.html; https://www.jetbrains.com/help/mps/writing-mps-mcp-tools-plugin.html; https://www.jetbrains.com/help/ai-assistant/mcp.html |
| Prior art | https://go.dev/gopls/features/mcp; https://github.com/golang/tools/blob/master/gopls/internal/mcp/mcp.go; https://github.com/dart-lang/ai/tree/main/pkgs/dart_mcp_server; https://oraios.github.io/serena/01-about/035_tools.html; https://github.com/isaacphi/mcp-language-server |
| Tool design | https://www.anthropic.com/engineering/writing-tools-for-agents; https://www.anthropic.com/engineering/code-execution-with-mcp |

Repository, read at `origin/master` eaa839b003:
- `lang/lsp-server/README.md`, `lsp/server/XtcLanguageServerLauncher.kt`, `lsp/cli/StdioDebugAdapter.kt`
  and `lsp/run/RunWorker.kt`;
- `gradle/libs.versions.toml`, `lang/lsp-server/build.gradle.kts`, `lang/intellij-plugin/build.gradle.kts`
  and `lib_cli/src/main/x/cli.x`;
- `~/parallel.md` and `~/dirfilerepo.md`, for the compile lane and the repository constraints.
