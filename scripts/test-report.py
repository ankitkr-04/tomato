#!/usr/bin/env python3
"""Writes every scenario of the last ./gradlew test with its result to docs/testing/results/automatic-tests.md.

Usage: scripts/test-report.py, after ./gradlew test or ./gradlew check. See TEST-0001.
"""
import collections
import datetime
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).parents[1]
SOURCE = ROOT / "build/test-results/scenarios.tsv"
TARGET = ROOT / "docs/testing/results/automatic-tests.md"
PACKAGE = "com.indiaai.tomato."


def words(name):
    """aPaymentAcceptsTheOrder -> a payment accepts the order"""
    return re.sub(r"(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])", " ", name).lower()


def cell(text):
    visible = "".join(c if c.isprintable() else f"\\u{ord(c):04x}" for c in text)
    return re.sub(r"([|<>`*_])", r"\\\1", visible)[:300]


def main():
    if not SOURCE.exists():
        sys.exit("No results. Run ./gradlew test first")
    groups, failed = collections.defaultdict(list), []
    for line in SOURCE.read_text().splitlines():
        name, parent, scenario, result, message = line.split("\t")
        name = name.removeprefix(PACKAGE)
        # Only a test with several scenarios has a parent of its own. For others the parent is the class.
        method = (scenario if "(" not in parent else parent).partition("(")[0]
        scenario = "" if "(" not in parent else re.sub(r"^\[\d+\] ", "", scenario)
        result = {"SUCCESS": "passed", "FAILURE": "failed"}.get(result, "skipped")
        groups[name].append((method, scenario, result))
        if result == "failed":
            failed.append((name, method, scenario, message))
    total = sum(map(len, groups.values()))
    when = datetime.datetime.fromtimestamp(SOURCE.stat().st_mtime).strftime("%Y-%m-%d %H:%M")
    commit = subprocess.run(["git", "log", "-1", "--format=%h"], cwd=ROOT, capture_output=True, text=True).stdout.strip()
    lines = [
        "# Every scenario of the automatic tests", "",
        f"Written by `scripts/test-report.py`, do not edit. Run of {when}, on top of commit `{commit}`."
        f" **{total} scenarios, {len(failed)} failed.** What the classes prove and why they work this way:"
        " [TEST-0001](../TEST-0001-test-overview.md).", ""]
    if failed:
        lines += ["## Failed", "", "| Test | Scenario | Message |", "|---|---|---|"]
        lines += [f"| `{name}` {words(method)} | {cell(scenario)} | {cell(message)} |" for name, method, scenario, message in failed]
        lines.append("")
    for name in sorted(groups):
        cases = groups[name]
        lines += [f"## {name}", "", f"{len(cases)} scenarios", "",
                  "| Rule | Scenario | Result |", "|---|---|---|"]
        lines += [f"| {words(method)} | {cell(scenario)} | {result} |" for method, scenario, result in cases]
        lines.append("")
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    TARGET.write_text("\n".join(lines))
    print(f"{total} scenarios, {len(failed)} failed: {TARGET.relative_to(ROOT)}")


main()
