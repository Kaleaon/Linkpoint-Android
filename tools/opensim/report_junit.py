#!/usr/bin/env python3
"""
Parse JUnit XML test reports for OpenSim Live Tests and publish:
- GitHub Actions `::error` workflow annotations for every failed/errored test case
- Markdown summary to `$GITHUB_STEP_SUMMARY` with test counts, failing test details,
  and the tail of `opensim.log` when the test step failed.

Works with `permissions: contents: read` (no GitHub API token scopes required).
"""
import argparse
import glob
import os
import sys
import xml.etree.ElementTree as ET


MAX_TRACE_CHARS = 3000
MAX_LOG_LINES = 80
MAX_LOG_CHARS = 12000


def escape_annotation_value(value):
    return (
        value.replace("%", "%25")
        .replace("\r", "%0D")
        .replace("\n", "%0A")
    )


def escape_annotation_property(value):
    return (
        escape_annotation_value(value)
        .replace(":", "%3A")
        .replace(",", "%2C")
    )


def parse_junit_reports(results_dir):
    pattern = os.path.join(results_dir, "**", "*.xml")
    xml_files = sorted(glob.glob(pattern, recursive=True))
    totals = {"files": len(xml_files), "tests": 0, "failures": 0, "errors": 0, "skipped": 0}
    failures = []

    for path in xml_files:
        try:
            tree = ET.parse(path)
        except ET.ParseError as exc:
            totals["errors"] += 1
            failures.append({
                "classname": os.path.basename(path),
                "name": "<xml-parse-error>",
                "kind": "error",
                "message": f"Failed to parse JUnit XML: {exc}",
                "detail": "",
            })
            continue

        root = tree.getroot()
        suites = [root] if root.tag == "testsuite" else list(root.findall("testsuite"))
        for suite in suites:
            for case in suite.findall("testcase"):
                totals["tests"] += 1
                classname = case.attrib.get("classname", suite.attrib.get("name", "unknown"))
                name = case.attrib.get("name", "unknown")

                failure_el = case.find("failure")
                error_el = case.find("error")
                skipped_el = case.find("skipped")

                if failure_el is not None:
                    totals["failures"] += 1
                    msg = (failure_el.attrib.get("message") or "").strip()
                    detail = (failure_el.text or "").strip()
                    if not msg and detail:
                        msg = detail.splitlines()[0].strip()
                    failures.append({
                        "classname": classname,
                        "name": name,
                        "kind": "failure",
                        "message": msg or "Assertion failed",
                        "detail": detail,
                    })
                elif error_el is not None:
                    totals["errors"] += 1
                    msg = (error_el.attrib.get("message") or "").strip()
                    detail = (error_el.text or "").strip()
                    if not msg and detail:
                        msg = detail.splitlines()[0].strip()
                    failures.append({
                        "classname": classname,
                        "name": name,
                        "kind": "error",
                        "message": msg or "Test errored",
                        "detail": detail,
                    })
                elif skipped_el is not None:
                    totals["skipped"] += 1

    totals["passed"] = max(0, totals["tests"] - totals["failures"] - totals["errors"] - totals["skipped"])
    return totals, failures


def read_log_tail(log_path, max_lines=MAX_LOG_LINES, max_chars=MAX_LOG_CHARS):
    if not log_path or not os.path.isfile(log_path):
        return None
    with open(log_path, encoding="utf-8", errors="replace") as f:
        lines = f.readlines()
    tail = "".join(lines[-max_lines:]).rstrip()
    if len(tail) > max_chars:
        tail = "...(truncated)...\n" + tail[-max_chars:]
    return tail


def emit_annotations(failures, stream=None):
    out = stream or sys.stdout
    for item in failures:
        title = escape_annotation_property(f"{item['classname']}.{item['name']}")
        body = escape_annotation_value(item["message"])
        print(f"::error title={title}::{body}", file=out)


def render_markdown(totals, failures, step_outcome, log_tail):
    lines = ["## OpenSim Live Protocol Tests", ""]
    if step_outcome:
        status_label = "PASSED" if step_outcome == "success" and not failures else f"FAILED ({step_outcome})"
        lines.append(f"**Step outcome:** `{status_label}`")
        lines.append("")

    if totals["files"] == 0:
        lines.append("No JUnit XML reports were found in the test results directory.")
        lines.append("")
    else:
        lines.extend([
            "| Total | Passed | Failed | Errors | Skipped |",
            "| ---: | ---: | ---: | ---: | ---: |",
            f"| {totals['tests']} | {totals['passed']} | {totals['failures']} | {totals['errors']} | {totals['skipped']} |",
            "",
        ])

    if failures:
        lines.append("### Failing Tests")
        lines.append("")
        for item in failures:
            fqn = f"{item['classname']}.{item['name']}"
            lines.append(f"- **`{fqn}`** ({item['kind']}): {item['message']}")
            detail = item["detail"]
            if detail:
                if len(detail) > MAX_TRACE_CHARS:
                    detail = detail[:MAX_TRACE_CHARS].rstrip() + "\n...(truncated)..."
                lines.extend([
                    "",
                    "  <details><summary>Stack trace</summary>",
                    "",
                    "  ```text",
                    *[f"  {ln}" for ln in detail.splitlines()],
                    "  ```",
                    "",
                    "  </details>",
                    "",
                ])

    if step_outcome and step_outcome != "success":
        lines.append("### OpenSim Console Log (tail)")
        lines.append("")
        if log_tail:
            lines.extend([
                "```text",
                log_tail,
                "```",
                "",
            ])
        else:
            lines.append("_`opensim.log` was not found._")
            lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def main(argv=None):
    ap = argparse.ArgumentParser(description="Publish JUnit summary and annotations for OpenSim Live Tests.")
    ap.add_argument("--results-dir", default="core/build/test-results/test")
    ap.add_argument("--opensim-log", default="/tmp/linkpoint-opensim/opensim.log")
    ap.add_argument("--step-outcome", default="")
    ap.add_argument("--summary-file", default=os.environ.get("GITHUB_STEP_SUMMARY", ""))
    args = ap.parse_args(argv)

    totals, failures = parse_junit_reports(args.results_dir)
    emit_annotations(failures)

    log_tail = read_log_tail(args.opensim_log) if args.step_outcome and args.step_outcome != "success" else None
    markdown = render_markdown(totals, failures, args.step_outcome, log_tail)

    if args.summary_file:
        os.makedirs(os.path.dirname(os.path.abspath(args.summary_file)), exist_ok=True)
        with open(args.summary_file, "a", encoding="utf-8") as f:
            f.write(markdown)
    else:
        print(markdown)
    return 0


if __name__ == "__main__":
    sys.exit(main())
