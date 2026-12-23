#!/usr/bin/env python3
"""Repeatable migration and allowlist-ratchet tool for LinkpointIcons adoption.

Parses canonical mappings directly from
`app/src/main/kotlin/app/linkpoint/viewer/theme/LinkpointIcons.kt` (never editing
`LinkpointIcons.kt` or `icon-registry.v1.json`), migrates raw Material `Icons.*`
references in `app/src/main/kotlin/app/linkpoint/viewer/ui/` to `LinkpointIcons.*`,
cleans up unused `androidx.compose.material.icons.*` imports, and ratchets
`tools/ci/raw_material_icons_allowlist.txt` to exact remaining counts with zero slack.
"""

from __future__ import annotations

import argparse
from collections import defaultdict
from dataclasses import dataclass
import json
import re
import sys
from pathlib import Path
from typing import Mapping

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_kotlin_source_invariants import (  # noqa: E402
    RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH,
    UI_KOTLIN_REL_PATH,
    _RAW_MATERIAL_ICON_REF_RE,
    load_raw_material_icons_allowlist,
    mask_kotlin_strings_and_comments,
)

LINKPOINT_ICONS_REL_PATH = Path(
    "app/src/main/kotlin/app/linkpoint/viewer/theme/LinkpointIcons.kt"
)
LINKPOINT_ICONS_IMPORT = "import app.linkpoint.viewer.theme.LinkpointIcons"

# Documented synonyms from docs/icon-registry-triage.md (Section 1).
DOCUMENTED_SYNONYM_MAP: dict[str, str] = {
    "ChevronRight": "LinkpointIcons.Nav.ChevronRight",
    "ExitToApp": "LinkpointIcons.System.Logout",
    "OutlinedPerson": "LinkpointIcons.Avatar.Profile",
    "StarBorder": "LinkpointIcons.Action.Favorite",
    "StarOutline": "LinkpointIcons.Action.Favorite",
}

_GROUP_RE = re.compile(r"^\s+object\s+([A-Z][A-Za-z0-9_]*)\s*\{")
_PROP_RE = re.compile(r"^\s+val\s+([A-Z][A-Za-z0-9_]*)\s*:\s*ImageVector\b")
_GETTER_RE = re.compile(
    r"^\s+get\(\)\s*=\s*Icons\.(AutoMirrored\.)?Filled\.([A-Z][A-Za-z0-9_]*)\b"
)
_LINKPOINT_ICON_REF_RE = re.compile(r"\bLinkpointIcons\.[A-Z][A-Za-z0-9_]*\.[A-Z][A-Za-z0-9_]*\b")
_MATERIAL_ICON_IMPORT_RE = re.compile(
    r"^\s*import\s+androidx\.compose\.material\.icons\."
    r"(?P<subpkg>(?:automirrored\.)?(?:filled|outlined|rounded|sharp|twotone|default))\."
    r"(?P<name>[A-Z][A-Za-z0-9_]*)\s*$"
)
_ICONS_ROOT_IMPORT_RE = re.compile(r"^\s*import\s+androidx\.compose\.material\.icons\.Icons\s*$")
_IMPORT_LINE_RE = re.compile(r"^\s*import\s+\S+")
_PACKAGE_LINE_RE = re.compile(r"^\s*package\s+(\S+)")


@dataclass(frozen=True)
class IconMapping:
    unambiguous: dict[str, str]
    ambiguous: dict[str, tuple[str, ...]]


def parse_linkpoint_icons_catalog(icons_kt_path: Path) -> IconMapping:
    """Parse LinkpointIcons.kt into unambiguous and ambiguous Material->LinkpointIcons maps."""
    raw_map: dict[str, list[str]] = defaultdict(list)
    cur_group: str | None = None
    cur_prop: str | None = None

    for line in icons_kt_path.read_text(encoding="utf-8").splitlines():
        m_grp = _GROUP_RE.match(line)
        if m_grp:
            cur_group = m_grp.group(1)
            cur_prop = None
            continue
        m_prop = _PROP_RE.match(line)
        if m_prop:
            cur_prop = m_prop.group(1)
            continue
        m_get = _GETTER_RE.match(line)
        if m_get and cur_group and cur_prop:
            mat_name = m_get.group(2)
            raw_map[mat_name].append(f"LinkpointIcons.{cur_group}.{cur_prop}")

    unambiguous: dict[str, str] = {}
    ambiguous: dict[str, tuple[str, ...]] = {}
    for mat_name, targets in sorted(raw_map.items()):
        if len(targets) == 1:
            unambiguous[mat_name] = targets[0]
        else:
            ambiguous[mat_name] = tuple(targets)
    return IconMapping(unambiguous=unambiguous, ambiguous=ambiguous)


