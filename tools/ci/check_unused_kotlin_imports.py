#!/usr/bin/env python3
"""Fast static preflight guardrail detecting unused imports in Kotlin files.

Scans all discovered Kotlin source roots (production, test, benchmark, and
fixture roots via `tools/ci/kotlin_source_roots.py`) before slower
Gradle/Spotless tasks run, flagging unused single-symbol imports while ignoring:
  - wildcard imports (`import foo.*`)
  - Kotlin implicit operator/convention functions (`getValue`, `setValue`,
    `provideDelegate`, `plus`, `component1`, `iterator`, `invoke`, etc.)
  - imports referenced in KDoc symbol links (`[Symbol]`, `[pkg.Symbol]`) and
    type-referencing KDoc tags (`@see`, `@throws`, `@exception`) inside
    `/** ... */` blocks (ignoring plain KDoc prose and backticked code spans)
  - imports referenced in string templates (`$name`, `${expr}`) inside regular
    or triple-quoted string literals
  - generated files matching `GeneratedCanonical*.kt` (matching build.gradle.kts)
"""

from __future__ import annotations

import argparse
from collections.abc import Sequence
from dataclasses import dataclass
import re
import sys
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_source_roots import discover_kotlin_source_roots

# Kotlin operator / convention functions that may be invoked implicitly by syntax
# without spelling out the identifier name (matches ktlint NoUnusedImportsRule).
KOTLIN_IMPLICIT_OPERATOR_NAMES = frozenset(
    {
        # Property delegation
        "getValue",
        "setValue",
        "provideDelegate",
        # Iteration
        "iterator",
        "hasNext",
        "next",
        # Unary operators
        "unaryPlus",
        "unaryMinus",
        "not",
        "inc",
        "dec",
        # Binary arithmetic & range operators
        "plus",
        "minus",
        "times",
        "div",
        "rem",
        "mod",
        "rangeTo",
        "rangeUntil",
        # Augmented assignment operators
        "plusAssign",
        "minusAssign",
        "timesAssign",
        "divAssign",
        "remAssign",
        "modAssign",
        # Membership, indexing, invocation, comparison
        "contains",
        "get",
        "set",
        "invoke",
        "compareTo",
        "equals",
    }
)

_COMPONENT_OPERATOR_RE = re.compile(r"^component[1-9]\d*$")

_IMPORT_LINE_RE = re.compile(
    r"^\s*import\s+"
    r"(?P<fqn>(?:`[^`\n]+`|[^\W\d]\w*)(?:\.(?:`[^`\n]+`|[^\W\d]\w*|\*))*)"
    r"(?:\s+as\s+(?P<alias>`[^`\n]+`|[^\W\d]\w*))?"
    r"\s*;?\s*(?://.*)?$"
)
_PACKAGE_LINE_RE = re.compile(r"^\s*package\s+")
_IDENT_RE = re.compile(r"`([^`\n]+)`|([^\W\d]\w*)")
_SPECIAL_START_RE = re.compile(r'//|/\*|"""|"|`|\'')
_KDOC_QUALIFIED_IDENT_PATTERN = r"(?:`[^`\n]+`|[^\W\d]\w*)(?:\.(?:`[^`\n]+`|[^\W\d]\w*))*"
_KDOC_BRACKET_LINK_RE = re.compile(
    r"\[\s*(?P<ref>" + _KDOC_QUALIFIED_IDENT_PATTERN + r")\s*\](?![(\[])"
)
_KDOC_TAG_REF_RE = re.compile(
    r"^\s*@(?:see|throws|exception)\s+(?:\[\s*)?(?P<ref>"
    + _KDOC_QUALIFIED_IDENT_PATTERN
    + r")(?:\s*\])?(?=$|[\s.,;:)!?\]])"
)
_KDOC_FENCE_RE = re.compile(r"^\s*(```+|~~~+)")


@dataclass(frozen=True)
class ImportEntry:
    line: int
    fqn: str
    alias: str | None
    symbol: str


def is_implicit_operator_name(name: str) -> bool:
    """Return True if *name* is a Kotlin operator/convention that can be invoked implicitly."""
    return name in KOTLIN_IMPLICIT_OPERATOR_NAMES or _COMPONENT_OPERATOR_RE.match(name) is not None


