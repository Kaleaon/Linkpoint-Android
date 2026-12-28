#!/usr/bin/env python3
"""Fast static preflight guardrail detecting unused imports in production Kotlin files.

Scans all discovered production Kotlin source roots (via
`tools/ci/kotlin_source_roots.py`) before slower Gradle/Spotless tasks run,
flagging unused single-symbol imports while ignoring:
  - wildcard imports (`import foo.*`)
  - Kotlin implicit operator/convention functions (`getValue`, `setValue`,
    `provideDelegate`, `plus`, `component1`, `iterator`, `invoke`, etc.)
  - imports referenced in KDoc comments (`/** ... */`)
  - imports referenced in string templates (`$name`, `${expr}`) inside regular
    or triple-quoted string literals
  - generated files matching `GeneratedCanonical*.kt` (matching build.gradle.kts)
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import re
import sys
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_source_roots import discover_production_kotlin_roots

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


def _scan_block_comment(source: str, start: int) -> tuple[str, int]:
    """Scan a Kotlin block comment (supporting nesting).

    Returns (preserved_text, next_index). KDoc (`/** ... */`) content is
    preserved so KDoc symbol references count as import usages; regular
    `/* ... */` comments are stripped.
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
        return source[start:i], i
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


def check_repo(repo_root: Path) -> tuple[list[str], int]:
    """Scan all existing production Kotlin roots under *repo_root* for unused imports.

    Returns (violations, files_scanned).
    """
    violations: list[str] = []
    files_scanned = 0

    for rel_root in discover_production_kotlin_roots(repo_root):
        root_dir = repo_root / rel_root
        if not root_dir.is_dir():
            continue
        kt_files = sorted(
            (p for p in root_dir.rglob("*.kt") if p.is_file() and not p.name.startswith("GeneratedCanonical")),
            key=lambda p: p.relative_to(repo_root).as_posix(),
        )
        for kt_file in kt_files:
            files_scanned += 1
            rel_path = kt_file.relative_to(repo_root).as_posix()
            source = kt_file.read_text(encoding="utf-8")
            violations.extend(find_unused_import_violations(source, rel_path))

    return violations, files_scanned


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Detect unused imports in production Kotlin source files."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, files_scanned = check_repo(repo_root)
    if violations:
        for err in violations:
            sys.stderr.write(f"check_unused_kotlin_imports error: {err}\n")
        return 1

    print(
        f"[check_unused_kotlin_imports] OK: 0 unused imports across {files_scanned} production Kotlin file(s)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
