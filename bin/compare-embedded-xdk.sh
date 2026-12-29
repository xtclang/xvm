#!/bin/bash

# A test script, run by hand: it checks that the Gradle plugin's EMBEDDED compiles write what ATTACHED compiles write.
# Nothing in the build or in CI runs it.
#
# It compiles the XDK's libraries ATTACHED, then EMBEDDED, and compares their module files byte for byte. It reruns
# every compileXtc task of the XDK twice, which takes a minute or two; the plugin's EmbeddedByteIdentityTest checks the
# same in CI, on a small project.
#
# Usage, from the repository's root: bin/compare-embedded-xdk.sh [extra Gradle arguments]

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

TASKS=()
for project in javatools-bridge lib-aggregate lib-cli lib-collections lib-convert lib-crypto lib-ecstasy lib-json \
               lib-jsondb lib-metrics lib-net lib-oodb lib-runner lib-sec lib-web lib-webauth lib-webcli lib-xenia \
               lib-xml lib-xunit-db lib-xunit-engine lib-xunit; do
    TASKS+=(":xdk:${project}:compileXtc" --rerun)
done

ATTACHED_DIR="$(mktemp -d)"
trap 'rm -rf "$ATTACHED_DIR"' EXIT

modules() {
    ls lib_*/build/xtc/main/lib/*.xtc javatools_bridge/build/xtc/main/lib/*.xtc
}

echo "Compiling the XDK's libraries ATTACHED..."
./gradlew "${TASKS[@]}" -PxtcDefaultExecutionMode=ATTACHED --no-build-cache "$@"
for file in $(modules); do
    mkdir -p "$ATTACHED_DIR/$(dirname "$file")"
    cp "$file" "$ATTACHED_DIR/$file"
done
# each file is compared only once the EMBEDDED build has written it again: one that it failed to write would otherwise
# still hold the ATTACHED build's bytes, and compare equal
rm -f $(modules)

echo "Compiling the XDK's libraries EMBEDDED..."
EMBEDDED_LOG="$ATTACHED_DIR/embedded.log"
./gradlew "${TASKS[@]}" -PxtcDefaultExecutionMode=EMBEDDED --no-build-cache "$@" 2>&1 | tee "$EMBEDDED_LOG"
# a compile that ran ATTACHED instead, as an older Java or a small heap of the daemon makes it, would compare
# ATTACHED with itself
if grep -q "run ATTACHED instead" "$EMBEDDED_LOG"; then
    echo "Some EMBEDDED compiles ran ATTACHED instead, so the comparison would prove nothing"
    exit 1
fi

total=0
different=0
for file in $(cd "$ATTACHED_DIR" && find . -name '*.xtc' | sed 's|^\./||' | sort); do
    total=$((total + 1))
    if ! cmp -s "$ATTACHED_DIR/$file" "$file"; then
        echo "DIFFERENT: $file"
        different=$((different + 1))
    fi
done
if [ "$(modules | wc -l)" -ne "$total" ]; then
    echo "The two builds wrote different sets of module files"
    exit 1
fi
if [ "$different" -ne 0 ]; then
    echo "$different of $total module files differ"
    exit 1
fi
echo "All $total module files are byte-identical"