def _strip_backticks(ident: str) -> str:
    if len(ident) >= 2 and ident[0] == "`" and ident[-1] == "`":
        return ident[1:-1]
    return ident


def _scan_backtick_ident(source: str, start: int) -> int:
    """Scan a Kotlin backticked identifier starting at `` ` ``.

    Stops at the closing `` ` `` or at the end of the line so a malformed
    unclosed backtick cannot swallow subsequent lines.
    """
    n = len(source)
    i = start + 1
    while i < n:
        ch = source[i]
        if ch == "`":
            return i + 1
        if ch == "\n":
            return i
        i += 1
    return n


def _mask_span_preserving_newlines(span: str) -> str:
    nl_count = span.count("\n")
    if nl_count == 0:
        return " "
    return " " + "\n" * nl_count + " "


def _mask_comments_and_strings(source: str) -> str:
    """Mask Kotlin comments and string/char literals while preserving newlines and backticked identifiers."""
    n = len(source)
    i = 0
    out: list[str] = []

    while i < n:
        match = _SPECIAL_START_RE.search(source, i)
        if match is None:
            out.append(source[i:])
            break
        start = match.start()
        if start > i:
            out.append(source[i:start])
        token = match.group(0)
        if token == "//":
            nl = source.find("\n", start + 2)
            if nl < 0:
                break
            out.append("\n")
            i = nl + 1
        elif token == "/*":
            _, end = _scan_block_comment(source, start)
            out.append(_mask_span_preserving_newlines(source[start:end]))
            i = end
        elif token == '"""':
            _, end = _scan_triple_string(source, start)
            out.append(_mask_span_preserving_newlines(source[start:end]))
            i = end
        elif token == '"':
            _, end = _scan_regular_string(source, start)
            out.append(_mask_span_preserving_newlines(source[start:end]))
            i = end
        elif token == "`":
            end = _scan_backtick_ident(source, start)
            out.append(source[start:end])
            i = end
        else:
            end = _skip_char_literal(source, start)
            out.append(_mask_span_preserving_newlines(source[start:end]))
            i = end

    return "".join(out)


def parse_imports(source: str) -> tuple[list[ImportEntry], set[int]]:
    """Parse single-symbol import lines from *source*.

    Returns (imports, header_line_numbers) where header_line_numbers contains
    1-based line numbers of package and import directives to exclude from usage
    scanning.
    """
    imports: list[ImportEntry] = []
    header_lines: set[int] = set()
    masked = _mask_comments_and_strings(source)

    for line_no, masked_line in enumerate(masked.splitlines(), start=1):
        if _PACKAGE_LINE_RE.match(masked_line):
            header_lines.add(line_no)
            continue
        match = _IMPORT_LINE_RE.match(masked_line)
        if match is not None:
            header_lines.add(line_no)
            fqn = match.group("fqn")
            if fqn.endswith(".*"):
                continue
            alias_raw = match.group("alias")
            alias = _strip_backticks(alias_raw) if alias_raw else None
            raw_symbol = alias_raw if alias_raw else fqn.rsplit(".", 1)[-1]
            symbol = _strip_backticks(raw_symbol)
            imports.append(ImportEntry(line=line_no, fqn=fqn, alias=alias, symbol=symbol))

    return imports, header_lines


def _extract_template_expr(source: str, start: int) -> tuple[str, int]:
    """Extract text inside a `${...}` string template expression starting at `{`."""
    n = len(source)
    i = start + 1
    depth = 1
    parts: list[str] = []

    while i < n and depth > 0:
        ch = source[i]
        if ch == "{":
            depth += 1
            parts.append(ch)
            i += 1
        elif ch == "}":
            depth -= 1
            if depth > 0:
                parts.append(ch)
            i += 1
        elif ch == "`":
            end = _scan_backtick_ident(source, i)
            parts.append(source[i:end])
            i = end
        elif ch == '"' and source[i : i + 3] == '"""':
            nested, i = _scan_triple_string(source, i)
            parts.append(" ")
            parts.append(nested)
            parts.append(" ")
        elif ch == '"':
            nested, i = _scan_regular_string(source, i)
            parts.append(" ")
            parts.append(nested)
            parts.append(" ")
        elif ch == "'":
            i = _skip_char_literal(source, i)
            parts.append(" ")
        elif ch == "/" and i + 1 < n and source[i + 1] == "/":
            nl = source.find("\n", i + 2)
            i = n if nl < 0 else nl
        elif ch == "/" and i + 1 < n and source[i + 1] == "*":
            _, i = _scan_block_comment(source, i)
            parts.append(" ")
        else:
            parts.append(ch)
            i += 1

    return "".join(parts), i


