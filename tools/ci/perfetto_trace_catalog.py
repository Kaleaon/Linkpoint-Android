#!/usr/bin/env python3
"""Shared loader for the canonical Linkpoint.* Perfetto trace catalog."""

from __future__ import annotations

from dataclasses import dataclass
import json
from pathlib import Path
import re
from typing import Any

CATALOG_PATH = Path(__file__).resolve().with_name("perfetto_trace_catalog.json")
CATALOG_REPO_PATH = "tools/ci/perfetto_trace_catalog.json"

_VALID_TIERS = frozenset({"core", "subsystem"})
_NON_ALNUM_RE = re.compile(r"[^A-Za-z0-9]+")


@dataclass(frozen=True)
class ExactTraceSection:
    slice_name: str
    metric_name: str
    tier: str
    required_in_baseline: bool


@dataclass(frozen=True)
class PrefixTraceSection:
    slice_prefix: str
    metric_prefix: str
    metric_suffix: str
    tier: str
    known_labels: tuple[str, ...]

    def metric_name_for_label(self, label: str) -> str:
        token = normalize_metric_token(label)
        if not token:
            raise ValueError(
                f"Label {label!r} for prefix {self.slice_prefix!r} normalizes to an empty metric token"
            )
        return f"{self.metric_prefix}{token}{self.metric_suffix}"

    def expanded_metric_names(self) -> tuple[str, ...]:
        return tuple(self.metric_name_for_label(label) for label in self.known_labels)


@dataclass(frozen=True)
class WrapperExclusion:
    slice_name: str
    reason: str


@dataclass(frozen=True)
class PerfettoTraceCatalog:
    schema_version: int
    exact_sections: tuple[ExactTraceSection, ...]
    prefix_sections: tuple[PrefixTraceSection, ...]
    wrapper_exclusions: tuple[WrapperExclusion, ...]

    @property
    def required_viewport_renderer_trace_metrics(self) -> tuple[str, ...]:
        return tuple(
            entry.metric_name
            for entry in self.exact_sections
            if entry.required_in_baseline
        )

    @property
    def core_viewport_renderer_trace_metrics(self) -> tuple[str, ...]:
        return tuple(
            entry.metric_name
            for entry in self.exact_sections
            if entry.tier == "core"
        )

    @property
    def subsystem_viewport_renderer_trace_metrics(self) -> tuple[str, ...]:
        exact_subsystems = [
            entry.metric_name
            for entry in self.exact_sections
            if entry.tier == "subsystem"
        ]
        prefix_subsystems = [
            metric_name
            for prefix in self.prefix_sections
            if prefix.tier == "subsystem"
            for metric_name in prefix.expanded_metric_names()
        ]
        return tuple([*exact_subsystems, *prefix_subsystems])

    @property
    def all_viewport_renderer_trace_metrics(self) -> tuple[str, ...]:
        return (
            *self.core_viewport_renderer_trace_metrics,
            *self.subsystem_viewport_renderer_trace_metrics,
        )

    @property
    def renderer_trace_metric_tokens(self) -> tuple[str, ...]:
        return tuple(f".{metric}." for metric in self.all_viewport_renderer_trace_metrics)


def normalize_metric_token(label: str) -> str:
    """Normalize a trace label into a PascalCase alphanumeric metric token."""
    parts = [part for part in _NON_ALNUM_RE.split(label.strip()) if part]
    return "".join(part[0].upper() + part[1:] for part in parts)


def _require_non_empty_str(value: Any, context: str) -> str:
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{context} must be a non-empty string")
    return value


