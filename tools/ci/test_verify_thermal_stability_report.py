#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_thermal_stability_report.py."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import verify_thermal_stability_report as verifier

REPO_ROOT = Path(__file__).resolve().parents[2]
COMMITTED_BASELINE = REPO_ROOT / "tools" / "ci" / "thermal_stability_baseline.json"


def _valid_phase(
    phase: str,
    budget_tier: str,
    pressure: str,
    headroom: float | None,
    headroom_tier: str,
    prefer_power_efficiency: bool,
    *,
    sample_count: int = 24,
    dwell_duration_ms: int = 6000,
    ema_frame_time_ms: float = 16.2,
    target_frame_time_ms: float = 16.67,
    p95_frame_ms: float = 19.5,
    dropped_frame_ratio: float = 0.05,
    gpu_overloaded_ratio: float = 0.04,
) -> dict:
    return {
        "phase": phase,
        "sampleCount": sample_count,
        "dwellDurationMs": dwell_duration_ms,
        "budgetTier": budget_tier,
        "emaFrameTimeMs": ema_frame_time_ms,
        "targetFrameTimeMs": target_frame_time_ms,
        "p95FrameMs": p95_frame_ms,
        "droppedFrameRatio": dropped_frame_ratio,
        "gpuOverloadedRatio": gpu_overloaded_ratio,
        "thermalPressure": pressure,
        "thermalHeadroom": headroom,
        "thermalHeadroomTier": headroom_tier,
        "effectiveBatterySaver": False,
        "androidGameMode": "STANDARD",
        "preferPowerEfficiency": prefer_power_efficiency,
        "gpuOverloaded": False,
        "diagnosticsArtifact": f"thermal-stability-diagnostics-filament-{phase}.json",
        "sampledBudgetTiers": [budget_tier] * sample_count,
    }


def _valid_report(
    backend: str = "filament",
    oscillation_count: int = 3,
    schema_version: int = 2,
) -> dict:
    report: dict = {
        "schemaVersion": schema_version,
        "suiteName": "ThermalStabilityInstrumentationTest",
        "backend": backend,
        "deviceSdkInt": 34,
        "phases": [
            _valid_phase("nominal", "FULL", "NONE", 0.25, "NORMAL", False),
            _valid_phase("elevated", "BALANCED", "ELEVATED", 0.82, "PRE_THROTTLE", True, ema_frame_time_ms=22.0),
            _valid_phase(
                "throttling",
                "CONSERVE",
                "THROTTLING",
                0.96,
                "THROTTLED",
                True,
                ema_frame_time_ms=28.0,
                target_frame_time_ms=33.33,
            ),
            _valid_phase("recovery", "FULL", "NONE", 0.20, "NORMAL", False),
        ],
        "oscillationCount": oscillation_count,
        "maxAllowedOscillations": 8,
        "passed": True,
    }
    if schema_version == 1:
        report["governorRamp"] = {
            "tierTransitions": ["FULL", "BALANCED", "CONSERVE", "BALANCED", "FULL"],
            "oscillationCount": 4,
            "sawFullToBalanced": True,
            "sawBalancedToConserve": True,
            "sawConserveToBalanced": True,
            "sawBalancedToFull": True,
            "sawPreferPowerEfficiencyTrue": True,
            "sawPreferPowerEfficiencyFalseAfterRecovery": True,
        }
    return report


def _valid_diagnostics_snapshot(
    *,
    budget_tier: str = "CONSERVE",
    ema_frame_time_ms: float = 22.1,
    target_frame_time_ms: float = 33.33,
    jank_percent: float = 4.0,
) -> dict:
    return {
        "schemaVersion": 1,
        "regionName": "Mock Isle",
        "frameTelemetry": {
            "fps": 30,
            "targetFps": 30,
            "sampleCount": 24,
            "jankFrames": 1,
            "jankPercent": jank_percent,
            "percentiles": {"p50Ms": 18.0, "p95Ms": 24.5, "p99Ms": 28.0},
        },
        "thermalGovernor": {
            "budgetTier": budget_tier,
            "emaFrameTimeMs": ema_frame_time_ms,
            "targetFrameTimeMs": target_frame_time_ms,
            "thermalPressure": "THROTTLING",
            "thermalHeadroom": 0.96,
            "thermalHeadroomTier": "THROTTLED",
            "effectiveBatterySaver": False,
            "androidGameMode": "STANDARD",
            "preferPowerEfficiency": True,
            "gpuOverloaded": False,
        },
    }


