#!/usr/bin/env python3
"""CI guardrail enforcing a line-count ceiling on non-@Composable production Kotlin functions.

Scans all production Kotlin source roots discovered via ``kotlin_source_roots.py``
using lexer-aware masking (strings and comments masked while preserving offsets
and line numbers) and balanced parenthesis/brace scanning to measure every
non-``@Composable`` function from its ``fun`` declaration line through its closing
``}`` (or expression-body end) inclusive.

Excludes:
- ``@Composable`` functions (covered by ``tools/ci/check_composable_function_size.py``).
- GLSL shader-string template builders under ``.../gles/*Shader*.kt`` (such as
  ``GlesLitShaders.kt``, ``GlesLitExtShaders.kt``, ``GlesPostBloomShaders.kt``,
  and ``GlesTerrainAndWaterShaders.kt``).

Enforces a hard 500-line ceiling for all new or unlisted non-``@Composable``
functions and tracks pre-existing oversized functions in per-module downward-only
ratchet allowlist shards (``tools/ci/allowlists/kotlin_function_size/<module>.txt``)
so legacy functions can only shrink and stale or tightenable entries fail CI to
lock in progress.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_braces,
    skip_balanced_parens,
)
from kotlin_source_roots import discover_production_kotlin_roots  # noqa: E402

DEFAULT_MAX_LINES = 500
DEFAULT_ALLOWLIST_REL = Path("tools/ci/allowlists/kotlin_function_size")

ALLOWLIST_HEADER = """# Downward-only ratcheted baseline allowlist for legacy non-@Composable Kotlin
# functions exceeding the 500-line ceiling across production Kotlin source roots.
#
# Do NOT add new functions or increase line budgets here. Extract cohesive
# private or internal helpers so each non-@Composable function stays <= 500 lines.
#
# As legacy functions are decomposed, lower or remove the corresponding entry
# (or run `python3 tools/ci/check_kotlin_function_size.py --write-allowlist`).
#
# Format: <repo-relative-path>::<function_name> <max_lines>
"""

_COMPOSABLE_AT_RE = re.compile(r"@Composable\b")
_FUN_KEYWORD_RE = re.compile(r"\bfun\b")
_IDENT_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
_QUALIFIED_NAME_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_.]*")
_GLSL_SHADER_BUILDER_FILE_RE = re.compile(r"(?:^|/)gles/[^/]*Shaders?(?:Snippets)?\.kt$")

_FUN_MODIFIERS: frozenset[str] = frozenset(
    {
        "public",
        "private",
        "internal",
        "protected",
        "override",
        "open",
        "final",
        "abstract",
        "inline",
        "noinline",
        "crossinline",
        "infix",
        "operator",
        "tailrec",
        "external",
        "suspend",
        "actual",
        "expect",
    }
)

_ABSTRACT_DECL_NEXT_RE = re.compile(
    r"^(?:@|fun\b|val\b|var\b|class\b|interface\b|object\b|private\b|"
    r"internal\b|public\b|protected\b|override\b|suspend\b|inline\b|"
    r"open\b|abstract\b|final\b|operator\b|infix\b|tailrec\b|\})"
)

_EXPR_CONTINUATION_START_RE = re.compile(
    r"^(?:\?\.|\?:|\.|&&|\|\||==|!=|<=|>=|[+\-*/%<>]|"
    r"(?:else|catch|finally|as|is|in|or|and|shl|shr|ushr|xor)\b)"
)

_EXPR_CONTINUATION_END_TOKENS: tuple[str, ...] = (
    "->",
    "?.",
    "?:",
    "&&",
    "||",
    "==",
    "!=",
    "<=",
    ">=",
    "=",
    "+",
    "-",
    "*",
    "/",
    "%",
    "&",
    "|",
    "?",
    ":",
    ",",
    ".",
)

_EXPR_CONTINUATION_END_KEYWORDS: frozenset[str] = frozenset(
    {
        "return",
        "throw",
        "else",
        "in",
        "is",
        "as",
        "if",
        "when",
        "try",
    }
)


@dataclass(frozen=True)
class KotlinFunctionSpan:
    """Measured line span for a single production non-``@Composable`` function."""

    rel_path: str
    name: str
    start_line: int
    end_line: int

    @property
    def line_count(self) -> int:
        return self.end_line - self.start_line + 1

    @property
    def key(self) -> str:
        return f"{self.rel_path}::{self.name}"


def is_glsl_shader_builder_file(rel_path: str) -> bool:
    """Return True if ``rel_path`` is a GLSL shader-string builder file excluded from procedural caps."""
    normalized = rel_path.replace("\\", "/")
    return _GLSL_SHADER_BUILDER_FILE_RE.search(normalized) is not None


def _skip_whitespace(text: str, pos: int) -> int:
    n = len(text)
    while pos < n and text[pos] in " \t\r\n":
        pos += 1
    return pos


def _skip_angle_brackets(text: str, open_idx: int) -> int:
    """Advance past balanced ``< ... >`` starting at ``open_idx``, or return -1."""
    depth = 0
    i = open_idx
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth -= 1
            if depth == 0:
                return i + 1
        elif ch in "{};":
            return -1
        i += 1
    return -1


def _find_annotated_fun_offset(masked: str, after_composable_idx: int) -> int:
    """If ``@Composable`` annotates a ``fun`` declaration, return the offset of ``fun``, else -1."""
    n = len(masked)
    pos = _skip_whitespace(masked, after_composable_idx)
    while pos < n:
        ch = masked[pos]
        if ch == "@":
            pos += 1
            if pos < n and masked[pos] == "[":
                end_bracket = masked.find("]", pos + 1)
                if end_bracket < 0:
                    return -1
                pos = _skip_whitespace(masked, end_bracket + 1)
                continue
            q_match = _QUALIFIED_NAME_RE.match(masked, pos)
            if q_match is None:
                return -1
            pos = q_match.end()
            if pos < n and masked[pos] == ":":
                pos += 1
                q2 = _QUALIFIED_NAME_RE.match(masked, pos)
                if q2 is None:
                    return -1
                pos = q2.end()
            pos = _skip_whitespace(masked, pos)
            if pos < n and masked[pos] == "(":
                after_args = skip_balanced_parens(masked, pos)
                if after_args < 0:
                    return -1
                pos = _skip_whitespace(masked, after_args)
            continue

        ident_match = _IDENT_RE.match(masked, pos)
        if ident_match is None:
            return -1
        word = ident_match.group(0)
        if word == "fun":
            return pos
        if word in _FUN_MODIFIERS:
            pos = _skip_whitespace(masked, ident_match.end())
            continue
        return -1

    return -1


def _extract_fun_name_and_paren(masked: str, fun_offset: int) -> tuple[str, int] | None:
    """Extract ``(function_name, open_paren_idx)`` starting at ``fun_offset``.

    Returns ``None`` for ``fun interface`` declarations and anonymous functions
    (``fun(...)`` or ``fun Receiver.(...)``).
    """
    n = len(masked)
    pos = _skip_whitespace(masked, fun_offset + 3)

    # Skip functional interface declarations: `fun interface Foo`
    first_ident = _IDENT_RE.match(masked, pos)
    if first_ident is not None and first_ident.group(0) == "interface":
        return None

    if pos < n and masked[pos] == "<":
        after_type_params = _skip_angle_brackets(masked, pos)
        if after_type_params < 0:
            return None
        pos = _skip_whitespace(masked, after_type_params)

    last_ident: str | None = None
    last_was_ident = False
    while pos < n:
        ch = masked[pos]
        if ch == "(":
            if last_ident is not None and last_was_ident:
                return (last_ident, pos)
            return None
        if ch == "<":
            after_angles = _skip_angle_brackets(masked, pos)
            if after_angles < 0:
                return None
            pos = _skip_whitespace(masked, after_angles)
            last_was_ident = False
            continue
        if ch in ".?":
            pos = _skip_whitespace(masked, pos + 1)
            last_was_ident = False
            continue
        ident_match = _IDENT_RE.match(masked, pos)
        if ident_match is not None:
            last_ident = ident_match.group(0)
            last_was_ident = True
            pos = _skip_whitespace(masked, ident_match.end())
            continue
        return None
    return None


def _line_ends_with_continuation(line_prefix: str) -> bool:
    stripped = line_prefix.rstrip(" \t\r")
    if not stripped:
        return True
    for tok in _EXPR_CONTINUATION_END_TOKENS:
        if stripped.endswith(tok):
            return True
    # Check trailing keyword
    end_word_match = re.search(r"\b([A-Za-z_][A-Za-z0-9_]*)$", stripped)
    if end_word_match and end_word_match.group(1) in _EXPR_CONTINUATION_END_KEYWORDS:
        return True
    return False


def _find_expression_body_end(masked: str, eq_offset: int) -> int:
    """Find the inclusive end offset of a Kotlin expression-body function starting at ``=``."""
    n = len(masked)
    pos = eq_offset + 1
    paren = 0
    brace = 0
    bracket = 0
    last_non_ws = eq_offset
    line_start = eq_offset + 1

    while pos < n:
        ch = masked[pos]
        if ch == "(":
            paren += 1
            last_non_ws = pos
        elif ch == ")":
            if paren == 0:
                return last_non_ws
            paren -= 1
            last_non_ws = pos
        elif ch == "{":
            brace += 1
            last_non_ws = pos
        elif ch == "}":
            if brace == 0:
                return last_non_ws
            brace -= 1
            last_non_ws = pos
        elif ch == "[":
            bracket += 1
            last_non_ws = pos
        elif ch == "]":
            if bracket == 0:
                return last_non_ws
            bracket -= 1
            last_non_ws = pos
        elif ch == ";" and paren == 0 and brace == 0 and bracket == 0:
            return last_non_ws
        elif ch == "\n" and paren == 0 and brace == 0 and bracket == 0:
            line_text = masked[line_start:pos]
            look = _skip_whitespace(masked, pos + 1)
            if look >= n:
                return last_non_ws
            next_ch = masked[look]
            if next_ch == "}":
                return last_non_ws
            if not _line_ends_with_continuation(line_text):
                line_end = masked.find("\n", look)
                next_line = masked[look : n if line_end < 0 else line_end]
                if not _EXPR_CONTINUATION_START_RE.match(next_line):
                    return last_non_ws
            line_start = pos + 1
        elif ch not in " \t\r\n":
            last_non_ws = pos
        pos += 1

    return last_non_ws


def _line_number_at(source: str, offset: int) -> int:
    return source.count("\n", 0, max(0, offset)) + 1


def scan_kotlin_functions_in_source(
    source: str,
    rel_path: str,
) -> list[KotlinFunctionSpan]:
    """Return all non-``@Composable`` function spans found in ``source``."""
    if is_glsl_shader_builder_file(rel_path):
        return []
    if "fun" not in source:
        return []

    masked = mask_kotlin_strings_and_comments_fast(source)
    n = len(masked)

    composable_fun_offsets: set[int] = set()
    if "@Composable" in source:
        for match in _COMPOSABLE_AT_RE.finditer(masked):
            fun_offset = _find_annotated_fun_offset(masked, match.end())
            if fun_offset >= 0:
                composable_fun_offsets.add(fun_offset)

    spans: list[KotlinFunctionSpan] = []
    for match in _FUN_KEYWORD_RE.finditer(masked):
        fun_offset = match.start()
        if fun_offset in composable_fun_offsets:
            continue

        parsed = _extract_fun_name_and_paren(masked, fun_offset)
        if parsed is None:
            continue
        name, open_paren = parsed
        after_paren = skip_balanced_parens(masked, open_paren)
        if after_paren < 0:
            continue

        pos = after_paren
        body_end = -1
        while pos < n:
            ch = masked[pos]
            if ch == "{":
                end_brace = skip_balanced_braces(masked, pos)
                if end_brace > pos:
                    body_end = end_brace - 1
                break
            if ch == "=":
                body_end = _find_expression_body_end(masked, pos)
                break
            if ch == ";":
                break
            if ch == "\n":
                look = _skip_whitespace(masked, pos + 1)
                if look < n and masked[look] not in "{:=,->)":
                    if _ABSTRACT_DECL_NEXT_RE.match(masked[look:]):
                        break
            pos += 1

        if body_end < fun_offset:
            continue

        start_line = _line_number_at(source, fun_offset)
        end_line = _line_number_at(source, body_end)
        spans.append(
            KotlinFunctionSpan(
                rel_path=rel_path,
                name=name,
                start_line=start_line,
                end_line=end_line,
            )
        )

    return spans


def iter_production_kotlin_files(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative paths of all production ``.kt`` source files."""
    files: list[Path] = []
    for rel_root in discover_production_kotlin_roots(repo_root):
        abs_root = repo_root / rel_root
        if not abs_root.is_dir():
            continue
        for path in abs_root.rglob("*.kt"):
            if path.is_file():
                files.append(path.relative_to(repo_root))
    files.sort(key=lambda p: p.as_posix())
    return files