def _insert_linkpoint_icons_import(lines: list[str]) -> list[str]:
    """Insert `import app.linkpoint.viewer.theme.LinkpointIcons` in sorted import order."""
    for line in lines:
        stripped = line.strip()
        if stripped in (
            LINKPOINT_ICONS_IMPORT,
            "import app.linkpoint.viewer.theme.*",
        ):
            return lines
        m_pkg = _PACKAGE_LINE_RE.match(line)
        if m_pkg and m_pkg.group(1) == "app.linkpoint.viewer.theme":
            return lines

    import_indices = [i for i, line in enumerate(lines) if _IMPORT_LINE_RE.match(line)]
    if import_indices:
        # Insert in alphabetical position within the import block.
        for idx in import_indices:
            if lines[idx].strip() > LINKPOINT_ICONS_IMPORT:
                return lines[:idx] + [LINKPOINT_ICONS_IMPORT] + lines[idx:]
        insert_at = import_indices[-1] + 1
        return lines[:insert_at] + [LINKPOINT_ICONS_IMPORT] + lines[insert_at:]

    for idx, line in enumerate(lines):
        if _PACKAGE_LINE_RE.match(line):
            return lines[: idx + 1] + ["", LINKPOINT_ICONS_IMPORT] + lines[idx + 1 :]
    return [LINKPOINT_ICONS_IMPORT, ""] + lines


def _cleanup_unused_material_icon_imports(source: str) -> str:
    """Remove unused `androidx.compose.material.icons.*` imports from Kotlin source."""
    masked = mask_kotlin_strings_and_comments(source)
    remaining_matches = list(_RAW_MATERIAL_ICON_REF_RE.finditer(masked))

    remaining_by_subpkg_name: set[tuple[str, str]] = set()
    for match in remaining_matches:
        is_am = bool(match.group(1))
        family = match.group(2).lower()
        name = match.group(3)
        subpkg = f"automirrored.{family}" if is_am else family
        remaining_by_subpkg_name.add((subpkg, name))

    lines = source.splitlines(keepends=True)
    # Build body without import lines to check if `Icons` identifier is still referenced.
    non_import_masked = "".join(
        line
        for line in masked.splitlines(keepends=True)
        if not _IMPORT_LINE_RE.match(line)
    )
    icons_still_used = bool(re.search(r"\bIcons\b", non_import_masked))

    new_lines: list[str] = []
    for line in lines:
        stripped = line.rstrip("\r\n")
        m_icon_imp = _MATERIAL_ICON_IMPORT_RE.match(stripped)
        if m_icon_imp:
            key = (m_icon_imp.group("subpkg").lower(), m_icon_imp.group("name"))
            if key not in remaining_by_subpkg_name:
                continue
        elif _ICONS_ROOT_IMPORT_RE.match(stripped):
            if not icons_still_used:
                continue
        new_lines.append(line)
    return "".join(new_lines)


