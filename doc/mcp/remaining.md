# Remaining work

Refinements and future work on `lagergren/mcp`, as one list to tick off. The main work is
[the plan](xtcmcp.md)'s roadmap, step by step, each step a commit, ticked in the plan. What a step
leaves open, or what turns up along the way, goes here, to pick up between steps. When you tick
an item, add the commit that closes it.

## 1. Decisions put off

- [ ] **Structured content.** The tools return readable text, with 1-based `line:col`. JSON beside
  it would be the server's own LSP objects, as `xtc build --diagnostics json` (#1005) already gives
  them: diagnostics by URI, zero-based ranges, LSP severities. The spec says a tool that returns
  structured content should also return it serialized in a text block, which would double each
  result. Parked with A2.4 (2026-12-26): the hosts give their model one of the two, not both. Claude
  Code, VS Code's Copilot and Codex give it only `structuredContent` when a result has it, and drop
  the text (anthropics/claude-code#55677, microsoft/vscode#290063, both open); Cursor, Gemini CLI
  and LangChain's adapter give it only the text. Structured content would replace, in the first
  three, the text that a model is meant to read: 1-based places, the notices of cut lists, the next
  tool to call. Take it up when those hosts give the model both, or as an opt-in for clients that
  call the tools from code, which want the data and read no text.
- [ ] **`xtc_status` right after start** says the server still starts, and it never waits. An agent's
  first call usually comes seconds after its host starts the server, by which time the server is
  ready (0.8 s on `manualTests`); the Inspector's comes at once. Decide whether it should wait a
  little.
- [ ] **Paths with several workspace folders.** A path is shown relative to the innermost folder that
  holds it, so two folders' `src/App.x` look alike, and a relative path given to a tool is read in
  the first folder that has it. Fine for one folder, which is the common case.
- [ ] **The tool prefix** `xtc_` (the plan's D5).
- [ ] **An `xtc_bundle` tool**, as `xtc bundle` merges compiled modules into one multi-module `.xtc`,
  in the `project` group. Not made yet: bundling is packaging when something ships, not a step of
  writing code; no Gradle task of the plugin bundles either, and a host with a shell runs
  `xtc bundle` itself. Made, it would bundle the modules the server has compiled, from memory
  (`FileStructure.merge`, as `xtc bundle`'s `Bundler` merges them), into a file the call names

## 2. Limits that finished steps left

- [ ] A1.2: not yet tried in a host (Claude Code, VS Code, Cursor, Codex, Gemini CLI); only the MCP
  Inspector CLI 2.20.0 so far.
- [ ] A1.2: no Gradle build model; the workspace's modules come from discovery, as in an editor
  without one.
- [ ] A1.3: resource folders outside the workspace folders, which the server asks an editor to watch
  separately, are not looked at.
- [ ] A1.3: files under directories that discovery skips are not looked at, though an editor's `**/*`
  watcher sees them.
- [ ] A1.4: `xtc_diagnostics` lists no related information, and its excerpt is a problem's first line
  only.
- [ ] A1.4: `xtc_search` counts at most 100 of the libraries' symbols, as many as the language
  server's library search returns (`XdkLibrarySources.SYMBOL_LIMIT`), so a count over them is a floor.
- [ ] A1.4: an attached source's declarations show as `ecstasy-library:` URIs, which a host's file
  tools cannot read; the read-only copy of each such file, which the server writes, could be shown
  instead, as the bundled libraries' copies are.
- [ ] A1.4: overloads share a qualified name; a handle with parameter types (the plan's 4.3) waits
  until a tool needs more than `path:line` to tell them apart.
- [ ] A1.4: `xtc_describe` ends a declaration's source at the line that closes its first brace, or at
  a semicolon before any brace, up to 20 lines; a brace in a string or a comment misleads it. The
  declaration's full range, which the language server has, would end it exactly.
- [ ] A1.4: `xtc_describe` shows no source for an attached source's declaration, whose
  `ecstasy-library:` URI names no file (see the attached sources' URIs above).
- [ ] A1.4: `xtc_outline` shows no signatures: the compiler-backed adapter gives its document
  symbols no `detail` (`SymbolInfo.typeSignature`), which only the tree-sitter and mock adapters
  set. Giving them one would show in the editors' outlines too; until then `xtc_describe` gives a
  declaration's signature.
- [ ] A1.4: `xtc_references` finds nothing while the declaration's module, or a module that depends
  on it, fails to compile, as their uses are unknown. A module that fails elsewhere leaves them since
  #1159 (#1158). #850, which keeps the last good analysis, would answer then too.
- [ ] A1.4: `xtc_docs` serves the user guide's pages that `DocsTool.kt`'s topics list, and
  `doc/x.md`, the language's design as a draft of 2018. A new guide page is served once it is listed
  there, and #1011's guide, once it is written, as a topic of its own.
- [ ] A1.4: `xtc_docs` matches a query's words in the text, ignoring case: no stemming, so `tests`
  doesn't find `test`, and a word of one or two letters counts only in the phrase.
- [ ] A1.4: a change to the documents that `xtc_docs` serves (`doc/x.md`, `doc/bnf.x`,
  `doc/xtc-cli.md`, `doc/llm/ecstasy-skill.md`) doesn't run lang's CI jobs, though the server's jar
  carries them and `WorkspaceToolsTest` reads some of their headings. Add them to lang's inputs in
  `ci-changes.py` before this branch goes to master.
- [ ] A1.5: `xtc_build` lists the build's errors and warnings one line each, up to 20, and leaves
  their source lines to `xtc_diagnostics`.
- [ ] A1.5: a folder whose Gradle build has another XDK, or whose modules replace the XDK's own, is
  refused with the server's reason, as in the editors; no tool runs its Gradle build.
- [ ] A1.5: a cancelled `xtc_build` cancels its `xtc/build` request, which stops the build as an
  editor's cancel does; no test holds a build long enough to cancel it.
- [ ] A1.5: `xtc_test` runs the modules one after another, all within one `wait`, which covers their
  builds too. Its progress counts steps, a module's build and each finished test, with no total,
  though the tests tree could give one.
- [ ] A1.5: `xtc_test` shows a failure's stack down to xunit's own frames, at most 12 lines, and only
  counts the run's output unless `output` asks for it; the output keeps its first 2,000 characters
  and its last 4,000.
- [ ] A1.5: a cancelled `xtc_test` stops its run, which was checked over stdio by hand; no test
  cancels a call. `WorkspaceToolsTest` checks the stop at `wait`'s end, with a test that never ends.
- [ ] A1.5: `xtc_run` stops a run that no call asks about for 10 minutes, a fixed time that no test
  waits for: the timer is untested, while the `xtc/stopRun` that it sends is the one that `action`
  stop sends, which a test checks. It keeps any number of runs at once.
- [ ] A1.5: `xtc_run`'s `wait` counts from the program's start: the call waits for the build in any
  case, as there is no run to name before it.
- [ ] A1.5: a run's output keeps its first 2,000 characters and its last 4,000; a call reads on from
  where the last one stopped, and says how much it leaves out. The MCP Tasks extension (A3.2) would
  carry a run that outlives its call in place of `runId`.
- [ ] A1.6: `detail` is on `xtc_diagnostics`, `xtc_describe` and `xtc_references`, whose source
  lines make most of their size. `xtc_search` is one line a symbol, and `xtc_outline` has `depth`;
  `xtc_test` has `output`.
- [ ] A1.6: a tool's unexpected failure is an error result that names the failure's message, not
  its type or stack, which the server logs; a message-less failure shows its class's simple name.
- [ ] A1.6: the instructions are 968 characters. No host that we know of documents a limit
  for them; check once the plugin of A1.9 is tried in Claude Code.
- [ ] A1.9: two hosts ran the server on 2026-12-25. Claude Code 2.1.358: `claude mcp add` (local
  scope) and `claude mcp list` connected, also with `MCP_PROTOCOL_NEGOTIATION=legacy`. Codex
  0.173.0: `codex exec` with the server given by `-c` called `xtc_status` and `xtc_diagnostics`.
  Copilot in VS Code, Cursor and JetBrains AI Assistant follow their docs of that day and are
  untried. Cursor's docs now live at docs.grok.com, as "Grok Build", with Cursor's
  `.cursor/mcp.json`. A scripted `codex exec` needs `< /dev/null`: it reads more prompt from a stdin
  that is not a terminal, and waits.
- [ ] A1.9: the guide says that MCP is not in a release, and how to build the jar; say where to
  download it once a release, or master's snapshot, carries it.
- [ ] A1.9: a shared `.mcp.json` can't name the project folder portably. Copilot's workspace-root
  form rejects `${...}` variables, and doesn't document a stdio server's working directory, which
  `--mcp` without a folder serves, so the guide gives an absolute path. Claude Code sets
  `CLAUDE_PROJECT_DIR` only in the server's own environment, so `${CLAUDE_PROJECT_DIR}` in `args`
  doesn't expand; but 2.1.358 starts the server in the folder where `claude` runs (an entry without
  a folder served it), which its docs don't say, and the guide relies on. A server that read `CLAUDE_PROJECT_DIR` itself would know the host, which the plan
  leaves to packaging; MCP's roots would do it host-neutrally, but 2026-07-28 deprecates them.
- [ ] A2.2: the edit tools have no preview. A call writes, then answers with the diff; a dry run that
  answers the diff without writing would let an agent show it first, and `xtc_format` has no check
  mode like the formatter command's `--check`
- [ ] A2.2: `xtc_fix` applies one action at a time, by its exact title; no "fix all" of a kind in a
  file, and it lists actions without the diagnostics that each resolves
- [ ] A2.2: an edit that creates or deletes a file, or has a snippet, is refused; none of the
  server's does that today
- [ ] A2.2: no tool moves files (`xtc/renameFiles`); a rename moves only what is named after what it
  renames
- [ ] A2.2: the server is told of each file written, which a look at the disk could miss within one
  timestamp tick; no test shows that the explicit event is needed, as the inode change time catches
  every write on the filesystems we test on
- [ ] A2.2: a write that fails part way leaves what it wrote, and says what it did; there is no
  undo. Each file is written at once, by the formatter command's `rewrite`
- [ ] A2.2: the rename's note of outside uses reads as the editors' does, "Ecstasy: modules outside
  the workspace …", with the MCP server's own advice at its end (`xtcAddConsumers`)
- [ ] A2.9: no test starts the server through VS Code or calls a tool from Copilot: the test profile
  turns VS Code's AI features off, and Copilot needs a signed-in account. The suite starts the
  server from the resolved definition; VS Code's log of that run has the server's log file
  (`mcpServer.xtclang.xtc-languageEcstasy.log`), so VS Code registered it
- [ ] A2.9: the server is a second JVM with its own compiler beside the language server's (the plan's
  D7), started when an agent first needs it; no setting turns the offer off, as VS Code's own MCP
  settings and the tool picker do
- [ ] A2.9: a change of `xtc.java.home` or the JVM options applies when the server next starts; the
  definition does not change with them, so VS Code does not restart a running server
- [ ] A2.3: hierarchies and implementations are the workspace's declarations': a library type's
  subtypes in the workspace, or what in it implements a library interface, are not found from the
  library's declaration (the language server's hierarchies start in the workspace's compile)
- [ ] A2.3: a call hierarchy's nodes have names, not qualified handles (the server's call items have no
  `detail`); a type's have their handles
- [ ] A2.3: which groups the VS Code provider turns on: none, so far; VS Code's tool picker could take
  them all
- [ ] A2.3: the Inspector's check turns every group on, which `inspector.mjs` names; a new group must be
  added there
- [ ] A2.3: a disassembly prints an op's constant arguments as pool indexes (`#-18`) or `<label>`, not
  by name, as `xtc disass` does: an agent sees the ops' shape, not which method a call calls. Naming
  them is javatools' `Op.toString` work
- [ ] A2.3: `xtc_new_project` runs `XtcProjectCreator` in the MCP process, as the IntelliJ wizard runs
  it in the IDE's, and then tells the server of the files; no server request makes projects
- [ ] A2.3: the disassembly of a module that the server compiles with another XDK is refused, as its
  build is (the Gradle build mode); the code would be the bundled compiler's, not that build's
- [ ] A2.3: `xtc_members` shows types as the compiler resolves them: a typedef by what it names
  (`Int64` for `Int`), a type that a class narrows by the class that declares it (`Comparable` for
  `this:class(Comparable)`), and the compiler's own spelling for the rare kinds it does not render
  (annotated and access types, a recursive typedef). A source-faithful spelling needs the declaration's
  own type expressions, which the compiled structures do not keep
- [ ] A2.3: `xtc_members` gives no member a place in a file; `xtc_describe` on the member's name
  finds it, and overloads share that name (the 4.3 handle again)
- [ ] A2.3: `xtc_members` names, for an inherited member, the type of the body that the type uses (the
  nearest one up the chain), not every type that declares it, and leaves out the capped and validator
  methods and the members of a member, as a property's accessors are
- [ ] A3.3: `xtc_debug` gives a program no console input, sets no variable, and has no breakpoint on a
  change of a field, though the debug server has all three; it attaches to no program that something
  else started. A program that reads input waits for it until it is stopped.
- [ ] A3.3: a stop's stack ends at the outermost frame with source in the workspace, and counts the
  frames beyond it, xunit's under a test, which `xtc_evaluate` still reads by number. A value shows
  one level of its fields; the next takes another expression, as `cart.items[1]`.
- [ ] A3.3: a failed test's exception is one that xunit catches, so `xtc_debug` stops there only when
  `exceptions` names it. Stopping by default at an exception that leaves a test would need the debug
  server to tell xunit's catch from the program's own.
- [ ] A3.3: a debugged program that no call asks about for 10 minutes is stopped, by `xtc_run`'s timer,
  which no test waits for. Debugged programs count among the four that the server runs at once.
- [x] Master: a build compiles into memory and writes `.xtc` files only when asked, and a run takes the
  modules from memory: #1179, merged on 2026-12-26.
- [ ] Master, in review since 2026-12-26: tests run through the embedding API in the run worker, with
  the modules and the XDK in memory, not as an `xtc test` process (#1180), and each of two test runs
  at once has its own xunit folder (#1191, for #1190). Rebase this branch once they are merged:
  `xtc_test` goes through the server's `xtc/run` in either case, so only its tests may need a change.
- [ ] Master, not started: injections for the editors' runs, and `xtc_run`'s and `xtc_test`'s. Tests
  need only names and values beside xunit's own (`EmbeddingSupport.runTests`). An ordinary run is
  confined to its folder, which `xtc run` is not, so its injections need a decision on which of the
  two it follows.
- [ ] A2.7: over HTTP a client's leaving shows only when the server writes to it: at the next progress,
  or at a comment, one each 5 seconds. The first write after it can still succeed, so a cancel takes
  up to 10 seconds. The JDK's server gives no earlier sign.
- [ ] A2.7: a server over HTTP serves one set of folders to every client, and runs until it is stopped;
  no host starts one. A client that sends no progress token sees none, as over stdio.
- [ ] A2.7: tried with the Inspector and Claude Code only. Codex, VS Code, Cursor and JetBrains AI
  Assistant are untried over HTTP, and one that speaks only the legacy era is refused, with a message
  that says to use stdio.
- [ ] A2.8: the suite reads some answers loosely: it passed a server whose resources had the wrong
  text, which `McpServerTest` caught. It is no replacement for our own tests.
- [ ] A2.8: two scenarios outside the revision's required set fail, for want of their tools in
  `ConformanceServer`: a schema's JSON Schema 2020-12 keywords, and tool parameters that a client
  repeats as headers (`x-mcp-header`), which none of our tools asks for and the layer does not check.
  Tasks (an extension, A3.2) fail too. None of them counts in the check.
- [ ] A2.5: Claude Code 2.1.358 read `xtc://code/COMPILER-01` with its own tool for resources, and the
  Inspector reads one in each era. Not tried: an `@` mention, and whether a host completes a
  template's variable.
- [ ] A2.1: a build that a tool starts does not yield to the editor's work, as a query does: the editor's
  next compile waits for it, as for a build of its own.
- [ ] A3.5: a tool waits up to 5 s for the editor to read again an open file that changed on disk. If the
  user has unsaved changes in it, the editor never does, and the tool then answers for the user's text;
  only `xtc_status` says so.
- [ ] A3.5: the editor's client settles what some answers have: the kinds of code actions, whether an
  outline is a tree. Checked with what VS Code and LSP4IJ declare, not with a client that can do less.
- [ ] A2.10: the plugin's version, in `lang/claude-plugin/.claude-plugin/plugin.json`, names the release
  whose jar it downloads: 0.5.2, which is not out, and must be the first release with MCP. Until then
  it needs `ECSTASY_SERVER_JAR`. Raise it after each release; a plugin left behind runs the older jar.
- [ ] A2.10: `claude plugin marketplace add xtclang/xvm` needs a `.claude-plugin/marketplace.json` at the
  repository's root; until there is one, the plugin installs from a checkout.
- [ ] A2.10: the plugin runs two JVMs, one for each protocol, each with its own compiler. One that
  spoke both would need a process that outlives either connection (A3.5).
- [ ] A2.10: Claude Code reports to the language server only the files that Claude edits, so a file
  changed by a shell command or by git stays as it was for the diagnostics after an edit and for its
  LSP tool. The MCP tools look at the disk before each call. The language server could look too, for
  a client that declares no dynamic registration of watched files.
- [ ] A2.10: the start script is bash, so on Windows the plugin needs Git Bash or WSL, untried; and a
  first download slower than Claude Code's time for an MCP server to start is cut short, and goes on
  at the next start.
- [ ] A2.10: no test or CI job checks the plugin. `claude plugin validate lang/claude-plugin --strict`
  and `shellcheck` pass; the script was run by hand against release 0.5.1: a first download, one cut
  short, one damaged, no Java 25 and no such jar.
- [ ] A2.5: the XDK's sources are the ones that the server bundles, not those of a folder with another
  XDK, and no attached source or other dependency is a resource (the plan's A3.9).
- [ ] A2.5: `doc/x.md` is one resource of 209 KB, which a host may cut or refuse; its listing gives the
  size. `xtc_docs` gives it by section.
- [ ] A2.5: a resource is read on the thread that reads the input, so the first one of the XDK's sources
  holds up other requests while the bundled archives are unpacked. The whole test of the resources
  takes 0.9 s.
- [ ] A1.8: the Inspector calls only tools that answer without the language server (the list,
  `xtc_docs`, a refused `xtc_search`); a build, a test run and a program over stdio are A1.7's jar
  session, whose client is ours. Each call starts its own server (nine in all).
- [ ] A1.8: Dependabot opens no version updates for `lang/lsp-server/mcp-checks`; the Inspector and
  the conformance suite move by hand. GitHub's security alerts read its lockfile all the same. CI caches no npm downloads,
  so each lang core run installs them again.
- [ ] A1.8: the install skips every install script (`.npmrc`): the Inspector's own postinstall,
  which exits early in a dependency, and `fsevents`, an optional macOS file watcher. A later
  Inspector that needs one fails `mcpInspectorTest`, not silently.
- [ ] A1.7: the packaged jar's MCP cases run in `compilerStdioTest`, so a change that touches only
  the MCP code runs them only where lang's CI job runs that task. Their client is our own lines of
  JSON; the Inspector CLI comes in A1.8. The session over the jar calls its tools one after another;
  calls side by side are checked in process only (`McpServerTest`).
- [ ] A1.5: `xtc_test` finds a module's tests, and checks `tests`' selectors, in the tests tree of
  the module's latest analysis, which a module that doesn't compile still has; its run then says
  the build's errors. A selector that the tree lacks is refused, with the tree's selectors.
