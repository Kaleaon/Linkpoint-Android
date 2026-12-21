#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_thermal_stability_report.py."""

from __future__ import annotations

import json
import os
import tempfile
import unittest
from pathlib import Path

import verify_thermal_stability_report as verifier


def _valid_phase(
    phase: str,
    budget_tier: str,
    pressure: str,
    headroom: float | None,
    headroom_tier: str,
    prefer_power_efficiency: bool,
    *,
    final_ema_ms: float = 12.0,
    max_ema_ms: float = 16.0,
    target_ms: float = 16.67,
    max_allowed_pacing_ratio: float | None = None,
) -> dict:
    ratio = final_ema_ms / target_ms
    limit = (
        max_allowed_pacing_ratio
        if max_allowed_pacing_ratio is not None
        else verifier.DEFAULT_PHASE_MAX_PACING_RATIO[phase]
    )
    return {
        "phase": phase,
        "budgetTier": budget_tier,
        "emaFrameTimeMs": final_ema_ms,
        "finalEmaFrameTimeMs": final_ema_ms,
        "maxEmaFrameTimeMs": max_ema_ms,
        "targetFrameTimeMs": target_ms,
        "pacingRatio": ratio,
        "maxAllowedPacingRatio": limit,
        "pacingBudgetPassed": ratio <= limit,
        "sampleCount": 8,
        "thermalPressure": pressure,
        "thermalHeadroom": headroom,
        "thermalHeadroomTier": headroom_tier,
        "effectiveBatterySaver": False,
        "androidGameMode": "STANDARD",
        "preferPowerEfficiency": prefer_power_efficiency,
        "gpuOverloaded": False,
        "diagnosticsArtifact": f"thermal-stability-diagnostics-filament-{phase}.json",
        "sampledBudgetTiers": [budget_tier] * 8,
    }


def _valid_report(
    backend: str = "filament",
    oscillation_count: int = 3,
    *,
    recovery_tier: str = "BALANCED",
    saw_balanced_to_full: bool = False,
    provenance: str = "live_renderer",
    nominal_final_ema: float = 12.5,
    nominal_max_ema: float = 18.0,
    recovery_final_ema: float = 11.5,
    recovery_max_ema: float = 17.0,
) -> dict:
    return {
        "schemaVersion": 1,
        "suiteName": "ThermalStabilityInstrumentationTest",
        "backend": backend,
        "deviceSdkInt": 34,
        "phases": [
            _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=nominal_final_ema,
                max_ema_ms=nominal_max_ema,
                target_ms=16.67,
            ),
            _valid_phase(
                "elevated",
                "BALANCED",
                "ELEVATED",
                0.82,
                "PRE_THROTTLE",
                True,
                final_ema_ms=15.0,
                max_ema_ms=22.0,
                target_ms=16.67,
            ),
            _valid_phase(
                "throttling",
                "CONSERVE",
                "THROTTLING",
                0.96,
                "THROTTLED",
                True,
                final_ema_ms=20.0,
                max_ema_ms=30.0,
                target_ms=33.33,
            ),
            _valid_phase(
                "recovery",
                recovery_tier,
                "NONE",
                0.20,
                "NORMAL",
                False,
                final_ema_ms=recovery_final_ema,
                max_ema_ms=recovery_max_ema,
                target_ms=16.67,
            ),
        ],
        "oscillationCount": oscillation_count,
        "maxAllowedOscillations": 8,
        "governorRamp": {
            "provenance": provenance,
            "tierTransitions": ["FULL", "BALANCED", "CONSERVE", "BALANCED"]
            + (["FULL"] if saw_balanced_to_full else []),
            "oscillationCount": 4 if saw_balanced_to_full else 3,
            "sawFullToBalanced": True,
            "sawBalancedToConserve": True,
            "sawConserveToBalanced": True,
            "sawBalancedToFull": saw_balanced_to_full,
            "sawPreferPowerEfficiencyTrue": True,
            "sawPreferPowerEfficiencyFalseAfterRecovery": True,
        },
        "passed": True,
    }


