#!/usr/bin/env python3
"""Static preflight drift check for compose_stability.conf.

Validates compose_stability.conf against Kotlin sources across the non-Compose
library modules (:wear-contract, :core, :world, :viewer-contracts, :viewer-data,
:media-audio, :viewer-host, :viewer-theme, :viewer-ui-state) and all Compose
consumer modules (:app, :wear, :viewer-ui-components, :feature-settings,
consumer modules (:app, :wear, :viewer-ui-components, :feature-inventory,
consumer modules (:app, :wear, :viewer-ui-components, :feature-social,
consumer modules (:app, :wear, :viewer-ui-components, :feature-world-tools,
:feature-build-studio, plus any additional Compose modules included in
settings.gradle.kts) using only the Python 3 standard library.

Enforces four invariants:
  1. No package-level wildcards in compose_stability.conf (only explicit types
     and sealed-type subtype wildcards such as ``Package.SealedType.*``).
  2. No stale or duplicate entries in compose_stability.conf (every entry must
     match a declared type in the non-Compose library modules, and every
     ``Type.*`` wildcard must match a declared sealed type).
  3. Complete coverage of immutable ``data class``, ``sealed class``, and
     ``sealed interface`` models from the non-Compose library modules used in
     Compose consumer ``@Composable`` parameter signatures (unless listed in the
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

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    ACCESSOR_BLOCK_RE,
    COMPANION_OBJECT_RE,
    COMPOSE_STABILITY_CONF_DIR_REL_PATH,
    COMPOSABLE_FUN_HEADER_RE,
    FUN_KEYWORD_RE,
    INIT_BLOCK_RE,
    PACKAGE_DECL_RE,
    discover_compose_stability_config_files,
    extract_class_body_span,
    find_top_level_colon,
    is_package_level_wildcard,
    load_compose_stability_config,
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_braces,
    skip_balanced_parens,
    skip_fun_declaration,
    split_top_level_commas,
    strip_class_body_noise,
    strip_kotlin_comments_preserving_strings,
    strip_top_level_default_value,
)
from kotlin_source_roots import parse_settings_gradle_modules  # noqa: E402

COMPOSE_STABILITY_CONF_REL_PATH = COMPOSE_STABILITY_CONF_DIR_REL_PATH

STABILITY_CONF_MODULE_OWNERS: dict[str, frozenset[str]] = {
    "core.conf": frozenset({":core", ":wear-contract"}),
    "world.conf": frozenset({":world"}),
    "viewer-contracts.conf": frozenset({":viewer-contracts"}),
    "viewer-data.conf": frozenset({":viewer-data"}),
    "media-audio.conf": frozenset({":media-audio"}),
    "viewer-host.conf": frozenset({":viewer-host"}),
    "viewer-theme.conf": frozenset({":viewer-theme"}),
    "viewer-ui-state.conf": frozenset({":viewer-ui-state"}),
}

MODULE_TO_STABILITY_CONF_NAME: dict[str, str] = {
    module: conf_name
    for conf_name, modules in STABILITY_CONF_MODULE_OWNERS.items()
    for module in modules
}

NON_COMPOSE_LIBRARY_MODULES: tuple[tuple[str, Path], ...] = (
    (":wear-contract", Path("wear-contract/src/main/kotlin")),
    (":core", Path("core/src/main/kotlin")),
    (":world", Path("world/src/main/kotlin")),
    (":viewer-contracts", Path("viewer-contracts/src/main/kotlin")),
    (":viewer-data", Path("viewer-data/src/main/kotlin")),
    (":media-audio", Path("media-audio/src/main/kotlin")),
    (":viewer-host", Path("viewer-host/src/main/kotlin")),
    (":viewer-theme", Path("viewer-theme/src/main/kotlin")),
    (":viewer-ui-state", Path("viewer-ui-state/src/main/kotlin")),
    (":test-support", Path("test-support/src/main/kotlin")),
)

COMPOSE_CONSUMER_MODULES: tuple[tuple[str, Path], ...] = (
    (":app", Path("app/src/main/kotlin")),
    (":wear", Path("wear/src/main/kotlin")),
    (":viewer-ui-components", Path("viewer-ui-components/src/main/kotlin")),
    (":viewer-host-ui", Path("viewer-host-ui/src/main/kotlin")),
    (":feature-settings", Path("feature-settings/src/main/kotlin")),
    (":feature-inventory", Path("feature-inventory/src/main/kotlin")),
    (":feature-social", Path("feature-social/src/main/kotlin")),
    (":feature-world-tools", Path("feature-world-tools/src/main/kotlin")),
    (":feature-build-studio", Path("feature-build-studio/src/main/kotlin")),
)

_COMPOSE_ENABLED_RE = re.compile(
    r"\b(?:libs\.plugins\.kotlin\.compose|org\.jetbrains\.kotlin\.plugin\.compose)\b"
    r"|\bcompose\s*=\s*true\b"
)

# The convention plugin applies org.jetbrains.kotlin.plugin.compose itself;
# its id is a string literal, so it must be matched on comment-stripped
# (string-preserving) text, not on the string-masked text above.
_COMPOSE_LIBRARY_CONVENTION_RE = re.compile(
    r'(?<![A-Za-z0-9_])id\s*\(\s*"linkpoint\.android-compose-library"\s*\)'
)


def discover_compose_consumer_modules(repo_root: Path) -> tuple[tuple[str, Path], ...]:
    """Return Compose consumer (gradle_path, kotlin_src_rel) pairs for *repo_root*.

    Starts from ``COMPOSE_CONSUMER_MODULES`` (so synthetic temporary repositories
    without ``settings.gradle.kts`` remain covered) and unions any additional
    Gradle modules declared in ``settings.gradle.kts`` whose ``build.gradle.kts``
    enables Compose and contains ``src/main/kotlin``.
    """
    modules: dict[str, Path] = dict(COMPOSE_CONSUMER_MODULES)
    settings_path = repo_root / "settings.gradle.kts"
    if settings_path.is_file():
        for module_dir_name in sorted(parse_settings_gradle_modules(settings_path)):
            build_file = repo_root / module_dir_name / "build.gradle.kts"
            kotlin_src_rel = Path(module_dir_name) / "src/main/kotlin"
            if not build_file.is_file() or not (repo_root / kotlin_src_rel).is_dir():
                continue
            build_text = build_file.read_text(encoding="utf-8")
            build_masked = mask_kotlin_strings_and_comments(build_text)
            build_stripped = strip_kotlin_comments_preserving_strings(build_text)
            if _COMPOSE_ENABLED_RE.search(build_masked) or (
                _COMPOSE_LIBRARY_CONVENTION_RE.search(build_stripped)
            ):
                gradle_path = ":" + module_dir_name.replace("/", ":")
                modules.setdefault(gradle_path, kotlin_src_rel)
    return tuple(modules.items())

# Structured exclusion registry matching the intentionally excluded mutable,
# array-backed, or Bitmap-backed models documented in compose_stability.conf.
INTENTIONAL_EXCLUSIONS: dict[str, str] = {
    "app.linkpoint.core.model.AbuseReportRequest": "ByteArray screenshot payload",
    "app.linkpoint.viewer.ViewerHost.AbuseReportTarget": "ByteArray pre-captured screenshot payload",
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
    "app.linkpoint.viewer.ui.MaterialSwatch": "CopiedFaceParameters FloatArray color payload",
}

_IMPORT_DECL_RE = re.compile(
    r"^\s*import\s+([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*(?:\.\*)?)"
    r"(?:\s+as\s+([A-Za-z_][A-Za-z0-9_]*))?",
    re.MULTILINE,
)

_TYPE_DECL_RE = re.compile(
    r"(?:(?:public|internal|private|protected)\s+)*"
    r"(?:(?:open|abstract|final|sealed|data|enum|value|annotation|inner|expect|actual)\s+)*"
    r"(?:(?:fun)\s+(?=interface\b))?"
    r"(class|interface|object|typealias)\s+([A-Z][A-Za-z0-9_]*)\b"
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

_QUALIFIED_TYPE_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*(?:\.[A-Z][A-Za-z0-9_]*)*)\b")
_FQN_TYPE_RE = re.compile(
    r"\b([a-z][A-Za-z0-9_]*(?:\.[a-z][A-Za-z0-9_]*)*\.[A-Z][A-Za-z0-9_]*(?:\.[A-Z][A-Za-z0-9_]*)*)\b"
)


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
    """Replace comments and string/char literals with spaces while preserving line numbers and indices."""
    return mask_kotlin_strings_and_comments_fast(source)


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


_SCOPE_NEXT_TOKEN_RE = re.compile(
    r"[{(]"
    r"|\b(?:companion\s+object\b|init\s*\{|(?:get|set)\s*\([^)]*\)\s*\{|(?:fun|public|internal|private|protected|"
    r"open|abstract|final|sealed|data|enum|value|annotation|inner|expect|actual|"
    r"class|interface|object|typealias)\b)"
)

_NESTED_TYPE_NEXT_RE = re.compile(
    r"[{}]"
    r"|\b(?:public|internal|private|protected|open|abstract|final|sealed|data|enum|value|"
    r"annotation|inner|expect|actual|fun|class|interface|object|typealias)\b"
)


def _strip_nested_type_declarations(body: str) -> str:
    """Remove nested class/interface/object/typealias declarations from a class body."""
    out: list[str] = []
    i = 0
    n = len(body)
    brace = 0
    while i < n:
        tok = _NESTED_TYPE_NEXT_RE.search(body, i)
        if tok is None:
            out.append(body[i:])
            break
        pos = tok.start()
        if pos > i:
            out.append(body[i:pos])
        ch = body[pos]
        if ch == "{":
            brace += 1
            out.append(ch)
            i = pos + 1
            continue
        if ch == "}":
            brace = max(0, brace - 1)
            out.append(ch)
            i = pos + 1
            continue
        if brace == 0:
            type_match = _TYPE_DECL_RE.match(body, pos)
            if type_match is not None:
                span = extract_class_body_span(body, type_match.end())
                if span is not None:
                    i = span[1]
                else:
                    line_end = body.find("\n", type_match.end())
                    i = n if line_end < 0 else line_end
                out.append(" ")
                continue
        out.append(body[pos : tok.end()])
        i = tok.end()
    return "".join(out)


def _scan_scope_types(
    scope_text: str,
    prefix: str,
    module_name: str,
    rel_path: str,
    declared: dict[str, DeclaredTypeInfo],
    *,
    top_level: bool,
) -> None:
    """Recursively scan top-level and nested type declarations in a Kotlin scope."""
    n = len(scope_text)
    i = 0
    while i < n:
        tok = _SCOPE_NEXT_TOKEN_RE.search(scope_text, i)
        if tok is None:
            break
        i = tok.start()
        ch = scope_text[i]

        if ch == "{":
            end_idx = skip_balanced_braces(scope_text, i)
            i = end_idx if end_idx > i else n
            continue
        if ch == "(":
            end_idx = skip_balanced_parens(scope_text, i)
            i = end_idx if end_idx > i else n
            continue

        comp_match = COMPANION_OBJECT_RE.match(scope_text, i)
        if comp_match is not None:
            span = extract_class_body_span(scope_text, comp_match.end())
            i = span[1] if span is not None else comp_match.end()
            continue

        init_match = INIT_BLOCK_RE.match(scope_text, i)
        if init_match is not None:
            brace_idx = init_match.end() - 1
            end_idx = skip_balanced_braces(scope_text, brace_idx)
            i = end_idx if end_idx > brace_idx else n
            continue

        accessor_match = ACCESSOR_BLOCK_RE.match(scope_text, i)
        if accessor_match is not None:
            brace_idx = accessor_match.end() - 1
            end_idx = skip_balanced_braces(scope_text, brace_idx)
            i = end_idx if end_idx > brace_idx else n
            continue

        type_match = _TYPE_DECL_RE.match(scope_text, i)
        if type_match is not None:
            # Verify the match starts on a declaration line boundary (only whitespace or
            # annotations preceding it on the current line) so identifiers like `object : Foo`
            # or `val class = ...` are not misclassified.
            line_start = scope_text.rfind("\n", 0, i) + 1
            line_prefix = scope_text[line_start:i].strip()
            if not line_prefix or line_prefix.startswith("@") or line_prefix.endswith(")"):
                header_prefix = scope_text[i : type_match.start(1)]
                modifiers = set(header_prefix.split())
                decl_kw = type_match.group(1)
                name = type_match.group(2)
                fqn = f"{prefix}.{name}"

                is_non_public = bool(modifiers & {"private", "internal", "protected"})
                is_inner = "inner" in modifiers

                # Parse optional primary constructor params and optional `{ ... }` body.
                after_name = type_match.end()
                scan_pos = after_name
                while scan_pos < n and scope_text[scan_pos] in " \t\r\n":
                    scan_pos += 1
                if scan_pos < n and scope_text[scan_pos] == "<":
                    angle = 0
                    while scan_pos < n:
                        if scope_text[scan_pos] == "<":
                            angle += 1
                        elif scope_text[scan_pos] == ">":
                            angle -= 1
                            if angle == 0:
                                scan_pos += 1
                                break
                        scan_pos += 1
                    while scan_pos < n and scope_text[scan_pos] in " \t\r\n":
                        scan_pos += 1
                # Optional visibility/constructor keyword before primary constructor `(`
                ctor_match = re.match(
                    r"(?:(?:public|internal|private|protected)\s+)?constructor\s*(?=\()",
                    scope_text[scan_pos:],
                )
                if ctor_match is not None:
                    scan_pos += ctor_match.end()

                params = ""
                body_search_start = after_name
                if scan_pos < n and scope_text[scan_pos] == "(":
                    close_paren = skip_balanced_parens(scope_text, scan_pos)
                    if close_paren > scan_pos:
                        params = scope_text[scan_pos + 1 : close_paren - 1]
                        body_search_start = close_paren

                body_span = extract_class_body_span(scope_text, body_search_start)
                if body_span is not None:
                    raw_body = scope_text[body_span[0] + 1 : body_span[1] - 1]
                    next_i = body_span[1]
                else:
                    raw_body = ""
                    next_i = max(body_search_start, type_match.end())

                if decl_kw == "typealias":
                    if top_level:
                        declared[fqn] = DeclaredTypeInfo(
                            fqn=fqn,
                            module=module_name,
                            rel_path=rel_path,
                            kind="other",
                            unsound_reason=None,
                        )
                    i = next_i
                    continue

                kind = "other"
                if not is_non_public and not is_inner:
                    if decl_kw == "class" and "data" in modifiers:
                        kind = "data class"
                    elif decl_kw in ("class", "interface") and "sealed" in modifiers:
                        kind = f"sealed {decl_kw}"

                if top_level or not is_non_public:
                    stripped_body = strip_class_body_noise(raw_body, strip_fun_declarations=True)
                    if kind == "data class":
                        own_body = _strip_nested_type_declarations(stripped_body)
                        reason = _find_unsound_member(params) or _find_unsound_member(own_body)
                    elif kind in ("sealed class", "sealed interface"):
                        header_slice = scope_text[after_name : body_span[0] if body_span else min(n, after_name + 400)]
                        reason = _find_unsound_member(header_slice) or _find_unsound_member(stripped_body)
                    else:
                        header_slice = scope_text[after_name : body_span[0] if body_span else min(n, after_name + 400)]
                        own_body = _strip_nested_type_declarations(stripped_body)
                        reason = _find_unsound_member(header_slice) or _find_unsound_member(own_body)

                    if top_level or kind != "other" or not is_inner:
                        declared[fqn] = DeclaredTypeInfo(
                            fqn=fqn,
                            module=module_name,
                            rel_path=rel_path,
                            kind=kind,
                            unsound_reason=reason,
                        )

                # Recurse into public enclosing types (classes, interfaces, objects) to discover
                # nested data classes and sealed hierarchies.
                if raw_body and not is_non_public and not is_inner:
                    _scan_scope_types(
                        raw_body,
                        fqn,
                        module_name,
                        rel_path,
                        declared,
                        top_level=False,
                    )

                i = next_i
                continue

        fun_match = FUN_KEYWORD_RE.match(scope_text, i)
        if fun_match is not None:
            i = skip_fun_declaration(scope_text, fun_match.end())
            continue

        i = tok.end()


def collect_library_types(repo_root: Path) -> dict[str, DeclaredTypeInfo]:
    """Scan all 5 non-Compose library modules for top-level and nested type declarations."""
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
            pkg_match = PACKAGE_DECL_RE.search(masked)
            if pkg_match is None:
                continue
            pkg = pkg_match.group(1)

            _scan_scope_types(
                masked,
                pkg,
                module_name,
                rel_path,
                declared,
                top_level=True,
            )

    return declared


def _split_fqn_package_and_type_chain(fqn: str) -> tuple[str, list[str]]:
    """Split an FQN into (package_name, [OuterType, ..., InnerType])."""
    parts = fqn.split(".")
    for idx, part in enumerate(parts):
        if part and part[0].isupper():
            return ".".join(parts[:idx]), parts[idx:]
    return fqn, []


def _build_scope_index(candidate_fqns: set[str]) -> dict[str, dict[str, str]]:
    """Build scope -> {relative_type_chain: fqn} index once for all candidate FQNs."""
    by_scope: dict[str, dict[str, str]] = {}
    for fqn in candidate_fqns:
        pkg, type_parts = _split_fqn_package_and_type_chain(fqn)
        if not type_parts:
            continue
        full_chain = ".".join(type_parts)
        by_scope.setdefault(pkg, {})[full_chain] = fqn
        for split_idx in range(1, len(type_parts)):
            enclosing_scope = (
                f"{pkg}.{'.'.join(type_parts[:split_idx])}"
                if pkg
                else ".".join(type_parts[:split_idx])
            )
            sub_chain = ".".join(type_parts[split_idx:])
            by_scope.setdefault(enclosing_scope, {})[sub_chain] = fqn
    return by_scope


def find_composable_param_references(
    source: str,
    repo_rel_path: str,
    candidate_fqns: set[str],
    *,
    scope_index: Mapping[str, Mapping[str, str]] | None = None,
) -> dict[str, list[tuple[str, int]]]:
    """Find candidate library types (top-level or nested) referenced in @Composable parameters."""
    if "@Composable" not in source:
        return {}
    masked = mask_kotlin_strings_and_comments(source)
    if "@Composable" not in masked:
        return {}

    pkg_match = PACKAGE_DECL_RE.search(masked)
    file_pkg = pkg_match.group(1) if pkg_match is not None else ""

    by_scope = _build_scope_index(candidate_fqns) if scope_index is None else scope_index
    local_to_fqn: dict[str, str] = dict(by_scope.get(file_pkg, ()))

    for imp in _IMPORT_DECL_RE.finditer(masked):
        target = imp.group(1)
        alias = imp.group(2)
        if target.endswith(".*"):
            imp_scope = target[:-2]
            for rel_chain, fqn in by_scope.get(imp_scope, {}).items():
                local_to_fqn[rel_chain] = fqn
        else:
            local_head = alias if alias is not None else target.rsplit(".", 1)[-1]
            if target in candidate_fqns:
                local_to_fqn[local_head] = target
            for sub_chain, fqn in by_scope.get(target, {}).items():
                local_to_fqn[f"{local_head}.{sub_chain}"] = fqn

    refs: dict[str, list[tuple[str, int]]] = {}
    for match in COMPOSABLE_FUN_HEADER_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = skip_balanced_parens(masked, open_paren)
        if close_paren <= open_paren:
            continue
        params_start = open_paren + 1
        params_text = masked[params_start : close_paren - 1]
        for seg_offset, seg in split_top_level_commas(params_text):
            decl = strip_top_level_default_value(seg)
            colon_idx = find_top_level_colon(decl)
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
            for qual_match in _QUALIFIED_TYPE_RE.finditer(type_expr):
                qual_name = qual_match.group(1)
                fqn = local_to_fqn.get(qual_name)
                if fqn is not None:
                    matched_fqns.add(fqn)
                elif "." in qual_name:
                    # Also check enclosing prefixes (e.g., `SealedType.SubType` references `SealedType`).
                    parts = qual_name.split(".")
                    for end_idx in range(len(parts) - 1, 0, -1):
                        prefix_fqn = local_to_fqn.get(".".join(parts[:end_idx]))
                        if prefix_fqn is not None:
                            matched_fqns.add(prefix_fqn)
                            break
            for fqn in sorted(matched_fqns):
                refs.setdefault(fqn, []).append((repo_rel_path, param_line))

    return refs


def _is_covered_by_sealed_wildcard(
    fqn: str,
    configured_types: set[str],
    declared_types: Mapping[str, DeclaredTypeInfo],
) -> bool:
    """Return True if a nested type is covered by an enclosing sealed type's `.*` wildcard."""
    pkg, type_parts = _split_fqn_package_and_type_chain(fqn)
    if len(type_parts) <= 1:
        return False
    for split_idx in range(len(type_parts) - 1, 0, -1):
        enclosing = f"{pkg}.{'.'.join(type_parts[:split_idx])}" if pkg else ".".join(type_parts[:split_idx])
        enclosing_info = declared_types.get(enclosing)
        if enclosing_info is not None and enclosing_info.is_sealed and f"{enclosing}.*" in configured_types:
            return True
    return False


