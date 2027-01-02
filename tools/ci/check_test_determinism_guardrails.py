#!/usr/bin/env python3
"""Fast static CI mirror for core test-determinism guardrails.

Mirrors the highest-signal static checks from `:core:test`'s
``TestViewerSessionGuardrailTest`` and ``NoWallClockPollingGuardrailTest``
(``WallClockPollingScanner``) inside ``tools/ci/check_repo_guardrails.sh`` so
regressions fail in seconds during the fast Repo Guardrails preflight before
multi-minute Gradle compilation runs:

1. Direct ``ViewerSession(...)`` calls without ``logoutTimeoutMs =`` in
   ``core/src/test/kotlin`` (checked against the ratcheted
   ``LEGACY_DIRECT_VIEWER_SESSION_ALLOWLIST`` and ``EXEMPT_FILES`` in
   ``TestViewerSessionGuardrailTest.kt``) plus local fake UDP simulators that
   handle ``Msg.CompleteAgentMovement`` without ``Msg.LogoutRequest``.
2. Real coroutine dispatchers (``Dispatchers.Default`` / ``Dispatchers.IO``
   outside ``runTest`` ``withContext(Dispatchers.Default/IO) { ... }``
   isolation blocks) across all ``<module>/src/test/kotlin`` roots against
   ``tools/ci/real_dispatcher_test_baseline.txt`` (rejecting unlisted files,
   ceiling increases, missing files, and stale 0-violation entries).
3. Wall-clock polling loops (``while (...)`` combining ``System.currentTimeMillis()``
   or ``System.nanoTime()`` with ``delay(...)``), standalone ``Thread.sleep(...)``,
   and local polling helpers (``eventually``, ``eventuallySuspend``,
   ``waitUntil``, ``waitFor``, ``awaitUntil``) across all ``<module>/src/test/kotlin``
   roots (respecting ``WallClockPollingScanner.DEFAULT_EXEMPT_FILES``).
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys
from typing import Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments
from kotlin_source_roots import discover_kotlin_source_roots

CORE_VIEWER_SESSION_GUARDRAIL_REL = (
    "core/src/test/kotlin/app/linkpoint/core/TestViewerSessionGuardrailTest.kt"
)
CORE_WALL_CLOCK_GUARDRAIL_REL = (
    "core/src/test/kotlin/app/linkpoint/core/NoWallClockPollingGuardrailTest.kt"
)
REAL_DISPATCHER_BASELINE_REL = "tools/ci/real_dispatcher_test_baseline.txt"

_VERIFY_WALL_CLOCK_CALL_RE = re.compile(
    r"\bWallClockPollingScanner\s*\.\s*verifyNoWallClockPolling\s*\((.*?)\)",
    re.DOTALL,
)
_NAMED_MODULE_ARG_RE = re.compile(r'\bmoduleName\s*=\s*"([^"]+)"')
_FIRST_STRING_ARG_RE = re.compile(r'^\s*"([^"]+)"')
_KOTLIN_COMMENT_OR_STRING_RE = re.compile(
    r'//[^\n]*|/\*[\s\S]*?\*/|"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'',
)

DEFAULT_WALL_CLOCK_EXEMPT_FILES: frozenset[str] = frozenset(
    {
        # Live-grid integration tests against real OpenSim / Second Life servers
        "OpenSimLiveTest.kt",
        "OpenSimLiveSessionTest.kt",
        "OpenSimLiveSocialTest.kt",
        "SecondLifeLiveTest.kt",
        "MaterialIdsOpenSimLiveTest.kt",
        # Harness, scanner & guardrail itself
        "EventDrivenTestHarness.kt",
        "WallClockPollingScanner.kt",
        "NoWallClockPollingGuardrailTest.kt",
    }
)

DEFAULT_VIEWER_SESSION_EXEMPT_FILES: frozenset[str] = DEFAULT_WALL_CLOCK_EXEMPT_FILES | frozenset(
    {
        "FastTimeoutViewerSessionFixtureTest.kt",
        "TestViewerSessionFactory.kt",
        "TestViewerSessionGuardrailTest.kt",
    }
)

_DIRECT_VIEWER_SESSION_RE = re.compile(r"(?<![A-Za-z0-9_])ViewerSession\s*\(")
_LOGOUT_TIMEOUT_ARG_RE = re.compile(r"\blogoutTimeoutMs\s*=")
_FAKE_SIM_COMPLETE_MOVEMENT_RE = re.compile(
    r"(?:Msg\.CompleteAgentMovement\s*->|==\s*Msg\.CompleteAgentMovement|Msg\.CompleteAgentMovement\s*==)"
)
_REAL_DISPATCHER_RE = re.compile(r"\bDispatchers\s*\.\s*(Default|IO)\b")
_RUN_TEST_RE = re.compile(r"\brunTest\s*(?:\{|\()")
_WITH_CONTEXT_REAL_DISPATCHER_RE = re.compile(
    r"\bwithContext\s*\(\s*[^)]*\bDispatchers\s*\.\s*(?:Default|IO)\b[^)]*\)\s*\{"
)
_THREAD_SLEEP_RE = re.compile(r"\bThread\s*\.\s*sleep\s*\(")
_LOCAL_POLLING_HELPER_RE = re.compile(
    r"\bfun\s+(?:<[^>]+>\s*)?(eventually|eventuallySuspend|waitUntil|waitFor|awaitUntil)\s*\("
)
_WHILE_WALL_CLOCK_RE = re.compile(
    r"\bwhile\s*\([^)]*(?:System\s*\.\s*(?:currentTimeMillis|nanoTime)\s*\(\)|deadline|deadlineMs|deadlineNs)[^)]*\)\s*\{"
)
_DELAY_CALL_RE = re.compile(r"\bdelay\s*\(")
_QUOTED_STRING_RE = re.compile(r'"([^"]+)"')


@dataclass(frozen=True)
class Violation:
    file_path: str
    line_number: int
    reason: str
    line: str

    def format(self) -> str:
        return f"{self.file_path}:{self.line_number}: {self.reason} -> {self.line.strip()}"


def _strip_comments_and_strings_preserve_lines(code: str) -> str:
    """Replace Kotlin comments and string/char literal contents with spaces, preserving newlines."""
    def _blank(match: re.Match[str]) -> str:
        text = match.group(0)
        if text.startswith("//"):
            return " " * len(text)
        if text.startswith("/*"):
            return "".join("\n" if ch == "\n" else " " for ch in text)
        if text.startswith('"""'):
            inner = text[3:-3]
            return '"""' + "".join("\n" if ch == "\n" else " " for ch in inner) + '"""'
        quote = text[0]
        inner = text[1:-1]
        return quote + (" " * len(inner)) + quote

    return _KOTLIN_COMMENT_OR_STRING_RE.sub(_blank, code)


