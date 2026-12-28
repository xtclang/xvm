# Coding agents

A coding agent such as Claude Code, Codex, GitHub Copilot, Cursor or JetBrains AI Assistant can use
the Ecstasy language server through the [Model Context Protocol](https://modelcontextprotocol.io)
(MCP). With it, the agent sees the compiler's errors and finds and reads declarations, the XDK's
among them. It can list a declaration's uses before changing it, and build, test and run your
modules. It can rename a declaration, apply a quick fix or refactoring, and format files, which the
server writes. Other edits the agent makes with its own tools, and the server reads the files from
disk before each call.

## What the agent gets

| Tool | What it answers |
|---|---|
| `xtc_status` | the server's version and state, the workspace's folders and its source modules |
| `xtc_diagnostics` | the problems of the files as they are on disk, by file |
| `xtc_search` | the declarations of the workspace and its libraries, the XDK's among them, by name |
| `xtc_describe` | one declaration, by the name that `xtc_search` gives |
| `xtc_references` | a declaration's uses in the workspace |
| `xtc_outline` | what a file, a folder or a module declares, with its signatures |
| `xtc_hierarchy` | a type's supertypes or subtypes, or a method's callers or callees, as a tree; of a library's type, its subtypes in the workspace (`explore`) |
| `xtc_implementations` | what implements an interface or a method, or extends a class, a library's too (`explore`) |
| `xtc_members` | a type's members, the inherited ones too, each with its signature and the type it comes from (`explore`) |
| `xtc_inferred_types` | the types the compiler infers for a file's `val` and `var` declarations (`explore`) |
| `xtc_rename` | renames a declaration and its uses, as the editors' Rename does, and writes the files |
| `xtc_fix` | the quick fixes and refactorings at a place or a selection; applies the one named, and writes the files |
| `xtc_format` | formats files with their `.editorconfig` settings, and writes those that change |
| `xtc_docs` | notes on writing Ecstasy, the language's docs, and what a diagnostic code means |
| `xtc_check_snippet` | the errors and warnings of a piece of Ecstasy that no file holds, compiled apart (`project`) |
| `xtc_build` | each module's build, into the server's memory, and with `write` to `.xtc` files in each workspace folder's build folder |
| `xtc_test` | a module's xunit tests: the counts, and each failure with its message and place |
| `xtc_run` | a module's run, with input; one that still runs goes on under a run ID |
| `xtc_debug` | where a program, or a test, stops at a breakpoint or an exception: the source lines, the variables and the stack; and steps it on (`debug`) |
| `xtc_evaluate` | the values of expressions in any frame of a program that `xtc_debug` stopped (`debug`) |
| `xtc_new_project` | a new project in a folder of the workspace, as the editors' New Project makes one (`project`) |
| `xtc_disassemble` | the compiled code of a module's methods, a workspace module's or a library's, with no build first (`project`) |

The tools marked `debug` are off until you turn their group on. You can turn those marked `explore` and
`project` off, as [Choose the tools](#choose-the-tools) shows.

`xtc_status` to `xtc_inferred_types`, `xtc_docs`, `xtc_check_snippet` and `xtc_disassemble` only
read, and their annotations say so. `xtc_rename`, `xtc_fix` and `xtc_format` write your files,
`xtc_new_project` writes a new folder, `xtc_build` writes the build output when asked to, and
`xtc_test`, `xtc_run`, `xtc_debug` and `xtc_evaluate` run your code, so your agent may ask you before
it calls them.

The three edit tools write only inside the workspace's folders, and answer with a diff of what they
wrote. Before a rename, the compiler checks it over every module of the workspace that can use the
declaration, and the server refuses a rename that would change what another name means.

The server tells the agent which tool to call when: `xtc_status` first, `xtc_docs`'s notes before
it writes Ecstasy, `xtc_references` before it changes a declaration, and `xtc_diagnostics` after
each edit. Places are `path:line:column`, counted from 1, with paths relative to a workspace folder.
A long answer is cut, and says how to narrow it.

If your agent supports MCP resources, you can also give it a text yourself. The server has the docs,
as `xtc://doc/notes` and `xtc://doc/guide/testing`, what a diagnostic code means, as
`xtc://code/COMPILER-01`, and the sources of the XDK's libraries, as
`xtc://xdk/ecstasy/collections/List.x`. In Claude Code, mention one with `@`. GitHub Copilot doesn't
offer them; there, the agent finds the same texts with its tools.

If your agent supports MCP prompts, you can start three tasks by name: `write`, with what the code is to do,
`fix`, which fixes the compiler's errors and warnings, and `test`, with the class or method to test. Each tells
the agent in which order to use the tools. In Claude Code, they are `/mcp__ecstasy__write`,
`/mcp__ecstasy__fix` and `/mcp__ecstasy__test`. The agents that IntelliJ and VS Code host don't get them, as the
editors offer only the tools.

## Choose the tools

Each tool's definition takes room in the model's context, whether the agent uses the tool or not. The tools
that most tasks need are always on, and take about 4,600 tokens. The others come in three groups, which you
can turn on and off:

| Group | At first | The agent uses it when it | Takes about |
|---|---|---|---|
| `explore` | on | works in code that it doesn't know: it finds what implements a type, who calls a method and what a type has, which a text search can't tell | 1,500 tokens |
| `project` | on | starts a new project, tries out code before it writes a file, or looks at compiled code | 800 tokens |
| `debug` | off | looks for a bug that the tests' failures and the program's output don't explain | 1,100 tokens |

The agent can't tell you that a group is off, so turn `debug` on when you want it to use the debugger. Each
of these names all the groups that are on:

- In IntelliJ: **Settings | Languages & Frameworks | Ecstasy | Coding Agents**
- In VS Code: the setting `xtc.agents.toolGroups`, as `["explore", "project", "debug"]`, or `[]` for none
- In Claude Code or Codex with the Ecstasy plugin: the variable `ECSTASY_TOOLS`, as
  `ECSTASY_TOOLS=explore,project,debug`, or `none`, in the environment where you run `claude` or `codex`
- Elsewhere: the server's command line, as `--tools=explore,project,debug`, or `--tools=none`, before the folder

## IntelliJ

The Ecstasy plugin adds the tools to the IDE's own MCP server. Turn it on in **Settings | Tools | MCP
Server**, and connect your agent there: **Auto-Configure** sets up the agents that the page lists, and
**Copy Config** gives the entry for another. **Exposed Tools**, below that page, can turn single tools
off.

The tools work on the project's own language server, so they see what you have typed and not saved.
Before a tool that writes files or runs code, the IDE saves the open files. Before a tool runs code, it
asks you, until you turn that off on the **Coding Agents** page. The question is the Ecstasy plugin's own,
so brave mode in **MCP Server** does not stop it. All this is so for an agent outside the IDE too, such as
Claude Code in a terminal, once it is connected to the IDE's MCP server.

## Visual Studio Code

The Ecstasy extension gives the tools to the agents that VS Code hosts, such as Copilot's agent mode, with
nothing to set up. They work on the editor's own language server, so they see what you have typed and not
saved. Before a tool that writes files or runs code, VS Code asks you, and saves the open files.

### An agent in VS Code's terminal

An agent that VS Code does not host, such as Claude Code in its terminal, can use the same server, with no
second compiler and with what you have not saved. Turn on `xtc.agents.http` in your user settings, and open a
new terminal: it has the server's address as `XTC_MCP_URL` and its token as `XTC_MCP_TOKEN`. For Claude Code,
put this in `.mcp.json` in the project. It holds neither the address nor the token, so you can commit it:

```json
{
    "mcpServers": {
        "ecstasy": {
            "type": "http",
            "url": "${XTC_MCP_URL}",
            "headers": { "Authorization": "Bearer ${XTC_MCP_TOKEN}" }
        }
    }
}
```

- VS Code does not ask before such an agent changes files or runs code: the agent asks in its own way.
- Nothing saves your files for it. Its tools answer for what you have typed, and refuse to change a file with
  unsaved changes.
- Each window has an address and a token of its own, which last until its language server stops. After
  **Restart Language Server** or **Reload Window**, open a new terminal, and start the agent there.
- Claude Code with the Ecstasy plugin starts a server of its own. Use one of the two, or it gets each tool twice.

## Requirements

In IntelliJ and VS Code, the plugin and the extension have what the tools need. Elsewhere, you need:

- **Java 25 or later**, to run the server.
- **The server's jar.** MCP is not in a release yet: build the jar with
  `./gradlew :lang:lsp-server:fatJar -PincludeBuildLang=true -PincludeBuildAttachLang=true`, which
  writes `lang/lsp-server/build/libs/lsp-server-<version>-all.jar`. The
  [server's README](../../lsp-server/README.md#building-and-testing) says more.

## Claude Code

The Ecstasy plugin for Claude Code adds this server and the Ecstasy language server. From the second,
Claude gets the errors of each `.x` file it edits without asking, and go to definition, references
and symbols. Install it from a checkout of the [repository](https://github.com/xtclang/xvm):

```bash
claude plugin marketplace add /path/to/xvm/lang/agent-plugin
claude plugin install ecstasy@xtclang
```

The plugin finds Java 25 through `JAVA_HOME` or the path. The server's jar, which has the compiler and
the XDK's libraries in it, is not part of the plugin: the plugin downloads it the first time it starts.
Set one of these in the environment where you run `claude` to choose the jar:

| Setting | The jar |
|---|---|
| none | The release of the plugin's own version |
| `ECSTASY_SERVER_VERSION=0.5.3` | That release |
| `ECSTASY_SERVER_VERSION=snapshot` | The latest nightly build of master. Each start looks for a new one, and goes on with the one it has when it can't get it in 20 seconds |
| `ECSTASY_SERVER_JAR=/path/to/the.jar` | A jar that you have, such as one you built. Nothing is downloaded |

Until a release has MCP, use a snapshot or a jar you built. Check the server with `/mcp`, which lists it as
`plugin:ecstasy:ecstasy`.

Claude Code tells the language server only of the files that Claude edits itself. After a change from
elsewhere, such as `git checkout`, `xtc_diagnostics` is the one to trust: it looks at the disk first.

## Codex

The same plugin gives Codex the tools. Codex runs no language servers, so it learns of errors when it calls
`xtc_diagnostics`. Install the plugin from a checkout of the [repository](https://github.com/xtclang/xvm):

```bash
codex plugin marketplace add /path/to/xvm/lang/agent-plugin
codex plugin add ecstasy@xtclang
```

It finds Java 25 and gets the server's jar as the plugin for Claude Code does, with the same settings, in the
environment where you run `codex`. The server works on the folder where Codex does. Check it with `/mcp`, which
lists the server as `ecstasy`.

## Add the server to another agent

The agent starts the server as `java -jar lsp-server-<version>-all.jar --mcp <folder>`, with your
project as the folder. Most agents take it as this entry under `mcpServers`, with your own paths.
`command` must run Java 25: `java` on the path, or its full path.

```json
{
    "mcpServers": {
        "ecstasy": {
            "type": "stdio",
            "command": "java",
            "args": ["-jar", "/path/to/lsp-server-all.jar", "--mcp", "/path/to/project"]
        }
    }
}
```

| Agent | Where the server goes | The project folder |
|---|---|---|
| Claude Code, without the plugin | `.mcp.json` in the project, or run `claude mcp add ecstasy -- java -jar /path/to/lsp-server-all.jar --mcp "$PWD"` in the project | in `.mcp.json`, an absolute path, or leave it out: Claude Code starts the server in the folder where you run `claude`; the shell expands `"$PWD"` when you add the server |
| Codex, without the plugin | `codex mcp add ecstasy -- java -jar /path/to/lsp-server-all.jar --mcp`, which writes it to `~/.codex/config.toml` as `[mcp_servers.ecstasy]`, for every project | leave it out: Codex starts the server in the folder where it works |
| GitHub Copilot in VS Code | nowhere, with the Ecstasy extension; without it, `.mcp.json` at the workspace root | the extension's tools have the workspace's folders; in `.mcp.json`, an absolute path: that file takes no `${...}` variables |
| Cursor | `.cursor/mcp.json` in the project, also with the Ecstasy extension, as Cursor's agent doesn't get an extension's tools | `${workspaceFolder}`, the folder that holds `.cursor/mcp.json` |
| JetBrains AI Assistant | Settings \| Tools \| AI Assistant \| Model Context Protocol (MCP): Add, STDIO, then the entry without `type` | leave it out, and set Working directory to the project and Server level to the current project |

To check that the agent sees the server, ask it to call `xtc_status`.

### Over HTTP

An agent can also reach a server that you start yourself, which several agents can then share. Start it in one
terminal, and add it to Claude Code or Codex in another:

```bash
export XTC_MCP_TOKEN=$(openssl rand -hex 32)   # the same value in both terminals
java -jar /path/to/lsp-server-all.jar --mcp --http=7420 /path/to/project

claude mcp add --transport http ecstasy http://127.0.0.1:7420/mcp --header 'Authorization: Bearer ${XTC_MCP_TOKEN}'
codex mcp add ecstasy --url http://127.0.0.1:7420/mcp --bearer-token-env-var XTC_MCP_TOKEN
```

Both read the token from the variable each time they start, and keep only its name in their settings. For Claude Code
the single quotes see to that. It adds the server to the project in whose folder it is run, and Codex to every project.

Only programs on your machine can reach the server, and they need the token: the tools write files and run programs,
so keep it to yourself. A client of an earlier revision of MCP than 2026-07-28 works too, as Codex is by default. Ctrl+C
stops the server.

### Several agents on one server

Share a server between agents that work on the same files at the same time, such as Codex and Claude Code side by side in
one project. Your code is then compiled in one process instead of one for each agent, each agent's answers take in what
the others changed, and their renames and fixes don't collide. Agents that work on different things are better off with a
git worktree each, and a server each. In one folder, an agent's half-made change is an error in every other agent's build.

- **Reading.** Calls run side by side. One that another agent's edit overtakes starts again by itself, for the files as
  they are then.
- **Editing.** `xtc_rename`, `xtc_fix` and `xtc_format` run one at a time, each on the files as the last one left them.
  When two agents rename the same method, the second is told that no declaration has that name any more. The server
  can't do this for what agents edit with their own tools: two that write one file can overwrite each other.
- **Programs.** At most four run at once for all agents together, test runs among them, and a fifth is refused.
  `xtc_status` lists the programs, so that an agent can stop one that another left running.
- **The log** says which agent called what: see [Following an agent](../../lsp-server/README.md#following-an-agent).

## A program that keeps running

`xtc_run` waits for a program to end, 30 seconds after its build by default. A program that runs
longer, such as a server or one that waits for input, goes on under a run ID. The agent can then
read its new output, send it input, or stop it. A run is forgotten once a call has said that it
ended. One that no call asks about for 10 minutes is stopped.

## Debugging

With the group `debug` [on](#choose-the-tools), the agent can find a bug by stopping the program instead of printing from it.
`xtc_debug` starts a module, or some of its tests, and stops at breakpoints and exceptions. A
breakpoint can have a condition or a hit count, or print a message in place of stopping. Each answer
shows the source around the stop, the variables and the stack. The agent then steps, continues or
pauses, and evaluates expressions in any frame with `xtc_evaluate`. An expression that calls a method
runs your code, for 30 seconds at most, and only when the agent asks for that.

Without other instructions, a program stops where it throws an exception that nothing catches. A
failed test's exception is caught by xunit, so the agent names its class, or asks for all exceptions.
A debugged program gets no console input, so one that reads it waits until it is stopped. A program that
no call asks about for 10 minutes is stopped.

Ask for it in your own words: *"Debug the test `averages` in `Shop`, and tell me what `total` and
`count` are where it fails."*

## Troubleshooting

- **The agent lists no `xtc_` tools, or says that the server didn't start.** Run its command in a
  terminal. The server prints its version, its folders and its log file on stderr, then waits for
  an agent on stdin; Ctrl+D ends it with exit code 0. `Not a folder` and exit code 2 mean that the
  folder is wrong. An error from `java` means that `command` doesn't run Java 25.
- **`xtc_status` says that the server still starts.** A tool that needs the server waits for it.
  A first start over a large project takes longer.
- **The plugin's server doesn't start in Claude Code or Codex.** Its start script says why: that it found no
  Java 25, or could not download the jar. `claude --debug` shows that. Codex says only that the connection
  closed, so run the script yourself, where you run `codex`:
  `bash /path/to/xvm/lang/agent-plugin/scripts/ecstasy-server.sh /tmp/ecstasy --mcp`. A download that was cut
  short goes on from there when the agent starts again.
- **A large project runs out of memory.** Give the server more: add `-Xmx2g`, say, before `-jar`
  in `args`.
- **The server's log** is the file that `xtc_status` names, under `~/.xtc/logs/lsp/`.
