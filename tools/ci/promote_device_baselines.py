#!/usr/bin/env python3
"""Validate and promote CI-calibrated device baselines and ART profiles.

Ingests candidate artifacts produced by the read-only refresh workflows:
- Emulator macrobenchmark (`macrobenchmark-baseline-refresh.yml`)
- Emulator multi-teleport PSS soak (`pss-soak-baseline-refresh.yml`)
- Emulator thermal stability (`thermal-stability-baseline-refresh.yml`)
- ART baseline & startup profiles (`baseline-profile-refresh.yml` / `physical-device-lab.yml`)
- Physical ARM64 macrobenchmark, PSS soak & thermal stability (`physical-device-lab.yml`)

Validates every required candidate in the requested scope BEFORE writing any
files (fail-closed, atomic validation), stages updated baselines/profiles into
the repository, activates the corresponding one-way CI ratchets, and emits a
Markdown provenance summary suitable for PR descriptions.

Uses only the Python standard library.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import subprocess
import sys
from typing import Any, Sequence

_CI_DIR = Path(__file__).resolve().parent
if str(_CI_DIR) not in sys.path:
    sys.path.insert(0, str(_CI_DIR))

import check_test_shard_timings_manifest
import report_benchmarks
import report_junit
import report_pss_soak
from strict_json import load_json_strict
import verify_thermal_stability_report

VALID_SCOPES: tuple[str, ...] = (
    "jvm",
    "macrobenchmark",
    "emulator-macrobenchmark",
    "pss-soak",
    "thermal-stability",
    "emulator",
    "profile",
    "emulator-and-profile",
    "physical-macrobenchmark",
    "physical-instrumentation",
    "physical-profile",
    "physical",
    "physical-and-profile",
    "opensim-live-latency",
    "opensim-workload",
    "opensim-workload-latency",
    "opensim",
    "app-test-shard-timings",
    "all",
)

SCOPE_TO_ARTIFACTS: dict[str, tuple[str, ...]] = {
    "jvm": ("jvm_benchmark",),
    "macrobenchmark": ("macrobenchmark",),
    "emulator-macrobenchmark": ("macrobenchmark",),
    "pss-soak": ("pss_soak",),
    "thermal-stability": ("thermal_stability",),
    "emulator": ("macrobenchmark", "pss_soak", "thermal_stability"),
    "profile": ("baseline_profile", "startup_profile"),
    "emulator-and-profile": (
        "macrobenchmark",
        "pss_soak",
        "thermal_stability",
        "baseline_profile",
        "startup_profile",
    ),
    "physical-macrobenchmark": ("physical_macrobenchmark",),
    "physical-instrumentation": (
        "physical_pss_soak",
        "physical_thermal_stability",
    ),
    "physical-profile": ("baseline_profile", "startup_profile"),
    "physical": (
        "physical_macrobenchmark",
        "physical_pss_soak",
        "physical_thermal_stability",
    ),
    "physical-and-profile": (
        "physical_macrobenchmark",
        "physical_pss_soak",
        "physical_thermal_stability",
        "baseline_profile",
        "startup_profile",
    ),
    "opensim-live-latency": ("opensim_live_latency",),
    "opensim-workload": ("opensim_workload", "opensim_workload_latency"),
    "opensim-workload-latency": ("opensim_workload_latency",),
    "opensim": ("opensim_live_latency", "opensim_workload", "opensim_workload_latency"),
    "app-test-shard-timings": ("app_test_shard_timings",),
    "all": (
        "jvm_benchmark",
        "macrobenchmark",
        "pss_soak",
        "thermal_stability",
        "baseline_profile",
        "startup_profile",
        "physical_macrobenchmark",
        "physical_pss_soak",
        "physical_thermal_stability",
        "opensim_live_latency",
        "opensim_workload",
        "opensim_workload_latency",
    ),
}

DEFAULT_CANDIDATE_FILENAMES: dict[str, str] = {
    "jvm_benchmark": "benchmark_baseline_candidate.json",
    "macrobenchmark": "macrobenchmark_baseline_candidate.json",
    "pss_soak": "pss_soak_baseline_candidate.json",
    "thermal_stability": "thermal_stability_baseline_candidate.json",
    "baseline_profile": "baseline-prof.txt",
    "startup_profile": "startup-prof.txt",
    "physical_macrobenchmark": "macrobenchmark_baseline_physical_candidate.json",
    "physical_pss_soak": "pss_soak_baseline_physical_candidate.json",
    "physical_thermal_stability": "thermal_stability_baseline_physical_candidate.json",
    "opensim_live_latency": "opensim_live_latency_baseline_candidate.json",
    "opensim_workload": "opensim_workload_baseline_candidate.json",
    "opensim_workload_latency": "opensim_workload_latency_baseline_candidate.json",
    "app_test_shard_timings": "app_test_shard_timings_candidate.json",
}

TARGET_REL_PATHS: dict[str, str] = {
    "jvm_benchmark": "tools/ci/benchmark_baseline.json",
    "macrobenchmark": "tools/ci/macrobenchmark_baseline.json",
    "pss_soak": "tools/ci/pss_soak_baseline.json",
    "thermal_stability": "tools/ci/thermal_stability_baseline.json",
    "baseline_profile": "app/src/main/baseline-prof.txt",
    "startup_profile": "app/src/main/startup-prof.txt",
    "physical_macrobenchmark": "tools/ci/macrobenchmark_baseline_physical.json",
    "physical_pss_soak": "tools/ci/pss_soak_baseline_physical.json",
    "physical_thermal_stability": "tools/ci/thermal_stability_baseline_physical.json",
    "opensim_live_latency": "tools/ci/opensim_live_latency_baseline.json",
    "opensim_workload": "tools/ci/opensim_workload_baseline.json",
    "opensim_workload_latency": "tools/ci/opensim_workload_latency_baseline.json",
    "app_test_shard_timings": "tools/ci/app_test_shard_timings.json",
}

REFRESH_WORKFLOW_REL_PATHS: dict[str, str] = {
    "jvm_benchmark": ".github/workflows/benchmark-baseline-refresh.yml",
    "macrobenchmark": ".github/workflows/macrobenchmark-baseline-refresh.yml",
    "pss_soak": ".github/workflows/pss-soak-baseline-refresh.yml",
    "thermal_stability": ".github/workflows/thermal-stability-baseline-refresh.yml",
    "physical_macrobenchmark": ".github/workflows/physical-device-lab.yml",
    "physical_pss_soak": ".github/workflows/physical-device-lab.yml",
    "physical_thermal_stability": ".github/workflows/physical-device-lab.yml",
    "opensim_live_latency": ".github/workflows/opensim-live-latency-baseline-refresh.yml",
    "opensim_workload": ".github/workflows/opensim-workload-baseline-refresh.yml",
    "opensim_workload_latency": ".github/workflows/opensim-workload-baseline-refresh.yml",
}

_ART_RULE_RE = re.compile(r"^[HSP]*L")
_WILDCARD_METHOD_TOKEN = "->**(**)**"
MIN_BASELINE_PROFILE_RULES = 10
MIN_STARTUP_PROFILE_RULES = 1
OPENSIM_LIVE_LATENCY_INSTRUMENTATION_PATHS: tuple[str, ...] = (
    "core/src/liveTest/",
    "core/src/testFixtures/kotlin/app/linkpoint/core/LiveLatencyMetrics.kt",
)


class PromotionValidationError(ValueError):
    """Raised when a candidate artifact is missing or fails strict validation."""


@dataclass(frozen=True)
class ValidatedArtifact:
    artifact_key: str
    source_path: Path
    target_rel_path: str
    rendered_text: str
    workflow: str
    run_id: str
    commit_sha: str
    detail: str


def _discover_candidate_file(artifacts_dir: Path, filename: str) -> Path:
    if not artifacts_dir.is_dir():
        raise PromotionValidationError(
            f"Artifacts directory does not exist: {artifacts_dir}"
        )
    matches = sorted(
        p for p in artifacts_dir.rglob(filename) if p.is_file()
    )
    if not matches:
        raise PromotionValidationError(
            f"Required candidate artifact {filename!r} not found under {artifacts_dir}"
        )
    if len(matches) > 1:
        listed = ", ".join(str(p) for p in matches[:5])
        raise PromotionValidationError(
            f"Multiple candidate artifacts named {filename!r} found under {artifacts_dir}: {listed}; "
            f"pass an explicit candidate path flag to disambiguate."
        )
    return matches[0]


def _resolve_candidate_path(
    artifact_key: str,
    explicit_path: Path | None,
    artifacts_dir: Path | None,
) -> Path:
    if explicit_path is not None:
        if not explicit_path.is_file():
            raise PromotionValidationError(
                f"Candidate file for {artifact_key!r} does not exist: {explicit_path}"
            )
        return explicit_path
    if artifacts_dir is not None:
        return _discover_candidate_file(
            artifacts_dir, DEFAULT_CANDIDATE_FILENAMES[artifact_key]
        )
    raise PromotionValidationError(
        f"No candidate source provided for {artifact_key!r}; "
        f"pass --artifacts-dir or the explicit candidate path flag."
    )


def _format_json_document(data: dict[str, Any]) -> str:
    return json.dumps(data, indent=2) + "\n"


def validate_jvm_benchmark_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        validated = report_benchmarks.validate_baseline_document(
            data,
            source=str(candidate_path),
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
        )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS["jvm_benchmark"]
        if workflow_path.is_file():
            report_benchmarks.validate_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=str(candidate_path),
            )
        suite_errors = report_benchmarks.validate_benchmark_suite_completeness(
            str(repo_root),
            baseline_doc=validated,
            require_static_metrics=True,
        )
        if suite_errors:
            details = "; ".join(f"{e['file']}: {e['message']}" for e in suite_errors)
            raise ValueError(f"Benchmark suite completeness check failed: {details}")
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"JVM benchmark candidate failed validation: {exc}"
        ) from exc

    commit = validated["commit"]
    benchmarks = validated["benchmarks"]
    digest = str(commit["benchmarksSha256"])
    return ValidatedArtifact(
        artifact_key="jvm_benchmark",
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS["jvm_benchmark"],
        rendered_text=_format_json_document(validated),
        workflow=str(commit["workflow"]),
        run_id=str(commit["runId"]),
        commit_sha=str(commit["sha"]),
        detail=(
            f"{len(benchmarks)} benchmark(s), "
            f"benchmarksSha256={digest[:12]}..."
        ),
    )


def validate_macrobenchmark_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
    artifact_key: str,
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        validated = report_benchmarks.validate_baseline_document(
            data,
            source=str(candidate_path),
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
            require_renderer_trace_baselines=True,
            require_scene_rez_baselines=True,
        )
        manifest_path = repo_root / "tools" / "ci" / "canonical_workloads.json"
        report_benchmarks.validate_workload_contract(
            validated.get("workloadContract"),
            manifest_path=manifest_path,
            allow_pending_calibration=False,
            source=str(candidate_path),
        )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS[artifact_key]
        if workflow_path.is_file():
            report_benchmarks.validate_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=str(candidate_path),
            )
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"Macrobenchmark candidate ({artifact_key}) failed validation: {exc}"
        ) from exc

    commit = validated["commit"]
    benchmarks = validated["benchmarks"]
    renderer_keys = sum(
        1
        for entry in benchmarks.values()
        if any(
            f".{metric}." in str(entry.get("metric", ""))
            for metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS
        )
    )
    digest = str(commit["benchmarksSha256"])
    return ValidatedArtifact(
        artifact_key=artifact_key,
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS[artifact_key],
        rendered_text=_format_json_document(validated),
        workflow=str(commit["workflow"]),
        run_id=str(commit["runId"]),
        commit_sha=str(commit["sha"]),
        detail=(
            f"{len(benchmarks)} benchmark(s), {renderer_keys} renderer* trace entries, "
            f"benchmarksSha256={digest[:12]}..."
        ),
    )


def validate_pss_soak_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
    artifact_key: str = "pss_soak",
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        validated = report_pss_soak.validate_baseline_document(
            data,
            source=str(candidate_path),
            require_run_provenance=True,
        )
        manifest_path = repo_root / "tools" / "ci" / "canonical_workloads.json"
        report_benchmarks.validate_workload_contract(
            validated.get("workloadContract"),
            manifest_path=manifest_path,
            allow_pending_calibration=False,
            required_tiers=report_pss_soak.REQUIRED_BASELINE_WORKLOAD_TIERS,
            source=str(candidate_path),
        )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS[artifact_key]
        if workflow_path.is_file():
            report_pss_soak.validate_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=str(candidate_path),
            )
        if artifact_key == "physical_pss_soak":
            emulator_pss_path = repo_root / TARGET_REL_PATHS["pss_soak"]
            if emulator_pss_path.is_file():
                report_pss_soak.validate_distinct_backends(
                    validated,
                    str(emulator_pss_path),
                    baseline_source=str(candidate_path),
                )
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"PSS soak candidate ({artifact_key}) failed validation: {exc}"
        ) from exc

    provenance = validated["provenance"]
    backends = sorted(validated["backends"].keys())
    return ValidatedArtifact(
        artifact_key=artifact_key,
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS[artifact_key],
        rendered_text=_format_json_document(validated),
        workflow=str(provenance["workflow"]),
        run_id=str(provenance["runId"]),
        commit_sha=str(provenance["commitSha"]),
        detail=f"{len(backends)} backend(s) ({', '.join(backends)})",
    )


def validate_thermal_stability_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
    artifact_key: str = "thermal_stability",
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        validated = verify_thermal_stability_report.validate_baseline_document(
            data,
            source=str(candidate_path),
            require_run_provenance=True,
        )
        manifest_path = repo_root / "tools" / "ci" / "canonical_workloads.json"
        report_benchmarks.validate_workload_contract(
            validated.get("workloadContract"),
            manifest_path=manifest_path,
            allow_pending_calibration=False,
            required_tiers=verify_thermal_stability_report.REQUIRED_BASELINE_WORKLOAD_TIERS,
            source=str(candidate_path),
        )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS[artifact_key]
        if workflow_path.is_file():
            verify_thermal_stability_report.validate_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=str(candidate_path),
            )
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"Thermal stability candidate ({artifact_key}) failed validation: {exc}"
        ) from exc

    provenance = validated["provenance"]
    backends = sorted(validated["backends"].keys())
    return ValidatedArtifact(
        artifact_key=artifact_key,
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS[artifact_key],
        rendered_text=_format_json_document(validated),
        workflow=str(provenance["workflow"]),
        run_id=str(provenance["runId"]),
        commit_sha=str(provenance["commitSha"]),
        detail=f"{len(backends)} backend(s) ({', '.join(backends)})",
    )


def validate_art_profile_candidate(
    candidate_path: Path,
    *,
    artifact_key: str,
    min_rules: int,
    require_method_rules: bool,
    workflow: str = "Baseline Profile Refresh",
) -> ValidatedArtifact:
    try:
        raw_text = candidate_path.read_text(encoding="utf-8")
    except OSError as exc:
        raise PromotionValidationError(
            f"ART profile candidate ({artifact_key}) could not be read: {exc}"
        ) from exc

    rule_lines: list[str] = []
    for raw_line in raw_text.splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        rule_lines.append(stripped)

    if not rule_lines:
        raise PromotionValidationError(
            f"ART profile candidate {candidate_path} ({artifact_key}) contains no profile rules."
        )

    wildcard_lines = [line for line in rule_lines if _WILDCARD_METHOD_TOKEN in line]
    if wildcard_lines:
        raise PromotionValidationError(
            f"ART profile candidate {candidate_path} ({artifact_key}) contains "
            f"{len(wildcard_lines)} forbidden wildcard '{_WILDCARD_METHOD_TOKEN}' rule(s); "
            f"expected trace-captured concrete ART rules."
        )

    art_rules = [line for line in rule_lines if _ART_RULE_RE.match(line)]
    if len(art_rules) < min_rules:
        raise PromotionValidationError(
            f"ART profile candidate {candidate_path} ({artifact_key}) contains "
            f"{len(art_rules)} valid ART rule(s), fewer than required minimum {min_rules}."
        )

    method_rules = [line for line in art_rules if "->" in line]
    if require_method_rules and not method_rules:
        raise PromotionValidationError(
            f"ART profile candidate {candidate_path} ({artifact_key}) contains 0 concrete "
            f"method signature rules (only class-level rules); expected trace-captured methods."
        )

    normalized = raw_text if raw_text.endswith("\n") else raw_text + "\n"
    return ValidatedArtifact(
        artifact_key=artifact_key,
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS[artifact_key],
        rendered_text=normalized,
        workflow=workflow,
        run_id="—",
        commit_sha="—",
        detail=f"{len(art_rules)} ART rule(s), {len(method_rules)} concrete method rule(s), 0 wildcards",
    )


def _run_git_command(repo_root: Path, *args: str) -> subprocess.CompletedProcess[str]:
    try:
        return subprocess.run(
            ["git", "-C", str(repo_root), *args],
            check=False,
            capture_output=True,
            text=True,
        )
    except OSError as exc:
        raise PromotionValidationError(
            f"Unable to run git in {repo_root} to verify live latency commit provenance: {exc}"
        ) from exc


def _is_shallow_git_repo(repo_root: Path) -> bool:
    result = _run_git_command(repo_root, "rev-parse", "--is-shallow-repository")
    return result.returncode == 0 and result.stdout.strip().lower() == "true"


def _validate_opensim_live_latency_commit_freshness(
    candidate_sha: str,
    *,
    repo_root: Path,
    candidate_path: Path,
) -> None:
    if not (repo_root / ".git").exists():
        return

    latest_touch = _run_git_command(
        repo_root,
        "log",
        "-n",
        "1",
        "--format=%H",
        "--",
        *OPENSIM_LIVE_LATENCY_INSTRUMENTATION_PATHS,
    )
    if latest_touch.returncode != 0:
        detail = (latest_touch.stderr or latest_touch.stdout).strip()
        raise PromotionValidationError(
            f"Unable to resolve latest live latency instrumentation commit in {repo_root} "
            f"for {candidate_path}: {detail or 'git log failed'}"
        )

    latest_touch_sha = latest_touch.stdout.strip()
    if not latest_touch_sha:
        return

    watched_desc = ", ".join(OPENSIM_LIVE_LATENCY_INSTRUMENTATION_PATHS)
    candidate_present = _run_git_command(
        repo_root, "cat-file", "-e", f"{candidate_sha}^{{commit}}"
    )
    if candidate_present.returncode != 0:
        shallow_note = (
            " (shallow git checkout detected; run 'git fetch --unshallow' or fetch full history)"
            if _is_shallow_git_repo(repo_root)
            else " (commit not present locally; fetch full git history before promoting)"
        )
        raise PromotionValidationError(
            f"OpenSim live latency candidate {candidate_path} commit.sha {candidate_sha} "
            f"cannot be verified against latest instrumentation commit {latest_touch_sha} "
            f"touching {watched_desc}{shallow_note}."
        )

    is_fresh = _run_git_command(
        repo_root, "merge-base", "--is-ancestor", latest_touch_sha, candidate_sha
    )
    if is_fresh.returncode == 0:
        return

    if is_fresh.returncode == 1:
        is_older = _run_git_command(
            repo_root, "merge-base", "--is-ancestor", candidate_sha, latest_touch_sha
        )
        if is_older.returncode == 0 and candidate_sha != latest_touch_sha:
            raise PromotionValidationError(
                f"OpenSim live latency candidate {candidate_path} commit.sha {candidate_sha} "
                f"predates latest live latency instrumentation commit {latest_touch_sha} "
                f"touching {watched_desc}; promote a candidate generated at or after "
                f"{latest_touch_sha[:10]}."
            )
        if _is_shallow_git_repo(repo_root):
            raise PromotionValidationError(
                f"OpenSim live latency candidate {candidate_path} commit.sha {candidate_sha} "
                f"ancestry against latest instrumentation commit {latest_touch_sha} "
                f"could not be resolved locally in a shallow git checkout; "
                "run 'git fetch --unshallow' before promoting."
            )
        raise PromotionValidationError(
            f"OpenSim live latency candidate {candidate_path} commit.sha {candidate_sha} "
            f"does not include latest live latency instrumentation commit {latest_touch_sha} "
            f"touching {watched_desc}; promote a candidate generated at or after "
            f"{latest_touch_sha[:10]}."
        )

    shallow_note = (
        " in a shallow git checkout; run 'git fetch --unshallow'"
        if _is_shallow_git_repo(repo_root)
        else ""
    )
    detail = (is_fresh.stderr or is_fresh.stdout).strip()
    raise PromotionValidationError(
        f"Unable to resolve commit ancestry between {candidate_sha} and "
        f"{latest_touch_sha}{shallow_note}: {detail or f'git merge-base exited {is_fresh.returncode}'}"
    )


def validate_opensim_live_latency_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        expected_instrumentation_sha256 = report_junit.compute_live_instrumentation_digest(
            repo_root
        )
        validated = report_junit.validate_latency_baseline_document(
            data,
            source=str(candidate_path),
            require_run_provenance=True,
            expected_instrumentation_sha256=expected_instrumentation_sha256,
            allow_pending_calibration=False,
        )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS["opensim_live_latency"]
        if workflow_path.is_file():
            report_junit.validate_latency_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=str(candidate_path),
            )
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"OpenSim live latency candidate failed validation: {exc}"
        ) from exc

    commit = validated["commit"]
    _validate_opensim_live_latency_commit_freshness(
        str(commit["sha"]),
        repo_root=repo_root,
        candidate_path=candidate_path,
    )
    metrics = validated["metrics"]
    telemetry = validated.get("telemetry") if isinstance(validated.get("telemetry"), dict) else {}
    digest = str(commit["instrumentationSha256"])
    return ValidatedArtifact(
        artifact_key="opensim_live_latency",
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS["opensim_live_latency"],
        rendered_text=_format_json_document(validated),
        workflow=str(commit["workflow"]),
        run_id=str(commit["runId"]),
        commit_sha=str(commit["sha"]),
        detail=(
            f"{len(metrics)} latency metric(s), {len(telemetry)} telemetry entry(s), "
            f"instrumentationSha256={digest[:12]}..."
        ),
    )


def validate_opensim_workload_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        manifest_path = repo_root / "tools" / "ci" / "canonical_workloads.json"
        if isinstance(data, dict):
            report_benchmarks.validate_workload_contract(
                data.get("workloadContract"),
                manifest_path=manifest_path,
                allow_pending_calibration=False,
                source=str(candidate_path),
            )
        validated = report_benchmarks.validate_baseline_document(
            data,
            source=str(candidate_path),
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
            require_renderer_trace_baselines=False,
            allow_pending_workload_calibration=False,
            manifest_path=manifest_path,
        )
        manifest = report_benchmarks.load_canonical_workloads(manifest_path)
        expected_suites = tuple(tier["id"] for tier in manifest["tiers"])
        present_suites = {
            str(entry.get("suite") or "").strip()
            for entry in validated["benchmarks"].values()
            if isinstance(entry, dict)
        }
        missing_suites = [suite for suite in expected_suites if suite not in present_suites]
        if missing_suites:
            raise ValueError(
                f"OpenSim workload candidate {str(candidate_path)!r} is missing canonical workload "
                f"suite(s): {', '.join(missing_suites)} (required: {', '.join(expected_suites)})"
            )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS["opensim_workload"]
        if workflow_path.is_file():
            alignment_source = (
                str(candidate_path)
                if "opensim" in candidate_path.name.lower()
                else f"opensim_workload_baseline ({candidate_path.name})"
            )
            report_benchmarks.validate_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=alignment_source,
            )
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"OpenSim workload candidate failed validation: {exc}"
        ) from exc

    commit = validated["commit"]
    benchmarks = validated["benchmarks"]
    digest = str(commit["benchmarksSha256"])
    return ValidatedArtifact(
        artifact_key="opensim_workload",
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS["opensim_workload"],
        rendered_text=_format_json_document(validated),
        workflow=str(commit["workflow"]),
        run_id=str(commit["runId"]),
        commit_sha=str(commit["sha"]),
        detail=f"{len(benchmarks)} benchmark(s), benchmarksSha256={digest[:12]}...",
    )


def validate_opensim_workload_latency_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
        expected_instrumentation_sha256 = report_junit.compute_live_instrumentation_digest(
            repo_root
        )
        validated = report_junit.validate_latency_baseline_document(
            data,
            source=str(candidate_path),
            require_run_provenance=True,
            expected_instrumentation_sha256=expected_instrumentation_sha256,
            allow_pending_calibration=False,
        )
        manifest_path = repo_root / "tools" / "ci" / "canonical_workloads.json"
        manifest = report_benchmarks.load_canonical_workloads(manifest_path)
        expected_profiles = tuple(tier["id"] for tier in manifest["tiers"])
        present_profiles: set[str] = set()
        for metric_key in validated["metrics"]:
            label = metric_key.split("::", 1)[0]
            profile_name = label.split(".", 1)[1] if "." in label else label
            present_profiles.add(profile_name)
        missing_profiles = [
            profile for profile in expected_profiles if profile not in present_profiles
        ]
        if missing_profiles:
            raise ValueError(
                f"OpenSim workload latency candidate {str(candidate_path)!r} is missing canonical "
                f"workload profile(s): {', '.join(missing_profiles)} "
                f"(required: {', '.join(expected_profiles)})"
            )
        workflow_path = repo_root / REFRESH_WORKFLOW_REL_PATHS["opensim_workload_latency"]
        if workflow_path.is_file():
            report_junit.validate_latency_baseline_workflow_alignment(
                validated,
                str(workflow_path),
                baseline_source=str(candidate_path),
            )
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"OpenSim workload latency candidate failed validation: {exc}"
        ) from exc

    commit = validated["commit"]
    _validate_opensim_live_latency_commit_freshness(
        str(commit["sha"]),
        repo_root=repo_root,
        candidate_path=candidate_path,
    )
    metrics = validated["metrics"]
    telemetry = validated.get("telemetry") if isinstance(validated.get("telemetry"), dict) else {}
    digest = str(commit["instrumentationSha256"])
    return ValidatedArtifact(
        artifact_key="opensim_workload_latency",
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS["opensim_workload_latency"],
        rendered_text=_format_json_document(validated),
        workflow=str(commit["workflow"]),
        run_id=str(commit["runId"]),
        commit_sha=str(commit["sha"]),
        detail=(
            f"{len(metrics)} workload latency metric(s), {len(telemetry)} telemetry entry(s), "
            f"instrumentationSha256={digest[:12]}..."
        ),
    )


APP_TEST_SHARD_COUNT = 4
APP_TEST_SHARD_MAX_SPREAD_RATIO = 0.15


def _compute_lpt_shard_loads(
    class_timings: dict[str, float],
    known_keys: set[str],
    shard_count: int = APP_TEST_SHARD_COUNT,
) -> list[float]:
    weights: dict[str, float] = {}
    for key, seconds in class_timings.items():
        weights[key] = float(seconds)
    for key in known_keys:
        if key not in weights:
            simple_name = key.rsplit("/", 1)[-1]
            weights[key] = 3.0 if "robolectric" in simple_name.lower() else 0.5
    loads = [0.0] * shard_count
    for _key, duration in sorted(weights.items(), key=lambda item: (-item[1], item[0])):
        best_idx = min(range(shard_count), key=lambda idx: loads[idx])
        loads[best_idx] += duration
    return loads


def validate_app_test_shard_timings_candidate(
    candidate_path: Path,
    *,
    repo_root: Path,
) -> ValidatedArtifact:
    try:
        data = load_json_strict(str(candidate_path))
    except (OSError, ValueError) as exc:
        raise PromotionValidationError(
            f"App test shard timings candidate failed JSON parsing: {exc}"
        ) from exc

    errors, stats = check_test_shard_timings_manifest.check_manifest_drift(
        repo_root,
        manifest_rel=str(candidate_path),
        require_provenance=True,
        reject_synthetic=True,
    )
    if errors:
        raise PromotionValidationError(
            "App test shard timings candidate failed validation: " + "; ".join(errors)
        )
    if stats.get("skipped"):
        raise PromotionValidationError(
            f"App test shard timings candidate could not be validated: {stats.get('reason')}"
        )

    assert isinstance(data, dict)
    provenance = data["provenance"]
    timings = {
        str(k): float(v) for k, v in data["classTimingsSeconds"].items()
    }
    discovered_keys = report_junit.discover_kotlin_test_keys(
        str(repo_root / check_test_shard_timings_manifest.DEFAULT_TEST_SRC_REL),
        exclude_roborazzi=True,
    )
    shard_loads = _compute_lpt_shard_loads(
        timings, discovered_keys, shard_count=APP_TEST_SHARD_COUNT
    )
    min_load = min(shard_loads)
    max_load = max(shard_loads)
    if min_load <= 0.0:
        raise PromotionValidationError(
            f"App test shard timings candidate produced non-positive 4-shard load: {shard_loads}"
        )
    spread_ratio = (max_load - min_load) / min_load
    if spread_ratio > APP_TEST_SHARD_MAX_SPREAD_RATIO:
        raise PromotionValidationError(
            f"App test shard timings candidate 4-shard LPT spread {spread_ratio * 100:.2f}% "
            f"exceeds {APP_TEST_SHARD_MAX_SPREAD_RATIO * 100:.1f}% (loads={[round(x, 2) for x in shard_loads]})."
        )

    return ValidatedArtifact(
        artifact_key="app_test_shard_timings",
        source_path=candidate_path,
        target_rel_path=TARGET_REL_PATHS["app_test_shard_timings"],
        rendered_text=_format_json_document(data),
        workflow=str(provenance["workflow"]),
        run_id=str(provenance["runId"]),
        commit_sha=str(provenance["commitSha"]),
        detail=(
            f"{data['classCount']} classes, {float(data['totalSeconds']):.1f}s total, "
            f"4-shard spread {spread_ratio * 100:.2f}%"
        ),
    )


def _replace_ratchet_token(
    file_path: Path,
    pattern: str,
    replacement: str,
) -> bool:
    if not file_path.is_file():
        return False
    original = file_path.read_text(encoding="utf-8")
    updated, count = re.subn(pattern, replacement, original, count=1, flags=re.MULTILINE)
    if count > 0 and updated != original:
        file_path.write_text(updated, encoding="utf-8")
        return True
    return False


def _activate_json_ratchet(
    file_path: Path,
    key: str,
) -> bool:
    if not file_path.is_file():
        return False
    data = load_json_strict(str(file_path))
    if not isinstance(data, dict):
        raise PromotionValidationError(
            f"Ratchet config {file_path} must be a JSON object."
        )
    if data.get(key) is True:
        return False
    data[key] = True
    file_path.write_text(_format_json_document(data), encoding="utf-8")
    return True


def apply_ci_ratchets(
    repo_root: Path,
    promoted_keys: set[str],
) -> list[str]:
    """Activate one-way strict CI ratchets for promoted artifact scopes."""
    activated: list[str] = []
    guardrails_path = repo_root / "tools" / "ci" / "check_repo_guardrails.sh"
    ratchet_config_path = repo_root / "tools" / "ci" / "device_baseline_ratchet.json"

    if "jvm_benchmark" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^JVM_BENCHMARK_STRICT="\$\{JVM_BENCHMARK_STRICT:-0\}"$',
            'JVM_BENCHMARK_STRICT="${JVM_BENCHMARK_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: JVM_BENCHMARK_STRICT=1")
        if _replace_ratchet_token(
            guardrails_path,
            (
                r'(^\s*if kind == "jvm":\n'
                r'\s+commit = data\.get\("commit"\) if isinstance\(data\.get\("commit"\), dict\) else \{\}\n'
                r'\s+return any\(bool\(str\(commit\.get\(k\) or ""\)\.strip\(\)\) for k in )'
                r'\("workflow", "runId"\)(\)$)'
            ),
            r'\1("workflow", "runId", "benchmarksSha256")\2',
        ):
            activated.append(
                "check_repo_guardrails.sh: baseline_has_calibrated_metadata(jvm) includes benchmarksSha256"
            )
        if _replace_ratchet_token(
            guardrails_path,
            (
                r'^if os\.environ\.get\("JVM_BENCHMARK_STRICT"\) == "1" or baseline_has_calibrated_metadata\(\n'
                r'\s+"tools/ci/benchmark_baseline\.json", "jvm"\n'
                r'\):\n'
                r'\s+jvm_args\.append\("--require-run-provenance"\)'
                r'(?:\nelse:\n(?:    .*\n)*?    \))?'
                r'$'
            ),
            'jvm_args.append("--require-run-provenance")',
        ):
            activated.append(
                "check_repo_guardrails.sh: unconditional --require-run-provenance for benchmark_baseline.json"
            )

    if "macrobenchmark" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^EMULATOR_MACROBENCHMARK_STRICT="\$\{EMULATOR_MACROBENCHMARK_STRICT:-0\}"$',
            'EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: EMULATOR_MACROBENCHMARK_STRICT=1")
        if _activate_json_ratchet(
            ratchet_config_path,
            "emulatorMacrobenchmarkFailOnNew",
        ):
            activated.append(
                "device_baseline_ratchet.json: emulatorMacrobenchmarkFailOnNew=true (--fail-on-new)"
            )

    if "pss_soak" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^PSS_SOAK_STRICT="\$\{PSS_SOAK_STRICT:-0\}"$',
            'PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: PSS_SOAK_STRICT=1")

    if "thermal_stability" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^THERMAL_STABILITY_STRICT="\$\{THERMAL_STABILITY_STRICT:-0\}"$',
            'THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: THERMAL_STABILITY_STRICT=1")

    if {"baseline_profile", "startup_profile"}.issubset(promoted_keys):
        if _replace_ratchet_token(
            guardrails_path,
            r'^STRICT_BASELINE_PROFILE="\$\{STRICT_BASELINE_PROFILE:-0\}"$',
            'STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: STRICT_BASELINE_PROFILE=1")

    if "physical_macrobenchmark" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^PHYSICAL_MACROBENCHMARK_STRICT="\$\{PHYSICAL_MACROBENCHMARK_STRICT:-0\}"$',
            'PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: PHYSICAL_MACROBENCHMARK_STRICT=1")
        if _activate_json_ratchet(
            ratchet_config_path,
            "physicalMacrobenchmarkFailOnNew",
        ):
            activated.append(
                "device_baseline_ratchet.json: physicalMacrobenchmarkFailOnNew=true (--fail-on-new)"
            )

    if "physical_pss_soak" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^PHYSICAL_PSS_SOAK_STRICT="\$\{PHYSICAL_PSS_SOAK_STRICT:-0\}"$',
            'PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: PHYSICAL_PSS_SOAK_STRICT=1")

    if "physical_thermal_stability" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^PHYSICAL_THERMAL_STABILITY_STRICT="\$\{PHYSICAL_THERMAL_STABILITY_STRICT:-0\}"$',
            'PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: PHYSICAL_THERMAL_STABILITY_STRICT=1")

    if "opensim_live_latency" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^OPENSIM_LIVE_LATENCY_STRICT="\$\{OPENSIM_LIVE_LATENCY_STRICT:-0\}"$',
            'OPENSIM_LIVE_LATENCY_STRICT="${OPENSIM_LIVE_LATENCY_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: OPENSIM_LIVE_LATENCY_STRICT=1")

    if "opensim_workload" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^OPENSIM_WORKLOAD_STRICT="\$\{OPENSIM_WORKLOAD_STRICT:-0\}"$',
            'OPENSIM_WORKLOAD_STRICT="${OPENSIM_WORKLOAD_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: OPENSIM_WORKLOAD_STRICT=1")

    if "opensim_workload_latency" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^OPENSIM_WORKLOAD_LATENCY_STRICT="\$\{OPENSIM_WORKLOAD_LATENCY_STRICT:-0\}"$',
            'OPENSIM_WORKLOAD_LATENCY_STRICT="${OPENSIM_WORKLOAD_LATENCY_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: OPENSIM_WORKLOAD_LATENCY_STRICT=1")

    if "app_test_shard_timings" in promoted_keys:
        if _replace_ratchet_token(
            guardrails_path,
            r'^APP_TEST_SHARD_TIMINGS_STRICT="\$\{APP_TEST_SHARD_TIMINGS_STRICT:-0\}"$',
            'APP_TEST_SHARD_TIMINGS_STRICT="${APP_TEST_SHARD_TIMINGS_STRICT:-1}"',
        ):
            activated.append("check_repo_guardrails.sh: APP_TEST_SHARD_TIMINGS_STRICT=1")

    return activated


def render_promotion_summary(
    *,
    scope: str,
    artifacts: Sequence[ValidatedArtifact],
    activated_ratchets: Sequence[str],
    dry_run: bool,
) -> str:
    mode_label = "Dry Run (Validation Only)" if dry_run else "Promoted"
    lines = [
        f"## Device Baseline & ART Profile Promotion (`{scope}` — {mode_label})",
        "",
        "| Artifact | Target | Source Workflow | Run ID | Commit SHA | Details |",
        "| --- | --- | --- | --- | --- | --- |",
    ]
    for item in artifacts:
        short_sha = item.commit_sha[:12] if len(item.commit_sha) == 40 else item.commit_sha
        lines.append(
            f"| `{item.artifact_key}` | `{item.target_rel_path}` | "
            f"{item.workflow} | `{item.run_id}` | `{short_sha}` | {item.detail} |"
        )
    if activated_ratchets:
        lines.append("")
        lines.append("### Activated One-Way CI Ratchets")
        for ratchet in activated_ratchets:
            lines.append(f"- `{ratchet}`")
    lines.append("")
    return "\n".join(lines)


def promote_baselines(
    *,
    repo_root: Path,
    scope: str,
    artifacts_dir: Path | None = None,
    explicit_candidates: dict[str, Path] | None = None,
    dry_run: bool = False,
    enable_ratchets: bool = True,
    summary_out: Path | None = None,
) -> tuple[list[ValidatedArtifact], list[str], str]:
    if scope not in SCOPE_TO_ARTIFACTS:
        raise PromotionValidationError(
            f"Unsupported scope {scope!r}; expected one of {', '.join(VALID_SCOPES)}"
        )

    explicit = explicit_candidates or {}
    required_keys = SCOPE_TO_ARTIFACTS[scope]

    # Phase 1: Discover and strictly validate EVERY required candidate before writing anything.
    validated: list[ValidatedArtifact] = []
    for key in required_keys:
        candidate_path = _resolve_candidate_path(
            key, explicit.get(key), artifacts_dir
        )
        if key == "jvm_benchmark":
            validated.append(
                validate_jvm_benchmark_candidate(candidate_path, repo_root=repo_root)
            )
        elif key in ("macrobenchmark", "physical_macrobenchmark"):
            validated.append(
                validate_macrobenchmark_candidate(
                    candidate_path, repo_root=repo_root, artifact_key=key
                )
            )
        elif key in ("pss_soak", "physical_pss_soak"):
            validated.append(
                validate_pss_soak_candidate(
                    candidate_path, repo_root=repo_root, artifact_key=key
                )
            )
        elif key in ("thermal_stability", "physical_thermal_stability"):
            validated.append(
                validate_thermal_stability_candidate(
                    candidate_path, repo_root=repo_root, artifact_key=key
                )
            )
        elif key == "baseline_profile":
            profile_workflow = (
                "Physical Device Lab (Vulkan & OpenGL ES)"
                if scope in ("physical-profile", "physical-and-profile")
                else "Baseline Profile Refresh"
            )
            validated.append(
                validate_art_profile_candidate(
                    candidate_path,
                    artifact_key="baseline_profile",
                    min_rules=MIN_BASELINE_PROFILE_RULES,
                    require_method_rules=True,
                    workflow=profile_workflow,
                )
            )
        elif key == "startup_profile":
            profile_workflow = (
                "Physical Device Lab (Vulkan & OpenGL ES)"
                if scope in ("physical-profile", "physical-and-profile")
                else "Baseline Profile Refresh"
            )
            validated.append(
                validate_art_profile_candidate(
                    candidate_path,
                    artifact_key="startup_profile",
                    min_rules=MIN_STARTUP_PROFILE_RULES,
                    require_method_rules=False,
                    workflow=profile_workflow,
                )
            )
        elif key == "opensim_live_latency":
            validated.append(
                validate_opensim_live_latency_candidate(
                    candidate_path,
                    repo_root=repo_root,
                )
            )
        elif key == "opensim_workload":
            validated.append(
                validate_opensim_workload_candidate(
                    candidate_path,
                    repo_root=repo_root,
                )
            )
        elif key == "opensim_workload_latency":
            validated.append(
                validate_opensim_workload_latency_candidate(
                    candidate_path,
                    repo_root=repo_root,
                )
            )
        elif key == "app_test_shard_timings":
            validated.append(
                validate_app_test_shard_timings_candidate(
                    candidate_path,
                    repo_root=repo_root,
                )
            )
        else:
            raise PromotionValidationError(f"Unknown artifact key: {key!r}")

    # Phase 2: Stage validated files and activate one-way ratchets (skipped in --dry-run).
    activated_ratchets: list[str] = []
    if not dry_run:
        for item in validated:
            target_path = repo_root / item.target_rel_path
            target_path.parent.mkdir(parents=True, exist_ok=True)
            target_path.write_text(item.rendered_text, encoding="utf-8")
        if enable_ratchets:
            activated_ratchets = apply_ci_ratchets(
                repo_root, {item.artifact_key for item in validated}
            )

    summary_md = render_promotion_summary(
        scope=scope,
        artifacts=validated,
        activated_ratchets=activated_ratchets,
        dry_run=dry_run,
    )
    if summary_out is not None:
        summary_out.parent.mkdir(parents=True, exist_ok=True)
        summary_out.write_text(summary_md, encoding="utf-8")

    return validated, activated_ratchets, summary_md


def _default_repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Validate and promote CI-calibrated device baselines and ART profiles.",
    )
    parser.add_argument(
        "--repo-root",
        default=str(_default_repo_root()),
        help="Path to repository root (default: auto-detected).",
    )
    parser.add_argument(
        "--scope",
        choices=VALID_SCOPES,
        default="emulator",
        help="Staged promotion scope (default: emulator).",
    )
    parser.add_argument(
        "--artifacts-dir",
        default=None,
        help="Directory containing downloaded refresh workflow candidate artifacts.",
    )
    parser.add_argument(
        "--jvm-benchmark-candidate",
        default=None,
        help="Explicit path to benchmark_baseline_candidate.json.",
    )
    parser.add_argument(
        "--macrobenchmark-candidate",
        default=None,
        help="Explicit path to macrobenchmark_baseline_candidate.json.",
    )
    parser.add_argument(
        "--pss-soak-candidate",
        default=None,
        help="Explicit path to pss_soak_baseline_candidate.json.",
    )
    parser.add_argument(
        "--thermal-stability-candidate",
        default=None,
        help="Explicit path to thermal_stability_baseline_candidate.json.",
    )
    parser.add_argument(
        "--baseline-profile-candidate",
        default=None,
        help="Explicit path to trace-captured baseline-prof.txt.",
    )
    parser.add_argument(
        "--startup-profile-candidate",
        default=None,
        help="Explicit path to trace-captured startup-prof.txt.",
    )
    parser.add_argument(
        "--physical-macrobenchmark-candidate",
        default=None,
        help="Explicit path to macrobenchmark_baseline_physical_candidate.json.",
    )
    parser.add_argument(
        "--physical-pss-soak-candidate",
        default=None,
        help="Explicit path to pss_soak_baseline_physical_candidate.json.",
    )
    parser.add_argument(
        "--physical-thermal-stability-candidate",
        default=None,
        help="Explicit path to thermal_stability_baseline_physical_candidate.json.",
    )
    parser.add_argument(
        "--opensim-live-latency-candidate",
        default=None,
        help="Explicit path to opensim_live_latency_baseline_candidate.json.",
    )
    parser.add_argument(
        "--opensim-workload-candidate",
        default=None,
        help="Explicit path to opensim_workload_baseline_candidate.json.",
    )
    parser.add_argument(
        "--opensim-workload-latency-candidate",
        default=None,
        help="Explicit path to opensim_workload_latency_baseline_candidate.json.",
    )
    parser.add_argument(
        "--app-test-shard-timings-candidate",
        default=None,
        help="Explicit path to app_test_shard_timings_candidate.json.",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Validate all candidates and emit summary without modifying repository files.",
    )
    parser.add_argument(
        "--no-ratchet",
        action="store_true",
        help="Skip flipping strict CI ratchet defaults after staging candidate files.",
    )
    parser.add_argument(
        "--summary-out",
        default=None,
        help="Optional file path to write the Markdown provenance summary.",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    explicit: dict[str, Path] = {}
    flag_map = (
        ("jvm_benchmark", args.jvm_benchmark_candidate),
        ("macrobenchmark", args.macrobenchmark_candidate),
        ("pss_soak", args.pss_soak_candidate),
        ("thermal_stability", args.thermal_stability_candidate),
        ("baseline_profile", args.baseline_profile_candidate),
        ("startup_profile", args.startup_profile_candidate),
        ("physical_macrobenchmark", args.physical_macrobenchmark_candidate),
        ("physical_pss_soak", args.physical_pss_soak_candidate),
        ("physical_thermal_stability", args.physical_thermal_stability_candidate),
        ("opensim_live_latency", args.opensim_live_latency_candidate),
        ("opensim_workload", args.opensim_workload_candidate),
        ("opensim_workload_latency", args.opensim_workload_latency_candidate),
        ("app_test_shard_timings", args.app_test_shard_timings_candidate),
    )
    for key, raw_path in flag_map:
        if raw_path:
            explicit[key] = Path(raw_path).resolve()

    artifacts_dir = Path(args.artifacts_dir).resolve() if args.artifacts_dir else None
    summary_out = Path(args.summary_out).resolve() if args.summary_out else None

    try:
        validated, activated, summary_md = promote_baselines(
            repo_root=Path(args.repo_root).resolve(),
            scope=args.scope,
            artifacts_dir=artifacts_dir,
            explicit_candidates=explicit,
            dry_run=args.dry_run,
            enable_ratchets=not args.no_ratchet,
            summary_out=summary_out,
        )
    except PromotionValidationError as exc:
        print(f"promote_device_baselines error: {exc}", file=sys.stderr)
        return 1

    print(summary_md)
    print(
        f"[promote_device_baselines] OK: {'validated' if args.dry_run else 'promoted'} "
        f"{len(validated)} artifact(s) for scope '{args.scope}'"
        + (f" ({len(activated)} CI ratchet(s) activated)" if activated else "")
        + "."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
