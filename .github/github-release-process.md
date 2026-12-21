# Release Process

One workflow, `.github/workflows/release.yml`, releases the XDK, the Ecstasy Gradle plugin, the IntelliJ plugin and the
VS Code extension from master, and the XDK's Homebrew formula and Docker image. It runs only when dispatched.

## What a release publishes

| Where | What |
|---|---|
| Maven Central | `org.xtclang:xdk`, and the Gradle plugin as `org.xtclang:xtc-plugin` |
| Gradle Plugin Portal | the plugin `org.xtclang.xtc-plugin` |
| JetBrains Marketplace, stable channel | the IntelliJ plugin, listed once JetBrains has reviewed the upload |
| VS Code Marketplace | the VS Code extension `xtclang.xtc-language` |
| GitHub | the release `v<version>`: the XDK zip, the IntelliJ plugin's zip, the VS Code extension's VSIX, and the language server's jar with its `.sha256` |
| Homebrew, the tap xtclang/homebrew-xvm | the formula `xdk`, from the release's zip; `xdk-latest` stays master's snapshot |
| GitHub Container Registry | the image `ghcr.io/xtclang/xvm:<version>`; `latest` stays master's snapshot |

The release commit is master's commit with `version.properties` set to the release version. It is on no branch: the
tag `v<version>` names it, so the tag builds exactly what was released.

## Releasing

`release.yml` runs only when someone starts it: no push, merge, tag or schedule does. Start it with `gh`, as below, or
on GitHub under **Actions → Release → Run workflow**, which asks for the same inputs:

| Input | Default | What it does |
|---|---|---|
| `dry-run` | true | stage for review only: publish nothing, push no tag |
| `version` | `version.properties` without `-SNAPSHOT` | the version to release |
| `next-version` | the next patch, such as 0.5.1 after 0.5.0 | the version master moves to after the release; `-SNAPSHOT` is added |

**Policy: every release follows a passing dry run of the same master commit, checked as in step 3.** A dry run
publishes nothing and can be repeated as often as needed. A release can't be taken back, only followed by a new
version, so anything a dry run can show goes wrong there first. If master moves between the dry run and the release,
dry run again.

1. Check that `commit.yml` passed on master's head. A release stops when it didn't.
   Master should also have the release's notes, `doc/release-notes/<version>.md`: what changed, breaking changes
   first. They head the GitHub release's notes, above its downloads; without them the notes list the downloads only.
2. Dry run, the default:

   ```bash
   gh workflow run release.yml --ref master
   ```

   A release that sets `version` or `next-version` gets a dry run with the same: for example
   `gh workflow run release.yml --ref master -f version=0.6.0 -f next-version=0.7.0`.

   It builds and tests the release and stages it without publishing anything. Maven Central validates the
   deployments, and the dry run prints Central's verdict and drops them; the Plugin Portal checks the Gradle plugin;
   the VS Code Marketplace checks that it trusts the workflow; the draft GitHub release shows the notes and files;
   its log lists the Homebrew and Docker runs a release would start. It pushes no tag.
3. Check the dry run. Its summary heads "Dry run of the release of `<version>`: success", and its log shows:
   - "✅ Maven Central validated ..." for each deployment, then "🗑️ Dropped the dry run's deployment ...". A
     deployment Central fails prints Central's errors and fails the run;
   - the Plugin Portal's `publishPlugins --validate-only` passing;
   - "⏭️ Dry run: the VS Code Marketplace trusts this workflow; a release publishes ...";
   - "⏭️ Dry run: a release uploads ... to the stable channel" for the IntelliJ plugin;
   - "⏭️ Dry run: a release runs homebrew-update.yml ..." and "... publish-docker.yml ...", or that the formula or
     the image is already at the version;
   - "⏭️ Dry run: a release opens a PR that moves master from ... to ...": the version master moves to next.

   Then open the draft release on <https://github.com/xtclang/xvm/releases>: its notes, and its seven files (the XDK
   zip, the IntelliJ plugin's zip, the VS Code VSIX, the language server's jar and its `.sha256`, and the same jar as
   `lsp-server-all.jar` with its `.sha256`). The release replaces the draft.
4. Release:

   ```bash
   gh workflow run release.yml --ref master -f dry-run=false
   ```

   The version is `version.properties`' without `-SNAPSHOT`; `-f version=<major.minor.patch>` names another.
   Master then moves to the next patch's snapshot (0.5.0 → 0.5.1-SNAPSHOT); `-f next-version=<major.minor.patch>`
   names another, such as `-f next-version=0.6.0`. Both are checked before anything is published: the next version
   must come after the released one.
