#!/usr/bin/env python3
"""Static preflight drift check for compose_stability.conf.

Validates compose_stability.conf against Kotlin sources across the 5 non-Compose
library modules (:core, :world, :viewer-contracts, :viewer-data, :media-audio)
and the 2 Compose consumer modules (:app, :wear) using only the Python 3
standard library.

Enforces four invariants:
  1. No package-level wildcards in compose_stability.conf (only explicit types
     and sealed-type subtype wildcards such as ``Package.SealedType.*``).
  2. No stale or duplicate entries in compose_stability.conf (every entry must
     match a declared type in the 5 non-Compose library modules, and every
     ``Type.*`` wildcard must match a declared sealed type).
  3. Complete coverage of immutable ``data class``, ``sealed class``, and
     ``sealed interface`` models from the 5 non-Compose library modules used in
     :app or :wear ``@Composable`` parameter signatures (unless listed in the
     structured intentional exclusion registry), including ``Type.*`` wildcards
     for sealed types.
  4. No unsound mutable/stateful entries in compose_stability.conf: rejects any
     listed type that is intentionally excluded or declares ``var`` properties,
     primitive/unsigned/object arrays, mutable collections, NIO buffers,
     atomics, ``Flow``/``Channel`` fields, or ``Bitmap`` fields.
"""

from __future__ import annotations

import argparse
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path
import re
import sys

COMPOSE_STABILITY_CONF_REL_PATH = Path("compose_stability.conf")

NON_COMPOSE_LIBRARY_MODULES: tuple[tuple[str, Path], ...] = (
    (":core", Path("core/src/main/kotlin")),
    (":world", Path("world/src/main/kotlin")),
    (":viewer-contracts", Path("viewer-contracts/src/main/kotlin")),
    (":viewer-data", Path("viewer-data/src/main/kotlin")),
    (":media-audio", Path("media-audio/src/main/kotlin")),
)

COMPOSE_CONSUMER_MODULES: tuple[tuple[str, Path], ...] = (
    (":app", Path("app/src/main/kotlin")),
    (":wear", Path("wear/src/main/kotlin")),
)

# Structured exclusion registry matching the intentionally excluded mutable,
# array-backed, or Bitmap-backed models documented in compose_stability.conf.
INTENTIONAL_EXCLUSIONS: dict[str, str] = {
    "app.linkpoint.core.model.AbuseReportRequest": "ByteArray screenshot payload",
    "app.linkpoint.core.model.TerrainInfo": "FloatArray heightmap",
    "app.linkpoint.core.model.RegionInfo": "references TerrainInfo (FloatArray heightmap)",
    "app.linkpoint.core.model.InventoryState": "mutable @Volatile landmark index cache",
    "app.linkpoint.core.model.OutfitActionResult": (
        "mutable private var _noticeAlreadyEmitted in BlockedByRlva/Failed subtypes"
    ),
    "app.linkpoint.core.model.ParcelOverlayGrid": "ByteArray overlay grid",
    "app.linkpoint.viewer.world.ReplayMicroVideoClip": "ByteArray MP4 payload",
    "app.linkpoint.viewer.data.OutfitAppearanceSnapshot": (
        "ByteArray visualParams/textureEntryBytes payloads"
    ),
    "app.linkpoint.viewer.data.SnapshotAttachment": "ByteArray textureEntryBytes payload",
    "app.linkpoint.viewer.data.SafDocumentReadResult": "ByteArray SAF payload",
    "app.linkpoint.viewer.data.DecodedMapTile": "Bitmap-backed map tile",
}

_KOTLIN_TOKEN_RE = re.compile(
    r'"""[\s\S]*?"""'
    r'|"(?:\\.|[^"\\])*"'
    r"|'(?:\\.|[^'\\])*'"
    r"|//[^\n]*"
    r"|/\*[\s\S]*?\*/"
)

_PACKAGE_DECL_RE = re.compile(r"^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)", re.MULTILINE)
_IMPORT_DECL_RE = re.compile(
    r"^\s*import\s+([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*(?:\.\*)?)"
    r"(?:\s+as\s+([A-Za-z_][A-Za-z0-9_]*))?",
    re.MULTILINE,
)

