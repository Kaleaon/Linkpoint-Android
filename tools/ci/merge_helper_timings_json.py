#!/usr/bin/env python3
"""Git three-way key-level JSON merge driver for helper_test_shard_timings.json.

Invoked by Git via .gitattributes (`merge=helper-timings-json`) with:
    python3 tools/ci/merge_helper_timings_json.py %O %A %B %L

Merges `moduleTimingsSeconds` and `testCaseTimingsSeconds` by key in canonical
alphabetical order so disjoint timing updates across parallel branches merge
cleanly. Genuine same-key timing conflicts emit standard Git conflict markers
around only the conflicting entry and return exit code 1.

Falls back safely to `git merge-file` on malformed JSON, duplicate JSON keys,
unsupported schemaVersion, unexpected top-level fields, or conflicting `source`
or `provenance` metadata edits.
"""

from __future__ import annotations

import json
import math
from pathlib import Path
import sys
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from xml_merge_common import (  # noqa: E402
    DEFAULT_MARKER_SIZE,
    fallback_git_merge_file,
    format_conflict,
    normalize_newlines,
    read_merge_inputs,
    run_merge_driver_cli,
)

EXPECTED_SCHEMA_VERSION = 2
_ALLOWED_TOP_LEVEL_KEYS = frozenset(
    {
        "schemaVersion",
        "source",
        "provenance",
        "moduleTimingsSeconds",
        "testCaseTimingsSeconds",
    }
)
_MISSING = object()


def _strict_object_pairs_hook(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    obj: dict[str, Any] = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f"Duplicate JSON key: {key!r}")
        obj[key] = value
    return obj


def _validate_timing_map(raw: object, field_name: str, file_path: Path) -> dict[str, int | float]:
    if not isinstance(raw, dict):
        raise ValueError(f"{file_path}: '{field_name}' must be a JSON object.")
    validated: dict[str, int | float] = {}
    for key, value in raw.items():
        if not isinstance(key, str) or not key.strip():
            raise ValueError(f"{file_path}: invalid key {key!r} in '{field_name}'.")
        if (
            isinstance(value, bool)
            or not isinstance(value, (int, float))
            or not math.isfinite(float(value))
            or float(value) < 0.0
        ):
            raise ValueError(
                f"{file_path}: invalid duration {value!r} for {field_name}[{key!r}]."
            )
        validated[key] = value
    return validated


def _parse_timings_doc(
    raw_text: str,
    file_path: Path,
    *,
    allow_empty: bool = False,
) -> dict[str, Any] | None:
    normalized = normalize_newlines(raw_text)
    if allow_empty and normalized.strip() == "":
        return None
    try:
        doc = json.loads(normalized, object_pairs_hook=_strict_object_pairs_hook)
    except (ValueError, json.JSONDecodeError) as exc:
        raise ValueError(f"{file_path}: invalid JSON: {exc}") from exc

    if not isinstance(doc, dict):
        raise ValueError(f"{file_path}: top-level JSON value must be an object.")
    unknown_keys = set(doc.keys()) - _ALLOWED_TOP_LEVEL_KEYS
    if unknown_keys:
        raise ValueError(f"{file_path}: unexpected top-level keys: {sorted(unknown_keys)}")

    schema_version = doc.get("schemaVersion")
    if (
        isinstance(schema_version, bool)
        or not isinstance(schema_version, int)
        or schema_version != EXPECTED_SCHEMA_VERSION
    ):
        raise ValueError(
            f"{file_path}: unsupported schemaVersion {schema_version!r} "
            f"(expected {EXPECTED_SCHEMA_VERSION})."
        )

    source = doc.get("source")
    if not isinstance(source, str) or not source.strip():
        raise ValueError(f"{file_path}: 'source' must be a non-empty string.")

    provenance = doc.get("provenance", _MISSING)
    if provenance is not _MISSING and provenance is not None and not isinstance(provenance, dict):
        raise ValueError(f"{file_path}: 'provenance' must be a JSON object or null.")

    modules = _validate_timing_map(doc.get("moduleTimingsSeconds"), "moduleTimingsSeconds", file_path)
    cases = _validate_timing_map(doc.get("testCaseTimingsSeconds"), "testCaseTimingsSeconds", file_path)

    return {
        "schemaVersion": schema_version,
        "source": source,
        "provenance": provenance,
        "moduleTimingsSeconds": modules,
        "testCaseTimingsSeconds": cases,
    }


