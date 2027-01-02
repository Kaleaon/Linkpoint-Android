#!/usr/bin/env python3
"""Behavioral tests for tools/ci/promote_device_baselines.py."""

from __future__ import annotations

import copy
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import textwrap
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import baseline_common
import inspect_promotion_candidate
import promote_device_baselines
import report_benchmarks
import report_junit
import report_pss_soak
import verify_thermal_stability_report

REPO_ROOT = Path(__file__).resolve().parents[2]
VALID_COMMIT_SHA = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678"


def _build_valid_jvm_benchmark_candidate(
    *,
    workflow: str = "Benchmark Baseline Refresh",
    run_id: str = "567890123",
    extra_benchmarks: dict[str, dict] | None = None,
) -> dict:
    benchmarks: dict[str, dict] = {
        "SampleJvmBenchmarkTest::sample_op": {
            "suite": "SampleJvmBenchmarkTest",
            "metric": "sample_op",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 30,
            "median": 1.25,
            "p05": 1.05,
            "p95": 1.85,
        },
    }
    if extra_benchmarks:
        benchmarks.update(extra_benchmarks)
    digest = report_benchmarks.compute_benchmarks_digest(benchmarks)
    return {
        "schemaVersion": 1,
        "defaults": {
            "softThresholdPct": 35.0,
            "hardThresholdPct": 50.0,
            "p95SoftThresholdPct": 50.0,
            "p95HardThresholdPct": 75.0,
            "minDeltaAbs": 0.05,
            "minDeltaRelCap": 0.15,
            "minSamples": 30,
            "maxP95ToMedianRatio": 4.0,
        },
        "commit": {
            "sha": VALID_COMMIT_SHA,
            "ref": "main",
            "timestampUtc": "2026-12-24T07:30:00Z",
            "workflow": workflow,
            "runId": run_id,
            "benchmarksSha256": digest,
        },
        "benchmarks": benchmarks,
    }


def _build_valid_macrobenchmark_candidate(
    *,
    physical: bool = False,
    workflow: str = "Macrobenchmark Baseline Refresh",
    run_id: str = "123456789",
    include_all_renderer_metrics: bool = True,
    include_scene_rez_metrics: bool = True,
    omitted_scene_rez_metric: str | None = None,
) -> dict:
    if physical:
        defaults = {
            "softThresholdPct": 15.0,
            "hardThresholdPct": 35.0,
            "p95SoftThresholdPct": 25.0,
            "p95HardThresholdPct": 60.0,
            "minDeltaAbs": 1.0,
            "minDeltaRelCap": 0.15,
            "minSamples": 5,
            "maxP95ToMedianRatio": 3.0,
        }
        environment = "physical-arm64-vulkan-gles"
    else:
        defaults = {
            "softThresholdPct": 30.0,
            "hardThresholdPct": 75.0,
            "p95SoftThresholdPct": 50.0,
            "p95HardThresholdPct": 120.0,
            "minDeltaAbs": 10.0,
            "minDeltaRelCap": 0.15,
            "minSamples": 5,
            "maxP95ToMedianRatio": 4.0,
        }
        environment = "pixel6Api34Atd-swiftshader_indirect"

    benchmarks: dict[str, dict] = {
        "StartupBenchmark::startupCold.timeToInitialDisplayMs": {
            "suite": "StartupBenchmark",
            "metric": "startupCold.timeToInitialDisplayMs",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 812.4,
            "p95": 980.2,
            "tier": "pr",
        },
        "ViewportFrameTimingBenchmark::viewportDensePbrFilament.frameDurationCpuMs.P50": {
            "suite": "ViewportFrameTimingBenchmark",
            "metric": "viewportDensePbrFilament.frameDurationCpuMs.P50",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 14.2,
            "p95": 19.6,
            "tier": "pr",
        },
    }

    trace_metrics = (
        report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS
        if include_all_renderer_metrics
        else ("rendererFrameDurationMs",)
    )
    for trace_metric in trace_metrics:
        for pct, base_val in (("P50", 11.4), ("P95", 16.8), ("P99", 21.3)):
            metric_name = f"viewportDensePbrFilament.{trace_metric}.{pct}"
            key = f"ViewportFrameTimingBenchmark::{metric_name}"
            benchmarks[key] = {
                "suite": "ViewportFrameTimingBenchmark",
                "metric": metric_name,
                "unit": "ms",
                "direction": "lower_is_better",
                "sampleCount": 5,
                "median": base_val,
                "p95": round(base_val * 1.3, 2),
                "tier": "pr",
            }

    if include_scene_rez_metrics:
        for case_name, tier_name, metrics in (
            (
                "sceneRezFilamentDensePbrLogin",
                "pr",
                (
                    ("timeToFirst3DFrameMs", 240.0, 310.0),
                    ("sceneRez90Ms", 950.0, 1180.0),
                    ("sceneRez100Ms", 1320.0, 1620.0),
                ),
            ),
            (
                "sceneRezFilamentDensePbrWarmLogin",
                "full",
                (
                    ("timeToFirst3DFrameMs", 140.0, 190.0),
                    ("sceneRez90Ms", 320.0, 410.0),
                    ("sceneRez100Ms", 420.0, 530.0),
                ),
            ),
            (
                "sceneRezFilamentWarmReturnTeleport",
                "full",
                (
                    ("timeToFirst3DFrameMs", 110.0, 150.0),
                    ("sceneRez90Ms", 220.0, 290.0),
                    ("sceneRez100Ms", 290.0, 370.0),
                ),
            ),
        ):
            for rez_metric, med, p95 in metrics:
                if omitted_scene_rez_metric == rez_metric and case_name == "sceneRezFilamentDensePbrLogin":
                    continue
                metric_name = f"{case_name}.{rez_metric}"
                key = f"SceneRezBenchmark::{metric_name}"
                benchmarks[key] = {
                    "suite": "SceneRezBenchmark",
                    "metric": metric_name,
                    "unit": "ms",
                    "direction": "lower_is_better",
                    "sampleCount": 5,
                    "median": med,
                    "p95": p95,
                    "tier": tier_name,
                }

    digest = report_benchmarks.compute_benchmarks_digest(benchmarks)
    return {
        "schemaVersion": 1,
        "environment": environment,
        "workloadContract": report_benchmarks.build_canonical_workload_contract(
            REPO_ROOT / "tools" / "ci" / "canonical_workloads.json"
        ),
        "defaults": defaults,
        "commit": {
            "sha": VALID_COMMIT_SHA,
            "ref": "main",
            "timestampUtc": "2026-12-23T18:00:00Z",
            "workflow": workflow,
            "runId": run_id,
            "benchmarksSha256": digest,
        },
        "benchmarks": benchmarks,
    }


def _build_valid_pss_soak_candidate(
    *,
    physical: bool = False,
    workflow: str | None = None,
    run_id: str = "234567890",
) -> dict:
    resolved_workflow = workflow or (
        "Physical Device Lab (Vulkan & OpenGL ES)"
        if physical
        else "PSS Soak Baseline Refresh"
    )
    return {
        "schemaVersion": 1,
        "provenance": {
            "commitSha": VALID_COMMIT_SHA,
            "timestampUtc": "2026-12-23T18:05:00Z",
            "deviceProfile": "panther-api34" if physical else "pixel6Api34Atd",
            "gpuMode": "hardware_vulkan_gles" if physical else "swiftshader_indirect",
            "workflow": resolved_workflow,
            "runId": run_id,
        },
        "workloadContract": baseline_common.build_baseline_workload_contract(
            report_pss_soak.REQUIRED_BASELINE_WORKLOAD_TIERS
        ),
        "defaults": {
            "softThresholdPct": 15.0 if physical else 20.0,
            "hardThresholdPct": 35.0 if physical else 50.0,
            "minDeltaAbs": {
                "peakTotalPssKb": 16384.0,
                "peakNativeAndGraphicsPssKb": 16384.0,
                "slopeKbPerCycle": 256.0,
                "medianGrowthKb": 2048.0,
                "uiHiddenTrimCacheResidencyDeltaBytes": 32768.0,
                "backgroundTrimCacheResidencyDeltaBytes": 32768.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 32768.0,
            },
        },
        "backends": {
            "filament": {
                "peakTotalPssKb": 412345.0,
                "peakNativeAndGraphicsPssKb": 198432.0,
                "slopeKbPerCycle": 312.5,
                "medianGrowthKb": 2410.0,
                "uiHiddenTrimCacheResidencyDeltaBytes": 45120.0,
                "backgroundTrimCacheResidencyDeltaBytes": 148224.0,
                "lowMemoryTrimCacheResidencyDeltaBytes": 162816.0,
            },
        },
    }


def _build_valid_thermal_candidate(
    *,
    physical: bool = False,
    workflow: str | None = None,
    run_id: str = "345678901",
) -> dict:
    resolved_workflow = workflow or (
        "Physical Device Lab (Vulkan & OpenGL ES)"
        if physical
        else "Thermal Stability Baseline Refresh"
    )
    phase = {
        "finalEmaFrameTimeMs": 64.2,
        "maxEmaFrameTimeMs": 98.7,
        "pacingRatio": 1.42,
        "maxPacingRatio": 2.25,
        "jankPercent": 14.5,
        "p95Ms": 89.3,
    }
    return {
        "schemaVersion": 1,
        "provenance": {
            "commitSha": VALID_COMMIT_SHA,
            "timestampUtc": "2026-12-23T18:10:00Z",
            "deviceProfile": "panther-api34" if physical else "pixel6Api34Atd",
            "gpuMode": "hardware_vulkan_gles" if physical else "swiftshader_indirect",
            "workflow": resolved_workflow,
            "runId": run_id,
        },
        "workloadContract": baseline_common.build_baseline_workload_contract(
            verify_thermal_stability_report.REQUIRED_BASELINE_WORKLOAD_TIERS
        ),
        "defaults": {
            "softThresholdPct": 15.0 if physical else 20.0,
            "hardThresholdPct": 35.0 if physical else 30.0,
            "minDeltaAbs": {
                "finalEmaFrameTimeMs": 5.0,
                "maxEmaFrameTimeMs": 8.0,
                "pacingRatio": 0.2,
                "jankPercent": 5.0,
                "p95Ms": 10.0,
            },
        },
        "backends": {
            "filament": {
                "phases": {
                    "nominal": dict(phase),
                    "elevated": dict(phase),
                    "throttling": dict(phase),
                    "recovery": dict(phase),
                },
            },
        },
    }


def _build_valid_baseline_profile_text() -> str:
    return "\n".join(
        [
            "# Trace-captured ART baseline profile",
            "HSPLapp/linkpoint/viewer/LinkpointApp;->onCreate()V",
            "HSPLapp/linkpoint/viewer/MainActivity;->onCreate(Landroid/os/Bundle;)V",
            "HSPLapp/linkpoint/viewer/ViewerHost;->connect()V",
            "HSPLapp/linkpoint/viewer/ui/RootKt;->LinkpointRoot()V",
            "HSPLapp/linkpoint/viewer/ui/LoginScreenKt;->LoginScreen()V",
            "HSPLapp/linkpoint/viewer/ui/WorldScreenKt;->WorldScreen()V",
            "HSPLapp/linkpoint/viewer/world/WorldRenderer;->renderFrame(J)V",
            "HSPLapp/linkpoint/viewer/world/WorldSurfaceView;->onAttachedToWindow()V",
            "HSPLapp/linkpoint/viewer/world/gles/GlesWorldRenderer;->drawFrame()V",
            "HSPLapp/linkpoint/core/ViewerSession;->tick()V",
            "Lapp/linkpoint/viewer/LinkpointApp;",
            "Lapp/linkpoint/viewer/MainActivity;",
        ]
    ) + "\n"


def _build_valid_startup_profile_text() -> str:
    return "\n".join(
        [
            "# Trace-captured ART startup profile",
            "HSPLapp/linkpoint/viewer/LinkpointApp;->onCreate()V",
            "HSPLapp/linkpoint/viewer/MainActivity;->onCreate(Landroid/os/Bundle;)V",
            "Lapp/linkpoint/viewer/LinkpointApp;",
        ]
    ) + "\n"


def _build_valid_opensim_live_latency_candidate(
    *,
    workflow: str = "OpenSim Live Latency Baseline Refresh",
    run_id: str = "51525520576",
    instrumentation_sha256: str | None = None,
) -> dict:
    resolved_digest = (
        instrumentation_sha256
        if instrumentation_sha256 is not None
        else report_junit.compute_live_instrumentation_digest(REPO_ROOT)
    )
    return {
        "schemaVersion": 1,
        "generatedAtUtc": "2026-12-24T06:15:00Z",
        "commit": {
            "sha": VALID_COMMIT_SHA,
            "branch": "main",
            "workflow": workflow,
            "runId": run_id,
            "instrumentationSha256": resolved_digest,
        },
        "environment": {
            "os": "Linux",
            "opensimVersion": "0.9.3.0",
        },
        "defaults": {
            "softThresholdPct": 50.0,
            "hardThresholdPct": 150.0,
            "minDeltaMs": 250.0,
            "minDeltaRelCap": 0.15,
            "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            "p50SoftThresholdPct": 50.0,
            "p50HardThresholdPct": 150.0,
            "p95SoftThresholdPct": 50.0,
            "p95HardThresholdPct": 150.0,
            "pingRttSoftThresholdPct": 50.0,
            "pingRttHardThresholdPct": 150.0,
            "pingRttMinDeltaMs": 25.0,
            "packetLossWarnDelta": 0.005,
            "packetLossFailDelta": 0.01,
            "assetCompletionWarnDelta": 0.02,
            "assetCompletionFailDelta": 0.10,
        },
        "metrics": {
            "OpenSimLiveTest.logsInAndStreamsTheRegion::login": {
                "elapsedMs": 78.4,
            },
            "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {
                "elapsedMs": 1.25,
            },
            "OpenSimLiveTest.logsInAndStreamsTheRegion::capabilities": {
                "elapsedMs": 0.45,
            },
        },
        "telemetry": {
            "OpenSimLiveTest.logsInAndStreamsTheRegion": {
                "lastPingRttMs": 12.3,
                "packetLossRatio": 0.0,
                "assetCompletionRatio": 1.0,
            },
        },
    }


def _build_valid_opensim_workload_latency_candidate(
    *,
    workflow: str = "OpenSim Workload Baseline Refresh",
    run_id: str = "51530001234",
    instrumentation_sha256: str | None = None,
    profiles: tuple[str, ...] | None = None,
) -> dict:
    resolved_digest = (
        instrumentation_sha256
        if instrumentation_sha256 is not None
        else report_junit.compute_live_instrumentation_digest(REPO_ROOT)
    )
    selected_profiles = (
        profiles
        if profiles is not None
        else tuple(tier["id"] for tier in report_benchmarks.load_canonical_workloads()["tiers"])
    )
    metrics: dict[str, dict] = {}
    telemetry: dict[str, dict] = {}
    for idx, profile in enumerate(selected_profiles):
        prefix = f"OpenSimWorkloadBenchmarkTest.{profile}"
        metrics[f"{prefix}::login"] = {"elapsedMs": round(75.0 + idx * 5.0, 2)}
        metrics[f"{prefix}::capabilities"] = {"elapsedMs": round(1.5 + idx * 0.2, 2)}
        telemetry[prefix] = {
            "lastPingRttMs": round(12.0 + idx * 0.5, 2),
            "packetLossRatio": 0.0,
            "assetCompletionRatio": 1.0,
        }
    return {
        "schemaVersion": 1,
        "generatedAtUtc": "2026-12-24T06:20:00Z",
        "commit": {
            "sha": VALID_COMMIT_SHA,
            "branch": "main",
            "workflow": workflow,
            "runId": run_id,
            "instrumentationSha256": resolved_digest,
        },
        "environment": {
            "os": "Linux",
            "opensimVersion": "0.9.3.0",
        },
        "defaults": {
            "softThresholdPct": 50.0,
            "hardThresholdPct": 150.0,
            "minDeltaMs": 250.0,
            "minDeltaRelCap": 0.15,
            "minAbsNoiseFloorMs": report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
            "p50SoftThresholdPct": 50.0,
            "p50HardThresholdPct": 150.0,
            "p95SoftThresholdPct": 50.0,
            "p95HardThresholdPct": 150.0,
            "pingRttSoftThresholdPct": 50.0,
            "pingRttHardThresholdPct": 150.0,
            "pingRttMinDeltaMs": 25.0,
            "packetLossWarnDelta": 0.005,
            "packetLossFailDelta": 0.01,
            "assetCompletionWarnDelta": 0.02,
            "assetCompletionFailDelta": 0.10,
        },
        "metrics": metrics,
        "telemetry": telemetry,
    }


def _build_valid_opensim_workload_candidate(
    *,
    workflow: str = "OpenSim Workload Baseline Refresh",
    run_id: str = "51530001234",
) -> dict:
    benchmarks: dict[str, dict] = {
        "sparse-baseline::loginDurationMs": {
            "suite": "sparse-baseline",
            "metric": "loginDurationMs",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 1820.5,
            "p95": 2040.0,
        },
        "dense-pbr::materialDecodeTotalMs": {
            "suite": "dense-pbr",
            "metric": "materialDecodeTotalMs",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 142.3,
            "p95": 175.8,
        },
        "crowded-avatars::bomBakeDurationMs": {
            "suite": "crowded-avatars",
            "metric": "bomBakeDurationMs",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 42.1,
            "p95": 68.4,
        },
        "teleport-churn::teleportAvgDurationMs": {
            "suite": "teleport-churn",
            "metric": "teleportAvgDurationMs",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 410.0,
            "p95": 520.0,
        },
        "heavy-combined::frameTimeP95Ms": {
            "suite": "heavy-combined",
            "metric": "frameTimeP95Ms",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 28.4,
            "p95": 41.2,
        },
        "region-crossing::borderCrossingAvgDurationMs": {
            "suite": "region-crossing",
            "metric": "borderCrossingAvgDurationMs",
            "unit": "ms",
            "direction": "lower_is_better",
            "sampleCount": 5,
            "median": 215.0,
            "p95": 295.0,
        },
    }
    digest = report_benchmarks.compute_benchmarks_digest(benchmarks)
    return {
        "schemaVersion": 1,
        "workloadContract": report_benchmarks.build_canonical_workload_contract(
            REPO_ROOT / "tools" / "ci" / "canonical_workloads.json"
        ),
        "defaults": {
            "softThresholdPct": 35.0,
            "hardThresholdPct": 75.0,
            "p95SoftThresholdPct": 50.0,
            "p95HardThresholdPct": 100.0,
            "minDeltaAbs": 50.0,
            "minDeltaRelCap": 0.25,
            "minDeltaAbsByUnit": {
                "ms": 50.0,
                "MiB": 2.0,
            },
            "minSamples": 5,
            "maxP95ToMedianRatio": 4.0,
        },
        "commit": {
            "sha": VALID_COMMIT_SHA,
            "ref": "main",
            "timestampUtc": "2026-12-24T07:30:00Z",
            "workflow": workflow,
            "runId": run_id,
            "benchmarksSha256": digest,
        },
        "benchmarks": benchmarks,
    }


class PromoteDeviceBaselinesTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmpdir = tempfile.TemporaryDirectory()
        self.root = Path(self._tmpdir.name) / "repo"
        self.artifacts_dir = Path(self._tmpdir.name) / "artifacts"
        self.artifacts_dir.mkdir(parents=True)

        # Mirror the real refresh workflows, guardrails, and current baselines into temp repo.
        rel_files = (
            ".github/workflows/benchmark-baseline-refresh.yml",
            ".github/workflows/macrobenchmark-baseline-refresh.yml",
            ".github/workflows/pss-soak-baseline-refresh.yml",
            ".github/workflows/thermal-stability-baseline-refresh.yml",
            ".github/workflows/physical-device-lab.yml",
            ".github/workflows/opensim-live-latency-baseline-refresh.yml",
            ".github/workflows/opensim-workload-baseline-refresh.yml",
            ".github/workflows/reusable-verify.yml",
            "tools/ci/check_repo_guardrails.sh",
            "tools/ci/canonical_workloads.json",
            "tools/ci/device_baseline_ratchet.json",
            "tools/ci/benchmark_baseline.json",
            "tools/ci/macrobenchmark_baseline.json",
            "tools/ci/macrobenchmark_baseline_physical.json",
            "tools/ci/pss_soak_baseline.json",
            "tools/ci/thermal_stability_baseline.json",
            "tools/ci/opensim_live_latency_baseline.json",
            "tools/ci/opensim_workload_baseline.json",
            "tools/ci/opensim_workload_latency_baseline.json",
            "app/src/main/baseline-prof.txt",
            "core/src/testFixtures/kotlin/app/linkpoint/core/LiveLatencyMetrics.kt",
        )
        for rel in rel_files:
            src = REPO_ROOT / rel
            dst = self.root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)
        shutil.copytree(REPO_ROOT / "core/src/liveTest", self.root / "core/src/liveTest")
        # Scope tests exercise first activation, independent of checked-in ratchet state.
        (self.root / "tools/ci/device_baseline_ratchet.json").write_text(json.dumps({
            "emulatorMacrobenchmarkFailOnNew": False,
            "physicalMacrobenchmarkFailOnNew": False,
            "physicalPssSoakFailOnNew": False,
            "physicalThermalStabilityFailOnNew": False,
        }), encoding="utf-8")
        guardrails_copy = self.root / "tools/ci/check_repo_guardrails.sh"
        guardrails_text = guardrails_copy.read_text(encoding="utf-8")
        guardrails_text = re.sub(
            r'^([A-Z0-9_]*STRICT[A-Z0-9_]*)="\$\{\1:-1\}"$',
            r'\1="${\1:-0}"',
            guardrails_text,
            flags=re.MULTILINE,
        )
        guardrails_text = re.sub(
            r'(if kind == "jvm":\n\s+commit = data\.get\("commit"\) if isinstance\(data\.get\("commit"\), dict\) else \{\}\n\s+return any\(bool\(str\(commit\.get\(k\) or ""\)\.strip\(\)\) for k in )\("workflow", "runId", "benchmarksSha256"\)(\))',
            r'\1("workflow", "runId")\2',
            guardrails_text,
            flags=re.MULTILINE,
        )
        guardrails_text = re.sub(
            r'^jvm_args\.append\("--require-run-provenance"\)$',
            (
                'if os.environ.get("JVM_BENCHMARK_STRICT") == "1" or baseline_has_calibrated_metadata(\n'
                '    "tools/ci/benchmark_baseline.json", "jvm"\n'
                '):\n'
                '    jvm_args.append("--require-run-provenance")'
            ),
            guardrails_text,
            flags=re.MULTILINE,
        )
        guardrails_copy.write_text(guardrails_text, encoding="utf-8")

    def tearDown(self) -> None:
        self._tmpdir.cleanup()

    def _write_candidate(self, subdir: str, filename: str, content: str | dict) -> Path:
        target = self.artifacts_dir / subdir / filename
        target.parent.mkdir(parents=True, exist_ok=True)
        if isinstance(content, dict):
            target.write_text(json.dumps(content, indent=2) + "\n", encoding="utf-8")
        else:
            target.write_text(content, encoding="utf-8")
        return target

    def _populate_all_valid_candidates(self) -> None:
        self._write_candidate(
            "jvm",
            "benchmark_baseline_candidate.json",
            _build_valid_jvm_benchmark_candidate(),
        )
        self._write_candidate(
            "macrobenchmark",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(physical=False),
        )
        self._write_candidate(
            "pss-soak",
            "pss_soak_baseline_candidate.json",
            _build_valid_pss_soak_candidate(),
        )
        self._write_candidate(
            "thermal",
            "thermal_stability_baseline_candidate.json",
            _build_valid_thermal_candidate(),
        )
        self._write_candidate(
            "profile",
            "baseline-prof.txt",
            _build_valid_baseline_profile_text(),
        )
        self._write_candidate(
            "profile",
            "startup-prof.txt",
            _build_valid_startup_profile_text(),
        )
        self._write_candidate(
            "physical-macrobenchmark",
            "macrobenchmark_baseline_physical_candidate.json",
            _build_valid_macrobenchmark_candidate(
                physical=True,
                workflow="Physical Device Lab (Vulkan & OpenGL ES)",
                run_id="456789012",
            ),
        )
        self._write_candidate(
            "physical-instrumentation",
            "pss_soak_baseline_physical_candidate.json",
            _build_valid_pss_soak_candidate(
                physical=True,
                run_id="456789012",
            ),
        )
        self._write_candidate(
            "physical-instrumentation",
            "thermal_stability_baseline_physical_candidate.json",
            _build_valid_thermal_candidate(
                physical=True,
                run_id="456789012",
            ),
        )
        self._write_candidate(
            "opensim-live-latency",
            "opensim_live_latency_baseline_candidate.json",
            _build_valid_opensim_live_latency_candidate(),
        )
        self._write_candidate(
            "opensim-workload",
            "opensim_workload_baseline_candidate.json",
            _build_valid_opensim_workload_candidate(),
        )
        self._write_candidate(
            "opensim-workload",
            "opensim_workload_latency_baseline_candidate.json",
            _build_valid_opensim_workload_latency_candidate(),
        )

    def test_validate_macrobenchmark_candidate_requires_scene_rez_baselines(self) -> None:
        valid_path = self._write_candidate(
            "macrobenchmark-baseline-candidate",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(include_scene_rez_metrics=True),
        )
        validated = promote_device_baselines.validate_macrobenchmark_candidate(
            valid_path,
            repo_root=self.root,
            artifact_key="macrobenchmark",
        )
        self.assertEqual(validated.artifact_key, "macrobenchmark")

        missing_all_path = self._write_candidate(
            "macrobenchmark-missing-scene-rez",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(include_scene_rez_metrics=False),
        )
        with self.assertRaisesRegex(
            promote_device_baselines.PromotionValidationError,
            "SceneRezBenchmark",
        ):
            promote_device_baselines.validate_macrobenchmark_candidate(
                missing_all_path,
                repo_root=self.root,
                artifact_key="macrobenchmark",
            )

        for omitted_metric in report_benchmarks.SCENE_REZ_REQUIRED_METRICS:
            partial_path = self._write_candidate(
                f"macrobenchmark-missing-{omitted_metric}",
                "macrobenchmark_baseline_candidate.json",
                _build_valid_macrobenchmark_candidate(
                    include_scene_rez_metrics=True,
                    omitted_scene_rez_metric=omitted_metric,
                ),
            )
            with self.assertRaisesRegex(
                promote_device_baselines.PromotionValidationError,
                omitted_metric,
            ):
                promote_device_baselines.validate_macrobenchmark_candidate(
                    partial_path,
                    repo_root=self.root,
                    artifact_key="macrobenchmark",
                )

    def test_emulator_scope_promotes_three_baselines_and_activates_emulator_ratchets(self) -> None:
        self._populate_all_valid_candidates()
        original_physical = (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8")
        original_profile = (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8")
        original_reusable = (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8")
        original_pdl = (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")
        summary_path = self.root / "build/reports/summary.md"

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="emulator",
            artifacts_dir=self.artifacts_dir,
            summary_out=summary_path,
        )

        self.assertEqual(
            [v.artifact_key for v in validated],
            ["macrobenchmark", "pss_soak", "thermal_stability"],
        )
        self.assertTrue(summary_path.is_file())
        self.assertIn("123456789", summary)
        self.assertIn("234567890", summary)
        self.assertIn("345678901", summary)

        # Promoted macrobenchmark baseline now passes strict provenance + renderer trace validation.
        promoted_macro = json.loads(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        )
        report_benchmarks.validate_baseline_document(
            promoted_macro,
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
            require_renderer_trace_baselines=True,
        )

        # Emulator ratchets activated, physical and profile untouched.
        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn('PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-1}"', guardrails)
        self.assertIn('THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-1}"', guardrails)
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-0}"', guardrails)
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-0}"', guardrails)

        ratchet_config = json.loads(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertTrue(ratchet_config["emulatorMacrobenchmarkFailOnNew"])
        self.assertFalse(ratchet_config["physicalMacrobenchmarkFailOnNew"])
        self.assertEqual(
            (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8"),
            original_reusable,
        )
        self.assertEqual(
            (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8"),
            original_pdl,
        )

        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"),
            original_physical,
        )
        self.assertEqual(
            (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8"),
            original_profile,
        )
        self.assertFalse((self.root / "app/src/main/startup-prof.txt").exists())
        self.assertEqual(len(ratchets), 4)

    def test_profile_scope_promotes_baseline_and_startup_profiles_and_flips_strict_ratchet(self) -> None:
        self._populate_all_valid_candidates()
        original_macro = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")

        validated, ratchets, _ = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="profile",
            artifacts_dir=self.artifacts_dir,
        )

        self.assertEqual(
            [v.artifact_key for v in validated],
            ["baseline_profile", "startup_profile"],
        )
        baseline_prof = (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8")
        startup_prof = (self.root / "app/src/main/startup-prof.txt").read_text(encoding="utf-8")
        self.assertNotIn("->**(**)**", baseline_prof)
        self.assertNotIn("->**(**)**", startup_prof)
        self.assertIn("LinkpointApp;->onCreate()V", startup_prof)

        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-1}"', guardrails)
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_macro,
        )
        self.assertEqual(ratchets, ["check_repo_guardrails.sh: STRICT_BASELINE_PROFILE=1"])

    def test_physical_scope_promotes_independently_and_flips_physical_ratchets(self) -> None:
        self._populate_all_valid_candidates()
        original_emulator = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        original_reusable = (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8")
        original_pdl = (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="physical",
            artifacts_dir=self.artifacts_dir,
        )

        self.assertEqual(
            [v.artifact_key for v in validated],
            [
                "physical_macrobenchmark",
                "physical_pss_soak",
                "physical_thermal_stability",
            ],
        )
        self.assertIn("456789012", summary)
        self.assertTrue((self.root / "tools/ci/macrobenchmark_baseline_physical.json").is_file())
        self.assertTrue((self.root / "tools/ci/pss_soak_baseline_physical.json").is_file())
        self.assertTrue((self.root / "tools/ci/thermal_stability_baseline_physical.json").is_file())

        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn('PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-1}"', guardrails)
        self.assertIn('PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-1}"', guardrails)
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-0}"', guardrails)

        ratchet_config = json.loads(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertFalse(ratchet_config["emulatorMacrobenchmarkFailOnNew"])
        self.assertTrue(ratchet_config["physicalMacrobenchmarkFailOnNew"])
        self.assertEqual(
            (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8"),
            original_reusable,
        )
        self.assertEqual(
            (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8"),
            original_pdl,
        )
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_emulator,
        )
        self.assertEqual(len(ratchets), 4)

    def test_physical_scope_atomic_validation_leaves_repo_untouched_when_one_candidate_fails(self) -> None:
        self._populate_all_valid_candidates()
        bad_physical_thermal = _build_valid_thermal_candidate(physical=True, run_id="456789012")
        del bad_physical_thermal["provenance"]["runId"]
        self._write_candidate(
            "physical-instrumentation",
            "thermal_stability_baseline_physical_candidate.json",
            bad_physical_thermal,
        )

        original_physical_macro = (
            self.root / "tools/ci/macrobenchmark_baseline_physical.json"
        ).read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        original_ratchet = (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        original_pdl = (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")

        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.promote_baselines(
                repo_root=self.root,
                scope="physical",
                artifacts_dir=self.artifacts_dir,
            )

        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"),
            original_physical_macro,
        )
        self.assertFalse((self.root / "tools/ci/pss_soak_baseline_physical.json").exists())
        self.assertFalse((self.root / "tools/ci/thermal_stability_baseline_physical.json").exists())
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )
        self.assertEqual(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8"),
            original_ratchet,
        )
        self.assertEqual(
            (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8"),
            original_pdl,
        )

    def test_physical_profile_scope_promotes_art_profiles_with_physical_workflow_provenance(self) -> None:
        self._write_candidate(
            "physical-baseline-profile",
            "baseline-prof.txt",
            _build_valid_baseline_profile_text(),
        )
        self._write_candidate(
            "physical-baseline-profile",
            "startup-prof.txt",
            _build_valid_startup_profile_text(),
        )
        original_physical_macro = (
            self.root / "tools/ci/macrobenchmark_baseline_physical.json"
        ).read_text(encoding="utf-8")

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="physical-profile",
            artifacts_dir=self.artifacts_dir,
        )

        self.assertEqual(
            [v.artifact_key for v in validated],
            ["baseline_profile", "startup_profile"],
        )
        self.assertTrue(
            all(v.workflow == "Physical Device Lab (Vulkan & OpenGL ES)" for v in validated)
        )
        self.assertIn("Physical Device Lab (Vulkan & OpenGL ES)", summary)
        self.assertIn("physical-profile", summary)

        baseline_prof = (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8")
        startup_prof = (self.root / "app/src/main/startup-prof.txt").read_text(encoding="utf-8")
        self.assertNotIn("->**(**)**", baseline_prof)
        self.assertNotIn("->**(**)**", startup_prof)
        self.assertIn("LinkpointApp;->onCreate()V", startup_prof)

        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-1}"', guardrails)
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-0}"', guardrails)
        self.assertEqual(ratchets, ["check_repo_guardrails.sh: STRICT_BASELINE_PROFILE=1"])
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"),
            original_physical_macro,
        )

    def test_physical_and_profile_scope_promotes_all_five_artifacts_and_flips_all_five_ratchets(self) -> None:
        self._populate_all_valid_candidates()
        original_emulator = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        summary_path = self.root / "build/reports/physical-and-profile-summary.md"

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="physical-and-profile",
            artifacts_dir=self.artifacts_dir,
            summary_out=summary_path,
        )

        self.assertEqual(
            [v.artifact_key for v in validated],
            [
                "physical_macrobenchmark",
                "physical_pss_soak",
                "physical_thermal_stability",
                "baseline_profile",
                "startup_profile",
            ],
        )
        self.assertTrue(
            all(v.workflow == "Physical Device Lab (Vulkan & OpenGL ES)" for v in validated)
        )
        self.assertTrue(summary_path.is_file())
        self.assertIn("456789012", summary)
        self.assertIn("physical-and-profile", summary)
        self.assertTrue((self.root / "tools/ci/macrobenchmark_baseline_physical.json").is_file())
        self.assertTrue((self.root / "tools/ci/pss_soak_baseline_physical.json").is_file())
        self.assertTrue((self.root / "tools/ci/thermal_stability_baseline_physical.json").is_file())
        self.assertTrue((self.root / "app/src/main/startup-prof.txt").is_file())
        self.assertNotIn(
            "->**(**)**",
            (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8"),
        )

        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn('PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-1}"', guardrails)
        self.assertIn('PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-1}"', guardrails)
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-1}"', guardrails)
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-0}"', guardrails)

        ratchet_config = json.loads(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertFalse(ratchet_config["emulatorMacrobenchmarkFailOnNew"])
        self.assertTrue(ratchet_config["physicalMacrobenchmarkFailOnNew"])
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_emulator,
        )
        self.assertEqual(len(ratchets), 5)

    def test_physical_and_profile_atomic_validation_rejects_wildcard_profile_without_modifying_repo(self) -> None:
        self._populate_all_valid_candidates()
        self._write_candidate(
            "profile",
            "baseline-prof.txt",
            _build_valid_baseline_profile_text() + "HSPLapp/linkpoint/viewer/Bad;->**(**)**\n",
        )
        original_physical_macro = (
            self.root / "tools/ci/macrobenchmark_baseline_physical.json"
        ).read_text(encoding="utf-8")
        original_baseline_prof = (
            self.root / "app/src/main/baseline-prof.txt"
        ).read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        original_ratchet = (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")

        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.promote_baselines(
                repo_root=self.root,
                scope="physical-and-profile",
                artifacts_dir=self.artifacts_dir,
            )

        self.assertIn("wildcard", str(ctx.exception).lower())
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"),
            original_physical_macro,
        )
        self.assertFalse((self.root / "tools/ci/pss_soak_baseline_physical.json").exists())
        self.assertFalse((self.root / "tools/ci/thermal_stability_baseline_physical.json").exists())
        self.assertEqual(
            (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8"),
            original_baseline_prof,
        )
        self.assertFalse((self.root / "app/src/main/startup-prof.txt").exists())
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )
        self.assertEqual(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8"),
            original_ratchet,
        )

    def test_physical_and_profile_dry_run_validates_without_modifying_repo(self) -> None:
        self._populate_all_valid_candidates()
        original_physical_macro = (
            self.root / "tools/ci/macrobenchmark_baseline_physical.json"
        ).read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        original_ratchet = (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")

        rc = promote_device_baselines.main(
            [
                "--repo-root",
                str(self.root),
                "--scope",
                "physical-and-profile",
                "--artifacts-dir",
                str(self.artifacts_dir),
                "--dry-run",
            ]
        )

        self.assertEqual(rc, 0)
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"),
            original_physical_macro,
        )
        self.assertFalse((self.root / "app/src/main/startup-prof.txt").exists())
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )
        self.assertEqual(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8"),
            original_ratchet,
        )

    def test_opensim_scope_promotes_both_baselines_and_activates_opensim_ratchets(self) -> None:
        self._populate_all_valid_candidates()
        original_macro = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        summary_path = self.root / "build/reports/opensim-summary.md"

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="opensim",
            artifacts_dir=self.artifacts_dir,
            summary_out=summary_path,
        )

        self.assertEqual(
            [v.artifact_key for v in validated],
            ["opensim_live_latency", "opensim_workload", "opensim_workload_latency"],
        )
        self.assertTrue(summary_path.is_file())
        self.assertIn("51525520576", summary)
        self.assertIn("51530001234", summary)

        promoted_latency = json.loads(
            (self.root / "tools/ci/opensim_live_latency_baseline.json").read_text(encoding="utf-8")
        )
        report_junit.validate_latency_baseline_document(
            promoted_latency,
            require_run_provenance=True,
        )
        promoted_workload = json.loads(
            (self.root / "tools/ci/opensim_workload_baseline.json").read_text(encoding="utf-8")
        )
        report_benchmarks.validate_baseline_document(
            promoted_workload,
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
            require_renderer_trace_baselines=False,
        )
        promoted_workload_latency = json.loads(
            (self.root / "tools/ci/opensim_workload_latency_baseline.json").read_text(encoding="utf-8")
        )
        report_junit.validate_latency_baseline_document(
            promoted_workload_latency,
            require_run_provenance=True,
        )

        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('OPENSIM_LIVE_LATENCY_STRICT="${OPENSIM_LIVE_LATENCY_STRICT:-1}"', guardrails)
        self.assertIn('OPENSIM_WORKLOAD_STRICT="${OPENSIM_WORKLOAD_STRICT:-1}"', guardrails)
        self.assertIn('OPENSIM_WORKLOAD_LATENCY_STRICT="${OPENSIM_WORKLOAD_LATENCY_STRICT:-1}"', guardrails)
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_macro,
        )
        self.assertEqual(
            ratchets,
            [
                "check_repo_guardrails.sh: OPENSIM_LIVE_LATENCY_STRICT=1",
                "check_repo_guardrails.sh: OPENSIM_WORKLOAD_STRICT=1",
                "check_repo_guardrails.sh: OPENSIM_WORKLOAD_LATENCY_STRICT=1",
            ],
        )

    def test_opensim_dry_run_validates_without_modifying_repo(self) -> None:
        self._populate_all_valid_candidates()
        original_latency = (self.root / "tools/ci/opensim_live_latency_baseline.json").read_text(encoding="utf-8")
        original_workload = (self.root / "tools/ci/opensim_workload_baseline.json").read_text(encoding="utf-8")
        original_workload_latency = (
            self.root / "tools/ci/opensim_workload_latency_baseline.json"
        ).read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")

        rc = promote_device_baselines.main(
            [
                "--repo-root",
                str(self.root),
                "--scope",
                "opensim",
                "--artifacts-dir",
                str(self.artifacts_dir),
                "--dry-run",
            ]
        )

        self.assertEqual(rc, 0)
        self.assertEqual(
            (self.root / "tools/ci/opensim_live_latency_baseline.json").read_text(encoding="utf-8"),
            original_latency,
        )
        self.assertEqual(
            (self.root / "tools/ci/opensim_workload_baseline.json").read_text(encoding="utf-8"),
            original_workload,
        )
        self.assertEqual(
            (self.root / "tools/ci/opensim_workload_latency_baseline.json").read_text(encoding="utf-8"),
            original_workload_latency,
        )
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )

    def test_rejects_opensim_workload_latency_missing_canonical_profiles(self) -> None:
        incomplete_candidate = _build_valid_opensim_workload_latency_candidate(
            profiles=("sparse-baseline", "dense-pbr"),
        )
        path = self._write_candidate(
            "bad-workload-latency-incomplete",
            "opensim_workload_latency_baseline_candidate.json",
            incomplete_candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_workload_latency_candidate(
                path, repo_root=self.root
            )
        self.assertIn("crowded-avatars", str(ctx.exception))

    def test_rejects_opensim_live_latency_zero_elapsed_ms_and_missing_provenance(self) -> None:
        zero_candidate = _build_valid_opensim_live_latency_candidate()
        zero_candidate["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"]["elapsedMs"] = 0.0
        zero_path = self._write_candidate(
            "bad-opensim-zero",
            "opensim_live_latency_baseline_candidate.json",
            zero_candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                zero_path, repo_root=self.root
            )
        self.assertIn("elapsedMs", str(ctx.exception))

        for field in ("workflow", "runId", "instrumentationSha256"):
            with self.subTest(missing_field=field):
                missing_candidate = _build_valid_opensim_live_latency_candidate()
                del missing_candidate["commit"][field]
                missing_path = self._write_candidate(
                    f"bad-opensim-missing-{field}",
                    "opensim_live_latency_baseline_candidate.json",
                    missing_candidate,
                )
                with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                    promote_device_baselines.validate_opensim_live_latency_candidate(
                        missing_path, repo_root=self.root
                    )
                self.assertIn(field, str(ctx.exception))

    def test_rejects_opensim_live_latency_stale_instrumentation_digest_and_sub_ms_handshakes(self) -> None:
        # Stale instrumentationSha256 fails closed.
        stale_candidate = _build_valid_opensim_live_latency_candidate(
            instrumentation_sha256="0" * 64,
        )
        stale_path = self._write_candidate(
            "bad-opensim-stale-digest",
            "opensim_live_latency_baseline_candidate.json",
            stale_candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                stale_path, repo_root=self.root
            )
        self.assertIn("instrumentationSha256", str(ctx.exception))

        # Sub-millisecond region_handshake and relogin_region_handshake fail closed.
        for key, elapsed_ms in (
            ("OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake", 0.38),
            ("OpenSimLiveSessionTest.canLogOutAndInAgain::relogin_region_handshake", 0.007),
        ):
            with self.subTest(metric=key, elapsed_ms=elapsed_ms):
                sub_ms_candidate = _build_valid_opensim_live_latency_candidate()
                sub_ms_candidate["metrics"][key] = {"elapsedMs": elapsed_ms}
                sub_ms_path = self._write_candidate(
                    f"bad-opensim-subms-{key.split('::')[-1]}",
                    "opensim_live_latency_baseline_candidate.json",
                    sub_ms_candidate,
                )
                with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                    promote_device_baselines.validate_opensim_live_latency_candidate(
                        sub_ms_path, repo_root=self.root
                    )
                self.assertIn("sub-millisecond", str(ctx.exception))

        # Candidate carrying pendingCalibration fails closed during promotion.
        pending_candidate = _build_valid_opensim_live_latency_candidate()
        pending_candidate["pendingCalibration"] = {
            "targetInstrumentationSha256": pending_candidate["commit"]["instrumentationSha256"],
            "reason": "Pending recalibration.",
        }
        pending_path = self._write_candidate(
            "bad-opensim-pending",
            "opensim_live_latency_baseline_candidate.json",
            pending_candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                pending_path, repo_root=self.root
            )
        self.assertIn("pendingCalibration", str(ctx.exception))

        # Workflow promote-device-baselines.yml delegates instrumentationSha256 matching to inspect_promotion_candidate.py.
        workflow_text = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn("tools/ci/inspect_promotion_candidate.py", workflow_text)
        self.assertIn("--check-instrumentation-digest", workflow_text)
        stale_zip_bytes, _ = _make_zip_bytes(
            {
                "opensim_live_latency_baseline_candidate.json": json.dumps(stale_candidate).encode(
                    "utf-8"
                )
            }
        )
        stale_zip_path = self.artifacts_dir / "stale-opensim-latency.zip"
        stale_zip_path.write_bytes(stale_zip_bytes)
        with self.assertRaisesRegex(
            inspect_promotion_candidate.CandidateInspectionError,
            "instrumentationSha256",
        ):
            inspect_promotion_candidate.inspect_candidate_archive(
                stale_zip_path,
                suite="opensim-live-latency",
                run_id=str(stale_candidate["commit"]["runId"]),
                sha=str(stale_candidate["commit"]["sha"]),
                workflow=str(stale_candidate["commit"]["workflow"]),
                repo_root=self.root,
                check_instrumentation_digest=True,
            )

    def test_rejects_opensim_workload_missing_provenance_or_tampered_digest(self) -> None:
        for field in ("workflow", "runId", "benchmarksSha256"):
            with self.subTest(missing_field=field):
                candidate = _build_valid_opensim_workload_candidate()
                del candidate["commit"][field]
                path = self._write_candidate(
                    f"bad-workload-missing-{field}",
                    "opensim_workload_baseline_candidate.json",
                    candidate,
                )
                with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                    promote_device_baselines.validate_opensim_workload_candidate(
                        path, repo_root=self.root
                    )
                self.assertIn(field, str(ctx.exception))

        tampered = _build_valid_opensim_workload_candidate()
        tampered["benchmarks"]["sparse-baseline::loginDurationMs"]["median"] = 9999.0
        tampered_path = self._write_candidate(
            "bad-workload-tampered",
            "opensim_workload_baseline_candidate.json",
            tampered,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_workload_candidate(
                tampered_path, repo_root=self.root
            )
        self.assertIn("benchmarksSha256", str(ctx.exception))

    def test_rejects_opensim_workload_missing_canonical_suite_or_invalid_workload_contract(self) -> None:
        # Missing crowded-avatars suite fails closed.
        missing_suite = _build_valid_opensim_workload_candidate()
        del missing_suite["benchmarks"]["crowded-avatars::bomBakeDurationMs"]
        missing_suite["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
            missing_suite["benchmarks"]
        )
        missing_suite_path = self._write_candidate(
            "bad-workload-missing-crowded",
            "opensim_workload_baseline_candidate.json",
            missing_suite,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_workload_candidate(
                missing_suite_path, repo_root=self.root
            )
        self.assertIn("crowded-avatars", str(ctx.exception))

        # Missing workloadContract fails closed.
        missing_contract = _build_valid_opensim_workload_candidate()
        del missing_contract["workloadContract"]
        missing_contract_path = self._write_candidate(
            "bad-workload-missing-contract",
            "opensim_workload_baseline_candidate.json",
            missing_contract,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_workload_candidate(
                missing_contract_path, repo_root=self.root
            )
        self.assertIn("workloadContract", str(ctx.exception))

        # Drifted workloadContract manifestSha256 fails closed.
        drifted_contract = _build_valid_opensim_workload_candidate()
        drifted_contract["workloadContract"]["manifestSha256"] = "0" * 64
        drifted_contract_path = self._write_candidate(
            "bad-workload-drifted-contract",
            "opensim_workload_baseline_candidate.json",
            drifted_contract,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_workload_candidate(
                drifted_contract_path, repo_root=self.root
            )
        self.assertIn("manifestSha256", str(ctx.exception))

        # workloadContract carrying pendingCalibration fails closed.
        pending_contract = _build_valid_opensim_workload_candidate()
        pending_contract["workloadContract"]["pendingCalibration"] = {
            "targetManifestSha256": pending_contract["workloadContract"]["manifestSha256"],
            "targetTierFingerprints": dict(pending_contract["workloadContract"]["tierFingerprints"]),
            "reason": "Pending recalibration.",
        }
        pending_contract_path = self._write_candidate(
            "bad-workload-pending-calibration",
            "opensim_workload_baseline_candidate.json",
            pending_contract,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_workload_candidate(
                pending_contract_path, repo_root=self.root
            )
        self.assertIn("pendingCalibration", str(ctx.exception))

    def test_rejects_macrobenchmark_pss_soak_and_thermal_invalid_or_pending_workload_contract(self) -> None:
        # Macrobenchmark (emulator and physical): missing, drifted, and pendingCalibration all fail closed.
        for artifact_key, physical, workflow in (
            ("macrobenchmark", False, "Macrobenchmark Baseline Refresh"),
            ("physical_macrobenchmark", True, "Physical Device Lab (Vulkan & OpenGL ES)"),
        ):
            missing = _build_valid_macrobenchmark_candidate(physical=physical, workflow=workflow)
            del missing["workloadContract"]
            missing_path = self._write_candidate(
                f"bad-{artifact_key}-missing-contract",
                f"{artifact_key}_candidate.json",
                missing,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_macrobenchmark_candidate(
                    missing_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("workloadContract", str(ctx.exception))

            drifted = _build_valid_macrobenchmark_candidate(physical=physical, workflow=workflow)
            drifted["workloadContract"]["manifestSha256"] = "0" * 64
            drifted_path = self._write_candidate(
                f"bad-{artifact_key}-drifted-contract",
                f"{artifact_key}_candidate.json",
                drifted,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_macrobenchmark_candidate(
                    drifted_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("manifestSha256", str(ctx.exception))

            pending = _build_valid_macrobenchmark_candidate(physical=physical, workflow=workflow)
            pending["workloadContract"]["manifestSha256"] = "0" * 64
            pending["workloadContract"]["pendingCalibration"] = {
                "targetManifestSha256": report_benchmarks.compute_canonical_manifest_sha256(),
                "targetTierFingerprints": report_benchmarks.compute_canonical_tier_fingerprints(),
                "reason": "Pending recalibration.",
            }
            pending_path = self._write_candidate(
                f"bad-{artifact_key}-pending-contract",
                f"{artifact_key}_candidate.json",
                pending,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_macrobenchmark_candidate(
                    pending_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("pendingCalibration", str(ctx.exception))

        # PSS soak (emulator and physical): stale manifestSha256 and pendingCalibration fail closed.
        canonical_manifest_sha = report_benchmarks.compute_canonical_manifest_sha256()
        canonical_fps = report_benchmarks.compute_canonical_tier_fingerprints()
        for artifact_key, physical in (("pss_soak", False), ("physical_pss_soak", True)):
            drifted_pss = _build_valid_pss_soak_candidate(physical=physical)
            drifted_pss["workloadContract"]["manifestSha256"] = "0" * 64
            drifted_pss_path = self._write_candidate(
                f"bad-{artifact_key}-drifted-contract",
                f"{artifact_key}_candidate.json",
                drifted_pss,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_pss_soak_candidate(
                    drifted_pss_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("manifestSha256", str(ctx.exception))

            pending_pss = _build_valid_pss_soak_candidate(physical=physical)
            pending_pss["workloadContract"]["manifestSha256"] = "0" * 64
            pending_pss["workloadContract"]["tierFingerprints"] = {
                "teleport-churn": "1" * 64,
            }
            pending_pss["workloadContract"]["pendingCalibration"] = {
                "targetManifestSha256": canonical_manifest_sha,
                "targetTierFingerprints": {
                    "teleport-churn": canonical_fps["teleport-churn"],
                    "region-crossing": canonical_fps["region-crossing"],
                },
                "reason": "Pending PSS soak recalibration.",
            }
            pending_pss_path = self._write_candidate(
                f"bad-{artifact_key}-pending-contract",
                f"{artifact_key}_candidate.json",
                pending_pss,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_pss_soak_candidate(
                    pending_pss_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("pendingCalibration", str(ctx.exception))

            missing_crossing_pss = _build_valid_pss_soak_candidate(physical=physical)
            del missing_crossing_pss["workloadContract"]["tierFingerprints"]["region-crossing"]
            missing_crossing_pss_path = self._write_candidate(
                f"bad-{artifact_key}-missing-region-crossing",
                f"{artifact_key}_candidate.json",
                missing_crossing_pss,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_pss_soak_candidate(
                    missing_crossing_pss_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("region-crossing", str(ctx.exception))

        # Thermal stability (emulator and physical): stale manifestSha256, pendingCalibration, and omitted region-crossing fail closed.
        for artifact_key, physical in (
            ("thermal_stability", False),
            ("physical_thermal_stability", True),
        ):
            drifted_thermal = _build_valid_thermal_candidate(physical=physical)
            drifted_thermal["workloadContract"]["manifestSha256"] = "0" * 64
            drifted_thermal_path = self._write_candidate(
                f"bad-{artifact_key}-drifted-contract",
                f"{artifact_key}_candidate.json",
                drifted_thermal,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_thermal_stability_candidate(
                    drifted_thermal_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("manifestSha256", str(ctx.exception))

            pending_thermal = _build_valid_thermal_candidate(physical=physical)
            pending_thermal["workloadContract"]["manifestSha256"] = "0" * 64
            pending_thermal["workloadContract"]["tierFingerprints"] = {
                "teleport-churn": "1" * 64,
                "dense-pbr": "2" * 64,
            }
            pending_thermal["workloadContract"]["pendingCalibration"] = {
                "targetManifestSha256": canonical_manifest_sha,
                "targetTierFingerprints": {
                    "teleport-churn": canonical_fps["teleport-churn"],
                    "dense-pbr": canonical_fps["dense-pbr"],
                    "region-crossing": canonical_fps["region-crossing"],
                },
                "reason": "Pending thermal recalibration.",
            }
            pending_thermal_path = self._write_candidate(
                f"bad-{artifact_key}-pending-contract",
                f"{artifact_key}_candidate.json",
                pending_thermal,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_thermal_stability_candidate(
                    pending_thermal_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("pendingCalibration", str(ctx.exception))

            missing_crossing_thermal = _build_valid_thermal_candidate(physical=physical)
            del missing_crossing_thermal["workloadContract"]["tierFingerprints"]["region-crossing"]
            missing_crossing_thermal_path = self._write_candidate(
                f"bad-{artifact_key}-missing-region-crossing",
                f"{artifact_key}_candidate.json",
                missing_crossing_thermal,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_thermal_stability_candidate(
                    missing_crossing_thermal_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("region-crossing", str(ctx.exception))

    def test_enforces_region_crossing_tier_for_pss_soak_and_thermal_candidates(self) -> None:
        for artifact_key, physical in (("pss_soak", False), ("physical_pss_soak", True)):
            missing_rc = _build_valid_pss_soak_candidate(physical=physical)
            del missing_rc["workloadContract"]["tierFingerprints"]["region-crossing"]
            bad_path = self._write_candidate(
                f"missing-rc-{artifact_key}",
                f"{artifact_key}_candidate.json",
                missing_rc,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_pss_soak_candidate(
                    bad_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("region-crossing", str(ctx.exception))

            valid_rc = _build_valid_pss_soak_candidate(physical=physical)
            valid_rc["backends"]["filament::region-crossing"] = dict(valid_rc["backends"]["filament"])
            ok_path = self._write_candidate(
                f"valid-rc-{artifact_key}",
                f"{artifact_key}_candidate.json",
                valid_rc,
            )
            validated = promote_device_baselines.validate_pss_soak_candidate(
                ok_path, repo_root=self.root, artifact_key=artifact_key
            )
            self.assertIn("filament::region-crossing", validated.detail)

        for artifact_key, physical in (
            ("thermal_stability", False),
            ("physical_thermal_stability", True),
        ):
            missing_rc = _build_valid_thermal_candidate(physical=physical)
            del missing_rc["workloadContract"]["tierFingerprints"]["region-crossing"]
            bad_path = self._write_candidate(
                f"missing-rc-{artifact_key}",
                f"{artifact_key}_candidate.json",
                missing_rc,
            )
            with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                promote_device_baselines.validate_thermal_stability_candidate(
                    bad_path, repo_root=self.root, artifact_key=artifact_key
                )
            self.assertIn("region-crossing", str(ctx.exception))

            valid_rc = _build_valid_thermal_candidate(physical=physical)
            valid_rc["backends"]["filament::region-crossing"] = copy.deepcopy(
                valid_rc["backends"]["filament"]
            )
            ok_path = self._write_candidate(
                f"valid-rc-{artifact_key}",
                f"{artifact_key}_candidate.json",
                valid_rc,
            )
            validated = promote_device_baselines.validate_thermal_stability_candidate(
                ok_path, repo_root=self.root, artifact_key=artifact_key
            )
            self.assertIn("filament::region-crossing", validated.detail)

    def test_rejects_opensim_live_latency_hardcoded_2500ms_login_placeholder_cluster(self) -> None:
        candidate = _build_valid_opensim_live_latency_candidate()
        candidate["metrics"]["OpenSimLiveSessionTest.ownChatIsEchoedAndInventoryLoads::login"] = {
            "elapsedMs": 2500.0
        }
        candidate["metrics"]["OpenSimLiveSessionTest.canLogOutAndInAgain::relogin"] = {
            "elapsedMs": 2500.0
        }
        candidate["metrics"]["OpenSimLiveSocialTest.instantMessagesTravelBothWays::social_pair_login"] = {
            "elapsedMs": 2500.0
        }
        path = self._write_candidate(
            "bad-opensim-placeholder-cluster",
            "opensim_live_latency_baseline_candidate.json",
            candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                path, repo_root=self.root
            )
        self.assertIn("2500.0 ms placeholder cluster", str(ctx.exception))

    def test_rejects_opensim_live_latency_sub_millisecond_region_handshake(self) -> None:
        candidate = _build_valid_opensim_live_latency_candidate()
        candidate["metrics"]["OpenSimLiveSessionTest.canLogOutAndInAgain::region_handshake"] = {
            "elapsedMs": 0.025
        }
        path = self._write_candidate(
            "bad-opensim-sub-ms-handshake",
            "opensim_live_latency_baseline_candidate.json",
            candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                path, repo_root=self.root
            )
        self.assertIn("sub-millisecond", str(ctx.exception))

    def test_opensim_live_latency_commit_freshness_rejects_stale_and_handles_shallow_checkout(self) -> None:
        git_repo = Path(self._tmpdir.name) / "git-repo"
        git_repo.mkdir(parents=True)
        wf_dst = git_repo / ".github/workflows/opensim-live-latency-baseline-refresh.yml"
        wf_dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(
            REPO_ROOT / ".github/workflows/opensim-live-latency-baseline-refresh.yml",
            wf_dst,
        )

        def _git(cwd: Path, *args: str) -> str:
            res = subprocess.run(
                ["git", "-C", str(cwd), *args],
                check=True,
                capture_output=True,
                text=True,
            )
            return res.stdout.strip()

        _git(git_repo, "init", "-b", "main")
        _git(git_repo, "config", "user.email", "ci@linkpoint.test")
        _git(git_repo, "config", "user.name", "Linkpoint CI")

        live_test_file = git_repo / "core/src/liveTest/kotlin/app/linkpoint/core/OpenSimLiveSessionTest.kt"
        live_test_file.parent.mkdir(parents=True, exist_ok=True)
        live_test_file.write_text("// initial live test\n", encoding="utf-8")
        _git(git_repo, "add", ".")
        _git(git_repo, "commit", "-m", "initial live test")
        stale_sha = _git(git_repo, "rev-parse", "HEAD")

        metrics_file = git_repo / "core/src/testFixtures/kotlin/app/linkpoint/core/LiveLatencyMetrics.kt"
        metrics_file.parent.mkdir(parents=True, exist_ok=True)
        metrics_file.write_text("// pre-connect measureConnectionArrivalNanos\n", encoding="utf-8")
        _git(git_repo, "add", ".")
        _git(git_repo, "commit", "-m", "switch handshake timing to pre-connect")
        instrumentation_sha = _git(git_repo, "rev-parse", "HEAD")

        readme_file = git_repo / "README.md"
        readme_file.write_text("unrelated change\n", encoding="utf-8")
        _git(git_repo, "add", "README.md")
        _git(git_repo, "commit", "-m", "docs update after instrumentation")
        fresh_sha = _git(git_repo, "rev-parse", "HEAD")

        git_repo_digest = report_junit.compute_live_instrumentation_digest(git_repo)

        # Stale commit predating LiveLatencyMetrics.kt change must be rejected.
        stale_candidate = _build_valid_opensim_live_latency_candidate(
            instrumentation_sha256=git_repo_digest,
        )
        stale_candidate["commit"]["sha"] = stale_sha
        stale_path = self._write_candidate(
            "git-stale", "opensim_live_latency_baseline_candidate.json", stale_candidate
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                stale_path, repo_root=git_repo
            )
        self.assertIn("predates latest live latency instrumentation commit", str(ctx.exception))
        self.assertIn(instrumentation_sha[:10], str(ctx.exception))

        # Fresh commit at or after LiveLatencyMetrics.kt change must be accepted.
        for label, sha in (("exact", instrumentation_sha), ("descendant", fresh_sha)):
            fresh_candidate = _build_valid_opensim_live_latency_candidate(
                instrumentation_sha256=git_repo_digest,
            )
            fresh_candidate["commit"]["sha"] = sha
            fresh_path = self._write_candidate(
                f"git-fresh-{label}",
                "opensim_live_latency_baseline_candidate.json",
                fresh_candidate,
            )
            artifact = promote_device_baselines.validate_opensim_live_latency_candidate(
                fresh_path, repo_root=git_repo
            )
            self.assertEqual(artifact.commit_sha, sha)

        # Shallow checkout without the candidate commit must fail with a clear shallow-checkout message.
        shallow_repo = Path(self._tmpdir.name) / "shallow-repo"
        subprocess.run(
            ["git", "clone", "--depth", "1", f"file://{git_repo}", str(shallow_repo)],
            check=True,
            capture_output=True,
            text=True,
        )
        # Touch liveTest on top so shallow_repo has a latest_touch_sha while stale_sha is absent.
        shallow_live = shallow_repo / "core/src/liveTest/kotlin/app/linkpoint/core/OpenSimLiveSessionTest.kt"
        shallow_live.write_text("// shallow tip\n", encoding="utf-8")
        _git(shallow_repo, "config", "user.email", "ci@linkpoint.test")
        _git(shallow_repo, "config", "user.name", "Linkpoint CI")
        _git(shallow_repo, "add", ".")
        _git(shallow_repo, "commit", "-m", "touch live test on shallow clone")

        shallow_repo_digest = report_junit.compute_live_instrumentation_digest(shallow_repo)
        shallow_stale_candidate = _build_valid_opensim_live_latency_candidate(
            instrumentation_sha256=shallow_repo_digest,
        )
        shallow_stale_candidate["commit"]["sha"] = stale_sha
        shallow_stale_path = self._write_candidate(
            "git-shallow-stale",
            "opensim_live_latency_baseline_candidate.json",
            shallow_stale_candidate,
        )

        with self.assertRaises(promote_device_baselines.PromotionValidationError) as shallow_ctx:
            promote_device_baselines.validate_opensim_live_latency_candidate(
                shallow_stale_path, repo_root=shallow_repo
            )
        self.assertIn("shallow git checkout", str(shallow_ctx.exception))

    def test_jvm_scope_promotes_baseline_and_activates_jvm_ratchet(self) -> None:
        self._populate_all_valid_candidates()
        original_macro = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        summary_path = self.root / "build/reports/jvm-summary.md"

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="jvm",
            artifacts_dir=self.artifacts_dir,
            summary_out=summary_path,
        )

        self.assertEqual([v.artifact_key for v in validated], ["jvm_benchmark"])
        self.assertTrue(summary_path.is_file())
        self.assertIn("567890123", summary)
        self.assertIn("Benchmark Baseline Refresh", summary)

        promoted_jvm = json.loads(
            (self.root / "tools/ci/benchmark_baseline.json").read_text(encoding="utf-8")
        )
        report_benchmarks.validate_baseline_document(
            promoted_jvm,
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
        )

        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('JVM_BENCHMARK_STRICT="${JVM_BENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn(
            'if kind == "jvm":\n'
            '        commit = data.get("commit") if isinstance(data.get("commit"), dict) else {}\n'
            '        return any(bool(str(commit.get(k) or "").strip()) for k in ("workflow", "runId", "benchmarksSha256"))',
            guardrails,
        )
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('\njvm_args.append("--require-run-provenance")\n', guardrails)
        self.assertEqual(
            ratchets,
            [
                "check_repo_guardrails.sh: JVM_BENCHMARK_STRICT=1",
                "check_repo_guardrails.sh: baseline_has_calibrated_metadata(jvm) includes benchmarksSha256",
                "check_repo_guardrails.sh: unconditional --require-run-provenance for benchmark_baseline.json",
            ],
        )
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_macro,
        )

    def test_jvm_scope_rejects_missing_provenance_or_tampered_digest(self) -> None:
        for field in ("workflow", "runId", "benchmarksSha256"):
            with self.subTest(missing_field=field):
                candidate = _build_valid_jvm_benchmark_candidate()
                del candidate["commit"][field]
                path = self._write_candidate(
                    f"jvm-missing-{field}",
                    "benchmark_baseline_candidate.json",
                    candidate,
                )
                with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                    promote_device_baselines.validate_jvm_benchmark_candidate(
                        path, repo_root=self.root
                    )
                self.assertIn(field, str(ctx.exception))

        tampered = _build_valid_jvm_benchmark_candidate()
        tampered["benchmarks"]["SampleJvmBenchmarkTest::sample_op"]["median"] = 99.0
        tampered_path = self._write_candidate(
            "jvm-tampered",
            "benchmark_baseline_candidate.json",
            tampered,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_jvm_benchmark_candidate(
                tampered_path, repo_root=self.root
            )
        self.assertIn("benchmarksSha256", str(ctx.exception))

    def test_jvm_scope_rejects_feature_branch_ref_and_spread_breach(self) -> None:
        feature_ref_candidate = _build_valid_jvm_benchmark_candidate()
        feature_ref_candidate["commit"]["ref"] = "stitch/feature-branch"
        feature_ref_path = self._write_candidate(
            "jvm-feature-ref",
            "benchmark_baseline_candidate.json",
            feature_ref_candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_jvm_benchmark_candidate(
                feature_ref_path, repo_root=self.root
            )
        self.assertIn("commit.ref", str(ctx.exception))

        noisy_candidate = _build_valid_jvm_benchmark_candidate()
        noisy_candidate["benchmarks"]["SampleJvmBenchmarkTest::sample_op"]["p95"] = 6.25
        noisy_candidate["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
            noisy_candidate["benchmarks"]
        )
        noisy_path = self._write_candidate(
            "jvm-noisy-spread",
            "benchmark_baseline_candidate.json",
            noisy_candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_jvm_benchmark_candidate(
                noisy_path, repo_root=self.root
            )
        self.assertIn("SampleJvmBenchmarkTest::sample_op", str(ctx.exception))

    def test_jvm_scope_promote_atomically_rejects_missing_or_blank_provenance(self) -> None:
        original_jvm = (self.root / "tools/ci/benchmark_baseline.json").read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")

        for field, bad_value in (
            ("workflow", None),
            ("workflow", "   "),
            ("runId", None),
            ("runId", ""),
        ):
            with self.subTest(field=field, bad_value=bad_value):
                candidate = _build_valid_jvm_benchmark_candidate()
                if bad_value is None:
                    del candidate["commit"][field]
                else:
                    candidate["commit"][field] = bad_value
                self._write_candidate("jvm", "benchmark_baseline_candidate.json", candidate)

                with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                    promote_device_baselines.promote_baselines(
                        repo_root=self.root,
                        scope="jvm",
                        artifacts_dir=self.artifacts_dir,
                    )
                self.assertIn(field, str(ctx.exception))
                self.assertEqual(
                    (self.root / "tools/ci/benchmark_baseline.json").read_text(encoding="utf-8"),
                    original_jvm,
                )
                self.assertEqual(
                    (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
                    original_guardrails,
                )

    def test_jvm_scope_promoted_baseline_fails_strict_validation_when_provenance_stripped(
        self,
    ) -> None:
        self._populate_all_valid_candidates()
        promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="jvm",
            artifacts_dir=self.artifacts_dir,
        )
        promoted_path = self.root / "tools/ci/benchmark_baseline.json"
        promoted_doc = json.loads(promoted_path.read_text(encoding="utf-8"))

        for field in ("workflow", "runId"):
            with self.subTest(stripped_field=field):
                stripped = copy.deepcopy(promoted_doc)
                del stripped["commit"][field]
                with self.assertRaises(ValueError) as ctx:
                    report_benchmarks.validate_baseline_document(
                        stripped,
                        require_commit=True,
                        require_run_provenance=True,
                        require_max_spread=True,
                    )
                self.assertIn(field, str(ctx.exception))

    def test_jvm_scope_rejects_missing_static_benchmark_metric(self) -> None:
        suite_path = self.root / "core/src/benchmarkTest/kotlin/app/linkpoint/core/SampleJvmBenchmarkTest.kt"
        suite_path.parent.mkdir(parents=True, exist_ok=True)
        suite_path.write_text(
            'package app.linkpoint.core\n'
            'class SampleJvmBenchmarkTest {\n'
            '    fun run() {\n'
            '        BenchmarkReporter.recordNanos(suite = "SampleJvmBenchmarkTest", metric = "sample_op", samplesNanos = longArrayOf())\n'
            '        BenchmarkReporter.recordNanos(suite = "SampleJvmBenchmarkTest", metric = "missing_op", samplesNanos = longArrayOf())\n'
            '    }\n'
            '}\n',
            encoding="utf-8",
        )
        candidate = _build_valid_jvm_benchmark_candidate()
        path = self._write_candidate("jvm-incomplete", "benchmark_baseline_candidate.json", candidate)
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_jvm_benchmark_candidate(
                path, repo_root=self.root
            )
        self.assertIn("SampleJvmBenchmarkTest::missing_op", str(ctx.exception))

    def test_jvm_scope_dry_run_validates_without_modifying_repo(self) -> None:
        self._populate_all_valid_candidates()
        original_jvm = (self.root / "tools/ci/benchmark_baseline.json").read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")

        rc = promote_device_baselines.main(
            [
                "--repo-root",
                str(self.root),
                "--scope",
                "jvm",
                "--artifacts-dir",
                str(self.artifacts_dir),
                "--dry-run",
            ]
        )

        self.assertEqual(rc, 0)
        self.assertEqual(
            (self.root / "tools/ci/benchmark_baseline.json").read_text(encoding="utf-8"),
            original_jvm,
        )
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )

    def test_all_scope_promotes_every_artifact_and_flips_all_ratchets(self) -> None:
        self._populate_all_valid_candidates()
        original_reusable = (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8")
        original_pdl = (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")

        validated, ratchets, _ = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="all",
            artifacts_dir=self.artifacts_dir,
        )

        self.assertEqual(len(validated), 12)
        self.assertEqual(len(ratchets), 15)
        self.assertTrue((self.root / "app/src/main/startup-prof.txt").is_file())
        self.assertTrue((self.root / "tools/ci/pss_soak_baseline_physical.json").is_file())
        self.assertTrue((self.root / "tools/ci/thermal_stability_baseline_physical.json").is_file())
        self.assertTrue((self.root / "tools/ci/opensim_workload_latency_baseline.json").is_file())
        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('JVM_BENCHMARK_STRICT="${JVM_BENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn('OPENSIM_LIVE_LATENCY_STRICT="${OPENSIM_LIVE_LATENCY_STRICT:-1}"', guardrails)
        self.assertIn('OPENSIM_WORKLOAD_STRICT="${OPENSIM_WORKLOAD_STRICT:-1}"', guardrails)
        self.assertIn('OPENSIM_WORKLOAD_LATENCY_STRICT="${OPENSIM_WORKLOAD_LATENCY_STRICT:-1}"', guardrails)
        ratchet_config = json.loads(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertTrue(ratchet_config["emulatorMacrobenchmarkFailOnNew"])
        self.assertTrue(ratchet_config["physicalMacrobenchmarkFailOnNew"])
        self.assertEqual(
            (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8"),
            original_reusable,
        )
        self.assertEqual(
            (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8"),
            original_pdl,
        )
        # Re-running ratchets is idempotent once already enabled.
        self.assertEqual(
            promote_device_baselines.apply_ci_ratchets(
                self.root, {item.artifact_key for item in validated}
            ),
            [],
        )

    def test_rejects_missing_commit_workflow_run_id_or_digest(self) -> None:
        for field in ("workflow", "runId", "benchmarksSha256"):
            with self.subTest(missing_field=field):
                candidate = _build_valid_macrobenchmark_candidate(physical=False)
                del candidate["commit"][field]
                path = self._write_candidate(
                    f"missing-{field}",
                    "macrobenchmark_baseline_candidate.json",
                    candidate,
                )
                with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
                    promote_device_baselines.validate_macrobenchmark_candidate(
                        path, repo_root=self.root, artifact_key="macrobenchmark"
                    )
                self.assertIn(field, str(ctx.exception))

    def test_rejects_tampered_benchmarks_sha256_digest(self) -> None:
        candidate = _build_valid_macrobenchmark_candidate(physical=False)
        candidate["benchmarks"]["StartupBenchmark::startupCold.timeToInitialDisplayMs"]["median"] = 999.0
        path = self._write_candidate(
            "tampered",
            "macrobenchmark_baseline_candidate.json",
            candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_macrobenchmark_candidate(
                path, repo_root=self.root, artifact_key="macrobenchmark"
            )
        self.assertIn("benchmarksSha256", str(ctx.exception))

    def test_rejects_missing_renderer_trace_baselines(self) -> None:
        candidate = _build_valid_macrobenchmark_candidate(
            physical=False,
            include_all_renderer_metrics=False,
        )
        path = self._write_candidate(
            "missing-renderer",
            "macrobenchmark_baseline_candidate.json",
            candidate,
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_macrobenchmark_candidate(
                path, repo_root=self.root, artifact_key="macrobenchmark"
            )
        self.assertIn("renderer", str(ctx.exception).lower())

    def test_rejects_pss_and_thermal_missing_provenance(self) -> None:
        pss = _build_valid_pss_soak_candidate()
        del pss["provenance"]["workflow"]
        pss_path = self._write_candidate("bad-pss", "pss_soak_baseline_candidate.json", pss)
        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.validate_pss_soak_candidate(pss_path, repo_root=self.root)

        thermal = _build_valid_thermal_candidate()
        del thermal["provenance"]["runId"]
        thermal_path = self._write_candidate("bad-thermal", "thermal_stability_baseline_candidate.json", thermal)
        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.validate_thermal_stability_candidate(thermal_path, repo_root=self.root)

    def test_rejects_wildcard_or_class_only_art_profiles(self) -> None:
        wildcard_profile = _build_valid_baseline_profile_text() + "HSPLapp/linkpoint/viewer/Foo;->**(**)**\n"
        path = self._write_candidate("bad-prof-wildcard", "baseline-prof.txt", wildcard_profile)
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_art_profile_candidate(
                path,
                artifact_key="baseline_profile",
                min_rules=10,
                require_method_rules=True,
            )
        self.assertIn("wildcard", str(ctx.exception).lower())

        class_only = "\n".join(f"Lapp/linkpoint/viewer/Class{i};" for i in range(12)) + "\n"
        class_only_path = self._write_candidate("bad-prof-class-only", "baseline-prof.txt", class_only)
        with self.assertRaises(promote_device_baselines.PromotionValidationError) as ctx:
            promote_device_baselines.validate_art_profile_candidate(
                class_only_path,
                artifact_key="baseline_profile",
                min_rules=10,
                require_method_rules=True,
            )
        self.assertIn("method", str(ctx.exception).lower())

        wildcard_startup = "HSPLapp/linkpoint/viewer/LinkpointApp;->**(**)**\n"
        startup_path = self._write_candidate("bad-startup", "startup-prof.txt", wildcard_startup)
        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.validate_art_profile_candidate(
                startup_path,
                artifact_key="startup_profile",
                min_rules=1,
                require_method_rules=False,
            )

    def test_atomic_validation_leaves_repo_untouched_when_one_candidate_fails(self) -> None:
        self._populate_all_valid_candidates()
        # Corrupt thermal stability candidate by stripping runId.
        bad_thermal = _build_valid_thermal_candidate()
        del bad_thermal["provenance"]["runId"]
        self._write_candidate("thermal", "thermal_stability_baseline_candidate.json", bad_thermal)

        original_macro = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        original_pss = (self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")

        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.promote_baselines(
                repo_root=self.root,
                scope="emulator",
                artifacts_dir=self.artifacts_dir,
            )

        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_macro,
        )
        self.assertEqual(
            (self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8"),
            original_pss,
        )
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )

    def test_dry_run_validates_without_modifying_repo(self) -> None:
        self._populate_all_valid_candidates()
        original_macro = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        original_ratchet = (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")

        rc = promote_device_baselines.main(
            [
                "--repo-root",
                str(self.root),
                "--scope",
                "emulator-and-profile",
                "--artifacts-dir",
                str(self.artifacts_dir),
                "--dry-run",
            ]
        )

        self.assertEqual(rc, 0)
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_macro,
        )
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )
        self.assertEqual(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8"),
            original_ratchet,
        )
        self.assertFalse((self.root / "app/src/main/startup-prof.txt").exists())

    def test_rejects_physical_pss_and_thermal_missing_provenance(self) -> None:
        pss = _build_valid_pss_soak_candidate(physical=True, run_id="456789012")
        del pss["provenance"]["workflow"]
        pss_path = self._write_candidate(
            "bad-phys-pss", "pss_soak_baseline_physical_candidate.json", pss
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.validate_pss_soak_candidate(
                pss_path, repo_root=self.root, artifact_key="physical_pss_soak"
            )

        thermal = _build_valid_thermal_candidate(physical=True, run_id="456789012")
        del thermal["provenance"]["runId"]
        thermal_path = self._write_candidate(
            "bad-phys-thermal", "thermal_stability_baseline_physical_candidate.json", thermal
        )
        with self.assertRaises(promote_device_baselines.PromotionValidationError):
            promote_device_baselines.validate_thermal_stability_candidate(
                thermal_path,
                repo_root=self.root,
                artifact_key="physical_thermal_stability",
            )

    def test_emulator_macrobenchmark_scope_promotes_independently_and_flips_only_emulator_macro_ratchets(self) -> None:
        # Only populate the emulator macrobenchmark candidate — no pss_soak, thermal_stability,
        # baseline_profile, startup_profile, or physical_macrobenchmark artifacts exist.
        self._write_candidate(
            "macrobenchmark",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(physical=False),
        )
        original_pss = (self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8")
        original_thermal = (self.root / "tools/ci/thermal_stability_baseline.json").read_text(encoding="utf-8")
        original_physical = (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8")
        original_profile = (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8")
        original_reusable = (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8")
        original_pdl = (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")
        summary_path = self.root / "build/reports/macro-summary.md"

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="emulator-macrobenchmark",
            artifacts_dir=self.artifacts_dir,
            summary_out=summary_path,
        )

        self.assertEqual([v.artifact_key for v in validated], ["macrobenchmark"])
        self.assertTrue(summary_path.is_file())
        self.assertIn("emulator-macrobenchmark", summary)
        self.assertIn("123456789", summary)

        # Promoted macrobenchmark baseline passes strict provenance + renderer trace validation.
        promoted_macro = json.loads(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        )
        report_benchmarks.validate_baseline_document(
            promoted_macro,
            require_commit=True,
            require_run_provenance=True,
            require_max_spread=True,
            require_renderer_trace_baselines=True,
        )

        # Only emulator macrobenchmark ratchets are flipped; all other ratchets and files remain untouched.
        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn('PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-0}"', guardrails)
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-0}"', guardrails)

        ratchet_config = json.loads(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertTrue(ratchet_config["emulatorMacrobenchmarkFailOnNew"])
        self.assertFalse(ratchet_config["physicalMacrobenchmarkFailOnNew"])
        self.assertEqual(
            (self.root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8"),
            original_reusable,
        )
        self.assertEqual(
            (self.root / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8"),
            original_pdl,
        )

        self.assertEqual(
            (self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8"),
            original_pss,
        )
        self.assertEqual(
            (self.root / "tools/ci/thermal_stability_baseline.json").read_text(encoding="utf-8"),
            original_thermal,
        )
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"),
            original_physical,
        )
        self.assertEqual(
            (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8"),
            original_profile,
        )
        self.assertFalse((self.root / "app/src/main/startup-prof.txt").exists())
        self.assertEqual(
            ratchets,
            [
                "check_repo_guardrails.sh: EMULATOR_MACROBENCHMARK_STRICT=1",
                "device_baseline_ratchet.json: emulatorMacrobenchmarkFailOnNew=true (--fail-on-new)",
            ],
        )

    def test_macrobenchmark_single_artifact_scope_promotes_and_flips_only_emulator_macro_ratchets(self) -> None:
        self._write_candidate(
            "macrobenchmark",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(physical=False),
        )
        original_pss = (self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8")
        original_thermal = (self.root / "tools/ci/thermal_stability_baseline.json").read_text(encoding="utf-8")
        original_physical = (self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8")
        original_profile = (self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8")

        validated, ratchets, summary = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="macrobenchmark",
            artifacts_dir=self.artifacts_dir,
        )

        self.assertEqual([v.artifact_key for v in validated], ["macrobenchmark"])
        self.assertIn("macrobenchmark", summary)
        guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-1}"', guardrails)
        self.assertIn('PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-0}"', guardrails)
        self.assertIn('THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-0}"', guardrails)
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-0}"', guardrails)
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-0}"', guardrails)

        ratchet_config = json.loads(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertTrue(ratchet_config["emulatorMacrobenchmarkFailOnNew"])
        self.assertFalse(ratchet_config["physicalMacrobenchmarkFailOnNew"])
        self.assertEqual(
            ratchets,
            [
                "check_repo_guardrails.sh: EMULATOR_MACROBENCHMARK_STRICT=1",
                "device_baseline_ratchet.json: emulatorMacrobenchmarkFailOnNew=true (--fail-on-new)",
            ],
        )
        self.assertEqual((self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8"), original_pss)
        self.assertEqual((self.root / "tools/ci/thermal_stability_baseline.json").read_text(encoding="utf-8"), original_thermal)
        self.assertEqual((self.root / "tools/ci/macrobenchmark_baseline_physical.json").read_text(encoding="utf-8"), original_physical)
        self.assertEqual((self.root / "app/src/main/baseline-prof.txt").read_text(encoding="utf-8"), original_profile)

    def test_emulator_macrobenchmark_dry_run_validates_without_other_artifacts(self) -> None:
        self._write_candidate(
            "macrobenchmark",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(physical=False),
        )
        original_macro = (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8")
        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")

        rc = promote_device_baselines.main(
            [
                "--repo-root",
                str(self.root),
                "--scope",
                "emulator-macrobenchmark",
                "--artifacts-dir",
                str(self.artifacts_dir),
                "--dry-run",
            ]
        )

        self.assertEqual(rc, 0)
        self.assertEqual(
            (self.root / "tools/ci/macrobenchmark_baseline.json").read_text(encoding="utf-8"),
            original_macro,
        )
        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )

    def test_granular_scopes_promote_independently_and_flip_only_their_ratchets(self) -> None:
        all_guardrail_flags = (
            "JVM_BENCHMARK_STRICT",
            "EMULATOR_MACROBENCHMARK_STRICT",
            "PSS_SOAK_STRICT",
            "THERMAL_STABILITY_STRICT",
            "STRICT_BASELINE_PROFILE",
            "PHYSICAL_MACROBENCHMARK_STRICT",
            "PHYSICAL_PSS_SOAK_STRICT",
            "PHYSICAL_THERMAL_STABILITY_STRICT",
            "OPENSIM_LIVE_LATENCY_STRICT",
            "OPENSIM_WORKLOAD_STRICT",
            "OPENSIM_WORKLOAD_LATENCY_STRICT",
            "APP_TEST_SHARD_TIMINGS_STRICT",
        )
        cases = (
            (
                "pss-soak",
                [("pss-soak", "pss_soak_baseline_candidate.json", _build_valid_pss_soak_candidate())],
                ["pss_soak"],
                ["tools/ci/pss_soak_baseline.json"],
                {"PSS_SOAK_STRICT"},
                False,
                False,
                ["check_repo_guardrails.sh: PSS_SOAK_STRICT=1"],
            ),
            (
                "thermal-stability",
                [("thermal", "thermal_stability_baseline_candidate.json", _build_valid_thermal_candidate())],
                ["thermal_stability"],
                ["tools/ci/thermal_stability_baseline.json"],
                {"THERMAL_STABILITY_STRICT"},
                False,
                False,
                ["check_repo_guardrails.sh: THERMAL_STABILITY_STRICT=1"],
            ),
            (
                "opensim-live-latency",
                [
                    (
                        "opensim-live-latency",
                        "opensim_live_latency_baseline_candidate.json",
                        _build_valid_opensim_live_latency_candidate(),
                    )
                ],
                ["opensim_live_latency"],
                ["tools/ci/opensim_live_latency_baseline.json"],
                {"OPENSIM_LIVE_LATENCY_STRICT"},
                False,
                False,
                ["check_repo_guardrails.sh: OPENSIM_LIVE_LATENCY_STRICT=1"],
            ),
            (
                "opensim-workload",
                [
                    (
                        "opensim-workload",
                        "opensim_workload_baseline_candidate.json",
                        _build_valid_opensim_workload_candidate(),
                    ),
                    (
                        "opensim-workload",
                        "opensim_workload_latency_baseline_candidate.json",
                        _build_valid_opensim_workload_latency_candidate(),
                    ),
                ],
                ["opensim_workload", "opensim_workload_latency"],
                [
                    "tools/ci/opensim_workload_baseline.json",
                    "tools/ci/opensim_workload_latency_baseline.json",
                ],
                {"OPENSIM_WORKLOAD_STRICT", "OPENSIM_WORKLOAD_LATENCY_STRICT"},
                False,
                False,
                [
                    "check_repo_guardrails.sh: OPENSIM_WORKLOAD_STRICT=1",
                    "check_repo_guardrails.sh: OPENSIM_WORKLOAD_LATENCY_STRICT=1",
                ],
            ),
            (
                "opensim-workload-latency",
                [
                    (
                        "opensim-workload",
                        "opensim_workload_latency_baseline_candidate.json",
                        _build_valid_opensim_workload_latency_candidate(),
                    )
                ],
                ["opensim_workload_latency"],
                ["tools/ci/opensim_workload_latency_baseline.json"],
                {"OPENSIM_WORKLOAD_LATENCY_STRICT"},
                False,
                False,
                ["check_repo_guardrails.sh: OPENSIM_WORKLOAD_LATENCY_STRICT=1"],
            ),
            (
                "physical-macrobenchmark",
                [
                    (
                        "physical-macrobenchmark",
                        "macrobenchmark_baseline_physical_candidate.json",
                        _build_valid_macrobenchmark_candidate(
                            physical=True,
                            workflow="Physical Device Lab (Vulkan & OpenGL ES)",
                            run_id="456789012",
                        ),
                    )
                ],
                ["physical_macrobenchmark"],
                ["tools/ci/macrobenchmark_baseline_physical.json"],
                {"PHYSICAL_MACROBENCHMARK_STRICT"},
                False,
                True,
                [
                    "check_repo_guardrails.sh: PHYSICAL_MACROBENCHMARK_STRICT=1",
                    "device_baseline_ratchet.json: physicalMacrobenchmarkFailOnNew=true (--fail-on-new)",
                ],
            ),
            (
                "physical-instrumentation",
                [
                    (
                        "physical-instrumentation",
                        "pss_soak_baseline_physical_candidate.json",
                        _build_valid_pss_soak_candidate(physical=True, run_id="456789012"),
                    ),
                    (
                        "physical-instrumentation",
                        "thermal_stability_baseline_physical_candidate.json",
                        _build_valid_thermal_candidate(physical=True, run_id="456789012"),
                    ),
                ],
                ["physical_pss_soak", "physical_thermal_stability"],
                [
                    "tools/ci/pss_soak_baseline_physical.json",
                    "tools/ci/thermal_stability_baseline_physical.json",
                ],
                {"PHYSICAL_PSS_SOAK_STRICT", "PHYSICAL_THERMAL_STABILITY_STRICT"},
                False,
                False,
                [
                    "check_repo_guardrails.sh: PHYSICAL_PSS_SOAK_STRICT=1",
                    "check_repo_guardrails.sh: PHYSICAL_THERMAL_STABILITY_STRICT=1",
                ],
            ),
        )

        for (
            scope,
            candidates,
            expected_keys,
            expected_targets,
            expected_strict_flags,
            expected_emu_fail_on_new,
            expected_phys_fail_on_new,
            expected_ratchets,
        ) in cases:
            with self.subTest(scope=scope):
                # Reset temp repo and artifacts for each isolated scope run.
                shutil.rmtree(self.root)
                shutil.rmtree(self.artifacts_dir)
                self.artifacts_dir.mkdir(parents=True)
                self.tearDown()
                self.setUp()

                for subdir, filename, payload in candidates:
                    self._write_candidate(subdir, filename, payload)

                summary_path = self.root / f"build/reports/{scope}-summary.md"
                validated, ratchets, summary = promote_device_baselines.promote_baselines(
                    repo_root=self.root,
                    scope=scope,
                    artifacts_dir=self.artifacts_dir,
                    summary_out=summary_path,
                )

                self.assertEqual([v.artifact_key for v in validated], expected_keys)
                self.assertEqual(ratchets, expected_ratchets)
                self.assertTrue(summary_path.is_file())
                self.assertIn(scope, summary)
                for target_rel in expected_targets:
                    self.assertTrue((self.root / target_rel).is_file())

                guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
                for flag in all_guardrail_flags:
                    expected_val = "1" if flag in expected_strict_flags else "0"
                    self.assertIn(f'{flag}="${{{flag}:-{expected_val}}}"', guardrails)

                ratchet_config = json.loads(
                    (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
                )
                self.assertEqual(
                    ratchet_config["emulatorMacrobenchmarkFailOnNew"],
                    expected_emu_fail_on_new,
                )
                self.assertEqual(
                    ratchet_config["physicalMacrobenchmarkFailOnNew"],
                    expected_phys_fail_on_new,
                )

    def test_promotion_workflow_requires_verified_run_identity_and_digest(self) -> None:
        workflow = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(encoding="utf-8")
        for requirement in (
            '- available',
            '- jvm',
            '- macrobenchmark',
            '- emulator-macrobenchmark',
            '- pss-soak',
            '- thermal-stability',
            '- emulator',
            '- profile',
            '- emulator-and-profile',
            '- physical-macrobenchmark',
            '- physical-instrumentation',
            '- physical-profile',
            '- physical',
            '- physical-and-profile',
            '- opensim-live-latency',
            '- opensim-workload',
            '- opensim-workload-latency',
            '- opensim',
            '- all',
            'has_verified_candidate "benchmark-baseline-refresh.yml" "benchmark-baseline-candidate-"',
            'SCOPES+=("jvm")',
            'has_verified_candidate "macrobenchmark-baseline-refresh.yml" "macrobenchmark-baseline-candidate-"',
            'SCOPES+=("emulator-macrobenchmark")',
            'has_verified_candidate "pss-soak-baseline-refresh.yml" "pss-soak-baseline-candidate-"',
            'SCOPES+=("pss-soak")',
            'has_verified_candidate "thermal-stability-baseline-refresh.yml" "thermal-stability-baseline-candidate-"',
            'SCOPES+=("thermal-stability")',
            'has_verified_candidate "baseline-profile-refresh.yml" "baseline-profile-candidate-"',
            'SCOPES+=("profile")',
            'has_verified_candidate "physical-device-lab.yml" "physical-lab-macrobenchmark-reports-"',
            'SCOPES+=("physical-macrobenchmark")',
            'has_verified_candidate "physical-device-lab.yml" "physical-lab-instrumentation-reports-"',
            'SCOPES+=("physical-instrumentation")',
            'has_verified_candidate "physical-device-lab.yml" "physical-lab-baseline-profile-candidate-"',
            'SCOPES+=("physical-profile")',
            'has_verified_candidate "opensim-live-latency-baseline-refresh.yml" "opensim-live-latency-baseline-candidate-"',
            'SCOPES+=("opensim-live-latency")',
            'has_verified_candidate "opensim-workload-baseline-refresh.yml" "opensim-workload-baseline-candidate-"',
            'SCOPES+=("opensim-workload")',
            'jvm|macrobenchmark|emulator-macrobenchmark|pss-soak|thermal-stability|emulator|profile|emulator-and-profile|physical-macrobenchmark|physical-instrumentation|physical-profile|physical|physical-and-profile|opensim-live-latency|opensim-workload|opensim-workload-latency|opensim|app-test-shard-timings|all)',
            'if [ "${SCOPE}" = "macrobenchmark" ] || [ "${SCOPE}" = "emulator-macrobenchmark" ]',
            'if [ "${SCOPE}" = "pss-soak" ]',
            'if [ "${SCOPE}" = "thermal-stability" ]',
            'if [ "${SCOPE}" = "physical-macrobenchmark" ] || [ "${SCOPE}" = "physical-instrumentation" ] || [ "${SCOPE}" = "physical-profile" ] || [ "${SCOPE}" = "physical" ] || [ "${SCOPE}" = "physical-and-profile" ] || [ "${SCOPE}" = "all" ]',
            'if [ "${SCOPE}" = "physical-profile" ] || [ "${SCOPE}" = "physical-and-profile" ]',
            'if [ "${SCOPE}" = "opensim-live-latency" ]',
            'if [ "${SCOPE}" = "opensim-workload" ]',
            '.workflow_id == $workflow_id',
            '.head_repository.full_name == $repo',
            '.head_branch == "main"',
            '.conclusion == "success"',
            '.workflow_run.head_sha == $sha',
            'sha256sum -c -',
            'tools/ci/inspect_promotion_candidate.py',
            'physical-lab-macrobenchmark-reports-',
            'physical-lab-instrumentation-reports-',
            'physical-lab-baseline-profile-candidate-',
            'tools/ci/pss_soak_baseline_physical.json',
            'tools/ci/thermal_stability_baseline_physical.json',
            'tools/ci/device_baseline_ratchet.json',
            'BRANCH="chore/promote-device-baselines-${SCOPE}"',
            'needs.resolve-scopes.result == \'success\'',
            "(needs.collect-candidates.result == 'success' || needs.collect-candidates.result == 'failure')",
            'environment: pr-automation',
            'uses: ./.github/actions/mint-pr-automation-token',
            'vars.PR_AUDIT_APP_ID || secrets.PR_AUDIT_APP_ID',
            'secrets.PR_AUDIT_APP_PRIVATE_KEY',
            'secrets.BRANCH_UPDATE_TOKEN',
            'secrets.PR_AUTOMATION_TOKEN',
            'HAS_CUSTOM_TOKEN',
            'available=false',
            'opensim_latency_run_id',
            'opensim_workload_run_id',
            'opensim-live-latency-baseline-candidate-',
            'opensim-workload-baseline-refresh.yml',
            'opensim-workload-baseline-candidate-',
            'tools/ci/opensim_live_latency_baseline.json',
            'tools/ci/opensim_workload_baseline.json',
            'tools/ci/opensim_workload_latency_baseline.json',
            'success() &&',
            '--draft',
        ):
            self.assertIn(requirement, workflow)
        self.assertNotIn('SCOPES+=("physical")', workflow)
        self.assertNotIn('git push --force', workflow)
        self.assertNotIn('gh run download', workflow)
        self.assertNotIn('workflows: write', workflow)
        self.assertNotIn('chore/promote-device-baselines-${SCOPE}-${GITHUB_RUN_ID}', workflow)
        self.assertNotIn('.github/workflows/reusable-verify.yml', workflow)
        self.assertNotIn('.github/workflows/physical-device-lab.yml', workflow)

    def test_promotion_candidate_bundle_is_scoped_to_current_run_attempt(self) -> None:
        workflow = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(encoding="utf-8")
        # A matrix scope can fail during a rerun before uploading its validated
        # bundle. The write job still executes when another scope succeeds, so
        # it must not consume an artifact retained from an earlier attempt.
        current = "name: promotion-candidates-${{ github.run_id }}-${{ github.run_attempt }}-${{ matrix.scope }}"
        legacy = "name: promotion-candidates-${{ github.run_id }}-${{ matrix.scope }}"
        self.assertEqual(workflow.count(current), 2)
        self.assertNotIn(legacy, workflow)
    def test_physical_device_lab_emits_instrumentation_candidates_without_disabling_regression_gating(self) -> None:
        pdl = (REPO_ROOT / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")
        self.assertIn(
            'if [ -n "${DEVICE_MODEL}" ] && [ -n "${DEVICE_OS_VERSION}" ]; then',
            pdl,
        )
        self.assertIn(
            'PSS_SOAK_ARGS+=(--write-baseline build/reports/physical-lab/pss_soak_baseline_physical_candidate.json)',
            pdl,
        )
        self.assertIn(
            'THERMAL_ARGS+=(--write-baseline build/reports/physical-lab/thermal_stability_baseline_physical_candidate.json)',
            pdl,
        )
        self.assertIn('PSS_SOAK_ARGS+=(--no-fail-on-regression)', pdl)
        self.assertIn('THERMAL_ARGS+=(--no-fail-on-regression)', pdl)
        self.assertNotIn(
            'PSS_SOAK_ARGS+=(--write-baseline build/reports/physical-lab/pss_soak_baseline_physical_candidate.json --no-fail-on-regression)',
            pdl,
        )
        self.assertNotIn(
            'THERMAL_ARGS+=(--write-baseline build/reports/physical-lab/thermal_stability_baseline_physical_candidate.json --no-fail-on-regression)',
            pdl,
        )

    def test_consumer_workflows_read_json_ratchet_config_with_calibrated_fallback(self) -> None:
        ratchet_config = json.loads(
            (REPO_ROOT / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")
        )
        self.assertEqual(set(ratchet_config), {
            "emulatorMacrobenchmarkFailOnNew",
            "physicalMacrobenchmarkFailOnNew",
            "physicalPssSoakFailOnNew",
            "physicalThermalStabilityFailOnNew",
        })
        self.assertTrue(all(type(value) is bool for value in ratchet_config.values()))

        reusable = (REPO_ROOT / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8")
        self.assertIn('tools/ci/device_baseline_ratchet.json', reusable)
        self.assertIn('emulatorMacrobenchmarkFailOnNew', reusable)
        self.assertIn('benchmarksSha256', reusable)
        self.assertIn('FAIL_ON_NEW_ARGS+=(--fail-on-new-renderer-traces)', reusable)
        self.assertNotIn("EMULATOR_MACROBENCHMARK_FAIL_ON_NEW: '0'", reusable)

        pdl = (REPO_ROOT / ".github/workflows/physical-device-lab.yml").read_text(encoding="utf-8")
        self.assertIn('tools/ci/device_baseline_ratchet.json', pdl)
        self.assertIn('physicalMacrobenchmarkFailOnNew', pdl)
        self.assertIn('benchmarksSha256', pdl)
        self.assertIn('BENCHMARK_ARGS+=(--fail-on-new-renderer-traces)', pdl)
        self.assertNotIn("PHYSICAL_MACROBENCHMARK_FAIL_ON_NEW: '0'", pdl)

    def test_decoupled_staged_promotion_locks_emulator_and_profile_before_physical(self) -> None:
        ratchet_script = REPO_ROOT / "tools/ci/device_baseline_ratchet.py"
        ratchet_json = self.root / "tools/ci/device_baseline_ratchet.json"
        emu_baseline = self.root / "tools/ci/macrobenchmark_baseline.json"
        phys_baseline = self.root / "tools/ci/macrobenchmark_baseline_physical.json"

        # Before promotion, both lanes return 0 from device_baseline_ratchet.py.
        for baseline_file, key in (
            (emu_baseline, "emulatorMacrobenchmarkFailOnNew"),
            (phys_baseline, "physicalMacrobenchmarkFailOnNew"),
        ):
            proc = subprocess.run(
                [sys.executable, str(ratchet_script), str(ratchet_json), str(baseline_file), key],
                capture_output=True, text=True, check=True,
            )
            self.assertEqual(proc.stdout.strip(), "0")

        # Stage 1: Promote emulator-macrobenchmark and profile independently of physical lab.
        self._write_candidate(
            "macrobenchmark",
            "macrobenchmark_baseline_candidate.json",
            _build_valid_macrobenchmark_candidate(physical=False),
        )
        self._write_candidate("profile", "baseline-prof.txt", _build_valid_baseline_profile_text())
        self._write_candidate("profile", "startup-prof.txt", _build_valid_startup_profile_text())

        promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="emulator-macrobenchmark",
            artifacts_dir=self.artifacts_dir,
        )
        promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="profile",
            artifacts_dir=self.artifacts_dir,
        )

        emu_after_stage1 = subprocess.run(
            [sys.executable, str(ratchet_script), str(ratchet_json), str(emu_baseline), "emulatorMacrobenchmarkFailOnNew"],
            capture_output=True, text=True, check=True,
        )
        phys_after_stage1 = subprocess.run(
            [sys.executable, str(ratchet_script), str(ratchet_json), str(phys_baseline), "physicalMacrobenchmarkFailOnNew"],
            capture_output=True, text=True, check=True,
        )
        self.assertEqual(emu_after_stage1.stdout.strip(), "1")
        self.assertEqual(phys_after_stage1.stdout.strip(), "0")

        guardrails_stage1 = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-1}"', guardrails_stage1)
        self.assertIn('STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-1}"', guardrails_stage1)
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-0}"', guardrails_stage1)

        # Stage 2: Promote physical-macrobenchmark independently; now physical lane locks to 1 as well.
        self._write_candidate(
            "physical-macrobenchmark",
            "macrobenchmark_baseline_physical_candidate.json",
            _build_valid_macrobenchmark_candidate(physical=True),
        )
        promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="physical-macrobenchmark",
            artifacts_dir=self.artifacts_dir,
        )
        phys_after_stage2 = subprocess.run(
            [sys.executable, str(ratchet_script), str(ratchet_json), str(phys_baseline), "physicalMacrobenchmarkFailOnNew"],
            capture_output=True, text=True, check=True,
        )
        self.assertEqual(phys_after_stage2.stdout.strip(), "1")
        guardrails_stage2 = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        self.assertIn('PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-1}"', guardrails_stage2)

    def test_physical_pss_soak_rejects_duplicate_emulator_backends_and_preserves_ratchets(self) -> None:
        self._populate_all_valid_candidates()
        emulator_pss = json.loads(
            (self.root / "tools/ci/pss_soak_baseline.json").read_text(encoding="utf-8")
        )
        dup_candidate = _build_valid_pss_soak_candidate(physical=True)
        dup_candidate["backends"] = copy.deepcopy(emulator_pss["backends"])
        self._write_candidate(
            "physical-instrumentation",
            "pss_soak_baseline_physical_candidate.json",
            dup_candidate,
        )

        original_guardrails = (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8")
        original_ratchet_json = (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8")

        with self.assertRaisesRegex(
            promote_device_baselines.PromotionValidationError,
            "duplicates",
        ):
            promote_device_baselines.promote_baselines(
                repo_root=self.root,
                scope="physical",
                artifacts_dir=self.artifacts_dir,
            )

        self.assertEqual(
            (self.root / "tools/ci/check_repo_guardrails.sh").read_text(encoding="utf-8"),
            original_guardrails,
        )
        self.assertEqual(
            (self.root / "tools/ci/device_baseline_ratchet.json").read_text(encoding="utf-8"),
            original_ratchet_json,
        )

        # Once distinct hardware PSS metrics are provided, physical promotion succeeds and flips ratchets.
        distinct_candidate = _build_valid_pss_soak_candidate(physical=True)
        self._write_candidate(
            "physical-instrumentation",
            "pss_soak_baseline_physical_candidate.json",
            distinct_candidate,
        )
        _, ratchets, _ = promote_device_baselines.promote_baselines(
            repo_root=self.root,
            scope="physical",
            artifacts_dir=self.artifacts_dir,
        )
        self.assertIn("check_repo_guardrails.sh: PHYSICAL_PSS_SOAK_STRICT=1", ratchets)
        self.assertIn(
            "device_baseline_ratchet.json: physicalMacrobenchmarkFailOnNew=true (--fail-on-new)",
            ratchets,
        )

    def test_cli_returns_nonzero_when_candidate_missing(self) -> None:
        rc = promote_device_baselines.main(
            [
                "--repo-root",
                str(self.root),
                "--scope",
                "physical",
                "--artifacts-dir",
                str(self.artifacts_dir),
            ]
        )
        self.assertEqual(rc, 1)


def _extract_resolve_scopes_script() -> str:
    """Extract the bash script from the resolve-scopes step in promote-device-baselines.yml."""
    workflow_text = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(
        encoding="utf-8"
    )
    lines = workflow_text.splitlines()
    in_step = False
    run_indent: int | None = None
    script_lines: list[str] = []
    for line in lines:
        if not in_step:
            if line.strip() == "id: resolve-scopes":
                in_step = True
            continue
        if run_indent is None:
            if line.strip() == "run: |":
                run_indent = len(line) - len(line.lstrip(" "))
            continue
        if line.strip() == "":
            script_lines.append("")
            continue
        current_indent = len(line) - len(line.lstrip(" "))
        if current_indent <= run_indent:
            break
        script_lines.append(line)
    if not script_lines:
        raise AssertionError("Could not extract resolve-scopes run script from workflow")
    return textwrap.dedent("\n".join(script_lines)) + "\n"


_FAKE_GH_SCRIPT = """#!/usr/bin/env python3
import json
import os
import sys

with open(os.environ["FAKE_GH_STATE"], encoding="utf-8") as handle:
    state = json.load(handle)

args = sys.argv[1:]
if len(args) >= 2 and args[0] == "run" and args[1] == "list":
    workflow = args[args.index("--workflow") + 1]
    run_id = state.get("latest_run_by_workflow", {}).get(workflow, "")
    print(str(run_id) if run_id else "")
    sys.exit(0)

if args and args[0] == "api":
    endpoint = None
    jq_expr = None
    idx = 1
    while idx < len(args):
        token = args[idx]
        if token == "--paginate":
            idx += 1
        elif token == "--jq":
            jq_expr = args[idx + 1]
            idx += 2
        elif token.startswith("-"):
            idx += 2
        else:
            endpoint = token
            idx += 1
    if endpoint is None:
        sys.exit(2)
    if "/actions/runs/" in endpoint and endpoint.endswith("/artifacts?per_page=100"):
        run_id = endpoint.split("/actions/runs/")[1].split("/")[0]
        payload = {"artifacts": state.get("artifacts_by_run", {}).get(run_id, [])}
        print(json.dumps(payload))
        sys.exit(0)
    if "/actions/runs/" in endpoint:
        run_id = endpoint.split("/actions/runs/")[1]
        payload = state.get("runs", {}).get(run_id)
        if payload is None:
            sys.exit(1)
        print(json.dumps(payload))
        sys.exit(0)
    if "/actions/workflows/" in endpoint:
        workflow_file = endpoint.split("/actions/workflows/")[1]
        wf_id = state.get("workflow_ids", {}).get(workflow_file)
        if wf_id is None:
            sys.exit(1)
        print(json.dumps({"id": wf_id}))
        sys.exit(0)
    if "/compare/" in endpoint:
        spec = endpoint.split("/compare/")[1]
        status = state.get("compare_status", {}).get(spec, "ahead")
        if jq_expr == ".status":
            print(status)
        else:
            print(json.dumps({"status": status}))
        sys.exit(0)

sys.stderr.write(f"Unsupported fake gh invocation: {args}\\n")
sys.exit(2)
"""


class ResolveScopesWorkflowBehaviorTest(unittest.TestCase):
    """Behavioral tests executing the resolve-scopes bash/jq step with a stubbed gh CLI."""

    REPO = "Kaleaon/Linkpoint-Android"
    GITHUB_SHA = "b2c3d4e5f60718293a4b5c6d7e8f901234567890"
    VALID_DIGEST = "sha256:" + ("a" * 64)

    WORKFLOW_ARTIFACTS: tuple[tuple[str, str, str], ...] = (
        ("jvm", "benchmark-baseline-refresh.yml", "benchmark-baseline-candidate-"),
        ("emulator-macrobenchmark", "macrobenchmark-baseline-refresh.yml", "macrobenchmark-baseline-candidate-"),
        ("pss-soak", "pss-soak-baseline-refresh.yml", "pss-soak-baseline-candidate-"),
        ("thermal-stability", "thermal-stability-baseline-refresh.yml", "thermal-stability-baseline-candidate-"),
        ("profile", "baseline-profile-refresh.yml", "baseline-profile-candidate-"),
        ("physical-macrobenchmark", "physical-device-lab.yml", "physical-lab-macrobenchmark-reports-"),
        ("physical-instrumentation", "physical-device-lab.yml", "physical-lab-instrumentation-reports-"),
        ("physical-profile", "physical-device-lab.yml", "physical-lab-baseline-profile-candidate-"),
        ("opensim-live-latency", "opensim-live-latency-baseline-refresh.yml", "opensim-live-latency-baseline-candidate-"),
        ("opensim-workload", "opensim-workload-baseline-refresh.yml", "opensim-workload-baseline-candidate-"),
        ("app-test-shard-timings", "ci.yml", "app-unit-tests-shard-timings-"),
    )

    WORKFLOW_DISPLAY_NAMES: dict[str, str] = {
        "benchmark-baseline-refresh.yml": "Benchmark Baseline Refresh",
        "macrobenchmark-baseline-refresh.yml": "Macrobenchmark Baseline Refresh",
        "pss-soak-baseline-refresh.yml": "PSS Soak Baseline Refresh",
        "thermal-stability-baseline-refresh.yml": "Thermal Stability Baseline Refresh",
        "baseline-profile-refresh.yml": "Baseline Profile Refresh",
        "physical-device-lab.yml": "Physical Device Lab (Vulkan & OpenGL ES)",
        "opensim-live-latency-baseline-refresh.yml": "OpenSim Live Latency Baseline Refresh",
        "opensim-workload-baseline-refresh.yml": "OpenSim Workload Baseline Refresh",
        "ci.yml": "CI",
    }

    def setUp(self) -> None:
        if shutil.which("bash") is None or shutil.which("jq") is None or shutil.which("sha256sum") is None:
            self.skipTest("bash, jq, and sha256sum are required for resolve-scopes behavioral tests")
        self.tmpdir = Path(tempfile.mkdtemp(prefix="resolve-scopes-test-"))
        self.bin_dir = self.tmpdir / "bin"
        self.bin_dir.mkdir()
        self.fake_gh = self.bin_dir / "gh"
        self.fake_gh.write_text(_FAKE_GH_WITH_ZIP_SCRIPT, encoding="utf-8")
        self.fake_gh.chmod(self.fake_gh.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        self.script_path = self.tmpdir / "resolve_scopes.sh"
        self.script_path.write_text(_extract_resolve_scopes_script(), encoding="utf-8")

    def tearDown(self) -> None:
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    @staticmethod
    def _default_candidate_files(
        scope: str,
        *,
        workflow_name: str,
        run_id: str,
        head_sha: str,
    ) -> dict[str, bytes]:
        if scope == "jvm":
            doc = _build_valid_jvm_benchmark_candidate(workflow=workflow_name, run_id=run_id)
            doc["commit"]["sha"] = head_sha
            return {"benchmark_baseline_candidate.json": json.dumps(doc).encode("utf-8")}
        if scope == "emulator-macrobenchmark":
            doc = _build_valid_macrobenchmark_candidate(physical=False, workflow=workflow_name, run_id=run_id)
            doc["commit"]["sha"] = head_sha
            return {"macrobenchmark_baseline_candidate.json": json.dumps(doc).encode("utf-8")}
        if scope == "pss-soak":
            doc = _build_valid_pss_soak_candidate(physical=False, workflow=workflow_name, run_id=run_id)
            doc["provenance"]["commitSha"] = head_sha
            return {"pss_soak_baseline_candidate.json": json.dumps(doc).encode("utf-8")}
        if scope == "thermal-stability":
            doc = _build_valid_thermal_candidate(physical=False, workflow=workflow_name, run_id=run_id)
            doc["provenance"]["commitSha"] = head_sha
            return {"thermal_stability_baseline_candidate.json": json.dumps(doc).encode("utf-8")}
        if scope in ("profile", "physical-profile"):
            return {
                "baseline-prof.txt": _build_valid_baseline_profile_text().encode("utf-8"),
                "startup-prof.txt": _build_valid_startup_profile_text().encode("utf-8"),
            }
        if scope == "physical-macrobenchmark":
            doc = _build_valid_macrobenchmark_candidate(physical=True, workflow=workflow_name, run_id=run_id)
            doc["commit"]["sha"] = head_sha
            return {"macrobenchmark_baseline_physical_candidate.json": json.dumps(doc).encode("utf-8")}
        if scope == "physical-instrumentation":
            pss_doc = _build_valid_pss_soak_candidate(physical=True, workflow=workflow_name, run_id=run_id)
            pss_doc["provenance"]["commitSha"] = head_sha
            thermal_doc = _build_valid_thermal_candidate(physical=True, workflow=workflow_name, run_id=run_id)
            thermal_doc["provenance"]["commitSha"] = head_sha
            return {
                "pss_soak_baseline_physical_candidate.json": json.dumps(pss_doc).encode("utf-8"),
                "thermal_stability_baseline_physical_candidate.json": json.dumps(thermal_doc).encode("utf-8"),
            }
        if scope == "opensim-live-latency":
            doc = _build_valid_opensim_live_latency_candidate(workflow=workflow_name, run_id=run_id)
            doc["commit"]["sha"] = head_sha
            return {"opensim_live_latency_baseline_candidate.json": json.dumps(doc).encode("utf-8")}
        if scope == "opensim-workload":
            doc = _build_valid_opensim_workload_candidate(workflow=workflow_name, run_id=run_id)
            doc["commit"]["sha"] = head_sha
            latency_doc = _build_valid_opensim_workload_latency_candidate(
                workflow=workflow_name, run_id=run_id
            )
            latency_doc["commit"]["sha"] = head_sha
            return {
                "opensim_workload_baseline_candidate.json": json.dumps(doc).encode("utf-8"),
                "opensim_workload_latency_baseline_candidate.json": json.dumps(latency_doc).encode("utf-8"),
            }
        raise ValueError(f"Unsupported scope for default candidate zip: {scope}")

    def _build_state(
        self,
        *,
        enabled_scopes: set[str],
        run_overrides: dict[str, dict] | None = None,
        artifact_overrides: dict[str, dict] | None = None,
        candidate_overrides: dict[str, dict[str, bytes]] | None = None,
        run_id_overrides: dict[str, str] | None = None,
        compare_status: dict[str, str] | None = None,
    ) -> dict:
        import base64

        run_overrides = run_overrides or {}
        artifact_overrides = artifact_overrides or {}
        candidate_overrides = candidate_overrides or {}
        run_id_overrides = run_id_overrides or {}
        workflow_ids: dict[str, int] = {}
        latest_run_by_workflow: dict[str, str] = {}
        runs: dict[str, dict] = {}
        artifacts_by_run: dict[str, list[dict]] = {}
        artifact_zips_b64: dict[str, str] = {}

        next_wf_id = 100
        next_run_id = 1000
        next_artifact_id = 5000
        workflow_run_ids: dict[str, str] = {}

        for scope, workflow_file, artifact_prefix in self.WORKFLOW_ARTIFACTS:
            if workflow_file not in workflow_ids:
                next_wf_id += 1
                workflow_ids[workflow_file] = next_wf_id
            if scope not in enabled_scopes:
                continue
            if workflow_file not in workflow_run_ids:
                if workflow_file in run_id_overrides:
                    run_id = str(run_id_overrides[workflow_file])
                else:
                    next_run_id += 1
                    run_id = str(next_run_id)
                workflow_run_ids[workflow_file] = run_id
                latest_run_by_workflow[workflow_file] = run_id
                run_record = {
                    "id": int(run_id),
                    "workflow_id": workflow_ids[workflow_file],
                    "name": self.WORKFLOW_DISPLAY_NAMES[workflow_file],
                    "path": f".github/workflows/{workflow_file}",
                    "repository": {"full_name": self.REPO},
                    "head_repository": {"full_name": self.REPO},
                    "head_branch": "main",
                    "status": "completed",
                    "conclusion": "success",
                    "event": "push" if workflow_file == "ci.yml" else "schedule",
                    "head_sha": VALID_COMMIT_SHA,
                    "run_attempt": 1,
                }
                if workflow_file in run_overrides:
                    run_record.update(run_overrides[workflow_file])
                runs[run_id] = run_record
                artifacts_by_run[run_id] = []

            run_id = workflow_run_ids[workflow_file]
            run_record = runs[run_id]
            if scope == "app-test-shard-timings":
                for shard_idx in range(4):
                    next_artifact_id += 1
                    artifact_record = {
                        "id": next_artifact_id,
                        "name": f"{artifact_prefix}{shard_idx}-of-4-{run_record['run_attempt']}",
                        "expired": False,
                        "digest": self.VALID_DIGEST,
                        "workflow_run": {
                            "id": int(run_id),
                            "head_sha": run_record["head_sha"],
                        },
                    }
                    if scope in artifact_overrides:
                        artifact_record.update(artifact_overrides[scope])
                    artifacts_by_run[run_id].append(artifact_record)
            else:
                next_artifact_id += 1
                files = candidate_overrides.get(scope)
                if files is None:
                    files = self._default_candidate_files(
                        scope,
                        workflow_name=str(run_record["name"]),
                        run_id=run_id,
                        head_sha=str(run_record["head_sha"]),
                    )
                zip_bytes, zip_sha = _make_zip_bytes(files)
                artifact_zips_b64[str(next_artifact_id)] = base64.b64encode(zip_bytes).decode("ascii")
                artifact_record = {
                    "id": next_artifact_id,
                    "name": f"{artifact_prefix}{run_record['run_attempt']}",
                    "expired": False,
                    "digest": f"sha256:{zip_sha}",
                    "workflow_run": {
                        "id": int(run_id),
                        "head_sha": run_record["head_sha"],
                    },
                }
                if scope in artifact_overrides:
                    artifact_record.update(artifact_overrides[scope])
                artifacts_by_run[run_id].append(artifact_record)

        return {
            "workflow_ids": workflow_ids,
            "latest_run_by_workflow": latest_run_by_workflow,
            "runs": runs,
            "artifacts_by_run": artifacts_by_run,
            "artifact_zips_b64": artifact_zips_b64,
            "compare_status": compare_status or {},
        }

    def _run_resolve_scopes(
        self,
        *,
        state: dict,
        event_name: str = "schedule",
        input_scope: str = "emulator-and-profile",
    ) -> tuple[subprocess.CompletedProcess[str], dict[str, str], str]:
        state_file = self.tmpdir / "state.json"
        output_file = self.tmpdir / "github_output.txt"
        summary_file = self.tmpdir / "github_summary.txt"
        state_file.write_text(json.dumps(state), encoding="utf-8")
        output_file.write_text("", encoding="utf-8")
        summary_file.write_text("", encoding="utf-8")

        env = os.environ.copy()
        env.update(
            {
                "PATH": f"{self.bin_dir}:{env.get('PATH', '')}",
                "FAKE_GH_STATE": str(state_file),
                "GH_TOKEN": "fake-token",
                "REPO": self.REPO,
                "EVENT_NAME": event_name,
                "INPUT_SCOPE": input_scope,
                "GITHUB_SHA": self.GITHUB_SHA,
                "GITHUB_OUTPUT": str(output_file),
                "GITHUB_STEP_SUMMARY": str(summary_file),
            }
        )
        proc = subprocess.run(
            ["bash", str(self.script_path)],
            cwd=str(REPO_ROOT),
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        outputs: dict[str, str] = {}
        for line in output_file.read_text(encoding="utf-8").splitlines():
            if "=" in line:
                key, value = line.split("=", 1)
                outputs[key] = value
        summary = summary_file.read_text(encoding="utf-8")
        return proc, outputs, summary

    def test_schedule_enqueues_all_verified_calibration_scopes(self) -> None:
        all_scopes = {scope for scope, _, _ in self.WORKFLOW_ARTIFACTS}
        state = self._build_state(enabled_scopes=all_scopes)

        proc, outputs, summary = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(
            json.loads(outputs["scopes"]),
            [scope for scope, _, _ in self.WORKFLOW_ARTIFACTS],
        )
        self.assertNotIn("::notice::Skipping scheduled", proc.stdout)
        self.assertEqual(summary, "")

    def test_schedule_partial_availability_promotes_ready_scopes_without_blocking(self) -> None:
        ready_scopes = {
            "jvm",
            "emulator-macrobenchmark",
            "profile",
            "physical-macrobenchmark",
            "opensim-workload",
        }
        state = self._build_state(enabled_scopes=ready_scopes)

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(
            json.loads(outputs["scopes"]),
            [
                "jvm",
                "emulator-macrobenchmark",
                "profile",
                "physical-macrobenchmark",
                "opensim-workload",
            ],
        )
        for skipped in (
            "pss-soak",
            "thermal-stability",
            "physical-instrumentation",
            "physical-profile",
            "opensim-live-latency",
        ):
            self.assertIn(f"::notice::Skipping scheduled '{skipped}' promotion", proc.stdout)

    def test_schedule_zero_verified_artifacts_sets_has_scopes_false_and_writes_summary(self) -> None:
        state = self._build_state(enabled_scopes=set())

        proc, outputs, summary = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "false")
        self.assertEqual(json.loads(outputs["scopes"]), [])
        self.assertIn(
            "No verified candidate artifacts found on main for scheduled promotion.",
            summary,
        )

    def test_schedule_rejects_unverified_provenance_without_blocking_other_scopes(self) -> None:
        non_ancestor_sha = "c3d4e5f60718293a4b5c6d7e8f90123456789012"
        state = self._build_state(
            enabled_scopes={
                "jvm",
                "emulator-macrobenchmark",
                "pss-soak",
                "thermal-stability",
                "profile",
            },
            run_overrides={
                "pss-soak-baseline-refresh.yml": {"head_branch": "feature-branch"},
                "thermal-stability-baseline-refresh.yml": {"head_sha": non_ancestor_sha},
            },
            artifact_overrides={
                "emulator-macrobenchmark": {"expired": True},
                "profile": {"digest": "md5:not-a-sha256"},
            },
            compare_status={
                f"{non_ancestor_sha}...{self.GITHUB_SHA}": "diverged",
            },
        )

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(json.loads(outputs["scopes"]), ["jvm"])
        for rejected in ("emulator-macrobenchmark", "pss-soak", "thermal-stability", "profile"):
            self.assertIn(f"::notice::Skipping scheduled '{rejected}' promotion", proc.stdout)

    def test_workflow_dispatch_available_mode_promotes_ready_scopes_independently(self) -> None:
        ready_scopes = {"emulator-macrobenchmark", "profile"}
        state = self._build_state(enabled_scopes=ready_scopes)

        proc, outputs, _ = self._run_resolve_scopes(
            state=state,
            event_name="workflow_dispatch",
            input_scope="available",
        )

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(
            json.loads(outputs["scopes"]),
            ["emulator-macrobenchmark", "profile"],
        )
        for skipped in ("jvm", "pss-soak", "thermal-stability", "physical-macrobenchmark"):
            self.assertIn(f"::notice::Skipping available '{skipped}' promotion", proc.stdout)

    def test_workflow_dispatch_available_mode_zero_verified_artifacts(self) -> None:
        state = self._build_state(enabled_scopes=set())

        proc, outputs, summary = self._run_resolve_scopes(
            state=state,
            event_name="workflow_dispatch",
            input_scope="available",
        )

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "false")
        self.assertEqual(json.loads(outputs["scopes"]), [])
        self.assertIn(
            "No verified candidate artifacts found on main for available promotion.",
            summary,
        )

    def test_workflow_dispatch_accepts_valid_scope_and_rejects_invalid_scope(self) -> None:
        state = self._build_state(enabled_scopes=set())

        for valid_scope in ("opensim", "macrobenchmark", "physical-profile", "physical-and-profile"):
            proc_ok, outputs_ok, _ = self._run_resolve_scopes(
                state=state,
                event_name="workflow_dispatch",
                input_scope=valid_scope,
            )
            self.assertEqual(proc_ok.returncode, 0, msg=proc_ok.stderr)
            self.assertEqual(outputs_ok["has_scopes"], "true")
            self.assertEqual(json.loads(outputs_ok["scopes"]), [valid_scope])

        proc_bad, _, _ = self._run_resolve_scopes(
            state=state,
            event_name="workflow_dispatch",
            input_scope="unknown-scope",
        )
        self.assertNotEqual(proc_bad.returncode, 0)
        self.assertIn("::error::Invalid promotion scope 'unknown-scope'.", proc_bad.stdout)

    def test_schedule_falls_back_to_verified_shard_timings_refresh_when_ci_unavailable(self) -> None:
        import base64

        state = self._build_state(enabled_scopes=set())
        refresh_wf = "app-test-shard-timings-refresh.yml"
        refresh_run_id = "2050"
        refresh_wf_name = "App Test Shard Timings Refresh"
        artifact_id = 9250
        candidate_doc = {
            "schemaVersion": 1,
            "source": "App Test Shard Timings Refresh (4-Shard Full Replace)",
            "provenance": {
                "workflow": refresh_wf_name,
                "runId": refresh_run_id,
                "commitSha": VALID_COMMIT_SHA,
                "shardCount": 4,
            },
            "classCount": 1,
            "totalSeconds": 1.25,
            "classTimingsSeconds": {"app/linkpoint/viewer/ExampleTest": 1.25},
        }
        zip_bytes, zip_sha = _make_zip_bytes(
            {"app_test_shard_timings.json": json.dumps(candidate_doc).encode("utf-8")}
        )
        state["workflow_ids"][refresh_wf] = 250
        state["latest_run_by_workflow"][refresh_wf] = refresh_run_id
        state["runs"][refresh_run_id] = {
            "id": int(refresh_run_id),
            "workflow_id": 250,
            "name": refresh_wf_name,
            "path": f".github/workflows/{refresh_wf}",
            "repository": {"full_name": self.REPO},
            "head_repository": {"full_name": self.REPO},
            "head_branch": "main",
            "status": "completed",
            "conclusion": "success",
            "event": "workflow_dispatch",
            "head_sha": VALID_COMMIT_SHA,
            "run_attempt": 1,
        }
        state["artifacts_by_run"][refresh_run_id] = [
            {
                "id": artifact_id,
                "name": "app-test-shard-timings-candidate-1",
                "expired": False,
                "digest": f"sha256:{zip_sha}",
                "workflow_run": {
                    "id": int(refresh_run_id),
                    "head_sha": VALID_COMMIT_SHA,
                },
            }
        ]
        state["artifact_zips_b64"][str(artifact_id)] = base64.b64encode(zip_bytes).decode("ascii")

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(json.loads(outputs["scopes"]), ["app-test-shard-timings"])

    def test_schedule_rejects_unverified_shard_timings_refresh_fallback(self) -> None:
        non_ancestor_sha = "c3d4e5f60718293a4b5c6d7e8f90123456789012"
        state = self._build_state(
            enabled_scopes=set(),
            compare_status={f"{non_ancestor_sha}...{self.GITHUB_SHA}": "diverged"},
        )
        refresh_wf = "app-test-shard-timings-refresh.yml"
        refresh_run_id = "2051"
        state["workflow_ids"][refresh_wf] = 251
        state["latest_run_by_workflow"][refresh_wf] = refresh_run_id
        state["runs"][refresh_run_id] = {
            "id": int(refresh_run_id),
            "workflow_id": 251,
            "name": "App Test Shard Timings Refresh",
            "path": f".github/workflows/{refresh_wf}",
            "repository": {"full_name": self.REPO},
            "head_repository": {"full_name": self.REPO},
            "head_branch": "main",
            "status": "completed",
            "conclusion": "success",
            "event": "workflow_dispatch",
            "head_sha": non_ancestor_sha,
            "run_attempt": 1,
        }
        state["artifacts_by_run"][refresh_run_id] = [
            {
                "id": 9251,
                "name": "app-test-shard-timings-candidate-1",
                "expired": False,
                "digest": self.VALID_DIGEST,
                "workflow_run": {
                    "id": int(refresh_run_id),
                    "head_sha": non_ancestor_sha,
                },
            }
        ]

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "false")
        self.assertEqual(json.loads(outputs["scopes"]), [])
        self.assertIn("::notice::Skipping scheduled 'app-test-shard-timings' promotion", proc.stdout)

    def test_schedule_accepts_completed_failure_ci_run_with_all_four_verified_shard_artifacts(self) -> None:
        state = self._build_state(
            enabled_scopes={"app-test-shard-timings"},
            run_overrides={"ci.yml": {"conclusion": "failure"}},
        )

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(json.loads(outputs["scopes"]), ["app-test-shard-timings"])

    def test_schedule_rejects_cancelled_ci_run_for_shard_timings(self) -> None:
        state = self._build_state(
            enabled_scopes={"app-test-shard-timings"},
            run_overrides={"ci.yml": {"conclusion": "cancelled"}},
        )

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "false")
        self.assertEqual(json.loads(outputs["scopes"]), [])

    def test_schedule_accepts_completed_failure_shard_timings_refresh_fallback(self) -> None:
        import base64

        state = self._build_state(enabled_scopes=set())
        refresh_wf = "app-test-shard-timings-refresh.yml"
        refresh_run_id = "2052"
        refresh_wf_name = "App Test Shard Timings Refresh"
        artifact_id = 9252
        candidate_doc = {
            "schemaVersion": 1,
            "source": "App Test Shard Timings Refresh (4-Shard Full Replace)",
            "provenance": {
                "workflow": refresh_wf_name,
                "runId": refresh_run_id,
                "commitSha": VALID_COMMIT_SHA,
                "shardCount": 4,
            },
            "classCount": 1,
            "totalSeconds": 1.25,
            "classTimingsSeconds": {"app/linkpoint/viewer/ExampleTest": 1.25},
        }
        zip_bytes, zip_sha = _make_zip_bytes(
            {"app_test_shard_timings.json": json.dumps(candidate_doc).encode("utf-8")}
        )
        state["workflow_ids"][refresh_wf] = 252
        state["latest_run_by_workflow"][refresh_wf] = refresh_run_id
        state["runs"][refresh_run_id] = {
            "id": int(refresh_run_id),
            "workflow_id": 252,
            "name": refresh_wf_name,
            "path": f".github/workflows/{refresh_wf}",
            "repository": {"full_name": self.REPO},
            "head_repository": {"full_name": self.REPO},
            "head_branch": "main",
            "status": "completed",
            "conclusion": "failure",
            "event": "schedule",
            "head_sha": VALID_COMMIT_SHA,
            "run_attempt": 1,
        }
        state["artifacts_by_run"][refresh_run_id] = [
            {
                "id": artifact_id,
                "name": "app-test-shard-timings-candidate-1",
                "expired": False,
                "digest": f"sha256:{zip_sha}",
                "workflow_run": {
                    "id": int(refresh_run_id),
                    "head_sha": VALID_COMMIT_SHA,
                },
            }
        ]
        state["artifact_zips_b64"][str(artifact_id)] = base64.b64encode(zip_bytes).decode("ascii")

        proc, outputs, _ = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(json.loads(outputs["scopes"]), ["app-test-shard-timings"])

    def test_schedule_and_available_skip_legacy_pre_provenance_jvm_run_without_blocking_healthy_scopes(
        self,
    ) -> None:
        legacy_jvm = _build_valid_jvm_benchmark_candidate(
            workflow="Benchmark Baseline Refresh",
            run_id="50441065286",
        )
        # Simulate pre-provenance run 50441065286 lacking commit.runId and commit.workflow.
        legacy_jvm["commit"].pop("runId", None)
        legacy_jvm["commit"].pop("workflow", None)

        state = self._build_state(
            enabled_scopes={"jvm", "opensim-live-latency"},
            run_id_overrides={
                "benchmark-baseline-refresh.yml": "50441065286",
                "opensim-live-latency-baseline-refresh.yml": "52238761901",
            },
            candidate_overrides={
                "jvm": {"benchmark_baseline_candidate.json": json.dumps(legacy_jvm).encode("utf-8")},
            },
        )

        for event_name, input_scope, mode_label in (
            ("schedule", "emulator-and-profile", "scheduled"),
            ("workflow_dispatch", "available", "available"),
        ):
            with self.subTest(event_name=event_name, input_scope=input_scope):
                proc, outputs, summary = self._run_resolve_scopes(
                    state=state,
                    event_name=event_name,
                    input_scope=input_scope,
                )
                self.assertEqual(proc.returncode, 0, msg=proc.stderr)
                self.assertEqual(outputs["has_scopes"], "true")
                self.assertEqual(json.loads(outputs["scopes"]), ["opensim-live-latency"])
                self.assertIn(
                    f"::notice::Skipping {mode_label} 'jvm' promotion: legacy pre-provenance metadata in run 50441065286",
                    proc.stdout,
                )
                self.assertIn("commit.runId", proc.stdout)
                self.assertIn("commit.workflow", proc.stdout)
                self.assertIn("50441065286", summary)
                self.assertIn("legacy pre-provenance metadata", summary)
                self.assertIn("commit.runId, commit.workflow", summary)

    def test_schedule_skips_mismatched_embedded_provenance_without_blocking_other_scopes(self) -> None:
        mismatched_pss = _build_valid_pss_soak_candidate(
            physical=False,
            workflow="Wrong Workflow Name",
            run_id="999999999",
        )
        state = self._build_state(
            enabled_scopes={"pss-soak", "opensim-workload"},
            candidate_overrides={
                "pss-soak": {"pss_soak_baseline_candidate.json": json.dumps(mismatched_pss).encode("utf-8")},
            },
        )

        proc, outputs, summary = self._run_resolve_scopes(state=state, event_name="schedule")

        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(outputs["has_scopes"], "true")
        self.assertEqual(json.loads(outputs["scopes"]), ["opensim-workload"])
        self.assertIn("::notice::Skipping scheduled 'pss-soak' promotion:", proc.stdout)
        self.assertIn("Candidate provenance does not match verified run", proc.stdout)
        self.assertIn("provenance.runId", summary)
        self.assertIn("provenance.workflow", summary)


def _extract_workflow_step_script(step_name: str) -> str:
    """Extract the bash run script for a named step in promote-device-baselines.yml."""
    workflow_text = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(
        encoding="utf-8"
    )
    lines = workflow_text.splitlines()
    in_step = False
    run_indent: int | None = None
    script_lines: list[str] = []
    for line in lines:
        if not in_step:
            if line.strip() == f"- name: {step_name}":
                in_step = True
            continue
        if run_indent is None:
            if line.strip() == "run: |":
                run_indent = len(line) - len(line.lstrip(" "))
            continue
        if line.strip() == "":
            script_lines.append("")
            continue
        current_indent = len(line) - len(line.lstrip(" "))
        if current_indent <= run_indent:
            break
        script_lines.append(line)
    if not script_lines:
        raise AssertionError(f"Could not extract run script for step {step_name!r}")
    return textwrap.dedent("\n".join(script_lines)) + "\n"


_FAKE_GH_WITH_ZIP_SCRIPT = """#!/usr/bin/env python3
import base64
import json
import os
import sys

with open(os.environ["FAKE_GH_STATE"], encoding="utf-8") as handle:
    state = json.load(handle)

args = sys.argv[1:]
if len(args) >= 2 and args[0] == "run" and args[1] == "list":
    workflow = args[args.index("--workflow") + 1]
    run_id = state.get("latest_run_by_workflow", {}).get(workflow, "")
    print(str(run_id) if run_id else "")
    sys.exit(0)

if args and args[0] == "api":
    endpoint = None
    jq_expr = None
    idx = 1
    while idx < len(args):
        token = args[idx]
        if token == "--paginate":
            idx += 1
        elif token == "--jq":
            jq_expr = args[idx + 1]
            idx += 2
        elif token.startswith("-"):
            idx += 2
        else:
            endpoint = token
            idx += 1
    if endpoint is None:
        sys.exit(2)
    if "/actions/artifacts/" in endpoint and endpoint.endswith("/zip"):
        artifact_id = endpoint.split("/actions/artifacts/")[1].split("/")[0]
        encoded = state.get("artifact_zips_b64", {}).get(artifact_id)
        if encoded is None:
            sys.exit(1)
        sys.stdout.buffer.write(base64.b64decode(encoded))
        sys.exit(0)
    if "/actions/runs/" in endpoint and endpoint.endswith("/artifacts?per_page=100"):
        run_id = endpoint.split("/actions/runs/")[1].split("/")[0]
        payload = {"artifacts": state.get("artifacts_by_run", {}).get(run_id, [])}
        print(json.dumps(payload))
        sys.exit(0)
    if "/actions/runs/" in endpoint:
        run_id = endpoint.split("/actions/runs/")[1]
        payload = state.get("runs", {}).get(run_id)
        if payload is None:
            sys.exit(1)
        print(json.dumps(payload))
        sys.exit(0)
    if "/actions/workflows/" in endpoint:
        workflow_file = endpoint.split("/actions/workflows/")[1]
        wf_id = state.get("workflow_ids", {}).get(workflow_file)
        if wf_id is None:
            sys.exit(1)
        print(json.dumps({"id": wf_id}))
        sys.exit(0)
    if "/compare/" in endpoint:
        spec = endpoint.split("/compare/")[1]
        status = state.get("compare_status", {}).get(spec, "ahead")
        if jq_expr == ".status":
            print(status)
        else:
            print(json.dumps({"status": status}))
        sys.exit(0)

sys.stderr.write(f"Unsupported fake gh invocation: {args}\\n")
sys.exit(2)
"""


def _make_zip_bytes(files: dict[str, bytes]) -> tuple[bytes, str]:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for name, data in files.items():
            zf.writestr(name, data)
    raw = buf.getvalue()
    return raw, hashlib.sha256(raw).hexdigest()


class CollectCandidatesPhysicalProfileBehaviorTest(unittest.TestCase):
    """Behavioral tests executing the collect-candidates download/extract step for physical profile scopes."""

    REPO = "Kaleaon/Linkpoint-Android"
    GITHUB_SHA = "b2c3d4e5f60718293a4b5c6d7e8f901234567890"
    RUN_ID = "456789012"
    WORKFLOW_NAME = "Physical Device Lab (Vulkan & OpenGL ES)"

    def setUp(self) -> None:
        if shutil.which("bash") is None or shutil.which("jq") is None or shutil.which("sha256sum") is None:
            self.skipTest("bash, jq, and sha256sum are required for collect-candidates behavioral tests")
        self.tmpdir = Path(tempfile.mkdtemp(prefix="collect-physical-profile-test-"))
        self.workdir = self.tmpdir / "repo"
        self.workdir.mkdir()
        (self.workdir / "tools").symlink_to(REPO_ROOT / "tools")
        self.bin_dir = self.tmpdir / "bin"
        self.bin_dir.mkdir()
        self.fake_gh = self.bin_dir / "gh"
        self.fake_gh.write_text(_FAKE_GH_WITH_ZIP_SCRIPT, encoding="utf-8")
        self.fake_gh.chmod(self.fake_gh.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        self.script_path = self.tmpdir / "collect_candidates.sh"
        self.script_path.write_text(
            _extract_workflow_step_script("Download verified refresh workflow artifacts"),
            encoding="utf-8",
        )

    def tearDown(self) -> None:
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def _build_physical_lab_state(self, *, include_startup_profile: bool = True) -> dict:
        import base64

        macro_bytes = (
            json.dumps(
                _build_valid_macrobenchmark_candidate(
                    physical=True,
                    workflow=self.WORKFLOW_NAME,
                    run_id=self.RUN_ID,
                ),
                indent=2,
            )
            + "\n"
        ).encode("utf-8")
        pss_bytes = (
            json.dumps(
                _build_valid_pss_soak_candidate(
                    physical=True,
                    workflow=self.WORKFLOW_NAME,
                    run_id=self.RUN_ID,
                ),
                indent=2,
            )
            + "\n"
        ).encode("utf-8")
        thermal_bytes = (
            json.dumps(
                _build_valid_thermal_candidate(
                    physical=True,
                    workflow=self.WORKFLOW_NAME,
                    run_id=self.RUN_ID,
                ),
                indent=2,
            )
            + "\n"
        ).encode("utf-8")

        profile_files = {
            "baseline-prof.txt": _build_valid_baseline_profile_text().encode("utf-8"),
        }
        if include_startup_profile:
            profile_files["startup-prof.txt"] = _build_valid_startup_profile_text().encode("utf-8")

        macro_zip, macro_sha = _make_zip_bytes(
            {"macrobenchmark_baseline_physical_candidate.json": macro_bytes}
        )
        inst_zip, inst_sha = _make_zip_bytes(
            {
                "pss_soak_baseline_physical_candidate.json": pss_bytes,
                "thermal_stability_baseline_physical_candidate.json": thermal_bytes,
            }
        )
        prof_zip, prof_sha = _make_zip_bytes(profile_files)

        return {
            "workflow_ids": {"physical-device-lab.yml": 901},
            "latest_run_by_workflow": {"physical-device-lab.yml": self.RUN_ID},
            "runs": {
                self.RUN_ID: {
                    "id": int(self.RUN_ID),
                    "workflow_id": 901,
                    "name": self.WORKFLOW_NAME,
                    "path": ".github/workflows/physical-device-lab.yml",
                    "repository": {"full_name": self.REPO},
                    "head_repository": {"full_name": self.REPO},
                    "head_branch": "main",
                    "status": "completed",
                    "conclusion": "success",
                    "event": "workflow_dispatch",
                    "head_sha": VALID_COMMIT_SHA,
                    "run_attempt": 1,
                }
            },
            "artifacts_by_run": {
                self.RUN_ID: [
                    {
                        "id": 7001,
                        "name": "physical-lab-macrobenchmark-reports-1",
                        "expired": False,
                        "digest": f"sha256:{macro_sha}",
                        "workflow_run": {"id": int(self.RUN_ID), "head_sha": VALID_COMMIT_SHA},
                    },
                    {
                        "id": 7002,
                        "name": "physical-lab-instrumentation-reports-1",
                        "expired": False,
                        "digest": f"sha256:{inst_sha}",
                        "workflow_run": {"id": int(self.RUN_ID), "head_sha": VALID_COMMIT_SHA},
                    },
                    {
                        "id": 7003,
                        "name": "physical-lab-baseline-profile-candidate-1",
                        "expired": False,
                        "digest": f"sha256:{prof_sha}",
                        "workflow_run": {"id": int(self.RUN_ID), "head_sha": VALID_COMMIT_SHA},
                    },
                ]
            },
            "artifact_zips_b64": {
                "7001": base64.b64encode(macro_zip).decode("ascii"),
                "7002": base64.b64encode(inst_zip).decode("ascii"),
                "7003": base64.b64encode(prof_zip).decode("ascii"),
            },
            "compare_status": {},
        }

    def _run_collect(self, *, scope: str, state: dict, physical_lab_run_id: str = "") -> subprocess.CompletedProcess[str]:
        state_file = self.tmpdir / "state.json"
        state_file.write_text(json.dumps(state), encoding="utf-8")
        env = os.environ.copy()
        env.update(
            {
                "PATH": f"{self.bin_dir}:{env.get('PATH', '')}",
                "FAKE_GH_STATE": str(state_file),
                "GH_TOKEN": "fake-token",
                "REPO": self.REPO,
                "SCOPE": scope,
                "GITHUB_SHA": self.GITHUB_SHA,
                "JVM_BENCHMARK_RUN_ID": "",
                "MACROBENCHMARK_RUN_ID": "",
                "PSS_SOAK_RUN_ID": "",
                "THERMAL_STABILITY_RUN_ID": "",
                "BASELINE_PROFILE_RUN_ID": "",
                "PHYSICAL_LAB_RUN_ID": physical_lab_run_id,
                "OPENSIM_LATENCY_RUN_ID": "",
                "OPENSIM_WORKLOAD_RUN_ID": "",
            }
        )
        return subprocess.run(
            ["bash", str(self.script_path)],
            cwd=str(self.workdir),
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_physical_profile_downloads_extracts_and_validates_candidate_archive(self) -> None:
        state = self._build_physical_lab_state()
        proc = self._run_collect(scope="physical-profile", state=state, physical_lab_run_id=self.RUN_ID)

        self.assertEqual(proc.returncode, 0, msg=f"stdout={proc.stdout}\nstderr={proc.stderr}")
        candidates_dir = self.workdir / "build/reports/promotion-candidates"
        self.assertTrue((candidates_dir / "physical-baseline-profile/baseline-prof.txt").is_file())
        self.assertTrue((candidates_dir / "physical-baseline-profile/startup-prof.txt").is_file())
        self.assertFalse((candidates_dir / "physical-macrobenchmark").exists())
        identities = (candidates_dir / "verified-artifact-identities.txt").read_text(encoding="utf-8")
        self.assertIn(f"physical-device-lab.yml | run {self.RUN_ID} attempt 1", identities)
        self.assertIn("artifact 7003", identities)

        validated, _, summary = promote_device_baselines.promote_baselines(
            repo_root=REPO_ROOT,
            scope="physical-profile",
            artifacts_dir=candidates_dir,
            dry_run=True,
        )
        self.assertEqual([v.artifact_key for v in validated], ["baseline_profile", "startup_profile"])
        self.assertIn(self.WORKFLOW_NAME, summary)

    def test_physical_and_profile_downloads_all_three_physical_artifacts_from_same_run(self) -> None:
        state = self._build_physical_lab_state()
        proc = self._run_collect(scope="physical-and-profile", state=state)

        self.assertEqual(proc.returncode, 0, msg=f"stdout={proc.stdout}\nstderr={proc.stderr}")
        candidates_dir = self.workdir / "build/reports/promotion-candidates"
        self.assertTrue(
            (candidates_dir / "physical-macrobenchmark/macrobenchmark_baseline_physical_candidate.json").is_file()
        )
        self.assertTrue(
            (candidates_dir / "physical-instrumentation/pss_soak_baseline_physical_candidate.json").is_file()
        )
        self.assertTrue(
            (candidates_dir / "physical-instrumentation/thermal_stability_baseline_physical_candidate.json").is_file()
        )
        self.assertTrue((candidates_dir / "physical-baseline-profile/baseline-prof.txt").is_file())
        self.assertTrue((candidates_dir / "physical-baseline-profile/startup-prof.txt").is_file())
        identities = (candidates_dir / "verified-artifact-identities.txt").read_text(encoding="utf-8")
        for artifact_id in ("7001", "7002", "7003"):
            self.assertIn(f"artifact {artifact_id}", identities)

        validated, _, summary = promote_device_baselines.promote_baselines(
            repo_root=REPO_ROOT,
            scope="physical-and-profile",
            artifacts_dir=candidates_dir,
            dry_run=True,
        )
        self.assertEqual(
            [v.artifact_key for v in validated],
            [
                "physical_macrobenchmark",
                "physical_pss_soak",
                "physical_thermal_stability",
                "baseline_profile",
                "startup_profile",
            ],
        )
        self.assertIn(self.RUN_ID, summary)

    def test_physical_profile_fails_closed_when_startup_profile_missing_from_archive(self) -> None:
        state = self._build_physical_lab_state(include_startup_profile=False)
        proc = self._run_collect(scope="physical-profile", state=state, physical_lab_run_id=self.RUN_ID)

        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Missing or ambiguous candidate: startup-prof.txt", proc.stderr)


def _load_promote_workflow() -> dict:
    workflow_path = REPO_ROOT / ".github/workflows/promote-device-baselines.yml"
    proc = subprocess.run(
        [
            "ruby",
            "-ryaml",
            "-rjson",
            "-e",
            (
                'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                "permitted_classes: [Symbol], aliases: true); "
                "puts JSON.generate(wf)"
            ),
            str(workflow_path),
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    return json.loads(proc.stdout)


class PromoteDeviceBaselinesCredentialPreflightTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.workflow = _load_promote_workflow()
        cls.job = cls.workflow["jobs"]["open-promotion-pr"]
        cls.steps = cls.job["steps"]

    def _step_by_id(self, step_id: str) -> dict:
        matches = [step for step in self.steps if step.get("id") == step_id]
        self.assertEqual(len(matches), 1, f"Expected exactly one step with id={step_id!r}")
        return matches[0]

    def _step_by_name(self, name: str) -> dict:
        matches = [step for step in self.steps if step.get("name") == name]
        self.assertEqual(len(matches), 1, f"Expected exactly one step named {name!r}")
        return matches[0]

    def _step_index_by_name(self, name: str) -> int:
        for idx, step in enumerate(self.steps):
            if step.get("name") == name:
                return idx
        self.fail(f"Step named {name!r} not found")

    def test_app_credential_and_checkout_hardening_contract(self) -> None:
        self.assertEqual(self.job.get("environment"), "pr-automation")

        preflight_checkout = self._step_by_name("Check out preflight tooling")
        self.assertEqual(preflight_checkout["with"]["fetch-depth"], 1)
        self.assertFalse(preflight_checkout["with"]["persist-credentials"])
        self.assertIn(".github/actions/mint-pr-automation-token", preflight_checkout["with"]["sparse-checkout"])
        self.assertIn("tools/ci", preflight_checkout["with"]["sparse-checkout"])

        pr_token = self._step_by_id("pr-token")
        self.assertEqual(str(pr_token["uses"]).strip(), "./.github/actions/mint-pr-automation-token")
        self.assertFalse(
            pr_token.get("continue-on-error", False),
            "pr-token minting must fail closed without continue-on-error: true",
        )
        self.assertEqual(pr_token["with"]["app-id"], "${{ vars.PR_AUDIT_APP_ID || secrets.PR_AUDIT_APP_ID }}")
        self.assertEqual(pr_token["with"]["app-private-key"], "${{ secrets.PR_AUDIT_APP_PRIVATE_KEY }}")
        self.assertEqual(pr_token["with"]["branch-update-token"], "${{ secrets.BRANCH_UPDATE_TOKEN }}")
        self.assertEqual(pr_token["with"]["pr-automation-token"], "${{ secrets.PR_AUTOMATION_TOKEN }}")
        self.assertEqual(pr_token["with"]["default-github-token"], "${{ github.token }}")
        self.assertEqual(str(pr_token["with"]["fail-on-verification-error"]), "true")

        preflight_step = self._step_by_id("preflight-creds")
        self.assertEqual(preflight_step["env"]["HAS_CUSTOM_TOKEN"], "${{ steps.pr-token.outputs.has-token }}")
        self.assertEqual(preflight_step["env"]["TOKEN_SOURCE"], "${{ steps.pr-token.outputs.token-source }}")
        self.assertEqual(
            preflight_step["env"]["APP_CREDENTIAL_STATUS"],
            "${{ steps.pr-token.outputs.app-credential-status }}",
        )
        self.assertEqual(
            preflight_step["env"]["BRANCH_UPDATE_TOKEN_SLOT_STATUS"],
            "${{ steps.pr-token.outputs.branch-update-token-status }}",
        )
        self.assertEqual(
            preflight_step["env"]["PR_AUTOMATION_TOKEN_SLOT_STATUS"],
            "${{ steps.pr-token.outputs.pr-automation-token-status }}",
        )

        # Preflight credential check must run before full checkout and baseline staging.
        idx_preflight_checkout = self._step_index_by_name("Check out preflight tooling")
        idx_mint = self._step_index_by_name("Mint and verify PR automation token")
        idx_preflight = self._step_index_by_name("Preflight promotion credentials")
        idx_full_checkout = self._step_index_by_name("Check out main")
        idx_stage = self._step_index_by_name("Stage calibrated baselines, profiles, and one-way CI ratchets")
        self.assertLess(idx_preflight_checkout, idx_mint)
        self.assertLess(idx_mint, idx_preflight)
        self.assertLess(idx_preflight, idx_full_checkout)
        self.assertLess(idx_full_checkout, idx_stage)

        checkout = self._step_by_name("Check out main")
        self.assertFalse(checkout["with"]["persist-credentials"])

        push_step = self._step_by_name("Push promotion branch and open or update pull request")
        push_env = push_step["env"]
        self.assertNotIn("GH_TOKEN", push_env)
        self.assertNotIn("HAS_CUSTOM_TOKEN", push_env)
        self.assertEqual(push_env["DEFAULT_GITHUB_TOKEN"], "${{ github.token }}")
        self.assertEqual(push_env["PROMOTION_TOKEN"], "${{ steps.pr-token.outputs.token }}")
        self.assertEqual(push_env["PROMOTION_HAS_CUSTOM_TOKEN"], "${{ steps.pr-token.outputs.has-token }}")
        self.assertEqual(push_env["PROMOTION_TOKEN_SOURCE"], "${{ steps.pr-token.outputs.token-source }}")
        self.assertIn('ORIGIN_URL="$(git remote get-url origin)"', push_step["run"])
        self.assertLess(
            push_step["run"].index("gh pr list"),
            push_step["run"].index('git push origin "HEAD:refs/heads/${BRANCH}"'),
            "Pre-push preflight must check for an existing open PR before git push",
        )

    def test_early_preflight_step_blocks_missing_credentials_before_full_checkout(self) -> None:
        preflight_script = self._step_by_id("preflight-creds")["run"]

        for has_custom, token_source, app_status, branch_status, pr_auto_status, existing_pr, expected_rc in (
            ("false", "unset", "unset", "unset", "unset", "", 1),
            ("false", "unset", "unset", "unset", "unset", "42", 0),
            ("true", "github-app", "configured", "unset", "unset", "", 0),
            ("true", "BRANCH_UPDATE_TOKEN", "unset", "configured", "unset", "", 0),
        ):
            with self.subTest(has_custom=has_custom, token_source=token_source, existing_pr=existing_pr):
                with tempfile.TemporaryDirectory() as tmpdir:
                    tmp = Path(tmpdir)
                    fake_bin = tmp / "bin"
                    fake_bin.mkdir()
                    summary_file = tmp / "summary.md"
                    summary_file.write_text("", encoding="utf-8")
                    fake_gh = fake_bin / "gh"
                    fake_gh.write_text(
                        "#!/usr/bin/env python3\n"
                        "import os, sys\n"
                        "val = os.environ.get('EXISTING_PR', '')\n"
                        "if val:\n"
                        "    print(val)\n"
                        "sys.exit(0)\n",
                        encoding="utf-8",
                    )
                    fake_gh.chmod(fake_gh.stat().st_mode | stat.S_IXUSR)
                    proc = subprocess.run(
                        ["bash", "-c", preflight_script],
                        env={
                            "PATH": f"{fake_bin}:{os.environ.get('PATH', '/usr/bin:/bin')}",
                            "GITHUB_STEP_SUMMARY": str(summary_file),
                            "GH_TOKEN": "ghs_default_job_token",
                            "HAS_CUSTOM_TOKEN": has_custom,
                            "TOKEN_SOURCE": token_source,
                            "APP_CREDENTIAL_STATUS": app_status,
                            "BRANCH_UPDATE_TOKEN_SLOT_STATUS": branch_status,
                            "PR_AUTOMATION_TOKEN_SLOT_STATUS": pr_auto_status,
                            "REPO": "Kaleaon/Linkpoint-Android",
                            "SCOPE": "opensim-live-latency",
                            "EXISTING_PR": existing_pr,
                        },
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    self.assertEqual(proc.returncode, expected_rc, proc.stdout + proc.stderr)
                    summary = summary_file.read_text(encoding="utf-8")
                    self.assertIn("`PR_AUDIT_APP_ID` + `PR_AUDIT_APP_PRIVATE_KEY`", summary)
                    self.assertIn("`BRANCH_UPDATE_TOKEN`", summary)
                    self.assertIn("`PR_AUTOMATION_TOKEN`", summary)
                    if expected_rc == 1:
                        self.assertIn("failing preflight before full checkout", proc.stdout + proc.stderr)
                        self.assertIn("pr-automation", summary)
                        self.assertIn("Remediation:", summary)
                    elif has_custom == "true":
                        self.assertIn(token_source, summary)
                    else:
                        self.assertIn("PR #42", summary)
                        self.assertIn("Remediation:", summary)

    def _run_push_preflight_scenario(
        self,
        *,
        has_custom_token: str,
        promotion_token: str,
        token_source: str,
        default_token: str = "ghs_default_job_token",
        existing_pr: str = "",
        scope: str = "opensim-live-latency",
    ) -> tuple[subprocess.CompletedProcess[str], str, list[str], list[dict]]:
        push_script = self._step_by_name("Push promotion branch and open or update pull request")["run"]
        repo_slug = "Kaleaon/Linkpoint-Android"
        canonical_origin = f"https://github.com/{repo_slug}.git"

        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            bare_remote = tmp / "origin.git"
            work = tmp / "work"
            runner_temp = tmp / "runner_temp"
            fake_bin = tmp / "bin"
            summary_file = tmp / "summary.md"
            gh_log = tmp / "gh_calls.jsonl"

            bare_remote.mkdir()
            work.mkdir()
            (runner_temp / "promotion-candidates").mkdir(parents=True)
            fake_bin.mkdir()
            summary_file.write_text("", encoding="utf-8")
            (runner_temp / "promotion-candidates" / "verified-artifact-identities.txt").write_text(
                "run_id=52079441135\n",
                encoding="utf-8",
            )

            subprocess.run(["git", "init", "--bare", "-q", str(bare_remote)], check=True)
            subprocess.run(["git", "init", "-q", "-b", "main"], cwd=work, check=True)
            subprocess.run(["git", "config", "user.name", "Test User"], cwd=work, check=True)
            subprocess.run(["git", "config", "user.email", "test@example.invalid"], cwd=work, check=True)

            tracked_files = (
                "tools/ci/benchmark_baseline.json",
                "tools/ci/macrobenchmark_baseline.json",
                "tools/ci/macrobenchmark_baseline_physical.json",
                "tools/ci/pss_soak_baseline.json",
                "tools/ci/thermal_stability_baseline.json",
                "tools/ci/opensim_live_latency_baseline.json",
                "tools/ci/opensim_workload_baseline.json",
                "tools/ci/device_baseline_ratchet.json",
                "tools/ci/check_repo_guardrails.sh",
                "app/src/main/baseline-prof.txt",
            )
            for rel in tracked_files:
                path = work / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("initial\n", encoding="utf-8")

            subprocess.run(["git", "add", "."], cwd=work, check=True)
            subprocess.run(["git", "commit", "-qm", "initial"], cwd=work, check=True)
            github_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=work, text=True).strip()
            subprocess.run(["git", "remote", "add", "origin", canonical_origin], cwd=work, check=True)
            subprocess.run(
                [
                    "git",
                    "-c",
                    f"url.file://{bare_remote}.insteadOf={canonical_origin}",
                    "push",
                    "-q",
                    "origin",
                    "main",
                ],
                cwd=work,
                check=True,
            )

            # Simulate staged baseline promotion output.
            (work / "tools/ci/opensim_live_latency_baseline.json").write_text("updated\n", encoding="utf-8")
            (work / "build/reports").mkdir(parents=True, exist_ok=True)
            (work / "build/reports/promotion-summary.md").write_text("Promoted baselines.\n", encoding="utf-8")

            real_git = shutil.which("git")
            assert real_git is not None
            fake_git = fake_bin / "git"
            fake_git.write_text(
                "#!/usr/bin/env python3\n"
                "import os, sys\n"
                f"real_git = {real_git!r}\n"
                "args = sys.argv[1:]\n"
                "if args and args[0] in ('ls-remote', 'fetch', 'push'):\n"
                "    os.execv(real_git, [real_git, '-c', f\"url.file://{os.environ['BARE_REMOTE']}.insteadOf={os.environ['CANONICAL_ORIGIN']}\", *args])\n"
                "os.execv(real_git, [real_git, *args])\n",
                encoding="utf-8",
            )
            fake_git.chmod(fake_git.stat().st_mode | stat.S_IXUSR)

            fake_gh = fake_bin / "gh"
            fake_gh.write_text(
                "#!/usr/bin/env python3\n"
                "import json, os, sys\n"
                "from pathlib import Path\n"
                "args = sys.argv[1:]\n"
                "with Path(os.environ['GH_LOG']).open('a', encoding='utf-8') as handle:\n"
                "    handle.write(json.dumps({'args': args, 'gh_token': os.environ.get('GH_TOKEN', '')}) + '\\n')\n"
                "if args[:2] == ['pr', 'list']:\n"
                "    val = os.environ.get('EXISTING_PR', '')\n"
                "    if val:\n"
                "        print(val)\n"
                "    sys.exit(0)\n"
                "if args[:2] == ['pr', 'create']:\n"
                "    print('https://github.com/Kaleaon/Linkpoint-Android/pull/999')\n"
                "    sys.exit(0)\n"
                "if args[:2] == ['pr', 'edit']:\n"
                "    sys.exit(0)\n"
                "sys.exit(1)\n",
                encoding="utf-8",
            )
            fake_gh.chmod(fake_gh.stat().st_mode | stat.S_IXUSR)

            env = {
                "PATH": f"{fake_bin}:{os.environ.get('PATH', '/usr/bin:/bin')}",
                "HOME": str(tmp),
                "BARE_REMOTE": str(bare_remote),
                "CANONICAL_ORIGIN": canonical_origin,
                "RUNNER_TEMP": str(runner_temp),
                "GITHUB_STEP_SUMMARY": str(summary_file),
                "GITHUB_REPOSITORY": repo_slug,
                "GITHUB_SHA": github_sha,
                "GITHUB_RUN_ID": "52079441135",
                "REPO": repo_slug,
                "SCOPE": scope,
                "DEFAULT_GITHUB_TOKEN": default_token,
                "PROMOTION_HAS_CUSTOM_TOKEN": has_custom_token,
                "PROMOTION_TOKEN": promotion_token,
                "PROMOTION_TOKEN_SOURCE": token_source,
                "EXISTING_PR": existing_pr,
                "GH_LOG": str(gh_log),
            }

            proc = subprocess.run(
                ["bash", "-c", push_script],
                cwd=work,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            summary_text = summary_file.read_text(encoding="utf-8")
            remote_heads_out = subprocess.check_output(
                ["git", "--git-dir", str(bare_remote), "for-each-ref", "--format=%(refname:short)", "refs/heads"],
                text=True,
            )
            remote_heads = [line.strip() for line in remote_heads_out.splitlines() if line.strip()]
            gh_calls = (
                [json.loads(line) for line in gh_log.read_text(encoding="utf-8").splitlines() if line.strip()]
                if gh_log.exists()
                else []
            )
            return proc, summary_text, remote_heads, gh_calls

    def test_preflight_blocks_push_when_no_open_pr_and_no_custom_token(self) -> None:
        proc, summary, remote_heads, gh_calls = self._run_push_preflight_scenario(
            has_custom_token="false",
            promotion_token="",
            token_source="unset",
            existing_pr="",
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("refusing git push to avoid leaving an orphaned remote branch", proc.stdout + proc.stderr)
        self.assertIn("PR_AUDIT_APP_ID", summary)
        self.assertIn("PR_AUDIT_APP_PRIVATE_KEY", summary)
        self.assertIn("PR_AUTOMATION_TOKEN", summary)
        self.assertEqual(remote_heads, ["main"])
        self.assertEqual([c["args"][:2] for c in gh_calls], [["pr", "list"]])

    def test_preflight_allows_updating_existing_open_pr_without_custom_token(self) -> None:
        proc, summary, remote_heads, gh_calls = self._run_push_preflight_scenario(
            has_custom_token="false",
            promotion_token="",
            token_source="unset",
            existing_pr="42",
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("chore/promote-device-baselines-opensim-live-latency", remote_heads)
        self.assertEqual([c["args"][:2] for c in gh_calls], [["pr", "list"], ["pr", "edit"]])
        self.assertIn("Updated existing promotion PR #42", summary)

    def test_preflight_pushes_and_opens_draft_pr_with_verified_app_token(self) -> None:
        proc, summary, remote_heads, gh_calls = self._run_push_preflight_scenario(
            has_custom_token="true",
            promotion_token="ghs_valid_app_token",
            token_source="github-app",
            existing_pr="",
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("chore/promote-device-baselines-opensim-live-latency", remote_heads)
        self.assertEqual([c["args"][:2] for c in gh_calls], [["pr", "list"], ["pr", "create"]])
        self.assertIn("--draft", gh_calls[1]["args"])
        self.assertEqual(gh_calls[1]["gh_token"], "ghs_valid_app_token")
        self.assertIn("Opened promotion PR:", summary)

    def test_dry_run_credential_preflight_verifies_token_and_fails_closed_when_unset(self) -> None:
        workflow_path = REPO_ROOT / ".github/workflows/promote-device-baselines.yml"
        workflow_doc = json.loads(
            subprocess.check_output(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    "puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [Symbol], aliases: true))",
                    str(workflow_path),
                ],
                text=True,
            )
        )
        preflight_job = workflow_doc["jobs"]["preflight-promotion-credentials"]
        self.assertEqual(preflight_job["environment"], "pr-automation")
        self.assertEqual(preflight_job["permissions"], {"contents": "read"})
        self.assertIn("inputs.dry_run == true", preflight_job["if"])

        steps = preflight_job["steps"]
        mint_step = next(
            s for s in steps if str(s.get("uses") or "").strip() == "./.github/actions/mint-pr-automation-token"
        )
        self.assertEqual(mint_step["with"]["branch-update-token"], "${{ secrets.BRANCH_UPDATE_TOKEN }}")
        self.assertEqual(str(mint_step["with"]["fail-on-verification-error"]), "true")
        verify_step = next(
            s for s in steps if s.get("name") == "Verify promotion credential readiness (dry-run)"
        )
        verify_script = verify_step["run"]

        with tempfile.TemporaryDirectory() as tmp_dir:
            summary_ok = Path(tmp_dir) / "summary-ok.md"
            summary_ok.write_text("", encoding="utf-8")
            proc_ok = subprocess.run(
                ["bash", "-c", verify_script],
                env={
                    "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
                    "GITHUB_STEP_SUMMARY": str(summary_ok),
                    "HAS_CUSTOM_TOKEN": "true",
                    "TOKEN_SOURCE": "github-app",
                    "APP_CREDENTIAL_STATUS": "configured",
                    "BRANCH_UPDATE_TOKEN_SLOT_STATUS": "unset",
                    "PR_AUTOMATION_TOKEN_SLOT_STATUS": "unset",
                    "REPO": "Kaleaon/Linkpoint-Android",
                },
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc_ok.returncode, 0, proc_ok.stdout + proc_ok.stderr)
            ok_summary_text = summary_ok.read_text(encoding="utf-8")
            self.assertIn("github-app", ok_summary_text)
            self.assertIn("--verify-refresh-token", ok_summary_text)
            self.assertIn("`BRANCH_UPDATE_TOKEN`", ok_summary_text)

            summary_fail = Path(tmp_dir) / "summary-fail.md"
            summary_fail.write_text("", encoding="utf-8")
            proc_fail = subprocess.run(
                ["bash", "-c", verify_script],
                env={
                    "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
                    "GITHUB_STEP_SUMMARY": str(summary_fail),
                    "HAS_CUSTOM_TOKEN": "false",
                    "TOKEN_SOURCE": "unset",
                    "APP_CREDENTIAL_STATUS": "unset",
                    "BRANCH_UPDATE_TOKEN_SLOT_STATUS": "unset",
                    "PR_AUTOMATION_TOKEN_SLOT_STATUS": "unset",
                    "REPO": "Kaleaon/Linkpoint-Android",
                },
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc_fail.returncode, 1)
            self.assertIn("::error::", proc_fail.stdout + proc_fail.stderr)
            fail_summary_text = summary_fail.read_text(encoding="utf-8")
            self.assertIn("refusing fallback to `GITHUB_TOKEN`", fail_summary_text)
            self.assertIn("`BRANCH_UPDATE_TOKEN`", fail_summary_text)
            self.assertIn("`PR_AUTOMATION_TOKEN`", fail_summary_text)

    def test_credential_precedence_matches_pr_audit_app_branch_update_pr_automation(self) -> None:
        action_path = REPO_ROOT / ".github/actions/mint-pr-automation-token/action.yml"
        action_doc = json.loads(
            subprocess.check_output(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    "puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [Symbol], aliases: true))",
                    str(action_path),
                ],
                text=True,
            )
        )
        resolve_step = next(
            s for s in action_doc["runs"]["steps"] if s.get("id") == "resolve-and-verify"
        )
        resolve_script = resolve_step["run"]

        cases = (
            ("true", "app-tok", "branch-pat", "auto-pat", "true", "github-app", "app-tok"),
            ("false", "", "branch-pat", "auto-pat", "true", "BRANCH_UPDATE_TOKEN", "branch-pat"),
            ("false", "", "", "auto-pat", "true", "PR_AUTOMATION_TOKEN", "auto-pat"),
            ("false", "", "", "", "false", "unset", ""),
        )
        for app_cfg, app_tok, branch_tok, auto_tok, expected_has, expected_src, expected_tok in cases:
            with self.subTest(expected_src=expected_src):
                with tempfile.TemporaryDirectory() as tmpdir:
                    tmp = Path(tmpdir)
                    output_file = tmp / "github_output.txt"
                    summary_file = tmp / "summary.md"
                    output_file.write_text("", encoding="utf-8")
                    summary_file.write_text("", encoding="utf-8")
                    tools_ci = tmp / "tools/ci"
                    tools_ci.mkdir(parents=True)
                    (tools_ci / "audit_open_prs.py").write_text(
                        "import os, sys\n"
                        "tok = os.environ.get('BRANCH_UPDATE_TOKEN', '')\n"
                        "gh = os.environ.get('GH_TOKEN', '')\n"
                        "sys.exit(0 if tok and tok != gh else 1)\n",
                        encoding="utf-8",
                    )
                    proc = subprocess.run(
                        ["bash", "-c", resolve_script],
                        cwd=str(tmp),
                        env={
                            "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
                            "GITHUB_OUTPUT": str(output_file),
                            "GITHUB_STEP_SUMMARY": str(summary_file),
                            "APP_CONFIGURED": app_cfg,
                            "APP_TOKEN": app_tok,
                            "SECRET_BRANCH_UPDATE_TOKEN": branch_tok,
                            "SECRET_PR_AUTOMATION_TOKEN": auto_tok,
                            "DEFAULT_GITHUB_TOKEN": "ghs_default_job_token",
                            "TARGET_REPO": "Kaleaon/Linkpoint-Android",
                            "FAIL_ON_VERIFICATION_ERROR": "true",
                            "CONTEXT_LABEL": "device baseline promotion",
                        },
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
                    outputs = dict(
                        line.split("=", 1)
                        for line in output_file.read_text(encoding="utf-8").splitlines()
                        if "=" in line
                    )
                    self.assertEqual(outputs["has_token"], expected_has)
                    self.assertEqual(outputs["token_source"], expected_src)
                    self.assertEqual(outputs["token"], expected_tok)

    def test_physical_device_lab_target_ref_and_build_health_preflight_behavior(self) -> None:
        workflow_path = REPO_ROOT / ".github/workflows/physical-device-lab.yml"
        workflow_doc = json.loads(
            subprocess.check_output(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    "puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [Symbol], aliases: true))",
                    str(workflow_path),
                ],
                text=True,
            )
        )
        preflight_job = workflow_doc["jobs"]["ftl-preflight"]
        health_step = next(
            s
            for s in preflight_job["steps"]
            if s.get("name") == "Check main build health and resolve target commit"
        )
        health_script = health_step["run"]

        head_sha = "a" * 40
        green_ancestor_sha = "b" * 40
        non_ancestor_sha = "c" * 40

        def _run_health(
            *,
            input_target_ref: str,
            compare_status: str,
            check_runs: list[dict],
            latest_green_sha: str = green_ancestor_sha,
        ) -> tuple[subprocess.CompletedProcess[str], dict[str, str], str]:
            with tempfile.TemporaryDirectory() as tmp_dir:
                tmp = Path(tmp_dir)
                fake_bin = tmp / "bin"
                fake_bin.mkdir()
                gh_stub = fake_bin / "gh"
                gh_stub.write_text(
                    """#!/usr/bin/env python3
import json
import os
import subprocess
import sys

args = sys.argv[1:]
if len(args) >= 2 and args[0] == "api":
    endpoint = args[1]
    jq_expr = None
    if "--jq" in args:
        jq_expr = args[args.index("--jq") + 1]
    if "/compare/" in endpoint:
        payload = {"status": os.environ["FAKE_COMPARE_STATUS"]}
    elif "/check-runs" in endpoint:
        payload = {"check_runs": json.loads(os.environ["FAKE_CHECK_RUNS"])}
    elif "/actions/workflows/ci.yml/runs" in endpoint:
        sha = os.environ.get("FAKE_LATEST_GREEN_SHA", "")
        runs = [{"head_branch": "main", "conclusion": "success", "head_sha": sha}] if sha else []
        payload = {"workflow_runs": runs}
    else:
        payload = {}
    raw = json.dumps(payload)
    if jq_expr:
        out = subprocess.check_output(["jq", "-r", jq_expr], input=raw, text=True)
        sys.stdout.write(out)
    else:
        sys.stdout.write(raw)
    sys.exit(0)
sys.exit(1)
""",
                    encoding="utf-8",
                )
                gh_stub.chmod(0o755)
                gh_output = tmp / "github_output.txt"
                gh_output.write_text("", encoding="utf-8")
                gh_summary = tmp / "github_summary.md"
                gh_summary.write_text("", encoding="utf-8")
                proc = subprocess.run(
                    ["bash", "-c", health_script],
                    env={
                        "PATH": f"{fake_bin}:{os.environ.get('PATH', '/usr/bin:/bin')}",
                        "GH_TOKEN": "ghs_stub",
                        "REPO": "Kaleaon/Linkpoint-Android",
                        "EVENT_NAME": "workflow_dispatch" if input_target_ref else "schedule",
                        "INPUT_TARGET_REF": input_target_ref,
                        "HEAD_SHA": head_sha,
                        "GITHUB_OUTPUT": str(gh_output),
                        "GITHUB_STEP_SUMMARY": str(gh_summary),
                        "FAKE_COMPARE_STATUS": compare_status,
                        "FAKE_CHECK_RUNS": json.dumps(check_runs),
                        "FAKE_LATEST_GREEN_SHA": latest_green_sha,
                    },
                    capture_output=True,
                    text=True,
                    check=False,
                )
                outputs: dict[str, str] = {}
                for line in gh_output.read_text(encoding="utf-8").splitlines():
                    if "=" in line:
                        k, v = line.split("=", 1)
                        outputs[k] = v
                return proc, outputs, gh_summary.read_text(encoding="utf-8")

        # 1. Green main HEAD passes.
        proc, outputs, summary = _run_health(
            input_target_ref="",
            compare_status="identical",
            check_runs=[{"id": 10, "name": "verify / Verify Gate", "status": "completed", "conclusion": "success"}],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertEqual(outputs["target_sha"], head_sha)
        self.assertEqual(outputs["build_health_status"], "green")
        self.assertIn("`green`", summary)

        # 2. Failed Verify Gate on main HEAD fails fast with latest green SHA hint.
        proc, _, summary = _run_health(
            input_target_ref="",
            compare_status="identical",
            check_runs=[{"id": 11, "name": "verify / Verify Gate", "status": "completed", "conclusion": "failure"}],
            latest_green_sha=green_ancestor_sha,
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn(f"target_ref={green_ancestor_sha}", proc.stdout + proc.stderr)
        self.assertIn("`failed`", summary)

        # 3. Valid explicit target_ref (ancestor of main with passing Verify Gate) succeeds.
        proc, outputs, _ = _run_health(
            input_target_ref=green_ancestor_sha,
            compare_status="ahead",
            check_runs=[{"id": 12, "name": "verify / Verify Gate", "status": "completed", "conclusion": "success"}],
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertEqual(outputs["target_sha"], green_ancestor_sha)
        self.assertEqual(outputs["build_health_status"], "green")

        # 4. Malformed target_ref fails closed.
        proc, _, _ = _run_health(
            input_target_ref="refs/heads/feature",
            compare_status="ahead",
            check_runs=[],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("Invalid target_ref", proc.stdout + proc.stderr)

        # 5. Non-ancestor target_ref fails closed.
        proc, _, _ = _run_health(
            input_target_ref=non_ancestor_sha,
            compare_status="diverged",
            check_runs=[{"id": 13, "name": "verify / Verify Gate", "status": "completed", "conclusion": "success"}],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("not a verified ancestor", proc.stdout + proc.stderr)

        # 6. Explicit target_ref without passing Verify Gate fails closed.
        proc, _, _ = _run_health(
            input_target_ref=green_ancestor_sha,
            compare_status="ahead",
            check_runs=[{"id": 14, "name": "verify / Verify Gate", "status": "in_progress", "conclusion": None}],
        )
        self.assertEqual(proc.returncode, 1)
        self.assertIn("does not have a passing 'Verify Gate'", proc.stdout + proc.stderr)


class PromoteAppTestShardTimingsTests(unittest.TestCase):
    def _create_repo_and_candidate(
        self,
        tmp_dir: str,
        timings: dict[str, float],
        *,
        include_provenance: bool = True,
    ) -> tuple[Path, Path]:
        repo_root = Path(tmp_dir) / "repo"
        src_dir = repo_root / "app/src/test/kotlin/app/linkpoint/viewer"
        src_dir.mkdir(parents=True, exist_ok=True)
        for key in timings:
            simple = key.rsplit("/", 1)[-1]
            (src_dir / f"{simple}.kt").write_text(f"class {simple}\n", encoding="utf-8")

        artifacts_dir = Path(tmp_dir) / "artifacts" / "app-test-shard-timings"
        artifacts_dir.mkdir(parents=True, exist_ok=True)
        ordered = {k: timings[k] for k in sorted(timings)}
        doc: dict = {
            "schemaVersion": 1,
            "source": "ci-main-4-shards",
            "classCount": len(ordered),
            "totalSeconds": round(sum(ordered.values()), 3),
            "classTimingsSeconds": ordered,
        }
        if include_provenance:
            doc["provenance"] = {
                "workflow": "CI",
                "runId": "52564711599",
                "commitSha": VALID_COMMIT_SHA,
                "shardCount": 4,
            }
        candidate_path = artifacts_dir / "app_test_shard_timings_candidate.json"
        candidate_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
        return repo_root, Path(tmp_dir) / "artifacts"

    def test_promotes_valid_measured_manifest_and_writes_target(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            timings = {
                f"app/linkpoint/viewer/Measured{idx:02d}Test": round(
                    0.417 + (idx % 7) * 0.313 + (idx * 0.019), 3
                )
                for idx in range(24)
            }
            repo_root, artifacts_dir = self._create_repo_and_candidate(tmp, timings)
            validated, ratchets, summary = promote_device_baselines.promote_baselines(
                repo_root=repo_root,
                scope="app-test-shard-timings",
                artifacts_dir=artifacts_dir,
                dry_run=False,
            )
            self.assertEqual(len(validated), 1)
            self.assertEqual(validated[0].artifact_key, "app_test_shard_timings")
            self.assertEqual(ratchets, [])
            self.assertIn("tools/ci/app_test_shard_timings.json", summary)
            target = repo_root / "tools/ci/app_test_shard_timings.json"
            self.assertTrue(target.is_file())
            written = json.loads(target.read_text(encoding="utf-8"))
            self.assertEqual(written["classCount"], 24)
            self.assertEqual(written["provenance"]["runId"], "52564711599")

    def test_rejects_synthetic_grid_and_missing_provenance_and_imbalanced_shards(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            synthetic = {
                f"app/linkpoint/viewer/Synth{idx:02d}Test": round(0.2 + 0.3 * idx, 3)
                for idx in range(20)
            }
            repo_root, artifacts_dir = self._create_repo_and_candidate(tmp, synthetic)
            with self.assertRaisesRegex(
                promote_device_baselines.PromotionValidationError,
                "synthetic linear step grids",
            ):
                promote_device_baselines.promote_baselines(
                    repo_root=repo_root,
                    scope="app-test-shard-timings",
                    artifacts_dir=artifacts_dir,
                    dry_run=True,
                )

        with tempfile.TemporaryDirectory() as tmp:
            measured = {
                f"app/linkpoint/viewer/Measured{idx:02d}Test": round(
                    0.417 + (idx % 7) * 0.313 + (idx * 0.019), 3
                )
                for idx in range(20)
            }
            repo_root, artifacts_dir = self._create_repo_and_candidate(
                tmp, measured, include_provenance=False
            )
            with self.assertRaisesRegex(
                promote_device_baselines.PromotionValidationError,
                "provenance",
            ):
                promote_device_baselines.promote_baselines(
                    repo_root=repo_root,
                    scope="app-test-shard-timings",
                    artifacts_dir=artifacts_dir,
                    dry_run=True,
                )

        with tempfile.TemporaryDirectory() as tmp:
            imbalanced = {
                f"app/linkpoint/viewer/Fast{idx:02d}Test": round(0.113 + idx * 0.017, 3)
                for idx in range(19)
            }
            imbalanced["app/linkpoint/viewer/GiantMonolithTest"] = 500.123
            repo_root, artifacts_dir = self._create_repo_and_candidate(tmp, imbalanced)
            with self.assertRaisesRegex(
                promote_device_baselines.PromotionValidationError,
                "4-shard LPT spread",
            ):
                promote_device_baselines.promote_baselines(
                    repo_root=repo_root,
                    scope="app-test-shard-timings",
                    artifacts_dir=artifacts_dir,
                    dry_run=True,
                )

    def test_workflow_exposes_app_test_shard_timings_scope_and_git_add(self) -> None:
        workflow = _load_promote_workflow()
        triggers = workflow.get("on") or workflow.get("true") or {}
        inputs = triggers["workflow_dispatch"]["inputs"]
        self.assertIn("app-test-shard-timings", inputs["scope"]["options"])
        self.assertIn("app_unit_tests_run_id", inputs)
        workflow_text = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn("has_verified_shard_timings_candidate", workflow_text)
        self.assertIn("app-unit-tests-shard-timings-", workflow_text)
        self.assertIn("app-test-shard-timings-refresh.yml", workflow_text)
        self.assertIn("app-test-shard-timings-candidate-", workflow_text)
        self.assertIn("tools/ci/app_test_shard_timings.json", workflow_text)

    def test_promotes_measured_manifest_and_activates_one_way_strict_ratchet(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            timings = {
                f"app/linkpoint/viewer/Measured{idx:02d}Test": round(
                    0.417 + (idx % 7) * 0.313 + (idx * 0.019), 3
                )
                for idx in range(24)
            }
            repo_root, artifacts_dir = self._create_repo_and_candidate(tmp, timings)
            guardrails_dst = repo_root / "tools/ci/check_repo_guardrails.sh"
            guardrails_dst.parent.mkdir(parents=True, exist_ok=True)
            guardrails_text = (REPO_ROOT / "tools/ci/check_repo_guardrails.sh").read_text(
                encoding="utf-8"
            )
            guardrails_text = re.sub(
                r'^APP_TEST_SHARD_TIMINGS_STRICT="\$\{APP_TEST_SHARD_TIMINGS_STRICT:-1\}"$',
                'APP_TEST_SHARD_TIMINGS_STRICT="${APP_TEST_SHARD_TIMINGS_STRICT:-0}"',
                guardrails_text,
                flags=re.MULTILINE,
            )
            guardrails_dst.write_text(guardrails_text, encoding="utf-8")

            # Dry run must not flip the ratchet.
            _, dry_ratchets, _ = promote_device_baselines.promote_baselines(
                repo_root=repo_root,
                scope="app-test-shard-timings",
                artifacts_dir=artifacts_dir,
                dry_run=True,
            )
            self.assertEqual(dry_ratchets, [])
            self.assertIn(
                'APP_TEST_SHARD_TIMINGS_STRICT="${APP_TEST_SHARD_TIMINGS_STRICT:-0}"',
                guardrails_dst.read_text(encoding="utf-8"),
            )

            # Live promotion flips APP_TEST_SHARD_TIMINGS_STRICT from 0 -> 1.
            _, ratchets, summary = promote_device_baselines.promote_baselines(
                repo_root=repo_root,
                scope="app-test-shard-timings",
                artifacts_dir=artifacts_dir,
                dry_run=False,
            )
            self.assertEqual(
                ratchets,
                ["check_repo_guardrails.sh: APP_TEST_SHARD_TIMINGS_STRICT=1"],
            )
            self.assertIn("APP_TEST_SHARD_TIMINGS_STRICT=1", summary)
            self.assertIn(
                'APP_TEST_SHARD_TIMINGS_STRICT="${APP_TEST_SHARD_TIMINGS_STRICT:-1}"',
                guardrails_dst.read_text(encoding="utf-8"),
            )

            # Re-promoting is idempotent: ratchet stays 1 and is not re-reported.
            _, repeat_ratchets, _ = promote_device_baselines.promote_baselines(
                repo_root=repo_root,
                scope="app-test-shard-timings",
                artifacts_dir=artifacts_dir,
                dry_run=False,
            )
            self.assertEqual(repeat_ratchets, [])
            self.assertIn(
                'APP_TEST_SHARD_TIMINGS_STRICT="${APP_TEST_SHARD_TIMINGS_STRICT:-1}"',
                guardrails_dst.read_text(encoding="utf-8"),
            )

    def test_refresh_workflow_passes_30m_timeout_continue_and_reject_synthetic(self) -> None:
        refresh_text = (
            REPO_ROOT / ".github/workflows/app-test-shard-timings-refresh.yml"
        ).read_text(encoding="utf-8")
        self.assertIn("contents: read", refresh_text)
        self.assertNotIn("contents: write", refresh_text)
        self.assertIn("-Plinkpoint.unitTestTimeoutMinutes=30", refresh_text)
        self.assertIn("--continue", refresh_text)
        self.assertIn("--dependency-verification=strict", refresh_text)
        self.assertIn("--require-provenance", refresh_text)
        self.assertIn("--reject-synthetic", refresh_text)


class CollectCandidatesShardTimingsBehaviorTest(unittest.TestCase):
    """Behavioral tests executing collect-candidates download/extract step for app-test-shard-timings fallback."""

    REPO = "Kaleaon/Linkpoint-Android"
    GITHUB_SHA = "b2c3d4e5f60718293a4b5c6d7e8f901234567890"
    REFRESH_RUN_ID = "52900012345"
    REFRESH_WORKFLOW_NAME = "App Test Shard Timings Refresh"

    def setUp(self) -> None:
        if shutil.which("bash") is None or shutil.which("jq") is None or shutil.which("sha256sum") is None:
            self.skipTest("bash, jq, and sha256sum are required for collect-candidates behavioral tests")
        self.tmpdir = Path(tempfile.mkdtemp(prefix="collect-shard-timings-test-"))
        self.workdir = self.tmpdir / "repo"
        self.workdir.mkdir()
        self.bin_dir = self.tmpdir / "bin"
        self.bin_dir.mkdir()
        self.fake_gh = self.bin_dir / "gh"
        self.fake_gh.write_text(_FAKE_GH_WITH_ZIP_SCRIPT, encoding="utf-8")
        self.fake_gh.chmod(self.fake_gh.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        self.script_path = self.tmpdir / "collect_candidates.sh"
        self.script_path.write_text(
            _extract_workflow_step_script("Download verified refresh workflow artifacts"),
            encoding="utf-8",
        )

    def tearDown(self) -> None:
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def _build_refresh_state(
        self,
        *,
        provenance_overrides: dict | None = None,
        digest_override: str | None = None,
        compare_status: dict[str, str] | None = None,
    ) -> dict:
        import base64

        timings = {
            f"app/linkpoint/viewer/Measured{idx:02d}Test": round(
                0.417 + (idx % 7) * 0.313 + (idx * 0.019), 3
            )
            for idx in range(24)
        }
        provenance = {
            "workflow": self.REFRESH_WORKFLOW_NAME,
            "runId": self.REFRESH_RUN_ID,
            "commitSha": VALID_COMMIT_SHA,
            "shardCount": 4,
        }
        if provenance_overrides:
            provenance.update(provenance_overrides)
        doc = {
            "schemaVersion": 1,
            "source": "App Test Shard Timings Refresh (4-Shard Full Replace)",
            "provenance": provenance,
            "classCount": len(timings),
            "totalSeconds": round(sum(timings.values()), 3),
            "classTimingsSeconds": dict(sorted(timings.items())),
        }
        payload_bytes = (json.dumps(doc, indent=2) + "\n").encode("utf-8")
        zip_bytes, zip_sha = _make_zip_bytes({"app_test_shard_timings.json": payload_bytes})
        return {
            "workflow_ids": {
                "ci.yml": 101,
                "app-test-shard-timings-refresh.yml": 902,
            },
            "latest_run_by_workflow": {
                "app-test-shard-timings-refresh.yml": self.REFRESH_RUN_ID,
            },
            "runs": {
                self.REFRESH_RUN_ID: {
                    "id": int(self.REFRESH_RUN_ID),
                    "workflow_id": 902,
                    "name": self.REFRESH_WORKFLOW_NAME,
                    "path": ".github/workflows/app-test-shard-timings-refresh.yml",
                    "repository": {"full_name": self.REPO},
                    "head_repository": {"full_name": self.REPO},
                    "head_branch": "main",
                    "status": "completed",
                    "conclusion": "success",
                    "event": "workflow_dispatch",
                    "head_sha": VALID_COMMIT_SHA,
                    "run_attempt": 1,
                }
            },
            "artifacts_by_run": {
                self.REFRESH_RUN_ID: [
                    {
                        "id": 8001,
                        "name": "app-test-shard-timings-candidate-1",
                        "expired": False,
                        "digest": digest_override or f"sha256:{zip_sha}",
                        "workflow_run": {
                            "id": int(self.REFRESH_RUN_ID),
                            "head_sha": VALID_COMMIT_SHA,
                        },
                    }
                ]
            },
            "artifact_zips_b64": {
                "8001": base64.b64encode(zip_bytes).decode("ascii"),
            },
            "compare_status": compare_status or {},
        }

    def _run_collect(
        self,
        *,
        state: dict,
        app_unit_tests_run_id: str = "",
    ) -> subprocess.CompletedProcess[str]:
        state_file = self.tmpdir / "state.json"
        state_file.write_text(json.dumps(state), encoding="utf-8")
        env = os.environ.copy()
        env.update(
            {
                "PATH": f"{self.bin_dir}:{env.get('PATH', '')}",
                "FAKE_GH_STATE": str(state_file),
                "GH_TOKEN": "fake-token",
                "REPO": self.REPO,
                "SCOPE": "app-test-shard-timings",
                "GITHUB_SHA": self.GITHUB_SHA,
                "JVM_BENCHMARK_RUN_ID": "",
                "MACROBENCHMARK_RUN_ID": "",
                "PSS_SOAK_RUN_ID": "",
                "THERMAL_STABILITY_RUN_ID": "",
                "BASELINE_PROFILE_RUN_ID": "",
                "PHYSICAL_LAB_RUN_ID": "",
                "OPENSIM_LATENCY_RUN_ID": "",
                "OPENSIM_WORKLOAD_RUN_ID": "",
                "APP_UNIT_TESTS_RUN_ID": app_unit_tests_run_id,
            }
        )
        return subprocess.run(
            ["bash", str(self.script_path)],
            cwd=str(self.workdir),
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_falls_back_to_verified_refresh_candidate_when_no_passing_ci_run(self) -> None:
        state = self._build_refresh_state()
        proc = self._run_collect(state=state)
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")

        extracted = (
            self.workdir
            / "build/reports/promotion-candidates/app-test-shard-timings/app_test_shard_timings_candidate.json"
        )
        self.assertTrue(extracted.is_file())
        parsed = json.loads(extracted.read_text(encoding="utf-8"))
        self.assertEqual(parsed["provenance"]["runId"], self.REFRESH_RUN_ID)
        self.assertEqual(parsed["provenance"]["workflow"], self.REFRESH_WORKFLOW_NAME)
        identities = (
            self.workdir / "build/reports/promotion-candidates/verified-artifact-identities.txt"
        ).read_text(encoding="utf-8")
        self.assertIn(f"app-test-shard-timings-refresh.yml | run {self.REFRESH_RUN_ID}", identities)

    def test_accepts_explicit_run_id_for_refresh_workflow(self) -> None:
        state = self._build_refresh_state()
        state["latest_run_by_workflow"] = {}
        proc = self._run_collect(state=state, app_unit_tests_run_id=self.REFRESH_RUN_ID)
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        extracted = (
            self.workdir
            / "build/reports/promotion-candidates/app-test-shard-timings/app_test_shard_timings_candidate.json"
        )
        self.assertTrue(extracted.is_file())

    def test_rejects_refresh_candidate_with_digest_provenance_or_ancestry_failure(self) -> None:
        bad_digest_state = self._build_refresh_state(digest_override="sha256:" + ("0" * 64))
        proc_digest = self._run_collect(state=bad_digest_state)
        self.assertNotEqual(proc_digest.returncode, 0)

        bad_prov_state = self._build_refresh_state(provenance_overrides={"runId": "999999"})
        proc_prov = self._run_collect(state=bad_prov_state)
        self.assertNotEqual(proc_prov.returncode, 0)
        self.assertIn("provenance does not match verified run", proc_prov.stderr)

        bad_shards_state = self._build_refresh_state(provenance_overrides={"shardCount": 2})
        proc_shards = self._run_collect(state=bad_shards_state)
        self.assertNotEqual(proc_shards.returncode, 0)
        self.assertIn("provenance does not match verified run", proc_shards.stderr)

        diverged_state = self._build_refresh_state(
            compare_status={f"{VALID_COMMIT_SHA}...{self.GITHUB_SHA}": "diverged"}
        )
        proc_ancestry = self._run_collect(state=diverged_state)
        self.assertNotEqual(proc_ancestry.returncode, 0)

    def test_accepts_completed_failure_refresh_candidate(self) -> None:
        state = self._build_refresh_state()
        state["runs"][self.REFRESH_RUN_ID]["conclusion"] = "failure"
        proc = self._run_collect(state=state)
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        extracted = (
            self.workdir
            / "build/reports/promotion-candidates/app-test-shard-timings/app_test_shard_timings_candidate.json"
        )
        self.assertTrue(extracted.is_file())

    def test_accepts_completed_failure_ci_run_with_four_verified_shards_and_rejects_partial_or_bad_digest(
        self,
    ) -> None:
        import base64

        tools_ci_dir = self.workdir / "tools/ci"
        tools_ci_dir.mkdir(parents=True, exist_ok=True)
        shutil.copy2(REPO_ROOT / "tools/ci/report_junit.py", tools_ci_dir / "report_junit.py")
        shutil.copy2(REPO_ROOT / "tools/ci/strict_json.py", tools_ci_dir / "strict_json.py")
        test_src_dir = self.workdir / "app/src/test/kotlin/app/linkpoint/viewer"
        test_src_dir.mkdir(parents=True, exist_ok=True)

        ci_run_id = "52900099999"
        ci_workflow_name = "CI"

        def build_ci_state(
            *,
            conclusion: str = "failure",
            shard_indices: tuple[int, ...] = (0, 1, 2, 3),
            bad_digest_shard: int | None = None,
            bad_provenance_shard: int | None = None,
        ) -> dict:
            artifacts = []
            zips_b64 = {}
            for shard_idx in shard_indices:
                cls_name = f"Shard{shard_idx}SampleTest"
                (test_src_dir / f"{cls_name}.kt").write_text(f"class {cls_name}\n", encoding="utf-8")
                doc = {
                    "schemaVersion": 1,
                    "source": "app/build/test-results/testDebugUnitTest",
                    "provenance": {
                        "workflow": ci_workflow_name,
                        "runId": "999999" if bad_provenance_shard == shard_idx else ci_run_id,
                        "commitSha": VALID_COMMIT_SHA,
                        "shardIndex": shard_idx,
                        "shardCount": 4,
                    },
                    "classCount": 1,
                    "totalSeconds": round(1.123 + shard_idx * 0.25, 3),
                    "classTimingsSeconds": {
                        f"app/linkpoint/viewer/{cls_name}": round(1.123 + shard_idx * 0.25, 3),
                    },
                }
                payload_bytes = (json.dumps(doc, indent=2) + "\n").encode("utf-8")
                zip_bytes, zip_sha = _make_zip_bytes(
                    {f"app-test-shard-timings-shard-{shard_idx}.json": payload_bytes}
                )
                art_id = 7000 + shard_idx
                artifacts.append(
                    {
                        "id": art_id,
                        "name": f"app-unit-tests-shard-timings-{shard_idx}-of-4-1",
                        "expired": False,
                        "digest": (
                            "sha256:" + ("0" * 64)
                            if bad_digest_shard == shard_idx
                            else f"sha256:{zip_sha}"
                        ),
                        "workflow_run": {
                            "id": int(ci_run_id),
                            "head_sha": VALID_COMMIT_SHA,
                        },
                    }
                )
                zips_b64[str(art_id)] = base64.b64encode(zip_bytes).decode("ascii")
            return {
                "workflow_ids": {
                    "ci.yml": 101,
                    "app-test-shard-timings-refresh.yml": 902,
                },
                "latest_run_by_workflow": {
                    "ci.yml": ci_run_id,
                },
                "runs": {
                    ci_run_id: {
                        "id": int(ci_run_id),
                        "workflow_id": 101,
                        "name": ci_workflow_name,
                        "path": ".github/workflows/ci.yml",
                        "repository": {"full_name": self.REPO},
                        "head_repository": {"full_name": self.REPO},
                        "head_branch": "main",
                        "status": "completed",
                        "conclusion": conclusion,
                        "event": "push",
                        "head_sha": VALID_COMMIT_SHA,
                        "run_attempt": 1,
                    }
                },
                "artifacts_by_run": {ci_run_id: artifacts},
                "artifact_zips_b64": zips_b64,
                "compare_status": {},
            }

        ok_proc = self._run_collect(state=build_ci_state(conclusion="failure"))
        self.assertEqual(ok_proc.returncode, 0, msg=f"stdout:\n{ok_proc.stdout}\nstderr:\n{ok_proc.stderr}")
        extracted = (
            self.workdir
            / "build/reports/promotion-candidates/app-test-shard-timings/app_test_shard_timings_candidate.json"
        )
        parsed = json.loads(extracted.read_text(encoding="utf-8"))
        self.assertEqual(parsed["classCount"], 4)
        self.assertEqual(parsed["provenance"]["runId"], ci_run_id)
        self.assertEqual(parsed["provenance"]["shardCount"], 4)

        partial_proc = self._run_collect(state=build_ci_state(shard_indices=(0, 1, 2)))
        self.assertNotEqual(partial_proc.returncode, 0)

        cancelled_proc = self._run_collect(state=build_ci_state(conclusion="cancelled"))
        self.assertNotEqual(cancelled_proc.returncode, 0)

        bad_digest_proc = self._run_collect(state=build_ci_state(bad_digest_shard=2))
        self.assertNotEqual(bad_digest_proc.returncode, 0)

        bad_prov_proc = self._run_collect(state=build_ci_state(bad_provenance_shard=3))
        self.assertNotEqual(bad_prov_proc.returncode, 0)
        self.assertIn("provenance does not match verified run", bad_prov_proc.stderr)


class InspectPromotionCandidateTests(unittest.TestCase):
    """Behavioral tests for tools/ci/inspect_promotion_candidate.py."""

    def test_valid_commit_and_provenance_candidates_pass_inspect_and_extract(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            jvm_doc = _build_valid_jvm_benchmark_candidate(
                workflow="Benchmark Baseline Refresh",
                run_id="52345678901",
            )
            jvm_zip_bytes, _ = _make_zip_bytes(
                {"benchmark_baseline_candidate.json": json.dumps(jvm_doc).encode("utf-8")}
            )
            jvm_zip = tmp / "jvm.zip"
            jvm_zip.write_bytes(jvm_zip_bytes)

            result = inspect_promotion_candidate.inspect_candidate_archive(
                jvm_zip,
                suite="jvm",
                run_id="52345678901",
                sha=VALID_COMMIT_SHA,
                workflow="Benchmark Baseline Refresh",
            )
            self.assertTrue(result.ok)
            self.assertEqual(result.files, ("benchmark_baseline_candidate.json",))

            dest = tmp / "extracted"
            inspect_promotion_candidate.inspect_candidate_archive(
                jvm_zip,
                suite="jvm",
                run_id="52345678901",
                sha=VALID_COMMIT_SHA,
                workflow="Benchmark Baseline Refresh",
                dest_dir=dest,
            )
            self.assertTrue((dest / "benchmark_baseline_candidate.json").is_file())

    def test_legacy_pre_provenance_candidate_reports_missing_fields_and_json_result(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            legacy_doc = _build_valid_jvm_benchmark_candidate(
                workflow="Benchmark Baseline Refresh",
                run_id="50441065286",
            )
            legacy_doc["commit"].pop("runId", None)
            legacy_doc["commit"].pop("workflow", None)
            archive_bytes, _ = _make_zip_bytes(
                {"benchmark_baseline_candidate.json": json.dumps(legacy_doc).encode("utf-8")}
            )
            archive_path = tmp / "legacy.zip"
            archive_path.write_bytes(archive_bytes)

            with self.assertRaises(inspect_promotion_candidate.CandidateInspectionError) as ctx:
                inspect_promotion_candidate.inspect_candidate_archive(
                    archive_path,
                    suite="jvm",
                    run_id="50441065286",
                    sha=VALID_COMMIT_SHA,
                    workflow="Benchmark Baseline Refresh",
                )
            self.assertTrue(ctx.exception.legacy_pre_provenance)
            self.assertEqual(ctx.exception.missing_fields, ("commit.runId", "commit.workflow"))
            self.assertEqual(ctx.exception.mismatched_fields, ())

            proc = subprocess.run(
                [
                    sys.executable,
                    str(REPO_ROOT / "tools/ci/inspect_promotion_candidate.py"),
                    "--archive",
                    str(archive_path),
                    "--suite",
                    "jvm",
                    "--run-id",
                    "50441065286",
                    "--sha",
                    VALID_COMMIT_SHA,
                    "--workflow",
                    "Benchmark Baseline Refresh",
                    "--json-result",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1)
            payload = json.loads(proc.stdout)
            self.assertFalse(payload["ok"])
            self.assertTrue(payload["legacyPreProvenance"])
            self.assertEqual(payload["missingFields"], ["commit.runId", "commit.workflow"])

    def test_rejects_mismatched_provenance_and_unsafe_archive_paths(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            pss_doc = _build_valid_pss_soak_candidate(
                physical=False,
                workflow="PSS Soak Baseline Refresh",
                run_id="12345",
            )
            pss_doc["provenance"]["commitSha"] = "0" * 40
            bad_sha_bytes, _ = _make_zip_bytes(
                {"pss_soak_baseline_candidate.json": json.dumps(pss_doc).encode("utf-8")}
            )
            bad_sha_zip = tmp / "bad-sha.zip"
            bad_sha_zip.write_bytes(bad_sha_bytes)

            with self.assertRaises(inspect_promotion_candidate.CandidateInspectionError) as ctx:
                inspect_promotion_candidate.inspect_candidate_archive(
                    bad_sha_zip,
                    suite="pss-soak",
                    run_id="12345",
                    sha=VALID_COMMIT_SHA,
                    workflow="PSS Soak Baseline Refresh",
                )
            self.assertFalse(ctx.exception.legacy_pre_provenance)
            self.assertEqual(ctx.exception.mismatched_fields, ("provenance.commitSha",))

            traversal_bytes, _ = _make_zip_bytes(
                {"../benchmark_baseline_candidate.json": b"{}"}
            )
            traversal_zip = tmp / "traversal.zip"
            traversal_zip.write_bytes(traversal_bytes)
            with self.assertRaisesRegex(
                inspect_promotion_candidate.CandidateInspectionError,
                "Unsafe candidate archive entry: benchmark_baseline_candidate.json",
            ):
                inspect_promotion_candidate.inspect_candidate_archive(
                    traversal_zip,
                    suite="jvm",
                    run_id="12345",
                    sha=VALID_COMMIT_SHA,
                    workflow="Benchmark Baseline Refresh",
                )

    def test_schedule_aligns_after_mon_wed_fri_opensim_refreshes_and_sunday_refreshes(self) -> None:
        workflow_text = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn("cron: '30 9 * * 0,1,3,5'", workflow_text)
        self.assertIn("permissions:\n  contents: read\n", workflow_text)

    def test_opensim_live_latency_digest_mismatch_rejected_in_prefilter_json_mode(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            latency_doc = _build_valid_opensim_live_latency_candidate(
                workflow="OpenSim Live Latency Baseline Refresh",
                run_id="53099400356",
            )
            latency_doc["commit"]["instrumentationSha256"] = "0" * 64
            archive_bytes, _ = _make_zip_bytes(
                {"opensim_live_latency_baseline_candidate.json": json.dumps(latency_doc).encode("utf-8")}
            )
            archive_path = tmp / "latency-stale.zip"
            archive_path.write_bytes(archive_bytes)

            proc = subprocess.run(
                [
                    sys.executable,
                    str(REPO_ROOT / "tools/ci/inspect_promotion_candidate.py"),
                    "--archive",
                    str(archive_path),
                    "--suite",
                    "opensim-live-latency",
                    "--run-id",
                    "53099400356",
                    "--sha",
                    VALID_COMMIT_SHA,
                    "--workflow",
                    "OpenSim Live Latency Baseline Refresh",
                    "--repo-root",
                    str(REPO_ROOT),
                    "--check-instrumentation-digest",
                    "--json-result",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1)
            payload = json.loads(proc.stdout)
            self.assertFalse(payload["ok"])
            self.assertFalse(payload["legacyPreProvenance"])
            self.assertEqual(payload["mismatchedFields"], ["commit.instrumentationSha256"])
            self.assertIn("instrumentationSha256", payload["reason"])

    def test_inspect_candidate_rejects_opensim_workload_contract_drift_and_pending_calibration(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            valid_doc = _build_valid_opensim_workload_candidate(
                workflow="OpenSim Workload Baseline Refresh",
                run_id="998877",
            )
            valid_latency_doc = _build_valid_opensim_workload_latency_candidate(
                workflow="OpenSim Workload Baseline Refresh",
                run_id="998877",
            )
            valid_latency_bytes = json.dumps(valid_latency_doc).encode("utf-8")
            valid_bytes, _ = _make_zip_bytes(
                {
                    "opensim_workload_baseline_candidate.json": json.dumps(valid_doc).encode("utf-8"),
                    "opensim_workload_latency_baseline_candidate.json": valid_latency_bytes,
                }
            )
            valid_zip = tmp / "valid-workload.zip"
            valid_zip.write_bytes(valid_bytes)

            # Valid candidate with complete tierFingerprints and canonical suites passes.
            summary = inspect_promotion_candidate.inspect_candidate_archive(
                valid_zip,
                suite="opensim-workload",
                run_id="998877",
                sha=VALID_COMMIT_SHA,
                workflow="OpenSim Workload Baseline Refresh",
                repo_root=REPO_ROOT,
                check_workload_contract=True,
                check_instrumentation_digest=True,
            )
            self.assertEqual(summary.suite, "opensim-workload")

            # Dedicated opensim-workload-latency suite also passes on the same archive.
            latency_summary = inspect_promotion_candidate.inspect_candidate_archive(
                valid_zip,
                suite="opensim-workload-latency",
                run_id="998877",
                sha=VALID_COMMIT_SHA,
                workflow="OpenSim Workload Baseline Refresh",
                repo_root=REPO_ROOT,
                check_instrumentation_digest=True,
            )
            self.assertEqual(latency_summary.suite, "opensim-workload-latency")

            # Missing tier in workloadContract.tierFingerprints is rejected via API and CLI --json-result.
            incomplete_doc = copy.deepcopy(valid_doc)
            first_tier = next(iter(incomplete_doc["workloadContract"]["tierFingerprints"]))
            del incomplete_doc["workloadContract"]["tierFingerprints"][first_tier]
            incomplete_bytes, _ = _make_zip_bytes(
                {
                    "opensim_workload_baseline_candidate.json": json.dumps(incomplete_doc).encode("utf-8"),
                    "opensim_workload_latency_baseline_candidate.json": valid_latency_bytes,
                }
            )
            incomplete_zip = tmp / "incomplete-workload.zip"
            incomplete_zip.write_bytes(incomplete_bytes)

            with self.assertRaises(inspect_promotion_candidate.CandidateInspectionError) as ctx:
                inspect_promotion_candidate.inspect_candidate_archive(
                    incomplete_zip,
                    suite="opensim-workload",
                    run_id="998877",
                    sha=VALID_COMMIT_SHA,
                    workflow="OpenSim Workload Baseline Refresh",
                    repo_root=REPO_ROOT,
                    check_workload_contract=True,
                )
            self.assertIn(
                f"workloadContract.tierFingerprints.{first_tier}",
                ctx.exception.missing_fields,
            )

            proc = subprocess.run(
                [
                    sys.executable,
                    str(REPO_ROOT / "tools/ci/inspect_promotion_candidate.py"),
                    "--suite",
                    "opensim-workload",
                    "--archive",
                    str(incomplete_zip),
                    "--run-id",
                    "998877",
                    "--sha",
                    VALID_COMMIT_SHA,
                    "--workflow",
                    "OpenSim Workload Baseline Refresh",
                    "--repo-root",
                    str(REPO_ROOT),
                    "--check-workload-contract",
                    "--json-result",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1)
            payload = json.loads(proc.stdout)
            self.assertFalse(payload["ok"])
            self.assertIn(
                f"workloadContract.tierFingerprints.{first_tier}",
                payload["missingFields"],
            )

            # Mismatched tier fingerprint is rejected with structured mismatchedFields.
            stale_fp_doc = copy.deepcopy(valid_doc)
            stale_fp_doc["workloadContract"]["tierFingerprints"]["region-crossing"] = "f" * 64
            stale_fp_bytes, _ = _make_zip_bytes(
                {
                    "opensim_workload_baseline_candidate.json": json.dumps(stale_fp_doc).encode("utf-8"),
                    "opensim_workload_latency_baseline_candidate.json": valid_latency_bytes,
                }
            )
            stale_fp_zip = tmp / "workload-stale-fp.zip"
            stale_fp_zip.write_bytes(stale_fp_bytes)
            with self.assertRaises(inspect_promotion_candidate.CandidateInspectionError) as ctx_stale:
                inspect_promotion_candidate.inspect_candidate_archive(
                    stale_fp_zip,
                    suite="opensim-workload",
                    run_id="998877",
                    sha=VALID_COMMIT_SHA,
                    workflow="OpenSim Workload Baseline Refresh",
                    repo_root=REPO_ROOT,
                    check_workload_contract=True,
                )
            self.assertFalse(ctx_stale.exception.legacy_pre_provenance)
            self.assertIn(
                "workloadContract.tierFingerprints.region-crossing",
                ctx_stale.exception.mismatched_fields,
            )

            # Active pendingCalibration marker is rejected even if tierFingerprints match.
            pending_doc = copy.deepcopy(valid_doc)
            pending_doc["workloadContract"]["pendingCalibration"] = "Still pending"
            pending_bytes, _ = _make_zip_bytes(
                {
                    "opensim_workload_baseline_candidate.json": json.dumps(pending_doc).encode("utf-8"),
                    "opensim_workload_latency_baseline_candidate.json": valid_latency_bytes,
                }
            )
            pending_zip = tmp / "pending-workload.zip"
            pending_zip.write_bytes(pending_bytes)
            with self.assertRaises(inspect_promotion_candidate.CandidateInspectionError) as ctx_pending:
                inspect_promotion_candidate.inspect_candidate_archive(
                    pending_zip,
                    suite="opensim-workload",
                    run_id="998877",
                    sha=VALID_COMMIT_SHA,
                    workflow="OpenSim Workload Baseline Refresh",
                    repo_root=REPO_ROOT,
                    check_workload_contract=True,
                )
            self.assertIn(
                "workloadContract.pendingCalibration",
                ctx_pending.exception.mismatched_fields,
            )

            # Missing canonical suite coverage in benchmarks is rejected.
            missing_suite_doc = copy.deepcopy(valid_doc)
            first_bench_key = next(iter(missing_suite_doc["benchmarks"]))
            first_suite = first_bench_key.split("::", 1)[0]
            missing_suite_doc["benchmarks"] = {
                k: v
                for k, v in missing_suite_doc["benchmarks"].items()
                if not k.startswith(f"{first_suite}::")
            }
            missing_suite_doc["commit"]["benchmarksSha256"] = (
                report_benchmarks.compute_benchmarks_digest(missing_suite_doc["benchmarks"])
            )
            missing_suite_bytes, _ = _make_zip_bytes(
                {
                    "opensim_workload_baseline_candidate.json": json.dumps(missing_suite_doc).encode("utf-8"),
                    "opensim_workload_latency_baseline_candidate.json": valid_latency_bytes,
                }
            )
            missing_suite_zip = tmp / "missing-suite-workload.zip"
            missing_suite_zip.write_bytes(missing_suite_bytes)
            with self.assertRaises(inspect_promotion_candidate.CandidateInspectionError) as ctx_suite:
                inspect_promotion_candidate.inspect_candidate_archive(
                    missing_suite_zip,
                    suite="opensim-workload",
                    run_id="998877",
                    sha=VALID_COMMIT_SHA,
                    workflow="OpenSim Workload Baseline Refresh",
                    repo_root=REPO_ROOT,
                    check_workload_contract=True,
                )
            self.assertIn(f"benchmarks.{first_suite}", ctx_suite.exception.missing_fields)

    def test_resolve_scopes_preflight_enforces_instrumentation_digest_and_workload_contract(self) -> None:
        workflow_text = (REPO_ROOT / ".github/workflows/promote-device-baselines.yml").read_text(
            encoding="utf-8"
        )
        resolve_section = workflow_text.split("  collect-candidates:\n", 1)[0]
        collect_section = workflow_text.split("  collect-candidates:\n", 1)[1]

        # resolve-scopes checks out live instrumentation sources required by --check-instrumentation-digest.
        self.assertIn("core/src/liveTest", resolve_section)
        self.assertIn("core/src/testFixtures/kotlin/app/linkpoint/core", resolve_section)
        # resolve-scopes enforces both --check-instrumentation-digest and --check-workload-contract.
        self.assertIn("--check-instrumentation-digest", resolve_section)
        self.assertIn("--check-workload-contract", resolve_section)
        # collect-candidates also enforces both checks.
        self.assertIn("--check-instrumentation-digest", collect_section)
        self.assertIn("--check-workload-contract", collect_section)


if __name__ == "__main__":
    unittest.main()
