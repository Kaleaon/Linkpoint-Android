#!/usr/bin/env python3
"""Strict JSON loading helpers that reject duplicate object keys."""

from __future__ import annotations

import json
import os
import re
from typing import Any

HEX_COMMIT_SHA_RE = re.compile(r"^[0-9a-fA-F]{40}$")
RUN_ID_RE = re.compile(r"^[1-9][0-9]*$")
_WORKFLOW_INPUT_DEFAULT_RE = re.compile(
    r"^\s+default:\s*['\"]?([^'\"#\s]+)['\"]?\s*(?:#.*)?$"
)
_WORKFLOW_ENV_FALLBACK_RE = re.compile(
    r"^\s+([A-Z0-9_]+):\s*\$\{\{\s*inputs\.([a-z0-9_]+)\s*\|\|\s*['\"]([^'\"]+)['\"]\s*\}\}\s*(?:#.*)?$"
)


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


def is_valid_commit_sha(sha: Any) -> bool:
    """Return True iff sha is a 40-character hexadecimal Git commit SHA string."""
    return isinstance(sha, str) and bool(HEX_COMMIT_SHA_RE.fullmatch(sha.strip()))


def is_valid_run_id(run_id: Any) -> bool:
    """Return True iff run_id is a positive integer GitHub Actions run ID string."""
    return isinstance(run_id, str) and bool(RUN_ID_RE.fullmatch(run_id.strip()))


def require_valid_commit_sha(sha: Any, context: str) -> str:
    """Validate that sha is a 40-character hexadecimal Git commit SHA, rejecting placeholders."""
    if not isinstance(sha, str) or not sha.strip():
        raise ValueError(f"{context} must be a 40-character hexadecimal Git commit SHA (got {sha!r})")
    normalized = sha.strip()
    if normalized.lower() in ("local", "unknown", "placeholder", "dev", "head") or not is_valid_commit_sha(normalized):
        raise ValueError(
            f"{context} must be a 40-character hexadecimal Git commit SHA (got {sha!r})"
        )
    return normalized


def parse_refresh_workflow_defaults(
    workflow_path: str,
    *,
    job_id: str | tuple[str, ...] | None = None,
) -> tuple[dict[str, str], dict[str, str]]:
    """Extract workflow_dispatch input defaults and job env fallbacks using stdlib only."""
    if not os.path.isfile(workflow_path):
        raise FileNotFoundError(f"Refresh workflow file not found: {workflow_path}")
    with open(workflow_path, encoding="utf-8") as fh:
        lines = fh.readlines()

    target_job_ids: tuple[str, ...] | None = (
        (job_id,) if isinstance(job_id, str) else job_id
    )

    input_defaults: dict[str, str] = {}
    env_fallbacks: dict[str, str] = {}

    in_workflow_dispatch = False
    in_inputs = False
    current_input: str | None = None

    in_jobs = False
    in_target_job = False

    for raw_line in lines:
        line = raw_line.rstrip("\r\n")
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(line) - len(line.lstrip(" "))

        if indent == 0:
            in_workflow_dispatch = False
            in_inputs = False
            current_input = None
            in_jobs = stripped == "jobs:"
            in_target_job = False
            continue

        if not in_jobs:
            if indent == 2:
                in_workflow_dispatch = stripped == "workflow_dispatch:"
                in_inputs = False
                current_input = None
            elif in_workflow_dispatch and indent == 4:
                in_inputs = stripped == "inputs:"
                current_input = None
            elif in_inputs and indent == 6 and stripped.endswith(":"):
                current_input = stripped[:-1].strip()
            elif in_inputs and current_input and indent == 8:
                match = _WORKFLOW_INPUT_DEFAULT_RE.match(line)
                if match:
                    input_defaults[current_input] = match.group(1)
        else:
            if indent == 2 and stripped.endswith(":"):
                found_job = stripped[:-1].strip()
                in_target_job = (target_job_ids is None) or (found_job in target_job_ids)
            elif in_target_job:
                match = _WORKFLOW_ENV_FALLBACK_RE.match(line)
                if match:
                    env_name, _input_name, fallback_val = match.groups()
                    env_fallbacks[env_name] = fallback_val

    return input_defaults, env_fallbacks


def validate_threshold_workflow_alignment(
    baseline_doc: dict[str, Any],
    workflow_path: str,
    *,
    baseline_source: str = "<baseline>",
    job_id: str | tuple[str, ...] | None = None,
    expected_mappings: tuple[tuple[str, str, str, type], ...] = (
        ("softThresholdPct", "soft_threshold_pct", "SOFT_THRESHOLD_PCT", float),
        ("hardThresholdPct", "hard_threshold_pct", "HARD_THRESHOLD_PCT", float),
    ),
    optional_mappings: tuple[tuple[str, str, str, type], ...] = (),
    job_label: str | None = None,
) -> None:
    """Verify baseline defaults match refresh workflow input defaults and env fallbacks."""
    defaults = baseline_doc.get("defaults")
    if not isinstance(defaults, dict):
        raise ValueError(f"Baseline file {baseline_source!r} must contain a 'defaults' JSON object")

    input_defaults, env_fallbacks = parse_refresh_workflow_defaults(workflow_path, job_id=job_id)
    if job_label is None:
        if isinstance(job_id, str):
            job_label = f"jobs.{job_id}"
        elif isinstance(job_id, tuple) and job_id:
            job_label = f"jobs.({'|'.join(job_id)})"
        else:
            job_label = "jobs"

    active_mappings = list(expected_mappings)
    for mapping in optional_mappings:
        _, input_key, env_key, _ = mapping
        if input_key in input_defaults or env_key in env_fallbacks:
            active_mappings.append(mapping)

    mismatches: list[str] = []
    for baseline_key, input_key, env_key, caster in active_mappings:
        if baseline_key not in defaults:
            mismatches.append(f"{baseline_source} defaults.{baseline_key} is missing")
            continue
        baseline_val = caster(defaults[baseline_key])

        raw_input_val = input_defaults.get(input_key)
        if raw_input_val is None:
            mismatches.append(f"{workflow_path} workflow_dispatch.inputs.{input_key}.default is missing")
        else:
            try:
                parsed_input_val = caster(raw_input_val)
            except ValueError:
                mismatches.append(
                    f"{workflow_path} workflow_dispatch.inputs.{input_key}.default={raw_input_val!r} is not a valid {caster.__name__}"
                )
            else:
                if parsed_input_val != baseline_val:
                    mismatches.append(
                        f"defaults.{baseline_key}={baseline_val} != "
                        f"workflow_dispatch.inputs.{input_key}.default={parsed_input_val}"
                    )

        raw_env_val = env_fallbacks.get(env_key)
        if raw_env_val is None:
            mismatches.append(f"{workflow_path} {job_label} env.{env_key} fallback is missing")
        else:
            try:
                parsed_env_val = caster(raw_env_val)
            except ValueError:
                mismatches.append(
                    f"{workflow_path} {job_label} env.{env_key} fallback={raw_env_val!r} is not a valid {caster.__name__}"
                )
            else:
                if parsed_env_val != baseline_val:
                    mismatches.append(
                        f"defaults.{baseline_key}={baseline_val} != "
                        f"{job_label} env.{env_key} fallback={parsed_env_val}"
                    )

    if mismatches:
        raise ValueError(
            f"Baseline defaults in {baseline_source!r} drifted from {workflow_path!r}: "
            + "; ".join(mismatches)
        )