def migrate_kotlin_source(
    source: str,
    rel_path: str,
    catalog: IconMapping,
    *,
    include_synonyms: bool = True,
    disambiguation: Mapping[str, str] | None = None,
) -> tuple[str, int, list[str]]:
    """Migrate mapped raw Material icon references in a single Kotlin source string.

    `disambiguation` maps `"<rel_path>:<1-based-line>:<MaterialIconName>"` or
    `"<rel_path>:<MaterialIconName>"` to a canonical `LinkpointIcons.<Group>.<Prop>`.

    Returns `(updated_source, replaced_count, skipped_ambiguous_locations)`.
    """
    masked = mask_kotlin_strings_and_comments(source)
    matches = list(_RAW_MATERIAL_ICON_REF_RE.finditer(masked))
    if not matches:
        return source, 0, []

    replacements: list[tuple[int, int, str]] = []
    skipped_ambiguous: list[str] = []

    for match in matches:
        name = match.group(3)
        line_no = source.count("\n", 0, match.start()) + 1
        target: str | None = None

        if name in catalog.unambiguous:
            target = catalog.unambiguous[name]
        elif name in catalog.ambiguous:
            if disambiguation is not None:
                target = disambiguation.get(f"{rel_path}:{line_no}:{name}") or disambiguation.get(
                    f"{rel_path}:{name}"
                )
            if target is None:
                skipped_ambiguous.append(f"{rel_path}:{line_no}: {match.group(0)}")
                continue
        elif include_synonyms and name in DOCUMENTED_SYNONYM_MAP:
            target = DOCUMENTED_SYNONYM_MAP[name]
        else:
            continue

        replacements.append((match.start(), match.end(), target))

    if not replacements:
        return source, 0, skipped_ambiguous

    # Apply replacements from end to start to keep offsets valid.
    parts: list[str] = []
    cursor = 0
    for start, end, target in replacements:
        parts.append(source[cursor:start])
        parts.append(target)
        cursor = end
    parts.append(source[cursor:])
    updated = "".join(parts)

    # Add LinkpointIcons import if needed.
    has_trailing_newline = updated.endswith("\n")
    updated_lines = _insert_linkpoint_icons_import(updated.splitlines())
    updated = "\n".join(updated_lines) + ("\n" if has_trailing_newline else "")

    # Remove now-unused Material icon imports.
    updated = _cleanup_unused_material_icon_imports(updated)
    return updated, len(replacements), skipped_ambiguous


def scan_ui_icon_counts(repo_root: Path) -> tuple[dict[str, int], int]:
    """Return `({repo_rel_path: raw_icon_count}, total_linkpoint_icon_refs)`."""
    ui_dir = repo_root / UI_KOTLIN_REL_PATH
    observed: dict[str, int] = {}
    total_lp = 0
    for kt_file in sorted(ui_dir.rglob("*.kt"), key=lambda p: p.relative_to(repo_root).as_posix()):
        rel = kt_file.relative_to(repo_root).as_posix()
        src = kt_file.read_text(encoding="utf-8")
        masked = mask_kotlin_strings_and_comments(src)
        raw_count = len(_RAW_MATERIAL_ICON_REF_RE.findall(masked))
        if raw_count > 0:
            observed[rel] = raw_count
        total_lp += len(_LINKPOINT_ICON_REF_RE.findall(masked))
    return observed, total_lp


def render_ratcheted_allowlist(allowlist_path: Path, observed_counts: Mapping[str, int]) -> str:
    """Preserve leading comment header and write exact sorted `<path> <count>` entries."""
    header_lines: list[str] = []
    if allowlist_path.is_file():
        for line in allowlist_path.read_text(encoding="utf-8").splitlines():
            if line.startswith("#") or not line.strip():
                header_lines.append(line)
            else:
                break
    if not header_lines:
        header_lines = [
            "# Shrinking allowlist of legacy UI Kotlin files in app/src/main/kotlin/app/linkpoint/viewer/ui/",
            "# that still reference raw Material Icons.* instead of LinkpointIcons.",
            "# Do NOT add new files or increase site budgets here; use",
            "# app.linkpoint.viewer.theme.LinkpointIcons and remove entries once they reach 0 references.",
            "#",
            "# Format: <repo-relative-path> <max_raw_icon_references>",
        ]
    body_lines = [
        f"{rel_path} {count}"
        for rel_path, count in sorted(observed_counts.items())
        if count > 0
    ]
    return "\n".join(header_lines + body_lines) + "\n"


