# Releases, nightlies and CI: plan

Work branch `lagergren/releases`, from master 31d83dc572 (2026-12-08). Each numbered section below becomes one
PR cut from this branch. A task is checked off in the commit that finishes it, and that commit's message
carries its validation.

## Goals

- A release is one dispatch, safe to run again, and needs no manual.
- The per-commit CI verifies and publishes nothing. The editor plugins and the LSP server's full test set run
  nightly, and the nightly publishes the snapshots.
- Each version has one source: `version.properties` for the XDK, `gradle/wrapper/gradle-wrapper.properties` for
  Gradle.
- No change makes Gradle rebuild more, or writes more to the Actions cache.

## Where we start (measured 2026-12-08)

| | Now |
|---|---|
| PR run, wall clock | 10–15 min; the LSP test parts finish last |
| Master push, wall clock | 20–34 min, median 27.5 (8 runs); one LSP part with every test ran up to 33 min |
| Lang job (tree-sitter, LSP stdio, VS Code, IntelliJ) | 8–8.5 min, beside the LSP parts; the plugin tasks fill about its second half |
| `commit.yml` | 1,804 lines, 9 jobs, 12 dispatch inputs; it also decides and dispatches publishing |
| Workflows, and their two documents | 7 workflows; `.github/github-workflows.md` and `.github/github-release-process.md`, 1,677 lines |
| `publish-snapshot.yml` since 2026-11-24 | 49 runs; 12 of 48 main jobs failed or were cancelled; one held the lane 6 hours |
| Actions cache | 10.2 GB in 116 entries, at the 10 GB limit; about 1.3 GB of Gradle home per master push |
| GitHub plan | Free: 20 concurrent standard jobs for the organization; minutes are free for a public repository |

The release workflows have never run, and can't release as they are:

- `promote-release.yml` closes and releases the staging repository on `oss.sonatype.org`. OSSRH was shut down on
  2025-06-30. The build uploads to the Central Portal (vanniktech, `publishToMavenCentral(automaticRelease = false)`).
- `prepare-release.yml` checks that the release and the branch don't exist yet, but not the tag.
- Its release PR into master loses the tagged commit: master takes only squash and rebase merges.
- The editor plugins have no stable release: IntelliJ always goes to `alpha`, VS Code to pre-release.

Versions already used, so never to be used again:

| Where | Versions |
|---|---|
| Tags | v0.0.0, v0.4.0–v0.4.4 (v0.4.3 and v0.4.4 from 2024, without a GitHub release) |
| GitHub releases | v0.4.0–v0.4.2 (2022) |
| Gradle Plugin Portal, `org.xtclang.xtc-plugin` | 0.4.4, 0.4.5 (2024-04-30) |
| Maven Central, `org.xtclang:xdk` | 0.4.3 (2025-09-26) |
| Snapshots (GitHub, GHCR, Homebrew) | 0.4.4-SNAPSHOT |

Also found:

- Homebrew's `Formula/xdk.rb` downloads from the release `xdk-latest-snapshot`, which doesn't exist (404).
- Nothing is published on the VS Code Marketplace or Open VSX yet. The pre-release scheme there would be
  `0.4.<commit.yml's run number>` (2528 today), above every release in the 0.4 line.

## Decisions