def _discover_core_guarded_modules(repo_root: Path) -> set[str]:
    """Return the modules scanned by core's NoWallClockPollingGuardrailTest.kt."""
    guardrail_path = repo_root / CORE_WALL_CLOCK_GUARDRAIL_REL
    if not guardrail_path.is_file():
        return {"core"}
    stripped = strip_kotlin_comments(guardrail_path.read_text(encoding="utf-8"))
    modules: set[str] = set()
    for match in _VERIFY_WALL_CLOCK_CALL_RE.finditer(stripped):
        args_body = match.group(1)
        named = _NAMED_MODULE_ARG_RE.search(args_body)
        if named is not None:
            modules.add(named.group(1))
            continue
        positional = _FIRST_STRING_ARG_RE.search(args_body)
        if positional is not None:
            modules.add(positional.group(1))
    return modules or {"core"}


def _prepare_code_lines(source: str) -> tuple[list[str], list[str], str]:
    raw_lines = source.splitlines()
    sanitized = _strip_comments_and_strings_preserve_lines(source)
    return raw_lines, sanitized.splitlines(), sanitized


def _extract_call_expression(lines: list[str], start_index: int, open_paren_index: int) -> str:
    chars: list[str] = []
    depth = 0
    started = False
    for idx in range(start_index, min(len(lines), start_index + 30)):
        line = lines[idx]
        begin = open_paren_index if idx == start_index else 0
        for ch in line[begin:]:
            chars.append(ch)
            if ch == "(":
                depth += 1
                started = True
            elif ch == ")":
                depth -= 1
                if started and depth <= 0:
                    return "".join(chars)
        chars.append("\n")
    return "".join(chars)


