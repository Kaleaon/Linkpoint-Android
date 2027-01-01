#!/usr/bin/env python3
"""CI static guardrail rejecting unweighted multi-child Row(Arrangement.SpaceBetween) layouts.

Scans all production Kotlin source roots discovered via
``tools/ci/kotlin_source_roots.py`` for ``Row(...)`` calls using
``Arrangement.SpaceBetween`` without ``Modifier.weight(...)`` that contain two
or more direct text or control child composables (including children inside
top-level ``if``/``else``/``when``/``for`` blocks).

``FlowRow`` and ``ThemedFlowActionRow`` wrap cleanly at compact widths and
large font scales and are explicitly ignored.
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

_ROW_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])Row\s*\(")
_SPACE_BETWEEN_RE = re.compile(r"\bArrangement\s*\.\s*SpaceBetween\b")
_WEIGHT_MODIFIER_RE = re.compile(r"\.\s*weight\s*\(")
_IDENT_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")

# Direct text and interactive control composables that clip or crush siblings
# when placed unweighted inside Row(Arrangement.SpaceBetween) at 320dp / 2.0x.
TEXT_OR_CONTROL_COMPOSABLES: frozenset[str] = frozenset(
    {
        "Text",
        "BasicText",
        "ThemedSectionTitle",
        "ThemedStatusBadge",
        "Button",
        "OutlinedButton",
        "TextButton",
        "FilledTonalButton",
        "ElevatedButton",
        "ThemedButton",
        "IconButton",
        "FilledIconButton",
        "OutlinedIconButton",
        "ThemedIconButton",
        "ThemedFilledTonalIconButton",
        "Checkbox",
        "Switch",
        "ThemedSwitch",
        "RadioButton",
        "Slider",
        "ThemedSlider",
        "AssistChip",
        "FilterChip",
        "InputChip",
        "SuggestionChip",
        "ThemedChip",
        "ThemedToggleChip",
    }
)

_CONTROL_FLOW_KEYWORDS: frozenset[str] = frozenset({"if", "else", "when", "for", "while"})


@dataclass(frozen=True)
class UnweightedSpaceBetweenFinding:
    """A single unweighted multi-child Row(Arrangement.SpaceBetween) violation."""

    rel_path: str
    line: int
    children: tuple[str, ...]

    def format_error(self) -> str:
        joined = ", ".join(self.children)
        return (
            f"{self.rel_path}:{self.line}: unweighted Row(Arrangement.SpaceBetween) "
            f"with {len(self.children)} text/control children ({joined}). "
            "Use ThemedAdaptiveKeyValueRow for label-value pairs, ThemedFlowActionRow "
            "for wrapping multi-child rows, or add Modifier.weight(...) on flexible children."
        )


def _find_matching_brace(masked: str, open_brace: int) -> int:
    depth = 0
    length = len(masked)
    i = open_brace
    while i < length:
        ch = masked[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _collect_direct_text_or_control_children(masked: str, block_start: int, block_end: int) -> list[str]:
    """Collect direct text/control composable calls in ``masked[block_start+1:block_end]``.

    Descends into top-level ``if``/``else``/``when``/``for``/``while`` blocks so
    conditional siblings (e.g. ``Text(...)`` followed by ``if (dirty) { Text(...) }``)
    are counted, while skipping nested layout containers (e.g. ``Column { ... }``,
    ``Box { ... }``, ``ThemedSurface { ... }``).
    """
    children: list[str] = []
    i = block_start + 1
    while i < block_end:
        ch = masked[i]
        if ch in " \t\r\n;":
            i += 1
            continue
        if ch == "(":
            close_p = skip_balanced_parens(masked, i)
            i = close_p + 1 if close_p >= 0 else block_end
            continue
        if ch == "{":
            close_b = _find_matching_brace(masked, i)
            if close_b < 0 or close_b >= block_end:
                break
            children.extend(_collect_direct_text_or_control_children(masked, i, close_b))
            i = close_b + 1
            continue
        m = _IDENT_RE.match(masked, i)
        if not m:
            i += 1
            continue
        ident = m.group(0)
        j = m.end()
        k = j
        while k < block_end and masked[k] in " \t\r\n":
            k += 1

        if ident in _CONTROL_FLOW_KEYWORDS:
            # Skip optional condition parens `if (...)` / `when (...)` / `for (...)`
            if k < block_end and masked[k] == "(":
                close_p = skip_balanced_parens(masked, k)
                if close_p < 0 or close_p >= block_end:
                    break
                k = close_p + 1
                while k < block_end and masked[k] in " \t\r\n":
                    k += 1
            if k < block_end and masked[k] == "{":
                close_b = _find_matching_brace(masked, k)
                if close_b < 0 or close_b >= block_end:
                    break
                children.extend(_collect_direct_text_or_control_children(masked, k, close_b))
                i = close_b + 1
                continue
            i = k
            continue

        # Check if this identifier is a call `Ident(...)` or `Ident { ... }`
        if k < block_end and masked[k] in "({":
            if ident in TEXT_OR_CONTROL_COMPOSABLES:
                children.append(ident)
            if masked[k] == "(":
                close_p = skip_balanced_parens(masked, k)
                if close_p < 0 or close_p >= block_end:
                    break
                k = close_p + 1
                while k < block_end and masked[k] in " \t\r\n":
                    k += 1
            # Skip any trailing lambda of this composable call (do not descend into
            # nested containers like Column/Row/Box/ThemedSurface)
            if k < block_end and masked[k] == "{":
                close_b = _find_matching_brace(masked, k)
                if close_b < 0 or close_b >= block_end:
                    break
                i = close_b + 1
                continue
            i = k
            continue

        i = j
    return children


def scan_kotlin_source(raw: str, rel_path: str) -> list[UnweightedSpaceBetweenFinding]:
    """Scan a single Kotlin source string for unweighted Row(Arrangement.SpaceBetween) sites."""
    if "SpaceBetween" not in raw:
        return []
    masked = mask_kotlin_strings_and_comments_fast(raw)
    findings: list[UnweightedSpaceBetweenFinding] = []
    for match in _ROW_CALL_RE.finditer(masked):
        open_p = match.end() - 1
        close_p = skip_balanced_parens(masked, open_p)
        if close_p < 0:
            continue
        args = masked[open_p + 1 : close_p]
        if not _SPACE_BETWEEN_RE.search(args):
            continue
        k = close_p + 1
        while k < len(masked) and masked[k] in " \t\r\n":
            k += 1
        if k >= len(masked) or masked[k] != "{":
            continue
        close_b = _find_matching_brace(masked, k)
        if close_b < 0:
            continue
        body = masked[k + 1 : close_b]
        if _WEIGHT_MODIFIER_RE.search(body):
            continue
        children = _collect_direct_text_or_control_children(masked, k, close_b)
        if len(children) >= 2:
            line_no = raw.count("\n", 0, match.start()) + 1
            findings.append(
                UnweightedSpaceBetweenFinding(
                    rel_path=rel_path,
                    line=line_no,
                    children=tuple(children),
                )
            )
    return findings


def check_unweighted_space_between_rows(repo_root: Path) -> tuple[list[UnweightedSpaceBetweenFinding], int]:
    """Scan all production Kotlin source roots under *repo_root*.

    Returns ``(findings, scanned_file_count)``.
    """
    resolved_root = Path(repo_root).resolve()
    findings: list[UnweightedSpaceBetweenFinding] = []
    scanned_files = 0
    for source_root in discover_production_kotlin_roots(resolved_root):
        root_dir = source_root if source_root.is_absolute() else (resolved_root / source_root)
        if not root_dir.is_dir():
            continue
        for kt_path in sorted(root_dir.rglob("*.kt")):
            if not kt_path.is_file():
                continue
            scanned_files += 1
            raw = kt_path.read_text(encoding="utf-8")
            rel = kt_path.relative_to(resolved_root).as_posix()
            findings.extend(scan_kotlin_source(raw, rel))
    return findings, scanned_files


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Check production Kotlin UI files for unweighted multi-child Row(Arrangement.SpaceBetween) layouts."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory to scan (default: auto-detected repo root).",
    )
    args = parser.parse_args(argv)
    findings, scanned_files = check_unweighted_space_between_rows(args.repo_root)
    if findings:
        for finding in findings:
            print(f"check_unweighted_space_between_rows error: {finding.format_error()}", file=sys.stderr)
        print(
            f"check_unweighted_space_between_rows error: {len(findings)} unweighted "
            f"Row(Arrangement.SpaceBetween) layout(s) found across {scanned_files} file(s).",
            file=sys.stderr,
        )
        return 1
    print(
        f"[check_unweighted_space_between_rows] OK: 0 unweighted multi-child "
        f"Row(Arrangement.SpaceBetween) layouts across {scanned_files} production Kotlin file(s)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
