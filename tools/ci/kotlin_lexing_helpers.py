"""Shared Kotlin lexing, delimiter scanning, parameter parsing, and stability config helpers.

Standard-library-only module shared across CI static analysis scripts under ``tools/ci/``.
"""

from __future__ import annotations

from functools import lru_cache
from pathlib import Path
import re

_NON_NEWLINE_RE = re.compile(r"[^\n]+")

KOTLIN_TOKEN_RE = re.compile(
    r'"""[\s\S]*?"""'
    r'|"(?:\\.|[^"\\])*"'
    r"|'(?:\\.|[^'\\])*'"
    r"|//[^\n]*"
    r"|/\*[\s\S]*?\*/"
)

PACKAGE_DECL_RE = re.compile(r"^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)", re.MULTILINE)

COMPANION_OBJECT_RE = re.compile(r"\bcompanion\s+object\b")
FUN_KEYWORD_RE = re.compile(r"\bfun\b")
INIT_BLOCK_RE = re.compile(r"\binit\s*\{")
ACCESSOR_BLOCK_RE = re.compile(r"\b(?:get|set)\s*\([^)]*\)\s*\{")

COMPOSABLE_FUN_HEADER_RE = re.compile(
    r"@Composable\b"
    r"(?:(?![{};,]).|\n){0,400}?"
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?[A-Za-z_][A-Za-z0-9_]*\s*\("
)

_CLASS_BODY_TERMINATOR_RE = re.compile(
    r"^(?:public|internal|private|protected|override|data|sealed|enum|value|"
    r"open|abstract|final|inner|companion|class|interface|object|fun|val|var|"
    r"typealias|init|constructor|@|\})\b"
)

_MEMBER_START_RE = re.compile(
    r"^(?:public|internal|private|protected|override|open|abstract|final|data|sealed|enum|value|"
    r"inner|class|interface|object|companion|fun|val|var|typealias|init|constructor|@|})\b"
)

_STRIP_NEXT_TOKEN_RE = re.compile(
    r"\b(?:companion\s+object\b|init\s*\{|(?:get|set)\s*\([^)]*\)\s*\{|fun\b)"
)


def _lex_kotlin_strip(
    source: str,
    *,
    mask_strings: bool = False,
    preserve_offsets: bool = False,
) -> str:
    """Single-pass state-machine lexer for stripping Kotlin/Gradle comments and optional strings.

    Handles triple-quoted raw strings (including extra trailing quotes), double-quoted
    strings, single-quoted character/Groovy literals with backslash escapes, ``//`` line
    comments, and nested ``/* ... */`` block comments while preserving line numbers.
    """
    out: list[str] = []
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if source.startswith('"""', i):
            out.append("   " if mask_strings else '"""')
            i += 3
            while i < n:
                if source.startswith('"""', i):
                    while i + 3 < n and source[i + 3] == '"':
                        out.append(" " if mask_strings else source[i])
                        i += 1
                    out.append("   " if mask_strings else '"""')
                    i += 3
                    break
                if mask_strings:
                    out.append("\n" if source[i] == "\n" else " ")
                else:
                    out.append(source[i])
                i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            out.append(" " if mask_strings else ch)
            i += 1
            while i < n:
                c = source[i]
                if c == "\\" and i + 1 < n:
                    if mask_strings:
                        out.append(" ")
                        out.append("\n" if source[i + 1] == "\n" else " ")
                    else:
                        out.append(c)
                        out.append(source[i + 1])
                    i += 2
                    continue
                if mask_strings:
                    out.append("\n" if c == "\n" else " ")
                else:
                    out.append(c)
                i += 1
                if c == quote:
                    break
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "/":
            start = i
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            if preserve_offsets:
                out.append(" " * (i - start))
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "*":
            depth = 1
            i += 2
            out.append("  " if preserve_offsets else " ")
            while i < n and depth > 0:
                if source[i] == "/" and i + 1 < n and source[i + 1] == "*":
                    depth += 1
                    if preserve_offsets:
                        out.append("  ")
                    i += 2
                elif source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    depth -= 1
                    if preserve_offsets:
                        out.append("  ")
                    i += 2
                else:
                    if source[i] == "\n":
                        out.append("\n")
                    elif preserve_offsets:
                        out.append(" ")
                    i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def strip_kotlin_comments(source: str, *, preserve_offsets: bool = False) -> str:
    """Strip // and nested /* ... */ comments while preserving string/char literals and newlines."""
    return _lex_kotlin_strip(source, mask_strings=False, preserve_offsets=preserve_offsets)


def strip_kotlin_comments_and_strings(source: str, *, preserve_offsets: bool = False) -> str:
    """Strip comments and mask string/char literals with spaces while preserving newlines."""
    return _lex_kotlin_strip(source, mask_strings=True, preserve_offsets=preserve_offsets)


@lru_cache(maxsize=16)
def strip_kotlin_comments_preserving_strings(source: str) -> str:
    """Strip // and nested /* ... */ comments while preserving strings, newlines, and offsets."""
    return _lex_kotlin_strip(source, mask_strings=False, preserve_offsets=True)


@lru_cache(maxsize=16)
def mask_kotlin_strings_and_comments_fast(source: str) -> str:
    """Replace comments and string/char literals with spaces while preserving line numbers and indices."""

    def _replace(match: re.Match[str]) -> str:
        token = match.group(0)
        if "\n" not in token:
            return " " * len(token)
        return _NON_NEWLINE_RE.sub(lambda m: " " * len(m.group(0)), token)

    return KOTLIN_TOKEN_RE.sub(_replace, source)


def skip_balanced_parens(text: str, open_idx: int) -> int:
    """Return index immediately after the matching ')' for text[open_idx] == '(', or -1."""
    depth = 0
    i = open_idx
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return -1


def skip_balanced_braces(text: str, open_idx: int) -> int:
    """Return index immediately after the matching '}' for text[open_idx] == '{', or -1."""
    depth = 0
    i = open_idx
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return -1


def split_top_level_commas(text: str) -> list[tuple[int, str]]:
    """Split text on top-level commas, returning (start_offset, segment) pairs."""
    segments: list[tuple[int, str]] = []
    paren = brace = bracket = angle = 0
    seg_start = 0
    for idx, ch in enumerate(text):
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif ch == "<":
            angle += 1
        elif ch == ">":
            angle = max(0, angle - 1)
        elif ch == "," and paren == 0 and brace == 0 and bracket == 0 and angle == 0:
            segments.append((seg_start, text[seg_start:idx]))
            seg_start = idx + 1
    if seg_start < len(text):
        segments.append((seg_start, text[seg_start:]))
    return segments


def strip_top_level_default_value(param_decl: str) -> str:
    """Strip any top-level `= defaultExpr` from a Kotlin parameter declaration."""
    paren = brace = bracket = angle = 0
    for idx, ch in enumerate(param_decl):
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif ch == "<":
            angle += 1
        elif ch == ">":
            angle = max(0, angle - 1)
        elif ch == "=" and paren == 0 and brace == 0 and bracket == 0 and angle == 0:
            return param_decl[:idx]
    return param_decl


def find_top_level_colon(param_decl: str) -> int:
    """Find the first top-level ':' separating a parameter name from its type."""
    paren = brace = bracket = angle = 0
    for idx, ch in enumerate(param_decl):
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif ch == "<":
            angle += 1
        elif ch == ">":
            angle = max(0, angle - 1)
        elif ch == ":" and paren == 0 and brace == 0 and bracket == 0 and angle == 0:
            return idx
    return -1


COMPOSE_STABILITY_CONF_DIR_REL_PATH = Path("config/compose-stability")
COMPOSE_STABILITY_LEGACY_CONF_REL_PATH = Path("compose_stability.conf")


def load_compose_stability_config(config_path: Path) -> list[tuple[int, str]]:
    """Parse a Compose stability .conf file into [(line_no, entry), ...] ignoring comments and blanks."""
    entries: list[tuple[int, str]] = []
    for line_no, raw_line in enumerate(
        config_path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("//"):
            continue
        entries.append((line_no, stripped))
    return entries


def discover_compose_stability_config_files(repo_root: Path) -> list[Path]:
    """Discover per-module Compose stability config files under config/compose-stability/.

    Falls back to a legacy root compose_stability.conf only if config/compose-stability/
    does not exist (for isolated synthetic unit-test fixtures).
    """
    config_dir = repo_root / COMPOSE_STABILITY_CONF_DIR_REL_PATH
    if config_dir.is_dir():
        return sorted(
            (p for p in config_dir.glob("*.conf") if p.is_file()),
            key=lambda p: p.name,
        )
    legacy_path = repo_root / COMPOSE_STABILITY_LEGACY_CONF_REL_PATH
    if legacy_path.is_file():
        return [legacy_path]
    return []


def load_compose_stability_configs(repo_root: Path) -> list[tuple[str, int, str]]:
    """Load all Compose stability config files into [(repo_rel_path, line_no, entry), ...]."""
    results: list[tuple[str, int, str]] = []
    for config_path in discover_compose_stability_config_files(repo_root):
        rel_path = config_path.relative_to(repo_root).as_posix()
        for line_no, entry in load_compose_stability_config(config_path):
            results.append((rel_path, line_no, entry))
    return results


def is_package_level_wildcard(entry: str) -> bool:
    """Return True if a compose_stability.conf entry is a forbidden package-level wildcard.

    Sealed/type-level nested wildcards (e.g. ``app.linkpoint.core.model.AppearanceSyncState.*``)
    are allowed because the segment immediately before ``.*`` starts with an uppercase
    type identifier.
    """
    if "*" not in entry:
        return False
    if "**" in entry or not entry.endswith(".*"):
        return True
    prefix = entry[:-2]
    last_segment = prefix.rsplit(".", 1)[-1] if "." in prefix else prefix
    return not last_segment or not last_segment[0].isupper()


def _find_class_body_open_brace(masked: str, start_idx: int) -> int:
    """Return the index of the opening '{' for an optional class body, or -1."""
    n = len(masked)
    pos = start_idx
    while pos < n:
        ch = masked[pos]
        if ch == "{":
            return pos
        if ch == ";":
            return -1
        if ch == "\n":
            lookahead = pos + 1
            while lookahead < n and masked[lookahead] in " \t\r\n":
                lookahead += 1
            if lookahead >= n:
                return -1
            if masked[lookahead] != "{":
                line_end = masked.find("\n", lookahead)
                next_line = masked[lookahead : n if line_end < 0 else line_end]
                if _CLASS_BODY_TERMINATOR_RE.match(next_line):
                    return -1
        pos += 1
    return -1


def extract_class_body_span(masked: str, start_idx: int) -> tuple[int, int] | None:
    """Return (open_brace_idx, end_idx_exclusive) for an optional class body after a header."""
    open_brace = _find_class_body_open_brace(masked, start_idx)
    if open_brace < 0:
        return None
    end_idx = skip_balanced_braces(masked, open_brace)
    return (open_brace, end_idx if end_idx > open_brace else len(masked))


def extract_class_body_after(masked: str, start_idx: int) -> str:
    """Extract the optional `{ ... }` class body immediately following a class header."""
    open_brace = _find_class_body_open_brace(masked, start_idx)
    if open_brace < 0:
        return ""
    end_idx = skip_balanced_braces(masked, open_brace)
    return masked[open_brace + 1 : end_idx - 1] if end_idx > open_brace else masked[open_brace + 1 :]


def skip_fun_declaration(text: str, start_idx: int) -> int:
    """Advance past a `fun` declaration (header + block or expression body)."""
    n = len(text)
    pos = start_idx
    angle = 0
    while pos < n:
        ch = text[pos]
        if ch == "<":
            angle += 1
        elif ch == ">":
            angle = max(0, angle - 1)
        elif ch == "(" and angle == 0:
            close_paren = skip_balanced_parens(text, pos)
            pos = close_paren if close_paren > pos else n
            break
        elif ch in "{;\n" and angle == 0:
            break
        pos += 1
    scan = pos
    while scan < n:
        ch = text[scan]
        if ch == "{":
            end_idx = skip_balanced_braces(text, scan)
            return end_idx if end_idx > scan else n
        if ch == "=":
            expr_pos = scan + 1
            paren = brace = bracket = 0
            while expr_pos < n:
                ech = text[expr_pos]
                if ech == "(":
                    paren += 1
                elif ech == ")":
                    paren = max(0, paren - 1)
                elif ech == "{":
                    brace += 1
                elif ech == "}":
                    if brace == 0 and paren == 0 and bracket == 0:
                        return expr_pos
                    brace = max(0, brace - 1)
                elif ech == "[":
                    bracket += 1
                elif ech == "]":
                    bracket = max(0, bracket - 1)
                elif ech == "\n" and paren == 0 and brace == 0 and bracket == 0:
                    look = expr_pos + 1
                    while look < n and text[look] in " \t\r":
                        look += 1
                    if look < n:
                        line_end = text.find("\n", look)
                        next_line = text[look : n if line_end < 0 else line_end]
                        if _MEMBER_START_RE.match(next_line):
                            return look
                expr_pos += 1
            return expr_pos
        if ch == ";":
            return scan + 1
        if ch == "\n":
            look = scan + 1
            while look < n and text[look] in " \t\r\n":
                look += 1
            if look < n and text[look] != "{":
                line_end = text.find("\n", look)
                next_line = text[look : n if line_end < 0 else line_end]
                if _MEMBER_START_RE.match(next_line):
                    return look
        scan += 1
    return n


def strip_class_body_noise(body: str, *, strip_fun_declarations: bool) -> str:
    """Strip companion objects, init/accessor blocks, and method code from a masked class body.

    Preserves stored member properties (``val``/``var``) and nested class declarations.
    When ``strip_fun_declarations`` is True, entire ``fun`` declarations (including
    parameters, return types, block bodies, and expression bodies) are stripped so helper
    methods like ``fun encode(): ByteArray`` do not cause false positives. When False,
    only ``{ ... }`` method block bodies are stripped while preserving function headers
    and expression-body functions.
    """
    out: list[str] = []
    i = 0
    n = len(body)
    while i < n:
        tok = _STRIP_NEXT_TOKEN_RE.search(body, i)
        if tok is None:
            out.append(body[i:])
            break
        pos = tok.start()
        if pos > i:
            out.append(body[i:pos])
        i = pos

        comp_match = COMPANION_OBJECT_RE.match(body, i)
        if comp_match is not None:
            p = comp_match.end()
            while p < n and body[p] not in "{;\n":
                p += 1
            while p < n and body[p] in " \t\r\n":
                p += 1
            if p < n and body[p] == "{":
                end_idx = skip_balanced_braces(body, p)
                i = end_idx if end_idx > p else n
                out.append(" ")
                continue

        init_match = INIT_BLOCK_RE.match(body, i)
        if init_match is not None:
            brace_idx = init_match.end() - 1
            end_idx = skip_balanced_braces(body, brace_idx)
            i = end_idx if end_idx > brace_idx else n
            out.append(" ")
            continue

        accessor_match = ACCESSOR_BLOCK_RE.match(body, i)
        if accessor_match is not None:
            brace_idx = accessor_match.end() - 1
            end_idx = skip_balanced_braces(body, brace_idx)
            i = end_idx if end_idx > brace_idx else n
            out.append(" ")
            continue

        fun_match = FUN_KEYWORD_RE.match(body, i)
        if fun_match is not None:
            if strip_fun_declarations:
                i = skip_fun_declaration(body, fun_match.end())
                out.append(" ")
                continue

            # Strip only `{ ... }` block bodies while preserving headers and expression bodies.
            scan_pos = fun_match.end()
            angle = 0
            while scan_pos < n:
                ch = body[scan_pos]
                if ch == "<":
                    angle += 1
                elif ch == ">":
                    angle = max(0, angle - 1)
                elif ch == "(" and angle == 0:
                    close_paren = skip_balanced_parens(body, scan_pos)
                    scan_pos = close_paren if close_paren > scan_pos else n
                    break
                elif ch in "{;\n" and angle == 0:
                    break
                scan_pos += 1

            scan = scan_pos
            stripped_block = False
            while scan < n:
                ch = body[scan]
                if ch == "{":
                    end_idx = skip_balanced_braces(body, scan)
                    out.append(body[i:scan])
                    out.append(" ")
                    i = end_idx if end_idx > scan else n
                    stripped_block = True
                    break
                if ch == "=" or ch == ";":
                    break
                if ch == "\n":
                    look = scan + 1
                    while look < n and body[look] in " \t\r\n":
                        look += 1
                    if look < n and body[look] != "{":
                        line_end = body.find("\n", look)
                        next_line = body[look : n if line_end < 0 else line_end]
                        if _MEMBER_START_RE.match(next_line):
                            break
                scan += 1
            if stripped_block:
                continue

        out.append(body[i : tok.end()])
        i = tok.end()
    return "".join(out)