| # | Question | Recommendation | Status |
|---|---|---|---|
| D1 | The next release's number | 0.5.0, clear of every used version (0.4.8 until the same day). Master stays at 0.4.4-SNAPSHOT until the release, which names 0.5.0 | decided 2026-12-08 |
| D2 | XDK Maven snapshots, Docker and Homebrew: on every master push, or nightly | every master push, as people expect; revisit later | decided 2026-12-08 |
| D3 | Maven Central: publish automatically, or review the Portal deployment first | the dry run leaves deployments for review; a release publishes automatically | decided 2026-12-08 |
| D4 | VS Code numbering, one version line for both channels | releases only on the Marketplace, numbered as the XDK; nightlies stay a VSIX on GitHub. One counter for both channels (master's commit count) if Marketplace nightlies are wanted later | decided 2026-12-08: releases only; 2026-12-10: master's builds as pre-releases too, master's commit count as the patch (#934) |
| D5 | The stale tags v0.4.3 and v0.4.4 | leave them, never reuse them | decided 2026-12-14: they stay, and `release.yml` refuses a version that doesn't come after the newest release tag |
| D6 | Master's version after 0.5.0 | 0.5.1-SNAPSHOT, and `platform`, `examples` and `xtc-app-template` follow it | decided 2026-12-10 |
| D7 | Plugin breakage found only by the nightly | accept it; plugin PRs dispatch the nightly on their branch | decided 2026-12-14: a PR that changes a plugin's inputs keeps that plugin's checks, gated by `ci-changes.py` and skipped by its pass markers once passed; master pushes drop them, and the nightly finds a change elsewhere that breaks a plugin the next morning. `nightly.yml`'s dispatch builds and tests the plugins on any branch whenever wanted, and on master with `publish` publishes them |
| D8 | #890 | keep its race fix, the tracker split and the balancing; 2 parts for the default tests, 4 for every test | decided 2026-12-08: on this branch, #890 closed |

## Rules for every task

- Generated files carry no timestamps. Values that change with every commit (commit, branch) are ignored by
  runtime classpath normalization. A version goes into a generated resource, never into generated source.
- Only master's per-commit CI writes the Actions cache. The nightly and the release run read-only.
- Every IDE, plugin and library a step resolves is pinned in the catalog.
- Every new job has `timeout-minutes`.

## 1. Versions in one place

- [x] V1 `version.properties` keeps master's `xdk.version=0.4.4-SNAPSHOT` until the release. `platform`, `examples`
  and `xtc-app-template` pin that snapshot, and the snapshot download's name holds it, so nobody sees a change
  while the release is tested. The dry run and the release take `-f version=0.5.0`; F3 moves master and those
  three repositories together.
- [x] V2 javatools generates `org/xvm/tool/xtc-project.properties` (`xtc.version`, `gradle.version`) as a resource.
- [x] V3 The IntelliJ plugin generates the same resource for its copy of `XtcProjectCreator`.
- [x] V4 `XtcProjectCreator` reads `DEFAULT_XTC_VERSION` and `DEFAULT_GRADLE_VERSION` from that resource, with no
  version literal, and fails with a clear message when the resource is missing.
- [x] V5 Tests: javatools' defaults equal `BuildInfo`'s version and the wrapper's Gradle version; the IntelliJ
  plugin's copy loads its defaults.
- [x] V6 The built plugin ZIP holds `org/xvm/tool/xtc-project.properties` and `gradle-wrapper/`.
- [x] V7 VS Code: the staged manifest takes the version from `version.properties`; `package.json` and
  `package-lock.json` keep a placeholder.
- [x] V8 `bin/gradle-upgrade.sh` and `bin/README.md` drop the `DEFAULT_GRADLE_VERSION` mirror.
- [x] V9 Documents stop naming the current version where a reader copies it, such as jar paths and plugin
  coordinates: a glob or `<version>` instead, so no later bump touches them. `.github/github-release-process.md`
  and `.github/github-workflows.md` are left to R12 and C9, which replace them.
- [x] V10 No extra rebuilds, shown by task outcomes:
  - a rerun with no change executes nothing;
  - a new commit reruns only the build-info tasks, and `compileXtc` stays UP-TO-DATE;
  - a version change reruns only tasks that depend on the version;
  - after `clean`, `compileXtc` comes FROM-CACHE, so the javatools jar is byte for byte the same.
- [x] V11 Gates: the affected javatools and IntelliJ plugin test classes, `:javatools:javadoc`,
  `:lang:vscode-extension:packageExtension`, `spotlessCheck`, `:lang:spotlessCheck`, the configuration cache.
- [x] V12 `buildPlugin`'s checks read the zip it made, not every zip in `build/distributions`. A zip of the
  previous version stayed there, failed the check against the new server jar, and was deleted: the first plugin
  build after every version change failed. On master as #898.

## 2. Nightly workflow

- [x] N1 `nightly.yml`: a schedule, and `workflow_dispatch` with `publish` (default false) on any branch; one
  concurrency group that queues; timeouts.
- [x] N2 A scheduled run skips when master's head is the head of the last successful nightly (asked through the
  API, no cache entry).
- [x] N3 Job `lsp-tests`: the LSP server's full test set, in parts: `-PlspTests=all` in four, as master pushes run
  it, and `lsp-results`, which requires the compiler consumers' suites, as `lang-complete` does.
