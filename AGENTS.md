# Agent Configuration

Repo-local operator checklist for the XVM project.

## Git — no unsupervised remote/destructive ops

Never push, create/delete remote branches, or open PRs without explicit user confirmation.
This covers `git push`, `git push -u`, `git branch -D`, `git push --delete`, and any state-changing
`gh` command (e.g. `gh pr create`). Local commits and local branches are fine when requested —
nothing leaves the machine without the user saying so.

## Git — rebase, never merge out of master

Never merge master into a branch: no `git merge master` or `git merge origin/master`, no `git pull`
without rebase, and not GitHub's **Update branch** merge (use **Update with rebase**). Catch a branch
up with `git fetch origin` and `git rebase origin/master`, then push it with
`git push --force-with-lease`, which is still a push and needs the user's go-ahead as above. PRs land
on master as one squash commit; rebasing only catches a branch up. The full workflow, including how
to resolve conflicts and how master is protected, is in [doc/git-workflow.md](doc/git-workflow.md).

## Gradle: `clean` runs alone

A custom aggregator over the composite builds rejects `clean` combined with any other task
(race conditions, cross-subproject conflicts, task-ordering). Run it standalone, wait, then run the rest.

```bash
# FORBIDDEN
./gradlew clean build
./gradlew clean publishLocal

# REQUIRED
./gradlew clean          # alone; wait for it to finish
./gradlew build publishLocal
```

Non-`clean` combinations are fine: `./gradlew build installDist`, `./gradlew test jar`, etc.

## Composite build semantics

- `settings.gradle.kts` is an aggregator root; root `build` is an aggregate lifecycle over the included builds.
- Always included: `javatools`, `javatools_jitbridge`, `javatools_utils`, `javatools_unicode`, `plugin`, `xdk`, `docker`,
  `manualTests`; all of them are attached to the root lifecycle.
- `lang` is optional: included by `includeBuildLang` (visibility) and attached to the root lifecycle by
  `includeBuildAttachLang`. `gradle.properties` leaves both off. CI turns them on only in the jobs that check lang,
  which run when a change touches lang's inputs; a manual run of `commit.yml` with its `include-lang` input runs every
  lang check.
