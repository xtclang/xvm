# Backing #838 out of master

#838 merged on 2026-12-06 at 09:33 UTC by Rebase and merge, as 13 commits:

- Master before the merge: `9605b4fe650f34df453b5be3eee2d8146a13aa9a`.
- Master after the merge: `376aa3f8be33e64cfb9b75cec227213e094b40f4`.

Master's tree at `376aa3f8be` is identical to #838's last head, `b694f79413`, whose CI passed in run
47573370749. Master's own CI for the merge is run 47633762223 (Verify Commit).

`lagergren/lsp-pr-series` still holds the series at `b694f79413`: the same trees, under the hashes the commits had
before the rebase. Keep the branch until master has proven itself; it is also #860's base.

| # | On master | Files | Where | Commit |
|---|---|---|---|---|
| 1 | `8037eb2878` | 115 | javatools, manualTests, xdk | Require an error listener for every compiler report, and keep module repositories' read failures |
| 2 | `49cecfab20` | 1 | javatools | Describe the compiler's error-listener contract in javatools' README |
| 3 | `1e3e77a1b7` | 59 | javatools | Give compiler hosts compilation outcomes, snapshots, cancellation and the compiler's semantic facts |
| 4 | `82b53898cc` | 2 | javatools | Describe the compiler's support for the language server in javatools/LSP-COMPILER.md |
| 5 | `203fc5cb61` | 110 | javatools, manualTests | Analyze incomplete source for compiler hosts: parser recovery, cursor fitting and declarations |
| 6 | `f9b1dc5d27` | 25 | plugin, lib_xunit_engine, lib_xunit, javatools, doc, .github | Run and test programs from the editors through xtc, xunit and the Gradle plugin |
| 7 | `91069e0b87` | 48 | javatools | Debug programs in the runtime and run them for an editor host: SessionDebugger and its agent |
| 8 | `a764185e3e` | 5 | .github | Run lang's checks in CI in jobs of their own, in tiers and in parts, with the compiler adapter |
| 9 | `1d4672c51f` | 16 | build-logic | Check the editor plugins' builds in build-logic: the Plugin Verifier gate, installPlugin and test timing |
| 10 | `8e2c2ea908` | 13 | javatools, root, xdk, plugin, gradle | Update the version catalog, detect test hangs by CPU, and set the build's defaults for lang |
| 11 | `16c2af134c` | 12 | javatools, doc, root, lib_xunit | Give the documentation lowercase names, and bring AGENTS.md and the guides up to date |
| 12 | `17fd1e666e` | 1133 | lang | Add the compiler-backed Ecstasy language server, its IntelliJ and VS Code integrations, and debugging |
| 13 | `376aa3f8be` | 95 | lang, plugin, lib_xunit, doc, root | Call the language Ecstasy wherever text names it, keeping XTC for identifiers, search and speech |

## Before backing anything out

- Check that the failure is #838's. It must first appear at `376aa3f8be` or later, in something the series changed:
  `git diff --stat 9605b4fe65 376aa3f8be -- <path>`.
- A failure in lang alone doesn't reach the XDK. Master's `gradle.properties` leaves lang off, so only CI's lang
  jobs and the plugins' publishing build it.
- A small, clear break is better fixed forward than by reverting 1,424 files. Open a normal PR; if it is urgent, an
  admin can merge it at once (see below).

## How master is protected

- Every change lands through a pull request with one approval and the "All builds complete" check.
- History must be linear, and force pushes are refused.
- Admins aren't held to the approval and the check (`enforce_admins` is off). An admin can merge a PR that lacks
  them with `gh pr merge <n> --squash --admin`; master's CI still runs after the merge.

So a back-out is a revert pull request. Resetting master to `9605b4fe65` instead would take a force push, which the
protection refuses, and would rewrite commits that others have already pulled.

## Reverting all of it

This is the tested way back: it restores master's tree at `9605b4fe65`, which master's CI built before the merge.

```bash
git fetch origin
git switch -c lagergren/revert-838 origin/master
git revert --no-commit 9605b4fe65..376aa3f8be   # all 13, newest first
git commit                                      # say what broke, and in which run
git diff --stat 9605b4fe65 HEAD                 # empty while nothing else has landed on master
./gradlew spotlessCheck
git push -u origin lagergren/revert-838
gh pr create --base master --title "Revert #838" --body "<what broke, the run, what comes next>"
gh pr merge <n> --squash                        # --squash --admin to merge without the approval and CI
```

If commits landed on master after #838, `git diff 9605b4fe65 HEAD` shows them as well. The revert conflicts
where they changed the same lines; resolve those so the later commits' changes stay. A later commit that needs
#838 has to be reverted too, or fixed. For example, #860's documents describe `xtcDebug`.

## Reverting part of it

Later commits build on earlier ones, so only the end of the series can be reverted alone. The natural split is
between commits 7 and 8:

- 1 to 7 are the compiler, the runtime and the Gradle plugin.
- 8 to 13 are lang (12, 13) with its CI jobs (8), its build checks (9), the version catalog, test-hang detection
  and the build's defaults for lang (10), and the documents (11).

To revert lang and keep the compiler and runtime work:

```bash
git revert --no-commit 91069e0b87..376aa3f8be   # 8 to 13, newest first
```

This leaves commit 7's tree: master's earlier lang/, build-logic and CI, except for commit 6's change to
`publish-snapshot.yml`. Both reverts were dry-run on master: they apply without conflicts, the full one leaves
`9605b4fe65`'s tree and the partial one commit 7's. CI built only the whole series, never commit 7's tree, so let
the revert PR's CI pass before merging it. A break in 1 to 7 can't be reverted without everything after it:
revert all of it.

## What a revert doesn't undo: what the merge published

Master's push of `376aa3f8be` runs the same publishing as before the merge, dispatched by the "Trigger snapshot
publishing workflows" job:

- **The XDK's snapshot**: Maven Central's snapshots, GitHub Packages and the `xdk-snapshots` pre-release, plus the
  Docker images and the Homebrew formula. The revert's own push to master publishes them again from the reverted
  tree, replacing these.
- **The IntelliJ plugin**:
  - The `intellij-plugin-snapshots` pre-release is replaced by the next publish.
  - The JetBrains Marketplace alpha channel gets a version with a UTC timestamp suffix. A later publish has a
    later version, so alpha users move to the reverted plugin with the revert's publish. That needs the revert's
    run to publish the plugin: its trigger job's log says "IntelliJ plugin publish lane: ENABLED".
  - If it doesn't, run Publish Snapshots by hand with `ci-run-id` set to the revert's CI run and
    `publish-intellij-plugin=true`.
  - To withdraw the broken version sooner, hide it on the plugin's Marketplace page. That needs the vendor's access
    and is done by hand.
- **The VS Code extension**: only the `vscode-extension-snapshots` pre-release, which the next publish replaces.
  The Marketplace lane is off because the repository variable `VSCODE_MARKETPLACE_PUBLISH` isn't set.

## Landing it again

After a revert, the series is in master's history. A plain `git rebase origin/master` of `lagergren/lsp-pr-series`
would drop all 13 commits as already applied. Choose one:

- Revert the revert (`git revert <the revert's commit>`), put the fix on top, and open a PR.
- Copy the series onto a new branch from master: `git cherry-pick 9605b4fe65..376aa3f8be`, which doesn't skip
  them, or `git rebase --reapply-cherry-picks origin/master`. Then add the fix and open a PR.