def module_for_allowlist_key(key: str) -> str | None:
    """Return the top-level Gradle module directory for `<repo-relative-path>::<fn>`."""
    rel_path = key.split("::", 1)[0].replace("\\", "/")
    parts = [part for part in rel_path.split("/") if part]
    if len(parts) < 2 or parts[0] in {".", ".."}:
        return None
    return parts[0]


def _parse_allowlist_file(
    file_path: Path,
    *,
    entries: dict[str, int],
    entry_sources: dict[str, Path],
    errors: list[str],
    expected_module: str | None = None,
) -> None:
    for line_no, raw_line in enumerate(
        file_path.read_text(encoding="utf-8").splitlines(),
        start=1,
    ):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = stripped.split()
        if len(parts) != 2 or "::" not in parts[0]:
            errors.append(
                f"{file_path.as_posix()}:{line_no}: malformed allowlist entry {raw_line!r} "
                f"(expected '<repo-relative-path>::<function_name> <max_lines>')."
            )
            continue
        key, raw_limit = parts
        try:
            limit = int(raw_limit)
        except ValueError:
            errors.append(
                f"{file_path.as_posix()}:{line_no}: invalid integer line cap {raw_limit!r} for {key}."
            )
            continue
        if limit <= 0:
            errors.append(
                f"{file_path.as_posix()}:{line_no}: line cap for {key} must be positive (got {limit})."
            )
            continue
        if expected_module is not None:
            actual_module = module_for_allowlist_key(key)
            if actual_module is None:
                errors.append(
                    f"{file_path.as_posix()}:{line_no}: allowlist entry `{key}` does not include "
                    f"a top-level Gradle module directory."
                )
            elif actual_module != expected_module:
                errors.append(
                    f"{file_path.as_posix()}:{line_no}: allowlist entry `{key}` belongs to module "
                    f"`{actual_module}` and must be placed in `{actual_module}.txt`, not `{file_path.name}`."
                )
        if key in entries:
            prev_source = entry_sources[key]
            if prev_source == file_path:
                errors.append(
                    f"{file_path.as_posix()}:{line_no}: duplicate allowlist entry for {key}."
                )
            else:
                errors.append(
                    f"{file_path.as_posix()}:{line_no}: duplicate allowlist entry for {key} "
                    f"(already defined in {prev_source.as_posix()})."
                )
            continue
        entries[key] = limit
        entry_sources[key] = file_path


