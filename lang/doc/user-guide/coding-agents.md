# Coding agents

Codex, Claude Code and other coding agents can use the Ecstasy language server, the one behind the
IntelliJ plugin and the VS Code extension. It gives them tools over the
[Model Context Protocol](https://modelcontextprotocol.io) (MCP): the compiler's errors, the declarations
of your code and of the XDK, renames that the compiler checks, builds, tests, runs and a debugger. You
don't need an XDK for it, nor an editor, though both editors give their own agents the same tools.

## What it adds

An agent can work on Ecstasy without these tools: it searches the text of your files, edits them, and
runs `xtc` if it is installed. With them, it can ask the compiler instead:

| The agent wants to | On its own | With the tools |
|---|---|---|
| know what the XDK has | reads what it finds of the XDK's sources, or tries something and compiles it | looks up the declaration, with its signature, comment and source |
| find the errors | runs `xtc build`, with the modules in the order in which they depend on each other | asks once, for all modules, and gets each error with its place and source line |
| rename a declaration | searches for the name, and tells its uses from others of the same name | names the declaration; the compiler finds the uses, and refuses a rename that would change what another name means |
| run a failing test | runs `xtc test`, and reads its whole output | runs the tests that it names, and gets each failure with its place |
| see what a program does | adds printing to the code, and removes it again | stops it at a breakpoint or an exception, and reads the variables |

### What it changes in practice

We gave two agents five small jobs each, three times with the tools and three times without. All 60 runs did
their job right. These are the median times, in seconds:

| Job | Claude Code, with | without | Codex, with | without |
|---|---|---|---|---|
| Fix two modules that don't compile | 14 | 24 | 46 | 54 |
| Rename a method, in three small files | 17 | 38 | 26 | 23 |
| Rename a property, in a card game of 21 files | 56 | 136 | 68 | 74 |
| Fix the code that a failing test is about | 27 | 30 | 45 | 48 |
| Write a new function | 21 | 24 | 75 | 72 |

Claude Code took about half the time over all five, most of it saved on the renames. Codex took about the same time
with the tools as without. In both, times of the same job varied, in one case from 68 to 186 seconds, so small
differences mean nothing.

The trial does not show how it is in a large project, with the debugger, or without an XDK: `xtc` was installed for the
runs without the tools. It was made on 2026-12-28 with Claude Code (`claude-sonnet-5-6`) and Codex 0.173.0
(`gpt-6.2-astra`, reasoning effort `xhigh`).

## Set it up

| Your agent | What to do |
|---|---|
| works in IntelliJ, or is connected to it | turn on the IDE's MCP server: [IntelliJ](#intellij) |
| works in VS Code, as Copilot does | nothing: [Visual Studio Code](#visual-studio-code) |
| is Claude Code or Codex in a terminal | install the Ecstasy plugin: [Claude Code](#claude-code), [Codex](#codex) |
| is another one, or you want no plugin | [add the server](#add-the-server-yourself) |

In the editors, the tools use the language server that the editor has started, with the files as you have typed them, saved
or not. Elsewhere, the agent starts a server of its own, which needs **Java 25 or later**, through `JAVA_HOME` or as `java`
on your `PATH`.

### IntelliJ

The Ecstasy plugin adds the tools to the IDE's own MCP server. Turn it on in **Settings | Tools | MCP
Server**, and connect your agent there: **Auto-Configure** sets up the agents that the page lists, and
**Copy Config** gives the entry for another. **Exposed Tools**, below that page, can turn single tools
off.

The tools work on the project's own language server, so they see what you have typed and not saved.
Before a tool that writes files or runs code, the IDE saves the open files. Before a tool runs code, it
asks you, until you turn that off on the **Coding Agents** page. The question is the Ecstasy plugin's own,
so brave mode in **MCP Server** does not stop it. All this is so for an agent outside the IDE too, such as
Claude Code in a terminal, once it is connected to the IDE's MCP server.

### Visual Studio Code

The Ecstasy extension gives the tools to the agents that VS Code hosts, such as Copilot's agent mode, with
nothing to set up. They work on the editor's own language server, so they see what you have typed and not
saved. Before a tool that writes files or runs code, VS Code asks you, and saves the open files.

#### An agent in VS Code's terminal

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

### Claude Code

The Ecstasy plugin for Claude Code adds this server and the Ecstasy language server. From the second,
Claude gets the errors of each `.x` file it edits without asking, and go to definition, references
and symbols. Install it from a checkout of the [repository](https://github.com/xtclang/xvm):

```bash
claude plugin marketplace add /path/to/xvm/lang/agent-plugin
claude plugin install ecstasy@xtclang
```

The server's jar, which has the compiler and the XDK's libraries in it, is not part of the plugin: the plugin
downloads it the first time it starts. Set one of these in the environment where you run `claude` to choose the jar:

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

### Codex

The same plugin gives Codex the tools. Codex runs no language servers, so it learns of errors when it calls
`xtc_diagnostics`. Install the plugin from a checkout of the [repository](https://github.com/xtclang/xvm):

```bash
codex plugin marketplace add /path/to/xvm/lang/agent-plugin
codex plugin add ecstasy@xtclang
```

It gets the server's jar as the plugin for Claude Code does, with the same settings, in the
environment where you run `codex`. The server works on the folder where Codex does. Check it with `/mcp`, which
lists the server as `ecstasy`.

### Add the server yourself

The server is one jar that has the compiler and the XDK's libraries in it. No release has the tools yet, so download the
latest build of `master`:

```bash
mkdir -p ~/.xtc
curl -fL -o ~/.xtc/lsp-server.jar \
  https://github.com/xtclang/xvm/releases/download/lsp-server-snapshots/lsp-server-all.jar
```

Run the same command again for a newer one. To build the jar yourself, see the
[server's README](../../lsp-server/README.md#building-and-testing).

Then add it to your agent, once:

**Codex**, for every project:

```bash
codex mcp add ecstasy -- java -jar ~/.xtc/lsp-server.jar --mcp
```

**Claude Code**, for every project. Leave out `--scope user` to add it only to the project in whose folder you are:

```bash
claude mcp add --scope user ecstasy -- java -jar ~/.xtc/lsp-server.jar --mcp
```

Both start the server themselves, in the folder where you run them, and stop it when they end. That folder is
the workspace: the server finds the modules in it, as an editor would, with nothing to configure.

**Another agent** takes the same command as an entry in its settings, most often under `mcpServers`. Name the
project's folder there, as not every agent starts the server in it:

```json
{
    "mcpServers": {
        "ecstasy": {
            "type": "stdio",
            "command": "java",
            "args": ["-jar", "/path/to/lsp-server.jar", "--mcp", "/path/to/project"]
        }
    }
}
```

Where that entry goes, and what to name as the project's folder:

| Agent | Where the server goes | The project folder |
|---|---|---|
| GitHub Copilot in VS Code | nowhere, with the Ecstasy extension; without it, `.mcp.json` at the workspace root | the extension's tools have the workspace's folders; in `.mcp.json`, an absolute path: that file takes no `${...}` variables |
| Cursor | `.cursor/mcp.json` in the project, also with the Ecstasy extension, as Cursor's agent doesn't get an extension's tools | `${workspaceFolder}`, the folder that holds `.cursor/mcp.json` |
| JetBrains AI Assistant | Settings \| Tools \| AI Assistant \| Model Context Protocol (MCP): Add, STDIO, then the entry without `type` | leave it out, and set Working directory to the project and Server level to the current project |

## Try it

Start your agent in a folder that has `.x` files, and check that it lists the server: `/mcp` does that in both Codex
and Claude Code. Then ask in your own words. You don't have to name the tools:

- *"What modules are there here, and do they compile?"*
- *"Which methods does Ecstasy's `List` have for sorting?"*
- *"What implements `Priced`, and what calls `total`?"*
- *"Rename `Order.total` to `sum`."*
- *"The tests of `Shop` fail. Find out why, and fix it."*
- *"Run `Shop`, and answer its question with `yes`."*
- *"Debug the test `averages` in `Shop`, and tell me what `total` is where it fails."* (with the debugger
  [turned on](#choose-the-tools))

An agent may ask you before it uses a tool. The tools say which of them only read, which write files and which run
your code, so that you can allow the first and still be asked about the others.

## The tools

| Tool | What it does |
|---|---|
| `xtc_status` | says which modules there are, and whether the server is ready |
| `xtc_diagnostics` | lists the errors and warnings of the files as they are on disk |
| `xtc_search` | finds declarations by name, yours and the XDK's |
| `xtc_describe` | shows one declaration: its signature, its comment and its source |
| `xtc_references` | lists the uses of a declaration |
| `xtc_outline` | shows what a file, a folder or a module declares |
| `xtc_hierarchy` | shows a type's supertypes or subtypes, or a method's callers or callees, as a tree (`explore`) |
| `xtc_implementations` | lists what implements an interface or a method, or extends a class (`explore`) |
| `xtc_members` | lists a type's members, the inherited ones too, each with the type it comes from (`explore`) |
| `xtc_inferred_types` | shows the types that the compiler infers for a file's `val` and `var` declarations, and lambdas' return types (`explore`) |
| `xtc_docs` | gives notes on writing Ecstasy, the language's docs, and what a diagnostic code means |
| `xtc_check_snippet` | compiles a piece of code that no file holds, and lists its problems (`project`) |
| `xtc_rename` | renames a declaration and its uses |
| `xtc_fix` | lists the quick fixes and refactorings at a place, and applies the one named |
| `xtc_format` | formats files with their `.editorconfig` settings |
| `xtc_build` | builds the modules, and writes `.xtc` files when asked to |
| `xtc_test` | runs xunit tests: all of a module's, or those named |
| `xtc_run` | runs a module, and gives it console input |
| `xtc_new_project` | makes a new project in a folder of the workspace, as the editors' New Project does (`project`) |
| `xtc_disassemble` | shows the compiled code of a module's methods, with no build first (`project`) |
| `xtc_debug` | runs a module or a test under the debugger, stops it at breakpoints and exceptions, and steps through it (`debug`) |
| `xtc_evaluate` | shows the variables where the program stopped, and evaluates expressions there (`debug`) |

The names in parentheses are groups that you can [turn on and off](#choose-the-tools). `debug` is off at first.

`xtc_rename`, `xtc_fix` and `xtc_format` write the files themselves, only inside the workspace, and answer with a
diff. There is no undo, so commit before a large change, or have your agent do so. Other edits the agent makes with its
own tools, and the server looks at the disk before each call, so it always answers for the files as they are.
`xtc_new_project` writes a new folder.

`xtc_test`, `xtc_run` and `xtc_debug` run your code with your rights, as `xtc` in a terminal does. A program that runs longer
than its call goes on, and the agent can read its output, send it input or stop it later. It is stopped when no call
asks about it for 10 minutes, and when the server ends.

The [server's README](../../lsp-server/README.md#coding-agents-over-mcp) has the details of each. How many programs run
at once, how long a call waits, how much an answer holds and every other number is in the configuration reference, under
[Coding agents: every limit](../configuration.md#coding-agents-every-limit).

### Choose the tools

Each tool's definition takes room in the model's context, whether the agent uses the tool or not. The tools
that most tasks need are always on, and take about 4,900 tokens. The others come in three groups, which you
can turn on and off:

| Group | At first | The agent uses it when it | Takes about |
|---|---|---|---|
| `explore` | on | works in code that it doesn't know: it finds what implements a type, who calls a method and what a type has, which a text search can't tell | 1,500 tokens |
| `project` | on | starts a new project, tries out code before it writes a file, or looks at compiled code | 800 tokens |
| `debug` | off | looks for a bug that the tests' failures and the program's output don't explain | 1,200 tokens |

The agent can't tell you that a group is off, so turn `debug` on when you want it to use the debugger. Each
of these names all the groups that are on:

- In IntelliJ: **Settings | Languages & Frameworks | Ecstasy | Coding Agents**
- In VS Code: the setting `xtc.agents.toolGroups`, as `["explore", "project", "debug"]`, or `[]` for none
- In Claude Code or Codex with the Ecstasy plugin: the variable `ECSTASY_TOOLS`, as
  `ECSTASY_TOOLS=explore,project,debug`, or `none`, in the environment where you run `claude` or `codex`
- Elsewhere: the server's command line, as `--tools=explore,project,debug`, or `--tools=none`, before the folder

### Texts and tasks by name

If your agent supports MCP resources, you can give it a text yourself: the docs, as `xtc://doc/notes` and
`xtc://doc/guide/testing`, what a diagnostic code means, as `xtc://code/COMPILER-01`, and the sources of the XDK's
libraries, as `xtc://xdk/ecstasy/collections/List.x`. In Claude Code, mention one with `@`. GitHub Copilot doesn't
offer them; there, the agent finds the same texts with its tools.

If your agent supports MCP prompts, you can start three tasks by name: `write`, with what the code is to do,
`fix`, which fixes the compiler's errors and warnings, and `test`, with the class or method to test. Each tells
the agent in which order to use the tools. In Claude Code, they are `/mcp__ecstasy__write`,
`/mcp__ecstasy__fix` and `/mcp__ecstasy__test`. The agents that IntelliJ and VS Code host don't get them, as the
editors offer only the tools.

## Several agents

Each agent starts a server of its own, so you can run several, in one project or in different ones. When they work on
different things, give each a [git worktree](https://git-scm.com/docs/git-worktree) of its own. In one folder, an
agent's half-made change is an error in every other agent's build.

Agents that work on the same files at the same time, such as Codex and Claude Code side by side, can share one server.
Your code is then compiled once for all of them, and their renames and fixes don't collide. Start the server yourself,
in one terminal, and add it to the agents in another:

```bash
export XTC_MCP_TOKEN=$(openssl rand -hex 32)   # the same value in both terminals
java -jar ~/.xtc/lsp-server.jar --mcp --http=7420 /path/to/project

codex mcp add ecstasy --url http://127.0.0.1:7420/mcp --bearer-token-env-var XTC_MCP_TOKEN
claude mcp add --transport http ecstasy http://127.0.0.1:7420/mcp --header 'Authorization: Bearer ${XTC_MCP_TOKEN}'
```

An agent that has the server already needs it removed first, with `codex mcp remove ecstasy` or `claude mcp remove
ecstasy`, or without its plugin. Start the agents where `XTC_MCP_TOKEN` is set, as they read the token from it. Only
programs on your machine can reach the server, and only with the token: keep it to yourself, as the tools write files
and run programs.

Two agents that edit one file with their own tools can still overwrite each other, and at most four programs run at once
for all of them together. The server's README says
[what else they share](../../lsp-server/README.md#several-agents-on-one-server).

## When something doesn't work

- **The agent doesn't list the server, or says that it didn't start.** Run its command in a terminal:
  `java -jar ~/.xtc/lsp-server.jar --mcp`. It prints its version, its folder and its log file, then waits;
  Ctrl+D ends it. `UnsupportedClassVersionError` means that `java` is older than 25.
- **The plugin's server doesn't start in Claude Code or Codex.** Its start script says why: that it found no
  Java 25, or could not download the jar. `claude --debug` shows that. Codex says only that the connection
  closed, so run the script yourself, where you run `codex`:
  `bash /path/to/xvm/lang/agent-plugin/scripts/ecstasy-server.sh /tmp/ecstasy --mcp`. A download that was cut
  short goes on from there when the agent starts again.
- **The agent lists the tools but doesn't use them.** Say so in your question, as in *"use the Ecstasy tools"*, or put
  a line about them in the project's `AGENTS.md` or `CLAUDE.md`.
- **`xtc_status` finds no modules.** The agent started in another folder. Start it in the project's, or name the
  folder after `--mcp`.
- **`xtc_status` says that the server still starts.** A tool that needs the server waits for it. A first start over a
  large project takes longer.
- **A large project runs out of memory.** Give the server more: put `-Xmx2g`, say, before `-jar`.
- **A shared server answers with 401.** The agent has another token than the server: `XTC_MCP_TOKEN` must have the
  same value where you start each.
- **Something else.** `xtc_status` names the server's log, which has a line for each tool call. Attach it to an
  [issue](https://github.com/xtclang/xvm/issues).

---

[← The debugger](debugging.md) · [Contents](README.md) · [Settings, troubleshooting and limitations →](settings-and-troubleshooting.md)