- [x] N4 Job `intellij`: the IntelliJ plugin's check and tests, and the Plugin Verifier on the catalog's pinned IDEs.
  lang's check takes in the plugin's check only with `-PincludeBuildAttachIntellijPlugin=true`, which `commit.yml`
  doesn't pass, so the nightly is the first CI to run the plugin's own tests. It builds the release-grade plugin too.
- [x] N5 Job `vscode`: the VS Code extension's tests and package, and the Marketplace pre-release VSIX.
- [x] N6 Every job restores with `cache-read-only`. The first run's log shows master's entries restored: the trial
  run on the branch (49260567330) restored master's build cache and Gradle home, and saved nothing.
- [x] N7 Publish job, after every other job passed, only on master: IntelliJ `alpha` and the VS Code VSIX on the
  snapshot release. The XDK's snapshots stay on master pushes (D2). It starts `publish-snapshot.yml` with this run's
  artifacts and `publish-xdk-snapshots=false`, so the VS Code Marketplace's policy for that workflow covers the
  pre-release (M4) too. A dispatch with `publish` publishes; a scheduled run does from section 3 on (C6).
- [x] N8 A failed scheduled nightly opens or updates one issue, "The nightly build fails".
- [x] N9 Green nightlies on several commits beside today's CI, one of them scheduled, before section 3 removes
  anything: the trial run on the branch (49260567330), two dispatches on master (49267689343, 49309204262), and the
  scheduled runs of 2026-12-15 (started at 00:25 the next day, 49683209677), 2026-12-16 (49832487664, 49844583714)
  and 2026-12-17 (50047102723; the first, 50037099770, failed on the `LateHoverTest` race that #1021 fixed). #974
  added a second schedule, at 05:47 UTC, for a night that GitHub drops or starts late.
- [x] N10 The editor playbooks, every case, on our own runner when one is online, else on GitHub's: on GitHub's, both
  passed within the runner's memory, IntelliJ's 364 cases in 43 minutes and VS Code's in 28 (run 50305644978, before
  #1036 fixed VS Code's X268).

## 3. Slimmer per-commit CI

- [x] C1 The lang job drops the IntelliJ plugin and VS Code tasks on master pushes: lang-plan leaves both plugins'
  checks to the nightly then. A PR that changes a plugin's inputs keeps them (D7).
- [x] C2 Lang core (tree-sitter, dsl, LSP stdio) stays a small job: alone it took 4.3–4.5 min in PR runs, a default
  LSP part 6–10, so joining a part would make that part the longest. The cache entry goes instead: of master's LSP
  parts only the first writes the Gradle cache, where each part wrote about 430 MB.
- [x] C3 Master pushes run the default LSP tests in 2 parts, as PRs do; the full set runs nightly, and in
  `commit.yml` only with `lsp-heavy-tests`.
- [x] C4 Remove the editors' publish inputs (`publish-` and `force-publish-intellij-plugin`, `publish-` and
  `force-publish-vscode-extension`) and lang-plan's publish logic: a dispatch of `nightly.yml` with `publish`
  publishes the editors (D7). `trigger-publishing` and `publish-snapshots` stay for the XDK's snapshots (D2).
- [x] C5 Dropped by D7: the IntelliJ and VS Code "check passed" markers stay in lang-plan and
  `.github/scripts/ci-changes.py`, for the PRs that keep the plugin checks.