def _scan_regular_string(source: str, start: int) -> tuple[str, int]:
    """Scan a `"..."` literal starting at `"`, returning extracted template expressions and next index."""
    n = len(source)
    i = start + 1
    exprs: list[str] = []

    while i < n:
        ch = source[i]
        if ch == "\\":
            i += 2
            continue
        if ch == '"':
            return " ".join(exprs), i + 1
        if ch == "$" and i + 1 < n:
            nxt = source[i + 1]
            if nxt == "{":
                expr, i = _extract_template_expr(source, i + 1)
                exprs.append(expr)
                continue
            if nxt.isalpha() or nxt == "_":
                j = i + 2
                while j < n and (source[j].isalnum() or source[j] == "_"):
                    j += 1
                exprs.append(source[i + 1 : j])
                i = j
                continue
        i += 1

    return " ".join(exprs), n


def _scan_triple_string(source: str, start: int) -> tuple[str, int]:
    """Scan a `\"\"\"...\"\"\"` literal starting at `\"\"\"`, returning extracted template expressions and next index."""
    n = len(source)
    i = start + 3
    exprs: list[str] = []

    while i < n:
        if source[i : i + 3] == '"""':
            # Kotlin allows 4+ consecutive quotes at the end of a raw string; consume up to closing """
            end = i + 3
            while end < n and source[end] == '"':
                end += 1
            return " ".join(exprs), end
        ch = source[i]
        if ch == "$" and i + 1 < n:
            nxt = source[i + 1]
            if nxt == "{":
                expr, i = _extract_template_expr(source, i + 1)
                exprs.append(expr)
                continue
            if nxt.isalpha() or nxt == "_":
                j = i + 2
                while j < n and (source[j].isalnum() or source[j] == "_"):
                    j += 1
                exprs.append(source[i + 1 : j])
                i = j
                continue
        i += 1

    return " ".join(exprs), n


def _skip_char_literal(source: str, start: int) -> int:
    n = len(source)
    i = start + 1
    while i < n:
        ch = source[i]
        if ch == "\\":
            if i + 1 < n and source[i + 1] == "\n":
                return i + 1
            i += 2
            continue
        if ch == "'":
            return i + 1
        if ch == "\n":
            return i
        i += 1
    return n


def _extract_kdoc_references(comment: str) -> str:
    """Extract only KDoc symbol links and type-referencing tag symbols from a `/** ... */` block.

    Matches ktlint's `no-unused-imports` KDoc semantics:
      - Bracketed KDoc symbol links (`[Symbol]`, `[pkg.Symbol]`, `[Symbol.member]`,
        and the target `[Target]` in `[label][Target]`), excluding Markdown URLs
        (`[text](https://...)`) and reference link labels (`[label][Target]`).
      - KDoc type-referencing tags (`@see`, `@throws`, `@exception`), extracting
        only the referenced symbol and ignoring trailing prose.
      - Ignores plain KDoc prose, fenced code blocks, and inline backticked code spans.
    """
    inner = comment[3:-2] if comment.endswith("*/") else comment[3:]
    refs: list[str] = []
    in_fence = False
    fence_char = ""
    fence_len = 0

    for raw_line in inner.splitlines():
        line = raw_line.lstrip()
        if line.startswith("*"):
            line = line[1:]
            if line.startswith(" "):
                line = line[1:]

        fence_match = _KDOC_FENCE_RE.match(line)
        if fence_match is not None:
            marker = fence_match.group(1)
            if not in_fence:
                in_fence = True
                fence_char = marker[0]
                fence_len = len(marker)
            elif marker[0] == fence_char and len(marker) >= fence_len:
                in_fence = False
            continue
        if in_fence:
            continue

        tag_match = _KDOC_TAG_REF_RE.match(line)
        scan_start = 0
        if tag_match is not None:
            refs.append(tag_match.group("ref"))
            scan_start = tag_match.end()

        # Scan the remainder of the line left-to-right, skipping inline backtick
        # code spans so `` `[Foo]` `` and `` `Foo` `` do not count as KDoc links.
        i = scan_start
        n = len(line)
        while i < n:
            ch = line[i]
            if ch == "`":
                tick_end = i + 1
                while tick_end < n and line[tick_end] == "`":
                    tick_end += 1
                ticks = line[i:tick_end]
                close_idx = line.find(ticks, tick_end)
                if close_idx < 0:
                    break
                i = close_idx + len(ticks)
                continue
            if ch == "[":
                link_match = _KDOC_BRACKET_LINK_RE.match(line, i)
                if link_match is not None:
                    refs.append(link_match.group("ref"))
                    i = link_match.end()
                    continue
            i += 1

    return " ".join(refs) if refs else " "


