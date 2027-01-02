#!/usr/bin/env python3
"""Static daemon-memory budget and G1GC flag-parity guardrails for Gradle & CI workflows."""

from __future__ import annotations

from pathlib import Path
import re
import unittest

REPO_ROOT = Path(__file__).resolve().parents[2]
GRADLE_PROPERTIES_PATH = REPO_ROOT / "gradle.properties"
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"

MAX_GRADLE_DAEMON_HEAP_MIB = 5120
MAX_KOTLIN_DAEMON_HEAP_MIB = 4096
MAX_COMBINED_DAEMON_HEAP_MIB = 9216

REQUIRED_G1GC_RECLAMATION_FLAGS: tuple[str, ...] = (
    "-XX:+UseG1GC",
    "-XX:MaxMetaspaceSize=",
    "-XX:+UseStringDeduplication",
    "-XX:SoftRefLRUPolicyMSPerMB=",
    "-XX:G1PeriodicGCInterval=",
    "-XX:MaxHeapFreeRatio=",
    "-XX:MinHeapFreeRatio=",
)

_XMX_RE = re.compile(r"(?:^|\s)-Xmx(\d+)([kKmMgG])(?=\s|$)")
_PROP_LINE_RE = re.compile(r"^\s*([A-Za-z0-9_.-]+)\s*=\s*(.*?)\s*$")
_WORKFLOW_JVMARGS_OVERRIDE_RE = re.compile(
    r"""(?P<flag>-[PD](?:kotlin\.daemon\.jvmargs|org\.gradle\.jvmargs))=(?:"(?P<dq>[^"]*)"|'(?P<sq>[^']*)'|(?P<bare>\S+))"""
)


def parse_xmx_mib(jvm_args: str) -> int | None:
    """Parse the last -Xmx value from a JVM args string and return it in MiB."""
    matches = list(_XMX_RE.finditer(jvm_args))
    if not matches:
        return None
    amount = int(matches[-1].group(1))
    unit = matches[-1].group(2).lower()
    if unit == "g":
        return amount * 1024
    if unit == "m":
        return amount
    if unit == "k":
        return amount // 1024
    return None


def parse_gradle_properties(text: str) -> dict[str, str]:
    """Parse active key=value entries from gradle.properties (ignoring comments)."""
    props: dict[str, str] = {}
    for raw_line in text.splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#") or stripped.startswith("!"):
            continue
        match = _PROP_LINE_RE.match(raw_line)
        if match:
            props[match.group(1)] = match.group(2)
    return props


def validate_gradle_properties_daemon_memory(text: str) -> list[str]:
    """Validate Gradle and Kotlin daemon heap ceilings and G1GC reclamation flags."""
    errors: list[str] = []
    props = parse_gradle_properties(text)

    gradle_args = props.get("org.gradle.jvmargs", "")
    kotlin_args = props.get("kotlin.daemon.jvmargs", "")

    if not gradle_args:
        errors.append("gradle.properties: missing org.gradle.jvmargs")
    if not kotlin_args:
        errors.append("gradle.properties: missing kotlin.daemon.jvmargs")

    gradle_xmx = parse_xmx_mib(gradle_args)
    kotlin_xmx = parse_xmx_mib(kotlin_args)

    if gradle_args and gradle_xmx is None:
        errors.append(f"gradle.properties: org.gradle.jvmargs missing -Xmx flag: {gradle_args!r}")
    elif gradle_xmx is not None and gradle_xmx > MAX_GRADLE_DAEMON_HEAP_MIB:
        errors.append(
            f"gradle.properties: org.gradle.jvmargs -Xmx ({gradle_xmx} MiB) exceeds "
            f"budget ({MAX_GRADLE_DAEMON_HEAP_MIB} MiB)"
        )

    if kotlin_args and kotlin_xmx is None:
        errors.append(f"gradle.properties: kotlin.daemon.jvmargs missing -Xmx flag: {kotlin_args!r}")
    elif kotlin_xmx is not None and kotlin_xmx > MAX_KOTLIN_DAEMON_HEAP_MIB:
        errors.append(
            f"gradle.properties: kotlin.daemon.jvmargs -Xmx ({kotlin_xmx} MiB) exceeds "
            f"budget ({MAX_KOTLIN_DAEMON_HEAP_MIB} MiB)"
        )

    if gradle_xmx is not None and kotlin_xmx is not None:
        combined = gradle_xmx + kotlin_xmx
        if combined > MAX_COMBINED_DAEMON_HEAP_MIB:
            errors.append(
                f"gradle.properties: combined daemon heap ({combined} MiB) exceeds "
                f"budget ({MAX_COMBINED_DAEMON_HEAP_MIB} MiB)"
            )

    for prop_name, args in (
        ("org.gradle.jvmargs", gradle_args),
        ("kotlin.daemon.jvmargs", kotlin_args),
    ):
        if not args:
            continue
        missing = [flag for flag in REQUIRED_G1GC_RECLAMATION_FLAGS if flag not in args]
        if missing:
            errors.append(
                f"gradle.properties: {prop_name} is missing required G1GC reclamation flags: "
                f"{', '.join(missing)}"
            )

    return errors


