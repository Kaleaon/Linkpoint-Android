#!/usr/bin/env python3
"""Static CI guardrail detecting unguarded IME, soft-key, and compact-scroll branch swaps.

Scans `app/src/main/kotlin/` for `if/else` and complementary `if (cond) { ... } if (!cond) { ... }`
UI composition branch swaps conditioned on IME visibility, soft-key bar visibility, compact unified
scroll, or compact height without `movableContentOf` in the enclosing scope.

Switching composition branches on IME or compact-height transitions detaches child `DisposableEffect`s
and drops `TextField` focus, causing soft-keyboard flicker and focus-loss loops. Keep a stable
container slot (e.g., conditionally mounting only the optional chrome inside a single `Column`) or
wrap the shared content in `remember { movableContentOf { ... } }`.

Supports a shrinking ratchet allowlist in `tools/ci/ime_branch_swaps_allowlist.txt` so CI fails on
any newly introduced branch swap, any budget increase, or any stale allowlist entry.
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

from kotlin_lexing_helpers import strip_kotlin_comments_and_strings

DEFAULT_SCAN_ROOT_REL = Path("app/src/main/kotlin")
DEFAULT_ALLOWLIST_REL = Path("tools/ci/ime_branch_swaps_allowlist.txt")

BRANCH_SWAP_CONDITION_RE = re.compile(
    r"(?:ImeVisible|imeVisible|RememberImeVisible|rememberImeVisible"
    r"|SoftKeyBar|softKeyBar"
    r"|CompactUnified|compactUnified|CompactScroll|compactScroll"
    r"|UnifiedScroll|unifiedScroll|UnifiedCompact|unifiedCompact"
    r"|CompactHeight|compactHeight|UnpinChrome|unpinChrome)"
)

_IF_KEYWORD_RE = re.compile(r"\bif\s*\(")
_CALL_RE = re.compile(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*(?:\(|\{)")
_ELSE_IF_PREFIX_RE = re.compile(r"\belse\s*$")
_VALUE_EXPR_PREFIX_RE = re.compile(r"(?:\.then\s*\(|(?:[=(,?:]|\breturn)\s*)$")

# Non-UI constructors, modifiers, and scalar/state helpers that do not emit Compose UI slots.
_NON_UI_SYMBOLS: frozenset[str] = frozenset(
    {
        "Alignment",
        "AnnotatedString",
        "Any",
        "Arrangement",
        "Array",
        "Boolean",
        "BorderStroke",
        "Byte",
        "Char",
        "CircleShape",
        "Color",
        "DialogProperties",
        "DisposableEffect",
        "Double",
        "Dp",
        "DpSize",
        "Float",
        "FocusDirection",
        "FontWeight",
        "IllegalArgumentException",
        "IllegalStateException",
        "ImeAction",
        "Int",
        "IntOffset",
        "IntSize",
        "Key",
        "KeyEvent",
        "KeyboardActions",
        "KeyboardOptions",
        "Keyframes",
        "LaunchedEffect",
        "List",
        "LocalDensity",
        "Log",
        "Long",
        "Map",
        "Math",
        "Modifier",
        "Offset",
        "PaddingValues",
        "Pair",
        "ParagraphStyle",
        "Rect",
        "RoundedCornerShape",
        "Set",
        "SheetValue",
        "Short",
        "SideEffect",
        "Size",
        "SoftKeyAction",
        "SpanStyle",
        "Spring",
        "String",
        "TextStyle",
        "TextUnit",
        "Timber",
        "Triple",
        "Tween",
        "Unit",
        "WindowInsets",
        "also",
        "apply",
        "coerceAtLeast",
        "coerceAtMost",
        "coerceIn",
        "derivedStateOf",
        "else",
        "emptyList",
        "for",
        "if",
        "let",
        "listOf",
        "mapOf",
        "maxOf",
        "minOf",
        "mutableListOf",
        "mutableStateOf",
        "remember",
        "return",
        "run",
        "setOf",
        "takeIf",
        "takeUnless",
        "when",
        "while",
        "with",
    }
)

_UI_SLOT_CALLABLES: frozenset[str] = frozenset(
    {
        "body",
        "bodyContent",
        "content",
        "dialogBody",
        "footer",
        "header",
        "innerContent",
        "sheetContent",
        "slot",
    }
)


@dataclass(frozen=True)
class BranchSwapFinding:
    rel_path: str
    line: int
    kind: str  # "if/else" or "complementary-if"
    condition: str


def _find_matching(text: str, open_idx: int, open_ch: str, close_ch: str) -> int:
    depth = 0
    for idx in range(open_idx, len(text)):
        ch = text[idx]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return idx
    return -1


def _line_number(text: str, offset: int) -> int:
    return text.count("\n", 0, offset) + 1


def _extract_ui_calls(block: str) -> list[str]:
    calls: list[str] = []
    for match in _CALL_RE.finditer(block):
        sym = match.group(1)
        if sym in _NON_UI_SYMBOLS:
            continue
        if sym[0].isupper() or sym in _UI_SLOT_CALLABLES:
            calls.append(sym)
    return calls


def _is_value_expression_if(stripped: str, if_start: int) -> bool:
    line_start = stripped.rfind("\n", 0, if_start) + 1
    prefix = stripped[line_start:if_start].rstrip()
    if not prefix:
        # Check previous non-empty line for trailing `=` or `.then(`
        prev_nl = stripped.rfind("\n", 0, max(0, line_start - 1))
        prev_line = stripped[prev_nl + 1 : max(0, line_start - 1)].rstrip()
        return bool(_VALUE_EXPR_PREFIX_RE.search(prev_line))
    if prefix.endswith("else"):
        return False
    return bool(_VALUE_EXPR_PREFIX_RE.search(prefix))


def _are_complementary_conditions(cond_a: str, cond_b: str) -> bool:
    a = re.sub(r"\s+", "", cond_a)
    b = re.sub(r"\s+", "", cond_b)
    if not a or not b:
        return False
    return b in (f"!{a}", f"!({a})") or a in (f"!{b}", f"!({b})")


def _has_movable_content_guard(stripped: str, start_offset: int, end_offset: int) -> bool:
    window_start = max(0, start_offset - 2000)
    return "movableContentOf" in stripped[window_start:end_offset]


def analyze_kotlin_source(rel_path: str, source: str) -> list[BranchSwapFinding]:
    """Return all unguarded IME/soft-key/compact-scroll branch swaps in one Kotlin file."""
    if not BRANCH_SWAP_CONDITION_RE.search(source):
        return []
    stripped = strip_kotlin_comments_and_strings(source)
    findings: list[BranchSwapFinding] = []

    parsed_ifs: list[tuple[int, int, str, str, bool, str, bool]] = []
    for match in _IF_KEYWORD_RE.finditer(stripped):
        open_p = match.end() - 1
        close_p = _find_matching(stripped, open_p, "(", ")")
        if close_p < 0:
            continue
        cond = stripped[open_p + 1 : close_p]
        if not BRANCH_SWAP_CONDITION_RE.search(cond):
            continue

        prefix = stripped[max(0, match.start() - 20) : match.start()]
        is_else_if = bool(_ELSE_IF_PREFIX_RE.search(prefix))

        i = close_p + 1
        while i < len(stripped) and stripped[i].isspace():
            i += 1
        if i >= len(stripped) or stripped[i] != "{":
            continue
        close_then = _find_matching(stripped, i, "{", "}")
        if close_then < 0:
            continue
        then_block = stripped[i + 1 : close_then]

        j = close_then + 1
        while j < len(stripped) and stripped[j].isspace():
            j += 1
        has_else = False
        else_block = ""
        end_offset = close_then
        if stripped[j : j + 4] == "else" and (
            j + 4 >= len(stripped) or not (stripped[j + 4].isalnum() or stripped[j + 4] == "_")
        ):
            k = j + 4
            while k < len(stripped) and stripped[k].isspace():
                k += 1
            if k < len(stripped) and stripped[k] == "{":
                close_else = _find_matching(stripped, k, "{", "}")
                if close_else >= 0:
                    has_else = True
                    else_block = stripped[k + 1 : close_else]
                    end_offset = close_else

        parsed_ifs.append(
            (
                match.start(),
                end_offset,
                " ".join(cond.split()),
                then_block,
                has_else,
                else_block,
                is_else_if,
            )
        )

    for start, end_offset, cond, then_block, has_else, else_block, _ in parsed_ifs:
        if not has_else:
            continue
        if _is_value_expression_if(stripped, start):
            continue
        if not _extract_ui_calls(then_block) or not _extract_ui_calls(else_block):
            continue
        if _has_movable_content_guard(stripped, start, end_offset):
            continue
        findings.append(
            BranchSwapFinding(
                rel_path=rel_path,
                line=_line_number(stripped, start),
                kind="if/else",
                condition=cond,
            )
        )

    for idx in range(len(parsed_ifs) - 1):
        s1, e1, c1, b1, he1, _, ie1 = parsed_ifs[idx]
        s2, e2, c2, b2, he2, _, ie2 = parsed_ifs[idx + 1]
        if he1 or he2 or ie1 or ie2:
            continue
        between = stripped[e1 + 1 : s2]
        if len(between.strip()) > 200:
            continue
        if not _are_complementary_conditions(c1, c2):
            continue
        if _is_value_expression_if(stripped, s1) or _is_value_expression_if(stripped, s2):
            continue
        if not _extract_ui_calls(b1) or not _extract_ui_calls(b2):
            continue
        if _has_movable_content_guard(stripped, s1, e2):
            continue
        findings.append(
            BranchSwapFinding(
                rel_path=rel_path,
                line=_line_number(stripped, s1),
                kind="complementary-if",
                condition=f"{c1} / {c2}",
            )
        )

    findings.sort(key=lambda item: (item.rel_path, item.line, item.kind))
    return findings


def scan_repository(
    repo_root: Path,
    scan_root_rel: Path = DEFAULT_SCAN_ROOT_REL,
) -> list[BranchSwapFinding]:
    """Scan all Kotlin files under `scan_root_rel` and return sorted findings."""
    scan_root = (repo_root / scan_root_rel).resolve()
    if not scan_root.is_dir():
        return []
    findings: list[BranchSwapFinding] = []
    for kt_file in sorted(scan_root.rglob("*.kt")):
        if not kt_file.is_file():
            continue
        rel = kt_file.relative_to(repo_root.resolve()).as_posix()
        source = kt_file.read_text(encoding="utf-8")
        findings.extend(analyze_kotlin_source(rel, source))
    findings.sort(key=lambda item: (item.rel_path, item.line, item.kind))
    return findings


def parse_allowlist_text(text: str, source_label: str) -> tuple[dict[str, int], list[str]]:
    """Parse `<repo-relative-path> <max_count>` ratchet allowlist text."""
    entries: dict[str, int] = {}
    errors: list[str] = []
    for line_no, raw_line in enumerate(text.splitlines(), 1):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = stripped.split()
        if len(parts) != 2:
            errors.append(
                f"{source_label}:{line_no}: malformed allowlist line "
                f"(expected '<path> <max_count>'): {raw_line!r}"
            )
            continue
        rel_path, raw_count = parts
        try:
            count = int(raw_count)
        except ValueError:
            errors.append(
                f"{source_label}:{line_no}: invalid integer count for '{rel_path}': {raw_count!r}"
            )
            continue
        if count <= 0:
            errors.append(
                f"{source_label}:{line_no}: allowlist count for '{rel_path}' must be > 0; remove stale entry."
            )
            continue
        if rel_path in entries:
            errors.append(f"{source_label}:{line_no}: duplicate allowlist entry for '{rel_path}'.")
            continue
        entries[rel_path] = count
    return entries, errors


def check_repository(
    repo_root: Path,
    *,
    allowlist_path: Path | None = None,
    scan_root_rel: Path = DEFAULT_SCAN_ROOT_REL,
) -> tuple[list[BranchSwapFinding], list[str]]:
    """Validate findings against the optional ratcheted allowlist."""
    findings = scan_repository(repo_root, scan_root_rel=scan_root_rel)
    errors: list[str] = []

    by_file: dict[str, list[BranchSwapFinding]] = {}
    for finding in findings:
        by_file.setdefault(finding.rel_path, []).append(finding)

    allowlist: dict[str, int] = {}
    if allowlist_path is not None:
        if not allowlist_path.is_file():
            errors.append(f"missing allowlist file: {allowlist_path}")
            return findings, errors
        allowlist, parse_errors = parse_allowlist_text(
            allowlist_path.read_text(encoding="utf-8"),
            str(allowlist_path),
        )
        errors.extend(parse_errors)

    for rel_path, file_findings in sorted(by_file.items()):
        actual = len(file_findings)
        allowed = allowlist.get(rel_path, 0)
        if actual > allowed:
            locations = ", ".join(f"L{f.line} [{f.kind}: {f.condition}]" for f in file_findings)
            if allowed == 0:
                errors.append(
                    f"{rel_path}: found {actual} unguarded IME/soft-key/compact-scroll branch swap(s) "
                    f"({locations}). Keep a stable container slot or wrap shared content in movableContentOf."
                )
            else:
                errors.append(
                    f"{rel_path}: found {actual} unguarded branch swap(s), exceeding allowlist budget {allowed} "
                    f"({locations}). Fix the new branch swap with a stable slot or movableContentOf."
                )

    for rel_path, allowed in sorted(allowlist.items()):
        actual = len(by_file.get(rel_path, []))
        if actual == 0:
            errors.append(
                f"{rel_path}: stale allowlist entry (budget={allowed}, actual=0); remove it from {allowlist_path}."
            )
        elif actual < allowed:
            errors.append(
                f"{rel_path}: stale allowlist budget (budget={allowed}, actual={actual}); ratchet down to {actual}."
            )

    return findings, errors


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Check app/src/main/kotlin for unguarded IME, soft-key, and compact-scroll branch swaps."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    parser.add_argument(
        "--allowlist",
        type=Path,
        default=None,
        help="Path to ratcheted allowlist file (defaults to tools/ci/ime_branch_swaps_allowlist.txt).",
    )
    parser.add_argument(
        "--no-allowlist",
        action="store_true",
        help="Ignore the ratcheted allowlist and fail on every detected branch swap.",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    allowlist_path: Path | None
    if args.no_allowlist:
        allowlist_path = None
    elif args.allowlist is not None:
        allowlist_path = args.allowlist.resolve()
    else:
        allowlist_path = (repo_root / DEFAULT_ALLOWLIST_REL).resolve()

    findings, errors = check_repository(repo_root, allowlist_path=allowlist_path)
    if errors:
        for err in errors:
            sys.stderr.write(f"check_ime_branch_swaps error: {err}\n")
        return 1

    print(
        f"[check_ime_branch_swaps] OK: {len(findings)} allowlisted legacy branch swap(s), 0 new violations."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