def _scan_block_comment(source: str, start: int) -> tuple[str, int]:
    """Scan a Kotlin block comment (supporting nesting).

    Returns (preserved_text, next_index). For KDoc (`/** ... */`) blocks, only
    bracketed KDoc symbol links (`[...]`) and `@see`/`@throws`/`@exception`
    symbol references are preserved so plain KDoc prose and inline code spans
    do not suppress unused-import violations; regular `/* ... */` comments are
    stripped.
    """
    n = len(source)
    is_kdoc = source[start : start + 3] == "/**" and source[start : start + 4] != "/**/"
    depth = 1
    i = start + 2
    while i < n and depth > 0:
        if source[i : i + 2] == "/*":
            depth += 1
            i += 2
        elif source[i : i + 2] == "*/":
            depth -= 1
            i += 2
        else:
            i += 1
    if is_kdoc:
        return _extract_kdoc_references(source[start:i]), i
    return " ", i


def extract_searchable_body(source: str, header_lines: set[int]) -> str:
    """Return searchable text from *source* excluding package/import headers,
    regular comments, and non-template string literal text, while preserving
    code, KDoc comments, and string template expressions.
    """
    body_lines = [
        "" if line_no in header_lines else raw_line
        for line_no, raw_line in enumerate(source.splitlines(), start=1)
    ]
    body = "\n".join(body_lines)

    n = len(body)
    i = 0
    out: list[str] = []

    while i < n:
        match = _SPECIAL_START_RE.search(body, i)
        if match is None:
            out.append(body[i:])
            break
        start = match.start()
        if start > i:
            out.append(body[i:start])
        token = match.group(0)
        if token == "//":
            nl = body.find("\n", start + 2)
            out.append("\n")
            i = n if nl < 0 else nl + 1
        elif token == "/*":
            kept, i = _scan_block_comment(body, start)
            out.append(" ")
            out.append(kept)
            out.append(" ")
        elif token == '"""':
            kept, i = _scan_triple_string(body, start)
            out.append(" ")
            out.append(kept)
            out.append(" ")
        elif token == '"':
            kept, i = _scan_regular_string(body, start)
            out.append(" ")
            out.append(kept)
            out.append(" ")
        elif token == "`":
            end = _scan_backtick_ident(body, start)
            out.append(body[start:end])
            i = end
        else:
            i = _skip_char_literal(body, start)
            out.append(" ")

    return "".join(out)


def find_unused_imports(source: str) -> list[ImportEntry]:
    """Return unused (or exact-duplicate) ImportEntry items in *source*."""
    imports, header_lines = parse_imports(source)
    if not imports:
        return []

    searchable = extract_searchable_body(source, header_lines)
    referenced_identifiers: set[str] = set()
    for match in _IDENT_RE.finditer(searchable):
        ident = match.group(1) if match.group(1) is not None else match.group(2)
        if ident:
            referenced_identifiers.add(ident)

    unused: list[ImportEntry] = []
    seen_exact: set[tuple[str, str | None]] = set()
    for entry in imports:
        key = (entry.fqn, entry.alias)
        if key in seen_exact:
            unused.append(entry)
            continue
        seen_exact.add(key)

        if is_implicit_operator_name(entry.symbol):
            continue
        if entry.symbol not in referenced_identifiers:
            unused.append(entry)

    return unused


def find_unused_import_violations(source: str, repo_rel_path: str) -> list[str]:
    """Return formatted violation strings for unused imports in a single Kotlin file."""
    violations: list[str] = []
    for entry in find_unused_imports(source):
        rendered = f"{entry.fqn} as {entry.alias}" if entry.alias else entry.fqn
        violations.append(f"{repo_rel_path}:{entry.line}: unused import '{rendered}'")
    return violations