5. Approve and merge the PR the release opened, "Move master to `<next>`-SNAPSHOT now that `<version>` is released".
   It sets `xdk.version` in `version.properties`. Merge it, squashed, once CI passed, or turn on auto-merge yourself:
   the merge must be a person's, because one that the release's `GITHUB_TOKEN` makes starts no workflow, and master's
   CI would neither build it nor publish the new snapshot. A PR the release opens starts no CI by itself, so the release starts `commit.yml` on its branch; if the PR's checks don't show,
   close and reopen it. The release opens no PR when master is already at or past the next version. If the
   release's summary says master wasn't moved, move it by hand: a PR that sets `xdk.version` to the next
   `-SNAPSHOT` version.

   Once master has published that snapshot, `platform`, `examples` and `xtc-app-template` follow it, each with a PR
   that sets `xtc` in `gradle/libs.versions.toml`.

## When a release fails

Run it again with the same version. Each step skips what is already published: it asks Maven Central and the Plugin
Portal first, takes the JetBrains Marketplace's refusal of a version it has as done, skips a version the VS Code
Marketplace has, and starts neither the Homebrew nor the Docker run when the formula `xdk` or the image is already at
the version. Once the tag is pushed, a run builds the tagged commit. A run stops at once when the tag and its
GitHub release both exist. Opening the PR that moves master never fails a release: if it fails, the summary says
master wasn't moved, and it moves by hand (step 5).

Maven Central and the Plugin Portal never take a version twice, so a release can't be replaced, only followed by a
new version.

## Credentials

| Secret | For |
|---|---|
| `ORG_XTCLANG_MAVEN_CENTRAL_USERNAME`, `ORG_XTCLANG_MAVEN_CENTRAL_PASSWORD` | the Central Portal's user token |
| `ORG_XTCLANG_SIGNING_KEY`, `ORG_XTCLANG_SIGNING_KEY_ID`, `ORG_XTCLANG_SIGNING_PASSWORD` | signing what goes to Maven Central |
| `ORG_XTCLANG_GRADLE_PLUGIN_PORTAL_PUBLISH_KEY`, `ORG_XTCLANG_GRADLE_PLUGIN_PORTAL_PUBLISH_SECRET` | the Gradle Plugin Portal |
| `JETBRAINS_TOKEN` (organization) | the JetBrains Marketplace |

The run's own `GITHUB_TOKEN` pushes the tag, creates the GitHub release, and starts `homebrew-update.yml` and
`publish-docker.yml`. Those push the formula with the repository secret `HOMEBREW_TAP_TOKEN` and the image with
their own `GITHUB_TOKEN`.

The VS Code Marketplace needs no secret: it trusts the workflow's OIDC token. That takes a Trusted Publishing policy on
the `xtclang` publisher's management page, set once by an Owner of the publisher: repository owner `xtclang`,
repository `xvm`, workflow `release.yml`, no environment (#710).

## Version numbers

A version is major.minor.patch, and each part is a whole number of as many digits as it needs: 0.5.9 is followed by
0.5.10, 0.5.99 by 0.5.100, and 0.9.1 by 0.10.0 when the minor moves. Everything that compares versions compares the
parts as numbers: `release.yml` (`sort -V`), Maven Central, the Gradle Plugin Portal, both Marketplaces and Homebrew.
The XDK itself only reads its version as text, for `xtc --version` and the projects that `xtc init` makes.

A release moves master to the next patch. For a new minor or major, give the release `next-version`
(`-f next-version=0.10.0`), or set `xdk.version` in `version.properties` by a PR.

The VS Code Marketplace adds one limit. It takes only major.minor.patch, on one version line for releases and
pre-releases, so a pre-release of a build of master takes the XDK's major.minor and master's commit count as its patch
(0.5.9761 just before 0.5.1), and the extension's build refuses a pre-release whose patch isn't above the release's. A
release's patch therefore has to stay below master's commit count, which rises with every merge. A new minor's
pre-releases are major.minor.<commit count> again. The Marketplace takes a release below a pre-release it has: 0.5.1
went up after 0.5.9761.

## Versions already used

Never release these again. `release.yml` refuses a version that doesn't come after the newest tag `v<version>`, so it
never reuses one, nor the stale tags v0.4.3 and v0.4.4 from 2024, which have no GitHub release:

| Where | Versions |
|---|---|
| Tags | v0.0.0, v0.4.0 to v0.4.4, v0.5.0, v0.5.1 |
| Gradle Plugin Portal | 0.4.4, 0.4.5, 0.5.0, 0.5.1 |
| Maven Central, `org.xtclang:xdk` | 0.4.3, 0.5.0, 0.5.1 |
| Maven Central, `org.xtclang:xtc-plugin` | 0.5.0, 0.5.1 |
| VS Code Marketplace | 0.5.0, 0.5.1, and master's pre-releases from 0.5.9686 |
| JetBrains Marketplace | 0.5.0, 0.5.1 |
| Homebrew, formula `xdk` | 0.5.0, 0.5.1 |
| Docker, `ghcr.io/xtclang/xvm` | 0.5.0, 0.5.1 |
