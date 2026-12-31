# GitHub Workflows Documentation

This document describes the XVM project's CI/CD pipeline, workflow architecture, and how to use each workflow.

## Table of Contents

1. [Pipeline Overview](#pipeline-overview)
2. [Architecture: Build Artifacts vs Releases](#architecture-build-artifacts-vs-releases)
3. [Master Push Flow](#master-push-flow)
4. [Running Workflows by Hand](#running-workflows-by-hand)
5. [Lang Checks & Plugin Gating](#lang-checks--plugin-gating)
6. [Workflows Reference](#workflows-reference)
7. [Actions Reference](#actions-reference)
8. [Testing Publishing on Non-Master Branches](#testing-publishing-on-non-master-branches)
9. [Manual Testing](#manual-testing)
10. [Version Gating](#version-gating)
11. [Troubleshooting](#troubleshooting)

---

## Pipeline Overview

Workflows hand builds to each other as Actions artifacts, named by the commit they built, and publish them to
permanent places: Maven repositories, GitHub releases, the container registry, the Homebrew tap and the editors'
Marketplaces. Nothing is rebuilt to publish it: a publishing workflow gets the run that built it (`ci-run-id`) and the
commit (`commit`), downloads that run's artifact, and fails when the run built another commit.

```
push to master, pull request, dispatch              schedule (04:17 UTC, 05:47 backup), dispatch
        │                                                     │
        ▼                                                     ▼
commit.yml (Verify Commit)                          nightly.yml (Nightly)
├─ build-and-test: the XDK's build and tests        ├─ lsp-tests: every LSP server test, in 4 parts
│    → xdk-dist, consumer-maven-repo,               ├─ intellij: the plugin's tests, its release-grade
│      snapshot-maven-repo                          │    build, the Plugin Verifier → intellij-plugin-dist
├─ integration-test: the Gradle plugin, consumed    ├─ vscode: tests and VSIXs → vscode-extension,
├─ lang, lsp-tests, mcp-tests: the lang checks a    │    vscode-pre-release
│    change needs → vscode-extension                ├─ playbooks: both editors', every case, on our
└─ trigger-publishing: a master push, or a dispatch │    runner or GitHub's
   with publish-snapshots                           └─ publish: a scheduled run, or a dispatch on
        │                                                master with publish
        │                                                     │
        │ gh workflow run … -f ci-run-id=<run> -f commit=<commit>
        ├──────────────────────┬──────────────────────┐       │
        ▼                      ▼                      ▼       ▼
publish-docker.yml      homebrew-update.yml     publish-snapshot.yml
ghcr.io/xtclang/xvm:    the formula             XDK: Maven snapshots, the xdk-snapshots release
latest, <version>,      xdk-latest              IntelliJ plugin: the Marketplace's alpha channel,
<commit>                                          the intellij-plugin-snapshots release
                                                VS Code extension: the vscode-extension-snapshots
                                                  release, a Marketplace pre-release (master only)
                                                Language server: the lsp-server-snapshots release,
                                                  with either editor

release.yml (dispatch only): Maven Central, the Gradle Plugin Portal, both Marketplaces' release channels and the
GitHub release v<version>, then homebrew-update.yml (the formula xdk) and publish-docker.yml (the tag <version>)
```

### Flow Summary

1. **`commit.yml`** runs on every push to master, on every pull request into master (or `JIT`), and when dispatched.
   It builds and tests the XDK, runs the lang checks the change needs, and uploads the
   [build artifacts](#build-artifacts-handed-between-workflows).
2. **Publishing after `commit.yml`**: on a master push, or a dispatch with `publish-snapshots`, its
   `trigger-publishing` job starts `publish-snapshot.yml` for the XDK's snapshots, `publish-docker.yml` and
   `homebrew-update.yml` with `gh workflow run`, passing `ci-run-id` and `commit`.
3. **`nightly.yml`** runs once a day on master's head, and when dispatched on any branch: the LSP server's whole test
   set, the editor plugins' checks and both editors' playbooks, which master pushes leave out. A scheduled run, and a
   dispatch on master with `publish`, then starts `publish-snapshot.yml` for its own IntelliJ plugin and VSIXs.
4. **`release.yml`**, only when dispatched, releases the XDK, the Gradle plugin, the IntelliJ plugin and the VS Code
   extension from master; a dry run by default. See [github-release-process.md](github-release-process.md).

[Running Workflows by Hand](#running-workflows-by-hand) lists what each workflow does when dispatched.

---

## Architecture: Build Artifacts vs Releases

### Build artifacts, handed between workflows

Actions artifacts live for days, and a workflow finds one by the run that uploaded it and its name. Each name ends in
the commit the run built, all 40 characters: for a pull request its head, not the merge commit GitHub tests.

| Artifact | Made by | Holds | Read by | Kept |
|---|---|---|---|---|
| `xdk-dist-<commit>` | `commit.yml`'s `build-and-test`, on Ubuntu | `xdk-<version>.zip` | `publish-snapshot.yml`, `publish-docker.yml`, `homebrew-update.yml` (through the `download-ci-artifact` action) | 10 days |
| `snapshot-maven-repo-<commit>` | `build-and-test`, on a master push or a dispatch with `publish-snapshots` | the XDK's and the Gradle plugin's Maven publications | `publish-snapshot.yml`, for Maven Central Snapshots and GitHub Packages | 10 days |
| `consumer-maven-repo-<commit>` | `build-and-test`, on Ubuntu | the XDK and the Gradle plugin as a Maven repository | `commit.yml`'s `integration-test`, a build that consumes them | 10 days |
| `intellij-plugin-dist-<commit>` | `nightly.yml`'s `intellij` | the plugin's ZIP, `SHA256SUMS.txt`, `intellij-plugin-metadata.json` (its Marketplace version and channel) and the Plugin Verifier's reports | `publish-snapshot.yml`'s IntelliJ job; `nightly.yml`'s `server-jar` | 10 days |
| `vscode-extension-<commit>` | `commit.yml`'s `lang` job whenever it checks the extension; `nightly.yml`'s `vscode` | `xtc-language-<version>.vsix` | `publish-snapshot.yml`'s VS Code snapshot job, from the nightly's; `nightly.yml`'s `server-jar` | 14 days |
| `vscode-pre-release-<commit>` | `nightly.yml`'s `vscode` | the pre-release VSIX, whose patch is master's commit count | `publish-snapshot.yml`'s pre-release job | 14 days |
| `lsp-server-jar-<commit>` | `nightly.yml`'s `intellij`, once it is the jar that the plugin's ZIP bundles | `lsp-server-<version>-all.jar`, the language server's self-contained jar | `publish-snapshot.yml`'s language server job; `nightly.yml`'s `server-jar` | 10 days |
| `lsp-test-results-part-<n>-<commit>` | `commit.yml`'s and `nightly.yml`'s `lsp-tests` | the part's JUnit XML and timings | `commit.yml`'s `lang-complete`, `nightly.yml`'s `lsp-results`: the required suites ran and passed | 7 days |

The other artifacts are for people, and no workflow reads them: `lsp-stdio-test-results-<commit>` and
`mcp-test-results-<commit>` (7 days each), `plugin-verifier-reports-<commit>` (14 days), `manual-tests-logs-<commit>`
(10 days), `editor-playbooks.yml`'s `<editor>-playbook-reports` (14 days), and, after a failure,
`lsp-test-reports-part-<n>-<commit>`, `mcp-test-reports-<commit>`, `ci-diagnostics-<commit>`,
`ci-diagnostics-lang-<commit>`, `intellij-reports-<commit>` and `vscode-reports-<commit>` (7 days each).

A publishing workflow downloads an artifact from the run it was given:

```yaml
- name: Download the IntelliJ plugin artifact from CI
  uses: actions/download-artifact@v8
  with:
      name: intellij-plugin-dist-${{ steps.commit.outputs.commit }}  # the run's head commit, all 40 characters
      path: ./artifacts/intellij-plugin
      github-token: ${{ secrets.GITHUB_TOKEN }}
      repository: ${{ github.repository }}
      run-id: ${{ steps.commit.outputs.run-id }}                     # the ci-run-id input
```

### GitHub releases, published

Releases are permanent and public; their download URLs name the tag and the file, not the commit.

| Release | Holds | Updated by |
|---|---|---|
| `xdk-snapshots` (prerelease) | `xdk-<version>-SNAPSHOT.zip` | `publish-snapshot.yml`, at each XDK snapshot |
| `intellij-plugin-snapshots` (prerelease) | `xtc-intellij-plugin-<version>-SNAPSHOT.zip` and its `.sha256` | `publish-snapshot.yml`, at each IntelliJ plugin snapshot |
| `vscode-extension-snapshots` (prerelease) | `xtc-language-<version>.vsix` and its `.sha256` | `publish-snapshot.yml`, at each VS Code extension snapshot |
| `lsp-server-snapshots` (prerelease) | `lsp-server-<version>-SNAPSHOT-all.jar` and its `.sha256`, and the same jar as `lsp-server-all.jar` with its `.sha256` | `publish-snapshot.yml`, at each snapshot of either editor |
| `v<version>` | `xdk-<version>.zip`, `intellij-plugin-<version>.zip`, `xtc-language-<version>.vsix`, `lsp-server-<version>-all.jar` and its `.sha256`, and the same jar as `lsp-server-all.jar` with its `.sha256` | `release.yml`; its dry run leaves a draft and no tag |

A snapshot release is recreated at each publish, so its tag follows the build's commit; its notes give that commit
and the build's versions. For example:

- Snapshot: `https://github.com/xtclang/xvm/releases/download/xdk-snapshots/xdk-0.5.1-SNAPSHOT.zip`
- Release: `https://github.com/xtclang/xvm/releases/download/v0.5.0/xdk-0.5.0.zip`

---

## Master Push Flow

### Automatic Execution (SNAPSHOT version)

When you push to master with `version.properties` containing a `-SNAPSHOT` version:

```bash
# Example: version.properties
xdk.version=0.5.1-SNAPSHOT
```

**Sequence**:

1. **commit.yml** starts immediately
   ```
   ├─ Checkout code
   ├─ Setup Java & Gradle
   ├─ Build XDK (distZip, check)
   ├─ Run manual tests (unless skip-tests)
   ├─ Upload artifacts: xdk-dist, snapshot-maven-repo, consumer-maven-repo
   ├─ The lang core checks, when the push changed lang core's inputs (the plugins' checks are the nightly's)
   └─ trigger-publishing: start the three workflows below
   ```

2. **After CI completes successfully**, these run in parallel:

   **publish-docker.yml**:
   ```
   ├─ Download artifact from CI run
   ├─ Build amd64 image → push to GHCR
   ├─ Build arm64 image → push to GHCR
   ├─ Create multi-platform manifests
   ├─ Test images
   └─ Delete old images (the 10 newest stay; a release's image and latest are never deleted)
   ```

   **homebrew-update.yml**:
   ```
   ├─ Download artifact from CI run
   ├─ Calculate SHA256 from artifact
   ├─ Generate xdk-latest.rb from template
   ├─ Add dynamic version with timestamp
   ├─ Clone homebrew-xvm tap
   ├─ Commit & push formula update
   └─ Summary
   ```

   **publish-snapshot.yml**:
   ```
   ├─ XDK: validate that the version ends in -SNAPSHOT
   │  ├─ Download xdk-dist and snapshot-maven-repo from the CI run
   │  ├─ Publish Maven snapshots to GitHub Packages + Maven Central Snapshots
   │  ├─ Clean up old Maven package versions (keep 50)
   │  └─ Recreate the xdk-snapshots release
   └─ (the editor plugins' jobs skip: the nightly starts publish-snapshot.yml for them)
   ```

3. **The nightly** (`nightly.yml`, at 04:17 UTC, when master has moved since the last nightly that published) checks
   the editor plugins, runs their playbooks and the LSP server's whole test set on master's head, then starts
   `publish-snapshot.yml` for the editors whose package changed since then: the IntelliJ plugin to the Marketplace's
   alpha channel and the `intellij-plugin-snapshots` release, the VSIX to the `vscode-extension-snapshots` release and
   the pre-release VSIX to the VS Code Marketplace.

### Manual Execution

Every workflow can be dispatched; [Running Workflows by Hand](#running-workflows-by-hand) gives what each does then.

---

## Running Workflows by Hand

Each workflow runs by `workflow_dispatch`, from the Actions tab ("Run workflow") or with `gh workflow run`. A dispatch
runs the workflow file of the branch it names (`--ref`, default master), but GitHub offers a workflow for dispatch only
once its file is on master.

| Workflow | Dispatched, it | Branch | Publishes |
|---|---|---|---|
| `commit.yml` | builds and tests the XDK, and runs the lang checks the branch's changes need, or all of them (`include-lang`) | any | only with `publish-snapshots`: then what a master push publishes (the XDK's snapshots, Docker, Homebrew), from that branch |
| `nightly.yml` | runs the LSP server's whole test set, both editor plugins' checks and their playbooks, and builds them | any | the editors' snapshots, on master with `publish` (a scheduled run publishes them too) |
| `publish-snapshot.yml` | publishes what a given CI run built: the XDK's snapshots, the IntelliJ plugin, the VS Code extension | any | yes |
| `publish-docker.yml` | builds, tests and pushes the Docker image of a given CI run, or of a release | any | yes |
| `homebrew-update.yml` | writes the formula `xdk-latest` from a given CI run, or `xdk` from a release | any | yes, to the tap |
| `release.yml` | releases everything, or rehearses it (`dry-run`, the default) | master, for a release | not in a dry run |
| `editor-playbooks.yml` | runs the IntelliJ and VS Code compiler playbooks, on GitHub's runners or ours; the nightly calls it | any | no |
| `dependency-submission.yml` | submits the resolved Gradle dependency graph to GitHub | any | no |
| `validate-dependabot.yml` | validates `.github/dependabot.yml` | any | no |

A publishing workflow publishes to the same places from any branch: an XDK snapshot from a branch replaces master's
snapshot (Maven `<version>-SNAPSHOT`, the `xdk-snapshots` release, the formula `xdk-latest`) until master's next push;
an IntelliJ plugin goes to the Marketplace's alpha channel and the `intellij-plugin-snapshots` release, and a VSIX to
the `vscode-extension-snapshots` release. Only the VS Code Marketplace pre-release, and Docker's `latest` and version
tags, are master's alone. See
[Testing Publishing on Non-Master Branches](#testing-publishing-on-non-master-branches).

### Common tasks

```bash
# Build and test both editor plugins, with the LSP server's whole test set, on a branch; publishes nothing
gh workflow run nightly.yml --ref <branch>

# Publish the editors' snapshots now: master's head, after every nightly check passed
gh workflow run nightly.yml -f publish=true

# Publish what an earlier run built again: a commit.yml or nightly.yml run whose artifacts haven't expired
gh workflow run publish-snapshot.yml -f ci-run-id=<run> -f commit=<commit> -f publish-xdk-snapshots=false \
    -f publish-intellij-plugin=true -f publish-vscode-extension=true

# Check only that the VS Code Marketplace trusts publish-snapshot.yml; publishes nothing
gh workflow run publish-snapshot.yml -f check-vscode-pre-release=true -f publish-xdk-snapshots=false

# Rebuild the Docker image, or rewrite the snapshot formula, of a CI run
gh workflow run publish-docker.yml -f ci-run-id=<run> -f commit=<commit>
gh workflow run homebrew-update.yml -f ci-run-id=<run> -f commit=<commit>

# Rehearse a release (the default), then release
gh workflow run release.yml
gh workflow run release.yml -f dry-run=false

# The editors' compiler playbooks on a branch, all cases or some
gh workflow run editor-playbooks.yml --ref <branch> -f editors=both -f cases=X259,X324 -f runner=hosted
```

A run's ID is in its URL (`…/actions/runs/<run>`), or `gh run list --workflow <workflow>.yml`; `commit` is the commit
it built, full or its first characters. Each workflow's inputs are in its section of the
[Workflows Reference](#workflows-reference).

---

## Lang Checks & Plugin Gating

The lang composite build (`lang/`) is gated separately from the rest of the XDK build, because resolving it (the IntelliJ plugin in particular) makes Gradle noticeably slower. `commit.yml` runs four kinds of lang checks, each only when a change needs it, and on a master push only the lang core and the MCP server's checks: the plugins' are `nightly.yml`'s (see [Plugin publishing](#plugin-publishing)):

| Check | Runs | Where |
|-------|------|-------|
| **Lang core** | native libraries, DSL tests, the packaged server's stdio tests; with `tree-sitter-tests`, the grammar and the XDK corpus parse | the `lang` job's Gradle step |
| **LSP server tests** | the server's own tests, for the core and IntelliJ checks: the default set in 2 parts, every test in 4 parts with `lsp-heavy-tests` (`nightly.yml` runs every test each night) | the `lsp-tests` job, beside `lang` |
| **MCP server** | the tests of the LSP server's MCP server and its tools, slow ones included, and the server's checks but its other tests, of the packaged server's only those that start the MCP mode; only for a change to the MCP server (`nightly.yml` runs its tests each night) | the `mcp-tests` job, beside `lang` |
| **IntelliJ plugin** | lang's check, which leaves out the plugin's own tests (only `nightly.yml` runs them), and the Plugin Verifier; not on master pushes | the `lang` job's Gradle step |
| **VS Code extension** | headless tests, the VSIX and the pre-release VSIX; not on master pushes | the `lang` job's Gradle step |

### What each check reads

`.github/scripts/ci-changes.py`, run once by the `changes` job, holds the one definition of what the checks read, inside `lang/` and outside it, and derives from it both which checks a change needs and a fingerprint of each check's inputs. A file belongs to the first group that matches it:

| Group | Files | Needs |
|-------|-------|-------|
| `vscode` | `doc/logo/x.jpg` (the VS Code extension's icons are generated from it) | VS Code extension |
| `docs` | any `*.md`, the VSIX's `README.md` and `LICENSE.md` included, and the rest of the `doc/` tree | nothing |
| `intellij` | `lang/intellij-plugin/**`, `XtcProjectCreator.java` (synced into the plugin) | IntelliJ plugin |
| `vscode` | `lang/vscode-extension/**` | VS Code extension |
| `mcp` | `org/xvm/lsp/mcp/**` in the LSP server's main and test sources | MCP server |
| `build` | the rest of `lang/**`, `build-logic/settings-plugins/**`, `build-logic/common-plugins/**`, the Gradle wrapper, root `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `version.properties`, `gradle/gradle-daemon-jvm.properties` | all but the MCP server |
| `compiler` | `javatools/**`, `javatools_utils/**`, `javatools_bridge/**`, `javatools_turtle/**`, `lib_ecstasy/**`, `lib_runner/**`, `lib_xunit/**`, `lib_xunit_engine/**`, `xdk/**`, `plugin/**` | lang core |
| `libraries` | the other `lib_*/**` (bundled in both plugins, so the nightly publishes them) | nothing |

Version catalog entries belong to the group whose sources use them, found from the `libs.…` accessors and resolved through `version.ref`: `lang-intellij-ide` is an `intellij` entry, `lang-node` a `vscode` entry, and `junit`, used by the lang build and the build-logic it includes, a `build` entry. A catalog entry nothing in lang uses (such as `gson`) needs no lang check.

So a VS Code-only change (such as the weekly Dependabot npm bumps) does not build and verify the IntelliJ plugin with the two IntelliJ distributions (~3 GB) that downloads, an IntelliJ-only change does not run the VS Code tests, a change to the MCP server alone runs neither the LSP server's other tests nor a plugin's checks, and a compiler change, or one to a library that the LSP server runs programs and tests with, runs only the core checks. A change to another library or to `manualTests` alone runs no lang check: few of the core checks' tests read those files, and `nightly.yml`, which runs every test, finds one that such a change breaks. It also finds an MCP tool that a change to the rest of the LSP server breaks.

### Integration and slow tests

Two JUnit tags, shared by the Java projects (`javatools_utils`' test fixtures), keep the longer tests out of a local build: `integration` (`@IntegrationTest`) for tests that start Gradle builds or that compile and run modules with the installed XDK, and `slow` (`@Slow`) for the few that take much longer than the others, all of them the Gradle plugin's today. `-Porg.xtclang.java.test.tags` chooses the tests: `default` leaves out both kinds, `all` runs every test, and any other value is a JUnit tag expression, such as `integration`.

`build-and-test` always runs the integration tests. It runs the slow ones too on every master push and dispatch, and for a pull request that changes the plugin or its build (the `changes` job's `plugin` output); other pull requests pass `!slow`.

### Documentation-only changes

A pull request or a master push whose changes are all in the `docs` group needs no build or tests: the `changes` job reports `docs-only=true`, `build-and-test` (and the plugin integration test after it) is skipped, and the required `All builds complete` check reports success. A master push like that publishes no snapshot, Docker image or Homebrew formula, which would be the previous push's build again, and `release.yml` can release the commit at once: it requires a passed `commit.yml` run, and builds and tests what it releases itself.

Documentation that a build packages is the exception: markdown under a `src/main/resources` tree, such as the READMEs of the XDK distribution in `xdk/src/main/resources/xdk`, ships in a build's output, so a change to it builds and, on master, publishes. Manual dispatches always build.

### Skipping checks a pull request already passed

A pull request re-ran its lang checks on every push while its diff touched lang, even when the push (a rebase, a commit elsewhere) left a check's inputs unchanged. Each check that passes on a pull request saves an empty Actions cache entry, `lang-<check>-passed-<fingerprint>`, and later runs of the pull request with the same fingerprint skip that check. Pull request caches are scoped to the pull request, so markers never cross pull requests. Master pushes and manual dispatches never skip.

### Plugin publishing

A pull request that changes a plugin's inputs (a `build` change counts for both) runs that plugin's checks, and skips
them on later pushes once they passed on the same inputs. A master push runs neither plugin's checks: `nightly.yml`
checks both on master's head each night, so a change elsewhere that breaks a plugin shows there the next morning (D7 in
[the release plan](../doc/release-plan.md#decisions)). A dispatch of `commit.yml` with `include-lang` runs both.

`commit.yml` publishes neither plugin. `nightly.yml` publishes the plugins' snapshots from its own builds, once every
check passed: a scheduled run on master, which runs when master has moved since the last nightly that published, and a
dispatch on master with `publish`. A scheduled run publishes only a plugin whose package changed since that nightly:
its own sources, the build, or the compiler, which the LSP server in each package bundles; a test source changes no
package (`ci-changes.py`'s packages). A dispatch with `publish` publishes both. A dispatch on another branch, or on
master without `publish`, checks and builds them and publishes nothing.

| `nightly.yml` run | Plugin checks | Plugins published |
|---|---|---|
| scheduled, master moved since the last nightly that published | yes | those whose package changed |
| scheduled, master at the last nightly that published | no | no |
| dispatched on master with `publish` | yes | both |
| dispatched without `publish`, or on another branch | yes | no |

The lang checks run on Linux: on our own runner (`.github/runner`, labeled `xvm-self-hosted`) when one is online, and
otherwise on GitHub's. The `lang` job's Gradle
step passes `-PincludeBuildLang=true -PincludeBuildAttachLang=true` to its own `./gradlew` invocation rather than
relying on the job-level env, so the lang composite build is included only for that command.

### What's published where

| What | When | Where |
|------|------|-------|
| XDK Maven snapshots: `org.xtclang:xdk`, the Gradle plugin `org.xtclang:xtc-plugin` and its plugin marker | every `push` to `master` | Maven Central Snapshots, GitHub Packages |
| XDK snapshot zip | every `push` to `master` | the `xdk-snapshots` release |
| Docker image | every `push` to `master` | `ghcr.io/xtclang/xvm`, tagged `latest`, `<version>-SNAPSHOT` and `<commit>` |
| Homebrew formula `xdk-latest` | every `push` to `master` | the tap `xtclang/homebrew-xvm` |
| **IntelliJ plugin snapshot** | each scheduled `nightly.yml` on master that finds its package changed, and a dispatch of it on master with `publish` ([Plugin publishing](#plugin-publishing)) | the JetBrains Marketplace, in the channel `xdk.intellij.release.channel` in `version.properties` names (currently `alpha`), as a timestamped version (`0.5.1-SNAPSHOT.20261213000814`); the `intellij-plugin-snapshots` release |
| **VS Code extension snapshot** | each scheduled `nightly.yml` on master that finds its package changed, and a dispatch of it on master with `publish` | the `vscode-extension-snapshots` release; for a commit on `master`, the VS Code Marketplace, as a pre-release whose patch is master's commit count (`0.5.9698`) |
| A release | `release.yml`, dispatched | Maven Central, the Gradle Plugin Portal, both Marketplaces' release channels, the GitHub release `v<version>`, the formula `xdk` and the image tag `<version>`: see [github-release-process.md](github-release-process.md#what-a-release-publishes) |

Note on Marketplace: the snapshot pipeline (`publish-snapshot.yml`) uploads to JetBrains Marketplace's `alpha` channel; `release.yml` uploads releases to its stable channel. Each snapshot gets its own timestamped version because Marketplace versions are immutable.
The VS Code Marketplace takes only major.minor.patch, from one version line for releases and pre-releases: `release.yml`
publishes releases, numbered as the XDK, and `publish-snapshot.yml` each build of master as a pre-release, with the
XDK's major.minor and master's commit count as its patch, far above any release's. VS Code offers pre-releases only to
those who switched to them.

---

## Workflows Reference

### commit.yml (Verify Commit)

**Trigger**: Every push to master, every pull request into master or `JIT`, manual

**Purpose**: Build and test the XDK, run the lang checks a change needs, upload the
[build artifacts](#build-artifacts-handed-between-workflows), and start publishing on a master push

**Platforms**: Ubuntu (default), Windows (optional via input)

**Key Steps**:
1. Setup XVM project (checkout, versions, Java, Gradle)
2. Build XDK (`distZip`, `check`; no `clean`, as a runner starts from a fresh checkout)
3. Run manual tests inline (configurable)
4. Upload `xdk-dist-{commit}`, `consumer-maven-repo-{commit}` and, when it publishes, `snapshot-maven-repo-{commit}`
   (Ubuntu only)
5. The plugin integration test, the lang checks (`lang`, `lsp-tests`, `mcp-tests`, `lang-complete`), and `trigger-publishing`

**Manual Trigger Inputs**:
- `publish-snapshots`: Trigger snapshot, Docker, and Homebrew publishing after build (default: false)
  - Set `true` to test the existing snapshot publication pipeline on non-master branches
  - The editor plugins' snapshots are `nightly.yml`'s; see [Lang Checks & Plugin Gating](#lang-checks--plugin-gating)
- `include-lang`: Run every lang check (default: false)
- `lsp-heavy-tests`: Run every LSP test and case, including the ones that start processes (default: false; also
  enable `include-lang`)
- `tree-sitter-tests`: Run the Tree-sitter adapter's own tests and the XDK corpus parse (default: false; also enable
  `include-lang`)
- `platforms`: Run on specific platform(s) or all
  - Options: `ubuntu-latest`, `windows-latest`, `all`
  - Default: `ubuntu-latest`
- `extra-gradle-options`: Extra Gradle CLI options
- `skip-tests`: Skip manual tests (default: false)
- `parallel-test-mode`: Run manual tests in parallel (default: false)

**Manual Test Configuration**:
- Set via workflow inputs when manually triggering
- Inline execution to keep cache hot
- Tasks: `runCiTestTasks` (`runXtc`, `runTwoTestsInSequence`, `runSequential`, `runJitTests`, `runSmallFloatsJit`), or `runCiTestTasksParallel` with `runParallel` in place of `runSequential` when `parallel-test-mode=true`

**Example Manual Trigger**:
```bash
# Build and test only (no publishing)
gh workflow run commit.yml \
  --ref your-branch \
  -f platforms=ubuntu-latest \
  -f skip-tests=false \
  -f parallel-test-mode=false

# Build, test, AND trigger publishing workflows
gh workflow run commit.yml \
  --ref your-branch \
  -f publish-snapshots=true \
  -f platforms=ubuntu-latest
```

**Artifact Output**: see [Build artifacts, handed between workflows](#build-artifacts-handed-between-workflows)

---

### publish-snapshot.yml (Publish Snapshots)

**Trigger**:
- Automatic: `commit.yml`'s `trigger-publishing` starts it after a master push, for the XDK's snapshots; `nightly.yml`'s
  `publish` job starts it for the editors
- Manual: Any branch via workflow_dispatch

**Purpose**: Publish what a CI run built: the XDK's Maven snapshots and snapshot zip, the IntelliJ plugin, the VS Code
extension. Four jobs, one per input below; none rebuilds what it publishes, except the XDK's Maven snapshots when no
`ci-run-id` is given

**Version Requirement**: **MUST** contain `-SNAPSHOT` (validated)

**Key Steps**:
1. Setup XVM project
2. **Validate version contains -SNAPSHOT** (fails if not)
3. Determine commit and run-id (a `commit` input, which `commit.yml` passes, must be the CI run's commit; it names
   the run)
4. Download `xdk-dist-{commit}` and `snapshot-maven-repo-{commit}` from the CI run
5. Publish Maven snapshots to GitHub Packages + Maven Central Snapshots (without `ci-run-id`, built from the checkout)
6. Clean up old Maven packages:
   - `org.xtclang.xdk` (keep 50)
   - `org.xtclang.xtc-plugin` (keep 50)
   - `org.xtclang.xtc-plugin.org.xtclang.xtc-plugin.gradle.plugin` (keep 50)
7. Publish to GitHub snapshot release (overwrites; only from a CI run's artifact)
8. Generate summary

**IntelliJ plugin snapshot** (`publish-intellij-plugin=true`, needs `ci-run-id`):
- Downloads the CI-built `intellij-plugin-dist-{commit}` artifact; it does not rebuild the plugin
- Uploads it to the JetBrains Marketplace, in the channel and with the version `intellij-plugin-metadata.json` gives
  (`alpha`, `0.5.1-SNAPSHOT.<yyyyMMddHHmmss>`)
- Release tag: `intellij-plugin-snapshots` (prerelease), assets `xtc-intellij-plugin-{VERSION}.zip` and its `.sha256`

**GitHub Release Behavior**:
- Release tag: `xdk-snapshots` (prerelease)
- Asset name: `xdk-{VERSION}.zip` (e.g., `xdk-0.5.1-SNAPSHOT.zip`)
- Overwrites previous snapshot (always latest)
- Includes commit SHA in release notes

**VS Code extension snapshot** (`publish-vscode-extension=true`, needs `ci-run-id`):
- Downloads the CI-built `vscode-extension-{commit}` artifact; it does not rebuild the extension
- Release tag: `vscode-extension-snapshots` (prerelease)
- Assets: `xtc-language-{VERSION}.vsix` and its `.sha256`
- Like `intellij-plugin-snapshots` (and `xdk-snapshots`), the release is recreated on each publish so its tag follows the build commit; download URLs are keyed by tag and stay stable

**VS Code extension pre-release** (the same `publish-vscode-extension=true`):
- Downloads the CI-built `vscode-pre-release-{commit}` artifact, which `commit.yml`'s `lang` job or `nightly.yml`'s
  `vscode` job packages with `packagePreReleaseExtension -Pvscode.prerelease.patch=<commit count>`; it does not
  rebuild the extension
- Publishes only a commit on `master`, with `vsce publish --oidc --pre-release --skip-duplicate`, as a Marketplace
  version is permanent; for another commit it checks only that the Marketplace trusts the workflow
- `-f check-vscode-pre-release=true -f publish-xdk-snapshots=false` runs only that check, on any branch, and
  publishes nothing
- The `xtclang` publisher's Trusted Publishing policies name `publish-snapshot.yml` beside `release.yml`

**Manual Trigger Inputs**:
- `ci-run-id`: The `commit.yml` or `nightly.yml` run whose artifacts to publish; without it, only the XDK's Maven
  snapshots are published, built from the checkout
- `commit`: The commit `ci-run-id` built, full or abbreviated; names the run, which fails when it is not that commit
- `publish-xdk-snapshots`: The XDK's Maven snapshots and the `xdk-snapshots` release (default: true)
- `publish-intellij-plugin`: The IntelliJ plugin snapshot (default: false)
- `publish-vscode-extension`: The VS Code extension snapshot, and from master the Marketplace pre-release (default:
  false)
- `check-vscode-pre-release`: Only check that the VS Code Marketplace trusts this workflow; publishes nothing (default:
  false)
- `extra-gradle-options`: Extra Gradle options for the publish steps

The run's artifacts must still exist (10 days for the XDK's and the IntelliJ plugin's, 14 for the VSIXs), and a
plugin's artifact exists only when that run built the plugin to publish: a `commit.yml` run that published it, or any
`nightly.yml` run.

**Example Manual Trigger**:
```bash
# The editors' snapshots of a nightly run, not the XDK's
gh workflow run publish-snapshot.yml -f ci-run-id=<run> -f commit=<commit> -f publish-xdk-snapshots=false \
    -f publish-intellij-plugin=true -f publish-vscode-extension=true
```

---

### publish-docker.yml (Publish Docker Images)

**Trigger**:
- Automatic: `commit.yml`'s `trigger-publishing` starts it after a master push; `release.yml` with `release-version`
- Manual: Any branch via workflow_dispatch

**Purpose**: Build and publish multi-platform Docker images

**Platforms**: linux/amd64, linux/arm64

**Key Steps**:
1. **Compute tags** (separate job):
   - Master: `latest`, `{VERSION}`, `{COMMIT}`
   - Branch: `{BRANCH}`, `{COMMIT}`
   - `{COMMIT}` is the commit the CI run built. A dispatched run starts on the branch's head, which can be a later
     commit when another merge landed while CI ran; the tags and the image's revision label don't use it
   - Release (`release-version`, from `release.yml`): `{VERSION}` only; `latest` stays master's snapshot
2. **Build per architecture** (matrix job):
   - Download build artifact from CI run (a release: the release's `xdk-{VERSION}.zip`)
   - Copy to Docker context
   - Build image for platform
   - Push to GHCR with architecture-specific tags
3. **Create manifests** (combines architectures):
   - For each base tag, create multi-platform manifest
   - Links `{tag}-amd64` and `{tag}-arm64`
4. **Test images**:
   - Run `xtc --version`
5. **Clean up** (optional), by `.github/scripts/ghcr-cleanup.sh`:
   - Never deletes a version tagged `latest*` or with a version number (a release such as `0.5.0`, its `-amd64` and
     `-arm64` images, and `{VERSION}` of the snapshot), nor an image a kept index names
   - Of the other images, keeps the 10 newest tagged ones and deletes the rest, untagged ones included (those whose
     tags a newer image took)
   - GHCR names a container version by its digest, so a pattern for `actions/delete-package-versions`' `ignore-versions`
     never matches a tag: that action deleted the 0.5.0 images
   - `DRY_RUN=true .github/scripts/ghcr-cleanup.sh xtclang xvm` lists what it would delete

**Manual Trigger Inputs**:
- `ci-run-id`: The `commit.yml` run whose `xdk-dist-{COMMIT}` artifact to build from (required for a snapshot;
  `commit.yml` passes it)
- `commit`: The commit `ci-run-id` built, full or abbreviated (`commit.yml` passes it); names the run, which fails
  when it is not that commit
- `release-version`: Build the image of that release, tagged with its version only
- `skip-tests`: Skip Docker image tests (default: false)
- `cleanup`: Run cleanup after build (default: true)

**Example Manual Trigger**:
```bash
gh workflow run publish-docker.yml \
  --ref master \
  -f ci-run-id=<commit.yml run id> \
  -f commit=<commit> \
  -f skip-tests=false \
  -f cleanup=true
```

**Published Images**:
- Registry: `ghcr.io/xtclang/xvm`
- Tags (master):
  - `ghcr.io/xtclang/xvm:latest`
  - `ghcr.io/xtclang/xvm:0.5.1-SNAPSHOT`
  - `ghcr.io/xtclang/xvm:abc123def...`
- Tags (release):
  - `ghcr.io/xtclang/xvm:0.5.0`
- Tags (branch):
  - `ghcr.io/xtclang/xvm:branch-name`
  - `ghcr.io/xtclang/xvm:abc123def...`

**Usage**:
```bash
docker pull ghcr.io/xtclang/xvm:latest     # master's latest snapshot
docker pull ghcr.io/xtclang/xvm:0.5.0      # a release
docker run --rm ghcr.io/xtclang/xvm:latest xtc --version
```

---

### homebrew-update.yml (Update Homebrew)

**Trigger**:
- Automatic: `commit.yml`'s `trigger-publishing` starts it after a master push; `release.yml` with `release-version`
- Manual: Any branch via workflow_dispatch

**Purpose**: Update the Homebrew tap: the formula `xdk-latest` with master's latest snapshot, or, given
`release-version` (as `release.yml` does), the formula `xdk` with that release

**Formula**: `xdk-latest.rb` (class `XdkLatest`), or `xdk.rb` (class `Xdk`) for a release; each declares the other
with `conflicts_with`

**Key Steps**:
1. Setup XVM project (metadata only, no build)
2. Determine XDK version (from version.properties or input)
3. Determine commit and run-id (a `commit` input, which `commit.yml` passes, must be the CI run's commit; it names
   the run)
4. Download build artifact from CI run (a release: the release's `xdk-{VERSION}.zip`)
5. Calculate SHA256 from artifact
6. Build release URL pointing to GitHub snapshot release
7. Generate dynamic version with timestamp:
   - Format: `{VERSION}.{YYYYMMDDHHMMSS}`; a release keeps its plain version
   - Example: `0.5.1-SNAPSHOT.20261210162929`
   - Ensures `brew upgrade` works correctly
8. Clone homebrew-xvm tap repository
9. Copy template `.github/scripts/xdk-latest.rb.template`
10. Replace placeholders with `sed`:
    - `{{CLASS_NAME}}` → `XdkLatest`, or `Xdk` for a release
    - `{{CONFLICTS_WITH}}` → the other formula
    - `{{RELEASE_URL}}` → GitHub Release URL
    - `{{DYNAMIC_VERSION}}` → Timestamped version
    - `{{SHA256}}` → Calculated hash
    - `{{JAVA_VERSION}}` → Java version from version.properties
11. Commit and push to homebrew-xvm repo
12. Generate summary

**Manual Trigger Inputs**:
- `ci-run-id`: The `commit.yml` run whose `xdk-dist-{COMMIT}` artifact to use (required for a snapshot;
  `commit.yml` passes it)
- `commit`: The commit `ci-run-id` built, full or abbreviated (`commit.yml` passes it); names the run, which fails
  when it is not that commit
- `release-version`: Write the formula `xdk` for that release, from its GitHub release
- `xdk-version`: Override version (default: use version.properties)

**Example Manual Trigger**:
```bash
gh workflow run homebrew-update.yml -f ci-run-id=<commit.yml run id> -f commit=<commit>
```

**Homebrew Tap Repository**: `github.com/xtclang/homebrew-xvm`

**User Installation**: the release is the formula `xdk`, the latest snapshot `xdk-latest`. Both install `xtc`, so
each declares the other with `conflicts_with` and only one can be installed at a time. Since Homebrew 6,
a third-party formula loads only when trusted: installing by the full name trusts that formula, and
`brew trust --formula xtclang/xvm/<formula>` or `brew trust xtclang/xvm` trust it ahead of a short-name install;
`brew tap` alone trusts nothing. The tap's README gives the details.
```bash
brew install xtclang/xvm/xdk           # the latest release
brew install xtclang/xvm/xdk-latest    # or the latest snapshot

# Upgrade
brew update && brew upgrade xdk          # to a new release
brew update && brew upgrade xdk-latest   # to the latest snapshot
```

**Important**: Homebrew caches tap metadata locally. You must run `brew update` to refresh the tap before
`brew upgrade` will detect new versions.

**Dependencies**: `openjdk@{version}` (from version.properties)

---

### nightly.yml (Nightly)

**Trigger**: A schedule, every day at 04:17 UTC on master's head, and at 05:47 UTC in case GitHub dropped the first (a
run after one that passed on the same head does nothing); manual (`workflow_dispatch`) on any branch

**Purpose**: Runs the checks that per-commit CI is to leave out (section 2 of
[doc/release-plan.md](../doc/release-plan.md)), and publishes the editors' snapshots when asked

- `plan`: a scheduled run does nothing when the last successful nightly that published (a scheduled one, or a
  dispatch with `publish`) ran on master's head, as the API answers; otherwise it publishes only the editors whose
  package changed since that nightly (`ci-changes.py`). It publishes only on master: a scheduled run, or a dispatch
  with `publish`
- `lsp-tests`: the LSP server's whole test set (`-PlspTests=all`) in four parts, which `commit.yml` leaves out, and
  `lsp-results`, which requires the suites that drive the compiler, as `commit.yml`'s `lang-complete` does
- `intellij`: lang's check with the IntelliJ plugin attached (`-PincludeBuildAttachIntellijPlugin=true`), so its own
  tests run, which `commit.yml` doesn't run; the release-grade plugin and the Plugin Verifier on the catalog's pinned
  IDEs. It uploads `intellij-plugin-dist-{commit}`, and `lsp-server-jar-{commit}`, the server jar that the plugin bundles
- `vscode`: the VS Code extension's headless tests, its VSIX and the Marketplace pre-release VSIX, uploaded as
  `vscode-extension-{commit}` and `vscode-pre-release-{commit}`
- `server-jar`: requires `lsp-server-jar-{commit}` to be the jar that both editors bundle, byte for byte. Both editor
  jobs give the server the commit's time as its build time (`-PsourceDateEpoch`), so their builds of it are the same
- `playbooks`: both editors' playbooks, every case, through `editor-playbooks.yml`: on our own runner when one is
  online, which `plan` asks GitHub as `commit.yml` does, else on GitHub's. Each editor's reports are uploaded as
  `<editor>-playbook-reports`
- `publish`: after every check passed, starts `publish-snapshot.yml` for this run's IntelliJ plugin and VSIX, with
  `publish-xdk-snapshots=false`, so the Marketplaces' policies for `publish-snapshot.yml` cover it
- `report`: a failed scheduled run opens the issue "The nightly build fails", or comments on it while it is open
- Every job restores the Actions cache read-only: only master's per-commit CI writes it

**Manual Trigger Inputs**:
- `publish`: Publish the editors' snapshots once every check passed; only on master (default: false)

**Artifacts**: `intellij-plugin-dist-{commit}`, `vscode-extension-{commit}`, `vscode-pre-release-{commit}` and
`lsp-test-results-part-{n}-{commit}`, as listed in
[Build artifacts, handed between workflows](#build-artifacts-handed-between-workflows); a `publish-snapshot.yml` run
given this run's ID can publish them again while they last

**Manual Trigger**:
```bash
gh workflow run nightly.yml                     # master, publishes nothing
gh workflow run nightly.yml --ref <branch>      # a branch's checks before it merges; never publishes
gh workflow run nightly.yml -f publish=true     # master, and publishes the editors' snapshots
```

---

### editor-playbooks.yml (Editor Playbooks)

**Trigger**: The nightly (`workflow_call`), for every case; manual (`workflow_dispatch`), on any branch. No push or
pull request runs it

**Purpose**: The IntelliJ and VS Code compiler playbooks, on a virtual display, one job per editor: on GitHub's
runners in the playbook container (`lang/intellij-plugin/container/playbook.sh`), or on our own runner
(`.github/runner`, labeled `xvm-self-hosted`), whose image is the playbook container's

**Manual Trigger Inputs**:
- `editors`: `both`, `intellij` or `vscode` (default: both)
- `cases`: Case ids, comma-separated (`X259,X324`), or `all` (default: all)
- `runner`: `hosted` (GitHub's) or `self-hosted` (ours, waiting until one is online) (default: hosted)

**Artifacts**: `<editor>-playbook-reports` (14 days): the run directories, which the playbook's report tools read as
they read a local run's, and the container's log, whether the cases pass or not

**Duration**: on GitHub's runners, every case took 43 minutes for IntelliJ and 28 for VS Code, the image's build
included (2026-12-18). A job ends at 120 minutes

**Example Manual Trigger**:
```bash
gh workflow run editor-playbooks.yml --ref <branch> -f editors=intellij -f cases=all -f runner=self-hosted
```

---

### Release Workflow (release.yml)

**Purpose**: Releases the XDK, the Ecstasy Gradle plugin, the IntelliJ plugin and the VS Code extension from master,
when dispatched

- A dry run (the default) builds and tests the release, has Maven Central validate the deployments and then drops
  them, checks the Gradle plugin with the Plugin Portal, checks that the VS Code Marketplace trusts the workflow,
  creates a draft GitHub release, and lists the Homebrew and Docker runs a release would start; it publishes
  nothing. Every release follows a passing dry run.
- A release run publishes to Maven Central and the Gradle Plugin Portal, uploads the IntelliJ plugin to the
  JetBrains Marketplace's stable channel, publishes the VS Code extension to the VS Code Marketplace, tags the
  release commit `v<version>`, creates the GitHub release, and runs `homebrew-update.yml` and `publish-docker.yml`
  for the formula `xdk` and the image `ghcr.io/xtclang/xvm:<version>`
- Last, a release opens a PR that moves master to the next snapshot, for a maintainer to approve and merge, and
  starts `commit.yml` on its branch for the required check (a PR opened with `GITHUB_TOKEN` starts no workflow, and
  nor does a merge it makes, so the PR has no auto-merge); a dry run names the version.
  A failure there doesn't fail the release; its summary says master wasn't moved
- Only started by hand (`workflow_dispatch`): no push, merge, tag or schedule runs it
- Inputs: `version` (default: `version.properties` without `-SNAPSHOT`), `next-version` (default: the next patch;
  `-SNAPSHOT` is added), `dry-run` (default: true)
- Each step skips what is already published, so a failed release is run again

See [github-release-process.md](github-release-process.md).

---

### dependency-submission.yml (Dependency Graph Submission)

**Trigger**: Pushes to master, manual

**Purpose**: Submit the resolved Gradle dependency graph to GitHub so Dependabot alerts and Gradle security-update PRs can use the actual runtime dependency graph.

**Key Steps**:
1. Fetch sources and setup project
2. Include production Gradle composite builds
3. Resolve Gradle dependencies without running tests
4. Submit the dependency graph through GitHub's Dependency Submission API

**Notes**:
- GitHub's Dependabot Gradle version updater can edit `build.gradle(.kts)` and `gradle/libs.versions.toml` directly.
- Gradle security alerts require dependency graph submission; GitHub does not run Gradle from Dependabot to discover the resolved graph.
- Test/manual-test builds are excluded from the submitted graph to keep alerts focused on production dependencies.

**Manual Trigger**:
```bash
gh workflow run dependency-submission.yml
```

---

### validate-dependabot.yml (Validate Dependabot Configuration)

**Trigger**: Manual only (`workflow_dispatch`)

**Purpose**: Checks `.github/dependabot.yml`'s YAML syntax, then validates it against the published Dependabot
configuration schema with `bin/validate-dependabot-config.sh`, which also runs locally

---

## Actions Reference

### setup-xvm-project

**Purpose**: Complete XVM project setup (checkout, versions, build environment)

**Location**: `.github/actions/setup-xvm-project/action.yml`

**Inputs**:
- `setup-build`: Setup Java/Gradle (default: true)
  - Set `false` for metadata-only jobs
- `cache-read-only`: Gradle cache read-only mode (default: false)
  - Set `true` to reuse cache from CI build
- `checkout-depth`: Git checkout depth (default: 1)
- `enable-debug`: Enable debug logging (default: false)

**Outputs**:
- `java-version`: Java version from version.properties
- `xdk-version`: XDK version (e.g., `0.4.4-SNAPSHOT`)
- `xdk-version-release`: Without `-SNAPSHOT` (e.g., `0.4.4`)
- `xdk-version-next-snapshot`: Patch bumped (e.g., `0.4.5-SNAPSHOT`)
- `gradle-version`: Gradle version from gradle-wrapper.properties
- `java-distribution`: Java distribution (temurin)
- `gradle-options`: Standard Gradle CLI options
- `gradle-jvm-opts`: Standard Gradle JVM options (GRADLE_OPTS)

**Steps**:
1. Fetch sources
2. Extract versions from properties files
3. Compute release and next snapshot versions
4. Compute Kotlin toolchain Java version (main - 1)
5. Setup Java for Kotlin toolchain (if setup-build)
6. Setup Java (main) (if setup-build)
7. Setup Gradle (if setup-build)
8. Validate Gradle wrapper (if setup-build)

**Usage**:
```yaml
- name: Setup XVM Project
  id: versions
  uses: ./.github/actions/setup-xvm-project
  with:
      setup-build: true
      cache-read-only: false
      enable-debug: false
```

---

### publish-github-release

**Purpose**: Publish XDK build artifact to GitHub Release

**Location**: `.github/actions/publish-github-release/action.yml`

**Inputs**:
- `artifact-path`: Path to XDK zip file (build artifact)
- `xdk-version`: XDK version
- `commit`: Commit SHA for metadata
- `repo`: Repository in format `owner/repo`
- `github-token`: GitHub token with contents:write
- `release-tag`: Override release tag (optional, default: `xdk-snapshots`)

**Outputs**:
- `release-url`: URL of published release
- `asset-name`: Name of published asset

**Behavior** (snapshots only; `release.yml` creates releases itself):
- Renames artifact to `xdk-{VERSION}.zip`
- Creates or updates `xdk-snapshots` prerelease
- Overwrites previous snapshot asset
- Includes commit SHA in release notes

**Usage**:
```yaml
- name: Publish to GitHub Release
  uses: ./.github/actions/publish-github-release
  with:
      artifact-path: ./artifacts/xdk-0.5.1-SNAPSHOT.zip
      xdk-version: 0.5.1-SNAPSHOT
      commit: abc123def456...
      repo: ${{ github.repository }}
      github-token: ${{ secrets.GITHUB_TOKEN }}
```

### download-ci-artifact

**Purpose**: Download and validate the XDK build artifact of a `commit.yml` run; `publish-snapshot.yml`,
`publish-docker.yml` and `homebrew-update.yml` use it

**Location**: `.github/actions/download-ci-artifact/action.yml`

**Inputs**:
- `run-id`: CI workflow run ID to download the artifact from
- `commit`: Commit SHA that names the artifact, `xdk-dist-{COMMIT}`
- `github-token`: GitHub token with actions:read
- `repository`: Repository in format `owner/repo`
- `output-path`: Directory to download to (default: `./artifacts`)

**Outputs**:
- `artifact-path`: Full path to the downloaded XDK zip
- `artifact-name`: Name of the downloaded artifact
- `metadata-file`: Full path to the artifact's metadata file

---

## Testing Publishing on Non-Master Branches

### Overview

To test the complete publishing pipeline (snapshot, Docker, Homebrew) from a non-master branch **without** merging to master, manually dispatch the **Verify Commit** workflow. When manually triggered with `publish-snapshots=true`, Verify Commit automatically triggers all three publishing workflows after successful completion.

To test a workflow you changed, push the branch and dispatch it with `--ref <branch>`: the run uses the branch's file.
A workflow not yet on master can't be dispatched, so to try one before it merges, give it a temporary `push` trigger
for its branch and remove it before review.

### Single Command to Test Publishing

```bash
gh workflow run commit.yml --ref your-branch-name -f publish-snapshots=true
```

This command will:
1. Build and test your branch
2. Upload build artifact
3. Automatically trigger publish-snapshot.yml (with ci-run-id)
4. Automatically trigger publish-docker.yml (with ci-run-id)
5. Automatically trigger homebrew-update.yml (with ci-run-id)

**Without** `-f publish-snapshots=true`, only the build and test run (no publishing).

### How It Works

**Trigger Mechanism**:
- On master push or manual trigger with `publish-snapshots=true`, commit.yml completes its build
- At the end of commit.yml, a `trigger-publishing` job runs that:
  - Directly triggers each publishing workflow via `gh workflow run`
  - Passes `ci-run-id` field so workflows can download artifacts from the CI run
- Each publishing workflow receives the `ci-run-id` and downloads artifacts directly

**Automatic vs Manual Triggering**:

| Trigger Type | Branch | publish-snapshots | Publishing Runs? |
|--------------|--------|-----------------|------------------|
| Push (automatic) | master | N/A | yes |
| Pull request | any | N/A | no |
| Manual dispatch | master | false | no (flag not set) |
| Manual dispatch | master | true | yes (flag enabled) |
| Manual dispatch | feature-branch | false | no (flag not set) |
| Manual dispatch | feature-branch | true | yes (flag enabled) |

### Step-by-Step Testing Guide

**1. Make changes to your branch**:
```bash
git checkout -b feature/update-publishing
vim .github/workflows/publish-snapshot.yml
git commit -am "Update snapshot publishing"
git push origin feature/update-publishing
```

**2. Trigger Verify Commit (builds + triggers publishing)**:
```bash
gh workflow run commit.yml --ref feature/update-publishing -f publish-snapshots=true
```

**3. Monitor workflow runs**:
```bash
# List recent runs
gh run list --branch feature/update-publishing --limit 10

# Watch specific run
gh run watch
```

**4. Check triggered publishing workflows**:
- Go to Actions tab in GitHub
- Look for these workflows that started after Verify Commit completed:
  - "Publish Snapshots"
  - "Publish Docker Images"
  - "Update Homebrew"

### What Gets Published

When you manually trigger Verify Commit from a non-master branch:

**Maven Snapshots**: Published to GitHub Packages and Maven Central Snapshots
- Requires version contains `-SNAPSHOT`
- Replaces master's `<version>-SNAPSHOT` for everyone who resolves it, until master's next push

**GitHub Release**: Updates `xdk-snapshots` prerelease
- Overwrites master's snapshot, until master's next push

**Editor plugins**: not from Verify Commit, and `nightly.yml` publishes only on master. A branch's builds publish only
by hand: `publish-snapshot.yml` with `ci-run-id` naming a nightly run on the branch (see [Common tasks](#common-tasks))
- The IntelliJ plugin goes to the JetBrains Marketplace's alpha channel and the `intellij-plugin-snapshots` release
- The VSIX goes to the `vscode-extension-snapshots` release; the VS Code Marketplace pre-release is master's alone

**Docker Images**: Published to GHCR
- Tagged with branch name (e.g., `ghcr.io/xtclang/xvm:feature-update-publishing`)
- Tagged with commit SHA
- Safe for testing (branch-specific tags)

**Homebrew Formula**: Updates `homebrew-xvm` tap
- **Creates a real commit in the tap repository**
- **Affects users running `brew upgrade`**

### Optional: Build Without Publishing

```bash
# Just build and test (no publishing)
gh workflow run commit.yml --ref your-branch

# With publishing enabled
gh workflow run commit.yml --ref your-branch -f publish-snapshots=true

# Skip manual tests (faster CI, no publishing)
gh workflow run commit.yml \
  --ref your-branch \
  -f skip-tests=true

# Run only Ubuntu with publishing
gh workflow run commit.yml \
  --ref your-branch \
  -f platforms=ubuntu-latest \
  -f publish-snapshots=true
```

### Full Example Workflow

```bash
# 1. Create and checkout feature branch
git checkout -b feature/docker-improvements
git push origin feature/docker-improvements

# 2. Make changes
vim .github/workflows/publish-docker.yml
git commit -am "Optimize Docker builds"
git push

# 3. Test the complete pipeline with ONE command (includes publishing)
gh workflow run commit.yml --ref feature/docker-improvements -f publish-snapshots=true

# 4. Monitor progress (watch until complete)
gh run watch

# 5. Verify all three publishing workflows succeeded
gh run list --branch feature/docker-improvements --limit 10

# 6. If issues found, fix and re-test
vim .github/workflows/publish-docker.yml
git commit -am "Fix Docker build issue"
git push
gh workflow run commit.yml --ref feature/docker-improvements -f publish-snapshots=true

# 7. Once working, merge to master
gh pr create --title "Optimize Docker builds"
```

### Monitoring Progress in GitHub UI

1. Go to: `https://github.com/xtclang/xvm/actions`
2. Click on the running "Verify Commit" workflow
3. Wait for it to complete (shows green checkmark)
4. Look for triggered workflows below:
   - **Publish Snapshots** - Check it completed successfully
   - **Publish Docker Images** - Verify both amd64 and arm64 built
   - **Update Homebrew** - Confirm formula was updated

### Multiple Test Runs

You can run multiple times on the same commit:
- Each run is isolated (separate artifact namespace via `run-id`)
- No conflicts between runs
- Each publishing workflow downloads from its triggering CI run
- Artifacts retained for 10 days

### Important Notes

**Snapshot Version Required**:
- `publish-snapshot.yml` validates version contains `-SNAPSHOT`
- If your `version.properties` has a non-SNAPSHOT version, snapshot publishing will fail
- Docker and Homebrew will still run successfully

**Real Publishing**:
- This triggers REAL publishing (not a dry-run)
- Maven snapshots → Real GitHub Packages and Maven Central Snapshots
- Docker images → Real GHCR registry
- Homebrew formula → Real tap repository commit
- GitHub Release → Real `xdk-snapshots` release update

**When NOT to Use This**:
- If you only want to test the **build** (not publishing), open a pull request, or dispatch `commit.yml` without a
  publish input
- If you want to test the editor plugins (not publish them), dispatch `nightly.yml --ref <branch>`
- If you want to test **release publishing** (non-SNAPSHOT), dry run `release.yml` (see
  [github-release-process.md](github-release-process.md))

### Troubleshooting

**Problem**: Publishing workflows don't trigger
**Solution**: Check Verify Commit completed successfully. Publishing only triggers on success.

**Problem**: "Artifact not found" error in publishing workflows
**Solution**: Verify Commit must complete fully and upload artifact. Check the Verify Commit run succeeded.

**Problem**: Snapshot publishing fails with "not a SNAPSHOT version"
**Solution**: Your `version.properties` must contain `-SNAPSHOT`. Update it or skip snapshot testing.

---

## Manual Testing

### Running Manual Tests via CI Workflow

**Method 1: Via GitHub UI**
1. Go to Actions → Verify Commit workflow
2. Click "Run workflow"
3. Select branch
4. Configure inputs:
   - `platforms`: Choose platform(s)
   - `skip-tests`: Leave off to run the manual tests
   - `parallel-test-mode`: Run them in parallel (off: one after another)
5. Click "Run workflow"

**Method 2: Via GitHub CLI**
```bash
gh workflow run commit.yml \
  --ref your-branch \
  -f platforms=ubuntu-latest \
  -f skip-tests=false \
  -f parallel-test-mode=false
```

**Manual Test Tasks**:
- `manualTests:runXtc` - Run the modules that `xtcRun` names
- `manualTests:runOne -PtestName=TestMisc` - Run single test
- `manualTests:runTwoTestsInSequence` - Run two tests
- `manualTests:runAllTestTasks` - Run all tests sequentially
- `manualTests:runParallel` - Run all tests in parallel

**Local Execution**:
```bash
# Run all tests sequentially
./gradlew manualTests:runAllTestTasks

# Run tests in parallel
./gradlew manualTests:runParallel

# Run single test
./gradlew manualTests:runOne -PtestName=TestMisc

# Run the modules that xtcRun names
./gradlew manualTests:runXtc
```

`manualTests` is always part of the build and attached to its lifecycle. `./gradlew build` compiles its modules but
does not run the manual tests; run those explicitly with the tasks above (`runXtc`, `runOne -PtestName=...`, etc.).
The only test `check` runs there is the `xunit_demo` xunit module, via `testXtc`.

---

## Version Gating

### Snapshot Workflow Validation

**publish-snapshot.yml** validates that version contains `-SNAPSHOT`:

```yaml
- name: Validate snapshot version
  run: |
      VERSION="${{ steps.versions.outputs.xdk-version }}"
      if [[ "$VERSION" != *-SNAPSHOT ]]; then
          echo "❌ ERROR: Cannot publish snapshots for non-SNAPSHOT version"
          exit 1
      fi
```

**Result**: Only SNAPSHOT versions can be published as snapshots

### Release Workflow Validation

**release.yml** takes `version.properties`' version without `-SNAPSHOT`, or its `version` input, and accepts only
`major.minor.patch`. The same step checks `next-version`, the version master moves to (by default the next patch):
`major.minor.patch`, with or without `-SNAPSHOT`, and after the released version:

```yaml
- name: Decide the version and the commit
  run: |
      VERSION="${INPUT_VERSION:-$DEFAULT_VERSION}"
      if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
          echo "::error::The version must be major.minor.patch; was '$VERSION'"
          exit 1
      fi
```

A release (not a dry run) also runs only on master, and stops when the tag and its GitHub release both exist. Every
run, a dry run too, refuses a version that doesn't come after the newest tag `v<version>`, so no version is used twice
or out of order: not the stale tags v0.4.3 and v0.4.4, which have no GitHub release.

**Result**: Only non-SNAPSHOT semantic versions can be released

### Version Override

**Snapshot** (automatic from version.properties):
- No override input (always uses version.properties)
- Must contain `-SNAPSHOT`

**Release** (manual input):
```yaml
workflow_dispatch:
    inputs:
        version:
            description: 'Version to release; empty takes version.properties without -SNAPSHOT'
```

**Use case**: Release a version other than `version.properties`' own, such as a dry run of a later one

---

## Troubleshooting

### Build Artifact Not Found

**Symptom**: Workflow fails with "Artifact not found: xdk-dist-{commit}"

**Causes**:
1. CI workflow hasn't completed yet
2. CI workflow failed
3. `ci-run-id` names a run that didn't upload it: a pull request run uploads no `snapshot-maven-repo`, and a plugin's
   artifact exists only in a run that built it to publish
4. Artifact expired (10-day retention, 14 for the VSIXs)

**Solution**:
- Check CI workflow status for that commit
- Pass the run that built the commit: `gh run list --workflow commit.yml --commit <commit>`
- Check artifact existence: `gh api repos/xtclang/xvm/actions/runs/{run-id}/artifacts --jq '.artifacts[].name'`

### Wrong Commit Downloaded

**Symptom**: Docker/Homebrew workflow downloads wrong commit

**Cause**: A dispatched run starts on its branch's head, which can be a later commit than the CI run built

**Prevention**:
- The publishing workflows take the commit from the CI run (`ci-run-id`), not from their own checkout, and fail when
  the `commit` input names another commit
- Artifact names carry the full 40-character commit

**Verification**:
```bash
# The commit a CI run built
gh run view {run-id} --json headSha --jq .headSha
```

### Maven Package Cleanup Errors

**Symptom**: `actions/delete-package-versions` fails

**Causes**:
1. Insufficient permissions
2. Package doesn't exist yet
3. Fewer than min-versions-to-keep exist

**Solution**:
- Verify `packages: write` permission
- Ensure packages exist before cleanup
- Check package names are correct

### Homebrew Formula Invalid

**Symptom**: `brew install xtclang/xvm/xdk-latest` (or `xtclang/xvm/xdk`) fails

**Causes**:
1. Invalid SHA256
2. Release URL not accessible
3. Syntax error in template

**Debugging**:
```bash
# Check formula syntax
brew audit --strict --online xtclang/xvm/xdk-latest

# Verify download URL
curl -I https://github.com/xtclang/xvm/releases/download/xdk-snapshots/xdk-0.5.1-SNAPSHOT.zip

# Check SHA256
curl -sL {URL} | sha256sum
```

### GitHub Release Not Created

**Symptom**: `publish-github-release` action fails

**Causes**:
1. Release tag already exists
2. Insufficient permissions
3. Invalid artifact path

**Solution**:
- Check `contents: write` permission
- Verify artifact path is correct
- Releases don't use this action: `release.yml` creates them; see
  [github-release-process.md](github-release-process.md#when-a-release-fails)

### Docker Build Cache Issues

**Symptom**: Docker builds are slow or fail

**Causes**:
1. Cache miss
2. Platform-specific cache not found
3. Cache corruption

**Solution**:
```yaml
# Force cache rebuild
- name: Build Docker image
  with:
      cache-from: type=gha,scope=${{ matrix.arch }}
      cache-to: type=gha,mode=max,scope=${{ matrix.arch }}
      no-cache: true  # Add this to force rebuild
```

### Gradle Configuration Cache Issues

**Symptom**: Build fails with configuration cache errors

**Causes**:
1. Task captures script object references
2. Non-serializable objects in configuration

**Solution**:
- Use injected services instead of project-level methods
- Follow configuration cache best practices
- Disable temporarily: `GRADLE_OPTIONS="--no-configuration-cache"`

---

## Common Patterns

### Downloading Build Artifacts

```yaml
- name: Determine commit and run ID
  id: commit
  shell: bash
  env:
      GH_TOKEN: ${{ secrets.GITHUB_TOKEN }}
      RUN_ID: ${{ inputs.ci-run-id }}
      INPUT_COMMIT: ${{ inputs.commit }}
  run: |
      GH_COMMIT=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$RUN_ID" --jq .head_sha)
      if [[ "$GH_COMMIT" != "$INPUT_COMMIT"* ]]; then
          echo "::error::The run is named for $INPUT_COMMIT, but CI run $RUN_ID built $GH_COMMIT"
          exit 1
      fi
      echo "commit=$GH_COMMIT" >> "$GITHUB_OUTPUT"
      echo "run-id=$RUN_ID" >> "$GITHUB_OUTPUT"

- name: Download XDK build artifact
  uses: ./.github/actions/download-ci-artifact
  with:
      run-id: ${{ steps.commit.outputs.run-id }}
      commit: ${{ steps.commit.outputs.commit }}
      github-token: ${{ secrets.GITHUB_TOKEN }}
      repository: ${{ github.repository }}
      output-path: ./artifacts
```

### Conditional Execution

```yaml
jobs:
    my-job:
        runs-on: ubuntu-latest
        # A publish input that is off skips the job; the workflow starts only after CI succeeded
        if: ${{ github.event.inputs.publish-intellij-plugin == 'true' }}
```

### Version-Based Gating

```yaml
- name: Validate version
  run: |
      VERSION="${{ steps.versions.outputs.xdk-version }}"
      if [[ "$VERSION" != *-SNAPSHOT ]]; then
          echo "❌ Wrong version type"
          exit 1
      fi
```
