#!/usr/bin/env python3
"""Decide which CI work a change needs, and fingerprint the inputs of each lang check.

A change that touches only documentation needs no build or tests, unless the documentation is in a
build's output: markdown under a src/main/resources tree, such as the XDK distribution's READMEs,
is packaged, and the documents that the MCP server's xtc_docs serves are in its jar. Otherwise CI
runs four kinds of lang checks, each only when the change touches what it reads:
  core      tree-sitter native libraries; LSP adapter and DSL tests
  mcp       the tests of the LSP server's MCP server and its tools
  intellij  the main build with the lang composite attached, and the IntelliJ Plugin Verifier
  vscode    the VS Code extension's headless tests and VSIX

Files fall into these groups (a file belongs to the first group that matches it):
  intellij  the IntelliJ plugin, and the file it syncs from javatools
  vscode    the VS Code extension, and the logo its icons are made from
  docs      documentation, which changes no build output that a check tests: markdown anywhere and
            the rest of the doc/ tree, the README and license that the VSIX bundles among them, but
            not what xtc_docs serves, which is mcp's
  mcp       the LSP server's MCP server and its tools, and their tests, which no other lang code uses,
            and the documents that its xtc_docs serves, which the server's jar carries
  build     everything else the lang build reads: the rest of lang/, the build-logic it includes,
            the Gradle wrapper and the root build configuration
  compiler  compiler, XDK and Gradle plugin inputs exercised by the compiler LSP consumer, with the
            libraries that it runs programs and tests with
  libraries the other XDK libraries, which each editor's package holds
Version catalog entries belong to the group whose sources use them (resolved through version.ref),
so an entry only one plugin's build uses affects only that plugin.

A build change needs every check but the MCP tests, a compiler change only the core checks, a plugin
change only that plugin's checks, and an MCP change only the MCP tests: they also read the rest of
the server, but a change to that leaves them to the nightly. A change to the other libraries or to
manualTests needs none: few of the core checks' tests read them, and the nightly runs every test.
Each check's fingerprint hashes the groups it reads, so a pull request push that leaves them
unchanged (a rebase, a commit elsewhere) can skip a check that passed.

An editor's package changes with its own sources, the build, and the compiler and the libraries, which
the LSP server in each package bundles; a test source changes no package. The nightly
publishes an editor's snapshot only when its package changed since the last nightly that published.

The Gradle plugin's slow tests (plugin/build.gradle.kts) run for a pull request only when it changes what they test:
the plugin, or the build that sets which of them run.

Usage: ci-changes.py BASE [HEAD]
Prints GitHub step outputs (key=value lines): docs-only, plugin, lang, core, mcp, intellij, vscode, reason,
core-fingerprint, mcp-fingerprint, intellij-fingerprint, vscode-fingerprint, and intellij-package,
vscode-package.
When BASE is empty or not a commit, everything is needed and every package changed.
"""

import hashlib
import json
import re
import subprocess
import sys
import tomllib