def find_allowlist_slack(
    observed_counts: Mapping[str, int], allowlist: Mapping[str, int]
) -> list[str]:
    """Return human-readable errors for any slack, stale, over-budget, or unlisted entry."""
    issues: list[str] = []
    for rel_path, budget in sorted(allowlist.items()):
        observed = observed_counts.get(rel_path, 0)
        if observed == 0:
            issues.append(f"{rel_path}: stale allowlist entry (observed=0, budget={budget})")
        elif observed < budget:
            issues.append(
                f"{rel_path}: allowlist slack of {budget - observed} "
                f"(observed={observed}, budget={budget})"
            )
        elif observed > budget:
            issues.append(
                f"{rel_path}: over allowlist budget by {observed - budget} "
                f"(observed={observed}, budget={budget})"
            )
    for rel_path, observed in sorted(observed_counts.items()):
        if rel_path not in allowlist:
            issues.append(f"{rel_path}: unlisted file with {observed} raw Icons.* reference(s)")
    return issues


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Migrate mapped raw Material icons to LinkpointIcons and ratchet CI allowlist."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    parser.add_argument(
        "--migrate",
        action="store_true",
        help="Replace mapped raw Material icons in UI Kotlin files.",
    )
    parser.add_argument(
        "--disambiguation-json",
        type=Path,
        default=None,
        help="Optional JSON mapping '<rel_path>:<line>:<IconName>' -> 'LinkpointIcons.<Group>.<Prop>'.",
    )
    parser.add_argument(
        "--no-synonyms",
        action="store_true",
        help="Do not consolidate documented synonyms from docs/icon-registry-triage.md.",
    )
    parser.add_argument(
        "--ratchet-allowlist",
        action="store_true",
        help="Rewrite tools/ci/raw_material_icons_allowlist.txt to exact remaining counts.",
    )
    parser.add_argument(
        "--check-slack",
        action="store_true",
        help="Fail with exit code 1 if any allowlist entry has budget slack, is stale, or mismatches.",
    )
    parser.add_argument(
        "--report",
        action="store_true",
        help="Print adoption and allowlist summary metrics.",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Compute changes without writing files.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    if not (args.migrate or args.ratchet_allowlist or args.check_slack or args.report):
        parser.error("Specify at least one of --migrate, --ratchet-allowlist, --check-slack, --report.")

    if args.migrate:
        catalog = parse_linkpoint_icons_catalog(repo_root / LINKPOINT_ICONS_REL_PATH)
        disambiguation: dict[str, str] | None = None
        if args.disambiguation_json is not None:
            disambiguation = json.loads(args.disambiguation_json.read_text(encoding="utf-8"))
        ui_dir = repo_root / UI_KOTLIN_REL_PATH
        files_modified = 0
        total_replaced = 0
        all_skipped: list[str] = []
        for kt_file in sorted(ui_dir.rglob("*.kt")):
            rel = kt_file.relative_to(repo_root).as_posix()
            src = kt_file.read_text(encoding="utf-8")
            updated, replaced, skipped = migrate_kotlin_source(
                src,
                rel,
                catalog,
                include_synonyms=not args.no_synonyms,
                disambiguation=disambiguation,
            )
            all_skipped.extend(skipped)
            if replaced > 0:
                files_modified += 1
                total_replaced += replaced
                if not args.dry_run:
                    kt_file.write_text(updated, encoding="utf-8")
        mode = "DRY-RUN " if args.dry_run else ""
        print(
            f"[migrate_linkpoint_icons] {mode}migrated {total_replaced} icon reference(s) "
            f"across {files_modified} file(s); {len(all_skipped)} ambiguous site(s) skipped."
        )
        for skipped_item in all_skipped:
            print(f"  ambiguous: {skipped_item}")

    observed_counts, total_lp = scan_ui_icon_counts(repo_root)
    allowlist_path = repo_root / RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH

    if args.ratchet_allowlist:
        rendered = render_ratcheted_allowlist(allowlist_path, observed_counts)
        if not args.dry_run:
            allowlist_path.write_text(rendered, encoding="utf-8")
        mode = "DRY-RUN " if args.dry_run else ""
        print(
            f"[migrate_linkpoint_icons] {mode}ratcheted allowlist to "
            f"{len(observed_counts)} file(s), {sum(observed_counts.values())} total site(s)."
        )

    allowlist, parse_errors = (
        load_raw_material_icons_allowlist(allowlist_path) if allowlist_path.is_file() else ({}, [])
    )

    if args.report:
        total_raw = sum(observed_counts.values())
        total_icons = total_raw + total_lp
        adoption_pct = (100.0 * total_lp / total_icons) if total_icons > 0 else 100.0
        total_budget = sum(allowlist.values())
        slack = total_budget - total_raw
        print(
            f"[migrate_linkpoint_icons] report: raw={total_raw} ({len(observed_counts)} files), "
            f"LinkpointIcons={total_lp}, adoption={adoption_pct:.2f}%, "
            f"allowlist_budget={total_budget} ({len(allowlist)} files), slack={slack}"
        )

    if args.check_slack:
        issues = list(parse_errors) + find_allowlist_slack(observed_counts, allowlist)
        if issues:
            for issue in issues:
                sys.stderr.write(f"migrate_linkpoint_icons slack error: {issue}\n")
            return 1
        print("[migrate_linkpoint_icons] OK: allowlist matches exact observed counts with 0 slack.")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
