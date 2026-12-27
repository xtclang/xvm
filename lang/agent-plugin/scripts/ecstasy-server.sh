#!/usr/bin/env bash
#
# Starts the Ecstasy language server for a coding agent, Claude Code or Codex, over standard input and output:
#
#   ecstasy-server.sh <data folder> [--mcp [<folder>]]
#
# as a language server, or with --mcp as an MCP server over the folder, or over the working directory. It needs Java 25 or
# later, and the server's jar, which it downloads into the data folder once: the release of the plugin's own version.
# ECSTASY_SERVER_JAR names another jar, such as one built from a checkout, and nothing is then downloaded. ECSTASY_TOOLS
# names the groups of tools that are on in the MCP server, such as explore,debug, or none; without it, its default ones are.
#
# Standard output is the protocol's, so whatever this script says goes to standard error.

set -euo pipefail

fail() {
    echo "Ecstasy: $*" >&2
    exit 1
}

# whether the java at $1 is version 25 or later
runs_server() {
    local version
    version=$("$1" -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.specification\.version = //p') || return 1
    [[ $version =~ ^[0-9]+$ ]] && ((version >= 25))
}

find_java() {
    local java home
    home=$(/usr/libexec/java_home -v 25+ 2>/dev/null) || home=
    for java in "${JAVA_HOME:+$JAVA_HOME/bin/java}" "$(command -v java || true)" "${home:+$home/bin/java}"; do
        if [[ -x $java ]] && runs_server "$java"; then
            echo "$java"
            return
        fi
    done
    fail "the server needs Java 25 or later, which neither JAVA_HOME nor the path has. Install it, and restart your agent."
}

# the checksum of the file $1, with what the system has
sha256() {
    if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d ' ' -f 1
}

# downloads $1 to $2, from where an earlier start left off, unless that got all of it, with the checksum $3
fetch() {
    [[ -f $2 && $(sha256 "$2") == "$3" ]] || curl -fsSL -C - -o "$2" "$1"
}

# downloads the jar of the plugin's version to $1; one that is cut short goes on from there at the next start
download() {
    local jar=$1 url=$2 part="$1.$mode.part" expected
    echo "Ecstasy: downloading $url" >&2
    mkdir -p "$(dirname "$jar")"
    if ! expected=$(curl -fsSL "$url.sha256" | cut -d ' ' -f 1) || ! fetch "$url" "$part" "$expected"; then
        fail "the server's jar could not be downloaded from $url. ECSTASY_SERVER_JAR can name one that you have."
    fi
    if [[ $(sha256 "$part") != "$expected" ]]; then
        rm -f "$part"
        fail "the jar downloaded from $url does not have the checksum that the release gives. Restart your agent to try again."
    fi
    mv -f "$part" "$jar"
}

data=$1
shift
mode=${1:-lsp}
mode=${mode#--}

java=$(find_java)
jar=${ECSTASY_SERVER_JAR:-}
if [[ -z $jar ]]; then
    plugin=$(dirname "${BASH_SOURCE[0]}")/../.claude-plugin/plugin.json
    version=$(sed -n 's/^ *"version": "\(.*\)",$/\1/p' "$plugin")
    jar=$data/lsp-server-$version-all.jar
    [[ -f $jar ]] || download "$jar" "https://github.com/xtclang/xvm/releases/download/v$version/lsp-server-$version-all.jar"
elif [[ ! -f $jar ]]; then
    fail "ECSTASY_SERVER_JAR names no file: $jar"
fi
if [[ $mode == mcp && -n ${ECSTASY_TOOLS:-} ]]; then
    shift
    set -- --mcp "--tools=$ECSTASY_TOOLS" "$@"
fi
exec "$java" -jar "$jar" "$@"