GROUPS = (
    # The logo in the doc tree that the VS Code extension's icons are generated from.
    ("vscode", (
        "doc/logo/x.jpg",
    )),
    # The user guide's pages that lsp-server's build leaves out of the jar, before those that it copies.
    ("docs", (
        "lang/doc/user-guide/README.md",
        "lang/doc/user-guide/shortcuts.md",
    )),
    # The documents that the MCP server's xtc_docs serves (DocsTool.kt's TOPICS), which lsp-server's build copies into its jar.
    ("mcp", (
        "doc/x.md",
        "doc/bnf.x",
        "doc/xtc-cli.md",
        "doc/llm/ecstasy-skill.md",
        "lang/doc/user-guide/*.md",
    )),
    ("docs", (
        "**.md",
        "doc/**",
    )),
    ("intellij", (
        "lang/intellij-plugin/**",
        "javatools/src/main/java/org/xvm/tool/XtcProjectCreator.java",
    )),
    ("vscode", (
        "lang/vscode-extension/**",
    )),
    ("mcp", (
        "lang/lsp-server/src/main/kotlin/org/xvm/lsp/mcp/**",
        "lang/lsp-server/src/test/kotlin/org/xvm/lsp/mcp/**",
    )),
    ("build", (
        "lang/**",
        "build-logic/**",
        ".github/workflows/commit.yml",
        ".github/scripts/ci-changes.py",
        "gradlew",
        "gradlew.bat",
        "gradle/wrapper/**",
        "gradle/gradle-daemon-jvm.properties",
        "settings.gradle.kts",
        "build.gradle.kts",
        "gradle.properties",
        "version.properties",
    )),
    ("compiler", (
        "javatools/**",
        "javatools_utils/**",
        "javatools_bridge/**",
        "javatools_turtle/**",
        # the libraries that the server's tests read (ecstasy) or that it runs programs and tests with
        "lib_ecstasy/**",
        "lib_runner/**",
        "lib_xunit/**",
        "lib_xunit_engine/**",
        "xdk/**",
        "plugin/**",
    )),
    ("libraries", (
        "lib_*/**",
    )),
)
# Documentation that a build packages, so that a change to it needs a build: the XDK's READMEs, for one.
PACKAGED_DOCS = ("**/src/main/resources/**",)
# What a pull request changes to need the Gradle plugin's slow tests.
PLUGIN = (
    "plugin/**",
    "build-logic/**",
    "gradle/**",
    "gradle.properties",
    "version.properties",
    "xdk.properties",
    "build.gradle.kts",
    "settings.gradle.kts",
    "javatools_utils/src/testFixtures/**",
    ".github/workflows/commit.yml",
    ".github/scripts/ci-changes.py",
)
# Where each group's sources refer to version catalog entries.
CATALOG = "gradle/libs.versions.toml"
CATALOG_USERS = {
    "intellij": ("lang/intellij-plugin",),
    "vscode": ("lang/vscode-extension",),
    "compiler": ("javatools", "javatools_utils", "javatools_bridge", "javatools_turtle", "plugin", "xdk"),
    "build": ("lang", ":(exclude)lang/intellij-plugin", ":(exclude)lang/vscode-extension",
              "build-logic/settings-plugins", "build-logic/common-plugins"),
}
NEEDS = {"build": ("core", "intellij", "vscode"), "compiler": ("core",), "libraries": (), "intellij": ("intellij",), "vscode": ("vscode",),
         "mcp": ("mcp",), "docs": ()}
READS = {"core": ("build", "compiler"), "mcp": ("mcp", "build", "compiler"), "intellij": ("build", "intellij"),
         "vscode": ("build", "vscode")}
# The groups that each editor's package is built from: the LSP server in it holds the MCP server, and bundles javatools and
# the libraries.
PACKAGES = {"intellij": ("mcp", "build", "intellij", "compiler", "libraries"),
            "vscode": ("mcp", "build", "vscode", "compiler", "libraries")}
# Build sources only: docs under lang/ show catalog accessors in examples.
SOURCES = ("**/*.kts", "**/*.kt", "**/*.gradle", "**/*.java")
ACCESSOR = r'libs\.[A-Za-z0-9_.]+|find(Library|Version|Plugin|Bundle)\("[^"]+"\)'
FIND_SECTIONS = {"Library": "libraries", "Version": "versions", "Plugin": "plugins", "Bundle": "bundles"}


def glob_regex(pattern):
    """'**' matches across directories, '*' within one."""
    parts = re.split(r"(\*\*|\*)", pattern)
    return re.compile("".join({"**": ".*", "*": "[^/]*"}.get(p, re.escape(p)) for p in parts) + r"\Z")


MATCHERS = [(group, [glob_regex(p) for p in patterns]) for group, patterns in GROUPS]
PACKAGED_DOCS_MATCHERS = [glob_regex(p) for p in PACKAGED_DOCS]
PLUGIN_MATCHERS = [glob_regex(p) for p in PLUGIN]


def group_of(path):
    return next((group for group, regexes in MATCHERS if any(r.match(path) for r in regexes)), None)


def is_unpackaged_doc(path):
    return group_of(path) == "docs" and not any(r.match(path) for r in PACKAGED_DOCS_MATCHERS)


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def is_commit(rev):
    return bool(rev) and subprocess.run(["git", "cat-file", "-e", f"{rev}^{{commit}}"], capture_output=True).returncode == 0


