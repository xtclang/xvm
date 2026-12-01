# EmbeddingSupport, second round: instances and module-set compiles

The design of branch `lagergren/embedding-instances`, as its code stands at `0aa8338631`: what it does, why we need it,
what it costs and saves, which decisions were made and why, and what is left to design.

The branch is pushed for reading only. There is no pull request, and it has not been merged or cherry-picked
anywhere. It sits on errs at `670e4e8e14`. Its code is not part of errs or #693 and is not in #693's squash plan:
decided on 2026-12-01, it lands after the first LSP merge, as its own series of master PRs (instances, the module-set
call, the server's port, then the Gradle `EMBEDDED` mode of section 12.6). This copy on errs is the plan for that
series. The code diffs, appendices C and D of the branch's own copy, are left out here; `git diff 670e4e8e14
lagergren/embedding-instances` shows them.

## Contents

1. [Summary](#1-summary)
2. [Why we need it](#2-why-we-need-it)
3. [The design](#3-the-design)
4. [Records, and why they could have been classes](#4-records-and-why-they-could-have-been-classes)
5. [The context objects](#5-the-context-objects)
6. [Measurements](#6-measurements)
7. [What remains on the heap](#7-what-remains-on-the-heap)
8. [Implications](#8-implications)
9. [Architectural changes](#9-architectural-changes)
10. [Costs and savings](#10-costs-and-savings)
11. [Decisions made, and why](#11-decisions-made-and-why)
12. [Gradle: existing builds, where the call fits, and an output API](#12-gradle-existing-builds-where-the-call-fits-and-an-output-api)
13. [What remains to be designed and planned](#13-what-remains-to-be-designed-and-planned)
14. [History of the branch](#14-history-of-the-branch)

Appendices: [A, the API as it reads](#appendix-a-the-api-as-it-reads),
[B, the runtime's JVM-wide statics](#appendix-b-the-runtimes-jvm-wide-statics).

## 1. Summary

The branch makes three changes. The review fixes and decisions since then are described with them.

1. **EmbeddingSupport becomes something a host creates and closes.** `new EmbeddingSupport(coreRepository)` and
   `EmbeddingSupport.forModulePath(path)` each configure an instance with its own core repository, lock and
   interpreter, and `close()` ends it. The process-wide default, `EmbeddingSupport.instance()` with `configure`,
   stays and behaves as before, so none of the 208 existing uses has to change.
2. **A new call, `compileModuleSet`, compiles many modules in one call.** It orders them by their imports and
   compiles modules that import each other together: ecstasy with mack, and any import cycle. Each group compiles
   through the command-line compiler's own pipeline, against what the groups before it compiled to. Each module
   gets its own diagnostics, its own outcome and its own file name. Through this call the whole XDK, all 24
   modules from source, compiles in one JVM byte-identical to Gradle's output.
3. **The language server's embedded build uses the call.** Its decisions are unchanged: what to skip, what to
   reuse, and how to cancel. Its results are unchanged too.

Since then:
- the review findings have been fixed: silent failures, an unenforced one-runtime rule, a race in shared compiler
  state, and contract gaps;
- the memory retention has been removed;
- the API decisions of 2026-11-29 are built: records, `ModuleSet`, context objects, lazy loading, and a visibility
  set per module.

**Effect, measured on the XDK in one JVM (indicative; section 6):**

| | Before the memory work | Now |
|---|---|---|
| Smallest `-Xmx` that compiles the XDK | 1536m | 416m |
| Heap held as the last group begins | 1243 MB | 30 MB |
| Heap the result holds after the call | everything the call compiled | 3.8 MB, the files' bytes |
| Time for the whole XDK, at one load | Gradle's 22 compile tasks: 40.9 and 56.3 s | the call in one JVM: 16.3 and 20.3 s fresh, 12.4 to 14.7 s warm |
| Bytes compared with Gradle's output | 24 of 24 identical | 24 of 24 identical |

## 2. Why we need it

### The problem at `670e4e8e14`

- **One embedding per JVM.** `EmbeddingSupport` was a process singleton, configured once, from `configure` or
  from `XDK_HOME`, and guarded by a static lock. A JVM could compile against one core repository only. Several
  hosts need more than one:
  - the language server, whose bundled XDK differs from a workspace's own libraries;
  - test JVMs that compile against fixture libraries;
  - a Gradle daemon serving builds with different XDKs.
  The only way around it was a class loader per repository. The plugin does that today
  (`DirectRuntimeBuildService`, one loader per javatools classpath), but it is not an API.
- **No call compiles a set of modules.** Every host built its own:
  - **The command line** compiles all its targets in one pass, in one build repository. It has no order, one
    error stops every target, and nothing is written.
  - **Gradle** runs one compile task per project, forked or through the launcher in a build service.
  - **The language server's embedded build** compiled each module in a `compileModule` call of its own, against
    its dependencies' artifact bytes, which were serialized and read back for every compile.

  None of them could order modules by their imports, compile an import cycle as one group, report per module, and
  keep going past a failed module in a way a host can use.
- **Unenforced and unsafe state.**
  - Two instances that both run modules overwrite each other's runtime statics. The review's demonstration
    crashed with a NullPointerException in the template statics.
  - `TypeConstant.s_setRecursions` was an unsynchronized `HashSet`, written by every compile.
- **Memory.** The first version of the call kept every module's compile state reachable until it returned, and
  after it through the result: 1.2 GB for the XDK.

### What the branch is for

- **One compile path for every host.** The server, the Gradle plugin, tests, and a future one-pass XDK build
  compile modules through the same ordered, per-module pipeline. Its output is the command line's, byte for byte.
- **Several embeddings in one JVM.** Each has its own core repository, closed when its host is done with it.
- **A compile in one JVM that is faster than Gradle's forked tasks.** The XDK compiles 2.5 to 3 times faster
  than Gradle's tasks at the same load (section 6), with a heap that holds about one group's compile at a time.
- **An API shape settled before 0.5.0.** Names, records, callback signatures and the default instance are hard
  to change once 0.5.0 is published.

## 3. The design

### 3.1 Instances

| Question | Answer |
|---|---|
| How one is made | `new EmbeddingSupport(ModuleRepository coreRepo)`, or `EmbeddingSupport.forModulePath(List<File>)`. The latter builds a read-only repository over the path's directories and `.xtc` files, as `-L` does. An instance is configured from the start: `configure` accepts only the same configuration again. |
| How it is keyed | By the host. There is no registry, which would be JVM-wide state of its own, with the question of who closes what. A host that serves several module paths, such as a Gradle build service, keeps a `Map<List<File>, EmbeddingSupport>`. |
| How it is closed | It is `AutoCloseable`, and `close()` may be called more than once. It closes the instance's runs that their hosts have not closed, waits for a compile in progress, and shuts down the instance's interpreter. After that, compiles and runs throw `IllegalStateException`. The default instance refuses `close()`: it lasts as long as the JVM. |
| What it owns | Its configuration (core repository and injector), its connector (the interpreter, if it ran something) and its lock. Every compile already makes its own repositories for each attempt. |
| Threading | One compile at a time per core repository object: every instance over that object shares one compile lock, which `close()` also takes (section 3.8). Instances over different repository objects compile at the same time, and a test does that. |
| Runs | One instance per JVM may run modules at a time. This is enforced: the first instance to start an interpreter claims the runtime, a second one gets an exception, and closing the first releases the claim. The claim and the connector's creation are under one static lock, so two instances that start at once cannot both get in. |
| Default instance | `EmbeddingSupport.instance()` and `configure` stay, with unchanged behavior, documented as the process default for a host with one core repository. |

### 3.2 The module-set call

```java
// EmbeddingSupport
public ModuleSetBuild compileModuleSet(ModuleSet set)
public ModuleSetBuild compileModuleSet(ModuleSet set, ModuleSet.Planner planner)
```

A `ModuleSet` holds:
- its members, each a module's sources with the listener for its diagnostics;
- an optional input repository of compiled modules that the sources may import;
- the options for all of them: version, timestamp and warnings.

The call runs in these steps:

1. **Order.** The call loads each source module once to learn its name and imports (section 3.3), then drops it.
   - It orders the modules by Tarjan's strongly connected components over the import graph, dependencies first.
     Where the imports leave the order free, the members' order decides.
   - Every module also depends on `ecstasy.xtclang.org` and `mack.xtclang.org` when the set holds them, because
     the compiler links both into every compile. So those two, which need each other, form one group.
2. **Plan.** When a group's turn comes, the listener's `plan(Turn)` is asked for each of its modules. The answer
   is one of:
   - `COMPILE`;
   - `SKIP`;
   - `reuse(bytes)`: the file of a module the host compiled earlier from the same inputs.

   A group compiles when one of its modules is to be compiled. It is skipped when one is to be skipped, and reused
   only when all of them are.
3. **Compile.** The group's sources are loaded again and compiled in one attempt of their own. The attempt uses a
   subclass of the command-line `org.xvm.tool.Compiler`, so it is the command line's pipeline, run against
   `LinkedRepository(BuildRepository, earlier outputs, input, core)`, filtered by what the group may see
   (section 3.5). A source module of the set therefore shadows a compiled module of the same name.
4. **Write back.** What the group compiled to is stamped with the version and timestamp, written to bytes, and
   read back, all or nothing per group.
   - Later groups link against the module read back, which is exactly what Gradle's next task would read from
     disk. The call keeps that copy only while a group to come needs it, directly or through a module it links.
   - None of the group's own structures outlive it. Those structures hold the group's copies of every module it
     links.
5. **Finish.** `finished(Done)` is told of each module of the group, after the whole group is done. Then the call
   drops the group's sources and compile state.
6. **Result.** A `ModuleSetBuild` holds each module's `Outcome` in build order. An outcome holds the module's
   file, a `ModuleFile` of bytes, not a module (section 12.5). `write(dir, naming)` writes the modules that
   compiled or were reused, and deletes the earlier file of a module that did not.

**How a module can end** (`ModuleSetBuild.Status`):

| Status | Meaning |
|---|---|
| `COMPILED` | It compiled, and its module is in its outcome. |
| `REUSED` | A module read from the bytes the host gave took its place. |
| `FAILED` | Its sources did not load, or its group did not compile. Its listener heard why. A module whose own listener asks to stop because of the module's own errors, a fatal error or a full error budget, also ends here (commit `e3b4bd751a`). |
| `SKIPPED` | The host said so, or a module it imports or compiles with did not compile. It hears EMB-9, which names where the failure began. |
| `CANCELLED` | The host's listener asked to stop for the host's own reason, such as a stale request, and the module heard nothing more. A module that needs it hears EMB-13. |

**Diagnostics per module.** Each module's diagnostics go to its own listener, through a wrapper that applies the
warnings option:
- `SUPPRESS`, as `--nowarn`: warnings are not delivered.
- `REPORT`: warnings are delivered, and the module compiles.
- `AS_ERRORS`, as `--strict`: warnings are delivered, and the group does not compile. The module with the warning
  hears EMB-11, and its group-mates hear EMB-9 naming it.

The wrapper also records the worst severity, for the group's stop decision.
- The tool's own error logs reach every module of the group as EMB-5 with the cause. An example is a crash in code
  generation.
- A host listener that throws fails its own module only. The call throws that exception once the group is done.

**Error codes the branch adds:**

| Code | Message |
|---|---|
| EMB-9 | Module "{0}" was not compiled: it needs {1}, which did not compile{2}. |
| EMB-10 | More than one module of the module set is named "{0}". |
| EMB-11 | Module "{0}" was not compiled: warnings are errors. |
| EMB-12 | No source file of module "{0}" was found for {1}. |
| EMB-13 | Module "{0}" was not compiled: it needs {1}, whose compilation was cancelled. |
| EMB-14 | The module that the host gave to reuse for "{0}" is "{1}". |
| EMB-15 | Module "{0}" was not compiled: its sources changed while the module set compiled: {1}. |
| EMB-16 | Module "{0}" imports "{1}", which this build has, but "{1}" is not among the modules that "{0}" may see: a dependency of "{0}" on "{1}" is missing. |

**Compared with the command line:**

| Case | Command line | `compileModuleSet` |
|---|---|---|
| Order | None. All targets compile in one pass. | By imports, in groups. Import cycles compile together. |
| Errors | Any error stops every target, and nothing is written. | A failure stops its group only. Its importers are SKIPPED with EMB-9, and independent modules compile. |
| `--set-version`, `--timestamp` | Stamped at emit. | `Options.withVersion` and `withTimestamp`, stamped after each group. Later groups link against the stamped modules. |
| `--strict`, `--nowarn` | Warnings abort at the end of the stage; the console does not print them. | `Warnings.AS_ERRORS` and `SUPPRESS`, per module, as above. |
| Up-to-date checks | Skips targets whose binary is newer than their sources. | Always compiles, unless the host plans `reuse` or `SKIP`. |
| Output names | The source file's name. `--qualify` does nothing on master (#824, fixed by #827). | `write(dir, Naming)`: the source file's name, or with `Naming.QUALIFIED` `<module name>.xtc`. |
| `-ea` | Changes the output: runner.xtc loses 3 annotations' default arguments (#825). #828 and #834, both open, fix it. | The same compiler, so the same until one of them lands. The Gradle prototype's loader runs with assertions on, so its output is the fork's either way (section 12.6). |

### 3.3 Sources on demand, and lazy loading

A source module gives the call a `Supplier<ModuleInfo>`, not a `ModuleInfo`. This is the API change that ended the
retention: a `ModuleInfo` holds its module's source trees, and a compiled tree reaches every structure the compile
made. Under the old shape, the set and every outcome held the `ModuleInfo`, and through it all of that.

The supplier's contract, from `SourceModule`'s Javadoc:
- **When it is asked.** Only while the call runs, never before, and at most twice per call:
  - once as the call orders the modules;
  - once when the module's group compiles.
- **When it is not asked again.** A module that does not load the first time, or that its turn skips, reuses or
  cancels, is asked only once.
- **What it must answer.** Each answer must be a fresh `ModuleInfo` of the same sources, which no other source module
  answers and which was not loaded before. Otherwise the call throws `IllegalArgumentException`.
- **Failure.** A supplier that throws, or answers null, ends the call.
- **Changed sources.** If a module's sources have another name or other imports at its turn than when the set was
  ordered, the module fails with EMB-15, which names the difference. It never compiles out of order.
- **Retention.** After `finished` returns, the call holds nothing of the module's sources or compilation. It keeps
  the module's file in its outcome. It keeps the module read back only while a later group needs it. What the
  host keeps is the host's business: the language server keeps each `Compilation`, by design.

**Why two full loads, not a header scan.**
- Loading and ordering all 24 XDK modules takes 0.2 to 0.7 s of a 12 to 17 s compile. Total times are the same
  with and without the second load.
- A full load gives the imports by the very code that compiles the module. A scanner of `package ... import`
  across a module's files could miss one and then fail a valid module.

### 3.4 Plans

```java
public sealed interface Plan {
    Plan COMPILE;  Plan SKIP;
    static Plan reuse(byte[] bytes);             // a module's file: the call reads a module of its own each time
    record Compile();  record Skip();  record Reuse(byte[] bytes);
}
```

- **A module to reuse is given as the bytes of its file, never as a module object.** The copies a compile makes
  of a module it links share a few objects with it that are not safe for concurrent use (section 3.8). So a
  module object of the host's would be shared by the call and by whatever else used it at the same time.
  `reuse(ModuleStructure)` was dropped for that reason (`a6444cb288`).
- **The bytes are also what both hosts have:** the server its artifact cache, and Gradle the previous `.xtc`
  file.
- **The reused module's name must match**, or the module fails with EMB-14.
- **The host's reuse key must cover the options,** because a reused module is not compiled again with them. With
  a version set, the call stamps its own module with it.

### 3.5 Visibility

Each source module says which modules it may link, through a sealed type (commit `cfff39112a`). Each visibility has
exactly one form, since `only(Set.of())` answers `NONE` and `Only` refuses an empty set:

```java
public record SourceModule(Supplier<ModuleInfo> sources, ErrorListener errs, Visibility visible) {
    public SourceModule(Supplier<ModuleInfo> sources, ErrorListener errs) // Visibility.ALL, as on the command line
}

public sealed interface Visibility {
    Visibility ALL;                                  // every module of the set and of the input repository
    Visibility NONE;                                 // none of them: only the core repository's and the system modules
    static Visibility only(Set<String> names);       // those modules alone; NONE for no names, which says the same
    boolean sees(String name);
    record All(); record None(); record Only(Set<String> names);    // Only refuses an empty set: that is NONE
}
```

**The rule.**
- A source module sees the modules of the set and of the input repository that its visibility names.
- It always sees the core repository's modules and the system modules.
- A group links only what its modules may see, because the call filters the earlier outputs and the input
  repository by the group's visibility.

So a module compiled through the call links exactly what Gradle's build of it would put on its module path. That
was the third review's finding E: the first version let a module link any earlier module of the set, and could
reuse it stale after an undeclared module changed.

**What a module that imports one it may not see hears.** The call knows the difference. Before a group compiles,
it finds the imports that exist in the set or the input repository but that this module may not see, and reports
each as EMB-16 (`EmbeddingSupport.ERR_NOT_VISIBLE`, commit `ce62c751e9`):

> Module "A" imports "B", which this build has, but "B" is not among the modules that "A" may see: a dependency of
> "A" on "B" is missing.

- **A module that exists nowhere** keeps the compiler's COMPILER-24, "Cannot find a module".
- **Gradle's own build** can only say "Cannot find a module", because there the module is not on the module path
  at all. The language server, through the call, knows the module is in the build, and says so.
- **Either way the module fails.** It is not skipped as a failed dependency, even when the module it may not see
  failed too.
- **Tests** cover a set module (also one that failed), an input-repository module, and a module that exists
  nowhere.

`SourceModule`'s Javadoc on it:

> A source module says which modules it may see, as a Gradle project's dependencies say which modules its module
> path holds: the modules of the set and those of the input repository that its `Visibility` names, besides the
> core repository's and the system modules, which every module sees. A module that imports a module of the set or
> of the input repository that it may not see fails with `ERR_NOT_VISIBLE`, which names both and says that a
> dependency on the imported one is missing, also when that module failed; it is not skipped for it. A module
> that imports a module that is nowhere hears the compiler's "Cannot find a module". Its group links only the
> modules that its modules may see.

**The language server** gives each source module the module's configured closure plus the binary dependencies, as
`Visibility.only(names)`. Its earlier workaround, compiling such a module a second time alone against its
closure, is gone.

### 3.6 What stays JVM-wide

- **The compiler side.** `TypeConstant.s_setRecursions` is now a concurrent set and `Op.NO_ARGS` is final. The
  label counters are atomic and transient, and `PackedInteger.CACHE` is a benign racy cache. Per-thread pools stay
  per thread. Two instances over the same repository object share its source modules' lazy state, so they must be
  serialized as one.
- **The runtime side.** 285 per-runtime statics in 155 classes remain, listed field by field in
  [appendix B](#appendix-b-the-runtimes-jvm-wide-statics) (and by class in parallel-runtime.md). That is why only
  one instance runs modules at a time, now enforced. Running from several instances at once needs those
  statics gone first, estimated at 25 to 35 engineer-days.
- **Process effects.** The terminal, `System.exit` on Ctrl-C, `xvm.*` system properties and the failure reporter
  are per process, whatever the instance.

### 3.7 The language server's port

- **One instance of its own.** `XdkLibraries.support`, over the bundled XDK, is also the configured process
  default, so code and tests that ask for `EmbeddingSupport.instance()` see the same object.
- **The embedded build on the call.** `buildClosure` puts the build's closure into one `ModuleSet` and calls
  `compileModuleSet` once, through a new `CompilerCalls.compileSet` boundary, traced as
  `EmbeddingSupport.compileModuleSet`.
  - Each source module's supplier answers a fresh replay of the sources the server captured.
  - Each source module's visibility is the module's configured closure plus the binary dependencies.
- **The server's decisions, in the listener.**
  - `plan` does what `compileInClosure` did before each module:
    - a stale request throws `CancellationException`;
    - a module that lacks a declared dependency is skipped;
    - a module whose captured sources and dependency revisions match an earlier compile is reused, from its
      artifact bytes.
  - `finished` builds the same `ModuleAnalysis` as before, by the outcome's status, through `analyzeCompiled`.
    Its semantic views log to the listener the compile used (`Done.errs`).
- **Editor analysis is not on the call.** `compileNow` still compiles one module per call. Moving it is the next
  step towards one compile path inside the server too.
- **Behavior differences,** all on misconfigured graphs:
  - **Undeclared imports.** A module that imports a set module its configuration does not declare now fails as in
    Gradle's build (section 3.5). The first version of the port compiled it.
  - **Reused modules are parsed.** The call needs every module's imports to order the set, so a reused module's
    sources are parsed. Before, they were not read at all. Section 6 gives the cost.

### 3.8 Concurrency: parallel-compiler.md, checked

`doc/parallel-compiler.md` describes what compiles in one JVM share and when sharing is unsafe. Level by level,
for this branch:

| Level | What compiles share, per parallel-compiler.md | On this branch |
|---|---|---|
| (a) Instances over different core repositories | Only the JVM-wide statics (its 3.4) | **Safe.** `s_setRecursions` is concurrent, here and in #826. The `_` counter that made output depend on earlier compiles is gone (#778). The label counters are atomic and never reach the bytes, and the `PackedInteger` cache is benignly racy. `EmbeddingInstancesTest` runs two instances through six concurrent rounds. A pass shows no interference, not its absence. |
| (b) Compiles that share a core repository | The source modules (3.2). Objects that `Constant.adoptedBy`'s shallow clone carries into every copy, such as `TypeConstant.m_cRecursiveDepth`, which can raise a spurious "Infinite loop" in another compile (3.3). The versioned-import path that skips the copy (2.5). | **Not fixed; avoided.** One compile at a time per core repository object: every instance over that object shares one compile lock (`d8c4d98ba6`), and the module-set call holds it for the whole call. Before that commit, two instances over one repository object each had a lock of their own and could compile at once. The versioned-import defect exists even for serial compiles, as on master, but no source in the tree uses `import … v:`. |
| (c) A compile during a run | The source modules, the clone-carried objects and the statics. In addition, a run writes the module it is given, which renumbers its constants. | **Unchanged.** The language server runs programs in worker JVMs, as before. For other hosts nothing changed. A future in-daemon Gradle mode keeps runs on the Runner, or serializes them (section 13.2). |
| (d) Parallelism inside one compile | — | **None.** Groups compile one after another on the calling thread, and each copies what earlier groups compiled to. |

Three API rules follow from (b) and (c):
- **No module object of the host's reaches the call** (`a6444cb288`). `Plan.reuse` takes the bytes of a module's
  file, and the call reads a module of its own from them each time. A host's module object would have been a
  source that the call copies, shared with the call's copies and with whatever else used it.
- **No module object of the call's reaches the host** (`0e8143b447`). An outcome holds its module's file, bytes,
  and `ModuleFile.read()` gives the host a module of its own each time. `write` writes bytes and touches no
  module. Before, outcomes held the read-back modules, which a host had to serialize with the instance's
  compiles if it compiled against them or ran them (`efba6e61bc`).
- **Equal but distinct repository objects count as two.** Two `DirRepository` objects over one directory, for
  example, each load modules of their own, so they share nothing.

The fix plan in parallel-compiler.md would make concurrent compiles on one repository safe, which parallel
groups need (section 13.1). This branch does not attempt it.

## 4. Records, and why they could have been classes

**What a record is.** A Java record (Java 16 and later) is a final class whose state is exactly the list of
components in its header:

```java
public record Turn(SourceModule sourceModule, String name, Map<String, Outcome> imports) {
    public Turn {                                      // the compact constructor: checks and normalizes
        requireNonNull(sourceModule, "sourceModule");
        imports = Collections.unmodifiableSortedMap(new TreeMap<>(imports));
    }
}
```

From the header, the compiler generates:
- the canonical constructor `Turn(SourceModule, String, Map)`;
- an accessor for each component: `sourceModule()`, `name()`, `imports()`;
- `equals`, `hashCode` and `toString` over the components.

Records cannot extend a class, and they have no other instance fields. They can implement interfaces and carry
static and instance methods. They also deconstruct in pattern matching:

```java
if (outcome instanceof Outcome(var sourceModule, var name, var source, ...)) ...
switch (plan) { case Plan.Reuse(var bytes) -> ...; ... }
```

So a record is the plain, immutable way to say "this value is these fields", and the API uses them throughout:
`ModuleSet`, `SourceModule`, `Options`, `Turn`, `Done`, `Outcome`, and the `Plan` variants.

**Why the review suggested classes (its R2).** A record's components are its public API, in three places: the
canonical constructor's parameter list, the accessors, and the order in which a record pattern deconstructs it.
Adding a component later is therefore a breaking change:
- every `new Options(...)` in a host no longer compiles;
- every record pattern that deconstructs it by position no longer compiles.

One can keep the old constructor beside the new one, which `Compilation` already does five times, but record
patterns still break. A final class with private fields, accessors and a builder or withers can grow without
breaking anyone. For types published in 0.5.0 that are likely to grow, Options above all, a class is the
conservative choice.

**The decision: records.** Records are simpler, immutable by construction, and the house style for new code.
The cost is real, but smaller than it looks for this API, because of who constructs each type:
- **`Turn`, `Done` and `Outcome`** are made only by the call. Adding a component breaks only a host that
  deconstructs them with a record pattern, which no host does today.
- **`Options`** is made by hosts through `Options.DEFAULT.withVersion(...)` and the other withers, not through its
  canonical constructor. A new component with a new wither leaves those hosts compiling.
- **`SourceModule` and `ModuleSet`** are made by hosts. Their convenience constructors and `SourceModule.of` keep host code
  compiling when a component is added, as the visibility component showed.

`ModuleSetBuild` stays a class. It holds the modules' bytes privately, and its output API is still open
(section 12).

## 5. The context objects

**Before:**

```java
Plan plan(Member member);
void finished(Outcome outcome, @Nullable Compilation compilation);
```

**Now:**

```java
Plan plan(Turn turn);
void finished(Done done);

record Turn(SourceModule sourceModule, String name, Map<String, Outcome> imports)
record Done(Outcome outcome, @Nullable Compilation compilation, ErrorListener errs)
```

**Why.**
- **An interface method cannot gain a parameter without breaking every implementer.** Each new fact a host needs
  would have broken every implementer of the callback interface, now `Planner`. A context object can gain a component, and implementers keep
  compiling, because they only call its accessors.
- **The host needed facts that the call had and did not pass.**
  - **Turn** gives the module's name, and the outcome of each module it needs from earlier groups: the modules it
    imports and the system modules. With those, a host deciding whether to reuse can see whether a dependency was
    just compiled again. The language server tracked dependency revisions itself, and Gradle would need it for
    reuse from an earlier `.xtc` file.
  - **Done** gives the listener the module's compile logged to, which applies the warnings option. A later phase
    of the host's own, such as the server's semantic views, can log through the same filter. Without it, under
    `SUPPRESS` that phase's warnings reached the host unfiltered. That was a finding the earlier round had to
    skip, because it needed this change.

**Their Javadoc as it now reads:**

```java
/**
 * What the host is told of a module whose turn has come, to plan what to do with it.
 *
 * @param sourceModule  the module
 * @param name          its name, as its source declares it
 * @param imports       the modules of the set that it needs and whose groups came before its
 *                      own, by name, in name order, each with its outcome: those it imports,
 *                      and the system modules of the set, which every module links. So a host
 *                      can tell, before it reuses the module, whether one of them compiled
 *                      again
 */
public record Turn(SourceModule sourceModule, String name, Map<String, ModuleSetBuild.Outcome> imports)

/**
 * What the host is told of a module once its group is done.
 *
 * @param outcome      the module's outcome
 * @param compilation  everything the attempts to load and compile it produced, as
 *                     {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}
 *                     answers it, or null when it was reused, skipped, or cancelled before its
 *                     group compiled. A module that failed before its group compiled, as one
 *                     that did not load or that imports a module it may not see, has what its
 *                     loading produced, which may be nothing
 * @param errs         the listener that the module's compile logged to, which a host's later
 *                     phase of the same compilation, such as an analysis of its structures,
 *                     logs to as well: it delivers to the source module's listener what the
 *                     warnings option lets through, and answers for what the compile delivered
 *                     too. What the source module's listener throws as the host logs to it
 *                     after the call has told it of the module is the host's: it propagates
 */
public record Done(ModuleSetBuild.Outcome outcome, @Nullable Compilation compilation, ErrorListener errs)
```

`Planner.plan(Turn)` is asked only of a module whose sources loaded and whose dependencies in the set compiled or
were reused. It must not answer null.

**Their names were placeholders. They are kept,** a decision of 2026-11-30 (section 11). The alternatives
were `PlanContext` and `FinishContext`, or `Pending` and `Finished`.

## 6. Measurements

All on one 10-core machine shared with other work, so the figures are ranges, and only comparisons run back to
back mean much. The 1-minute load average is given with each.

### 6.1 Memory: the XDK through the call

`XdkModuleSetHarness` compiled all 24 modules from source, one compile per JVM, with
`java -ea -XX:+ExitOnOutOfMemoryError` and the same flags each time, at load 16 to 19.
- **Smallest `-Xmx`:** the smallest value tried under which the harness still compiles everything byte-identical
  to Gradle's.
- **Histogram:** `jcmd GC.class_histogram` of the live objects as the last group begins. jcmd runs a full
  collection first.

These are indicative figures, not the live set over time.

| State | Smallest `-Xmx` | Runs out at | Live heap, last group begins | Largest parts |
|---|---|---|---|---|
| Before, at `cf172c15aa` | 1536m | 1280m | 1243 MB | the earlier groups' type information: `ConcurrentHashMap$Node` 195 MB, `HashMap$Node` 134 MB, `MethodBody` 93 MB, `MethodInfo` 49 MB, `PropertyBody` 40 MB; 414 MB constants; 66 MB structures; 31 MB AST nodes |
| Sources on demand (design A) | 448m | 416m | 47 MB | 10 MB constants, 16 MB maps and arrays, 13 MB strings and bytes, 0 MB AST |
| Plus lazy loading (design B) | 416m | 384m | 44 MB | about the same |
| Plus outcomes that hold files (`0e8143b447`) | not measured; the peak is unchanged at 300.6 MB live | | 30.3 MB | the compiler's outputs 15 MB, only what the last group links: ecstasy 13.6, collections 0.7, xunit 0.6 |

**As the first group begins:**
- under A, 96 MB: every module's trees, loaded before any compiles, with 23 MB of AST nodes, 9 MB of tokens and
  sources, and 30 MB of strings and byte arrays;
- under B, 10 MB.

**What each step bought.**
- **Design A bought nearly all of it.** What filled the heap was the compile state of every earlier group, not
  the parse trees.
- **Design B saves every pending module's trees** during the first and largest group's compile: about 90 MB for
  the XDK, and 32 MB less smallest heap. The share is larger for a workspace of many large modules.
- **What now sets the floor.** As the first group begins under B, the heap holds 10 MB. So nearly all of the 416m
  is the compile of ecstasy with mack itself. Lowering it further is work inside the compiler, not in this API.

### 6.2 Time

**The XDK, all 24 modules from source, through the call:** `XdkModuleSetHarness`, `-ea`, three compiles in one
JVM, the first being the JVM's first.

| When | Load | Compile 1 | Compiles 2 and 3 |
|---|---|---|---|
| First version (`9dd9a4f8ae`), `-Xmx4g` | 83 to 106 | 19.8 s | 18.5, 22.9 s |
| First version, `-Xmx4g` | 72 to 110 | 29.4 s | 14.2, 14.9 s |
| After the review fixes (`40cf396018`) | 16 to 18 | 16.6 s | 13.0, 12.8 s |
| Sources on demand (design A) | 16 to 19 | 16.3 s | 13.0, 12.5 s |
| Plus lazy loading (design B) | 16 to 19 | 16.6 s | 12.9, 12.4 s |

- **Per group, in a warm compile:** ecstasy with mack 4.1 to 4.3 s, jsondb 1.8 to 1.9 s, json 1.0 s, `_native`
  0.9 to 1.1 s, xenia 0.9 to 1.1 s, web 0.7 to 0.8 s, the others under 0.6 s each.
- **Loading and ordering** all 24 modules under B takes 681, 233 and 203 ms of those three compiles.

**Gradle, for reference:**
- its 22 `compileXtc` tasks rerun with `--rerun`, forked and in parallel, on a warm daemon: 51 s at load 117 to
  125;
- remaining.md section 7, 2026-11-12, unloaded: Gradle forked 35 s fresh and 32 s warm, against an in-memory
  harness's 15.5 and 12.1 s for 20 libraries.

**Back to back at one load** (commit `c24201f8df`'s code). The harness and Gradle alternated, with the 1-minute
load average taken before and after each:
- the harness: all 24 modules from source, `-ea -Xmx1g`, three compiles in one JVM, byte-identical 24 of 24 in
  both rounds;
- Gradle: its 22 `compileXtc` tasks rerun with `--rerun`, on a warm daemon in the default mode, timed as the whole
  invocation's wall time.

| Round | Load | Harness: compiles 1, 2, 3 | Load | Gradle |
|---|---|---|---|---|
| 1 | 43.8 → 27.1 | 16.3, 12.9, 12.4 s | 27.1 → 28.0 | 40.9 s |
| 2 | 28.0 → 15.9 | 20.3, 14.7, 13.5 s | 15.9 → 31.6 | 56.3 s |

So at the same load, a fresh JVM compiles the XDK about 2.5 to 3 times faster than Gradle's tasks, and a warm one
takes 12 to 15 s.
- **Per group in the warm third compile of round 1,** in ms: loading and ordering 192, ecstasy with mack 3,624,
  jsondb 1,479, json 834, xenia 824, `_native` 791, web 692, xunit_engine 576, xml 397, collections 355, and the
  rest 87 to 327.
- **The JVM's first compile** spends 5.6 s (round 1) and 7.5 s (round 2) on ecstasy with mack.

**The language server's embedded build,** at the head and at `670e4e8e14`, back to back, through the adapter, in
ms. In the rows that compile, the first figure is the warm-up build:

| Fixture | Build | Head (load 31.5 → 90.1) | Before the branch (load 90.1 → 99.0) |
|---|---|---|---|
| the tour's `cardGame` | compiles | 845; 308, 262, 263, 224, 220 | 853; 323, 264, 268, 222, 211 |
| `cardGame` | reuses everything | 7, 5, 5, 5, 6 | 3, 3, 3, 3, 2 |
| `Base` ← `Middle` ← `Top` | compiles | 181; 154, 175, 151, 158, 143 | 185; 153, 168, 148, 169, 175 |
| `Base` ← `Middle` ← `Top` | reuses everything | 2, 2, 2, 2, 2 | 2, 1, 1, 2, 2 |

- **A build that compiles costs the same as before the branch.**
- **A build that reuses everything costs 2 to 3 ms more:** one load of each reused module, for its imports.
- **Lazy loading's second load costs a reused build nothing,** because a reused module is not loaded again at its
  turn.

An earlier measurement, at the first version, gave the same picture.

### 6.3 Correctness

- **Byte identity.** Gradle's own XDK output against the call's, file by file: 24 of 24 identical with `-ea`, in
  every run above that completed. Without `-ea`, runner.xtc differs by 6 bytes with the same structure (#825).
  With #828 (open), which keeps asserts from changing state, or #834 (open), which makes the compiler's result
  independent of early hashing, the XDK compiles to the same bytes with and without `-ea`, 24 of 24.
- **Tests.**
  - The embedding API's classes, with ServiceShutdownTest and SharedCompilerStateTest:
    191 tests at the head, 0 failures, 0 skipped; the whole javatools suite, 706 tests, 0 failures, 42 skipped by
    annotation.
  - The language server's 19 affected classes, with all tags: 335 tests, 0 failures, 0 skipped.
  - In the review round, the whole javatools suite and the whole lsp-server suite without slow and heavy tests:
    691 and 2844 tests, 0 failures. They have not been rerun since.

## 7. What remains on the heap

**From the class histogram, as the last group begins (design B, 44 MB live).** The largest classes:

| Class | MB | Instances |
|---|---|---|
| `byte[]` | 10.6 | 94,457 |
| `ConcurrentHashMap$Node` | 5.9 | 183,403 |
| `StringConstant` | 2.7 | 66,527 |
| `Object[]` | 2.1 | 18,595 |
| `String` | 2.0 | 85,141 |
| `MethodConstant` | 1.8 | 22,833 |
| `ConcurrentHashMap$Node[]` | 1.5 | 1,112 |
| `MethodStructure` | 1.3 | 9,712 |
| `MultiMethodConstant` | 1.2 | 19,186 |
| `StampedLock` | 1.2 | 25,500 |
| `SignatureConstant` | 1.2 | 14,944 |
| `ParameterizedTypeConstant` | 1.2 | 10,556 |

Note that every histogram figure in this document includes 6.3 MB of the harness's own: it reads Gradle's
`ecstasy.xtc` for its version and timestamp and keeps it for the whole run.

**What the heap dumps show.** Three heap dumps of the harness at `936f90862e` were taken in the second of two
compiles in one JVM, at `-Xmx1g`, still byte-identical 24 of 24. They were analyzed by a small HPROF parser, whose
sizes match jcmd's histograms to within 1 to 2%, and exactly for byte arrays. The three points:
- (c) after the first group has compiled, before anything of it is dropped;
- (a) as the last group begins;
- (b) after the call returns, with the `ModuleSetBuild` still held.

**As the last group begins (a): 45.7 MB live.**
- **Each compiled module is held once, as its read-back copy.** No earlier group's compile state, type infos or
  syntax trees survive, and no copy linked into a later group remains.
- **The 23 read-back modules hold 30.5 MB,** ecstasy 13.6 MB of it. That is 8 times its file's size: 9.2 MB as
  first read back, growing as later groups link against it. The rest is mostly constant pools and their maps.
- **Then the bytes for `write`** (3.6 MB), the harness's 6.3 MB, and the JDK's own.

**The byte arrays (a): 92,967 arrays, 10.5 MB.**

| Held by | Arrays | MB | What they are |
|---|---|---|---|
| `String.value` | 83,653 | 3.9 | String contents, about 46 bytes each. Most are the methods' source text, which every `.xtc` carries for the debugger: about 45,000 of the 83,657 Strings and 3.6 MB of their 5.9 MB. Then identifiers and names, about 0.7 MB. Each module's constant pool has its own copies: 28,386 duplicate strings, 1.9 MB, such as "ecstasy" 194 times. |
| the bytes kept for `write` | 23 | 3.6 | each compiled module's file; ecstasy's alone is 1.69 MB |
| the JDK's central directory of the javatools jar | 1 | 1.3 | class loading |
| class bodies not yet expanded | | 1.0 | 0.79 MB the harness's copy of ecstasy; the call's 0.2 MB is byte ranges of the kept bytes of modules that nothing later imports |
| methods' op codes | 8,943 | 0.6 | compiled code |

By size: 91% of the arrays are 64 bytes or less and hold 3.5 MB; twelve arrays over 64 KB hold 5.5 MB.

**After the call returns (b): `ModuleSetBuild` held 35.4 MB.**
- 31.6 MB was the read-back modules, which only `Outcome.module` needed.
- 3.8 MB was the bytes, which are all `write` needs.

Since `0e8143b447`, outcomes hold only the bytes. At (b), the build retains 3.8 MB, and as the last group begins
the heap holds 30.3 MB instead of 44 (the harness's histogram, which includes its own 6.3 MB copy of ecstasy).

**The peak (c): 303 MB live, after ecstasy with mack has compiled.** This is what sets the 416m floor.

| Part | MB |
|---|---|
| Type infos | 175.5, of which 100 is JDK hash-map overhead, and `TypeInfoReal`'s two id caches alone are 45 |
| Constants | 54.5 |
| Syntax tree | 26.8 |
| Tokens and source text | 13.0 |
| Code generation | 6.3 |

What the call itself adds at the peak is under 4%: the read-back ecstasy and its bytes. Byte arrays are 14 MB of
the 303 MB.

**What could be cut, and what it would buy.**
- **Not keeping both the bytes and the read-back module: done** (`0e8143b447`, section 12.5). Outcomes hold bytes,
  and the call keeps a read-back copy only while a later group needs it. Measured: 35.4 MB down to 3.8 MB after
  the call, and 44 MB down to 30.3 MB as the last group begins.
- **The harness's copy of Gradle's ecstasy:** 6.3 MB from every figure the harness reports. A test-only fix.
- **Neither moves the 416m.** That needs smaller type-info maps, a compiler-wide change outside this API.
- **Smaller wins at the peak:**
  - sharing identical token strings: 3.9 MB;
  - one lock object per signature constant rather than one each: 4.3 MB.
- **The source text in every `.xtc`** is the debugger's, and it is the largest share of the strings. Whether it
  should load lazily is a question for the file format, not for this API.

**Tools we have for this.**
- **The language server** reports the heap that collections leave in use, through `xtc/languageServiceStatus` and
  a per-minute line in its log (`ServerHealth`, `HeapWatch`).
- **The IntelliJ playbook's probe** (`MemoryUi`) records the server process's `GC.heap_info`, `VM.metaspace` and
  the top 30 lines of `GC.class_histogram` through jcmd, in the container.
- **The embedding API** has `EmbeddingSupport.footprint()`. It is a cheap snapshot: modules in the repository,
  constants in a pool, type-info invalidations, and used heap. It is not a histogram.
- **The harness** takes class histograms and heap dumps by jcmd. That is test code (`701dac72e9`).

Not measured yet: the server's own peak for a multi-module embedded build. The server keeps each `Compilation` it
is handed, by design, so its peak is its own. The probe's `MemoryUi`, run in the container on a multi-module
workspace, is the way to measure it.

## 8. Implications

### 8.1 Why some changes break, and why the existing models do not carry over

**What breaks for code written against `670e4e8e14`, and why.** Very little breaks for existing callers.
`instance()`, `configure` and every compile method keep their signatures and behavior, so none of the 208 uses in
`lang/` changes. What breaks is either a narrowing or a rule that used to go unenforced:
- **`ensureConnector()` is package-private.** It exposed the interpreter's connector, which the new runtime claim
  must control, and nothing outside javatools calls it. The one test outside the package now reaches it
  reflectively.
- **A second instance that starts an interpreter gets an exception.** Before, it silently overwrote the first
  instance's runtime statics, and the review's demonstration crashed with a NullPointerException.
- **`ModuleCompiler` is removed** (`0aa8338631`), the user's choice for before 0.5.0. It was the embedding's
  second, compile-only entry point. Nothing outside javatools used it, and `new EmbeddingSupport(repo)` does
  what it did.
- **`EmbeddingSupport` is final** (`eb142c19a7`). The only subclass was an anonymous one in a test.
- **`configure` refuses a null repository and a closed instance.** Before, it accepted both and failed later
  somewhere else.

The remaining breaks are all on the branch's own API, which was never published. Its shape changed six times:
- `SourceSet` became `ModuleSet`;
- `Member(ModuleInfo)` became `Member(Supplier<ModuleInfo>)`;
- `plan(Member)` and `finished(Outcome, Compilation)` became `plan(Turn)` and `finished(Done)`;
- the nullable visibility set became a sealed type;
- `Plan.reuse(ModuleStructure)` was dropped, leaving `reuse(bytes)` (section 3.8);
- `Member` became `SourceModule`, `Listener` became `Planner`, and `Warnings.ERRORS` became `AS_ERRORS`
  (section 11).

Each of these is breaking for any host written against the earlier shape: today that is only the language server's
port and the tests, all moved in the same commits. The decisions still open in section 13 are breaking changes of
the same kind: a final class, the names, the output API, and a deprecated default. They fit only before 0.5.0
publishes the API, because after it every one of them breaks someone's build.

**Why the existing models do not work with this design.** Four models existed, and each fails the design at one
point:
- **The configure-once singleton.** It keeps one core repository per class loader and never ends. A host that
  needs a second repository, such as the language server beside a workspace's replaced libraries, has no way to
  get one. The runtime claim, which must be releasable, cannot be released by an object that lives as long as the
  JVM. So the instances had to be added beside it.
- **The language server's one `compileModule` per module.** Each module compiled alone, against its dependencies'
  bytes read back from artifacts, and the server kept its own order. That model cannot compile modules that import
  each other: ecstasy with mack, or an import cycle, must be one compile. It also cannot share one group's compiled
  outputs with the next without serializing them again for every compile. So the build moved onto the call.
- **The command line's one-pass compile of all targets.** It has no order, one error stops every target, and
  diagnostics go to one listener. It cannot report or keep going per module. So the call runs that pipeline per
  group instead of once.
- **The call's own first shape, which held the host's `ModuleInfo`.**
  - A `ModuleInfo` keeps the trees it loaded, and through them every structure compiled from them. A set and
    outcomes that hold it hold the whole compile: the 1.2 GB.
  - A `ModuleInfo` also serves one load, so it cannot be loaded once to order and again to compile.
  Lazy loading and the memory fix therefore needed a supplier, and that changed the shape of `Member`, now `SourceModule`.

**Users of connectors outside the embedding API need to change nothing.**
- The connector classes (`Connector`, `InterpreterConnector`, `JitConnector`) and the runtime are unchanged on
  the branch. Only the package-private `InterpreterControl` gained a method, a future for its close.
- The one place that creates connectors directly is the command-line `Runner`, in `org.xvm.tool`. It serves:
  - `xec` and the run and test commands;
  - through the launcher, the Gradle plugin's run and test tasks, forked or in the daemon (`DIRECT`, one class
    loader per javatools classpath);
  - the tests that run the Runner in their JVM, such as DebugOptionTest.
- The runtime claim is taken only in `EmbeddingSupport.ensureConnector`. So a connector made directly is neither
  counted nor refused, and the Runner behaves exactly as before.

The only code that must change is code that took its connector from `EmbeddingSupport.ensureConnector()`, which
is no longer public. It uses the instance's `run` and `runMethod` instead, which return a `Control`. Nothing in
`lang/` or `plugin/` did that.

The price of leaving direct connectors out of the claim: as before the branch, nothing detects a directly made
connector and an embedding instance running modules in the same class loader, although they share the runtime's
statics.
- The plugin keeps them apart by class loader.
- The language server runs only through its instance.

Counting direct connectors too would need the Runner to release the claim when it ends. Today it never shuts its
connector down, because its process ends. That is listed in section 13.

### 8.2 What follows from the design

1. **The API surface grows.** It adds `ModuleSet` and `ModuleSetBuild` with their nested types, eight error codes
   (EMB-9 to EMB-16), and on `EmbeddingSupport` a public constructor, `forModulePath` and `close`.
   - `ModuleInfo` gains `getDeclaredModuleName()` and `isSourceTreeLoaded()`.
   - `EmbeddingSupport.ensureConnector()` becomes package-private.
2. **Existing uses keep working.** `instance()` and `configure` keep their behavior: 208 uses in 82 files, 10 of
   them in main code, now on `XdkLibraries.support` in the server. Nothing is deprecated.
3. **Running modules is one instance at a time, enforced.**
   - A host that runs from two instances must close the first; otherwise the second gets an exception, where it
     used to corrupt the first. The statics that make it so are listed in
     [appendix B](#appendix-b-the-runtimes-jvm-wide-statics).
   - The default instance, once it runs, holds the claim until the JVM ends.
   - The command-line Runner builds its own connector and is not counted.
   - One test, ServiceShutdownTest, leaked a runtime and now closes its instance.
4. **One compile at a time per core repository object.**
   - A second compile waits, whether it is on the same instance or on another instance over the same repository
     object.
   - `close()` waits for a compile in progress on any of those instances.
   - The server compiles on one worker thread, so the lock never waits there.
   - Section 3.8 says why: compiles that share a repository's source modules are not safe at the same time.
5. **The host's sources must be replayable.** A supplier is asked up to twice and must answer the same sources
   each time. A host whose sources change in between gets EMB-15, not a wrong order. The server replays the
   sources it captured.
6. **Memory is the host's own.** The call holds about one group's compile state, plus the modules it compiled.
   What a host keeps from `Done` is the host's.
7. **The output is the command line's.** It is byte for byte the same, with the same `-ea` dependence (#825)
   until #828 or #834 lands on master. Until then, builds that compare bytes, or share a build cache between JVMs
   with and without `-ea`, see different modules from the same sources.
8. **The language server's behavior changes only on misconfigured graphs** (section 3.7). An undeclared import
   fails as in Gradle, with an error that says the dependency is missing (section 3.5). A reused module's sources are parsed for its imports.
9. **Callbacks come in dependency order, one at a time** (`3ddee5ee19`). `plan` for a module comes after `finished`
   for every module it needs, and no two callbacks overlap. The thread is unspecified; today it is the caller's.
   That leaves room to compile independent groups in parallel later without breaking hosts.
10. **Nothing changes in the Gradle plugin yet.**
    - The rename to `ModuleSet` keeps the API clear of Gradle's `org.gradle.api.tasks.SourceSet`.
    - The plugin's compile tasks are made per Gradle source set: the xtc source sets inherited from the Java
      plugin's `main` and `test`.
    - The server's build model keeps its own `SourceSet` class, its `sourceSets`, and the JSON keys that mean
      Gradle's source sets.
    - `plugin/` has no diff on the branch.
    - Section 12.2 says what existing Gradle builds see of this work and of errs, and section 12.3 where the call
      could fit into them.

## 9. Architectural changes

| Where | Change | Why it was needed |
|---|---|---|
| `EmbeddingSupport` | From a singleton with a static lock and static configuration, to instances with their own configuration, lock and connector. The default stays as one such instance. | Several core repositories per JVM, and a lifetime a host controls. |
| `EmbeddingSupport` | A static runtime claim (`AtomicReference` owner), taken in `ensureConnector` under a static lock that also covers connector creation, and released by `shutdownInterpreter`. | The runtime's statics allow one interpreter per class loader. Two concurrent starts crashed (observed). |
| `ModuleSetCompiler` (new, package-private) | Tarjan ordering. Per group, a subclass of the command-line `Compiler` over a `LinkedRepository` of the build repository, the earlier outputs, the input and the core repository, filtered by visibility. A diagnostics wrapper per module. Write-back and read-back per group. Two test seams, `CompilerFactory` and `ModuleFiles`. | The command line's pipeline, so the output is the same; per-module reporting; groups that cannot leak their state into later ones. |
| `ModuleSet`, `ModuleSetBuild` (new) | The public API: records, a sealed `Plan`, a `Planner` with context objects, and a sealed `Visibility`. | Section 3. |
| `ModuleInfo` | `getDeclaredModuleName()`: the header's name, null where `getQualifiedModuleName()` would guess. `isSourceTreeLoaded()`: single use. | Ordering and duplicate checks for modules that do not load; single-use sources. |
| Shared compiler state | `TypeConstant.s_setRecursions` made concurrent; `Op.NO_ARGS` made final. | The one real race between concurrent compiles. |
| `ModuleSetCompiler`: retention | Each group's library repository is a fresh `BuildRepository`, filled from the read-back modules that the group still needs, transitively, because linking a module links what it imports. | Outcomes hold bytes; read-back copies live only as long as a group needs them. |
| `EmbeddingSupport`: `CompileLocks` | A weak-identity registry of compile locks, one per core repository object. It holds its keys weakly, so it never keeps a repository alive. It compares by identity, because three repositories override `equals`, and a `WeakHashMap` keyed by one of two equal repositories would lose the lock when that one is collected. | Instances over one repository object must compile one at a time (section 3.8). |
| Server: `XdkLibraries` | `support` is an instance over the bundle and also the configured default. | One object per repository: two objects over one repository must be serialized as one. |
| Server: `XdkAdapter` | `compileInClosure` split into `closureStep`, `uncompiledAnalysis` and `recordStep`; `compileOne` into the compile and `analyzeCompiled`. `buildClosure` builds the embedded build on the call, and `builtAnalysis` maps each status. | So that the call's path and the editor's per-module path share the server's decisions and analysis code. |
| Server: `CompilerCalls` | `compileSet`, a boundary the tests can hook. | The tests hold or count compiles. |
| Server: `XdkDependency.capture` | An embedded build's artifact takes the outcome's bytes, instead of writing the module again. They were checked identical for all 75 compiled modules of the 19 test classes. | One serialization fewer per module, and the artifact is exactly the file. |
| `ModuleCompiler` | Removed; its `storeCompiled` helper moved into `EmbeddingSupport`. | One compile entry point, decided for before 0.5.0. |
| Server: `Diagnostic` | `BUILD_INPUTS_CHANGED`. | A build out of attempts says why. |
| `errors.properties` | EMB-9 to EMB-16. | Per-module reasons. |

## 10. Costs and savings

| | Before | Now | Notes |
|---|---|---|---|
| XDK compile, wall time, at one load | Gradle's 22 compile tasks: 40.9 and 56.3 s | the call in one JVM: 16.3 and 20.3 s fresh, 12.4 to 14.7 s warm | section 6.2: 2.5 to 3 times faster |
| Smallest heap for the XDK in one JVM | 1536m | 416m | section 6.1; before the memory work, at `cf172c15aa` |
| Heap held between groups | 1243 MB | 30.3 MB | as the last group begins |
| Heap the result holds after the call | 35.4 MB, after the memory work | 3.8 MB | `0e8143b447` |
| Server build that compiles | 211 to 323 ms (cardGame, warm) | 220 to 308 ms | section 6.2, back to back |
| Server build that reuses everything | 2 to 3 ms (cardGame) | 5 to 7 ms | one load of each reused module, for its imports |
| Second load per compiled module (design B) | | 0.2 to 0.7 s for the XDK's 24, within the noise | section 3.3 |
| Code | | main code +2959 −442 lines in 19 files (javatools, the server and the detekt baseline), tests +2104 −37 in 13 files; Javadoc is a large share | appendices C and D |
| Migration of existing uses | | none required | 208 uses keep working |

## 11. Decisions made, and why

| Decision | Choice | Why | By |
|---|---|---|---|
| How a host gets an embedding | Instances it creates and closes; no registry; the default kept | Several repositories per JVM; a registry would be JVM-wide state with no clear owner. | first round |
| Running from several instances | One at a time, enforced by a claim | The runtime's statics; silent corruption was observed. Lifting it is parallel-runtime.md's work. | review fix |
| Where the claim lives | In `EmbeddingSupport`, not in `NativeContainer` | The command-line Runner, which tests run in their JVM, never shuts its connector down. A guard there would refuse every later run. | review fix |
| `close()` with a run in flight | Closes the instance's runs, then shuts down | Refusing would keep the runtime claimed, and no other instance could ever run in that JVM. | review fix |
| Where compiles go | The command line's pipeline, per group | Byte-identical output, and one compiler to maintain. | first round |
| Groups | Strongly connected components of the imports, plus ecstasy with mack | Import cycles must compile together, and the compiler links ecstasy and mack into every compile. | first round |
| What later groups link | The module written and read back | Exactly what Gradle's next task reads, and no state leaks between groups. | first round |
| Sources | A supplier, owned and dropped by the call | Ended the 1.2 GB retention. | user, 2026-11-29 |
| Loading | Lazy: loaded at the group's turn; full loads, not a header scan | One group's trees at a time; the imports come from the code that compiles. | user (lazy); measurement (full loads) |
| Changed sources between loads | EMB-15, never an out-of-order compile | Correctness must not depend on the host's sources holding still. | design |
| Data types | Records | Simpler and immutable; the cost of adding a component is limited by who constructs each type (section 4). | user, 2026-11-29 |
| The set's name | `ModuleSet`, `ModuleSetBuild`, `compileModuleSet` | Gradle has its own `SourceSet`, which the plugin imports, and it means one project's source roots there. Nothing that means Gradle's or Java's source sets was renamed. | user, 2026-11-29 |
| Callbacks | Context objects `Turn` and `Done` | Extensible without breaking implementers, and they carry what a reuse decision needs (section 5). | user, 2026-11-29 |
| Visibility | A set per source module in the API, not the server's second compile | Lets Gradle and the server express the same rule; no second compile. | user, 2026-11-29 |
| Names, round 1 | `SourceModule`, `Planner`, `Turn` and `Done` kept, `Warnings.AS_ERRORS` | "Member" means a class member throughout the compiler, and `ModuleInfo` has member files. The callback interface returns decisions and sat next to each module's `ErrorListener`. `Turn` and `Done` read well nested in `ModuleSet`. "As errors" says what `--strict` does. | user, 2026-11-30; `f0ad25cc71` |
| The output API, round 2 | `Outcome` holds a `ModuleFile`; Gradle writes as groups finish; `write(dir, Naming)` | Bytes are the cheap part; read-back modules are 31.6 MB for the XDK and shared sources; Gradle owns its file names (section 12.5). | user, 2026-11-30; `0e8143b447` |
| The ordering promise, round 2 | weakened to dependency order, never overlapping, thread unspecified | Free today, and it keeps parallel groups possible without breaking hosts. The server's `plan` reads only its dependencies' results. | user, 2026-11-30; `3ddee5ee19` |
| `EmbeddingSupport` final, round 2 | final | Its locks, runtime claim and close order are invariants. Opening it later breaks nobody; closing it later would. | user, 2026-11-30; `eb142c19a7` |
| `instance()` and `configure`, round 3 | kept as the process default, not deprecated; their in-repository uses are migrated later | Deprecation is not breaking and can follow 0.5.0; about 143 uses would otherwise warn. | user, 2026-11-30 |
| `ModuleCompiler`, round 3 | removed before 0.5.0 | One compile entry point; nothing outside javatools used it. The suggestion was a deprecation; removal was chosen. | user, 2026-11-30; `0aa8338631` |
| Visibility's type | A sealed type for all, none, or a set of names | A nullable set cannot say "all" without null, and an empty set already means none. | user, 2026-11-29 |
| A module that exists but may not be seen | Its own error (EMB-16), naming both modules; COMPILER-24 stays for a module that exists nowhere | The call knows the module exists, so the message can say a dependency is missing, not that the module is. | user, 2026-11-29 |
| Reuse | Only `reuse(bytes)`, read fresh each call, with a name check; `reuse(ModuleStructure)` dropped | A host's module object would be a source the call copies, shared with the call's copies and with whatever else uses it (section 3.8). Gradle has files, and the server has bytes. | review fix; the object form dropped in `a6444cb288` |
| Compiles that share a core repository | One compile lock per repository object, shared by every instance over it | Two instances over one repository object could otherwise compile at once and hit the hazards of parallel-compiler.md (section 3.8). | `d8c4d98ba6` |
| A module whose own listener stops it for its own errors | FAILED, not CANCELLED | CANCELLED means the host stopped it. The server treats CANCELLED as a stale request, so a build with a fatal error would have been compiled again as if its files had changed. Found in this round, `e3b4bd751a`. | fix |

## 12. Gradle: existing builds, where the call fits, and an output API

This section has five parts:
- how the plugin compiles today;
- what existing Gradle builds see of this work: nothing from this branch, a little from errs;
- where the module-set call could fit into Gradle builds, in steps that change nothing by default until they are
  measured;
- what a Gradle compile on the call needs;
- a proposal for the output API it needs. This was the review's R7, and it has not been designed on the branch
  yet.

### 12.1 How the plugin compiles today

- **One `XtcCompileTask` per Gradle source set:** the xtc source sets inherited from the Java plugin's `main` and
  `test`.
  - Its modules are the source set's top-level `.x` files, plus `mack.x`.
  - Its module path is the source set's incoming module dependencies. `test` also gets `main`'s output.
  - It also declares the dependencies' module APIs as inputs (`XtcModuleApiTransform`), so a dependency change
    that keeps its API does not rerun the task.
- **Its output is one `@OutputDirectory` per source set.** File names come from four settings:
  - the default: the source file's name;
  - `qualifiedOutputName`;
  - `versionedOutputName`;
  - arbitrary rename pairs (`outputFilename(from, to)`), which `finalizeOutputs` applies after the compile by
    renaming files.
- **It runs the compiler in one of two ways:**
  - `DIRECT`: in the daemon, through the launcher, in a build service with one class loader per javatools
    classpath;
  - `ATTACHED`: forked.
  The task fails on a non-zero exit code. Diagnostics go to Gradle's log.

### 12.2 What existing Gradle builds see

Existing builds keep their build files, and they work as before. That holds for the XDK's own build and for
pure-XTC repositories that use the published plugin and XDK, such as platform.

**This branch** changes nothing in the plugin, the build logic or any build file. Its diff touches only javatools,
the language server and docs, and Gradle does not use the module-set call.

**Its base, errs (#693), compared with master:**
- **No DSL is removed or renamed.** The one addition is optional: `xtcRun` and `xtcTest` gain `debug` and
  `debugAgent`.
  - They default to the Gradle properties `xtcDebug` and `xtcDebugAgent`, which an IDE sets when it debugs a run.
    Unset, nothing changes.
  - A `DIRECT` run refuses them, since the debugger's agent would run in the Gradle daemon.
- **One change of behavior: compile results are no longer shared between checkouts.** The compile task's sources
  are now keyed by absolute path, not relative path.
  - The reason: the compiler records each module's source directory, by which the debugger finds the module's
    files.
  - The effect: Gradle's build cache does not reuse a compile made in another checkout or directory, such as a CI
    cache restored to another path.
  - Up-to-date checks within one checkout are unchanged.
- **The XDK's own build file** lists its 22 `xtcModule` dependencies as one version-catalog bundle: the same
  modules.
- **The rest is internal to this repository:** build logic for the IntelliJ plugin, the Marketplace and
  test-report pruning.

**Defaults.**
- **The plugin's execution mode is `ATTACHED`, on master and errs alike:** a forked JVM per compile task.
- **`DIRECT` stays opt-in.** It compiles in the Gradle daemon, through the launcher, in a build service with one
  class loader per javatools classpath. A build chooses it per task, or build-wide with the Gradle property
  `xtcDefaultExecutionMode`, without editing a build file.
- **"Embedded" is the default only for the editors' own Build and Run,** in IntelliJ and VS Code. Their modes are
  Embedded (the default), Automatic (Gradle when the project has a Gradle build) and Gradle.
  - **Embedded** compiles the workspace's modules in the language server, against its bundled XDK. Of a project's
    Gradle build it applies only `xtcRun`'s and `xtcTest`'s run settings, from the imported model. Compile
    settings such as strict, version stamping and output renames do not apply, so an editor build can differ from
    the Gradle build in those.
  - **A project that builds the XDK's own libraries,** such as the XDK repository, builds with Gradle whatever the
    mode.
  - **The command line and CI are untouched.**

### 12.3 Where the call fits

**The XDK compiled in one JVM is not a special case, and no real build uses it.** It is `XdkModuleSetHarness`, a
test.
- It runs the general call on the largest set we have, to prove byte-identity with Gradle's output and to measure
  time and memory.
- The call has no XDK-specific path. The only XDK-ish rule is that ecstasy and mack compile together when a set
  holds them, because the compiler links both into every compile.

**The call's one user in production is the editors' embedded build.** It compiles the workspace's own modules.
The bundled libraries are never compiled: they ship as `.xtc` files and serve as the core repository.

**For Gradle,** the plugin already has the switch it needs: the execution mode. The path below changes nothing by
default until it is measured.

1. **Port `DIRECT`'s compile onto the call.**
   - The existing build service keeps one embedding instance per module path, warm across tasks, and closes them
     with the build.
   - Each compile task compiles one `ModuleSet`: its Gradle source set's modules, with its module path as the
     input repository.
   - Build files do not change. It is opt-in, by `xtcDefaultExecutionMode` or per task.
   - The output API of section 12.5 lets the task write each module under its own naming rules.
2. **Measure it on the XDK and on platform.**
   - The 2.5 to 3 times of section 6.2 compares one JVM that compiles everything in one call with 22 forked JVMs.
   - How much of that comes from a warm JVM per task, which step 1 captures, and how much from compiling
     everything in one pass, which step 1 does not, has not been measured.
   - Platform and other pure-XTC repositories compile against the published XDK, so in-daemon compiling is all
     they can gain.
3. **Only if one pass matters: a dedicated compile task in the XDK's own build.**
   - It compiles all the XDK's libraries as one `ModuleSet` and writes each library project's output directory,
     declared as its outputs.
   - It crosses Gradle's project boundaries, which Gradle's model of per-project outputs resists.
   - It would be the only real special case, and only the XDK's build file would carry it.
4. **Make it the default only on evidence,** because the risks are real:
   - **`-ea` changes the output (#825).** Gradle's forked compiles run with assertions on, and a daemon usually
     runs without them, so in-daemon compiles could differ by bytes, as runner.xtc does by 6. #828 and #834, both
     open, fix the cause. The prototype also switches assertions on in its compile-only loader, which gives the
     fork's bytes either way (section 12.6).
   - **Memory in the daemon.** The ecstasy group peaks at about 300 MB live (section 7). A parallel build that
     compiles several large modules at once needs that per compile in the daemon's one heap. A forked compile has
     a heap of its own.
   - **Failure blast radius.** A compiler crash or leak in the daemon affects the whole build, not one forked
     task.
   - **Parallelism.** Compiles on one instance run one at a time. Tasks with different module paths get instances
     of their own and run in parallel, at their memory cost.

**So, for existing Gradle builds:**
- nothing changes now;
- the first change would be an opt-in in-daemon compile on the call, with build files unchanged;
- a change of the default waits for #828 or #834 on master, and for the daemon's memory figures, of which
  section 12.6 has the first.

### 12.4 What a Gradle compile on the call needs

1. **The task owns the file names.** The plugin's naming rules (versioned names, rename pairs) are richer than the
   command line's two. The API should hand the host the bytes and let the host choose the file, instead of
   renaming after the fact.
2. **Each module written as its group finishes.**
   - A failure later in the set still leaves the earlier modules written.
   - The daemon, whose heap the whole build shares, does not hold every module's bytes until the end.
   - Write-back is already all or nothing per group, so a group's files are consistent.
3. **Reuse from the previous `.xtc` file.** With Gradle's incremental inputs, a task with several modules could
   reuse the unchanged ones through `Plan.reuse(bytes)`, using `Turn.imports` to see that their dependencies did
   not compile again. The API has what this needs.
4. **Outcomes a task can fail on, with each module's reason.** The statuses and per-module listeners already give
   this.
5. **Options per task, not per write.** Version, timestamp and strictness are the task's properties, as in
   `Options`. The qualified-names flag is about file names, so it belongs with the naming, not in `Options`.
6. **Optional: the module's API fingerprint at compile time,** so the API transform need not read the file back.
   This is not needed for a first port.

### 12.5 The output API: decided 2026-11-30, built in `0e8143b447`

```java
// ModuleSetBuild.Outcome holds the module's file instead of the module
public record Outcome(SourceModule sourceModule, @Nullable String name, String source, @Nullable String sourceFile,
                      Status status, @Nullable ModuleFile file, List<String> group, Set<String> failedDependencies) {
    public String fileName(Naming naming)          // the command line's names
}

// the bytes of a module's file as the call wrote it back, stamped as the options say; copied on access;
// equals, hashCode and toString go by the bytes, so outcomes compare by content
public record ModuleFile(byte[] bytes) {
    public void writeTo(Path file) throws IOException
    public ModuleStructure read()                  // a fresh module of the caller's own, read each time
}

public enum Naming { SOURCE_FILE, QUALIFIED }       // --qualify's promise; moves out of Options

// ModuleSetBuild: write(dir) became write(dir, Naming); Options lost qualifiedNames
```

- **A host that writes as it goes,** like Gradle, takes `done.outcome().file()` in `finished`. It names the file
  by its own rules and writes it, deleting the earlier file of a module that did not compile.
  - The plugin's `finalizeOutputs` renaming then disappears.
  - The plugin's direct mode becomes: one instance per module path in the build service, one `ModuleSet` per
    source set, and `finished` writing files.
- **A host that writes at the end,** like the command line or a test, calls `ModuleSetBuild.write(dir, naming)`.
- **The language server** takes the bytes for its artifact cache from the outcome's file. Today it writes the
  compiled module again to get them.
- **Retention.**
  - The heap dumps (section 7) show the bytes are the cheap part: 3.8 MB for the XDK. The read-back modules cost
    31.6 MB, held only for `Outcome.module`.
  - So outcomes hold only the bytes, and `ModuleFile.read()` gives a host a module of its own when it wants one.
  - During the call, the call keeps a module's read-back copy only while a later group still imports it.
  - Measured: the result retains 3.8 MB after the call instead of 35.4, and the heap holds 30.3 MB as the last
    group begins instead of 44 (section 7). `write` never touches a module, which ended the renumbering issue.
    A version-stamped reused module is written and read back like a compiled one, so later groups link exactly
    its file. The outcomes' modules stopped being shared
    sources (section 3.8).

**What this does not settle.** It leaves open whether Gradle's port compiles one source set per task (natural for
Gradle) or the whole XDK in one task (the bigger speed-up, section 6.2). The second crosses project boundaries,
which Gradle's model of per-project outputs resists. It could be a dedicated XDK task that writes each library's
output directory, declared as its outputs. Either way, the API above serves it.

### 12.6 The prototype: in-daemon compiles on the call, measured

The branch `lagergren/gradle-embedded-compile`, local and not pushed, builds step 1 of section 12.3. It began as a
prototype in two steps, an instance per task and then one instance per core shared by the build's tasks, which this
section measures first. Its final version, a reviewed series of five commits on this branch's `8a8ff68028`, ends the
section.

**What it is.**
- **`ExecutionMode.EMBEDDED`,** opt-in per task (`--mode=EMBEDDED`) or per build
  (`-PxtcDefaultExecutionMode=EMBEDDED`). `ATTACHED` stays the default, and `DIRECT` is unchanged. Run and test
  tasks under `EMBEDDED` run as `ATTACHED`, through the Runner.
- **One `ModuleSet` per compile task:** its top-level `.x` files, plus `mack.x`, on the `EmbeddingSupport` instance
  for the task's module path. The instance lives in a second, compile-only `PluginRuntimeClassLoader`, with
  assertions on. `Planner.finished` writes each `ModuleFile` as its group ends, and the task fails naming each
  module that did not compile, with its reason.
- **No interpreter.** After every compile, the service checks that no runtime was claimed and no instance has a
  connector. An `EMBEDDED` compile and a `DIRECT` run share no loader, no class and no repository.
- **The configuration cache** is stored and reused in real runs, with `configuration-cache.problems=fail`.
- **A scope property, for measurement only** (`-PxtcEmbeddedDaemonScope`):
  - build-scoped, the default: the loader and its instances close with the build;
  - `loader`: the compile-only loader lives on across builds, and its instances close at each build's end;
  - `true`: the instances live on too.

**Measurements.** Wall time of rerunning the compile tasks: the XDK's 22, platform's 11. The daemons were the
prototype's own, with `-Xmx2g`, at loads of about 5 to 25, so the figures are indicative.

| Mode | XDK warm | XDK cold | Live heap after the build | XDK peak | Platform warm | Platform cold | Same bytes as `ATTACHED`: XDK, platform |
|---|---|---|---|---|---|---|---|
| `ATTACHED` | 37.5, 39.3 s | 47.1, 45.4 s | 136 MB | 438 MB | 17.8, 16.8 s | 16.6, 27.8 s | reference |
| `DIRECT` | 20.1, 19.9 s | 28.2, 27.8 s | 135 MB | 922 MB | 16.3, 18.6 s | 22.9, 37.2 s | 23/24, 9/11 (#825) |
| `EMBEDDED`, build-scoped | 27.7, 28.3 s | 35.3, 34.9 s | 108 MB | 1,100 MB | 14.1, 14.4 s | 19.8, 25.2 s | 24/24, 11/11 |
| `EMBEDDED`, `loader` (2nd and later builds) | 24.4, 22.9 s | n/a | 126 MB | about 1,200 MB | 10.2, 10.5 s | n/a | 24/24, 11/11 |
| One pass, no Gradle (the harness) | 12.9 to 15.7 s; 16.6 to 19.8 s fresh | | | 0.9 to 1.1 GB | n/a | | 24/24 |

**What it found.**
1. **Per-task in-daemon compiling captures most of the gain over forking:** the XDK 38 → 28 s warm and 46 → 35 s
   cold, platform 17 → 14 s. One pass would add perhaps 5 to 8 s, on the XDK only. So a one-pass XDK task
   (section 12.3, step 3) does not look worth crossing Gradle's project boundaries now.
2. **`DIRECT` beats `EMBEDDED` on the XDK by 5 to 8 s,** though its compiles run one at a time. `DIRECT`
   deserializes each library once per build. Every `EMBEDDED` task reloads ecstasy and its other dependencies,
   because its module path is unique: it holds the task's own output directory. It is not the assertions:
   `EMBEDDED` without them was no faster. On platform, with fewer and smaller modules, the order flips.
3. **Keeping instances across builds thrashes a 2 GiB daemon.** With `true`, 22 instances keep their own copies of
   ecstasy, 473 MB live after one XDK build, and the second build stopped the daemon. Keeping only the loader costs
   no measurable heap, and gains 3 to 5 s on the XDK and about 4 s on platform, whose short compiles are dominated
   by JIT warm-up.
4. **The XDK does not compile `EMBEDDED` in a 512 MiB daemon,** Gradle's default: xenia and `_native` run out of
   heap, and the task fails naming them. 1 GiB is enough. Platform compiles in 512 MiB. With step 2's shared core,
   the XDK does too.
5. **Assertions on in the compile-only loader give the fork's bytes.** With them off, `runner.xtc` comes out as
   `DIRECT`'s.
6. **Two bugs in `DIRECT`, on master and unrelated to the call:** two overlapping `DIRECT` test runs in one build
   crash (#832), and a `DIRECT` loader outlives its build (#831). #833 fixes both.

**Step 2: one core shared by the build's tasks** (`13edafcec2`). It targets finding 2.
- **The split.** A task's core is the module-path entries that hold ecstasy, mack or `_native`, read from the
  file header, and that the task does not write itself. Every other entry is `ModuleSet.input`, a repository
  built fresh for each task, so a library that the build makes for a later task is read as it is then.
- **Keyed by content:** instances are keyed by the core's file names and SHA-256. Platform's 11 projects each
  extract the XDK into a directory of their own, and share one instance.
- **Serialized:** tasks that share an instance compile one at a time, under its lock. The XDK's build ends with
  3 instances: an empty core for ecstasy, ecstasy and mack for 19 tasks, and those plus `_native` for 2.
- **Kept:** byte identity, the compile-only loader with its interpreter check, the configuration cache, and runs
  and tests on the Runner. The test shows two tasks over two copies of the XDK make 1 instance, 2 without the
  split, and that a library changed between compiles is read anew.

Measured the same way, in a new session at loads of mostly 9 to 20, so step 1's modes were run again beside it:

| Mode | XDK warm, rounds 1, 2 | Platform warm, rounds 1, 2 | XDK peak | Daemon of 512 MiB |
|---|---|---|---|---|
| `ATTACHED` | 50.1, 42.5 s | 12.3, 19.0 s | | |
| `DIRECT` | 22.6, 21.8 s | 16.1, 15.7 s | | |
| `EMBEDDED`, an instance per task (step 1) | 31.2, 30.6 s | 13.7, 14.5 s | 1,267 MB | the XDK fails |
| `EMBEDDED`, a core shared (step 2) | 30.1, 25.1 s | 16.2, 12.3 s | 1,100 MB | both compile |
| `EMBEDDED`, a core shared, `loader` scope | 20.2, 17.9 s | 11.1, 8.9 s | | |
| `EMBEDDED`, the core kept across builds (2nd to 6th) | 18.6 to 19.5 s | **3.0 to 3.7 s** | | |

- **Within a build, sharing gains little:** a few seconds on the XDK (25.6 against 28.1 s after a forced GC), and
  about even on platform, whose 11 tasks now queue on one instance. It lowers the XDK's peak by about 170 MB,
  and with it the XDK compiles in Gradle's default 512 MiB daemon. `DIRECT` still leads on the XDK by 1.6 to
  7.5 s: it shares every library by content, and the split shares only the core.
- **Across builds, a kept core is the big gain:** platform reruns in about 3 s instead of 12 to 19 s, because its
  XDK core never changes. The live heap stays flat at 304 to 307 MB over 6 builds: the deserialized XDK, held
  once. Unlike step 1's instances per task (473 MB, thrashing), it does not grow. On the XDK it stays at about
  19 s, since `--rerun` rewrites ecstasy and mack every build.
- **What follows:**
  - core sharing in a build-scoped runtime as `EMBEDDED`'s default;
  - not yet the core kept across builds. It needs a soak of 50 or more builds, with source changes and an XDK
    upgrade, an eviction rule per javatools fingerprint and per core, and a decision on how much heap a daemon
    may keep between builds;
  - to close the gap to `DIRECT` within a build: share inputs by content too, or a pool of 2 to 4 instances per
    core, so platform's tasks are not fully serialized.

**The final version** (2026-12-01): five commits on `8a8ff68028`, local, reviewed independently three times plus a
re-review of the last fixes, with every finding fixed and tested.

| # | Commit | Contents |
|---|---|---|
| 1 | `b52fb2a535` | `EMBEDDED`, opt-in: compile-only loader keyed by content and assertion setting; private content-addressed copies of javatools and the core under `~/.gradle/caches/xtc-embedded`; a pool of 2 compilers per core; inputs shared by content; `-Xss` honored |
| 2 | `1a1fb1c209` | The compiler kept between builds, opt-in with `xtcEmbeddedKeepBetweenBuilds`: eviction, a daemon-wide budget, one claim per build |
| 3 | `f3db3b82e8` | `ATTACHED` instead, with one log line, where identity can't be guaranteed |
| 4 | `51f5d5daaf` | A TestKit byte-identity test in the plugin's integration tests, which CI runs |
| 5 | `cc13728596` | Documentation: the mode, its option, fallbacks and memory, and `DIRECT`'s planned deprecation |

Warm, in one session, alternating modes, `-Xmx2g` daemons:

| | `ATTACHED` | `DIRECT` | `EMBEDDED` | Kept between builds |
|---|---|---|---|---|
| XDK, 22 tasks | 36 to 40 s | 19 to 20 s | 16 to 18 s | 11 to 12 s |
| Platform, 11 tasks | 11 to 12 s | 12 to 13 s | 5.5 s | 3.3 to 4 s |

- **What closed the gap to `DIRECT`:** inputs shared by content (XDK 23–24 → 19 s), then a pool of 2 compilers per
  core (19 → 15.5 s); a pool of 3 gained nothing. Each pool member owns its copies and a compile leases one for its
  whole call, so no deserialized module serves two compiles at once (parallel-compiler.md 3.3).
- **What made platform fast:** compile-only runtimes keyed by content, not by jar path. Every platform project
  extracts the XDK into its own directory, so path keys gave one runtime per project.
- **Byte identity:** XDK 24/24 and platform 11/11 in every run. The fallback to `ATTACHED` covers what could break
  it: an `enableAssertions` the loader doesn't match is keyed instead; `jvmArgs` with `-D`, assertion flags, agents
  or anything unrecognized; any `xtc.` system property in the daemon (javatools reads `xtc.debug` to order the
  constant pool); an unsupported Java; a javatools without the call; a heap below 512 MiB (1 GiB to keep).
- **Robustness:** copies are made atomically, marked complete last, pruned by renaming first, bounded (3 javatools,
  6 cores, plus any held), and held through OS file locks, so a crashed daemon holds nothing and Windows can't lock
  a project's `javatools.jar`. A compiler that threw is replaced; an interrupted compile is cancelled and waited
  for; several plugin loaders in one daemon claim it once per build, identified by Gradle's build start time.
- **Validated:** 141 plugin tests with integration tests on and nothing skipped; `validatePlugins` and spotless at
  every commit; configuration cache reused; manualTests in all modes; soaks of 54, 20 and 10 builds each on the
  XDK and platform with keeping on, heap bounded (XDK 89–215 MB, platform 83–119 MB live).
- **Open:** Windows and network file systems are reasoned through, not run; two plugin loaders in a real daemon are
  covered by a unit test only; it lands only after this branch does.

### 12.7 `DIRECT` once `EMBEDDED` lands: deprecated, then removed

Decided with the user on 2026-11-30. `DIRECT` is two things, and they age differently.

- **Compiling in the daemon: `EMBEDDED` replaces it.** `EMBEDDED` compiles through the language server's pipeline,
  so editors and builds report the same diagnostics. Its output is byte-identical to the forked compile's, where
  `DIRECT`'s differs until #828 or #834 lands (#825). It compiles in import order, with errors per module, and a
  failure stops only its importers. No interpreter is ever started in its loader. `DIRECT`'s one advantage is
  sharing libraries by content within a build, which the final version's input sharing takes over.
- **Running programs and tests in the daemon: retired, not replaced.**
  - **One runtime per class loader.** The runtime's JVM-wide statics (appendix B) allow only that, so runs take
    turns, under #833's lock, and each run's runtime is shut down when it ends (#833).
  - **No isolation.** User code runs inside the Gradle daemon. An endless loop, a leak or a crash affects the build
    and every later build in that daemon.
  - **Little gain.** It saves a JVM start per run, about a second or two, which has not been measured against a
    test run's own time.

Nothing depends on `DIRECT` today: no build in this repository or in platform sets it. Only manualTests'
per-mode tasks use it, to demonstrate it.

**The plan:**
1. **Now:** `DIRECT` stays as it is, with #833's fixes, as the baseline `EMBEDDED` is measured against.
2. **When `EMBEDDED` lands:** `DIRECT` is deprecated. A compile task set to `DIRECT` compiles as `EMBEDDED`, and a
   run or test task set to `DIRECT` forks as `ATTACHED`. Each says so once, with a deprecation warning.
3. **A release or two later:** `DIRECT` is removed.
4. **In-daemon runs or tests come back only if measured worth it,** as a run option on the embedding API rather
   than a whole execution mode. First the runtime's statics must go (appendix B), so that runs no longer share
   one runtime per loader; parallel-runtime.md estimates that at 25 to 35 engineer-days.

**The end state:** `EMBEDDED` for compiles, its default once the soak and the evidence support it; `ATTACHED` and
`DETACHED` for runs and tests.

## 13. What remains to be designed and planned

**API decisions, 2026-11-30.** All three rounds were decided together with the user, and all are built. Section 11
gives the reasons.

| Round | Decision | Chosen | Alternatives that were weighed |
|---|---|---|---|
| 1, built | `Member` | `SourceModule`, with `ModuleSet.modules()`, `Turn.sourceModule()` and `Outcome.sourceModule()` | keep `Member`, `Entry`, `ModuleSource` |
| 1, built | `Listener` | `Planner`, with `Planner.COMPILE_ALL` | `Host`, `Callbacks`, keep `Listener` |
| 1, built | `Turn` and `Done` | kept | `PlanContext`/`FinishContext`, `Pending`/`Finished` |
| 1, built | `Warnings.ERRORS` | `AS_ERRORS`; `ERR_STRICT_WARNINGS` became `ERR_WARNINGS_AS_ERRORS` | `STRICT`, `FAIL`, keep `ERRORS` |
| 2, built `0e8143b447` | The output API | `Outcome` holds a `ModuleFile`, as in section 12.5 | the call writes files itself, through an output option; only adding bytes to `Done` |
| 2, built `3ddee5ee19` | The ordering promise | weakened: `plan` comes after `finished` of everything the module needs, the callbacks never overlap, and the thread is unspecified | keep the strict total order |
| 2, built `eb142c19a7` | `EmbeddingSupport` | final; the one anonymous test subclass is rewritten | leave it open |
| 2, built `6485209796` | `Plan.ReuseFile` | renamed `Plan.Reuse` | keep the name |

**Round 3.**

| Round | Decision | Chosen | Alternatives that were weighed |
|---|---|---|---|
| 3 | `instance()` and `configure` past 0.5.0 | kept as the documented process default, not deprecated; the in-repository uses (about 143, mostly server tests) are migrated later | deprecate in 0.5.0; remove before 0.5.0 |
| 3, built `0aa8338631` | `ModuleCompiler` | removed before 0.5.0 | deprecate in 0.5.0 (the suggestion); keep it |

The tables above are the API decisions. The lists below are the work, in two parts: what the branch's own
work still lacks, and what the Gradle port needs, of which a prototype exists (section 12.6).

### 13.1 For what exists: the API, the call and the server's port

**Before it can land at all:**
- **The API decisions are made and built** (the tables above). What a review may still change is their detail.
- **A rebase onto current errs.** The branch sits on `670e4e8e14`, from before errs' last two rebases (#823, #820,
  the flake fixes). It must then be mirrored into #693, with its commits placed in the squash plan. #826, the
  `s_setRecursions` fix on its own for master, drops out of the branch on that rebase once it merges.
- **Editor tests on the branch.** The server's build path changed, but neither the IntelliJ playbook nor the VS
  Code suite has run the editors' embedded Build and Run on it. Since the review round, neither the whole
  javatools suite nor the whole lsp-server suite has run either: only the focused gates. Before landing, one
  container run of the build and run scenarios, plus both suites.
- **The landing order.** The recommendation so far:
  1. the instances inside the compiler API PR to master, or right after it;
  2. the module-set call as its own PR before 0.5.0;
  3. the server's port with errs and #693 after it.
  This is not decided. The rest of the branch depends on errs' API (`Compilation`, `InvocationBinding`,
  `ModuleInfo.getParsedSources`, `ErrorListener.cancellable`), so no master PR is planned for it apart from #826.

**Gaps in what is built:**
- **Editor analysis is not on the call.** The server's `compileNow` still compiles one module per call, so "one
  compile path" holds for builds only.
- **Options are per set, not per module.** That is enough for a Gradle source set. A one-pass XDK compile whose
  libraries had different settings could not express them.
- **There is no built-in reuse from disk, and no API fingerprint.** A host decides reuse itself. `Turn` gives it
  the dependencies' outcomes, but nothing says whether a recompiled dependency's API changed. The member-use
  tracker, the general case of compile avoidance, is not connected.
- **Direct connectors are not in the runtime claim.** A Runner connector beside a running instance in one class
  loader still goes undetected (section 8.1). Counting it would need the Runner to release the claim when it ends.
- **Two low findings remain:**
  - the server's `support` refuses the bundle when the default was configured elsewhere;
  - the server's 198 test uses of `instance()` are not migrated.
- **Being measured on errs:** the server's own peak heap for a multi-module embedded build, with the server's heap
  report (`xtc/heapReport`), for workspaces of 2, 10 and 30 modules. Its first finding: each module's analysis
  holds its own copy of ecstasy, about 10.5 MB.
- **The harness** keeps a 6.3 MB copy of Gradle's ecstasy for its whole run. That is a test-only fix.
- **The in-repository uses of `instance()` and `configure`,** about 143, mostly server tests, migrate to explicit
  instances (round 3).

**Larger, later:**
- **Several running instances** need the runtime statics gone: the 285 per-runtime fields in 155 classes, the
  global threads and registries, and a policy for the process-level ones. They are listed field by field, with
  what each category needs, in [appendix B](#appendix-b-the-runtimes-jvm-wide-statics). parallel-runtime.md
  estimates 25 to 35 engineer-days.
- **Parallel groups.** Independent groups, such as most XDK libraries after ecstasy, could compile on several
  threads. That needs the ordering promise weakened, and the compiler's shared state per core repository settled
  first: parallel-compiler.md 3.3 says compiles on one core repository must be serialized.
- **The 416m floor** is the compiler's own: smaller type-info maps (section 7).
- **Concurrent compiles on one core repository,** which parallel groups or a less serialized server need. That is
  parallel-compiler.md's fix plan, which this branch does not attempt (section 3.8):
  - reset the clone-carried objects on adoption;
  - make the counters per compile;
  - make the versioned import copy;
  - freeze the shared sources with `ensureReadOnly`;
  - add a parallel-against-serial stress test.
- **Bugs found on the way:**
  - #824, `--qualify` does nothing: fixed by #827, merged.
  - #825, `-ea` changes the output: #828 fixes the asserts that changed state, and #834 makes the result
    independent of early hashing. Both are open.
  - #829, the plugin's `versionedOutputName` does nothing: filed.
  - #831 and #832, found by the Gradle prototype: a `DIRECT` loader outlives its build, and two overlapping
    `DIRECT` test runs crash. #833 fixes both, and is open.

### 13.2 For Gradle and the build daemon: a final version exists

Section 12.3 gives the steps: an opt-in in-daemon compile, measurements, a one-pass XDK task only if they ask for
it, and a default change only on evidence. Here is what each needs. The prototype of section 12.6 built the
first step, and each item says what it settled. Its final version settles the rest of the first step: keeping
between builds, the fallbacks, the CI identity test and the documentation (the end of section 12.6). Of the items
below, publishing, incremental builds and a default change remain.

- **The output API of section 12.5.** This is the prerequisite. It is built, and the prototype uses it.
- **The build service.** `DirectRuntimeBuildService` keeps one isolated class loader per javatools runtime and
  calls into it reflectively. It needs to hold an `EmbeddingSupport` instance per module path inside that loader,
  and close the instances with the build.
- **Mapping a compile task onto a `ModuleSet`:**
  - members: the source set's top-level `.x` files, plus `mack.x`;
  - resources: the source set's resource directory;
  - the input repository: the task's module dependencies;
  - options: the task's version, timestamp, strict and nowarn;
  - file names: the plugin's naming rules (qualified, versioned, and the rename pairs) through the output API, so
    `finalizeOutputs`' renaming goes;
  - diagnostics: each module's listener writes to Gradle's log, and the task fails with each module's reason.
- **Build-scoped or daemon-scoped runtime.** This is a design question, and it decides the speed-up. The service
  is deliberately build-scoped, so that nothing leaks into later builds, and it makes a new class loader each
  build. The JVM's compiled code belongs to the classes of one loader, so each build warms the compiler up again:
  only the tasks within one build share the warmth. A runtime kept across builds would capture the warm-JVM gain,
  but needs a policy for leaks and for changed javatools. **Measured:** keeping instances thrashes a 2 GiB
  daemon; keeping only the loader gains 3 to 5 s on the XDK and about 4 s on platform, at no measurable heap cost.
- **`-ea` (#825).** In-daemon output can differ from forked output. The prototype switches assertions on in the
  isolated loader itself, with `ClassLoader.setDefaultAssertionStatus(true)` before its classes load, whatever the
  daemon's flags: its output is the fork's, the XDK 24 of 24 and platform 11 of 11. #828 and #834 fix the cause.
- **The Java version.** `ATTACHED` runs the configured toolchain, and `DIRECT` runs on the daemon's JVM. The
  in-daemon mode needs a check that the daemon's Java is one the compiler supports, or a fallback to forking.
- **Memory and parallelism:**
  - a cap on concurrent in-daemon compiles, for example the build service's `maxParallelUsages`;
  - a measurement of the daemon's heap during a parallel XDK build, given about 300 MB live at the ecstasy peak;
  - a check that compile-only instances never claim the runtime.

  **Measured:** with an instance per task the XDK needs a 1 GiB daemon; with a shared core it compiles in Gradle's
  default 512 MiB, as platform does. The prototype checks after every compile that no runtime was claimed.
- **Runs and tests in `DIRECT`.** They go through the Runner today, unaffected by the branch. If they moved onto
  instances, the runtime claim would refuse a second concurrent run in one loader, and the service would have to
  serialize them. Keeping them on the Runner is the simpler choice, and the prototype does that. Section 12.7
  plans `DIRECT`'s deprecation: its in-daemon runs and tests are retired, and its compiles become `EMBEDDED`'s.
- **Incremental builds.** These are optional at first: Gradle's up-to-date checks stay as they are. Later:
  - reuse per module from the previous `.xtc`, through `Plan.reuse(bytes)` and Gradle's incremental inputs;
  - the module API fingerprint produced at compile time, instead of the API transform reading the file back.
- **Tests:**
  - TestKit tests for the new mode;
  - a configuration-cache test;
  - a CI check that in-daemon output is byte-identical to forked output. Today the harness is a manual test.
  - checks against errs' change to compile results keyed by absolute path (section 12.2).
- **Measurements.** Is the 2.5 to 3 times mostly a warm JVM, or one pass? The answer decides whether a one-pass
  XDK task is worth crossing Gradle's project boundaries. The same measurement is needed on platform.
  **Answered by the prototype:** mostly the warm JVM. One pass would add perhaps 5 to 8 s on the XDK only, and
  platform gains too (section 12.6).
- **Publishing.** For platform to opt in, a plugin and javatools release that contain the call. The opt-in is the
  existing `xtcDefaultExecutionMode` property, without build-file changes, documented.

### 13.3 The biggest open items

- **What exists:** the rebase onto errs, and editor tests and the full suites on the branch.
- **Gradle:**
  - the final `EMBEDDED` series lands after this branch: it needs the call on master;
  - a Windows run, and a soak with two plugin loaders in one real daemon;
  - #828 or #834 on master, for `DIRECT`'s output; `EMBEDDED`'s loader already runs with assertions as the task
    asks;
  - `DIRECT`'s deprecation when `EMBEDDED` lands, and its removal a release or two later (section 12.7);
  - the `xtc.debug` system property, which makes the compiler's output depend on the JVM (an issue drafted).

## 14. History of the branch

| Round | Commits | Head |
|---|---|---|
| First version: instances, the call, the server on it | 3 | `cb36d21489` |
| Review fixes (three reviews) | 22 | `cf172c15aa` |
| Memory, rename, contexts, lazy loading, visibility | 7 | `936f90862e` |
| Visibility as a sealed type | 1 | `cfff39112a` |
| This document | 1 | `da54fdb617` |
| EMB-16, the FAILED/CANCELLED fix, Done's Javadoc, spotless | 4 | `c24201f8df` |
| Documents: the Gradle sections, what is missing, the runtime statics | 3 | `941786f02c` |
| parallel-compiler.md checked: one compile lock per repository object, reuse from bytes only, outcome modules documented | 3 | `efba6e61bc` |
| Round 1 names: `SourceModule`, `Planner`, `AS_ERRORS` | 1 | `f0ad25cc71` |
| Rounds 2 and 3: outcomes hold files, the ordering promise, final, `Plan.Reuse`, `ModuleCompiler` removed | 5 | `0aa8338631` |
| This document: rounds 2 and 3 as built | 1 | `59a0dade5c` |
| This document: the Gradle prototype's first measurements, and the bugs' status | 1 | `dbe20f9bb8` |
| This document: the prototype's step 2, a core shared by the build's tasks | 1 | `85a068f55a` |
| This document: `DIRECT`'s deprecation once `EMBEDDED` lands | 1 | `8a8ff68028` |
| This document: the final `EMBEDDED` series | 1 | the head |

Each commit's message carries its validation. The per-commit tables, with the test that fails without each fix,
are in the proof of concept's working report, which is kept outside the repository. Every fix has a test
that fails without it. Each was checked by taking the commit's main files from its parent, running the tests, and
reading the JUnit XML.

## Appendix A: the API as it reads

```java
// EmbeddingSupport, now final: instances
public final class EmbeddingSupport implements AutoCloseable
public EmbeddingSupport(@NotNull ModuleRepository coreRepo)
public static EmbeddingSupport forModulePath(@NotNull List<File> path)
public void close()                       // AutoCloseable; the default instance refuses it
public boolean isClosed()
public static EmbeddingSupport instance() // the process default, unchanged
public EmbeddingSupport configure(@NotNull ModuleRepository coreRepo, String customInjector)

// EmbeddingSupport: the module-set call
public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set)
public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set, @NotNull ModuleSet.Planner planner)
public static final String ERR_DEPENDENCY_FAILED    = "EMB-9";
public static final String ERR_DUPLICATE_MODULE     = "EMB-10";
public static final String ERR_WARNINGS_AS_ERRORS   = "EMB-11";
public static final String ERR_SOURCE_MISSING       = "EMB-12";
public static final String ERR_DEPENDENCY_CANCELLED = "EMB-13";
public static final String ERR_REUSED_NAME          = "EMB-14";
public static final String ERR_SOURCES_CHANGED      = "EMB-15";
public static final String ERR_NOT_VISIBLE          = "EMB-16";

