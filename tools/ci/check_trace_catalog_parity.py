#!/usr/bin/env python3
"""Static CI guardrail verifying Perfetto Linkpoint.* trace catalog parity.

Checks:
  1. Every ``Linkpoint.*`` trace section emitted in ``core/src/main/kotlin`` and
     ``world/src/main/kotlin`` is either registered in ``tools/ci/perfetto_trace_catalog.json``
     (exact section or parameterized prefix) or explicitly listed in ``wrapperExclusions``.
  2. Every ``CapabilityAssetCache(..., label = "...")`` instantiation in ``:core`` has its
     label registered under ``Linkpoint.AssetDecode.`` in the catalog.
  3. ``core/src/main/kotlin/app/linkpoint/core/diagnostics/PerfettoTraceCatalog.kt`` matches
     ``tools/ci/perfetto_trace_catalog.json`` entry-for-entry.
  4. ``WorldRendererSceneSyncFrameUpdate.kt`` and ``GlesSceneDiagnostics.kt`` contain zero
     direct ``Trace.beginSection`` calls (all spans route through ``CoreTrace.section``).
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys
from typing import Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments  # noqa: E402
from perfetto_trace_catalog import (  # noqa: E402
    CATALOG_REPO_PATH,
    PerfettoTraceCatalog,
    load_perfetto_trace_catalog,
)

KOTLIN_CATALOG_REL = "core/src/main/kotlin/app/linkpoint/core/diagnostics/PerfettoTraceCatalog.kt"
SCANNED_SOURCE_ROOTS = (
    "core/src/main/kotlin",
    "world/src/main/kotlin",
)
NO_DIRECT_TRACE_BEGIN_FILES = (
    "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncFrameUpdate.kt",
    "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesSceneDiagnostics.kt",
)

_LINKPOINT_STRING_RE = re.compile(r'"(Linkpoint\.[^"\n]*)"')
_CAPABILITY_ASSET_CACHE_RE = re.compile(r"\bCapabilityAssetCache\s*\((.*?)\)", re.DOTALL)
_LABEL_ARG_RE = re.compile(r'\blabel\s*=\s*"([^"]+)"')
_DIRECT_TRACE_BEGIN_RE = re.compile(r"\bTrace\s*\.\s*beginSection\s*\(")

_STRING_PROP_RE = re.compile(r'(\w+)\s*=\s*"([^"]*)"')
_TIER_PROP_RE = re.compile(r"\btier\s*=\s*PerfettoTraceTier\.(\w+)")
_BOOL_PROP_RE = re.compile(r"\brequiredInBaseline\s*=\s*(true|false)")
_KNOWN_LABELS_RE = re.compile(r"\bknownLabels\s*=\s*listOf\s*\((.*?)\)", re.DOTALL)
_QUOTED_ITEM_RE = re.compile(r'"([^"]+)"')


def _iter_constructor_bodies(text: str, constructor_name: str) -> list[str]:
    """Return balanced parenthesis argument bodies for calls to *constructor_name*."""
    pattern = re.compile(rf"\b{re.escape(constructor_name)}\s*\(")
    bodies: list[str] = []
    for match in pattern.finditer(text):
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
            bodies.append(text[start : idx - 1])
    return bodies


def _check_kotlin_catalog_parity(repo_root: Path, catalog: PerfettoTraceCatalog) -> list[str]:
    errors: list[str] = []
    kt_path = repo_root / KOTLIN_CATALOG_REL
    if not kt_path.is_file():
        return [f"Missing Kotlin PerfettoTraceCatalog: {KOTLIN_CATALOG_REL}"]

    stripped = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))

    kt_exact: list[tuple[str, str, str, bool]] = []
    for body in _iter_constructor_bodies(stripped, "PerfettoTraceSectionEntry"):
        props = dict(_STRING_PROP_RE.findall(body))
        tier_match = _TIER_PROP_RE.search(body)
        req_match = _BOOL_PROP_RE.search(body)
        if "sliceName" not in props or "metricName" not in props or tier_match is None:
            continue
        kt_exact.append(
            (
                props["sliceName"],
                props["metricName"],
                tier_match.group(1).lower(),
                req_match.group(1) == "true" if req_match is not None else False,
            )
        )

    expected_exact = [
        (e.slice_name, e.metric_name, e.tier, e.required_in_baseline)
        for e in catalog.exact_sections
    ]
    if kt_exact != expected_exact:
        errors.append(
            f"{KOTLIN_CATALOG_REL} exactSections drift from {CATALOG_REPO_PATH}: "
            f"kotlin={kt_exact!r} != json={expected_exact!r}"
        )

    kt_prefixes: list[tuple[str, str, str, str, tuple[str, ...]]] = []
    for body in _iter_constructor_bodies(stripped, "PerfettoTracePrefixEntry"):
        props = dict(_STRING_PROP_RE.findall(body))
        tier_match = _TIER_PROP_RE.search(body)
        labels_match = _KNOWN_LABELS_RE.search(body)
        if (
            "slicePrefix" not in props
            or "metricPrefix" not in props
            or "metricSuffix" not in props
            or tier_match is None
            or labels_match is None
        ):
            continue
        labels = tuple(_QUOTED_ITEM_RE.findall(labels_match.group(1)))
        kt_prefixes.append(
            (
                props["slicePrefix"],
                props["metricPrefix"],
                props["metricSuffix"],
                tier_match.group(1).lower(),
                labels,
            )
        )

    expected_prefixes = [
        (p.slice_prefix, p.metric_prefix, p.metric_suffix, p.tier, p.known_labels)
        for p in catalog.prefix_sections
    ]
    if kt_prefixes != expected_prefixes:
        errors.append(
            f"{KOTLIN_CATALOG_REL} prefixSections drift from {CATALOG_REPO_PATH}: "
            f"kotlin={kt_prefixes!r} != json={expected_prefixes!r}"
        )

    kt_wrappers: list[str] = []
    for body in _iter_constructor_bodies(stripped, "PerfettoTraceWrapperExclusion"):
        props = dict(_STRING_PROP_RE.findall(body))
        if "sliceName" in props:
            kt_wrappers.append(props["sliceName"])

    expected_wrappers = [w.slice_name for w in catalog.wrapper_exclusions]
    if kt_wrappers != expected_wrappers:
        errors.append(
            f"{KOTLIN_CATALOG_REL} wrapperExclusions drift from {CATALOG_REPO_PATH}: "
            f"kotlin={kt_wrappers!r} != json={expected_wrappers!r}"
        )

    return errors


def check_trace_catalog_parity(repo_root: Path) -> list[str]:
    """Verify all emitted Linkpoint.* sections in :core and :world match the canonical catalog."""
    resolved_root = Path(repo_root).resolve()
    catalog_path = resolved_root / CATALOG_REPO_PATH
    if not catalog_path.is_file():
        return [f"Missing canonical Perfetto trace catalog: {CATALOG_REPO_PATH}"]

    try:
        catalog = load_perfetto_trace_catalog(catalog_path)
    except (OSError, ValueError) as exc:
        return [f"Failed to load {CATALOG_REPO_PATH}: {exc}"]

    errors: list[str] = []
    errors.extend(_check_kotlin_catalog_parity(resolved_root, catalog))

    exact_names = {entry.slice_name for entry in catalog.exact_sections}
    wrapper_names = {entry.slice_name for entry in catalog.wrapper_exclusions}
    prefixes = tuple(entry.slice_prefix for entry in catalog.prefix_sections)
    asset_decode_prefix = next(
        (entry for entry in catalog.prefix_sections if entry.slice_prefix == "Linkpoint.AssetDecode."),
        None,
    )
    registered_asset_labels = set(asset_decode_prefix.known_labels) if asset_decode_prefix else set()

    for rel_root in SCANNED_SOURCE_ROOTS:
        root_dir = resolved_root / rel_root
        if not root_dir.is_dir():
            continue
        for kt_file in sorted(root_dir.rglob("*.kt")):
            rel_file = kt_file.relative_to(resolved_root).as_posix()
            if rel_file == KOTLIN_CATALOG_REL:
                continue
            stripped = strip_kotlin_comments(kt_file.read_text(encoding="utf-8"))
            for match in _LINKPOINT_STRING_RE.finditer(stripped):
                section = match.group(1)
                if section in exact_names or section in wrapper_names:
                    continue
                if any(section.startswith(prefix) and len(section) > len(prefix) for prefix in prefixes):
                    continue
                line_no = stripped.count("\n", 0, match.start()) + 1
                errors.append(
                    f"{rel_file}:{line_no}: unregistered Perfetto trace section {section!r}. "
                    f"Register it in {CATALOG_REPO_PATH} (and {KOTLIN_CATALOG_REL}) or add it to wrapperExclusions."
                )

            if rel_root == "core/src/main/kotlin":
                for cache_match in _CAPABILITY_ASSET_CACHE_RE.finditer(stripped):
                    label_match = _LABEL_ARG_RE.search(cache_match.group(1))
                    if label_match is None:
                        continue
                    label = label_match.group(1)
                    if label not in registered_asset_labels:
                        line_no = stripped.count("\n", 0, cache_match.start()) + 1
                        errors.append(
                            f"{rel_file}:{line_no}: CapabilityAssetCache label {label!r} "
                            f"(emits 'Linkpoint.AssetDecode.{label}') is not registered in "
                            f"{CATALOG_REPO_PATH} prefixSections['Linkpoint.AssetDecode.'].knownLabels."
                        )

    for rel_file in NO_DIRECT_TRACE_BEGIN_FILES:
        file_path = resolved_root / rel_file
        if not file_path.is_file():
            continue
        stripped = strip_kotlin_comments(file_path.read_text(encoding="utf-8"))
        for match in _DIRECT_TRACE_BEGIN_RE.finditer(stripped):
            line_no = stripped.count("\n", 0, match.start()) + 1
            errors.append(
                f"{rel_file}:{line_no}: direct Trace.beginSection call bypasses CoreTrace.section."
            )

    return errors


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Verify every Linkpoint.* Perfetto trace section in :core and :world is "
            "registered in tools/ci/perfetto_trace_catalog.json and synced with PerfettoTraceCatalog.kt."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory (defaults to repository containing this script).",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    errors = check_trace_catalog_parity(args.repo_root)
    if errors:
        for err in errors:
            print(f"check_trace_catalog_parity error: {err}", file=sys.stderr)
        return 1

    catalog = load_perfetto_trace_catalog(Path(args.repo_root).resolve() / CATALOG_REPO_PATH)
    print(
        "[check_trace_catalog_parity] OK: verified "
        f"{len(catalog.exact_sections)} exact section(s), "
        f"{len(catalog.prefix_sections)} prefix section(s), and "
        f"{len(catalog.wrapper_exclusions)} wrapper exclusion(s) across :core and :world."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
