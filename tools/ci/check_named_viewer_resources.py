#!/usr/bin/env python3
"""Fast pre-merge guardrail for static named viewer resources.

Mirrors `UiLocalizationCoverageTest.allStaticNamedViewerResourceKeysResolveInAppTableAndBaseXml()`
using only the Python 3 standard library so unregistered static named string/plural keys
fail fast in `Repo Guardrails` before Gradle unit-test shards execute.

Checks:
  1. Every static `viewerStringResource`, `stringResByName`, `getStringByName`, and
     `labelResName` string key across `<module>/src/main/kotlin/**/*.kt` is registered
     in a wired `AppViewerUiNamedResources*.kt` lookup chunk and defined as `<string>`
     in some module's base `src/main/res/values/*.xml` catalog.
  2. Every static `viewerPluralStringResource`, `pluralResByName`, and
     `getQuantityStringByName` plural key across `<module>/src/main/kotlin/**/*.kt` is
     registered in `AppViewerUiNamedResources*.kt` and defined as `<plurals>` in some
     module's base `src/main/res/values/*.xml` catalog.
  3. Every `resolveStringResChunk*` helper defined in `AppViewerUiNamedResourcesChunks*.kt`
     is invoked from `AppViewerUiNamedResources.kt`.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
NAMED_RESOURCES_DIR_REL = Path("app/src/main/kotlin/app/linkpoint/viewer/host")

_NAMED_LOOKUP_TOKENS: tuple[str, ...] = (
    "viewerStringResource",
    "stringResByName",
    "getStringByName",
    "labelResName",
    "viewerPluralStringResource",
    "pluralResByName",
    "getQuantityStringByName",
)

# Kept 1:1 with UiLocalizationCoverageTest.allStaticNamedViewerResourceKeysResolveInAppTableAndBaseXml().
STRING_CALL_RE = re.compile(
    r'\b(?:viewerStringResource|stringResByName)\s*\(\s*(?:name\s*=\s*)?"([a-z0-9_]+)"'
    r'|\bgetStringByName\s*\(\s*(?:context\s*=\s*)?[^,()]+,\s*(?:name\s*=\s*)?"([a-z0-9_]+)"'
    r'|\blabelResName\s*=\s*"([a-z0-9_]+)"',
    re.DOTALL,
)
PLURAL_CALL_RE = re.compile(
    r'\b(?:viewerPluralStringResource|pluralResByName)\s*\(\s*(?:name\s*=\s*)?"([a-z0-9_]+)"'
    r'|\bgetQuantityStringByName\s*\(\s*(?:context\s*=\s*)?[^,()]+,\s*(?:name\s*=\s*)?"([a-z0-9_]+)"',
    re.DOTALL,
)

STRING_MAPPING_RE = re.compile(
    r'"([a-z0-9_]+)"\s*->\s*[A-Za-z_][A-Za-z0-9_.]*\.string\.[A-Za-z_][A-Za-z0-9_]*'
)
PLURAL_MAPPING_RE = re.compile(
    r'"([a-z0-9_]+)"\s*->\s*[A-Za-z_][A-Za-z0-9_.]*\.plurals\.[A-Za-z_][A-Za-z0-9_]*'
)
CHUNK_DEF_RE = re.compile(r'\bfun\s+(resolveStringResChunk\d+)\s*\(')
CHUNK_CALL_RE = re.compile(r'\b(resolveStringResChunk\d+)\s*\(')


@dataclass(frozen=True)
class NamedResourceViolation:
    kind: str
    key: str
    detail: str

    def format(self) -> str:
        return f"[{self.kind}] {self.key}: {self.detail}"


def collect_base_xml_keys(repo_root: Path) -> tuple[set[str], set[str], list[NamedResourceViolation]]:
    """Collect `<string>` and `<plurals>` names from every `<module>/src/main/res/values/*.xml`."""
    xml_strings: set[str] = set()
    xml_plurals: set[str] = set()
    violations: list[NamedResourceViolation] = []

    if not repo_root.is_dir():
        return xml_strings, xml_plurals, [
            NamedResourceViolation("missing_repo_root", str(repo_root), "repository root does not exist")
        ]

    for module_dir in sorted(p for p in repo_root.iterdir() if p.is_dir() and not p.name.startswith(".")):
        values_dir = module_dir / "src" / "main" / "res" / "values"
        if not values_dir.is_dir():
            continue
        for xml_file in sorted(values_dir.glob("*.xml")):
            if not xml_file.is_file():
                continue
            try:
                tree = ET.parse(xml_file)
            except ET.ParseError as exc:
                rel = xml_file.relative_to(repo_root).as_posix()
                violations.append(
                    NamedResourceViolation("xml_parse_error", rel, f"failed to parse XML: {exc}")
                )
                continue
            root = tree.getroot()
            for child in root:
                tag = child.tag.rsplit("}", 1)[-1]
                name = child.attrib.get("name", "").strip()
                if not name:
                    continue
                if tag == "string":
                    xml_strings.add(name)
                elif tag == "plurals":
                    xml_plurals.add(name)

    return xml_strings, xml_plurals, violations


def collect_registered_named_resources(
    repo_root: Path,
) -> tuple[set[str], set[str], list[NamedResourceViolation]]:
    """Parse registered string and plural keys from `AppViewerUiNamedResources*.kt`."""
    host_dir = repo_root / NAMED_RESOURCES_DIR_REL
    main_file = host_dir / "AppViewerUiNamedResources.kt"
    violations: list[NamedResourceViolation] = []
    registered_strings: set[str] = set()
    registered_plurals: set[str] = set()

    if not main_file.is_file():
        violations.append(
            NamedResourceViolation(
                "missing_named_resources_table",
                main_file.relative_to(repo_root).as_posix(),
                "AppViewerUiNamedResources.kt not found",
            )
        )
        return registered_strings, registered_plurals, violations

    main_content = strip_kotlin_comments(main_file.read_text(encoding="utf-8"))
    wired_chunks = set(CHUNK_CALL_RE.findall(main_content))
    registered_strings.update(STRING_MAPPING_RE.findall(main_content))
    registered_plurals.update(PLURAL_MAPPING_RE.findall(main_content))

    for chunk_file in sorted(host_dir.glob("AppViewerUiNamedResourcesChunks*.kt")):
        if not chunk_file.is_file():
            continue
        content = strip_kotlin_comments(chunk_file.read_text(encoding="utf-8"))
        rel = chunk_file.relative_to(repo_root).as_posix()

        # Check every chunk function defined in this file is wired into AppViewerUiNamedResources.kt,
        # and only credit mappings inside wired chunks.
        chunk_defs = list(CHUNK_DEF_RE.finditer(content))
        if not chunk_defs:
            registered_strings.update(STRING_MAPPING_RE.findall(content))
            registered_plurals.update(PLURAL_MAPPING_RE.findall(content))
            continue

        for idx, match in enumerate(chunk_defs):
            fn_name = match.group(1)
            start = match.start()
            end = chunk_defs[idx + 1].start() if idx + 1 < len(chunk_defs) else len(content)
            body = content[start:end]
            if fn_name not in wired_chunks:
                violations.append(
                    NamedResourceViolation(
                        "unwired_resource_chunk",
                        fn_name,
                        f"defined in {rel} but not invoked by AppViewerUiNamedResources.resolveStringRes",
                    )
                )
                continue
            registered_strings.update(STRING_MAPPING_RE.findall(body))
            registered_plurals.update(PLURAL_MAPPING_RE.findall(body))

    return registered_strings, registered_plurals, violations


def collect_referenced_named_resources(
    repo_root: Path,
) -> tuple[dict[str, list[str]], dict[str, list[str]]]:
    """Scan `<module>/src/main/kotlin/**/*.kt` for static named string and plural lookups."""
    referenced_strings: dict[str, list[str]] = {}
    referenced_plurals: dict[str, list[str]] = {}

    for module_dir in sorted(p for p in repo_root.iterdir() if p.is_dir() and not p.name.startswith(".")):
        kotlin_root = module_dir / "src" / "main" / "kotlin"
        if not kotlin_root.is_dir():
            continue
        for kt_file in sorted(kotlin_root.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            raw_content = kt_file.read_text(encoding="utf-8")
            if not any(token in raw_content for token in _NAMED_LOOKUP_TOKENS):
                continue
            rel_path = kt_file.relative_to(repo_root).as_posix()
            content = strip_kotlin_comments(raw_content)
            for match in STRING_CALL_RE.finditer(content):
                key = match.group(1) or match.group(2) or match.group(3)
                if key:
                    files = referenced_strings.setdefault(key, [])
                    if rel_path not in files:
                        files.append(rel_path)
            for match in PLURAL_CALL_RE.finditer(content):
                key = match.group(1) or match.group(2)
                if key:
                    files = referenced_plurals.setdefault(key, [])
                    if rel_path not in files:
                        files.append(rel_path)

    return referenced_strings, referenced_plurals


def check_named_viewer_resources(
    repo_root: Path,
) -> tuple[list[NamedResourceViolation], int, int]:
    """Validate all static named viewer resources in `repo_root`."""
    violations: list[NamedResourceViolation] = []
    xml_strings, xml_plurals, xml_violations = collect_base_xml_keys(repo_root)
    violations.extend(xml_violations)

    registered_strings, registered_plurals, table_violations = collect_registered_named_resources(
        repo_root
    )
    violations.extend(table_violations)

    referenced_strings, referenced_plurals = collect_referenced_named_resources(repo_root)

    for key in sorted(referenced_strings):
        files_str = ", ".join(referenced_strings[key])
        if key not in registered_strings:
            violations.append(
                NamedResourceViolation(
                    "missing_bridge_string",
                    key,
                    f"not registered in AppViewerUiNamedResources (referenced by {files_str})",
                )
            )
        if key not in xml_strings:
            violations.append(
                NamedResourceViolation(
                    "missing_xml_string",
                    key,
                    f"not defined in any module src/main/res/values/*.xml (referenced by {files_str})",
                )
            )

    for key in sorted(referenced_plurals):
        files_str = ", ".join(referenced_plurals[key])
        if key not in registered_plurals:
            violations.append(
                NamedResourceViolation(
                    "missing_bridge_plural",
                    key,
                    f"not registered in AppViewerUiNamedResources.resolvePluralRes (referenced by {files_str})",
                )
            )
        if key not in xml_plurals:
            violations.append(
                NamedResourceViolation(
                    "missing_xml_plural",
                    key,
                    f"not defined in any module src/main/res/values/*.xml (referenced by {files_str})",
                )
            )

    return violations, len(referenced_strings), len(referenced_plurals)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Verify every static named viewer string/plural lookup in Kotlin sources is "
            "registered in AppViewerUiNamedResources*.kt and defined in base values/*.xml."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=REPO_ROOT,
        help="Path to the repository root (defaults to the repo containing this script).",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, string_count, plural_count = check_named_viewer_resources(repo_root)
    if violations:
        print(
            f"check_named_viewer_resources error: found {len(violations)} violation(s):",
            file=sys.stderr,
        )
        for violation in violations[:50]:
            print(f"  - {violation.format()}", file=sys.stderr)
        if len(violations) > 50:
            print(f"  ... and {len(violations) - 50} more violation(s).", file=sys.stderr)
        return 1

    print(
        f"[check_named_viewer_resources] OK: verified {string_count} static named string key(s) "
        f"and {plural_count} static named plural key(s) against AppViewerUiNamedResources and base XML catalogs."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