def catalog_references(head, paths):
    """(section, alias parts) for each catalog accessor in the build sources under paths."""
    pathspecs = [path if path.startswith(":(exclude)") else f":(glob){path}/{source}"
                 for path in paths for source in (("",) if path.startswith(":(exclude)") else SOURCES)]
    found = subprocess.run(["git", "grep", "-ohE", ACCESSOR, head, "--", *pathspecs],
                           capture_output=True, text=True).stdout
    for token in set(found.split()):
        if match := re.fullmatch(r'find(Library|Version|Plugin|Bundle)\("([^"]+)"\)', token):
            yield FIND_SECTIONS[match[1]], re.split(r"[-_.]", match[2])
        else:
            parts = token.split(".")[1:]
            if parts and parts[0] in ("versions", "plugins", "bundles"):
                yield parts[0], parts[1:]
            else:
                yield "libraries", parts


def catalog_entries(rev, references):
    """The catalog entries the references resolve to at rev, as sorted 'section.alias = value' lines."""
    try:
        catalog = tomllib.loads(git("show", f"{rev}:{CATALOG}"))
    except subprocess.CalledProcessError:
        return []
    entries = {}

    def add(section, alias):
        if f"{section}.{alias}" in entries:
            return
        value = catalog[section][alias]
        entries[f"{section}.{alias}"] = value
        if section == "bundles":
            for library in value:
                add("libraries", library)
        elif isinstance(value, dict) and isinstance(value.get("version"), dict) and "ref" in value["version"]:
            add("versions", value["version"]["ref"])

    for section, parts in references:
        # An accessor names an alias, possibly followed by a member such as `.get`: take the longest
        # prefix that is an alias. Gradle maps '-', '_' and '.' in aliases alike to '.'.
        aliases = {tuple(re.split(r"[-_.]", alias)): alias for alias in catalog.get(section, {})}
        alias = next((aliases[tuple(parts[:n])] for n in range(len(parts), 0, -1) if tuple(parts[:n]) in aliases), None)
        if alias is not None:
            add(section, alias)
    return [f"{key} = {json.dumps(value, sort_keys=True)}" for key, value in sorted(entries.items())]


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else ""
    head = sys.argv[2] if len(sys.argv) > 2 else "HEAD"
    references = {group: list(catalog_references(head, paths)) for group, paths in CATALOG_USERS.items()}

    if is_commit(base):
        changed = {}
        paths = git("diff", "--name-only", "--no-renames", base, head).splitlines()
        docs_only = bool(paths) and all(is_unpackaged_doc(path) for path in paths)
        plugin = any(r.match(path) for path in paths if group_of(path) != "docs" for r in PLUGIN_MATCHERS)
        # no package holds a test source
        packed = {group_of(path) for path in paths if "/src/test/" not in path}
        for path in paths:
            if group := group_of(path):
                changed[group] = changed.get(group, 0) + 1
        for group, group_references in references.items():
            if catalog_entries(base, group_references) != catalog_entries(head, group_references):
                changed[group] = changed.get(group, 0) + 1
                packed.add(group)
        groups = sorted(changed)
        reason = ", ".join(f"{group} ({count})" for group, count in sorted(changed.items()) if NEEDS[group])
        reason = f"changed lang input groups: {reason}" if reason else "nothing that needs a lang check changed"
    else:
        docs_only = False
        plugin = True
        groups = [group for group, _ in GROUPS]
        packed = set(groups)
        reason = f"comparison base '{base}' unavailable: treating every lang input as changed"
    needed = {check for group in groups for check in NEEDS[group]}

    inputs = {group: [] for group, _ in GROUPS}
    for line in git("ls-tree", "-r", "--full-tree", head).splitlines():
        meta, path = line.split("\t", 1)
        if group := group_of(path):
            inputs[group].append(f"{meta.split()[2]} {path}")
    for group, group_references in references.items():
        inputs[group] += catalog_entries(head, group_references)

    print(f"docs-only={'true' if docs_only else 'false'}")
    print(f"plugin={'true' if plugin else 'false'}")
    print(f"lang={'true' if needed else 'false'}")
    for check in READS:
        print(f"{check}={'true' if check in needed else 'false'}")
    print(f"reason={reason}")
    for check, groups_read in READS.items():
        text = "\n".join(line for group in groups_read for line in sorted(inputs[group]))
        print(f"{check}-fingerprint={hashlib.sha256(text.encode()).hexdigest()[:16]}")
    for editor, groups_built in PACKAGES.items():
        print(f"{editor}-package={'true' if any(group in packed for group in groups_built) else 'false'}")


if __name__ == "__main__":
    main()
