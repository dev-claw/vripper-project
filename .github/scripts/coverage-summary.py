#!/usr/bin/env python3
"""Summarize JaCoCo XML reports for GitHub Actions."""

from __future__ import annotations

import glob
import os
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


DEFAULT_PATTERN = "*/target/site/jacoco/jacoco.xml"


def find_reports(patterns: list[str]) -> list[Path]:
    reports: list[Path] = []
    for pattern in patterns:
        matches = glob.glob(pattern, recursive=True) if any(ch in pattern for ch in "*?[") else [pattern]
        for match in matches:
            path = Path(match)
            if path.is_file() and path not in reports:
                reports.append(path)
    return sorted(reports)


def module_name(path: Path) -> str:
    parts = path.resolve().parts
    for index, part in enumerate(parts):
        if part == "target" and index > 0:
            return parts[index - 1]
    return path.parent.name


def read_counters(path: Path) -> dict[str, tuple[int, int]]:
    root = ET.parse(path).getroot()
    counters: dict[str, tuple[int, int]] = {}
    for counter in root.findall("counter"):
        counter_type = counter.attrib.get("type")
        if not counter_type:
            continue
        missed = int(counter.attrib.get("missed", "0"))
        covered = int(counter.attrib.get("covered", "0"))
        counters[counter_type] = (missed, covered)
    return counters


def percentage(covered: int, missed: int) -> str:
    total = covered + missed
    if total == 0:
        return "n/a"
    return f"{(covered / total) * 100:.1f}%"


def main() -> int:
    patterns = sys.argv[1:] or [DEFAULT_PATTERN]
    reports = find_reports(patterns)

    rows: list[tuple[str, int, int, int, int]] = []
    total_line_covered = total_line_missed = 0
    total_branch_covered = total_branch_missed = 0

    for report in reports:
        counters = read_counters(report)
        line_missed, line_covered = counters.get("LINE", (0, 0))
        branch_missed, branch_covered = counters.get("BRANCH", (0, 0))
        rows.append((module_name(report), line_covered, line_missed, branch_covered, branch_missed))
        total_line_covered += line_covered
        total_line_missed += line_missed
        total_branch_covered += branch_covered
        total_branch_missed += branch_missed

    lines = ["## Code coverage", ""]
    if rows:
        lines.extend(
            [
                "| Module | Lines covered | Line coverage | Branches covered | Branch coverage |",
                "| --- | ---: | ---: | ---: | ---: |",
            ]
        )
        for module, line_covered, line_missed, branch_covered, branch_missed in rows:
            lines.append(
                f"| {module} | {line_covered} / {line_covered + line_missed} | "
                f"{percentage(line_covered, line_missed)} | "
                f"{branch_covered} / {branch_covered + branch_missed} | "
                f"{percentage(branch_covered, branch_missed)} |"
            )
        lines.append(
            f"| **Total** | {total_line_covered} / {total_line_covered + total_line_missed} | "
            f"**{percentage(total_line_covered, total_line_missed)}** | "
            f"{total_branch_covered} / {total_branch_covered + total_branch_missed} | "
            f"**{percentage(total_branch_covered, total_branch_missed)}** |"
        )
    else:
        lines.append("No JaCoCo reports found.")

    markdown = "\n".join(lines) + "\n"
    print(markdown)

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as summary:
            summary.write(markdown)

    output_path = os.environ.get("GITHUB_OUTPUT")
    if output_path:
        with open(output_path, "a", encoding="utf-8") as output:
            output.write(f"line-coverage={percentage(total_line_covered, total_line_missed)}\n")
            output.write(f"branch-coverage={percentage(total_branch_covered, total_branch_missed)}\n")
            output.write(f"line-covered={total_line_covered}\n")
            output.write(f"line-total={total_line_covered + total_line_missed}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
