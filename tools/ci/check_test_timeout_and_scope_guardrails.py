#!/usr/bin/env python3
"""Repo-wide static CI guardrail for per-test timeout enforcement, watchdog wiring, and scope teardown.

Enforces across all Gradle modules in the repository:
  1. Shared per-test method timeout watchdog helper
     (`configureUnitTestMethodTimeoutWatchdog` and
     `resolveConfiguredUnitTestMethodTimeoutSeconds`) in
     `build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt`.
  2. Every JVM and Android unit-test module configures the per-test timeout
     watchdog (either directly or via `linkpoint.android-library` /
     `AndroidLibraryConventionPlugin.kt`).
  3. Every unit-test `*Test.kt` file containing `@Test` enforces a per-method
     JUnit 4 timeout (`TestTimeoutRule`, JUnit `Timeout` rule,
     `@Test(timeout = ...)` on all `@Test` methods, or an approved
     timeout-enforcing base class such as `TimedUnitTest`):
       - Zero hang-prone `*Test.kt` files (`RobolectricTestRunner`,
         `runBlocking`, `Socket`/`ServerSocket`, `Thread.sleep`) may lack
         timeout enforcement (never allowlistable).
       - Legacy non-hang-prone uncovered `*Test.kt` files are tracked in
         `tools/ci/test_timeout_rule_allowlist.txt`; new uncovered files and
         stale allowlist entries (regressions or already-covered files) fail CI.
  4. Zero unbounded zero-argument `CountDownLatch.await()` calls in
     `<module>/src/test/**/*.kt`.
  5. Zero uncancelled `CoroutineScope(...)` instantiations in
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

from kotlin_lexing_helpers import (
    strip_kotlin_comments,
    strip_kotlin_comments_and_strings,
)
from kotlin_source_roots import discover_unit_test_module_dirs

TEST_CONFIG_HELPERS_REL = (
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt"
)
ANDROID_LIBRARY_PLUGIN_REL = (
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
)
TIMEOUT_ALLOWLIST_REL = Path("tools/ci/test_timeout_rule_allowlist.txt")

TIMEOUT_ALLOWLIST_HEADER = """# Shrinking ratchet allowlist of legacy non-hang-prone unit test files (*Test.kt)
# that do not yet enforce a per-method JUnit 4 timeout.
#
# Do NOT add new files here. New unit tests must enforce per-method timeouts via:
#   - `@get:Rule val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()`,
#   - extending `TimedUnitTest`,
#   - JUnit 4 `Timeout` rule, or
#   - `@Test(timeout = ...)` on every `@Test` method.
#
# Hang-prone test files (RobolectricTestRunner, runBlocking, Socket/ServerSocket,
# Thread.sleep) are NEVER permitted in this allowlist.
# Remove entries as legacy files adopt TestTimeoutRule or TimedUnitTest; stale
# entries fail CI to lock in ratchet progress.
"""

APPROVED_TIMEOUT_BASE_CLASSES: frozenset[str] = frozenset({"TimedUnitTest"})

ANDROID_LIBRARY_CONVENTION_RE = re.compile(
    r'\bid\s*\(\s*"linkpoint\.android-(?:compose-)?library(?:-robolectric)?"\s*\)'
)
CONFIGURE_WATCHDOG_CALL_RE = re.compile(r"\bconfigureUnitTestMethodTimeoutWatchdog\s*\(")

RULE_ANNOTATION_RE = re.compile(r"@(?:get:)?Rule\b")
TEST_TIMEOUT_RULE_RE = re.compile(r"\bTestTimeoutRule\b")
JUNIT_TIMEOUT_RULE_RE = re.compile(
    r"\b(?:org\.junit\.rules\.)?Timeout\s*(?:\.\s*(?:builder|seconds|millis)\s*\(|\()"
)
APPROVED_BASE_CLASS_RE = re.compile(
    r"\bclass\s+[A-Za-z_][A-Za-z0-9_]*[^{]*:\s*(?:app\.linkpoint\.core\.)?(?:"
    + "|".join(sorted(APPROVED_TIMEOUT_BASE_CLASSES))
    + r")\b"
)
AT_TEST_RE = re.compile(r"@Test\b")
TIMEOUT_ARG_RE = re.compile(r"\btimeout\s*=")

HANG_PRONE_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("RobolectricTestRunner", re.compile(r"\bRobolectricTestRunner\b")),
    ("runBlocking", re.compile(r"\brunBlocking\b")),
    ("Socket/ServerSocket", re.compile(r"\b(?:Server)?Socket\b")),
    ("Thread.sleep", re.compile(r"\bThread\.sleep\b")),
)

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


def detect_hang_prone_primitives(stripped_source: str) -> list[str]:
    """Return sorted list of hang-prone primitive labels found in *stripped_source*."""
    return [label for label, pattern in HANG_PRONE_PATTERNS if pattern.search(stripped_source)]


def has_enforcing_per_method_timeout(stripped_source: str) -> bool:
    """Return True if *stripped_source* enforces a JUnit 4 per-method timeout."""
    if APPROVED_BASE_CLASS_RE.search(stripped_source):
        return True
    if RULE_ANNOTATION_RE.search(stripped_source):
        if TEST_TIMEOUT_RULE_RE.search(stripped_source):
            return True
        if JUNIT_TIMEOUT_RULE_RE.search(stripped_source):
            return True

    test_matches = list(AT_TEST_RE.finditer(stripped_source))
    if not test_matches:
        return False
    for match in test_matches:
        after = stripped_source[match.end() :]
        stripped_after = after.lstrip()
        if not stripped_after.startswith("("):
            return False
        open_idx = match.end() + (len(after) - len(stripped_after))
        close_idx = _find_matching_paren(stripped_source, open_idx)
        if close_idx < 0:
            return False
        args = stripped_source[open_idx + 1 : close_idx]
        if not TIMEOUT_ARG_RE.search(args):
            return False
    return True


def load_timeout_allowlist(allowlist_path: Path) -> tuple[set[str], list[str]]:
    """Load sorted repo-relative paths from the timeout baseline allowlist."""
    entries: set[str] = set()
    errors: list[str] = []
    if not allowlist_path.is_file():
        return entries, errors

    for line_no, raw_line in enumerate(allowlist_path.read_text(encoding="utf-8").splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if len(stripped.split()) != 1:
            errors.append(
                f"{TIMEOUT_ALLOWLIST_REL.as_posix()}:{line_no}: malformed allowlist entry {raw_line!r}; "
                "expected a single repo-relative path."
            )
            continue
        if stripped in entries:
            errors.append(
                f"{TIMEOUT_ALLOWLIST_REL.as_posix()}:{line_no}: duplicate allowlist entry '{stripped}'."
            )
            continue
        entries.add(stripped)
    return entries, errors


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


def collect_uncovered_non_hang_prone_tests(repo_root: Path) -> list[str]:
    """Return sorted repo-relative paths of uncovered non-hang-prone *Test.kt files."""
    uncovered: list[str] = []
    for module_dir in discover_unit_test_module_dirs(repo_root):
        test_root = module_dir / "src/test"
        if not test_root.is_dir():
            continue
        for kt_file in sorted(test_root.rglob("*Test.kt")):
            stripped = strip_kotlin_comments_and_strings(kt_file.read_text(encoding="utf-8"))
            if not AT_TEST_RE.search(stripped):
                continue
            if has_enforcing_per_method_timeout(stripped):
                continue
            if detect_hang_prone_primitives(stripped):
                continue
            uncovered.append(kt_file.relative_to(repo_root).as_posix())
    return sorted(uncovered)


def check_repository(repo_root: Path) -> tuple[list[str], dict[str, int]]:
    errors: list[str] = []
    stats = {
        "modules_checked": 0,
        "test_files_scanned": 0,
        "timeout_checked_test_files": 0,
        "timeout_covered_test_files": 0,
        "timeout_allowlisted_test_files": 0,
    }

    errors.extend(check_test_config_helpers(repo_root))

    allowlist_path = repo_root / TIMEOUT_ALLOWLIST_REL
    allowlist, allowlist_errors = load_timeout_allowlist(allowlist_path)
    errors.extend(allowlist_errors)
    seen_uncovered_allowlisted: set[str] = set()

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
            is_test_file = kt_file.name.endswith("Test.kt")
            needs_scope_scan = "CoroutineScope" in raw_text or ".await" in raw_text
            if not is_test_file and not needs_scope_scan:
                continue

            rel_kt = kt_file.relative_to(repo_root).as_posix()
            stripped = strip_kotlin_comments_and_strings(raw_text)

            if needs_scope_scan:
                errors.extend(check_unbounded_latch_awaits(rel_kt, stripped))
                errors.extend(check_uncancelled_coroutine_scopes(rel_kt, stripped))

            if is_test_file and AT_TEST_RE.search(stripped):
                stats["timeout_checked_test_files"] += 1
                hang_reasons = detect_hang_prone_primitives(stripped)
                if has_enforcing_per_method_timeout(stripped):
                    stats["timeout_covered_test_files"] += 1
                    if rel_kt in allowlist:
                        errors.append(
                            f"{TIMEOUT_ALLOWLIST_REL.as_posix()}: stale entry '{rel_kt}' already "
                            "enforces per-method timeouts; remove it to lock in ratchet progress."
                        )
                elif hang_reasons:
                    reasons_str = ", ".join(hang_reasons)
                    errors.append(
                        f"{rel_kt}: hang-prone unit test ({reasons_str}) must enforce a per-method "
                        "timeout via `@get:Rule val timeoutRule: TestTimeoutRule = "
                        "TestTimeoutRule.fromSystemProperty()`, `TimedUnitTest`, JUnit `Timeout`, "
                        "or `@Test(timeout = ...)` (never allowlistable)."
                    )
                elif rel_kt in allowlist:
                    stats["timeout_allowlisted_test_files"] += 1
                    seen_uncovered_allowlisted.add(rel_kt)
                else:
                    errors.append(
                        f"{rel_kt}: unit test lacks per-method timeout enforcement; add "
                        "`@get:Rule val timeoutRule: TestTimeoutRule = "
                        "TestTimeoutRule.fromSystemProperty()`, extend `TimedUnitTest`, use JUnit "
                        "`Timeout`, or annotate every `@Test(timeout = ...)`."
                    )

    for stale_entry in sorted(allowlist - seen_uncovered_allowlisted):
        if not any(f"stale entry '{stale_entry}'" in err for err in errors):
            errors.append(
                f"{TIMEOUT_ALLOWLIST_REL.as_posix()}: stale entry '{stale_entry}' no longer "
                "matches an uncovered unit test file; remove it."
            )

    return errors, stats


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Validate per-test timeout enforcement, watchdog wiring, zero unbounded "
            "CountDownLatch.await() calls, and CoroutineScope teardown across all unit-test modules."
        )
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Path to the repository root.",
    )
    parser.add_argument(
        "--update-allowlist",
        action="store_true",
        help="Regenerate tools/ci/test_timeout_rule_allowlist.txt from current legacy non-hang-prone uncovered tests.",
    )
    args = parser.parse_args(argv)
    repo_root = Path(args.repo_root).resolve()

    if args.update_allowlist:
        entries = collect_uncovered_non_hang_prone_tests(repo_root)
        allowlist_path = repo_root / TIMEOUT_ALLOWLIST_REL
        allowlist_path.parent.mkdir(parents=True, exist_ok=True)
        body = TIMEOUT_ALLOWLIST_HEADER + "\n".join(entries) + ("\n" if entries else "")
        allowlist_path.write_text(body, encoding="utf-8")
        print(
            f"[check_test_timeout_and_scope_guardrails] Updated {TIMEOUT_ALLOWLIST_REL.as_posix()} "
            f"with {len(entries)} legacy non-hang-prone uncovered test file(s)."
        )
        return 0

    errors, stats = check_repository(repo_root)
    if errors:
        for err in errors:
            sys.stderr.write(f"check_test_timeout_and_scope_guardrails error: {err}\n")
        return 1

    print(
        "[check_test_timeout_and_scope_guardrails] OK: "
        f"verified per-test timeout watchdog wiring across {stats['modules_checked']} module(s), "
        f"timeout enforcement on {stats['timeout_covered_test_files']}/"
        f"{stats['timeout_checked_test_files']} *Test.kt file(s) "
        f"({stats['timeout_allowlisted_test_files']} legacy non-hang-prone allowlisted), "
        f"and scanned {stats['test_files_scanned']} Kotlin unit test file(s) with zero unbounded "
        "CountDownLatch.await() or uncancelled CoroutineScope violations."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
