#!/usr/bin/env bash
# The xvm-runners network of runners.sh's containers, from which they reach the internet but neither this machine nor a
# private network (the LAN, Docker's other bridges, link-local and cloud metadata addresses), nor each other. Run as root
# before the runners start, as xvm-runners.service does; each rule is added once. Docker leaves DOCKER-USER's rules
# alone when it restarts; a reboot clears them, and the service's next start adds them again.
set -euo pipefail
network=xvm-runners
bridge=br-xvm-runners
subnet="${XVM_RUNNER_SUBNET:-172.31.250.0/24}"

if ! docker network inspect "$network" > /dev/null 2>&1; then
    docker network create --driver bridge --subnet "$subnet" \
        -o "com.docker.network.bridge.name=$bridge" -o com.docker.network.bridge.enable_icc=false "$network"
fi
if ! iptables -n -L DOCKER-USER > /dev/null 2>&1; then
    echo "no DOCKER-USER chain: the runners need Docker's iptables firewall backend" >&2
    exit 1
fi
rule() { iptables -C "$@" 2> /dev/null || iptables -I "$@"; }
# what a container sends out through its bridge, to any private address
for destination in 10.0.0.0/8 172.16.0.0/12 192.168.0.0/16 169.254.0.0/16 100.64.0.0/10; do
    rule DOCKER-USER -i "$bridge" -d "$destination" -j REJECT
done
# and this machine itself, which a container reaches through its bridge's own address, past DOCKER-USER
rule INPUT -i "$bridge" -j REJECT
