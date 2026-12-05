#!/usr/bin/env python3
"""
Refresh the commit table in pr-body.md from the series branch: each row's commit label links to that
commit's diff in the pull request, and its Files and Lines columns are recounted from git.

Every rebase or force-push of the series changes all its hashes, so run this after each one, then
publish the body:

    python3 doc/errs/prs/link-commits.py [--branch origin/lagergren/lsp-pr-series] [--base origin/master] [--pr 838]
    gh pr edit 838 --repo xtclang/xvm --body-file doc/errs/prs/pr-body.md

Row N is the series' Nth commit, oldest first; a row without a commit, or a commit without a row, is an error,
so the table and the branch can't drift apart unnoticed.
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


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def commits(base, branch):
    """The series' commits, oldest first: the table's row N is the Nth."""
    return git("log", "--reverse", "--format=%H", f"{base}..{branch}").split()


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
        index = int(row["num"]) - 1
        if index >= len(shas):
            sys.exit(f"the table's row {row['num']} has no commit: {args.branch} has {len(shas)}")
        sha = shas[index]
        seen.add(sha)
        files, lines = counts(sha)
        link = f"[`{sha[:10]}`](https://github.com/{REPO}/pull/{args.pr}/commits/{sha})"
        out.append(f"| {row['num']} | {link} | {row['what']} | {files} | {lines} | {row['review']} |")
    missing = [sha[:10] for sha in shas if sha not in seen]
    if missing:
        sys.exit(f"commits without a row in the table: {', '.join(missing)}")
    BODY.write_text("\n".join(out) + "\n")
    print(f"linked {len(seen)} commits of {args.branch} to #{args.pr}")


if __name__ == "__main__":
    main()