public record ModuleSet(List<SourceModule> modules, @Nullable ModuleRepository input, Options options) {
    public ModuleSet(List<SourceModule> modules)                             // no input, default options

    public record SourceModule(Supplier<ModuleInfo> sources, ErrorListener errs, Visibility visible) {
        public SourceModule(Supplier<ModuleInfo> sources, ErrorListener errs) // Visibility.ALL
        public static SourceModule of(File source, List<File> resources, @NotNull ErrorListener errs)
    }

    public sealed interface Visibility {
        Visibility ALL;  Visibility NONE;
        static Visibility only(Set<String> names);                           // NONE for no names
        boolean sees(String name);
        record All();  record None();  record Only(Set<String> names);
    }

    public record Options(Optional<Version> version, Optional<Instant> timestamp, Warnings warnings) {
        public static final Options DEFAULT;
        public Options withVersion(Version)    withTimestamp(Instant)    withWarnings(Warnings)
    }

    public enum Warnings { SUPPRESS, REPORT, AS_ERRORS }                     // --nowarn, the default, --strict

    public sealed interface Plan {
        Plan COMPILE;  Plan SKIP;
        static Plan reuse(byte[] bytes);                                 // never a module object (section 3.8)
        record Compile();  record Skip();  record Reuse(byte[] bytes);
    }

