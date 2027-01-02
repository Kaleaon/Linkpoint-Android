#!/usr/bin/env python3
"""Fast static CI guardrail for overlay registry and Roborazzi snapshot drift.

Checks (with zero numeric count ceilings):
  1. Parses ``OverlayRegistry.kt``, ``OverlayRegistryConcreteEntries.kt``, and
     ``OverlayRegistryEmbeddedEntries.kt`` (with Kotlin comments stripped) and
     fails if any ``surfaceId`` is registered more than once in
     ``OverlayRegistry.CONCRETE_ENTRIES``.
  2. Parses ``CatalogOverlayVisualSnapshotTest.kt`` for bucket definitions and
     baseline/dense/representative surface lists, applies the shared
     ``isPrimaryTierOverlay`` policy predicate, and computes all expected
     ``overlay_catalog_<surfaceId>_<bucket>.png`` filenames.
  3. Verifies every expected ``overlay_catalog_*.png`` exists as a non-empty PNG
     under ``app/src/test/snapshots/`` and prints the exact
     ``recordRoborazziDebug`` command if any are missing.
"""

from __future__ import annotations

import argparse
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path
import re
import sys
from typing import Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments  # noqa: E402

OVERLAY_REGISTRY_REL = "app/src/test/kotlin/app/linkpoint/viewer/ui/OverlayRegistry.kt"
CONCRETE_ENTRIES_REL = "app/src/test/kotlin/app/linkpoint/viewer/ui/OverlayRegistryConcreteEntries.kt"
EMBEDDED_ENTRIES_REL = "app/src/test/kotlin/app/linkpoint/viewer/ui/OverlayRegistryEmbeddedEntries.kt"
SNAPSHOT_TEST_REL = "app/src/test/kotlin/app/linkpoint/viewer/ui/CatalogOverlayVisualSnapshotTest.kt"
SNAPSHOTS_DIR_REL = "app/src/test/snapshots"

RECORD_COMMAND = (
    './gradlew :app:recordRoborazziDebug '
    '--tests "*CatalogOverlayVisualSnapshotTest" '
    '--dependency-verification=strict'
)

PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"

PRIMARY_TIER_ARCHETYPES: frozenset[str] = frozenset(
    {
        "COMMERCE_CONFIRMATION_MODAL",
        "CREATIVE_STUDIO_SHEET",
        "WORLD_HUD_DRAWER",
    }
)
DEFAULT_SHELL_POLICY = "PRODUCTION_SHELL"

_SURFACE_ID_RE = re.compile(r'\bsurfaceId\s*=\s*"([^"]+)"')
_SOURCE_FILE_RE = re.compile(r'\bsourceFile\s*=\s*"([^"]+)"')
_ARCHETYPE_RE = re.compile(r"\barchetype\s*=\s*OverlayArchetype\.(\w+)")
_SHELL_POLICY_RE = re.compile(r"\bshellPolicy\s*=\s*OverlayShellPolicy\.(\w+)")
_CATALOG_BACKED_CALL_RE = re.compile(r'\bcatalogBacked\s*\(\s*"([^"]+)"\s*\)')
_BUCKET_CONST_RE = re.compile(r'const\s+val\s+(BUCKET_\w+)\s*=\s*"([^"]+)"')
_STRING_LITERAL_RE = re.compile(r'"([^"]+)"')
_IDENT_RE = re.compile(r"\b(BUCKET_\w+)\b")


@dataclass(frozen=True)
class ParsedOverlayEntry:
    surface_id: str
    archetype: str
    shell_policy: str
    source_rel: str
    line_no: int


@dataclass(frozen=True)
class DriftReport:
    errors: list[str]
    primary_count: int
    core_count: int
    expected_snapshot_count: int


def _iter_constructor_bodies(text: str, constructor_name: str) -> list[tuple[int, str]]:
    """Return ``(start_offset, body)`` for balanced-paren calls to *constructor_name*."""
    pattern = re.compile(rf"\b{re.escape(constructor_name)}\s*\(")
    bodies: list[tuple[int, str]] = []
    for match in pattern.finditer(text):
        # Skip `data class <Name>(` declarations.
        prefix = text[max(0, match.start() - 32) : match.start()]
        if re.search(r"\bclass\s+$", prefix):
            continue
        start = match.end()
        depth = 1
        in_string = False
        escaped = False
        idx = start
        while idx < len(text) and depth > 0:
            ch = text[idx]
            if in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
            else:
                if ch == '"':
                    in_string = True
                elif ch == "(":
                    depth += 1
                elif ch == ")":
                    depth -= 1
            idx += 1
        if depth == 0:
            bodies.append((match.start(), text[start : idx - 1]))
    return bodies


