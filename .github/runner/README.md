# Our own GitHub Actions runner

The files here run GitHub Actions jobs for xtclang/xvm on a Linux machine of our own. Each job runs in a Docker
container of its own, built on the playbook image (`lang/intellij-plugin/container/Containerfile`). This file says which
jobs use the runner, how to build the images, how to install the runner on a machine, and how to keep it running.

## What runs here

`commit.yml`'s first job, "Classify changes", asks GitHub whether a runner labeled `xvm-self-hosted` is online. If one
is, the run's lang job and every part of its LSP server tests run here; if none is, they run on GitHub's
`ubuntu-latest`, as they always did. The job's log says which it chose:

```
lang and lsp-tests run on ["self-hosted", "xvm-self-hosted"] (2 xvm-self-hosted runners online)
```

These always run on GitHub's runners:

- **build-and-test**: its build gets the signing key and Maven Central's credentials.
- **A lang job that builds a plugin for publishing**: the IntelliJ plugin and the VSIX that `publish-snapshot.yml` then
  publishes come from GitHub's runners only (see [Security](#security)).
- **Pull requests from forks, and Dependabot's**: they get none of the secrets the check needs, so it can't list the
  runners. The check also looks at whether a pull request's branch is in this repository.
- **Every other workflow.**

`editor-playbooks.yml` runs the IntelliJ and VS Code playbooks here when its `runner` input is `self-hosted`: the
nightly passes that when one of our runners is online, and a manual dispatch when asked.