    public record Turn(SourceModule sourceModule, String name, Map<String, ModuleSetBuild.Outcome> imports)
    public record Done(ModuleSetBuild.Outcome outcome, @Nullable Compilation compilation, ErrorListener errs)

    public interface Planner {                     // plan after finished of all it needs; never overlapping; any thread
        Planner COMPILE_ALL;
        Plan plan(Turn turn);
        void finished(Done done);
    }
}

public final class ModuleSetBuild {
    public enum Status { COMPILED, REUSED, FAILED, SKIPPED, CANCELLED;  public boolean hasModule() }
    public record Outcome(ModuleSet.SourceModule sourceModule, @Nullable String name, String source, @Nullable String sourceFile,
                          Status status, @Nullable ModuleFile file, List<String> group,
                          Set<String> failedDependencies) {
        public String fileName(Naming naming)
    }
    public record ModuleFile(byte[] bytes) {       // copied in and out; equals by content
        public void writeTo(Path file) throws IOException
        public ModuleStructure read()              // a fresh module of the caller's own, each time
    }
    public enum Naming { SOURCE_FILE, QUALIFIED }
    public List<Outcome> outcomes()                    // build order
    public Optional<Outcome> outcome(String name)
    public boolean succeeded()
    public List<File> write(File directory, Naming naming) throws IOException
}

