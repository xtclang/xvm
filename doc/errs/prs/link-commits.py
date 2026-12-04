#!/usr/bin/env python3
"""
Refresh the commit table in pr-body.md from the series branch: each row's commit label links to that
commit's diff in the pull request, and its Files and Lines columns are recounted from git.

Every rebase or force-push of the series changes all its hashes, so run this after each one, then
publish the body:

    python3 doc/errs/prs/link-commits.py [--branch origin/lagergren/lsp-pr-series] [--base origin/master] [--pr 838]
    gh pr edit 838 --repo xtclang/xvm --body-file doc/errs/prs/pr-body.md

A row is matched to its commit by the label its subject starts with ("X1a:", "Lang:"); a row without
a matching commit, or a labeled commit without a row, is an error, so the table and the branch can't
drift apart unnoticed. The review's later changes, in commits of their own on top of the labeled
ones, have no label and no row.
"""

import argparse
import pathlib
import re
import subprocess
import sys

REPO = "xtclang/xvm"
BODY = pathlib.Path(__file__).with_name("pr-body.md")
HEADER = "| # | Commit | What it holds |"
ROW = re.compile(r"^\| (?P<num>\d+) \| (?P<commit>[^|]+?) \| (?P<what>[^|]+?) \| (?P<files>[^|]+?) \| (?P<lines>[^|]+?) \| (?P<review>[^|]+?) \|$")
LABEL = re.compile(r"\[?(?P<label>[A-Za-z0-9]+)\]?")
LABELED = re.compile(r"(?P<label>X\d+[a-z]?|Lang): ")


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def commits(base, branch):
    found = {}
    for line in git("log", "--reverse", "--format=%H %s", f"{base}..{branch}").splitlines():
        sha, subject = line.split(" ", 1)
        labeled = LABELED.match(subject)
        if not labeled:
            continue
        label = labeled["label"]
        if label in found:
            sys.exit(f"two commits are labeled {label}")
        found[label] = sha
    return found


def counts(sha):
    files = added = deleted = 0
    for line in git("diff", "--numstat", f"{sha}~1", sha).splitlines():
        a, d, _ = line.split("\t", 2)
        files += 1
        added += int(a) if a != "-" else 0
        deleted += int(d) if d != "-" else 0
    return f"{files:,}", f"+{added:,} −{deleted:,}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--branch", default="origin/lagergren/lsp-pr-series")
    parser.add_argument("--base", default="origin/master")
    parser.add_argument("--pr", default="838")
    args = parser.parse_args()

    shas = commits(args.base, args.branch)
    seen = set()
    out = []
    in_table = False
    for line in BODY.read_text().splitlines():
        if line.startswith(HEADER):
            in_table = True
        elif in_table and not line.startswith("|"):
            in_table = False
        row = ROW.match(line) if in_table else None
        if not row:
            out.append(line)
            continue
        name = LABEL.fullmatch(row["commit"].split("](")[0].strip())["label"]
        if name not in shas:
            sys.exit(f"the table's row {row['num']} names {name}, which no commit of {args.branch} is labeled")
        seen.add(name)
        files, lines = counts(shas[name])
        link = f"[{name}](https://github.com/{REPO}/pull/{args.pr}/commits/{shas[name]})"
        out.append(f"| {row['num']} | {link} | {row['what']} | {files} | {lines} | {row['review']} |")
    missing = [name for name in shas if name not in seen]
    if missing:
        sys.exit(f"commits without a row in the table: {', '.join(missing)}")
    BODY.write_text("\n".join(out) + "\n")
    print(f"linked {len(seen)} commits of {args.branch} to #{args.pr}")


if __name__ == "__main__":
    main()
