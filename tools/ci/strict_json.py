#!/usr/bin/env python3
"""Strict JSON loading helpers that reject duplicate object keys."""

from __future__ import annotations

import json
from typing import Any


def _reject_duplicate_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    obj: dict[str, Any] = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f"Duplicate JSON key: {key!r}")
        obj[key] = value
    return obj


def loads_json_strict(text: str) -> Any:
    """Parse a JSON string, raising ValueError if any object contains duplicate keys."""
    return json.loads(text, object_pairs_hook=_reject_duplicate_keys)


def load_json_strict(path: str) -> Any:
    """Load and parse a UTF-8 JSON file, raising ValueError on duplicate keys."""
    with open(path, encoding="utf-8") as fh:
        return json.load(fh, object_pairs_hook=_reject_duplicate_keys)