def _extract_top_level_arg_region(body: str) -> str:
    """Return constructor argument text before any nested ``content = { ... }`` lambda."""
    content_match = re.search(r"\bcontent\s*=\s*\{", body)
    return body[: content_match.start()] if content_match else body


def _extract_list_initializer(text: str, prop_name: str) -> str | None:
    """Extract the balanced ``listOf(...)`` argument body for ``val <prop_name>``."""
    pattern = re.compile(rf"\bval\s+{re.escape(prop_name)}\b[^=]*=\s*listOf\s*\(")
    match = pattern.search(text)
    if match is None:
        return None
    start = match.end()
    depth = 1
    in_string = False
    escaped = False
    idx = start
    while idx < len(text) and depth > 0:
        ch = text[idx]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
        else:
            if ch == '"':
                in_string = True
            elif ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
        idx += 1
    return text[start : idx - 1] if depth == 0 else None


def is_primary_tier_overlay(entry: ParsedOverlayEntry) -> bool:
    """Mirror ``CatalogOverlayVisualSnapshotSpec.isPrimaryTierOverlay``."""
    return (
        entry.shell_policy != DEFAULT_SHELL_POLICY
        or entry.archetype in PRIMARY_TIER_ARCHETYPES
    )


def _strip_extended_catalog_entries(text: str) -> str:
    """Remove the ``EXTENDED_CATALOG_ENTRIES`` declaration body from ``OverlayRegistry.kt``.

    ``CatalogOverlayVisualSnapshotSpec`` snapshots ``OverlayRegistry.SNAPSHOT_ENTRIES``
    (``PRIMARY_CATALOG_ENTRIES + COMMERCE_CONFIRMATION_SHELL_ENTRY``), not
    ``EXTENDED_CATALOG_ENTRIES``. Extended entries backed by ``CONCRETE_ENTRIES`` are
    validated separately through ``_parse_concrete_entries``.
    """
    pattern = re.compile(
        r"\bval\s+EXTENDED_CATALOG_ENTRIES\b[^={]*(?:by\s+lazy\s*\{|=\s*listOf\s*\()"
    )
    match = pattern.search(text)
    if match is None:
        return text
    open_ch = text[match.end() - 1]
    close_ch = "}" if open_ch == "{" else ")"
    depth = 1
    in_string = False
    escaped = False
    idx = match.end()
    while idx < len(text) and depth > 0:
        ch = text[idx]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
        else:
            if ch == '"':
                in_string = True
            elif ch == open_ch:
                depth += 1
            elif ch == close_ch:
                depth -= 1
        idx += 1
    if depth != 0:
        return text
    removed = text[match.start() : idx]
    newlines = "\n" * removed.count("\n")
    return text[: match.start()] + newlines + text[idx:]


def _parse_catalog_entries(
    registry_text: str, source_rel: str
) -> tuple[list[ParsedOverlayEntry], dict[str, ParsedOverlayEntry]]:
    entries: list[ParsedOverlayEntry] = []
    by_relative_file: dict[str, ParsedOverlayEntry] = {}
    snapshot_registry_text = _strip_extended_catalog_entries(registry_text)
    for offset, body in _iter_constructor_bodies(snapshot_registry_text, "CatalogOverlayEntry"):
        header = _extract_top_level_arg_region(body)
        sid_match = _SURFACE_ID_RE.search(header)
        arch_match = _ARCHETYPE_RE.search(header)
        if sid_match is None or arch_match is None:
            continue
        line_no = snapshot_registry_text.count("\n", 0, offset) + 1
        entry = ParsedOverlayEntry(
            surface_id=sid_match.group(1),
            archetype=arch_match.group(1),
            shell_policy=DEFAULT_SHELL_POLICY,
            source_rel=source_rel,
            line_no=line_no,
        )
        entries.append(entry)
        src_match = _SOURCE_FILE_RE.search(header)
        if src_match is not None:
            raw_src = src_match.group(1)
            marker = "/src/main/kotlin/app/linkpoint/viewer/ui/"
            rel_file = raw_src.split(marker, 1)[1] if marker in raw_src else raw_src
            by_relative_file[rel_file] = entry
    return entries, by_relative_file