def _merge_optional_value(base_val: Any, ours_val: Any, theirs_val: Any) -> tuple[bool, Any]:
    """Three-way merge an arbitrary equality-comparable value (supporting `_MISSING`).

    Returns `(ok, merged_value)`. `ok` is `False` on conflict.
    """
    if ours_val == theirs_val:
        return True, ours_val
    if base_val is _MISSING:
        if ours_val is _MISSING:
            return True, theirs_val
        if theirs_val is _MISSING:
            return True, ours_val
        return False, None
    if ours_val == base_val:
        return True, theirs_val
    if theirs_val == base_val:
        return True, ours_val
    return False, None


def _merge_timing_map(
    base_map: dict[str, int | float],
    ours_map: dict[str, int | float],
    theirs_map: dict[str, int | float],
) -> tuple[list[tuple[str, str, int | float | None, int | float | None]], bool]:
    """Three-way merge a timing map in sorted key order.

    Returns `(items, has_conflict)` where each item is either:
    - `("ok", key, value, None)`
    - `("conflict", key, ours_value_or_None, theirs_value_or_None)`
    """
    all_keys = sorted(base_map.keys() | ours_map.keys() | theirs_map.keys())
    items: list[tuple[str, str, int | float | None, int | float | None]] = []
    has_conflict = False

    for key in all_keys:
        b = base_map.get(key)
        o = ours_map.get(key)
        t = theirs_map.get(key)

        if o == t:
            if o is not None:
                items.append(("ok", key, o, None))
        elif o == b:
            if t is not None:
                items.append(("ok", key, t, None))
        elif t == b:
            if o is not None:
                items.append(("ok", key, o, None))
        else:
            has_conflict = True
            items.append(("conflict", key, o, t))

    return items, has_conflict


def _format_timing_map_with_conflicts(
    field_name: str,
    items: list[tuple[str, str, int | float | None, int | float | None]],
    marker_size: int,
    *,
    trailing_comma: bool,
) -> list[str]:
    comma = "," if trailing_comma else ""
    if not items:
        return [f'  {json.dumps(field_name)}: {{}}{comma}']

    lines = [f'  {json.dumps(field_name)}: {{']
    last_idx = len(items) - 1
    for idx, (status, key, v1, v2) in enumerate(items):
        entry_comma = "," if idx < last_idx else ""
        if status == "ok":
            lines.append(f"    {json.dumps(key)}: {json.dumps(v1)}{entry_comma}")
        else:
            ours_line = (
                f"    {json.dumps(key)}: {json.dumps(v1)}{entry_comma}"
                if v1 is not None
                else None
            )
            theirs_line = (
                f"    {json.dumps(key)}: {json.dumps(v2)}{entry_comma}"
                if v2 is not None
                else None
            )
            lines.append(format_conflict(ours_line, theirs_line, marker_size))
    lines.append(f"  }}{comma}")
    return lines


