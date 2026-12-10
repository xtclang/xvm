# Release Process

One workflow, `.github/workflows/release.yml`, releases the XDK, the XTC Gradle plugin, the IntelliJ plugin and the
VS Code extension from master. It runs only when dispatched.

## What a release publishes

| Where | What |
|---|---|
| Maven Central | `org.xtclang:xdk`, and the Gradle plugin as `org.xtclang:xtc-plugin` |
| Gradle Plugin Portal | the plugin `org.xtclang.xtc-plugin` |
| JetBrains Marketplace, stable channel | the IntelliJ plugin, listed once JetBrains has reviewed the upload |
| VS Code Marketplace | the VS Code extension `xtclang.xtc-language` |
| GitHub | the release `v<version>`: the XDK zip, the IntelliJ plugin's zip and the VS Code extension's VSIX |

The release commit is master's commit with `version.properties` set to the release version. It is on no branch: the
tag `v<version>` names it, so the tag builds exactly what was released.

## Releasing

1. Check that `commit.yml` passed on master's head. A release stops when it didn't.
2. Dry run, the default:

   ```bash
   gh workflow run release.yml --ref master
   ```

   It builds and tests the release and stages it without publishing anything. Maven Central's deployments wait for
   review at <https://central.sonatype.com/publishing/deployments>; the Plugin Portal checks the Gradle plugin; the
   VS Code Marketplace checks that it trusts the workflow; the draft GitHub release shows the notes and files. It
   pushes no tag. After the review, drop the deployments in the Central Portal.
3. Release:

   ```bash
   gh workflow run release.yml --ref master -f dry-run=false
   ```

   The version is `version.properties`' without `-SNAPSHOT`; `-f version=<major.minor.patch>` names another.
   Master stays at `0.4.4-SNAPSHOT` until 0.5.0 is out, and 0.4.4 is taken, so the dry run and the release of
   0.5.0 both pass `-f version=0.5.0`.
4. Move master to the next version: a PR that sets `xdk.version` in `version.properties` to the next
   `-SNAPSHOT` version.

## When a release fails

Run it again with the same version. Each step skips what is already published: it asks Maven Central and the Plugin
Portal first, takes the JetBrains Marketplace's refusal of a version it has as done, and skips a version the VS Code
Marketplace has. Once the tag is pushed, a run builds the tagged commit. A run stops at once when the tag and its
GitHub release both exist.

Maven Central and the Plugin Portal never take a version twice, so a release can't be replaced, only followed by a
new version.

## Credentials

| Secret | For |
|---|---|
| `ORG_XTCLANG_MAVEN_CENTRAL_USERNAME`, `ORG_XTCLANG_MAVEN_CENTRAL_PASSWORD` | the Central Portal's user token |
| `ORG_XTCLANG_SIGNING_KEY`, `ORG_XTCLANG_SIGNING_KEY_ID`, `ORG_XTCLANG_SIGNING_PASSWORD` | signing what goes to Maven Central |
| `ORG_XTCLANG_GRADLE_PLUGIN_PORTAL_PUBLISH_KEY`, `ORG_XTCLANG_GRADLE_PLUGIN_PORTAL_PUBLISH_SECRET` | the Gradle Plugin Portal |
| `JETBRAINS_TOKEN` (organization) | the JetBrains Marketplace |

The run's own `GITHUB_TOKEN` pushes the tag and creates the GitHub release.

The VS Code Marketplace needs no secret: it trusts the workflow's OIDC token. That takes a Trusted Publishing policy on
the `xtclang` publisher's management page, set once by an Owner of the publisher: repository owner `xtclang`,
repository `xvm`, workflow `release.yml`, no environment (#710).

## Versions already used

Never release these again:

| Where | Versions |
|---|---|
| Tags | v0.0.0, v0.4.0 to v0.4.4 |
| Gradle Plugin Portal | 0.4.4, 0.4.5 |
| Maven Central, `org.xtclang:xdk` | 0.4.3 |