def _extract_braced_block(text: str, open_brace_index: int) -> str:
    depth = 0
    end = open_brace_index
    for idx in range(open_brace_index, len(text)):
        ch = text[idx]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth <= 0:
                end = idx + 1
                break
    return text[open_brace_index:end]


def _parse_kotlin_string_set(kotlin_source: str, val_name: str) -> set[str]:
    stripped = strip_kotlin_comments(kotlin_source)
    pattern = re.compile(
        rf"\bval\s+{re.escape(val_name)}\b[^=]*=\s*.*?setOf\s*\((.*?)\)",
        re.DOTALL,
    )
    match = pattern.search(stripped)
    if match is None:
        return set()
    return set(_QUOTED_STRING_RE.findall(match.group(1)))


def parse_real_dispatcher_baseline(baseline_path: Path) -> tuple[dict[str, int], list[str]]:
    errors: list[str] = []
    entries: dict[str, int] = {}
    ordered_paths: list[str] = []

    if not baseline_path.is_file():
        return entries, [f"Required baseline file is missing: {baseline_path}"]

    for idx, raw_line in enumerate(baseline_path.read_text(encoding="utf-8").splitlines(), start=1):
        trimmed = raw_line.strip()
        if not trimmed or trimmed.startswith("#"):
            continue
        parts = trimmed.split()
        if len(parts) != 2:
            errors.append(
                f"{baseline_path.name}:{idx}: expected '<repo-relative-path> <ceiling>', got '{raw_line}'"
            )
            continue
        rel_path, raw_ceiling = parts
        try:
            ceiling = int(raw_ceiling)
        except ValueError:
            ceiling = 0
        if ceiling <= 0:
            errors.append(
                f"{baseline_path.name}:{idx}: ceiling for '{rel_path}' must be a positive integer, got '{raw_ceiling}'"
            )
            continue
        if rel_path in entries:
            errors.append(f"{baseline_path.name}:{idx}: duplicate baseline entry '{rel_path}'")
            continue
        entries[rel_path] = ceiling
        ordered_paths.append(rel_path)

    if ordered_paths != sorted(ordered_paths):
        errors.append(f"{baseline_path.name}: entries must be sorted alphabetically.")

    return entries, errors


def scan_viewer_session_source(file_path: str, source: str) -> tuple[list[Violation], list[Violation]]:
    raw_lines, code_lines, sanitized = _prepare_code_lines(source)
    direct_violations: list[Violation] = []
    fake_sim_violations: list[Violation] = []

    for idx, code in enumerate(code_lines):
        match = _DIRECT_VIEWER_SESSION_RE.search(code)
        if match is None:
            continue
        call_snippet = _extract_call_expression(code_lines, idx, match.end() - 1)
        if not _LOGOUT_TIMEOUT_ARG_RE.search(call_snippet):
            line_text = raw_lines[idx] if idx < len(raw_lines) else ""
            direct_violations.append(
                Violation(
                    file_path=file_path,
                    line_number=idx + 1,
                    reason="Direct ViewerSession(...) call without fast timeout configuration",
                    line=line_text,
                )
            )

    if (
        "DatagramSocket(" in sanitized
        and _FAKE_SIM_COMPLETE_MOVEMENT_RE.search(sanitized)
        and "Msg.LogoutRequest" not in sanitized
    ):
        sim_idx = next((i for i, line in enumerate(code_lines) if "DatagramSocket(" in line), 0)
        line_text = raw_lines[sim_idx] if sim_idx < len(raw_lines) else ""
        fake_sim_violations.append(
            Violation(
                file_path=file_path,
                line_number=sim_idx + 1,
                reason="Local fake UDP simulator omits Msg.LogoutRequest reply",
                line=line_text,
            )
        )

    return direct_violations, fake_sim_violations


