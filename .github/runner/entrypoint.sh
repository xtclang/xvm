#!/usr/bin/env bash
# Registers an ephemeral runner with the registration token that runners.sh passes in, and runs it: it takes one job,
# GitHub then removes its registration, and the container ends. The token is good for one registration within an hour.
set -euo pipefail
: "${RUNNER_TOKEN:?a registration token from runners.sh}"
: "${RUNNER_NAME:?the runner name}"
: "${RUNNER_URL:?the repository, https://github.com/<owner>/<repo>}"
: "${RUNNER_LABELS:?the runner labels}"

# the slot's Gradle home keeps caches between jobs, but no job's settings: in-container.sh writes a gradle.properties
# for the playbook's heaps there, which would override the next job's own
rm -f /gradle/gradle.properties

cd /home/playbook/actions-runner
# config.sh reads an option from ACTIONS_RUNNER_INPUT_<OPTION> too: the token in its environment, which only its own
# user and root can read, not on a command line that ps shows to every user of the machine
ACTIONS_RUNNER_INPUT_TOKEN="$RUNNER_TOKEN" ./config.sh --unattended --ephemeral --disableupdate --replace \
    --url "$RUNNER_URL" --name "$RUNNER_NAME" --labels "$RUNNER_LABELS" --work /home/playbook/_work
unset RUNNER_TOKEN
exec ./run.sh