def parse_allowlist(allowlist_path: Path) -> tuple[dict[str, int], list[str]]:
    """Parse a sharded allowlist directory or a single allowlist file.

    Returns ``(entries_by_key, parse_errors)``.
    """
    entries: dict[str, int] = {}
    entry_sources: dict[str, Path] = {}
    errors: list[str] = []
    if not allowlist_path.exists():
        return entries, errors

    if allowlist_path.is_file():
        _parse_allowlist_file(
            allowlist_path,
            entries=entries,
            entry_sources=entry_sources,
            errors=errors,
        )
        return entries, errors

    if allowlist_path.is_dir():
        for shard_file in sorted(allowlist_path.glob("*.txt"), key=lambda p: p.name):
            if not shard_file.is_file():
                continue
            _parse_allowlist_file(
                shard_file,
                entries=entries,
                entry_sources=entry_sources,
                errors=errors,
                expected_module=shard_file.stem,
            )
        return entries, errors

    errors.append(f"{allowlist_path.as_posix()}: allowlist path is neither a file nor a directory.")
    return entries, errors


def format_allowlist(oversized_by_key: dict[str, int]) -> str:
    """Format the canonical sorted allowlist file text."""
    lines = [ALLOWLIST_HEADER.rstrip("\n")]
    for key in sorted(oversized_by_key):
        lines.append(f"{key} {oversized_by_key[key]}")
    return "\n".join(lines) + "\n"