# Top-level type declarations (line starts at column 0 after masking comments).
_TOP_LEVEL_DATA_CLASS_RE = re.compile(
    r"^(?:public\s+)?data\s+class\s+([A-Z][A-Za-z0-9_]*)\s*(?:<[^>]+>)?\s*\(",
    re.MULTILINE,
)
_TOP_LEVEL_SEALED_TYPE_RE = re.compile(
    r"^(?:public\s+)?sealed\s+(class|interface)\s+([A-Z][A-Za-z0-9_]*)\b",
    re.MULTILINE,
)
_TOP_LEVEL_ANY_TYPE_RE = re.compile(
    r"^(?:(?:public|internal|private)\s+)?"
    r"(?:(?:open|abstract|final|sealed|data|enum|value|annotation|fun|expect|actual)\s+)*"
    r"(?:class|interface|object|typealias)\s+([A-Z][A-Za-z0-9_]*)\b",
    re.MULTILINE,
)

_COMPANION_OBJECT_RE = re.compile(r"\bcompanion\s+object\b")
_FUN_KEYWORD_RE = re.compile(r"\bfun\b")
_INIT_BLOCK_RE = re.compile(r"\binit\s*\{")
_ACCESSOR_BLOCK_RE = re.compile(r"\b(?:get|set)\s*\([^)]*\)\s*\{")
_MEMBER_START_RE = re.compile(
    r"^(?:public|internal|private|protected|override|open|abstract|final|data|sealed|enum|value|"
    r"inner|class|interface|object|companion|fun|val|var|typealias|init|constructor|@|})\b"
)

# Unsound stored-state tokens: mutable vars, arrays, mutable collections,
# NIO buffers, atomics, Flow/Channel types, and Android Bitmap fields.
_UNSOUND_MEMBER_RE = re.compile(
    r"\b(?:"
    r"var\s+"
    r"|ByteArray|ShortArray|IntArray|LongArray|FloatArray|DoubleArray|BooleanArray|CharArray"
    r"|UByteArray|UShortArray|UIntArray|ULongArray"
    r"|Array\s*<"
    r"|MutableList|MutableSet|MutableMap|MutableCollection"
    r"|ArrayList|HashMap|HashSet|LinkedHashMap|LinkedHashSet|ConcurrentHashMap"
    r"|ByteBuffer|FloatBuffer|IntBuffer"
    r"|AtomicBoolean|AtomicInteger|AtomicLong|AtomicReference"
    r"|MutableStateFlow|MutableSharedFlow|StateFlow|SharedFlow|Flow"
    r"|Channel|ReceiveChannel|SendChannel"
    r"|Bitmap"
    r")\b"
)

