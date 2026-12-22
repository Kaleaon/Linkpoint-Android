#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_thermal_stability_report.py."""

from __future__ import annotations

import contextlib
import io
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


def _valid_asset_fetcher() -> dict:
    return {
        "ramHits": 12,
        "diskHits": 4,
        "misses": 2,
        "httpErrors": 0,
        "activeHttpRequests": 0,
        "pending": 0,
        "decodeCount": 6,
        "decodeAvgMs": 4.2,
        "decodeMaxMs": 11.5,
        "decodeLastMs": 3.1,
        "httpFetchCount": 2,
        "httpFetchAvgMs": 38.4,
        "httpFetchMaxMs": 52.0,
        "httpFetchLastMs": 24.8,
        "ramHitRate": 0.6667,
        "diskHitRate": 0.2222,
    }


def _valid_diagnostics_snapshot(include_sim_telemetry: bool = True) -> dict:
    return {
        "schemaVersion": 1,
        "regionName": "Mock Isle",
        "frameTelemetry": {
            "fps": 60,
            "targetFps": 60,
            "meanFrameMs": 16.2,
            "cpuFrameMs": 9.8,
            "gpuFrameMs": 6.4,
            "percentiles": {
                "p50Ms": 15.8,
                "p95Ms": 18.4,
                "p99Ms": 21.0,
            },
            "jankFrames": 1,
            "sampleCount": 120,
            "jankPercent": 0.83,
            "uiToSwapMs": 1.2,
            "source": "FrameMetrics",
            "phases": {
                "syncMs": 2.1,
                "avatarSkinMs": 1.4,
                "uiMs": 0.8,
                "swapMs": 1.1,
            },
            "drawLoad": {
                "drawCalls": 142,
                "triangleCount": 48200,
                "kTris": 48.2,
            },
            "memory": {
                "textureMb": 64,
                "geometryMb": 18,
                "shadowBufferMb": 8,
                "trackedGpuMb": 90,
                "nativePssMb": 180,
                "graphicsPssMb": 95,
                "totalPssMb": 320,
            },
            "gpu": {
                "meanMs": 6.4,
                "p50Ms": 6.1,
                "p95Ms": 7.9,
                "sampleCount": 120,
                "source": "GLES_TIMER_QUERY",
            },
        },
        "assetTelemetry": {
            "textures": _valid_asset_fetcher(),
            "meshes": _valid_asset_fetcher(),
            "materials": _valid_asset_fetcher(),
            "texturePreloadPending": 0,
            "ramHitRate": 0.6667,
            "diskHitRate": 0.2222,
            "overallCacheHitRate": 0.8889,
        },
        "networkTelemetry": {
            "udpInKbps": 42.5,
            "udpOutKbps": 11.2,
            "bytesIn": 102400,
            "bytesOut": 25600,
            "packetsSent": 410,
            "packetsReceived": 620,
            "packetsResent": 2,
            "packetsLost": 1,
            "packetLossRatio": 0.0024,
            "windowPacketLossRatio": 0.001,
            "windowSeconds": 10.0,
            "pingRttMs": 45,
            "eventQueuePollCount": 15,
            "eventQueueLastPollMs": 32,
            "eventQueueAvgPollMs": 28.5,
            "eventQueueMaxPollMs": 64,
        },
        "simTelemetry": (
            {
                "simFps": 45.0,
                "timeDilation": 1.0,
                "physicsFps": 45.0,
                "pingRttMs": 45,
                "packetLossRatio": 0.002,
                "activeAgents": 12,
                "activeScripts": 84,
                "updatedAtMs": 1700000000000,
                "frameTimeMs": 22.1,
                "netTimeMs": 1.2,
                "physicsTimeMs": 3.4,
                "scriptsTimeMs": 8.9,
                "agentTimeMs": 2.1,
                "imageTimeMs": 0.9,
            }
            if include_sim_telemetry
            else None
        ),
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

    def test_diagnostics_snapshot_null_sim_telemetry_passes(self) -> None:
        errors = verifier.validate_diagnostics_snapshot(
            _valid_diagnostics_snapshot(include_sim_telemetry=False),
            "offline.json",
        )
        self.assertEqual(errors, [])

    def test_diagnostics_snapshot_rejects_missing_or_malformed_sections(self) -> None:
        bad_schema = _valid_diagnostics_snapshot()
        bad_schema["schemaVersion"] = 2
        self.assertTrue(
            any("schemaVersion" in e for e in verifier.validate_diagnostics_snapshot(bad_schema, "bad_schema.json"))
        )

        missing_memory = _valid_diagnostics_snapshot()
        del missing_memory["frameTelemetry"]["memory"]
        self.assertTrue(
            any("memory" in e for e in verifier.validate_diagnostics_snapshot(missing_memory, "no_mem.json"))
        )

        missing_http = _valid_diagnostics_snapshot()
        del missing_http["assetTelemetry"]["textures"]["httpFetchAvgMs"]
        self.assertTrue(
            any("httpFetchAvgMs" in e for e in verifier.validate_diagnostics_snapshot(missing_http, "no_http.json"))
        )

        missing_net = _valid_diagnostics_snapshot()
        del missing_net["networkTelemetry"]
        self.assertTrue(
            any("networkTelemetry" in e for e in verifier.validate_diagnostics_snapshot(missing_net, "no_net.json"))
        )

        missing_sim_key = _valid_diagnostics_snapshot()
        del missing_sim_key["simTelemetry"]
        self.assertTrue(
            any("simTelemetry" in e for e in verifier.validate_diagnostics_snapshot(missing_sim_key, "no_sim.json"))
        )

        bad_sim_time = _valid_diagnostics_snapshot()
        bad_sim_time["simTelemetry"]["scriptsTimeMs"] = -1.0
        self.assertTrue(
            any("scriptsTimeMs" in e for e in verifier.validate_diagnostics_snapshot(bad_sim_time, "bad_sim.json"))
        )

    def test_committed_baseline_passes_validate_baseline_cli(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        self.assertTrue(os.path.isfile(baseline_path), f"Missing baseline: {baseline_path}")
        rc = verifier.main(["--validate-baseline", baseline_path])
        self.assertEqual(rc, 0)
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        provenance = baseline.get("provenance")
        self.assertIsInstance(provenance, dict)
        assert isinstance(provenance, dict)
        self.assertEqual(provenance.get("deviceProfile"), "pixel6Api34Atd")
        self.assertEqual(provenance.get("gpuMode"), "swiftshader_indirect")
        self.assertTrue(provenance.get("commitSha"))
        self.assertTrue(str(provenance.get("timestampUtc", "")).endswith("Z"))

    def test_baseline_max_pacing_ratio_precedence_for_swiftshader_reports(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        def _swiftshader_report(
            backend: str,
            *,
            nominal_final_ema: float,
            nominal_max_ema: float,
            nominal_target_ms: float,
            nominal_limit: float = 3.25,
            recovery_final_ema: float = 70.0,
            recovery_max_ema: float = 120.0,
            recovery_target_ms: float = 41.67,
            recovery_limit: float = 2.50,
            recovery_tier: str = "BALANCED",
            provenance: str = "live_renderer",
            oscillation_count: int = 3,
        ) -> dict:
            return {
                "schemaVersion": 1,
                "suiteName": "ThermalStabilityInstrumentationTest",
                "backend": backend,
                "deviceSdkInt": 34,
                "executionProfile": "software_emulator",
                "isSoftwareEmulator": True,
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
                        target_ms=nominal_target_ms,
                        max_allowed_pacing_ratio=nominal_limit,
                    ),
                    _valid_phase(
                        "elevated",
                        "BALANCED",
                        "ELEVATED",
                        0.82,
                        "PRE_THROTTLE",
                        True,
                        final_ema_ms=95.0,
                        max_ema_ms=145.0,
                        target_ms=41.67,
                        max_allowed_pacing_ratio=3.25,
                    ),
                    _valid_phase(
                        "throttling",
                        "CONSERVE",
                        "THROTTLING",
                        0.96,
                        "THROTTLED",
                        True,
                        final_ema_ms=105.0,
                        max_ema_ms=155.0,
                        target_ms=50.0,
                        max_allowed_pacing_ratio=2.50,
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
                        target_ms=recovery_target_ms,
                        max_allowed_pacing_ratio=recovery_limit,
                    ),
                ],
                "oscillationCount": oscillation_count,
                "maxAllowedOscillations": 8,
                "governorRamp": {
                    "provenance": provenance,
                    "tierTransitions": ["FULL", "BALANCED", "CONSERVE", "BALANCED"],
                    "oscillationCount": oscillation_count,
                    "sawFullToBalanced": True,
                    "sawBalancedToConserve": True,
                    "sawConserveToBalanced": True,
                    "sawBalancedToFull": False,
                    "sawPreferPowerEfficiencyTrue": True,
                    "sawPreferPowerEfficiencyFalseAfterRecovery": True,
                },
                "passed": True,
            }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Observed SwiftShader ratios from CI run 50874736856:
            # filament nominal ratio = 75.74 / 41.67 = 1.82 (> default 1.50, <= baseline 3.25)
            # gles nominal ratio = 72.75 / 33.33 = 2.18 (> default 1.50, <= baseline 3.25)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "filament",
                        nominal_final_ema=75.74,
                        nominal_max_ema=75.74,
                        nominal_target_ms=41.67,
                    )
                ),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=72.75,
                        nominal_max_ema=130.50,
                        nominal_target_ms=33.33,
                    )
                ),
                encoding="utf-8",
            )

            # With calibrated SwiftShader baseline: passes cleanly with no errors or warnings.
            summaries, _, errors, warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])
            self.assertEqual(len(summaries), 2)
            self.assertTrue(all(s["passed"] for s in summaries))

            # Without baseline: falls back to strict hardware DEFAULT_PHASE_MAX_PACING_RATIO (1.50) and fails.
            _, _, no_baseline_errors = verifier.verify_directory(str(root), baseline=None)
            self.assertTrue(
                any("exceeds maxPacingRatio 1.50" in e for e in no_baseline_errors),
                no_baseline_errors,
            )

            # Exceeding baseline maxPacingRatio (e.g. 115 / 33.33 = 3.45 > 3.25) still fails even with baseline.
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=115.0,
                        nominal_max_ema=150.0,
                        nominal_target_ms=33.33,
                        nominal_limit=4.0,
                    )
                ),
                encoding="utf-8",
            )
            _, _, ratio_breach_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("exceeds maxPacingRatio 3.25" in e for e in ratio_breach_errors),
                ratio_breach_errors,
            )

            # Stricter report limit (e.g. physical device 1.50) is still enforced even with emulator baseline.
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=60.0,
                        nominal_max_ema=80.0,
                        nominal_target_ms=33.33,
                        nominal_limit=1.50,
                    )
                ),
                encoding="utf-8",
            )
            _, _, stricter_report_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("exceeds maxPacingRatio 1.50" in e for e in stricter_report_errors),
                stricter_report_errors,
            )

            # Strict governor checks (recovery tier, synthetic provenance, oscillation limit) still fail with baseline.
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=72.75,
                        nominal_max_ema=130.50,
                        nominal_target_ms=33.33,
                        recovery_tier="CONSERVE",
                        provenance="deterministic_bridge",
                        oscillation_count=10,
                    )
                ),
                encoding="utf-8",
            )
            _, _, strict_gov_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(any("recovery phase expected live step-up" in e for e in strict_gov_errors), strict_gov_errors)
            self.assertTrue(any("governorRamp.provenance" in e for e in strict_gov_errors), strict_gov_errors)
            self.assertTrue(any("exceeds maxAllowedOscillations" in e for e in strict_gov_errors), strict_gov_errors)

    def test_baseline_soft_warning_and_hard_failure_gating(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        self.assertIsNotNone(baseline)
        assert baseline is not None

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Soft regression against calibrated SwiftShader baseline (filament nominal = 80.0ms,
            # soft=20%, hard=50%, minDeltaAbs=5.0ms): 100.0ms is +25.0% and ratio=100/41.67=2.40 <= 3.25.
            soft_report = _valid_report("filament")
            soft_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=100.0,
                max_ema_ms=140.0,
                target_ms=41.67,
                max_allowed_pacing_ratio=3.25,
            )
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

            # Hard regression: 125.0ms is +56.25% (>=50%), delta=45.0ms (>=5.0ms), ratio=125/41.67=3.00 <= 3.25.
            hard_report = _valid_report("filament")
            hard_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=125.0,
                max_ema_ms=140.0,
                target_ms=41.67,
                max_allowed_pacing_ratio=3.25,
            )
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
        # Lower baseline to 8.0ms so +50% is +4.0ms (< minDeltaAbs 5.0ms).
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 8.0,
            "maxEmaFrameTimeMs": 22.0,
            "maxPacingRatio": 1.5,
        }
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", nominal_final_ema=12.0, nominal_max_ema=18.0)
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

    def test_baseline_provenance_validation_and_preservation(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        bad_provenance = json.loads(json.dumps(baseline))
        bad_provenance["provenance"] = "pixel6Api34Atd"
        with self.assertRaises(ValueError):
            verifier.validate_baseline_document(bad_provenance, source="bad_prov.json")

        empty_gpu_mode = json.loads(json.dumps(baseline))
        empty_gpu_mode["provenance"]["gpuMode"] = "   "
        with self.assertRaises(ValueError):
            verifier.validate_baseline_document(empty_gpu_mode, source="empty_gpu.json")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            out_path = root / "refreshed_baseline.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--baseline",
                baseline_path,
                "--write-baseline",
                str(out_path),
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["provenance"]["deviceProfile"], baseline["provenance"]["deviceProfile"])
            self.assertEqual(parsed["provenance"]["gpuMode"], baseline["provenance"]["gpuMode"])
            self.assertTrue(parsed["provenance"]["timestampUtc"].endswith("Z"))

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
            self.assertIn("provenance", parsed)
            self.assertEqual(parsed["provenance"]["deviceProfile"], verifier.DEFAULT_DEVICE_PROFILE)
            self.assertEqual(parsed["provenance"]["gpuMode"], verifier.DEFAULT_GPU_MODE)

    def test_validate_baseline_rejects_missing_or_invalid_provenance(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        valid_doc = json.loads(Path(baseline_path).read_text(encoding="utf-8"))

        no_provenance = dict(valid_doc)
        del no_provenance["provenance"]
        with self.assertRaisesRegex(ValueError, "provenance"):
            verifier.validate_baseline_document(no_provenance)

        for field in ("commitSha", "timestampUtc", "deviceProfile", "gpuMode"):
            with self.subTest(missing_field=field):
                broken = json.loads(json.dumps(valid_doc))
                broken["provenance"][field] = "   "
                with self.assertRaisesRegex(ValueError, field):
                    verifier.validate_baseline_document(broken)

        non_utc = json.loads(json.dumps(valid_doc))
        non_utc["provenance"]["timestampUtc"] = "2026-12-21T19:38:16-05:00"
        with self.assertRaisesRegex(ValueError, "timestampUtc"):
            verifier.validate_baseline_document(non_utc)

        bad_iso = json.loads(json.dumps(valid_doc))
        bad_iso["provenance"]["timestampUtc"] = "not-a-timestampZ"
        with self.assertRaisesRegex(ValueError, "timestampUtc"):
            verifier.validate_baseline_document(bad_iso)

    def test_write_baseline_records_explicit_provenance_flags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            out_path = root / "candidate_baseline.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--write-baseline",
                str(out_path),
                "--provenance-commit-sha",
                "abcdef0123456789abcdef0123456789abcdef01",
                "--provenance-timestamp-utc",
                "2026-12-21T20:00:00Z",
                "--provenance-device-profile",
                "pixel6Api34Atd",
                "--provenance-gpu-mode",
                "swiftshader_indirect",
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(
                parsed["provenance"],
                {
                    "commitSha": "abcdef0123456789abcdef0123456789abcdef01",
                    "timestampUtc": "2026-12-21T20:00:00Z",
                    "deviceProfile": "pixel6Api34Atd",
                    "gpuMode": "swiftshader_indirect",
                },
            )

    def test_no_fail_on_regression_exits_zero_on_hard_regression_and_writes_candidate(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 14.0,
            "maxEmaFrameTimeMs": 22.0,
            "maxPacingRatio": 1.5,
        }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            tight_baseline_path = root / "baseline.json"
            tight_baseline_path.write_text(json.dumps(baseline), encoding="utf-8")

            # Hard regression: 22.0ms vs 14.0ms (+57.1%, >= 50% hard threshold), ratio 1.32 <= 1.50.
            hard_report = _valid_report("filament", nominal_final_ema=22.0, nominal_max_ema=24.0)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(hard_report),
                encoding="utf-8",
            )
            out_path = root / "candidate.json"

            # Without --no-fail-on-regression, CLI must exit 1.
            strict_out, strict_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(strict_out), contextlib.redirect_stderr(strict_err):
                rc_strict = verifier.main([
                    "--results-dir",
                    str(root),
                    "--baseline",
                    str(tight_baseline_path),
                ])
            self.assertEqual(rc_strict, 1)
            self.assertIn("::error::Hard thermal pacing regression", strict_err.getvalue())

            # With --no-fail-on-regression, CLI exits 0 and writes a validated candidate baseline.
            relaxed_out, relaxed_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(relaxed_out), contextlib.redirect_stderr(relaxed_err):
                rc_relaxed = verifier.main([
                    "--results-dir",
                    str(root),
                    "--baseline",
                    str(tight_baseline_path),
                    "--write-baseline",
                    str(out_path),
                    "--provenance-commit-sha",
                    "1234567890abcdef1234567890abcdef12345678",
                    "--provenance-timestamp-utc",
                    "2026-12-21T21:00:00Z",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_relaxed, 0)
            self.assertIn("::warning::Hard thermal pacing regression", relaxed_err.getvalue())
            self.assertNotIn("::error::", relaxed_err.getvalue())
            self.assertTrue(out_path.is_file())
            validate_out, validate_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(validate_out), contextlib.redirect_stderr(validate_err):
                rc_validate = verifier.main(["--validate-baseline", str(out_path)])
            self.assertEqual(rc_validate, 0)
            self.assertEqual(validate_err.getvalue(), "")
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["provenance"]["commitSha"], "1234567890abcdef1234567890abcdef12345678")
            self.assertEqual(parsed["backends"]["filament"]["phases"]["nominal"]["finalEmaFrameTimeMs"], 22.0)

    def test_no_fail_on_regression_still_fails_on_oscillation_schema_and_parse_errors(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Oscillation breach must still fail under --no-fail-on-regression.
            osc_dir = root / "osc"
            osc_dir.mkdir()
            (osc_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament", oscillation_count=12)),
                encoding="utf-8",
            )
            osc_out, osc_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(osc_out), contextlib.redirect_stderr(osc_err):
                rc_osc = verifier.main([
                    "--results-dir",
                    str(osc_dir),
                    "--baseline",
                    baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_osc, 1)
            self.assertIn("::error::", osc_err.getvalue())
            self.assertIn("oscillationCount 12 exceeds maxAllowedOscillations", osc_err.getvalue())

            # Invalid SceneDiagnostics snapshot must still fail under --no-fail-on-regression.
            diag_dir = root / "diag"
            diag_dir.mkdir()
            (diag_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            broken_diag = _valid_diagnostics_snapshot()
            del broken_diag["thermalGovernor"]["budgetTier"]
            (diag_dir / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(broken_diag),
                encoding="utf-8",
            )
            diag_out, diag_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(diag_out), contextlib.redirect_stderr(diag_err):
                rc_diag = verifier.main([
                    "--results-dir",
                    str(diag_dir),
                    "--baseline",
                    baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_diag, 1)
            self.assertIn("::error::", diag_err.getvalue())
            self.assertIn("missing required field 'budgetTier'", diag_err.getvalue())
            self.assertIn("invalid budgetTier", diag_err.getvalue())

            # Malformed JSON must still fail under --no-fail-on-regression.
            bad_json_dir = root / "bad_json"
            bad_json_dir.mkdir()
            (bad_json_dir / "thermal-stability-report-filament.json").write_text("{not-json", encoding="utf-8")
            bad_json_out, bad_json_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(bad_json_out), contextlib.redirect_stderr(bad_json_err):
                rc_bad_json = verifier.main([
                    "--results-dir",
                    str(bad_json_dir),
                    "--baseline",
                    baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_bad_json, 1)
            self.assertIn("::error::", bad_json_err.getvalue())
            self.assertIn("failed to parse JSON", bad_json_err.getvalue())

    def test_load_baseline_and_cli_reject_duplicate_json_keys(self) -> None:
        dup_json = """
        {
          "schemaVersion": 1,
          "provenance": {
            "commitSha": "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
            "timestampUtc": "2026-12-21T16:53:07Z",
            "deviceProfile": "pixel6Api34Atd",
            "gpuMode": "swiftshader_indirect"
          },
          "defaults": {
            "softThresholdPct": 20.0,
            "hardThresholdPct": 50.0,
            "minDeltaAbsMs": 3.0
          },
          "backends": {
            "filament": {
              "nominal": {"finalEmaFrameTimeMs": 12.0, "maxEmaFrameTimeMs": 18.0, "maxPacingRatio": 2.0}
            },
            "filament": {
              "nominal": {"finalEmaFrameTimeMs": 15.0, "maxEmaFrameTimeMs": 20.0, "maxPacingRatio": 2.0}
            }
          }
        }
        """
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = Path(tmp) / "dup_thermal_baseline.json"
            bad_path.write_text(dup_json, encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                verifier.load_baseline(str(bad_path))
            self.assertIn("Duplicate JSON key", str(ctx.exception))
            self.assertEqual(verifier.main(["--validate-baseline", str(bad_path)]), 1)


if __name__ == "__main__":
    unittest.main()
