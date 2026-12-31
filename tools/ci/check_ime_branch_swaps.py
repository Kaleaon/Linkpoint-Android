#!/usr/bin/env python3
"""CI static invariant check guarding against unguarded IME/soft-key/compact-scroll branch swaps.

Scans all production Kotlin source roots (e.g., ``app/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-settings/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-inventory/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-social/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-world-tools/src/main/kotlin/``,
``feature-build-studio/src/main/kotlin/``, ``wear/src/main/kotlin/``, and any
other discovered production module roots) for statement-level ``if/else`` (including
``else if``) blocks and function-scoped complementary ``if (cond) { ... }`` /
``if (!cond) { ... }`` pairs conditioned on IME visibility, soft-key bar visibility,
compact unified scroll, compact height, or chrome unpinning that emit composable UI
in both branches without preserving slot identity via ``movableContentOf``.

Existing legacy sites are tracked in ``tools/ci/ime_branch_swaps_allowlist.txt`` as a
downward-only ratchet baseline so CI fails immediately on any newly introduced branch
swap and requires shrinking or removing allowlist entries as legacy sites are fixed.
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

from kotlin_lexing_helpers import (  # noqa: E402
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_parens,
)
from kotlin_source_roots import discover_production_kotlin_roots  # noqa: E402

DEFAULT_ALLOWLIST_REL = Path("tools/ci/ime_branch_swaps_allowlist.txt")

ALLOWLIST_HEADER = """# Downward-only ratcheted baseline allowlist for legacy unguarded IME,
# soft-key bar, compact unified scroll, and compact-height composition branch swaps
# across production Kotlin source roots.
#
# Do NOT add new files or increase site budgets here. To fix a violation, either:
#   1. Keep a single stable outer composition tree around the content slot and
#      conditionally render only sibling chrome (e.g. `if (showSoftKeyBar) { SoftKeyBar() }`), or
#   2. Wrap the moved content slot in `remember { movableContentOf { ... } }` backed by
#      `rememberUpdatedState(...)` and invoke the movable slot in both branches.
#
# As legacy call sites are fixed, lower or remove the corresponding allowlist entry
# (or run `python3 tools/ci/check_ime_branch_swaps.py --write-allowlist`).
#
# Format: <repo-relative-path> <max_branch_swaps>
"""

_FAST_CONDITION_SUBSTRINGS: tuple[str, ...] = (
    "imeVisible",
    "ImeVisible",
    "softKeyBar",
    "SoftKeyBar",
    "unifiedScroll",
    "UnifiedScroll",
    "compactScroll",
    "CompactScroll",
    "compactHeight",
    "CompactHeight",
    "shouldUnpinChrome",
    "DevicePostureKind",
    "postureKind",
    "PostureKind",
    "isBookPosture",
    "isTabletopPosture",
    "foldingFeature",
    "FoldingFeature",
)

# Condition identifiers tied to IME visibility, soft-key bars, compact unified scroll,
# compact height, chrome unpinning, or foldable posture state.
BRANCH_SWAP_CONDITION_RE = re.compile(
    r"\b[A-Za-z0-9_]*(?:"
    r"imeVisible|ImeVisible|"
    r"softKeyBar|SoftKeyBar|"
    r"unifiedScroll|UnifiedScroll|"
    r"compactScroll|CompactScroll|"
    r"compactHeight|CompactHeight|"
    r"shouldUnpinChrome|"
    r"DevicePostureKind|postureKind|PostureKind|"
    r"isBookPosture|isTabletopPosture|"
    r"foldingFeature|FoldingFeature"
    r")[A-Za-z0-9_]*\b"
)

# Token scanner for fast block traversal (only visits `if` keywords and `{`/`}` delimiters).
_BLOCK_TOKEN_RE = re.compile(r"\bif\b|\{|\}")
_BRACE_RE = re.compile(r"[{}]")
_PAREN_RE = re.compile(r"[()]")
_FUN_DECL_RE = re.compile(
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?[A-Za-z_][A-Za-z0-9_]*\s*\("
)
_FUN_SIG_STOP_RE = re.compile(r"[{(;=]|\b(?:fun|class|interface|object|val|var|typealias)\b")


def _build_delimiter_map(text: str, regex: re.Pattern[str], open_ch: str) -> dict[int, int]:
    """Build an O(1) lookup mapping each opening delimiter index to end_exclusive."""
    stack: list[int] = []
    matches: dict[int, int] = {}
    for m in regex.finditer(text):
        idx = m.start()
        if text[idx] == open_ch:
            stack.append(idx)
        elif stack:
            matches[stack.pop()] = idx + 1
    return matches


def _find_fun_body_braces(masked: str, paren_map: dict[int, int]) -> frozenset[int]:
    """Return the set of opening ``{`` indices that begin block-bodied ``fun`` declarations."""
    body_braces: set[int] = set()
    n = len(masked)
    for match in _FUN_DECL_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = paren_map.get(open_paren, -1)
        if close_paren < 0:
            continue
        pos = close_paren
        while pos < n:
            stop = _FUN_SIG_STOP_RE.search(masked, pos)
            if stop is None:
                break
            tok = stop.group(0)
            if tok == "(":
                next_pos = paren_map.get(stop.start(), -1)
                if next_pos < 0:
                    break
                pos = next_pos
                continue
            if tok == "{":
                body_braces.add(stop.start())
            break
    return frozenset(body_braces)

# Prefix immediately before `if (` indicating a value-expression context rather than a
# statement-level composition branch (e.g. `val x = if (...)`, `modifier = if (...)`,
# `return if (...)`, `-> if (...)`).
_VALUE_CONTEXT_PREFIX_RE = re.compile(r"(?:=|\breturn|->|\(|,|:|\?)\s*$")

# Composable invocation heuristic: PascalCase(...) / PascalCase { ... } or known
# composable content/layout lambda invocations.
_COMPOSABLE_CALL_RE = re.compile(
    r"\b(?:"
    r"[A-Z][A-Za-z0-9_]*\s*(?:<[^>]+>\s*)?[({]|"
    r"(?:render[A-Z][A-Za-z0-9_]*|content|dialogBody|body|header|footer|"
    r"[a-z][A-Za-z0-9_]*(?:Content|Body|Layout|Slot|Pane|Chrome|Header|Footer|"
    r"Sheet|Dialog|Overlay|Grid|List|Section|Panel))\s*\("
    r")"
)

# Non-composable PascalCase types/constructors that commonly appear in pure Modifier,
# PaddingValues, Arrangement, Alignment, or event-handling branches.
_NON_COMPOSABLE_PASCAL_RE = re.compile(
    r"^(?:"
    r"Modifier|PaddingValues|Arrangement|Alignment|Color|Dp|Sp|TextStyle|"
    r"WindowInsets|WindowInsetsSides|Constraints|IntOffset|Offset|Size|Rect|"
    r"RoundedCornerShape|CircleShape|RectangleShape|BorderStroke|"
    r"Key|KeyEvent|KeyEventType|Configuration|Intent|Uri|File|String|"
    r"List|MutableList|Map|MutableMap|Set|MutableSet|Pair|Triple|"
    r"Unit|Boolean|Int|Float|Double|Long|Short|Byte|Char|"
    r"Exception|IllegalStateException|IllegalArgumentException"
    r")\b"
)

# Detects `val <name> = remember(...) { ... movableContentOf ... }` declarations.
_MOVABLE_DECL_RE = re.compile(
    r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*remember\b[^{]*\{[^}]*\bmovableContentOf\b",
    re.DOTALL,
)


@dataclass(frozen=True)
class BranchSwapFinding:
    rel_path: str
    line: int
    kind: str  # "if-else" or "complementary-if"
    condition: str
    pair_line: int | None = None

    def format_diagnostic(self) -> str:
        pair_suffix = f" (paired with line {self.pair_line})" if self.pair_line else ""
        return (
            f"{self.rel_path}:{self.line}: unguarded {self.kind} composition branch swap "
            f"on `{self.condition}`{pair_suffix} without movableContentOf. "
            f"Keep a single stable tree around the content slot or wrap the moved slot in "
            f"`remember {{ movableContentOf {{ ... }} }}`."
        )


def _normalize_condition(cond: str) -> str:
    normalized = re.sub(r"\s+", " ", cond.strip())
    while (
        normalized.startswith("(")
        and normalized.endswith(")")
        and skip_balanced_parens(normalized, 0) == len(normalized)
    ):
        normalized = normalized[1:-1].strip()
    return normalized


def _is_complementary_condition(cond_a: str, cond_b: str) -> bool:
    norm_a = _normalize_condition(cond_a)
    norm_b = _normalize_condition(cond_b)
    if not norm_a or not norm_b:
        return False
    if norm_a.startswith("!") and _normalize_condition(norm_a[1:]) == norm_b:
        return True
    if norm_b.startswith("!") and _normalize_condition(norm_b[1:]) == norm_a:
        return True
    return False


def _has_composable_ui(body: str) -> bool:
    for match in _COMPOSABLE_CALL_RE.finditer(body):
        token = match.group(0).strip()
        if _NON_COMPOSABLE_PASCAL_RE.match(token):
            continue
        return True
    return False


def _is_guarded_by_movable_content(
    branch_a: str,
    branch_b: str,
    movable_names: frozenset[str],
) -> bool:
    if not movable_names:
        return False
    for name in movable_names:
        pattern = re.compile(rf"\b{re.escape(name)}\s*\(")
        if pattern.search(branch_a) and pattern.search(branch_b):
            return True
    return False


def _skip_whitespace(text: str, pos: int, end: int) -> int:
    while pos < end and text[pos] in " \t\r\n":
        pos += 1
    return pos


def _pair_complementary_ifs(
    single_ifs: Sequence[tuple[int, str, str]],
    rel_path: str,
    movable_names: frozenset[str],
    findings: list[BranchSwapFinding],
) -> None:
    matched_indices: set[int] = set()
    for idx_a in range(len(single_ifs)):
        if idx_a in matched_indices:
            continue
        line_a, cond_a, body_a = single_ifs[idx_a]
        for idx_b in range(idx_a + 1, len(single_ifs)):
            if idx_b in matched_indices:
                continue
            line_b, cond_b, body_b = single_ifs[idx_b]
            if _is_complementary_condition(cond_a, cond_b):
                if not _is_guarded_by_movable_content(body_a, body_b, movable_names):
                    findings.append(
                        BranchSwapFinding(
                            rel_path=rel_path,
                            line=line_a,
                            kind="complementary-if",
                            condition=f"{_normalize_condition(cond_a)} / {_normalize_condition(cond_b)}",
                            pair_line=line_b,
                        )
                    )
                matched_indices.add(idx_a)
                matched_indices.add(idx_b)
                break


def _scan_block(
    source: str,
    masked: str,
    start: int,
    end: int,
    rel_path: str,
    movable_names: frozenset[str],
    brace_map: dict[int, int],
    paren_map: dict[int, int],
    fun_body_braces: frozenset[int],
    findings: list[BranchSwapFinding],
    function_single_ifs: list[tuple[int, str, str]] | None = None,
) -> None:
    pos = start
    local_single_ifs: list[tuple[int, str, str]] | None = (
        [] if function_single_ifs is None else None
    )
    active_single_ifs = function_single_ifs if function_single_ifs is not None else local_single_ifs
    # Tracks whether an ongoing `if (...) { ... } else if (...)` chain began in a value context.
    chain_value_context = False

    while pos < end:
        match = _BLOCK_TOKEN_RE.search(masked, pos, end)
        if match is None:
            break
        tok = match.group(0)
        tok_start = match.start()

        if tok == "}":
            chain_value_context = False
            pos = match.end()
            continue

        if tok == "{":
            chain_value_context = False
            close_brace = brace_map.get(tok_start, -1)
            if close_brace < 0 or close_brace > end:
                break
            if tok_start in fun_body_braces:
                fn_single_ifs: list[tuple[int, str, str]] = []
                _scan_block(
                    source,
                    masked,
                    tok_start + 1,
                    close_brace - 1,
                    rel_path,
                    movable_names,
                    brace_map,
                    paren_map,
                    fun_body_braces,
                    findings,
                    fn_single_ifs,
                )
                _pair_complementary_ifs(fn_single_ifs, rel_path, movable_names, findings)
            else:
                _scan_block(
                    source,
                    masked,
                    tok_start + 1,
                    close_brace - 1,
                    rel_path,
                    movable_names,
                    brace_map,
                    paren_map,
                    fun_body_braces,
                    findings,
                    function_single_ifs,
                )
            pos = close_brace
            continue

        # tok == "if"
        pre = masked[max(start, tok_start - 24) : tok_start].rstrip()
        is_else_if = pre.endswith("else") and (
            len(pre) == 4 or not (pre[-5].isalnum() or pre[-5] == "_")
        )
        is_value_context = (
            chain_value_context if is_else_if else bool(_VALUE_CONTEXT_PREFIX_RE.search(pre))
        )

        paren_pos = _skip_whitespace(masked, match.end(), end)
        if paren_pos >= end or masked[paren_pos] != "(":
            chain_value_context = False
            pos = match.end()
            continue

        close_paren = paren_map.get(paren_pos, -1)
        if close_paren < 0 or close_paren > end:
            chain_value_context = False
            pos = match.end()
            continue

        cond_raw = masked[paren_pos + 1 : close_paren - 1]
        then_brace = _skip_whitespace(masked, close_paren, end)
        if then_brace >= end or masked[then_brace] != "{":
            chain_value_context = False
            pos = close_paren
            continue

        end_then = brace_map.get(then_brace, -1)
        if end_then < 0 or end_then > end:
            chain_value_context = False
            pos = close_paren
            continue

        then_body = masked[then_brace + 1 : end_then - 1]
        _scan_block(
            source,
            masked,
            then_brace + 1,
            end_then - 1,
            rel_path,
            movable_names,
            brace_map,
            paren_map,
            fun_body_braces,
            findings,
            function_single_ifs,
        )

        after_then = _skip_whitespace(masked, end_then, end)
        has_else = (
            after_then + 4 <= end
            and masked.startswith("else", after_then)
            and (
                after_then + 4 >= end
                or not (masked[after_then + 4].isalnum() or masked[after_then + 4] == "_")
            )
        )

        if has_else:
            else_brace = _skip_whitespace(masked, after_then + 4, end)
            if else_brace < end and masked[else_brace] == "{":
                end_else = brace_map.get(else_brace, -1)
                if end_else > 0 and end_else <= end:
                    else_body = masked[else_brace + 1 : end_else - 1]
                    _scan_block(
                        source,
                        masked,
                        else_brace + 1,
                        end_else - 1,
                        rel_path,
                        movable_names,
                        brace_map,
                        paren_map,
                        fun_body_braces,
                        findings,
                        function_single_ifs,
                    )
                    if (
                        not is_value_context
                        and BRANCH_SWAP_CONDITION_RE.search(cond_raw)
                        and _has_composable_ui(then_body)
                        and _has_composable_ui(else_body)
                        and not _is_guarded_by_movable_content(then_body, else_body, movable_names)
                    ):
                        line = source.count("\n", 0, tok_start) + 1
                        findings.append(
                            BranchSwapFinding(
                                rel_path=rel_path,
                                line=line,
                                kind="if-else",
                                condition=_normalize_condition(cond_raw),
                            )
                        )
                    chain_value_context = False
                    pos = end_else
                    continue

        # Single `if (...) { ... }` without an `else` block: record as candidate for
        # function-scoped complementary `if (cond) { ... }` / `if (!cond) { ... }` pair detection.
        if (
            not has_else
            and not is_value_context
            and BRANCH_SWAP_CONDITION_RE.search(cond_raw)
            and _has_composable_ui(then_body)
            and active_single_ifs is not None
        ):
            line = source.count("\n", 0, tok_start) + 1
            active_single_ifs.append((line, cond_raw, then_body))

        chain_value_context = is_value_context if has_else else False
        pos = end_then

    if local_single_ifs is not None:
        _pair_complementary_ifs(local_single_ifs, rel_path, movable_names, findings)


def analyze_kotlin_source(source: str, rel_path: str) -> list[BranchSwapFinding]:
    """Scan a single Kotlin source string and return sorted branch-swap findings."""
    if not any(token in source for token in _FAST_CONDITION_SUBSTRINGS):
        return []
    if not BRANCH_SWAP_CONDITION_RE.search(source):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    movable_names = (
        frozenset(_MOVABLE_DECL_RE.findall(masked)) if "movableContentOf" in masked else frozenset()
    )
    brace_map = _build_delimiter_map(masked, _BRACE_RE, "{")
    paren_map = _build_delimiter_map(masked, _PAREN_RE, "(")
    fun_body_braces = _find_fun_body_braces(masked, paren_map)
    findings: list[BranchSwapFinding] = []
    _scan_block(
        source,
        masked,
        0,
        len(masked),
        rel_path,
        movable_names,
        brace_map,
        paren_map,
        fun_body_braces,
        findings,
    )
    findings.sort(key=lambda item: (item.line, item.kind, item.condition))
    return findings


def scan_repository(repo_root: Path) -> list[BranchSwapFinding]:
    """Scan all Kotlin files across discovered production Kotlin source roots."""
    production_roots = discover_production_kotlin_roots(repo_root)
    if not production_roots:
        return []
    all_findings: list[BranchSwapFinding] = []
    for rel_root in production_roots:
        root_dir = repo_root / rel_root
        if not root_dir.is_dir():
            continue
        for kt_file in sorted(root_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_path = kt_file.relative_to(repo_root).as_posix()
            source = kt_file.read_text(encoding="utf-8")
            all_findings.extend(analyze_kotlin_source(source, rel_path))
    return all_findings


def load_allowlist(allowlist_path: Path) -> tuple[dict[str, int], list[str]]:
    """Parse ``<repo-relative-path> <max_branch_swaps>`` entries from an allowlist file."""
    entries: dict[str, int] = {}
    errors: list[str] = []
    if not allowlist_path.is_file():
        return entries, [f"allowlist file is missing: {allowlist_path}"]

    for line_no, raw_line in enumerate(
        allowlist_path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = stripped.split()
        if len(parts) != 2:
            errors.append(
                f"{allowlist_path}:{line_no}: expected '<repo-relative-path> <count>', got {raw_line!r}"
            )
            continue
        rel_path, raw_count = parts
        try:
            count = int(raw_count)
        except ValueError:
            errors.append(
                f"{allowlist_path}:{line_no}: invalid integer count {raw_count!r} for {rel_path}"
            )
            continue
        if count <= 0:
            errors.append(
                f"{allowlist_path}:{line_no}: allowlist budget must be > 0 for {rel_path} (remove entry instead)"
            )
            continue
        if rel_path in entries:
            errors.append(f"{allowlist_path}:{line_no}: duplicate allowlist entry for {rel_path}")
            continue
        entries[rel_path] = count
    return entries, errors


def format_allowlist(findings: Sequence[BranchSwapFinding]) -> str:
    counts_by_file: dict[str, int] = {}
    for finding in findings:
        counts_by_file[finding.rel_path] = counts_by_file.get(finding.rel_path, 0) + 1
    lines = [ALLOWLIST_HEADER.rstrip("\n")]
    for rel_path in sorted(counts_by_file):
        lines.append(f"{rel_path} {counts_by_file[rel_path]}")
    return "\n".join(lines) + "\n"


def check_ime_branch_swaps(
    repo_root: Path,
    *,
    allowlist_path: Path | None = None,
    use_allowlist: bool = True,
) -> tuple[list[str], list[BranchSwapFinding]]:
    """Run the IME/soft-key/compact-scroll branch-swap check against ``repo_root``."""
    findings = scan_repository(repo_root)
    if not use_allowlist:
        return [f.format_diagnostic() for f in findings], findings

    resolved_allowlist = (
        allowlist_path if allowlist_path is not None else (repo_root / DEFAULT_ALLOWLIST_REL)
    )
    allowlist, parse_errors = load_allowlist(resolved_allowlist)
    errors: list[str] = list(parse_errors)

    findings_by_file: dict[str, list[BranchSwapFinding]] = {}
    for finding in findings:
        findings_by_file.setdefault(finding.rel_path, []).append(finding)

    for rel_path in sorted(findings_by_file):
        file_findings = findings_by_file[rel_path]
        budget = allowlist.get(rel_path, 0)
        if budget == 0:
            for finding in file_findings:
                errors.append(finding.format_diagnostic())
        elif len(file_findings) > budget:
            errors.append(
                f"{rel_path}: observed {len(file_findings)} unguarded branch swaps, "
                f"exceeding allowlist budget {budget}:"
            )
            for finding in file_findings:
                errors.append(f"  - {finding.format_diagnostic()}")

    # Downward-only ratchet: fail on stale entries whose count has decreased or reached 0.
    for rel_path in sorted(allowlist):
        budget = allowlist[rel_path]
        observed = len(findings_by_file.get(rel_path, ()))
        if observed < budget:
            if observed == 0:
                errors.append(
                    f"{rel_path}: stale allowlist entry (budget={budget}, observed=0). "
                    f"Remove it from {DEFAULT_ALLOWLIST_REL.as_posix()} to ratchet the baseline."
                )
            else:
                errors.append(
                    f"{rel_path}: allowlist budget={budget} exceeds observed={observed}. "
                    f"Lower the budget in {DEFAULT_ALLOWLIST_REL.as_posix()} to ratchet the baseline."
                )

    return errors, findings


def _default_repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Check production Kotlin source roots for unguarded IME, soft-key bar, "
            "compact unified scroll, and compact-height composition branch swaps "
            "without movableContentOf."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=_default_repo_root(),
        help="Path to the repository root (default: auto-detected).",
    )
    parser.add_argument(
        "--allowlist",
        type=Path,
        default=None,
        help=f"Optional path to the ratcheted allowlist file (default: {DEFAULT_ALLOWLIST_REL}).",
    )
    parser.add_argument(
        "--no-allowlist",
        action="store_true",
        help="Ignore the allowlist and report every candidate unguarded branch swap.",
    )
    parser.add_argument(
        "--write-allowlist",
        action="store_true",
        help="Write the current observed findings to the allowlist file and exit 0.",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    allowlist_path = (
        args.allowlist.resolve()
        if args.allowlist is not None
        else (repo_root / DEFAULT_ALLOWLIST_REL)
    )

    if args.write_allowlist:
        findings = scan_repository(repo_root)
        allowlist_path.write_text(format_allowlist(findings), encoding="utf-8")
        print(
            f"[check_ime_branch_swaps] Wrote {len(findings)} findings across "
            f"{len({f.rel_path for f in findings})} files to {allowlist_path}"
        )
        return 0

    errors, findings = check_ime_branch_swaps(
        repo_root,
        allowlist_path=allowlist_path,
        use_allowlist=not args.no_allowlist,
    )
    if errors:
        for err in errors:
            print(f"check_ime_branch_swaps error: {err}", file=sys.stderr)
        return 1

    print(
        f"[check_ime_branch_swaps] OK: 0 unguarded new IME/compact-scroll branch swaps "
        f"({len(findings)} allowlisted legacy sites)."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
