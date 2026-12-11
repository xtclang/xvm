#!/usr/bin/env bash
# Installs xtclang/xvm's GitHub Actions runners on this machine, or brings an installed one up to date: the xvm-runner
# user, its clone of the repository, the registration token, the images, and xvm-runners.service, started. Run it as
# root; it does only what is missing or out of date, so running it again is safe.
#
#   install.sh < token    install, or replace the token with the one in the file token
#   install.sh            install, asking for the token if none is installed; or update an installed machine
#
# The token is a fine-grained personal access token for xtclang/xvm only, with "Administration: read and write"
# (README.md, "A registration token"). XVM_RUNNER_BRANCH (master) is the branch the clone stays on, and
# XVM_RUNNER_REPO (xtclang/xvm) the repository. Before it starts the runners, it checks with the token that the
# repository asks for approval before any outside contributor's workflow runs.
set -euo pipefail

user=xvm-runner
home="/home/$user"
clone="$home/xvm"
token_file="$home/registration-token"
repo="${XVM_RUNNER_REPO:-xtclang/xvm}"
branch="${XVM_RUNNER_BRANCH:-master}"
unit=xvm-runners.service
unit_file="/etc/systemd/system/$unit"
# whether this run changed what the running service uses, so it has to restart, which fails the jobs it is running
changed=false

fail() {
    echo "install.sh: $*" >&2
    exit 1
}

step() {
    echo "==> $*"
}

as_user() {
    runuser -u "$user" -- "$@"
}

[ "$(id -u)" -eq 0 ] || fail "run it as root"
[ "$(uname -s)" = Linux ] && [ "$(uname -m)" = x86_64 ] || fail "the runner image is for x86_64 Linux"
for tool in docker git curl jq systemctl iptables runuser; do
    command -v "$tool" > /dev/null || fail "$tool is missing (README.md, \"What the machine needs\")"
done
docker info > /dev/null 2>&1 || fail "Docker isn't running"
getent group docker > /dev/null || fail "there is no docker group"

# the user, in the docker group, which is root on this machine in all but name: the account is for the runners only
if id "$user" > /dev/null 2>&1; then
    if [[ " $(id -nG "$user") " != *" docker "* ]]; then
        step "adding $user to the docker group"
        usermod -aG docker "$user"
        changed=true
    fi
else
    step "creating the user $user"
    useradd --system --create-home --home-dir "$home" --shell "$(command -v nologin || echo /bin/false)" \
        --groups docker "$user"
fi
[ "$(getent passwd "$user" | cut -d: -f6)" = "$home" ] || fail "$user's home isn't $home, where $unit looks"

# the token: a new one from standard input, else the installed one, else asked for
token=""
if [ ! -t 0 ]; then
    token="$(tr -d '[:space:]')"
fi
if [ -z "$token" ] && [ ! -s "$token_file" ]; then
    [ -t 0 ] || fail "no token installed: run install.sh < token"
    read -rsp "Registration token (a fine-grained token with Administration: read and write on $repo): " token
    echo
    [ -n "$token" ] || fail "no token given"
fi
if [ -n "$token" ]; then
    if [ -s "$token_file" ] && [ "$token" = "$(cat "$token_file")" ]; then
        step "the token is already installed"
    else
        step "installing the token in $token_file"
        install -m 600 -o "$user" -g "$user" /dev/null "$token_file"
        printf '%s\n' "$token" > "$token_file"
    fi
    unset token
fi

# the one setting the runners must not run without: a fork's pull request runs its own workflow, which could name the
# runners' label, so every outside contributor's run must wait for approval
step "checking $repo's approval policy for outside contributors"
# the token in a header file of this process's, not on a command line that ps shows
policy="$(curl -fsS --retry 3 -H @<(printf 'Authorization: Bearer %s\n' "$(< "$token_file")") \
    -H "Accept: application/vnd.github+json" \
    "https://api.github.com/repos/$repo/actions/permissions/fork-pr-contributor-approval" | jq -r .approval_policy)" ||
    fail "the token can't read $repo's Actions settings: it needs Administration: read and write on $repo"
[ "$policy" = all_external_contributors ] ||
    fail "$repo approves outside contributors' runs by policy '$policy'; it must be all_external_contributors"

# the clone, which the service runs its scripts from and builds the images from
if [ -d "$clone/.git" ]; then
    step "updating $clone to origin/$branch"
    before="$(as_user git -C "$clone" rev-parse HEAD)"
    as_user git -C "$clone" fetch --quiet origin
    if [ "$(as_user git -C "$clone" branch --show-current)" != "$branch" ]; then
        as_user git -C "$clone" switch --quiet "$branch"
    fi
    as_user git -C "$clone" merge --quiet --ff-only "origin/$branch" ||
        fail "$clone has changes of its own on $branch; remove them and run install.sh again"
    # the service runs these two; the images take the rest, and a slot's next container the images
    as_user git -C "$clone" diff --quiet "$before" HEAD -- .github/runner/runners.sh .github/runner/firewall.sh ||
        changed=true
else
    step "cloning $repo into $clone"
    # without blobs until a checkout needs them: the clone gives only these scripts and the images' sources
    as_user git clone --quiet --filter=blob:none --branch "$branch" "https://github.com/$repo.git" "$clone"
fi
[ -x "$clone/.github/runner/runners.sh" ] || fail "$branch has no .github/runner/runners.sh"

# the images; Docker's layer cache makes this quick when nothing changed, and each slot's next container takes them
step "building the images"
as_user "$clone/.github/runner/runners.sh" image

step "installing $unit"
if ! cmp -s "$clone/.github/runner/$unit" "$unit_file"; then
    install -m 644 "$clone/.github/runner/$unit" "$unit_file"
    systemctl daemon-reload
    changed=true
fi
systemctl enable --quiet "$unit"

if ! systemctl is-active --quiet "$unit"; then
    step "starting $unit"
    systemctl start "$unit"
elif $changed; then
    step "restarting $unit, whose scripts or settings changed"
    systemctl restart "$unit"
else
    step "$unit is running and up to date"
fi

echo "Runners: journalctl -u $unit -f; https://github.com/$repo/settings/actions/runners"
