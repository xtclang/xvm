# EmbeddingSupport, second round: instances and module-set compiles

The design of branch `lagergren/embedding-instances`, as its code stands at `0aa8338631`: what it does, why we need it,
what it costs and saves, which decisions were made and why, and what is left to design. The code diffs are in the
appendices.

The branch is pushed for reading only. There is no pull request, and it has not been merged or cherry-picked
anywhere. Per the decision of 2026-11-29, it stays that way until it has been evaluated together.  It sits on errs at `670e4e8e14`, and every diff below is
against that commit.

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
[B, the runtime's JVM-wide statics](#appendix-b-the-runtimes-jvm-wide-statics),
[C, the main code diff](#appendix-c-the-main-code-diff), [D, the test diff](#appendix-d-the-test-diff).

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

The prototype is the branch `lagergren/gradle-embedded-compile`: three local commits on this branch's head,
`59a0dade5c`, not pushed. It builds step 1 of section 12.3, in two steps: an instance per task, then one
instance per core shared by the build's tasks.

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

### 13.2 For Gradle and the build daemon: a prototype exists

Section 12.3 gives the steps: an opt-in in-daemon compile, measurements, a one-pass XDK task only if they ask for
it, and a default change only on evidence. Here is what each needs. The prototype of section 12.6 built the
first step, and each item says what it settled.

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
  - the core kept across builds, the big gain for pure-XTC repositories (platform 12 to 19 s → 3 s): a soak over
    many builds, an eviction rule per javatools fingerprint and per core, and a heap budget for the daemon;
  - the remaining gap to `DIRECT` within a build: inputs shared by content, or a small pool of instances per core;
  - #828 or #834 on master, for `DIRECT`'s output. The prototype's loader already runs with assertions on;
  - `DIRECT`'s deprecation when `EMBEDDED` lands, and its removal a release or two later (section 12.7).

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
| This document: `DIRECT`'s deprecation once `EMBEDDED` lands | 1 | the head |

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

The full source, with its Javadoc, is in appendix C: `ModuleSet.java`, `ModuleSetBuild.java` and the changes to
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

## Appendix C: the main code diff

`git diff 670e4e8e14 0aa8338631 -- javatools/src/main lang/lsp-server/src/main lang/detekt-baseline.xml`

`````diff
diff --git a/javatools/src/main/java/org/xvm/api/EmbeddingSupport.java b/javatools/src/main/java/org/xvm/api/EmbeddingSupport.java
index 54af91d973..857ac3bfd7 100644
--- a/javatools/src/main/java/org/xvm/api/EmbeddingSupport.java
+++ b/javatools/src/main/java/org/xvm/api/EmbeddingSupport.java
@@ -10,10 +10,15 @@ import java.io.File;
 import java.io.IOException;
 import java.io.PrintWriter;
 
+import java.lang.ref.Reference;
+import java.lang.ref.ReferenceQueue;
+import java.lang.ref.WeakReference;
+
 import java.time.Instant;
 
 import java.util.Arrays;
 import java.util.Collections;
+import java.util.HashMap;
 import java.util.HashSet;
 import java.util.IdentityHashMap;
 import java.util.List;
@@ -22,6 +27,10 @@ import java.util.Objects;
 import java.util.Optional;
 import java.util.Set;
 
+import java.util.concurrent.atomic.AtomicReference;
+
+import java.util.concurrent.locks.ReentrantLock;
+
 import java.util.function.Function;
 
 import java.util.stream.Stream;
@@ -77,43 +86,87 @@ import static org.xvm.util.Handy.resolveFile;
 import static org.xvm.util.Severity.ERROR;
 
 /**
- * A class used to support embedding Ecstasy tools. This implementation uses the Connector API to
- * run a long-running Ecstasy application (in "Container Zero") that is responsible for spinning up
- * any number of child containers to "run()" modules. EmbeddingSupport is a singleton, but it does
- * require configuration; specifically, it requires a Module Repository from which to load the core
- * Ecstasy classes. Without configuration, EmbeddingSupport will attempt to locate the core Ecstasy
- * classes using the "XDK_HOME" OS property.
- *
- * <p>Hosts must serialize compilations that share this instance's configured repository. Configuration
- * must complete before compilation or execution begins.
+ * A class used to support embedding Ecstasy tools: compiling modules, and running them through the
+ * Connector API, which runs a long-running Ecstasy application (in "Container Zero") that is
+ * responsible for spinning up any number of child containers to "run()" modules.
  *
- * <p>EmbeddingSupport is a singleton because running a module requires the interpreter, and the
- * interpreter keeps JVM-wide state. When the Connector creates its NativeContainer, the container
- * constructs every native class template, and the template constructors assign static fields such
- * as {@code xObject.INSTANCE} and {@code xObject.CLASS}; there are about 150 such assignments in
- * the {@code org.xvm.runtime} classes. A second interpreter in the same JVM would overwrite them
- * underneath the first, so there can be only one interpreter, and therefore only one
- * EmbeddingSupport, whose core repository can be configured only once.
+ * <p>An EmbeddingSupport belongs to one core repository, the Module Repository from which it loads
+ * the core Ecstasy classes and the other libraries that the modules it compiles and runs import.
+ * A host makes one with {@link #EmbeddingSupport(ModuleRepository)} or {@link #forModulePath} for
+ * each core repository it serves, keeps it as long as it serves that repository, and closes it
+ * with {@link #close()}. Two instances over different core repository objects compile
+ * independently, also at the same time on different threads; instances over the same object
+ * compile one at a time, as one instance would. {@link #instance()} is the process default, for a
+ * host with a single core repository: it is configured once, by {@link #configure} or, without
+ * that, from the "XDK_HOME" environment variable, and lasts as long as the JVM.
  *
- * <p>Compiling does not use the interpreter, so it does not need the singleton: a
- * {@link ModuleCompiler} can be created for any core repository, any number of times. The compile
- * methods here are a convenience that compile against the configured core repository.
+ * <p>An instance runs one compilation at a time, and so do all the instances over one core
+ * repository object: compilations read the source modules of the core repository, and a few
+ * objects that those modules hand to every copy of them are not safe for concurrent use, so a
+ * compilation on another thread waits for the one in progress, whichever of those instances runs
+ * it. Two repository objects that are equal but distinct, such as two DirRepository objects over
+ * one directory, count as two: each loads modules of its own. What a host reads of a
+ * compilation's structures after the call has returned shares those objects too, so a host that
+ * reads them while it compiles on another thread must serialize the two itself. Configuration
+ * must complete before compilation or execution begins.
  *
- * <p>The restriction could be removed by making the static runtime state belong to the runtime
- * that creates it: the templates and class compositions that are now in static fields would be
- * held by the NativeContainer, which already maps types to their templates, and reached through
- * the container that each template already refers to. With no JVM-wide state left, a Connector,
- * and with it EmbeddingSupport, could be an ordinary object created for a given core repository,
- * and {@link #configure} would become a constructor.
+ * <p>Running a module needs the interpreter, and the interpreter keeps JVM-wide state. When the
+ * Connector creates its NativeContainer, the container constructs every native class template, and
+ * the template constructors assign static fields such as {@code xObject.INSTANCE} and
+ * {@code xObject.CLASS}; there are about 280 such assignments in the {@code org.xvm.runtime}
+ * classes. A second interpreter in the same JVM would overwrite them underneath the first. So,
+ * while any number of instances may compile, only one instance in a JVM may run modules: a run of
+ * another one throws IllegalStateException, and closing the first is what lets another one start
+ * its interpreter. The command-line runner's connectors are not counted. The restriction could be
+ * removed by
+ * making the static runtime state belong to the runtime that creates it: the templates and class
+ * compositions that are now in static fields would be held by the NativeContainer, which already
+ * maps types to their templates, and reached through the container that each template already
+ * refers to.
  */
-public class EmbeddingSupport {
+public final class EmbeddingSupport
+        implements AutoCloseable {
     // ----- internal (construction etc.) ----------------------------------------------------------
 
     /**
-     * Internal constructor.
+     * Internal constructor, for the default instance, which is configured later.
      */
     EmbeddingSupport() {}
 
+    /**
+     * Construct an EmbeddingSupport for a core repository. It is configured with that repository
+     * and the built-in default injector: {@link #configure} accepts only the same configuration
+     * again.
+     *
+     * @param coreRepo  the ModuleRepository to load the core libraries from
+     */
+    public EmbeddingSupport(@NotNull ModuleRepository coreRepo) {
+        configure(requireNonNull(coreRepo, "coreRepo"), null);
+    }
+
+    /**
+     * Construct an EmbeddingSupport for a module path, as the command line's {@code -L} gives one:
+     * the core libraries come from the path's directories and {@code .xtc} files, searched in order.
+     *
+     * @param path  the module path; each entry must exist
+     *
+     * @return a new instance for that module path
+     *
+     * @throws IllegalArgumentException if the path is empty or an entry does not exist
+     */
+    public static EmbeddingSupport forModulePath(@NotNull List<File> path) {
+        if (path.isEmpty()) {
+            throw new IllegalArgumentException("The module path is empty");
+        }
+        path.stream().filter(file -> !file.exists()).findFirst().ifPresent(file -> {
+            throw new IllegalArgumentException("The module path entry " + file + " does not exist");
+        });
+        var repos = path.stream()
+                .map(file -> ModuleRepository.of(file, true))
+                .toArray(ModuleRepository[]::new);
+        return new EmbeddingSupport(repos.length == 1 ? repos[0] : new LinkedRepository(repos));
+    }
+
     /**
      * Internal singleton implementation.
      */
@@ -121,9 +174,94 @@ public class EmbeddingSupport {
         static final EmbeddingSupport instance = new EmbeddingSupport();
     }
 
-    private static final Object LOCK = new Object();
+    /**
+     * Guards this instance's configuration and its connector.
+     */
+    private final Object lock = new Object();
+
+    /**
+     * The compile lock of this instance's core repository, which every instance over that
+     * repository object shares: held by the compilation in progress, and by {@link #close()},
+     * which waits for it; taken before {@link #lock} where both are. Null until this instance is
+     * configured; set under {@link #lock} before {@link #configured}, which publishes it.
+     */
+    private ReentrantLock compileLock;
+
+    /**
+     * The compile locks of the core repositories, one for each repository object, by identity:
+     * the compilations of the instances over one repository share the objects that its source
+     * modules hand to every copy of them, so they take turns, as one instance's do. Each
+     * repository is held weakly, so its entry lasts as long as the repository, which every
+     * instance over it holds. A WeakHashMap would compare by equals, which DirRepository,
+     * FileRepository and ModuleInfoRepository override: its entry for one of two equal
+     * repositories would go when that one is collected, while the instances over the other still
+     * hold that lock, and a new instance over the other would get another lock. Two equal
+     * repositories that are distinct objects load modules of their own, so they need no common
+     * lock.
+     */
+    private static final class CompileLocks {
+        private static final Map<Key, ReentrantLock>          LOCKS   = new HashMap<>();
+        private static final ReferenceQueue<ModuleRepository> CLEARED = new ReferenceQueue<>();
+
+        private CompileLocks() {}
+
+        /**
+         * @param repo  a core repository
+         *
+         * @return the compile lock of that repository object
+         */
+        static synchronized ReentrantLock of(ModuleRepository repo) {
+            Reference<? extends ModuleRepository> cleared;
+            while ((cleared = CLEARED.poll()) != null) {
+                LOCKS.remove(cleared);
+            }
+            return LOCKS.computeIfAbsent(new Key(repo, CLEARED), _ -> new ReentrantLock());
+        }
+
+        /**
+         * A repository, held weakly and compared by identity. Once cleared, a key is equal only to
+         * itself, so the key that the queue gives back removes its own entry and no other.
+         */
+        private static final class Key
+                extends WeakReference<ModuleRepository> {
+            private final int hash;
+
+            Key(ModuleRepository repo, ReferenceQueue<ModuleRepository> queue) {
+                super(repo, queue);
+                hash = System.identityHashCode(repo);
+            }
+
+            @Override
+            public int hashCode() {
+                return hash;
+            }
+
+            @Override
+            public boolean equals(Object obj) {
+                var repo = get();
+                return obj == this || repo != null && obj instanceof Key that && repo == that.get();
+            }
+        }
+    }
+
+    /**
+     * The instance whose interpreter runs in this JVM, if one does. Starting an interpreter
+     * constructs its native container, which assigns the templates' static fields, such as
+     * {@code xBoolean.TRUE}, so a second one would overwrite them under the first.
+     */
+    private static final AtomicReference<EmbeddingSupport> RUNTIME_OWNER = new AtomicReference<>();
+
+    /**
+     * Serializes the start of an interpreter across instances: the owner's claim and the
+     * construction of its native container, which writes those statics, happen as one.
+     */
+    private static final Object RUNTIME_LOCK = new Object();
 
-    private static final Console SILENT_CONSOLE = new Console() {
+    /**
+     * The console of the compiles that run here: what the command line prints goes nowhere, and
+     * the diagnostics go to the caller's listeners.
+     */
+    static final Console SILENT_CONSOLE = new Console() {
         @Override
         public String out(Object value) {
             return String.valueOf(value);
@@ -136,10 +274,17 @@ public class EmbeddingSupport {
     };
 
     private volatile boolean configured;
+    private volatile boolean closed;
     private ModuleRepository cfgRepo;
     private String           cfgInjector;
     private Connector        connector;
 
+    /**
+     * Under the lock: the runs that this instance started and that their hosts have not closed,
+     * which closing the instance closes before it shuts its interpreter down.
+     */
+    private final Set<InterpreterControl> runs = new HashSet<>();
+
     /**
      * Build a read-only repository over whichever of the given directories exist.
      *
@@ -210,6 +355,7 @@ public class EmbeddingSupport {
      * @throws IllegalStateException if not configured
      */
     private boolean verifyConfigured() {
+        verifyOpen();
         if (!configured) {
             // attempt to auto-configure
             String home = System.getenv("XDK_HOME");
@@ -242,31 +388,142 @@ public class EmbeddingSupport {
     }
 
     /**
+     * @throws IllegalStateException if this instance is closed
+     */
+    private void verifyOpen() {
+        if (closed) {
+            throw new IllegalStateException("EmbeddingSupport has been closed");
+        }
+    }
+
+    /**
+     * Start this instance's interpreter, if it has none yet. Only one instance in a JVM may have
+     * one: the interpreter keeps JVM-wide state.
+     *
      * @return the Connector instance
+     *
+     * @throws IllegalStateException if this instance is closed, or if another instance's
+     *                               interpreter runs in this JVM
      */
-    public Connector ensureConnector() {
-        synchronized (LOCK) {
+    Connector ensureConnector() {
+        synchronized (lock) {
+            verifyOpen();
             if (connector == null) {
-                this.connector = useJit()
-                        ? JitControl.createConnector(cfgRepo)
-                        : InterpreterControl.createConnector(cfgRepo);
+                synchronized (RUNTIME_LOCK) {
+                    var owner = RUNTIME_OWNER.get();
+                    if (owner != null && owner != this) {
+                        throw new IllegalStateException("Another EmbeddingSupport, over "
+                                + owner.getConfiguredRepository() + ", runs modules in this JVM: an"
+                                + " interpreter's runtime state is JVM-wide, so only one instance may"
+                                + " run modules until that one is closed");
+                    }
+                    RUNTIME_OWNER.set(this);
+                    try {
+                        this.connector = useJit()
+                                ? JitControl.createConnector(cfgRepo)
+                                : InterpreterControl.createConnector(cfgRepo);
+                    } finally {
+                        if (connector == null) {
+                            RUNTIME_OWNER.compareAndSet(this, null);
+                        }
+                    }
+                }
             }
             return connector;
         }
     }
 
     /**
-     * Shut down this instance's interpreter, if it has one, so that its runtime can be collected;
-     * a later run starts another. The singleton's interpreter lasts as long as the JVM; this is for
-     * the tests, which make instances of their own.
+     * Shut down this instance's interpreter, if it has one, so that its runtime can be collected
+     * and another instance can start one; a later run of this instance starts another. The
+     * singleton's interpreter lasts as long as the JVM; this is for the tests, which make
+     * instances of their own.
      */
     void shutdownInterpreter() {
-        synchronized (LOCK) {
+        synchronized (lock) {
             if (connector != null) {
-                connector.shutdown();
-                connector = null;
+                try {
+                    connector.shutdown();
+                } finally {
+                    connector = null;
+                    RUNTIME_OWNER.compareAndSet(this, null);
+                }
+            }
+        }
+    }
+
+    /**
+     * Close this instance: wait for a compilation in progress on another thread over its core
+     * repository to finish, whether this instance or another one over that repository object runs
+     * it, close the Controls of its runs that their hosts have not closed, which stops a run still
+     * going and waits for it to end, as {@link Control#close()} does, and then shut down its
+     * interpreter, if it started one, so that its runtime can be collected and another instance
+     * can run modules. Once it returns, nothing of this instance reads its core repository any
+     * more, except what a host still does with a compilation it got; the other instances over
+     * that repository go on compiling one at a time. Closing again does nothing. Once closed,
+     * compiling and running throw IllegalStateException.
+     *
+     * @throws UnsupportedOperationException for the default instance, which lasts as long as the JVM
+     */
+    @Override
+    public void close() {
+        if (this == Singleton.instance) {
+            throw new UnsupportedOperationException("The default EmbeddingSupport lasts as long as the JVM");
+        }
+        ReentrantLock compiling;
+        synchronized (lock) {
+            compiling = compileLock;
+            if (compiling == null) {
+                // never configured, so nothing compiled or ran here, and a later configure is refused
+                closed = true;
+                return;
+            }
+        }
+        compiling.lock();
+        try {
+            closeRunsAndRuntime();
+        } finally {
+            compiling.unlock();
+        }
+    }
+
+    /**
+     * Close this instance's runs and its interpreter, as {@link #close()} says.
+     */
+    private void closeRunsAndRuntime() {
+        List<InterpreterControl> open;
+        synchronized (lock) {
+            if (closed) {
+                return;
+            }
+            closed = true;
+            open = List.copyOf(runs);
+        }
+        // a run's close waits for the run to end, without this instance's lock, which no new run
+        // can take now: every run ends before its runtime shuts down, so none is left waiting
+        RuntimeException failure = null;
+        for (var run : open) {
+            try {
+                run.close();
+            } catch (RuntimeException e) {
+                if (failure == null) {
+                    failure = e;
+                } else {
+                    failure.addSuppressed(e);
+                }
             }
         }
+        shutdownInterpreter();
+        if (failure != null) {
+            throw failure;
+        }
+    }
+
+    /**
+     * @return true once {@link #close()} has been called
+     */
+    public boolean isClosed() {
+        return closed;
     }
 
     /**
@@ -274,12 +531,15 @@ public class EmbeddingSupport {
      * registered and that are still registered. A run releases its console when it ends, so this is
      * zero between runs; JIT runs register none.
      *
-     * @return the number of registered external consoles
+     * @return the number of registered external consoles; zero if this instance has not started
+     *         its interpreter, which this does not start
      */
     public int registeredConsoles() {
-        return ensureConnector() instanceof InterpreterConnector interpreter
-                ? xExternalConsole.registeredCount(interpreter.getNativeContainer())
-                : 0;
+        synchronized (lock) {
+            return connector instanceof InterpreterConnector interpreter
+                    ? xExternalConsole.registeredCount(interpreter.getNativeContainer())
+                    : 0;
+        }
     }
 
     /**
@@ -288,18 +548,26 @@ public class EmbeddingSupport {
      * A thread that a pool thread starts, such as the JDK's for a CompletableFuture's timeout,
      * joins the pool's thread group but is not one of these; JIT runs have no pool.
      *
-     * @return the number of threads in the runtime's pool
+     * @return the number of threads in the runtime's pool; zero if this instance has not started
+     *         its interpreter, which this does not start
      */
     public int poolThreads() {
-        return ensureConnector() instanceof InterpreterConnector interpreter
-                ? interpreter.getNativeContainer().f_runtime.f_executorXVM.getPoolSize()
-                : 0;
+        synchronized (lock) {
+            return connector instanceof InterpreterConnector interpreter
+                    ? interpreter.getNativeContainer().f_runtime.f_executorXVM.getPoolSize()
+                    : 0;
+        }
     }
 
     // ----- API -----------------------------------------------------------------------------------
 
     /**
-     * @return the singleton EmbeddingSupport instance
+     * The process default, for a host with a single core repository. It is configured once, by
+     * {@link #configure}, or else from the "XDK_HOME" environment variable on first use, and it
+     * cannot be closed. A host that serves more than one core repository, or that wants to release
+     * one, makes an instance of its own for each with {@link #EmbeddingSupport(ModuleRepository)}.
+     *
+     * @return the default EmbeddingSupport instance
      */
     public static EmbeddingSupport instance() {
         return Singleton.instance;
@@ -308,7 +576,10 @@ public class EmbeddingSupport {
     /**
      * Provide configuration for the underlying Ecstasy tools and libraries before compiling or
      * running a module. Repeating the same configuration is allowed; a conflicting configuration
-     * is rejected. Passive configuration and footprint queries do not require initialization.
+     * is rejected. Passive configuration and footprint queries do not require initialization. An
+     * instance constructed for a core repository is configured already, with that repository.
+     * The first configuration gives this instance the compile lock of the repository object,
+     * which the other instances over that object share.
      *
      * @param coreRepo        the ModuleRepository to load the core libraries from
      * @param customInjector  (optional) "module:class" name of a custom injector implementation to
@@ -317,8 +588,10 @@ public class EmbeddingSupport {
      *
      * @return this configured host support instance
      */
-    public EmbeddingSupport configure(ModuleRepository coreRepo, String customInjector) {
-        synchronized (LOCK) {
+    public EmbeddingSupport configure(@NotNull ModuleRepository coreRepo, String customInjector) {
+        requireNonNull(coreRepo, "coreRepo");
+        synchronized (lock) {
+            verifyOpen();
             if (configured) {
                 if (!(Objects.equals(coreRepo, cfgRepo) && Objects.equals(customInjector, cfgInjector))) {
                     throw new IllegalStateException("configuration has been performed, and cannot be modified");
@@ -326,6 +599,7 @@ public class EmbeddingSupport {
             } else {
                 cfgRepo     = coreRepo;
                 cfgInjector = customInjector;
+                compileLock = CompileLocks.of(coreRepo);
                 configured  = true;
             }
         }
@@ -392,8 +666,6 @@ public class EmbeddingSupport {
      * @param errs    the ErrorListener to log any compiler messages to
      *
      * @return the resulting ModuleStructure, or null if a compiler error occurred
-     *
-     * @see ModuleCompiler#compile(String, ModuleRepository, ErrorListener)
      */
     public ModuleStructure compile(String source, ModuleRepository input, @NotNull ErrorListener errs) {
         return compile(new Source(source), input, errs);
@@ -957,22 +1229,49 @@ public class EmbeddingSupport {
     private CompilerAttempt runCompiler(Function<ErrorListener, ParsedSources> parse,
                                        ModuleRepository input, ErrorListener errs,
                                        CursorBinding.Collector cursors, CompilationGoal goal) {
-        verifyConfigured();
         requireNonNull(errs, "errs");
-        var compiler = new EmbeddingCompiler(parse, input, cfgRepo, errs, cursors, goal);
+        var compiling = lockCompiles();
         try {
-            return new CompilerAttempt(compiler, !errs.isAbortDesired() && compiler.process() == 0
-                    && !errs.hasSeriousErrors() && !errs.isAbortDesired());
-        } catch (LauncherException e) {
-            // Expected aborts already have diagnostics or a cancellation request.
-            if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
+            var compiler = new EmbeddingCompiler(parse, input, cfgRepo, errs, cursors, goal);
+            try {
+                return new CompilerAttempt(compiler, !errs.isAbortDesired() && compiler.process() == 0
+                        && !errs.hasSeriousErrors() && !errs.isAbortDesired());
+            } catch (LauncherException e) {
+                // Expected aborts already have diagnostics or a cancellation request.
+                if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
+                    errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
+                }
+            } catch (RuntimeException | AssertionError e) {
+                // An earlier source error must not hide an unexpected compiler failure.
                 errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
             }
-        } catch (RuntimeException | AssertionError e) {
-            // An earlier source error must not hide an unexpected compiler failure.
-            errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
+            return new CompilerAttempt(compiler, false);
+        } finally {
+            compiling.unlock();
+        }
+    }
+
+    /**
+     * Take the compile lock of this instance's core repository, which every instance over that
+     * repository object shares, and so wait for the compilation in progress, if there is one. The
+     * default instance is configured first, if it is not yet.
+     *
+     * @return the lock, held, for the caller to unlock
+     *
+     * @throws IllegalStateException if this instance is not configured, or is closed, also by a
+     *                               close that came while this waited
+     */
+    private ReentrantLock lockCompiles() {
+        verifyConfigured();
+        var compiling = compileLock;
+        compiling.lock();
+        try {
+            verifyOpen();
+        } catch (IllegalStateException e) {
+            compiling.unlock();
+            throw e;
         }
-        return new CompilerAttempt(compiler, false);
+        return compiling;
     }
 
     /**
@@ -985,8 +1284,6 @@ public class EmbeddingSupport {
      * @param errs    the ErrorListener to log any compiler messages to
      *
      * @return true if the compilation succeeded and the result was placed into the output
-     *
-     * @see ModuleCompiler#compile(File, ModuleRepository, ModuleRepository, ErrorListener)
      */
     public boolean compile(File file, ModuleRepository input, ModuleRepository output, @NotNull ErrorListener errs) {
         verifyConfigured();
@@ -998,7 +1295,97 @@ public class EmbeddingSupport {
             errs.error(ERR_INTERNAL, NOWHERE, e, "Unable to locate module " + file);
             return false;
         }
-        return ModuleCompiler.storeCompiled(module, output, errs);
+        return storeCompiled(module, output, errs);
+    }
+
+    /**
+     * Finish a file compilation by placing its module into the optional output repository.
+     *
+     * @param module  the compiled module, or null if the compilation failed or was abandoned
+     * @param output  (optional) the module repository to write the compiled module to
+     * @param errs    the ErrorListener that received the compilation's messages
+     *
+     * @return true if there is a module and it was stored, or no output was requested
+     */
+    private static boolean storeCompiled(ModuleStructure module, ModuleRepository output, ErrorListener errs) {
+        if (module == null) {
+            assert errs.hasSeriousErrors() || errs.isAbortDesired();
+            return false;
+        }
+
+        if (output != null) {
+            try {
+                output.storeModule(module);
+            } catch (IOException e) {
+                errs.error(ERR_INTERNAL, at(module), e, "Unable to store module " + module.getName());
+                return false;
+            }
+        }
+        return true;
+    }
+
+    /**
+     * Compile a set of source modules, as the command-line compiler compiles the modules it is
+     * given, against the configured core repository, and compile every one of them.
+     *
+     * @param set  the modules, each with the listener for its diagnostics, and the options
+     *
+     * @return each module's outcome, and the modules that compiled
+     *
+     * @see #compileModuleSet(ModuleSet, ModuleSet.Planner)
+     */
+    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set) {
+        return compileModuleSet(set, ModuleSet.Planner.COMPILE_ALL);
+    }
+
+    /**
+     * Compile a set of source modules, as the command-line compiler compiles the modules it is
+     * given, against the configured core repository.
+     *
+     * <p>Every module's sources are loaded first, which names the modules each one imports, and
+     * dropped again, as {@link ModuleSet.SourceModule} says. The modules then compile group by group,
+     * each group from its sources loaded again as its turn comes: each group is the modules that import each other, or a
+     * single module, and compiles after the groups it imports, in an attempt of its own, against
+     * what they compiled to. A module of the set comes before a module of the same name in the
+     * input or core repository. As on the command line, a group stops at the end of the first
+     * compiler stage after which one of its modules has an error. Unlike the command line, which
+     * writes nothing when any module fails, the other groups go on: those that import a failed
+     * module are skipped, and the others compile. Each module that compiles is stamped as the
+     * options say and read back from the bytes it compiled to, which is the module that later
+     * groups link against, kept only while a later group imports it; the outcome holds the bytes,
+     * as its file.
+     *
+     * <p>A module's diagnostics go to its own listener; a module that does not compile has heard
+     * why, including one that is skipped for a module it needs, except one that the host's plan
+     * skips, of which the host knows why, and one that is cancelled. The listener's
+     * {@link ErrorListener#isAbortDesired()} cancels its module, and its group with it, before or
+     * while the group compiles: the module ends {@link ModuleSetBuild.Status#CANCELLED} and hears
+     * nothing more, and the modules that need it hear that it was cancelled. So a host cancels the
+     * call by making every module's listener ask to stop; it is not asked to plan a group whose
+     * listeners all do. The call runs as one of the compilations that the instances over the core
+     * repository object run one at a time.
+     *
+     * <p>The planner hears as {@link ModuleSet.Planner} says: a module is planned only after the
+     * planner has been told of every module of the set that it needs, the planner's methods never
+     * run at the same time, and the thread they run on is not specified; today it is the caller's.
+     *
+     * @param set      the modules, each with the listener for its diagnostics, and the options
+     * @param planner  what the host decides of each module before it compiles, and hears of it
+     *                 after
+     *
+     * @return each module's outcome, in build order, and the modules that compiled
+     *
+     * @throws IllegalStateException if this instance is closed or not configured
+     */
+    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set, @NotNull ModuleSet.Planner planner) {
+        requireNonNull(set, "set");
+        requireNonNull(planner, "planner");
+        var compiling = lockCompiles();
+        try {
+            return new ModuleSetCompiler(cfgRepo, set, planner).compile();
+        } finally {
+            compiling.unlock();
+        }
     }
 
     /**
@@ -1415,19 +1802,34 @@ public class EmbeddingSupport {
             throw new UnsupportedOperationException("Custom injectors are not implemented yet");
         }
 
-        try {
-            var connector = ensureConnector();
-            return useJit()
-                    ? JitControl.create(connector, module, repository, console, rootDir, errs)
-                    : InterpreterControl.create(connector, module, repository, entry, console,
-                            consoleIn, rootDir, debugger, errs);
-        } catch (RuntimeException | AssertionError e) {
-            // an AssertionError is an Error, so the RuntimeException guard alone let a tripped
-            // assertion in the structure code past this report and out to the host. Errors are
-            // not caught wholesale: a VirtualMachineError says the JVM is in trouble, not that
-            // this module failed to start, and handling one is not something to rely on
-            errs.error(ERR_CREATE_APP_CONTAINER, at(module), e, "Unable to start " + moduleName);
-            return null;
+        // the lock is held from the connector to the run, so that a close on another thread comes
+        // before the run, which then is refused, or after it, which it then closes
+        synchronized (lock) {
+            verifyOpen();
+            Control control;
+            try {
+                var connector = ensureConnector();
+                control = useJit()
+                        ? JitControl.create(connector, module, repository, console, rootDir, errs)
+                        : InterpreterControl.create(connector, module, repository, entry, console,
+                                consoleIn, rootDir, debugger, errs);
+            } catch (RuntimeException | AssertionError e) {
+                // an AssertionError is an Error, so the RuntimeException guard alone let a tripped
+                // assertion in the structure code past this report and out to the host. Errors are
+                // not caught wholesale: a VirtualMachineError says the JVM is in trouble, not that
+                // this module failed to start, and handling one is not something to rely on
+                errs.error(ERR_CREATE_APP_CONTAINER, at(module), e, "Unable to start " + moduleName);
+                return null;
+            }
+            if (control instanceof InterpreterControl run) {
+                runs.add(run);
+                run.released().thenRun(() -> {
+                    synchronized (lock) {
+                        runs.remove(run);
+                    }
+                });
+            }
+            return control;
         }
     }
 
@@ -1537,4 +1939,44 @@ public class EmbeddingSupport {
      * The source does not contain a module declaration.
      */
     public static final String ERR_MODULE_SOURCE        = "EMB-8";
+    /**
+     * "%1" - name of the module of a module set that was not compiled
+     * "%2" - the modules of the set that it needs and that did not compile
+     * "%3" - where their failure began, if not with them: " because %modules% did not", or empty
+     */
+    public static final String ERR_DEPENDENCY_FAILED    = "EMB-9";
+    /**
+     * "%1" - a module name that more than one module of a module set has
+     */
+    public static final String ERR_DUPLICATE_MODULE     = "EMB-10";
+    /**
+     * "%1" - name of a module of a module set whose group stopped at a warning, as warnings are
+     *        errors
+     */
+    public static final String ERR_WARNINGS_AS_ERRORS   = "EMB-11";
+    /**
+     * "%1" - name of the module of a module set for which no source file was found
+     * "%2" - the file specification that the module was given by
+     */
+    public static final String ERR_SOURCE_MISSING       = "EMB-12";
+    /**
+     * "%1" - name of the module of a module set that was not compiled
+     * "%2" - the modules of the set that it needs and whose compilation was cancelled
+     */
+    public static final String ERR_DEPENDENCY_CANCELLED = "EMB-13";
+    /**
+     * "%1" - name of the module of a module set that the host's plan reuses
+     * "%2" - the name of the module that the plan gave to reuse
+     */
+    public static final String ERR_REUSED_NAME          = "EMB-14";
+    /**
+     * "%1" - name of the module of a module set whose sources changed during the call
+     * "%2" - how they changed: what the module imports, or its name, now and when the set was ordered
+     */
+    public static final String ERR_SOURCES_CHANGED      = "EMB-15";
+    /**
+     * "%1" - name of the module of a module set that imports a module it may not see
+     * "%2" - the module it imports, which the set or the input repository holds
+     */
+    public static final String ERR_NOT_VISIBLE          = "EMB-16";
 }
diff --git a/javatools/src/main/java/org/xvm/api/InterpreterControl.java b/javatools/src/main/java/org/xvm/api/InterpreterControl.java
index 3bd32d5b7a..d3edf9e52c 100644
--- a/javatools/src/main/java/org/xvm/api/InterpreterControl.java
+++ b/javatools/src/main/java/org/xvm/api/InterpreterControl.java
@@ -289,6 +289,13 @@ class InterpreterControl
         }
     }
 
+    /**
+     * @return a future that completes once the first {@link #close()} is done
+     */
+    CompletableFuture<Void> released() {
+        return released;
+    }
+
     /**
      * @return the runner's status of the task: "running", "stopped" or "terminated" once the
      *         task has ended and is no longer registered
diff --git a/javatools/src/main/java/org/xvm/api/ModuleCompiler.java b/javatools/src/main/java/org/xvm/api/ModuleCompiler.java
deleted file mode 100644
index 1ecd562432..0000000000
--- a/javatools/src/main/java/org/xvm/api/ModuleCompiler.java
+++ /dev/null
@@ -1,264 +0,0 @@
-package org.xvm.api;
-
-import java.io.File;
-import java.io.IOException;
-
-import java.util.List;
-import java.util.Objects;
-
-import org.jetbrains.annotations.NotNull;
-
-import org.xvm.asm.ErrorList;
-import org.xvm.asm.ErrorListener;
-import org.xvm.asm.FileStructure;
-import org.xvm.asm.LinkedRepository;
-import org.xvm.asm.ModuleRepository;
-import org.xvm.asm.ModuleStructure;
-
-import org.xvm.compiler.BuildRepository;
-import org.xvm.compiler.Compiler;
-import org.xvm.compiler.CompilerException;
-import org.xvm.compiler.Parser;
-import org.xvm.compiler.Source;
-
-import org.xvm.compiler.Token.Id;
-
-import org.xvm.compiler.ast.Statement;
-import org.xvm.compiler.ast.StatementBlock;
-import org.xvm.compiler.ast.TypeCompositionStatement;
-
-import org.xvm.tool.Console;
-import org.xvm.tool.Launcher.LauncherException;
-import org.xvm.tool.LauncherOptions.CompilerOptions;
-
-import static org.xvm.api.EmbeddingSupport.ERR_INTERNAL;
-
-import static org.xvm.asm.ErrorListener.NOWHERE;
-import static org.xvm.asm.ErrorListener.at;
-
-import static org.xvm.util.Handy.readFileChars;
-import static org.xvm.util.Severity.ERROR;
-
-/**
- * Compiles Ecstasy modules from source against a repository of core libraries.
- *
- * <p>Unlike {@link EmbeddingSupport}, a ModuleCompiler is an ordinary object that needs no
- * configuration: compiling does not start the runtime, so it does not depend on the runtime's
- * JVM-wide state (see {@link EmbeddingSupport}), and any number of ModuleCompiler instances, each
- * with its own core repository, can exist in one JVM. Each call to compile has its own attempt.
- * Hosts must serialize calls that share repositories; separate instances do not isolate mutable
- * compiler state held by a repository.
- *
- * <p>The compile methods report the same errors as the command-line compiler: every error found in
- * a compiler stage, with the compilation stopping at the end of the first stage that found any.
- */
-public class ModuleCompiler {
-    private static final Console SILENT_CONSOLE = new Console() {
-        @Override
-        public String out(Object value) {
-            return String.valueOf(value);
-        }
-
-        @Override
-        public String err(Object value) {
-            return String.valueOf(value);
-        }
-    };
-
-    private final ModuleRepository coreRepo;
-
-    /**
-     * Construct a ModuleCompiler.
-     *
-     * @param coreRepo  the ModuleRepository to load the core libraries from
-     */
-    public ModuleCompiler(ModuleRepository coreRepo) {
-        this.coreRepo = Objects.requireNonNull(coreRepo, "coreRepo");
-    }
-
-    /**
-     * Compile a module that is in a String.
-     *
-     * @param source  the source code for an entire module to compile
-     * @param input   (optional) the module repository to read any required modules from
-     * @param errs    the ErrorListener to log any compiler messages to
-     *
-     * @return the resulting ModuleStructure, or null if a compiler error occurred
-     */
-    public ModuleStructure compile(String source, ModuleRepository input, @NotNull ErrorListener errs) {
-        Objects.requireNonNull(errs, "errs");
-        try {
-            EmbeddingCompiler compiler = new EmbeddingCompiler(source, input, coreRepo, errs);
-            return compiler.process() == 0
-                    ? compiler.getModule()
-                    : null;
-        } catch (LauncherException e) {
-            // the compiler stops at the end of a stage that logged errors; those errors are already
-            // in "errs", so this is an ordinary failed compile, as it is for the command-line
-            // compiler. A tool-level failure is logged only to the silent console, so report it
-            if (!errs.hasSeriousErrors()) {
-                errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
-            }
-            return null;
-        } catch (RuntimeException | AssertionError e) {
-            // as in EmbeddingSupport.run(): the compiler runs over caller-supplied source, so a
-            // failure in it is reported here rather than thrown at the caller, who was promised a
-            // null instead
-            errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
-            return null;
-        }
-    }
-
-    /**
-     * Compile a module that is in a file.
-     *
-     * @param file    the module source file
-     * @param input   (optional) the module repository to read any required modules from
-     * @param output  (optional) the module repository to write any compiled modules to
-     * @param errs    the ErrorListener to log any compiler messages to
-     *
-     * @return true if the compilation succeeded and the result was placed into the output
-     */
-    public boolean compile(File file, ModuleRepository input, ModuleRepository output,
-                           @NotNull ErrorListener errs) {
-        Objects.requireNonNull(errs, "errs");
-        ModuleStructure module;
-        try {
-            module = compile(new String(readFileChars(file)), input, errs);
-        } catch (IOException e) {
-            errs.error(ERR_INTERNAL, NOWHERE, e, "Unable to read module " + file);
-            return false;
-        }
-        return storeCompiled(module, output, errs);
-    }
-
-    /**
-     * Finish a file compilation by placing its module into the optional output repository.
-     *
-     * @param module  the compiled module, or null if the compilation failed or was abandoned
-     * @param output  (optional) the module repository to write the compiled module to
-     * @param errs    the ErrorListener that received the compilation's messages
-     *
-     * @return true if there is a module and it was stored, or no output was requested
-     */
-    static boolean storeCompiled(ModuleStructure module, ModuleRepository output, ErrorListener errs) {
-        if (module == null) {
-            assert errs.hasSeriousErrors() || errs.isAbortDesired();
-            return false;
-        }
-
-        if (output != null) {
-            try {
-                output.storeModule(module);
-            } catch (IOException e) {
-                errs.error(ERR_INTERNAL, at(module), e, "Unable to store module " + module.getName());
-                return false;
-            }
-        }
-        return true;
-    }
-
-    /**
-     * Adapter that supplies the source and repositories to the standard compiler pipeline and
-     * captures its single compiled module instead of writing it to disk.
-     */
-    private static class EmbeddingCompiler
-            extends org.xvm.tool.Compiler {
-        private final String           source;
-        private final ModuleRepository inRepo;
-        private final ModuleRepository coreRepo;
-        private       ModuleStructure  module;
-
-        private EmbeddingCompiler(String source, ModuleRepository input, ModuleRepository core,
-                                  ErrorListener errs) {
-            super(CompilerOptions.builder().build(), SILENT_CONSOLE, errs);
-
-            this.source   = source;
-            this.inRepo   = input;
-            this.coreRepo = core;
-        }
-
-        @Override
-        protected int process() {
-            ModuleRepository repoLib = ensureLibraryRepo();
-            checkErrors("repository setup");
-
-            prelinkSystemLibraries(repoLib);
-            checkErrors("system library linking");
-
-            // as each module does in the command-line compiler (ModuleInfo.Node), the module logs
-            // its errors to a list of its own, which is passed on to this tool at the end of each
-            // stage; this tool stops at the first error logged to it, so a stage logging to it
-            // directly would stop at its first error instead of reporting all of them
-            ErrorList errsModule = new ErrorList(ErrorListener.DEFAULT_MAX_ERRORS);
-
-            StatementBlock block;
-            try {
-                block = new Parser(new Source(source), errsModule).parseSource();
-            } catch (CompilerException e) {
-                block = null;
-            }
-            if (flushAndCheckErrors(errsModule, "source parsing") != 0 || block == null) {
-                return 1;
-            }
-
-            Statement stmt = block.getStatements().getLast();
-            if (!(stmt instanceof TypeCompositionStatement stmtModule) ||
-                    stmtModule.getCategory().getId() != Id.MODULE) {
-                log(ERROR, "In-memory source does not contain a module");
-                return checkErrors("source parsing");
-            }
-
-            Compiler      compiler = new Compiler(stmtModule, errsModule);
-            FileStructure struct   = compiler.generateInitialFileStructure();
-            if (flushAndCheckErrors(errsModule, "module creation") != 0 || struct == null) {
-                return 1;
-            }
-
-            try {
-                repoLib.storeModule(struct.getModule());
-            } catch (IOException e) {
-                log(ERROR, e, "I/O exception storing module: {}", struct.getModule().getName());
-                return 1;
-            }
-
-            int result = compile(List.of(compiler), repoLib);
-            if (result == 0) {
-                this.module = struct.getModule();
-            }
-            return result;
-        }
-
-        /**
-         * Pass the errors the module has logged on to this tool, and check them.
-         *
-         * @param errsModule  the module's error list
-         * @param context     the compiler stage being checked
-         *
-         * @return 0 if no serious errors, 1 if serious errors exist but do not require an abort
-         */
-        private int flushAndCheckErrors(ErrorList errsModule, String context) {
-            errsModule.logTo(this);
-            errsModule.clear();
-            return checkErrors(context);
-        }
-
-        /**
-         * The build repository comes first: it receives the module being compiled and, as the
-         * launcher's does, a copy of each module read from the others. The caller's modules are
-         * searched before the core libraries; the input repository may be absent, or be the core
-         * repository itself.
-         */
-        @Override
-        protected ModuleRepository configureLibraryRepo(List<File> ignore) {
-            return new LinkedRepository(true, new BuildRepository(), inRepo, coreRepo);
-        }
-
-        /**
-         * @return the result of the compilation
-         */
-        private ModuleStructure getModule() {
-            return module;
-        }
-    }
-}
diff --git a/javatools/src/main/java/org/xvm/api/ModuleSet.java b/javatools/src/main/java/org/xvm/api/ModuleSet.java
new file mode 100644
index 0000000000..5cf380ac7c
--- /dev/null
+++ b/javatools/src/main/java/org/xvm/api/ModuleSet.java
@@ -0,0 +1,438 @@
+package org.xvm.api;
+
+import static java.util.Objects.requireNonNull;
+
+import java.io.File;
+
+import java.time.Instant;
+
+import java.util.Collections;
+import java.util.IdentityHashMap;
+import java.util.List;
+import java.util.Map;
+import java.util.Optional;
+import java.util.Set;
+import java.util.TreeMap;
+
+import java.util.function.Supplier;
+
+import org.jetbrains.annotations.NotNull;
+import org.jetbrains.annotations.Nullable;
+
+import org.xvm.api.EmbeddingSupport.Compilation;
+
+import org.xvm.asm.ErrorListener;
+import org.xvm.asm.ModuleRepository;
+import org.xvm.asm.Version;
+
+import org.xvm.tool.ModuleInfo;
+
+/**
+ * Source modules to compile in one call of {@link EmbeddingSupport#compileModuleSet}, with what the
+ * command-line compiler's options say for all of them.
+ *
+ * <p>The call orders the modules by their imports: each one compiles after the modules of the set
+ * that it imports, against what they compiled to, and modules that import each other, such as
+ * {@code ecstasy.xtclang.org} and {@code mack.xtclang.org}, compile together, as one group. Where
+ * the imports leave the order free, it is the order given. A module that the set does not hold
+ * comes from the input repository, and then from the core repository of the EmbeddingSupport.
+ *
+ * @param modules  the source modules, each with the listener for its own diagnostics; a source
+ *                 module may not be in the set twice
+ * @param input    the repository of compiled modules that the sources may import, searched after
+ *                 the set's own modules and before the core repository; null for none
+ * @param options  the options for all the modules
+ */
+public record ModuleSet(List<SourceModule> modules, @Nullable ModuleRepository input, Options options) {
+    public ModuleSet {
+        modules = List.copyOf(modules);
+        requireNonNull(options, "options");
+        // no module's sources are asked for before the call
+        var seen = Collections.newSetFromMap(new IdentityHashMap<>());
+        for (var module : modules) {
+            if (!seen.add(module)) {
+                throw new IllegalArgumentException("The set holds a source module twice: " + module);
+            }
+        }
+    }
+
+    /**
+     * A set of modules with no input repository and the default options.
+     *
+     * @param modules  the source modules, each with the listener for its own diagnostics
+     */
+    public ModuleSet(List<SourceModule> modules) {
+        this(modules, null, Options.DEFAULT);
+    }
+
+    /**
+     * One module of a set: where its sources come from, and the listener that hears its
+     * diagnostics and decides, through {@link ErrorListener#isAbortDesired()}, when its
+     * compilation stops.
+     *
+     * <p>A {@link ModuleInfo} supplies the sources, as for
+     * {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}: the
+     * module's file, its directory of member files, and its resource directories. The source
+     * module holds a supplier of it, not the ModuleInfo, which keeps the source trees that it
+     * loads, so a source module holds nothing of a compile, nor does an outcome, which holds the
+     * source module.
+     *
+     * <p>The call asks the supplier only while it runs, never before, at most twice: once as it
+     * orders the modules, when it loads the module to learn its name and its imports and then drops
+     * it, and once more when the module's group comes to compile, when it loads the module again,
+     * and drops it once the host has heard the group's outcomes. A module that does not load the
+     * first time, or that its group's turn skips, reuses or cancels, is not asked again. So only
+     * the compiling group's source trees are held at a time. Each answer must be a fresh ModuleInfo
+     * of the same sources, which no other source module answers and whose sources have not been
+     * loaded; the call refuses any other with IllegalArgumentException. A module whose sources,
+     * loaded at its turn, have another name or other imports than they had when the set was
+     * ordered, as when they changed during the call, fails, and hears how, rather than compile out
+     * of its order. A supplier that throws, or answers null, ends the call with that exception, or
+     * a NullPointerException, as a {@link Planner} method that throws does.
+     *
+     * <p>A source module says which modules it may see, as a Gradle project's dependencies say
+     * which modules its module path holds: the modules of the set and those of the input repository
+     * that its {@link Visibility} names, besides the core repository's and the system modules,
+     * which every module sees. A module that imports a module of the set or of the input repository
+     * that it may not see fails with {@link EmbeddingSupport#ERR_NOT_VISIBLE}, which names both and
+     * says that a dependency on the imported one is missing, also when that module failed; it is
+     * not skipped for it. A module that imports a module that is nowhere hears the compiler's
+     * "Cannot find a module". Its group links only the modules that its modules may see.
+     *
+     * @param sources  supplies the module's sources, when the call asks for them
+     * @param errs     the listener for this module's diagnostics
+     * @param visible  the modules of the set and of the input repository that it may see
+     */
+    public record SourceModule(Supplier<ModuleInfo> sources, ErrorListener errs, Visibility visible) {
+        public SourceModule {
+            requireNonNull(sources, "sources");
+            requireNonNull(errs, "errs");
+            requireNonNull(visible, "visible");
+        }
+
+        /**
+         * A source module that may see every module of the set and of the input repository, as on
+         * the command line: {@link Visibility#ALL}.
+         *
+         * @param sources  supplies the module's sources, when the call asks for them
+         * @param errs     the listener for this module's diagnostics
+         */
+        public SourceModule(Supplier<ModuleInfo> sources, ErrorListener errs) {
+            this(sources, errs, Visibility.ALL);
+        }
+
+        /**
+         * A module from its source file on disk, as the command line names it, with the resource
+         * directories that the command line's {@code -r} gives, which are searched before the
+         * module's own resource directory.
+         *
+         * @param source     the module's source file, or the directory that holds it
+         * @param resources  the resource directories, in search order; each must exist
+         * @param errs       the listener for this module's diagnostics
+         *
+         * @return the source module, whose supplier makes a new ModuleInfo of these each time it is
+         *         asked; one whose source does not name a module directory ends the call with
+         *         IllegalArgumentException
+         */
+        public static SourceModule of(File source, List<File> resources, @NotNull ErrorListener errs) {
+            requireNonNull(source, "source");
+            var directories = List.copyOf(resources);
+            return new SourceModule(() -> new ModuleInfo(source, false, directories, null), errs);
+        }
+    }
+
+    /**
+     * Which modules of the set and of the input repository a source module may see. Every source
+     * module sees the core repository's modules and the system modules, whatever its visibility
+     * says.
+     */
+    public sealed interface Visibility {
+        /**
+         * Every module of the set and of the input repository, as on the command line.
+         */
+        Visibility ALL = new All();
+
+        /**
+         * No module of the set or of the input repository: only the core repository's and the
+         * system modules.
+         */
+        Visibility NONE = new None();
+
+        /**
+         * @param names  the names of the modules of the set and of the input repository to see
+         *
+         * @return the visibility of those modules alone; {@link #NONE} for no names, which says
+         *         the same
+         */
+        static Visibility only(Set<String> names) {
+            return names.isEmpty() ? NONE : new Only(names);
+        }
+
+        /**
+         * @param name  the name of a module of the set or of the input repository
+         *
+         * @return true if a source module of this visibility may see it
+         */
+        boolean sees(String name);
+
+        /**
+         * Every module of the set and of the input repository.
+         */
+        record All() implements Visibility {
+            @Override
+            public boolean sees(String name) {
+                return true;
+            }
+        }
+
+        /**
+         * No module of the set or of the input repository.
+         */
+        record None() implements Visibility {
+            @Override
+            public boolean sees(String name) {
+                return false;
+            }
+        }
+
+        /**
+         * The modules of the set and of the input repository of the given names.
+         *
+         * @param names  their names, at least one, as {@link #NONE} stands for none
+         */
+        record Only(Set<String> names) implements Visibility {
+            public Only {
+                names = Set.copyOf(names);
+                if (names.isEmpty()) {
+                    throw new IllegalArgumentException("No names: that is Visibility.NONE");
+                }
+            }
+
+            @Override
+            public boolean sees(String name) {
+                return names.contains(name);
+            }
+        }
+    }
+
+    /**
+     * What the command-line compiler's options say for every module of a set.
+     *
+     * @param version    the version to stamp on each compiled module, as {@code --set-version}
+     * @param timestamp  the time to stamp on each compiled module, as {@code --timestamp}
+     * @param warnings   what warnings do, as {@code --nowarn} and {@code --strict} say
+     */
+    public record Options(Optional<Version> version, Optional<Instant> timestamp, Warnings warnings) {
+        /**
+         * The command line's defaults: no stamps, warnings reported.
+         */
+        public static final Options DEFAULT = new Options(Optional.empty(), Optional.empty(), Warnings.REPORT);
+
+        public Options {
+            requireNonNull(version, "version");
+            requireNonNull(timestamp, "timestamp");
+            requireNonNull(warnings, "warnings");
+        }
+
+        /**
+         * @param version  the version to stamp on each compiled module
+         *
+         * @return these options, with that version
+         */
+        public Options withVersion(Version version) {
+            return new Options(Optional.of(version), timestamp, warnings);
+        }
+
+        /**
+         * @param timestamp  the time to stamp on each compiled module
+         *
+         * @return these options, with that time
+         */
+        public Options withTimestamp(Instant timestamp) {
+            return new Options(version, Optional.of(timestamp), warnings);
+        }
+
+        /**
+         * @param warnings  what warnings do
+         *
+         * @return these options, with that
+         */
+        public Options withWarnings(Warnings warnings) {
+            return new Options(version, timestamp, warnings);
+        }
+    }
+
+    /**
+     * What a warning does.
+     */
+    public enum Warnings {
+        /**
+         * Not delivered to the module's listener, as {@code --nowarn} keeps the command line from
+         * printing it.
+         */
+        SUPPRESS,
+        /**
+         * Delivered, and the module compiles; the default.
+         */
+        REPORT,
+        /**
+         * Delivered, and the module's group does not compile, as {@code --strict} says.
+         */
+        AS_ERRORS
+    }
+
+    /**
+     * What the host wants done with a module whose turn has come.
+     *
+     * <p>A module to reuse is given as the bytes of its file, never as a module object: the copies
+     * that a compile makes of a module that it links against share a few objects with it that are
+     * not safe for concurrent use, as those of the core repository's modules do, so a module
+     * object of the host's would be shared by the call and by whatever else uses it at the same
+     * time. The call reads a module of its own from the bytes, each time.
+     */
+    public sealed interface Plan {
+        /**
+         * Compile the module.
+         */
+        Plan COMPILE = new Compile();
+
+        /**
+         * Do not compile the module: it ends {@link ModuleSetBuild.Status#SKIPPED}, and so does every
+         * module that imports it. The host says why, if it wants it said.
+         */
+        Plan SKIP = new Skip();
+
+        /**
+         * Use a module that the host compiled earlier from the same inputs, given by the bytes of its
+         * file, instead of compiling it. The call reads a module of its own from them each time,
+         * which the modules that import it compile against, so no module of the host's is linked
+         * against or stamped. It must have the module's name, or the module fails. With a version in
+         * the options, the call stamps its module with it, as the command line stamps a module that
+         * is up to date, and writes it and reads it back, as a compiled module. The outcome's file
+         * holds the bytes of the module that the later groups link against: these bytes, or the
+         * stamped ones.
+         *
+         * @param bytes  the bytes of the module's file, which the call copies
+         *
+         * @return the plan
+         */
+        static Plan reuse(byte[] bytes) {
+            return new Reuse(bytes);
+        }
+
+        /**
+         * Compile the module.
+         */
+        record Compile() implements Plan {}
+
+        /**
+         * Do not compile the module.
+         */
+        record Skip() implements Plan {}
+
+        /**
+         * Use an earlier module, read from the bytes of its file, instead of compiling this one.
+         *
+         * @param bytes  the bytes of the module's file
+         */
+        record Reuse(byte[] bytes) implements Plan {
+            public Reuse {
+                bytes = requireNonNull(bytes, "bytes").clone();
+            }
+
+            @Override
+            public byte[] bytes() {
+                return bytes.clone();
+            }
+        }
+    }
+
+    /**
+     * What the host is told of a module whose turn has come, to plan what to do with it.
+     *
+     * @param sourceModule  the module
+     * @param name          its name, as its source declares it
+     * @param imports       the modules of the set that it needs and whose groups came before its
+     *                      own, by name, in name order, each with its outcome: those it imports,
+     *                      and the system modules of the set, which every module links. So a host
+     *                      can tell, before it reuses the module, whether one of them compiled
+     *                      again
+     */
+    public record Turn(SourceModule sourceModule, String name, Map<String, ModuleSetBuild.Outcome> imports) {
+        public Turn {
+            requireNonNull(sourceModule, "sourceModule");
+            requireNonNull(name, "name");
+            imports = Collections.unmodifiableSortedMap(new TreeMap<>(imports));
+        }
+    }
+
+    /**
+     * What the host is told of a module once its group is done.
+     *
+     * @param outcome      the module's outcome
+     * @param compilation  everything the attempts to load and compile it produced, as
+     *                     {@link EmbeddingSupport#compileModule(ModuleInfo, ModuleRepository, ErrorListener)}
+     *                     answers it, or null when it was reused, skipped, or cancelled before its
+     *                     group compiled. A module that failed before its group compiled, as one
+     *                     that did not load or that imports a module it may not see, has what its
+     *                     loading produced, which may be nothing
+     * @param errs         the listener that the module's compile logged to, which a host's later
+     *                     phase of the same compilation, such as an analysis of its structures,
+     *                     logs to as well: it delivers to the source module's listener what the
+     *                     warnings option lets through, and answers for what the compile delivered
+     *                     too. What the source module's listener throws as the host logs to it
+     *                     after the call has told it of the module is the host's: it propagates
+     */
+    public record Done(ModuleSetBuild.Outcome outcome, @Nullable Compilation compilation, ErrorListener errs) {
+        public Done {
+            requireNonNull(outcome, "outcome");
+            requireNonNull(errs, "errs");
+        }
+    }
+
+    /**
+     * What a host decides of each module of a set before it compiles, and hears of it after.
+     *
+     * <p>Of the order, the call promises this much: {@link #plan} is asked of a module only after
+     * {@link #finished} has been told of every module of the set that it needs, and no two calls
+     * of these methods run at the same time. The thread they run on is not specified; today it is
+     * the caller's. Modules are taken group by group: a group compiles when one of its modules is
+     * to be compiled, and is skipped when one is to be skipped; it is reused only when all of them
+     * are. An exception that a method throws ends the call and propagates to its caller.
+     */
+    public interface Planner {
+        /**
+         * Compile every module, and keep nothing of the outcomes but what the call returns.
+         */
+        Planner COMPILE_ALL = new Planner() {
+            @Override
+            public Plan plan(Turn turn) {
+                return Plan.COMPILE;
+            }
+
+            @Override
+            public void finished(Done done) {}
+        };
+
+        /**
+         * Decide what to do with a module whose turn has come. It is asked only of a module whose
+         * sources loaded and whose dependencies in the set compiled or were reused.
+         *
+         * @param turn  the module, its name, and the outcomes of the modules of the set it needs
+         *
+         * @return what to do with it; never null
+         */
+        Plan plan(Turn turn);
+
+        /**
+         * Hear a module's outcome, as soon as its group is done. Once this returns, the call holds
+         * nothing of the module's sources or of its compilation, the ModuleInfo it was given
+         * included: only its file, in its outcome, and the module it compiled to, read back, as
+         * long as a group after it imports it. What the host keeps, such as the compilation, with
+         * its source trees and the structures they link to, is the host's to keep.
+         *
+         * @param done  the module's outcome, its compilation, and the listener its compile used
+         */
+        void finished(Done done);
+    }
+}
diff --git a/javatools/src/main/java/org/xvm/api/ModuleSetBuild.java b/javatools/src/main/java/org/xvm/api/ModuleSetBuild.java
new file mode 100644
index 0000000000..5c267ff7d1
--- /dev/null
+++ b/javatools/src/main/java/org/xvm/api/ModuleSetBuild.java
@@ -0,0 +1,278 @@
+package org.xvm.api;
+
+import static java.util.Objects.requireNonNull;
+
+import java.io.ByteArrayInputStream;
+import java.io.File;
+import java.io.IOException;
+
+import java.nio.file.Files;
+import java.nio.file.Path;
+
+import java.util.ArrayList;
+import java.util.Arrays;
+import java.util.Collections;
+import java.util.List;
+import java.util.Optional;
+import java.util.Set;
+import java.util.TreeSet;
+
+import org.jetbrains.annotations.Nullable;
+
+import org.xvm.asm.FileStructure;
+import org.xvm.asm.ModuleStructure;
+
+/**
+ * What {@link EmbeddingSupport#compileModuleSet} made of a {@link ModuleSet}: the outcome of each of
+ * its modules, in build order, with the file of each module that compiled or was reused, which it
+ * can write as the command line does.
+ *
+ * <p>An outcome holds its module's file, the bytes that the command line would write, and no
+ * module: once the call has returned it holds no module of its own, and nothing that the host gets
+ * of it is shared with a compile. A host that wants a module reads one of its own from the file,
+ * with {@link ModuleFile#read()}, for each use; {@link #write} writes only the bytes.
+ */
+public final class ModuleSetBuild {
+    private final List<Outcome> outcomes;
+
+    /**
+     * @param outcomes  each module's outcome, in build order
+     */
+    ModuleSetBuild(List<Outcome> outcomes) {
+        this.outcomes = List.copyOf(outcomes);
+    }
+
+    /**
+     * The file that a module compiled to, or that the host gave to reuse, as the bytes that the
+     * command line would write: the module that the later groups of the call linked against,
+     * stamped as the options say. It holds bytes and no module, so it shares nothing with a
+     * compile, and each {@link #read()} reads a module of the caller's own.
+     *
+     * @param bytes  the bytes of the module's file, which the record copies
+     */
+    public record ModuleFile(byte[] bytes) {
+        public ModuleFile {
+            bytes = requireNonNull(bytes, "bytes").clone();
+        }
+
+        /**
+         * @return a copy of the bytes of the module's file
+         */
+        @Override
+        public byte[] bytes() {
+            return bytes.clone();
+        }
+
+        /**
+         * Write the bytes into a file, which is created or replaced.
+         *
+         * @param file  the file to write
+         *
+         * @throws IOException if the file cannot be written
+         */
+        public void writeTo(Path file) throws IOException {
+            Files.write(file, bytes);
+        }
+
+        /**
+         * Read a module from the bytes: a new one each time, which is the caller's own and shares
+         * nothing with the call or with another read.
+         *
+         * @return the module
+         *
+         * @throws IOException if the bytes cannot be read as a module's file
+         */
+        public ModuleStructure read() throws IOException {
+            return new FileStructure(new ByteArrayInputStream(bytes)).getModule();
+        }
+
+        @Override
+        public boolean equals(Object obj) {
+            return obj instanceof ModuleFile that && Arrays.equals(bytes, that.bytes);
+        }
+
+        @Override
+        public int hashCode() {
+            return Arrays.hashCode(bytes);
+        }
+
+        @Override
+        public String toString() {
+            return "ModuleFile[" + bytes.length + " bytes]";
+        }
+    }
+
+    /**
+     * How {@link #write} names the modules' files, as the command line does.
+     */
+    public enum Naming {
+        /**
+         * After the module's source file, such as {@code runnerClient.xtc} for
+         * {@code runner_client.xtclang.org}: the command line's default.
+         */
+        SOURCE_FILE,
+        /**
+         * After the module's qualified name, such as {@code runner_client.xtclang.org.xtc}, as
+         * {@code --qualify} does.
+         */
+        QUALIFIED
+    }
+
+    /**
+     * How a module of the set ended.
+     */
+    public enum Status {
+        /**
+         * It compiled, and its file is in its outcome.
+         */
+        COMPILED,
+        /**
+         * A module that the host compiled earlier took its place, read from the bytes of its file
+         * that the host gave ({@link ModuleSet.Plan#reuse}).
+         */
+        REUSED,
+        /**
+         * Its sources did not load or its group did not compile; its listener heard why.
+         */
+        FAILED,
+        /**
+         * It was not compiled: the host said so ({@link ModuleSet.Plan#SKIP}), or a module of the set
+         * that it imports or compiles with did not compile.
+         */
+        SKIPPED,
+        /**
+         * Its listener asked to stop ({@link org.xvm.asm.ErrorListener#isAbortDesired()}), before its
+         * group compiled or while it did; it heard nothing more of the call.
+         */
+        CANCELLED;
+
+        /**
+         * @return true if a module came out of it, whose file its outcome holds
+         */
+        public boolean hasModule() {
+            return this == COMPILED || this == REUSED;
+        }
+    }
+
+    /**
+     * The outcome of one module of the set.
+     *
+     * <p>A module that compiled or was reused has its file, the bytes that the command line would
+     * write for it, and not a module: a module that the call read back is shared, by the copies
+     * that a compile makes of a module it links against, with every compile that links against
+     * it, through objects that are not safe for concurrent use, and a run writes the module it is
+     * given, which renumbers its constants. So a host that compiles against the module, or runs
+     * it, reads a module of its own with {@link ModuleFile#read()}, for each use.
+     *
+     * @param sourceModule        the module as the set holds it
+     * @param name                the module's name, as it compiled or as its source declares it
+     *                            when it did not load; null if its source declares none
+     * @param source              the name of the module's source file, or of its file
+     *                            specification when it has none
+     * @param sourceFile          the name of the module's source file, after which
+     *                            {@link #fileName} names its file; null when it has none
+     * @param status              how it ended
+     * @param file                the module's file: the bytes it compiled to, stamped as the options
+     *                            say, or when reused, the bytes that the host gave, or with a
+     *                            version in the options, those stamped with it; null when it has
+     *                            none
+     * @param group               the modules that compiled together with it, itself included, in
+     *                            the set's order, each by its name, or by its source if it has none
+     * @param failedDependencies  the modules of the set whose failure kept it from compiling, in name
+     *                            order
+     */
+    public record Outcome(ModuleSet.SourceModule sourceModule, @Nullable String name, String source, @Nullable String sourceFile,
+                          Status status, @Nullable ModuleFile file, List<String> group,
+                          Set<String> failedDependencies) {
+        public Outcome {
+            requireNonNull(sourceModule, "sourceModule");
+            requireNonNull(source, "source");
+            requireNonNull(status, "status");
+            if (status.hasModule() != (file != null)) {
+                throw new IllegalArgumentException("A " + status + " outcome "
+                        + (file == null ? "needs" : "has no") + " file: " + source);
+            }
+            if (status.hasModule() && name == null) {
+                throw new IllegalArgumentException("A " + status + " outcome needs a name: " + source);
+            }
+            group              = List.copyOf(group);
+            failedDependencies = Collections.unmodifiableSortedSet(new TreeSet<>(failedDependencies));
+        }
+
+        /**
+         * The name of the module's file, as the command line names it: after its source file,
+         * such as {@code runnerClient.xtc} for {@code runner_client.xtclang.org}, or with
+         * {@link Naming#QUALIFIED}, after the module's qualified name; a module whose sources are
+         * not in a file takes the part of its name before the first dot, and one without a name
+         * its source's.
+         *
+         * @param naming  how to name it
+         *
+         * @return the file name
+         */
+        public String fileName(Naming naming) {
+            if (naming == Naming.QUALIFIED && name != null) {
+                return name + ".xtc";
+            }
+            if (sourceFile != null && sourceFile.endsWith(".x")) {
+                return sourceFile.substring(0, sourceFile.length() - 2) + ".xtc";
+            }
+            var base = name == null ? source : name;
+            int dot  = base.indexOf('.');
+            return (dot < 0 ? base : base.substring(0, dot)) + ".xtc";
+        }
+    }
+
+    /**
+     * @return each module's outcome, in build order: each after the modules it imports
+     */
+    public List<Outcome> outcomes() {
+        return outcomes;
+    }
+
+    /**
+     * @param name  a module's name
+     *
+     * @return that module's outcome, if the set has a module of that name, as it compiled or as its
+     *         source declares it
+     */
+    public Optional<Outcome> outcome(String name) {
+        return outcomes.stream().filter(outcome -> name.equals(outcome.name())).findFirst();
+    }
+
+    /**
+     * @return true if every module compiled or was reused
+     */
+    public boolean succeeded() {
+        return outcomes.stream().allMatch(outcome -> outcome.status().hasModule());
+    }
+
+    /**
+     * Write the file of each module that compiled or was reused into a directory, named as
+     * {@link Outcome#fileName} says: exactly the bytes of its outcome's {@link ModuleFile}, so no
+     * module is written again. A module that has no file writes nothing, and the file of its name
+     * that the directory holds from before, if any, is deleted, so that no earlier module is taken
+     * for it.
+     *
+     * @param dir     the directory, which is created if it does not exist
+     * @param naming  how to name the files
+     *
+     * @return the files written, in build order
+     *
+     * @throws IOException if a file cannot be written or deleted
+     */
+    public List<File> write(File dir, Naming naming) throws IOException {
+        Files.createDirectories(dir.toPath());
+        var written = new ArrayList<File>();
+        for (var outcome : outcomes) {
+            var file = new File(dir, outcome.fileName(naming));
+            if (outcome.file() == null) {
+                Files.deleteIfExists(file.toPath());
+            } else {
+                outcome.file().writeTo(file.toPath());
+                written.add(file);
+            }
+        }
+        return List.copyOf(written);
+    }
+}
diff --git a/javatools/src/main/java/org/xvm/api/ModuleSetCompiler.java b/javatools/src/main/java/org/xvm/api/ModuleSetCompiler.java
new file mode 100644
index 0000000000..08525352e5
--- /dev/null
+++ b/javatools/src/main/java/org/xvm/api/ModuleSetCompiler.java
@@ -0,0 +1,1281 @@
+package org.xvm.api;
+
+import java.io.ByteArrayInputStream;
+import java.io.ByteArrayOutputStream;
+import java.io.File;
+import java.io.IOException;
+
+import java.util.ArrayDeque;
+import java.util.ArrayList;
+import java.util.Arrays;
+import java.util.Collection;
+import java.util.HashMap;
+import java.util.HashSet;
+import java.util.LinkedHashMap;
+import java.util.List;
+import java.util.Map;
+import java.util.Objects;
+import java.util.Set;
+import java.util.TreeSet;
+
+import java.util.function.Function;
+
+import java.util.stream.IntStream;
+import java.util.stream.Stream;
+
+import org.jetbrains.annotations.Nullable;
+
+import org.xvm.api.EmbeddingSupport.Compilation;
+import org.xvm.api.ModuleSet.Plan;
+import org.xvm.api.ModuleSet.SourceModule;
+import org.xvm.api.ModuleSetBuild.ModuleFile;
+import org.xvm.api.ModuleSetBuild.Outcome;
+import org.xvm.api.ModuleSetBuild.Status;
+
+import org.xvm.asm.ErrorListener;
+import org.xvm.asm.ErrorListener.ErrorInfo;
+import org.xvm.asm.FileStructure;
+import org.xvm.asm.LinkedRepository;
+import org.xvm.asm.ModuleRepository;
+import org.xvm.asm.ModuleStructure;
+import org.xvm.asm.Version;
+
+import org.xvm.asm.constants.ModuleConstant;
+
+import org.xvm.compiler.BuildRepository;
+import org.xvm.compiler.Compiler;
+import org.xvm.compiler.CompilerException;
+
+import org.xvm.compiler.Token.Id;
+import org.xvm.compiler.ast.StatementBlock;
+import org.xvm.compiler.ast.TypeCompositionStatement;
+import org.xvm.compiler.ast.bindings.InvocationBinding;
+
+import org.xvm.tool.Console;
+import org.xvm.tool.Launcher.LauncherException;
+import org.xvm.tool.LauncherOptions.CompilerOptions;
+import org.xvm.tool.ModuleInfo;
+
+import org.xvm.util.Severity;
+
+import static java.util.Objects.requireNonNull;
+
+import static java.util.stream.Collectors.counting;
+import static java.util.stream.Collectors.groupingBy;
+import static java.util.stream.Collectors.joining;
+import static java.util.stream.Collectors.toCollection;
+
+import static org.xvm.api.EmbeddingSupport.ERR_DEPENDENCY_CANCELLED;
+import static org.xvm.api.EmbeddingSupport.ERR_DEPENDENCY_FAILED;
+import static org.xvm.api.EmbeddingSupport.ERR_DUPLICATE_MODULE;
+import static org.xvm.api.EmbeddingSupport.ERR_INTERNAL;
+import static org.xvm.api.EmbeddingSupport.ERR_MODULE_SOURCE;
+import static org.xvm.api.EmbeddingSupport.ERR_NOT_VISIBLE;
+import static org.xvm.api.EmbeddingSupport.ERR_REUSED_NAME;
+import static org.xvm.api.EmbeddingSupport.ERR_SOURCES_CHANGED;
+import static org.xvm.api.EmbeddingSupport.ERR_SOURCE_MISSING;
+import static org.xvm.api.EmbeddingSupport.ERR_WARNINGS_AS_ERRORS;
+import static org.xvm.api.EmbeddingSupport.SILENT_CONSOLE;
+
+import static org.xvm.asm.Constants.ECSTASY_MODULE;
+import static org.xvm.asm.Constants.TURTLE_MODULE;
+import static org.xvm.asm.ErrorListener.NOWHERE;
+
+/**
+ * Compiles a {@link ModuleSet} against a core repository, as {@link EmbeddingSupport#compileModuleSet}
+ * describes: it loads every module's sources once, one after another, to learn its name and its
+ * imports, and drops them; orders the modules by their imports into groups of modules that import
+ * each other; and compiles the groups in order, each in an attempt of its own that the
+ * command-line compiler's pipeline runs, against what the groups before it compiled to, from its
+ * modules' sources loaded again as its turn comes.
+ *
+ * <p>What a group compiled to is written to bytes and read back, as a module the command line wrote
+ * would be, so that the groups after it link against the same module that its file would hold.
+ * Only the compiling group's sources are held at a time, and those of the modules that did not
+ * load, for their outcomes' compilations. Once the host has heard a group's outcomes, the call
+ * holds nothing of the group's modules: not the ModuleInfo that each source module's supplier
+ * answered, nor its source trees, compilers or structures, which link to the group's copies of its
+ * dependencies, ecstasy among them; only each module's file, in its outcome, and the module read
+ * back, as long as a later group imports it. One instance compiles one set once, on the calling
+ * thread.
+ */
+final class ModuleSetCompiler {
+    private final ModuleRepository  core;
+    private final ModuleSet         set;
+    private final ModuleSet.Planner planner;
+    private final CompilerFactory   compilers;
+    private final ModuleFiles       files;
+
+    /**
+     * The names of the modules of the input repository, and of the core repository, which every
+     * module sees.
+     */
+    private final Set<String> inputNames;
+    private final Set<String> coreNames;
+
+    /**
+     * The known names of the set's modules, once they are ordered.
+     */
+    private final Set<String> setNames = new HashSet<>();
+
+    /**
+     * The modules that compiled or were reused, read back, which the later groups link against, by
+     * name: each only until the last group that needs it is done.
+     */
+    private final Map<String, ModuleStructure> outputs = new LinkedHashMap<>();
+
+    /**
+     * For each module, by known name, that did not compile, the modules where its failure began:
+     * itself, if it failed, was cancelled or the host skipped it, or else those of the modules it
+     * needs that did not compile.
+     */
+    private final Map<String, Set<String>> causes = new HashMap<>();
+
+    /**
+     * The outcome of each module, by known name, whose group is done; of two of one name, the one
+     * with a module, if either has one.
+     */
+    private final Map<String, Outcome> outcomesByName = new HashMap<>();
+
+    /**
+     * @param core     the core repository of the EmbeddingSupport
+     * @param set      the modules to compile
+     * @param planner  what the host decides and hears as the compilation goes
+     */
+    ModuleSetCompiler(ModuleRepository core, ModuleSet set, ModuleSet.Planner planner) {
+        this(core, set, planner, Compiler::new, ModuleFiles.STANDARD);
+    }
+
+    /**
+     * @param core       the core repository of the EmbeddingSupport
+     * @param set        the modules to compile
+     * @param planner    what the host decides and hears as the compilation goes
+     * @param compilers  makes each module's compiler; a test's can fail where it wants a failure
+     * @param files      writes and reads the modules' files; a test's can fail too
+     */
+    ModuleSetCompiler(ModuleRepository core, ModuleSet set, ModuleSet.Planner planner, CompilerFactory compilers,
+                      ModuleFiles files) {
+        this.core       = core;
+        this.set        = set;
+        this.planner    = planner;
+        this.compilers  = compilers;
+        this.files      = files;
+        this.inputNames = set.input() == null ? Set.of() : Set.copyOf(set.input().getModuleNames());
+        this.coreNames  = Set.copyOf(core.getModuleNames());
+    }
+
+    /**
+     * Makes the compiler of a module of the set.
+     */
+    @FunctionalInterface
+    interface CompilerFactory {
+        /**
+         * @param module    the module's declaration
+         * @param errs      the listener of the module's diagnostics
+         * @param bindings  the call facts of its compilation
+         *
+         * @return the module's compiler
+         */
+        Compiler create(TypeCompositionStatement module, ErrorListener errs, InvocationBinding.Collector bindings);
+    }
+
+    /**
+     * Writes a compiled module's file to the bytes that the command line's file would hold, and
+     * reads a module back from such bytes.
+     */
+    interface ModuleFiles {
+        /**
+         * Writing and reading as {@link FileStructure} does.
+         */
+        ModuleFiles STANDARD = new ModuleFiles() {
+            @Override
+            public byte[] write(FileStructure file) throws IOException {
+                var out = new ByteArrayOutputStream();
+                file.writeTo(out);
+                return out.toByteArray();
+            }
+
+            @Override
+            public ModuleStructure read(byte[] bytes) throws IOException {
+                return new FileStructure(new ByteArrayInputStream(bytes)).getModule();
+            }
+        };
+
+        /**
+         * @param file  a module's file structure
+         *
+         * @return the bytes of its file
+         *
+         * @throws IOException if it cannot be written
+         */
+        byte[] write(FileStructure file) throws IOException;
+
+        /**
+         * @param bytes  the bytes of a module's file
+         *
+         * @return a module of its own read from them
+         *
+         * @throws IOException if they cannot be read
+         */
+        ModuleStructure read(byte[] bytes) throws IOException;
+    }
+
+    /**
+     * Compile the set.
+     *
+     * @return each module's outcome
+     */
+    ModuleSetBuild compile() {
+        // the groups to come, each taken off as its turn comes, so that nothing of the call holds
+        // a group's modules, their sources, compilers and structures, after its outcomes are
+        // heard, but the modules it compiled to, while a later group links against them
+        var groups   = orderedGroups();
+        var lastUse  = lastUses(groups);
+        var pending  = new ArrayDeque<>(groups);
+        var outcomes = new ArrayList<Outcome>();
+        var statuses = new HashMap<String, Status>();
+        for (int turn = 0; !pending.isEmpty(); ++turn) {
+            var group = pending.removeFirst();
+            var done  = compileGroup(group, statuses);
+            done.forEach(result -> {
+                var outcome = result.outcome();
+                outcomes.add(outcome);
+                // modules of one name all fail, so none of them has a module to keep; what a
+                // module of a name ended as never takes the place of a module that another did
+                var known = result.unit().known();
+                if (known != null) {
+                    statuses.merge(known, outcome.status(), (was, now) -> was.hasModule() ? was : now);
+                    outcomesByName.merge(known, outcome, (was, now) -> was.status().hasModule() ? was : now);
+                    if (!outcome.status().hasModule()) {
+                        causes.put(known, outcome.failedDependencies().isEmpty()
+                                ? Set.of(known)
+                                : causesOf(outcome.failedDependencies()));
+                    }
+                }
+            });
+            // a module read back is kept only for the groups to come that need it
+            int at = turn;
+            outputs.keySet().removeIf(name -> lastUse.getOrDefault(name, -1) <= at);
+            // the host hears each module only once the whole group is done, so that what it hears
+            // of a module never changes after it heard it
+            done.forEach(result -> planner.finished(
+                    new ModuleSet.Done(result.outcome(), result.compilation(), result.unit().errs())));
+            // a host that logs to a module's listener after its turn hears what its listener throws
+            group.forEach(unit -> unit.diagnostics().end());
+            throwWhatListenersThrew(group);
+        }
+        return new ModuleSetBuild(outcomes);
+    }
+
+    /**
+     * @return for each module that a group needs, by name, the position of the last group that
+     *         needs it: a group links the modules its modules need, and those that they need in
+     *         turn, and the system modules are needed by every group
+     */
+    private static Map<String, Integer> lastUses(List<List<Unit>> groups) {
+        var needed = new HashMap<String, List<String>>();
+        groups.forEach(group -> group.stream()
+                .filter(unit -> unit.known() != null)
+                .forEach(unit -> needed.put(unit.known(), needs(unit))));
+        var lastUse = new HashMap<String, Integer>();
+        for (int at = 0; at < groups.size(); ++at) {
+            var reached = new HashSet<String>();
+            var pending = new ArrayDeque<String>();
+            groups.get(at).forEach(unit -> pending.addAll(needs(unit)));
+            while (!pending.isEmpty()) {
+                var name = pending.removeFirst();
+                if (reached.add(name)) {
+                    pending.addAll(needed.getOrDefault(name, List.of()));
+                }
+            }
+            int turn = at;
+            reached.forEach(name -> lastUse.put(name, turn));
+        }
+        return lastUse;
+    }
+
+    /**
+     * @return the names of the modules read back that the call holds now for the groups to come
+     */
+    Set<String> outputNames() {
+        return Set.copyOf(outputs.keySet());
+    }
+
+    /**
+     * End the call with what a host listener of the group's modules threw as it heard a
+     * diagnostic, the first module's, with the others' suppressed, once the group is done.
+     */
+    private static void throwWhatListenersThrew(List<Unit> group) {
+        var thrown = group.stream().map(unit -> unit.diagnostics().thrown()).filter(Objects::nonNull).toList();
+        if (thrown.isEmpty()) {
+            return;
+        }
+        var first = thrown.getFirst();
+        thrown.stream().skip(1).forEach(first::addSuppressed);
+        if (first instanceof RuntimeException e) {
+            throw e;
+        }
+        throw (Error) first;
+    }
+
+    /**
+     * @return the set's modules, each loaded once to order them, in their groups, in build order
+     */
+    private List<List<Unit>> orderedGroups() {
+        var units = duplicatesFailed(set.modules().stream().map(this::order).toList());
+        units.stream().map(Unit::known).filter(Objects::nonNull).forEach(setNames::add);
+        return groups(units);
+    }
+
+    // ----- loading -------------------------------------------------------------------------------
+
+    /**
+     * A module of the set: what loading its sources said of it, which names it and its imports,
+     * and, at its group's turn, those sources loaded again, which its group compiles. Between the
+     * two it holds nothing of its sources, but for a module that did not load, which keeps its
+     * failed attempt for its outcome's compilation.
+     *
+     * @param sourceModule  the module as the set holds it
+     * @param diagnostics   where its diagnostics go
+     * @param known         its name as it compiled or as its source declares it, even if it did
+     *                      not load; null if neither says
+     * @param source        the name of its source file, or of its file specification if it has none
+     * @param sourceFile    the name of its source file; null if it has none
+     * @param imports       the names of the modules it imports, in name order
+     * @param loads         true if its sources loaded when the set was ordered
+     * @param compiler      its compiler, once its sources loaded at its turn; else null
+     * @param ast           its assembled source tree, or null if that failed or is not loaded
+     * @param sourceTrees   the trees of its source files, also of those that did not parse
+     * @param bindings      the call facts of its compilation
+     */
+    private record Unit(SourceModule sourceModule, Diagnostics diagnostics, @Nullable String known, String source,
+                        @Nullable String sourceFile, List<String> imports, boolean loads,
+                        @Nullable Compiler compiler, @Nullable StatementBlock ast,
+                        List<StatementBlock> sourceTrees, InvocationBinding.Collector bindings) {
+        boolean loaded() {
+            return loads;
+        }
+
+        /**
+         * @return what its sources said, without them, until its turn loads them again
+         */
+        Unit ordered() {
+            return new Unit(sourceModule, diagnostics, known, source, sourceFile, imports, true, null, null, List.of(),
+                    new InvocationBinding.Collector());
+        }
+
+        /**
+         * @return the name it goes by in messages and groups: its known name, or else its source's
+         */
+        String name() {
+            return known == null ? source : known;
+        }
+
+        @Nullable FileStructure file() {
+            return compiler == null ? null : compiler.getFileStructure();
+        }
+
+        ErrorListener errs() {
+            return diagnostics.listener();
+        }
+
+        /**
+         * @return true if its own listener heard an error
+         */
+        boolean failedOnItsOwn() {
+            return diagnostics.worst().isAtLeast(Severity.ERROR);
+        }
+
+        /**
+         * @return true if its host's listener asks to stop, which cancels the module, unless the
+         *         module heard an error of its own, for which a listener such as an ErrorList asks
+         *         to stop as well: the module failed
+         */
+        boolean cancelled() {
+            return sourceModule.errs().isAbortDesired() && !failedOnItsOwn();
+        }
+
+        Unit failed() {
+            return new Unit(sourceModule, diagnostics, known, source, sourceFile, imports, false, null, ast, sourceTrees,
+                    bindings);
+        }
+
+        /**
+         * @param module  the compiled module, or null if it did not compile
+         *
+         * @return everything this module's attempt produced
+         */
+        Compilation compilation(@Nullable ModuleStructure module) {
+            var facts = bindings.finishFacts(ast == null ? List.of() : List.of(ast));
+            return new Compilation(module, file(), ast, sourceTrees, facts.methods(), facts.functions(),
+                    facts.constructors(), facts.initializers());
+        }
+    }
+
+    /**
+     * Load a module to learn its name and what it imports, which order the modules before any of
+     * them compiles, and drop its sources again, which its group's turn loads anew. Its
+     * diagnostics are held back, as that load gives them again; a module that does not load hears
+     * them now, and keeps its failed attempt.
+     */
+    private Unit order(SourceModule sourceModule) {
+        var diagnostics = new Diagnostics(sourceModule.errs(), set.options().warnings());
+        var held        = new ArrayList<ErrorInfo>();
+        var errs        = ErrorListener.cancellable(ErrorListener.collecting(held::add), sourceModule.errs()::isAbortDesired);
+        var unit        = load(sourceModule, diagnostics, sources(sourceModule), errs);
+        if (!unit.loaded()) {
+            held.forEach(diagnostics.listener()::log);
+            return unit;
+        }
+        return unit.ordered();
+    }
+
+    /**
+     * Load a module of a group whose turn has come, which must give the name and the imports by
+     * which the set was ordered; a module whose sources changed, so that it does not, fails, and
+     * hears how they changed, as it would compile out of its order.
+     */
+    private Unit reload(Unit unit) {
+        var loaded = load(unit.sourceModule(), unit.diagnostics(), sources(unit.sourceModule()), unit.errs());
+        if (!loaded.loaded() || Objects.equals(loaded.known(), unit.known()) && loaded.imports().equals(unit.imports())) {
+            return loaded;
+        }
+        String change;
+        if (Objects.equals(loaded.known(), unit.known())) {
+            var added   = loaded.imports().stream().filter(name -> !unit.imports().contains(name)).toList();
+            var removed = unit.imports().stream().filter(name -> !loaded.imports().contains(name)).toList();
+            change = Stream.of(
+                            added.isEmpty() ? null : "it imports " + String.join(", ", added)
+                                    + " now, which it did not when the set was ordered",
+                            removed.isEmpty() ? null : "it no longer imports " + String.join(", ", removed)
+                                    + ", which it did when the set was ordered")
+                    .filter(Objects::nonNull)
+                    .collect(joining("; "));
+        } else {
+            change = "it is named " + loaded.known() + " now, and was named " + unit.known() + " when the set was ordered";
+        }
+        unit.errs().error(ERR_SOURCES_CHANGED, NOWHERE, unit.name(), change);
+        return loaded.failed();
+    }
+
+    /**
+     * Load a module: assemble and parse its sources and register its structure, which needs no
+     * repository, and so names the module and its imports.
+     *
+     * @param info  the sources, which the source module's supplier answered
+     * @param errs  where its diagnostics go
+     */
+    private Unit load(SourceModule sourceModule, Diagnostics diagnostics, ModuleInfo info, ErrorListener errs) {
+        var bindings = new InvocationBinding.Collector();
+
+        if (info.getSourceFile() == null) {
+            // a source file that cannot be read is reported as it is read; one that the module's
+            // file specification does not name at all is not
+            var spec = info.getFileSpec();
+            errs.error(ERR_SOURCE_MISSING, NOWHERE, spec.getName(), spec);
+            return new Unit(sourceModule, diagnostics, null, spec.getName(), null, List.of(), false, null, null, List.of(),
+                    bindings);
+        }
+        var source   = info.getSourceFile().getName();
+        var declared = declaredName(info, errs, source);
+        var fallback = declared == null ? source : declared;
+
+        ModuleInfo.Node node;
+        try {
+            node = info.getSourceTree(errs);
+        } catch (CompilerException e) {
+            unheard(errs, e, "Loading the sources of " + fallback + " failed");
+            node = null;
+        } catch (RuntimeException | AssertionError e) {
+            errs.error(ERR_INTERNAL, NOWHERE, e, "Loading the sources of " + fallback + " failed");
+            node = null;
+        }
+        var trees = info.getParsedSources();
+        var type  = node == null ? null : node.type();
+        if (type == null || type.getCategory().getId() != Id.MODULE) {
+            if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
+                errs.error(ERR_MODULE_SOURCE, NOWHERE);
+            }
+            return new Unit(sourceModule, diagnostics, declared, source, source, List.of(), false, null, null, trees, bindings);
+        }
+
+        var ast      = (StatementBlock) node.ast();
+        var compiler = compilers.create(type, errs, bindings);
+        FileStructure file;
+        try {
+            file = compiler.generateInitialFileStructure();
+        } catch (CompilerException e) {
+            file = null;
+            unheard(errs, e, "Creating the module " + fallback + " failed");
+        } catch (RuntimeException | AssertionError e) {
+            errs.error(ERR_INTERNAL, NOWHERE, e, "Creating the module " + fallback + " failed");
+            file = null;
+        }
+        if (file == null) {
+            unheard(errs, null, "Creating the module " + fallback + " failed");
+        }
+        if (file == null || errs.hasSeriousErrors() || errs.isAbortDesired()) {
+            return new Unit(sourceModule, diagnostics, declared, source, source, List.of(), false, null, ast, trees, bindings);
+        }
+
+        var name = file.getModuleId().getName();
+        // in name order: the order of a set's elements can change with each JVM, and the order
+        // of the imports decides the order of the groups where the imports leave it free
+        var imports = file.moduleIds().stream()
+                .map(ModuleConstant::getName)
+                .filter(id -> !id.equals(name))
+                .sorted()
+                .distinct()
+                .toList();
+        return new Unit(sourceModule, diagnostics, name, source, source, imports, true, compiler, ast, trees, bindings);
+    }
+
+    /**
+     * Ask a source module for its sources, which the call then owns. They must be a ModuleInfo
+     * whose sources were not loaded before, by another source module of the set or by an earlier
+     * call; the modules load one after the other, so a ModuleInfo that two source modules answer
+     * is one of those.
+     *
+     * @throws IllegalArgumentException if the sources were loaded before
+     */
+    private static ModuleInfo sources(SourceModule sourceModule) {
+        var info = requireNonNull(sourceModule.sources().get(), "A source module's supplier answered no sources");
+        if (info.isSourceTreeLoaded()) {
+            throw new IllegalArgumentException("The sources " + info.getFileSpec() + " were loaded before, by another"
+                    + " source module or an earlier call: a source module's supplier must answer a fresh ModuleInfo");
+        }
+        return info;
+    }
+
+    /**
+     * Report a failure that a module's listener has not heard of, such as a compiler's exception
+     * that it threw without logging why, as an internal error with its cause; a failure that the
+     * listener heard of, or a cancellation, needs no report.
+     */
+    private static void unheard(ErrorListener errs, @Nullable Throwable cause, String what) {
+        if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
+            errs.error(ERR_INTERNAL, NOWHERE, cause, what);
+        }
+    }
+
+    /**
+     * @return the module name that a module's source declares, or null if it declares none or if
+     *         that cannot be found, which its listener then hears of
+     */
+    private static @Nullable String declaredName(ModuleInfo info, ErrorListener errs, String source) {
+        try {
+            return info.getDeclaredModuleName();
+        } catch (RuntimeException e) {
+            errs.error(ERR_INTERNAL, NOWHERE, e, "Finding the module name that " + source + " declares failed");
+            return null;
+        }
+    }
+
+    /**
+     * Fail every module whose name another module of the set has too, as the command line does,
+     * also when one of them did not load: its source still declares the name.
+     */
+    private static List<Unit> duplicatesFailed(List<Unit> units) {
+        var counts = units.stream()
+                .map(Unit::known)
+                .filter(Objects::nonNull)
+                .collect(groupingBy(Function.identity(), counting()));
+        return units.stream().map(unit -> {
+            if (unit.known() != null && counts.get(unit.known()) > 1) {
+                unit.errs().error(ERR_DUPLICATE_MODULE, NOWHERE, unit.known());
+                return unit.failed();
+            }
+            return unit;
+        }).toList();
+    }
+
+    // ----- ordering ------------------------------------------------------------------------------
+
+    /**
+     * Order the modules into groups that compile together: the strongly connected components of
+     * the import graph, each after the groups it imports, and otherwise in the set's order, depth
+     * first. Every module needs the system modules besides what it imports: the compiler links
+     * both into every compile, so a system module of the set is imported by all the others, and
+     * the two of them, which need each other, are one group.
+     */
+    private static List<List<Unit>> groups(List<Unit> units) {
+        // a module that did not load has a place too, by the name its source declares: a module
+        // that imports it then compiles after it, and so does not compile against a module of
+        // that name from the input or core repository
+        var positions = new HashMap<String, Integer>();
+        IntStream.range(0, units.size())
+                .filter(at -> units.get(at).known() != null)
+                .forEach(at -> positions.put(units.get(at).known(), at));
+        var edges = units.stream()
+                .map(unit -> needs(unit).stream()
+                        .map(positions::get)
+                        .filter(Objects::nonNull)
+                        .toList())
+                .toList();
+        return new Components(edges).ordered().stream()
+                .map(component -> component.stream().map(units::get).toList())
+                .toList();
+    }
+
+    /**
+     * @return the modules that a module imports and may not see, in name order: modules of the set
+     *         or of the input repository outside its visible modules, which the core repository
+     *         does not hold; the system modules every module sees
+     */
+    private List<String> unseen(Unit unit) {
+        var visible = unit.sourceModule().visible();
+        return unit.imports().stream()
+                .filter(name -> !visible.sees(name) && (setNames.contains(name) || inputNames.contains(name)))
+                .filter(name -> !coreNames.contains(name) && !name.equals(ECSTASY_MODULE) && !name.equals(TURTLE_MODULE))
+                .toList();
+    }
+
+    /**
+     * @return the names of the modules that a module needs to have compiled before it: those it
+     *         imports, and the system modules, which the compiler links into every compile
+     */
+    private static List<String> needs(Unit unit) {
+        return Stream.concat(unit.imports().stream(), Stream.of(ECSTASY_MODULE, TURTLE_MODULE))
+                .filter(name -> !name.equals(unit.known()))
+                .distinct()
+                .toList();
+    }
+
+    /**
+     * Tarjan's algorithm for the strongly connected components of a graph of positions, which
+     * finishes a component only once every component it reaches has finished: for an import graph,
+     * dependencies first.
+     */
+    private static final class Components {
+        private final List<List<Integer>> edges;
+        private final int[]               index;
+        private final int[]               lowLink;
+        private final boolean[]           onStack;
+        private final List<Integer>       stack    = new ArrayList<>();
+        private final List<List<Integer>> finished = new ArrayList<>();
+        private int                       visited;
+
+        /**
+         * @param edges  for each position, the positions it leads to
+         */
+        Components(List<List<Integer>> edges) {
+            this.edges   = edges;
+            this.index   = new int[edges.size()];
+            this.lowLink = new int[edges.size()];
+            this.onStack = new boolean[edges.size()];
+            Arrays.fill(index, -1);
+            for (int at = 0; at < edges.size(); ++at) {
+                if (index[at] < 0) {
+                    visit(at);
+                }
+            }
+        }
+
+        /**
+         * @return the components, each sorted by position, dependencies first
+         */
+        List<List<Integer>> ordered() {
+            return List.copyOf(finished);
+        }
+
+        private void visit(int at) {
+            index[at] = lowLink[at] = visited++;
+            stack.add(at);
+            onStack[at] = true;
+            for (int next : edges.get(at)) {
+                if (index[next] < 0) {
+                    visit(next);
+                    lowLink[at] = Math.min(lowLink[at], lowLink[next]);
+                } else if (onStack[next]) {
+                    lowLink[at] = Math.min(lowLink[at], index[next]);
+                }
+            }
+            if (lowLink[at] == index[at]) {
+                var component = new TreeSet<Integer>();
+                int member;
+                do {
+                    member = stack.removeLast();
+                    onStack[member] = false;
+                    component.add(member);
+                } while (member != at);
+                finished.add(List.copyOf(component));
+            }
+        }
+    }
+
+    // ----- compiling -----------------------------------------------------------------------------
+
+    /**
+     * A module's outcome, and what its attempt produced for the host.
+     */
+    private record Result(Unit unit, Outcome outcome, @Nullable Compilation compilation) {}
+
+    /**
+     * Decide and do what a group needs, in the order of the cases: a module that did not load
+     * fails; a group with a failed dependency is skipped; the host's plans then skip, reuse or
+     * compile it.
+     */
+    private List<Result> compileGroup(List<Unit> group, Map<String, Status> done) {
+        var names = group.stream().map(Unit::name).toList();
+        if (group.stream().anyMatch(unit -> !unit.loaded())) {
+            // a module whose listener asked to stop as it loaded is cancelled, not failed
+            boolean onlyCancelled = group.stream().filter(unit -> !unit.loaded()).allMatch(Unit::cancelled);
+            return group.stream().map(unit -> unit.cancelled()
+                    ? cancelled(unit, names, null)
+                    : unit.loaded()
+                            ? skipped(unit, names, notLoaded(group), onlyCancelled)
+                            : new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null)))
+                    .toList();
+        }
+
+        // a module that imports a module that it may not see fails, and hears that a dependency on
+        // it is missing; it is not skipped for it, also when that module failed
+        if (group.stream().anyMatch(unit -> !unseen(unit).isEmpty())) {
+            var blind = group.stream().filter(unit -> !unseen(unit).isEmpty()).map(Unit::name).collect(toCollection(TreeSet::new));
+            return group.stream().map(unit -> {
+                if (unit.cancelled()) {
+                    return cancelled(unit, names, null);
+                }
+                var unseen = unseen(unit);
+                if (unseen.isEmpty()) {
+                    return skipped(unit, names, blind, false);
+                }
+                unseen.forEach(name -> unit.errs().error(ERR_NOT_VISIBLE, NOWHERE, unit.name(), name));
+                return new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null));
+            }).toList();
+        }
+
+        var failed = group.stream()
+                .flatMap(unit -> needs(unit).stream())
+                .filter(name -> !names.contains(name) && done.containsKey(name) && !done.get(name).hasModule())
+                .collect(toCollection(TreeSet::new));
+        if (!failed.isEmpty()) {
+            boolean onlyCancelled = causesOf(failed).stream().allMatch(name -> done.get(name) == Status.CANCELLED);
+            return group.stream()
+                    .map(unit -> unit.cancelled() ? cancelled(unit, names, null) : skipped(unit, names, failed, onlyCancelled))
+                    .toList();
+        }
+
+        // a module whose listener asks to stop is cancelled, and hears nothing more; so is its
+        // group, whose host is not asked what to do with it
+        var cancelled = group.stream().filter(Unit::cancelled).map(Unit::name).collect(toCollection(TreeSet::new));
+        if (!cancelled.isEmpty()) {
+            return group.stream()
+                    .map(unit -> unit.cancelled() ? cancelled(unit, names, null) : skipped(unit, names, cancelled, true))
+                    .toList();
+        }
+
+        var plans = group.stream()
+                .map(unit -> requireNonNull(planner.plan(new ModuleSet.Turn(unit.sourceModule(), unit.name(), needed(unit, names))),
+                        () -> "The host's plan for " + unit.name() + " is null"))
+                .toList();
+        if (plans.stream().anyMatch(plan -> plan instanceof Plan.Skip)) {
+            var skippedByHost = IntStream.range(0, group.size())
+                    .filter(at -> plans.get(at) instanceof Plan.Skip)
+                    .mapToObj(at -> group.get(at).name())
+                    .collect(toCollection(TreeSet::new));
+            return group.stream().map(unit -> skippedByHost.contains(unit.name())
+                    ? new Result(unit, outcome(unit, Status.SKIPPED, null, names, Set.of()), null)
+                    : skipped(unit, names, skippedByHost, false)).toList();
+        }
+        if (plans.stream().allMatch(plan -> plan instanceof Plan.Reuse)) {
+            return reused(group, names, plans.stream().map(Plan.Reuse.class::cast).toList());
+        }
+
+        // the group's sources load now, and are dropped once its outcomes are heard
+        var loaded = group.stream().map(this::reload).toList();
+        if (loaded.stream().anyMatch(unit -> !unit.loaded())) {
+            var unloaded = loaded.stream().filter(unit -> !unit.loaded()).map(Unit::name).collect(toCollection(TreeSet::new));
+            return loaded.stream().map(unit -> unit.cancelled()
+                    ? cancelled(unit, names, unit.loaded() ? null : unit.compilation(null))
+                    : unit.loaded()
+                            ? skipped(unit, names, unloaded, false)
+                            : new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null)))
+                    .toList();
+        }
+        return compiled(loaded, names);
+    }
+
+    /**
+     * @return the modules of the set that a module needs and whose groups came before its own,
+     *         with their outcomes
+     */
+    private Map<String, Outcome> needed(Unit unit, List<String> group) {
+        var needed = new HashMap<String, Outcome>();
+        needs(unit).stream()
+                .filter(name -> !group.contains(name) && outcomesByName.containsKey(name))
+                .forEach(name -> needed.put(name, outcomesByName.get(name)));
+        return needed;
+    }
+
+    /**
+     * A module that the host gave to reuse, as the later groups link against it, and the bytes of
+     * its file.
+     *
+     * @param module  the module read from the bytes
+     * @param bytes   its file's bytes
+     */
+    private record Taken(ModuleStructure module, byte[] bytes) {}
+
+    /**
+     * Take the earlier modules that the host's plans give for a group, all or none: each is read
+     * from the bytes that the host gave and must have its module's name. With a version in the
+     * options, it is stamped with it, as the command line stamps a module that is up to date, and
+     * then written and read back, as a compiled module is, so that its file holds the module that
+     * the later groups link against. Otherwise the module whose earlier module cannot be taken
+     * fails, and the rest of the group is skipped for it.
+     */
+    private List<Result> reused(List<Unit> group, List<String> names, List<Plan.Reuse> plans) {
+        var version = set.options().version();
+        var taken   = new ArrayList<Taken>();
+        for (int at = 0; at < group.size(); ++at) {
+            var    unit  = group.get(at);
+            var    bytes = plans.get(at).bytes();
+            String step  = "Reading the module that the host gave to reuse for " + unit.name();
+            ModuleStructure module;
+            try {
+                module = files.read(bytes);
+                if (version.isPresent()) {
+                    step = "Stamping the module that the host gave to reuse for " + unit.name();
+                    module.setVersion(version.get());
+                    bytes  = files.write(module.getFileStructure());
+                    module = files.read(bytes);
+                }
+            } catch (IOException | RuntimeException | AssertionError e) {
+                unit.errs().error(ERR_INTERNAL, NOWHERE, e, step + " failed");
+                return failedWith(group, names, unit);
+            }
+            if (!module.getName().equals(unit.name())) {
+                unit.errs().error(ERR_REUSED_NAME, NOWHERE, unit.name(), module.getName());
+                return failedWith(group, names, unit);
+            }
+            taken.add(new Taken(module, bytes));
+        }
+        taken.forEach(module -> store(module.module()));
+        return IntStream.range(0, group.size())
+                .mapToObj(at -> new Result(group.get(at), outcome(group.get(at), Status.REUSED,
+                        new ModuleFile(taken.get(at).bytes()), names, Set.of()), null))
+                .toList();
+    }
+
+    /**
+     * The outcomes of a group in which one module failed after it compiled or was given: it fails,
+     * and the rest of the group is skipped for it.
+     */
+    private List<Result> failedWith(List<Unit> group, List<String> names, Unit failed) {
+        var name = new TreeSet<>(Set.of(failed.name()));
+        return group.stream().map(unit -> unit == failed
+                ? new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null))
+                : skipped(unit, names, name, false)).toList();
+    }
+
+    /**
+     * Compile a group, and stamp, write and read back each of its modules if it compiled.
+     */
+    private List<Result> compiled(List<Unit> group, List<String> names) {
+        var attempt = new GroupCompiler(group).attempt();
+        if (!attempt.compiled()) {
+            return notCompiled(group, names, attempt.failure());
+        }
+        return writtenBack(group, names);
+    }
+
+    /**
+     * A module of a compiled group, stamped, written and read back.
+     *
+     * @param unit    the module
+     * @param module  the module that it compiled to
+     * @param read    the module read back from its bytes
+     * @param bytes   its file's bytes
+     */
+    private record Written(Unit unit, ModuleStructure module, ModuleStructure read, byte[] bytes) {}
+
+    /**
+     * Stamp, write and read back each module of a group that compiled, all or none: the later
+     * groups link against the group's modules only if every one of them was written and read
+     * back. Otherwise the module that could not be failed, and the rest of the group is skipped
+     * for it.
+     */
+    private List<Result> writtenBack(List<Unit> group, List<String> names) {
+        var options = set.options();
+        var written = new ArrayList<Written>();
+        for (var unit : group) {
+            var    module = unit.file().getModule();
+            String step   = "Writing the module " + unit.name();
+            try {
+                options.version().ifPresent(module::setVersion);
+                options.timestamp().ifPresent(time ->
+                        module.setTimestamp(module.getConstantPool().ensureTimeConstant(time)));
+                var bytes = files.write(unit.file());
+                step = "Reading the module " + unit.name() + " back from the bytes it was written to";
+                written.add(new Written(unit, module, files.read(bytes), bytes));
+            } catch (IOException | RuntimeException | AssertionError e) {
+                unit.errs().error(ERR_INTERNAL, NOWHERE, e, step + " failed");
+                return failedWith(group, names, unit);
+            }
+        }
+        written.forEach(module -> store(module.read()));
+        return written.stream()
+                .map(module -> new Result(module.unit(), outcome(module.unit(), Status.COMPILED, new ModuleFile(module.bytes()),
+                        names, Set.of()), module.unit().compilation(module.module())))
+                .toList();
+    }
+
+    /**
+     * The outcomes of a group that did not compile, each decided by what its own module's listener
+     * heard, so that no module ends without hearing why: a module whose listener asked to stop is
+     * cancelled; one that heard an error failed; one whose warning stopped the group in strict mode
+     * hears so; one that heard nothing of the kind is skipped for the modules of the group that
+     * failed, or else for those that were cancelled, and, if there are none, hears the failure of
+     * the compile itself.
+     *
+     * @param failure  what ended the group's compile, if anything did
+     */
+    private List<Result> notCompiled(List<Unit> group, List<String> names, @Nullable Throwable failure) {
+        // decided before anything below is logged, which raises what a module heard
+        boolean strict = set.options().warnings() == ModuleSet.Warnings.AS_ERRORS;
+        var stopped = group.stream().filter(Unit::cancelled).toList();
+        var warned = group.stream()
+                .filter(unit -> strict && !stopped.contains(unit) && !unit.failedOnItsOwn()
+                        && unit.diagnostics().worst() == Severity.WARNING)
+                .toList();
+        var failed = group.stream()
+                .filter(unit -> !stopped.contains(unit) && (unit.failedOnItsOwn() || warned.contains(unit)))
+                .map(Unit::name)
+                .collect(toCollection(TreeSet::new));
+        var cancelled = stopped.stream().map(Unit::name).collect(toCollection(TreeSet::new));
+        return group.stream().map(unit -> {
+            if (stopped.contains(unit)) {
+                return cancelled(unit, names, unit.compilation(null));
+            }
+            if (warned.contains(unit)) {
+                unit.errs().error(ERR_WARNINGS_AS_ERRORS, NOWHERE, unit.name());
+            } else if (!unit.failedOnItsOwn()) {
+                if (!failed.isEmpty()) {
+                    return skipped(unit, names, failed, false);
+                }
+                if (!cancelled.isEmpty()) {
+                    return skipped(unit, names, cancelled, true);
+                }
+                unit.errs().error(ERR_INTERNAL, NOWHERE, failure, "Compilation failed");
+            }
+            return new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null));
+        }).toList();
+    }
+
+    /**
+     * A module whose listener asked to stop; it hears nothing more.
+     *
+     * @param compilation  what its attempt produced, if its group got as far as compiling
+     */
+    private static Result cancelled(Unit unit, List<String> names, @Nullable Compilation compilation) {
+        return new Result(unit, outcome(unit, Status.CANCELLED, null, names, Set.of()), compilation);
+    }
+
+    /**
+     * The modules of a group that did not load, which keep the rest of it from compiling.
+     */
+    private static Set<String> notLoaded(List<Unit> group) {
+        return group.stream().filter(unit -> !unit.loaded()).map(Unit::name).collect(toCollection(TreeSet::new));
+    }
+
+    /**
+     * A module that is not compiled because modules it needs did not compile; its listener hears so,
+     * and, if their failure began elsewhere, where it began.
+     *
+     * @param failed     the modules it needs that did not compile
+     * @param cancelled  true if each of them was cancelled, which its listener hears instead
+     */
+    private Result skipped(Unit unit, List<String> names, Set<String> failed, boolean cancelled) {
+        if (cancelled) {
+            unit.errs().error(ERR_DEPENDENCY_CANCELLED, NOWHERE, unit.name(), String.join(", ", failed));
+        } else {
+            var began = causesOf(failed);
+            unit.errs().error(ERR_DEPENDENCY_FAILED, NOWHERE, unit.name(), String.join(", ", failed),
+                    began.equals(failed) ? "" : " because " + String.join(", ", began) + " did not");
+        }
+        return new Result(unit, outcome(unit, Status.SKIPPED, null, names, failed), null);
+    }
+
+    /**
+     * @return the modules where the failure of the given modules began, in name order
+     */
+    private Set<String> causesOf(Set<String> failed) {
+        return failed.stream()
+                .flatMap(name -> causes.getOrDefault(name, Set.of(name)).stream())
+                .collect(toCollection(TreeSet::new));
+    }
+
+    private static Outcome outcome(Unit unit, Status status, @Nullable ModuleFile file,
+                                   List<String> names, Set<String> failed) {
+        return new Outcome(unit.sourceModule(), unit.known(), unit.source(), unit.sourceFile(), status, file, names, failed);
+    }
+
+    private void store(ModuleStructure module) {
+        outputs.put(module.getName(), module);
+    }
+
+    // ----- diagnostics ---------------------------------------------------------------------------
+
+    /**
+     * A module's diagnostics on their way to its host listener. What the warnings option drops is
+     * not delivered, and the worst severity delivered decides, with the host's abort policy, what
+     * the module's group does. A host listener that throws as it hears a diagnostic hears nothing
+     * more: the module fails, its group stops, and the call throws what it threw once the group
+     * is done, so that each module of the group, however its listener behaves, hears its own.
+     */
+    private static final class Diagnostics {
+        private final ErrorListener      host;
+        private final ModuleSet.Warnings warnings;
+        private final ErrorListener      listener;
+        private volatile Severity        worst = Severity.NONE;
+
+        /**
+         * What the host listener threw, after which it hears nothing more; null while it has thrown
+         * nothing.
+         */
+        private volatile @Nullable Throwable thrown;
+
+        /**
+         * True once the module's turn is over: what the host listener throws then, as the host's
+         * own later phase logs to it, is the host's.
+         */
+        private volatile boolean ended;
+
+        Diagnostics(ErrorListener host, ModuleSet.Warnings warnings) {
+            this.host     = host;
+            this.warnings = warnings;
+            this.listener = ErrorListener.cancellable(ErrorListener.collecting(this::deliver), host::isAbortDesired);
+        }
+
+        /**
+         * @return what the host listener threw first, or null if it threw nothing
+         */
+        @Nullable Throwable thrown() {
+            return thrown;
+        }
+
+        /**
+         * @return the listener that the module's compiler logs to
+         */
+        ErrorListener listener() {
+            return listener;
+        }
+
+        /**
+         * @return the worst severity delivered so far
+         */
+        Severity worst() {
+            return worst;
+        }
+
+        /**
+         * End the module's turn.
+         */
+        void end() {
+            ended = true;
+        }
+
+        private void deliver(ErrorInfo err) {
+            if (err.getSeverity() == Severity.WARNING && warnings == ModuleSet.Warnings.SUPPRESS || thrown != null) {
+                return;
+            }
+            worst = Severity.worstOf(worst, err.getSeverity());
+            if (ended) {
+                host.log(err);
+                return;
+            }
+            try {
+                host.log(err);
+            } catch (RuntimeException | AssertionError e) {
+                thrown = e;
+                worst  = Severity.FATAL;
+            }
+        }
+    }
+
+    /**
+     * What compiling a group came to.
+     *
+     * @param compiled  true if the group compiled
+     * @param failure   what ended the compile, if anything did
+     */
+    private record Attempt(boolean compiled, @Nullable Throwable failure) {}
+
+    /**
+     * The command-line compiler's pipeline, over one group of loaded modules: each module's
+     * compiler logs to its own listener, and the group stops, as the command line does, at the
+     * end of the first stage after which a module of the group has an error, or a warning when
+     * warnings are errors, or its listener asks to stop. What the tool itself reports as an error,
+     * such as a failure to generate a module's code, each module of the group hears.
+     */
+    private final class GroupCompiler
+            extends org.xvm.tool.Compiler {
+        private final List<Unit> group;
+
+        GroupCompiler(List<Unit> group) {
+            super(CompilerOptions.builder().build(), SILENT_CONSOLE, fanOut(group));
+            this.group = group;
+            strictLevel = switch (set.options().warnings()) {
+                case SUPPRESS  -> Strictness.Suppressed;
+                case REPORT    -> Strictness.Normal;
+                case AS_ERRORS -> Strictness.Stickler;
+            };
+        }
+
+        /**
+         * Compile the group.
+         *
+         * @return whether it compiled, and what ended it if it did not
+         */
+        Attempt attempt() {
+            try {
+                return new Attempt(process() == 0 && !isAbortDesired() && !hasSeriousErrors(), null);
+            } catch (LauncherException e) {
+                // a stage that ended in errors already reported them to the modules that had them
+                return new Attempt(false, e);
+            } catch (RuntimeException | AssertionError e) {
+                // as for a single module: an earlier error must not hide a compiler failure
+                group.forEach(unit -> unit.errs().error(ERR_INTERNAL, NOWHERE, e, "Compilation failed"));
+                return new Attempt(false, e);
+            }
+        }
+
+        @Override
+        protected int process() {
+            var repoLib = ensureLibraryRepo();
+            checkErrors("repository setup");
+
+            // a group that compiles a system module from source links it as it compiles it, as the
+            // command line does when it is among its targets
+            if (group.stream().map(Unit::name).noneMatch(name -> name.equals(ECSTASY_MODULE) || name.equals(TURTLE_MODULE))) {
+                prelinkSystemLibraries(repoLib);
+            }
+            checkErrors("system library linking");
+
+            for (var unit : group) {
+                try {
+                    repoLib.storeModule(unit.file().getModule());
+                } catch (IOException e) {
+                    unit.errs().error(ERR_INTERNAL, NOWHERE, e, "Storing the module " + unit.name() + " failed");
+                }
+            }
+            checkErrors("module storage");
+
+            return compile(group.stream().map(Unit::compiler).toList(), repoLib);
+        }
+
+        /**
+         * The build repository first, then what the groups before this one compiled to, then the
+         * set's input and the core repository: a module of the set comes before one of the same
+         * name in those.
+         */
+        @Override
+        protected ModuleRepository configureLibraryRepo(List<File> ignore) {
+            var linked = new BuildRepository();
+            outputs.values().forEach(linked::storeModule);
+            // the group links only the modules that its modules may see
+            var visible = group.stream().map(unit -> unit.sourceModule().visible()).toList();
+            if (visible.stream().anyMatch(ModuleSet.Visibility.All.class::isInstance)) {
+                return new LinkedRepository(true, new BuildRepository(), linked, set.input(), core);
+            }
+            var names = visible.stream()
+                    .flatMap(only -> only instanceof ModuleSet.Visibility.Only(var seen) ? seen.stream() : Stream.empty())
+                    .collect(toCollection(HashSet::new));
+            names.addAll(List.of(ECSTASY_MODULE, TURTLE_MODULE));
+            return new LinkedRepository(true, new BuildRepository(), new Seen(linked, names),
+                    set.input() == null ? null : new Seen(set.input(), names), core);
+        }
+
+        /**
+         * The tool's own messages, which the command line prints: an error or worse, such as a
+         * failure to generate a module's code, which the tool reports with its exception among the
+         * parameters, reaches each module of the group, so that a group never fails unheard.
+         */
+        @Override
+        protected void log(Severity sev, Throwable cause, String template, Object... params) {
+            if (sev.isAtLeast(Severity.ERROR) && !errorsSuspended()) {
+                var reason = cause != null ? cause : Arrays.stream(params)
+                        .filter(Throwable.class::isInstance)
+                        .map(Throwable.class::cast)
+                        .findFirst()
+                        .orElse(null);
+                var message = Console.formatTemplate(template, params);
+                group.forEach(unit -> unit.errs().error(ERR_INTERNAL, NOWHERE, reason, message));
+            }
+            super.log(sev, cause, template, params);
+        }
+
+        /**
+         * A diagnostic logged to the tool reaches the group's modules through the listener it is
+         * logged to, and is not then logged again as a message of the tool's own.
+         */
+        @Override
+        public void log(ErrorInfo err) {
+            m_sevWorst = Severity.worstOf(m_sevWorst, err.getSeverity());
+            m_errors.log(err);
+            if (err.getSeverity() == Severity.FATAL) {
+                throw new LauncherException(true, err.toString(), null);
+            }
+        }
+
+        @Override
+        public boolean isAbortDesired() {
+            return isBadEnoughToAbort(worstOfGroup())
+                    || group.stream().anyMatch(unit -> unit.errs().isAbortDesired());
+        }
+
+        @Override
+        public boolean hasSeriousErrors() {
+            return worstOfGroup().isAtLeast(Severity.ERROR);
+        }
+
+        /**
+         * @return the worst severity of the tool's own messages and the group's diagnostics
+         */
+        private Severity worstOfGroup() {
+            return group.stream()
+                    .map(unit -> unit.diagnostics().worst())
+                    .reduce(m_sevWorst, Severity::worstOf);
+        }
+    }
+
+    /**
+     * A repository that offers only the modules of the given names, read only.
+     *
+     * @param repository  the repository
+     * @param names       the names of the modules it offers
+     */
+    private record Seen(ModuleRepository repository, Set<String> names)
+            implements ModuleRepository {
+        @Override
+        public Set<String> getModuleNames() {
+            return repository.getModuleNames().stream().filter(names::contains).collect(toCollection(HashSet::new));
+        }
+
+        @Override
+        public @Nullable ModuleStructure loadModule(String name) {
+            return names.contains(name) ? repository.loadModule(name) : null;
+        }
+
+        @Override
+        public @Nullable ModuleStructure loadModule(String name, Version version, boolean exact) {
+            return names.contains(name) ? repository.loadModule(name, version, exact) : null;
+        }
+
+        @Override
+        public void storeModule(ModuleStructure module) throws IOException {
+            throw new IOException("The repository of the modules a group sees is read only");
+        }
+    }
+
+    /**
+     * @return a listener for the tool's own diagnostics, which concern every module of the group
+     */
+    private static ErrorListener fanOut(Collection<Unit> group) {
+        return group.stream()
+                .map(Unit::errs)
+                .reduce(ErrorListener::tee)
+                .orElseThrow();
+    }
+}
diff --git a/javatools/src/main/java/org/xvm/asm/Op.java b/javatools/src/main/java/org/xvm/asm/Op.java
index a48fa92516..63f98f3090 100644
--- a/javatools/src/main/java/org/xvm/asm/Op.java
+++ b/javatools/src/main/java/org/xvm/asm/Op.java
@@ -2030,7 +2030,7 @@ public abstract class Op {
     /**
      * An empty array of args.
      */
-    public static int[] NO_ARGS = new int[0];
+    public static final int[] NO_ARGS = new int[0];
 
     private static final long REACHABLE_BIT        = 0x8000_0000_0000_0000L;
     private static final long NECESSARY_BIT        = 0x4000_0000_0000_0000L;
diff --git a/javatools/src/main/java/org/xvm/asm/constants/TypeConstant.java b/javatools/src/main/java/org/xvm/asm/constants/TypeConstant.java
index 7440b81aee..e33159f68c 100644
--- a/javatools/src/main/java/org/xvm/asm/constants/TypeConstant.java
+++ b/javatools/src/main/java/org/xvm/asm/constants/TypeConstant.java
@@ -8705,12 +8705,13 @@ public abstract class TypeConstant
     private transient TypeConstant m_typeNormalized;
 
     /**
-     * The cache of recursion pairs.
+     * The cache of recursion pairs; concurrent, as compiles on different EmbeddingSupport instances
+     * may reject a recursion at the same time.
      */
     private static final Set<String> s_setRecursions;
     static {
         // add well known recursions
-        s_setRecursions = new HashSet<>();
+        s_setRecursions = ConcurrentHashMap.newKeySet();
         s_setRecursions.add("left=this:class(Array); right=this:class(Hashable)");
     }
 
diff --git a/javatools/src/main/java/org/xvm/tool/ModuleInfo.java b/javatools/src/main/java/org/xvm/tool/ModuleInfo.java
index 88514b5e03..383cc76db6 100644
--- a/javatools/src/main/java/org/xvm/tool/ModuleInfo.java
+++ b/javatools/src/main/java/org/xvm/tool/ModuleInfo.java
@@ -453,6 +453,17 @@ public class ModuleInfo {
         return moduleName;
     }
 
+    /**
+     * @return the module name that the module's source declares, as a scan of its header finds it
+     *         or as the host that supplies the source names it; null if the source declares none,
+     *         where {@link #getQualifiedModuleName()} guesses one from the compiled module or the
+     *         names of the files
+     */
+    public String getDeclaredModuleName() {
+        String name = getQualifiedModuleName();
+        return sourceContent == Content.Module ? name : null;
+    }
+
     /**
      * Determine if the specified module node represents a system module.
      *
@@ -849,6 +860,15 @@ public class ModuleInfo {
         return sourceNode;
     }
 
+    /**
+     * @return true once {@link #getSourceTree} has begun to assemble this module's sources,
+     *         whatever came of it: the sources it read stay with this ModuleInfo, which therefore
+     *         serves one attempt
+     */
+    public boolean isSourceTreeLoaded() {
+        return sourceNode != null;
+    }
+
     /**
      * Read the source trees retained by the last loading attempt, including recovered syntax
      * when {@link #getSourceTree(ErrorListener)} could not assemble the module. This does not load,
diff --git a/javatools/src/main/resources/errors.properties b/javatools/src/main/resources/errors.properties
index 0043be797f..4867254d4d 100644
--- a/javatools/src/main/resources/errors.properties
+++ b/javatools/src/main/resources/errors.properties
@@ -368,3 +368,11 @@ EMB-5 = Internal error: {1}. Cause: {0}
 EMB-6 = Method "{0}" does not take any parameters; ignoring the specified arguments.
 EMB-7 = {0}
 EMB-8 = Source does not contain a module declaration.
+EMB-9 = Module "{0}" was not compiled: it needs {1}, which did not compile{2}.
+EMB-10 = More than one module of the module set is named "{0}".
+EMB-11 = Module "{0}" was not compiled: warnings are errors.
+EMB-12 = No source file of module "{0}" was found for {1}.
+EMB-13 = Module "{0}" was not compiled: it needs {1}, whose compilation was cancelled.
+EMB-14 = The module that the host gave to reuse for "{0}" is "{1}".
+EMB-15 = Module "{0}" was not compiled: its sources changed while the module set compiled: {1}.
+EMB-16 = Module "{0}" imports "{1}", which this build has, but "{1}" is not among the modules that "{0}" may see: a dependency of "{0}" on "{1}" is missing.
diff --git a/lang/detekt-baseline.xml b/lang/detekt-baseline.xml
index 7342e64856..a7f3b13990 100644
--- a/lang/detekt-baseline.xml
+++ b/lang/detekt-baseline.xml
@@ -133,7 +133,7 @@
     <ID>CyclomaticComplexMethod:XdkAdapter.kt:XdkAdapter$fun buildAsync: CompletableFuture&lt;XdkBuildResult&gt;</ID>
     <ID>CyclomaticComplexMethod:XdkAdapter.kt:XdkAdapter$override fun getLinkedEditingRanges: LinkedEditingRanges?</ID>
     <ID>CyclomaticComplexMethod:XdkAdapter.kt:XdkAdapter$private fun &lt;T&gt; projectQuery: CompletableFuture&lt;T&gt;</ID>
-    <ID>CyclomaticComplexMethod:XdkAdapter.kt:XdkAdapter$private fun compileOne: ModuleAnalysis</ID>
+    <ID>CyclomaticComplexMethod:XdkAdapter.kt:XdkAdapter$private fun analyzeCompiled: ModuleAnalysis</ID>
     <ID>CyclomaticComplexMethod:XdkAdapter.kt:XdkAdapter$private fun proveRename: WorkspaceEdit?</ID>
     <ID>CyclomaticComplexMethod:XdkBuildModel.kt:XdkBuildModel.Companion$private fun runs: Runs?</ID>
     <ID>CyclomaticComplexMethod:XdkCrossModuleMissingMethodsTest.kt:XdkCrossModuleMissingMethodsTest$private fun query</ID>
@@ -254,8 +254,7 @@
     <ID>LongMethod:VimGenerator.kt:VimGenerator$fun generate: String</ID>
     <ID>LongMethod:XdkAdapter.kt:XdkAdapter$fun buildAsync: CompletableFuture&lt;XdkBuildResult&gt;</ID>
     <ID>LongMethod:XdkAdapter.kt:XdkAdapter$private fun &lt;T&gt; projectQuery: CompletableFuture&lt;T&gt;</ID>
-    <ID>LongMethod:XdkAdapter.kt:XdkAdapter$private fun compileInClosure: Pair&lt;ModuleAnalysis, Boolean&gt;</ID>
-    <ID>LongMethod:XdkAdapter.kt:XdkAdapter$private fun compileOne: ModuleAnalysis</ID>
+    <ID>LongMethod:XdkAdapter.kt:XdkAdapter$private fun analyzeCompiled: ModuleAnalysis</ID>
     <ID>LongMethod:XdkAttachedSources.kt:XdkAttachedSources$fun read: Index</ID>
     <ID>LongMethod:XdkCursorQueries.kt:XdkCursorQueries$fun completions: List&lt;CompletionItem&gt;</ID>
     <ID>LongMethod:XdkCursorQueries.kt:XdkCursorQueries$fun signatureHelp: SignatureHelp?</ID>
@@ -512,7 +511,7 @@
     <ID>SwallowedException:XtcTextDocumentService.kt:XtcTextDocumentService$e: IllegalArgumentException</ID>
     <ID>ThrowsCount:AttachedProgram.kt:AttachedProgram.Companion$private fun answer: AttachedProgram</ID>
     <ID>ThrowsCount:XdkAdapter.kt:XdkAdapter$private fun &lt;T&gt; projectQuery: CompletableFuture&lt;T&gt;</ID>
-    <ID>ThrowsCount:XdkAdapter.kt:XdkAdapter$private fun compileOne: ModuleAnalysis</ID>
+    <ID>ThrowsCount:XdkAdapter.kt:XdkAdapter$private fun analyzeCompiled: ModuleAnalysis</ID>
     <ID>ThrowsCount:XdkAdapter.kt:XdkAdapter$private fun runCompilation</ID>
     <ID>ThrowsCount:XdkAdapter.kt:XdkAdapter$private fun runCursorAnalysis</ID>
     <ID>ThrowsCount:XtcTextDocumentService.kt:XtcTextDocumentService$private fun &lt;T, R&gt; startQuery: CompletableFuture&lt;R&gt;</ID>
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerCalls.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerCalls.kt
index e9748a6d9f..dd3794fa8e 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerCalls.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/CompilerCalls.kt
@@ -1,6 +1,8 @@
 package org.xvm.lsp.adapter.xdk
 
 import org.xvm.api.EmbeddingSupport
+import org.xvm.api.ModuleSet
+import org.xvm.api.ModuleSetBuild
 import org.xvm.asm.ErrorListener
 import org.xvm.asm.ModuleRepository
 import org.xvm.compiler.Source
@@ -18,6 +20,7 @@ internal class CompilerCalls(
         ModuleRepository?,
         ErrorListener,
     ) -> EmbeddingSupport.PartialAnalysis,
+    private val setCompiler: (ModuleSet, ModuleSet.Planner) -> ModuleSetBuild,
 ) {
     fun compileSource(
         source: Source,
@@ -50,4 +53,14 @@ internal class CompilerCalls(
         ExecutionTrace.api("EmbeddingSupport.analyzeIncomplete", source.fileName) {
             cursorCompiler(source, sources, cursor, repository, errors)
         }
+
+    /** An embedded build's compile of its modules, as one module set, which [scope] names in the trace. */
+    fun compileSet(
+        scope: String,
+        set: ModuleSet,
+        planner: ModuleSet.Planner,
+    ): ModuleSetBuild =
+        ExecutionTrace.api("EmbeddingSupport.compileModuleSet", scope) {
+            setCompiler(set, planner)
+        }
 }
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/SemanticModelBuilder.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/SemanticModelBuilder.kt
index 5d78dd174e..aa58531287 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/SemanticModelBuilder.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/SemanticModelBuilder.kt
@@ -163,12 +163,16 @@ internal class CompiledSemantics(
     val artifact: XdkDependency?,
 )
 
-/** One compilation's semantic models; once it has succeeded, its artifact and, for [navigation], its rename facts. */
+/**
+ * One compilation's semantic models; once it has succeeded, its artifact, from the bytes an embedded build [emitted] it
+ * to if it did, and, for [navigation], its rename facts.
+ */
 internal fun EmbeddingSupport.Compilation.compiledSemantics(
     dependencies: XdkDependencies.Open,
     errors: ErrorListener,
     navigation: Boolean = false,
     library: Boolean = false,
+    emitted: ByteArray? = null,
 ): CompiledSemantics =
     ExecutionTrace.api("Compilation.compiledSemantics") {
         ConstantPool.withPool(pool()).use {
@@ -196,7 +200,7 @@ internal fun EmbeddingSupport.Compilation.compiledSemantics(
                 }
             val artifact =
                 if (succeeded() && !errors.hasSeriousErrors()) {
-                    XdkDependency.capture(this, builder.declarations(), builder.parameterDeclarations())
+                    XdkDependency.capture(this, builder.declarations(), builder.parameterDeclarations(), emitted)
                 } else {
                     null
                 }
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkAdapter.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkAdapter.kt
index fd962a214b..e4bce8b1d7 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkAdapter.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkAdapter.kt
@@ -1,6 +1,8 @@
 package org.xvm.lsp.adapter.xdk
 
 import org.xvm.api.EmbeddingSupport
+import org.xvm.api.ModuleSet
+import org.xvm.api.ModuleSetBuild
 import org.xvm.asm.ConstantPool
 import org.xvm.asm.ErrorList
 import org.xvm.asm.ErrorListener
@@ -61,6 +63,7 @@ import java.io.UncheckedIOException
 import java.net.URI
 import java.nio.file.Files
 import java.nio.file.Path
+import java.util.IdentityHashMap
 import java.util.UUID
 import java.util.concurrent.CancellationException
 import java.util.concurrent.CompletableFuture
@@ -104,8 +107,15 @@ class XdkAdapter
          * coalesces does not depend on the machine's speed.
          */
         debounce: ((Runnable) -> Future<*>)? = null,
+        /**
+         * Compiles an embedded build's modules as one module set; the bundle's embedding's call unless a test passes
+         * one that it holds or counts, as it does [compileTree] for an editor's compile.
+         */
+        compileSet: (ModuleSet, ModuleSet.Planner) -> ModuleSetBuild = { set, planner ->
+            XdkLibraries.support.compileModuleSet(set, planner)
+        },
     ) : AbstractAdapter() {
-        private val compiler = CompilerCalls(compileSource, compileTree, analyzeCursor)
+        private val compiler = CompilerCalls(compileSource, compileTree, analyzeCursor, compileSet)
         private val formattingPreferences = AtomicReference<FormattingConfig?>()
 
         override var editorFormattingConfig: FormattingConfig?
@@ -129,22 +139,13 @@ class XdkAdapter
             compileSource: (Source, ErrorListener) -> EmbeddingSupport.Compilation,
         ) : this(
             compileSource,
-            { sources, errs ->
-                XdkLibraries.configure()
-                EmbeddingSupport.instance().compileModule(sources, null, errs)
-            },
+            { sources, errs -> XdkLibraries.support.compileModule(sources, null, errs) },
         )
 
         constructor() :
             this(
-                { source, repository, errors ->
-                    XdkLibraries.configure()
-                    EmbeddingSupport.instance().compileModule(source, repository, errors)
-                },
-                { sources, repository, errors ->
-                    XdkLibraries.configure()
-                    EmbeddingSupport.instance().compileModule(sources, repository, errors)
-                },
+                { source, repository, errors -> XdkLibraries.support.compileModule(source, repository, errors) },
+                { sources, repository, errors -> XdkLibraries.support.compileModule(sources, repository, errors) },
                 ::analyzeIncomplete,
             )
 
@@ -637,7 +638,20 @@ class XdkAdapter
                     MAX_BUILD_ATTEMPTS,
                 )
             }
-            return XdkBuild.cancelled(folder)
+            // the build says why it stopped, which no one cancelled, and not only the log
+            return XdkBuild.cancelled(folder).copy(
+                diagnostics =
+                    listOf(
+                        Diagnostic(
+                            Location(scope, 0, 0, 0, 0),
+                            Diagnostic.Severity.ERROR,
+                            "The build stopped: its modules' files changed on disk while it compiled, each of the " +
+                                "$MAX_BUILD_ATTEMPTS times it compiled them",
+                            Diagnostic.Codes.BUILD_INPUTS_CHANGED,
+                            Diagnostic.SOURCE,
+                        ),
+                    ),
+            )
         }
 
         /**
@@ -657,8 +671,8 @@ class XdkAdapter
         ): XdkBuildResult? {
             val compile = Request(scope, scope, snapshot, inputs, graph, null, queueTrace, {}, buildCancelled = cancelled)
             return try {
-                val (_, modules) =
-                    compileClosure(compile, order, { !rebuild }) { module, analysis, reused, sources ->
+                val modules =
+                    buildClosure(compile, order, { !rebuild }) { module, analysis, reused, sources ->
                         XdkBuildModule(
                             module,
                             analysis.artifact?.takeIf { analysis.succeeded },
@@ -2198,29 +2212,7 @@ class XdkAdapter
             reusable: (XdkSourceModule) -> Boolean,
             keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
         ): Pair<ModuleAnalysis, List<T>> {
-            val captured =
-                reading(
-                    request,
-                    { reads ->
-                        reads.entries
-                            .firstOrNull { it.key.uri == request.scope }
-                            ?.value
-                            ?.getOrNull()
-                            ?.inputs
-                    },
-                ) {
-                    order.associateWith { module ->
-                        try {
-                            Result.success(
-                                XdkSources.capture(module.root, request.overlays, module.resourceFiles) {
-                                    isStale(request)
-                                },
-                            )
-                        } catch (failure: IOException) {
-                            Result.failure(failure)
-                        }
-                    }
-                }
+            val captured = captureClosure(request, order)
             // A source-owned module must never fall back to an older host-supplied binary.
             val start = Closure<T>(request.dependencies.modules.filterKeys { it !in request.project.modules }, emptyList(), null)
             val done =
@@ -2237,6 +2229,208 @@ class XdkAdapter
             return checkNotNull(done.last) { "An empty closure has no module to compile" } to done.kept
         }
 
+        /** Captures the sources of every module of [order], a closure, before any of it compiles. */
+        private fun captureClosure(
+            request: Request,
+            order: List<XdkSourceModule>,
+        ): Map<XdkSourceModule, Result<XdkSources>> =
+            reading(
+                request,
+                { reads ->
+                    reads.entries
+                        .firstOrNull { it.key.uri == request.scope }
+                        ?.value
+                        ?.getOrNull()
+                        ?.inputs
+                },
+            ) {
+                order.associateWith { module ->
+                    try {
+                        Result.success(
+                            XdkSources.capture(module.root, request.overlays, module.resourceFiles) {
+                                isStale(request)
+                            },
+                        )
+                    } catch (failure: IOException) {
+                        Result.failure(failure)
+                    }
+                }
+            }
+
+        /**
+         * Compiles [order], a dependency-ordered closure, for an embedded build, as [compileClosure] does for an editor's
+         * compile, but in one call of the embedding's module-set compile: each module compiles against what the modules
+         * before it compiled to, in memory, and the embedding orders them by their imports. The server still decides each
+         * module's turn as [compileInClosure] does: a module that lacks a declared dependency is skipped, one whose
+         * sources and dependency revisions match an earlier compile is answered from it when [reusable] allows, and every
+         * outcome is recorded for later reuse. A module whose sources cannot be read is not in the set; it reports why.
+         *
+         * @return what [keep] took of each module, in [order]
+         */
+        private fun <T> buildClosure(
+            request: Request,
+            order: List<XdkSourceModule>,
+            reusable: (XdkSourceModule) -> Boolean,
+            keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
+        ): List<T> {
+            val captured = captureClosure(request, order)
+            // A source-owned module must never fall back to an older host-supplied binary.
+            var artifacts = request.dependencies.modules.filterKeys { it !in request.project.modules }
+            // the binary dependencies, which every module of the set sees, as each of them would in a compile of its own
+            val binaryNames = artifacts.keys.toSet()
+            val kept = HashMap<String, T>()
+            val turns = IdentityHashMap<ModuleSet.SourceModule, BuildTurn>()
+            val sourceModules =
+                order.mapNotNull { module ->
+                    captured.getValue(module).getOrNull()?.let { sources ->
+                        val heard = ErrorList()
+                        val errs = ErrorListener.cancellable(heard) { isStale(request) }
+                        // the call asks for a fresh replay of the captured sources, which it owns and drops with the module's
+                        // group; the server keeps the captured sources, from which it answers, and the compilation it is handed
+                        // each module sees its configured closure and the binary dependencies, as Gradle's build of it does
+                        val visible = request.project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name } + binaryNames
+                        ModuleSet.SourceModule({ sources.freshCompilationInput() }, errs, ModuleSet.Visibility.only(visible)).also {
+                            turns[it] = BuildTurn(module, sources, heard)
+                        }
+                    }
+                }
+
+            fun finish(
+                step: ClosureStep,
+                analysis: ModuleAnalysis,
+                reused: Boolean,
+            ) {
+                recordStep(request, step, analysis)
+                analysis.artifact?.let { artifacts = artifacts + (step.module.name to it) }
+                kept[step.module.name] = keep(step.module, analysis, reused, step.sources)
+            }
+            // the binary dependencies, which every module of the set may import, as each of them would in a compile of its own
+            val binaries = XdkDependencies(artifacts.values.toList()).open()
+            val build =
+                compiler.compileSet(
+                    request.scope,
+                    ModuleSet(sourceModules, binaries.repository, ModuleSet.Options.DEFAULT),
+                    object : ModuleSet.Planner {
+                        override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan {
+                            if (isStale(request)) throw CancellationException()
+                            val state = turns.getValue(turn.sourceModule())
+                            val step = closureStep(request, state.module, Result.success(state.sources), artifacts, reusable)
+                            state.step = step
+                            state.started = System.nanoTime()
+                            state.heapBefore = heapInUse()
+                            return when {
+                                step.missing.isNotEmpty() -> ModuleSet.Plan.SKIP
+
+                                step.cached != null ->
+                                    step.cached.artifact?.let { ModuleSet.Plan.reuse(it.bytes()) }
+                                        ?: ModuleSet.Plan.SKIP
+
+                                else -> ModuleSet.Plan.COMPILE
+                            }
+                        }
+
+                        override fun finished(done: ModuleSet.Done) {
+                            val state = turns.getValue(done.outcome().sourceModule())
+                            // a module that the embedding skipped for a failed dependency was never planned
+                            val step = state.step ?: closureStep(request, state.module, Result.success(state.sources), artifacts, reusable)
+                            val analysis = builtAnalysis(request, state, step, done)
+                            finish(step, analysis, done.outcome().status() == ModuleSetBuild.Status.REUSED)
+                        }
+                    },
+                )
+            // the server keeps no module where the embedding has none
+            build.outcomes().forEach { outcome ->
+                val module = turns.getValue(outcome.sourceModule()).module
+                check(outcome.status().hasModule() || module.name !in artifacts) {
+                    "The embedded build kept an artifact of ${module.name}, which ended ${outcome.status()}"
+                }
+            }
+            // the modules whose sources could not be read, which need nothing that was compiled
+            order.filter { it.name !in kept }.forEach { module ->
+                val step = closureStep(request, module, captured.getValue(module), artifacts, reusable)
+                finish(step, checkNotNull(uncompiledAnalysis(step)) { "${module.name} was neither built nor unreadable" }, false)
+            }
+            return order.map { kept.getValue(it.name) }
+        }
+
+        /**
+         * The analysis of a module of an embedded build, as the embedding's outcome in [done] says, never an earlier
+         * compile's in place of what the embedding did: what it compiled or failed to compile, the earlier compile it
+         * reused, the dependencies whose failure skipped it, or the server's own skip of [step]. Each module sees only its
+         * configured closure and the binary dependencies there, which its source module says, so an import that its
+         * configuration does not declare fails as Gradle's build does, and nothing it links is outside its reuse key.
+         */
+        private fun builtAnalysis(
+            request: Request,
+            turn: BuildTurn,
+            step: ClosureStep,
+            done: ModuleSet.Done,
+        ): ModuleAnalysis {
+            val outcome = done.outcome()
+            return when (outcome.status()) {
+                ModuleSetBuild.Status.COMPILED, ModuleSetBuild.Status.FAILED -> {
+                    val built = checkNotNull(done.compilation()) { "The embedding compiled ${turn.module.name} without its compilation" }
+                    analyzeCompiled(
+                        request,
+                        step.uri,
+                        turn.sources,
+                        step.inputs,
+                        turn.module.name,
+                        // the listener the compile logged to, which the semantic views' phase logs to as well, and the
+                        // file the embedding wrote the module to, which is the artifact
+                        Compiled(
+                            built,
+                            turn.heard,
+                            done.errs(),
+                            step.inputs.open(),
+                            turn.started,
+                            turn.heapBefore,
+                            outcome.file()?.bytes(),
+                        ),
+                    )
+                }
+
+                ModuleSetBuild.Status.REUSED ->
+                    checkNotNull(
+                        uncompiledAnalysis(step),
+                    ) { "${turn.module.name} was reused without its earlier compile" }
+
+                // its listener asks to stop only once the request is stale
+                ModuleSetBuild.Status.CANCELLED -> throw CancellationException()
+
+                ModuleSetBuild.Status.SKIPPED -> {
+                    val failed = outcome.failedDependencies()
+                    when {
+                        // the server's own skip, from its plan: a lacking dependency, or an earlier compile's failure
+                        failed.isEmpty() -> checkNotNull(uncompiledAnalysis(step)) { "${turn.module.name} was skipped unplanned" }
+
+                        else -> {
+                            val unavailable = step.missing.ifEmpty { failed.toList() }
+                            unavailableProjectModule(
+                                step.uri,
+                                step.inputs,
+                                Diagnostic.Codes.DEPENDENCY_FAILED,
+                                "Dependencies unavailable: ${unavailable.joinToString()}",
+                                turn.sources.documentUris,
+                                structure = turn.sources,
+                            )
+                        }
+                    }
+                }
+            }
+        }
+
+        /** A module's turn in an embedded build: its sources, the diagnostics heard of it, and what its turn found. */
+        private class BuildTurn(
+            val module: XdkSourceModule,
+            val sources: XdkSources,
+            val heard: ErrorList,
+        ) {
+            var step: ClosureStep? = null
+            var started = 0L
+            var heapBefore = 0L
+        }
+
         /** A closure compiled so far: the artifacts its next modules compile against, what was kept, the last analysis. */
         private data class Closure<T>(
             val artifacts: Map<String, XdkDependency>,
@@ -2257,6 +2451,35 @@ class XdkAdapter
             artifacts: Map<String, XdkDependency>,
             reusable: (XdkSourceModule) -> Boolean,
         ): Pair<ModuleAnalysis, Boolean> {
+            val step = closureStep(request, module, captured, artifacts, reusable)
+            val analysis = uncompiledAnalysis(step) ?: compileOne(request, step.uri, step.sources, step.inputs, module.name)
+            recordStep(request, step, analysis)
+            return analysis to (step.cached != null)
+        }
+
+        /**
+         * Where [module]'s turn in a closure starts: its sources' URI, the closure's [artifacts] it compiles against, the
+         * declared dependencies it lacks, and the earlier compile of the same inputs that may answer it.
+         */
+        private class ClosureStep(
+            val module: XdkSourceModule,
+            val uri: String,
+            val captured: Result<XdkSources>,
+            val inputs: XdkDependencies,
+            val missing: List<String>,
+            val key: BuildKey?,
+            val cached: CachedBuild?,
+        ) {
+            val sources: XdkSources? get() = captured.getOrNull()
+        }
+
+        private fun closureStep(
+            request: Request,
+            module: XdkSourceModule,
+            captured: Result<XdkSources>,
+            artifacts: Map<String, XdkDependency>,
+            reusable: (XdkSourceModule) -> Boolean,
+        ): ClosureStep {
             val closure = request.project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name }
             val inputs =
                 XdkDependencies(
@@ -2274,57 +2497,69 @@ class XdkAdapter
                 builds[module.name]?.takeIf {
                     key != null && it.key == key && reusable(module)
                 }
-            val analysis =
-                when {
-                    sources == null -> {
-                        val reason = captured.exceptionOrNull()?.message
-                        unavailableProjectModule(
-                            uri,
-                            inputs,
-                            Diagnostic.Codes.SOURCE_UNAVAILABLE,
-                            "Cannot read source for ${module.name}: $reason",
-                        )
-                    }
+            return ClosureStep(module, uri, captured, inputs, missing, key, cached)
+        }
 
-                    missing.isNotEmpty() -> {
-                        unavailableProjectModule(
-                            uri,
-                            inputs,
-                            Diagnostic.Codes.DEPENDENCY_FAILED,
-                            "Dependencies unavailable: ${missing.joinToString()}",
-                            sources.documentUris,
-                            structure = sources,
-                        )
-                    }
+        /** The analysis of a [step] that compiles nothing: unreadable sources, a lacking dependency, or a matching earlier compile; else null. */
+        private fun uncompiledAnalysis(step: ClosureStep): ModuleAnalysis? {
+            val sources = step.sources
+            return when {
+                sources == null -> {
+                    val reason = step.captured.exceptionOrNull()?.message
+                    unavailableProjectModule(
+                        step.uri,
+                        step.inputs,
+                        Diagnostic.Codes.SOURCE_UNAVAILABLE,
+                        "Cannot read source for ${step.module.name}: $reason",
+                    )
+                }
 
-                    cached != null -> {
-                        ModuleAnalysis(
-                            documents = emptyMap(),
-                            diagnostics = cached.diagnostics,
-                            dependencies = emptySet(),
-                            succeeded = cached.artifact != null,
-                            dependencySources = emptyMap(),
-                            inputs = inputs,
-                            artifact = cached.artifact,
-                            documentUris = cached.documentUris,
-                        )
-                    }
+                step.missing.isNotEmpty() -> {
+                    unavailableProjectModule(
+                        step.uri,
+                        step.inputs,
+                        Diagnostic.Codes.DEPENDENCY_FAILED,
+                        "Dependencies unavailable: ${step.missing.joinToString()}",
+                        sources.documentUris,
+                        structure = sources,
+                    )
+                }
 
-                    else -> compileOne(request, uri, sources, inputs, module.name)
+                step.cached != null -> {
+                    ModuleAnalysis(
+                        documents = emptyMap(),
+                        diagnostics = step.cached.diagnostics,
+                        dependencies = emptySet(),
+                        succeeded = step.cached.artifact != null,
+                        dependencySources = emptyMap(),
+                        inputs = step.inputs,
+                        artifact = step.cached.artifact,
+                        documentUris = step.cached.documentUris,
+                    )
                 }
+
+                else -> null
+            }
+        }
+
+        /** Records the outcome of [step] for later reuse, unless the request is stale. */
+        private fun recordStep(
+            request: Request,
+            step: ClosureStep,
+            analysis: ModuleAnalysis,
+        ) {
             synchronized(lifecycle) {
                 if (isStale(request)) throw CancellationException()
-                if (key != null) {
-                    builds[module.name] =
+                if (step.key != null) {
+                    builds[step.module.name] =
                         CachedBuild(
-                            key,
+                            step.key,
                             analysis.artifact,
                             analysis.diagnostics,
                             analysis.documentUris,
                         )
                 }
             }
-            return analysis to (cached != null)
         }
 
         /**
@@ -2386,13 +2621,54 @@ class XdkAdapter
                 } else {
                     compiler.compileTree(sources.freshCompilationInput(), dependencies.repository, errs)
                 }
+            return analyzeCompiled(
+                request,
+                uri,
+                sources,
+                inputs,
+                moduleName,
+                Compiled(compilation, heard, errs, dependencies, started, heapBefore),
+            )
+        }
+
+        /**
+         * What one module's compile produced, with what its analysis needs: the diagnostics heard, the listener that heard
+         * them, the dependencies opened for it, when and at what heap it started, and for a module of an embedded build that
+         * compiled, the bytes the build wrote it to.
+         */
+        private class Compiled(
+            val compilation: EmbeddingSupport.Compilation,
+            val heard: ErrorList,
+            val errs: ErrorListener,
+            val dependencies: XdkDependencies.Open,
+            val started: Long,
+            val heapBefore: Long,
+            val emitted: ByteArray? = null,
+        )
+
+        /** Copy all source views of a module's [compiled] compile on the single worker, as [compileOne] does once it compiled. */
+        private fun analyzeCompiled(
+            request: Request,
+            uri: String,
+            sources: XdkSources?,
+            inputs: XdkDependencies,
+            moduleName: String?,
+            compiled: Compiled,
+        ): ModuleAnalysis {
+            val compilation = compiled.compilation
+            val heard = compiled.heard
+            val errs = compiled.errs
+            val dependencies = compiled.dependencies
+            val started = compiled.started
+            val heapBefore = compiled.heapBefore
+            val source = Source(request.overlays[uri].orEmpty(), uri)
             if (isStale(request)) throw CancellationException()
             if (sources != null && !sources.resourcesCurrent { isStale(request) }) {
                 throw CancellationException()
             }
             val footprint =
                 ExecutionTrace.api("EmbeddingSupport.footprint", request.uri) {
-                    EmbeddingSupport.instance().footprint(compilation)
+                    XdkLibraries.support.footprint(compilation)
                 }
             logger.info(
                 "compile: scope={} in {}, heap {} -> {} [{}]",
@@ -2413,6 +2689,7 @@ class XdkAdapter
                     errs,
                     navigation = moduleName != null && !library,
                     library = library,
+                    emitted = compiled.emitted,
                 )
             val navigation = semantics.navigation
             val views = semantics.models
@@ -3772,8 +4049,7 @@ class XdkAdapter
                 repository: ModuleRepository?,
                 errors: ErrorListener,
             ): EmbeddingSupport.PartialAnalysis {
-                XdkLibraries.configure()
-                val support = EmbeddingSupport.instance()
+                val support = XdkLibraries.support
                 return if (sources == null) {
                     support.analyzeIncomplete(source, cursor, repository, errors)
                 } else {
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkDependency.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkDependency.kt
index bcc58ffb98..4db727f0e2 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkDependency.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkDependency.kt
@@ -194,13 +194,18 @@ class XdkDependency
                 return XdkDependency(file.module.name, owned, emptyMap())
             }
 
+            /**
+             * The artifact of a successful [compilation]: the bytes that an embedded build wrote its module to, its [emitted]
+             * file, or else its module, written now.
+             */
             internal fun capture(
                 compilation: EmbeddingSupport.Compilation,
                 locations: Map<IdentityConstant, SemanticModel.SourceLocation>,
                 parameters: Map<IdentityConstant, Map<String, SemanticModel.Range>>,
+                emitted: ByteArray? = null,
             ): XdkDependency {
                 val artifact =
-                    ByteArrayOutputStream()
+                    emitted ?: ByteArrayOutputStream()
                         .also {
                             ExecutionTrace.api("FileStructure.writeTo") {
                                 compilation.file().writeTo(it)
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkLibraries.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkLibraries.kt
index fa891b68fd..2cd196882d 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkLibraries.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkLibraries.kt
@@ -60,7 +60,13 @@ internal object XdkLibraries {
      */
     val moduleNames: Set<String> by lazy { immutableSet(bundle.repository.moduleNames) }
 
-    private val configured by lazy {
+    /**
+     * The embedding of the bundled libraries, which the server compiles and runs with: the process default, configured
+     * with the bundle, so that one object, and its one compilation at a time, stands for the bundle's repository, as the
+     * code and the tests that still ask for [EmbeddingSupport.instance] compile through it too. It lasts as long as the
+     * server; it becomes an instance of its own over the bundle once those have moved to it.
+     */
+    val support: EmbeddingSupport by lazy {
         ExecutionTrace.api("EmbeddingSupport.configure") {
             EmbeddingSupport.instance().configure(bundle.repository, null)
         }
@@ -228,8 +234,9 @@ internal object XdkLibraries {
 
     internal fun revision(name: String): String = bundle.revisions.getValue(name)
 
+    /** Reads the bundle and configures [support], the process default, with it, or fails if the bundle cannot be read. */
     fun configure() {
-        configured
+        support
     }
 
     private fun resource(name: String) =
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkProjectQueries.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkProjectQueries.kt
index fa14b793f2..8b909c039d 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkProjectQueries.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/adapter/xdk/XdkProjectQueries.kt
@@ -1927,8 +1927,7 @@ internal class XdkProjectQueries(
                                         "EmbeddingSupport.analyzeDeclarations(tree)",
                                         module.uri,
                                     ) {
-                                        EmbeddingSupport
-                                            .instance()
+                                        XdkLibraries.support
                                             .analyzeDeclarations(
                                                 XdkSources.replay(
                                                     originalRoot,
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/model/Diagnostic.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/model/Diagnostic.kt
index 673e79c8d7..d3cc3c47c9 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/model/Diagnostic.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/model/Diagnostic.kt
@@ -53,6 +53,9 @@ data class Diagnostic(
 
         /** The editor sent changes the server could not apply, so its text no longer matches the editor's. */
         const val DOCUMENT_OUT_OF_SYNC = "DOCUMENT-OUT-OF-SYNC"
+
+        /** An embedded build stopped: its modules' files changed on disk while it compiled, every time it tried. */
+        const val BUILD_INPUTS_CHANGED = "BUILD-INPUTS-CHANGED"
     }
 
     companion object {
diff --git a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/run/RunWorker.kt b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/run/RunWorker.kt
index f8c182a225..80ee60e294 100644
--- a/lang/lsp-server/src/main/kotlin/org/xvm/lsp/run/RunWorker.kt
+++ b/lang/lsp-server/src/main/kotlin/org/xvm/lsp/run/RunWorker.kt
@@ -171,7 +171,7 @@ object RunWorker {
                         command["setup"]?.let(DebugProtocol::setup)?.let {
                             debugger(id, repositories, it, output, command["onDemandMillis"]?.asLong)
                         }
-                    EmbeddingSupport.instance().runMethod(
+                    XdkLibraries.support.runMethod(
                         LinkedRepository(*repositories.toTypedArray()),
                         command["module"].asString,
                         null,
@@ -217,7 +217,7 @@ object RunWorker {
                         val kept =
                             Kept(
                                 poolThreads(),
-                                EmbeddingSupport.instance().registeredConsoles(),
+                                XdkLibraries.support.registeredConsoles(),
                                 active.size + inputs.size + debuggers.held(),
                             )
                         val stop = stopped.remove(id)
@@ -284,7 +284,7 @@ object RunWorker {
          * Threads of the runtime's own worker pool, which is fixed in size. Not those in its thread group: a thread that a
          * pool thread starts joins it, such as the JDK's for the debugger's time limits, which it starts when needed.
          */
-        private fun poolThreads(): Int = EmbeddingSupport.instance().poolThreads()
+        private fun poolThreads(): Int = XdkLibraries.support.poolThreads()
 
         /** Ends each run's input and closes the runs, waiting at most [limit] for them to end. */
         fun stopAll(limit: Duration) {
`````

## Appendix D: the test diff

`git diff 670e4e8e14 0aa8338631 -- javatools/src/test lang/lsp-server/src/test`

`````diff
diff --git a/javatools/src/test/java/org/xvm/api/EmbeddingApiCompatibilityTest.java b/javatools/src/test/java/org/xvm/api/EmbeddingApiCompatibilityTest.java
index c56a376edd..4f6254adcd 100644
--- a/javatools/src/test/java/org/xvm/api/EmbeddingApiCompatibilityTest.java
+++ b/javatools/src/test/java/org/xvm/api/EmbeddingApiCompatibilityTest.java
@@ -1,12 +1,18 @@
 package org.xvm.api;
 
+import java.io.File;
+
+import java.lang.reflect.Modifier;
+
+import java.net.URISyntaxException;
+
 import java.util.ArrayList;
 import java.util.List;
 import java.util.Map;
 
 import org.junit.jupiter.api.Test;
 
-import org.xvm.asm.ConstantPool;
+import org.xvm.asm.DirRepository;
 import org.xvm.asm.ErrorListener;
 import org.xvm.asm.FileStructure;
 
@@ -18,6 +24,7 @@ import org.xvm.compiler.ast.bindings.InvocationBinding;
 
 import static org.junit.jupiter.api.Assertions.assertEquals;
 import static org.junit.jupiter.api.Assertions.assertFalse;
+import static org.junit.jupiter.api.Assertions.assertNotNull;
 import static org.junit.jupiter.api.Assertions.assertNull;
 import static org.junit.jupiter.api.Assertions.assertSame;
 import static org.junit.jupiter.api.Assertions.assertThrows;
@@ -148,14 +155,19 @@ public class EmbeddingApiCompatibilityTest {
 
     @Test
     @SuppressWarnings("deprecation")
-    public void oldPoolNameDelegatesToExplicitRuntimeInitialization() {
-        var pool = new FileStructure("Compatibility").getConstantPool();
-        var support = new EmbeddingSupport() {
-            @Override
-            public ConstantPool ensureRuntimePool() {
-                return pool;
-            }
-        };
-        assertSame(pool, support.getConstantPool());
+    public void oldPoolNameDelegatesToExplicitRuntimeInitialization() throws URISyntaxException {
+        var modules = EmbeddingApiCompatibilityTest.class.getResource("/xdk-modules");
+        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
+        // the old name starts the runtime and answers its pool, as the new one does; closing the
+        // instance releases the runtime, which only one instance in a JVM may have
+        try (var support = new EmbeddingSupport(new DirRepository(new File(modules.toURI()), true))) {
+            var pool = support.getConstantPool();
+            assertSame(support.ensureRuntimePool(), pool);
+        }
+    }
+
+    @Test
+    public void embeddingSupportIsFinal() {
+        assertTrue(Modifier.isFinal(EmbeddingSupport.class.getModifiers()));
     }
 }
diff --git a/javatools/src/test/java/org/xvm/api/EmbeddingInstancesTest.java b/javatools/src/test/java/org/xvm/api/EmbeddingInstancesTest.java
new file mode 100644
index 0000000000..6b3a30715f
--- /dev/null
+++ b/javatools/src/test/java/org/xvm/api/EmbeddingInstancesTest.java
@@ -0,0 +1,506 @@
+package org.xvm.api;
+
+import static org.junit.jupiter.api.Assertions.assertArrayEquals;
+import static org.junit.jupiter.api.Assertions.assertEquals;
+import static org.junit.jupiter.api.Assertions.assertFalse;
+import static org.junit.jupiter.api.Assertions.assertNotNull;
+import static org.junit.jupiter.api.Assertions.assertThrows;
+import static org.junit.jupiter.api.Assertions.assertTrue;
+
+import java.io.ByteArrayOutputStream;
+import java.io.File;
+import java.io.IOException;
+import java.io.PrintWriter;
+import java.io.UncheckedIOException;
+import java.io.Writer;
+
+import java.lang.management.ManagementFactory;
+
+import java.net.URISyntaxException;
+
+import java.nio.file.Files;
+import java.nio.file.Path;
+
+import java.util.ArrayList;
+import java.util.List;
+import java.util.concurrent.Callable;
+import java.util.concurrent.CopyOnWriteArrayList;
+import java.util.concurrent.CountDownLatch;
+import java.util.concurrent.CyclicBarrier;
+import java.util.concurrent.Executors;
+import java.util.concurrent.Future;
+import java.util.concurrent.atomic.AtomicBoolean;
+import java.util.concurrent.atomic.AtomicReference;
+
+import java.util.stream.Stream;
+
+import org.junit.jupiter.api.Test;
+import org.junit.jupiter.api.io.TempDir;
+
+import org.xvm.api.EmbeddingSupport.ConsoleInput;
+import org.xvm.api.EmbeddingSupport.Control;
+import org.xvm.api.EmbeddingSupport.EntryPoint;
+
+import org.xvm.asm.DirRepository;
+import org.xvm.asm.ErrorList;
+import org.xvm.asm.ErrorListener;
+import org.xvm.asm.ErrorListener.ErrorInfo;
+import org.xvm.asm.ModuleStructure;
+
+import org.xvm.compiler.InstantRepository;
+
+import org.xvm.testing.Await;
+import org.xvm.testing.Watchdog;
+
+/**
+ * Two EmbeddingSupport instances in one JVM, each over its own copy of the built libraries, one of
+ * the copies changed, compile at the same time without seeing each other: each compiles what its
+ * own libraries allow, refuses what only the other's allow, and compiles to the same bytes as it
+ * does alone. The change replaces {@code json.xtclang.org} in one copy with a module of that name
+ * that has another API.
+ */
+class EmbeddingInstancesTest {
+    private static final String CHANGED_JSON = """
+            module json.xtclang.org {
+                String marker() = "changed";
+            }
+            """;
+
+    /**
+     * Compiles against the built json, and not against the changed one, which has no Printer.
+     */
+    private static final String PRINTS = """
+            module Prints {
+                package json import json.xtclang.org;
+
+                String run() = json.Printer.DEFAULT.render("text");
+            }
+            """;
+
+    /**
+     * Compiles against the changed json, and not against the built one, which has no marker.
+     */
+    private static final String MARKS = """
+            module Marks {
+                package json import json.xtclang.org;
+
+                String run() = json.marker();
+            }
+            """;
+
+    /**
+     * A run that never ends on its own, once it has said that it started.
+     */
+    private static final String SPINS = """
+            module Spins {
+                service Spinner {
+                    Int spins;
+
+                    void spin() {
+                        for (Int count = 0; count >= 0; ++count) {
+                            ++spins;
+                        }
+                    }
+                }
+
+                void run() {
+                    @Inject Console console;
+                    console.print("started");
+                    new Spinner().spin();
+                }
+            }
+            """;
+
+    private static final int ROUNDS = 6;
+
+    @TempDir
+    Path work;
+
+    @Test
+    void instancesWithDifferentCoreRepositoriesCompileAtTheSameTimeWithoutInterfering() throws Exception {
+        var built    = modules();
+        var original = copy(built, work.resolve("original"));
+        var changed  = copy(built, work.resolve("changed"));
+        try (var builder = new EmbeddingSupport(new DirRepository(built, true))) {
+            var errs = new ErrorList(25);
+            var json = builder.compile(CHANGED_JSON, null, errs);
+            assertNotNull(json, errs::toString);
+            json.getFileStructure().writeTo(changed.resolve("json.xtc").toFile());
+        }
+
+        try (var first  = new EmbeddingSupport(new DirRepository(original.toFile(), true));
+             var second = new EmbeddingSupport(new DirRepository(changed.toFile(), true))) {
+            // alone: each instance compiles what its own libraries allow, and refuses the other's
+            byte[] prints = compiled(first, "Prints", PRINTS);
+            byte[] marks  = compiled(second, "Marks", MARKS);
+            assertFalse(compiles(first, "Marks", MARKS));
+            assertFalse(compiles(second, "Prints", PRINTS));
+
+            // together: the same, round after round, each round started on both threads at once
+            var start = new CyclicBarrier(2);
+            try (var threads = Executors.newFixedThreadPool(2)) {
+                var tasks = List.<Callable<Void>>of(
+                        () -> rounds(start, first, "Prints", PRINTS, prints, "Marks", MARKS),
+                        () -> rounds(start, second, "Marks", MARKS, marks, "Prints", PRINTS));
+                var futures = new ArrayList<Future<Void>>();
+                tasks.forEach(task -> futures.add(threads.submit(task)));
+                for (var future : futures) {
+                    Await.get(future, "an instance's compiles");
+                }
+            }
+        }
+    }
+
+    /**
+     * Compile, round after round, a module that the instance's libraries allow, which must give the
+     * same bytes as alone, and one that only the other instance's allow, which must fail.
+     */
+    private static Void rounds(CyclicBarrier start, EmbeddingSupport support, String name, String source,
+                        byte[] expected, String otherName, String otherSource) throws Exception {
+        for (int round = 0; round < ROUNDS; ++round) {
+            Await.await(start, "the other instance's round");
+            assertArrayEquals(expected, compiled(support, name, source), name + " in round " + round);
+            assertFalse(compiles(support, otherName, otherSource), otherName + " in round " + round);
+        }
+        return null;
+    }
+
+    private static byte[] compiled(EmbeddingSupport support, String name, String source) throws IOException {
+        var errs   = new ErrorList(25);
+        var module = support.compile(source, null, errs);
+        assertNotNull(module, () -> name + ": " + errs);
+        var out = new ByteArrayOutputStream();
+        module.getFileStructure().writeTo(out);
+        return out.toByteArray();
+    }
+
+    private static boolean compiles(EmbeddingSupport support, String name, String source) {
+        var errs   = new ErrorList(25);
+        var module = support.compile(source, null, errs);
+        assertEquals(module != null, !errs.hasSeriousErrors(), () -> name + ": " + errs);
+        return module != null;
+    }
+
+    @Test
+    void aClosedInstanceRefusesToCompileAndTheDefaultCannotBeClosed() throws URISyntaxException {
+        var support = new EmbeddingSupport(new DirRepository(modules(), true));
+        support.close();
+        support.close();
+        assertTrue(support.isClosed());
+        assertThrows(IllegalStateException.class, () -> support.compile(PRINTS, null, new ErrorList(25)));
+        assertThrows(IllegalStateException.class, support::ensureConnector);
+        assertThrows(UnsupportedOperationException.class, () -> EmbeddingSupport.instance().close());
+    }
+
+    @Test
+    void anInstanceForAModulePathCompilesAsOneForItsRepository() throws URISyntaxException, IOException {
+        try (var forPath = EmbeddingSupport.forModulePath(List.of(modules()))) {
+            assertTrue(compiled(forPath, "Prints", PRINTS).length > 0);
+            assertThrows(IllegalStateException.class, () -> forPath.configure(new DirRepository(work.toFile(), true), null));
+        }
+        assertThrows(IllegalArgumentException.class, () -> EmbeddingSupport.forModulePath(List.of()));
+        assertThrows(IllegalArgumentException.class,
+                () -> EmbeddingSupport.forModulePath(List.of(new File(modules(), "missing"))));
+    }
+
+    @Test
+    void onlyOneInstanceRunsModulesUntilItIsClosedAndAskingAboutARuntimeStartsNone() throws Exception {
+        var repo = new DirRepository(modules(), true);
+        try (var idle = new EmbeddingSupport(repo)) {
+            // asking about a runtime that the instance never started starts none, so claims nothing
+            assertEquals(0, idle.registeredConsoles());
+            assertEquals(0, idle.poolThreads());
+            try (var running = new EmbeddingSupport(repo)) {
+                running.ensureConnector();
+                var refused = assertThrows(IllegalStateException.class, idle::ensureConnector);
+                assertTrue(refused.getMessage().contains("runs modules in this JVM"), refused::getMessage);
+            }
+            // closing the one that runs lets another start its interpreter
+            assertNotNull(idle.ensureConnector());
+        }
+    }
+
+    @Test
+    void ofTwoInstancesThatStartTheirInterpretersAtOnceOneStartsAndTheOtherIsRefused() throws Exception {
+        var repo  = new DirRepository(modules(), true);
+        var start = new CyclicBarrier(2);
+        try (var first   = new EmbeddingSupport(repo);
+             var second  = new EmbeddingSupport(repo);
+             var threads = Executors.newFixedThreadPool(2)) {
+            var futures = Stream.of(first, second)
+                    .map(support -> threads.submit(() -> {
+                        Await.await(start, "the other instance's start");
+                        try {
+                            return support.ensureConnector() != null;
+                        } catch (IllegalStateException e) {
+                            return false;
+                        }
+                    }))
+                    .toList();
+            int started = 0;
+            for (var future : futures) {
+                started += Await.get(future, "an instance's start") ? 1 : 0;
+            }
+            assertEquals(1, started);
+        }
+    }
+
+    @Test
+    void closingAnInstanceStopsItsRunThatIsStillGoingBeforeItsRuntimeEnds() throws Exception {
+        var repo    = new DirRepository(modules(), true);
+        var support = new EmbeddingSupport(repo);
+        var started = new CountDownLatch(1);
+        var errs    = new ErrorList(25);
+        var control = support.run(spins(support), console(started), null, null, errs);
+        assertNotNull(control, errs::toString);
+        assertTrue(Await.await(started, "the run's start"));
+
+        Await.run("the instance's close", support::close);
+        assertFalse(control.running());
+        Await.run("the run's end", control::join);
+        // its runtime is gone: another instance may run
+        try (var next = new EmbeddingSupport(repo)) {
+            assertNotNull(next.ensureConnector());
+        }
+    }
+
+    @Test
+    void aCloseThatComesWhileARunStartsWaitsForTheRunAndThenStopsIt() throws Exception {
+        var support = new EmbeddingSupport(new DirRepository(modules(), true));
+        var module  = spins(support);
+        var heard   = new CopyOnWriteArrayList<ErrorInfo>();
+        var closing = new CopyOnWriteArrayList<Thread>();
+        // the run's start warns, while it starts, that run() takes no arguments: the close comes then,
+        // on another thread, and the start goes on once that close waits, or is done
+        ErrorListener errs = ErrorListener.collecting(err -> {
+            heard.add(err);
+            if (err.getCode().equals(EmbeddingSupport.WARN_ARGUMENTS_IGNORED)) {
+                var close = new Thread(support::close, "close");
+                closing.add(close);
+                close.start();
+                Await.until(() -> close.getState() == Thread.State.BLOCKED || close.getState() == Thread.State.TERMINATED,
+                        "the close's wait");
+            }
+        });
+        Control control = Await.call("the run's start", () -> support.runMethod(new InstantRepository(module),
+                module.getName(), null, new EntryPoint("run", List.of("ignored")), console(new CountDownLatch(1)),
+                ConsoleInput.NONE, null, errs));
+
+        assertNotNull(control, heard::toString);
+        assertTrue(heard.stream().noneMatch(err -> err.getCode().equals(EmbeddingSupport.ERR_CREATE_APP_CONTAINER)),
+                heard::toString);
+        Await.join(closing.getFirst(), "the close");
+        assertTrue(support.isClosed());
+        assertFalse(control.running());
+        assertThrows(IllegalStateException.class, () -> support.run(module, console(new CountDownLatch(1)), null, null, errs));
+    }
+
+    @Test
+    void aClosedInstanceRefusesConfigurationAndConfigurationNeedsARepository() throws URISyntaxException {
+        var repo   = new DirRepository(modules(), true);
+        var closed = new EmbeddingSupport(repo);
+        closed.close();
+        assertThrows(IllegalStateException.class, () -> closed.configure(repo, null));
+        assertThrows(NullPointerException.class, () -> new EmbeddingSupport().configure(null, null));
+    }
+
+    @Test
+    void anInstanceCompilesOneSetAtATimeAndItsCloseWaitsForTheCompileInProgress() throws Exception {
+        var support  = new EmbeddingSupport(new DirRepository(modules(), true));
+        var held     = new CountDownLatch(1);
+        var release  = new CountDownLatch(1);
+        var second   = new AtomicBoolean();
+        var heldSet  = set("Held");
+        var otherSet = set("Other");
+        try (var threads = Executors.newSingleThreadExecutor()) {
+            // the first compile holds the instance from its plan until it is released
+            var first = threads.submit(() -> support.compileModuleSet(heldSet, planning(() -> {
+                held.countDown();
+                Await.await(release, "the release of the held compile");
+            })));
+            assertTrue(Await.await(held, "the held compile"));
+
+            var other   = refusedOnceClosed(() -> support.compileModuleSet(otherSet, planning(() -> second.set(true))));
+            var closing = refusedOnceClosed(support::close);
+            Await.until(() -> second.get() || waits(other), "the second compile's wait");
+            assertFalse(second.get(), "the second compile ran while the first was in progress");
+            Await.until(() -> support.isClosed() || waits(closing), "the close's wait");
+            assertFalse(support.isClosed(), "the close returned while a compile was in progress");
+
+            release.countDown();
+            assertTrue(Await.get(first, "the held compile").succeeded());
+            Await.join(other, "the second compile");
+            Await.join(closing, "the close");
+            assertTrue(support.isClosed());
+        }
+    }
+
+    @Test
+    void instancesOverOneRepositoryObjectCompileOneAtATimeAlsoOnceOneOfThemIsClosed() throws Exception {
+        var repo = new DirRepository(modules(), true);
+        // the second is configured after it is made, as the default instance is
+        try (var first = new EmbeddingSupport(repo); var second = new EmbeddingSupport().configure(repo, null)) {
+            assertWaitsForTheHeldCompile(first, second);
+            first.close();
+            try (var third = new EmbeddingSupport(repo)) {
+                assertWaitsForTheHeldCompile(second, third);
+            }
+        }
+    }
+
+    /**
+     * Hold a compile of the first instance in its plan, and check that a compile of the second
+     * waits on a lock that the held compile holds, without planning anything, until the held one
+     * returns, and then compiles.
+     */
+    private void assertWaitsForTheHeldCompile(EmbeddingSupport first, EmbeddingSupport second) throws Exception {
+        var held     = new CountDownLatch(1);
+        var release  = new CountDownLatch(1);
+        var holder   = new AtomicReference<Thread>();
+        var waiter   = new AtomicReference<Thread>();
+        var planned  = new AtomicBoolean();
+        var heldSet  = set("Held");
+        var otherSet = set("Other");
+        try (var threads = Executors.newFixedThreadPool(2)) {
+            try {
+                var firstBuild = threads.submit(() -> first.compileModuleSet(heldSet, planning(() -> {
+                    holder.set(Thread.currentThread());
+                    held.countDown();
+                    Await.await(release, "the release of the held compile");
+                })));
+                assertTrue(Await.await(held, "the held compile"));
+
+                var secondBuild = threads.submit(() -> {
+                    waiter.set(Thread.currentThread());
+                    return second.compileModuleSet(otherSet, planning(() -> planned.set(true)));
+                });
+                Await.until(() -> planned.get() || secondBuild.isDone() || waitsOn(waiter.get(), holder.get()),
+                        "the second compile's wait");
+                assertFalse(planned.get() || secondBuild.isDone(), "the second compile ran while the first was in progress");
+
+                release.countDown();
+                assertTrue(Await.get(firstBuild, "the held compile").succeeded());
+                assertTrue(Await.get(secondBuild, "the second compile").succeeded());
+                assertTrue(planned.get());
+            } finally {
+                // a failed check must not leave the first compile held, which the pool's close waits for
+                release.countDown();
+            }
+        }
+    }
+
+    /**
+     * @return a thread that runs the action, which an instance that the test closed may refuse
+     */
+    private static Thread refusedOnceClosed(Runnable action) {
+        var thread = new Thread(() -> {
+            try {
+                action.run();
+            } catch (IllegalStateException e) {
+                // the close came first
+            }
+        });
+        thread.start();
+        return thread;
+    }
+
+    /**
+     * @return true if the thread waits on a lock
+     */
+    private static boolean waits(Thread thread) {
+        return thread.getState() == Thread.State.WAITING;
+    }
+
+    /**
+     * @return true if the thread, once there is one, waits on a lock that the holder holds
+     */
+    private static boolean waitsOn(Thread thread, Thread holder) {
+        if (thread == null) {
+            return false;
+        }
+        var info = ManagementFactory.getThreadMXBean().getThreadInfo(thread.threadId());
+        return info != null && info.getLockOwnerId() == holder.threadId();
+    }
+
+    /**
+     * @return a set of one module of that name, in a directory of its own
+     */
+    private ModuleSet set(String name) throws IOException {
+        var dir = Files.createDirectories(work.resolve("set").resolve(name));
+        var source = Files.writeString(dir.resolve(name + ".x"), "module " + name + " {}\n").toFile();
+        return new ModuleSet(List.of(ModuleSet.SourceModule.of(source, List.of(), new ErrorList(25))));
+    }
+
+    /**
+     * @return a planner that runs the action as it plans each module, and compiles it
+     */
+    private static ModuleSet.Planner planning(Watchdog.Action action) {
+        return new ModuleSet.Planner() {
+            @Override
+            public ModuleSet.Plan plan(ModuleSet.Turn turn) {
+                try {
+                    action.run();
+                } catch (Throwable e) {
+                    throw new IllegalStateException(e);
+                }
+                return ModuleSet.Plan.COMPILE;
+            }
+
+            @Override
+            public void finished(ModuleSet.Done done) {}
+        };
+    }
+
+    /**
+     * @return the module {@link #SPINS}, compiled by the instance
+     */
+    private static ModuleStructure spins(EmbeddingSupport support) {
+        var errs   = new ErrorList(25);
+        var module = support.compile(SPINS, null, errs);
+        assertNotNull(module, errs::toString);
+        return module;
+    }
+
+    /**
+     * @return a console that counts the latch down once the run has printed "started"
+     */
+    private static PrintWriter console(CountDownLatch started) {
+        return new PrintWriter(new Writer() {
+            private final StringBuilder text = new StringBuilder();
+
+            @Override
+            public synchronized void write(char[] chars, int offset, int length) {
+                text.append(chars, offset, length);
+                if (text.indexOf("started") >= 0) {
+                    started.countDown();
+                }
+            }
+
+            @Override
+            public void flush() {}
+
+            @Override
+            public void close() {}
+        }, true);
+    }
+
+    private static File modules() throws URISyntaxException {
+        var modules = EmbeddingInstancesTest.class.getResource("/xdk-modules");
+        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
+        return new File(modules.toURI());
+    }
+
+    private static Path copy(File from, Path to) throws IOException {
+        Files.createDirectories(to);
+        try (Stream<Path> files = Files.list(from.toPath())) {
+            files.forEach(file -> {
+                try {
+                    Files.copy(file, to.resolve(file.getFileName()));
+                } catch (IOException e) {
+                    throw new UncheckedIOException(e);
+                }
+            });
+        }
+        return to;
+    }
+}
diff --git a/javatools/src/test/java/org/xvm/api/EmbeddingRepositoryFailureTest.java b/javatools/src/test/java/org/xvm/api/EmbeddingRepositoryFailureTest.java
index ad156fbe47..94a18365be 100644
--- a/javatools/src/test/java/org/xvm/api/EmbeddingRepositoryFailureTest.java
+++ b/javatools/src/test/java/org/xvm/api/EmbeddingRepositoryFailureTest.java
@@ -70,13 +70,13 @@ class EmbeddingRepositoryFailureTest {
     }
 
     @Test
-    void moduleCompilerDoesNotAttributeAnUnreadableFileToAMissingModule() throws IOException {
+    void embeddingsStringCompileDoesNotAttributeAnUnreadableFileToAMissingModule() throws IOException {
         Path file = directory.resolve("broken.xtc");
         Files.writeString(file, "not a compiled module");
-        var compiler = new ModuleCompiler(new FileRepository(file.toFile(), true));
+        var support = new EmbeddingSupport().configure(new FileRepository(file.toFile(), true), null);
         var errors = new ErrorList();
 
-        assertNull(compiler.compile("module Test {}", null, errors));
+        assertNull(support.compile("module Test {}", null, errors));
         assertTrue(errors.hasSeriousErrors());
         assertTrue(output.toString(StandardCharsets.UTF_8).contains(file.toString()));
         assertFalse(errors.getErrors().stream().anyMatch(error -> error.getMessage().contains("broken.xtc")));
diff --git a/javatools/src/test/java/org/xvm/api/ErrorListenerBoundaryTest.java b/javatools/src/test/java/org/xvm/api/ErrorListenerBoundaryTest.java
index 77ce63126f..056943aae1 100644
--- a/javatools/src/test/java/org/xvm/api/ErrorListenerBoundaryTest.java
+++ b/javatools/src/test/java/org/xvm/api/ErrorListenerBoundaryTest.java
@@ -69,16 +69,6 @@ class ErrorListenerBoundaryTest {
                 .getMessage());
     }
 
-    @Test
-    void moduleCompilerRejectsMissingListenersBeforeCompilationOrFileAccess(@TempDir Path directory) {
-        var compiler = new ModuleCompiler(new BuildRepository());
-        assertEquals("errs", assertThrows(NullPointerException.class,
-                () -> compiler.compile("module Boundary {}", null, null)).getMessage());
-        assertEquals("errs", assertThrows(NullPointerException.class,
-                () -> compiler.compile(directory.resolve("missing.x").toFile(), null, null, null))
-                .getMessage());
-    }
-
     @Test
     void launcherRejectsMissingListenersBeforeDispatch() {
         var console = new Console() {};
diff --git a/javatools/src/test/java/org/xvm/api/ModuleSetTest.java b/javatools/src/test/java/org/xvm/api/ModuleSetTest.java
new file mode 100644
index 0000000000..06f4e2b28c
--- /dev/null
+++ b/javatools/src/test/java/org/xvm/api/ModuleSetTest.java
@@ -0,0 +1,1018 @@
+package org.xvm.api;
+
+import static org.junit.jupiter.api.Assertions.assertAll;
+import static org.junit.jupiter.api.Assertions.assertArrayEquals;
+import static org.junit.jupiter.api.Assertions.assertEquals;
+import static org.junit.jupiter.api.Assertions.assertFalse;
+import static org.junit.jupiter.api.Assertions.assertNotNull;
+import static org.junit.jupiter.api.Assertions.assertNotSame;
+import static org.junit.jupiter.api.Assertions.assertNull;
+import static org.junit.jupiter.api.Assertions.assertSame;
+import static org.junit.jupiter.api.Assertions.assertThrows;
+import static org.junit.jupiter.api.Assertions.assertTrue;
+
+import java.io.File;
+import java.io.IOException;
+
+import java.net.URISyntaxException;
+
+import java.nio.file.Files;
+import java.nio.file.Path;
+
+import java.time.Instant;
+
+import java.util.ArrayList;
+import java.util.Arrays;
+import java.util.HashMap;
+import java.util.LinkedHashMap;
+import java.util.List;
+import java.util.Map;
+import java.util.Set;
+
+import java.util.concurrent.atomic.AtomicInteger;
+import java.util.concurrent.atomic.AtomicReference;
+
+import org.junit.jupiter.api.BeforeEach;
+import org.junit.jupiter.api.Test;
+import org.junit.jupiter.api.io.TempDir;
+
+import org.xvm.api.EmbeddingSupport.Compilation;
+import org.xvm.api.ModuleSet.Plan;
+import org.xvm.api.ModuleSet.SourceModule;
+import org.xvm.api.ModuleSetBuild.Naming;
+import org.xvm.api.ModuleSetBuild.Outcome;
+import org.xvm.api.ModuleSetBuild.Status;
+
+import org.xvm.asm.DirRepository;
+import org.xvm.asm.ErrorList;
+import org.xvm.asm.ErrorListener;
+import org.xvm.asm.FileStructure;
+import org.xvm.asm.ModuleStructure;
+import org.xvm.asm.Version;
+
+import org.xvm.compiler.Compiler;
+import org.xvm.compiler.CompilerException;
+
+import org.xvm.tool.ModuleInfo;
+
+import org.xvm.util.Severity;
+
+/**
+ * {@link EmbeddingSupport#compileModuleSet} does what the command-line compiler does for the
+ * modules it is given: it orders them by their imports, compiles modules that import each other
+ * together, finds their resources, stamps the version and the time, names their files, makes
+ * warnings errors or hides them, and gives each module its own errors. Unlike the command line, a
+ * failed module does not keep the modules that do not need it from compiling.
+ */
+class ModuleSetTest {
+    private static final String LIBRARY = """
+            module Library {
+                String describe(Int n) = n > 0 ? "positive" : "other";
+            }
+            """;
+
+    private static final String IMPORTER = """
+            module Importer {
+                package library import Library;
+
+                String run() = library.describe(1);
+            }
+            """;
+
+    /**
+     * Library, with a syntax error after its declaration's name.
+     */
+    private static final String UNPARSED = """
+            module Library {
+                String describe(Int n) = ;
+            }
+            """;
+
+    private static final String PING = """
+            module Ping {
+                package pong import Pong;
+
+                Int ping(Int n) = n <= 0 ? 0 : pong.pong(n - 1);
+            }
+            """;
+
+    private static final String PONG = """
+            module Pong {
+                package ping import Ping;
+
+                Int pong(Int n) = n <= 0 ? 1 : ping.ping(n - 1);
+            }
+            """;
+
+    /**
+     * A method that compiles with a warning, which a module's last brace takes.
+     */
+    private static final String WARNED = "Boolean warned(Int n) = n.is(Int);\n}";
+
+    /**
+     * A method that does not compile, which a module's last brace takes.
+     */
+    private static final String BROKEN = "Int broken() = missing();\n}";
+
+    @TempDir
+    Path work;
+
+    private EmbeddingSupport support;
+
+    /**
+     * The number of the next module's source directory.
+     */
+    private int sources;
+
+    @BeforeEach
+    void configure() throws URISyntaxException {
+        var modules = ModuleSetTest.class.getResource("/xdk-modules");
+        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
+        support = new EmbeddingSupport(new DirRepository(new File(modules.toURI()), true));
+    }
+
+    @Test
+    void aModuleCompilesAfterTheModuleItImportsWhateverTheOrderGiven() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))));
+
+        assertTrue(build.succeeded(), errs::toString);
+        assertEquals(List.of("Library", "Importer"), names(build));
+        assertEquals(List.of("Importer"), build.outcome("Importer").orElseThrow().group());
+        // the importer linked against the library the set compiled, which the core repository lacks
+        var importer = build.outcome("Importer").orElseThrow().file().read();
+        assertTrue(importer.getFileStructure().moduleIds().stream().anyMatch(id -> id.getName().equals("Library")));
+    }
+
+    @Test
+    void modulesThatImportEachOtherCompileTogether() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Ping", PING, errs), sourceModule("Pong", PONG, errs), sourceModule("Library", LIBRARY, errs))));
+
+        assertTrue(build.succeeded(), errs::toString);
+        assertEquals(List.of("Ping", "Pong", "Library"), names(build));
+        assertEquals(List.of("Ping", "Pong"), build.outcome("Ping").orElseThrow().group());
+        assertEquals(List.of("Ping", "Pong"), build.outcome("Pong").orElseThrow().group());
+        assertEquals(List.of("Library"), build.outcome("Library").orElseThrow().group());
+    }
+
+    @Test
+    void eachModuleHearsItsOwnErrorsAndOnlyItsImportersAreSkipped() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", LIBRARY.replace("\"positive\"", "missing()"), errs),
+                sourceModule("Importer", IMPORTER, errs),
+                sourceModule("Other", "module Other { Int run() = 4; }\n", errs))));
+
+        assertFalse(build.succeeded());
+        var library  = build.outcome("Library").orElseThrow();
+        var importer = build.outcome("Importer").orElseThrow();
+        var other    = build.outcome("Other").orElseThrow();
+        assertAll(
+                () -> assertEquals(Status.FAILED, library.status()),
+                () -> assertTrue(errs.get("Library").hasSeriousErrors()),
+                () -> assertEquals(Status.SKIPPED, importer.status()),
+                () -> assertEquals(Set.of("Library"), importer.failedDependencies()),
+                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Importer"))),
+                () -> assertEquals(Status.COMPILED, other.status()),
+                () -> assertEquals(List.of(), codes(errs.get("Other"))));
+    }
+
+    @Test
+    void aModuleThatFailsKeepsTheModulesItCompilesWithFromCompilingAndEachHearsWhy() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Ping", withLast(PING, BROKEN), errs), sourceModule("Pong", PONG, errs))));
+
+        var ping = build.outcome("Ping").orElseThrow();
+        var pong = build.outcome("Pong").orElseThrow();
+        assertAll(
+                () -> assertEquals(Status.FAILED, ping.status()),
+                () -> assertTrue(errs.get("Ping").hasSeriousErrors(), errs::toString),
+                () -> assertFalse(errs.get("Ping").hasError(EmbeddingSupport.ERR_INTERNAL), errs::toString),
+                () -> assertEquals(Status.SKIPPED, pong.status()),
+                () -> assertEquals(Set.of("Ping"), pong.failedDependencies()),
+                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Pong"))));
+    }
+
+    @Test
+    void aFailureToGenerateCodeReachesEveryModuleOfTheGroupWithItsCause() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var set   = new ModuleSet(List.of(sourceModule("Ping", PING, errs), sourceModule("Pong", PONG, errs)));
+        var build = new ModuleSetCompiler(support.getConfiguredRepository(), set, ModuleSet.Planner.COMPILE_ALL,
+                (module, listener, bindings) -> new Compiler(module, listener, bindings) {
+                    @Override
+                    public boolean generateCode(boolean lastAttempt) {
+                        throw new IllegalStateException("injected into " + module.getName());
+                    }
+                }, ModuleSetCompiler.ModuleFiles.STANDARD).compile();
+
+        for (var name : List.of("Ping", "Pong")) {
+            assertEquals(Status.FAILED, build.outcome(name).orElseThrow().status(), name);
+            var internal = errs.get(name).getErrors().stream()
+                    .filter(err -> err.getCode().equals(EmbeddingSupport.ERR_INTERNAL))
+                    .toList();
+            assertFalse(internal.isEmpty(), () -> name + ": " + errs.get(name));
+            assertTrue(internal.stream().allMatch(err -> err.getMessage().contains("injected into")),
+                    () -> name + ": " + internal);
+        }
+    }
+
+    @Test
+    void withWarningsAsErrorsTheModuleWithTheWarningHearsSoAndTheModulesItCompilesWithHearWhichFailed() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(
+                List.of(sourceModule("Ping", PING, errs), sourceModule("Pong", withLast(PONG, WARNED), errs)),
+                null, ModuleSet.Options.DEFAULT.withWarnings(ModuleSet.Warnings.AS_ERRORS)));
+
+        assertAll(
+                () -> assertEquals(Status.FAILED, build.outcome("Pong").orElseThrow().status()),
+                () -> assertTrue(errs.get("Pong").hasError(EmbeddingSupport.ERR_WARNINGS_AS_ERRORS), errs::toString),
+                () -> assertEquals(Status.SKIPPED, build.outcome("Ping").orElseThrow().status()),
+                () -> assertEquals(Set.of("Pong"), build.outcome("Ping").orElseThrow().failedDependencies()),
+                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Ping"))),
+                () -> assertFalse(errs.values().stream().anyMatch(list -> list.hasError(EmbeddingSupport.ERR_INTERNAL)),
+                        errs::toString));
+    }
+
+    @Test
+    void aModuleThatDoesNotParseStillComesBeforeItsImportersWhichAreSkippedNotCompiledAgainstAnother() throws IOException {
+        // the input holds an earlier Library, which the importer must not compile against
+        var stale = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))))
+                .write(work.resolve("stale").toFile(), Naming.SOURCE_FILE);
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(
+                List.of(sourceModule("Importer", IMPORTER, errs), sourceModule("Library", UNPARSED, errs)),
+                new DirRepository(stale.getFirst().getParentFile(), true), ModuleSet.Options.DEFAULT));
+
+        var importer = build.outcome("Importer").orElseThrow();
+        assertAll(
+                () -> assertEquals(List.of("Library", "Importer"), names(build)),
+                () -> assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status()),
+                () -> assertTrue(errs.get("Library").hasSeriousErrors(), errs::toString),
+                () -> assertEquals(Status.SKIPPED, importer.status()),
+                () -> assertEquals(Set.of("Library"), importer.failedDependencies()),
+                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Importer"))));
+    }
+
+    @Test
+    void twoModulesOfOneNameBothFailAlsoWhenOneDoesNotParse() throws IOException {
+        var parsed   = new ErrorList(25);
+        var unparsed = new ErrorList(25);
+        var build    = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", LIBRARY, parsed), sourceModule("Library", UNPARSED, unparsed))));
+
+        assertTrue(build.outcomes().stream().allMatch(outcome -> outcome.status() == Status.FAILED), build.outcomes()::toString);
+        assertTrue(parsed.hasError(EmbeddingSupport.ERR_DUPLICATE_MODULE), parsed::toString);
+        assertTrue(unparsed.hasError(EmbeddingSupport.ERR_DUPLICATE_MODULE), unparsed::toString);
+    }
+
+    @Test
+    void aModuleThatTheCompilerCannotCreateWithoutSayingWhyHearsAnInternalError() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var set   = new ModuleSet(List.of(sourceModule("Library", LIBRARY, errs)));
+        var build = new ModuleSetCompiler(support.getConfiguredRepository(), set, ModuleSet.Planner.COMPILE_ALL,
+                (module, listener, bindings) -> new Compiler(module, listener, bindings) {
+                    @Override
+                    public FileStructure generateInitialFileStructure() {
+                        throw new CompilerException("failed to create module");
+                    }
+                }, ModuleSetCompiler.ModuleFiles.STANDARD).compile();
+
+        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
+        assertEquals(List.of(EmbeddingSupport.ERR_INTERNAL), codes(errs.get("Library")));
+    }
+
+    @Test
+    void aModuleWithoutASourceFileHearsSoAndNotThatItsSourceDeclaresNoModule() throws IOException {
+        var errs  = new ErrorList(25);
+        var empty = Files.createDirectories(work.resolve("empty")).toFile();
+        var build = support.compileModuleSet(new ModuleSet(List.of(new SourceModule(() -> new ModuleInfo(empty, false), errs))));
+
+        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
+        assertEquals(List.of(EmbeddingSupport.ERR_SOURCE_MISSING), codes(errs));
+    }
+
+    @Test
+    void aGroupWhoseModuleCannotBeWrittenIsWrittenBackNotAtAll() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var set   = new ModuleSet(List.of(sourceModule("Ping", PING, errs), sourceModule("Pong", PONG, errs),
+                sourceModule("UsesPing", "module UsesPing { package ping import Ping; Int run() = ping.ping(2); }\n", errs)));
+        var build = new ModuleSetCompiler(support.getConfiguredRepository(), set, ModuleSet.Planner.COMPILE_ALL,
+                Compiler::new, new ModuleSetCompiler.ModuleFiles() {
+                    @Override
+                    public byte[] write(FileStructure file) throws IOException {
+                        if (file.getModuleId().getName().equals("Pong")) {
+                            throw new IOException("injected");
+                        }
+                        return ModuleSetCompiler.ModuleFiles.STANDARD.write(file);
+                    }
+
+                    @Override
+                    public ModuleStructure read(byte[] bytes) throws IOException {
+                        return ModuleSetCompiler.ModuleFiles.STANDARD.read(bytes);
+                    }
+                }).compile();
+
+        assertAll(
+                () -> assertEquals(Status.FAILED, build.outcome("Pong").orElseThrow().status()),
+                () -> assertEquals(List.of(EmbeddingSupport.ERR_INTERNAL), codes(errs.get("Pong"))),
+                () -> assertEquals(Status.SKIPPED, build.outcome("Ping").orElseThrow().status()),
+                () -> assertEquals(Set.of("Pong"), build.outcome("Ping").orElseThrow().failedDependencies()),
+                // the group's modules were not kept for later groups to link against
+                () -> assertEquals(Status.SKIPPED, build.outcome("UsesPing").orElseThrow().status()),
+                () -> assertEquals(Set.of("Ping"), build.outcome("UsesPing").orElseThrow().failedDependencies()));
+    }
+
+    @Test
+    void aModuleThatCannotBeReadBackHearsThatAndNotThatItCannotBeWritten() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var set   = new ModuleSet(List.of(sourceModule("Library", LIBRARY, errs)));
+        var build = new ModuleSetCompiler(support.getConfiguredRepository(), set, ModuleSet.Planner.COMPILE_ALL,
+                Compiler::new, new ModuleSetCompiler.ModuleFiles() {
+                    @Override
+                    public byte[] write(FileStructure file) throws IOException {
+                        return ModuleSetCompiler.ModuleFiles.STANDARD.write(file);
+                    }
+
+                    @Override
+                    public ModuleStructure read(byte[] bytes) {
+                        throw new AssertionError("injected");
+                    }
+                }).compile();
+
+        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
+        var internal = errs.get("Library").getErrors();
+        assertEquals(List.of(EmbeddingSupport.ERR_INTERNAL), codes(errs.get("Library")));
+        assertTrue(internal.getFirst().getMessage().contains("back from the bytes"), internal::toString);
+    }
+
+    @Test
+    void aModuleWhoseSourceDeclaresNoNameIsNotFoundByTheNameOfItsFile() throws IOException {
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", "class NotAModule {}\n", new HashMap<>()), sourceModule("Library", LIBRARY, new HashMap<>()))));
+
+        var unnamed = build.outcomes().getFirst();
+        assertNull(unnamed.name());
+        assertEquals("Library.x", unnamed.source());
+        assertEquals(Status.FAILED, unnamed.status());
+        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
+    }
+
+    @Test
+    void aModuleSkippedForAModuleThatWasSkippedHearsWhereTheFailureBegan() throws IOException {
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", withLast(LIBRARY, BROKEN), errs), sourceModule("Importer", IMPORTER, errs),
+                sourceModule("Top", "module Top { package importer import Importer; String run() = importer.run(); }\n", errs))));
+
+        assertEquals(Set.of("Importer"), build.outcome("Top").orElseThrow().failedDependencies());
+        var heard = errs.get("Top").getErrors();
+        assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Top")));
+        assertTrue(heard.getFirst().getMessage().contains("it needs Importer, which did not compile because Library did not"),
+                heard::toString);
+        // the module that needs the failed one hears no more than that
+        assertTrue(errs.get("Importer").getErrors().getFirst().getMessage().endsWith("it needs Library, which did not compile."),
+                errs.get("Importer")::toString);
+    }
+
+    @Test
+    void aVisibilityIsAllNoneOrSomeNamedModules() {
+        assertTrue(ModuleSet.Visibility.ALL.sees("Library"));
+        assertFalse(ModuleSet.Visibility.NONE.sees("Library"));
+        assertSame(ModuleSet.Visibility.NONE, ModuleSet.Visibility.only(Set.of()));
+        assertThrows(IllegalArgumentException.class, () -> new ModuleSet.Visibility.Only(Set.of()));
+        var only = ModuleSet.Visibility.only(Set.of("Library"));
+        assertTrue(only.sees("Library"));
+        assertFalse(only.sees("Other"));
+        assertSame(ModuleSet.Visibility.ALL, new SourceModule(() -> null, new ErrorList(25)).visible());
+    }
+
+    @Test
+    void aModuleThatImportsASetModuleItMayNotSeeHearsThatADependencyOnItIsMissing() throws IOException {
+        var blind  = new ErrorList(25);
+        var seeing = new ErrorList(25);
+        var json   = new ErrorList(25);
+        var build  = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", LIBRARY, new HashMap<>()),
+                seeing("Importer", IMPORTER, blind, ModuleSet.Visibility.NONE),
+                seeing("Seeing", IMPORTER.replace("module Importer", "module Seeing"), seeing, ModuleSet.Visibility.only(Set.of("Library"))),
+                // the core repository's modules every module sees
+                seeing("UsesJson", "module UsesJson { package json import json.xtclang.org; String run() = json.Printer.DEFAULT.render(\"text\"); }\n",
+                        json, ModuleSet.Visibility.NONE))));
+
+        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
+        assertEquals(Status.FAILED, build.outcome("Importer").orElseThrow().status());
+        assertNotVisible(blind, "Importer", "Library");
+        assertEquals(Status.COMPILED, build.outcome("Seeing").orElseThrow().status(), seeing::toString);
+        assertEquals(Status.COMPILED, build.outcome("UsesJson").orElseThrow().status(), json::toString);
+    }
+
+    @Test
+    void aModuleThatImportsAFailedModuleItMayNotSeeHearsThatAndIsNotSkippedForIt() throws IOException {
+        var blind = new ErrorList(25);
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>()),
+                seeing("Importer", IMPORTER, blind, ModuleSet.Visibility.NONE))));
+
+        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status());
+        assertEquals(Status.FAILED, build.outcome("Importer").orElseThrow().status());
+        assertNotVisible(blind, "Importer", "Library");
+    }
+
+    @Test
+    void aModuleOfTheInputItMayNotSeeIsMissingAsADependencyAndOneThatIsNowhereCannotBeFound() throws IOException {
+        var input   = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))))
+                .write(work.resolve("input").toFile(), Naming.SOURCE_FILE);
+        var blind   = new ErrorList(25);
+        var nowhere = new ErrorList(25);
+        var build   = support.compileModuleSet(new ModuleSet(List.of(
+                seeing("Importer", IMPORTER, blind, ModuleSet.Visibility.NONE),
+                seeing("Lost", "module Lost { package missing import Nowhere; Int run() = 1; }\n", nowhere, ModuleSet.Visibility.NONE)),
+                new DirRepository(input.getFirst().getParentFile(), true), ModuleSet.Options.DEFAULT));
+
+        assertEquals(Status.FAILED, build.outcome("Importer").orElseThrow().status());
+        assertNotVisible(blind, "Importer", "Library");
+        assertEquals(Status.FAILED, build.outcome("Lost").orElseThrow().status());
+        assertTrue(codes(nowhere).contains(Compiler.MODULE_MISSING), nowhere::toString);
+        assertFalse(codes(nowhere).contains(EmbeddingSupport.ERR_NOT_VISIBLE), nowhere::toString);
+    }
+
+    /**
+     * The importer heard EMB-16 alone, naming both modules.
+     */
+    private static void assertNotVisible(ErrorList heard, String importer, String imported) {
+        assertEquals(List.of(EmbeddingSupport.ERR_NOT_VISIBLE), codes(heard));
+        var message = heard.getErrors().getFirst().getMessage();
+        assertTrue(message.contains('"' + importer + '"') && message.contains('"' + imported + '"'), message);
+        assertTrue(message.contains("a dependency of"), message);
+    }
+
+    @Test
+    void theVersionAndTheTimeAreStampedOnEachModuleAndItsFile() throws IOException {
+        var version = new Version("1.2.3");
+        var time    = Instant.parse("2026-01-02T03:04:05Z");
+        var errs    = new HashMap<String, ErrorList>();
+        var options = ModuleSet.Options.DEFAULT.withVersion(version).withTimestamp(time);
+        var build   = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs)), null, options));
+        assertTrue(build.succeeded(), errs::toString);
+
+        var written = build.write(work.resolve("out").toFile(), Naming.SOURCE_FILE);
+        assertEquals(List.of("Library.xtc", "Importer.xtc"), written.stream().map(File::getName).toList());
+        for (var file : written) {
+            var module = new FileStructure(file).getModule();
+            assertEquals(version, module.getVersion(), file::getName);
+            assertNotNull(module.getTimestamp(), file::getName);
+        }
+    }
+
+    @Test
+    void writingDeletesTheEarlierFileOfAModuleThatDidNotCompile() throws IOException {
+        var out   = Files.createDirectories(work.resolve("out"));
+        var stale = Files.writeString(out.resolve("Library.xtc"), "an earlier Library");
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>()), sourceModule("Other", "module Other {}\n", new HashMap<>()))));
+
+        assertEquals(List.of("Other.xtc"), build.write(out.toFile(), Naming.SOURCE_FILE).stream().map(File::getName).toList());
+        assertFalse(Files.exists(stale));
+    }
+
+    @Test
+    void writtenFilesHoldTheOutcomesBytesNamedAfterTheSourceFilesOrTheQualifiedName() throws IOException {
+        // as runnerClient.x holds runner_client.xtclang.org, whose file is runnerClient.xtc
+        var source = "module lib.example.org { Int run() = 1; }\n";
+        var build  = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", source, new HashMap<>()))));
+        var bytes  = build.outcomes().getFirst().file().bytes();
+
+        var simple    = build.write(work.resolve("simple").toFile(), Naming.SOURCE_FILE).getFirst();
+        var qualified = build.write(work.resolve("qualified").toFile(), Naming.QUALIFIED).getFirst();
+        assertEquals("Library.xtc", simple.getName());
+        assertEquals("lib.example.org.xtc", qualified.getName());
+        assertArrayEquals(bytes, Files.readAllBytes(simple.toPath()));
+        assertArrayEquals(bytes, Files.readAllBytes(qualified.toPath()));
+    }
+
+    @Test
+    void anOutcomesFileReadsANewModuleOfTheCallersOwnEachTime() throws IOException {
+        var file   = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))))
+                .outcomes().getFirst().file();
+        var first  = file.read();
+        var second = file.read();
+
+        assertNotSame(first, second);
+        assertNotSame(first.getConstantPool(), second.getConstantPool());
+        assertEquals("Library", second.getName());
+        // a change to one is the reader's alone
+        first.setVersion(new Version("9.8.7"));
+        assertNull(second.getVersion());
+        assertNull(file.read().getVersion());
+    }
+
+    @Test
+    void warningsAreReportedSuppressedOrErrorsAsTheOptionsSay() throws IOException {
+        var source = "module Warned { Boolean run(Int n) = n.is(Int); }\n";
+
+        var reported = compileWith(ModuleSet.Warnings.REPORT, source);
+        assertEquals(Status.COMPILED, reported.outcome().status());
+        assertTrue(reported.errs().getErrors().stream().anyMatch(err -> err.getSeverity() == Severity.WARNING),
+                reported.errs()::toString);
+
+        var suppressed = compileWith(ModuleSet.Warnings.SUPPRESS, source);
+        assertEquals(Status.COMPILED, suppressed.outcome().status());
+        assertEquals(List.of(), codes(suppressed.errs()));
+
+        var strict = compileWith(ModuleSet.Warnings.AS_ERRORS, source);
+        assertEquals(Status.FAILED, strict.outcome().status());
+        assertTrue(strict.errs().hasError(EmbeddingSupport.ERR_WARNINGS_AS_ERRORS), strict.errs()::toString);
+    }
+
+    @Test
+    void aResourceComesFromTheModulesResourceDirectories() throws IOException {
+        var resources = Files.createDirectories(work.resolve("resources"));
+        Files.writeString(resources.resolve("greeting.txt"), "hello");
+        var source = write("Greeter", "module Greeter { String run() = $./greeting.txt; }\n");
+
+        var found = new ErrorList(25);
+        var build = support.compileModuleSet(new ModuleSet(List.of(SourceModule.of(source, List.of(resources.toFile()), found))));
+        assertTrue(build.succeeded(), found::toString);
+
+        var missing = new ErrorList(25);
+        var without = support.compileModuleSet(new ModuleSet(List.of(SourceModule.of(source, List.of(), missing))));
+        assertFalse(without.succeeded());
+        assertTrue(missing.hasSeriousErrors());
+    }
+
+    @Test
+    void theHostsPlanReusesOrSkipsAModuleBeforeItsGroupCompiles() throws IOException {
+        var earlier = compiledBytes("Library", LIBRARY);
+
+        var heard  = new ArrayList<String>();
+        var errs   = new HashMap<String, ErrorList>();
+        var reused = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))),
+                planner(Map.of("Library", Plan.reuse(earlier)), heard));
+        assertTrue(reused.succeeded(), errs::toString);
+        assertEquals(Status.REUSED, reused.outcome("Library").orElseThrow().status());
+        // without a version, its file holds the bytes the host gave
+        assertArrayEquals(earlier, reused.outcome("Library").orElseThrow().file().bytes());
+        assertEquals(Status.COMPILED, reused.outcome("Importer").orElseThrow().status());
+        // the plan of each module before its group, and its outcome after, with no compilation for one reused
+        assertEquals(List.of("plan Library", "finished Library REUSED without", "plan Importer",
+                "finished Importer COMPILED with"), heard);
+
+        heard.clear();
+        var skipped = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))),
+                planner(Map.of("Library", Plan.SKIP), heard));
+        assertEquals(Status.SKIPPED, skipped.outcome("Library").orElseThrow().status());
+        assertEquals(Set.of("Library"), skipped.outcome("Importer").orElseThrow().failedDependencies());
+        // the importer is not planned: a module it imports is not there
+        assertEquals(List.of("plan Library", "finished Library SKIPPED without", "finished Importer SKIPPED without"), heard);
+    }
+
+    @Test
+    void aReusedModuleOfAnotherNameFailsItsModule() throws IOException {
+        var other = compiledBytes("Other", "module Other {}\n");
+        var errs  = new HashMap<String, ErrorList>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))),
+                planner(Map.of("Library", Plan.reuse(other)), new ArrayList<>()));
+
+        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status());
+        assertEquals(List.of(EmbeddingSupport.ERR_REUSED_NAME), codes(errs.get("Library")));
+        assertEquals(Status.SKIPPED, build.outcome("Importer").orElseThrow().status());
+    }
+
+    @Test
+    void aModulesTurnNamesItAndTheOutcomesOfTheModulesItNeedsFromTheGroupsBeforeIt() throws IOException {
+        var turns = new ArrayList<ModuleSet.Turn>();
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, new HashMap<>()), sourceModule("Library", LIBRARY, new HashMap<>()))),
+                new ModuleSet.Planner() {
+                    @Override
+                    public Plan plan(ModuleSet.Turn turn) {
+                        turns.add(turn);
+                        return Plan.COMPILE;
+                    }
+
+                    @Override
+                    public void finished(ModuleSet.Done done) {}
+                });
+
+        assertTrue(build.succeeded());
+        assertEquals(List.of("Library", "Importer"), turns.stream().map(ModuleSet.Turn::name).toList());
+        assertEquals(Map.of(), turns.getFirst().imports());
+        var importer = turns.getLast().imports();
+        assertEquals(Set.of("Library"), importer.keySet());
+        assertSame(build.outcome("Library").orElseThrow(), importer.get("Library"));
+    }
+
+    @Test
+    void theListenerThatAModulesCompileUsedIsTheOneTheHostHearsItsLaterPhaseThrough() throws IOException {
+        var heard = new ErrorList(25);
+        var dones = new ArrayList<ModuleSet.Done>();
+        var source = "module Library { Boolean warned(Int n) = n.is(Int); Int broken() = missing(); }\n";
+        support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", source, heard)),
+                null, ModuleSet.Options.DEFAULT.withWarnings(ModuleSet.Warnings.SUPPRESS)), new ModuleSet.Planner() {
+                    @Override
+                    public Plan plan(ModuleSet.Turn turn) {
+                        return Plan.COMPILE;
+                    }
+
+                    @Override
+                    public void finished(ModuleSet.Done done) {
+                        dones.add(done);
+                    }
+                });
+
+        var errs = dones.getFirst().errs();
+        // it answers for what the compile delivered, and drops warnings as the options say
+        assertTrue(errs.hasSeriousErrors());
+        int before = heard.getErrors().size();
+        errs.warn(EmbeddingSupport.ERR_INTERNAL, ErrorListener.NOWHERE, null, "a later phase's warning");
+        assertEquals(before, heard.getErrors().size());
+        errs.error(EmbeddingSupport.ERR_INTERNAL, ErrorListener.NOWHERE, null, "a later phase's error");
+        assertEquals(before + 1, heard.getErrors().size());
+    }
+
+    @Test
+    void aNullPlanIsRefused() throws IOException {
+        var set = new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>())));
+        assertThrows(NullPointerException.class, () -> support.compileModuleSet(set, new ModuleSet.Planner() {
+            @Override
+            public Plan plan(ModuleSet.Turn turn) {
+                return null;
+            }
+
+            @Override
+            public void finished(ModuleSet.Done done) {}
+        }));
+    }
+
+    @Test
+    void aPlanGivesAModuleToReuseOnlyAsTheBytesOfItsFile() {
+        // the copies that a compile makes of a module object of the host's would share objects with it that are
+        // not safe for concurrent use
+        assertEquals(Set.of(Plan.Compile.class, Plan.Skip.class, Plan.Reuse.class), Set.of(Plan.class.getPermittedSubclasses()));
+        assertTrue(Arrays.stream(Plan.class.getDeclaredMethods())
+                .noneMatch(method -> List.of(method.getParameterTypes()).contains(ModuleStructure.class)));
+    }
+
+    @Test
+    void aModuleReusedFromTheBytesOfItsFileServesCallAfterCall() throws IOException {
+        var bytes = compiledBytes("Library", LIBRARY);
+        var plans = Map.of("Library", Plan.reuse(bytes));
+        var once  = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))),
+                planner(plans, new ArrayList<>())).outcome("Library").orElseThrow();
+        var again = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))),
+                planner(plans, new ArrayList<>())).outcome("Library").orElseThrow();
+
+        assertEquals(Status.REUSED, once.status());
+        assertEquals(Status.REUSED, again.status());
+        assertArrayEquals(bytes, once.file().bytes());
+        assertArrayEquals(bytes, again.file().bytes());
+    }
+
+    @Test
+    void aReusedModuleIsStampedWithTheVersionAsACopy() throws IOException {
+        var earlier = compiledBytes("Library", LIBRARY);
+        var given   = earlier.clone();
+        var version = new Version("4.5.6");
+        var build   = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>())), null,
+                ModuleSet.Options.DEFAULT.withVersion(version)), planner(Map.of("Library", Plan.reuse(earlier)), new ArrayList<>()));
+
+        var reused = build.outcome("Library").orElseThrow();
+        assertEquals(Status.REUSED, reused.status());
+        assertArrayEquals(given, earlier);
+        // its file holds the stamped module that the later groups link against, not the host's bytes
+        assertEquals(version, reused.file().read().getVersion());
+        assertFalse(Arrays.equals(earlier, reused.file().bytes()));
+        var written = build.write(work.resolve("stamped").toFile(), Naming.SOURCE_FILE).getFirst();
+        assertArrayEquals(reused.file().bytes(), Files.readAllBytes(written.toPath()));
+    }
+
+    @Test
+    void theCallHoldsAModuleReadBackOnlyWhileAGroupToComeImportsIt() throws IOException {
+        var top      = "module Top { package importer import Importer; String run() = importer.run(); }\n";
+        var set      = new ModuleSet(List.of(sourceModule("Top", top, new HashMap<>()), sourceModule("Importer", IMPORTER, new HashMap<>()),
+                sourceModule("Library", LIBRARY, new HashMap<>()), sourceModule("Other", "module Other {}\n", new HashMap<>())));
+        var held     = new LinkedHashMap<String, Set<String>>();
+        var compiler = new AtomicReference<ModuleSetCompiler>();
+        compiler.set(new ModuleSetCompiler(support.getConfiguredRepository(), set, new ModuleSet.Planner() {
+            @Override
+            public Plan plan(ModuleSet.Turn turn) {
+                held.put(turn.name(), compiler.get().outputNames());
+                return Plan.COMPILE;
+            }
+
+            @Override
+            public void finished(ModuleSet.Done done) {}
+        }));
+
+        assertTrue(compiler.get().compile().succeeded());
+        // Library and Importer until Top has compiled, which links Library through Importer, and Top
+        // and Other never
+        assertEquals(List.of("Library", "Importer", "Top", "Other"), List.copyOf(held.keySet()));
+        assertEquals(Map.of("Library", Set.of(), "Importer", Set.of("Library"), "Top", Set.of("Library", "Importer"),
+                "Other", Set.of()), held);
+        assertEquals(Set.of(), compiler.get().outputNames());
+    }
+
+    @Test
+    void aSourceModuleIsInASetOnceAndItsSuppliersAnswerServesOneLoad() throws IOException {
+        var library = sourceModule("Library", LIBRARY, new HashMap<>());
+        assertThrows(IllegalArgumentException.class, () -> new ModuleSet(List.of(library, library)));
+
+        // two source modules that answer one ModuleInfo, and a source module that answers one loaded before
+        var info = new ModuleInfo(write("Library", LIBRARY), false);
+        assertThrows(IllegalArgumentException.class, () -> support.compileModuleSet(new ModuleSet(List.of(
+                new SourceModule(() -> info, new ErrorList(25)), new SourceModule(() -> info, new ErrorList(25))))));
+        assertThrows(IllegalArgumentException.class,
+                () -> support.compileModuleSet(new ModuleSet(List.of(new SourceModule(() -> info, new ErrorList(25))))));
+        // a source module whose supplier answers a fresh ModuleInfo each time serves call after call
+        assertTrue(support.compileModuleSet(new ModuleSet(List.of(library))).succeeded());
+        assertTrue(support.compileModuleSet(new ModuleSet(List.of(library))).succeeded());
+    }
+
+    @Test
+    void theCallAsksEachSourceModuleForItsSourcesOnlyWhileItRunsOnceToOrderItAndOnceToCompileIt() throws IOException {
+        var asked         = new LinkedHashMap<String, AtomicInteger>();
+        var sourceModules = new ArrayList<SourceModule>();
+        for (var module : Map.of("Importer", IMPORTER, "Library", LIBRARY).entrySet()) {
+            var file  = write(module.getKey(), module.getValue());
+            var count = new AtomicInteger();
+            asked.put(module.getKey(), count);
+            sourceModules.add(new SourceModule(() -> {
+                count.incrementAndGet();
+                return new ModuleInfo(file, false);
+            }, new ErrorList(25)));
+        }
+        var set = new ModuleSet(sourceModules);
+        assertEquals(Map.of("Importer", 0, "Library", 0), counts(asked));
+
+        assertTrue(support.compileModuleSet(set).succeeded());
+        assertEquals(Map.of("Importer", 2, "Library", 2), counts(asked));
+        // a module that its group's turn reuses is not asked again
+        var earlier = compiledBytes("Library", LIBRARY);
+        assertTrue(support.compileModuleSet(set, planner(Map.of("Library", Plan.reuse(earlier)), new ArrayList<>())).succeeded());
+        assertEquals(Map.of("Importer", 4, "Library", 3), counts(asked));
+    }
+
+    @Test
+    void aGroupsSourcesLoadAtItsTurnAfterTheGroupBeforeItIsHeard() throws IOException {
+        var events        = new ArrayList<String>();
+        var sourceModules = new ArrayList<SourceModule>();
+        for (var module : List.of(List.of("Top", "module Top { package importer import Importer; String run() = importer.run(); }\n"),
+                List.of("Importer", IMPORTER), List.of("Library", LIBRARY))) {
+            var file = write(module.get(0), module.get(1));
+            sourceModules.add(new SourceModule(() -> {
+                events.add("asked " + module.get(0));
+                return new ModuleInfo(file, false);
+            }, new ErrorList(25)));
+        }
+        var build = support.compileModuleSet(new ModuleSet(sourceModules), new ModuleSet.Planner() {
+            @Override
+            public Plan plan(ModuleSet.Turn turn) {
+                return Plan.COMPILE;
+            }
+
+            @Override
+            public void finished(ModuleSet.Done done) {
+                events.add("finished " + done.outcome().name());
+            }
+        });
+
+        assertTrue(build.succeeded());
+        // each once to order them, in the order given; then each group's at its turn, after the one before
+        assertEquals(List.of("asked Top", "asked Importer", "asked Library",
+                "asked Library", "finished Library", "asked Importer", "finished Importer", "asked Top", "finished Top"), events);
+    }
+
+    @Test
+    void aModuleWhoseImportsChangeDuringTheCallFailsInsteadOfCompilingOutOfOrder() throws IOException {
+        var before  = write("Changing", "module Changing { Int run() = 1; }\n");
+        var after   = write("Changing", "module Changing { package library import Library; String run() = library.describe(1); }\n");
+        var answers = new AtomicInteger();
+        var heard   = new ErrorList(25);
+        var build   = support.compileModuleSet(new ModuleSet(List.of(
+                new SourceModule(() -> new ModuleInfo(answers.getAndIncrement() == 0 ? before : after, false), heard),
+                sourceModule("Library", LIBRARY, new HashMap<>()))));
+
+        var changing = build.outcome("Changing").orElseThrow();
+        assertEquals(Status.FAILED, changing.status());
+        assertEquals(List.of(EmbeddingSupport.ERR_SOURCES_CHANGED), codes(heard));
+        assertTrue(heard.getErrors().getFirst().getMessage().endsWith(
+                "it imports Library now, which it did not when the set was ordered."),
+                heard::toString);
+        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
+    }
+
+    @Test
+    void aSupplierThatThrowsOrAnswersNothingEndsTheCall() throws IOException {
+        var thrown = new IllegalStateException("no sources");
+        var throwing = new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()), new SourceModule(() -> {
+            throw thrown;
+        }, new ErrorList(25))));
+        assertSame(thrown, assertThrows(IllegalStateException.class, () -> support.compileModuleSet(throwing)));
+        assertThrows(NullPointerException.class,
+                () -> support.compileModuleSet(new ModuleSet(List.of(new SourceModule(() -> null, new ErrorList(25))))));
+    }
+
+    @Test
+    void aListenerThatThrowsFailsItsModuleAndTheCallThrowsItOnceTheGroupIsDone() throws IOException {
+        var thrown   = new AtomicInteger();
+        var throwing = ErrorListener.collecting(err -> {
+            throw new IllegalStateException("thrown " + thrown.incrementAndGet());
+        });
+        var pong     = new ErrorList(25);
+        var heard    = new ArrayList<String>();
+        var set      = new ModuleSet(List.of(sourceModule("Ping", withLast(PING, BROKEN), throwing), sourceModule("Pong", PONG, pong)));
+        var e        = assertThrows(IllegalStateException.class, () -> support.compileModuleSet(set, planner(Map.of(), heard)));
+
+        assertEquals("thrown 1", e.getMessage());
+        assertEquals(1, thrown.get());
+        // Pong still heard why it was not compiled, and the host still heard both outcomes
+        assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(pong));
+        assertEquals(List.of("plan Ping", "plan Pong", "finished Ping FAILED with", "finished Pong SKIPPED without"), heard);
+    }
+
+    @Test
+    void aListenerThatAsksToStopCancelsItsModuleWhichHearsNothing() throws IOException {
+        var heard = new ErrorList(25);
+        var build = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Library", LIBRARY, ErrorListener.cancellable(heard, () -> true)))));
+        assertEquals(Status.CANCELLED, build.outcomes().getFirst().status());
+        assertFalse(build.succeeded());
+        assertEquals(List.of(), codes(heard));
+    }
+
+    @Test
+    void aModuleWhoseListenerAsksToStopForItsOwnErrorsFailedAndWasNotCancelled() throws IOException {
+        // an ErrorList asks to stop once it heard a fatal error, or as many errors as it holds
+        var fatal  = new ErrorList(25);
+        var budget = new ErrorList(1);
+        var build  = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Lost", "module Lost { package missing import Nowhere; Int run() = 1; }\n", fatal),
+                sourceModule("Library", withLast(LIBRARY, BROKEN), budget))));
+
+        assertTrue(fatal.isAbortDesired() && budget.isAbortDesired());
+        assertEquals(Status.FAILED, build.outcome("Lost").orElseThrow().status(), fatal::toString);
+        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status(), budget::toString);
+    }
+
+    @Test
+    void aModuleThatNeedsACancelledModuleHearsThatItWasCancelled() throws IOException {
+        var importer = new ErrorList(25);
+        var build    = support.compileModuleSet(new ModuleSet(List.of(
+                sourceModule("Importer", IMPORTER, importer),
+                sourceModule("Library", LIBRARY, ErrorListener.cancellable(new ErrorList(25), () -> true)))));
+
+        assertEquals(Status.CANCELLED, build.outcome("Library").orElseThrow().status());
+        assertEquals(Status.SKIPPED, build.outcome("Importer").orElseThrow().status());
+        assertEquals(Set.of("Library"), build.outcome("Importer").orElseThrow().failedDependencies());
+        assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_CANCELLED), codes(importer));
+    }
+
+    @Test
+    void aSetWhoseListenersAllAskToStopIsNotPlannedAndHearsNothing() throws IOException {
+        var heard = new ArrayList<String>();
+        var errs  = new HashMap<String, ErrorList>();
+        var stop  = new ArrayList<SourceModule>();
+        for (var name : List.of("Importer", "Library")) {
+            var list = errs.computeIfAbsent(name, _ -> new ErrorList(25));
+            stop.add(sourceModule(name, name.equals("Importer") ? IMPORTER : LIBRARY, ErrorListener.cancellable(list, () -> true)));
+        }
+        var build = support.compileModuleSet(new ModuleSet(stop), planner(Map.of(), heard));
+
+        assertTrue(build.outcomes().stream().allMatch(outcome -> outcome.status() == Status.CANCELLED), build.outcomes()::toString);
+        // no plan: only the outcomes, in the order given, as modules that did not load have no imports
+        assertEquals(List.of("finished Importer CANCELLED without", "finished Library CANCELLED without"), heard);
+        assertTrue(errs.values().stream().allMatch(list -> list.getErrors().isEmpty()), errs::toString);
+    }
+
+    @Test
+    void aFailedModuleStillGivesTheHostWhatItsAttemptProduced() throws IOException {
+        var compilations = new HashMap<String, Compilation>();
+        var errs = new HashMap<String, ErrorList>();
+        support.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY.replace("\"positive\"", "missing()"), errs))),
+                new ModuleSet.Planner() {
+                    @Override
+                    public Plan plan(ModuleSet.Turn turn) {
+                        return Plan.COMPILE;
+                    }
+
+                    @Override
+                    public void finished(ModuleSet.Done done) {
+                        compilations.put(done.outcome().name(), done.compilation());
+                    }
+                });
+        var compilation = compilations.get("Library");
+        assertNotNull(compilation);
+        assertNull(compilation.module());
+        assertNotNull(compilation.file());
+        assertNotNull(compilation.parsed());
+    }
+
+    @Test
+    void theSameSetCompilesToTheSameBytesTwice() throws IOException {
+        var once   = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Importer", IMPORTER, new HashMap<>()),
+                sourceModule("Library", LIBRARY, new HashMap<>()))));
+        var again  = support.compileModuleSet(new ModuleSet(List.of(sourceModule("Importer", IMPORTER, new HashMap<>()),
+                sourceModule("Library", LIBRARY, new HashMap<>()))));
+        var first  = once.write(work.resolve("once").toFile(), Naming.SOURCE_FILE);
+        var second = again.write(work.resolve("again").toFile(), Naming.SOURCE_FILE);
+        for (int i = 0; i < first.size(); ++i) {
+            assertArrayEquals(Files.readAllBytes(first.get(i).toPath()), Files.readAllBytes(second.get(i).toPath()),
+                    first.get(i)::getName);
+        }
+    }
+
+    // ----- helpers -------------------------------------------------------------------------------
+
+    private record Compiled(Outcome outcome, ErrorList errs) {}
+
+    private Compiled compileWith(ModuleSet.Warnings warnings, String source) throws IOException {
+        var errs  = new ErrorList(25);
+        var build = support.compileModuleSet(new ModuleSet(
+                List.of(sourceModule("Warned", source, errs)),
+                null, ModuleSet.Options.DEFAULT.withWarnings(warnings)));
+        return new Compiled(build.outcomes().getFirst(), errs);
+    }
+
+    /**
+     * A module in a directory of its own, whose listener goes into {@code errs} under its name.
+     */
+    private SourceModule sourceModule(String name, String source, Map<String, ErrorList> errs) throws IOException {
+        return sourceModule(name, source, errs.computeIfAbsent(name, _ -> new ErrorList(25)));
+    }
+
+    /**
+     * A module in a directory of its own, whose supplier makes a new ModuleInfo of it each time.
+     */
+    private SourceModule sourceModule(String name, String source, ErrorListener errs) throws IOException {
+        var file = write(name, source);
+        return new SourceModule(() -> new ModuleInfo(file, false), errs);
+    }
+
+    /**
+     * A module in a directory of its own that may see only the modules of the set given.
+     */
+    private SourceModule seeing(String name, String source, ErrorListener errs, ModuleSet.Visibility visible) throws IOException {
+        var file = write(name, source);
+        return new SourceModule(() -> new ModuleInfo(file, false), errs, visible);
+    }
+
+    /**
+     * @return the bytes of the file that the module compiles to, as a host keeps them to reuse it
+     */
+    private byte[] compiledBytes(String name, String source) throws IOException {
+        var build = support.compileModuleSet(new ModuleSet(List.of(sourceModule(name, source, new HashMap<>()))));
+        assertTrue(build.succeeded(), name);
+        return build.outcomes().getFirst().file().bytes();
+    }
+
+    private File write(String name, String source) throws IOException {
+        var dir = Files.createDirectories(work.resolve("src").resolve(name + "-" + sources++));
+        return Files.writeString(dir.resolve(name + ".x"), source).toFile();
+    }
+
+    /**
+     * @return the module's source with a declaration added before its last brace
+     */
+    private static String withLast(String module, String declaration) {
+        return module.substring(0, module.lastIndexOf('}')) + declaration + "\n";
+    }
+
+    private static Map<String, Integer> counts(Map<String, AtomicInteger> asked) {
+        var counts = new HashMap<String, Integer>();
+        asked.forEach((name, count) -> counts.put(name, count.get()));
+        return counts;
+    }
+
+    private static List<String> names(ModuleSetBuild build) {
+        return build.outcomes().stream().map(Outcome::name).toList();
+    }
+
+    private static List<String> codes(ErrorList errs) {
+        return errs.getErrors().stream().map(ErrorListener.ErrorInfo::getCode).toList();
+    }
+
+    private ModuleSet.Planner planner(Map<String, Plan> plans, List<String> heard) {
+        return new ModuleSet.Planner() {
+            @Override
+            public Plan plan(ModuleSet.Turn turn) {
+                heard.add("plan " + turn.name());
+                return plans.getOrDefault(turn.name(), Plan.COMPILE);
+            }
+
+            @Override
+            public void finished(ModuleSet.Done done) {
+                var outcome = done.outcome();
+                heard.add("finished " + outcome.name() + " " + outcome.status() + (done.compilation() == null ? " without" : " with"));
+            }
+        };
+    }
+}
diff --git a/javatools/src/test/java/org/xvm/api/harness/XdkModuleSetHarness.java b/javatools/src/test/java/org/xvm/api/harness/XdkModuleSetHarness.java
new file mode 100644
index 0000000000..7ccd1885f4
--- /dev/null
+++ b/javatools/src/test/java/org/xvm/api/harness/XdkModuleSetHarness.java
@@ -0,0 +1,299 @@
+package org.xvm.api.harness;
+
+import java.io.File;
+import java.io.IOException;
+
+import java.lang.management.ManagementFactory;
+import java.lang.management.MemoryPoolMXBean;
+import java.lang.management.MemoryType;
+
+import java.nio.file.Files;
+import java.nio.file.Path;
+
+import java.time.Instant;
+
+import java.util.ArrayList;
+import java.util.Arrays;
+import java.util.LinkedHashMap;
+import java.util.List;
+import java.util.Map;
+import java.util.Optional;
+import java.util.TreeMap;
+
+import java.util.concurrent.TimeUnit;
+
+import java.util.stream.Stream;
+
+import org.xvm.api.EmbeddingSupport;
+import org.xvm.api.ModuleSet;
+import org.xvm.api.ModuleSet.Plan;
+import org.xvm.api.ModuleSet.SourceModule;
+import org.xvm.api.ModuleSetBuild;
+import org.xvm.api.ModuleSetBuild.Outcome;
+
+import org.xvm.asm.Component;
+import org.xvm.asm.DirRepository;
+import org.xvm.asm.ErrorList;
+import org.xvm.asm.FileStructure;
+import org.xvm.asm.ModuleRepository;
+
+import org.xvm.compiler.BuildRepository;
+
+/**
+ * Compiles the XDK's libraries in one JVM through {@link EmbeddingSupport#compileModuleSet}, times
+ * it, and checks what it wrote against what Gradle's build of the same sources wrote. Not a test:
+ * it needs the XDK built by Gradle first ({@code ./gradlew xdk:installDist}), and more heap than
+ * the test task gives. Its package is not the API's, which the javatools jar seals. From the
+ * repository's root, after {@code ./gradlew :javatools:testClasses}:
+ *
+ * <pre>
+ * java -Xmx4g -cp xdk/build/install/xdk/javatools/javatools.jar:javatools/build/classes/java/test \
+ *     org.xvm.api.harness.XdkModuleSetHarness . build/module-set-harness all 3
+ * </pre>
+ *
+ * <p>The arguments are the repository's root, a directory to write to, what to compile, and how
+ * many times to compile it in the JVM, the first time being the JVM's first. {@code all} compiles
+ * every module of the XDK from source, {@code ecstasy.xtclang.org} and {@code mack.xtclang.org}
+ * together, with an empty core repository; {@code libraries} compiles the libraries alone, against
+ * the {@code ecstasy.xtc} and {@code mack.xtc} that Gradle built, as the measurement of
+ * doc/errs/remaining.md, section 7, did. Each module is stamped with the version and the time of
+ * Gradle's {@code ecstasy.xtc}.
+ */
+public final class XdkModuleSetHarness {
+    private XdkModuleSetHarness() {}
+
+    /**
+     * A module of the XDK: its source file, the resource directories Gradle passes for it, and the
+     * file Gradle compiled it to.
+     */
+    private record Library(File source, List<File> resources, File gradle) {}
+
+    public static void main(String[] args) throws IOException {
+        var root  = new File(args.length > 0 ? args[0] : ".").getCanonicalFile();
+        var out   = new File(args.length > 1 ? args[1] : "build/module-set-harness");
+        var all   = !(args.length > 2 && args[2].equals("libraries"));
+        int times = args.length > 3 ? Integer.parseInt(args[3]) : 3;
+
+        var libraries = libraries(root, all);
+        var gradleEcstasy = new FileStructure(new File(root, "lib_ecstasy/build/xtc/main/lib/ecstasy.xtc")).getModule();
+        var options = ModuleSet.Options.DEFAULT.withVersion(gradleEcstasy.getVersion());
+        if (gradleEcstasy.getTimestamp() != null) {
+            options = options.withTimestamp(Instant.parse(gradleEcstasy.getTimestamp().getValueString()
+                    .replaceAll("^.*'(.*)'.*$", "$1")));
+        }
+        ModuleRepository core = all
+                ? new BuildRepository()
+                : new DirRepository(new File(root, "lib_ecstasy/build/xtc/main/lib"), true);
+
+        System.out.printf("%d modules, %s, version %s, %d times%n", libraries.size(),
+                all ? "all from source" : "libraries against Gradle's ecstasy.xtc", options.version().orElseThrow(), times);
+        try (var support = new EmbeddingSupport(core)) {
+            ModuleSetBuild last = null;
+            for (int time = 1; time <= times; ++time) {
+                var errs    = new LinkedHashMap<String, ErrorList>();
+                var modules = libraries.stream()
+                        .map(library -> {
+                            var list = new ErrorList(100);
+                            errs.put(library.source().getName(), list);
+                            return SourceModule.of(library.source(), library.resources(), list);
+                        })
+                        .toList();
+                var timer   = new Timer(modules.size(), time == times ? XdkModuleSetHarness::histogram : () -> {});
+                var pools   = ManagementFactory.getMemoryPoolMXBeans().stream()
+                        .filter(pool -> pool.getType() == MemoryType.HEAP)
+                        .toList();
+                // nothing of the compile before is kept during this one
+                last = null;
+                pools.forEach(MemoryPoolMXBean::resetPeakUsage);
+                long start = System.nanoTime();
+                last = support.compileModuleSet(new ModuleSet(modules, null, options), timer);
+                long millis = (System.nanoTime() - start) / 1_000_000;
+                var runtime = Runtime.getRuntime();
+                // the pools' peaks, summed: no more than that was in use at once, whatever the collector did
+                long peak = pools.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
+                System.out.printf("compile %d: %.1f s, %s, heap in use after %d MB, pools' peaks %d MB%n", time,
+                        millis / 1000.0, last.succeeded() ? "succeeded" : "FAILED",
+                        (runtime.totalMemory() - runtime.freeMemory()) >> 20, peak >> 20);
+                System.out.println("  " + timer);
+                if (!last.succeeded()) {
+                    errs.forEach((name, list) -> {
+                        if (list.hasSeriousErrors()) {
+                            System.out.println("  " + name + ": " + list.getErrors());
+                        }
+                    });
+                    System.exit(1);
+                }
+            }
+
+            var written = last.write(out, ModuleSetBuild.Naming.SOURCE_FILE);
+            System.out.printf("wrote %d modules to %s%n", written.size(), out);
+            compare(last, libraries, out);
+        }
+    }
+
+    /**
+     * Write the class histogram of the JVM's live objects, which {@code jcmd} takes after a full
+     * collection, into the file that the system property {@code harness.histogram} names, if it
+     * names one: a figure of what a compile holds, not a test.
+     */
+    private static void histogram() {
+        var file = System.getProperty("harness.histogram");
+        if (file == null) {
+            return;
+        }
+        var jcmd = ProcessHandle.current().info().command()
+                .map(java -> new File(new File(java).getParentFile(), "jcmd").getPath())
+                .orElse("jcmd");
+        try {
+            var process = new ProcessBuilder(jcmd, String.valueOf(ProcessHandle.current().pid()), "GC.class_histogram")
+                    .redirectErrorStream(true)
+                    .redirectOutput(new File(file))
+                    .start();
+            if (!process.waitFor(5, TimeUnit.MINUTES)) {
+                process.destroyForcibly();
+                System.out.println("  the histogram took more than five minutes");
+            }
+        } catch (IOException e) {
+            System.out.println("  no histogram: " + e);
+        } catch (InterruptedException e) {
+            Thread.currentThread().interrupt();
+        }
+    }
+
+    /**
+     * The XDK's modules, as Gradle's build compiles them: each library's module files, and for
+     * {@code all} also the core library's, with the turtle, and the native bridge.
+     */
+    private static List<Library> libraries(File root, boolean all) throws IOException {
+        var result = new ArrayList<Library>();
+        if (all) {
+            var resources = List.of(new File(root, "lib_ecstasy/build/xtc/main/resources"));
+            var gradle    = new File(root, "lib_ecstasy/build/xtc/main/lib");
+            result.add(new Library(new File(root, "lib_ecstasy/src/main/x/ecstasy.x"), resources, new File(gradle, "ecstasy.xtc")));
+            result.add(new Library(new File(root, "javatools_turtle/src/main/resources/mack.x"), resources, new File(gradle, "mack.xtc")));
+            result.add(new Library(new File(root, "javatools_bridge/src/main/x/_native.x"), List.of(),
+                    new File(root, "javatools_bridge/build/xtc/main/lib/_native.xtc")));
+        }
+        try (Stream<Path> dirs = Files.list(root.toPath())) {
+            for (var dir : dirs.map(Path::toFile).filter(file -> file.getName().startsWith("lib_")
+                    && !file.getName().equals("lib_ecstasy")).sorted().toList()) {
+                var sources = new File(dir, "src/main/x").listFiles((_, name) -> name.endsWith(".x"));
+                if (sources == null) {
+                    continue;
+                }
+                Arrays.sort(sources);
+                for (var source : sources) {
+                    var name = source.getName().replace(".x", ".xtc");
+                    result.add(new Library(source, List.of(), new File(dir, "build/xtc/main/lib/" + name)));
+                }
+            }
+        }
+        return List.copyOf(result);
+    }
+
+    /**
+     * Compare what the harness wrote with what Gradle wrote: byte for byte, and where the bytes
+     * differ, component by component.
+     */
+    private static void compare(ModuleSetBuild build, List<Library> libraries, File out) throws IOException {
+        int same = 0;
+        var differ = new ArrayList<String>();
+        for (var library : libraries) {
+            var name    = library.gradle().getName();
+            var ours    = new File(out, name);
+            byte[] mine = Files.readAllBytes(ours.toPath());
+            byte[] them = Files.readAllBytes(library.gradle().toPath());
+            if (Arrays.equals(mine, them)) {
+                ++same;
+            } else {
+                var structure = structure(new FileStructure(ours, false));
+                var expected  = structure(new FileStructure(library.gradle(), false));
+                differ.add(name + " (" + mine.length + " against " + them.length + " bytes; structure "
+                        + (structure.equals(expected) ? "the same" : "differs at " + firstDifference(structure, expected)) + ")");
+            }
+        }
+        System.out.printf("byte-identical to Gradle's: %d of %d%n", same, libraries.size());
+        differ.forEach(line -> System.out.println("  differs: " + line));
+        System.out.println("groups: " + build.outcomes().stream()
+                .filter(outcome -> outcome.group().getFirst().equals(outcome.name()))
+                .map(outcome -> outcome.group().size() == 1 ? outcome.name() : outcome.group().toString())
+                .toList());
+    }
+
+    /**
+     * Every component's identity and format, by path, with the compiler's numbered {@code _} names
+     * made equal.
+     */
+    private static Map<String, String> structure(FileStructure file) {
+        var result = new TreeMap<String, String>();
+        collect(file.getModule(), "", result);
+        return result;
+    }
+
+    private static void collect(Component component, String path, Map<String, String> result) {
+        var id   = component.getIdentityConstant().getValueString().replaceAll("_:\\d+", "_:#");
+        var here = path + "/" + id;
+        result.put(here, component.getFormat() + " " + component.getAccess());
+        component.children().forEach(child -> collect(child, here, result));
+    }
+
+    private static String firstDifference(Map<String, String> ours, Map<String, String> gradle) {
+        return Stream.concat(ours.keySet().stream(), gradle.keySet().stream())
+                .filter(key -> !Optional.ofNullable(ours.get(key)).equals(Optional.ofNullable(gradle.get(key))))
+                .findFirst()
+                .orElse("?");
+    }
+
+    /**
+     * Each group's time, from the end of the one before it to its own end, which includes its
+     * modules' loading only for the first.
+     */
+    private static final class Timer
+            implements ModuleSet.Planner {
+        private final Map<String, Long> millis = new LinkedHashMap<>();
+        private final int               modules;
+        private final Runnable          lastPlan;
+        private long last = System.nanoTime();
+        private int  plans;
+
+        /**
+         * @param modules   how many modules the set has, each of which the call plans
+         * @param lastPlan  what to do as the call plans its last module, as the last group begins,
+         *                  or, with the system property harness.histogramAtFirst, its first
+         */
+        Timer(int modules, Runnable lastPlan) {
+            this.modules  = modules;
+            this.lastPlan = lastPlan;
+        }
+
+        @Override
+        public Plan plan(ModuleSet.Turn turn) {
+            if (plans == 0) {
+                // the call has loaded every module and ordered them
+                millis.put("loaded and ordered", (System.nanoTime() - last) / 1_000_000);
+                last = System.nanoTime();
+            }
+            // with the system property harness.histogramAtFirst, as the first group begins instead
+            if (++plans == (Boolean.getBoolean("harness.histogramAtFirst") ? 1 : modules)) {
+                lastPlan.run();
+            }
+            return Plan.COMPILE;
+        }
+
+        @Override
+        public void finished(ModuleSet.Done done) {
+            var  outcome = done.outcome();
+            long now     = System.nanoTime();
+            if (outcome.group().getFirst().equals(outcome.name())) {
+                millis.put(outcome.group().size() == 1 ? outcome.name() : String.join("+", outcome.group()),
+                        (now - last) / 1_000_000);
+                last = now;
+            }
+        }
+
+        @Override
+        public String toString() {
+            return millis.toString();
+        }
+    }
+}
diff --git a/javatools/src/test/java/org/xvm/asm/SharedCompilerStateTest.java b/javatools/src/test/java/org/xvm/asm/SharedCompilerStateTest.java
new file mode 100644
index 0000000000..3e64c6c9d8
--- /dev/null
+++ b/javatools/src/test/java/org/xvm/asm/SharedCompilerStateTest.java
@@ -0,0 +1,31 @@
+package org.xvm.asm;
+
+import static org.junit.jupiter.api.Assertions.assertInstanceOf;
+import static org.junit.jupiter.api.Assertions.assertTrue;
+
+import java.lang.reflect.Modifier;
+
+import java.util.concurrent.ConcurrentHashMap;
+
+import org.junit.jupiter.api.Test;
+
+import org.xvm.asm.constants.TypeConstant;
+
+/**
+ * The compiler's JVM-wide state, which compiles on different EmbeddingSupport instances share at
+ * the same time, is safe to share: the cache of rejected isA() recursions is a concurrent set, and
+ * the empty argument array cannot be replaced.
+ */
+class SharedCompilerStateTest {
+    @Test
+    void theRecursionCacheIsAConcurrentSet() throws ReflectiveOperationException {
+        var field = TypeConstant.class.getDeclaredField("s_setRecursions");
+        field.setAccessible(true);
+        assertInstanceOf(ConcurrentHashMap.KeySetView.class, field.get(null));
+    }
+
+    @Test
+    void theEmptyArgumentArrayIsFinal() throws NoSuchFieldException {
+        assertTrue(Modifier.isFinal(Op.class.getField("NO_ARGS").getModifiers()));
+    }
+}
diff --git a/javatools/src/test/java/org/xvm/runtime/ServiceShutdownTest.java b/javatools/src/test/java/org/xvm/runtime/ServiceShutdownTest.java
index 00905c1bac..425d39ebe0 100644
--- a/javatools/src/test/java/org/xvm/runtime/ServiceShutdownTest.java
+++ b/javatools/src/test/java/org/xvm/runtime/ServiceShutdownTest.java
@@ -85,12 +85,12 @@ public class ServiceShutdownTest {
     static void startRuntime() throws Exception {
         URL modules = ServiceShutdownTest.class.getResource("/xdk-modules");
         assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
-        // an interpreter of the test's own, as the API's tests make: its constructor is the API package's
-        var make = EmbeddingSupport.class.getDeclaredConstructor();
-        make.setAccessible(true);
-        connector = make.newInstance()
-                .configure(new DirRepository(new File(modules.toURI()), true), null)
-                .ensureConnector();
+        // an interpreter of the test's own, as the API's tests make; it starts it as runs do, through
+        // the API package's ensureConnector, and closing the instance shuts it down
+        support = new EmbeddingSupport(new DirRepository(new File(modules.toURI()), true));
+        var ensure = EmbeddingSupport.class.getDeclaredMethod("ensureConnector");
+        ensure.setAccessible(true);
+        var connector = (Connector) ensure.invoke(support);
         var field = connector.getClass().getDeclaredField("f_containerNative");
         field.setAccessible(true);
         container = (NativeContainer) field.get(connector);
@@ -98,9 +98,9 @@ public class ServiceShutdownTest {
 
     @AfterAll
     static void stopRuntime() {
-        connector.shutdown();
+        support.close();
     }
 
-    private static Connector       connector;
-    private static NativeContainer container;
+    private static EmbeddingSupport support;
+    private static NativeContainer  container;
 }
diff --git a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildInputsTest.kt b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildInputsTest.kt
index 09d684df56..b69a164d4a 100644
--- a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildInputsTest.kt
+++ b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildInputsTest.kt
@@ -4,6 +4,7 @@ import org.assertj.core.api.Assertions.assertThat
 import org.junit.jupiter.api.Test
 import org.junit.jupiter.api.io.TempDir
 import org.xvm.lsp.adapter.xdk.XdkSourceModule
+import org.xvm.lsp.model.Diagnostic
 import org.xvm.testing.awaited
 import java.nio.file.Path
 import java.util.concurrent.atomic.AtomicInteger
@@ -45,7 +46,32 @@ class EmbeddedBuildInputsTest {
         }
     }
 
+    @Test
+    fun `a build whose files change on disk while each of its compiles runs stops, and says why`(
+        @TempDir directory: Path,
+    ) {
+        CompilerTestSupport.configure()
+        val workspace = directory.toRealPath()
+        val sources = workspace.resolve("src/main/x")
+        val app = sources.resolve("App.x").apply { parent.createDirectories() }.apply { writeText(APP) }
+        val part = sources.resolve("App/Part.x").apply { parent.createDirectories() }.apply { writeText(PART) }
+        val compiles = AtomicInteger()
+        // the editor saves Part.x again once each of the build's compiles has read the module's files
+        hookedAdapter { part.writeText("$PART// saved ${compiles.incrementAndGet()}\n") }.use {
+            it.initializeWorkspace(listOf(workspace.toString()))
+            it.replaceSourceModules(listOf(XdkSourceModule("App", app.toUri().toString())))
+            val build = it.buildAsync("App", rebuild = false).awaited()
+
+            assertThat(build.cancelled).isTrue()
+            assertThat(build.diagnostics.map { diagnostic -> diagnostic.code }).containsExactly(Diagnostic.Codes.BUILD_INPUTS_CHANGED)
+            assertThat(compiles.get()).isEqualTo(MAX_BUILD_ATTEMPTS)
+        }
+    }
+
     private companion object {
+        /** XdkAdapter's attempts at a build whose files change while it compiles. */
+        const val MAX_BUILD_ATTEMPTS = 3
+
         const val APP = "module App {\n    Int run() = Part.half(8);\n}\n"
 
         // a division, which the lexer cannot tell from a file literal's path, makes the source directory a resource
diff --git a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildOutcomeTest.kt b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildOutcomeTest.kt
new file mode 100644
index 0000000000..2d57ba6d3b
--- /dev/null
+++ b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/EmbeddedBuildOutcomeTest.kt
@@ -0,0 +1,149 @@
+package org.xvm.lsp.adapter
+
+import org.assertj.core.api.Assertions.assertThat
+import org.junit.jupiter.api.Test
+import org.junit.jupiter.api.io.TempDir
+import org.xvm.api.EmbeddingSupport
+import org.xvm.api.ModuleSet
+import org.xvm.api.ModuleSetBuild
+import org.xvm.lsp.adapter.xdk.XdkAdapter
+import org.xvm.lsp.adapter.xdk.XdkBuildResult
+import org.xvm.lsp.adapter.xdk.XdkBuiltModule
+import org.xvm.lsp.adapter.xdk.XdkSourceModule
+import org.xvm.lsp.model.Diagnostic
+import org.xvm.testing.awaited
+import java.io.File
+import java.net.URI
+import java.nio.file.Path
+import java.util.concurrent.atomic.AtomicBoolean
+
+/**
+ * An embedded build answers each module as the embedding's compile of its module set did, and each module sees only its
+ * own configured closure there, as in a compile of its own and in Gradle's build: a module is never reported built from
+ * an earlier compile where the embedding skipped it, and one that imports a project module that its configuration does
+ * not declare fails, and hears that a dependency on that module is missing, so that no module is reused against a module
+ * it was never keyed by.
+ */
+class EmbeddedBuildOutcomeTest {
+    @TempDir lateinit var directory: Path
+
+    @Test
+    fun `a module that the embedding skips is not reported built from an earlier compile of the same inputs`() {
+        CompilerTestSupport.configure()
+        val library = directory.source("Library", LIBRARY)
+        val user = directory.source("User", user("User"))
+        val skipUser = AtomicBoolean()
+        skipping(skipUser).use { adapter ->
+            adapter.replaceSourceModules(
+                listOf(XdkSourceModule("Library", library), XdkSourceModule("User", user, setOf("Library"))),
+            )
+            val first = adapter.buildAsync("User", rebuild = false).awaited()
+            assertThat(first.module("User").succeeded).describedAs(first.diagnostics.toString()).isTrue()
+
+            // the embedding skips User for its failed dependency, while the server keeps User's earlier success
+            skipUser.set(true)
+            val second = adapter.buildAsync("User", rebuild = false).awaited()
+            val skipped = second.module("User")
+            assertThat(skipped.succeeded).isFalse()
+            assertThat(skipped.reused).isFalse()
+            assertThat(skipped.artifact).isNull()
+            assertThat(second.diagnostics.filter { it.location.uri == user }.map { it.code })
+                .containsExactly(Diagnostic.Codes.DEPENDENCY_FAILED)
+        }
+    }
+
+    @Test
+    fun `a module that imports a project module its configuration does not declare hears that a dependency on it is missing`() {
+        CompilerTestSupport.configure()
+        val library = directory.source("Library", LIBRARY)
+        // Undeclared imports Library, which its configuration leaves out, as a Gradle project without the dependency does
+        val undeclared = directory.source("Undeclared", user("Undeclared"))
+        val top = directory.source("Top", TOP)
+        XdkAdapter().use { adapter ->
+            adapter.replaceSourceModules(
+                listOf(
+                    XdkSourceModule("Library", library),
+                    XdkSourceModule("Undeclared", undeclared),
+                    XdkSourceModule("Top", top, setOf("Library", "Undeclared")),
+                ),
+            )
+            val first = adapter.buildAsync("Top", rebuild = false).awaited()
+            assertThat(first.module("Library").succeeded).isTrue()
+            assertThat(first.module("Undeclared").succeeded).isFalse()
+            assertThat(first.diagnostics.filter { it.location.uri == undeclared }.map { it.code }).contains(NOT_VISIBLE)
+            assertThat(first.module("Top").succeeded).isFalse()
+
+            // after a change of Library that Undeclared no longer compiles against, Undeclared is still not built
+            File(URI(library)).writeText(LIBRARY.replace("Int value()", "String value()").replace("= 1", "= \"one\""))
+            adapter.didChangeWatchedFile(library, 2)
+            val second = adapter.buildAsync("Top", rebuild = false).awaited()
+            assertThat(second.module("Undeclared").succeeded).isFalse()
+            assertThat(second.module("Undeclared").artifact).isNull()
+            assertThat(second.diagnostics.filter { it.location.uri == undeclared }.map { it.code }).contains(NOT_VISIBLE)
+        }
+    }
+
+    /**
+     * An adapter whose embedded builds tell the server that the embedding skipped User for its failed dependency Library
+     * once [skipUser] is set, whatever the embedding did with it.
+     */
+    private fun skipping(skipUser: AtomicBoolean): XdkAdapter {
+        val support = EmbeddingSupport.instance()
+        return XdkAdapter(
+            { source, repository, errors -> support.compileModule(source, repository, errors) },
+            { sources, repository, errors -> support.compileModule(sources, repository, errors) },
+            { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
+            compileSet = { set, planner ->
+                support.compileModuleSet(
+                    set,
+                    object : ModuleSet.Planner {
+                        override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan = planner.plan(turn)
+
+                        override fun finished(done: ModuleSet.Done) {
+                            val outcome = done.outcome()
+                            planner.finished(
+                                if (skipUser.get() && outcome.name() == "User") {
+                                    ModuleSet.Done(
+                                        ModuleSetBuild.Outcome(
+                                            outcome.sourceModule(),
+                                            outcome.name(),
+                                            outcome.source(),
+                                            outcome.sourceFile(),
+                                            ModuleSetBuild.Status.SKIPPED,
+                                            null,
+                                            outcome.group(),
+                                            setOf("Library"),
+                                        ),
+                                        null,
+                                        done.errs(),
+                                    )
+                                } else {
+                                    done
+                                },
+                            )
+                        }
+                    },
+                )
+            },
+        )
+    }
+
+    private fun XdkBuildResult.module(name: String): XdkBuiltModule = modules.single { it.name == name }
+
+    private companion object {
+        /**
+         * The embedding's "imports a module that it may not see": the server knows that the module is in the build, where
+         * Gradle's own build can only say "Cannot find a module", COMPILER-24, as the module is not on its module path.
+         */
+        const val NOT_VISIBLE = "EMB-16"
+
+        const val LIBRARY = "module Library { static Int value() = 1; }\n"
+
+        const val TOP =
+            "module Top {\n    package lib import Library;\n    package undeclared import Undeclared;\n\n" +
+                "    Int run() = lib.value() + undeclared.twice();\n}\n"
+
+        /** A module that imports Library and uses its value as an Int. */
+        fun user(name: String) = "module $name {\n    package lib import Library;\n\n    Int twice() = lib.value() * 2;\n}\n"
+    }
+}
diff --git a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/HookedAdapter.kt b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/HookedAdapter.kt
index 7ab65d1e5a..cd09f52731 100644
--- a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/HookedAdapter.kt
+++ b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/HookedAdapter.kt
@@ -1,12 +1,14 @@
 package org.xvm.lsp.adapter
 
 import org.xvm.api.EmbeddingSupport
+import org.xvm.api.ModuleSet
+import org.xvm.api.ModuleSetBuild
 import org.xvm.lsp.adapter.xdk.XdkAdapter
 import org.xvm.tool.ModuleInfo
 
 /**
  * An adapter that compiles and analyzes with the embedding, as the server's does, and runs [beforeCompile] with the sources
- * of each module compile before it: so a test counts the compiles, or holds one.
+ * of each module compile before it, an editor's or a build's: so a test counts the compiles, or holds one.
  */
 internal fun hookedAdapter(beforeCompile: (ModuleInfo) -> Unit): XdkAdapter {
     val support = EmbeddingSupport.instance()
@@ -17,5 +19,27 @@ internal fun hookedAdapter(beforeCompile: (ModuleInfo) -> Unit): XdkAdapter {
             support.compileModule(sources, repository, errors)
         },
         { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
+        compileSet = hookedSet(support) { beforeCompile(it.sources.get()) },
     )
 }
+
+/**
+ * The embedding's module-set compile, as an embedded build calls it, which runs [beforeCompile] with each module that is
+ * to compile, before its group compiles, as a test's hook of an editor's compile runs before it. A hook that needs the
+ * module's sources asks the source module's supplier, which answers a replay of its own.
+ */
+internal fun hookedSet(
+    support: EmbeddingSupport,
+    beforeCompile: (ModuleSet.SourceModule) -> Unit,
+): (ModuleSet, ModuleSet.Planner) -> ModuleSetBuild =
+    { set, planner ->
+        support.compileModuleSet(
+            set,
+            object : ModuleSet.Planner {
+                override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan =
+                    planner.plan(turn).also { if (it is ModuleSet.Plan.Compile) beforeCompile(turn.sourceModule()) }
+
+                override fun finished(done: ModuleSet.Done) = planner.finished(done)
+            },
+        )
+    }
diff --git a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/XdkLibrariesTest.kt b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/XdkLibrariesTest.kt
index be4e66b464..e0e362ca9f 100644
--- a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/XdkLibrariesTest.kt
+++ b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/adapter/XdkLibrariesTest.kt
@@ -37,6 +37,11 @@ import java.util.zip.ZipFile
 class XdkLibrariesTest {
     @TempDir lateinit var directory: Path
 
+    @Test
+    fun `the server's embedding of the bundle is the process default, one object over the bundle's repository`() {
+        assertThat(XdkLibraries.support).isSameAs(EmbeddingSupport.instance())
+    }
+
     @Test
     fun `the production bundle resolves the complete distribution library set`() {
         val names =
diff --git a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/run/EmbeddedExecutionTest.kt b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/run/EmbeddedExecutionTest.kt
index c68f52c762..b9f5d184ec 100644
--- a/lang/lsp-server/src/test/kotlin/org/xvm/lsp/run/EmbeddedExecutionTest.kt
+++ b/lang/lsp-server/src/test/kotlin/org/xvm/lsp/run/EmbeddedExecutionTest.kt
@@ -21,10 +21,12 @@ import org.slf4j.LoggerFactory
 import org.xvm.api.EmbeddingSupport
 import org.xvm.asm.DirRepository
 import org.xvm.asm.ErrorList
+import org.xvm.asm.ErrorListener
 import org.xvm.debug.ProgramEvents
 import org.xvm.lsp.Heavy
 import org.xvm.lsp.Slow
 import org.xvm.lsp.adapter.CompilerTestSupport
+import org.xvm.lsp.adapter.hookedSet
 import org.xvm.lsp.adapter.xdk.XdkAdapter
 import org.xvm.lsp.adapter.xdk.XdkBuild
 import org.xvm.lsp.adapter.xdk.XdkRunSettings
@@ -42,6 +44,7 @@ import org.xvm.lsp.server.XtcLanguageServer
 import org.xvm.lsp.server.launchStdio
 import org.xvm.testing.awaitUntil
 import org.xvm.testing.awaited
+import org.xvm.tool.ModuleInfo
 import java.io.ByteArrayInputStream
 import java.io.ByteArrayOutputStream
 import java.io.File
@@ -773,17 +776,21 @@ class EmbeddedExecutionTest {
         debounce: ((Runnable) -> Future<*>)? = null,
     ): XdkAdapter {
         val support = EmbeddingSupport.instance()
+        val hold = { sources: ModuleInfo, errors: ErrorListener ->
+            if (sources.simpleModuleName == module && compiling.complete(Unit)) {
+                awaitUntil("the stop's cancellation reaches the compile") { errors.isAbortDesired }
+                aborted.complete(Unit)
+            }
+        }
         return XdkAdapter(
             { source, repository, errors -> support.compileModule(source, repository, errors) },
             { sources, repository, errors ->
-                if (sources.simpleModuleName == module && compiling.complete(Unit)) {
-                    awaitUntil("the stop's cancellation reaches the compile") { errors.isAbortDesired }
-                    aborted.complete(Unit)
-                }
+                hold(sources, errors)
                 support.compileModule(sources, repository, errors)
             },
             { source, _, cursor, repository, errors -> support.analyzeIncomplete(source, cursor, repository, errors) },
             debounce,
+            hookedSet(support) { hold(it.sources.get(), it.errs) },
         )
     }
 
`````
