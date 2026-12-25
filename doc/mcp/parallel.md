# Compiling and running Ecstasy in parallel: what we want, and how to get there

Status: 2026-12-24. This document is the plan, and it tracks the work: section 6 is the task list,
section 10 the log. The public tracking issue is #1074. The analyses it builds on stay the evidence:
- [parallel-compiler.md](parallel-compiler.md): what compiles share, level by level, and the fixes;
- [parallel-runtime.md](parallel-runtime.md): the interpreter's JVM-wide state, and the refactor that removes it (#912).

Both come from the errs branch (doc commit f20d7bce9f, 2026-12-03). They were written before the
embedding stack took its final shape and before several fixes landed; section 9 says what of them
still holds. The path taken is the embedding stack as reworked on 2026-12-21 after Gene's review of
#872: `ModuleCompiler` compiles, `EmbeddingSupport` stays the singleton that runs modules.

Contents:
1. What we want
2. Where we stand
3. The singleton, and what it still forces
4. The easy and the hard parts
5. The path
6. Task list
7. Decisions
8. How to measure
9. What still holds in the two analyses
10. Log

---

## 1. What we want

| Goal | What it means | Why |
|---|---|---|
| **G1** Fast Gradle builds by default, without losing isolation | Compile tasks reuse a warm compiler, and a compiler crash, heap overrun or hang does not take the build down | `ATTACHED` (a fork per task) is safe and slow; `EMBEDDED` (in the daemon) is fast and shares the daemon's heap |
| **G2** One deserialized core per JVM | Every compile over the same XDK core reads one loaded copy of ecstasy, mack and `_native`, at the same time | Today concurrent compiles need a core each: `EMBEDDED` keeps a pool of 2 duplicate cores |
| **G3** The language server compiles in more than one lane | Library-copy compiles and queries run beside the project's compiles; a closure build compiles independent groups at once | Today one compile lane, with library copies preempted (`yieldCopyCompiles`) |
| **G4** Any host compiles concurrently, against any number of XDKs | Through `ModuleCompiler`, with no singleton involved | Done by #872's rework, for different core repositories; G2 extends it to one shared repository |
| **G5** Several runtimes in one JVM | Running needs no singleton; a host can compile while it runs | The interpreter keeps its state in JVM-wide statics (#912) |
| **G6** Do less work | Skip compiles whose inputs changed only below their API; keep warm state across builds | The biggest wins for incremental builds are compiles not run at all |

Not goals now:
- **Parallelism inside one compile** (level d): research only, section 4.1.
- **The JIT**: work in progress; its gaps are lifecycle, not statics (`parallel-runtime.md` appendix A).

---

## 2. Where we stand

### 2.1 The embedding stack, after Gene's review

Gene's suggestion on #872, accepted on 2026-12-21: keep `ModuleCompiler` as the API for compiling,
keep `EmbeddingSupport` the singleton that runs modules, and have its compile methods delegate. His
question, whether any use case needs to move runtime ownership between instances, has the answer
no: the Gradle daemon pools only compilers, and the language server uses the default instance.
The correction is posted on #872 (comment 7909986539).

| PR | What | State (local unless said) |
|---|---|---|
| #872 | `ModuleCompiler(coreRepo)` / `forModulePath(path)` holds the one compile pipeline (`compileModule`, `analyzeDeclarations`, `analyzeIncomplete`). Compilations over one core repository object take turns (`COMPILE_LOCKS`, a lock per repository object); over different repositories they run at once. `EmbeddingSupport` delegates its compile methods to a `ModuleCompiler` over its configured repository. A close from the report of a run's end is refused instead of deadlocking. | 4594177479 on 55a17d8ad5; full javatools suite green; pushed |
| #891 | `ModuleCompiler.compileModuleSet(set[, planner])`: groups in import order, per-module outcomes and files, a planner per module, cancellation through the planner. `EmbeddingSupport` delegates. | 9582e3dc15; 182 `org.xvm.api` tests green; pushed |
| #910 | The language server's closure builds make one `compileModuleSet` call | 6e8f17d3ab; 136 embedded tests, the whole server suite (2761) and both editors' playbooks (47 execution cases) green; pushed |
| #911 | Gradle `EMBEDDED`, opt-in: a compile-only class loader in the daemon, per javatools content and `enableAssertions`, never running a program; a pool of 2 `ModuleCompiler`s per core (1 below 1 GiB of heap); inputs shared by content; optionally kept between builds | afe4e23f6e; 144 plugin tests green, XDK 24/24 byte-identical; timings in 2.3; pushed |

### 2.2 Fixed on master since the analyses

| Fix | What it removed |
|---|---|
| #778 (2026-11-20) | A method's `_` variables and labels are numbered per method (`m_counter`), not by a JVM-wide counter; serial compiles in one JVM give the same bytes |
| #826 (2026-11-30) | The cache of rejected `isA()` recursions is a concurrent set; `Op.NO_ARGS` is final |
| #828 (2026-12-01) | The compiler's output no longer depends on `-ea` (#825) |
| #913 (2026-12-09) | A copied type gets its own TypeInfo rebuild count (it shared one `AtomicInteger` with the repository's type and every other copy, and a refusal leaked a count onto the repository); a copied method gets its own `Source` |

### 2.3 Evidence

- **Sharing one core repository, local branch `coresafe` (bf93f304af, 2026-12-09):** a census of
  what two compilations over one repository object share found exactly the two couplings #913
  fixed. With the lock off and the fixes in: 40 threads × 26 rounds, 1040 of 1040 compiles gave
  the serial bytes; 40 × 20 on one repository, 800 of 800, and 13 of 13 serially afterwards;
  16 × 30 cold, 480 of 480; with every core module made read-only (`ensureReadOnly`, `-da`), 128 of
  128; 40 threads with a compiled library as shared input, 800 of 800. Before the fix, 240 of 1040
  failed with "Infinite loop while producing a TypeInfo". Its `SharedCoreRepositoryCompileTest` is
  not on master.
- **Byte identity:** `EMBEDDED` writes the same bytes as `ATTACHED` for all 24 XDK modules
  (`bin/compare-embedded-xdk.sh`, 2026-12-21), and in the series for platform's 11.
- **Measurements, 2026-12-21, the reworked stack against master** (section 8 says how):

Warm, `-Xmx2g` daemons, modes and checkouts alternating in each round, at loads of 5 to 11, so indicative. Master is bb217a1501, the stack's base; the stack is #911's head (afe4e23f6e), with #872 and #891 below it.

| Mode | XDK, 22 compile tasks, rounds 1 to 3 | Platform, 11 compile tasks, rounds 1 to 3 |
|---|---|---|
| master, `ATTACHED` (the default) | 40.2, 37.2, 38.6 s | |
| master, `DIRECT` | 26.7, 26.2, 26.2 s | |
| stack, `ATTACHED` | 38.6, 38.4, 38.9 s | 12.8, 12.7, 12.5 s |
| stack, `EMBEDDED` | 16.5, 19.0, 18.6 s | 6.3, 6.2, 6.3 s |
| stack, `EMBEDDED` kept between builds (2nd to 4th build) | 13.9, 12.4, 11.8 s | 3.5, 3.2, 3.8 s |

- `EMBEDDED` compiles the XDK about 2.1 times as fast as master's default, and 1.5 times as fast as master's `DIRECT`; kept between builds, 3 times as fast. Platform compiles twice as fast, and 3.6 times kept.
- The stack's `ATTACHED` takes what master's does: the default path is unchanged.
- Byte identity: the XDK's 24 module files and platform's 299 `.xtc` files under its build directories, `EMBEDDED` against `ATTACHED`, all identical.

- **Earlier, in the EMBEDDED series** (warm, `-Xmx2g`, alternating modes):

| | `ATTACHED` | `DIRECT` | `EMBEDDED` | Kept between builds |
|---|---|---|---|---|
| XDK, 22 tasks | 36 to 40 s | 19 to 20 s | 16 to 18 s | 11 to 12 s |
| Platform, 11 tasks | 11 to 12 s | 12 to 13 s | 5.5 s | 3.3 to 4 s |

  A pool of 3 compilers per core gained nothing over 2: the XDK waits on its chain from ecstasy.

### 2.4 How each host compiles today

| Host | Where the compiler runs | What runs at once | Isolation |
|---|---|---|---|
| Gradle `ATTACHED` (default) | A forked JVM per compile task | Tasks, as Gradle schedules them | A process per task |
| Gradle `DIRECT` | The daemon, one loader per javatools | One compile at a time; runs and tests set interpreter statics in the daemon | None |
| Gradle `EMBEDDED` (#911) | The daemon, a compile-only loader | 2 compiles per core, each on its own copy of the core | A class loader; the heap is the daemon's |
| Language server | Its own JVM, through `EmbeddingSupport.instance()` | One compile lane; library copies are preempted | Programs run in up to 4 worker JVMs |
| `xtc` | Its own JVM | One compile | A process |

---

## 3. The singleton, and what it still forces

### 3.1 Why there is a singleton

`EmbeddingSupport.instance()` is one object per class loader, configured once with a core
repository. It exists because of the runtime: the interpreter keeps its state in JVM-wide static
fields, 285 per-runtime fields in 155 classes by `parallel-runtime.md`'s count (each template's
`INSTANCE`, `xBoolean.TRUE`, `xNullable.NULL`, cached compositions and types). A second
`NativeContainer` overwrites 281 of them, after which the first runtime's `False.toString()` returns
`"True"`. So a class loader holds one interpreter, and one connector, and the embedding API holds it
in a singleton.

Compiling never needed it. `asm`, `compiler`, `tool` and `api` have no non-final statics. #872's
rework takes compiling out of the singleton: a host compiles through any number of
`ModuleCompiler`s, and the singleton's compile methods are a convenience over one of them.

### 3.2 What it, and the turns, still force

| Workaround | Why it exists | What retires it |
|---|---|---|
| Compilations over one core repository object take turns | Shared state in the core modules (§4.1, level b) | Level (b): P2 |
| `EMBEDDED` keeps a pool of 2 duplicate cores | The turns: two compiles at once need two repository objects | Level (b), then one core shared by N compiles: P2.8 |
| The language server's single compile lane and its preemption of library copies | The turns, over the bundle's repository | Level (b), then two lanes: P3.2 |
| A compile-only class loader, apart from `DIRECT`'s | No compile may share a loader with an interpreter's statics | #912 for that reason; a loader per javatools content stays, since the daemon has to load the XDK's own javatools |
| The loader keyed by `enableAssertions` | `-ea` changed the output (#825) | #828 fixed the output; whether `-ea` should still mean "javatools asserts run" is D3 |
| The language server runs programs in worker JVMs | Runtime statics, and protection from hangs and `System.exit` | #912 removes the first reason only; D4 |
| `DIRECT` | Runs and tests in the daemon set interpreter statics there | Deprecate once `EMBEDDED` is in use: P1.6 |
| `EmbeddingSupport` as the one runtime per loader | Runtime statics | #912, then a runtime object per host: P5.8 |

The one-runtime claim between instances, the earlier #872's arbitration, is gone with the rework:
no host needed it.

---

## 4. The easy and the hard parts

### 4.1 The compiler, level by level

Each compile already works on private copies of everything it links: `LinkedRepository` with
read-through copies every module it loads into the attempt's own `BuildRepository`, and the copy
clones every component and re-registers every constant into a new pool. Linking, TypeInfos and
invalidation all happen on those copies. What compiles share is only the repository's loaded
source modules, which they read while copying, and whatever a shallow clone still references.
That is why the compiler side is mostly easy.

| Level | What runs at once | Difficulty | State |
|---|---|---|---|
| **a** | Compiles over different core repositories in one JVM | Easy | **Works.** `EMBEDDED`'s pool does it; #826 and #778 took care of the shared statics. The `PackedInteger` cache is filled in its static initializer since #1129 (P2.5). Three JVM-wide label counters remain, atomic and only for label names, which are not written. |
| **b** | Compiles over one shared core repository | Easy now | **Mostly done.** #913 fixed both couplings the census found, and `coresafe`'s stress test passes with the lock off. Left: the stress test on master (P2.1); the versioned-import branch of `LinkedRepository.loadModule`, which skips the copy (P2.3); freezing the shared sources in tests, which needs a fix for an assertion that `ensureReadOnly` trips on fingerprint modules (P2.4); then lifting the lock (P2.7). |
| **c** | A compile while a program of the same host runs | Small to medium | The connector runs over the same core repository the compiles read. The runtime clones what it merges and copies the application module through its bytes, so it should only read shared sources, which freezing checks (P2.4). Booting a runtime opens a `withPool` scope since #1128 (P2.6). Left: a run writes the module it is given, so a host must not give a run a module a concurrent compile reads (documentation). |
| **d** | Parallelism inside one compile | Hard | **Research.** The AST and the stage manager are shared by the compilers of one compile, whose phases repeat until done; recursive registration assumes one thread; deferred TypeInfo lists are per thread; `ensureTypeInfo` is synchronized per type, so two threads building TypeInfos that depend on each other could deadlock; the consumes and produces maps are not thread-safe. |

Where the time goes decides what pays:
- **The XDK's build waits on ecstasy.** Every other library imports it, so its compile is the
  critical path, and a bigger pool gained nothing. Only level (d), or not compiling ecstasy, makes
  that path shorter. P6.1 measures where ecstasy's compile spends its time before anyone starts (d).
- **User projects never compile ecstasy.** They gain from warm reuse, from one shared core (memory,
  and no turns), and above all from compiles not run (P4.3).
- **The language server and a one-pass XDK compile** have many independent groups in one call,
  which parallel groups in `compileModuleSet` (P3.1) would use. Under Gradle each task's set is
  small.

### 4.2 Does it pull in the runtime?

- **Levels (a), (b) and (d): no.** Compiling never boots the interpreter. `EMBEDDED` proves it on
  every compile: its loader never loads `NativeContainer`.
- **Level (c): a little** (the table above): the working-pool fix, and the rule about the module
  a run is given.
- **Several runtimes in one JVM (G5): yes, and it is the large part.** That is #912: about 2,000
  read and call sites reach per-runtime state through statics; most already have a `Frame` that
  leads to their container. `parallel-runtime.md` estimates 25 to 35 engineer-days in seven stages,
  mechanical, with the performance risk in about 530 hot sites (booleans, `Null`, comparison results,
  the void tuple). A stage 1 prototype exists (local branch `statics-stage1`, 8c4f67aa17: 101 caches
  into their templates, 807 javatools tests green). #912 asks its owners, Cam and Gene, four
  questions before stage 2.
- **Concurrent runs in one runtime** are a smaller, separate job: one debugger for all runs, a stop
  in one debugged run freezing every run's clock, the container registry read without its lock,
  output to the process streams.
- **Compiler parallelism does not wait for #912,** and #912 does not wait for it. They meet in
  level (c), and in the end state where a host owns a runtime object instead of the singleton.

### 4.3 Gradle: the missing tier

Kotlin's Gradle plugin has three compiler strategies: in-process, a daemon of its own (the default,
falling back to in-process), and out-of-process. We have the first (`EMBEDDED`) and the third
(`ATTACHED`). The middle tier would be a Gradle Worker API worker with process isolation running
`EMBEDDED`'s compile-only code: Gradle reuses a worker for later work with the same classpath, also
in later builds, and the content-addressed javatools copy gives it a stable one. A crash, a heap
overrun, a hang or a leak takes the worker, not the build; the worker has its own heap; keeping
between builds comes with its lifetime. It costs a JVM start per worker, requests and diagnostics
across a process boundary, and an idle worker's heap after the build unless it drops its cores. If
it lands close to in-daemon compiling, it is the candidate default (D1). Bazel's persistent workers
and Gradle's own reused compiler daemons are the same idea.

Making warm reuse pay more, by expected payoff: compile avoidance by API (P4.3); keeping between
builds by default with eviction by heap pressure (P4.1); an AOT cache for every JVM we start
(JEP 483, and JEP 515's profiles on JDK 25, which we build on; P1.3); a library cache beyond the
core (P4.2), which level (b) makes shareable by concurrent compiles; parallel groups (P3.1).

---

## 5. The path

```
compiler track
  P2.1–P2.6 on master, now ───────────┐
  P0 land the stack ──────────────────┴── P2.7 lift the turns ──┬── P2.8 EMBEDDED shares one core (#911)
                    │                                           ├── P3.1 parallel groups (#891)
                    │                                           ├── P3.2 language server lanes (#910)
                    │                                           └── P4.2 library cache by content
                    ├── P1 Gradle tier (measure worker, AOT cache; decide default)
                    └── P4.1 keep between builds by default (after P1's decision)
  P4.3 compile avoidance by API (independent; investigation first)
  P6 research: inside one compile (only after P6.1's measurement)

runtime track, needed for running in parallel, not for compiling
  P5 runtime (#912) ── P5.8 a runtime object per host; D4; retire DIRECT
```

Compiling never boots the interpreter and, after #872, never uses the singleton, so the compiler
track needs nothing from P5. The two meet only in level (c), a compile in a host that also runs a
program, which needs P2.6 and a documented rule, not #912.

P2.1 to P2.6 change only compiler internals and tests on master, so they start now, each as its own
small PR. What waits for the stack is what changes code the stack brings: P2.7 removes #872's
per-repository lock (on master, compiles still take turns through `EmbeddingSupport`'s JVM-wide
lock), P2.8 replaces #911's pool, P3.1 extends #891's `compileModuleSet`, and P3.2 changes
`XdkAdapter`, which #910 changes too.

The order follows payoff over cost: P2 is small and unblocks most of the rest; P1 decides how
Gradle users get the gain safely; P4.3 can give the largest gain for incremental builds but needs
proof first; P5 is the largest job and is independent; P6 is last and may not be worth doing.

---

## 6. Task list

Legend: `[x]` done, `[~]` in progress, `[ ]` open, `[-]` dropped. Size: S (a day or two), M (up
to a week), L (more). `needs:` names what a task waits on. Update the status in place and add a line
to section 10 when something changes.

### P0. Land the embedding stack

- [x] **P0.1 #872: one compile pipeline on `ModuleCompiler`; turns per core repository** — M
  - [x] Rework after Gene's review (4594177479)
  - [x] Gate: javatools suite (832 tests, 0 failures; 40 skipped, master's own), xdk `CompilerErrorsTest`, javadoc, spotless
  - [x] Proofs: without the lock the turns test fails; without the refusal the close-from-report test hangs
  - [x] Correction posted on #872
  - [x] Pushed; title and body updated; performance comment posted (2026-12-21)
  - [x] Review by Gene and Cam; merged 2026-12-23 (8c0fd3b20e)
- [~] **P0.2 #891: `ModuleCompiler.compileModuleSet`** — S, needs: P0.1
  - [x] Rebuilt as one commit on the reworked #872 (9582e3dc15); 182 api tests; javadoc, spotless
  - [x] Proof: without the lock in `compileModuleSet` the module-set turns test fails
  - [x] Force-pushed; title and body updated (2026-12-21)
  - [ ] Review; merge
- [~] **P0.3 #910: language server closure builds through one call** — S, needs: P0.2
  - [x] Rebased (6e8f17d3ab); `XdkLibraries` KDoc corrected
  - [x] 136 embedded tests; whole server suite: 2761 tests, 0 failures, 1 skipped (`ServerMemoryProbe`, env-gated)
  - [x] Container playbooks on the 47 execution cases: IntelliJ 47 of 47 (5 with documented limitations), VS Code 47 passing
  - [x] Force-pushed; body updated (2026-12-21)
  - [ ] After #872 and #891 merge, rebase onto master (conflict in `XdkAdapter.kt`)
- [~] **P0.4 #911: Gradle `EMBEDDED` on `ModuleCompiler` pools** — S, needs: P0.2
  - [x] Rebased; pools hold `ModuleCompiler`s (afe4e23f6e); dropped members need no close
  - [x] Gate: 144 plugin tests incl. integration, validatePlugins, javadoc, lint, spotless; XDK 24/24 byte-identical
  - [x] Timings against master (P1.1): XDK 2.1 times master's default, platform 2 times; section 2.3
  - [x] Force-pushed; body updated with the new timings (2026-12-21)
  - [ ] After #872 and #891 merge, rebase onto master (conflict in `plugin/README.md`)
- [x] **P0.5 Tracking issue on xtclang/xvm:** #1074, for compiling in the daemon and in parallel (2026-12-21)

### P1. Gradle: choose the tier

- [x] **P1.1 Measure the reworked stack against master** — S (section 8; results in 2.3, 2026-12-21)
- [ ] **P1.2 Worker tier prototype** — M, needs: P0.4
  - [ ] A `WorkAction` with process isolation that runs `IsolatedEmbeddedCompiler`'s compile; the worker keeps its pools in the worker JVM
  - [ ] Classpath from the `ContentStore` copy, so Gradle reuses the worker; check reuse across tasks and builds
  - [ ] Heap through fork options; a default, and how a project sets it
  - [ ] Diagnostics and outcomes back to the task; module files written by the worker
  - [ ] Cancellation: a cancelled task reaches the planner in the worker
  - [ ] A crash test: a compile that exhausts the worker's heap fails its task, and the build and the next task go on
  - [ ] Idle behavior: drop the cores after an idle period; measure the worker's heap after the build
  - [ ] Fallback chain: worker → in-daemon or `ATTACHED`, as `EmbeddedFallback` does now
  - [ ] Measure beside in-daemon `EMBEDDED` and `ATTACHED`, XDK and platform, cold and warm
- [ ] **P1.3 AOT cache for the JVMs we start** — S/M
  - [ ] A training run per javatools content and JDK, its cache stored in `ContentStore`
  - [ ] `ATTACHED` forks and the worker start with the cache; a cache that doesn't match (JDK, classpath) is ignored
  - [ ] Measure fork start and the XDK and platform builds with and without it
- [ ] **P1.4 Decide the default** (D1) from P1.1 to P1.3
- [ ] **P1.5 The `enableAssertions` loader key** (D3): drop it, or keep it as "asserts run"
- [ ] **P1.6 Deprecate `DIRECT`** once `EMBEDDED` has been used for a while: a compile task set to `DIRECT` compiles `EMBEDDED`, a run or test task forks `ATTACHED`; remove it a release or two later

### P2. Level (b): compiles over one shared core repository

P2.1 to P2.6 need nothing from the stack: PRs against master.

- [ ] **P2.1 The shared-repository stress test on master** — S
  - [ ] Port `SharedCoreRepositoryCompileTest` from `coresafe` to `ModuleCompiler`: N threads, rounds on a fresh repository and on one repository, results compared with the serial bytes and diagnostics
  - [ ] Both repository kinds the hosts use: a `DirRepository` over the XDK outputs, and a `BuildRepository` loaded as the language server loads its bundle
  - [ ] Results only, nothing about time; bounded by `Await`; runs with `-ea`; reports `skipped=0`
  - [ ] It must fail with the lock off on a tree without #913 (proof)
- [ ] **P2.2 The adoption-isolation test** — S: for every concrete `Constant` with a fixture, adopt it into a second pool and check by reflection that no mutable reference field of the clone is the source's
- [~] **P2.3 The versioned-import branch** — S, PR #1127: `LinkedRepository.loadModule(name, version, exact)` stores what it finds without copying; make it copy under read-through; its test dropped, as on #1128 and #1131, so nothing checks it until P2.1's stress test
- [ ] **P2.4 Freeze the shared sources in tests** — S/M
  - [ ] Fix the assertion that `ensureReadOnly` trips on fingerprint modules (`ModuleStructure.markReadOnly` → `getVersions`, seen with `-ea`)
  - [ ] An option, on in the test JVMs, that makes every module a core repository hands out read-only
  - [ ] Run the javatools and lang suites with it; each exception is a write to shared state, to fix
- [x] **P2.5 `PackedInteger`'s cache publishes safely** — S, #1129, merged 2026-12-23 (fd35c96b5c): the cache is filled in the static initializer; its test checks the fill, not the race
- [x] **P2.6 Booting a runtime opens a `withPool` scope** instead of setting and clearing the thread's pool — S (level c, but cheap), #1128, merged 2026-12-23 (8e8078d570); `ConstantPool.setCurrentPool` removed. Its test was dropped in review, so nothing checks the restored pool until level (c) relies on it
- [ ] **P2.7 Lift the turns** — S, needs: P2.1 to P2.5 (P0.1, #872, merged)
  - [ ] Remove `COMPILE_LOCKS` from `ModuleCompiler`; keep the turns test as a concurrency test that now expects overlap
  - [ ] Javadoc: compilations over one repository may run at once; each result stays owned by the thread that made it; a run must not be given a module a concurrent compile reads
- [ ] **P2.8 `EMBEDDED` shares one core** — M, needs: P0.4 (#911), P2.7
  - [ ] One core repository object per core content, shared by every compile over it; a bound on concurrent compiles instead of a pool of copies
  - [ ] Measure peak and retained heap, and time, against the pool of 2
  - [ ] The kept-between-builds budget counts one core, not one per member

### P3. Parallel groups, and the language server's lanes

- [ ] **P3.1 `compileModuleSet` compiles independent groups at once** — M, needs: P0.2 (#891), P2.7
  - [ ] Schedule the group graph: a group starts when every group it imports is done; a bound on groups in flight
  - [ ] The planner's methods still never run at the same time; outcomes and diagnostics reported in a deterministic order
  - [ ] A memory bound: groups in flight hold their sources and their copies
  - [ ] Cancellation and failure skip only what depends on the failed group, as now
  - [ ] Tests: the same files and outcomes as the serial call, for sets with independent groups and with cycles
  - [ ] Measure on the one-pass XDK harness and a language server closure build
- [ ] **P3.2 The language server's two lanes** — M, needs: P0.3 (#910), P2.7
  - [ ] A project lane and a library lane in `XdkAdapter`; library-copy compiles and library queries go to the library lane
  - [ ] Drop `yieldCopyCompiles` and its preemption
  - [ ] Check the adapter state that assumed one worker (`scheduled`, `overlays`, `scopes`)
  - [ ] Server suite; container playbooks
- [ ] **P3.3 Closure builds use P3.1** — S, needs: P3.1

### P4. Do less work

- [ ] **P4.1 Keep between builds by default** — M, needs: P1.4
  - [ ] Eviction by heap pressure (a collection-usage threshold on the old generation) and by idle time, besides the counts
  - [ ] A soak of 50 or more builds, with source changes and an XDK upgrade
  - [ ] In the worker tier, the same rules inside the worker
- [ ] **P4.2 A library cache beyond the core** — M, needs: P2.7
  - [ ] Deserialized input libraries kept by content, least recently used first, within a size budget
  - [ ] Shared read-only by concurrent compiles, as the core is after P2
  - [ ] Measure on the XDK's own build, where json, web and xenia are inputs
- [ ] **P4.3 Compile avoidance by API** — L, investigation first
  - [ ] What of a dependency reaches a module's output: version stamps, inlined constants, anything beyond its API; a test that changes a method body in a library and compares the dependent's bytes
  - [ ] An API fingerprint per module; relate it to the language server's API fingerprint and member-use tracking
  - [ ] Gradle wiring: each compile writes its module's fingerprint; dependents take fingerprints as inputs and the modules as internal
  - [ ] Measure an edit inside a method body on platform and on the XDK

### P5. The runtime: several runtimes in one JVM (#912)

- [ ] **P5.1 Answers from Cam and Gene to #912's four questions**
- [ ] **P5.2 Stages 0 and 1** — M: an architecture test that allowlists the non-final statics and shrinks with each stage; dead statics; local races; the `statics-stage1` prototype as a PR
- [ ] **P5.3 Stage 2** — S: containers and services reach their native container in O(1)
- [ ] **P5.4 Stage 3** — M: booleans, `Null`, `Ordered`, the void tuple (about 530 sites), with micro and macro benchmarks
- [ ] **P5.5 Stage 4** — L: `INSTANCE` reads and static helpers, by family
- [ ] **P5.6 Stage 5** — M: pool-bound constants and cached compositions
- [ ] **P5.7 Stage 6** — M: runtime services, debugger scope, process effects
- [ ] **P5.8 Stage 7: the API** — S/M: a runtime object a host owns, over a core repository; `EmbeddingSupport.instance()` stays the process default (D7)
- [ ] **P5.9 The acceptance tests** of `parallel-runtime.md` section 6: two runtimes over different cores at once; shutdown and restart without stale references; many concurrent runs in one runtime; interpreter performance before and after
- [ ] **P5.10 Concurrent runs in one runtime** — S/M: debugger reach, the clock, the registry's lock, output streams
- [ ] **P5.11 After #912** — decide D4 (the language server's runs in process or in workers); one loader per javatools content for compiles and runs; retire `DIRECT`

### P6. Research: parallelism inside one compile (level d)

- [ ] **P6.1 Where ecstasy's compile spends its time,** by stage, cold and warm — S. Decide from it whether P6.2 is worth starting.
- [ ] **P6.2 A prototype, only if P6.1 says so** — L: which stages could split by class (method bodies?); per-thread deferred TypeInfo lists; a lock order for TypeInfo builds; thread-safe consumes and produces maps

---

## 7. Decisions

| | Decision | Who | Inputs |
|---|---|---|---|
| D1 | Gradle's default: `ATTACHED`, a worker, or in-daemon `EMBEDDED` | Marcus, with Gene and Cam | P1.1 to P1.3 |
| D2 | Keep between builds by default, and the heap it may keep | Marcus | P4.1's soak |
| D3 | Drop the `enableAssertions` loader key, or keep `-ea` meaning "javatools asserts run" | Marcus | #828 made the bytes the same |
| D4 | After #912: the language server's runs in process, or still in workers (which also guard against hangs and `System.exit`) | Marcus | P5 |
| D5 | #912's four questions | Cam, Gene | #912 |
| D6 | Whether to pursue level (d) | Marcus, Gene | P6.1 |
| D7 | The runtime API after #912: one runtime object per host over a core repository, `instance()` as the default | Gene, Cam, Marcus | P5.8; Gene found no use case for moving a runtime between instances |

---

## 8. How to measure

The timing method of 2026-12-21, repeatable:
- **The XDK:** rerun its 22 `compileXtc` tasks (`:xdk:<project>:compileXtc --rerun` for each,
  `--no-build-cache`), warm daemons with the repository's `-Xmx2g`, alternating modes and
  checkouts in each round: master's `ATTACHED` and `DIRECT`, the stack's `ATTACHED` and `EMBEDDED`,
  three rounds after a warm-up of each; then the stack's `EMBEDDED` kept between builds, four
  builds in a row, the first not counted (a build that doesn't ask to keep closes what was kept).
- **Platform:** a scratch clone, against the stack's XDK and plugin published to a scratch Maven
  repository (`-Dmaven.repo.local`), `compileXtc --rerun`, `-Xmx2g`; the same rounds; its module
  files compared byte for byte, `EMBEDDED` against `ATTACHED`.
- Record the load average before and after; numbers from a loaded machine are indicative.
- Byte identity: `bin/compare-embedded-xdk.sh` for the XDK.
- Memory: a heap histogram or retained size of the core, never heap-after-GC figures.

---

## 9. What still holds in the two analyses

### `parallel-compiler.md`

| Section | Still holds? |
|---|---|
| Verdict: each compile works on private copies; what is shared is narrow | Yes, and `coresafe`'s census confirmed it |
| Shared item 2, clone-carried objects (`m_cRecursiveDepth`) | Fixed by #913, with `MethodStructure.Source` |
| Shared item 3, the versioned-import branch | P2.3, PR #1127 |
| Shared item 4 and §3.4, JVM-wide statics | `s_setRecursions` fixed by #826; the `_` counter is per method since #778, so serial compiles are byte-identical; the label counters remain, harmless; `PackedInteger` fixed by #1129 (P2.5) |
| §1 and §4, the levels | Yes; level (a) works, (b) is mostly done (section 4.1 here) |
| §4.d, inside one compile | Yes, unchanged |
| §5, fix options | Copy per compile is what the code already does; freezing (5.2) is P2.4; targeted fixes (5.5) mostly landed |
| §6, staged plan | Superseded by P2 and P3 here: stage 0's adoption test is P2.2; stage 1 landed as #778, #826 and #913, except the versioned branch; stage 2 is P2.4; stage 3's stress test exists on `coresafe` (P2.1); stage 4 is P3.2. The estimate of three to four weeks is now about one to two |
| Its references to `EmbeddingSupport` as the compile entry, "hosts must serialize", line numbers | Outdated: compiling is `ModuleCompiler`'s, with turns per repository object (#872) |

### `parallel-runtime.md`

| Section | Still holds? |
|---|---|
| Summary, §2 inventory, §3 failure scenarios | Yes: the statics are unchanged on master (#912 not started) |
| §1.3, a runtime beside concurrent compiles | Mostly: `s_setRecursions` is fixed (#826); the working-pool clobbering is fixed (#1128); "hosts must serialize" is now turns per repository object |
| §1.5, the language server's worker JVMs | Yes |
| §4.1 to §4.5, the fix design and stages | Yes; tracked as P5 |
| §4.6, `EmbeddingSupport`'s API: public constructors, `close()`, a lock per instance | **Superseded.** That was the first #872. Gene's direction: `EmbeddingSupport` stays the singleton that runs modules; compiling goes through `ModuleCompiler`. After #912 the question is a runtime object per host (D7), not instances of `EmbeddingSupport` |
| §5 and appendix A, the JIT | Yes as analysis; out of scope while the JIT is in progress |
| §6, acceptance tests | Yes: P5.9 |

---

## 10. Log

- **2026-12-03:** `parallel-compiler.md` and `parallel-runtime.md` written on the errs branch.
- **2026-12-09:** #912 filed (runtime statics), with the `statics-stage1` prototype. `coresafe`
  showed compiles can share one core repository once two couplings are fixed; the fixes merged as
  #913.
- **2026-12-21:** #872 reworked after Gene's review: `ModuleCompiler` compiles, `EmbeddingSupport`
  stays the singleton that runs; correction posted on #872. #891, #910 and #911 rebuilt and
  rebased on it, locally; gates green (javatools, plugin, the whole language server suite, XDK byte
  identity). Timings against master (2.3): `EMBEDDED` compiles the XDK about 2.1 times as fast as
  master's default and platform twice as fast, 3 and 3.6 times kept between builds; the default path
  is unchanged. This document written; #1074 filed. Both editors' playbooks green on #910. The four branches pushed,
  their PRs updated, and the measurements posted on #872. CI green on all four (#872 on push; #891, #910 with
  lang, and #911 dispatched; #911's one failure was CodeActionLogTest's log race, #1075, fixed by #1076).
- 2026-12-21: dependencies corrected: P2.1 to P2.6 start on master now; only P2.7, P2.8 and P3 wait
  for the stack. The compiler track needs nothing from P5; the path shows the two tracks apart.
- **2026-12-23:** #872 merged (8c0fd3b20e); #891 is being revised for review findings, so the stack
  stays as it is. P2.3, P2.5 and P2.6 put up against master as #1127, #1129 and #1128, each with a
  test that fails on the old code (P2.5's checks the fill only) and a focused gate. P2.3's
  end-to-end check found #1126: a versioned import of a version no repository holds crashes the
  compile in `FileStructure.findMissing` instead of reporting an error. A research agent writes
  a plan for rewriting `DirRepository` and `FileRepository` to `~/dirfilerepo.md`.
- **2026-12-24:** #1128 (P2.6) merged (8e8078d570) without its test: Gene found two runtime boots
  too costly for the fix, and the functional tests cover the boot. #1126 fixed in #1131:
  `findMissing` returns the module as missing, which the compiler reports as COMPILER-24; no new
  test, #1126's reproducer is the proof. #1129 (P2.5) merged (fd35c96b5c) with its test, after
  Gene's approval. #1127 (P2.3) drops its test too (05b3eed49c); its failed-copy println stays
  there, since #1058 moves it to the compile's ErrorListener. #1131 merged 2026-12-24 (eaa839b003),
  which closed #1126.
