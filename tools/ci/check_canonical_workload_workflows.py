#!/usr/bin/env python3
"""Static CI guardrail verifying CI workflows stay aligned with tools/ci/canonical_workloads.json.

Checks:
  1. `.github/workflows/opensim-live.yml` static `workflow_dispatch.inputs.workload_profile.options`
     matches `["all", *canonical_tiers, "none"]`.
  2. `.github/workflows/reusable-opensim-live.yml` exports canonical tier IDs from
     `opensim-live-gate` using `tools/ci/canonical_workload_matrix.py` and drives
     `opensim-workload-benchmarks` `strategy.matrix.profile` via `fromJson(...)`
     with read-only `contents: read` permissions.
  3. `.github/workflows/opensim-workload-baseline-refresh.yml` resolves canonical tier IDs
     using `tools/ci/canonical_workload_matrix.py`, captures each tier in a parallel
     `fromJson(...)` matrix job, fans in to `refresh-opensim-baseline`, and keeps
     read-only `contents: read` permissions.
  4. `.github/workflows/physical-device-lab.yml` static `workflow_dispatch.inputs.workload.options`
     matches `["all", "local", *canonical_tiers]`, exports `allowed_workloads` from
     `build-benchmark-apks` using `tools/ci/canonical_workload_matrix.py`, and validates
     `WORKLOAD_FILTER` dynamically in checkout-free `ftl-macrobenchmark`.
  5. `.github/workflows/pss-soak-baseline-refresh.yml` runs and rehydrates both
     `filamentRegionCrossingPssSoakAndTrimReclamation` and
     `glesRegionCrossingPssSoakAndTrimReclamation`, uploads
     `region-crossing-pss-soak-report-*.json`, and excludes hardware-Vulkan
     `filamentVulkanRegionCrossingPssSoakAndTrimReclamation` on the software emulator.
  6. `.github/workflows/thermal-stability-baseline-refresh.yml` runs and rehydrates both
     `filamentRegionCrossingThermalStabilityAndDiagnosticsExport` and
     `glesRegionCrossingThermalStabilityAndDiagnosticsExport`, and excludes hardware-Vulkan
     `filamentVulkanRegionCrossingThermalStabilityAndDiagnosticsExport` on the software emulator.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
from typing import Any, Sequence

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from canonical_workload_matrix import load_canonical_workload_tier_ids  # noqa: E402

MANIFEST_REL = "tools/ci/canonical_workloads.json"
WORKFLOW_RELS = (
    ".github/workflows/opensim-live.yml",
    ".github/workflows/reusable-opensim-live.yml",
    ".github/workflows/opensim-workload-baseline-refresh.yml",
    ".github/workflows/physical-device-lab.yml",
    ".github/workflows/pss-soak-baseline-refresh.yml",
    ".github/workflows/thermal-stability-baseline-refresh.yml",
)

_MATRIX_HELPER_SUBSTR = "tools/ci/canonical_workload_matrix.py"
_PSS_SOAK_REGION_CROSSING_SLICES = (
    ("filament-region-crossing", "filamentRegionCrossingPssSoakAndTrimReclamation"),
    ("gles-region-crossing", "glesRegionCrossingPssSoakAndTrimReclamation"),
)
_THERMAL_REGION_CROSSING_SLICES = (
    ("filament-region-crossing", "filamentRegionCrossingThermalStabilityAndDiagnosticsExport"),
    ("gles-region-crossing", "glesRegionCrossingThermalStabilityAndDiagnosticsExport"),
)


def _load_workflows_yaml(paths: Sequence[Path]) -> dict[str, dict[str, Any]]:
    """Parse multiple YAML workflow files in a single ruby subprocess."""
    ruby_script = (
        'require "yaml"; require "json"; '
        'out = {}; '
        'ARGV.each do |p| '
        '  out[p] = YAML.safe_load(File.read(p, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true) '
        'end; '
        'puts JSON.generate(out)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, *[str(p) for p in paths]],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"Failed to parse workflow YAML via ruby: {proc.stderr.strip() or proc.stdout.strip()}")
    parsed = json.loads(proc.stdout)
    if not isinstance(parsed, dict):
        raise RuntimeError("Unexpected ruby YAML loader output")
    return parsed


def _get_on_section(doc: dict[str, Any]) -> dict[str, Any]:
    on_section = doc.get("on")
    if on_section is None:
        on_section = doc.get("true")
    if on_section is None:
        on_section = doc.get(True)
    return on_section if isinstance(on_section, dict) else {}


def _job_run_scripts(job: dict[str, Any]) -> str:
    steps = job.get("steps")
    if not isinstance(steps, list):
        return ""
    return "\n".join(str(step.get("run") or "") for step in steps if isinstance(step, dict))


def _check_contents_read_only(rel_path: str, doc: dict[str, Any], errors: list[str]) -> None:
    perms = doc.get("permissions")
    if not isinstance(perms, dict) or perms.get("contents") != "read":
        errors.append(f"{rel_path}: top-level permissions must keep contents: read (got {perms!r})")
    jobs = doc.get("jobs")
    if isinstance(jobs, dict):
        for job_id, job in jobs.items():
            if not isinstance(job, dict):
                continue
            job_perms = job.get("permissions")
            if isinstance(job_perms, dict) and job_perms.get("contents") == "write":
                errors.append(f"{rel_path} (job {job_id}): must not request contents: write")


def _check_opensim_live(doc: dict[str, Any], canonical_tiers: Sequence[str], errors: list[str]) -> None:
    rel = ".github/workflows/opensim-live.yml"
    on_section = _get_on_section(doc)
    options = (
        on_section.get("workflow_dispatch", {})
        .get("inputs", {})
        .get("workload_profile", {})
        .get("options")
    )
    expected = ["all", *canonical_tiers, "none"]
    if options != expected:
        errors.append(
            f"{rel}: workflow_dispatch.inputs.workload_profile.options={options!r} "
            f"does not match {MANIFEST_REL} (expected {expected!r})"
        )


def _check_reusable_opensim_live(doc: dict[str, Any], errors: list[str]) -> None:
    rel = ".github/workflows/reusable-opensim-live.yml"
    _check_contents_read_only(rel, doc, errors)
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}

    gate_job = jobs.get("opensim-live-gate")
    if not isinstance(gate_job, dict):
        errors.append(f"{rel}: missing required job 'opensim-live-gate'")
        return
    gate_outputs = gate_job.get("outputs") if isinstance(gate_job.get("outputs"), dict) else {}
    if "workload_profiles" not in gate_outputs:
        errors.append(f"{rel}: jobs.opensim-live-gate.outputs must export 'workload_profiles'")
    gate_runs = _job_run_scripts(gate_job)
    if _MATRIX_HELPER_SUBSTR not in gate_runs:
        errors.append(
            f"{rel}: jobs.opensim-live-gate must invoke {_MATRIX_HELPER_SUBSTR} to emit workload_profiles"
        )

    bench_job = jobs.get("opensim-workload-benchmarks")
    if not isinstance(bench_job, dict):
        errors.append(f"{rel}: missing required job 'opensim-workload-benchmarks'")
        return
    profile_matrix = (
        bench_job.get("strategy", {}).get("matrix", {}).get("profile")
        if isinstance(bench_job.get("strategy"), dict)
        else None
    )
    if not isinstance(profile_matrix, str) or "fromJson(" not in profile_matrix or "opensim-live-gate.outputs.workload_profiles" not in profile_matrix:
        errors.append(
            f"{rel}: jobs.opensim-workload-benchmarks.strategy.matrix.profile must derive dynamically "
            f"via fromJson(needs.opensim-live-gate.outputs.workload_profiles) (got {profile_matrix!r})"
        )


def _check_opensim_workload_baseline_refresh(doc: dict[str, Any], errors: list[str]) -> None:
    rel = ".github/workflows/opensim-workload-baseline-refresh.yml"
    _check_contents_read_only(rel, doc, errors)
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}

    if "refresh-opensim-baseline" not in jobs:
        errors.append(f"{rel}: missing required fan-in aggregation job 'refresh-opensim-baseline'")

    resolver_job_ids = [
        job_id
        for job_id, job in jobs.items()
        if isinstance(job, dict)
        and _MATRIX_HELPER_SUBSTR in _job_run_scripts(job)
        and isinstance(job.get("outputs"), dict)
        and "workload_profiles" in job["outputs"]
    ]
    if not resolver_job_ids:
        errors.append(
            f"{rel}: must define a job invoking {_MATRIX_HELPER_SUBSTR} and exporting 'workload_profiles'"
        )

    matrix_jobs: list[tuple[str, dict[str, Any]]] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        strategy = job.get("strategy")
        if not isinstance(strategy, dict):
            continue
        matrix = strategy.get("matrix")
        if isinstance(matrix, dict) and "profile" in matrix:
            matrix_jobs.append((job_id, job))

    if not matrix_jobs:
        errors.append(
            f"{rel}: must capture canonical tiers in a parallel matrix job using fromJson(...)"
        )
    else:
        for job_id, job in matrix_jobs:
            profile_expr = job["strategy"]["matrix"]["profile"]
            if not isinstance(profile_expr, str) or "fromJson(" not in profile_expr or ".outputs.workload_profiles" not in profile_expr:
                errors.append(
                    f"{rel} (job {job_id}): strategy.matrix.profile must use fromJson(needs.<resolver>.outputs.workload_profiles) "
                    f"(got {profile_expr!r})"
                )

    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        runs = _job_run_scripts(job)
        if re.search(r"\bfor\s+profile\s+in\s+sparse-baseline\b", runs):
            errors.append(
                f"{rel} (job {job_id}): hardcoded sequential 'for profile in sparse-baseline ...' loop is forbidden"
            )
        if re.search(r"--allow-missing-metrics\b", runs):
            errors.append(
                f"{rel} (job {job_id}): must not pass --allow-missing-metrics; "
                f"incomplete OpenSim workload baseline candidates must fail closed"
            )

    refresh_job = jobs.get("refresh-opensim-baseline")
    if isinstance(refresh_job, dict):
        refresh_runs = _job_run_scripts(refresh_job)
        has_candidate_check = (
            "tools/ci/promote_device_baselines.py" in refresh_runs
            and bool(re.search(r"--scope\s+['\"]?opensim-workload['\"]?\b", refresh_runs))
            and "--opensim-workload-candidate" in refresh_runs
            and "--dry-run" in refresh_runs
        )
        if not has_candidate_check:
            errors.append(
                f"{rel} (job refresh-opensim-baseline): must validate the generated candidate fail-closed via "
                f"'tools/ci/promote_device_baselines.py --scope opensim-workload --opensim-workload-candidate ... --dry-run'"
            )


def _check_physical_device_lab(doc: dict[str, Any], canonical_tiers: Sequence[str], errors: list[str]) -> None:
    rel = ".github/workflows/physical-device-lab.yml"
    on_section = _get_on_section(doc)
    options = (
        on_section.get("workflow_dispatch", {})
        .get("inputs", {})
        .get("workload", {})
        .get("options")
    )
    expected = ["all", "local", *canonical_tiers]
    if options != expected:
        errors.append(
            f"{rel}: workflow_dispatch.inputs.workload.options={options!r} "
            f"does not match {MANIFEST_REL} (expected {expected!r})"
        )

    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    build_job = jobs.get("build-benchmark-apks")
    if not isinstance(build_job, dict):
        errors.append(f"{rel}: missing required job 'build-benchmark-apks'")
    else:
        build_outputs = build_job.get("outputs") if isinstance(build_job.get("outputs"), dict) else {}
        if "allowed_workloads" not in build_outputs:
            errors.append(
                f"{rel}: jobs.build-benchmark-apks.outputs must export 'allowed_workloads'"
            )
        build_runs = _job_run_scripts(build_job)
        if _MATRIX_HELPER_SUBSTR not in build_runs:
            errors.append(
                f"{rel}: jobs.build-benchmark-apks must invoke {_MATRIX_HELPER_SUBSTR} with --extra all --extra local"
            )

    ftl_job = jobs.get("ftl-macrobenchmark")
    if not isinstance(ftl_job, dict):
        errors.append(f"{rel}: missing required job 'ftl-macrobenchmark'")
    else:
        steps = ftl_job.get("steps") if isinstance(ftl_job.get("steps"), list) else []
        for step in steps:
            if isinstance(step, dict) and str(step.get("uses") or "").startswith("actions/checkout@"):
                errors.append(
                    f"{rel}: jobs.ftl-macrobenchmark must remain checkout-free (do not add actions/checkout)"
                )
        ftl_runs = _job_run_scripts(ftl_job)
        if re.search(r"all\|local\|sparse-baseline", ftl_runs):
            errors.append(
                f"{rel}: jobs.ftl-macrobenchmark must not hardcode WORKLOAD_FILTER case list; validate against ALLOWED_WORKLOADS_JSON"
            )
        has_allowed_env = any(
            isinstance(step, dict)
            and isinstance(step.get("env"), dict)
            and "needs.build-benchmark-apks.outputs.allowed_workloads" in str(step["env"].get("ALLOWED_WORKLOADS_JSON") or "")
            for step in steps
        )
        if not has_allowed_env:
            errors.append(
                f"{rel}: jobs.ftl-macrobenchmark must pass ALLOWED_WORKLOADS_JSON from needs.build-benchmark-apks.outputs.allowed_workloads"
            )


def _check_emulator_region_crossing_workflow(
    *,
    rel: str,
    doc: dict[str, Any],
    job_id: str,
    required_slices: Sequence[tuple[str, str]],
    forbidden_vulkan_method: str,
    required_upload_glob: str | None,
    canonical_tiers: Sequence[str],
    errors: list[str],
) -> None:
    if "region-crossing" not in canonical_tiers:
        return
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    job = jobs.get(job_id)
    if not isinstance(job, dict):
        errors.append(f"{rel}: missing required job {job_id!r}")
        return
    runs = _job_run_scripts(job)
    uses_shared_runner = "tools/ci/run_gmd_slices.py" in runs
    for slice_name, method_name in required_slices:
        if method_name not in runs:
            errors.append(
                f"{rel} (job {job_id}): missing region-crossing slice for {method_name!r}"
            )
        if uses_shared_runner:
            if not re.search(
                rf"--slice\s+['\"]?{re.escape(slice_name)}=[^\s'\"]*{re.escape(method_name)}",
                runs,
            ):
                errors.append(
                    f"{rel} (job {job_id}): shared runner invocation must pass --slice {slice_name}=...{method_name}"
                )
        elif not re.search(rf"for\s+slice\s+in\b[^\n]*\b{re.escape(slice_name)}\b", runs):
            errors.append(
                f"{rel} (job {job_id}): rehydration loop 'for slice in ...' must include {slice_name!r}"
            )
    if forbidden_vulkan_method in runs:
        errors.append(
            f"{rel} (job {job_id}): must not run hardware-Vulkan test {forbidden_vulkan_method!r} on software emulator"
        )
    if required_upload_glob is not None:
        steps = job.get("steps") if isinstance(job.get("steps"), list) else []
        upload_paths = "\n".join(
            str((step.get("with") or {}).get("path") or "")
            for step in steps
            if isinstance(step, dict) and str(step.get("uses") or "").startswith("actions/upload-artifact@")
        )
        if required_upload_glob not in upload_paths:
            errors.append(
                f"{rel} (job {job_id}): artifact upload paths must include {required_upload_glob!r}"
            )


def check_repo(repo_root: Path) -> list[str]:
    """Validate all canonical workload CI workflow contracts under repo_root."""
    errors: list[str] = []
    manifest_path = repo_root / MANIFEST_REL
    try:
        canonical_tiers = load_canonical_workload_tier_ids(manifest_path)
    except (OSError, ValueError) as exc:
        return [f"Failed to load {MANIFEST_REL}: {exc}"]

    workflow_paths: list[Path] = []
    for rel in WORKFLOW_RELS:
        wf_path = repo_root / rel
        if not wf_path.is_file():
            errors.append(f"Missing expected workflow file: {rel}")
        else:
            workflow_paths.append(wf_path)
    if errors:
        return errors

    try:
        loaded = _load_workflows_yaml(workflow_paths)
    except (OSError, RuntimeError, ValueError) as exc:
        return [str(exc)]

    docs = {
        rel: loaded[str(repo_root / rel)]
        for rel in WORKFLOW_RELS
    }

    _check_opensim_live(docs[".github/workflows/opensim-live.yml"], canonical_tiers, errors)
    _check_reusable_opensim_live(docs[".github/workflows/reusable-opensim-live.yml"], errors)
    _check_opensim_workload_baseline_refresh(
        docs[".github/workflows/opensim-workload-baseline-refresh.yml"], errors
    )
    _check_physical_device_lab(docs[".github/workflows/physical-device-lab.yml"], canonical_tiers, errors)
    _check_emulator_region_crossing_workflow(
        rel=".github/workflows/pss-soak-baseline-refresh.yml",
        doc=docs[".github/workflows/pss-soak-baseline-refresh.yml"],
        job_id="refresh-pss-soak-baseline",
        required_slices=_PSS_SOAK_REGION_CROSSING_SLICES,
        forbidden_vulkan_method="filamentVulkanRegionCrossingPssSoakAndTrimReclamation",
        required_upload_glob="region-crossing-pss-soak-report-*.json",
        canonical_tiers=canonical_tiers,
        errors=errors,
    )
    _check_emulator_region_crossing_workflow(
        rel=".github/workflows/thermal-stability-baseline-refresh.yml",
        doc=docs[".github/workflows/thermal-stability-baseline-refresh.yml"],
        job_id="refresh-thermal-stability-baseline",
        required_slices=_THERMAL_REGION_CROSSING_SLICES,
        forbidden_vulkan_method="filamentVulkanRegionCrossingThermalStabilityAndDiagnosticsExport",
        required_upload_glob=None,
        canonical_tiers=canonical_tiers,
        errors=errors,
    )

    return errors


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Verify CI workflows stay aligned with tools/ci/canonical_workloads.json.",
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Path to the repository root.",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    errors = check_repo(Path(args.repo_root).resolve())
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