def write_allowlist(allowlist_path: Path, oversized_by_key: dict[str, int]) -> int:
    """Write allowlist entries either to a single file or to per-module shard files.

    Returns the number of files written.
    """
    if allowlist_path.is_file() or (not allowlist_path.exists() and allowlist_path.suffix == ".txt"):
        allowlist_path.parent.mkdir(parents=True, exist_ok=True)
        allowlist_path.write_text(format_allowlist(oversized_by_key), encoding="utf-8", newline="\n")
        return 1

    allowlist_path.mkdir(parents=True, exist_ok=True)
    by_module: dict[str, dict[str, int]] = {}
    for key, limit in oversized_by_key.items():
        module = module_for_allowlist_key(key)
        if module is None:
            raise ValueError(f"Cannot determine module shard for allowlist key: {key!r}")
        by_module.setdefault(module, {})[key] = limit

    active_names: set[str] = set()
    written = 0
    for module in sorted(by_module):
        shard_name = f"{module}.txt"
        active_names.add(shard_name)
        shard_path = allowlist_path / shard_name
        shard_path.write_text(
            format_allowlist(by_module[module]),
            encoding="utf-8",
            newline="\n",
        )
        written += 1

    for existing_shard in sorted(allowlist_path.glob("*.txt"), key=lambda p: p.name):
        if existing_shard.is_file() and existing_shard.name not in active_names:
            existing_shard.unlink()

    return written


