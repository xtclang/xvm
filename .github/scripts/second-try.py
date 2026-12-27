#!/usr/bin/env python3
"""Runs a nightly's tests, and what fails once more from a fresh start: only what fails twice fails the job.

    second-try.py gradle <name> <command> [<argument>...]
    second-try.py playbook <name> <reports> <command> [<argument>...]

gradle runs the command again as it is: what passed is up to date, and a failed test task runs all of its tests in new
JVMs. A download that failed gets its second try the same way.

playbook runs the command with {cases} replaced by $CASES, or all, and then, in a new editor, by the cases that have not
passed: the failed one, and those that the failure kept from running. It ends once every case has passed, one has failed twice, or
more than MOST_FLAKY have failed. <reports> is the directory in which each run leaves run-*/results.json.

What failed and then passed is no pass to forget: it is listed in <name>.md in $RUNNER_TEMP/second-try, with a warning in
the log and in the job's summary, and a failed test's JUnit XML is kept beside it. nightly.yml collects the lists in one
issue.
"""
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ElementTree

MOST_FLAKY = 3  # different cases in one playbook: more is a broken build or editor, which another round won't mend
WHOLE_RUN = "the run itself, outside its tests"
# outside the checkout, which a new file would leave dirty, and so the second build's version another than the first's
OUT = pathlib.Path(os.environ.get("RUNNER_TEMP", tempfile.gettempdir())) / "second-try"


def run(command):
    print("second-try: running", " ".join(command), flush=True)
    return subprocess.run(command).returncode


def failed_tests(name, since):
    """The tests that the JUnit XML written after [since] has as failed, each with its message, keeping that XML."""
    failed = {}
    for file in sorted(pathlib.Path("lang").glob("*/build/test-results/**/*.xml")):
        if file.stat().st_mtime < since:
            continue
        for case in ElementTree.parse(file).getroot().iter("testcase"):
            problem = case.find("failure") if case.find("failure") is not None else case.find("error")
            if problem is not None:
                message = problem.get("message") or problem.text or ""
                failed[f"{case.get('classname')}: {case.get('name')}"] = message
                kept = OUT / name
                kept.mkdir(parents=True, exist_ok=True)
                shutil.copy2(file, kept)
    return failed


def gradle(name, command):
    since = time.time() - 1  # a file system may keep times by the second
    if run(command) == 0:
        return {}, 0
    failed = failed_tests(name, since) or {WHOLE_RUN: "see the log above"}
    print(f"second-try: failed once, so running it again: {', '.join(failed)}", flush=True)
    return failed, run(command)


def playbook_results(reports, earlier, cases):
    """The newest run's cases that failed, with why, and those left to run of the [cases] it was given, a selection or all,
    or nothing when the run, any but [earlier], left no results."""
    runs = [file for file in reports.glob("run-*/results.json") if file.parent.name not in earlier]
    if not runs:
        return {}, []
    results = json.loads(max(runs, key=lambda file: file.stat().st_mtime).read_text())["cases"]
    failed = {case["id"]: case.get("error") or "" for case in results if case["status"] == "failed"}
    left = [case["id"] for case in results if case["status"] in ("failed", "not-run")]
    # IntelliJ's results have the cases outside the selection as not run too, and START, the editor's own start, which no
    # selection names
    selected = left if cases == "all" else cases.split(",")
    left = [case for case in left if case in selected and not case.startswith("START")]
    return failed, left


def playbook(name, reports, command):
    failed, cases = {}, os.environ.get("CASES", "all")
    while True:
        earlier = {directory.name for directory in reports.glob("run-*")}
        status = run([argument.replace("{cases}", cases) for argument in command])
        if status == 0:
            return failed, 0
        now, left = playbook_results(reports, earlier, cases)
        now = now or {WHOLE_RUN: "see the log above"}
        twice = sorted(failed.keys() & now.keys())
        failed = now | failed
        if twice or len(failed) > MOST_FLAKY:
            why = f"failed twice: {', '.join(twice)}" if twice else f"{len(failed)} cases failed: {', '.join(failed)}"
            print(f"second-try: {why}", flush=True)
            return failed, status
        cases = ",".join(left) or cases
        print(f"second-try: failed once: {', '.join(now)}; {len(left) or 'the same'} cases are left to run", flush=True)


def record(name, failed):
    """Lists what failed once and then passed."""
    lines = []
    for what, why in failed.items():
        reason = next((line.strip() for line in why.splitlines() if line.strip()), "")[:200].replace("`", "'")
        reason = re.sub(r"^[\w.$]+(?:Exception|Error): ", "", reason)
        lines.append(f"- **{name}**: {what}" + (f" — `{reason}`" if reason else ""))
        print(f"::warning title=Passed only on the second try::{name}: {what}: {reason}", flush=True)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / f"{name}.md").write_text("\n".join(lines) + "\n")
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a") as file:
            file.write("### Passed only on the second try\n\n" + "\n".join(lines) + "\n")


def main():
    mode, name, *rest = sys.argv[1:]
    if mode == "gradle":
        failed, status = gradle(name, rest)
    elif mode == "playbook":
        failed, status = playbook(name, pathlib.Path(rest[0]), rest[1:])
    else:
        sys.exit(f"unknown mode {mode}")
    if failed and status == 0:
        record(name, failed)
    sys.exit(status)


if __name__ == "__main__":
    main()