def scan_real_dispatcher_source(file_path: str, source: str) -> list[Violation]:
    raw_lines, _, sanitized = _prepare_code_lines(source)
    violations: list[Violation] = []

    has_run_test = _RUN_TEST_RE.search(sanitized) is not None
    isolated_spans: list[tuple[int, int]] = []
    if has_run_test:
        for match in _WITH_CONTEXT_REAL_DISPATCHER_RE.finditer(sanitized):
            isolated_spans.append((match.start(), match.end()))

    for match in _REAL_DISPATCHER_RE.finditer(sanitized):
        pos = match.start()
        if any(start <= pos < end for start, end in isolated_spans):
            continue
        line_no = sanitized.count("\n", 0, pos) + 1
        line_text = raw_lines[line_no - 1] if line_no - 1 < len(raw_lines) else ""
        violations.append(
            Violation(
                file_path=file_path,
                line_number=line_no,
                reason=f"Real coroutine dispatcher (Dispatchers.{match.group(1)}) in non-live unit test",
                line=line_text,
            )
        )

    return violations


def scan_wall_clock_polling_source(file_path: str, source: str) -> list[Violation]:
    raw_lines, code_lines, sanitized = _prepare_code_lines(source)
    violations: list[Violation] = []

    for idx, code in enumerate(code_lines):
        if _THREAD_SLEEP_RE.search(code):
            line_text = raw_lines[idx] if idx < len(raw_lines) else ""
            violations.append(
                Violation(
                    file_path=file_path,
                    line_number=idx + 1,
                    reason="Standalone Thread.sleep(...) in non-live unit test",
                    line=line_text,
                )
            )
        helper_match = _LOCAL_POLLING_HELPER_RE.search(code)
        if helper_match is not None:
            line_text = raw_lines[idx] if idx < len(raw_lines) else ""
            violations.append(
                Violation(
                    file_path=file_path,
                    line_number=idx + 1,
                    reason=f"Local polling helper '{helper_match.group(1)}' in non-live unit test",
                    line=line_text,
                )
            )

    for match in _WHILE_WALL_CLOCK_RE.finditer(sanitized):
        brace_idx = match.end() - 1
        loop_body = _extract_braced_block(sanitized, brace_idx)
        if _DELAY_CALL_RE.search(loop_body):
            line_no = sanitized.count("\n", 0, match.start()) + 1
            line_text = raw_lines[line_no - 1] if line_no - 1 < len(raw_lines) else ""
            violations.append(
                Violation(
                    file_path=file_path,
                    line_number=line_no,
                    reason="Wall-clock polling while-loop with delay(...) in non-live unit test",
                    line=line_text,
                )
            )

    return violations