def check_compose_stability(
    repo_root: Path,
    *,
    consumer_sources: Mapping[str, str] | None = None,
    exclusions: Mapping[str, str] | None = None,
) -> tuple[list[str], dict[str, int]]:
    """Run all Compose stability config invariants and return (violations, stats)."""
    config_files = discover_compose_stability_config_files(repo_root)
    if not config_files:
        return [f"{COMPOSE_STABILITY_CONF_DIR_REL_PATH.as_posix()}: required stability config files are missing"], {}

    exclusion_map = INTENTIONAL_EXCLUSIONS if exclusions is None else exclusions
    declared_types = collect_library_types(repo_root)

    violations: list[str] = []
    seen_entries: dict[str, tuple[str, int]] = {}
    configured_types: set[str] = set()
    total_entries = 0
    is_split_layout = (repo_root / COMPOSE_STABILITY_CONF_DIR_REL_PATH).is_dir()

    for config_path in config_files:
        config_rel = config_path.relative_to(repo_root).as_posix()
        entries = load_compose_stability_config(config_path)
        total_entries += len(entries)
        allowed_owners = (
            STABILITY_CONF_MODULE_OWNERS.get(config_path.name) if is_split_layout else None
        )
        if is_split_layout and allowed_owners is None:
            violations.append(
                f"{config_rel}: unexpected stability config file '{config_path.name}' "
                f"(expected one of {', '.join(sorted(STABILITY_CONF_MODULE_OWNERS))})"
            )

        for line_no, entry in entries:
            if entry in seen_entries:
                first_rel, first_line = seen_entries[entry]
                if first_rel == config_rel:
                    first_loc = f"line {first_line}"
                else:
                    first_loc = f"{first_rel}:{first_line}"
                violations.append(
                    f"{config_rel}:{line_no}: duplicate entry '{entry}' "
                    f"(first declared on {first_loc})"
                )
                continue
            seen_entries[entry] = (config_rel, line_no)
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

            # Invariant 2: Reject stale entries not declared in the non-Compose modules
            type_info = declared_types.get(base_fqn)
            if type_info is None:
                violations.append(
                    f"{config_rel}:{line_no}: stale entry '{entry}' does not match any declared "
                    f"type in :wear-contract, :core, :world, :viewer-contracts, :viewer-data, "
                    f":media-audio, :viewer-host, :viewer-theme, or :viewer-ui-state "
                    f"(remove or update the stale entry)"
                )
                continue

            # Invariant 5 (split layout): Enforce per-module ownership
            if allowed_owners is not None and type_info.module not in allowed_owners:
                expected_conf = MODULE_TO_STABILITY_CONF_NAME.get(
                    type_info.module, f"{type_info.module.lstrip(':')}.conf"
                )
                violations.append(
                    f"{config_rel}:{line_no}: module ownership mismatch for '{entry}' "
                    f"(declared in {type_info.module} at {type_info.rel_path}; move to "
                    f"{COMPOSE_STABILITY_CONF_DIR_REL_PATH.as_posix()}/{expected_conf})"
                )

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

    # Invariant 3: Require all immutable non-Compose data/sealed models used in Compose
    # consumer @Composable parameter signatures to be listed (plus `.*` for sealed types).
    required_immutable_fqns = {
        fqn
        for fqn, info in declared_types.items()
        if info.is_model and info.unsound_reason is None and fqn not in exclusion_map
    }

    if consumer_sources is not None:
        sources: Mapping[str, str] = consumer_sources
    else:
        loaded: dict[str, str] = {}
        for _, rel_root in discover_compose_consumer_modules(repo_root):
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

    scope_index = _build_scope_index(required_immutable_fqns)
    used_refs: dict[str, list[tuple[str, int]]] = {}
    for rel_repo, source in sources.items():
        file_refs = find_composable_param_references(
            source, rel_repo, required_immutable_fqns, scope_index=scope_index
        )
        for fqn, sites in file_refs.items():
            used_refs.setdefault(fqn, []).extend(sites)

    for fqn in sorted(used_refs):
        first_file, first_line = used_refs[fqn][0]
        info = declared_types[fqn]
        target_conf = (
            f"{COMPOSE_STABILITY_CONF_DIR_REL_PATH.as_posix()}/"
            f"{MODULE_TO_STABILITY_CONF_NAME.get(info.module, info.module.lstrip(':') + '.conf')}"
            if is_split_layout
            else config_files[0].relative_to(repo_root).as_posix()
        )
        covered = fqn in configured_types or (
            not info.is_sealed
            and _is_covered_by_sealed_wildcard(fqn, configured_types, declared_types)
        )
        if not covered:
            wildcard_hint = f" (and '{fqn}.*')" if info.is_sealed else ""
            violations.append(
                f"{target_conf}: missing immutable {info.module} {info.kind} '{fqn}' "
                f"referenced in @Composable parameter at {first_file}:{first_line}; "
                f"add '{fqn}'{wildcard_hint} to {target_conf} or document an intentional exclusion"
            )
        elif info.is_sealed and f"{fqn}.*" not in configured_types:
            violations.append(
                f"{target_conf}: missing sealed subtype wildcard '{fqn}.*' for {info.module} "
                f"{info.kind} referenced in @Composable parameter at {first_file}:{first_line}; "
                f"add '{fqn}.*' to {target_conf}"
            )

    stats = {
        "config_files": len(config_files),
        "entries": total_entries,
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
        f"{stats['consumer_files']} Compose consumer file(s), 0 stale, 0 package wildcards, "
        f"0 unsound mutable entries)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
