#!/usr/bin/env python3
"""CI guardrail validating Android AAPT2 string escaping and duplicate keys.

Inspects every `<string>`, `<plurals>/<item>`, `<string-array>/<item>`, and
`<item type="string">` entry under `app/src/main/res` and `wear/src/main/res`
using only the Python standard library.

Rejects:
- Unescaped single quotes (`'`) in unquoted values
- Even-backslash apostrophes (`\\'`, `\\\\'`, ...) in unquoted values
- Redundant multi-backslash apostrophes (`\\\'`, `\\\\\'`, ...)
- Unescaped double quotes (`"`) in unquoted values (or interior unescaped `"`
  in quoted values)
- Dangling trailing backslashes (odd trailing `\\`)
- Duplicate resource keys across split `strings*.xml` files (or within the
  same file) inside the same locale directory
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import sys
from xml.parsers import expat


@dataclass(frozen=True)
class StringEscapingViolation:
    file_path: Path
    line_number: int
    resource_key: str
    rule: str
    pattern: str
    message: str


@dataclass(frozen=True)
class _TextChunk:
    start_offset: int
    line_number: int
    text: str
    is_cdata: bool


def _line_for_offset(chunks: list[_TextChunk], char_offset: int) -> int:
    """Resolve the 1-based source line number for `char_offset` across chunks."""
    line_no = 1
    for chunk in chunks:
        end_offset = chunk.start_offset + len(chunk.text)
        if chunk.start_offset <= char_offset < end_offset:
            return chunk.line_number + chunk.text[: char_offset - chunk.start_offset].count("\n")
        line_no = chunk.line_number + chunk.text.count("\n")
    return line_no


def _make_snippet(text: str, char_offset: int, radius: int = 24) -> str:
    start = max(0, char_offset - radius)
    end = min(len(text), char_offset + radius + 1)
    snippet = text[start:end].replace("\n", "\\n")
    if start > 0:
        snippet = "..." + snippet
    if end < len(text):
        snippet = snippet + "..."
    return snippet


def _count_preceding_backslashes(text: str, index: int) -> int:
    count = 0
    pos = index - 1
    while pos >= 0 and text[pos] == "\\":
        count += 1
        pos -= 1
    return count


def _find_value_violations(
    chunks: list[_TextChunk],
) -> list[tuple[int, str, str, str]]:
    """Inspect collected text chunks for AAPT2 escaping violations.

    Returns a list of `(char_offset, rule, pattern, detail)` tuples.
    """
    if not chunks:
        return []

    full_text = "".join(chunk.text for chunk in chunks)
    if not full_text:
        return []

    if "'" not in full_text and '"' not in full_text and "\\" not in full_text:
        return []

    has_cdata = any(chunk.is_cdata for chunk in chunks)
    is_cdata_flags: list[bool] | None = None
    if has_cdata:
        is_cdata_flags = []
        for chunk in chunks:
            is_cdata_flags.extend([chunk.is_cdata] * len(chunk.text))

    # Determine whether the entire trimmed string is wrapped in an outer pair
    # of unescaped double quotes (AAPT2 quote mode for literal apostrophes /
    # whitespace preservation).
    stripped = full_text.strip()
    is_fully_quoted = False
    first_non_ws = -1
    last_non_ws = -1
    if len(stripped) >= 2 and stripped[0] == '"' and stripped[-1] == '"':
        first_non_ws = len(full_text) - len(full_text.lstrip())
        last_non_ws = len(full_text.rstrip()) - 1
        outer_in_cdata = is_cdata_flags is not None and (
            is_cdata_flags[first_non_ws] or is_cdata_flags[last_non_ws]
        )
        if not outer_in_cdata and _count_preceding_backslashes(full_text, last_non_ws) % 2 == 0:
            is_fully_quoted = True

    findings: list[tuple[int, str, str, str]] = []
    backslashes = 0
    for idx, ch in enumerate(full_text):
        if ch == "\\":
            backslashes += 1
            continue

        if ch == "'":
            if backslashes >= 3 and backslashes % 2 == 1:
                pattern = ("\\" * backslashes) + "'"
                findings.append(
                    (
                        idx,
                        "redundant_backslash_apostrophe",
                        pattern,
                        f"redundant multi-backslash apostrophe ({pattern}); use \\'",
                    )
                )
            elif not is_fully_quoted:
                if backslashes == 0:
                    findings.append(
                        (
                            idx,
                            "unescaped_single_quote",
                            "'",
                            "unescaped single quote (') in unquoted string; use \\' or wrap in double quotes",
                        )
                    )
                elif backslashes % 2 == 0:
                    pattern = ("\\" * backslashes) + "'"
                    findings.append(
                        (
                            idx,
                            "even_backslash_apostrophe",
                            pattern,
                            f"even-backslash apostrophe ({pattern}) in unquoted string; use \\'",
                        )
                    )
            backslashes = 0
        elif ch == '"':
            if is_fully_quoted and idx in (first_non_ws, last_non_ws):
                pass
            elif (is_cdata_flags is None or not is_cdata_flags[idx]) and backslashes % 2 == 0:
                pattern = ("\\" * backslashes) + '"'
                findings.append(
                    (
                        idx,
                        "unescaped_double_quote",
                        pattern,
                        f"unescaped double quote ({pattern}); escape as \\\"",
                    )
                )
            backslashes = 0
        else:
            backslashes = 0

    if backslashes % 2 == 1:
        pattern = "\\" * backslashes
        findings.append(
            (
                len(full_text) - 1,
                "dangling_trailing_backslash",
                pattern,
                f"dangling trailing backslash ({pattern})",
            )
        )

    return findings


def check_string_xml_content(
    xml_text: str,
    file_path: Path,
) -> tuple[list[StringEscapingViolation], list[tuple[str, str, int]]]:
    """Parse one Android strings XML document.

    Returns `(violations, declarations)` where `declarations` is a list of
    `(resource_type, resource_name, line_number)` entries defined in the file.
    """
    violations: list[StringEscapingViolation] = []
    declarations: list[tuple[str, str, int]] = []
    parser = expat.ParserCreate()

    tag_stack: list[tuple[str, dict[str, str]]] = []
    active_depth: int | None = None
    active_key: str = ""
    active_chunks: list[_TextChunk] = []
    active_len: int = 0
    in_cdata: bool = False

    def start_cdata() -> None:
        nonlocal in_cdata
        in_cdata = True

    def end_cdata() -> None:
        nonlocal in_cdata
        in_cdata = False

    def start_element(name: str, attrs: dict[str, str]) -> None:
        nonlocal active_depth, active_key, active_chunks, active_len
        parent_tag = tag_stack[-1][0] if tag_stack else None
        parent_attrs = tag_stack[-1][1] if tag_stack else {}
        tag_stack.append((name, attrs))

        if parent_tag == "resources":
            if name in ("string", "plurals", "string-array"):
                res_name = attrs.get("name", "")
                if res_name:
                    declarations.append((name, res_name, parser.CurrentLineNumber))
            elif name == "item" and attrs.get("type") == "string":
                res_name = attrs.get("name", "")
                if res_name:
                    declarations.append(("string", res_name, parser.CurrentLineNumber))

        if active_depth is not None:
            return

        if name == "string" and parent_tag == "resources":
            res_name = attrs.get("name", "<unnamed>")
            active_depth = len(tag_stack)
            active_key = f'<string name="{res_name}">'
            active_chunks = []
            active_len = 0
        elif name == "item" and parent_tag == "plurals":
            res_name = parent_attrs.get("name", "<unnamed>")
            qty = attrs.get("quantity", "<unknown>")
            active_depth = len(tag_stack)
            active_key = f'<plurals name="{res_name}"><item quantity="{qty}">'
            active_chunks = []
            active_len = 0
        elif name == "item" and parent_tag == "string-array":
            res_name = parent_attrs.get("name", "<unnamed>")
            active_depth = len(tag_stack)
            active_key = f'<string-array name="{res_name}"><item>'
            active_chunks = []
            active_len = 0
        elif name == "item" and parent_tag == "resources" and attrs.get("type") == "string":
            res_name = attrs.get("name", "<unnamed>")
            active_depth = len(tag_stack)
            active_key = f'<item type="string" name="{res_name}">'
            active_chunks = []
            active_len = 0

    def char_data(data: str) -> None:
        nonlocal active_len
        if active_depth is None or not data:
            return
        active_chunks.append(
            _TextChunk(
                start_offset=active_len,
                line_number=parser.CurrentLineNumber,
                text=data,
                is_cdata=in_cdata,
            )
        )
        active_len += len(data)

    def end_element(_name: str) -> None:
        nonlocal active_depth, active_key, active_chunks, active_len
        current_depth = len(tag_stack)
        if active_depth is not None and current_depth == active_depth:
            full_text = "".join(chunk.text for chunk in active_chunks)
            for char_offset, rule, pattern, detail in _find_value_violations(active_chunks):
                line_no = _line_for_offset(active_chunks, char_offset)
                snippet = _make_snippet(full_text, char_offset)
                violations.append(
                    StringEscapingViolation(
                        file_path=file_path,
                        line_number=line_no,
                        resource_key=active_key,
                        rule=rule,
                        pattern=pattern,
                        message=f'{detail} near "{snippet}"',
                    )
                )
            active_depth = None
            active_key = ""
            active_chunks = []
            active_len = 0
        if tag_stack:
            tag_stack.pop()

    parser.StartCdataSectionHandler = start_cdata
    parser.EndCdataSectionHandler = end_cdata
    parser.StartElementHandler = start_element
    parser.CharacterDataHandler = char_data
    parser.EndElementHandler = end_element
    parser.Parse(xml_text, True)
    return violations, declarations


def discover_string_xml_files(repo_root: Path) -> list[Path]:
    """Find all `values*/strings*.xml` files under `app/src/main/res` and `wear/src/main/res`."""
    res_dirs = [
        repo_root / "app/src/main/res",
        repo_root / "wear/src/main/res",
    ]
    files: list[Path] = []
    for res_dir in res_dirs:
        if not res_dir.is_dir():
            continue
        for candidate in res_dir.glob("values*/strings*.xml"):
            if candidate.is_file():
                files.append(candidate)

    files.sort(key=lambda p: p.relative_to(repo_root).as_posix())
    return files


def _rel_posix(path: Path, repo_root: Path) -> str:
    try:
        return path.resolve().relative_to(repo_root.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def check_repo_string_escaping(
    repo_root: Path,
) -> tuple[list[Path], list[StringEscapingViolation]]:
    """Validate all Android string XML catalogs in `repo_root`."""
    xml_files = discover_string_xml_files(repo_root)
    violations: list[StringEscapingViolation] = []
    seen_keys_by_dir: dict[Path, dict[tuple[str, str], tuple[Path, int]]] = {}

    for xml_path in xml_files:
        file_violations, declarations = check_string_xml_content(
            xml_path.read_text(encoding="utf-8"),
            xml_path,
        )
        violations.extend(file_violations)

        locale_dir = xml_path.parent
        locale_seen = seen_keys_by_dir.setdefault(locale_dir, {})
        for res_type, res_name, line_no in declarations:
            key = (res_type, res_name)
            first = locale_seen.get(key)
            if first is None:
                locale_seen[key] = (xml_path, line_no)
            else:
                first_path, first_line = first
                first_rel = _rel_posix(first_path, repo_root)
                violations.append(
                    StringEscapingViolation(
                        file_path=xml_path,
                        line_number=line_no,
                        resource_key=f'<{res_type} name="{res_name}">',
                        rule="duplicate_resource_key",
                        pattern=res_name,
                        message=(
                            f"duplicate resource key '{res_name}' in locale directory "
                            f"(first defined at {first_rel}:{first_line})"
                        ),
                    )
                )

    violations.sort(
        key=lambda v: (
            _rel_posix(v.file_path, repo_root),
            v.line_number,
            v.resource_key,
            v.rule,
        )
    )
    return xml_files, violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Validate Android strings*.xml catalogs under app/src/main/res and "
            "wear/src/main/res for AAPT2 escaping rules and duplicate resource keys."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    try:
        xml_files, violations = check_repo_string_escaping(repo_root)
    except (OSError, expat.ExpatError) as exc:
        print(f"check_android_string_escaping error: {exc}", file=sys.stderr)
        return 1

    if violations:
        for violation in violations:
            rel_display = _rel_posix(violation.file_path, repo_root)
            print(
                f"::error file={rel_display},line={violation.line_number},"
                f"title=Android string escaping violation ({violation.rule})::"
                f"{rel_display}:{violation.line_number} {violation.resource_key}: "
                f"{violation.message}",
                file=sys.stderr,
            )
            print(
                f"check_android_string_escaping error: {rel_display}:{violation.line_number}: "
                f"{violation.resource_key} [{violation.rule}] ({violation.pattern}): "
                f"{violation.message}",
                file=sys.stderr,
            )
        return 1

    print(
        f"[check_android_string_escaping] OK: {len(xml_files)} Android string XML "
        "catalogs passed AAPT2 string escaping and duplicate-key validation."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
