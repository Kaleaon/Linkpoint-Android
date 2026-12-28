#!/usr/bin/env python3
"""Static CI guardrail verifying wall-clock polling and real-dispatcher guardrail coverage.

Enforces that every Gradle module containing a ``<module>/src/test/kotlin`` source root
is guarded by BOTH:
  - ``WallClockPollingScanner.verifyModuleAgainstBaseline``
  - ``WallClockPollingScanner.verifyRealDispatcherBaseline``

Coverage may be provided either by a module-local ``NoWallClockPollingGuardrailTest.kt``
under ``<module>/src/test/kotlin`` or by explicit delegation from
``core/src/test/kotlin/app/linkpoint/core/NoWallClockPollingGuardrailTest.kt`` (used by
modules such as ``wear-contract`` and ``build-logic`` that cannot depend on
``testFixtures(project(":core"))`` without introducing circular Gradle dependencies).
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys
from typing import Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments
from kotlin_source_roots import discover_kotlin_source_roots

CORE_GUARDRAIL_TEST_REL = (
    "core/src/test/kotlin/app/linkpoint/core/NoWallClockPollingGuardrailTest.kt"
)
WALL_CLOCK_BASELINE_REL = "tools/ci/wall_clock_polling_baseline.txt"
REAL_DISPATCHER_BASELINE_REL = "tools/ci/real_dispatcher_test_baseline.txt"

_VERIFY_WALL_CLOCK_RE = re.compile(
    r"\bWallClockPollingScanner\s*\.\s*verifyModuleAgainstBaseline\s*\((.*?)\)",
    re.DOTALL,
)
_VERIFY_REAL_DISPATCHER_RE = re.compile(
    r"\bWallClockPollingScanner\s*\.\s*verifyRealDispatcherBaseline\s*\((.*?)\)",
    re.DOTALL,
)
_NAMED_MODULE_ARG_RE = re.compile(r'\bmoduleName\s*=\s*"([^"]+)"')
_FIRST_STRING_ARG_RE = re.compile(r'^\s*"([^"]+)"')


def _extract_scanned_modules(
    kotlin_text: str,
    call_re: re.Pattern[str],
) -> set[str]:
    """Return all module names passed to matching WallClockPollingScanner calls."""
    stripped = strip_kotlin_comments(kotlin_text)
    modules: set[str] = set()
    for match in call_re.finditer(stripped):
        args_body = match.group(1)
        named = _NAMED_MODULE_ARG_RE.search(args_body)
        if named is not None:
            modules.add(named.group(1))
            continue
        positional = _FIRST_STRING_ARG_RE.search(args_body)
        if positional is not None:
            modules.add(positional.group(1))
    return modules


def check_polling_guardrail_coverage(repo_root: Path) -> list[str]:
    """Verify every unit-test module has wall-clock and real-dispatcher guardrail coverage."""
    resolved_root = Path(repo_root).resolve()
    errors: list[str] = []

    for rel_path in (WALL_CLOCK_BASELINE_REL, REAL_DISPATCHER_BASELINE_REL):
        if not (resolved_root / rel_path).is_file():
            errors.append(f"Required polling guardrail baseline file is missing: {rel_path}")

    core_wall_clock_modules: set[str] = set()
    core_real_dispatcher_modules: set[str] = set()
    core_guardrail_path = resolved_root / CORE_GUARDRAIL_TEST_REL
    if core_guardrail_path.is_file():
        core_text = core_guardrail_path.read_text(encoding="utf-8")
        core_wall_clock_modules = _extract_scanned_modules(core_text, _VERIFY_WALL_CLOCK_RE)
        core_real_dispatcher_modules = _extract_scanned_modules(
            core_text, _VERIFY_REAL_DISPATCHER_RE
        )

    unit_test_roots = [
        root
        for root in discover_kotlin_source_roots(resolved_root)
        if root.source_set == "test"
    ]

    for root in unit_test_roots:
        module_name = root.module
        test_root_dir = resolved_root / root.rel_path
        local_wall_clock = False
        local_real_dispatcher = False

        for guardrail_file in sorted(test_root_dir.rglob("NoWallClockPollingGuardrailTest.kt")):
            text = guardrail_file.read_text(encoding="utf-8")
            if module_name in _extract_scanned_modules(text, _VERIFY_WALL_CLOCK_RE):
                local_wall_clock = True
            if module_name in _extract_scanned_modules(text, _VERIFY_REAL_DISPATCHER_RE):
                local_real_dispatcher = True

        has_wall_clock = local_wall_clock or (module_name in core_wall_clock_modules)
        has_real_dispatcher = local_real_dispatcher or (
            module_name in core_real_dispatcher_modules
        )

        if not has_wall_clock:
            errors.append(
                f"Module '{module_name}' ({root.rel_path.as_posix()}) is missing "
                f"WallClockPollingScanner.verifyModuleAgainstBaseline coverage. "
                f"Add a NoWallClockPollingGuardrailTest.kt in '{module_name}' or scan it "
                f"from {CORE_GUARDRAIL_TEST_REL}."
            )
        if not has_real_dispatcher:
            errors.append(
                f"Module '{module_name}' ({root.rel_path.as_posix()}) is missing "
                f"WallClockPollingScanner.verifyRealDispatcherBaseline coverage. "
                f"Add a NoWallClockPollingGuardrailTest.kt in '{module_name}' or scan it "
                f"from {CORE_GUARDRAIL_TEST_REL}."
            )

    return errors


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Verify every Gradle module with src/test/kotlin has wall-clock polling "
            "and real-dispatcher guardrail coverage."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory (defaults to repository containing this script).",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    errors = check_polling_guardrail_coverage(args.repo_root)
    if errors:
        for err in errors:
            print(f"check_polling_guardrail_coverage error: {err}", file=sys.stderr)
        return 1

    unit_test_modules = sorted(
        {
            root.module
            for root in discover_kotlin_source_roots(args.repo_root)
            if root.source_set == "test"
        }
    )
    print(
        "[check_polling_guardrail_coverage] OK: all "
        f"{len(unit_test_modules)} unit-test modules have wall-clock polling and "
        "real-dispatcher guardrail coverage."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
