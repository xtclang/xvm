#!/usr/bin/env python3
"""
Writes the durations of the LSP server's slow test classes, which its test sources' TestParts spreads over the parts of
a CI run's LSP tests (lsp-server's -PlspTestPart), from the JUnit XML result directories of every part of one CI run of
a tier: a class's seconds, summed over the parts, as a part may run some of a class's methods only.

    lsp-test-durations.py TIER DIR...

TIER is default, which pull requests and master pushes run, or all, which nightly.yml and a dispatch of commit.yml with
lsp-heavy-tests run, or mcp, the MCP server's tests, which commit.yml's mcp-tests job runs. Download the
run's lsp-test-results-part-* artifacts (gh run download RUN --pattern 'lsp-test-results-part-*'), or for mcp its
mcp-test-results-* artifact, and pass their directories; the script writes lang/lsp-server/src/test/resources/test-durations/TIER.txt.
"""

import argparse
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree

# The classes that take less run where their methods' hashes put them; together they take about as long in each part.
SLOW_SECONDS = 2.0

OUTPUT = Path(__file__).resolve().parents[2] / "lang/lsp-server/src/test/resources/test-durations"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("tier", choices=["default", "all", "mcp"])
    parser.add_argument("dirs", nargs="+", type=Path)
    args = parser.parse_args()

    seconds = Counter()
    for directory in args.dirs:
        for report in directory.glob("*.xml"):
            suite = ElementTree.parse(report).getroot()
            seconds[suite.get("name")] += float(suite.get("time", "0"))
    if not seconds:
        parser.error("no JUnit XML results in " + ", ".join(map(str, args.dirs)))

    slow = sorted(((time, name) for name, time in seconds.items() if time >= SLOW_SECONDS), key=lambda t: (-t[0], t[1]))
    output = OUTPUT / f"{args.tier}.txt"
    header = [
        f"The seconds that each LSP server test class of at least {SLOW_SECONDS:g} s took in CI's {args.tier} tier, over every",
        "part: the classes that TestParts spreads over the parts by duration; any other class goes by its methods' hashes.",
        "Written by .github/scripts/lsp-test-durations.py from one CI run's results.",
    ]
    output.write_text("".join(f"# {line}\n" for line in header) + "".join(f"{time:.1f} {name}\n" for time, name in slow))
    print(f"{output}: {len(slow)} classes of {len(seconds)}, {sum(t for t, _ in slow):.0f} of {sum(seconds.values()):.0f} s")


if __name__ == "__main__":
    main()