def load_perfetto_trace_catalog(path: Path | None = None) -> PerfettoTraceCatalog:
    """Load and validate tools/ci/perfetto_trace_catalog.json."""
    target = CATALOG_PATH if path is None else Path(path)
    raw = json.loads(target.read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise ValueError(f"{target} must contain a JSON object")

    schema_version = raw.get("schemaVersion")
    if type(schema_version) is not int or schema_version != 1:
        raise ValueError(f"{target}: unsupported schemaVersion {schema_version!r}")

    raw_exact = raw.get("exactSections")
    if not isinstance(raw_exact, list) or not raw_exact:
        raise ValueError(f"{target}: 'exactSections' must be a non-empty list")

    exact_sections: list[ExactTraceSection] = []
    seen_slices: set[str] = set()
    seen_metrics: set[str] = set()
    for idx, item in enumerate(raw_exact):
        if not isinstance(item, dict):
            raise ValueError(f"{target}: exactSections[{idx}] must be a JSON object")
        slice_name = _require_non_empty_str(item.get("sliceName"), f"exactSections[{idx}].sliceName")
        metric_name = _require_non_empty_str(item.get("metricName"), f"exactSections[{idx}].metricName")
        tier = _require_non_empty_str(item.get("tier"), f"exactSections[{idx}].tier")
        required = item.get("requiredInBaseline", False)
        if tier not in _VALID_TIERS:
            raise ValueError(f"{target}: exactSections[{idx}].tier {tier!r} must be one of {sorted(_VALID_TIERS)}")
        if type(required) is not bool:
            raise ValueError(f"{target}: exactSections[{idx}].requiredInBaseline must be a boolean")
        if not slice_name.startswith("Linkpoint."):
            raise ValueError(f"{target}: exactSections[{idx}].sliceName must start with 'Linkpoint.'")
        if not metric_name.isalnum():
            raise ValueError(f"{target}: exactSections[{idx}].metricName {metric_name!r} must be alphanumeric")
        if slice_name in seen_slices:
            raise ValueError(f"{target}: duplicate sliceName {slice_name!r}")
        if metric_name in seen_metrics:
            raise ValueError(f"{target}: duplicate metricName {metric_name!r}")
        seen_slices.add(slice_name)
        seen_metrics.add(metric_name)
        exact_sections.append(
            ExactTraceSection(
                slice_name=slice_name,
                metric_name=metric_name,
                tier=tier,
                required_in_baseline=required,
            )
        )

    raw_prefixes = raw.get("prefixSections", [])
    if not isinstance(raw_prefixes, list):
        raise ValueError(f"{target}: 'prefixSections' must be a list")

    prefix_sections: list[PrefixTraceSection] = []
    seen_prefixes: set[str] = set()
    for idx, item in enumerate(raw_prefixes):
        if not isinstance(item, dict):
            raise ValueError(f"{target}: prefixSections[{idx}] must be a JSON object")
        slice_prefix = _require_non_empty_str(item.get("slicePrefix"), f"prefixSections[{idx}].slicePrefix")
        metric_prefix = _require_non_empty_str(item.get("metricPrefix"), f"prefixSections[{idx}].metricPrefix")
        metric_suffix = _require_non_empty_str(item.get("metricSuffix"), f"prefixSections[{idx}].metricSuffix")
        tier = _require_non_empty_str(item.get("tier"), f"prefixSections[{idx}].tier")
        raw_labels = item.get("knownLabels")
        if tier not in _VALID_TIERS:
            raise ValueError(f"{target}: prefixSections[{idx}].tier {tier!r} must be one of {sorted(_VALID_TIERS)}")
        if not slice_prefix.startswith("Linkpoint.") or not slice_prefix.endswith("."):
            raise ValueError(
                f"{target}: prefixSections[{idx}].slicePrefix {slice_prefix!r} must start with 'Linkpoint.' and end with '.'"
            )
        if not isinstance(raw_labels, list) or not raw_labels:
            raise ValueError(f"{target}: prefixSections[{idx}].knownLabels must be a non-empty list")
        if slice_prefix in seen_prefixes:
            raise ValueError(f"{target}: duplicate slicePrefix {slice_prefix!r}")
        seen_prefixes.add(slice_prefix)
        labels = tuple(_require_non_empty_str(lbl, f"prefixSections[{idx}].knownLabels") for lbl in raw_labels)
        entry = PrefixTraceSection(
            slice_prefix=slice_prefix,
            metric_prefix=metric_prefix,
            metric_suffix=metric_suffix,
            tier=tier,
            known_labels=labels,
        )
        for metric_name in entry.expanded_metric_names():
            if not metric_name.isalnum():
                raise ValueError(f"{target}: expanded metricName {metric_name!r} must be alphanumeric")
            if metric_name in seen_metrics:
                raise ValueError(f"{target}: duplicate expanded metricName {metric_name!r}")
            seen_metrics.add(metric_name)
        prefix_sections.append(entry)

    raw_wrappers = raw.get("wrapperExclusions", [])
    if not isinstance(raw_wrappers, list):
        raise ValueError(f"{target}: 'wrapperExclusions' must be a list")

    wrapper_exclusions: list[WrapperExclusion] = []
    seen_wrappers: set[str] = set()
    for idx, item in enumerate(raw_wrappers):
        if not isinstance(item, dict):
            raise ValueError(f"{target}: wrapperExclusions[{idx}] must be a JSON object")
        slice_name = _require_non_empty_str(item.get("sliceName"), f"wrapperExclusions[{idx}].sliceName")
        reason = _require_non_empty_str(item.get("reason"), f"wrapperExclusions[{idx}].reason")
        if not slice_name.startswith("Linkpoint."):
            raise ValueError(f"{target}: wrapperExclusions[{idx}].sliceName must start with 'Linkpoint.'")
        if slice_name in seen_slices or slice_name in seen_wrappers:
            raise ValueError(f"{target}: wrapperExclusion {slice_name!r} duplicates another catalog entry")
        seen_wrappers.add(slice_name)
        wrapper_exclusions.append(WrapperExclusion(slice_name=slice_name, reason=reason))

    return PerfettoTraceCatalog(
        schema_version=schema_version,
        exact_sections=tuple(exact_sections),
        prefix_sections=tuple(prefix_sections),
        wrapper_exclusions=tuple(wrapper_exclusions),
    )


DEFAULT_CATALOG = load_perfetto_trace_catalog()
REQUIRED_VIEWPORT_RENDERER_TRACE_METRICS = DEFAULT_CATALOG.required_viewport_renderer_trace_metrics
CORE_VIEWPORT_RENDERER_TRACE_METRICS = DEFAULT_CATALOG.core_viewport_renderer_trace_metrics
SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS = DEFAULT_CATALOG.subsystem_viewport_renderer_trace_metrics
ALL_VIEWPORT_RENDERER_TRACE_METRICS = DEFAULT_CATALOG.all_viewport_renderer_trace_metrics
RENDERER_TRACE_METRIC_TOKENS = DEFAULT_CATALOG.renderer_trace_metric_tokens
