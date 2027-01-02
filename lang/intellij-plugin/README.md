# Ecstasy IntelliJ Plugin

New to the plugin? The [user guide](../doc/user-guide/README.md) walks through it with screenshots, beside the VS Code extension.

The bundled language server uses the compiler adapter by default. Tree-sitter is a selectable
syntax-only alternative. Compiler features include diagnostics, navigation, references, completion,
theme-based semantic highlighting and compiler-checked refactorings over configured source and library inputs.
See the [manual playbook](../doc/manual-test-plan.md) for feature limits and native tests.
The [configuration reference](../doc/configuration.md) lists the plugin's settings pages and Gradle properties, and how each setting reaches the language server.

## Features

- **New Project Wizard** - Create Ecstasy projects directly from IntelliJ (File → New → Project → Ecstasy)
- **Build and Run** - Build/Rebuild Project and Ecstasy run configurations use the language
  server's embedded compiler or Gradle, chosen under Settings | Languages & Frameworks | Ecstasy |
  Build and Run ([details](#running-your-application)); `xtc run` remains available per configuration
- **Debug** - Debug of an Ecstasy run configuration, with the embedded compiler, Gradle or `xtc run`,
  goes through LSP4IJ's DAP client to a debug session in the language server: breakpoints, stepping,
  variables, watches and Evaluate Expression ([details](#running-your-application)). An **Ecstasy
  Attach** configuration debugs a program run outside the IDE ([details](#debugging-a-program-run-outside-the-ide))
- **Tests** - Run and Debug icons in the gutter of each xunit test, and of the modules, packages and
  classes that hold tests, run them in IntelliJ's test console, embedded, with Gradle's `testXtc` or
  with `xtc test` ([details](#running-and-debugging-tests))
- **Syntax Highlighting** - TextMate grammar for `.x` files, connected to Ecstasy’s
  native file type through TextMate’s syntax factory and editor highlighter.
- **Semantic Highlighting** - Enabled by default; compiler-resolved types, functions, enum members,
  annotations and bundled-library identities refine the editor's theme colors. String escapes,
  interpolation, keywords and numeric literals retain their lexical scopes. See the
  [highlighting playbook](../doc/manual-test-plan.md#19-semantic-tokens) for examples and opt-out settings.
- **Language Features via LSP** - hover, completion, go-to-definition, find references, outline,
  auto-indent on type (see [LSP Server README](../lsp-server/README.md) for details)
- **Code Style Settings** - Configurable indentation defaults under
  Settings > Editor > Code Style > Ecstasy (indent size, continuation indent, tabs vs spaces).
  Settings flow to the LSP server via `workspace/configuration` and are used for on-type
  formatting when no project-level `xtc-format.toml` is present.

## Installation

### From the JetBrains Marketplace

Releases of the plugin, **Ecstasy Language Support**, from 0.5.0 on, are on the Marketplace's stable channel
([web page](https://plugins.jetbrains.com/plugin/31202-ecstasy-language-support)), listed once JetBrains has
reviewed each upload. The stable channel is the Marketplace IntelliJ searches, so there is nothing to set up: in
IntelliJ IDEA 2026.2 or later, search the **Marketplace** tab of **Settings → Plugins** for **Ecstasy** or **XTC**,
install **Ecstasy Language Support** and restart the IDE. Earlier IDEs don't list it, since it needs 2026.2.

Builds of master are on the Marketplace's **alpha channel**, which the Marketplace's search and plugin page leave
out. To install them and get their updates:

1. Open **Settings → Plugins → ⚙ → Manage Plugin Repositories…**.
2. Add `https://plugins.jetbrains.com/plugins/alpha/31202`, the plugin's alpha channel, and close the dialog. (The
   channel's list of every plugin, `https://plugins.jetbrains.com/plugins/alpha/list`, offers an old build of
   this one, which the stable release outranks.)
3. Search the **Marketplace** tab for **Ecstasy Language Support**, install it and restart the IDE.

IntelliJ installs the newest version any of its repositories has. A build of master is numbered after the release it
follows (`0.5.1-SNAPSHOT.<timestamp>` after 0.5.0), so with the alpha channel added, the IDE updates to master's
builds. Removing the channel again keeps the installed build until a release newer than it comes out; to go back to
the release at once, uninstall the plugin and install it again.

The Plugin Verifier checks the builds against the IDEs the plugin supports.

### From a ZIP

The plugin's ZIP comes from the [releases](https://github.com/xtclang/xvm/releases), or from a build of
this repository:

```bash
./gradlew :lang:intellij-plugin:buildPlugin -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

which writes `lang/intellij-plugin/build/distributions/intellij-plugin-<version>.zip`. Install it with
**Settings → Plugins → ⚙ → Install Plugin from Disk...**, then restart IntelliJ IDEA.

## Prerequisites

- IntelliJ IDEA 2026.2 or later (build 262+); development and acceptance tests target `lang-intellij-ide` in
  `gradle/libs.versions.toml`
- The free feature set is sufficient; no Ultimate subscription is required
- An XDK with `xtc` on the `PATH`, for the *xtc command line* run mode only; the New Project wizard
  and embedded builds, runs and tests use what the plugin bundles
- IntelliJ's Gradle plugin, which IntelliJ IDEA bundles, for building and running in Gradle mode

## Usage

### Creating a New Project

1. **File → New → Project**
2. Select **Ecstasy** from the left panel
3. Configure:
   - **Project name** - Name of your project/module
   - **Project type** - Application, Library, or Service
   - **Multi-module** - Check for multi-module project structure
4. Click **Create**

The plugin scaffolds the project in-process with `XtcProjectCreator`, as `xtc init` does, so it needs no
installed XDK, and selects a run configuration for the new module.

### Running Your Application

**Settings | Languages & Frameworks | Ecstasy | Build and Run → Build and run using** chooses how the project
builds and runs, like IntelliJ's own setting for Gradle projects. It is stored with the project
(`.idea/ecstasy-build.xml`):

| Choice | Build / Rebuild Project | Ecstasy run configurations set to *Project default* |
|--------|-------------------------|------------------------------------------------------|
| Embedded compiler (default) | The language server's compiler builds every source module in dependency order into `build/xtc/embedded/`; results and linked diagnostics appear in the **Build** tool window | The server builds the module, then runs it in its execution worker JVM |
| Automatic | Gradle when the project root has a Gradle build, embedded otherwise | Same choice |
| Gradle | Left to Gradle or the IDE's builder | Gradle's `runXtc`, which the language server has Gradle run |

The embedded compiler is the default also in a project with a Gradle build. It builds with the
language server's compiler and bundled XDK, so of the Gradle build's own settings only `xtcRun`'s
method, arguments and JVM options and `xtcTest`'s JVM options apply, once the Gradle model is imported;
Gradle then also makes, before each build, the files that a module is compiled from and no one edits, such as a
bundled web interface or its copy of the resources, and the build fails if Gradle does;
embedded builds and runs in such a project say so in the Build tool window
and Run console, with a link to the settings page, and a run's console says which of Gradle's
settings it took. Choose **Gradle**
to use Gradle. Modules without Ecstasy sources keep building with Gradle or the IDE's builder. A
project whose Gradle build has another XDK than the bundled one, or whose modules replace bundled
libraries, builds and runs with Gradle whatever the choice, and the settings page says why. For a
project without a Gradle build, **XDK of folders without a Gradle build** on the **Server Runtime and
Logs** page names the XDK it builds with, and the server says when that is not the bundled one; it
still builds and runs embedded, with the bundled XDK.

Ways to run a module:

- The **▶ Run** lens above the `module` declaration. It appears only on modules that declare a
  `run` method the runner can call: exactly one method of that name, with at most one required
  parameter. The lens reuses the module's run configuration or creates a temporary one.
- **Run Context Configuration** (`Ctrl+Shift+R` on macOS, `Ctrl+Shift+F10` elsewhere) or the
  editor context menu in an Ecstasy file.
- A saved **Ecstasy Application** configuration (**Run → Edit Configurations… → + → Ecstasy
  Application**), from the toolbar or `Shift+F10`.

Build Project is `Cmd+F9` / `Ctrl+F9`; Rebuild Project is in the **Build** menu. In embedded mode
both build every Ecstasy module, even from *Build Module*, from the editor's text, saved or not: the
plugin saves no files. IntelliJ itself saves all files before a run, not before a build.

An Ecstasy Application configuration has:

- **Module name** — the module to run.
- **Module source** — optional source file URI. Embedded runs use it ahead of the name, because it
  identifies the module exactly; the Run lens and Run Context Configuration fill it in.
- **Method name** — the entry method; empty means `run`.
- **Module arguments** — comma-separated. Embedded runs pass them as a `String[]` when the method
  requires one, or when arguments are given and it accepts a parameter.
- **Tests** — xunit tests to run instead of the module, as `kind:selector`, comma-separated, such as
  `class:Inner, test:Inner.works`; `module:` runs all of them. Empty runs the module. The gutter's
  test icons fill it in ([details](#running-and-debugging-tests)).
- **Run with** — *Project default*, *Embedded compiler*, *Gradle* or *xtc command line*.
  Configurations saved with the older *Use Gradle* checkbox become *Project default* (or *xtc
  command line* when it was cleared).
- **Quiet mode** — adds `-q` to Gradle runs.
- **Stop at the program's first line** — under Debug, stops the program before its module's own
  code runs.
- **Let the program run while Evaluate Expression runs code** — under Debug, the rest of the
  program runs too while Evaluate Expression runs code.
- **Evaluation time limit (ms)** and **Lazy value time limit (ms)** — under Debug, how long code
  that Evaluate Expression runs, and a lazy value's getter or `toString()`, may take before it is
  ended: 2000 and 1000 by default, at most 30000. IntelliJ cannot cancel an evaluation, so Evaluate
  Expression waits out the whole limit for code that never ends.

Embedded runs use a normal Run console with **Stop** and **Rerun**. Each run gets a fresh
application container. Each running program or test run has an execution worker JVM of its own, up to
four at once; one idle worker is kept for the next run, and after a worker dies the next run
gets a new one. Programs never run inside the language server. A failed build prints its
diagnostics in the console, linked to the sources, and runs nothing. A program that reads console
input reads the lines typed into its Run console, including lines typed while it still builds;
**Send EOF** ends the input. A module with a Run lens also has a Run icon in the gutter of that
line, which runs it the same way.
Embedded mode needs the compiler language service.

With the embedded compiler, a configuration can also be debugged: **Debug** starts a debug session
in the language server, which builds and runs the module as Run does, in the same execution workers,
with LSP4IJ's DAP client as the debugger. Line breakpoints can be set in `.x` files; they are
verified when the program starts, and a breakpoint or `assert:debug` stops the program, with its
line, call stack and the other fibers that wait shown in the Debug tool window. The running program
keeps the code it was built from, so once the file is edited a breakpoint is placed on the line it
was built with, and one on a line changed since is marked invalid, saying why. Its Variables view
shows the frame's locals and expands objects and arrays, a large array 100 elements at a time; LSP4IJ
shows strings and numbers without their type. An object's computed properties and its `toString()`
follow its fields as lazy variables, `(...)`, whose values run the program's code, for at most a
second; a lazy variable's **Show value** link computes its value. A mutable object's value ends with
its identity code, such as `#1023456`, which tells two objects with the same fields apart. **Show
Values as Hexadecimal**, in the Variables and Watches views' menu, shows integers in hexadecimal.
**Set Value** on a local, a
field or an array element gives it the value of an expression such as `5`, `n * 2` or `"text"`,
computed without running the program's code; one of another type, or a field of an immutable object,
is refused with the reason. In **Evaluate Expression**, **Basic Completion** completes the name
typed: after a dot, with the fields, properties and methods of the value before it, otherwise with
the frame's variables and the members of `this`; nothing of the program runs to find them. **Step
Over**, **Step Into** and **Step Out** move the stopped fiber line by line, **Resume Program** runs
it on and **Stop** ends it where it is. A breakpoint's condition, an expression such as `done` or
`i % 2 == 0 && i > 0`, decides whether it stops; its hit condition, `N`, `>= N`, `> N` or `% N`, at
which hits. **Evaluate and log** logs an expression's value, and a breakpoint whose **Suspend** is
unchecked lets the program run on.
An uncaught exception stops the program where it is thrown, by default, and the exception is the
frame's first variable; an exception breakpoint's condition names the exception classes it stops
at, such as `IllegalArgument, OutOfBounds`, and the hint shows the exception's stack. The
Watches view shows expressions such as `point.x + 1` or `ints[i] > 0` in the selected frame, without
running the program's code, and what is not evaluated shows why; LSP4IJ's debugger hover evaluates
the name under the mouse. **Evaluate Expression** evaluates them so too, and runs what that refuses,
such as a call, as code on the stopped fiber, for at most two seconds by default, and what the code changed
stays changed, which the Variables view shows at once. Only that code, and the services it calls, run
meanwhile; the configuration's **Let the program run while Evaluate Expression runs code** lets the
rest of the program run too, without stopping at breakpoints, for code that waits on work the
program's other fibers do. **Pause
Program** stops a running program at its next line. The configuration's **Stop at the
program's first line** stops it there, before the module's own code runs, as `stopOnEntry` does in VS Code.
**Smart Step Into** (`Shift+F7`) chooses which call on the line to step into. **Run to Cursor**
stops at the cursor's line however long the program takes to get there. The
Frames view's thread list has every service and fiber of the program, the ones that wait at a line
first, each with what it does, and a frame of a bundled XDK library's code opens the library's
bundled source, read-only. A function breakpoint, added with the Breakpoints dialog's **+**, stops
at the first line of each of the program's methods of its name; **Break on Value Change** on a field
in the Variables or Watches view stops the program once the field has changed; **Reset Frame** makes
a frame's call again; the **Loaded Sources** and **Modules** tabs list the program's sources and
modules; and the editor shows the stopped method's values inline.

In Gradle and command-line mode, **Debug** has the module's Gradle task (`runXtc`) or `xtc run` run the program under
the session's debugger, with the launcher's `--debug` and the agent in the program's XDK, in the project
directory; the program connects to the session, and its output goes to the Debug console. Command-line mode runs the
`xtc` on the `PATH`, whose XDK must have this plugin's javatools, as `xtc run --deduce <module>`, for Run and Debug
alike: it finds the module by its name in the project directory or, as `xtc init` lays a project out, in its
`src/main/x`, with `src/main/resources`, and writes the compiled module to the project's `build` directory when there
is one. Breakpoints are on
the files as that build compiled them.

### Choosing the build mode

Press **Ctrl+Alt+X, then B** (**Control+Option+X, then B** on macOS), or use **Tools → Select Ecstasy
Build Mode**, to choose whether Build, Rebuild and Run use the embedded compiler, Gradle, or Gradle only
when the project has a Gradle build; it is the same choice as **Build and run using** in **Settings →
Languages & Frameworks → Ecstasy → Build and Run**. The next build or run uses it: nothing restarts, syncs or
reindexes. Build in Gradle mode goes through IntelliJ's Gradle integration, so the project's Gradle build
must be linked. VS Code has the same shortcut for **Ecstasy: Select Build Mode**.

Before the language server runs a Gradle build outside the project and the locations that you trust, such as
one that the project is only a part of, the plugin asks.

### Running and debugging tests

The language server lists each source module's xunit tests from its latest analysis, and the
editor marks them with Run and Debug icons in the gutter: each `@Test` method, and each module,
package and class that holds tests. Clicking one offers **Run** and **Debug** of that test, or of
every test it holds, as a temporary Ecstasy Application configuration whose **Tests** name them, and
a saved configuration can name tests too. They run as the configuration's **Run with** says:

| Mode | Run and Debug |
|------|---------------|
| Embedded compiler | The language server builds the module and runs the tests with xunit in a process of its own, as `xtc test` does; Debug runs them under the debugger, in a debug session |
| Gradle | `testXtc --module=<module>` with `--test-package`, `--test-class` or `--test-method` for the chosen tests and `--test-report=json`; Debug adds the debugger's `xtcDebug` property |
| xtc command line | `xtc test --deduce` with `-p`, `-c` or `-t` for the chosen tests and `-I xvm.xunit.report=json`; Debug adds `--debug` |

xunit reports each test as an event of its `json` report, which IntelliJ's test console reads into
its tree of the module's tests, passed, failed, errored or skipped, with the tests' output; a test's
**Jump to Source** opens its declaration, and a failed test's the line of its failure: the first
frame of its stack in the test's own file. The stack is the console's text. Under Debug the test
console is a **Tests** tab of the debug session. As each test ends, its gutter icon turns green or red;
IntelliJ keeps the latest results, so the icons have them after a restart too.

**Run 'All Ecstasy Tests'**, in the Project window's context menu of the project's folder, `src`,
`src/test` or `src/test/x`, runs every test module's tests into one test console: embedded and with
`xtc test` each module in turn, and in Gradle mode one `testXtc` for all of them. **Stop** stops the
module that runs and starts no other. Each test's location names its module, `xunit://<module>/<selector>`,
the module that its xunit event's ID starts with (`<module>:<package>.<class>.<method>`), so that **Jump to
Source** goes to that module's test, and **Rerun Failed Tests** runs each module that has failed tests with
only those, or with all of a class's, or its own, whose set-up or tear-down failed: embedded and with `xtc test` each module in turn, and in Gradle mode one build of each module's
project's `testXtc`, such as `:a:testXtc --module=a --test-method=… :b:testXtc --module=b --test-method=…`.
Only the imported Gradle model names a module's project, so without it Gradle mode has no **Rerun Failed
Tests**. It has no Debug yet, as LSP4IJ's debug launch runs one configuration's one program.

Gradle mode needs a Gradle plugin and XDK with
`testXtc`'s test options and the JSON report, and command-line mode the `xtc` on the `PATH`, whose
XDK must have this plugin's javatools.

### Debugging a program run outside the IDE

A program run with the launcher's `--debug` option, by `xtc run` or `xtc test`, can be debugged
from IntelliJ too, with an **Ecstasy Attach** configuration (**Run → Edit Configurations… → + →
Ecstasy Attach**). Its **Port** comment gives the option to run the program with, `--debug
listen:127.0.0.1:5005,suspend`, as in `xtc run --debug listen:127.0.0.1:5005,suspend App.x`, which waits
for the debugger before its first line. The configuration has:

- **Host** and **Port** — where the program listens, on this machine: `localhost` and 5005 by default.
- **Token** — the token the program's `--debug` option gives, if it gives one.
- **Stop at the program's first line** — for a program that waits for the debugger, as the option's
  `suspend` has it.
- **Evaluation time limit (ms)** and **Lazy value time limit (ms)** — as an Ecstasy Application
  configuration's.

**Debug** attaches; the configuration has no Run. Breakpoints, stepping, variables and evaluation work
as in a launched session, and stopping the session detaches, so the program runs on without the
debugger's breakpoints. The program's XDK must have this plugin's javatools, whose debugger agent the
program runs; its console stays its own, and one debugger at a time attaches to it.

### Switching the language adapter

Use **Tools → Switch Ecstasy Language Adapter**, Find Action, or **Ctrl+Alt+X, then A**
(**Control+Option+X, then A** on macOS) to select **Ecstasy Compiler**, **Tree-sitter** or
**Bundled default**. The same choice is available in the **Ecstasy → Language Service** settings.
Compiler provides semantic analysis; Tree-sitter provides syntax-based features without compiler
type checking. Switching restarts the server and reopens unsaved buffers. Both adapters ship in
the plugin, so switching does not require rebuilding or changing LSP4IJ.

The default setting honors the server build's choice, normally Compiler. Development builds can
change that default. See [LSP Server README](../lsp-server/README.md) for details.

### Restarting the server

Press **Ctrl+Alt+X, then R** (**Control+Option+X, then R** on macOS), or use **Tools → Restart Ecstasy
Language Server**, to restart the project's language server with its adapter and the saved **Ecstasy
Server Runtime and Logs** settings. Settings that do not validate leave the running server alone, and a
notification says why. To restart with the other adapter, use **Ctrl+Alt+X, then A**. VS Code has the same
shortcut for **Ecstasy: Restart Language Server**.

To restart from a terminal, use the bundled `bin/xtc-lsp` script (Python 3 required), or run it
from this repository:

```bash
python3 lang/scripts/xtc-lsp list
python3 lang/scripts/xtc-lsp restart --project ~/src/platform --ide intellij
```

The project must already be open in the plugin, with an Ecstasy file opened at least once.
The CLI asks IntelliJ to restart its server and resynchronize unsaved buffers; it does not save files
or send process signals. Omit `--ide` when only one editor has that exact project root open. If multiple
windows match, use `--session` with an ID from `list`. A failed startup is reported to the CLI; the
editor control endpoint remains available for another attempt. A timeout does not automatically retry.

Discovery records live in `~/.xtc/editor-control`, or in `XTC_EDITOR_CONTROL_DIR`, an absolute path, which
the CLI reads too. The endpoint binds only to IPv4 loopback and requires
a per-session token. Unix records are owner-only; Windows records inherit the user-profile directory's
permissions. Records are removed on project close; stale records left by an IDE crash are ignored, and
the next IDE that starts removes them.
For remote IDE sessions, run the CLI on the machine hosting the IDE backend.

### Quick server log access

Press **Ctrl+Alt+X, then L** (**Control+Option+X, then L** on macOS) to show/hide the server log.
The view retains its history while hidden. Change the shortcut in the editor's native keymap.

**Ctrl+Alt+X, then V** (**Tools → Cycle Ecstasy Server Log Level**) moves the servers' log level from
the one it is at to the next, which logs more, and from `TRACE` back to `ERROR`, so that from the
default, `INFO`, a press gives `DEBUG`; **Ctrl+Alt+X, then Shift+V**
(**Tools → Select Ecstasy Server Log Level**) chooses one from a popup. Both set the Log level of
**Settings → Languages & Frameworks → Ecstasy → Server Runtime and Logs**. A notification names the
level in effect, and running servers take it at once, unless the IDE runs with `-Dxtc.logLevel` or
`XTC_LOG_LEVEL`, which keeps them at its level.
See the [manual playbook](../doc/manual-test-plan.md#server-log-shortcut-acceptance) for acceptance
steps and the distinction between server logs and protocol tracing.

### Language service settings

Language-service preferences are under **Settings → Languages & Frameworks → Ecstasy → Language
Service**; **Ecstasy → Language Service Defaults** supplies application defaults. Project overrides
share LSP4IJ storage and preserve compiler graph/Undo ownership. Changing the language adapter,
Full/Incremental text transport or the save formatting owner restarts the service and restores
unsaved buffers. Inlay changes and Code Style settings apply live. The read-only effective view
includes PID, runtime, capabilities, bundled read-only XDK libraries and compiler queue names/count.
The editor formats on save through native **Actions on Save → Reformat code**, or the server does,
through LSP4IJ's `willSaveWaitUntil`, while Actions on Save doesn't reformat Ecstasy files. Compiler
mode wraps expressions/lists at safe token boundaries using the Code Style right margin, and with
**Comments: Wrap at right margin** refills doc and block comment paragraphs; literal splitting is not supported.
The Language Service page distinguishes saved machine runtime settings from the running server;
stale replies cannot replace a newer report.

### Compiler source-module configuration

Compiler mode bundles the full matching XDK library set as read-only dependencies and discovers
source modules/import edges under workspace folders at startup and on watched-file changes.
The configuration below overrides that discovered graph. Set `sourceModules` to `null` to
restore discovery; `[]` disables it. Unsaved import edges, close and dynamic folder changes refresh discovered graphs.

Open **Settings → Languages & Frameworks → Language Servers**, select
**Ecstasy Language Server**, and edit its **Configuration** JSON:

```json
{
  "xtc": {
    "compiler": {
      "sourceModules": [
        { "name": "Library", "uri": "Library.x" },
        { "name": "Consumer", "uri": "Consumer.x", "dependencies": ["Library"] }
      ]
    }
  }
}
```

LSP4IJ stores these server settings at IDE scope. Relative paths resolve against the current
single workspace folder; use absolute file URIs when needed. Applying settings notifies the
running server. Setting `sourceModules` to `[]` clears the graph; omitting it preserves the
current graph. This uses LSP4IJ's JSON editor; the **Source modules** tab of **Languages &
Frameworks > Ecstasy > Compiler** edits the graph as a table. There, **Add consumers from folders**
adds the modules under
the chosen folders that import the running graph as table rows (an empty table first takes the effective
modules); they apply with **Apply**. Rename covers only modules in the graph.
`XtcLanguageClient` delegates section lookup and configuration notifications to LSP4IJ; only
`xtc.formatting` reads Ecstasy Code Style settings.

### Ordered libraries and attached sources

**Settings → Languages & Frameworks → Ecstasy → Compiler → Libraries and sources** edits ordered
external binary paths and per-module source-directory attachments. Use **Inherit binary libraries from Gradle** to keep
build-model ownership, or clear the list to remove external libraries. The bundled XDK is always
present and read-only. Apply persists the draft; Reset/Cancel discards pending changes. **Reload
applied libraries** rereads saved paths without a restart. The source-module tab also offers
**Order resource directories…** with native path selection and automatic-resource inheritance.

Attachments supply read-only snapshots, for navigation and hover; they do not add compiler source modules. IntelliJ
opens protected fallback files until LSP4IJ supports our virtual library editor. Use matching
sources; available debug text is checked but is not a complete binary/source equivalence proof.
Project settings survive server restart; invalid replacements retain accepted compiler inputs.

The **Ecstasy → Compiler** page separates **Source modules**, **Libraries and sources** and
**Build import**. Import buttons stay with their help; the detailed paths/report are expandable.
Switching pages preserves unapplied edits.

### Machine-local JVM tuning and log support

Open **Settings → Languages & Frameworks → Ecstasy → Server Runtime and Logs**. Enter one supported JVM option per line
(e.g. `-Xmx2G`). Apply saves locally, outside project files and Settings Sync; the explicit Restart
button restarts running Ecstasy servers in this IDE using the saved settings.

Retention defaults: 7 days, 10 MB/file, 50 MB archived per stream and five stopped-server sessions.
Logs live under `~/.xtc/logs/lsp/server-<PID>-<start-time>/`; active files are additional to archive
caps, active processes are protected and stopped sessions are pruned on the next server start.
Legacy shared logs and the IDE's own protocol console are outside this policy.

**Tools → Export Ecstasy Server Logs** saves a ZIP of recent log tails and current status from
the connected server (at most eight 512 KiB tails, 4 MiB log input). It may contain local paths and
logged diagnostics; it does not collect source files. When stopped, export uses only this project’s
last recorded launch, including up to 64 KiB of launcher output. Its manifest identifies offline
mode and truncation and lists included files; another project’s logs are never substituted.

### Compiler documentation and reference counts

The compiler adapter offers **Generate documentation comment** on written declaration headers.
It preserves indentation and line endings, derives method parameter/return entries from the
compiler signature, and leaves existing comments intact. The edit participates in normal Undo/Redo.

Reference CodeLens shows source type, method and property usage counts across the complete configured
source graph, including unopened consumers. Counts include the names in import statements, exclude
declarations, and are omitted while the graph cannot be resolved. Clicking a count opens the editor's
native references view. External consumers outside the configured graph are not counted. Run lenses
remain independent.

Use **Ecstasy → Language Service → Show Ecstasy reference counts** to toggle counts live. The
project can inherit the application preference. IntelliJ Code Vision settings still control rendering.

### Moving files

The native file-tree Move action requests compiler proof before moving selected source files
or module containers; a batch Move supports project Undo and Redo.

## Development

### Building the Plugin

```bash
# From the repository root

# Build distributable ZIP (for manual installation or sharing)
./gradlew :lang:intellij-plugin:buildPlugin
# Output: lang/intellij-plugin/build/distributions/intellij-plugin-<version>.zip

# Run in a sandbox IDE for quick testing during development
./gradlew :lang:intellij-plugin:runIde

# Run plugin verification (checks compatibility with target IDE versions)
./gradlew :lang:intellij-plugin:verifyPlugin
```

| Task | Output | Use Case |
|------|--------|----------|
| `buildPlugin` | `build/distributions/*.zip` | Install in any IntelliJ instance |
| `runIde` | Launches sandbox IDE | Quick testing during development |
| `verifyPlugin` | Verification report | Check IDE compatibility |

### Plugin Verifier

`verifyPlugin` runs the IntelliJ Plugin Verifier on the built plugin zip. It checks binary
compatibility: APIs that an IDE removed or changed, classes it lacks, and dependencies it can't
resolve. What it verifies against, and the Verifier itself, come from the version catalog,
[`gradle/libs.versions.toml`](../../gradle/libs.versions.toml), so a newer IDE, LSP4IJ or Verifier
is only ever a deliberate catalog bump:

| What | Catalog entry |
|---|---|
| The IDEs: the one the plugin compiles against, and the playbook's next one | `lang-intellij-ide`, `lang-intellij-next-ide` |
| LSP4IJ | `lang-intellij-lsp4ij` |
| The Plugin Verifier | `lang-intellij-plugin-verifier` |
| The EAP that `verifyPluginEap` reports on | `lang-intellij-eap-ide` |

The Verifier runs offline. Online, it takes a dependency that the IDE doesn't bundle from the
Marketplace, as the newest release that the IDE accepts, so a new LSP4IJ release could fail the
build on the day it came out. Offline, it takes dependencies only from the plugins that
`preparePluginVerifierHome` lays out in `build/pluginVerifierHome`, the ones the build resolves for
its sandbox. A run with `-Plsp4ijVersion`, `-Plsp4ijChannel` or `-Plsp4ijPlugin` verifies the
LSP4IJ that it builds against.

Binary incompatibilities, invalid plugins and missing dependencies fail verification.
`verifyPluginInternalApis` then checks each IDE's internal API report against
[`verifier-lsp4ij-apis.txt`](verifier-lsp4ij-apis.txt), which names the reviewed LSP4IJ version
and accepts none: the JetBrains Marketplace approves the plugin only without internal API, LSP4IJ's
included. Any internal API usage fails the check, and so does an LSP4IJ, asked for or resolved,
that isn't the reviewed version.

The plugin uses experimental API ([#1083](https://github.com/xtclang/xvm/issues/1083)), so no
`failureLevel` can fail on it, and the Verifier's `ignoredProblemsFile` filters only compatibility
problems, not API usages. `verifyPluginExperimentalApis` checks each IDE's experimental API report
against [`verifier-experimental-apis.txt`](verifier-experimental-apis.txt) instead: it fails on an
experimental API that no entry accepts, naming the API and the class that uses it, and on an entry
that no report uses any more, so the file shrinks with the uses and a removed API can't come back
unreviewed. An entry is one line, `<API> = <reason>`, where the API is a class, which accepts its
members, or one of its members, by the exact name that the report gives it, without parameters. The
reason says why the plugin needs the API and what would let it go, such as a stable replacement or
the LSP4IJ release that stabilizes it, so that adding an entry is a review of the API, and a later
LSP4IJ or IDE bump can tell when the entry is no longer needed. Replace a use with stable API where
one exists rather than add an entry. `build/reports/verifyPluginExperimentalApis/summary.txt`
counts the uses by IDE and by entry.

`verifyPlugin` always runs both checks, and publishing requires all three. The reports are in
`build/reports/pluginVerifier/<IDE build>/plugins/org.xtclang.idea/<version>/`, one directory per
IDE, where `dependencies.txt` shows the LSP4IJ that was verified against. CI runs `verifyPlugin` in
its main build when a run verifies the plugin, and uploads the reports.

`verifyPluginEap` verifies the plugin against the IntelliJ EAP that the catalog pins,
`lang-intellij-eap-ide`: a Maven build of the next major from JetBrains' snapshots repository, which
has the EAP before its installers are out. It is a report only. No finding fails it, nothing in
`check` or `build` runs it, and the experimental and internal API checks don't read it. It downloads
and extracts a third IDE of about 1.5 GB, so CI doesn't run it. To look at a newer EAP, bump the
entry, then run it and read `build/reports/pluginVerifierEap/`:

```bash
./gradlew :lang:intellij-plugin:verifyPluginEap
```

### Running the plugin in a development IDE

`runIde` runs a sandboxed IntelliJ IDEA with the plugin installed, with the bundled default adapter
or another one:

```bash
# Run with the default compiler adapter and bundled XDK
./gradlew :lang:intellij-plugin:runIde

# Run with mock adapter (regex-based, no native dependencies)
./gradlew :lang:intellij-plugin:runIde -Plsp.adapter=mock
```

The shared **Run Plugin in IDE** run configuration ([`.run/`](../../.run/README.md)) launches the
development IDE; Debug (`Shift+F9`) instead of Run debugs the plugin's code in it. The language server
runs in a process of its own: a debug port for `xtcLanguageServer` on LSP4IJ's **Language Servers** page
starts it with JDWP on that port, for a Remote JVM Debug configuration to attach to. Light tests debug
from the gutter, as any JUnit test does.

### Sandbox Console Output

When you run `./gradlew :lang:intellij-plugin:runIde`, the task logs detailed environment
information before launching the IDE. This is useful for debugging version mismatches,
stale sandbox state, or missing artifacts:

```
[runIde] ─── Version Matrix (gradle/libs.versions.toml) ───
[runIde]   IntelliJ IDEA: <version> (sinceBuild=<build>)
[runIde]   LSP4IJ:        0.31.2
[runIde]   XTC plugin:    0.4.4-SNAPSHOT
[runIde] ─── Sandbox ───
[runIde]   Path:      .../lang/.intellijPlatform/sandbox/intellij-plugin/IU-<version>
[runIde]   Status:    reused (existing sandbox with IDE caches/indices)
[runIde]   Plugins:   [intellij-plugin, lsp4ij]
[runIde]   IDE log:   .../lang/.intellijPlatform/sandbox/intellij-plugin/IU-<version>/log_runIde/idea.log
[runIde]              tail -f .../lang/.intellijPlatform/sandbox/intellij-plugin/IU-<version>/log_runIde/idea.log
[runIde] ─── mavenLocal XTC Artifacts ───
[runIde]   ~/.m2/repository/org/xtclang
[runIde]   xdk: 0.4.4-SNAPSHOT
[runIde]   xtc-plugin: 0.4.4-SNAPSHOT
[runIde] ─── Reset Commands ───
[runIde]   Nuke sandbox (keeps IDE download):  ./gradlew :lang:intellij-plugin:clean
[runIde]   Nuke cached IDE + metadata:         rm -rf lang/.intellijPlatform/localPlatformArtifacts
[runIde] LSP logs: ~/.xtc/logs/lsp/server-*/server.log (tailing new output to console)
```

Once the IDE is running and you open a `.x` file, LSP server logs are streamed
to the Gradle console in real time:

```
[lsp-server] 10:23:45.120 INFO  XtcLanguageServerLauncherKt - ========================================
[lsp-server] 10:23:45.121 INFO  XtcLanguageServerLauncherKt - Ecstasy Language Server v0.4.4
[lsp-server] 10:23:45.121 INFO  XtcLanguageServerLauncherKt - backend: Ecstasy Compiler
[lsp-server] 10:23:45.121 INFO  XtcLanguageServerLauncherKt - log file: file:///.../.xtc/logs/lsp/server-<PID>-<start-time>/server.log
[lsp-server] 10:23:45.121 INFO  XtcLanguageServerLauncherKt - ========================================
[lsp-server] 10:23:46.402 INFO  XtcTextDocumentService - textDocument/didOpen: file:///path/to/Hello.x version=1
```

All versions are pinned in `gradle/libs.versions.toml`. Changing a version there
automatically triggers a re-download or rebuild on the next `runIde`.

### IDE Cache Layers

The IntelliJ Platform Gradle Plugin manages three separate cache layers:

| Layer | Location | Size | Survives `clean`? |
|-------|----------|------|-------------------|
| **Download** | `~/.gradle/caches/modules-2/files-2.1/com.jetbrains.intellij.idea/idea/<version>/` | ~1.5 GB | Yes |
| **Extracted** | `~/.gradle/caches/transforms-4/.../transformed/idea-<version>-<arch>/` (on CI, `lang/.intellijPlatform/ides/`) | ~2 GB | Yes |
| **Sandbox** | `lang/.intellijPlatform/sandbox/intellij-plugin/IU-<version>/` | ~1 GB | No |

The sandbox contains IDE config, plugin JARs, indices, and logs. It is rebuilt
from the cached download by `prepareSandbox` whenever it is missing.

### Viewing Plugin Logs

**LSP server logs** are automatically tailed to the Gradle console (see above).
These appear with a `[lsp-server]` prefix whenever the LSP server is active.

**IDE logs** (`idea.log`) are NOT tailed automatically because they are very
noisy (indexing, VFS, GC, etc.). To view them in a separate terminal:

```bash
tail -f lang/.intellijPlatform/sandbox/intellij-plugin/IU-<version>/log_runIde/idea.log
# Or filter to Ecstasy-related entries:
tail -f lang/.intellijPlatform/sandbox/intellij-plugin/IU-<version>/log_runIde/idea.log | grep -i "xtc\|lsp"
```

**LSP server file log** (always available, even outside `runIde`):

```bash
tail -f ~/.xtc/logs/lsp/server-*/server.log
```

### Clearing Sandbox State

```bash
# Nuke sandbox only (keeps IDE download - fast recovery)
./gradlew :lang:intellij-plugin:clean

# Nuke the cached IDE metadata; the IDE itself is extracted into the Gradle user home, shared by
# every checkout, and Gradle's cache cleanup removes it once unused
rm -rf lang/.intellijPlatform/localPlatformArtifacts
```

After nuking, running `runIde` again downloads (if needed) and rebuilds a fresh sandbox.

### Tests

The [manual test plan](../doc/manual-test-plan.md) lists the shared catalog's scenarios and says
how to run both editors' playbooks, in a container or on a desktop, and how to read their reports.
The [configuration reference](../doc/configuration.md#tests-playbooks-tours-and-the-container)
lists every playbook, tour and container property and environment variable. What follows is the
IntelliJ plugin's own.

Headless unit and manifest tests live under `src/test/kotlin`. They cover project configuration
and import ownership, watchers, source graphs, lifecycle, edit guards, startup, diagnostics and
packaged resources. The light tests use the plugin in JUnit 5: a test registers `LightEditor`
(src/test) with `@RegisterExtension`, which opens a light in-memory project with the plugin and its
dependencies loaded, and each test opens an `.x` file in an editor there. No language server runs;
they check what IntelliJ itself does in an Ecstasy file.

```bash
./gradlew :lang:intellij-plugin:test \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

`testCompilerPlaybook` launches the packaged plugin with the catalog's LSP4IJ in a disposable
profile with Ultimate disabled, from the cached signed IntelliJ distribution and JBR, with isolated
configuration, plugins and indices. Its probes, in the `src/playbookProbe` source set, are absent
from the shipped plugin. Startup editing, focus recovery, settings persistence and project lifecycle
are separate tests in the same task. `testPlaybookHarness` runs the playbook's and the tour's
harness tests, which need no IDE:

```bash
./gradlew :lang:intellij-plugin:testPlaybookHarness -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

#### Driving a newer IntelliJ

IDE Starter and its driver follow the IDE they drive, and cannot drive a newer one. The playbook
drives the IDE the plugin builds against, `lang-intellij-ide` in `gradle/libs.versions.toml`,
unless `-PintellijPlaybookIde=<version>` names the catalog's next one, `lang-intellij-next-ide`;
then Starter, its driver, Kodein and the coroutines come from the `lang-intellij-next-*` versions,
and the plugin itself still builds against `lang-intellij-ide`. The playbook implements the
Starter interfaces that differ between versions as proxies that fit each of them, in
`StarterAdapters.kt`. The probes that run inside the IDE are compiled against the plugin's IDE,
so that either version's driver calls the same probes.

#### A local or unreleased LSP4IJ

Ordinary builds, `runIde`, the playbook, `verifyPlugin` and `installPlugin` use the Marketplace
version that the catalog pins, `lang-intellij-lsp4ij`. To test an unpushed local repair, first run
`prepareSandbox` in its checkout, then pass the same explicit override to the XVM task:

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
  --tests '*CompilerPlaybookTest.compilerPlaybook' \
  -Plsp4ijPlugin="$HOME/src/lsp4ij/build/idea-sandbox/<its IDE>/plugins/lsp4ij" \
  -PintellijPlaybookCases=X130,X138,X139,X146,X162,X181,X185,X259 \
  -Plsp.adapter=compiler -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

`lsp4ijPlugin` must be an absolute path to the built plugin directory containing `lib/`. Gradle's
`localPlugin` dependency handles the compile/test sandbox; Starter copies that same directory
instead of downloading the Marketplace release. The native report records its path, descriptor
version and SHA-256 of sorted relative filenames and contents; startup verifies the loaded version.
The directory contents are declared task inputs, including when the snapshot version stays the
same. Omit the property to return to the released dependency. Using the built directory avoids
the Gradle plugin's temporary ZIP metadata extraction invalidating configuration-cache reuse.
No local path or snapshot is committed as a default, and no plugin is published by this task.

To test LSP4IJ fixes that are merged but not released, take LSP4IJ from a Marketplace channel
instead. `-Plsp4ijChannel=nightly` takes the newest nightly that the IDE line accepts, which
LSP4IJ's own build publishes to the Marketplace's nightly channel. `-Plsp4ijVersion=<version>`
names a version, from that channel or, without one, from the default channel:

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
  --tests '*CompilerPlaybookTest.compilerPlaybook' \
  -Plsp4ijChannel=nightly \
  -PintellijPlaybookCases=X304,X306 \
  -Plsp.adapter=compiler -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

The compile classpath, `runIde` and the playbook's IDE all take that version, and the native report
records it with its channel. Finding the newest nightly asks the Marketplace on each build, so a
newer one invalidates the configuration cache. Such a version can't be published:
`verifyPluginInternalApis` accepts only the version that its policy names. `lsp4ijPlugin` takes
neither property. The release build keeps the Ecstasy compatibility bridges for the catalog's
LSP4IJ; a run against a locally repaired LSP4IJ does not remove them from the published plugin. See
the [client limits](../doc/manual-test-plan.md#client-compatibility-limits).

#### References

- [IntelliJ Platform SDK — Testing Overview](https://plugins.jetbrains.com/docs/intellij/testing-plugins.html)
- [IntelliJ Platform SDK — Tests and Fixtures](https://plugins.jetbrains.com/docs/intellij/tests-and-fixtures.html)
- [IntelliJ Platform SDK — Light and Heavy Tests](https://plugins.jetbrains.com/docs/intellij/light-and-heavy-tests.html)
- [IntelliJ Platform Gradle Plugin — Testing Extension](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-testing-extension.html)
- [Integration Tests for Plugin Developers (Feb 2025)](https://blog.jetbrains.com/platform/2025/02/integration-tests-for-plugin-developers-intro-dependencies-and-first-integration-test/)
- [Integration Tests: API Interaction (Mar 2025)](https://blog.jetbrains.com/platform/2025/03/integration-tests-for-plugin-developers-api-interaction/)
- [IntelliJ Platform SDK — IDE Development Instance](https://plugins.jetbrains.com/docs/intellij/ide-development-instance.html)

### Release-Grade Build And Publish

Use these commands from the repository root when preparing an installable alpha ZIP or publishing to JetBrains Marketplace:

```bash
./gradlew \
  -PincludeBuildLang=true \
  -PincludeBuildAttachLang=true \
  -Plsp.buildSearchableOptions=true \
  :lang:intellij-plugin:buildPlugin \
  :lang:intellij-plugin:verifyPlugin
```

To inspect what searchable-options generation actually produced:

```bash
./gradlew \
  -PincludeBuildLang=true \
  -PincludeBuildAttachLang=true \
  :lang:intellij-plugin:summarizeSearchableOptions
```

```bash
./gradlew \
  -PincludeBuildLang=true \
  -PincludeBuildAttachLang=true \
  -PenablePublish=true \
  -Plsp.buildSearchableOptions=true \
  :lang:intellij-plugin:publishPlugin
```

For snapshot Marketplace publishes, the build derives a unique timestamped publish version automatically so JetBrains Marketplace accepts repeated alpha uploads.

### Expected `buildSearchableOptions` Noise

When `-Plsp.buildSearchableOptions=true` is enabled, Gradle launches a headless IntelliJ instance to traverse settings pages and generate searchable options metadata. That IDE process emits a lot of warnings that look alarming but are not plugin verification failures.

The most common expected warnings are:

- `InstanceNotOverridableException` from internal IntelliJ services
- `Daemon rejected discovery request` against the local `.intellijPlatform/ides` directory
- `Job was cancelled` stack traces from background Marketplace/UI requests during panel disposal
- bundled JetBrains theme warnings such as `Theme Islands Darcula ... deprecated`
- headless environment warnings such as `JCEF is manually disabled`

What matters is the Gradle task outcome:

- `BUILD SUCCESSFUL` means searchable options generation completed
- Plugin compatibility is determined by `:lang:intellij-plugin:verifyPlugin`, not by those headless IDE warnings
- JetBrains Marketplace upload success/failure is determined by the `publishPlugin` task response, not by searchable-options log noise

### Publishing

The nightly build publishes master's plugin to the JetBrains Marketplace each night master has moved, or when
dispatched with `publish`, as the [workflow guide](../../.github/github-workflows.md#plugin-publishing) describes.
A publish by hand runs `publishPlugin` with `-PenablePublish=true` and a Marketplace token in
`JETBRAINS_TOKEN`; a snapshot gets a unique timestamped version. The plugin goes to the Marketplace
channel that `xdk.intellij.release.channel` names, `alpha` by default, which
[the Marketplace section](#from-the-jetbrains-marketplace) says how to install from. Signing takes `JETBRAINS_CERTIFICATE_CHAIN`, `JETBRAINS_PRIVATE_KEY` and
`JETBRAINS_PRIVATE_KEY_PASSWORD`.

### Upstream compatibility bridges

Labels use Ecstasy; implementation names retain Xtc. Upstream compatibility bridges carry searchable
`// TODO LSP4IJ:`, `// TODO INTELLIJ:` or `// TODO LSP4J:` comments with their removal conditions and their affected behavior in the
[client compatibility limits](../doc/manual-test-plan.md#client-compatibility-limits).

### How the plugin talks to the language server

```
┌──────────────────────────────────────────────────────────────────┐
│                    IntelliJ IDEA (JBR 25)                        │
│  ┌──────────────────────┐    ┌────────────────────┐              │
│  │ Ecstasy plugin       │    │ LSP4IJ plugin      │              │
│  │ (this plugin)        │───▶│ (Red Hat)          │              │
│  │                      │    │                    │              │
│  │ - Project wizard     │    │ - LSP client       │              │
│  │ - Run configurations │    │ - DAP client       │              │
│  │ - TextMate grammar   │    │ - JSON-RPC         │              │
│  │ - XtcLanguageClient  │    │ - stderr capture   │              │
│  └──────────────────────┘    └─────────┬──────────┘              │
│                                        │ stdio (JSON-RPC)        │
└────────────────────────────────────────┼─────────────────────────┘
                                         │
                              ┌──────────▼──────────┐
                              │ Ecstasy language    │
                              │ server, a process   │
                              │ of its own: JBR 25, │
                              │ java -jar           │
                              │  bin/xtc-lsp-server │
                              │  .jar, off the      │
                              │  plugin's classpath │
                              └─────────────────────┘
```

**Key points:**
- The LSP server runs as a **separate out-of-process** Java process using IntelliJ's JBR 25
- Out-of-process execution provides classloader isolation (avoids lsp4j conflicts with LSP4IJ) and crash/memory isolation
- The server JAR lives in `bin/` (not `lib/`) to avoid classloader conflicts with LSP4IJ
- The server command line is built using LSP4IJ's `JavaProcessCommandBuilder` which resolves the JBR java binary automatically
- Communication is via stdio (stdin/stdout) using JSON-RPC; logging goes to stderr
- `XtcLanguageClient` bridges IntelliJ Code Style settings to the LSP server via `workspace/configuration`
- LSP4IJ captures stderr and shows it in the Language Servers panel
- Debug sessions use LSP4IJ's DAP client; `LanguageServerDebugProcessHandler` carries their messages over
  the language server's connection
- The `runIde` task also tails `~/.xtc/logs/lsp/server-*/server.log` to the Gradle console

### Source packages

| Package (`org.xtclang.idea`) | What it holds |
|------------------------------|---------------|
| (top level) | The file type, icons, TextMate grammar, lexer, commenter and live-template context |
| `editor` | Brace matching and Enter handling |
| `lsp` | The language server: its connection, client, settings pages, runtime, logs and commands |
| `dap` | Debugging through LSP4IJ's DAP client, over the language server's connection |
| `run` | Run, test and attach configurations, embedded builds and runs, gutter icons, the build mode |
| `project` | The New Project wizard |
| `style` | Code Style settings |

## Troubleshooting

### "xtc: command not found"

Only the *xtc command line* run mode runs the `xtc` on the `PATH`; install an XDK whose javatools
match the plugin's and put its `bin` on the `PATH`, or choose another **Run with** mode.

### Build errors after project creation

1. Ensure Gradle wrapper was created (check for `gradlew` in project)
2. Try **File → Invalidate Caches and Restart**
3. Re-import the Gradle project

## License

Apache License 2.0 - See [LICENSE](../../LICENSE.md) for details.
