#!/usr/bin/env python3
"""Repo-wide static CI guardrail for per-test timeout watchdog, bounded waits, and scope teardown.

Enforces across all Gradle modules in the repository:
  1. Shared per-test method timeout watchdog helper
     (`configureUnitTestMethodTimeoutWatchdog` and
     `resolveConfiguredUnitTestMethodTimeoutSeconds`) in
     `build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt`.
  2. Every JVM and Android unit-test module configures the per-test timeout
     watchdog (either directly or via `linkpoint.android-library` /
     `AndroidLibraryConventionPlugin.kt`).
  3. Zero unbounded zero-argument `CountDownLatch.await()` calls in
     `<module>/src/test/**/*.kt`.
  4. Zero uncancelled `CoroutineScope(...)` instantiations in
     `<module>/src/test/**/*.kt`.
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

from kotlin_source_roots import discover_unit_test_module_dirs

TEST_CONFIG_HELPERS_REL = (
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt"
)
ANDROID_LIBRARY_PLUGIN_REL = (
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
)

ANDROID_LIBRARY_CONVENTION_RE = re.compile(
    r'\bid\s*\(\s*"linkpoint\.android-library"\s*\)'
)
CONFIGURE_WATCHDOG_CALL_RE = re.compile(r"\bconfigureUnitTestMethodTimeoutWatchdog\s*\(")

LATCH_DECL_RE = re.compile(
    r"\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\b(?:\s*:\s*CountDownLatch\b|\s*=\s*[^=\n]*\bCountDownLatch\s*\()"
)
NON_LATCH_DECL_RE = re.compile(
    r"\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\b(?:\s*:\s*(?:Completable)?Deferred\b|\s*=\s*[^=\n]*\b(?:CompletableDeferred|async)\b)"
)
ZERO_ARG_AWAIT_RE = re.compile(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*\.\s*await\s*\(\s*\)")
INLINE_LATCH_AWAIT_RE = re.compile(r"\bCountDownLatch\s*\([^)]*\)\s*\.\s*await\s*\(\s*\)")

COROUTINE_SCOPE_CALL_RE = re.compile(r"\bCoroutineScope\s*\(")
SCOPE_CANCEL_RE = re.compile(r"\.\s*(?:cancel|cancelChildren)\s*\(")
NAMED_SCOPE_ARG_PREFIX_RE = re.compile(r"(?:^|[,(\n])\s*[A-Za-z_][A-Za-z0-9_]*\s*=\s*$")
VAL_VAR_PREFIX_RE = re.compile(r"\b(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*\s*(?::[^=]+)?=\s*$")
FUN_EXPR_PREFIX_RE = re.compile(r"\bfun\s+[A-Za-z_][A-Za-z0-9_]*\s*\([^)]*\)\s*(?::[^=]+)?=\s*$")
IMMEDIATE_LAUNCH_AFTER_PAREN_RE = re.compile(r"^\s*\.\s*(?:launch|async)\b")
ALSO_AFTER_PAREN_RE = re.compile(r"^\s*\.\s*also\b")


def strip_kotlin_comments_and_strings(source: str) -> str:
    """Replace comments and string/char literals with spaces while preserving newlines."""
    out: list[str] = []
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if source.startswith('"""', i):
            out.append("   ")
            i += 3
            while i < n:
                if source.startswith('"""', i):
                    while i + 3 < n and source[i + 3] == '"':
                        out.append(" ")
                        i += 1
                    out.append("   ")
                    i += 3
                    break
                out.append("\n" if source[i] == "\n" else " ")
                i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            out.append(" ")
            i += 1
            while i < n:
                c = source[i]
                if c == "\\" and i + 1 < n:
                    out.append(" ")
                    out.append("\n" if source[i + 1] == "\n" else " ")
                    i += 2
                    continue
                out.append("\n" if c == "\n" else " ")
                i += 1
                if c == quote:
                    break
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "/":
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "*":
            depth = 1
            i += 2
            out.append(" ")
            while i < n and depth > 0:
                if source[i] == "/" and i + 1 < n and source[i + 1] == "*":
                    depth += 1
                    i += 2
                elif source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    depth -= 1
                    i += 2
                else:
                    if source[i] == "\n":
                        out.append("\n")
                    i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def strip_kotlin_comments(source: str) -> str:
    """Strip // and nested /* ... */ comments while preserving string/char literals."""
    out: list[str] = []
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if source.startswith('"""', i):
            out.append('"""')
            i += 3
            while i < n:
                if source.startswith('"""', i):
                    while i + 3 < n and source[i + 3] == '"':
                        out.append(source[i])
                        i += 1
                    out.append('"""')
                    i += 3
                    break
                out.append(source[i])
                i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            out.append(ch)
            i += 1
            while i < n:
                c = source[i]
                out.append(c)
                i += 1
                if c == "\\" and i < n:
                    out.append(source[i])
                    i += 1
                elif c == quote:
                    break
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "/":
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "*":
            depth = 1
            i += 2
            out.append(" ")
            while i < n and depth > 0:
                if source[i] == "/" and i + 1 < n and source[i + 1] == "*":
                    depth += 1
                    i += 2
                elif source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    depth -= 1
                    i += 2
                else:
                    if source[i] == "\n":
                        out.append("\n")
                    i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def _find_matching_paren(text: str, open_paren_idx: int) -> int:
    depth = 0
    for idx in range(open_paren_idx, len(text)):
        ch = text[idx]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return idx
    return -1