To ask GitHub which runners are online, the check needs a token with "Administration: read", which a workflow's own
`GITHUB_TOKEN` can't get. It mints one from the organization's [XVM Runner
Picker](https://github.com/organizations/xtclang/settings/apps/xvm-runner-picker) app, which is installed on this
repository with only that permission. The app's client ID is in the `XVM_RUNNER_APP_CLIENT_ID` variable and its private
key in the `XVM_RUNNER_APP_KEY` secret. Without them, or when minting fails, everything runs on GitHub's runners.

## The files

| File                  | What it does                                                                              |
|-----------------------|-------------------------------------------------------------------------------------------|
| `Dockerfile`          | The runner image: the playbook image plus GitHub's runner, sudo, python3, jq and zstd.    |
| `entrypoint.sh`       | Registers one ephemeral runner in a container, which takes one job, then ends.            |
| `runners.sh`          | Builds the images; keeps the slots running; removes this machine's offline registrations. |
| `firewall.sh`         | Creates the `xvm-runners` Docker network, from which containers reach the internet only.  |
| `xvm-runners.service` | The systemd unit: `firewall.sh` as root, then `runners.sh run` as the `xvm-runner` user.  |
| `install.sh`          | Installs the runners on a machine, or brings them up to date; run it as root.             |

## What the machine needs

- **x86_64 Linux with systemd**: Ubuntu, Debian, Fedora or another distribution. The jobs run in the image, which is
  Ubuntu 24.04 whatever the machine runs, as GitHub's runners are.
- **Docker Engine**, with the iptables firewall backend (`firewall.sh` adds its rules to the `DOCKER-USER` chain) and
  its `default` builder. Podman won't do: `runners.sh` runs `docker build --builder default`.
- **bash 4 or later, git, curl, jq and iptables** on the machine itself, for the scripts.
- **CPUs and memory for the slots.** Each slot is a container with `XVM_RUNNER_CPUS` (8) CPUs and `XVM_RUNNER_MEMORY`
  (24g) of memory, and there are `XVM_RUNNER_SLOTS` (4) of them, so the defaults take 32 CPUs and 96 GB, plus what the
  machine itself needs. Set fewer slots or smaller ones to fit (see [Settings](#settings)).
- **Disk** for the two images and each slot's two volumes. The Gradle home volume holds Gradle's caches and the IntelliJ
  distributions the jobs download, about 1.4 GB each.

## Building the images

Build them on the machine that runs them. They are built for linux/amd64 and stay on that machine; nothing pushes them
to a registry.

```sh
.github/runner/runners.sh image
```

That builds two images:

1. `localhost/xvm-playbook:latest`, from `lang/intellij-plugin/container/Containerfile`. It is the same image that
   `lang/intellij-plugin/container/playbook.sh image` builds: Ubuntu 24.04, JDK 25, Xvfb, openbox, fonts, the build
   tools and the `playbook` user.
2. `localhost/xvm-runner:latest`, from `Dockerfile`, on top of the first. It adds the packages the jobs use and GitHub's
   runner, whose download is checked against the SHA-256 in the Dockerfile. Jobs run as `playbook`, with `sudo`.

`runners.sh image` runs these two commands, from the root of the checkout:

```sh
docker build --builder default -t localhost/xvm-playbook:latest \
    -f lang/intellij-plugin/container/Containerfile lang/intellij-plugin/container
docker build --builder default -t localhost/xvm-runner:latest --build-arg BASE=localhost/xvm-playbook:latest \
    -f .github/runner/Dockerfile .github/runner
```

`runners.sh run` builds the images if they are missing. After a change to the Containerfile or the Dockerfile, build
them again: each slot starts a new container for every job, so the next job gets the new image without a restart. To
look inside the image:

```sh
docker run --rm -it --entrypoint bash localhost/xvm-runner:latest
```

### Updating GitHub's runner

The runners start with `--disableupdate`, because an ephemeral runner that updates itself would do it again for every
job. GitHub stops giving jobs to a runner some time after a newer release (its documentation gives 30 days), so when
[actions/runner](https://github.com/actions/runner/releases) has a new release:

1. In `Dockerfile`, set `RUNNER_VERSION` to it and `RUNNER_SHA256` to the SHA-256 its release notes give for
   `actions-runner-linux-x64-<version>.tar.gz`.
2. Once that is on master, run `install.sh` on the machine, which builds the images again.

## Installing

### 1. The repository's settings

These are already set. Check them before you register a runner on a new machine.

- **Approval for outside contributors' workflow runs.** Under the repository's Settings > Actions > General, approval
  must be required for all external contributors, not only for first-time ones. A pull request from a fork runs the
  workflow as the fork has it, and that workflow could send a job to the `xvm-self-hosted` label itself.

  ```sh
  gh api repos/xtclang/xvm/actions/permissions/fork-pr-contributor-approval   # must say all_external_contributors
  ```

- **The picker app's variable and secret**: `XVM_RUNNER_APP_CLIENT_ID` and `XVM_RUNNER_APP_KEY` (see [What runs
  here](#what-runs-here)). To change the key, generate a new private key on the app's page, store it, and then delete
  the old key there:

  ```sh
  gh secret set XVM_RUNNER_APP_KEY --repo xtclang/xvm < new-key.pem
  ```

### 2. A registration token

`runners.sh` asks GitHub for a registration token for each runner, and needs a token of its own to do it:

- a [fine-grained personal access token](https://github.com/settings/personal-access-tokens/new) whose resource owner is
  xtclang;
- with access to the xtclang/xvm repository only;
- with the repository permission "Administration: Read and write".

The organization may have to approve the token. Because it can also change the repository's settings, it goes in a file
that only the `xvm-runner` user can read, and nowhere else. It expires on the date set when it was made. When it stops
working, the slots log `no registration token; trying again in a minute`. Once the last runner has finished its job, the
runs go back to GitHub's runners.

### 3. The machine

As root, from a clone of the repository, with the token alone in a file named `token`:

```sh
.github/runner/install.sh < token && rm token
```

Without `< token`, it asks for the token. It does only what is missing or out of date, so running it again is safe, and
it is also how the machine takes updates (see [Running it](#running-it)):

1. It creates the `xvm-runner` user, in the `docker` group.
2. It installs the token in `/home/xvm-runner/registration-token`, which only that user can read.
3. It checks with the token that the repository requires approval for every outside contributor's run, and stops if
   not.
4. It clones the repository into `/home/xvm-runner/xvm`, on the branch `XVM_RUNNER_BRANCH` (master), or fast-forwards
   that clone.
5. It builds the images, with `runners.sh image`.
6. It installs `xvm-runners.service`, enables it and starts it. If the service is already running, it restarts it only
   when `runners.sh`, `firewall.sh`, the unit or the user's groups changed: a restart fails the jobs the runners are
   running.

Membership in the `docker` group gives root access to the machine, so the `xvm-runner` account is for this and nothing
else, and it has no login shell. The clone only provides these scripts and the image's sources, as every job checks out
its own commit.

To check the runners:

```sh
systemctl status xvm-runners
journalctl -u xvm-runners -f       # "slot <n>: <name>" for each runner registered
gh api repos/xtclang/xvm/actions/runners --jq '.runners[] | "\(.name) \(.status) busy=\(.busy)"'
```

They are also listed on the repository's [runners page](https://github.com/xtclang/xvm/settings/actions/runners), named
`<host>-<slot>-<time>`.

## Running it

- **Stopping**: `systemctl stop xvm-runners` stops the containers and removes the registrations, which sends the next
  runs to GitHub's runners. A job that was running fails; run it again.
- **Updating**: run `install.sh` again, as root. It fast-forwards the clone and rebuilds the images, which the next
  job's container takes, and restarts the service only if `runners.sh`, `firewall.sh` or the unit changed.
- **Leftover registrations**: `runners.sh remove` deletes this machine's offline runners. The service also does this
  when it starts and when it stops.
- **Caches**: each slot keeps two volumes between its jobs: `xvm-runner-gradle-<n>`, its Gradle home (Gradle's caches,
  the wrapper's distributions and, under CI, the build cache), and `xvm-runner-tools-<n>`, the tool cache of the
  `setup-*` actions. To clear them, stop the service, `docker volume rm` them, and start it again.
- **Reboots**: a reboot clears `firewall.sh`'s rules. The service adds them again when it starts.

### Settings

`runners.sh` and `firewall.sh` read these from the environment. Set them with `systemctl edit xvm-runners`, as
`Environment=` lines under `[Service]`:

| Variable                | Default                               | What it sets                                     |
|-------------------------|---------------------------------------|--------------------------------------------------|
| `XVM_RUNNER_SLOTS`      | 4 (the unit sets it)                  | How many runners run at once                     |
| `XVM_RUNNER_CPUS`       | 8                                     | CPUs per container                               |
| `XVM_RUNNER_MEMORY`     | 24g                                   | Memory per container, without swap               |
| `XVM_RUNNER_LABELS`     | `xvm-self-hosted`                     | Labels besides GitHub's own (`self-hosted`, ...) |
| `XVM_RUNNER_DNS`        | `1.1.1.1 9.9.9.9`                     | The containers' DNS servers                      |
| `XVM_RUNNER_TOKEN_FILE` | `/home/xvm-runner/registration-token` | The registration token's file                    |
| `XVM_RUNNER_REPO`       | `xtclang/xvm`                         | The repository the runners register with         |
| `XVM_RUNNER_SUBNET`     | `172.31.250.0/24`                     | The `xvm-runners` network's subnet               |

## Security

The repository is public, so anyone can open a pull request, and its code runs wherever its jobs go.

- **Who gets here**: `commit.yml` sends no job from a fork or from Dependabot here. A fork could still change the
  workflow to name the label, which is why every outside contributor's run needs approval. Before you approve one, read
  what it changes under `.github`.
- **What a job can reach**: every job gets a new container. It has no Docker socket and no directory of the machine. The
  `xvm-runners` network lets it reach the internet, but not the machine, the LAN, other private or link-local addresses
  (cloud metadata included), or the other containers. A job has `sudo` inside its own container.
- **What jobs share**: a slot's Gradle home, which holds the build cache under CI, and its tool cache. A pull request's
  job could leave a bad entry there for the slot's next job, so no job whose output gets published runs here.
- **The registration token** can change the repository's settings. It lives only in the `xvm-runner` user's file.

## Limits

- **Busy runners count as online.** "Classify changes" decides once, when the run starts, and counts runners that are
  online, busy or not. A run sends all its lang jobs here even when every slot is busy, and they wait for a free one.
- **A machine that goes away leaves jobs waiting.** If the machine stops during a run, the jobs sent here wait for a
  runner for up to 24 hours (GitHub's limit; `timeout-minutes` doesn't count the wait). Cancel the run and choose
  "Re-run all jobs": "Classify changes" runs again and sees no runner. "Re-run failed jobs" keeps the first choice.
- **`editor-playbooks.yml` waits too.** Started with `runner: self-hosted` while no runner is online, it waits the same
  way.