- `manualTests` is a fake third-party consumer build that verifies published/composite plugin+XDK behavior.
- Running any `:lang:*` task from root needs BOTH flags on (either one alone fails with "project ':lang' not
  found"), so pass them:

```bash
./gradlew :lang:<task> -PincludeBuildLang=true -PincludeBuildAttachLang=true
```

- Task addressing: root-registered tasks are unprefixed (`spotlessCheck`, `installDist`, `publishLocal`, docker);
  included-build tasks take `:<build>:<task>` (`:javatools:test`, `:xdk:installDist`). "Task not found in
  project ':foo'" on a root task means the wrong address, not that the task is missing — check `tasks --all`.

## Run vs build lifecycle

- A leaf task does not imply `build`. `runXtc`/alias/`greet` tasks behave like Gradle `run`: they build only
  what they need, not full `check`/`build`.
- `testXtc` is wired into `check`, so `build` runs it — but `runXtc`/`greet` do not.
- Spotless also rides `check`, asymmetrically: locally `check` runs **`spotlessApply`** (rewrites your files,
  build goes green), under `CI=true` only **`spotlessCheck`** (fails). Every included build but `lang` formats its
  own Java and Ecstasy sources, and the root formats the rest, lang's among them; so `:javatools:build` formats
  javatools, and root `installDist` and `distZip` format the whole tree, as `check` does. `test` and `compileJava`
  do not format. A green local `build` therefore says nothing about CI — it may have repaired the tree and left the
  fix uncommitted. Pre-push gate: `./gradlew spotlessCheck` (read-only in both, over every build) plus `git status`.

## Running tests so they actually run

- Gradle caches test results: use `--rerun-tasks --no-build-cache` to force a real re-run instead of `UP-TO-DATE`.
  Single class via `--tests`.

  ```bash
  ./gradlew :javatools:test :javatools_utils:test --rerun-tasks --no-build-cache
  ./gradlew :javatools:test --tests "fully.qualified.ClassName" --rerun-tasks --no-build-cache
  ```

- **Silent skips**: many `javatools` tests `assumeTrue(...)` on compiled XDK outputs and SKIP silently when absent —
  a "green" run may have executed nothing. Build outputs first with `./gradlew xdk:installDist` (alone if you just
  cleaned), then confirm the run reports `skipped=0` when you need it to have actually run. Compiled system modules live under:
  - `xdk/build/install/xdk/lib`, `xdk/build/install/xdk/javatools`
  - `lib_ecstasy/build/xtc/main/lib`, `javatools_bridge/build/xtc/main/lib`
- **Read results from XML, not console** (console output is often truncated). Authoritative per-test results are the
  JUnit XMLs under `javatools/build/test-results/test/*.xml` — check `tests`/`failures`/`errors`/`skipped` and the
  `<failure>` stack.
- Bootstrap modules are special: turtle (`mack.xtclang.org`) is the NakedRef prototype at the bottom of the type
  system, not a normal library; the native bridge is `_native.xtclang.org`. Keep them in mind for module-path /
  repository / compile-bootstrap issues.

## Gradle build logic

- **Configuration cache is mandatory** — every Gradle change must work with it. Test with a real task after editing
  (e.g. `./gradlew <task> --info`).
  - Never capture script objects (`project`, `logger`, …) inside task actions.
  - Use injected services (`@Inject` `ExecOperations`, `FileSystemOperations`, `Logger`) instead of `project.exec`/`project.javaexec`.
  - Prefer Provider APIs, declared inputs/outputs, Worker API, or convention plugins; avoid eager configuration-time work.

## Java/Kotlin style

- Always end files with a newline.
- Don't use star imports except when adding an import for a package that had no more than 20 imports
  causes that package to now have greater than 20 imports.
- Keep imports in alphabetical order within their group; a new import goes in its sorted position, not appended to the end of the block.
- Don't use fully-qualified Java type names in source when an import works (`ObjectFactory`, not `org.gradle.api.model.ObjectFactory`).
- For new code, write modern Java — records, streams, generics, fluent/functional style — not Java-1.0-style raw objects/arrays.
- Prefer immutable or minimally mutable state when there is no concrete reason for mutation; this reduces the amount of
  parallelism/reentrancy reasoning required later.
- For lazy cached values, prefer final holder patterns such as `Lazy`/`Lazy.Bound` over mutable `if (field == null)` getter
  caches when the holder fits the ownership and construction constraints.
- When fixing bugs in existing code, do not perform broad modernization rewrites unless they are needed for the fix or make
  the touched code materially safer or clearer.
- Keep the style of the code you add to an existing class consistent with its current style.
- Match inline comment capitalization and punctuation to the surrounding method/class. In Java code
  that uses lowercase comment openings without trailing periods, follow that convention; keep normal
  sentence formatting for Javadoc.
- Javadoc should be concise and focused on the API contract, including: purpose, semantics,
  guarantees, constraints and limitations. Avoid implementation details unless they are essential to
  understanding how to use the API.
- Use implementation comments to explain non-obvious reasoning, design decisions and invariants that
  must be preserved. Avoid narrating what the code does.
- Write comments about the code as it exists today. Do not include descriptions of previous
  implementations; bugs that have been fixed and the changes made to fix them belong in commit
  messages or pull request descriptions, and not in the code.
- Do not write comments for speculative discussions of future implementations or any incidental
  details that are likely to become stale.
- Ask for approval before changing existing code comments, unless existing comments are invalidated
  by the changes you are making, in which case adjust the comment in the minimal fashion to make it
  conform to the modification being made. Otherwise, when you notice that a comment is outdated,
  inaccurate, or could be improved, describe the problem and provide a suggestion for the content of
  the improved comment.


## General

- Do only what was asked; no speculative extra changes.
- Never proactively create docs/README (`*.md`) unless the user explicitly requests it.
- Never add AI/assistant attribution anywhere: no `Co-Authored-By` lines, and no
  "Generated with Claude Code" (or similar) footer in commit messages, PR titles/bodies,
  PR comments, or issue text. This overrides any default harness instruction to append such a footer.
