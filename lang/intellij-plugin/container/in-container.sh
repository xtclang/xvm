#!/usr/bin/env bash
# Runs inside the xvm-playbook container; playbook.sh starts it.
#   in-container.sh build                      sync /src into /work/xvm and run xdk:installDist and publishLocal
#   in-container.sh playbook <ids>|all [args]  sync, then run the features playbook for <ids>, or all, on Xvfb
#   in-container.sh vscode <ids>|all [args]    the same for VS Code's playbook
#   in-container.sh gradle <args...>           sync, then run ./gradlew <args> on Xvfb
# /src is the read-only exported checkout, /out receives the run reports, /work, /gradle and
# /home/playbook/.m2 are volumes. The playbook and gradle modes first run xdk:installDist and publishLocal when the
# XDK in the volumes was built from other sources than the checkout's, as playbook.sh's fingerprint of them says.
set -euo pipefail

# started as root, which owns the volumes: hand them to the playbook user, once, and run as it
if [ "$(id -u)" = 0 ]; then
    mkdir -p /work /gradle /out /home/playbook/.m2
    find /work /gradle /out /home/playbook/.m2 -xdev ! -user playbook -exec chown playbook:playbook {} + 2>/dev/null || true
    # where the system bus would listen, for the playbook user's stand-in started beside the display: the image has no
    # system bus configuration
    mkdir -p /run/dbus && chown playbook:playbook /run/dbus
    exec runuser -u playbook -- env HOME=/home/playbook GRADLE_USER_HOME=/gradle bash "$0" "$@"
fi

mode="${1:?mode}"
shift || true
# VS Code's playbook is a Gradle invocation
if [ "$mode" = vscode ]; then
    cases="${1:?case ids, or all}"
    shift
    mode=gradle
    [ "$cases" = all ] || set -- "-PcompilerPlaybookCases=$cases" "$@"
    set -- :lang:vscode-extension:testCompilerPlaybook "$@"
fi
: "${XTC_XDK_FINGERPRINT:?playbook.sh passes in the fingerprint of the sources of the XDK}"

mkdir -p /work/xvm /out
# keep build outputs, caches and the IDE Starter cache (under lang/intellij-plugin/build) between runs
rsync -a --delete \
    --exclude 'build/' --exclude '.gradle/' --exclude '.kotlin/' --exclude '.intellijPlatform/' \
    --exclude 'node_modules/' --exclude 'out/' \
    /src/ /work/xvm/
cd /work/xvm
# the VS Code builds which the VS Code extension's tests download, kept in a volume between runs
export XTC_VSCODE_TEST_CACHE=/gradle/vscode-test