def check_test_config_helpers(repo_root: Path) -> list[str]:
    errors: list[str] = []
    helpers_path = repo_root / TEST_CONFIG_HELPERS_REL
    if not helpers_path.is_file():
        return [f"{TEST_CONFIG_HELPERS_REL}: missing shared test configuration helper file."]

    stripped = strip_kotlin_comments(helpers_path.read_text(encoding="utf-8"))
    required_symbols = (
        "UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY",
        "DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS",
        "DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS",
        "fun resolveConfiguredUnitTestMethodTimeoutSeconds",
        "fun configureUnitTestMethodTimeoutWatchdog",
    )
    for token in required_symbols:
        if token not in stripped:
            errors.append(
                f"{TEST_CONFIG_HELPERS_REL}: missing required per-test timeout watchdog symbol `{token}`."
            )

    plugin_path = repo_root / ANDROID_LIBRARY_PLUGIN_REL
    if not plugin_path.is_file():
        errors.append(f"{ANDROID_LIBRARY_PLUGIN_REL}: missing Android library convention plugin.")
    else:
        plugin_stripped = strip_kotlin_comments(plugin_path.read_text(encoding="utf-8"))
        if not CONFIGURE_WATCHDOG_CALL_RE.search(plugin_stripped):
            errors.append(
                f"{ANDROID_LIBRARY_PLUGIN_REL}: must configure per-test timeout watchdog via "
                "configureUnitTestMethodTimeoutWatchdog(...)."
            )

    return errors


def check_module_watchdog_wiring(repo_root: Path, module_dir: Path) -> list[str]:
    rel_build = (module_dir / "build.gradle.kts").relative_to(repo_root).as_posix()
    build_text = strip_kotlin_comments((module_dir / "build.gradle.kts").read_text(encoding="utf-8"))
    uses_android_library_convention = bool(ANDROID_LIBRARY_CONVENTION_RE.search(build_text))
    calls_watchdog = bool(CONFIGURE_WATCHDOG_CALL_RE.search(build_text))
    if not uses_android_library_convention and not calls_watchdog:
        return [
            f"{rel_build}: unit-test module must configure the per-test timeout watchdog via "
            "configureUnitTestMethodTimeoutWatchdog(...) or apply id(\"linkpoint.android-library\")."
        ]
    return []


def check_unbounded_latch_awaits(rel_path: str, stripped_source: str) -> list[str]:
    """Detect zero-arg CountDownLatch.await() calls without false-positiving on Deferred.await()."""
    errors: list[str] = []
    latch_vars: set[str] = set()
    non_latch_vars: set[str] = set()

    for line_no, line in enumerate(stripped_source.splitlines(), start=1):
        for match in LATCH_DECL_RE.finditer(line):
            name = match.group(1)
            latch_vars.add(name)
            non_latch_vars.discard(name)
        for match in NON_LATCH_DECL_RE.finditer(line):
            name = match.group(1)
            non_latch_vars.add(name)
            latch_vars.discard(name)

        if INLINE_LATCH_AWAIT_RE.search(line):
            errors.append(
                f"{rel_path}:{line_no}: unbounded CountDownLatch.await() call; "
                "use a bounded await(timeout, TimeUnit) assertion."
            )

        for match in ZERO_ARG_AWAIT_RE.finditer(line):
            ident = match.group(1)
            is_known_latch = ident in latch_vars
            is_latch_named = "latch" in ident.lower() and ident not in non_latch_vars
            if is_known_latch or is_latch_named:
                errors.append(
                    f"{rel_path}:{line_no}: unbounded CountDownLatch `{ident}.await()` call; "
                    "use `assertTrue(..., latch.await(timeoutMs, TimeUnit.MILLISECONDS))`."
                )

    return errors


