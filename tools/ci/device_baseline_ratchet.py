#!/usr/bin/env python3
"""Resolve device baseline fail-on-new ratchets without swallowing config errors."""

import json
from pathlib import Path
import sys

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from perfetto_trace_catalog import RENDERER_TRACE_METRIC_TOKENS  # noqa: E402

MACROBENCHMARK_RATCHET_KEYS = {
    "emulatorMacrobenchmarkFailOnNew",
    "physicalMacrobenchmarkFailOnNew",
}
INSTRUMENTATION_RATCHET_KEYS = {
    "physicalPssSoakFailOnNew",
    "physicalThermalStabilityFailOnNew",
}
RATCHET_KEYS = MACROBENCHMARK_RATCHET_KEYS | INSTRUMENTATION_RATCHET_KEYS


def _has_calibrated_instrumentation_provenance(data: dict) -> bool:
    provenance = data.get("provenance", {})
    workload_contract = data.get("workloadContract", {})
    if not isinstance(provenance, dict) or not isinstance(workload_contract, dict):
        raise ValueError("Invalid instrumentation baseline provenance or workloadContract metadata")
    workflow = provenance.get("workflow")
    run_id = provenance.get("runId")
    has_run_provenance = (
        isinstance(workflow, str)
        and bool(workflow.strip())
        and isinstance(run_id, str)
        and run_id.strip().isdigit()
        and int(run_id.strip()) > 0
    )
    has_pending_calibration = (
        "pendingCalibration" in workload_contract
        and workload_contract["pendingCalibration"] is not None
    )
    return has_run_provenance and not has_pending_calibration


def fail_on_new(config: Path, baseline: Path, key: str) -> bool:
    ratchet = json.loads(config.read_text(encoding="utf-8"))
    if (
        not isinstance(ratchet, dict)
        or set(ratchet) != RATCHET_KEYS
        or any(type(value) is not bool for value in ratchet.values())
        or key not in RATCHET_KEYS
    ):
        raise ValueError("Invalid device baseline ratchet config")
    data = json.loads(baseline.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError("Invalid device baseline")
    if key in INSTRUMENTATION_RATCHET_KEYS:
        return ratchet[key] or _has_calibrated_instrumentation_provenance(data)
    benchmarks = data.get("benchmarks", {})
    commit = data.get("commit", {})
    if not isinstance(benchmarks, dict) or not isinstance(commit, dict):
        raise ValueError("Invalid benchmark or commit metadata")
    return (
        ratchet[key]
        or bool(commit.get("benchmarksSha256"))
        or any(
            token in name
            for name in benchmarks
            for token in RENDERER_TRACE_METRIC_TOKENS
        )
    )


if __name__ == "__main__":
    print(int(fail_on_new(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3])))