def _parse_concrete_entries(
    text: str,
    source_rel: str,
    catalog_by_rel_file: dict[str, ParsedOverlayEntry],
) -> list[ParsedOverlayEntry]:
    entries: list[ParsedOverlayEntry] = []
    for offset, body in _iter_constructor_bodies(text, "ConcreteOverlayEntry"):
        header = _extract_top_level_arg_region(body)
        sid_match = _SURFACE_ID_RE.search(header)
        arch_match = _ARCHETYPE_RE.search(header)
        if sid_match is None or arch_match is None:
            # Skip helper `CatalogOverlayEntry.toConcreteEntry(...)` where surfaceId is a variable.
            continue
        policy_match = _SHELL_POLICY_RE.search(header)
        line_no = text.count("\n", 0, offset) + 1
        entries.append(
            ParsedOverlayEntry(
                surface_id=sid_match.group(1),
                archetype=arch_match.group(1),
                shell_policy=policy_match.group(1) if policy_match else DEFAULT_SHELL_POLICY,
                source_rel=source_rel,
                line_no=line_no,
            )
        )
    for match in _CATALOG_BACKED_CALL_RE.finditer(text):
        rel_file = match.group(1)
        catalog_entry = catalog_by_rel_file.get(rel_file)
        if catalog_entry is not None:
            line_no = text.count("\n", 0, match.start()) + 1
            entries.append(
                ParsedOverlayEntry(
                    surface_id=catalog_entry.surface_id,
                    archetype=catalog_entry.archetype,
                    shell_policy=DEFAULT_SHELL_POLICY,
                    source_rel=source_rel,
                    line_no=line_no,
                )
            )
    return entries


def _resolve_bucket_list(
    spec_text: str, prop_name: str, bucket_constants: dict[str, str]
) -> list[str]:
    body = _extract_list_initializer(spec_text, prop_name)
    if body is None:
        return []
    buckets: list[str] = []
    for ident in _IDENT_RE.findall(body):
        if ident in bucket_constants:
            buckets.append(bucket_constants[ident])
    return buckets


def _resolve_string_list(spec_text: str, prop_name: str) -> list[str]:
    body = _extract_list_initializer(spec_text, prop_name)
    if body is None:
        return []
    return _STRING_LITERAL_RE.findall(body)


def _is_valid_png(path: Path) -> bool:
    if not path.is_file():
        return False
    try:
        with path.open("rb") as fh:
            header = fh.read(len(PNG_SIGNATURE))
    except OSError:
        return False
    return header == PNG_SIGNATURE