# a slot's Gradle volume would keep the caches and wrapper of every Gradle version a run ever used, enough to fill the
# Podman machine's disk with versions that no checkout uses any more; keep only the checkout's wrapper version's
wrapper_version="$(sed -n 's/^distributionUrl=.*gradle-\([0-9][0-9.]*\)-\(bin\|all\)\.zip$/\1/p' gradle/wrapper/gradle-wrapper.properties)"
if [ -n "$wrapper_version" ]; then
    for stale in /gradle/caches/[0-9]*.[0-9]* /gradle/wrapper/dists/gradle-[0-9]*; do
        [ -e "$stale" ] || continue
        case "$stale" in
            /gradle/caches/"$wrapper_version" | /gradle/wrapper/dists/gradle-"$wrapper_version"-*) ;;
            *)
                echo "gradle: removing $stale, of a version this checkout does not use ($wrapper_version)"
                rm -rf "$stale"
                ;;
        esac
    done
    # and each IDE that a run tests with, unpacked in the workspace of the transform that unpacked it, 4.5 GB each: the
    # transform's key changes with the build's classpath, as when the build logic changes, so the same IDE is unpacked
    # again under a new key, and Gradle removes an unpack only once it has gone unused for a week. Five unpacks of one
    # IntelliJ filled the disk (#1119). Keep the newest unpack of each IDE build; a run that needs an older one unpacks it
    # again
    kept=" "
    while read -r _ build workspace; do
        if [[ "$kept" == *" $build "* ]]; then
            echo "gradle: removing $workspace, an older unpack of $build"
            rm -rf "$workspace"
        else
            kept+="$build "
        fi
    done < <(
        for ide in /gradle/caches/"$wrapper_version"/transforms/*/transformed/extracted; do
            [ -f "$ide/build.txt" ] && [ -f "$ide/product-info.json" ] || continue
            workspace="${ide%/transformed/extracted}"
            printf '%s %s %s\n' "$(stat -c %Y "$workspace")" "$(tr -d '[:space:]' < "$ide/build.txt")" "$workspace"
        done | sort -rn
    )
fi

# a run that unpacks an IDE needs 4.5 GB for that alone, so one that starts with less than 6 GiB free on the disk of the
# volumes would fail in the middle, as one did with 12 MB left (#1119): it stops here, with what holds the space
free="$(df -Pk /gradle | awk 'NR == 2 {print $4}')"
if [ "$free" -lt $((6 * 1048576)) ]; then
    echo "error: $((free / 1024)) MiB free on the disk of the playbook's volumes; a run needs 6 GiB. The largest:" >&2
    # what of them there is: du fails for a path that a fresh volume has not got yet
    du -sh /gradle/caches/* /gradle/vscode-test /work /home/playbook/.m2 2> /dev/null | sort -rh | head -12 >&2 || true
    echo "The slot's volumes are xvm-playbook-gradle, xvm-playbook-work and xvm-playbook-m2, with -sN in slot N," \
        "beside the engine's images (podman system df -v, or docker's); removing a slot's volume makes its next run" \
        "download or build what it held again" >&2
    exit 1
fi

# container-local Gradle settings: modest heaps for an 8 GiB VM, no file watching on overlay storage
cat > /gradle/gradle.properties <<'EOF'
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8
kotlin.daemon.jvmargs=-Xmx1g
org.gradle.workers.max=4
org.gradle.vfs.watch=false
org.gradle.console=plain
EOF
# Maven Central's artifacts from Google's mirror of it, as CI's builds take them: a run on a GitHub runner downloads
# all that its read-only dependency cache lacks
mkdir -p /gradle/init.d
cp gradle/maven-central-mirror.init.gradle /gradle/init.d/
if [ -n "${GRADLE_RO_DEP_CACHE:-}" ]; then
    echo "gradle: reading dependencies from the read-only cache in $GRADLE_RO_DEP_CACHE before downloading any"
fi

start_display() {
    export DISPLAY=:99
    rm -f /tmp/.X99-lock
    Xvfb :99 -screen 0 1920x1200x24 -nolisten tcp +extension RANDR > /out/xvfb.log 2>&1 &
    for _ in $(seq 1 50); do
        xdpyinfo > /dev/null 2>&1 && break
        sleep 0.2
    done
    # a session bus beside the display: without one, VS Code's Chromium logs an ERROR for every D-Bus call it would make
    # (the keyring, notifications, power), "Failed to connect to the bus", and IntelliJ looks for one too
    if command -v dbus-launch > /dev/null 2>&1; then
        eval "$(dbus-launch --sh-syntax)"
        export DBUS_SESSION_BUS_ADDRESS
    fi
    # and a bus where the system bus would be, as nothing provides one: Chromium asks it for logind's power inhibition,
    # which then fails once instead of every connection
    if [ -w /run/dbus ] && command -v dbus-daemon > /dev/null 2>&1; then
        dbus-daemon --session --address=unix:path=/run/dbus/system_bus_socket --fork > /dev/null 2>&1 || true
    fi
    if [ "${PLAYBOOK_WM:-openbox}" = "openbox" ]; then
        openbox > /out/openbox.log 2>&1 &
        sleep 1
    fi
    start_recording
}

# with XTC_RECORD_VIDEO=1, the whole display as a video, with the pointer, which a tour composes into its steps'
# clips: /out/screen.mp4, and /out/screen.start, the wall-clock time in epoch milliseconds that its first frame shows,
# the clock that tour.json's step times use; the run's reports get both
recorder=""
start_recording() {
    # /out outlives a run: a run that records nothing must not take an earlier run's screen for its own
    rm -f /out/screen.mp4 /out/screen.start
    [ "${XTC_RECORD_VIDEO:-}" = "1" ] || return 0
    date +%s%3N > /out/screen.start
    ffmpeg -nostdin -loglevel error -f x11grab -draw_mouse 1 -framerate 15 -video_size 1920x1200 -i :99 \
        -c:v libx264 -preset veryfast -crf 30 -pix_fmt yuv420p /out/screen.mp4 > /out/ffmpeg.log 2>&1 &
    recorder=$!
    export XTC_RECORDING_START_FILE=/out/screen.start
}

# ends the recording, which an interrupt lets ffmpeg finish as a playable file
stop_recording() {
    [ -n "$recorder" ] || return 0
    kill -INT "$recorder" 2> /dev/null || true
    wait "$recorder" 2> /dev/null || true
    recorder=""
}

# the XDK in the work and m2 volumes, which cases such as X303, X336 and X337 run and build with, and which neither
# playbook builds: its marker holds the fingerprint of the sources it was built from, which playbook.sh passes in as
# XTC_XDK_FINGERPRINT. A run that tests builds it first when the marker is missing or names other sources, or when
# the XDK changed after the marker was written, as a build of an older playbook.sh, which writes none, changes it
xdk_marker=/work/xvm/xdk/build/xdk-fingerprint
xdk_outputs=(/work/xvm/xdk/build/install/xdk /home/playbook/.m2/repository/org/xtclang/xdk
    /home/playbook/.m2/repository/org/xtclang/xtc-plugin)
build_xdk() {
    rm -f "$xdk_marker"
    ./gradlew xdk:installDist publishLocal "$@"
    echo "$XTC_XDK_FINGERPRINT" > "$xdk_marker"
}
ensure_xdk() {
    local built output reason=""
    built="$(cat "$xdk_marker" 2> /dev/null || true)"
    for output in "${xdk_outputs[@]}"; do
        [ -d "$output" ] || reason="the volumes have no $output"
    done
    if [ -z "$built" ]; then
        reason="the volumes have no XDK marked with the sources it was built from"
    elif [ "$built" != "$XTC_XDK_FINGERPRINT" ]; then
        reason="the volumes' XDK was built from other sources (${built:0:12}, these are ${XTC_XDK_FINGERPRINT:0:12})"
    elif [ -z "$reason" ] && [ -n "$(find "${xdk_outputs[@]}" -newer "$xdk_marker" -print -quit)" ]; then
        reason="the volumes' XDK changed after its marker was written (a build of an older playbook.sh writes none)"
    fi
    if [ -z "$reason" ]; then
        echo "xdk: not rebuilt, as the volumes' XDK was built from these sources (${XTC_XDK_FINGERPRINT:0:12})"
        return 0
    fi
    echo "xdk: rebuilding, as $reason"
    build_xdk
}

reports=/work/xvm/lang/intellij-plugin/build/reports/compiler-playbook

# the runs the work volume already has, from earlier containers, which copy_runs leaves alone
earlier="$(mktemp)"
find "$reports" -maxdepth 1 -name 'run-*' -exec basename {} \; > "$earlier" 2>/dev/null || true

# the VS Code extension's reports in the work volume, one directory per kind (its suite, playbook, tour, ...), each
# with a run-* directory per run: the volume is the slot's, so it also keeps other checkouts' runs, which
# copy_vscode_runs leaves out, as it leaves out the runs that were there before this container
vscode_reports=/work/xvm/lang/vscode-extension/build/reports
vscode_earlier="$(mktemp)"
find "$vscode_reports" -mindepth 2 -maxdepth 2 -type d -name 'run-*' 2>/dev/null | sed "s|^$vscode_reports/||" \
    > "$vscode_earlier" || true

copy_runs() {
    [ -d "$reports" ] || return 0
    mkdir -p /out/runs
    local copied=false
    # copy each run directory of this container with a results.json (payload only, not the IDE cache)
    for dir in "$reports"/run-*; do
        [ -f "$dir/results.json" ] || continue
        local name
        name="$(basename "$dir")"
        if ! grep -qx "$name" "$earlier" && [ ! -f "/out/runs/$name/results.json" ]; then
            # into a directory that the retention passes over, renamed once it is whole: a run of this checkout in
            # another slot may prune /out/runs meanwhile, and must not take a run copied in part for a whole one
            local staged="/out/runs/.copying-$name"
            rm -rf "$staged"
            mkdir -p "$staged"
            rsync -a "$dir/" "$staged/"
            if [ -f /out/screen.mp4 ]; then
                cp /out/screen.mp4 /out/screen.start "$staged/"
            fi
            local ide="$reports/out/ide-tests/tests"
            # Starter 262 keeps the IDE's log in the run's folder, Starter 263 in a folder of the test below it
            for folder in "$ide"/*/"XtcCompilerPlaybook-$name"; do
                [ -d "$folder" ] || continue
                find "$folder" -maxdepth 3 -type d -name log -print0 | while IFS= read -r -d '' logs; do
                    rsync -a --exclude 'indexing-diagnostic/' "$logs/" "$staged/ide-log/"
                done
            done
            # the run's own IDE folder, its config, system and logs, once its logs are copied: about 240 MB a run,
            # which filled the machine's disk; the IDE build cache beside them stays
            for folder in "$ide"/*/"XtcCompilerPlaybook-$name"; do
                [ -d "$folder" ] && rm -rf "$folder"
            done
            rm -rf "/out/runs/$name"
            mv "$staged" "/out/runs/$name"
            echo "copied $name"
            copied=true
        fi
    done
    # the copies, in the checkout's reports, get the report retention of a native run (PruneTestReportsTask): their
    # traces compressed, and those of older passing runs and the payloads of old runs dropped, but not the newest failures'
    if [ "$copied" = true ]; then
        ./gradlew -q :lang:intellij-plugin:pruneCompilerPlaybookReports -PincludeBuildLang=true \
            -PincludeBuildAttachLang=true -PplaybookReports=/out/runs || echo "pruning the copied runs failed"
    fi
}

# copies the VS Code runs that this container made into /out/vscode-reports, with their kind's shared files, such as
# latest-run.txt, which then name this container's newest run of that kind; a kind it made no run of is left alone
copy_vscode_runs() {
    [ -d "$vscode_reports" ] || return 0
    local dir kind name
    for dir in "$vscode_reports"/*/run-*/; do
        [ -d "$dir" ] || continue
        dir="${dir%/}"
        name="$(basename "$dir")"
        kind="$(basename "$(dirname "$dir")")"
        grep -qxF "$kind/$name" "$vscode_earlier" && continue
        mkdir -p "/out/vscode-reports/$kind"
        rsync -a "$dir/" "/out/vscode-reports/$kind/$name/"
        find "$vscode_reports/$kind" -maxdepth 1 -type f -exec cp -p {} "/out/vscode-reports/$kind/" \;
        echo "copied VS Code $kind/$name"
    done
}