_COMPOSABLE_FUN_HEADER_RE = re.compile(
    r"@Composable\b"
    r"(?:(?![{};,]).|\n){0,400}?"
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?[A-Za-z_][A-Za-z0-9_]*\s*\("
)
_TYPE_IDENT_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\b")
_FQN_TYPE_RE = re.compile(r"\b([a-z][A-Za-z0-9_]*(?:\.[a-z][A-Za-z0-9_]*)*\.[A-Z][A-Za-z0-9_]*)\b")


@dataclass(frozen=True)
class DeclaredTypeInfo:
    fqn: str
    module: str
    rel_path: str
    kind: str  # "data class", "sealed class", "sealed interface", or "other"
    unsound_reason: str | None = None

    @property
    def is_sealed(self) -> bool:
        return self.kind in ("sealed class", "sealed interface")

    @property
    def is_model(self) -> bool:
        return self.kind in ("data class", "sealed class", "sealed interface")


def mask_kotlin_strings_and_comments(source: str) -> str:
    """Replace comments and string/char literals with spaces while preserving line numbers."""

    def _replace(match: re.Match[str]) -> str:
        token = match.group(0)
        return "".join("\n" if ch == "\n" else " " for ch in token)

    return _KOTLIN_TOKEN_RE.sub(_replace, source)


def _skip_balanced_parens(text: str, open_idx: int) -> int:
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


def _skip_balanced_braces(text: str, open_idx: int) -> int:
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


def _extract_class_body_after(masked: str, start_idx: int) -> str:
    """Extract the optional `{ ... }` class body immediately following a class header."""
    n = len(masked)
    pos = start_idx
    while pos < n:
        ch = masked[pos]
        if ch == "{":
            end_idx = _skip_balanced_braces(masked, pos)
            return masked[pos + 1 : end_idx - 1] if end_idx > pos else masked[pos + 1 :]
        if ch == "\n":
            lookahead = pos + 1
            while lookahead < n and masked[lookahead] in " \t\r\n":
                lookahead += 1
            if lookahead >= n:
                return ""
            if masked[lookahead] != "{":
                line_end = masked.find("\n", lookahead)
                next_line = masked[lookahead : n if line_end < 0 else line_end]
                if re.match(
                    r"^(?:public|internal|private|data|sealed|enum|value|open|abstract|"
                    r"class|interface|object|fun|val|var|typealias|@)\b",
                    next_line,
                ):
                    return ""
        pos += 1
    return ""


def _strip_companion_objects_and_methods(body: str) -> str:
    """Strip companion objects, init/accessor blocks, and method declarations from a class body.

    Preserves stored member properties (``val``/``var``) and nested class declarations
    while removing entire ``fun`` declarations (including parameters, return types,
    block bodies, and expression bodies) so helper methods like ``fun encode(): ByteArray``
    do not cause false positives on immutable value models.
    """
    out: list[str] = []
    i = 0
    n = len(body)
    while i < n:
        prev_is_ident = i > 0 and (body[i - 1].isalnum() or body[i - 1] == "_")
        if not prev_is_ident:
            comp_match = _COMPANION_OBJECT_RE.match(body, i)
            if comp_match is not None:
                pos = comp_match.end()
                while pos < n and body[pos] not in "{;\n":
                    pos += 1
                while pos < n and body[pos] in " \t\r\n":
                    pos += 1
                if pos < n and body[pos] == "{":
                    end_idx = _skip_balanced_braces(body, pos)
                    i = end_idx if end_idx > pos else n
                    out.append(" ")
                    continue

            init_match = _INIT_BLOCK_RE.match(body, i)
            if init_match is not None:
                brace_idx = init_match.end() - 1
                end_idx = _skip_balanced_braces(body, brace_idx)
                i = end_idx if end_idx > brace_idx else n
                out.append(" ")
                continue

            accessor_match = _ACCESSOR_BLOCK_RE.match(body, i)
            if accessor_match is not None:
                brace_idx = accessor_match.end() - 1
                end_idx = _skip_balanced_braces(body, brace_idx)
                i = end_idx if end_idx > brace_idx else n
                out.append(" ")
                continue

            fun_match = _FUN_KEYWORD_RE.match(body, i)
            if fun_match is not None:
                pos = fun_match.end()
                # Skip optional type parameters, receiver/name, and parameter list up to ')'
                angle = 0
                while pos < n:
                    ch = body[pos]
                    if ch == "<":
                        angle += 1
                    elif ch == ">":
                        angle = max(0, angle - 1)
                    elif ch == "(" and angle == 0:
                        close_paren = _skip_balanced_parens(body, pos)
                        pos = close_paren if close_paren > pos else n
                        break
                    elif ch in "{;\n" and angle == 0:
                        break
                    pos += 1
                # Skip return type / where clause and either block body `{ ... }` or
                # expression body `= ...` up to the next member declaration.
                scan = pos
                while scan < n:
                    ch = body[scan]
                    if ch == "{":
                        end_idx = _skip_balanced_braces(body, scan)
                        i = end_idx if end_idx > scan else n
                        out.append(" ")
                        break
                    if ch == "=":
                        # Skip expression body until top-level newline starting a new member or `}`
                        expr_pos = scan + 1
                        paren = brace = bracket = 0
                        while expr_pos < n:
                            ech = body[expr_pos]
                            if ech == "(":
                                paren += 1
                            elif ech == ")":
                                paren = max(0, paren - 1)
                            elif ech == "{":
                                brace += 1
                            elif ech == "}":
                                if brace == 0 and paren == 0 and bracket == 0:
                                    break
                                brace = max(0, brace - 1)
                            elif ech == "[":
                                bracket += 1
                            elif ech == "]":
                                bracket = max(0, bracket - 1)
                            elif ech == "\n" and paren == 0 and brace == 0 and bracket == 0:
                                look = expr_pos + 1
                                while look < n and body[look] in " \t\r":
                                    look += 1
                                if look < n:
                                    line_end = body.find("\n", look)
                                    next_line = body[look : n if line_end < 0 else line_end]
                                    if _MEMBER_START_RE.match(next_line):
                                        expr_pos = look
                                        break
                            expr_pos += 1
                        i = expr_pos
                        out.append(" ")
                        break
                    if ch == ";":
                        i = scan + 1
                        out.append(" ")
                        break
                    if ch == "\n":
                        look = scan + 1
                        while look < n and body[look] in " \t\r\n":
                            look += 1
                        if look < n and body[look] != "{":
                            line_end = body.find("\n", look)
                            next_line = body[look : n if line_end < 0 else line_end]
                            if _MEMBER_START_RE.match(next_line):
                                i = look
                                out.append(" ")
                                break
                    scan += 1
                else:
                    i = n
                    out.append(" ")
                continue

        out.append(body[i])
        i += 1
    return "".join(out)


def _find_unsound_member(text: str) -> str | None:
    match = _UNSOUND_MEMBER_RE.search(text)
    if match is None:
        return None
    token = match.group(0).strip()
    if token == "var":
        return "mutable 'var' property"
    if token.startswith("Array"):
        return "Array<...> property"
    return f"'{token}' property"


def load_compose_stability_config(config_path: Path) -> list[tuple[int, str]]:
    """Parse compose_stability.conf into [(line_no, entry), ...] ignoring comments and blanks."""
    entries: list[tuple[int, str]] = []
    for line_no, raw_line in enumerate(
        config_path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("//"):
            continue
        entries.append((line_no, stripped))
    return entries


def is_package_level_wildcard(entry: str) -> bool:
    """Return True if a compose_stability.conf entry is a forbidden package-level wildcard.

    Sealed type wildcards (e.g. ``app.linkpoint.core.model.AppearanceSyncState.*``)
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


def collect_library_types(repo_root: Path) -> dict[str, DeclaredTypeInfo]:
    """Scan all 5 non-Compose library modules for top-level type declarations."""
    declared: dict[str, DeclaredTypeInfo] = {}

    for module_name, rel_root in NON_COMPOSE_LIBRARY_MODULES:
        module_dir = repo_root / rel_root
        if not module_dir.is_dir():
            continue

        kt_files = sorted(
            (p for p in module_dir.rglob("*.kt") if p.is_file()),
            key=lambda p: p.relative_to(module_dir).as_posix(),
        )
        for kt_file in kt_files:
            rel_path = f"{rel_root.as_posix()}/{kt_file.relative_to(module_dir).as_posix()}"
            source = kt_file.read_text(encoding="utf-8")
            masked = mask_kotlin_strings_and_comments(source)
            pkg_match = _PACKAGE_DECL_RE.search(masked)
            if pkg_match is None:
                continue
            pkg = pkg_match.group(1)

            seen_in_file: set[str] = set()

            for match in _TOP_LEVEL_DATA_CLASS_RE.finditer(masked):
                name = match.group(1)
                fqn = f"{pkg}.{name}"
                seen_in_file.add(fqn)
                open_paren = match.end() - 1
                close_paren = _skip_balanced_parens(masked, open_paren)
                params = masked[open_paren + 1 : close_paren - 1] if close_paren > open_paren else ""
                raw_body = _extract_class_body_after(masked, close_paren) if close_paren > 0 else ""
                body = _strip_companion_objects_and_methods(raw_body)
                reason = _find_unsound_member(params) or _find_unsound_member(body)
                declared[fqn] = DeclaredTypeInfo(
                    fqn=fqn,
                    module=module_name,
                    rel_path=rel_path,
                    kind="data class",
                    unsound_reason=reason,
                )

            for match in _TOP_LEVEL_SEALED_TYPE_RE.finditer(masked):
                sealed_kind = f"sealed {match.group(1)}"
                name = match.group(2)
                fqn = f"{pkg}.{name}"
                seen_in_file.add(fqn)
                header_slice = masked[match.end() : match.end() + 400].split("{", 1)[0]
                raw_body = _extract_class_body_after(masked, match.end())
                body = _strip_companion_objects_and_methods(raw_body)
                reason = _find_unsound_member(header_slice) or _find_unsound_member(body)
                declared[fqn] = DeclaredTypeInfo(
                    fqn=fqn,
                    module=module_name,
                    rel_path=rel_path,
                    kind=sealed_kind,
                    unsound_reason=reason,
                )

            for match in _TOP_LEVEL_ANY_TYPE_RE.finditer(masked):
                name = match.group(1)
                fqn = f"{pkg}.{name}"
                if fqn in seen_in_file:
                    continue
                header_slice = masked[match.end() : match.end() + 400].split("{", 1)[0]
                raw_body = _extract_class_body_after(masked, match.end())
                body = _strip_companion_objects_and_methods(raw_body)
                reason = _find_unsound_member(header_slice) or _find_unsound_member(body)
                declared[fqn] = DeclaredTypeInfo(
                    fqn=fqn,
                    module=module_name,
                    rel_path=rel_path,
                    kind="other",
                    unsound_reason=reason,
                )

    return declared


def _split_top_level_commas(text: str) -> list[tuple[int, str]]:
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


def _strip_top_level_default_value(param_decl: str) -> str:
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


def _find_top_level_colon(param_decl: str) -> int:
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


def find_composable_param_references(
    source: str,
    repo_rel_path: str,
    candidate_fqns: set[str],
) -> dict[str, list[tuple[str, int]]]:
    """Find candidate library types referenced in @Composable function parameter signatures."""
    masked = mask_kotlin_strings_and_comments(source)
    if "@Composable" not in masked:
        return {}

    pkg_match = _PACKAGE_DECL_RE.search(masked)
    file_pkg = pkg_match.group(1) if pkg_match is not None else ""

    local_to_fqn: dict[str, str] = {}
    by_pkg: dict[str, dict[str, str]] = {}
    for fqn in candidate_fqns:
        pkg, simple = fqn.rsplit(".", 1)
        by_pkg.setdefault(pkg, {})[simple] = fqn
        if pkg == file_pkg:
            local_to_fqn[simple] = fqn

    for imp in _IMPORT_DECL_RE.finditer(masked):
        target = imp.group(1)
        alias = imp.group(2)
        if target.endswith(".*"):
            imp_pkg = target[:-2]
            for simple, fqn in by_pkg.get(imp_pkg, {}).items():
                local_to_fqn[simple] = fqn
        elif target in candidate_fqns:
            simple = alias if alias is not None else target.rsplit(".", 1)[-1]
            local_to_fqn[simple] = target

    refs: dict[str, list[tuple[str, int]]] = {}
    for match in _COMPOSABLE_FUN_HEADER_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = _skip_balanced_parens(masked, open_paren)
        if close_paren <= open_paren:
            continue
        params_start = open_paren + 1
        params_text = masked[params_start : close_paren - 1]
        for seg_offset, seg in _split_top_level_commas(params_text):
            decl = _strip_top_level_default_value(seg)
            colon_idx = _find_top_level_colon(decl)
            if colon_idx < 0:
                continue
            type_expr = decl[colon_idx + 1 :].strip()
            if not type_expr:
                continue
            leading_ws = len(seg) - len(seg.lstrip())
            param_line = source.count("\n", 0, params_start + seg_offset + leading_ws) + 1
            matched_fqns: set[str] = set()
            for fqn_match in _FQN_TYPE_RE.finditer(type_expr):
                candidate_fqn = fqn_match.group(1)
                if candidate_fqn in candidate_fqns:
                    matched_fqns.add(candidate_fqn)
            for ident_match in _TYPE_IDENT_RE.finditer(type_expr):
                simple = ident_match.group(1)
                fqn = local_to_fqn.get(simple)
                if fqn is not None:
                    matched_fqns.add(fqn)
            for fqn in sorted(matched_fqns):
                refs.setdefault(fqn, []).append((repo_rel_path, param_line))

    return refs


def check_compose_stability(
    repo_root: Path,
    *,
    consumer_sources: Mapping[str, str] | None = None,
    exclusions: Mapping[str, str] | None = None,
) -> tuple[list[str], dict[str, int]]:
    """Run all 4 compose_stability.conf invariants and return (violations, stats)."""
    config_path = repo_root / COMPOSE_STABILITY_CONF_REL_PATH
    config_rel = COMPOSE_STABILITY_CONF_REL_PATH.as_posix()
    if not config_path.is_file():
        return [f"{config_rel}: required file is missing"], {}

    exclusion_map = INTENTIONAL_EXCLUSIONS if exclusions is None else exclusions
    entries = load_compose_stability_config(config_path)
    declared_types = collect_library_types(repo_root)

    violations: list[str] = []
    seen_entries: dict[str, int] = {}
    configured_types: set[str] = set()

    for line_no, entry in entries:
        if entry in seen_entries:
            violations.append(
                f"{config_rel}:{line_no}: duplicate entry '{entry}' "
                f"(first declared on line {seen_entries[entry]})"
            )
            continue
        seen_entries[entry] = line_no
        configured_types.add(entry)

        # Invariant 1: Reject package-level wildcards
        if is_package_level_wildcard(entry):
            violations.append(
                f"{config_rel}:{line_no}: forbidden package-level wildcard '{entry}' "
                f"(list immutable model types explicitly instead)"
            )
            continue

        is_wildcard = entry.endswith(".*")
        base_fqn = entry[:-2] if is_wildcard else entry

        # Invariant 4a: Reject intentionally excluded classes
        if entry in exclusion_map or base_fqn in exclusion_map:
            reason = exclusion_map.get(entry) or exclusion_map[base_fqn]
            violations.append(
                f"{config_rel}:{line_no}: intentionally excluded class '{entry}' ({reason}) "
                f"must not be listed in {config_rel}"
            )
            continue

        # Invariant 2: Reject stale entries not declared in the 5 non-Compose modules
        type_info = declared_types.get(base_fqn)
        if type_info is None:
            violations.append(
                f"{config_rel}:{line_no}: stale entry '{entry}' does not match any declared "
                f"type in :core, :world, :viewer-contracts, :viewer-data, or :media-audio "
                f"(remove or update the stale entry)"
            )
            continue

        if is_wildcard and not type_info.is_sealed:
            violations.append(
                f"{config_rel}:{line_no}: wildcard entry '{entry}' targets non-sealed type "
                f"'{base_fqn}' ({type_info.rel_path}); only sealed classes/interfaces may use '.*'"
            )
            continue

        # Invariant 4b: Reject unsound mutable/array/Flow/Channel/Bitmap entries
        if type_info.unsound_reason is not None:
            violations.append(
                f"{config_rel}:{line_no}: unsound allowlist entry '{entry}' "
                f"({type_info.rel_path}) declares {type_info.unsound_reason}; remove it from "
                f"{config_rel} and document it in INTENTIONAL_EXCLUSIONS if needed"
            )

    # Invariant 3: Require all immutable non-Compose data/sealed models used in :app/:wear
    # @Composable parameter signatures to be listed (plus `.*` for sealed types).
    required_immutable_fqns = {
        fqn
        for fqn, info in declared_types.items()
        if info.is_model and info.unsound_reason is None and fqn not in exclusion_map
    }

    if consumer_sources is not None:
        sources: Mapping[str, str] = consumer_sources
    else:
        loaded: dict[str, str] = {}
        for _, rel_root in COMPOSE_CONSUMER_MODULES:
            consumer_dir = repo_root / rel_root
            if not consumer_dir.is_dir():
                continue
            for kt_file in sorted(
                (p for p in consumer_dir.rglob("*.kt") if p.is_file()),
                key=lambda p: p.relative_to(repo_root).as_posix(),
            ):
                loaded[kt_file.relative_to(repo_root).as_posix()] = kt_file.read_text(
                    encoding="utf-8"
                )
        sources = loaded

    used_refs: dict[str, list[tuple[str, int]]] = {}
    for rel_repo, source in sources.items():
        file_refs = find_composable_param_references(source, rel_repo, required_immutable_fqns)
        for fqn, sites in file_refs.items():
            used_refs.setdefault(fqn, []).extend(sites)

    for fqn in sorted(used_refs):
        first_file, first_line = used_refs[fqn][0]
        info = declared_types[fqn]
        if fqn not in configured_types:
            wildcard_hint = f" (and '{fqn}.*')" if info.is_sealed else ""
            violations.append(
                f"{config_rel}: missing immutable {info.module} {info.kind} '{fqn}' "
                f"referenced in @Composable parameter at {first_file}:{first_line}; "
                f"add '{fqn}'{wildcard_hint} to {config_rel} or document an intentional exclusion"
            )
        elif info.is_sealed and f"{fqn}.*" not in configured_types:
            violations.append(
                f"{config_rel}: missing sealed subtype wildcard '{fqn}.*' for {info.module} "
                f"{info.kind} referenced in @Composable parameter at {first_file}:{first_line}; "
                f"add '{fqn}.*' to {config_rel}"
            )

    stats = {
        "entries": len(entries),
        "declared_types": len(declared_types),
        "immutable_models": len(required_immutable_fqns),
        "consumer_files": len(sources),
        "used_immutable_models": len(used_refs),
    }
    return violations, stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify compose_stability.conf completeness, hygiene, and soundness."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to repository root (defaults to parent of tools/ci).",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, stats = check_compose_stability(repo_root)
    if violations:
        for violation in violations:
            print(f"check_compose_stability_conf error: {violation}", file=sys.stderr)
        return 1

    print(
        f"[check_compose_stability_conf] OK: {stats['entries']} entries verified "
        f"({stats['used_immutable_models']} immutable @Composable model(s) across "
        f"{stats['consumer_files']} :app/:wear file(s), 0 stale, 0 package wildcards, "
        f"0 unsound mutable entries)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