def check_uncancelled_coroutine_scopes(rel_path: str, stripped_source: str) -> list[str]:
    """Detect uncancelled CoroutineScope(...) instantiations in unit test files."""
    matches = list(COROUTINE_SCOPE_CALL_RE.finditer(stripped_source))
    if not matches:
        return []

    errors: list[str] = []
    has_cancel = bool(SCOPE_CANCEL_RE.search(stripped_source))
    if not has_cancel:
        first_line = stripped_source.count("\n", 0, matches[0].start()) + 1
        errors.append(
            f"{rel_path}:{first_line}: creates CoroutineScope(...) without cancelling it "
            "(no `.cancel()` or `.cancelChildren()` call found in file); "
            "cancel in try/finally, @After, or use `backgroundScope` inside `runTest`."
        )
        return errors

    for match in matches:
        line_no = stripped_source.count("\n", 0, match.start()) + 1
        open_paren = match.end() - 1
        close_paren = _find_matching_paren(stripped_source, open_paren)
        if close_paren < 0:
            continue
        after = stripped_source[close_paren + 1 :]
        if IMMEDIATE_LAUNCH_AFTER_PAREN_RE.match(after):
            errors.append(
                f"{rel_path}:{line_no}: uncaptured `CoroutineScope(...).launch/async` leaks its scope; "
                "bind to a local variable and cancel in try/finally or @After."
            )
            continue

        line_start = stripped_source.rfind("\n", 0, match.start()) + 1
        prefix = stripped_source[line_start : match.start()]
        paren_depth = 0
        for ch in stripped_source[: match.start()]:
            if ch == "(":
                paren_depth += 1
            elif ch == ")" and paren_depth > 0:
                paren_depth -= 1
        if (
            paren_depth > 0
            and NAMED_SCOPE_ARG_PREFIX_RE.search(prefix)
            and not VAL_VAR_PREFIX_RE.search(prefix)
            and not FUN_EXPR_PREFIX_RE.search(prefix)
            and not ALSO_AFTER_PAREN_RE.match(after)
        ):
            errors.append(
                f"{rel_path}:{line_no}: uncaptured named argument `... = CoroutineScope(...)` "
                "cannot be cancelled; assign to a local variable or tracked helper and cancel it."
            )

    return errors


def check_repository(repo_root: Path) -> tuple[list[str], dict[str, int]]:
    errors: list[str] = []
    stats = {
        "modules_checked": 0,
        "test_files_scanned": 0,
    }

    errors.extend(check_test_config_helpers(repo_root))

    module_dirs = discover_unit_test_module_dirs(repo_root)
    for module_dir in module_dirs:
        stats["modules_checked"] += 1
        errors.extend(check_module_watchdog_wiring(repo_root, module_dir))

        test_root = module_dir / "src/test"
        if not test_root.is_dir():
            continue
        for kt_file in sorted(test_root.rglob("*.kt")):
            stats["test_files_scanned"] += 1
            raw_text = kt_file.read_text(encoding="utf-8")
            if "CoroutineScope" not in raw_text and ".await" not in raw_text:
                continue
            rel_kt = kt_file.relative_to(repo_root).as_posix()
            stripped = strip_kotlin_comments_and_strings(raw_text)
            errors.extend(check_unbounded_latch_awaits(rel_kt, stripped))
            errors.extend(check_uncancelled_coroutine_scopes(rel_kt, stripped))

    return errors, stats


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Validate per-test timeout watchdog wiring, zero unbounded CountDownLatch.await() "
            "calls, and CoroutineScope teardown across all unit-test modules."
        )
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Path to the repository root.",
    )
    args = parser.parse_args(argv)
    repo_root = Path(args.repo_root).resolve()

    errors, stats = check_repository(repo_root)
    if errors:
        for err in errors:
            sys.stderr.write(f"check_test_timeout_and_scope_guardrails error: {err}\n")
        return 1

    print(
        "[check_test_timeout_and_scope_guardrails] OK: "
        f"verified per-test timeout watchdog wiring across {stats['modules_checked']} module(s) "
        f"and scanned {stats['test_files_scanned']} Kotlin unit test file(s) with zero unbounded "
        "CountDownLatch.await() or uncancelled CoroutineScope violations."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