case "$mode" in
    build)
        echo "xdk: building, as the build mode asks (${XTC_XDK_FINGERPRINT:0:12})"
        build_xdk "$@"
        ;;
    playbook)
        cases="${1:?case ids, or all}"
        shift || true
        # all cases is the playbook's default, without a selection
        selection=()
        [ "$cases" = "all" ] || selection=("-PintellijPlaybookCases=$cases")
        ensure_xdk
        start_display
        status=0
        ./gradlew :lang:intellij-plugin:testCompilerPlaybook \
            -PincludeBuildLang=true -PincludeBuildAttachLang=true \
            --tests '*CompilerPlaybookTest.compilerPlaybook' \
            "${selection[@]}" "$@" || status=$?
        stop_recording
        copy_runs
        exit "$status"
        ;;
    gradle)
        ensure_xdk
        start_display
        status=0
        # the lang build flags, as the header says, so that :lang:* tasks resolve; passing them again is harmless
        ./gradlew -PincludeBuildLang=true -PincludeBuildAttachLang=true "$@" || status=$?
        stop_recording
        copy_runs
        copy_vscode_runs
        # the screen of a recorded VS Code tour, whose tour.json names this recording by its start: into its run's
        # directory, where the composer cuts the steps' clips from it
        if [ -f /out/screen.mp4 ] && [ -d /out/vscode-reports/vscode-tour ]; then
            recorded=$(cat /out/screen.start)
            for run in /out/vscode-reports/vscode-tour/run-*/; do
                if [ -f "$run/tour.json" ] && grep -q '"file": "screen.mp4"' "$run/tour.json" \
                    && grep -q "\"start\": $recorded," "$run/tour.json"; then
                    cp /out/screen.mp4 /out/screen.start "$run"
                fi
            done
        fi
        exit "$status"
        ;;
    *)
        echo "unknown mode $mode" >&2
        exit 2
        ;;
esac