def _format_conflicted_document(
    *,
    source: str,
    provenance: Any,
    module_items: list[tuple[str, str, int | float | None, int | float | None]],
    case_items: list[tuple[str, str, int | float | None, int | float | None]],
    marker_size: int,
) -> str:
    lines = [
        "{",
        f'  "schemaVersion": {EXPECTED_SCHEMA_VERSION},',
        f'  "source": {json.dumps(source)},',
    ]
    if provenance is not _MISSING:
        prov_lines = json.dumps(provenance, indent=2).splitlines()
        if len(prov_lines) == 1:
            lines.append(f'  "provenance": {prov_lines[0]},')
        else:
            lines.append(f'  "provenance": {prov_lines[0]}')
            for middle in prov_lines[1:-1]:
                lines.append(f"  {middle}")
            lines.append(f"  {prov_lines[-1]},")

    lines.extend(
        _format_timing_map_with_conflicts(
            "moduleTimingsSeconds", module_items, marker_size, trailing_comma=True
        )
    )
    lines.extend(
        _format_timing_map_with_conflicts(
            "testCaseTimingsSeconds", case_items, marker_size, trailing_comma=False
        )
    )
    lines.append("}")
    return "\n".join(lines) + "\n"


def merge_helper_timings_json(
    base_path: Path,
    ours_path: Path,
    theirs_path: Path,
    *,
    marker_size: int = DEFAULT_MARKER_SIZE,
) -> int:
    """Perform a three-way key-level JSON merge of helper timing manifests into `ours_path`.

    Returns `0` on clean merge, `1` on key-level conflict, or the exit code of
    `git merge-file` on fallback.
    """
    marker_size, raw_inputs = read_merge_inputs(
        base_path, ours_path, theirs_path, marker_size=marker_size
    )
    if raw_inputs is None:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)
    base_raw, ours_raw, theirs_raw = raw_inputs

    try:
        base_doc = _parse_timings_doc(base_raw, base_path, allow_empty=True)
        ours_doc = _parse_timings_doc(ours_raw, ours_path)
        theirs_doc = _parse_timings_doc(theirs_raw, theirs_path)
    except ValueError:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    assert ours_doc is not None and theirs_doc is not None

    base_source = base_doc["source"] if base_doc is not None else _MISSING
    source_ok, merged_source = _merge_optional_value(
        base_source, ours_doc["source"], theirs_doc["source"]
    )
    if not source_ok or not isinstance(merged_source, str):
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    base_prov = base_doc["provenance"] if base_doc is not None else _MISSING
    prov_ok, merged_prov = _merge_optional_value(
        base_prov, ours_doc["provenance"], theirs_doc["provenance"]
    )
    if not prov_ok:
        return fallback_git_merge_file(base_path, ours_path, theirs_path, marker_size)

    base_modules = base_doc["moduleTimingsSeconds"] if base_doc is not None else {}
    base_cases = base_doc["testCaseTimingsSeconds"] if base_doc is not None else {}

    module_items, mod_conflict = _merge_timing_map(
        base_modules,
        ours_doc["moduleTimingsSeconds"],
        theirs_doc["moduleTimingsSeconds"],
    )
    case_items, case_conflict = _merge_timing_map(
        base_cases,
        ours_doc["testCaseTimingsSeconds"],
        theirs_doc["testCaseTimingsSeconds"],
    )

    if not mod_conflict and not case_conflict:
        payload: dict[str, Any] = {
            "schemaVersion": EXPECTED_SCHEMA_VERSION,
            "source": merged_source,
        }
        if merged_prov is not _MISSING:
            payload["provenance"] = merged_prov
        payload["moduleTimingsSeconds"] = {key: val for _, key, val, _ in module_items}
        payload["testCaseTimingsSeconds"] = {key: val for _, key, val, _ in case_items}
        ours_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8", newline="\n")
        return 0

    merged_text = _format_conflicted_document(
        source=merged_source,
        provenance=merged_prov,
        module_items=module_items,
        case_items=case_items,
        marker_size=marker_size,
    )
    ours_path.write_text(merged_text, encoding="utf-8", newline="\n")
    return 1


def main(argv: list[str] | None = None) -> int:
    return run_merge_driver_cli(
        description="Git three-way key-level JSON merge driver for helper_test_shard_timings.json.",
        merge_fn=merge_helper_timings_json,
        argv=argv,
    )


if __name__ == "__main__":
    raise SystemExit(main())