// ModuleInfo
public String getDeclaredModuleName()                  // the header's name, null where getQualifiedModuleName() guesses
public boolean isSourceTreeLoaded()
```

The full source, with its Javadoc, is on the branch: `ModuleSet.java`, `ModuleSetBuild.java` and the changes to
`EmbeddingSupport.java`.

## Appendix B: the runtime's JVM-wide statics

This is every static field of the interpreter's runtime (`org.xvm.runtime`) that is not final, field by field, plus the static finals and thread-locals whose contents are not the same in every runtime. It is what stands between today's one interpreter per class loader and several running instances in one JVM (sections 3.6 and 13.1).

**How it was produced.**
- `javap -p` over the 573 class files of `org.xvm.runtime`, compiled from the branch at `c24201f8df`. The branch does not touch `org.xvm.runtime`, so this is also errs' runtime at `670e4e8e14`.
- Every field that is static and not final.
- Each field classified by the categories of `doc/parallel-runtime.md` section 2, and its declaration line taken from the sources. Paths are under `javatools/src/main/java/org/xvm/runtime/`.

The result matches `parallel-runtime.md`, which was counted at `d2ecd0a254`: 301 fields, 285 of them per-runtime state in 155 classes. The same pass over `api`, `asm`, `compiler`, `javajit`, `tool` and `type` finds one more, `Compiler.EXPRESSION_UNREACHABLE`. That is a String constant that should be final, and it is not runtime state.

**What "removed" means for each category:**
- **(ii), per-runtime state stored statically.** The 285 fields move off their classes, into a per-runtime holder that code reaches through its runtime or container. Section 4 of parallel-runtime.md gives the design and the stages, and estimates 25 to 35 engineer-days. This is the work.
- **(i), immutable but not final.** The fields only need to be made final.
- **(iii), global threads and registries.** They become per runtime, or are owned and shut down by whoever starts them.
- **(iv), process-level.** These need a policy for the terminal and the process's streams, which one process owns whatever the runtime.

| Category | Kind | Fields |
|---|---|---|
| (ii) per-runtime | Template references | 156 |
| (ii) per-runtime | Maps of templates | 4 |
| (ii) per-runtime | Handles | 15 |
| (ii) per-runtime | Compositions | 29 |
| (ii) per-runtime | Pool-bound structures and constants | 79 |
| (ii) per-runtime | Values derived from the core modules | 2 |
| (i) immutable, not final | | 8 |
| (iii) global threads and registries | | 2 |
| (iv) process-level | | 6 |
| **Total** | | **301** |

Classes that declare per-runtime fields: 155.

Of the 145 `INSTANCE` fields, 36 are never read, and 4 are never assigned, because they are declared on abstract bases (`BitBasedArray`, `LongBasedBitView`, `LongDelegate`, `LongLongDelegate`). Those can go outright, according to parallel-runtime.md 2.3.

### B.1 Per-runtime state stored statically, category (ii)

#### Template references (156)

The `INSTANCE` of each template, other templates such as `Utils.ANNOTATION_TEMPLATE`, and the enum templates. Assigned by `INSTANCE = this` in template constructors, or in `registerNativeTemplates` and `initNative`, when a runtime boots.

| Field | Type | Declared at |
|---|---|---|
| `Utils.ANNOTATION_TEMPLATE` | `ClassTemplate` | `Utils.java:1775` |
| `Utils.ANNOTATION_TEMPLATE_TEMPLATE` | `ClassTemplate` | `Utils.java:1776` |
| `Utils.ARGUMENT_TEMPLATE` | `ClassTemplate` | `Utils.java:1777` |
| `Utils.RT_PARAMETER_TEMPLATE` | `ClassTemplate` | `Utils.java:1778` |
| `Identity.INSTANCE` | `Identity` | `template/Identity.java:23` |
| `Proxy.INSTANCE` | `Proxy` | `template/Proxy.java:33` |
| `xConst.INSTANCE` | `xConst` | `template/xConst.java:58` |
| `xEnum.INSTANCE` | `xEnum` | `template/xEnum.java:37` |
| `xEnum.RANGE_TEMPLATE` | `ClassTemplate` | `template/xEnum.java:441` |
| `xException.INSTANCE` | `xException` | `template/xException.java:30` |
| `xObject.INSTANCE` | `xObject` | `template/xObject.java:14` |
| `xService.INSTANCE` | `xService` | `template/xService.java:47` |
| `xService.SYNCHRONICITY` | `xEnum` | `template/xService.java:566` |
| `xRTServiceControl.INSTANCE` | `xRTServiceControl` | `template/_native/xRTServiceControl.java:29` |
| `xRTServiceControl.SERVICE_STATUS` | `xEnum` | `template/_native/xRTServiceControl.java:141` |
| `xBasicHashCollector.INSTANCE` | `xBasicHashCollector` | `template/_native/collections/xBasicHashCollector.java:26` |
| `LongBasedBitView.INSTANCE` | `LongBasedBitView` | `template/_native/collections/arrays/LongBasedBitView.java:27` |
| `LongDelegate.INSTANCE` | `LongDelegate` | `template/_native/collections/arrays/LongDelegate.java:18` |
| `LongLongDelegate.INSTANCE` | `LongLongDelegate` | `template/_native/collections/arrays/LongLongDelegate.java:31` |
| `xRTBitDelegate.INSTANCE` | `xRTBitDelegate` | `template/_native/collections/arrays/xRTBitDelegate.java:21` |
| `xRTBooleanDelegate.INSTANCE` | `xRTBooleanDelegate` | `template/_native/collections/arrays/xRTBooleanDelegate.java:21` |
| `xRTCharDelegate.INSTANCE` | `xRTCharDelegate` | `template/_native/collections/arrays/xRTCharDelegate.java:31` |
| `xRTDelegate.INSTANCE` | `xRTDelegate` | `template/_native/collections/arrays/xRTDelegate.java:43` |
| `xRTFloat64Delegate.INSTANCE` | `xRTFloat64Delegate` | `template/_native/collections/arrays/xRTFloat64Delegate.java:30` |
| `xRTInt128Delegate.INSTANCE` | `xRTInt128Delegate` | `template/_native/collections/arrays/xRTInt128Delegate.java:19` |
| `xRTInt16Delegate.INSTANCE` | `xRTInt16Delegate` | `template/_native/collections/arrays/xRTInt16Delegate.java:21` |
| `xRTInt32Delegate.INSTANCE` | `xRTInt32Delegate` | `template/_native/collections/arrays/xRTInt32Delegate.java:21` |
| `xRTInt64Delegate.INSTANCE` | `xRTInt64Delegate` | `template/_native/collections/arrays/xRTInt64Delegate.java:18` |
| `xRTInt8Delegate.INSTANCE` | `xRTInt8Delegate` | `template/_native/collections/arrays/xRTInt8Delegate.java:19` |
| `xRTNibbleDelegate.INSTANCE` | `xRTNibbleDelegate` | `template/_native/collections/arrays/xRTNibbleDelegate.java:20` |
| `xRTSlicingDelegate.INSTANCE` | `xRTSlicingDelegate` | `template/_native/collections/arrays/xRTSlicingDelegate.java:23` |
| `xRTStringDelegate.INSTANCE` | `xRTStringDelegate` | `template/_native/collections/arrays/xRTStringDelegate.java:32` |
| `xRTUInt128Delegate.INSTANCE` | `xRTUInt128Delegate` | `template/_native/collections/arrays/xRTUInt128Delegate.java:19` |
| `xRTUInt16Delegate.INSTANCE` | `xRTUInt16Delegate` | `template/_native/collections/arrays/xRTUInt16Delegate.java:19` |
| `xRTUInt32Delegate.INSTANCE` | `xRTUInt32Delegate` | `template/_native/collections/arrays/xRTUInt32Delegate.java:19` |
| `xRTUInt64Delegate.INSTANCE` | `xRTUInt64Delegate` | `template/_native/collections/arrays/xRTUInt64Delegate.java:18` |
| `xRTUInt8Delegate.INSTANCE` | `xRTUInt8Delegate` | `template/_native/collections/arrays/xRTUInt8Delegate.java:19` |
| `xRTViewFromBit.INSTANCE` | `xRTViewFromBit` | `template/_native/collections/arrays/xRTViewFromBit.java:17` |
| `xRTViewFromBitToBoolean.INSTANCE` | `xRTViewFromBitToBoolean` | `template/_native/collections/arrays/xRTViewFromBitToBoolean.java:26` |
| `xRTViewFromBitToByte.INSTANCE` | `xRTViewFromBitToByte` | `template/_native/collections/arrays/xRTViewFromBitToByte.java:27` |
| `xRTViewFromBitToNibble.INSTANCE` | `xRTViewFromBitToNibble` | `template/_native/collections/arrays/xRTViewFromBitToNibble.java:27` |
| `xRTViewFromByte.INSTANCE` | `xRTViewFromByte` | `template/_native/collections/arrays/xRTViewFromByte.java:18` |
| `xRTViewFromByteToFloat64.INSTANCE` | `xRTViewFromByteToFloat64` | `template/_native/collections/arrays/xRTViewFromByteToFloat64.java:25` |
| `xRTViewFromByteToInt16.INSTANCE` | `xRTViewFromByteToInt16` | `template/_native/collections/arrays/xRTViewFromByteToInt16.java:24` |
| `xRTViewFromByteToInt64.INSTANCE` | `xRTViewFromByteToInt64` | `template/_native/collections/arrays/xRTViewFromByteToInt64.java:26` |
| `xRTViewFromByteToInt8.INSTANCE` | `xRTViewFromByteToInt8` | `template/_native/collections/arrays/xRTViewFromByteToInt8.java:24` |
| `xRTViewToBit.INSTANCE` | `xRTViewToBit` | `template/_native/collections/arrays/xRTViewToBit.java:21` |
| `xRTViewToBitFromFloat64.INSTANCE` | `xRTViewToBitFromFloat64` | `template/_native/collections/arrays/xRTViewToBitFromFloat64.java:36` |
| `xRTViewToBitFromInt128.INSTANCE` | `xRTViewToBitFromInt128` | `template/_native/collections/arrays/xRTViewToBitFromInt128.java:15` |
| `xRTViewToBitFromInt16.INSTANCE` | `xRTViewToBitFromInt16` | `template/_native/collections/arrays/xRTViewToBitFromInt16.java:15` |
| `xRTViewToBitFromInt32.INSTANCE` | `xRTViewToBitFromInt32` | `template/_native/collections/arrays/xRTViewToBitFromInt32.java:15` |
| `xRTViewToBitFromInt64.INSTANCE` | `xRTViewToBitFromInt64` | `template/_native/collections/arrays/xRTViewToBitFromInt64.java:15` |
| `xRTViewToBitFromInt8.INSTANCE` | `xRTViewToBitFromInt8` | `template/_native/collections/arrays/xRTViewToBitFromInt8.java:15` |
| `xRTViewToBitFromNibble.INSTANCE` | `xRTViewToBitFromNibble` | `template/_native/collections/arrays/xRTViewToBitFromNibble.java:15` |
| `xRTViewToBitFromUInt128.INSTANCE` | `xRTViewToBitFromUInt128` | `template/_native/collections/arrays/xRTViewToBitFromUInt128.java:15` |
| `xRTViewToBitFromUInt16.INSTANCE` | `xRTViewToBitFromUInt16` | `template/_native/collections/arrays/xRTViewToBitFromUInt16.java:15` |
| `xRTViewToBitFromUInt32.INSTANCE` | `xRTViewToBitFromUInt32` | `template/_native/collections/arrays/xRTViewToBitFromUInt32.java:15` |
| `xRTViewToBitFromUInt64.INSTANCE` | `xRTViewToBitFromUInt64` | `template/_native/collections/arrays/xRTViewToBitFromUInt64.java:15` |
| `xRTViewToBitFromUInt8.INSTANCE` | `xRTViewToBitFromUInt8` | `template/_native/collections/arrays/xRTViewToBitFromUInt8.java:15` |
| `xRTAlgorithms.INSTANCE` | `xRTAlgorithms` | `template/_native/crypto/xRTAlgorithms.java:55` |
| `xRTCertificateManager.INSTANCE` | `xRTCertificateManager` | `template/_native/crypto/xRTCertificateManager.java:75` |
| `xRTDecryptor.INSTANCE` | `xRTDecryptor` | `template/_native/crypto/xRTDecryptor.java:33` |
| `xRTHasher.INSTANCE` | `xRTHasher` | `template/_native/crypto/xRTHasher.java:28` |
| `xRTKeyGenerator.INSTANCE` | `xRTKeyGenerator` | `template/_native/crypto/xRTKeyGenerator.java:24` |
| `xRTKeyStore.INSTANCE` | `xRTKeyStore` | `template/_native/crypto/xRTKeyStore.java:83` |
| `xRTSigner.INSTANCE` | `xRTSigner` | `template/_native/crypto/xRTSigner.java:39` |
| `xOSDirectory.INSTANCE` | `xOSDirectory` | `template/_native/fs/xOSDirectory.java:31` |
| `xOSFile.INSTANCE` | `xOSFile` | `template/_native/fs/xOSFile.java:54` |
| `xRawOSFileChannel.INSTANCE` | `xRawOSFileChannel` | `template/_native/fs/xRawOSFileChannel.java:50` |
| `xExternalConsole.INSTANCE` | `xExternalConsole` | `template/_native/io/xExternalConsole.java:36` |
| `xRTBuffer.INSTANCE` | `xRTBuffer` | `template/_native/io/xRTBuffer.java:26` |
| `xTerminalConsole.INSTANCE` | `xTerminalConsole` | `template/_native/io/xTerminalConsole.java:47` |
| `xRTCompiler.INSTANCE` | `xRTCompiler` | `template/_native/lang/src/xRTCompiler.java:65` |
| `xContainerControl.INSTANCE` | `xContainerControl` | `template/_native/mgmt/xContainerControl.java:42` |
| `xContainerLinker.INSTANCE` | `xContainerLinker` | `template/_native/mgmt/xContainerLinker.java:51` |
| `xCoreRepository.INSTANCE` | `xCoreRepository` | `template/_native/mgmt/xCoreRepository.java:34` |
| `xRTNameService.INSTANCE` | `xRTNameService` | `template/_native/net/xRTNameService.java:51` |
| `xRTNetwork.INSTANCE` | `xRTNetwork` | `template/_native/net/xRTNetwork.java:38` |
| `xRTNetworkInterface.INSTANCE` | `xRTNetworkInterface` | `template/_native/net/xRTNetworkInterface.java:29` |
| `xRTSocket.INSTANCE` | `xRTSocket` | `template/_native/net/xRTSocket.java:52` |
| `xRTRandom.INSTANCE` | `xRTRandom` | `template/_native/numbers/xRTRandom.java:49` |
| `xRTClassTemplate.ACTION_TEMPLATE` | `xEnum` | `template/_native/reflect/xRTClassTemplate.java:584` |
| `xRTClassTemplate.INSTANCE` | `xRTClassTemplate` | `template/_native/reflect/xRTClassTemplate.java:50` |
| `xRTComponentTemplate.INSTANCE` | `xRTComponentTemplate` | `template/_native/reflect/xRTComponentTemplate.java:38` |
| `xRTFileTemplate.INSTANCE` | `xRTFileTemplate` | `template/_native/reflect/xRTFileTemplate.java:53` |
| `xRTFunction.INSTANCE` | `xRTFunction` | `template/_native/reflect/xRTFunction.java:49` |
| `xRTMethod.INSTANCE` | `xRTMethod` | `template/_native/reflect/xRTMethod.java:39` |
| `xRTMethodTemplate.INSTANCE` | `xRTMethodTemplate` | `template/_native/reflect/xRTMethodTemplate.java:32` |
| `xRTModuleTemplate.INSTANCE` | `xRTModuleTemplate` | `template/_native/reflect/xRTModuleTemplate.java:34` |
| `xRTPackageTemplate.INSTANCE` | `xRTPackageTemplate` | `template/_native/reflect/xRTPackageTemplate.java:17` |
| `xRTProperty.INSTANCE` | `xRTProperty` | `template/_native/reflect/xRTProperty.java:39` |
| `xRTPropertyClassTemplate.INSTANCE` | `xRTPropertyClassTemplate` | `template/_native/reflect/xRTPropertyClassTemplate.java:33` |
| `xRTPropertyTemplate.INSTANCE` | `xRTPropertyTemplate` | `template/_native/reflect/xRTPropertyTemplate.java:30` |
| `xRTSignature.INSTANCE` | `xRTSignature` | `template/_native/reflect/xRTSignature.java:37` |
| `xRTType.INSTANCE` | `xRTType` | `template/_native/reflect/xRTType.java:79` |
| `xRTTypeTemplate.INSTANCE` | `xRTTypeTemplate` | `template/_native/reflect/xRTTypeTemplate.java:51` |
| `xLocalClock.INSTANCE` | `xLocalClock` | `template/_native/temporal/xLocalClock.java:39` |
| `xNanosTimer.INSTANCE` | `xNanosTimer` | `template/_native/temporal/xNanosTimer.java:40` |
| `xRTConnector.INSTANCE` | `xRTConnector` | `template/_native/web/xRTConnector.java:69` |
| `xRTServer.INSTANCE` | `xRTServer` | `template/_native/web/xRTServer.java:109` |
| `xAtomic.INSTANCE` | `xAtomic` | `template/annotations/xAtomic.java:34` |
| `xAtomicIntNumber.INSTANCE` | `xAtomicIntNumber` | `template/annotations/xAtomicIntNumber.java:27` |
| `xFuture.COMPLETION` | `xEnum` | `template/annotations/xFuture.java:44` |
| `xFuture.INSTANCE` | `xFuture` | `template/annotations/xFuture.java:42` |
| `xInject.INSTANCE` | `xInject` | `template/annotations/xInject.java:34` |
| `BitBasedArray.INSTANCE` | `BitBasedArray` | `template/collections/BitBasedArray.java:12` |
| `xArray.INSTANCE` | `xArray` | `template/collections/xArray.java:63` |
| `xArray.MUTABILITY` | `xEnum` | `template/collections/xArray.java:64` |
| `xBitArray.INSTANCE` | `xBitArray` | `template/collections/xBitArray.java:31` |
| `xByteArray.INSTANCE` | `xByteArray` | `template/collections/xByteArray.java:32` |
| `xNibbleArray.INSTANCE` | `xNibbleArray` | `template/collections/xNibbleArray.java:24` |
| `xTuple.INSTANCE` | `xTuple` | `template/collections/xTuple.java:44` |
| `xListMap.INSTANCE` | `xListMap` | `template/maps/xListMap.java:30` |
| `xBFloat16.INSTANCE` | `xBFloat16` | `template/numbers/xBFloat16.java:16` |
| `xCheckedInt16.INSTANCE` | `xCheckedInt16` | `template/numbers/xCheckedInt16.java:12` |
| `xCheckedInt32.INSTANCE` | `xCheckedInt32` | `template/numbers/xCheckedInt32.java:12` |
| `xCheckedInt64.INSTANCE` | `xCheckedInt64` | `template/numbers/xCheckedInt64.java:12` |
| `xCheckedInt8.INSTANCE` | `xCheckedInt8` | `template/numbers/xCheckedInt8.java:12` |
| `xCheckedUInt16.INSTANCE` | `xCheckedUInt16` | `template/numbers/xCheckedUInt16.java:12` |
| `xCheckedUInt32.INSTANCE` | `xCheckedUInt32` | `template/numbers/xCheckedUInt32.java:12` |
| `xCheckedUInt64.INSTANCE` | `xCheckedUInt64` | `template/numbers/xCheckedUInt64.java:15` |
| `xCheckedUInt8.INSTANCE` | `xCheckedUInt8` | `template/numbers/xCheckedUInt8.java:12` |
| `xDec128.INSTANCE` | `xDec128` | `template/numbers/xDec128.java:21` |
| `xDec32.INSTANCE` | `xDec32` | `template/numbers/xDec32.java:21` |
| `xDec64.INSTANCE` | `xDec64` | `template/numbers/xDec64.java:21` |
| `xFPLiteral.INSTANCE` | `xFPLiteral` | `template/numbers/xFPLiteral.java:33` |
| `xFloat16.INSTANCE` | `xFloat16` | `template/numbers/xFloat16.java:16` |
| `xFloat32.INSTANCE` | `xFloat32` | `template/numbers/xFloat32.java:19` |
| `xFloat64.INSTANCE` | `xFloat64` | `template/numbers/xFloat64.java:16` |
| `xInt128.INSTANCE` | `xInt128` | `template/numbers/xInt128.java:11` |
| `xInt16.INSTANCE` | `xInt16` | `template/numbers/xInt16.java:12` |
| `xInt32.INSTANCE` | `xInt32` | `template/numbers/xInt32.java:12` |
| `xInt64.INSTANCE` | `xInt64` | `template/numbers/xInt64.java:16` |
| `xInt8.INSTANCE` | `xInt8` | `template/numbers/xInt8.java:15` |
| `xIntLiteral.INSTANCE` | `xIntLiteral` | `template/numbers/xIntLiteral.java:41` |
| `xIntN.INSTANCE` | `xIntN` | `template/numbers/xIntN.java:19` |
| `xNibble.INSTANCE` | `xNibble` | `template/numbers/xNibble.java:23` |
| `xUInt128.INSTANCE` | `xUInt128` | `template/numbers/xUInt128.java:10` |
| `xUInt16.INSTANCE` | `xUInt16` | `template/numbers/xUInt16.java:12` |
| `xUInt32.INSTANCE` | `xUInt32` | `template/numbers/xUInt32.java:12` |
| `xUInt64.INSTANCE` | `xUInt64` | `template/numbers/xUInt64.java:21` |
| `xUInt8.INSTANCE` | `xUInt8` | `template/numbers/xUInt8.java:19` |
| `xUIntN.INSTANCE` | `xUIntN` | `template/numbers/xUIntN.java:12` |
| `xClass.INSTANCE` | `xClass` | `template/reflect/xClass.java:53` |
| `xClassTemplate.INSTANCE` | `xClassTemplate` | `template/reflect/xClassTemplate.java:21` |
| `xEnumValue.INSTANCE` | `xEnumValue` | `template/reflect/xEnumValue.java:20` |
| `xEnumeration.INSTANCE` | `xEnumeration` | `template/reflect/xEnumeration.java:31` |
| `xInjector.INSTANCE` | `xInjector` | `template/reflect/xInjector.java:23` |
| `xModule.INSTANCE` | `xModule` | `template/reflect/xModule.java:48` |
| `xPackage.INSTANCE` | `xPackage` | `template/reflect/xPackage.java:47` |
| `xPackage.LIST_MAP_TEMPLATE` | `ClassTemplate` | `template/reflect/xPackage.java:311` |
| `xRef.INSTANCE` | `xRef` | `template/reflect/xRef.java:62` |
| `xVar.INSTANCE` | `xVar` | `template/reflect/xVar.java:30` |
| `xChar.INSTANCE` | `xChar` | `template/text/xChar.java:41` |
| `xRegEx.INSTANCE` | `xRegEx` | `template/text/xRegEx.java:43` |
| `xString.INSTANCE` | `xString` | `template/text/xString.java:46` |

#### Maps of templates (4)

Filled when a runtime boots.

| Field | Type | Declared at |
|---|---|---|
| `xRTDelegate.DELEGATES` | `xRTDelegate>` | `template/_native/collections/arrays/xRTDelegate.java:943` |
| `xRTViewToBit.VIEWS` | `xRTViewToBit>` | `template/_native/collections/arrays/xRTViewToBit.java:107` |
| `xAtomic.NUMBER_TEMPLATES` | `xAtomic>` | `template/annotations/xAtomic.java:249` |
| `xArray.ARRAY_TEMPLATES` | `xArray>` | `template/collections/xArray.java:1054` |

#### Handles (15)

Objects of the runtime's type system, such as `xBoolean.TRUE` and `xNullable.NULL`, which code compares by identity.

| Field | Type | Declared at |
|---|---|---|
| `xBoolean.FALSE` | `xBoolean.BooleanHandle` | `template/xBoolean.java:19` |
| `xBoolean.TRUE` | `xBoolean.BooleanHandle` | `template/xBoolean.java:18` |
| `xNullable.NULL` | `xEnum.EnumHandle` | `template/xNullable.java:14` |
| `xOrdered.EQUAL` | `xEnum.EnumHandle` | `template/xOrdered.java:17` |
| `xOrdered.GREATER` | `xEnum.EnumHandle` | `template/xOrdered.java:18` |
| `xOrdered.LESSER` | `xEnum.EnumHandle` | `template/xOrdered.java:16` |
| `xRTFunction.NATIVE_NO_OP` | `xRTFunction.FunctionHandle` | `template/_native/reflect/xRTFunction.java:1584` |
| `xRTFunction.FullyBoundHandle.NO_OP` | `xRTFunction.FullyBoundHandle` | `template/_native/reflect/xRTFunction.java:1016` |
| `xTuple.H_VOID` | `xTuple.TupleHandle` | `template/collections/xTuple.java:46` |
| `xBit.ONE` | `ObjectHandle.JavaLong` | `template/numbers/xBit.java:196` |
| `xBit.ZERO` | `ObjectHandle.JavaLong` | `template/numbers/xBit.java:195` |
| `xString.EMPTY_ARRAY` | `xString.StringHandle` | `template/text/xString.java:440` |
| `xString.EMPTY_STRING` | `xString.StringHandle` | `template/text/xString.java:439` |
| `xString.ONE` | `xString.StringHandle` | `template/text/xString.java:442` |
| `xString.ZERO` | `xString.StringHandle` | `template/text/xString.java:441` |

#### Compositions (29)

Class compositions made from the core module when a runtime boots.

| Field | Type | Declared at |
|---|---|---|
| `xException.s_clzAccessDeniedException` | `ClassComposition` | `template/xException.java:368` |
| `xException.s_clzDeadlock` | `ClassComposition` | `template/xException.java:351` |
| `xException.s_clzDivisionByZero` | `ClassComposition` | `template/xException.java:365` |
| `xException.s_clzException` | `ClassComposition` | `template/xException.java:352` |
| `xException.s_clzFileAlreadyExistsException` | `ClassComposition` | `template/xException.java:369` |
| `xException.s_clzFileNotFoundException` | `ClassComposition` | `template/xException.java:367` |
| `xException.s_clzIOException` | `ClassComposition` | `template/xException.java:370` |
| `xException.s_clzIOIllegalUTF` | `ClassComposition` | `template/xException.java:371` |
| `xException.s_clzIllegalArgument` | `ClassComposition` | `template/xException.java:353` |
| `xException.s_clzIllegalState` | `ClassComposition` | `template/xException.java:354` |
| `xException.s_clzInvalidType` | `ClassComposition` | `template/xException.java:355` |
| `xException.s_clzNotImplemented` | `ClassComposition` | `template/xException.java:356` |
| `xException.s_clzOutOfBounds` | `ClassComposition` | `template/xException.java:357` |
| `xException.s_clzOutOfMemory` | `ClassComposition` | `template/xException.java:358` |
| `xException.s_clzPathException` | `ClassComposition` | `template/xException.java:366` |
| `xException.s_clzReadOnly` | `ClassComposition` | `template/xException.java:359` |
| `xException.s_clzSizeLimited` | `ClassComposition` | `template/xException.java:360` |
| `xException.s_clzStackOverflow` | `ClassComposition` | `template/xException.java:361` |
| `xException.s_clzTimedOut` | `ClassComposition` | `template/xException.java:362` |
| `xException.s_clzTypeMismatch` | `ClassComposition` | `template/xException.java:363` |
| `xException.s_clzUnsupported` | `ClassComposition` | `template/xException.java:364` |
| `xObject.CLASS` | `ClassComposition` | `template/xObject.java:15` |
| `xRTPropertyClassTemplate.PROPERTY_CLASS_TEMPLATE_COMP` | `TypeComposition` | `template/_native/reflect/xRTPropertyClassTemplate.java:275` |
| `xArray.BIT_ARRAY_CLZ` | `TypeComposition` | `template/collections/xArray.java:1044` |
| `xArray.BOOLEAN_ARRAY_CLZ` | `TypeComposition` | `template/collections/xArray.java:1045` |
| `xArray.BYTE_ARRAY_CLZ` | `TypeComposition` | `template/collections/xArray.java:1046` |
| `xArray.CHAR_ARRAY_CLZ` | `TypeComposition` | `template/collections/xArray.java:1047` |
| `xArray.OBJECT_ARRAY_CLZ` | `TypeComposition` | `template/collections/xArray.java:1042` |
| `xArray.STRING_ARRAY_CLZ` | `TypeComposition` | `template/collections/xArray.java:1043` |

#### Pool-bound structures and constants (79)

Structures and constants of the core module, bound to the constant pool of the runtime that booted.

| Field | Type | Declared at |
|---|---|---|
| `Utils.ANNOTATION_ARRAY_TYPE` | `TypeConstant` | `Utils.java:1785` |
| `Utils.ANNOTATION_CONSTRUCT` | `MethodStructure` | `Utils.java:1779` |
| `Utils.ANNOTATION_TEMPLATE_CONSTRUCT` | `MethodStructure` | `Utils.java:1780` |
| `Utils.ARGUMENT_ARRAY_TYPE` | `TypeConstant` | `Utils.java:1786` |
| `Utils.ARGUMENT_CONSTRUCT` | `MethodStructure` | `Utils.java:1781` |
| `Utils.CONST_HELPER` | `ClassStructure` | `Utils.java:1774` |
| `Utils.LIST_MAP_CONSTRUCT` | `MethodStructure` | `Utils.java:1783` |
| `Utils.RT_PARAMETER_CONSTRUCT` | `MethodStructure` | `Utils.java:1782` |
| `Utils.SIG_FREEZE` | `SignatureConstant` | `Utils.java:1787` |
| `Utils.SIG_GET_RESOURCE` | `SignatureConstant` | `Utils.java:1788` |
| `Utils.SIG_INJECT` | `SignatureConstant` | `Utils.java:1789` |
| `Utils.STRING_VALUE_OF` | `MethodStructure` | `Utils.java:1784` |
| `Identity.INCEPTION_CLASS` | `ClassConstant` | `template/Identity.java:24` |
| `xConst.DATE_CONSTRUCT` | `MethodStructure` | `template/xConst.java:799` |
| `xConst.DURATION_CONSTRUCT` | `MethodStructure` | `template/xConst.java:802` |
| `xConst.FN_APPEND_TO` | `MethodStructure` | `template/xConst.java:794` |
| `xConst.FN_ESTIMATE_LENGTH` | `MethodStructure` | `template/xConst.java:793` |
| `xConst.FN_FREEZE` | `MethodStructure` | `template/xConst.java:795` |
| `xConst.HASH_SIG` | `SignatureConstant` | `template/xConst.java:806` |
| `xConst.NIBBLE_CONSTRUCT` | `MethodStructure` | `template/xConst.java:797` |
| `xConst.PATH_CONSTRUCT` | `MethodStructure` | `template/xConst.java:804` |
| `xConst.RANGE_CONSTRUCT` | `MethodStructure` | `template/xConst.java:796` |
| `xConst.TIMEOFDAY_CONSTRUCT` | `MethodStructure` | `template/xConst.java:800` |
| `xConst.TIMEZONE_CONSTRUCT` | `MethodStructure` | `template/xConst.java:801` |
| `xConst.TIME_CONSTRUCT` | `MethodStructure` | `template/xConst.java:798` |
| `xConst.VERSION_CONSTRUCT` | `MethodStructure` | `template/xConst.java:803` |
| `xEnum.RANGE_CTOR` | `MethodStructure` | `template/xEnum.java:442` |
| `xService.INCEPTION_CLASS` | `ClassConstant` | `template/xService.java:48` |
| `xService.REMAINING_TIME` | `PropertyConstant` | `template/xService.java:576` |
| `xRTKeyStore.s_typeNamedPassword` | `TypeConstant` | `template/_native/crypto/xRTKeyStore.java:574` |
| `xCPDirectory.s_constructor` | `MethodStructure` | `template/_native/fs/xCPDirectory.java:53` |
| `xCPFile.s_constructor` | `MethodStructure` | `template/_native/fs/xCPFile.java:53` |
| `xCPFileStore.s_constructor` | `MethodStructure` | `template/_native/fs/xCPFileStore.java:155` |
| `xOSDirectory.s_constructor` | `MethodStructure` | `template/_native/fs/xOSDirectory.java:128` |
| `xOSFile.s_constructor` | `MethodStructure` | `template/_native/fs/xOSFile.java:502` |
| `xOSStorage.s_methodOnEvent` | `MethodStructure` | `template/_native/fs/xOSStorage.java:364` |
| `xRTBuffer.PROP_RAW_BYTES` | `PropertyConstant` | `template/_native/io/xRTBuffer.java:97` |
| `xRTCompiler.GET_MODULE_ID` | `MethodConstant` | `template/_native/lang/src/xRTCompiler.java:498` |
| `xContainerLinker.GET_RESOURCE` | `SignatureConstant` | `template/_native/mgmt/xContainerLinker.java:315` |
| `xRTNameService.BYTE_ARRAY_ARRAY_TYPE` | `TypeConstant` | `template/_native/net/xRTNameService.java:281` |
| `xRTClassTemplate.ANNOTATION_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTClassTemplate.java:579` |
| `xRTClassTemplate.CLASS_TEMPLATE_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTClassTemplate.java:576` |
| `xRTClassTemplate.CLASS_TEMPLATE_TYPE` | `TypeConstant` | `template/_native/reflect/xRTClassTemplate.java:575` |
| `xRTClassTemplate.CONTRIBUTION_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTClassTemplate.java:580` |
| `xRTClassTemplate.CREATE_CONTRIB_METHOD` | `MethodStructure` | `template/_native/reflect/xRTClassTemplate.java:585` |
| `xRTClassTemplate.CREATE_TYPE_PARAMETERS_METHOD` | `MethodStructure` | `template/_native/reflect/xRTClassTemplate.java:586` |
| `xRTClassTemplate.EMPTY_PARAMETER_ARRAY` | `ArrayConstant` | `template/_native/reflect/xRTClassTemplate.java:582` |
| `xRTClassTemplate.METHOD_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTClassTemplate.java:578` |
| `xRTClassTemplate.MULTI_METHOD_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTClassTemplate.java:577` |
| `xRTFileTemplate.FILE_TEMPLATE_TYPE` | `TypeConstant` | `template/_native/reflect/xRTFileTemplate.java:328` |
| `xRTFileTemplate.LINK_MODULES_METHOD` | `MethodStructure` | `template/_native/reflect/xRTFileTemplate.java:329` |
| `xRTFunction.EMPTY_FUNCTION_ARRAY` | `ArrayConstant` | `template/_native/reflect/xRTFunction.java:1587` |
| `xRTFunction.FUNCTION_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTFunction.java:1586` |
| `xRTFunction.TO_ARRAY` | `MethodStructure` | `template/_native/reflect/xRTFunction.java:1595` |
| `xRTModuleTemplate.MODULE_TEMPLATE_TYPE` | `TypeConstant` | `template/_native/reflect/xRTModuleTemplate.java:174` |
| `xRTPackageTemplate.PACKAGE_TEMPLATE_TYPE` | `TypeConstant` | `template/_native/reflect/xRTPackageTemplate.java:52` |
| `xRTProperty.EMPTY_PROPERTY_ARRAY` | `ArrayConstant` | `template/_native/reflect/xRTProperty.java:390` |
| `xRTType.EMPTY_TYPE_ARRAY` | `ArrayConstant` | `template/_native/reflect/xRTType.java:1921` |
| `xRTType.PROP_CALCULATE` | `PropertyConstant` | `template/_native/reflect/xRTType.java:1927` |
| `xRTType.PROP_HASHER` | `PropertyConstant` | `template/_native/reflect/xRTType.java:1928` |
| `xRTType.TYPE_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTType.java:1920` |
| `xRTTypeTemplate.CREATE_COMPOSITION_METHOD` | `MethodStructure` | `template/_native/reflect/xRTTypeTemplate.java:860` |
| `xRTTypeTemplate.TEMPLATE_ARRAY_TYPE` | `TypeConstant` | `template/_native/reflect/xRTTypeTemplate.java:581` |
| `xFuture.TYPE` | `TypeConstant` | `template/annotations/xFuture.java:43` |
| `xArray.CALCULATE_HASH` | `MethodStructure` | `template/collections/xArray.java:1052` |
| `xArray.CREATE_LIST_SET` | `MethodStructure` | `template/collections/xArray.java:1049` |
| `xArray.FILL_FROM_ITERABLE` | `MethodStructure` | `template/collections/xArray.java:1050` |
| `xArray.LIST_INDEX_OF` | `MethodStructure` | `template/collections/xArray.java:1051` |
| `xTuple.INCEPTION_CLASS` | `ClassConstant` | `template/collections/xTuple.java:45` |
| `xClass.CLASS_ARRAY_TYPE` | `TypeConstant` | `template/reflect/xClass.java:497` |
| `xModule.EMPTY_MODULE_ARRAY` | `ArrayConstant` | `template/reflect/xModule.java:344` |
| `xModule.MODULE_ARRAY_TYPE` | `TypeConstant` | `template/reflect/xModule.java:343` |
| `xModule.VERSION_DEFAULT` | `VersionConstant` | `template/reflect/xModule.java:345` |
| `xPackage.LIST_MAP_TYPE` | `TypeConstant` | `template/reflect/xPackage.java:310` |
| `xRef.INCEPTION_CLASS` | `ClassConstant` | `template/reflect/xRef.java:63` |
| `xRef.s_sigGet` | `SignatureConstant` | `template/reflect/xRef.java:1181` |
| `xVar.INCEPTION_CLASS` | `ClassConstant` | `template/reflect/xVar.java:31` |
| `xVar.s_sigSet` | `SignatureConstant` | `template/reflect/xVar.java:257` |
| `xString.METHOD_APPEND_TO` | `MethodStructure` | `template/text/xString.java:444` |

#### Values derived from the core modules (2)

Computed from the core module of the runtime that booted.

| Field | Type | Declared at |
|---|---|---|
| `xService.s_setAtomicProperties` | `Set<…>` | `template/xService.java:571` |
| `xRTConnector.s_sAgent` | `String` | `template/_native/web/xRTConnector.java:382` |

### B.2 Immutable but not final, category (i)

These are never reassigned, and the seven `ClassTemplate` arrays are never read. They only need `final`.

| Field | Type | Declared at |
|---|---|---|
| `ClassTemplate.BOOLEAN` | `String[]` | `ClassTemplate.java:2434` |
| `ClassTemplate.BYTES` | `String[]` | `ClassTemplate.java:2435` |
| `ClassTemplate.INT` | `String[]` | `ClassTemplate.java:2432` |
| `ClassTemplate.OBJECT` | `String[]` | `ClassTemplate.java:2431` |
| `ClassTemplate.STRING` | `String[]` | `ClassTemplate.java:2433` |
| `ClassTemplate.THIS` | `String[]` | `ClassTemplate.java:2430` |
| `ClassTemplate.VOID` | `String[]` | `ClassTemplate.java:2429` |
| `xRTClassTemplate.NO_TEMPLATES` | `xRTComponentTemplate.ComponentTemplateHandle[]` | `template/_native/reflect/xRTClassTemplate.java:573` |

### B.3 Global threads and registries, category (iii)

These are non-final. The static finals of this category are listed in B.5.

| Field | Type | Declared at |
|---|---|---|
| `xOSStorage.s_daemonWatch` | `xOSStorage.WatchServiceDaemon` | `template/_native/fs/xOSStorage.java:366` |
| `xLocalClock.TIMER` | `Timer` | `template/_native/temporal/xLocalClock.java:319` |

### B.4 Process-level, category (iv)

These are JLine's reader and terminal, in two classes; `DebugConsole`'s reader; and `Runtime.s_failureReporter`, a JVM-wide setter. The process effects that are not fields are listed in parallel-runtime.md 2.3 (iv): `System.exit`, the captured process streams, system properties and files.

| Field | Type | Declared at |
|---|---|---|
| `DebugConsole.LINE_READER` | `LineReader` | `DebugConsole.java:2421` |
| `DebugConsole.READER` | `BufferedReader` | `DebugConsole.java:2431` |
| `DebugConsole.TERMINAL` | `Terminal` | `DebugConsole.java:2426` |
| `Runtime.s_failureReporter` | `Consumer<…>` | `Runtime.java:202` |
| `xTerminalConsole.READER` | `LineReader` | `template/_native/io/xTerminalConsole.java:228` |
| `xTerminalConsole.TERMINAL` | `Terminal` | `template/_native/io/xTerminalConsole.java:229` |

### B.5 Static finals whose contents are not the same in every runtime

| Field | What it holds | Declared at |
|---|---|---|
| `xArray.CONSTRUCTORS` | per-runtime: `MethodConstant`s that `initNative` fills | `template/collections/xArray.java:1038` |
| `xTerminalConsole.CONSOLE_LOG` | global: an unsynchronized 1,024-line ring buffer of the terminal console's output | `template/_native/io/xTerminalConsole.java:227` |
| `DebugConsole.INSTANCE` | global: the console debugger, every runtime's default debugger, with its breakpoints and step mode | `DebugConsole.java:2416` |
| `Fiber.s_counter`, `ObjectHandle.TransientId.s_hashCode`, `xExternalConsole.CONSOLE_ID` | global, but harmless: atomic, monotonic id counters | `Fiber.java:696`, `ObjectHandle.java:993`, `template/_native/io/xExternalConsole.java:224` |
| `TypeConstant.s_setRecursions` (in `org.xvm.asm`) | global: the log-deduplicating set of rejected `isA()` recursions; made concurrent on this branch and in #826 | `asm/constants/TypeConstant.java:8711` |

### B.6 Thread-locals

| Field | Scope | Declared at |
|---|---|---|
| `ServiceContext.s_tloContext` | per thread; set and restored around each drain | `ServiceContext.java:2323` |
| `ConstantPool.s_tloPool` (in `org.xvm.asm`) | per thread; booting a runtime sets it without restoring it | `asm/ConstantPool.java:3829` |
| `MultiMethodStructure.s_tloIgnoreNative` (in `org.xvm.asm`) | per thread | `asm/MultiMethodStructure.java:407` |
| `JumpNSample.f_rnd` (in `org.xvm.asm.op`) | `ThreadLocalRandom.current()` captured once in a static and used from every pool thread; correlated sampling, not unsafe | `asm/op/JumpNSample.java:65` |

The paths that start with `asm/` are under `javatools/src/main/java/org/xvm/`.

### B.7 The JIT bridge (24, per JIT instance already)

The bridge's classes are loaded per `Xvm` through a class loader of their own, so these statics are per JIT instance already, as long as the bridge stays off javatools' class path (parallel-runtime.md appendix A). They are listed for completeness.
- `NanosTimer.TIMER` is one `Timer` thread per `Xvm`, which is never cancelled.
- `RTRandom.THREAD_LOCAL` is one generator per `Xvm`.
- The rest are `$INSTANCE` singletons of enum values. parallel-runtime.md counted 14 at `d2ecd0a254`; `File.WriteOption`'s ten values have been added since.

| Field | Declared at, under `javatools_jitbridge/src/main/java/org/xtclang/` |
|---|---|
| `RTRandom.THREAD_LOCAL` | `_native/numbers/RTRandom.java:233` |
| `NanosTimer.TIMER` | `_native/temporal/NanosTimer.java:63` |
| `Ordered.Equal.$INSTANCE` | `ecstasy/Ordered.java:56` |
| `Ordered.Greater.$INSTANCE` | `ecstasy/Ordered.java:63` |
| `Ordered.Lesser.$INSTANCE` | `ecstasy/Ordered.java:49` |
| `Array.Mutability.Constant.$INSTANCE` | `ecstasy/collections/Array.java:113` |
| `Array.Mutability.Fixed.$INSTANCE` | `ecstasy/collections/Array.java:127` |
| `Array.Mutability.Mutable.$INSTANCE` | `ecstasy/collections/Array.java:134` |
| `Array.Mutability.Persistent.$INSTANCE` | `ecstasy/collections/Array.java:120` |
| `File.WriteOption.Append.$INSTANCE` | `ecstasy/fs/File.java:137` |
| `File.WriteOption.Create.$INSTANCE` | `ecstasy/fs/File.java:109` |
| `File.WriteOption.Ensure.$INSTANCE` | `ecstasy/fs/File.java:102` |
| `File.WriteOption.Exclusive.$INSTANCE` | `ecstasy/fs/File.java:144` |
| `File.WriteOption.Sparse.$INSTANCE` | `ecstasy/fs/File.java:116` |
| `File.WriteOption.SyncAll.$INSTANCE` | `ecstasy/fs/File.java:158` |
| `File.WriteOption.SyncData.$INSTANCE` | `ecstasy/fs/File.java:151` |
| `File.WriteOption.Temp.$INSTANCE` | `ecstasy/fs/File.java:123` |
| `File.WriteOption.Truncate.$INSTANCE` | `ecstasy/fs/File.java:130` |
| `File.WriteOption.Write.$INSTANCE` | `ecstasy/fs/File.java:95` |
| `FPNumber.Rounding.TiesToAway.$INSTANCE` | `ecstasy/numbers/FPNumber.java:490` |
| `FPNumber.Rounding.TiesToEven.$INSTANCE` | `ecstasy/numbers/FPNumber.java:483` |
| `FPNumber.Rounding.TowardNegative.$INSTANCE` | `ecstasy/numbers/FPNumber.java:511` |
| `FPNumber.Rounding.TowardPositive.$INSTANCE` | `ecstasy/numbers/FPNumber.java:497` |
| `FPNumber.Rounding.TowardZero.$INSTANCE` | `ecstasy/numbers/FPNumber.java:504` |