def check_overlay_snapshot_drift(repo_root: Path) -> DriftReport:
    errors: list[str] = []

    required_paths = (
        OVERLAY_REGISTRY_REL,
        CONCRETE_ENTRIES_REL,
        EMBEDDED_ENTRIES_REL,
        SNAPSHOT_TEST_REL,
    )
    for rel in required_paths:
        if not (repo_root / rel).is_file():
            errors.append(f"Missing required overlay registry/spec file: {rel}")
    snapshots_dir = repo_root / SNAPSHOTS_DIR_REL
    if not snapshots_dir.is_dir():
        errors.append(f"Missing Roborazzi snapshots directory: {SNAPSHOTS_DIR_REL}")
    if errors:
        return DriftReport(errors=errors, primary_count=0, core_count=0, expected_snapshot_count=0)

    registry_text = strip_kotlin_comments(
        (repo_root / OVERLAY_REGISTRY_REL).read_text(encoding="utf-8")
    )
    concrete_text = strip_kotlin_comments(
        (repo_root / CONCRETE_ENTRIES_REL).read_text(encoding="utf-8")
    )
    embedded_text = strip_kotlin_comments(
        (repo_root / EMBEDDED_ENTRIES_REL).read_text(encoding="utf-8")
    )
    spec_text = strip_kotlin_comments(
        (repo_root / SNAPSHOT_TEST_REL).read_text(encoding="utf-8")
    )

    catalog_entries, catalog_by_rel_file = _parse_catalog_entries(
        registry_text, OVERLAY_REGISTRY_REL
    )
    concrete_entries = _parse_concrete_entries(
        concrete_text, CONCRETE_ENTRIES_REL, catalog_by_rel_file
    ) + _parse_concrete_entries(
        embedded_text, EMBEDDED_ENTRIES_REL, catalog_by_rel_file
    )

    if not catalog_entries:
        errors.append(f"No CatalogOverlayEntry definitions parsed from {OVERLAY_REGISTRY_REL}")
    if not concrete_entries:
        errors.append(
            f"No ConcreteOverlayEntry definitions parsed from {CONCRETE_ENTRIES_REL} / {EMBEDDED_ENTRIES_REL}"
        )

    # 1. Fail on duplicate surfaceIds in CONCRETE_ENTRIES.
    occurrences: dict[str, list[ParsedOverlayEntry]] = defaultdict(list)
    for entry in concrete_entries:
        occurrences[entry.surface_id].append(entry)
    for surface_id in sorted(occurrences):
        items = occurrences[surface_id]
        if len(items) > 1:
            locs = ", ".join(f"{e.source_rel}:{e.line_no}" for e in items)
            errors.append(
                f"Duplicate surfaceId '{surface_id}' in OverlayRegistry.CONCRETE_ENTRIES ({locs})"
            )

    # 2. Parse bucket lists and explicit baseline/dense/representative surface lists from spec.
    bucket_constants = dict(_BUCKET_CONST_RE.findall(spec_text))
    required_form_factor_buckets = _resolve_bucket_list(
        spec_text, "REQUIRED_FORM_FACTOR_BUCKETS", bucket_constants
    )
    stress_buckets = _resolve_bucket_list(spec_text, "STRESS_BUCKETS", bucket_constants)
    core_buckets = _resolve_bucket_list(
        spec_text, "CORE_CONCRETE_OVERLAY_BUCKETS", bucket_constants
    )

    if not required_form_factor_buckets or not stress_buckets or not core_buckets:
        errors.append(
            f"Failed to parse bucket lists from {SNAPSHOT_TEST_REL} "
            f"(required={len(required_form_factor_buckets)}, "
            f"stress={len(stress_buckets)}, core={len(core_buckets)})"
        )
        return DriftReport(errors=errors, primary_count=0, core_count=0, expected_snapshot_count=0)

    baseline_ids = _resolve_string_list(spec_text, "BASELINE_CONCRETE_OVERLAY_SURFACE_IDS")
    dense_ids = _resolve_string_list(spec_text, "DENSE_CONCRETE_OVERLAY_SURFACE_IDS")
    representative_ids = _resolve_string_list(spec_text, "REPRESENTATIVE_STRESS_SURFACE_IDS")

    primary_ordered: list[str] = []
    primary_seen: set[str] = set()

    def _add_primary(surface_id: str) -> None:
        if surface_id not in primary_seen:
            primary_seen.add(surface_id)
            primary_ordered.append(surface_id)

    for entry in catalog_entries:
        _add_primary(entry.surface_id)
    for sid in baseline_ids + dense_ids + representative_ids:
        _add_primary(sid)
    for entry in concrete_entries:
        if is_primary_tier_overlay(entry):
            _add_primary(entry.surface_id)

    core_ordered: list[str] = []
    core_seen: set[str] = set()
    for entry in concrete_entries:
        if entry.surface_id not in primary_seen and entry.surface_id not in core_seen:
            core_seen.add(entry.surface_id)
            core_ordered.append(entry.surface_id)

    primary_buckets = required_form_factor_buckets + stress_buckets
    expected_filenames: list[str] = []
    for sid in primary_ordered:
        for bucket in primary_buckets:
            expected_filenames.append(f"overlay_catalog_{sid}_{bucket}.png")
    for sid in core_ordered:
        for bucket in core_buckets:
            expected_filenames.append(f"overlay_catalog_{sid}_{bucket}.png")

    missing_files: list[str] = []
    for filename in expected_filenames:
        if not _is_valid_png(snapshots_dir / filename):
            missing_files.append(filename)

    if missing_files:
        preview = "\n  ".join(missing_files[:25])
        suffix = (
            f"\n  ... and {len(missing_files) - 25} more"
            if len(missing_files) > 25
            else ""
        )
        errors.append(
            f"Missing or invalid overlay golden PNGs ({len(missing_files)}):\n"
            f"  {preview}{suffix}\n"
            f"Record missing goldens with:\n"
            f"  {RECORD_COMMAND}"
        )

    return DriftReport(
        errors=errors,
        primary_count=len(primary_ordered),
        core_count=len(core_ordered),
        expected_snapshot_count=len(expected_filenames),
    )


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Static CI guardrail for overlay registry uniqueness and golden PNG presence."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to the repository root.",
    )
    args = parser.parse_args(argv)

    report = check_overlay_snapshot_drift(args.repo_root.resolve())
    if report.errors:
        for err in report.errors:
            print(f"check_overlay_snapshot_drift error: {err}", file=sys.stderr)
        return 1

    print(
        "[check_overlay_snapshot_drift] OK: verified unique overlay surfaceIds and "
        f"{report.expected_snapshot_count} expected golden PNGs "
        f"({report.primary_count} primary + {report.core_count} core overlays)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
