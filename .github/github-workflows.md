# GitHub Workflows Documentation

This document describes the XVM project's CI/CD pipeline, workflow architecture, and how to use each workflow.

## Table of Contents

1. [Pipeline Overview](#pipeline-overview)
2. [Architecture: Build Artifacts vs Releases](#architecture-build-artifacts-vs-releases)
3. [Master Push Flow](#master-push-flow)
4. [Lang Checks & Plugin Gating](#lang-checks--plugin-gating)
5. [Workflows Reference](#workflows-reference)
6. [Actions Reference](#actions-reference)
7. [Testing Publishing on Non-Master Branches](#testing-publishing-on-non-master-branches)
8. [Manual Testing](#manual-testing)
9. [Version Gating](#version-gating)
10. [Troubleshooting](#troubleshooting)

---

## Pipeline Overview

The XVM CI/CD pipeline follows a clear separation between internal build artifacts and external releases:

```
┌─────────────────────────────────────────────────────────────────┐
│                     PUSH TO MASTER                               │
│                  (version.properties = X.Y.Z-SNAPSHOT)           │
└───────────────────────────┬─────────────────────────────────────┘
                            │
                            ▼
┌─────────────────────────────────────────────────────────────────┐
│  commit.yml (Verify Commit)                                     │
│  ├─ Build XDK                                                   │
│  ├─ Run tests (including manual tests)                          │
│  ├─ Upload artifact: xdk-dist-{COMMIT}                          │
│  │   • Temporary (10 days)                                      │
│  │   • Contains: xdk-{VERSION}.zip                              │
│  └─ Trigger publishing (if master or publish-snapshots=true)    │
│     └─ gh workflow run with --field ci-run-id={RUN_ID}          │
└───────────────────────────┬─────────────────────────────────────┘
                            │
                            │ Direct trigger (not workflow_run)
                            │ Passes ci-run-id for artifact download
                            │
        ┌───────────────────┼───────────────────┐
        │                   │                   │
        ▼                   ▼                   ▼
┌──────────────┐   ┌──────────────┐   ┌──────────────────────────────────────┐
│publish-docker│   │homebrew      │   │publish-snapshot.yml                  │
│.yml          │   │-update.yml   │   │(XDK snapshots + optional IntelliJ    │
├──────────────┤   ├──────────────┤   │ plugin ZIP snapshot)                 │
│Receive       │   │Receive       │   │Receive           │
│ci-run-id     │   │ci-run-id     │   │ci-run-id         │
│              │   │              │   │                  │
│Download      │   │Download      │   │Download          │
│artifact by   │   │artifact by   │   │artifact by       │
│run-id+commit │   │run-id+commit │   │run-id+commit     │
│              │   │              │   │                  │
│Build Docker  │   │Update brew   │   │Publish Maven     │
│images        │   │formula       │   │snapshots         │
│              │   │              │   │                  │
│Push to GHCR  │   │Push to tap   │   │Publish GitHub    │
│              │   │              │   │Release and optional plugin ZIP       │
└──────────────┘   └──────────────┘   └──────────────────────────────────────┘
     multi-arch         xdk-latest         xdk-snapshots
     amd64/arm64        .rb formula        .zip release + optional intellij-plugin-snapshots / vscode-extension-snapshots
```

### Flow Summary

1. **CI Build** (`commit.yml`) runs on every push to any branch
   - Builds, tests, uploads temporary build artifact
   - Artifact named: `xdk-dist-{40-char-commit-hash}`
   - On master (or manual with `publish-snapshots=true`): Directly triggers publishing workflows

2. **Direct Publishing Triggers** (master only, or manual with flag):
   - `commit.yml` directly triggers workflows via `gh workflow run --field ci-run-id=...`
   - `publish-docker.yml` - Builds multi-platform Docker images
   - `homebrew-update.yml` - Updates Homebrew tap formula
   - `publish-snapshot.yml` - Publishes Maven + GitHub snapshot release, and can optionally publish installable IntelliJ plugin ZIP and VS Code extension VSIX snapshots
   - Each workflow receives `ci-run-id` to download artifacts from CI run

3. **Manual Release** (two-phase process):
   - `prepare-release.yml` - Creates release branch, stages artifacts, creates PR
   - `promote-release.yml` - Promotes staged artifacts to production (manual workflow_dispatch)
   - See [github-release-process.md](github-release-process.md) for complete documentation

---

## Architecture: Build Artifacts vs Releases

### Build Artifacts (Internal Communication)

**Purpose**: Pass exact builds between workflows

**Storage**: GitHub Actions artifacts (10-day retention)

**Naming**: `xdk-dist-{COMMIT}`
- Artifact identifier includes full 40-character commit hash
- File inside artifact: `xdk-{VERSION}.zip` (from distZip task)

**Download**: Using `actions/download-artifact@v8` with `run-id`

**Example**:
```yaml
- name: Download XDK build artifact
  uses: actions/download-artifact@v8
  with:
      name: xdk-dist-abc123def456...  # Full commit hash
      path: ./artifacts
      repository: ${{ github.repository }}
      run-id: ${{ github.event.workflow_run.id }}
```

### GitHub Releases (External Publication)

**Purpose**: Permanent, public distribution

**Storage**: GitHub Releases (permanent)

**Naming**: `xdk-{VERSION}.zip` (version-based, no commit hash)

**Types**:
- **Snapshot**: Overwrites single file in `xdk-snapshots` prerelease
- **Release**: Creates new tagged release `v{VERSION}` as DRAFT

**Download**: Public HTTPS URL

**Example URLs**:
- Snapshot: `https://github.com/xtclang/xvm/releases/download/xdk-snapshots/xdk-0.4.4-SNAPSHOT.zip`
- Release: `https://github.com/xtclang/xvm/releases/download/v0.4.4/xdk-0.4.4.zip`

---

## Master Push Flow

### Automatic Execution (SNAPSHOT version)

When you push to master with `version.properties` containing a `-SNAPSHOT` version:

```bash
# Example: version.properties
xdk.version=0.4.4-SNAPSHOT
```

**Sequence**:

1. **commit.yml** starts immediately
   ```
   ├─ Checkout code
   ├─ Setup Java & Gradle
   ├─ Build XDK (clean, check, distZip)
   ├─ Run manual tests (if enabled)
   └─ Upload artifact: xdk-dist-{commit}
   ```

2. **After CI completes successfully**, these run in parallel:

   **publish-docker.yml**:
   ```
   ├─ Download artifact from CI run
   ├─ Build amd64 image → push to GHCR
   ├─ Build arm64 image → push to GHCR
   ├─ Create multi-platform manifests
   ├─ Test images
   └─ Clean up old images (keep 10)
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
   ├─ Validate version contains -SNAPSHOT ✓
   ├─ Download artifact from CI run
   ├─ Publish Maven snapshots to GitHub Packages + Maven Central Snapshots
   ├─ Clean up old Maven packages (keep 50)
   ├─ Publish GitHub snapshot release (overwrites)
   └─ Summary
   ```

### Manual Execution (any branch)

All workflows support `workflow_dispatch` for manual testing from any branch.

---

## Lang Checks & Plugin Gating

The lang composite build (`lang/`) is gated separately from the rest of the XDK build, because resolving it (the IntelliJ plugin in particular) makes Gradle noticeably slower. `commit.yml` runs three kinds of lang checks, each only when a change needs it:

| Check | Runs | Gradle |
|-------|------|--------|
| **Lang core** | tree-sitter grammar, XDK corpus parse, native libraries; LSP adapter and DSL tests | `Validate lang` step |
| **IntelliJ plugin** | the main build with the lang composite attached (all lang `check` tasks), Plugin Verifier | `Build the XDK` step |
| **VS Code extension** | headless tests, VSIX | `Validate lang` step |

### What each check reads

`.github/scripts/ci-changes.py`, run once by the `changes` job, holds the one definition of what the checks read, inside `lang/` and outside it, and derives from it both which checks a change needs and a fingerprint of each check's inputs. A file belongs to the first group that matches it:

| Group | Files | Needs |
|-------|-------|-------|
| `vscode` | `doc/logo/x.jpg` (the VS Code extension's icons are generated from it) | VS Code extension |
| `docs` | any `*.md`, the VSIX's `README.md` and `LICENSE.md` included, and the rest of the `doc/` tree | nothing |
| `intellij` | `lang/intellij-plugin/**`, `XtcProjectCreator.java` (synced into the plugin) | IntelliJ plugin |
| `vscode` | `lang/vscode-extension/**` | VS Code extension |
| `build` | the rest of `lang/**`, `build-logic/settings-plugins/**`, `build-logic/common-plugins/**`, the Gradle wrapper, root `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `version.properties`, `gradle/gradle-daemon-jvm.properties` | all three |
| `corpus` | `lib_*/**/*.x`, `manualTests/src/main/x/**/*.x` (parsed by the core checks) | lang core |

Version catalog entries belong to the group whose sources use them, found from the `libs.…` accessors and resolved through `version.ref`: `lang-intellij-ide` is an `intellij` entry, `lang-node` a `vscode` entry, and `junit`, used by the lang build and the build-logic it includes, a `build` entry. A catalog entry nothing in lang uses (such as `gson`) needs no lang check.

So a VS Code-only change (such as the weekly Dependabot npm bumps) does not build and verify the IntelliJ plugin with the two IntelliJ distributions (~3 GB) that downloads, an IntelliJ-only change does not run the VS Code tests, and an XDK change runs only the core checks, and only when it touches `.x` sources.

### Documentation-only pull requests

A pull request whose changes are all in the `docs` group needs no build or tests: the `changes` job reports `docs-only=true`, `build-and-test` (and the plugin integration test after it) is skipped, and the required `All builds complete` check reports success. Nothing in CI reads documentation; the markdown files that ship inside the XDK distribution are still built and published by the master push that merges the change. Master pushes and manual dispatches always build.

### Skipping checks a pull request already passed

A pull request re-ran its lang checks on every push while its diff touched lang, even when the push (a rebase, a commit elsewhere) left a check's inputs unchanged. Each check that passes on a pull request saves an empty Actions cache entry, `lang-<check>-passed-<fingerprint>`, and later runs of the pull request with the same fingerprint skip that check. Pull request caches are scoped to the pull request, so markers never cross pull requests. Master pushes and manual dispatches never skip.

### Plugin publishing

Each plugin publishes from its own inputs (a `build` change counts for both):

| # | Event | Plugin inputs changed | Workflow inputs | Plugin checks | Plugin published (GitHub release) |
|---|-------|-----------------------|-----------------|---------------|-----------------------------------|
| 1 | `push` to `master` | ✓ | — | ✅ yes | ✅ yes (auto on merge) |
| 2 | `push` to `master` | ✗ | — | ⏭️ no | ⏭️ no |
| 3 | `pull_request` | ✓ | n/a | ✅ yes (unless already passed) | ⏭️ no |
| 4 | `workflow_dispatch` | ✓ | `publish-<plugin>=true` | ✅ yes | ✅ yes |
| 5 | `workflow_dispatch` | ✗ | `publish-<plugin>=true` | ✅ yes | ⏭️ no (reason logged) |
| 6 | `workflow_dispatch` | ✓ or ✗ | `force-publish-<plugin>=true` | ✅ yes | ✅ yes (override) |
| 7 | `workflow_dispatch` | ✓ or ✗ | `include-lang=true` | ✅ yes | ⏭️ no |

`<plugin>` is `intellij-plugin` or `vscode-extension`. A plugin's publish inputs also run the lang core checks, so nothing publishes without its checks.

### Why two `workflow_dispatch` inputs per plugin (`publish-…` vs. `force-publish-…`)?

These two booleans look similar but mean different things; they are not redundant.

| Input | Effect | Respects the changed-inputs gate? | When to use |
|-------|--------|-----------------------------------|-------------|
| `publish-intellij-plugin=true`, `publish-vscode-extension=true` | "Publish the plugin **if** there's something new to publish." Treats this manual run the same way a master push does: publishes only when the plugin's inputs changed. | ✅ Yes — no-op when they are untouched. | Testing the publication pipeline from a branch with plugin changes. |
| `force-publish-intellij-plugin=true`, `force-publish-vscode-extension=true` | "Publish the plugin no matter what." Skips the changed-inputs check entirely. | ❌ No — always publishes. | Emergency re-publish without a code change (corrupted artifact, broken release, manual version bump, etc.). An escape hatch, not the default knob. |

In short: `publish-…` mirrors the natural master-push policy and is **safe to leave on** — it self-suppresses when there's nothing to publish. `force-publish-…` is the **override** that ignores all gating and should be used sparingly.

The lang checks run only on `ubuntu-latest`. The `Validate lang` step passes `-PincludeBuildLang=true -PincludeBuildAttachLang=true` directly to its `./gradlew` invocation rather than relying on the job-level env, so the lang composite build is included only for that command.

### What's published where

| Artifact | Trigger | Destination |
|----------|---------|-------------|
| XDK Maven snapshots | always on `push` to `master` | Maven Central Snapshots, GitHub Packages |
| XDK GitHub release (snapshot) | always on `push` to `master` | GitHub Releases |
| **IntelliJ plugin snapshot ZIP** | per the table above (`effective-publish-intellij=true`) | GitHub Releases (`intellij-plugin-snapshots` prerelease) |
| **VS Code extension snapshot VSIX** | per the table above (`effective-publish-vscode=true`) | GitHub Releases (`vscode-extension-snapshots` prerelease) |
| **IntelliJ plugin, JetBrains Marketplace** | with the IntelliJ plugin snapshot ZIP | JetBrains Marketplace, in the channel `xdk.intellij.release.channel` in `version.properties` names (currently `alpha`), as a timestamped version (`0.4.4-SNAPSHOT.<yyyyMMddHHmmss>`) |
| **VS Code extension, VS Code Marketplace** | with the VS Code extension snapshot VSIX, from `master` only, once the repository variable `VSCODE_MARKETPLACE_PUBLISH` is `true`; `commit.yml` packages and uploads the Marketplace VSIX only then | VS Code Marketplace (`xtclang.xtc-language`), as a pre-release whose patch is `commit.yml`'s run number (`0.4.<run number>`) |

Note on Marketplace: the snapshot pipeline (`publish-snapshot.yml`) is the only workflow that uploads to JetBrains Marketplace; `promote-release.yml` does not publish the IntelliJ plugin. Each snapshot gets its own timestamped version because Marketplace versions are immutable.
The VS Code Marketplace accepts only `major.minor.patch` versions, so its pre-release keeps the
extension's major and minor version and takes the run number as its patch; the repository version and
every other artifact, including the snapshot VSIX, keep their versions.

---

## Workflows Reference

### commit.yml (Verify Commit)

**Trigger**: Every push, every pull request, manual

**Purpose**: Build, test, create build artifact

**Platforms**: Ubuntu (default), Windows (optional via input)

**Key Steps**:
1. Setup XVM project (checkout, versions, Java, Gradle)
2. Build XDK (`clean`, `check`, `distZip`)
3. Run manual tests inline (configurable)
4. Upload artifact: `xdk-dist-{commit}` (Ubuntu only)
5. Generate summary

**Manual Trigger Inputs**:
- `publish-snapshots`: Trigger snapshot, Docker, and Homebrew publishing after build (default: false)
  - Set `true` to test the existing snapshot publication pipeline on non-master branches
- `publish-intellij-plugin`, `publish-vscode-extension`: Publish that plugin's snapshot if its inputs changed (default: false)
- `force-publish-intellij-plugin`, `force-publish-vscode-extension`: Publish that plugin's snapshot regardless (default: false)
  - See [Lang Checks & Plugin Gating](#lang-checks--plugin-gating)
- `include-lang`: Run every lang check (default: false)
- `platforms`: Run on specific platform(s) or all
  - Options: `ubuntu-latest`, `windows-latest`, `all`
  - Default: `ubuntu-latest`
- `extra-gradle-options`: Extra Gradle CLI options
- `skip-tests`: Skip manual tests (default: true)
- `parallel-test-mode`: Run manual tests in parallel (default: true)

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

**Artifact Output**:
- Name: `xdk-dist-{40-char-commit}`
- Contains: `xdk-{VERSION}.zip`
- Retention: 10 days
- Size: ~50-100 MB

---

### publish-snapshot.yml (Publish Snapshots)

**Trigger**:
- Automatic: After commit.yml completes on master
- Manual: Any branch via workflow_dispatch

**Purpose**: Publish snapshot artifacts to Maven and GitHub Releases

**Version Requirement**: **MUST** contain `-SNAPSHOT` (validated)

**Key Steps**:
1. Setup XVM project
2. **Validate version contains -SNAPSHOT** (fails if not)
3. Determine commit and run-id
4. Download build artifact from CI run
5. Publish Maven snapshots to GitHub Packages + Maven Central Snapshots
6. Clean up old Maven packages:
   - `org.xtclang.xdk` (keep 50)
   - `org.xtclang.xtc-plugin` (keep 50)
   - `org.xtclang.xtc-plugin.org.xtclang.xtc-plugin.gradle.plugin` (keep 50)
7. Publish to GitHub snapshot release (overwrites)
8. Generate summary

**GitHub Release Behavior**:
- Release tag: `xdk-snapshots` (prerelease)
- Asset name: `xdk-{VERSION}.zip` (e.g., `xdk-0.4.4-SNAPSHOT.zip`)
- Overwrites previous snapshot (always latest)
- Includes commit SHA in release notes

**VS Code extension snapshot** (`publish-vscode-extension=true`, passed by `commit.yml` on the IntelliJ plugin lane):
- Downloads the CI-built `vscode-extension-{commit}` artifact; it does not rebuild the extension
- Release tag: `vscode-extension-snapshots` (prerelease)
- Assets: `xtc-language-{VERSION}.vsix` and its `.sha256`
- Like `intellij-plugin-snapshots` (and `xdk-snapshots`), the release is recreated on each publish so its tag follows the build commit; download URLs are keyed by tag and stay stable

**VS Code Marketplace pre-release** (job `publish-vscode-marketplace`, with the snapshot above):
- Publishes the CI-built `vscode-marketplace-{commit}` artifact, packaged by `:lang:vscode-extension:packageMarketplaceExtension -Pvscode.marketplace.build=<run number>` as a pre-release (`vsce package --pre-release`)
- `commit.yml`'s `Validate lang` step packages that VSIX, and uploads the `vscode-marketplace-{commit}` artifact, only when the repository variable `VSCODE_MARKETPLACE_PUBLISH` is `true`; with it unset, `commit.yml` runs the same steps as before and builds no Marketplace VSIX
- Runs only for `master` and only when the repository variable `VSCODE_MARKETPLACE_PUBLISH` is `true`
- Authenticates with trusted publishing (`vsce publish --oidc`), so there is no token secret. Before enabling it, the `xtclang` publisher needs a trusted publishing policy on the Marketplace for this repository and `.github/workflows/publish-snapshot.yml`. Azure DevOps global personal access tokens, which the Marketplace's manual steps use, stop working on December 1, 2026.
- `--skip-duplicate` makes a rerun of the same CI run, whose version is already published, a success

**Manual Trigger**:
```bash
gh workflow run publish-snapshot.yml --ref master
```

**Note**: Manual triggers from branches cannot download CI artifacts (only builds from master get artifacts). The workflow will publish Maven snapshots but skip GitHub release.

---

### publish-docker.yml (Publish Docker Images)

**Trigger**:
- Automatic: After commit.yml completes on master
- Manual: Any branch via workflow_dispatch

**Purpose**: Build and publish multi-platform Docker images

**Platforms**: linux/amd64, linux/arm64

**Key Steps**:
1. **Compute tags** (separate job):
   - Master: `latest`, `{VERSION}`, `{COMMIT}`
   - Branch: `{BRANCH}`, `{COMMIT}`
2. **Build per architecture** (matrix job):
   - Download build artifact from CI run
   - Copy to Docker context
   - Build image for platform
   - Push to GHCR with architecture-specific tags
3. **Create manifests** (combines architectures):
   - For each base tag, create multi-platform manifest
   - Links `{tag}-amd64` and `{tag}-arm64`
4. **Test images**:
   - Run `xec --version`, `xcc --version`, `xtc --version`
5. **Clean up** (optional):
   - Delete old Docker package versions (keep 10)

**Manual Trigger Inputs**:
- `skip-tests`: Skip Docker image tests (default: false)
- `cleanup`: Run cleanup after build (default: true)

**Example Manual Trigger**:
```bash
gh workflow run publish-docker.yml \
  --ref master \
  -f skip-tests=false \
  -f cleanup=true
```

**Published Images**:
- Registry: `ghcr.io/xtclang/xvm`
- Tags (master):
  - `ghcr.io/xtclang/xvm:latest`
  - `ghcr.io/xtclang/xvm:0.4.4-SNAPSHOT`
  - `ghcr.io/xtclang/xvm:abc123def...`
- Tags (branch):
  - `ghcr.io/xtclang/xvm:branch-name`
  - `ghcr.io/xtclang/xvm:abc123def...`

**Usage**:
```bash
docker pull ghcr.io/xtclang/xvm:latest
docker run --rm ghcr.io/xtclang/xvm:latest xec --version
```

---

### homebrew-update.yml (Update Homebrew)

**Trigger**:
- Automatic: After commit.yml completes on master
- Manual: Any branch via workflow_dispatch

**Purpose**: Update Homebrew tap with latest snapshot

**Formula**: `xdk-latest.rb` (class `XdkLatest`)

**Key Steps**:
1. Setup XVM project (metadata only, no build)
2. Determine XDK version (from version.properties or input)
3. Determine commit and run-id
4. Download build artifact from CI run
5. Calculate SHA256 from artifact
6. Build release URL pointing to GitHub snapshot release
7. Generate dynamic version with timestamp:
   - Format: `{VERSION}.{YYYYMMDDHHMMSS}`
   - Example: `0.4.4-SNAPSHOT.20250413120530`
   - Ensures `brew upgrade` works correctly
8. Clone homebrew-xvm tap repository
9. Copy template `.github/scripts/xdk-latest.rb.template`
10. Replace placeholders with `sed`:
    - `{{RELEASE_URL}}` → GitHub Release URL
    - `{{DYNAMIC_VERSION}}` → Timestamped version
    - `{{SHA256}}` → Calculated hash
    - `{{JAVA_VERSION}}` → Java version from version.properties
11. Commit and push to homebrew-xvm repo
12. Generate summary

**Manual Trigger Inputs**:
- `xdk-version`: Override version (default: use version.properties)

**Example Manual Trigger**:
```bash
gh workflow run homebrew-update.yml --ref master
```

**Homebrew Tap Repository**: `github.com/xtclang/homebrew-xvm`

**User Installation**:
```bash
brew tap xtclang/xvm
brew install xdk-latest

# Upgrade to latest snapshot (choose one):
brew update && brew upgrade xdk-latest  # Standard: refresh tap first
brew reinstall xdk-latest               # Alternative: always gets latest
```

**Important**: Homebrew caches tap metadata locally. You must run `brew update` to refresh the tap before `brew upgrade` will detect new snapshot versions. Alternatively, use `brew reinstall xdk-latest` to always get the latest snapshot.

**Dependencies**: `openjdk@{version}` (from version.properties)

---

### Release Workflows (prepare-release.yml & promote-release.yml)

**Purpose**: Two-phase automated release process for XDK releases

**Architecture**:
- **Phase 1: Prepare** (`prepare-release.yml`) - Build and stage artifacts
- **Phase 2: Promote** (`promote-release.yml`) - Promote staged artifacts to production

**Understanding Artifact Publishing**:

| Artifact Type | Prepare Phase | Promote Phase |
|---------------|---------------|---------------|
| **GitHub Packages** (Maven) | ✅ Published immediately | No action (already live) |
| **Maven Central** | ⏸️ Staged in `orgxtclang-XXXX` | ✅ Close & release to production |
| **GitHub Release** (zip) | 📝 Uploaded as DRAFT | ✅ Publish draft → public |
| **Gradle Plugin Portal** | 🔍 Credentials validated | ✅ Published immediately |

**⚠️ Note**: GitHub Packages artifacts are **immediately public** when prepare-release runs, before PR approval. Most users consume from Maven Central, which remains staged until promotion.

**For complete release workflow documentation, see:**
**[📖 github-release-process.md](github-release-process.md)**

**Quick Summary**:

1. **Prepare Release** (Manual trigger):
   ```bash
   gh workflow run prepare-release.yml --field release-version=0.4.4
   ```
   - Creates `release/X.Y.Z` branch
   - Tags `vX.Y.Z`
   - Runs `./gradlew publish` (publishes to GitHub Packages + stages to Maven Central)
   - Uploads XDK zip as GitHub draft release
   - Validates Gradle Plugin Portal credentials
   - Creates PR to master with next snapshot version

2. **Review Staged Artifacts** (Manual):
   - Verify Maven Central staging repository at oss.sonatype.org
   - Review GitHub draft release
   - Test staged artifacts
   - Complete PR checklist

3. **Promote Release** (Automatic on PR merge):
   - Maven Central: Close & release staging → production (via Nexus API)
   - GitHub Release: Publish draft → public (via gh CLI)
   - Gradle Plugin Portal: Run `./gradlew :plugin:publishPlugins` (if enabled)
   - GitHub Packages: No action (already published in prepare)

**Key Features**:
- ✅ Automatic version bumps (no manual editing)
- ✅ Staging before production (reversible)
- ✅ PR-based approval gate
- ✅ Single merge = complete release
- ✅ Selective publishing via PR labels

**See [github-release-process.md](github-release-process.md) for**:
- Complete step-by-step instructions
- Selective publishing control
- Manual re-promotion
- Troubleshooting
- Rollback procedures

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
- `release-type`: `snapshot` (overwrites) or `release` (tagged draft)
- `release-tag`: Override release tag (optional)
  - Defaults: `xdk-snapshots` for snapshot, `v{VERSION}` for release

**Outputs**:
- `release-url`: URL of published release
- `asset-name`: Name of published asset

**Behavior**:

**Snapshot Mode** (`release-type: snapshot`):
- Renames artifact to `xdk-{VERSION}.zip`
- Creates or updates `xdk-snapshots` prerelease
- Overwrites previous snapshot asset
- Includes commit SHA in release notes

**Release Mode** (`release-type: release`):
- Renames artifact to `xdk-{VERSION}.zip`
- Creates new tagged release `v{VERSION}`
- Sets as DRAFT (manual publish required)
- Includes TODO template for release notes
- Sets target commit

**Usage**:
```yaml
- name: Publish to GitHub Release
  uses: ./.github/actions/publish-github-release
  with:
      artifact-path: ./artifacts/xdk-0.4.4-SNAPSHOT.zip
      xdk-version: 0.4.4-SNAPSHOT
      commit: abc123def456...
      repo: ${{ github.repository }}
      github-token: ${{ secrets.GITHUB_TOKEN }}
      release-type: snapshot
```

---

## Testing Publishing on Non-Master Branches

### Overview

To test the complete publishing pipeline (snapshot, Docker, Homebrew) from a non-master branch **without** merging to master, manually dispatch the **Verify Commit** workflow. When manually triggered with `publish-snapshots=true`, Verify Commit automatically triggers all three publishing workflows after successful completion.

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
  - Checks if this is a release merge (has release tag) - skips if true
  - Directly triggers each publishing workflow via `gh workflow run`
  - Passes `ci-run-id` field so workflows can download artifacts from the CI run
- Each publishing workflow receives the `ci-run-id` and downloads artifacts directly

**Automatic vs Manual Triggering**:

| Trigger Type | Branch | publish-snapshots | Publishing Runs? |
|--------------|--------|-----------------|------------------|
| Push (automatic) | master | N/A | ✅ YES (automatic on master, if not release tag) |
| Push (automatic) | feature-branch | N/A | ❌ NO (branch not master) |
| Manual dispatch | master | false | ❌ NO (flag not set) |
| Manual dispatch | master | true | ✅ YES (flag enabled) |
| Manual dispatch | feature-branch | false | ❌ NO (flag not set) |
| Manual dispatch | feature-branch | true | ✅ YES (flag enabled) |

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

**✅ Maven Snapshots**: Published to GitHub Packages
- Requires version contains `-SNAPSHOT`
- Safe for testing (snapshots are ephemeral)

**✅ GitHub Release**: Updates `xdk-snapshots` prerelease
- Overwrites previous snapshot
- Safe for testing

**✅ Docker Images**: Published to GHCR
- Tagged with branch name (e.g., `ghcr.io/xtclang/xvm:feature-update-publishing`)
- Tagged with commit SHA
- Safe for testing (branch-specific tags)

**✅ Homebrew Formula**: Updates `homebrew-xvm` tap
- ⚠️  **Creates real commit in tap repo**
- ⚠️  **Affects users running `brew upgrade`**
- Consider if you need to test this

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
- Maven snapshots → Real GitHub Packages
- Docker images → Real GHCR registry
- Homebrew formula → Real tap repository commit
- GitHub Release → Real `xdk-snapshots` release update

**When NOT to Use This**:
- If you only want to test the **build** (not publishing), just push and let CI run automatically
- If you want to test **release publishing** (non-SNAPSHOT), use `publish-release.yml` directly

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
   - `test`: Enable manual tests (true)
   - `parallel-test`: Run in parallel (false for sequential)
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
- `manualTests:runXtc` - Run XTC compiler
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

# Run XTC compiler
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

**publish-release.yml** validates that version does NOT contain `-SNAPSHOT`:

```yaml
- name: Validate and determine release version
  run: |
      if [[ "$RELEASE_VERSION" == *-SNAPSHOT ]]; then
          echo "❌ ERROR: Cannot publish release with -SNAPSHOT version"
          exit 1
      fi
      if ! [[ "$RELEASE_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
          echo "❌ ERROR: Invalid version format"
          exit 1
      fi
```

**Result**: Only non-SNAPSHOT semantic versions can be published as releases

### Version Override

Both workflows support version overrides:

**Snapshot** (automatic from version.properties):
- No override input (always uses version.properties)
- Must contain `-SNAPSHOT`

**Release** (manual input):
```yaml
workflow_dispatch:
    inputs:
        version-override:
            description: 'Release version override (e.g., 0.4.4)'
```

**Use case**: Test release workflow without updating version.properties

---

## Troubleshooting

### Build Artifact Not Found

**Symptom**: Workflow fails with "Artifact not found: xdk-dist-{commit}"

**Causes**:
1. CI workflow hasn't completed yet
2. CI workflow failed
3. Manual trigger from branch (artifacts only from master CI runs)
4. Artifact expired (10-day retention)

**Solution**:
- Check CI workflow status for that commit
- For manual testing, trigger from master or use version override
- Check artifact existence: `gh run view {run-id} --log`

### Wrong Commit Downloaded

**Symptom**: Docker/Homebrew workflow downloads wrong commit

**Cause**: Race condition or incorrect commit reference

**Prevention**:
- Workflows use `workflow_run.head_sha` for automatic triggers
- Full 40-character commit hashes prevent collisions

**Verification**:
```bash
# Check workflow_run event
gh run view {run-id} --json event --jq '.event.workflow_run.head_sha'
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

**Symptom**: `brew install xdk-latest` fails

**Causes**:
1. Invalid SHA256
2. Release URL not accessible
3. Syntax error in template

**Debugging**:
```bash
# Check formula syntax
brew audit --strict --online xtclang/xvm/xdk-latest

# Verify download URL
curl -I https://github.com/xtclang/xvm/releases/download/xdk-snapshots/xdk-0.4.4-SNAPSHOT.zip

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
- For releases, check if tag already exists: `git tag -l v{VERSION}`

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
  run: |
      if [ "${{ github.event_name }}" = "workflow_run" ]; then
          COMMIT="${{ github.event.workflow_run.head_sha }}"
          RUN_ID="${{ github.event.workflow_run.id }}"
      else
          COMMIT="${{ github.sha }}"
          RUN_ID="${{ github.run_id }}"
      fi
      echo "commit=$COMMIT" >> $GITHUB_OUTPUT
      echo "run-id=$RUN_ID" >> $GITHUB_OUTPUT

- name: Download XDK build artifact
  uses: actions/download-artifact@v8
  with:
      name: xdk-dist-${{ steps.commit.outputs.commit }}
      path: ./artifacts
      github-token: ${{ secrets.GITHUB_TOKEN }}
      repository: ${{ github.repository }}
      run-id: ${{ steps.commit.outputs.run-id }}
```

### Conditional Execution

```yaml
jobs:
    my-job:
        runs-on: ubuntu-latest
        # Only run if CI succeeded (for workflow_run) or manual trigger
        if: ${{ github.event_name == 'workflow_dispatch' || github.event.workflow_run.conclusion == 'success' }}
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

---

## Summary

The XVM CI/CD pipeline provides:

✅ **Automatic snapshot publishing** on every master push
✅ **Manual release workflow** with staging and approval gates
✅ **Multi-platform Docker images** (amd64, arm64)
✅ **Homebrew tap** automatically updated with latest snapshots
✅ **Maven artifacts** published to GitHub Packages and Central
✅ **Version gating** prevents publishing wrong version types
✅ **Artifact tracking** with full commit hashes
✅ **Clear separation** between internal artifacts and external releases

All workflows support manual triggering for testing and emergency releases.