class VerifyThermalStabilityReportTest(unittest.TestCase):
    def test_committed_baseline_is_valid(self) -> None:
        baseline, errors = verifier.load_baseline(str(COMMITTED_BASELINE))
        self.assertEqual(errors, [])
        self.assertIsNotNone(baseline)
        self.assertEqual(verifier.main(["--validate-baseline", str(COMMITTED_BASELINE)]), 0)

    def test_valid_v2_reports_and_diagnostics_pass_with_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )

            summaries, diag_count, errors = verifier.verify_directory(
                str(root),
                baseline_path=str(COMMITTED_BASELINE),
            )
            self.assertEqual(errors, [])
            self.assertEqual(len(summaries), 2)
            self.assertEqual(diag_count, 1)
            self.assertTrue(all(s["passed"] for s in summaries))

            md = verifier.render_markdown_summary(
                "Thermal Report",
                summaries,
                diag_count,
                errors,
                baseline_path=str(COMMITTED_BASELINE),
            )
            self.assertIn("`filament`", md)
            self.assertIn("`gles`", md)
            self.assertIn("### Per-Phase Pacing Metrics", md)
            self.assertIn("`nominal`", md)
            self.assertIn("`recovery`", md)
            self.assertIn("EMA/Target", md)

    def test_legacy_v1_report_without_baseline_remains_supported(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament", schema_version=1)),
                encoding="utf-8",
            )
            summaries, _, errors = verifier.verify_directory(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(len(summaries), 1)
            self.assertTrue(summaries[0]["passed"])

    def test_oscillation_limit_breach_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", oscillation_count=12)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root), baseline_path=str(COMMITTED_BASELINE))
            self.assertTrue(any("exceeds maxAllowedOscillations" in e for e in errors), errors)

    def test_baseline_rejects_insufficient_sample_count(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament")
            report["phases"][0]["sampleCount"] = 5
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root), baseline_path=str(COMMITTED_BASELINE))
            self.assertTrue(any("sampleCount 5 is below baseline minimum 20" in e for e in errors), errors)

    def test_baseline_rejects_failed_recovery_tier_convergence(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("gles")
            report["phases"][3]["budgetTier"] = "BALANCED"
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root), baseline_path=str(COMMITTED_BASELINE))
            self.assertTrue(any("recovery" in e and "budgetTier" in e for e in errors), errors)

    def test_baseline_rejects_ema_ratio_overload_and_dropped_frame_breaches(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament")
            report["phases"][0]["emaFrameTimeMs"] = 250.0
            report["phases"][0]["gpuOverloadedRatio"] = 0.95
            report["phases"][0]["droppedFrameRatio"] = 0.98
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root), baseline_path=str(COMMITTED_BASELINE))
            self.assertTrue(any("emaFrameTimeMs" in e and "exceeds baseline ceiling" in e for e in errors), errors)
            self.assertTrue(any("emaFrameTimeMs/targetFrameTimeMs ratio" in e for e in errors), errors)
            self.assertTrue(any("gpuOverloadedRatio" in e for e in errors), errors)
            self.assertTrue(any("droppedFrameRatio" in e for e in errors), errors)

    def test_baseline_rejects_diagnostics_snapshot_pacing_or_tier_breach(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            bad_snap = _valid_diagnostics_snapshot(
                budget_tier="FULL",
                ema_frame_time_ms=260.0,
                target_frame_time_ms=33.33,
                jank_percent=99.0,
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(bad_snap),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root), baseline_path=str(COMMITTED_BASELINE))
            self.assertTrue(any("snapshot budgetTier 'FULL'" in e for e in errors), errors)
            self.assertTrue(any("snapshot emaFrameTimeMs" in e for e in errors), errors)
            self.assertTrue(any("snapshot droppedFrameRatio" in e for e in errors), errors)

    def test_missing_thermal_governor_field_in_diagnostics_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            broken = _valid_diagnostics_snapshot()
            del broken["thermalGovernor"]["preferPowerEfficiency"]
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(broken),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("preferPowerEfficiency" in e for e in errors), errors)

    def test_missing_reports_fails_unless_allow_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _, _, errors = verifier.verify_directory(tmp, require_reports=True)
            self.assertTrue(errors)
            _, _, allowed_errors = verifier.verify_directory(tmp, require_reports=False)
            self.assertEqual(allowed_errors, [])


if __name__ == "__main__":
    unittest.main()