def prune_unused_imports(source: str) -> tuple[str, list[ImportEntry]]:
    """Remove unused (or exact-duplicate) import lines from *source*.

    Preserves original line endings and trailing newline behavior.
    Returns ``(updated_source, removed_entries)``.
    """
    unused = find_unused_imports(source)
    if not unused:
        return source, []

    unused_lines = {entry.line for entry in unused}
    kept_lines = [
        raw_line
        for line_no, raw_line in enumerate(source.splitlines(keepends=True), start=1)
        if line_no not in unused_lines
    ]
    return "".join(kept_lines), unused


def _resolve_target_kt_files(repo_root: Path, files: Sequence[Path] | None) -> list[Path]:
    """Return sorted Kotlin files to inspect (either explicit *files* or all discovered roots)."""
    if files:
        resolved_files: list[Path] = []
        seen: set[Path] = set()
        for raw_path in files:
            candidate = raw_path if raw_path.is_absolute() else (repo_root / raw_path)
            resolved = candidate.resolve()
            if (
                resolved in seen
                or not resolved.is_file()
                or resolved.suffix != ".kt"
                or resolved.name.startswith("GeneratedCanonical")
            ):
                continue
            seen.add(resolved)
            resolved_files.append(resolved)
        resolved_files.sort(key=lambda p: p.as_posix())
        return resolved_files

    kt_files: list[Path] = []
    for source_root in discover_kotlin_source_roots(repo_root):
        root_dir = repo_root / source_root.rel_path
        if not root_dir.is_dir():
            continue
        kt_files.extend(
            sorted(
                (p for p in root_dir.rglob("*.kt") if p.is_file() and not p.name.startswith("GeneratedCanonical")),
                key=lambda p: p.relative_to(repo_root).as_posix(),
            )
        )
    return kt_files


def _display_rel_path(path: Path, repo_root: Path) -> str:
    try:
        return path.relative_to(repo_root).as_posix()
    except ValueError:
        return path.as_posix()


def check_files(
    repo_root: Path,
    files: Sequence[Path] | None = None,
    *,
    fix: bool = False,
) -> tuple[list[str], int, int]:
    """Check (and optionally prune) unused imports across *files* or all discovered roots.

    Returns ``(violations, files_scanned, imports_removed)``.
    When *fix* is True, unused import lines are removed in-place and ``violations`` is empty
    for all successfully pruned imports.
    """
    violations: list[str] = []
    files_scanned = 0
    imports_removed = 0

    for kt_file in _resolve_target_kt_files(repo_root, files):
        files_scanned += 1
        rel_path = _display_rel_path(kt_file, repo_root)
        source = kt_file.read_text(encoding="utf-8")
        if fix:
            updated, removed = prune_unused_imports(source)
            if removed:
                kt_file.write_text(updated, encoding="utf-8")
                imports_removed += len(removed)
        else:
            violations.extend(find_unused_import_violations(source, rel_path))

    return violations, files_scanned, imports_removed


def check_repo(repo_root: Path) -> tuple[list[str], int]:
    """Scan all discovered Kotlin source roots (production and test) under *repo_root*.

    Returns (violations, files_scanned).
    """
    violations, files_scanned, _ = check_files(repo_root, files=None, fix=False)
    return violations, files_scanned


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Detect (and optionally prune) unused imports in Kotlin source files."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    parser.add_argument(
        "--fix",
        action="store_true",
        help="Prune unused import lines in-place instead of only reporting them.",
    )
    parser.add_argument(
        "files",
        nargs="*",
        type=Path,
        help="Optional Kotlin file paths to scope checking/fixing (relative to --repo-root or absolute).",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, files_scanned, imports_removed = check_files(
        repo_root,
        files=args.files or None,
        fix=args.fix,
    )
    if args.fix:
        print(
            f"[check_unused_kotlin_imports] Fixed: removed {imports_removed} unused import(s) "
            f"across {files_scanned} Kotlin file(s)."
        )
        return 0

    if violations:
        for err in violations:
            sys.stderr.write(f"check_unused_kotlin_imports error: {err}\n")
        return 1

    print(
        f"[check_unused_kotlin_imports] OK: 0 unused imports across {files_scanned} Kotlin file(s)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