def check_test_determinism_guardrails(repo_root: Path) -> list[str]:
    resolved_root = Path(repo_root).resolve()
    errors: list[str] = []

    # 1. Core TestViewerSessionGuardrailTest static mirror
    core_test_root = resolved_root / "core" / "src" / "test" / "kotlin"
    guardrail_path = resolved_root / CORE_VIEWER_SESSION_GUARDRAIL_REL
    if core_test_root.is_dir():
        allowlist: set[str] = set()
        exempt_files = set(DEFAULT_VIEWER_SESSION_EXEMPT_FILES)
        if guardrail_path.is_file():
            guardrail_text = guardrail_path.read_text(encoding="utf-8")
            allowlist = _parse_kotlin_string_set(
                guardrail_text, "LEGACY_DIRECT_VIEWER_SESSION_ALLOWLIST"
            )
            exempt_files |= _parse_kotlin_string_set(guardrail_text, "EXEMPT_FILES")

        direct_by_file: dict[str, list[Violation]] = {}
        fake_sim_all: list[Violation] = []
        for kt_file in sorted(core_test_root.rglob("*.kt")):
            if kt_file.name in exempt_files:
                continue
            rel_path = kt_file.relative_to(core_test_root).as_posix()
            source = kt_file.read_text(encoding="utf-8")
            direct, fake_sim = scan_viewer_session_source(rel_path, source)
            if direct:
                direct_by_file[rel_path] = direct
            fake_sim_all.extend(fake_sim)

        unlisted_direct = [
            v
            for rel, vs in sorted(direct_by_file.items())
            if rel not in allowlist
            for v in vs
        ]
        if unlisted_direct:
            errors.append(
                "New non-live :core tests must construct ViewerSession via createTestViewerSession(...) "
                "or explicitly configure logoutTimeoutMs:\n"
                + "\n".join(f"  {v.format()}" for v in unlisted_direct)
            )

        stale_allowlist = sorted(rel for rel in allowlist if rel not in direct_by_file)
        if stale_allowlist:
            errors.append(
                "Stale entries in LEGACY_DIRECT_VIEWER_SESSION_ALLOWLIST "
                "(remove migrated files from TestViewerSessionGuardrailTest.kt):\n"
                + "\n".join(f"  {rel}" for rel in stale_allowlist)
            )

        if fake_sim_all:
            errors.append(
                "Local fake UDP simulators in :core tests must handle Msg.LogoutRequest with Msg.LogoutReply:\n"
                + "\n".join(f"  {v.format()}" for v in fake_sim_all)
            )

    # 2. Real-dispatcher baseline & wall-clock polling mirror across core-guarded unit-test modules
    baseline_path = resolved_root / REAL_DISPATCHER_BASELINE_REL
    baseline, baseline_errors = parse_real_dispatcher_baseline(baseline_path)
    errors.extend(baseline_errors)

    guarded_modules = _discover_core_guarded_modules(resolved_root)
    guarded_prefixes = tuple(f"{mod}/src/test/kotlin/" for mod in guarded_modules)

    unit_test_roots = [
        root
        for root in discover_kotlin_source_roots(resolved_root)
        if root.source_set == "test" and root.module in guarded_modules
    ]

    real_dispatcher_by_file: dict[str, list[Violation]] = {}
    for root in unit_test_roots:
        test_root_dir = resolved_root / root.rel_path
        if not test_root_dir.is_dir():
            continue
        for kt_file in sorted(test_root_dir.rglob("*.kt")):
            if kt_file.name in DEFAULT_WALL_CLOCK_EXEMPT_FILES:
                continue
            repo_rel = kt_file.relative_to(resolved_root).as_posix()
            source = kt_file.read_text(encoding="utf-8")

            rd_violations = scan_real_dispatcher_source(repo_rel, source)
            if rd_violations:
                real_dispatcher_by_file[repo_rel] = rd_violations

            wc_violations = scan_wall_clock_polling_source(repo_rel, source)
            if wc_violations:
                errors.append(
                    f"File '{repo_rel}' has {len(wc_violations)} wall-clock polling violation(s). "
                    f"Use EventDrivenTestHarness helpers (TestSignal, awaitState, awaitIdle), "
                    f"CountDownLatch, or kotlinx-coroutines-test runTest virtual time:\n"
                    + "\n".join(f"  {v.format()}" for v in wc_violations)
                )

    for repo_rel, vs in sorted(real_dispatcher_by_file.items()):
        ceiling = baseline.get(repo_rel)
        if ceiling is None:
            errors.append(
                f"Unlisted file '{repo_rel}' has {len(vs)} real-dispatcher violation(s). "
                f"Use kotlinx-coroutines-test runTest virtual time, EventDrivenTestHarness, "
                f"or liveIoTestScope()/liveIoTestDispatcher() instead of Dispatchers.Default/IO:\n"
                + "\n".join(f"  {v.format()}" for v in vs)
            )
        elif len(vs) > ceiling:
            errors.append(
                f"Baselined file '{repo_rel}' increased real-dispatcher violations from ceiling "
                f"{ceiling} to {len(vs)}:\n"
                + "\n".join(f"  {v.format()}" for v in vs)
            )

    for repo_rel, ceiling in sorted(baseline.items()):
        if not repo_rel.startswith(guarded_prefixes):
            continue
        if repo_rel not in real_dispatcher_by_file:
            errors.append(
                f"Stale baseline entry for '{repo_rel}' (ceiling {ceiling}) in "
                f"{REAL_DISPATCHER_BASELINE_REL}: file now has 0 Dispatchers.Default/IO usages "
                f"or was removed."
            )

    return errors


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Fast static CI mirror of TestViewerSessionGuardrailTest and "
            "NoWallClockPollingGuardrailTest across unit-test modules."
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
    errors = check_test_determinism_guardrails(args.repo_root)
    if errors:
        for err in errors:
            print(f"check_test_determinism_guardrails error: {err}", file=sys.stderr)
        return 1

    print(
        "[check_test_determinism_guardrails] OK: ViewerSession factory usage, "
        "real-dispatcher baseline, and wall-clock polling checks passed."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