def validate_workflow_daemon_overrides(workflow_name: str, text: str) -> list[str]:
    """Reject workflow overrides that raise daemon heap above budget or drop G1GC flags."""
    errors: list[str] = []
    for line_no, raw_line in enumerate(text.splitlines(), start=1):
        stripped = raw_line.lstrip()
        if stripped.startswith("#"):
            continue
        for match in _WORKFLOW_JVMARGS_OVERRIDE_RE.finditer(raw_line):
            flag_name = match.group("flag")
            value = (
                match.group("dq")
                if match.group("dq") is not None
                else (match.group("sq") if match.group("sq") is not None else match.group("bare"))
            )
            is_kotlin = "kotlin.daemon.jvmargs" in flag_name
            max_mib = MAX_KOTLIN_DAEMON_HEAP_MIB if is_kotlin else MAX_GRADLE_DAEMON_HEAP_MIB
            xmx_mib = parse_xmx_mib(value)
            if xmx_mib is not None and xmx_mib > max_mib:
                errors.append(
                    f"{workflow_name}:{line_no}: {flag_name} raises -Xmx to {xmx_mib} MiB "
                    f"(budget <= {max_mib} MiB)"
                )
            missing = [flag for flag in REQUIRED_G1GC_RECLAMATION_FLAGS if flag not in value]
            if missing:
                errors.append(
                    f"{workflow_name}:{line_no}: {flag_name} drops required G1GC reclamation "
                    f"flags: {', '.join(missing)}"
                )
    return errors


class DaemonMemoryGuardrailTests(unittest.TestCase):
    def test_repo_gradle_properties_within_daemon_memory_budget_and_g1gc_flags(self) -> None:
        text = GRADLE_PROPERTIES_PATH.read_text(encoding="utf-8")
        errors = validate_gradle_properties_daemon_memory(text)
        self.assertEqual(errors, [], "\n".join(errors))

    def test_repo_workflows_do_not_exceed_daemon_heap_or_drop_g1gc_flags(self) -> None:
        all_errors: list[str] = []
        workflow_files = sorted(WORKFLOWS_DIR.glob("*.yml"))
        self.assertTrue(workflow_files, "Expected workflow files under .github/workflows")
        for wf_path in workflow_files:
            all_errors.extend(
                validate_workflow_daemon_overrides(wf_path.name, wf_path.read_text(encoding="utf-8"))
            )
        self.assertEqual(all_errors, [], "\n".join(all_errors))

    def test_validator_rejects_heap_regression_and_missing_g1gc_flags(self) -> None:
        bad_props = (
            "org.gradle.jvmargs=-Xmx5120m -XX:MaxMetaspaceSize=768m -XX:+UseG1GC "
            "-XX:+UseStringDeduplication -XX:SoftRefLRUPolicyMSPerMB=50 "
            "-XX:G1PeriodicGCInterval=15000 -XX:MaxHeapFreeRatio=25 -XX:MinHeapFreeRatio=10\n"
            "kotlin.daemon.jvmargs=-Xmx6g -XX:MaxMetaspaceSize=768m -XX:+UseG1GC\n"
        )
        errors = validate_gradle_properties_daemon_memory(bad_props)
        joined = "\n".join(errors)
        self.assertIn("kotlin.daemon.jvmargs -Xmx (6144 MiB) exceeds budget (4096 MiB)", joined)
        self.assertIn("combined daemon heap (11264 MiB) exceeds budget (9216 MiB)", joined)
        self.assertIn("-XX:+UseStringDeduplication", joined)
        self.assertIn("-XX:G1PeriodicGCInterval=", joined)

    def test_workflow_validator_rejects_roborazzi_style_override(self) -> None:
        bad_wf = (
            "steps:\n"
            "  - run: |\n"
            '      ./gradlew :app:recordRoborazziDebug -Pkotlin.daemon.jvmargs="-Xmx8g -XX:MaxMetaspaceSize=768m -XX:+UseG1GC -Dfile.encoding=UTF-8"\n'
        )
        errors = validate_workflow_daemon_overrides("roborazzi-record.yml", bad_wf)
        joined = "\n".join(errors)
        self.assertIn("raises -Xmx to 8192 MiB", joined)
        self.assertIn("drops required G1GC reclamation flags", joined)
        self.assertIn("-XX:+UseStringDeduplication", joined)
        self.assertIn("-XX:SoftRefLRUPolicyMSPerMB=", joined)
        self.assertIn("-XX:G1PeriodicGCInterval=", joined)
        self.assertIn("-XX:MaxHeapFreeRatio=", joined)
        self.assertIn("-XX:MinHeapFreeRatio=", joined)


if __name__ == "__main__":
    unittest.main()
