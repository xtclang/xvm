#!/usr/bin/env python3
"""
Fails unless the LSP server's key test suites ran and every one of their tests passed, counting each suite's tests
across the given JUnit XML result directories, as the parts of the server's tests write them (lsp-server's
-PlspTestPart: a suite's tests are spread over the parts).

    lsp-test-results.py consumers DIR...   the suites that drive the compiler, from the server's own tests
    lsp-test-results.py stdio DIR...       the packaged server's stdio tests, from compilerStdioTest
"""

import argparse
import os
import re
from pathlib import Path
from xml.etree import ElementTree

SUITES = {
    "consumers": [
        "adapter.CompilerConsumerTest",
        "adapter.XdkAdapterTest",
        "adapter.XdkNavigationTest",
        "adapter.XdkDiagnosticTest",
        "adapter.XdkAdapterLifecycleTest",
        "adapter.SemanticModelTest",
        "adapter.CompilerProjectTest",
        "adapter.TypeInfoDiagnosticsTest",
        "adapter.TypeInfoFinalCompositionTest",
        "adapter.EmbeddingDiagnosticsTest",
        "adapter.XdkModuleSessionTest",
        "adapter.XdkRecoveryTest",
        "adapter.XdkPartialAnalysisTest",
        "adapter.CompilerCallSiteTest",
        "server.XdkModuleServerTest",
        "server.XdkLanguageServerTest",
        "server.AdapterBackendTest",
    ],
    "stdio": ["server.XdkStdioTest"],
}

# The default tier runs only a parameterized test's first case and skips the others, which lsp-server's build names
# after their method and number them from [2] on, as `completion(String) [2] "value.si"` (the report keeps no reason);
# any other skip is a test that did not run, which these suites must not have.
LATER_CASE = re.compile(r"(?:^| )\[(\d+)\](?: |$)")
TIERED = os.environ.get("ORG_GRADLE_PROJECT_lspTests", "default") != "all"


def counts(suite: str, directories: list[Path]) -> dict[str, int]:
    found = dict.fromkeys(("tests", "failures", "errors", "skipped", "later cases"), 0)
    for directory in directories:
        path = directory / f"TEST-org.xvm.lsp.{suite}.xml"
        if not path.is_file():
            continue
        result = ElementTree.parse(path).getroot()
        for key in ("tests", "failures", "errors"):
            found[key] += int(result.attrib[key])
        skipped = [case.get("name") for case in result.iter("testcase") if case.find("skipped") is not None]
        later = [name for name in skipped if TIERED and (m := LATER_CASE.search(name)) and int(m.group(1)) > 1]
        found["skipped"] += len(skipped) - len(later)
        found["later cases"] += len(later)
    return found


def main() -> None:
    arguments = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    arguments.add_argument("suites", choices=SUITES)
    arguments.add_argument("directories", nargs="+", type=Path)
    options = arguments.parse_args()
    for suite in SUITES[options.suites]:
        found = counts(suite, options.directories)
        assert found["tests"] > 0 and all(found[key] == 0 for key in ("failures", "errors", "skipped")), (suite, found)
        print(suite, found)


if __name__ == "__main__":
    main()
