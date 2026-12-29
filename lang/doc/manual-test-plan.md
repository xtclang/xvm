# Ecstasy Language Server - Manual Test Plan

This plan lists the scenarios that test the compiler-backed language server and its IntelliJ and
VS Code integrations, in the order to run them, and says how to run each one by hand. The
[shared catalog](../test-fixtures/compiler-playbook/scenarios.json) has 367 scenarios: X1–X367
(X252, X253 and X273–X275 are retired), CFG1–CFG3 and 7a.8/7a.9. A case there holds its sources,
its values and its `manual` notes; its row here says what to do and what to expect.

The IntelliJ and VS Code playbooks run every scenario of the catalog in a real editor and check its
results. They read this file: its `xtc` fixture programs, and its X rows, which stay in the
catalog's order. What a playbook can't observe is checked by hand, as a case's `manual` notes say:
rendered appearance such as popup and hierarchy layout and theme colors, a physical key press (a
playbook invokes the action that the key is bound to), native operating-system dialogs, and a long
interactive memory soak.

1. [Run the playbooks](#run-the-playbooks)
2. [Prepare a manual session](#prepare-a-manual-session)
3. [Scenarios](#scenarios): X1–X367, with CFG1–CFG3 after X52 and 7a.8/7a.9 at the end
4. [Editor features by area](#editor-features-by-area): checks 1–20 on one small module
5. [VS Code extension playbook](#vs-code-extension-playbook)
6. [Coding agents](#coding-agents): the MCP tools, from an agent, an IDE or the MCP Inspector
7. [Server lifecycle, startup and settings](#server-lifecycle-startup-and-settings)
8. [Client compatibility limits](#client-compatibility-limits) and [Troubleshooting](#troubleshooting)
9. [Appendix: features by adapter](#appendix-features-by-adapter)

## Run the playbooks

Run both editors' playbooks in a Linux container, on a virtual display, from the repository root;
`./gradlew tasks --group playbook` lists the tasks. They need Docker, or Podman with
`-Porg.xtclang.docker.command=podman`, and the IntelliJ playbook needs 14 GB of the container
engine's memory. The first run builds the container's image, `localhost/xvm-playbook`.

```bash
./gradlew containerPlaybookBuild                               # xdk:installDist and publishLocal, for X303, X336 and X337
./gradlew containerPlaybook                                    # both editors, IntelliJ first
./gradlew containerPlaybookIntellij                            # one editor
./gradlew containerPlaybookVsCode -PplaybookCases=X307,X324    # one editor's selected cases
```

The tasks run `lang/intellij-plugin/container/playbook.sh`, which takes other Gradle arguments
too, with the container engine in `XTC_CONTAINER_COMMAND`; without it, `docker`, or `podman` where
Docker isn't installed:

```bash
lang/intellij-plugin/container/playbook.sh playbook X257 -Plsp4ijChannel=nightly \
    -Plsp4ijVersion=<version>                                                  # with an LSP4IJ nightly
lang/intellij-plugin/container/playbook.sh gradle :lang:vscode-extension:testVscodeExtension \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true                     # the VS Code suite
```

Each run exports the checkout as it is, uncommitted changes included. It copies IntelliJ's run
directories to `lang/intellij-plugin/build/reports/compiler-playbook`, where a native run puts them
and the same cleanup prunes them, and VS Code's reports to `lang/vscode-extension/build/reports`. A
run that tests first does what `containerPlaybookBuild` does when the XDK in its slot's volumes was
built from other sources than the checkout's, and says so in its log (`xdk: rebuilding, as ...`, or
`xdk: not rebuilt, ...`). On an Apple machine the container is aarch64 Linux, with its own fonts and
timing. Pin an LSP4IJ nightly's version: the latest may not compile against the plugin.

On a desktop, run the native playbooks one after the other. Each editor takes the focus, and
whatever another window does reaches it: keys typed elsewhere land in its editor (X150, X283), and
IntelliJ drops an editor hint while it isn't the active application (X74, X307, X312). Leave its
window to the playbook until the run ends; IntelliJ's status bar shows the current case and the
counts done and left.

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    --rerun-tasks --no-build-cache
./gradlew :lang:vscode-extension:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    --rerun-tasks --no-build-cache
```

IntelliJ's task adds the startup, focus, settings and project-lifecycle sessions; with
`-PplaybookHostChecks=true`, VS Code's first runs the server's unit and packaged-stdio suites. To
run selected cases, give their IDs (here structure, diagnostics, hover and typed completion):

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
    --tests '*CompilerPlaybookTest.compilerPlaybook' \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    -PintellijPlaybookCases=X1,X2,X3,X6 --rerun --no-build-cache
./gradlew :lang:vscode-extension:testCompilerPlaybook \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler \
    -PcompilerPlaybookCases=X1,X2,X3,X6
```

The IntelliJ method filter runs only the feature session; without it the lifecycle sessions run
too. A selected VS Code run never runs the server's suites. To check a change to refreshes or
moves, select X103, X118, X130, X146, X161, X162, X163, X169, X173, X174, X175, X176, X216, X217,
X218 and X259. With the extension assembled, `npm run test:playbook -- --cases=X95` in
`lang/vscode-extension` runs the same cases directly. Unknown, duplicate or empty IDs fail before
the editor opens.

### Acceptance reports

Each editor writes its results under `lang/<editor>/build/reports/compiler-playbook/run-*/`, with
`intellij-plugin` or `vscode-extension` for `<editor>`. `results.json` has the catalog's file and
SHA-256 hash, the selected IDs, and each case's status, duration and failure. VS Code also writes
`latest-run.txt`, naming the latest run, a readable `results.txt`, its logs and the run's
workspace; IntelliJ writes IDE failures, screenshots, server traces, and `ide-paths.txt`, naming
its profile and log directories. IntelliJ's JUnit XML is under
`lang/intellij-plugin/build/test-results/testCompilerPlaybook/`, but each case's status and the IDE
errors (`ideFailures`) are in `results.json`, not in the task's summary.

A selected run reports the cases it leaves out (VS Code `not-selected`, IntelliJ `not-run`) and
can't accept the whole catalog. `not-run` is also a case that an earlier failure stopped: a timeout
or a failed workspace cleanup ends the run, and the cases after it stay not run. A fixture changed
during a case fails it, a mutation, completed or timed out, is never replayed, and an unexpected IDE
error fails acceptance. IntelliJ covers 365 cases fully and 1 in part, X314, with its limitation in
the catalog. A partial case never counts as a full pass.

Cases may carry `tags` from the catalog's `tagDefinitions`, which the reports copy. `slow` marks
the 19 cases that take 10 seconds or more in either editor: X27, X50, X65, X67, X97, X108, X122,
X142, X143, X144, X145, X146, X148, X265, X277, X303, X337, X366 and CFG1. Most cases take one to
four seconds.

IntelliJ's report cleanup keeps the payloads of the five newest completed runs, and of the ten
newest failed runs with their traces, however many runs passed after them;
`-PplaybookRetainedRuns=N` and `-PplaybookRetainedFailedRuns=N` change those counts. Older runs,
passed or failed, keep their results, and a `.keep-artifacts` marker keeps a run whole. A run is
complete once its IDE has closed, whether it passed or failed; cleanup leaves a run in progress
alone. It compresses a completed run's server traces (`server-trace/lsp-trace-*.jsonl.gz`) and its
client traces of 1 MiB or more. Of the passing runs that keep their payloads, the newest of each
mode (features, tour, ...) keeps its traces, and the others keep their results, screenshots and
logs without them. Cleanup reads pass and fail from `results.json`.

### The server's own checks

Some checks need no editor. Each is a task of `lang/lsp-server`; run it with
`-PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler`, and
`--rerun --no-build-cache` to run it again:

- `compilerStdioTest`: the packaged server over stdio
- `emissionTest`: the compiler's output, as an editor can't show it: atomic operations through
  qualified, implicit, enclosing-instance and generic receivers, diagnostics of sources and
  dependencies, and dense-switch bytecode
- `dependencyHostTest`: the [dependency host API](#dependency-host-api-checks)
- `sourceGraphHostTest`: [automatic source recompilation](#automatic-source-recompilation-host-checks)
- `graphQueryTest`: [configured-graph references](#i-configured-graph-references-and-method-rename)

```bash
./gradlew :lang:lsp-server:emissionTest --rerun --no-build-cache \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
```

## Prepare a manual session

Run the commands from the repository root, with JDK 25 or newer to start Gradle. Every
`./gradlew :lang:*` command needs `-PincludeBuildLang=true -PincludeBuildAttachLang=true`. The
first run may download the IDE, Node and native parser tools.

### Launch an editor

```bash
# IntelliJ sandbox with the plugin and the compiler server
./gradlew :lang:intellij-plugin:runIde \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler

# Or a VS Code Extension Development Host
./gradlew :lang:vscode-extension:runCode \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
```

The compiler adapter is the default; `-Plsp.adapter=compiler` makes it explicit where local
properties choose another. `-Plsp.adapter=treesitter` builds the syntax-only Tree-sitter adapter
and `-Plsp.adapter=mock` the mock one; the [appendix](#appendix-features-by-adapter) says what each
does. To install the VS Code extension instead, see its [setup](#setup).

Open a scratch folder (VS Code) or project (IntelliJ) in the launched editor; a playbook's own
window is a separate one. The XDK's libraries are bundled with the server, so no `XDK_HOME`, XDK
installation or compiler of your own is needed. The first compilation in a session takes about a
second (class loading, reading the XDK, a JIT still warming up) and later ones about 60 ms.

### Confirm the backend

The server runs out of process and writes its log to `~/.xtc/logs/lsp/server-*/server.log` for
both editors; **Ctrl+Alt+X, then L** (macOS: **Control+Option+X, then L**) shows it. It announces
itself on startup:

```
========================================
Ecstasy Language Server v<version>
backend: Ecstasy Compiler
log file: file:///Users/you/.xtc/logs/lsp/server-<PID>-<start-time>/server.log
========================================
```

The `backend:` line names the adapter: `Ecstasy Compiler`, `Tree-sitter` or `Mock`. `Mock` together
with `tree-sitter was requested but failed to initialize` means that Tree-sitter was asked for and
the server fell back to Mock. A client can also ask with `xtc/healthCheck`, whose `adapter` is
`XDK`, `TreeSitter` or `Mock`. Read the log even when the colors look right: the editor's TextMate
colors and snippets work with any adapter.

With the compiler, every compilation logs its time and heap:

```
XdkAdapter - compile: scope=file:///X.x in 0.1 s, heap 280 MB -> 281 MB [modules=24, constants=207196, invalidations=10]
```

Compilations run one at a time; the execution trace shows what waits and for how long (7a.5).

### Run a scenario

1. Save the fixture programs that a scenario section starts with, under the names and in the
   layout it gives. For a case whose sources are in the catalog, find its ID in
   [scenarios.json](../test-fixtures/compiler-playbook/scenarios.json) and copy its `values`,
   decoding the JSON strings. Keep a multi-module case's source-module configuration.
2. Do the row's action and compare what the editor shows, and the edits to the source, with its
   expected result. `|` in a row and `§` in the catalog mark the cursor; don't type them. Undo each
   temporary edit before the next row, and let diagnostics settle: a parse failure can hide the
   semantic answers of a whole module. A deliberately incomplete program can have diagnostics while
   completion and signature help still work.
3. Use the editor's action search where a shortcut conflicts with your keymap; VS Code's shortcuts
   are in the [keybindings reference](#keybindings-reference). If the editor doesn't offer an
   action, record the case as not exercised, not as passed.
4. To compare adapters, **Tools → Switch Ecstasy Language Adapter** (IntelliJ) or **Ecstasy: Switch
   Language Adapter** (VS Code) restarts the server with another adapter and restores the open
   buffers. Switch back to the compiler before going on.

For a finding, record the commit, the editor and its version, the adapter, the case's ID, the exact
source and actions, the expected and actual results, and the server's and editor's logs.
[Client compatibility limits](#client-compatibility-limits) lists the editors' known failures.

## Scenarios

Run these with the compiler adapter, in either editor, in this order. A section starts with its
fixtures; later sections reuse earlier ones where they say so.

### A. Diagnostics, navigation and structure

Save this as `Navigation.x`:

```xtc
module Navigation {
    class Holder {
        Int value = 1;
        Int read() {
            Int value = 2;
            return value + this.value;
        }
    }

    String text(Object input) {
        Object value = input;
        if (value.is(String)) {
            return value;
        }
        return value.toString();
    }
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X1 | Open the saved file; inspect Problems, Outline, folding and Expand Selection inside `return value;`. | No errors. Outline includes the module, class, property and methods, a method with what it returns and takes and a property with its type; folding follows their blocks; selection grows through enclosing syntax. |
| X2 | In `read`, change `Int value = 2;` to `String value = 2;`, then undo. Separately change `input` to `missing` in the initializer in `text`. | Real compiler diagnostics identify the type mismatch and unresolved name at their source spans, with compiler codes. Each clears after correction without saving. `// ERROR: test` alone produces no diagnostic. |
| X3 | Hover `value` in `text`'s `return value;`, then in `return value.toString();`. | The first use has narrowed type `String`; the second has `Object`. Go to Definition from either reaches the same local declaration. |
| X4 | In `read`, use Go to Definition, Find References and occurrence highlighting on the bare `value` in `return value + this.value;`. Repeat on `this.value`. | The local and property lead to different declarations and separate reference sets despite identical spelling. Highlights stay within the document and distinguish reads from writes; X41 checks an assignment target. |
| X5 | Run Go to Definition on `String`. Then remove the final closing brace and inspect Outline, folding and selection; restore it. | The matching bundled library opens read-only at the String declaration. Recoverable syntax retains surrounding structure with a parser diagnostic; stale semantic targets are not reused. A badly broken header may leave structural gaps or a cursor-only selection. |

Also run [**7a.8**](#7a-compiler-adapter-specifics) with `DupAnno.x`: the duplicate inherited
annotation produces exactly one `VERIFY-75` warning.

**Problems view checks (X2 and 7a.8).** In VS Code, open **View → Problems** (Cmd+Shift+M on macOS,
Ctrl+Shift+M elsewhere). Clear the text filter, enable both Errors and Warnings, and disable
“Active File Only” while comparing files.

1. Make each X2 edit. Check that the row belongs to Navigation.x, has **Error** severity, the
   compiler message/code and a line/column matching the marked source range. Click the row or use
   **Go to Next Problem** (F8); the editor must select that source location.
2. Correct it without saving. The row, red squiggle and error count must clear after analysis.
3. Open DupAnno.x from 7a.8. Check exactly one **Warning** row with code `VERIFY-75`. This warning
   selects the derived property's `x` declaration. The compiler reports a structure, and the adapter
   maps that exact declaration to its source token. Remove only the derived `@Atomic`: the warning
   row/count must clear without saving. Undo to restore one warning. Binary-only structure
   diagnostics retain a document-level fallback.
4. Leave the warning in DupAnno.x and introduce an X2 error in Navigation.x. Both file groups and
   severities must remain visible; correcting one must not remove the other's diagnostic.

The Problems view's rendered rows, severity icons, filters and counts, and clicking a row, are
checked by hand.

### B. Typed and scope-aware completion

Save this as `Editing.x`:

```xtc
module Editing {
    class Box<T> {
        T item;
        private T itemMethod() = item;
        String choose(String first, String second) = first;
        Int choose(Int first, Int second) = first;
        T pair(T first, T second) = first;
        <U> U generic(U first, U second) = first;
        void inspect(T itemLocal) {}
    }

    class Tools {
        static Int itemFunction() = 1;
        static Int itemConstant = 2;
        Int itemProperty = 3;
        Int itemMethod() = 4;
        private static Int itemHidden() = 5;
        static class itemType {}
        private static class itemPrivate {}
    }

    String getValue() = "text";
    void run(Box<String> box, String itemParameter, Object value) {}
}
```

Use **Trigger Completion / Basic Completion**, not just the popup triggered by typing. Replace
the body of `run` for X6–X10 and X12; for X11 use `Box.inspect`. Undo after each row.

These rows deliberately contain unfinished names. For example, `.si` is the partially typed
`.size` in X7/X8/X14. `COMPILER-36: Could not find name "si" within "String"` is expected at that
point: `String` is the receiver's type, and `si` is not one of its members. (`COMPILER-38` is the
related `Name "..." is unresolvable` diagnostic.) Completion offers `size` while compilation
still reports the unfinished source; the diagnostic clears once the completion is accepted.

| # | Temporary body / action | Expected result |
|---|-------------------------|-----------------|
| X6 | `box.|;`, then `box.it|;` | Public members include `item` with substituted type `String`. The prefix filters to matching names; private `itemMethod` is absent. Accepting `item` replaces only `it`, preserving the receiver and semicolon. A bare property access is not a valid statement; change the accepted text to `String selected = box.item;` to confirm diagnostics clear. |
| X7 | `Int size = getValue().si|;` | `size` is offered from the expression receiver's `String` type. Accept it: `Int size = getValue().size;` has no errors. |
| X8 | `if (value.is(String)) { Int size = value.si|; }` | `size` is available because of flow narrowing. Accept it and check diagnostics clear. Undo the guard too when finished. |
| X9 | `Int itemLocal = 1; Int itemUnassigned; item|; Int itemLater = 2;` | Offers `itemLocal` and `itemParameter`; excludes the unreadable unassigned variable and the later declaration. |
| X10 | Put the cursor in the empty `run` body and invoke completion without typing a prefix. | Visible parameters such as `itemParameter` appear. Accepting one inserts at the cursor without deleting a brace or nearby text. Undo the insertion afterward. |
| X11 | In `Box.inspect`: `ite|;`. Then try `{ Int itemClosed = 1; } Int item = 2; ite|;`. | First: implicit `item`, private `itemMethod` and parameter `itemLocal`, with formal type `T`. Second: local `item` has type `Int`, the property is shadowed, and closed-scope `itemClosed` is absent. |
| X12 | In `run`: `Tools.item|;` | Offers static `itemFunction`, `itemConstant` and nested `itemType`; excludes instance `itemProperty`/`itemMethod` and private `itemHidden`/`itemPrivate`. |
| X13 | In `run`: `Strin|;`. Then add module import `import ecstasy.text.StringBuffer as Buffer;` and try `Buffe|;`. Replace the import with `import ecstasy.text.*;` and try `StringBuffe|;`. | Implicit `String`, explicit alias `Buffer`, then wildcard-imported `StringBuffer` appear. Restore the file between import variants. |
| X14 | Repeat X7 with `/* 😀 */` before the statement on the same line and the file saved with CRLF line endings. | The accepted completion still replaces exactly `si`. No shifted edit, damaged emoji or extra character. |

### C. Selected signatures and incomplete-call candidates

Keep `Editing.x`. Replace `run`'s body with the call in each row. Invoke **Trigger Parameter Hints /
Parameter Info** at `|`; leave the closing `)` in place, as an editor normally does.

| # | Call / action | Expected result |
|---|---------------|-----------------|
| X15 | `box.choose("x", |);`, then `box.choose(1, |);` | The first offers the `String` overload, the second the `Int` overload. The second parameter is active. These are applicable **candidates**, not final overload selections. |
| X16 | `box.pair(second = "x", first = |);` | Signature types are `String` from `Box<String>`; `first` is active despite being the second written argument. Insert `"y"`: diagnostics clear and the now-valid call uses the compiler-selected signature. Go to Definition on `pair` reaches its declaration. |
| X17 | `box.generic("x", |);`, then `box.generic(|);` | The first infers `String` for the expected second parameter. Without an argument, the type remains formal `U`, not an invented `Object`. |
| X18 | `box.choose(True, |);`, `box.pair(unknown = |);`, and `box.pair(first = "x", first = |);`, one at a time | No applicable signature for incompatible types, an unknown label or a duplicate label. Earlier hints must not remain visible as the answer to the new request. |
| X19 | Inside `Box.inspect`: `pair(itemLocal, |);`. Then add `static String join(String first, String second) = first;` to `Tools` and try `Tools.join("x", |);` in `run`. | Implicit-instance and static calls both show applicable candidates with the second parameter active. Fill in the missing values and confirm diagnostics clear. |
| X20 | Use `box.pair(second = "x", |);`. Then complete `box.choose("x", "y");` and navigate from `choose`; repeat with `box.choose(1, 2);`. | After a named argument without a new label, no guessed parameter is highlighted. Complete calls select and navigate to the correct distinct overloads. |

The candidate label/documentation does not mean an unfinished overload has been selected. Ecstasy
allows trailing commas in valid calls: such a call can already have a selected signature.
Empty final positional slots and pending named values also offer compiler-fitted readable locals,
parameters and implicit properties/constants, including direct final typed argument prefixes (X77–X82). Normal diagnostics may
remain while these deliberately incomplete calls
still provide useful hints; accepting a valid value clears them.

### D. Module files, overlays and type hierarchy

Create this layout in the scratch folder. Save both files, then close `Child.x` while keeping
`Project.x` open.

```text
Project.x
Project/
    Child.x
```

`Project.x`:

```xtc
module Project {
    interface Named {}
    class Base<Element> implements Named {
        Element echo(Element value) = value;
        Int item = 1;
    }
}
```

`Project/Child.x`:

```xtc
class Child extends Base<String> {
    String answer() = echo("member");
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X21 | From `Base` in the root, Find References and search workspace symbols for `Child` (Go to Symbol in Workspace). Open Child and navigate from `Base` and `echo`. | References and symbol search include the closed member. Definitions land on the correct names in Project.x. Search covers analyzed module sessions, not every unopened module in the workspace. |
| X22 | Show Type Hierarchy on `Child`; expand supertypes. Show it on `Base` and `Named`; expand subtypes. | Direct links are `Child → Base<String> → Named`, with correct file locations. Expanding Base's subtypes finds Child even if its tab is closed. Generic arguments remain visible. |
| X23 | Keep both files open. Change Base's name to `Renamed` in the root without saving, then undo. | Child's diagnostic changes without an edit there, then clears after undo. No generic internal error is added to the root merely because the member has an error. |
| X24 | Add `void inspect() { ite|; }` in Child and complete. Change root property to `String item = "overlay";` without saving; repeat completion in Child. | `item` changes from `Int` to `String` using the unsaved root. Undo the root change: completion returns `Int`. No temporary source files are written. |
| X25 | Create a named, unsaved `Project/pkg/Added.x` buffer with `class Added extends Base<String> {}`. | The new member and implicit package join the current module; diagnostics and Base's hierarchy reflect Added. An anonymous Untitled buffer without this URI is not this test. |
| X26 | With Project.x still open, introduce an error in Child, then discard changes and close Child. Reopen it. | The saved disk version replaces the overlay; its obsolete diagnostic clears. Navigation and hierarchy use the restored source. |
| X27 | With Project.x open, create `Project/Bad.x` on disk containing `class Bad extends Missing {}`; wait, then delete it. | Watched-file notifications refresh membership; the closed file's diagnostic appears and then clears. Run in a workspace containing these files so the client watches them. |
| X28 | Open hierarchy on Child. Temporarily replace the member file with `class Child {}`, wait for analysis, then expand the old item and reopen hierarchy. Undo. | The old item cannot return edges from the previous compilation; a fresh hierarchy no longer claims Base as parent. Restoring the file restores the edge. `Object` is an interface, so `extends Object` is not a valid replacement fixture. |

### E. Edits, cancellation and capability boundaries

| # | Action | Expected result |
|---|--------|-----------------|
| X29 | In Editing.x, alternate rapidly between X15's String and Int arguments and request hints/completion. Finish with a valid call. Repeat while editing a module sibling. | The final answer and diagnostics match the latest text. Superseded queries do not resurrect old types, offsets or errors. |
| X30 | Start a completion/hint request, dismiss it and close the document; reopen it. Repeat around a language-server restart. | No response repopulates a closed document, no hanging UI, and the reopened file gives current answers. Dismissing a popup does not guarantee the client sends cancellation; protocol cancellation is also covered by the automated stdio tests. |
| X31 | Inspect compiler-mode capabilities, then format a module with an unindented body. | Declaration lookup, formatting, range formatting, code actions and code lenses are advertised; formatting produces edits. Inline values are not advertised. Document colors and monikers are not advertised. Native formatting is exercised further in X102/X107. |
| X32 | Try completion in `box.pair(unknown = \|);`, `box.pair(first = "x", first = \|);`, `box.pair(True, \|);`, `box.pair("x", "y", \|);`, and `missing(\|);`. | Unknown or duplicate labels, incompatible or excess arguments, and unresolved calls offer no argument values. Valid argument-value insertion, including positions before a later written argument, is covered by the positive completion scenarios. |

### F. Type-definition and implementation lookup

Save this as `Lookups.x`. Use **Go to Type Definition** (IntelliJ: **Go to Type Declaration**),
and **Go to Implementations / Go to Implementation(s)** from the editor action menu.

```xtc
module Lookups {
    interface Mapper<T> { T map(T value); }
    class TextMapper implements Mapper<String> {
        @Override String map(String value) = value;
        String map(Int value) = value.toString();
    }
    class Child extends TextMapper {
        @Override String map(String value) = value;
    }
    class Inherited extends TextMapper {}
    class Unrelated { String map(String value) = value; }
    TextMapper make() = new TextMapper();
    void run(Mapper<String> mapper, TextMapper|Unrelated value) {
        mapper.map("text");
        value.toString();
        if (value.is(TextMapper)) { value.toString(); }
        make();
    }
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X33 | Go to Type Definition on `mapper` in `mapper.map("text")`, then on `make` in its call and declaration. | The variable navigates to `Mapper`, not its `String` argument; the method navigates to its `TextMapper` return type. |
| X34 | Go to Type Definition on `value` before the `if`, then inside the narrowed branch. | Before narrowing, two targets: `TextMapper` and `Unrelated`. Inside, only `TextMapper`. A chooser/peek list instead of a direct jump is normal for multiple targets. |
| X35 | Go to Type Definition on `value` in `Mapper`'s method signature, then on the written `String` in TextMapper. | The formal value type leads to the declaration of `T`; the bundled `String` type opens its matching read-only declaration. No same-spelled local substitute is returned. |
| X36 | Find Implementations on `Mapper`. | `TextMapper`, `Child` and `Inherited`, once each. `Unrelated` is excluded despite its matching method shape. These are nominal declaration-level results, not a search for every structurally compatible class. |
| X37 | Find Implementations on the interface's `map`, then on the call `mapper.map("text")`. Repeat on Child's override. | Interface/call: the String bodies in TextMapper and Child. The Int overload and Unrelated's method are excluded; Inherited adds no duplicate body. Child's override resolves to its own body. |
| X38 | Return to the two-file Project fixture in section D. Go to Type Definition on the return-type `Child` after adding `Child make() = new Child();` to the root. Find Implementations on Base's `echo`; repeat after adding two blank lines before Child without saving, then after a broken member edit and correction. | Type-definition reaches the closed/member source at its current position. The inherited method points to the actual Base body once. A parse failure clears semantic targets until correction; old offsets are never reused. |

Implementation lookup requires a successful current module compilation. Concrete classes can be
their own implementation target. Interface default bodies and mixin bodies from composed hosts
can be source targets; an unused mixin is not an implementation of its `into` constraint.
A user-written override inside an anonymous class is also a method target, although the synthetic
class is not listed as a named type implementation.
Property/accessor implementation checks are in section J. Concrete delegation is covered in
section K; synthetic redirect targets and unknown runtime receivers remain outside lookup.

### G. Call hierarchy, semantic highlighting and inlay hints

Save this as `Consumers.x`. Enable semantic highlighting and inlay hints in the editor. For call
hierarchy use **Show Call Hierarchy** (VS Code) or the client's incoming/outgoing call view.
In IntelliJ, record an unavailable LSP action as not exercised. Semantic token colors depend on
the theme; VS Code's **Developer: Inspect Editor Tokens and Scopes** shows the actual token kind.

```xtc
module Consumers {
    static Int leaf(Int input, Int extra = 2) = input + extra;
    static String leaf(String text) = text;
    Int run(Int seed) {
        var number = leaf(1);
        val label = leaf("text");
        number += leaf(input = 2, extra = 3);
        function Int() fn = () -> leaf(seed);
        return number + label.size + fn();
    }
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X39 | Show incoming calls for the Int `leaf`, then outgoing calls for `run`. | Incoming groups two sites under `run` and one under `<lambda>`. Outgoing `run` lists the Int and String overload separately; the lambda's call is not attributed to `run`. |
| X40 | Expand the lambda's outgoing calls. Inspect the dynamic `fn()` call. | The lambda leads to Int `leaf`; `fn()` does not invent a statically selected edge. Call ranges navigate to the caller's source. |
| X41 | Inspect tokens for `leaf`, `seed`, `number` and the `number +=` target. Select `number` to highlight occurrences. | Function, parameter and variable kinds reflect resolved identities. Static/declaration/modification modifiers are present where applicable. Highlights distinguish the write and subsequent read. Theme colors may coincide. |
| X42 | Inspect inline hints in `run`; compare positional and named calls. Then use the shared `inferred` source with a destructured pair and `(value) -> value`. | `number: Int` and `label: String` inferred-type hints; `input:` and `text:` before positional values. The named call has no redundant hints and omitted default `extra` has none. Explicit declarations get no inferred-type hint. The original fixture also has an inferred `Int` lambda return (three type hints total); the additional shared source has two destructured types plus lambda parameter/return types (four total). |
| X43 | Keep hierarchy items open, insert a blank line before `run`, then reopen hierarchy. Break the module with an unfinished declaration, correct it and close/reopen the file. | Fresh results use current ranges. Old hierarchy items do not resolve against the edited snapshot. A parse failure clears semantic answers; correction restores them. |
| X44 | In the section D two-file fixture, add `static Int target(Int n) = n;` to Project and `Int callTarget() = target(1);` to Child, then close Child and show incoming calls on `target`. | `callTarget` and its call site point to the closed Child source. An unsaved member edit moves the result; stale positions are not reused. |

### Dependency host API checks

Binary artifact/source-index replacement has no editor setting or JSON-RPC endpoint. Source module
configuration is available separately in the following section. A Kotlin host can
export a successful `Compilation.toDependency()` and call
`XtcLanguageServer.replaceCompilerDependencies(listOf(dependency))`. Direct adapter hosts use
`replaceDependencies(...)` and reschedule the returned scope keys themselves. Binary-only artifacts
load with `XdkDependency.fromBinary(bytes)` and intentionally supply no source targets.

Run `dependencyHostTest` to check this boundary, which an ordinary editor launch doesn't configure:

```bash
./gradlew :lang:lsp-server:dependencyHostTest --rerun --no-build-cache \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
```

Expect dependency definition/type-definition and inherited generic method-body locations to point
to the exported sources. Replacing a library invalidates direct and transitive consumers, cancels
queued compilation/cursor work and preserves unrelated successful sessions. Server tests replace
an Int-returning library with a String-returning one: consumer diagnostics appear at the unchanged
document version, then clear when the original artifact is restored. Binary-only replacement removes
source links; compiling the dependency's current source uses that source rather than its old index.
The source-project checks below separately exercise builds from unsaved sources. Neither API
establishes a persistent workspace reference index.

### Automatic source recompilation host checks

For VS Code with the compiler build, open the folder containing Library.x and Consumer.x and add
this to workspace settings (`.vscode/settings.json`):

```json
{
  "xtc.compiler.sourceModules": [
    { "name": "Library", "uri": "Library.x" },
    { "name": "Consumer", "uri": "Consumer.x", "dependencies": ["Library"] }
  ]
}
```

No restart is needed. Relative URIs require one workspace folder; use absolute file URIs for
multi-root workspaces. Other clients can supply `initializationOptions.xtcCompiler` or the
`xtc.compiler` configuration section. In IntelliJ, use LSP4IJ's Ecstasy Language Server
**Configuration** JSON with nested `xtc.compiler.sourceModules`, as shown in the
[IntelliJ instructions](../intellij-plugin/README.md#compiler-source-module-configuration).
These are IDE-wide server settings; there is no dedicated Ecstasy project graph UI.
The explicit setting overrides automatic workspace discovery. Use `null` to restore discovery
or `[]` to disable it. An embedding host can also register the graph directly:

```kotlin
server.replaceCompilerSourceModules(
    listOf(
        XdkSourceModule("Library", "file:///workspace/lsp-project/Library.x"),
        XdkSourceModule("Consumer", "file:///workspace/lsp-project/Consumer.x", setOf("Library")),
    ),
)
```

Create these two files on disk:

```xtc
// Library.x
module Library { static Int value() = 1; }
```

```xtc
// Consumer.x
module Consumer { package lib import Library; Int run() = lib.value(); }
```

| # | Action | Expected result |
|---|--------|-----------------|
| X45 | Open Consumer.x without opening Library.x. Navigate from `value`. | Both modules compile; Consumer has no errors and definition points into Library.x. No separate Gradle build is needed. |
| X46 | Open Library.x and change its method to `static String value() = "text";` without saving. | Consumer gains a type error without an edit/version change there. Disk still contains the Int version. |
| X47 | Replace Library's method with `MissingType broken;`, then restore the original method. | The original compiler error belongs to Library. Consumer reports `DEPENDENCY-FAILED` and has no stale navigation; correction clears both files. |
| X48 | Make the unsaved String change again, then discard and close Library.x. Reopen it. | Consumer recovers using the Int version on disk; reopening uses current text. Closing an overlay does not retain its unsaved artifact. |
| X49 | While Library is closed, delete its root on disk, then restore it; ensure watched-file notifications reach the server. | Library reports `SOURCE-UNAVAILABLE`; Consumer reports `DEPENDENCY-FAILED`. Restoring the file clears both without editing Consumer. |
| X50 | Open an unsaved Library/Extra.x with `class Extra { MissingType broken; }`, then discard/close it. Repeat with a saved member and disk deletion. | The member owns its compiler diagnostic. Consumer blocks, then recovers when the invalid member disappears; removed diagnostics clear. |
| X51 | Make rapid valid/invalid edits in Library while querying Consumer, then leave a valid Int method. Keep an unrelated module open. | Final diagnostics/navigation use the latest inputs; obsolete requests cannot restore older facts. The unrelated module remains available. |
| X52 | Add Bridge.x with `module Bridge { package lib import Library; static Int value() = lib.value(); }`; register Bridge depending on Library and change Consumer's edge/import to Bridge. Repeat X46–X47. | Changes propagate Library → Bridge → Consumer. A broken Bridge blocks Consumer; correction restores the chain. |

There is a 100 ms edit debounce; compiler cancellation remains cooperative. Source cycles and
overlapping roots are rejected during configuration. Blocked consumers keep syntax-only
views (outline, folding, selection) parsed from their own sources; semantic views return when their
dependencies recover. Hosts must supply accurate edges;
the server does not infer a project graph from unresolved imports or build-tool files.

Automated adapter/server coverage of this setup, including uncooperative late compiler results,
cursor cancellation, snapshot timing and binary replacement, is `sourceGraphHostTest`:

```bash
./gradlew :lang:lsp-server:sourceGraphHostTest --rerun --no-build-cache \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
```

### Configuration update checks (CFG1–CFG3)

After X45–X52, set `xtc.compiler.sourceModules` to `[]`: Consumer should report its unavailable
Library dependency. Restore the list and expect diagnostics to clear without editing Consumer.
Introduce a cycle by adding Consumer as a dependency of Library: expect a configuration error and
the old working graph to remain active. Restore valid settings, repeat the same list, and verify
that existing semantic results remain available. These checks exercise the ordinary editor bridge;
the host-only binary-artifact section above still requires a Kotlin host.

### H. Compiler-validated rename

Use the compiler backend and an editor that advertises `workspace.workspaceEdit.documentChanges`.
If it does not, record this section as unsupported by that client; the compiler server deliberately
omits rename. Create `Rename.x`:

```xtc
module Rename {
    Int value = 10;
    private Int pick(Int input) = input;
    Int run() {
        Int local = pick(input = 1);
        function Int() captured = () -> local;
        return captured() + value;
    }
}
```

Use F2 (VS Code) or Shift+F6 (IntelliJ). Wait for diagnostics to clear before each case and undo
accepted edits before continuing. These are bounded semantic edits, not general member refactoring.

| # | Action | Expected result |
|---|--------|-----------------|
| X53 | Rename `local` to `renamed`. | Declaration and captured use change; `value` and unrelated names do not. Recompilation has no errors. |
| X54 | Rename `input` to `number`, first at its declaration, then after undo at `input = 1`. | Declaration, method body and named label all change; `=` and argument value remain intact. |
| X55 | Rename `local` to `value`. | No edits: the untouched property use would silently bind to the local even though compilation would succeed. |
| X56 | Without registering Rename.x in a source graph, try renaming `pick`, module `Rename`, property `value`, or a public method's parameter. | Rename unavailable. Public/lambda/constructor parameters, properties and module names remain unsupported. Ordinary instance methods require the explicit graph and checks in section I. |
| X57 | Start a rename and edit another file in the same module, close/reopen the target, or change its version before applying. | Pending work is canceled or rejected as changed; an edit for an old open-buffer version is not applied. Fast machines may need the controlled server regression below to exercise this race. |
| X58 | Introduce a syntax error, try rename, fix it and retry. Try an invalid identifier or an existing local name. | Broken/unsupported/conflicting requests give no edits or temporary diagnostics. A valid rename works again after correction. |

#### Additional compiler-validated rename checks

Cases **X109–X117** carry these sources, expected edits and file destinations in the catalog.
Each starts with the other consumers closed and checks a single Undo against every original
source and path. By hand, use a scratch workspace with automatic source discovery. Save
`RenameLibrary.x` and `RenameConsumer.x`, then wait for clean diagnostics:

```xtc
module RenameLibrary {
    class Box {
        construct(Int input, Int count = 1) { total = input + count; }
        Int total;
        Int pick(Int input, Int count = 1) = input + count;
    }
}
```

```xtc
module RenameConsumer {
    package lib import RenameLibrary;
    lib.Box make() = new lib.Box(count = 2, input = 1);
    Int use(lib.Box box) = box.pick(count = 2, input = 1);
}
```

- Rename the `pick` parameter `input` to `value`. Its declaration, body and named caller change;
  the constructor parameter stays unchanged. Undo, close RenameConsumer.x, and repeat to cover closed callers.
- Rename `input` at the constructor's named call. Its constructor declaration/body change, while
  the `pick` parameter stays unchanged. Undo. Rename to the already-used `count`: no edit is offered.
- Change the module declaration/import to `RenameLibrary.example.org`. Rename the module's `RenameLibrary`
  token to `Renamed`: the domain and local alias `lib` stay unchanged, and the root file moves.
- In a separate `App.x`, use `module App { void accept(tools.deep.Box value) {} }` and create
  `App/tools/deep/Box.x` containing `class Box {}`. Rename `tools` to `helpers`: only the package
  directory moves, uses change, and definition reaches the moved Box.x. Undo restores the tree.
- For composition variants, use the small fixtures in `XdkResourceRenameTest`: rename `read`
  through an interface delegate, a mixin override (including `super()`), and an `@Lazy` property.
  All written contract names/uses change and the resulting module compiles. Binary contracts and
  method-value escapes remain refused.

Explicit source settings use the native Rename action through `xtc/rename`, advertised as
`experimental.xtcRenameProposal = 1`. The response contains versioned edits plus the exact before
and after source graphs. It does not install either graph. Both clients reject a mismatched graph
or a stale settings snapshot before accepting the edit. Standard `textDocument/rename` continues
to refuse graph changes for clients without this persistence integration.
An explicit graph must contain every consumer you intend to update. An omitted source module
is outside the proof and will not be renamed; its mere presence beside a configured root does
not cause rejection. X119–X121 cover primary-constructor properties, lambda
parameters and escaped method values. Unsupported composition routes remain refused.
Project `xtc/rename` responses also describe this input boundary in `scope`; absolute registered
roots may be outside workspace folders.

- **VS Code:** keep the explicit graph in workspace settings (`.vscode/settings.json`, or the
  `settings` object of a saved `.code-workspace`). Rename edits only `xtc.compiler.sourceModules`
  in the same WorkspaceEdit as source text and moves. Comments and unrelated settings survive.
  Open settings documents feed the compiler immediately, including the interval after saving
  before VS Code refreshes its configuration cache. Native Rename follows
  `files.refactoring.autoSave` (default true); **Save All** also persists the settings and sources.
  Undo/Redo restore the graph along with the files. Global/folder-only configurations are refused.
  If Rename edits a file it also moves, disabling refactoring auto-save refuses the proposal
  before any edits: VS Code cannot reliably restore that unsaved resource history. Text-only
  renames and moves of unedited companions remain available.
- **IntelliJ:** open **Settings > Languages & Frameworks > Ecstasy > Compiler**. Select automatic
  discovery, or disable it and add module names, root URIs/relative paths and comma-separated
  dependencies. **Apply** saves through LSP4IJ's project settings and refreshes the running server.
  The resource-root column accepts a JSON array such as `["assets/templates", "shared/resources"]`.
  Leave it blank for compiler layout deduction; `[]` explicitly disables resources. Relative paths
  use the project root. **Refresh Gradle Model** imports evaluated build-defined paths. In VS Code,
  use the same `resourceRoots` array within
  `xtc.compiler.sourceModules`. Change/delete/recreate a referenced resource on disk and check
  dependency diagnostics refresh; a resource file is not an extra Ecstasy source root.
  Blank fields and duplicate roots are refused. **Reset** discards pending edits. The legacy LSP4IJ
  Configuration JSON remains the fallback until a project override exists. Rename and native
  Undo/Redo update that same effective store; a changed graph or changed settings owner refuses
  stale history. Project settings do not change other projects' global configuration.

X118 checks persistence, root and edge replacement, Undo, Redo and a second Undo. In VS Code, a
change to the settings document while the rename's reply is converted must be refused as stale,
with no source edits. With `-PcompilerPlaybookMultiRoot=true` the VS Code playbook opens a saved
two-folder `.code-workspace`, where X118 also tries a source-graph override in the second folder:
VS Code must reject that scope, and native Rename, Undo and Redo still work.

### I. Configured-graph references and method rename

Save these three files in one scratch folder. Register `Contracts` at `Contracts.x`, `Uses` at
`Uses.x` depending on `Contracts`, and `Dormant` at `Dormant.x` depending on `Contracts`, using
`xtc.compiler.sourceModules` as in section G. Start with only Contracts.x open.

```xtc
module Contracts {
    interface Mapper<T> { T map(T value); }
    class Base {
        Int pick(Int value) = value;
        Int choose(Object value) = 0;
    }
}
```

```xtc
module Uses {
    package api import Contracts;
    class Mapper implements api.Mapper<String> {
        @Override String map(String value) = value;
    }
    String run(api.Mapper<String> contract, Mapper impl) = contract.map("a") + impl.map("b");
    Int choose(api.Base box) = box.choose(1);
    conditional Int library(String text) = text.indexOf('a');
    class Named { @Override String toString() = "name"; }
}
```

```xtc
module Dormant {
    package api import Contracts;
    String run(api.Mapper<String> mapper) = mapper.map("c");
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X59 | Find References on the interface's `map` in Contracts.x, with Uses.x and Dormant.x unopened. | The declaration and the two calls through `api.Mapper<String>` appear. The concrete override and `impl.map` have their own identity and are excluded from this exact reference query. |
| X60 | Rename that `map` to `convert`; inspect the preview, apply, then undo. | Five edits across all three files: the contract, concrete override, and all three calls. No diagnostics after recompilation. Closed files have null edit versions; open buffers carry their current versions. IntelliJ persists edited closed consumers through the closed-document persistence bridge before opening them; the original open buffer stays unsaved. |
| X61 | Rename Contracts.Base's `pick` to `choose`. | No edit. The unchanged `box.choose(1)` would select a different overload even though the edited graph compiles. |
| X62 | Open Uses.x, invoke signature help inside `indexOf('a')`, then try renaming `indexOf`. Separately try renaming Named's `toString` override. | The bundled XDK supplies the Char overload's signature; binary `String.indexOf` cannot be renamed. The source override also cannot be renamed because its contract belongs to the bundled XDK. These are resolved binary targets, not missing dependencies. |
| X63 | Add a second `mapper.map("d")` call to Dormant's return expression without saving, query references/rename, then temporarily replace its body with `MissingType broken;`. Restore the fixture. | Queries include the unsaved call and rename uses its current buffer version. With Dormant, which uses `map`, broken, there is no reference list or rename edit, as its uses are unknown; proof compilations add no diagnostics of their own. Restoring it restores results. |

Each query captures and compiles the entire explicit graph, including closed members and transitive
consumers. References use exact compiler identities, including source uses of bundled binary members;
method rename follows ordinary instance-method override families and checks all written bindings,
selected calls and dispatch chains before returning edits. Binary ancestors,
mixin/delegating/capped chains and unknown bindings fail closed. Ordinary `super(...)` calls retain
their selected source body through the attempt's call-binding collector. Function-valued calls
expose validated signature types separately, without a selected method target. Instance-property
families/accessors, constructors and public-parameter renames remain outside this proof.
Inline-type and static-member renames are proven over the same graph.
Preparing a method rename identifies a candidate; the final graph proof can still reject it.
An explicit configuration limits the graph to its listed modules. Automatic discovery instead scans
workspace folders; neither mode proves closure over external clients of an exported API. Keep every
source consumer in the configured/discovered graph.

Controlled regressions in `XdkProjectQueryLifecycleTest` and `XdkCursorServerTest` cover changes in
another module, close/reopen, configuration/dependency replacement, canceled/superseded queries and
late disk changes before returning results. These races are hard to trigger reliably by hand.

For closed-member input checks, version conversion, cancellation and the repeated retention
workload, `graphQueryTest` runs those test classes of the server:

```bash
./gradlew :lang:lsp-server:graphQueryTest --rerun --no-build-cache \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
```

The retention test repeatedly replaces dependencies, rebuilds an explicit source graph, performs
rename/cursor proofs and closes/reopens the consumer. It reports actual latency and checks release
of compiler results, AST roots and pools after close and shutdown.

### J. Property and accessor implementations

Save this as `Properties.x`. Use **Go to Implementations** on the indicated property or accessor
name. A property query lists its effective getter/setter bodies or backing-field declarations;
an accessor query follows only that accessor. The query is declaration-level: a read of a property
has the same implementation set as its declaration, rather than selecting only its getter.

```xtc
module Properties {
    interface Named<T> { T name; }
    class Stored implements Named<String> { @Override String name = "stored"; }
    class Computed implements Named<String> { @Override String name.get() = "computed"; }
    class Inherited extends Stored {}
    class Unrelated { String name = "other"; }
    String read(Named<String> value) = value.name;

    class Base {
        Int value {
            Int get() = 1;
            void set(Int value) {}
        }
    }
    class Child extends Base { @Override Int value.get() = 2; }
    interface Defaulted { @RO String label { @Override String get() = "default"; } }
    class DefaultUser implements Defaulted {}
    class FieldUser implements Defaulted { @Override String label = "field"; }

    interface Missing { @RO String absent; }
    class Forward(Missing target) delegates Missing(target) {}
    class Delayed { @Lazy Int later.calc() = 1; }
    Int size(String text) = text.size;
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X64 | Find Implementations on `name` in `Named`, then in `value.name`. | Stored's `name` field and Computed's `get` body. Inherited adds no duplicate; Unrelated is excluded. |
| X65 | Query Base's `value`, then its `get` and `set` separately. Query Defaulted's `label`. | Property: Base's getter/setter and Child's getter. Getter: the two getter bodies only. Setter: Base's setter only. Defaulted: its default getter and FieldUser's field. |
| X66 | Query Missing's `absent`, Delayed's `later`, and `size` in `text.size`. | No invented target for an abstract/interface-delegated property, binary-only `@Lazy` getter/native storage or bundled binary source. |
| X67 | Create `Properties/Member.x` containing `class Member implements Named<String> { @Override String name.get() = "member"; }`. Close its tab and query Named's `name`. Open the member, insert two blank lines without saving, break its declaration, then restore it. | The closed member adds its getter. Unsaved positions move by two lines; parse failure clears implementation results; correction restores them. |

Lookup requires successful module analysis and uses copied source identities. It does not enable
property rename, infer a runtime delegate receiver or search every configured module for additional
implementations. Source Ref/Var annotation accessors are covered by X72 below; binary-only
accessors such as `@Lazy.get` still require an explicit host source index to navigate.

### K. Delegation, function calls and broader cursor contexts

Create Advanced.x:

```xtc
module Advanced {
    interface Api<T> { T map(T value); @RO T name; }
    class Engine implements Api<String> {
        @Override String map(String value) = value;
        @Override String name.get() = "engine";
    }
    class Forward(Engine target) delegates Api<String>(target) {}
    class Outer(Forward target) delegates Api<String>(target) {}
    String read(Outer forward) = forward.map(forward.name);
    class Base<T> { T pick(T value) = value; }
    class Child extends Base<String> { @Override String pick(String value) = super(value); }
    Int apply(function Int(Int) fn) = fn(42);
    Int pair(Int first, Int second) = first;
    Int edit(String word, Boolean flag) { return 1 + word.size; }
    annotation Trace<Referent> into Var<Referent> {
        @Override Referent get() = super();
        @Override void set(Referent value) { super(value); }
    }
    class Measured {
        @Trace Int count = 1;
        @Trace Int computed {
            @Override Int get() = 3;
            @Override void set(Int value) {}
        }
    }
    Int readMeasured(Measured meter) = meter.count + meter.computed;
    Int applyPair(function Int(Int, String) fn) = fn(1, "x");
    class Packet<T> { construct(T first, T second) {} }
    Packet<String> buildPacket() = new Packet<String>("a", "b");
    annotation Marked into Object {}
    class Envelope<T> { class Part { construct(T first, T second) {} } }
    void constructions(Envelope<String> outer, Packet<String> packet, String text, Int textNumber) {
        outer.new Part("a", text);
        packet.new("a", text);
        new @Marked Packet<String>("a", text);
        Packet<String> inferred = new Packet("a", text);
        new Packet("a", text);
        new String[2](text);
    }
    Object literal(String word) = [word.size];
    interface CursorReader { String read(); }
    void anonymousConstructions(String text, Int textNumber) {
        new Packet<String>("anonymous", text) { String read() = text; };
        new CursorReader("a", text) {
            construct(String first, String second) {}
            @Override String read() = text;
        };
    }
    void take(Int first, String second) {}
    void values(Int number, String text, Boolean flag, function Int(Int, String) fn) {
        Int textNumber = 1;
        take(1, text);
        fn(1, text);
        new Packet<String>("a", text);
    }
    void choose(Int value) {}
    void choose(String value) {}
    void alternatives(Int number, String text, Boolean flag) { choose(text); }
    void prefixes(Int valueNumber, String valueText, Boolean valueFlag) { choose(valueText); }
    class ArgumentValues {
        private String valueText = "text";
        static String valueConstant = "constant";
        Int valueNumber = 1;
        static void takeValue(String value) {}
        void inspectValues() { takeValue(valueText); }
        static void inspectConstants() { takeValue(valueConstant); }
    }
}
```

| # | Action | Expected result |
|---|--------|-----------------|
| X68 | Find Implementations on `forward.map` and `forward.name`. | Engine's written `map` and `get` bodies, reached through both delegation layers. No generated forwarding target. Interface-typed and cyclic delegates remain unresolved. |
| X69 | Go to Definition on `super(value)`. Try Prepare Rename there. | Base's `pick` body; the `super` keyword cannot be renamed. Configured-graph method-family rename preserves this call target without editing the keyword. |
| X70 | Request signature help inside `fn(42)` and Go to Definition on `fn`. | `Int fn(Int)` with no guessed parameter name; definition reaches the function parameter, without claiming its runtime callable target. |
| X71 | In `edit`, replace `1 + word.size` with `1 + word.`, `flag ? word. : 0`, `flag ? 0 : word.`, and `pair(word., 2)` in turn. Complete after the dot, then restore the original. | `size` is offered in the original lexical context, including when another argument follows the cursor. No stale result or fabricated value for the incomplete expression. |
| X72 | Find Implementations on `meter.count` and `meter.computed`. | `count` reaches Trace's written `get` and `set`; `computed` reaches its explicit `get` and `set`, which precede the annotation. Property queries return the combined accessor set, not a read/write-specific target. Native annotation storage has no invented source body. |
| X73 | In `applyPair`, replace the call with `fn()` and then `fn(1, )`; request signature help after `(` and after the comma. Try `fn(True, )`, then restore the original. | `Int fn(Int, String)` with the corresponding parameter highlighted, no invented names/defaults/runtime target. The incompatible Boolean argument produces no candidate. Normal diagnostics clear after restoring the complete call. |
| X74 | In `buildPacket`, replace the construction with `new Packet<String>()`, then `new Packet<String>("a", )`, then `new Packet<String>(second = "b", first = )`; request help at each missing argument, then restore. | `new Packet(String first, String second)`; active parameter is respectively first, second, first. Written arguments fit a candidate, but an unfinished call does not select a constructor. Specialized constructions are exercised separately in X83–X85. |
| X75 | In `edit`, replace `1 + word.size` with `(word.si`, `pair((word.si`, and `word[word.si` in turn, leaving the semicolon and method/module braces. Trigger completion after `si`, then restore. | `size` is offered despite missing `)`/`]`. The edit replaces only `si`; Problems continues showing the normal compiler errors until the source is repaired. No missing operand or value is invented. |
| X76 | In `edit`, replace `1 + word.size` with `pair((pair(1, `, leaving the semicolon and braces. Request signature help after the comma, then restore. | The innermost `Int pair(Int first, Int second)` candidate highlights `second` despite the missing call/group delimiters. Problems clears after restoring the original source. Semantic-token ranges never overlap, before or during recovery, including anonymous construction type names. |
| X77 | In `values`, remove `text` from each of the three calls in turn and invoke completion at the empty slot. Also try `take(first = 1, second = )` and `new Packet<String>(second = "b", first = )`. Accept `text`, then restore before the next edit. | The compiler offers compatible `text`, the bundled module properties `simpleName` and `qualifiedName`, and the empty-string literal `""`, with an insertion at the cursor. `number`, `flag` and `fn` are excluded; VS Code may also show its independent snippets. The completed source compiles and Problems clears. Ordinary methods, function values and explicitly parameterized constructors use compiler argument fitting. |
| X78 | In `alternatives`, remove `text` from `choose(text)` and complete inside `choose()`. Request signature help before accepting `number`. Restore and repeat with `text`. | Both `number` and `text` are offered, along with compatible module properties `simpleName` and `qualifiedName` and literals `0` and `""`; `flag` is excluded. Signature help retains both overload candidates until a value is inserted. Either accepted completion compiles and clears Problems. |
| X79 | In `values`, shorten `text` to `te` in each of the three calls and invoke completion at its end. Also try `take(first = 1, second = te)` and `new Packet<String>(second = "b", first = te)`. Accept `text`, restoring between edits. | Only compatible `text` is offered; same-prefix `Int textNumber` is excluded. The edit replaces exactly `te`, preserving the label, commas and closing delimiter. The completed source compiles and Problems clears. |
| X80 | In `prefixes`, shorten `choose(valueText)` to `choose(va)` and invoke completion after `va`. Request signature help, then accept `valueNumber`; restore and repeat accepting `valueText`. | Both compatible names are offered; `valueFlag` is excluded. Both overload signatures remain until acceptance. Exactly `va` is replaced, the completed call compiles and Problems clears. |
| X81 | In `ArgumentValues.inspectValues`, shorten `takeValue(valueText)` to `takeValue(va)`, then try `takeValue(value = va)`. Complete after `va`, accept `valueText`, and restore between edits. | The compatible property `valueText` and constant `valueConstant` are offered with String types; `valueNumber` is excluded. Exactly `va` is replaced, preserving the label and delimiter. Acceptance clears Problems. |
| X82 | In `ArgumentValues.inspectConstants`, shorten `takeValue(valueConstant)` to `takeValue(va)` and invoke completion. Accept `valueConstant`. | Only the compatible constant is offered; instance properties require an instance receiver. The completed call restores the original source and clears Problems. |
| X83 | In `constructions`, shorten the final `text` to `te` in `outer.new Part`, `packet.new`, and `new @Marked Packet<String>` in turn. Request completion and signature help; accept `text`, then restore. | String constructor parameters and active parameter `second`; only `text` fits the prefix, not `textNumber`. Acceptance replaces exactly `te` and clears Problems. |
| X84 | Shorten `text` in the two constructions with omitted `<String>`. Request completion and signature help, then accept `text`. | The declaration's `Packet<String>` expected type constrains completion to `text`. The standalone construction also permits `textNumber`: its provisional String signature can change as more arguments determine the omitted class type. Neither unfinished call selects an overload. |
| X85 | Replace `new String[2](text)` with `new String[2](te)`, then `new String[2](supply = te)`. Request help and accept `text`. | Parameter `supply` is active (index 1), since `[2]` supplies `size`. Only the compatible String value is offered. Acceptance clears Problems. |
| X86 | In `literal`, replace `[word.size]` with `(1, word.si`, `Tuple<Int, Int>:(1, word.si`, `[word.si`, and `["key"=word.si` in turn, leaving the semicolon. Complete `size`, then restore. | Member completion survives missing tuple/list/map closers and replaces only `si`. Accepting the member alone leaves delimiter diagnostics; restoring the complete expression clears Problems. |
| X87 | Before the module's final brace, add `Int declaredSize(String word) = word.si`, `Int declaredSize = "x".si`, or `void defaults(Int size = Int64.Ma {}` in turn. Complete at the prefix, then repair the missing `;` or `)`, and remove the added declaration. | `size`/`MaxValue` is offered in the declaration's real compiler context. The missing terminator remains a normal diagnostic until repaired. Method defaults must still be constants. Shorthand constructor defaults have backend coverage. |
| X88 | In `anonymousConstructions`, shorten `text` to `te` in `new Packet<String>("anonymous", text)`. Request signature help and completion, then accept `text`. | The inherited constructor has String parameters and active parameter `second`. Only `text` fits; acceptance clears Problems. The anonymous method still captures its enclosing `text`. |
| X89 | Shorten `text` in `new CursorReader("a", text)` to `te`. Request help/completion, accept `text`, then repeat after deleting the constructor call's `)` before `{`. Restore the fixture. | The constructor declared inside the anonymous body supplies `new CursorReader(String first, String second)`, without a generated class suffix. Completion replaces only `te`. Missing-`)` diagnostics remain until the delimiter is restored. |
| X90 | In `constructions`, replace `new String[2](text)` with `new String[te](text)`. Request completion and signature help inside the brackets, then accept `textNumber`. Repeat with `new String[te` before the semicolon, then restore `](text)` and the fixture. | Only the Int value `textNumber` fits the size prefix; the String value `text` is excluded. Help shows the fixed-size Array constructor with `Int size` active at index 0. Acceptance replaces only `te`. A missing bracket remains a diagnostic until repaired. IntelliJ verifies the full candidate set, visible size highlight and exact accepted edit; the disposable test profile disables sole-candidate auto-insertion. |
| X91 | In `Editing.x`, temporarily use `module Editing { String StringValue = "x"; void damaged(Str value) {} Int later = 1; }`. Request completion just after `Str`, then accept `String`. Repeat with `void damaged(Int first, Str second) {}`, `Str property;`, and `Str damaged() = "x";` in the same module, then restore the fixture. | Compiler type candidates include `String`, exclude the value `StringValue`, and replace only the three prefix characters. No call signature is shown in the declaration header. Each repaired source clears diagnostics. |
| X92 | In `Editing.x`, use a multiline `module Editing` with `void damaged(Int) {` on line 2, `Int hidden = 1;` on line 3, its closing brace on line 4, and `Int later = 1;` afterward. Repeat with the header `void damaged(Int value, Str)`. Repair either header to `void damaged(Int value)` and restore the fixture. | Diagnostics remain while the parameter header is incomplete. Outline includes `Editing`, `damaged` and `later`; `hidden` does not leak from the skipped body. The method folds through its actual closing brace. Repair clears diagnostics. IntelliJ verifies native diagnostics, Problems rows, Structure inclusions/exclusions and the exact fold at zero-based lines 1–3 for both variants. |
| X93 | In the same temporary `Editing.x` module, complete `ecstasy.text.Str` as a parameter type, property type and return type (return `new StringBuffer()`). Accept `StringBuffer`. Then use the X93 source below (also in the shared catalog): `Owner` extends `Base` and declares public/private/protected nested types, a typedef and a value; `Alias` imports `Owner`. Complete `Owner.Ite` and `Alias.Ite`, accepting `ItemPublic` and `ItemAlias`. Restore the fixture. | The bundled XDK qualifier resolves; only `Str` or `Ite` is replaced. Owner/alias candidates include inherited `ItemBase`, public `ItemPublic` and typedef `ItemAlias`, and exclude `ItemPrivate`, `ItemProtected`, `ItemValue` and enclosing `StringValue`. No call signature appears. Every accepted edit compiles and clears diagnostics. |
| X94 | In temporary `Editing.x`, complete `Str` in `List<Str>`, `Map<Int, List<Str>>`, `Map<Str, Int>`, `List<(Int \| Str)>`, `Object + Str` and `Object - Str` parameter headers. Also try `List<Str>` property/return types and `List<ecstasy.text.Str>`. Use the shared X94 variants. Finally remove both `>` from the nested `Map` header, accept `String`, then restore `>>`. | Only the selected leaf token changes; generic arguments, compound operators and qualifiers stay intact. Values such as `StringValue` are excluded and no call signature appears. Complete accepted headers clear Problems. Missing `>` still reports an error after acceptance; adding the closers clears it. Type suggestions establish visibility, not generic-constraint compatibility. |
| X95 | In temporary `Editing.x`, use the shared X95 replacement program. Complete the marked type in class `extends`, interface `extends`, `implements`, `delegates`, `incorporates` and mixin `into` headers. Also try `Owner.Nes`, `List<Str>` and the missing-`>` variant. Accept the selected entry, then restore the repaired declaration. | Completion replaces only the final token and offers visible types rather than values. Complete accepted headers clear Problems; accepting `String` with a missing `>` leaves an error until the closer is restored. No signature appears in a type slot. |
| X96 | In temporary `Editing.x`, use the shared X96 replacement program. Complete registered `Element` in a type prefix and empty generic slot, `String` before a later generic argument, and `Item`/`Alias` after `Owner<String>`. Put the cursor inside `String`, `StringBuffer` and `Item`, then accept the selected entry. | All eight variants preserve surrounding syntax and clear Problems after acceptance. Empty slots insert at the cursor; mid-token edits replace the whole identifier without duplicating its suffix. Parameterized aliases retain their substituted compiler type. No signature appears. |
| X97 | In temporary `Editing.x`, run the shared argument-context variants: later/named arguments, groups, qualified properties, function values, construction, operators and missing operands. Accept the specified variable or literal in each row. | Fitting rejects incompatible values, preserves surrounding syntax and exact edits, retains signature help and clears diagnostics after acceptance. Literal rows verify Value kind and sort metadata; method rows verify documentation and active parameters. The 30 shared variants include character, decimal, binary, array, map and tuple insertions; record the selected completion cases in the acceptance report. |
| X98 | Complete `Li|st<String>` and `Li|<String>`, including a nested `Map` argument. | Only the base identifier is replaced; `<String>` and nested delimiters survive. The accepted source compiles. |
| X99 | In an isolated discovered workspace, create `LiveLibrary.x` with `module LiveLibrary { static Int value() = 1; }` and `LiveConsumer.x` with `module LiveConsumer {}`. Add `package lib import LiveLibrary; Int run() = lib.value();` to the consumer without saving. Change the library result to `String`, then discard it. | Definition reaches `value`; consumer Problems updates for the incompatible unsaved dependency and clears on discard. Neither buffer is saved by the server. |
| X100 | Create a healthy module with `class Base {}` and `class Child extends Base {}`, plus an independent module. Break the neighbor with `Missing broken;`, then request Base's subtypes. | Child remains navigable, and Base's references include Child's `extends Base`: a module that depends on neither can't use Base, so the broken neighbor leaves them whole. Repairing the neighbor restores full graph queries. |
| X101 | Open `module LibrarySource { package xml import xml.xtclang.org; void accept(xml.Document document, String text) {} }`. Go to Definition on `Document` and `String`, and Type Definition on `text`. | Matching XDK source opens at the declaration token, read-only. Library symbols cannot be renamed; the VS Code formatting provider returns no edits. IntelliJ Reformat opens **Clear Read-Only Status**: cancel it, then verify the buffer/disk bytes and read-only status are unchanged. The native Rename action displays the server’s rejection. Missing/ambiguous source metadata gives no guessed target. |
| X102 | In a source graph, declare Base's `Int value` getter and Child's `@Override Int value` getter; use both properties. Rename `value` to `amount`. | Both declarations and uses change. `get`, `set` and setter parameters keep their names. Binary contracts and annotation/delegation families remain unavailable. |
| X103 | Create `MoveType.x` using `Item` and `Item.Nested`, `MoveType/Item.x` declaring `Item`, and `MoveType/Item/Nested.x` declaring `Nested`. Rename `Item` to `Renamed`, then undo. | Source edits, `Item.x` → `Renamed.x` and the companion directory move apply together. Both directions compile and preserve the nested source. Existing destination files/directories block the move. Simple discovery-managed module roots can also be renamed; standard LSP rename still refuses configured-root changes; the bundled host proposal path handles them in X118. |
| X104 | Import `ecstasy.text.StringBuffer as Buffer`; use `Buffer` in a type and construction. Rename the alias to `Builder`. | Three alias tokens change; `StringBuffer` and nested aliases remain unchanged. |
| X105 | Use unresolved `Document` in a type header; apply the import quick fix for `xml.xtclang.org`. Then try unresolved `Widget` declared in a separate discovered source module. | Only imports whose complete graph compiles are offered; applying clears diagnostics. Source imports also add the discovered dependency edge. Explicit graphs do not silently gain dependencies. |
| X106 | In Editing.x, complete `Str` inside `function Str(Int)`, `function void(Str)`, `function (Int, Str)(Int)` and `Function<<Str>, <Int>>` parameter types. Repeat with a missing function/sequence closer. | Only the written leaf token is replaced. Complete forms compile; missing delimiters remain diagnostics until repaired. No callable signature is invented for a declaration header. |
| X107 | Complete a trailing `ecstasy.text.` type, edit `te` inside `ecstasy.text.StringBuffer`, and fill empty union/intersection/difference operands. | Insert only into an empty slot or replace only the selected qualifier token; preserve the remaining suffix and compile the accepted source. |
| X108 | Complete type names in multiple-return lists, generic method/class headers, package compositions and written `Element`/`Other` formals, including `Chain<Element>` recursion. | Preserve exact ranges and restore compilation. Recursive constraints are explicitly labeled written syntax with no invented formal identity. The 17 shared variants include compound/nullable/immutable recursion and a cursor inside its own bound; record the selected completion cases in the acceptance report. |
| X109 | In the shared `X109` fixture, public parameter rename updates a closed caller and preserves another overload. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. As it renames, a notification says that modules outside the workspace that use `input` are not changed, and names this editor's **Add consumers from folders**; another, that 1 comment spells `input` and is not changed, at `Library.x:1`. |
| X110 | In the shared `X110` fixture, override parameter slots join differently named declarations and callers. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X111 | In the shared `X111` fixture, constructor parameter rename starts at a named argument. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X112 | In the shared `X112` fixture, delegation rename joins the contract and concrete receiver. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X113 | In the shared `X113` fixture, mixin method rename preserves contextual super. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X114 | In the shared `X114` fixture, mixin property rename updates declarations and access. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X115 | In the shared `X115` fixture, annotated property rename preserves its Lazy implementation. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X116 | In the shared `X116` fixture, qualified module rename preserves its domain and alias and moves its companion. Keep every other fixture file closed before Rename. | Compare all files with the shared expected contents; preserve unrelated overloads/aliases; verify moved paths, then Undo once and verify every original path and source. |
| X117 | In the shared `X117` fixture, find references on `Box` in `App.x`, then rename implicit package `tools` to `helpers`. Keep the companion file closed. | References include the use in `App.x` and declaration in `App/tools/deep/Box.x`; synthetic implicit packages are not files and must not cause an internal error. Compare every expected source/path after rename and restore every original with one Undo. |
| X118 | Repeat X116 with explicit sourceModules settings containing Library.example.org and Consumer → Library.example.org. | Rename changes the root URI, module name and dependency edge in settings; Undo and Redo restore the matching graph, source contents and resource paths together. Save All in VS Code persists the settings document with the sources. IntelliJ uses the Ecstasy Compiler project settings page (Reset/Apply) and verifies the same project graph follows native history. |
| X119 | Rename the primary constructor property input in Library.Box with Consumer closed. | Header, constructor label and property access change together; Other.input stays unchanged. Undo restores every source. |
| X120 | Rename a lambda input captured by a nested lambda. | Declaration and nested capture change; sibling lambda input stays unchanged; no notification on modules outside the workspace. Undo restores the source. |
| X121 | Rename a method input while a closed consumer stores its method value and also calls it by name. | Direct label and selected declaration change; positional function calls and Other.pick stay unchanged. Undo restores both files. |
| X122 | At Box in each shared Actions variant, apply Implement or Override, then Undo/Redo/Undo. Cover ordinary signatures, a missing implementation diagnosed at construction, a conditional multiple return with a parameterized type/default, a generic method, an existing named call through a descendant, atomic implementation of all required members, a bundled Iterator contract, a compound return and fresh literal-default repair. Finish with an already implemented contract. | Both editors discover the action, compare the complete generated source and compile it. Native history restores exact source; the construction diagnostic returns after Undo and clears after Redo. No duplicate implementation is offered. |

| X123 | Replace Navigation.x with the shared broken source, observe Problems, pull diagnostics twice with the returned result ID, repair the source, and pull using the old ID. Restore the fixture. | Both editors display and clear the compiler error. The installed connection returns full, unchanged, then empty full reports with a new result ID. |
| X124 | Configure a nonexistent nested external resource directory for Assets.x; test Reset/Apply, empty roots, create/delete/recreate data.txt, then replace the configured root with another missing directory and create it. Keep the editor focused; do not open or manually refresh the external directory. | Missing-resource diagnostics clear and return through automatic native watchers; settings preserve the selected roots. |
| X125 | Hover a generic echo call; request signature help before an existing positional/named argument; complete direct and chained `.tr()`; navigate the narrowed JsonObject variable's type. | Hover identifies echo, active parameters are 1/0, completion offers trim, and type definition opens bundled Map.x. |
| X126 | Request full tokens, insert a leading newline, request a delta and a range when negotiated, then close/reopen and request using the old ID. | Applying edits reconstructs the full result; empty ranges are empty; retired IDs return full data. Unsupported client operations are refused explicitly. |
| X127 | Select the unused-import action by its shared title (other actions may also be offered), resolve its edit when negotiated, edit the source, then try resolving the old handle. | Initial lazy actions omit edits; resolve returns versioned edits without changing the title; obsolete handles are refused. Eager-only clients retain complete actions. |
| X128 | Rename Box.x to Crate.x and an implicit tools package folder to util using the IntelliJ project-tree Rename action (Shift+F6), or the VS Code file Rename action. | Compiler-proven declaration/reference edits and the move apply together; root and member diagnostics remain clear. IntelliJ invokes the registered handler and actual Rename dialog. Raw VFS moves occur too early for LSP4IJ's before-listener to obtain proof and are not equivalent coverage. |
| X129 | Import an evaluated Gradle model with processed resources; refresh to empty roots and back; try a malformed report; enable an explicit empty-resource override and refresh again; reset to the build model. | Diagnostics follow the imported paths, malformed reports retain the last valid import, refresh preserves explicit settings, and resetting restores the model. |

| X130 | Select the two shared module containers, Move them into the destination directory, then Undo and Redo once. | Both modules, member files and embedded resources follow the move; the unchanged consumer still resolves its imports. IntelliJ uses the Community Move handler/dialog; VS Code uses Explorer Cut/Paste and native Undo/Redo once each. Its host repaint exception still fails the case even when the move assertions succeed. |

| X131 | Request code lenses, document links, inlay hints and workspace symbols; resolve deferred properties when negotiated; edit the source and retry old handles. | Stable positions/labels, preserved command arguments, complete resolved payloads and explicit stale-handle refusal. |
| X132 | Request formatting for overlapping and disjoint line ranges, then negotiated pre-save hooks with default options. | Formatting edits are sorted and deduplicated; default save hooks return no edits. Both clients retain the unchanged buffer. Incremental UTF-16/CRLF patches and opt-in save edits have backend regression coverage. |
| X133 | Use two methods with same-spelled locals. Request linked editing on one local, on a type and on a parameter; introduce a source error, then repair it. | Exactly that local declaration/use pair is linked; unrelated bindings, nonlocal symbols and invalid-source results stay unlinked. |
| X134 | Configure an unopened Library.x outside the workspace and a local consumer. Change its return type externally, restore it, delete it and recreate it. | Consumer Problems appears/clears from OS file events without opening Library or manually refreshing VFS in either host. |
| X135 | Use the server-log actions to open/hide the docked log twice, then return to the source. | The log view opens and hides without modifying source. Physical shortcut dispatch, remapped shortcuts and alternate docking are manual checks. |
| X136 | Open the language-service settings, change inlays, Reset/Cancel, then Apply; inspect effective configuration. | Live presentation changes preserve source and compiler graph ownership; report includes PID, adapter and queue names/count. IntelliJ drives the actual settings components; VS Code uses native configuration and the contributed report command. |
| X137 | Leave a buffer unsaved; select Incremental text synchronization, then Full. Then add an unsaved declaration and switch the language adapter to Tree-sitter, then back to the compiler. | Each applied transport or adapter change restarts the connection once (a new server process) and restores the current unsaved text without saving it; the unsaved declaration appears in the outline under each adapter. Transport is text synchronization, not incremental compilation. The compiler adapter is restored afterwards. |
| X138 | Change indentation to 2, format, then supply an invalid indentation value. | Valid change applies without restarting; invalid settings retain the previous formatter. Effective status identifies native save-hook availability. |
| X139 | Enable native format-on-save and save an unindented source. In IntelliJ also leave a second dirty document closed, then Save All. Then, in both editors, select server save formatting with native formatting disabled and save the unindented source again. | Open and closed IntelliJ documents are indented without formatting-error notifications or a file-cache conflict. With server save formatting, the server's willSaveWaitUntil edits indent the source before it is written. VS Code suppresses the server hook when native formatting is enabled; IntelliJ tells the server at its start whether Actions on Save reformats Ecstasy files. |
| X140 | Open the shared source with an emoji before an `Int` reference on the same line. Hover and prepare rename on the final `value`. | UTF-16 is explicit; hover resolves `Int` and rename selects exactly `value`, without shifting after the surrogate pair. |
| X141 | Switch runtime server trace between `messages` and `verbose`, then request hover. Restore the editor trace setting. | Both log the method and timing; only verbose adds correlation metadata. No source buffer or request payload appears in server trace notifications. |
| X142 | Open configured `FoldedInitializer.x`; hover and navigate from `Int copy = value`, find references, rename `value` to `number`, then Undo. | The declaration, folded initializer and method body share one semantic identity; all three rename together, compile cleanly and restore on Undo. |
| X143 | Configure `PartialSymbols.x` with 130 classes. Compare ordinary workspace symbols with a request carrying a partial-result token. | Ordered progress batches contain at most 64 symbols each; their combined names match the ordinary result exactly and the final response is empty. |
| X144 | Apply a current versioned text edit through the installed client, Undo it, then send a two-document edit with one stale version. | Current edit and native Undo succeed. A stale target refuses the whole batch and preserves both current buffers. |
| X145 | Replace ProgressWork with the shared workload and request references. Verify the progress source/activity text, cancel, then check hover; repeat and run `python3 lang/scripts/xtc-lsp restart --project <IDE-project-root> --ide intellij` (or `vscode`) while pending. | Cancellation terminates only the request; progress disappears. The CLI asks the owning editor to restart, preserves unsaved text, retires the pending reader and exits the old PID. Visible VS Code Cancel-control checks use 20,000 methods; automatic IntelliJ Cancel, the ordinary VS Code callback and restart use 5,000. A request finishing too early fails as unexercised. |
| X146 | Open RefreshConsumer with inferred `var value = lib.make()`. Change only RefreshLibrary from returning Int to String, then restore it. In IntelliJ, also keep at least 16 additional documents connected and issue a burst of lens/hint/token refreshes before the dependency changes. | Both clients receive provider refreshes and show the changed inferred-type hint. Consumer text/version stays unchanged. VS Code observes the registered provider's refresh events and result. |
| X147 | Hold an older settings report while requesting a newer one, changing settings, restarting or closing the settings page. Complete the old reply last. | Older reports cannot overwrite current or disposed UI state. VS Code delays a real server reply; IntelliJ drives the real settings component with controlled asynchronous report data and an EDT completion barrier. Restart retires the old PID and preserves source. |
| X148 | Open the shared Extract.x fixture, select exactly `42` in the return statement, and choose Extract literal to local variable. Undo, Redo, then Undo. Repeat with a string/character literal; try selecting a call or only part of a literal. | The action inserts `val extractedValue = 42;` immediately before the return, which uses that local. Existing identifiers force a fresh suffix. Exact text, indentation and diagnostics survive Undo/Redo. Unsupported selections offer no extraction. Selected X148 acceptance passes in both editors. |
| X149 | Open the shared Naming.x variants. Complete `str` in the middle of `strange` to `string`; repeat in a parameter, then complete `st` with another `string` already present. Undo each acceptance. | The whole declaration token is replaced. The collision variant proposes `string1`. No reference or rename is claimed. |
| X150 | Open the shared Templates.x variants. Complete `cl` with `class declaration`, then `if`, `for`, `do` and `try` with their block templates, and `interface` with its declaration template. Inspect the selected name/condition, press Tab to reach the body, and Undo. Also try `mo` in an empty file and completion inside a string, comment, member access and argument. | Templates appear only in the corresponding file/member/statement context. Placeholder navigation leaves exact indentation and source unchanged; Undo restores the prefix. IntelliJ may first restore the placeholder selection without changing text, then undo the insertion. Comments, strings and value/type positions receive no syntax templates. Clients without snippet support receive plain text without placeholder syntax. Both editor cases pass; syntax exclusions and minimal-client behavior have backend/protocol coverage. IntelliJ uses the documented LSP4IJ snippet-indentation constraint. |
| X151 | Open the shared MissingNames.x variants. Invoke completion after the space following the property or parameter type, before the initializer or closing parenthesis. Accept `string1`, `string`, `list`, `stringArray`, `fn` and `value` across named, nullable, array, function and compound types, then Undo each insertion. Also try an empty name at EOF, an already written name, a comment and a bare local expression. | Completion inserts only the suggested name at the empty cursor range, preserving the written type, whitespace and remaining source. Collision checks include existing document identifiers. Accepted variants compile; one Undo restores the incomplete source. Existing names, comments and ambiguous expressions acquire no empty declaration-name slot. |

| X152 | Open the shared SemanticValues.x variants. Complete `thi` to `this.Owner`, then `this.Ow` to `this.Owner` inside a nested class call. Complete an empty indexed callback argument with `0`. Undo each acceptance. | Only an enclosing instance that fits the actual call is offered. Qualified insertion replaces only the selected member. Indexed functions retain their function parameter type. Every accepted document compiles and Undo restores the exact incomplete source. Static-boundary and incompatible-type refusals have backend coverage. |

#### The Gradle model

For a project that uses the Ecstasy Gradle plugin, run `./gradlew exportXtcLspModel` in that project's
root to export `.gradle/xtc/lsp-model.json`. Run `./gradlew prepareXtcLspModel` to process resources
and export the model together. These tasks do not compile application modules; declared source
generators may run to establish source membership. In IntelliJ, open **Languages & Frameworks >
Ecstasy Compiler**; in VS Code, invoke **Ecstasy: Configure Compiler Paths**. Inspect the model origin,
main/test owner, source roots, processed resource roots and missing outputs. Use the refresh,
prepare, build-file and reset controls (IntelliJ: **Refresh Gradle Model**, **Prepare Generated
Resources**, **Open Build File**; VS Code: **Refresh Gradle model**, **Prepare generated
resources**, **Open build file**). An explicit source/resource override must survive refresh.
Missing or malformed reports must not crash the server. X129 covers the model and settings
lifecycle; X260–X262 run the Gradle wrapper from these controls.

**Build import cancellation and ownership (UI5/UI6):** both controls keep the previous
accepted model while Gradle runs. Use a project whose generated-input task is long enough to
cancel; generated files themselves are not rolled back by canceling an import.

1. Import a valid model and note the effective resource roots and current diagnostics.
2. Start **Prepare generated resources** (IntelliJ: **Prepare Generated Resources**). VS Code
   shows a cancellable Ecstasy notification and the owned task terminal; IntelliJ shows a
   cancellable background task with the project path. Invoke Refresh again while it runs: the
   second request must refuse without starting another task for that folder/project. Other
   workspace folders retain independent ownership.
3. Cancel through the native progress control. The operation must finish as canceled, retain
   the previous compiler inputs, and remain available for retry. Cancellation is not a compiler
   diagnostic or an error notification. Inspect **Show Effective Compiler Paths** in VS Code or reopen the
   IntelliJ Compiler page for the last import result/time.
4. Exercise a task that writes a valid new model and then fails. Watcher/configuration callbacks
   must not publish that model during the task or after its failure. A successful explicit retry
   may accept it. Existing explicit source/resource overrides must still be preserved.
5. Remove the owning VS Code folder or close the IntelliJ project during preparation. Its owned
   progress is canceled; an old callback must not replace another operation's model. Also try
   a missing wrapper and malformed/missing output, then repair and retry.

Closing the project or folder during an import (step 5), and a real project's generated-input
task, are checked only by hand.

X122 checks eleven library member-generation variants, comparing the complete source through
Undo, Redo and Undo.
Member generation uses `refactor.rewrite` so the class intention remains available without a
diagnostic at the class name. Library contracts stay read-only while implementations are inserted
in user sources. Unvalidated computed defaults and unsupported type/constant spellings still refuse
an action. The final variant checks that `read` is not offered again; other inherited overrides may
legitimately remain available.

For X93's nested-type and alias variants, temporarily replace `Editing.x` with this source.
Complete immediately after `Owner.Ite`, accept `ItemPublic`, then replace that type with
`Alias.Ite` and accept `ItemAlias`. Restore the original fixture afterward.

```text
module Editing {
    import Owner as Alias;
    class Base { class ItemBase {} }
    class Owner extends Base {
        class ItemPublic {}
        private class ItemPrivate {}
        protected class ItemProtected {}
        static Int ItemValue = 1;
        typedef String as ItemAlias;
    }
    String StringValue = "x";
    void damaged(Owner.Ite value) {}
    Int later = 1;
}
```

Argument-value suggestions cover visible readable locals/parameters and implicit properties/constants
in empty final positional slots, pending named values and direct final bare-name prefixes. They use
compiler inference, conversions and receiver-specific types. Locals retain flow narrowing; ordinary
property reads do not gain that narrowing. Lexically visible enclosing/imported property names
are checked by ordinary read validation and argument fitting; arbitrary enclosing-instance enumeration and literal synthesis remain unsupported.

**X105's completion variants:** replace the fixture with
`module AutoImports { Document value; }`, place the caret after `Doc`, and accept Document.
The whole identifier must be replaced once and
`import xml.Document;` inserted atomically; Problems clears. Repeat with Widget from ImportLibrary.

**Implementation navigation in the JIT tests:** in
`manualTests/src/main/x/jit/jit_tests/basic/mixinTests.x`, use Go to Implementation on
`t5.Root.self`; verify the written `Base.self` body and no generated redirect location. In
`delegationTests.x`, `ReportableAsString.showText` reaches `ReportableString.showText`; the
interface-valued delegate field does not invent another executable source body.

**Rename in the JIT tests:** rename `t5.Root.self` to `copySelf`
in mixinTests; Root, Base, Mix and the test5 call change together, while t6 stays unchanged. Undo restores exact
text. In condMixinTests rename the first `MixS.size` to `width`; only its corresponding test1 call
changes, not the independent t2 composition. A rename colliding with another default method must
be refused. Go to Definition on Element in a conditional-incorporation clause reaches the
corresponding mixin formal.

**Lambdas and inferred names (X150–X152):** X150 includes a function argument lambda. Accept
`(arg1) -> TODO()`, verify that TODO() is selected, Tab reaches the end of the expression and Undo
restores the empty argument. This is a scaffold; replace TODO() before executing the program.
X151 adds unnamed val/var locals with string, integer and constructor initializers; accept the
syntax-derived name, verify the following source and Undo. X152 adds ordinary return expressions
with `thi` and `this.Ow`; verify the real enclosing instance, exact replacement and Undo.

### Dispatch, highlighting, links and cross-module refactorings (X153–X172)

| ID | Manual actions | Expected result |
| --- | --- | --- |
| X153 | Open each shared Dispatch.x variant. Use Go to Implementation on `box.value`, then `text.size()`, then the interface-valued delegate call. | The covariant property reaches its written getter; the conditional mixin reaches its written method. A runtime-only delegate has no guessed target. |
| X154 | Open shared Access.x. Inspect `Mode`, `Quiet`, imported `List`, static `run`, and usages of destructured `left`/`right`, incremented `box.value` and `values[index]`. | Types are classified as enum, enumMember and interface; `run` is a function. Destructured variables and the incremented property are writes. Receiver/index expressions remain reads. |

| Case | Manual action | Expected result |
| --- | --- | --- |
| X155 | Open shared Conditional.x. Rename the conditional Textual.size method to width, then Undo once. | The declaration and Box<String> call change together. String.size and Box<Int>.value stay unchanged. The source remains free of diagnostics, and Undo restores the exact original source. |

| X156 | Select the complete `input + step()` return expression in shared Extract.x and apply “Extract expression to local variable”. | An explicitly typed local is inserted immediately before the return. The selected expression appears once, the return reads the new local, and diagnostics remain clear. Undo/Redo/Undo restore the exact expected sources. |

| X157 | Place the cursor on `value` in the shared Extract.x local and apply “Inline returned local variable”. | The initializer replaces the sole adjacent return read, its declaration disappears, diagnostics stay clear and Undo/Redo/Undo restore exact source. |

| X158 | Open the shared ImportLinks.x with LinkLibrary.x. Inspect module/type import links and linked editing at `Crate`. Find References on `Box` in the import. | Link ranges name `LinkLibrary` and `Crate`, both target the actual library source, and the alias links only its three written occurrences. The references are the import's `Box` and `Crate`, the two uses of `Crate`, and the declaration in LinkLibrary.x. Check the modifier-click appearance by hand. |
| X159 | Open the scenario's Library.x, leaving Consumer.x closed. Rename the conditional `Textual.measure` method to `width`, inspect both files, then Undo once. | The mixin declaration and closed `Box<String>` consumer call change together even though `Box<T>` has no written method contract. `String.size` and `Box<Int>.value` stay unchanged. Undo restores both files exactly. |
| X160 | Open the scenario's Library.x, leaving Consumer.x closed. Rename `Api.value` to `content`, inspect the Engine/Forward/Outer consumer, then Undo once. | The interface property, concrete implementation, internal read and delegated read change together across two generic delegation layers. Method names and delegate receiver properties stay unchanged. Undo restores both files exactly. |
| X161 | Move `App/tools/Box.x` to `App/util/Box.x` using native Move in IntelliJ or a VS Code workspace file move. Keep Consumer.x closed. Inspect the import alias, constructor/static calls, old-package Helper references, companion Part.x and data.txt. Undo once, then Redo once. | One transaction rewrites qualified references, preserves Crate and all selected declarations/calls, and moves the companion tree. Undo restores all text and paths; Redo reapplies them. A notification says that modules outside the workspace that use `Box` are not changed by this move, and names this editor's **Add consumers from folders**. |
| X162 | Configure App at `old/App.x` with resource roots `old/assets`, then `fallback`; keep Consumer closed and its resources disabled (`[]`). Move `old` into `target` through native Move. Inspect compiler settings, reopen both modules, Undo once and Redo once. Then add an unresolved name in App.x without saving and repair it. | Source and resource paths move together; resource precedence, dependency names and `[]` are retained. One Undo/Redo restores/reapplies files and settings, with clean diagnostics. Subsequent typing produces and clears diagnostics at the current path without duplicate document connections. |
| X163 | Configure App at `old/App.x` without resource overrides and keep Consumer closed. Move just `App.x` into `target`. Inspect its companion directory, `old/data.txt` and compiler settings, then Undo/Redo. Add and repair an unresolved name without saving. | The companion follows the source. Default resources left behind become an explicit `old` root; the resource bytes remain available. Undo restores the absent override; Redo restores the pinned root. Continued editing reaches the moved source and diagnostics clear after repair. |

**Dependency-index replacement:** with an unopened consumer, navigate a member from a host-indexed
binary. Replace its source index with another source location, remove the index while retaining
the binary, then configure editable source for that module. Navigation must follow the replacement,
be absent without an index, and prefer the configured source. Previously prepared hierarchy
handles must expire at each change.

In VS Code, also make an unsaved edit after X162's and X163's Redo and check that the server
sees it. VS Code's playbook moves the files through a workspace edit, not Explorer's Cut and
Paste, and a refused participation reply can't veto a move that the editor makes itself.

| Case | Manual action | Expected result |
| --- | --- | --- |
| X164 | Open the shared First.x and leave Second.x/Consumer.x closed. Rename `First.Box.read` to `fetch`; inspect both declarations and the union receiver call, then Undo once. | Both otherwise independent written methods and the closed consumer change together. Diagnostics remain clear; Undo restores all three files exactly. |
| X165 | Open the shared Library.x with Api and leave Consumer.x closed. Rename `Api.read` to `fetch`; inspect First/Second's mutual delegation and the call, then Undo once. | The interface declaration and delegated call change together, with receiver properties unchanged and clear diagnostics. Undo restores both files. Go to Implementation must not invent a terminal body for the cycle. |

| Case | Manual action | Expected result |
| --- | --- | --- |
| X166 | Open the shared Library.x, keep Consumer.x closed and rename `First<T>.read` to `fetch`. Inspect both generic declarations and the `First<Int> \| Second<Int>` consumer, then Undo. | Both written methods and the call change; concrete type arguments remain unchanged, diagnostics clear and one Undo restores both files exactly. |
| X167 | Open shared Library.x and rename `First.read` to `fetch`, keeping the annotated Consumer.x closed. Inspect its `@lib.Mark("one")` and `@lib.Mark("two")` receiver types, then Undo. | Both methods and the union call change; annotation identities/arguments stay unchanged. Diagnostics clear and Undo restores both files. |
| X168 | Open shared Library.x and rename `Api.read` to `fetch`, keeping Consumer.x closed. Inspect First/Second and the call through Outer/Forward, then Undo. | The interface, both implementations and delegated call change together. Delegate receiver names/types remain unchanged, diagnostics clear and Undo restores both files. |

By hand, also switch to another application while Rename's dialog opens, return to it and
submit once; check the exact edits, then Undo once.

| Case | Manual action | Expected result |
| --- | --- | --- |
| X169 | Move `App/tools/Box.x` into `App/util`, setting **New name** to `Parcel.x` in IntelliJ. In VS Code apply the equivalent file move. Keep Consumer closed; inspect all files, Undo once and Redo once. | Declaration, constructors and qualified uses become Parcel; the explicit Crate alias stays unchanged. Companion sources/resources follow the renamed type. Old-package Helper references retain their target. All changes undo/redo together; closed files have the expected contents on disk after each operation, and diagnostics remain clean. |
| X170 | Move `old/App.x` into `target` with **New name** `Renamed.x`. Keep Consumer closed, inspect compiler settings, then Undo/Redo. Add and repair an unsaved error in the moved module. | The module declaration/import and dependency names change together with source paths. Companion files move; default resources left under old stay available through an explicit resource root. Consumer resources remain disabled. Undo/Redo restores exact settings and paths; later diagnostics follow the current file. |
| X171 | Select First.x and Second.x from their separate packages and move both to `App/util` in one action. Keep Consumer closed, then Undo/Redo. | Mutual class references and the closed consumer use the final util namespace. One Undo/Redo restores/reapplies both moves and all text. |
| X172 | Request the shared two-file proposal, with one destination colliding with an inline Taken declaration. Inspect files and compiler settings afterward. | The installed compiler connection returns no proposal; neither file nor graph changes. It does not claim that VS Code can veto an arbitrary Explorer move. |

IntelliJ's native Move dialog permits a new basename for a single selected file. Batch moves retain each selected
basename; the compiler proposal API additionally supports individually renamed batch entries.

A fresh reverse refactoring is distinct from Undo: a move bringing previously uncaptured files into
a pinned resource root is conservatively refused. Undo restores the stored, proven transaction and
its original resource configuration. Before applying refactorings, save any pre-existing unsaved
closed IntelliJ document; the host refuses buffers that were not available to the compiler proof.

### Empty move destinations and qualified-name trivia

The setup creates the listed empty directories, without a Marker.x source.

| Case | Manual action | Required result |
| --- | --- | --- |
| X173 | Create empty `App/util/nested`; move Box.x there as Parcel.x, keeping Consumer closed. Undo and Redo. | Aliases, all comments/whitespace, qualified calls, companions and resources survive; closed sources have exact expected contents. |
| X174 | Move Box.x from tools to the module companion root. Undo and Redo. | Removed prefixes leave both block and line comments, CRLF and Unicode intact; nested Part and constructors still resolve. |
| X175 | Request the shared batch into empty util with an inline Taken collision. | No proposal, edits, file changes or settings changes. This is a protocol refusal; it cannot veto arbitrary VS Code Explorer moves. |
| X176 | Move First.x and Second.x together into empty util. Undo and Redo. | Mutual references and the closed consumer update as one transaction; diagnostics remain clean. |

### Local initializer and unused-local actions

Use the exact source in `lang/test-fixtures/compiler-playbook/scenarios.json` for each row.

| Case | Manual action | Required result |
| --- | --- | --- |
| X177 | Select the complete `input /* keep */ + step()` initializer and invoke **Extract expression to local variable**. Undo, Redo, Undo. | A preceding explicitly typed local holds the original expression and comment; the original initializer uses it. Text and diagnostics match the fixture at every step. |
| X178 | Invoke **Inline local variable into initializer** on `value`. Undo, Redo, Undo. | The lambda moves into the adjacent initializer with its original expected function type and capture. No duplicate evaluation. |
| X179 | Invoke **Remove unused local variable** on `unused`. Undo, Redo, Undo. | The constant initializer disappears, both surrounding comments remain, and exact original/changed text and clean diagnostics follow history. |
| X180 | Inspect code actions at `unused` where its initializer calls `step()`. | Removal is absent; the unused initializer may still have effects. The installed-connection refusal leaves source untouched. |

Inferred locals, changed expected types, partial/deferred expressions, intervening statements,
Ref/Var annotations and runtime initializers are refused; the server's tests check those refusals.

### Private helper extraction

| Case | Manual action | Required result |
| --- | --- | --- |
| X181 | Select the complete returned expression; apply **Extract expression to private method**, then Undo/Redo/Undo. | One private helper receives the stable input; comments and overload bindings survive, with exact edits and clean diagnostics. |
| X182 | Extract the complete typed initializer. | Explicit helper parameters receive the stable local and method parameter in the expected order; the result type stays `Int`. |
| X183 | Extract inside `Box<Element>`. | The helper stays inside that generic owner; its `Element` signature and implicit instance call still resolve. |
| X184 | Select the returned expression after `input++`, apply Extract expression to private method, then Undo/Redo/Undo. | `return extractedMethod(input);` and `private Int extractedMethod(Int input)` returning `input + 1`: the helper receives `input`'s current value. Undo restores the source exactly. |

Backend controls additionally cover contextual `Int8`, short circuiting, static methods, fresh
names, CRLF/Unicode, reference-backed storage, method formals, lambdas, conditional returns and
broken neighbors. Swapped helper arguments and changed moved-call targets must fail proof even
when both programs compile. Multi-statement extraction and mutable or by-reference captures are
not offered.

### Missing-method quick fixes (X185–X188)

Use compiler mode. The call must initially report an error. Place the caret on `missing` and
open Quick Fix / intentions (Alt+Enter in IntelliJ; Quick Fix in VS Code). Generated methods are
private and contain `TODO()`; inspect and implement the body before running the program.

| Case | Action | Required result |
| --- | --- | --- |
| X185 | Apply **Create private method 'missing'** on a zero-argument statement call. | A `private void missing()` stub is inserted in the same module; the diagnostic clears. |
| X186 | Apply the action on `return missing(value, label)` with declared `Int` and `String` parameters. | Generated signature is `private Int64 missing(Int64 arg1, String arg2)` (the resolved `Int` alias); existing source remains intact. |
| X187 | Apply the action inside a static method with string, character and explicitly typed numeric literals. | The helper is static with compiler-selected `String`, `Char` and `Int8` parameters and the declared return type. |
| X188 | Inspect actions on `missing(1)`. | No method creation action: an untyped numeric literal does not establish a runtime parameter type. Error/source stay unchanged. |

For X185–X187, compare the exact shared expected source, check cleared diagnostics, then
Undo/Redo/Undo. Undo must restore both the source and the error; Redo must clear the error again.
Cross-module and computed receivers, computed and named arguments, generic methods, conditional
returns and nested expression result contexts are refused here; X189–X215 below cover local
arguments, typed initializers, other receivers and owners, and other modules.
No diagnostic text or numeric error code is used to invent a signature.

Run **X181, then X185**: an unchanged error after a source-graph refresh must still offer a
working quick fix.

### Local arguments and typed initializer quick fixes (X189–X192)

Use the exact fixtures in the shared catalog. Place a caret on `missing`, invoke Quick Fix
(IntelliJ Option/Alt+Enter; VS Code Quick Fix), and select **Create private method 'missing'**.

| Case | Action | Required result |
| --- | --- | --- |
| X189 | Create a method called with the preceding `Int other` local. | `private Int64 missing(Int64 arg1)`; the argument continues to refer to that local. |
| X190 | Create a static method called with an inferred `var other` and a string, assigned to `String result`. | `private static String missing(Int64 arg1, String arg2)`; the result follows the initializer declaration, not a guessed type. |
| X191 | Create a method assigned to `List<Int> result`. | `private List<Int64> missing(List<Int64> arg1)` using resolved compiler spelling. |
| X192 | Inspect `var result = missing(value)`. | No creation action: there is no established result type. The source/error remain unchanged. |

For X189–X191, compare the complete expected source, require diagnostics to clear, Undo to restore
the error/source, Redo to clear them and Undo once more. X192 is refused.

### Qualified missing-method quick fixes (X193–X196)

Use the exact shared sources in compiler mode. Place the caret on the leaf `missing` token, then
invoke Quick Fix (IntelliJ Option/Alt+Enter; VS Code Quick Fix).

| Case | Action | Required result |
| --- | --- | --- |
| X193 | Apply **Create private method 'missing'** on `this.missing(value)`. | `private Int64 missing(Int64 arg1)` is inserted in the enclosing module; the error clears and the receiver stays `this`. |
| X194 | Apply the action on `other.missing(value)`, where `var other = peer` in a static `Box` method. | An **instance** `private Int64 missing(Int64 arg1)` is inserted in `Box`; no `static` modifier and no changed receiver or result declaration. |
| X195 | Inspect a call on an `Other` receiver from `Box`. | No **private** creation action in the caller. X201 separately verifies the public destination action; inspecting actions leaves source/error unchanged. |
| X196 | Inspect `this:public.missing(value)`. | No private-method creation action; source and error remain unchanged. |

For X193/X194, compare the complete expected shared text and cleared diagnostics, then Undo to
restore source/error, Redo to clear them and Undo again. The server also rejects a repair that
still compiles after changing
`peer` to `this`, and verifies that selecting only the receiver does not offer member creation.

### Class-qualified missing-method quick fixes (X197–X200)

Use the exact shared sources in compiler mode, with the caret on the leaf `missing` token.
Open Quick Fix / intentions and select **Create private method 'missing'** where offered.

| Case | Action | Required result |
| --- | --- | --- |
| X197 | Repair `Box.missing(value)` from an instance method of `Box`. | Insert `private static Int64 missing(Int64 arg1)` in `Box`; the original qualifier stays unchanged. |
| X198 | Repair `Extract.Box.missing(other)` in a `List<Int>` initializer, with a validated `val other`. | Insert `private static List<Int64> missing(List<Int64> arg1)` in `Box`; the qualifier, local and declared result context are preserved. |
| X199 | Inspect `type.missing(value)` on a runtime `Type<Box>` parameter. | No method-creation action; source and error stay unchanged. |
| X200 | Repair `Box.missing(value)` with a parameter declared as `Extract.Box Box`. | Insert an **instance** `private Int64 missing(Int64 arg1)` even though the caller is static: the receiver resolves to a parameter, not a class. |

For X197/X198/X200, compare the complete expected source, require diagnostics to clear, Undo to
restore source/error, Redo to clear them and Undo again. X199 is refused. The server also checks
static callers, multiple compatible sites,
other class owners, existing static overloads, explicit generic/singleton qualifiers and runtime
`Class` values. An otherwise compiling repair redirected to another class must fail target proof.
The parameter type in X200 is qualified deliberately: `Box Box` shadows its own type annotation
and reports a separate dynamic-type diagnostic before the missing call can be analyzed.

### Cross-owner missing-method quick fixes (X201–X204)

Use the exact shared sources in compiler mode. Open only the caller initially, put the caret on
`missing` and inspect Quick Fix / intentions. The public action explicitly names the destination;
its stub contains `TODO()` and is not an implemented method body.

| Case | Manual action | Required result |
| --- | --- | --- |
| X201 | Apply **Create public method 'missing' in 'Other'** on an instance parameter receiver. | Insert `public Int64 missing(Int64 arg1)` in the inline `Other` class; preserve the caller and clear its diagnostic. |
| X202 | Keep `Extract/Other.x` closed; repair `Other.missing(value)` from `Extract.x`. | Only the companion changes, adding `public static String missing(String arg1)`; the caller source stays unchanged and its diagnostic clears. Open the destination and Undo/Redo/Undo; verify exact text and caller diagnostics after each action. |
| X203 | Inspect the missing call returning `Object` when the destination declares its own nested `Object`. | No public creation action: the destination would change the requested type identity. Both files and the caller error remain unchanged. |
| X204 | Inspect a missing call on an interface receiver. | No public creation action; no interface mutation and no caller change. |

For X201, also compare complete shared expected text and run Undo/Redo/Undo, checking restoration
and clearing of diagnostics. X195 still refuses the private action; the public one may be offered
there. The server's tests also cover read-only and binary destinations, another configured module,
generic and const classes, existing overloads, broken neighbors, supported signature type shapes,
and destination document versions (null when closed, its own version when open).

### Cross-owner local types and initializer contexts (X205–X208)

Use the shared source for each case in compiler mode. The public action states both visibility
and destination; `TODO()` still needs an implementation. These cases reuse the same native
quick-fix and Undo/Redo steps as X201/X202.

| Case | Manual action | Required result |
| --- | --- | --- |
| X205 | Apply the public method fix to `peer.missing(local)` after `val local = value`. | The inline destination gains `public Int64 missing(Int64 arg1)`; the argument keeps its original local declaration binding. Inspect exact text and diagnostics across Undo/Redo/Undo. |
| X206 | Keep `Extract/Other.x` closed; repair the `Other.missing(local)` initializer of `List<Int> result`. | Only the companion gains `public static List<Int64> missing(List<Int64> arg1)`. The caller is unchanged. Open the companion and check exact text, caller diagnostics and Undo/Redo/Undo. |
| X207 | Inspect an explicitly typed `Object result` when the destination declares its own nested `Object`. | No public action; even an assignable narrower result may not change the requested type identity. Both sources remain unchanged. |
| X208 | Inspect `var result = Other.missing(value)`. | No public action: the missing call supplies no compiler-established result type. Source and diagnostic remain unchanged. |

Backend controls additionally cover typed/var/val locals, separately assigned locals, instance and
class qualifiers, zero/mixed arguments, source and compound types, invalid/out-of-scope locals,
and compilable signature substitutions or argument rebinding that the proof must reject.

### Cross-module missing-method destinations (X209–X212)

Use compiler mode and the complete shared fixture set for each case. Keep the destination closed
until applying the Quick Fix on `missing`. Successful actions must edit only the named destination;
the caller text stays unchanged. Inspect exact generated text and caller diagnostics through
Undo/Redo/Undo. These repairs use existing source ownership and imports; they never add graph edges.

| Case | Manual action | Required result |
| --- | --- | --- |
| X209 | Repair `peer.missing(value)` in `Extract.x`, with `Library.x` closed. | The dependency's `Other` gains `public Int64 missing(Int64 arg1)`. The caller diagnostic clears and returns on Undo. |
| X210 | Repair `lib.Other.missing(local)` in a typed `lib.Value` initializer; keep `Library/Other.x` closed. | Only the companion gains `public static Value missing(Value arg1)`. Types use the destination module's names. |
| X211 | Inspect a call passing and returning the caller module's `Value`. | No public-method action: it would require a reverse dependency. Both sources and the caller error stay unchanged. |
| X212 | Repair the local argument and initializer using caller alias `shared` and destination alias `types`. | The generated declaration uses `public types.Value missing(types.Value arg1)` in `Library.x`; no import, graph or caller edits. |

Backend controls cover explicit dependency graphs, unrelated roots, binary artifacts with and without
source indexes, read-only destinations, unsupported owners, existing members, closed broken consumers,
missing destination imports, exact signature identity and destination-specific document versions.

### Missing-method destination imports (X213–X215)

Load every shared fixture and use the explicit `sourceModules` graph recorded for each case.
The source import alone does not establish the destination's dependency permission. Keep the
destination closed until applying Quick Fix on `missing`. Compare complete generated text,
verify that the caller remains unchanged, then Undo/Redo/Undo and check caller diagnostics.
The import and method must behave as one atomic edit; compiler graph settings remain unchanged.

| Case | Manual action | Required result |
| --- | --- | --- |
| X213 | Repair the call using `shared.Value`; Library has a configured Types dependency but no import. | Library gains `package types import Types;` and a public `types.Value` method together. One Undo removes both. |
| X214 | Repair the static call with a local argument and typed initializer; destination is the closed `Library/Other.x`. | `Library.x` gains `package types2 import Types;`; the companion gains the public static method. Existing `types` and `types1` names, comments and caller text are preserved. Undo/Redo affects both additions together. |
| X215 | Inspect the same call with Types configured only as a caller dependency. | No public-method action. No file or graph setting changes; the diagnostic remains. |

Backend controls include repeated/compound types, multiple imports with colliding module-name stems,
existing alias reuse, unused dependency exclusion, CRLF preservation, open/closed document versions,
and rejection of compilable signature substitutions after import insertions shift the method.

### Ownership and relocation checks

Use the shared fixtures for exact source, destination and graph settings.

| Case | Manual action | Required result |
| --- | --- | --- |
| X216 | Move App/tools/Box.x into Other; Undo and Redo. | Imports, closed consumers, module dependencies and companion resources change atomically and return with history. |
| X217 | Request the cross-module proposal where Box still depends on App. | The new cycle refuses the proposal; sources and settings stay unchanged. This is a protocol refusal check, not an Explorer veto. |
| X218 | Select tools and tools/Box.x together; move to util; Undo and Redo. | The child and its companion leave first. Remaining parent contents relocate once. References and resources follow native history. |
| X219 | Move old into assets; Undo and Redo. | Previously uncaptured resources are retained, fallback contents stay identical and the root graph follows history. |
| X220 | Rename Library.First.read to fetch with Consumer closed, then Undo. | Both union branches and the consumer change together; typed numeric annotation arguments retain their values. |

X218's VS Code transaction must submit the independently moved child before its parent. The
server accepts either request order, but the VS Code participant cannot reorder the host's own
file operations. Parent-first application can partially fail; child-first application succeeds but native Undo
also fails because VS Code retains the inverse move order, so X218 fails in VS Code and passes in
IntelliJ; see [client compatibility limits](#client-compatibility-limits).

### Generic repairs and broader refactorings (X221–X242)

Successful cases check exact edits, clear diagnostics and Undo/Redo/Undo;
missing declarations additionally restore their diagnostics on Undo. Refusal cases check that no
matching action exists and the source remains unchanged.

| Case | Action | Required result |
| --- | --- | --- |
| X221 | Create a missing method using the exact generic owner formal. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X222 | Create a constrained generic missing method. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X223 | Create a conditional missing method preserving result arity. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X224 | Create a public method on a compiler validated call receiver. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X225 | Create named parameters from computed argument types. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X226 | Create a missing zero argument class. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X227 | Create a read only instance property with the required result type. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X228 | Refuse inventing an initializer for a missing static constant. | Refuse without editing; retain the original diagnostics. |
| X229 | Extract a nested expression using its compiler selected type. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X230 | Extract contiguous statements preserving order with native history. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X231 | Extract statements that change an input: select `emit(input); input++; emit(input + 1);`, apply, then Undo/Redo/Undo. | `input = extractedMethod(input);` and `private Int extractedMethod(Int input)` ending in `return input;`. Undo restores the source exactly. |
| X232 | Inline a constant local across an intervening statement. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X233 | Inline one private call while retaining the method declaration. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X234 | Inline a private constant read while retaining its declaration. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X235 | Refuse method inline when a caller parameter would capture a member. | Refuse without editing; retain the original diagnostics. |
| X236 | Safely delete an unused private method with parameter and call bindings. | Apply the shared expected source; compile cleanly; no notification on modules outside the workspace; Undo/Redo/Undo restores exact text. |
| X237 | Refuse deleting a module's public method, which can be a run's entry point. | Refuse without editing; retain the original diagnostics. |
| X238 | Safely delete an unused private compiler constant. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X239 | Extract an imported module type using its real source alias. | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X240 | Refuse inline requiring argument substitution. | Refuse without editing; retain the original diagnostics. |
| X241 | Refuse repeating a static runtime initializer during inline. | No action; no source or initialization changes. |
| X242 | Refuse deleting a static runtime initializer. | No action; no source or initialization changes. |

X230 selects multiple lines. X239 selects the initializer
rather than its same-named parameter and imports a type from a configured Library source module.
The backend repeats that import/type-spelling check with a compiled binary dependency too.

Boundaries: runtime Class/Type values without a concrete source owner, invented generic inverse
substitutions, static-property initializers, mutable capture/control-flow extraction, argument
substitution for method inline, instance-property getters and public API deletion are not inferred.
Private member inline keeps the declaration; safe delete is a separate action.

### Structural and editing checks

The formatting fixtures keep their final newline; inserting one is a separate editor setting.
The defaults are four and eight spaces and a 120-column margin. Change IntelliJ's Ecstasy Code
Style or VS Code's `xtc.formatting.*` to check other indentation and widths; VS Code's tab width
is `editor.tabSize`.

| Case | Action | Required result |
| --- | --- | --- |
| X243 | Open the wildcard import link on `lib.tools`. | The resolved container opens in Library; no child or filesystem path is guessed. |
| X244 | Inspect the unsupported conditional import source. | Ordinary parser diagnostics are shown and no semantic import link is guessed. |
| X245 | Request linked ranges for each lambda parameter and its nested capture. | Only that lambda's declaration and uses are included; the sibling parameter stays separate. |
| X246 | Request linked editing for private/public method and primary constructor parameters. | No linked ranges: named callers and property contracts require graph Rename. |
| X247 | Request linked ranges for `import types.Box as Box` in each method. | Include the explicit alias and its uses, excluding the imported target and other lexical scopes. |
| X248 | Inspect outline, folds and selection in the shared damaged header/call/list/tuple variants, then repair. | Alias/current/later remain in the outline; method folds stay within source; selection strictly expands without duplicate spans; repair removes stale structure. |
| X249 | Format a declaration with its `implements` clauses on lines of their own, expressions continued after an operator and before one, a switch statement and a switch expression, and standalone block comments, repeat, then Undo/Redo/Undo. | Shared indentation is exact and stable: the clauses and the continued lines get the continuation indent; the switch statement's `case` and `default` align with its `switch` and its closing brace, with their statements one level in; the switch expression's labels are one level inside it. Literal contents and relative comment layout remain intact. |
| X250 | Format the shared long concatenation, repeat, then Undo/Redo/Undo. | Wrap at token boundaries at the configured 120-column margin; preserve every literal and native history. |

### Graph index (X251)

| Case | Actions | Expected result |
| --- | --- | --- |
| X251 | Configure the shared 16 independent roots and Consumer; open Node0 and find references to Box while Consumer stays closed. Repeat workspace-symbol search; add the shared field without saving. Break and repair an independent root, then remove and restore it in the configured graph. | References include the closed consumer. The new field appears immediately. A broken independent root, which can't use Box, leaves the references complete and the healthy symbols available, and so does its repair; graph replacement removes/restores the root's symbols. |

The References panel's layout is checked by hand. The server's tests count compilations to check
reuse, exact dependency-closure invalidation and resource changes with unchanged timestamps, and
that the retained navigation index doesn't own compiler attempts, constant pools or ASTs, also
during graph compilation.

### Read-only library documents

| Case | Action | Expected result |
|------|--------|-----------------|
| X254 | Open the shared LibraryViews fixture and navigate to String and xml.Document. Open each matching source and request formatting. Attempt an edit in the VS Code virtual editor. | Both editors negotiate revision-owned virtual content and refuse edits. Formatting leaves the source unchanged. |

X31, X101 and X158 also navigate into the bundled libraries; select them with X254 to check the
library views.

1. Open `X254/LibraryViews.x` and navigate from `String` and `xml.Document` to their definitions.
2. In VS Code, confirm the target uses `ecstasy-library:` and displays the matching declaration.
   Typing must leave the document unchanged and clean. Formatting must return no edits.
3. In IntelliJ, confirm the target uses `ecstasy-library:`, opens read-only and displays the matching
   declaration, and that formatting leaves it unchanged. Changing the compiler inputs refreshes it, and a
   server restart retires it.
4. For supporting clients, `workspace/textDocumentContent` returns exact matching bundled text.
   The protocol tests replace compiler inputs and verify refresh of fetched views, coalescing while
   a reply is pending, rejection of unknown/other-connection URIs, and retirement on shutdown.

URI revisions belong to the matching binary and source archive. Workspace edits never rewrite them;
opening a library view does not add it to the writable source graph. Externally supplied host source
indexes remain file views because they do not carry a verified source-text snapshot.

### Compiler inline completion

| Case | Action | Expected |
|---|---|---|
| X255 | Accept and undo a compiler-backed inline name. Use the shared `X255/InlineValues.x` source. | Native ghost text accepts answer; one Undo restores ans. |
| X256 | Dismiss ghost text and keep suggestions current while typing. Use the shared `X256/InlineValues.x` source. | Dismissal leaves source unchanged; further typing produces a current suggestion. |
| X257 | Respect ambiguity and the selected completion item. Use the shared `X257/InlineValues.x` source. | Automatic ambiguity yields nothing; explicit alternatives and selection constraints match the source, in both editors' native UI: an explicit invocation cycles the alternatives, and the selected popup item constrains the suggestion. |
| X258 | Complete a type-compatible value in an unfinished call. Use the shared `X258/InlineValues.x` source. | Only the Int-compatible answer is suggested; missing delimiters remain untouched. |
| X259 | Keep RefreshConsumer open, including its bundled recursive json.Doc method signature. Disable inlay hints, change RefreshLibrary.make from Int to String, re-enable hints and restart. Restore the dependency while toggling hints again. | Visible consumer hints disappear when disabled, then show String and Int in order. Recursive signatures do not crash workspace analysis. The consumer text/version stays unchanged and the old server exits. X146 separately verifies all five refresh families; X147 covers late report publication. |

Ghost suggestions are plain compiler names/values. No imports or placeholder bodies are inserted.
VS Code uses its Inline Suggest commands (Tab to accept, Escape to dismiss); IntelliJ uses
Insert Inline Completion and Escape. Both send an explicit invocation as Invoked, and the popup's
selected item as `selectedCompletionInfo`.

### Compiler build import lifecycle (UI5–UI7)

These cases share the real gated Gradle producer under `test-fixtures/compiler-playbook/compiler-import`.
Each uses an isolated project and the repository's Gradle wrapper. The fixture writes a model, signals
that publication has happened, then waits for an explicit release or native cancellation. It tests
client ownership rather than repeating the Ecstasy Gradle plugin's model-export TestKit coverage.

| ID | Action | Expected result |
| --- | --- | --- |
| X260 | Prepare generated inputs; while Gradle waits after writing its report, request Refresh again and click the visible progress Cancel button; retry Refresh successfully. | Only one task starts, pending/canceled output never replaces accepted inputs, cancellation retires progress, and retry accepts the new resource roots. |
| X261 | Export a valid changed model, hold the task pending, then deliberately fail Gradle; retry with identical output and a successful exit. | Pending/failed output retains old paths and clean diagnostics through later configuration reads. The successful retry accepts the changed paths and produces the expected missing-resource diagnostic. |
| X262 | Let Gradle exit successfully with malformed output, then no output; repair with a valid report. | Both invalid imports retain accepted paths, show an actionable last outcome, and allow a successful retry. Source text remains unchanged. |

Closing a project or folder during an import is checked by hand, as in the
[Gradle model's build import steps](#the-gradle-model).

### Compiler workspace synchronization (X263–X265)

| Case | Action | Expected result |
| --- | --- | --- |
| X263 | Import a composite root with an included build that itself includes a nested build. Hold the parent export pending, then release it. | No partial model is published. All three source owners and build roots appear together; processed-resource status is visible. |
| X264 | After initial import, run native Gradle synchronization in IntelliJ or a Gradle task in VS Code. Then replace the exported report, first with invalid JSON and then repaired inputs. | Automatic refresh changes diagnostics without resetting explicit settings. Invalid exports retain the accepted configuration; valid exports are observed without an explicit refresh command. |
| X265 | Start an import in a second IntelliJ project or VS Code workspace folder. Close that project/remove the folder while the producer is gated, then permit late completion. | The producer retires; removed inputs cannot return. The original project and compiler process remain usable. |

The shared Gradle init script produces `.gradle/xtc/lsp-workspace.json` for the complete composite;
legacy single-build reports remain readable. Import does not parse Gradle script text or run the
Ecstasy compiler. Preparing resources remains a separate explicit action. Automatic export is
enabled by an existing imported report; VS Code additionally requires a trusted local workspace.
Tagged IDE exports are accepted only by the successful import that owns them; late daemon writes
after cancellation cannot replace the accepted model. Untagged external exports remain observable.
This guard is session-local. X265 uses a saved VS Code workspace so adding/removing a folder does
not replace the extension-test host; the launcher chooses this automatically when X265 is selected.

### Ordered libraries and attached sources (X266–X268)

Use **Settings → Ecstasy Compiler → Libraries and sources** in IntelliJ Community, or
**Ecstasy: Configure Libraries and Sources** in VS Code. VS Code also exposes
`xtc.compiler.libraries` in native Settings. Compiler settings are project/workspace-owned;
use absolute file URIs when multiple workspace folders are open. The bundled XDK remains
read-only and always available. `xtc.sourceRoots` is a separate indexing option, not a binary
source attachment.

| Case | Actions | Expected result |
| --- | --- | --- |
| X266 | Add two library directories, reorder them, cancel a draft and reset/reopen settings, then apply. | Draft changes do not persist until Apply. The first binary for a module wins. The bundled XDK remains available. IntelliJ exercises the installed page controls; VS Code drives the native picker. |
| X267 | Add a binary and matching source directories for its exact module name. Navigate from a consumer, restart the server, navigate again, then remove and restore the binary. | Attached source opens read-only at the declaration; settings survive reconnect. Removing the binary produces diagnostics; restoration clears them. Sources do not become editable source modules. |
| X268 | Try duplicate and missing library paths after a valid import. Set resource roots in a deliberate order. | Invalid replacements preserve accepted compilation/navigation; path validation explains the refusal. Resource order survives settings application; the module's own folder follows the set roots, as the compiler searches it. |

Null module paths inherit Gradle libraries; an empty list clears external binaries. Source roots
are searched in listed order using artifact source paths and declaration metadata. Available
method debug text must match; declarations without debug text are not a reproducibility check.
Use matching library sources. **Reload applied libraries** rereads the saved paths without restarting. Applying or reloading captures an immutable source snapshot; modifying an
attachment on disk does not edit a running compiler artifact.

`prepareLibraryPlaybook` builds the cases' library binaries through the embedding API; no binary
fixture is checked in.

The cases check settings reset and reopen and a server restart. Check by hand the native file
chooser, the resource-order dialog's individual actions, and reopening the IDE or project.

### Machine-local runtime and logs (X269–X272)

In IntelliJ open **Settings → Languages & Frameworks → Ecstasy → Server Runtime and Logs**. In VS Code open User Settings
and search `xtc.java.vmOptions` / `xtc.server.logs`. Values belong to this machine, not shared
project configuration. Defaults are 7 days, 10 MB per file, 50 MB archived per stream and five
stopped-server sessions. Running processes are protected; cleanup runs on the next server start.

| Case | Actions | Expected result |
| --- | --- | --- |
| X269 | Open RuntimeSettings.x from the shared fixture. Save `-Xmx768M` (one array item in VS Code, one line in IntelliJ). Inspect effective status, restart explicitly. Clear the JVM options and save the maximum heap `1G` with the Default memory policy (VS Code `xtc.server.maxHeap`; IntelliJ **Maximum heap, with the Default policy**), restart; choose the Adaptive policy (VS Code `xtc.server.memoryPolicy`), restart; save `-Xmx768M` again, restart. Then try `-Xms2G` with `-Xmx1G`. In IntelliJ also cancel/reset a draft. | Saving keeps the PID; restart changes it and reports `-Xmx768M`. With the maximum heap the restarted server's JVM options have `-Xmx1G`, and not `-Xmx768M`; with Adaptive, `-XX:+UseZGC`, `-Xms64m`, `-XX:SoftMaxHeapSize=1G`, `-XX:MaxRAMPercentage=75` and `-XX:ZUncommitDelay=60`, and not `-Xmx1G`; with `-Xmx768M` saved again, it and none of Adaptive's: an `-Xmx` of the JVM options wins over the policy. Invalid settings preserve the running server; fix the saved invalid VS Code setting before restarting. IntelliJ refuses Apply. Source text and diagnostics stay unchanged. |
| X270 | Save retention of 2 days, 1 MB/file, 3 MB archives/stream and two retired sessions. Restart; run Tools → Export Ecstasy Server Logs (IntelliJ) or Ecstasy: Export Server Logs (VS Code), choose a ZIP and inspect it. Try an archive cap below the per-file cap. | Status reports the applied policy and a new process directory. ZIP contains recent server logs and manifest.json with the matching PID/policy; exported tails are bounded and truncation is declared. Invalid retention is refused without losing the connection. Restore previous settings/restart afterward. |
| X271 | Stop the language server, then Export Server Logs. The ZIP identifies offline mode and contains only this project's recorded launcher/server session; restart restores diagnostics. | Shared X271 in both editors. |
| X272 | Save JVM option `-Xmx1K`, restart and observe the intentional JVM startup failure. Export logs while stopped; correct/reset the option and restart. Buffers and diagnostics recover. | Shared X272 in both editors; uses a disposable test profile. |

The playbooks supply the export's destination; check the file chooser's Cancel and its overwrite
confirmation by hand, and the native save dialog's layout and log rollover under heavy logging. To check log retention, use an isolated `XTC_LSP_LOG_DIR` (VS Code and the
server) or the `xtc.logs.directory` server property: create several stopped-server sessions and
start another server. Live sessions and unrelated files must survive.

X269 and X270 submit invalid heap and log settings: the running server stays. X272 starts a JVM
that can't initialize: one startup error that says what to do, and an offline export; then valid
settings restore the server. Their error notifications are expected.

### Highlighting, documentation comments and reference lenses (X276–X279)

| ID | Actions | Expected result |
|---|---|---|
| X276 | Open shared Highlighting.x with local, imported-aliased and qualified annotations, a shadowed Override class and bundled/local JsonObject types. Inspect semantic tokens and capture the startup theme. | Only annotation uses are decorators; only bundled ownership carries defaultLibrary. Theme colors remain in control. |
| X277 | Compare separate startup configurations with semantic highlighting off/on in three themes. Damage the string, interpolation and declaration, repairing each before the next edit. | Escapes, literals and keywords retain lexical detail. Errors retire stale tokens; repair restores exact classifications. The interpolation expression still receives compiler semantic highlighting. |
| X278 | Generate documentation on the multiline generic echo declaration. Undo, Redo and Undo. Invoke the action again after insertion. | Exact compiler parameter/return skeleton before the header; no duplicate comment; exact native history and clean diagnostics. |
| X279 | Open LensLibrary with LensConsumer closed. Click the two-reference lens and navigate to the consumer. Edit the consumer; disable and re-enable reference lenses. | Native reference navigation includes both files, overloads have independent counts, the changed count is three, and disabling reference counts retains Run. |

The playbooks don't change the theme or turn semantic highlighting off. To compare VS Code's
startup configurations, build the extension and run, in `lang/vscode-extension`:

```bash
npm run test:playbook -- --cases=X277 --theme="Default Dark Modern"
npm run test:playbook -- --cases=X277 --theme="Default Dark Modern" --lexical-baseline
```

Repeat with `Default Light Modern` and `Default High Contrast`. Compare `anchors` and `styles` in
the two runs' `X277-lexical-styles.json`; they must be equal, while `semanticHighlighting` must be
true/false respectively. The fixture also compares expression-bodied string/escape styling and
later keywords with control fragments, catching method-header grammar state leaking into bodies.
IntelliJ's case requires TextMate's token types and fails on a plain-text fallback. In IntelliJ,
change the color scheme by hand to compare.

**X278:** on the multiline generic `echo` header, select **Generate documentation comment**. The skeleton
must precede the complete header and contain the declared formal/value parameter names and return
entry. Existing documentation suppresses the action. Undo, Redo and Undo must restore the exact
shared source with clean diagnostics.

### Embedded build and run (X280–X285)

These cases switch the workspace or project to the embedded build mode for their duration
(VS Code `xtc.build.mode`, IntelliJ Languages & Frameworks › Ecstasy › Build and Run) and configure only their
own modules. Manual steps for the same behavior are in [section 18a](#18a-embedded-build-and-run).

| ID | Actions | Expected result |
|---|---|---|
| X280 | Open LensRunnable and LensOnlyLibrary. Give LensOnlyLibrary a `run(String, String)`, then a `run()`. | Only LensRunnable has a **▶ Run** lens at first. Two required parameters still give no lens; adding `run()` adds the LensOnlyLibrary lens. IntelliJ also shows a Run icon in the gutter of each lens line (tooltip "Run *module*"), and clicking LensRunnable's icon runs it to exit code 0. |
| X281 | Configure BuildLibrary and BuildApp (which imports it); Build. Break BuildLibrary without saving and Build again. | The first build reports both modules built and the `build/xtc/embedded/lib` artifact. The second builds the unsaved edit and leaves it unsaved (VS Code with `task.saveBeforeRun` set to `never`), fails BuildLibrary with a `BuildLibrary.x:2:` error, and skips BuildApp because its dependency failed. |
| X282 | Run RunEcho with the arguments `a b` and `ü`. | Output `args=2:a b\|ü`, unchanged arguments without shell parsing, and exit code 3. |
| X283 | Run RunForever; after it prints `started`, Rerun it (IntelliJ **Rerun**, VS Code **Tasks: Restart Running Task**); after the new run prints `started`, Stop it. Then run RunNext from its Run lens. | Rerun stops the first run and starts a new one that prints `started` again. The stopped run reports its exit, and the next program runs in the reused worker with exit code 5. |
| X284 | Run RunBroken, whose `run` returns a String as an Int. | The run prints the `RunBroken.x:2:` diagnostic and "Build failed; nothing was run.", runs nothing and ends with exit code 1. |
| X285 | VS Code: start debugging DebugRun (`F5` or a `launch.json` entry), then start debugging DebugAsk and type `Ada` into the Debug Console when it asks. IntelliJ: open DebugRun's Ecstasy Application configuration, Run it, then Debug it; then debug DebugAsk and, while it asks, open Run \| Debugging Actions \| Evaluate Expression. | VS Code starts a debug session in the language server, which builds and runs DebugRun to exit code 4 and ends when the program exits; DebugAsk reads the typed line and prints `Hello, Ada!`. IntelliJ offers Run and, with the embedded compiler, Debug for the configuration: both run the module to exit code 4, Debug through a debug session in the language server. Evaluate Expression is not available while DebugAsk runs, and DebugAsk goes on asking. |

### Adapter chooser (X286)

| ID | Actions | Expected result |
|---|---|---|
| X286 | In an Ecstasy editor press `Ctrl+Alt+X`, then `A`, and choose **Tree-sitter**. Then open **Ecstasy: Switch Language Adapter** (VS Code Command Palette; IntelliJ **Tools** menu) and choose **Ecstasy Compiler**. | Each shortcut opens the same chooser; each choice restarts the server once (a new process) into the chosen adapter. VS Code presses the chord as renderer key events. IntelliJ checks the keymap binding and the Tools menu entry, then invokes the action from the editor and answers its popup. In IntelliJ, the first start with Tree-sitter shows a Got It tooltip over the editor, once, saying what the adapter leaves out and how to switch back. |

### Embedded run console input (X287)

Like X280–X285, this case switches to the embedded build mode for its duration. Manual steps are
row 18a.12 in [section 18a](#18a-embedded-build-and-run).

| ID | Actions | Expected result |
|---|---|---|
| X287 | Run RunAsk. When it prints `Name? `, type `Grace Hopper ✓` and Enter (VS Code: in the run's terminal; IntelliJ: in the Run console), then end the input (VS Code `Ctrl+D` on the empty line; IntelliJ **Send EOF**). | The program prints `Hello, Grace Hopper ✓!`, its second `readLine` gets an empty line and prints `next=[]`, and it exits with code 0. |

### Build modes beside a Gradle build (X288)

VS Code's case puts `settings.gradle.kts` and a stub Gradle wrapper (`gradlew`, `gradlew.bat`) at the
workspace root; the wrapper records its arguments in `gradle-invocations.txt` and prints them, so no
Gradle build runs. All three files are removed afterwards. IntelliJ's case makes the application project
`BuildModes` as X303 makes `GradleBuilt`, with `BuildModes.x` as its module, and opens it as a project of its
own beside the playbook's, whose Gradle build IntelliJ imports; it removes the project with its folder
afterwards. Manual mode switching is row 18a.14 in [section 18a](#18a-embedded-build-and-run).

| ID | Actions | Expected result |
|---|---|---|
| X288 | With no build mode chosen, Build, then Run BuildModes. Choose **Gradle** (VS Code **Ecstasy: Select Build Mode**; IntelliJ **Tools › Select Ecstasy Build Mode** in the module's editor), Build, then Run it. Choose the embedded compiler again and Run it. | First both use the embedded compiler: the build output says which of the Gradle build's settings apply (in IntelliJ with a link to the settings page), the program prints `built and run embedded`, and Gradle runs nothing (VS Code: the wrapper records nothing; IntelliJ: no `BuildModes.xtc` under `build/xtc/main`). In Gradle mode VS Code's Build calls `./gradlew build` and Run calls `./gradlew -q runXtc --module=BuildModes`; IntelliJ's Build Project runs the imported Gradle build's `compileXtc` and `compileTestXtc`, which write `BuildModes.xtc` and `BuildModesTest.xtc`, and Run calls the wrapper the same way. After switching back, Run is embedded again and Gradle runs nothing more. VS Code's status bar shows **Embedded build**, then **Gradle build**, then **Embedded build**. |

### Running a module again (X289)

Like X280–X287, this case switches to the embedded build mode for its duration.

| ID | Actions | Expected result |
|---|---|---|
| X289 | Run RunAgain, then run it again without changes. Edit it to print `second version`, do not save, and run it a third time. | The first two runs print `first version` and exit with code 0. The third run prints `second version`, not `first version`. VS Code, with `task.saveBeforeRun` set to `never`, leaves the edit unsaved; IntelliJ saves it before the run. |
| X290 | In OnType.x, for each scenario put the cursor where it shows and type: Enter after `{` in a class, in a method, after a continued declaration's `{` and three levels deep; Enter after a statement, after `case 1:`, after a `//` comment and inside a string; `}` on the blank last line of a class and of an if block. | The cursor line ends at the indentation the code gives: 8 after a class's or method's `{`, a continued declaration's `{`, a statement, a comment and inside a string; 12 after `case 1:` (cases align with their `switch`); 16 three levels deep; the typed `}` at 4 for the class and 8 for the if block. The server's on-type edits for the same keystroke leave that indentation unchanged. |
| X291 | With no source settings, Run MovedRoot from a run target saved with `MovedRoot.x` (a VS Code task or an IntelliJ Ecstasy Application with that *Module source*). Close its editor, rename the file to `RenamedRoot.x` outside the IDE, and run the same target again. | Both runs print `moved root runs` and exit with code 0: the target names the module as well as its old file, and discovery finds the module in `RenamedRoot.x`. Renaming the file while its editor is open is not covered; that buffer stays a source until it is closed. |

### Fresh program state, refused entry methods and dropped arguments (X292–X294)

Like X280–X289, these cases switch to the embedded build mode for their duration. Manual steps are
rows 18a.15–18a.17 in [section 18a](#18a-embedded-build-and-run).

| ID | Actions | Expected result |
|---|---|---|
| X292 | Run RunFresh, then run it again. | Each run prints `calls=1,2` and exits with code 0: its static service keeps its count within a run, and the second run starts with fresh program state instead of going on to `calls=3,4`. Which execution worker ran each program is not visible in the editors; the server's `EmbeddedExecutionTest` checks that one worker served both. |
| X293 | Run RunLibrary, which has no `run` method, and RunTwoArguments, whose `run` requires two parameters, each from a run target (a VS Code task or an IntelliJ Ecstasy Application), since neither has a Run lens. | Both modules build, and each run is refused before user code runs: the output gives the reason (`Missing method "run" in module RunLibrary`, `Unsupported arguments for method "run"`), the run ends with exit code 1, and RunTwoArguments prints nothing. The reason is shown alone, as `xtc run` shows it, not as a failure to create the application container. |
| X294 | Run RunNoParameters, whose `run` has no parameters, with the argument `ignored` (a VS Code task's `args`, IntelliJ's *Module arguments*). | The output shows `Warning: Method "run" does not take any parameters; ignoring the specified arguments.`, then `ran without parameters`, and the run exits with code 0, as `xtc run` warns and runs. |

### Wider extraction and adopted-property rename (X295–X300)

| ID | Actions | Expected result |
|---|---|---|
| X295 | Extract `input & mask()` (a bitwise AND, not a reference). | Apply the shared expected source; compile cleanly; Undo/Redo/Undo restores exact text. |
| X296 | Extract `doubled + input` where `doubled` is a `val`. | The helper takes `Int64 doubled`, the initializer's compiler type; compile cleanly; Undo/Redo/Undo. |
| X297 | Extract three statements that declare `local` and write the field `total`. | A void helper; `local` moves with the statements; compile cleanly; Undo/Redo/Undo. |
| X298 | Extract `total += 2; emit(total);` while `total` is read afterwards. | `total = extractedMethod(total);` and a helper ending in `return total;`; compile cleanly; Undo/Redo/Undo. |
| X299 | Select `total += 1; emit(read());` where a lambda reads `total`. | No action; the source stays unchanged. |
| X300 | Rename `Named.name` in Library to `label` with Consumer closed, then Undo. `First` adopts it without redeclaring it. | The interface declaration and the consumer's `first.name` change together; Undo restores both. |

### Root renamed with its editor open (X301)

| ID | Actions | Expected result |
|---|---|---|
| X301 | As X291 for `OpenRoot.x`, but leave its editor open: Run it from a saved target, rename the file to `RenamedOpenRoot.x` outside the IDE, open the renamed file and run the same target again. | Both runs print `open root runs` and exit with code 0. The editor left open on the old path does not declare `OpenRoot` a second time. |

### Discovered root moved into another folder (X302)

| ID | Actions | Expected result |
|---|---|---|
| X302 | With no source settings, move `Library.x` (no resource expressions) into `moved/`, with `Consumer.x` closed, then Undo/Redo. | `Library/` moves with it to `moved/Library/`; the module stays in the discovered graph, the consumer keeps its import and nothing reports errors; Undo restores both paths. A root that uses resources, or a destination outside the discovered folders, is still refused. |

### Project made by New Project, built with Gradle (X303)

Like X288, this case works at the folder root (VS Code), where Gradle mode runs `./gradlew`, and removes the
project and its build output afterwards, keeping any embedded build output in `build/xtc/embedded`; IntelliJ's
makes it through the New Project wizard's pages, which open it in a window of its own beside the playbook's, and
removes it with its folder. It needs `./gradlew publishLocal` (and, for VS
Code's `xtc init`, `./gradlew xdk:installDist`) first, and builds with the Ecstasy Gradle plugin and XDK
last published to mavenLocal.

| ID | Actions | Expected result |
|---|---|---|
| X303 | Make the application project `GradleBuilt` with `xtc init` (what VS Code's **Ecstasy: Create Project** runs) and put it at the root, or in IntelliJ with **File › New › Project**: choose **Ecstasy**, enter the name `GradleBuilt` and a location beside the playbook's project, keep the project type `APPLICATION`, choose **Create**, and open it in a new window; load its Gradle build. Choose the Gradle build mode. Build and Run it (IntelliJ: Build Project, and Run with the argument `World`). Then save a type error in `GradleBuilt.x` and Build (IntelliJ: and Run) again. | The build ends with exit code 0 and writes `build/xtc/main/lib/GradleBuilt.xtc` and the test module `GradleBuiltTest.xtc`; the run ends with exit code 0, and IntelliJ's Run console shows `Hello, World!`. The broken module fails the build: VS Code shows `COMPILER-43` on line 3 of `GradleBuilt.x` in Problems, and IntelliJ's Build Project fails with `GradleBuilt.x:3` and `COMPILER-43` in the Build tool window, and its run fails with them in its console. IntelliJ's wizard opens the project in a window of its own, with an executable `gradlew` and its **Run GradleBuilt** configuration selected; once IntelliJ has imported the Gradle build, Build Project runs its `classes` and `testClasses`, and Run calls `./gradlew -q runXtc --module=GradleBuilt --args=World`. |

### Debugging and repeated runs (X304–X331)

| ID | Actions | Expected result |
|---|---|---|
| X304 | Set a breakpoint on line 11 of DebugStops.x, in `twice`, and start debugging DebugStops (IntelliJ: Debug its Ecstasy Application configuration). Then Continue (IntelliJ: Resume Program). | The breakpoint is verified on line 11, and the program stops there with `before` printed but not `after 42`. The call stack shows `DebugStops.twice` at line 11 above `DebugStops.run` at line 5. Continuing runs the program on to `after 42` and exit code 42, and the session ends. |
| X305 | Set a breakpoint on line 14 of DebugVars.x, in `report`, and start debugging DebugVars (IntelliJ: Debug its Ecstasy Application configuration). In the Variables view, expand `point` and `ints`. Then Continue (IntelliJ: Resume Program). | The program stops on line 14. The frame's locals show `point` as `DebugVars:Point`, `ints` as `Int[3]` of type `immutable Array<Int>`, `text` as `"hi"` and `sum` as `7` of type `Int`, which does not expand. `point` expands to `x` = `3`, `y` = `4` and a lazy `toString()` (`(...)`, see X316), and `ints` to `[0]` = `1`, `[1]` = `2` and `[2]` = `3`. Continuing prints `hi 7 3` and ends with exit code 7. |
| X306 | Set a breakpoint on line 4 of DebugSteps.x, in `run`, and start debugging DebugSteps (IntelliJ: Debug its Ecstasy Application configuration). Step Over, then Step Into, then Step Out, then Continue (IntelliJ: Resume Program). | The program stops on line 4. Step Over stops it on line 5 of `run`; Step Into stops it on line 11, in `DebugSteps.add`, with `DebugSteps.run` at line 5 below it; Step Out stops it on line 6 of `run`. Each step's stop has the reason `step`. Continuing prints `3 6` and ends with exit code 6. |
| X307 | Without setting any breakpoint, start debugging DebugThrows (IntelliJ: Debug its Ecstasy Application configuration). Then Continue (IntelliJ: Resume Program). | The editor's exception filters have Uncaught Exceptions on by default, so the program stops on line 12, where `check` throws, with the reason `exception` and the text `IllegalArgument: bad 5`, and `DebugThrows.run` at line 5 below `DebugThrows.check`. IntelliJ's exception hint shows `IllegalArgument`, `bad 5` and the stack. The frame's first variable is `<exception>`, an `IllegalArgument`, and `n` is 5. Continuing lets the program fail with that exception and exit code 1. |
| X308 | Start debugging DebugSpins (IntelliJ: Debug its Ecstasy Application configuration). Once the Debug Console shows `spinning`, press Pause (IntelliJ: Pause Program), then stop the session. | The program stops with the reason `pause` in `DebugSpins.run`, on line 6 or 7 of its loop. Stopping the session ends the program, which never ends on its own. |
| X309 | Start debugging DebugEntry with a `launch.json` configuration that has `"stopOnEntry": true` (IntelliJ: check "Stop at the program's first line" in its Ecstasy Application configuration, and Debug it). Then Continue (IntelliJ: Resume Program). | The program stops in `DebugEntry.run`, on line 4 at the latest, before it prints `started`; VS Code gives the reason `entry`. Continuing prints `started` and ends with exit code 9. |
| X310 | Set a breakpoint on line 14 of DebugWatch.x, in `report`, and start debugging DebugWatch (IntelliJ: Debug its Ecstasy Application configuration). Add the watches `point.x`, `ints[1]`, `text`, `sum`, `point` and `nope`, and hover over `point` in the editor. Then Continue (IntelliJ: Resume Program). | The watches show `point.x` 3, `ints[1]` 2, `text` `"hi"` and `sum` 7, of type `Int` or `String` where the editor shows types; `point` expands to its fields, as does its hover; `nope` shows `There is no variable "nope" in this frame.` Continuing prints `hi 7 3` and ends with exit code 7. |
| X311 | In DebugLogs.x, set a breakpoint on line 6 with the condition `even` and the hit count `2` (IntelliJ: its Hit condition in the Breakpoints dialog), and a logpoint on line 8 that logs `sum={sum}` (VS Code: Add Logpoint; IntelliJ: a breakpoint with Suspend unchecked that evaluates and logs `sum`). Start debugging DebugLogs (IntelliJ: Debug its Ecstasy Application configuration). At each stop, look at `i`, then Continue (IntelliJ: Resume Program). | The program stops once, where `i` is 2, the second hit where `even` is True; the Debug Console then shows `sum=6` (IntelliJ's console `6`), and the program ends with exit code 6. A condition that is not an expression the debugger evaluates, or whose value is not a Boolean, is shown on the breakpoint, or stops the program and says why. |
| X312 | In VS Code, start debugging DebugTypes with `"stopOnEntry": true`. In the Breakpoints view, edit the condition of All Exceptions to `IllegalArgument` (right-click, Edit Condition), uncheck Uncaught Exceptions, and Continue. | The caught `IllegalState` does not stop the program, which prints `caught`; it stops in `DebugTypes.check` at line 16, where the `IllegalArgument` is thrown, and the exception widget shows `IllegalArgument`, `uncaught one` and the stack. Continuing lets the program fail with exit code 1. In IntelliJ the condition is All Exceptions' Condition in LSP4IJ's exception breakpoint filters, and the exception hint shows the exception, its description and its stack. |
| X313 | In DebugExprs.x, set a breakpoint on line 5 with the condition `i % 2 == 0 && i > 0`, and a logpoint on line 7 that logs `twice={sum * 2}` (VS Code: Add Logpoint; IntelliJ: a breakpoint with Suspend unchecked that evaluates and logs `sum * 2`). Start debugging DebugExprs (IntelliJ: Debug its Ecstasy Application configuration). At the first stop, add the watches `sum + i`, `sum + i * 2`, `i * 10 > sum` and `"sum=" + sum`; at each stop, look at `i`, then Continue (IntelliJ: Resume Program). | The program stops where `i` is 2 and where it is 4. At the first, the watches show `3`, `5` (`*` before `+`) and `True`, and `"sum=" + sum` says that it would run `Stringable.toString()`, which the debugger does not run. The Debug Console then shows `twice=20` (IntelliJ's console `20`), and the program ends with exit code 10. |
| X314 | In DebugCalls.x, set a breakpoint on line 21 and start debugging DebugCalls (IntelliJ: Debug its Ecstasy Application configuration). When it stops in `show`, type `box.bump(n)` in the Debug Console (IntelliJ: Evaluate Expression, Alt+F8), then add the watch `box.count`. Then evaluate `spin()`, and cancel it (VS Code only: the client's cancel), and evaluate `spin()` again and wait. Continue (IntelliJ: Resume Program). | `box.bump(n)` answers `5`, the Variables view reads the variables again, and the watch shows `5`: what the call changed stays changed. The canceled `spin()` answers `cancelled`; the other ends after two seconds with `spin() did not finish within 2 seconds, so it was ended.` The program then prints `after 5` and ends with exit code 11. |
| X315 | In DebugWaits.x, set a breakpoint on line 18, and start debugging DebugWaits with `"evaluationRunsProgram": true` in its launch configuration (IntelliJ: check "Let the program run while Evaluate Expression runs code" in its Ecstasy Application configuration). When it stops, type `worker.finished()` in the Debug Console (IntelliJ: Evaluate Expression). Then Continue (IntelliJ: Resume Program). | `worker.finished()` answers `200000`: the worker's fiber, which the stop holds otherwise, runs on and finishes its count, and each editor reads the threads and stacks again. The program prints `done 200000` and ends with exit code 64. Without the option, the call ends after two seconds, since the worker's fiber waits in the stop. |
| X316 | Set a breakpoint on line 12 of DebugLazy.x, and start debugging DebugLazy (IntelliJ: Debug its Ecstasy Application configuration). When it stops, expand `point` in the Variables view, and show the values of `sum` and `toString()`: VS Code's button on each, IntelliJ's Show value link. Then Continue (IntelliJ: Resume Program). | `point` shows `x` = `3` and `y` = `4`, then `sum` and `toString()` as lazy variables, `(...)`, whose values run the program's code only when asked for: `sum` shows `7` and `toString()` shows `"(3, 4)"`, the String that Point's own `toString()` returns. The program prints `sum 7` and ends with exit code 7. |
| X317 | Set a breakpoint on line 12 of DebugFormats.x, and start debugging DebugFormats (IntelliJ: Debug its Ecstasy Application configuration). When it stops, look at the Variables view; then right-click in it and choose Show Values as Hexadecimal, and again to turn it off. Then Continue (IntelliJ: Resume Program). | `big` shows `255` and `small` `-1`; `one` and `two`, two Boxes with the same fields, show different identity codes, `#` and a number, which consts and numbers do not have. In hexadecimal, `big` shows `0xFF` and `small`, an `Int8`, `0xFF` too, its two's complement; turned off, they are decimal again. The program prints `255 -1 0 0` and ends with exit code 255. |
| X318 | Set a breakpoint on line 5 of DebugPages.x, and start debugging DebugPages (IntelliJ: Debug its Ecstasy Application configuration). When it stops, expand `squares` in the Variables view, and in VS Code its range `[200..249]` (IntelliJ: open its `...` node until the last element shows). Then Continue (IntelliJ: Resume Program). | VS Code shows `squares`' 250 elements in ranges of 100, `[0..99]`, `[100..199]` and `[200..249]`, and reads a range only when it is expanded: `[200]` is `40000` and `[249]` `62001`. IntelliJ shows the first 100 elements and its own `...` node, which reads the next 100, then the last 50. The program prints `250` and ends with exit code 49. |
| X319 | Set a breakpoint on line 5 of DebugSet.x, and start debugging DebugSet (IntelliJ: Debug its Ecstasy Application configuration). When it stops, right-click `n` in the Variables view, choose Set Value, and enter `"text"`; then Set Value again with `n * 2 + 1`. Then Continue (IntelliJ: Resume Program). | `"text"` is refused: `"text" is String, not Int, so n cannot take it.`, and `n` stays `20`. `n * 2 + 1` makes `n` `41`. The program prints `n 41` and ends with exit code 41. |
| X320 | Set a breakpoint on line 13 of DebugComplete.x, and start debugging DebugComplete (IntelliJ: Debug its Ecstasy Application configuration). When it stops, type `box.` in the Debug Console (IntelliJ: in Evaluate Expression, then Basic Completion), and choose `count`; then type `box.co` and complete it. Then Continue (IntelliJ: Resume Program). | After `box.`, the completions are Box's members, its field `count`, its method `bump`, and Object's methods such as `toString`; choosing `count` makes the line `box.count`. `box.co` offers only `count`, which replaces the typed `co`: `box.count`. The program prints `count 6` and ends with exit code 6. |
| X321 | Set a breakpoint on line 5 of DebugEdited.x, and start debugging DebugEdited (IntelliJ: Debug its Ecstasy Application configuration). When it stops, type two comment lines at line 4, without saving; then set breakpoints on line 13, `Int result = n * 2;`, and on line 4, one of the typed lines. Continue (IntelliJ: Resume Program) twice. | After the typing, the stop is on line 7, where `Int n = twice(21);` is now. The breakpoint on line 13 is installed there, and the one on line 4 is refused: `This line changed after the program was built, so the running program has no code for it. Debug again to stop here.` The program stops on line 13 in `twice`, called from line 7, then prints `after 42` and ends with exit code 42. |
| X322 | Run RunCycles from its Run lens; then run it with the argument `spin` (VS Code: an `xtc` run task with `"args": ["spin"]`; IntelliJ: its Ecstasy Application configuration's arguments) and press Stop once it prints `cycle started`; then set a breakpoint on line 13, in `twice`, start debugging RunCycles (IntelliJ: Debug its Ecstasy Application configuration) and Continue (IntelliJ: Resume Program). Do all three three times. | Each run prints `cycle started` and `cycle done 42` and exits with 0; each stopped run ends without printing `cycle done`; each debug session stops on line 13 and runs to its exit with 0. After each round no run is active (IntelliJ: in the Run tool window) and no debug session is open, and the next round runs the same way. |
| X323 | In RunToCursor.x, set a breakpoint on line 4 and start debugging RunToCursor (IntelliJ: Debug its Ecstasy Application configuration). When it stops, put the cursor on line 8, in the second loop, and choose Run to Cursor (VS Code: the editor's context menu; IntelliJ: Run \| Debugging Actions \| Run to Cursor). Then continue (IntelliJ: Resume Program). | The program counts to 3,000,000 and stops on line 8 in the loop's first round, before it prints anything. Continue runs it to its exit without stopping on line 8 again: it prints `i=0`, `i=1`, `i=2` and `total=3`, and ends with exit code 3. No breakpoint is left on line 8. |
| X324 | In LibraryFrame.x, set a breakpoint on line 6, in the lambda, and start debugging LibraryFrame (IntelliJ: Debug its Ecstasy Application configuration). When it stops, select the call stack's second frame, `Collection.forEach`. Then continue (IntelliJ: Resume Program). | The call stack shows the lambda, `Collection.forEach` and `LibraryFrame.run`. Selecting `Collection.forEach` opens `ecstasy/collections/Collection.x`, read-only, the source bundled with the extension or plugin, at the line where `forEach` calls the lambda (`process(e)`), not a file of the workspace or of the machine the XDK was built on. Continue prints `n=7`, and the program ends with exit code 0. |
| X325 | In Waits.x, set a breakpoint on line 7 with the condition `done == 100000`, and start debugging Waits (IntelliJ: Debug its Ecstasy Application configuration). When it stops, look at the threads (VS Code: the Call Stack view; IntelliJ: the Frames view's thread list), and choose the second one. Then remove the breakpoint and continue (IntelliJ: Resume Program). | The threads are `Worker`, stopped on line 7, and `Waits (waiting)`, run()'s fiber, which waits for the worker's answer: its stack is `Waits.run` on line 19, where it asks for the count, and it shows no variables. A third, `Worker (not started)`, the worker's fiber for that call, is listed too when the worker took the call in before the stop, which it does when it next schedules. Continue prints `done 200000`, and the program ends with exit code 64. |
| X326 | In Loaded.x, set a breakpoint on line 6, in the lambda, and start debugging Loaded. When it stops, open the Run and Debug view's Loaded Scripts (IntelliJ: the debug session's Loaded Sources and Modules views). Then continue. | Loaded Scripts lists `Loaded.x` from the workspace and the sources of the libraries the program uses, such as `ecstasy/collections/Collection.x`, which open read-only from the XDK bundled with the extension. Continue prints `n=7`, and the program ends with exit code 0. |
| X327 | In StepTargets.x, set a breakpoint on line 4, `Int n = twice(add(1, 2));`, and start debugging StepTargets (IntelliJ: Debug its Ecstasy Application configuration). When it stops, choose Step Into Target (VS Code: the editor's context menu; IntelliJ: Smart Step Into, Shift+F7), and choose `twice(Int)`. Then remove the breakpoint and continue (IntelliJ: Resume Program). | The calls offered are `add(Int, Int)` and `twice(Int)`, in that order. Choosing `twice(Int)` runs `add` without stopping, and the program stops on line 15, in `twice`. Continue prints `n=6 m=6`, and the program ends with exit code 6. |
| X328 | In Entered.x, add a function breakpoint `Entered.twice` with the condition `n > 5` (VS Code: the Breakpoints view's +, Function Breakpoint, then Edit Condition), and start debugging Entered. When it stops, look at the call stack. Then continue. IntelliJ adds it as a DAP function breakpoint in the Breakpoints dialog. | The breakpoint shows as installed once the program starts. The program stops on line 15, in `twice`, called from line 5, `Int m = twice(n);`: the call on line 4, where `n` is 3, does not stop. Continue prints `n=6 m=12`, and the program ends with exit code 12. |
| X329 | In Restarts.x, set a breakpoint on line 16, in `inner`, and start debugging Restarts. When it stops, look at the call stack, remove the breakpoint, and restart `Restarts.outer`'s frame (VS Code: Restart Frame in the Call Stack view's context menu; IntelliJ: Reset Frame). Then continue. | The call stack is `Restarts.inner`, `Restarts.outer` and `Restarts.run`; Restart Frame is offered on the first two, not on `Restarts.run`, which the runtime called. Restarting `Restarts.outer` stops on line 10, its first line, with `Restarts.run` below it on line 4. Continue prints `outer 20` again and `n=42`, so `outer 20` shows twice, and the program ends with exit code 42. |
| X330 | In Watched.x, set a breakpoint on line 5 and start debugging Watched. When it stops, expand `counter` in the Variables view and choose Break on Value Change on its `count`. Remove the line breakpoint and continue three times. | The data breakpoint is `Counter.count`, for writes. The first continue stops on line 17, in `Counter.add`, saying `Counter.count changed from 0 to 2`; the second stops there again with `Counter.count changed from 2 to 5`. The third prints `count=5`, and the program ends with exit code 5. |
| X331 | In Inline.x, set a breakpoint on line 12, `count = before + n;`, and start debugging Inline, with `debug.inlineValues` on its default. When it stops, look at the code of `add`. Then remove the breakpoint and continue. | Beside line 10 each editor shows `n = 2`, from the language server's inline values, and beside lines 11 and 12 `before = 3` and `n = 2`; nothing for `count`, a field, nor for `after`, on line 13. Continue runs the program to its exit with exit code 5. |

### Inline and remove, Safe Delete of public members, and an Explorer move (X332–X335)

| ID | Actions | Expected result |
|---|---|---|
| X332 | Inline every call of a private method and remove the method: select `helper();`, choose **Inline and remove private method 'helper'**, apply, then Undo/Redo/Undo. | Both calls become `(probe() + 2)` and the method is gone; compile cleanly; Undo/Redo/Undo restores exact text. |
| X333 | Select `amount + f`, where a lambda also reads `amount`. | No **Inline and remove constant property 'amount'** action; the source stays unchanged. |
| X334 | Select the class `Box`'s public `unused`, choose **Safely delete member 'unused', unused in Extract**, apply, then Undo/Redo/Undo. | The method is gone and the title names the configured modules that were checked; a notification then says that modules outside the workspace that use `unused` are not changed, and names this editor's **Add consumers from folders**; compile cleanly; Undo/Redo/Undo restores exact text. |
| X335 | VS Code: with `files.refactoring.autoSave` off and `App/tools/Box.x` open, move it to `App/util` in the Explorer, then Undo and Redo from the Explorer. IntelliJ: with `Box.x`, `Box/Part.x` and `Box/data.txt` open in editors, drag `Box.x` to `App/util` in the Project view, choose **Refactor**, then Undo and Redo. | The move rewrites `Box.x`, the alias in `App.x` and the closed consumer as X161 does, although nothing saves the moved file: its edits are in its editor, at its new place; one Undo restores every file and Redo applies them again. |

### Attaching the debugger to a program run outside the editor (X336)

| ID | Actions | Expected result |
|---|---|---|
| X336 | Copy the option (VS Code: **Ecstasy: Copy Option to Debug a Program Outside the Editor**; IntelliJ: the Port comment of a new **Ecstasy Attach** configuration) and run `xtc run <option> Attached.x` in a terminal, from an XDK built from this tree. Set a breakpoint on line 11 of `Attached.x` and start the attach (VS Code: the **Ecstasy: Attach to Program** configuration; IntelliJ: Debug the Ecstasy Attach configuration). When it stops, look at the call stack. Then continue (IntelliJ: Resume Program). | `xtc run` prints `Listening for the debugger at 127.0.0.1:5005` and waits; the terminal shows nothing more until the debugger attaches. The program then prints `before` and stops on line 11, in `Attached.twice`, called from line 5 of `Attached.run`. Continue prints `after 42` in the terminal, the program ends with exit code 42, and the debug session ends saying so. Stopping the session while the program is stopped instead detaches: the program prints `after 42` and ends on its own. |

### Debugging a project built with Gradle (X337)

Like X303, this case makes its project at the folder root (VS Code) or project root (IntelliJ) and
removes it afterwards. It needs `./gradlew publishLocal` first, for the Gradle plugin's `xtcDebug`
properties and the launcher's `--debug`, and, for VS Code's `xtc init`, `./gradlew xdk:installDist`.

| ID | Actions | Expected result |
|---|---|---|
| X337 | Make the application project `GradleDebugged` as X303 makes `GradleBuilt`, choose the Gradle build mode, and replace `src/main/x/GradleDebugged.x` with a `run` that prints `before`, calls `twice(21)` on line 5 and prints `after {n}`. Set a breakpoint on line 10, in `twice`, and start debugging GradleDebugged (VS Code: `F5`; IntelliJ: Debug its Ecstasy Application configuration). When it stops, look at the call stack, then close `GradleDebugged.x` and wait ten seconds. Then continue (IntelliJ: Resume Program). | The module's Gradle run task starts under the debugger (VS Code: a **Debug GradleDebugged** task in the terminal), and the program it starts connects to the session. The program prints `before` and stops on line 10, in `GradleDebugged.twice`, called from line 5 of `GradleDebugged.run`. With no Ecstasy file open, the program stays stopped: the session keeps the language server running. Continue prints `after 42`, the program ends with exit code 0, and the session and the task end with it. VS Code shows the program's output in the task's terminal, IntelliJ in the Debug console. |

### Debugging a command-line run (X338)

IntelliJ's command-line mode runs `xtc` from the `PATH`, so this case needs `./gradlew xdk:installDist` first and
that XDK's `bin` directory on the IDE's `PATH`, which the IntelliJ playbook gives it. `xtc run --deduce` finds the
module by its name in the project directory, whose root has the other cases' sources, so the case writes
`Commanded.x` there, and removes it afterwards, with the `Commanded.xtc` that `xtc run` compiles next to it, or in
`build` when the root has one. VS Code has no command-line build mode.

| ID | Actions | Expected result |
|---|---|---|
| X338 | IntelliJ: write `Commanded.x` at the project root, with a `run` that prints `before`, calls `twice(21)` on line 5, prints `after {n}` and returns `n`. Set a breakpoint on line 11, in `twice`, and Debug an Ecstasy Application configuration for `Commanded` that runs with **xtc command line**. When it stops, look at the call stack. Then Resume Program. VS Code: start a launch of `Commanded` with `"buildMode": "commandLine"`. | IntelliJ runs `xtc run --deduce --debug connect:…,suspend,token=… Commanded` in the project directory, and the program connects to the session. It prints `before` in the Debug console and stops on line 11, in `Commanded.twice`, called from line 5 of `Commanded.run`. Resume prints `after 42`, the program ends with exit code 42, and the session ends with it. VS Code refuses the launch, in a dialog: `Run failed: The xtc command could not run: Request xtc/debugTask failed with message: VS Code runs a debugged program only with Gradle, not in build mode commandLine`, and runs no task. |

### Running and debugging tests in the Test Explorer (X339)

In the embedded build mode the language server runs the tests with xunit in a process of its own, as `xtc test`
does (X340 runs them in Gradle mode), and xunit reports each test as an event of its `json` report, which the
server sends apart from the run's output and which marks it: VS Code's Test Explorer, and IntelliJ's test console,
which a Run or Debug icon in the gutter of each test, and of its module and classes, starts.

| ID | Actions | Expected result |
|---|---|---|
| X339 | VS Code: write `Tested.x`, a module with two tests, `adds` and `fails`, whose assertion on line 10 fails with `one and one are not three`, and a class `Inner` with a test `works` that prints `inside works` on line 17. Open the Test Explorer, then Run All Tests. Set a breakpoint on line 17, put the cursor on the name of `works` and choose **Debug Test at Cursor**; when it stops, Continue. | The Test Explorer lists `Tested`, with `adds`, `fails` and `Inner` under it and `works` under `Inner`. Run All marks `adds` and `works` passed and `fails` failed, with the message `one and one are not three` on line 10 of `Tested.x`; the test output shows `inside works`. The debug session stops on line 17 in `works`; Continue runs it to its end, and `works` is marked passed. IntelliJ: the gutter has a test icon on the lines of `Tested`, `adds`, `fails`, `Inner` and `works`; Run of `Tested`'s icon shows the test console, with `adds` and `works` passed and `fails` failed with its message; the gutter icons of `adds` and `works` turn green, and those of `fails` and `Tested` red; each test goes to its declaration, and `fails` to line 10, where its assertion failed; Debug of `works`' icon stops at the breakpoint, with the test console in the session's Tests tab, and Resume passes `works` alone. |

### Running and debugging tests in Gradle mode (X340)

As X337, this needs `./gradlew xdk:installDist` and `publishLocal` first, and makes its project at the folder root
with `xtc init`, building with the Ecstasy Gradle plugin and XDK from `mavenLocal`. In Gradle mode the tests run with the
project's `testXtc`, which takes them as `--test-class` and `--test-method`, and reports them as events with
`--test-report=json`: VS Code runs it in a process of its own and reads its output, IntelliJ in its test console.

| ID | Actions | Expected result |
|---|---|---|
| X340 | Make the application project `GradleTested` as X337 makes `GradleDebugged`, choose the Gradle build mode, and replace `src/test/x/GradleTestedTest.x` with a class `MathTest` with the tests `adds`, `fails`, whose assertion on line 13 fails with `one and one are not three`, and `works`, which prints `inside works` on line 19. Run the tests of `MathTest` (VS Code: the cursor on its name, **Run Test at Cursor**; IntelliJ: Run of its gutter icon). Set a breakpoint on line 19 and debug `works` (VS Code: **Debug Test at Cursor** on its name; IntelliJ: Debug of its icon); when it stops, continue. | The run runs `./gradlew -q testXtc --module=GradleTestedTest --test-class=MathTest --test-report=json` and marks `adds` and `works` passed and `fails` failed with its message (VS Code: on line 13; IntelliJ: its Jump to Source goes to line 13, and the gutter icons of `adds` and `works` turn green, that of `fails` red). Debug runs `testXtc` with `--test-method=MathTest.works` under the debugger, which stops on line 19; continuing runs `works` to its end, and it passes, alone. |

### A closed member's errors (X341)

With the Project fixtures of X21–X28: `Project.x` open, `Project/Child.x` written to disk and not opened. IntelliJ
pulls diagnostics for open files only, so the plugin asks for the server's workspace report and gives LSP4IJ the
closed files', which LSP4IJ lists in the Problems window's Project Errors with every file's; VS Code's client pulls the
workspace report itself.

| ID | Actions | Expected result |
|---|---|---|
| X341 | Keep Child closed. Change Base's name to `Renamed` in the root without saving; in IntelliJ, configure `Project` as a source module and run **Build** in embedded mode, which builds configured source modules only, and close Child, which the failed Build opens at its first error; then undo, and remove the source module. Change it again, open Child, then undo in the root. Change it once more, close Child, then undo. | Without opening Child: IntelliJ draws `Project/Child.x` red in the Project view and lists Child's errors in the Problems window's Project Errors, without a Build, and VS Code's Problems panel lists them; undo clears them. After the Build, which reports Child's errors too, Project Errors lists each once, also once Child is closed again, and the undo clears them, the Build's included. Opened while broken, Child shows its errors once, and none after the undo, with no red left on the file. Closed while broken, Child is red and listed again, and the undo clears it. |

### xunit tests: stopped, added, errors, skips, reruns, sources, modules and the command line (X342–X349)

As X339, the tests run embedded, with xunit in a process the language server starts, whatever the folder's build
mode, and xunit reports each test as an event of its `json` report. A failed `assert` throws `IllegalState`, so a
test that throws another exception is an error, not a failure: xunit's events say `aborted`, which VS Code's Test
Explorer shows as errored and IntelliJ's test console as an error. The server's `xtc/languageServiceStatus` counts
the embedded runs it still tracks, which is none once every run, and its program, has ended.

| ID | Actions | Expected result |
|---|---|---|
| X342 | Write `Halted.x`, a module with three tests, `one`, `two` and `three`, of which whichever runs first passes, and the next one waits for a future that a timer completes after an hour. Run the module's tests (VS Code: Run All; IntelliJ: Run of the module's icon). Once one test has passed and another has started, look at the results, then Stop the run (VS Code: the Test Explorer's Stop; IntelliJ: the test console's Stop). In IntelliJ, then run the test that waited alone, from its own icon. xunit runs a module's tests one at a time, in an order that is not the source's. | The test that has passed is shown as passed while the next one still runs (IntelliJ: its gutter icon is green too, and the other icons aren't). After Stop the run ends as stopped. The passed test keeps its pass. The one that had started is ended (VS Code: errored, `The test run ended before this test did`; IntelliJ: terminated), the third did not run (VS Code: errored, `This test did not run`; IntelliJ: not run, or no result), and neither has a green icon. The server tracks no embedded run afterwards, so no program of the run is left running. In IntelliJ, the test that is run alone is then its run's first and passes: its icon turns green, and the third test's and the module's stay plain. |
| X343 | Write `Grown.x`, a module with a test `first`, and see it listed. Type a second test, `second`, after `first`, and save. Run `second` (VS Code: **Run Test at Cursor** on its name; IntelliJ: Run of its new gutter icon). | Without a restart, the Test Explorer lists `second` under `Grown` (IntelliJ: the gutter has a test icon on its line). Its run passes it, and only it. |
| X344 | Write `Thrown.x`, a module with a test `fails`, whose assertion on line 5 fails with `one and one are not three`, and a test `throws`, which throws `Unsupported("not written yet")` on line 10. Run the module's tests. | `fails` is a failure, with its message at line 5. `throws` is an error, apart from it (VS Code: errored; IntelliJ: an error in the test console), with `not written yet` at line 10. |
| X345 | Write `Skipped.x`, a module that imports xunit, with a test `runs`, which passes, a test `later` with `@xunit.annotations.Disabled("not on this machine")`, and a test `assumes`, which throws xunit's `PreconditionFailed("no network")`. Run the module's tests. | `runs` passed. `later` is skipped, with `not on this machine`, and `assumes` is skipped, with `no network`; neither is passed or failed. |
| X346 | Write `Rerun.x`, a module with a test `adds`, which passes, and `fails`, whose assertion fails, and a class `Sums` with a test `holds`, which passes, and `alsoFails`, whose assertion fails. Run the module's tests, then rerun the failed ones (VS Code: **Test: Rerun Failed Tests**; IntelliJ: the run console's **Rerun Failed Tests**, which IntelliJ offers on a run's console, not a debug session's). | The first run passes `adds` and `holds` and fails the other two. In IntelliJ the gutter icons of those two, of `Sums` and of the module turn red, those of `adds` and `holds` green. The rerun runs only `fails` and `alsoFails`, which fail again, and neither `adds` nor `holds`. |
| X347 | Write `Located.x`, a module with a test `top` on line 3 and a class `Shelf` with a static class `Drawer` in it, with a test `deep` on line 10, whose assertion on line 11 fails with `two and two are not five`. Run the module's tests, and go to each result's source. | The Test Explorer lists `Located`, `top`, `Shelf`, `Shelf.Drawer` and `Shelf.Drawer.deep`, each test at its declaration's line (IntelliJ: the test console goes to each test's declaration). `deep`'s failure is at line 11. |
| X348 | Write `FirstSuite.x`, a module with tests `one` and `three`, which pass, and `SecondSuite.x`, a module with a test `two`, which passes, and `three`, whose assertion fails with `three and three are not seven`. Run every module's tests (VS Code: Run All; IntelliJ: **Run 'All Ecstasy Tests'**), then, in IntelliJ, the test console's **Rerun Failed Tests**. IntelliJ, Gradle mode, in a Gradle build with the two modules in projects of their own: Run 'All Ecstasy Tests' before the Gradle model is imported (**Refresh Gradle Model**) and after, and after it Rerun Failed Tests. | Every module's tests run and are reported, each as its own module's: `one`, `two` and FirstSuite's `three` passed, SecondSuite's `three` failed with its message; in IntelliJ each test goes to its own module's source, and its gutter icon has its own module's result. The rerun runs only SecondSuite's `three`, which fails again, and nothing of FirstSuite. In Gradle mode, without the model, Run 'All Ecstasy Tests' runs `testXtc` and its console has no Rerun Failed Tests; with it, each project's `testXtc`, and Rerun Failed Tests runs only SecondSuite's project's `testXtc --module=SecondSuite --test-method=three`. |
| X349 | Write `CliTested.x`, a module with a test `adds`, which passes, and `fails`, whose assertion fails with `one and one are not three`. IntelliJ: run an Ecstasy test configuration for `CliTested` with **xtc command line**. VS Code, which has no command-line build mode (X338): run the XDK's `xtc test -I xvm.xunit.report=json CliTested.x` in the folder, as X336 runs the XDK's `xtc`, and Run All in the Test Explorer. | IntelliJ runs `xtc test --deduce` with xunit's `json` report in the run console, which marks `adds` passed and `fails` failed with its message, as an embedded run does. VS Code: the command line's events and the Test Explorer's embedded run agree, `adds` passed and `fails` failed with the same message. |

### Navigation inside an XDK library's source (X350)

A bundled library's source that navigation opens is a read-only copy, which both editors show as the server's
`ecstasy-library` content. With **Compile an XDK library as a whole** on, as it is by default (IntelliJ's
Ecstasy › Server Runtime and Logs page; VS Code's `xtc.server.compileLibraries`), the server compiles the copy with every source
of its library, which takes some 10 seconds for `ecstasy` when its first source opens, so that every name in it goes
to its declaration. The compile needs a server heap of at least 1 GB, which the server's default heap is on a machine
with 4 GB or more; with a smaller heap, or the setting off, the copy compiles on its own, where only its imports and
type names go anywhere, and the server logs why, once.

| ID | Actions | Expected result |
|---|---|---|
| X350 | Write `LibraryNavigation.x` in the open folder, a module with `String echo(String text) = text;` and `class Shelf implements Closeable { @Override void close(Exception? cause = Null) {} }` and `void shut(Closeable open) { open.close(); }`. Go to Definition on its first `String`. In `ecstasy/text/String.x`, which opens, Go to Definition on `add` in `buffer.add(transform(ch));`, in the body of `map`, and hover it. Back in the module, Go to Definition on `Closeable`; in `ecstasy/Closeable.x`, which opens, Go to Implementation on `Closeable` and on `close` in `void close(`, show the Type Hierarchy of `Closeable` and its subtypes, find the references of `Closeable`, and show the Call Hierarchy of `close`. | `String.x` opens read-only at `const String`. Go to Definition on `add` opens `ecstasy/text/StringBuffer.x` at `add` in `StringBuffer add(Char v)`, the method another source of the library declares, and the hover shows `StringBuffer add(Char v)`. Go to Implementation goes to `Shelf`, and to its `close`; the type hierarchy has `Shelf` and the library's own subtypes, as `ResourceProvider`, below `Closeable`. The references are the library's own, as in `ecstasy/io/Reader.x`, and the module's two, in `Shelf` and `shut`; the callers of `close` include `shut`. |

### Gradle's run settings in embedded runs (X351)

Where a project's Gradle model is imported, an embedded run takes what the module's Gradle project's `xtcRun` runs it
with: the method and the arguments of its `module { ... }` for the module, where the run configuration gives none, and
its JVM options, for the execution worker that runs it; a run of tests takes `xtcTest`'s JVM options. The run's output
says, ahead of the program's, what it took, but for the defaults, and which JVM options it left out: a class path or
main class of their own, a Java debugger's agent, options that print and exit, and argument and option files. Where the
project asks for the JIT (`jit = true`), it says that the run is on the interpreter, which every embedded run uses. No
program that the runner runs sees a system property, so the case reads the output; the language server's tests read
the worker's command line as the server builds it.

| ID | Actions | Expected result |
|---|---|---|
| X351 | Write `GradleRuns.x`, a module whose `run` and `greet` print their name, the number of their arguments and the first. Write the Gradle model of a project `:app` whose `xtcRun` runs `GradleRuns` with `greet` and `hello world`, with the JVM options `-Dxtc.gradle.origin=playbook` and `-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=5005`, and with `jit = true`, as `.gradle/xtc/lsp-model.json`, and use it, with no explicit modules. Run `GradleRuns` embedded without arguments (IntelliJ: an Ecstasy Application configuration with no method or arguments; VS Code: an `xtc` task), then with the argument `own`. | The client hears that `GradleRuns` is in `:app`. The first run prints `From Gradle project :app's xtcRun: method greet, arguments [hello world], JVM options [-Dxtc.gradle.origin=playbook].`, then `Left out of Gradle project :app's xtcRun JVM options: -agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=5005 (a Java debugger's agent would hold the run's JVM; Debug debugs the program).`, then `This run uses the interpreter, although Gradle project :app's xtcRun sets jit = true: embedded runs cannot use the JIT. Gradle mode can, but not under the debugger.`, then `greet 1:hello world`, and ends with exit code 0: the worker did not wait for a Java debugger. The second prints `From Gradle project :app's xtcRun: method greet, JVM options [-Dxtc.gradle.origin=playbook].` and `greet 1:own`: its own argument wins, and the method is still Gradle's. |

### A loop's label (X352)

A label names a loop or a block for its `break` and `continue`, and for its variable, as `Loop.first`. It is a
declaration of its own, which hover, highlights, Find References, Go to Definition and a rename reach, and a rename
is refused where the new name would hide another from the code in the label's scope.

| ID | Actions | Expected result |
|---|---|---|
| X352 | Write `Labels.x`, a module with a property `span` and a method whose `for` loop is labeled `Loop`, reads `Loop.first` and `span.first`, and has a `continue Loop` and a `break Loop`. Hover `Loop` in `Loop.first`; on the label's declaration, highlight its uses and Find References; Go to Definition from `break Loop`. Rename the label to `span`, then to `Each`. | The hover shows `Label Loop`. The highlights and the references are the declaration and its three uses, exactly. Go to Definition goes to the declaration. The rename to `span` is refused: the loop's `span.first` would read the label's variable. The rename to `Each` changes all four, and the module compiles. |

### A parameter of a constructor with a finally block (X353)

The compiler compiles a constructor's `finally` block as a method of its own over the constructor's parameters. A
parameter is still one declaration, whose uses in the body, in the block and in a named argument of a call of the
constructor each reach it.

| ID | Actions | Expected result |
|---|---|---|
| X353 | Write `Finals.x`, a module with a class `Holder` whose constructor `construct(Int[] keys, Boolean inPlace = False)` reads `inPlace` in its body and in its `finally` block, and a method that calls `new Holder([1], inPlace=True)`. Find References on `inPlace` in the body, and rename it there to `fresh`; restore the source, and do the same from the named argument `inPlace=True`. | From either, the references are the declaration, the body's use, the block's and the named argument, exactly, and the rename changes all four; the module compiles. |

### Automatic build mode (X354)

The automatic build mode builds and runs with Gradle in a folder (VS Code) or project (IntelliJ) that has a Gradle
build, and with the embedded compiler in one that has none, as the build's files are when Build or Run starts.

| ID | Actions | Expected result |
|---|---|---|
| X354 | As in X288, write a Gradle build at the root, whose wrapper records what it is asked to do, and `AutoModes.x` (IntelliJ: make the project `AutoModes` as X288 makes `BuildModes`). Choose **Automatic** (VS Code **Ecstasy: Select Build Mode**; IntelliJ **Tools › Select Ecstasy Build Mode** in the module's editor), Build, then Run AutoModes. Delete the root's `settings.gradle.kts` (IntelliJ: the project's `build.gradle.kts` and `settings.gradle.kts`), and Run AutoModes again. | Beside the Gradle build, VS Code's status bar shows **Gradle build**; Build calls `./gradlew build` (IntelliJ: Build Project runs the imported Gradle build's `compileXtc` and `compileTestXtc`) and Run calls `./gradlew -q runXtc --module=AutoModes`. Without it, Run uses the embedded compiler, prints `run embedded`, and Gradle runs nothing more. |

### Tests that don't show (X355)

As the user guide's *When tests don't show or don't run* says: a test module that doesn't compile shows no tests, its
errors are in Problems; and a test module whose dependency has errors shows none either, and says `Dependencies
unavailable`. Each shows its tests once the error is fixed. A module that doesn't parse has no tests; one with only a
type error still lists them, as its structure declares them.

| ID | Actions | Expected result |
|---|---|---|
| X355 | Write and configure `Fine.x`, a module with a test `works`; `Untestable.x`, a module with a test `adds` and the syntax error `Int broken( = 1;`; `Shelf.x`, a module whose `count()` returns `"none"` as an `Int`; and `ShelfTest.x`, a module that imports `Shelf` and tests it with `counts`. Open `Untestable.x` and `ShelfTest.x`, and list the tests (VS Code: the Test Explorer's Refresh; IntelliJ: the gutter). Fix `Untestable.x`'s error, and `Shelf.x`'s. | `Untestable.x` has its error, and `ShelfTest.x` the diagnostic `Dependencies unavailable: Shelf`. `Fine/works` is listed, but not `Untestable/adds` or `ShelfTest/counts` (IntelliJ: they are not in the server's `xtc/tests`, which the gutter icons are drawn from). Once both are fixed, both are listed, and IntelliJ's gutter shows `adds`'s and `counts`'s icons. |

### The XDK's declarations in Go to Symbol (X356)

Go to Symbol in Workspace (VS Code **Ctrl+T**; IntelliJ **Navigate › Symbol**, Ctrl+Alt+Shift+N) finds a class,
method or property by name, the XDK's too, as the user guide's Navigation says, and opens it in the library's
read-only source.

| ID | Actions | Expected result |
|---|---|---|
| X356 | Write `Symbols.x`, a module whose method takes a `Map`. Go to Symbol `getOrDefault`, and open the item. Then Go to Symbol `Map.getOrDefault`. | One item is `getOrDefault` in `ecstasy/maps/Map.x`, which opens read-only (VS Code: the server's `ecstasy-library` content) with `Value getOrDefault(Key key` in it. The server names its container `ecstasy:maps.Map`, which VS Code shows beside the name and IntelliJ doesn't yet (UP112). `Map.getOrDefault` finds the same item; IntelliJ's popup lists only the items whose file's path matches `Map`, which this one's does (UP113). |

### Organize Imports (X357)

Organize Imports (VS Code **Shift+Alt+O**; IntelliJ **Optimize Imports**, Ctrl+Alt+O) removes the imports that nothing
uses and sorts the rest, in one edit.

| ID | Actions | Expected result |
|---|---|---|
| X357 | Write `Imports.x`, a module that imports `ecstasy.collections.NaturalHasher`, `ecstasy.collections.ReverseList` and `ecstasy.collections.CaseInsensitive`, in that order, and uses the first and the last. Organize Imports. | One Organize Imports action is offered (VS Code); it leaves `CaseInsensitive` and `NaturalHasher`, in that order, without `ReverseList`, and the module compiles. |

### The XDK's documentation (X358)

Hover a name of the XDK, or ask for its documentation (VS Code **Ctrl+K Ctrl+I**; IntelliJ **Quick Documentation**,
Ctrl+Q), for its declaration and its doc comment, from the XDK's sources.

| ID | Actions | Expected result |
|---|---|---|
| X358 | Write `Documented.x`, a module with `String echo(String text) = text;` and a method that calls `map.getOrDefault("a", 0)` on a `Map<String, Int>`. Hover the first `String`, then `getOrDefault`. | `String`'s hover has its doc comment, `String is a well-known, immutable data type for holding textual information.`; `getOrDefault`'s has Map's, `Obtain the value associated with the specified key, ...`. |

### A named argument of an XDK method (X359)

A named argument of a method that another module declares, the XDK's too, goes to its parameter in that module's
source: for a bundled library, its read-only source.

| ID | Actions | Expected result |
|---|---|---|
| X359 | Write `Frozen.x`, a module with `Int[] frozen(Int[] values) = values.freeze(inPlace=True);`. Go to Definition on `inPlace`. | It goes to `inPlace` in `freeze(Boolean inPlace` of `ecstasy/collections/Array.x`, which opens read-only (VS Code: the server's `ecstasy-library` content), at the parameter. |

### A method's type parameter named in a lambda (X360)

A lambda that names a formal type of the method around it has a type parameter of its own for it, which no source
declares; its name is still the method's type parameter, for Go to Definition, Find References, highlights and
hover.

| ID | Actions | Expected result |
|---|---|---|
| X360 | Write `Lambdas.x`, a module with a class `Box<Element>` whose method `<To extends Number> To[] convert(...)` has the lambda `n -> n.toInt64().as(To)`, and a `new To[]` outside any lambda. On `To` in the lambda, Go to Definition, Find References and highlight its uses, and hover it and the `To` of `new To[]`. | Go to Definition goes to `To` in `<To extends`. The references and the highlights are each `To` of the module, exactly, in and out of the lambdas. The hover names `To`, and is the one of `new To[]`. |

### Formatting from .editorconfig, formatter markers and comment reflow (X361–X365)

The compiler formatter reads a file's `.editorconfig` files at each format, from the file's folder up to one with
`root = true`, and what they set for it wins over the editor's settings: `indent_size`, `max_line_length`,
`trim_trailing_whitespace`, IntelliJ's `ij_formatter_tags_enabled`, and `end_of_line`, which both editors apply from the
server's `xtc/endOfLine` as a formatting edit cannot change a document's line endings. The formatter follows them only
while the editor's EditorConfig support is on: IntelliJ's Code Style › General › Enable EditorConfig support, VS Code's
`xtc.formatting.editorConfig`. Each case writes its own `.editorconfig`, with
`root = true`, beside its file, and removes it afterwards, with the editor settings it changed. Section 13 has the
formatter's other checks.

| ID | Actions | Expected result |
|---|---|---|
| X361 | Write `Configured.x`, an unindented module whose `run` returns three strings concatenated, and beside it an `.editorconfig` with `root = true` and, for `[*.x]`, `indent_size = 2` and `max_line_length = 60`, with the editor's own indentation 4 and margin 120. Format it (IntelliJ: Reformat Code; VS Code: Format Document). Undo, add `indent_style = tab` and `tab_width = 3` to the section and a later `[*.x]` section with `indent_size = unset` and `max_line_length = unset`, and format again. Undo, write the first file again, turn off EditorConfig support (IntelliJ: Settings › Editor › Code Style › General › Enable EditorConfig support; VS Code: `xtc.formatting.editorConfig`), format again, and turn it back on. | With the file's values the module indents by 2, and the concatenation wraps after each `+` at the 60-column margin, its continuation lines at 12. With `unset`, `indent_size` is gone, so `indent_style = tab` indents by its tab width, one tab a level, where an ignored value would leave the editor's 4 columns, a tab and a space; and the margin is the editor's 120 again, so the line stays whole. With EditorConfig support off, the module indents by 4 spaces and the line stays whole, as the editor's settings say. |
| X362 | Write `Markers.x`, with `// @formatter:off` and `// @formatter:on` comments around an array whose second line is aligned with its first element and an unindented `Int kept = 2;`, and an unindented `Int value = 1;` after them. With the markers off (IntelliJ: Code Style › General › Formatter › Turn formatter on/off with markers in code comments, on by default; VS Code: `xtc.formatting.formatterTagsEnabled`, off by default), format. Undo, turn them on and format again. Undo, delete the `;` of both declarations and type it again, first in `Int kept = 2`, then in `Int value = 1`. Turn the markers off, write an `.editorconfig` with `ij_formatter_tags_enabled = true` for `[*.x]`, and format once more. | With the markers off everywhere, every line is indented, the array's second line by the continuation indent. With them on, the lines from the off comment through the on comment stay as they are, the array's alignment and the unindented `Int kept = 2;` included, and `Int value = 1;` is indented by 4. Typed, `;` leaves `Int kept = 2;` where it is and indents `Int value = 1;`. With the markers on in `.editorconfig` only, the format is the same as with them on. |
| X363 | Write `Reflow.x`, a module whose method's doc comment has a paragraph longer than the 120-column margin, a two-line `@param first`, a `@param second` and an indented code line longer than the margin. Format with wrapping of comments off; then turn it on (IntelliJ: Code Style › Ecstasy › Wrapping and Braces › Comments › Wrap at right margin; VS Code: `xtc.formatting.wrapComments`) and format again, twice. | Off, the comment stays as it is. On, the paragraph is refilled at the margin, its last words on a line of their own, and the `@param` lines and the code line stay as they are, the code line past the margin too. The second format changes nothing. |
| X364 | Write `Endings.x`, an unindented module with LF line endings, and beside it an `.editorconfig` with `end_of_line = crlf` for `[*.x]`. Format it (IntelliJ: Reformat Code; VS Code: Format Document). | The module is indented and its lines end in CRLF (the status bar shows **CRLF**); the server answers `crlf` to `xtc/endOfLine`. IntelliJ converts the file as **File › File Properties › Line Separators** does, which saves it with CRLF line endings, and Undo still undoes the format; its own EditorConfig support gives the separator to new files only. As with that action, a file whose separator, as IntelliJ detected it (the status bar's), is already the one asked for keeps its line endings, mixed ones too, and a file that the action would not convert, such as a read-only one, is not converted. |
| X365 | Write `Trailing.x`, an unindented module whose lines end in spaces and a tab, and beside it an `.editorconfig` with `trim_trailing_whitespace = true` for `[*.x]`. Format. VS Code: undo, turn `files.trimTrailingWhitespace` on, so that VS Code asks the formatter to trim, take the property out of the file, and format again. Undo, set it to `false`, and format again. | With `true` the lines are indented and their trailing whitespace is gone. In VS Code, without the property, with VS Code asking, it is gone too. With `false` the lines are indented and keep it, also where VS Code asks to trim it; IntelliJ never asks. |

### A folder on another XDK (X366)

As the user guide's *When builds and runs use Gradle whatever the mode* says, a project whose Gradle build compiles and
runs it with another XDK than the bundled one builds and runs with Gradle, whatever the mode, once its Gradle model is
imported, and the editors say why. VS Code does so per folder; IntelliJ, with one language server per project, for the
whole project, so in IntelliJ the build on the other XDK is a project of its own, open beside the one on the bundled XDK
in the same IDE. The case makes both XDKs from the one that `xdk:installDist` put in `xdk/build/install/xdk`, so it needs
`./gradlew xdk:installDist publishLocal` first, as X303 does; the Gradle builds take the Ecstasy Gradle plugin from mavenLocal.
Manual mode switching is row 18a.14 in [section 18a](#18a-embedded-build-and-run).

| ID | Actions | Expected result |
|---|---|---|
| X366 | Make the other XDK: this tree's XDK, as `xdk/build/install/xdk` has it, zipped as the distribution archive that `publishLocal` publishes, with a file more in its `javatools.jar`, as `org.xtclang:xdk:0.9.0` in a Maven repository of its own, which gets this tree's XDK too, as this tree's version. Write two Gradle builds that apply the Ecstasy Gradle plugin from mavenLocal, each with a module that prints its name: `OtherXdk`, whose `xdkDistribution` is `org.xtclang:xdk:0.9.0` from that repository, and `BundledXdk`, on this tree's XDK. VS Code: open both as folders of the window, with no build mode chosen, and import each one's model (**Ecstasy: Refresh Gradle Compiler Model**). Open each module and look at the status bar item and its tooltip; open **Ecstasy: Select Build Mode** for `OtherXdk`; then Build and Run each module. IntelliJ: with the embedded compiler chosen, write `BundledXdk` at the project root and import its model (**Refresh Gradle Model** on the Compiler page); open `OtherXdk` as a project of its own beside it (**File › Open**, in a new window), load its Gradle build (**Load Gradle Project**) and import its model; look at the notice, the Build and Run page and **Select Ecstasy Build Mode** in its window; Build Project and Run `BundledXdk`, then `OtherXdk`. | VS Code: a notice says that the folder `OtherXdk` builds with XDK 0.9.0, not the bundled XDK, each XDK with the first ten digits of its commit and its branch, as `XDK 0.9.0 (c459577e98, master)`: the other XDK has those of this tree's installed `javatools.jar`. With its module open the status bar shows **Gradle build**, whose tooltip says why, and the picker's embedded compiler says it is not available there, and why; Build and Run go through its Gradle build and end with exit code 0, the build extracted the other XDK, and the Run's task terminal shows `OtherXdk runs with Gradle` after its command line. `BundledXdk` has no reason: its status bar shows **Embedded build**, and its Build and Run use the embedded compiler, which prints `BundledXdk runs embedded`. IntelliJ: once `OtherXdk`'s model is imported, a notice in its window says that the project builds with XDK 0.9.0, not the bundled XDK, each with its commit and branch, so Build, Run and Debug use Gradle; the page's Embedded compiler is disabled, with that reason, and the popup's is not available, saying why. `BundledXdk`'s project has no reason, and its Build Project and Run use the embedded compiler, which prints `BundledXdk runs embedded`. `OtherXdk`'s Build Project runs its Gradle build's `classes`, whose `compileXtc` compiles the module (the Build window shows the Gradle tasks), and its Run calls the wrapper's `runXtc`, which prints `OtherXdk runs with Gradle`. In both, the server's status lists the folder in `gradleFolders` with that reason. VS Code gives the notice once a session for each folder while it is in the window, and again for a folder that comes into the window again; IntelliJ once a session for each project, and `OtherXdk`'s project is a new one. |

### A coding agent in the editor (X367)

The checks of each tool, and of agents outside the editors, are in [Coding agents](#coding-agents).

| ID | Actions | Expected result |
|---|---|---|
| X367 | Open `AgentTools.x` and give an agent the editor's tools ([setup](#set-up-an-agent)). Type `cuont` for `count` without saving, and ask for the module's errors. Correct it to `count + 2`, still not saved, and ask to rename `total` to `sum`. Have the agent write `cuont` to the file on disk, and ask for the errors again. Undo that and ask to run the module; in IntelliJ, choose Deny at the question, then ask again and choose Allow. Then turn the `explore` group off, and on again, and ask for the module's members. | The agent names the error that is not saved, and the file on disk stays as it was. The rename keeps what was typed, is on disk and shows in the editor. The error written to disk is reported, and the editor shows the new text. The IDE asks before the program runs: refused, it does not run, and allowed, it prints `total is 3`. `xtc_members` is there from the start, and `xtc_debug` is not; `xtc_members` goes and comes back with its group, with no restart. |

### 7a. Compiler Adapter Specifics

These checks need the compiler adapter.

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 7a.1 | No external XDK | Unset `XDK_HOME`, restart the server, open a complete module | Real compiler diagnostics; correcting the source clears them |
| 7a.2 | Invalid external XDK | Set `XDK_HOME` to a nonexistent directory, restart and edit the file | The bundled libraries still supply compiler analysis |
| 7a.3 | Cold start | Watch the log on the first `.x` file opened in a session | Compare the first and subsequent `EmbeddingSupport.compileModule` durations in the server trace, including queue wait separately. Workspace diagnostics may compile before the first editor request; a first editor compile is not necessarily cold |
| 7a.4 | Steady state | Edit the same file ten times, watching `compiled in` | Settles to tens of milliseconds. A number that keeps climbing means something is accumulating - compare `footprint` across the run |
| 7a.5 | Queue depth and contents | Type quickly across two or three open files | In the execution trace, inspect `queueSize` and FIFO `queuedJobs`, plus `debouncingJobs` and `runningJobs`. Job IDs, operation names and URIs show what is waiting and running; `waitMs` and `runMs` separate delay from execution. |
| 7a.6 | Superseded edit | Type continuously for several seconds without pausing | Log shows `superseded before it started, skipped` or `superseded after ..., abandoned`. No diagnostics are published for text that has already been replaced - a squiggle under an identifier you have finished typing is the failure this prevents |
| 7a.7 | Memory over a session | Leave the server up, edit for a while, watch the heap figures (`heap ... -> ...`) on each `compile:` line | Normal allocation/GC produces a sawtooth. Record sustained growth across repeated collections or after closing files; a single increasing sequence is not proof of retained compiler state. |
| 7a.8 | A diagnostic no other adapter can find | See the duplicate-annotation file below | One `WARNING VERIFY-75`, the annotation is ignored |
| 7a.9 | A file that has gone badly wrong | Paste a hundred lines of non-Ecstasy text into a `.x` file, or the playbook's 600 declarations of unresolvable types | Each error is reported once, and the report stops at the compiler's budget of 512 serious errors (`ErrorListener.DEFAULT_MAX_ERRORS`) rather than growing with the file; none is an internal compiler failure (EMB-5) |
| 7a.10 | References follow meaning, not spelling | Two classes each with a property `x`; Shift+F12 on one | Only that class's `x`. A text search cannot do this, and neither can a grammar |

| 7a.11 | Definition of a method call | F12 on `p.sum()` | Jumps to `sum`'s declaration. The name in a call resolves to nothing by itself - which method it is depends on the target and the arguments - so this is the compiler's answer, not a name match |
| 7a.12 | Definition of something from the core library | F12 on `Int` or `Console` | Nothing happens. It resolves perfectly well and this document has nowhere to point at; jumping to another mention of `Int` in the same file would be worse than doing nothing |
| 7a.13 | Hover shows a type | Hover over a variable in an expression | The declaration, and the type the compiler decided. On a document that does not compile the type may be absent - an expression only has one once it has been validated |
| 7a.14 | Compiler completion and call hints | Run X6–X19 in [B](#b-typed-and-scope-aware-completion) and [C](#c-selected-signatures-and-incomplete-call-candidates) | Accessible members, visible scope and applicable call candidates come from compiler validation; completing the expression clears normal diagnostics. |

Execution trace files are `~/.xtc/logs/lsp/server-<pid>-<process-start>/lsp-trace-<pid>-<process-start>.jsonl`; native IntelliJ runs
save them in `run-*/server-trace/`. They include compiler queue counts and lists, javatools phase
and API timings, process/thread IDs, and server request-to-reply latency. Use the
[trace guide](../lsp-server/README.md#compiler-queue-and-api-timing) for field meanings and controls.

**7a.8 - the duplicate annotation.** This is the case worth keeping, because it is invisible
everywhere else. No grammar can find it: it needs the compiler to lay `Derived` over `Base` and
notice the annotation was already there.

```xtc
module DupAnno {
    class Base {
        @Atomic Int x = 1;
    }
    class Derived extends Base {
        @Atomic @Override Int x = 2;     // VERIFY-75: duplicates the base property's annotation
    }
}
```

Expected: `WARNING VERIFY-75`, naming the annotation, the property and the derived class, and
saying the annotation on the derived property is ignored.

> Exactly one warning, not two. The compiler reports this one twice internally - once when the
> type is laid out, once when a later stage asks for the same type again - and the adapter
> collects through an `ErrorList`, which is what filters the repeat. Two identical warnings in the
> Problems panel means that filtering has been lost.

---

## Editor features by area

These checks cover the editors' features one area at a time, on the small module below, with the
compiler adapter; the [appendix](#appendix-features-by-adapter) says what the Tree-sitter and mock
adapters do instead. Save it as `TestModule.x`:

```xtc
module TestModule {
    class Person {
        String name;
        Int age;

        String getName() {
            return name;
        }

        void setAge(Int newAge) {
            age = newAge;
        }
    }

    interface Greeter {
        void greet();
    }

    service UserService {
        Person createUser(String name) {
            return new Person();
        }
    }
}
```

### Compiler module sessions and hierarchy

With the compiler backend, create `Project.x` containing `module Project { class Base {} }` and
`Project/Child.x` containing `class Child extends Base {}`.

| Check | Action | Expected |
|---|---|---|
| Member diagnostics | Open Child.x; change Base to Missing in its extends clause | A compiler diagnostic points into Child.x, with no generic internal error on Project.x. |
| Sibling invalidation | Restore Child.x; rename Base in the open Project.x buffer | Child.x is reanalyzed and its diagnostic updates even without an edit there. |
| Unsaved member | Open a new `Project/pkg/Added.x` buffer containing `class Added extends Base {}` | It joins the module without being saved; no temporary source files appear on disk. |
| Cross-file navigation | Navigate from Base in Child.x; find references on the Base declaration | Definition points into Project.x; references include Child.x. Highlights remain document-local. |
| Hierarchy | Prepare hierarchy on Base and expand its subtypes; inspect Child's supertype | Child and Base point to their own files. A generic parent retains its type arguments. |
| Close overlay | Introduce an error in Child.x, then discard and close its buffer while Project.x stays open | The disk version replaces the overlay; obsolete diagnostics clear. |
| Membership | Create an invalid member on disk, then delete it | File notifications refresh the module and clear the deleted file's diagnostics. |
| Broken syntax | Remove a member's closing brace, then restore it | Current outlines/folding remain available, including sibling files. Semantic navigation clears until correction. |
| Incomplete statement | Type `console.` inside a method and remove the closing braces | The method/module outline and enclosing selection ranges survive; compiler diagnostics remain, and no semantic definition is invented for the broken expression. |

The [scenarios](#scenarios) cover dependency source navigation and implementation lookup.

### 1. Syntax Highlighting (TextMate)

**Provider:** TextMate grammar (NOT tree-sitter or LSP)

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 1.1 | Keywords | Look at `module`, `class`, `interface`, `service`, `return` | Different color from identifiers |
| 1.2 | Types | Look at `String`, `Int`, `Person` | Type color |
| 1.3 | Strings | Add `"hello"` literal | String color |
| 1.4 | Comments | Add `// comment` and `/* block */` | Comment color |
| 1.5 | Numbers | Add `42`, `3.14` | Number color |
| 1.6 | Editor color scheme sanity | Open a `.x` file in IntelliJ | Editor background matches the active theme (not a solid white fallback) |
| 1.7 | TextMate + semantic token layering | Open a `.x` file with types, methods, and annotations | Base TextMate colors remain sane; semantic tokens refine symbols instead of washing out the theme |

Semantic tokens ([19](#19-semantic-tokens)) refine these colors; TextMate stays the lexical layer.

---

### 2. Hover Information

**LSP Method:** `textDocument/hover`

**How to trigger:**
- *IntelliJ:* Hover mouse over a symbol (or Ctrl+Q for Quick Documentation)
- *VS Code:* Hover mouse over a symbol

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 2.1 | Class hover | Hover over `Person` in declaration | Shows `class Person` |
| 2.2 | Method hover | Hover over `getName` | Shows `method getName` |
| 2.3 | Property hover | Hover over `name` property | Shows `property name` |
| 2.4 | Interface hover | Hover over `Greeter` | Shows `interface Greeter` |
| 2.5 | Service hover | Hover over `UserService` | Shows `service UserService` |

---

### 3. Code Completion

**LSP Method:** `textDocument/completion`

**How to trigger:**
- *IntelliJ:* Ctrl+Space (Basic Completion), or type and wait for auto-popup
- *VS Code:* Ctrl+Space, or type and wait for auto-popup

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 3.1 | Keyword completion | Type `cla` + Ctrl+Space | `class` is offered |
| 3.2 | Type completion | Type `Str` + Ctrl+Space | `String` is offered |
| 3.3 | Document symbols | Type `Per` + Ctrl+Space | `Person` is offered |
| 3.4 | Built-in types | Type `Int` + Ctrl+Space | `Int` is offered |
| 3.5 | After dot (member) | Type `person.` + Ctrl+Space, with `person` a `Person` | `Person`'s members, such as `name` and `getName` |
| 3.6 | Context filtering | Invoke completion inside a method, then at class level | Inside the method its locals and parameters are offered; at class level they are not |
| 3.7 | Module-level `@Inject` in body | Module: `@Inject Console console;`. Inside `void run() { co<Ctrl+Space> }` | `console` is offered |
| 3.8 | Function-local variable | Inside method: `String greeting = "hi"; gr<Ctrl+Space>` | `greeting` is offered |
| 3.9 | Method parameter | Inside `Int square(Int amount) { am<Ctrl+Space> }` | `amount` is offered |
| 3.10 | Class member from method body | Inside class with `Int total;` and a method, type `to<Ctrl+Space>` in the method body | `total` is offered |
| 3.11 | Order | Type `<Ctrl+Space>` inside a method with locals and parameters, of a class with members | Locals and parameters first, then properties, methods, types, modules, values and keywords |

---

### 4. Go to Definition

**LSP Method:** `textDocument/definition`

**How to trigger:**
- *IntelliJ:* Ctrl+Click on a symbol, or Ctrl+B, or F12
- *VS Code:* Ctrl+Click on a symbol, or F12

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 4.1 | Class reference | Ctrl+Click `Person` in return type | Jumps to `class Person` |
| 4.2 | Method reference | Ctrl+Click `getName` call | Jumps to method |
| 4.3 | Property reference | Ctrl+Click `name` in `return name;` | Jumps to property |
| 4.4 | Cross-file type | Ctrl+Click on a type defined in another file | Jumps to definition in other file |
| 4.5 | Method parameter | Ctrl+Click on a parameter usage inside its method body | Jumps to the parameter declaration in the signature, NOT to any same-named workspace symbol |
| 4.6 | Function-local variable | Method declaring `String s = "hello";` and using `s` later. Ctrl+Click on `s` | Jumps to the local declaration, NOT to any same-named class field or workspace symbol |
| 4.7 | Local shadowing class member | Class with `Boolean whitespace;`. Method declaring `function Boolean(Char) whitespace = ...;` and using `whitespace(test)`. Ctrl+Click on the `whitespace` call | Jumps to the local function-typed variable, NOT to the class field |
| 4.8 | Inner block shadows outer | `void run() { Int x = 1; if (cond) { Int x = 2; x.toString(); } }`. Ctrl+Click on the inner `x` | Jumps to the inner-block declaration, NOT the outer one |
| 4.9 | Forward reference not resolved | Method body where a usage of `name` precedes a local declaration of `name`. Ctrl+Click on the usage | Resolves to module-level / outer-scope / workspace `name`, NOT the forward-declared local |
| 4.10 | Doc-commented target | Ctrl+Click on a class/method/property preceded by a `/** ... */` doc comment | Cursor lands on the declaration line (e.g. `class Foo {`), NOT on the `/**` opener |

---

### 5. Find References

**LSP Method:** `textDocument/references`

**How to trigger:**
- *IntelliJ:* Alt+F7 (Find Usages), or right-click → Find Usages, or Shift+F12
- *VS Code:* Shift+F12, or right-click → Find All References

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 5.1 | Find class usages | Right-click `Person` → Find Usages / Find All References | Its declaration and every use |
| 5.2 | Find method usages | Right-click `getName` → Find Usages / Find All References | Its declaration and every call |
| 5.3 | Find property usages | Right-click `name` → Find Usages / Find All References | The property's declaration and uses, not other names spelled `name` |

---

### 6. Document Structure / Outline

**LSP Method:** `textDocument/documentSymbol`

**How to trigger:**
- *IntelliJ:* Alt+7 (Structure tool window), Ctrl+F12 (File Structure popup)
- *VS Code:* Ctrl+Shift+O (Go to Symbol in File), or Outline panel in sidebar

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 6.1 | Structure view | IntelliJ: Alt+7; VS Code: Outline panel | Hierarchical outline |
| 6.2 | File structure popup | IntelliJ: Ctrl+F12; VS Code: Ctrl+Shift+O | Popup with all symbols |
| 6.3 | Breadcrumbs | Look at editor top (VS Code) or bottom (IntelliJ) | `TestModule > Person > getName` |
| 6.5 | Outline of a file with errors | Give a non-void method a bare `return;`, then Alt+7 / Outline | `COMPILER-41: Return is supposed to be non-void.`, and the outline still lists every declaration. A structure view that empties out on a typo is the bug this guards |

---

### 7. Diagnostics / Error Detection

**LSP Method:** `textDocument/publishDiagnostics`

**How to trigger:** Diagnostics appear automatically as you type (push-based).
- *IntelliJ:* Red/yellow squiggly underlines; Alt+Enter for quick fixes; F2 to jump to next error
- *VS Code:* Red/yellow squiggly underlines; Ctrl+Shift+M (Problems panel); F8 to jump to next error

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 7.1 | Syntax error (missing brace) | Delete a `}` | A parser error with the compiler's code |
| 7.2 | Unmatched braces | Add `{` without `}` | A parser error |
| 7.3 | Semantic error (undefined var) | `Int y = x + 1;` with no `x` in scope | `COMPILER-38: Name "x" is unresolvable.` |
| 7.4 | Module-level property getter parses cleanly | At module scope (outside any class) write `Int val2.get() = 43;`, then the same inside a class body | No diagnostic |
| 7.5 | Package-level property getter parses cleanly | Inside `package util { Int answer.get() = 42; }` | No diagnostic |
| 7.6 | Type error | `String s = 1;` | `COMPILER-43: Type mismatch: "String" expected, "IntLiteral" found.` |
| 7.7 | Wrong argument count | Call a one-argument method with two | `COMPILER-56: Could not find a matching method or function "f" ...`: the compiler reports no *matching* method rather than a count |
| 7.8 | Codes are the compiler's | Any of 7.1–7.7 | The code shown is the one `xtc build` prints for the same file: `PARSER-*`, `COMPILER-*`, `VERIFY-*` |

The diagnostics are the ones `xtc build` prints for the same file, at the same spans. A difference is a
bug either way: the two are the same compiler.

---

### 8. Document Highlight

**LSP Method:** `textDocument/documentHighlight`

**How to trigger:**
- *IntelliJ:* Click on any identifier — other occurrences highlight automatically
- *VS Code:* Click on any identifier — other occurrences highlight automatically

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 8.1 | Class highlight | Click on `Person` | All `Person` occurrences highlighted |
| 8.2 | Property highlight | Click on `name` | All `name` occurrences highlighted |
| 8.3 | Method highlight | Click on `getName` | All `getName` occurrences highlighted |
| 8.4 | No highlight on whitespace | Click on empty space | No highlights |
| 8.5 | Declaration | Click on `x` in `Int x = 42;` | The declaration and its uses are highlighted; the declaration as text, not as a write |
| 8.6 | Read highlight | Click on `x` in `return x;` | The use is highlighted as a read |
| 8.7 | Assignment write | Click on `age` in `age = newAge;` | The assignment's target is highlighted as a write |

---

### 9. Selection Ranges (Smart Select)

**LSP Method:** `textDocument/selectionRange`

**How to trigger:**
- *IntelliJ:* Ctrl+W (Expand) / Ctrl+Shift+W (Shrink)
- *VS Code:* Shift+Alt+Right (Expand) / Shift+Alt+Left (Shrink)

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 9.1 | Expand from identifier | Place cursor on `name`, expand | Selects `name`, then `String name`, the class body, the class and the module |
| 9.2 | Expand from method body | Place cursor inside `return name;`, expand | Selects the statement, the method body, the method and the class |
| 9.3 | Shrink back | After expanding, shrink | Reverses the chain |

---

### 10. Folding Ranges

**LSP Method:** `textDocument/foldingRange`

**How to trigger:**
- *IntelliJ:* Click the fold/unfold arrows in the editor gutter (left margin); Ctrl+Shift+Minus (fold all) / Ctrl+Shift+Plus (unfold all)
- *VS Code:* Click fold arrows in gutter; Ctrl+Shift+[ (fold) / Ctrl+Shift+] (unfold); Ctrl+K Ctrl+0 (fold all) / Ctrl+K Ctrl+J (unfold all)

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 10.1 | Class fold | Click fold arrow next to `class Person {` | Class body collapses |
| 10.2 | Method fold | Click fold arrow next to `String getName() {` | Method body collapses |
| 10.3 | Import fold | Add 3+ import statements, fold | Import block collapses |
| 10.4 | Nested fold | Fold method inside class | Method folds independently |
| 10.5 | Fold all | Ctrl+Shift+Minus / Ctrl+K Ctrl+0 | All regions collapse |
| 10.6 | Consecutive line comments | Add 3+ consecutive `//` comments | Fold arrow appears; comments collapse as one region |
| 10.7 | Non-adjacent comments | Add `//` comments separated by code | Each group folds independently |

---

### 11. Rename Symbol

**LSP Method:** `textDocument/prepareRename` + `textDocument/rename`

**How to trigger:**
- *IntelliJ:* Shift+F6 on an identifier, or right-click → Refactor → Rename
- *VS Code:* F2 on an identifier, or right-click → Rename Symbol

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 11.1 | Rename class | Place cursor on `Person`, press F2/Shift+F6, type `Employee` | All `Person` occurrences renamed |
| 11.2 | Rename method | Place cursor on `getName`, rename to `fetchName` | All occurrences updated |
| 11.3 | Rename property | Place cursor on `name`, rename to `fullName` | All occurrences updated |
| 11.4 | Prepare rename | Press F2/Shift+F6 on `Person` | Identifier range highlighted, old name shown |
| 11.5 | Cancel rename | Press Escape during rename | No changes applied |

---

### 12. Code Actions

**LSP Method:** `textDocument/codeAction`

**How to trigger:**
- *IntelliJ:* Alt+Enter on an import line, or lightbulb icon in gutter; Code | Optimize Imports (Ctrl+Alt+O) runs "Organize imports"
- *VS Code:* Ctrl+. (Quick Fix menu), or click lightbulb icon

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 12.1 | Organize imports (unsorted) | Add unsorted imports: `import b; import a;`, trigger code action | Imports sorted alphabetically |
| 12.2 | No action (already sorted) | With sorted imports that the code all uses, open code actions | No "Organize Imports" offered |
| 12.3 | No action (single import) | With 1 import, open code actions | No action offered |
| 12.4 | Remove unused import | Add `import foo.Unused;` where `Unused` is never referenced, trigger code action | "Remove unused import 'Unused'" action offered |
| 12.5 | Used import not flagged | Add `import foo.Bar;` and use `Bar` in code, trigger code action | No "Remove unused import" for `Bar` |
| 12.6 | Organize removes unused imports | Add `import foo.Unused;` among unsorted imports, run "Organize imports" | The unused import, and its line, are gone and the rest are sorted, in one edit |
| 12.7 | Optimize Imports (IntelliJ) | Add `import foo.Unused;`, press Ctrl+Alt+O, then Undo | As 12.6, with the "Imports optimized" hint; one Undo restores the imports. Clean imports show "No unused imports found" |

---

### 13. Document Formatting

**LSP Method:** `textDocument/formatting` + `textDocument/rangeFormatting`

Compiler mode uses the Java compiler lexer to indent blocks and delimiter/operator continuations,
trim trailing whitespace and optionally insert the final newline. It wraps expressions/lists at safe
token boundaries using the configured margin and shifts standalone block-comment margins together.
Literal/template contents and relative comment layout are preserved. Failed lexing or changed
code/literal tokens refuse the edit. With `xtc.formatting.wrapComments`, doc and block comment paragraphs
past the margin are refilled. Operator-spacing normalization, declaration alignment, literal
splitting and brace relocation are not implemented. Range and save-time requests use
these rules; on-type formatting only indents and cleans whitespace. See X102/X107/X132/X249/X250.
A file's `.editorconfig` settings, IntelliJ's formatter markers, comment reflow, line endings and trailing whitespace
are X361–X365, in *Formatting from .editorconfig, formatter markers and comment reflow* below.

**How to trigger (full document):**
- *IntelliJ:* Ctrl+Alt+L (Reformat Code)
- *VS Code:* Shift+Alt+F (Format Document)

**How to trigger (selection only):**
- *IntelliJ:* Select text, then Ctrl+Alt+L
- *VS Code:* Select text, then Ctrl+K Ctrl+F (Format Selection)

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 13.1 | Remove trailing whitespace | Add spaces at end of a line, format | Trailing whitespace removed |
| 13.2 | Insert final newline | Enable final-newline insertion in the editor, remove the final newline from the file, format | Final newline added |
| 13.3 | Range format | Select 2-3 lines with trailing spaces, format selection | Only selected lines cleaned |
| 13.4 | No-op on clean file | Format a correctly indented file with no trailing whitespace and the configured final newline | No changes |

---

### 13a. On-Type Formatting (Auto-Indent)

**LSP Method:** `textDocument/onTypeFormatting`

The compiler's lexer sets the current line's indentation and whitespace. Trigger characters are
`Enter`, `}` and `;`. X290 checks Enter in both editors.

**How it works:** Automatic — indentation is adjusted immediately when you type a trigger
character. No manual action needed.

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 13a.1 | Indent after `{` in class | Type `class Foo {` then Enter | New line indented +4 from class keyword |
| 13a.2 | Indent after `{` in method | Inside a class, type `void foo() {` then Enter | New line indented +4 from method |
| 13a.3 | Indent after `{` in if | Inside a method, type `if (True) {` then Enter | New line indented +4 from if |
| 13a.4 | Outdent `}` for class | Type `}` to close a class body | `}` aligns with the `class` keyword |
| 13a.5 | Outdent `}` for method | Type `}` to close a method body | `}` aligns with the method declaration |
| 13a.6 | Outdent `}` for if block | Type `}` to close an if block | `}` aligns with the `if` keyword |
| 13a.7 | Maintain indent after statement | After `x = 1;` press Enter | New line at same indent level |
| 13a.8 | Continuation + `{` | Type `implements Closeable {` then Enter | Body indent from declaration start (+4), not from continuation (+8) |
| 13a.9 | Module body indent | Type `module myapp {` then Enter | New line indented +4 |
| 13a.10 | No indent inside string | Press Enter inside a string literal | No indentation adjustment |
| 13a.11 | Nested constructs (3+ levels) | Class > method > if > Enter after `{` | Correct cumulative indent (e.g. 12 for 3 levels) |
| 13a.12 | After `}` line | Press Enter after a `}` line | New line at same indent as `}` |
| 13a.12a | After `case` | Inside a `switch`, press Enter after `case 1:` | New line indented +4 from `case`; cases align with their `switch` |
| 13a.12b | After a `//` comment | Press Enter after `    // a note` | New line at the comment's indent (VS Code also continues the `// `) |
| 13a.13 | Large file performance | Open a `.x` file > 1000 lines, type normally | < 5ms per formatting request (check LSP log) |
| 13a.14 | Doc comment continuation | Type `/**` then Enter | New line gets ` * ` prefix aligned with `/**` |
| 13a.15 | Doc comment mid-line | Press Enter on a ` * existing text` line inside `/** */` | New line gets ` * ` prefix |
| 13a.16 | Indented doc comment | Inside a class (indent 4), type `/**` then Enter | New line gets `     * ` (4 spaces + ` * `) |
| 13a.17 | Block comment continuation | Type `/*` then Enter | New line gets ` * ` prefix |
| 13a.18 | No continuation after `*/` | Press Enter after a `*/` line | Normal indentation (no ` * ` prefix) |
| 13a.19 | IntelliJ auto-close brace skeleton | In IntelliJ, type `void bepa() {` and press Enter | Creates an indented blank body line and leaves the auto-inserted `}` aligned with `void`, not under the method name |
| 13a.20 | Repeated Enter inside fresh method | After 13a.19, press Enter again on the blank body line | Next line stays at method-body indent instead of drifting to 8/12 spaces |

**High-value log checks while running 13a tests:**
- `textDocument/onTypeFormatting: ... ch='\n'`
- `onTypeFormatting[enter]: ... reason=... desiredIndent=... currentIndent=...`
- `textDocument/onTypeFormatting: 1 edits [...]`
- For IntelliJ auto-close skeleton cases: `onTypeFormatting[enter]: auto-close skeleton ... bodyIndent=... closingIndent=...`

---

### 13b. Code Style Settings (IntelliJ)

**Provider:** IntelliJ plugin (`XtcLanguageCodeStyleSettingsProvider`)
**Editor:** IntelliJ; VS Code uses `editor.tabSize` and `editor.insertSpaces`.

Code Style settings for Ecstasy appear under Settings > Editor > Code Style > Ecstasy.

**How to access:**
- *IntelliJ:* Settings/Preferences > Editor > Code Style > Ecstasy

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 13b.1 | Settings page exists | Open Settings > Editor > Code Style | "Ecstasy" appears in the language list |
| 13b.2 | Default indent size | Open Code Style > Ecstasy > Tabs and Indents | Indent: 4, Continuation indent: 8, Tab size: 4, Use tab character: unchecked |
| 13b.3 | Code preview | Look at the preview pane | Ecstasy code sample with classes, methods, switch/case |
| 13b.4 | Change indent size | Set indent to 2, look at preview | Preview re-indents with 2-space indent |
| 13b.5 | Change continuation indent | Set continuation indent to 4 | Preview adjusts `implements` line indent |
| 13b.6 | Tab character toggle | Check "Use tab character" | Preview switches from spaces to tabs |
| 13b.7 | Right margin | Check the right margin value | Should default to 120 |
| 13b.8 | Settings persist | Change indent to 3, close and reopen Settings | Indent still shows 3 |
| 13b.9 | Reset to defaults | Click "Reset" or "Set from..." > "Ecstasy" | Values revert to 4/8/4/false |

---

### 13c. Code Style → LSP Server Round-Trip (IntelliJ)

**Provider:** `XtcLanguageClient` (workspace/configuration) + `XtcLanguageServer`
**Editors:** IntelliJ's Code Style and VS Code's `xtc.formatting.*`; a client that sends no
formatting configuration gets LSP `FormattingOptions`.

IntelliJ Code Style settings are forwarded to the LSP server via `workspace/configuration`
at startup. Changes are pushed via `workspace/didChangeConfiguration`. The server uses
these settings for formatting. Project-level `xtc-format.toml` loading is not implemented.

**How to verify the config flow:**
1. Open an IntelliJ instance running the Ecstasy plugin
2. Check the LSP server log for `workspace/configuration: parsed config` — this
   confirms the server received the settings

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 13c.1 | Default config flows to server | Open a `.x` file, check LSP log | Log shows `workspace/configuration: parsed config` with `indentSize=4` |
| 13c.2 | Custom indent flows to server | Set Code Style indent to 2, restart LSP server | Log shows `indentSize=2` |
| 13c.3 | 2-space indent affects formatting | Set Code Style indent to 2, type `module Foo {` then Enter | New line indented by 2 spaces (not 4) |
| 13c.4 | Nested indent with custom config | Set indent to 3, type class inside module, then method, press Enter after `{` | Indent at 9 (3 * 3 levels) |
| 13c.5 | No TextMate interference | Open a `.x` file with custom indent | Syntax highlighting works normally (no white background, correct colors) |
| 13c.6 | VS Code configuration | Set `xtc.formatting.indentSize: 2`, then format an unindented nonblank body line | Compiler formatter uses 2-space indentation. `editor.tabSize` alone does not override the workspace formatting configuration. |
| 13c.7 | Auto-close brace honors custom indent | Set indent to 2, type `void foo() {` then Enter in IntelliJ | Blank body line indents to 4 spaces and the auto-inserted `}` aligns to 2 spaces |

**How to restart the LSP server** (to pick up changed Code Style settings):
- *IntelliJ:* Open the LSP4IJ Language Servers panel → right-click "Ecstasy Language Server" → Restart

**Note:** The `workspace/didChangeConfiguration` notification is sent when IntelliJ detects
a configuration change, which should propagate settings without a manual server restart.
If settings don't update immediately, restart the server as a workaround.

---

### 14. Signature Help

**LSP Method:** `textDocument/signatureHelp`

**How to trigger:**
- *IntelliJ:* Type `(` after a method name, or press Ctrl+P inside argument list
- *VS Code:* Type `(` after a method name, or press Ctrl+Shift+Space inside argument list

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 14.1 | Show params on `(` | Inside a method of `UserService`, type `createUser(` | Shows `String name` |
| 14.2 | Active param on `,` | Type `method(arg1,` | Highlights the second parameter |
| 14.3 | No help outside call | Place cursor on a variable | No popup |

---

### 15. Document Links

**LSP Method:** `textDocument/documentLink`

**How to trigger:**
- *IntelliJ:* URLs appear as clickable links inside comments and string literals (Ctrl+Click)
- *VS Code:* URLs appear as clickable underlined text inside comments and string literals (Ctrl+Click)

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 15.1 | URL in line comment | Add `// see https://example.com for more` | URL is underlined; Ctrl+Click opens browser |
| 15.2 | URL in block comment | Add `/* docs at https://docs.xtclang.org */` | URL is underlined and clickable |
| 15.3 | URL in doc comment | Add `/** Reference: https://example.com */` above a class | URL is underlined and clickable |
| 15.4 | URL in string literal | Add `String url = "https://api.example.com/v1";` | URL inside the string is clickable |
| 15.5 | URL in template string | Add `String s = $"see https://x.test/{name}";` | URL is clickable; the interpolation continues to work |
| 15.6 | Trailing punctuation trimmed | Add `// see https://example.com.` (period at end) | The link target is `https://example.com` without the trailing `.` |
| 15.7 | URL in parens | Add `// (see https://example.com)` | Match excludes the closing `)`; target is the URL only |
| 15.8 | Multiple URLs in one comment | Add `// links: https://a.test and https://b.test` | Both URLs are independently clickable |
| 15.9 | Import links | Add `import ecstasy.text.String;` | The import's names link to their sources (X158 checks import links) |

**Note:** the URL matcher trims sentence-final punctuation (`.,;:!?}`) but stops at whitespace,
quotes, angle brackets, or `)` / `]`, so an in-prose URL like `(https://example.com)` keeps the
URL clean.

---

### 15a. Extra source roots (`xtcSourceRoots`)

**LSP Method:** `initialize` — `initializationOptions.xtcSourceRoots`
**Clients:** any client that sends initialization options

Lets users index `.x` source roots that live outside the open workspace folders. Three input channels (in priority order, all merged then deduplicated):
1. LSP `initializationOptions.xtcSourceRoots` — a JSON array of path strings.
2. System property `xtc.sourceRoots` — path-separator-delimited (`:` on Unix, `;` on Windows).
3. Environment variable `XTC_SOURCE_ROOTS` — same delimiter rules.

Workspace folders take precedence; extra roots are merged in. Non-existent paths are dropped with a warning at LSP startup.

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 15a.1 | env var resolves cross-tree imports | Open a project that imports a module whose sources live in another checkout. Launch LSP with `XTC_SOURCE_ROOTS=/path/to/xtclang2/lib_json/src/main/x` set | Cmd-click on the imported type navigates into the external source tree |
| 15a.2 | system property resolves cross-tree imports | Same as 15a.1 but pass `-Dxtc.sourceRoots=/path/to/lib_json/src/main/x` to the LSP JVM (via plugin advanced settings or VS Code launch config) | Same — imported type resolves |
| 15a.3 | initializationOptions resolves cross-tree imports | Configure the IntelliJ plugin (or VS Code extension) to send `initializationOptions: { xtcSourceRoots: ["/path/to/lib_json/src/main/x"] }` | Same — imported type resolves |
| 15a.4 | nonexistent path drops + warns | Set `XTC_SOURCE_ROOTS=/this/does/not/exist:/valid/path/lib_x/src/main/x` | LSP startup log warns about the missing path; the valid path still indexes |
| 15a.5 | path-separator handling | On macOS/Linux: `XTC_SOURCE_ROOTS=/a/path:/another/path`. On Windows: `XTC_SOURCE_ROOTS=C:\a;C:\b` | Both paths are added to the indexer |
| 15a.6 | dedup with workspace folders | Set the env var to a folder that's already in the workspace | Folder appears once in the index, not twice |

**Notes:**
- This does **not** index `.xtc` binaries: a module that exists only in compiled form stays
  invisible to navigation.
- The IntelliJ plugin has no setting for `xtcSourceRoots`; use the environment variable or the
  system property.

---

### 16. Comment Toggling (IntelliJ)

**Provider:** IntelliJ plugin (`XtcCommenter`)
**Editor:** IntelliJ; VS Code toggles comments through its `language-configuration.json`.

This is a client-side editing feature — the LSP server handles comment *formatting*
(alignment, continuation on Enter), but toggling comment delimiters is purely an IDE action.

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 16.1 | Line comment | Place cursor on a line, press Ctrl+/ | `// ` inserted at start of line |
| 16.2 | Uncomment | On a `//`-commented line, press Ctrl+/ | `// ` removed |
| 16.3 | Multi-line comment | Select 3 lines, press Ctrl+/ | All 3 lines get `// ` prefix |
| 16.4 | Multi-line uncomment | Select 3 commented lines, press Ctrl+/ | `// ` removed from all 3 |
| 16.5 | Block comment | Select text, press Ctrl+Shift+/ | Selection wrapped in `/* */` |
| 16.6 | Block uncomment | With cursor inside `/* */`, press Ctrl+Shift+/ | `/* */` removed |

---

### 17. Live Templates (IntelliJ)

**Provider:** IntelliJ plugin (`liveTemplates/Ecstasy.xml`)
**Editor:** IntelliJ; VS Code has the same snippets in `snippets/xtc.json`.

Live templates are code snippets triggered by abbreviation + Tab. Press Ctrl+J to
see all available templates. The same snippets are available in VS Code (type the
prefix and select from the completion popup).

**Available templates:**

| Prefix | Expansion | Category |
|--------|-----------|----------|
| `mod` | `module name { }` | Declaration |
| `cls` | `class MyClass { }` | Declaration |
| `iface` | `interface MyInterface { }` | Declaration |
| `svc` | `service MyService { }` | Declaration |
| `mix` | `mixin MyMixin into Base { }` | Declaration |
| `enu` | `enum MyEnum { Value1, Value2 }` | Declaration |
| `con` | `const MyConst(params);` | Declaration |
| `pkg` | `package json import json.xtclang.org;` | Declaration |
| `meth` | `void myMethod() { }` | Method |
| `run` | `void run() { @Inject Console console; }` | Method |
| `runa` | `void run(String[] args=[]) { ... }` | Method |
| `construct` | `construct(params) { }` | Method |
| `prop` | `String name;` | Property |
| `roprop` | `@RO Boolean empty.get() = size == 0;` | Property |
| `lazy` | `private @Lazy String value.calc() { }` | Property |
| `if` | `if (condition) { }` | Control flow |
| `ife` | `if (condition) { } else { }` | Control flow |
| `ifv` | `if (Value value := get(key)) { }` | Control flow |
| `fori` | `for (Int i : 0 ..< count) { }` | Control flow |
| `forr` | `for (Int x : 1..100) { }` | Control flow |
| `fore` | `for (Element item : collection) { }` | Control flow |
| `while` | `while (condition) { }` | Control flow |
| `switch` | `switch (value) { case 0: }` | Control flow |
| `try` | `try { } catch (Exception e) { }` | Control flow |
| `using` | `using (resource) { }` | Control flow |
| `assert` | `assert condition;` | Control flow |
| `assertm` | `assert condition as "message";` | Control flow |
| `sout` | `@Inject Console console; console.print();` | Common |
| `print` | `console.print();` | Common |
| `inject` | `@Inject Console console;` | Common |
| `lambda` | `(params) -> expr` | Common |
| `cond` | `conditional Value find() { }` | Common |
| `doc` | `/** description */` | Comment |
| `todo` | `// TODO` | Comment |
| `webapp` | Full @WebApp module with web service | Skeleton |
| `websvc` | `@WebService("/") service { @Get ... }` | Web |
| `hello` | Complete Hello World module | Skeleton |

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 17.1 | Module template | Type `mod` + Tab | Expands to `module name { }` with cursor on name |
| 17.2 | Class template | Type `cls` + Tab | Expands to `class MyClass { }` |
| 17.3 | For loop (range) | Type `fori` + Tab | Expands to `for (Int i : 0 ..< count) { }` |
| 17.4 | For loop (inclusive) | Type `forr` + Tab | Expands to `for (Int x : 1..100) { }` |
| 17.5 | For-each | Type `fore` + Tab | Expands to `for (Element item : collection) { }` |
| 17.6 | Console print | Type `sout` + Tab | Expands to `@Inject Console console;` + `console.print();` |
| 17.7 | If conditional assign | Type `ifv` + Tab | Expands to `if (Value value := get(key)) { }` |
| 17.8 | Hello World | Type `hello` + Tab | Expands to complete Hello World module |
| 17.9 | WebApp skeleton | Type `webapp` + Tab | Expands to full @WebApp module with web service |
| 17.10 | Template list | Press Ctrl+J in editor | Shows all Ecstasy templates with descriptions |
| 17.11 | Tab navigation | Type `meth` + Tab, fill return type, Tab, fill name | Cursor moves through variables in order |
| 17.12 | Inject template | Type `inject` + Tab | Expands to `@Inject Type name;` |
| 17.13 | Mixin template | Type `mix` + Tab | Expands to `mixin Name into Base { }` |
| 17.14 | Conditional method | Type `cond` + Tab | Expands to `conditional Value find() { }` |

---

### 18. Code Lens (Run Actions)

**LSP Method:** `textDocument/codeLens`

Code lenses appear as inline annotations above module declarations. LSP4IJ (IntelliJ)
and VS Code render them automatically from the LSP server response — no plugin code needed.

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 18.1 | Run lens on module | Open a `.x` file with `module myapp { void run() {} }` | "▶ Run myapp" appears above the module declaration |
| 18.2 | No lens on class | Open a file with only `class Foo { }` (no module) | No code lens appears |
| 18.3 | Lens position | Check the lens annotation position | Aligned with the `module` keyword line |
| 18.4 | Multiple files | Open two `.x` runnable modules | Each shows its own module's Run lens |
| 18.5 | No entry point | Open `module mylib { Int f() = 1; }` | No Run lens; a module needs exactly one `run` method with at most one required parameter |
| 18.6 | Lens runs the module | Click the lens | The module builds and runs as in [18a](#18a-embedded-build-and-run) |
| 18.7 | Gutter Run icon (IntelliJ) | Look at the gutter of the lens line, hover the icon, then click it | A Run icon with the tooltip "Run myapp" is on the `module` line, and clicking it runs the module as the lens does (automated in X280) |

---

### 18a. Embedded build and run

**Requests:** `xtc/build`, `xtc/run`, `xtc/runInput`, `xtc/stopRun`, `xtc/runLenses`,
`xtc/tests`, `xtc/debugStart`, and to the client `xtc/debugTask`; notifications `xtc/runOutput`, `xtc/runExited`,
`xtc/testEvent`, `xtc/debugMessage` (both ways), `xtc/debugEnd`
**Mode:** VS Code `xtc.build.mode`, **Ecstasy: Select Build Mode** or the status bar's build mode (shown in a folder
with a Gradle build); IntelliJ Settings › Languages & Frameworks › Ecstasy › Build and Run, or **Tools → Select Ecstasy Build
Mode**. **Ctrl+Alt+X, then B** (macOS: **Control+Option+X, then B**) chooses it in either editor; after a choice in
IntelliJ a notification says what Build and Run now use. The next build or run uses the mode, with no restart, Gradle
sync or reindexing; Build in Gradle mode needs the Gradle project linked in IntelliJ.

Embedded is the default mode, also in a folder with a Gradle build; there, embedded builds and runs print a line saying
that, of the Gradle build's own settings, only `xtcRun`'s method, arguments and JVM options and `xtcTest`'s JVM options
apply, once its Gradle model is imported (X351).
Fixture: `Hello.x` containing

```ecstasy
module Hello {
    void run(String[] args) {
        @Inject Console console;
        console.print($"Hello {args}");
    }
}
```

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 18a.1 | Build | VS Code `Cmd`/`Ctrl+F9`; IntelliJ **Build → Build Project** | Output lists `✓ Hello -> …/build/xtc/embedded/lib/Hello.xtc`; IntelliJ shows it in the Build tool window |
| 18a.2 | Build error | Break the source, save, build again | The diagnostic is listed as `file:line:column`; clicking it opens the source; the build fails |
| 18a.3 | Unsaved edits | Edit without saving, then build | The build reflects the edit; the plugin saves nothing (VS Code saves per `task.saveBeforeRun`, IntelliJ before a run) |
| 18a.4 | Run | Run lens, VS Code editor Run button or IntelliJ Run Context Configuration (`Ctrl+Shift+R` macOS / `Ctrl+Shift+F10`) | `Hello …` printed, then the exit code (VS Code: "Process finished with exit code 0") |
| 18a.5 | Arguments | Configure arguments `a b,ü` (IntelliJ *Module arguments*; VS Code task `"args": ["a b", "ü"]`) | The program receives them unchanged, without shell parsing |
| 18a.6 | Stop | Run `module Loop { void run() { for (Int count = 0; count >= 0; ++count) {} } }` (an empty `while (True)` is rejected as non-terminating), then Stop (IntelliJ) or close the terminal (VS Code) | The run ends and reports its exit; the next run works in the same worker |
| 18a.7 | Rerun | IntelliJ **Rerun**, or VS Code **Tasks: Restart Running Task**, while a run is active | The old run stops and a new one starts in the same console (automated in X283) |
| 18a.8 | Failed build skips the run | Run a module that does not compile | The diagnostics print and nothing runs |
| 18a.9 | Gradle mode | Set the mode to Gradle in a Gradle project and Run/Build | `./gradlew runXtc` / `./gradlew build` run as before; the program's output shows in the task terminal or Run console (X303 automates this for a project made by `xtc init`, apart from reading VS Code's terminal, which X366 reads for its Gradle run) |
| 18a.10 | F5 (VS Code) | Press `F5` in `Hello.x` | A debug session starts; its Debug Console shows the build, the program's output and exit code, and the session ends with the program (automated in X285). A breakpoint stops the program (X304). In Gradle mode, the Gradle run task runs in the terminal and the session debugs the program it starts: a breakpoint stops it, Continue runs it to its exit, and Stop ends the task and the program. IntelliJ's Debug of an Ecstasy Application configuration in Gradle mode does the same, with the task's output in the Debug console, and in command-line mode with `xtc run` (X338) |
| 18a.11 | Migrated configuration (IntelliJ) | Open a project with a configuration saved with *Use Gradle* | It shows *Run with: Project default* (or *xtc command line* if the box was cleared) |
| 18a.12 | Console input | Run a module whose `run` calls `console.readLine("Name? ")`; type a name while it still builds, or after the prompt, and press Enter; then end the input (VS Code `Ctrl+D` on an empty line, IntelliJ **Send EOF**) | The program reads the line; after the end of input `readLine` returns an empty line. Backspace edits the line in VS Code; `Ctrl+C` in VS Code stops the program (automated in X287) |
| 18a.13 | Default in a Gradle project | Open a folder (VS Code) or project (IntelliJ) with a Gradle build and no build mode chosen; Build, then Run `Hello.x` | Both use the embedded compiler and print that, of the Gradle build's own settings, only the run settings that its imported model carries apply; in IntelliJ the line's settings path opens Settings › Languages & Frameworks › Ecstasy › Build and Run; VS Code still lists the folder's Gradle **Test** and **Clean** tasks |
| 18a.14 | Switching modes (VS Code) | In that folder, click **Embedded build** in the status bar and choose **Gradle**; Build; then choose **Ecstasy compiler (embedded)** with **Ecstasy: Select Build Mode** and Build again | The status bar shows **Gradle build**, and Build runs `./gradlew build`; after switching back it shows **Embedded build** and builds with the embedded compiler. The choice is stored in the folder's `xtc.build.mode`. A folder without a Gradle build shows no build mode in the status bar. X288 automates the switch through the command and checks the status bar text; the quick pick and the click are manual |
| 18a.15 | Fresh program state | Run a module twice whose static service counts the calls made to it in a run | Each run counts from the start; nothing carries over from the run before (automated in X292) |
| 18a.16 | No callable entry method | Run a module without a `run` method, or one whose `run` requires two parameters, from a run configuration or task | The build succeeds, the run is refused with the reason and exit code 1, and no user code runs (automated in X293) |
| 18a.17 | Arguments a run method does not take | Run a module whose `run` has no parameters with the argument `ignored` | A warning that the method does not take any parameters and the arguments are ignored, then the program's output; it exits with code 0 (automated in X294) |
| 18a.18 | Debug (IntelliJ) | Set a breakpoint in `Hello.x` and Debug its Ecstasy Application configuration (Shift+F9; macOS Ctrl+D) | The program stops at the breakpoint, with its call stack in the Debug tool window, and Resume Program runs it to its exit (automated in X304) |
| 18a.19 | Tests | Add a `@Test` method to a module; run and debug it from VS Code's Test Explorer or IntelliJ's gutter icon, with a breakpoint in it | The test is marked passed or failed, with a failure's message, and under Debug the breakpoint stops it (automated in X339; in Gradle mode, with `testXtc`, in X340) |
| 18a.20 | A workspace that replaces bundled libraries | With the embedded build mode chosen, open a folder (VS Code) or project (IntelliJ) with a Gradle build and a module `json.xtclang.org`, or the XVM repository; Build, then open **Ecstasy: Select Build Mode** (Ctrl+Alt+X, then B) and choose the embedded compiler | One notice says that builds, runs and debug sessions use Gradle and names the replaced libraries; Build uses Gradle; VS Code's status bar shows **Gradle build**, its tooltip naming the libraries; choosing the embedded compiler says Gradle still applies while they are replaced. In the XVM repository, once the Gradle model is imported (IntelliJ: **Refresh Gradle Model** on the Ecstasy Compiler page; VS Code: **Ecstasy: Refresh Gradle Compiler Model**), Run, Debug and tests of an XDK module run its own project's task, such as `:xdk:lib-json:testXtc`; before that, Gradle answers "Task 'testXtc' not found in root project 'xvm'" and the editor says once to import the build (VS Code: for tests) |

A project whose Gradle build has another XDK than the bundled one builds and runs with Gradle, whatever the mode, once
its Gradle model is imported, and the editors say which XDK: X366, in *A folder on another XDK* below.

Known limits: up to four programs and test runs at a time per server, each in its own execution worker (a fifth run
reports that four programs are already running); `readLine`'s `suppressEcho` is not honored, because the client echoes input; IntelliJ
*Build Module* builds every Ecstasy module.

---

### 19. Semantic Tokens

**LSP Method:** `textDocument/semanticTokens/full`

Semantic tokens layer on top of TextMate highlighting; the compiler classifies resolved names.
patterns, but cannot reliably resolve imports, shadowing or writes. The server logs
`semantic tokens ENABLED` at startup to confirm they are active. Categories do not prescribe RGB
colors, and a theme can give multiple categories the same appearance.

**How to verify:**
- *IntelliJ:* Installed plugins, Gradle `runIde` and the playbook enable semantic tokens by default.
  To compare the TextMate baseline, use `XTC_LSP_SEMANTIC_TOKENS=false` in the IDE's environment
  or `-Dxtc.lsp.semanticTokens=false` in its JVM options, then restart the IDE. For Gradle
  `runIde`, use `-Pxtc.intellij.semanticTokens=false`. Check the server log before judging colors.
- *VS Code:* Semantic highlighting defaults on for Ecstasy; use **Developer: Inspect Editor Tokens
  and Scopes** to distinguish actual classifications from coincident theme colors.

| # | Test | Steps | Expected Result |
|---|------|-------|-----------------|
| 19.1 | Types colored distinctly | Open file with `String name;` and `Int count;` | `String` and `Int` have type color (different from `name`/`count`) |
| 19.2 | Methods vs properties | Open file with `void foo()` and `String name;` | `foo` has method color, `name` has property color |
| 19.3 | Annotations as decorators | Add `@Override` | Compiler tokens use resolved annotation identities, including import aliases and qualified names. Same-named ordinary types keep their type category. X276 covers both editors. |
| 19.4 | No deprecated strikethrough | Add `@Deprecated` to a method | No strikethrough: the compiler has no deprecation contract |
| 19.5 | new Foo() as type | Write `new Person()` | `Person` colored as type, not method |
| 19.6 | Method call coloring | Write `getName()` | `getName` colored as method call |
| 19.7 | Static functions | Add `static void helper()` and a call to it | Compiler tokens classify both as `function.static`; instance methods and constructors remain `method`. Appearance is theme-dependent. |
| 19.8 | Enum members | Write `enum Color { Red, Green, Blue }` | `Red`, `Green`, `Blue` colored as enum members |
| 19.9 | Parameter highlighting | Write `void foo(Int count)` | `count` has parameter color |
| 19.10 | Namespace coloring | `module myapp` declaration | `myapp` colored as namespace |
| 19.11 | Server log confirmation | Check LSP server log at startup | Shows `semantic tokens ENABLED (23 types, 10 modifiers)` |
| 19.12 | Documentation comments | Compare `/** Documentation */`, `/* Ordinary */` and a string containing `/**` | Compiler tokens add `documentation` only to documentation comments, including each line of a multiline comment. |
| 19.13 | Bundled ownership | Compare imported/aliased XDK symbols, same-named local types and third-party binary types | Only symbols owned by bundled XDK modules carry `defaultLibrary`; source attachments do not change ownership. |
| 19.14 | Lexical detail and recovery | Run X277 in separate dark/light/high-contrast startup configurations, then damage and repair its string, template and declaration | Semantic overlays preserve lexical escape/keyword/literal styling. Current-source tokens stay in bounds and repair restores the exact classifications. |

#### Compiler semantic colors

The colors come from the IDE theme; no Ecstasy library or application-color API is involved.

Open [`semantic-colors.code-workspace`](../test-fixtures/semantic-highlighting/semantic-colors.code-workspace)
in VS Code with the compiler extension, then open `SemanticColors.x`. The workspace only adds
optional font styling: **bold declarations**, underlined writes, italic static functions and italic
documentation comments. Foreground colors remain entirely theme-owned. Disable
`[xtc].editor.semanticHighlighting.enabled` temporarily to compare the TextMate baseline, then
enable it again. The same `.x` fixture works in IntelliJ with semantic tokens enabled; the VS Code
workspace styling is not an IntelliJ setting.

Inspect lowercase `counter` as `class`, uppercase `Count` as `parameter`, `count` as `property`,
`next` as `variable`, `Reader` and imported `List` as `interface`, `Mode` as `enum`, and both uses
of `Quiet` as `enumMember`. `create` is `function.static` at its declaration and call; `read` is
`method`. The `count += 1` target has `modification`; its reads do not.

`XdkSemanticColorTest` compiles this fixture and checks its classifications; X41 and X154 check
functions, enum values, imported interfaces and writes in both editors. Compare dark, light and
high-contrast themes by eye.
The backend suite also checks the real platform `CircularBuffer` fixture, including identical
names used as parameters/properties/locals and incomplete-member edits followed by repair.

---
### 20. Linked Editing Ranges

Linked ranges cover a repeated, rename-eligible **local variable** in one successful source
snapshot. X133 checks identity separation, nonlocal refusals, invalid source and recovery. Linked
editing has no proposed-name proof; use Rename for binding-preserving refactoring. It does not link
arbitrary same-spelled names or cross-file occurrences.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 20.1 | Local identity | Use X133's two methods with same-spelled locals; request linked ranges on the first local. | Only its declaration and use are returned; second method untouched. |
| 20.2 | Single occurrence | Declare an unused local; request linked ranges. | No linked range set requiring multiple occurrences. |
| 20.3 | Unsupported symbols | Request linked ranges for a parameter, type/class, property, keyword or literal. | No linked ranges. X133 checks a type and a parameter. |
| 20.4 | Broken/repaired source | Introduce an unresolved type, request links, then repair it. | Broken semantic snapshots yield no linked edits; local ranges return after repair. |
| 20.5 | Native presentation | Enable the editor's linked-editing feature if supported; type an innocuous local-name change and undo it. | Check synchronized occurrences, cursor/selection and exact restoration. If the editor has no linked editing, record it as unavailable. |

---

## VS Code Extension Playbook

A self-contained QA runbook for verifying the **VS Code extension** against the same feature surface the IntelliJ plugin is tested against in sections 1–19. Use this whenever you ship a `.vsix` (release, snapshot, or local build) and want end-to-end confidence that nothing regressed for VS Code users. Headless regression coverage of the file-association pipeline is provided by `:lang:vscode-extension:testVscodeExtension` (see the [extension README](../vscode-extension/README.md#testing)); the playbook below covers everything that test can't, which is the interactive LSP / DAP / UI surface.

### Setup

```bash
# 1. Build a fresh .vsix from this checkout
./gradlew :lang:vscode-extension:build \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true

# 2. Install (or upgrade) it
code --install-extension lang/vscode-extension/build/distributions/xtc-language-<version>.vsix

# 3. Confirm the LSP server JAR is present (built as part of step 1)
ls lang/lsp-server/build/libs/xtc-lsp-server-*-all.jar

# 4. Open a workspace with .x files (TestModule.x from [Editor features by area](#editor-features-by-area) is enough)
code /path/to/xtc-project
```

> **Alternative — no install.** `./gradlew :lang:vscode-extension:runCode -PincludeBuildLang=true -PincludeBuildAttachLang=true` launches VS Code in Extension Development Host mode against the build tree with `src/test/fixtures/hello.x` open. Useful for verifying without touching the user profile.

### Keybindings reference

| Action | macOS | Linux / Windows |
|--------|-------|-----------------|
| Command Palette | `Cmd+Shift+P` | `Ctrl+Shift+P` |
| Go to Definition | `F12` or `Cmd+Click` | `F12` or `Ctrl+Click` |
| Peek Definition | `Opt+F12` | `Alt+F12` |
| Find References | `Shift+F12` | `Shift+F12` |
| Rename Symbol | `F2` | `F2` |
| Quick Fix / Code Actions | `Cmd+.` | `Ctrl+.` |
| Hover | mouse hover | mouse hover |
| Trigger Completion | `Ctrl+Space` | `Ctrl+Space` |
| Trigger Parameter Hints | `Cmd+Shift+Space` | `Ctrl+Shift+Space` |
| Format Document | `Shift+Opt+F` | `Shift+Alt+F` |
| Format Selection | `Cmd+K Cmd+F` | `Ctrl+K Ctrl+F` |
| Outline | View → Outline | View → Outline |
| Toggle Line Comment | `Cmd+/` | `Ctrl+/` |
| Toggle Block Comment | `Shift+Opt+A` | `Shift+Alt+A` |
| Fold / Unfold | `Cmd+Opt+[` / `]` | `Ctrl+Shift+[` / `]` |
| Restart Language Server | Cmd Palette → "Ecstasy: Restart Language Server" | Cmd Palette → "Ecstasy: Restart Language Server" |
| Show Server Output | Cmd Palette → "Ecstasy: Show Language Server Output" | same |

### Pre-flight checks

| # | Check | How | Pass condition |
|---|-------|-----|----------------|
| P1 | Extension is loaded | Extensions panel → search "Ecstasy" | "Ecstasy Language Support" listed with version `0.4.4`+ |
| P2 | `.x` files map to Ecstasy language | Open any `.x` file | Status bar (bottom right) reads "Ecstasy" |
| P3 | LSP server started | Status bar (bottom right) | Shows `✓ Ecstasy` (green check). `⟳ Ecstasy` = starting, `⚠ Ecstasy` = error, `✗ Ecstasy` = stopped |
| P4 | Adapter selection visible | Output panel (`Cmd/Ctrl+Shift+U`) → "Ecstasy Language Server" channel | `backend: Ecstasy Compiler` (`Tree-sitter` or `Mock` in a build with another adapter) |
| P5 | Semantic tokens enabled | Same output channel | `semantic tokens ENABLED (23 types, 10 modifiers)` |
| P6 | Java runtime detected | Same output channel at startup | `Java home: /path/to/java` (Java 25+) |
| P7 | Snippets registered | Type `mod` then `Tab` in a `.x` file | Expands to a `module` declaration skeleton |

If P3 stays `⟳`/`⚠`/`✗`, click the status bar item to restart the server. If that fails, jump to [Troubleshooting → VS Code LSP Not Starting](#vs-code-lsp-not-starting).

### Feature playbook

This table maps the numbered checks of [Editor features by area](#editor-features-by-area) to VS
Code's actions; the numbers match the checks there.

| § | Feature | VS Code action | Where to verify | Notes |
|----|---------|---------------|-----------------|-------|
| 1 | Syntax highlighting (TextMate) | Open `TestModule.x` | Editor view — keywords/strings/comments colored | Active even before LSP connects (P3 still pending). If absent on a `.x` file, P2 failed. |
| 2 | Hover | Hover mouse over a symbol; or `Cmd+K Cmd+I` for keyboard | Tooltip popup | See §2 for expected content per symbol kind. |
| 3 | Completion | Type a prefix → `Ctrl+Space` | Completion popup | Subtests 3.1–3.11 — each row in §3 applies verbatim. |
| 4 | Go to Definition | `F12` or `Cmd+Click` on a symbol | Editor jumps to declaration | Subtests 4.1–4.10 — see §4. `Opt+F12` peeks instead of jumping. |
| 5 | Find References | `Shift+F12` on a symbol | "References" peek view | §5 covers both same-file and cross-file expectations. |
| 6 | Outline | View → Outline (or Cmd+Shift+O for symbols-in-file) | Outline panel populates | §6 — module / class / method hierarchy. |
| 7 | Diagnostics | Save a `.x` file with a known syntax error | Problems panel (Cmd+Shift+M) + red squigglies | §7. The compiler's errors and warnings, with its codes. |
| 7a | Compiler adapter specifics | Watch the server output channel, with `XTC_LSP_STDERR_LEVEL=INFO` in the environment, or `server.log` | Problems panel + the `compile:` lines in the log | §7a — bundled-library startup without `XDK_HOME`, cold vs steady timing, queue depth and superseded edits. |
| 8 | Document highlight | Click on an identifier | Other same-name occurrences in file get a subtle highlight box | §8. |
| 9 | Selection ranges | Place cursor in expression → `Shift+Opt+Cmd+→` (macOS) or `Shift+Alt+→` | Selection expands outward through AST nodes | §9. |
| 10 | Folding ranges | Click the gutter triangles or `Cmd+Opt+[` | Block / method / class folds | §10 — verify all listed scopes fold correctly. |
| 11 | Rename symbol | Place cursor on symbol → `F2` → type new name → Enter | All references rename atomically; compiler mode includes other files and modules | §11. |
| 12 | Code actions | Place cursor on a diagnostic → `Cmd+.` | Quick-fix menu appears | §12. |
| 13 | Document formatting | `Shift+Opt+F` (whole) or `Cmd+K Cmd+F` (selection) | Reformatted source per `xtc.formatting.*` settings | §13. `editor.formatOnSave: true` to verify continuous formatting. |
| 13a | On-type formatting (auto-indent) | Press Enter inside a class / method / `{}` block | Cursor indents to the correct level | §13a. Requires `editor.formatOnType: true` (default for `[xtc]`). |
| 13b | Code style settings | Edit `xtc.formatting.indentSize`, `maxLineWidth`, etc. in `Cmd+,` | Subsequent formatting honors the new values | §13b. The Ecstasy-specific UI section is under **Settings → Extensions → Ecstasy**. |
| 13c | Settings → LSP round-trip | Same as 13b, then trigger a format | LSP server picks up new options via `workspace/configuration` | §13c. Check server log for `Updated formatting options: ...`. |
| 14 | Signature help | Inside a method-call argument list, `Cmd+Shift+Space` | Parameter-list overlay | §14. |
| 15 | Document links | URLs / file paths in comments | Cmd+Click activates them | §15. |
| 15a | Extra source roots (`xtc.sourceRoots`) | Set the setting (string array), restart server, Cmd+Click into an imported external module | Definition jumps into the external tree | §15a subtests apply verbatim. **VS Code uses the `xtc.sourceRoots` setting key**, not env vars or system props (the env-var / sysprop paths are tested separately in §15a.1–.2). |
| 16 | Comment toggling | `Cmd+/` (line) or `Shift+Opt+A` (block) | Lines / blocks comment-toggle | §16 in the IntelliJ-marked section also applies to VS Code via the language-configuration commentary mapping. |
| 17 | Snippets | Type a prefix (`mod`, `cls`, `svc`, `mix`, `con`, `meth`, `run`, `if`, `ife` …) then `Tab` | Expansion appears with tab stops | §17 is IntelliJ-specific in framing, but every snippet in `lang/vscode-extension/snippets/xtc.json` is the VS Code counterpart. |
| 18 | Code lens (run actions) | Open a module/class with a `void run()` | A `▶ Run` lens on the `module` declaration | §18. Powered by the LSP server, identical contract. |
| 19 | Semantic tokens | Open any `.x` file with `editor.semanticHighlighting.enabled: true` (default for `[xtc]`) | Types / methods / properties / annotations colored distinctly | §19. Subtests 19.1–19.11 apply verbatim. |

### VS Code-specific concerns (not covered by the IntelliJ sections)

These have no IntelliJ analogue (or are surfaced differently). They round out the QA pass.

| # | Concern | How to verify | Pass condition |
|---|---------|--------------|----------------|
| V1 | File association on stale profile | Open a workspace where `files.associations` in user `settings.json` maps `"*.x"` to `"plaintext"` or another language | Status bar still shows "Ecstasy" within ~1s; the extension's `ensureXtcLanguageAssociation` hook overrides via `setTextDocumentLanguage`. |
| V2 | File association on tab restore | Close VS Code with a `.x` file open in a non-active tab → reopen the workspace → click the tab | Tab loads with `Ecstasy` language, not the default. Verifies the `onDidChangeActiveTextEditor` listener. |
| V3 | Status bar lifecycle | Watch the bottom-right status item during server startup, idle, restart | Transitions `⟳ Ecstasy` → `✓ Ecstasy` on start; `✓` → `⟳` → `✓` on Cmd-Palette "Ecstasy: Restart Language Server"; `✗ Ecstasy` on crash (LSP server JAR removed or JVM killed) |
| V4 | Output channel routing | Open Output panel → dropdown | Two channels: `Ecstasy Language Server` (LSP traffic) and `Log (Extension Host)` (extension's own `console.log`/warn/error). No errors in either under normal use. |
| V5 | Trace setting | Set `xtc.trace.server: "verbose"` in `settings.json` → restart server | `Ecstasy Language Server` output channel now shows every JSON-RPC frame |
| V6 | Java discovery fallback | Unset `JAVA_HOME`, leave `xtc.java.home` empty → restart VS Code | Extension finds Java via `jdk-utils` (SDKMAN, mise, Homebrew, Gradle cache, etc.) — log line `Java home: …` at startup |
| V7 | Java auto-download | On a machine with no Java 25+: same as V6, but `jdk-utils` finds nothing | Progress notification `Downloading Java 25 JRE for Ecstasy Language Support`; subsequent restart uses the cached JRE silently |
| V8 | Tasks (Gradle build / test / clean / run) | In a workspace with a `build.gradle.kts`, open Terminal → Run Task… | "Build", "Test", "Clean" tasks listed under "xtc"; selecting runs `./gradlew build/test/clean` |
| V9 | Custom task (`xtc.runModule`) | Add a `tasks.json` entry of type `"xtc"` with `moduleName: "TestModule"` → Terminal → Run Task → pick it | Follows `xtc.build.mode` (or the task's `mode`): embedded builds and runs in a dedicated terminal ([18a](#18a-embedded-build-and-run)); Gradle runs `./gradlew runXtc --module=TestModule`; legacy `useGradle: false` runs `xtc run TestModule` |
| V10 | Debug launch from defaults | Open a `.x` with `void run()` → press `F5` | Starts the debug session "Run Ecstasy Module" for the open file's module, its name auto-detected from the `module Foo {}` declaration; the language server builds and runs it as Run does, and the session ends with the program (automated in X285). A line typed in the Debug Console while the program runs is its console input |
| V11 | Debug launch from `launch.json` | Add a `"type": "xtc"` config → set breakpoint → `F5` | Same as V10 with the configured module, method and arguments; the breakpoint is verified when the program starts, the program stops there with its call stack shown, and Continue runs it on (X304). The Variables view shows the stopped frame's locals and expands objects and arrays (X305). Step Over, Step Into and Step Out (X306), Pause (X308), stopping on entry (X309) and watches (X310) work too |
| V12 | Create-project command | Cmd Palette → "Ecstasy: Create New Project" → pick `class` / `library` / `service`, pick a folder, enter a name | Terminal labeled "Ecstasy" opens and runs `xtc init <name> --type <kind> --dir <folder>`; new project skeleton appears |
| V13 | Extension uninstall is clean | Uninstall via Extensions panel → reload | No leftover language association for `.x`; the LSP server JVM is terminated (visible in `jps` / Activity Monitor) |
| V14 | `.vsix` re-install replaces cleanly | `code --install-extension xtc-language-*.vsix --force` from a session that already has the extension loaded | Extension reloads; status bar reconnects; no duplicate output channels |
| V15 | `.x` file icon | Look at any `.x` file in the Explorer view | Custom Ecstasy file icon shown (`icons/xtc-file.png`), not the generic document glyph |
| V16 | Marketplace icon | Extensions panel → click the extension entry | Marketplace icon `icons/xtc.png` (256×256 Ecstasy logo) renders at the top of the details page |

### Headless regression test (automated)

The single automated check that exercises the manifest end-to-end:

```bash
./gradlew :lang:vscode-extension:testVscodeExtension \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

It downloads a pinned VS Code build into `.vscode-test/`, loads the extension from the build tree, opens `src/test/fixtures/hello.x`, and asserts `editor.document.languageId === 'xtc'`. Runs in <30 s after the first cached download.

It checks V1 and V2, the file association; the other checks in this section are manual.

---

## Coding agents

The MCP server's 22 tools, which the [user guide](user-guide/coding-agents.md) describes. An agent
calls them; no menu or button of an editor does. Of these checks, X367 above is a playbook case; the
*Automated by* column names the test that covers a tool without an agent.

### Set up an agent

Copy [`Shop.x`](../test-fixtures/coding-agents/Shop.x) into a folder of its own. Its last test fails on
purpose.

| Where | Setup | Turn on the tool groups |
|---|---|---|
| IntelliJ | Settings \| Tools \| MCP Server: enable it, then Auto-Configure the agent, or Copy Config into its settings | Settings \| Languages & Frameworks \| Ecstasy \| Coding Agents |
| VS Code | Sign in to Copilot and open the chat in agent mode; its tool picker lists the tools under Ecstasy. VS Code asks before each tool that writes files or runs code | `"xtc.agents.toolGroups": ["explore", "project", "debug"]` |
| Claude Code | The plugin, or `claude mcp add`, as the [user guide](user-guide/coding-agents.md#claude-code) says; `/mcp` lists the server | `ECSTASY_TOOLS=explore,project,debug` in the environment for the plugin; `--tools=explore,project,debug` before the folder without it |
| Codex | The plugin, or `codex mcp add`, as the [user guide](user-guide/coding-agents.md#codex) says; `/mcp` lists the server | as in Claude Code |
| No agent | The MCP Inspector, below | in the command |

The Inspector calls one tool with exact arguments, so it tells a fault of a tool from a choice of the
agent's. From the repository root, with the jar that `:lang:lsp-server:fatJar` builds; without `--cli`
and what follows it up to `java`, it opens a page in the browser that lists and calls the tools:

```bash
cd lang/lsp-server/mcp-checks && npm ci
npx mcp-inspector --cli --method tools/call --tool-name xtc_members --tool-args-json '{"symbol": "Shop:Pen"}' \
    java -jar ../build/libs/lsp-server-<version>-all.jar --mcp --tools=explore,project,debug /path/to/shop
```

### Each tool

Undo what a row changed before the next. *Default* tools are always on; at first `explore` and `project` are too, and
`debug` is off.

| ID | Tool | Group | Ask the agent | Expected result | Automated by |
|---|---|---|---|---|---|
| AG1 | `xtc_status` | default | *What is the state of the Ecstasy server?* | its version, the folder, ready, and the module `Shop`; with a group off, which one | `WorkspaceToolsTest`, X367 |
| AG2 | `xtc_diagnostics` | default | Change `items.size` to `items.siez`, save, and ask *Does it compile?* | one error, `COMPILER-36`, at `Shop.x:23:22` with its line; none once it is undone | `WorkspaceToolsTest`, X367 |
| AG3 | `xtc_search` | default | *Where is `total` declared?* | `Shop:total` at `Shop.x:13` first, then the libraries' | `WorkspaceToolsTest` |
| AG4 | `xtc_describe` | default | *What does `Shop:total` do?* | its signature, its comment and its source | `WorkspaceToolsTest` |
| AG5 | `xtc_references` | default | *Who uses `total`?* | two uses, on lines 22 and 28 | `WorkspaceToolsTest` |
| AG6 | `xtc_outline` | default | *Outline `Shop.x`* | the module, `Priced`, `Book` and `Pen` with their properties and those' types, and five methods with what each returns and takes | `WorkspaceToolsTest` |
| AG7 | `xtc_rename` | default | *Rename `total` to `sumOf`* | the declaration and both uses change; the answer shows the diff and names the string on line 28 that keeps `total` | `EditToolsTest`, on files of its own; X367 |
| AG8 | `xtc_fix` | default | *Generate a documentation comment for `average`* | a comment with `@param items` and `@return` above it | `EditToolsTest`, on files of its own |
| AG9 | `xtc_format` | default | Indent line 14 by six spaces, save, and ask *Format `Shop.x`* | line 14 has eight again, and nothing else changes | `EditToolsTest`, on files of its own |
| AG10 | `xtc_docs` | default | *What does `COMPILER-43` mean?* | a type mismatch, expected and found | `WorkspaceToolsTest`, for another code |
| AG11 | `xtc_build` | default | *Build it* | it succeeds, one module, and writes no `.xtc` file unless asked to | `RunToolsTest`, on files of its own |
| AG12 | `xtc_test` | default | *Run the tests* | one passed; `shouldFail` failed, at `Shop.x:38`, with the values of its assertion | `RunToolsTest` |
| AG13 | `xtc_run` | default | *Run it, and answer its question with Ann* | `total 32`, then `hello Ann`, and exit code 0 | `RunToolsTest`, X367 |
| AG14 | `xtc_hierarchy` | `explore` | *What calls `total`? What are the subtypes of `Priced`? Which methods call Ecstasy's `Console.print`?* | `average` and `run`, which call it on lines 22 and 28; `Book` and `Pen`; `run`, on lines 28 and 29 | `ExploreToolsTest`, on a file of its own, and for `Closeable.close` |
| AG15 | `xtc_implementations` | `explore` | *What implements `Priced`?* | `Book` and `Pen`, on lines 8 and 10 | `ExploreToolsTest`, on a file of its own |
| AG16 | `xtc_members` | `explore` | *What members does `Pen` have?* | `price`, its constructor, and the inherited ones, such as `toString` from `Stringable`, each with the type it comes from | `ExploreToolsTest`, on a file of its own; X367 |
| AG17 | `xtc_inferred_types` | `explore` | *What types are inferred in `Shop.x`?* | `sum` is an `Int`, on line 22 | `ExploreToolsTest`, on a file of its own |
| AG18 | `xtc_check_snippet` | `project` | *Does `Int x = "text";` compile?* | no: `COMPILER-43` at `1:9`; no file is written | `ProjectToolsTest`, on code of its own |
| AG19 | `xtc_new_project` | `project` | *Make a new project `Demo`* | the folder `Demo` with a Gradle build, a module and its test, and `Demo` among the modules of `xtc_status` | `ProjectToolsTest`, in a folder of its own |
| AG20 | `xtc_disassemble` | `project` | *Show the compiled code of `average`* | its operations, though nothing was built to disk | `ProjectToolsTest`, on files of its own |
| AG21 | `xtc_debug` | `debug` | *Debug the test `shouldFail`, with a breakpoint on line 23* | it stops there: the source, `items` and `sum` = 2, and the stack; it steps, goes on and stops when asked | `DebugToolsTest` |
| AG22 | `xtc_evaluate` | `debug` | at that stop, *What is `sum`? What is `items.size`?* | 2; the size only after the agent asks to run it as code, which gives 1 | `DebugToolsTest` |

### What a tool must refuse, and how it ends

| ID | Check | Expected result | Automated by |
|---|---|---|---|
| AG23 | Ask to rename `total` to `average` | refused, as it would change what another name means; no file changes | `EditToolsTest` |
| AG24 | Ask to rename `ecstasy:text.String` | refused: it is not in the workspace | by hand |
| AG25 | Ask to format a file outside the folder | refused, with the workspace's folders named | `FileEditsTest`, for an edit; the message by hand |
| AG26 | Run the module without answering it, then ask to stop it | the run goes on under a run ID; stopping it ends it, though one idle `java` worker may stay up to 10 minutes for the next run | `RunToolsTest`, on files of its own |
| AG27 | Change `Shop.x` with another program, then ask for the errors | the answer is for the new text, with nothing restarted | `StdioMcpServerTest`, X367 |
| AG28 | Close the agent while a program runs | the server, the program and its worker end with it | `RunToolsTest`, for the server's own end |
| AG29 | Start the server with `--http=7420`, and call it without its token: `curl -i -X POST http://127.0.0.1:7420/mcp`. Then add it to Claude Code and to Codex as the [guide](user-guide/coding-agents.md#several-agents) says, and ask each as in AG1 | refused with 401, and the answer names `XTC_MCP_TOKEN`; then as in AG1 | `McpServerTest`, `CommandLineJarTest` |
| AG30 | In Claude Code, mention `@` and `xtc://code/COMPILER-43` | the text of the code, as a resource | `McpServerTest`, from its own client |
| AG31 | Turn a tool group off, and on again | the agent's list changes in the open session | X367 |
| AG32 | In VS Code, turn on `xtc.agents.http`, open a new terminal, and start Claude Code there with the guide's `.mcp.json` | its `xtc_status` names the window's folder, and what is not saved; after **Ecstasy: Restart Language Server** it gets no answer, and an agent in a new terminal does | `agent-server.test.ts` and `AgentToolsTest`, from their own clients |
| AG33 | Change `items.size` to `items.siez` in `Shop.x`, save, and in Claude Code give `/mcp__ecstasy__fix` | it asks for the errors, reads the code's meaning, corrects the line, and asks again | `McpServerTest`, for the texts |
| AG34 | Install the plugin in Claude Code or Codex, start the agent in the folder of `Shop.x`, and ask for `xtc_status` | it names that folder; started in another folder, it names that one | `AgentPluginTest`, from the command that the plugin has for each |
| AG35 | Break `items.size` as in AG2, and ask *Who uses `total`?* | not that nobody does: the answer says that `Shop` was not searched, as it does not compile | `WorkspaceToolsTest` |

---

## Server lifecycle, startup and settings

These checks cover the server's processes, the editors' startup, settings and shortcuts, and long
workloads.

### Server process lifecycle acceptance

Run this with the shipped Tree-sitter backend as well as compiler mode. Start from a recorded
process baseline so existing old servers and another IDE's workspace are not counted as leaks.

1. Open an Ecstasy project and several `.x` files. In IntelliJ's Language Servers panel, record
   the Ecstasy server PID. Check `ps -axo pid,ppid,command | grep '[x]tc-lsp-server.jar'` on macOS/Linux.
2. Restart that server several times through the panel. Each previous PID must disappear;
   the final active server must still provide completion and diagnostics.
3. Close the project during a fresh server startup, then reopen it. Canceled startup must
   not leave an extra server behind. Repeat once after the workspace finishes indexing.
4. Quit the test IDE. Its recorded server PIDs must disappear within ten seconds. Reopening
   the IDE must not be needed to reap them. Do not terminate another workspace's server.

The native project-lifecycle tests exercise ownership and process exit. Check their reports
separately from the feature catalog; old processes from another run are not evidence of a leak
in the current run.

### IntelliJ startup editing acceptance

Run in a fresh compiler-mode project before waiting for the Language Servers panel to report ready.
The unit tests cover notification permutations; these steps exercise the actual client/editor path.

1. Open a valid `.x` module and immediately type a deliberate unknown name in a method body.
   Problems must eventually show the diagnostic for the current buffer. Repair it while startup
   is still progressing; stale initial text must not bring the diagnostic back.
2. During a fresh startup, replace a long module containing several foldable methods with a short
   valid module. Folds must use the shortened text, with no line/offset exception in `idea.log`.
3. Close and reopen that file during startup, then edit it again. The final buffer must receive
   current diagnostics and folds; a delayed close must not retire the reopened document.
4. Repeat with a bulk replacement and with an unsaved edit made before the server initializes.
   Record the server PID, final document version, diagnostic state and IDE-error log.

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook \
    --tests '*CompilerPlaybookTest.startupEditing' \
    -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
```

The report includes `startup-editing.json` (PID, version and text stamps and phase results) and
`server-trace/` (one execution trace per child process).

### Server process checks

The server runs as a Java 25 process of its own, which the editor starts.

1. **Startup.** Open a `.x` file. The server's log starts with the banner of
   [Confirm the backend](#confirm-the-backend), and IntelliJ shows the
   [startup notification](#startup-notification).
2. **Version.** The banner and the notification show the build's version, such as `v0.4.4-SNAPSHOT`,
   never `?`.
3. **Crash recovery.** Find the server's process (`ps aux | grep xtc-lsp-server`) and kill it
   (`kill -9 <pid>`). The notification "Ecstasy Language Server Crashed" appears; **Restart Server**
   starts a new server, which notifies again.
4. **Tree-sitter's native library missing.** With the Tree-sitter adapter, remove the native
   libraries from the server's JAR and start the IDE. A warning says that the native library didn't
   load, and the server falls back to the mock adapter.

### Startup notification

In IntelliJ, the notification **Ecstasy Language Server Started** shows its bold title once and,
beneath it, Version, Adapter and Process ID on one compact line, with dimmed, theme-aware labels.
Check that all three values read without truncation or an expansion arrow, then leave the balloon
alone: it fades after about eight seconds. The values stay in Notifications and the server log.

### Server log shortcut acceptance

Press **Ctrl+Alt+X, then L** (macOS: **Control+Option+X, then L**) in either editor.
IntelliJ opens **Language Servers** with the Ecstasy **Log** tab selected; repeat the shortcut
to hide that tool window. VS Code selects **Ecstasy Language Server** in Output; repeat to hide
that output view. Remap the actions in native Keymap/Keyboard Shortcuts settings. Showing logs
does not start another server, clear history or change the logging level.

### Server restart shortcut acceptance

In an IntelliJ Ecstasy editor press **Ctrl+Alt+X, then R** (macOS: **Control+Option+X, then R**),
or choose **Tools → Restart Ecstasy Language Server**. The project's server stops and starts
again with the same adapter and the saved **Ecstasy → Server Runtime and Logs** settings; the
Language Servers view shows it, and open buffers get their diagnostics again. **Restart running
Ecstasy servers with saved settings** on that settings page restarts the servers of every open
project the same way. In a project where no Ecstasy file has been opened yet, the shortcut
starts nothing and a notification says that no server runs there. Search Everywhere (Shift
twice) and Find Action find **Restart Ecstasy Language Server**, **Switch Ecstasy Language
Adapter** and **Toggle Ecstasy Language Server Log** by name. In VS Code the same shortcut, or
**Ecstasy: Restart Language Server** in the Command Palette, restarts its server the same way.

- Open the log from a source editor and verify recent queue/job, compile and request timing lines.
- Toggle closed/open; manually close the panel and invoke the shortcut again.
- Select a different VS Code output channel, then invoke the shortcut: select Ecstasy output.
- Move/dock the view and verify the shortcut still opens/hides it. In IntelliJ, a visible
  Language Servers window is hidden even if its selected tab is Settings or Trace.
- Stop/restart the server and verify retained logs remain accessible without a source edit.
- Verify the chord does not modify the source and a custom keymap binding works.

### Language-service settings acceptance (UI1–UI7)

IntelliJ Community: Settings → Languages & Frameworks → **Ecstasy → Language Service Defaults**
(application) or **Ecstasy → Language Service** (project). The project page inherits defaults until
unchecked. Use Apply, Reset, Cancel and re-open to verify persistence. Transport applies with a
restart; inlays and Code Style apply live. Save formatting applies with a restart: the editor owns it
through Settings → Tools → Actions on Save → Reformat code, or the server does, through LSP4IJ's
`willSaveWaitUntil`, while Actions on Save doesn't reformat Ecstasy files. X139 deliberately
starts with `Int` at column 0 and must indent it four spaces when saved. The effective view is read-only and refreshed on
request. Compiler source/resource paths stay in **Ecstasy Compiler**, with native path choosers.

VS Code: run **Ecstasy: Open Language Service Settings**, or filter Settings by
`@ext:xtclang.xtc-language`. Connection options are user/workspace scoped, not folder scoped.
Use **Ecstasy: Show Effective Language Service Configuration** for configured values and origin,
running capabilities, queue and bundled read-only libraries. **Ecstasy: Show Effective Compiler
Paths** remains the detailed source/build-model view. Trace and logs use the existing controls.
`xtc.formatting.editorConfig` (default on) lets a file's `.editorconfig` override the `xtc.formatting.*` settings; `editor.tabSize` sets
the visual tab width.
`xtc.formatting.maxLineWidth` controls bounded compiler expression/list wrapping (default 120).

Additional manual acceptance: change an application default while a project inherits it, then add
and remove a project override; reopen the IDE and verify persistence. Edit a compiler graph through
rename/Undo while the service page is open and ensure unrelated fields survive Apply. Verify user
versus workspace VS Code precedence, two workspace folders and folder-specific native save/inlay
preferences. Check invalid JSON retains a running service, native Reset/Cancel never saves a draft,
and restart never saves a dirty source. Remote filesystems, alternate keymaps and restricted
workspace build execution remain explicit boundaries, not assertions covered by these local runs.

### Settings persistence and layout acceptance (UI1–UI7)

IntelliJ’s **Settings → Ecstasy Compiler** page has **Source modules**, **Libraries and sources**
and **Build import** pages in a bordered vertical navigation list. Build actions are stacked
vertically at their normal width; expand **Effective Paths and Import Details** for the full report. Confirm that switching pages
retains an unapplied draft and that Cancel leaves saved inputs unchanged. Gradle actions require
project trust and retain the accepted model if refused or canceled.

VS Code groups native settings into Compiler, Language Service, Formatting, and Runtime and Logs.
**Ecstasy: Show Language Service Status** distinguishes the saved origin, ignored folder/machine
scope overrides, running values, and changes awaiting restart. Invalid explicit Java homes fail
visibly; they do not silently select a different JDK. Untrusted and virtual workspaces are explicitly
unsupported. Remote extension hosts are not tested.

These auxiliary tests use a disposable profile twice, fully exiting between write and read. They
verify persisted JVM/log limits, service preferences, source graph, and a new server PID. VS Code
also verifies workspace inlay settings override user defaults; IntelliJ exercises the native trust
refusal before any Gradle task starts. They supplement the X-case selectors rather than rename them.

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook --tests '*CompilerPlaybookTest.settingsPersistence' \
  -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler --no-build-cache
# After building the VS Code extension, from lang/vscode-extension:
node scripts/run-vscode-tests.cjs --settings-persistence
```

The same check runs with the Tree-sitter adapter: build with `-Plsp.adapter=treesitter`, and go
back to `-Plsp.adapter=compiler` for the scenarios.

### Native project lifetime checks

These optional checks open disposable native windows and exercise real close/reopen behavior:

```bash
./gradlew :lang:intellij-plugin:testCompilerPlaybook --tests '*CompilerPlaybookTest.projectLifecycle' \
  -Plsp.adapter=compiler -PincludeBuildLang=true -PincludeBuildAttachLang=true --no-build-cache
```

After building the VS Code extension, run from `lang/vscode-extension`:

```bash
node scripts/run-vscode-tests.cjs --project-lifecycle
node scripts/run-vscode-tests.cjs --project-lifecycle --shared-process
```

Both reuse X145's workload, with different types in the two projects. Close one project while its
references are pending, then reopen it: it gets a new compiler PID and its unsaved buffer back.
The other keeps its unsaved text, its original PID, correct hover and the same reference count.
IntelliJ opens the two projects as two frames in one IDE; VS Code as two application instances, or,
with `--shared-process`, as two windows in one Electron process.

### Progress, cancellation and refresh (P1–P4)

Check these in both editors:

1. **P1 — Visible progress and cancel.** Open a large configured compiler project, enable verbose
   LSP tracing and open the server log using Control+Option+X, then L on macOS (Ctrl+Alt+X, then L
   elsewhere). Check that initialization advertises `window.workDoneProgress`. Request references
   on a widely used source declaration. For a request lasting long enough, verify progress is
   created only after initialization, begins after creation acknowledgement and ends on completion.
   Check that its detail identifies the source/workspace, then updates with the active compiler
   operation/source and queued count. Concurrent reference and workspace-check notifications are
   separate requests and may show the same shared compiler work; they do not imply duplicate compiles.
   Repeat and cancel through the editor's progress UI. A subsequent hover/reference request must
   still succeed. If all requests finish before progress appears, record this as unexercised.
2. **P2 — Disconnect with pending work.** While P1 or a workspace diagnostic request is running,
   restart the service using the same action as X137, then close/reopen the project. Unsaved text
   must survive restart, old progress must disappear, requests must resume, and old server PIDs
   must exit. Do not infer the race was exercised if the request finished before the action.
3. **P3 — Refresh without editing the consumer.** In the configured Library/Consumer graph, let
   Library expose `static Int make() = 1;` and let a Consumer method use
   `var value = lib.make();` with native inlay hints enabled. Change Library to
   `static String make() = "one";`, leaving Consumer untouched. Its inferred-type hint and semantic
   presentation must update. Inspect trace for refresh requests only for negotiated providers;
   inlay/lens/folding/diagnostic/token refresh replies must not leave the compiler queue blocked.
   Revert Library and verify the consumer returns to its original presentation.
4. **P4 — Late connection/settings callbacks.** Repeat X137's two transport changes while a
   request is pending. Check the displayed adapter/PID belongs to the newest connection and there
   is one live server afterward. In IntelliJ's Ecstasy Compiler settings, request two effective
   path reports around a configuration change, then close/reopen the page. A late old report must
   not overwrite the current report or a disposed page. Record actual overlap; a fast normal run
   alone is not evidence of out-of-order completion handling.

To check X145's visible Cancel button in VS Code, build the extension, then run, with Node:

```bash
./gradlew :lang:vscode-extension:assemble \
  -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.adapter=compiler
cd lang/vscode-extension
node scripts/run-vscode-tests.cjs --playbook --cases=X145 --cancel-ui
```

It clicks **Cancel** on “Finding references” in the test window, while a 20,000-method workload is
still pending; `-PcompilerPlaybookCases=X145 -PcompilerPlaybookCancelUi=true` is the Gradle
equivalent. Hover must still work afterwards, the progress must end, and a restart keeps unsaved
text and ends the old server's process.
The IntelliJ popup keeps the IDE's standard width; there is no Ecstasy-specific size override.
### Memory and configuration workloads

For a repeatable real-project memory run, with the compiler server already built:

```bash
python3 lang/scripts/compiler-workload.py \
  --workspace ../platform \
  --jar lang/lsp-server/build/libs/lsp-server-<version>-all.jar \
  --output lang/lsp-server/build/reports/platform-workload/memory-checkpoint \
  --cycles 400 --restarts 2 --sample-rss --gc-every 100 --heap-histograms
```

Choose a fresh output directory; the script won't overwrite an earlier one. It changes
only LSP overlays and verifies disk-source hashes afterward. The three bounded sessions alternate
normal shutdown and unexpected transport EOF, and require actual process exit. Each live-object
histogram is captured between edit cycles through the owned server's `jcmd GC.class_histogram`;
its diagnostic full-GC pause is excluded from request latency. Compare `heap-100.txt` through
`heap-400.txt` with the post-GC checkpoints and sampled RSS. Class counts locate retained growth;
they do not identify reference owners or replace a heap-dominator investigation when growth remains.

For a longer check, use `--cycles 1200` with another fresh output directory and compare the same
classes through `heap-1200.txt`. The script's status covers correctness only; compare the timings
separately.

For configuration responsiveness with many retained editor buffers, run this separately from other
builds and compiler workloads:

```bash
python3 lang/scripts/compiler-workload.py \
  --jar lang/lsp-server/build/libs/lsp-server-<version>-all.jar \
  --output lang/lsp-server/build/reports/configuration-workload/generated \
  --configuration-documents 56 --cycles 3
python3 lang/scripts/compiler-workload.py \
  --workspace ../platform \
  --jar lang/lsp-server/build/libs/lsp-server-<version>-all.jar \
  --output lang/lsp-server/build/reports/configuration-workload/platform \
  --configuration-documents 56 --cycles 3
```

The generated case changes one module's resource configuration, repeats it, removes the graph and
restores it while all 56 buffers remain open. A single-module change should submit one compilation;
the identical update should submit none. Full removal/restoration may recompile all modules.
The real-project case opens up to 56 source documents and adds/removes an unrelated temporary module
outside the source checkout. Existing successful modules should retain their analyses. Every phase
checks unchanged symbols and diagnostics, records notification-to-status and settled latency, and
requires server exit. Source hashes must remain unchanged. Timing data and compile counts live in
`results.json`; a correctness pass alone is not a response-time guarantee.

### Large files in IntelliJ

The optional `CompilerPlaybookTest.largeFileEditing` probe edits a 20,000-method file; the
playbook runs it only with `-PintellijLargeFileProbe=true`.

For a manual check, open its generated `parity/LARGE_FILE/LargeFile.x` and replace the original
20,000-method source with the first 5,000 methods, retaining the module's closing brace. Wait for
semantic colors before replacing: the compiler replying does not establish that the IDE applied
its highlights. Check typing, repaint and navigation responsiveness, then Undo and verify the
source and highlighting recover. Record UI and server times separately. A freeze or missing
decoration fails this check.

`lang/scripts/compiler-workload.py --semantic-methods 5000 20000` checks the server's answers on
large files without an editor: exact reference and hint counts and the server's exit, with the
times of hints, tokens, hover, the queue and the transport.

## Client compatibility limits

- VS Code's native batch-move and overlapping-move Undo have known host failures, X130 and X218.
  The cases stay assertions and fail there; they are not skipped.
  - X130: after a successful batch Paste, VS Code's Explorer can throw `Data tree node not found`
    while it clears the Cut highlighting. To reproduce it without Ecstasy, compile the extension's
    tests and run `node scripts/run-vscode-tests.cjs --explorer-move-probe --refresh-during-move`
    in `lang/vscode-extension`; leave out `--refresh-during-move` for the ordinary move.
  - X218: VS Code applies a parent's and a child's moves in its own order and keeps that order for
    Undo, so native Undo of the overlapping moves fails. IntelliJ passes.
- IntelliJ's folder move has a known host failure too, which any case that moves sources can meet, and X219 has: when
  another thread reads a file's path during the move, its Undo or its Redo, the file can keep its old path, and its editor
  closes at the next refresh (UP116 in #741, #1206). The playbook reports exactly that as a known host failure.
- Error notifications are expected in the negative import and settings cases X261/X262,
  X268–X270 and the failed JVM launch X272. Their retention and recovery checks must still pass.
- IntelliJ's Go to Symbol and Go to Class show no container beside a symbol's name, UP112
  (redhat-developer/lsp4ij#2842): the server sends `containerName` (`getOrDefault` is in
  `ecstasy:maps.Map`), and LSP4IJ drops it. In IntelliJ a qualified query, such as
  `Map.getOrDefault`, lists only the results whose file's path matches the qualifier, UP113
  (redhat-developer/lsp4ij#2843).

## Troubleshooting

### IntelliJ Theme / Sandbox Looks Wrong

If IntelliJ suddenly shows `.x` files with a white fallback background, washed-out colors,
or obviously stale plugin behavior:

```bash
./gradlew --stop
rm -rf lang/.intellijPlatform/sandbox
rm -rf lang/.intellijPlatform/localPlatformArtifacts
```

Then rerun `:lang:intellij-plugin:runIde`.

This should not be required for normal development, but it is a useful reset when plugin
auto-reload or stale sandbox state has clearly contaminated the test run.

### Tree-sitter Not Loading

If the server log says `tree-sitter native library not found, falling back to mock adapter`:

```bash
# 1. Check that the server jar holds the native libraries
unzip -l lang/lsp-server/build/libs/lsp-server-*-all.jar | grep native/

# 2. Rebuild the server jar; it packages the libraries, built for every platform with Zig and cached
#    in ~/.gradle/caches by :lang:tree-sitter:buildAllNativeLibrariesOnDemand
./gradlew :lang:lsp-server:fatJar -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

### LSP Not Connecting

1. Check LSP4IJ plugin is installed in IntelliJ
2. Check `.x` files are associated with the Ecstasy language
3. Look for errors in: Help → Show Log in Finder/Explorer
4. Try: File → Invalidate Caches / Restart

### No Syntax Highlighting

**IntelliJ:**
```bash
# Verify TextMate bundle is present
ls lang/.intellijPlatform/sandbox/intellij-plugin/*/plugins/intellij-plugin/lib/textmate/
# Should contain: xtc.tmLanguage.json, package.json, language-configuration.json
```

**VS Code:**
1. Check the extension is installed: Extensions panel → search "Ecstasy"
2. Verify `.x` files are associated: look for "Ecstasy" in the status bar language indicator
3. If missing: `code --install-extension lang/vscode-extension/build/distributions/xtc-language-*.vsix`

### VS Code LSP Not Starting

1. Open Output panel → select "Ecstasy Language Server"
2. If no output channel exists, the extension failed to activate
3. Check that `xtc.java.home`, or else `JAVA_HOME`, names a Java 25+ JDK
4. Verify the fat JAR exists: `ls lang/lsp-server/build/libs/xtc-lsp-server-*-all.jar`
5. Try Developer Tools: Help → Toggle Developer Tools → Console tab

## Appendix: features by adapter

The compiler adapter is the default, and every check in this plan expects it. Tree-sitter is the
syntax-only adapter, chosen with `-Plsp.adapter=treesitter` or **Switch Ecstasy Language Adapter**.
The mock adapter, built with `-Plsp.adapter=mock`, is for testing the server, and is what the server
falls back to when Tree-sitter's native library can't load. An adapter advertises only the features
it has; — means that the adapter doesn't offer the feature. The checks column names the sections
and scenarios above; the [server's backend comparison](../lsp-server/README.md#backend-comparison)
has more detail.

| Feature | Checks | Compiler (default) | Tree-sitter | Mock |
|---|---|---|---|---|
| Syntax highlighting | 1 | The editor's TextMate grammar | The same | The same |
| Diagnostics | 7, 7a, X1, X2 | The compiler's errors and warnings, with its codes and spans | Errors of the syntax parse | `// ERROR:` and `// WARN:` comment markers |
| Hover | 2, X3 | The declaration and its type | The declaration | The declaration |
| Completion | 3, X6–X20 | Names in scope, members, statics and keywords, typed, and values that fit an argument slot | Names in the syntax scope, the workspace's types, members after a dot, keywords | Keywords, built-in types and the document's names, wherever the cursor is |
| Inline completion | X255–X259 | Names and argument values | — | — |
| Go to Definition | 4, X4 | Resolved identities across the source graph and the bundled libraries' sources | Enclosing scopes, then the workspace index by name | By spelling |
| Go to Declaration | X4 | A local's or alias's declaration, or the inherited contract of an override | — | — |
| Find References | 5, X21, X59, X158, X350 | Resolved identities across the source graph, unopened modules included, also from a library's source | The syntax tree and the workspace index | The declaration only |
| Outline | 6, X1 | The parsed AST, also of a file that doesn't compile, with signatures | The syntax tree | Regular expressions |
| Highlights | 8, X4 | Resolved identities; an assignment's target as a write, a declaration as text | The syntax tree; declarations and assignments as writes | By spelling |
| Selection ranges | 9, X1 | The parsed AST | The syntax tree | — |
| Folding | 10, X1 | Blocks, declarations, comment runs and imports | The syntax tree | Braces |
| Rename | 11, X53–X58, X109–X121 | Proven across files, modules and the source graph, with file and directory moves | The same file | The same file |
| Code actions | 12, X105, X122, X173–X250 | Proven import cleanup, quick fixes and refactorings | Organize imports and doc-comment generation | Organize imports, by sorting |
| Formatting | 13, X31, X361–X365 | Indentation, continuations and wrapping from the compiler's lexer, trailing whitespace, the final newline and `.editorconfig` | From the syntax tree, `.editorconfig` included | Trailing whitespace and the final newline |
| On-type formatting | 13a, X290 | The current line's indentation and whitespace | Indentation from the syntax tree | — |
| Code style settings | 13b, 13c | IntelliJ's Code Style page and VS Code's `xtc.formatting.*`, sent to the server | The same | The same |
| Signature help | 14, X15–X20 | Selected signatures, and the candidates that fit an incomplete call | Methods of the same file | — |
| Document links | 15, X158 | URLs in comments and strings, and resolved import sources | URLs in comments and strings | Import paths |
| Extra source roots | 15a | Discovered as workspace folders | Indexed as workspace folders | — |
| Workspace symbols | X21, X356 | The source graph, unopened modules and the XDK included | The workspace index | — |
| Comment toggling and templates | 16, 17 | The editor's own | The same | The same |
| Code lenses | 18, X279 | A module's Run, and reference counts | A module's Run | — |
| Build, run, test and debug | 18a, X280–X366 | Embedded, with Gradle or with the command line | — | — |
| Semantic tokens | 19, X41, X276, X277 | Resolved names, with modifiers | Syntax-based | — |
| Linked editing | 20, X133 | A local's declaration and uses | Every name in the file spelled the same | — |
| Type definition and implementations | X33–X38, X64–X68, X350 | Source types and override chains, also from a library's source | — | — |
| Type and call hierarchy | X22, X28, X39–X44, X350 | Across the source graph; both also from a library's source | — | — |
| Inlay hints | X42, X259 | Inferred types, lambda parameters and returns, parameter names | — | — |
| Library documents | X254, X350 | Read-only sources of the bundled libraries | — | — |