def _valid_diagnostics_snapshot() -> dict:
    return {
        "schemaVersion": 1,
        "regionName": "Mock Isle",
        "thermalGovernor": {
            "budgetTier": "CONSERVE",
            "emaFrameTimeMs": 22.1,
            "targetFrameTimeMs": 33.33,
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
    def test_valid_reports_and_diagnostics_snapshots_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament", recovery_tier="BALANCED", saw_balanced_to_full=False)),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles", recovery_tier="FULL", saw_balanced_to_full=True)),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )

            summaries, diag_count, errors = verifier.verify_directory(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(len(summaries), 2)
            self.assertEqual(diag_count, 1)
            self.assertTrue(all(s["passed"] for s in summaries))

            md = verifier.render_markdown_summary("Thermal Report", summaries, diag_count, errors)
            self.assertIn("`filament`", md)
            self.assertIn("`gles`", md)
            self.assertIn("`live_renderer`", md)

    def test_oscillation_limit_breach_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", oscillation_count=12)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("exceeds maxAllowedOscillations" in e for e in errors), errors)

    def test_recovery_stuck_in_conserve_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", recovery_tier="CONSERVE")
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("recovery phase expected live step-up" in e for e in errors), errors)

    def test_synthetic_provenance_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", provenance="deterministic_bridge")
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("governorRamp.provenance" in e for e in errors), errors)

    def test_pacing_ratio_budget_breach_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("gles", recovery_final_ema=25.0, recovery_max_ema=28.0)
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("exceeds maxPacingRatio" in e for e in errors), errors)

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

    def test_committed_baseline_passes_validate_baseline_cli(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        self.assertTrue(os.path.isfile(baseline_path), f"Missing baseline: {baseline_path}")
        rc = verifier.main(["--validate-baseline", baseline_path])
        self.assertEqual(rc, 0)

    def test_baseline_soft_warning_and_hard_failure_gating(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        self.assertIsNotNone(baseline)
        assert baseline is not None
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 14.0,
            "maxEmaFrameTimeMs": 22.0,
            "maxPacingRatio": 1.5,
        }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Soft regression: nominal baseline is 14.0ms, soft=20%, hard=50%, minDeltaAbs=2.5ms.
            # 18.0ms is +28.6% (>20%, <50%) and delta=4.0ms (>=2.5ms), ratio=18/16.67=1.08 <= 1.50.
            soft_report = _valid_report("filament", nominal_final_ema=18.0, nominal_max_ema=22.0)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(soft_report),
                encoding="utf-8",
            )
            _, _, errors, warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(errors, [])
            self.assertTrue(any("Soft thermal pacing regression" in w for w in warnings), warnings)

            # Hard regression: nominal 22.0ms is +57.1% (>=50%), delta=8.0ms (>=2.5ms), ratio=1.32 <= 1.50.
            hard_report = _valid_report("filament", nominal_final_ema=22.0, nominal_max_ema=24.0)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(hard_report),
                encoding="utf-8",
            )
            _, _, hard_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(any("Hard thermal pacing regression" in e for e in hard_errors), hard_errors)

    def test_baseline_noise_floor_ignores_small_delta(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        # Lower baseline to 4.0ms so +50% is only +2.0ms (< minDeltaAbs 2.5ms).
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 4.0,
            "maxEmaFrameTimeMs": 22.0,
            "maxPacingRatio": 1.5,
        }
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", nominal_final_ema=6.0, nominal_max_ema=18.0)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )
            _, _, errors, warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])

    def test_write_baseline_produces_valid_baseline_document(self) -> None:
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
            out_path = root / "generated_baseline.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--write-baseline",
                str(out_path),
            ])
            self.assertEqual(rc, 0)
            self.assertTrue(out_path.is_file())
            self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(set(parsed["backends"].keys()), {"filament", "gles"})


if __name__ == "__main__":
    unittest.main()