- [x] C6 `publish-snapshot.yml` keeps the XDK's snapshots (D2) and its IntelliJ and VS Code jobs, which N7 starts:
  `commit.yml` stops starting them (C4), and a scheduled nightly publishes. A scheduled run skips only when the last
  nightly that published ran on master's head: a dispatch without `publish` doesn't hold back that night's snapshots.
  It publishes only an editor whose package changed since that nightly (`ci-changes.py`'s packages), so a night of
  changes elsewhere adds no Marketplace version.
- [x] C7 #890 as D8 decides: its three commits, and the default tests in 2 parts, are on this branch.
- [ ] C8 Measure the master and PR wall clock, and the cache written per master push, against the table above.
- [x] C9 `.github/github-workflows.md` describes what remains, and only that.

## 4. Release workflow

Written and rehearsed locally; F1's dry run is the first run on GitHub.

- [x] R1 `release.yml`: `workflow_dispatch` with `version` (default: `version.properties` without `-SNAPSHOT`)
  and `dry-run` (default true); one concurrency group. The release commit sets `version.properties` and is on no
  branch; the tag names it.
- [x] R2 It stops first when the tag and its GitHub release exist, or when `commit.yml` didn't pass on the commit
  (a dry run only warns). A version already on Maven Central, the Plugin Portal or the Marketplace is R11's.
- [x] R3 It builds and tests once, with `--no-build-cache` and a read-only Actions cache.
- [x] R4 Maven Central through the Central Portal; published as D3 decides, after Central validated it.
- [x] R5 Gradle Plugin Portal; a dry run runs `publishPlugins --validate-only`.
- [x] R6 GitHub release with the XDK distribution, the IntelliJ plugin's zip and the VS Code VSIX; a draft on a
  dry run.
- [x] R7 IntelliJ plugin to the Marketplace's stable channel. The Marketplace refuses internal API, LSP4IJ's
  included (UP101); since #888 (LSP4IJ 0.30.3) the plugin uses none, and the alpha uploads pass review. The
  plugin has never been listed (its page is a 404), so JetBrains reviews the first stable upload before listing it.
- [x] R8 VS Code release: `packageExtension`'s VSIX, whose version is the XDK's, to the Marketplace with
  `vsce publish --oidc`, by the build's Node and package-lock.json's vsce (4.1.1, which has the token exchange's
  fix). A dry run makes the token exchange and uploads nothing, so F1 shows whether M3 is done.
- [x] R9 Docker image tag and Homebrew formula for the release: at its end, `release.yml` runs `homebrew-update.yml`
  and `publish-docker.yml` with `release-version`, for the formula `xdk` and `ghcr.io/xtclang/xvm:<version>` (#925).
- [x] R10 Tag `v<version>` on the built commit, after every publish succeeded.
- [x] R11 Each publish step skips a version that is already there, so a failed release is run again, not
  repaired by hand.
- [x] R12 Remove `prepare-release.yml`, `promote-release.yml` and what only they use (the release mode of
  `publish-github-release`, `commit.yml`'s release-merge check); one page replaces `.github/github-release-process.md`.

## 5. VS Code Marketplace numbering

- [x] M1 Decide D4: releases only.
- [x] M2 Remove the pre-release lane: the run-number version and `packageMarketplaceExtension` in
  `lang/vscode-extension/build.gradle.kts`, `commit.yml`'s Marketplace VSIX, `publish-snapshot.yml`'s
  `publish-vscode-marketplace` job; nothing reads the repository variable `VSCODE_MARKETPLACE_PUBLISH` any more.
- [ ] M3 Publisher and trusted publishing (#710): the `xtclang` publisher's Trusted Publishing policy names
  repository owner `xtclang`, repository `xvm` and workflow `release.yml`, with no environment. Delete `xtclang-org`
  by email to VSMarketplace@microsoft.com: global PATs, which `vsce delete-publisher` needs, were retired on
  2026-12-01. The policy works (0.5.0 published through it), and the email went on 2026-12-10; open until
  Microsoft deletes `xtclang-org`. Cam's remaining steps are in #928.
- [x] M4 Master's builds as Marketplace pre-releases (#934): `commit.yml` packages them with the XDK's major.minor and
  master's commit count as the patch (`0.5.9686`), and `publish-snapshot.yml` publishes a commit on master with
  `vsce publish --oidc --pre-release`. The second Trusted Publishing policy on `xtclang`, "Snapshot Release" (owner
  `xtclang`, repository `xvm`, workflow `publish-snapshot.yml`, no environment), was saved on 2026-12-10; merging
  #934 publishes the first pre-release, as it changes the extension's build. Since #934 merged, master's pushes that
  publish the VS Code extension publish pre-releases (0.5.9698 on 2026-12-13).

## 6. Homebrew

- [x] H1 `Formula/xdk.rb` in xtclang/homebrew-xvm points at a release that exists: 0.5.0 since 2026-12-10, its
  `brew test` passing since #927.

## 7. The first release

- [x] F1 Dry run of 0.5.0 (`-f version=0.5.0`): review the Portal deployments and the draft release, then drop
  the deployments.
- [x] F2 Release 0.5.0 (`-f version=0.5.0 -f dry-run=false`).
- [x] F3 Master's version as D6 decides, in a one-line PR; `platform`, `examples` and `xtc-app-template` move to it
  at the same time: #924, then xtclang/examples#39, xtclang/platform#35 and xtclang/xtc-app-template#17 once
  0.5.1-SNAPSHOT was published.