def scan_repo_kotlin_functions(repo_root: Path) -> tuple[list[KotlinFunctionSpan], int]:
    """Scan all production Kotlin files under ``repo_root`` for non-``@Composable`` functions."""
    files = iter_production_kotlin_files(repo_root)
    all_spans: list[KotlinFunctionSpan] = []
    for rel_path in files:
        source = (repo_root / rel_path).read_text(encoding="utf-8")
        all_spans.extend(scan_kotlin_functions_in_source(source, rel_path.as_posix()))
    return all_spans, len(files)


def check_kotlin_function_sizes(
    repo_root: Path,
    *,
    max_lines: int = DEFAULT_MAX_LINES,
    allowlist_path: Path | None = None,
) -> tuple[list[str], int, int, dict[str, int]]:
    """Validate all production non-``@Composable`` functions against ``max_lines`` and the ratchet allowlist.

    Returns ``(violations, total_files_scanned, total_functions_scanned, current_oversized_by_key)``.
    """
    resolved_allowlist = (
        allowlist_path if allowlist_path is not None else (repo_root / DEFAULT_ALLOWLIST_REL)
    )
    allowlist, parse_errors = parse_allowlist(resolved_allowlist)
    violations: list[str] = list(parse_errors)

    all_spans, total_files = scan_repo_kotlin_functions(repo_root)
    oversized_spans = [span for span in all_spans if span.line_count > max_lines]

    current_oversized_by_key: dict[str, int] = {}
    for span in oversized_spans:
        prev = current_oversized_by_key.get(span.key, 0)
        if span.line_count > prev:
            current_oversized_by_key[span.key] = span.line_count

        allowed_cap = allowlist.get(span.key)
        if allowed_cap is None:
            violations.append(
                f"{span.rel_path}:{span.start_line}-{span.end_line} `{span.name}`: "
                f"{span.line_count} lines exceeds the {max_lines}-line non-@Composable ceiling. "
                f"Extract cohesive private or internal helpers to keep `{span.name}` "
                f"under {max_lines} lines."
            )
        elif span.line_count > allowed_cap:
            violations.append(
                f"{span.rel_path}:{span.start_line}-{span.end_line} `{span.name}`: "
                f"{span.line_count} lines exceeds its ratcheted allowlist cap of {allowed_cap} lines "
                f"(+{span.line_count - allowed_cap} lines). Extract cohesive private or internal helpers "
                f"instead of expanding oversized non-@Composable functions."
            )

    for key, allowed_cap in sorted(allowlist.items()):
        actual = current_oversized_by_key.get(key)
        if actual is None:
            violations.append(
                f"Stale allowlist entry `{key}` (cap {allowed_cap}): function no longer exceeds "
                f"{max_lines} lines or was removed. Remove it from "
                f"{DEFAULT_ALLOWLIST_REL.as_posix()} (or run `--write-allowlist`)."
            )
        elif actual < allowed_cap:
            violations.append(
                f"Allowlist entry `{key}` can be tightened from {allowed_cap} to {actual} lines. "
                f"Update {DEFAULT_ALLOWLIST_REL.as_posix()} (or run `--write-allowlist`) to lock in progress."
            )

    return violations, total_files, len(all_spans), current_oversized_by_key


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce a 500-line ceiling and downward-only ratchet on non-@Composable production Kotlin functions."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to the repository root (defaults to the repo containing this script).",
    )
    parser.add_argument(
        "--max-lines",
        type=int,
        default=DEFAULT_MAX_LINES,
        help=f"Maximum allowed lines for new/unlisted non-@Composable functions (default: {DEFAULT_MAX_LINES}).",
    )
    parser.add_argument(
        "--allowlist",
        type=Path,
        default=None,
        help=f"Path to the ratchet allowlist (default: <repo-root>/{DEFAULT_ALLOWLIST_REL.as_posix()}).",
    )
    parser.add_argument(
        "--write-allowlist",
        action="store_true",
        help="Write/refresh the ratchet allowlist from the current scan and exit 0.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()
    allowlist_path = (
        args.allowlist.resolve()
        if args.allowlist is not None
        else (repo_root / DEFAULT_ALLOWLIST_REL)
    )

    if args.write_allowlist:
        all_spans, total_files = scan_repo_kotlin_functions(repo_root)
        oversized: dict[str, int] = {}
        for span in all_spans:
            if span.line_count > args.max_lines:
                oversized[span.key] = max(oversized.get(span.key, 0), span.line_count)
        written_files = write_allowlist(allowlist_path, oversized)
        print(
            f"[check_kotlin_function_size] Wrote {len(oversized)} ratcheted non-@Composable "
            f"entry/entries across {total_files} production Kotlin file(s) to "
            f"{allowlist_path.as_posix()} ({written_files} file(s))."
        )
        return 0

    violations, total_files, total_functions, current_oversized = check_kotlin_function_sizes(
        repo_root=repo_root,
        max_lines=args.max_lines,
        allowlist_path=allowlist_path,
    )
    if violations:
        for violation in violations:
            sys.stderr.write(f"check_kotlin_function_size error: {violation}\n")
        return 1

    print(
        f"[check_kotlin_function_size] OK: {total_functions} non-@Composable function(s) across "
        f"{total_files} production Kotlin file(s) checked against {args.max_lines}-line ceiling "
        f"({len(current_oversized)} legacy ratcheted)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
