#!/usr/bin/env bash
# GitHub Actions runners for xtclang/xvm on this machine, for the jobs that commit.yml and editor-playbooks.yml send to
# a runner labeled xvm-self-hosted when one is online, which run here instead of on GitHub's runners.
#
#   runners.sh image     build the playbook image and the runner image on it (Dockerfile beside this script)
#   runners.sh run       keep $XVM_RUNNER_SLOTS runners registered until stopped, each in a container of its own
#   runners.sh remove    remove this machine's offline runner registrations
#
# Each slot runs one ephemeral runner at a time: it registers, takes one job, ends with its container, and the slot
# registers a fresh one, so no job sees what another left but the slot's Gradle home (a volume of its own: two Gradle
# runs can't share one) and its tool cache, which keep downloads warm. A container has $XVM_RUNNER_CPUS CPUs and
# $XVM_RUNNER_MEMORY, public DNS servers, and the xvm-runners network, from which firewall.sh lets it reach the
# internet only: neither this machine nor the LAN. It gets no Docker socket and no directory of this machine.
#
# The repository is public, so its fork pull requests run code their authors wrote: commit.yml sends no fork's job here,
# but a fork can change the workflow it runs, so the repository's Actions settings must require approval before any
# outside contributor's workflow runs. Registration tokens come from $XVM_RUNNER_TOKEN_FILE: a fine-grained token for
# this repository only, with "Administration: read and write", which can also change the repository's settings: it
# belongs to a user of its own, readable by that user only. Install, as root, with this checkout at
# /home/xvm-runner/xvm (a clone that the user keeps on the branch it runs):
#
#   useradd --system --create-home --groups docker xvm-runner
#   install -m 600 -o xvm-runner -g xvm-runner token /home/xvm-runner/registration-token
#   cp /home/xvm-runner/xvm/.github/runner/xvm-runners.service /etc/systemd/system/
#   systemctl daemon-reload && systemctl enable --now xvm-runners
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
root="$(git -C "$here" rev-parse --show-toplevel)"
repo="${XVM_RUNNER_REPO:-xtclang/xvm}"
slots="${XVM_RUNNER_SLOTS:-4}"
cpus="${XVM_RUNNER_CPUS:-8}"
memory="${XVM_RUNNER_MEMORY:-24g}"
labels="${XVM_RUNNER_LABELS:-xvm-self-hosted}"
dns="${XVM_RUNNER_DNS:-1.1.1.1 9.9.9.9}"
token_file="${XVM_RUNNER_TOKEN_FILE:-$HOME/registration-token}"
network=xvm-runners
playbook_image=localhost/xvm-playbook:latest
image=localhost/xvm-runner:latest
# this machine's runners are named <host>-<slot>-<time>, which is how remove finds them
prefix="$(hostname -s)-"

# the GitHub API, as the token's user: api <method> <path below the repository> [jq filter]
api() {
    curl -fsS --retry 3 --retry-all-errors -X "$1" \
        -H "Authorization: Bearer $(cat "$token_file")" -H "Accept: application/vnd.github+json" \
        "https://api.github.com/repos/$repo/actions/$2" | jq -r "${3:-.}"
}

remove_offline() {
    local id
    for id in $(api GET "runners?per_page=100" \
        ".runners[] | select(.status == \"offline\" and (.name | startswith(\"$prefix\"))) | .id"); do
        api DELETE "runners/$id" > /dev/null && echo "removed offline runner $id"
    done
}

# the default builder, Docker's own, which sees the images built here: a docker-container builder, such as one for
# multi-platform builds, would look for the playbook image in a registry
build_images() {
    docker build --builder default -t "$playbook_image" \
        -f "$root/lang/intellij-plugin/container/Containerfile" "$root/lang/intellij-plugin/container"
    docker build --builder default -t "$image" --build-arg "BASE=$playbook_image" -f "$here/Dockerfile" "$here"
}

# one slot: a fresh runner after each job, until this script is stopped
slot() {
    local n="$1" token name dns_args=()
    for server in $dns; do dns_args+=(--dns "$server"); done
    while true; do
        if ! token="$(api POST runners/registration-token .token)" || [ -z "$token" ]; then
            echo "slot $n: no registration token; trying again in a minute" >&2
            sleep 60
            continue
        fi
        name="$prefix$n-$(date +%Y%m%d%H%M%S)"
        docker rm -f "xvm-runner-$n" > /dev/null 2>&1 || true
        echo "slot $n: $name"
        # the token in a file of this process's, not on a command line that ps shows
        docker run --rm --init --name "xvm-runner-$n" --network "$network" "${dns_args[@]}" \
            --cpus "$cpus" --memory "$memory" --memory-swap "$memory" --shm-size 2g \
            --env-file <(printf 'RUNNER_TOKEN=%s\nRUNNER_NAME=%s\nRUNNER_LABELS=%s\nRUNNER_URL=%s\n' \
                "$token" "$name" "$labels" "https://github.com/$repo") \
            -v "xvm-runner-gradle-$n:/gradle" -v "xvm-runner-tools-$n:/home/playbook/_work/_tool" \
            "$image" || echo "slot $n: the runner ended with $?" >&2
        sleep 5
    done
}

stop() {
    trap - EXIT INT TERM
    local pids
    mapfile -t pids < <(jobs -p)
    [ "${#pids[@]}" -eq 0 ] || kill "${pids[@]}" 2> /dev/null || true
    for ((n = 1; n <= slots; n++)); do docker stop -t 30 "xvm-runner-$n" > /dev/null 2>&1 || true; done
    remove_offline || true
}

case "${1:?mode: image, run or remove}" in
    image)
        build_images
        ;;
    remove)
        remove_offline
        ;;
    run)
        [ -r "$token_file" ] || { echo "no token at $token_file" >&2; exit 1; }
        docker image inspect "$image" > /dev/null 2>&1 || build_images
        # firewall.sh, run as root before this, made the network and its rules; without them a runner would reach the LAN
        docker network inspect "$network" > /dev/null 2>&1 || { echo "no $network network: run firewall.sh" >&2; exit 1; }
        remove_offline || true
        trap stop EXIT INT TERM
        for ((n = 1; n <= slots; n++)); do slot "$n" & done
        wait
        ;;
    *)
        echo "unknown mode $1" >&2
        exit 2
        ;;
esac
